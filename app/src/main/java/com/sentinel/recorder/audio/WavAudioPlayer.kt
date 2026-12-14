package com.sentinel.recorder.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

data class PlaybackState(
    val chunkId: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Int = 0,
    val durationMs: Int = 0,
    val error: String? = null
)

class WavAudioPlayer @JvmOverloads constructor(
    context: Context? = null,
    private val onPlaybackChanged: ((Boolean) -> Unit)? = null,
) {

    private val appContext: Context? = context?.applicationContext
    private val audioManager: AudioManager? =
        appContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private val playerLock = Any()
    private var mediaPlayer: MediaPlayer? = null
    private var progressJob: Job? = null
    private var currentPath: String? = null
    private var currentChunkId: String? = null
    private var isPrepared: Boolean = false
    private var playbackGeneration: Long = 0L
    private var audioFocusRequest: AudioFocusRequest? = null
    private var hasAudioFocus: Boolean = false
    private var isNoisyReceiverRegistered: Boolean = false
    private val notifiedPlaying = AtomicBoolean(false)

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                var paused = false
                synchronized(playerLock) {
                    val player = mediaPlayer
                    val chunkId = currentChunkId
                    if (player != null &&
                        chunkId != null &&
                        isPrepared &&
                        runCatching { player.isPlaying }.getOrDefault(false)
                    ) {
                        pauseCurrentLocked(player, chunkId)
                        paused = true
                    } else if (focusChange != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK && hasAudioFocus) {
                        abandonAudioFocusLocked()
                    }
                }
                if (paused) {
                    notifyPlaybackChanged(false)
                }
            }
        }
    }

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != AudioManager.ACTION_AUDIO_BECOMING_NOISY) return
            var paused = false
            synchronized(playerLock) {
                val player = mediaPlayer ?: return
                val chunkId = currentChunkId ?: return
                if (isPrepared && runCatching { player.isPlaying }.getOrDefault(false)) {
                    pauseCurrentLocked(player, chunkId)
                    paused = true
                }
            }
            if (paused) {
                notifyPlaybackChanged(false)
            }
        }
    }

    fun togglePlay(chunkId: String, audioPath: String, scope: CoroutineScope) {
        var notifyPlaying: Boolean? = null

        synchronized(playerLock) {
            val currentState = _state.value
            val existingPlayer = mediaPlayer

            if (currentChunkId == chunkId && existingPlayer != null) {
                if (!isPrepared) {
                    releasePlayerInternalLocked()
                    _state.value = PlaybackState()
                    notifyPlaying = false
                } else if (currentState.isPlaying) {
                    pauseCurrentLocked(existingPlayer, chunkId)
                    notifyPlaying = false
                } else {
                    notifyPlaying = resumeCurrentLocked(existingPlayer, chunkId, currentState.durationMs, scope)
                }
                // Fall through outside lock to deliver callback
            } else {
                releasePlayerInternalLocked()

                val audioFile = File(audioPath)
                if (!audioFile.exists() || !audioFile.isFile) {
                    _state.value = PlaybackState(
                        chunkId = chunkId,
                        isPlaying = false,
                        positionMs = 0,
                        durationMs = 0,
                        error = "Audio file not found: ${audioFile.name}",
                    )
                    notifyPlaying = false
                } else {
                    val token = ++playbackGeneration
                    var pendingPlayer: MediaPlayer? = null
                    try {
                        val player = MediaPlayer()
                        pendingPlayer = player
                        player.setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build(),
                        )
                        player.setOnPreparedListener { mp ->
                            var preparedPlaying: Boolean? = null
                            synchronized(playerLock) {
                                if (playbackGeneration != token || mediaPlayer !== mp) {
                                    return@setOnPreparedListener
                                }
                                if (!requestAudioFocusLocked()) {
                                    releasePlayerInternalLocked()
                                    _state.value = PlaybackState(
                                        chunkId = chunkId,
                                        isPlaying = false,
                                        positionMs = 0,
                                        durationMs = 0,
                                        error = "Unable to acquire audio focus",
                                    )
                                    preparedPlaying = false
                                } else {
                                    try {
                                        isPrepared = true
                                        registerBecomingNoisyReceiverLocked()
                                        val durationMs = runCatching { mp.duration.coerceAtLeast(0) }.getOrDefault(0)
                                        mp.start()
                                        _state.value = PlaybackState(
                                            chunkId = chunkId,
                                            isPlaying = true,
                                            positionMs = 0,
                                            durationMs = durationMs,
                                            error = null,
                                        )
                                        startProgressPollingLocked(scope, chunkId, durationMs, token)
                                        preparedPlaying = true
                                    } catch (e: Exception) {
                                        releasePlayerInternalLocked()
                                        _state.value = PlaybackState(
                                            chunkId = chunkId,
                                            isPlaying = false,
                                            positionMs = 0,
                                            durationMs = 0,
                                            error = e.message ?: "Failed to start audio",
                                        )
                                        preparedPlaying = false
                                    }
                                }
                            }
                            preparedPlaying?.let(::notifyPlaybackChanged)
                        }
                        player.setOnCompletionListener { mp ->
                            var completed = false
                            synchronized(playerLock) {
                                if (playbackGeneration != token || mediaPlayer !== mp) {
                                    return@setOnCompletionListener
                                }
                                releasePlayerInternalLocked()
                                _state.value = PlaybackState()
                                completed = true
                            }
                            if (completed) {
                                notifyPlaybackChanged(false)
                            }
                        }
                        player.setOnErrorListener { mp, what, extra ->
                            var errored = false
                            synchronized(playerLock) {
                                if (playbackGeneration != token || mediaPlayer !== mp) {
                                    return@setOnErrorListener true
                                }
                                releasePlayerInternalLocked()
                                _state.value = PlaybackState(
                                    chunkId = chunkId,
                                    isPlaying = false,
                                    positionMs = 0,
                                    durationMs = 0,
                                    error = "Playback error ($what/$extra)",
                                )
                                errored = true
                            }
                            if (errored) {
                                notifyPlaybackChanged(false)
                            }
                            true
                        }
                        player.setDataSource(audioFile.absolutePath)
                        mediaPlayer = player
                        pendingPlayer = null
                        currentPath = audioFile.absolutePath
                        currentChunkId = chunkId
                        isPrepared = false
                        _state.value = PlaybackState(
                            chunkId = chunkId,
                            isPlaying = false,
                            positionMs = 0,
                            durationMs = 0,
                            error = null,
                        )
                        player.prepareAsync()
                    } catch (e: Exception) {
                        runCatching { pendingPlayer?.reset() }
                        runCatching { pendingPlayer?.release() }
                        releasePlayerInternalLocked()
                        _state.value = PlaybackState(
                            chunkId = chunkId,
                            isPlaying = false,
                            positionMs = 0,
                            durationMs = 0,
                            error = e.message ?: "Failed to play audio",
                        )
                        notifyPlaying = false
                    }
                }
            }
        }

        notifyPlaying?.let(::notifyPlaybackChanged)
    }

    fun stop() {
        synchronized(playerLock) {
            releasePlayerInternalLocked()
            _state.value = PlaybackState()
        }
        notifyPlaybackChanged(false)
    }

    fun release() {
        stop()
    }

    private fun pauseCurrentLocked(player: MediaPlayer, chunkId: String) {
        progressJob?.cancel()
        progressJob = null
        unregisterBecomingNoisyReceiverLocked()
        abandonAudioFocusLocked()
        runCatching {
            if (player.isPlaying) {
                player.pause()
            }
        }
        val pos = runCatching { player.currentPosition.coerceAtLeast(0) }.getOrDefault(_state.value.positionMs)
        _state.value = _state.value.copy(
            chunkId = chunkId,
            isPlaying = false,
            positionMs = pos,
            error = null,
        )
    }

    private fun resumeCurrentLocked(
        player: MediaPlayer,
        chunkId: String,
        durationMs: Int,
        scope: CoroutineScope,
    ): Boolean {
        if (!requestAudioFocusLocked()) {
            _state.value = _state.value.copy(
                chunkId = chunkId,
                isPlaying = false,
                error = "Unable to acquire audio focus",
            )
            return false
        }
        return try {
            registerBecomingNoisyReceiverLocked()
            player.start()
            val pos = runCatching { player.currentPosition.coerceAtLeast(0) }.getOrDefault(_state.value.positionMs)
            _state.value = _state.value.copy(
                chunkId = chunkId,
                isPlaying = true,
                positionMs = pos,
                durationMs = durationMs,
                error = null,
            )
            startProgressPollingLocked(scope, chunkId, durationMs, playbackGeneration)
            true
        } catch (e: Exception) {
            releasePlayerInternalLocked()
            _state.value = PlaybackState(
                chunkId = chunkId,
                isPlaying = false,
                positionMs = 0,
                durationMs = 0,
                error = e.message ?: "Failed to resume audio",
            )
            false
        }
    }

    private fun startProgressPollingLocked(
        scope: CoroutineScope,
        chunkId: String,
        durationMs: Int,
        token: Long,
    ) {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                var stoppedUnexpectedly = false
                val shouldContinue = synchronized(playerLock) {
                    if (playbackGeneration != token) {
                        false
                    } else {
                        val player = mediaPlayer
                        if (player == null || !isPrepared) {
                            false
                        } else {
                            val playing = runCatching { player.isPlaying }.getOrDefault(false)
                            val pos = runCatching { player.currentPosition.coerceAtLeast(0) }
                                .getOrDefault(_state.value.positionMs)
                            if (!playing) {
                                if (_state.value.isPlaying && _state.value.chunkId == chunkId) {
                                    unregisterBecomingNoisyReceiverLocked()
                                    abandonAudioFocusLocked()
                                    _state.value = _state.value.copy(
                                        chunkId = chunkId,
                                        isPlaying = false,
                                        positionMs = pos,
                                    )
                                    stoppedUnexpectedly = true
                                }
                                false
                            } else {
                                _state.value = _state.value.copy(
                                    chunkId = chunkId,
                                    isPlaying = true,
                                    positionMs = pos,
                                    durationMs = durationMs,
                                    error = null,
                                )
                                true
                            }
                        }
                    }
                }
                if (stoppedUnexpectedly) {
                    notifyPlaybackChanged(false)
                }
                if (!shouldContinue) break
                delay(PROGRESS_POLL_INTERVAL_MS)
            }
        }
    }

    private fun releasePlayerInternalLocked() {
        playbackGeneration++
        progressJob?.cancel()
        progressJob = null
        val player = mediaPlayer
        mediaPlayer = null
        currentPath = null
        currentChunkId = null
        isPrepared = false
        unregisterBecomingNoisyReceiverLocked()
        abandonAudioFocusLocked()
        if (player != null) {
            runCatching {
                if (player.isPlaying) {
                    player.stop()
                }
            }
            runCatching { player.reset() }
            runCatching { player.release() }
        }
    }

    private fun requestAudioFocusLocked(): Boolean {
        val manager = audioManager ?: return true
        if (hasAudioFocus) return true
        val request = audioFocusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setOnAudioFocusChangeListener(audioFocusChangeListener)
            .build()
            .also { audioFocusRequest = it }
        val result = runCatching { manager.requestAudioFocus(request) }
            .getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        hasAudioFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return hasAudioFocus
    }

    private fun abandonAudioFocusLocked() {
        val manager = audioManager ?: return
        val request = audioFocusRequest ?: return
        if (hasAudioFocus) {
            runCatching { manager.abandonAudioFocusRequest(request) }
            hasAudioFocus = false
        }
    }

    private fun registerBecomingNoisyReceiverLocked() {
        val ctx = appContext ?: return
        if (isNoisyReceiverRegistered) return
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        runCatching {
            ContextCompat.registerReceiver(
                ctx,
                becomingNoisyReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            isNoisyReceiverRegistered = true
        }
    }

    private fun unregisterBecomingNoisyReceiverLocked() {
        val ctx = appContext ?: return
        if (!isNoisyReceiverRegistered) return
        runCatching { ctx.unregisterReceiver(becomingNoisyReceiver) }
        isNoisyReceiverRegistered = false
    }

    private fun notifyPlaybackChanged(isPlaying: Boolean) {
        if (notifiedPlaying.compareAndSet(!isPlaying, isPlaying)) {
            onPlaybackChanged?.invoke(isPlaying)
        }
    }

    private companion object {
        const val PROGRESS_POLL_INTERVAL_MS = 200L
    }
}

package com.sentinel.recorder.audio

import android.media.AudioAttributes
import android.media.MediaPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class PlaybackState(
    val chunkId: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Int = 0,
    val durationMs: Int = 0,
    val error: String? = null
)

class WavAudioPlayer {

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private var mediaPlayer: MediaPlayer? = null
    private var progressJob: Job? = null

    fun togglePlay(chunkId: String, audioPath: String, scope: CoroutineScope) {
        val currentState = _state.value
        val existingPlayer = mediaPlayer

        if (currentState.chunkId == chunkId && existingPlayer != null) {
            if (currentState.isPlaying) {
                pauseCurrent(existingPlayer, chunkId)
            } else {
                resumeCurrent(existingPlayer, chunkId, currentState.durationMs, scope)
            }
            return
        }

        releasePlayerInternal()

        val audioFile = File(audioPath)
        if (!audioFile.exists() || !audioFile.isFile) {
            _state.value = PlaybackState(
                chunkId = chunkId,
                isPlaying = false,
                positionMs = 0,
                durationMs = 0,
                error = "Audio file not found: ${audioFile.name}"
            )
            return
        }

        try {
            val player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(audioFile.absolutePath)
                prepare()
            }

            val durationMs = player.duration.coerceAtLeast(0)

            player.setOnCompletionListener {
                releasePlayerInternal()
                _state.value = PlaybackState()
            }

            player.setOnErrorListener { _, what, extra ->
                releasePlayerInternal()
                _state.value = PlaybackState(
                    chunkId = chunkId,
                    isPlaying = false,
                    positionMs = 0,
                    durationMs = 0,
                    error = "Playback error ($what/$extra)"
                )
                true
            }

            mediaPlayer = player
            player.start()

            _state.value = PlaybackState(
                chunkId = chunkId,
                isPlaying = true,
                positionMs = 0,
                durationMs = durationMs,
                error = null
            )

            startProgressPolling(scope, chunkId, durationMs)
        } catch (e: Exception) {
            releasePlayerInternal()
            _state.value = PlaybackState(
                chunkId = chunkId,
                isPlaying = false,
                positionMs = 0,
                durationMs = 0,
                error = e.message ?: "Failed to play audio"
            )
        }
    }

    fun stop() {
        releasePlayerInternal()
        _state.value = PlaybackState()
    }

    fun release() {
        stop()
    }

    private fun pauseCurrent(player: MediaPlayer, chunkId: String) {
        progressJob?.cancel()
        progressJob = null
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
            error = null
        )
    }

    private fun resumeCurrent(
        player: MediaPlayer,
        chunkId: String,
        durationMs: Int,
        scope: CoroutineScope
    ) {
        try {
            player.start()
            val pos = runCatching { player.currentPosition.coerceAtLeast(0) }.getOrDefault(_state.value.positionMs)
            _state.value = _state.value.copy(
                chunkId = chunkId,
                isPlaying = true,
                positionMs = pos,
                durationMs = durationMs,
                error = null
            )
            startProgressPolling(scope, chunkId, durationMs)
        } catch (e: Exception) {
            releasePlayerInternal()
            _state.value = PlaybackState(
                chunkId = chunkId,
                isPlaying = false,
                positionMs = 0,
                durationMs = 0,
                error = e.message ?: "Failed to resume audio"
            )
        }
    }

    private fun startProgressPolling(
        scope: CoroutineScope,
        chunkId: String,
        durationMs: Int
    ) {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                val player = mediaPlayer ?: break
                val isPlaying = runCatching { player.isPlaying }.getOrDefault(false)
                if (!isPlaying) break
                val pos = runCatching { player.currentPosition.coerceAtLeast(0) }.getOrDefault(0)
                _state.value = _state.value.copy(
                    chunkId = chunkId,
                    isPlaying = true,
                    positionMs = pos,
                    durationMs = durationMs,
                    error = null
                )
                delay(PROGRESS_POLL_INTERVAL_MS)
            }
        }
    }

    private fun releasePlayerInternal() {
        progressJob?.cancel()
        progressJob = null
        val player = mediaPlayer
        mediaPlayer = null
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

    private companion object {
        const val PROGRESS_POLL_INTERVAL_MS = 200L
    }
}

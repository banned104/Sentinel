package com.sentinel.recorder.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.StatFs
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.sentinel.recorder.MainActivity
import com.sentinel.recorder.R
import com.sentinel.recorder.audio.AudioCaptureLoop
import com.sentinel.recorder.config.AppLocaleManager
import com.sentinel.recorder.logging.SentinelLogger
import com.sentinel.recorder.monitor.MetricsHistoryStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class HealthMonitor(
    private val context: Context,
    private val storageRoot: File,
    private val onMicRestored: () -> Unit = {},
    private val shouldCaptureBeRunning: () -> Boolean = { true },
    private val onAutoCleanupStorage: (suspend () -> Unit)? = null,
) {
    private data class StatusNotifyKey(
        val captureState: CaptureState,
        val micPreempted: Boolean,
        val micMuted: Boolean,
        val isReloading: Boolean,
        val modelsUnloadedIdle: Boolean,
        val languageMode: String,
    )

    private val notificationManager: NotificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val audioManager: AudioManager =
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val alertThrottleMap = ConcurrentHashMap<String, Long>()
    private val micPreemptedState = AtomicBoolean(false)
    private val alertNotificationSeq = AtomicInteger(ALERT_NOTIFICATION_BASE_ID)

    private val statusNotifyLock = Any()
    private val statusNotifyHandler = Handler(Looper.getMainLooper())
    private var lastStatusNotifyElapsedMs: Long = 0L
    private var lastStatusNotifyKey: StatusNotifyKey? = null
    private var pendingStatusUpdate: Pair<Int, SentinelStatus>? = null
    private var pendingStatusNotifyRunnable: Runnable? = null

    private var recordingCallback: AudioManager.AudioRecordingCallback? = null
    private var callbackThread: HandlerThread? = null
    private var watchdogJob: Job? = null
    private var resourceJob: Job? = null
    private var metricsSamplingJob: Job? = null

    init {
        ensureNotificationChannels()
    }

    fun ensureNotificationChannels() {
        ensureNotificationChannels(context, notificationManager)
    }

    fun buildStatusNotification(status: SentinelStatus): Notification {
        val lCtx = localizedCtx(context)
        val stateLabel = formatStateLabel(lCtx, status)
        val lastTimeStr = status.lastTranscriptTimeMs?.let { ts ->
            SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(ts))
        } ?: "--"

        val metricsLine1 = lCtx.getString(R.string.notif_status_line1, stateLabel, status.todayCount)
        val metricsLine2 = lCtx.getString(
            R.string.notif_status_line2,
            lastTimeStr,
            status.pendingTranscribeCount,
            status.pendingSyncCount,
        )

        val preview = status.lastTranscriptPreview
            .replace('\n', ' ')
            .replace('\r', ' ')
            .trim()
        val contentText = if (preview.isNotEmpty()) preview else metricsLine2
        val bigText = if (preview.isNotEmpty()) {
            val latestLine = lCtx.getString(R.string.notif_status_latest_prefix, preview)
            "$metricsLine1\n$metricsLine2\n$latestLine"
        } else {
            "$metricsLine1\n$metricsLine2"
        }

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(context, CHANNEL_STATUS)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(lCtx.getString(R.string.notif_status_title, stateLabel, status.todayCount))
            .setContentText(contentText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun buildStatusNotifyKey(status: SentinelStatus): StatusNotifyKey = StatusNotifyKey(
        captureState = status.captureState,
        micPreempted = status.micPreempted,
        micMuted = status.micMuted,
        isReloading = status.isReloading,
        modelsUnloadedIdle = status.modelsUnloadedIdle,
        languageMode = AppLocaleManager.readSavedLanguageMode(context),
    )

    fun refreshLocaleAndNotification(notificationId: Int, status: SentinelStatus) {
        ensureNotificationChannels()
        if (!canPostNotifications()) return
        val key = buildStatusNotifyKey(status)
        synchronized(statusNotifyLock) {
            pendingStatusUpdate = null
            pendingStatusNotifyRunnable?.let { statusNotifyHandler.removeCallbacks(it) }
            pendingStatusNotifyRunnable = null
            lastStatusNotifyElapsedMs = SystemClock.elapsedRealtime()
            lastStatusNotifyKey = key
        }
        postStatusNotificationNow(notificationId, status)
    }

    fun updateStatusNotification(notificationId: Int, status: SentinelStatus) {
        if (!canPostNotifications()) return
        val key = buildStatusNotifyKey(status)
        val nowElapsed = SystemClock.elapsedRealtime()
        val shouldSendImmediately: Boolean
        synchronized(statusNotifyLock) {
            val keyChanged = lastStatusNotifyKey != key
            val elapsed = nowElapsed - lastStatusNotifyElapsedMs
            if (lastStatusNotifyElapsedMs == 0L || keyChanged || elapsed >= STATUS_NOTIFY_INTERVAL_MS) {
                shouldSendImmediately = true
                pendingStatusUpdate = null
                pendingStatusNotifyRunnable?.let { statusNotifyHandler.removeCallbacks(it) }
                pendingStatusNotifyRunnable = null
                lastStatusNotifyElapsedMs = nowElapsed
                lastStatusNotifyKey = key
            } else {
                shouldSendImmediately = false
                pendingStatusUpdate = notificationId to status
                if (pendingStatusNotifyRunnable == null) {
                    val delayMs = (STATUS_NOTIFY_INTERVAL_MS - elapsed).coerceAtLeast(1L)
                    val runnable = Runnable { flushPendingStatusNotification() }
                    pendingStatusNotifyRunnable = runnable
                    statusNotifyHandler.postDelayed(runnable, delayMs)
                }
            }
        }
        if (shouldSendImmediately) {
            postStatusNotificationNow(notificationId, status)
        }
    }

    private fun flushPendingStatusNotification() {
        val pending = synchronized(statusNotifyLock) {
            pendingStatusNotifyRunnable = null
            val item = pendingStatusUpdate ?: return
            pendingStatusUpdate = null
            lastStatusNotifyElapsedMs = SystemClock.elapsedRealtime()
            lastStatusNotifyKey = buildStatusNotifyKey(item.second)
            item
        }
        postStatusNotificationNow(pending.first, pending.second)
    }

    private fun postStatusNotificationNow(notificationId: Int, status: SentinelStatus) {
        if (!canPostNotifications()) return
        try {
            notificationManager.notify(notificationId, buildStatusNotification(status))
        } catch (e: Exception) {
            Log.w(TAG, "Failed to update status notification", e)
        }
    }

    fun triggerAlert(title: String, message: String, strongVibration: Boolean = false) {
        SentinelRuntime.update { it.copy(lastAlert = "$title: $message") }
        vibrate(strong = strongVibration)

        if (!canPostNotifications()) {
            Log.w(TAG, "POST_NOTIFICATIONS not granted; alert recorded in runtime only: $title - $message")
            return
        }

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            1,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVibrate(if (strongVibration) STRONG_VIBRATION_PATTERN else SHORT_VIBRATION_PATTERN)
            .build()

        val id = alertNotificationSeq.getAndUpdate { current ->
            if (current >= ALERT_NOTIFICATION_MAX_ID) ALERT_NOTIFICATION_BASE_ID else current + 1
        }
        try {
            notificationManager.notify(id, notification)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to post alert notification", e)
        }
    }

    fun triggerThrottledAlert(
        alertKey: String,
        title: String,
        message: String,
        strongVibration: Boolean = false,
        cooldownMs: Long = DEFAULT_ALERT_COOLDOWN_MS,
    ) {
        val now = SystemClock.elapsedRealtime()
        val lastSent = alertThrottleMap[alertKey]
        if (lastSent != null && now - lastSent < cooldownMs) {
            return
        }
        alertThrottleMap[alertKey] = now
        triggerAlert(title, message, strongVibration)
    }

    fun postRecoveryNotification(title: String, message: String) {
        postRecoveryNotification(context, title, message)
    }

    fun start(scope: CoroutineScope, captureLoop: AudioCaptureLoop) {
        stop()
        registerMicPreemptionCallback(captureLoop)
        startWatchdog(scope, captureLoop)
        startResourceMonitor(scope)
        startMetricsSampler(scope)
    }

    fun stop() {
        watchdogJob?.cancel()
        watchdogJob = null

        resourceJob?.cancel()
        resourceJob = null

        metricsSamplingJob?.cancel()
        metricsSamplingJob = null

        synchronized(statusNotifyLock) {
            pendingStatusNotifyRunnable?.let { statusNotifyHandler.removeCallbacks(it) }
            pendingStatusNotifyRunnable = null
            pendingStatusUpdate = null
        }

        recordingCallback?.let { cb ->
            try {
                audioManager.unregisterAudioRecordingCallback(cb)
            } catch (e: Exception) {
                Log.w(TAG, "Error unregistering AudioRecordingCallback", e)
            }
        }
        recordingCallback = null

        callbackThread?.let { thread ->
            try {
                thread.quitSafely()
            } catch (e: Exception) {
                Log.w(TAG, "Error quitting audio callback thread", e)
            }
        }
        callbackThread = null
        micPreemptedState.set(false)
    }

    private fun registerMicPreemptionCallback(captureLoop: AudioCaptureLoop) {
        val thread = HandlerThread("sentinel-audio-cb").apply { start() }
        callbackThread = thread
        val handler = Handler(thread.looper)

        val callback = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>?) {
                val ourSessionId = captureLoop.audioSessionId()
                val list = configs.orEmpty()
                if (ourSessionId <= 0) {
                    if (micPreemptedState.get() && list.none { it.clientAudioSessionId != ourSessionId }) {
                        if (micPreemptedState.compareAndSet(true, false)) {
                            SentinelLogger.i(TAG, "External microphone released while capture inactive; restoring")
                            SentinelRuntime.update { it.copy(micPreempted = false) }
                            try {
                                onMicRestored()
                            } catch (e: Exception) {
                                Log.e(TAG, "Error in onMicRestored callback", e)
                            }
                        }
                    }
                    return
                }

                val ourConfig = list.firstOrNull { it.clientAudioSessionId == ourSessionId }
                val anotherClientRecording = list.any { it.clientAudioSessionId != ourSessionId }

                val isSilenced = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ourConfig?.isClientSilenced == true
                } else {
                    false
                }

                // On API 29+, rely primarily on isClientSilenced so transient gaps during restart()
                // do not falsely trigger mic preemption.
                val preemptedNow = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    isSilenced
                } else {
                    ourConfig == null && anotherClientRecording && captureLoop.isRunning()
                }
                val wasPreempted = micPreemptedState.getAndSet(preemptedNow)

                if (preemptedNow && !wasPreempted) {
                    SentinelLogger.w(
                        TAG,
                        "Microphone preempted (silenced=$isSilenced, anotherClient=$anotherClientRecording)",
                    )
                    SentinelRuntime.update { it.copy(micPreempted = true) }
                    val lCtx = localizedCtx(context)
                    triggerAlert(
                        title = lCtx.getString(R.string.notif_alert_mic_preempted_title),
                        message = lCtx.getString(R.string.notif_alert_mic_preempted_msg),
                    )
                } else if (!preemptedNow && wasPreempted) {
                    SentinelLogger.i(TAG, "Microphone focus restored; notifying service to rebuild AudioRecord")
                    SentinelRuntime.update { it.copy(micPreempted = false) }
                    try {
                        onMicRestored()
                    } catch (e: Exception) {
                        Log.e(TAG, "Error in onMicRestored callback", e)
                    }
                }
            }
        }
        recordingCallback = callback
        try {
            audioManager.registerAudioRecordingCallback(callback, handler)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register AudioRecordingCallback", e)
            thread.quitSafely()
            callbackThread = null
            recordingCallback = null
        }
    }

    private fun startWatchdog(scope: CoroutineScope, captureLoop: AudioCaptureLoop) {
        watchdogJob = scope.launch(Dispatchers.Default) {
            var consecutiveRestartFailures = 0
            var nextRetryElapsedMs = 0L
            var awaitingFrameAfterRestart = false
            var lastRestartCompletedElapsedMs = 0L

            while (isActive) {
                delay(WATCHDOG_INTERVAL_MS)

                if (!shouldCaptureBeRunning()) {
                    consecutiveRestartFailures = 0
                    nextRetryElapsedMs = 0L
                    awaitingFrameAfterRestart = false
                    continue
                }

                if (micPreemptedState.get()) {
                    if (!captureLoop.isRunning()) {
                        val ourSessionId = captureLoop.audioSessionId()
                        val activeConfigs = runCatching { audioManager.activeRecordingConfigurations }.getOrNull()
                        if (activeConfigs != null && activeConfigs.none { it.clientAudioSessionId != ourSessionId }) {
                            if (micPreemptedState.compareAndSet(true, false)) {
                                SentinelLogger.i(
                                    TAG,
                                    "Watchdog detected external microphone released while loop stopped; triggering recovery",
                                )
                                SentinelRuntime.update { it.copy(micPreempted = false) }
                                nextRetryElapsedMs = 0L
                                awaitingFrameAfterRestart = false
                                try {
                                    onMicRestored()
                                } catch (e: Exception) {
                                    Log.e(TAG, "Error in onMicRestored callback from watchdog", e)
                                }
                            }
                        }
                    }
                    continue
                }

                val nowElapsed = SystemClock.elapsedRealtime()
                val isLoopRunning = captureLoop.isRunning()
                val lastFrameElapsed = captureLoop.lastFrameElapsedMs()
                val elapsedSinceLastFrame = if (lastFrameElapsed > 0L) {
                    nowElapsed - lastFrameElapsed
                } else {
                    0L
                }
                val isStalled = isLoopRunning && lastFrameElapsed > 0L && elapsedSinceLastFrame > STREAM_STALL_THRESHOLD_MS

                if (!isLoopRunning || isStalled) {
                    if (nowElapsed < nextRetryElapsedMs) {
                        continue
                    }

                    val stalledWithoutNewFrame = isStalled &&
                        awaitingFrameAfterRestart &&
                        lastFrameElapsed <= lastRestartCompletedElapsedMs + POST_RESTART_FRAME_MARGIN_MS

                    if (stalledWithoutNewFrame) {
                        consecutiveRestartFailures += 1
                    }

                    val reason = if (!isLoopRunning) {
                        "AudioCaptureLoop stopped unexpectedly while capture should be running"
                    } else {
                        "Audio stream stalled for ${elapsedSinceLastFrame}ms"
                    }
                    SentinelLogger.w(TAG, "$reason; attempting restart")

                    val restarted = captureLoop.restart()
                    if (restarted) {
                        lastRestartCompletedElapsedMs = SystemClock.elapsedRealtime()
                        awaitingFrameAfterRestart = true
                        nextRetryElapsedMs = if (stalledWithoutNewFrame) {
                            lastRestartCompletedElapsedMs + backoffDelayForFailure(consecutiveRestartFailures)
                        } else {
                            0L
                        }
                        if (stalledWithoutNewFrame && consecutiveRestartFailures >= MAX_CONSECUTIVE_RESTARTS) {
                            SentinelRuntime.update { it.copy(captureState = CaptureState.ERROR) }
                            val lCtx = localizedCtx(context)
                            triggerThrottledAlert(
                                alertKey = ALERT_KEY_WATCHDOG_FAILURE,
                                title = lCtx.getString(R.string.notif_alert_watchdog_title),
                                message = lCtx.getString(
                                    R.string.notif_alert_watchdog_no_frame_msg,
                                    consecutiveRestartFailures,
                                ),
                                strongVibration = true,
                            )
                        }
                    } else {
                        awaitingFrameAfterRestart = false
                        consecutiveRestartFailures += 1
                        val backoffMs = backoffDelayForFailure(consecutiveRestartFailures)
                        nextRetryElapsedMs = SystemClock.elapsedRealtime() + backoffMs
                        SentinelLogger.w(
                            TAG,
                            "AudioCaptureLoop restart failed (count=$consecutiveRestartFailures), next retry in ${backoffMs}ms",
                        )
                        if (consecutiveRestartFailures >= MAX_CONSECUTIVE_RESTARTS) {
                            SentinelRuntime.update { it.copy(captureState = CaptureState.ERROR) }
                            val lCtx = localizedCtx(context)
                            triggerThrottledAlert(
                                alertKey = ALERT_KEY_WATCHDOG_FAILURE,
                                title = lCtx.getString(R.string.notif_alert_watchdog_title),
                                message = lCtx.getString(
                                    R.string.notif_alert_watchdog_restart_fail_msg,
                                    consecutiveRestartFailures,
                                ),
                                strongVibration = true,
                            )
                        }
                    }
                } else {
                    val frameVerified = !awaitingFrameAfterRestart ||
                        lastFrameElapsed > lastRestartCompletedElapsedMs + POST_RESTART_FRAME_MARGIN_MS
                    if (frameVerified) {
                        if (consecutiveRestartFailures > 0 || awaitingFrameAfterRestart) {
                            SentinelLogger.i(
                                TAG,
                                "Audio stream healthy (previousFailures=$consecutiveRestartFailures)",
                            )
                        }
                        consecutiveRestartFailures = 0
                        nextRetryElapsedMs = 0L
                        awaitingFrameAfterRestart = false
                        if (SentinelRuntime.status.value.captureState == CaptureState.ERROR) {
                            SentinelRuntime.update { it.copy(captureState = CaptureState.LISTENING) }
                        }
                    }
                }
            }
        }
    }

    private fun backoffDelayForFailure(failureCount: Int): Long {
        val idx = (failureCount - 1).coerceIn(0, WATCHDOG_BACKOFF_DELAYS_MS.lastIndex)
        return WATCHDOG_BACKOFF_DELAYS_MS[idx]
    }

    private fun startResourceMonitor(scope: CoroutineScope) {
        resourceJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(RESOURCE_CHECK_INTERVAL_MS)
                checkBattery()
                checkStorage()
                checkBacklog()
            }
        }
    }

    private fun startMetricsSampler(scope: CoroutineScope) {
        metricsSamplingJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                try {
                    MetricsHistoryStore.recordNow(context, storageRoot)
                } catch (e: Exception) {
                    Log.w(TAG, "Metrics sampling failed", e)
                }
                delay(METRICS_SAMPLE_INTERVAL_MS)
            }
        }
    }

    private fun checkBattery() {
        try {
            val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                ?: return
            val level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val status = batteryIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            if (level < 0 || scale <= 0) return

            val pct = (level * 100) / scale
            val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL

            if (pct < LOW_BATTERY_PERCENT && !isCharging) {
                val lCtx = localizedCtx(context)
                triggerThrottledAlert(
                    alertKey = ALERT_KEY_LOW_BATTERY,
                    title = lCtx.getString(R.string.notif_alert_low_battery_title),
                    message = lCtx.getString(R.string.notif_alert_low_battery_msg, pct),
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Battery check failed", e)
        }
    }

    private suspend fun checkStorage() {
        try {
            if (!storageRoot.exists()) {
                storageRoot.mkdirs()
            }
            var availableBytes = StatFs(storageRoot.absolutePath).availableBytes
            val cleanupCallback = onAutoCleanupStorage
            if (availableBytes < MIN_FREE_STORAGE_BYTES && cleanupCallback != null) {
                runCatching { cleanupCallback.invoke() }
                    .onFailure { Log.w(TAG, "Auto storage cleanup failed", it) }
                availableBytes = StatFs(storageRoot.absolutePath).availableBytes
            }
            if (availableBytes < MIN_FREE_STORAGE_BYTES) {
                val availableMb = availableBytes / (1024L * 1024L)
                val lCtx = localizedCtx(context)
                triggerThrottledAlert(
                    alertKey = ALERT_KEY_LOW_STORAGE,
                    title = lCtx.getString(R.string.notif_alert_low_storage_title),
                    message = lCtx.getString(R.string.notif_alert_low_storage_msg, availableMb),
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Storage check failed", e)
        }
    }

    private fun checkBacklog() {
        val pendingCount = SentinelRuntime.status.value.pendingTranscribeCount
        if (pendingCount > BACKLOG_ALERT_THRESHOLD) {
            val lCtx = localizedCtx(context)
            triggerThrottledAlert(
                alertKey = ALERT_KEY_BACKLOG,
                title = lCtx.getString(R.string.notif_alert_backlog_title),
                message = lCtx.getString(R.string.notif_alert_backlog_msg, pendingCount),
            )
        }
    }

    private fun vibrate(strong: Boolean) {
        vibrate(context, strong)
    }

    private fun canPostNotifications(): Boolean = canPostNotifications(context)

    private fun formatStateLabel(lCtx: Context, status: SentinelStatus): String {
        if (status.captureState == CaptureState.ERROR || status.micPreempted) {
            return if (status.micPreempted) {
                lCtx.getString(R.string.notif_state_mic_preempted)
            } else {
                lCtx.getString(R.string.notif_state_error)
            }
        }
        if (status.micMuted) {
            return lCtx.getString(R.string.notif_state_mic_muted)
        }
        return when (status.captureState) {
            CaptureState.STARTING -> lCtx.getString(R.string.notif_state_starting)
            CaptureState.RECORDING -> lCtx.getString(R.string.notif_state_recording)
            CaptureState.TRANSCRIBING -> lCtx.getString(R.string.notif_state_transcribing)
            CaptureState.LISTENING -> if (status.isTranscribing) {
                lCtx.getString(R.string.notif_state_transcribing)
            } else {
                lCtx.getString(R.string.notif_state_listening)
            }
            CaptureState.STOPPED -> lCtx.getString(R.string.notif_state_stopped)
            CaptureState.ERROR -> lCtx.getString(R.string.notif_state_error)
        }
    }

    companion object {
        private const val TAG = "HealthMonitor"

        const val CHANNEL_STATUS = "sentinel_status"
        const val CHANNEL_ALERTS = "sentinel_alerts"
        const val EXTRA_AUTO_START_CAPTURE = "com.sentinel.recorder.extra.AUTO_START_CAPTURE"

        private const val ALERT_NOTIFICATION_BASE_ID = 2000
        private const val ALERT_NOTIFICATION_MAX_ID = 2050
        private const val RECOVERY_NOTIFICATION_ID = 2099

        private const val WATCHDOG_INTERVAL_MS = 5_000L
        private const val STREAM_STALL_THRESHOLD_MS = 10_000L
        private const val POST_RESTART_FRAME_MARGIN_MS = 500L
        private const val MAX_CONSECUTIVE_RESTARTS = 3
        private val WATCHDOG_BACKOFF_DELAYS_MS = longArrayOf(5_000L, 15_000L, 30_000L, 60_000L)

        private const val STATUS_NOTIFY_INTERVAL_MS = 1_500L

        private const val RESOURCE_CHECK_INTERVAL_MS = 60_000L
        private const val METRICS_SAMPLE_INTERVAL_MS = 30_000L
        private const val LOW_BATTERY_PERCENT = 15
        private const val MIN_FREE_STORAGE_BYTES = 1_073_741_824L // 1 GB
        private const val BACKLOG_ALERT_THRESHOLD = 20
        private const val DEFAULT_ALERT_COOLDOWN_MS = 15 * 60 * 1000L // 15 min

        private const val ALERT_KEY_WATCHDOG_FAILURE = "watchdog_failure"
        private const val ALERT_KEY_LOW_BATTERY = "low_battery"
        private const val ALERT_KEY_LOW_STORAGE = "low_storage"
        private const val ALERT_KEY_BACKLOG = "transcribe_backlog"

        private val SHORT_VIBRATION_PATTERN = longArrayOf(0L, 200L, 120L, 200L)
        private val STRONG_VIBRATION_PATTERN = longArrayOf(0L, 400L, 150L, 400L, 150L, 500L)

        fun postRecoveryNotification(context: Context, title: String, message: String) {
            val appContext = context.applicationContext ?: context
            SentinelLogger.w(TAG, "Posting recovery notification: $title - $message")
            SentinelRuntime.update { it.copy(lastAlert = "$title: $message") }
            vibrate(appContext, strong = true)

            if (!canPostNotifications(appContext)) {
                Log.w(TAG, "POST_NOTIFICATIONS not granted; recovery notification skipped")
                return
            }

            val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            ensureNotificationChannels(appContext, manager)

            val launchIntent = Intent(appContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_AUTO_START_CAPTURE, true)
            }
            val pendingIntent = PendingIntent.getActivity(
                appContext,
                RECOVERY_NOTIFICATION_ID,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val notification = NotificationCompat.Builder(appContext, CHANNEL_ALERTS)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVibrate(STRONG_VIBRATION_PATTERN)
                .build()

            try {
                manager.notify(RECOVERY_NOTIFICATION_ID, notification)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to post recovery notification", e)
            }
        }

        private fun localizedCtx(ctx: Context): Context =
            AppLocaleManager.wrapContext(ctx, AppLocaleManager.readSavedLanguageMode(ctx))

        private fun ensureNotificationChannels(context: Context, manager: NotificationManager) {
            val lCtx = localizedCtx(context)
            val statusChannel = NotificationChannel(
                CHANNEL_STATUS,
                lCtx.getString(R.string.notif_channel_status_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = lCtx.getString(R.string.notif_channel_status_desc)
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }

            val alertsChannel = NotificationChannel(
                CHANNEL_ALERTS,
                lCtx.getString(R.string.notif_channel_alerts_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = lCtx.getString(R.string.notif_channel_alerts_desc)
                enableVibration(true)
                vibrationPattern = SHORT_VIBRATION_PATTERN
            }

            manager.createNotificationChannel(statusChannel)
            manager.createNotificationChannel(alertsChannel)
        }

        private fun canPostNotifications(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        }

        private fun vibrate(context: Context, strong: Boolean) {
            try {
                val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                    manager?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                } ?: return

                if (!vibrator.hasVibrator()) return

                val pattern = if (strong) STRONG_VIBRATION_PATTERN else SHORT_VIBRATION_PATTERN
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } catch (e: Exception) {
                Log.w(TAG, "Vibration failed", e)
            }
        }
    }
}

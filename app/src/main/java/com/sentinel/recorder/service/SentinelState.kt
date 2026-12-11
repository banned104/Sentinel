package com.sentinel.recorder.service

import com.sentinel.recorder.asr.ModelCheckResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class CaptureState {
    STOPPED,
    STARTING,
    LISTENING,
    RECORDING,
    TRANSCRIBING,
    ERROR,
}

data class SentinelStatus(
    val captureState: CaptureState = CaptureState.STOPPED,
    val isTranscribing: Boolean = false,
    val isReloading: Boolean = false,
    val todayCount: Int = 0,
    val pendingTranscribeCount: Int = 0,
    val pendingSyncCount: Int = 0,
    val lastTranscriptTimeMs: Long? = null,
    val lastTranscriptPreview: String = "",
    val modelCheck: ModelCheckResult? = null,
    val lastAlert: String? = null,
    val micPreempted: Boolean = false,
    val activeVadModel: String = "",
    val activeAsrModel: String = "",
    val activeSpeakerMode: String = "off",
    val averageRtf: Float? = null,
    val lastInferenceMs: Long? = null,
    val micMuted: Boolean = false,
    val modelsUnloadedIdle: Boolean = false,
    val lastExitSummary: String? = null,
    val backgroundRestricted: Boolean = false,
)

object SentinelRuntime {
    private val _status = MutableStateFlow(SentinelStatus())
    val status: StateFlow<SentinelStatus> = _status.asStateFlow()

    fun update(transform: (SentinelStatus) -> SentinelStatus) {
        _status.update(transform)
    }

    fun resetToStopped(modelCheck: ModelCheckResult? = null) {
        _status.update {
            it.copy(
                captureState = CaptureState.STOPPED,
                isTranscribing = false,
                isReloading = false,
                micPreempted = false,
                micMuted = false,
                modelCheck = modelCheck ?: it.modelCheck,
            )
        }
    }
}

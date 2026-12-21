package com.keyboardwander.ipc

/**
 * Single source of truth for cross-process voice IPC constants shared by
 * :ime (air-gapped), :offline_ai (isolated voice process), and :app-settings.
 */
object VoiceContract {
    const val PROTOCOL_VERSION = 4
    const val SERVICE_CLASS_NAME = "com.keyboardwander.offlineai.OfflineVoiceService"

    // Session lifecycle states reported via IVoiceCallback.onStateChanged()
    const val STATE_IDLE = 0
    const val STATE_LOADING = 1
    const val STATE_LISTENING = 2
    const val STATE_TRANSCRIBING = 3
    const val STATE_PAUSED_MANUAL = 4
    const val STATE_CLOSED_SILENCE_TIMEOUT = 5

    // Transcript phases reported via IVoiceCallback.onTranscript()
    const val PHASE_PARTIAL = 0
    const val PHASE_FINAL_REPLACE = 1

    // Error codes reported via IVoiceCallback.onError()
    const val ERR_NO_MIC_PERM = 1
    const val ERR_MODEL_MISSING = 2
    const val ERR_AUDIO_ZERO_BLOCKED = 3
    const val ERR_FGS_DENIED = 4
    const val ERR_ENGINE_ERR = 5
    const val DETAIL_SERVICE_RESTARTING = "service_restarting"

    // Audio metering cadence & countdown window (~16.7 Hz keeps waveform fluid while cutting Binder IPC)
    const val LEVEL_EMIT_INTERVAL_MS = 60L
    const val SYSTEM_RMS_EMIT_INTERVAL_MS = 40L
    const val SILENCE_COUNTDOWN_WINDOW_MS = 3_500L
}

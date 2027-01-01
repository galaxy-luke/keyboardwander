package com.keyboardwander.ipc;

// Versioned forward-compatible voice callback (continuous listening, live partial preview, Silero VAD noise filter & 8s silence auto-stop).
oneway interface IVoiceCallback {
    // phase: 0 = PARTIAL (live preview while speaking), 1 = FINAL_REPLACE (committed utterance)
    // engineMode: 1 = X-ASR (Mid/default), 3 = Qwen3-ASR (Flagship), 4 = GOOGLE_SYSTEM (opt-in)
    void onTranscript(
        long sessionNonce,
        int utteranceId,
        int revisionSeq,
        int phase,
        int engineMode,
        String displayText,
        long ttftMs
    );

    // state (VoiceContract.STATE_*):
    //   0 = IDLE, 1 = LOADING, 2 = LISTENING, 3 = TRANSCRIBING,
    //   4 = PAUSED_MANUAL (user paused), 5 = CLOSED_SILENCE_TIMEOUT (auto-closed after continuous silence)
    void onStateChanged(long sessionNonce, int state);

    // Live sound level (0..100), Silero VAD human-speech flag, and remaining silence seconds before auto-stop.
    void onAudioLevel(long sessionNonce, int level0To100, boolean speechDetected, int silenceRemainingSec);

    // errorCode: 1 = NO_MIC_PERM, 2 = MODEL_MISSING, 3 = AUDIO_ZERO_BLOCKED, 4 = FGS_DENIED, 5 = ENGINE_ERR
    void onError(long sessionNonce, int errorCode, String detail);
}

package com.keyboardwander.ipc;

import com.keyboardwander.ipc.IVoiceCallback;

// Protocol v4 IPC contract between :ime (air-gapped) and :offline_ai (isolated process).
// See VoiceContract.kt for canonical state, error, phase, and protocol constants.
interface IVoiceService {
    int getProtocolVersion();

    // Quietly preloads VAD + recognizer into :offline_ai RAM so mic start has 0ms model-load lag.
    oneway void prewarm(int engineMode, int vadThresholdX100);

    // Starts a continuous voice session (offline PCM + Silero VAD, or opt-in Google System SpeechRecognizer).
    // engineMode: 1 = ZIPFORMER_CTC (Apache-2.0, Mid/default), 3 = FIRERED_CTC (Apache-2.0, High), 4 = GOOGLE_SYSTEM (opt-in)
    // silenceTimeoutSec: auto-close after N continuous seconds with zero human speech (default 8)
    // vadThresholdX100: 40 (relaxed) / 55 (standard) / 70 (strong noise filter)
    boolean startSession(
        long sessionNonce,
        int engineMode,
        boolean convertToTaiwanTrad,
        int silenceTimeoutSec,
        int vadThresholdX100,
        IVoiceCallback callback
    );

    // User manually intervened (typed a key / tapped candidate) while listening:
    // cleanly resets current utterance buffer without stopping continuous listening.
    oneway void interruptCurrentUtterance(long sessionNonce);

    // Gracefully finishes current utterance and pauses mic.
    oneway void finishSession(long sessionNonce);

    // Hard kill-switch (password box entered / user closed voice bar):
    // immediately stops AudioRecord + AudioEffects, wipes native PCM, drops foreground notification (<50ms).
    oneway void killAudioSession(long sessionNonce, String reason);

    // Returns zero-PII diagnostic counters JSON.
    String getStatusJson();
}

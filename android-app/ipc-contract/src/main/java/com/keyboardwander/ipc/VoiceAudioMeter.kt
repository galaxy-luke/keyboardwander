package com.keyboardwander.ipc

import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Pure, unit-testable audio metering, noise-floor gating, and silence-countdown helpers
 * shared across all voice engines (Zipformer-CTC, Whisper-small, FireRedASR2-CTC, Google System SpeechRecognizer).
 */
object VoiceAudioMeter {
    const val PCM_NOISE_FLOOR_RMS = 0.012f
    const val PCM_SOFT_CEILING_RMS = 0.022f
    const val PCM_PRELOAD_SPEECH_RMS = 0.025f
    const val PCM_VAD_OVERRIDE_RMS = 0.045f

    /** Level threshold (~3.6 dB) to consider Google SpeechRecognizer audio active for silence timeout reset. */
    const val SYSTEM_RMS_ACTIVE_LEVEL = 30

    /** Level threshold (~2.5 dB) for live equalizer speech animation once utterance is active. */
    const val SYSTEM_RMS_LIVE_WAVE_LEVEL = 22

    /** Quiet floor below which idle ambient sound keeps the equalizer baseline flat. */
    const val WAVE_QUIET_FLOOR_LEVEL = 14

    /**
     * Maps normalized PCM RMS (0.0..1.0) to a noise-gated perceptual 0..100 meter:
     *  - Ambient silence / unclear murmur (<= 0.012) stays softly in 0..10 (tiny gentle wave).
     *  - Soft / unclear audio (0.012..0.022) stays low in 10..22.
     *  - Clear speech (> 0.022) expands perceptually across 24..100 for bold vertical bounce.
     */
    fun computePerceptualPcmLevel(rms: Float): Int {
        if (!rms.isFinite() || rms <= 0f) return 0
        if (rms <= PCM_NOISE_FLOOR_RMS) {
            return ((rms / PCM_NOISE_FLOOR_RMS) * 10f).toInt().coerceIn(0, 10)
        }
        if (rms <= PCM_SOFT_CEILING_RMS) {
            val t = (rms - PCM_NOISE_FLOOR_RMS) / (PCM_SOFT_CEILING_RMS - PCM_NOISE_FLOOR_RMS)
            return (10f + t * 12f).toInt().coerceIn(10, 22)
        }
        val norm = ((rms - PCM_SOFT_CEILING_RMS) / 0.14f).coerceIn(0f, 1f)
        return (24f + norm.pow(0.62f) * 76f).toInt().coerceIn(24, 100)
    }

    /**
     * Adaptive PCM RMS meter relative to tracked room ambient floor so steady indoor noise
     * stays flat in 0..10 (below [WAVE_QUIET_FLOOR_LEVEL]) while real speech expands boldly across 24..100.
     */
    fun computeAdaptivePcmLevel(rms: Float, ambientRms: Float): Int {
        if (!rms.isFinite() || rms <= 0f) return 0
        val safeAmbient = if (ambientRms.isFinite()) ambientRms.coerceIn(0.004f, 0.025f) else 0.008f
        val quietCeiling = maxOf(PCM_NOISE_FLOOR_RMS, safeAmbient * 1.45f)
        if (rms <= quietCeiling) {
            return ((rms / quietCeiling) * 10f).toInt().coerceIn(0, 10)
        }
        val excess = rms - quietCeiling
        val norm = (excess / 0.13f).coerceIn(0f, 1f)
        return (24f + norm.pow(0.62f) * 76f).toInt().coerceIn(24, 100)
    }

    /**
     * Maps Android SpeechRecognizer rmsdB (~ -2..10 dB) with ambient floor gating so
     * room hum (<= 2.2 dB) stays gently in 0..12 while real speech expands boldly across 18..100.
     */
    fun computeSystemRmsLevel(rmsdB: Float): Int {
        if (!rmsdB.isFinite()) return 0
        if (rmsdB <= 2.2f) {
            val t = ((rmsdB + 2.0f) / 4.2f).coerceIn(0f, 1f)
            return (t * 12f).toInt().coerceIn(0, 12)
        }
        val norm = ((rmsdB - 2.2f) / 7.3f).coerceIn(0f, 1f)
        return (18f + norm.pow(0.65f) * 82f).toInt().coerceIn(18, 100)
    }

    /**
     * Adaptive SpeechRecognizer rmsdB mapper relative to tracked room ambient floor so quiet
     * devices/mics (e.g. rmsdB peaking at 1.0..2.0 dB over -1.5 dB room noise) still drive crisp
     * live equalizer dynamics while steady ambient hum stays flat in 0..10.
     */
    fun computeAdaptiveSystemRmsLevel(rmsdB: Float, ambientRmsDb: Float): Int {
        if (!rmsdB.isFinite()) return 0
        val absLevel = computeSystemRmsLevel(rmsdB)
        val safeAmbient = if (ambientRmsDb.isFinite()) ambientRmsDb.coerceIn(-2.0f, 4.5f) else 0.0f
        val delta = rmsdB - safeAmbient
        if (delta <= 1.2f && rmsdB <= 2.2f) {
            return absLevel.coerceAtMost(10)
        }
        val relLevel = if (delta > 1.2f) {
            (24f + ((delta - 1.2f) / 5.3f).coerceIn(0f, 1f).pow(0.62f) * 76f).toInt().coerceIn(24, 100)
        } else {
            0
        }
        return maxOf(absLevel, relLevel).coerceIn(0, 100)
    }

    /**
     * Decides whether a PCM frame represents human speech without letting steady room noise
     * bypass Silero VAD or fight the low-amplitude wave band:
     *  - When Silero VAD is active: trust VAD, allowing override only on unmistakably loud speech (> 0.045).
     *  - Before VAD loads: require RMS > 0.025 (strictly above the 0.022 soft/unclear ceiling).
     */
    fun isPcmSpeechActive(rms: Float, vadReady: Boolean, vadDetected: Boolean): Boolean {
        if (!rms.isFinite() || rms <= 0f) return false
        return if (vadReady) {
            vadDetected || rms > PCM_VAD_OVERRIDE_RMS
        } else {
            rms > PCM_PRELOAD_SPEECH_RMS
        }
    }

    /** Computes ceiling remaining silence seconds for offline Zipformer-CTC / Whisper-small / FireRedASR2-CTC engines. */
    fun computeSilenceRemainingSec(silenceElapsedMs: Long, silenceTimeoutMs: Long): Int {
        val remMs = (silenceTimeoutMs - silenceElapsedMs).coerceAtLeast(0L)
        return ((remMs + 999L) / 1000L).toInt()
    }

    /** Active speech span in PCM samples after trimming leading/trailing silence with head/tail padding. */
    data class ActiveSpeechRange(
        val startSample: Int,
        val endSampleExclusive: Int,
        val activeSpeechMs: Long,
    )

    /**
     * Locates the first and last 16ms frames whose RMS exceeds an adaptive ambient floor threshold,
     * then expands outward by [headPadMs] / [tailPadMs] to preserve consonant onsets and releases.
     */
    fun findActiveSpeechRange(
        samples: FloatArray,
        length: Int = samples.size,
        sampleRate: Int = 16_000,
        ambientRms: Float = 0.008f,
        headPadMs: Int = 160,
        tailPadMs: Int = 220,
    ): ActiveSpeechRange? {
        val validLen = length.coerceIn(0, samples.size)
        if (validLen <= 0 || sampleRate <= 0) return null
        val safeAmbient = if (ambientRms.isFinite()) ambientRms.coerceIn(0.004f, 0.025f) else 0.008f
        val threshold = maxOf(0.008f, safeAmbient * 1.35f)
        val frameSize = (sampleRate * 16 / 1000).coerceAtLeast(1)

        var firstActive = -1
        var lastActiveEnd = -1
        var pos = 0
        while (pos < validLen) {
            val frameEnd = minOf(pos + frameSize, validLen)
            var sqSum = 0.0
            for (i in pos until frameEnd) {
                val f = samples[i]
                if (f.isFinite()) {
                    sqSum += (f * f)
                }
            }
            val rms = sqrt(sqSum / (frameEnd - pos)).toFloat()
            if (rms >= threshold) {
                if (firstActive < 0) firstActive = pos
                lastActiveEnd = frameEnd
            }
            pos = frameEnd
        }
        if (firstActive < 0) return null

        val activeSpeechMs = ((lastActiveEnd - firstActive).toLong() * 1000L) / sampleRate
        val headPad = ((sampleRate.toLong() * headPadMs.coerceAtLeast(0)) / 1000L).toInt()
        val tailPad = ((sampleRate.toLong() * tailPadMs.coerceAtLeast(0)) / 1000L).toInt()
        val start = (firstActive - headPad).coerceAtLeast(0)
        val end = (lastActiveEnd + tailPad).coerceAtMost(validLen)
        return ActiveSpeechRange(
            startSample = start,
            endSampleExclusive = end,
            activeSpeechMs = activeSpeechMs,
        )
    }

    /** Computes 0..3 countdown seconds (or -1 outside the final window) for Google System SpeechRecognizer. */
    fun computeGoogleCountdownSec(speechSeen: Boolean, silentMs: Long, silenceTimeoutMs: Long): Int {
        if (speechSeen || silentMs <= silenceTimeoutMs - VoiceContract.SILENCE_COUNTDOWN_WINDOW_MS) {
            return -1
        }
        return computeSilenceRemainingSec(silentMs, silenceTimeoutMs).coerceIn(0, 3)
    }
}

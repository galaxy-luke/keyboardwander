package com.keyboardwander.offlineai

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.NoiseSuppressor
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * Hardware-assisted 16kHz mono PCM capture pipeline with lock-free init/stop signaling
 * and zero-retention PCM scrubbing helpers shared across Zipformer-CTC, Whisper-small, and FireRedASR2-CTC sessions.
 */
internal class PcmAudioCapturer(
    private val sessionLock: Any,
    private val recording: AtomicBoolean,
) {
    data class FrameStats(
        val rms: Float,
        val nonZeroSamples: Int,
    )

    private class CaptureHandle(
        val rec: AudioRecord,
        val ns: NoiseSuppressor?,
    ) {
        val stopReleaseLock = Any()
        @Volatile var released = false
    }

    private var activeHandle: CaptureHandle? = null

    /** Constructs AudioRecord + optional NoiseSuppressor and starts recording OUTSIDE [sessionLock]. */
    fun startRecording(isCancelled: () -> Boolean): AudioRecord? {
        if (isCancelled()) return null
        val sampleRate = VoiceModelStore.SAMPLE_RATE
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(sampleRate / 4 * 2)
        val rec = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf * 4,
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { rec.release() }
            return null
        }
        if (isCancelled()) {
            runCatching { rec.release() }
            return null
        }
        val ns = runCatching {
            if (NoiseSuppressor.isAvailable()) {
                NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true }
            } else {
                null
            }
        }.getOrNull()
        val handle = CaptureHandle(rec, ns)
        var cancelledBeforePublish = false
        synchronized(sessionLock) {
            if (isCancelled()) {
                cancelledBeforePublish = true
            } else {
                activeHandle = handle
                recording.set(true)
            }
        }
        if (cancelledBeforePublish) {
            runCatching { ns?.release() }
            runCatching { rec.release() }
            return null
        }
        val started = synchronized(handle.stopReleaseLock) {
            if (handle.released || isCancelled()) {
                false
            } else {
                runCatching {
                    handle.rec.startRecording()
                    true
                }.getOrDefault(false)
            }
        }
        if (!started || isCancelled()) {
            releaseOnCaptureThread()
            return null
        }
        return handle.rec
    }

    /** Called under [sessionLock]: clears recording state and returns a non-releasing stop runnable for off-lock execution. */
    fun detachStopSignalLocked(): Runnable? {
        recording.set(false)
        val h = activeHandle ?: return null
        return Runnable {
            synchronized(h.stopReleaseLock) {
                if (!h.released) {
                    runCatching { h.rec.stop() }
                }
            }
        }
    }

    /** Called EXCLUSIVELY on captureWorker (in normal stop & finally) once rec.read() has exited! */
    fun releaseOnCaptureThread() {
        val h: CaptureHandle?
        synchronized(sessionLock) {
            recording.set(false)
            h = activeHandle
            activeHandle = null
        }
        if (h != null) {
            synchronized(h.stopReleaseLock) {
                if (!h.released) {
                    h.released = true
                    runCatching { h.ns?.release() }
                    runCatching { h.rec.stop() }
                    runCatching { h.rec.release() }
                }
            }
        }
    }

    companion object {
        /** Converts PCM16 shorts to normalized [-1, 1] floats and computes RMS + non-zero count in one pass. */
        fun pcm16ToFloatsAndRms(shorts: ShortArray, count: Int, outFloats: FloatArray): FrameStats {
            var sqSum = 0.0
            var nonZero = 0
            for (i in 0 until count) {
                val s = shorts[i]
                if (s.toInt() != 0) nonZero++
                val f = s / 32768.0f
                outFloats[i] = f
                sqSum += (f * f)
            }
            val rms = sqrt(sqSum / count.coerceAtLeast(1)).toFloat()
            return FrameStats(rms = rms, nonZeroSamples = nonZero)
        }

        /** Retains only the trailing [keepSamples] pre-roll window and scrubs discarded audio via volatile wipe. */
        fun compactPreRoll(buf: FloatArray, currentLen: Int, keepSamples: Int): Int {
            if (currentLen <= keepSamples) return currentLen
            val keep = buf.copyOfRange(currentLen - keepSamples, currentLen)
            NativePcmWipe.scrub(buf, currentLen)
            System.arraycopy(keep, 0, buf, 0, keepSamples)
            NativePcmWipe.scrub(keep)
            return keepSamples
        }
    }
}

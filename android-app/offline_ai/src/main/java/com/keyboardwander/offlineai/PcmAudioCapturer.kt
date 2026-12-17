package com.keyboardwander.offlineai

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * Hardware-assisted 16kHz mono PCM capture pipeline with safe cross-thread stop signaling
 * and zero-retention PCM scrubbing helpers shared across Whisper, Zipformer, and Hybrid sessions.
 */
internal class PcmAudioCapturer(
    private val sessionLock: Any,
    private val recording: AtomicBoolean,
) {
    data class FrameStats(
        val rms: Float,
        val nonZeroSamples: Int,
    )

    private var audioRecord: AudioRecord? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var gainControl: AutomaticGainControl? = null

    /** Must be called under [sessionLock] on the capture thread. */
    fun startRecordingLocked(): AudioRecord? {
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
            minBuf * 2,
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return null
        }
        val sid = rec.audioSessionId
        runCatching {
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(sid)?.apply { enabled = true }
            }
        }
        runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(sid)?.apply { enabled = true }
            }
        }
        runCatching {
            if (AutomaticGainControl.isAvailable()) {
                gainControl = AutomaticGainControl.create(sid)?.apply { enabled = true }
            }
        }
        audioRecord = rec
        recording.set(true)
        rec.startRecording()
        return rec
    }

    /** Safe to call from Binder threads under [sessionLock]: unblocks rec.read() without releasing cross-thread. */
    fun requestStopNonReleasingLocked() {
        recording.set(false)
        runCatching { audioRecord?.stop() }
    }

    /** Called EXCLUSIVELY on captureWorker (in normal stop & finally) once rec.read() has exited! */
    fun releaseOnCaptureThread() {
        val rec: AudioRecord?
        val ns: NoiseSuppressor?
        val ec: AcousticEchoCanceler?
        val agc: AutomaticGainControl?
        synchronized(sessionLock) {
            recording.set(false)
            rec = audioRecord; audioRecord = null
            ns = noiseSuppressor; noiseSuppressor = null
            ec = echoCanceler; echoCanceler = null
            agc = gainControl; gainControl = null
        }
        runCatching { ns?.release() }
        runCatching { ec?.release() }
        runCatching { agc?.release() }
        if (rec != null) {
            runCatching { rec.stop() }
            runCatching { rec.release() }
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

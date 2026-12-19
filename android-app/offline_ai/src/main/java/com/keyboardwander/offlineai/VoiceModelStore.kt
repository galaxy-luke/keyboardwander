package com.keyboardwander.offlineai

import android.content.res.AssetManager
import android.os.SystemClock
import com.k2fsa.sherpa.onnx.OfflineFireRedAsrCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.OfflineZipformerCtcModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.VoiceTranscriptGuard
import java.io.File
import kotlin.math.abs

/**
 * Thread-safe native sherpa-onnx model lifecycle manager for the unified 3-tier offline voice engines
 * (Zipformer-CTC 2025, Whisper-small int8, FireRedASR2-CTC zh_en) plus Silero VAD.
 * Holds at most ONE offline recognizer resident in RAM at any time.
 */
internal class VoiceModelStore(
    private val assets: AssetManager,
) {
    companion object {
        const val SAMPLE_RATE = 16_000
        const val VAD_WINDOW = 512 // 32ms at 16kHz (required by Silero VAD)
    }

    private val offlineLock = Any()
    private val vadLock = Any()

    private var offlineRecognizer: OfflineRecognizer? = null
    private var loadedEngineMode: Int = 0
    @Volatile private var loadedEngineModeVolatile: Int = 0
    private var vad: Vad? = null
    private var loadedVadThreshold = -1f
    @Volatile private var vadLoadedVolatile: Boolean = false
    @Volatile private var loadedVadThresholdVolatile: Float = -1f

    @Volatile var lastTtftMs: Long = 0L
        private set
    @Volatile var lastRtfX100: Int = 0
        private set

    fun isOfflineLoadedFor(engineMode: Int): Boolean =
        engineMode != 0 && loadedEngineModeVolatile == engineMode

    fun isVadLoaded(): Boolean = vadLoadedVolatile

    fun isVadLoadedFor(threshold: Float): Boolean =
        vadLoadedVolatile && abs(loadedVadThresholdVolatile - threshold) < 0.01f

    fun acceptVadWaveform(frame: FloatArray): Boolean = synchronized(vadLock) {
        val v = vad ?: return@synchronized false
        v.acceptWaveform(frame)
        v.isSpeechDetected()
    }

    fun catchUpVadWaveform(buf: FloatArray, length: Int): Boolean = synchronized(vadLock) {
        val v = vad ?: return@synchronized false
        var off = 0
        while (off + VAD_WINDOW <= length) {
            val w = buf.copyOfRange(off, off + VAD_WINDOW)
            try {
                v.acceptWaveform(w)
            } finally {
                NativePcmWipe.scrub(w)
            }
            off += VAD_WINDOW
        }
        v.isSpeechDetected()
    }

    /** Returns `(samples, hasMoreSegments)` or `null` when VAD is unloaded or queue is empty. */
    fun popVadSegment(): Pair<FloatArray, Boolean>? = synchronized(vadLock) {
        val v = vad ?: return@synchronized null
        if (v.empty()) return@synchronized null
        val seg = v.front()
        v.pop()
        seg.samples to !v.empty()
    }

    fun resetVad() {
        synchronized(vadLock) {
            runCatching { vad?.reset() }
        }
    }

    fun releaseAll() {
        synchronized(offlineLock) {
            loadedEngineModeVolatile = 0
            loadedEngineMode = 0
            runCatching { offlineRecognizer?.release() }
            offlineRecognizer = null
        }
        synchronized(vadLock) {
            vadLoadedVolatile = false
            loadedVadThresholdVolatile = -1f
            loadedVadThreshold = -1f
            runCatching { vad?.release() }
            vad = null
        }
    }

    fun ensureSileroVad(
        threshold: Float,
        isCancelled: () -> Boolean = { false },
    ): Boolean {
        synchronized(vadLock) {
            if (isCancelled()) return false
            val existing = vad
            if (existing != null && abs(loadedVadThreshold - threshold) < 0.01f) {
                existing.reset()
                return true
            }
            vadLoadedVolatile = false
            loadedVadThresholdVolatile = -1f
            loadedVadThreshold = -1f
            runCatching { existing?.release() }
            vad = null
            if (isCancelled()) return false
            return runCatching {
                val silero = SileroVadModelConfig(
                    model = "vad/silero_vad.onnx",
                    threshold = threshold,
                    minSilenceDuration = 0.60f,
                    minSpeechDuration = 0.06f,
                    windowSize = VAD_WINDOW,
                    maxSpeechDuration = 14.0f,
                )
                val cfg = VadModelConfig(
                    sileroVadModelConfig = silero,
                    sampleRate = SAMPLE_RATE,
                    numThreads = 1,
                    provider = "cpu",
                    debug = false,
                )
                val created = Vad(assets, cfg)
                if (isCancelled()) {
                    runCatching { created.release() }
                    false
                } else {
                    vad = created
                    loadedVadThreshold = threshold
                    loadedVadThresholdVolatile = threshold
                    vadLoadedVolatile = true
                    true
                }
            }.getOrDefault(false)
        }
    }

    fun ensureOfflineRecognizer(
        engineMode: Int,
        modelDir: File,
        isCancelled: () -> Boolean = { false },
    ): Boolean {
        synchronized(offlineLock) {
            if (offlineRecognizer != null && loadedEngineMode == engineMode) return true
            // Release any previously loaded engine BEFORE allocating the next one so switching
            // between tiers (especially FireRedASR2-CTC ~740 MB) never double-allocates RAM.
            loadedEngineModeVolatile = 0
            loadedEngineMode = 0
            runCatching { offlineRecognizer?.release() }
            offlineRecognizer = null
            if (isCancelled()) return false

            val modelCfg = when (engineMode) {
                KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC -> OfflineModelConfig(
                    zipformerCtc = OfflineZipformerCtcModelConfig(
                        model = File(modelDir, "model.int8.onnx").absolutePath,
                    ),
                    tokens = File(modelDir, "tokens.txt").absolutePath,
                    numThreads = 2,
                    debug = false,
                    provider = "cpu",
                )
                KeyboardWanderPrefs.VOICE_WHISPER_SMALL -> OfflineModelConfig(
                    whisper = OfflineWhisperModelConfig(
                        encoder = File(modelDir, "small-encoder.int8.onnx").absolutePath,
                        decoder = File(modelDir, "small-decoder.int8.onnx").absolutePath,
                        language = "",
                        task = "transcribe",
                        tailPaddings = -1,
                    ),
                    tokens = File(modelDir, "small-tokens.txt").absolutePath,
                    numThreads = 2,
                    debug = false,
                    provider = "cpu",
                )
                KeyboardWanderPrefs.VOICE_FIRERED_CTC -> OfflineModelConfig(
                    fireRedAsrCtc = OfflineFireRedAsrCtcModelConfig(
                        model = File(modelDir, "model.int8.onnx").absolutePath,
                    ),
                    tokens = File(modelDir, "tokens.txt").absolutePath,
                    numThreads = 2,
                    debug = false,
                    provider = "cpu",
                )
                else -> return false
            }

            val created = OfflineRecognizer(
                assetManager = null,
                config = OfflineRecognizerConfig(modelConfig = modelCfg),
            )
            if (isCancelled()) {
                runCatching { created.release() }
                return false
            }
            offlineRecognizer = created
            loadedEngineMode = engineMode
            loadedEngineModeVolatile = engineMode
            return true
        }
    }

    fun decodeOfflineSamples(samples: FloatArray, engineMode: Int): String {
        synchronized(offlineLock) {
            val recog = offlineRecognizer ?: return ""
            if (loadedEngineMode != engineMode) return ""
            val t0 = SystemClock.elapsedRealtime()
            val stream = recog.createStream()
            return try {
                stream.acceptWaveform(samples, SAMPLE_RATE)
                recog.decode(stream)
                val raw = recog.getResult(stream).text.trim()
                val decodeMs = SystemClock.elapsedRealtime() - t0
                val audioMs = (samples.size * 1000L) / SAMPLE_RATE
                lastTtftMs = decodeMs
                lastRtfX100 = if (audioMs > 0) ((decodeMs * 100L) / audioMs).toInt() else 0
                cleanTranscript(raw, engineMode)
            } finally {
                stream.release()
            }
        }
    }

    fun cleanTranscript(raw: String, engineMode: Int): String =
        if (engineMode == KeyboardWanderPrefs.VOICE_WHISPER_SMALL) {
            VoiceTranscriptGuard.sanitizeWhisperText(raw)
        } else {
            VoiceTranscriptGuard.sanitizeCtcText(raw)
        }
}

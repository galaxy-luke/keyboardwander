package com.keyboardwander.offlineai

import android.content.res.AssetManager
import android.os.SystemClock
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.VoiceTranscriptGuard
import java.io.File
import kotlin.math.abs

/**
 * Thread-safe native sherpa-onnx model lifecycle manager for the two offline ASR models
 * (X-ASR-zh-en punct ~168 MB Mid/default & Qwen3-ASR-0.6B ~941 MB High) plus Silero VAD.
 *
 * Strictly holds at most ONE offline ASR recognizer resident in RAM at any time.
 */
internal class VoiceModelStore(
    private val assets: AssetManager,
    private val ortConfigDir: File? = null,
) {
    companion object {
        const val SAMPLE_RATE = 16_000
        const val VAD_WINDOW = 512 // 32ms at 16kHz (required by Silero VAD)
        private const val MIN_VALID_DECODE_SAMPLES = 800 // 50ms
        private const val MIN_CONV_SAFE_SAMPLES = 2_400 // 150ms (~13 fbank frames, safe for 4x Conv2d subsampling)
        private const val LEGACY_ORT_CPU_NOSPIN_FILE = "ort_cpu_nospin.config"
        private const val ORT_CPU_CONFIG_FILE = "ort_cpu_mobile.config"
        // Upstream sherpa-onnx#4557 (ORT 1.28.2 ARM64): KleidiAI + MLAS weight prepacking bloats
        // int8 models to ~3.1x on-disk RAM (~2.3 GiB for 740 MB FireRedASR2-CTC), causing OOM on phones.
        // Disabling prepacking + KleidiAI cuts RAM by ~50% and load time by ~63% with near-identical decode speed,
        // while disabling thread spin-wait prevents ONNX worker threads from stalling IME touch responsiveness.
        private const val ORT_CPU_CONFIG_CONTENT =
            "SessionConfig.session.disable_prepacking=1\n" +
                "SessionConfig.mlas.disable_kleidiai=1\n" +
                "SessionConfig.session.intra_op.allow_spinning=0\n" +
                "SessionConfig.session.inter_op.allow_spinning=0\n"

        /**
         * Scale ORT intra-op threads cleanly for modern 8-core ARM64 SoCs (with allow_spinning=0)
         * without starving foreground UI or background media playback.
         */
        internal fun resolveOptimalDecodeThreads(availableProcessors: Int = Runtime.getRuntime().availableProcessors()): Int =
            if (availableProcessors >= 8) 3 else 2
    }

    private val recognizerLock = Any()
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
    @Volatile private var cachedCpuProviderSpec: String? = null

    private fun resolveCpuProviderSpec(): String {
        cachedCpuProviderSpec?.let { return it }
        val dir = ortConfigDir ?: return "cpu"
        val resolved = runCatching {
            if (!dir.exists()) dir.mkdirs()
            val legacy = File(dir, LEGACY_ORT_CPU_NOSPIN_FILE)
            if (legacy.isFile) runCatching { legacy.delete() }
            val cfgFile = File(dir, ORT_CPU_CONFIG_FILE)
            if (!cfgFile.isFile || cfgFile.readText(Charsets.UTF_8) != ORT_CPU_CONFIG_CONTENT) {
                cfgFile.writeText(ORT_CPU_CONFIG_CONTENT, Charsets.UTF_8)
            }
            val abs = cfgFile.absolutePath
            if (cfgFile.isFile && cfgFile.canRead() && cfgFile.length() > 0L && !abs.contains(':')) {
                "cpu:$abs"
            } else {
                "cpu"
            }
        }.getOrDefault("cpu")
        if (resolved != "cpu") {
            cachedCpuProviderSpec = resolved
        }
        return resolved
    }

    fun isOfflineLoadedFor(engineMode: Int): Boolean =
        engineMode != 0 && loadedEngineModeVolatile == engineMode

    fun isRecognizerLoadedFor(engineMode: Int): Boolean =
        isOfflineLoadedFor(engineMode)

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
        val validLen = length.coerceIn(0, buf.size)
        val scratch = FloatArray(VAD_WINDOW)
        try {
            var off = 0
            while (off + VAD_WINDOW <= validLen) {
                System.arraycopy(buf, off, scratch, 0, VAD_WINDOW)
                v.acceptWaveform(scratch)
                off += VAD_WINDOW
            }
            val rem = validLen - off
            if (rem > 0) {
                val tail = FloatArray(rem)
                try {
                    System.arraycopy(buf, off, tail, 0, rem)
                    v.acceptWaveform(tail)
                } finally {
                    NativePcmWipe.scrub(tail)
                }
            }
            v.isSpeechDetected()
        } finally {
            NativePcmWipe.scrub(scratch)
        }
    }

    data class VadPoppedSegment(
        val startSample: Long,
        val samples: FloatArray,
        val hasMoreQueued: Boolean,
        val speechInProgress: Boolean,
    )

    /** Pops the next completed segment along with sample start, queue & in-progress flags, or `null` when empty. */
    fun popVadSegment(): VadPoppedSegment? = synchronized(vadLock) {
        val v = vad ?: return@synchronized null
        if (v.empty()) return@synchronized null
        val seg = v.front()
        v.pop()
        VadPoppedSegment(
            startSample = seg.start,
            samples = seg.samples,
            hasMoreQueued = !v.empty(),
            speechInProgress = v.isSpeechDetected(),
        )
    }

    fun resetVad() {
        synchronized(vadLock) {
            runCatching { vad?.reset() }
        }
    }

    private fun releaseOfflineLocked() {
        loadedEngineModeVolatile = 0
        loadedEngineMode = 0
        runCatching { offlineRecognizer?.release() }
        offlineRecognizer = null
    }

    fun releaseOfflineOnly() {
        synchronized(recognizerLock) {
            releaseOfflineLocked()
        }
        NativePcmWipe.purgeAllocator()
    }

    fun releaseAll() {
        synchronized(recognizerLock) {
            releaseOfflineLocked()
        }
        synchronized(vadLock) {
            vadLoadedVolatile = false
            loadedVadThresholdVolatile = -1f
            loadedVadThreshold = -1f
            runCatching { vad?.release() }
            vad = null
        }
        NativePcmWipe.purgeAllocator()
    }

    fun ensureSileroVad(
        threshold: Float,
        resetIfLoaded: Boolean = true,
        isCancelled: () -> Boolean = { false },
    ): Boolean {
        synchronized(vadLock) {
            if (isCancelled()) return false
            val existing = vad
            if (existing != null && abs(loadedVadThreshold - threshold) < 0.01f) {
                if (resetIfLoaded) existing.reset()
                return true
            }
            if (!resetIfLoaded && isCancelled()) return false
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
                    minSilenceDuration = 0.58f,
                    minSpeechDuration = 0.10f,
                    windowSize = VAD_WINDOW,
                    maxSpeechDuration = 8.0f,
                )
                val cfg = VadModelConfig(
                    sileroVadModelConfig = silero,
                    sampleRate = SAMPLE_RATE,
                    numThreads = 1,
                    provider = resolveCpuProviderSpec(),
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
        if (engineMode != KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC &&
            engineMode != KeyboardWanderPrefs.VOICE_FIRERED_CTC
        ) return false
        synchronized(recognizerLock) {
            if (offlineRecognizer != null && loadedEngineMode == engineMode) return true
            releaseOfflineLocked()
            if (isCancelled()) return false

            val providerSpec = resolveCpuProviderSpec()
            val decodeThreads = resolveOptimalDecodeThreads()
            val recogConfig = when (engineMode) {
                KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC -> OfflineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                    modelConfig = OfflineModelConfig(
                        transducer = OfflineTransducerModelConfig(
                            encoder = File(modelDir, "encoder-epoch-99-avg-1.int8.onnx").absolutePath,
                            decoder = File(modelDir, "decoder-epoch-99-avg-1.onnx").absolutePath,
                            joiner = File(modelDir, "joiner-epoch-99-avg-1.int8.onnx").absolutePath,
                        ),
                        tokens = File(modelDir, "tokens.txt").absolutePath,
                        numThreads = decodeThreads,
                        debug = false,
                        provider = providerSpec,
                        modelType = "transducer",
                    ),
                    decodingMethod = "greedy_search",
                )
                KeyboardWanderPrefs.VOICE_FIRERED_CTC -> OfflineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 128),
                    modelConfig = OfflineModelConfig(
                        qwen3Asr = OfflineQwen3AsrModelConfig(
                            convFrontend = File(modelDir, "conv_frontend.onnx").absolutePath,
                            encoder = File(modelDir, "encoder.int8.onnx").absolutePath,
                            decoder = File(modelDir, "decoder.int8.onnx").absolutePath,
                            tokenizer = File(modelDir, "tokenizer").absolutePath,
                        ),
                        numThreads = decodeThreads,
                        debug = false,
                        provider = providerSpec,
                    ),
                    decodingMethod = "greedy_search",
                )
                else -> return false
            }

            val created = OfflineRecognizer(
                assetManager = null,
                config = recogConfig,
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
        if (samples.size < MIN_VALID_DECODE_SAMPLES) return ""
        synchronized(recognizerLock) {
            val recog = offlineRecognizer ?: return ""
            if (loadedEngineMode != engineMode) return ""
            val padded: FloatArray? = if (samples.size < MIN_CONV_SAFE_SAMPLES) {
                FloatArray(MIN_CONV_SAFE_SAMPLES).also { dst ->
                    System.arraycopy(samples, 0, dst, 0, samples.size)
                }
            } else {
                null
            }
            val feedSamples = padded ?: samples
            val t0 = SystemClock.elapsedRealtime()
            val stream = recog.createStream()
            return try {
                stream.acceptWaveform(feedSamples, SAMPLE_RATE)
                recog.decode(stream)
                val raw = recog.getResult(stream).text.trim()
                val decodeMs = SystemClock.elapsedRealtime() - t0
                val audioMs = (feedSamples.size * 1000L) / SAMPLE_RATE
                lastTtftMs = decodeMs
                lastRtfX100 = if (audioMs > 0) ((decodeMs * 100L) / audioMs).toInt() else 0
                cleanTranscript(raw, engineMode)
            } finally {
                stream.release()
                if (padded != null) NativePcmWipe.scrub(padded)
            }
        }
    }

    fun cleanTranscript(raw: String, engineMode: Int = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC): String {
        val guarded = if (engineMode == KeyboardWanderPrefs.VOICE_FIRERED_CTC) {
            VoiceTranscriptGuard.sanitizeWhisperText(raw)
        } else {
            raw
        }
        return VoiceTranscriptGuard.sanitizeCtcText(guarded)
    }
}

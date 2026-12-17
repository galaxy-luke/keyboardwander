package com.keyboardwander.offlineai

import android.content.res.AssetManager
import android.os.SystemClock
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File
import kotlin.math.abs

/**
 * Thread-safe native sherpa-onnx model lifecycle manager (Silero VAD, Whisper-base, Zipformer-small).
 * Owns dedicated per-engine locks to prevent native Use-After-Free across capture, decode, and teardown.
 */
internal class VoiceModelStore(
    private val assets: AssetManager,
) {
    companion object {
        const val SAMPLE_RATE = 16_000
        const val VAD_WINDOW = 512 // 32ms at 16kHz (required by Silero VAD)

        private val HALLUCINATION_SUBSTRINGS = listOf(
            "字幕由", "字幕提供", "謝謝觀看", "感谢观看", "請不吝點贊", "请不吝点赞",
            "訂閱轉發", "订阅转发", "Amara.org", "MBC", "Subtitles by", "Thank you for watching",
        )
    }

    private val whisperLock = Any()
    private val zipformerLock = Any()
    private val vadLock = Any()

    private var whisperRecognizer: OfflineRecognizer? = null
    private var zipformerRecognizer: OnlineRecognizer? = null
    private var loadedZipformerHybrid: Boolean = false
    private var vad: Vad? = null
    private var loadedVadThreshold = -1f

    @Volatile var lastTtftMs: Long = 0L
        private set
    @Volatile var lastRtfX100: Int = 0
        private set

    fun isWhisperLoaded(): Boolean = synchronized(whisperLock) { whisperRecognizer != null }

    fun getLoadedZipformerFor(hybridMode: Boolean): OnlineRecognizer? = synchronized(zipformerLock) {
        if (zipformerRecognizer != null && loadedZipformerHybrid == hybridMode) zipformerRecognizer else null
    }

    fun isVadLoaded(): Boolean = synchronized(vadLock) { vad != null }

    fun isVadLoadedFor(threshold: Float): Boolean = synchronized(vadLock) {
        vad != null && abs(loadedVadThreshold - threshold) < 0.01f
    }

    fun <T> withVadLock(block: () -> T): T = synchronized(vadLock, block)

    fun <T> withZipformerLock(block: (OnlineRecognizer?) -> T): T = synchronized(zipformerLock) {
        block(zipformerRecognizer)
    }

    fun resetVad() {
        synchronized(vadLock) {
            runCatching { vad?.reset() }
        }
    }

    fun releaseAll() {
        synchronized(whisperLock) {
            runCatching { whisperRecognizer?.release() }
            whisperRecognizer = null
        }
        synchronized(zipformerLock) {
            runCatching { zipformerRecognizer?.release() }
            zipformerRecognizer = null
            loadedZipformerHybrid = false
        }
        synchronized(vadLock) {
            runCatching { vad?.release() }
            vad = null
            loadedVadThreshold = -1f
        }
    }

    fun ensureSileroVad(threshold: Float): Vad? {
        synchronized(vadLock) {
            val existing = vad
            if (existing != null && abs(loadedVadThreshold - threshold) < 0.01f) {
                existing.reset()
                return existing
            }
            runCatching { existing?.release() }
            vad = null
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
                Vad(assets, cfg).also {
                    vad = it
                    loadedVadThreshold = threshold
                }
            }.getOrNull()
        }
    }

    fun ensureWhisperRecognizer(
        modelDir: File,
        keepZipformer: Boolean = false,
        isCancelled: () -> Boolean = { false },
    ): Boolean {
        synchronized(whisperLock) {
            if (whisperRecognizer != null) return true
        }
        if (!keepZipformer) {
            synchronized(zipformerLock) {
                runCatching { zipformerRecognizer?.release() }
                zipformerRecognizer = null
                loadedZipformerHybrid = false
            }
        }
        synchronized(whisperLock) {
            if (whisperRecognizer != null) return true
            if (isCancelled()) return false
            val whisperCfg = OfflineWhisperModelConfig(
                encoder = File(modelDir, "base-encoder.int8.onnx").absolutePath,
                decoder = File(modelDir, "base-decoder.int8.onnx").absolutePath,
                language = "zh",
                task = "transcribe",
                tailPaddings = -1,
            )
            val modelCfg = OfflineModelConfig(
                whisper = whisperCfg,
                tokens = File(modelDir, "base-tokens.txt").absolutePath,
                numThreads = 3,
                debug = false,
                provider = "cpu",
            )
            whisperRecognizer = OfflineRecognizer(
                assetManager = null,
                config = OfflineRecognizerConfig(modelConfig = modelCfg),
            )
            return true
        }
    }

    /**
     * Loads Zipformer streaming recognizer.
     * In Two-Pass Hybrid mode, uses tighter 0.45s trailing silence (MASTER-BLUEPRINT §3.1 ~0.4s)
     * so Whisper refinement triggers briskly after a pause; pure streaming uses 0.9s.
     */
    fun ensureZipformerRecognizer(
        modelDir: File,
        keepWhisper: Boolean = false,
        hybridMode: Boolean = false,
        isCancelled: () -> Boolean = { false },
    ): OnlineRecognizer? {
        synchronized(zipformerLock) {
            val cur = zipformerRecognizer
            if (cur != null && loadedZipformerHybrid == hybridMode) return cur
        }
        if (!keepWhisper) {
            synchronized(whisperLock) {
                runCatching { whisperRecognizer?.release() }
                whisperRecognizer = null
            }
        }
        synchronized(zipformerLock) {
            val cur = zipformerRecognizer
            if (cur != null && loadedZipformerHybrid == hybridMode) return cur
            if (cur != null) {
                runCatching { cur.release() }
                zipformerRecognizer = null
            }
            if (isCancelled()) return null
            val files = modelDir.listFiles().orEmpty()
            val enc = files.firstOrNull { it.name.contains("encoder") && it.name.endsWith(".onnx") }?.absolutePath.orEmpty()
            val dec = files.firstOrNull { it.name.contains("decoder") && it.name.endsWith(".onnx") }?.absolutePath.orEmpty()
            val join = files.firstOrNull { it.name.contains("joiner") && it.name.endsWith(".onnx") }?.absolutePath.orEmpty()
            val tok = File(modelDir, "tokens.txt").absolutePath
            if (enc.isEmpty() || dec.isEmpty() || join.isEmpty()) return null

            val modelCfg = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(encoder = enc, decoder = dec, joiner = join),
                tokens = tok,
                numThreads = 3,
                debug = false,
                provider = "cpu",
            )
            val trailingPauseSec = if (hybridMode) 0.45f else 0.90f
            val endpointCfg = EndpointConfig(
                rule1 = EndpointRule(false, 2.4f, 0.0f),
                rule2 = EndpointRule(true, trailingPauseSec, 0.0f),
                rule3 = EndpointRule(false, 0.0f, 15.0f),
            )
            return OnlineRecognizer(
                assetManager = null,
                config = OnlineRecognizerConfig(
                    modelConfig = modelCfg,
                    endpointConfig = endpointCfg,
                    enableEndpoint = true,
                    decodingMethod = "greedy_search",
                ),
            ).also {
                zipformerRecognizer = it
                loadedZipformerHybrid = hybridMode
            }
        }
    }

    fun decodeWhisperSamples(samples: FloatArray): String {
        synchronized(whisperLock) {
            val recog = whisperRecognizer ?: return ""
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
                cleanTranscript(raw)
            } finally {
                stream.release()
            }
        }
    }

    fun cleanTranscript(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.all { !it.isLetterOrDigit() }) return ""
        for (bad in HALLUCINATION_SUBSTRINGS) {
            if (trimmed.contains(bad, ignoreCase = true)) return ""
        }
        return trimmed
    }
}

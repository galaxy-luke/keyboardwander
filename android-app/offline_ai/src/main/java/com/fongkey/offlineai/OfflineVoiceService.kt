package com.fongkey.offlineai

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import com.fongkey.ipc.FongKeyPrefs
import com.fongkey.ipc.IVoiceCallback
import com.fongkey.ipc.IVoiceService
import com.fongkey.ipc.OfflineModelRegistry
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
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Isolated Continuous Offline Voice Service (android:process=":offline_ai", exported=false).
 *
 * Concurrency & Zero-Retention Guarantees:
 *  - Dedicated locks (sessionLock / whisperLock / zipformerLock / vadLock) prevent native sherpa-onnx
 *    Use-After-Free (SIGSEGV) across captureWorker, decodeWorker, idle release, and onDestroy.
 *  - AudioRecord & AudioEffects are released EXCLUSIVELY on captureWorker's finally block; Binder threads
 *    only flip stop flags and call audioRecord?.stop() so native rec.read() never races with rec.release().
 *  - Whisper manual-stop tail utterances are gated by per-session killed flag (NOT premature activeNonce=0)
 *    so the final sentence is always delivered and UI always exits state 3 (TRANSCRIBING) cleanly.
 *  - Every PCM array (chunkShorts, chunkFloats, liveBuf, snapshot, tail, VAD segments, slices) is wiped
 *    via compiler-barrier volatile NativePcmWipe.scrub() inside finally, and Silero VAD is reset on exit.
 */
class OfflineVoiceService : Service() {

    companion object {
        const val PROTOCOL_VERSION = 2
        const val EXTRA_NONCE = "fk_nonce"
        const val ACTION_START_FGS_FROM_TRAMPOLINE = "com.fongkey.offlineai.START_FGS"

        private const val CHANNEL_ID = "fongkey_offline_voice"
        private const val NOTIF_ID = 7001
        private const val SAMPLE_RATE = 16000
        private const val VAD_WINDOW = 512 // 32ms at 16kHz (required by Silero VAD)
        private const val MAX_LIVE_SAMPLES = SAMPLE_RATE * 15 // 15s rolling utterance cap (aligned with Zipformer rule3)
        private const val PREVIEW_INTERVAL_MS = 1100L
        private const val MIN_PREVIEW_SAMPLES = (SAMPLE_RATE * 0.65f).toInt()
        private const val IDLE_TTL_MS = 75_000L

        private val HALLUCINATION_SUBSTRINGS = listOf(
            "字幕由", "字幕提供", "謝謝觀看", "感谢观看", "請不吝點贊", "请不吝点赞",
            "訂閱轉發", "订阅转发", "Amara.org", "MBC", "Subtitles by", "Thank you for watching",
        )
    }

    private val captureWorker = Executors.newSingleThreadExecutor()
    private val decodeWorker = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val sessionLock = Any()
    private val whisperLock = Any()
    private val zipformerLock = Any()
    private val vadLock = Any()

    private var whisperRecognizer: OfflineRecognizer? = null
    private var zipformerRecognizer: OnlineRecognizer? = null
    private var vad: Vad? = null
    private var loadedVadThreshold = -1f

    private val activeNonce = AtomicLong(0L)
    private val killedUpToNonce = AtomicLong(0L)
    private val utteranceEpoch = AtomicInteger(1)
    private val recording = AtomicBoolean(false)
    private val finishRequested = AtomicBoolean(false)
    private val interruptRequested = AtomicBoolean(false)
    private val previewBusy = AtomicBoolean(false)
    private val serviceDestroyed = AtomicBoolean(false)

    // Guarded by sessionLock for safe stop signaling; released ONLY on captureWorker!
    private var audioRecord: AudioRecord? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var gainControl: AutomaticGainControl? = null

    @Volatile private var lastTtftMs: Long = 0L
    @Volatile private var lastRtfX100: Int = 0
    @Volatile private var errorCount: Int = 0
    @Volatile private var fgsPromoteNonce: Long = 0L
    @Volatile private var fgsPromoteLatch: java.util.concurrent.CountDownLatch? = null

    private val idleShutdownRunnable = Runnable {
        if (!recording.get() && activeNonce.get() == 0L && !serviceDestroyed.get()) {
            runCatching {
                decodeWorker.execute {
                    if (!recording.get() && activeNonce.get() == 0L) {
                        releaseAllModels()
                    }
                }
            }
            stopSelf()
        }
    }

    private fun isSessionKilled(sessionNonce: Long): Boolean {
        return serviceDestroyed.get() || killedUpToNonce.get() >= sessionNonce
    }

    private fun isSessionStillDeliverable(sessionNonce: Long): Boolean {
        if (isSessionKilled(sessionNonce)) return false
        val cur = activeNonce.get()
        // Deliverable if still active OR if no newer session has superseded it
        return cur == sessionNonce || cur == 0L
    }

    private val binder = object : IVoiceService.Stub() {
        private fun assertSameUid() {
            if (Binder.getCallingUid() != Process.myUid()) {
                throw SecurityException("Unauthorized cross-UID call to OfflineVoiceService")
            }
        }

        override fun getProtocolVersion(): Int {
            assertSameUid()
            return PROTOCOL_VERSION
        }

        override fun startSession(
            sessionNonce: Long,
            engineMode: Int,
            convertToTaiwanTrad: Boolean,
            silenceTimeoutSec: Int,
            vadThresholdX100: Int,
            callback: IVoiceCallback?,
        ): Boolean {
            assertSameUid()
            if (serviceDestroyed.get() || callback == null || sessionNonce <= 0L) return false
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                errorCount++
                runCatching { callback.onError(sessionNonce, 1, "RECORD_AUDIO denied") }
                return false
            }

            val isHybrid = (engineMode == FongKeyPrefs.VOICE_HYBRID)
            val useZipformer = (engineMode == FongKeyPrefs.VOICE_ZIPFORMER)
            val zipDir = if (useZipformer || isHybrid) resolveZipformerModelDir() else null
            val whispDir = if (!useZipformer || isHybrid) resolveWhisperModelDir() else null
            if (isHybrid && (zipDir == null || whispDir == null)) {
                errorCount++
                runCatching { callback.onError(sessionNonce, 2, "兩段式混合模式需同時安裝 Zipformer 與 Whisper 模型") }
                return false
            }
            if (useZipformer && zipDir == null) {
                errorCount++
                runCatching { callback.onError(sessionNonce, 2, "Zipformer-small model missing") }
                return false
            }
            if (!useZipformer && !isHybrid && whispDir == null) {
                errorCount++
                runCatching { callback.onError(sessionNonce, 2, "Whisper-base int8 model missing") }
                return false
            }

            mainHandler.removeCallbacks(idleShutdownRunnable)

            synchronized(sessionLock) {
                val prev = activeNonce.get()
                if (prev > 0L && prev < sessionNonce) {
                    killedUpToNonce.set(prev)
                }
                requestStopRecordingNonReleasingLocked()
                activeNonce.set(sessionNonce)
                utteranceEpoch.incrementAndGet()
                finishRequested.set(false)
                interruptRequested.set(false)
            }

            var waitForTrampolineLatch: java.util.concurrent.CountDownLatch? = null
            if (!tryPromoteMicrophoneFgs()) {
                val latch = java.util.concurrent.CountDownLatch(1)
                fgsPromoteNonce = sessionNonce
                fgsPromoteLatch = latch
                waitForTrampolineLatch = latch
                val tramp = Intent(this@OfflineVoiceService, VoiceTrampolineActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    putExtra(EXTRA_NONCE, sessionNonce)
                }
                val trampOk = runCatching { startActivity(tramp); true }.getOrDefault(false)
                if (!trampOk) {
                    fgsPromoteLatch = null
                    errorCount++
                    synchronized(sessionLock) {
                        if (activeNonce.get() == sessionNonce) activeNonce.set(0L)
                    }
                    runCatching { callback.onError(sessionNonce, 4, "FGS microphone start blocked") }
                    return false
                }
            }

            val timeoutMs = silenceTimeoutSec.coerceIn(5, 15) * 1000L
            val vadThresh = (vadThresholdX100.coerceIn(30, 85)) / 100f

            val queued = runCatching {
                captureWorker.execute {
                    if (waitForTrampolineLatch != null) {
                        runCatching { waitForTrampolineLatch.await(1200L, TimeUnit.MILLISECONDS) }
                        if (isSessionKilled(sessionNonce) || activeNonce.get() != sessionNonce) return@execute
                    }
                    if (isHybrid && zipDir != null && whispDir != null) {
                        runZipformerContinuousSession(sessionNonce, zipDir, timeoutMs, vadThresh, callback, whisperDirForHybrid = whispDir)
                    } else if (useZipformer && zipDir != null) {
                        runZipformerContinuousSession(sessionNonce, zipDir, timeoutMs, vadThresh, callback, whisperDirForHybrid = null)
                    } else if (whispDir != null) {
                        runWhisperContinuousSession(sessionNonce, whispDir, timeoutMs, vadThresh, callback)
                    }
                }
                true
            }.getOrDefault(false)
            if (!queued) {
                synchronized(sessionLock) {
                    if (activeNonce.get() == sessionNonce) activeNonce.set(0L)
                }
            }
            return queued
        }

        override fun interruptCurrentUtterance(sessionNonce: Long) {
            assertSameUid()
            if (activeNonce.get() == sessionNonce && !isSessionKilled(sessionNonce)) {
                utteranceEpoch.incrementAndGet()
                interruptRequested.set(true)
            }
        }

        override fun finishSession(sessionNonce: Long) {
            assertSameUid()
            if (activeNonce.get() == sessionNonce && !isSessionKilled(sessionNonce)) {
                finishRequested.set(true)
            }
        }

        override fun killAudioSession(sessionNonce: Long, reason: String?) {
            assertSameUid()
            synchronized(sessionLock) {
                val cur = activeNonce.get()
                val killMark = maxOf(sessionNonce, cur)
                if (killMark > killedUpToNonce.get()) {
                    killedUpToNonce.set(killMark)
                }
                activeNonce.set(0L)
                utteranceEpoch.incrementAndGet()
                finishRequested.set(false)
                interruptRequested.set(false)
                requestStopRecordingNonReleasingLocked()
                demoteForegroundImmediate()
            }
            synchronized(vadLock) {
                runCatching { vad?.reset() }
            }
            scheduleIdleShutdown()
        }

        override fun getStatusJson(): String {
            assertSameUid()
            val whisperReady = resolveWhisperModelDir() != null
            val zipReady = resolveZipformerModelDir() != null
            val vadLoaded = synchronized(vadLock) { vad != null }
            return "{\"protocol\":$PROTOCOL_VERSION,\"whisper_ready\":$whisperReady," +
                "\"zipformer_ready\":$zipReady,\"vad_loaded\":$vadLoaded," +
                "\"last_ttft_ms\":$lastTtftMs,\"last_rtf_x100\":$lastRtfX100,\"errors\":$errorCount}"
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_START_FGS_FROM_TRAMPOLINE) {
            val nonce = intent.getLongExtra(EXTRA_NONCE, 0L)
            synchronized(sessionLock) {
                if (nonce > 0L && activeNonce.get() == nonce && !isSessionKilled(nonce)) {
                    tryPromoteMicrophoneFgs()
                }
            }
            if (nonce == fgsPromoteNonce) {
                fgsPromoteLatch?.countDown()
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        serviceDestroyed.set(true)
        mainHandler.removeCallbacks(idleShutdownRunnable)
        synchronized(sessionLock) {
            killedUpToNonce.set(Long.MAX_VALUE)
            activeNonce.set(0L)
            requestStopRecordingNonReleasingLocked()
            demoteForegroundImmediate()
        }
        captureWorker.shutdown()
        // Wait briefly for captureWorker to exit rec.read() & release AudioRecord before freeing native models
        runCatching { captureWorker.awaitTermination(800L, TimeUnit.MILLISECONDS) }
        decodeWorker.shutdown()
        runCatching { decodeWorker.awaitTermination(800L, TimeUnit.MILLISECONDS) }
        releaseAllModels()
        super.onDestroy()
    }

    private fun releaseAllModels() {
        synchronized(whisperLock) {
            runCatching { whisperRecognizer?.release() }
            whisperRecognizer = null
        }
        synchronized(zipformerLock) {
            runCatching { zipformerRecognizer?.release() }
            zipformerRecognizer = null
        }
        synchronized(vadLock) {
            runCatching { vad?.release() }
            vad = null
            loadedVadThreshold = -1f
        }
    }

    private fun ensureSileroVad(threshold: Float): Vad? {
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
                    minSilenceDuration = 0.85f,
                    minSpeechDuration = 0.20f,
                    windowSize = VAD_WINDOW,
                    maxSpeechDuration = 12.0f,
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

    private fun ensureWhisperRecognizer(
        sessionNonce: Long,
        modelDir: File,
        callback: IVoiceCallback,
        keepZipformer: Boolean = false,
    ): Boolean {
        synchronized(whisperLock) {
            if (whisperRecognizer != null) return true
        }
        if (!keepZipformer) {
            // Release Zipformer cleanly under its own lock before loading Whisper
            synchronized(zipformerLock) {
                runCatching { zipformerRecognizer?.release() }
                zipformerRecognizer = null
            }
        }
        runCatching { callback.onStateChanged(sessionNonce, 1) } // LOADING
        synchronized(whisperLock) {
            if (whisperRecognizer != null) return true
            if (isSessionKilled(sessionNonce)) return false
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

    private fun ensureZipformerRecognizer(
        sessionNonce: Long,
        modelDir: File,
        callback: IVoiceCallback,
        keepWhisper: Boolean = false,
    ): OnlineRecognizer? {
        synchronized(zipformerLock) {
            zipformerRecognizer?.let { return it }
        }
        if (!keepWhisper) {
            synchronized(whisperLock) {
                runCatching { whisperRecognizer?.release() }
                whisperRecognizer = null
            }
        }
        runCatching { callback.onStateChanged(sessionNonce, 1) } // LOADING
        synchronized(zipformerLock) {
            zipformerRecognizer?.let { return it }
            if (isSessionKilled(sessionNonce)) return null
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
            val endpointCfg = EndpointConfig(
                rule1 = EndpointRule(false, 2.4f, 0.0f),
                rule2 = EndpointRule(true, 0.9f, 0.0f),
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
            ).also { zipformerRecognizer = it }
        }
    }

    private fun runWhisperContinuousSession(
        sessionNonce: Long,
        modelDir: File,
        silenceTimeoutMs: Long,
        vadThreshold: Float,
        callback: IVoiceCallback,
    ) {
        val liveBuf = FloatArray(MAX_LIVE_SAMPLES)
        val chunkShorts = ShortArray(VAD_WINDOW)
        val chunkFloats = FloatArray(VAD_WINDOW)
        var liveLen = 0
        var timedOut = false
        var tailTaskEnqueued = false

        try {
            if (!ensureWhisperRecognizer(sessionNonce, modelDir, callback)) return
            val vadInst = ensureSileroVad(vadThreshold)

            // Atomically check kill state and start AudioRecord under sessionLock so killAudioSession()
            // on password entry can NEVER race past into startRecording()!
            val rec: AudioRecord = synchronized(sessionLock) {
                if (activeNonce.get() != sessionNonce || isSessionKilled(sessionNonce)) return
                val created = createAudioRecordWithNoiseSuppressionLocked() ?: run {
                    errorCount++
                    runCatching { callback.onError(sessionNonce, 5, "AudioRecord init failed") }
                    return
                }
                audioRecord = created
                recording.set(true)
                created.startRecording()
                created
            }
            runCatching { callback.onStateChanged(sessionNonce, 2) } // LISTENING

            var nonZeroSamples = 0
            var zeroFramesAtStart = 0
            var lastHumanSpeechMs = SystemClock.elapsedRealtime()
            var lastLevelEmitMs = 0L
            var lastPreviewMs = 0L
            var revCounter = 0

            while (recording.get() && !finishRequested.get() && activeNonce.get() == sessionNonce && !isSessionKilled(sessionNonce)) {
                if (interruptRequested.compareAndSet(true, false)) {
                    NativePcmWipe.scrub(liveBuf, liveLen)
                    liveLen = 0
                    synchronized(vadLock) { vadInst?.reset() }
                    lastHumanSpeechMs = SystemClock.elapsedRealtime()
                }

                val read = rec.read(chunkShorts, 0, chunkShorts.size)
                if (read <= 0) break

                var sqSum = 0.0
                for (i in 0 until read) {
                    val s = chunkShorts[i]
                    if (s.toInt() != 0) nonZeroSamples++
                    val f = s / 32768.0f
                    chunkFloats[i] = f
                    sqSum += (f * f)
                }

                if (nonZeroSamples == 0) {
                    zeroFramesAtStart++
                    if (zeroFramesAtStart >= 16) {
                        errorCount++
                        runCatching { callback.onError(sessionNonce, 3, "All-zero PCM for 500ms") }
                        return
                    }
                }

                val rms = sqrt(sqSum / read.coerceAtLeast(1)).toFloat()
                val level0To100 = (rms * 420f).toInt().coerceIn(0, 100)

                val shortFrame = if (read == VAD_WINDOW) null else chunkFloats.copyOf(read)
                val frame = shortFrame ?: chunkFloats
                val speechDetected: Boolean = try {
                    if (vadInst != null) {
                        synchronized(vadLock) {
                            vadInst.acceptWaveform(frame)
                            vadInst.isSpeechDetected()
                        }
                    } else {
                        rms > 0.025f
                    }
                } finally {
                    if (shortFrame != null) NativePcmWipe.scrub(shortFrame)
                }

                val now = SystemClock.elapsedRealtime()
                if (speechDetected) {
                    lastHumanSpeechMs = now
                    val toCopy = minOf(read, MAX_LIVE_SAMPLES - liveLen)
                    if (toCopy > 0) {
                        System.arraycopy(chunkFloats, 0, liveBuf, liveLen, toCopy)
                        liveLen += toCopy
                    }

                    if (liveLen >= MIN_PREVIEW_SAMPLES &&
                        now - lastPreviewMs >= PREVIEW_INTERVAL_MS &&
                        previewBusy.compareAndSet(false, true)
                    ) {
                        lastPreviewMs = now
                        val snapshot = liveBuf.copyOf(liveLen)
                        val epochSnap = utteranceEpoch.get()
                        val rev = ++revCounter
                        val submitted = runCatching {
                            decodeWorker.execute {
                                try {
                                    val text = decodeWhisperSamples(snapshot)
                                    if (text.isNotEmpty() && isSessionStillDeliverable(sessionNonce) &&
                                        recording.get() && utteranceEpoch.get() == epochSnap
                                    ) {
                                        runCatching {
                                            callback.onTranscript(
                                                sessionNonce, epochSnap, rev, 0,
                                                FongKeyPrefs.VOICE_WHISPER, text, text, lastTtftMs,
                                            )
                                        }
                                    }
                                } finally {
                                    NativePcmWipe.scrub(snapshot)
                                    previewBusy.set(false)
                                }
                            }
                            true
                        }.getOrDefault(false)
                        if (!submitted) {
                            NativePcmWipe.scrub(snapshot)
                            previewBusy.set(false)
                        }
                    }
                }

                // Finalize any completed human-speech segment detected by Silero VAD
                if (vadInst != null) {
                    while (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                        val samples: FloatArray = synchronized(vadLock) {
                            if (vadInst.empty()) return@synchronized FloatArray(0)
                            val seg = vadInst.front()
                            vadInst.pop()
                            seg.samples
                        }
                        if (samples.isEmpty()) break
                        NativePcmWipe.scrub(liveBuf, liveLen)
                        liveLen = 0
                        if (samples.size >= (SAMPLE_RATE * 0.25f).toInt()) {
                            val epochForSeg = utteranceEpoch.getAndIncrement()
                            runCatching { callback.onStateChanged(sessionNonce, 3) }
                            val submitted = runCatching {
                                decodeWorker.execute {
                                    try {
                                        val text = decodeWhisperSamples(samples)
                                        if (text.isNotEmpty() && isSessionStillDeliverable(sessionNonce)) {
                                            runCatching {
                                                callback.onTranscript(
                                                    sessionNonce, epochForSeg, 999, 1,
                                                    FongKeyPrefs.VOICE_WHISPER, text, text, lastTtftMs,
                                                )
                                            }
                                        }
                                    } finally {
                                        NativePcmWipe.scrub(samples)
                                        if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce && recording.get()) {
                                            runCatching { callback.onStateChanged(sessionNonce, 2) }
                                        }
                                    }
                                }
                                true
                            }.getOrDefault(false)
                            if (!submitted) NativePcmWipe.scrub(samples)
                        } else {
                            NativePcmWipe.scrub(samples)
                        }
                    }
                }

                val silenceElapsed = now - lastHumanSpeechMs
                val remainingSec = (((silenceTimeoutMs - silenceElapsed).coerceAtLeast(0L) + 999L) / 1000L).toInt()
                if (now - lastLevelEmitMs >= 100L) {
                    lastLevelEmitMs = now
                    runCatching { callback.onAudioLevel(sessionNonce, level0To100, speechDetected, remainingSec) }
                }
                if (silenceElapsed >= silenceTimeoutMs) {
                    timedOut = true
                    break
                }
            }

            // Stop microphone & extinguish system orange dot immediately (<50ms)
            releaseAudioRecordOnCaptureThread()
            synchronized(sessionLock) {
                if (activeNonce.get() == sessionNonce) demoteForegroundImmediate()
            }

            // Flush unfinished speech when user manually paused! Keep activeNonce alive until decodeWorker finishes
            // so the final transcript is NEVER dropped and UI ALWAYS transitions cleanly out of state 3!
            if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce &&
                liveLen >= MIN_PREVIEW_SAMPLES && !timedOut
            ) {
                val tail = liveBuf.copyOf(liveLen)
                val ep = utteranceEpoch.getAndIncrement()
                runCatching { callback.onStateChanged(sessionNonce, 3) }
                tailTaskEnqueued = runCatching {
                    decodeWorker.execute {
                        try {
                            val text = decodeWhisperSamples(tail)
                            if (text.isNotEmpty() && isSessionStillDeliverable(sessionNonce)) {
                                runCatching {
                                    callback.onTranscript(
                                        sessionNonce, ep, 999, 1,
                                        FongKeyPrefs.VOICE_WHISPER, text, text, lastTtftMs,
                                    )
                                }
                            }
                        } finally {
                            NativePcmWipe.scrub(tail)
                            if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                                runCatching { callback.onStateChanged(sessionNonce, 4) }
                            }
                            synchronized(sessionLock) {
                                if (activeNonce.get() == sessionNonce) activeNonce.set(0L)
                            }
                            scheduleIdleShutdown()
                        }
                    }
                    true
                }.getOrDefault(false)
                if (!tailTaskEnqueued) NativePcmWipe.scrub(tail)
            } else if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                runCatching { callback.onStateChanged(sessionNonce, 4) }
            }
        } catch (t: Throwable) {
            errorCount++
            if (!isSessionKilled(sessionNonce)) {
                runCatching { callback.onError(sessionNonce, 5, t.javaClass.simpleName) }
            }
        } finally {
            NativePcmWipe.scrub(liveBuf)
            NativePcmWipe.scrub(chunkShorts)
            NativePcmWipe.scrub(chunkFloats)
            synchronized(vadLock) { runCatching { vad?.reset() } }
            releaseAudioRecordOnCaptureThread()
            synchronized(sessionLock) {
                if (activeNonce.get() == sessionNonce) {
                    demoteForegroundImmediate()
                    if (!tailTaskEnqueued) activeNonce.set(0L)
                }
            }
            if (!tailTaskEnqueued) {
                scheduleIdleShutdown()
            }
        }
    }

    private fun decodeWhisperSamples(samples: FloatArray): String {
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

    internal fun cleanTranscript(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.all { !it.isLetterOrDigit() }) return ""
        for (bad in HALLUCINATION_SUBSTRINGS) {
            if (trimmed.contains(bad, ignoreCase = true)) return ""
        }
        return trimmed
    }

    private fun runZipformerContinuousSession(
        sessionNonce: Long,
        modelDir: File,
        silenceTimeoutMs: Long,
        vadThreshold: Float,
        callback: IVoiceCallback,
        whisperDirForHybrid: File? = null,
    ) {
        val isHybrid = whisperDirForHybrid != null
        val emitMode = if (isHybrid) FongKeyPrefs.VOICE_HYBRID else FongKeyPrefs.VOICE_ZIPFORMER
        val chunkShorts = ShortArray(VAD_WINDOW)
        val chunkFloats = FloatArray(VAD_WINDOW)
        val hybridLiveBuf = if (isHybrid) FloatArray(MAX_LIVE_SAMPLES) else null
        var hybridLiveLen = 0
        var tailTaskEnqueued = false
        var stream: com.k2fsa.sherpa.onnx.OnlineStream? = null

        try {
            val recog = ensureZipformerRecognizer(sessionNonce, modelDir, callback, keepWhisper = isHybrid) ?: run {
                if (!isSessionKilled(sessionNonce)) {
                    errorCount++
                    runCatching { callback.onError(sessionNonce, 2, "Zipformer model incomplete") }
                }
                return
            }
            if (whisperDirForHybrid != null) {
                val whispReady = ensureWhisperRecognizer(sessionNonce, whisperDirForHybrid, callback, keepZipformer = true)
                if (!whispReady) {
                    if (!isSessionKilled(sessionNonce)) {
                        errorCount++
                        runCatching { callback.onError(sessionNonce, 2, "Whisper model incomplete for Hybrid Pass 2") }
                    }
                    return
                }
            }
            val vadInst = ensureSileroVad(vadThreshold)

            val rec: AudioRecord = synchronized(sessionLock) {
                if (activeNonce.get() != sessionNonce || isSessionKilled(sessionNonce)) return
                val created = createAudioRecordWithNoiseSuppressionLocked() ?: run {
                    errorCount++
                    runCatching { callback.onError(sessionNonce, 5, "AudioRecord init failed") }
                    return
                }
                audioRecord = created
                recording.set(true)
                created.startRecording()
                created
            }
            runCatching { callback.onStateChanged(sessionNonce, 2) }

            stream = synchronized(zipformerLock) {
                if (zipformerRecognizer !== recog) return
                recog.createStream("")
            }
            var nonZero = 0
            var zeroFrames = 0
            var rev = 0
            var lastText = ""
            var lastHumanSpeechMs = SystemClock.elapsedRealtime()
            var lastLevelEmitMs = 0L

            while (recording.get() && !finishRequested.get() && activeNonce.get() == sessionNonce && !isSessionKilled(sessionNonce)) {
                if (interruptRequested.compareAndSet(true, false)) {
                    synchronized(zipformerLock) {
                        if (zipformerRecognizer === recog) recog.reset(stream)
                    }
                    synchronized(vadLock) { vadInst?.reset() }
                    if (hybridLiveBuf != null && hybridLiveLen > 0) {
                        NativePcmWipe.scrub(hybridLiveBuf, hybridLiveLen)
                        hybridLiveLen = 0
                    }
                    lastText = ""
                    lastHumanSpeechMs = SystemClock.elapsedRealtime()
                }
                val read = rec.read(chunkShorts, 0, chunkShorts.size)
                if (read <= 0) break

                var sqSum = 0.0
                for (i in 0 until read) {
                    val s = chunkShorts[i]
                    if (s.toInt() != 0) nonZero++
                    val f = s / 32768.0f
                    chunkFloats[i] = f
                    sqSum += (f * f)
                }
                if (nonZero == 0) {
                    zeroFrames++
                    if (zeroFrames >= 16) {
                        errorCount++
                        runCatching { callback.onError(sessionNonce, 3, "All-zero PCM for 500ms") }
                        return
                    }
                }

                val rms = sqrt(sqSum / read.coerceAtLeast(1)).toFloat()
                val level = (rms * 420f).toInt().coerceIn(0, 100)
                val shortSlice = if (read == VAD_WINDOW) null else chunkFloats.copyOf(read)
                val slice = shortSlice ?: chunkFloats

                val speechDetected: Boolean
                try {
                    speechDetected = if (vadInst != null) {
                        synchronized(vadLock) {
                            vadInst.acceptWaveform(slice)
                            // Drain completed VAD segments immediately so native PCM never accumulates in heap (P0-2)
                            while (!vadInst.empty()) {
                                val seg = vadInst.front()
                                vadInst.pop()
                                NativePcmWipe.scrub(seg.samples)
                            }
                            vadInst.isSpeechDetected()
                        }
                    } else {
                        rms > 0.025f
                    }

                    val now = SystemClock.elapsedRealtime()
                    if (speechDetected) {
                        lastHumanSpeechMs = now
                    } else if (lastText.isEmpty() && hybridLiveBuf != null && hybridLiveLen > 0) {
                        // Scrub stale non-speech PCM so it never prepends to the next utterance
                        NativePcmWipe.scrub(hybridLiveBuf, hybridLiveLen)
                        hybridLiveLen = 0
                    }
                    if (speechDetected || lastText.isNotEmpty()) {
                        if (hybridLiveBuf != null) {
                            val toCopy = minOf(slice.size, MAX_LIVE_SAMPLES - hybridLiveLen)
                            if (toCopy > 0) {
                                System.arraycopy(slice, 0, hybridLiveBuf, hybridLiveLen, toCopy)
                                hybridLiveLen += toCopy
                            }
                        }
                        var partialToEmit: String? = null
                        var finalToEmit: String? = null
                        synchronized(zipformerLock) {
                            if (zipformerRecognizer === recog) {
                                stream.acceptWaveform(slice, SAMPLE_RATE)
                                while (recog.isReady(stream)) recog.decode(stream)
                                val text = recog.getResult(stream).text.trim()
                                if (text.isNotEmpty() && text != lastText) {
                                    lastText = text
                                    partialToEmit = text
                                }
                                if (recog.isEndpoint(stream) && lastText.isNotEmpty()) {
                                    finalToEmit = lastText
                                    lastText = ""
                                    recog.reset(stream)
                                }
                            }
                        }
                        if (partialToEmit != null && !isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                            rev++
                            runCatching {
                                callback.onTranscript(sessionNonce, utteranceEpoch.get(), rev, 0, emitMode, partialToEmit, partialToEmit, 0L)
                            }
                        }
                        if (finalToEmit != null && !isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                            val ep = utteranceEpoch.getAndIncrement()
                            if (isHybrid && hybridLiveBuf != null && hybridLiveLen >= (SAMPLE_RATE * 0.25f).toInt()) {
                                val snapshot = hybridLiveBuf.copyOf(hybridLiveLen)
                                NativePcmWipe.scrub(hybridLiveBuf, hybridLiveLen)
                                hybridLiveLen = 0
                                val fallbackDraft = finalToEmit!!
                                val submitted = runCatching {
                                    decodeWorker.execute {
                                        try {
                                            val refined = decodeWhisperSamples(snapshot).ifEmpty { fallbackDraft }
                                            if (refined.isNotEmpty() && isSessionStillDeliverable(sessionNonce)) {
                                                runCatching {
                                                    callback.onTranscript(
                                                        sessionNonce, ep, 999, 1,
                                                        FongKeyPrefs.VOICE_HYBRID, refined, refined, lastTtftMs,
                                                    )
                                                }
                                            }
                                        } finally {
                                            NativePcmWipe.scrub(snapshot)
                                        }
                                    }
                                    true
                                }.getOrDefault(false)
                                if (!submitted) {
                                    NativePcmWipe.scrub(snapshot)
                                    runCatching {
                                        callback.onTranscript(sessionNonce, ep, 999, 1, emitMode, fallbackDraft, fallbackDraft, 0L)
                                    }
                                }
                            } else {
                                if (hybridLiveBuf != null && hybridLiveLen > 0) {
                                    NativePcmWipe.scrub(hybridLiveBuf, hybridLiveLen)
                                    hybridLiveLen = 0
                                }
                                runCatching {
                                    callback.onTranscript(sessionNonce, ep, 999, 1, emitMode, finalToEmit, finalToEmit, 0L)
                                }
                            }
                        }
                    }

                    val silenceElapsed = now - lastHumanSpeechMs
                    val remSec = (((silenceTimeoutMs - silenceElapsed).coerceAtLeast(0L) + 999L) / 1000L).toInt()
                    if (now - lastLevelEmitMs >= 100L) {
                        lastLevelEmitMs = now
                        runCatching { callback.onAudioLevel(sessionNonce, level, speechDetected, remSec) }
                    }
                    if (silenceElapsed >= silenceTimeoutMs) break
                } finally {
                    if (shortSlice != null) NativePcmWipe.scrub(shortSlice)
                }
            }

            releaseAudioRecordOnCaptureThread()
            synchronized(sessionLock) {
                if (activeNonce.get() == sessionNonce) demoteForegroundImmediate()
            }
            if (lastText.isNotEmpty() && !isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                val ep = utteranceEpoch.getAndIncrement()
                if (isHybrid && hybridLiveBuf != null && hybridLiveLen >= (SAMPLE_RATE * 0.25f).toInt()) {
                    val tail = hybridLiveBuf.copyOf(hybridLiveLen)
                    NativePcmWipe.scrub(hybridLiveBuf, hybridLiveLen)
                    hybridLiveLen = 0
                    val fallbackTail = lastText
                    runCatching { callback.onStateChanged(sessionNonce, 3) }
                    tailTaskEnqueued = runCatching {
                        decodeWorker.execute {
                            try {
                                val refined = decodeWhisperSamples(tail).ifEmpty { fallbackTail }
                                if (refined.isNotEmpty() && isSessionStillDeliverable(sessionNonce)) {
                                    runCatching {
                                        callback.onTranscript(
                                            sessionNonce, ep, 999, 1,
                                            FongKeyPrefs.VOICE_HYBRID, refined, refined, lastTtftMs,
                                        )
                                    }
                                }
                            } finally {
                                NativePcmWipe.scrub(tail)
                                if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                                    runCatching { callback.onStateChanged(sessionNonce, 4) }
                                }
                                synchronized(sessionLock) {
                                    if (activeNonce.get() == sessionNonce) activeNonce.set(0L)
                                }
                                scheduleIdleShutdown()
                            }
                        }
                        true
                    }.getOrDefault(false)
                    if (!tailTaskEnqueued) {
                        NativePcmWipe.scrub(tail)
                        runCatching {
                            callback.onTranscript(sessionNonce, ep, 999, 1, emitMode, fallbackTail, fallbackTail, 0L)
                            callback.onStateChanged(sessionNonce, 4)
                        }
                    }
                } else {
                    runCatching {
                        callback.onTranscript(sessionNonce, ep, 999, 1, emitMode, lastText, lastText, 0L)
                        callback.onStateChanged(sessionNonce, 4)
                    }
                }
            } else if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                runCatching { callback.onStateChanged(sessionNonce, 4) }
            }
        } catch (t: Throwable) {
            errorCount++
            if (!isSessionKilled(sessionNonce)) {
                runCatching { callback.onError(sessionNonce, 5, t.javaClass.simpleName) }
            }
        } finally {
            synchronized(zipformerLock) {
                runCatching { stream?.release() }
            }
            if (hybridLiveBuf != null) NativePcmWipe.scrub(hybridLiveBuf)
            NativePcmWipe.scrub(chunkShorts)
            NativePcmWipe.scrub(chunkFloats)
            synchronized(vadLock) { runCatching { vad?.reset() } }
            releaseAudioRecordOnCaptureThread()
            synchronized(sessionLock) {
                if (activeNonce.get() == sessionNonce) {
                    demoteForegroundImmediate()
                    if (!tailTaskEnqueued) activeNonce.set(0L)
                }
            }
            if (!tailTaskEnqueued) {
                scheduleIdleShutdown()
            }
        }
    }

    private fun createAudioRecordWithNoiseSuppressionLocked(): AudioRecord? {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(SAMPLE_RATE / 4 * 2)
        val rec = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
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
        return rec
    }

    /** Safe to call from Binder threads: only unblocks rec.read() via stop(), NEVER calls release() cross-thread! */
    private fun requestStopRecordingNonReleasingLocked() {
        recording.set(false)
        runCatching { audioRecord?.stop() }
    }

    /** Called EXCLUSIVELY on captureWorker (in normal stop & finally) once rec.read() has exited! */
    private fun releaseAudioRecordOnCaptureThread() {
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

    private fun tryPromoteMicrophoneFgs(): Boolean {
        val notif = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("FongKey 離線語音聆聽中")
            .setContentText("本機降噪＋人聲過濾，零資料上傳")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIF_ID, notif)
            }
            true
        }.getOrDefault(false)
    }

    private fun demoteForegroundImmediate() {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
    }

    private fun scheduleIdleShutdown() {
        if (serviceDestroyed.get()) return
        mainHandler.removeCallbacks(idleShutdownRunnable)
        mainHandler.postDelayed(idleShutdownRunnable, IDLE_TTL_MS)
    }

    private fun resolveWhisperModelDir(): File? =
        OfflineModelRegistry.resolveWhisperDir(this)

    private fun resolveZipformerModelDir(): File? =
        OfflineModelRegistry.resolveZipformerDir(this)

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(
                CHANNEL_ID,
                "FongKey 離線語音",
                NotificationManager.IMPORTANCE_LOW,
            )
            nm?.createNotificationChannel(ch)
        }
    }
}

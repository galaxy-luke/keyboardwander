package com.keyboardwander.offlineai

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
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.IVoiceCallback
import com.keyboardwander.ipc.IVoiceService
import com.keyboardwander.ipc.OfflineModelRegistry
import com.keyboardwander.ipc.SystemVoiceImeHelper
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
import kotlin.math.pow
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
        const val PROTOCOL_VERSION = 4
        const val STATE_PAUSED_MANUAL = 4
        const val STATE_CLOSED_SILENCE_TIMEOUT = 5
        const val EXTRA_NONCE = "fk_nonce"
        const val ACTION_START_FGS_FROM_TRAMPOLINE = "com.keyboardwander.offlineai.START_FGS"

        private const val CHANNEL_ID = "keyboardwander_offline_voice"
        private const val NOTIF_ID = 7001
        private const val SAMPLE_RATE = 16000
        private const val VAD_WINDOW = 512 // 32ms at 16kHz (required by Silero VAD)
        private const val MAX_LIVE_SAMPLES = SAMPLE_RATE * 15 // 15s rolling utterance cap (aligned with Zipformer rule3)
        private const val PRE_ROLL_SAMPLES = SAMPLE_RATE / 2 // 0.5s continuous pre-roll so opening syllables never clip
        private const val PREVIEW_INTERVAL_MS = 450L
        private const val MIN_PREVIEW_SAMPLES = (SAMPLE_RATE * 0.35f).toInt()
        private const val MIN_COMMIT_SAMPLES = (SAMPLE_RATE * 0.22f).toInt()
        private const val IDLE_TTL_MS = 90_000L

        private val HALLUCINATION_SUBSTRINGS = listOf(
            "字幕由", "字幕提供", "謝謝觀看", "感谢观看", "請不吝點贊", "请不吝点赞",
            "訂閱轉發", "订阅转发", "Amara.org", "MBC", "Subtitles by", "Thank you for watching",
        )
    }

    private val captureWorker = Executors.newSingleThreadExecutor()
    private val decodeWorker = Executors.newSingleThreadExecutor()
    private val modelLoader = Executors.newSingleThreadExecutor()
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

    // Guarded by mainHandler EXCLUSIVELY (System / Google in-app SpeechRecognizer)
    private var sysSpeechRecognizer: SpeechRecognizer? = null
    private var sysSpeechNonce: Long = 0L
    private var sysSpeechListening: Boolean = false
    private var sysSpeechFinishNow: (() -> Unit)? = null
    private var sysSpeechScheduleRestart: (() -> Unit)? = null
    private var sysSpeechTicker: Runnable? = null
    private var sysSpeechRestartRunnable: Runnable? = null
    private var sysSpeechFinishWatchdog: Runnable? = null
    private var sysSpeechInterruptWatchdog: Runnable? = null

    @Volatile private var activeSessionIsGoogleSystem: Boolean = false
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

        override fun prewarm(engineMode: Int, vadThresholdX100: Int) {
            assertSameUid()
            if (engineMode == KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM) return
            if (serviceDestroyed.get() || activeNonce.get() != 0L || recording.get()) return
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
            mainHandler.removeCallbacks(idleShutdownRunnable)
            val vadThresh = (vadThresholdX100.coerceIn(30, 85)) / 100f
            val isHybrid = (engineMode == KeyboardWanderPrefs.VOICE_HYBRID)
            val useZipformer = (engineMode == KeyboardWanderPrefs.VOICE_ZIPFORMER)
            val zipDir = if (useZipformer || isHybrid) resolveZipformerModelDir() else null
            val whispDir = if (!useZipformer || isHybrid) resolveWhisperModelDir() else null
            runCatching {
                modelLoader.execute {
                    if (serviceDestroyed.get() || activeNonce.get() != 0L || recording.get()) return@execute
                    ensureSileroVad(vadThresh)
                    if (isHybrid && zipDir != null && whispDir != null) {
                        ensureZipformerRecognizer(0L, zipDir, callback = null, keepWhisper = true)
                        ensureWhisperRecognizer(0L, whispDir, callback = null, keepZipformer = true)
                    } else if (useZipformer && zipDir != null) {
                        ensureZipformerRecognizer(0L, zipDir, callback = null, keepWhisper = false)
                    } else if (whispDir != null) {
                        ensureWhisperRecognizer(0L, whispDir, callback = null, keepZipformer = false)
                    }
                    if (!recording.get() && activeNonce.get() == 0L) {
                        scheduleIdleShutdown()
                    }
                }
            }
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

            val useGoogleSystem = (engineMode == KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM)
            val isHybrid = (engineMode == KeyboardWanderPrefs.VOICE_HYBRID)
            val useZipformer = (engineMode == KeyboardWanderPrefs.VOICE_ZIPFORMER)
            val zipDir = if (!useGoogleSystem && (useZipformer || isHybrid)) resolveZipformerModelDir() else null
            val whispDir = if (!useGoogleSystem && (!useZipformer || isHybrid)) resolveWhisperModelDir() else null
            if (!useGoogleSystem) {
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
            }

            mainHandler.removeCallbacks(idleShutdownRunnable)

            synchronized(sessionLock) {
                val prev = activeNonce.get()
                if (prev > 0L && prev < sessionNonce) {
                    killedUpToNonce.set(prev)
                }
                requestStopRecordingNonReleasingLocked()
                activeSessionIsGoogleSystem = useGoogleSystem
                activeNonce.set(sessionNonce)
                utteranceEpoch.incrementAndGet()
                finishRequested.set(false)
                interruptRequested.set(false)
            }
            mainHandler.post { stopSystemSpeechOnMainThread() }

            var waitForTrampolineLatch: java.util.concurrent.CountDownLatch? = null
            if (!useGoogleSystem && !tryPromoteMicrophoneFgs()) {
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
                    if (useGoogleSystem) {
                        startSystemSpeechSession(sessionNonce, convertToTaiwanTrad, timeoutMs, callback)
                    } else if (isHybrid && zipDir != null && whispDir != null) {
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
                mainHandler.post {
                    if (sysSpeechNonce == sessionNonce && sysSpeechRecognizer != null) {
                        runCatching { sysSpeechRecognizer?.cancel() }
                        sysSpeechInterruptWatchdog?.let { mainHandler.removeCallbacks(it) }
                        val wd = Runnable {
                            if (sysSpeechNonce == sessionNonce && interruptRequested.compareAndSet(true, false)) {
                                sysSpeechListening = false
                                sysSpeechScheduleRestart?.invoke()
                            }
                        }
                        sysSpeechInterruptWatchdog = wd
                        mainHandler.postDelayed(wd, 600L)
                    }
                }
            }
        }

        override fun finishSession(sessionNonce: Long) {
            assertSameUid()
            if (activeNonce.get() == sessionNonce && !isSessionKilled(sessionNonce)) {
                finishRequested.set(true)
                mainHandler.post {
                    if (sysSpeechNonce == sessionNonce) {
                        if (!sysSpeechListening) {
                            sysSpeechFinishNow?.invoke()
                        } else {
                            runCatching { sysSpeechRecognizer?.stopListening() }
                            sysSpeechFinishWatchdog?.let { mainHandler.removeCallbacks(it) }
                            val wd = Runnable {
                                if (sysSpeechNonce == sessionNonce) {
                                    sysSpeechFinishNow?.invoke()
                                }
                            }
                            sysSpeechFinishWatchdog = wd
                            mainHandler.postDelayed(wd, 1200L)
                        }
                    }
                }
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
            mainHandler.post { stopSystemSpeechOnMainThread() }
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
        modelLoader.shutdown()
        runCatching { modelLoader.awaitTermination(600L, TimeUnit.MILLISECONDS) }
        decodeWorker.shutdown()
        runCatching { decodeWorker.awaitTermination(800L, TimeUnit.MILLISECONDS) }
        releaseAllModels()
        super.onDestroy()
        if (Looper.myLooper() == Looper.getMainLooper()) {
            stopSystemSpeechOnMainThread()
        } else {
            mainHandler.post { stopSystemSpeechOnMainThread() }
        }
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

    private fun ensureWhisperRecognizer(
        sessionNonce: Long,
        modelDir: File,
        callback: IVoiceCallback?,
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
        synchronized(whisperLock) {
            if (whisperRecognizer != null) return true
            if (sessionNonce > 0L && isSessionKilled(sessionNonce)) return false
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
        callback: IVoiceCallback?,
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
        synchronized(zipformerLock) {
            zipformerRecognizer?.let { return it }
            if (sessionNonce > 0L && isSessionKilled(sessionNonce)) return null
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
        val modelsReady = AtomicBoolean(false)
        val modelFailed = AtomicBoolean(false)
        var vadInst: Vad? = null

        try {
            val alreadyLoaded = synchronized(whisperLock) { whisperRecognizer != null } &&
                synchronized(vadLock) { vad != null && abs(loadedVadThreshold - vadThreshold) < 0.01f }
            if (alreadyLoaded) {
                vadInst = ensureSileroVad(vadThreshold)
                modelsReady.set(true)
            } else {
                // Load Whisper + VAD in parallel while AudioRecord starts IMMEDIATELY (0ms opening audio loss)
                modelLoader.execute {
                    val ok = ensureWhisperRecognizer(sessionNonce, modelDir, callback = null)
                    val loadedVad = if (ok) ensureSileroVad(vadThreshold) else null
                    vadInst = loadedVad
                    if (!ok) modelFailed.set(true)
                    modelsReady.set(true)
                }
            }

            // Atomically check kill state and start AudioRecord FIRST under sessionLock!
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
            runCatching { callback.onStateChanged(sessionNonce, 2) } // LISTENING immediately from frame #0

            var nonZeroSamples = 0
            var zeroFramesAtStart = 0
            var lastHumanSpeechMs = SystemClock.elapsedRealtime()
            var lastLevelEmitMs = 0L
            var lastPreviewMs = 0L
            var revCounter = 0
            var vadCaughtUp = alreadyLoaded
            var hasAudioActivity = false

            while (recording.get() && !finishRequested.get() && activeNonce.get() == sessionNonce && !isSessionKilled(sessionNonce)) {
                if (modelFailed.get()) {
                    if (!isSessionKilled(sessionNonce)) {
                        errorCount++
                        runCatching { callback.onError(sessionNonce, 2, "Whisper model load failed") }
                    }
                    return
                }
                if (interruptRequested.compareAndSet(true, false)) {
                    NativePcmWipe.scrub(liveBuf, liveLen)
                    liveLen = 0
                    hasAudioActivity = false
                    synchronized(vadLock) { vadInst?.reset() }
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
                    if (zeroFramesAtStart >= 32) {
                        errorCount++
                        runCatching { callback.onError(sessionNonce, 3, "All-zero PCM for 1s") }
                        return
                    }
                }

                val rms = sqrt(sqSum / read.coerceAtLeast(1)).toFloat()
                val level0To100 = computePerceptualAudioLevel(rms)
                val now = SystemClock.elapsedRealtime()

                // Continuous full-time capture from millisecond 0 (NEVER drop opening words waiting for VAD!)
                val toCopy = minOf(read, MAX_LIVE_SAMPLES - liveLen)
                if (toCopy > 0) {
                    System.arraycopy(chunkFloats, 0, liveBuf, liveLen, toCopy)
                    liveLen += toCopy
                }

                var speechDetected = (rms > 0.015f)
                if (modelsReady.get()) {
                    val v = vadInst
                    if (v != null) {
                        if (!vadCaughtUp) {
                            vadCaughtUp = true
                            synchronized(vadLock) {
                                var off = 0
                                while (off + VAD_WINDOW <= liveLen) {
                                    val w = liveBuf.copyOfRange(off, off + VAD_WINDOW)
                                    v.acceptWaveform(w)
                                    NativePcmWipe.scrub(w)
                                    off += VAD_WINDOW
                                }
                                speechDetected = v.isSpeechDetected() || speechDetected
                            }
                        } else {
                            val shortFrame = if (read == VAD_WINDOW) null else chunkFloats.copyOf(read)
                            val frame = shortFrame ?: chunkFloats
                            try {
                                synchronized(vadLock) {
                                    v.acceptWaveform(frame)
                                    speechDetected = v.isSpeechDetected() || (rms > 0.015f)
                                }
                            } finally {
                                if (shortFrame != null) NativePcmWipe.scrub(shortFrame)
                            }
                        }
                    }
                }

                if (speechDetected) {
                    lastHumanSpeechMs = now
                    hasAudioActivity = true
                }

                // Compact pre-roll during pure pre-speech silence so Whisper stays fast while preserving 0.5s pre-roll
                if (!hasAudioActivity && liveLen > PRE_ROLL_SAMPLES * 2 && !previewBusy.get() &&
                    now - lastHumanSpeechMs > 1800L
                ) {
                    val keep = liveBuf.copyOfRange(liveLen - PRE_ROLL_SAMPLES, liveLen)
                    NativePcmWipe.scrub(liveBuf, liveLen)
                    System.arraycopy(keep, 0, liveBuf, 0, PRE_ROLL_SAMPLES)
                    NativePcmWipe.scrub(keep)
                    liveLen = PRE_ROLL_SAMPLES
                }

                // Fast live preview while speaking (450ms cadence once >= 0.35s captured)
                if (modelsReady.get() && hasAudioActivity && liveLen >= MIN_PREVIEW_SAMPLES &&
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
                                            KeyboardWanderPrefs.VOICE_WHISPER, text, lastTtftMs,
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

                // Finalize completed speech segment detected by Silero VAD using pre-rolled liveBuf
                val vForSeg = if (modelsReady.get()) vadInst else null
                if (vForSeg != null) {
                    while (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                        val samples: FloatArray = synchronized(vadLock) {
                            if (vForSeg.empty()) return@synchronized FloatArray(0)
                            val seg = vForSeg.front()
                            vForSeg.pop()
                            seg.samples
                        }
                        if (samples.isEmpty()) break
                        val useFullBuf = hasAudioActivity && liveLen >= MIN_COMMIT_SAMPLES
                        val commitSamples = if (useFullBuf) liveBuf.copyOf(liveLen) else samples.copyOf()
                        NativePcmWipe.scrub(samples)
                        NativePcmWipe.scrub(liveBuf, liveLen)
                        liveLen = 0
                        hasAudioActivity = false
                        if (commitSamples.size >= MIN_COMMIT_SAMPLES) {
                            val epochForSeg = utteranceEpoch.getAndIncrement()
                            runCatching { callback.onStateChanged(sessionNonce, 3) }
                            val submitted = runCatching {
                                decodeWorker.execute {
                                    try {
                                        val text = decodeWhisperSamples(commitSamples)
                                        if (text.isNotEmpty() && isSessionStillDeliverable(sessionNonce)) {
                                            runCatching {
                                                callback.onTranscript(
                                                    sessionNonce, epochForSeg, 999, 1,
                                                    KeyboardWanderPrefs.VOICE_WHISPER, text, lastTtftMs,
                                                )
                                            }
                                        }
                                    } finally {
                                        NativePcmWipe.scrub(commitSamples)
                                        if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce && recording.get()) {
                                            runCatching { callback.onStateChanged(sessionNonce, 2) }
                                        }
                                    }
                                }
                                true
                            }.getOrDefault(false)
                            if (!submitted) NativePcmWipe.scrub(commitSamples)
                        } else {
                            NativePcmWipe.scrub(commitSamples)
                        }
                    }
                }

                val silenceElapsed = now - lastHumanSpeechMs
                val remainingSec = (((silenceTimeoutMs - silenceElapsed).coerceAtLeast(0L) + 999L) / 1000L).toInt()
                if (now - lastLevelEmitMs >= 45L) {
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

            val exitState = if (timedOut && !finishRequested.get()) {
                STATE_CLOSED_SILENCE_TIMEOUT
            } else {
                STATE_PAUSED_MANUAL
            }
            if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce &&
                hasAudioActivity && liveLen >= MIN_COMMIT_SAMPLES
            ) {
                val tail = liveBuf.copyOf(liveLen)
                val ep = utteranceEpoch.getAndIncrement()
                runCatching { callback.onStateChanged(sessionNonce, 3) }
                tailTaskEnqueued = runCatching {
                    decodeWorker.execute {
                        try {
                            ensureWhisperRecognizer(sessionNonce, modelDir, callback = null)
                            val text = decodeWhisperSamples(tail)
                            if (text.isNotEmpty() && isSessionStillDeliverable(sessionNonce)) {
                                runCatching {
                                    callback.onTranscript(
                                        sessionNonce, ep, 999, 1,
                                        KeyboardWanderPrefs.VOICE_WHISPER, text, lastTtftMs,
                                    )
                                }
                            }
                        } finally {
                            NativePcmWipe.scrub(tail)
                            if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                                runCatching { callback.onStateChanged(sessionNonce, exitState) }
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
                runCatching { callback.onStateChanged(sessionNonce, exitState) }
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
        val emitMode = if (isHybrid) KeyboardWanderPrefs.VOICE_HYBRID else KeyboardWanderPrefs.VOICE_ZIPFORMER
        val chunkShorts = ShortArray(VAD_WINDOW)
        val chunkFloats = FloatArray(VAD_WINDOW)
        val preLoadBuf = FloatArray(MAX_LIVE_SAMPLES)
        var preLoadLen = 0
        val hybridLiveBuf = if (isHybrid) FloatArray(MAX_LIVE_SAMPLES) else null
        var hybridLiveLen = 0
        var tailTaskEnqueued = false
        var timedOut = false
        var stream: com.k2fsa.sherpa.onnx.OnlineStream? = null
        var recog: OnlineRecognizer? = null
        var vadInst: Vad? = null
        val zipReadyFlag = AtomicBoolean(false)
        val modelFailed = AtomicBoolean(false)

        try {
            val zipAlreadyLoaded = synchronized(zipformerLock) { zipformerRecognizer }
            val whispOkOrUnneeded = !isHybrid || synchronized(whisperLock) { whisperRecognizer != null }
            val vadAlreadyLoaded = synchronized(vadLock) { vad != null && abs(loadedVadThreshold - vadThreshold) < 0.01f }
            if (zipAlreadyLoaded != null && whispOkOrUnneeded && vadAlreadyLoaded) {
                recog = zipAlreadyLoaded
                vadInst = ensureSileroVad(vadThreshold)
                zipReadyFlag.set(true)
            } else {
                // Start AudioRecord FIRST; load Zipformer + optional Whisper + VAD in parallel without losing opening words!
                modelLoader.execute {
                    val loadedZip = ensureZipformerRecognizer(sessionNonce, modelDir, callback = null, keepWhisper = isHybrid)
                    if (loadedZip == null) {
                        modelFailed.set(true)
                    } else {
                        recog = loadedZip
                        vadInst = ensureSileroVad(vadThreshold)
                        zipReadyFlag.set(true)
                        if (whisperDirForHybrid != null) {
                            ensureWhisperRecognizer(sessionNonce, whisperDirForHybrid, callback = null, keepZipformer = true)
                        }
                    }
                }
            }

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
            runCatching { callback.onStateChanged(sessionNonce, 2) } // LISTENING immediately from frame #0

            var nonZero = 0
            var zeroFrames = 0
            var rev = 0
            var lastText = ""
            var lastHumanSpeechMs = SystemClock.elapsedRealtime()
            var lastLevelEmitMs = 0L

            while (recording.get() && !finishRequested.get() && activeNonce.get() == sessionNonce && !isSessionKilled(sessionNonce)) {
                if (modelFailed.get()) {
                    if (!isSessionKilled(sessionNonce)) {
                        errorCount++
                        runCatching { callback.onError(sessionNonce, 2, "Zipformer model incomplete") }
                    }
                    return
                }
                if (interruptRequested.compareAndSet(true, false)) {
                    val activeRecog = recog
                    val activeStream = stream
                    if (activeRecog != null && activeStream != null) {
                        synchronized(zipformerLock) {
                            if (zipformerRecognizer === activeRecog) activeRecog.reset(activeStream)
                        }
                    }
                    NativePcmWipe.scrub(preLoadBuf, preLoadLen)
                    preLoadLen = 0
                    synchronized(vadLock) { vadInst?.reset() }
                    if (hybridLiveBuf != null && hybridLiveLen > 0) {
                        NativePcmWipe.scrub(hybridLiveBuf, hybridLiveLen)
                        hybridLiveLen = 0
                    }
                    lastText = ""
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
                    if (zeroFrames >= 32) {
                        errorCount++
                        runCatching { callback.onError(sessionNonce, 3, "All-zero PCM for 1s") }
                        return
                    }
                }

                val rms = sqrt(sqSum / read.coerceAtLeast(1)).toFloat()
                val level = computePerceptualAudioLevel(rms)
                val shortSlice = if (read == VAD_WINDOW) null else chunkFloats.copyOf(read)
                val slice = shortSlice ?: chunkFloats
                val now = SystemClock.elapsedRealtime()

                try {
                    if (!zipReadyFlag.get() || recog == null) {
                        val toCopy = minOf(slice.size, MAX_LIVE_SAMPLES - preLoadLen)
                        if (toCopy > 0) {
                            System.arraycopy(slice, 0, preLoadBuf, preLoadLen, toCopy)
                            preLoadLen += toCopy
                        }
                        if (rms > 0.015f) lastHumanSpeechMs = now
                        val silenceElapsed = now - lastHumanSpeechMs
                        val remSec = (((silenceTimeoutMs - silenceElapsed).coerceAtLeast(0L) + 999L) / 1000L).toInt()
                        if (now - lastLevelEmitMs >= 45L) {
                            lastLevelEmitMs = now
                            runCatching { callback.onAudioLevel(sessionNonce, level, rms > 0.015f, remSec) }
                        }
                        if (silenceElapsed >= silenceTimeoutMs) {
                            timedOut = true
                            break
                        }
                        continue
                    }

                    val activeRecog = recog!!
                    if (stream == null) {
                        stream = synchronized(zipformerLock) {
                            if (zipformerRecognizer !== activeRecog) null else activeRecog.createStream("")
                        }
                        val activeStream = stream ?: break
                        if (preLoadLen > 0) {
                            val preSlice = preLoadBuf.copyOf(preLoadLen)
                            synchronized(zipformerLock) {
                                if (zipformerRecognizer === activeRecog) {
                                    activeStream.acceptWaveform(preSlice, SAMPLE_RATE)
                                    while (activeRecog.isReady(activeStream)) activeRecog.decode(activeStream)
                                    val t = activeRecog.getResult(activeStream).text.trim()
                                    if (t.isNotEmpty() && t != lastText) {
                                        lastText = t
                                    }
                                }
                            }
                            if (hybridLiveBuf != null) {
                                val hc = minOf(preSlice.size, MAX_LIVE_SAMPLES - hybridLiveLen)
                                if (hc > 0) {
                                    System.arraycopy(preSlice, 0, hybridLiveBuf, hybridLiveLen, hc)
                                    hybridLiveLen += hc
                                }
                            }
                            NativePcmWipe.scrub(preSlice)
                            NativePcmWipe.scrub(preLoadBuf, preLoadLen)
                            preLoadLen = 0
                            if (lastText.isNotEmpty() && !isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                                rev++
                                lastHumanSpeechMs = now
                                runCatching {
                                    callback.onTranscript(sessionNonce, utteranceEpoch.get(), rev, 0, emitMode, lastText, 0L)
                                }
                            }
                        }
                    }
                    val activeStream = stream!!

                    val v = vadInst
                    val speechDetected = if (v != null) {
                        synchronized(vadLock) {
                            v.acceptWaveform(slice)
                            while (!v.empty()) {
                                val seg = v.front()
                                v.pop()
                                NativePcmWipe.scrub(seg.samples)
                            }
                            v.isSpeechDetected()
                        }
                    } else {
                        rms > 0.025f
                    }

                    // Continuous full-time capture into Zipformer from sample #0 (ZERO VAD gate dropping initial words!)
                    var partialToEmit: String? = null
                    var finalToEmit: String? = null
                    synchronized(zipformerLock) {
                        if (zipformerRecognizer === activeRecog) {
                            activeStream.acceptWaveform(slice, SAMPLE_RATE)
                            while (activeRecog.isReady(activeStream)) activeRecog.decode(activeStream)
                            val text = activeRecog.getResult(activeStream).text.trim()
                            if (text.isNotEmpty() && text != lastText) {
                                lastText = text
                                partialToEmit = text
                            }
                            if (activeRecog.isEndpoint(activeStream) && lastText.isNotEmpty()) {
                                finalToEmit = lastText
                                lastText = ""
                                activeRecog.reset(activeStream)
                            }
                        }
                    }

                    if (speechDetected || partialToEmit != null || lastText.isNotEmpty() || rms > 0.015f) {
                        lastHumanSpeechMs = now
                    }

                    if (hybridLiveBuf != null) {
                        if (lastText.isEmpty() && !speechDetected && rms <= 0.015f &&
                            hybridLiveLen > PRE_ROLL_SAMPLES * 2 && now - lastHumanSpeechMs > 1800L
                        ) {
                            val keep = hybridLiveBuf.copyOfRange(hybridLiveLen - PRE_ROLL_SAMPLES, hybridLiveLen)
                            NativePcmWipe.scrub(hybridLiveBuf, hybridLiveLen)
                            System.arraycopy(keep, 0, hybridLiveBuf, 0, PRE_ROLL_SAMPLES)
                            NativePcmWipe.scrub(keep)
                            hybridLiveLen = PRE_ROLL_SAMPLES
                        }
                        val toCopy = minOf(slice.size, MAX_LIVE_SAMPLES - hybridLiveLen)
                        if (toCopy > 0) {
                            System.arraycopy(slice, 0, hybridLiveBuf, hybridLiveLen, toCopy)
                            hybridLiveLen += toCopy
                        }
                    }

                    if (partialToEmit != null && !isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                        rev++
                        runCatching {
                            callback.onTranscript(sessionNonce, utteranceEpoch.get(), rev, 0, emitMode, partialToEmit!!, 0L)
                        }
                    }
                    if (finalToEmit != null && !isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                        val ep = utteranceEpoch.getAndIncrement()
                        if (isHybrid && hybridLiveBuf != null && hybridLiveLen >= MIN_COMMIT_SAMPLES) {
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
                                                    KeyboardWanderPrefs.VOICE_HYBRID, refined, lastTtftMs,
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
                                    callback.onTranscript(sessionNonce, ep, 999, 1, emitMode, fallbackDraft, 0L)
                                }
                            }
                        } else {
                            if (hybridLiveBuf != null && hybridLiveLen > 0) {
                                NativePcmWipe.scrub(hybridLiveBuf, hybridLiveLen)
                                hybridLiveLen = 0
                            }
                            runCatching {
                                callback.onTranscript(sessionNonce, ep, 999, 1, emitMode, finalToEmit!!, 0L)
                            }
                        }
                    }

                    val silenceElapsed = now - lastHumanSpeechMs
                    val remSec = (((silenceTimeoutMs - silenceElapsed).coerceAtLeast(0L) + 999L) / 1000L).toInt()
                    if (now - lastLevelEmitMs >= 45L) {
                        lastLevelEmitMs = now
                        runCatching { callback.onAudioLevel(sessionNonce, level, speechDetected, remSec) }
                    }
                    if (silenceElapsed >= silenceTimeoutMs) {
                        timedOut = true
                        break
                    }
                } finally {
                    if (shortSlice != null) NativePcmWipe.scrub(shortSlice)
                }
            }

            releaseAudioRecordOnCaptureThread()
            synchronized(sessionLock) {
                if (activeNonce.get() == sessionNonce) demoteForegroundImmediate()
            }
            val exitState = if (timedOut && !finishRequested.get()) {
                STATE_CLOSED_SILENCE_TIMEOUT
            } else {
                STATE_PAUSED_MANUAL
            }
            if (lastText.isNotEmpty() && !isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                val ep = utteranceEpoch.getAndIncrement()
                if (isHybrid && hybridLiveBuf != null && hybridLiveLen >= MIN_COMMIT_SAMPLES) {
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
                                            KeyboardWanderPrefs.VOICE_HYBRID, refined, lastTtftMs,
                                        )
                                    }
                                }
                            } finally {
                                NativePcmWipe.scrub(tail)
                                if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                                    runCatching { callback.onStateChanged(sessionNonce, exitState) }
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
                            callback.onTranscript(sessionNonce, ep, 999, 1, emitMode, fallbackTail, 0L)
                            callback.onStateChanged(sessionNonce, exitState)
                        }
                    }
                } else {
                    runCatching {
                        callback.onTranscript(sessionNonce, ep, 999, 1, emitMode, lastText, 0L)
                        callback.onStateChanged(sessionNonce, exitState)
                    }
                }
            } else if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                runCatching { callback.onStateChanged(sessionNonce, exitState) }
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
            NativePcmWipe.scrub(preLoadBuf)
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

    private fun stopSystemSpeechOnMainThread(expectedNonce: Long? = null) {
        if (expectedNonce != null && sysSpeechNonce != expectedNonce) return
        sysSpeechTicker?.let { mainHandler.removeCallbacks(it) }
        sysSpeechTicker = null
        sysSpeechRestartRunnable?.let { mainHandler.removeCallbacks(it) }
        sysSpeechRestartRunnable = null
        sysSpeechFinishWatchdog?.let { mainHandler.removeCallbacks(it) }
        sysSpeechFinishWatchdog = null
        sysSpeechInterruptWatchdog?.let { mainHandler.removeCallbacks(it) }
        sysSpeechInterruptWatchdog = null
        sysSpeechListening = false
        sysSpeechFinishNow = null
        sysSpeechScheduleRestart = null
        runCatching { sysSpeechRecognizer?.cancel() }
        runCatching { sysSpeechRecognizer?.destroy() }
        sysSpeechRecognizer = null
        sysSpeechNonce = 0L
    }

    private fun startSystemSpeechSession(
        sessionNonce: Long,
        convertToTaiwanTrad: Boolean,
        silenceTimeoutMs: Long,
        callback: IVoiceCallback,
    ) {
        mainHandler.post {
            if (isSessionKilled(sessionNonce) || activeNonce.get() != sessionNonce) return@post
            stopSystemSpeechOnMainThread()
            if (finishRequested.get()) {
                synchronized(sessionLock) {
                    if (activeNonce.get() == sessionNonce) activeNonce.set(0L)
                    finishRequested.set(false)
                }
                demoteForegroundImmediate()
                if (!isSessionKilled(sessionNonce)) {
                    runCatching { callback.onStateChanged(sessionNonce, 4) }
                }
                scheduleIdleShutdown()
                return@post
            }

            if (!SystemVoiceImeHelper.isSpeechServiceReady(this)) {
                errorCount++
                synchronized(sessionLock) {
                    if (activeNonce.get() == sessionNonce) activeNonce.set(0L)
                }
                demoteForegroundImmediate()
                runCatching {
                    callback.onError(
                        sessionNonce,
                        5,
                        "此裝置未提供系統／Google 語音辨識服務，請改回完全離線語音",
                    )
                }
                scheduleIdleShutdown()
                return@post
            }

            val comp = SystemVoiceImeHelper.findPreferredRecognitionService(this)?.component
            val recognizer = runCatching {
                if (comp != null) {
                    SpeechRecognizer.createSpeechRecognizer(this, comp)
                } else {
                    SpeechRecognizer.createSpeechRecognizer(this)
                }
            }.getOrNull()
            if (recognizer == null) {
                errorCount++
                synchronized(sessionLock) {
                    if (activeNonce.get() == sessionNonce) activeNonce.set(0L)
                }
                demoteForegroundImmediate()
                runCatching {
                    callback.onError(sessionNonce, 5, "無法初始化 Google／系統語音辨識服務")
                }
                scheduleIdleShutdown()
                return@post
            }

            sysSpeechRecognizer = recognizer
            sysSpeechNonce = sessionNonce

            val listenIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (convertToTaiwanTrad) "zh-TW" else "zh-CN")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
            }

            var utteranceId = 1
            var revSeq = 0
            var lastPartial = ""
            var speechSeen = false
            var lastActivityMs = SystemClock.elapsedRealtime()
            var lastLevelSentMs = 0L
            var transientRetries = 0
            var lastCountdownRem = -1

            fun scheduleNextListen(delayMs: Long) {
                sysSpeechRestartRunnable?.let { mainHandler.removeCallbacks(it) }
                val r = Runnable {
                    if (sysSpeechNonce != sessionNonce || isSessionKilled(sessionNonce) ||
                        activeNonce.get() != sessionNonce || finishRequested.get()
                    ) {
                        return@Runnable
                    }
                    sysSpeechListening = true
                    runCatching { recognizer.startListening(listenIntent) }.onFailure {
                        sysSpeechListening = false
                    }
                }
                sysSpeechRestartRunnable = r
                mainHandler.postDelayed(r, delayMs)
            }

            fun finishToState(endState: Int = STATE_PAUSED_MANUAL) {
                stopSystemSpeechOnMainThread(sessionNonce)
                synchronized(sessionLock) {
                    if (activeNonce.get() == sessionNonce) activeNonce.set(0L)
                    finishRequested.set(false)
                }
                demoteForegroundImmediate()
                if (!isSessionKilled(sessionNonce)) {
                    runCatching { callback.onStateChanged(sessionNonce, endState) }
                }
                scheduleIdleShutdown()
            }

            sysSpeechFinishNow = {
                if (lastPartial.isNotEmpty() && !isSessionKilled(sessionNonce)) {
                    runCatching {
                        callback.onTranscript(
                            sessionNonce, utteranceId, revSeq + 1, 1,
                            KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM, lastPartial, 0L,
                        )
                    }
                    lastPartial = ""
                }
                finishToState(STATE_PAUSED_MANUAL)
            }
            sysSpeechScheduleRestart = {
                utteranceId++
                revSeq = 0
                lastPartial = ""
                speechSeen = false
                scheduleNextListen(50L)
            }

            val ticker = object : Runnable {
                override fun run() {
                    if (sysSpeechNonce != sessionNonce || isSessionKilled(sessionNonce) ||
                        activeNonce.get() != sessionNonce
                    ) {
                        return
                    }
                    val silentMs = SystemClock.elapsedRealtime() - lastActivityMs
                    val remSec = if (!speechSeen && silentMs > silenceTimeoutMs - 3500L) {
                        ((silenceTimeoutMs - silentMs + 999L) / 1000L).toInt().coerceIn(0, 3)
                    } else {
                        -1
                    }
                    if (!speechSeen && silentMs >= silenceTimeoutMs && lastPartial.isEmpty()) {
                        finishToState(
                            if (finishRequested.get()) STATE_PAUSED_MANUAL else STATE_CLOSED_SILENCE_TIMEOUT,
                        )
                        return
                    }
                    if (remSec != lastCountdownRem) {
                        lastCountdownRem = remSec
                        runCatching { callback.onAudioLevel(sessionNonce, 4, speechSeen, remSec) }
                    }
                    mainHandler.postDelayed(this, 250L)
                }
            }
            sysSpeechTicker = ticker
            mainHandler.postDelayed(ticker, 250L)

            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    if (sysSpeechNonce != sessionNonce || isSessionKilled(sessionNonce)) return
                    runCatching { callback.onStateChanged(sessionNonce, 2) }
                }

                override fun onBeginningOfSpeech() {
                    if (sysSpeechNonce != sessionNonce || isSessionKilled(sessionNonce)) return
                    speechSeen = true
                    lastActivityMs = SystemClock.elapsedRealtime()
                }

                override fun onRmsChanged(rmsdB: Float) {
                    if (sysSpeechNonce != sessionNonce || isSessionKilled(sessionNonce)) return
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastLevelSentMs < 40L) return
                    lastLevelSentMs = now
                    val level = computeSystemRmsAudioLevel(rmsdB)
                    val liveSpeaking = level >= 22
                    if (liveSpeaking) lastActivityMs = now
                    val remSec = if (!speechSeen && (now - lastActivityMs) > silenceTimeoutMs - 3500L) {
                        ((silenceTimeoutMs - (now - lastActivityMs) + 999L) / 1000L).toInt().coerceIn(0, 3)
                    } else {
                        -1
                    }
                    runCatching { callback.onAudioLevel(sessionNonce, level, liveSpeaking, remSec) }
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    if (sysSpeechNonce != sessionNonce || isSessionKilled(sessionNonce)) return
                    speechSeen = false
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (sysSpeechNonce != sessionNonce || isSessionKilled(sessionNonce) || interruptRequested.get()) return
                    val text = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (text.isNotEmpty() && text != lastPartial) {
                        lastPartial = text
                        speechSeen = true
                        lastActivityMs = SystemClock.elapsedRealtime()
                        revSeq++
                        runCatching {
                            callback.onTranscript(
                                sessionNonce, utteranceId, revSeq, 0,
                                KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM, text, 0L,
                            )
                        }
                    }
                }

                override fun onResults(results: Bundle?) {
                    if (sysSpeechNonce != sessionNonce || isSessionKilled(sessionNonce)) return
                    sysSpeechListening = false
                    sysSpeechFinishWatchdog?.let { mainHandler.removeCallbacks(it) }
                    sysSpeechFinishWatchdog = null
                    sysSpeechInterruptWatchdog?.let { mainHandler.removeCallbacks(it) }
                    sysSpeechInterruptWatchdog = null
                    val raw = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    val finalText = if (raw.isNotEmpty()) raw else lastPartial
                    if (finalText.isNotEmpty() && !interruptRequested.get()) {
                        revSeq++
                        lastActivityMs = SystemClock.elapsedRealtime()
                        runCatching {
                            callback.onTranscript(
                                sessionNonce, utteranceId, revSeq, 1,
                                KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM, finalText, 0L,
                            )
                        }
                    }
                    utteranceId++
                    revSeq = 0
                    lastPartial = ""
                    speechSeen = false
                    transientRetries = 0
                    interruptRequested.set(false)

                    if (finishRequested.get() || activeNonce.get() != sessionNonce || isSessionKilled(sessionNonce)) {
                        finishToState(STATE_PAUSED_MANUAL)
                    } else {
                        scheduleNextListen(40L)
                    }
                }

                override fun onError(error: Int) {
                    if (sysSpeechNonce != sessionNonce || isSessionKilled(sessionNonce)) return
                    sysSpeechListening = false
                    sysSpeechFinishWatchdog?.let { mainHandler.removeCallbacks(it) }
                    sysSpeechFinishWatchdog = null
                    sysSpeechInterruptWatchdog?.let { mainHandler.removeCallbacks(it) }
                    sysSpeechInterruptWatchdog = null
                    if (interruptRequested.get()) {
                        interruptRequested.set(false)
                        utteranceId++
                        revSeq = 0
                        lastPartial = ""
                        speechSeen = false
                        scheduleNextListen(50L)
                        return
                    }
                    if (finishRequested.get()) {
                        if (lastPartial.isNotEmpty()) {
                            runCatching {
                                callback.onTranscript(
                                    sessionNonce, utteranceId, revSeq + 1, 1,
                                    KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM, lastPartial, 0L,
                                )
                            }
                        }
                        finishToState(STATE_PAUSED_MANUAL)
                        return
                    }
                    if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        lastPartial = ""
                        speechSeen = false
                        revSeq = 0
                        if (SystemClock.elapsedRealtime() - lastActivityMs < silenceTimeoutMs) {
                            scheduleNextListen(45L)
                        } else {
                            finishToState(STATE_CLOSED_SILENCE_TIMEOUT)
                        }
                        return
                    }
                    if ((error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT) &&
                        transientRetries < 2
                    ) {
                        transientRetries++
                        scheduleNextListen(220L)
                        return
                    }

                    stopSystemSpeechOnMainThread(sessionNonce)
                    synchronized(sessionLock) {
                        if (activeNonce.get() == sessionNonce) activeNonce.set(0L)
                    }
                    demoteForegroundImmediate()
                    val (errCode, errMsg) = when (error) {
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                            1 to "請先授予麥克風權限"
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                            5 to "Google 語音連線逾時或無網路（可隨時改回離線語音）"
                        SpeechRecognizer.ERROR_SERVER ->
                            5 to "Google 語音伺服器暫時無回應，請重試"
                        SpeechRecognizer.ERROR_AUDIO ->
                            3 to "麥克風擷取失敗，請重試"
                        else ->
                            5 to "系統／Google 語音辨識失敗 (錯誤碼 $error)"
                    }
                    errorCount++
                    runCatching { callback.onError(sessionNonce, errCode, errMsg) }
                    scheduleIdleShutdown()
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            runCatching { callback.onStateChanged(sessionNonce, 1) }
            sysSpeechListening = true
            runCatching { recognizer.startListening(listenIntent) }.onFailure {
                sysSpeechListening = false
                stopSystemSpeechOnMainThread(sessionNonce)
                synchronized(sessionLock) {
                    if (activeNonce.get() == sessionNonce) activeNonce.set(0L)
                }
                demoteForegroundImmediate()
                errorCount++
                runCatching { callback.onError(sessionNonce, 5, "無法啟動系統／Google 語音服務") }
                scheduleIdleShutdown()
            }
        }
    }

    private fun tryPromoteMicrophoneFgs(): Boolean {
        val isGoogleSys = activeSessionIsGoogleSystem
        val notif = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(if (isGoogleSys) "鍵盤漫遊 Google 系統語音中" else "鍵盤漫遊 離線語音聆聽中")
            .setContentText(
                if (isGoogleSys) "已由您自主開啟，僅語音交由 Google 系統語音服務" else "全程離線降噪＋即時轉譯，零資料上傳",
            )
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

    /**
     * Maps raw PCM RMS (0.0..1.0) to a noise-gated perceptual 0..100 meter:
     *  - Ambient silence / unclear murmur (<= 0.012) stays softly in 0..10 (tiny gentle wave).
     *  - Soft/unclear voice (0.012..0.022) stays low in 10..22.
     *  - Clear speech (> 0.022) expands perceptually across 24..100 for bold vertical bounce.
     */
    private fun computePerceptualAudioLevel(rms: Float): Int {
        if (rms <= 0.012f) {
            return ((rms / 0.012f) * 10f).toInt().coerceIn(0, 10)
        }
        if (rms <= 0.022f) {
            val t = (rms - 0.012f) / 0.010f
            return (10f + t * 12f).toInt().coerceIn(10, 22)
        }
        val norm = ((rms - 0.022f) / 0.14f).coerceIn(0f, 1f)
        return (24f + norm.pow(0.62f) * 76f).toInt().coerceIn(24, 100)
    }

    /**
     * Maps Android SpeechRecognizer rmsdB (~ -2..10 dB) with ambient floor gating so
     * room hum (0..2.2 dB) stays gently in 0..12 while real speech expands boldly across 18..100.
     */
    private fun computeSystemRmsAudioLevel(rmsdB: Float): Int {
        if (rmsdB <= 2.2f) {
            val t = ((rmsdB + 2.0f) / 4.2f).coerceIn(0f, 1f)
            return (t * 12f).toInt().coerceIn(0, 12)
        }
        val norm = ((rmsdB - 2.2f) / 7.3f).coerceIn(0f, 1f)
        return (18f + norm.pow(0.65f) * 82f).toInt().coerceIn(18, 100)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(
                CHANNEL_ID,
                "鍵盤漫遊 離線語音",
                NotificationManager.IMPORTANCE_LOW,
            )
            nm?.createNotificationChannel(ch)
        }
    }
}

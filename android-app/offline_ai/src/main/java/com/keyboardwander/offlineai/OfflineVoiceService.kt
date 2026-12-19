package com.keyboardwander.offlineai

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioRecord
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.keyboardwander.ipc.IVoiceCallback
import com.keyboardwander.ipc.IVoiceService
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.OfflineModelRegistry
import com.keyboardwander.ipc.VoiceAudioMeter
import com.keyboardwander.ipc.VoiceContract
import com.keyboardwander.ipc.VoiceTranscriptGuard
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.Vad
import java.io.File
import java.util.concurrent.BlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Isolated Continuous Voice Orchestrator Service (android:process=":offline_ai", exported=false).
 *
 * Modularized into single-responsibility collaborators:
 *  - [VoiceModelStore]: per-engine locks & lifecycle for Silero VAD, Whisper-base, Zipformer-small.
 *  - [PcmAudioCapturer]: lock-free AudioRecord + optional NoiseSuppressor + PCM16/RMS/pre-roll scrubbing helpers.
 *  - [GoogleSystemSpeechBridge]: main-thread opt-in Android/Google SpeechRecognizer bridge.
 *
 * Zero-Retention & Threading Invariants:
 *  - AudioRecord & NoiseSuppressor are released EXCLUSIVELY on captureWorker's finally block.
 *  - Every PCM array (including cancelled/dropped queued decode tasks) is wiped via [NativePcmWipe.scrub].
 */
class OfflineVoiceService : Service() {

    companion object {
        const val PROTOCOL_VERSION = VoiceContract.PROTOCOL_VERSION
        const val STATE_PAUSED_MANUAL = VoiceContract.STATE_PAUSED_MANUAL
        const val STATE_CLOSED_SILENCE_TIMEOUT = VoiceContract.STATE_CLOSED_SILENCE_TIMEOUT
        const val EXTRA_NONCE = "fk_nonce"
        const val ACTION_START_FGS_FROM_TRAMPOLINE = "com.keyboardwander.offlineai.START_FGS"

        private const val TAG = "KeyboardWanderVoice"
        private const val CHANNEL_ID = "keyboardwander_offline_voice"
        private const val NOTIF_ID = 7001
        private const val SAMPLE_RATE = VoiceModelStore.SAMPLE_RATE
        private const val VAD_WINDOW = VoiceModelStore.VAD_WINDOW
        private const val MAX_LIVE_SAMPLES = SAMPLE_RATE * 15
        private const val PRE_ROLL_SAMPLES = SAMPLE_RATE / 2
        private const val PREVIEW_INTERVAL_MS = 450L
        private const val MIN_PREVIEW_SAMPLES = (SAMPLE_RATE * 0.35f).toInt()
        private const val MIN_COMMIT_SAMPLES = (SAMPLE_RATE * 0.22f).toInt()
        private const val IDLE_TTL_MS = 45_000L
        private const val MAX_PENDING_DECODE_TASKS = 2

        private fun namedSingleWorker(
            name: String,
            androidPriority: Int,
            queue: BlockingQueue<Runnable> = LinkedBlockingQueue(),
        ): ThreadPoolExecutor = ThreadPoolExecutor(
            1,
            1,
            0L,
            TimeUnit.MILLISECONDS,
            queue,
            ThreadFactory { r ->
                Thread({
                    runCatching { Process.setThreadPriority(androidPriority) }
                    r.run()
                }, name)
            },
            ThreadPoolExecutor.DiscardPolicy(),
        )
    }

    private class CancellableDecodeTask(
        val sessionNonce: Long,
        val isTail: Boolean = false,
        private val onRun: () -> Unit,
        private val onCancel: () -> Unit,
    ) : Runnable {
        private val claimed = AtomicBoolean(false)

        override fun run() {
            if (!claimed.compareAndSet(false, true)) return
            onRun()
        }

        fun cancelAndScrub() {
            if (!claimed.compareAndSet(false, true)) return
            onCancel()
        }
    }

    private val captureWorker = namedSingleWorker("fk-voice-cap", Process.THREAD_PRIORITY_AUDIO)
    private val decodeQueue = LinkedBlockingQueue<Runnable>()
    private val decodeWorker = namedSingleWorker("fk-voice-dec", Process.THREAD_PRIORITY_BACKGROUND, decodeQueue)
    private val modelLoader = namedSingleWorker("fk-voice-load", Process.THREAD_PRIORITY_BACKGROUND)
    private val stopSignalWorker = namedSingleWorker("fk-voice-stop", Process.THREAD_PRIORITY_DEFAULT)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val sessionLock = Any()
    private val activeNonce = AtomicLong(0L)
    private val killedUpToNonce = AtomicLong(0L)
    private val lastClientPid = AtomicInteger(0)
    private val utteranceEpoch = AtomicInteger(1)
    private val recording = AtomicBoolean(false)
    private val finishRequested = AtomicBoolean(false)
    private val interruptRequested = AtomicBoolean(false)
    private val previewBusy = AtomicBoolean(false)
    private val serviceDestroyed = AtomicBoolean(false)

    private lateinit var modelStore: VoiceModelStore
    private lateinit var audioCapturer: PcmAudioCapturer
    private lateinit var googleSpeechBridge: GoogleSystemSpeechBridge

    @Volatile private var activeSessionIsGoogleSystem: Boolean = false
    @Volatile private var errorCount: Int = 0
    @Volatile private var fgsPromoteNonce: Long = 0L
    @Volatile private var fgsPromoteLatch: CountDownLatch? = null

    private val idleShutdownRunnable = Runnable {
        if (!recording.get() && activeNonce.get() == 0L && !serviceDestroyed.get()) {
            decodeWorker.execute {
                if (!recording.get() && activeNonce.get() == 0L) {
                    modelStore.releaseAll()
                }
            }
            stopSelf()
        }
    }

    private fun isSessionKilled(sessionNonce: Long): Boolean =
        serviceDestroyed.get() || killedUpToNonce.get() >= sessionNonce

    private fun isSessionStillDeliverable(sessionNonce: Long): Boolean {
        if (isSessionKilled(sessionNonce)) return false
        val cur = activeNonce.get()
        return cur == sessionNonce || cur == 0L
    }

    private fun releaseFgsPromoteLatchLocked() {
        fgsPromoteLatch?.countDown()
        fgsPromoteLatch = null
        fgsPromoteNonce = 0L
    }

    private fun cancelQueuedDecodeTasksUpTo(maxNonce: Long) {
        for (r in decodeQueue) {
            if (r is CancellableDecodeTask && r.sessionNonce <= maxNonce) {
                if (decodeQueue.remove(r)) {
                    r.cancelAndScrub()
                }
            }
        }
    }

    private fun enqueueDecodeTask(task: CancellableDecodeTask) {
        if (decodeWorker.isShutdown) {
            task.cancelAndScrub()
            return
        }
        if (!task.isTail) {
            while (decodeQueue.size >= MAX_PENDING_DECODE_TASKS) {
                val oldest = decodeQueue.firstOrNull { it is CancellableDecodeTask && !it.isTail } as? CancellableDecodeTask
                if (oldest != null && decodeQueue.remove(oldest)) {
                    oldest.cancelAndScrub()
                } else {
                    break
                }
            }
        }
        decodeWorker.execute(task)
    }

    private fun requestDemoteForegroundAsync(expectedNonce: Long = 0L) {
        mainHandler.post {
            val cur = activeNonce.get()
            if (!recording.get() && (cur == 0L || (expectedNonce > 0L && cur == expectedNonce))) {
                demoteForegroundImmediate()
            }
        }
    }

    private val binder = object : IVoiceService.Stub() {
        private fun assertSameUid() {
            if (Binder.getCallingUid() != Process.myUid()) {
                throw SecurityException("Unauthorized cross-UID call to OfflineVoiceService")
            }
        }

        override fun getProtocolVersion(): Int {
            assertSameUid()
            return VoiceContract.PROTOCOL_VERSION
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

            modelLoader.execute {
                if (serviceDestroyed.get() || activeNonce.get() != 0L || recording.get()) return@execute
                try {
                    modelStore.ensureSileroVad(vadThresh)
                    when {
                        isHybrid && zipDir != null && whispDir != null -> {
                            modelStore.ensureZipformerRecognizer(zipDir, keepWhisper = true, hybridMode = true)
                            modelStore.ensureWhisperRecognizer(whispDir, keepZipformer = true)
                        }
                        useZipformer && zipDir != null -> {
                            modelStore.ensureZipformerRecognizer(zipDir, keepWhisper = false, hybridMode = false)
                        }
                        whispDir != null -> {
                            modelStore.ensureWhisperRecognizer(whispDir, keepZipformer = false)
                        }
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "prewarm model load exception: ${t.javaClass.simpleName}: ${t.message}")
                }
                if (!recording.get() && activeNonce.get() == 0L) {
                    scheduleIdleShutdown()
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
            if (callback == null || sessionNonce <= 0L) return false
            if (serviceDestroyed.get()) {
                runCatching { callback.onError(sessionNonce, VoiceContract.ERR_ENGINE_ERR, VoiceContract.DETAIL_SERVICE_RESTARTING) }
                return false
            }
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                errorCount++
                runCatching { callback.onError(sessionNonce, VoiceContract.ERR_NO_MIC_PERM, "RECORD_AUDIO denied") }
                return false
            }

            val useGoogleSystem = (engineMode == KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM)
            val isHybrid = (engineMode == KeyboardWanderPrefs.VOICE_HYBRID)
            val useZipformer = (engineMode == KeyboardWanderPrefs.VOICE_ZIPFORMER)
            val zipDir = if (!useGoogleSystem && (useZipformer || isHybrid)) resolveZipformerModelDir() else null
            val whispDir = if (!useGoogleSystem && (!useZipformer || isHybrid)) resolveWhisperModelDir() else null
            if (!useGoogleSystem) {
                val missingMsg = when {
                    isHybrid && (zipDir == null || whispDir == null) -> "兩段式混合模式需同時安裝 Zipformer 與 Whisper 模型"
                    useZipformer && zipDir == null -> "Zipformer-small model missing"
                    !useZipformer && !isHybrid && whispDir == null -> "Whisper-base int8 model missing"
                    else -> null
                }
                if (missingMsg != null) {
                    errorCount++
                    runCatching { callback.onError(sessionNonce, VoiceContract.ERR_MODEL_MISSING, missingMsg) }
                    return false
                }
            }

            mainHandler.removeCallbacks(idleShutdownRunnable)

            var stopSignal: Runnable? = null
            var killedPrevNonce = 0L
            var rejectedStale = false
            val callerPid = Binder.getCallingPid()
            synchronized(sessionLock) {
                if (lastClientPid.getAndSet(callerPid) != callerPid && activeNonce.get() == 0L) {
                    killedUpToNonce.set(0L)
                }
                val prev = activeNonce.get()
                if (prev >= sessionNonce || isSessionKilled(sessionNonce)) {
                    rejectedStale = true
                } else {
                    if (prev > 0L && prev < sessionNonce) {
                        killedPrevNonce = prev
                        if (prev > killedUpToNonce.get()) {
                            killedUpToNonce.set(prev)
                        }
                    }
                    releaseFgsPromoteLatchLocked()
                    stopSignal = audioCapturer.detachStopSignalLocked()
                    activeSessionIsGoogleSystem = useGoogleSystem
                    activeNonce.set(sessionNonce)
                    utteranceEpoch.incrementAndGet()
                    finishRequested.set(false)
                    interruptRequested.set(false)
                }
            }
            if (rejectedStale) return false
            stopSignal?.let { stopSignalWorker.execute(it) }
            if (killedPrevNonce > 0L) {
                cancelQueuedDecodeTasksUpTo(killedPrevNonce)
            }
            googleSpeechBridge.requestStopAsync(exceptNonce = sessionNonce)

            var waitForTrampolineLatch: CountDownLatch? = null
            if (useGoogleSystem) {
                // Best-effort microphone FGS promotion so Android 14-16 / HyperOS keeps proxied mic alive
                // when SettingsActivity transitions into background right before voice dictation.
                tryPromoteMicrophoneFgs()
            } else if (!tryPromoteMicrophoneFgs()) {
                val latch = CountDownLatch(1)
                synchronized(sessionLock) {
                    releaseFgsPromoteLatchLocked()
                    if (activeNonce.get() != sessionNonce || isSessionKilled(sessionNonce)) {
                        latch.countDown()
                    } else {
                        fgsPromoteNonce = sessionNonce
                        fgsPromoteLatch = latch
                        waitForTrampolineLatch = latch
                    }
                }
                if (waitForTrampolineLatch != null) {
                    val tramp = Intent(this@OfflineVoiceService, VoiceTrampolineActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                        putExtra(EXTRA_NONCE, sessionNonce)
                    }
                    val trampOk = runCatching { startActivity(tramp); true }.getOrDefault(false)
                    if (!trampOk) {
                        errorCount++
                        synchronized(sessionLock) {
                            if (fgsPromoteNonce == sessionNonce) releaseFgsPromoteLatchLocked()
                            if (activeNonce.get() == sessionNonce) activeNonce.set(0L)
                        }
                        runCatching { callback.onError(sessionNonce, VoiceContract.ERR_FGS_DENIED, "FGS microphone start blocked") }
                        return false
                    }
                }
            }

            val timeoutMs = silenceTimeoutSec.coerceIn(5, 15) * 1000L
            val vadThresh = (vadThresholdX100.coerceIn(30, 85)) / 100f

            if (captureWorker.isShutdown) {
                synchronized(sessionLock) {
                    if (fgsPromoteNonce == sessionNonce) releaseFgsPromoteLatchLocked()
                    if (activeNonce.get() == sessionNonce) activeNonce.set(0L)
                }
                runCatching { callback.onError(sessionNonce, VoiceContract.ERR_ENGINE_ERR, VoiceContract.DETAIL_SERVICE_RESTARTING) }
                return false
            }

            captureWorker.execute {
                if (waitForTrampolineLatch != null) {
                    val promoted = runCatching { waitForTrampolineLatch.await(1_200L, TimeUnit.MILLISECONDS) }.getOrDefault(false)
                    if (isSessionKilled(sessionNonce) || activeNonce.get() != sessionNonce) return@execute
                    if (!promoted) {
                        // Retry direct FGS promotion in case BAL dropped the translucent trampoline.
                        tryPromoteMicrophoneFgs()
                    }
                }
                when {
                    useGoogleSystem -> googleSpeechBridge.startSession(sessionNonce, convertToTaiwanTrad, timeoutMs, callback)
                    isHybrid && zipDir != null && whispDir != null ->
                        runZipformerContinuousSession(sessionNonce, zipDir, timeoutMs, vadThresh, callback, whisperDirForHybrid = whispDir)
                    useZipformer && zipDir != null ->
                        runZipformerContinuousSession(sessionNonce, zipDir, timeoutMs, vadThresh, callback, whisperDirForHybrid = null)
                    whispDir != null ->
                        runWhisperContinuousSession(sessionNonce, whispDir, timeoutMs, vadThresh, callback)
                }
            }
            return true
        }

        override fun interruptCurrentUtterance(sessionNonce: Long) {
            assertSameUid()
            if (activeNonce.get() == sessionNonce && !isSessionKilled(sessionNonce)) {
                utteranceEpoch.incrementAndGet()
                interruptRequested.set(true)
                googleSpeechBridge.requestInterrupt(sessionNonce)
            }
        }

        override fun finishSession(sessionNonce: Long) {
            assertSameUid()
            if (activeNonce.get() == sessionNonce && !isSessionKilled(sessionNonce)) {
                finishRequested.set(true)
                googleSpeechBridge.requestFinish(sessionNonce)
            }
        }

        override fun killAudioSession(sessionNonce: Long, reason: String?) {
            assertSameUid()
            val killMark: Long
            var stopSignal: Runnable? = null
            var killedActive = false
            synchronized(sessionLock) {
                val cur = activeNonce.get()
                if (sessionNonce > 0L && cur > sessionNonce) {
                    // Stale kill for an older session: record killedUpToNonce and cancel older
                    // decode tasks ONLY; NEVER tear down a newer active session.
                    killMark = sessionNonce
                    if (killMark > killedUpToNonce.get()) {
                        killedUpToNonce.set(killMark)
                    }
                } else {
                    killMark = maxOf(sessionNonce, cur)
                    if (killMark > killedUpToNonce.get()) {
                        killedUpToNonce.set(killMark)
                    }
                    activeNonce.set(0L)
                    utteranceEpoch.incrementAndGet()
                    finishRequested.set(false)
                    interruptRequested.set(false)
                    releaseFgsPromoteLatchLocked()
                    stopSignal = audioCapturer.detachStopSignalLocked()
                    killedActive = true
                }
            }
            cancelQueuedDecodeTasksUpTo(killMark)
            if (!killedActive) {
                googleSpeechBridge.requestStopAsync(expectedNonce = sessionNonce)
                return
            }
            stopSignal?.let { stopSignalWorker.execute(it) }
            requestDemoteForegroundAsync(0L)
            googleSpeechBridge.requestStopAsync(maxNonceToStop = killMark)
            scheduleIdleShutdown()
        }

        override fun getStatusJson(): String {
            assertSameUid()
            val whisperReady = resolveWhisperModelDir() != null
            val zipReady = resolveZipformerModelDir() != null
            val vadLoaded = modelStore.isVadLoaded()
            return "{\"protocol\":${VoiceContract.PROTOCOL_VERSION},\"whisper_ready\":$whisperReady," +
                "\"zipformer_ready\":$zipReady,\"vad_loaded\":$vadLoaded," +
                "\"last_ttft_ms\":${modelStore.lastTtftMs},\"last_rtf_x100\":${modelStore.lastRtfX100},\"errors\":$errorCount}"
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        modelStore = VoiceModelStore(assets)
        audioCapturer = PcmAudioCapturer(sessionLock, recording)
        googleSpeechBridge = GoogleSystemSpeechBridge(
            context = this,
            mainHandler = mainHandler,
            sessionLock = sessionLock,
            activeNonce = activeNonce,
            finishRequested = finishRequested,
            interruptRequested = interruptRequested,
            isSessionKilled = ::isSessionKilled,
            onDemoteForeground = { requestDemoteForegroundAsync(0L) },
            onScheduleIdleShutdown = ::scheduleIdleShutdown,
            onErrorIncrement = { errorCount++ },
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_START_FGS_FROM_TRAMPOLINE) {
            val nonce = intent.getLongExtra(EXTRA_NONCE, 0L)
            if (nonce > 0L && nonce == activeNonce.get() && !isSessionKilled(nonce)) {
                tryPromoteMicrophoneFgs()
            }
            synchronized(sessionLock) {
                if (nonce == fgsPromoteNonce) {
                    releaseFgsPromoteLatchLocked()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onUnbind(intent: Intent?): Boolean {
        synchronized(sessionLock) {
            if (!recording.get() && activeNonce.get() == 0L && !serviceDestroyed.get()) {
                killedUpToNonce.set(0L)
            }
        }
        return false
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        @Suppress("DEPRECATION")
        val lowMemLevel = TRIM_MEMORY_RUNNING_LOW
        if (level >= lowMemLevel && !recording.get() && activeNonce.get() == 0L && !serviceDestroyed.get()) {
            decodeWorker.execute {
                if (!recording.get() && activeNonce.get() == 0L && !serviceDestroyed.get()) {
                    modelStore.releaseAll()
                }
            }
        }
    }

    override fun onDestroy() {
        serviceDestroyed.set(true)
        mainHandler.removeCallbacks(idleShutdownRunnable)
        val stopSignal: Runnable?
        synchronized(sessionLock) {
            killedUpToNonce.set(Long.MAX_VALUE)
            activeNonce.set(0L)
            releaseFgsPromoteLatchLocked()
            stopSignal = audioCapturer.detachStopSignalLocked()
        }
        stopSignal?.let { stopSignalWorker.execute(it) }
        cancelQueuedDecodeTasksUpTo(Long.MAX_VALUE)
        demoteForegroundImmediate()
        // Tear down main-thread SpeechRecognizer BEFORE super.onDestroy()
        if (::googleSpeechBridge.isInitialized) {
            googleSpeechBridge.teardownBeforeServiceSuperDestroy()
        }
        captureWorker.shutdown()
        runCatching { captureWorker.awaitTermination(800L, TimeUnit.MILLISECONDS) }
        stopSignalWorker.shutdown()
        runCatching { stopSignalWorker.awaitTermination(300L, TimeUnit.MILLISECONDS) }
        modelLoader.shutdown()
        runCatching { modelLoader.awaitTermination(600L, TimeUnit.MILLISECONDS) }
        decodeWorker.shutdown()
        runCatching { decodeWorker.awaitTermination(800L, TimeUnit.MILLISECONDS) }
        if (::modelStore.isInitialized) {
            modelStore.releaseAll()
        }
        super.onDestroy()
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
            val alreadyLoaded = modelStore.isWhisperLoaded() && modelStore.isVadLoadedFor(vadThreshold)
            if (alreadyLoaded) {
                vadInst = modelStore.ensureSileroVad(vadThreshold)
                modelsReady.set(true)
            } else {
                modelLoader.execute {
                    try {
                        val ok = modelStore.ensureWhisperRecognizer(
                            modelDir = modelDir,
                            keepZipformer = false,
                            isCancelled = { isSessionKilled(sessionNonce) },
                        )
                        vadInst = if (ok) modelStore.ensureSileroVad(vadThreshold) else null
                        if (!ok) modelFailed.set(true)
                    } catch (t: Throwable) {
                        Log.e(TAG, "Whisper/VAD model load exception: ${t.javaClass.simpleName}: ${t.message}", t)
                        modelFailed.set(true)
                    } finally {
                        modelsReady.set(true)
                    }
                }
            }

            if (activeNonce.get() != sessionNonce || isSessionKilled(sessionNonce)) return
            val rec: AudioRecord = audioCapturer.startRecording {
                activeNonce.get() != sessionNonce || isSessionKilled(sessionNonce)
            } ?: run {
                if (activeNonce.get() == sessionNonce && !isSessionKilled(sessionNonce)) {
                    errorCount++
                    runCatching { callback.onError(sessionNonce, VoiceContract.ERR_ENGINE_ERR, "AudioRecord init failed") }
                }
                return
            }
            runCatching { callback.onStateChanged(sessionNonce, VoiceContract.STATE_LISTENING) }

            var totalNonZero = 0
            var zeroFramesAtStart = 0
            var lastHumanSpeechMs = SystemClock.elapsedRealtime()
            var lastLevelEmitMs = 0L
            var ambientRms = 0.008f
            var lastPreviewMs = 0L
            var revCounter = 0
            var vadCaughtUp = alreadyLoaded
            var hasAudioActivity = false

            while (recording.get() && !finishRequested.get() && activeNonce.get() == sessionNonce && !isSessionKilled(sessionNonce)) {
                if (modelFailed.get()) {
                    if (!isSessionKilled(sessionNonce)) {
                        errorCount++
                        runCatching { callback.onError(sessionNonce, VoiceContract.ERR_MODEL_MISSING, "Whisper model load failed") }
                    }
                    return
                }
                if (interruptRequested.compareAndSet(true, false)) {
                    NativePcmWipe.scrub(liveBuf, liveLen)
                    liveLen = 0
                    hasAudioActivity = false
                    modelStore.withVadLock { vadInst?.reset() }
                }

                val read = rec.read(chunkShorts, 0, chunkShorts.size)
                if (read <= 0) break

                val stats = PcmAudioCapturer.pcm16ToFloatsAndRms(chunkShorts, read, chunkFloats)
                totalNonZero += stats.nonZeroSamples
                if (totalNonZero == 0) {
                    zeroFramesAtStart++
                    if (zeroFramesAtStart >= 32) {
                        errorCount++
                        runCatching { callback.onError(sessionNonce, VoiceContract.ERR_AUDIO_ZERO_BLOCKED, "All-zero PCM for 1s") }
                        return
                    }
                }

                val rms = stats.rms
                val now = SystemClock.elapsedRealtime()

                val toCopy = minOf(read, MAX_LIVE_SAMPLES - liveLen)
                if (toCopy > 0) {
                    System.arraycopy(chunkFloats, 0, liveBuf, liveLen, toCopy)
                    liveLen += toCopy
                }

                val v = if (modelsReady.get()) vadInst else null
                var vadDetected = false
                if (v != null) {
                    if (!vadCaughtUp) {
                        vadCaughtUp = true
                        modelStore.withVadLock {
                            var off = 0
                            while (off + VAD_WINDOW <= liveLen) {
                                val w = liveBuf.copyOfRange(off, off + VAD_WINDOW)
                                v.acceptWaveform(w)
                                NativePcmWipe.scrub(w)
                                off += VAD_WINDOW
                            }
                            vadDetected = v.isSpeechDetected()
                        }
                    } else {
                        val shortFrame = if (read == VAD_WINDOW) null else chunkFloats.copyOf(read)
                        val frame = shortFrame ?: chunkFloats
                        try {
                            modelStore.withVadLock {
                                v.acceptWaveform(frame)
                                vadDetected = v.isSpeechDetected()
                            }
                        } finally {
                            if (shortFrame != null) NativePcmWipe.scrub(shortFrame)
                        }
                    }
                }

                val speechDetected = VoiceAudioMeter.isPcmSpeechActive(rms, vadReady = v != null, vadDetected = vadDetected)
                if (speechDetected) {
                    lastHumanSpeechMs = now
                    hasAudioActivity = true
                } else if (rms.isFinite() && rms > 0f) {
                    ambientRms = (ambientRms * 0.92f + rms * 0.08f).coerceIn(0.004f, 0.025f)
                }
                val effectiveLevel = if (speechDetected) {
                    maxOf(VoiceAudioMeter.computeAdaptivePcmLevel(rms, ambientRms), 38)
                } else {
                    VoiceAudioMeter.computeAdaptivePcmLevel(rms, ambientRms)
                }

                if (!hasAudioActivity && liveLen > PRE_ROLL_SAMPLES * 2 && !previewBusy.get() &&
                    now - lastHumanSpeechMs > 1_800L
                ) {
                    liveLen = PcmAudioCapturer.compactPreRoll(liveBuf, liveLen, PRE_ROLL_SAMPLES)
                }

                if (modelsReady.get() && hasAudioActivity && liveLen >= MIN_PREVIEW_SAMPLES &&
                    now - lastPreviewMs >= PREVIEW_INTERVAL_MS
                ) {
                    val previewRange = VoiceAudioMeter.findActiveSpeechRange(
                        samples = liveBuf,
                        length = liveLen,
                        sampleRate = SAMPLE_RATE,
                        ambientRms = ambientRms,
                    )
                    if (previewRange != null &&
                        previewRange.endSampleExclusive - previewRange.startSample >= MIN_PREVIEW_SAMPLES &&
                        previewBusy.compareAndSet(false, true)
                    ) {
                        lastPreviewMs = now
                        val snapshot = liveBuf.copyOfRange(previewRange.startSample, previewRange.endSampleExclusive)
                        val epochSnap = utteranceEpoch.get()
                        val rev = ++revCounter
                        if (!decodeWorker.isShutdown) {
                            enqueueDecodeTask(
                                CancellableDecodeTask(
                                    sessionNonce = sessionNonce,
                                    isTail = false,
                                    onRun = {
                                        try {
                                            if (isSessionKilled(sessionNonce) || activeNonce.get() != sessionNonce) return@CancellableDecodeTask
                                            val text = modelStore.decodeWhisperSamples(snapshot)
                                            if (text.isNotEmpty() && isSessionStillDeliverable(sessionNonce) &&
                                                recording.get() && utteranceEpoch.get() == epochSnap
                                            ) {
                                                runCatching {
                                                    callback.onTranscript(
                                                        sessionNonce, epochSnap, rev, VoiceContract.PHASE_PARTIAL,
                                                        KeyboardWanderPrefs.VOICE_WHISPER, text, modelStore.lastTtftMs,
                                                    )
                                                }
                                            }
                                        } finally {
                                            NativePcmWipe.scrub(snapshot)
                                            previewBusy.set(false)
                                        }
                                    },
                                    onCancel = {
                                        NativePcmWipe.scrub(snapshot)
                                        previewBusy.set(false)
                                    },
                                ),
                            )
                        } else {
                            NativePcmWipe.scrub(snapshot)
                            previewBusy.set(false)
                        }
                    }
                }

                if (v != null) {
                    while (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                        val samples: FloatArray = modelStore.withVadLock {
                            if (v.empty()) return@withVadLock FloatArray(0)
                            val seg = v.front()
                            v.pop()
                            seg.samples
                        }
                        if (samples.isEmpty()) break
                        val useFullBuf = hasAudioActivity && liveLen >= MIN_COMMIT_SAMPLES
                        val commitSamples = if (useFullBuf) liveBuf.copyOf(liveLen) else samples.copyOf()
                        NativePcmWipe.scrub(samples)
                        NativePcmWipe.scrub(liveBuf, liveLen)
                        liveLen = 0
                        hasAudioActivity = false
                        if (commitSamples.size >= MIN_COMMIT_SAMPLES && !decodeWorker.isShutdown) {
                            val epochForSeg = utteranceEpoch.getAndIncrement()
                            val ambientRmsSnap = ambientRms
                            runCatching { callback.onStateChanged(sessionNonce, VoiceContract.STATE_TRANSCRIBING) }
                            enqueueDecodeTask(
                                CancellableDecodeTask(
                                    sessionNonce = sessionNonce,
                                    isTail = false,
                                    onRun = {
                                        try {
                                            if (isSessionKilled(sessionNonce) || activeNonce.get() != sessionNonce) return@CancellableDecodeTask
                                            val speechRange = VoiceAudioMeter.findActiveSpeechRange(
                                                samples = commitSamples,
                                                length = commitSamples.size,
                                                sampleRate = SAMPLE_RATE,
                                                ambientRms = ambientRmsSnap,
                                            ) ?: return@CancellableDecodeTask
                                            val trimmed = if (speechRange.startSample == 0 && speechRange.endSampleExclusive == commitSamples.size) {
                                                commitSamples
                                            } else {
                                                commitSamples.copyOfRange(speechRange.startSample, speechRange.endSampleExclusive)
                                            }
                                            val text = try {
                                                modelStore.decodeWhisperSamples(trimmed)
                                            } finally {
                                                if (trimmed !== commitSamples) NativePcmWipe.scrub(trimmed)
                                            }
                                            if (text.isNotEmpty() && isSessionStillDeliverable(sessionNonce)) {
                                                runCatching {
                                                    callback.onTranscript(
                                                        sessionNonce, epochForSeg, 999, VoiceContract.PHASE_FINAL_REPLACE,
                                                        KeyboardWanderPrefs.VOICE_WHISPER, text, modelStore.lastTtftMs,
                                                    )
                                                }
                                            }
                                        } finally {
                                            NativePcmWipe.scrub(commitSamples)
                                            if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce && recording.get()) {
                                                runCatching { callback.onStateChanged(sessionNonce, VoiceContract.STATE_LISTENING) }
                                            }
                                        }
                                    },
                                    onCancel = {
                                        NativePcmWipe.scrub(commitSamples)
                                    },
                                ),
                            )
                        } else {
                            NativePcmWipe.scrub(commitSamples)
                        }
                    }
                }

                val silenceElapsed = now - lastHumanSpeechMs
                val remainingSec = VoiceAudioMeter.computeSilenceRemainingSec(silenceElapsed, silenceTimeoutMs)
                if (now - lastLevelEmitMs >= VoiceContract.LEVEL_EMIT_INTERVAL_MS) {
                    lastLevelEmitMs = now
                    runCatching { callback.onAudioLevel(sessionNonce, effectiveLevel, speechDetected, remainingSec) }
                }
                if (silenceElapsed >= silenceTimeoutMs) {
                    timedOut = true
                    break
                }
            }

            audioCapturer.releaseOnCaptureThread()
            if (activeNonce.get() == sessionNonce) {
                requestDemoteForegroundAsync(sessionNonce)
            }

            val exitState = if (timedOut && !finishRequested.get()) {
                VoiceContract.STATE_CLOSED_SILENCE_TIMEOUT
            } else {
                VoiceContract.STATE_PAUSED_MANUAL
            }
            if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce &&
                hasAudioActivity && liveLen >= MIN_COMMIT_SAMPLES && !decodeWorker.isShutdown
            ) {
                val tail = liveBuf.copyOf(liveLen)
                val ambientRmsSnap = ambientRms
                val ep = utteranceEpoch.getAndIncrement()
                runCatching { callback.onStateChanged(sessionNonce, VoiceContract.STATE_TRANSCRIBING) }
                tailTaskEnqueued = true
                enqueueDecodeTask(
                    CancellableDecodeTask(
                        sessionNonce = sessionNonce,
                        isTail = true,
                        onRun = {
                            try {
                                if (isSessionKilled(sessionNonce) || activeNonce.get() != sessionNonce) return@CancellableDecodeTask
                                modelStore.ensureWhisperRecognizer(modelDir, isCancelled = { isSessionKilled(sessionNonce) })
                                if (isSessionKilled(sessionNonce) || activeNonce.get() != sessionNonce) return@CancellableDecodeTask
                                val speechRange = VoiceAudioMeter.findActiveSpeechRange(
                                    samples = tail,
                                    length = tail.size,
                                    sampleRate = SAMPLE_RATE,
                                    ambientRms = ambientRmsSnap,
                                ) ?: return@CancellableDecodeTask
                                val trimmedTail = if (speechRange.startSample == 0 && speechRange.endSampleExclusive == tail.size) {
                                    tail
                                } else {
                                    tail.copyOfRange(speechRange.startSample, speechRange.endSampleExclusive)
                                }
                                val text = try {
                                    modelStore.decodeWhisperSamples(trimmedTail)
                                } finally {
                                    if (trimmedTail !== tail) NativePcmWipe.scrub(trimmedTail)
                                }
                                if (text.isNotEmpty() && isSessionStillDeliverable(sessionNonce)) {
                                    runCatching {
                                        callback.onTranscript(
                                            sessionNonce, ep, 999, VoiceContract.PHASE_FINAL_REPLACE,
                                            KeyboardWanderPrefs.VOICE_WHISPER, text, modelStore.lastTtftMs,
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
                        },
                        onCancel = {
                            NativePcmWipe.scrub(tail)
                            synchronized(sessionLock) {
                                if (activeNonce.get() == sessionNonce) activeNonce.set(0L)
                            }
                            scheduleIdleShutdown()
                        },
                    ),
                )
            } else if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                runCatching { callback.onStateChanged(sessionNonce, exitState) }
            }
        } catch (t: Throwable) {
            errorCount++
            if (!isSessionKilled(sessionNonce)) {
                runCatching { callback.onError(sessionNonce, VoiceContract.ERR_ENGINE_ERR, t.javaClass.simpleName) }
            }
        } finally {
            NativePcmWipe.scrub(liveBuf)
            NativePcmWipe.scrub(chunkShorts)
            NativePcmWipe.scrub(chunkFloats)
            modelStore.resetVad()
            audioCapturer.releaseOnCaptureThread()
            var shouldDemote = false
            synchronized(sessionLock) {
                if (activeNonce.get() == sessionNonce) {
                    shouldDemote = true
                    if (!tailTaskEnqueued) activeNonce.set(0L)
                }
            }
            if (shouldDemote) {
                requestDemoteForegroundAsync(if (tailTaskEnqueued) sessionNonce else 0L)
            }
            if (!tailTaskEnqueued) {
                scheduleIdleShutdown()
            }
        }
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
        var stream: OnlineStream? = null
        var recog: OnlineRecognizer? = null
        var vadInst: Vad? = null
        val zipReadyFlag = AtomicBoolean(false)
        val modelFailed = AtomicBoolean(false)

        try {
            val zipAlreadyLoaded = modelStore.getLoadedZipformerFor(isHybrid)
            val whispOkOrUnneeded = !isHybrid || modelStore.isWhisperLoaded()
            val vadAlreadyLoaded = modelStore.isVadLoadedFor(vadThreshold)
            if (zipAlreadyLoaded != null && whispOkOrUnneeded && vadAlreadyLoaded) {
                recog = zipAlreadyLoaded
                vadInst = modelStore.ensureSileroVad(vadThreshold)
                zipReadyFlag.set(true)
            } else {
                modelLoader.execute {
                    try {
                        val loadedZip = modelStore.ensureZipformerRecognizer(
                            modelDir = modelDir,
                            keepWhisper = isHybrid,
                            hybridMode = isHybrid,
                            isCancelled = { isSessionKilled(sessionNonce) },
                        )
                        if (loadedZip == null) {
                            modelFailed.set(true)
                        } else {
                            recog = loadedZip
                            vadInst = runCatching { modelStore.ensureSileroVad(vadThreshold) }
                                .onFailure { Log.w(TAG, "Silero VAD load failed in Zipformer mode: ${it.message}") }
                                .getOrNull()
                            zipReadyFlag.set(true)
                            if (whisperDirForHybrid != null) {
                                runCatching {
                                    modelStore.ensureWhisperRecognizer(
                                        modelDir = whisperDirForHybrid,
                                        keepZipformer = true,
                                        isCancelled = { isSessionKilled(sessionNonce) },
                                    )
                                }.onFailure {
                                    Log.w(TAG, "Hybrid Whisper load failed (continuing with Zipformer): ${it.message}")
                                }
                            }
                        }
                    } catch (t: Throwable) {
                        Log.e(TAG, "Zipformer model load exception: ${t.javaClass.simpleName}: ${t.message}", t)
                        modelFailed.set(true)
                    }
                }
            }

            if (activeNonce.get() != sessionNonce || isSessionKilled(sessionNonce)) return
            val rec: AudioRecord = audioCapturer.startRecording {
                activeNonce.get() != sessionNonce || isSessionKilled(sessionNonce)
            } ?: run {
                if (activeNonce.get() == sessionNonce && !isSessionKilled(sessionNonce)) {
                    errorCount++
                    runCatching { callback.onError(sessionNonce, VoiceContract.ERR_ENGINE_ERR, "AudioRecord init failed") }
                }
                return
            }
            runCatching { callback.onStateChanged(sessionNonce, VoiceContract.STATE_LISTENING) }

            var totalNonZero = 0
            var zeroFrames = 0
            var rev = 0
            var lastText = ""
            var lastHumanSpeechMs = SystemClock.elapsedRealtime()
            var lastLevelEmitMs = 0L
            var ambientRms = 0.008f

            while (recording.get() && !finishRequested.get() && activeNonce.get() == sessionNonce && !isSessionKilled(sessionNonce)) {
                if (modelFailed.get()) {
                    if (!isSessionKilled(sessionNonce)) {
                        errorCount++
                        runCatching { callback.onError(sessionNonce, VoiceContract.ERR_MODEL_MISSING, "Zipformer model incomplete") }
                    }
                    return
                }
                if (interruptRequested.compareAndSet(true, false)) {
                    val activeRecog = recog
                    val activeStream = stream
                    if (activeRecog != null && activeStream != null) {
                        modelStore.withZipformerLock { loaded ->
                            if (loaded === activeRecog) activeRecog.reset(activeStream)
                        }
                    }
                    NativePcmWipe.scrub(preLoadBuf, preLoadLen)
                    preLoadLen = 0
                    modelStore.withVadLock { vadInst?.reset() }
                    if (hybridLiveBuf != null && hybridLiveLen > 0) {
                        NativePcmWipe.scrub(hybridLiveBuf, hybridLiveLen)
                        hybridLiveLen = 0
                    }
                    lastText = ""
                }

                val read = rec.read(chunkShorts, 0, chunkShorts.size)
                if (read <= 0) break

                val stats = PcmAudioCapturer.pcm16ToFloatsAndRms(chunkShorts, read, chunkFloats)
                totalNonZero += stats.nonZeroSamples
                if (totalNonZero == 0) {
                    zeroFrames++
                    if (zeroFrames >= 32) {
                        errorCount++
                        runCatching { callback.onError(sessionNonce, VoiceContract.ERR_AUDIO_ZERO_BLOCKED, "All-zero PCM for 1s") }
                        return
                    }
                }

                val rms = stats.rms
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
                        val preSpeech = VoiceAudioMeter.isPcmSpeechActive(rms, vadReady = false, vadDetected = false)
                        if (preSpeech) {
                            lastHumanSpeechMs = now
                        } else if (rms.isFinite() && rms > 0f) {
                            ambientRms = (ambientRms * 0.92f + rms * 0.08f).coerceIn(0.004f, 0.025f)
                        }
                        val preLevel = VoiceAudioMeter.computeAdaptivePcmLevel(rms, ambientRms)
                        val effectivePreLevel = if (preSpeech) maxOf(preLevel, 38) else preLevel
                        val silenceElapsed = now - lastHumanSpeechMs
                        val remSec = VoiceAudioMeter.computeSilenceRemainingSec(silenceElapsed, silenceTimeoutMs)
                        if (now - lastLevelEmitMs >= VoiceContract.LEVEL_EMIT_INTERVAL_MS) {
                            lastLevelEmitMs = now
                            runCatching { callback.onAudioLevel(sessionNonce, effectivePreLevel, preSpeech, remSec) }
                        }
                        if (silenceElapsed >= silenceTimeoutMs) {
                            timedOut = true
                            break
                        }
                        continue
                    }

                    val activeRecog = recog!!
                    if (stream == null) {
                        stream = modelStore.withZipformerLock { loaded ->
                            if (loaded !== activeRecog) null else activeRecog.createStream("")
                        }
                        val activeStream = stream ?: break
                        if (preLoadLen > 0) {
                            val preSlice = preLoadBuf.copyOf(preLoadLen)
                            modelStore.withZipformerLock { loaded ->
                                if (loaded === activeRecog) {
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
                                    callback.onTranscript(
                                        sessionNonce, utteranceEpoch.get(), rev, VoiceContract.PHASE_PARTIAL,
                                        emitMode, lastText, 0L,
                                    )
                                }
                            }
                        }
                    }
                    val activeStream = stream!!

                    val v = vadInst
                    val vadDetected = if (v != null) {
                        modelStore.withVadLock {
                            v.acceptWaveform(slice)
                            while (!v.empty()) {
                                val seg = v.front()
                                v.pop()
                                NativePcmWipe.scrub(seg.samples)
                            }
                            v.isSpeechDetected()
                        }
                    } else {
                        false
                    }
                    val speechDetected = VoiceAudioMeter.isPcmSpeechActive(rms, vadReady = v != null, vadDetected = vadDetected)
                    if (!speechDetected && rms.isFinite() && rms > 0f) {
                        ambientRms = (ambientRms * 0.92f + rms * 0.08f).coerceIn(0.004f, 0.025f)
                    }
                    val level = VoiceAudioMeter.computeAdaptivePcmLevel(rms, ambientRms)

                    var partialToEmit: String? = null
                    var finalToEmit: String? = null
                    modelStore.withZipformerLock { loaded ->
                        if (loaded === activeRecog) {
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

                    if (speechDetected || partialToEmit != null || lastText.isNotEmpty()) {
                        lastHumanSpeechMs = now
                    }

                    if (hybridLiveBuf != null) {
                        if (finalToEmit == null && lastText.isEmpty() && !speechDetected &&
                            hybridLiveLen > PRE_ROLL_SAMPLES * 2 && now - lastHumanSpeechMs > 1_800L
                        ) {
                            hybridLiveLen = PcmAudioCapturer.compactPreRoll(hybridLiveBuf, hybridLiveLen, PRE_ROLL_SAMPLES)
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
                            callback.onTranscript(
                                sessionNonce, utteranceEpoch.get(), rev, VoiceContract.PHASE_PARTIAL,
                                emitMode, partialToEmit!!, 0L,
                            )
                        }
                    }
                    if (finalToEmit != null && !isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                        val ep = utteranceEpoch.getAndIncrement()
                        val fallbackDraft = finalToEmit!!
                        val speechRange = if (isHybrid && hybridLiveBuf != null && hybridLiveLen >= MIN_COMMIT_SAMPLES) {
                            VoiceAudioMeter.findActiveSpeechRange(
                                samples = hybridLiveBuf,
                                length = hybridLiveLen,
                                sampleRate = SAMPLE_RATE,
                                ambientRms = ambientRms,
                            )
                        } else {
                            null
                        }
                        val activeSpeechMs = speechRange?.activeSpeechMs ?: 0L
                        val shouldRunWhisper = isHybrid && speechRange != null &&
                            !VoiceTranscriptGuard.shouldSkipWhisperRefinement(fallbackDraft, activeSpeechMs) &&
                            !decodeWorker.isShutdown
                        if (shouldRunWhisper) {
                            val trimmedSnapshot = hybridLiveBuf!!.copyOfRange(
                                speechRange!!.startSample,
                                speechRange.endSampleExclusive,
                            )
                            NativePcmWipe.scrub(hybridLiveBuf, hybridLiveLen)
                            hybridLiveLen = 0
                            enqueueDecodeTask(
                                CancellableDecodeTask(
                                    sessionNonce = sessionNonce,
                                    isTail = false,
                                    onRun = {
                                        try {
                                            if (isSessionKilled(sessionNonce) || activeNonce.get() != sessionNonce) return@CancellableDecodeTask
                                            val rawWhisper = modelStore.decodeWhisperSamples(trimmedSnapshot)
                                            val refined = VoiceTranscriptGuard.reconcileHybridPreOpenCc(fallbackDraft, rawWhisper)
                                            if (refined.isNotEmpty() && isSessionStillDeliverable(sessionNonce)) {
                                                runCatching {
                                                    callback.onTranscript(
                                                        sessionNonce, ep, 999, VoiceContract.PHASE_FINAL_REPLACE,
                                                        KeyboardWanderPrefs.VOICE_HYBRID, refined, modelStore.lastTtftMs,
                                                    )
                                                }
                                            }
                                        } finally {
                                            NativePcmWipe.scrub(trimmedSnapshot)
                                        }
                                    },
                                    onCancel = {
                                        NativePcmWipe.scrub(trimmedSnapshot)
                                    },
                                ),
                            )
                        } else {
                            if (hybridLiveBuf != null && hybridLiveLen > 0) {
                                NativePcmWipe.scrub(hybridLiveBuf, hybridLiveLen)
                                hybridLiveLen = 0
                            }
                            runCatching {
                                callback.onTranscript(
                                    sessionNonce, ep, 999, VoiceContract.PHASE_FINAL_REPLACE,
                                    emitMode, fallbackDraft, 0L,
                                )
                            }
                        }
                    }

                    val silenceElapsed = now - lastHumanSpeechMs
                    val remSec = VoiceAudioMeter.computeSilenceRemainingSec(silenceElapsed, silenceTimeoutMs)
                    if (now - lastLevelEmitMs >= VoiceContract.LEVEL_EMIT_INTERVAL_MS) {
                        lastLevelEmitMs = now
                        val activeWave = speechDetected || partialToEmit != null
                        val effectiveLevel = when {
                            partialToEmit != null -> maxOf(level, 54)
                            speechDetected -> maxOf(level, 38)
                            else -> level
                        }
                        runCatching { callback.onAudioLevel(sessionNonce, effectiveLevel, activeWave, remSec) }
                    }
                    if (silenceElapsed >= silenceTimeoutMs) {
                        timedOut = true
                        break
                    }
                } finally {
                    if (shortSlice != null) NativePcmWipe.scrub(shortSlice)
                }
            }

            audioCapturer.releaseOnCaptureThread()
            if (activeNonce.get() == sessionNonce) {
                requestDemoteForegroundAsync(sessionNonce)
            }
            val exitState = if (timedOut && !finishRequested.get()) {
                VoiceContract.STATE_CLOSED_SILENCE_TIMEOUT
            } else {
                VoiceContract.STATE_PAUSED_MANUAL
            }
            if (lastText.isNotEmpty() && !isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                val ep = utteranceEpoch.getAndIncrement()
                val fallbackTail = lastText
                val speechRange = if (isHybrid && hybridLiveBuf != null && hybridLiveLen >= MIN_COMMIT_SAMPLES) {
                    VoiceAudioMeter.findActiveSpeechRange(
                        samples = hybridLiveBuf,
                        length = hybridLiveLen,
                        sampleRate = SAMPLE_RATE,
                        ambientRms = ambientRms,
                    )
                } else {
                    null
                }
                val activeSpeechMs = speechRange?.activeSpeechMs ?: 0L
                val shouldRunWhisper = isHybrid && speechRange != null &&
                    !VoiceTranscriptGuard.shouldSkipWhisperRefinement(fallbackTail, activeSpeechMs) &&
                    !decodeWorker.isShutdown
                if (shouldRunWhisper) {
                    val trimmedTail = hybridLiveBuf!!.copyOfRange(
                        speechRange!!.startSample,
                        speechRange.endSampleExclusive,
                    )
                    NativePcmWipe.scrub(hybridLiveBuf, hybridLiveLen)
                    hybridLiveLen = 0
                    runCatching { callback.onStateChanged(sessionNonce, VoiceContract.STATE_TRANSCRIBING) }
                    tailTaskEnqueued = true
                    enqueueDecodeTask(
                        CancellableDecodeTask(
                            sessionNonce = sessionNonce,
                            isTail = true,
                            onRun = {
                                try {
                                    if (isSessionKilled(sessionNonce) || activeNonce.get() != sessionNonce) return@CancellableDecodeTask
                                    val rawWhisper = modelStore.decodeWhisperSamples(trimmedTail)
                                    val refined = VoiceTranscriptGuard.reconcileHybridPreOpenCc(fallbackTail, rawWhisper)
                                    if (refined.isNotEmpty() && isSessionStillDeliverable(sessionNonce)) {
                                        runCatching {
                                            callback.onTranscript(
                                                sessionNonce, ep, 999, VoiceContract.PHASE_FINAL_REPLACE,
                                                KeyboardWanderPrefs.VOICE_HYBRID, refined, modelStore.lastTtftMs,
                                            )
                                        }
                                    }
                                } finally {
                                    NativePcmWipe.scrub(trimmedTail)
                                    if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                                        runCatching { callback.onStateChanged(sessionNonce, exitState) }
                                    }
                                    synchronized(sessionLock) {
                                        if (activeNonce.get() == sessionNonce) activeNonce.set(0L)
                                    }
                                    scheduleIdleShutdown()
                                }
                            },
                            onCancel = {
                                NativePcmWipe.scrub(trimmedTail)
                                synchronized(sessionLock) {
                                    if (activeNonce.get() == sessionNonce) activeNonce.set(0L)
                                }
                                scheduleIdleShutdown()
                            },
                        ),
                    )
                } else {
                    if (hybridLiveBuf != null && hybridLiveLen > 0) {
                        NativePcmWipe.scrub(hybridLiveBuf, hybridLiveLen)
                        hybridLiveLen = 0
                    }
                    runCatching {
                        callback.onTranscript(
                            sessionNonce, ep, 999, VoiceContract.PHASE_FINAL_REPLACE,
                            emitMode, fallbackTail, 0L,
                        )
                        callback.onStateChanged(sessionNonce, exitState)
                    }
                }
            } else if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                runCatching { callback.onStateChanged(sessionNonce, exitState) }
            }
        } catch (t: Throwable) {
            errorCount++
            if (!isSessionKilled(sessionNonce)) {
                runCatching { callback.onError(sessionNonce, VoiceContract.ERR_ENGINE_ERR, t.javaClass.simpleName) }
            }
        } finally {
            modelStore.withZipformerLock { runCatching { stream?.release() } }
            NativePcmWipe.scrub(preLoadBuf)
            if (hybridLiveBuf != null) NativePcmWipe.scrub(hybridLiveBuf)
            NativePcmWipe.scrub(chunkShorts)
            NativePcmWipe.scrub(chunkFloats)
            modelStore.resetVad()
            audioCapturer.releaseOnCaptureThread()
            var shouldDemote = false
            synchronized(sessionLock) {
                if (activeNonce.get() == sessionNonce) {
                    shouldDemote = true
                    if (!tailTaskEnqueued) activeNonce.set(0L)
                }
            }
            if (shouldDemote) {
                requestDemoteForegroundAsync(if (tailTaskEnqueued) sessionNonce else 0L)
            }
            if (!tailTaskEnqueued) {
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

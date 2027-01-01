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
import android.os.Debug
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.IVoiceCallback
import com.keyboardwander.ipc.IVoiceService
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.OfflineModelRegistry
import com.keyboardwander.ipc.VoiceAudioMeter
import com.keyboardwander.ipc.VoiceContract
import com.keyboardwander.ipc.VoiceErrorClassifier
import com.keyboardwander.ipc.VoicePreRollRingBuffer
import com.keyboardwander.ipc.VoiceSegmentSplitter
import com.keyboardwander.ipc.VoiceTranscriptGuard
import org.json.JSONObject
import java.io.File
import java.util.concurrent.BlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionHandler
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Isolated Continuous Voice Orchestrator Service (android:process=":offline_ai", exported=false).
 *
 * Modularized into single-responsibility collaborators:
 *  - [VoiceModelStore]: unified single-resident-engine lifecycle for Silero VAD & 2 offline CTC ASR models (Zipformer-CTC ~350 MB / FireRedASR2-CTC ~740 MB).
 *  - [PcmAudioCapturer]: lock-free AudioRecord (VOICE_RECOGNITION, no NS startup clipping) + PCM16/RMS/pre-roll scrubbing helpers.
 *  - [GoogleSystemSpeechBridge]: main-thread opt-in Android/Google SpeechRecognizer bridge.
 *
 * Zero-Retention & Threading Invariants:
 *  - AudioRecord is released EXCLUSIVELY on captureWorker's finally block.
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
        private const val PRE_ROLL_SAMPLES = (SAMPLE_RATE * 0.30f).toInt() // 300ms pre-roll avoids silence lag at onset
        private const val VAD_PREROLL_LEAD_SAMPLES = (SAMPLE_RATE * 0.32f).toInt() // 320ms preserves soft opening consonants without dragging in prior noise
        private const val VAD_RING_CAPACITY_SAMPLES = SAMPLE_RATE * 18
        private const val PREVIEW_INTERVAL_ZIPFORMER_MS = 400L
        private const val PREVIEW_INTERVAL_FIRERED_MS = 420L
        private const val MAX_PREVIEW_COOLDOWN_MS = 2_200L
        private const val AUTO_SPLIT_SAMPLES = SAMPLE_RATE * 8
        private const val MAX_PREVIEW_SAMPLES_ZIPFORMER = SAMPLE_RATE * 9
        private const val MAX_PREVIEW_SAMPLES_FIRERED = SAMPLE_RATE * 9
        private const val FIRERED_PREVIEW_SLOW_CUTOFF_MS = 2_500L
        private const val MIN_PREVIEW_SAMPLES = (SAMPLE_RATE * 0.16f).toInt()
        private const val MIN_COMMIT_SAMPLES = (SAMPLE_RATE * 0.22f).toInt()
        private const val MIN_AUDIBLE_PEAK_RMS = 0.008f
        private const val IDLE_TTL_MS = 45_000L
        private const val MAX_PENDING_DECODE_TASKS = 2
        private const val MAX_PENDING_COMMIT_TASKS = 4

        private fun namedSingleWorker(
            name: String,
            androidPriority: Int,
            queue: BlockingQueue<Runnable> = LinkedBlockingQueue(),
            rejectedHandler: RejectedExecutionHandler = ThreadPoolExecutor.DiscardPolicy(),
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
            rejectedHandler,
        )

        private fun hasAudiblePeakRms(
            samples: FloatArray,
            length: Int = samples.size,
            minRms: Float = MIN_AUDIBLE_PEAK_RMS,
        ): Boolean {
            val validLen = length.coerceIn(0, samples.size)
            val win = (SAMPLE_RATE * 16 / 1000).coerceAtLeast(1)
            val threshSq = minRms.toDouble() * minRms.toDouble()
            var peakSq = 0.0
            var pos = 0
            while (pos < validLen) {
                val end = minOf(pos + win, validLen)
                var sq = 0.0
                for (i in pos until end) {
                    val f = samples[i]
                    if (f.isFinite()) sq += (f * f)
                }
                val rmsSq = sq / (end - pos)
                if (rmsSq > peakSq) peakSq = rmsSq
                pos = end
            }
            return peakSq >= threshSq
        }
    }

    private class CancellableDecodeTask(
        val sessionNonce: Long,
        val isTail: Boolean = false,
        val isPreview: Boolean = false,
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
    private val decodeWorker = namedSingleWorker(
        name = "fk-voice-dec",
        androidPriority = Process.THREAD_PRIORITY_DEFAULT,
        queue = decodeQueue,
        rejectedHandler = RejectedExecutionHandler { r, _ ->
            (r as? CancellableDecodeTask)?.cancelAndScrub()
        },
    )
    private val modelLoader = namedSingleWorker("fk-voice-load", Process.THREAD_PRIORITY_DEFAULT)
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
    private val activeCommitRunning = AtomicBoolean(false)
    private val serviceDestroyed = AtomicBoolean(false)

    private lateinit var modelStore: VoiceModelStore
    private lateinit var audioCapturer: PcmAudioCapturer
    private lateinit var googleSpeechBridge: GoogleSystemSpeechBridge

    @Volatile private var activeSessionIsGoogleSystem: Boolean = false
    @Volatile private var activeEngineModeHint: Int = 0
    @Volatile private var errorCount: Int = 0
    @Volatile private var lastErrorCode: String = ""
    @Volatile private var lastErrorDiag: String = ""
    @Volatile private var fgsPromoteNonce: Long = 0L
    @Volatile private var lastDiagEngineMode: Int = 0
    @Volatile private var fgsPromoteLatch: CountDownLatch? = null
    @Volatile private var fgsPromoteResult: AtomicBoolean? = null

    private fun persistVoiceDiagSnapshot(
        engineMode: Int,
        errorCode: String,
        diagSummary: String,
        unloaded: Boolean = false,
    ) {
        if (engineMode > 0) {
            lastDiagEngineMode = engineMode
        }
        runCatching {
            val mi = Debug.MemoryInfo()
            Debug.getMemoryInfo(mi)
            val diagJson = JSONObject().apply {
                put("engine_mode", engineMode)
                put("error_code", errorCode)
                put("diag", diagSummary)
                put("errors", errorCount)
                put("ttft_ms", modelStore.lastTtftMs)
                put("rtf_x100", modelStore.lastRtfX100)
                put("mem_pss_kb", mi.totalPss)
                put("mem_dirty_kb", mi.totalPrivateDirty)
                put("unloaded", unloaded)
                put("ts_epoch_s", System.currentTimeMillis() / 1000L)
            }.toString()
            KeyboardWanderPrefs.writeVoiceDiagSnapshot(this@OfflineVoiceService, diagJson)
        }
    }

    private fun recordVoiceFailure(
        t: Throwable,
        engineMode: Int,
        stage: String,
        allowRelease: Boolean = true,
    ): VoiceErrorClassifier.ClassifiedError {
        val classified = VoiceErrorClassifier.classify(t, engineMode, stage)
        errorCount++
        lastErrorCode = classified.code
        lastErrorDiag = classified.diagSummary
        // Sample :offline_ai memory BEFORE releasing recognizer so OOM/peak diagnostics stay accurate
        persistVoiceDiagSnapshot(engineMode, classified.code, classified.diagSummary)
        if (allowRelease && classified.shouldReleaseRecognizer) {
            modelStore.releaseOfflineOnly()
        }
        return classified
    }

    private val idleShutdownRunnable = Runnable {
        if (!recording.get() && activeNonce.get() == 0L && !serviceDestroyed.get()) {
            decodeWorker.execute {
                if (!recording.get() && activeNonce.get() == 0L) {
                    modelStore.releaseAll()
                    if (lastDiagEngineMode > 0) {
                        persistVoiceDiagSnapshot(lastDiagEngineMode, lastErrorCode, lastErrorDiag, unloaded = true)
                    }
                }
            }
            var canStop = false
            var stopId = -1
            synchronized(sessionLock) {
                if (!recording.get() && activeNonce.get() == 0L) {
                    canStop = true
                    stopId = lastStartId
                }
            }
            if (canStop) {
                if (stopId > 0) {
                    stopSelf(stopId)
                } else {
                    stopSelf()
                }
            }
        }
    }

    @Volatile private var lastStartId: Int = -1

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
        fgsPromoteResult = null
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
        if (task.isPreview) {
            if (activeCommitRunning.get() || decodeQueue.any { it is CancellableDecodeTask && !it.isPreview }) {
                task.cancelAndScrub()
                return
            }
            while (decodeQueue.size >= MAX_PENDING_DECODE_TASKS) {
                val oldestPreview = decodeQueue.firstOrNull {
                    it is CancellableDecodeTask && it.isPreview
                } as? CancellableDecodeTask
                if (oldestPreview != null && decodeQueue.remove(oldestPreview)) {
                    oldestPreview.cancelAndScrub()
                } else {
                    task.cancelAndScrub()
                    return
                }
            }
        } else if (!task.isTail) {
            while (decodeQueue.size >= MAX_PENDING_DECODE_TASKS) {
                val oldestPreview = decodeQueue.firstOrNull {
                    it is CancellableDecodeTask && it.isPreview
                } as? CancellableDecodeTask
                if (oldestPreview != null && decodeQueue.remove(oldestPreview)) {
                    oldestPreview.cancelAndScrub()
                } else {
                    break
                }
            }
            val pendingCommits = decodeQueue.count { it is CancellableDecodeTask && !it.isPreview && !it.isTail }
            if (pendingCommits >= MAX_PENDING_COMMIT_TASKS) {
                task.cancelAndScrub()
                return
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
            if (engineMode == KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM ||
                engineMode == KeyboardWanderPrefs.VOICE_FIRERED_CTC
            ) return
            if (serviceDestroyed.get() || activeNonce.get() != 0L || recording.get()) return
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
            mainHandler.removeCallbacks(idleShutdownRunnable)

            val vadThresh = (vadThresholdX100.coerceIn(30, 85)) / 100f
            val modelDir = OfflineModelRegistry.resolveDirForEngine(this@OfflineVoiceService, engineMode) ?: return

            modelLoader.execute {
                // Keep the finished recognizer when startSession already started for the SAME engine
                // so we hand it off directly instead of discarding and double-loading 350+ MB!
                val cancelled = {
                    serviceDestroyed.get() ||
                        (activeNonce.get() != 0L && activeEngineModeHint != engineMode)
                }
                if (cancelled()) return@execute
                try {
                    // Never reset or recreate Silero VAD once any recording session has become active.
                    if (activeNonce.get() == 0L && !recording.get()) {
                        modelStore.ensureSileroVad(
                            vadThresh,
                            resetIfLoaded = false,
                            isCancelled = { serviceDestroyed.get() || activeNonce.get() != 0L || recording.get() },
                        )
                    }
                    if (cancelled()) return@execute
                    modelStore.ensureOfflineRecognizer(
                        engineMode,
                        modelDir,
                        isCancelled = cancelled,
                    )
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
            speechLocale: String?,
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

            // Initialize AppI18n safely (BFU/DE) on Binder worker thread and refresh channel name.
            runCatching {
                val appLang = KeyboardWanderPrefs.load(this@OfflineVoiceService).appUiLang
                if (!AppI18n.isReadyFor(this@OfflineVoiceService, appLang)) {
                    AppI18n.init(applicationContext, appLang)
                }
                createNotificationChannel()
            }

            val useGoogleSystem = (engineMode == KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM)
            val modelDir = if (!useGoogleSystem) OfflineModelRegistry.resolveDirForEngine(this@OfflineVoiceService, engineMode) else null
            if (!useGoogleSystem && modelDir == null) {
                errorCount++
                val missingMsg = AppI18n.tf(
                    "ai.voice.engine_not_installed",
                    "{engine} 未安裝",
                    "engine" to OfflineModelRegistry.engineDisplayName(engineMode),
                )
                runCatching { callback.onError(sessionNonce, VoiceContract.ERR_MODEL_MISSING, missingMsg) }
                return false
            }

            mainHandler.removeCallbacks(idleShutdownRunnable)

            var stopSignal: Runnable? = null
            var killedPrevNonce = 0L
            var rejectedStale = false
            val callerPid = Binder.getCallingPid()
            synchronized(sessionLock) {
                if (activeNonce.get() == 0L && lastClientPid.getAndSet(callerPid) != callerPid) {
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
                    activeEngineModeHint = if (useGoogleSystem) 0 else engineMode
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
            var waitForTrampolineResult: AtomicBoolean? = null
            if (useGoogleSystem) {
                // Best-effort microphone FGS promotion so Android 14-16 / HyperOS keeps proxied mic alive
                // when SettingsActivity transitions into background right before voice dictation.
                tryPromoteMicrophoneFgs()
            } else if (!tryPromoteMicrophoneFgs()) {
                val latch = CountDownLatch(1)
                val resultFlag = AtomicBoolean(false)
                synchronized(sessionLock) {
                    releaseFgsPromoteLatchLocked()
                    if (activeNonce.get() != sessionNonce || isSessionKilled(sessionNonce)) {
                        latch.countDown()
                    } else {
                        fgsPromoteNonce = sessionNonce
                        fgsPromoteLatch = latch
                        fgsPromoteResult = resultFlag
                        waitForTrampolineLatch = latch
                        waitForTrampolineResult = resultFlag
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
                            if (activeNonce.get() == sessionNonce) {
                                activeNonce.set(0L)
                                activeEngineModeHint = 0
                            }
                        }
                        runCatching { callback.onError(sessionNonce, VoiceContract.ERR_FGS_DENIED, "FGS microphone start blocked") }
                        scheduleIdleShutdown()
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
                scheduleIdleShutdown()
                return false
            }

            captureWorker.execute {
                if (waitForTrampolineLatch != null) {
                    val signaled = runCatching { waitForTrampolineLatch.await(350L, TimeUnit.MILLISECONDS) }.getOrDefault(false)
                    if (isSessionKilled(sessionNonce) || activeNonce.get() != sessionNonce) return@execute
                    val promoted = signaled && (waitForTrampolineResult?.get() == true)
                    if (!promoted) {
                        // Retry direct FGS promotion in case BAL dropped the translucent trampoline.
                        val fallbackOk = tryPromoteMicrophoneFgs()
                        if (!fallbackOk && Build.VERSION.SDK_INT >= 34) {
                            errorCount++
                            synchronized(sessionLock) {
                                if (fgsPromoteNonce == sessionNonce) releaseFgsPromoteLatchLocked()
                                if (activeNonce.get() == sessionNonce) {
                                    activeNonce.set(0L)
                                    activeEngineModeHint = 0
                                }
                            }
                            runCatching { callback.onError(sessionNonce, VoiceContract.ERR_FGS_DENIED, "FGS microphone start blocked") }
                            scheduleIdleShutdown()
                            return@execute
                        }
                    }
                }
                when {
                    useGoogleSystem -> {
                        // Release any resident ~350-740 MB offline model (e.g. FireRedASR2-CTC) before
                        // binding Google RecognitionService to avoid HyperOS / low-RAM binder starvation.
                        modelStore.releaseOfflineOnly()
                        if (isSessionKilled(sessionNonce) || activeNonce.get() != sessionNonce) return@execute
                        googleSpeechBridge.startSession(sessionNonce, convertToTaiwanTrad, speechLocale, timeoutMs, callback)
                    }
                    modelDir != null ->
                        runOfflineContinuousSession(sessionNonce, engineMode, modelDir, timeoutMs, vadThresh, callback)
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
                    activeEngineModeHint = 0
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
            val zipformerCtcReady = OfflineModelRegistry.isZipformerCtcReady(this@OfflineVoiceService)
            val fireRedCtcReady = OfflineModelRegistry.isFireRedCtcReady(this@OfflineVoiceService)
            val vadLoaded = modelStore.isVadLoaded()
            return JSONObject().apply {
                put("protocol", VoiceContract.PROTOCOL_VERSION)
                put("zipformer_ctc_ready", zipformerCtcReady)
                put("firered_ctc_ready", fireRedCtcReady)
                put("vad_loaded", vadLoaded)
                put("last_ttft_ms", modelStore.lastTtftMs)
                put("last_rtf_x100", modelStore.lastRtfX100)
                put("errors", errorCount)
                if (lastErrorCode.isNotEmpty()) put("last_error_code", lastErrorCode)
                if (lastErrorDiag.isNotEmpty()) put("last_error_diag", lastErrorDiag)
            }.toString()
        }
    }

    override fun onCreate() {
        super.onCreate()
        // Channel name is refreshed after AppI18n.init() inside startSession() as well.
        createNotificationChannel()
        modelStore = VoiceModelStore(assets, ortConfigDir = noBackupFilesDir)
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
            onDiagnostic = { code, summary ->
                lastErrorCode = code
                lastErrorDiag = summary
                if (!stopSignalWorker.isShutdown) {
                    stopSignalWorker.execute {
                        persistVoiceDiagSnapshot(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM, code, summary)
                    }
                }
            },
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (intent?.action == ACTION_START_FGS_FROM_TRAMPOLINE) {
            val nonce = intent.getLongExtra(EXTRA_NONCE, 0L)
            val promotedOk = if (nonce > 0L && nonce == activeNonce.get() && !isSessionKilled(nonce)) {
                tryPromoteMicrophoneFgs()
            } else {
                false
            }
            synchronized(sessionLock) {
                if (nonce == fgsPromoteNonce) {
                    fgsPromoteResult?.set(promotedOk)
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
                    if (lastDiagEngineMode > 0) {
                        persistVoiceDiagSnapshot(lastDiagEngineMode, lastErrorCode, lastErrorDiag, unloaded = true)
                    }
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
            activeEngineModeHint = 0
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
        runCatching { captureWorker.awaitTermination(250L, TimeUnit.MILLISECONDS) }
        stopSignalWorker.shutdown()
        runCatching { stopSignalWorker.awaitTermination(150L, TimeUnit.MILLISECONDS) }
        modelLoader.shutdown()
        val loaderDone = runCatching { modelLoader.awaitTermination(250L, TimeUnit.MILLISECONDS) }.getOrDefault(false)
        decodeWorker.shutdown()
        val decodeDone = runCatching { decodeWorker.awaitTermination(250L, TimeUnit.MILLISECONDS) }.getOrDefault(false)
        if (::modelStore.isInitialized) {
            val releaseTask = Runnable {
                modelStore.releaseAll()
                if (lastDiagEngineMode > 0) {
                    persistVoiceDiagSnapshot(lastDiagEngineMode, lastErrorCode, lastErrorDiag, unloaded = true)
                }
            }
            if (loaderDone && decodeDone) {
                releaseTask.run()
            } else {
                // Avoid main-thread ANR if an in-flight native ORT load/decode still holds recognizerLock
                Thread(releaseTask, "fk-voice-destroy-release").apply { isDaemon = true }.start()
            }
        }
        super.onDestroy()
    }

    private fun runOfflineContinuousSession(
        sessionNonce: Long,
        engineMode: Int,
        modelDir: File,
        silenceTimeoutMs: Long,
        vadThreshold: Float,
        callback: IVoiceCallback,
    ) {
        val previewIntervalMs = if (engineMode == KeyboardWanderPrefs.VOICE_FIRERED_CTC) {
            PREVIEW_INTERVAL_FIRERED_MS
        } else {
            PREVIEW_INTERVAL_ZIPFORMER_MS
        }
        val maxPreviewSamples = if (engineMode == KeyboardWanderPrefs.VOICE_FIRERED_CTC) {
            MAX_PREVIEW_SAMPLES_FIRERED
        } else {
            MAX_PREVIEW_SAMPLES_ZIPFORMER
        }
        val liveBuf = FloatArray(MAX_LIVE_SAMPLES)
        val vadRing = VoicePreRollRingBuffer(VAD_RING_CAPACITY_SAMPLES)
        val chunkShorts = ShortArray(VAD_WINDOW)
        val chunkFloats = FloatArray(VAD_WINDOW)
        var liveLen = 0
        var timedOut = false
        var tailTaskEnqueued = false
        val asrReady = AtomicBoolean(false)
        val modelFailed = AtomicBoolean(false)
        val modelErrorEmitted = AtomicBoolean(false)
        val modelFailCode = AtomicInteger(VoiceContract.ERR_MODEL_MISSING)
        val modelFailDetail = AtomicReference<String?>(null)
        val vadReady = AtomicBoolean(false)
        val decodeErrorEmitted = AtomicBoolean(false)
        val lastPreviewFinishedMs = AtomicLong(0L)
        val lastPreviewDurationMs = AtomicLong(0L)
        val utterancePreviewPaused = AtomicBoolean(false)
        val previewEmittedEpoch = AtomicInteger(-1)
        val previewDisabledForSession = AtomicBoolean(false)
        var enqueuedCommit = false

        val alreadyLoaded = modelStore.isOfflineLoadedFor(engineMode) &&
            modelStore.isVadLoadedFor(vadThreshold)
        val modelLoadLatch = CountDownLatch(if (alreadyLoaded) 0 else 1)

        try {
            if (alreadyLoaded) {
                vadReady.set(modelStore.ensureSileroVad(vadThreshold, isCancelled = { isSessionKilled(sessionNonce) }))
                asrReady.set(true)
                runCatching {
                    decodeWorker.execute {
                        persistVoiceDiagSnapshot(engineMode, "", "")
                    }
                }
            } else if (modelLoader.isShutdown) {
                asrReady.set(true)
                modelLoadLatch.countDown()
            } else {
                modelLoader.execute {
                    try {
                        val cancelled = { isSessionKilled(sessionNonce) }
                        // Load lightweight Silero VAD (~1.8 MB, ~30 ms) FIRST so speech onset is tracked immediately.
                        vadReady.set(modelStore.ensureSileroVad(vadThreshold, isCancelled = cancelled))
                        if (cancelled()) return@execute
                        val ok = modelStore.ensureOfflineRecognizer(
                            engineMode = engineMode,
                            modelDir = modelDir,
                            isCancelled = cancelled,
                        )
                        if (ok) {
                            persistVoiceDiagSnapshot(engineMode, "", "")
                        } else if (!cancelled()) {
                            modelFailCode.set(VoiceContract.ERR_MODEL_MISSING)
                            modelFailDetail.set(AppI18n.t("ai.voice.model_files_missing", "離線語音模型檔案缺失"))
                            modelFailed.set(true)
                        }
                    } catch (t: Throwable) {
                        Log.e(TAG, "Offline ASR/VAD model load exception: ${t.javaClass.simpleName}: ${t.message}", t)
                        val classified = recordVoiceFailure(t, engineMode, stage = "load")
                        modelFailCode.set(VoiceContract.ERR_ENGINE_ERR)
                        modelFailDetail.set(classified.userMessage)
                        modelFailed.set(true)
                    } finally {
                        asrReady.set(true)
                        modelLoadLatch.countDown()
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
            var revCounter = 0
            var vadCaughtUp = alreadyLoaded
            var hasAudioActivity = false
            var hasNewSpeechSinceLastPop = false

            fun enqueueCommitSegment(commitSamples: FloatArray) {
                val epochForSeg = utteranceEpoch.getAndIncrement()
                enqueuedCommit = true
                enqueueDecodeTask(
                    CancellableDecodeTask(
                        sessionNonce = sessionNonce,
                        isTail = false,
                        isPreview = false,
                        onRun = {
                            var commitFailed = false
                            activeCommitRunning.set(true)
                            try {
                                val loadWaitDeadlineMs = SystemClock.elapsedRealtime() + 15_000L
                                while (modelLoadLatch.count > 0L) {
                                    if (isSessionKilled(sessionNonce) || activeNonce.get() != sessionNonce) {
                                        return@CancellableDecodeTask
                                    }
                                    if (SystemClock.elapsedRealtime() >= loadWaitDeadlineMs) break
                                    runCatching { modelLoadLatch.await(100L, TimeUnit.MILLISECONDS) }
                                }
                                if (isSessionKilled(sessionNonce) || activeNonce.get() != sessionNonce) return@CancellableDecodeTask
                                if (modelFailed.get()) {
                                    commitFailed = true
                                    decodeErrorEmitted.set(true)
                                    if (modelErrorEmitted.compareAndSet(false, true)) {
                                        val code = modelFailCode.get()
                                        if (code == VoiceContract.ERR_MODEL_MISSING) errorCount++
                                        val detail = modelFailDetail.get() ?: AppI18n.t("ai.voice.model_load_failed", "模型載入失敗")
                                        runCatching { callback.onError(sessionNonce, code, detail) }
                                    }
                                    return@CancellableDecodeTask
                                }
                                val readyOk = modelStore.ensureOfflineRecognizer(
                                    engineMode = engineMode,
                                    modelDir = modelDir,
                                    isCancelled = { isSessionKilled(sessionNonce) || modelFailed.get() },
                                )
                                if (!readyOk) {
                                    if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce && !modelFailed.get()) {
                                        commitFailed = true
                                        decodeErrorEmitted.set(true)
                                        errorCount++
                                        runCatching { callback.onError(sessionNonce, VoiceContract.ERR_MODEL_MISSING, AppI18n.t("ai.voice.model_files_missing", "離線語音模型檔案缺失")) }
                                    }
                                    return@CancellableDecodeTask
                                }
                                // Reject pure silence / floor-hiss segments without head/tail trimming so soft syllables survive.
                                if (!hasAudiblePeakRms(commitSamples)) {
                                    if (previewEmittedEpoch.compareAndSet(epochForSeg, -1) &&
                                        isSessionStillDeliverable(sessionNonce)
                                    ) {
                                        runCatching {
                                            callback.onTranscript(
                                                sessionNonce, epochForSeg, 999, VoiceContract.PHASE_FINAL_REPLACE,
                                                engineMode, "", 0L,
                                            )
                                        }
                                    }
                                    return@CancellableDecodeTask
                                }
                                val text = modelStore.decodeOfflineSamples(commitSamples, engineMode)
                                lastErrorCode = ""
                                lastErrorDiag = ""
                                persistVoiceDiagSnapshot(engineMode, "", "")
                                if (isSessionStillDeliverable(sessionNonce)) {
                                    if (text.isNotEmpty()) {
                                        previewEmittedEpoch.compareAndSet(epochForSeg, -1)
                                        runCatching {
                                            callback.onTranscript(
                                                sessionNonce, epochForSeg, 999, VoiceContract.PHASE_FINAL_REPLACE,
                                                engineMode, text, modelStore.lastTtftMs,
                                            )
                                        }
                                    } else if (previewEmittedEpoch.compareAndSet(epochForSeg, -1)) {
                                        runCatching {
                                            callback.onTranscript(
                                                sessionNonce, epochForSeg, 999, VoiceContract.PHASE_FINAL_REPLACE,
                                                engineMode, "", modelStore.lastTtftMs,
                                            )
                                        }
                                    }
                                }
                            } catch (t: Throwable) {
                                commitFailed = true
                                decodeErrorEmitted.set(true)
                                Log.e(TAG, "Commit decode failed: ${t.javaClass.simpleName}: ${t.message}", t)
                                val classified = recordVoiceFailure(t, engineMode, stage = "commit")
                                if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                                    runCatching {
                                        callback.onError(sessionNonce, VoiceContract.ERR_ENGINE_ERR, classified.userMessage)
                                    }
                                }
                            } finally {
                                activeCommitRunning.set(false)
                                NativePcmWipe.scrub(commitSamples)
                                val hasMoreCommits = decodeQueue.any { it is CancellableDecodeTask && !it.isPreview }
                                if (!commitFailed && !decodeErrorEmitted.get() && !finishRequested.get() &&
                                    !hasMoreCommits && !isSessionKilled(sessionNonce) &&
                                    activeNonce.get() == sessionNonce && recording.get()
                                ) {
                                    runCatching { callback.onStateChanged(sessionNonce, VoiceContract.STATE_LISTENING) }
                                }
                            }
                        },
                        onCancel = {
                            NativePcmWipe.scrub(commitSamples)
                            val hasMoreCommits = decodeQueue.any { it is CancellableDecodeTask && !it.isPreview }
                            if (!decodeErrorEmitted.get() && !finishRequested.get() && !hasMoreCommits &&
                                !isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce && recording.get()
                            ) {
                                runCatching { callback.onStateChanged(sessionNonce, VoiceContract.STATE_LISTENING) }
                            }
                        },
                    ),
                )
            }

            while (recording.get() && !finishRequested.get() && !decodeErrorEmitted.get() &&
                activeNonce.get() == sessionNonce && !isSessionKilled(sessionNonce)
            ) {
                if (modelFailed.get()) {
                    if (!isSessionKilled(sessionNonce) && modelErrorEmitted.compareAndSet(false, true)) {
                        val code = modelFailCode.get()
                        if (code == VoiceContract.ERR_MODEL_MISSING) errorCount++
                        val detail = modelFailDetail.get() ?: AppI18n.t("ai.voice.model_load_failed", "模型載入失敗")
                        runCatching { callback.onError(sessionNonce, code, detail) }
                    }
                    return
                }
                if (interruptRequested.compareAndSet(true, false)) {
                    NativePcmWipe.scrub(liveBuf, liveLen)
                    liveLen = 0
                    hasAudioActivity = false
                    hasNewSpeechSinceLastPop = false
                    lastPreviewFinishedMs.set(0L)
                    lastPreviewDurationMs.set(0L)
                    utterancePreviewPaused.set(false)
                    vadRing.reset { NativePcmWipe.scrub(it) }
                    modelStore.resetVad()
                }

                val read = rec.read(chunkShorts, 0, chunkShorts.size)
                if (read < 0) {
                    if (recording.get() && !finishRequested.get() && activeNonce.get() == sessionNonce &&
                        !isSessionKilled(sessionNonce)
                    ) {
                        errorCount++
                        runCatching {
                            callback.onError(sessionNonce, VoiceContract.ERR_ENGINE_ERR, AppI18n.tf("ai.voice.mic_read_error", "麥克風讀取異常 ({code})", "code" to read))
                        }
                    }
                    break
                }
                if (read == 0) break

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

                val isVadReady = vadReady.get() && modelStore.isVadLoaded()
                var vadDetected = false
                if (isVadReady) {
                    if (!vadCaughtUp) {
                        vadCaughtUp = true
                        vadRing.append(liveBuf, 0, liveLen)
                        vadDetected = modelStore.catchUpVadWaveform(liveBuf, liveLen)
                    } else {
                        val shortFrame = if (read == VAD_WINDOW) null else chunkFloats.copyOf(read)
                        val frame = shortFrame ?: chunkFloats
                        try {
                            vadRing.append(frame, 0, frame.size)
                            vadDetected = modelStore.acceptVadWaveform(frame)
                        } finally {
                            if (shortFrame != null) NativePcmWipe.scrub(shortFrame)
                        }
                    }
                }

                val speechDetected = VoiceAudioMeter.isPcmSpeechActive(rms, vadReady = isVadReady, vadDetected = vadDetected)
                if (speechDetected) {
                    lastHumanSpeechMs = now
                    hasAudioActivity = true
                    hasNewSpeechSinceLastPop = true
                } else if (rms.isFinite() && rms > 0f &&
                    rms <= if (isVadReady) VoiceAudioMeter.PCM_SOFT_CEILING_RMS else VoiceAudioMeter.PCM_NOISE_FLOOR_RMS
                ) {
                    // Always cap RMS so a single speech frame missed by VAD never poisons ambientRms!
                    ambientRms = (ambientRms * 0.96f + rms * 0.04f).coerceIn(0.004f, 0.020f)
                }
                val effectiveLevel = if (speechDetected) {
                    maxOf(VoiceAudioMeter.computeAdaptivePcmLevel(rms, ambientRms), 38)
                } else {
                    VoiceAudioMeter.computeAdaptivePcmLevel(rms, ambientRms)
                }

                // Never discard early opening audio while the ASR recognizer is still cold-loading!
                if (asrReady.get() && !hasAudioActivity && liveLen > PRE_ROLL_SAMPLES * 2 && !previewBusy.get() &&
                    now - lastHumanSpeechMs > 1_800L
                ) {
                    liveLen = PcmAudioCapturer.compactPreRoll(liveBuf, liveLen, PRE_ROLL_SAMPLES)
                }

                val previewCooldownMs = maxOf(
                    previewIntervalMs,
                    (lastPreviewDurationMs.get() * 3L) / 2L,
                ).coerceAtMost(MAX_PREVIEW_COOLDOWN_MS)
                val enginePreviewCutoffMs = if (engineMode == KeyboardWanderPrefs.VOICE_FIRERED_CTC) {
                    FIRERED_PREVIEW_SLOW_CUTOFF_MS
                } else {
                    Long.MAX_VALUE
                }
                val enginePreviewTooSlow = previewDisabledForSession.get() ||
                    utterancePreviewPaused.get() ||
                    lastPreviewDurationMs.get() > enginePreviewCutoffMs
                val hasQueuedCommit = activeCommitRunning.get() ||
                    decodeQueue.any { it is CancellableDecodeTask && !it.isPreview }
                // Skip launching a heavy preview once the user has paused (>350ms silence) so we never
                // waste a preview decode right before Silero VAD (580ms) fires the final commit!
                val activelySpeakingForPreview = (now - lastHumanSpeechMs) <= 350L
                if (asrReady.get() && hasNewSpeechSinceLastPop && activelySpeakingForPreview &&
                    liveLen in MIN_PREVIEW_SAMPLES..maxPreviewSamples &&
                    !enginePreviewTooSlow && !finishRequested.get() && !hasQueuedCommit &&
                    now - lastPreviewFinishedMs.get() >= previewCooldownMs && !interruptRequested.get()
                ) {
                    val pStart = 0
                    val pEnd = liveLen
                    if (pEnd - pStart in MIN_PREVIEW_SAMPLES..maxPreviewSamples &&
                        !interruptRequested.get() && !finishRequested.get() &&
                        previewBusy.compareAndSet(false, true)
                    ) {
                        val snapshot = liveBuf.copyOfRange(pStart, pEnd)
                        val epochSnap = utteranceEpoch.get()
                        val rev = ++revCounter
                        if (!decodeWorker.isShutdown) {
                            enqueueDecodeTask(
                                CancellableDecodeTask(
                                    sessionNonce = sessionNonce,
                                    isTail = false,
                                    isPreview = true,
                                    onRun = {
                                        val runStartMs = SystemClock.elapsedRealtime()
                                        try {
                                            if (isSessionKilled(sessionNonce) || activeNonce.get() != sessionNonce ||
                                                finishRequested.get() ||
                                                decodeQueue.any { it is CancellableDecodeTask && !it.isPreview }
                                            ) return@CancellableDecodeTask
                                            if (!hasAudiblePeakRms(snapshot)) return@CancellableDecodeTask
                                            val text = modelStore.decodeOfflineSamples(snapshot, engineMode)
                                            val durMs = SystemClock.elapsedRealtime() - runStartMs
                                            lastPreviewDurationMs.set(durMs)
                                            if (engineMode == KeyboardWanderPrefs.VOICE_FIRERED_CTC &&
                                                durMs > enginePreviewCutoffMs
                                            ) {
                                                utterancePreviewPaused.set(true)
                                            }
                                            if (text.isNotEmpty() && isSessionStillDeliverable(sessionNonce) &&
                                                recording.get() && utteranceEpoch.get() == epochSnap
                                            ) {
                                                previewEmittedEpoch.set(epochSnap)
                                                runCatching {
                                                    callback.onTranscript(
                                                        sessionNonce, epochSnap, rev, VoiceContract.PHASE_PARTIAL,
                                                        engineMode, text, modelStore.lastTtftMs,
                                                    )
                                                }
                                            }
                                        } catch (t: Throwable) {
                                            previewDisabledForSession.set(true)
                                            lastPreviewDurationMs.set(SystemClock.elapsedRealtime() - runStartMs)
                                            Log.e(TAG, "Preview decode failed: ${t.javaClass.simpleName}: ${t.message}", t)
                                            recordVoiceFailure(t, engineMode, stage = "preview", allowRelease = false)
                                        } finally {
                                            lastPreviewFinishedMs.set(SystemClock.elapsedRealtime())
                                            NativePcmWipe.scrub(snapshot)
                                            previewBusy.set(false)
                                        }
                                    },
                                    onCancel = {
                                        lastPreviewFinishedMs.set(SystemClock.elapsedRealtime())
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

                if (isVadReady && asrReady.get() && !interruptRequested.get()) {
                    while (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce && !interruptRequested.get()) {
                        val popped = modelStore.popVadSegment() ?: break
                        val samples = popped.samples
                        val hasMore = popped.hasMoreQueued
                        val speechInProgress = popped.speechInProgress
                        if (samples.isEmpty()) {
                            if (!hasMore && !speechInProgress) {
                                NativePcmWipe.scrub(liveBuf, liveLen)
                                liveLen = 0
                                hasAudioActivity = false
                                hasNewSpeechSinceLastPop = false
                                lastPreviewFinishedMs.set(0L)
                                lastPreviewDurationMs.set(0L)
                                utterancePreviewPaused.set(false)
                            }
                            break
                        }
                        // Prepend up to 320ms of pre-roll directly from vadRing using exact SpeechSegment.start
                        // so soft initial 1-2 syllables are preserved without dragging in unrelated prior noise.
                        val commitSamples = vadRing.prependPreRoll(
                            segmentStart = popped.startSample,
                            segmentSamples = samples,
                            leadSamples = VAD_PREROLL_LEAD_SAMPLES,
                        )
                        NativePcmWipe.scrub(samples)
                        if (!hasMore) {
                            if (speechInProgress) {
                                liveLen = PcmAudioCapturer.compactPreRoll(liveBuf, liveLen, minOf(liveLen, PRE_ROLL_SAMPLES))
                            } else {
                                NativePcmWipe.scrub(liveBuf, liveLen)
                                liveLen = 0
                                hasAudioActivity = false
                            }
                            hasNewSpeechSinceLastPop = false
                            lastPreviewFinishedMs.set(0L)
                            lastPreviewDurationMs.set(0L)
                            utterancePreviewPaused.set(false)
                        }
                        if (commitSamples.size >= MIN_COMMIT_SAMPLES && !decodeWorker.isShutdown) {
                            enqueueCommitSegment(commitSamples)
                        } else {
                            NativePcmWipe.scrub(commitSamples)
                        }
                    }
                }

                // Continuous long-speech safety split: if Silero VAD hasn't emitted a segment after 8s
                // of uninterrupted speech, auto-commit at the quietest micro-breath near the tail so
                // live previews never freeze, FireRed stays fast, and liveBuf never overflows at 15s.
                if (asrReady.get() && hasNewSpeechSinceLastPop &&
                    !interruptRequested.get() && !finishRequested.get() &&
                    liveLen >= AUTO_SPLIT_SAMPLES
                ) {
                    val splitIdx = VoiceSegmentSplitter.findQuietestSplitIndex(liveBuf, liveLen)
                    val commitSamples = liveBuf.copyOfRange(0, splitIdx)
                    val rem = (liveLen - splitIdx).coerceAtLeast(0)
                    if (rem > 0) {
                        System.arraycopy(liveBuf, splitIdx, liveBuf, 0, rem)
                    }
                    liveBuf.fill(0f, rem, liveLen)
                    liveLen = rem
                    if (isVadReady) {
                        modelStore.resetVad()
                        vadRing.reset { NativePcmWipe.scrub(it) }
                        vadCaughtUp = false
                    }
                    val tailHasAudio = rem > 0 && hasAudiblePeakRms(liveBuf, rem)
                    hasNewSpeechSinceLastPop = tailHasAudio
                    hasAudioActivity = tailHasAudio
                    lastPreviewFinishedMs.set(0L)
                    lastPreviewDurationMs.set(0L)
                    utterancePreviewPaused.set(false)
                    if (commitSamples.size >= MIN_COMMIT_SAMPLES && !decodeWorker.isShutdown) {
                        enqueueCommitSegment(commitSamples)
                    } else {
                        NativePcmWipe.scrub(commitSamples)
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
            // Only decode tail when NEW audible speech arrived after the last popped VAD segment
            // so leftover pre-roll audio is never re-decoded as a spurious trailing sentence!
            val tailAudible = hasNewSpeechSinceLastPop && hasAudiblePeakRms(liveBuf, liveLen)
            if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce && !modelFailed.get() &&
                !decodeErrorEmitted.get() && tailAudible && liveLen >= MIN_COMMIT_SAMPLES && !decodeWorker.isShutdown
            ) {
                val tail = liveBuf.copyOf(liveLen)
                val ep = utteranceEpoch.getAndIncrement()
                runCatching { callback.onStateChanged(sessionNonce, VoiceContract.STATE_TRANSCRIBING) }
                tailTaskEnqueued = true
                enqueueDecodeTask(
                    CancellableDecodeTask(
                        sessionNonce = sessionNonce,
                        isTail = true,
                        isPreview = false,
                        onRun = {
                            var tailFailed = false
                            activeCommitRunning.set(true)
                            try {
                                val loadWaitDeadlineMs = SystemClock.elapsedRealtime() + 15_000L
                                while (modelLoadLatch.count > 0L) {
                                    if (isSessionKilled(sessionNonce) || activeNonce.get() != sessionNonce) {
                                        return@CancellableDecodeTask
                                    }
                                    if (SystemClock.elapsedRealtime() >= loadWaitDeadlineMs) break
                                    runCatching { modelLoadLatch.await(100L, TimeUnit.MILLISECONDS) }
                                }
                                if (isSessionKilled(sessionNonce) || activeNonce.get() != sessionNonce) {
                                    return@CancellableDecodeTask
                                }
                                if (modelFailed.get()) {
                                    tailFailed = true
                                    decodeErrorEmitted.set(true)
                                    if (modelErrorEmitted.compareAndSet(false, true)) {
                                        val code = modelFailCode.get()
                                        if (code == VoiceContract.ERR_MODEL_MISSING) errorCount++
                                        val detail = modelFailDetail.get() ?: AppI18n.t("ai.voice.model_load_failed", "模型載入失敗")
                                        runCatching { callback.onError(sessionNonce, code, detail) }
                                    }
                                    return@CancellableDecodeTask
                                }
                                val ok = modelStore.ensureOfflineRecognizer(
                                    engineMode = engineMode,
                                    modelDir = modelDir,
                                    isCancelled = { isSessionKilled(sessionNonce) || modelFailed.get() },
                                )
                                if (!ok) {
                                    if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce && !modelFailed.get()) {
                                        tailFailed = true
                                        decodeErrorEmitted.set(true)
                                        errorCount++
                                        runCatching { callback.onError(sessionNonce, VoiceContract.ERR_MODEL_MISSING, AppI18n.t("ai.voice.model_files_missing", "離線語音模型檔案缺失")) }
                                    }
                                    return@CancellableDecodeTask
                                }
                                if (isSessionKilled(sessionNonce) || activeNonce.get() != sessionNonce) return@CancellableDecodeTask
                                val text = modelStore.decodeOfflineSamples(tail, engineMode)
                                lastErrorCode = ""
                                lastErrorDiag = ""
                                persistVoiceDiagSnapshot(engineMode, "", "")
                                if (isSessionStillDeliverable(sessionNonce)) {
                                    if (text.isNotEmpty()) {
                                        previewEmittedEpoch.compareAndSet(ep, -1)
                                        runCatching {
                                            callback.onTranscript(
                                                sessionNonce, ep, 999, VoiceContract.PHASE_FINAL_REPLACE,
                                                engineMode, text, modelStore.lastTtftMs,
                                            )
                                        }
                                    } else if (previewEmittedEpoch.compareAndSet(ep, -1)) {
                                        runCatching {
                                            callback.onTranscript(
                                                sessionNonce, ep, 999, VoiceContract.PHASE_FINAL_REPLACE,
                                                engineMode, "", modelStore.lastTtftMs,
                                            )
                                        }
                                    }
                                }
                            } catch (t: Throwable) {
                                tailFailed = true
                                decodeErrorEmitted.set(true)
                                Log.e(TAG, "Tail decode failed: ${t.javaClass.simpleName}: ${t.message}", t)
                                val classified = recordVoiceFailure(t, engineMode, stage = "tail")
                                if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                                    runCatching {
                                        callback.onError(sessionNonce, VoiceContract.ERR_ENGINE_ERR, classified.userMessage)
                                    }
                                }
                            } finally {
                                activeCommitRunning.set(false)
                                NativePcmWipe.scrub(tail)
                                if (!tailFailed && !decodeErrorEmitted.get() &&
                                    !isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce
                                ) {
                                    runCatching { callback.onStateChanged(sessionNonce, exitState) }
                                }
                                synchronized(sessionLock) {
                                    if (activeNonce.get() == sessionNonce) {
                                        activeNonce.set(0L)
                                        activeEngineModeHint = 0
                                    }
                                }
                                scheduleIdleShutdown()
                            }
                        },
                        onCancel = {
                            NativePcmWipe.scrub(tail)
                            synchronized(sessionLock) {
                                if (activeNonce.get() == sessionNonce) {
                                    activeNonce.set(0L)
                                    activeEngineModeHint = 0
                                }
                            }
                            scheduleIdleShutdown()
                        },
                    ),
                )
            } else if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce && !modelFailed.get() &&
                enqueuedCommit && !decodeWorker.isShutdown
            ) {
                tailTaskEnqueued = true
                enqueueDecodeTask(
                    CancellableDecodeTask(
                        sessionNonce = sessionNonce,
                        isTail = true,
                        isPreview = false,
                        onRun = {
                            try {
                                if (!decodeErrorEmitted.get() && !isSessionKilled(sessionNonce) &&
                                    activeNonce.get() == sessionNonce
                                ) {
                                    runCatching { callback.onStateChanged(sessionNonce, exitState) }
                                }
                            } finally {
                                synchronized(sessionLock) {
                                    if (activeNonce.get() == sessionNonce) {
                                        activeNonce.set(0L)
                                        activeEngineModeHint = 0
                                    }
                                }
                                scheduleIdleShutdown()
                            }
                        },
                        onCancel = {
                            synchronized(sessionLock) {
                                if (activeNonce.get() == sessionNonce) {
                                    activeNonce.set(0L)
                                    activeEngineModeHint = 0
                                }
                            }
                            scheduleIdleShutdown()
                        },
                    ),
                )
            } else if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce && !decodeErrorEmitted.get()) {
                runCatching { callback.onStateChanged(sessionNonce, exitState) }
            }
        } catch (t: Throwable) {
            errorCount++
            if (!isSessionKilled(sessionNonce)) {
                runCatching { callback.onError(sessionNonce, VoiceContract.ERR_ENGINE_ERR, t.javaClass.simpleName) }
            }
        } finally {
            NativePcmWipe.scrub(liveBuf)
            vadRing.reset { NativePcmWipe.scrub(it) }
            NativePcmWipe.scrub(chunkShorts)
            NativePcmWipe.scrub(chunkFloats)
            modelStore.resetVad()
            audioCapturer.releaseOnCaptureThread()
            var shouldDemote = false
            synchronized(sessionLock) {
                if (activeNonce.get() == sessionNonce) {
                    shouldDemote = true
                    if (!tailTaskEnqueued) {
                        activeNonce.set(0L)
                        activeEngineModeHint = 0
                    }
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
            .setContentTitle(
                if (isGoogleSys) {
                    AppI18n.t("ai.voice.notif_google_title", "鍵盤漫遊 Google 系統語音中")
                } else {
                    AppI18n.t("ai.voice.notif_offline_title", "鍵盤漫遊 離線語音聆聽中")
                },
            )
            .setContentText(
                if (isGoogleSys) {
                    AppI18n.t("ai.voice.notif_google_body", "已由您自主開啟，僅語音交由 Google 系統語音服務")
                } else {
                    AppI18n.t("ai.voice.notif_offline_body", "全程離線降噪＋即時轉譯，零資料上傳")
                },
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
        }.onFailure { t ->
            Log.w(TAG, "tryPromoteMicrophoneFgs failed (google=$isGoogleSys): ${t.javaClass.simpleName}: ${t.message}")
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

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(
                CHANNEL_ID,
                AppI18n.t("ai.voice.notif_channel", "鍵盤漫遊 離線語音"),
                NotificationManager.IMPORTANCE_LOW,
            )
            nm?.createNotificationChannel(ch)
        }
    }
}

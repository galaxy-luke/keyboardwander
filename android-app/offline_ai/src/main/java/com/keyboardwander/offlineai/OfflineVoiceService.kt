package com.keyboardwander.offlineai

import android.Manifest
import android.app.ActivityManager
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
import com.k2fsa.sherpa.onnx.OnlineStream
import com.keyboardwander.ipc.IVoiceCallback
import com.keyboardwander.ipc.IVoiceService
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.OfflineModelRegistry
import com.keyboardwander.ipc.VoiceAudioMeter
import com.keyboardwander.ipc.VoiceContract
import com.keyboardwander.ipc.VoiceErrorClassifier
import com.keyboardwander.ipc.VoicePreRollRingBuffer
import com.keyboardwander.ipc.VoiceTranscriptGuard
import org.json.JSONObject
import java.io.File
import java.util.concurrent.BlockingQueue
import java.util.concurrent.ConcurrentHashMap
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
 *  - [VoiceModelStore]: unified single-resident-engine lifecycle for Silero VAD & 3 offline ASR tiers.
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
        private const val PRE_ROLL_SAMPLES = SAMPLE_RATE / 2
        private const val VAD_PREROLL_LEAD_SAMPLES = (SAMPLE_RATE * 0.50f).toInt()
        private const val VAD_RING_CAPACITY_SAMPLES = SAMPLE_RATE * 18
        private const val PREVIEW_INTERVAL_MS = 450L
        private const val PREVIEW_INTERVAL_WHISPER_MS = 900L
        private const val PREVIEW_INTERVAL_FIRERED_MS = 550L
        private const val MAX_PREVIEW_COOLDOWN_MS = 2_200L
        private const val MAX_PREVIEW_SAMPLES_ZIPFORMER = SAMPLE_RATE * 8
        private const val MAX_PREVIEW_SAMPLES_WHISPER = SAMPLE_RATE * 5
        private const val MAX_PREVIEW_SAMPLES_FIRERED = SAMPLE_RATE * 8
        private const val WHISPER_PREVIEW_SLOW_CUTOFF_MS = 2_000L
        private const val FIRERED_PREVIEW_SLOW_CUTOFF_MS = 2_000L
        private const val MIN_PREVIEW_SAMPLES = (SAMPLE_RATE * 0.20f).toInt()
        private const val MIN_COMMIT_SAMPLES = (SAMPLE_RATE * 0.22f).toInt()
        private const val STREAM_RING_CAPACITY_SAMPLES = SAMPLE_RATE * 10 // 10s ring buffer (~640 KB)
        private const val TWO_PASS_STAGE1_RING_CAPACITY = SAMPLE_RATE * 6 // 6s ring buffer (~384 KB)
        private const val STREAM_BATCH_MIN_SAMPLES = 2_560 // 160ms batch -> ~6 wakes/sec instead of 31/sec
        private const val STREAM_DRAIN_CHUNK_SAMPLES = 4_096 // ~256ms max per decode slice
        private const val STREAM_SILENCE_GATE_HOLD_MS = 1_400L // Keep feeding silence after speech so 0.9s endpoint fires cleanly
        private const val TWO_PASS_MIN_AVAIL_RAM_BYTES = 1_536L * 1024L * 1024L
        private const val TWO_PASS_MIN_AVAIL_RAM_FIRERED_BYTES = 1_792L * 1024L * 1024L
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

        private fun hasAudiblePeakRms(samples: FloatArray, length: Int = samples.size): Boolean {
            val validLen = length.coerceIn(0, samples.size)
            val win = (SAMPLE_RATE * 16 / 1000).coerceAtLeast(1)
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
            return peakSq >= (0.004 * 0.004)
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
        androidPriority = Process.THREAD_PRIORITY_BACKGROUND,
        queue = decodeQueue,
        rejectedHandler = RejectedExecutionHandler { r, _ ->
            (r as? CancellableDecodeTask)?.cancelAndScrub()
        },
    )
    private val streamPreviewQueue = LinkedBlockingQueue<Runnable>()
    private val streamPreviewWorker = namedSingleWorker(
        name = "fk-voice-fast",
        androidPriority = Process.THREAD_PRIORITY_BACKGROUND,
        queue = streamPreviewQueue,
        rejectedHandler = RejectedExecutionHandler { r, _ ->
            (r as? CancellableDecodeTask)?.cancelAndScrub()
        },
    )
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
    @Volatile private var fgsPromoteLatch: CountDownLatch? = null

    private fun hasEnoughRamForTwoPass(engineMode: Int): Boolean = runCatching {
        val am = getSystemService(ACTIVITY_SERVICE) as? ActivityManager ?: return@runCatching false
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val minAvail = if (engineMode == KeyboardWanderPrefs.VOICE_FIRERED_CTC) {
            TWO_PASS_MIN_AVAIL_RAM_FIRERED_BYTES
        } else {
            TWO_PASS_MIN_AVAIL_RAM_BYTES
        }
        !mi.lowMemory && mi.availMem >= minAvail
    }.getOrDefault(false)

    private fun persistVoiceDiagSnapshot(
        engineMode: Int,
        errorCode: String,
        diagSummary: String,
        twoPassActive: Boolean = false,
    ) {
        runCatching {
            val mi = Debug.MemoryInfo()
            Debug.getMemoryInfo(mi)
            val diagJson = JSONObject().apply {
                put("engine_mode", engineMode)
                put("two_pass", twoPassActive)
                put("error_code", errorCode)
                put("diag", diagSummary)
                put("errors", errorCount)
                put("ttft_ms", modelStore.lastTtftMs)
                put("rtf_x100", modelStore.lastRtfX100)
                put("mem_pss_kb", mi.totalPss)
                put("mem_dirty_kb", mi.totalPrivateDirty)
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
        for (r in streamPreviewQueue) {
            if (r is CancellableDecodeTask && r.sessionNonce <= maxNonce) {
                if (streamPreviewQueue.remove(r)) {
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
                    if (engineMode == KeyboardWanderPrefs.VOICE_STREAMING_ZH) {
                        val prefs = KeyboardWanderPrefs.load(this@OfflineVoiceService)
                        val keepOffline = prefs.voiceStreamingFastPreviewEnabled &&
                            prefs.voiceEngineMode != KeyboardWanderPrefs.VOICE_STREAMING_ZH &&
                            hasEnoughRamForTwoPass(prefs.voiceEngineMode)
                        modelStore.ensureOnlineRecognizer(
                            engineMode,
                            modelDir,
                            keepOfflineCoResident = keepOffline,
                            isCancelled = cancelled,
                        )
                    } else {
                        val prefs = KeyboardWanderPrefs.load(this@OfflineVoiceService)
                        val keepOnline = prefs.voiceStreamingFastPreviewEnabled &&
                            OfflineModelRegistry.isStreamingZhReady(this@OfflineVoiceService) &&
                            hasEnoughRamForTwoPass(engineMode)
                        modelStore.ensureOfflineRecognizer(
                            engineMode,
                            modelDir,
                            keepOnlineCoResident = keepOnline,
                            isCancelled = cancelled,
                        )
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
            val modelDir = if (!useGoogleSystem) OfflineModelRegistry.resolveDirForEngine(this@OfflineVoiceService, engineMode) else null
            if (!useGoogleSystem && modelDir == null) {
                errorCount++
                val missingMsg = "${OfflineModelRegistry.engineDisplayName(engineMode)} 未安裝"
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
                            if (activeNonce.get() == sessionNonce) {
                                activeNonce.set(0L)
                                activeEngineModeHint = 0
                            }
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
                    val promoted = runCatching { waitForTrampolineLatch.await(350L, TimeUnit.MILLISECONDS) }.getOrDefault(false)
                    if (isSessionKilled(sessionNonce) || activeNonce.get() != sessionNonce) return@execute
                    if (!promoted) {
                        // Retry direct FGS promotion in case BAL dropped the translucent trampoline.
                        tryPromoteMicrophoneFgs()
                    }
                }
                when {
                    useGoogleSystem -> googleSpeechBridge.startSession(sessionNonce, convertToTaiwanTrad, timeoutMs, callback)
                    modelDir != null && engineMode == KeyboardWanderPrefs.VOICE_STREAMING_ZH ->
                        runStreamingContinuousSession(sessionNonce, engineMode, modelDir, timeoutMs, vadThresh, callback)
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
            val whisperSmallReady = OfflineModelRegistry.isWhisperSmallReady(this@OfflineVoiceService)
            val fireRedCtcReady = OfflineModelRegistry.isFireRedCtcReady(this@OfflineVoiceService)
            val streamingZhReady = OfflineModelRegistry.isStreamingZhReady(this@OfflineVoiceService)
            val vadLoaded = modelStore.isVadLoaded()
            return JSONObject().apply {
                put("protocol", VoiceContract.PROTOCOL_VERSION)
                put("zipformer_ctc_ready", zipformerCtcReady)
                put("whisper_small_ready", whisperSmallReady)
                put("firered_ctc_ready", fireRedCtcReady)
                put("streaming_zh_ready", streamingZhReady)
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
        runCatching { captureWorker.awaitTermination(800L, TimeUnit.MILLISECONDS) }
        stopSignalWorker.shutdown()
        runCatching { stopSignalWorker.awaitTermination(300L, TimeUnit.MILLISECONDS) }
        modelLoader.shutdown()
        runCatching { modelLoader.awaitTermination(600L, TimeUnit.MILLISECONDS) }
        streamPreviewWorker.shutdown()
        runCatching { streamPreviewWorker.awaitTermination(500L, TimeUnit.MILLISECONDS) }
        decodeWorker.shutdown()
        runCatching { decodeWorker.awaitTermination(800L, TimeUnit.MILLISECONDS) }
        if (::modelStore.isInitialized) {
            modelStore.releaseAll()
        }
        super.onDestroy()
    }

    private fun runStreamingContinuousSession(
        sessionNonce: Long,
        engineMode: Int,
        modelDir: File,
        silenceTimeoutMs: Long,
        vadThreshold: Float,
        callback: IVoiceCallback,
    ) {
        val streamRingLock = Any()
        val pendingRing = FloatArray(STREAM_RING_CAPACITY_SAMPLES)
        val silencePreRoll = VoicePreRollRingBuffer(PRE_ROLL_SAMPLES)
        var ringHead = 0
        var ringTail = 0
        var ringCount = 0
        val chunkShorts = ShortArray(VAD_WINDOW)
        val chunkFloats = FloatArray(VAD_WINDOW)
        var timedOut = false
        var tailTaskEnqueued = false
        val asrReady = AtomicBoolean(false)
        val modelFailed = AtomicBoolean(false)
        val modelErrorEmitted = AtomicBoolean(false)
        val modelFailCode = AtomicInteger(VoiceContract.ERR_MODEL_MISSING)
        val modelFailDetail = AtomicReference<String?>(null)
        val vadReady = AtomicBoolean(false)
        val decodeErrorEmitted = AtomicBoolean(false)
        val drainScheduled = AtomicBoolean(false)
        val streamHasActivePartial = AtomicBoolean(false)
        val interruptSeq = AtomicInteger(0)
        val handledInterruptSeq = AtomicInteger(0)
        val revCounter = AtomicInteger(0)
        val epochSpeechStartMs = AtomicLong(0L)
        val totalDecodeMs = AtomicLong(0L)
        val totalAudioMs = AtomicLong(0L)
        val streamRef = AtomicReference<OnlineStream?>(null)
        // Owned exclusively by decodeWorker once assigned.
        var lastEmittedText = ""
        var emittedPartialInEpoch = false
        var activeEpoch = utteranceEpoch.get()
        var firstSpeechTtftRecorded = false

        fun pushPcmToRing(src: FloatArray, len: Int) {
            synchronized(streamRingLock) {
                var off = 0
                var remaining = len
                while (remaining > 0) {
                    if (ringCount == pendingRing.size) {
                        // Drop oldest frame only if decodeWorker stalls far behind real-time.
                        ringHead = (ringHead + 1) % pendingRing.size
                        ringCount--
                    }
                    val spaceAtEnd = pendingRing.size - ringTail
                    val writable = minOf(remaining, spaceAtEnd, pendingRing.size - ringCount)
                    System.arraycopy(src, off, pendingRing, ringTail, writable)
                    ringTail = (ringTail + writable) % pendingRing.size
                    ringCount += writable
                    off += writable
                    remaining -= writable
                }
            }
        }

        fun popPcmFromRing(maxSamples: Int): FloatArray? = synchronized(streamRingLock) {
            if (ringCount == 0) return@synchronized null
            val take = minOf(ringCount, maxSamples)
            val out = FloatArray(take)
            var copied = 0
            while (copied < take) {
                val contig = minOf(take - copied, pendingRing.size - ringHead)
                System.arraycopy(pendingRing, ringHead, out, copied, contig)
                // Scrub popped samples immediately (zero retention).
                java.util.Arrays.fill(pendingRing, ringHead, ringHead + contig, 0f)
                ringHead = (ringHead + contig) % pendingRing.size
                copied += contig
            }
            ringCount -= take
            out
        }

        fun clearRingLocked() {
            NativePcmWipe.scrub(pendingRing)
            ringHead = 0
            ringTail = 0
            ringCount = 0
        }

        fun hasRingSamples(): Boolean = synchronized(streamRingLock) { ringCount > 0 }
        fun ringSampleCount(): Int = synchronized(streamRingLock) { ringCount }

        fun releaseStreamOnWorker() {
            val s = streamRef.getAndSet(null) ?: return
            runCatching { s.release() }
        }

        fun resetLocalUtteranceState(bumpEpoch: Boolean) {
            lastEmittedText = ""
            emittedPartialInEpoch = false
            streamHasActivePartial.set(false)
            firstSpeechTtftRecorded = false
            epochSpeechStartMs.set(0L)
            if (bumpEpoch) {
                activeEpoch = utteranceEpoch.getAndIncrement()
            }
        }

        fun ensureStreamOnWorker(): OnlineStream? {
            streamRef.get()?.let { return it }
            val created = modelStore.createOnlineStream(engineMode) ?: return null
            streamRef.set(created)
            return created
        }

        fun processOnlineChunkOnWorker(chunk: FloatArray?, finishStream: Boolean) {
            val stream = ensureStreamOnWorker() ?: return
            val res = modelStore.feedAndDecodeOnline(
                stream = stream,
                samples = chunk ?: FloatArray(0),
                engineMode = engineMode,
                finishStream = finishStream,
            ) ?: return
            if (chunk != null && chunk.isNotEmpty()) {
                val dMs = totalDecodeMs.addAndGet(res.decodeMs)
                val aMs = totalAudioMs.addAndGet((chunk.size * 1000L) / SAMPLE_RATE)
                if (aMs > 0L) {
                    modelStore.updateStreamingMetrics(rtfX100 = ((dMs * 100L) / aMs).toInt())
                }
            }
            val text = res.text
            if (res.isEndpoint) {
                if (text.isNotEmpty()) {
                    if (!firstSpeechTtftRecorded) {
                        val t0 = epochSpeechStartMs.get()
                        if (t0 > 0L) {
                            modelStore.updateStreamingMetrics(
                                ttftMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L),
                            )
                            firstSpeechTtftRecorded = true
                        }
                    }
                    lastErrorCode = ""
                    lastErrorDiag = ""
                    persistVoiceDiagSnapshot(engineMode, "", "")
                    if (isSessionStillDeliverable(sessionNonce)) {
                        runCatching {
                            callback.onTranscript(
                                sessionNonce, activeEpoch, 999, VoiceContract.PHASE_FINAL_REPLACE,
                                engineMode, text, modelStore.lastTtftMs,
                            )
                        }
                    }
                    resetLocalUtteranceState(bumpEpoch = true)
                } else if (emittedPartialInEpoch) {
                    if (isSessionStillDeliverable(sessionNonce)) {
                        runCatching {
                            callback.onTranscript(
                                sessionNonce, activeEpoch, 999, VoiceContract.PHASE_FINAL_REPLACE,
                                engineMode, "", modelStore.lastTtftMs,
                            )
                        }
                    }
                    resetLocalUtteranceState(bumpEpoch = true)
                } else {
                    resetLocalUtteranceState(bumpEpoch = false)
                }
                return
            }

            if (finishStream) {
                if (text.isNotEmpty() || emittedPartialInEpoch) {
                    lastErrorCode = ""
                    lastErrorDiag = ""
                    persistVoiceDiagSnapshot(engineMode, "", "")
                    if (isSessionStillDeliverable(sessionNonce)) {
                        runCatching {
                            callback.onTranscript(
                                sessionNonce, activeEpoch, 999, VoiceContract.PHASE_FINAL_REPLACE,
                                engineMode, text, modelStore.lastTtftMs,
                            )
                        }
                    }
                }
                resetLocalUtteranceState(bumpEpoch = true)
                return
            }

            if (text.isNotEmpty() && text != lastEmittedText &&
                isSessionStillDeliverable(sessionNonce) && recording.get()
            ) {
                if (!firstSpeechTtftRecorded) {
                    val t0 = epochSpeechStartMs.get()
                    if (t0 > 0L) {
                        modelStore.updateStreamingMetrics(
                            ttftMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L),
                        )
                        firstSpeechTtftRecorded = true
                    }
                }
                lastEmittedText = text
                emittedPartialInEpoch = true
                streamHasActivePartial.set(true)
                val rev = revCounter.incrementAndGet()
                runCatching {
                    callback.onTranscript(
                        sessionNonce, activeEpoch, rev, VoiceContract.PHASE_PARTIAL,
                        engineMode, text, modelStore.lastTtftMs,
                    )
                }
            }
        }

        fun scheduleDrainIfReady() {
            if (!asrReady.get() || modelFailed.get() || decodeErrorEmitted.get() ||
                finishRequested.get() || decodeWorker.isShutdown
            ) return
            if (!drainScheduled.compareAndSet(false, true)) return
            decodeWorker.execute(
                CancellableDecodeTask(
                    sessionNonce = sessionNonce,
                    isTail = false,
                    isPreview = false,
                    onRun = {
                        try {
                            if (isSessionKilled(sessionNonce) || activeNonce.get() != sessionNonce || modelFailed.get()) {
                                return@CancellableDecodeTask
                            }
                            val curInt = interruptSeq.get()
                            if (handledInterruptSeq.getAndSet(curInt) != curInt) {
                                synchronized(streamRingLock) { clearRingLocked() }
                                streamRef.get()?.let { modelStore.resetOnlineStream(it) }
                                activeEpoch = utteranceEpoch.get()
                                lastEmittedText = ""
                                emittedPartialInEpoch = false
                                streamHasActivePartial.set(false)
                                firstSpeechTtftRecorded = false
                                epochSpeechStartMs.set(0L)
                                totalDecodeMs.set(0L)
                                totalAudioMs.set(0L)
                                return@CancellableDecodeTask
                            }
                            val chunk = popPcmFromRing(STREAM_DRAIN_CHUNK_SAMPLES) ?: return@CancellableDecodeTask
                            try {
                                processOnlineChunkOnWorker(chunk, finishStream = false)
                            } finally {
                                NativePcmWipe.scrub(chunk)
                            }
                        } catch (t: Throwable) {
                            decodeErrorEmitted.set(true)
                            Log.e(TAG, "Streaming decode failed: ${t.javaClass.simpleName}: ${t.message}", t)
                            val classified = recordVoiceFailure(t, engineMode, stage = "stream")
                            if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                                runCatching {
                                    callback.onError(sessionNonce, VoiceContract.ERR_ENGINE_ERR, classified.userMessage)
                                }
                            }
                        } finally {
                            drainScheduled.set(false)
                            if (!decodeErrorEmitted.get() && !finishRequested.get() &&
                                !isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce &&
                                ringSampleCount() >= STREAM_BATCH_MIN_SAMPLES
                            ) {
                                scheduleDrainIfReady()
                            }
                        }
                    },
                    onCancel = {
                        drainScheduled.set(false)
                    },
                ),
            )
        }

        val alreadyLoaded = modelStore.isOnlineLoadedFor(engineMode) && modelStore.isVadLoadedFor(vadThreshold)
        val modelLoadLatch = CountDownLatch(if (alreadyLoaded) 0 else 1)

        try {
            if (alreadyLoaded) {
                vadReady.set(modelStore.ensureSileroVad(vadThreshold, isCancelled = { isSessionKilled(sessionNonce) }))
                asrReady.set(true)
                runCatching { decodeWorker.execute { persistVoiceDiagSnapshot(engineMode, "", "") } }
            } else if (modelLoader.isShutdown) {
                asrReady.set(true)
                modelLoadLatch.countDown()
            } else {
                modelLoader.execute {
                    try {
                        val cancelled = { isSessionKilled(sessionNonce) }
                        vadReady.set(modelStore.ensureSileroVad(vadThreshold, isCancelled = cancelled))
                        if (cancelled()) return@execute
                        val ok = modelStore.ensureOnlineRecognizer(
                            engineMode = engineMode,
                            modelDir = modelDir,
                            isCancelled = cancelled,
                        )
                        if (ok) {
                            persistVoiceDiagSnapshot(engineMode, "", "")
                        } else if (!cancelled()) {
                            modelFailCode.set(VoiceContract.ERR_MODEL_MISSING)
                            modelFailDetail.set("串流語音模型檔案缺失")
                            modelFailed.set(true)
                        }
                    } catch (t: Throwable) {
                        Log.e(TAG, "Streaming ASR/VAD model load exception: ${t.javaClass.simpleName}: ${t.message}", t)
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
            var hasAudioActivity = false
            var streamingIdleQuiet = true

            while (recording.get() && !finishRequested.get() && !decodeErrorEmitted.get() &&
                activeNonce.get() == sessionNonce && !isSessionKilled(sessionNonce)
            ) {
                if (modelFailed.get()) {
                    if (!isSessionKilled(sessionNonce) && modelErrorEmitted.compareAndSet(false, true)) {
                        val code = modelFailCode.get()
                        if (code == VoiceContract.ERR_MODEL_MISSING) errorCount++
                        val detail = modelFailDetail.get() ?: "模型載入失敗"
                        runCatching { callback.onError(sessionNonce, code, detail) }
                    }
                    return
                }
                if (interruptRequested.compareAndSet(true, false)) {
                    synchronized(streamRingLock) { clearRingLocked() }
                    silencePreRoll.reset { NativePcmWipe.scrub(it) }
                    streamingIdleQuiet = true
                    interruptSeq.incrementAndGet()
                    hasAudioActivity = false
                    epochSpeechStartMs.set(0L)
                    modelStore.resetVad()
                    scheduleDrainIfReady()
                }

                val read = rec.read(chunkShorts, 0, chunkShorts.size)
                if (read < 0) {
                    if (recording.get() && !finishRequested.get() && activeNonce.get() == sessionNonce &&
                        !isSessionKilled(sessionNonce)
                    ) {
                        errorCount++
                        runCatching {
                            callback.onError(sessionNonce, VoiceContract.ERR_ENGINE_ERR, "麥克風讀取異常 ($read)")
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
                val isVadReady = vadReady.get() && modelStore.isVadLoaded()
                var vadDetected = false
                if (isVadReady) {
                    val shortFrame = if (read == VAD_WINDOW) null else chunkFloats.copyOf(read)
                    val frame = shortFrame ?: chunkFloats
                    try {
                        vadDetected = modelStore.acceptVadWaveform(frame)
                    } finally {
                        if (shortFrame != null) NativePcmWipe.scrub(shortFrame)
                    }
                }

                val speechDetected = VoiceAudioMeter.isPcmSpeechActive(rms, vadReady = isVadReady, vadDetected = vadDetected)
                if (speechDetected) {
                    lastHumanSpeechMs = now
                    hasAudioActivity = true
                    epochSpeechStartMs.compareAndSet(0L, now)
                } else if (rms.isFinite() && rms > 0f &&
                    rms <= if (isVadReady) VoiceAudioMeter.PCM_SOFT_CEILING_RMS else VoiceAudioMeter.PCM_NOISE_FLOOR_RMS
                ) {
                    ambientRms = (ambientRms * 0.96f + rms * 0.04f).coerceIn(0.004f, 0.020f)
                }
                val effectiveLevel = if (speechDetected) {
                    maxOf(VoiceAudioMeter.computeAdaptivePcmLevel(rms, ambientRms), 38)
                } else {
                    VoiceAudioMeter.computeAdaptivePcmLevel(rms, ambientRms)
                }

                // Power optimization: skip ONNX inference during pure idle silence (keep 500ms pre-roll),
                // and batch active speech in ~160ms chunks (~6 wakes/sec instead of 31/sec).
                if (speechDetected) {
                    if (streamingIdleQuiet) {
                        streamingIdleQuiet = false
                        val lead = silencePreRoll.copyTailSamples(PRE_ROLL_SAMPLES)
                        try {
                            if (lead.isNotEmpty()) pushPcmToRing(lead, lead.size)
                        } finally {
                            NativePcmWipe.scrub(lead)
                        }
                        silencePreRoll.reset { NativePcmWipe.scrub(it) }
                    }
                    pushPcmToRing(chunkFloats, read)
                } else if (!streamingIdleQuiet) {
                    if (streamHasActivePartial.get() || (now - lastHumanSpeechMs) < STREAM_SILENCE_GATE_HOLD_MS) {
                        pushPcmToRing(chunkFloats, read)
                    } else {
                        streamingIdleQuiet = true
                        silencePreRoll.append(chunkFloats, 0, read)
                    }
                } else {
                    silencePreRoll.append(chunkFloats, 0, read)
                }
                if (ringSampleCount() >= STREAM_BATCH_MIN_SAMPLES) {
                    scheduleDrainIfReady()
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

            if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce && !modelFailed.get() &&
                !decodeErrorEmitted.get() && !decodeWorker.isShutdown
            ) {
                if (hasAudioActivity || hasRingSamples()) {
                    runCatching { callback.onStateChanged(sessionNonce, VoiceContract.STATE_TRANSCRIBING) }
                }
                tailTaskEnqueued = true
                enqueueDecodeTask(
                    CancellableDecodeTask(
                        sessionNonce = sessionNonce,
                        isTail = true,
                        isPreview = false,
                        onRun = {
                            var tailFailed = false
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
                                        val detail = modelFailDetail.get() ?: "模型載入失敗"
                                        runCatching { callback.onError(sessionNonce, code, detail) }
                                    }
                                    return@CancellableDecodeTask
                                }
                                val ok = modelStore.ensureOnlineRecognizer(
                                    engineMode,
                                    modelDir,
                                    isCancelled = { isSessionKilled(sessionNonce) || modelFailed.get() },
                                )
                                if (!ok) {
                                    if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce && !modelFailed.get()) {
                                        tailFailed = true
                                        decodeErrorEmitted.set(true)
                                        errorCount++
                                        runCatching { callback.onError(sessionNonce, VoiceContract.ERR_MODEL_MISSING, "串流語音模型檔案缺失") }
                                    }
                                    return@CancellableDecodeTask
                                }
                                while (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                                    val chunk = popPcmFromRing(STREAM_DRAIN_CHUNK_SAMPLES) ?: break
                                    try {
                                        processOnlineChunkOnWorker(chunk, finishStream = false)
                                    } finally {
                                        NativePcmWipe.scrub(chunk)
                                    }
                                }
                                if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce &&
                                    (hasAudioActivity || emittedPartialInEpoch || streamRef.get() != null)
                                ) {
                                    processOnlineChunkOnWorker(null, finishStream = true)
                                }
                            } catch (t: Throwable) {
                                tailFailed = true
                                decodeErrorEmitted.set(true)
                                Log.e(TAG, "Streaming tail failed: ${t.javaClass.simpleName}: ${t.message}", t)
                                val classified = recordVoiceFailure(t, engineMode, stage = "tail")
                                if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce) {
                                    runCatching {
                                        callback.onError(sessionNonce, VoiceContract.ERR_ENGINE_ERR, classified.userMessage)
                                    }
                                }
                            } finally {
                                releaseStreamOnWorker()
                                synchronized(streamRingLock) { clearRingLocked() }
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
                            releaseStreamOnWorker()
                            synchronized(streamRingLock) { clearRingLocked() }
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
            if (!tailTaskEnqueued) {
                if (!decodeWorker.isShutdown) {
                    runCatching { decodeWorker.execute { releaseStreamOnWorker() } }
                } else {
                    releaseStreamOnWorker()
                }
                synchronized(streamRingLock) { clearRingLocked() }
            }
            silencePreRoll.reset { NativePcmWipe.scrub(it) }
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

    private fun runOfflineContinuousSession(
        sessionNonce: Long,
        engineMode: Int,
        modelDir: File,
        silenceTimeoutMs: Long,
        vadThreshold: Float,
        callback: IVoiceCallback,
    ) {
        val previewIntervalMs = when (engineMode) {
            KeyboardWanderPrefs.VOICE_WHISPER_SMALL -> PREVIEW_INTERVAL_WHISPER_MS
            KeyboardWanderPrefs.VOICE_FIRERED_CTC -> PREVIEW_INTERVAL_FIRERED_MS
            else -> PREVIEW_INTERVAL_MS
        }
        val maxPreviewSamples = when (engineMode) {
            KeyboardWanderPrefs.VOICE_WHISPER_SMALL -> MAX_PREVIEW_SAMPLES_WHISPER
            KeyboardWanderPrefs.VOICE_FIRERED_CTC -> MAX_PREVIEW_SAMPLES_FIRERED
            else -> MAX_PREVIEW_SAMPLES_ZIPFORMER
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
        var previewDisabledForSession = false
        var enqueuedCommit = false

        // Two-Pass Fast Display (Option A): when user runs a heavy offline engine (Zipformer-CTC /
        // Whisper-small / FireRedASR2-CTC) with the 25MB Streaming pack installed and safe RAM headroom,
        // Stage-1 Streaming renders instant word-by-word grey drafts while Stage-2 runs ONCE per pause
        // (eliminating quadratic O(N^2) heavy periodic previews with ZERO Stage-1 interference).
        val prefsSnap = KeyboardWanderPrefs.load(this)
        val streamingDir = if (prefsSnap.voiceStreamingFastPreviewEnabled) {
            OfflineModelRegistry.resolveStreamingZhDir(this)
        } else {
            null
        }
        val twoPassEnabled = streamingDir != null && hasEnoughRamForTwoPass(engineMode)
        val stage1RingLock = Any()
        val stage1Ring = if (twoPassEnabled) FloatArray(TWO_PASS_STAGE1_RING_CAPACITY) else null
        val stage1PreRoll = if (twoPassEnabled) VoicePreRollRingBuffer(PRE_ROLL_SAMPLES) else null
        var stage1RingHead = 0
        var stage1RingTail = 0
        var stage1RingCount = 0
        val fastPreviewReady = AtomicBoolean(false)
        val fastPreviewFailed = AtomicBoolean(false)
        val stage1DrainScheduled = AtomicBoolean(false)
        val stage1ResetSeq = AtomicInteger(0)
        val stage1HandledResetSeq = AtomicInteger(0)
        val stage1StreamRef = AtomicReference<OnlineStream?>(null)
        val stage1DraftByEpoch = ConcurrentHashMap<Int, String>()
        val stage1EpochSpeechStartMs = AtomicLong(0L)
        val stage1RevCounter = AtomicInteger(0)
        // Owned strictly by streamPreviewWorker
        var stage1LastEmittedText = ""
        var stage1FirstTtftRecorded = false

        fun useStage1FastPreview(): Boolean = twoPassEnabled && !fastPreviewFailed.get()

        fun pushStage1Pcm(src: FloatArray, len: Int) {
            val ring = stage1Ring ?: return
            synchronized(stage1RingLock) {
                var off = 0
                var remaining = len
                while (remaining > 0) {
                    if (stage1RingCount == ring.size) {
                        stage1RingHead = (stage1RingHead + 1) % ring.size
                        stage1RingCount--
                    }
                    val spaceAtEnd = ring.size - stage1RingTail
                    val writable = minOf(remaining, spaceAtEnd, ring.size - stage1RingCount)
                    System.arraycopy(src, off, ring, stage1RingTail, writable)
                    stage1RingTail = (stage1RingTail + writable) % ring.size
                    stage1RingCount += writable
                    off += writable
                    remaining -= writable
                }
            }
        }

        fun popStage1PcmWithSeq(): Triple<FloatArray, Int, Int>? {
            val ring = stage1Ring ?: return null
            return synchronized(stage1RingLock) {
                if (stage1RingCount == 0) return@synchronized null
                val take = minOf(stage1RingCount, STREAM_DRAIN_CHUNK_SAMPLES)
                val out = FloatArray(take)
                var copied = 0
                while (copied < take) {
                    val contig = minOf(take - copied, ring.size - stage1RingHead)
                    System.arraycopy(ring, stage1RingHead, out, copied, contig)
                    java.util.Arrays.fill(ring, stage1RingHead, stage1RingHead + contig, 0f)
                    stage1RingHead = (stage1RingHead + contig) % ring.size
                    copied += contig
                }
                stage1RingCount -= take
                Triple(out, stage1ResetSeq.get(), utteranceEpoch.get())
            }
        }

        fun clearStage1RingLocked() {
            stage1Ring?.let { NativePcmWipe.scrub(it) }
            stage1RingHead = 0
            stage1RingTail = 0
            stage1RingCount = 0
        }

        fun stage1RingSampleCount(): Int = synchronized(stage1RingLock) { stage1RingCount }

        fun releaseStage1StreamOnWorker() {
            val s = stage1StreamRef.getAndSet(null) ?: return
            runCatching { s.release() }
        }

        fun resetStage1ForNextUtterance() {
            if (!twoPassEnabled) return
            synchronized(stage1RingLock) {
                clearStage1RingLocked()
                stage1ResetSeq.incrementAndGet()
            }
            stage1PreRoll?.reset { NativePcmWipe.scrub(it) }
            stage1EpochSpeechStartMs.set(0L)
        }

        fun scheduleStage1Drain() {
            if (!useStage1FastPreview() || !fastPreviewReady.get() || modelFailed.get() ||
                decodeErrorEmitted.get() || finishRequested.get() || streamPreviewWorker.isShutdown
            ) return
            if (!stage1DrainScheduled.compareAndSet(false, true)) return
            streamPreviewWorker.execute(
                CancellableDecodeTask(
                    sessionNonce = sessionNonce,
                    isTail = false,
                    isPreview = true,
                    onRun = {
                        try {
                            if (isSessionKilled(sessionNonce) || activeNonce.get() != sessionNonce ||
                                !useStage1FastPreview() || finishRequested.get()
                            ) {
                                return@CancellableDecodeTask
                            }
                            val curReset = stage1ResetSeq.get()
                            if (stage1HandledResetSeq.getAndSet(curReset) != curReset) {
                                stage1StreamRef.get()?.let { modelStore.resetOnlineStream(it) }
                                stage1LastEmittedText = ""
                                stage1FirstTtftRecorded = false
                            }
                            val popped = popStage1PcmWithSeq() ?: return@CancellableDecodeTask
                            val chunk = popped.first
                            val seqSnap = popped.second
                            val epochSnap = popped.third
                            try {
                                if (stage1ResetSeq.get() != seqSnap || utteranceEpoch.get() != epochSnap) {
                                    return@CancellableDecodeTask
                                }
                                val stream = stage1StreamRef.get() ?: run {
                                    val created = modelStore.createOnlineStream(KeyboardWanderPrefs.VOICE_STREAMING_ZH)
                                        ?: return@CancellableDecodeTask
                                    stage1StreamRef.set(created)
                                    created
                                }
                                val res = modelStore.feedAndDecodeOnline(
                                    stream = stream,
                                    samples = chunk,
                                    engineMode = KeyboardWanderPrefs.VOICE_STREAMING_ZH,
                                    finishStream = false,
                                    checkEndpoint = false,
                                ) ?: return@CancellableDecodeTask
                                val text = res.text
                                if (text.isNotEmpty() && text != stage1LastEmittedText &&
                                    stage1ResetSeq.get() == seqSnap &&
                                    utteranceEpoch.get() == epochSnap &&
                                    recording.get() && !finishRequested.get() &&
                                    isSessionStillDeliverable(sessionNonce)
                                ) {
                                    val ttftMs = if (!stage1FirstTtftRecorded) {
                                        stage1FirstTtftRecorded = true
                                        val t0 = stage1EpochSpeechStartMs.get()
                                        if (t0 > 0L) (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L) else 0L
                                    } else {
                                        0L
                                    }
                                    stage1LastEmittedText = text
                                    stage1DraftByEpoch[epochSnap] = text
                                    previewEmittedEpoch.set(epochSnap)
                                    val rev = stage1RevCounter.incrementAndGet()
                                    runCatching {
                                        callback.onTranscript(
                                            sessionNonce,
                                            epochSnap,
                                            rev,
                                            VoiceContract.PHASE_PARTIAL,
                                            KeyboardWanderPrefs.VOICE_STREAMING_ZH,
                                            text,
                                            ttftMs,
                                        )
                                    }
                                }
                            } finally {
                                NativePcmWipe.scrub(chunk)
                            }
                        } catch (t: Throwable) {
                            // Gracefully degrade Stage-1 failure to single-engine heavy mode without aborting session.
                            fastPreviewFailed.set(true)
                            releaseStage1StreamOnWorker()
                            synchronized(stage1RingLock) { clearStage1RingLocked() }
                            modelStore.releaseOnlineRecognizer()
                            Log.w(TAG, "Two-Pass Stage-1 preview degraded to single-engine: ${t.javaClass.simpleName}: ${t.message}")
                        } finally {
                            stage1DrainScheduled.set(false)
                            if (useStage1FastPreview() && !finishRequested.get() &&
                                !isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce &&
                                stage1RingSampleCount() >= STREAM_BATCH_MIN_SAMPLES
                            ) {
                                scheduleStage1Drain()
                            }
                        }
                    },
                    onCancel = {
                        stage1DrainScheduled.set(false)
                    },
                ),
            )
        }

        val alreadyLoaded = modelStore.isOfflineLoadedFor(engineMode) &&
            modelStore.isVadLoadedFor(vadThreshold) &&
            (!twoPassEnabled || modelStore.isOnlineLoadedFor(KeyboardWanderPrefs.VOICE_STREAMING_ZH))
        val modelLoadLatch = CountDownLatch(if (alreadyLoaded) 0 else 1)

        try {
            if (alreadyLoaded) {
                vadReady.set(modelStore.ensureSileroVad(vadThreshold, isCancelled = { isSessionKilled(sessionNonce) }))
                fastPreviewReady.set(twoPassEnabled)
                asrReady.set(true)
                runCatching {
                    decodeWorker.execute {
                        persistVoiceDiagSnapshot(engineMode, "", "", twoPassActive = twoPassEnabled)
                    }
                }
            } else if (modelLoader.isShutdown) {
                asrReady.set(true)
                modelLoadLatch.countDown()
            } else {
                modelLoader.execute {
                    try {
                        val cancelled = { isSessionKilled(sessionNonce) }
                        // 1. Load lightweight Silero VAD (~1.8 MB, ~30 ms) FIRST so speech onset is tracked immediately.
                        vadReady.set(modelStore.ensureSileroVad(vadThreshold, isCancelled = cancelled))
                        if (cancelled()) return@execute
                        // 2. In Two-Pass mode, load 25 MB Streaming Stage-1 (~150-200 ms) BEFORE the heavy
                        //    350-740 MB Stage-2 recognizer so fast live display starts with near-zero cold-start lag!
                        val sDir = if (twoPassEnabled) streamingDir else null
                        if (sDir != null) {
                            val fastOk = runCatching {
                                modelStore.ensureOnlineRecognizer(
                                    engineMode = KeyboardWanderPrefs.VOICE_STREAMING_ZH,
                                    modelDir = sDir,
                                    keepOfflineCoResident = true,
                                    isCancelled = cancelled,
                                )
                            }.onFailure { t ->
                                Log.w(TAG, "Two-Pass Stage-1 load failed (degrading cleanly): ${t.javaClass.simpleName}: ${t.message}")
                            }.getOrDefault(false)
                            if (fastOk) {
                                fastPreviewReady.set(true)
                            } else if (!cancelled()) {
                                fastPreviewFailed.set(true)
                            }
                        }
                        if (cancelled()) return@execute
                        val keepOnline = useStage1FastPreview()
                        val ok = modelStore.ensureOfflineRecognizer(
                            engineMode = engineMode,
                            modelDir = modelDir,
                            keepOnlineCoResident = keepOnline,
                            isCancelled = cancelled,
                        )
                        if (ok) {
                            persistVoiceDiagSnapshot(engineMode, "", "", twoPassActive = keepOnline)
                        } else if (!cancelled()) {
                            modelFailCode.set(VoiceContract.ERR_MODEL_MISSING)
                            modelFailDetail.set("離線語音模型檔案缺失")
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
            var stage1UtteranceActive = false

            while (recording.get() && !finishRequested.get() && !decodeErrorEmitted.get() &&
                activeNonce.get() == sessionNonce && !isSessionKilled(sessionNonce)
            ) {
                if (modelFailed.get()) {
                    if (!isSessionKilled(sessionNonce) && modelErrorEmitted.compareAndSet(false, true)) {
                        val code = modelFailCode.get()
                        if (code == VoiceContract.ERR_MODEL_MISSING) errorCount++
                        val detail = modelFailDetail.get() ?: "模型載入失敗"
                        runCatching { callback.onError(sessionNonce, code, detail) }
                    }
                    return
                }
                if (interruptRequested.compareAndSet(true, false)) {
                    NativePcmWipe.scrub(liveBuf, liveLen)
                    liveLen = 0
                    hasAudioActivity = false
                    stage1UtteranceActive = false
                    stage1DraftByEpoch.clear()
                    resetStage1ForNextUtterance()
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
                            callback.onError(sessionNonce, VoiceContract.ERR_ENGINE_ERR, "麥克風讀取異常 ($read)")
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

                // Stage-1 Fast Display path (Two-Pass): feed speech-gated audio to 25MB Streaming Zipformer
                // in 160ms batches and completely skip quadratic O(N^2) heavy periodic previews!
                val stage1ActiveNow = useStage1FastPreview()
                if (stage1ActiveNow) {
                    if (speechDetected) {
                        if (!stage1UtteranceActive) {
                            stage1UtteranceActive = true
                            stage1EpochSpeechStartMs.compareAndSet(0L, now)
                            val lead = stage1PreRoll?.copyTailSamples(PRE_ROLL_SAMPLES)
                            if (lead != null) {
                                try {
                                    if (lead.isNotEmpty()) pushStage1Pcm(lead, lead.size)
                                } finally {
                                    NativePcmWipe.scrub(lead)
                                }
                            }
                            stage1PreRoll?.reset { NativePcmWipe.scrub(it) }
                        }
                        pushStage1Pcm(chunkFloats, read)
                    } else if (stage1UtteranceActive) {
                        // Silero VAD pops within ~480ms of silence; if >1s passed with no VAD segment
                        // (e.g. brief cough/click), return to 0-CPU silence pre-roll immediately.
                        if (now - lastHumanSpeechMs < 1_000L) {
                            pushStage1Pcm(chunkFloats, read)
                        } else {
                            stage1UtteranceActive = false
                            stage1PreRoll?.append(chunkFloats, 0, read)
                        }
                    } else {
                        stage1PreRoll?.append(chunkFloats, 0, read)
                    }
                    if (fastPreviewReady.get() && stage1RingSampleCount() >= STREAM_BATCH_MIN_SAMPLES) {
                        scheduleStage1Drain()
                    }
                }

                val previewCooldownMs = maxOf(
                    previewIntervalMs,
                    (lastPreviewDurationMs.get() * 3L) / 2L,
                ).coerceAtMost(MAX_PREVIEW_COOLDOWN_MS)
                val enginePreviewCutoffMs = when (engineMode) {
                    KeyboardWanderPrefs.VOICE_WHISPER_SMALL -> WHISPER_PREVIEW_SLOW_CUTOFF_MS
                    KeyboardWanderPrefs.VOICE_FIRERED_CTC -> FIRERED_PREVIEW_SLOW_CUTOFF_MS
                    else -> Long.MAX_VALUE
                }
                val enginePreviewTooSlow = previewDisabledForSession ||
                    utterancePreviewPaused.get() ||
                    lastPreviewDurationMs.get() > enginePreviewCutoffMs
                val hasQueuedCommit = activeCommitRunning.get() ||
                    decodeQueue.any { it is CancellableDecodeTask && !it.isPreview }
                // Skip launching a heavy preview once the user has paused (>350ms silence) so we never
                // waste a 700-1000ms Whisper/FireRed preview right before Silero VAD (480ms) fires the final commit!
                val activelySpeakingForPreview = (now - lastHumanSpeechMs) <= 350L
                if (!stage1ActiveNow && asrReady.get() && hasAudioActivity && activelySpeakingForPreview &&
                    liveLen in MIN_PREVIEW_SAMPLES..maxPreviewSamples &&
                    !enginePreviewTooSlow && !finishRequested.get() && !hasQueuedCommit &&
                    now - lastPreviewFinishedMs.get() >= previewCooldownMs && !interruptRequested.get()
                ) {
                    // Do NOT RMS-trim CTC previews (Zipformer-CTC / FireRedASR2-CTC) so soft opening
                    // consonants (h/s/sh/x/f/p/t/k) are never clipped; keep RMS trim strictly for Whisper.
                    val previewRange = if (engineMode == KeyboardWanderPrefs.VOICE_WHISPER_SMALL) {
                        VoiceAudioMeter.findActiveSpeechRange(
                            samples = liveBuf,
                            length = liveLen,
                            sampleRate = SAMPLE_RATE,
                            ambientRms = ambientRms,
                            headPadMs = 500,
                            tailPadMs = 220,
                        )
                    } else {
                        null
                    }
                    val pStart = previewRange?.startSample ?: 0
                    val pEnd = previewRange?.endSampleExclusive ?: liveLen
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
                                            val text = modelStore.decodeOfflineSamples(snapshot, engineMode)
                                            val durMs = SystemClock.elapsedRealtime() - runStartMs
                                            lastPreviewDurationMs.set(durMs)
                                            if ((engineMode == KeyboardWanderPrefs.VOICE_WHISPER_SMALL ||
                                                    engineMode == KeyboardWanderPrefs.VOICE_FIRERED_CTC) &&
                                                durMs > enginePreviewCutoffMs
                                            ) {
                                                // Pause previews ONLY for the current heavy utterance so the next
                                                // sentence automatically resumes live streaming preview.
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
                                            previewDisabledForSession = true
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

                if (isVadReady && (asrReady.get() || useStage1FastPreview()) && !interruptRequested.get()) {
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
                                stage1UtteranceActive = false
                                resetStage1ForNextUtterance()
                                lastPreviewFinishedMs.set(0L)
                                lastPreviewDurationMs.set(0L)
                                utterancePreviewPaused.set(false)
                            }
                            break
                        }
                        // Prepend up to 500ms of pre-roll directly from vadRing using exact SpeechSegment.start
                        // so soft initial 1-2 syllables are never clipped by Silero VAD onset lag.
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
                            lastPreviewFinishedMs.set(0L)
                            lastPreviewDurationMs.set(0L)
                            utterancePreviewPaused.set(false)
                        }
                        if (commitSamples.size >= MIN_COMMIT_SAMPLES && !decodeWorker.isShutdown) {
                            val epochForSeg = utteranceEpoch.getAndIncrement()
                            if (twoPassEnabled) {
                                resetStage1ForNextUtterance()
                                stage1UtteranceActive = speechInProgress
                            }
                            enqueuedCommit = true
                            // Keep UI steadily in STATE_LISTENING (red live waveform) during mid-session VAD
                            // commits since the mic remains actively capturing; reserve STATE_TRANSCRIBING (...)
                            // strictly for end-of-session tail flush after recording stops.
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
                                                    val detail = modelFailDetail.get() ?: "模型載入失敗"
                                                    runCatching { callback.onError(sessionNonce, code, detail) }
                                                }
                                                return@CancellableDecodeTask
                                            }
                                            val keepOnline = useStage1FastPreview()
                                            val readyOk = modelStore.ensureOfflineRecognizer(
                                                engineMode = engineMode,
                                                modelDir = modelDir,
                                                keepOnlineCoResident = keepOnline,
                                                isCancelled = { isSessionKilled(sessionNonce) || modelFailed.get() },
                                            )
                                            if (!readyOk) {
                                                if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce && !modelFailed.get()) {
                                                    commitFailed = true
                                                    decodeErrorEmitted.set(true)
                                                    errorCount++
                                                    runCatching { callback.onError(sessionNonce, VoiceContract.ERR_MODEL_MISSING, "離線語音模型檔案缺失") }
                                                }
                                                return@CancellableDecodeTask
                                            }
                                            // Do NOT double-trim Silero VAD segments with an RMS gate;
                                            // only guard Whisper-small against decoding pure silence hallucinations.
                                            val stage1Draft = stage1DraftByEpoch.remove(epochForSeg).orEmpty()
                                            if (engineMode == KeyboardWanderPrefs.VOICE_WHISPER_SMALL &&
                                                !hasAudiblePeakRms(commitSamples)
                                            ) {
                                                if ((previewEmittedEpoch.compareAndSet(epochForSeg, -1) || stage1Draft.isNotEmpty()) &&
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
                                            val rawText = modelStore.decodeOfflineSamples(commitSamples, engineMode)
                                            val text = if (keepOnline) {
                                                VoiceTranscriptGuard.resolveTwoPassFinal(stage1Draft, rawText, engineMode)
                                            } else {
                                                rawText
                                            }
                                            lastErrorCode = ""
                                            lastErrorDiag = ""
                                            persistVoiceDiagSnapshot(engineMode, "", "", twoPassActive = keepOnline)
                                            if (isSessionStillDeliverable(sessionNonce)) {
                                                if (text.isNotEmpty()) {
                                                    previewEmittedEpoch.compareAndSet(epochForSeg, -1)
                                                    runCatching {
                                                        callback.onTranscript(
                                                            sessionNonce, epochForSeg, 999, VoiceContract.PHASE_FINAL_REPLACE,
                                                            engineMode, text, modelStore.lastTtftMs,
                                                        )
                                                    }
                                                } else if (previewEmittedEpoch.compareAndSet(epochForSeg, -1) || stage1Draft.isNotEmpty()) {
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
                                        stage1DraftByEpoch.remove(epochForSeg)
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
                        } else {
                            if (twoPassEnabled) {
                                stage1DraftByEpoch.remove(utteranceEpoch.get())
                                resetStage1ForNextUtterance()
                                stage1UtteranceActive = speechInProgress
                            }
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
            val tailAudible = hasAudioActivity || hasAudiblePeakRms(liveBuf, liveLen)
            if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce && !modelFailed.get() &&
                !decodeErrorEmitted.get() && tailAudible && liveLen >= MIN_COMMIT_SAMPLES && !decodeWorker.isShutdown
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
                                        val detail = modelFailDetail.get() ?: "模型載入失敗"
                                        runCatching { callback.onError(sessionNonce, code, detail) }
                                    }
                                    return@CancellableDecodeTask
                                }
                                val keepOnline = useStage1FastPreview()
                                val ok = modelStore.ensureOfflineRecognizer(
                                    engineMode = engineMode,
                                    modelDir = modelDir,
                                    keepOnlineCoResident = keepOnline,
                                    isCancelled = { isSessionKilled(sessionNonce) || modelFailed.get() },
                                )
                                if (!ok) {
                                    if (!isSessionKilled(sessionNonce) && activeNonce.get() == sessionNonce && !modelFailed.get()) {
                                        tailFailed = true
                                        decodeErrorEmitted.set(true)
                                        errorCount++
                                        runCatching { callback.onError(sessionNonce, VoiceContract.ERR_MODEL_MISSING, "離線語音模型檔案缺失") }
                                    }
                                    return@CancellableDecodeTask
                                }
                                if (isSessionKilled(sessionNonce) || activeNonce.get() != sessionNonce) return@CancellableDecodeTask
                                val stage1Draft = stage1DraftByEpoch.remove(ep).orEmpty()
                                // Skip RMS head-trimming for CTC models so soft initial syllables are preserved.
                                val trimmedTail = if (engineMode == KeyboardWanderPrefs.VOICE_WHISPER_SMALL) {
                                    val speechRange = VoiceAudioMeter.findActiveSpeechRange(
                                        samples = tail,
                                        length = tail.size,
                                        sampleRate = SAMPLE_RATE,
                                        ambientRms = ambientRmsSnap,
                                        headPadMs = 500,
                                        tailPadMs = 240,
                                    )
                                    when {
                                        speechRange == null && !hasAudiblePeakRms(tail) -> {
                                            if ((previewEmittedEpoch.compareAndSet(ep, -1) || stage1Draft.isNotEmpty()) &&
                                                isSessionStillDeliverable(sessionNonce)
                                            ) {
                                                runCatching {
                                                    callback.onTranscript(
                                                        sessionNonce, ep, 999, VoiceContract.PHASE_FINAL_REPLACE,
                                                        engineMode, "", 0L,
                                                    )
                                                }
                                            }
                                            return@CancellableDecodeTask
                                        }
                                        speechRange == null -> tail
                                        speechRange.startSample == 0 && speechRange.endSampleExclusive == tail.size -> tail
                                        else -> tail.copyOfRange(speechRange.startSample, speechRange.endSampleExclusive)
                                    }
                                } else {
                                    tail
                                }
                                val rawText = try {
                                    modelStore.decodeOfflineSamples(trimmedTail, engineMode)
                                } finally {
                                    if (trimmedTail !== tail) NativePcmWipe.scrub(trimmedTail)
                                }
                                val text = if (keepOnline) {
                                    VoiceTranscriptGuard.resolveTwoPassFinal(stage1Draft, rawText, engineMode)
                                } else {
                                    rawText
                                }
                                lastErrorCode = ""
                                lastErrorDiag = ""
                                persistVoiceDiagSnapshot(engineMode, "", "", twoPassActive = keepOnline)
                                if (isSessionStillDeliverable(sessionNonce)) {
                                    if (text.isNotEmpty()) {
                                        previewEmittedEpoch.compareAndSet(ep, -1)
                                        runCatching {
                                            callback.onTranscript(
                                                sessionNonce, ep, 999, VoiceContract.PHASE_FINAL_REPLACE,
                                                engineMode, text, modelStore.lastTtftMs,
                                            )
                                        }
                                    } else if (previewEmittedEpoch.compareAndSet(ep, -1) || stage1Draft.isNotEmpty()) {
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
                                stage1DraftByEpoch.clear()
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
                            stage1DraftByEpoch.clear()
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
                                stage1DraftByEpoch.clear()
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
                            stage1DraftByEpoch.clear()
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
            if (twoPassEnabled) {
                resetStage1ForNextUtterance()
                if (!streamPreviewWorker.isShutdown) {
                    runCatching { streamPreviewWorker.execute { releaseStage1StreamOnWorker() } }
                } else {
                    releaseStage1StreamOnWorker()
                }
                if (!tailTaskEnqueued) {
                    stage1DraftByEpoch.clear()
                }
            }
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
                "鍵盤漫遊 離線語音",
                NotificationManager.IMPORTANCE_LOW,
            )
            nm?.createNotificationChannel(ch)
        }
    }
}

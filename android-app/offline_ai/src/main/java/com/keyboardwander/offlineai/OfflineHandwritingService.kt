package com.keyboardwander.offlineai

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.work.Configuration
import androidx.work.WorkManager
import com.keyboardwander.ipc.IHandwritingCallback
import com.keyboardwander.ipc.IHandwritingService
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.common.sdkinternal.MlKitContext
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizer
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.recognition.Ink
import com.google.mlkit.vision.digitalink.recognition.RecognitionContext
import com.google.mlkit.vision.digitalink.recognition.WritingArea
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Isolated Offline Handwriting Service (android:process=":offline_ai", exported=false).
 *
 * Security, Memory & Concurrency Guarantees:
 *  - Physically isolated from :ime (zero ML Kit / GMS / network classes in :ime).
 *  - Single exclusive process owning ML Kit / WorkManager (setDefaultProcessName=":offline_ai").
 *  - All heavy ML Kit calls run on a serialized background executor (never blocking UI Binder threads).
 *  - Recognizer is lazily created ONLY during actual recognize() (not on Settings checkModelReady()),
 *    protected by lock + releaseGeneration so closeRecognizer() never races with recognize().
 *  - Strict input bounds (<=8192 pts, <=256 strokes, matching array lengths, finite floats).
 */
class OfflineHandwritingService : Service() {

    companion object {
        private const val TAG = "KeyboardWanderHW"
        private const val IDLE_TTL_MS = 60_000L
        private const val MAX_POINTS = 8192
        private const val MAX_STROKES = 256
        const val ERR_MODEL_NOT_DOWNLOADED = 2
        const val ERR_RECOGNITION_FAILED = 3
        const val ERR_DOWNLOAD_FAILED = 4
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val hwExecutor = Executors.newSingleThreadExecutor()
    private val lock = Any()
    private val releaseGen = AtomicLong(0L)
    private val latestRequestedId = AtomicLong(0L)
    private val downloading = AtomicBoolean(false)

    @Volatile private var mlKitInitialized = false
    @Volatile private var modelVerifiedReady = false
    private var model: DigitalInkRecognitionModel? = null
    private var recognizer: DigitalInkRecognizer? = null

    private val idleShutdown = Runnable {
        hwExecutor.execute { closeRecognizer() }
        stopSelf()
    }

    override fun onCreate() {
        super.onCreate()
        hwExecutor.execute { ensureMlKitInit() }
    }

    private fun ensureMlKitInit(): Boolean {
        if (mlKitInitialized) return true
        synchronized(lock) {
            if (mlKitInitialized) return true
            return try {
                try {
                    WorkManager.getInstance(applicationContext)
                } catch (_: IllegalStateException) {
                    WorkManager.initialize(
                        applicationContext,
                        Configuration.Builder()
                            .setDefaultProcessName("$packageName:offline_ai")
                            .build(),
                    )
                    Log.i(TAG, "WorkManager initialized in :offline_ai")
                }
                MlKitContext.initializeIfNeeded(applicationContext)
                mlKitInitialized = true
                Log.i(TAG, "MlKitContext initialized in :offline_ai")
                true
            } catch (t: Throwable) {
                Log.e(TAG, "MlKitContext init failed: ${t.javaClass.simpleName}: ${t.message}")
                false
            }
        }
    }

    private fun ensureModel(): DigitalInkRecognitionModel? {
        synchronized(lock) {
            model?.let { return it }
            val id = runCatching {
                DigitalInkRecognitionModelIdentifier.fromLanguageTag("zh-Hant-TW")
                    ?: DigitalInkRecognitionModelIdentifier.fromLanguageTag("zh-Hant")
            }.getOrNull() ?: return null
            return DigitalInkRecognitionModel.builder(id).build().also { model = it }
        }
    }

    private fun getOrCreateRecognizerLocked(m: DigitalInkRecognitionModel): DigitalInkRecognizer {
        recognizer?.let { return it }
        return DigitalInkRecognition.getClient(
            DigitalInkRecognizerOptions.builder(m).build()
        ).also { recognizer = it }
    }

    private fun closeRecognizer() {
        synchronized(lock) {
            releaseGen.incrementAndGet()
            runCatching { recognizer?.close() }
            recognizer = null
        }
    }

    private fun rescheduleIdle() {
        mainHandler.removeCallbacks(idleShutdown)
        mainHandler.postDelayed(idleShutdown, IDLE_TTL_MS)
    }

    private fun runRecognition(
        requestId: Long,
        genAtDispatch: Long,
        m: DigitalInkRecognitionModel,
        xs: FloatArray,
        ys: FloatArray,
        ts: LongArray,
        strokeLens: IntArray,
        preContext: String?,
        writingWidthPx: Int,
        writingHeightPx: Int,
        callback: IHandwritingCallback,
    ) {
        val t0 = SystemClock.elapsedRealtime()
        if (requestId < latestRequestedId.get()) return
        try {
            val inkBuilder = Ink.builder()
            var offset = 0
            val totalPts = xs.size
            var validStrokes = 0
            for (len in strokeLens) {
                if (len <= 0 || offset >= totalPts) continue
                val sb = Ink.Stroke.builder()
                val safeLen = len.coerceAtMost(totalPts - offset)
                var ptsInStroke = 0
                for (i in 0 until safeLen) {
                    val x = xs[offset + i]
                    val y = ys[offset + i]
                    val t = ts[offset + i]
                    if (x.isFinite() && y.isFinite()) {
                        sb.addPoint(Ink.Point.create(x, y, t))
                        ptsInStroke++
                    }
                }
                if (ptsInStroke > 0) {
                    inkBuilder.addStroke(sb.build())
                    validStrokes++
                }
                offset += safeLen
            }
            if (validStrokes == 0) {
                runCatching { callback.onCandidates(requestId, emptyArray()) }
                return
            }

            val ctx = RecognitionContext.builder()
                .setPreContext(preContext.orEmpty().takeLast(16))
                .setWritingArea(
                    WritingArea(
                        writingWidthPx.coerceIn(100, 8192).toFloat(),
                        writingHeightPx.coerceIn(100, 8192).toFloat(),
                    )
                )
                .build()

            val task = synchronized(lock) {
                if (releaseGen.get() != genAtDispatch) return
                val rec = getOrCreateRecognizerLocked(m)
                rec.recognize(inkBuilder.build(), ctx)
            }
            rescheduleIdle()

            task.addOnSuccessListener { result ->
                val cands = result.candidates
                    .map { it.text.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .take(14)
                    .toTypedArray()
                val dt = SystemClock.elapsedRealtime() - t0
                Log.i(TAG, "recognize ok req=$requestId strokes=$validStrokes pts=$totalPts cands=${cands.size} ms=$dt")
                runCatching { callback.onCandidates(requestId, cands) }
            }.addOnFailureListener { e ->
                Log.e(TAG, "recognize fail req=$requestId: ${e.javaClass.simpleName}: ${e.message}")
                if (e.message?.contains("not downloaded", ignoreCase = true) == true) {
                    modelVerifiedReady = false
                    runCatching { callback.onError(requestId, ERR_MODEL_NOT_DOWNLOADED, "請至設定下載繁中手寫模型 (~18 MB)") }
                } else {
                    runCatching { callback.onError(requestId, ERR_RECOGNITION_FAILED, e.message ?: "辨識失敗") }
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "recognize exception req=$requestId: ${t.javaClass.simpleName}: ${t.message}")
            runCatching { callback.onError(requestId, ERR_RECOGNITION_FAILED, t.message ?: "辨識異常") }
        }
    }

    private val binder = object : IHandwritingService.Stub() {
        private fun assertSameUid() {
            if (Binder.getCallingUid() != Process.myUid()) {
                throw SecurityException("Unauthorized cross-UID call to OfflineHandwritingService")
            }
        }

        override fun checkModelReady(callback: IHandwritingCallback?) {
            assertSameUid()
            if (callback == null) return
            if (downloading.get()) return
            hwExecutor.execute {
                if (downloading.get()) return@execute
                try {
                    if (!ensureMlKitInit()) {
                        runCatching { callback.onModelStatus(false, "ML Kit 初始化失敗") }
                        return@execute
                    }
                    val m = ensureModel()
                    if (m == null) {
                        runCatching { callback.onModelStatus(false, "找不到 zh-Hant-TW 模型識別碼") }
                        return@execute
                    }
                    RemoteModelManager.getInstance().isModelDownloaded(m)
                        .addOnSuccessListener { downloaded ->
                            if (downloading.get()) return@addOnSuccessListener
                            modelVerifiedReady = downloaded
                            Log.i(TAG, "checkModelReady downloaded=$downloaded")
                            runCatching {
                                callback.onModelStatus(
                                    downloaded,
                                    if (downloaded) "已下載就緒" else "請先至設定頁下載離線手寫包 (~18 MB)",
                                )
                            }
                        }
                        .addOnFailureListener { e ->
                            if (downloading.get()) return@addOnFailureListener
                            Log.e(TAG, "checkModelReady fail: ${e.message}")
                            runCatching { callback.onModelStatus(false, e.message ?: "檢查失敗") }
                        }
                } catch (t: Throwable) {
                    if (downloading.get()) return@execute
                    Log.e(TAG, "checkModelReady exception: ${t.javaClass.simpleName}: ${t.message}")
                    runCatching { callback.onModelStatus(false, t.message ?: "檢查異常") }
                }
            }
        }

        override fun downloadModel(callback: IHandwritingCallback?) {
            assertSameUid()
            if (!downloading.compareAndSet(false, true)) {
                Log.i(TAG, "downloadModel ignored: download already in progress")
                return
            }
            mainHandler.removeCallbacks(idleShutdown)
            try {
                hwExecutor.execute {
                    try {
                        if (!ensureMlKitInit()) {
                            downloading.set(false)
                            rescheduleIdle()
                            runCatching { callback?.onError(0L, ERR_DOWNLOAD_FAILED, "ML Kit 初始化失敗") }
                            return@execute
                        }
                        val m = ensureModel()
                        if (m == null) {
                            downloading.set(false)
                            rescheduleIdle()
                            runCatching { callback?.onError(0L, ERR_DOWNLOAD_FAILED, "找不到 zh-Hant-TW 模型識別碼") }
                            return@execute
                        }
                        Log.i(TAG, "downloadModel start zh-Hant-TW")
                        val conditions = DownloadConditions.Builder().build()
                        RemoteModelManager.getInstance().download(m, conditions)
                            .addOnSuccessListener {
                                modelVerifiedReady = true
                                downloading.set(false)
                                rescheduleIdle()
                                Log.i(TAG, "downloadModel success zh-Hant-TW")
                                runCatching { callback?.onModelStatus(true, "已下載就緒") }
                            }
                            .addOnFailureListener { e ->
                                downloading.set(false)
                                rescheduleIdle()
                                Log.e(TAG, "downloadModel fail: ${e.javaClass.simpleName}: ${e.message}")
                                runCatching { callback?.onError(0L, ERR_DOWNLOAD_FAILED, e.message ?: "下載失敗") }
                            }
                    } catch (t: Throwable) {
                        downloading.set(false)
                        rescheduleIdle()
                        Log.e(TAG, "downloadModel exception: ${t.javaClass.simpleName}: ${t.message}")
                        runCatching { callback?.onError(0L, ERR_DOWNLOAD_FAILED, t.message ?: "下載異常") }
                    }
                }
            } catch (t: Throwable) {
                downloading.set(false)
                rescheduleIdle()
                Log.e(TAG, "downloadModel dispatch exception: ${t.javaClass.simpleName}: ${t.message}")
                runCatching { callback?.onError(0L, ERR_DOWNLOAD_FAILED, t.message ?: "下載異常") }
            }
        }

        override fun deleteModel(callback: IHandwritingCallback?) {
            assertSameUid()
            hwExecutor.execute {
                try {
                    closeRecognizer()
                    if (!ensureMlKitInit()) {
                        runCatching { callback?.onError(0L, ERR_DOWNLOAD_FAILED, "ML Kit 初始化失敗") }
                        return@execute
                    }
                    val m = ensureModel()
                    if (m == null) {
                        runCatching { callback?.onModelStatus(false, "已刪除離線手寫模型") }
                        return@execute
                    }
                    RemoteModelManager.getInstance().deleteDownloadedModel(m)
                        .addOnSuccessListener {
                            modelVerifiedReady = false
                            Log.i(TAG, "deleteModel success zh-Hant-TW")
                            runCatching { callback?.onModelStatus(false, "已刪除離線手寫模型") }
                        }
                        .addOnFailureListener { e ->
                            Log.e(TAG, "deleteModel fail: ${e.message}")
                            runCatching { callback?.onError(0L, ERR_DOWNLOAD_FAILED, e.message ?: "刪除失敗") }
                        }
                } catch (t: Throwable) {
                    Log.e(TAG, "deleteModel exception: ${t.javaClass.simpleName}: ${t.message}")
                    runCatching { callback?.onError(0L, ERR_DOWNLOAD_FAILED, t.message ?: "刪除異常") }
                }
            }
        }

        override fun recognize(
            requestId: Long,
            xs: FloatArray?,
            ys: FloatArray?,
            ts: LongArray?,
            strokeLens: IntArray?,
            preContext: String?,
            writingWidthPx: Int,
            writingHeightPx: Int,
            callback: IHandwritingCallback?,
        ) {
            assertSameUid()
            if (callback == null || xs == null || ys == null || ts == null || strokeLens == null) return
            latestRequestedId.set(requestId)
            if (xs.isEmpty() || strokeLens.isEmpty()) {
                runCatching { callback.onCandidates(requestId, emptyArray()) }
                return
            }
            if (xs.size != ys.size || ys.size != ts.size || xs.size > MAX_POINTS || strokeLens.size > MAX_STROKES) {
                runCatching { callback.onError(requestId, ERR_RECOGNITION_FAILED, "筆畫資料超出上限") }
                return
            }

            val genSnap = releaseGen.get()
            hwExecutor.execute {
                try {
                    if (!ensureMlKitInit()) {
                        runCatching { callback.onError(requestId, ERR_RECOGNITION_FAILED, "ML Kit 初始化失敗") }
                        return@execute
                    }
                    val m = ensureModel()
                    if (m == null) {
                        runCatching { callback.onError(requestId, ERR_MODEL_NOT_DOWNLOADED, "Model ID unavailable") }
                        return@execute
                    }
                    if (modelVerifiedReady) {
                        runRecognition(requestId, genSnap, m, xs, ys, ts, strokeLens, preContext, writingWidthPx, writingHeightPx, callback)
                        return@execute
                    }
                    RemoteModelManager.getInstance().isModelDownloaded(m)
                        .addOnSuccessListener { downloaded ->
                            modelVerifiedReady = downloaded
                            if (!downloaded) {
                                runCatching {
                                    callback.onError(requestId, ERR_MODEL_NOT_DOWNLOADED, "請至設定下載繁中手寫模型 (~18 MB)")
                                }
                                return@addOnSuccessListener
                            }
                            hwExecutor.execute {
                                runRecognition(requestId, genSnap, m, xs, ys, ts, strokeLens, preContext, writingWidthPx, writingHeightPx, callback)
                            }
                        }
                        .addOnFailureListener { e ->
                            runCatching { callback.onError(requestId, ERR_RECOGNITION_FAILED, e.message ?: "無法檢查模型") }
                        }
                } catch (t: Throwable) {
                    Log.e(TAG, "recognize outer exception req=$requestId: ${t.javaClass.simpleName}: ${t.message}")
                    runCatching { callback.onError(requestId, ERR_RECOGNITION_FAILED, t.message ?: "辨識異常") }
                }
            }
        }

        override fun releaseModel() {
            assertSameUid()
            mainHandler.removeCallbacks(idleShutdown)
            hwExecutor.execute { closeRecognizer() }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        downloading.set(false)
        mainHandler.removeCallbacks(idleShutdown)
        hwExecutor.shutdown()
        closeRecognizer()
        super.onDestroy()
    }
}

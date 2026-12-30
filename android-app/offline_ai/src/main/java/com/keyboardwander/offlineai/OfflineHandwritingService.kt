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
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.IHandwritingCallback
import com.keyboardwander.ipc.IHandwritingService
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizer
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.recognition.Ink
import com.google.mlkit.vision.digitalink.recognition.RecognitionContext
import com.google.mlkit.vision.digitalink.recognition.WritingArea
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Isolated Offline Handwriting Service (android:process=":offline_ai", exported=false).
 *
 * Security, Memory & Concurrency Guarantees:
 *  - Physically isolated from :ime (zero ML Kit / GMS / network classes in :ime).
 *  - Single exclusive process owning ML Kit / WorkManager (setDefaultProcessName=":offline_ai").
 *  - All heavy ML Kit calls and Task callbacks run on a serialized background executor
 *    (never blocking UI/main or Binder threads).
 *  - Recognizer is lazily created ONLY during actual recognize() (not on Settings checkModelReady()),
 *    protected by lock + releaseGeneration so closeRecognizer() never races with recognize().
 *  - Strict input bounds (<=8192 pts, <=256 strokes, matching array lengths, finite floats).
 */
class OfflineHandwritingService : Service() {

    companion object {
        private const val TAG = "KeyboardWanderHW"
        private const val IDLE_TTL_MS = 60_000L
        private const val CHECK_TIMEOUT_MS = 15_000L
        private const val DOWNLOAD_TIMEOUT_MS = 180_000L
        private const val DELETE_TIMEOUT_MS = 20_000L
        private const val RECOGNIZE_TIMEOUT_MS = 10_000L
        private const val MAX_POINTS = 8192
        private const val MAX_STROKES = 256
        const val ERR_MODEL_NOT_DOWNLOADED = 2
        const val ERR_RECOGNITION_FAILED = 3
        const val ERR_DOWNLOAD_FAILED = 4
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val hwExecutor = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS, LinkedBlockingQueue(),
        ThreadPoolExecutor.DiscardPolicy(),
    )
    private val lock = Any()
    private val releaseGen = AtomicLong(0L)
    private val latestRequestedId = AtomicLong(0L)
    private val downloading = AtomicBoolean(false)
    private val destroyed = AtomicBoolean(false)

    @Volatile private var modelVerifiedReady = false
    private var model: DigitalInkRecognitionModel? = null
    private var recognizer: DigitalInkRecognizer? = null

    private val idleShutdown = Runnable {
        if (destroyed.get() || downloading.get()) return@Runnable
        submitHw { closeRecognizer() }
        stopSelf()
    }

    override fun onCreate() {
        super.onCreate()
        submitHw {
            ensureAppI18n()
            ensureMlKitInit()
        }
    }

    private fun ensureAppI18n() {
        runCatching {
            val appLang = KeyboardWanderPrefs.load(this).appUiLang
            if (!AppI18n.isReadyFor(this, appLang)) {
                AppI18n.init(applicationContext, appLang)
            }
        }
    }

    private fun submitHw(onRejected: (() -> Unit)? = null, task: () -> Unit) {
        if (destroyed.get() || hwExecutor.isShutdown) {
            onRejected?.invoke()
            return
        }
        hwExecutor.execute {
            if (destroyed.get()) {
                onRejected?.invoke()
                return@execute
            }
            ensureAppI18n()
            task()
        }
    }

    private fun <T> attachTask(
        task: Task<T>,
        timeoutMs: Long,
        timeoutMessage: String,
        onSuccess: (T) -> Unit,
        onFailure: (Throwable?) -> Unit,
    ) {
        val settled = AtomicBoolean(false)
        val timeoutRunnable = Runnable {
            if (settled.compareAndSet(false, true)) {
                submitHw(onRejected = { onFailure(IllegalStateException(timeoutMessage)) }) {
                    onFailure(IllegalStateException(timeoutMessage))
                }
            }
        }
        mainHandler.postDelayed(timeoutRunnable, timeoutMs)
        task
            .addOnSuccessListener(hwExecutor) { result ->
                mainHandler.removeCallbacks(timeoutRunnable)
                if (settled.compareAndSet(false, true)) {
                    onSuccess(result)
                }
            }
            .addOnFailureListener(hwExecutor) { e ->
                mainHandler.removeCallbacks(timeoutRunnable)
                if (settled.compareAndSet(false, true)) {
                    onFailure(e)
                }
            }
            .addOnCanceledListener(hwExecutor) {
                mainHandler.removeCallbacks(timeoutRunnable)
                if (settled.compareAndSet(false, true)) {
                    onFailure(IllegalStateException(AppI18n.t("ai.common.cancelled", "作業已取消")))
                }
            }
    }

    private fun ensureMlKitInit(): Boolean =
        OfflineAiMlKitBootstrap.ensureMlKitAndWorkManager(applicationContext)

    private fun mlKitInitErrorMessage(prefix: String = AppI18n.t("ai.mlkit.init_failed", "ML Kit 初始化失敗")): String =
        OfflineAiMlKitBootstrap.initErrorMessage(prefix, includeWorkManager = true)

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
        if (!destroyed.get() && !downloading.get()) {
            mainHandler.postDelayed(idleShutdown, IDLE_TTL_MS)
        }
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

            attachTask(
                task = task,
                timeoutMs = RECOGNIZE_TIMEOUT_MS,
                timeoutMessage = AppI18n.t("ai.hw.rec_timeout", "手寫辨識逾時，請重試"),
                onSuccess = { result ->
                    if (releaseGen.get() != genAtDispatch) return@attachTask
                    val cands = result.candidates
                        .map { it.text.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                        .take(14)
                        .toTypedArray()
                    val dt = SystemClock.elapsedRealtime() - t0
                    Log.i(TAG, "recognize ok req=$requestId strokes=$validStrokes pts=$totalPts cands=${cands.size} ms=$dt")
                    runCatching { callback.onCandidates(requestId, cands) }
                },
                onFailure = { e ->
                    if (releaseGen.get() != genAtDispatch) return@attachTask
                    Log.e(TAG, "recognize fail req=$requestId: ${e?.javaClass?.simpleName}: ${e?.message}")
                    if (e?.message?.contains("not downloaded", ignoreCase = true) == true) {
                        modelVerifiedReady = false
                        runCatching { callback.onError(requestId, ERR_MODEL_NOT_DOWNLOADED, AppI18n.t("ai.hw.need_download_short", "請至設定下載繁中手寫模型 (~18 MB)")) }
                    } else {
                        runCatching { callback.onError(requestId, ERR_RECOGNITION_FAILED, e?.message ?: AppI18n.t("ai.hw.rec_failed", "辨識失敗")) }
                    }
                },
            )
        } catch (t: Throwable) {
            Log.e(TAG, "recognize exception req=$requestId: ${t.javaClass.simpleName}: ${t.message}")
            runCatching { callback.onError(requestId, ERR_RECOGNITION_FAILED, t.message ?: AppI18n.t("ai.hw.rec_error", "辨識異常")) }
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
            if (downloading.get()) {
                runCatching { callback.onModelStatus(false, AppI18n.t("ai.hw.downloading_dots", "離線手寫模型下載中...")) }
                return
            }
            rescheduleIdle()
            submitHw(
                onRejected = { runCatching { callback.onError(0L, ERR_DOWNLOAD_FAILED, AppI18n.t("ai.hw.service_stopped", "手寫服務已停止")) } },
            ) {
                if (downloading.get()) {
                    runCatching { callback.onModelStatus(false, AppI18n.t("ai.hw.downloading_dots", "離線手寫模型下載中...")) }
                    return@submitHw
                }
                try {
                    if (!ensureMlKitInit()) {
                        runCatching { callback.onError(0L, ERR_DOWNLOAD_FAILED, mlKitInitErrorMessage()) }
                        return@submitHw
                    }
                    val m = ensureModel()
                    if (m == null) {
                        runCatching { callback.onError(0L, ERR_DOWNLOAD_FAILED, AppI18n.t("ai.hw.model_id_missing", "找不到 zh-Hant-TW 模型識別碼")) }
                        return@submitHw
                    }
                    attachTask(
                        task = RemoteModelManager.getInstance().isModelDownloaded(m),
                        timeoutMs = CHECK_TIMEOUT_MS,
                        timeoutMessage = AppI18n.t("ai.hw.check_timeout_later", "檢查手寫模型逾時，請稍後再試"),
                        onSuccess = { downloaded ->
                            if (downloading.get()) {
                                runCatching { callback.onModelStatus(false, AppI18n.t("ai.hw.downloading_dots", "離線手寫模型下載中...")) }
                                return@attachTask
                            }
                            modelVerifiedReady = downloaded
                            Log.i(TAG, "checkModelReady downloaded=$downloaded")
                            runCatching {
                                callback.onModelStatus(
                                    downloaded,
                                    if (downloaded) {
                                        AppI18n.t("ai.common.downloaded_ready", "已下載就緒")
                                    } else {
                                        AppI18n.t("ai.hw.need_download_settings", "請先至設定頁下載離線手寫包 (~18 MB)")
                                    },
                                )
                            }
                        },
                        onFailure = { e ->
                            if (downloading.get()) {
                                runCatching { callback.onModelStatus(false, AppI18n.t("ai.hw.downloading_dots", "離線手寫模型下載中...")) }
                                return@attachTask
                            }
                            Log.e(TAG, "checkModelReady fail: ${e?.message}", e)
                            val msg = if (e != null) OfflineAiMlKitBootstrap.formatErrorSummary(e) else AppI18n.t("ai.hw.check_status_failed", "無法檢查模型狀態")
                            runCatching { callback.onError(0L, ERR_DOWNLOAD_FAILED, msg) }
                        },
                    )
                } catch (t: Throwable) {
                    if (downloading.get()) {
                        runCatching { callback.onModelStatus(false, AppI18n.t("ai.hw.downloading_dots", "離線手寫模型下載中...")) }
                        return@submitHw
                    }
                    Log.e(TAG, "checkModelReady exception: ${t.javaClass.simpleName}: ${t.message}", t)
                    runCatching {
                        callback.onError(0L, ERR_DOWNLOAD_FAILED, OfflineAiMlKitBootstrap.formatErrorSummary(t))
                    }
                }
            }
        }

        override fun downloadModel(callback: IHandwritingCallback?) {
            assertSameUid()
            if (!downloading.compareAndSet(false, true)) {
                Log.i(TAG, "downloadModel ignored: download already in progress")
                runCatching { callback?.onError(0L, ERR_DOWNLOAD_FAILED, AppI18n.t("ai.hw.download_in_progress", "離線手寫模型正在下載中，請稍候")) }
                return
            }
            mainHandler.removeCallbacks(idleShutdown)
            val released = AtomicBoolean(false)
            fun releaseDownloadLock() {
                if (released.compareAndSet(false, true)) {
                    downloading.set(false)
                    rescheduleIdle()
                }
            }
            submitHw(
                onRejected = {
                    releaseDownloadLock()
                    runCatching { callback?.onError(0L, ERR_DOWNLOAD_FAILED, AppI18n.t("ai.hw.service_stopped", "手寫服務已停止")) }
                },
            ) {
                try {
                    if (!ensureMlKitInit()) {
                        releaseDownloadLock()
                        runCatching { callback?.onError(0L, ERR_DOWNLOAD_FAILED, mlKitInitErrorMessage()) }
                        return@submitHw
                    }
                    val m = ensureModel()
                    if (m == null) {
                        releaseDownloadLock()
                        runCatching { callback?.onError(0L, ERR_DOWNLOAD_FAILED, AppI18n.t("ai.hw.model_id_missing", "找不到 zh-Hant-TW 模型識別碼")) }
                        return@submitHw
                    }
                    Log.i(TAG, "downloadModel start zh-Hant-TW")
                    val conditions = DownloadConditions.Builder().build()
                    attachTask(
                        task = RemoteModelManager.getInstance().download(m, conditions),
                        timeoutMs = DOWNLOAD_TIMEOUT_MS,
                        timeoutMessage = AppI18n.t("ai.hw.download_timeout", "離線手寫模型下載逾時，請確認網路後重試"),
                        onSuccess = {
                            modelVerifiedReady = true
                            releaseDownloadLock()
                            Log.i(TAG, "downloadModel success zh-Hant-TW")
                            runCatching { callback?.onModelStatus(true, AppI18n.t("ai.common.downloaded_ready", "已下載就緒")) }
                        },
                        onFailure = { e ->
                            releaseDownloadLock()
                            Log.e(TAG, "downloadModel fail: ${e?.javaClass?.simpleName}: ${e?.message}", e)
                            val msg = if (e != null) OfflineAiMlKitBootstrap.formatErrorSummary(e) else AppI18n.t("ai.hw.download_failed", "下載失敗")
                            runCatching { callback?.onError(0L, ERR_DOWNLOAD_FAILED, msg) }
                        },
                    )
                } catch (t: Throwable) {
                    releaseDownloadLock()
                    Log.e(TAG, "downloadModel exception: ${t.javaClass.simpleName}: ${t.message}", t)
                    runCatching {
                        callback?.onError(0L, ERR_DOWNLOAD_FAILED, OfflineAiMlKitBootstrap.formatErrorSummary(t))
                    }
                }
            }
        }

        override fun deleteModel(callback: IHandwritingCallback?) {
            assertSameUid()
            if (downloading.get()) {
                runCatching { callback?.onError(0L, ERR_DOWNLOAD_FAILED, AppI18n.t("ai.hw.delete_while_downloading", "手寫模型下載中，請稍後再刪除")) }
                return
            }
            mainHandler.removeCallbacks(idleShutdown)
            submitHw(
                onRejected = {
                    rescheduleIdle()
                    runCatching { callback?.onError(0L, ERR_DOWNLOAD_FAILED, AppI18n.t("ai.hw.service_stopped", "手寫服務已停止")) }
                },
            ) {
                if (downloading.get()) {
                    rescheduleIdle()
                    runCatching { callback?.onError(0L, ERR_DOWNLOAD_FAILED, AppI18n.t("ai.hw.delete_while_downloading", "手寫模型下載中，請稍後再刪除")) }
                    return@submitHw
                }
                try {
                    modelVerifiedReady = false
                    closeRecognizer()
                    if (!ensureMlKitInit()) {
                        rescheduleIdle()
                        runCatching { callback?.onError(0L, ERR_DOWNLOAD_FAILED, mlKitInitErrorMessage()) }
                        return@submitHw
                    }
                    val m = ensureModel()
                    if (m == null) {
                        rescheduleIdle()
                        runCatching { callback?.onModelStatus(false, AppI18n.t("ai.hw.deleted", "已刪除離線手寫模型")) }
                        return@submitHw
                    }
                    attachTask(
                        task = RemoteModelManager.getInstance().deleteDownloadedModel(m),
                        timeoutMs = DELETE_TIMEOUT_MS,
                        timeoutMessage = AppI18n.t("ai.hw.delete_timeout", "刪除手寫模型逾時，請稍後再試"),
                        onSuccess = {
                            modelVerifiedReady = false
                            rescheduleIdle()
                            Log.i(TAG, "deleteModel success zh-Hant-TW")
                            runCatching { callback?.onModelStatus(false, AppI18n.t("ai.hw.deleted", "已刪除離線手寫模型")) }
                        },
                        onFailure = { e ->
                            rescheduleIdle()
                            Log.e(TAG, "deleteModel fail: ${e?.message}")
                            runCatching { callback?.onError(0L, ERR_DOWNLOAD_FAILED, e?.message ?: AppI18n.t("ai.hw.delete_failed", "刪除失敗")) }
                        },
                    )
                } catch (t: Throwable) {
                    rescheduleIdle()
                    Log.e(TAG, "deleteModel exception: ${t.javaClass.simpleName}: ${t.message}")
                    runCatching { callback?.onError(0L, ERR_DOWNLOAD_FAILED, t.message ?: AppI18n.t("ai.hw.delete_error", "刪除異常")) }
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
                runCatching { callback.onError(requestId, ERR_RECOGNITION_FAILED, AppI18n.t("ai.hw.stroke_limit", "筆畫資料超出上限")) }
                return
            }

            val genSnap = releaseGen.get()
            submitHw(
                onRejected = { runCatching { callback.onError(requestId, ERR_RECOGNITION_FAILED, AppI18n.t("ai.hw.service_stopped", "手寫服務已停止")) } },
            ) {
                try {
                    if (!ensureMlKitInit()) {
                        runCatching { callback.onError(requestId, ERR_RECOGNITION_FAILED, mlKitInitErrorMessage()) }
                        return@submitHw
                    }
                    val m = ensureModel()
                    if (m == null) {
                        runCatching { callback.onError(requestId, ERR_MODEL_NOT_DOWNLOADED, "Model ID unavailable") }
                        return@submitHw
                    }
                    if (modelVerifiedReady) {
                        runRecognition(requestId, genSnap, m, xs, ys, ts, strokeLens, preContext, writingWidthPx, writingHeightPx, callback)
                        return@submitHw
                    }
                    attachTask(
                        task = RemoteModelManager.getInstance().isModelDownloaded(m),
                        timeoutMs = CHECK_TIMEOUT_MS,
                        timeoutMessage = AppI18n.t("ai.hw.check_timeout_retry", "檢查手寫模型逾時，請重試"),
                        onSuccess = { downloaded ->
                            modelVerifiedReady = downloaded
                            if (!downloaded) {
                                runCatching {
                                    callback.onError(requestId, ERR_MODEL_NOT_DOWNLOADED, AppI18n.t("ai.hw.need_download_short", "請至設定下載繁中手寫模型 (~18 MB)"))
                                }
                                return@attachTask
                            }
                            runRecognition(requestId, genSnap, m, xs, ys, ts, strokeLens, preContext, writingWidthPx, writingHeightPx, callback)
                        },
                        onFailure = { e ->
                            runCatching { callback.onError(requestId, ERR_RECOGNITION_FAILED, e?.message ?: AppI18n.t("ai.hw.cannot_check_model", "無法檢查模型")) }
                        },
                    )
                } catch (t: Throwable) {
                    Log.e(TAG, "recognize outer exception req=$requestId: ${t.javaClass.simpleName}: ${t.message}")
                    runCatching { callback.onError(requestId, ERR_RECOGNITION_FAILED, t.message ?: AppI18n.t("ai.hw.rec_error", "辨識異常")) }
                }
            }
        }

        override fun releaseModel() {
            assertSameUid()
            mainHandler.removeCallbacks(idleShutdown)
            submitHw { closeRecognizer() }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        destroyed.set(true)
        downloading.set(false)
        mainHandler.removeCallbacksAndMessages(null)
        hwExecutor.shutdown()
        closeRecognizer()
        super.onDestroy()
    }
}

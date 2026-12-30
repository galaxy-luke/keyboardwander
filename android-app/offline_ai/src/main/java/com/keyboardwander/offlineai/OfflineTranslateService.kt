package com.keyboardwander.offlineai

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.util.Log
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ITranslateCallback
import com.keyboardwander.ipc.ITranslateService
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.TranslateLanguageCatalog
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import java.util.Collections
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Isolated 100% Offline On-Device Translation Service (android:process=":offline_ai", exported=false).
 *
 * Security & Memory Guarantees:
 *  - Physically isolated from :ime (zero ML Kit / network classes in :ime; Gate 4A/4B/4C1 enforced).
 *  - All Clearcut telemetry components are stripped in app AndroidManifest.xml.
 *  - translate() NEVER silently triggers network downloads; missing language packs return
 *    ERR_MODEL_NOT_DOWNLOADED so :ime can show a clear download + offline privacy trust prompt.
 *  - Lazily caches a single active Translator, closing previous pairs immediately and releasing
 *    after 60s idle TTL.
 */
class OfflineTranslateService : Service() {

    companion object {
        private const val TAG = "KeyboardWanderTX"
        private const val IDLE_TTL_MS = 60_000L
        private const val QUERY_TIMEOUT_MS = 15_000L
        private const val DOWNLOAD_TIMEOUT_MS = 180_000L
        private const val DELETE_TIMEOUT_MS = 20_000L
        private const val TRANSLATE_TIMEOUT_MS = 10_000L
        private const val MAX_TEXT_LEN = 1000
        const val ERR_MODEL_NOT_DOWNLOADED = 2
        const val ERR_TRANSLATE_FAILED = 3
        const val ERR_DOWNLOAD_FAILED = 4
        const val ERR_INVALID_LANG = 5
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val txExecutor = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS, LinkedBlockingQueue(),
        ThreadPoolExecutor.DiscardPolicy(),
    )
    private val lock = Any()
    private val releaseGen = AtomicLong(0L)
    private val destroyed = AtomicBoolean(false)
    private val activeDownloadCount = AtomicInteger(0)
    private val activeDownloadLangs = Collections.synchronizedSet(mutableSetOf<String>())

    private var activePairKey: String = ""
    private var activeTranslator: Translator? = null

    private val idleShutdown = Runnable {
        if (destroyed.get() || activeDownloadCount.get() > 0) return@Runnable
        submitTx { closeActiveTranslator() }
        stopSelf()
    }

    override fun onCreate() {
        super.onCreate()
        submitTx {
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

    private fun submitTx(onRejected: (() -> Unit)? = null, task: () -> Unit) {
        if (destroyed.get() || txExecutor.isShutdown) {
            onRejected?.invoke()
            return
        }
        txExecutor.execute {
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
        onError: (String) -> Unit,
    ) {
        val settled = AtomicBoolean(false)
        val timeoutRunnable = Runnable {
            if (settled.compareAndSet(false, true)) {
                submitTx(onRejected = { onError(timeoutMessage) }) {
                    onError(timeoutMessage)
                }
            }
        }
        mainHandler.postDelayed(timeoutRunnable, timeoutMs)
        task
            .addOnSuccessListener(txExecutor) { result ->
                mainHandler.removeCallbacks(timeoutRunnable)
                if (settled.compareAndSet(false, true)) {
                    onSuccess(result)
                }
            }
            .addOnFailureListener(txExecutor) { e ->
                mainHandler.removeCallbacks(timeoutRunnable)
                if (settled.compareAndSet(false, true)) {
                    onError(OfflineAiMlKitBootstrap.formatErrorSummary(e))
                }
            }
            .addOnCanceledListener(txExecutor) {
                mainHandler.removeCallbacks(timeoutRunnable)
                if (settled.compareAndSet(false, true)) {
                    onError(AppI18n.t("ai.common.cancelled", "作業已取消"))
                }
            }
    }

    private fun ensureMlKitInit(): Boolean =
        OfflineAiMlKitBootstrap.ensureMlKitContext(applicationContext)

    private fun mlKitInitErrorMessage(prefix: String): String =
        OfflineAiMlKitBootstrap.initErrorMessage(prefix, includeWorkManager = false)

    private fun mapToMlKitLang(code: String?): String? = when (code) {
        "zh" -> TranslateLanguage.CHINESE
        "en" -> TranslateLanguage.ENGLISH
        "ja" -> TranslateLanguage.JAPANESE
        "ko" -> TranslateLanguage.KOREAN
        "th" -> TranslateLanguage.THAI
        "vi" -> TranslateLanguage.VIETNAMESE
        "fr" -> TranslateLanguage.FRENCH
        "de" -> TranslateLanguage.GERMAN
        "es" -> TranslateLanguage.SPANISH
        "id" -> TranslateLanguage.INDONESIAN
        else -> null
    }

    private fun requiredModelCodesForPair(src: String, dst: String): List<String> {
        // ML Kit pivots via English (en is bundled/auto-present once any model is present,
        // and downloading explicit en/non-en models ensures 100% offline readiness).
        val set = LinkedHashSet<String>()
        if (src != "en") set.add(src)
        if (dst != "en") set.add(dst)
        // Always include en when translating to/from en so checkPairReady is deterministic
        if (src == "en" || dst == "en") set.add("en")
        return set.toList()
    }

    private fun closeActiveTranslator() {
        synchronized(lock) {
            releaseGen.incrementAndGet()
            runCatching { activeTranslator?.close() }
            activeTranslator = null
            activePairKey = ""
        }
    }

    private fun rescheduleIdle() {
        mainHandler.removeCallbacks(idleShutdown)
        if (!destroyed.get() && activeDownloadCount.get() == 0) {
            mainHandler.postDelayed(idleShutdown, IDLE_TTL_MS)
        }
    }

    private fun queryDownloadedCodes(onResult: (Set<String>) -> Unit, onFail: (String) -> Unit) {
        if (!ensureMlKitInit()) {
            onFail(mlKitInitErrorMessage(AppI18n.t("ai.mlkit.init_failed", "ML Kit 初始化失敗")))
            return
        }
        try {
            val task = RemoteModelManager.getInstance()
                .getDownloadedModels(TranslateRemoteModel::class.java)
            attachTask(
                task = task,
                timeoutMs = QUERY_TIMEOUT_MS,
                timeoutMessage = AppI18n.t("ai.tx.query_timeout", "查詢已下載語言逾時，請稍後再試"),
                onSuccess = { models ->
                    val codes = models.mapNotNull { it.language }.toSet()
                    onResult(codes)
                },
                onError = { msg -> onFail(msg) },
            )
        } catch (t: Throwable) {
            Log.e(TAG, "queryDownloadedCodes threw synchronously", t)
            onFail(AppI18n.tf("ai.tx.query_failed", "查詢已下載語言失敗 ({err})", "err" to OfflineAiMlKitBootstrap.formatErrorSummary(t)))
        }
    }

    private val binder = object : ITranslateService.Stub() {
        private fun assertSameUid() {
            if (Binder.getCallingUid() != Process.myUid()) {
                throw SecurityException("Unauthorized cross-UID call to OfflineTranslateService")
            }
        }

        override fun listDownloadedModels(callback: ITranslateCallback?) {
            assertSameUid()
            if (callback == null) return
            rescheduleIdle()
            submitTx(
                onRejected = { runCatching { callback.onError(0L, ERR_TRANSLATE_FAILED, AppI18n.t("ai.tx.service_stopped", "翻譯服務已停止")) } },
            ) {
                queryDownloadedCodes(
                    onResult = { codes ->
                        val supported = codes.filter { TranslateLanguageCatalog.isValidCode(it) }.toTypedArray()
                        runCatching { callback.onDownloadedModels(supported) }
                    },
                    onFail = { msg ->
                        runCatching { callback.onError(0L, ERR_TRANSLATE_FAILED, msg) }
                    },
                )
            }
        }

        override fun checkPairReady(sourceLang: String?, targetLang: String?, callback: ITranslateCallback?) {
            assertSameUid()
            if (callback == null) return
            val src = sourceLang.orEmpty()
            val dst = targetLang.orEmpty()
            if (mapToMlKitLang(src) == null || mapToMlKitLang(dst) == null) {
                runCatching { callback.onError(0L, ERR_INVALID_LANG, AppI18n.t("ai.tx.unsupported_code", "不支援的語言代碼")) }
                return
            }
            rescheduleIdle()
            submitTx(
                onRejected = { runCatching { callback.onError(0L, ERR_TRANSLATE_FAILED, AppI18n.t("ai.tx.service_stopped", "翻譯服務已停止")) } },
            ) {
                queryDownloadedCodes(
                    onResult = { downloaded ->
                        val needed = requiredModelCodesForPair(src, dst)
                        val missing = needed.filter { it !in downloaded }
                        runCatching {
                            callback.onPairStatus(src, dst, missing.isEmpty(), missing.toTypedArray())
                        }
                    },
                    onFail = { msg ->
                        runCatching { callback.onError(0L, ERR_TRANSLATE_FAILED, msg) }
                    },
                )
            }
        }

        override fun downloadLanguage(langCode: String?, callback: ITranslateCallback?) {
            assertSameUid()
            val code = langCode.orEmpty()
            val mlLang = mapToMlKitLang(code)
            if (mlLang == null) {
                runCatching { callback?.onError(0L, ERR_INVALID_LANG, AppI18n.tf("ai.tx.unsupported_lang", "不支援的語言：{code}", "code" to code)) }
                return
            }
            if (!activeDownloadLangs.add(code)) {
                runCatching { callback?.onError(0L, ERR_DOWNLOAD_FAILED, AppI18n.t("ai.tx.download_in_progress", "語言包正在下載中，請稍候")) }
                return
            }
            activeDownloadCount.incrementAndGet()
            mainHandler.removeCallbacks(idleShutdown)
            val released = AtomicBoolean(false)
            fun releaseDownloadSlot() {
                if (released.compareAndSet(false, true)) {
                    activeDownloadLangs.remove(code)
                    activeDownloadCount.decrementAndGet()
                    rescheduleIdle()
                }
            }
            submitTx(
                onRejected = {
                    releaseDownloadSlot()
                    runCatching { callback?.onError(0L, ERR_DOWNLOAD_FAILED, AppI18n.t("ai.tx.service_stopped", "翻譯服務已停止")) }
                },
            ) {
                if (!ensureMlKitInit()) {
                    releaseDownloadSlot()
                    runCatching {
                        callback?.onError(0L, ERR_DOWNLOAD_FAILED, mlKitInitErrorMessage(AppI18n.t("ai.tx.module_init_failed", "翻譯模組初始化失敗")))
                    }
                    return@submitTx
                }
                try {
                    val model = TranslateRemoteModel.Builder(mlLang).build()
                    val conditions = DownloadConditions.Builder().build()
                    val task = RemoteModelManager.getInstance().download(model, conditions)
                    attachTask(
                        task = task,
                        timeoutMs = DOWNLOAD_TIMEOUT_MS,
                        timeoutMessage = AppI18n.t("ai.tx.download_timeout", "翻譯包下載逾時，請確認網路後重試"),
                        onSuccess = {
                            Log.i(TAG, "Offline translate model downloaded: $code")
                            releaseDownloadSlot()
                            runCatching { callback?.onDownloadStatus(code, true, AppI18n.t("ai.common.downloaded_ready", "已下載就緒")) }
                        },
                        onError = { msg ->
                            Log.e(TAG, "Download failed ($code): $msg")
                            releaseDownloadSlot()
                            runCatching { callback?.onError(0L, ERR_DOWNLOAD_FAILED, msg) }
                        },
                    )
                } catch (t: Throwable) {
                    Log.e(TAG, "Download threw synchronously ($code)", t)
                    releaseDownloadSlot()
                    runCatching {
                        callback?.onError(
                            0L,
                            ERR_DOWNLOAD_FAILED,
                            OfflineAiMlKitBootstrap.formatErrorSummary(t),
                        )
                    }
                }
            }
        }

        override fun deleteLanguage(langCode: String?, callback: ITranslateCallback?) {
            assertSameUid()
            val code = langCode.orEmpty()
            val mlLang = mapToMlKitLang(code)
            if (mlLang == null) {
                runCatching { callback?.onError(0L, ERR_INVALID_LANG, AppI18n.tf("ai.tx.unsupported_lang", "不支援的語言：{code}", "code" to code)) }
                return
            }
            if (activeDownloadLangs.contains(code)) {
                runCatching { callback?.onError(0L, ERR_TRANSLATE_FAILED, AppI18n.t("ai.tx.delete_while_downloading", "語言包下載中，請稍後再刪除")) }
                return
            }
            mainHandler.removeCallbacks(idleShutdown)
            submitTx(
                onRejected = {
                    rescheduleIdle()
                    runCatching { callback?.onError(0L, ERR_TRANSLATE_FAILED, AppI18n.t("ai.tx.service_stopped", "翻譯服務已停止")) }
                },
            ) {
                if (!ensureMlKitInit()) {
                    rescheduleIdle()
                    runCatching {
                        callback?.onError(0L, ERR_TRANSLATE_FAILED, mlKitInitErrorMessage(AppI18n.t("ai.tx.module_init_failed", "翻譯模組初始化失敗")))
                    }
                    return@submitTx
                }
                try {
                    closeActiveTranslator()
                    val model = TranslateRemoteModel.Builder(mlLang).build()
                    val task = RemoteModelManager.getInstance().deleteDownloadedModel(model)
                    attachTask(
                        task = task,
                        timeoutMs = DELETE_TIMEOUT_MS,
                        timeoutMessage = AppI18n.t("ai.tx.delete_timeout", "移除翻譯包逾時，請稍後再試"),
                        onSuccess = {
                            rescheduleIdle()
                            runCatching { callback?.onDownloadStatus(code, false, AppI18n.t("ai.tx.removed", "已移除")) }
                        },
                        onError = { msg ->
                            rescheduleIdle()
                            runCatching { callback?.onError(0L, ERR_TRANSLATE_FAILED, msg) }
                        },
                    )
                } catch (t: Throwable) {
                    Log.e(TAG, "deleteLanguage threw synchronously ($code)", t)
                    rescheduleIdle()
                    runCatching {
                        callback?.onError(0L, ERR_TRANSLATE_FAILED, OfflineAiMlKitBootstrap.formatErrorSummary(t))
                    }
                }
            }
        }

        override fun translate(
            requestId: Long,
            sourceLang: String?,
            targetLang: String?,
            text: String?,
            callback: ITranslateCallback?,
        ) {
            assertSameUid()
            if (callback == null) return
            val src = sourceLang.orEmpty()
            val dst = targetLang.orEmpty()
            val clean = text.orEmpty().take(MAX_TEXT_LEN)
            if (clean.isEmpty()) {
                runCatching { callback.onTranslated(requestId, src, dst, "") }
                return
            }
            val mlSrc = mapToMlKitLang(src)
            val mlDst = mapToMlKitLang(dst)
            if (mlSrc == null || mlDst == null) {
                runCatching { callback.onError(requestId, ERR_INVALID_LANG, AppI18n.t("ai.tx.unsupported_pair", "不支援的語言配對")) }
                return
            }
            if (src == dst) {
                runCatching { callback.onTranslated(requestId, src, dst, clean) }
                return
            }
            rescheduleIdle()
            submitTx(
                onRejected = { runCatching { callback.onError(requestId, ERR_TRANSLATE_FAILED, AppI18n.t("ai.tx.service_stopped", "翻譯服務已停止")) } },
            ) {
                queryDownloadedCodes(
                    onResult = { downloaded ->
                        val missing = requiredModelCodesForPair(src, dst).filter { it !in downloaded }
                        if (missing.isNotEmpty()) {
                            runCatching {
                                callback.onPairStatus(src, dst, false, missing.toTypedArray())
                                callback.onError(requestId, ERR_MODEL_NOT_DOWNLOADED, missing.joinToString(","))
                            }
                            return@queryDownloadedCodes
                        }
                        val genAtDispatch: Long
                        val task = try {
                            synchronized(lock) {
                                val pairKey = "$mlSrc->$mlDst"
                                if (activeTranslator == null || activePairKey != pairKey) {
                                    runCatching { activeTranslator?.close() }
                                    val opts = TranslatorOptions.Builder()
                                        .setSourceLanguage(mlSrc)
                                        .setTargetLanguage(mlDst)
                                        .build()
                                    activeTranslator = Translation.getClient(opts)
                                    activePairKey = pairKey
                                }
                                genAtDispatch = releaseGen.get()
                                activeTranslator!!.translate(clean)
                            }
                        } catch (t: Throwable) {
                            Log.e(TAG, "translate threw synchronously", t)
                            runCatching {
                                callback.onError(
                                    requestId,
                                    ERR_TRANSLATE_FAILED,
                                    OfflineAiMlKitBootstrap.formatErrorSummary(t),
                                )
                            }
                            return@queryDownloadedCodes
                        }
                        attachTask(
                            task = task,
                            timeoutMs = TRANSLATE_TIMEOUT_MS,
                            timeoutMessage = AppI18n.t("ai.tx.translate_timeout", "離線翻譯逾時，請重試"),
                            onSuccess = { out ->
                                if (releaseGen.get() == genAtDispatch) {
                                    runCatching { callback.onTranslated(requestId, src, dst, out.orEmpty()) }
                                }
                            },
                            onError = { msg ->
                                if (releaseGen.get() == genAtDispatch) {
                                    runCatching { callback.onError(requestId, ERR_TRANSLATE_FAILED, msg) }
                                }
                            },
                        )
                    },
                    onFail = { msg ->
                        runCatching { callback.onError(requestId, ERR_TRANSLATE_FAILED, msg) }
                    },
                )
            }
        }

        override fun releaseTranslators() {
            assertSameUid()
            submitTx { closeActiveTranslator() }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        destroyed.set(true)
        mainHandler.removeCallbacksAndMessages(null)
        releaseGen.incrementAndGet()
        activeDownloadLangs.clear()
        activeDownloadCount.set(0)
        txExecutor.shutdown()
        closeActiveTranslator()
        super.onDestroy()
    }
}

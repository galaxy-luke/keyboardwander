package com.keyboardwander.offlineai

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.util.Log
import androidx.work.Configuration
import androidx.work.WorkManager
import com.keyboardwander.ipc.ITranslateCallback
import com.keyboardwander.ipc.ITranslateService
import com.keyboardwander.ipc.TranslateLanguageCatalog
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.common.sdkinternal.MlKitContext
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import java.util.concurrent.Executors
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
        private const val MAX_TEXT_LEN = 1000
        const val ERR_MODEL_NOT_DOWNLOADED = 2
        const val ERR_TRANSLATE_FAILED = 3
        const val ERR_DOWNLOAD_FAILED = 4
        const val ERR_INVALID_LANG = 5
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val txExecutor = Executors.newSingleThreadExecutor()
    private val lock = Any()
    private val releaseGen = AtomicLong(0L)

    @Volatile private var mlKitInitialized = false
    private var activePairKey: String = ""
    private var activeTranslator: Translator? = null

    private val idleShutdown = Runnable {
        txExecutor.execute { closeActiveTranslator() }
        stopSelf()
    }

    override fun onCreate() {
        super.onCreate()
        txExecutor.execute { ensureMlKitInit() }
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
                true
            } catch (t: Throwable) {
                Log.e(TAG, "MlKitContext init failed: ${t.javaClass.simpleName}: ${t.message}")
                false
            }
        }
    }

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
        mainHandler.postDelayed(idleShutdown, IDLE_TTL_MS)
    }

    private fun queryDownloadedCodes(onResult: (Set<String>) -> Unit, onFail: (String) -> Unit) {
        if (!ensureMlKitInit()) {
            onFail("ML Kit 初始化失敗")
            return
        }
        RemoteModelManager.getInstance()
            .getDownloadedModels(TranslateRemoteModel::class.java)
            .addOnSuccessListener(txExecutor) { models ->
                val codes = models.mapNotNull { it.language }.toSet()
                onResult(codes)
            }
            .addOnFailureListener(txExecutor) { e ->
                onFail(e.message ?: "查詢已下載語言失敗")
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
            txExecutor.execute {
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
                runCatching { callback.onError(0L, ERR_INVALID_LANG, "不支援的語言代碼") }
                return
            }
            rescheduleIdle()
            txExecutor.execute {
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
                runCatching { callback?.onError(0L, ERR_INVALID_LANG, "不支援的語言：$code") }
                return
            }
            mainHandler.removeCallbacks(idleShutdown)
            txExecutor.execute {
                if (!ensureMlKitInit()) {
                    runCatching { callback?.onError(0L, ERR_DOWNLOAD_FAILED, "翻譯模組初始化失敗") }
                    return@execute
                }
                val model = TranslateRemoteModel.Builder(mlLang).build()
                val conditions = DownloadConditions.Builder().build()
                RemoteModelManager.getInstance()
                    .download(model, conditions)
                    .addOnSuccessListener(txExecutor) {
                        Log.i(TAG, "Offline translate model downloaded: $code")
                        runCatching { callback?.onDownloadStatus(code, true, "已下載就緒") }
                        rescheduleIdle()
                    }
                    .addOnFailureListener(txExecutor) { e ->
                        Log.e(TAG, "Download failed ($code): ${e.message}")
                        runCatching {
                            callback?.onError(0L, ERR_DOWNLOAD_FAILED, e.message ?: "請確認網路連線後重試")
                        }
                        rescheduleIdle()
                    }
            }
        }

        override fun deleteLanguage(langCode: String?, callback: ITranslateCallback?) {
            assertSameUid()
            val code = langCode.orEmpty()
            val mlLang = mapToMlKitLang(code) ?: return
            txExecutor.execute {
                if (!ensureMlKitInit()) return@execute
                closeActiveTranslator()
                val model = TranslateRemoteModel.Builder(mlLang).build()
                RemoteModelManager.getInstance()
                    .deleteDownloadedModel(model)
                    .addOnSuccessListener(txExecutor) {
                        runCatching { callback?.onDownloadStatus(code, false, "已移除") }
                    }
                    .addOnFailureListener(txExecutor) { e ->
                        runCatching { callback?.onError(0L, ERR_TRANSLATE_FAILED, e.message ?: "移除失敗") }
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
                runCatching { callback.onError(requestId, ERR_INVALID_LANG, "不支援的語言配對") }
                return
            }
            if (src == dst) {
                runCatching { callback.onTranslated(requestId, src, dst, clean) }
                return
            }
            rescheduleIdle()
            txExecutor.execute {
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
                        val task = synchronized(lock) {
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
                        task
                            .addOnSuccessListener(txExecutor) { out ->
                                if (releaseGen.get() == genAtDispatch) {
                                    runCatching { callback.onTranslated(requestId, src, dst, out.orEmpty()) }
                                }
                            }
                            .addOnFailureListener(txExecutor) { e ->
                                if (releaseGen.get() == genAtDispatch) {
                                    runCatching {
                                        callback.onError(
                                            requestId,
                                            ERR_TRANSLATE_FAILED,
                                            e.message ?: "翻譯失敗",
                                        )
                                    }
                                }
                            }
                    },
                    onFail = { msg ->
                        runCatching { callback.onError(requestId, ERR_TRANSLATE_FAILED, msg) }
                    },
                )
            }
        }

        override fun releaseTranslators() {
            assertSameUid()
            txExecutor.execute { closeActiveTranslator() }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        mainHandler.removeCallbacks(idleShutdown)
        releaseGen.incrementAndGet()
        runCatching { txExecutor.execute { closeActiveTranslator() } }
        txExecutor.shutdown()
        super.onDestroy()
    }
}

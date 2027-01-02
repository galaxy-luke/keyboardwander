package com.keyboardwander.settings

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.StatFs
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.IHandwritingCallback
import com.keyboardwander.ipc.IHandwritingService
import com.keyboardwander.ipc.ITranslateCallback
import com.keyboardwander.ipc.ITranslateService
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.OfflineModelRegistry
import com.keyboardwander.ipc.TranslateLanguageCatalog
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Pure Kotlin storage space abstraction (for JVM unit testing without StatFs).
 */
interface AvailableSpaceProvider {
    fun availableBytes(): Long
}

/**
 * Pure Kotlin voice pack download/storage abstraction wrapping [VoiceModelDownloader].
 */
interface VoiceDownloadGateway {
    fun isZipformerCtcInstalled(): Boolean
    fun isFireRedCtcInstalled(): Boolean
    fun isDownloading(): Boolean
    fun isCancelling(): Boolean
    fun activeDownloadPack(): VoiceModelDownloader.Pack?
    fun currentProgress(): VoiceModelDownloader.ProgressSnapshot?
    fun setListener(callback: VoiceModelDownloader.Callback?)
    fun clearListener(callback: VoiceModelDownloader.Callback)
    fun startDownload(
        pack: VoiceModelDownloader.Pack,
        notifyBackgroundProgress: Boolean,
        callback: VoiceModelDownloader.Callback,
    ): Boolean
    fun cancelActiveDownload()
    fun deletePack(pack: VoiceModelDownloader.Pack): Boolean
}

/**
 * Pure Kotlin handwriting service abstraction wrapping [IHandwritingService] AIDL.
 */
interface HandwritingGateway {
    interface Listener {
        fun onModelStatus(downloaded: Boolean, detail: String?)
        fun onError(message: String)
        fun onServiceDisconnected()
        fun onBindingDied()
    }

    fun setListener(listener: Listener?)
    fun checkModelReady(): Boolean
    fun downloadModel(): Boolean
    fun deleteModel(): Boolean
    fun unbind()
}

/**
 * Pure Kotlin translation service abstraction wrapping [ITranslateService] AIDL.
 */
interface TranslateGateway {
    interface Listener {
        fun onDownloadedModels(langCodes: Set<String>)
        fun onDownloadStatus(langCode: String, downloaded: Boolean, detail: String?)
        fun onError(message: String)
        fun onServiceDisconnected()
        fun onBindingDied()
    }

    fun setListener(listener: Listener?)
    fun listDownloadedModels(): Boolean
    fun downloadLanguage(langCode: String): Boolean
    fun deleteLanguage(langCode: String): Boolean
    fun unbind()
}

/**
 * Synchronizes active voice engine selection when auto-selecting a downloaded pack or
 * falling back after deleting an active pack.
 */
interface VoicePrefsAdapter {
    fun currentVoiceEngineMode(): Int
    fun updateVoiceEngineMode(newMode: Int)
}

enum class VoiceDownloadStatus {
    IDLE,
    DOWNLOADING,
    CANCELLING,
}

data class VoiceDownloadState(
    val zipformerCtcInstalled: Boolean = false,
    val fireRedCtcInstalled: Boolean = false,
    val status: VoiceDownloadStatus = VoiceDownloadStatus.IDLE,
    val activePack: VoiceModelDownloader.Pack? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val statusLine: String = "",
    val lastError: String? = null,
    val lastSuccessPack: VoiceModelDownloader.Pack? = null,
) {
    val isBusy: Boolean
        get() = status != VoiceDownloadStatus.IDLE

    val isCancelling: Boolean
        get() = status == VoiceDownloadStatus.CANCELLING

    val installedCount: Int
        get() = (if (zipformerCtcInstalled) 1 else 0) +
            (if (fireRedCtcInstalled) 1 else 0)

    val anyInstalled: Boolean
        get() = zipformerCtcInstalled || fireRedCtcInstalled

    fun isPackInstalled(pack: VoiceModelDownloader.Pack): Boolean = when (pack) {
        VoiceModelDownloader.Pack.ZIPFORMER_CTC_ZH -> zipformerCtcInstalled
        VoiceModelDownloader.Pack.FIRERED_ASR2_CTC -> fireRedCtcInstalled
    }
}

data class HandwritingDownloadState(
    val modelDownloaded: Boolean = false,
    val inFlight: Boolean = false,
    val statusChecked: Boolean = false,
    val statusLine: String = AppI18n.t("hw.status.checking", "正在檢查離線手寫模型狀態…"),
    val lastError: String? = null,
)

data class TranslateDownloadState(
    val modelsLoaded: Boolean = false,
    val downloadedLangs: Set<String> = emptySet(),
    val activeLangCode: String? = null,
    val pendingQueue: List<String> = emptyList(),
    val failedLangCode: String? = null,
    val failedBatchRemaining: List<String> = emptyList(),
    val lastError: String? = null,
    val lastCompletedLangCode: String? = null,
) {
    val isDownloading: Boolean
        get() = activeLangCode != null

    val missingBasicFourLangs: List<String>
        get() = DownloadStateMachine.BASIC_FOUR_LANGS.filter { it !in downloadedLangs }

    val canStartBasicFourBatch: Boolean
        get() = modelsLoaded && !isDownloading && missingBasicFourLangs.isNotEmpty()

    val remainingRetryCount: Int
        get() = failedBatchRemaining.size

    fun isLangInstalled(code: String): Boolean = code in downloadedLangs

    fun isLangDownloading(code: String): Boolean = activeLangCode == code
}

data class DownloadUiState(
    val voice: VoiceDownloadState = VoiceDownloadState(),
    val handwriting: HandwritingDownloadState = HandwritingDownloadState(),
    val translate: TranslateDownloadState = TranslateDownloadState(),
)

/**
 * Pure Kotlin state machine coordinating Voice, Handwriting, and Translation model downloads.
 * Zero Android dependencies so all transitions can be verified in pure JVM unit tests.
 */
class DownloadStateMachine(
    private val voiceGateway: VoiceDownloadGateway,
    private val handwritingGateway: HandwritingGateway,
    private val translateGateway: TranslateGateway,
    private val spaceProvider: AvailableSpaceProvider,
    private val voicePrefsAdapter: VoicePrefsAdapter,
) {
    private val lock = Any()
    private val listeners = CopyOnWriteArrayList<(DownloadUiState) -> Unit>()

    @Volatile
    private var state: DownloadUiState = DownloadUiState()

    private var pendingSelectOnCompletePack: VoiceModelDownloader.Pack? = null
    private var voiceDownloadGen: Long = 0L
    private var hwPendingOperation: Boolean = false

    val currentState: DownloadUiState
        get() = state

    private fun makeVoiceCallback(gen: Long): VoiceModelDownloader.Callback = object : VoiceModelDownloader.Callback {
        private fun isStaleCallback(pack: VoiceModelDownloader.Pack): Boolean = synchronized(lock) {
            if (gen > 0L) {
                gen != voiceDownloadGen
            } else {
                state.voice.isBusy && state.voice.activePack != null && state.voice.activePack != pack
            }
        }

        override fun onProgress(
            pack: VoiceModelDownloader.Pack,
            downloadedBytes: Long,
            totalBytes: Long,
            statusLine: String,
        ) {
            if (isStaleCallback(pack)) return
            updateState { cur ->
                val nextStatus = if (cur.voice.status == VoiceDownloadStatus.CANCELLING || voiceGateway.isCancelling()) {
                    VoiceDownloadStatus.CANCELLING
                } else {
                    VoiceDownloadStatus.DOWNLOADING
                }
                cur.copy(
                    voice = cur.voice.copy(
                        status = nextStatus,
                        activePack = pack,
                        downloadedBytes = downloadedBytes,
                        totalBytes = totalBytes,
                        statusLine = statusLine,
                        lastError = null,
                    ),
                )
            }
        }

        override fun onSuccess(pack: VoiceModelDownloader.Pack) {
            val shouldSelect = synchronized(lock) {
                if (gen > 0L && gen != voiceDownloadGen) return
                if (gen == 0L && state.voice.isBusy && state.voice.activePack != null && state.voice.activePack != pack) return
                val match = pendingSelectOnCompletePack == pack
                pendingSelectOnCompletePack = null
                match
            }
            val zipformerCtcReady = voiceGateway.isZipformerCtcInstalled()
            val fireRedCtcReady = voiceGateway.isFireRedCtcInstalled()
            updateState { cur ->
                cur.copy(
                    voice = cur.voice.copy(
                        zipformerCtcInstalled = zipformerCtcReady,
                        fireRedCtcInstalled = fireRedCtcReady,
                        status = VoiceDownloadStatus.IDLE,
                        activePack = null,
                        downloadedBytes = 0L,
                        totalBytes = 0L,
                        statusLine = AppI18n.tf(
                            "voice.dl.status_done",
                            "{name} 下載並通過 SHA-512 驗證完成",
                            "name" to pack.localizedDisplayName(),
                        ),
                        lastError = null,
                        lastSuccessPack = pack,
                    ),
                )
            }
            if (shouldSelect) {
                voicePrefsAdapter.updateVoiceEngineMode(pack.engineMode)
            }
        }

        override fun onCancelled(pack: VoiceModelDownloader.Pack) {
            synchronized(lock) {
                if (gen > 0L && gen != voiceDownloadGen) return
                if (gen == 0L && state.voice.isBusy && state.voice.activePack != null && state.voice.activePack != pack) return
                pendingSelectOnCompletePack = null
            }
            val zipformerCtcReady = voiceGateway.isZipformerCtcInstalled()
            val fireRedCtcReady = voiceGateway.isFireRedCtcInstalled()
            updateState { cur ->
                cur.copy(
                    voice = cur.voice.copy(
                        zipformerCtcInstalled = zipformerCtcReady,
                        fireRedCtcInstalled = fireRedCtcReady,
                        status = VoiceDownloadStatus.IDLE,
                        activePack = null,
                        downloadedBytes = 0L,
                        totalBytes = 0L,
                        statusLine = AppI18n.t("voice.dl.status_cancelled", "已取消下載並清除所有暫存檔案。"),
                        lastError = null,
                    ),
                )
            }
        }

        override fun onError(pack: VoiceModelDownloader.Pack, message: String) {
            synchronized(lock) {
                if (gen > 0L && gen != voiceDownloadGen) return
                if (gen == 0L && state.voice.isBusy && state.voice.activePack != null && state.voice.activePack != pack) return
                pendingSelectOnCompletePack = null
            }
            val zipformerCtcReady = voiceGateway.isZipformerCtcInstalled()
            val fireRedCtcReady = voiceGateway.isFireRedCtcInstalled()
            updateState { cur ->
                cur.copy(
                    voice = cur.voice.copy(
                        zipformerCtcInstalled = zipformerCtcReady,
                        fireRedCtcInstalled = fireRedCtcReady,
                        status = VoiceDownloadStatus.IDLE,
                        activePack = null,
                        downloadedBytes = 0L,
                        totalBytes = 0L,
                        statusLine = "",
                        lastError = message,
                    ),
                )
            }
        }
    }

    private val voiceCallback = makeVoiceCallback(gen = 0L)

    private val hwListener = object : HandwritingGateway.Listener {
        override fun onModelStatus(downloaded: Boolean, detail: String?) {
            synchronized(lock) { hwPendingOperation = false }
            updateState { cur ->
                cur.copy(
                    handwriting = cur.handwriting.copy(
                        modelDownloaded = downloaded,
                        inFlight = false,
                        statusChecked = true,
                        statusLine = detail ?: if (downloaded) {
                            AppI18n.t("hw.status.ready_short", "已下載就緒")
                        } else {
                            AppI18n.t("common.not_downloaded", "未下載")
                        },
                        lastError = null,
                    ),
                )
            }
        }

        override fun onError(message: String) {
            synchronized(lock) { hwPendingOperation = false }
            updateState { cur ->
                cur.copy(
                    handwriting = cur.handwriting.copy(
                        inFlight = false,
                        statusChecked = true,
                        statusLine = "",
                        lastError = message,
                    ),
                )
            }
        }

        override fun onServiceDisconnected() {
            handleHwConnectionLoss(AppI18n.t("hw.err.disconnected", "離線手寫服務連線中斷，請重試"))
        }

        override fun onBindingDied() {
            handleHwConnectionLoss(AppI18n.t("hw.err.binding_died", "離線手寫服務繫結已終止，請重試"))
        }
    }

    private val txListener = object : TranslateGateway.Listener {
        override fun onDownloadedModels(langCodes: Set<String>) {
            val validCodes = langCodes.filter { TranslateLanguageCatalog.isValidCode(it) }.toSet()
            updateState { cur ->
                cur.copy(
                    translate = cur.translate.copy(
                        modelsLoaded = true,
                        downloadedLangs = validCodes,
                        lastError = null,
                    ),
                )
            }
        }

        override fun onDownloadStatus(langCode: String, downloaded: Boolean, detail: String?) {
            if (!downloaded) {
                updateState { cur ->
                    cur.copy(
                        translate = cur.translate.copy(
                            downloadedLangs = cur.translate.downloadedLangs - langCode,
                        ),
                    )
                }
                return
            }

            var nextLang: String? = null
            var nextRemaining: List<String> = emptyList()
            updateState { cur ->
                val updatedSet = cur.translate.downloadedLangs + langCode
                if (cur.translate.activeLangCode == langCode) {
                    val queue = cur.translate.pendingQueue
                    nextLang = queue.firstOrNull()
                    nextRemaining = if (nextLang != null) queue.drop(1) else emptyList()
                    cur.copy(
                        translate = cur.translate.copy(
                            downloadedLangs = updatedSet,
                            activeLangCode = nextLang,
                            pendingQueue = nextRemaining,
                            lastCompletedLangCode = langCode,
                            lastError = null,
                        ),
                    )
                } else {
                    cur.copy(
                        translate = cur.translate.copy(
                            downloadedLangs = updatedSet,
                            lastCompletedLangCode = langCode,
                        ),
                    )
                }
            }

            val toStart = nextLang
            if (toStart != null) {
                val started = translateGateway.downloadLanguage(toStart)
                if (!started) {
                    val stillActive = synchronized(lock) { state.translate.activeLangCode == toStart }
                    if (stillActive) {
                        failActiveTranslateQueue(
                            langCode = toStart,
                            rawMessage = AppI18n.t("tx.err.start_failed", "無法啟動語言包下載"),
                        )
                    }
                }
            }
        }

        override fun onError(message: String) {
            val failedLang = synchronized(lock) { state.translate.activeLangCode }
            failActiveTranslateQueue(failedLang, message)
        }

        override fun onServiceDisconnected() {
            val (failedLang, loaded) = synchronized(lock) {
                state.translate.activeLangCode to state.translate.modelsLoaded
            }
            if (failedLang != null || !loaded) {
                failActiveTranslateQueue(failedLang, AppI18n.t("tx.err.disconnected", "離線翻譯服務連線中斷，請重試"))
            }
        }

        override fun onBindingDied() {
            val (failedLang, loaded) = synchronized(lock) {
                state.translate.activeLangCode to state.translate.modelsLoaded
            }
            if (failedLang != null || !loaded) {
                failActiveTranslateQueue(failedLang, AppI18n.t("tx.err.binding_died", "離線翻譯服務繫結已終止，請重試"))
            }
        }
    }

    fun addListener(listener: (DownloadUiState) -> Unit, emitCurrent: Boolean = true) {
        listeners.addIfAbsent(listener)
        if (emitCurrent) {
            listener(state)
        }
    }

    fun removeListener(listener: (DownloadUiState) -> Unit) {
        listeners.remove(listener)
    }

    fun attach() {
        handwritingGateway.setListener(hwListener)
        translateGateway.setListener(txListener)
        voiceGateway.setListener(voiceCallback)
        refreshVoiceState()
    }

    fun detach() {
        voiceGateway.clearListener(voiceCallback)
        handwritingGateway.setListener(null)
        translateGateway.setListener(null)
        handwritingGateway.unbind()
        translateGateway.unbind()
    }

    fun unbindIdleMlKitServices() {
        val hwBusy = synchronized(lock) { state.handwriting.inFlight || hwPendingOperation }
        if (!hwBusy) {
            handwritingGateway.unbind()
        }
        val txBusy = synchronized(lock) { state.translate.isDownloading }
        if (!txBusy) {
            translateGateway.unbind()
        }
    }

    fun refreshVoiceState() {
        val zipformerCtcReady = voiceGateway.isZipformerCtcInstalled()
        val fireRedCtcReady = voiceGateway.isFireRedCtcInstalled()
        val isDownloading = voiceGateway.isDownloading()
        val isCancelling = voiceGateway.isCancelling()
        val activePack = voiceGateway.activeDownloadPack()
        val snap = voiceGateway.currentProgress()

        updateState { cur ->
            val nextVoice = if (isDownloading) {
                val pack = snap?.pack ?: activePack ?: cur.voice.activePack
                cur.voice.copy(
                    zipformerCtcInstalled = zipformerCtcReady,
                    fireRedCtcInstalled = fireRedCtcReady,
                    status = if (isCancelling) VoiceDownloadStatus.CANCELLING else VoiceDownloadStatus.DOWNLOADING,
                    activePack = pack,
                    downloadedBytes = snap?.downloadedBytes ?: cur.voice.downloadedBytes,
                    totalBytes = snap?.totalBytes ?: pack?.totalBytes ?: cur.voice.totalBytes,
                    statusLine = if (isCancelling) {
                        AppI18n.t("voice.dl.status_cancelling", "正在取消下載並清理暫存檔…")
                    } else {
                        snap?.statusLine ?: cur.voice.statusLine
                    },
                    lastError = null,
                )
            } else {
                cur.voice.copy(
                    zipformerCtcInstalled = zipformerCtcReady,
                    fireRedCtcInstalled = fireRedCtcReady,
                    status = VoiceDownloadStatus.IDLE,
                    activePack = null,
                    downloadedBytes = 0L,
                    totalBytes = 0L,
                )
            }
            cur.copy(voice = nextVoice)
        }
    }

    fun startVoiceDownload(
        pack: VoiceModelDownloader.Pack,
        selectOnComplete: Boolean = true,
        notifyBackgroundProgress: Boolean = true,
    ): Boolean {
        val gen = synchronized(lock) {
            if (state.voice.isBusy || voiceGateway.isDownloading()) return false
            pendingSelectOnCompletePack = if (selectOnComplete) pack else null
            ++voiceDownloadGen
        }
        updateState { cur ->
            cur.copy(
                voice = cur.voice.copy(
                    status = VoiceDownloadStatus.DOWNLOADING,
                    activePack = pack,
                    downloadedBytes = 0L,
                    totalBytes = pack.totalBytes,
                    statusLine = AppI18n.t("voice.dl.status_connecting", "正在建立 HTTPS 加密連線…"),
                    lastError = null,
                    lastSuccessPack = null,
                ),
            )
        }
        val started = voiceGateway.startDownload(pack, notifyBackgroundProgress, makeVoiceCallback(gen))
        if (!started) {
            synchronized(lock) {
                if (voiceDownloadGen == gen) {
                    pendingSelectOnCompletePack = null
                }
            }
            updateState { cur ->
                cur.copy(
                    voice = cur.voice.copy(
                        status = VoiceDownloadStatus.IDLE,
                        activePack = null,
                        downloadedBytes = 0L,
                        totalBytes = 0L,
                        statusLine = "",
                    ),
                )
            }
        }
        return started
    }

    fun cancelVoiceDownload() {
        val canCancel = synchronized(lock) {
            state.voice.status == VoiceDownloadStatus.DOWNLOADING || voiceGateway.isDownloading()
        }
        if (!canCancel) return
        updateState { cur ->
            if (cur.voice.status == VoiceDownloadStatus.IDLE && !voiceGateway.isDownloading()) {
                cur
            } else {
                cur.copy(
                    voice = cur.voice.copy(
                        status = VoiceDownloadStatus.CANCELLING,
                        statusLine = AppI18n.t("voice.dl.status_cancelling", "正在取消下載並清理暫存檔…"),
                    ),
                )
            }
        }
        voiceGateway.cancelActiveDownload()
    }

    fun deleteVoicePack(pack: VoiceModelDownloader.Pack): Boolean {
        synchronized(lock) {
            if (state.voice.isBusy || voiceGateway.isDownloading()) return false
        }
        val deleted = voiceGateway.deletePack(pack)
        val zipformerCtcReady = voiceGateway.isZipformerCtcInstalled()
        val fireRedCtcReady = voiceGateway.isFireRedCtcInstalled()

        // Update cached availability state BEFORE notifying prefs adapter so synchronous re-renders see disk truth.
        updateState { cur ->
            cur.copy(
                voice = cur.voice.copy(
                    zipformerCtcInstalled = zipformerCtcReady,
                    fireRedCtcInstalled = fireRedCtcReady,
                    statusLine = "",
                    lastError = null,
                    lastSuccessPack = null,
                ),
            )
        }

        val curMode = voicePrefsAdapter.currentVoiceEngineMode()
        if (pack.engineMode == curMode) {
            val fallbackMode = when {
                zipformerCtcReady -> KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC
                fireRedCtcReady -> KeyboardWanderPrefs.VOICE_FIRERED_CTC
                else -> null
            }
            if (fallbackMode != null) {
                voicePrefsAdapter.updateVoiceEngineMode(fallbackMode)
            }
        }
        return deleted
    }

    fun refreshHandwritingStatus(): Boolean {
        synchronized(lock) {
            if (state.handwriting.inFlight) return true
            hwPendingOperation = true
        }
        val ok = handwritingGateway.checkModelReady()
        if (!ok) {
            synchronized(lock) { hwPendingOperation = false }
            updateState { cur ->
                if (cur.handwriting.inFlight) cur
                else cur.copy(
                    handwriting = cur.handwriting.copy(
                        inFlight = false,
                        statusLine = "",
                        lastError = cur.handwriting.lastError ?: AppI18n.t("hw.err.connect_failed", "無法連線離線手寫服務"),
                    ),
                )
            }
        }
        return ok
    }

    fun startHandwritingDownload(): Boolean {
        synchronized(lock) {
            if (state.handwriting.inFlight) return false
            hwPendingOperation = true
        }
        updateState { cur ->
            cur.copy(
                handwriting = cur.handwriting.copy(
                    inFlight = true,
                    statusLine = AppI18n.t("hw.status.downloading", "正在下載離線繁體手寫模型 (~18 MB)…"),
                    lastError = null,
                ),
            )
        }
        val ok = handwritingGateway.downloadModel()
        if (!ok) {
            synchronized(lock) { hwPendingOperation = false }
            updateState { cur ->
                cur.copy(
                    handwriting = cur.handwriting.copy(
                        inFlight = false,
                        statusLine = "",
                        lastError = cur.handwriting.lastError ?: AppI18n.t("hw.err.connect_failed", "無法連線離線手寫服務"),
                    ),
                )
            }
        }
        return ok
    }

    fun deleteHandwritingModel(): Boolean {
        synchronized(lock) {
            if (state.handwriting.inFlight) return false
            hwPendingOperation = true
        }
        val ok = handwritingGateway.deleteModel()
        if (!ok) {
            synchronized(lock) { hwPendingOperation = false }
            updateState { cur ->
                cur.copy(
                    handwriting = cur.handwriting.copy(
                        inFlight = false,
                        lastError = cur.handwriting.lastError ?: AppI18n.t("hw.err.connect_failed", "無法連線離線手寫服務"),
                    ),
                )
            }
        }
        return ok
    }

    fun refreshTranslateModels(): Boolean {
        updateState { cur ->
            if (!cur.translate.modelsLoaded && cur.translate.lastError != null) {
                cur.copy(translate = cur.translate.copy(lastError = null))
            } else {
                cur
            }
        }
        val ok = translateGateway.listDownloadedModels()
        if (!ok) {
            val (active, loaded, existingErr) = synchronized(lock) {
                Triple(state.translate.activeLangCode, state.translate.modelsLoaded, state.translate.lastError)
            }
            if ((active != null || !loaded) && existingErr == null) {
                failActiveTranslateQueue(active, AppI18n.t("tx.err.connect_failed", "無法連線離線翻譯服務"))
            }
        }
        return ok
    }

    fun startBasicFourTranslateDownload(): Boolean =
        startTranslateBatchDownload(BASIC_FOUR_LANGS)

    fun startSingleTranslateDownload(langCode: String): Boolean =
        startTranslateBatchDownload(listOf(langCode))

    fun retryFailedTranslateBatch(): Boolean {
        val loaded = synchronized(lock) { state.translate.modelsLoaded }
        if (!loaded) {
            return refreshTranslateModels()
        }
        val langs = synchronized(lock) {
            state.translate.failedBatchRemaining.ifEmpty { state.translate.missingBasicFourLangs }
        }
        return startTranslateBatchDownload(langs)
    }

    fun startTranslateBatchDownload(langCodes: List<String>): Boolean {
        val needed: List<String>
        val appendOnly: Boolean
        synchronized(lock) {
            val tx = state.translate
            if (!tx.modelsLoaded) {
                return false
            }
            appendOnly = tx.isDownloading
            needed = langCodes
                .distinct()
                .filter {
                    TranslateLanguageCatalog.isValidCode(it) &&
                        it !in tx.downloadedLangs &&
                        it != tx.activeLangCode &&
                        it !in tx.pendingQueue
                }
        }

        if (needed.isEmpty()) {
            if (!appendOnly) {
                updateState { cur ->
                    cur.copy(
                        translate = cur.translate.copy(
                            failedLangCode = null,
                            failedBatchRemaining = emptyList(),
                            lastError = null,
                        ),
                    )
                }
            }
            return false
        }

        val requiredBytes = needed.size.toLong() * BYTES_PER_TRANSLATE_LANG
        val availableBytes = spaceProvider.availableBytes()
        if (availableBytes < requiredBytes) {
            val requiredMb = needed.size * 45
            val availableMb = (availableBytes / (1024L * 1024L)).coerceAtLeast(0L)
            updateState { cur ->
                cur.copy(
                    translate = cur.translate.copy(
                        lastError = AppI18n.tf(
                            "tx.err.space",
                            "儲存空間不足：需要約 {need} MB（目前可用 {avail} MB）",
                            "need" to requiredMb,
                            "avail" to availableMb,
                        ),
                    ),
                )
            }
            return false
        }

        if (appendOnly) {
            var appended = false
            updateState { cur ->
                val tx = cur.translate
                val fresh = needed.filter {
                    it !in tx.downloadedLangs && it != tx.activeLangCode && it !in tx.pendingQueue
                }
                if (fresh.isEmpty()) {
                    cur
                } else {
                    appended = true
                    cur.copy(
                        translate = tx.copy(
                            pendingQueue = tx.pendingQueue + fresh,
                            lastError = null,
                        ),
                    )
                }
            }
            return appended
        }

        val first = needed.first()
        val rest = needed.drop(1)
        updateState { cur ->
            cur.copy(
                translate = cur.translate.copy(
                    activeLangCode = first,
                    pendingQueue = rest,
                    failedLangCode = null,
                    failedBatchRemaining = emptyList(),
                    lastError = null,
                    lastCompletedLangCode = null,
                ),
            )
        }

        val started = translateGateway.downloadLanguage(first)
        if (!started) {
            val stillActive = synchronized(lock) { state.translate.activeLangCode == first }
            if (stillActive) {
                failActiveTranslateQueue(first, AppI18n.t("tx.err.start_service_failed", "無法啟動離線翻譯服務"))
            }
            return false
        }
        return true
    }

    fun removeQueuedTranslateLanguage(langCode: String): Boolean {
        var removed = false
        updateState { cur ->
            val tx = cur.translate
            if (langCode !in tx.pendingQueue) {
                cur
            } else {
                removed = true
                cur.copy(
                    translate = tx.copy(
                        pendingQueue = tx.pendingQueue.filter { it != langCode },
                    ),
                )
            }
        }
        return removed
    }

    fun deleteTranslateLanguage(langCode: String): Boolean {
        synchronized(lock) {
            if (state.translate.isDownloading) return false
        }
        val ok = translateGateway.deleteLanguage(langCode)
        if (!ok) {
            val existingErr = synchronized(lock) { state.translate.lastError }
            if (existingErr == null) {
                updateState { cur ->
                    cur.copy(translate = cur.translate.copy(lastError = AppI18n.t("tx.err.connect_failed", "無法連線離線翻譯服務")))
                }
            }
        }
        return ok
    }

    private fun handleHwConnectionLoss(errorMsg: String) {
        val wasActive = synchronized(lock) {
            val active = state.handwriting.inFlight || hwPendingOperation
            hwPendingOperation = false
            active
        }
        if (wasActive) {
            updateState { cur ->
                cur.copy(
                    handwriting = cur.handwriting.copy(
                        inFlight = false,
                        statusLine = "",
                        lastError = errorMsg,
                    ),
                )
            }
        } else {
            updateState { cur ->
                if (!cur.handwriting.inFlight) cur
                else cur.copy(handwriting = cur.handwriting.copy(inFlight = false))
            }
        }
    }

    private fun failActiveTranslateQueue(langCode: String?, rawMessage: String) {
        updateState { cur ->
            val tx = cur.translate
            val attributedLang = langCode ?: tx.activeLangCode
            val remaining = if (attributedLang != null) {
                listOf(attributedLang) + tx.pendingQueue
            } else {
                tx.failedBatchRemaining
            }
            val msg = if (attributedLang != null) {
                AppI18n.tf(
                    "tx.err.lang_failed",
                    "{lang} 下載失敗：{msg}",
                    "lang" to TranslateLanguageCatalog.localizedDisplayName(attributedLang),
                    "msg" to rawMessage,
                )
            } else {
                rawMessage
            }
            cur.copy(
                translate = tx.copy(
                    activeLangCode = null,
                    pendingQueue = emptyList(),
                    failedLangCode = attributedLang,
                    failedBatchRemaining = remaining,
                    lastError = msg,
                ),
            )
        }
    }

    private inline fun updateState(transform: (DownloadUiState) -> DownloadUiState) {
        val next: DownloadUiState
        synchronized(lock) {
            next = transform(state)
            if (next == state) return
            state = next
        }
        for (listener in listeners) {
            listener(next)
        }
    }

    companion object {
        val BASIC_FOUR_LANGS: List<String> = listOf("zh", "en", "ja", "ko")
        const val BYTES_PER_TRANSLATE_LANG: Long = 45L * 1024L * 1024L
    }
}

/**
 * Android lifecycle-friendly bridge owning single listeners to [VoiceModelDownloader],
 * [OfflineHandwritingService], and [OfflineTranslateService], marshaling callbacks to main thread.
 */
class SettingsDownloadCoordinator(
    context: Context,
    private val uiStore: SettingsUiStore = SettingsUiStore(context),
    private val prefsProvider: () -> KeyboardWanderPrefs = { KeyboardWanderPrefs.load(context.applicationContext) },
    private val onVoiceEngineAutoUpdated: (newMode: Int) -> Unit = { newMode ->
        KeyboardWanderPrefs.updateAtomic(context.applicationContext) { cur ->
            cur.copy(voiceEngineMode = newMode)
        }
    },
) {
    private val appContext: Context = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var detached: Boolean = false

    private fun runOnMain(block: () -> Unit) {
        if (detached) return
        if (Looper.myLooper() == mainHandler.looper) {
            if (!detached) block()
        } else {
            mainHandler.post {
                if (!detached) block()
            }
        }
    }

    private val voiceGateway = object : VoiceDownloadGateway {
        override fun isZipformerCtcInstalled(): Boolean = OfflineModelRegistry.isZipformerCtcReady(appContext)
        override fun isFireRedCtcInstalled(): Boolean = OfflineModelRegistry.isFireRedCtcReady(appContext)
        override fun isDownloading(): Boolean = VoiceModelDownloader.isDownloading()
        override fun isCancelling(): Boolean = VoiceModelDownloader.isCancelling()
        override fun activeDownloadPack(): VoiceModelDownloader.Pack? = VoiceModelDownloader.activeDownloadPack()
        override fun currentProgress(): VoiceModelDownloader.ProgressSnapshot? = VoiceModelDownloader.currentProgress()

        private var wrappedCallback: VoiceModelDownloader.Callback? = null

        override fun setListener(callback: VoiceModelDownloader.Callback?) {
            if (callback == null) {
                wrappedCallback?.let { VoiceModelDownloader.clearListener(it) }
                wrappedCallback = null
                return
            }
            val wrapper = object : VoiceModelDownloader.Callback {
                override fun onProgress(
                    pack: VoiceModelDownloader.Pack,
                    downloadedBytes: Long,
                    totalBytes: Long,
                    statusLine: String,
                ) = runOnMain { callback.onProgress(pack, downloadedBytes, totalBytes, statusLine) }

                override fun onSuccess(pack: VoiceModelDownloader.Pack) =
                    runOnMain { callback.onSuccess(pack) }

                override fun onCancelled(pack: VoiceModelDownloader.Pack) =
                    runOnMain { callback.onCancelled(pack) }

                override fun onError(pack: VoiceModelDownloader.Pack, message: String) =
                    runOnMain { callback.onError(pack, message) }
            }
            wrappedCallback = wrapper
            VoiceModelDownloader.setListener(wrapper)
        }

        override fun clearListener(callback: VoiceModelDownloader.Callback) {
            wrappedCallback?.let { VoiceModelDownloader.clearListener(it) }
            wrappedCallback = null
        }

        override fun startDownload(
            pack: VoiceModelDownloader.Pack,
            notifyBackgroundProgress: Boolean,
            callback: VoiceModelDownloader.Callback,
        ): Boolean {
            val wrapper = object : VoiceModelDownloader.Callback {
                override fun onProgress(
                    pack: VoiceModelDownloader.Pack,
                    downloadedBytes: Long,
                    totalBytes: Long,
                    statusLine: String,
                ) = runOnMain { callback.onProgress(pack, downloadedBytes, totalBytes, statusLine) }

                override fun onSuccess(pack: VoiceModelDownloader.Pack) =
                    runOnMain { callback.onSuccess(pack) }

                override fun onCancelled(pack: VoiceModelDownloader.Pack) =
                    runOnMain { callback.onCancelled(pack) }

                override fun onError(pack: VoiceModelDownloader.Pack, message: String) =
                    runOnMain { callback.onError(pack, message) }
            }
            val started = VoiceModelDownloader.startDownload(
                context = appContext,
                pack = pack,
                notifyBackgroundProgress = notifyBackgroundProgress,
                callback = wrapper,
            )
            if (started) {
                wrappedCallback = wrapper
            }
            return started
        }

        override fun cancelActiveDownload() {
            VoiceModelDownloader.cancelActiveDownload()
        }

        override fun deletePack(pack: VoiceModelDownloader.Pack): Boolean =
            VoiceModelDownloader.deletePack(appContext, pack)
    }

    private val handwritingGateway = object : HandwritingGateway {
        private var listener: HandwritingGateway.Listener? = null
        private var hwService: IHandwritingService? = null
        private var hwBinder: IBinder? = null
        private var hwDeathRecipient: IBinder.DeathRecipient? = null
        private var hwBound: Boolean = false
        private var hwBindGen: Long = 0L
        private var pendingCheck: Boolean = false
        private var pendingDownload: Boolean = false
        private var pendingDelete: Boolean = false

        private val bindTimeoutRunnable = Runnable {
            if (hwService == null && hwBound) {
                unbind()
                listener?.onError(AppI18n.t("hw.err.bind_timeout", "連線離線手寫服務逾時，請重試"))
            }
        }

        private val aidlCallback = object : IHandwritingCallback.Stub() {
            override fun onCandidates(requestId: Long, candidates: Array<out String>?) {}

            override fun onModelStatus(downloaded: Boolean, detail: String?) {
                runOnMain { listener?.onModelStatus(downloaded, detail) }
            }

            override fun onError(requestId: Long, errorCode: Int, detail: String?) {
                runOnMain { listener?.onError(detail ?: AppI18n.t("hw.err.generic", "離線手寫服務發生錯誤")) }
            }
        }

        private var activeConn: ServiceConnection? = null

        private fun makeConn(gen: Long): ServiceConnection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                if (detached || !hwBound || gen != hwBindGen) return
                mainHandler.removeCallbacks(bindTimeoutRunnable)
                val svc = IHandwritingService.Stub.asInterface(service)
                if (svc == null || service == null) {
                    unbind()
                    listener?.onError(AppI18n.t("hw.err.invalid_binder", "離線手寫服務回傳無效連線"))
                    return
                }
                hwService = svc
                hwBinder = service
                val dr = IBinder.DeathRecipient {
                    runOnMain {
                        if (gen == hwBindGen) {
                            unbind()
                            listener?.onBindingDied()
                        }
                    }
                }
                hwDeathRecipient = dr
                runCatching { service.linkToDeath(dr, 0) }
                when {
                    pendingDownload -> {
                        pendingDownload = false
                        pendingCheck = false
                        runCatching { svc.downloadModel(aidlCallback) }.onFailure { e ->
                            unbind()
                            listener?.onError(e.message ?: AppI18n.t("hw.err.dl_call_failed", "手寫模型下載呼叫失敗"))
                        }
                    }
                    pendingDelete -> {
                        pendingDelete = false
                        pendingCheck = false
                        runCatching { svc.deleteModel(aidlCallback) }.onFailure { e ->
                            unbind()
                            listener?.onError(e.message ?: AppI18n.t("hw.err.del_call_failed", "手寫模型刪除呼叫失敗"))
                        }
                    }
                    pendingCheck -> {
                        pendingCheck = false
                        runCatching { svc.checkModelReady(aidlCallback) }.onFailure { e ->
                            unbind()
                            listener?.onError(e.message ?: AppI18n.t("hw.err.check_failed", "檢查手寫模型狀態失敗"))
                        }
                    }
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                runOnMain {
                    if (gen != hwBindGen) return@runOnMain
                    unbind()
                    listener?.onServiceDisconnected()
                }
            }

            override fun onBindingDied(name: ComponentName?) {
                runOnMain {
                    if (gen != hwBindGen) return@runOnMain
                    unbind()
                    listener?.onBindingDied()
                }
            }

            override fun onNullBinding(name: ComponentName?) {
                runOnMain {
                    if (gen != hwBindGen) return@runOnMain
                    unbind()
                    listener?.onError(AppI18n.t("hw.err.null_binding", "離線手寫服務回傳空繫結，請重試"))
                }
            }
        }

        private fun ensureBind(): Boolean {
            if (hwService != null) return true
            if (hwBound) return true
            val gen = ++hwBindGen
            val conn = makeConn(gen)
            activeConn = conn
            val intent = Intent().setClassName(
                appContext.packageName,
                "com.keyboardwander.offlineai.OfflineHandwritingService",
            )
            val bound = runCatching {
                appContext.bindService(intent, conn, Context.BIND_AUTO_CREATE)
            }.getOrDefault(false)
            hwBound = bound
            if (bound) {
                mainHandler.removeCallbacks(bindTimeoutRunnable)
                mainHandler.postDelayed(bindTimeoutRunnable, BIND_TIMEOUT_MS)
            } else {
                activeConn = null
            }
            return bound
        }

        override fun setListener(listener: HandwritingGateway.Listener?) {
            this.listener = listener
        }

        override fun checkModelReady(): Boolean {
            val svc = hwService
            if (svc != null) {
                return runCatching { svc.checkModelReady(aidlCallback); true }.getOrElse { e ->
                    unbind()
                    listener?.onError(e.message ?: AppI18n.t("hw.err.check_failed", "檢查手寫模型狀態失敗"))
                    false
                }
            }
            pendingCheck = true
            val ok = ensureBind()
            if (!ok) {
                pendingCheck = false
                listener?.onError(AppI18n.t("hw.err.start_service_failed", "無法啟動離線手寫服務"))
            }
            return ok
        }

        override fun downloadModel(): Boolean {
            val svc = hwService
            if (svc != null) {
                return runCatching { svc.downloadModel(aidlCallback); true }.getOrElse { e ->
                    unbind()
                    listener?.onError(e.message ?: AppI18n.t("hw.err.dl_call_failed", "手寫模型下載呼叫失敗"))
                    false
                }
            }
            pendingDownload = true
            val ok = ensureBind()
            if (!ok) {
                pendingDownload = false
                listener?.onError(AppI18n.t("hw.err.start_service_failed", "無法啟動離線手寫服務"))
            }
            return ok
        }

        override fun deleteModel(): Boolean {
            val svc = hwService
            if (svc != null) {
                return runCatching { svc.deleteModel(aidlCallback); true }.getOrElse { e ->
                    unbind()
                    listener?.onError(e.message ?: AppI18n.t("hw.err.del_call_failed", "手寫模型刪除呼叫失敗"))
                    false
                }
            }
            pendingDelete = true
            val ok = ensureBind()
            if (!ok) {
                pendingDelete = false
                listener?.onError(AppI18n.t("hw.err.start_service_failed", "無法啟動離線手寫服務"))
            }
            return ok
        }

        override fun unbind() {
            hwBindGen++
            mainHandler.removeCallbacks(bindTimeoutRunnable)
            val dr = hwDeathRecipient
            val b = hwBinder
            if (dr != null && b != null) {
                runCatching { b.unlinkToDeath(dr, 0) }
            }
            hwDeathRecipient = null
            hwBinder = null
            val conn = activeConn
            activeConn = null
            if (hwBound && conn != null) {
                runCatching { appContext.unbindService(conn) }
            }
            hwBound = false
            hwService = null
            pendingCheck = false
            pendingDownload = false
            pendingDelete = false
        }
    }

    private val translateGateway = object : TranslateGateway {
        private var listener: TranslateGateway.Listener? = null
        private var txService: ITranslateService? = null
        private var txBinder: IBinder? = null
        private var txDeathRecipient: IBinder.DeathRecipient? = null
        private var txBound: Boolean = false
        private var txBindGen: Long = 0L
        private var activeConn: ServiceConnection? = null
        private var pendingListModels: Boolean = false
        private var pendingDownloadLang: String? = null
        private var pendingDeleteLang: String? = null

        private val bindTimeoutRunnable = Runnable {
            if (txService == null && txBound) {
                unbind()
                listener?.onError(AppI18n.t("tx.err.bind_timeout", "連線離線翻譯服務逾時，請重試"))
            }
        }

        private val aidlCallback = object : ITranslateCallback.Stub() {
            override fun onTranslated(
                requestId: Long,
                sourceLang: String?,
                targetLang: String?,
                translatedText: String?,
            ) {}

            override fun onPairStatus(
                sourceLang: String?,
                targetLang: String?,
                ready: Boolean,
                missingLangs: Array<out String>?,
            ) {}

            override fun onDownloadedModels(langCodes: Array<out String>?) {
                val codes = langCodes?.toSet().orEmpty()
                runOnMain { listener?.onDownloadedModels(codes) }
            }

            override fun onDownloadStatus(langCode: String?, downloaded: Boolean, detail: String?) {
                val code = langCode.orEmpty()
                runOnMain { listener?.onDownloadStatus(code, downloaded, detail) }
            }

            override fun onError(requestId: Long, errorCode: Int, detail: String?) {
                runOnMain { listener?.onError(detail ?: AppI18n.t("tx.err.retry_network", "請確認網路連線後重試")) }
            }
        }

        private fun makeConn(gen: Long): ServiceConnection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                if (detached || !txBound || gen != txBindGen) return
                mainHandler.removeCallbacks(bindTimeoutRunnable)
                val svc = ITranslateService.Stub.asInterface(service)
                if (svc == null || service == null) {
                    unbind()
                    listener?.onError(AppI18n.t("tx.err.invalid_binder", "離線翻譯服務回傳無效連線"))
                    return
                }
                txService = svc
                txBinder = service
                val dr = IBinder.DeathRecipient {
                    runOnMain {
                        if (gen == txBindGen) {
                            unbind()
                            listener?.onBindingDied()
                        }
                    }
                }
                txDeathRecipient = dr
                runCatching { service.linkToDeath(dr, 0) }
                if (pendingListModels) {
                    pendingListModels = false
                    runCatching { svc.listDownloadedModels(aidlCallback) }.onFailure { e ->
                        unbind()
                        listener?.onError(e.message ?: AppI18n.t("tx.err.query_failed", "查詢翻譯語言包失敗"))
                        return
                    }
                }
                val dlLang = pendingDownloadLang
                if (dlLang != null) {
                    pendingDownloadLang = null
                    runCatching { svc.downloadLanguage(dlLang, aidlCallback) }.onFailure { e ->
                        unbind()
                        listener?.onError(e.message ?: AppI18n.t("tx.err.dl_call_failed", "呼叫翻譯下載失敗"))
                        return
                    }
                }
                val delLang = pendingDeleteLang
                if (delLang != null) {
                    pendingDeleteLang = null
                    runCatching { svc.deleteLanguage(delLang, aidlCallback) }.onFailure { e ->
                        unbind()
                        listener?.onError(e.message ?: AppI18n.t("tx.err.del_call_failed", "刪除翻譯語言包失敗"))
                        return
                    }
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                runOnMain {
                    if (gen != txBindGen) return@runOnMain
                    unbind()
                    listener?.onServiceDisconnected()
                }
            }

            override fun onBindingDied(name: ComponentName?) {
                runOnMain {
                    if (gen != txBindGen) return@runOnMain
                    unbind()
                    listener?.onBindingDied()
                }
            }

            override fun onNullBinding(name: ComponentName?) {
                runOnMain {
                    if (gen != txBindGen) return@runOnMain
                    unbind()
                    listener?.onError(AppI18n.t("tx.err.null_binding", "離線翻譯服務回傳空繫結，請重試"))
                }
            }
        }

        private fun ensureBind(): Boolean {
            if (txService != null) return true
            if (txBound) return true
            val gen = ++txBindGen
            val conn = makeConn(gen)
            activeConn = conn
            val intent = Intent().setClassName(
                appContext.packageName,
                "com.keyboardwander.offlineai.OfflineTranslateService",
            )
            val bound = runCatching {
                appContext.bindService(intent, conn, Context.BIND_AUTO_CREATE)
            }.getOrDefault(false)
            txBound = bound
            if (bound) {
                mainHandler.removeCallbacks(bindTimeoutRunnable)
                mainHandler.postDelayed(bindTimeoutRunnable, BIND_TIMEOUT_MS)
            } else {
                activeConn = null
            }
            return bound
        }

        override fun setListener(listener: TranslateGateway.Listener?) {
            this.listener = listener
        }

        override fun listDownloadedModels(): Boolean {
            val svc = txService
            if (svc != null) {
                return runCatching { svc.listDownloadedModels(aidlCallback); true }.getOrElse { e ->
                    // Service binder died or threw; reset binding cleanly for next attempt
                    unbind()
                    listener?.onError(e.message ?: AppI18n.t("tx.err.query_failed", "查詢翻譯語言包失敗"))
                    false
                }
            }
            // Do NOT unbind while txBound == true (in-flight bindService from onCreate -> onResume);
            // simply mark pendingListModels so onServiceConnected dispatches it without losing queued ops.
            pendingListModels = true
            val ok = ensureBind()
            if (!ok) {
                pendingListModels = false
                listener?.onError(AppI18n.t("tx.err.start_service_failed", "無法啟動離線翻譯服務"))
            }
            return ok
        }

        override fun downloadLanguage(langCode: String): Boolean {
            val svc = txService
            if (svc != null) {
                return runCatching { svc.downloadLanguage(langCode, aidlCallback); true }.getOrElse { e ->
                    unbind()
                    listener?.onError(e.message ?: AppI18n.t("tx.err.dl_call_failed", "呼叫翻譯下載失敗"))
                    false
                }
            }
            pendingDownloadLang = langCode
            val ok = ensureBind()
            if (!ok) {
                pendingDownloadLang = null
                listener?.onError(AppI18n.t("tx.err.start_service_failed", "無法啟動離線翻譯服務"))
            }
            return ok
        }

        override fun deleteLanguage(langCode: String): Boolean {
            val svc = txService
            if (svc != null) {
                return runCatching { svc.deleteLanguage(langCode, aidlCallback); true }.getOrElse { e ->
                    unbind()
                    listener?.onError(e.message ?: AppI18n.t("tx.err.del_call_failed", "刪除翻譯語言包失敗"))
                    false
                }
            }
            pendingDeleteLang = langCode
            val ok = ensureBind()
            if (!ok) {
                pendingDeleteLang = null
                listener?.onError(AppI18n.t("tx.err.start_service_failed", "無法啟動離線翻譯服務"))
            }
            return ok
        }

        override fun unbind() {
            txBindGen++
            mainHandler.removeCallbacks(bindTimeoutRunnable)
            val dr = txDeathRecipient
            val b = txBinder
            if (dr != null && b != null) {
                runCatching { b.unlinkToDeath(dr, 0) }
            }
            txDeathRecipient = null
            txBinder = null
            val conn = activeConn
            activeConn = null
            if (txBound && conn != null) {
                runCatching { appContext.unbindService(conn) }
            }
            txBound = false
            txService = null
            pendingListModels = false
            pendingDownloadLang = null
            pendingDeleteLang = null
        }
    }

    private val spaceProvider = object : AvailableSpaceProvider {
        override fun availableBytes(): Long = runCatching {
            appContext.filesDir.mkdirs()
            StatFs(appContext.filesDir.absolutePath).availableBytes
        }.getOrDefault(0L)
    }

    private val voicePrefsAdapter = object : VoicePrefsAdapter {
        override fun currentVoiceEngineMode(): Int = prefsProvider().voiceEngineMode

        override fun updateVoiceEngineMode(newMode: Int) {
            uiStore.writePreferredOfflineVoiceMode(newMode)
            onVoiceEngineAutoUpdated(newMode)
        }
    }

    private val machine = DownloadStateMachine(
        voiceGateway = voiceGateway,
        handwritingGateway = handwritingGateway,
        translateGateway = translateGateway,
        spaceProvider = spaceProvider,
        voicePrefsAdapter = voicePrefsAdapter,
    )

    val currentState: DownloadUiState
        get() = machine.currentState

    fun addListener(listener: (DownloadUiState) -> Unit, emitCurrent: Boolean = true) {
        machine.addListener(listener, emitCurrent)
    }

    fun removeListener(listener: (DownloadUiState) -> Unit) {
        machine.removeListener(listener)
    }

    fun attachAndRefresh() {
        detached = false
        machine.attach()
        machine.refreshHandwritingStatus()
        machine.refreshTranslateModels()
    }

    fun detach() {
        detached = true
        mainHandler.removeCallbacksAndMessages(null)
        machine.detach()
    }

    fun unbindIdleMlKitServices() {
        machine.unbindIdleMlKitServices()
    }

    fun refreshAll() {
        machine.refreshVoiceState()
        machine.refreshHandwritingStatus()
        machine.refreshTranslateModels()
    }

    fun startVoiceDownload(
        pack: VoiceModelDownloader.Pack,
        selectOnComplete: Boolean = true,
        notifyBackgroundProgress: Boolean = true,
    ): Boolean = machine.startVoiceDownload(pack, selectOnComplete, notifyBackgroundProgress)

    fun cancelVoiceDownload() {
        machine.cancelVoiceDownload()
    }

    fun deleteVoicePack(pack: VoiceModelDownloader.Pack): Boolean =
        machine.deleteVoicePack(pack)

    fun refreshHandwritingStatus(): Boolean = machine.refreshHandwritingStatus()

    fun startHandwritingDownload(): Boolean = machine.startHandwritingDownload()

    fun deleteHandwritingModel(): Boolean = machine.deleteHandwritingModel()

    fun refreshTranslateModels(): Boolean = machine.refreshTranslateModels()

    fun startBasicFourTranslateDownload(): Boolean = machine.startBasicFourTranslateDownload()

    fun startTranslateBatchDownload(langCodes: List<String>): Boolean =
        machine.startTranslateBatchDownload(langCodes)

    fun removeQueuedTranslateLanguage(langCode: String): Boolean =
        machine.removeQueuedTranslateLanguage(langCode)

    fun startSingleTranslateDownload(langCode: String): Boolean =
        machine.startSingleTranslateDownload(langCode)

    fun retryFailedTranslateBatch(): Boolean = machine.retryFailedTranslateBatch()

    fun deleteTranslateLanguage(langCode: String): Boolean =
        machine.deleteTranslateLanguage(langCode)

    companion object {
        private const val BIND_TIMEOUT_MS = 10_000L
    }
}

package com.keyboardwander.settings

import com.keyboardwander.ipc.KeyboardWanderPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsDownloadCoordinatorTest {

    private class FakeVoiceGateway : VoiceDownloadGateway {
        var zipformerCtcInstalled = false
        var fireRedCtcInstalled = false
        var downloading = false
        var cancelling = false
        var activePack: VoiceModelDownloader.Pack? = null
        var snapshot: VoiceModelDownloader.ProgressSnapshot? = null
        var activeCallback: VoiceModelDownloader.Callback? = null

        override fun isZipformerCtcInstalled(): Boolean = zipformerCtcInstalled
        override fun isFireRedCtcInstalled(): Boolean = fireRedCtcInstalled
        override fun isDownloading(): Boolean = downloading
        override fun isCancelling(): Boolean = downloading && cancelling
        override fun activeDownloadPack(): VoiceModelDownloader.Pack? = if (downloading) activePack else null
        override fun currentProgress(): VoiceModelDownloader.ProgressSnapshot? = if (downloading) snapshot else null

        override fun setListener(callback: VoiceModelDownloader.Callback?) {
            activeCallback = callback
        }

        override fun clearListener(callback: VoiceModelDownloader.Callback) {
            if (activeCallback === callback) activeCallback = null
        }

        override fun startDownload(
            pack: VoiceModelDownloader.Pack,
            notifyBackgroundProgress: Boolean,
            callback: VoiceModelDownloader.Callback,
        ): Boolean {
            if (downloading) return false
            downloading = true
            cancelling = false
            activePack = pack
            activeCallback = callback
            snapshot = VoiceModelDownloader.ProgressSnapshot(pack, 0L, pack.totalBytes, "開始下載")
            return true
        }

        override fun cancelActiveDownload() {
            if (downloading) cancelling = true
        }

        override fun deletePack(pack: VoiceModelDownloader.Pack): Boolean {
            when (pack) {
                VoiceModelDownloader.Pack.ZIPFORMER_CTC_ZH -> zipformerCtcInstalled = false
                VoiceModelDownloader.Pack.FIRERED_ASR2_CTC -> fireRedCtcInstalled = false
            }
            return true
        }

        fun emitProgress(downloadedBytes: Long, statusLine: String) {
            val pack = activePack ?: return
            snapshot = VoiceModelDownloader.ProgressSnapshot(pack, downloadedBytes, pack.totalBytes, statusLine)
            activeCallback?.onProgress(pack, downloadedBytes, pack.totalBytes, statusLine)
        }

        fun completeSuccess() {
            val pack = activePack ?: return
            when (pack) {
                VoiceModelDownloader.Pack.ZIPFORMER_CTC_ZH -> zipformerCtcInstalled = true
                VoiceModelDownloader.Pack.FIRERED_ASR2_CTC -> fireRedCtcInstalled = true
            }
            downloading = false
            cancelling = false
            activePack = null
            snapshot = null
            activeCallback?.onSuccess(pack)
        }

        fun completeCancelled() {
            val pack = activePack ?: return
            downloading = false
            cancelling = false
            activePack = null
            snapshot = null
            activeCallback?.onCancelled(pack)
        }
    }

    private class FakeHandwritingGateway : HandwritingGateway {
        var currentListener: HandwritingGateway.Listener? = null
        var bindShouldFail = false
        var downloadCalls = 0
        var checkCalls = 0

        override fun setListener(listener: HandwritingGateway.Listener?) {
            this.currentListener = listener
        }

        override fun checkModelReady(): Boolean {
            checkCalls++
            return !bindShouldFail
        }

        override fun downloadModel(): Boolean {
            downloadCalls++
            return !bindShouldFail
        }

        override fun deleteModel(): Boolean = !bindShouldFail

        override fun unbind() {}
    }

    private class FakeTranslateGateway : TranslateGateway {
        var currentListener: TranslateGateway.Listener? = null
        var bindShouldFail = false
        var syncErrorMessageOnDownloadFail: String? = null
        val startedDownloads = mutableListOf<String>()
        val deletedLangs = mutableListOf<String>()

        override fun setListener(listener: TranslateGateway.Listener?) {
            this.currentListener = listener
        }

        override fun listDownloadedModels(): Boolean = !bindShouldFail

        override fun downloadLanguage(langCode: String): Boolean {
            if (bindShouldFail) {
                syncErrorMessageOnDownloadFail?.let { currentListener?.onError(it) }
                return false
            }
            startedDownloads.add(langCode)
            return true
        }

        override fun deleteLanguage(langCode: String): Boolean {
            if (bindShouldFail) return false
            deletedLangs.add(langCode)
            return true
        }

        override fun unbind() {}
    }

    private class FakeSpaceProvider(var bytes: Long) : AvailableSpaceProvider {
        override fun availableBytes(): Long = bytes
    }

    private class FakeVoicePrefsAdapter(var mode: Int = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC) : VoicePrefsAdapter {
        val updates = mutableListOf<Int>()
        override fun currentVoiceEngineMode(): Int = mode
        override fun updateVoiceEngineMode(newMode: Int) {
            mode = newMode
            updates.add(newMode)
        }
    }

    private data class Harness(
        val voice: FakeVoiceGateway = FakeVoiceGateway(),
        val hw: FakeHandwritingGateway = FakeHandwritingGateway(),
        val tx: FakeTranslateGateway = FakeTranslateGateway(),
        val space: FakeSpaceProvider = FakeSpaceProvider(1024L * 1024L * 1024L),
        val prefs: FakeVoicePrefsAdapter = FakeVoicePrefsAdapter(),
    ) {
        val machine = DownloadStateMachine(voice, hw, tx, space, prefs).apply { attach() }
    }

    @Test
    fun voice_idleDownloadingCancellingIdleAndSelectOnCompleteAndDeleteFallback() {
        val h = Harness()
        val observed = mutableListOf<VoiceDownloadStatus>()
        h.machine.addListener({ observed.add(it.voice.status) }, emitCurrent = true)

        assertEquals(VoiceDownloadStatus.IDLE, h.machine.currentState.voice.status)

        // Start Zipformer-CTC with selectOnComplete = true
        assertTrue(h.machine.startVoiceDownload(VoiceModelDownloader.Pack.ZIPFORMER_CTC_ZH, selectOnComplete = true))
        assertEquals(VoiceDownloadStatus.DOWNLOADING, h.machine.currentState.voice.status)
        assertEquals(VoiceModelDownloader.Pack.ZIPFORMER_CTC_ZH, h.machine.currentState.voice.activePack)

        h.voice.emitProgress(10_000_000L, "HTTPS 下載中")
        assertEquals(10_000_000L, h.machine.currentState.voice.downloadedBytes)

        // Cancel transitions to CANCELLING -> IDLE
        h.machine.cancelVoiceDownload()
        assertEquals(VoiceDownloadStatus.CANCELLING, h.machine.currentState.voice.status)
        assertTrue(h.machine.currentState.voice.isCancelling)

        h.voice.completeCancelled()
        assertEquals(VoiceDownloadStatus.IDLE, h.machine.currentState.voice.status)
        assertFalse(h.machine.currentState.voice.zipformerCtcInstalled)
        assertEquals(
            listOf(
                VoiceDownloadStatus.IDLE,
                VoiceDownloadStatus.DOWNLOADING,
                VoiceDownloadStatus.CANCELLING,
                VoiceDownloadStatus.IDLE,
            ),
            observed.distinctConsecutive(),
        )

        // Complete FireRed download with selectOnComplete = true -> switches engine to VOICE_FIRERED_CTC
        h.prefs.mode = KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM
        assertTrue(h.machine.startVoiceDownload(VoiceModelDownloader.Pack.FIRERED_ASR2_CTC, selectOnComplete = true))
        h.voice.completeSuccess()
        assertTrue(h.machine.currentState.voice.fireRedCtcInstalled)
        assertEquals(KeyboardWanderPrefs.VOICE_FIRERED_CTC, h.prefs.mode)

        // Download Zipformer-CTC with selectOnComplete = false -> does NOT switch active engine away from FireRed
        assertTrue(h.machine.startVoiceDownload(VoiceModelDownloader.Pack.ZIPFORMER_CTC_ZH, selectOnComplete = false))
        h.voice.completeSuccess()
        assertTrue(h.machine.currentState.voice.zipformerCtcInstalled)
        assertEquals(KeyboardWanderPrefs.VOICE_FIRERED_CTC, h.prefs.mode)

        // Deleting currently active FireRed falls back to installed Zipformer-CTC
        assertTrue(h.machine.deleteVoicePack(VoiceModelDownloader.Pack.FIRERED_ASR2_CTC))
        assertFalse(h.machine.currentState.voice.fireRedCtcInstalled)
        assertEquals(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC, h.prefs.mode)
    }

    @Test
    fun handwriting_bindFailureServiceDisconnectedAndBindingDiedRecoverSafely() {
        val h = Harness()

        // 1) bindService == false
        h.hw.bindShouldFail = true
        assertFalse(h.machine.startHandwritingDownload())
        assertFalse(h.machine.currentState.handwriting.inFlight)
        assertNotNull(h.machine.currentState.handwriting.lastError)

        // 2) onServiceDisconnected during in-flight download
        h.hw.bindShouldFail = false
        assertTrue(h.machine.startHandwritingDownload())
        assertTrue(h.machine.currentState.handwriting.inFlight)
        h.hw.currentListener!!.onServiceDisconnected()
        assertFalse(h.machine.currentState.handwriting.inFlight)
        assertNotNull(h.machine.currentState.handwriting.lastError)

        // 3) onBindingDied during in-flight download
        assertTrue(h.machine.startHandwritingDownload())
        assertTrue(h.machine.currentState.handwriting.inFlight)
        h.hw.currentListener!!.onBindingDied()
        assertFalse(h.machine.currentState.handwriting.inFlight)
        assertNotNull(h.machine.currentState.handwriting.lastError)

        // 4) Successful download clears error and marks downloaded
        assertTrue(h.machine.startHandwritingDownload())
        h.hw.currentListener!!.onModelStatus(downloaded = true, detail = "已下載就緒")
        assertFalse(h.machine.currentState.handwriting.inFlight)
        assertTrue(h.machine.currentState.handwriting.modelDownloaded)
        assertNull(h.machine.currentState.handwriting.lastError)
    }

    @Test
    fun translate_coldStartLockSpacePreflightAndThirdLanguageFailurePreservesFirstTwo() {
        val h = Harness()

        // 1) Cold start: modelsLoaded == false locks batch button and blocks start
        assertFalse(h.machine.currentState.translate.modelsLoaded)
        assertFalse(h.machine.currentState.translate.canStartBasicFourBatch)
        assertFalse(h.machine.startBasicFourTranslateDownload())
        assertTrue(h.tx.startedDownloads.isEmpty())

        // 2) First onDownloadedModels unlocks batch
        h.tx.currentListener!!.onDownloadedModels(emptySet())
        assertTrue(h.machine.currentState.translate.modelsLoaded)
        assertTrue(h.machine.currentState.translate.canStartBasicFourBatch)

        // 3) Insufficient space for 4 missing languages (4 * 45 MB = 180 MB; provide 179 MB)
        h.space.bytes = 179L * 1024L * 1024L
        assertFalse(h.machine.startBasicFourTranslateDownload())
        assertTrue(h.tx.startedDownloads.isEmpty())
        assertNotNull(h.machine.currentState.translate.lastError)

        // 4) Sufficient space (180 MB) -> strictly serial single-item download
        h.space.bytes = 180L * 1024L * 1024L
        assertTrue(h.machine.startBasicFourTranslateDownload())
        assertEquals(listOf("zh"), h.tx.startedDownloads)
        assertEquals("zh", h.machine.currentState.translate.activeLangCode)

        // Complete 1st ("zh") -> starts 2nd ("en")
        h.tx.currentListener!!.onDownloadStatus("zh", true, "ok")
        assertEquals(setOf("zh"), h.machine.currentState.translate.downloadedLangs)
        assertEquals(listOf("zh", "en"), h.tx.startedDownloads)
        assertEquals("en", h.machine.currentState.translate.activeLangCode)

        // Complete 2nd ("en") -> starts 3rd ("ja")
        h.tx.currentListener!!.onDownloadStatus("en", true, "ok")
        assertEquals(setOf("zh", "en"), h.machine.currentState.translate.downloadedLangs)
        assertEquals(listOf("zh", "en", "ja"), h.tx.startedDownloads)
        assertEquals("ja", h.machine.currentState.translate.activeLangCode)

        // 3rd ("ja") fails -> stops remaining queue ("ko" NOT started), keeps zh & en, attributes to "ja"
        h.tx.currentListener!!.onError("network timeout")
        val failedState = h.machine.currentState.translate
        assertEquals(listOf("zh", "en", "ja"), h.tx.startedDownloads)
        assertEquals(setOf("zh", "en"), failedState.downloadedLangs)
        assertNull(failedState.activeLangCode)
        assertEquals("ja", failedState.failedLangCode)
        assertEquals(listOf("ja", "ko"), failedState.failedBatchRemaining)
        assertEquals(2, failedState.remainingRetryCount)
        assertTrue(failedState.lastError!!.contains("日文"))

        // Retry checks space for remaining 2 languages (90 MB), rejects at 89 MB, succeeds at 90 MB
        h.space.bytes = 89L * 1024L * 1024L
        assertFalse(h.machine.retryFailedTranslateBatch())
        h.space.bytes = 90L * 1024L * 1024L
        assertTrue(h.machine.retryFailedTranslateBatch())
        assertEquals("ja", h.machine.currentState.translate.activeLangCode)

        h.tx.currentListener!!.onDownloadStatus("ja", true, "ok")
        assertEquals("ko", h.machine.currentState.translate.activeLangCode)
        h.tx.currentListener!!.onDownloadStatus("ko", true, "ok")

        val doneState = h.machine.currentState.translate
        assertEquals(setOf("zh", "en", "ja", "ko"), doneState.downloadedLangs)
        assertNull(doneState.activeLangCode)
        assertTrue(doneState.missingBasicFourLangs.isEmpty())
        assertFalse(doneState.canStartBasicFourBatch)
        assertNull(doneState.lastError)
    }

    @Test
    fun handwriting_refreshDuringActiveDownloadDoesNotClearInFlight() {
        val h = Harness()
        assertTrue(h.machine.startHandwritingDownload())
        assertTrue(h.machine.currentState.handwriting.inFlight)

        h.hw.bindShouldFail = true
        assertTrue(h.machine.refreshHandwritingStatus())
        assertTrue(h.machine.currentState.handwriting.inFlight)
        assertEquals(0, h.hw.checkCalls)
    }

    @Test
    fun translate_syncGatewayErrorAndFalseReturnPreservesErrorAndRemainingBatch() {
        val h = Harness()
        h.tx.currentListener!!.onDownloadedModels(emptySet())
        h.tx.bindShouldFail = true
        h.tx.syncErrorMessageOnDownloadFail = "DeadObjectException: binder died"

        assertFalse(h.machine.startBasicFourTranslateDownload())
        val tx = h.machine.currentState.translate
        assertNull(tx.activeLangCode)
        assertEquals("zh", tx.failedLangCode)
        assertEquals(listOf("zh", "en", "ja", "ko"), tx.failedBatchRemaining)
        assertTrue(
            "Expected original gateway error to be preserved, got: ${tx.lastError}",
            tx.lastError?.contains("DeadObjectException") == true,
        )
    }

    @Test
    fun voice_deleteLastActiveClearsSuccessState_updatesStateBeforeFallback_andGuardsBusy() {
        val h = Harness()
        // Install Zipformer-CTC & FireRed, delete active Zipformer-CTC -> prefers FireRed and updates state BEFORE prefs callback
        h.voice.zipformerCtcInstalled = true
        h.voice.fireRedCtcInstalled = true
        h.prefs.mode = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC
        h.machine.refreshVoiceState()

        var observedInstalledWhenPrefsUpdated: Boolean? = null
        val spyingPrefs = object : VoicePrefsAdapter {
            var mode = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC
            override fun currentVoiceEngineMode(): Int = mode
            override fun updateVoiceEngineMode(newMode: Int) {
                mode = newMode
                observedInstalledWhenPrefsUpdated = machineRef!!.currentState.voice.zipformerCtcInstalled
            }
        }
        val machine = DownloadStateMachine(h.voice, h.hw, h.tx, h.space, spyingPrefs).apply { attach() }
        machineRef = machine
        assertTrue(machine.deleteVoicePack(VoiceModelDownloader.Pack.ZIPFORMER_CTC_ZH))
        assertEquals(KeyboardWanderPrefs.VOICE_FIRERED_CTC, spyingPrefs.mode)
        assertEquals(false, observedInstalledWhenPrefsUpdated)

        // Deleting while busy returns false
        assertTrue(machine.startVoiceDownload(VoiceModelDownloader.Pack.ZIPFORMER_CTC_ZH, selectOnComplete = false))
        assertFalse(machine.deleteVoicePack(VoiceModelDownloader.Pack.FIRERED_ASR2_CTC))
        h.voice.completeSuccess()

        // Delete down to 0/2 clears lastSuccessPack & statusLine
        assertTrue(machine.deleteVoicePack(VoiceModelDownloader.Pack.ZIPFORMER_CTC_ZH))
        assertTrue(machine.deleteVoicePack(VoiceModelDownloader.Pack.FIRERED_ASR2_CTC))
        assertEquals(0, machine.currentState.voice.installedCount)
        assertNull(machine.currentState.voice.lastSuccessPack)
        assertEquals("", machine.currentState.voice.statusLine)
    }

    @Test
    fun translate_enqueueWhileDownloading_appendsDeduplicatesAndRemovesQueued() {
        val h = Harness()
        h.space.bytes = 500L * 1024L * 1024L
        h.tx.currentListener!!.onDownloadedModels(emptySet())

        // Start "zh"
        assertTrue(h.machine.startSingleTranslateDownload("zh"))
        assertEquals("zh", h.machine.currentState.translate.activeLangCode)
        assertEquals(emptyList<String>(), h.machine.currentState.translate.pendingQueue)

        // Append "en", duplicate "zh"/"en", and batch ["en", "ja", "ko"] while "zh" is active
        assertTrue(h.machine.startSingleTranslateDownload("en"))
        assertFalse(h.machine.startSingleTranslateDownload("zh"))
        assertFalse(h.machine.startSingleTranslateDownload("en"))
        assertTrue(h.machine.startTranslateBatchDownload(listOf("en", "ja", "ko")))
        assertEquals(listOf("en", "ja", "ko"), h.machine.currentState.translate.pendingQueue)
        assertEquals(listOf("zh"), h.tx.startedDownloads)

        // Remove queued "ja" without disturbing active "zh"
        assertTrue(h.machine.removeQueuedTranslateLanguage("ja"))
        assertFalse(h.machine.removeQueuedTranslateLanguage("ja"))
        assertEquals(listOf("en", "ko"), h.machine.currentState.translate.pendingQueue)
        assertEquals("zh", h.machine.currentState.translate.activeLangCode)

        // Completing "zh" starts "en", then "ko"
        h.tx.currentListener!!.onDownloadStatus("zh", true, "ok")
        assertEquals("en", h.machine.currentState.translate.activeLangCode)
        h.tx.currentListener!!.onDownloadStatus("en", true, "ok")
        assertEquals("ko", h.machine.currentState.translate.activeLangCode)
        h.tx.currentListener!!.onDownloadStatus("ko", true, "ok")
        assertNull(h.machine.currentState.translate.activeLangCode)
        assertEquals(setOf("zh", "en", "ko"), h.machine.currentState.translate.downloadedLangs)
    }

    private var machineRef: DownloadStateMachine? = null

    private fun <T> List<T>.distinctConsecutive(): List<T> {
        val out = mutableListOf<T>()
        for (item in this) {
            if (out.isEmpty() || out.last() != item) out.add(item)
        }
        return out
    }
}

package com.keyboardwander.ime

import android.content.ContextWrapper
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.os.DeadObjectException
import android.os.IBinder
import com.keyboardwander.ipc.IVoiceCallback
import com.keyboardwander.ipc.IVoiceService
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.OfflineModelRegistry
import com.keyboardwander.ipc.VoiceContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicLong

class VoiceSessionControllerTest {

    private class FakeOfflineContext(private val rootDir: File) : ContextWrapper(null) {
        private val appInfo = ApplicationInfo()
        override fun getSystemService(name: String): Any? = null
        override fun getFilesDir(): File = rootDir
        override fun getApplicationInfo(): ApplicationInfo = appInfo
    }

    private class FakeTransport(
        var micGranted: Boolean = true,
        var autoConnectOnBind: Boolean = true,
        var asyncIpcQueue: MutableList<() -> Unit>? = null,
        var serviceFactory: (() -> IVoiceService)? = null,
    ) : VoiceServiceTransport {
        var bindCalls = 0
        var unbindCalls = 0
        var nowMs = 10_000L
        var pendingTimeout: Runnable? = null
        val bindImportantFlags = mutableListOf<Boolean>()
        val lifecycleEvents = mutableListOf<String>()
        private val activeConns = mutableMapOf<ServiceConnection, Boolean>()
        private var currentService: IVoiceService? = null

        override fun hasMicPermission(): Boolean = micGranted

        override fun bind(conn: ServiceConnection, important: Boolean): Boolean {
            bindCalls++
            bindImportantFlags += important
            lifecycleEvents += "bind:$important"
            activeConns[conn] = important
            currentService = serviceFactory?.invoke()
            if (autoConnectOnBind) {
                conn.onServiceConnected(null, null)
            }
            return true
        }

        override fun unbind(conn: ServiceConnection) {
            unbindCalls++
            val wasImp = activeConns.remove(conn)
            lifecycleEvents += "unbind:$wasImp"
        }

        override fun asInterface(binder: IBinder?): IVoiceService? = currentService

        override fun scheduleTimeout(delayMs: Long, runnable: Runnable) {
            pendingTimeout = runnable
        }

        override fun cancelTimeout(runnable: Runnable) {
            if (pendingTimeout === runnable) pendingTimeout = null
        }

        override fun runIpc(action: () -> Unit) {
            val q = asyncIpcQueue
            if (q != null) {
                q += action
            } else {
                action()
            }
        }

        override fun uptimeMs(): Long = nowMs

        fun drainIpc() {
            val q = asyncIpcQueue ?: return
            while (q.isNotEmpty()) {
                val next = q.removeAt(0)
                next()
            }
        }
    }

    private class FakeHost(
        var prefs: KeyboardWanderPrefs = KeyboardWanderPrefs(voiceEngineMode = KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM),
        var uiQueue: MutableList<() -> Unit>? = null,
    ) : VoiceSessionController.Host {
        val stateHistory = mutableListOf<Pair<Int, String?>>()
        val transcriptEvents = mutableListOf<Triple<Int, Int, String>>()
        var finishPartialCount = 0
        var clearPartialCount = 0
        var missingCalls = 0
        var timeoutClosedCalls = 0
        var lastState: Int = VoiceContract.STATE_IDLE
        var lastMsg: String? = null

        override fun runOnUiThreadSafe(action: () -> Unit) {
            val q = uiQueue
            if (q != null) q += action else action()
        }
        override fun currentPrefs(): KeyboardWanderPrefs = prefs
        override fun isSimplifiedMode(): Boolean = false
        override fun isUserUnlockedSafe(): Boolean = true
        override fun isDeviceLockedSafe(): Boolean = false
        override fun isArmorOrPasswordLocked(): Boolean = false
        override fun onPrepareStartUi(targetMode: Int) {}
        override fun onVoiceModelMissing() {
            missingCalls++
        }
        override fun onUpdateVoiceBarState(state: Int, customMessage: String?) {
            lastState = state
            lastMsg = customMessage
            stateHistory += state to customMessage
        }
        override fun onUpdateVoiceModelReadyIndicator(ready: Boolean) {}
        override fun onAudioLevel(level0To100: Int, speechDetected: Boolean, silenceRemainingSec: Int) {}
        override fun onTranscript(utteranceId: Int, phase: Int, engineMode: Int, text: String, ttftMs: Long) {
            transcriptEvents += Triple(utteranceId, phase, text)
        }
        override fun onFinishPartialComposing() {
            finishPartialCount++
        }
        override fun onClearPartialComposing() {
            clearPartialCount++
        }
        override fun onSilenceTimeoutClosed() {
            timeoutClosedCalls++
        }
        override fun onServiceRestartedToast(message: String) {}
        override fun onTrimMemoryAfterVoiceStop() {}
    }

    private class FakeVoiceService(
        private val onStart: (Long, Int, IVoiceCallback?) -> Boolean,
    ) : IVoiceService.Default() {
        var startCalls = 0
        var finishCalls = 0
        var killCalls = 0
        var prewarmCalls = 0
        val killReasons = mutableListOf<String?>()
        override fun getProtocolVersion(): Int = VoiceContract.PROTOCOL_VERSION
        override fun prewarm(engineMode: Int, vadThresholdX100: Int) {
            prewarmCalls++
        }
        override fun startSession(
            sessionNonce: Long,
            engineMode: Int,
            convertToTaiwanTrad: Boolean,
            silenceTimeoutSec: Int,
            vadThresholdX100: Int,
            callback: IVoiceCallback?,
        ): Boolean {
            startCalls++
            return onStart(sessionNonce, engineMode, callback)
        }
        override fun finishSession(sessionNonce: Long) {
            finishCalls++
        }
        override fun killAudioSession(sessionNonce: Long, reason: String?) {
            killCalls++
            killReasons += reason
        }
    }

    @Test
    fun onewayOnErrorAfterFalseStartIsNotDroppedByZeroedNonce() {
        var capturedNonce = 0L
        var capturedCb: IVoiceCallback? = null
        val svc = FakeVoiceService { nonce, _, cb ->
            capturedNonce = nonce
            capturedCb = cb
            false
        }
        val transport = FakeTransport(micGranted = true) { svc }
        val host = FakeHost()
        val ctrl = VoiceSessionController(ContextWrapper(null), AtomicLong(0L), DiagnosticsRingBuffer(), host, transport)

        ctrl.toggleVoice(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM)
        capturedCb!!.onError(capturedNonce, VoiceContract.ERR_NO_MIC_PERM, "RECORD_AUDIO denied")

        assertEquals(VoiceContract.STATE_PAUSED_MANUAL, host.lastState)
        assertTrue(
            "Expected permission error message instead of generic fallback, got: ${host.lastMsg}",
            host.lastMsg?.contains("麥克風權限") == true,
        )
    }

    @Test
    fun deniedMicPermissionFailsFastWithClearPermissionMessage() {
        val transport = FakeTransport(micGranted = false)
        val host = FakeHost()
        val ctrl = VoiceSessionController(ContextWrapper(null), AtomicLong(0L), DiagnosticsRingBuffer(), host, transport)

        ctrl.toggleVoice(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM)

        assertEquals(0, transport.bindCalls)
        assertEquals(VoiceContract.STATE_PAUSED_MANUAL, host.lastState)
        assertTrue(
            "Expected clear mic permission message, got: ${host.lastMsg}",
            host.lastMsg?.contains("麥克風權限") == true,
        )
    }

    @Test
    fun deadObjectExceptionAutoRebindsAndRetriesOnce() {
        var attempt = 0
        val freshService = FakeVoiceService { _, _, _ -> true }
        val deadService = FakeVoiceService { _, _, _ -> throw DeadObjectException("process died") }
        val transport = FakeTransport(micGranted = true) {
            attempt++
            if (attempt == 1) deadService else freshService
        }
        val host = FakeHost()
        val ctrl = VoiceSessionController(ContextWrapper(null), AtomicLong(0L), DiagnosticsRingBuffer(), host, transport)

        ctrl.toggleVoice(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM)

        assertEquals(2, transport.bindCalls)
        assertEquals(1, freshService.startCalls)
        assertEquals(VoiceContract.STATE_LOADING, ctrl.state)
        assertFalse(
            "Should not show failure message after auto-rebind succeeded, got: ${host.lastMsg}",
            host.lastMsg?.contains("失敗") == true,
        )
    }

    @Test
    fun serviceDisconnectedAllowsCleanRebindOnNextToggle() {
        val firstSvc = FakeVoiceService { _, _, _ -> true }
        val secondSvc = FakeVoiceService { _, _, _ -> true }
        var bindCount = 0
        val transport = FakeTransport(micGranted = true) {
            bindCount++
            if (bindCount == 1) firstSvc else secondSvc
        }
        val host = FakeHost()
        val ctrl = VoiceSessionController(ContextWrapper(null), AtomicLong(0L), DiagnosticsRingBuffer(), host, transport)

        ctrl.toggleVoice(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM)
        assertEquals(1, firstSvc.startCalls)

        ctrl.voiceConn.onServiceDisconnected(null)
        assertEquals(VoiceContract.STATE_IDLE, ctrl.state)

        ctrl.toggleVoice(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM)
        assertEquals(2, transport.bindCalls)
        assertEquals(1, secondSvc.startCalls)
        assertEquals(VoiceContract.STATE_LOADING, ctrl.state)
    }

    @Test
    fun serviceRestartingOnewayErrorTriggersAutomaticRebindRetry() {
        var attempt = 0
        var destroyedNonce = 0L
        var destroyedCb: IVoiceCallback? = null
        val freshSvc = FakeVoiceService { _, _, _ -> true }
        val destroyedSvc = FakeVoiceService { nonce, _, cb ->
            destroyedNonce = nonce
            destroyedCb = cb
            false
        }
        val transport = FakeTransport(micGranted = true) {
            attempt++
            if (attempt == 1) destroyedSvc else freshSvc
        }
        val host = FakeHost()
        val ctrl = VoiceSessionController(ContextWrapper(null), AtomicLong(0L), DiagnosticsRingBuffer(), host, transport)

        ctrl.toggleVoice(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM)
        destroyedCb!!.onError(destroyedNonce, VoiceContract.ERR_ENGINE_ERR, VoiceContract.DETAIL_SERVICE_RESTARTING)

        assertEquals(2, transport.bindCalls)
        assertEquals(1, freshSvc.startCalls)
        assertEquals(VoiceContract.STATE_LOADING, ctrl.state)
    }

    @Test
    fun bindTimeoutReleasesBindingAndExitsLoadingState() {
        val transport = FakeTransport(micGranted = true, autoConnectOnBind = false)
        val host = FakeHost()
        val ctrl = VoiceSessionController(ContextWrapper(null), AtomicLong(0L), DiagnosticsRingBuffer(), host, transport)

        ctrl.toggleVoice(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM)
        assertEquals(VoiceContract.STATE_LOADING, ctrl.state)
        assertEquals(1, transport.bindCalls)
        assertTrue("Expected bind timeout runnable to be scheduled", transport.pendingTimeout != null)

        transport.pendingTimeout!!.run()

        assertEquals(1, transport.unbindCalls)
        assertEquals(VoiceContract.STATE_PAUSED_MANUAL, ctrl.state)
        assertTrue(
            "Expected bind timeout message, got: ${host.lastMsg}",
            host.lastMsg?.contains("逾時") == true,
        )
    }

    @Test
    fun onBindingDiedAndOnNullBindingResetAndAllowCleanRebind() {
        val firstSvc = FakeVoiceService { _, _, _ -> true }
        val secondSvc = FakeVoiceService { _, _, _ -> true }
        var bindCount = 0
        val transport = FakeTransport(micGranted = true) {
            bindCount++
            if (bindCount == 1) firstSvc else secondSvc
        }
        val host = FakeHost()
        val ctrl = VoiceSessionController(ContextWrapper(null), AtomicLong(0L), DiagnosticsRingBuffer(), host, transport)

        ctrl.toggleVoice(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM)
        ctrl.voiceConn.onBindingDied(null)
        assertEquals(VoiceContract.STATE_IDLE, ctrl.state)
        assertEquals(1, transport.unbindCalls)

        ctrl.toggleVoice(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM)
        assertEquals(2, transport.bindCalls)
        assertEquals(1, secondSvc.startCalls)

        ctrl.voiceConn.onNullBinding(null)
        assertEquals(VoiceContract.STATE_PAUSED_MANUAL, ctrl.state)
        assertEquals(2, transport.unbindCalls)
    }

    @Test
    fun prewarmBindingUpgradesToImportantWithoutDroppingServiceBeforeBind() {
        val tempRoot = Files.createTempDirectory("fk_voice_prewarm_test").toFile()
        try {
            val zipCtcDir = File(tempRoot, OfflineModelRegistry.ZIPFORMER_CTC_DIR_REL).apply { mkdirs() }
            File(zipCtcDir, "model.int8.onnx").writeBytes(ByteArray(2048) { 1 })
            File(zipCtcDir, "tokens.txt").writeText("0 a\n".repeat(64))

            val ctx = FakeOfflineContext(tempRoot)
            val svc = FakeVoiceService { _, _, _ -> true }
            val transport = FakeTransport(micGranted = true) { svc }
            val host = FakeHost(KeyboardWanderPrefs(voiceEngineMode = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC))
            val ctrl = VoiceSessionController(ctx, AtomicLong(0L), DiagnosticsRingBuffer(), host, transport)

            // Run one offline session so isOfflineVoiceRecentlyUsed() is true, then close & unbind on idle.
            ctrl.toggleVoice()
            assertEquals(1, svc.startCalls)
            ctrl.killSession("done")
            ctrl.unbindIfIdle()

            transport.lifecycleEvents.clear()
            ctrl.prewarmIfReady(sensitive = false, voiceReadyNow = true)
            assertEquals(listOf("bind:false"), transport.lifecycleEvents)
            assertTrue("Expected prewarm() to run on prewarmConn", svc.prewarmCalls >= 1)

            // Clear debounce window, then reopen voice: important bind MUST happen BEFORE prewarm unbind!
            transport.nowMs += VoiceSessionController.TOGGLE_DEBOUNCE_MS + 50L
            ctrl.toggleVoice()

            assertEquals(
                listOf("bind:false", "bind:true", "unbind:false"),
                transport.lifecycleEvents,
            )
            assertEquals(2, svc.startCalls)
            assertEquals(VoiceContract.STATE_LOADING, ctrl.state)
            assertEquals(true, transport.bindImportantFlags.last())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun toggleVoiceDebouncesRapidRepeatedLongPressesWithin350ms() {
        val svc = FakeVoiceService { _, _, _ -> true }
        val transport = FakeTransport(micGranted = true) { svc }
        val host = FakeHost()
        val ctrl = VoiceSessionController(ContextWrapper(null), AtomicLong(0L), DiagnosticsRingBuffer(), host, transport)

        ctrl.toggleVoice()
        assertEquals(VoiceContract.STATE_LOADING, ctrl.state)
        assertEquals(1, svc.startCalls)

        // Rapid second press within 350ms MUST be ignored so the state machine & layout don't thrash
        transport.nowMs += 150L
        ctrl.toggleVoice()
        assertEquals(VoiceContract.STATE_LOADING, ctrl.state)
        assertEquals(0, svc.killCalls)

        // Past 350ms, toggle closes cleanly
        transport.nowMs += 250L
        ctrl.toggleVoice()
        assertEquals(VoiceContract.STATE_IDLE, ctrl.state)
        assertEquals(1, svc.killCalls)

        // Explicit engine switch bypasses debounce immediately
        transport.nowMs += 50L
        ctrl.toggleVoice(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM)
        assertEquals(VoiceContract.STATE_LOADING, ctrl.state)
        assertEquals(2, svc.startCalls)
    }

    @Test
    fun asyncStartSessionResultIgnoredAndKilledIfUserCancelledInFlight() {
        val svc = FakeVoiceService { _, _, _ -> true }
        val queue = mutableListOf<() -> Unit>()
        val transport = FakeTransport(micGranted = true, asyncIpcQueue = queue) { svc }
        val host = FakeHost()
        val ctrl = VoiceSessionController(ContextWrapper(null), AtomicLong(0L), DiagnosticsRingBuffer(), host, transport)

        ctrl.toggleVoice(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM)
        // Only getProtocolVersion should be queued right after bind
        assertEquals(1, queue.size)
        assertEquals(0, svc.startCalls)

        // Run getProtocolVersion -> queues startSession
        queue.removeAt(0).invoke()
        assertEquals(1, queue.size)

        // User cancels BEFORE startSession executes on background IPC thread
        ctrl.killSession("user_closed_bar")
        assertEquals(VoiceContract.STATE_IDLE, ctrl.state)
        assertEquals(0L, ctrl.activeNonce)

        // Drain queued IPC (startSession returns true -> controller sends stale_start_cancelled killAudioSession)
        transport.drainIpc()

        assertEquals(VoiceContract.STATE_IDLE, ctrl.state)
        assertEquals(0L, ctrl.activeNonce)
        assertTrue(svc.killReasons.contains("stale_start_cancelled"))
    }

    @Test
    fun staleFalseStartReturnDoesNotClobberActiveRebindRetry() {
        var attempt = 0
        val freshSvc = FakeVoiceService { _, _, _ -> true }
        lateinit var restartingSvc: FakeVoiceService
        restartingSvc = FakeVoiceService { nonce, _, cb ->
            // Simulate oneway DETAIL_SERVICE_RESTARTING arriving and triggering rebindForRetry
            // BEFORE startSession's synchronous `false` return is handled back on the UI caller.
            cb?.onError(nonce, VoiceContract.ERR_ENGINE_ERR, VoiceContract.DETAIL_SERVICE_RESTARTING)
            false
        }
        val transport = FakeTransport(micGranted = true) {
            attempt++
            if (attempt == 1) restartingSvc else freshSvc
        }
        val host = FakeHost()
        val ctrl = VoiceSessionController(ContextWrapper(null), AtomicLong(0L), DiagnosticsRingBuffer(), host, transport)

        ctrl.toggleVoice(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM)

        assertEquals(2, transport.bindCalls)
        assertEquals(1, freshSvc.startCalls)
        assertEquals(VoiceContract.STATE_LOADING, ctrl.state)
        assertTrue(ctrl.activeNonce > 0L)
        assertFalse(
            "Stale false return must not clobber active retry into PAUSED_MANUAL, got: ${host.stateHistory}",
            ctrl.state == VoiceContract.STATE_PAUSED_MANUAL,
        )
    }

    @Test
    fun staleStartReturnAfterNewerSessionDoesNotSendStaleCancel() {
        val svc = FakeVoiceService { _, _, _ -> true }
        val ipcQueue = mutableListOf<() -> Unit>()
        val uiQueue = mutableListOf<() -> Unit>()
        val transport = FakeTransport(micGranted = true, asyncIpcQueue = ipcQueue) { svc }
        val host = FakeHost(uiQueue = uiQueue)
        val ctrl = VoiceSessionController(ContextWrapper(null), AtomicLong(0L), DiagnosticsRingBuffer(), host, transport)

        // Start session 1: getProtocolVersion -> UI -> startSession(1)
        ctrl.toggleVoice(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM)
        val nonce1 = ctrl.activeNonce
        assertEquals(1L, nonce1)
        ipcQueue.removeAt(0).invoke() // getProtocolVersion
        uiQueue.removeAt(0).invoke()  // dispatches startSession(1)
        ipcQueue.removeAt(0).invoke() // startSession(1) returns true, queues UI callback in uiQueue
        assertEquals(1, uiQueue.size)

        // Before session 1's UI callback runs, user cancels and immediately starts session 2
        ctrl.killSession("user_closed_bar")
        ctrl.toggleVoice(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM)
        val nonce2 = ctrl.activeNonce
        assertEquals(2L, nonce2)

        // Drain all pending UI & IPC tasks (including session 1's stale startSession(1)=true UI callback)
        while (uiQueue.isNotEmpty() || ipcQueue.isNotEmpty()) {
            while (uiQueue.isNotEmpty()) uiQueue.removeAt(0).invoke()
            while (ipcQueue.isNotEmpty()) ipcQueue.removeAt(0).invoke()
        }

        assertEquals(nonce2, ctrl.activeNonce)
        assertEquals(VoiceContract.STATE_LOADING, ctrl.state)
        assertFalse(
            "Stale startSession(1) callback must NOT send stale_start_cancelled while newer nonce 2 is active, got: ${svc.killReasons}",
            svc.killReasons.contains("stale_start_cancelled"),
        )
    }

    @Test
    fun startTimeoutAutoRebindsOnceAndRecoversWhenStuckInLoading() {
        var attempt = 0
        val stalledNonces = mutableListOf<Long>()
        val freshNonces = mutableListOf<Long>()
        val stalledSvc = FakeVoiceService { nonce, _, _ ->
            stalledNonces += nonce
            true
        }
        val freshSvc = FakeVoiceService { nonce, _, _ ->
            freshNonces += nonce
            true
        }
        val transport = FakeTransport(micGranted = true) {
            attempt++
            if (attempt == 1) stalledSvc else freshSvc
        }
        val host = FakeHost()
        val ctrl = VoiceSessionController(ContextWrapper(null), AtomicLong(0L), DiagnosticsRingBuffer(), host, transport)

        ctrl.toggleVoice(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM)
        assertEquals(VoiceContract.STATE_LOADING, ctrl.state)
        assertEquals(1, stalledNonces.size)
        assertTrue("Expected startTimeoutRunnable to be scheduled", transport.pendingTimeout != null)

        // First timeout kills the stalled session, allocates a fresh nonce, and rebinds
        transport.pendingTimeout!!.run()
        assertEquals(2, transport.bindCalls)
        assertEquals(1, stalledSvc.killCalls)
        assertTrue("Expected start_timeout_retry kill reason, got: ${stalledSvc.killReasons}", stalledSvc.killReasons.contains("start_timeout_retry"))
        assertEquals(1, freshSvc.startCalls)
        assertTrue(
            "Expected retry nonce (${freshNonces.first()}) > initial nonce (${stalledNonces.first()})",
            freshNonces.first() > stalledNonces.first(),
        )
        assertEquals(VoiceContract.STATE_LOADING, ctrl.state)

        // Second timeout kills the retried session, releases binding, and exits cleanly to PAUSED_MANUAL
        transport.pendingTimeout!!.run()
        assertEquals(1, freshSvc.killCalls)
        assertTrue("Expected start_timeout_give_up kill reason, got: ${freshSvc.killReasons}", freshSvc.killReasons.contains("start_timeout_give_up"))
        assertEquals(2, transport.unbindCalls)
        assertEquals(VoiceContract.STATE_PAUSED_MANUAL, ctrl.state)
        assertTrue(
            "Expected start timeout message, got: ${host.lastMsg}",
            host.lastMsg?.contains("逾時") == true,
        )
    }

    @Test
    fun audioLevelPromotesLoadingStateToListeningAndCancelsStartTimeout() {
        var capturedNonce = 0L
        var capturedCb: IVoiceCallback? = null
        val svc = FakeVoiceService { nonce, _, cb ->
            capturedNonce = nonce
            capturedCb = cb
            true
        }
        val transport = FakeTransport(micGranted = true) { svc }
        val host = FakeHost()
        val ctrl = VoiceSessionController(ContextWrapper(null), AtomicLong(0L), DiagnosticsRingBuffer(), host, transport)

        ctrl.toggleVoice(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM)
        assertEquals(VoiceContract.STATE_LOADING, ctrl.state)
        assertTrue(transport.pendingTimeout != null)

        capturedCb!!.onAudioLevel(capturedNonce, 45, true, -1)

        assertEquals(VoiceContract.STATE_LISTENING, ctrl.state)
        assertTrue("startTimeoutRunnable should be cancelled once audio flows", transport.pendingTimeout == null)
    }

    @Test
    fun killSessionClearsToggleDebounceForImmediateRestart() {
        val svc = FakeVoiceService { _, _, _ -> true }
        val transport = FakeTransport(micGranted = true) { svc }
        val host = FakeHost()
        val ctrl = VoiceSessionController(ContextWrapper(null), AtomicLong(0L), DiagnosticsRingBuffer(), host, transport)

        ctrl.toggleVoice()
        assertEquals(VoiceContract.STATE_LOADING, ctrl.state)
        ctrl.killSession("open_settings")
        assertEquals(VoiceContract.STATE_IDLE, ctrl.state)

        // Immediate reopen (even within 50ms) succeeds cleanly after killSession
        transport.nowMs += 50L
        ctrl.toggleVoice()
        assertEquals(VoiceContract.STATE_LOADING, ctrl.state)
        assertEquals(2, svc.startCalls)
    }

    private fun withFakeHybridContext(block: (FakeOfflineContext) -> Unit) {
        val tempRoot = Files.createTempDirectory("fk_voice_offline_test").toFile()
        try {
            val fireRedDir = File(tempRoot, OfflineModelRegistry.FIRERED_CTC_DIR_REL).apply { mkdirs() }
            File(fireRedDir, "model.int8.onnx").writeBytes(ByteArray(2048) { 1 })
            File(fireRedDir, "tokens.txt").writeText("0 a\n".repeat(64))

            block(FakeOfflineContext(tempRoot))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun newerUtterancePartialCommitsPreviousDraftAndDropsDelayedStaleFinal() = withFakeHybridContext { ctx ->
        var capturedNonce = 0L
        var capturedCb: IVoiceCallback? = null
        val svc = FakeVoiceService { nonce, _, cb ->
            capturedNonce = nonce
            capturedCb = cb
            true
        }
        val transport = FakeTransport(micGranted = true) { svc }
        val host = FakeHost()
        val ctrl = VoiceSessionController(ctx, AtomicLong(0L), DiagnosticsRingBuffer(), host, transport)

        ctrl.toggleVoice(KeyboardWanderPrefs.VOICE_FIRERED_CTC)
        val cb = capturedCb!!

        cb.onTranscript(capturedNonce, 1, 1, VoiceContract.PHASE_PARTIAL, KeyboardWanderPrefs.VOICE_FIRERED_CTC, "今天天氣很不錯", 0L)
        cb.onTranscript(capturedNonce, 2, 1, VoiceContract.PHASE_PARTIAL, KeyboardWanderPrefs.VOICE_FIRERED_CTC, "我們出去走走", 0L)
        // Delayed final for utterance 1 must be dropped without overwriting utterance 2's partial draft
        cb.onTranscript(capturedNonce, 1, 999, VoiceContract.PHASE_FINAL_REPLACE, KeyboardWanderPrefs.VOICE_FIRERED_CTC, "今天天氣很不錯。", 250L)
        cb.onTranscript(capturedNonce, 2, 999, VoiceContract.PHASE_FINAL_REPLACE, KeyboardWanderPrefs.VOICE_FIRERED_CTC, "我們出去走走。", 280L)

        assertEquals(1, host.finishPartialCount)
        assertEquals(
            listOf(
                Triple(1, VoiceContract.PHASE_PARTIAL, "今天天氣很不錯"),
                Triple(2, VoiceContract.PHASE_PARTIAL, "我們出去走走"),
                Triple(2, VoiceContract.PHASE_FINAL_REPLACE, "我們出去走走。"),
            ),
            host.transcriptEvents,
        )
    }

    @Test
    fun manualInterruptCommitsPartialAndDropsDelayedFinalForInterruptedUtterance() = withFakeHybridContext { ctx ->
        var capturedNonce = 0L
        var capturedCb: IVoiceCallback? = null
        val svc = FakeVoiceService { nonce, _, cb ->
            capturedNonce = nonce
            capturedCb = cb
            true
        }
        val transport = FakeTransport(micGranted = true) { svc }
        val host = FakeHost()
        val ctrl = VoiceSessionController(ctx, AtomicLong(0L), DiagnosticsRingBuffer(), host, transport)

        ctrl.toggleVoice(KeyboardWanderPrefs.VOICE_FIRERED_CTC)
        val cb = capturedCb!!
        cb.onStateChanged(capturedNonce, VoiceContract.STATE_LISTENING)
        cb.onTranscript(capturedNonce, 3, 1, VoiceContract.PHASE_PARTIAL, KeyboardWanderPrefs.VOICE_FIRERED_CTC, "狀態", 0L)

        ctrl.interruptUtteranceOnManualInput()
        assertEquals(1, host.finishPartialCount)
        assertFalse(ctrl.hasPartialComposing)

        cb.onTranscript(capturedNonce, 3, 999, VoiceContract.PHASE_FINAL_REPLACE, KeyboardWanderPrefs.VOICE_FIRERED_CTC, "中太中太", 300L)
        cb.onTranscript(capturedNonce, 4, 1, VoiceContract.PHASE_PARTIAL, KeyboardWanderPrefs.VOICE_FIRERED_CTC, "下一個", 0L)

        assertEquals(
            listOf(
                Triple(3, VoiceContract.PHASE_PARTIAL, "狀態"),
                Triple(4, VoiceContract.PHASE_PARTIAL, "下一個"),
            ),
            host.transcriptEvents,
        )
    }

    @Test
    fun whisperSmallReady_missingModel_errModelMissing_silenceTimeout_andFinishWhileListening() {
        val tempRoot = Files.createTempDirectory("fk_voice_whisper_small_test").toFile()
        try {
            val ctxMissing = FakeOfflineContext(tempRoot)
            val svc = FakeVoiceService { _, _, _ -> true }
            val transportMissing = FakeTransport(micGranted = true) { svc }
            val hostMissing = FakeHost()
            val ctrlMissing = VoiceSessionController(ctxMissing, AtomicLong(0L), DiagnosticsRingBuffer(), hostMissing, transportMissing)
            ctrlMissing.toggleVoice(KeyboardWanderPrefs.VOICE_WHISPER_SMALL)
            assertEquals(0, transportMissing.bindCalls)
            assertEquals(VoiceContract.STATE_IDLE, ctrlMissing.state)
            assertEquals(1, hostMissing.missingCalls)

            // Now create valid Whisper-small pack files
            val wDir = File(tempRoot, OfflineModelRegistry.WHISPER_SMALL_DIR_REL).apply { mkdirs() }
            File(wDir, "small-encoder.int8.onnx").writeBytes(ByteArray(2048) { 1 })
            File(wDir, "small-decoder.int8.onnx").writeBytes(ByteArray(2048) { 2 })
            File(wDir, "small-tokens.txt").writeText("0 a\n".repeat(64))

            var capturedNonce = 0L
            var capturedCb: IVoiceCallback? = null
            val svcReady = FakeVoiceService { nonce, _, cb ->
                capturedNonce = nonce
                capturedCb = cb
                true
            }
            val transport = FakeTransport(micGranted = true) { svcReady }
            val host = FakeHost()
            val ctrl = VoiceSessionController(ctxMissing, AtomicLong(0L), DiagnosticsRingBuffer(), host, transport)

            ctrl.toggleVoice(KeyboardWanderPrefs.VOICE_WHISPER_SMALL)
            assertEquals(KeyboardWanderPrefs.VOICE_WHISPER_SMALL, ctrl.activeEngineMode)
            capturedCb!!.onStateChanged(capturedNonce, VoiceContract.STATE_LISTENING)

            // toggleVoice() during STATE_LISTENING triggers finishSession
            transport.nowMs += 400L
            ctrl.toggleVoice()
            assertEquals(1, svcReady.finishCalls)

            // STATE_CLOSED_SILENCE_TIMEOUT transitions cleanly back to IDLE
            capturedCb!!.onStateChanged(capturedNonce, VoiceContract.STATE_CLOSED_SILENCE_TIMEOUT)
            assertEquals(VoiceContract.STATE_IDLE, ctrl.state)
            assertEquals(1, host.timeoutClosedCalls)

            // ERR_MODEL_MISSING invokes onVoiceModelMissing
            transport.nowMs += 400L
            ctrl.toggleVoice(KeyboardWanderPrefs.VOICE_WHISPER_SMALL)
            capturedCb!!.onError(capturedNonce, VoiceContract.ERR_MODEL_MISSING, "missing")
            assertEquals(1, host.missingCalls)
            assertEquals(VoiceContract.STATE_IDLE, ctrl.state)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun prewarmSkipsFireRedAndExpiresAfterThreeMinutes() {
        val tempRoot = Files.createTempDirectory("fk_voice_prewarm_policy_test").toFile()
        try {
            val zDir = File(tempRoot, OfflineModelRegistry.ZIPFORMER_CTC_DIR_REL).apply { mkdirs() }
            File(zDir, "model.int8.onnx").writeBytes(ByteArray(2048) { 1 })
            File(zDir, "tokens.txt").writeText("0 a\n".repeat(64))
            val fDir = File(tempRoot, OfflineModelRegistry.FIRERED_CTC_DIR_REL).apply { mkdirs() }
            File(fDir, "model.int8.onnx").writeBytes(ByteArray(2048) { 2 })
            File(fDir, "tokens.txt").writeText("0 a\n".repeat(64))

            val ctx = FakeOfflineContext(tempRoot)
            val svc = FakeVoiceService { _, _, _ -> true }
            val transport = FakeTransport(micGranted = true) { svc }
            val host = FakeHost(
                prefs = KeyboardWanderPrefs(voiceEngineMode = KeyboardWanderPrefs.VOICE_FIRERED_CTC),
            )
            val ctrl = VoiceSessionController(ctx, AtomicLong(0L), DiagnosticsRingBuffer(), host, transport)

            // Use FireRedASR2-CTC once, close it, and ensure auto-prewarm is skipped to avoid ~740MB paging lag.
            ctrl.toggleVoice(KeyboardWanderPrefs.VOICE_FIRERED_CTC)
            ctrl.killSession("done")
            ctrl.unbindIfIdle()
            ctrl.prewarmIfReady(sensitive = false, voiceReadyNow = true)
            assertEquals(0, svc.prewarmCalls)

            // Whisper-small (~358 MB encoder/decoder) also skips auto-prewarm to prevent typing lag.
            val wDir = File(tempRoot, OfflineModelRegistry.WHISPER_SMALL_DIR_REL).apply { mkdirs() }
            File(wDir, "small-encoder.int8.onnx").writeBytes(ByteArray(2048) { 3 })
            File(wDir, "small-decoder.int8.onnx").writeBytes(ByteArray(2048) { 4 })
            File(wDir, "small-tokens.txt").writeText("0 a\n".repeat(64))
            host.prefs = KeyboardWanderPrefs(voiceEngineMode = KeyboardWanderPrefs.VOICE_WHISPER_SMALL)
            ctrl.prewarmIfReady(sensitive = false, voiceReadyNow = true)
            assertEquals(0, svc.prewarmCalls)

            // Switch to Zipformer-CTC within 3 minutes -> prewarm allowed.
            host.prefs = KeyboardWanderPrefs(voiceEngineMode = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC)
            transport.nowMs += 60_000L
            ctrl.prewarmIfReady(sensitive = false, voiceReadyNow = true)
            assertTrue("Expected Zipformer prewarm within 3 min", svc.prewarmCalls >= 1)

            // Advance past 3-minute recency window -> Zipformer-CTC auto-prewarm stops.
            val beforeExpired = svc.prewarmCalls
            transport.nowMs += VoiceSessionController.PREWARM_RECENT_WINDOW_MS + 1_000L
            ctrl.unbindIfIdle()
            ctrl.prewarmIfReady(sensitive = false, voiceReadyNow = true)
            assertEquals(beforeExpired, svc.prewarmCalls)

            // Lightweight Streaming Zipformer (~25 MB) remains prewarm-eligible up to 15 minutes.
            val sDir = File(tempRoot, OfflineModelRegistry.STREAMING_ZH_DIR_REL).apply { mkdirs() }
            File(sDir, "encoder-epoch-99-avg-1.int8.onnx").writeBytes(ByteArray(2048) { 1 })
            File(sDir, "decoder-epoch-99-avg-1.int8.onnx").writeBytes(ByteArray(2048) { 1 })
            File(sDir, "joiner-epoch-99-avg-1.int8.onnx").writeBytes(ByteArray(2048) { 1 })
            File(sDir, "tokens.txt").writeText("0 a\n".repeat(64))
            host.prefs = KeyboardWanderPrefs(voiceEngineMode = KeyboardWanderPrefs.VOICE_STREAMING_ZH)
            ctrl.prewarmIfReady(sensitive = false, voiceReadyNow = true)
            assertTrue("Expected Streaming Zipformer prewarm within 15 min", svc.prewarmCalls > beforeExpired)

            val beforeStreamExpired = svc.prewarmCalls
            transport.nowMs += VoiceSessionController.PREWARM_RECENT_WINDOW_STREAMING_MS + 1_000L
            ctrl.unbindIfIdle()
            ctrl.prewarmIfReady(sensitive = false, voiceReadyNow = true)
            assertEquals(beforeStreamExpired, svc.prewarmCalls)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun emptyFinalClearsPartialAndStaleUtteranceIdIsDropped() {
        val tempRoot = Files.createTempDirectory("fk_voice_clear_partial_test").toFile()
        try {
            val zDir = File(tempRoot, OfflineModelRegistry.ZIPFORMER_CTC_DIR_REL).apply { mkdirs() }
            File(zDir, "model.int8.onnx").writeBytes(ByteArray(2048) { 1 })
            File(zDir, "tokens.txt").writeText("0 a\n".repeat(64))

            var capturedNonce = 0L
            var capturedCb: IVoiceCallback? = null
            val svc = FakeVoiceService { nonce, _, cb ->
                capturedNonce = nonce
                capturedCb = cb
                true
            }
            val transport = FakeTransport(micGranted = true) { svc }
            val host = FakeHost(prefs = KeyboardWanderPrefs(voiceEngineMode = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC))
            val ctrl = VoiceSessionController(FakeOfflineContext(tempRoot), AtomicLong(0L), DiagnosticsRingBuffer(), host, transport)

            ctrl.toggleVoice(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC)
            val cb = capturedCb!!
            cb.onTranscript(capturedNonce, 1, 1, VoiceContract.PHASE_PARTIAL, KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC, "測試", 20L)
            assertTrue(ctrl.hasPartialComposing)

            // Empty final for same utterance clears stuck grey partial composing text without committing empty string.
            cb.onTranscript(capturedNonce, 1, 999, VoiceContract.PHASE_FINAL_REPLACE, KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC, "", 20L)
            assertFalse(ctrl.hasPartialComposing)
            assertEquals(1, host.clearPartialCount)
            assertEquals(1, host.transcriptEvents.size)

            // Delayed final for older utteranceId (< composingUtteranceId) must NOT clobber utterance 3's composing draft.
            cb.onTranscript(capturedNonce, 3, 1, VoiceContract.PHASE_PARTIAL, KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC, "第三句", 20L)
            cb.onTranscript(capturedNonce, 2, 999, VoiceContract.PHASE_FINAL_REPLACE, KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC, "舊第二句", 20L)
            assertTrue(ctrl.hasPartialComposing)
            assertEquals(2, host.transcriptEvents.size)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun twoPassContinuousSpeechBuffersNextStage1PartialUntilStage2FinalCommits() = withFakeHybridContext { ctx ->
        var capturedNonce = 0L
        var capturedCb: IVoiceCallback? = null
        val svc = FakeVoiceService { nonce, _, cb ->
            capturedNonce = nonce
            capturedCb = cb
            true
        }
        val transport = FakeTransport(micGranted = true) { svc }
        val host = FakeHost(prefs = KeyboardWanderPrefs(voiceEngineMode = KeyboardWanderPrefs.VOICE_FIRERED_CTC))
        val ctrl = VoiceSessionController(ctx, AtomicLong(0L), DiagnosticsRingBuffer(), host, transport)

        ctrl.toggleVoice(KeyboardWanderPrefs.VOICE_FIRERED_CTC)
        val cb = capturedCb!!

        // Stage-1 (25MB Streaming) displays utterance 1 fast preview immediately
        cb.onTranscript(capturedNonce, 1, 1, VoiceContract.PHASE_PARTIAL, KeyboardWanderPrefs.VOICE_STREAMING_ZH, "買裡的電池", 250L)
        // Continuous speech: user already started utterance 2 BEFORE Stage-2 finishes refining utterance 1
        cb.onTranscript(capturedNonce, 2, 1, VoiceContract.PHASE_PARTIAL, KeyboardWanderPrefs.VOICE_STREAMING_ZH, "平衡模", 180L)
        cb.onTranscript(capturedNonce, 2, 2, VoiceContract.PHASE_PARTIAL, KeyboardWanderPrefs.VOICE_STREAMING_ZH, "平衡模式", 180L)

        // Utterance 1 MUST NOT have been prematurely committed raw; safety timeout is armed
        assertEquals(0, host.finishPartialCount)
        assertEquals(1, host.transcriptEvents.size)
        assertTrue("Expected deferred partial timeout to be armed", transport.pendingTimeout != null)

        // Stage-2 (FireRedASR2-CTC) delivers refined utterance 1 -> commits utterance 1 AND immediately displays buffered utterance 2!
        cb.onTranscript(capturedNonce, 1, 999, VoiceContract.PHASE_FINAL_REPLACE, KeyboardWanderPrefs.VOICE_FIRERED_CTC, "MyASUS 裡的電池", 680L)
        assertEquals(0, host.finishPartialCount)
        assertTrue("Deferred partial timeout should be cancelled once Stage-2 commits", transport.pendingTimeout == null)
        assertTrue(ctrl.hasPartialComposing)

        // Stage-2 finishes utterance 2 cleanly
        cb.onTranscript(capturedNonce, 2, 999, VoiceContract.PHASE_FINAL_REPLACE, KeyboardWanderPrefs.VOICE_FIRERED_CTC, "平衡模式與壽命", 540L)
        assertFalse(ctrl.hasPartialComposing)

        assertEquals(
            listOf(
                Triple(1, VoiceContract.PHASE_PARTIAL, "買裡的電池"),
                Triple(1, VoiceContract.PHASE_FINAL_REPLACE, "MyASUS 裡的電池"),
                Triple(2, VoiceContract.PHASE_PARTIAL, "平衡模式"),
                Triple(2, VoiceContract.PHASE_FINAL_REPLACE, "平衡模式與壽命"),
            ),
            host.transcriptEvents,
        )
    }

    @Test
    fun twoPassDeferredPartialFlushesCleanlyIfStage2TimesOut() = withFakeHybridContext { ctx ->
        var capturedNonce = 0L
        var capturedCb: IVoiceCallback? = null
        val svc = FakeVoiceService { nonce, _, cb ->
            capturedNonce = nonce
            capturedCb = cb
            true
        }
        val transport = FakeTransport(micGranted = true) { svc }
        val host = FakeHost(prefs = KeyboardWanderPrefs(voiceEngineMode = KeyboardWanderPrefs.VOICE_FIRERED_CTC))
        val ctrl = VoiceSessionController(ctx, AtomicLong(0L), DiagnosticsRingBuffer(), host, transport)

        ctrl.toggleVoice(KeyboardWanderPrefs.VOICE_FIRERED_CTC)
        val cb = capturedCb!!
        cb.onTranscript(capturedNonce, 1, 1, VoiceContract.PHASE_PARTIAL, KeyboardWanderPrefs.VOICE_STREAMING_ZH, "第一句草稿", 200L)
        cb.onTranscript(capturedNonce, 2, 1, VoiceContract.PHASE_PARTIAL, KeyboardWanderPrefs.VOICE_STREAMING_ZH, "第二句草稿", 180L)
        assertTrue(transport.pendingTimeout != null)

        // Fire safety timeout -> commits utterance 1 draft and displays utterance 2 immediately
        transport.pendingTimeout!!.run()
        assertEquals(1, host.finishPartialCount)
        // Late Stage-2 final for utterance 1 must now be dropped safely
        cb.onTranscript(capturedNonce, 1, 999, VoiceContract.PHASE_FINAL_REPLACE, KeyboardWanderPrefs.VOICE_FIRERED_CTC, "遲到定稿", 2500L)

        assertEquals(
            listOf(
                Triple(1, VoiceContract.PHASE_PARTIAL, "第一句草稿"),
                Triple(2, VoiceContract.PHASE_PARTIAL, "第二句草稿"),
            ),
            host.transcriptEvents,
        )
    }

    @Test
    fun twoPassPrewarmWarmsOnlyTinyStreamingModelForHeavyEngines() {
        val tempRoot = Files.createTempDirectory("fk_voice_twopass_prewarm_test").toFile()
        try {
            val fDir = File(tempRoot, OfflineModelRegistry.FIRERED_CTC_DIR_REL).apply { mkdirs() }
            File(fDir, "model.int8.onnx").writeBytes(ByteArray(2048) { 1 })
            File(fDir, "tokens.txt").writeText("0 a\n".repeat(64))
            val sDir = File(tempRoot, OfflineModelRegistry.STREAMING_ZH_DIR_REL).apply { mkdirs() }
            File(sDir, "encoder-epoch-99-avg-1.int8.onnx").writeBytes(ByteArray(2048) { 1 })
            File(sDir, "decoder-epoch-99-avg-1.int8.onnx").writeBytes(ByteArray(2048) { 1 })
            File(sDir, "joiner-epoch-99-avg-1.int8.onnx").writeBytes(ByteArray(2048) { 1 })
            File(sDir, "tokens.txt").writeText("0 a\n".repeat(64))

            val prewarmedModes = mutableListOf<Int>()
            val svc = object : IVoiceService.Default() {
                override fun getProtocolVersion(): Int = VoiceContract.PROTOCOL_VERSION
                override fun prewarm(engineMode: Int, vadThresholdX100: Int) {
                    prewarmedModes += engineMode
                }
                override fun startSession(
                    sessionNonce: Long,
                    engineMode: Int,
                    convertToTaiwanTrad: Boolean,
                    silenceTimeoutSec: Int,
                    vadThresholdX100: Int,
                    callback: IVoiceCallback?,
                ): Boolean = true
            }
            val transport = FakeTransport(micGranted = true) { svc }
            val host = FakeHost(
                prefs = KeyboardWanderPrefs(
                    voiceEngineMode = KeyboardWanderPrefs.VOICE_FIRERED_CTC,
                    voiceStreamingFastPreviewEnabled = true,
                ),
            )
            val ctrl = VoiceSessionController(FakeOfflineContext(tempRoot), AtomicLong(0L), DiagnosticsRingBuffer(), host, transport)

            ctrl.toggleVoice(KeyboardWanderPrefs.VOICE_FIRERED_CTC)
            ctrl.killSession("done")
            ctrl.unbindIfIdle()

            ctrl.prewarmIfReady(sensitive = false, voiceReadyNow = true)
            assertEquals(listOf(KeyboardWanderPrefs.VOICE_STREAMING_ZH), prewarmedModes)

            // With default opt-in flag OFF (false), heavy engines do NOT prewarm Streaming even when installed
            prewarmedModes.clear()
            host.prefs = KeyboardWanderPrefs(voiceEngineMode = KeyboardWanderPrefs.VOICE_FIRERED_CTC)
            ctrl.unbindIfIdle()
            ctrl.prewarmIfReady(sensitive = false, voiceReadyNow = true)
            assertTrue(prewarmedModes.isEmpty())
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}

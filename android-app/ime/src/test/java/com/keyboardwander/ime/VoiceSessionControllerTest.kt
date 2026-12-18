package com.keyboardwander.ime

import android.content.ContextWrapper
import android.content.ServiceConnection
import android.os.DeadObjectException
import android.os.IBinder
import com.keyboardwander.ipc.IVoiceCallback
import com.keyboardwander.ipc.IVoiceService
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.VoiceContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicLong

class VoiceSessionControllerTest {

    private class FakeTransport(
        var micGranted: Boolean = true,
        var autoConnectOnBind: Boolean = true,
        var serviceFactory: (() -> IVoiceService)? = null,
    ) : VoiceServiceTransport {
        var bindCalls = 0
        var unbindCalls = 0
        var pendingTimeout: Runnable? = null
        private var currentService: IVoiceService? = null

        override fun hasMicPermission(): Boolean = micGranted

        override fun bind(conn: ServiceConnection, important: Boolean): Boolean {
            bindCalls++
            currentService = serviceFactory?.invoke()
            if (autoConnectOnBind) {
                conn.onServiceConnected(null, null)
            }
            return true
        }

        override fun unbind(conn: ServiceConnection) {
            unbindCalls++
        }

        override fun asInterface(binder: IBinder?): IVoiceService? = currentService

        override fun scheduleTimeout(delayMs: Long, runnable: Runnable) {
            pendingTimeout = runnable
        }

        override fun cancelTimeout(runnable: Runnable) {
            if (pendingTimeout === runnable) pendingTimeout = null
        }
    }

    private class FakeHost(
        var prefs: KeyboardWanderPrefs = KeyboardWanderPrefs(voiceEngineMode = KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM),
    ) : VoiceSessionController.Host {
        val stateHistory = mutableListOf<Pair<Int, String?>>()
        var lastState: Int = VoiceContract.STATE_IDLE
        var lastMsg: String? = null

        override fun runOnUiThreadSafe(action: () -> Unit) = action()
        override fun currentPrefs(): KeyboardWanderPrefs = prefs
        override fun isSimplifiedMode(): Boolean = false
        override fun isUserUnlockedSafe(): Boolean = true
        override fun isDeviceLockedSafe(): Boolean = false
        override fun isArmorOrPasswordLocked(): Boolean = false
        override fun onPrepareStartUi(targetMode: Int) {}
        override fun onVoiceModelMissing() {}
        override fun onUpdateVoiceBarState(state: Int, customMessage: String?) {
            lastState = state
            lastMsg = customMessage
            stateHistory += state to customMessage
        }
        override fun onUpdateVoiceModelReadyIndicator(ready: Boolean) {}
        override fun onAudioLevel(level0To100: Int, speechDetected: Boolean, silenceRemainingSec: Int) {}
        override fun onTranscript(phase: Int, engineMode: Int, text: String, ttftMs: Long) {}
        override fun onFinishPartialComposing() {}
        override fun onSilenceTimeoutClosed() {}
        override fun onServiceRestartedToast(message: String) {}
        override fun onTrimMemoryAfterVoiceStop() {}
    }

    private class FakeVoiceService(
        private val onStart: (Long, Int, IVoiceCallback?) -> Boolean,
    ) : IVoiceService.Default() {
        var startCalls = 0
        override fun getProtocolVersion(): Int = VoiceContract.PROTOCOL_VERSION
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
}

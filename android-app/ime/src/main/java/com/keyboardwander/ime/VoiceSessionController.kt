package com.keyboardwander.ime

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.DeadObjectException
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.RemoteException
import android.os.SystemClock
import com.keyboardwander.ipc.IVoiceCallback
import com.keyboardwander.ipc.IVoiceService
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.OfflineModelRegistry
import com.keyboardwander.ipc.VoiceContract
import java.util.concurrent.atomic.AtomicLong

internal interface VoiceServiceTransport {
    fun hasMicPermission(): Boolean
    fun bind(conn: ServiceConnection, important: Boolean): Boolean
    fun unbind(conn: ServiceConnection)
    fun asInterface(binder: IBinder?): IVoiceService?
    fun scheduleTimeout(delayMs: Long, runnable: Runnable) {}
    fun cancelTimeout(runnable: Runnable) {}
}

internal class AndroidVoiceServiceTransport(private val context: Context) : VoiceServiceTransport {
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun hasMicPermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    override fun bind(conn: ServiceConnection, important: Boolean): Boolean {
        val intent = Intent().setClassName(context.packageName, VoiceContract.SERVICE_CLASS_NAME)
        var bindFlags = Context.BIND_AUTO_CREATE
        if (important) {
            bindFlags = bindFlags or Context.BIND_IMPORTANT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                bindFlags = bindFlags or Context.BIND_INCLUDE_CAPABILITIES
            }
        }
        return context.bindService(intent, conn, bindFlags)
    }

    override fun unbind(conn: ServiceConnection) {
        runCatching { context.unbindService(conn) }
    }

    override fun asInterface(binder: IBinder?): IVoiceService? =
        IVoiceService.Stub.asInterface(binder)

    override fun scheduleTimeout(delayMs: Long, runnable: Runnable) {
        mainHandler.removeCallbacks(runnable)
        mainHandler.postDelayed(runnable, delayMs)
    }

    override fun cancelTimeout(runnable: Runnable) {
        mainHandler.removeCallbacks(runnable)
    }
}

/**
 * Single-owner IPC & lifecycle controller for :ime <-> :offline_ai voice sessions.
 * Strictly air-gapped (zero network / ML / SpeechRecognizer imports; Gate 4B & 4C1 clean).
 */
internal class VoiceSessionController(
    private val context: Context,
    private val sessionNonceGen: AtomicLong,
    private val diag: DiagnosticsRingBuffer,
    private val host: Host,
    private val transport: VoiceServiceTransport = AndroidVoiceServiceTransport(context),
) {
    interface Host {
        fun runOnUiThreadSafe(action: () -> Unit)
        fun currentPrefs(): KeyboardWanderPrefs
        fun isSimplifiedMode(): Boolean
        fun isUserUnlockedSafe(): Boolean
        fun isDeviceLockedSafe(): Boolean
        fun isArmorOrPasswordLocked(): Boolean
        fun onPrepareStartUi(targetMode: Int)
        fun onVoiceModelMissing()
        fun onUpdateVoiceBarState(state: Int, customMessage: String? = null)
        fun onUpdateVoiceModelReadyIndicator(ready: Boolean)
        fun onAudioLevel(level0To100: Int, speechDetected: Boolean, silenceRemainingSec: Int)
        fun onTranscript(phase: Int, engineMode: Int, text: String, ttftMs: Long)
        fun onFinishPartialComposing()
        fun onSilenceTimeoutClosed()
        fun onServiceRestartedToast(message: String)
        fun onTrimMemoryAfterVoiceStop()
    }

    var state: Int = VoiceContract.STATE_IDLE
        private set
    var activeNonce: Long = 0L
        private set
    var activeEngineMode: Int = KeyboardWanderPrefs.VOICE_WHISPER
        private set
    private var sessionOverrideMode: Int? = null
    var hasPartialComposing: Boolean = false
    var lastOfflineUsedMs: Long = 0L
        private set

    private var voiceService: IVoiceService? = null
    private var voiceBinder: IBinder? = null
    private var voiceBound: Boolean = false
    private var boundImportant: Boolean = false
    private var failedStartNonce: Long = 0L
    private var rebindAttemptedNonce: Long = 0L

    val isOpen: Boolean
        get() = state != VoiceContract.STATE_IDLE

    val isActiveListeningOrTranscribing: Boolean
        get() = state == VoiceContract.STATE_LISTENING || state == VoiceContract.STATE_TRANSCRIBING

    fun isOfflineVoiceRecentlyUsed(): Boolean =
        lastOfflineUsedMs > 0L && (SystemClock.elapsedRealtime() - lastOfflineUsedMs) <= 15L * 60_000L

    private val bindTimeoutRunnable = Runnable {
        host.runOnUiThreadSafe {
            if (voiceService == null && voiceBound) {
                releaseBinding()
                if (state == VoiceContract.STATE_LOADING) {
                    state = VoiceContract.STATE_PAUSED_MANUAL
                    activeNonce = 0L
                    failedStartNonce = 0L
                    sessionOverrideMode = null
                    hasPartialComposing = false
                    host.onUpdateVoiceBarState(VoiceContract.STATE_PAUSED_MANUAL, "連線語音服務逾時，請重試")
                }
            }
        }
    }

    private fun releaseBinding() {
        transport.cancelTimeout(bindTimeoutRunnable)
        unlinkDeathRecipient()
        voiceService = null
        if (voiceBound) {
            transport.unbind(voiceConn)
            voiceBound = false
            boundImportant = false
        }
    }

    private val voiceDeathRecipient: IBinder.DeathRecipient = IBinder.DeathRecipient {
        host.runOnUiThreadSafe {
            diag.record(DiagnosticsRingBuffer.EVT_OFFLINE_AI_DIED, activeNonce)
            releaseBinding()
            state = VoiceContract.STATE_IDLE
            activeNonce = 0L
            failedStartNonce = 0L
            sessionOverrideMode = null
            hasPartialComposing = false
            host.onUpdateVoiceBarState(VoiceContract.STATE_IDLE)
            host.onServiceRestartedToast("語音服務已重啟，請再按一次")
        }
    }

    private fun unlinkDeathRecipient() {
        val b = voiceBinder
        voiceBinder = null
        if (b != null) {
            runCatching { b.unlinkToDeath(voiceDeathRecipient, 0) }
        }
    }

    internal val voiceConn: ServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            transport.cancelTimeout(bindTimeoutRunnable)
            unlinkDeathRecipient()
            val svc = transport.asInterface(service)
            val proto = runCatching { svc?.protocolVersion ?: 0 }.getOrDefault(0)
            if (svc == null || proto < VoiceContract.PROTOCOL_VERSION) {
                releaseBinding()
                state = VoiceContract.STATE_PAUSED_MANUAL
                activeNonce = 0L
                host.onUpdateVoiceBarState(VoiceContract.STATE_PAUSED_MANUAL, "語音服務協定版本不相容 ($proto)")
                return
            }
            voiceService = svc
            voiceBinder = service
            runCatching { service?.linkToDeath(voiceDeathRecipient, 0) }

            val prefs = host.currentPrefs()
            if (state == VoiceContract.STATE_LOADING && activeNonce > 0L) {
                launchOnBoundService(activeNonce)
            } else if (state == VoiceContract.STATE_IDLE && isOfflineVoiceRecentlyUsed() &&
                prefs.voiceEngineMode != KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM &&
                !host.isArmorOrPasswordLocked() && host.isUserUnlockedSafe() &&
                OfflineModelRegistry.isEngineReady(context, prefs.voiceEngineMode)
            ) {
                runCatching { svc.prewarm(prefs.voiceEngineMode, prefs.vadThresholdX100()) }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            // Release stale binding flag cleanly so the next user tap actively rebinds
            // instead of silently returning early when boundImportant remained true.
            releaseBinding()
            state = VoiceContract.STATE_IDLE
            activeNonce = 0L
            failedStartNonce = 0L
            sessionOverrideMode = null
            hasPartialComposing = false
            host.runOnUiThreadSafe {
                if (state == VoiceContract.STATE_IDLE && activeNonce == 0L) {
                    host.onUpdateVoiceBarState(VoiceContract.STATE_IDLE)
                }
            }
        }

        override fun onBindingDied(name: ComponentName?) {
            host.runOnUiThreadSafe {
                diag.record(DiagnosticsRingBuffer.EVT_OFFLINE_AI_DIED, activeNonce)
                releaseBinding()
                state = VoiceContract.STATE_IDLE
                activeNonce = 0L
                failedStartNonce = 0L
                sessionOverrideMode = null
                hasPartialComposing = false
                host.onUpdateVoiceBarState(VoiceContract.STATE_IDLE)
                host.onServiceRestartedToast("語音服務已重啟，請再按一次")
            }
        }

        override fun onNullBinding(name: ComponentName?) {
            host.runOnUiThreadSafe {
                releaseBinding()
                state = VoiceContract.STATE_PAUSED_MANUAL
                activeNonce = 0L
                failedStartNonce = 0L
                sessionOverrideMode = null
                hasPartialComposing = false
                host.onUpdateVoiceBarState(VoiceContract.STATE_PAUSED_MANUAL, "語音服務繫結異常，請重試")
            }
        }
    }

    internal val voiceCallback = object : IVoiceCallback.Stub() {
        override fun onTranscript(
            sessionNonce: Long,
            utteranceId: Int,
            revisionSeq: Int,
            phase: Int,
            engineMode: Int,
            displayText: String?,
            ttftMs: Long,
        ) {
            val text = displayText.orEmpty()
            if (text.isEmpty()) return
            host.runOnUiThreadSafe {
                if (sessionNonce != activeNonce || host.isArmorOrPasswordLocked() || host.isDeviceLockedSafe()) {
                    return@runOnUiThreadSafe
                }
                if (ttftMs > 0L) {
                    diag.record(DiagnosticsRingBuffer.EVT_VOICE_TTFT_MS, sessionNonce, ttftMs.toInt())
                }
                hasPartialComposing = (phase == VoiceContract.PHASE_PARTIAL)
                host.onTranscript(phase, engineMode, text, ttftMs)
            }
        }

        override fun onStateChanged(sessionNonce: Long, newState: Int) {
            host.runOnUiThreadSafe {
                if (sessionNonce != activeNonce || host.isArmorOrPasswordLocked() || host.isDeviceLockedSafe()) {
                    return@runOnUiThreadSafe
                }
                when (newState) {
                    VoiceContract.STATE_CLOSED_SILENCE_TIMEOUT -> {
                        if (hasPartialComposing) {
                            host.onFinishPartialComposing()
                        }
                        hasPartialComposing = false
                        diag.record(DiagnosticsRingBuffer.EVT_VOICE_STOP, sessionNonce)
                        state = VoiceContract.STATE_IDLE
                        activeNonce = 0L
                        sessionOverrideMode = null
                        host.onTrimMemoryAfterVoiceStop()
                        host.onSilenceTimeoutClosed()
                    }
                    VoiceContract.STATE_PAUSED_MANUAL -> {
                        state = VoiceContract.STATE_PAUSED_MANUAL
                        if (hasPartialComposing) {
                            host.onFinishPartialComposing()
                        }
                        hasPartialComposing = false
                        host.onUpdateVoiceBarState(VoiceContract.STATE_PAUSED_MANUAL)
                    }
                    else -> {
                        state = newState
                        host.onUpdateVoiceBarState(newState)
                    }
                }
            }
        }

        override fun onAudioLevel(
            sessionNonce: Long,
            level0To100: Int,
            speechDetected: Boolean,
            silenceRemainingSec: Int,
        ) {
            host.runOnUiThreadSafe {
                if (sessionNonce != activeNonce) return@runOnUiThreadSafe
                host.onAudioLevel(level0To100, speechDetected, silenceRemainingSec)
            }
        }

        override fun onError(sessionNonce: Long, errorCode: Int, detail: String?) {
            host.runOnUiThreadSafe {
                val matchesActive = (sessionNonce == activeNonce)
                val matchesFailedStart = (sessionNonce > 0L && sessionNonce == failedStartNonce)
                if (!matchesActive && !matchesFailedStart) return@runOnUiThreadSafe
                if (matchesFailedStart) failedStartNonce = 0L
                diag.record(DiagnosticsRingBuffer.EVT_VOICE_ERROR, sessionNonce, errorCode)
                if (hasPartialComposing) {
                    host.onFinishPartialComposing()
                }
                hasPartialComposing = false
                if (errorCode == VoiceContract.ERR_MODEL_MISSING) {
                    killSession("model_missing_ipc")
                    host.onVoiceModelMissing()
                    return@runOnUiThreadSafe
                }
                if (errorCode == VoiceContract.ERR_ENGINE_ERR &&
                    detail == VoiceContract.DETAIL_SERVICE_RESTARTING &&
                    rebindAttemptedNonce != sessionNonce
                ) {
                    rebindForRetry(sessionNonce)
                    return@runOnUiThreadSafe
                }
                state = VoiceContract.STATE_PAUSED_MANUAL
                activeNonce = 0L
                val msg = when (errorCode) {
                    VoiceContract.ERR_NO_MIC_PERM -> "請點 ⚙ 授予麥克風權限"
                    VoiceContract.ERR_AUDIO_ZERO_BLOCKED -> "靜音幀（系統麥克風受限）"
                    VoiceContract.ERR_FGS_DENIED -> "系統拒絕背景錄音，請重試"
                    VoiceContract.ERR_ENGINE_ERR -> detail ?: "系統／Google 語音無法使用"
                    else -> "語音引擎錯誤 ($errorCode)"
                }
                host.onUpdateVoiceBarState(VoiceContract.STATE_PAUSED_MANUAL, msg)
            }
        }
    }

    fun toggleVoice(overrideEngineMode: Int? = null) {
        if (!host.isUserUnlockedSafe() || host.isDeviceLockedSafe()) {
            host.onUpdateVoiceBarState(VoiceContract.STATE_PAUSED_MANUAL, "鎖屏狀態停用語音")
            return
        }
        if (host.isArmorOrPasswordLocked()) {
            host.onUpdateVoiceBarState(VoiceContract.STATE_PAUSED_MANUAL, "密碼框已鎖定停用語音")
            return
        }
        if (overrideEngineMode == null && state == VoiceContract.STATE_LISTENING) {
            state = VoiceContract.STATE_TRANSCRIBING
            host.onUpdateVoiceBarState(VoiceContract.STATE_TRANSCRIBING)
            runCatching { voiceService?.finishSession(activeNonce) }
            return
        }
        if (overrideEngineMode == null &&
            (state == VoiceContract.STATE_LOADING || state == VoiceContract.STATE_TRANSCRIBING)
        ) {
            killSession("user_closed_bar")
            return
        }

        val prefs = host.currentPrefs()
        if (overrideEngineMode != null) {
            sessionOverrideMode = overrideEngineMode
        }
        val targetMode = when {
            overrideEngineMode != null -> overrideEngineMode
            state == VoiceContract.STATE_PAUSED_MANUAL -> sessionOverrideMode ?: prefs.voiceEngineMode
            else -> prefs.voiceEngineMode
        }

        if (!transport.hasMicPermission()) {
            activeEngineMode = targetMode
            state = VoiceContract.STATE_PAUSED_MANUAL
            activeNonce = 0L
            failedStartNonce = 0L
            host.onPrepareStartUi(targetMode)
            host.onUpdateVoiceBarState(VoiceContract.STATE_PAUSED_MANUAL, "請點 ⚙ 授予麥克風權限")
            return
        }

        if (targetMode != KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM) {
            val modelReady = OfflineModelRegistry.isEngineReady(context, targetMode)
            host.onUpdateVoiceModelReadyIndicator(modelReady)
            if (!modelReady) {
                if (state != VoiceContract.STATE_IDLE) {
                    killSession("model_missing")
                }
                host.onVoiceModelMissing()
                return
            }
        }

        activeEngineMode = targetMode
        if (targetMode != KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM) {
            lastOfflineUsedMs = SystemClock.elapsedRealtime()
        }
        host.onPrepareStartUi(targetMode)

        val nonce = sessionNonceGen.incrementAndGet()
        activeNonce = nonce
        failedStartNonce = 0L
        state = VoiceContract.STATE_LOADING
        host.onUpdateVoiceBarState(VoiceContract.STATE_LOADING)
        diag.record(DiagnosticsRingBuffer.EVT_VOICE_START, nonce)

        if (voiceService != null) {
            launchOnBoundService(nonce)
        } else {
            bindServiceSafe(important = true)
        }
    }

    fun prewarmIfReady(sensitive: Boolean, voiceReadyNow: Boolean) {
        val prefs = host.currentPrefs()
        if (sensitive || !voiceReadyNow || state != VoiceContract.STATE_IDLE ||
            prefs.voiceEngineMode == KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM ||
            !isOfflineVoiceRecentlyUsed()
        ) return
        val existing = voiceService
        if (existing != null) {
            runCatching { existing.prewarm(prefs.voiceEngineMode, prefs.vadThresholdX100()) }
            return
        }
        if (!voiceBound) {
            bindServiceSafe(important = false)
        }
    }

    fun interruptUtteranceOnManualInput() {
        if (isActiveListeningOrTranscribing) {
            if (hasPartialComposing) {
                host.onFinishPartialComposing()
                hasPartialComposing = false
            }
            runCatching { voiceService?.interruptCurrentUtterance(activeNonce) }
        }
    }

    fun killSession(reason: String, notifyIdleUi: Boolean = true) {
        val nonce = activeNonce
        diag.record(DiagnosticsRingBuffer.EVT_VOICE_STOP, nonce)
        activeNonce = 0L
        state = VoiceContract.STATE_IDLE
        sessionOverrideMode = null
        hasPartialComposing = false
        runCatching { voiceService?.killAudioSession(nonce, reason) }
        host.onTrimMemoryAfterVoiceStop()
        if (notifyIdleUi) {
            host.runOnUiThreadSafe {
                if (state == VoiceContract.STATE_IDLE && activeNonce == 0L) {
                    host.onUpdateVoiceBarState(VoiceContract.STATE_IDLE)
                }
            }
        }
    }

    fun unbindIfIdle() {
        if (voiceBound && state == VoiceContract.STATE_IDLE) {
            releaseBinding()
        }
    }

    fun destroy() {
        if (state != VoiceContract.STATE_IDLE) {
            killSession("service_destroy")
        }
        releaseBinding()
    }

    private fun rebindForRetry(nonce: Long) {
        rebindAttemptedNonce = nonce
        failedStartNonce = 0L
        releaseBinding()
        activeNonce = nonce
        state = VoiceContract.STATE_LOADING
        host.onUpdateVoiceBarState(VoiceContract.STATE_LOADING)
        bindServiceSafe(important = true)
    }

    private fun bindServiceSafe(important: Boolean) {
        // Avoid duplicate bindService() calls when a binding is already in flight
        if (voiceBound) {
            if (!important || boundImportant) return
            releaseBinding()
        }
        voiceBound = transport.bind(voiceConn, important)
        boundImportant = voiceBound && important
        if (voiceBound && voiceService == null) {
            transport.scheduleTimeout(BIND_TIMEOUT_MS, bindTimeoutRunnable)
        }
        if (!voiceBound && important) {
            state = VoiceContract.STATE_PAUSED_MANUAL
            activeNonce = 0L
            host.onUpdateVoiceBarState(VoiceContract.STATE_PAUSED_MANUAL, "無法連接語音服務進程")
        }
    }

    private fun launchOnBoundService(nonce: Long) {
        val prefs = host.currentPrefs()
        val svc = voiceService
        if (svc == null) {
            if (rebindAttemptedNonce != nonce) {
                rebindForRetry(nonce)
                return
            }
            state = VoiceContract.STATE_PAUSED_MANUAL
            activeNonce = 0L
            host.onUpdateVoiceBarState(VoiceContract.STATE_PAUSED_MANUAL, "語音服務未連線，請重試")
            return
        }
        val result = runCatching {
            svc.startSession(
                nonce,
                activeEngineMode,
                !host.isSimplifiedMode(),
                prefs.voiceSilenceTimeoutSec,
                prefs.vadThresholdX100(),
                voiceCallback,
            )
        }
        result.onFailure { err ->
            if ((err is DeadObjectException || err is RemoteException) && rebindAttemptedNonce != nonce) {
                rebindForRetry(nonce)
                return
            }
            state = VoiceContract.STATE_PAUSED_MANUAL
            activeNonce = 0L
            host.onUpdateVoiceBarState(
                VoiceContract.STATE_PAUSED_MANUAL,
                "語音連線失敗(${err.javaClass.simpleName})",
            )
            return
        }
        if (result.getOrDefault(false) == false) {
            // Preserve failedStartNonce so a oneway IVoiceCallback.onError(nonce, ...)
            // queued by OfflineVoiceService before returning false still updates the exact error!
            failedStartNonce = nonce
            state = VoiceContract.STATE_PAUSED_MANUAL
            activeNonce = 0L
            host.onUpdateVoiceBarState(VoiceContract.STATE_PAUSED_MANUAL, "語音啟動失敗，請點 ⚙ 檢查")
        }
    }

    companion object {
        internal const val BIND_TIMEOUT_MS = 8_000L
    }
}

package com.keyboardwander.ime

import android.Manifest
import android.app.ActivityManager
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
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.IVoiceCallback
import com.keyboardwander.ipc.IVoiceService
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.OfflineModelRegistry
import com.keyboardwander.ipc.VoiceContract
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

internal interface VoiceServiceTransport {
    fun hasMicPermission(): Boolean
    fun bind(conn: ServiceConnection, important: Boolean): Boolean
    fun unbind(conn: ServiceConnection)
    fun asInterface(binder: IBinder?): IVoiceService?
    fun scheduleTimeout(delayMs: Long, runnable: Runnable) {}
    fun cancelTimeout(runnable: Runnable) {}
    fun runIpc(action: () -> Unit) = action()
    fun runControlIpc(action: () -> Unit) = runIpc(action)
    fun uptimeMs(): Long = SystemClock.elapsedRealtime()
    fun hasEnoughRamForPrewarm(): Boolean = true
    fun shutdown() {}
}

internal class AndroidVoiceServiceTransport(private val context: Context) : VoiceServiceTransport {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ipcExecutor = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        LinkedBlockingQueue(),
        { r -> Thread(r, "fk-ime-voice-ipc").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardPolicy(),
    )
    // Dedicated control/kill-switch lane so oneway kill/finish/interrupt NEVER head-of-line block
    // behind a slow synchronous startSession() call (<50ms mic kill-switch invariant).
    private val controlExecutor = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        LinkedBlockingQueue(),
        { r -> Thread(r, "fk-ime-voice-ctrl").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardPolicy(),
    )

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

    override fun runIpc(action: () -> Unit) {
        if (!ipcExecutor.isShutdown) {
            ipcExecutor.execute { action() }
        }
    }

    override fun runControlIpc(action: () -> Unit) {
        if (!controlExecutor.isShutdown) {
            controlExecutor.execute { action() }
        }
    }

    override fun uptimeMs(): Long = SystemClock.elapsedRealtime()

    override fun hasEnoughRamForPrewarm(): Boolean = runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return@runCatching true
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        !mi.lowMemory && mi.availMem >= 1_536L * 1024L * 1024L
    }.getOrDefault(false)

    override fun shutdown() {
        ipcExecutor.shutdown()
        controlExecutor.shutdown()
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
        fun resolveSpeechLocale(): String = if (isSimplifiedMode()) "zh-CN" else "zh-TW"
        fun isUserUnlockedSafe(): Boolean
        fun isDeviceLockedSafe(): Boolean
        fun isArmorOrPasswordLocked(): Boolean
        fun onPrepareStartUi(targetMode: Int)
        fun onVoiceModelMissing()
        fun onUpdateVoiceBarState(state: Int, customMessage: String? = null)
        fun onUpdateVoiceModelReadyIndicator(ready: Boolean)
        fun onAudioLevel(level0To100: Int, speechDetected: Boolean, silenceRemainingSec: Int)
        fun onTranscript(utteranceId: Int, phase: Int, engineMode: Int, text: String, ttftMs: Long)
        fun onFinishPartialComposing()
        fun onClearPartialComposing() {}
        fun onSilenceTimeoutClosed()
        fun onServiceRestartedToast(message: String)
        fun onTrimMemoryAfterVoiceStop()
    }

    var state: Int = VoiceContract.STATE_IDLE
        private set
    var activeNonce: Long = 0L
        private set
    var activeEngineMode: Int = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC
        private set
    var activeSpeechLocale: String = "zh-TW"
        private set
    private var sessionOverrideMode: Int? = null

    var hasPartialComposing: Boolean = false
    private var composingUtteranceId: Int = -1
    private var lastCommittedUtteranceId: Int = -1
    var lastOfflineUsedMs: Long = 0L
        private set

    private var voiceService: IVoiceService? = null
    private var voiceBinder: IBinder? = null
    private var voiceBound: Boolean = false
    private var boundImportant: Boolean = false
    private var prewarmService: IVoiceService? = null
    private var prewarmBound: Boolean = false
    private var prewarmBindGen: Long = 0L
    private var bindGeneration: Long = 0L
    private var activeVoiceConn: ServiceConnection? = null
    private var lastToggleMs: Long = 0L
    private var failedStartNonce: Long = 0L
    private var rebindAttemptedNonce: Long = 0L

    val isOpen: Boolean
        get() = state != VoiceContract.STATE_IDLE

    val isActiveListeningOrTranscribing: Boolean
        get() = state == VoiceContract.STATE_LISTENING || state == VoiceContract.STATE_TRANSCRIBING

    fun isOfflineVoiceRecentlyUsed(windowMs: Long = PREWARM_RECENT_WINDOW_MS): Boolean =
        lastOfflineUsedMs > 0L && (transport.uptimeMs() - lastOfflineUsedMs) <= windowMs

    private fun resolvePrewarmTargetMode(prefs: KeyboardWanderPrefs): Int? {
        if (state != VoiceContract.STATE_IDLE ||
            !transport.hasEnoughRamForPrewarm() ||
            host.isArmorOrPasswordLocked() ||
            !host.isUserUnlockedSafe()
        ) return null
        val mode = prefs.voiceEngineMode
        return when (mode) {
            KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC ->
                if (isOfflineVoiceRecentlyUsed(PREWARM_RECENT_WINDOW_MS)) mode else null
            // Never prewarm ~740 MB FireRedASR2-CTC while typing to avoid paging lag.
            else -> null
        }
    }

    private fun shouldAutoPrewarmNow(mode: Int): Boolean =
        resolvePrewarmTargetMode(host.currentPrefs().copy(voiceEngineMode = mode)) != null

    private val bindTimeoutRunnable = Runnable {
        host.runOnUiThreadSafe {
            if (voiceService == null && voiceBound) {
                releaseBinding()
                if (state == VoiceContract.STATE_LOADING) {
                    transitionToPaused(AppI18n.t("voice.err.connect_timeout", "連線語音服務逾時，請重試"))
                }
            }
        }
    }

    private val startTimeoutRunnable: Runnable = Runnable {
        host.runOnUiThreadSafe {
            if (state == VoiceContract.STATE_LOADING && activeNonce > 0L) {
                val stalledNonce = activeNonce
                cancelStartTimeout()
                if (rebindAttemptedNonce != stalledNonce) {
                    rebindForRetry(stalledNonce, killOldReason = "start_timeout_retry")
                } else {
                    val oldSvc = voiceService
                    if (oldSvc != null) {
                        transport.runControlIpc { runCatching { oldSvc.killAudioSession(stalledNonce, "start_timeout_give_up") } }
                    }
                    releaseBinding()
                    transitionToPaused(AppI18n.t("voice.err.start_timeout", "語音啟動逾時，請再點一次重試"), resetDebounce = true)
                }
            }
        }
    }

    private fun cancelStartTimeout() {
        transport.cancelTimeout(startTimeoutRunnable)
    }

    private fun resetUtteranceTracking() {
        hasPartialComposing = false
        composingUtteranceId = -1
        lastCommittedUtteranceId = -1
    }

    private fun transitionToPaused(
        message: String? = null,
        clearOverride: Boolean = true,
        resetDebounce: Boolean = false,
    ) {
        state = VoiceContract.STATE_PAUSED_MANUAL
        activeNonce = 0L
        failedStartNonce = 0L
        if (clearOverride) sessionOverrideMode = null
        resetUtteranceTracking()
        if (resetDebounce) lastToggleMs = 0L
        host.onUpdateVoiceBarState(VoiceContract.STATE_PAUSED_MANUAL, message)
    }

    private fun releaseBinding() {
        bindGeneration++
        transport.cancelTimeout(bindTimeoutRunnable)
        cancelStartTimeout()
        unlinkDeathRecipient()
        voiceService = null
        val connToUnbind = activeVoiceConn
        activeVoiceConn = null
        if (voiceBound) {
            if (connToUnbind != null) transport.unbind(connToUnbind)
            voiceBound = false
            boundImportant = false
        }
    }

    private fun releasePrewarmBinding() {
        prewarmBindGen++
        prewarmService = null
        if (prewarmBound) {
            transport.unbind(prewarmConn)
            prewarmBound = false
        }
    }

    private fun makePrewarmConn(expectedGen: Long): ServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (!prewarmBound || expectedGen != prewarmBindGen) return
            val svc = transport.asInterface(service)
            if (svc == null) {
                releasePrewarmBinding()
                return
            }
            prewarmService = svc
            val prefs = host.currentPrefs()
            val targetPrewarm = resolvePrewarmTargetMode(prefs)
            if (targetPrewarm != null) {
                val vadX100 = prefs.vadThresholdX100()
                transport.runIpc {
                    if (OfflineModelRegistry.isEngineReady(context, targetPrewarm)) {
                        runCatching { svc.prewarm(targetPrewarm, vadX100) }
                    }
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            if (expectedGen == prewarmBindGen) releasePrewarmBinding()
        }

        override fun onBindingDied(name: ComponentName?) {
            if (expectedGen == prewarmBindGen) releasePrewarmBinding()
        }

        override fun onNullBinding(name: ComponentName?) {
            if (expectedGen == prewarmBindGen) releasePrewarmBinding()
        }
    }

    private var prewarmConn: ServiceConnection = makePrewarmConn(0L)

    private fun handleServiceLost(expectedGen: Long, notifyRestartToast: Boolean) {
        if (expectedGen != bindGeneration) return
        if (notifyRestartToast) {
            diag.record(DiagnosticsRingBuffer.EVT_OFFLINE_AI_DIED, activeNonce)
        }
        if (hasPartialComposing) {
            host.onFinishPartialComposing()
        }
        releaseBinding()
        if (notifyRestartToast) {
            releasePrewarmBinding()
        }
        state = VoiceContract.STATE_IDLE
        activeNonce = 0L
        failedStartNonce = 0L
        sessionOverrideMode = null
        resetUtteranceTracking()
        lastToggleMs = 0L
        host.onUpdateVoiceBarState(VoiceContract.STATE_IDLE)
        if (notifyRestartToast) {
            host.onServiceRestartedToast(AppI18n.t("voice.err.restarted", "語音服務已重啟，請再按一次"))
        }
    }

    private fun makeDeathRecipient(expectedGen: Long): IBinder.DeathRecipient = IBinder.DeathRecipient {
        host.runOnUiThreadSafe {
            handleServiceLost(expectedGen, notifyRestartToast = true)
        }
    }

    private var activeDeathRecipient: IBinder.DeathRecipient? = null

    private fun unlinkDeathRecipient() {
        val b = voiceBinder
        val dr = activeDeathRecipient
        voiceBinder = null
        activeDeathRecipient = null
        if (b != null && dr != null) {
            runCatching { b.unlinkToDeath(dr, 0) }
        }
    }

    private fun makeVoiceConn(gen: Long): ServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (gen != bindGeneration || !voiceBound) return
            unlinkDeathRecipient()
            val svc = transport.asInterface(service)
            if (svc == null) {
                transport.cancelTimeout(bindTimeoutRunnable)
                releaseBinding()
                state = VoiceContract.STATE_PAUSED_MANUAL
                activeNonce = 0L
                host.onUpdateVoiceBarState(
                    VoiceContract.STATE_PAUSED_MANUAL,
                    AppI18n.tf("voice.err.proto_mismatch", "語音服務協定版本不相容 ({ver})", "ver" to 0),
                )
                return
            }
            val connectedBinder = service
            transport.runIpc {
                val protoRes = runCatching { svc.protocolVersion }
                host.runOnUiThreadSafe {
                    if (gen != bindGeneration || !voiceBound) return@runOnUiThreadSafe
                    transport.cancelTimeout(bindTimeoutRunnable)
                    val protoErr = protoRes.exceptionOrNull()
                    if (protoErr != null) {
                        releaseBinding()
                        transitionToPaused(AppI18n.t("voice.err.temp_unavailable", "語音服務暫時無法連線，請重試"), resetDebounce = true)
                        return@runOnUiThreadSafe
                    }
                    val proto = protoRes.getOrDefault(0)
                    if (proto < VoiceContract.PROTOCOL_VERSION) {
                        releaseBinding()
                        state = VoiceContract.STATE_PAUSED_MANUAL
                        activeNonce = 0L
                        host.onUpdateVoiceBarState(
                            VoiceContract.STATE_PAUSED_MANUAL,
                            AppI18n.tf("voice.err.proto_mismatch", "語音服務協定版本不相容 ({ver})", "ver" to proto),
                        )
                        return@runOnUiThreadSafe
                    }
                    voiceService = svc
                    voiceBinder = connectedBinder
                    val dr = makeDeathRecipient(gen)
                    activeDeathRecipient = dr
                    runCatching { connectedBinder?.linkToDeath(dr, 0) }

                    val prefs = host.currentPrefs()
                    if (state == VoiceContract.STATE_LOADING && activeNonce > 0L) {
                        launchOnBoundService(activeNonce)
                    } else {
                        val targetPrewarm = resolvePrewarmTargetMode(prefs)
                        if (targetPrewarm != null) {
                            val vadX100 = prefs.vadThresholdX100()
                            transport.runIpc {
                                if (OfflineModelRegistry.isEngineReady(context, targetPrewarm)) {
                                    runCatching { svc.prewarm(targetPrewarm, vadX100) }
                                }
                            }
                        }
                    }
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            host.runOnUiThreadSafe {
                handleServiceLost(gen, notifyRestartToast = false)
            }
        }

        override fun onBindingDied(name: ComponentName?) {
            host.runOnUiThreadSafe {
                handleServiceLost(gen, notifyRestartToast = true)
            }
        }

        override fun onNullBinding(name: ComponentName?) {
            host.runOnUiThreadSafe {
                if (gen != bindGeneration) return@runOnUiThreadSafe
                releaseBinding()
                transitionToPaused(AppI18n.t("voice.err.bind_anomaly", "語音服務繫結異常，請重試"), resetDebounce = true)
            }
        }
    }

    internal var voiceConn: ServiceConnection = makeVoiceConn(0L)
        private set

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
            if (text.isEmpty() && phase != VoiceContract.PHASE_FINAL_REPLACE) return
            host.runOnUiThreadSafe {
                if (sessionNonce != activeNonce || host.isArmorOrPasswordLocked() || host.isDeviceLockedSafe()) {
                    return@runOnUiThreadSafe
                }
                if (utteranceId > 0 && utteranceId <= lastCommittedUtteranceId) {
                    return@runOnUiThreadSafe
                }
                if (utteranceId > 0 && composingUtteranceId > 0 && utteranceId < composingUtteranceId) {
                    return@runOnUiThreadSafe
                }
                if (text.isEmpty()) {
                    // Explicit empty final signal from :offline_ai clears stuck grey partial composing text.
                    if (hasPartialComposing && (utteranceId <= 0 || utteranceId == composingUtteranceId)) {
                        host.onClearPartialComposing()
                        hasPartialComposing = false
                        composingUtteranceId = -1
                    }
                    if (utteranceId > lastCommittedUtteranceId) {
                        lastCommittedUtteranceId = utteranceId
                    }
                    return@runOnUiThreadSafe
                }
                if (ttftMs > 0L) {
                    diag.record(DiagnosticsRingBuffer.EVT_VOICE_TTFT_MS, sessionNonce, ttftMs.toInt())
                }
                cancelStartTimeout()
                if (phase == VoiceContract.PHASE_PARTIAL) {
                    if (hasPartialComposing && composingUtteranceId > 0 && utteranceId > composingUtteranceId) {
                        host.onFinishPartialComposing()
                        lastCommittedUtteranceId = maxOf(lastCommittedUtteranceId, composingUtteranceId)
                    }
                    hasPartialComposing = true
                    composingUtteranceId = utteranceId
                    host.onTranscript(utteranceId, phase, engineMode, text, ttftMs)
                } else {
                    if (hasPartialComposing && composingUtteranceId > 0 && utteranceId > composingUtteranceId) {
                        host.onFinishPartialComposing()
                        lastCommittedUtteranceId = maxOf(lastCommittedUtteranceId, composingUtteranceId)
                    }
                    hasPartialComposing = false
                    composingUtteranceId = -1
                    if (utteranceId > lastCommittedUtteranceId) {
                        lastCommittedUtteranceId = utteranceId
                    }
                    host.onTranscript(utteranceId, phase, engineMode, text, ttftMs)
                }
            }
        }

        override fun onStateChanged(sessionNonce: Long, newState: Int) {
            host.runOnUiThreadSafe {
                if (sessionNonce != activeNonce || host.isArmorOrPasswordLocked() || host.isDeviceLockedSafe()) {
                    return@runOnUiThreadSafe
                }
                when (newState) {
                    VoiceContract.STATE_CLOSED_SILENCE_TIMEOUT -> {
                        cancelStartTimeout()
                        if (hasPartialComposing) {
                            host.onFinishPartialComposing()
                        }
                        resetUtteranceTracking()
                        diag.record(DiagnosticsRingBuffer.EVT_VOICE_STOP, sessionNonce)
                        state = VoiceContract.STATE_IDLE
                        activeNonce = 0L
                        sessionOverrideMode = null
                        host.onTrimMemoryAfterVoiceStop()
                        host.onSilenceTimeoutClosed()
                    }
                    VoiceContract.STATE_PAUSED_MANUAL -> {
                        cancelStartTimeout()
                        if (hasPartialComposing) {
                            host.onFinishPartialComposing()
                        }
                        resetUtteranceTracking()
                        diag.record(DiagnosticsRingBuffer.EVT_VOICE_STOP, sessionNonce)
                        state = VoiceContract.STATE_IDLE
                        activeNonce = 0L
                        sessionOverrideMode = null
                        lastToggleMs = 0L
                        host.onTrimMemoryAfterVoiceStop()
                        host.onUpdateVoiceBarState(VoiceContract.STATE_IDLE)
                    }
                    else -> {
                        if (newState != VoiceContract.STATE_LOADING) {
                            cancelStartTimeout()
                        }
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
                cancelStartTimeout()
                if (state == VoiceContract.STATE_LOADING) {
                    state = VoiceContract.STATE_LISTENING
                    host.onUpdateVoiceBarState(VoiceContract.STATE_LISTENING)
                }
                host.onAudioLevel(level0To100, speechDetected, silenceRemainingSec)
            }
        }

        override fun onError(sessionNonce: Long, errorCode: Int, detail: String?) {
            // Check TinyASR pack presence on the Binder thread so :ime UI thread never hits disk.
            val tinyAsrReady = if (errorCode == VoiceContract.ERR_MODEL_MISSING && !detail.isNullOrBlank()) {
                OfflineModelRegistry.isTinyAsrReady(context)
            } else {
                false
            }
            host.runOnUiThreadSafe {
                val matchesActive = (sessionNonce == activeNonce)
                val matchesFailedStart = (sessionNonce > 0L && sessionNonce == failedStartNonce)
                if (!matchesActive && !matchesFailedStart) return@runOnUiThreadSafe
                if (matchesFailedStart) failedStartNonce = 0L
                cancelStartTimeout()
                diag.record(DiagnosticsRingBuffer.EVT_VOICE_ERROR, sessionNonce, errorCode)
                if (hasPartialComposing) {
                    host.onFinishPartialComposing()
                }
                resetUtteranceTracking()
                if (errorCode == VoiceContract.ERR_MODEL_MISSING) {
                    if (activeEngineMode == KeyboardWanderPrefs.VOICE_TINYASR &&
                        !detail.isNullOrBlank() &&
                        tinyAsrReady
                    ) {
                        state = VoiceContract.STATE_PAUSED_MANUAL
                        activeNonce = 0L
                        host.onUpdateVoiceBarState(VoiceContract.STATE_PAUSED_MANUAL, detail)
                        return@runOnUiThreadSafe
                    }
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
                    VoiceContract.ERR_NO_MIC_PERM -> AppI18n.t("voice.err.no_mic_perm", "請點 ⚙ 授予麥克風權限")
                    VoiceContract.ERR_AUDIO_ZERO_BLOCKED -> AppI18n.t("voice.err.audio_zero_blocked", "靜音幀（系統麥克風受限）")
                    VoiceContract.ERR_FGS_DENIED -> AppI18n.t("voice.err.fgs_denied", "系統拒絕背景錄音，請重試")
                    VoiceContract.ERR_ENGINE_ERR -> detail ?: AppI18n.t("voice.err.system_google_unavailable", "系統／Google 語音無法使用")
                    else -> AppI18n.tf("voice.err.engine_code", "語音引擎錯誤 ({code})", "code" to errorCode)
                }
                host.onUpdateVoiceBarState(VoiceContract.STATE_PAUSED_MANUAL, msg)
            }
        }
    }

    fun toggleVoice(overrideEngineMode: Int? = null) {
        if (overrideEngineMode == null) {
            val now = transport.uptimeMs()
            if (lastToggleMs > 0L && (now - lastToggleMs) in 0L until TOGGLE_DEBOUNCE_MS) {
                return
            }
            lastToggleMs = now
        }
        if (!host.isUserUnlockedSafe() || host.isDeviceLockedSafe()) {
            host.onUpdateVoiceBarState(VoiceContract.STATE_PAUSED_MANUAL, AppI18n.t("voice.err.lockscreen_disabled", "鎖屏狀態停用語音"))
            return
        }
        if (host.isArmorOrPasswordLocked()) {
            host.onUpdateVoiceBarState(VoiceContract.STATE_PAUSED_MANUAL, AppI18n.t("voice.err.password_disabled", "密碼框已鎖定停用語音"))
            return
        }
        if (overrideEngineMode == null && state == VoiceContract.STATE_LISTENING) {
            val svc = voiceService
            val nonceToFinish = activeNonce
            state = VoiceContract.STATE_TRANSCRIBING
            host.onUpdateVoiceBarState(VoiceContract.STATE_TRANSCRIBING)
            if (svc != null && nonceToFinish > 0L) {
                transport.runControlIpc { runCatching { svc.finishSession(nonceToFinish) } }
            }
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
            host.onUpdateVoiceBarState(VoiceContract.STATE_PAUSED_MANUAL, AppI18n.t("voice.err.no_mic_perm", "請點 ⚙ 授予麥克風權限"))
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
            lastOfflineUsedMs = transport.uptimeMs()
        }
        host.onPrepareStartUi(targetMode)

        val nonce = sessionNonceGen.incrementAndGet()
        activeNonce = nonce
        failedStartNonce = 0L
        resetUtteranceTracking()
        state = VoiceContract.STATE_LOADING
        host.onUpdateVoiceBarState(VoiceContract.STATE_LOADING)
        diag.record(DiagnosticsRingBuffer.EVT_VOICE_START, nonce)

        val existingSvc = voiceService
        val binderAlive = existingSvc != null && runCatching {
            existingSvc.asBinder()?.isBinderAlive != false
        }.getOrDefault(true)
        if (existingSvc != null && boundImportant && binderAlive) {
            launchOnBoundService(nonce)
        } else {
            if (voiceBound && !binderAlive) {
                releaseBinding()
            }
            bindServiceSafe(important = true)
        }
    }

    fun prewarmIfReady(sensitive: Boolean, voiceReadyNow: Boolean) {
        val prefs = host.currentPrefs()
        val targetPrewarm = if (!sensitive && voiceReadyNow) resolvePrewarmTargetMode(prefs) else null
        if (targetPrewarm == null) return
        val vadX100 = prefs.vadThresholdX100()
        val existing = voiceService
        if (existing != null) {
            transport.runIpc { runCatching { existing.prewarm(targetPrewarm, vadX100) } }
            return
        }
        val existingPrewarm = prewarmService
        if (existingPrewarm != null) {
            transport.runIpc { runCatching { existingPrewarm.prewarm(targetPrewarm, vadX100) } }
            return
        }
        if (!voiceBound && !prewarmBound) {
            val gen = ++prewarmBindGen
            val conn = makePrewarmConn(gen)
            prewarmConn = conn
            prewarmBound = true
            val ok = transport.bind(conn, important = false)
            if (!ok && prewarmBindGen == gen) {
                prewarmBound = false
            }
        }
    }

    fun interruptUtteranceOnManualInput() {
        if (isActiveListeningOrTranscribing) {
            if (hasPartialComposing) {
                if (composingUtteranceId > lastCommittedUtteranceId) {
                    lastCommittedUtteranceId = composingUtteranceId
                }
                host.onFinishPartialComposing()
                hasPartialComposing = false
                composingUtteranceId = -1
            }
            val svc = voiceService
            val nonceToInterrupt = activeNonce
            if (svc != null && nonceToInterrupt > 0L) {
                transport.runControlIpc { runCatching { svc.interruptCurrentUtterance(nonceToInterrupt) } }
            }
        }
    }

    fun killSession(reason: String, notifyIdleUi: Boolean = true) {
        val svc = voiceService
        val nonce = activeNonce
        cancelStartTimeout()
        diag.record(DiagnosticsRingBuffer.EVT_VOICE_STOP, nonce)
        activeNonce = 0L
        state = VoiceContract.STATE_IDLE
        sessionOverrideMode = null
        resetUtteranceTracking()
        lastToggleMs = 0L
        if (svc != null && nonce > 0L) {
            transport.runControlIpc { runCatching { svc.killAudioSession(nonce, reason) } }
        }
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
        if (state == VoiceContract.STATE_IDLE) {
            if (voiceBound) {
                releaseBinding()
            }
            releasePrewarmBinding()
        }
    }

    fun destroy() {
        if (state != VoiceContract.STATE_IDLE) {
            killSession("service_destroy", notifyIdleUi = false)
        }
        releaseBinding()
        releasePrewarmBinding()
        lastToggleMs = 0L
        transport.shutdown()
    }

    private fun rebindForRetry(oldNonce: Long, killOldReason: String? = null) {
        val oldSvc = voiceService
        if (killOldReason != null && oldSvc != null && oldNonce > 0L) {
            transport.runControlIpc { runCatching { oldSvc.killAudioSession(oldNonce, killOldReason) } }
        }
        val retryNonce = sessionNonceGen.incrementAndGet()
        rebindAttemptedNonce = retryNonce
        failedStartNonce = 0L
        releaseBinding()
        activeNonce = retryNonce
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
        val gen = ++bindGeneration
        val conn = makeVoiceConn(gen)
        voiceConn = conn
        activeVoiceConn = conn
        voiceBound = true
        boundImportant = important
        val boundOk = transport.bind(conn, important)
        if (!boundOk && bindGeneration == gen) {
            voiceBound = false
            boundImportant = false
            activeVoiceConn = null
        }
        // Upgrade from non-important prewarm binding ONLY after voiceConn holds a live reference so :offline_ai keeps models warm.
        if (important && boundOk) {
            releasePrewarmBinding()
        }
        if (bindGeneration == gen && voiceBound && voiceService == null) {
            transport.scheduleTimeout(BIND_TIMEOUT_MS, bindTimeoutRunnable)
        }
        if (bindGeneration == gen && !voiceBound && important) {
            state = VoiceContract.STATE_PAUSED_MANUAL
            activeNonce = 0L
            host.onUpdateVoiceBarState(VoiceContract.STATE_PAUSED_MANUAL, AppI18n.t("voice.err.bind_failed", "無法連接語音服務進程"))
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
            host.onUpdateVoiceBarState(VoiceContract.STATE_PAUSED_MANUAL, AppI18n.t("voice.err.not_connected", "語音服務未連線，請重試"))
            return
        }
        val gen = bindGeneration
        val engineMode = activeEngineMode
        val convertToTrad = !host.isSimplifiedMode()
        val speechLocale = host.resolveSpeechLocale()
        activeSpeechLocale = speechLocale
        val silenceSec = prefs.voiceSilenceTimeoutSec
        val vadX100 = prefs.vadThresholdX100()
        val cb = voiceCallback
        val startTimeoutMs = if (engineMode == KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM) {
            START_TIMEOUT_GOOGLE_MS
        } else {
            START_TIMEOUT_OFFLINE_MS
        }
        transport.scheduleTimeout(startTimeoutMs, startTimeoutRunnable)
        transport.runIpc {
            val result = runCatching {
                svc.startSession(
                    nonce,
                    engineMode,
                    convertToTrad,
                    silenceSec,
                    vadX100,
                    speechLocale,
                    cb,
                )
            }
            host.runOnUiThreadSafe {
                if (activeNonce != nonce || bindGeneration != gen || voiceService !== svc || state == VoiceContract.STATE_IDLE) {
                    if (result.getOrDefault(false) &&
                        (activeNonce == 0L || activeNonce < nonce || voiceService !== svc || bindGeneration != gen)
                    ) {
                        transport.runControlIpc { runCatching { svc.killAudioSession(nonce, "stale_start_cancelled") } }
                    }
                    return@runOnUiThreadSafe
                }
                result.onFailure { err ->
                    cancelStartTimeout()
                    if ((err is DeadObjectException || err is RemoteException) && rebindAttemptedNonce != nonce) {
                        rebindForRetry(nonce)
                        return@runOnUiThreadSafe
                    }
                    state = VoiceContract.STATE_PAUSED_MANUAL
                    activeNonce = 0L
                    host.onUpdateVoiceBarState(
                        VoiceContract.STATE_PAUSED_MANUAL,
                        AppI18n.tf("voice.err.conn_exception", "語音連線失敗({err})", "err" to err.javaClass.simpleName),
                    )
                    return@runOnUiThreadSafe
                }
                if (result.getOrDefault(false) == false) {
                    // Preserve failedStartNonce so a oneway IVoiceCallback.onError(nonce, ...)
                    // queued by OfflineVoiceService before returning false still updates the exact error!
                    cancelStartTimeout()
                    failedStartNonce = nonce
                    state = VoiceContract.STATE_PAUSED_MANUAL
                    activeNonce = 0L
                    host.onUpdateVoiceBarState(VoiceContract.STATE_PAUSED_MANUAL, AppI18n.t("voice.err.start_failed", "語音啟動失敗，請點 ⚙ 檢查"))
                }
            }
        }
    }

    companion object {
        internal const val BIND_TIMEOUT_MS = 8_000L
        internal const val START_TIMEOUT_GOOGLE_MS = 12_000L
        internal const val START_TIMEOUT_OFFLINE_MS = 12_000L
        internal const val TOGGLE_DEBOUNCE_MS = 350L
        internal const val PREWARM_RECENT_WINDOW_MS = 3L * 60_000L
    }
}

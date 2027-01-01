package com.keyboardwander.offlineai

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.IVoiceCallback
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.SystemVoiceImeHelper
import com.keyboardwander.ipc.VoiceAudioMeter
import com.keyboardwander.ipc.VoiceContract
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Isolated main-thread bridge for opt-in Android / Google SpeechRecognizer dictation inside :offline_ai.
 * Owns SpeechRecognizer lifecycle, watchdogs, silence-timeout countdown, and perceptual RMS metering.
 */
internal class GoogleSystemSpeechBridge(
    private val context: Context,
    private val mainHandler: Handler,
    private val sessionLock: Any,
    private val activeNonce: AtomicLong,
    private val finishRequested: AtomicBoolean,
    private val interruptRequested: AtomicBoolean,
    private val isSessionKilled: (Long) -> Boolean,
    private val onDemoteForeground: () -> Unit,
    private val onScheduleIdleShutdown: () -> Unit,
    private val onErrorIncrement: () -> Unit,
    private val onDiagnostic: (errorCode: String, diagSummary: String) -> Unit = { _, _ -> },
) {
    companion object {
        private const val READY_WATCHDOG_MS = 3_200L
        private const val MAX_BASE_RECOVERY_RETRIES = 4
    }
    // Guarded exclusively by mainHandler (main thread)
    private var recognizer: SpeechRecognizer? = null
    private var activeSysNonce: Long = 0L
    private var listening: Boolean = false
    private var finishNow: (() -> Unit)? = null
    private var scheduleRestart: (() -> Unit)? = null
    private var ticker: Runnable? = null
    private var restartRunnable: Runnable? = null
    private var finishWatchdog: Runnable? = null
    private var interruptWatchdog: Runnable? = null
    private var readyWatchdog: Runnable? = null

    fun stopOnMainThread(
        expectedNonce: Long? = null,
        exceptNonce: Long? = null,
        maxNonceToStop: Long? = null,
    ) {
        if (expectedNonce != null && activeSysNonce != expectedNonce) return
        if (exceptNonce != null && activeSysNonce == exceptNonce) return
        if (maxNonceToStop != null && activeSysNonce > maxNonceToStop) return
        ticker?.let { mainHandler.removeCallbacks(it) }
        ticker = null
        restartRunnable?.let { mainHandler.removeCallbacks(it) }
        restartRunnable = null
        finishWatchdog?.let { mainHandler.removeCallbacks(it) }
        finishWatchdog = null
        interruptWatchdog?.let { mainHandler.removeCallbacks(it) }
        interruptWatchdog = null
        readyWatchdog?.let { mainHandler.removeCallbacks(it) }
        readyWatchdog = null
        listening = false
        finishNow = null
        scheduleRestart = null
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
        activeSysNonce = 0L
    }

    fun requestStopAsync(
        expectedNonce: Long? = null,
        exceptNonce: Long? = null,
        maxNonceToStop: Long? = null,
    ) {
        mainHandler.post {
            stopOnMainThread(
                expectedNonce = expectedNonce,
                exceptNonce = exceptNonce,
                maxNonceToStop = maxNonceToStop,
            )
        }
    }

    fun requestInterrupt(sessionNonce: Long) {
        mainHandler.post {
            if (activeSysNonce == sessionNonce && recognizer != null && listening) {
                runCatching { recognizer?.cancel() }
                interruptWatchdog?.let { mainHandler.removeCallbacks(it) }
                val wd = Runnable {
                    if (activeSysNonce == sessionNonce && interruptRequested.compareAndSet(true, false)) {
                        listening = false
                        scheduleRestart?.invoke()
                    }
                }
                interruptWatchdog = wd
                mainHandler.postDelayed(wd, 600L)
            } else if (activeSysNonce == sessionNonce) {
                interruptRequested.set(false)
            }
        }
    }

    fun requestFinish(sessionNonce: Long) {
        mainHandler.post {
            if (activeSysNonce == sessionNonce) {
                if (!listening) {
                    finishNow?.invoke()
                } else {
                    runCatching { recognizer?.stopListening() }
                    finishWatchdog?.let { mainHandler.removeCallbacks(it) }
                    val wd = Runnable {
                        if (activeSysNonce == sessionNonce) {
                            finishNow?.invoke()
                        }
                    }
                    finishWatchdog = wd
                    mainHandler.postDelayed(wd, 1_200L)
                }
            }
        }
    }

    fun startSession(
        sessionNonce: Long,
        convertToTaiwanTrad: Boolean,
        speechLocale: String?,
        silenceTimeoutMs: Long,
        callback: IVoiceCallback,
    ) {
        mainHandler.post {
            if (isSessionKilled(sessionNonce) || activeNonce.get() != sessionNonce) return@post
            stopOnMainThread()
            if (finishRequested.get()) {
                clearActiveNonce(sessionNonce, resetFinish = true)
                onDemoteForeground()
                if (!isSessionKilled(sessionNonce)) {
                    runCatching { callback.onStateChanged(sessionNonce, VoiceContract.STATE_PAUSED_MANUAL) }
                }
                onScheduleIdleShutdown()
                return@post
            }

            if (!SystemVoiceImeHelper.isSpeechServiceReady(context)) {
                failStart(
                    sessionNonce,
                    callback,
                    VoiceContract.ERR_ENGINE_ERR,
                    AppI18n.t("ai.google.not_detected", "未偵測到系統語音服務"),
                    diagCode = "G_UNAVAIL",
                    diagSummary = "no_recognition_service",
                )
                return@post
            }

            activeSysNonce = sessionNonce

            val candidateOrder = SystemVoiceImeHelper.planFallbackOrder(
                SystemVoiceImeHelper.findRecognitionServiceCandidates(context).map { it.component },
            )
            var candidateIdx = 0
            var currentProviderTag = SystemVoiceImeHelper.classifyProviderTag(candidateOrder[0])
            var providerSwitchAttempts = 0
            var lastRecoverReason = ""
            var lastErrTag = "none"

            val resolvedLocale = speechLocale?.trim()?.takeIf { it.isNotEmpty() }
                ?: if (convertToTaiwanTrad) "zh-TW" else "zh-CN"
            val listenIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, resolvedLocale)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1_500L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1_200L)
            }

            var currentRec: SpeechRecognizer? = null
            var utteranceId = 1
            var revSeq = 0
            var lastPartial = ""
            var speechSeen = false
            var endOfSpeechAtMs = 0L
            var readyReceived = false
            var listeningStateEmitted = false
            var lastActivityMs = SystemClock.elapsedRealtime()
            var lastListenStartMs = 0L
            var lastLevelSentMs = 0L
            var recoveryRetries = 0
            var audioRetries = 0
            var consecutiveFastErrors = 0
            var ambientRmsDb = 0.0f
            var ambientInitialized = false
            var lastCountdownRem = -1

            fun cancelReadyWatchdog() {
                readyWatchdog?.let { mainHandler.removeCallbacks(it) }
                readyWatchdog = null
            }

            fun ensureListeningStateEmitted() {
                if (!listeningStateEmitted && activeSysNonce == sessionNonce && !isSessionKilled(sessionNonce)) {
                    listeningStateEmitted = true
                    runCatching { callback.onStateChanged(sessionNonce, VoiceContract.STATE_LISTENING) }
                }
            }

            fun finishToState(endState: Int = VoiceContract.STATE_PAUSED_MANUAL) {
                stopOnMainThread(sessionNonce)
                clearActiveNonce(sessionNonce, resetFinish = true)
                onDemoteForeground()
                if (!isSessionKilled(sessionNonce)) {
                    runCatching { callback.onStateChanged(sessionNonce, endState) }
                }
                onScheduleIdleShutdown()
            }

            fun isSessionLive(): Boolean =
                activeSysNonce == sessionNonce && !isSessionKilled(sessionNonce) &&
                    activeNonce.get() == sessionNonce && !finishRequested.get()

            fun flushLastPartialAsFinal() {
                if (lastPartial.isNotEmpty() && !isSessionKilled(sessionNonce)) {
                    runCatching {
                        callback.onTranscript(
                            sessionNonce, utteranceId, revSeq + 1, VoiceContract.PHASE_FINAL_REPLACE,
                            KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM, lastPartial, 0L,
                        )
                    }
                    lastPartial = ""
                }
            }

            fun resetUtteranceState(advanceUtterance: Boolean = true) {
                if (advanceUtterance) utteranceId++
                revSeq = 0
                lastPartial = ""
                speechSeen = false
                endOfSpeechAtMs = 0L
            }

            lateinit var createAndAttachRecognizer: () -> SpeechRecognizer?
            lateinit var startListeningNow: () -> Unit
            lateinit var recoverRecognizer: (delayMs: Long, advanceProvider: Boolean, reason: String) -> Unit

            fun armReadyWatchdog() {
                cancelReadyWatchdog()
                val wd = Runnable {
                    if (!isSessionLive()) return@Runnable
                    if (!readyReceived) {
                        recoverRecognizer(180L, true, "no_ready")
                    }
                }
                readyWatchdog = wd
                mainHandler.postDelayed(wd, READY_WATCHDOG_MS)
            }

            fun scheduleNextListen(delayMs: Long) {
                restartRunnable?.let { mainHandler.removeCallbacks(it) }
                val r = Runnable {
                    if (!isSessionLive()) return@Runnable
                    startListeningNow()
                }
                restartRunnable = r
                mainHandler.postDelayed(r, delayMs)
            }

            startListeningNow = {
                val rec = currentRec ?: createAndAttachRecognizer()
                if (rec == null) {
                    recoverRecognizer(240L, true, "create_null")
                } else {
                    listening = true
                    readyReceived = false
                    endOfSpeechAtMs = 0L
                    lastListenStartMs = SystemClock.elapsedRealtime()
                    armReadyWatchdog()
                    runCatching { rec.startListening(listenIntent) }.onFailure {
                        listening = false
                        cancelReadyWatchdog()
                        recoverRecognizer(240L, true, "start_throw")
                    }
                }
            }

            val maxRecoveryRetries = maxOf(MAX_BASE_RECOVERY_RETRIES, candidateOrder.size)
            recoverRecognizer = { delayMs: Long, advanceProvider: Boolean, reason: String ->
                if (isSessionLive()) {
                    cancelReadyWatchdog()
                    restartRunnable?.let { mainHandler.removeCallbacks(it) }
                    restartRunnable = null
                    runCatching { currentRec?.cancel() }
                    runCatching { currentRec?.destroy() }
                    currentRec = null
                    recognizer = null
                    listening = false
                    readyReceived = false
                    endOfSpeechAtMs = 0L
                    lastRecoverReason = reason
                    lastErrTag = reason
                    recoveryRetries++
                    if (advanceProvider && candidateOrder.size > 1) {
                        candidateIdx = (candidateIdx + 1) % candidateOrder.size
                    }
                    if (recoveryRetries > maxRecoveryRetries) {
                        stopOnMainThread(sessionNonce)
                        failStart(
                            sessionNonce,
                            callback,
                            VoiceContract.ERR_ENGINE_ERR,
                            AppI18n.t("ai.google.no_response", "Google 無回應，請重試"),
                            diagCode = "G_NO_READY",
                            diagSummary = "retries=$recoveryRetries last=$lastErrTag prov=$currentProviderTag",
                        )
                    } else {
                        val r = Runnable {
                            if (!isSessionLive()) return@Runnable
                            if (createAndAttachRecognizer() == null) {
                                recoverRecognizer(260L, true, "create_null")
                            } else {
                                startListeningNow()
                            }
                        }
                        restartRunnable = r
                        mainHandler.postDelayed(r, delayMs)
                    }
                }
            }

            createAndAttachRecognizer = {
                val comp = candidateOrder.getOrNull(candidateIdx)
                currentProviderTag = SystemVoiceImeHelper.classifyProviderTag(comp)
                val rec = runCatching {
                    if (comp != null) {
                        SpeechRecognizer.createSpeechRecognizer(context, comp)
                    } else {
                        SpeechRecognizer.createSpeechRecognizer(context)
                    }
                }.getOrNull()
                if (rec != null) {
                    rec.setRecognitionListener(object : RecognitionListener {
                        private fun isStale(): Boolean =
                            rec !== currentRec || activeSysNonce != sessionNonce || isSessionKilled(sessionNonce)

                        override fun onReadyForSpeech(params: Bundle?) {
                            if (isStale()) return
                            cancelReadyWatchdog()
                            readyReceived = true
                            if (lastRecoverReason != "stall") {
                                recoveryRetries = 0
                            }
                            lastRecoverReason = ""
                            ensureListeningStateEmitted()
                        }

                        override fun onBeginningOfSpeech() {
                            if (isStale()) return
                            cancelReadyWatchdog()
                            readyReceived = true
                            ensureListeningStateEmitted()
                            speechSeen = true
                            endOfSpeechAtMs = 0L
                            lastActivityMs = SystemClock.elapsedRealtime()
                            lastCountdownRem = -1
                            runCatching { callback.onAudioLevel(sessionNonce, 58, true, -1) }
                        }

                        override fun onRmsChanged(rmsdB: Float) {
                            if (isStale()) return
                            if (!readyReceived) {
                                if (!rmsdB.isFinite() || rmsdB <= 1.5f) return
                                cancelReadyWatchdog()
                                readyReceived = true
                                ensureListeningStateEmitted()
                            }
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastLevelSentMs < VoiceContract.SYSTEM_RMS_EMIT_INTERVAL_MS) return
                            lastLevelSentMs = now
                            if (!speechSeen && rmsdB.isFinite() && rmsdB <= 4.0f) {
                                val clampedDb = rmsdB.coerceIn(-2.0f, 3.0f)
                                ambientRmsDb = if (!ambientInitialized) {
                                    ambientInitialized = true
                                    clampedDb
                                } else {
                                    ambientRmsDb * 0.90f + clampedDb * 0.10f
                                }
                            }
                            val level = VoiceAudioMeter.computeAdaptiveSystemRmsLevel(rmsdB, ambientRmsDb)
                            // Require unmistakable speech energy (>= 30) to reset silence timer; never let ambient hum block 8s timeout
                            if (level >= VoiceAudioMeter.SYSTEM_RMS_ACTIVE_LEVEL) {
                                lastActivityMs = now
                                lastCountdownRem = -1
                            }
                            val silentMs = now - lastActivityMs
                            val remSec = VoiceAudioMeter.computeGoogleCountdownSec(speechSeen, silentMs, silenceTimeoutMs)
                            val liveSpeaking = if (speechSeen) {
                                level >= VoiceAudioMeter.WAVE_QUIET_FLOOR_LEVEL
                            } else {
                                level >= VoiceAudioMeter.SYSTEM_RMS_LIVE_WAVE_LEVEL
                            }
                            runCatching { callback.onAudioLevel(sessionNonce, level, liveSpeaking, remSec) }
                        }

                        override fun onBufferReceived(buffer: ByteArray?) {}

                        override fun onEndOfSpeech() {
                            if (isStale()) return
                            speechSeen = false
                            endOfSpeechAtMs = SystemClock.elapsedRealtime()
                        }

                        override fun onPartialResults(partialResults: Bundle?) {
                            if (isStale() || interruptRequested.get()) return
                            cancelReadyWatchdog()
                            readyReceived = true
                            recoveryRetries = 0
                            consecutiveFastErrors = 0
                            ensureListeningStateEmitted()
                            val text = partialResults
                                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()
                                ?.trim()
                                .orEmpty()
                            if (text.isNotEmpty() && text != lastPartial) {
                                lastPartial = text
                                speechSeen = true
                                lastActivityMs = SystemClock.elapsedRealtime()
                                lastCountdownRem = -1
                                revSeq++
                                runCatching {
                                    callback.onTranscript(
                                        sessionNonce, utteranceId, revSeq, VoiceContract.PHASE_PARTIAL,
                                        KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM, text, 0L,
                                    )
                                    callback.onAudioLevel(sessionNonce, 72, true, -1)
                                }
                            }
                        }

                        override fun onResults(results: Bundle?) {
                            if (isStale()) return
                            listening = false
                            clearWatchdogs()
                            val raw = results
                                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()
                                ?.trim()
                                .orEmpty()
                            val finalText = if (raw.isNotEmpty()) raw else lastPartial
                            if (finalText.isNotEmpty() && !interruptRequested.get()) {
                                revSeq++
                                lastActivityMs = SystemClock.elapsedRealtime()
                                runCatching {
                                    callback.onTranscript(
                                        sessionNonce, utteranceId, revSeq, VoiceContract.PHASE_FINAL_REPLACE,
                                        KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM, finalText, 0L,
                                    )
                                }
                            }
                            resetUtteranceState(advanceUtterance = true)
                            consecutiveFastErrors = 0
                            recoveryRetries = 0
                            audioRetries = 0
                            interruptRequested.set(false)

                            if (finishRequested.get() || activeNonce.get() != sessionNonce || isSessionKilled(sessionNonce)) {
                                finishToState(VoiceContract.STATE_PAUSED_MANUAL)
                            } else {
                                scheduleNextListen(120L)
                            }
                        }

                        override fun onError(error: Int) {
                            if (isStale()) return
                            listening = false
                            clearWatchdogs()
                            if (interruptRequested.get()) {
                                interruptRequested.set(false)
                                resetUtteranceState(advanceUtterance = true)
                                recoverRecognizer(80L, false, "interrupt")
                                return
                            }
                            if (finishRequested.get()) {
                                flushLastPartialAsFinal()
                                finishToState(VoiceContract.STATE_PAUSED_MANUAL)
                                return
                            }
                            val now = SystemClock.elapsedRealtime()
                            lastErrTag = "err_$error"
                            if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                                resetUtteranceState(advanceUtterance = false)
                                val elapsed = now - lastListenStartMs
                                if (!readyReceived || elapsed < 500L) {
                                    consecutiveFastErrors++
                                    if (consecutiveFastErrors >= 5) {
                                        stopOnMainThread(sessionNonce)
                                        failStart(
                                            sessionNonce,
                                            callback,
                                            VoiceContract.ERR_ENGINE_ERR,
                                            AppI18n.t("ai.google.anomaly_offline", "Google 異常，可改離線"),
                                            diagCode = "G_FAST_$error",
                                            diagSummary = "retries=$consecutiveFastErrors prov=$currentProviderTag",
                                        )
                                        return
                                    }
                                    val backoff = (220L + consecutiveFastErrors * 160L).coerceAtMost(700L)
                                    recoverRecognizer(backoff, !readyReceived, "fast_$error")
                                } else {
                                    consecutiveFastErrors = 0
                                    if (now - lastActivityMs < silenceTimeoutMs) {
                                        scheduleNextListen(140L)
                                    } else {
                                        finishToState(VoiceContract.STATE_CLOSED_SILENCE_TIMEOUT)
                                    }
                                }
                                return
                            }
                            if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT) {
                                consecutiveFastErrors++
                                if (consecutiveFastErrors >= 5) {
                                    stopOnMainThread(sessionNonce)
                                    failStart(
                                        sessionNonce,
                                        callback,
                                        VoiceContract.ERR_ENGINE_ERR,
                                        AppI18n.t("ai.google.busy", "Google 忙碌，請稍後"),
                                        diagCode = "G_BUSY_$error",
                                        diagSummary = "retries=$consecutiveFastErrors prov=$currentProviderTag",
                                    )
                                    return
                                }
                                recoverRecognizer(250L, true, "err_$error")
                                return
                            }
                            if (error == SpeechRecognizer.ERROR_AUDIO && audioRetries < 1) {
                                audioRetries++
                                recoverRecognizer(320L, true, "err_audio")
                                return
                            }
                            val isProviderFallbackError = error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED ||
                                error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                                error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                                error == SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT
                            if (isProviderFallbackError && providerSwitchAttempts + 1 < candidateOrder.size) {
                                providerSwitchAttempts++
                                recoverRecognizer(180L, true, "err_$error")
                                return
                            }

                            stopOnMainThread(sessionNonce)
                            clearActiveNonce(sessionNonce, resetFinish = false)
                            onDemoteForeground()
                            val (errCode, errMsg) = when (error) {
                                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                                    VoiceContract.ERR_NO_MIC_PERM to AppI18n.t("ai.google.no_mic_perm", "請先授予麥克風權限")
                                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                                    VoiceContract.ERR_ENGINE_ERR to AppI18n.t("ai.google.timeout_offline", "Google 逾時或無網路")
                                SpeechRecognizer.ERROR_SERVER ->
                                    VoiceContract.ERR_ENGINE_ERR to AppI18n.t("ai.google.no_response", "Google 無回應，請重試")
                                SpeechRecognizer.ERROR_AUDIO ->
                                    VoiceContract.ERR_AUDIO_ZERO_BLOCKED to AppI18n.t("ai.google.mic_capture_fail", "麥克風擷取失敗")
                                SpeechRecognizer.ERROR_TOO_MANY_REQUESTS ->
                                    VoiceContract.ERR_ENGINE_ERR to AppI18n.t("ai.google.rate_limit", "Google 請求過於頻繁")
                                SpeechRecognizer.ERROR_SERVER_DISCONNECTED ->
                                    VoiceContract.ERR_ENGINE_ERR to AppI18n.t("ai.google.disconnected", "Google 斷線，請重試")
                                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ->
                                    VoiceContract.ERR_ENGINE_ERR to AppI18n.t("ai.google.lang_unsupported", "語言不支援，可改離線")
                                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                                    VoiceContract.ERR_ENGINE_ERR to AppI18n.t("ai.google.lang_unavailable", "語言包暫不可用")
                                SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT ->
                                    VoiceContract.ERR_ENGINE_ERR to AppI18n.t("ai.google.cannot_check", "服務不支援檢查")
                                else ->
                                    VoiceContract.ERR_ENGINE_ERR to AppI18n.tf("ai.google.error_code", "Google 錯誤 ({code})", "code" to error)
                            }
                            onErrorIncrement()
                            onDiagnostic("G_ERR_$error", "prov=$currentProviderTag ready=${if (readyReceived) 1 else 0}")
                            runCatching { callback.onError(sessionNonce, errCode, errMsg) }
                            onScheduleIdleShutdown()
                        }

                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })
                    recognizer = rec
                    currentRec = rec
                }
                rec
            }

            finishNow = {
                flushLastPartialAsFinal()
                finishToState(VoiceContract.STATE_PAUSED_MANUAL)
            }
            scheduleRestart = {
                resetUtteranceState(advanceUtterance = true)
                recoverRecognizer(80L, false, "interrupt")
            }

            val countdownTicker = object : Runnable {
                override fun run() {
                    if (activeSysNonce != sessionNonce || isSessionKilled(sessionNonce) ||
                        activeNonce.get() != sessionNonce
                    ) {
                        return
                    }
                    val now = SystemClock.elapsedRealtime()
                    val silentMs = now - lastActivityMs
                    val awaitingResult = listening && endOfSpeechAtMs > 0L
                    val awaitingResultStall = awaitingResult && (now - endOfSpeechAtMs) >= 3_500L
                    val activeSpeechStall = (speechSeen || lastPartial.isNotEmpty()) && listening && silentMs >= 7_000L
                    if (awaitingResultStall || activeSpeechStall) {
                        flushLastPartialAsFinal()
                        resetUtteranceState(advanceUtterance = true)
                        lastCountdownRem = -1
                        recoverRecognizer(120L, false, "stall")
                        mainHandler.postDelayed(this, 250L)
                        return
                    }
                    val remSec = VoiceAudioMeter.computeGoogleCountdownSec(speechSeen || awaitingResult, silentMs, silenceTimeoutMs)
                    if (!speechSeen && !awaitingResult && silentMs >= silenceTimeoutMs && lastPartial.isEmpty()) {
                        finishToState(
                            if (finishRequested.get()) {
                                VoiceContract.STATE_PAUSED_MANUAL
                            } else {
                                VoiceContract.STATE_CLOSED_SILENCE_TIMEOUT
                            },
                        )
                        return
                    }
                    if (remSec != lastCountdownRem && remSec >= 0) {
                        lastCountdownRem = remSec
                        // During countdown window, never send a false speechDetected=true or artificial level bump
                        runCatching { callback.onAudioLevel(sessionNonce, 0, false, remSec) }
                    }
                    mainHandler.postDelayed(this, 250L)
                }
            }
            ticker = countdownTicker
            mainHandler.postDelayed(countdownTicker, 250L)

            if (createAndAttachRecognizer() == null) {
                stopOnMainThread(sessionNonce)
                failStart(
                    sessionNonce,
                    callback,
                    VoiceContract.ERR_ENGINE_ERR,
                    AppI18n.t("ai.google.init_failed", "無法初始化 Google 語音"),
                    diagCode = "G_INIT",
                    diagSummary = "create_null prov=$currentProviderTag",
                )
                return@post
            }

            runCatching { callback.onStateChanged(sessionNonce, VoiceContract.STATE_LOADING) }
            startListeningNow()
        }
    }

    fun teardownBeforeServiceSuperDestroy() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            stopOnMainThread()
        } else {
            mainHandler.post { stopOnMainThread() }
        }
    }

    private fun clearWatchdogs() {
        finishWatchdog?.let { mainHandler.removeCallbacks(it) }
        finishWatchdog = null
        interruptWatchdog?.let { mainHandler.removeCallbacks(it) }
        interruptWatchdog = null
        readyWatchdog?.let { mainHandler.removeCallbacks(it) }
        readyWatchdog = null
    }

    private fun clearActiveNonce(sessionNonce: Long, resetFinish: Boolean) {
        synchronized(sessionLock) {
            if (activeNonce.get() == sessionNonce) activeNonce.set(0L)
            if (resetFinish) finishRequested.set(false)
        }
    }

    private fun failStart(
        sessionNonce: Long,
        callback: IVoiceCallback,
        errCode: Int,
        msg: String,
        diagCode: String = "G_FAIL",
        diagSummary: String = "",
    ) {
        onErrorIncrement()
        onDiagnostic(diagCode, diagSummary)
        clearActiveNonce(sessionNonce, resetFinish = false)
        onDemoteForeground()
        runCatching { callback.onError(sessionNonce, errCode, msg) }
        onScheduleIdleShutdown()
    }
}

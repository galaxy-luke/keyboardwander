package com.keyboardwander.ime

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.os.UserManager
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.keyboardwander.coreffi.NativeCoreEngine
import com.keyboardwander.pixelboard.PixelBoardController
import com.keyboardwander.pixelboard.PixelBoardLimits
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.AutoDictLearner
import com.keyboardwander.ipc.DevTouchLabContract
import com.keyboardwander.ipc.ExtLanguageCatalog
import com.keyboardwander.ipc.EmailHistoryStore
import com.keyboardwander.ipc.EncryptedUserDb
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.IHandwritingCallback
import com.keyboardwander.ipc.IHandwritingService
import com.keyboardwander.ipc.ITranslateCallback
import com.keyboardwander.ipc.ITranslateService
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.OfflineModelRegistry
import com.keyboardwander.ipc.PinnedClipboardStore
import com.keyboardwander.ipc.SettingsIntentExtras
import com.keyboardwander.ipc.SystemVoiceImeHelper
import com.keyboardwander.ipc.ThemeCatalog
import com.keyboardwander.ipc.UserUnlockCache
import com.keyboardwander.ipc.VoiceContract
import com.keyboardwander.ipc.VoiceSpokenPunctuationEngine
import com.keyboardwander.multilingual.ExtLanguageId
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Keyboard-Wander Air-Gapped Android InputMethodService (dedicated android:process=":ime", directBootAware=true).
 */
class KeyboardWanderImeService : InputMethodService() {

    @Volatile private var engine: NativeCoreEngine? = null
    private lateinit var strokeEngine: StrokeInputEngine
    private val strokeBuf = StringBuilder()
    private var showingStrokeCandidates: Boolean = false
    private var currentStrokeCandidates: List<String> = emptyList()
    private var lastGroupKeyLabel: String = ""
    private var lastGroupKeyIdx: Int = 0
    private var lastGroupKeyMs: Long = 0L
    @Volatile private var activeDevLabToken: String? = null
    @Volatile private var activeDevLabFile: File? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor: ExecutorService = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        LinkedBlockingQueue(),
        { r -> Thread(r, "fk-ime-io").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardPolicy(),
    )
    private val dbExecutor: ExecutorService = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        LinkedBlockingQueue(),
        { r ->
            Thread(r, "fk-ime-db").apply {
                isDaemon = true
                // Avoid Thread.MIN_PRIORITY starvation / priority inversion when briefly holding NativeCoreEngine.lock
                priority = Thread.NORM_PRIORITY - 1
            }
        },
        ThreadPoolExecutor.DiscardPolicy(),
    )
    private var lastCommittedTail: String = ""
    private var lastCommittedTailValid: Boolean = false
    private var lastCommitAtMs: Long = 0L
    private var lastSelStart: Int = -1
    private var lastSelEnd: Int = -1
    private var lastBopomofoChipCount: Int = 0
    private val diag = DiagnosticsRingBuffer()
    private lateinit var clipboardMgr: ArmoredClipboardManager

    private lateinit var imeWindowRoot: FrameLayout
    private lateinit var imeStack: LinearLayout
    private lateinit var bopomofoOverlayBar: FrameLayout
    private lateinit var bopomofoPillScroll: HorizontalScrollView
    private lateinit var bopomofoPillContainer: LinearLayout
    private lateinit var floatingToastPill: TextView
    private var pixelBoardController: PixelBoardController? = null
    private var pixelTailBuf: String = ""
    private val floatingToastClearRunnable = Runnable { hideFloatingToast() }
    private val bopomofoChips = ArrayList<TextView>(12)
    private var lastBopomofoRenderKey: String = ""
    private var activePaletteCache: ImeThemePalette =
        ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, isSystemDark = false)
    private var lastAppliedPalette: ImeThemePalette? = null
    private var lastAppliedVoiceCapsuleColor: Int = -1
    private var cachedKeyguardManager: KeyguardManager? = null
    @Volatile private var openCcPrewarmed: Boolean = false
    private lateinit var fullScreenInkCanvas: HandwritingPadView.InkCanvasView
    private lateinit var rootContainer: LinearLayout
    private lateinit var perfHud: PerfHudView
    private lateinit var topHeaderStack: FrameLayout
    private lateinit var topToolbar: TopToolbarView
    private lateinit var voiceBar: VoiceBarView
    private lateinit var translateBar: TranslateBarView
    private lateinit var candidateBar: CandidateBarView
    private lateinit var bodyStack: FrameLayout
    private lateinit var keyboardView: KeyboardCanvasView
    private lateinit var clipboardPanel: ClipboardPanelView
    private lateinit var emojiPanel: EmojiKaomojiPanelView
    private lateinit var handwritingPad: HandwritingPadView
    private lateinit var voicePromptPanel: VoiceModelPromptPanelView
    private lateinit var voiceEngineSwitchPanel: VoiceEngineSwitchPanelView
    private enum class VoicePromptMode {
        NONE,
        SPOKEN_PUNCT,
    }

    private lateinit var voicePunctPromptStrip: LinearLayout
    private lateinit var voicePunctPromptText: TextView
    private lateinit var voicePunctEnableBtn: TextView
    private lateinit var voicePunctDismissBtn: TextView
    private lateinit var voicePunctCustomBtn: TextView
    private var activeVoicePromptMode: VoicePromptMode = VoicePromptMode.NONE
    private lateinit var resizeReadoutBar: FrameLayout
    private lateinit var resizeReadoutPill: TextView
    private lateinit var resizeOverlay: KeyboardResizeOverlayView
    private lateinit var compactVoiceStrip: CompactVoiceStripView
    private lateinit var oneHandedRail: OneHandedSideRailView
    private lateinit var oneHandedDockRow: LinearLayout
    private lateinit var floatingHandleBar: FloatingDragHandleBarView
    private lateinit var floatingResizeOverlay: FloatingResizeOverlayView
    private lateinit var bottomSpacer: View

    private var mode: KeyboardMode = KeyboardMode.DAQIAN_41
    private var lastAlphaMode: KeyboardMode = KeyboardMode.DAQIAN_41
    @Volatile private var extModeBridge: ExtModeBridge? = null
    private var activeExtLangId: String = ""
    private var extLangFuseDisabledSession: Boolean = false
    private var extLangPickerScroll: HorizontalScrollView? = null
    private var extLangPickerRow: LinearLayout? = null
    @Volatile private var prefs: KeyboardWanderPrefs = KeyboardWanderPrefs()
    private var lastRenderedImeUiSlug: String = ""
    private var shiftState: ShiftState = ShiftState.OFF
    private var lastShiftTapMs: Long = 0L
    private var simplifiedMode: Boolean = false
    private var currentStyleProfile: Int = NativeCoreEngine.STYLE_BALANCED
    private val perAppLangCache = PerAppInputStateCache()
    private var currentAppPackageName: String? = null
    private var currentFieldAllowsLanguageMemory: Boolean = false
    @Volatile private var armorActive: Boolean = false
    @Volatile private var manualIncognito: Boolean = false
    private var hasTypedInSession: Boolean = false
    @Volatile private var isPasswordField: Boolean = false
    private var appImeAction: Int = EditorInfo.IME_ACTION_NONE
    private var enterIsNewlineMode: Boolean = true
    @Volatile private var hasActiveComposing: Boolean = false
    private var currentSyllableCount: Int = 0
    private var currentActiveSyllableCursor: Int = 0
    private var currentSegmentEditActive: Boolean = false
    private var currentSegmentedReading: String = ""
    private var currentReadingText: String = ""
    private var pendingPunctSuggestion: String? = null
    @Volatile private var lastLoadedBoostsDbStamp: Long = Long.MIN_VALUE
    @Volatile private var lastLoadedUserPhrasesDbStamp: Long = Long.MIN_VALUE
    @Volatile private var lastLoadedUserPhrasesFingerprint: String = ""
    private var showingNextPredictions: Boolean = false
    private var currentNextPredictions: List<String> = emptyList()
    private var showingEmailSuggestions: Boolean = false
    private var currentEmailSuggestions: List<String> = emptyList()
    private var emailCommittedPrefixLen: Int = 0
    private var isEmailInput: Boolean = false
    private var isAsciiOnlyInput: Boolean = false
    private var isUriInput: Boolean = false
    private var typedAtInCurrentField: Boolean = false
    private var cachedEmailHistory: List<String> = emptyList()
    private var cachedPinnedClips: List<String> = emptyList()
    private var cachedPersonalShortcuts: List<EncryptedUserDb.ShortcutEntry> = emptyList()
    private var cachedVoicePunctRules: List<VoiceSpokenPunctuationEngine.CustomRule> = emptyList()
    private var activeShortcutMatches: List<String> = emptyList()
    @Volatile private var lastLoadedShortcutsDbMtime: Long = Long.MIN_VALUE
    @Volatile private var lastLoadedPacksStamp: String? = null
    @Volatile private var mountedTopicPackIds: Set<String> = emptySet()
    @Volatile private var mountedLangDicts: Map<String, java.io.File> = emptyMap()
    @Volatile private var inputSessionSeq: Long = 0L
    private val pendingBoostLock = Any()
    private val pendingBoosts = ArrayList<Triple<String, String, String>>(16)
    private val boostFlushRunnable = Runnable { flushPendingBoostsAsync() }
    private val idleUnbindRunnable = Runnable { unbindIdleOfflineServices() }
    @Volatile private var userDbMounted: Boolean = false
    private val screenOffGeneration = java.util.concurrent.atomic.AtomicInteger(0)
    private var translateSwipeDeleteChars: Int = 0
    private var userUnlockedReceiverRegistered: Boolean = false
    private val userUnlockedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_USER_UNLOCKED -> hotMountEncryptedUserDbAsync()
                Intent.ACTION_SCREEN_OFF -> {
                    clearDevTouchLabSession()
                    mainHandler.removeCallbacks(typingStitchFlushRunnable)
                    mainHandler.removeCallbacks(boostFlushRunnable)
                    synchronized(pendingBoostLock) {
                        pendingBoosts.clear()
                    }
                    cachedEmailHistory = emptyList()
                    cachedPinnedClips = emptyList()
                    cachedPersonalShortcuts = emptyList()
                    cachedVoicePunctRules = emptyList()
                    lastUndoDeletedText = null
                    lastCommittedTail = ""
                    lastCommittedTailValid = false
                    pixelTailBuf = ""
                    mainHandler.removeCallbacks(txDebounceRunnable)
                    txLastAppliedReqId = txReqIdGen.incrementAndGet()
                    if (hasTranslateComposing) {
                        currentInputConnection?.finishComposingText()
                        hasTranslateComposing = false
                    }
                    translateSourceBuf.setLength(0)
                    translateSwipeDeleteChars = 0
                    if (::translateBar.isInitialized) {
                        translateBar.setSourceDisplay("", "", translating = false)
                    }
                    currentComposingPreview = ""
                    clearVoiceDraftCache()
                    hwCurrentCharPreContext = ""
                    lastGlideAlternatives = emptyList()
                    currentHandwritingCandidates = emptyList()
                    currentHandwritingReadings = emptyList()
                    currentNextPredictions = emptyList()
                    currentEmailSuggestions = emptyList()
                    strokeBuf.setLength(0)
                    screenOffGeneration.incrementAndGet()
                    if (::clipboardMgr.isInitialized) {
                        clipboardMgr.clearAll(clearSystemAndSuppress = false)
                    }
                    dbExecutor.execute {
                        autoDictLearner.clearAll()
                        engine?.clearUserBoosts()
                        engine?.clearUserPhrases()
                        lastLoadedBoostsDbStamp = Long.MIN_VALUE
                        lastLoadedShortcutsDbMtime = Long.MIN_VALUE
                        lastLoadedUserPhrasesDbStamp = Long.MIN_VALUE
                        lastLoadedUserPhrasesFingerprint = ""
                        EncryptedUserDb.closeSessionCache()
                        EmailHistoryStore.clearKeyCache()
                        PinnedClipboardStore.clearKeyCache()
                    }
                }
            }
        }
    }
    private var lastEmptySpaceMs: Long = 0L
    private var systemNavBottomPx: Int = 0
    private var systemStatusTopPx: Int = 0
    private var systemCutoutLeftPx: Int = 0
    private var systemCutoutRightPx: Int = 0
    private var liveFloatingOffsetXPxF: Float = 0f
    private var liveFloatingOffsetYPxF: Float = 0f
    private var liveFloatingWidthPctF: Float = 78f
    private var liveOneHandedWidthPctF: Float = 80f
    private var liveFloatingHeightPctF: Float = 100f
    private var floatingResizeOpen: Boolean = false
    private var lastEffectiveLayoutMode: KeyboardLayoutModeMath.EffectiveLayoutMode =
        KeyboardLayoutModeMath.EffectiveLayoutMode.NORMAL
    private var lastWindowIsFloating: Boolean? = null
    private var lastSurfaceIsFloating: Boolean? = null
    private var lastSurfacePalette: ImeThemePalette? = null
    private var clipboardPanelOpen: Boolean = false
    private var emojiPanelOpen: Boolean = false
    private var handwritingOpen: Boolean = false
    private var fullScreenHandwriting: Boolean = false
    private var voicePromptOpen: Boolean = false
    private var voiceEngineSwitchOpen: Boolean = false
    private var resizeOverlayOpen: Boolean = false
    @Volatile private var financialArmorCategory: String? = null
    private var showingGlideAlternatives: Boolean = false
    private var lastGlideCommittedLen: Int = 0
    private var lastGlideAlternatives: List<String> = emptyList()

    private fun isArmorOrPasswordLocked(): Boolean = armorActive || isPasswordField

    private fun isLearningBlocked(): Boolean = armorActive || manualIncognito || financialArmorCategory != null

    // Offline real-time translation state (strictly isolated :offline_ai ML Kit Translation + local OpenCC)
    private var translateModeActive: Boolean = false
    private var hasTranslateComposing: Boolean = false
    private val translateSourceBuf = StringBuilder()
    private var currentComposingPreview: String = ""
    private var lastMissingTranslateLangs: List<String> = emptyList()
    private var lastVoicePartialConverted: String = ""
    private data class PendingVoicePartial(
        val utteranceId: Int,
        val engineMode: Int,
        val text: String,
    )
    private var pendingVoicePartial: PendingVoicePartial? = null
    private var lastVoicePartialApplyMs: Long = 0L
    private val voicePartialFlushRunnable = Runnable {
        val pending = pendingVoicePartial ?: return@Runnable
        pendingVoicePartial = null
        applyVoicePartialNow(pending.text, pending.engineMode)
    }
    private val txReqIdGen = AtomicLong(1L)
    @Volatile private var txLastAppliedReqId: Long = 0L
    private var txService: ITranslateService? = null
    private var txBound: Boolean = false
    private val txDebounceRunnable = Runnable { dispatchLiveTranslationNow() }

    private val txCallback = object : ITranslateCallback.Stub() {
        override fun onTranslated(requestId: Long, sourceLang: String?, targetLang: String?, translatedText: String?) {
            runOnUiThreadSafe {
                if (!translateModeActive || armorActive || isPasswordField || isDeviceLockedSafe()) return@runOnUiThreadSafe
                if (requestId < txLastAppliedReqId) return@runOnUiThreadSafe
                txLastAppliedReqId = requestId
                lastMissingTranslateLangs = emptyList()
                translateBar.hideMissingBanner()
                val raw = translatedText.orEmpty()
                val finalOut = if (targetLang == "zh") convertTranslatedChinese(raw) else raw
                translateBar.setSourceDisplay(translateSourceBuf.toString(), currentComposingPreview, translating = false)
                val ic = currentInputConnection ?: return@runOnUiThreadSafe
                if (translateSourceBuf.isEmpty()) {
                    if (hasTranslateComposing) {
                        ic.setComposingText("", 1)
                        hasTranslateComposing = false
                    }
                } else {
                    hasTranslateComposing = true
                    ic.setComposingText(finalOut, 1)
                }
            }
        }

        override fun onPairStatus(sourceLang: String?, targetLang: String?, ready: Boolean, missingLangs: Array<out String>?) {
            runOnUiThreadSafe {
                if (!translateModeActive) return@runOnUiThreadSafe
                if (ready) {
                    lastMissingTranslateLangs = emptyList()
                    translateBar.hideMissingBanner()
                    if (translateSourceBuf.isNotEmpty()) {
                        dispatchLiveTranslationNow()
                    }
                } else {
                    val missing = missingLangs?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
                    lastMissingTranslateLangs = missing
                    translateBar.showMissingModels(missing)
                }
            }
        }

        override fun onDownloadedModels(langCodes: Array<out String>?) {}
        override fun onDownloadStatus(langCode: String?, downloaded: Boolean, detail: String?) {}

        override fun onError(requestId: Long, errorCode: Int, detail: String?) {
            runOnUiThreadSafe {
                if (!translateModeActive) return@runOnUiThreadSafe
                translateBar.setSourceDisplay(translateSourceBuf.toString(), currentComposingPreview, translating = false)
                if (errorCode == 2) {
                    val missing = detail.orEmpty().split(",").map { it.trim() }.filter { it.isNotBlank() }
                    lastMissingTranslateLangs = missing
                    translateBar.showMissingModels(missing)
                } else {
                    translateBar.showStatusError(detail ?: AppI18n.t("tx.err.temp_unavailable", "離線翻譯暫時無法使用"))
                }
            }
        }
    }

    private val txBindTimeoutRunnable = Runnable {
        if (txService == null && txBound) {
            unbindTranslateService()
            if (translateModeActive && ::translateBar.isInitialized) {
                translateBar.showStatusError(AppI18n.t("tx.err.connect_timeout", "連線離線翻譯服務逾時，請重試"))
            }
        }
    }

    private var txBindGeneration: Long = 0L
    private var txBinder: IBinder? = null
    private var txDeathRecipient: IBinder.DeathRecipient? = null
    private var activeTxConn: ServiceConnection? = null

    private fun makeTxConn(gen: Long): ServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (!txBound || gen != txBindGeneration) return
            mainHandler.removeCallbacks(txBindTimeoutRunnable)
            val svc = ITranslateService.Stub.asInterface(service)
            if (svc == null || service == null) {
                unbindTranslateService()
                if (translateModeActive && ::translateBar.isInitialized) {
                    translateBar.showStatusError(AppI18n.t("tx.err.cannot_connect", "無法連線離線翻譯服務"))
                }
                return
            }
            txService = svc
            txBinder = service
            val dr = IBinder.DeathRecipient {
                runOnUiThreadSafe {
                    if (gen == txBindGeneration) {
                        unbindTranslateService()
                        if (translateModeActive && ::translateBar.isInitialized) {
                            translateBar.showStatusError(AppI18n.t("tx.err.restarted", "離線翻譯服務已重啟，請再試一次"))
                        }
                    }
                }
            }
            txDeathRecipient = dr
            runCatching { service.linkToDeath(dr, 0) }
            if (translateModeActive) {
                runCatching {
                    svc.checkPairReady(prefs.translateSourceLang, prefs.translateTargetLang, txCallback)
                }.onFailure {
                    unbindTranslateService()
                    if (::translateBar.isInitialized) {
                        translateBar.showStatusError(AppI18n.t("tx.err.conn_anomaly", "離線翻譯服務連線異常，請重試"))
                    }
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            runOnUiThreadSafe {
                if (gen != txBindGeneration) return@runOnUiThreadSafe
                unbindTranslateService()
                if (translateModeActive && ::translateBar.isInitialized) {
                    translateBar.showStatusError(AppI18n.t("tx.err.disconnected_reconnect", "離線翻譯服務已中斷，下次輸入將自動重連"))
                }
            }
        }

        override fun onBindingDied(name: ComponentName?) {
            runOnUiThreadSafe {
                if (gen != txBindGeneration) return@runOnUiThreadSafe
                unbindTranslateService()
                if (translateModeActive && ::translateBar.isInitialized) {
                    translateBar.showStatusError(AppI18n.t("tx.err.restarted", "離線翻譯服務已重啟，請再試一次"))
                }
            }
        }

        override fun onNullBinding(name: ComponentName?) {
            runOnUiThreadSafe {
                if (gen != txBindGeneration) return@runOnUiThreadSafe
                unbindTranslateService()
                if (translateModeActive && ::translateBar.isInitialized) {
                    translateBar.showStatusError(AppI18n.t("tx.err.cannot_connect", "無法連線離線翻譯服務"))
                }
            }
        }
    }
    private var showingHandwritingCandidates: Boolean = false
    private var currentHandwritingCandidates: List<String> = emptyList()
    private var currentHandwritingReadings: List<String> = emptyList()
    private var hasHandwritingComposing: Boolean = false
    private var hwLastAutoCommittedLen: Int = 0
    private var hwPendingAutoCommit: Boolean = false
    private var hwCurrentCharPreContext: String = ""
    private var pendingHwRecognize: (() -> Unit)? = null

    // Isolated :offline_ai Handwriting AIDL client
    private val hwReqIdGen = AtomicLong(1L)
    @Volatile private var hwCharStartReqId: Long = 0L
    @Volatile private var hwLastAppliedReqId: Long = 0L
    private var hwService: IHandwritingService? = null
    private var hwBound: Boolean = false
    private var hwBindGeneration: Long = 0L
    private var hwBinder: IBinder? = null
    private var hwDeathRecipient: IBinder.DeathRecipient? = null
    private var activeHwConn: ServiceConnection? = null
    private val hwAutoCommitWatchdog = Runnable {
        if (hwPendingAutoCommit && handwritingOpen) {
            hwPendingAutoCommit = false
            hwCharStartReqId = hwReqIdGen.incrementAndGet()
            if (hasHandwritingComposing && currentHandwritingCandidates.isNotEmpty()) {
                val top = currentHandwritingCandidates[0]
                hasHandwritingComposing = false
                if (translateModeActive) {
                    appendToTranslateSource(top, immediate = true)
                } else {
                    currentInputConnection?.commitText(top, 1)
                }
                hwLastAutoCommittedLen = top.length
                candidateBar.setCandidates(
                    currentHandwritingCandidates,
                    highlightFirstAsDefault = false,
                    subLabels = currentHandwritingReadings,
                )
            }
            clearAllHandwritingStrokes()
        }
    }

    private val hwBindTimeoutRunnable = Runnable {
        if (hwService == null && hwBound) {
            unbindHandwritingService()
            pendingHwRecognize = null
            if (handwritingOpen && ::topToolbar.isInitialized) {
                topToolbar.showStatus(AppI18n.t("hw.err.connect_timeout", "連線離線手寫服務逾時，請重試"))
            }
        }
    }

    private fun makeHwConn(gen: Long): ServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (!hwBound || gen != hwBindGeneration) return
            mainHandler.removeCallbacks(hwBindTimeoutRunnable)
            val svc = IHandwritingService.Stub.asInterface(service)
            if (svc == null || service == null) {
                unbindHandwritingService()
                pendingHwRecognize = null
                if (handwritingOpen && ::topToolbar.isInitialized) {
                    topToolbar.showStatus(AppI18n.t("hw.err.cannot_connect", "無法連線離線手寫服務"))
                }
                return
            }
            hwService = svc
            hwBinder = service
            val dr = IBinder.DeathRecipient {
                runOnUiThreadSafe {
                    if (gen == hwBindGeneration) {
                        unbindHandwritingService()
                        pendingHwRecognize = null
                        if (handwritingOpen && ::topToolbar.isInitialized) {
                            topToolbar.showStatus(AppI18n.t("hw.err.restarted", "手寫服務已重啟，請再試一次"))
                        }
                    }
                }
            }
            hwDeathRecipient = dr
            runCatching { service.linkToDeath(dr, 0) }
            if (handwritingOpen) {
                runCatching { svc.checkModelReady(hwCallback) }
                    .onFailure {
                        Log.e("KeyboardWanderImeHW", "checkModelReady IPC failed: ${it.message}")
                        unbindHandwritingService()
                        pendingHwRecognize = null
                        if (::topToolbar.isInitialized) {
                            topToolbar.showStatus(AppI18n.t("hw.err.conn_anomaly", "手寫連線異常，請重試"))
                        }
                        return
                    }
                pendingHwRecognize?.let { task ->
                    pendingHwRecognize = null
                    task.invoke()
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            runOnUiThreadSafe {
                if (gen != hwBindGeneration) return@runOnUiThreadSafe
                unbindHandwritingService()
                pendingHwRecognize = null
                if (handwritingOpen && ::topToolbar.isInitialized) {
                    topToolbar.showStatus(AppI18n.t("hw.err.disconnected_reconnect", "手寫服務連線中斷，書寫時將自動重連"))
                }
            }
        }

        override fun onBindingDied(name: ComponentName?) {
            runOnUiThreadSafe {
                if (gen != hwBindGeneration) return@runOnUiThreadSafe
                unbindHandwritingService()
                pendingHwRecognize = null
                if (handwritingOpen && ::topToolbar.isInitialized) {
                    topToolbar.showStatus(AppI18n.t("hw.err.restarted", "手寫服務已重啟，請再試一次"))
                }
            }
        }

        override fun onNullBinding(name: ComponentName?) {
            runOnUiThreadSafe {
                if (gen != hwBindGeneration) return@runOnUiThreadSafe
                unbindHandwritingService()
                pendingHwRecognize = null
                if (handwritingOpen && ::topToolbar.isInitialized) {
                    topToolbar.showStatus(AppI18n.t("hw.err.cannot_connect", "無法連線離線手寫服務"))
                }
            }
        }
    }

    private val hwCallback = object : IHandwritingCallback.Stub() {
        override fun onCandidates(requestId: Long, candidates: Array<out String>?) {
            if (!handwritingOpen) return
            val raw = candidates?.toList().orEmpty()
            runOnUiThreadSafe {
                // Monotonic filter: allows EVERY progressive stroke result (丨 -> 冂 -> 日 -> 是)
                // to update the input box live, while discarding stale or post-clear responses!
                if (!handwritingOpen || armorActive || isPasswordField || isDeviceLockedSafe() ||
                    requestId <= hwLastAppliedReqId || requestId < hwCharStartReqId
                ) {
                    return@runOnUiThreadSafe
                }
                hwLastAppliedReqId = requestId
                mainHandler.removeCallbacks(hwAutoCommitWatchdog)

                if (raw.isEmpty()) {
                    if (hwPendingAutoCommit) {
                        hwPendingAutoCommit = false
                        hwCharStartReqId = hwReqIdGen.incrementAndGet()
                        clearAllHandwritingStrokes()
                    }
                    return@runOnUiThreadSafe
                }
                val pairs = raw.map { orig -> orig to convertHandwritingOutput(orig) }.distinctBy { it.second }
                val converted = pairs.map { it.second }
                showingHandwritingCandidates = true
                showingNextPredictions = false
                showingEmailSuggestions = false
                hwLastAutoCommittedLen = 0
                currentHandwritingCandidates = converted
                hasHandwritingComposing = true
                if (!translateModeActive) {
                    currentInputConnection?.setComposingText(converted[0], 1)
                }

                val readings = if (prefs.handwritingShowBopomofo) {
                    val usePinyin = prefs.zhInputMode == KeyboardWanderPrefs.ZH_MODE_PINYIN_FULL ||
                        prefs.zhInputMode == KeyboardWanderPrefs.ZH_MODE_PINYIN_DOUBLE
                    pairs.map { (origWord, word) ->
                        if (word.codePointCount(0, word.length) == 1) {
                            fun lookupZh(ch: String): String = engine?.lookupReading(ch).orEmpty()
                            fun lookupPy(ch: String): String = engine?.lookupPinyin(ch).orEmpty()
                            if (usePinyin) {
                                lookupPy(word)
                                    .ifEmpty { if (origWord != word) lookupPy(origWord) else "" }
                                    .ifEmpty { lookupZh(word) }
                                    .ifEmpty { if (origWord != word) lookupZh(origWord) else "" }
                            } else {
                                lookupZh(word)
                                    .ifEmpty { if (origWord != word) lookupZh(origWord) else "" }
                            }
                        } else {
                            ""
                        }
                    }
                } else {
                    emptyList()
                }
                currentHandwritingReadings = readings
                if (hwPendingAutoCommit) {
                    // Auto-commit timer expired while final stroke RPC was still in-flight -> commit cleanly now!
                    hwPendingAutoCommit = false
                    hwCharStartReqId = hwReqIdGen.incrementAndGet()
                    hasHandwritingComposing = false
                    val top = converted[0]
                    if (translateModeActive) {
                        appendToTranslateSource(top, immediate = true)
                    } else {
                        currentInputConnection?.commitText(top, 1)
                    }
                    clearAllHandwritingStrokes()
                    hwLastAutoCommittedLen = top.length
                    candidateBar.setCandidates(converted, highlightFirstAsDefault = false, subLabels = readings)
                } else {
                    candidateBar.setCandidates(converted, highlightFirstAsDefault = true, subLabels = readings)
                }
            }
        }

        override fun onModelStatus(downloaded: Boolean, detail: String?) {
            runOnUiThreadSafe {
                if (!::handwritingPad.isInitialized) return@runOnUiThreadSafe
                handwritingPad.setModelDownloaded(downloaded)
                if (downloaded) {
                    handwritingPad.setHintMessage(AppI18n.t("hw.pad.canvas_hint", "在此手寫繁體中文／英文／數字（停筆自動上字清畫布）"))
                    topToolbar.showStatus(null)
                } else {
                    handwritingPad.setHintMessage(AppI18n.t("hw.hint.not_downloaded", "尚未下載離線手寫模型 (~18 MB)"))
                    topToolbar.showStatus(AppI18n.t("hw.status.not_downloaded_cta", "尚未下載手寫模型，點畫布中央或右上設定下載 (~18 MB)"))
                }
            }
        }

        override fun onError(requestId: Long, errorCode: Int, detail: String?) {
            runOnUiThreadSafe {
                if (!handwritingOpen || (requestId > 0L && requestId < hwCharStartReqId)) return@runOnUiThreadSafe
                mainHandler.removeCallbacks(hwAutoCommitWatchdog)
                hwPendingAutoCommit = false
                if (errorCode == 2) {
                    handwritingPad.setModelDownloaded(false)
                    handwritingPad.clearCanvas()
                    topToolbar.showStatus(AppI18n.t("hw.status.download_first", "請先下載離線手寫模型 (~18 MB)"))
                } else {
                    if (anyHandwritingStrokes() && !hasHandwritingComposing) {
                        clearAllHandwritingStrokes()
                    }
                    topToolbar.showStatus(
                        AppI18n.tf(
                            "hw.status.rec_failed",
                            "手寫辨識失敗：{detail}",
                            "detail" to (detail ?: AppI18n.t("common.please_retry", "請重試")),
                        ),
                    )
                }
            }
        }
    }

    // Backspace swipe-left delete state & 1-tap Undo
    private var swipeSelectedLen: Int = 0
    private var lastUndoDeletedText: String? = null

    // Isolated :offline_ai AIDL client
    private val sessionNonceGen = AtomicLong(SystemClock.elapsedRealtime().coerceAtLeast(1L) shl 16)
    private var voiceTempShowKeyboard: Boolean = false
    private var voiceJustUsedInSession: Boolean = false
    private var bopomofoPillAlertActive: Boolean = false
    private var bopomofoPillShakeAnimator: android.animation.ObjectAnimator? = null
    private val bopomofoPillAlertResetRunnable = Runnable {
        restoreBopomofoPillNormalBorder()
    }

    private val autoDictLearner = AutoDictLearner()
    private val typingStitchFlushRunnable = Runnable {
        if (!hasActiveComposing) {
            flushTypingAutoLearn()
        }
    }
    @Volatile private var cachedVoiceReadyMode: Int = -1
    @Volatile private var cachedVoiceReady: Boolean = false
    private lateinit var voiceController: VoiceSessionController

    override fun onCreate() {
        super.onCreate()
        val t0 = SystemClock.elapsedRealtime()
        cachedKeyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val unlocked = isUserUnlockedSafe()
        val openccDeDir = ensureOpenCcDeDir()
        engine = runCatching {
            NativeCoreEngine.createFromApkAssets(
                assets = assets,
                openccDataDir = openccDeDir,
                armorModeInit = !unlocked,
            )
        }.getOrNull()
        strokeEngine = StrokeInputEngine(assets)
        voiceController = VoiceSessionController(
            context = this,
            sessionNonceGen = sessionNonceGen,
            diag = diag,
            host = object : VoiceSessionController.Host {
                override fun runOnUiThreadSafe(action: () -> Unit) = this@KeyboardWanderImeService.runOnUiThreadSafe(action)
                override fun currentPrefs(): KeyboardWanderPrefs = prefs
                override fun isSimplifiedMode(): Boolean = simplifiedMode
                override fun resolveSpeechLocale(): String = when {
                    mode == KeyboardMode.EXT_LANG && activeExtLangId.isNotEmpty() ->
                        ExtLanguageCatalog.resolveSpeechLocale(activeExtLangId, prefs.appUiLang)
                            ?: if (simplifiedMode) "zh-CN" else "zh-TW"
                    mode == KeyboardMode.QWERTY_EN -> "en-US"
                    simplifiedMode -> "zh-CN"
                    else -> "zh-TW"
                }
                override fun isUserUnlockedSafe(): Boolean = this@KeyboardWanderImeService.isUserUnlockedSafe()
                override fun isDeviceLockedSafe(): Boolean = this@KeyboardWanderImeService.isDeviceLockedSafe()
                override fun isArmorOrPasswordLocked(): Boolean = this@KeyboardWanderImeService.isArmorOrPasswordLocked()
                override fun onPrepareStartUi(targetMode: Int) {
                    mainHandler.removeCallbacks(idleUnbindRunnable)
                    closeVoiceModelPromptPanel()
                    closeVoiceEngineSwitchPanel()
                    closeHandwritingPad()
                    closeClipboardPanel()
                    commitActiveComposingIfAny()
                    clearVoiceDraftCache()
                    voiceBar.setSimplifiedMode(simplifiedMode)
                    voiceBar.setEngineMode(targetMode)
                    refreshNextWordPredictions()
                }
                override fun onVoiceModelMissing() = openVoiceModelPromptPanel()
                override fun onUpdateVoiceBarState(state: Int, customMessage: String?) = updateVoiceBarState(state, customMessage)
                override fun onUpdateVoiceModelReadyIndicator(ready: Boolean) = topToolbar.setVoiceModelReady(ready)
                override fun onAudioLevel(level0To100: Int, speechDetected: Boolean, silenceRemainingSec: Int) {
                    if (::voiceBar.isInitialized) {
                        voiceBar.updateAudioLevel(level0To100, speechDetected, silenceRemainingSec)
                    }
                }
                override fun onTranscript(utteranceId: Int, phase: Int, engineMode: Int, text: String, ttftMs: Long) {
                    handleVoiceTranscript(utteranceId, phase, engineMode, text)
                }
                override fun onFinishPartialComposing() {
                    flushPendingVoicePartialNow()
                    if (translateModeActive && lastVoicePartialConverted.isNotEmpty()) {
                        appendToTranslateSource(lastVoicePartialConverted, immediate = true)
                    } else {
                        currentInputConnection?.finishComposingText()
                    }
                    clearVoiceDraftCache()
                }
                override fun onClearPartialComposing() {
                    if (translateModeActive) {
                        translateBar.setSourceDisplay(translateSourceBuf.toString(), "", translating = false)
                    } else {
                        currentInputConnection?.setComposingText("", 1)
                    }
                    clearVoiceDraftCache()
                }
                override fun onSilenceTimeoutClosed() {
                    voiceTempShowKeyboard = false
                    updateVoiceBarState(VoiceContract.STATE_IDLE)
                    syncChromeVisibility()
                    topToolbar.showStatus(AppI18n.t("voice.status.silence_closed", "無語音輸入，已自動關閉收音"), autoDismissMs = 2000L)
                }
                override fun onServiceRestartedToast(message: String) {
                    if (::topToolbar.isInitialized) topToolbar.showStatus(message)
                }
                override fun onTrimMemoryAfterVoiceStop() {
                    // Retain OpenCC converter & char_readings_ cache across normal voice stops;
                    // trimming is reserved for real OS memory pressure in onTrimMemory().
                }
            },
        )
        clipboardMgr = ArmoredClipboardManager(this).apply {
            listener = object : ArmoredClipboardManager.Listener {
                override fun onClipboardUpdated() {
                    runOnUiThreadSafe { refreshClipboardUi() }
                }
            }
        }
        diag.record(
            DiagnosticsRingBuffer.EVT_ENGINE_INIT_MS,
            arg0 = (SystemClock.elapsedRealtime() - t0).toInt(),
            arg1 = if (engine != null) 1 else 0,
        )

        // Direct Boot (BFU) -> CE SQLCipher AES-256 hot-mount lifecycle + screen-off key/DB hygiene
        val unlockFilter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_UNLOCKED)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(userUnlockedReceiver, unlockFilter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(userUnlockedReceiver, unlockFilter)
            }
            userUnlockedReceiverRegistered = true
        }
        if (unlocked) {
            hotMountEncryptedUserDbAsync()
        } else {
            engine?.setUserDbMode(NativeCoreEngine.USER_DB_READONLY)
        }
    }

    private fun recordLocalCommittedTail(text: String, allowPixelTrigger: Boolean = true) {
        if (text.isEmpty() || armorActive || isPasswordField || manualIncognito) {
            lastCommittedTail = ""
            lastCommittedTailValid = false
            pixelTailBuf = ""
            return
        }
        val combined = lastCommittedTail + text
        lastCommittedTail = if (combined.length > 6) combined.takeLast(6) else combined
        lastCommittedTailValid = true
        lastCommitAtMs = SystemClock.elapsedRealtime()
        maybeTriggerPixelBoard(text, allowPlay = allowPixelTrigger)
    }

    private fun obtainPixelBoardController(): PixelBoardController =
        pixelBoardController ?: PixelBoardController(this).also { pixelBoardController = it }

    private fun resetPixelBoardSession(dismissOverlay: Boolean = true) {
        pixelTailBuf = ""
        pixelBoardController?.resetSecretBuffer()
        if (dismissOverlay && ::keyboardView.isInitialized) {
            keyboardView.dismissSpacePixel()
        }
    }

    private fun maybeTriggerPixelBoard(justCommitted: String, allowPlay: Boolean = true) {
        val blocked = armorActive || isPasswordField || manualIncognito || !isUserUnlockedSafe()
        if (!prefs.pixelBoardEnabled || blocked) {
            pixelTailBuf = ""
            return
        }
        val merged = pixelTailBuf + justCommitted
        val maxTail = PixelBoardLimits.MAX_TRIGGER_LEN
        pixelTailBuf = if (merged.length > maxTail) merged.takeLast(maxTail) else merged
        if (!allowPlay) return
        val allowCustom = prefs.pixelBoardDevUnlocked
        val existed = pixelBoardController != null
        val ctrl = obtainPixelBoardController()
        if (!existed || ctrl.loadedWithCustomAllowed() != allowCustom) {
            ctrl.preloadAsync(ioExecutor, allowCustomPack = allowCustom)
            if (!allowCustom) return
        }
        // Pure in-memory lookup (zero disk I/O / JSON parsing on the UI thread).
        val matched = ctrl.matchCommitted(
            tail = pixelTailBuf,
            enabled = true,
            blocked = false,
            allowCustomPack = allowCustom,
        ) ?: return
        pixelTailBuf = ""
        if (!ctrl.rollDisplayChance()) return
        if (::keyboardView.isInitialized) {
            keyboardView.playSpacePixel(
                item = matched,
                isEnglishSpace = (mode == KeyboardMode.QWERTY_EN),
                durationOverrideMs = prefs.pixelBoardDurationMs,
            )
            if (::perfHud.isInitialized) perfHud.refreshIfMonitoring()
        }
    }

    private fun buildPixelHudSnapshot(): PerfHudView.PixelHudSnapshot {
        val packStats = pixelBoardController?.getPackStats()
        val renderStats = if (::keyboardView.isInitialized) {
            keyboardView.snapshotSpacePixelStats()
        } else {
            null
        }
        val activeEnabled = prefs.pixelBoardDevUnlocked && prefs.pixelBoardEnabled
        return PerfHudView.PixelHudSnapshot(
            visible = activeEnabled,
            enabled = prefs.pixelBoardEnabled,
            devUnlocked = prefs.pixelBoardDevUnlocked,
            durationMs = prefs.pixelBoardDurationMs,
            stateCode = renderStats?.stateCode ?: "idle",
            loaded = packStats?.loaded ?: false,
            hasCustomPack = packStats?.hasCustomPack ?: false,
            itemCount = packStats?.itemCount ?: 0,
            enVariantCount = packStats?.enVariantCount ?: 0,
            totalFrames = packStats?.totalFrames ?: 0,
            packBytes = packStats?.packBytes ?: 0L,
            triggerCount = renderStats?.triggerCount ?: 0L,
            frameDraws = renderStats?.frameDraws ?: 0L,
            lastDrawUs = renderStats?.lastDrawUs ?: 0L,
            avgDrawUs = renderStats?.avgDrawUs ?: 0L,
            maxDrawUs = renderStats?.maxDrawUs ?: 0L,
        )
    }

    private fun tryHandleSecretUnlockKey(
        literal: String,
        ic: android.view.inputmethod.InputConnection,
    ): Boolean {
        val inNumericPad = mode == KeyboardMode.NUMPAD ||
            mode == KeyboardMode.SYMBOLS_123 ||
            mode == KeyboardMode.SYMBOLS_MORE
        val secretAllowed = inNumericPad &&
            !armorActive &&
            !isPasswordField &&
            !manualIncognito &&
            isUserUnlockedSafe()
        val secretCtrl = obtainPixelBoardController()
        if (!secretCtrl.onNumericSymbolKey(literal, allowed = secretAllowed)) {
            return false
        }
        flushTypingAutoLearn()
        togglePixelBoardDevMode(ic)
        return true
    }

    private fun togglePixelBoardDevMode(ic: android.view.inputmethod.InputConnection) {
        val ctrl = obtainPixelBoardController()
        val expectedPrefix = ctrl.secretPrefix
        val before = runCatching { ic.getTextBeforeCursor(expectedPrefix.length, 0)?.toString() }.getOrNull()
        if (before == expectedPrefix) {
            ic.deleteSurroundingText(expectedPrefix.length, 0)
        }
        val nextEnabled = !(prefs.pixelBoardDevUnlocked && prefs.pixelBoardEnabled)
        prefs = prefs.copy(pixelBoardDevUnlocked = true, pixelBoardEnabled = nextEnabled)
        ioExecutor.execute {
            KeyboardWanderPrefs.updateAtomic(this) { cur ->
                cur.copy(pixelBoardDevUnlocked = true, pixelBoardEnabled = nextEnabled)
            }
        }
        pixelTailBuf = ""
        if (nextEnabled) {
            ctrl.preloadAsync(ioExecutor, allowCustomPack = true)
            showFloatingToast("已開啟開發者模式（像素白板 ＋ 手感測驗室）", autoDismissMs = 2_200L)
        } else {
            if (::keyboardView.isInitialized) keyboardView.dismissSpacePixel()
            showFloatingToast("已關閉像素白板（開發者模式仍解鎖）", autoDismissMs = 2_200L)
        }
        if (::perfHud.isInitialized) perfHud.refreshIfMonitoring()
    }

    private fun syncOverlayPacksOnDbThread(eng: NativeCoreEngine, stamp: String) {
        val plan = OverlayPackMountRegistry.resolveMountPlan(filesDir)
        val nextIds = plan.topicPacks.map { it.first }.toSet()
        var allOk = true
        for (oldId in mountedTopicPackIds) {
            if (oldId !in nextIds) {
                eng.unmountPack(oldId)
            }
        }
        if (plan.dictPatch != null) {
            if (!eng.applyDictPatchPath(plan.dictPatch.absolutePath)) allOk = false
        } else {
            eng.clearDictPatch()
        }
        if (plan.ngramTable != null) {
            if (!eng.loadNgramTablePath(plan.ngramTable.absolutePath)) allOk = false
        } else {
            eng.clearNgramTable()
        }
        plan.topicPacks.forEachIndexed { idx, (packId, file) ->
            if (!eng.mountPackPath(packId, file.absolutePath, priority = 100 - idx, weightX100 = 100)) {
                allOk = false
            }
        }
        mountedTopicPackIds = nextIds
        mountedLangDicts = plan.langDicts
        extModeBridge?.let { b ->
            val snap = plan.langDicts
            ioExecutor.execute { b.mountLangDicts(snap) }
        }
        if (allOk) {
            lastLoadedPacksStamp = stamp
        }
    }

    private fun hotMountEncryptedUserDbAsync() {
        if (!isUserUnlockedSafe()) return
        dbExecutor.execute {
            if (!isUserUnlockedSafe()) return@execute
            val genBeforeLoad = screenOffGeneration.get()
            val eng = engine ?: return@execute
            val boosts = EncryptedUserDb.loadTopBoosts(this, EncryptedUserDb.MAX_BOOST_ROWS)
            val dbStamp = EncryptedUserDb.dbLastModified(this)
            val phraseFp = EncryptedUserDb.getUserPhraseFingerprint(this).orEmpty()
            val userPhrases = EncryptedUserDb.loadUserPhrases(this, EncryptedUserDb.MAX_USER_PHRASES)
            if (screenOffGeneration.get() != genBeforeLoad || isDeviceLockedSafe()) {
                eng.clearUserBoosts()
                eng.clearUserPhrases()
                lastLoadedBoostsDbStamp = Long.MIN_VALUE
                lastLoadedShortcutsDbMtime = Long.MIN_VALUE
                lastLoadedUserPhrasesDbStamp = Long.MIN_VALUE
                lastLoadedUserPhrasesFingerprint = ""
                return@execute
            }
            if (boosts.isNotEmpty()) {
                val n = boosts.size
                val nsArr = Array(n) { boosts[it].ns }
                val keyArr = Array(n) { boosts[it].key }
                val phraseArr = Array(n) { boosts[it].phrase }
                val countArr = IntArray(n) { boosts[it].count }
                eng.importUserBoostBatch(nsArr, keyArr, phraseArr, countArr)
            }
            val phrasesOk = eng.setUserPhrases(EncryptedUserDb.formatForMcBopomofo(userPhrases))
            eng.setUserDbMode(NativeCoreEngine.USER_DB_ENCRYPTED_RW)
            // Phase 2B/3B: Safely mmap-mount locally verified CE overlay packs (never touched in BFU/DE mode).
            syncOverlayPacksOnDbThread(eng, OverlayPackMountRegistry.computeStamp(filesDir))
            val allShortcuts = EncryptedUserDb.loadShortcuts(this)
            val typingShortcuts = allShortcuts.filter { it.group != EncryptedUserDb.GROUP_VOICE_PUNCT }
            val voicePunctRules = allShortcuts
                .filter { it.group == EncryptedUserDb.GROUP_VOICE_PUNCT }
                .take(EncryptedUserDb.MAX_VOICE_PUNCT_RULES)
                .map { VoiceSpokenPunctuationEngine.CustomRule(it.trigger, it.expansion) }
            if (screenOffGeneration.get() != genBeforeLoad || isDeviceLockedSafe()) {
                eng.clearUserBoosts()
                eng.clearUserPhrases()
                lastLoadedBoostsDbStamp = Long.MIN_VALUE
                lastLoadedShortcutsDbMtime = Long.MIN_VALUE
                lastLoadedUserPhrasesDbStamp = Long.MIN_VALUE
                lastLoadedUserPhrasesFingerprint = ""
                return@execute
            }
            lastLoadedShortcutsDbMtime = dbStamp
            lastLoadedBoostsDbStamp = dbStamp
            if (phrasesOk) {
                lastLoadedUserPhrasesDbStamp = dbStamp
                lastLoadedUserPhrasesFingerprint = phraseFp
            }
            userDbMounted = true
            flushPendingBoostsAsync()
            mainHandler.post {
                if (screenOffGeneration.get() != genBeforeLoad || isDeviceLockedSafe()) {
                    lastLoadedShortcutsDbMtime = Long.MIN_VALUE
                    lastLoadedBoostsDbStamp = Long.MIN_VALUE
                    lastLoadedUserPhrasesDbStamp = Long.MIN_VALUE
                    lastLoadedUserPhrasesFingerprint = ""
                    return@post
                }
                cachedPersonalShortcuts = typingShortcuts
                cachedVoicePunctRules = voicePunctRules
                if (!isLearningBlocked() && !isPasswordField && !isDeviceLockedSafe()) {
                    eng.setArmorMode(false)
                }
            }
        }
    }

    private fun persistLearnedEventIfAny() {
        val events = engine?.popAllLearnedEvents().orEmpty()
        if (events.isEmpty()) return
        if (isLearningBlocked() || isPasswordField || !isUserUnlockedSafe() || isDeviceLockedSafe()) return
        val shouldFlushNow: Boolean
        synchronized(pendingBoostLock) {
            pendingBoosts.addAll(events)
            shouldFlushNow = pendingBoosts.size >= 8
        }
        if (shouldFlushNow) {
            mainHandler.removeCallbacks(boostFlushRunnable)
            flushPendingBoostsAsync()
        } else {
            mainHandler.removeCallbacks(boostFlushRunnable)
            mainHandler.postDelayed(boostFlushRunnable, 12_000L)
        }
    }

    private fun flushPendingBoostsAsync() {
        if (!isUserUnlockedSafe() || isDeviceLockedSafe()) return
        val batch: List<Triple<String, String, String>>
        synchronized(pendingBoostLock) {
            if (pendingBoosts.isEmpty()) return
            batch = ArrayList(pendingBoosts)
            pendingBoosts.clear()
        }
        dbExecutor.execute {
            val beforeStamp = EncryptedUserDb.dbLastModified(this)
            EncryptedUserDb.recordBoostBatch(this, batch)
            // Only advance our own DB stamp when we were already synced before this write, so
            // external Settings edits still reload while self-writes skip redundant lock storms.
            if (beforeStamp == lastLoadedBoostsDbStamp && synchronized(pendingBoostLock) { pendingBoosts.isEmpty() }) {
                val afterStamp = EncryptedUserDb.dbLastModified(this)
                if (afterStamp > 0L) lastLoadedBoostsDbStamp = afterStamp
            }
        }
    }

    /** Releases idle :offline_ai process bindings so Android can reclaim ~150-300 MB ONNX/MLKit RAM when unused. */
    private fun unbindIdleOfflineServices() {
        if (::voiceController.isInitialized) {
            voiceController.unbindIfIdle()
        }
        if (hwBound && !handwritingOpen) {
            unbindHandwritingService(releaseRemote = true)
        }
        if (txBound && !translateModeActive) {
            unbindTranslateService(releaseRemote = true)
        }
    }

    private fun matchPersonalShortcuts(
        rawCandidate: String,
        composingText: String,
        firstCandidate: String = "",
    ): List<String> {
        if (isLearningBlocked() || isPasswordField || cachedPersonalShortcuts.isEmpty()) return emptyList()
        val key1 = rawCandidate.trim().lowercase()
        val key2 = composingText.trim().lowercase()
        val key3 = firstCandidate.trim().lowercase()
        if (key1.isEmpty() && key2.isEmpty() && key3.isEmpty()) return emptyList()
        val activeLangGroup = when {
            mode == KeyboardMode.EXT_LANG -> -1
            mode == KeyboardMode.QWERTY_EN -> EncryptedUserDb.GROUP_EN
            simplifiedMode -> EncryptedUserDb.GROUP_ZH_CN
            else -> EncryptedUserDb.GROUP_ZH_TW
        }
        val out = ArrayList<String>(2)
        for (sc in cachedPersonalShortcuts) {
            if (sc.group != EncryptedUserDb.GROUP_ALL && sc.group != activeLangGroup) continue
            val matched = (key1.isNotEmpty() && sc.trigger == key1) ||
                (key2.isNotEmpty() && sc.trigger == key2) ||
                (key3.isNotEmpty() && sc.trigger == key3)
            if (matched) {
                if (!out.contains(sc.expansion)) {
                    out.add(sc.expansion)
                    if (out.size >= 3) break
                }
            }
        }
        return out
    }

    override fun onCreateInputView(): View {
        // Guard against Android/HyperOS re-invoking onCreateInputView() on config/theme/window rebuilds:
        // release old view-bound audio/haptic handles and clear detached chip caches so the new
        // bopomofoPillContainer always receives attached TextView chips (never rendering an empty 12x5dp pill).
        if (::keyboardView.isInitialized) {
            keyboardView.releaseResources()
        }
        if (::perfHud.isInitialized) {
            perfHud.setHudActive(false)
        }
        mainHandler.removeCallbacks(bopomofoPillAlertResetRunnable)
        bopomofoPillShakeAnimator?.cancel()
        bopomofoPillShakeAnimator = null
        bopomofoPillAlertActive = false
        bopomofoChips.clear()
        lastBopomofoRenderKey = ""
        lastBopomofoChipCount = 0
        lastAppliedPalette = null
        lastAppliedVoiceCapsuleColor = -1
        lastSurfaceIsFloating = null
        lastSurfacePalette = null
        lastWindowIsFloating = null

        imeWindowRoot = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            filterTouchesWhenObscured = true
            if (Build.VERSION.SDK_INT >= 34) {
                setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
            }
        }
        fullScreenInkCanvas = HandwritingPadView.InkCanvasView(this).apply {
            setTransparentOverlayMode(true)
            bottomStripTopProvider = {
                if (::imeStack.isInitialized && ::rootContainer.isInitialized) {
                    rootContainerTopInWindow()
                } else {
                    height
                }
            }
            visibility = View.GONE
            onAnyTouchDown = {
                mainHandler.removeCallbacks(hwAutoCommitWatchdog)
                hwPendingAutoCommit = false
            }
            onStrokeBegan = {
                mainHandler.removeCallbacks(hwAutoCommitWatchdog)
                hwPendingAutoCommit = false
                if (!hasHandwritingComposing && hwLastAutoCommittedLen > 0) {
                    hwLastAutoCommittedLen = 0
                    showingHandwritingCandidates = false
                }
                hwCurrentCharPreContext = if (isLearningBlocked()) {
                    ""
                } else {
                    currentInputConnection?.getTextBeforeCursor(16, 0)?.toString().orEmpty()
                }
            }
            onTriggerRecognize = { xs, ys, ts, lens, w, h ->
                dispatchHandwritingRecognition(xs, ys, ts, lens, w, h)
            }
            onTriggerAutoCommit = { handleHandwritingAutoCommitTimeout() }
            onAdaptiveMsChanged = { adaptedMs -> handleHandwritingAdaptiveLearned(adaptedMs) }
        }

        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#15171C"))
        }

        perfHud = PerfHudView(this).apply {
            pixelSnapshotProvider = { buildPixelHudSnapshot() }
        }

        topToolbar = TopToolbarView(this).apply {
            onNoticeChanged = { syncChromeVisibility() }
            listener = object : TopToolbarView.Listener {
                override fun onToggleTradSimp() = toggleTradSimp()
                override fun onToggleIncognito() = toggleIncognitoMode()
                override fun onVoiceButtonClick() = toggleOfflineVoice()
                override fun onClipboardToggleClick() = toggleClipboardPanel()
                override fun onTranslateToggleClick() = toggleTranslateMode()
                override fun onOneHandedToggleClick() = toggleOneHandedModeFromKeyboard()
                override fun onFloatingToggleClick() = toggleFloatingModeFromKeyboard()
                override fun onQuickPasteClick() = pasteQuickPill()
                override fun onUndoSwipeDelete() = undoLastSwipeDelete()
                override fun onCursorArrowStep(deltaX: Int) = handleCursorMove(deltaX, 0)
                override fun onOpenSettingsClick() = openSettingsFromKeyboard()
            }
        }

        translateBar = TranslateBarView(this).apply {
            listener = object : TranslateBarView.Listener {
                override fun onCloseTranslate() = closeTranslateMode(commitPending = true)
                override fun onLanguagesChanged(sourceCode: String, targetCode: String) {
                    lastMissingTranslateLangs = emptyList()
                    prefs = prefs.copy(translateSourceLang = sourceCode, translateTargetLang = targetCode)
                    ioExecutor.execute {
                        KeyboardWanderPrefs.updateAtomic(this@KeyboardWanderImeService) { cur ->
                            cur.copy(translateSourceLang = sourceCode, translateTargetLang = targetCode)
                        }
                    }
                    checkTranslatePairAndRefresh()
                }
                override fun onClearSourceText() = clearTranslateSourceBuffer()
                override fun onGoDownloadModelsClick() {
                    val missing = lastMissingTranslateLangs
                    closeTranslateMode(commitPending = true)
                    openSettingsFromKeyboard(scrollToTranslate = true, missingTranslateLangs = missing)
                }
            }
        }

        voiceBar = VoiceBarView(this).apply {
            listener = object : VoiceBarView.Listener {
                override fun onCloseVoiceBar() = closeVoiceBarAndKill()
                override fun onToggleLanguageClick() = toggleTradSimp()
                override fun onSwitchEngineClick() = toggleVoiceEngineSwitchPanel()
                override fun onOpenSettingsClick() = openSettingsFromKeyboard(scrollToVoice = true)
                override fun onMicCircleClick() = toggleOfflineVoice()
            }
        }

        topHeaderStack = FrameLayout(this).apply {
            addView(
                topToolbar,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
            addView(
                voiceBar,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
        }

        candidateBar = CandidateBarView(this).apply {
            ghostOverlayHost = imeWindowRoot
            onContentChanged = {
                applyCandidateBarSizing()
                syncChromeVisibility()
            }
            listener = object : CandidateBarView.Listener {
                override fun onCandidateClick(index: Int): Boolean {
                    val consumed = handleCandidateSelected(index)
                    if (consumed) {
                        keyboardView.triggerKeyTapFeedback()
                    }
                    return consumed
                }
                override fun onCandidateLongClick(index: Int, phrase: String): Boolean {
                    val handled = handleCandidateToggleLearn(phrase)
                    if (handled) {
                        keyboardView.triggerLongPressFeedback()
                    }
                    return handled
                }
                override fun onConfirmClearAll() {
                    if (currentInputConnection != null) {
                        keyboardView.triggerKeyTapFeedback()
                    }
                    performClearAllText()
                }
                override fun onCancelClearAll() {
                    keyboardView.triggerKeyTapFeedback()
                    topToolbar.showStatus(null)
                }
            }
        }

        keyboardView = KeyboardCanvasView(this).apply {
            devTouchTelemetryListener = object : KeyboardCanvasView.DevTouchTelemetryListener {
                override fun onDevLayoutSnapshot(snapshot: DevTouchLabContract.LayoutSnapshot) {
                    val file = activeDevLabFile ?: return
                    val line = DevTouchLabContract.encodeLayoutLine(snapshot)
                    ioExecutor.execute { DevTouchLabContract.appendLineCapped(file, line) }
                }

                override fun onDevKeyTapEvent(record: DevTouchLabContract.TouchEventRecord) {
                    val file = activeDevLabFile ?: return
                    val line = DevTouchLabContract.encodeEventLine(record)
                    ioExecutor.execute { DevTouchLabContract.appendLineCapped(file, line) }
                }
            }
            listener = object : KeyboardCanvasView.Listener {
                override fun onKeyTap(key: KeySpec, normX: Float, normY: Float, tsMs: Long) =
                    handleKeyTap(key, normX, normY, tsMs)

                override fun onGroupZhuyinPick(key: KeySpec, symbolIndex: Int, wasDragged: Boolean) =
                    handleGroupZhuyinPick(key, symbolIndex, wasDragged)

                override fun onSecondarySymbol(literal: String) {
                    val singleCp = if (literal.isNotEmpty() && literal.codePointCount(0, literal.length) == 1) {
                        literal.codePointAt(0)
                    } else {
                        -1
                    }
                    val isExtComposerChar = mode == KeyboardMode.EXT_LANG && singleCp >= 0 && run {
                        val bridge = ensureExtModeBridge()
                        if (bridge.activeLangId != activeExtLangId && activeExtLangId.isNotEmpty()) {
                            bridge.selectLanguage(activeExtLangId)
                        }
                        bridge.handlesSecondaryCodePoint(singleCp)
                    }
                    val isAlphaOrExtChar =
                        ((mode == KeyboardMode.QWERTY_EN || mode == KeyboardMode.QWERTY_PASSWORD) &&
                            literal.length == 1 &&
                            (literal[0] in 'A'..'Z' || literal[0] in 'a'..'z')) ||
                        isExtComposerChar
                    if (isAlphaOrExtChar) {
                        handleKeyTap(
                            KeySpec(
                                label = literal,
                                code = if (singleCp >= 0) singleCp else literal[0].code,
                                action = KeyAction.CHAR,
                            ),
                            0f,
                            0f,
                            SystemClock.elapsedRealtime(),
                        )
                        return
                    }
                    markTypedInSession()
                    if (candidateBar.isClearAllConfirmShowing()) {
                        candidateBar.showClearAllConfirm(false)
                    }
                    topToolbar.showUndoChip(false)
                    topToolbar.showStatus(null)
                    interruptVoicePartialIfNeeded()
                    commitActiveComposingIfAny()
                    if (translateModeActive) {
                        appendToTranslateSource(literal, immediate = true)
                        return
                    }
                    if (literal == "@") typedAtInCurrentField = true
                    val ic = currentInputConnection
                    if (ic != null && tryHandleSecretUnlockKey(literal, ic)) {
                        return
                    }
                    if (mode == KeyboardMode.EXT_LANG) {
                        ensureExtModeBridge().onLiteral(literal)
                        return
                    }
                    ic?.commitText(literal, 1)
                    recordLocalCommittedTail(literal)
                    if (!tryRefreshEmailSuggestions("")) {
                        clearEmailSuggestionsAndBar()
                    }
                }

                override fun onLongPressAction(action: KeyAction) {
                    when (action) {
                        KeyAction.OPEN_SETTINGS -> openSettingsFromKeyboard()
                        KeyAction.START_VOICE -> toggleOfflineVoice()
                        KeyAction.TOGGLE_HANDWRITING -> toggleHandwritingPad()
                        KeyAction.TOGGLE_CLIPBOARD -> toggleClipboardPanel(fromQuickFlick = true)
                        KeyAction.TOGGLE_TRANSLATE -> toggleTranslateMode()
                        KeyAction.TOGGLE_TRAD_SIMP -> toggleTradSimp()
                        KeyAction.TOGGLE_INCOGNITO -> toggleIncognitoMode()
                        KeyAction.OPEN_RESIZE_OVERLAY -> openResizeOverlay()
                        KeyAction.CYCLE_ZH_MODE -> cycleChineseInputMode()
                        KeyAction.TOGGLE_EMOJI -> toggleEmojiPanel()
                        KeyAction.CYCLE_STYLE_PROFILE -> cycleStyleProfile()
                        KeyAction.TOGGLE_ONE_HANDED -> toggleOneHandedModeFromKeyboard()
                        KeyAction.TOGGLE_FLOATING_MODE -> toggleFloatingModeFromKeyboard()
                        KeyAction.OPEN_LANG_PICKER -> toggleExtLangPicker()
                        KeyAction.CAPS_LOCK_TOGGLE -> {
                            shiftState = if (shiftState == ShiftState.CAPS_LOCK) {
                                ShiftState.OFF
                            } else {
                                ShiftState.CAPS_LOCK
                            }
                            syncKeyboardLayout()
                        }
                        else -> {}
                    }
                }

                override fun onLangPickerLongPressOpen() {
                    showExtLangPicker()
                }

                override fun onQuickLangCapsulePick(langId: String) {
                    closeExtLangPicker()
                    switchToQuickLangId(langId)
                }

                override fun onEnterLongPress() = insertDirectNewline()

                override fun onCursorMove(deltaX: Int, deltaY: Int) =
                    handleCursorMove(deltaX, deltaY)

                override fun onTrackpadModeChanged(active: Boolean) {
                    if (active) commitActiveComposingIfAny()
                    candidateBar.setTrackpadMode(active)
                }

                override fun onBackspaceSwipePreview(wordSteps: Int) =
                    handleBackspaceSwipePreview(wordSteps)

                override fun onBackspaceSwipeCommit() = handleBackspaceSwipeCommit()
                override fun onBackspaceSwipeCancel() = handleBackspaceSwipeCancel()
                override fun onBackspaceClearAllCountdown(secondsRemaining: Int) {
                    if (secondsRemaining > 0) {
                        topToolbar.showStatus(
                            AppI18n.tf(
                                "kb.status.clear_all_countdown",
                                "長按刪除 {sec} 秒後詢問全文清空",
                                "sec" to secondsRemaining,
                            ),
                        )
                    } else {
                        topToolbar.showStatus(null)
                    }
                }

                override fun onBackspaceClearAllPrompt() {
                    topToolbar.showStatus(null)
                    candidateBar.showClearAllConfirm(true)
                }

                override fun onGlideGesture(normXs: FloatArray, normYs: FloatArray) =
                    handleGlideGesture(normXs, normYs)
            }
        }

        emojiPanel = EmojiKaomojiPanelView(this).apply {
            visibility = View.GONE
            onInsertText = { text ->
                markTypedInSession()
                commitActiveComposingIfAny()
                flushTypingAutoLearn()
                clearGlideAlternatives()
                if (translateModeActive) {
                    appendToTranslateSource(text, immediate = true)
                } else {
                    currentInputConnection?.commitText(text, 1)
                }
                recordRecentEmojiIfAllowed(text)
            }
            onBackspace = {
                dropTypingAutoLearnBuffer()
                val ic = currentInputConnection
                if (ic != null) {
                    val sel = ic.getSelectedText(0)
                    if (!sel.isNullOrEmpty()) {
                        ic.commitText("", 1)
                    } else {
                        ic.deleteSurroundingTextInCodePoints(1, 0)
                    }
                }
            }
            onClosePanel = { closeEmojiPanel() }
        }

        clipboardPanel = ClipboardPanelView(this).apply {
            visibility = View.GONE
            listener = object : ClipboardPanelView.Listener {
                override fun onPasteItem(text: String) {
                    commitActiveComposingIfAny()
                    flushTypingAutoLearn()
                    clearEmailSuggestionsAndBar()
                    if (translateModeActive) {
                        appendToTranslateSource(text, immediate = true)
                    } else {
                        currentInputConnection?.commitText(text, 1)
                    }
                    closeClipboardPanel()
                }

                override fun onTogglePin(text: String, currentlyPinned: Boolean) {
                    if (armorActive || isPasswordField || isDeviceLockedSafe() || !isUserUnlockedSafe()) return
                    ioExecutor.execute {
                        val updated = if (currentlyPinned) {
                            PinnedClipboardStore.unpinItem(this@KeyboardWanderImeService, text)
                        } else {
                            PinnedClipboardStore.pinItem(this@KeyboardWanderImeService, text)
                        }
                        mainHandler.post {
                            cachedPinnedClips = updated
                            refreshClipboardUi()
                        }
                    }
                }

                override fun onDeleteItem(entry: ArmoredClipboardManager.ClipEntry) {
                    if (entry.isPinned) {
                        ioExecutor.execute {
                            val updated = PinnedClipboardStore.unpinItem(this@KeyboardWanderImeService, entry.text)
                            mainHandler.post {
                                cachedPinnedClips = updated
                                refreshClipboardUi()
                            }
                        }
                    } else {
                        clipboardMgr.deleteEntry(entry.id)
                    }
                }

                override fun onClearEphemeralAll() {
                    clipboardMgr.clearAll(clearSystemAndSuppress = true)
                }

                override fun onManagePinnedInSettings() {
                    closeClipboardPanel()
                    openSettingsFromKeyboard(scrollToClipboard = true)
                }

                override fun onClosePanel() = closeClipboardPanel()
            }
        }

        handwritingPad = HandwritingPadView(this).apply {
            listener = object : HandwritingPadView.Listener {
                override fun onAnyStrokeDown() {
                    mainHandler.removeCallbacks(hwAutoCommitWatchdog)
                    hwPendingAutoCommit = false
                }

                override fun onStrokeStarted() {
                    mainHandler.removeCallbacks(hwAutoCommitWatchdog)
                    hwPendingAutoCommit = false
                    // Starting a new character closes the previous auto-committed replacement window
                    if (!hasHandwritingComposing && hwLastAutoCommittedLen > 0) {
                        hwLastAutoCommittedLen = 0
                        showingHandwritingCandidates = false
                    }
                    // Capture clean committed pre-context ONCE per character so live per-stroke
                    // composing guesses (e.g. 丨 -> 冂 -> 日) never pollute ML Kit's preContext!
                    hwCurrentCharPreContext = if (isLearningBlocked()) {
                        ""
                    } else {
                        currentInputConnection?.getTextBeforeCursor(16, 0)?.toString().orEmpty()
                    }
                }

                override fun onRecognizeStrokes(
                    xs: FloatArray,
                    ys: FloatArray,
                    ts: LongArray,
                    strokeLens: IntArray,
                    canvasWidth: Int,
                    canvasHeight: Int,
                ) = dispatchHandwritingRecognition(xs, ys, ts, strokeLens, canvasWidth, canvasHeight)

                override fun onAutoCommitTimeout() = handleHandwritingAutoCommitTimeout()

                override fun onAdaptiveCommitMsLearned(newAutoCommitMs: Int) =
                    handleHandwritingAdaptiveLearned(newAutoCommitMs)

                override fun onCanvasCleared() {
                    mainHandler.removeCallbacks(hwAutoCommitWatchdog)
                    hwPendingAutoCommit = false
                    hwCharStartReqId = hwReqIdGen.incrementAndGet()
                    if (hasHandwritingComposing) {
                        if (!translateModeActive) {
                            currentInputConnection?.setComposingText("", 1)
                        }
                        hasHandwritingComposing = false
                    }
                    hwLastAutoCommittedLen = 0
                    showingHandwritingCandidates = false
                    currentHandwritingCandidates = emptyList()
                    currentHandwritingReadings = emptyList()
                    candidateBar.setCandidates(emptyList())
                }

                override fun onQuickPunctuation(literal: String) {
                    commitHandwritingPreviewIfAny()
                    if (translateModeActive) {
                        appendToTranslateSource(literal, immediate = true)
                    } else {
                        currentInputConnection?.commitText(literal, 1)
                        refreshNextWordPredictions(literal)
                    }
                }

                override fun onSpaceClick(hasStrokes: Boolean) {
                    val activeStrokes = hasStrokes || fullScreenInkCanvas.hasStrokes()
                    if (activeStrokes && showingHandwritingCandidates && currentHandwritingCandidates.isNotEmpty()) {
                        commitHandwritingCandidate(currentHandwritingCandidates[0])
                    } else {
                        commitHandwritingPreviewIfAny()
                        if (translateModeActive) {
                            appendToTranslateSource(" ", immediate = false)
                        } else {
                            currentInputConnection?.commitText(" ", 1)
                        }
                    }
                }

                override fun onBackspaceClick(hadStrokes: Boolean) {
                    if (hadStrokes) return
                    if (fullScreenInkCanvas.hasStrokes()) {
                        fullScreenInkCanvas.clearStrokes()
                        mainHandler.removeCallbacks(hwAutoCommitWatchdog)
                        hwPendingAutoCommit = false
                        hwCharStartReqId = hwReqIdGen.incrementAndGet()
                        if (hasHandwritingComposing) {
                            if (!translateModeActive) {
                                currentInputConnection?.setComposingText("", 1)
                            }
                            hasHandwritingComposing = false
                        }
                        candidateBar.setCandidates(emptyList())
                        return
                    }
                    hwLastAutoCommittedLen = 0
                    showingHandwritingCandidates = false
                    if (translateModeActive && translateSourceBuf.isNotEmpty()) {
                        val cp = Character.codePointBefore(translateSourceBuf, translateSourceBuf.length)
                        translateSourceBuf.delete(
                            translateSourceBuf.length - Character.charCount(cp),
                            translateSourceBuf.length,
                        )
                        scheduleLiveTranslate(immediate = false)
                        return
                    }
                    val ic = currentInputConnection ?: return
                    val sel = ic.getSelectedText(0)
                    if (!sel.isNullOrEmpty()) {
                        ic.commitText("", 1)
                    } else {
                        ic.deleteSurroundingTextInCodePoints(1, 0)
                    }
                }

                override fun onEnterActionClick(hasStrokes: Boolean) {
                    val activeStrokes = hasStrokes || fullScreenInkCanvas.hasStrokes()
                    if (activeStrokes && showingHandwritingCandidates && currentHandwritingCandidates.isNotEmpty()) {
                        commitHandwritingCandidate(currentHandwritingCandidates[0])
                        return
                    }
                    commitHandwritingPreviewIfAny()
                    val ic = currentInputConnection ?: return
                    if (translateModeActive && translateSourceBuf.isNotEmpty()) {
                        commitTranslateBufferOnEnter(ic)
                        if (enterIsNewlineMode) {
                            ic.commitText("\n", 1)
                        }
                        return
                    }
                    if (enterIsNewlineMode) {
                        ic.commitText("\n", 1)
                    } else if (appImeAction != EditorInfo.IME_ACTION_NONE &&
                        appImeAction != EditorInfo.IME_ACTION_UNSPECIFIED
                    ) {
                        ic.performEditorAction(appImeAction)
                    } else {
                        ic.commitText("\n", 1)
                    }
                }

                override fun onReturnKeyboardClick() = closeHandwritingPad()

                override fun onOpenSymbolsClick() {
                    closeHandwritingPad()
                    mode = KeyboardMode.SYMBOLS_123
                    syncKeyboardLayout()
                }

                override fun onStartVoiceClick() {
                    closeHandwritingPad()
                    toggleOfflineVoice()
                }

                override fun onOpenHandwritingDownloadClick() {
                    closeHandwritingPad()
                    openSettingsFromKeyboard(scrollToHandwriting = true)
                }

                override fun onToggleFullScreenClick(enabled: Boolean) {
                    setFullScreenHandwriting(enabled)
                }
            }
        }

        voicePromptPanel = VoiceModelPromptPanelView(this).apply {
            visibility = View.GONE
            listener = object : VoiceModelPromptPanelView.Listener {
                override fun onGoDownloadClick() {
                    closeVoiceModelPromptPanel()
                    openSettingsFromKeyboard(scrollToVoice = true)
                }

                override fun onSwitchAlternateOfflineClick(engineMode: Int) {
                    closeVoiceModelPromptPanel()
                    confirmSwitchVoiceEngineFromIme(engineMode)
                }

                override fun onSwitchGoogleVoiceClick() {
                    closeVoiceModelPromptPanel()
                    if (!SystemVoiceImeHelper.isSpeechServiceReady(this@KeyboardWanderImeService)) {
                        topToolbar.showStatus(AppI18n.t("voice.status.google_not_detected", "此裝置未偵測到系統／Google 語音辨識服務"), autoDismissMs = 3000L)
                        return
                    }
                    confirmSwitchVoiceEngineFromIme(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM)
                }

                override fun onDismissClick() {
                    closeVoiceModelPromptPanel()
                }
            }
        }

        voiceEngineSwitchPanel = VoiceEngineSwitchPanelView(this).apply {
            visibility = View.GONE
            listener = object : VoiceEngineSwitchPanelView.Listener {
                override fun onConfirmEngine(mode: Int) {
                    closeVoiceEngineSwitchPanel()
                    confirmSwitchVoiceEngineFromIme(mode)
                }

                override fun onGoDownloadEngine() {
                    closeVoiceEngineSwitchPanel()
                    openSettingsFromKeyboard(scrollToVoice = true)
                }

                override fun onDismissSwitchPanel() {
                    closeVoiceEngineSwitchPanel()
                }

                override fun onToggleSpokenPunctuation(enabled: Boolean) {
                    setVoiceSpokenPunctuationEnabledFromIme(enabled, dismissPrompt = true)
                }

                override fun onOpenSpokenPunctuationSettings() {
                    closeVoiceEngineSwitchPanel()
                    openSettingsFromKeyboard(scrollToVoicePunct = true)
                }
            }
        }

        val dPrompt = resources.displayMetrics.density
        voicePunctPromptText = TextView(this).apply {
            text = AppI18n.t("voice.punct_prompt.text", "開啟「口說標點」？唸逗號／句號／換行自動轉符號")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        voicePunctEnableBtn = TextView(this).apply {
            text = AppI18n.t("voice.punct_prompt.enable", "開啟")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding((9f * dPrompt).toInt(), (4f * dPrompt).toInt(), (9f * dPrompt).toInt(), (4f * dPrompt).toInt())
            background = GradientDrawable().apply { cornerRadius = 999f * dPrompt }
            setOnClickListener {
                when (activeVoicePromptMode) {
                    VoicePromptMode.SPOKEN_PUNCT ->
                        setVoiceSpokenPunctuationEnabledFromIme(enabled = true, dismissPrompt = true)
                    VoicePromptMode.NONE -> Unit
                }
            }
        }
        voicePunctDismissBtn = TextView(this).apply {
            text = AppI18n.t("voice.punct_prompt.dismiss", "暫不")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding((8f * dPrompt).toInt(), (4f * dPrompt).toInt(), (8f * dPrompt).toInt(), (4f * dPrompt).toInt())
            background = GradientDrawable().apply { cornerRadius = 999f * dPrompt }
            setOnClickListener {
                when (activeVoicePromptMode) {
                    VoicePromptMode.SPOKEN_PUNCT ->
                        setVoiceSpokenPunctuationEnabledFromIme(enabled = false, dismissPrompt = true)
                    VoicePromptMode.NONE -> Unit
                }
            }
        }
        voicePunctCustomBtn = TextView(this).apply {
            text = AppI18n.t("voice.punct_prompt.custom", "自訂")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding((8f * dPrompt).toInt(), (4f * dPrompt).toInt(), (8f * dPrompt).toInt(), (4f * dPrompt).toInt())
            background = GradientDrawable().apply { cornerRadius = 999f * dPrompt }
            setOnClickListener {
                openSettingsFromKeyboard(scrollToVoicePunct = true)
            }
        }
        voicePunctPromptStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding((10f * dPrompt).toInt(), (5f * dPrompt).toInt(), (8f * dPrompt).toInt(), (5f * dPrompt).toInt())
            addView(voicePunctPromptText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (6f * dPrompt).toInt()
            })
            addView(voicePunctEnableBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = (4f * dPrompt).toInt()
            })
            addView(voicePunctDismissBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = (4f * dPrompt).toInt()
            })
            addView(voicePunctCustomBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }

        val resizePadX = (10f * resources.displayMetrics.density).toInt()
        val resizePadY = (4f * resources.displayMetrics.density).toInt()
        resizeReadoutPill = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(resizePadX, resizePadY, resizePadX, resizePadY)
            background = GradientDrawable().apply { cornerRadius = 999f * resources.displayMetrics.density }
        }
        resizeReadoutBar = FrameLayout(this).apply {
            visibility = View.GONE
            setPadding(0, resizePadY, 0, resizePadY)
            addView(
                resizeReadoutPill,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER,
                ),
            )
        }

        resizeOverlay = KeyboardResizeOverlayView(this).apply {
            visibility = View.GONE
            listener = object : KeyboardResizeOverlayView.Listener {
                override fun onLiveResizeChanged(
                    heightPercent: Int,
                    bottomOffsetDp: Int,
                    sideMarginLeftDp: Int,
                    sideMarginRightDp: Int,
                ) {
                    prefs = prefs.copy(
                        heightPercent = heightPercent,
                        bottomOffsetDp = bottomOffsetDp,
                        sideMarginLeftDp = sideMarginLeftDp,
                        sideMarginRightDp = sideMarginRightDp,
                    )
                    updateResizeReadoutText()
                    keyboardView.applyPrefs(prefs)
                    applySideMargins()
                    applyBottomSpacerHeight()
                    syncBodyPanelHeights(keyboardView.desiredHeightPx())
                }

                override fun onResizeReset() {
                    prefs = prefs.copy(
                        heightPercent = 100,
                        bottomOffsetDp = KeyboardWanderPrefs.DEFAULT_BOTTOM_OFFSET_DP,
                        sideMarginLeftDp = 0,
                        sideMarginRightDp = 0,
                    )
                    updateResizeReadoutText()
                    keyboardView.applyPrefs(prefs)
                    applySideMargins()
                    applyBottomSpacerHeight()
                    syncBodyPanelHeights(keyboardView.desiredHeightPx())
                }

                override fun onResizeConfirm(
                    heightPercent: Int,
                    bottomOffsetDp: Int,
                    sideMarginLeftDp: Int,
                    sideMarginRightDp: Int,
                ) {
                    prefs = prefs.copy(
                        heightPercent = heightPercent,
                        bottomOffsetDp = bottomOffsetDp,
                        sideMarginLeftDp = sideMarginLeftDp,
                        sideMarginRightDp = sideMarginRightDp,
                    )
                    keyboardView.applyPrefs(prefs)
                    applySideMargins()
                    applyBottomSpacerHeight()
                    syncBodyPanelHeights(keyboardView.desiredHeightPx())
                    ioExecutor.execute {
                        KeyboardWanderPrefs.updateAtomic(this@KeyboardWanderImeService) { cur ->
                            cur.copy(
                                heightPercent = heightPercent,
                                bottomOffsetDp = bottomOffsetDp,
                                sideMarginLeftDp = sideMarginLeftDp,
                                sideMarginRightDp = sideMarginRightDp,
                            )
                        }
                    }
                    closeResizeOverlay()
                }
            }
        }

        val initialPanelH = resolveBodyPanelHeightPx()
        bodyStack = FrameLayout(this).apply {
            addView(
                keyboardView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
            addView(
                clipboardPanel,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    initialPanelH,
                ),
            )
            addView(
                emojiPanel,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    initialPanelH,
                ),
            )
            addView(
                handwritingPad,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    initialPanelH,
                ),
            )
            addView(
                voicePromptPanel,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    initialPanelH,
                ),
            )
            addView(
                voiceEngineSwitchPanel,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    initialPanelH,
                ),
            )
            addView(
                resizeOverlay,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    initialPanelH,
                ),
            )
        }
        keyboardView.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            val newH = bottom - top
            if (newH > 0 && newH != (oldBottom - oldTop)) {
                syncBodyPanelHeights(newH)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val exclusionPx = (28f * resources.displayMetrics.density).toInt()
            bodyStack.addOnLayoutChangeListener { v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                val w = right - left
                val h = bottom - top
                val oldW = oldRight - oldLeft
                val oldH = oldBottom - oldTop
                if (w > 0 && h > 0 && (w != oldW || h != oldH)) {
                    v.systemGestureExclusionRects = listOf(
                        Rect(0, 0, exclusionPx, h),
                        Rect((w - exclusionPx).coerceAtLeast(0), 0, w, h),
                    )
                }
            }
        }

        compactVoiceStrip = CompactVoiceStripView(this).apply {
            listener = object : CompactVoiceStripView.Listener {
                override fun onExpandKeyboardClick() {
                    if (::voiceController.isInitialized &&
                        !voiceController.isActiveListeningOrTranscribing &&
                        voiceController.state != VoiceContract.STATE_LOADING
                    ) {
                        voiceController.killSession("expand_keyboard_from_paused")
                        if (::voiceBar.isInitialized && voiceBar.visibility == View.VISIBLE) {
                            updateVoiceBarState(VoiceContract.STATE_IDLE)
                        }
                        return
                    }
                    voiceTempShowKeyboard = true
                    applyVoiceLayoutMode(voiceOpen = true)
                }

                override fun onQuickLiteralClick(literal: String) {
                    interruptVoicePartialIfNeeded()
                    commitActiveComposingIfAny()
                    currentInputConnection?.commitText(literal, 1)
                }

                override fun onQuickSpaceClick() {
                    interruptVoicePartialIfNeeded()
                    commitActiveComposingIfAny()
                    currentInputConnection?.commitText(" ", 1)
                }

                override fun onQuickNewlineClick() {
                    interruptVoicePartialIfNeeded()
                    insertDirectNewline()
                }

                override fun onQuickBackspaceStep() {
                    interruptVoicePartialIfNeeded()
                    val ic = currentInputConnection ?: return
                    val sel = ic.getSelectedText(0)
                    if (!sel.isNullOrEmpty()) {
                        ic.commitText("", 1)
                    } else {
                        ic.deleteSurroundingTextInCodePoints(1, 0)
                    }
                }

                override fun onQuickEnterActionClick() {
                    interruptVoicePartialIfNeeded()
                    val ic = currentInputConnection ?: return
                    commitActiveComposingIfAny()
                    maybeRecordEmailBeforeCursor()
                    if (enterIsNewlineMode) {
                        ic.commitText("\n", 1)
                    } else if (appImeAction != EditorInfo.IME_ACTION_NONE &&
                        appImeAction != EditorInfo.IME_ACTION_UNSPECIFIED
                    ) {
                        ic.performEditorAction(appImeAction)
                    } else {
                        ic.commitText("\n", 1)
                    }
                }
            }
        }

        // Clean black bottom spacer that keeps Row 5 safely above HyperOS system v / globe buttons
        bottomSpacer = View(this).apply {
            setBackgroundColor(Color.parseColor("#0D0F13"))
        }

        oneHandedRail = OneHandedSideRailView(this).apply {
            visibility = View.GONE
            listener = object : OneHandedSideRailView.Listener {
                override fun onExpandFullWidth() {
                    setOneHandedModeFromKeyboard(KeyboardWanderPrefs.ONE_HANDED_OFF)
                }

                override fun onFlipSide() {
                    val next = if (prefs.oneHandedMode == KeyboardWanderPrefs.ONE_HANDED_LEFT) {
                        KeyboardWanderPrefs.ONE_HANDED_RIGHT
                    } else {
                        KeyboardWanderPrefs.ONE_HANDED_LEFT
                    }
                    setOneHandedModeFromKeyboard(next)
                }

                override fun onOpenResize() {
                    val eff = effectiveLayoutMode()
                    if (eff == KeyboardLayoutModeMath.EffectiveLayoutMode.ONE_HANDED_LEFT ||
                        eff == KeyboardLayoutModeMath.EffectiveLayoutMode.ONE_HANDED_RIGHT
                    ) {
                        setFloatingResizeOpen(!floatingResizeOpen)
                    } else {
                        openResizeOverlay()
                    }
                }
            }
        }

        floatingHandleBar = FloatingDragHandleBarView(this).apply {
            visibility = View.GONE
            listener = object : FloatingDragHandleBarView.Listener {
                override fun onHideKeyboard() {
                    closeFloatingResizeOverlay()
                    requestHideSelf(0)
                }

                override fun onToggleResize() {
                    if (effectiveLayoutMode() != KeyboardLayoutModeMath.EffectiveLayoutMode.FLOATING) return
                    setFloatingResizeOpen(!floatingResizeOpen)
                }

                override fun onDockBottom() {
                    closeFloatingResizeOverlay()
                    toggleFloatingModeFromKeyboard(forceEnable = false)
                }

                override fun onDragDelta(dxPx: Float, dyPx: Float) {
                    if (effectiveLayoutMode() != KeyboardLayoutModeMath.EffectiveLayoutMode.FLOATING) return
                    liveFloatingOffsetXPxF += dxPx
                    liveFloatingOffsetYPxF -= dyPx
                    updateFloatingLayoutPosition(clampOffsets = true)
                    syncFloatingResizeOverlayBounds()
                }

                override fun onDragFinished() {
                    if (effectiveLayoutMode() != KeyboardLayoutModeMath.EffectiveLayoutMode.FLOATING) return
                    persistFloatingOffsets()
                }
            }
        }

        floatingResizeOverlay = FloatingResizeOverlayView(this).apply {
            visibility = View.GONE
            listener = object : FloatingResizeOverlayView.Listener {
                override fun onSizeDragDelta(edge: FloatingResizeOverlayView.Edge, dxPx: Float, dyPx: Float) {
                    val eff = effectiveLayoutMode()
                    val winW = (if (imeWindowRoot.width > 0) imeWindowRoot.width else resources.displayMetrics.widthPixels)
                        .coerceAtLeast(1)
                    val d = resources.displayMetrics.density.coerceAtLeast(0.5f)
                    val availW = (winW - systemCutoutLeftPx - systemCutoutRightPx).coerceAtLeast(1)
                    val refKBH = (260f * d).coerceAtLeast(1f)
                    if (eff == KeyboardLayoutModeMath.EffectiveLayoutMode.ONE_HANDED_LEFT ||
                        eff == KeyboardLayoutModeMath.EffectiveLayoutMode.ONE_HANDED_RIGHT
                    ) {
                        val prevWF = liveOneHandedWidthPctF
                        val prevHF = liveFloatingHeightPctF
                        when (edge) {
                            FloatingResizeOverlayView.Edge.LEFT -> {
                                liveOneHandedWidthPctF = (prevWF - (dxPx / availW) * 100f).coerceIn(
                                    KeyboardWanderPrefs.ONE_HANDED_WIDTH_MIN.toFloat(),
                                    KeyboardWanderPrefs.ONE_HANDED_WIDTH_MAX.toFloat(),
                                )
                            }
                            FloatingResizeOverlayView.Edge.RIGHT -> {
                                liveOneHandedWidthPctF = (prevWF + (dxPx / availW) * 100f).coerceIn(
                                    KeyboardWanderPrefs.ONE_HANDED_WIDTH_MIN.toFloat(),
                                    KeyboardWanderPrefs.ONE_HANDED_WIDTH_MAX.toFloat(),
                                )
                            }
                            FloatingResizeOverlayView.Edge.TOP -> {
                                liveFloatingHeightPctF = (prevHF - (dyPx / refKBH) * 100f).coerceIn(
                                    KeyboardWanderPrefs.HEIGHT_MIN_PERCENT.toFloat(),
                                    KeyboardWanderPrefs.HEIGHT_MAX_PERCENT.toFloat(),
                                )
                            }
                            FloatingResizeOverlayView.Edge.BOTTOM -> Unit
                        }
                        applyOneHandedSizeValues(
                            newWidthPct = kotlin.math.round(liveOneHandedWidthPctF).toInt(),
                            newHeightPct = kotlin.math.round(liveFloatingHeightPctF).toInt(),
                            persist = false,
                            resetFloatAccumulators = false,
                        )
                        return
                    }
                    if (eff != KeyboardLayoutModeMath.EffectiveLayoutMode.FLOATING) return
                    val prevWF = liveFloatingWidthPctF
                    val prevHF = liveFloatingHeightPctF
                    when (edge) {
                        FloatingResizeOverlayView.Edge.LEFT -> {
                            val nextWF = (prevWF - (dxPx / availW) * 100f).coerceIn(
                                KeyboardWanderPrefs.FLOATING_WIDTH_MIN.toFloat(),
                                KeyboardWanderPrefs.FLOATING_WIDTH_MAX.toFloat(),
                            )
                            val actualDx = -((nextWF - prevWF) / 100f) * availW
                            liveFloatingWidthPctF = nextWF
                            liveFloatingOffsetXPxF += actualDx * 0.5f
                        }
                        FloatingResizeOverlayView.Edge.RIGHT -> {
                            val nextWF = (prevWF + (dxPx / availW) * 100f).coerceIn(
                                KeyboardWanderPrefs.FLOATING_WIDTH_MIN.toFloat(),
                                KeyboardWanderPrefs.FLOATING_WIDTH_MAX.toFloat(),
                            )
                            val actualDx = ((nextWF - prevWF) / 100f) * availW
                            liveFloatingWidthPctF = nextWF
                            liveFloatingOffsetXPxF += actualDx * 0.5f
                        }
                        FloatingResizeOverlayView.Edge.TOP -> {
                            liveFloatingHeightPctF = (prevHF - (dyPx / refKBH) * 100f).coerceIn(
                                KeyboardWanderPrefs.HEIGHT_MIN_PERCENT.toFloat(),
                                KeyboardWanderPrefs.HEIGHT_MAX_PERCENT.toFloat(),
                            )
                        }
                        FloatingResizeOverlayView.Edge.BOTTOM -> {
                            val nextHF = (prevHF + (dyPx / refKBH) * 100f).coerceIn(
                                KeyboardWanderPrefs.HEIGHT_MIN_PERCENT.toFloat(),
                                KeyboardWanderPrefs.HEIGHT_MAX_PERCENT.toFloat(),
                            )
                            val actualDy = ((nextHF - prevHF) / 100f) * refKBH
                            liveFloatingHeightPctF = nextHF
                            liveFloatingOffsetYPxF -= actualDy
                        }
                    }
                    applyFloatingSizeValues(
                        newWidthPct = kotlin.math.round(liveFloatingWidthPctF).toInt(),
                        newHeightPct = kotlin.math.round(liveFloatingHeightPctF).toInt(),
                        persist = false,
                        resetFloatAccumulators = false,
                    )
                }

                override fun onSizeDragFinished() {
                    val eff = effectiveLayoutMode()
                    if (eff == KeyboardLayoutModeMath.EffectiveLayoutMode.ONE_HANDED_LEFT ||
                        eff == KeyboardLayoutModeMath.EffectiveLayoutMode.ONE_HANDED_RIGHT
                    ) {
                        applyOneHandedSizeValues(
                            newWidthPct = kotlin.math.round(liveOneHandedWidthPctF).toInt(),
                            newHeightPct = kotlin.math.round(liveFloatingHeightPctF).toInt(),
                            persist = true,
                            resetFloatAccumulators = true,
                        )
                    } else {
                        applyFloatingSizeValues(
                            newWidthPct = kotlin.math.round(liveFloatingWidthPctF).toInt(),
                            newHeightPct = kotlin.math.round(liveFloatingHeightPctF).toInt(),
                            persist = true,
                            resetFloatAccumulators = true,
                        )
                        persistFloatingOffsets()
                    }
                }

                override fun onReset() {
                    val eff = effectiveLayoutMode()
                    if (eff == KeyboardLayoutModeMath.EffectiveLayoutMode.ONE_HANDED_LEFT ||
                        eff == KeyboardLayoutModeMath.EffectiveLayoutMode.ONE_HANDED_RIGHT
                    ) {
                        applyOneHandedSizeValues(
                            newWidthPct = KeyboardWanderPrefs.DEFAULT_ONE_HANDED_WIDTH_PERCENT,
                            newHeightPct = KeyboardWanderPrefs.DEFAULT_HEIGHT_PERCENT,
                            persist = true,
                            resetFloatAccumulators = true,
                        )
                    } else if (eff == KeyboardLayoutModeMath.EffectiveLayoutMode.FLOATING) {
                        applyFloatingSizeValues(
                            newWidthPct = KeyboardWanderPrefs.DEFAULT_FLOATING_WIDTH_PERCENT,
                            newHeightPct = KeyboardWanderPrefs.DEFAULT_HEIGHT_PERCENT,
                            persist = true,
                            resetFloatAccumulators = true,
                        )
                    }
                }

                override fun onDone() {
                    closeFloatingResizeOverlay()
                }
            }
        }

        val headerH = (36f * resources.displayMetrics.density).toInt()
        rootContainer.addView(
            perfHud,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        rootContainer.addView(
            topHeaderStack,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, headerH),
        )
        rootContainer.addView(
            voicePunctPromptStrip,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        extLangPickerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val dp = resources.displayMetrics.density
            setPadding((8f * dp).toInt(), (5f * dp).toInt(), (8f * dp).toInt(), (5f * dp).toInt())
        }.also { picker ->
            val scroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                visibility = View.GONE
                addView(
                    picker,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                    ),
                )
            }
            extLangPickerScroll = scroll
            rootContainer.addView(
                scroll,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        rootContainer.addView(
            translateBar,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        rootContainer.addView(
            candidateBar,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                candidateBar.recommendedHeightPx(),
            ),
        )
        rootContainer.addView(
            resizeReadoutBar,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        rootContainer.addView(
            bodyStack,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        rootContainer.addView(
            compactVoiceStrip,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        rootContainer.addView(
            floatingHandleBar,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        rootContainer.addView(
            bottomSpacer,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0),
        )

        // Floating top-left Bopomofo composing pill anchored ABOVE rootContainer (above toolbar and candidateBar).
        // bopomofoOverlayBar keeps a constant 38dp transparent height so toggling bopomofoPillScroll
        // (VISIBLE <-> INVISIBLE) never resizes the IME Surface or triggers relayoutWindow() jumps.
        // While visible, onComputeInsets() extends visibleTopInsets to imeStack.top (keeping contentTopInsets
        // at kbTop) so Android 15-17 / HyperOS never clip the pill while the app layout stays stable.
        val d = resources.displayMetrics.density
        bopomofoPillContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((6f * d).toInt(), (2.5f * d).toInt(), (6f * d).toInt(), (2.5f * d).toInt())
        }
        bopomofoPillScroll = object : HorizontalScrollView(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val baseW = if (::bopomofoOverlayBar.isInitialized && bopomofoOverlayBar.width > 0) {
                    bopomofoOverlayBar.width - bopomofoOverlayBar.paddingLeft - bopomofoOverlayBar.paddingRight
                } else {
                    resources.displayMetrics.widthPixels
                }
                val lp = layoutParams as? ViewGroup.MarginLayoutParams
                val availW = (baseW - (lp?.marginStart ?: 0) - (lp?.marginEnd ?: 0)).coerceAtLeast(1)
                val dynamicMaxW = SegmentEditUiHelper.computeFloatingBopomofoPillMaxWidthPx(availW)
                val maxSpec = MeasureSpec.makeMeasureSpec(dynamicMaxW, MeasureSpec.AT_MOST)
                super.onMeasure(maxSpec, heightMeasureSpec)
            }
        }.apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            visibility = View.INVISIBLE
            background = GradientDrawable().apply {
                cornerRadius = 8f * d
            }
            addView(
                bopomofoPillContainer,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        for (i in 0 until 6) {
            obtainBopomofoChip(i).visibility = View.GONE
        }
        val readingBarH = (38f * d).toInt()
        floatingToastPill = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            includeFontPadding = false
            setPadding((14f * d).toInt(), (5.5f * d).toInt(), (14f * d).toInt(), (5.5f * d).toInt())
            elevation = 6f * d
            visibility = View.INVISIBLE
            alpha = 0f
            isClickable = false
            isFocusable = false
            background = GradientDrawable().apply {
                cornerRadius = 18f * d
            }
        }
        bopomofoOverlayBar = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            visibility = View.VISIBLE
            addView(
                bopomofoPillScroll,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.START or Gravity.BOTTOM,
                ).apply {
                    bottomMargin = (3f * d).toInt()
                },
            )
            addView(
                floatingToastPill,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM,
                ).apply {
                    bottomMargin = (3f * d).toInt()
                    marginStart = (12f * d).toInt()
                    marginEnd = (12f * d).toInt()
                },
            )
        }
        oneHandedDockRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.TRANSPARENT)
            addView(
                rootContainer,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
            addView(
                oneHandedRail,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.MATCH_PARENT,
                ),
            )
        }
        imeStack = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
            addView(
                bopomofoOverlayBar,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    readingBarH,
                ),
            )
            addView(
                oneHandedDockRow,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
        }

        imeWindowRoot.addView(
            imeStack,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.BOTTOM,
            ),
        )
        imeWindowRoot.addView(
            floatingResizeOverlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START,
            ),
        )
        // Layer 1 ON TOP of rootContainer: when writing full-screen, ink sweeps unclipped above bottom strip!
        imeWindowRoot.addView(
            fullScreenInkCanvas,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )

        rootContainer.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val newW = right - left
            val oldW = oldRight - oldLeft
            val newH = bottom - top
            val oldH = oldBottom - oldTop
            if (newH > 0 && (newH != oldH || newW != oldW || left != oldLeft || top != oldTop)) {
                val eff = effectiveLayoutMode()
                if (eff == KeyboardLayoutModeMath.EffectiveLayoutMode.FLOATING) {
                    if (newH != oldH) {
                        updateFloatingLayoutPosition(clampOffsets = true)
                    }
                    syncFloatingResizeOverlayBounds()
                } else if (eff == KeyboardLayoutModeMath.EffectiveLayoutMode.ONE_HANDED_LEFT ||
                    eff == KeyboardLayoutModeMath.EffectiveLayoutMode.ONE_HANDED_RIGHT
                ) {
                    syncFloatingResizeOverlayBounds()
                }
            }
        }
        imeStack.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val eff = effectiveLayoutMode()
            if ((left != oldLeft || top != oldTop || right != oldRight || bottom != oldBottom) &&
                eff != KeyboardLayoutModeMath.EffectiveLayoutMode.NORMAL
            ) {
                syncFloatingResizeOverlayBounds()
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            floatingHandleBar.addOnLayoutChangeListener { v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                val w = right - left
                val h = bottom - top
                if (w > 0 && h > 0 && (w != oldRight - oldLeft || h != oldBottom - oldTop)) {
                    v.systemGestureExclusionRects = listOf(android.graphics.Rect(0, 0, w, h))
                }
            }
        }
        imeWindowRoot.addOnLayoutChangeListener { v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val w = right - left
            val h = bottom - top
            if (w > 0 && h > 0 && (w != oldRight - oldLeft || h != oldBottom - oldTop)) {
                val eff = effectiveLayoutMode()
                if (eff != KeyboardLayoutModeMath.EffectiveLayoutMode.NORMAL) {
                    v.post { applyLayoutModeChrome(force = false) }
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            imeWindowRoot.setOnApplyWindowInsetsListener { _, insets ->
                val navAndCutout = insets.getInsets(
                    WindowInsets.Type.navigationBars() or WindowInsets.Type.displayCutout(),
                )
                val statusAndCutout = insets.getInsets(
                    WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout(),
                )
                systemCutoutLeftPx = navAndCutout.left
                systemCutoutRightPx = navAndCutout.right
                systemStatusTopPx = statusAndCutout.top
                systemNavBottomPx = insets.getInsets(
                    WindowInsets.Type.navigationBars() or
                        WindowInsets.Type.displayCutout() or
                        WindowInsets.Type.mandatorySystemGestures(),
                ).bottom
                applyLayoutModeChrome(force = false)
                applyBottomSpacerHeight()
                insets
            }
        } else {
            imeWindowRoot.setOnApplyWindowInsetsListener { _, insets ->
                val cutout = insets.displayCutout
                @Suppress("DEPRECATION")
                val navBottom = insets.systemWindowInsetBottom
                @Suppress("DEPRECATION")
                val statusTop = insets.systemWindowInsetTop
                systemCutoutLeftPx = cutout?.safeInsetLeft ?: 0
                systemCutoutRightPx = cutout?.safeInsetRight ?: 0
                systemStatusTopPx = maxOf(statusTop, cutout?.safeInsetTop ?: 0)
                systemNavBottomPx = maxOf(navBottom, cutout?.safeInsetBottom ?: 0)
                applyLayoutModeChrome(force = false)
                applyBottomSpacerHeight()
                insets
            }
        }

        if (Build.VERSION.SDK_INT >= 34) {
            candidateBar.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
            clipboardPanel.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
        }
        syncImeWindowSecurityFlags()

        applyCurrentTheme(force = true)
        applySideMargins()
        applyLayoutModeChrome(force = true)
        syncChromeVisibility()
        if (hasActiveComposing && currentReadingText.isNotEmpty()) {
            updateBopomofoReading(
                currentReadingText,
                currentSegmentedReading,
                currentSyllableCount,
                currentActiveSyllableCursor,
                currentSegmentEditActive,
            )
        }
        return imeWindowRoot
    }

    private fun rootContainerLeftInWindow(): Int {
        val rowLeft = if (::oneHandedDockRow.isInitialized) oneHandedDockRow.left else 0
        return imeStack.left + rowLeft + rootContainer.left
    }

    private fun rootContainerTopInWindow(): Int {
        val rowTop = if (::oneHandedDockRow.isInitialized) oneHandedDockRow.top else 0
        return imeStack.top + rowTop + rootContainer.top
    }

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        if (!::imeStack.isInitialized || !::rootContainer.isInitialized) return
        val effMode = effectiveLayoutMode()
        val kbTop = rootContainerTopInWindow()
        if (fullScreenHandwriting && handwritingOpen) {
            outInsets.contentTopInsets = kbTop
            outInsets.visibleTopInsets = kbTop
            // Zero-permission full-screen transparent writing surface over live apps!
            outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_FRAME
        } else if (effMode == KeyboardLayoutModeMath.EffectiveLayoutMode.FLOATING &&
            imeWindowRoot.height > 0 && rootContainer.width > 0 && rootContainer.height > 0
        ) {
            // Keep underlying app full-height and clickable everywhere outside the rounded floating card!
            outInsets.contentTopInsets = imeWindowRoot.height
            outInsets.visibleTopInsets = imeWindowRoot.height
            outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
            val cardLeft = rootContainerLeftInWindow()
            val cardTop = rootContainerTopInWindow()
            val pad = if (floatingResizeOpen) (12f * resources.displayMetrics.density).toInt() else 0
            outInsets.touchableRegion.set(
                (cardLeft - pad).coerceAtLeast(0),
                (cardTop - pad).coerceAtLeast(0),
                (cardLeft + rootContainer.width + pad).coerceAtMost(imeWindowRoot.width),
                (cardTop + rootContainer.height + pad).coerceAtMost(imeWindowRoot.height),
            )
            val toastVisible = ::floatingToastPill.isInitialized &&
                ::bopomofoOverlayBar.isInitialized &&
                floatingToastPill.visibility == View.VISIBLE
            val pillVisible = ::bopomofoPillScroll.isInitialized &&
                ::bopomofoOverlayBar.isInitialized &&
                bopomofoPillScroll.visibility == View.VISIBLE &&
                !toastVisible
            if (pillVisible) {
                val pLeft = imeStack.left + bopomofoOverlayBar.left + bopomofoPillScroll.left
                val pTop = imeStack.top + bopomofoOverlayBar.top + bopomofoPillScroll.top
                outInsets.touchableRegion.union(
                    Rect(pLeft, pTop, pLeft + bopomofoPillScroll.width, pTop + bopomofoPillScroll.height),
                )
            }
            if (toastVisible) {
                val tLeft = imeStack.left + bopomofoOverlayBar.left + floatingToastPill.left
                val tTop = imeStack.top + bopomofoOverlayBar.top + floatingToastPill.top
                outInsets.touchableRegion.union(
                    Rect(tLeft, tTop, tLeft + floatingToastPill.width, tTop + floatingToastPill.height),
                )
            }
        } else if (kbTop > 0) {
            val toastVisible = ::floatingToastPill.isInitialized &&
                ::bopomofoOverlayBar.isInitialized &&
                floatingToastPill.visibility == View.VISIBLE
            val pillVisible = ::bopomofoPillScroll.isInitialized &&
                ::bopomofoOverlayBar.isInitialized &&
                bopomofoPillScroll.visibility == View.VISIBLE &&
                !toastVisible
            val computed = SegmentEditUiHelper.computeFloatingOverlayInsets(
                imeStackTop = imeStack.top,
                kbTop = kbTop,
                pillVisible = pillVisible,
                syllableCount = currentSyllableCount,
                segmentEditEnabled = prefs.zhuyinSegmentEditEnabled,
                pillWidth = if (pillVisible) bopomofoPillScroll.width else 0,
                pillHeight = if (pillVisible) bopomofoPillScroll.height else 0,
                extraOverlayVisible = toastVisible,
            )
            outInsets.contentTopInsets = computed.contentTopInsets
            outInsets.visibleTopInsets = computed.visibleTopInsets
            if (computed.useTouchableRegion) {
                outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
                outInsets.touchableRegion.set(0, kbTop, imeWindowRoot.width, imeWindowRoot.height)
                val pillLeft = imeStack.left + bopomofoOverlayBar.left + bopomofoPillScroll.left
                val pillTop = imeStack.top + bopomofoOverlayBar.top + bopomofoPillScroll.top
                outInsets.touchableRegion.union(
                    Rect(
                        pillLeft,
                        pillTop,
                        pillLeft + bopomofoPillScroll.width,
                        pillTop + bopomofoPillScroll.height,
                    ),
                )
            } else {
                outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_CONTENT
            }
        }
    }

    override fun onWindowShown() {
        super.onWindowShown()
        syncImeWindowSecurityFlags()
    }

    /**
     * Enforces anti-tapjacking, overlay-hiding (API 31+), and dynamic FLAG_SECURE on the IME window
     * whenever Armor Mode, Password fields, Manual Incognito, or the Clipboard panel are active.
     */
    private fun syncImeWindowSecurityFlags() {
        if (::imeWindowRoot.isInitialized) {
            imeWindowRoot.filterTouchesWhenObscured = true
        }
        val win = window?.window ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { win.setHideOverlayWindows(true) }
        }
        val requireSecure = isArmorOrPasswordLocked() || manualIncognito || clipboardPanelOpen
        if (requireSecure) {
            win.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            win.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val appLang = prefs.appUiLang
        if (AppI18n.isReadyFor(this, appLang)) {
            refreshImeLocalizedUiIfNeeded()
        } else {
            val appCtx = applicationContext
            ioExecutor.execute {
                AppI18n.init(appCtx, appLang)
                mainHandler.post { refreshImeLocalizedUiIfNeeded() }
            }
        }
        applyCurrentTheme()
        applySideMargins()
        applyLayoutModeChrome(force = true)
        syncBodyPanelHeights(resolveBodyPanelHeightPx())
    }

    private fun isSystemDarkMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun applyCurrentTheme(force: Boolean = false) {
        val palette: ImeThemePalette = ThemeCatalog.resolve(prefs.themeId, isSystemDarkMode())
        val capsuleColor = prefs.voiceCapsuleColor
        if (!force && palette == lastAppliedPalette && capsuleColor == lastAppliedVoiceCapsuleColor) {
            return
        }
        activePaletteCache = palette
        if (!::rootContainer.isInitialized) return
        lastAppliedPalette = palette
        lastAppliedVoiceCapsuleColor = capsuleColor
        applyRootContainerSurfaceStyle(palette, effectiveLayoutMode())
        bottomSpacer.setBackgroundColor(palette.imeBg)
        if (::oneHandedRail.isInitialized) oneHandedRail.applyTheme(palette)
        if (::floatingHandleBar.isInitialized) floatingHandleBar.applyTheme(palette)
        topToolbar.applyTheme(palette)
        voiceBar.applyTheme(palette)
        voiceBar.setVoiceCapsuleColor(prefs.voiceCapsuleColor)
        translateBar.applyTheme(palette)
        candidateBar.applyTheme(palette)
        keyboardView.applyTheme(palette)
        compactVoiceStrip.applyTheme(palette)
        handwritingPad.applyTheme(palette)
        fullScreenInkCanvas.applyTheme(palette)
        clipboardPanel.applyTheme(palette)
        emojiPanel.applyTheme(palette)
        voicePromptPanel.applyTheme(palette)
        voiceEngineSwitchPanel.applyTheme(palette)
        if (::voicePunctPromptStrip.isInitialized) {
            voicePunctPromptStrip.setBackgroundColor(palette.candPrimaryBg)
            voicePunctPromptText.setTextColor(palette.candPrimaryText)
            voicePunctEnableBtn.setTextColor(palette.accentText)
            (voicePunctEnableBtn.background as? GradientDrawable)?.setColor(palette.accentBg)
            voicePunctDismissBtn.setTextColor(palette.keyMainText)
            (voicePunctDismissBtn.background as? GradientDrawable)?.setColor(palette.fnKeyBg)
            voicePunctCustomBtn.setTextColor(palette.keyMainText)
            (voicePunctCustomBtn.background as? GradientDrawable)?.setColor(palette.keyBg)
        }
        extLangPickerScroll?.setBackgroundColor(palette.candPrimaryBg)
        extLangPickerRow?.setBackgroundColor(palette.candPrimaryBg)
        if (extLangPickerScroll?.visibility == View.VISIBLE) {
            closeExtLangPicker()
            if (effectiveEnabledExtLangs().isNotEmpty() && !isPasswordField) {
                showExtLangPicker()
            }
        }
        resizeOverlay.applyTheme(palette)
        if (::bopomofoPillScroll.isInitialized) {
            restoreBopomofoPillNormalBorder()
            lastBopomofoRenderKey = ""
            if (bopomofoPillScroll.visibility == View.VISIBLE) {
                updateBopomofoReading(
                    currentReadingText,
                    currentSegmentedReading,
                    currentSyllableCount,
                    currentActiveSyllableCursor,
                    currentSegmentEditActive,
                )
            }
        }
        if (::floatingToastPill.isInitialized) {
            val borderPx = (1f * resources.displayMetrics.density).toInt().coerceAtLeast(1)
            (floatingToastPill.background as? GradientDrawable)?.apply {
                setColor(palette.accentBg)
                setStroke(borderPx, palette.imeBg)
            }
            floatingToastPill.setTextColor(palette.accentText)
        }
        if (::resizeReadoutPill.isInitialized) {
            val borderPx = (1.5f * resources.displayMetrics.density).toInt().coerceAtLeast(1)
            (resizeReadoutPill.background as? GradientDrawable)?.apply {
                setColor(palette.imeCandidateBg)
                setStroke(borderPx, 0xFFFF3B30.toInt())
            }
            resizeReadoutPill.setTextColor(palette.keyMainText)
        }

        // Ensure system bottom navigation icons (v collapse & globe IME switch) stay high-contrast in BOTH Light & Dark themes!
        window?.window?.let { win ->
            @Suppress("DEPRECATION")
            win.navigationBarColor = palette.imeBg
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                win.insetsController?.setSystemBarsAppearance(
                    if (!palette.isDark) WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS else 0,
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                @Suppress("DEPRECATION")
                val flags = win.decorView.systemUiVisibility
                @Suppress("DEPRECATION")
                win.decorView.systemUiVisibility = if (!palette.isDark) {
                    flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                } else {
                    flags and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
                }
            }
        }
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        // Immediately enforce Armor Mode & pause clipboard even before the soft keyboard pops up!
        isPasswordField = isPasswordInputField(attribute)
        financialArmorCategory = if (prefs.financialAutoArmorEnabled) {
            FinancialArmorRegistry.matchCategory(attribute?.packageName)
        } else {
            null
        }
        val sensitive = isSensitiveInputField(attribute) || financialArmorCategory != null ||
            !isUserUnlockedSafe() || isDeviceLockedSafe()
        armorActive = sensitive
        engine?.setArmorMode(isLearningBlocked())
        if (::clipboardMgr.isInitialized) {
            clipboardMgr.setArmorPaused(isLearningBlocked())
        }
        if (sensitive && ::voiceController.isInitialized && voiceController.isOpen) {
            voiceController.killSession("start_input_sensitive")
        }
        if (sensitive && translateModeActive) {
            closeTranslateMode(commitPending = false)
        }
        if (sensitive) {
            lastUndoDeletedText = null
            hwCurrentCharPreContext = ""
            if (handwritingOpen) closeHandwritingPad()
            if (clipboardPanelOpen) closeClipboardPanel()
        }
        syncImeWindowSecurityFlags()
        resetPixelBoardSession(dismissOverlay = sensitive || !restarting)
        if (sensitive || !restarting) {
            clearDevTouchLabSession()
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        mainHandler.removeCallbacks(idleUnbindRunnable)
        val sessionSeq = ++inputSessionSeq
        prefs = KeyboardWanderPrefs.load(this)
        val appLang = prefs.appUiLang
        if (!AppI18n.isReadyFor(this, appLang)) {
            val appCtx = applicationContext
            ioExecutor.execute {
                AppI18n.init(appCtx, appLang)
                mainHandler.post { refreshImeLocalizedUiIfNeeded() }
            }
        } else {
            refreshImeLocalizedUiIfNeeded()
        }
        syncPinyinEngineConfig()
        applyCurrentTheme()
        keyboardView.applyPrefs(prefs)
        perfHud.setHudActive(prefs.debugPerfHudEnabled)
        val unlockedNow = isUserUnlockedSafe()
        val engineModeNow = prefs.voiceEngineMode
        val voiceReadyNow = when {
            !unlockedNow -> false
            engineModeNow == KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM -> true
            cachedVoiceReadyMode == engineModeNow -> cachedVoiceReady
            else -> false
        }
        topToolbar.showStatus(null)
        voiceTempShowKeyboard = false
        voiceJustUsedInSession = false
        hasTypedInSession = false
        closeResizeOverlay()
        closeTranslateMode(commitPending = false)
        closeVoiceModelPromptPanel()
        closeVoiceEngineSwitchPanel()
        closeHandwritingPad()
        closeClipboardPanel()
        closeEmojiPanel()
        closeExtLangPicker()
        clearGlideAlternatives()
        candidateBar.showClearAllConfirm(false)
        candidateBar.setTrackpadMode(false)

        resetComposition()
        resetPixelBoardSession(dismissOverlay = true)
        swipeSelectedLen = 0
        lastUndoDeletedText = null
        lastEmptySpaceMs = 0L
        topToolbar.showUndoChip(false)

        isPasswordField = isPasswordInputField(info)
        val isNumericField = isNumericInputField(info)
        val isAsciiOnly = isAsciiOnlyField(info)
        financialArmorCategory = if (prefs.financialAutoArmorEnabled) {
            FinancialArmorRegistry.matchCategory(info?.packageName)
        } else {
            null
        }
        val sensitive = isSensitiveInputField(info) || financialArmorCategory != null ||
            !isUserUnlockedSafe() || isDeviceLockedSafe()
        armorActive = sensitive
        syncImeWindowSecurityFlags()

        if (!prefs.perAppLanguageMemory) {
            perAppLangCache.clear()
        }
        currentAppPackageName = info?.packageName
        currentFieldAllowsLanguageMemory = !isNumericField && !isPasswordField && !isAsciiOnly &&
            !sensitive && !manualIncognito && !currentAppPackageName.isNullOrBlank()
        val rememberedAppLang = perAppLangCache.lookup(
            packageName = currentAppPackageName,
            enabled = prefs.perAppLanguageMemory,
            eligibleField = currentFieldAllowsLanguageMemory,
        )
        if (prefs.perAppLanguageMemory) {
            simplifiedMode = rememberedAppLang?.simplifiedMode ?: false
            currentStyleProfile = rememberedAppLang?.styleProfile ?: NativeCoreEngine.STYLE_BALANCED
        } else {
            currentStyleProfile = NativeCoreEngine.STYLE_BALANCED
        }
        engine?.setStyleProfile(currentStyleProfile)
        topToolbar.setSimplifiedMode(simplifiedMode)
        if (::voiceBar.isInitialized) voiceBar.setSimplifiedMode(simplifiedMode)
        engine?.setOpenCcMode(activeOpenCcModeId())

        val enabledExt = effectiveEnabledExtLangs()
        if (activeExtLangId.isNotEmpty() && activeExtLangId !in enabledExt) {
            extModeBridge?.reset()
            activeExtLangId = ""
        }
        if (activeExtLangId.isEmpty() && !sensitive && !isPasswordField) {
            val savedActive = prefs.effectiveActiveExtLang()
            if (savedActive in enabledExt) {
                activeExtLangId = savedActive
            }
        }
        val rememberedExtId = rememberedAppLang?.extLangId?.takeIf { it in enabledExt }
        mode = when {
            isNumericField -> KeyboardMode.NUMPAD
            isPasswordField -> KeyboardMode.QWERTY_PASSWORD
            isAsciiOnly -> KeyboardMode.QWERTY_EN
            rememberedExtId != null -> {
                activeExtLangId = rememberedExtId
                ensureExtModeBridge().selectLanguage(rememberedExtId)
                KeyboardMode.EXT_LANG
            }
            rememberedAppLang != null ->
                if (rememberedAppLang.englishMode) KeyboardMode.QWERTY_EN else preferredChineseMode()
            else -> preferredChineseMode()
        }
        if (mode == KeyboardMode.EXT_LANG && activeExtLangId !in enabledExt) {
            extModeBridge?.reset()
            activeExtLangId = ""
            mode = preferredChineseMode()
        }
        if (isPasswordField) {
            lastAlphaMode = KeyboardMode.QWERTY_PASSWORD
        } else if (lastAlphaMode == KeyboardMode.QWERTY_PASSWORD) {
            lastAlphaMode = if (isAsciiOnly) KeyboardMode.QWERTY_EN else preferredChineseMode()
        }
        if (mode.traits.remembersAsAlpha) {
            lastAlphaMode = mode
        }
        shiftState = ShiftState.OFF
        lastShiftTapMs = 0L

        if (financialArmorCategory != null && !isPasswordField) {
            topToolbar.showStatus(
                AppI18n.tf(
                    "armor.status.auto_enabled",
                    "金融裝甲已自動啟用（{category}）",
                    "category" to FinancialArmorRegistry.localizedCategory(financialArmorCategory.orEmpty()),
                ),
            )
        }
        if (::voiceController.isInitialized && voiceController.isOpen &&
            (sensitive || (!prefs.showToolbarVoiceIcon && voiceController.state == VoiceContract.STATE_PAUSED_MANUAL))
        ) {
            voiceController.killSession(if (sensitive) "password_or_locked" else "toolbar_voice_disabled")
        }
        topToolbar.configureToolbar(
            showArrows = prefs.showCursorArrows,
            clipEnabled = prefs.clipboardHistoryEnabled,
            showVoiceIcon = prefs.showToolbarVoiceIcon,
            voiceReady = voiceReadyNow,
            showTranslateIcon = prefs.showToolbarTranslateIcon,
            showOneHandedIcon = prefs.showToolbarOneHandedIcon,
            showFloatingIcon = prefs.showToolbarFloatingIcon,
        )
        topToolbar.setArmorActive(sensitive)
        voiceBar.setVoiceCapsuleColor(prefs.voiceCapsuleColor)
        keyboardView.suppressKeySound = ::voiceController.isInitialized && voiceController.isActiveListeningOrTranscribing
        // Apply voice layout mode AFTER sensitive check kills voice (eliminates 1-frame flicker in password box)
        applyVoiceLayoutMode(voiceOpen = ::voiceController.isInitialized && voiceController.isOpen)
        applyCandidateBarSizing()
        val dInit = resources.displayMetrics.density
        liveFloatingOffsetXPxF = prefs.floatingOffsetXDp * dInit
        liveFloatingOffsetYPxF = prefs.floatingOffsetYDp * dInit
        applySideMargins()
        applyLayoutModeChrome(force = true)
        applyBottomSpacerHeight()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            rootContainer.requestApplyInsets()
        }

        isEmailInput = !sensitive && isEmailInputField(info)
        isAsciiOnlyInput = isAsciiOnlyField(info)
        isUriInput = isUriInputField(info)
        typedAtInCurrentField = false
        lastCommittedTail = ""
        lastCommittedTailValid = false
        lastSelStart = -1
        lastSelEnd = -1
        if (sensitive) {
            mainHandler.removeCallbacks(typingStitchFlushRunnable)
            autoDictLearner.clearAll()
            cachedEmailHistory = emptyList()
            cachedPinnedClips = emptyList()
        } else {
            flushTypingAutoLearn()
            autoDictLearner.clearPendingVoiceState()
            // Lazy-load encrypted email/pinned stores strictly when needed (avoid disk/KeyStore stats on every chat field)
            if (!prefs.emailHistoryEnabled) cachedEmailHistory = emptyList()
            if (!prefs.clipboardHistoryEnabled) cachedPinnedClips = emptyList()
            val needEmailNow = prefs.emailHistoryEnabled && isEmailInput
            val needPinnedNow = prefs.clipboardHistoryEnabled && clipboardPanelOpen
            if (needEmailNow || needPinnedNow) {
                dbExecutor.execute {
                    val emails = if (needEmailNow) EmailHistoryStore.loadEntries(this) else null
                    val pinned = if (needPinnedNow) PinnedClipboardStore.loadPinned(this) else null
                    mainHandler.post {
                        if (inputSessionSeq != sessionSeq || armorActive || isPasswordField) return@post
                        if (emails != null) cachedEmailHistory = emails
                        if (pinned != null) cachedPinnedClips = pinned
                        if (isEmailInput && !hasActiveComposing) {
                            tryRefreshEmailSuggestions("")
                        }
                        if (clipboardPanelOpen) {
                            refreshClipboardUi()
                        }
                    }
                }
            }
            if (!openCcPrewarmed && unlockedNow && prefs.showToolbarVoiceIcon && !hasActiveComposing) {
                openCcPrewarmed = true
                val engRef = engine
                val regional = prefs.openccRegionalIdioms
                if (engRef != null) {
                    dbExecutor.execute {
                        if (hasActiveComposing) return@execute
                        val modeId = if (regional) NativeCoreEngine.OPENCC_S_TO_TWP else NativeCoreEngine.OPENCC_S_TO_TW
                        runCatching { engRef.convertText(modeId, "好") }
                    }
                }
            }
        }
        if (!sensitive && isUserUnlockedSafe()) {
            if (!userDbMounted) {
                hotMountEncryptedUserDbAsync()
            } else {
                dbExecutor.execute {
                    val genBeforeLoad = screenOffGeneration.get()
                    val dbStamp = EncryptedUserDb.dbLastModified(this)
                    if (dbStamp != lastLoadedShortcutsDbMtime) {
                        val allFresh = EncryptedUserDb.loadShortcuts(this)
                        val typingFresh = allFresh.filter { it.group != EncryptedUserDb.GROUP_VOICE_PUNCT }
                        val punctFresh = allFresh
                            .filter { it.group == EncryptedUserDb.GROUP_VOICE_PUNCT }
                            .take(EncryptedUserDb.MAX_VOICE_PUNCT_RULES)
                            .map { VoiceSpokenPunctuationEngine.CustomRule(it.trigger, it.expansion) }
                        if (screenOffGeneration.get() != genBeforeLoad || isDeviceLockedSafe()) {
                            lastLoadedShortcutsDbMtime = Long.MIN_VALUE
                        } else {
                            lastLoadedShortcutsDbMtime = dbStamp
                            mainHandler.post {
                                if (screenOffGeneration.get() != genBeforeLoad || isDeviceLockedSafe()) {
                                    lastLoadedShortcutsDbMtime = Long.MIN_VALUE
                                    return@post
                                }
                                cachedPersonalShortcuts = typingFresh
                                cachedVoicePunctRules = punctFresh
                            }
                        }
                    }
                    // Phase 3 (Review H2): Track boosts stamp independently and never discard unflushed
                    // pending events before clearing in-memory cache; align load cap to MAX_BOOST_ROWS.
                    if (dbStamp != lastLoadedBoostsDbStamp && !isLearningBlocked() && !isDeviceLockedSafe()) {
                        val flushed = mutableListOf<Triple<String, String, String>>()
                        synchronized(pendingBoostLock) {
                            if (pendingBoosts.isNotEmpty()) {
                                flushed.addAll(pendingBoosts)
                                pendingBoosts.clear()
                            }
                        }
                        if (flushed.isNotEmpty()) {
                            EncryptedUserDb.recordBoostBatch(this, flushed)
                        }
                        val freshBoosts = EncryptedUserDb.loadTopBoosts(this, EncryptedUserDb.MAX_BOOST_ROWS)
                        val engRef = engine
                        if (engRef != null) {
                            val remainingQueued = synchronized(pendingBoostLock) { pendingBoosts.isNotEmpty() }
                            if (!remainingQueued) {
                                val postEv = engRef.popAllLearnedEvents()
                                val targetBoosts = if (postEv.isNotEmpty()) {
                                    EncryptedUserDb.recordBoostBatch(this, postEv)
                                    EncryptedUserDb.loadTopBoosts(this, EncryptedUserDb.MAX_BOOST_ROWS)
                                } else {
                                    freshBoosts
                                }
                                if (screenOffGeneration.get() != genBeforeLoad || isDeviceLockedSafe()) {
                                    lastLoadedBoostsDbStamp = Long.MIN_VALUE
                                } else {
                                    val n = targetBoosts.size
                                    val nsArr = Array(n) { targetBoosts[it].ns }
                                    val keyArr = Array(n) { targetBoosts[it].key }
                                    val phraseArr = Array(n) { targetBoosts[it].phrase }
                                    val countArr = IntArray(n) { targetBoosts[it].count }
                                    val midWindowLearned = engRef.replaceUserBoostsAtomic(nsArr, keyArr, phraseArr, countArr)
                                    if (midWindowLearned.isNotEmpty()) {
                                        synchronized(pendingBoostLock) {
                                            pendingBoosts.addAll(midWindowLearned)
                                        }
                                    }
                                    lastLoadedBoostsDbStamp = EncryptedUserDb.dbLastModified(this)
                                }
                            }
                        }
                    }
                    val phraseDbStamp = EncryptedUserDb.dbLastModified(this)
                    if (phraseDbStamp != lastLoadedUserPhrasesDbStamp && !isLearningBlocked() && !isDeviceLockedSafe()) {
                        val fp = EncryptedUserDb.getUserPhraseFingerprint(this)
                        if (fp != null && fp == lastLoadedUserPhrasesFingerprint) {
                            lastLoadedUserPhrasesDbStamp = phraseDbStamp
                        } else {
                            val freshPhrases = EncryptedUserDb.loadUserPhrases(this, EncryptedUserDb.MAX_USER_PHRASES)
                            val engRef = engine
                            if (engRef != null) {
                                if (screenOffGeneration.get() != genBeforeLoad || isDeviceLockedSafe()) {
                                    lastLoadedUserPhrasesDbStamp = Long.MIN_VALUE
                                    lastLoadedUserPhrasesFingerprint = ""
                                } else {
                                    val ok = engRef.setUserPhrases(EncryptedUserDb.formatForMcBopomofo(freshPhrases))
                                    if (ok) {
                                        lastLoadedUserPhrasesFingerprint = fp.orEmpty()
                                        lastLoadedUserPhrasesDbStamp = phraseDbStamp
                                    }
                                }
                            }
                        }
                    }
                    val packsStamp = OverlayPackMountRegistry.computeStamp(filesDir)
                    if (packsStamp != lastLoadedPacksStamp) {
                        engine?.let { eng -> syncOverlayPacksOnDbThread(eng, packsStamp) }
                    }
                }
            }
        }
        activeShortcutMatches = emptyList()
        engine?.setArmorMode(isLearningBlocked())
        engine?.setPrecedingContext("")
        topToolbar.setIncognitoActive(manualIncognito)
        keyboardView.setIncognitoActive(manualIncognito)
        clipboardMgr.configure(prefs.clipboardHistoryEnabled, prefs.clipboardTtlMinutes)
        clipboardMgr.setArmorPaused(isLearningBlocked())
        if (!sensitive) {
            clipboardMgr.pollOnInputStart()
            if (!tryRefreshEmailSuggestions("")) {
                refreshNextWordPredictions()
            }
        }
        refreshClipboardUi()
        syncChromeVisibility()
        diag.record(DiagnosticsRingBuffer.EVT_ARMOR_TOGGLED, arg0 = if (sensitive) 1 else 0)

        val imeOpts = info?.imeOptions ?: 0
        val noEnterAction = (imeOpts and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        val inputType = info?.inputType ?: 0
        val isUriField = (inputType and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT &&
            (inputType and InputType.TYPE_MASK_VARIATION) == InputType.TYPE_TEXT_VARIATION_URI
        val rawAction = imeOpts and EditorInfo.IME_MASK_ACTION
        appImeAction = when {
            rawAction != EditorInfo.IME_ACTION_NONE && rawAction != EditorInfo.IME_ACTION_UNSPECIFIED -> rawAction
            isUriField -> EditorInfo.IME_ACTION_GO
            else -> EditorInfo.IME_ACTION_NONE
        }
        val hasAppAction = appImeAction != EditorInfo.IME_ACTION_NONE &&
            appImeAction != EditorInfo.IME_ACTION_UNSPECIFIED
        // SwiftKey-style context-aware Enter key:
        // - General text inputs / multi-line chat (NO_ENTER_ACTION or no action): always Newline (↵)
        // - Search bar (SEARCH): Magnifying glass (🔍) when idle; flips to Newline/Confirm (↵) while composing!
        // - URL bar / Form (GO / SEND / DONE / NEXT): Submit/Go icon when idle; flips to Newline (↵) while composing!
        enterIsNewlineMode = !hasAppAction || noEnterAction
        val actionText = if (enterIsNewlineMode) AppI18n.t("kb.key.enter_newline", "換行 ↵") else actionDisplayName(appImeAction)
        compactVoiceStrip.setEnterActionLabel(actionText, enterIsNewlineMode)
        if (::handwritingPad.isInitialized) {
            handwritingPad.setKeyCornerRadiusDp(prefs.keyCornerRadiusDp)
            handwritingPad.setEnterActionLabel(actionText, enterIsNewlineMode)
            handwritingPad.setInkColorMode(prefs.handwritingInkColor)
            handwritingPad.configureTiming(prefs.handwritingAutoCommitMs, prefs.handwritingAdaptiveSpeed)
            handwritingPad.setSimplifiedMode(simplifiedMode)
        }

        syncKeyboardLayout()
        syncBodyPanelHeights(resolveBodyPanelHeightPx())
        syncChromeVisibility()

        // 3-Lock Zero-PII Developer Touch Lab telemetry gate: strictly inactive for normal users & external apps.
        val labToken = if (unlockedNow && !sensitive && !isPasswordField && !manualIncognito) {
            DevTouchLabContract.extractSessionToken(
                privateImeOptions = info?.privateImeOptions,
                editorPackageName = info?.packageName,
                hostPackageName = packageName,
                devUnlocked = prefs.pixelBoardDevUnlocked,
            )
        } else {
            null
        }
        val labFile = if (labToken != null) DevTouchLabContract.sessionFile(this, labToken) else null
        val isNewLabSession = labToken != null && labToken != activeDevLabToken
        activeDevLabToken = labToken
        activeDevLabFile = labFile
        keyboardView.setDevTouchLabActive(active = labFile != null, forceSnapshot = isNewLabSession)
        if (isNewLabSession) {
            val keep = labToken
            ioExecutor.execute { DevTouchLabContract.cleanupStaleSessions(this, keepToken = keep) }
        }
        if (unlockedNow && !sensitive && prefs.pixelBoardEnabled) {
            obtainPixelBoardController().preloadAsync(ioExecutor, allowCustomPack = prefs.pixelBoardDevUnlocked)
        }
        ioExecutor.execute {
            val ready = if (unlockedNow) OfflineModelRegistry.isEngineReady(this, engineModeNow) else false
            if (unlockedNow) {
                cachedVoiceReadyMode = engineModeNow
                cachedVoiceReady = ready
            }
            val openResize = KeyboardWanderPrefs.consumeOpenResizeOverlayRequest(this)
            mainHandler.post {
                if (inputSessionSeq != sessionSeq) return@post
                if (unlockedNow) {
                    if (::topToolbar.isInitialized) {
                        topToolbar.setVoiceModelReady(ready)
                    }
                    if (::voiceController.isInitialized) {
                        voiceController.prewarmIfReady(sensitive = sensitive, voiceReadyNow = ready)
                    }
                }
                if (openResize) {
                    openResizeOverlay()
                }
            }
        }
    }

    override fun onConfigureWindow(win: Window, isFullscreen: Boolean, isCandidatesOnly: Boolean) {
        super.onConfigureWindow(win, isFullscreen, isCandidatesOnly)
        if (::imeWindowRoot.isInitialized && effectiveLayoutMode() == KeyboardLayoutModeMath.EffectiveLayoutMode.FLOATING) {
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            win.setGravity(Gravity.FILL)
            lastWindowIsFloating = true
        }
    }

    private fun clearDevTouchLabSession() {
        activeDevLabToken = null
        activeDevLabFile = null
        if (::keyboardView.isInitialized) keyboardView.setDevTouchLabActive(false)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        clearDevTouchLabSession()
        if (::perfHud.isInitialized) perfHud.setHudActive(false)
        if (::topToolbar.isInitialized) topToolbar.showStatus(null)
        if (::candidateBar.isInitialized) candidateBar.cancelActiveGhosts()
        hideFloatingToast(immediate = true)
        resetPixelBoardSession(dismissOverlay = true)
        closeResizeOverlay()
        closeFloatingResizeOverlay()
        closeTranslateMode(commitPending = true)
        closeVoiceModelPromptPanel()
        closeVoiceEngineSwitchPanel()
        closeHandwritingPad()
        closeExtLangPicker()
        maybeRecordEmailBeforeCursor()
        super.onFinishInputView(finishingInput)
        // Keyboard closed: field-scoped Armor (password / OTP / financial app) no longer applies, so clips copied
        // in other apps from here on are not recorded as "suppressed during Armor Mode". Incognito and
        // locked / BFU states stay paused until the next onStartInput() re-evaluates the new field.
        if (::clipboardMgr.isInitialized) {
            clipboardMgr.setArmorPaused(manualIncognito || !isUserUnlockedSafe() || isDeviceLockedSafe())
        }
        resetComposition()
        closeClipboardPanel()
        mainHandler.removeCallbacks(boostFlushRunnable)
        flushPendingBoostsAsync()
        engine?.let { eng ->
            val snapshotJson = eng.getMetricsJson()
            ioExecutor.execute { KeyboardWanderPrefs.writeImeMetricsSnapshot(this, snapshotJson) }
        }
        if (::perfHud.isInitialized) {
            val hud = perfHud
            ioExecutor.execute { hud.persistSnapshotsBlocking() }
        }
        if (::voiceController.isInitialized && voiceController.isOpen) {
            voiceController.killSession("finish_input_view")
        }
        mainHandler.removeCallbacks(idleUnbindRunnable)
        mainHandler.postDelayed(idleUnbindRunnable, 50_000L)
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(
            oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd,
        )
        lastSelStart = newSelStart
        lastSelEnd = newSelEnd
        if (hasActiveComposing && (newSelStart != candidatesEnd || newSelEnd != candidatesEnd)) {
            currentInputConnection?.finishComposingText()
            resetComposition()
        }
        if (!translateModeActive && extModeBridge?.hasActiveComposing == true && (newSelStart != candidatesEnd || newSelEnd != candidatesEnd)) {
            extModeBridge?.onCursorMovedAway()
            if (!enterIsNewlineMode) {
                syncKeyboardLayout()
            }
        }
        val moved = (oldSelStart != newSelStart || oldSelEnd != newSelEnd)
        if (moved) {
            val now = SystemClock.elapsedRealtime()
            val jump = kotlin.math.abs(newSelStart - oldSelStart)
            if (now - lastCommitAtMs > 120L && (jump > 1 || newSelStart != newSelEnd)) {
                flushTypingAutoLearn()
                lastCommittedTail = ""
                lastCommittedTailValid = false
                pixelTailBuf = ""
                pixelBoardController?.resetSecretBuffer()
            }
            if (!hasHandwritingComposing && hwLastAutoCommittedLen > 0) {
                hwLastAutoCommittedLen = 0
                showingHandwritingCandidates = false
                currentHandwritingCandidates = emptyList()
                currentHandwritingReadings = emptyList()
                candidateBar.setCandidates(emptyList())
            } else if (hasHandwritingComposing && (newSelStart != candidatesEnd || newSelEnd != candidatesEnd)) {
                commitHandwritingPreviewIfAny()
            }
            if (::voiceController.isInitialized && voiceController.hasPartialComposing &&
                (newSelStart != candidatesEnd || newSelEnd != candidatesEnd)
            ) {
                interruptVoicePartialIfNeeded()
            }
            if (showingEmailSuggestions && !hasActiveComposing) {
                clearEmailSuggestionsAndBar()
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        diag.record(DiagnosticsRingBuffer.EVT_TRIM_MEMORY, arg0 = level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) {
            mainHandler.removeCallbacks(boostFlushRunnable)
            flushPendingBoostsAsync()
        }
        @Suppress("DEPRECATION")
        val lowMemLevel = TRIM_MEMORY_RUNNING_LOW
        if (level >= lowMemLevel) {
            AppI18n.trimCacheExceptActive()
            mainHandler.removeCallbacks(idleUnbindRunnable)
            unbindIdleOfflineServices()
        }
        if (level >= TRIM_MEMORY_BACKGROUND) {
            val coreLevel = if (level >= TRIM_MEMORY_COMPLETE) 2 else 1
            engine?.trimMemory(coreLevel)
            if (coreLevel >= 2) {
                lastLoadedBoostsDbStamp = Long.MIN_VALUE
                lastLoadedUserPhrasesDbStamp = Long.MIN_VALUE
                lastLoadedUserPhrasesFingerprint = ""
            }
            if (::strokeEngine.isInitialized && mode != KeyboardMode.STROKE_5) {
                strokeEngine.trimMemory()
            }
            val releaseJaKanji = (level >= TRIM_MEMORY_COMPLETE) ||
                mode != KeyboardMode.EXT_LANG ||
                (activeExtLangId != ExtLanguageId.JA_ROMAJI && activeExtLangId != ExtLanguageId.JA_FLICK)
            extModeBridge?.trimMemory(releaseKanjiMmap = releaseJaKanji)
            dbExecutor.execute {
                EncryptedUserDb.closeSessionCache()
                EmailHistoryStore.clearKeyCache()
                PinnedClipboardStore.clearKeyCache()
            }
            mainHandler.removeCallbacks(idleUnbindRunnable)
            unbindIdleOfflineServices()
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(bopomofoPillAlertResetRunnable)
        bopomofoPillShakeAnimator?.cancel()
        bopomofoPillShakeAnimator = null
        flushPendingBoostsAsync()
        if (userUnlockedReceiverRegistered) {
            runCatching { unregisterReceiver(userUnlockedReceiver) }
            userUnlockedReceiverRegistered = false
        }
        if (::voiceController.isInitialized) {
            voiceController.destroy()
        }
        autoDictLearner.clearAll()
        unbindHandwritingService(releaseRemote = true)
        unbindTranslateService(releaseRemote = true)
        if (::clipboardMgr.isInitialized) {
            clipboardMgr.destroy()
        }
        if (::keyboardView.isInitialized) {
            keyboardView.releaseResources()
        }
        if (::perfHud.isInitialized) {
            perfHud.setHudActive(false)
        }
        mainHandler.removeCallbacksAndMessages(null)
        val bridgeToClose = extModeBridge
        extModeBridge = null
        bridgeToClose?.markClosing()
        if (bridgeToClose != null) {
            ioExecutor.execute { bridgeToClose.close() }
        }
        val engineToClose = engine
        engine = null
        dbExecutor.execute {
            engineToClose?.close()
            EncryptedUserDb.closeSessionCache()
            EmailHistoryStore.clearKeyCache()
            PinnedClipboardStore.clearKeyCache()
        }
        ioExecutor.shutdown()
        dbExecutor.shutdown()
        super.onDestroy()
    }

    private fun applyCandidateBarSizing() {
        if (!::candidateBar.isInitialized) return
        candidateBar.applyCandidateFontSp(prefs.candidateFontSp)
        val targetH = candidateBar.recommendedHeightPx()
        val lp = candidateBar.layoutParams
        if (lp != null && lp.height != targetH) {
            lp.height = targetH
            candidateBar.layoutParams = lp
        }
    }

    private fun updateVoiceBarState(state: Int, customMessage: String? = null) {
        if (!::voiceBar.isInitialized || !::topToolbar.isInitialized) return
        val wasVoiceVisible = voiceBar.visibility == View.VISIBLE
        voiceBar.updateState(state, customMessage)
        val voiceOpen = (state != VoiceContract.STATE_IDLE || !customMessage.isNullOrEmpty())
        if (!voiceOpen) {
            if (wasVoiceVisible) {
                // Keep TopToolbar (Clipboard / TradSimp / Voice / Settings) visible immediately
                // after manually exiting voice even when toolbarAutoCollapse=true on an empty field.
                voiceJustUsedInSession = true
            }
            voiceTempShowKeyboard = false
            closeVoiceEngineSwitchPanel()
        }
        if (::perfHud.isInitialized) {
            val tag = when (state) {
                VoiceContract.STATE_LOADING -> "載入中"
                VoiceContract.STATE_LISTENING -> "聆聽中"
                VoiceContract.STATE_TRANSCRIBING -> "轉寫中"
                VoiceContract.STATE_PAUSED_MANUAL -> "已暫停"
                else -> "待機"
            }
            perfHud.setVoiceStateTag(tag)
        }
        if (::keyboardView.isInitialized) {
            keyboardView.suppressKeySound = voiceOpen ||
                state == VoiceContract.STATE_LOADING ||
                state == VoiceContract.STATE_LISTENING ||
                state == VoiceContract.STATE_TRANSCRIBING
        }
        applyVoiceLayoutMode(voiceOpen)
    }

    private fun applyVoiceLayoutMode(voiceOpen: Boolean) {
        if (!::topHeaderStack.isInitialized || !::bodyStack.isInitialized) return
        if (::keyboardView.isInitialized) {
            keyboardView.suppressKeySound = voiceOpen ||
                (::voiceController.isInitialized && voiceController.isActiveListeningOrTranscribing)
        }
        // Compact Voice Mode (default ON): hides full 5-row keyboard during voice,
        // expands CandidateBar to 2 full rows of large cards, and shows sleek 42dp quick strip!
        val useCompactVoice = voiceOpen && prefs.voiceCompactMode && !voiceTempShowKeyboard && !voiceEngineSwitchOpen
        bodyStack.visibility = if (useCompactVoice) View.GONE else View.VISIBLE
        if (::compactVoiceStrip.isInitialized) {
            compactVoiceStrip.visibility = if (useCompactVoice) View.VISIBLE else View.GONE
        }
        if (::candidateBar.isInitialized) {
            candidateBar.setTwoRowMode(useCompactVoice)
            applyCandidateBarSizing()
        }
        syncChromeVisibility()
    }

    /**
     * Central Smart Auto-Collapse controller for CandidateBar and TopToolbar:
     *  - CandidateBar collapses cleanly to GONE when empty (eliminating dead whitespace above Row 1)
     *    and pops open automatically when candidates, predictions, trackpad, or clear-all appear.
     *  - TopToolbar collapses cleanly on idle empty fields when toolbarAutoCollapse=true, and expands
     *    immediately upon copied text, active typing, status/undo, or any active tool/security badge.
     */
    private fun syncChromeVisibility() {
        if (!::topHeaderStack.isInitialized || !::candidateBar.isInitialized) return
        val voiceOpen = ((::voiceController.isInitialized && voiceController.isOpen) ||
            (::voiceBar.isInitialized && voiceBar.visibility == View.VISIBLE))

        val showToolbarNow = when {
            voiceOpen -> false
            !prefs.showTopToolbar -> false
            !prefs.toolbarAutoCollapse -> true
            else -> hasTypedInSession ||
                voiceJustUsedInSession ||
                hasActiveComposing ||
                topToolbar.hasActiveNotice() ||
                handwritingOpen ||
                clipboardPanelOpen ||
                translateModeActive ||
                resizeOverlayOpen ||
                manualIncognito ||
                armorActive
        }
        topHeaderStack.visibility = if (voiceOpen || showToolbarNow) View.VISIBLE else View.GONE
        topToolbar.visibility = if (showToolbarNow) View.VISIBLE else View.GONE

        val useCompactVoice = voiceOpen && prefs.voiceCompactMode && !voiceTempShowKeyboard && !voiceEngineSwitchOpen
        val voiceBarVisible = ::voiceBar.isInitialized && voiceBar.visibility == View.VISIBLE
        val voiceStateNow = if (::voiceController.isInitialized) voiceController.state else VoiceContract.STATE_IDLE
        if (::bopomofoPillScroll.isInitialized && bopomofoPillScroll.visibility == View.VISIBLE &&
            !SegmentEditUiHelper.shouldShowBopomofoPill(
                reading = currentReadingText,
                handwritingOpen = handwritingOpen,
                voiceBarVisible = voiceBarVisible,
                voiceState = voiceStateNow,
                compactVoiceActive = useCompactVoice,
            )
        ) {
            updateBopomofoReading("")
        }
        val showCandidatesNow = when {
            voiceEngineSwitchOpen -> false
            !prefs.showCandidateBar -> false
            useCompactVoice -> true
            !prefs.candidateAutoCollapse -> true
            else -> candidateBar.hasDisplayContent()
        }
        candidateBar.visibility = if (showCandidatesNow) View.VISIBLE else View.GONE
        syncVoicePunctPromptStrip(voiceOpen)
    }

    private fun obtainBopomofoChip(index: Int): TextView {
        if (bopomofoChips.isNotEmpty() && bopomofoChips[0].parent !== bopomofoPillContainer) {
            bopomofoChips.clear()
            bopomofoPillContainer.removeAllViews()
            lastBopomofoRenderKey = ""
            lastBopomofoChipCount = 0
        }
        if (index < bopomofoChips.size) return bopomofoChips[index]
        val d = resources.displayMetrics.density
        val clampedScale = resources.configuration.fontScale.coerceIn(1.0f, 1.15f)
        val tv = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f * clampedScale)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            includeFontPadding = false
            setPadding((5f * d).toInt(), (1.5f * d).toInt(), (5f * d).toInt(), (1.5f * d).toInt())
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = 6f * d
            }
            setOnClickListener { v ->
                (v.tag as? Int)?.let { handleSyllableChipTap(it) }
            }
        }
        bopomofoPillContainer.addView(
            tv,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        bopomofoChips.add(tv)
        return tv
    }

    private fun handleSyllableChipTap(syllableIndex: Int) {
        if (!hasActiveComposing || !prefs.zhuyinSegmentEditEnabled || currentSyllableCount < 2) return
        val target = syllableIndex.coerceIn(0, currentSyllableCount)
        val resp = engine?.processKey(
            NativeCoreEngine.KEY_MOVE_CURSOR,
            NativeCoreEngine.MOVE_CURSOR_JUMP_BASE + target,
        )
        if (resp != null && resp.consumed) {
            applyEngineResponse(resp)
        }
    }

    private fun syncPrecedingContextForFirstKey(isZhuyinMode: Boolean) {
        if (hasActiveComposing) return
        val eng = engine ?: return
        if (!SegmentEditUiHelper.canSyncLocalPrecedingContext(
                hasActiveComposing = hasActiveComposing,
                isZhuyinMode = isZhuyinMode,
                isPasswordField = isPasswordField,
                armorActive = armorActive,
                learningBlocked = isLearningBlocked(),
            )
        ) {
            eng.setPrecedingContext("")
            return
        }
        val canReadExternalEditor = SegmentEditUiHelper.shouldReadPrecedingContext(
            hasActiveComposing = hasActiveComposing,
            isZhuyinMode = isZhuyinMode,
            featureEnabled = prefs.zhuyinFirstSymbolContextAssoc,
            isPasswordField = isPasswordField,
            armorActive = armorActive,
            learningBlocked = isLearningBlocked(),
        )
        val rawBefore = if (translateModeActive) {
            translateSourceBuf.takeLast(6).toString()
        } else if (lastCommittedTailValid) {
            lastCommittedTail
        } else if (canReadExternalEditor) {
            currentInputConnection?.getTextBeforeCursor(6, 0)?.toString().orEmpty().also {
                lastCommittedTail = if (it.length > 6) it.takeLast(6) else it
                lastCommittedTailValid = true
            }
        } else {
            ""
        }
        eng.setPrecedingContext(rawBefore)
    }

    private fun updateBopomofoReading(
        reading: String,
        segmentedReading: String = "",
        syllableCount: Int = 0,
        activeCursor: Int = 0,
        segmentEditActive: Boolean = false,
    ) {
        currentReadingText = reading
        if (::keyboardView.isInitialized) {
            keyboardView.setActiveBopomofoReading(reading)
        }
        if (!::bopomofoPillScroll.isInitialized) return
        val voiceBarVisible = ::voiceBar.isInitialized && voiceBar.visibility == View.VISIBLE
        val voiceStateNow = if (::voiceController.isInitialized) voiceController.state else VoiceContract.STATE_IDLE
        val voiceOpenNow = (::voiceController.isInitialized && voiceController.isOpen) || voiceBarVisible
        val useCompactVoice = voiceOpenNow && prefs.voiceCompactMode && !voiceTempShowKeyboard && !voiceEngineSwitchOpen
        val shouldShow = SegmentEditUiHelper.shouldShowBopomofoPill(
            reading = reading,
            handwritingOpen = handwritingOpen,
            voiceBarVisible = voiceBarVisible,
            voiceState = voiceStateNow,
            compactVoiceActive = useCompactVoice,
        )
        if (!shouldShow) {
            restoreBopomofoPillNormalBorder()
            val wasVisible = bopomofoPillScroll.visibility == View.VISIBLE
            if (bopomofoPillScroll.visibility != View.INVISIBLE) {
                bopomofoPillScroll.visibility = View.INVISIBLE
            }
            lastBopomofoRenderKey = ""
            lastBopomofoChipCount = 0
            for (chip in bopomofoChips) {
                if (chip.visibility != View.GONE) chip.visibility = View.GONE
            }
            if (wasVisible && ::bopomofoOverlayBar.isInitialized) {
                bopomofoPillContainer.requestLayout()
                bopomofoPillScroll.requestLayout()
                bopomofoPillScroll.invalidate()
                bopomofoOverlayBar.requestLayout()
                bopomofoOverlayBar.invalidate()
            }
            return
        }

        val syllables = SegmentEditUiHelper.parseSegmentedReading(segmentedReading, reading)
        if (syllables.isEmpty()) return
        val interactive = syllables.size >= 2 && syllableCount >= 2 && prefs.zhuyinSegmentEditEnabled
        val renderKey = buildString {
            append(interactive).append('|').append(syllableCount).append('|')
            append(activeCursor).append('|').append(segmentEditActive).append('|')
            for (s in syllables) append(s).append('|')
        }
        if (renderKey == lastBopomofoRenderKey && bopomofoPillScroll.visibility == View.VISIBLE) {
            return
        }
        val wasVisible = (bopomofoPillScroll.visibility == View.VISIBLE)
        lastBopomofoRenderKey = renderKey
        val p = activePaletteCache

        if (!interactive) {
            val chip = obtainBopomofoChip(0)
            if (chip.text != reading) chip.text = reading
            chip.tag = null
            chip.isClickable = false
            (chip.background as? GradientDrawable)?.setColor(Color.TRANSPARENT)
            chip.setTextColor(p.keyMainText)
            if (chip.visibility != View.VISIBLE) chip.visibility = View.VISIBLE
            for (i in 1 until bopomofoChips.size) {
                if (bopomofoChips[i].visibility != View.GONE) bopomofoChips[i].visibility = View.GONE
            }
        } else {
            var activeChipView: TextView? = null
            for (i in syllables.indices) {
                val chip = obtainBopomofoChip(i)
                val sym = syllables[i]
                if (chip.text != sym) chip.text = sym
                val isActive = segmentEditActive && i == activeCursor
                val isCommitted = i < syllableCount
                chip.tag = if (isCommitted) i else null
                chip.isClickable = isCommitted
                (chip.background as? GradientDrawable)?.setColor(if (isActive) p.accentBg else Color.TRANSPARENT)
                chip.setTextColor(
                    when {
                        isActive -> p.accentText
                        isCommitted -> p.keyMainText
                        else -> p.keySubText
                    },
                )
                if (chip.visibility != View.VISIBLE) chip.visibility = View.VISIBLE
                if (isActive) activeChipView = chip
            }
            for (i in syllables.size until bopomofoChips.size) {
                if (bopomofoChips[i].visibility != View.GONE) bopomofoChips[i].visibility = View.GONE
            }
            if (activeChipView != null) {
                val targetView = activeChipView
                bopomofoPillScroll.post {
                    val left = targetView.left
                    val right = targetView.right
                    val curX = bopomofoPillScroll.scrollX
                    val viewW = bopomofoPillScroll.width
                    if (viewW > 0) {
                        if (left < curX) {
                            bopomofoPillScroll.smoothScrollTo(left, 0)
                        } else if (right > curX + viewW) {
                            bopomofoPillScroll.smoothScrollTo(right - viewW, 0)
                        }
                    }
                }
            }
        }

        if (!wasVisible) {
            bopomofoPillScroll.scrollTo(0, 0)
            bopomofoPillScroll.visibility = View.VISIBLE
        }
        val chipCountChanged = syllables.size != lastBopomofoChipCount
        if (chipCountChanged) {
            lastBopomofoChipCount = syllables.size
        }
        bopomofoPillContainer.requestLayout()
        bopomofoPillScroll.requestLayout()
        bopomofoPillScroll.invalidate()
        if (::bopomofoOverlayBar.isInitialized) {
            bopomofoOverlayBar.requestLayout()
            bopomofoOverlayBar.invalidate()
        }
    }

    private fun restoreBopomofoPillNormalBorder() {
        mainHandler.removeCallbacks(bopomofoPillAlertResetRunnable)
        bopomofoPillShakeAnimator?.cancel()
        bopomofoPillShakeAnimator = null
        bopomofoPillAlertActive = false
        if (!::bopomofoPillScroll.isInitialized) return
        bopomofoPillScroll.translationX = 0f
        val borderPx = (1f * resources.displayMetrics.density).toInt().coerceAtLeast(1)
        val pillColors = SegmentEditUiHelper.resolveBopomofoPillColors(activePaletteCache)
        (bopomofoPillScroll.background as? GradientDrawable)?.apply {
            setColor(pillColors.fillColor)
            setStroke(borderPx, pillColors.borderColor)
        }
        bopomofoPillScroll.invalidate()
    }

    private fun flashBopomofoPillInvalidBorder() {
        if (!::bopomofoPillScroll.isInitialized || bopomofoPillScroll.visibility != View.VISIBLE) return
        mainHandler.removeCallbacks(bopomofoPillAlertResetRunnable)
        bopomofoPillShakeAnimator?.cancel()
        bopomofoPillAlertActive = true
        val d = resources.displayMetrics.density
        val alertStrokePx = (2.5f * d).toInt().coerceAtLeast(3)
        val alertColors = SegmentEditUiHelper.resolveBopomofoPillAlertColors(activePaletteCache)
        (bopomofoPillScroll.background as? GradientDrawable)?.apply {
            setColor(alertColors.fillColor)
            setStroke(alertStrokePx, alertColors.borderColor)
        }
        val amp = 4.5f * d
        bopomofoPillShakeAnimator = android.animation.ObjectAnimator.ofFloat(
            bopomofoPillScroll,
            View.TRANSLATION_X,
            0f,
            -amp,
            amp,
            -amp * 0.65f,
            amp * 0.65f,
            0f,
        ).apply {
            duration = 240L
            start()
        }
        bopomofoPillScroll.invalidate()
        mainHandler.postDelayed(
            bopomofoPillAlertResetRunnable,
            SegmentEditUiHelper.BOPOMOFO_PILL_ALERT_DURATION_MS,
        )
    }

    private fun triggerInvalidZhuyinSyllableAlerts() {
        if (isPasswordField) return
        val voiceBarVisible = ::voiceBar.isInitialized && voiceBar.visibility == View.VISIBLE
        val voiceActive = voiceBarVisible &&
            ::voiceController.isInitialized &&
            (voiceController.state == VoiceContract.STATE_LISTENING ||
                voiceController.state == VoiceContract.STATE_TRANSCRIBING)
        if (::keyboardView.isInitialized) {
            keyboardView.triggerInvalidSyllableAlert(suppressSound = voiceActive)
        }
        if (prefs.zhuyinInvalidAlertFlash) {
            flashBopomofoPillInvalidBorder()
        }
    }

    private fun markTypedInSession() {
        if (!hasTypedInSession) {
            hasTypedInSession = true
            syncChromeVisibility()
        }
    }

    private fun toggleIncognitoMode() {
        manualIncognito = !manualIncognito
        val blocked = isLearningBlocked()
        if (blocked) {
            clearDevTouchLabSession()
            mainHandler.removeCallbacks(typingStitchFlushRunnable)
            autoDictLearner.clearAll()
            resetPixelBoardSession(dismissOverlay = true)
        }
        engine?.setArmorMode(blocked)
        if (blocked) engine?.setPrecedingContext("")
        if (::clipboardMgr.isInitialized) {
            clipboardMgr.setArmorPaused(blocked)
        }
        if (::keyboardView.isInitialized) {
            keyboardView.setIncognitoActive(manualIncognito)
        }
        if (::topToolbar.isInitialized) {
            topToolbar.setIncognitoActive(manualIncognito)
            topToolbar.showStatus(
                if (manualIncognito) {
                    AppI18n.t("incognito.status.on", "隱身模式已開啟：停止學習詞頻與剪貼紀錄")
                } else {
                    AppI18n.t("incognito.status.off", "隱身模式已關閉")
                },
            )
        }
        syncImeWindowSecurityFlags()
        syncChromeVisibility()
    }

    private fun updateResizeReadoutText() {
        if (!::resizeReadoutPill.isInitialized) return
        resizeReadoutPill.text = KeyboardResizeOverlayView.formatReadout(
            prefs.heightPercent,
            prefs.bottomOffsetDp,
            prefs.sideMarginLeftDp,
            prefs.sideMarginRightDp,
        )
    }

    private fun openResizeOverlay() {
        if (!::resizeOverlay.isInitialized) return
        if (::voiceController.isInitialized && voiceController.isOpen) {
            voiceController.killSession("open_resize")
        }
        if (::voiceBar.isInitialized && voiceBar.visibility == View.VISIBLE) {
            updateVoiceBarState(VoiceContract.STATE_IDLE)
        }
        closeVoiceModelPromptPanel()
        closeVoiceEngineSwitchPanel()
        closeHandwritingPad()
        closeClipboardPanel()
        closeEmojiPanel()

        // Auto-detect active layout mode (Normal / One-Handed / Floating) so tapping
        // [↕ 尺寸] in the comma quick-flick menu or shortcut ALWAYS resizes the active mode
        // directly without forcing the user back to Normal mode!
        when (KeyboardLayoutModeMath.resolveResizeTarget(effectiveLayoutMode())) {
            KeyboardLayoutModeMath.ResizeTarget.ONE_HANDED,
            KeyboardLayoutModeMath.ResizeTarget.FLOATING,
            -> {
                setFloatingResizeOpen(!floatingResizeOpen)
                return
            }
            KeyboardLayoutModeMath.ResizeTarget.NORMAL -> Unit
        }

        resizeOverlayOpen = true
        syncBodyPanelHeights(keyboardView.desiredHeightPx())
        resizeOverlay.startSession(
            prefs.heightPercent,
            prefs.bottomOffsetDp,
            prefs.sideMarginLeftDp,
            prefs.sideMarginRightDp,
        )
        updateResizeReadoutText()
        if (::resizeReadoutBar.isInitialized) {
            resizeReadoutBar.visibility = View.VISIBLE
        }
        resizeOverlay.visibility = View.VISIBLE
        syncChromeVisibility()
    }

    private fun effectiveLayoutMode(): KeyboardLayoutModeMath.EffectiveLayoutMode =
        KeyboardLayoutModeMath.resolveEffectiveMode(
            oneHandedMode = prefs.oneHandedMode,
            floatingModeEnabled = prefs.floatingModeEnabled,
            fullScreenHandwritingActive = fullScreenHandwriting && handwritingOpen,
        )

    private fun applyRootContainerSurfaceStyle(
        palette: ImeThemePalette,
        eff: KeyboardLayoutModeMath.EffectiveLayoutMode,
    ) {
        if (!::rootContainer.isInitialized) return
        val isFloating = (eff == KeyboardLayoutModeMath.EffectiveLayoutMode.FLOATING)
        if (lastSurfaceIsFloating == isFloating && lastSurfacePalette == palette) return
        lastSurfaceIsFloating = isFloating
        lastSurfacePalette = palette
        val d = resources.displayMetrics.density
        if (isFloating) {
            val radiusPx = 18f * d
            val borderColor = if (palette.isDark) Color.argb(95, 255, 255, 255) else Color.argb(42, 15, 118, 110)
            rootContainer.background = GradientDrawable().apply {
                cornerRadius = radiusPx
                setColor(palette.imeBg)
                setStroke((1.2f * d).toInt().coerceAtLeast(1), borderColor)
            }
            rootContainer.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
                }
            }
            rootContainer.clipToOutline = true
            rootContainer.elevation = 10f * d
        } else {
            rootContainer.setBackgroundColor(palette.imeBg)
            rootContainer.clipToOutline = false
            rootContainer.outlineProvider = ViewOutlineProvider.BACKGROUND
            rootContainer.elevation = 0f
        }
    }

    private fun persistFloatingOffsets() {
        val d = resources.displayMetrics.density.coerceAtLeast(0.5f)
        val offXDp = (liveFloatingOffsetXPxF / d).toInt().coerceIn(
            KeyboardWanderPrefs.FLOATING_OFFSET_X_MIN_DP,
            KeyboardWanderPrefs.FLOATING_OFFSET_X_MAX_DP,
        )
        val offYDp = (liveFloatingOffsetYPxF / d).toInt().coerceIn(
            KeyboardWanderPrefs.FLOATING_OFFSET_Y_MIN_DP,
            KeyboardWanderPrefs.FLOATING_OFFSET_Y_MAX_DP,
        )
        prefs = prefs.copy(floatingOffsetXDp = offXDp, floatingOffsetYDp = offYDp)
        ioExecutor.execute {
            KeyboardWanderPrefs.updateAtomic(this@KeyboardWanderImeService) { cur ->
                cur.copy(floatingOffsetXDp = offXDp, floatingOffsetYDp = offYDp)
            }
        }
    }

    private fun setFloatingResizeOpen(open: Boolean) {
        val eff = effectiveLayoutMode()
        val isOneHanded = (eff == KeyboardLayoutModeMath.EffectiveLayoutMode.ONE_HANDED_LEFT ||
            eff == KeyboardLayoutModeMath.EffectiveLayoutMode.ONE_HANDED_RIGHT)
        val dockLeft = (eff == KeyboardLayoutModeMath.EffectiveLayoutMode.ONE_HANDED_LEFT)
        floatingResizeOpen = open
        if (open) {
            liveFloatingWidthPctF = prefs.floatingWidthPercent.toFloat()
            liveOneHandedWidthPctF = prefs.oneHandedWidthPercent.toFloat()
            liveFloatingHeightPctF = (if (isOneHanded) prefs.oneHandedHeightPercent else prefs.floatingHeightPercent).toFloat()
            if (::floatingResizeOverlay.isInitialized) {
                floatingResizeOverlay.setModeStyle(isOneHanded = isOneHanded, dockLeft = dockLeft)
                floatingResizeOverlay.updateReadout(
                    widthPercent = if (isOneHanded) prefs.oneHandedWidthPercent else prefs.floatingWidthPercent,
                    heightPercent = if (isOneHanded) prefs.oneHandedHeightPercent else prefs.floatingHeightPercent,
                    triggerHapticOnNewLimit = false,
                )
                floatingResizeOverlay.visibility = View.VISIBLE
            }
            syncFloatingResizeOverlayBounds()
        } else {
            if (::floatingResizeOverlay.isInitialized) {
                floatingResizeOverlay.visibility = View.GONE
            }
        }
        if (::floatingHandleBar.isInitialized) {
            floatingHandleBar.setResizeModeActive(open && !isOneHanded)
        }
        if (::oneHandedRail.isInitialized) {
            oneHandedRail.setResizeModeActive(open && isOneHanded)
        }
        if (::imeWindowRoot.isInitialized) {
            imeWindowRoot.requestLayout()
        }
    }

    private fun closeFloatingResizeOverlay() {
        if (floatingResizeOpen || (::floatingResizeOverlay.isInitialized && floatingResizeOverlay.visibility == View.VISIBLE)) {
            setFloatingResizeOpen(false)
        }
    }

    private fun applyOneHandedSizeValues(
        newWidthPct: Int,
        newHeightPct: Int,
        persist: Boolean,
        resetFloatAccumulators: Boolean = true,
    ) {
        val clampedW = newWidthPct.coerceIn(
            KeyboardWanderPrefs.ONE_HANDED_WIDTH_MIN,
            KeyboardWanderPrefs.ONE_HANDED_WIDTH_MAX,
        )
        val clampedH = newHeightPct.coerceIn(
            KeyboardWanderPrefs.HEIGHT_MIN_PERCENT,
            KeyboardWanderPrefs.HEIGHT_MAX_PERCENT,
        )
        if (resetFloatAccumulators) {
            liveOneHandedWidthPctF = clampedW.toFloat()
            liveFloatingHeightPctF = clampedH.toFloat()
        }
        val sizeChanged = (prefs.oneHandedWidthPercent != clampedW || prefs.oneHandedHeightPercent != clampedH)
        prefs = prefs.copy(oneHandedWidthPercent = clampedW, oneHandedHeightPercent = clampedH)
        if (::floatingResizeOverlay.isInitialized) {
            floatingResizeOverlay.updateReadout(clampedW, clampedH, triggerHapticOnNewLimit = !resetFloatAccumulators)
        }
        if (sizeChanged || resetFloatAccumulators || persist) {
            if (::keyboardView.isInitialized) {
                keyboardView.applyPrefs(prefs)
                syncBodyPanelHeights(keyboardView.desiredHeightPx())
            }
            applyLayoutModeChrome(force = true)
            syncFloatingResizeOverlayBounds()
        }
        if (persist) {
            ioExecutor.execute {
                KeyboardWanderPrefs.updateAtomic(this@KeyboardWanderImeService) { cur ->
                    cur.copy(oneHandedWidthPercent = clampedW, oneHandedHeightPercent = clampedH)
                }
            }
        }
    }

    private fun applyFloatingSizeValues(
        newWidthPct: Int,
        newHeightPct: Int,
        persist: Boolean,
        resetFloatAccumulators: Boolean = true,
    ) {
        val clampedW = newWidthPct.coerceIn(
            KeyboardWanderPrefs.FLOATING_WIDTH_MIN,
            KeyboardWanderPrefs.FLOATING_WIDTH_MAX,
        )
        val clampedH = newHeightPct.coerceIn(
            KeyboardWanderPrefs.HEIGHT_MIN_PERCENT,
            KeyboardWanderPrefs.HEIGHT_MAX_PERCENT,
        )
        if (resetFloatAccumulators) {
            liveFloatingWidthPctF = clampedW.toFloat()
            liveFloatingHeightPctF = clampedH.toFloat()
        }
        val sizeChanged = (prefs.floatingWidthPercent != clampedW || prefs.floatingHeightPercent != clampedH)
        prefs = prefs.copy(floatingWidthPercent = clampedW, floatingHeightPercent = clampedH)
        if (::floatingResizeOverlay.isInitialized) {
            floatingResizeOverlay.updateReadout(clampedW, clampedH, triggerHapticOnNewLimit = !resetFloatAccumulators)
        }
        if (sizeChanged || resetFloatAccumulators || persist) {
            if (::keyboardView.isInitialized) {
                keyboardView.applyPrefs(prefs)
                syncBodyPanelHeights(keyboardView.desiredHeightPx())
            }
            updateFloatingLayoutPosition(clampOffsets = true)
            syncFloatingResizeOverlayBounds()
        }
        if (persist) {
            ioExecutor.execute {
                KeyboardWanderPrefs.updateAtomic(this@KeyboardWanderImeService) { cur ->
                    cur.copy(floatingWidthPercent = clampedW, floatingHeightPercent = clampedH)
                }
            }
        }
    }

    private fun syncFloatingResizeOverlayBounds() {
        if (!floatingResizeOpen || !::floatingResizeOverlay.isInitialized || !::rootContainer.isInitialized || !::imeStack.isInitialized) return
        val cardW = rootContainer.width
        val cardH = rootContainer.height
        if (cardW <= 0 || cardH <= 0) return
        val left = rootContainerLeftInWindow()
        val top = rootContainerTopInWindow()
        val lp = (floatingResizeOverlay.layoutParams as? FrameLayout.LayoutParams)
            ?: FrameLayout.LayoutParams(cardW, cardH, Gravity.TOP or Gravity.START)
        if (lp.width != cardW || lp.height != cardH || lp.leftMargin != left || lp.topMargin != top) {
            lp.width = cardW
            lp.height = cardH
            lp.gravity = Gravity.TOP or Gravity.START
            lp.leftMargin = left
            lp.topMargin = top
            floatingResizeOverlay.post {
                floatingResizeOverlay.layoutParams = lp
            }
        }
    }

    private fun applyImeWindowFloatingBounds(isFloating: Boolean) {
        val imeWin = window?.window
        if (imeWin != null && lastWindowIsFloating != isFloating) {
            lastWindowIsFloating = isFloating
            imeWin.setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                if (isFloating) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            imeWin.setGravity(if (isFloating) Gravity.FILL else Gravity.BOTTOM)
        }
        // Crucial for Android 15–17 / HyperOS: expand android.R.id.inputArea & imeWindowRoot to full height
        // so floating cards are never pinned at the bottom or clipped beneath the navigation bar.
        val wantH = if (isFloating) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT
        imeWindowRoot.layoutParams?.let { rootLp ->
            if (rootLp.height != wantH) {
                rootLp.height = wantH
                imeWindowRoot.layoutParams = rootLp
            }
        }
        var ancestor = imeWindowRoot.parent as? View
        var hops = 0
        while (ancestor != null && hops < 3) {
            val lp = ancestor.layoutParams
            if (lp != null && lp.height != wantH &&
                (ancestor.id == android.R.id.inputArea || hops == 0)
            ) {
                lp.height = wantH
                ancestor.layoutParams = lp
            }
            if (ancestor.id == android.R.id.inputArea) break
            ancestor = ancestor.parent as? View
            hops++
        }
    }

    private fun updateFloatingLayoutPosition(clampOffsets: Boolean) {
        if (!::imeWindowRoot.isInitialized || !::imeStack.isInitialized) return
        val d = resources.displayMetrics.density
        val winW = if (imeWindowRoot.width > 0) imeWindowRoot.width else resources.displayMetrics.widthPixels
        val estCardH = if (imeStack.height > 0) imeStack.height else (340f * d).toInt()
        val liveNavBottom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && systemNavBottomPx == 0) {
            imeWindowRoot.rootWindowInsets?.getInsets(
                WindowInsets.Type.navigationBars() or
                    WindowInsets.Type.displayCutout() or
                    WindowInsets.Type.mandatorySystemGestures(),
            )?.bottom ?: 0
        } else {
            systemNavBottomPx
        }
        val safeBottom = liveNavBottom + (4f * d).toInt()
        if (liveFloatingOffsetYPxF < 0f) {
            liveFloatingOffsetYPxF = 0f
        }
        val rootExpanded = imeWindowRoot.height >= estCardH + safeBottom + (80f * d).toInt()
        val winH = if (rootExpanded) imeWindowRoot.height else resources.displayMetrics.heightPixels
        val availW = (winW - systemCutoutLeftPx - systemCutoutRightPx).coerceAtLeast(1)
        val cardW = KeyboardLayoutModeMath.computeFloatingWidthPx(
            availableWidthPx = availW,
            widthPercent = prefs.floatingWidthPercent,
            minCardWidthPx = (240f * d).toInt(),
        )
        val placement = KeyboardLayoutModeMath.computeFloatingPlacement(
            windowWidthPx = winW,
            windowHeightPx = winH,
            safeLeftPx = systemCutoutLeftPx,
            safeTopPx = systemStatusTopPx,
            safeRightPx = systemCutoutRightPx,
            safeBottomPx = safeBottom,
            cardWidthPx = cardW,
            cardHeightPx = estCardH,
            offsetXPx = liveFloatingOffsetXPxF.toInt(),
            offsetYPx = liveFloatingOffsetYPxF.toInt(),
        )
        if (clampOffsets && rootExpanded) {
            if (placement.clampedOffsetXPx != liveFloatingOffsetXPxF.toInt()) {
                liveFloatingOffsetXPxF = placement.clampedOffsetXPx.toFloat()
            }
            if (placement.clampedOffsetYPx != liveFloatingOffsetYPxF.toInt()) {
                liveFloatingOffsetYPxF = placement.clampedOffsetYPx.toFloat()
            }
        }
        val wantBottomMargin = (safeBottom + placement.clampedOffsetYPx).coerceAtLeast(safeBottom)
        val lp = (imeStack.layoutParams as? FrameLayout.LayoutParams)
            ?: FrameLayout.LayoutParams(cardW, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START)
        if (lp.width != cardW ||
            lp.gravity != (Gravity.BOTTOM or Gravity.START) ||
            lp.leftMargin != placement.leftPx ||
            lp.topMargin != 0 ||
            lp.rightMargin != 0 ||
            lp.bottomMargin != wantBottomMargin
        ) {
            lp.width = cardW
            lp.height = FrameLayout.LayoutParams.WRAP_CONTENT
            lp.gravity = Gravity.BOTTOM or Gravity.START
            lp.leftMargin = placement.leftPx
            lp.topMargin = 0
            lp.rightMargin = 0
            lp.bottomMargin = wantBottomMargin
            imeStack.layoutParams = lp
        }
    }

    private fun applyLayoutModeChrome(force: Boolean = false) {
        if (!::imeWindowRoot.isInitialized || !::imeStack.isInitialized || !::rootContainer.isInitialized) return
        val eff = effectiveLayoutMode()
        val modeChanged = (eff != lastEffectiveLayoutMode)
        if (!force && !modeChanged && eff == KeyboardLayoutModeMath.EffectiveLayoutMode.NORMAL) {
            if (rootContainer.paddingLeft != systemCutoutLeftPx || rootContainer.paddingRight != systemCutoutRightPx) {
                rootContainer.setPadding(systemCutoutLeftPx, 0, systemCutoutRightPx, 0)
            }
            if (::bopomofoOverlayBar.isInitialized &&
                (bopomofoOverlayBar.paddingLeft != systemCutoutLeftPx || bopomofoOverlayBar.paddingRight != systemCutoutRightPx)
            ) {
                bopomofoOverlayBar.setPadding(systemCutoutLeftPx, 0, systemCutoutRightPx, 0)
            }
            return
        }
        lastEffectiveLayoutMode = eff
        val d = resources.displayMetrics.density
        val isFloating = (eff == KeyboardLayoutModeMath.EffectiveLayoutMode.FLOATING)
        val isOneHanded = (eff == KeyboardLayoutModeMath.EffectiveLayoutMode.ONE_HANDED_LEFT ||
            eff == KeyboardLayoutModeMath.EffectiveLayoutMode.ONE_HANDED_RIGHT)

        if (::topToolbar.isInitialized) {
            topToolbar.setOneHandedActive(isOneHanded)
            topToolbar.setFloatingActive(isFloating)
        }

        // Full-screen transparent window ONLY in floating mode (split-screen & HyperOS safe via MATCH_PARENT + inputArea)
        applyImeWindowFloatingBounds(isFloating)
        if (!isFloating && !isOneHanded) {
            closeFloatingResizeOverlay()
        }

        val wantHandleVis = if (isFloating) View.VISIBLE else View.GONE
        if (::floatingHandleBar.isInitialized && floatingHandleBar.visibility != wantHandleVis) {
            floatingHandleBar.visibility = wantHandleVis
        }
        applyRootContainerSurfaceStyle(activePaletteCache, eff)

        when (eff) {
            KeyboardLayoutModeMath.EffectiveLayoutMode.NORMAL -> {
                if (rootContainer.paddingLeft != systemCutoutLeftPx || rootContainer.paddingRight != systemCutoutRightPx) {
                    rootContainer.setPadding(systemCutoutLeftPx, 0, systemCutoutRightPx, 0)
                }
                if (::bopomofoOverlayBar.isInitialized) {
                    if (bopomofoOverlayBar.paddingLeft != systemCutoutLeftPx || bopomofoOverlayBar.paddingRight != systemCutoutRightPx) {
                        bopomofoOverlayBar.setPadding(systemCutoutLeftPx, 0, systemCutoutRightPx, 0)
                    }
                    val blp = bopomofoOverlayBar.layoutParams as? LinearLayout.LayoutParams
                    if (blp != null && (blp.leftMargin != 0 || blp.rightMargin != 0)) {
                        blp.leftMargin = 0
                        blp.rightMargin = 0
                        bopomofoOverlayBar.layoutParams = blp
                    }
                }
                if (::oneHandedRail.isInitialized && oneHandedRail.visibility != View.GONE) {
                    oneHandedRail.visibility = View.GONE
                }
                val rcLp = rootContainer.layoutParams as? LinearLayout.LayoutParams
                if (rcLp != null && rcLp.width != LinearLayout.LayoutParams.MATCH_PARENT) {
                    rcLp.width = LinearLayout.LayoutParams.MATCH_PARENT
                    rootContainer.layoutParams = rcLp
                }
                val lp = (imeStack.layoutParams as? FrameLayout.LayoutParams)
                    ?: FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM,
                    )
                if (lp.width != FrameLayout.LayoutParams.MATCH_PARENT ||
                    lp.gravity != Gravity.BOTTOM ||
                    lp.leftMargin != 0 || lp.topMargin != 0 || lp.rightMargin != 0 || lp.bottomMargin != 0
                ) {
                    lp.width = FrameLayout.LayoutParams.MATCH_PARENT
                    lp.height = FrameLayout.LayoutParams.WRAP_CONTENT
                    lp.gravity = Gravity.BOTTOM
                    lp.setMargins(0, 0, 0, 0)
                    imeStack.layoutParams = lp
                }
            }
            KeyboardLayoutModeMath.EffectiveLayoutMode.ONE_HANDED_LEFT,
            KeyboardLayoutModeMath.EffectiveLayoutMode.ONE_HANDED_RIGHT,
            -> {
                val dockLeft = (eff == KeyboardLayoutModeMath.EffectiveLayoutMode.ONE_HANDED_LEFT)
                if (rootContainer.paddingLeft != 0 || rootContainer.paddingRight != 0) {
                    rootContainer.setPadding(0, 0, 0, 0)
                }
                val winW = if (imeWindowRoot.width > 0) imeWindowRoot.width else resources.displayMetrics.widthPixels
                val availW = (winW - systemCutoutLeftPx - systemCutoutRightPx).coerceAtLeast(1)
                val geo = KeyboardLayoutModeMath.computeOneHandedGeometry(
                    availableWidthPx = availW,
                    widthPercent = prefs.oneHandedWidthPercent,
                    minCardWidthPx = (248f * d).toInt(),
                    minRailWidthPx = (48f * d).toInt(),
                )
                val lp = (imeStack.layoutParams as? FrameLayout.LayoutParams)
                    ?: FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM,
                    )
                if (lp.width != FrameLayout.LayoutParams.MATCH_PARENT || lp.gravity != Gravity.BOTTOM ||
                    lp.leftMargin != systemCutoutLeftPx || lp.rightMargin != systemCutoutRightPx ||
                    lp.topMargin != 0 || lp.bottomMargin != 0
                ) {
                    lp.width = FrameLayout.LayoutParams.MATCH_PARENT
                    lp.height = FrameLayout.LayoutParams.WRAP_CONTENT
                    lp.gravity = Gravity.BOTTOM
                    lp.setMargins(systemCutoutLeftPx, 0, systemCutoutRightPx, 0)
                    imeStack.layoutParams = lp
                }
                if (::oneHandedDockRow.isInitialized && ::oneHandedRail.isInitialized) {
                    // Place rail and rootContainer side-by-side in oneHandedDockRow so
                    // oneHandedRail's MATCH_PARENT height ALWAYS equals rootContainer's exact height
                    // in the same measure pass (zero overhang when switching 5-row Zhuyin <-> 4-row 123!).
                    val wantFirstChild: View = if (dockLeft) rootContainer else oneHandedRail
                    if (oneHandedDockRow.childCount >= 2 && oneHandedDockRow.getChildAt(0) !== wantFirstChild) {
                        oneHandedDockRow.removeAllViews()
                        if (dockLeft) {
                            oneHandedDockRow.addView(rootContainer)
                            oneHandedDockRow.addView(oneHandedRail)
                        } else {
                            oneHandedDockRow.addView(oneHandedRail)
                            oneHandedDockRow.addView(rootContainer)
                        }
                    }
                    val wantCardW = if (geo.showRail) geo.cardWidthPx else LinearLayout.LayoutParams.MATCH_PARENT
                    val rcLp = (rootContainer.layoutParams as? LinearLayout.LayoutParams)
                        ?: LinearLayout.LayoutParams(wantCardW, LinearLayout.LayoutParams.WRAP_CONTENT)
                    if (rcLp.width != wantCardW || rcLp.height != LinearLayout.LayoutParams.WRAP_CONTENT) {
                        rcLp.width = wantCardW
                        rcLp.height = LinearLayout.LayoutParams.WRAP_CONTENT
                        rootContainer.layoutParams = rcLp
                    }
                    oneHandedRail.setDockedLeft(dockLeft)
                    val wantRailVis = if (geo.showRail) View.VISIBLE else View.GONE
                    if (oneHandedRail.visibility != wantRailVis) oneHandedRail.visibility = wantRailVis
                    val rlp = (oneHandedRail.layoutParams as? LinearLayout.LayoutParams)
                        ?: LinearLayout.LayoutParams(geo.railWidthPx, LinearLayout.LayoutParams.MATCH_PARENT)
                    if (rlp.width != geo.railWidthPx || rlp.height != LinearLayout.LayoutParams.MATCH_PARENT) {
                        rlp.width = geo.railWidthPx
                        rlp.height = LinearLayout.LayoutParams.MATCH_PARENT
                        oneHandedRail.layoutParams = rlp
                    }
                    val railSpace = if (geo.showRail) geo.railWidthPx else 0
                    if (::bopomofoOverlayBar.isInitialized) {
                        if (bopomofoOverlayBar.paddingLeft != 0 || bopomofoOverlayBar.paddingRight != 0) {
                            bopomofoOverlayBar.setPadding(0, 0, 0, 0)
                        }
                        val blp = bopomofoOverlayBar.layoutParams as? LinearLayout.LayoutParams
                        val wantBLeft = if (dockLeft) 0 else railSpace
                        val wantBRight = if (dockLeft) railSpace else 0
                        if (blp != null && (blp.leftMargin != wantBLeft || blp.rightMargin != wantBRight)) {
                            blp.leftMargin = wantBLeft
                            blp.rightMargin = wantBRight
                            bopomofoOverlayBar.layoutParams = blp
                        }
                    }
                }
                if (floatingResizeOpen && ::floatingResizeOverlay.isInitialized) {
                    floatingResizeOverlay.setModeStyle(isOneHanded = true, dockLeft = dockLeft)
                    floatingResizeOverlay.updateReadout(
                        prefs.oneHandedWidthPercent,
                        prefs.oneHandedHeightPercent,
                        triggerHapticOnNewLimit = false,
                    )
                    syncFloatingResizeOverlayBounds()
                }
            }
            KeyboardLayoutModeMath.EffectiveLayoutMode.FLOATING -> {
                if (rootContainer.paddingLeft != 0 || rootContainer.paddingRight != 0) {
                    rootContainer.setPadding(0, 0, 0, 0)
                }
                if (::bopomofoOverlayBar.isInitialized) {
                    if (bopomofoOverlayBar.paddingLeft != 0 || bopomofoOverlayBar.paddingRight != 0) {
                        bopomofoOverlayBar.setPadding(0, 0, 0, 0)
                    }
                    val blp = bopomofoOverlayBar.layoutParams as? LinearLayout.LayoutParams
                    if (blp != null && (blp.leftMargin != 0 || blp.rightMargin != 0)) {
                        blp.leftMargin = 0
                        blp.rightMargin = 0
                        bopomofoOverlayBar.layoutParams = blp
                    }
                }
                if (::oneHandedRail.isInitialized && oneHandedRail.visibility != View.GONE) {
                    oneHandedRail.visibility = View.GONE
                }
                val rcLp = rootContainer.layoutParams as? LinearLayout.LayoutParams
                if (rcLp != null && rcLp.width != LinearLayout.LayoutParams.MATCH_PARENT) {
                    rcLp.width = LinearLayout.LayoutParams.MATCH_PARENT
                    rootContainer.layoutParams = rcLp
                }
                if (modeChanged) {
                    liveFloatingOffsetXPxF = prefs.floatingOffsetXDp * d
                    liveFloatingOffsetYPxF = prefs.floatingOffsetYDp * d
                    liveFloatingWidthPctF = prefs.floatingWidthPercent.toFloat()
                    liveFloatingHeightPctF = prefs.floatingHeightPercent.toFloat()
                    if (floatingResizeOpen && ::floatingResizeOverlay.isInitialized) {
                        floatingResizeOverlay.setModeStyle(isOneHanded = false)
                        floatingResizeOverlay.updateReadout(
                            prefs.floatingWidthPercent,
                            prefs.floatingHeightPercent,
                            triggerHapticOnNewLimit = false,
                        )
                    }
                }
                updateFloatingLayoutPosition(clampOffsets = true)
                syncFloatingResizeOverlayBounds()
            }
        }
        if ((modeChanged || force) && ::keyboardView.isInitialized) {
            keyboardView.applyPrefs(prefs)
            syncBodyPanelHeights(keyboardView.desiredHeightPx())
        }
        applySideMargins()
        applyBottomSpacerHeight()
        if (modeChanged || force) {
            imeWindowRoot.requestLayout()
        }
    }

    private fun setOneHandedModeFromKeyboard(targetMode: Int) {
        val clamped = targetMode.coerceIn(
            KeyboardWanderPrefs.ONE_HANDED_OFF,
            KeyboardWanderPrefs.ONE_HANDED_RIGHT,
        )
        val nextLastSide = if (clamped == KeyboardWanderPrefs.ONE_HANDED_LEFT || clamped == KeyboardWanderPrefs.ONE_HANDED_RIGHT) {
            clamped
        } else {
            prefs.lastOneHandedSide
        }
        prefs = prefs.copy(
            oneHandedMode = clamped,
            lastOneHandedSide = nextLastSide,
            floatingModeEnabled = if (clamped != KeyboardWanderPrefs.ONE_HANDED_OFF) false else prefs.floatingModeEnabled,
        )
        ioExecutor.execute {
            KeyboardWanderPrefs.updateAtomic(this@KeyboardWanderImeService) { cur ->
                val curLastSide = if (clamped == KeyboardWanderPrefs.ONE_HANDED_LEFT || clamped == KeyboardWanderPrefs.ONE_HANDED_RIGHT) {
                    clamped
                } else {
                    cur.lastOneHandedSide
                }
                cur.copy(
                    oneHandedMode = clamped,
                    lastOneHandedSide = curLastSide,
                    floatingModeEnabled = if (clamped != KeyboardWanderPrefs.ONE_HANDED_OFF) false else cur.floatingModeEnabled,
                )
            }
        }
        applyLayoutModeChrome(force = true)
        val msg = when (clamped) {
            KeyboardWanderPrefs.ONE_HANDED_LEFT -> AppI18n.t("mode.onehand.status_left", "單手模式：左手靠左")
            KeyboardWanderPrefs.ONE_HANDED_RIGHT -> AppI18n.t("mode.onehand.status_right", "單手模式：右手靠右")
            else -> AppI18n.t("mode.onehand.status_full", "已恢復全寬鍵盤")
        }
        showFloatingToast(msg, autoDismissMs = 1_800L)
    }

    private fun toggleOneHandedModeFromKeyboard() {
        val next = if (prefs.oneHandedMode == KeyboardWanderPrefs.ONE_HANDED_OFF || prefs.floatingModeEnabled) {
            if (prefs.lastOneHandedSide == KeyboardWanderPrefs.ONE_HANDED_LEFT) {
                KeyboardWanderPrefs.ONE_HANDED_LEFT
            } else {
                KeyboardWanderPrefs.ONE_HANDED_RIGHT
            }
        } else {
            KeyboardWanderPrefs.ONE_HANDED_OFF
        }
        setOneHandedModeFromKeyboard(next)
    }

    private fun toggleFloatingModeFromKeyboard(forceEnable: Boolean? = null) {
        val next = forceEnable ?: !prefs.floatingModeEnabled
        val enablingNow = next && !prefs.floatingModeEnabled
        val nextOh = if (next) prefs.oneHandedMode else KeyboardWanderPrefs.ONE_HANDED_OFF
        prefs = if (enablingNow) {
            prefs.withFloatingPositionReset().copy(floatingModeEnabled = true, oneHandedMode = nextOh)
        } else {
            prefs.copy(floatingModeEnabled = next, oneHandedMode = nextOh)
        }
        if (enablingNow) {
            val d = resources.displayMetrics.density
            liveFloatingOffsetXPxF = 0f
            liveFloatingOffsetYPxF = KeyboardWanderPrefs.DEFAULT_FLOATING_OFFSET_Y_DP * d
        }
        ioExecutor.execute {
            KeyboardWanderPrefs.updateAtomic(this@KeyboardWanderImeService) { cur ->
                if (enablingNow) {
                    cur.withFloatingPositionReset().copy(floatingModeEnabled = true)
                } else {
                    cur.copy(
                        floatingModeEnabled = next,
                        oneHandedMode = if (next) cur.oneHandedMode else KeyboardWanderPrefs.ONE_HANDED_OFF,
                    )
                }
            }
        }
        applyLayoutModeChrome(force = true)
        showFloatingToast(
            if (next) {
                AppI18n.t("mode.float.status_on", "漂浮模式已開啟（拖曳底部把手移動）")
            } else {
                AppI18n.t("mode.float.status_off", "已結束漂浮模式並貼齊底部")
            },
            autoDismissMs = 2_000L,
        )
    }

    private fun applySideMargins() {
        if (!::bodyStack.isInitialized) return
        val density = resources.displayMetrics.density
        val eff = effectiveLayoutMode()
        val normalSide = (eff == KeyboardLayoutModeMath.EffectiveLayoutMode.NORMAL)
        val pad = computeHorizontalEdgePaddingPx(
            sideEdgePaddingDp = if (normalSide) prefs.sideEdgePaddingDp else 2,
            sideMarginLeftDp = if (normalSide) prefs.sideMarginLeftDp else 0,
            sideMarginRightDp = if (normalSide) prefs.sideMarginRightDp else 0,
            density = density,
        )
        if (bodyStack.paddingLeft != pad.bodyLeftPx || bodyStack.paddingRight != pad.bodyRightPx) {
            bodyStack.setPadding(pad.bodyLeftPx, 0, pad.bodyRightPx, 0)
        }
        val pad2 = (2f * density).toInt()
        if (::topToolbar.isInitialized &&
            (topToolbar.paddingLeft != pad.barSidePx || topToolbar.paddingRight != pad.barSidePx)
        ) {
            topToolbar.setPadding(pad.barSidePx, pad2, pad.barSidePx, pad2)
        }
        if (::candidateBar.isInitialized &&
            (candidateBar.paddingLeft != pad.barSidePx || candidateBar.paddingRight != pad.barSidePx)
        ) {
            candidateBar.setPadding(pad.barSidePx, pad2, pad.barSidePx, pad2)
        }
        if (::voiceBar.isInitialized &&
            (voiceBar.paddingLeft != pad.voiceLeftPx || voiceBar.paddingRight != pad.voiceRightPx)
        ) {
            voiceBar.setPadding(pad.voiceLeftPx, pad2, pad.voiceRightPx, pad2)
        }
        val pad5 = (5f * density).toInt()
        if (::translateBar.isInitialized &&
            (translateBar.paddingLeft != pad.translateSidePx || translateBar.paddingRight != pad.translateSidePx)
        ) {
            translateBar.setPadding(pad.translateSidePx, pad5, pad.translateSidePx, pad5)
        }
        val pad4 = (4f * density).toInt()
        if (::compactVoiceStrip.isInitialized &&
            (compactVoiceStrip.paddingLeft != pad.barSidePx || compactVoiceStrip.paddingRight != pad.barSidePx)
        ) {
            compactVoiceStrip.setPadding(pad.barSidePx, pad4, pad.barSidePx, pad5)
        }
        val pickerScroll = extLangPickerScroll
        if (pickerScroll != null &&
            (pickerScroll.paddingLeft != pad.barSidePx || pickerScroll.paddingRight != pad.barSidePx)
        ) {
            pickerScroll.setPadding(pad.barSidePx, 0, pad.barSidePx, 0)
        }
        if (::bopomofoPillScroll.isInitialized) {
            val lp = bopomofoPillScroll.layoutParams as? FrameLayout.LayoutParams
            if (lp != null && (lp.marginStart != pad.bopomofoMarginPx || lp.marginEnd != pad.bopomofoMarginPx)) {
                lp.marginStart = pad.bopomofoMarginPx
                lp.marginEnd = pad.bopomofoMarginPx
                bopomofoPillScroll.layoutParams = lp
            }
        }
    }

    private fun closeResizeOverlay() {
        if (!resizeOverlayOpen) return
        resizeOverlayOpen = false
        if (::resizeReadoutBar.isInitialized) {
            resizeReadoutBar.visibility = View.GONE
        }
        if (::resizeOverlay.isInitialized) {
            resizeOverlay.visibility = View.GONE
        }
        syncChromeVisibility()
    }

    private fun interruptVoicePartialIfNeeded() {
        if (::voiceController.isInitialized) {
            voiceController.interruptUtteranceOnManualInput()
        }
    }

    private fun clearVoiceDraftCache() {
        pendingVoicePartial = null
        mainHandler.removeCallbacks(voicePartialFlushRunnable)
        lastVoicePartialApplyMs = 0L
        lastVoicePartialConverted = ""
    }

    private fun flushPendingVoicePartialNow() {
        val pending = pendingVoicePartial ?: return
        pendingVoicePartial = null
        mainHandler.removeCallbacks(voicePartialFlushRunnable)
        applyVoicePartialNow(pending.text, pending.engineMode)
    }

    private fun applyVoicePartialNow(text: String, engineMode: Int) {
        val ic = currentInputConnection ?: return
        val converted = convertVoiceOutput(text, engineMode)
        val customRules = if (isLearningBlocked() || isPasswordField) emptyList() else cachedVoicePunctRules
        val processed = VoiceSpokenPunctuationEngine.apply(
            text = converted,
            enabled = prefs.voiceSpokenPunctuationEnabled || customRules.isNotEmpty(),
            builtinMask = if (prefs.voiceSpokenPunctuationEnabled) prefs.voiceBuiltinPunctMask else 0,
            customRules = customRules,
            allowNewline = enterIsNewlineMode,
            precedingChar = lastCommittedTail.lastOrNull(),
        )
        lastVoicePartialApplyMs = SystemClock.elapsedRealtime()
        lastVoicePartialConverted = processed
        if (translateModeActive) {
            translateBar.setSourceDisplay(
                translateSourceBuf.toString(),
                processed.replace("\n", " ↵ "),
                translating = false,
            )
            return
        }
        // Render streaming draft in muted grey + underline (MASTER-BLUEPRINT §3.1) until finalized
        val displayPreview = processed.replace("\n", " ↵ ")
        val draft = SpannableString(displayPreview).apply {
            setSpan(ForegroundColorSpan(0xFF88929A.toInt()), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(UnderlineSpan(), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        ic.setComposingText(draft, 1)
    }

    private fun handleVoiceTranscript(utteranceId: Int, phase: Int, engineMode: Int, text: String) {
        if (phase == VoiceContract.PHASE_PARTIAL && ::voiceBar.isInitialized) {
            voiceBar.notifyTranscriptActivity()
        }
        if (phase == VoiceContract.PHASE_PARTIAL) {
            // Coalesce high-frequency streaming partial bursts to ~8 UI/OpenCC updates/sec (120ms)
            // while keeping the very first partial of every utterance at 0ms extra latency.
            val now = SystemClock.elapsedRealtime()
            val elapsed = now - lastVoicePartialApplyMs
            if (lastVoicePartialApplyMs == 0L || elapsed >= VOICE_PARTIAL_THROTTLE_MS) {
                pendingVoicePartial = null
                mainHandler.removeCallbacks(voicePartialFlushRunnable)
                applyVoicePartialNow(text, engineMode)
            } else {
                pendingVoicePartial = PendingVoicePartial(utteranceId, engineMode, text)
                mainHandler.removeCallbacks(voicePartialFlushRunnable)
                mainHandler.postDelayed(voicePartialFlushRunnable, (VOICE_PARTIAL_THROTTLE_MS - elapsed).coerceAtLeast(16L))
            }
            return
        }
        val ic = currentInputConnection ?: return
        clearVoiceDraftCache()
        val converted = convertVoiceOutput(text, engineMode)
        val customRules = if (isLearningBlocked() || isPasswordField) emptyList() else cachedVoicePunctRules
        val processed = VoiceSpokenPunctuationEngine.apply(
            text = converted,
            enabled = prefs.voiceSpokenPunctuationEnabled || customRules.isNotEmpty(),
            builtinMask = if (prefs.voiceSpokenPunctuationEnabled) prefs.voiceBuiltinPunctMask else 0,
            customRules = customRules,
            allowNewline = enterIsNewlineMode,
            precedingChar = lastCommittedTail.lastOrNull(),
        )
        if (processed.isEmpty()) {
            if (!translateModeActive) {
                ic.setComposingText("", 1)
            }
            return
        }
        if (translateModeActive) {
            appendToTranslateSource(processed, immediate = true)
            return
        }
        ic.commitText(processed, 1)
        recordLocalCommittedTail(processed)
        if (prefs.autoLearnDictEnabled && !isLearningBlocked() && !isPasswordField &&
            isUserUnlockedSafe() && !isDeviceLockedSafe()
        ) {
            flushTypingAutoLearn()
            autoDictLearner.onVoiceFinalCommitted(processed, SystemClock.elapsedRealtime())
        }
        refreshNextWordPredictions(processed)
    }

    private fun syncVoicePunctPromptStrip(voiceOpen: Boolean) {
        if (!::voicePunctPromptStrip.isInitialized) return
        val canShowAny = voiceOpen &&
            !armorActive &&
            !isPasswordField &&
            !manualIncognito &&
            isUserUnlockedSafe() &&
            !voiceEngineSwitchOpen
        val nextMode = when {
            !canShowAny -> VoicePromptMode.NONE
            !prefs.voiceSpokenPunctuationEnabled &&
                !prefs.voicePunctPromptDismissed -> VoicePromptMode.SPOKEN_PUNCT
            else -> VoicePromptMode.NONE
        }
        if (nextMode != activeVoicePromptMode) {
            activeVoicePromptMode = nextMode
            when (nextMode) {
                VoicePromptMode.SPOKEN_PUNCT -> {
                    voicePunctPromptText.text = AppI18n.t("voice.punct_prompt.text", "開啟「口說標點」？唸逗號／句號／換行自動轉符號")
                    voicePunctEnableBtn.text = AppI18n.t("voice.punct_prompt.enable", "開啟")
                    voicePunctDismissBtn.text = AppI18n.t("voice.punct_prompt.dismiss", "暫不")
                    voicePunctCustomBtn.visibility = View.VISIBLE
                }
                VoicePromptMode.NONE -> Unit
            }
        }
        voicePunctPromptStrip.visibility = if (nextMode != VoicePromptMode.NONE) View.VISIBLE else View.GONE
    }

    private fun setVoiceSpokenPunctuationEnabledFromIme(enabled: Boolean, dismissPrompt: Boolean) {
        prefs = prefs.copy(
            voiceSpokenPunctuationEnabled = enabled,
            voicePunctPromptDismissed = prefs.voicePunctPromptDismissed || dismissPrompt,
        )
        if (::voiceEngineSwitchPanel.isInitialized) {
            voiceEngineSwitchPanel.setSpokenPunctuationEnabled(enabled)
        }
        val voiceOpenNow = ((::voiceController.isInitialized && voiceController.isOpen) ||
            (::voiceBar.isInitialized && voiceBar.visibility == View.VISIBLE))
        syncVoicePunctPromptStrip(voiceOpenNow)
        ioExecutor.execute {
            KeyboardWanderPrefs.updateAtomic(this@KeyboardWanderImeService) { cur ->
                cur.copy(
                    voiceSpokenPunctuationEnabled = enabled,
                    voicePunctPromptDismissed = cur.voicePunctPromptDismissed || dismissPrompt,
                )
            }
        }
        if (enabled && ::topToolbar.isInitialized) {
            topToolbar.showStatus(AppI18n.t("voice.punct_prompt.enabled_toast", "已開啟語音口說標點"), autoDismissMs = 2000L)
        }
    }

    private fun openSettingsFromKeyboard(
        scrollToHandwriting: Boolean = false,
        scrollToVoice: Boolean = false,
        scrollToVoicePunct: Boolean = false,
        scrollToTranslate: Boolean = false,
        scrollToClipboard: Boolean = false,
        missingTranslateLangs: List<String> = lastMissingTranslateLangs,
    ) {
        if (!isUserUnlockedSafe() || isDeviceLockedSafe()) {
            topToolbar.showStatus(AppI18n.t("settings.status.unlock_first", "解鎖螢幕後才能開啟設定"))
            return
        }
        if (::voiceController.isInitialized && voiceController.isOpen) {
            voiceController.killSession("open_settings")
        }
        runCatching {
            val intent = Intent().apply {
                component = ComponentName(packageName, "com.keyboardwander.settings.SettingsActivity")
                if (scrollToHandwriting) putExtra(SettingsIntentExtras.EXTRA_SCROLL_TO_HANDWRITING, true)
                if (scrollToVoice) putExtra(SettingsIntentExtras.EXTRA_SCROLL_TO_VOICE, true)
                if (scrollToVoicePunct) putExtra(SettingsIntentExtras.EXTRA_SCROLL_TO_VOICE_PUNCT, true)
                if (scrollToTranslate) {
                    putExtra(SettingsIntentExtras.EXTRA_SCROLL_TO_TRANSLATE, true)
                    putStringArrayListExtra(
                        SettingsIntentExtras.EXTRA_MISSING_LANGS,
                        ArrayList(missingTranslateLangs),
                    )
                }
                if (scrollToClipboard) putExtra(SettingsIntentExtras.EXTRA_SCROLL_TO_CLIPBOARD, true)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP,
                )
            }
            startActivity(intent)
            requestHideSelf(0)
        }.onFailure {
            topToolbar.showStatus(AppI18n.t("settings.status.open_failed", "無法開啟設定頁"))
        }
    }

    private fun toggleTranslateMode() {
        if (translateModeActive) {
            closeTranslateMode(commitPending = true)
            return
        }
        if (armorActive || isPasswordField || isDeviceLockedSafe() || !isUserUnlockedSafe()) {
            topToolbar.showStatus(AppI18n.t("tx.status.disabled_secure", "密碼框／鎖屏狀態停用翻譯"))
            return
        }
        closeVoiceModelPromptPanel()
        closeVoiceEngineSwitchPanel()
        closeClipboardPanel()
        commitActiveComposingIfAny()
        translateModeActive = true
        hasTranslateComposing = false
        lastMissingTranslateLangs = emptyList()
        translateSourceBuf.setLength(0)
        currentComposingPreview = ""
        clearVoiceDraftCache()
        translateBar.setLanguages(prefs.translateSourceLang, prefs.translateTargetLang)
        translateBar.setSourceDisplay("", "", translating = false)
        translateBar.hideMissingBanner()
        translateBar.visibility = View.VISIBLE
        topToolbar.setTranslateActive(true)
        syncKeyboardLayout()
        checkTranslatePairAndRefresh()
    }

    private fun closeTranslateMode(commitPending: Boolean) {
        if (!translateModeActive) return
        mainHandler.removeCallbacks(txDebounceRunnable)
        if (commitPending && hasTranslateComposing) {
            currentInputConnection?.finishComposingText()
        } else if (!commitPending && hasTranslateComposing) {
            currentInputConnection?.setComposingText("", 1)
        }
        hasTranslateComposing = false
        translateModeActive = false
        lastMissingTranslateLangs = emptyList()
        translateSourceBuf.setLength(0)
        currentComposingPreview = ""
        clearVoiceDraftCache()
        if (::translateBar.isInitialized) {
            translateBar.visibility = View.GONE
        }
        if (::topToolbar.isInitialized) {
            topToolbar.setTranslateActive(false)
        }
        runCatching { txService?.releaseTranslators() }
        syncKeyboardLayout()
    }

    private fun unbindTranslateService(releaseRemote: Boolean = false) {
        txBindGeneration++
        mainHandler.removeCallbacks(txBindTimeoutRunnable)
        if (releaseRemote) {
            runCatching { txService?.releaseTranslators() }
        }
        val dr = txDeathRecipient
        val b = txBinder
        if (dr != null && b != null) {
            runCatching { b.unlinkToDeath(dr, 0) }
        }
        txDeathRecipient = null
        txBinder = null
        val conn = activeTxConn
        activeTxConn = null
        if (txBound && conn != null) {
            runCatching { unbindService(conn) }
        }
        txBound = false
        txService = null
    }

    private fun bindTranslateService() {
        if (txService != null || txBound) return
        val gen = ++txBindGeneration
        val conn = makeTxConn(gen)
        activeTxConn = conn
        val intent = Intent().setClassName(packageName, "com.keyboardwander.offlineai.OfflineTranslateService")
        txBound = runCatching {
            bindService(intent, conn, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
        if (txBound) {
            mainHandler.removeCallbacks(txBindTimeoutRunnable)
            mainHandler.postDelayed(txBindTimeoutRunnable, 10_000L)
        } else {
            activeTxConn = null
            if (translateModeActive && ::translateBar.isInitialized) {
                translateBar.showStatusError(AppI18n.t("tx.err.cannot_start", "無法啟動離線翻譯服務"))
            }
        }
    }

    private fun checkTranslatePairAndRefresh() {
        bindTranslateService()
        val svc = txService
        if (svc != null) {
            runCatching {
                svc.checkPairReady(prefs.translateSourceLang, prefs.translateTargetLang, txCallback)
            }
        }
    }

    private fun commitTranslateBufferOnEnter(ic: android.view.inputmethod.InputConnection?) {
        if (hasTranslateComposing) {
            ic?.finishComposingText()
            hasTranslateComposing = false
        } else if (translateSourceBuf.isNotEmpty()) {
            // Translation response not yet returned: commit raw source synchronously so text is never lost.
            ic?.commitText(translateSourceBuf.toString(), 1)
        }
        mainHandler.removeCallbacks(txDebounceRunnable)
        txLastAppliedReqId = txReqIdGen.incrementAndGet()
        translateSourceBuf.setLength(0)
        translateSwipeDeleteChars = 0
        currentComposingPreview = ""
        if (::translateBar.isInitialized) {
            translateBar.setSourceDisplay("", "", translating = false)
        }
    }

    private fun clearTranslateSourceBuffer() {
        mainHandler.removeCallbacks(txDebounceRunnable)
        txLastAppliedReqId = txReqIdGen.incrementAndGet()
        translateSourceBuf.setLength(0)
        translateSwipeDeleteChars = 0
        currentComposingPreview = ""
        clearVoiceDraftCache()
        resetComposition()
        if (hasTranslateComposing) {
            currentInputConnection?.setComposingText("", 1)
            hasTranslateComposing = false
        }
        if (::translateBar.isInitialized) {
            translateBar.setSourceDisplay("", "", translating = false)
        }
    }

    private fun appendToTranslateSource(text: String, immediate: Boolean) {
        if (text.isEmpty()) return
        if (translateSourceBuf.isNotEmpty() && translateSourceBuf.length + text.length > MAX_TRANSLATE_SOURCE_CHARS) {
            // Commit accumulated translated output cleanly before exceeding Binder IPC safety bounds.
            commitTranslateBufferOnEnter(currentInputConnection)
        }
        val toAppend = if (text.length > MAX_TRANSLATE_SOURCE_CHARS) {
            var start = text.length - MAX_TRANSLATE_SOURCE_CHARS
            if (start < text.length && Character.isLowSurrogate(text[start])) start++
            val overflowPrefix = text.substring(0, start)
            if (overflowPrefix.isNotEmpty()) {
                currentInputConnection?.commitText(overflowPrefix, 1)
            }
            text.substring(start)
        } else {
            text
        }
        if (toAppend.isEmpty()) return
        translateSourceBuf.append(toAppend)
        if (::translateBar.isInitialized) {
            translateBar.setSourceDisplay(translateSourceBuf.toString(), currentComposingPreview, translating = true)
        }
        scheduleLiveTranslate(immediate)
    }

    private fun scheduleLiveTranslate(immediate: Boolean) {
        mainHandler.removeCallbacks(txDebounceRunnable)
        if (translateSourceBuf.isEmpty()) {
            if (hasTranslateComposing) {
                currentInputConnection?.setComposingText("", 1)
                hasTranslateComposing = false
            }
            if (::translateBar.isInitialized) {
                translateBar.setSourceDisplay("", currentComposingPreview, translating = false)
            }
            return
        }
        if (immediate) {
            dispatchLiveTranslationNow()
        } else {
            mainHandler.postDelayed(txDebounceRunnable, 140L)
        }
    }

    private fun dispatchLiveTranslationNow() {
        if (!translateModeActive) return
        val srcText = translateSourceBuf.toString()
        if (srcText.isEmpty()) return
        bindTranslateService()
        val svc = txService ?: return
        val reqId = txReqIdGen.incrementAndGet()
        runCatching {
            svc.translate(reqId, prefs.translateSourceLang, prefs.translateTargetLang, srcText, txCallback)
        }.onFailure {
            translateBar.showStatusError(AppI18n.t("tx.err.reconnecting", "離線翻譯服務重連中…"))
            unbindTranslateService()
            bindTranslateService()
        }
    }

    private fun convertTranslatedChinese(rawText: String): String {
        if (rawText.isEmpty() || simplifiedMode) return rawText
        val eng = engine ?: return rawText
        val modeId = if (prefs.openccRegionalIdioms) NativeCoreEngine.OPENCC_S_TO_TWP else NativeCoreEngine.OPENCC_S_TO_TW
        return eng.convertText(modeId, rawText)
    }

    private fun resolveBodyPanelHeightPx(): Int {
        val minPx = (220f * resources.displayMetrics.density).toInt()
        if (!::keyboardView.isInitialized) return minPx
        val measured = keyboardView.height.takeIf { it > 0 } ?: keyboardView.desiredHeightPx()
        return measured.coerceAtLeast(minPx)
    }

    private fun syncBodyPanelHeights(panelH: Int) {
        val safeH = panelH.coerceAtLeast((220f * resources.displayMetrics.density).toInt())
        fun applyH(v: View) {
            val lp = v.layoutParams
            if (lp == null || lp.height != safeH) {
                v.layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, safeH)
            }
        }
        if (::handwritingPad.isInitialized) {
            val hwH = if (fullScreenHandwriting) handwritingPad.compactControlsHeightPx() else safeH
            val lp = handwritingPad.layoutParams
            if (lp == null || lp.height != hwH) {
                handwritingPad.layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, hwH)
            }
        }
        if (::clipboardPanel.isInitialized) applyH(clipboardPanel)
        if (::emojiPanel.isInitialized) applyH(emojiPanel)
        if (::voicePromptPanel.isInitialized) applyH(voicePromptPanel)
        if (::voiceEngineSwitchPanel.isInitialized) applyH(voiceEngineSwitchPanel)
        if (::resizeOverlay.isInitialized) applyH(resizeOverlay)
    }

    private fun openVoiceModelPromptPanel() {
        closeVoiceEngineSwitchPanel()
        closeHandwritingPad()
        closeClipboardPanel()
        closeEmojiPanel()
        commitActiveComposingIfAny()
        val selectedName = OfflineModelRegistry.engineDisplayName(prefs.voiceEngineMode)
        val altEngine = listOf(
            KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
            KeyboardWanderPrefs.VOICE_FIRERED_CTC,
            KeyboardWanderPrefs.VOICE_TINYASR,
        ).firstOrNull { it != prefs.voiceEngineMode && OfflineModelRegistry.isEngineReady(this, it) }
        val altName = altEngine?.let { OfflineModelRegistry.engineDisplayName(it) }
        voicePromptOpen = true
        syncBodyPanelHeights(resolveBodyPanelHeightPx())
        voicePromptPanel.setMissingModelInfo(
            selectedEngineName = selectedName,
            alternateReadyMode = altEngine,
            alternateReadyName = altName,
            googleSpeechReady = SystemVoiceImeHelper.isSpeechServiceReady(this),
        )
        keyboardView.visibility = View.INVISIBLE
        voicePromptPanel.visibility = View.VISIBLE
    }

    private fun closeVoiceModelPromptPanel() {
        if (!voicePromptOpen) return
        voicePromptOpen = false
        if (::voicePromptPanel.isInitialized) voicePromptPanel.visibility = View.GONE
        if (::keyboardView.isInitialized && !handwritingOpen && !voiceEngineSwitchOpen && !clipboardPanelOpen && !emojiPanelOpen) {
            keyboardView.visibility = View.VISIBLE
        }
    }

    private fun toggleVoiceEngineSwitchPanel() {
        if (voiceEngineSwitchOpen) {
            closeVoiceEngineSwitchPanel()
            return
        }
        if (!isUserUnlockedSafe() || isDeviceLockedSafe() || armorActive || isPasswordField) {
            if (::voiceBar.isInitialized && voiceBar.visibility == View.VISIBLE) {
                voiceBar.updateState(VoiceContract.STATE_PAUSED_MANUAL, AppI18n.t("voice.status.disabled_secure", "密碼框／鎖屏狀態停用語音"))
            } else if (::topToolbar.isInitialized) {
                topToolbar.showStatus(AppI18n.t("voice.status.disabled_secure", "密碼框／鎖屏狀態停用語音"))
            }
            return
        }
        closeVoiceModelPromptPanel()
        closeHandwritingPad()
        closeClipboardPanel()
        closeEmojiPanel()
        commitActiveComposingIfAny()
        val currentMode = if (::voiceController.isInitialized && voiceController.isOpen) {
            voiceController.activeEngineMode
        } else {
            prefs.voiceEngineMode
        }
        voiceEngineSwitchOpen = true
        syncBodyPanelHeights(resolveBodyPanelHeightPx())
        voiceEngineSwitchPanel.prepareForDisplay(currentMode, prefs.voiceSpokenPunctuationEnabled)
        keyboardView.visibility = View.INVISIBLE
        voiceEngineSwitchPanel.visibility = View.VISIBLE
        val voiceOpenNow = ((::voiceController.isInitialized && voiceController.isOpen) ||
            (::voiceBar.isInitialized && voiceBar.visibility == View.VISIBLE))
        applyVoiceLayoutMode(voiceOpenNow)
    }

    private fun closeVoiceEngineSwitchPanel() {
        if (!voiceEngineSwitchOpen) return
        voiceEngineSwitchOpen = false
        if (::voiceEngineSwitchPanel.isInitialized) voiceEngineSwitchPanel.visibility = View.GONE
        if (::keyboardView.isInitialized && !handwritingOpen && !voicePromptOpen && !clipboardPanelOpen && !emojiPanelOpen) {
            keyboardView.visibility = View.VISIBLE
        }
        val voiceOpenNow = ((::voiceController.isInitialized && voiceController.isOpen) ||
            (::voiceBar.isInitialized && voiceBar.visibility == View.VISIBLE))
        if (voiceOpenNow) {
            applyVoiceLayoutMode(true)
        } else {
            syncChromeVisibility()
        }
    }

    private fun confirmSwitchVoiceEngineFromIme(targetMode: Int) {
        if (!isUserUnlockedSafe() || isDeviceLockedSafe() || armorActive || isPasswordField) {
            if (::voiceBar.isInitialized && voiceBar.visibility == View.VISIBLE) {
                voiceBar.updateState(VoiceContract.STATE_PAUSED_MANUAL, AppI18n.t("voice.status.disabled_secure", "密碼框／鎖屏狀態停用語音"))
            }
            return
        }
        val ready = if (targetMode == KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM) {
            SystemVoiceImeHelper.isSpeechServiceReady(this)
        } else {
            OfflineModelRegistry.isEngineReady(this, targetMode)
        }
        if (!ready) {
            if (targetMode == KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM) {
                topToolbar.showStatus(AppI18n.t("voice.status.google_not_detected", "此裝置未偵測到系統／Google 語音辨識服務"), autoDismissMs = 3000L)
            } else {
                openVoiceModelPromptPanel()
            }
            return
        }
        prefs = prefs.copy(voiceEngineMode = targetMode)
        ioExecutor.execute {
            KeyboardWanderPrefs.updateAtomic(this@KeyboardWanderImeService) { cur ->
                cur.copy(voiceEngineMode = targetMode)
            }
        }
        if (::voiceController.isInitialized && voiceController.isOpen) {
            voiceController.killSession("switch_engine", notifyIdleUi = false)
        }
        if (::voiceBar.isInitialized) {
            voiceBar.flashConfirmedEngine(targetMode)
        }
        if (::topToolbar.isInitialized) {
            topToolbar.setVoiceModelReady(ready)
        }
        toggleOfflineVoice(targetMode)
    }

    private fun applyBottomSpacerHeight() {
        if (!::bottomSpacer.isInitialized) return
        val isFloating = effectiveLayoutMode() == KeyboardLayoutModeMath.EffectiveLayoutMode.FLOATING
        val effectivePx = if (isFloating) {
            0
        } else {
            val userLiftPx = (prefs.bottomOffsetDp * resources.displayMetrics.density).toInt()
            maxOf(systemNavBottomPx, userLiftPx)
        }
        val lp = bottomSpacer.layoutParams
        if (lp != null && lp.height != effectivePx) {
            lp.height = effectivePx
            bottomSpacer.layoutParams = lp
        }
    }

    private fun toggleHandwritingPad() {
        if (handwritingOpen) {
            closeHandwritingPad()
            return
        }
        if (!isUserUnlockedSafe() || isDeviceLockedSafe() || armorActive || isPasswordField) {
            topToolbar.showStatus(AppI18n.t("hw.status.disabled_secure", "密碼框／鎖屏狀態停用手寫"))
            return
        }
        if (::voiceController.isInitialized && voiceController.isOpen) {
            voiceController.killSession("open_handwriting")
        }
        closeEmojiPanel()
        closeResizeOverlay()
        closeVoiceModelPromptPanel()
        closeVoiceEngineSwitchPanel()
        closeClipboardPanel()
        commitActiveComposingIfAny()

        handwritingOpen = true
        fullScreenHandwriting = false
        handwritingPad.setFullScreenMode(false)
        fullScreenInkCanvas.visibility = View.GONE
        fullScreenInkCanvas.clearStrokes()
        syncBodyPanelHeights(resolveBodyPanelHeightPx())
        handwritingPad.setInkColorMode(prefs.handwritingInkColor)
        handwritingPad.configureTiming(prefs.handwritingAutoCommitMs, prefs.handwritingAdaptiveSpeed)
        handwritingPad.setSimplifiedMode(simplifiedMode)
        applyFullScreenInkSettings()
        handwritingPad.clearCanvas()
        keyboardView.visibility = View.GONE
        handwritingPad.visibility = View.VISIBLE
        syncChromeVisibility()
        bindHandwritingService()
        if (hwService != null) {
            runCatching { hwService?.checkModelReady(hwCallback) }
                .onFailure { Log.e("KeyboardWanderImeHW", "checkModelReady IPC failed: ${it.message}") }
        }
    }

    private fun setFullScreenHandwriting(enabled: Boolean) {
        if (!handwritingOpen) return
        if (fullScreenHandwriting == enabled) return
        commitHandwritingPreviewIfAny()
        clearAllHandwritingStrokes()
        fullScreenHandwriting = enabled
        handwritingPad.setFullScreenMode(enabled)
        if (enabled) {
            applyFullScreenInkSettings()
            val dm = resources.displayMetrics
            val compactH = handwritingPad.compactControlsHeightPx()
            // Full-screen ink layer sits ON TOP of rootContainer so strokes sweep unclipped over the bottom strip!
            fullScreenInkCanvas.layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                dm.heightPixels,
            )
            fullScreenInkCanvas.visibility = View.VISIBLE
            keyboardView.visibility = View.GONE
            handwritingPad.layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                compactH,
            )
        } else {
            fullScreenInkCanvas.visibility = View.GONE
            fullScreenInkCanvas.layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                0,
            )
            keyboardView.visibility = View.GONE
            val normalH = resolveBodyPanelHeightPx()
            handwritingPad.layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                normalH,
            )
            window?.window?.decorView?.requestLayout()
        }
        applyLayoutModeChrome(force = true)
        imeWindowRoot.requestLayout()
        syncChromeVisibility()
    }

    private fun applyFullScreenInkSettings() {
        if (!::fullScreenInkCanvas.isInitialized) return
        val palette = ThemeCatalog.resolve(prefs.themeId, isSystemDarkMode())
        val inkColor = KeyboardWanderPrefs.resolveHandwritingInkColor(
            colorMode = prefs.handwritingInkColor,
            isDark = palette.isDark,
            accentBg = palette.accentBg,
            keyMainText = palette.keyMainText,
        )
        fullScreenInkCanvas.setInkColor(inkColor)
        fullScreenInkCanvas.configureTiming(prefs.handwritingAutoCommitMs, prefs.handwritingAdaptiveSpeed)
    }

    private fun clearAllHandwritingStrokes() {
        if (::handwritingPad.isInitialized) handwritingPad.clearCanvas()
        if (::fullScreenInkCanvas.isInitialized) fullScreenInkCanvas.clearStrokes()
    }

    private fun anyHandwritingStrokes(): Boolean =
        (::handwritingPad.isInitialized && handwritingPad.hasStrokes()) ||
            (::fullScreenInkCanvas.isInitialized && fullScreenInkCanvas.hasStrokes())

    private fun dispatchHandwritingRecognition(
        xs: FloatArray,
        ys: FloatArray,
        ts: LongArray,
        strokeLens: IntArray,
        canvasWidth: Int,
        canvasHeight: Int,
    ) {
        val reqId = hwReqIdGen.incrementAndGet()
        val preCtx = hwCurrentCharPreContext
        val dispatch = {
            runCatching {
                hwService?.recognize(reqId, xs, ys, ts, strokeLens, preCtx, canvasWidth, canvasHeight, hwCallback)
            }.onFailure { e ->
                Log.e("KeyboardWanderImeHW", "recognize IPC failed req=$reqId: ${e.message}")
                topToolbar.showStatus(AppI18n.t("hw.err.reconnecting", "手寫連線異常，正在重連…"))
                unbindHandwritingService()
                bindHandwritingService()
            }
            Unit
        }
        if (hwService != null) {
            dispatch()
        } else {
            pendingHwRecognize = dispatch
            bindHandwritingService()
        }
    }

    private fun handleHandwritingAutoCommitTimeout() {
        mainHandler.removeCallbacks(hwAutoCommitWatchdog)
        if (showingHandwritingCandidates && currentHandwritingCandidates.isNotEmpty() && hasHandwritingComposing) {
            hwPendingAutoCommit = false
            hwCharStartReqId = hwReqIdGen.incrementAndGet()
            val top = currentHandwritingCandidates[0]
            hasHandwritingComposing = false
            if (translateModeActive) {
                appendToTranslateSource(top, immediate = true)
            } else {
                currentInputConnection?.commitText(top, 1)
            }
            clearAllHandwritingStrokes()
            hwLastAutoCommittedLen = top.length
            candidateBar.setCandidates(
                currentHandwritingCandidates,
                highlightFirstAsDefault = false,
                subLabels = currentHandwritingReadings,
            )
        } else if (anyHandwritingStrokes()) {
            hwPendingAutoCommit = true
            mainHandler.postDelayed(hwAutoCommitWatchdog, 1200L)
        }
    }

    private fun handleHandwritingAdaptiveLearned(newAutoCommitMs: Int) {
        if (!isLearningBlocked() && prefs.handwritingAdaptiveSpeed) {
            prefs = prefs.copy(handwritingAutoCommitMs = newAutoCommitMs)
            ioExecutor.execute {
                KeyboardWanderPrefs.updateAtomic(this@KeyboardWanderImeService) { cur ->
                    cur.copy(handwritingAutoCommitMs = newAutoCommitMs)
                }
            }
        }
    }

    private fun closeHandwritingPad() {
        if (!handwritingOpen) return
        mainHandler.removeCallbacks(hwAutoCommitWatchdog)
        hwPendingAutoCommit = false
        hwCharStartReqId = hwReqIdGen.incrementAndGet()
        commitHandwritingPreviewIfAny()
        handwritingOpen = false
        fullScreenHandwriting = false
        showingHandwritingCandidates = false
        currentHandwritingCandidates = emptyList()
        hwCurrentCharPreContext = ""
        if (::candidateBar.isInitialized) {
            candidateBar.setCandidates(emptyList())
        }
        if (::fullScreenInkCanvas.isInitialized) {
            fullScreenInkCanvas.clearStrokes()
            fullScreenInkCanvas.visibility = View.GONE
            fullScreenInkCanvas.layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                0,
            )
        }
        if (::handwritingPad.isInitialized) {
            handwritingPad.setFullScreenMode(false)
            handwritingPad.clearCanvas()
            handwritingPad.visibility = View.GONE
        }
        if (::keyboardView.isInitialized) {
            keyboardView.visibility = View.VISIBLE
        }
        syncBodyPanelHeights(resolveBodyPanelHeightPx())
        applyLayoutModeChrome(force = true)
        imeWindowRoot.requestLayout()
        window?.window?.decorView?.requestLayout()
        syncChromeVisibility()
        runCatching { hwService?.releaseModel() }
    }

    private fun unbindHandwritingService(releaseRemote: Boolean = false) {
        hwBindGeneration++
        mainHandler.removeCallbacks(hwBindTimeoutRunnable)
        if (releaseRemote) {
            runCatching { hwService?.releaseModel() }
        }
        val dr = hwDeathRecipient
        val b = hwBinder
        if (dr != null && b != null) {
            runCatching { b.unlinkToDeath(dr, 0) }
        }
        hwDeathRecipient = null
        hwBinder = null
        val conn = activeHwConn
        activeHwConn = null
        if (hwBound && conn != null) {
            runCatching { unbindService(conn) }
        }
        hwBound = false
        hwService = null
    }

    private fun bindHandwritingService() {
        if (hwService != null || hwBound) return
        val gen = ++hwBindGeneration
        val conn = makeHwConn(gen)
        activeHwConn = conn
        val intent = Intent().setClassName(packageName, "com.keyboardwander.offlineai.OfflineHandwritingService")
        hwBound = runCatching {
            bindService(intent, conn, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
        if (hwBound) {
            mainHandler.removeCallbacks(hwBindTimeoutRunnable)
            mainHandler.postDelayed(hwBindTimeoutRunnable, 10_000L)
        } else {
            activeHwConn = null
            if (handwritingOpen && ::topToolbar.isInitialized) {
                topToolbar.showStatus(AppI18n.t("hw.err.cannot_start", "無法啟動離線手寫服務"))
            }
        }
    }

    private fun commitHandwritingCandidate(text: String) {
        mainHandler.removeCallbacks(hwAutoCommitWatchdog)
        hwPendingAutoCommit = false
        hwCharStartReqId = hwReqIdGen.incrementAndGet()
        val ic = currentInputConnection
        if (hwLastAutoCommittedLen > 0 && !hasHandwritingComposing) {
            // User tapped an alternate candidate right after auto-commit -> replace the auto-committed word!
            if (translateModeActive) {
                if (translateSourceBuf.length >= hwLastAutoCommittedLen) {
                    translateSourceBuf.setLength(translateSourceBuf.length - hwLastAutoCommittedLen)
                }
            } else {
                ic?.deleteSurroundingText(hwLastAutoCommittedLen, 0)
            }
            hwLastAutoCommittedLen = 0
        }
        hasHandwritingComposing = false
        showingHandwritingCandidates = false
        currentHandwritingCandidates = emptyList()
        hwCurrentCharPreContext = ""
        currentHandwritingReadings = emptyList()
        clearAllHandwritingStrokes()
        if (translateModeActive) {
            appendToTranslateSource(text, immediate = true)
        } else {
            flushTypingAutoLearn()
            ic?.commitText(text, 1)
            recordLocalCommittedTail(text)
            refreshNextWordPredictions(text)
        }
    }

    private fun commitHandwritingPreviewIfAny() {
        if (hasHandwritingComposing) {
            if (translateModeActive) {
                val top = currentHandwritingCandidates.firstOrNull().orEmpty()
                if (top.isNotEmpty()) appendToTranslateSource(top, immediate = true)
            } else {
                currentInputConnection?.finishComposingText()
            }
            hasHandwritingComposing = false
        }
        hwLastAutoCommittedLen = 0
        showingHandwritingCandidates = false
        currentHandwritingCandidates = emptyList()
        hwCurrentCharPreContext = ""
        currentHandwritingReadings = emptyList()
        pendingHwRecognize = null
        clearAllHandwritingStrokes()
    }

    private fun convertHandwritingOutput(text: String): String {
        if (text.isEmpty() || !simplifiedMode) return text
        val eng = engine ?: return text
        val modeId = if (prefs.openccRegionalIdioms) NativeCoreEngine.OPENCC_TW_TO_SP else NativeCoreEngine.OPENCC_TW_TO_S
        return eng.convertText(modeId, text)
    }

    private fun toggleClipboardPanel(fromQuickFlick: Boolean = false) {
        if (!prefs.clipboardHistoryEnabled) {
            if (fromQuickFlick) {
                topToolbar.showStatus(AppI18n.t("clip.status.disabled_hint", "裝甲剪貼簿目前關閉，往左滑 123 可進設定開啟"), autoDismissMs = 2500L)
            }
            return
        }
        if (armorActive || isPasswordField || isDeviceLockedSafe() || !isUserUnlockedSafe()) {
            topToolbar.showStatus(AppI18n.t("clip.status.disabled_secure", "密碼框／鎖屏狀態停用剪貼簿"), autoDismissMs = 2500L)
            return
        }
        if (clipboardPanelOpen) {
            closeClipboardPanel()
        } else {
            if (::voiceController.isInitialized && voiceController.isOpen) {
                voiceController.killSession("open_clipboard")
            }
            if (::voiceBar.isInitialized && voiceBar.visibility == View.VISIBLE) {
                updateVoiceBarState(VoiceContract.STATE_IDLE)
            }
            closeVoiceModelPromptPanel()
            closeVoiceEngineSwitchPanel()
            closeHandwritingPad()
            closeEmojiPanel()
            clipboardPanelOpen = true
            syncBodyPanelHeights(resolveBodyPanelHeightPx())
            clipboardPanel.renderEntries(clipboardMgr.getHistory(cachedPinnedClips), prefs.clipboardTtlMinutes)
            keyboardView.visibility = View.INVISIBLE
            clipboardPanel.visibility = View.VISIBLE
            topToolbar.setClipboardActive(true)
            syncImeWindowSecurityFlags()
            syncChromeVisibility()
            val openSeq = inputSessionSeq
            dbExecutor.execute {
                val pinned = PinnedClipboardStore.loadPinned(this@KeyboardWanderImeService)
                mainHandler.post {
                    if (inputSessionSeq != openSeq || armorActive || isPasswordField) return@post
                    cachedPinnedClips = pinned
                    if (clipboardPanelOpen) refreshClipboardUi()
                }
            }
        }
    }

    private fun closeClipboardPanel() {
        clipboardPanelOpen = false
        if (::clipboardPanel.isInitialized) clipboardPanel.visibility = View.GONE
        if (::keyboardView.isInitialized && !handwritingOpen && !voicePromptOpen && !voiceEngineSwitchOpen && !emojiPanelOpen) {
            keyboardView.visibility = View.VISIBLE
        }
        if (::topToolbar.isInitialized) topToolbar.setClipboardActive(false)
        syncImeWindowSecurityFlags()
    }

    private fun pasteQuickPill() {
        if (armorActive || isPasswordField || isDeviceLockedSafe()) return
        val text = clipboardMgr.consumeQuickPastePill() ?: return
        commitActiveComposingIfAny()
        flushTypingAutoLearn()
        clearStrokeComposing(commitTop = true)
        clearEmailSuggestionsAndBar()
        if (translateModeActive) {
            appendToTranslateSource(text, immediate = true)
        } else {
            currentInputConnection?.commitText(text, 1)
        }
    }

    private fun refreshClipboardUi() {
        if (!::topToolbar.isInitialized) return
        topToolbar.setQuickPasteEntry(clipboardMgr.getQuickPastePill())
        if (clipboardPanelOpen && ::clipboardPanel.isInitialized) {
            clipboardPanel.renderEntries(clipboardMgr.getHistory(cachedPinnedClips), prefs.clipboardTtlMinutes)
        }
    }

    private fun handleKeyTap(key: KeySpec, normX: Float, normY: Float, tsMs: Long) {
        if (candidateBar.isClearAllConfirmShowing()) {
            candidateBar.showClearAllConfirm(false)
        }
        topToolbar.showUndoChip(false)
        topToolbar.showStatus(null)
        // Instant manual intervention during active voice listening:
        // finalize any live underlined voice draft and reset voice chunk cleanly without stopping mic!
        interruptVoicePartialIfNeeded()
        if (extLangPickerScroll?.visibility == View.VISIBLE &&
            key.action != KeyAction.MODE_TOGGLE_ZH_EN &&
            key.action != KeyAction.OPEN_LANG_PICKER
        ) {
            closeExtLangPicker()
        }
        if (!translateModeActive && currentInputConnection == null) return
        if (mode == KeyboardMode.EXT_LANG &&
            (key.action == KeyAction.CHAR || key.action == KeyAction.LITERAL_TEXT ||
                key.action == KeyAction.BACKSPACE || key.action == KeyAction.SPACE ||
                key.action == KeyAction.ENTER)
        ) {
            if (key.action != KeyAction.ENTER) {
                markTypedInSession()
            }
            val bridge = ensureExtModeBridge()
            if (bridge.activeLangId != activeExtLangId && activeExtLangId.isNotEmpty()) {
                bridge.selectLanguage(activeExtLangId)
            }
            val prevComp = bridge.hasActiveComposing
            when (key.action) {
                KeyAction.CHAR -> bridge.onChar(key.code, shiftState != ShiftState.OFF)
                KeyAction.LITERAL_TEXT -> bridge.onLiteral(key.literal)
                KeyAction.BACKSPACE -> bridge.onBackspace()
                KeyAction.SPACE -> bridge.onSpace()
                KeyAction.ENTER -> bridge.onEnter()
                else -> {}
            }
            if (prevComp != bridge.hasActiveComposing && !enterIsNewlineMode) {
                syncKeyboardLayout()
            }
            return
        }
        val ic = currentInputConnection ?: return

        when (key.action) {
            KeyAction.MODE_TOGGLE_ZH_EN -> {
                if (isPasswordField || mode == KeyboardMode.QWERTY_PASSWORD) return
                closeExtLangPicker()
                val enabledExt = effectiveEnabledExtLangs()
                if (enabledExt.isEmpty()) {
                    switchLanguageMode(
                        targetMode = if (mode.traits.togglesToEnglish) KeyboardMode.QWERTY_EN else preferredChineseMode(),
                        extLangId = "",
                    )
                } else {
                    val cycle = ArrayList<Pair<KeyboardMode, String>>(2 + enabledExt.size)
                    cycle.add(preferredChineseMode() to "")
                    cycle.add(KeyboardMode.QWERTY_EN to "")
                    for (id in enabledExt) cycle.add(KeyboardMode.EXT_LANG to id)
                    val curIdx = when {
                        mode == KeyboardMode.EXT_LANG -> cycle.indexOfFirst { it.first == KeyboardMode.EXT_LANG && it.second == activeExtLangId }
                        mode == KeyboardMode.QWERTY_EN -> 1
                        else -> 0
                    }.let { if (it < 0) 0 else it }
                    val next = cycle[(curIdx + 1) % cycle.size]
                    switchLanguageMode(next.first, next.second, showToast = next.first == KeyboardMode.EXT_LANG)
                }
                return
            }

            KeyAction.CYCLE_ZH_MODE -> {
                cycleChineseInputMode()
                return
            }

            KeyAction.OPEN_LANG_PICKER -> {
                toggleExtLangPicker()
                return
            }

            KeyAction.CLEAR_COMPOSING -> {
                clearStrokeComposing(commitTop = false)
                if (extModeBridge?.clearComposing() == true && !enterIsNewlineMode) {
                    syncKeyboardLayout()
                }
                if (hasActiveComposing) {
                    resetComposition()
                    currentInputConnection?.setComposingText("", 1)
                }
                lastGroupKeyLabel = ""
                return
            }

            KeyAction.STROKE_INPUT -> {
                markTypedInSession()
                if (key.literal.isNotEmpty() && strokeBuf.length < 24) {
                    strokeBuf.append(key.literal)
                    updateStrokeCandidates()
                }
                return
            }

            KeyAction.GROUP_ZHUYIN -> {
                handleGroupZhuyinPick(key, 0, wasDragged = false)
                return
            }

            KeyAction.MODE_SYMBOLS, KeyAction.QUICK_FLICK_123 -> {
                commitActiveComposingIfAny()
                clearStrokeComposing(commitTop = true)
                if (mode.traits.remembersAsAlpha) {
                    lastAlphaMode = mode
                }
                mode = if (mode == KeyboardMode.SYMBOLS_123) lastAlphaMode else KeyboardMode.SYMBOLS_123
                if (mode != KeyboardMode.NUMPAD && mode != KeyboardMode.SYMBOLS_123 && mode != KeyboardMode.SYMBOLS_MORE) {
                    pixelBoardController?.resetSecretBuffer()
                }
                syncKeyboardLayout()
                return
            }

            KeyAction.MODE_SYMBOLS_MORE -> {
                commitActiveComposingIfAny()
                clearStrokeComposing(commitTop = true)
                mode = KeyboardMode.SYMBOLS_MORE
                syncKeyboardLayout()
                return
            }

            KeyAction.MODE_RETURN_ALPHA -> {
                commitActiveComposingIfAny()
                clearStrokeComposing(commitTop = true)
                pixelBoardController?.resetSecretBuffer()
                mode = lastAlphaMode
                syncKeyboardLayout()
                return
            }

            KeyAction.OPEN_SETTINGS -> {
                openSettingsFromKeyboard()
                return
            }

            KeyAction.START_VOICE -> {
                toggleOfflineVoice()
                return
            }

            KeyAction.TOGGLE_HANDWRITING -> {
                toggleHandwritingPad()
                return
            }

            KeyAction.TOGGLE_CLIPBOARD -> {
                toggleClipboardPanel(fromQuickFlick = true)
                return
            }

            KeyAction.TOGGLE_EMOJI -> {
                toggleEmojiPanel()
                return
            }

            KeyAction.TOGGLE_TRANSLATE -> {
                toggleTranslateMode()
                return
            }

            KeyAction.TOGGLE_INCOGNITO -> {
                toggleIncognitoMode()
                return
            }

            KeyAction.OPEN_RESIZE_OVERLAY -> {
                openResizeOverlay()
                return
            }

            KeyAction.SHIFT -> {
                val now = SystemClock.elapsedRealtime()
                shiftState = when (shiftState) {
                    ShiftState.OFF -> {
                        lastShiftTapMs = now
                        ShiftState.SINGLE
                    }
                    ShiftState.SINGLE -> {
                        if (now - lastShiftTapMs in 1..380L) {
                            lastShiftTapMs = 0L
                            ShiftState.CAPS_LOCK
                        } else {
                            lastShiftTapMs = 0L
                            ShiftState.OFF
                        }
                    }
                    ShiftState.CAPS_LOCK -> {
                        lastShiftTapMs = 0L
                        ShiftState.OFF
                    }
                }
                syncKeyboardLayout()
                return
            }

            KeyAction.CAPS_LOCK_TOGGLE -> {
                shiftState = if (shiftState == ShiftState.CAPS_LOCK) ShiftState.OFF else ShiftState.CAPS_LOCK
                lastShiftTapMs = 0L
                syncKeyboardLayout()
                return
            }

            KeyAction.TOGGLE_TRAD_SIMP -> {
                toggleTradSimp()
                return
            }

            KeyAction.CYCLE_STYLE_PROFILE -> {
                cycleStyleProfile()
                return
            }

            KeyAction.TOGGLE_ONE_HANDED -> {
                toggleOneHandedModeFromKeyboard()
                return
            }

            KeyAction.TOGGLE_FLOATING_MODE -> {
                toggleFloatingModeFromKeyboard()
                return
            }

            KeyAction.MODE_IME_SWITCH -> {
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showInputMethodPicker()
                return
            }

            KeyAction.LITERAL_TEXT -> {
                markTypedInSession()
                commitActiveComposingIfAny()
                clearStrokeComposing(commitTop = true)
                lastEmptySpaceMs = 0L
                if (translateModeActive) {
                    appendToTranslateSource(key.literal, immediate = true)
                    return
                }
                if (key.literal == "@") {
                    typedAtInCurrentField = true
                    if (prefs.emailHistoryEnabled && !armorActive && !isPasswordField && cachedEmailHistory.isEmpty()) {
                        val atSeq = inputSessionSeq
                        dbExecutor.execute {
                            val loaded = EmailHistoryStore.loadEntries(this@KeyboardWanderImeService)
                            mainHandler.post {
                                if (inputSessionSeq != atSeq || armorActive || isPasswordField) return@post
                                cachedEmailHistory = loaded
                                if (typedAtInCurrentField && !hasActiveComposing) {
                                    tryRefreshEmailSuggestions("")
                                }
                            }
                        }
                    }
                }
                if (key.literal in setOf(",", ";", "，", "。", "；", "、")) {
                    maybeRecordEmailBeforeCursor()
                }
                if (tryHandleSecretUnlockKey(key.literal, ic)) {
                    return
                }
                flushTypingAutoLearn()
                ic.commitText(key.literal, 1)
                recordLocalCommittedTail(key.literal)
                if (!tryRefreshEmailSuggestions("")) {
                    clearEmailSuggestionsAndBar()
                }
                return
            }

            KeyAction.BACKSPACE -> {
                markTypedInSession()
                lastGroupKeyLabel = ""
                if (strokeBuf.isNotEmpty()) {
                    strokeBuf.setLength(strokeBuf.length - 1)
                    updateStrokeCandidates()
                    return
                }
                if (hasActiveComposing) {
                    val resp = engine?.processKey(NativeCoreEngine.KEY_BACKSPACE, 0, normX, normY, tsMs)
                    if (resp != null) applyEngineResponse(resp)
                } else if (translateModeActive && translateSourceBuf.isNotEmpty()) {
                    val newLen = Character.offsetByCodePoints(translateSourceBuf, translateSourceBuf.length, -1)
                    translateSourceBuf.setLength(newLen)
                    translateBar.setSourceDisplay(translateSourceBuf.toString(), currentComposingPreview, translating = translateSourceBuf.isNotEmpty())
                    scheduleLiveTranslate(immediate = false)
                } else {
                    dropTypingAutoLearnBuffer()
                    val hasSelection = if (lastSelStart >= 0 && lastSelEnd >= 0) {
                        lastSelStart != lastSelEnd
                    } else {
                        !ic.getSelectedText(0).isNullOrEmpty()
                    }
                    if (hasSelection) {
                        ic.commitText("", 1)
                        lastCommittedTail = ""
                        lastCommittedTailValid = false
                        pixelTailBuf = ""
                        pixelBoardController?.resetSecretBuffer()
                    } else {
                        pixelBoardController?.onSecretBackspace()
                        if (pixelTailBuf.isNotEmpty()) {
                            val newPLen = Character.offsetByCodePoints(pixelTailBuf, pixelTailBuf.length, -1)
                            pixelTailBuf = pixelTailBuf.substring(0, newPLen)
                        }
                        val deletedChar = if (lastCommittedTail.isNotEmpty()) {
                            val newLen = Character.offsetByCodePoints(lastCommittedTail, lastCommittedTail.length, -1)
                            val ch = lastCommittedTail.substring(newLen)
                            lastCommittedTail = lastCommittedTail.substring(0, newLen)
                            ch
                        } else {
                            lastCommittedTailValid = false
                            ""
                        }
                        ic.deleteSurroundingTextInCodePoints(1, 0)
                        if (deletedChar.isNotEmpty() && prefs.autoLearnDictEnabled &&
                            !isLearningBlocked() && !isPasswordField
                        ) {
                            autoDictLearner.onDeletedCharAfterVoice(deletedChar, SystemClock.elapsedRealtime())
                        }
                    }
                    lastCommitAtMs = SystemClock.elapsedRealtime()
                    pendingPunctSuggestion = null
                    if (showingNextPredictions) {
                        showingNextPredictions = false
                        currentNextPredictions = emptyList()
                    }
                    if (!tryRefreshEmailSuggestions("")) {
                        clearEmailSuggestionsAndBar()
                        if (!hasActiveComposing) candidateBar.setCandidates(emptyList())
                    }
                }
                return
            }

            KeyAction.ENTER -> {
                pixelBoardController?.resetSecretBuffer()
                pixelTailBuf = ""
                if (strokeBuf.isNotEmpty()) {
                    clearStrokeComposing(commitTop = true)
                    return
                }
                if (hasActiveComposing) {
                    val resp = engine?.processKey(NativeCoreEngine.KEY_ENTER, 0, normX, normY, tsMs)
                    if (resp != null) applyEngineResponse(resp)
                    maybeRecordEmailBeforeCursor()
                } else if (translateModeActive && translateSourceBuf.isNotEmpty()) {
                    commitTranslateBufferOnEnter(ic)
                    if (enterIsNewlineMode) {
                        ic.commitText("\n", 1)
                    }
                    syncKeyboardLayout()
                } else {
                    flushTypingAutoLearn()
                    maybeRecordEmailBeforeCursor()
                    if (enterIsNewlineMode) {
                        ic.commitText("\n", 1)
                    } else if (appImeAction != EditorInfo.IME_ACTION_NONE &&
                        appImeAction != EditorInfo.IME_ACTION_UNSPECIFIED
                    ) {
                        ic.performEditorAction(appImeAction)
                    } else {
                        ic.commitText("\n", 1)
                    }
                }
                return
            }

            KeyAction.SPACE -> {
                pixelBoardController?.resetSecretBuffer()
                markTypedInSession()
                lastGroupKeyLabel = ""
                if (strokeBuf.isNotEmpty()) {
                    clearStrokeComposing(commitTop = true)
                    return
                }
                if (isPasswordField || mode == KeyboardMode.QWERTY_PASSWORD ||
                    mode == KeyboardMode.NUMPAD || mode == KeyboardMode.SYMBOLS_123 ||
                    mode == KeyboardMode.SYMBOLS_MORE
                ) {
                    flushTypingAutoLearn()
                    ic.commitText(" ", 1)
                    recordLocalCommittedTail(" ")
                    return
                }
                val flags = (if (mode == KeyboardMode.QWERTY_EN) NativeCoreEngine.FLAG_ENGLISH_MODE else 0) or
                    (if (mode == KeyboardMode.DAQIAN_41) SegmentEditUiHelper.packRepairLevelFlag(prefs.zhuyinNeighborRepairLevel) else 0)
                val resp = engine?.processKey(NativeCoreEngine.KEY_SPACE, ' '.code, normX, normY, tsMs, flags)
                if (resp != null && resp.consumed) {
                    lastEmptySpaceMs = if (mode == KeyboardMode.QWERTY_EN && resp.committedText.endsWith(" ")) {
                        SystemClock.elapsedRealtime()
                    } else {
                        0L
                    }
                    applyEngineResponse(resp)
                } else if (translateModeActive) {
                    appendToTranslateSource(" ", immediate = true)
                } else {
                    val now = SystemClock.elapsedRealtime()
                    flushTypingAutoLearn()
                    if (!isPasswordField && prefs.doubleSpacePeriod && now - lastEmptySpaceMs in 1..320L) {
                        val before = ic.getTextBeforeCursor(2, 0)?.toString().orEmpty()
                        if (before.endsWith(" ") && before.length >= 2 && !before[0].isWhitespace()) {
                            ic.deleteSurroundingText(1, 0)
                            val punct = if (mode == KeyboardMode.QWERTY_EN) ". " else "。"
                            ic.commitText(punct, 1)
                            recordLocalCommittedTail(punct)
                            lastEmptySpaceMs = 0L
                            return
                        }
                    }
                    lastEmptySpaceMs = now
                    maybeRecordEmailBeforeCursor()
                    ic.commitText(" ", 1)
                    recordLocalCommittedTail(" ")
                    clearEmailSuggestionsAndBar()
                }
                return
            }

            KeyAction.CHAR -> {
                pixelBoardController?.resetSecretBuffer()
                markTypedInSession()
                if (isPasswordField || mode == KeyboardMode.QWERTY_PASSWORD ||
                    (mode == KeyboardMode.QWERTY_EN && !prefs.englishSuggestionsEnabled)
                ) {
                    clearGlideAlternatives()
                    if (translateModeActive) {
                        appendToTranslateSource(key.code.toChar().toString(), immediate = true)
                    } else {
                        ic.commitText(key.code.toChar().toString(), 1)
                    }
                    if (shiftState == ShiftState.SINGLE) {
                        shiftState = ShiftState.OFF
                        syncKeyboardLayout()
                    }
                    return
                }
                clearGlideAlternatives()
                if (mode == KeyboardMode.PINYIN_26 && key.code == '\''.code && !hasActiveComposing) {
                    if (translateModeActive) {
                        appendToTranslateSource("'", immediate = true)
                    } else {
                        ic.commitText("'", 1)
                    }
                    return
                }
                val isZhuyinMode = mode.traits.isZhuyinTyping
                val disableMixedEn = (mode == KeyboardMode.ZHUYIN_3X4) ||
                    ((isZhuyinMode || mode == KeyboardMode.PINYIN_26) && !prefs.zhuyinMixedEnglish)
                val flags = (if (mode == KeyboardMode.QWERTY_EN) NativeCoreEngine.FLAG_ENGLISH_MODE else 0) or
                    (if (mode == KeyboardMode.QWERTY_EN && (!prefs.englishAutoCorrect || isAsciiOnlyInput)) NativeCoreEngine.FLAG_NO_AUTO_CORRECT else 0) or
                    (if (mode == KeyboardMode.PINYIN_26) NativeCoreEngine.FLAG_PINYIN_MODE else 0) or
                    (if (disableMixedEn) NativeCoreEngine.FLAG_NO_MIXED_ENGLISH else 0) or
                    SegmentEditUiHelper.buildZhuyinFeatureFlags(
                        isZhuyinMode = isZhuyinMode,
                        shorthandEnabled = prefs.zhuyinShorthandEnabled,
                        orderTolerance = prefs.zhuyinOrderTolerance,
                        segmentEditEnabled = prefs.zhuyinSegmentEditEnabled,
                        firstSymbolContextAssoc = prefs.zhuyinFirstSymbolContextAssoc,
                        neighborRepairLevel = if (mode == KeyboardMode.DAQIAN_41) prefs.zhuyinNeighborRepairLevel else 0,
                    ) or
                    (if (if (mode == KeyboardMode.QWERTY_EN) (key.code in 'A'.code..'Z'.code) else (shiftState != ShiftState.OFF)) NativeCoreEngine.FLAG_SHIFT else 0) or
                    NativeCoreEngine.FLAG_HAS_COORDS
                syncPrecedingContextForFirstKey(isZhuyinMode)
                val resp = engine?.processKey(NativeCoreEngine.KEY_CHAR, key.code, normX, normY, tsMs, flags)
                if (resp != null) {
                    applyEngineResponse(resp)
                }
                if (shiftState == ShiftState.SINGLE && mode == KeyboardMode.QWERTY_EN) {
                    shiftState = ShiftState.OFF
                    syncKeyboardLayout()
                }
            }
        }
    }

    private fun handleCandidateSelected(index: Int): Boolean {
        if (mode == KeyboardMode.EXT_LANG && extModeBridge?.hasActiveComposing == true) {
            val handled = extModeBridge?.onSelectCandidate(index) == true
            if (handled && extModeBridge?.hasActiveComposing != true && !enterIsNewlineMode) {
                syncKeyboardLayout()
            }
            return handled
        }
        if (showingGlideAlternatives) {
            val picked = lastGlideAlternatives.getOrNull(index) ?: return false
            val ic = currentInputConnection ?: return false
            if (translateModeActive) {
                if (lastGlideCommittedLen > 0 && translateSourceBuf.length >= lastGlideCommittedLen) {
                    translateSourceBuf.setLength(translateSourceBuf.length - lastGlideCommittedLen)
                }
                appendToTranslateSource(picked, immediate = true)
            } else {
                if (lastGlideCommittedLen > 0) {
                    ic.deleteSurroundingText(lastGlideCommittedLen, 0)
                }
                ic.commitText(picked, 1)
                recordLocalCommittedTail(picked)
            }
            lastGlideCommittedLen = picked.length
            return true
        }
        if (showingStrokeCandidates) {
            val picked = currentStrokeCandidates.getOrNull(index) ?: return false
            if (!translateModeActive && currentInputConnection == null) return false
            commitStrokeCandidate(picked)
            return true
        }
        if (showingHandwritingCandidates) {
            val picked = currentHandwritingCandidates.getOrNull(index) ?: return false
            if (!translateModeActive && currentInputConnection == null) return false
            commitHandwritingCandidate(picked)
            return true
        }
        if (showingEmailSuggestions) {
            val domain = currentEmailSuggestions.getOrNull(index) ?: return false
            val ic = currentInputConnection ?: return false
            if (hasActiveComposing) {
                engine?.reset()
                hasActiveComposing = false
                updateBopomofoReading("")
                ic.setComposingText("", 1)
                syncKeyboardLayout()
            }
            if (emailCommittedPrefixLen > 0) {
                ic.deleteSurroundingText(emailCommittedPrefixLen, 0)
            }
            ic.commitText(domain, 1)
            maybeRecordEmailBeforeCursor()
            clearEmailSuggestionsAndBar()
            return true
        }
        if (showingNextPredictions && !hasActiveComposing) {
            val punct = pendingPunctSuggestion
            if (punct != null && index == 0) {
                if (!translateModeActive && currentInputConnection == null) return false
                pendingPunctSuggestion = null
                showingNextPredictions = false
                currentNextPredictions = emptyList()
                interruptVoicePartialIfNeeded()
                if (translateModeActive) {
                    appendToTranslateSource(punct, immediate = true)
                } else {
                    flushTypingAutoLearn()
                    currentInputConnection?.commitText(punct, 1)
                    recordLocalCommittedTail(punct)
                }
                candidateBar.setCandidates(emptyList())
                return true
            }
            val picked = currentNextPredictions.getOrNull(index) ?: return false
            if (!translateModeActive && currentInputConnection == null) return false
            pendingPunctSuggestion = null
            interruptVoicePartialIfNeeded()
            if (translateModeActive) {
                appendToTranslateSource(picked, immediate = true)
                refreshNextWordPredictions(picked)
            } else {
                flushTypingAutoLearn()
                currentInputConnection?.commitText(picked, 1)
                recordLocalCommittedTail(picked)
                refreshNextWordPredictions(picked)
            }
            return true
        }
        if (activeShortcutMatches.isNotEmpty()) {
            if (index < activeShortcutMatches.size) {
                if (!translateModeActive && currentInputConnection == null) return false
                val expansion = activeShortcutMatches[index]
                activeShortcutMatches = emptyList()
                engine?.reset()
                hasActiveComposing = false
                updateBopomofoReading("")
                if (translateModeActive) {
                    currentComposingPreview = ""
                    appendToTranslateSource(expansion, immediate = true)
                } else {
                    currentInputConnection?.commitText(expansion, 1)
                    recordLocalCommittedTail(expansion)
                    if (!armorActive) refreshNextWordPredictions(expansion)
                }
                if (!enterIsNewlineMode) syncKeyboardLayout()
                return true
            }
            val adjIndex = index - activeShortcutMatches.size
            activeShortcutMatches = emptyList()
            val resp = engine?.processKey(NativeCoreEngine.KEY_SELECT_CANDIDATE, adjIndex) ?: return false
            applyEngineResponse(resp)
            return resp.consumed
        }
        val resp = engine?.processKey(NativeCoreEngine.KEY_SELECT_CANDIDATE, index) ?: return false
        applyEngineResponse(resp)
        return resp.consumed
    }

    private fun refreshImeLocalizedUiIfNeeded() {
        val slug = AppI18n.activeSlug
        if (slug == lastRenderedImeUiSlug) return
        lastRenderedImeUiSlug = slug
        if (::topToolbar.isInitialized) topToolbar.refreshLocalizedTexts()
        if (::voiceBar.isInitialized) voiceBar.refreshLocalizedTexts()
        if (::translateBar.isInitialized) translateBar.refreshLocalizedTexts()
        if (::clipboardPanel.isInitialized) clipboardPanel.refreshLocalizedTexts()
        if (::handwritingPad.isInitialized) handwritingPad.refreshLocalizedTexts()
        if (::voiceEngineSwitchPanel.isInitialized) voiceEngineSwitchPanel.refreshLocalizedTexts()
        if (::voicePromptPanel.isInitialized) voicePromptPanel.refreshLocalizedTexts()
        if (::emojiPanel.isInitialized) emojiPanel.refreshLocalizedTexts()
        if (::candidateBar.isInitialized) candidateBar.refreshLocalizedTexts()
        if (::compactVoiceStrip.isInitialized) {
            compactVoiceStrip.refreshLocalizedTexts()
            val actionText = if (enterIsNewlineMode) AppI18n.t("kb.key.enter_newline", "換行 ↵") else actionDisplayName(appImeAction)
            compactVoiceStrip.setEnterActionLabel(actionText, enterIsNewlineMode)
        }
        if (::handwritingPad.isInitialized) {
            val actionText = if (enterIsNewlineMode) AppI18n.t("kb.key.enter_newline", "換行 ↵") else actionDisplayName(appImeAction)
            handwritingPad.setEnterActionLabel(actionText, enterIsNewlineMode)
        }
        if (::perfHud.isInitialized) perfHud.refreshLocalizedTexts()
        if (::resizeReadoutBar.isInitialized && resizeReadoutBar.visibility == View.VISIBLE) {
            resizeReadoutPill.text = KeyboardResizeOverlayView.formatReadout(
                prefs.heightPercent,
                prefs.bottomOffsetDp,
                prefs.sideMarginLeftDp,
                prefs.sideMarginRightDp,
            )
        }
        if (financialArmorCategory != null && !isPasswordField && ::topToolbar.isInitialized) {
            topToolbar.showStatus(
                AppI18n.tf(
                    "armor.status.auto_enabled",
                    "金融裝甲已自動啟用（{category}）",
                    "category" to FinancialArmorRegistry.localizedCategory(financialArmorCategory.orEmpty()),
                ),
            )
        }
        if (::oneHandedRail.isInitialized) oneHandedRail.refreshLocalizedTexts()
        if (::floatingHandleBar.isInitialized) floatingHandleBar.refreshLocalizedTexts()
        if (::floatingResizeOverlay.isInitialized) floatingResizeOverlay.refreshLocalizedTexts()
        if (::resizeOverlay.isInitialized) resizeOverlay.refreshLocalizedTexts()
        if (::voicePunctPromptText.isInitialized) {
            voicePunctPromptText.text = AppI18n.t("voice.punct_prompt.text", "開啟「口說標點」？唸逗號／句號／換行自動轉符號")
            voicePunctEnableBtn.text = AppI18n.t("voice.punct_prompt.enable", "開啟")
            voicePunctDismissBtn.text = AppI18n.t("voice.punct_prompt.dismiss", "暫不")
            voicePunctCustomBtn.text = AppI18n.t("voice.punct_prompt.custom", "自訂")
        }
        if (::keyboardView.isInitialized) {
            syncKeyboardLayout()
            keyboardView.refreshLocalizedLabels()
        }
    }

    private fun actionDisplayName(action: Int): String = when (action) {
        EditorInfo.IME_ACTION_SEND -> AppI18n.t("kb.action.send", "傳送")
        EditorInfo.IME_ACTION_SEARCH -> AppI18n.t("kb.action.search", "搜尋")
        EditorInfo.IME_ACTION_GO -> AppI18n.t("kb.action.go", "前往")
        EditorInfo.IME_ACTION_DONE -> AppI18n.t("kb.action.done", "完成")
        EditorInfo.IME_ACTION_NEXT -> AppI18n.t("kb.action.next", "下一格")
        else -> AppI18n.t("kb.key.enter_newline", "換行 ↵")
    }

    private fun syncKeyboardLayout() {
        if (!::keyboardView.isInitialized) return
        if (mode == KeyboardMode.STROKE_5) {
            strokeEngine.preloadAsync(ioExecutor)
        }
        val showNewlineNow = enterIsNewlineMode || hasActiveComposing ||
            (extModeBridge?.hasActiveComposing == true) || strokeBuf.isNotEmpty() ||
            (translateModeActive && translateSourceBuf.isNotEmpty())
        val visual: EnterKeyVisual = if (showNewlineNow) {
            EnterKeyVisual.NEWLINE
        } else {
            when (appImeAction) {
                EditorInfo.IME_ACTION_SEARCH -> EnterKeyVisual.SEARCH
                EditorInfo.IME_ACTION_SEND -> EnterKeyVisual.SEND
                EditorInfo.IME_ACTION_GO -> EnterKeyVisual.GO
                EditorInfo.IME_ACTION_DONE -> EnterKeyVisual.DONE
                EditorInfo.IME_ACTION_NEXT -> EnterKeyVisual.NEXT
                else -> EnterKeyVisual.NEWLINE
            }
        }
        val label = if (showNewlineNow) AppI18n.t("kb.key.enter_newline", "換行 ↵") else actionDisplayName(appImeAction)
        val sub = if (showNewlineNow) "" else "↵"
        val enabledExt = effectiveEnabledExtLangs()
        val hasExt = enabledExt.isNotEmpty()
        val (toggleLabel, toggleSub) = LayoutSpec.resolveLangToggleLabel(
            mode = mode,
            simplifiedMode = simplifiedMode,
            activeExtLangId = activeExtLangId,
            enabledExtLangIds = enabledExt,
        )
        val quickCapsule = if (hasExt && !isPasswordField) {
            ExtLanguageCatalog.resolveQuickCapsuleEntries(prefs.quickLangCapsuleCsv, enabledExt)
                .map { it.id to it.label }
        } else {
            emptyList()
        }
        val commaVoice = prefs.commaFlickDownVoice && !isPasswordField && !isArmorOrPasswordLocked()
        var extRowsArg: List<List<KeySpec>>? = null
        var extLayoutKeyArg: KeyboardCanvasView.ExtLayoutKey? = null
        var extHasNumArg = false
        if (mode == KeyboardMode.EXT_LANG && activeExtLangId.isNotEmpty()) {
            val bridge = ensureExtModeBridge()
            if (bridge.activeLangId != activeExtLangId) {
                bridge.selectLanguage(activeExtLangId)
            }
            extHasNumArg = bridge.effectiveHasNumberRow(prefs.numberRowEnglish)
            extRowsArg = bridge.buildKeyRows(
                shiftState = shiftState,
                numberRowEnglish = prefs.numberRowEnglish,
                showGlobeKey = prefs.showGlobeKey,
                enterLabel = label,
                enterSubLabel = sub,
                commaFlickDownVoice = commaVoice,
                modeToggleLabelOverride = if (hasExt) toggleLabel else null,
            )
            extLayoutKeyArg = KeyboardCanvasView.ExtLayoutKey(
                langId = activeExtLangId,
                shiftState = shiftState,
                hasNumberRow = extHasNumArg,
                showGlobe = prefs.showGlobeKey,
                commaVoice = commaVoice,
                modeToggleLabel = toggleLabel,
            )
        }
        keyboardView.setLayoutState(
            newMode = mode,
            newShiftState = shiftState,
            newEnterLabel = label,
            newEnterSubLabel = sub,
            isNewlineMode = showNewlineNow,
            isSimplified = simplifiedMode,
            newEnterVisual = visual,
            isPasswordField = isPasswordField,
            voiceBlocked = isArmorOrPasswordLocked(),
            newExtRows = extRowsArg,
            newExtLayoutKey = extLayoutKeyArg,
            newHasExtLangs = hasExt,
            newExtHasNumberRow = extHasNumArg,
            newLangToggleLabel = if (hasExt) toggleLabel else null,
            newLangToggleSub = if (hasExt) toggleSub else null,
            newQuickLangCapsule = quickCapsule,
        )
    }

    private fun insertDirectNewline() {
        val ic = currentInputConnection ?: return
        commitActiveComposingIfAny()
        flushTypingAutoLearn()
        clearStrokeComposing(commitTop = true)
        maybeRecordEmailBeforeCursor()
        ic.commitText("\n", 1)
        clearEmailSuggestionsAndBar()
    }

    private fun applyEngineResponse(resp: NativeCoreEngine.KeyResponse) {
        val ic = currentInputConnection ?: return
        val prevComposing = hasActiveComposing
        val confirmFirst = SegmentEditUiHelper.shouldUseConfirmCard(
            resp.segmentEditActive,
            resp.candidateMetas,
            resp.candidates.size,
        )
        if (translateModeActive) {
            currentComposingPreview = resp.composingText
            if (resp.committedText.isNotEmpty()) {
                persistLearnedEventIfAny()
                translateSourceBuf.append(resp.committedText)
            }
            hasActiveComposing = resp.composingText.isNotEmpty()
            if (hasActiveComposing) {
                currentSyllableCount = resp.syllableCount
                currentActiveSyllableCursor = resp.activeSyllableCursor
                currentSegmentEditActive = resp.segmentEditActive
                currentSegmentedReading = resp.segmentedReadingText
                updateBopomofoReading(
                    resp.readingText,
                    resp.segmentedReadingText,
                    resp.syllableCount,
                    resp.activeSyllableCursor,
                    resp.segmentEditActive,
                )
            } else {
                currentSyllableCount = 0
                currentActiveSyllableCursor = 0
                currentSegmentEditActive = false
                currentSegmentedReading = ""
                updateBopomofoReading("")
            }
            translateBar.setSourceDisplay(
                translateSourceBuf.toString(),
                resp.composingText,
                translating = resp.committedText.isNotEmpty(),
            )
            if (hasActiveComposing) {
                showingNextPredictions = false
                candidateBar.setCandidates(
                    resp.candidates,
                    highlightFirstAsDefault = true,
                    confirmFirstCard = confirmFirst,
                )
            } else {
                if (resp.committedText.isNotEmpty() && !armorActive) {
                    refreshNextWordPredictions(resp.committedText)
                } else {
                    candidateBar.setCandidates(emptyList())
                }
            }
            if (resp.committedText.isNotEmpty()) {
                scheduleLiveTranslate(immediate = true)
            }
            if (hasActiveComposing != prevComposing && !enterIsNewlineMode) {
                syncKeyboardLayout()
            }
            if (resp.invalidSyllableAlert) {
                triggerInvalidZhuyinSyllableAlerts()
            } else if (bopomofoPillAlertActive) {
                restoreBopomofoPillNormalBorder()
            }
            return
        }
        if (resp.committedText.isNotEmpty()) {
            val readingBeforeCommit = currentSegmentedReading.ifEmpty { currentReadingText }
            persistLearnedEventIfAny()
            ic.commitText(resp.committedText, 1)
            recordLocalCommittedTail(resp.committedText, allowPixelTrigger = resp.composingText.isEmpty())
            maybeAutoLearnCommittedPhrase(resp.committedText, readingBeforeCommit)
        }
        if (resp.composingText.isNotEmpty()) {
            val preBefore = if (!hasActiveComposing && !isLearningBlocked() && (isEmailInput || typedAtInCurrentField)) {
                ic.getTextBeforeCursor(48, 0)?.toString()
            } else {
                null
            }
            hasActiveComposing = true
            currentSyllableCount = resp.syllableCount
            currentActiveSyllableCursor = resp.activeSyllableCursor
            currentSegmentEditActive = resp.segmentEditActive
            currentSegmentedReading = resp.segmentedReadingText
            updateBopomofoReading(
                resp.readingText,
                resp.segmentedReadingText,
                resp.syllableCount,
                resp.activeSyllableCursor,
                resp.segmentEditActive,
            )
            if (!prevComposing && !enterIsNewlineMode) {
                syncKeyboardLayout()
            }
            showingNextPredictions = false
            val spanRange = if (resp.segmentEditActive) {
                SegmentEditUiHelper.clampSegmentSpan(
                    resp.composingText.length,
                    resp.activeSegmentUtf16Start,
                    resp.activeSegmentUtf16End,
                )
            } else {
                null
            }
            val composingCs: CharSequence = if (spanRange != null) {
                SpannableString(resp.composingText).apply {
                    setSpan(UnderlineSpan(), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    val s = spanRange.first
                    val e = spanRange.last + 1
                    setSpan(
                        BackgroundColorSpan(activePaletteCache.candPrimaryBg),
                        s,
                        e,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                    setSpan(
                        ForegroundColorSpan(activePaletteCache.candPrimaryText),
                        s,
                        e,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                    setSpan(
                        StyleSpan(Typeface.BOLD),
                        s,
                        e,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
            } else {
                resp.composingText
            }
            ic.setComposingText(composingCs, 1)
            if (!tryRefreshEmailSuggestions(resp.composingText, preBefore)) {
                showingEmailSuggestions = false
                currentEmailSuggestions = emptyList()
                emailCommittedPrefixLen = 0
                if (resp.segmentEditActive) {
                    activeShortcutMatches = emptyList()
                    candidateBar.setCandidates(
                        resp.candidates,
                        highlightFirstAsDefault = true,
                        confirmFirstCard = confirmFirst,
                    )
                } else {
                    val rawKeyHint = resp.candidates.lastOrNull().orEmpty()
                    val firstCandHint = resp.candidates.firstOrNull().orEmpty()
                    val scMatches = matchPersonalShortcuts(rawKeyHint, resp.composingText, firstCandHint)
                    activeShortcutMatches = scMatches
                    val merged = if (scMatches.isNotEmpty()) {
                        scMatches + resp.candidates.filterNot { it in scMatches }
                    } else {
                        resp.candidates
                    }
                    // Do not highlight a prepended shortcut pill as the default Space/Enter commit target
                    // when inline composing text still holds the raw Zhuyin/Pinyin candidate.
                    candidateBar.setCandidates(merged, highlightFirstAsDefault = scMatches.isEmpty())
                }
            } else {
                activeShortcutMatches = emptyList()
            }
            if (resp.invalidSyllableAlert) {
                triggerInvalidZhuyinSyllableAlerts()
            } else if (bopomofoPillAlertActive) {
                restoreBopomofoPillNormalBorder()
            }
        } else {
            if (bopomofoPillAlertActive) {
                restoreBopomofoPillNormalBorder()
            }
            activeShortcutMatches = emptyList()
            if (hasActiveComposing && resp.committedText.isEmpty()) {
                ic.setComposingText("", 1)
            }
            hasActiveComposing = false
            currentSyllableCount = 0
            currentActiveSyllableCursor = 0
            currentSegmentEditActive = false
            currentSegmentedReading = ""
            updateBopomofoReading("")
            if (prevComposing && !enterIsNewlineMode) {
                syncKeyboardLayout()
            }
            if (tryRefreshEmailSuggestions("")) {
                return
            }
            showingEmailSuggestions = false
            currentEmailSuggestions = emptyList()
            emailCommittedPrefixLen = 0
            if (resp.committedText.isNotEmpty() && !armorActive) {
                refreshNextWordPredictions(resp.committedText)
            } else {
                showingNextPredictions = false
                currentNextPredictions = emptyList()
                candidateBar.setCandidates(emptyList())
                refreshClipboardUi()
            }
        }
    }

    private fun tryRefreshEmailSuggestions(activeComposing: String, preComposingBefore: String? = null): Boolean {
        if (armorActive || isPasswordField || manualIncognito || mode == KeyboardMode.QWERTY_PASSWORD) return false
        if (!isEmailInput && !typedAtInCurrentField && !activeComposing.contains('@')) return false
        val before = preComposingBefore ?: currentInputConnection?.getTextBeforeCursor(48, 0)?.toString().orEmpty()
        if (!isEmailInput && typedAtInCurrentField && !before.contains('@') && !activeComposing.contains('@')) {
            typedAtInCurrentField = false
            return false
        }
        val match = EmailDomainSuggester.match(
            textBeforeCursor = before,
            activeComposing = activeComposing,
            userHistory = if (prefs.emailHistoryEnabled) cachedEmailHistory else emptyList(),
            isEmailField = isEmailInput,
        ) ?: return false
        showingEmailSuggestions = true
        showingNextPredictions = false
        currentEmailSuggestions = match.suggestions
        emailCommittedPrefixLen = match.committedPrefixLen
        candidateBar.setCandidates(match.suggestions)
        return true
    }

    private fun maybeRecordEmailBeforeCursor() {
        if (armorActive || isPasswordField || manualIncognito || !prefs.emailHistoryEnabled || !isUserUnlockedSafe() || isDeviceLockedSafe()) return
        if (!isEmailInput && !typedAtInCurrentField) return
        val before = currentInputConnection?.getTextBeforeCursor(80, 0)?.toString().orEmpty()
        val email = EmailHistoryStore.extractTrailingEmail(before) ?: return
        ioExecutor.execute {
            if (EmailHistoryStore.recordEntry(this, email)) {
                val refreshed = EmailHistoryStore.loadEntries(this)
                mainHandler.post { cachedEmailHistory = refreshed }
            }
        }
    }

    private fun clearEmailSuggestionsAndBar() {
        if (!showingEmailSuggestions) return
        showingEmailSuggestions = false
        currentEmailSuggestions = emptyList()
        emailCommittedPrefixLen = 0
        if (!hasActiveComposing) {
            candidateBar.setCandidates(emptyList())
        }
    }

    private fun refreshNextWordPredictions(justCommitted: String? = null) {
        pendingPunctSuggestion = null
        if (mode == KeyboardMode.EXT_LANG) {
            showingNextPredictions = false
            currentNextPredictions = emptyList()
            if (!showingEmailSuggestions && !showingGlideAlternatives && extModeBridge?.hasActiveComposing != true) {
                candidateBar.setCandidates(emptyList())
            }
            return
        }
        if (isLearningBlocked() || isPasswordField || isDeviceLockedSafe() || hasActiveComposing) return
        val isNonChineseKeyboard = mode.traits.nonChineseForPrediction
        val committedHasCjk = justCommitted?.any { it.code >= 0x3400 } == true
        val canPredictNext = !(isNonChineseKeyboard && !committedHasCjk) &&
            prefs.zhNextWordPredictions && prefs.showCandidateBar
        val canSuggestPunct = prefs.offlinePunctSuggestEnabled && prefs.showCandidateBar &&
            !isEmailInput && !isAsciiOnlyInput && !isUriInput &&
            !(isNonChineseKeyboard && !committedHasCjk)
        if (!canPredictNext && !canSuggestPunct) {
            showingNextPredictions = false
            currentNextPredictions = emptyList()
            if (!showingEmailSuggestions && !showingGlideAlternatives) {
                candidateBar.setCandidates(emptyList())
            }
            return
        }
        val beforeClause = if (canSuggestPunct) {
            currentInputConnection?.getTextBeforeCursor(32, 0)?.toString().orEmpty()
        } else {
            ""
        }
        val punctChip = if (canSuggestPunct) {
            val clause = when {
                beforeClause.isBlank() -> justCommitted.orEmpty()
                !justCommitted.isNullOrEmpty() && !beforeClause.endsWith(justCommitted) -> beforeClause + justCommitted
                else -> beforeClause
            }
            OfflinePunctuationSuggester.suggest(
                rawClause = clause,
                armorActive = isLearningBlocked(),
                isPasswordField = isPasswordField,
                isUrlOrEmailField = isEmailInput || isAsciiOnlyInput || isUriInput,
            )?.let { sug ->
                pendingPunctSuggestion = sug.appendPunct
                AppI18n.tf("cand.punct_suggest", "補「{punct}」", "punct" to sug.appendPunct)
            }
        } else {
            null
        }
        val preds = if (canPredictNext) {
            val preceding = justCommitted?.takeIf { it.isNotEmpty() }
                ?: beforeClause.takeLast(8).ifEmpty {
                    currentInputConnection?.getTextBeforeCursor(8, 0)?.toString().orEmpty()
                }
            engine?.predictNext(preceding).orEmpty()
        } else {
            emptyList()
        }
        val combined = if (punctChip != null) listOf(punctChip) + preds else preds
        if (combined.isNotEmpty()) {
            showingNextPredictions = true
            currentNextPredictions = combined
            candidateBar.setCandidates(combined)
        } else {
            showingNextPredictions = false
            currentNextPredictions = emptyList()
            candidateBar.setCandidates(emptyList())
        }
    }

    private fun commitActiveComposingIfAny() {
        if (extModeBridge?.hasActiveComposing == true) {
            extModeBridge?.commitAndReset()
        }
        if (!hasActiveComposing) return
        val resp = engine?.processKey(NativeCoreEngine.KEY_ENTER, 0)
        if (resp != null) {
            applyEngineResponse(resp)
        } else {
            resetComposition()
        }
    }

    private fun syncPinyinEngineConfig() {
        val scheme = if (prefs.zhInputMode == KeyboardWanderPrefs.ZH_MODE_PINYIN_DOUBLE) {
            prefs.doublePinyinScheme.coerceIn(1, 4)
        } else {
            NativeCoreEngine.PINYIN_FULL
        }
        engine?.setPinyinConfig(scheme, prefs.fuzzyPinyinMask)
        val zhLayout = when (prefs.zhInputMode) {
            KeyboardWanderPrefs.ZH_MODE_ZHUYIN_ETEN26 -> NativeCoreEngine.ZHUYIN_LAYOUT_ETEN26
            KeyboardWanderPrefs.ZH_MODE_ZHUYIN_HSU26 -> NativeCoreEngine.ZHUYIN_LAYOUT_HSU
            else -> NativeCoreEngine.ZHUYIN_LAYOUT_STANDARD
        }
        engine?.setZhuyinLayout(zhLayout)
    }

    private fun preferredChineseMode(): KeyboardMode = when (prefs.zhInputMode) {
        KeyboardWanderPrefs.ZH_MODE_ZHUYIN_ETEN26 -> KeyboardMode.ZHUYIN_ETEN26
        KeyboardWanderPrefs.ZH_MODE_ZHUYIN_HSU26 -> KeyboardMode.ZHUYIN_HSU26
        KeyboardWanderPrefs.ZH_MODE_ZHUYIN_3X4 -> KeyboardMode.ZHUYIN_3X4
        KeyboardWanderPrefs.ZH_MODE_STROKE -> KeyboardMode.STROKE_5
        KeyboardWanderPrefs.ZH_MODE_PINYIN_FULL, KeyboardWanderPrefs.ZH_MODE_PINYIN_DOUBLE -> KeyboardMode.PINYIN_26
        else -> KeyboardMode.DAQIAN_41
    }

    private fun cycleChineseInputMode() {
        if (isPasswordField || mode == KeyboardMode.QWERTY_PASSWORD || mode == KeyboardMode.EXT_LANG) return
        commitActiveComposingIfAny()
        flushTypingAutoLearn()
        clearStrokeComposing(commitTop = true)
        val order = intArrayOf(
            KeyboardWanderPrefs.ZH_MODE_DAQIAN_41,
            KeyboardWanderPrefs.ZH_MODE_ZHUYIN_ETEN26,
            KeyboardWanderPrefs.ZH_MODE_ZHUYIN_HSU26,
            KeyboardWanderPrefs.ZH_MODE_ZHUYIN_3X4,
            KeyboardWanderPrefs.ZH_MODE_STROKE,
            KeyboardWanderPrefs.ZH_MODE_PINYIN_FULL,
            KeyboardWanderPrefs.ZH_MODE_PINYIN_DOUBLE,
        )
        val curIdx = order.indexOf(prefs.zhInputMode).let { if (it < 0) 0 else it }
        val nextZhPref = order[(curIdx + 1) % order.size]
        prefs = prefs.copy(zhInputMode = nextZhPref)
        syncPinyinEngineConfig()
        keyboardView.applyPrefs(prefs)
        mode = preferredChineseMode()
        lastAlphaMode = mode
        recordCurrentAppLanguageState()
        ioExecutor.execute {
            KeyboardWanderPrefs.updateAtomic(this@KeyboardWanderImeService) { cur -> cur.copy(zhInputMode = nextZhPref) }
        }
        val modeName = when (nextZhPref) {
            KeyboardWanderPrefs.ZH_MODE_ZHUYIN_ETEN26 -> AppI18n.t("kb.zh_mode.eten26", "中文模式：倚天 26 鍵注音（大鍵帽諧音排列）")
            KeyboardWanderPrefs.ZH_MODE_ZHUYIN_HSU26 -> AppI18n.t("kb.zh_mode.hsu26", "中文模式：許氏 26 鍵注音（自然輸入法大鍵帽）")
            KeyboardWanderPrefs.ZH_MODE_ZHUYIN_3X4 -> AppI18n.t("kb.zh_mode.zy3x4", "中文模式：注音 3×4 九宮格（左右滑選字或連點輪換）")
            KeyboardWanderPrefs.ZH_MODE_STROKE -> AppI18n.t("kb.zh_mode.stroke", "中文模式：五筆畫輸入法（一 丨 丿 丶 ┐ ＋ 通配）")
            KeyboardWanderPrefs.ZH_MODE_PINYIN_FULL -> AppI18n.t("kb.zh_mode.py_full", "中文模式：漢語全拼（26 鍵 · 支援聲母簡拼與中英混打）")
            KeyboardWanderPrefs.ZH_MODE_PINYIN_DOUBLE -> when (prefs.doublePinyinScheme) {
                KeyboardWanderPrefs.DOUBLE_PINYIN_ZIRANMA -> AppI18n.t("kb.zh_mode.dp_ziranma", "中文模式：自然碼雙拼")
                KeyboardWanderPrefs.DOUBLE_PINYIN_MSPY -> AppI18n.t("kb.zh_mode.dp_mspy", "中文模式：微軟雙拼")
                KeyboardWanderPrefs.DOUBLE_PINYIN_GUOBIAO -> AppI18n.t("kb.zh_mode.dp_guobiao", "中文模式：國標／智能ABC 雙拼")
                else -> AppI18n.t("kb.zh_mode.dp_xiaohe", "中文模式：小鶴雙拼")
            }
            else -> AppI18n.t("kb.zh_mode.daqian41", "中文模式：大千 41 鍵注音")
        }
        topToolbar.showStatus(modeName, autoDismissMs = 2000L)
        syncKeyboardLayout()
    }

    private fun toggleEmojiPanel() {
        if (isPasswordField || mode == KeyboardMode.QWERTY_PASSWORD) return
        if (!::emojiPanel.isInitialized) return
        if (emojiPanelOpen) {
            closeEmojiPanel()
            return
        }
        commitActiveComposingIfAny()
        flushTypingAutoLearn()
        clearStrokeComposing(commitTop = true)
        if (::voiceController.isInitialized && voiceController.isOpen) {
            voiceController.killSession("open_emoji")
        }
        if (::voiceBar.isInitialized && voiceBar.visibility == View.VISIBLE) {
            updateVoiceBarState(VoiceContract.STATE_IDLE)
        }
        closeResizeOverlay()
        closeClipboardPanel()
        closeHandwritingPad()
        closeVoiceModelPromptPanel()
        closeVoiceEngineSwitchPanel()
        emojiPanelOpen = true
        val recents = prefs.recentEmojisCsv.split('\u001f').filter { it.isNotBlank() }
        emojiPanel.setRecentEmojis(recents)
        val h = resolveBodyPanelHeightPx()
        syncBodyPanelHeights(h)
        emojiPanel.openPanel(h)
        keyboardView.visibility = View.INVISIBLE
        emojiPanel.visibility = View.VISIBLE
    }

    private fun closeEmojiPanel() {
        if (!emojiPanelOpen) return
        emojiPanelOpen = false
        if (::emojiPanel.isInitialized) {
            emojiPanel.visibility = View.GONE
        }
        if (::keyboardView.isInitialized && !clipboardPanelOpen && !handwritingOpen && !voicePromptOpen && !voiceEngineSwitchOpen) {
            keyboardView.visibility = View.VISIBLE
        }
    }

    private fun recordRecentEmojiIfAllowed(item: String) {
        if (isLearningBlocked() || isPasswordField || item.isBlank()) return
        val existing = prefs.recentEmojisCsv.split('\u001f').filter { it.isNotBlank() && it != item }
        val updated = (listOf(item) + existing).take(32)
        val serialized = updated.joinToString("\u001f")
        prefs = prefs.copy(recentEmojisCsv = serialized)
        emojiPanel.setRecentEmojis(updated)
        ioExecutor.execute {
            KeyboardWanderPrefs.updateAtomic(this@KeyboardWanderImeService) { cur -> cur.copy(recentEmojisCsv = serialized) }
        }
    }

    private fun clearGlideAlternatives() {
        if (showingGlideAlternatives) {
            showingGlideAlternatives = false
            lastGlideCommittedLen = 0
            lastGlideAlternatives = emptyList()
        }
    }

    private fun handleGlideGesture(normXs: FloatArray, normYs: FloatArray) {
        if (isPasswordField) return
        val ic = currentInputConnection ?: return

        // Zhuyin Glide Typing (Daqian 41 / ETen 26 / Hsu 26): single-syllable glide -> live McBopomofo sentence!
        val isZhuyinMode = mode.traits.supportsZhuyinGlide
        if (isZhuyinMode && prefs.zhuyinGlideEnabled) {
            markTypedInSession()
            clearGlideAlternatives()
            val flags = (if (!prefs.zhuyinMixedEnglish) NativeCoreEngine.FLAG_NO_MIXED_ENGLISH else 0) or
                SegmentEditUiHelper.buildZhuyinFeatureFlags(
                    isZhuyinMode = true,
                    shorthandEnabled = prefs.zhuyinShorthandEnabled,
                    orderTolerance = prefs.zhuyinOrderTolerance,
                    segmentEditEnabled = prefs.zhuyinSegmentEditEnabled,
                    firstSymbolContextAssoc = prefs.zhuyinFirstSymbolContextAssoc,
                )
            syncPrecedingContextForFirstKey(isZhuyinMode = true)
            val resp = engine?.decodeZhuyinGlide(normXs, normYs, prefs.glideSensitivity, flags)
            if (resp != null && resp.consumed) {
                applyEngineResponse(resp)
            }
            return
        }

        if (mode != KeyboardMode.QWERTY_EN || !prefs.glideTypingEnabled) return
        markTypedInSession()
        commitActiveComposingIfAny()
        val cands = engine?.decodeGlide(normXs, normYs, prefs.glideSensitivity, shift = shiftState != ShiftState.OFF)
            .orEmpty()
        if (cands.isEmpty()) return
        val top = cands[0]
        val privateGlide = armorActive || manualIncognito
        if (translateModeActive) {
            appendToTranslateSource(top, immediate = true)
            lastGlideCommittedLen = if (privateGlide) 0 else top.length
        } else {
            val needSpace = if (privateGlide) {
                false
            } else {
                val before = ic.getTextBeforeCursor(2, 0)?.toString().orEmpty()
                before.isNotEmpty() && !before.last().isWhitespace() &&
                    (before.last().isLetterOrDigit() || before.last() in ".,!?;:)")
            }
            val toCommit = if (needSpace) " $top" else top
            ic.commitText(toCommit, 1)
            lastGlideCommittedLen = if (privateGlide) 0 else top.length
        }
        if (shiftState == ShiftState.SINGLE) {
            shiftState = ShiftState.OFF
            syncKeyboardLayout()
        }
        if (privateGlide) {
            clearGlideAlternatives()
            candidateBar.setCandidates(emptyList())
        } else {
            lastGlideAlternatives = cands
            showingGlideAlternatives = true
            showingNextPredictions = false
            showingEmailSuggestions = false
            candidateBar.setCandidates(cands, highlightFirstAsDefault = true)
        }
        syncChromeVisibility()
    }

    private fun handleGroupZhuyinPick(key: KeySpec, symbolIndex: Int, wasDragged: Boolean) {
        if (key.groupCodes.isEmpty()) return
        markTypedInSession()
        val now = SystemClock.elapsedRealtime()
        var chosenIdx = symbolIndex.coerceIn(0, key.groupCodes.lastIndex)
        if (!wasDragged && key.label == lastGroupKeyLabel && (now - lastGroupKeyMs) in 1..650L && hasActiveComposing) {
            // Multi-tap cycle on the same 3x4 group key (e.g. ㄅ -> ㄆ -> ㄇ -> ㄈ)
            // Skip intermediate UI flush so bopomofoPill & candidateBar never flicker empty for 1 frame!
            chosenIdx = (lastGroupKeyIdx + 1) % key.groupCodes.size
            engine?.processKey(NativeCoreEngine.KEY_BACKSPACE, 0)
        }
        lastGroupKeyLabel = key.label
        lastGroupKeyIdx = chosenIdx
        lastGroupKeyMs = now

        val code = key.groupCodes[chosenIdx]
        val groupFlags = NativeCoreEngine.FLAG_NO_MIXED_ENGLISH or
            SegmentEditUiHelper.buildZhuyinFeatureFlags(
                isZhuyinMode = true,
                shorthandEnabled = prefs.zhuyinShorthandEnabled,
                orderTolerance = prefs.zhuyinOrderTolerance,
                segmentEditEnabled = prefs.zhuyinSegmentEditEnabled,
                firstSymbolContextAssoc = prefs.zhuyinFirstSymbolContextAssoc,
            )
        syncPrecedingContextForFirstKey(isZhuyinMode = true)
        val resp = engine?.processKey(
            NativeCoreEngine.KEY_CHAR,
            code,
            0f,
            0f,
            now,
            groupFlags,
        )
        if (resp != null) {
            applyEngineResponse(resp)
        }
    }

    private fun updateStrokeCandidates() {
        val ic = currentInputConnection ?: return
        val pattern = strokeBuf.toString()
        if (pattern.isEmpty()) {
            showingStrokeCandidates = false
            currentStrokeCandidates = emptyList()
            updateBopomofoReading("")
            if (translateModeActive) {
                currentComposingPreview = ""
                translateBar.setSourceDisplay(translateSourceBuf.toString(), "", translating = false)
            } else {
                ic.setComposingText("", 1)
            }
            candidateBar.setCandidates(emptyList())
            syncKeyboardLayout()
            return
        }
        val raw = strokeEngine.lookup(pattern, limit = 24)
        val cands = if (simplifiedMode) raw.map { convertHandwritingOutput(it) }.distinct() else raw
        showingStrokeCandidates = true
        currentStrokeCandidates = cands
        val preview = StrokeInputEngine.formatStrokePreview(pattern)
        updateBopomofoReading(preview)
        if (translateModeActive) {
            currentComposingPreview = preview
            translateBar.setSourceDisplay(translateSourceBuf.toString(), preview, translating = false)
        } else {
            ic.setComposingText(preview, 1)
        }
        candidateBar.setCandidates(cands, highlightFirstAsDefault = true)
        syncKeyboardLayout()
    }

    private fun commitStrokeCandidate(picked: String) {
        strokeBuf.setLength(0)
        showingStrokeCandidates = false
        currentStrokeCandidates = emptyList()
        updateBopomofoReading("")
        if (translateModeActive) {
            currentComposingPreview = ""
            appendToTranslateSource(picked, immediate = true)
        } else {
            flushTypingAutoLearn()
            currentInputConnection?.commitText(picked, 1)
            recordLocalCommittedTail(picked)
            refreshNextWordPredictions(picked)
        }
        syncKeyboardLayout()
    }

    private fun clearStrokeComposing(commitTop: Boolean) {
        if (strokeBuf.isEmpty()) return
        val top = if (commitTop) currentStrokeCandidates.firstOrNull() else null
        strokeBuf.setLength(0)
        showingStrokeCandidates = false
        currentStrokeCandidates = emptyList()
        updateBopomofoReading("")
        if (top != null) {
            if (translateModeActive) {
                currentComposingPreview = ""
                appendToTranslateSource(top, immediate = true)
            } else {
                currentInputConnection?.commitText(top, 1)
                recordLocalCommittedTail(top)
                refreshNextWordPredictions(top)
            }
        } else {
            if (translateModeActive) {
                currentComposingPreview = ""
                translateBar.setSourceDisplay(translateSourceBuf.toString(), "", translating = false)
            } else {
                currentInputConnection?.setComposingText("", 1)
            }
            candidateBar.setCandidates(emptyList())
        }
        syncKeyboardLayout()
    }

    private fun resetComposition() {
        val wasComposing = hasActiveComposing
        extModeBridge?.reset()
        engine?.reset()
        hasActiveComposing = false
        pendingPunctSuggestion = null
        currentSyllableCount = 0
        currentActiveSyllableCursor = 0
        currentSegmentEditActive = false
        currentSegmentedReading = ""
        updateBopomofoReading("")
        strokeBuf.setLength(0)
        showingStrokeCandidates = false
        currentStrokeCandidates = emptyList()
        lastGroupKeyLabel = ""
        showingEmailSuggestions = false
        currentEmailSuggestions = emptyList()
        emailCommittedPrefixLen = 0
        if (wasComposing && !enterIsNewlineMode) {
            syncKeyboardLayout()
        }
        if (::candidateBar.isInitialized) {
            candidateBar.setCandidates(emptyList())
        }
    }

    private fun handleCursorMove(deltaX: Int, deltaY: Int) {
        if (extModeBridge?.hasActiveComposing == true) {
            extModeBridge?.commitAndReset()
            if (!enterIsNewlineMode) syncKeyboardLayout()
            return
        }
        if (hasActiveComposing) {
            val segMove = SegmentEditUiHelper.resolveCursorArrowMove(
                hasActiveComposing = true,
                segmentEditEnabled = prefs.zhuyinSegmentEditEnabled,
                syllableCount = currentSyllableCount,
                deltaX = deltaX,
                blockedByOtherMode = showingStrokeCandidates || showingHandwritingCandidates || showingEmailSuggestions,
            )
            if (segMove != null) {
                val resp = engine?.processKey(NativeCoreEngine.KEY_MOVE_CURSOR, segMove)
                if (resp != null && resp.consumed) {
                    applyEngineResponse(resp)
                }
            }
            return
        }
        if (deltaX != 0) {
            val code = if (deltaX > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
            repeat(kotlin.math.abs(deltaX).coerceAtMost(6)) { sendDownUpKeyEvents(code) }
        }
        if (deltaY != 0) {
            val code = if (deltaY > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
            repeat(kotlin.math.abs(deltaY).coerceAtMost(4)) { sendDownUpKeyEvents(code) }
        }
    }

    private fun handleBackspaceSwipePreview(wordSteps: Int) {
        if (strokeBuf.isNotEmpty()) {
            clearStrokeComposing(commitTop = false)
            return
        }
        if (extModeBridge?.clearComposing() == true) {
            if (!enterIsNewlineMode) syncKeyboardLayout()
            return
        }
        if (hasActiveComposing) {
            resetComposition()
            currentInputConnection?.setComposingText("", 1)
            return
        }
        if (translateModeActive && translateSourceBuf.isNotEmpty()) {
            translateSwipeDeleteChars = TranslateSwipeHelper.computeDeleteLen(translateSourceBuf, wordSteps)
            if (::translateBar.isInitialized) {
                translateBar.setSourceDisplay(
                    translateSourceBuf.toString(),
                    currentComposingPreview,
                    translating = false,
                    deletePreviewChars = translateSwipeDeleteChars,
                )
            }
            return
        }
        // Intentionally kept active under financial armor / incognito for local editing ergonomics;
        // handleBackspaceSwipeCommit() already suppresses lastUndoDeletedText when blocked.
        val ic = currentInputConnection ?: return
        val et = ic.getExtractedText(ExtractedTextRequest(), 0) ?: return
        val text = et.text ?: return
        if (et.selectionEnd <= 0 || text.isEmpty()) return
        val baseOffset = et.startOffset.coerceAtLeast(0)
        val selEnd = et.selectionEnd.coerceIn(0, text.length)
        if (selEnd == 0) return

        var pos = selEnd
        var remaining = wordSteps
        while (remaining > 0 && pos > 0) {
            while (pos > 0 && text[pos - 1] == ' ') pos--
            if (pos == 0) break
            if (text[pos - 1].code < 128 && text[pos - 1].isLetterOrDigit()) {
                while (pos > 0 && text[pos - 1].code < 128 && text[pos - 1].isLetterOrDigit()) pos--
            } else {
                var taken = 0
                while (pos > 0 && taken < 3 && text[pos - 1].code >= 128 &&
                    text[pos - 1] !in "，。、？！：；（）"
                ) {
                    pos = Character.offsetByCodePoints(text, pos, -1)
                    taken++
                }
                if (taken == 0 && pos > 0) {
                    pos = Character.offsetByCodePoints(text, pos, -1)
                }
            }
            remaining--
        }
        swipeSelectedLen = selEnd - pos
        ic.setSelection(baseOffset + pos, baseOffset + selEnd)
    }

    private fun handleBackspaceSwipeCommit() {
        if (translateModeActive && translateSwipeDeleteChars > 0) {
            val delLen = translateSwipeDeleteChars.coerceAtMost(translateSourceBuf.length)
            translateSourceBuf.delete(translateSourceBuf.length - delLen, translateSourceBuf.length)
            translateSwipeDeleteChars = 0
            if (::translateBar.isInitialized) {
                translateBar.setSourceDisplay(
                    translateSourceBuf.toString(),
                    currentComposingPreview,
                    translating = translateSourceBuf.isNotEmpty(),
                )
            }
            scheduleLiveTranslate(immediate = false)
            return
        }
        val ic = currentInputConnection ?: return
        if (swipeSelectedLen > 0) {
            val selected = ic.getSelectedText(0)?.toString()
            if (!selected.isNullOrEmpty()) {
                ic.commitText("", 1)
                if (!armorActive && !isPasswordField && !manualIncognito) {
                    lastUndoDeletedText = selected
                    topToolbar.showUndoChip(true)
                }
            }
        }
        swipeSelectedLen = 0
        clearEmailSuggestionsAndBar()
    }

    private fun handleBackspaceSwipeCancel() {
        if (translateModeActive) {
            translateSwipeDeleteChars = 0
            if (::translateBar.isInitialized) {
                translateBar.setSourceDisplay(translateSourceBuf.toString(), currentComposingPreview, translating = false)
            }
            return
        }
        val ic = currentInputConnection ?: return
        val et = ic.getExtractedText(ExtractedTextRequest(), 0)
        if (et != null && et.selectionEnd >= 0) {
            val baseOffset = et.startOffset.coerceAtLeast(0)
            val clampedEnd = et.selectionEnd.coerceIn(0, et.text?.length ?: 0)
            ic.setSelection(baseOffset + clampedEnd, baseOffset + clampedEnd)
        }
        swipeSelectedLen = 0
    }

    private fun undoLastSwipeDelete() {
        if (armorActive || isPasswordField || manualIncognito) {
            lastUndoDeletedText = null
            return
        }
        val text = lastUndoDeletedText ?: return
        currentInputConnection?.commitText(text, 1)
        lastUndoDeletedText = null
    }

    private fun performClearAllText() {
        val ic = currentInputConnection ?: return
        resetComposition()
        ic.finishComposingText()

        val saveUndo = !armorActive && !isPasswordField && !manualIncognito
        if (saveUndo) {
            val extracted = ic.getExtractedText(ExtractedTextRequest(), 0)?.text?.toString()
            val fullText = if (!extracted.isNullOrEmpty()) {
                extracted
            } else {
                val before = ic.getTextBeforeCursor(50_000, 0)?.toString().orEmpty()
                val after = ic.getTextAfterCursor(50_000, 0)?.toString().orEmpty()
                before + after
            }
            if (fullText.isEmpty()) {
                topToolbar.showStatus(AppI18n.t("kb.status.field_empty", "目前輸入框已是空的"), autoDismissMs = 2000L)
                return
            }
            lastUndoDeletedText = fullText
        } else {
            lastUndoDeletedText = null
        }

        val selected = ic.performContextMenuAction(android.R.id.selectAll)
        if (selected) {
            ic.commitText("", 1)
        } else {
            // Length-only read fallback so password fields remain clearable when selectAll fails;
            // saveUndo (above) already suppresses retaining any text under armor/password/incognito.
            val beforeLen = ic.getTextBeforeCursor(50_000, 0)?.length ?: 0
            val afterLen = ic.getTextAfterCursor(50_000, 0)?.length ?: 0
            ic.deleteSurroundingText(beforeLen, afterLen)
        }
        clearEmailSuggestionsAndBar()
        if (saveUndo) {
            topToolbar.showUndoChip(true)
            topToolbar.showStatus(AppI18n.t("kb.status.cleared_undo", "已清空全文（點 ↺ 復原可救回）"), autoDismissMs = 3000L)
        } else {
            topToolbar.showUndoChip(false)
            topToolbar.showStatus(AppI18n.t("kb.status.cleared_password", "已清空密碼欄（裝甲模式不保留復原紀錄）"), autoDismissMs = 3000L)
        }
    }

    private fun convertVoiceOutput(text: String, engineMode: Int = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC): String {
        if (text.isEmpty()) return text
        val sessionLocale = if (::voiceController.isInitialized) voiceController.activeSpeechLocale else "zh-TW"
        if (!sessionLocale.startsWith("zh", ignoreCase = true) &&
            (engineMode == KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM ||
                engineMode == KeyboardWanderPrefs.VOICE_TINYASR ||
                !sessionLocale.equals("en-US", ignoreCase = true))
        ) {
            return text
        }
        val eng = engine ?: return text
        return if (simplifiedMode) {
            val modeId = if (prefs.openccRegionalIdioms) NativeCoreEngine.OPENCC_TW_TO_SP else NativeCoreEngine.OPENCC_TW_TO_S
            eng.convertText(modeId, text)
        } else {
            val modeId = if (prefs.openccRegionalIdioms) NativeCoreEngine.OPENCC_S_TO_TWP else NativeCoreEngine.OPENCC_S_TO_TW
            eng.convertText(modeId, text)
        }
    }

    private fun activeOpenCcModeId(): Int = if (simplifiedMode) {
        if (prefs.openccRegionalIdioms) NativeCoreEngine.OPENCC_TW_TO_SP else NativeCoreEngine.OPENCC_TW_TO_S
    } else {
        NativeCoreEngine.OPENCC_OFF
    }

    private fun isCurrentAlphaEnglish(): Boolean =
        mode == KeyboardMode.QWERTY_EN ||
            ((mode == KeyboardMode.SYMBOLS_123 || mode == KeyboardMode.SYMBOLS_MORE) &&
                lastAlphaMode == KeyboardMode.QWERTY_EN)

    private fun effectiveEnabledExtLangs(): List<String> =
        if (extLangFuseDisabledSession) emptyList() else prefs.effectiveEnabledExtLangs()

    private fun currentAlphaExtLangId(): String? = when {
        mode == KeyboardMode.EXT_LANG -> activeExtLangId.takeIf { it.isNotBlank() }
        (mode == KeyboardMode.SYMBOLS_123 || mode == KeyboardMode.SYMBOLS_MORE) &&
            lastAlphaMode == KeyboardMode.EXT_LANG -> activeExtLangId.takeIf { it.isNotBlank() }
        else -> null
    }

    private fun ensureExtModeBridge(): ExtModeBridge {
        extModeBridge?.let { return it }
        return ExtModeBridge(
            sink = object : ExtModeBridge.CommitSink {
                override fun emitCommit(text: String) {
                    if (translateModeActive) {
                        currentComposingPreview = ""
                        appendToTranslateSource(text, immediate = true)
                    } else {
                        currentInputConnection?.commitText(text, 1)
                        recordLocalCommittedTail(text)
                    }
                }

                override fun setComposing(text: String) {
                    if (translateModeActive) {
                        currentComposingPreview = text
                        translateBar.setSourceDisplay(translateSourceBuf.toString(), text, translating = translateSourceBuf.isNotEmpty())
                    } else {
                        currentInputConnection?.setComposingText(text, 1)
                    }
                }

                override fun finishComposing() {
                    if (translateModeActive) {
                        if (currentComposingPreview.isNotEmpty()) {
                            currentComposingPreview = ""
                            translateBar.setSourceDisplay(translateSourceBuf.toString(), "", translating = translateSourceBuf.isNotEmpty())
                        }
                    } else {
                        currentInputConnection?.finishComposingText()
                    }
                }

                override fun setCandidates(candidates: List<String>) {
                    candidateBar.setCandidates(candidates, highlightFirstAsDefault = candidates.isNotEmpty())
                }

                override fun clearShiftIfSingle() {
                    if (shiftState == ShiftState.SINGLE) {
                        shiftState = ShiftState.OFF
                        syncKeyboardLayout()
                    }
                }

                override fun deleteBackwardCodePoint() {
                    if (translateModeActive && translateSourceBuf.isNotEmpty()) {
                        val newLen = Character.offsetByCodePoints(translateSourceBuf, translateSourceBuf.length, -1)
                        translateSourceBuf.setLength(newLen)
                        translateBar.setSourceDisplay(translateSourceBuf.toString(), currentComposingPreview, translating = translateSourceBuf.isNotEmpty())
                        scheduleLiveTranslate(immediate = false)
                    } else {
                        val ic = currentInputConnection ?: return
                        val hasSelection = if (lastSelStart >= 0 && lastSelEnd >= 0) {
                            lastSelStart != lastSelEnd
                        } else {
                            !ic.getSelectedText(0).isNullOrEmpty()
                        }
                        if (hasSelection) {
                            ic.commitText("", 1)
                        } else {
                            ic.deleteSurroundingTextInCodePoints(1, 0)
                        }
                    }
                }

                override fun performDefaultEnter() {
                    val ic = currentInputConnection
                    if (translateModeActive && translateSourceBuf.isNotEmpty()) {
                        commitTranslateBufferOnEnter(ic)
                        if (enterIsNewlineMode) {
                            ic?.commitText("\n", 1)
                        }
                        syncKeyboardLayout()
                        return
                    }
                    if (ic == null) return
                    if (enterIsNewlineMode) {
                        ic.commitText("\n", 1)
                    } else if (appImeAction != EditorInfo.IME_ACTION_NONE &&
                        appImeAction != EditorInfo.IME_ACTION_UNSPECIFIED
                    ) {
                        ic.performEditorAction(appImeAction)
                    } else {
                        ic.commitText("\n", 1)
                    }
                }

                override fun onFuseTripped(langOrdinal: Int, permanentlyDisabled: Boolean) {
                    diag.record(
                        DiagnosticsRingBuffer.EVT_EXT_LANG_FUSE,
                        arg0 = langOrdinal,
                        arg1 = if (permanentlyDisabled) 1 else 0,
                    )
                    if (permanentlyDisabled) {
                        extLangFuseDisabledSession = true
                    }
                    activeExtLangId = ""
                    mode = preferredChineseMode()
                    lastAlphaMode = mode
                    shiftState = ShiftState.OFF
                    recordCurrentAppLanguageState()
                    syncKeyboardLayout()
                    topToolbar.showStatus(AppI18n.t("ext.status.fallback_zh", "外語引擎異常，已自動切換回中文"), autoDismissMs = 2_400L)
                }
            },
            lookupExecutor = ioExecutor,
            postToMain = { r -> mainHandler.post(r) },
        ).also { bridge ->
            extModeBridge = bridge
            if (isUserUnlockedSafe() && mountedLangDicts.isNotEmpty()) {
                bridge.setPendingLangDicts(mountedLangDicts)
            }
        }
    }

    private fun persistActiveExtLangIfAllowed(langId: String) {
        if (isLearningBlocked() || isPasswordField || !isUserUnlockedSafe() || isDeviceLockedSafe()) return
        ioExecutor.execute {
            KeyboardWanderPrefs.updateAtomic(this@KeyboardWanderImeService) { cur ->
                cur.copy(activeExtLang = langId)
            }
        }
    }

    private fun switchLanguageMode(targetMode: KeyboardMode, extLangId: String, showToast: Boolean = false) {
        commitActiveComposingIfAny()
        clearStrokeComposing(commitTop = true)
        clearGlideAlternatives()
        mode = targetMode
        if (targetMode == KeyboardMode.EXT_LANG && extLangId.isNotEmpty()) {
            activeExtLangId = extLangId
            ensureExtModeBridge().selectLanguage(extLangId)
            persistActiveExtLangIfAllowed(extLangId)
            if (showToast) {
                val label = ExtLanguageCatalog.entryOf(extLangId)?.let { ExtLanguageCatalog.localizedDisplayName(it) } ?: extLangId
                topToolbar.showStatus(AppI18n.tf("ext.status.switched", "已切換：{lang}", "lang" to label), autoDismissMs = 1_400L)
            }
        } else {
            extModeBridge?.reset()
        }
        lastAlphaMode = mode
        shiftState = ShiftState.OFF
        lastShiftTapMs = 0L
        recordCurrentAppLanguageState()
        if ((mode == KeyboardMode.QWERTY_EN || mode == KeyboardMode.EXT_LANG) && showingNextPredictions) {
            showingNextPredictions = false
            currentNextPredictions = emptyList()
            if (!showingEmailSuggestions) {
                candidateBar.setCandidates(emptyList())
            }
        }
        syncKeyboardLayout()
    }

    private fun closeExtLangPicker() {
        extLangPickerScroll?.visibility = View.GONE
    }

    private fun switchChineseScriptMode(simplified: Boolean, showToast: Boolean = false) {
        if (simplifiedMode != simplified) {
            simplifiedMode = simplified
            val modeId = activeOpenCcModeId()
            engine?.setOpenCcMode(modeId)
            topToolbar.setSimplifiedMode(simplifiedMode)
            if (::voiceBar.isInitialized) voiceBar.setSimplifiedMode(simplifiedMode)
            if (::handwritingPad.isInitialized) handwritingPad.setSimplifiedMode(simplifiedMode)
            diag.record(DiagnosticsRingBuffer.EVT_OPENCC_TOGGLED, arg0 = modeId)
        }
        switchLanguageMode(preferredChineseMode(), "", showToast = false)
        if (showToast) {
            topToolbar.showStatus(
                if (simplified) {
                    AppI18n.t("ext.status.switched_zh_cn", "已切換：簡中")
                } else {
                    AppI18n.t("ext.status.switched_zh_tw", "已切換：繁中")
                },
                autoDismissMs = 1_400L,
            )
        }
    }

    private fun switchToQuickLangId(langId: String) {
        when (langId) {
            ExtLanguageCatalog.BUILTIN_ZH_TW -> switchChineseScriptMode(simplified = false, showToast = true)
            ExtLanguageCatalog.BUILTIN_ZH_CN -> switchChineseScriptMode(simplified = true, showToast = true)
            ExtLanguageCatalog.BUILTIN_EN -> {
                switchLanguageMode(KeyboardMode.QWERTY_EN, "", showToast = false)
                topToolbar.showStatus(AppI18n.t("ext.status.switched_en", "已切換：English"), autoDismissMs = 1_400L)
            }
            else -> if (langId in effectiveEnabledExtLangs()) {
                switchLanguageMode(KeyboardMode.EXT_LANG, langId, showToast = true)
            }
        }
    }

    private fun toggleExtLangPicker() {
        val scroll = extLangPickerScroll ?: return
        if (scroll.visibility == View.VISIBLE) {
            closeExtLangPicker()
        } else {
            showExtLangPicker()
        }
    }

    private fun showExtLangPicker() {
        val scroll = extLangPickerScroll ?: return
        val row = extLangPickerRow ?: return
        val enabledExt = effectiveEnabledExtLangs()
        if (enabledExt.isEmpty() || isPasswordField) {
            toggleTradSimp()
            return
        }
        row.removeAllViews()
        val p = activePaletteCache
        val dp = resources.displayMetrics.density
        scroll.setBackgroundColor(p.candPrimaryBg)
        row.setBackgroundColor(p.candPrimaryBg)
        fun addChip(label: String, selected: Boolean, onClick: () -> Unit) {
            val chip = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding((10f * dp).toInt(), (5f * dp).toInt(), (10f * dp).toInt(), (5f * dp).toInt())
                minimumHeight = (36f * dp).toInt()
                isSelected = selected
                contentDescription = AppI18n.tf(
                    "ext.picker.chip_cd",
                    "{label}，{state}",
                    "label" to label,
                    "state" to if (selected) {
                        AppI18n.t("ext.picker.state_active", "目前使用中")
                    } else {
                        AppI18n.t("ext.picker.state_switch", "切換至此語系")
                    },
                )
                setTextColor(if (selected) p.accentText else p.keyMainText)
                background = GradientDrawable().apply {
                    cornerRadius = 999f * dp
                    setColor(if (selected) p.accentBg else p.keyBg)
                }
                setOnClickListener {
                    closeExtLangPicker()
                    onClick()
                }
            }
            row.addView(
                chip,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = (6f * dp).toInt() },
            )
        }
        addChip(AppI18n.t("ext.cap.zh_tw", "繁中"), mode.traits.isChineseIme && !simplifiedMode) {
            switchChineseScriptMode(simplified = false)
        }
        addChip(AppI18n.t("ext.cap.zh_cn", "簡中"), mode.traits.isChineseIme && simplifiedMode) {
            switchChineseScriptMode(simplified = true)
        }
        addChip(AppI18n.t("ext.cap.en", "En"), mode == KeyboardMode.QWERTY_EN) {
            switchLanguageMode(KeyboardMode.QWERTY_EN, "")
        }
        for (id in enabledExt) {
            val entry = ExtLanguageCatalog.entryOf(id) ?: continue
            addChip(entry.shortLabel, mode == KeyboardMode.EXT_LANG && activeExtLangId == id) {
                switchLanguageMode(KeyboardMode.EXT_LANG, id)
            }
        }
        scroll.visibility = View.VISIBLE
    }

    private fun recordCurrentAppLanguageState() {
        perAppLangCache.record(
            packageName = currentAppPackageName,
            englishMode = isCurrentAlphaEnglish(),
            simplifiedMode = simplifiedMode,
            enabled = prefs.perAppLanguageMemory,
            eligibleField = currentFieldAllowsLanguageMemory && !armorActive && !manualIncognito && !isPasswordField,
            styleProfile = currentStyleProfile,
            extLangId = currentAlphaExtLangId(),
        )
    }

    private fun toggleTradSimp() {
        if (mode == KeyboardMode.EXT_LANG) {
            topToolbar.showStatus(AppI18n.t("ext.status.trad_simp_zh_only", "繁簡轉換僅適用於中文輸入模式"), autoDismissMs = 1_600L)
            return
        }
        simplifiedMode = !simplifiedMode
        val modeId = activeOpenCcModeId()
        engine?.setOpenCcMode(modeId)
        topToolbar.setSimplifiedMode(simplifiedMode)
        if (::voiceBar.isInitialized) voiceBar.setSimplifiedMode(simplifiedMode)
        if (::handwritingPad.isInitialized) handwritingPad.setSimplifiedMode(simplifiedMode)
        recordCurrentAppLanguageState()
        syncKeyboardLayout()
        diag.record(DiagnosticsRingBuffer.EVT_OPENCC_TOGGLED, arg0 = modeId)
    }

    private fun cycleStyleProfile() {
        currentStyleProfile = (currentStyleProfile + 1) % 3
        engine?.setStyleProfile(currentStyleProfile)
        recordCurrentAppLanguageState()
        val label = when (currentStyleProfile) {
            NativeCoreEngine.STYLE_CHAT -> AppI18n.t("kb.style.chat", "風格：聊天口語")
            NativeCoreEngine.STYLE_FORMAL -> AppI18n.t("kb.style.formal", "風格：書面正式")
            else -> AppI18n.t("kb.style.balanced", "風格：均衡")
        }
        topToolbar.showStatus(label, autoDismissMs = 1_400L)
    }

    private fun showFloatingToast(message: String, autoDismissMs: Long = 2_400L) {
        if (!::floatingToastPill.isInitialized || message.isBlank()) return
        mainHandler.removeCallbacks(floatingToastClearRunnable)
        floatingToastPill.animate().cancel()
        floatingToastPill.text = message
        floatingToastPill.visibility = View.VISIBLE
        floatingToastPill.bringToFront()
        if (::bopomofoPillScroll.isInitialized) {
            bopomofoPillScroll.alpha = 0f
        }
        if (floatingToastPill.alpha < 1f) {
            floatingToastPill.animate().alpha(1f).setDuration(120L).start()
        }
        if (::imeWindowRoot.isInitialized) {
            imeWindowRoot.requestLayout()
        }
        mainHandler.postDelayed(floatingToastClearRunnable, autoDismissMs.coerceAtLeast(600L))
    }

    private fun hideFloatingToast(immediate: Boolean = false) {
        mainHandler.removeCallbacks(floatingToastClearRunnable)
        if (!::floatingToastPill.isInitialized) return
        floatingToastPill.animate().cancel()
        if (immediate || floatingToastPill.visibility != View.VISIBLE) {
            floatingToastPill.alpha = 0f
            floatingToastPill.visibility = View.INVISIBLE
            if (::bopomofoPillScroll.isInitialized) {
                bopomofoPillScroll.alpha = 1f
            }
            if (!immediate && ::imeWindowRoot.isInitialized) {
                imeWindowRoot.requestLayout()
            }
            return
        }
        floatingToastPill.animate()
            .alpha(0f)
            .setDuration(180L)
            .withEndAction {
                floatingToastPill.visibility = View.INVISIBLE
                if (::bopomofoPillScroll.isInitialized) {
                    bopomofoPillScroll.alpha = 1f
                }
                if (::imeWindowRoot.isInitialized) {
                    imeWindowRoot.requestLayout()
                }
            }
            .start()
    }

    /**
     * Long-pressing a candidate toggles learned state:
     * - If an existing selection_boost or auto/manual user_phrase record exists -> forget it immediately.
     * - Otherwise, if we have an exact, validated 2..6 char Zhuyin reading -> learn immediately into
     *   encrypted user_phrase (SOURCE_MANUAL) and hot-reload McBopomofo without needing 3 repeats.
     */
    private fun handleCandidateToggleLearn(phrase: String): Boolean {
        if (phrase.isBlank() || isLearningBlocked() || isPasswordField ||
            !isUserUnlockedSafe() || isDeviceLockedSafe() ||
            showingGlideAlternatives || showingStrokeCandidates ||
            showingEmailSuggestions || showingHandwritingCandidates
        ) {
            return false
        }
        if (mode == KeyboardMode.EXT_LANG) {
            showFloatingToast(AppI18n.t("learn.toast.ext_unsupported", "外語模式暫不支援長按加詞"), autoDismissMs = 2_000L)
            return true
        }
        if (phrase in activeShortcutMatches) {
            showFloatingToast(AppI18n.t("learn.toast.shortcut_unsupported", "此為捷徑詞，無法直接學習"), autoDismissMs = 2_000L)
            return true
        }
        if (showingNextPredictions) {
            // Consume long-press so releasing on "補「。」" or predictions never accidentally commits.
            showFloatingToast(AppI18n.t("learn.toast.only_composing", "請在注音組字時長按候選詞"), autoDismissMs = 2_000L)
            return true
        }
        // Snapshot composing reading & Simplified flag on main thread before jumping to dbExecutor.
        val canLearnFromReading = hasActiveComposing && mode != KeyboardMode.QWERTY_EN
        val snapshotReading = if (canLearnFromReading) {
            currentSegmentedReading.ifEmpty { currentReadingText }
        } else {
            ""
        }
        val snapshotSimplified = simplifiedMode
        dbExecutor.execute {
            if (isLearningBlocked() || isPasswordField || !isUserUnlockedSafe() || isDeviceLockedSafe()) {
                return@execute
            }
            val normalizedReading = if (canLearnFromReading) {
                AutoDictLearner.resolveManualPhraseReading(phrase, snapshotReading)
            } else {
                null
            }
            val boostMatches = EncryptedUserDb.queryBoostsExactPhrase(
                context = this,
                phrase = phrase,
            )
            val chainLookupPhrase = if (snapshotSimplified && canLearnFromReading) {
                engine?.convertText(NativeCoreEngine.OPENCC_S_TO_TW, phrase)?.ifEmpty { phrase } ?: phrase
            } else {
                phrase
            }
            val tradSingleBoostMatches = if (chainLookupPhrase != phrase) {
                EncryptedUserDb.queryBoostsExactPhrase(
                    context = this,
                    phrase = chainLookupPhrase,
                ).filter { it.ns == EncryptedUserDb.NS_ZH_SYL || it.ns == EncryptedUserDb.NS_ZH_CTX }
            } else {
                emptyList()
            }
            val chainMatches = if (canLearnFromReading && snapshotReading.isNotEmpty()) {
                EncryptedUserDb.queryContextualChainBoosts(
                    context = this,
                    phrase = chainLookupPhrase,
                    rawReading = snapshotReading,
                )
            } else {
                emptyList()
            }
            val allPhraseMatches = EncryptedUserDb.queryUserPhrasesExactPhrase(
                context = this,
                phrase = phrase,
            )
            val removablePhraseMatches = allPhraseMatches.filter { entry ->
                (entry.source == EncryptedUserDb.SOURCE_AUTO || entry.source == EncryptedUserDb.SOURCE_MANUAL) &&
                    (normalizedReading == null || entry.reading == normalizedReading)
            }
            val allBoostsToRemove = if (tradSingleBoostMatches.isEmpty() && chainMatches.isEmpty()) {
                boostMatches
            } else {
                (boostMatches + tradSingleBoostMatches + chainMatches)
                    .distinctBy { Triple(it.ns, it.key, it.phrase) }
            }
            if (allBoostsToRemove.isNotEmpty() || removablePhraseMatches.isNotEmpty()) {
                var removedBoosts = 0
                for (m in allBoostsToRemove) {
                    if (EncryptedUserDb.deleteBoost(this, m.ns, m.key, m.phrase)) {
                        engine?.removeUserBoost(m.ns, m.key, m.phrase)
                        removedBoosts++
                    }
                }
                var removedPhrases = 0
                for (up in removablePhraseMatches) {
                    if (EncryptedUserDb.deleteUserPhrase(this, up.phrase, up.reading)) {
                        removedPhrases++
                    }
                }
                if (removedBoosts > 0) {
                    val stamp = EncryptedUserDb.dbLastModified(this)
                    lastLoadedShortcutsDbMtime = stamp
                    lastLoadedBoostsDbStamp = stamp
                }
                if (removedPhrases > 0) {
                    reloadUserPhrasesOnDbThread()
                }
                mainHandler.post {
                    if (isLearningBlocked() || isPasswordField) return@post
                    val msg = if (removedBoosts > 0 || removedPhrases > 0) {
                        AppI18n.tf("learn.toast.forgot", "已忘記學習：{phrase}", "phrase" to phrase)
                    } else {
                        AppI18n.t("learn.toast.no_record", "無此詞學習紀錄")
                    }
                    showFloatingToast(msg, autoDismissMs = 2_400L)
                }
                return@execute
            }

            if (normalizedReading != null) {
                val alreadyExternal = allPhraseMatches.any {
                    it.source == EncryptedUserDb.SOURCE_EXTERNAL && it.reading == normalizedReading
                }
                if (alreadyExternal) {
                    mainHandler.post {
                        if (isLearningBlocked() || isPasswordField) return@post
                        showFloatingToast(AppI18n.tf("learn.toast.in_external", "此詞已在外部詞庫：{phrase}", "phrase" to phrase), autoDismissMs = 2_400L)
                    }
                    return@execute
                }
                val ok = EncryptedUserDb.upsertUserPhrase(
                    this,
                    phrase,
                    normalizedReading,
                    weight = 100,
                    source = EncryptedUserDb.SOURCE_MANUAL,
                )
                if (ok) reloadUserPhrasesOnDbThread()
                mainHandler.post {
                    if (isLearningBlocked() || isPasswordField) return@post
                    val msg = if (ok) {
                        AppI18n.tf("learn.toast.learned", "已立即學習：{phrase}", "phrase" to phrase)
                    } else {
                        AppI18n.tf("learn.toast.write_failed", "學習寫入失敗：{phrase}", "phrase" to phrase)
                    }
                    showFloatingToast(msg, autoDismissMs = 2_400L)
                }
            } else {
                mainHandler.post {
                    if (isLearningBlocked() || isPasswordField) return@post
                    showFloatingToast(AppI18n.t("learn.toast.no_record_hint", "無此詞學習紀錄（需完整 2–6 字注音詞）"), autoDismissMs = 2_400L)
                }
            }
        }
        return true
    }

    private fun toggleOfflineVoice(overrideEngineMode: Int? = null) {
        if (::voiceController.isInitialized) {
            voiceController.toggleVoice(overrideEngineMode)
        }
    }

    private fun reloadUserPhrasesOnDbThread() {
        val engRef = engine ?: return
        if (isLearningBlocked() || isDeviceLockedSafe()) return
        val dbStamp = EncryptedUserDb.dbLastModified(this)
        val fp = EncryptedUserDb.getUserPhraseFingerprint(this)
        val freshPhrases = EncryptedUserDb.loadUserPhrases(this, EncryptedUserDb.MAX_USER_PHRASES)
        val ok = engRef.setUserPhrases(EncryptedUserDb.formatForMcBopomofo(freshPhrases))
        if (ok) {
            lastLoadedUserPhrasesFingerprint = fp.orEmpty()
            lastLoadedUserPhrasesDbStamp = dbStamp
        } else {
            lastLoadedUserPhrasesDbStamp = Long.MIN_VALUE
        }
    }

    private fun persistVoiceCorrection(voiceFix: AutoDictLearner.VoiceCorrectionPromotion) {
        dbExecutor.execute {
            if (!prefs.autoLearnDictEnabled || isLearningBlocked() || isPasswordField ||
                !isUserUnlockedSafe() || isDeviceLockedSafe()
            ) return@execute
            var changedPhrase = false
            if (voiceFix.reading.isNotEmpty()) {
                changedPhrase = EncryptedUserDb.upsertUserPhrase(
                    this,
                    voiceFix.rightText,
                    voiceFix.reading,
                    weight = 100,
                    source = EncryptedUserDb.SOURCE_AUTO,
                )
            }
            val addedRule = EncryptedUserDb.insertVoiceRuleIfAbsent(
                this,
                voiceFix.wrongSpoken,
                voiceFix.rightText,
            )
            if (changedPhrase) reloadUserPhrasesOnDbThread()
            if (addedRule) {
                val newRule = VoiceSpokenPunctuationEngine.CustomRule(
                    voiceFix.wrongSpoken,
                    voiceFix.rightText,
                )
                mainHandler.post {
                    if (isLearningBlocked() || isPasswordField) return@post
                    if (cachedVoicePunctRules.size < EncryptedUserDb.MAX_VOICE_PUNCT_RULES &&
                        cachedVoicePunctRules.none { it.spoken == newRule.spoken }
                    ) {
                        cachedVoicePunctRules = listOf(newRule) + cachedVoicePunctRules
                    }
                    if (::topToolbar.isInitialized) {
                        topToolbar.showStatus(
                            AppI18n.tf(
                                "learn.status.voice_correction",
                                "已學會語音糾錯：{wrong} → {right}",
                                "wrong" to voiceFix.wrongSpoken,
                                "right" to voiceFix.rightText,
                            ),
                            autoDismissMs = 2500L,
                        )
                    }
                }
            }
        }
    }

    private fun persistAutoLearnedPhrase(promo: AutoDictLearner.PhrasePromotion) {
        dbExecutor.execute {
            if (!prefs.autoLearnDictEnabled || isLearningBlocked() || isPasswordField ||
                !isUserUnlockedSafe() || isDeviceLockedSafe()
            ) return@execute
            val ok = EncryptedUserDb.upsertUserPhrase(
                this,
                promo.phrase,
                promo.reading,
                weight = promo.weight,
                source = EncryptedUserDb.SOURCE_AUTO,
            )
            if (ok) {
                reloadUserPhrasesOnDbThread()
                mainHandler.post {
                    if (isLearningBlocked() || isPasswordField) return@post
                    if (::topToolbar.isInitialized) {
                        topToolbar.showStatus(
                            AppI18n.tf(
                                "learn.status.auto_promoted",
                                "已自動收錄常用詞：{phrase}",
                                "phrase" to promo.phrase,
                            ),
                            autoDismissMs = 1800L,
                        )
                    }
                }
            }
        }
    }

    private fun dropTypingAutoLearnBuffer() {
        mainHandler.removeCallbacks(typingStitchFlushRunnable)
        autoDictLearner.dropTypingStitchBuffer()
    }

    private fun flushTypingAutoLearn() {
        mainHandler.removeCallbacks(typingStitchFlushRunnable)
        if (!prefs.autoLearnDictEnabled || isLearningBlocked() || isPasswordField ||
            !isUserUnlockedSafe() || isDeviceLockedSafe()
        ) {
            autoDictLearner.dropTypingStitchBuffer()
            return
        }
        val voiceFix = autoDictLearner.flushPendingVoiceCorrection(SystemClock.elapsedRealtime())
        if (voiceFix != null) {
            persistVoiceCorrection(voiceFix)
        }
        val promos = autoDictLearner.flushTypingBurst()
        for (promo in promos) {
            persistAutoLearnedPhrase(promo)
        }
    }

    private fun maybeAutoLearnCommittedPhrase(committed: String, reading: String) {
        if (!prefs.autoLearnDictEnabled || isLearningBlocked() || isPasswordField ||
            !isUserUnlockedSafe() || isDeviceLockedSafe() || !mode.traits.allowsAutoLearn
        ) return
        val nowMs = SystemClock.elapsedRealtime()
        val voiceFix = autoDictLearner.onManualCommitAfterVoice(committed, reading, nowMs)
        if (voiceFix != null) {
            mainHandler.removeCallbacks(typingStitchFlushRunnable)
            persistVoiceCorrection(voiceFix)
            return
        }
        val promos = autoDictLearner.recordTypingCommitWithStitch(committed, reading, nowMs)
        for (promo in promos) {
            persistAutoLearnedPhrase(promo)
        }
        mainHandler.removeCallbacks(typingStitchFlushRunnable)
        if (autoDictLearner.hasPendingTypingStitch()) {
            mainHandler.postDelayed(typingStitchFlushRunnable, TYPING_STITCH_IDLE_FLUSH_MS)
        }
    }

    private fun closeVoiceBarAndKill() {
        if (::voiceController.isInitialized) {
            voiceController.killSession("user_closed_bar")
        }
    }

    private fun isNumericInputField(info: EditorInfo?): Boolean {
        if (info == null) return false
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        return cls == InputType.TYPE_CLASS_NUMBER ||
            cls == InputType.TYPE_CLASS_PHONE ||
            cls == InputType.TYPE_CLASS_DATETIME
    }

    private fun isPasswordInputField(info: EditorInfo?): Boolean {
        if (info == null) return false
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        return (cls == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            )) || (cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
    }

    private fun isSensitiveInputField(info: EditorInfo?): Boolean {
        if (info == null) return false
        if (isPasswordInputField(info)) return true
        if ((info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0) return true
        // Detect OTP / verification / credit-card fields from hintText, fieldName, or privateImeOptions (MASTER-BLUEPRINT §4.2.4)
        val meta = buildString {
            info.hintText?.let { append(it).append(' ') }
            info.fieldName?.let { append(it).append(' ') }
            info.privateImeOptions?.let { append(it) }
        }.lowercase()
        if (meta.isEmpty()) return false
        if (meta.contains("otp") ||
            meta.contains("one-time") ||
            meta.contains("one_time") ||
            meta.contains("password") ||
            meta.contains("passcode") ||
            meta.contains("密碼") ||
            meta.contains("密码") ||
            meta.contains("2fa") ||
            meta.contains("totp") ||
            meta.contains("mnemonic") ||
            meta.contains("助記詞") ||
            meta.contains("私鑰") ||
            meta.contains("身分證") ||
            meta.contains("iban") ||
            meta.contains("認証コード") ||
            meta.contains("パスワード") ||
            meta.contains("인증번호") ||
            meta.contains("비밀번호") ||
            meta.contains("驗證碼") ||
            meta.contains("验证码") ||
            meta.contains("creditcard") ||
            meta.contains("credit_card") ||
            meta.contains("credit card") ||
            meta.contains("card number") ||
            meta.contains("card_number") ||
            meta.contains("cvv") ||
            meta.contains("cvc") ||
            meta.contains("信用卡") ||
            meta.contains("卡號") ||
            meta.contains("安全碼")
        ) return true
        // Word-boundary check for short ASCII sensitive tokens ("pin", "mfa", "ssn") to avoid false positives.
        var i = 0
        while (i < meta.length) {
            if (meta[i] in 'a'..'z' || meta[i] in '0'..'9') {
                val start = i
                while (i < meta.length && (meta[i] in 'a'..'z' || meta[i] in '0'..'9')) i++
                val token = meta.substring(start, i)
                if (token == "pin" || token == "mfa" || token == "ssn") return true
            } else {
                i++
            }
        }
        return false
    }

    private fun isEmailInputField(info: EditorInfo?): Boolean {
        if (info == null) return false
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        return cls == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
            )
    }

    private fun isUriInputField(info: EditorInfo?): Boolean {
        if (info == null) return false
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        return cls == InputType.TYPE_CLASS_TEXT && variation == InputType.TYPE_TEXT_VARIATION_URI
    }

    private fun isAsciiOnlyField(info: EditorInfo?): Boolean {
        if (info == null) return false
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        // Do NOT force English mode on TYPE_TEXT_VARIATION_URI: modern browser address bars double as search bars.
        return cls == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
            )
    }

    private fun isUserUnlockedSafe(): Boolean =
        UserUnlockCache.isUserUnlocked(this, fallbackWhenServiceMissing = false)

    private fun isDeviceLockedSafe(): Boolean {
        val km = cachedKeyguardManager ?: (getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)
            .also { cachedKeyguardManager = it } ?: return false
        return km.isDeviceLocked
    }

    private fun ensureOpenCcDeDir(): String? {
        return runCatching {
            val deCtx = createDeviceProtectedStorageContext()
            // Clean up legacy opencc_v1 (which lacked OpenCC 1.4.2 CJK_Compatibility_Ideographs & STPhrases_Generated)
            val legacy = File(deCtx.filesDir, "opencc_v1")
            if (legacy.exists()) runCatching { legacy.deleteRecursively() }
            val dir = File(deCtx.filesDir, "opencc_v2")
            val stamp = File(dir, ".ready")
            if (!stamp.exists()) {
                dir.mkdirs()
                val files = assets.list("opencc") ?: emptyArray()
                for (name in files) {
                    val tmp = File(dir, "$name.tmp")
                    assets.open("opencc/$name").use { input ->
                        tmp.outputStream().use { output -> input.copyTo(output) }
                    }
                    tmp.renameTo(File(dir, name))
                }
                stamp.writeText("2")
            }
            dir.absolutePath
        }.getOrNull()
    }

    private fun runOnUiThreadSafe(block: () -> Unit) {
        mainHandler.post(block)
    }

    companion object {
        private const val VOICE_PARTIAL_THROTTLE_MS = 120L
        private const val TYPING_STITCH_IDLE_FLUSH_MS = 3_500L
        private const val MAX_TRANSLATE_SOURCE_CHARS = 2_000

        internal data class HorizontalEdgePaddingPx(
            val bodyLeftPx: Int,
            val bodyRightPx: Int,
            val barSidePx: Int,
            val voiceLeftPx: Int,
            val voiceRightPx: Int,
            val translateSidePx: Int,
            val bopomofoMarginPx: Int,
        )

        internal fun computeHorizontalEdgePaddingPx(
            sideEdgePaddingDp: Int,
            sideMarginLeftDp: Int,
            sideMarginRightDp: Int,
            density: Float,
        ): HorizontalEdgePaddingPx {
            val edgeDp = sideEdgePaddingDp.coerceIn(0, 20)
            val leftDp = sideMarginLeftDp.coerceIn(0, 90)
            val rightDp = sideMarginRightDp.coerceIn(0, 90)
            val edgePx = (edgeDp * density).toInt()
            val alignedKeyEdgePx = ((2.5f + edgeDp) * density).toInt()
            return HorizontalEdgePaddingPx(
                bodyLeftPx = ((edgeDp + leftDp) * density).toInt(),
                bodyRightPx = ((edgeDp + rightDp) * density).toInt(),
                barSidePx = maxOf((5f * density).toInt(), alignedKeyEdgePx),
                voiceLeftPx = maxOf((8f * density).toInt(), alignedKeyEdgePx),
                voiceRightPx = maxOf((10f * density).toInt(), alignedKeyEdgePx),
                translateSidePx = maxOf((8f * density).toInt(), alignedKeyEdgePx),
                bopomofoMarginPx = edgePx,
            )
        }
    }
}

package com.keyboardwander.settings

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.AppLocaleResolver
import com.keyboardwander.ipc.EmailHistoryStore
import com.keyboardwander.ipc.EncryptedUserDb
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.KeyFeedbackPlayer
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.OfflineModelRegistry
import com.keyboardwander.ipc.PinnedClipboardStore
import com.keyboardwander.ipc.SettingsIntentExtras
import com.keyboardwander.ipc.SystemVoiceImeHelper
import com.keyboardwander.ipc.ThemeCatalog
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Main Container Settings Shell (runs in default process, physically separated from :ime and :offline_ai).
 *
 * Hosts 5 top-level tabs (`基本` | `進階` | `教學` | `官網` | `贊助`) with lazy tab inflation,
 * atomic delta persistence (`KeyboardWanderPrefs.updateAtomic` + `mutationSeq`),
 * a native bottom 5-second single-step undo banner, and unified download coordination.
 */
class SettingsActivity : Activity() {

    companion object {
        const val EXTRA_SCROLL_TO_HANDWRITING = SettingsIntentExtras.EXTRA_SCROLL_TO_HANDWRITING
        const val EXTRA_SCROLL_TO_VOICE = SettingsIntentExtras.EXTRA_SCROLL_TO_VOICE
        const val EXTRA_SCROLL_TO_TRANSLATE = SettingsIntentExtras.EXTRA_SCROLL_TO_TRANSLATE
        const val EXTRA_SCROLL_TO_CLIPBOARD = SettingsIntentExtras.EXTRA_SCROLL_TO_CLIPBOARD

        private const val TAB_BASIC = 0
        private const val TAB_ADVANCED = 1
        private const val TAB_GUIDE = 2
        private const val TAB_WEBSITE = 3
        private const val TAB_SPONSOR = 4

        private const val STATE_SELECTED_TAB = "state_selected_tab"
        private const val STATE_ADV_EXPANDED_IDS = "state_adv_expanded_ids"
        private const val STATE_ONBOARDING_ACTIVE = "state_onboarding_active"
        private const val STATE_ONBOARDING_STEP = "state_onboarding_step"
        private const val STATE_ONBOARDING_MUTED = "state_onboarding_muted"
        private const val STATE_ONBOARDING_THEME_EXP = "state_onboarding_theme_exp"
        private const val STATE_ONBOARDING_HEIGHT_RESIZE = "state_onboarding_height_resize"
        private const val STATE_ONBOARDING_CAL_APPLIED = "state_onboarding_cal_applied"
        private const val STATE_ONBOARDING_THEME_NAME = "state_onboarding_theme_name"
        private const val STATE_ONBOARDING_VOICE_LABEL = "state_onboarding_voice_label"
        private const val STATE_ONBOARDING_HEIGHT_PCT = "state_onboarding_height_pct"
        private const val STATE_ONBOARDING_COMPLETED = "state_onboarding_completed"
        private const val STATE_SEARCH_OPEN = "state_search_open"
        private const val STATE_SEARCH_CAT = "state_search_cat"
        private const val STATE_SEARCH_BRANCH = "state_search_branch"
        private const val STATE_CALIBRATION_SESSION = "state_calibration_session"

        private const val REQ_WIZARD_PERMS = 1001
        private const val REQ_VOICE_BG_NOTIFY = 1002
        private const val UNDO_BANNER_TIMEOUT_MS = 5000L
        private const val PREFS_SAVE_DEBOUNCE_MS = 150L
    }

    private data class PendingUndo(
        val label: String,
        val revertPrefs: (KeyboardWanderPrefs) -> KeyboardWanderPrefs,
        val prevPreferredOfflineVoiceMode: Int,
    )

    private var isDebuggable: Boolean = false
    private lateinit var uiStore: SettingsUiStore
    private lateinit var downloadCoordinator: SettingsDownloadCoordinator
    private val saveExecutor: ExecutorService = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        LinkedBlockingQueue(),
        { r -> Thread(r, "fk-settings-prefs").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardPolicy(),
    )
    // Dedicated low-priority executor for SQLCipher / KeyStore I/O so prefs persistence never stalls behind StrongBox.
    private val dbIoExecutor: ExecutorService = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        LinkedBlockingQueue(),
        { r ->
            Thread(r, "fk-settings-db").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
            }
        },
        ThreadPoolExecutor.DiscardPolicy(),
    )
    // Dedicated network executor for Settings HTTPS calls (e.g. opt-in Pixel Board manifest/pack downloads)
    // so slow socket timeouts never starve the single-threaded SQLCipher dbIoExecutor.
    private val networkExecutor: ExecutorService = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        LinkedBlockingQueue(),
        { r -> Thread(r, "fk-settings-net").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardPolicy(),
    )
    private var cachedImm: InputMethodManager? = null
    @Volatile private var cachedSpeechServiceReady: Boolean = false
    private var screenOffReceiverRegistered: Boolean = false
    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                flushPendingPrefsSave()
                dbIoExecutor.execute {
                    EncryptedUserDb.closeSessionCache()
                    EmailHistoryStore.clearKeyCache()
                    PinnedClipboardStore.clearKeyCache()
                }
            }
        }
    }
    private val pendingPrefsTransforms = ArrayList<(KeyboardWanderPrefs) -> KeyboardWanderPrefs>()
    private val pendingSaveRunnable = Runnable { flushPendingPrefsSave() }

    private val shellThemeAppliers = ArrayList<(ImeThemePalette) -> Unit>()
    private val guideThemeAppliers = ArrayList<(ImeThemePalette) -> Unit>()
    private val websiteThemeAppliers = ArrayList<(ImeThemePalette) -> Unit>()
    private val sponsorThemeAppliers = ArrayList<(ImeThemePalette) -> Unit>()

    private var activePalette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, false)
    private var lastAppliedBasicPalette: ImeThemePalette? = null
    private var lastAppliedAdvancedPalette: ImeThemePalette? = null
    private var lastAppliedGuidePalette: ImeThemePalette? = null
    private var lastAppliedWebsitePalette: ImeThemePalette? = null
    private var lastAppliedSponsorPalette: ImeThemePalette? = null

    private var prefs: KeyboardWanderPrefs = KeyboardWanderPrefs()
    private var inflatedUiSlug: String = AppLocaleResolver.DEFAULT_ZH_TW
    private var mutationSeq: Long = 0L

    private lateinit var mainFrame: FrameLayout
    private lateinit var mainScrollView: ScrollView
    private lateinit var rootContainer: LinearLayout
    private lateinit var tabBasicContainer: LinearLayout
    private lateinit var tabAdvancedContainer: LinearLayout
    private lateinit var tabGuideContainer: LinearLayout
    private lateinit var tabWebsiteContainer: LinearLayout
    private lateinit var tabSponsorContainer: LinearLayout
    private val tabButtons = ArrayList<TextView>(5)
    private var selectedTabIndex: Int = TAB_BASIC

    private var basicSection: BasicSettingsSection? = null
    private var advancedSection: AdvancedSettingsSection? = null
    private var touchBiasFirstPromptChecked = false
    private var prefsLoadedInResume = false
    private var sponsorSection: SupportAndSponsorSection? = null
    private var feedbackPlayer: KeyFeedbackPlayer? = null
    private var guideTabInflated: Boolean = false
    private var websiteTabInflated: Boolean = false
    private var sponsorTabInflated: Boolean = false
    private var pendingRestoredAdvExpandedIds: ArrayList<String>? = null

    private lateinit var previewOverlay: KeyboardPreviewOverlayView
    private lateinit var previewCloseBtn: ImageButton
    private var onboardingWizardOverlay: OnboardingCardWizardOverlay? = null
    private var onboardingBackCallback: Any? = null
    private var searchOverlay: SettingsChipSearchOverlay? = null
    private var searchBackCallback: Any? = null
    private var previewOverlayEnabled: Boolean = false
    private var previewOverlayAlpha: Float = 0.72f
    private var imeVisibleNow: Boolean = false
    private var sysLeftInsetPx: Int = 0
    private var sysTopInsetPx: Int = 0
    private var sysRightInsetPx: Int = 0
    private var sysBottomInsetPx: Int = 0
    private var imeBottomInsetPx: Int = 0

    // Native bottom 5-second [復原] undo banner
    private lateinit var undoBanner: LinearLayout
    private lateinit var undoLabelView: TextView
    private lateinit var undoActionBtn: TextView
    private var pendingUndo: PendingUndo? = null
    private val undoDismissRunnable = Runnable { dismissUndoBanner() }
    private var pendingShowImeRunnable: Runnable? = null

    // Wizard status snapshot + live ContentObserver for immediate IME enable/selection updates
    private val mainHandler = Handler(Looper.getMainLooper())
    private var wizardStep1Ok: Boolean = false
    private var wizardStep2Ok: Boolean = false
    private var wizardStep3Ok: Boolean = false
    private var wizardVoicePermOk: Boolean = false
    private var wizardNotifPermOk: Boolean = true
    private var imeSettingsObserverRegistered: Boolean = false
    private val wizardRecheckRunnable = Runnable {
        if (!isFinishing && !isDestroyed) {
            refreshWizardStatusAndRender()
        }
    }
    private val touchBiasPromptRunnable = Runnable {
        if (!isFinishing && !isDestroyed && hasWindowFocus()) {
            maybeShowFirstTimeTouchBiasPrompt(prefs)
        }
    }
    private val imeSettingsObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) = onChange(selfChange, null)
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            if (!isFinishing && !isDestroyed) {
                refreshWizardStatusAndRender()
                scheduleWizardStatusRecheck()
            }
        }
    }

    private var pendingVoiceBgDownloadStart: ((allowBackground: Boolean) -> Unit)? = null

    private val downloadListener: (DownloadUiState) -> Unit = { state ->
        if (!isFinishing && !isDestroyed) {
            renderVisibleTabDownloads(state)
        }
    }

    private val voiceQueueListener: () -> Unit = {
        runOnUiThread {
            if (!isFinishing && !isDestroyed && ::downloadCoordinator.isInitialized) {
                basicSection?.renderDownloads(downloadCoordinator.currentState)
                advancedSection?.refreshVoiceQueueUi()
            }
        }
    }

    private val density: Float get() = resources.displayMetrics.density
    private val strokePx: Float get() = 1.85f * density

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!isDebuggable) {
            window.setFlags(
                WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching { window.setHideOverlayWindows(true) }
            }
        }

        uiStore = SettingsUiStore(this)
        cachedImm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        cachedSpeechServiceReady = runCatching {
            SystemVoiceImeHelper.isSpeechServiceReady(this, forceRefresh = true)
        }.getOrDefault(false)
        runCatching {
            val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenOffReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(screenOffReceiver, filter)
            }
            screenOffReceiverRegistered = true
        }
        prefs = KeyboardWanderPrefs.load(this)
        AppI18n.init(this, prefs.appUiLang)
        inflatedUiSlug = AppI18n.requestedEffectiveSlug
        if (KeyboardWanderPrefs.isOfflineVoiceMode(prefs.voiceEngineMode)) {
            uiStore.writePreferredOfflineVoiceMode(prefs.voiceEngineMode)
        }
        saveExecutor.execute {
            OfflineModelRegistry.purgeLegacyVoiceModels(this@SettingsActivity)
        }
        activePalette = ThemeCatalog.resolve(prefs.themeId, isSystemDarkMode())

        downloadCoordinator = SettingsDownloadCoordinator(
            context = this,
            uiStore = uiStore,
            prefsProvider = { prefs },
            onVoiceEngineAutoUpdated = { newMode ->
                mutatePrefsDelta { cur -> cur.copy(voiceEngineMode = newMode) }
            },
        )
        VoiceDownloadQueue.bindCoordinator(this, downloadCoordinator)
        VoiceDownloadQueue.addListener(voiceQueueListener)

        val padH = dp(20f)
        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, dp(14f), padH, dp(64f))
        }

        buildBrandHeader(rootContainer)
        buildSettingsTabBar(rootContainer)

        tabBasicContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        tabAdvancedContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        tabGuideContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        tabWebsiteContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        tabSponsorContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        rootContainer.addView(tabBasicContainer)
        rootContainer.addView(tabAdvancedContainer)
        rootContainer.addView(tabGuideContainer)
        rootContainer.addView(tabWebsiteContainer)
        rootContainer.addView(tabSponsorContainer)

        mainScrollView = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            addView(rootContainer)
        }

        previewOverlay = KeyboardPreviewOverlayView(this).apply {
            visibility = View.GONE
            alpha = previewOverlayAlpha
            updatePreview(prefs, activePalette)
            addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
                if ((bottom - top) != (oldBottom - oldTop)) {
                    updatePreviewCloseButtonPosition()
                    updateUndoBannerInsets()
                }
            }
        }

        previewCloseBtn = ImageButton(this).apply {
            visibility = View.GONE
            setImageDrawable(SettingsIconDrawable(SettingsIcon.CLOSE, dp(16f), activePalette.accentText, strokePx))
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = AppI18n.t("common.close", "關閉")
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(activePalette.accentBg)
            }
            setOnClickListener { disablePreviewOverlay() }
        }

        undoBanner = buildUndoBanner()

        mainFrame = FrameLayout(this).apply {
            addView(
                mainScrollView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
            addView(
                previewOverlay,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM,
                ),
            )
            addView(
                previewCloseBtn,
                FrameLayout.LayoutParams(dp(48f), dp(48f), Gravity.BOTTOM or Gravity.END).apply {
                    marginEnd = dp(2f)
                },
            )
            addView(
                undoBanner,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM,
                ).apply {
                    marginStart = dp(16f)
                    marginEnd = dp(16f)
                    bottomMargin = dp(16f)
                },
            )
        }

        searchOverlay = SettingsChipSearchOverlay(
            context = this,
            initialPalette = activePalette,
            prefsProvider = { prefs },
            onSelectTarget = { target -> executeSearchJump(target) },
            onModalVisibilityChanged = { isOpen ->
                mainScrollView.importantForAccessibility = if (isOpen) {
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                } else {
                    View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                }
                undoBanner.importantForAccessibility = if (isOpen) {
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                } else {
                    View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                }
                if (isOpen) {
                    disablePreviewOverlay()
                    registerSearchBackCallback()
                } else {
                    unregisterSearchBackCallback()
                }
                refreshPreviewOverlayVisibility()
            },
            onOpenAppLanguagePicker = { showAppLanguagePickerDialog() },
        ).also { it.attachTo(mainFrame) }

        shellThemeAppliers.add { p ->
            mainFrame.setBackgroundColor(p.appBg)
            mainScrollView.setBackgroundColor(p.appBg)
            rootContainer.setBackgroundColor(p.appBg)
            styleUndoBanner(p)
            searchOverlay?.applyPalette(p)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            mainFrame.setOnApplyWindowInsetsListener { _, insets ->
                val sys = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val ime = insets.getInsets(WindowInsets.Type.ime())
                sysLeftInsetPx = sys.left
                sysTopInsetPx = sys.top
                sysRightInsetPx = sys.right
                sysBottomInsetPx = sys.bottom
                imeBottomInsetPx = ime.bottom
                imeVisibleNow = ime.bottom > 0
                mainScrollView.setPadding(sys.left, sys.top, sys.right, maxOf(sys.bottom, ime.bottom))
                previewOverlay.setSystemNavBottomPx(sys.bottom)
                onboardingWizardOverlay?.updateSystemInsets(sys.top, sys.bottom)
                onboardingWizardOverlay?.updateImeBottomInset(ime.bottom)
                refreshPreviewOverlayVisibility()
                updateUndoBannerInsets()
                if (imeVisibleNow) {
                    mainScrollView.post {
                        val focused = currentFocus ?: return@post
                        val r = Rect(0, 0, focused.width, focused.height + dp(28f))
                        focused.requestRectangleOnScreen(r, false)
                    }
                }
                insets
            }
        } else {
            // API 28-29 fallback: detect adjustResize IME visibility so preview & search FAB auto-hide.
            val visibleRect = Rect()
            mainFrame.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                v.getWindowVisibleDisplayFrame(visibleRect)
                val screenH = resources.displayMetrics.heightPixels
                val keyboardPx = (screenH - visibleRect.bottom).coerceAtLeast(0)
                val nowVisible = keyboardPx > dp(120f)
                if (nowVisible != imeVisibleNow) {
                    imeVisibleNow = nowVisible
                    imeBottomInsetPx = if (nowVisible) keyboardPx else 0
                    refreshPreviewOverlayVisibility()
                    updateUndoBannerInsets()
                }
            }
        }

        mainFrame.filterTouchesWhenObscured = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            mainFrame.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
        }
        setContentView(mainFrame)

        pendingRestoredAdvExpandedIds = savedInstanceState?.getStringArrayList(STATE_ADV_EXPANDED_IDS)
        refreshWizardStatusSnapshot()

        // Resolve initial tab BEFORE inflating any tab so onCreate only inflates the target tab
        val initialDeepLink = consumeDeepLinkTarget(intent)
        val initialTab = when {
            initialDeepLink != null -> initialDeepLink.primaryTab
            savedInstanceState != null -> savedInstanceState.getInt(STATE_SELECTED_TAB, TAB_BASIC).coerceIn(TAB_BASIC, TAB_SPONSOR)
            else -> uiStore.readLastPrimaryTab().coerceIn(TAB_BASIC, TAB_ADVANCED)
        }

        downloadCoordinator.addListener(downloadListener, emitCurrent = false)
        downloadCoordinator.attachAndRefresh()

        // Reconcile any settled PENDING Play Billing tips on startup without eagerly inflating Tab 3 UI
        sponsorSection = SupportAndSponsorSection(
            activity = this,
            themeAppliers = sponsorThemeAppliers,
        ).also { it.startBackgroundReconcile() }

        selectSettingsTab(initialTab, persistPrimaryTab = false)
        applyThemeToActivity(activePalette)

        if (initialDeepLink != null) {
            scrollToDeepLinkTarget(initialDeepLink)
        } else if (savedInstanceState?.getBoolean(STATE_ONBOARDING_ACTIVE, false) == true) {
            val stepName = savedInstanceState.getString(STATE_ONBOARDING_STEP).orEmpty()
            val restoredStep = runCatching { OnboardingStep.valueOf(stepName) }.getOrDefault(OnboardingStep.ENTRY)
            val savedHeightAdjusted = savedInstanceState.getInt(STATE_ONBOARDING_HEIGHT_PCT, -1)
            val restoredState = OnboardingWizardState(
                step = restoredStep,
                soundMuted = savedInstanceState.getBoolean(STATE_ONBOARDING_MUTED, false),
                themePickerExpanded = savedInstanceState.getBoolean(STATE_ONBOARDING_THEME_EXP, false),
                heightResizeActive = savedInstanceState.getBoolean(STATE_ONBOARDING_HEIGHT_RESIZE, false),
                calibrationApplied = savedInstanceState.getBoolean(STATE_ONBOARDING_CAL_APPLIED, false),
                selectedThemeName = savedInstanceState.getString(STATE_ONBOARDING_THEME_NAME),
                voiceChoiceLabel = savedInstanceState.getString(STATE_ONBOARDING_VOICE_LABEL),
                heightAdjustedPercent = savedHeightAdjusted.takeIf { it > 0 },
                completed = savedInstanceState.getBoolean(STATE_ONBOARDING_COMPLETED, false),
            )
            val overlay = obtainOnboardingWizardOverlay()
            overlay.applyPalette(activePalette)
            overlay.updateSystemInsets(sysTopInsetPx, sysBottomInsetPx)
            overlay.updateImeBottomInset(imeBottomInsetPx)
            overlay.restoreAndOpen(restoredState)
            registerOnboardingBackCallback()
            refreshPreviewOverlayVisibility()
        } else if (savedInstanceState?.getBoolean(STATE_SEARCH_OPEN, false) == true) {
            searchOverlay?.restoreState(
                SettingsSearchModalState(
                    isOpen = true,
                    selectedCategoryId = savedInstanceState.getString(STATE_SEARCH_CAT),
                    selectedBranchId = savedInstanceState.getString(STATE_SEARCH_BRANCH),
                ),
            )
        }
        val savedCalSession = savedInstanceState?.getString(STATE_CALIBRATION_SESSION)
        if (!savedCalSession.isNullOrBlank()) {
            TouchBiasCalibrationSection.launchCalibrationDialog(
                context = this,
                prefs = prefs,
                palette = activePalette,
                bypassCooldown = true,
                restoredStateJson = savedCalSession,
                onApplied = { res ->
                    mutatePrefsDelta { cur ->
                        TouchBiasCalibrationSection.applySpatialResultToPrefs(cur, res)
                    }
                },
            )
        }
        refreshPreviewOverlayVisibility()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_SELECTED_TAB, selectedTabIndex)
        val expandedIds = advancedSection?.getExpandedCategoryIds() ?: pendingRestoredAdvExpandedIds
        if (expandedIds != null) {
            outState.putStringArrayList(STATE_ADV_EXPANDED_IDS, ArrayList(expandedIds))
        }
        val wiz = onboardingWizardOverlay
        if (wiz != null && wiz.isWizardActive()) {
            val st = wiz.exportState()
            outState.putBoolean(STATE_ONBOARDING_ACTIVE, true)
            outState.putString(STATE_ONBOARDING_STEP, st.step.name)
            outState.putBoolean(STATE_ONBOARDING_MUTED, st.soundMuted)
            outState.putBoolean(STATE_ONBOARDING_THEME_EXP, st.themePickerExpanded)
            outState.putBoolean(STATE_ONBOARDING_HEIGHT_RESIZE, st.heightResizeActive)
            outState.putBoolean(STATE_ONBOARDING_CAL_APPLIED, st.calibrationApplied)
            outState.putString(STATE_ONBOARDING_THEME_NAME, st.selectedThemeName)
            outState.putString(STATE_ONBOARDING_VOICE_LABEL, st.voiceChoiceLabel)
            outState.putInt(STATE_ONBOARDING_HEIGHT_PCT, st.heightAdjustedPercent ?: -1)
            outState.putBoolean(STATE_ONBOARDING_COMPLETED, st.completed)
        }
        val srch = searchOverlay
        if (srch != null && srch.isModalOpen()) {
            val st = srch.exportState()
            outState.putBoolean(STATE_SEARCH_OPEN, true)
            outState.putString(STATE_SEARCH_CAT, st.selectedCategoryId)
            outState.putString(STATE_SEARCH_BRANCH, st.selectedBranchId)
        }
        TouchBiasCalibrationSection.exportActiveSession(this)?.let {
            outState.putString(STATE_CALIBRATION_SESSION, it)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val effectiveSlug = AppLocaleResolver.resolveEffectiveSlug(
            prefs.appUiLang,
            AppLocaleResolver.detectSystemLocales(this),
        )
        if (effectiveSlug != inflatedUiSlug) {
            AppI18n.init(this, prefs.appUiLang)
            recreate()
            return
        }
        if (prefs.themeId == ThemeCatalog.SYSTEM_AUTO_ID) {
            applyThemeToActivity(ThemeCatalog.resolve(prefs.themeId, isSystemDarkMode()))
        }
        onboardingWizardOverlay?.onViewportChanged()
        searchOverlay?.onViewportChanged()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) {
            setIntent(intent)
        }
        val target = consumeDeepLinkTarget(intent)
        if (target != null) {
            searchOverlay?.closeModal(immediate = true)
            selectSettingsTab(target.primaryTab, persistPrimaryTab = false)
            scrollToDeepLinkTarget(target)
        }
    }

    override fun onStart() {
        super.onStart()
        registerImeSettingsObserver()
        refreshWizardStatusAndRender()
    }

    override fun onResume() {
        super.onResume()
        OfflineModelRegistry.invalidateCache()
        cachedSpeechServiceReady = runCatching {
            SystemVoiceImeHelper.isSpeechServiceReady(this, forceRefresh = true)
        }.getOrDefault(false)
        refreshWizardStatusAndRender()
        scheduleWizardStatusRecheck()
        downloadCoordinator.refreshAll()
        advancedSection?.onResume()
        sponsorSection?.onResume()

        val resumeSeq = mutationSeq
        saveExecutor.execute {
            val loaded = KeyboardWanderPrefs.load(this@SettingsActivity)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (resumeSeq == mutationSeq) {
                    prefs = loaded
                    val effectiveSlug = AppLocaleResolver.resolveEffectiveSlug(
                        loaded.appUiLang,
                        AppLocaleResolver.detectSystemLocales(this@SettingsActivity),
                    )
                    if (effectiveSlug != inflatedUiSlug) {
                        AppI18n.init(this@SettingsActivity, loaded.appUiLang)
                        recreate()
                        return@runOnUiThread
                    }
                    if (KeyboardWanderPrefs.isOfflineVoiceMode(loaded.voiceEngineMode)) {
                        uiStore.writePreferredOfflineVoiceMode(loaded.voiceEngineMode)
                    }
                    val resolved = ThemeCatalog.resolve(loaded.themeId, isSystemDarkMode())
                    if (resolved != activePalette) {
                        applyThemeToActivity(resolved)
                    } else {
                        renderVisibleTab()
                        searchOverlay?.refreshIfOpen()
                    }
                }
                prefsLoadedInResume = true
                scheduleFirstTimeTouchBiasPromptIfReady()
            }
        }
    }

    private fun scheduleFirstTimeTouchBiasPromptIfReady() {
        if (touchBiasFirstPromptChecked || !prefsLoadedInResume) return
        // Never interrupt fresh-install users before they finish ALL 3 quick-setup steps
        // (1: enable IME, 2: select default IME, 3: grant offline voice microphone permission).
        if (!wizardStep1Ok || !wizardStep2Ok || !wizardStep3Ok) return
        mainHandler.removeCallbacks(touchBiasPromptRunnable)
        mainHandler.postDelayed(touchBiasPromptRunnable, 320L)
    }

    private fun maybeShowFirstTimeTouchBiasPrompt(loaded: KeyboardWanderPrefs) {
        if (touchBiasFirstPromptChecked || !prefsLoadedInResume) return
        // Wait until the user has completed all 3 quick-setup steps (enabled, default IME, voice perm).
        // Do NOT set touchBiasFirstPromptChecked = true here so the one-shot card wizard appears
        // right after they complete quick setup.
        if (!wizardStep1Ok || !wizardStep2Ok || !wizardStep3Ok) return
        if (!TouchBiasMath.shouldShowFirstTimeCalibrationPrompt(loaded, imeEnabledAndSelected = true)) {
            touchBiasFirstPromptChecked = true
            return
        }

        // Persist immediately via atomic mutationSeq-tracked delta so it auto-shows strictly ONCE
        // without racing with onResume()'s async load (resets only on fresh reinstall).
        markOnboardingPromptDismissedImmediate()
        launchOnboardingCardWizard(isAutoFirstTime = true)
    }

    private fun markOnboardingPromptDismissedImmediate() {
        touchBiasFirstPromptChecked = true
        if (!prefs.touchBiasPromptDismissed) {
            mutatePrefsDelta { cur -> cur.copy(touchBiasPromptDismissed = true) }
            flushPendingPrefsSave()
        }
    }

    private fun registerOnboardingBackCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (onboardingBackCallback != null) return
        val cb = OnBackInvokedCallback {
            onboardingWizardOverlay?.handleBackPress()
        }
        runCatching {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                cb,
            )
            onboardingBackCallback = cb
        }
    }

    private fun unregisterOnboardingBackCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val cb = onboardingBackCallback as? OnBackInvokedCallback ?: return
        onboardingBackCallback = null
        runCatching {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(cb)
        }
    }

    private fun registerSearchBackCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (searchBackCallback != null) return
        val cb = OnBackInvokedCallback {
            searchOverlay?.handleBackPress()
        }
        runCatching {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                cb,
            )
            searchBackCallback = cb
        }
    }

    private fun unregisterSearchBackCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val cb = searchBackCallback as? OnBackInvokedCallback ?: return
        searchBackCallback = null
        runCatching {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(cb)
        }
    }

    private fun obtainOnboardingWizardOverlay(): OnboardingCardWizardOverlay {
        onboardingWizardOverlay?.let { return it }
        val overlay = OnboardingCardWizardOverlay(
            context = this,
            initialPalette = activePalette,
            prefsProvider = { prefs },
            voiceStateProvider = { downloadCoordinator.currentState.voice },
            onPlayChime = { celebrate, muted ->
                obtainFeedbackPlayer().playOnboardingChime(celebrate = celebrate, muted = muted)
            },
            onLaunchCalibration = { onCalClosed ->
                TouchBiasCalibrationSection.launchCalibrationDialog(
                    context = this,
                    prefs = prefs,
                    palette = activePalette,
                    bypassCooldown = true,
                    onApplied = { res ->
                        mutatePrefsDelta { cur ->
                            TouchBiasCalibrationSection.applySpatialResultToPrefs(cur, res)
                        }
                    },
                    onClosed = onCalClosed,
                )
            },
            onSelectTheme = { themeId ->
                mutatePrefsDelta { cur -> cur.copy(themeId = themeId) }
            },
            onStartVoiceBackgroundDownload = { pack ->
                startOnboardingVoiceBackgroundDownload(pack)
            },
            onSelectAlreadyInstalledVoice = { pack ->
                mutatePrefsDelta { cur -> cur.copy(voiceEngineMode = pack.engineMode) }
            },
            onLaunchLiveHeightResize = {
                flushPendingPrefsSave()
                launchLiveKeyboardResize(showLaunchToast = false)
            },
            onFinishLiveHeightResize = { onLoaded ->
                runCatching {
                    val imm = cachedImm ?: (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                    imm?.hideSoftInputFromWindow(mainFrame.windowToken, 0)
                }
                basicSection?.quickTryInput?.clearFocus()
                val seq = mutationSeq
                if (saveExecutor.isShutdown) {
                    onLoaded(prefs.heightPercent)
                } else {
                    saveExecutor.execute {
                        val fresh = KeyboardWanderPrefs.load(this@SettingsActivity)
                        runOnUiThread {
                            if (isFinishing || isDestroyed) return@runOnUiThread
                            if (seq == mutationSeq) {
                                prefs = fresh
                                if (::previewOverlay.isInitialized) {
                                    previewOverlay.updatePreview(fresh, activePalette)
                                }
                                renderVisibleTab()
                            }
                            onLoaded(fresh.heightPercent)
                        }
                    }
                }
            },
            onClosed = { completed, focusQuickTry ->
                unregisterOnboardingBackCallback()
                if (::previewOverlay.isInitialized) {
                    previewOverlay.alpha = previewOverlayAlpha
                    previewOverlay.updatePreview(prefs, activePalette)
                }
                refreshPreviewOverlayVisibility()
                if (completed && focusQuickTry && !isFinishing && !isDestroyed) {
                    selectSettingsTab(TAB_BASIC, persistPrimaryTab = true)
                    mainScrollView.smoothScrollTo(0, 0)
                    val input = basicSection?.quickTryInput
                    if (input != null) {
                        input.requestFocus()
                        input.postDelayed({
                            if (isFinishing || isDestroyed) return@postDelayed
                            val imm = cachedImm ?: (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                            imm?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
                        }, 160L)
                    }
                }
            },
        )
        overlay.updateSystemInsets(sysTopInsetPx, sysBottomInsetPx)
        overlay.updateImeBottomInset(imeBottomInsetPx)
        val previewIdx = mainFrame.indexOfChild(previewOverlay)
        val insertIdx = if (previewIdx >= 0) previewIdx else mainFrame.childCount
        mainFrame.addView(
            overlay,
            insertIdx,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        onboardingWizardOverlay = overlay
        return overlay
    }

    private fun launchOnboardingCardWizard(isAutoFirstTime: Boolean) {
        if (isFinishing || isDestroyed) return
        searchOverlay?.closeModal(immediate = true)
        val overlay = obtainOnboardingWizardOverlay()
        if (overlay.isWizardActive()) return
        dismissUndoBanner()
        runCatching {
            val imm = cachedImm ?: (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
            imm?.hideSoftInputFromWindow(mainFrame.windowToken, 0)
        }
        overlay.applyPalette(activePalette)
        overlay.updateSystemInsets(sysTopInsetPx, sysBottomInsetPx)
        overlay.updateImeBottomInset(imeBottomInsetPx)
        overlay.open()
        registerOnboardingBackCallback()
        refreshPreviewOverlayVisibility()
        if (isAutoFirstTime || (wizardStep1Ok && wizardStep2Ok && wizardStep3Ok)) {
            markOnboardingPromptDismissedImmediate()
        }
    }

    private fun startOnboardingVoiceBackgroundDownload(pack: VoiceModelDownloader.Pack): OnboardingVoiceStartResult {
        if (downloadCoordinator.currentState.voice.isBusy) {
            SettingsFeedbackGuard.showToast(this, AppI18n.t("voice.dl_busy_bg", "目前已有語音模型正在背景下載中"), Toast.LENGTH_SHORT)
            return OnboardingVoiceStartResult.ALREADY_BUSY_OTHER
        }
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingVoiceBgDownloadStart = { allowBg ->
                downloadCoordinator.startVoiceDownload(
                    pack = pack,
                    selectOnComplete = true,
                    notifyBackgroundProgress = allowBg,
                )
            }
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_VOICE_BG_NOTIFY)
            return OnboardingVoiceStartResult.PENDING_NOTIFICATION_PERMISSION
        } else {
            downloadCoordinator.startVoiceDownload(
                pack = pack,
                selectOnComplete = true,
                notifyBackgroundProgress = true,
            )
            SettingsFeedbackGuard.showToast(
                this,
                AppI18n.tf("voice.dl_started_bg", "已於背景開始下載 {name}（~{mb} MB）", "name" to pack.localizedDisplayName(), "mb" to pack.approxMb),
                Toast.LENGTH_SHORT,
            )
            return OnboardingVoiceStartResult.STARTED_BACKGROUND
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (onboardingWizardOverlay?.handleBackPress() == true) {
            return
        }
        if (searchOverlay?.handleBackPress() == true) {
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    @Deprecated("Deprecated in Activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        advancedSection?.onActivityResult(requestCode, resultCode, data)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_VOICE_BG_NOTIFY) {
            val pending = pendingVoiceBgDownloadStart
            pendingVoiceBgDownloadStart = null
            val notifyGranted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
            pending?.invoke(notifyGranted)
            return
        }
        refreshWizardStatusAndRender()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !isFinishing && !isDestroyed) {
            // System IME picker (showInputMethodPicker) is a dialog and NEVER triggers onResume();
            // refresh immediately on focus return plus a short follow-up for OEM IMMS propagation.
            refreshWizardStatusAndRender()
            scheduleWizardStatusRecheck()
        }
    }

    override fun onPause() {
        flushPendingPrefsSave()
        prefsLoadedInResume = false
        mainHandler.removeCallbacks(wizardRecheckRunnable)
        mainHandler.removeCallbacks(touchBiasPromptRunnable)
        super.onPause()
    }

    override fun onStop() {
        flushPendingPrefsSave()
        unregisterImeSettingsObserver()
        mainHandler.removeCallbacks(wizardRecheckRunnable)
        mainHandler.removeCallbacks(touchBiasPromptRunnable)
        if (::downloadCoordinator.isInitialized) {
            downloadCoordinator.unbindIdleMlKitServices()
        }
        super.onStop()
    }

    override fun onDestroy() {
        flushPendingPrefsSave()
        unregisterOnboardingBackCallback()
        unregisterSearchBackCallback()
        searchOverlay?.dismissNowSilently()
        searchOverlay = null
        // Dismiss onboarding BEFORE clearForActivity so closing an active Q1 calibration dialog
        // never triggers a stale onCalClosed render + audio chime during teardown.
        onboardingWizardOverlay?.dismissNowSilently()
        onboardingWizardOverlay = null
        SettingsFeedbackGuard.clearForActivity(this)
        unregisterImeSettingsObserver()
        if (screenOffReceiverRegistered) {
            runCatching { unregisterReceiver(screenOffReceiver) }
            screenOffReceiverRegistered = false
        }
        mainHandler.removeCallbacks(wizardRecheckRunnable)
        mainHandler.removeCallbacks(touchBiasPromptRunnable)
        mainHandler.removeCallbacks(pendingSaveRunnable)
        if (::mainFrame.isInitialized) {
            mainFrame.removeCallbacks(undoDismissRunnable)
            pendingShowImeRunnable?.let { mainFrame.removeCallbacks(it) }
        }
        pendingShowImeRunnable = null
        pendingUndo = null
        pendingVoiceBgDownloadStart = null
        if (::downloadCoordinator.isInitialized) {
            downloadCoordinator.removeListener(downloadListener)
            downloadCoordinator.detach()
        }
        VoiceDownloadQueue.removeListener(voiceQueueListener)
        advancedSection?.onDestroy()
        sponsorSection?.destroy()
        sponsorSection = null
        feedbackPlayer?.shutdown()
        feedbackPlayer = null
        networkExecutor.shutdownNow()
        dbIoExecutor.execute {
            EncryptedUserDb.closeSessionCache()
            EmailHistoryStore.clearKeyCache()
            PinnedClipboardStore.clearKeyCache()
        }
        dbIoExecutor.shutdown()
        saveExecutor.shutdown()
        super.onDestroy()
    }

    // -------------------------------------------------------------------------
    // Atomic Delta Mutation & Single-Step Undo Banner
    // -------------------------------------------------------------------------
    private fun mutatePrefsDelta(transform: (KeyboardWanderPrefs) -> KeyboardWanderPrefs) {
        if (isDestroyed) return
        val seq = ++mutationSeq
        val next = transform(prefs)
        prefs = next
        if (KeyboardWanderPrefs.isOfflineVoiceMode(next.voiceEngineMode)) {
            uiStore.writePreferredOfflineVoiceMode(next.voiceEngineMode)
        }
        if (::previewOverlay.isInitialized) {
            previewOverlay.updatePreview(next, activePalette)
        }

        val resolvedPalette = ThemeCatalog.resolve(next.themeId, isSystemDarkMode())
        if (resolvedPalette != activePalette) {
            applyThemeToActivity(resolvedPalette)
        } else {
            renderVisibleTab()
        }

        pendingPrefsTransforms.add(transform)
        mainHandler.removeCallbacks(pendingSaveRunnable)
        mainHandler.postDelayed(pendingSaveRunnable, PREFS_SAVE_DEBOUNCE_MS)
    }

    private fun flushPendingPrefsSave(onPersisted: (() -> Unit)? = null) {
        mainHandler.removeCallbacks(pendingSaveRunnable)
        if (pendingPrefsTransforms.isEmpty()) {
            onPersisted?.invoke()
            return
        }
        val batch = ArrayList(pendingPrefsTransforms)
        pendingPrefsTransforms.clear()
        val seq = mutationSeq
        if (saveExecutor.isShutdown) {
            runCatching {
                KeyboardWanderPrefs.updateAtomic(this@SettingsActivity) { cur ->
                    batch.fold(cur) { acc, fn -> fn(acc) }
                }
            }
            onPersisted?.invoke()
            return
        }
        saveExecutor.execute {
            val persisted = KeyboardWanderPrefs.updateAtomic(this@SettingsActivity) { cur ->
                batch.fold(cur) { acc, fn -> fn(acc) }
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (seq == mutationSeq) {
                    prefs = persisted
                }
                onPersisted?.invoke()
            }
        }
    }

    private fun handleBasicAction(action: BasicAction) {
        val prevPreferredOffline = uiStore.readPreferredOfflineVoiceMode()
        val availability = currentVoiceAvailability()
        val mutation = BasicSettingsProjection.applyAction(
            prefs = prefs,
            preferredOfflineVoiceMode = prevPreferredOffline,
            voiceAvailability = availability,
            action = action,
        )
        if (mutation.blockedMessage != null) {
            SettingsFeedbackGuard.showToast(this, mutation.blockedMessage, Toast.LENGTH_LONG)
            renderVisibleTab()
            return
        }
        uiStore.writePreferredOfflineVoiceMode(mutation.nextPreferredOfflineVoiceMode)
        mutatePrefsDelta(mutation.applyToPrefs)
        val revert = mutation.revertPrefs
        val label = mutation.undoLabel
        if (revert != null && !label.isNullOrBlank()) {
            showUndoBanner(label, revert, prevPreferredOffline)
        }
    }

    private fun buildUndoBanner(): LinearLayout {
        undoLabelView = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        undoActionBtn = TextView(this).apply {
            text = AppI18n.t("common.undo", "復原")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            setOnClickListener {
                val undo = pendingUndo ?: return@setOnClickListener
                dismissUndoBanner()
                uiStore.writePreferredOfflineVoiceMode(undo.prevPreferredOfflineVoiceMode)
                mutatePrefsDelta(undo.revertPrefs)
            }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            elevation = dp(8f).toFloat()
            setPadding(dp(14f), dp(10f), dp(10f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(14f).toFloat() }
            addView(
                undoLabelView,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(10f)
                },
            )
            addView(
                undoActionBtn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
    }

    private fun styleUndoBanner(p: ImeThemePalette) {
        if (!::undoBanner.isInitialized) return
        (undoBanner.background as? GradientDrawable)?.apply {
            setColor(p.appSurface)
            setStroke(dp(1.5f), p.accentBg)
        }
        undoLabelView.setTextColor(p.appTextPrimary)
        undoActionBtn.setTextColor(p.accentText)
        (undoActionBtn.background as? GradientDrawable)?.setColor(p.accentBg)
    }

    private fun showUndoBanner(
        label: String,
        revertPrefs: (KeyboardWanderPrefs) -> KeyboardWanderPrefs,
        prevPreferredOfflineVoiceMode: Int,
    ) {
        mainFrame.removeCallbacks(undoDismissRunnable)
        pendingUndo = PendingUndo(label, revertPrefs, prevPreferredOfflineVoiceMode)
        undoLabelView.text = label
        styleUndoBanner(activePalette)
        undoBanner.visibility = View.VISIBLE
        updateUndoBannerInsets()
        mainFrame.postDelayed(undoDismissRunnable, UNDO_BANNER_TIMEOUT_MS)
    }

    private fun dismissUndoBanner() {
        if (::mainFrame.isInitialized) {
            mainFrame.removeCallbacks(undoDismissRunnable)
        }
        pendingUndo = null
        if (::undoBanner.isInitialized) {
            undoBanner.visibility = View.GONE
        }
        updateUndoBannerInsets()
    }

    private fun updateUndoBannerInsets() {
        if (!::undoBanner.isInitialized) return
        val lp = undoBanner.layoutParams as? FrameLayout.LayoutParams ?: return
        val previewH = if (::previewOverlay.isInitialized && previewOverlay.visibility == View.VISIBLE) {
            previewOverlay.height
        } else {
            0
        }
        val bottomObstruction = maxOf(sysBottomInsetPx, imeBottomInsetPx, previewH)
        val desiredBottom = bottomObstruction + dp(12f)
        if (lp.bottomMargin != desiredBottom) {
            lp.bottomMargin = desiredBottom
            undoBanner.layoutParams = lp
        }
        val undoExtraBottom = if (undoBanner.visibility == View.VISIBLE) {
            val bannerH = maxOf(undoBanner.height, dp(52f))
            desiredBottom + bannerH + dp(6f)
        } else {
            0
        }
        searchOverlay?.updateInsets(
            sysLeftPx = sysLeftInsetPx,
            sysTopPx = sysTopInsetPx,
            sysRightPx = sysRightInsetPx,
            sysBottomPx = sysBottomInsetPx,
            extraBottomPx = undoExtraBottom,
        )
    }

    // -------------------------------------------------------------------------
    // 4-Tab Lazy Inflation & Visible-Only Sync
    // -------------------------------------------------------------------------
    private fun ensureTabInflated(index: Int) {
        when (index) {
            TAB_BASIC -> {
                if (basicSection == null) {
                    val section = BasicSettingsSection(
                        activity = this,
                        onBasicAction = { action -> handleBasicAction(action) },
                        onJumpToAdvanced = { categoryId, sectionHint ->
                            selectSettingsTab(TAB_ADVANCED, persistPrimaryTab = true)
                            val anchor = advancedSection?.expandAndGetAnchor(categoryId, sectionHint)
                            if (anchor != null) {
                                scrollViewTo(anchor)
                            }
                        },
                        onLaunchLiveResize = { launchLiveKeyboardResize() },
                        onStartVoiceDownload = { pack ->
                            requestVoicePackDownload(pack, selectOnComplete = true)
                        },
                        onCancelVoiceDownload = { downloadCoordinator.cancelVoiceDownload() },
                        onStartHandwritingDownload = { downloadCoordinator.startHandwritingDownload() },
                        onStartBasicFourTranslateDownload = { downloadCoordinator.startBasicFourTranslateDownload() },
                        onRetryFailedTranslateBatch = { downloadCoordinator.retryFailedTranslateBatch() },
                        onRequestWizardPermissions = { requestWizardPermissions() },
                        onRefreshWizardStatus = {
                            refreshWizardStatusSnapshot()
                            renderVisibleTabWizardStatus()
                        },
                        onLaunchOnboardingCards = {
                            launchOnboardingCardWizard(isAutoFirstTime = false)
                        },
                        onPreviewHaptic = { previewPrefs ->
                            obtainFeedbackPlayer().previewHaptic(mainFrame, previewPrefs)
                        },
                        onPreviewSound = { previewPrefs ->
                            obtainFeedbackPlayer().previewSound(previewPrefs)
                        },
                        onOpenAppLanguagePicker = { showAppLanguagePickerDialog() },
                    )
                    basicSection = section
                    tabBasicContainer.addView(section.rootView)
                }
            }
            TAB_ADVANCED -> {
                if (advancedSection == null) {
                    val section = AdvancedSettingsSection(
                        activity = this,
                        ioExecutor = dbIoExecutor,
                        networkExecutor = networkExecutor,
                        downloadCoordinator = downloadCoordinator,
                        uiStore = uiStore,
                        isDebuggable = isDebuggable,
                        initialPalette = activePalette,
                        initialPrefs = prefs,
                        initialPreviewEnabled = previewOverlayEnabled,
                        initialPreviewAlpha = previewOverlayAlpha,
                        onMutatePrefs = { transform -> mutatePrefsDelta(transform) },
                        onLivePreview = { previewPrefs ->
                            if (::previewOverlay.isInitialized) {
                                previewOverlay.updatePreview(previewPrefs, activePalette)
                            }
                        },
                        onPreviewOverlayChanged = { enabled, alphaVal ->
                            previewOverlayEnabled = enabled
                            previewOverlayAlpha = alphaVal
                            if (::previewOverlay.isInitialized) {
                                previewOverlay.alpha = alphaVal
                                previewOverlay.updatePreview(prefs, activePalette)
                            }
                            refreshPreviewOverlayVisibility()
                            updateUndoBannerInsets()
                        },
                        onLaunchLiveResize = { launchLiveKeyboardResize() },
                        onLaunchOnboardingCards = { launchOnboardingCardWizard(isAutoFirstTime = false) },
                        onPaletteSelected = { palette ->
                            if (palette != activePalette) {
                                applyThemeToActivity(palette)
                            }
                        },
                        onBackupRestored = {
                            handleBackupRestored()
                        },
                        onRequestVoiceDownload = { pack ->
                            requestVoicePackDownload(pack, selectOnComplete = false)
                        },
                        onPreviewHaptic = { previewPrefs ->
                            obtainFeedbackPlayer().previewHaptic(mainFrame, previewPrefs)
                        },
                        onPreviewSound = { previewPrefs ->
                            obtainFeedbackPlayer().previewSound(previewPrefs)
                        },
                        onPreviewInvalidAlert = { previewPrefs ->
                            obtainFeedbackPlayer().triggerInvalidSyllableAlert(mainFrame, previewPrefs)
                        },
                    )
                    pendingRestoredAdvExpandedIds?.let { ids ->
                        section.restoreExpandedCategoryIds(ids)
                        pendingRestoredAdvExpandedIds = null
                    }
                    advancedSection = section
                    tabAdvancedContainer.addView(section.rootView)
                }
            }
            TAB_GUIDE -> {
                if (!guideTabInflated) {
                    buildGestureGuideTab(tabGuideContainer)
                    guideTabInflated = true
                }
            }
            TAB_WEBSITE -> {
                if (!websiteTabInflated) {
                    buildWebsiteTab(tabWebsiteContainer)
                    websiteTabInflated = true
                }
            }
            TAB_SPONSOR -> {
                if (!sponsorTabInflated) {
                    buildSponsorTab(tabSponsorContainer)
                    sponsorTabInflated = true
                }
            }
        }
    }

    private fun selectSettingsTab(index: Int, persistPrimaryTab: Boolean) {
        val target = index.coerceIn(TAB_BASIC, TAB_SPONSOR)
        ensureTabInflated(target)
        selectedTabIndex = target

        if (persistPrimaryTab && (target == TAB_BASIC || target == TAB_ADVANCED)) {
            uiStore.writeLastPrimaryTab(target)
        }

        tabBasicContainer.visibility = if (target == TAB_BASIC) View.VISIBLE else View.GONE
        tabAdvancedContainer.visibility = if (target == TAB_ADVANCED) View.VISIBLE else View.GONE
        tabGuideContainer.visibility = if (target == TAB_GUIDE) View.VISIBLE else View.GONE
        tabWebsiteContainer.visibility = if (target == TAB_WEBSITE) View.VISIBLE else View.GONE
        tabSponsorContainer.visibility = if (target == TAB_SPONSOR) View.VISIBLE else View.GONE

        refreshTabBarStyles()
        syncVisibleTabPalette(activePalette)
        renderVisibleTab()
        renderVisibleTabDownloads(downloadCoordinator.currentState)
        if (target == TAB_BASIC) {
            renderVisibleTabWizardStatus()
        }
        if (::mainScrollView.isInitialized) {
            mainScrollView.scrollTo(0, 0)
        }
        if (target != TAB_ADVANCED) {
            disablePreviewOverlay()
        } else {
            refreshPreviewOverlayVisibility()
        }
        searchOverlay?.notifyTabChanged()
    }

    private fun renderVisibleTab() {
        when (selectedTabIndex) {
            TAB_BASIC -> {
                basicSection?.renderPrefs(
                    prefs = prefs,
                    preferredOfflineVoiceMode = uiStore.readPreferredOfflineVoiceMode(),
                    voiceAvailability = currentVoiceAvailability(),
                )
            }
            TAB_ADVANCED -> {
                advancedSection?.renderPrefs(prefs)
            }
        }
    }

    private fun renderVisibleTabDownloads(state: DownloadUiState) {
        when (selectedTabIndex) {
            TAB_BASIC -> {
                basicSection?.renderDownloads(state)
                basicSection?.renderPrefs(
                    prefs = prefs,
                    preferredOfflineVoiceMode = uiStore.readPreferredOfflineVoiceMode(),
                    voiceAvailability = currentVoiceAvailability(state),
                )
            }
            TAB_ADVANCED -> {
                advancedSection?.renderDownloads(state)
            }
        }
    }

    private fun renderVisibleTabWizardStatus() {
        if (selectedTabIndex == TAB_BASIC) {
            basicSection?.renderWizardStatus(
                step1Ok = wizardStep1Ok,
                step2Ok = wizardStep2Ok,
                step3Ok = wizardStep3Ok,
                voicePermOk = wizardVoicePermOk,
                notifPermOk = wizardNotifPermOk,
            )
        }
    }

    private fun handleBackupRestored() {
        mainHandler.removeCallbacks(pendingSaveRunnable)
        pendingPrefsTransforms.clear()
        val restoreSeq = ++mutationSeq
        saveExecutor.execute {
            val loaded = KeyboardWanderPrefs.load(this@SettingsActivity)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (restoreSeq != mutationSeq) return@runOnUiThread
                prefs = loaded
                if (KeyboardWanderPrefs.isOfflineVoiceMode(loaded.voiceEngineMode)) {
                    uiStore.writePreferredOfflineVoiceMode(loaded.voiceEngineMode)
                }
                val resolved = ThemeCatalog.resolve(loaded.themeId, isSystemDarkMode())
                applyThemeToActivity(resolved)
                advancedSection?.onResume()
            }
        }
    }

    // -------------------------------------------------------------------------
    // Live Keyboard Resize (Reuses Visible Quick-Try Input on Tab 0)
    // -------------------------------------------------------------------------
    private fun launchLiveKeyboardResize(showLaunchToast: Boolean = true): Boolean {
        refreshWizardStatusSnapshot()
        renderVisibleTabWizardStatus()
        if (!wizardStep2Ok) {
            SettingsFeedbackGuard.showToast(
                this,
                AppI18n.t("resize.need_default_ime", "請先將「鍵盤漫遊」切換為預設鍵盤，即可開啟真實鍵盤四邊拖拉調整。"),
                Toast.LENGTH_LONG,
            )
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showInputMethodPicker()
            return false
        }
        KeyboardWanderPrefs.requestOpenResizeOverlay(this)
        if (selectedTabIndex != TAB_BASIC) {
            selectSettingsTab(TAB_BASIC, persistPrimaryTab = false)
        } else {
            ensureTabInflated(TAB_BASIC)
        }
        val input = basicSection?.quickTryInput
        if (input != null) {
            mainScrollView.scrollTo(0, 0)
            input.requestFocus()
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            pendingShowImeRunnable?.let { mainFrame.removeCallbacks(it) }
            val showTask = Runnable {
                pendingShowImeRunnable = null
                if (!isFinishing && !isDestroyed) {
                    imm?.showSoftInput(input, 0)
                }
            }
            pendingShowImeRunnable = showTask
            mainFrame.postDelayed(showTask, 80L)
        }
        if (showLaunchToast) {
            SettingsFeedbackGuard.showToast(
                this,
                AppI18n.t("resize.started_toast", "已啟動真實鍵盤即時調整！平時在任何 App 也能點工具列調整圖示直接拖拉。"),
                Toast.LENGTH_SHORT,
            )
        }
        return true
    }

    private fun obtainFeedbackPlayer(): KeyFeedbackPlayer =
        feedbackPlayer ?: KeyFeedbackPlayer(this).also { feedbackPlayer = it }

    // -------------------------------------------------------------------------
    // Deep-Link Routing (Consumes Extras to Prevent Rotation Re-Trigger)
    // -------------------------------------------------------------------------
    private fun consumeDeepLinkTarget(intent: Intent?): DeepLinkTarget? {
        if (intent == null) return null
        val scrollClip = intent.getBooleanExtra(SettingsIntentExtras.EXTRA_SCROLL_TO_CLIPBOARD, false)
        val scrollTx = intent.getBooleanExtra(SettingsIntentExtras.EXTRA_SCROLL_TO_TRANSLATE, false)
        val scrollVoice = intent.getBooleanExtra(SettingsIntentExtras.EXTRA_SCROLL_TO_VOICE, false)
        val scrollVoicePunct = intent.getBooleanExtra(SettingsIntentExtras.EXTRA_SCROLL_TO_VOICE_PUNCT, false)
        val scrollHw = intent.getBooleanExtra(SettingsIntentExtras.EXTRA_SCROLL_TO_HANDWRITING, false)
        if (!scrollClip && !scrollTx && !scrollVoice && !scrollVoicePunct && !scrollHw) return null

        val missingLangs = intent.getStringArrayListExtra(SettingsIntentExtras.EXTRA_MISSING_LANGS)
            ?: intent.getStringArrayExtra(SettingsIntentExtras.EXTRA_MISSING_LANGS)?.toList()
            ?: emptyList()

        // Consume all deep-link extras immediately so screen rotation never re-routes
        intent.removeExtra(SettingsIntentExtras.EXTRA_SCROLL_TO_CLIPBOARD)
        intent.removeExtra(SettingsIntentExtras.EXTRA_SCROLL_TO_TRANSLATE)
        intent.removeExtra(SettingsIntentExtras.EXTRA_MISSING_LANGS)
        intent.removeExtra(SettingsIntentExtras.EXTRA_SCROLL_TO_VOICE)
        intent.removeExtra(SettingsIntentExtras.EXTRA_SCROLL_TO_VOICE_PUNCT)
        intent.removeExtra(SettingsIntentExtras.EXTRA_SCROLL_TO_HANDWRITING)
        setIntent(intent)

        return BasicSettingsProjection.resolveDeepLink(
            scrollToClipboard = scrollClip,
            scrollToTranslate = scrollTx,
            missingTranslateLangs = missingLangs,
            scrollToVoice = scrollVoice,
            anyVoiceModelReady = OfflineModelRegistry.isAnyVoiceModelReady(this),
            scrollToHandwriting = scrollHw,
            scrollToVoicePunct = scrollVoicePunct,
        )
    }

    private fun scrollToDeepLinkTarget(target: DeepLinkTarget) {
        val anchor: View? = when (target.primaryTab) {
            TAB_BASIC -> basicSection?.getAnchorView(target.anchor)
            TAB_ADVANCED -> {
                val catId = target.advancedCategoryId
                if (catId != null) {
                    advancedSection?.expandAndGetAnchor(catId, target.sectionHint)
                } else {
                    null
                }
            }
            else -> null
        }
        if (anchor != null) {
            scrollViewTo(anchor)
        }
    }

    private fun scrollViewTo(view: View, highlight: Boolean = false) {
        mainScrollView.post {
            if (isFinishing || isDestroyed) return@post
            val y = computeOffsetYInRoot(view)
            val cushion = if (highlight) (mainScrollView.height / 4).coerceIn(dp(24f), dp(140f)) else dp(12f)
            mainScrollView.smoothScrollTo(0, (y - cushion).coerceAtLeast(0))
            if (highlight) {
                searchOverlay?.highlightTargetView(view)
            }
        }
    }

    private fun executeSearchJump(target: SettingsSearchTarget) {
        if (isFinishing || isDestroyed) return
        when (target) {
            is SettingsSearchTarget.DirectAction -> {
                when (target.actionId) {
                    SettingsSearchCatalog.ACTION_LIVE_RESIZE -> launchLiveKeyboardResize()
                    SettingsSearchCatalog.ACTION_ONBOARDING_WIZARD -> launchOnboardingCardWizard(isAutoFirstTime = false)
                    SettingsSearchCatalog.ACTION_APP_LANGUAGE -> showAppLanguagePickerDialog()
                }
            }
            is SettingsSearchTarget.TabPage -> {
                selectSettingsTab(target.tabIndex, persistPrimaryTab = false)
            }
            is SettingsSearchTarget.AdvancedItem -> {
                selectSettingsTab(TAB_ADVANCED, persistPrimaryTab = true)
                val anchor = advancedSection?.expandAndGetAnchor(target.categoryId, target.sectionHint) ?: return
                val searchScope = if (!target.matchText.isNullOrBlank()) {
                    advancedSection?.getCategoryCardView(target.categoryId) ?: anchor
                } else {
                    anchor
                }
                mainScrollView.post {
                    if (isFinishing || isDestroyed) return@post
                    val resolved = searchOverlay?.findMatchingTargetView(searchScope, target.matchText) ?: anchor
                    scrollViewTo(resolved, highlight = true)
                }
            }
        }
    }

    private fun computeOffsetYInRoot(view: View): Int {
        var y = 0
        var cur: View? = view
        while (cur != null && cur != rootContainer) {
            y += cur.top
            cur = cur.parent as? View
        }
        return y
    }

    // -------------------------------------------------------------------------
    // Voice Pack Background-Download Confirmation (Only for Large Voice Packs)
    // -------------------------------------------------------------------------
    private fun enqueueMainVoicePack(
        pack: VoiceModelDownloader.Pack,
        selectOnComplete: Boolean,
        notifyBackgroundProgress: Boolean,
    ) {
        val res = VoiceDownloadQueue.enqueueMain(
            context = this,
            coordinator = downloadCoordinator,
            pack = pack,
            selectOnComplete = selectOnComplete,
            notifyBackgroundProgress = notifyBackgroundProgress,
        )
        if (res.outcome == VoiceDownloadQueueState.EnqueueOutcome.QUEUED) {
            SettingsFeedbackGuard.showToast(
                this,
                AppI18n.tf("dl.queue.added", "已加入下載佇列（排隊第 {pos} 項）", "pos" to res.position),
                Toast.LENGTH_SHORT,
            )
        }
    }

    private fun requestVoicePackDownload(pack: VoiceModelDownloader.Pack, selectOnComplete: Boolean) {
        if (VoiceDownloadQueue.isMainQueued(pack)) {
            if (VoiceDownloadQueue.removeQueuedMain(pack)) {
                SettingsFeedbackGuard.showToast(
                    this,
                    AppI18n.tf("dl.queue.removed", "已從下載佇列移除：{name}", "name" to pack.localizedDisplayName()),
                    Toast.LENGTH_SHORT,
                )
            }
            return
        }
        val effectiveSelectOnComplete =
            (prefs.voiceEngineMode != KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM) &&
                (selectOnComplete || !OfflineModelRegistry.isEngineReady(this, prefs.voiceEngineMode))
        // If another voice pack is already downloading, append straight into the FIFO queue in 1 tap.
        if (VoiceDownloadQueue.activeKey() != null) {
            val allowBg = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            enqueueMainVoicePack(pack, effectiveSelectOnComplete, allowBg)
            return
        }
        val sizeHint = "~${pack.approxMb} MB"
        SettingsFeedbackGuard.showDialog(this) {
            AlertDialog.Builder(this)
                .setTitle(AppI18n.t("voice.bg_dlg_title", "是否允許背景下載？"))
                .setMessage(
                    AppI18n.tf(
                        "voice.bg_dlg_msg",
                        "即將下載離線語音包：{name}（{tier} · {size}）\n{adv}\n\n全程透過 HTTPS 下載並於本機執行 SHA-512 完整性驗證，下載完成即可 100% 離線語音輸入。\n\n• 允許背景下載：切回聊天或其他 App 時仍繼續背景下載，並於通知欄顯示即時進度。\n• 僅在前景下載：不跳通知權限請求，留在目前設定頁面完成下載。",
                        "name" to pack.localizedDisplayName(),
                        "tier" to pack.localizedTierLabel(),
                        "size" to sizeHint,
                        "adv" to pack.localizedAdvantage(),
                    ),
                )
                .setPositiveButton(AppI18n.t("voice.bg_dlg_allow", "允許背景下載並開始")) { _, _ ->
                    if (
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) {
                        pendingVoiceBgDownloadStart = { allowBg ->
                            enqueueMainVoicePack(pack, effectiveSelectOnComplete, allowBg)
                        }
                        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_VOICE_BG_NOTIFY)
                    } else {
                        enqueueMainVoicePack(pack, effectiveSelectOnComplete, true)
                    }
                }
                .setNeutralButton(AppI18n.t("voice.bg_dlg_fg", "僅在前景下載")) { _, _ ->
                    enqueueMainVoicePack(pack, effectiveSelectOnComplete, false)
                }
                .setNegativeButton(AppI18n.t("common.cancel", "取消"), null)
                .create()
        }
    }

    // -------------------------------------------------------------------------
    // Wizard Status & Voice Availability Helpers
    // -------------------------------------------------------------------------
    private fun requestWizardPermissions() {
        val perms = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        requestPermissions(perms.toTypedArray(), REQ_WIZARD_PERMS)
    }

    private fun registerImeSettingsObserver() {
        if (imeSettingsObserverRegistered) return
        runCatching {
            val enabledUri = Settings.Secure.getUriFor(Settings.Secure.ENABLED_INPUT_METHODS)
            val defaultUri = Settings.Secure.getUriFor(Settings.Secure.DEFAULT_INPUT_METHOD)
            if (enabledUri != null) {
                contentResolver.registerContentObserver(enabledUri, false, imeSettingsObserver)
            }
            if (defaultUri != null) {
                contentResolver.registerContentObserver(defaultUri, false, imeSettingsObserver)
            }
            imeSettingsObserverRegistered = true
        }
    }

    private fun unregisterImeSettingsObserver() {
        if (!imeSettingsObserverRegistered) return
        imeSettingsObserverRegistered = false
        runCatching { contentResolver.unregisterContentObserver(imeSettingsObserver) }
    }

    private fun refreshWizardStatusAndRender() {
        refreshWizardStatusSnapshot()
        renderVisibleTabWizardStatus()
        scheduleFirstTimeTouchBiasPromptIfReady()
    }

    private fun scheduleWizardStatusRecheck() {
        mainHandler.removeCallbacks(wizardRecheckRunnable)
        mainHandler.postDelayed(wizardRecheckRunnable, 300L)
    }

    private fun matchesPackageImeId(imeId: String?, pkg: String): Boolean {
        if (imeId.isNullOrBlank()) return false
        return imeId.startsWith("$pkg/")
    }

    private fun refreshWizardStatusSnapshot() {
        val imm = cachedImm ?: (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager).also { cachedImm = it }
        val currentInfoPkg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching { imm?.currentInputMethodInfo?.packageName }.getOrNull()
        } else {
            null
        }
        val defaultIme = runCatching {
            Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        }.getOrNull()
        wizardStep2Ok = (currentInfoPkg == packageName) || matchesPackageImeId(defaultIme, packageName)

        val enabledFromImm = runCatching {
            imm?.enabledInputMethodList?.any { it.packageName == packageName } == true
        }.getOrDefault(false)
        val enabledFromSecure = runCatching {
            Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_INPUT_METHODS)
                ?.split(':')
                ?.any { matchesPackageImeId(it, packageName) } == true
        }.getOrDefault(false)
        wizardStep1Ok = enabledFromImm || enabledFromSecure || wizardStep2Ok

        wizardVoicePermOk = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        wizardNotifPermOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        wizardStep3Ok = wizardVoicePermOk
    }

    private fun currentVoiceAvailability(state: DownloadUiState = downloadCoordinator.currentState): VoiceAvailability {
        return VoiceAvailability(
            zipformerCtcInstalled = OfflineModelRegistry.isZipformerCtcReady(this),
            fireRedCtcInstalled = OfflineModelRegistry.isFireRedCtcReady(this),
            speechServiceReady = cachedSpeechServiceReady,
            tinyAsrInstalled = OfflineModelRegistry.isTinyAsrReady(this),
        )
    }

    // -------------------------------------------------------------------------
    // Live Theme Application (Shell + Visible Tab Only)
    // -------------------------------------------------------------------------
    private fun isSystemDarkMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun applyThemeToActivity(palette: ImeThemePalette) {
        activePalette = palette
        @Suppress("DEPRECATION")
        runCatching {
            window.statusBarColor = palette.appBg
            window.navigationBarColor = palette.appBg
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val ctrl = window.insetsController
                val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                ctrl?.setSystemBarsAppearance(if (palette.isDark) 0 else mask, mask)
            } else {
                var flags = window.decorView.systemUiVisibility
                flags = if (palette.isDark) {
                    flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
                } else {
                    flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                }
                window.decorView.systemUiVisibility = flags
            }
        }

        for (applier in shellThemeAppliers) {
            applier(palette)
        }
        if (::previewOverlay.isInitialized) {
            previewOverlay.updatePreview(prefs, palette)
        }
        if (::previewCloseBtn.isInitialized) {
            (previewCloseBtn.drawable as? SettingsIconDrawable)?.setIconColor(palette.accentText)
            (previewCloseBtn.background as? GradientDrawable)?.setColor(palette.accentBg)
        }
        onboardingWizardOverlay?.applyPalette(palette)
        refreshTabBarStyles()
        syncVisibleTabPalette(palette)
        renderVisibleTab()
    }

    private fun syncVisibleTabPalette(palette: ImeThemePalette) {
        when (selectedTabIndex) {
            TAB_BASIC -> {
                val sec = basicSection ?: return
                if (lastAppliedBasicPalette != palette) {
                    sec.applyPalette(palette)
                    lastAppliedBasicPalette = palette
                }
            }
            TAB_ADVANCED -> {
                val sec = advancedSection ?: return
                if (lastAppliedAdvancedPalette != palette) {
                    sec.applyPalette(palette)
                    lastAppliedAdvancedPalette = palette
                }
            }
            TAB_GUIDE -> {
                if (guideTabInflated && lastAppliedGuidePalette != palette) {
                    for (applier in guideThemeAppliers) applier(palette)
                    lastAppliedGuidePalette = palette
                }
            }
            TAB_WEBSITE -> {
                if (websiteTabInflated && lastAppliedWebsitePalette != palette) {
                    for (applier in websiteThemeAppliers) applier(palette)
                    lastAppliedWebsitePalette = palette
                }
            }
            TAB_SPONSOR -> {
                if (sponsorTabInflated && lastAppliedSponsorPalette != palette) {
                    for (applier in sponsorThemeAppliers) applier(palette)
                    lastAppliedSponsorPalette = palette
                }
            }
        }
    }

    private fun disablePreviewOverlay() {
        if (!previewOverlayEnabled) return
        previewOverlayEnabled = false
        advancedSection?.setPreviewOverlayEnabled(false)
        refreshPreviewOverlayVisibility()
        updateUndoBannerInsets()
    }

    private fun updatePreviewCloseButtonPosition() {
        if (!::previewCloseBtn.isInitialized || !::previewOverlay.isInitialized) return
        val lp = previewCloseBtn.layoutParams as? FrameLayout.LayoutParams ?: return
        val headerH = previewOverlay.headerHeightPx()
        val targetBottom = if (headerH > 0) {
            (previewOverlay.height - headerH + (headerH - dp(48f)) / 2).coerceAtLeast(0)
        } else {
            (previewOverlay.height - dp(48f)).coerceAtLeast(0)
        }
        if (lp.bottomMargin != targetBottom) {
            lp.bottomMargin = targetBottom
            previewCloseBtn.layoutParams = lp
        }
    }

    private fun refreshPreviewOverlayVisibility() {
        if (!::previewOverlay.isInitialized) return
        val wizardOpen = onboardingWizardOverlay?.isWizardActive() == true
        val searchModalOpen = searchOverlay?.isModalOpen() == true
        val onAdvancedTab = selectedTabIndex == TAB_ADVANCED
        val showPreview = !imeVisibleNow && !wizardOpen && !searchModalOpen && onAdvancedTab && previewOverlayEnabled
        previewOverlay.visibility = if (showPreview) View.VISIBLE else View.GONE
        if (::previewCloseBtn.isInitialized) {
            previewCloseBtn.visibility = if (showPreview) View.VISIBLE else View.GONE
            if (showPreview) {
                previewCloseBtn.contentDescription = AppI18n.t("common.close", "關閉")
                updatePreviewCloseButtonPosition()
            }
        }
        searchOverlay?.updateObstructions(imeVisibleNow || wizardOpen || showPreview)
    }

    // -------------------------------------------------------------------------
    // Top Brand Header & 5-Tab Bar (基本 | 進階 | 教學 | 官網 | 贊助)
    // -------------------------------------------------------------------------
    private fun buildBrandHeader(parent: LinearLayout) {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4f), 0, dp(16f))
        }

        val logoDrawable = KeyboardWanderLogoDrawable(dp(34f), activePalette.accentBg, activePalette.accentText)
        val logoView = ImageView(this).apply {
            setImageDrawable(logoDrawable)
            contentDescription = AppI18n.t("app.logo_cd", "鍵盤漫遊 Keyboard-Wander")
        }

        val wordmark = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(8f), 0, dp(6f), 0)
        }

        val globeIcon = SettingsIconDrawable(SettingsIcon.GLOBE, dp(14f), activePalette.appTextPrimary, strokePx)
        val langChipBtn = TextView(this).apply {
            text = AppI18n.activeShortChip()
            setCompoundDrawables(globeIcon, null, null, null)
            compoundDrawablePadding = dp(4f)
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            minimumHeight = dp(44f)
            setPadding(dp(10f), dp(6f), dp(11f), dp(6f))
            contentDescription = AppI18n.t("common.lang_choose", "選擇語言 / Language")
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            setOnClickListener { showAppLanguagePickerDialog() }
        }

        val shieldIcon = SettingsIconDrawable(SettingsIcon.SHIELD_CHECK, dp(13f), activePalette.candPrimaryText, strokePx)
        val armorPill = TextView(this).apply {
            text = AppI18n.t("app.armor_pill", "離線裝甲運作中")
            setCompoundDrawables(shieldIcon, null, null, null)
            compoundDrawablePadding = dp(4f)
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8f), dp(5f), dp(9f), dp(5f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
        }

        shellThemeAppliers.add { p ->
            logoDrawable.setPaletteColors(p.accentBg, p.accentText)
            val mark = AppI18n.t("app.wordmark", "鍵盤漫遊")
            if (mark == "鍵盤漫遊" || mark == "键盘漫游") {
                val ss = SpannableString(mark)
                ss.setSpan(ForegroundColorSpan(p.appTextPrimary), 0, 2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                ss.setSpan(ForegroundColorSpan(p.accentBg), 2, mark.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                wordmark.text = ss
            } else {
                wordmark.text = mark
                wordmark.setTextColor(p.appTextPrimary)
            }

            globeIcon.setIconColor(p.accentBg)
            langChipBtn.setTextColor(p.appTextPrimary)
            (langChipBtn.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }

            shieldIcon.setIconColor(p.candPrimaryText)
            armorPill.setTextColor(p.candPrimaryText)
            (armorPill.background as? GradientDrawable)?.setColor(p.candPrimaryBg)
        }

        bar.addView(logoView, LinearLayout.LayoutParams(dp(34f), dp(34f)))
        bar.addView(wordmark, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(
            langChipBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = dp(6f) },
        )
        bar.addView(
            armorPill,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        parent.addView(
            bar,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
    }

    private fun showAppLanguagePickerDialog() {
        if (isFinishing || isDestroyed) return
        val p = activePalette
        val currentPref = AppLocaleResolver.sanitizePrefLang(prefs.appUiLang)
        val detected = AppI18n.detectedSystemMeta(this)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(p.appSurface)
        }
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.appSurface)
            setPadding(dp(14f), dp(8f), dp(14f), dp(14f))
        }
        scroll.addView(list)

        var dialogRef: AlertDialog? = null
        fun applySelection(chosenPref: String) {
            dialogRef?.dismiss()
            if (chosenPref == currentPref) return
            val nextEffective = AppLocaleResolver.resolveEffectiveSlug(
                chosenPref,
                AppLocaleResolver.detectSystemLocales(this),
            )
            mutatePrefsDelta { cur -> cur.copy(appUiLang = chosenPref) }
            flushPendingPrefsSave {
                AppI18n.init(this@SettingsActivity, chosenPref)
                if (nextEffective != inflatedUiSlug) {
                    recreate()
                } else {
                    renderVisibleTab()
                    searchOverlay?.refreshIfOpen()
                }
            }
        }

        fun addLangRow(title: String, subtitle: String?, slugValue: String, isActive: Boolean) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(46f)
                setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(10f).toFloat()
                    setColor(if (isActive) p.candPrimaryBg else p.appSurface)
                    if (isActive) setStroke(dp(1.2f), p.accentBg)
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(4f) }
                setOnClickListener { applySelection(slugValue) }
            }
            val textCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val tTv = TextView(this).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                typeface = if (isActive) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (isActive) p.candPrimaryText else p.appTextPrimary)
            }
            textCol.addView(tTv)
            if (!subtitle.isNullOrBlank()) {
                val sTv = TextView(this).apply {
                    text = subtitle
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTextColor(p.appTextSecondary)
                }
                textCol.addView(sTv)
            }
            row.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (isActive) {
                val check = ImageView(this).apply {
                    setImageDrawable(SettingsIconDrawable(SettingsIcon.CHECK, dp(18f), p.accentBg, strokePx))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                row.addView(check, LinearLayout.LayoutParams(dp(20f), dp(20f)))
            }
            list.addView(row)
        }

        fun addGroupHeader(label: String) {
            val tv = TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(p.accentBg)
                setPadding(dp(6f), dp(10f), dp(6f), dp(4f))
            }
            list.addView(tv)
        }

        // System auto-detect option at top
        addLangRow(
            title = AppI18n.t("lang.follow_system", "跟隨系統語言 (Follow System)"),
            subtitle = AppI18n.tf("lang.auto_detected", "自動偵測：{lang}", "lang" to detected.nativeName),
            slugValue = AppLocaleResolver.LANG_SYSTEM,
            isActive = currentPref == AppLocaleResolver.LANG_SYSTEM,
        )

        val groups = listOf(
            AppLocaleResolver.LocaleGroup.CORE to AppI18n.t("lang.group_core", "主要語言"),
            AppLocaleResolver.LocaleGroup.ASIA to AppI18n.t("lang.group_asia", "亞洲語系（9 組 · 10 語）"),
            AppLocaleResolver.LocaleGroup.EUROPE to AppI18n.t("lang.group_europe", "歐洲語系（6 國）"),
        )
        for ((grp, label) in groups) {
            addGroupHeader(label)
            for (meta in AppLocaleResolver.SUPPORTED) {
                if (meta.group != grp) continue
                addLangRow(
                    title = meta.nativeName,
                    subtitle = null,
                    slugValue = meta.slug,
                    isActive = currentPref == meta.slug,
                )
            }
        }

        val customTitleTv = TextView(this).apply {
            text = AppI18n.t("lang.dialog_title", "App 介面語言 / Language")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.appTextPrimary)
            setBackgroundColor(p.appSurface)
            setPadding(dp(20f), dp(18f), dp(20f), dp(10f))
        }

        SettingsFeedbackGuard.showDialog(this) {
            AlertDialog.Builder(this)
                .setCustomTitle(customTitleTv)
                .setView(scroll)
                .setNegativeButton(AppI18n.t("common.cancel", "取消"), null)
                .create()
                .also { dlg ->
                    dialogRef = dlg
                    dlg.setOnShowListener {
                        dlg.window?.setBackgroundDrawable(
                            GradientDrawable().apply {
                                cornerRadius = dp(16f).toFloat()
                                setColor(p.appSurface)
                                setStroke(dp(1f), p.appBorder)
                            },
                        )
                        dlg.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(p.accentBg)
                    }
                }
        }
    }

    private fun buildSettingsTabBar(parent: LinearLayout) {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(14f) }
        }
        tabButtons.clear()
        val titles = listOf(
            AppI18n.t("tab.basic", "基本"),
            AppI18n.t("tab.advanced", "進階"),
            AppI18n.t("tab.guide", "教學"),
            AppI18n.t("tab.website", "官網"),
            AppI18n.t("tab.sponsor", "贊助"),
        )
        titles.forEachIndexed { idx, title ->
            val btn = TextView(this).apply {
                text = title
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(4f), dp(8f), dp(4f), dp(8f))
                background = GradientDrawable().apply { cornerRadius = dp(9f).toFloat() }
                setOnClickListener { selectSettingsTab(idx, persistPrimaryTab = true) }
            }
            tabButtons.add(btn)
            val lp = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f,
            ).apply {
                if (idx == TAB_SPONSOR) marginStart = dp(3f)
            }
            bar.addView(btn, lp)
        }
        shellThemeAppliers.add { p ->
            (bar.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
            refreshTabBarStyles()
        }
        parent.addView(bar)
    }

    private fun refreshTabBarStyles() {
        val p = activePalette
        val sp = SupportAndSponsorSection.styleFor(p)
        tabButtons.forEachIndexed { idx, btn ->
            val active = (idx == selectedTabIndex)
            if (idx == TAB_SPONSOR) {
                btn.setTextColor(if (active) sp.tabActiveText else sp.tabIdleText)
                (btn.background as? GradientDrawable)?.apply {
                    setColor(if (active) sp.tabActiveBg else sp.tabIdleBg)
                    setStroke(if (active) 0 else dp(1.25f), sp.tabIdleBorder)
                }
            } else {
                btn.setTextColor(if (active) p.accentText else p.appTextSecondary)
                (btn.background as? GradientDrawable)?.apply {
                    setColor(if (active) p.accentBg else Color.TRANSPARENT)
                    setStroke(0, Color.TRANSPARENT)
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Tab 2: Illustrated Gesture & Feature Guide (Updated 4-Tab Navigation Copy)
    // -------------------------------------------------------------------------
    private fun buildGestureGuideTab(parent: LinearLayout) {
        val icon = SettingsIconDrawable(SettingsIcon.KEYBOARD, dp(18f), activePalette.accentBg, strokePx)
        val header = TextView(this).apply {
            text = AppI18n.t("guide.header", "鍵盤漫遊 手勢與快捷操作圖解")
            setCompoundDrawables(icon, null, null, null)
            compoundDrawablePadding = dp(8f)
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(2f), 0, dp(10f))
        }
        guideThemeAppliers.add { p ->
            icon.setIconColor(p.accentBg)
            header.setTextColor(p.appTextPrimary)
        }
        parent.addView(header)

        data class GuideItem(val kind: GestureGuideKind, val title: String, val desc: String)
        val guides = listOf(
            GuideItem(
                GestureGuideKind.FLICK_CROSS,
                AppI18n.t("guide.c1.title", "1. [123] 八向極速盲撥十字鍵"),
                AppI18n.t("guide.c1.desc", "• 短按 [123]：立即開啟計算機數字與符號頁。\n• 0.1 秒盲撥：按住往 8 個方向（←↖↑↗→↘↓↙）滑開即觸發（零畫面遮擋）。\n• 按住 0.34 秒偷看：展開空間快捷地圖，中央永遠為安全取消；左下角因易遮擋預設停用，全部方向皆可在「進階 → 八方向十字快捷」自訂。"),
            ),
            GuideItem(
                GestureGuideKind.SPACE_TRACKPAD,
                AppI18n.t("guide.c2.title", "2. 空白鍵：左右滑移游標 ＋ 長按 4 向觸控板"),
                AppI18n.t("guide.c2.desc", "• 左右輕滑空白鍵：精準單行左右移動游標。\n• 長按空白鍵 0.34 秒：全鍵盤化為空白 4 向觸控板，手指上下左右滑動直接精細定位游標。"),
            ),
            GuideItem(
                GestureGuideKind.BACKSPACE_SWIPE,
                AppI18n.t("guide.c3.title", "3. 退格鍵 [⌫]：左滑整詞刪除 ＋ 10 秒全文清空"),
                AppI18n.t("guide.c3.desc", "• 從 [⌫] 向左滑動：即時高亮選取前幾個詞，放手整段刪除（工具列提供 1 鍵「復原」）。\n• 按住 [⌫] 連刪 10 秒：跳出「確定刪除／取消」安全確認防誤刪。"),
            ),
            GuideItem(
                GestureGuideKind.KEY_FLICK_TRAD_SIMP,
                AppI18n.t("guide.c4.title", "4. 上下滑角標快輸入 ＆ [中/En] 長按繁簡高亮切換"),
                AppI18n.t("guide.c4.desc", "• 統一空間規則：按鍵右上角字元「往上滑」、右下角字元「往下滑」、長按展開多選膠囊（英文預設上滑反向大小寫／下滑符號；注音單角數字 1–0 與標點上滑必出並相容下滑）。\n• 長按左下 [中/En]（或點工具列 繁/簡）：一鍵切換繁體／簡體，簡體模式下 [簡] 會以主題高亮色醒目標示。"),
            ),
            GuideItem(
                GestureGuideKind.FULLSCREEN_HANDWRITING,
                AppI18n.t("guide.c5.title", "5. 免額外權限「全螢幕透明手寫」"),
                AppI18n.t("guide.c5.desc", "• 開啟離線手寫板後，點擊空白鍵右側 [⤢] 縮放鈕：底列自動收斂為 2 排精簡工具，整個螢幕瞬間變身透明書寫區（可透視下方聊天或搜尋畫面連續書寫），再按一次縮放鈕即可恢復。"),
            ),
            GuideItem(
                GestureGuideKind.INCOGNITO_AND_RESIZE,
                AppI18n.t("guide.c6.title", "6. 隱身無痕、現場調尺寸 ＆ 字卡／語音切換"),
                AppI18n.t("guide.c6.desc", "• 在「進階 → 八方向十字快捷」把任一方向綁定為「隱身模式」或「調整鍵盤尺寸」，或於「基本／進階」點擊「開啟真實鍵盤四邊拖拉」直接調整高度與邊距。\n• 想純打全聲調注音或管理聯想建議，可於「基本」頁快速切換，或於「進階 → 中文輸入法、鍵盤尺寸與手感」個別細調。\n• 工具列翻譯鍵右側常駐語音按鈕（密碼框與離線裝甲自動隱藏），收音期間右側亮色膠囊恆亮並於無語音達設定秒數後自動關閉；語音來源與 10 色膠囊可於「基本」或「進階 → 本機離線 AI 模型」切換。"),
            ),
        )

        for (item in guides) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12f), dp(12f), dp(12f), dp(12f))
                background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(10f) }
            }
            val diagram = GestureMiniDiagramView(this, item.kind).apply {
                applyTheme(activePalette)
            }
            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12f), 0, 0, 0)
            }
            val tTv = TextView(this).apply {
                text = item.title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.DEFAULT_BOLD
            }
            val dTv = TextView(this).apply {
                text = item.desc
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setLineSpacing(dp(2f).toFloat(), 1f)
                setPadding(0, dp(4f), 0, 0)
            }
            textCol.addView(tTv)
            textCol.addView(dTv)
            card.addView(diagram)
            card.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            guideThemeAppliers.add { p ->
                (card.background as? GradientDrawable)?.apply {
                    setColor(p.appSurface)
                    setStroke(dp(1f), p.appBorder)
                }
                diagram.applyTheme(p)
                tTv.setTextColor(p.appTextPrimary)
                dTv.setTextColor(p.appTextSecondary)
            }
            parent.addView(card)
        }
    }

    // -------------------------------------------------------------------------
    // Tab 3: Dedicated Official Website & Support Tab (官網)
    // -------------------------------------------------------------------------
    private fun buildWebsiteTab(parent: LinearLayout) {
        OfficialLinksSection(this, websiteThemeAppliers).buildInto(parent)
    }

    // -------------------------------------------------------------------------
    // Tab 4: Single Dedicated High-Contrast Sponsor Tab (贊助)
    // -------------------------------------------------------------------------
    private fun buildSponsorTab(parent: LinearLayout) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(14f), dp(14f), dp(14f))
            background = GradientDrawable().apply { cornerRadius = dp(16f).toFloat() }
        }
        val titleTv = TextView(this).apply {
            text = AppI18n.t("sponsor.title", "贊助支持 Keyboard-Wander")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val subTv = TextView(this).apply {
            text = AppI18n.t("sponsor.subtitle", "一次性小額贊助 · 零訂閱陷阱 · 鍵盤本體永遠 0 廣告")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            setPadding(0, dp(3f), 0, dp(10f))
        }
        card.addView(titleTv)
        card.addView(subTv)
        val section = sponsorSection ?: SupportAndSponsorSection(
            activity = this,
            themeAppliers = sponsorThemeAppliers,
        ).also { sponsorSection = it }
        section.buildInto(card)
        sponsorThemeAppliers.add { p ->
            val s = SupportAndSponsorSection.styleFor(p)
            (card.background as? GradientDrawable)?.apply {
                setColor(s.cardBg)
                setStroke(dp(1.5f), s.cardBorder)
            }
            titleTv.setTextColor(s.titleText)
            subTv.setTextColor(s.bodyText)
        }
        parent.addView(
            card,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(14f) },
        )
    }

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()
}

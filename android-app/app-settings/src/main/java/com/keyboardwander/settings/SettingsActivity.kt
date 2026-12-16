package com.keyboardwander.settings

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.keyboardwander.ipc.EmailHistoryStore
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.IHandwritingCallback
import com.keyboardwander.ipc.IHandwritingService
import com.keyboardwander.ipc.ITranslateCallback
import com.keyboardwander.ipc.ITranslateService
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.OfflineModelRegistry
import com.keyboardwander.ipc.PinnedClipboardStore
import com.keyboardwander.ipc.QuickFlickCatalog
import com.keyboardwander.ipc.SystemVoiceImeHelper
import com.keyboardwander.ipc.ThemeCatalog
import com.keyboardwander.ipc.ThemeCategory
import com.keyboardwander.ipc.TranslateLanguageCatalog
import java.io.File
import java.util.concurrent.Executors

/**
 * Main Container Settings, 22-Theme Live Gallery, Visual Ergonomics & Zero-PII Diagnostics Center
 * (runs in default process, physically separated from :ime and :offline_ai).
 */
class SettingsActivity : Activity() {

    companion object {
        const val EXTRA_SCROLL_TO_HANDWRITING = "scroll_to_handwriting"
        const val EXTRA_SCROLL_TO_VOICE = "scroll_to_voice"
        const val EXTRA_SCROLL_TO_TRANSLATE = "scroll_to_translate"
        const val EXTRA_SCROLL_TO_CLIPBOARD = "scroll_to_clipboard"
    }

    private val themeAppliers = ArrayList<(ImeThemePalette) -> Unit>()
    private var activePalette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, false)

    private lateinit var mainFrame: FrameLayout
    private lateinit var mainScrollView: ScrollView
    private lateinit var rootContainer: LinearLayout
    private lateinit var tabGeneralContainer: LinearLayout
    private lateinit var tabFlickContainer: LinearLayout
    private lateinit var tabGuideContainer: LinearLayout
    private lateinit var tabSupportContainer: LinearLayout
    private val tabButtons = ArrayList<TextView>(4)
    private var selectedTabIndex: Int = 0
    private lateinit var flickPreviewCanvas: FlickCrossPreviewCanvas
    private val flickSlotValueViews = LinkedHashMap<String, TextView>()
    private lateinit var visualResizeWrapper: LinearLayout
    private lateinit var numericResizeContainer: LinearLayout
    private var refreshInputModeCarousel: (() -> Unit)? = null
    private var refreshPinyinSettingsVisibility: (() -> Unit)? = null
    private lateinit var sandboxNormalInput: EditText
    private val resizeModeBtns = ArrayList<TextView>(2)
    private lateinit var previewOverlay: KeyboardPreviewOverlayView
    private lateinit var candPreviewScroll: HorizontalScrollView
    private lateinit var candPreviewRow: LinearLayout

    // Onboarding wizard views (auto-collapses when 3/3 complete)
    private lateinit var wizardCard: LinearLayout
    private lateinit var wizardCollapsedBar: LinearLayout
    private lateinit var wizardCollapsedLabel: TextView
    private lateinit var wizardExpandedBody: LinearLayout
    private lateinit var wizardProgressPill: TextView
    private lateinit var step1Circle: TextView
    private lateinit var step1Sub: TextView
    private lateinit var step2Circle: TextView
    private lateinit var step2Sub: TextView
    private lateinit var step3Circle: TextView
    private lateinit var step3Sub: TextView
    private lateinit var wizardCtaBtn: TextView
    private var wizardManualExpand: Boolean = false
    private var wizardStep1Ok: Boolean = false
    private var wizardStep2Ok: Boolean = false
    private var wizardStep3Ok: Boolean = false

    // Theme Gallery views
    private lateinit var followSystemSwitch: KeyboardWanderToggleSwitch
    private lateinit var activeThemeBadge: TextView
    private lateinit var categoryPillsRow: LinearLayout
    private lateinit var themeGridContainer: LinearLayout
    private var selectedCategory: ThemeCategory? = null

    // Offline AI & Model status views
    private lateinit var voiceSectionView: View
    private lateinit var whisperStatusPill: TextView
    private lateinit var zipformerStatusPill: TextView
    private lateinit var hwStatusPill: TextView
    private lateinit var voiceDownloadStatusTv: TextView
    private lateinit var voiceProgressBar: ProgressBar
    private lateinit var voiceCancelBtn: TextView
    private lateinit var whisperActionBtn: TextView
    private lateinit var zipformerActionBtn: TextView
    private lateinit var hwStatusDetail: TextView
    private lateinit var hwProgressBar: ProgressBar
    private lateinit var hwActionBtn: TextView
    private lateinit var hwSectionView: View
    private lateinit var clipboardSectionView: View
    private lateinit var pinnedClipsContainer: LinearLayout
    private lateinit var translateSectionView: View
    private lateinit var translateStatusDetail: TextView
    private lateinit var translateProgressBar: ProgressBar
    private lateinit var translateQuickBtn: TextView
    private lateinit var translateLangListContainer: LinearLayout
    private lateinit var vaultSection: EncryptedVaultSection
    private var zeroPiiSection: ZeroPiiDebugSection? = null
    private val categoryExpanders = LinkedHashMap<String, (Boolean) -> Unit>()
    private var lastVoiceErrorMsg: String? = null

    // Offline Translation AIDL state
    private var txService: ITranslateService? = null
    private var txBound: Boolean = false
    private val txDownloadedLangs = LinkedHashSet<String>()
    private val txDownloadingLangs = LinkedHashSet<String>()
    private val pendingTxDownloadQueue = ArrayDeque<String>()

    private val txCallback = object : ITranslateCallback.Stub() {
        override fun onTranslated(requestId: Long, sourceLang: String?, targetLang: String?, translatedText: String?) {}
        override fun onPairStatus(sourceLang: String?, targetLang: String?, ready: Boolean, missingLangs: Array<out String>?) {}

        override fun onDownloadedModels(langCodes: Array<out String>?) {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                txDownloadedLangs.clear()
                langCodes?.forEach { txDownloadedLangs.add(it) }
                refreshTranslateLangList()
            }
        }

        override fun onDownloadStatus(langCode: String?, downloaded: Boolean, detail: String?) {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val code = langCode.orEmpty()
                txDownloadingLangs.remove(code)
                if (downloaded) {
                    txDownloadedLangs.add(code)
                    Toast.makeText(
                        this@SettingsActivity,
                        "離線翻譯包「${TranslateLanguageCatalog.shortName(code)}」下載完成，飛航模式也能翻譯",
                        Toast.LENGTH_SHORT,
                    ).show()
                } else {
                    txDownloadedLangs.remove(code)
                }
                refreshTranslateLangList()
                pumpPendingTranslateDownloads()
            }
        }

        override fun onError(requestId: Long, errorCode: Int, detail: String?) {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                txDownloadingLangs.clear()
                pendingTxDownloadQueue.clear()
                if (::translateStatusDetail.isInitialized) {
                    translateStatusDetail.text = "操作失敗：${detail ?: "請確認網路連線後重試"}"
                    translateStatusDetail.setTextColor(activePalette.warnText)
                }
                Toast.makeText(this@SettingsActivity, "翻譯語言包操作失敗：${detail ?: "請確認網路"}", Toast.LENGTH_LONG).show()
                refreshTranslateLangList()
            }
        }
    }

    private val txConn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            txService = ITranslateService.Stub.asInterface(service)
            runCatching { txService?.listDownloadedModels(txCallback) }
            pumpPendingTranslateDownloads()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            txService = null
        }
    }

    // Email & Diagnostics views
    private lateinit var emailListContainer: LinearLayout
    private lateinit var metricsView: TextView
    private lateinit var devBodyContainer: LinearLayout
    private lateinit var devChevronView: ImageView
    private var devExpanded: Boolean = false

    private var hwModelDownloaded: Boolean = false
    private var hwDownloadInFlight: Boolean = false
    private var pendingHwDownloadAfterBind: Boolean = false
    private var pendingBgDownloadStart: ((allowBackground: Boolean) -> Unit)? = null
    private var hwService: IHandwritingService? = null
    private var hwBound: Boolean = false
    private var previewOverlayEnabled: Boolean = false
    private var imeVisibleNow: Boolean = false
    private var prefs: KeyboardWanderPrefs = KeyboardWanderPrefs()
    private val saveExecutor = Executors.newSingleThreadExecutor()

    private val density: Float get() = resources.displayMetrics.density
    private val strokePx: Float get() = 1.85f * density

    private val hwCallback = object : IHandwritingCallback.Stub() {
        override fun onCandidates(requestId: Long, candidates: Array<out String>?) {}

        override fun onModelStatus(downloaded: Boolean, detail: String?) {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val wasDownloading = hwDownloadInFlight
                hwDownloadInFlight = false
                val changed = (hwModelDownloaded != downloaded)
                hwModelDownloaded = downloaded
                updateHandwritingStatusUi(downloaded, errorMsg = null)
                if (wasDownloading && downloaded) {
                    Toast.makeText(
                        this@SettingsActivity,
                        "離線手寫模型下載完成，長壓句號即可隨時離線手寫",
                        Toast.LENGTH_LONG,
                    ).show()
                }
                if (changed) refreshChecklistStatusText()
            }
        }

        override fun onError(requestId: Long, errorCode: Int, detail: String?) {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                hwDownloadInFlight = false
                updateHandwritingStatusUi(downloaded = false, errorMsg = detail ?: "請確認目前手機有連線")
                Toast.makeText(
                    this@SettingsActivity,
                    "手寫模型下載失敗：${detail ?: "請確認網路連線"}",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    private val hwConn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            hwService = IHandwritingService.Stub.asInterface(service)
            if (pendingHwDownloadAfterBind) {
                pendingHwDownloadAfterBind = false
                downloadHandwritingModel()
            } else {
                checkHandwritingModelStatus()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            hwService = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        val isDebuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!isDebuggable) {
            window.setFlags(
                WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching { window.setHideOverlayWindows(true) }
            }
        }
        prefs = KeyboardWanderPrefs.load(this)
        activePalette = ThemeCatalog.resolve(prefs.themeId, isSystemDarkMode())

        val padH = dp(20f)
        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, dp(14f), padH, dp(56f))
        }

        // ==================== 1. Top Brand Header ====================
        buildBrandHeader(rootContainer)

        // ==================== 1B. 4-Tab Segmented Navigation (一般設定 | 十字快捷 | 操作教學 | $ 贊助) ====================
        buildSettingsTabBar(rootContainer)

        tabGeneralContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tabFlickContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        tabGuideContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        tabSupportContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        rootContainer.addView(tabGeneralContainer)
        rootContainer.addView(tabFlickContainer)
        rootContainer.addView(tabGuideContainer)
        rootContainer.addView(tabSupportContainer)

        // ==================== 2. 3-Step Quick Onboarding Wizard ====================
        buildOnboardingWizard(tabGeneralContainer)

        // ==================== Category Quick Expand/Collapse Bar ====================
        buildCategoryQuickControls(tabGeneralContainer)

        // ==================== 3. Live 22-Theme Gallery ====================
        addCollapsibleCategory(
            parent = tabGeneralContainer,
            id = "theme",
            icon = SettingsIcon.PALETTE,
            title = "外觀與 22 款主題色系",
            subtitle = "跟隨系統深淺模式 · 22 款精選配色即時換膚",
            defaultExpanded = false,
        ) { body -> buildThemeGallerySection(body) }

        // ==================== 4. Ergonomics, Preview & Senior Large Text ====================
        addCollapsibleCategory(
            parent = tabGeneralContainer,
            id = "ergonomics",
            icon = SettingsIcon.SLIDERS,
            title = "中文輸入法、鍵盤尺寸與手感",
            subtitle = "大千注音 / 九宮格 / 筆畫 / 全拼 / 雙拼 · 高度、圓角與長輩大字",
            defaultExpanded = true,
        ) { body -> buildErgonomicsSection(body) }

        // ==================== 5. Gestures, OpenCC, Armored Clipboard & Email ====================
        addCollapsibleCategory(
            parent = tabGeneralContainer,
            id = "gestures",
            icon = SettingsIcon.KEYBOARD,
            title = "手勢操作、繁簡詞彙、剪貼簿與信箱",
            subtitle = "游標微調 · OpenCC 兩岸轉換 · 裝甲剪貼簿 · 常用信箱",
            defaultExpanded = false,
        ) { body -> buildGesturesAndPrivacySection(body) }

        // ==================== 5b. SQLCipher Personal Vault & .keyboardwanderbak Backup ====================
        addCollapsibleCategory(
            parent = tabGeneralContainer,
            id = "vault",
            icon = SettingsIcon.SHIELD_CHECK,
            title = "加密個人字典 ＆ 換機備份 (.keyboardwanderbak)",
            subtitle = "SQLCipher AES-256 · StrongBox/TEE · 零帳號端對端備份",
            defaultExpanded = false,
        ) { body ->
            vaultSection = EncryptedVaultSection(
                activity = this,
                ioExecutor = saveExecutor,
                themeAppliers = themeAppliers,
                paletteProvider = { activePalette },
                onRestoredCallback = {
                    prefs = KeyboardWanderPrefs.load(this)
                    applyThemeToActivity(ThemeCatalog.resolve(prefs.themeId, isSystemDarkMode()))
                    refreshEmailHistoryList()
                    refreshPinnedClipsList()
                },
            )
            vaultSection.buildInto(body)
        }

        // ==================== 6. Offline AI Models (Voice, Handwriting & Translation) ====================
        addCollapsibleCategory(
            parent = tabGeneralContainer,
            id = "offline_ai",
            icon = SettingsIcon.MIC,
            title = "本機離線 AI 模型（語音 ＆ 手寫 ＆ 翻譯）",
            subtitle = "Whisper / Zipformer 離線語音 · 草書手寫 · 離線即時翻譯",
            defaultExpanded = false,
        ) { body -> buildOfflineAiSection(body) }

        // ==================== 7 & 8. Live Typing Sandbox & Developer Diagnostics ====================
        addCollapsibleCategory(
            parent = tabGeneralContainer,
            id = "sandbox",
            icon = SettingsIcon.WRENCH,
            title = if (isDebuggable) "即時打字試煉場 ＆ 開發者診斷" else "即時打字試煉場",
            subtitle = if (isDebuggable) {
                "實測打字手感、密碼框裝甲驗證與零個資效能統計"
            } else {
                "實測打字手感、主題外觀與密碼框裝甲驗證"
            },
            defaultExpanded = false,
        ) { body ->
            buildSandboxSection(body)
            if (isDebuggable) {
                buildDeveloperDiagnosticsSection(body, isDebuggable)
            }
        }

        // ==================== 9. Post-Quantum Manifest Verification & Zero-PII Debug ====================
        addCollapsibleCategory(
            parent = tabGeneralContainer,
            id = "pqc_updates",
            icon = SettingsIcon.SHIELD_CHECK,
            title = "抗量子雙簽章更新核驗 ＆ 零個資回報",
            subtitle = "BLAKE3-512 / SHA-512 · Ed25519 + NIST ML-DSA-65 · 透明診斷",
            defaultExpanded = false,
        ) { body ->
            zeroPiiSection = ZeroPiiDebugSection(
                activity = this,
                themeAppliers = themeAppliers,
            ).also { it.buildInto(body) }
        }

        // ==================== 9B. About & Open-Source / SDK Third-Party Notices ====================
        val noticesSection = ThirdPartyNoticesSection(
            activity = this,
            themeAppliers = themeAppliers,
            paletteProvider = { activePalette },
        )
        addCollapsibleCategory(
            parent = tabGeneralContainer,
            id = "about_licenses",
            icon = SettingsIcon.SHIELD_CHECK,
            title = "關於與開放原始碼授權",
            subtitle = "第三方開源元件與專有 SDK 完整版權宣告與授權全文（離線內建）",
            defaultExpanded = false,
            onExpand = { noticesSection.ensureLoadedAsync(saveExecutor) },
        ) { body ->
            noticesSection.buildInto(body)
        }

        // ==================== 10. High-Contrast Sponsor & Offline Privacy Guarantee ====================
        addCollapsibleCategory(
            parent = tabGeneralContainer,
            id = "support",
            icon = SettingsIcon.SHIELD_CHECK,
            title = "贊助支持 Keyboard-Wander",
            subtitle = "一次性小額贊助 · 零訂閱陷阱 · 鍵盤本體永遠 0 廣告",
            defaultExpanded = true,
            sponsorAccent = true,
        ) { body ->
            SupportAndSponsorSection(
                activity = this,
                themeAppliers = themeAppliers,
            ).buildInto(body)
        }

        // ==================== Tab 2: 5-Way Flick Cross Customizer ====================
        buildFlickCustomizerTab(tabFlickContainer)

        // ==================== Tab 3: Illustrated Gesture & Feature Guide ====================
        buildGestureGuideTab(tabGuideContainer)

        // ==================== Tab 4: Dedicated High-Contrast Sponsor Tab ($ 贊助) ====================
        buildSponsorTab(tabSupportContainer)

        mainScrollView = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            addView(rootContainer)
        }

        previewOverlay = KeyboardPreviewOverlayView(this).apply {
            visibility = View.GONE
            updatePreview(prefs, activePalette)
        }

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
        }

        themeAppliers.add { p ->
            mainFrame.setBackgroundColor(p.appBg)
            mainScrollView.setBackgroundColor(p.appBg)
            rootContainer.setBackgroundColor(p.appBg)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            mainFrame.setOnApplyWindowInsetsListener { _, insets ->
                val sys = insets.getInsets(WindowInsets.Type.systemBars())
                val ime = insets.getInsets(WindowInsets.Type.ime())
                imeVisibleNow = ime.bottom > 0
                mainScrollView.setPadding(sys.left, sys.top, sys.right, maxOf(sys.bottom, ime.bottom))
                previewOverlay.setSystemNavBottomPx(sys.bottom)
                refreshPreviewOverlayVisibility()
                if (imeVisibleNow) {
                    mainScrollView.post {
                        val focused = currentFocus ?: return@post
                        val r = android.graphics.Rect(0, 0, focused.width, focused.height + dp(28f))
                        focused.requestRectangleOnScreen(r, false)
                    }
                }
                insets
            }
        }

        mainFrame.filterTouchesWhenObscured = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            mainFrame.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
        }
        setContentView(mainFrame)
        applyThemeToActivity(activePalette)
        bindHandwritingService()
        bindTranslateService()
        maybeScrollToTargetSection(intent)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (prefs.themeId == ThemeCatalog.SYSTEM_AUTO_ID) {
            applyThemeToActivity(ThemeCatalog.resolve(prefs.themeId, isSystemDarkMode()))
        }
    }

    private fun isSystemDarkMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    // -------------------------------------------------------------------------
    // Section 1: Top Brand Bar (Geometric Logo + Offline Armor Pill)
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
            contentDescription = "鍵盤漫遊 Keyboard-Wander"
        }

        val wordmark = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), 0, 0, 0)
        }

        val shieldIcon = SettingsIconDrawable(SettingsIcon.SHIELD_CHECK, dp(14f), activePalette.candPrimaryText, strokePx)
        val armorPill = TextView(this).apply {
            text = "離線裝甲運作中"
            setCompoundDrawables(shieldIcon, null, null, null)
            compoundDrawablePadding = dp(5f)
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(6f), dp(11f), dp(6f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
        }

        themeAppliers.add { p ->
            logoDrawable.setPaletteColors(p.accentBg, p.accentText)
            val ss = SpannableString("鍵盤漫遊")
            ss.setSpan(ForegroundColorSpan(p.appTextPrimary), 0, 2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            ss.setSpan(ForegroundColorSpan(p.accentBg), 2, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            wordmark.text = ss

            shieldIcon.setIconColor(p.candPrimaryText)
            armorPill.setTextColor(p.candPrimaryText)
            (armorPill.background as? GradientDrawable)?.setColor(p.candPrimaryBg)
        }

        bar.addView(logoView, LinearLayout.LayoutParams(dp(34f), dp(34f)))
        bar.addView(wordmark, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(armorPill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        parent.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    // -------------------------------------------------------------------------
    // Section 2: 3-Step Quick Onboarding Wizard (auto-collapses when 3/3 done)
    // -------------------------------------------------------------------------
    private fun buildOnboardingWizard(parent: LinearLayout) {
        wizardCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            background = GradientDrawable().apply { cornerRadius = dp(18f).toFloat() }
        }

        // Compact collapsed bar shown automatically once all 3 steps are done
        val checkReadyIcon = SettingsIconDrawable(SettingsIcon.SHIELD_CHECK, dp(16f), activePalette.candPrimaryText, strokePx)
        val expandHint = TextView(this).apply {
            text = "展開"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        wizardCollapsedLabel = TextView(this).apply {
            text = "鍵盤漫遊 已完整就緒（3/3）"
            setCompoundDrawables(checkReadyIcon, null, null, null)
            compoundDrawablePadding = dp(8f)
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        wizardCollapsedBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setOnClickListener {
                wizardManualExpand = !wizardManualExpand
                updateWizardVisibility()
            }
            addView(wizardCollapsedLabel, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(expandHint, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }

        // Expanded 3-step checklist
        wizardExpandedBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10f))
        }
        val wizTitle = TextView(this).apply {
            text = "快速啟用設定"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        wizardProgressPill = TextView(this).apply {
            text = "進度 0/3"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(9f), dp(3f), dp(9f), dp(3f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
        }
        headerRow.addView(wizTitle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(wizardProgressPill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        wizardExpandedBody.addView(headerRow)

        fun buildStepRow(num: String, title: String, defaultSub: String, onClick: () -> Unit): Triple<LinearLayout, TextView, TextView> {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2f), dp(10f), dp(2f), dp(10f))
                setOnClickListener { onClick() }
            }
            val circle = TextView(this).apply {
                text = num
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL }
            }
            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12f), 0, 0, 0)
            }
            val tView = TextView(this).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                typeface = Typeface.DEFAULT_BOLD
            }
            val sView = TextView(this).apply {
                text = defaultSub
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, dp(2f), 0, 0)
            }
            textCol.addView(tView)
            textCol.addView(sView)
            row.addView(circle, LinearLayout.LayoutParams(dp(28f), dp(28f)))
            row.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            themeAppliers.add { p ->
                tView.setTextColor(p.appTextPrimary)
                sView.setTextColor(p.appTextSecondary)
            }
            return Triple(row, circle, sView)
        }

        val (r1, c1, s1) = buildStepRow("1", "啟用 鍵盤漫遊 輸入法", "前往系統輸入法清單開啟 鍵盤漫遊") {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        val (r2, c2, s2) = buildStepRow("2", "切換為預設鍵盤", "點選彈出系統輸入法選單") {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showInputMethodPicker()
        }
        val (r3, c3, s3) = buildStepRow("3", "麥克風權限與防殺進程", "離線語音必備，全程本機運算不上傳") {
            requestVoiceAndNotifyPermissions()
        }
        step1Circle = c1; step1Sub = s1
        step2Circle = c2; step2Sub = s2
        step3Circle = c3; step3Sub = s3

        wizardExpandedBody.addView(r1)
        wizardExpandedBody.addView(makeHairline())
        wizardExpandedBody.addView(r2)
        wizardExpandedBody.addView(makeHairline())
        wizardExpandedBody.addView(r3)

        val batteryLink = TextView(this).apply {
            text = "電池無限制設定（HyperOS / MIUI 防語音進程被殺）"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(40f), dp(2f), 0, dp(10f))
            setOnClickListener {
                runCatching {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }.onFailure {
                    startActivity(Intent(Settings.ACTION_SETTINGS))
                }
            }
        }
        wizardExpandedBody.addView(batteryLink)

        wizardCtaBtn = TextView(this).apply {
            text = "立即啟用 鍵盤漫遊"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            minimumHeight = dp(46f)
            setPadding(dp(16f), dp(11f), dp(16f), dp(11f))
            background = GradientDrawable().apply { cornerRadius = dp(13f).toFloat() }
            setOnClickListener {
                when {
                    !wizardStep1Ok -> startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                    !wizardStep2Ok -> {
                        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                        imm.showInputMethodPicker()
                    }
                    !wizardStep3Ok -> requestVoiceAndNotifyPermissions()
                    else -> {
                        wizardManualExpand = false
                        updateWizardVisibility()
                    }
                }
            }
        }
        wizardExpandedBody.addView(
            wizardCtaBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4f)
            },
        )

        wizardCard.addView(wizardCollapsedBar)
        wizardCard.addView(wizardExpandedBody)

        themeAppliers.add { p ->
            (wizardCard.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
            checkReadyIcon.setIconColor(p.accentBg)
            wizardCollapsedLabel.setTextColor(p.appTextPrimary)
            expandHint.setTextColor(p.accentBg)
            wizTitle.setTextColor(p.appTextPrimary)
            wizardProgressPill.setTextColor(p.candPrimaryText)
            (wizardProgressPill.background as? GradientDrawable)?.setColor(p.candPrimaryBg)
            batteryLink.setTextColor(p.accentBg)
            wizardCtaBtn.setTextColor(p.accentText)
            (wizardCtaBtn.background as? GradientDrawable)?.setColor(p.accentBg)
            styleWizardStepCircles(p)
        }

        parent.addView(
            wizardCard,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(18f)
            },
        )
    }

    private fun requestVoiceAndNotifyPermissions() {
        val perms = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        requestPermissions(perms.toTypedArray(), 1001)
    }

    private fun styleWizardStepCircles(p: ImeThemePalette) {
        fun styleCircle(circle: TextView, done: Boolean, current: Boolean, num: String) {
            val gd = (circle.background as? GradientDrawable) ?: GradientDrawable().apply { shape = GradientDrawable.OVAL }
            circle.background = gd
            when {
                done -> {
                    circle.text = "✓"
                    circle.setTextColor(p.accentText)
                    gd.setColor(p.accentBg)
                    gd.setStroke(0, Color.TRANSPARENT)
                }
                current -> {
                    circle.text = num
                    circle.setTextColor(p.accentBg)
                    gd.setColor(p.candPrimaryBg)
                    gd.setStroke(dp(1.5f), p.accentBg)
                }
                else -> {
                    circle.text = num
                    circle.setTextColor(p.appTextSecondary)
                    gd.setColor(Color.TRANSPARENT)
                    gd.setStroke(dp(1.5f), p.appBorder)
                }
            }
        }
        styleCircle(step1Circle, wizardStep1Ok, !wizardStep1Ok, "1")
        styleCircle(step2Circle, wizardStep2Ok, wizardStep1Ok && !wizardStep2Ok, "2")
        styleCircle(step3Circle, wizardStep3Ok, wizardStep1Ok && wizardStep2Ok && !wizardStep3Ok, "3")
    }

    private fun updateWizardVisibility() {
        val allDone = wizardStep1Ok && wizardStep2Ok && wizardStep3Ok
        if (allDone && !wizardManualExpand) {
            wizardCollapsedBar.visibility = View.VISIBLE
            wizardExpandedBody.visibility = View.GONE
        } else {
            wizardCollapsedBar.visibility = if (allDone) View.VISIBLE else View.GONE
            wizardExpandedBody.visibility = View.VISIBLE
        }
    }

    // -------------------------------------------------------------------------
    // Section 3: 22-Theme Instant Live Gallery
    // -------------------------------------------------------------------------
    private fun buildThemeGallerySection(parent: LinearLayout) {
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6f), 0, dp(8f))
        }
        val title = makeSectionTitle("主題色系（22 款即時換膚）", SettingsIcon.PALETTE)
        activeThemeBadge = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
        }
        themeAppliers.add { p ->
            activeThemeBadge.text = if (prefs.themeId == ThemeCatalog.SYSTEM_AUTO_ID) {
                "跟隨系統 · ${p.displayName}"
            } else {
                p.displayName
            }
            activeThemeBadge.setTextColor(p.candPrimaryText)
            (activeThemeBadge.background as? GradientDrawable)?.setColor(p.candPrimaryBg)
        }
        headerRow.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(activeThemeBadge, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        parent.addView(headerRow)

        // Follow system light/dark switch
        followSystemSwitch = addHairlineSwitchRow(
            parent = parent,
            title = "跟隨系統深淺模式自動切換",
            subtitle = "淺色預設「海鹽薄荷」、深色預設「深海靜青」",
            initial = prefs.themeId == ThemeCatalog.SYSTEM_AUTO_ID,
        ) { on ->
            val targetId = if (on) ThemeCatalog.SYSTEM_AUTO_ID else activePalette.id
            selectThemeId(targetId, updateSwitch = false)
        }

        // Category filter pills (scrollable)
        categoryPillsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10f), 0, dp(10f))
        }
        val catScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(categoryPillsRow)
        }
        parent.addView(catScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // 2-column theme swatch grid
        themeGridContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        parent.addView(
            themeGridContainer,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12f)
            },
        )

        rebuildCategoryPills()
        rebuildThemeGrid()
    }

    private fun rebuildCategoryPills() {
        categoryPillsRow.removeAllViews()
        val categories: List<Pair<ThemeCategory?, String>> = buildList {
            add(null to "全部 (22)")
            ThemeCategory.values().forEach { add(it to it.displayName) }
        }
        categories.forEach { (cat, label) ->
            val selected = (cat == selectedCategory)
            val pill = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (selected) activePalette.accentText else activePalette.appTextSecondary)
                setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(999f).toFloat()
                    setColor(if (selected) activePalette.accentBg else activePalette.appSurface)
                    if (!selected) setStroke(dp(1f), activePalette.appBorder)
                }
                setOnClickListener {
                    selectedCategory = cat
                    rebuildCategoryPills()
                    rebuildThemeGrid()
                }
            }
            categoryPillsRow.addView(
                pill,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(7f)
                },
            )
        }
    }

    private fun rebuildThemeGrid() {
        themeGridContainer.removeAllViews()
        val themes = ThemeCatalog.byCategory(selectedCategory)
        val gap = dp(8f)
        var idx = 0
        while (idx < themes.size) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val leftTheme = themes[idx]
            val rightTheme = themes.getOrNull(idx + 1)
            row.addView(
                makeThemeCard(leftTheme),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = gap / 2
                },
            )
            if (rightTheme != null) {
                row.addView(
                    makeThemeCard(rightTheme),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = gap / 2
                    },
                )
            } else {
                row.addView(
                    View(this),
                    LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = gap / 2 },
                )
            }
            themeGridContainer.addView(
                row,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = gap
                },
            )
            idx += 2
        }
    }

    private fun makeThemeCard(theme: ImeThemePalette): LinearLayout {
        val isSelected = (activePalette.id == theme.id)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply {
                cornerRadius = dp(14f).toFloat()
                setColor(activePalette.appSurface)
                setStroke(
                    if (isSelected) dp(2f) else dp(1f),
                    if (isSelected) activePalette.accentBg else activePalette.appBorder,
                )
            }
            setOnClickListener {
                selectThemeId(theme.id, updateSwitch = true)
            }
        }

        // 4 color preview dots: imeBg, keyBg, accentBg, keyMainText
        val swatchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8f))
        }
        val swatches = intArrayOf(theme.imeBg, theme.keyBg, theme.accentBg, theme.keyMainText)
        swatches.forEachIndexed { sIdx, colorInt ->
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(6f).toFloat()
                    setColor(colorInt)
                    setStroke(dp(1f), Color.argb(38, 128, 128, 128))
                }
            }
            swatchRow.addView(
                dot,
                LinearLayout.LayoutParams(0, dp(20f), 1f).apply {
                    if (sIdx < swatches.lastIndex) marginEnd = dp(4f)
                },
            )
        }

        val footerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val nameTv = TextView(this).apply {
            text = theme.displayName
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(activePalette.appTextPrimary)
            maxLines = 1
        }
        val modeTag = TextView(this).apply {
            text = if (theme.isDark) "深" else "淺"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (isSelected) activePalette.candPrimaryText else activePalette.appTextSecondary)
            setPadding(dp(6f), dp(1f), dp(6f), dp(1f))
            background = GradientDrawable().apply {
                cornerRadius = dp(6f).toFloat()
                setColor(if (isSelected) activePalette.candPrimaryBg else activePalette.appBg)
            }
        }
        footerRow.addView(nameTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        footerRow.addView(modeTag, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        card.addView(swatchRow)
        card.addView(footerRow)
        return card
    }

    private fun selectThemeId(newThemeId: String, updateSwitch: Boolean) {
        if (updateSwitch && ::followSystemSwitch.isInitialized) {
            val shouldBeAuto = (newThemeId == ThemeCatalog.SYSTEM_AUTO_ID)
            if (followSystemSwitch.isChecked != shouldBeAuto) {
                followSystemSwitch.isChecked = shouldBeAuto
            }
        }
        val resolved = ThemeCatalog.resolve(newThemeId, isSystemDarkMode())
        updatePrefs(prefs.copy(themeId = newThemeId), persistNow = true)
        applyThemeToActivity(resolved)
    }

    // -------------------------------------------------------------------------
    // Section 4: Ergonomics, Preview Overlay & Senior Large Text
    // -------------------------------------------------------------------------
    private fun buildErgonomicsSection(parent: LinearLayout) {
        parent.addView(makeSectionTitle("中文輸入模式與鍵盤手感", SettingsIcon.SLIDERS))

        // Visual swipeable Chinese Input Mode carousel (Daqian 41 / Zhuyin 3x4 / 5-Stroke / Full Pinyin / Double Pinyin)
        refreshInputModeCarousel = InputModeCarouselHelper.buildInto(
            context = this,
            parent = parent,
            themeAppliers = themeAppliers,
            paletteProvider = { activePalette },
            prefsProvider = { prefs },
        ) { selectedMode ->
            updatePrefs(prefs.copy(zhInputMode = selectedMode))
            refreshPinyinSettingsVisibility?.invoke()
            val label = when (selectedMode) {
                KeyboardWanderPrefs.ZH_MODE_ZHUYIN_3X4 -> "注音 3×4 九宮格"
                KeyboardWanderPrefs.ZH_MODE_STROKE -> "五筆畫輸入法"
                KeyboardWanderPrefs.ZH_MODE_ZHUYIN_ETEN26 -> "倚天 26 鍵注音"
                KeyboardWanderPrefs.ZH_MODE_ZHUYIN_HSU26 -> "許氏 26 鍵注音"
                KeyboardWanderPrefs.ZH_MODE_PINYIN_FULL -> "漢語全拼 26 鍵"
                KeyboardWanderPrefs.ZH_MODE_PINYIN_DOUBLE -> "雙拼 26 鍵"
                else -> "標準大千 41 鍵注音"
            }
            Toast.makeText(this, "已啟用：$label", Toast.LENGTH_SHORT).show()
        }

        refreshPinyinSettingsVisibility = PinyinSettingsHelper.buildInto(
            context = this,
            parent = parent,
            themeAppliers = themeAppliers,
            paletteProvider = { activePalette },
            prefsProvider = { prefs },
            onPrefsChanged = { next -> updatePrefs(next) },
        )

        val previewSwitch = addHairlineSwitchRow(
            parent = parent,
            title = "底部即時鍵盤預覽疊層",
            subtitle = "半透明穿透預覽，調整高度、圓角、字級與主題立即看見變化",
            initial = previewOverlayEnabled,
        ) { on ->
            previewOverlayEnabled = on
            refreshPreviewOverlayVisibility()
        }

        addHairlineSliderRow(parent, "預覽疊層透明度", 15, 95, 72, "%") { pct ->
            previewOverlay.alpha = pct / 100f
            if (!previewOverlayEnabled) {
                previewOverlayEnabled = true
                previewSwitch.isChecked = true
                refreshPreviewOverlayVisibility()
            }
        }

        // Dual Resize Mode Switcher: [數值滑桿調整] vs [視覺區塊拖拉調整]
        val modeBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(3f), dp(3f), dp(3f), dp(3f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(8f)
                bottomMargin = dp(8f)
            }
        }
        resizeModeBtns.clear()
        listOf("數值滑桿調整", "視覺區塊拖拉調整").forEachIndexed { idx, label ->
            val btn = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(8f), dp(7f), dp(8f), dp(7f))
                background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
                setOnClickListener {
                    updatePrefs(prefs.copy(resizeEditorMode = idx), persistNow = true)
                    refreshResizeEditorMode()
                }
            }
            resizeModeBtns.add(btn)
            modeBar.addView(btn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        themeAppliers.add { p ->
            (modeBar.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
            refreshResizeEditorMode()
        }
        parent.addView(modeBar)

        numericResizeContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        addHairlineSliderRow(numericResizeContainer, "底部抬高間距（避開系統導覽列）", 0, 160, prefs.bottomOffsetDp, " dp") { v ->
            updatePrefs(prefs.copy(bottomOffsetDp = v))
        }
        addHairlineSliderRow(numericResizeContainer, "鍵盤高度比例", 75, 140, prefs.heightPercent, "%") { v ->
            updatePrefs(prefs.copy(heightPercent = v))
        }
        parent.addView(numericResizeContainer)

        visualResizeWrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        visualResizeWrapper.addView(
            makePrimaryButton("前往調整高度尺寸") {
                launchLiveKeyboardResize()
            },
        )
        val liveResizeTip = TextView(this).apply {
            text = "點擊立即叫出真實鍵盤，直接拖拉上下左右拉桿與中央移動鍵即時調整高度與位置。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(2f), 0, dp(2f), dp(8f))
        }
        themeAppliers.add { p -> liveResizeTip.setTextColor(p.appTextSecondary) }
        visualResizeWrapper.addView(liveResizeTip)
        parent.addView(visualResizeWrapper)
        refreshResizeEditorMode()

        addHairlineSliderRow(parent, "按鍵圓角半徑（數值自訂）", 0, 14, prefs.keyCornerRadiusDp, " dp") { v ->
            updatePrefs(prefs.copy(keyCornerRadiusDp = v))
        }
        addHairlineSliderRow(parent, "按鍵字體比例", 80, 140, prefs.fontScalePercent, "%") { v ->
            updatePrefs(prefs.copy(fontScalePercent = v))
        }

        // Senior-friendly candidate font size + live preview strip
        addHairlineSliderRow(parent, "長輩友善大字候選詞（選字列字級）", 14, 32, prefs.candidateFontSp, " sp") { v ->
            updatePrefs(prefs.copy(candidateFontSp = v))
            renderCandPreview(v)
        }

        candPreviewRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        candPreviewScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
            addView(
                candPreviewRow,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.MATCH_PARENT,
                ),
            )
        }
        themeAppliers.add { p ->
            (candPreviewScroll.background as? GradientDrawable)?.apply {
                setColor(p.imeCandidateBg)
                setStroke(dp(1f), p.appBorder)
            }
        }
        parent.addView(candPreviewScroll)
        renderCandPreview(prefs.candidateFontSp)

        addHairlineSliderRow(parent, "長按輸入副符號毫秒", 150, 650, prefs.longPressMs, " ms") { v ->
            updatePrefs(prefs.copy(longPressMs = v))
        }

        addHairlineSwitchRow(
            parent,
            "強制顯示頂部工具列（左右游標鍵與快速設定）",
            "關閉可隱藏上方橫條省空間（長壓 中/En 切繁簡、長壓 123 開設定、長壓逗號開語音、長壓句號開手寫）；開啟時若無語音按鈕將自動加寬左右游標鍵",
            prefs.showTopToolbar,
        ) { on -> updatePrefs(prefs.copy(showTopToolbar = on)) }

        addHairlineSwitchRow(
            parent,
            "工具列顯示常駐語音按鈕（已下載語音包時）",
            "未下載語音包時會自動隱藏並加寬左右游標鍵；關閉後仍可長壓逗號鍵啟動離線語音",
            prefs.showToolbarVoiceIcon,
        ) { on -> updatePrefs(prefs.copy(showToolbarVoiceIcon = on)) }

        addHairlineSwitchRow(
            parent,
            "工具列顯示離線即時翻譯按鈕（a文）",
            "點擊即可開啟 100% 離線邊打邊譯功能，密碼框自動鎖定停用",
            prefs.showToolbarTranslateIcon,
        ) { on -> updatePrefs(prefs.copy(showToolbarTranslateIcon = on)) }

        addHairlineSwitchRow(
            parent,
            "注音鍵盤常駐頂部數字列（1–0）",
            "於大千 41 鍵最上方額外保留獨立數字排",
            prefs.numberRowZhuyin,
        ) { on -> updatePrefs(prefs.copy(numberRowZhuyin = on)) }

        addHairlineSwitchRow(
            parent,
            "英文鍵盤常駐頂部數字列（1–0）",
            "於 QWERTY 鍵盤最上方額外保留獨立數字排",
            prefs.numberRowEnglish,
        ) { on -> updatePrefs(prefs.copy(numberRowEnglish = on)) }

        addHairlineSwitchRow(
            parent,
            "中文模式自動混打英文（預設關閉）",
            "關閉時保留純正注音（可打出純注音符號）；開啟後免切換即可在中文盤直接混打英文並於鍵帽右下顯示 QWERTY",
            prefs.zhuyinMixedEnglish,
        ) { on -> updatePrefs(prefs.copy(zhuyinMixedEnglish = on)) }

        addHairlineSwitchRow(
            parent,
            "關聯字卡自動收合（無候選詞不佔空間）",
            "預設收合，有輸入字或聯想詞時自動展開，清爽無大空格",
            prefs.candidateAutoCollapse,
        ) { on -> updatePrefs(prefs.copy(candidateAutoCollapse = on)) }

        addHairlineSwitchRow(
            parent,
            "顯示候選與關聯字卡列",
            "關閉後完全隱藏字卡列（0dp 不佔畫面高度）；仍可按空白鍵直出首選字",
            prefs.showCandidateBar,
        ) { on -> updatePrefs(prefs.copy(showCandidateBar = on)) }

        addHairlineSwitchRow(
            parent,
            "中文關聯聯想字（打完字後推薦下一詞）",
            "可單獨關閉中文輸入完成後的聯想詞推薦（保留正常注音／拼音選字）",
            prefs.zhNextWordPredictions,
        ) { on -> updatePrefs(prefs.copy(zhNextWordPredictions = on)) }

        addHairlineSwitchRow(
            parent,
            "注音首碼簡拼與無聲調即時聯想",
            "開啟時打單一注音或免聲調首碼（如 ㄋㄕㄅㄕ）即自動推薦詞彙；關閉後需完整輸入聲調（含一聲空白鍵）才顯示候選字",
            prefs.zhuyinShorthandEnabled,
        ) { on -> updatePrefs(prefs.copy(zhuyinShorthandEnabled = on)) }

        addHairlineSwitchRow(
            parent,
            "英文模式顯示拼字建議字卡",
            "關閉後英文鍵盤改為純直出輸入，不組字、不顯示英文字卡、絕不自動變字",
            prefs.englishSuggestionsEnabled,
        ) { on -> updatePrefs(prefs.copy(englishSuggestionsEnabled = on)) }

        addHairlineSwitchRow(
            parent,
            "英文空白鍵自動校正（預設關閉）",
            "關閉時永遠保留你實際輸入的英文字母（如 fo 不會被自動改成 of），只有主動點擊字卡才會替換",
            prefs.englishAutoCorrect,
        ) { on -> updatePrefs(prefs.copy(englishAutoCorrect = on)) }

        addHairlineSwitchRow(
            parent,
            "頂部工具列自動收合（有複製或輸入即展開）",
            "空白框預設收合；複製文字、打字或啟用工具時立即展開",
            prefs.toolbarAutoCollapse,
        ) { on -> updatePrefs(prefs.copy(toolbarAutoCollapse = on)) }

        addHairlineSwitchRow(
            parent,
            "鍵盤內顯示地球輸入法切換鍵",
            "預設關閉以避免與系統導覽列地球鍵重複",
            prefs.showGlobeKey,
        ) { on -> updatePrefs(prefs.copy(showGlobeKey = on)) }
    }

    private fun renderCandPreview(fontSp: Int) {
        if (!::candPreviewRow.isInitialized) return
        candPreviewRow.removeAllViews()
        val barH = dp((fontSp * 2.0f + 16f).coerceIn(46f, 84f))
        candPreviewScroll.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            barH,
        ).apply {
            topMargin = dp(4f)
            bottomMargin = dp(10f)
        }
        val samples = listOf("今天", "天氣", "真好", "漫遊", "謝謝")
        val hPad = dp((fontSp * 0.65f).coerceIn(10f, 22f))
        val minW = dp((fontSp * 2.55f).coerceIn(46f, 88f))
        val p = activePalette
        val normalBg = if (p.isDark) p.keyBg else p.appBg
        samples.forEachIndexed { i, word ->
            val isTop = i == 0
            val tv = TextView(this).apply {
                text = word
                gravity = Gravity.CENTER
                minWidth = minW
                maxLines = 1
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isTop) (fontSp + 1f).coerceAtMost(33f) else fontSp.toFloat())
                typeface = if (isTop) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (isTop) p.candPrimaryText else p.keyMainText)
                setPadding(hPad, dp(2f), hPad, dp(2f))
                background = GradientDrawable().apply {
                    setColor(if (isTop) p.candPrimaryBg else normalBg)
                    cornerRadius = dp(999f).toFloat()
                }
            }
            candPreviewRow.addView(
                tv,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.MATCH_PARENT,
                ).apply { marginEnd = dp(6f) },
            )
        }
    }

    // -------------------------------------------------------------------------
    // Section 5: Gestures, OpenCC, Armored Clipboard & Email History
    // -------------------------------------------------------------------------
    private fun buildGesturesAndPrivacySection(parent: LinearLayout) {
        parent.addView(makeSectionTitle("手勢、游標與兩岸詞彙", SettingsIcon.KEYBOARD))

        addHairlineSwitchRow(
            parent,
            "工具列游標左右微調鈕",
            "支援長按連發逐字微調游標位置",
            prefs.showCursorArrows,
        ) { on -> updatePrefs(prefs.copy(showCursorArrows = on)) }

        addHairlineSwitchRow(
            parent,
            "按鍵震動回饋",
            "打字與長按手勢提供輕快觸覺反饋",
            prefs.hapticEnabled,
        ) { on -> updatePrefs(prefs.copy(hapticEnabled = on)) }

        addHairlineSliderRow(parent, "震動回饋時長（毫秒）", 5, 40, prefs.hapticDurationMs, " ms") { v ->
            updatePrefs(prefs.copy(hapticDurationMs = v))
        }

        addHairlineSwitchRow(
            parent,
            "按鍵音效",
            "使用低延遲系統原生按鍵音，會自動遵循手機靜音／震動模式",
            prefs.keySoundEnabled,
        ) { on -> updatePrefs(prefs.copy(keySoundEnabled = on)) }

        addHairlineSliderRow(parent, "按鍵音效音量", 0, 100, prefs.keySoundVolume, "%") { v ->
            updatePrefs(prefs.copy(keySoundVolume = v))
        }

        addHairlineSwitchRow(
            parent,
            "英文滑行輸入（Glide Typing）",
            "在英文鍵盤手指連續滑過字母即可 100% 離線組字，上方候選列可即時改選",
            prefs.glideTypingEnabled,
        ) { on -> updatePrefs(prefs.copy(glideTypingEnabled = on)) }

        addHairlineSwitchRow(
            parent,
            "注音滑行輸入（大千 41／倚天 26／許氏 26）",
            "在注音鍵盤一筆滑過「聲母→介音→韻母→聲調」即可連續整句組字，單鍵往下短滑仍保留副符號",
            prefs.zhuyinGlideEnabled,
        ) { on -> updatePrefs(prefs.copy(zhuyinGlideEnabled = on)) }

        addHairlineSwitchRow(
            parent,
            "顯示滑行軌跡線",
            "滑行時於鍵盤上繪製流暢主題漸層軌跡（零額外記憶體配置）",
            prefs.glideTrailEnabled,
        ) { on -> updatePrefs(prefs.copy(glideTrailEnabled = on)) }

        val glideSensTitle = TextView(this).apply {
            text = "滑行輸入靈敏度（中／英文共用）"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(10f), 0, dp(4f))
        }
        themeAppliers.add { p -> glideSensTitle.setTextColor(p.appTextPrimary) }
        parent.addView(glideSensTitle)
        addThemedRadioGroup(
            parent = parent,
            horizontal = true,
            options = listOf(
                0 to "精準（低）",
                1 to "標準（中）",
                2 to "靈敏（高）",
            ),
            selectedId = prefs.glideSensitivity,
        ) { sens ->
            updatePrefs(prefs.copy(glideSensitivity = sens))
        }

        addHairlineSwitchRow(
            parent,
            "金融／支付／密碼管家自動裝甲",
            "於台灣各大銀行、行動支付、加密錢包與密碼管家 App 自動凍結詞頻學習、剪貼簿與 AI 模組",
            prefs.financialAutoArmorEnabled,
        ) { on -> updatePrefs(prefs.copy(financialAutoArmorEnabled = on)) }

        addHairlineSwitchRow(
            parent,
            "連點兩下空白鍵插入句號",
            "中文插入「。」，英文插入「. 」",
            prefs.doubleSpacePeriod,
        ) { on -> updatePrefs(prefs.copy(doubleSpacePeriod = on)) }

        addHairlineSwitchRow(
            parent,
            "向下撥動（下拉 Flick）輸入符號",
            "單指向下滑動鍵帽直接輸入右上角數字或標點",
            prefs.flickDownSymbols,
        ) { on -> updatePrefs(prefs.copy(flickDownSymbols = on)) }

        addHairlineSwitchRow(
            parent,
            "OpenCC 兩岸慣用詞彙自動互轉",
            "繁簡切換時自動轉換慣用詞（例如：軟體 ↔ 软件）",
            prefs.openccRegionalIdioms,
        ) { on -> updatePrefs(prefs.copy(openccRegionalIdioms = on)) }

        // Armored Clipboard
        clipboardSectionView = makeSectionTitle("裝甲型剪貼簿、加密釘選與信箱記憶", SettingsIcon.LOCK)
        parent.addView(clipboardSectionView)

        addHairlineSwitchRow(
            parent,
            "啟用裝甲型剪貼簿（含雙欄面板與加密釘選）",
            "一般複製僅存於記憶體到期焚毀，自動過濾密碼／卡號；手動釘選項目以 KeyStore AES-256-GCM 加密保存",
            prefs.clipboardHistoryEnabled,
        ) { on -> updatePrefs(prefs.copy(clipboardHistoryEnabled = on)) }

        addThemedRadioGroup(
            parent = parent,
            horizontal = true,
            options = listOf(5 to "5 分鐘焚毀", 15 to "15 分鐘焚毀", 30 to "30 分鐘焚毀"),
            selectedId = prefs.clipboardTtlMinutes,
        ) { mins -> updatePrefs(prefs.copy(clipboardTtlMinutes = mins)) }

        // Hardware-encrypted Pinned Clipboard Snippets Manager
        val addPinRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8f), 0, dp(8f))
        }
        val addPinInput = EditText(this).apply {
            hint = "新增釘選常用片語（地址、統編、常用回覆…）"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            isSingleLine = true
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
        }
        val addPinBtn = TextView(this).apply {
            text = "釘選"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
            setOnClickListener {
                val raw = addPinInput.text.toString().trim()
                if (raw.isNotEmpty()) {
                    PinnedClipboardStore.pinItem(this@SettingsActivity, raw)
                    addPinInput.setText("")
                    refreshPinnedClipsList()
                    Toast.makeText(this@SettingsActivity, "已以 AES-256-GCM 硬體加密釘選", Toast.LENGTH_SHORT).show()
                }
            }
        }
        themeAppliers.add { p ->
            addPinInput.setTextColor(p.appTextPrimary)
            addPinInput.setHintTextColor(p.appTextSecondary)
            (addPinInput.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
            addPinBtn.setTextColor(p.accentText)
            (addPinBtn.background as? GradientDrawable)?.setColor(p.accentBg)
        }
        addPinRow.addView(
            addPinInput,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) },
        )
        addPinRow.addView(addPinBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        parent.addView(addPinRow)

        pinnedClipsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
        }
        themeAppliers.add { p ->
            (pinnedClipsContainer.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
        }
        parent.addView(
            pinnedClipsContainer,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )
        parent.addView(makeSecondaryButton("清空全部已釘選片語（安全覆寫刪除）", SettingsIcon.TRASH) {
            PinnedClipboardStore.clearAllPinned(this)
            refreshPinnedClipsList()
            Toast.makeText(this, "已安全清空全部釘選片語", Toast.LENGTH_SHORT).show()
        })

        addHairlineSwitchRow(
            parent,
            "自動記憶常用信箱與網域",
            "僅存於本機加密區，密碼與無痕框絕不紀錄",
            prefs.emailHistoryEnabled,
        ) { on -> updatePrefs(prefs.copy(emailHistoryEnabled = on)) }

        val addEmailRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8f), 0, dp(8f))
        }
        val addEmailInput = EditText(this).apply {
            hint = "新增信箱或網域（例：name@gmail.com）"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            isSingleLine = true
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
        }
        val addEmailBtn = TextView(this).apply {
            text = "新增"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
            setOnClickListener {
                val raw = addEmailInput.text.toString().trim()
                if (EmailHistoryStore.recordEntry(this@SettingsActivity, raw)) {
                    addEmailInput.setText("")
                    refreshEmailHistoryList()
                    Toast.makeText(this@SettingsActivity, "已加入信箱優先清單：$raw", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@SettingsActivity, "請輸入有效的信箱或網域", Toast.LENGTH_SHORT).show()
                }
            }
        }
        themeAppliers.add { p ->
            addEmailInput.setTextColor(p.appTextPrimary)
            addEmailInput.setHintTextColor(p.appTextSecondary)
            (addEmailInput.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
            addEmailBtn.setTextColor(p.accentText)
            (addEmailBtn.background as? GradientDrawable)?.setColor(p.accentBg)
        }
        addEmailRow.addView(
            addEmailInput,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) },
        )
        addEmailRow.addView(addEmailBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        parent.addView(addEmailRow)

        emailListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
        }
        themeAppliers.add { p ->
            (emailListContainer.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
        }
        parent.addView(
            emailListContainer,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )
        parent.addView(makeSecondaryButton("清空全部信箱歷史紀錄", SettingsIcon.TRASH) {
            EmailHistoryStore.clearAll(this)
            refreshEmailHistoryList()
            Toast.makeText(this, "已清空全部信箱歷史紀錄", Toast.LENGTH_SHORT).show()
        })
    }

    // -------------------------------------------------------------------------
    // Section 6: Offline AI Models (Voice & Handwriting)
    // -------------------------------------------------------------------------
    private fun buildOfflineAiSection(parent: LinearLayout) {
        voiceSectionView = makeSectionTitle("本機離線 AI 模型（零上傳）", SettingsIcon.MIC)
        parent.addView(voiceSectionView)

        // Provenance, SHA-512 & Hardware Encryption Trust Assurance Card
        val trustShield = SettingsIconDrawable(SettingsIcon.SHIELD_CHECK, dp(16f), activePalette.candPrimaryText, strokePx)
        val trustHeader = TextView(this).apply {
            text = "資料安全第一性原則 · 預設完全離線與連線邊界"
            setCompoundDrawables(trustShield, null, null, null)
            compoundDrawablePadding = dp(7f)
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val trustDetails = TextView(this).apply {
            text = buildString {
                append("• 資料安全第一性原則（預設完全離線）：App 預設不進行任何線上語音傳輸，您可以選擇下方 100% 完全離線語音，飛航模式也能隨時語音輸入。\n")
                append("• 連線服務僅限 Google 系統語音：除您手動點擊下載離線模型包外，語音辨識連線服務僅限於您依個人需求「自主開啟系統／Google 線上語音辨識」時由 Google 系統服務處理，未開啟前絕不觸發連線。\n")
                append("• 官方開源來源＋512-bit 驗證：離線語音取自 HuggingFace k2-fsa / sherpa-onnx（MIT Whisper / Apache-2.0 Zipformer），強制 HTTPS ＋ SHA-512 雜湊驗證，竄改 1 bit 即拒收。\n")
                append("• 鍵盤實體斷網＋記憶體即時歸零：鍵盤進程 (:ime) 實體 0 網路權限，離線音訊辨識完立即原生 C++ 歸零抹除不落盤；密碼欄與金融裝甲自動停用所有語音。")
            }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(2.5f).toFloat(), 1.0f)
            setPadding(0, dp(6f), 0, 0)
        }
        val trustCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13f), dp(11f), dp(13f), dp(11f))
            background = GradientDrawable().apply { cornerRadius = dp(13f).toFloat() }
            addView(trustHeader)
            addView(trustDetails)
        }
        themeAppliers.add { p ->
            trustShield.setIconColor(p.candPrimaryText)
            trustHeader.setTextColor(p.candPrimaryText)
            trustDetails.setTextColor(p.appTextPrimary)
            (trustCard.background as? GradientDrawable)?.apply {
                setColor(p.candPrimaryBg)
                setStroke(dp(1f), p.appBorder)
            }
        }
        parent.addView(
            trustCard,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            },
        )

        // Clean clickable status rows for Whisper / Zipformer / Handwriting (tap directly to download/manage)
        whisperStatusPill = addModelStatusRow(
            parent,
            "Whisper-base 語音模型 (~153 MB)",
            "MIT 開源 · 整句精準辨識＋自動標點（說完停頓一次出字，最推薦）",
        ) { handleVoicePackAction(VoiceModelDownloader.Pack.WHISPER_BASE_INT8) }
        zipformerStatusPill = addModelStatusRow(
            parent,
            "Zipformer-small 流式語音 (~190 MB)",
            "Apache-2.0 · 邊講邊即時跳字（超低延遲中英流式引擎，點擊此列或下方按鈕下載）",
        ) { handleVoicePackAction(VoiceModelDownloader.Pack.ZIPFORMER_SMALL_ZH_EN) }
        hwStatusPill = addModelStatusRow(
            parent,
            "繁體草書離線手寫模型 (~18 MB)",
            "zh-Hant-TW · 長壓句號啟用（點擊下載／管理）",
        ) { handleHandwritingPackAction() }

        // Live download status + progress bar + cancel button
        voiceDownloadStatusTv = TextView(this).apply {
            text = "預設採用完全離線語音；未下載離線語音包前將禁止本機錄音，亦可自主依需求開啟系統／Google 語音服務。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(6f), 0, dp(4f))
        }
        voiceProgressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = 0
            visibility = View.GONE
        }
        voiceCancelBtn = TextView(this).apply {
            text = "取消下載"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
            visibility = View.GONE
            background = GradientDrawable().apply { cornerRadius = dp(9f).toFloat() }
            setOnClickListener {
                VoiceModelDownloader.cancelActiveDownload()
                voiceDownloadStatusTv.text = "正在取消下載並清理暫存檔…"
            }
        }
        themeAppliers.add { p ->
            voiceDownloadStatusTv.setTextColor(p.appTextSecondary)
            voiceProgressBar.progressTintList = ColorStateList.valueOf(p.accentBg)
            voiceProgressBar.progressBackgroundTintList = ColorStateList.valueOf(p.appBorder)
            voiceCancelBtn.setTextColor(p.warnText)
            (voiceCancelBtn.background as? GradientDrawable)?.setColor(p.warnBg)
        }
        parent.addView(voiceDownloadStatusTv)
        parent.addView(
            voiceProgressBar,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(8f)).apply {
                bottomMargin = dp(6f)
            },
        )
        parent.addView(
            voiceCancelBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )

        whisperActionBtn = makePrimaryButton("安全下載 Whisper-base int8 語音包 (~153 MB)") {
            handleVoicePackAction(VoiceModelDownloader.Pack.WHISPER_BASE_INT8)
        }
        zipformerActionBtn = makeSecondaryButton("安全下載 Zipformer-small 流式語音包 (~190 MB)", null) {
            handleVoicePackAction(VoiceModelDownloader.Pack.ZIPFORMER_SMALL_ZH_EN)
        }
        parent.addView(whisperActionBtn)
        parent.addView(zipformerActionBtn)

        addThemedRadioGroup(
            parent = parent,
            horizontal = false,
            options = listOf(
                KeyboardWanderPrefs.VOICE_WHISPER to "使用 MIT Whisper-base（100% 完全離線・高精準標點）",
                KeyboardWanderPrefs.VOICE_ZIPFORMER to "使用 Apache-2.0 Zipformer-small（100% 完全離線・極速即時跳字）",
                KeyboardWanderPrefs.VOICE_HYBRID to "兩段式混合（100% 完全離線・Zipformer 即時草稿 → Whisper 覆寫）",
                KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM to "系統／Google 線上語音（保留在鍵盤內介面；須自主開啟，僅語音交由 Google 服務）",
            ),
            selectedId = prefs.voiceEngineMode,
        ) { mode ->
            updatePrefs(prefs.copy(voiceEngineMode = mode))
            if (mode == KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM) {
                refreshChecklistStatusText()
                val speechReady = SystemVoiceImeHelper.isSpeechServiceReady(this)
                if (speechReady) {
                    val match = SystemVoiceImeHelper.findPreferredRecognitionService(this)
                    val label = if (match?.isGoogle == true) "Google 系統語音服務" else (match?.label ?: "系統語音辨識")
                    Toast.makeText(
                        this,
                        "已自主開啟鍵盤內「$label」（不跳離鍵盤畫面；可隨時切回完全離線語音）",
                        Toast.LENGTH_LONG,
                    ).show()
                } else {
                    AlertDialog.Builder(this)
                        .setTitle("此裝置缺少系統／Google 語音辨識服務")
                        .setMessage(
                            "本機目前未偵測到可用的 Android RecognitionService（例如未安裝 Google App 或系統未內建語音辨識服務）。\n\n" +
                                "建議使用本 App 內建的 100% 離線語音包（Whisper / Zipformer），飛航模式也能隨時語音轉文字；或先於系統安裝 Google App 並開啟語音服務。",
                        )
                        .setPositiveButton("知道了", null)
                        .show()
                }
                return@addThemedRadioGroup
            }
            val ready = OfflineModelRegistry.isEngineReady(this, mode)
            if (!ready && !VoiceModelDownloader.isDownloading()) {
                val pack = when {
                    mode == KeyboardWanderPrefs.VOICE_ZIPFORMER -> VoiceModelDownloader.Pack.ZIPFORMER_SMALL_ZH_EN
                    mode == KeyboardWanderPrefs.VOICE_HYBRID && !OfflineModelRegistry.isZipformerReady(this) ->
                        VoiceModelDownloader.Pack.ZIPFORMER_SMALL_ZH_EN
                    else -> VoiceModelDownloader.Pack.WHISPER_BASE_INT8
                }
                handleVoicePackAction(pack)
            }
        }

        addThemedRadioGroup(
            parent = parent,
            horizontal = false,
            options = listOf(
                1 to "精簡純語音模式（隱藏鍵盤＋雙排大量字卡，最大可視空間）",
                0 to "鍵盤常駐語音列（保留完整注音／英文鍵盤，邊講邊打）",
            ),
            selectedId = if (prefs.voiceCompactMode) 1 else 0,
        ) { v -> updatePrefs(prefs.copy(voiceCompactMode = (v == 1))) }

        addHairlineSliderRow(parent, "連續無人聲自動中斷秒數", 5, 15, prefs.voiceSilenceTimeoutSec, " 秒") { v ->
            updatePrefs(prefs.copy(voiceSilenceTimeoutSec = v))
        }

        addThemedRadioGroup(
            parent = parent,
            horizontal = true,
            options = listOf(1 to "寬鬆收音", 2 to "標準抗噪", 3 to "強效濾雜音"),
            selectedId = prefs.voiceNoiseFilterLevel,
        ) { lvl -> updatePrefs(prefs.copy(voiceNoiseFilterLevel = lvl)) }

        // Handwriting sub-section
        hwSectionView = makeSectionTitle("離線草書手寫設定", SettingsIcon.PEN)
        parent.addView(hwSectionView)

        hwStatusDetail = TextView(this).apply {
            text = "正在檢查離線手寫模型狀態…"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(2f), 0, dp(6f))
        }
        hwProgressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
        }
        themeAppliers.add { p ->
            hwStatusDetail.setTextColor(p.appTextSecondary)
            hwProgressBar.indeterminateTintList = ColorStateList.valueOf(p.accentBg)
        }
        parent.addView(hwStatusDetail)
        parent.addView(
            hwProgressBar,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(8f)).apply {
                bottomMargin = dp(6f)
            },
        )

        hwActionBtn = makePrimaryButton("下載離線繁體手寫模型 (~18 MB)") {
            handleHandwritingPackAction()
        }
        parent.addView(hwActionBtn)

        addHairlineSwitchRow(
            parent,
            "手寫候選字自動標註注音讀音",
            "遇到不會念的生僻字，一寫即顯示注音讀音",
            prefs.handwritingShowBopomofo,
        ) { on -> updatePrefs(prefs.copy(handwritingShowBopomofo = on)) }

        addHairlineSwitchRow(
            parent,
            "自動適應個人寫字停筆速度",
            "依實際筆劃間隔平滑微調自動上字節奏",
            prefs.handwritingAdaptiveSpeed,
        ) { on -> updatePrefs(prefs.copy(handwritingAdaptiveSpeed = on)) }

        addHairlineSliderRow(parent, "停筆自動上字並清畫布間隔", 400, 1600, prefs.handwritingAutoCommitMs, " ms") { v ->
            updatePrefs(prefs.copy(handwritingAutoCommitMs = v))
        }

        addThemedRadioGroup(
            parent = parent,
            horizontal = true,
            options = listOf(1 to "紫紅筆跡", 2 to "主題亮色", 3 to "高對比原色"),
            selectedId = prefs.handwritingInkColor,
        ) { v -> updatePrefs(prefs.copy(handwritingInkColor = v)) }

        // Offline Real-Time Translation Language Packs sub-section
        translateSectionView = makeSectionTitle("100% 離線即時翻譯語言包（a文）", SettingsIcon.SHIELD_CHECK)
        parent.addView(translateSectionView)

        val txTrustCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
        }
        val txTrustText = TextView(this).apply {
            text = buildString {
                append("離線翻譯隱私與安全說明：\n")
                append("• 官方 Google ML Kit On-Device Translation 離線神經翻譯模型（本 App 已於編譯期移除全部 Clearcut 遙測元件）。\n")
                append("• 每個語言包約 30 MB，下載一次後飛航模式也能即時邊打邊譯，對話文字絕不上傳雲端。\n")
                append("• 外語翻中文時自動經內建 OpenCC 轉為道地台灣繁體用詞，密碼欄自動停用翻譯。")
            }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(2f).toFloat(), 1.0f)
        }
        txTrustCard.addView(txTrustText)
        themeAppliers.add { p ->
            txTrustText.setTextColor(p.appTextPrimary)
            (txTrustCard.background as? GradientDrawable)?.apply {
                setColor(p.candPrimaryBg)
                setStroke(dp(1f), p.appBorder)
            }
        }
        parent.addView(
            txTrustCard,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            },
        )

        translateStatusDetail = TextView(this).apply {
            text = "正在檢查已下載的離線翻譯語言包…"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(2f), 0, dp(6f))
        }
        translateProgressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
        }
        themeAppliers.add { p ->
            translateStatusDetail.setTextColor(p.appTextSecondary)
            translateProgressBar.indeterminateTintList = ColorStateList.valueOf(p.accentBg)
        }
        parent.addView(translateStatusDetail)
        parent.addView(
            translateProgressBar,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(8f)).apply {
                bottomMargin = dp(6f)
            },
        )

        translateQuickBtn = makePrimaryButton("一鍵下載 繁中 ＋ 英文 基礎離線翻譯包 (~60 MB)") {
            confirmAndQueueTranslateDownloads(listOf("zh", "en"))
        }
        parent.addView(translateQuickBtn)

        translateLangListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
        }
        themeAppliers.add { p ->
            (translateLangListContainer.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
        }
        parent.addView(
            translateLangListContainer,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12f)
            },
        )
    }

    private fun addModelStatusRow(
        parent: LinearLayout,
        title: String,
        subtitle: String,
        onClick: (() -> Unit)? = null,
    ): TextView {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(11f), 0, dp(11f))
            if (onClick != null) {
                isClickable = true
                setOnClickListener { onClick() }
            }
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val tView = TextView(this).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val sView = TextView(this).apply {
            text = subtitle
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2f), 0, 0)
        }
        val pill = TextView(this).apply {
            text = "檢查中"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
        }
        themeAppliers.add { p ->
            tView.setTextColor(p.appTextPrimary)
            sView.setTextColor(p.appTextSecondary)
        }
        textCol.addView(tView)
        textCol.addView(sView)
        row.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(pill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        parent.addView(row)
        parent.addView(makeHairline())
        return pill
    }

    private fun styleStatusPill(pill: TextView, ready: Boolean, readyText: String = "就緒", pendingText: String = "未安裝") {
        val p = activePalette
        pill.text = if (ready) readyText else pendingText
        pill.setTextColor(if (ready) p.candPrimaryText else p.warnText)
        (pill.background as? GradientDrawable)?.setColor(if (ready) p.candPrimaryBg else p.warnBg)
    }

    // -------------------------------------------------------------------------
    // Section 7: Live Typing & Password Armor Sandbox
    // -------------------------------------------------------------------------
    private fun buildSandboxSection(parent: LinearLayout) {
        parent.addView(makeSectionTitle("即時試打與密碼框裝甲測試", SettingsIcon.KEYBOARD))

        val normalInput = EditText(this).apply {
            hint = "試打：首碼簡拼 (ㄋㄕㄅㄕ)、中英混打 (meetign)、長按空白鍵四向觸控板移游標"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
        }
        sandboxNormalInput = normalInput
        val passwordInput = EditText(this).apply {
            hint = "密碼框測試（自動顯示 1–0 數字列、裝甲徽章、停學詞與禁語音）"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
        }

        themeAppliers.add { p ->
            normalInput.setTextColor(p.appTextPrimary)
            normalInput.setHintTextColor(p.appTextSecondary)
            (normalInput.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
            passwordInput.setTextColor(p.appTextPrimary)
            passwordInput.setHintTextColor(p.warnText)
            (passwordInput.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.warnText)
            }
        }

        parent.addView(
            normalInput,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            },
        )
        parent.addView(
            passwordInput,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(18f)
            },
        )
    }

    // -------------------------------------------------------------------------
    // Section 8: Collapsible Advanced / Developer Diagnostics (collapsed by default)
    // -------------------------------------------------------------------------
    private fun buildDeveloperDiagnosticsSection(parent: LinearLayout, isDebuggable: Boolean) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            background = GradientDrawable().apply { cornerRadius = dp(14f).toFloat() }
        }

        val wrenchIcon = SettingsIconDrawable(SettingsIcon.WRENCH, dp(16f), activePalette.appTextSecondary, strokePx)
        val chevronRight = SettingsIconDrawable(SettingsIcon.CHEVRON_RIGHT, dp(16f), activePalette.appTextSecondary, strokePx)
        val chevronDown = SettingsIconDrawable(SettingsIcon.CHEVRON_DOWN, dp(16f), activePalette.appTextSecondary, strokePx)

        val headerTitle = TextView(this).apply {
            text = "進階 / 開發者診斷"
            setCompoundDrawables(wrenchIcon, null, null, null)
            compoundDrawablePadding = dp(8f)
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
        }
        devChevronView = ImageView(this).apply {
            setImageDrawable(chevronRight)
            scaleType = ImageView.ScaleType.CENTER
        }
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener {
                devExpanded = !devExpanded
                devBodyContainer.visibility = if (devExpanded) View.VISIBLE else View.GONE
                devChevronView.setImageDrawable(if (devExpanded) chevronDown else chevronRight)
            }
            addView(headerTitle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(devChevronView, LinearLayout.LayoutParams(dp(24f), dp(24f)))
        }

        devBodyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(10f), 0, 0)
        }

        val airgapNote = TextView(this).apply {
            text = "鍵盤核心 (:ime)：實體 0 網路庫／0 網路符號（獨立進程隔離，零個資遙測）"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, 0, 0, dp(8f))
        }
        devBodyContainer.addView(airgapNote)

        if (isDebuggable) {
            devBodyContainer.addView(makeSecondaryButton("複製離線 Whisper 模型 adb 推入指令（開發版）", null) {
                val cmd = "powershell -File scripts/push_whisper_model.ps1"
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("adb_cmd", cmd))
                Toast.makeText(this, "已複製：$cmd", Toast.LENGTH_SHORT).show()
            })
        }

        addHairlineSwitchRow(
            devBodyContainer,
            "Debug 即時效能監測列",
            "於鍵盤最上方即時顯示 RAM 與 CPU 佔用（僅數字，零打字紀錄）",
            prefs.debugPerfHudEnabled,
        ) { on -> updatePrefs(prefs.copy(debugPerfHudEnabled = on)) }

        metricsView = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.MONOSPACE
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
        }
        devBodyContainer.addView(
            metricsView,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8f)
            },
        )

        themeAppliers.add { p ->
            (container.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
            wrenchIcon.setIconColor(p.appTextSecondary)
            chevronRight.setIconColor(p.appTextSecondary)
            chevronDown.setIconColor(p.appTextSecondary)
            headerTitle.setTextColor(p.appTextSecondary)
            airgapNote.setTextColor(p.appTextSecondary)
            metricsView.setTextColor(p.appTextPrimary)
            (metricsView.background as? GradientDrawable)?.apply {
                setColor(p.appBg)
                setStroke(dp(1f), p.appBorder)
            }
        }

        container.addView(headerRow)
        container.addView(devBodyContainer)
        parent.addView(container)
    }

    // -------------------------------------------------------------------------
    // Live Theme Application
    // -------------------------------------------------------------------------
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

        for (applier in themeAppliers) {
            applier(palette)
        }
        if (::previewOverlay.isInitialized) {
            previewOverlay.updatePreview(prefs, palette)
        }
        if (::flickPreviewCanvas.isInitialized) {
            flickPreviewCanvas.updateState(prefs, palette)
        }
        refreshTabBarStyles()
        updateHandwritingStatusUi(hwModelDownloaded, errorMsg = null)
        refreshResizeEditorMode()
        if (::categoryPillsRow.isInitialized) {
            rebuildCategoryPills()
            rebuildThemeGrid()
        }
        renderCandPreview(prefs.candidateFontSp)
        refreshChecklistStatusText()
        refreshEmailHistoryList()
        refreshPinnedClipsList()
        refreshTranslateLangList()
    }

    // -------------------------------------------------------------------------
    // Lifecycle, IPC & Status Refresh
    // -------------------------------------------------------------------------
    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        maybeScrollToTargetSection(intent)
    }

    private fun maybeScrollToTargetSection(intent: Intent?) {
        val scrollVoice = intent?.getBooleanExtra(EXTRA_SCROLL_TO_VOICE, false) == true
        val scrollHw = intent?.getBooleanExtra(EXTRA_SCROLL_TO_HANDWRITING, false) == true
        val scrollTx = intent?.getBooleanExtra(EXTRA_SCROLL_TO_TRANSLATE, false) == true
        val scrollClip = intent?.getBooleanExtra(EXTRA_SCROLL_TO_CLIPBOARD, false) == true
        if (scrollVoice || scrollHw || scrollTx || scrollClip) {
            selectSettingsTab(0)
            if (scrollVoice || scrollHw || scrollTx) {
                categoryExpanders["offline_ai"]?.invoke(true)
            } else if (scrollClip) {
                categoryExpanders["gestures"]?.invoke(true)
            }
            mainScrollView.post {
                val target = when {
                    scrollVoice && ::voiceSectionView.isInitialized -> voiceSectionView
                    scrollHw && ::hwSectionView.isInitialized -> hwSectionView
                    scrollTx && ::translateSectionView.isInitialized -> translateSectionView
                    scrollClip && ::clipboardSectionView.isInitialized -> clipboardSectionView
                    else -> null
                }
                if (target != null) {
                    val y = computeOffsetYInRoot(target)
                    mainScrollView.smoothScrollTo(0, (y - dp(12f)).coerceAtLeast(0))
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

    private fun buildCategoryQuickControls(parent: LinearLayout) {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2f), dp(2f), dp(2f), dp(8f))
        }
        val hintTv = TextView(this).apply {
            text = "設定類別（點擊標題可各自展開／收合）"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        val expandAllBtn = TextView(this).apply {
            text = "全部展開"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            setOnClickListener { categoryExpanders.values.forEach { it(true) } }
        }
        val collapseAllBtn = TextView(this).apply {
            text = "全部收合"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            setOnClickListener { categoryExpanders.values.forEach { it(false) } }
        }
        themeAppliers.add { p ->
            hintTv.setTextColor(p.appTextSecondary)
            for (btn in listOf(expandAllBtn, collapseAllBtn)) {
                btn.setTextColor(p.appTextPrimary)
                (btn.background as? GradientDrawable)?.apply {
                    setColor(p.appSurface)
                    setStroke(dp(1f), p.appBorder)
                }
            }
        }
        bar.addView(hintTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(
            expandAllBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(6f)
            },
        )
        bar.addView(collapseAllBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        parent.addView(bar)
    }

    private fun addCollapsibleCategory(
        parent: LinearLayout,
        id: String,
        icon: SettingsIcon,
        title: String,
        subtitle: String,
        defaultExpanded: Boolean,
        sponsorAccent: Boolean = false,
        onExpand: (() -> Unit)? = null,
        buildBody: (LinearLayout) -> Unit,
    ) {
        var expanded = defaultExpanded
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { cornerRadius = dp(16f).toFloat() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(10f) }
        }

        val catIcon = SettingsIconDrawable(icon, dp(18f), activePalette.accentBg, strokePx)
        val chevRight = SettingsIconDrawable(SettingsIcon.CHEVRON_RIGHT, dp(16f), activePalette.appTextSecondary, strokePx)
        val chevDown = SettingsIconDrawable(SettingsIcon.CHEVRON_DOWN, dp(16f), activePalette.accentBg, strokePx)

        val iconView = ImageView(this).apply {
            setImageDrawable(catIcon)
            scaleType = ImageView.ScaleType.CENTER
        }
        val titleTv = TextView(this).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val subTv = TextView(this).apply {
            text = subtitle
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2f), 0, 0)
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10f), 0, dp(8f), 0)
            addView(titleTv)
            addView(subTv)
        }
        val chevView = ImageView(this).apply {
            setImageDrawable(if (expanded) chevDown else chevRight)
            scaleType = ImageView.ScaleType.CENTER
        }

        val divider = View(this).apply {
            visibility = if (expanded) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1f))
        }
        val bodyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(4f), dp(14f), dp(12f))
            visibility = if (expanded) View.VISIBLE else View.GONE
        }

        fun setExpanded(open: Boolean) {
            expanded = open
            bodyContainer.visibility = if (open) View.VISIBLE else View.GONE
            divider.visibility = if (open) View.VISIBLE else View.GONE
            chevView.setImageDrawable(if (open) chevDown else chevRight)
            if (open) onExpand?.invoke()
        }
        categoryExpanders[id] = ::setExpanded

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), dp(13f), dp(14f), dp(13f))
            isClickable = true
            setOnClickListener { setExpanded(!expanded) }
            addView(iconView, LinearLayout.LayoutParams(dp(24f), dp(24f)))
            addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(chevView, LinearLayout.LayoutParams(dp(22f), dp(22f)))
        }

        buildBody(bodyContainer)

        card.addView(headerRow)
        card.addView(divider)
        card.addView(bodyContainer)

        themeAppliers.add { p ->
            if (sponsorAccent) {
                val s = SupportAndSponsorSection.styleFor(p)
                (card.background as? GradientDrawable)?.apply {
                    setColor(s.cardBg)
                    setStroke(dp(1.5f), s.cardBorder)
                }
                catIcon.setIconColor(s.priceText)
                chevRight.setIconColor(s.titleText)
                chevDown.setIconColor(s.priceText)
                titleTv.setTextColor(s.titleText)
                subTv.setTextColor(s.bodyText)
                divider.setBackgroundColor(s.cardBorder)
            } else {
                (card.background as? GradientDrawable)?.apply {
                    setColor(p.appSurface)
                    setStroke(dp(1f), p.appBorder)
                }
                catIcon.setIconColor(p.accentBg)
                chevRight.setIconColor(p.appTextSecondary)
                chevDown.setIconColor(p.accentBg)
                titleTv.setTextColor(p.appTextPrimary)
                subTv.setTextColor(p.appTextSecondary)
                divider.setBackgroundColor(p.appBorder)
            }
        }

        parent.addView(card)
    }

    private fun bindTranslateService() {
        if (txService != null || txBound) return
        val intent = Intent().setClassName(packageName, "com.keyboardwander.offlineai.OfflineTranslateService")
        txBound = runCatching {
            bindService(intent, txConn, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
    }

    private fun queueTranslateLanguageDownloads(codes: List<String>) {
        val needed = codes.filter { it !in txDownloadedLangs && it !in txDownloadingLangs }
        if (needed.isEmpty()) {
            Toast.makeText(this, "所選語言包均已就緒，可直接離線翻譯！", Toast.LENGTH_SHORT).show()
            return
        }
        needed.forEach {
            if (!pendingTxDownloadQueue.contains(it)) pendingTxDownloadQueue.addLast(it)
        }
        bindTranslateService()
        pumpPendingTranslateDownloads()
    }

    private fun pumpPendingTranslateDownloads() {
        val svc = txService ?: return
        if (txDownloadingLangs.isNotEmpty()) return
        val next = pendingTxDownloadQueue.removeFirstOrNull() ?: return
        txDownloadingLangs.add(next)
        if (::translateStatusDetail.isInitialized) {
            translateStatusDetail.text = "正在下載離線翻譯語言包：${TranslateLanguageCatalog.displayName(next)} (~30 MB)…"
            translateStatusDetail.setTextColor(activePalette.accentBg)
        }
        refreshTranslateLangList()
        runCatching { svc.downloadLanguage(next, txCallback) }.onFailure { e ->
            txDownloadingLangs.remove(next)
            Toast.makeText(this, "呼叫下載失敗：${e.message}", Toast.LENGTH_LONG).show()
            refreshTranslateLangList()
        }
    }

    private fun refreshTranslateLangList() {
        if (!::translateLangListContainer.isInitialized) return
        translateLangListContainer.removeAllViews()
        val p = activePalette
        if (::translateProgressBar.isInitialized) {
            translateProgressBar.visibility = if (txDownloadingLangs.isNotEmpty()) View.VISIBLE else View.GONE
        }
        if (::translateQuickBtn.isInitialized) {
            val baseReady = ("zh" in txDownloadedLangs && "en" in txDownloadedLangs)
            translateQuickBtn.visibility = if (baseReady) View.GONE else View.VISIBLE
            translateQuickBtn.isEnabled = txDownloadingLangs.isEmpty()
            translateQuickBtn.alpha = if (txDownloadingLangs.isEmpty()) 1.0f else 0.55f
        }
        if (::translateStatusDetail.isInitialized && txDownloadingLangs.isEmpty()) {
            translateStatusDetail.text = if (txDownloadedLangs.isEmpty()) {
                "尚未下載任何離線翻譯語言包（點上方一鍵下載「繁中＋英文」即可開始體驗）。"
            } else {
                val names = txDownloadedLangs.joinToString("、") { TranslateLanguageCatalog.shortName(it) }
                "已就緒離線語言（${txDownloadedLangs.size} 種）：$names"
            }
            translateStatusDetail.setTextColor(
                if (txDownloadedLangs.isNotEmpty()) p.candPrimaryText else p.appTextSecondary
            )
        }
        for (lang in TranslateLanguageCatalog.SUPPORTED) {
            val isReady = lang.code in txDownloadedLangs
            val isBusy = lang.code in txDownloadingLangs
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2f), dp(7f), dp(2f), dp(7f))
            }
            val titleTv = TextView(this).apply {
                text = "${lang.displayName}  (~${lang.approxMb} MB)" + if (isReady) "  · 已下載" else ""
                setTextColor(p.appTextPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = if (isReady) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
            val btn = TextView(this).apply {
                text = when {
                    isBusy -> "下載中…"
                    isReady -> "刪除檔案"
                    else -> "下載"
                }
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(11f), dp(5f), dp(11f), dp(5f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(8f).toFloat()
                    setColor(
                        when {
                            isBusy -> p.fnKeyBg
                            isReady -> p.warnBg
                            else -> p.accentBg
                        }
                    )
                }
                setTextColor(
                    when {
                        isBusy -> p.appTextSecondary
                        isReady -> p.warnText
                        else -> p.accentText
                    }
                )
                isEnabled = !isBusy
                setOnClickListener {
                    if (isReady) {
                        AlertDialog.Builder(this@SettingsActivity)
                            .setTitle("刪除離線翻譯語言包？")
                            .setMessage(
                                "即將刪除「${lang.displayName}」（約 ${lang.approxMb} MB）。\n\n" +
                                    "刪除後將釋放約 ${lang.approxMb} MB 儲存空間，但該語言將暫時無法進行離線翻譯，日後需要時可隨時重新下載。\n\n確定要刪除嗎？"
                            )
                            .setPositiveButton("確定刪除") { _, _ ->
                                bindTranslateService()
                                runCatching { txService?.deleteLanguage(lang.code, txCallback) }
                            }
                            .setNegativeButton("取消", null)
                            .show()
                    } else {
                        confirmAndQueueTranslateDownloads(listOf(lang.code))
                    }
                }
            }
            row.addView(titleTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            translateLangListContainer.addView(row)
        }
    }

    private fun refreshPinnedClipsList() {
        if (!::pinnedClipsContainer.isInitialized) return
        pinnedClipsContainer.removeAllViews()
        val p = activePalette
        val items = PinnedClipboardStore.loadPinned(this)
        if (items.isEmpty()) {
            val emptyTv = TextView(this).apply {
                text = "尚無已釘選片語。可於上方新增，或在鍵盤剪貼簿面板中點擊卡片右上角釘選圖示（以 KeyStore AES-256-GCM 加密）。"
                setTextColor(p.appTextSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            }
            pinnedClipsContainer.addView(emptyTv)
            return
        }
        items.forEachIndexed { idx, entry ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2f), dp(6f), dp(2f), dp(6f))
            }
            val tv = TextView(this).apply {
                text = "${idx + 1}. ${entry.replace('\n', ' ')}"
                maxLines = 2
                setTextColor(p.appTextPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            }
            val delBtn = TextView(this).apply {
                text = "刪除"
                gravity = Gravity.CENTER
                setTextColor(p.warnText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
                background = GradientDrawable().apply {
                    setColor(p.warnBg)
                    cornerRadius = dp(8f).toFloat()
                }
                setOnClickListener {
                    PinnedClipboardStore.unpinItem(this@SettingsActivity, entry)
                    refreshPinnedClipsList()
                }
            }
            row.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(delBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            pinnedClipsContainer.addView(row)
        }
    }

    private fun bindHandwritingService() {
        if (hwService != null || hwBound) return
        val intent = Intent().setClassName(packageName, "com.keyboardwander.offlineai.OfflineHandwritingService")
        hwBound = runCatching {
            bindService(intent, hwConn, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
    }

    override fun onDestroy() {
        VoiceModelDownloader.clearListener(voiceDownloadCallback)
        saveExecutor.shutdown()
        zeroPiiSection?.shutdown()
        if (hwBound) {
            runCatching { unbindService(hwConn) }
            hwBound = false
            hwService = null
        }
        if (txBound) {
            runCatching { unbindService(txConn) }
            txBound = false
            txService = null
        }
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        prefs = KeyboardWanderPrefs.load(this)
        val resolved = ThemeCatalog.resolve(prefs.themeId, isSystemDarkMode())
        applyThemeToActivity(resolved)
        if (VoiceModelDownloader.isDownloading()) {
            VoiceModelDownloader.setListener(voiceDownloadCallback)
        }
        refreshChecklist()
        refreshEmailHistoryList()
        refreshPinnedClipsList()
        if (::vaultSection.isInitialized) vaultSection.refresh()
        runCatching { txService?.listDownloadedModels(txCallback) }
    }

    @Deprecated("Deprecated in Activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (::vaultSection.isInitialized) {
            vaultSection.handleActivityResult(requestCode, resultCode, data)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1002) {
            val pending = pendingBgDownloadStart
            pendingBgDownloadStart = null
            val notifyGranted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
            pending?.invoke(notifyGranted)
            return
        }
        refreshChecklist()
    }

    private fun updatePrefs(newPrefs: KeyboardWanderPrefs, persistNow: Boolean = true) {
        prefs = newPrefs
        if (::previewOverlay.isInitialized) {
            previewOverlay.updatePreview(newPrefs, activePalette)
        }
        if (::flickPreviewCanvas.isInitialized) {
            flickPreviewCanvas.updateState(newPrefs, activePalette)
        }
        refreshInputModeCarousel?.invoke()
        refreshPinyinSettingsVisibility?.invoke()
        refreshFlickSlotLabels()
        if (persistNow) {
            val snap = newPrefs
            saveExecutor.execute { KeyboardWanderPrefs.save(this@SettingsActivity, snap) }
        }
    }

    private fun refreshPreviewOverlayVisibility() {
        if (!::previewOverlay.isInitialized) return
        previewOverlay.visibility = if (previewOverlayEnabled && !imeVisibleNow) View.VISIBLE else View.GONE
    }

    private fun refreshChecklist() {
        refreshChecklistStatusText()
        checkHandwritingModelStatus()
        if (::metricsView.isInitialized) {
            val m = KeyboardWanderPrefs.readImeMetricsSnapshot(this)
            metricsView.text = if (m == "{}") "尚未收起鍵盤，請於上方試打區輸入並收起鍵盤後更新效能指標。" else m
        }
    }

    private fun refreshChecklistStatusText() {
        if (!::wizardCard.isInitialized) return
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        val enabled = imm.enabledInputMethodList.any { it.packageName == packageName }
        val defaultIme = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        val selected = defaultIme?.startsWith("$packageName/") == true
        val micOk = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        wizardStep1Ok = enabled
        wizardStep2Ok = selected
        wizardStep3Ok = micOk

        val doneCount = listOf(enabled, selected, micOk).count { it }
        wizardProgressPill.text = "進度 $doneCount/3"
        step1Sub.text = if (enabled) "已在系統輸入法清單開啟" else "點擊前往系統設定開啟 鍵盤漫遊"
        step2Sub.text = if (selected) "已設為目前預設輸入法" else "點擊彈出系統輸入法選單切換"
        step3Sub.text = if (micOk) "已授權麥克風（純離線本機辨識）" else "點擊授予麥克風權限（全程不上傳）"
        wizardCtaBtn.text = when {
            !enabled -> "1. 立即啟用 鍵盤漫遊 輸入法"
            !selected -> "2. 立即切換為預設鍵盤"
            !micOk -> "3. 授予離線語音麥克風權限"
            else -> "收合精靈"
        }
        styleWizardStepCircles(activePalette)
        updateWizardVisibility()

        val whisperReady = OfflineModelRegistry.isWhisperReady(this)
        val zipReady = OfflineModelRegistry.isZipformerReady(this)
        if (::whisperStatusPill.isInitialized) {
            styleStatusPill(whisperStatusPill, whisperReady, "已驗證就緒", "未下載")
        }
        if (::zipformerStatusPill.isInitialized) {
            styleStatusPill(zipformerStatusPill, zipReady, "已驗證就緒", "未下載")
        }
        if (::hwStatusPill.isInitialized) {
            styleStatusPill(hwStatusPill, hwModelDownloaded, "就緒", "未下載")
        }
        refreshVoicePackActionButtons(whisperReady, zipReady)
    }

    private fun refreshVoicePackActionButtons(whisperReady: Boolean, zipReady: Boolean) {
        val activePack = VoiceModelDownloader.activeDownloadPack()
        val busy = (activePack != null)
        val p = activePalette
        if (::whisperActionBtn.isInitialized) {
            whisperActionBtn.isEnabled = !busy
            whisperActionBtn.alpha = if (busy) 0.55f else 1.0f
            whisperActionBtn.text = when {
                activePack == VoiceModelDownloader.Pack.WHISPER_BASE_INT8 -> "正在 HTTPS 下載並校驗 Whisper-base…"
                whisperReady -> "刪除 Whisper-base 已下載檔案 (~153 MB)"
                else -> "安全下載 Whisper-base int8 語音包 (~153 MB)"
            }
            whisperActionBtn.setTextColor(if (whisperReady && !busy) p.warnText else p.accentText)
            (whisperActionBtn.background as? GradientDrawable)?.apply {
                setColor(if (whisperReady && !busy) p.warnBg else p.accentBg)
                setStroke(if (whisperReady && !busy) dp(1f) else 0, p.warnText)
            }
        }
        if (::zipformerActionBtn.isInitialized) {
            zipformerActionBtn.isEnabled = !busy
            zipformerActionBtn.alpha = if (busy) 0.55f else 1.0f
            zipformerActionBtn.text = when {
                activePack == VoiceModelDownloader.Pack.ZIPFORMER_SMALL_ZH_EN -> "正在 HTTPS 下載並校驗 Zipformer-small…"
                zipReady -> "刪除 Zipformer-small 已下載檔案 (~190 MB)"
                else -> "安全下載 Zipformer-small 流式語音包 (~190 MB)"
            }
            zipformerActionBtn.setTextColor(if (zipReady && !busy) p.warnText else p.appTextPrimary)
            (zipformerActionBtn.background as? GradientDrawable)?.apply {
                setColor(if (zipReady && !busy) p.warnBg else p.appSurface)
                setStroke(dp(1f), if (zipReady && !busy) p.warnText else p.appBorder)
            }
        }
        if (::voiceCancelBtn.isInitialized) {
            voiceCancelBtn.visibility = if (busy) View.VISIBLE else View.GONE
        }
        if (::voiceProgressBar.isInitialized) {
            voiceProgressBar.visibility = if (busy) View.VISIBLE else View.GONE
        }
        if (::voiceDownloadStatusTv.isInitialized) {
            if (busy) {
                val snap = VoiceModelDownloader.currentProgress()
                if (snap != null) {
                    renderVoiceDownloadProgress(snap.downloadedBytes, snap.totalBytes, snap.statusLine)
                } else {
                    voiceDownloadStatusTv.text = "正在建立 HTTPS 加密連線…"
                    voiceDownloadStatusTv.setTextColor(activePalette.accentBg)
                }
            } else {
                val err = lastVoiceErrorMsg
                if (!err.isNullOrEmpty()) {
                    voiceDownloadStatusTv.text = "下載中止：$err（點擊按鈕即可自動續傳重試）"
                    voiceDownloadStatusTv.setTextColor(activePalette.warnText)
                } else {
                    voiceDownloadStatusTv.text = when {
                        prefs.voiceEngineMode == KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM ->
                            SystemVoiceImeHelper.describeAvailability(this)
                        whisperReady && zipReady -> "兩款離線語音包均已通過 SHA-512 驗證，飛航模式也能隨時離線語音輸入。"
                        whisperReady || zipReady -> "離線語音包已就緒！在鍵盤長壓逗號鍵即可開始 100% 離線語音輸入。"
                        else -> "預設採用完全離線語音；未下載離線語音包前將禁止本機錄音，亦可自主依需求開啟系統／Google 語音服務。"
                    }
                    voiceDownloadStatusTv.setTextColor(activePalette.appTextSecondary)
                }
            }
        }
    }

    private fun renderVoiceDownloadProgress(downloadedBytes: Long, totalBytes: Long, statusLine: String) {
        val pct = if (totalBytes > 0L) ((downloadedBytes * 1000L) / totalBytes).toInt().coerceIn(0, 1000) else 0
        if (::voiceProgressBar.isInitialized) {
            voiceProgressBar.visibility = View.VISIBLE
            voiceProgressBar.progress = pct
        }
        if (::voiceDownloadStatusTv.isInitialized) {
            val doneMb = downloadedBytes / (1024.0 * 1024.0)
            val totMb = totalBytes / (1024.0 * 1024.0)
            voiceDownloadStatusTv.text = "%s (%.1f / %.1f MB · %d%%)".format(
                statusLine,
                doneMb,
                totMb,
                pct / 10,
            )
            voiceDownloadStatusTv.setTextColor(activePalette.accentBg)
        }
    }

    private val voiceDownloadCallback = object : VoiceModelDownloader.Callback {
        override fun onProgress(
            pack: VoiceModelDownloader.Pack,
            downloadedBytes: Long,
            totalBytes: Long,
            statusLine: String,
        ) {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                renderVoiceDownloadProgress(downloadedBytes, totalBytes, statusLine)
            }
        }

        override fun onSuccess(pack: VoiceModelDownloader.Pack) {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                // Auto-select the newly downloaded engine if the previously selected engine isn't ready
                if (!OfflineModelRegistry.isEngineReady(this@SettingsActivity, prefs.voiceEngineMode)) {
                    val newMode = if (pack == VoiceModelDownloader.Pack.ZIPFORMER_SMALL_ZH_EN) {
                        KeyboardWanderPrefs.VOICE_ZIPFORMER
                    } else {
                        KeyboardWanderPrefs.VOICE_WHISPER
                    }
                    updatePrefs(prefs.copy(voiceEngineMode = newMode), persistNow = true)
                }
                voiceProgressBar.visibility = View.GONE
                voiceCancelBtn.visibility = View.GONE
                voiceDownloadStatusTv.setTextColor(activePalette.candPrimaryText)
                Toast.makeText(
                    this@SettingsActivity,
                    "${pack.displayName} 下載並通過 SHA-512 驗證完成！已可離線語音輸入",
                    Toast.LENGTH_LONG,
                ).show()
                refreshChecklistStatusText()
            }
        }

        override fun onCancelled(pack: VoiceModelDownloader.Pack) {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                voiceProgressBar.visibility = View.GONE
                voiceCancelBtn.visibility = View.GONE
                voiceDownloadStatusTv.text = "已取消下載並清除所有暫存檔案。"
                voiceDownloadStatusTv.setTextColor(activePalette.appTextSecondary)
                refreshChecklistStatusText()
            }
        }

        override fun onError(pack: VoiceModelDownloader.Pack, message: String) {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                lastVoiceErrorMsg = message
                voiceProgressBar.visibility = View.GONE
                voiceCancelBtn.visibility = View.GONE
                Toast.makeText(this@SettingsActivity, "語音包下載失敗：$message", Toast.LENGTH_LONG).show()
                refreshChecklistStatusText()
            }
        }
    }

    private fun confirmBackgroundDownloadAndStart(
        packSummary: String,
        detailNotes: String,
        startAction: (allowBackground: Boolean) -> Unit,
    ) {
        AlertDialog.Builder(this)
            .setTitle("是否允許背景下載？")
            .setMessage(
                "$packSummary\n\n$detailNotes\n\n" +
                    "• 允許背景下載：切回聊天或其他 App 時仍繼續背景下載，並於通知欄顯示即時進度。\n" +
                    "• 僅在前景下載：不跳通知權限請求，留在目前設定頁面完成下載。",
            )
            .setPositiveButton("允許背景下載並開始") { _, _ ->
                if (
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    pendingBgDownloadStart = startAction
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1002)
                } else {
                    startAction(true)
                }
            }
            .setNeutralButton("僅在前景下載") { _, _ ->
                startAction(false)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmAndQueueTranslateDownloads(codes: List<String>) {
        val needed = codes.filter { it !in txDownloadedLangs && it !in txDownloadingLangs }
        if (needed.isEmpty()) {
            Toast.makeText(this, "所選語言包均已就緒，可直接離線翻譯！", Toast.LENGTH_SHORT).show()
            return
        }
        val names = needed.joinToString("＋") { TranslateLanguageCatalog.shortName(it) }
        val approxMb = needed.size * 30
        confirmBackgroundDownloadAndStart(
            packSummary = "即將下載離線翻譯語言包：$names（約 $approxMb MB）",
            detailNotes = "來源為 Google ML Kit On-Device Translation（本 App 已移除 Clearcut 遙測），下載後飛航模式即可離線翻譯。",
        ) { _ ->
            queueTranslateLanguageDownloads(needed)
        }
    }

    private fun handleVoicePackAction(pack: VoiceModelDownloader.Pack) {
        if (VoiceModelDownloader.isDownloading()) {
            Toast.makeText(this, "目前已有語音包正在下載中，請稍候或先取消", Toast.LENGTH_SHORT).show()
            return
        }
        val alreadyReady = when (pack) {
            VoiceModelDownloader.Pack.WHISPER_BASE_INT8 -> OfflineModelRegistry.isWhisperReady(this)
            VoiceModelDownloader.Pack.ZIPFORMER_SMALL_ZH_EN -> OfflineModelRegistry.isZipformerReady(this)
        }
        if (alreadyReady) {
            val sizeMb = (pack.totalBytes / (1024.0 * 1024.0)).toInt()
            AlertDialog.Builder(this)
                .setTitle("刪除離線語音包檔案？")
                .setMessage(
                    "即將刪除「${pack.displayName}」（約 $sizeMb MB）。\n\n" +
                        "刪除後將釋放約 $sizeMb MB 儲存空間；若本機已無其他離線語音包，鍵盤將鎖定本機錄音直到重新下載（或自主切換至系統／Google 語音服務）。\n\n確定要刪除嗎？"
                )
                .setPositiveButton("確定刪除") { _, _ ->
                    VoiceModelDownloader.deletePack(this, pack)
                    Toast.makeText(this, "已刪除 ${pack.displayName} 檔案", Toast.LENGTH_SHORT).show()
                    refreshChecklistStatusText()
                }
                .setNegativeButton("取消", null)
                .show()
            return
        }

        val sizeMb = pack.totalBytes / (1024.0 * 1024.0)
        confirmBackgroundDownloadAndStart(
            packSummary = "即將下載：${pack.displayName}（約 %.0f MB，${pack.licenseLabel}）".format(sizeMb),
            detailNotes = "• 來源：HuggingFace k2-fsa / sherpa-onnx 官方開源庫\n" +
                "• 驗證：HTTPS ＋ 強制 512-bit SHA-512 完整性雜湊校驗（建議於 Wi-Fi 環境）",
        ) { allowBackground ->
            startVoicePackDownload(pack, allowBackground)
        }
    }

    private fun startVoicePackDownload(pack: VoiceModelDownloader.Pack, notifyBackgroundProgress: Boolean) {
        lastVoiceErrorMsg = null
        voiceProgressBar.progress = 0
        voiceProgressBar.visibility = View.VISIBLE
        voiceCancelBtn.visibility = View.VISIBLE
        voiceDownloadStatusTv.text = "正在建立 HTTPS 加密連線…"
        voiceDownloadStatusTv.setTextColor(activePalette.accentBg)

        val started = VoiceModelDownloader.startDownload(
            context = this,
            pack = pack,
            notifyBackgroundProgress = notifyBackgroundProgress,
            callback = voiceDownloadCallback,
        )
        if (started) {
            refreshChecklistStatusText()
        }
    }

    private fun updateHandwritingStatusUi(downloaded: Boolean, errorMsg: String?) {
        val p = activePalette
        if (::hwStatusPill.isInitialized) {
            styleStatusPill(hwStatusPill, downloaded, "已下載", if (errorMsg != null) "失敗" else "未下載")
        }
        if (::hwProgressBar.isInitialized) {
            hwProgressBar.visibility = if (hwDownloadInFlight) View.VISIBLE else View.GONE
        }
        if (::hwActionBtn.isInitialized) {
            hwActionBtn.isEnabled = !hwDownloadInFlight
            hwActionBtn.alpha = if (hwDownloadInFlight) 0.55f else 1.0f
            hwActionBtn.text = when {
                hwDownloadInFlight -> "正在下載離線繁體手寫模型 (~18 MB)…"
                downloaded -> "刪除離線手寫模型檔案 (~18 MB)"
                else -> "下載離線繁體手寫模型 (~18 MB)"
            }
            hwActionBtn.setTextColor(if (downloaded && !hwDownloadInFlight) p.warnText else p.accentText)
            (hwActionBtn.background as? GradientDrawable)?.apply {
                setColor(if (downloaded && !hwDownloadInFlight) p.warnBg else p.accentBg)
                setStroke(if (downloaded && !hwDownloadInFlight) dp(1f) else 0, p.warnText)
            }
        }
        if (::hwStatusDetail.isInitialized) {
            hwStatusDetail.text = when {
                errorMsg != null -> "下載失敗：$errorMsg（再點一次重試）"
                hwDownloadInFlight -> "正在下載繁體中文離線手寫模型 (~18 MB)…"
                downloaded -> "繁體中文草書手寫模型 (zh-Hant-TW) 已就緒，飛航模式也能 100% 離線手寫。"
                else -> "尚未下載繁體中文手寫模型（約 18 MB，僅需於設定頁下載一次即可永久離線）。"
            }
            hwStatusDetail.setTextColor(
                when {
                    errorMsg != null -> p.warnText
                    hwDownloadInFlight -> p.accentBg
                    downloaded -> p.candPrimaryText
                    else -> p.appTextSecondary
                }
            )
        }
    }

    private fun handleHandwritingPackAction() {
        if (hwDownloadInFlight) {
            Toast.makeText(this, "正在下載中，請稍候…", Toast.LENGTH_SHORT).show()
            return
        }
        if (hwModelDownloaded) {
            AlertDialog.Builder(this)
                .setTitle("刪除離線手寫模型檔案？")
                .setMessage(
                    "即將刪除繁體中文離線草書手寫模型（zh-Hant-TW，約 18 MB）。\n\n" +
                        "刪除後將釋放約 18 MB 儲存空間，但鍵盤將暫時無法使用離線手寫與全螢幕手寫，日後需重新下載。\n\n確定要刪除嗎？"
                )
                .setPositiveButton("確定刪除") { _, _ ->
                    deleteHandwritingModel()
                }
                .setNegativeButton("取消", null)
                .show()
        } else {
            confirmBackgroundDownloadAndStart(
                packSummary = "即將下載：繁體中文離線草書手寫模型 (zh-Hant-TW，約 18 MB)",
                detailNotes = "來源為 Google ML Kit Digital Ink（本 App 已移除 Clearcut 遙測），下載完成後飛航模式即可離線手寫。",
            ) { _ ->
                downloadHandwritingModel()
            }
        }
    }

    private fun deleteHandwritingModel() {
        val svc = hwService
        if (svc == null) {
            bindHandwritingService()
            Toast.makeText(this, "正在連線服務，請稍後再試", Toast.LENGTH_SHORT).show()
            return
        }
        runCatching { svc.deleteModel(hwCallback) }.onFailure { e ->
            Toast.makeText(this, "刪除手寫模型失敗：${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun checkHandwritingModelStatus() {
        val svc = hwService
        if (svc == null) {
            bindHandwritingService()
            return
        }
        runCatching { svc.checkModelReady(hwCallback) }
    }

    private fun downloadHandwritingModel() {
        if (hwDownloadInFlight) {
            Toast.makeText(this, "正在下載中，請稍候…", Toast.LENGTH_SHORT).show()
            return
        }
        val svc = hwService
        if (svc == null) {
            pendingHwDownloadAfterBind = true
            bindHandwritingService()
            hwDownloadInFlight = true
            updateHandwritingStatusUi(downloaded = false, errorMsg = null)
            hwStatusDetail.text = "正在連線離線 AI 服務並準備下載 (~18 MB)…"
            return
        }
        hwDownloadInFlight = true
        updateHandwritingStatusUi(downloaded = false, errorMsg = null)
        Toast.makeText(this, "開始下載繁體中文離線手寫模型 (~18 MB)…", Toast.LENGTH_SHORT).show()
        runCatching { svc.downloadModel(hwCallback) }.onFailure { e ->
            hwDownloadInFlight = false
            updateHandwritingStatusUi(false, e.message ?: "呼叫失敗")
        }
    }

    private fun refreshEmailHistoryList() {
        if (!::emailListContainer.isInitialized) return
        emailListContainer.removeAllViews()
        val p = activePalette
        val entries = EmailHistoryStore.loadEntries(this)
        if (entries.isEmpty()) {
            val emptyTv = TextView(this).apply {
                text = "目前尚無記憶的信箱。在一般輸入框打完完整信箱，或於上方手動新增，即會列於此並優先推薦。"
                setTextColor(p.appTextSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            }
            emailListContainer.addView(emptyTv)
            return
        }
        entries.forEachIndexed { idx, entry ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2f), dp(6f), dp(2f), dp(6f))
            }
            val tv = TextView(this).apply {
                text = "${idx + 1}. $entry"
                setTextColor(p.appTextPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            }
            val delBtn = TextView(this).apply {
                text = "刪除"
                gravity = Gravity.CENTER
                setTextColor(p.warnText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
                background = GradientDrawable().apply {
                    setColor(p.warnBg)
                    cornerRadius = dp(8f).toFloat()
                }
                setOnClickListener {
                    EmailHistoryStore.deleteEntry(this@SettingsActivity, entry)
                    refreshEmailHistoryList()
                }
            }
            row.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(delBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            emailListContainer.addView(row)
        }
    }

    // -------------------------------------------------------------------------
    // Hairline Zen UI Builders (dir-2.html Breeze Mint & Paper style)
    // -------------------------------------------------------------------------
    private fun makeSectionTitle(title: String, icon: SettingsIcon): TextView {
        val drawable = SettingsIconDrawable(icon, dp(16f), activePalette.accentBg, strokePx)
        return TextView(this).apply {
            text = title
            setCompoundDrawables(drawable, null, null, null)
            compoundDrawablePadding = dp(7f)
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(20f), 0, dp(8f))
            themeAppliers.add { p ->
                setTextColor(p.accentBg)
                drawable.setIconColor(p.accentBg)
            }
        }
    }

    private fun makeHairline(): View {
        return View(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1f))
            themeAppliers.add { p -> setBackgroundColor(p.appBorder) }
        }
    }

    private fun addHairlineSwitchRow(
        parent: LinearLayout,
        title: String,
        subtitle: String,
        initial: Boolean,
        onChange: (Boolean) -> Unit,
    ): KeyboardWanderToggleSwitch {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12f), 0, dp(12f))
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, dp(12f), 0)
        }
        val tView = TextView(this).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val sView = TextView(this).apply {
            text = subtitle
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2f), 0, 0)
        }
        val sw = KeyboardWanderToggleSwitch(this).apply {
            isChecked = initial
            setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
        }
        row.setOnClickListener { sw.toggle() }

        themeAppliers.add { p ->
            tView.setTextColor(p.appTextPrimary)
            sView.setTextColor(p.appTextSecondary)
            sw.applyTheme(p)
        }

        textCol.addView(tView)
        textCol.addView(sView)
        row.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(sw, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        parent.addView(row)
        parent.addView(makeHairline())
        return sw
    }

    private fun addHairlineSliderRow(
        parent: LinearLayout,
        label: String,
        minVal: Int,
        maxVal: Int,
        initial: Int,
        unit: String,
        onChange: (Int) -> Unit,
    ) {
        val block = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(11f), 0, dp(10f))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val labelTv = TextView(this).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val valueTv = TextView(this).apply {
            text = "$initial$unit"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8f), dp(2f), dp(8f), dp(2f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
        }
        header.addView(labelTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(valueTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val sb = SeekBar(this).apply {
            max = maxVal - minVal
            progress = (initial - minVal).coerceIn(0, max)
            setPadding(dp(4f), dp(10f), dp(4f), dp(4f))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = minVal + p
                    valueTv.text = "$v$unit"
                    if (fromUser) onChange(v)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {
                    val snap = prefs
                    saveExecutor.execute { KeyboardWanderPrefs.save(this@SettingsActivity, snap) }
                }
            })
        }

        themeAppliers.add { p ->
            labelTv.setTextColor(p.appTextPrimary)
            valueTv.setTextColor(p.candPrimaryText)
            (valueTv.background as? GradientDrawable)?.setColor(p.candPrimaryBg)
            sb.progressTintList = ColorStateList.valueOf(p.accentBg)
            sb.thumbTintList = ColorStateList.valueOf(p.accentBg)
            sb.progressBackgroundTintList = ColorStateList.valueOf(p.appBorder)
        }

        block.addView(header)
        block.addView(sb)
        parent.addView(block)
        parent.addView(makeHairline())
    }

    private fun addThemedRadioGroup(
        parent: LinearLayout,
        horizontal: Boolean,
        options: List<Pair<Int, String>>,
        selectedId: Int,
        onSelected: (Int) -> Unit,
    ) {
        if (horizontal && options.isNotEmpty()) {
            // Equal-width single-line segmented pill control (zero awkward 2-line wrapping on narrow screens)
            var currentSelected = selectedId
            val bar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(3f), dp(3f), dp(3f), dp(3f))
                background = GradientDrawable().apply { cornerRadius = dp(11f).toFloat() }
            }
            val pills = ArrayList<Pair<Int, TextView>>(options.size)

            fun restylePills(p: ImeThemePalette) {
                (bar.background as? GradientDrawable)?.apply {
                    setColor(p.appBg)
                    setStroke(dp(1f), p.appBorder)
                }
                for ((value, tv) in pills) {
                    val active = (value == currentSelected)
                    tv.setTextColor(if (active) p.accentText else p.appTextPrimary)
                    tv.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    (tv.background as? GradientDrawable)?.setColor(if (active) p.accentBg else Color.TRANSPARENT)
                }
            }

            options.forEachIndexed { idx, (value, label) ->
                val pill = TextView(this).apply {
                    text = label
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setPadding(dp(4f), dp(8f), dp(4f), dp(8f))
                    background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
                    setOnClickListener {
                        if (currentSelected != value) {
                            currentSelected = value
                            restylePills(activePalette)
                            onSelected(value)
                        }
                    }
                }
                pills.add(value to pill)
                bar.addView(
                    pill,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx > 0) marginStart = dp(3f)
                    },
                )
            }
            themeAppliers.add { p -> restylePills(p) }
            restylePills(activePalette)
            parent.addView(
                bar,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = dp(4f)
                    bottomMargin = dp(8f)
                },
            )
            parent.addView(makeHairline())
            return
        }

        val group = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
            setPadding(0, dp(6f), 0, dp(8f))
        }
        val baseId = View.generateViewId()
        val idMap = HashMap<Int, Int>()
        options.forEachIndexed { idx, (value, label) ->
            val vid = baseId + idx + 1
            idMap[vid] = value
            val rb = RadioButton(this).apply {
                id = vid
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                isChecked = (value == selectedId)
                setPadding(dp(4f), dp(6f), dp(10f), dp(6f))
            }
            themeAppliers.add { p ->
                rb.setTextColor(p.appTextPrimary)
                val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
                rb.buttonTintList = ColorStateList(states, intArrayOf(p.accentBg, p.appTextSecondary))
            }
            group.addView(rb)
        }
        group.setOnCheckedChangeListener { _, checkedId ->
            idMap[checkedId]?.let(onSelected)
        }
        parent.addView(group)
        parent.addView(makeHairline())
    }

    private fun makePrimaryButton(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.DEFAULT_BOLD
            minimumHeight = dp(46f)
            setPadding(dp(16f), dp(11f), dp(16f), dp(11f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(4f)
                bottomMargin = dp(10f)
            }
            themeAppliers.add { p ->
                setTextColor(p.accentText)
                (background as? GradientDrawable)?.setColor(p.accentBg)
            }
        }
    }

    private fun makeSecondaryButton(label: String, icon: SettingsIcon?, onClick: () -> Unit): TextView {
        val drawable = icon?.let { SettingsIconDrawable(it, dp(15f), activePalette.appTextPrimary, strokePx) }
        return TextView(this).apply {
            text = label
            if (drawable != null) {
                setCompoundDrawables(drawable, null, null, null)
                compoundDrawablePadding = dp(6f)
            }
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            minimumHeight = dp(44f)
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(4f)
                bottomMargin = dp(10f)
            }
            themeAppliers.add { p ->
                setTextColor(p.appTextPrimary)
                drawable?.setIconColor(p.appTextPrimary)
                (background as? GradientDrawable)?.apply {
                    setColor(p.appSurface)
                    setStroke(dp(1f), p.appBorder)
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // 3-Tab Segmented Navigation, 5-Way Flick Customizer & Visual Gesture Guide
    // -------------------------------------------------------------------------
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
        val titles = listOf("一般設定", "十字快捷", "操作教學", "\$ 贊助")
        titles.forEachIndexed { idx, title ->
            val btn = TextView(this).apply {
                text = title
                gravity = Gravity.CENTER
                maxLines = 1
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(5f), dp(8f), dp(5f), dp(8f))
                background = GradientDrawable().apply { cornerRadius = dp(9f).toFloat() }
                setOnClickListener { selectSettingsTab(idx) }
            }
            tabButtons.add(btn)
            val lp = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                if (idx == 3) 0.88f else 1f,
            ).apply {
                if (idx == 3) marginStart = dp(4f)
            }
            bar.addView(btn, lp)
        }
        themeAppliers.add { p ->
            (bar.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
            refreshTabBarStyles()
        }
        parent.addView(bar)
    }

    private fun buildSponsorTab(parent: LinearLayout) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(14f), dp(14f), dp(14f))
            background = GradientDrawable().apply { cornerRadius = dp(16f).toFloat() }
        }
        val titleTv = TextView(this).apply {
            text = "贊助支持 Keyboard-Wander"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val subTv = TextView(this).apply {
            text = "一次性小額贊助 · 零訂閱陷阱 · 鍵盤本體永遠 0 廣告"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            setPadding(0, dp(3f), 0, dp(10f))
        }
        card.addView(titleTv)
        card.addView(subTv)
        SupportAndSponsorSection(
            activity = this,
            themeAppliers = themeAppliers,
        ).buildInto(card)
        themeAppliers.add { p ->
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

    private fun selectSettingsTab(index: Int) {
        selectedTabIndex = index.coerceIn(0, 3)
        if (::tabGeneralContainer.isInitialized) {
            tabGeneralContainer.visibility = if (selectedTabIndex == 0) View.VISIBLE else View.GONE
            tabFlickContainer.visibility = if (selectedTabIndex == 1) View.VISIBLE else View.GONE
            tabGuideContainer.visibility = if (selectedTabIndex == 2) View.VISIBLE else View.GONE
            tabSupportContainer.visibility = if (selectedTabIndex == 3) View.VISIBLE else View.GONE
        }
        refreshTabBarStyles()
        if (::mainScrollView.isInitialized) {
            mainScrollView.scrollTo(0, 0)
        }
    }

    private fun launchLiveKeyboardResize() {
        KeyboardWanderPrefs.requestOpenResizeOverlay(this)
        if (::sandboxNormalInput.isInitialized) {
            sandboxNormalInput.requestFocus()
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            sandboxNormalInput.postDelayed(
                {
                    imm?.showSoftInput(sandboxNormalInput, InputMethodManager.SHOW_FORCED)
                },
                80L,
            )
        }
        Toast.makeText(
            this,
            "已啟動真實鍵盤即時調整！平時在任何 App 也能點工具列調整圖示直接拖拉。",
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun refreshResizeEditorMode() {
        val visualMode = (prefs.resizeEditorMode == 1)
        if (::numericResizeContainer.isInitialized) {
            numericResizeContainer.visibility = if (visualMode) View.GONE else View.VISIBLE
        }
        if (::visualResizeWrapper.isInitialized) {
            visualResizeWrapper.visibility = if (visualMode) View.VISIBLE else View.GONE
        }
        val p = activePalette
        resizeModeBtns.forEachIndexed { idx, btn ->
            val active = (idx == prefs.resizeEditorMode)
            btn.setTextColor(if (active) p.accentText else p.appTextSecondary)
            (btn.background as? GradientDrawable)?.setColor(if (active) p.accentBg else Color.TRANSPARENT)
        }
    }

    private fun refreshTabBarStyles() {
        val p = activePalette
        val sp = SupportAndSponsorSection.styleFor(p)
        tabButtons.forEachIndexed { idx, btn ->
            val active = (idx == selectedTabIndex)
            if (idx == 3) {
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

    private fun buildFlickCustomizerTab(parent: LinearLayout) {
        parent.addView(makeSectionTitle("八方向十字快捷鍵自訂（[123] 鍵）", SettingsIcon.SLIDERS))

        val intro = TextView(this).apply {
            text = "中央永遠固定為「取消」防誤觸；四周共 8 個方向（← ↖ ↑ ↗ → ↘ ↓ ↙）皆可自由指定功能（含隱身無痕模式、即時拖拉調尺寸、中排切換等）。短按 [123] 依然秒開數字符號頁。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, 0, 0, dp(10f))
        }
        themeAppliers.add { p -> intro.setTextColor(p.appTextSecondary) }
        parent.addView(intro)

        flickPreviewCanvas = FlickCrossPreviewCanvas(this).apply {
            updateState(prefs, activePalette)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12f) }
        }
        parent.addView(flickPreviewCanvas)

        data class SlotDef(val key: String, val arrow: String, val name: String, val warnNote: String = "")
        val slots = listOf(
            SlotDef("left", "←", "左撥（預設：設定）"),
            SlotDef("up_left", "↖", "左上撥（預設：離線翻譯）"),
            SlotDef("up", "↑", "上撥（預設：離線語音）"),
            SlotDef("up_right", "↗", "右上撥（預設：離線手寫）"),
            SlotDef("right", "→", "右撥（預設：裝甲剪貼簿）"),
            SlotDef("down_right", "↘", "右下撥（預設：調整鍵盤尺寸）"),
            SlotDef("down", "↓", "下撥（預設：隱身無痕模式）"),
            SlotDef("down_left", "↙", "左下撥（預設：停用）", "不建議設定：靠螢幕左下邊緣易被手掌遮擋，但仍可自由指定"),
        )

        flickSlotValueViews.clear()
        for (slot in slots) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(8f) }
                setOnClickListener { openFlickSlotPicker(slot.key, "${slot.arrow} ${slot.name}") }
            }
            val dirBadge = TextView(this).apply {
                text = slot.arrow
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                typeface = Typeface.DEFAULT_BOLD
                background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
            }
            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10f), 0, dp(8f), 0)
            }
            val titleTv = TextView(this).apply {
                text = slot.name
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.DEFAULT_BOLD
            }
            textCol.addView(titleTv)
            val warnTv = if (slot.warnNote.isNotEmpty()) {
                TextView(this).apply {
                    text = slot.warnNote
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setPadding(0, dp(2f), 0, 0)
                }.also { textCol.addView(it) }
            } else {
                null
            }
            val valPill = TextView(this).apply {
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
                background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            }
            flickSlotValueViews[slot.key] = valPill
            row.addView(dirBadge, LinearLayout.LayoutParams(dp(34f), dp(34f)))
            row.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(valPill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            themeAppliers.add { p ->
                (row.background as? GradientDrawable)?.apply {
                    setColor(p.appSurface)
                    setStroke(dp(1f), if (warnTv != null) p.warnText else p.appBorder)
                }
                (dirBadge.background as? GradientDrawable)?.setColor(if (warnTv != null) p.warnBg else p.candPrimaryBg)
                dirBadge.setTextColor(if (warnTv != null) p.warnText else p.candPrimaryText)
                titleTv.setTextColor(p.appTextPrimary)
                warnTv?.setTextColor(p.warnText)
                (valPill.background as? GradientDrawable)?.setColor(p.accentBg)
                valPill.setTextColor(p.accentText)
            }
            parent.addView(row)
        }
        refreshFlickSlotLabels()

        parent.addView(
            makeSecondaryButton("恢復八方向快捷鍵預設配置", null) {
                updatePrefs(
                    prefs.copy(
                        flickLeft = QuickFlickCatalog.DEFAULT_LEFT,
                        flickUpLeft = QuickFlickCatalog.DEFAULT_UP_LEFT,
                        flickUp = QuickFlickCatalog.DEFAULT_UP,
                        flickUpRight = QuickFlickCatalog.DEFAULT_UP_RIGHT,
                        flickRight = QuickFlickCatalog.DEFAULT_RIGHT,
                        flickDownRight = QuickFlickCatalog.DEFAULT_DOWN_RIGHT,
                        flickDown = QuickFlickCatalog.DEFAULT_DOWN,
                        flickDownLeft = QuickFlickCatalog.DEFAULT_DOWN_LEFT,
                    ),
                    persistNow = true,
                )
                Toast.makeText(this, "已恢復八方向預設配置（左下預設停用）", Toast.LENGTH_SHORT).show()
            },
        )
    }

    private fun refreshFlickSlotLabels() {
        flickSlotValueViews["left"]?.text = QuickFlickCatalog.titleFor(prefs.flickLeft)
        flickSlotValueViews["up_left"]?.text = QuickFlickCatalog.titleFor(prefs.flickUpLeft)
        flickSlotValueViews["up"]?.text = QuickFlickCatalog.titleFor(prefs.flickUp)
        flickSlotValueViews["up_right"]?.text = QuickFlickCatalog.titleFor(prefs.flickUpRight)
        flickSlotValueViews["right"]?.text = QuickFlickCatalog.titleFor(prefs.flickRight)
        flickSlotValueViews["down_right"]?.text = QuickFlickCatalog.titleFor(prefs.flickDownRight)
        flickSlotValueViews["down"]?.text = QuickFlickCatalog.titleFor(prefs.flickDown)
        flickSlotValueViews["down_left"]?.text = QuickFlickCatalog.titleFor(prefs.flickDownLeft)
    }

    private fun openFlickSlotPicker(slotKey: String, slotTitle: String) {
        val options = QuickFlickCatalog.ALL
        val labels = options.map { "${it.title} — ${it.description}" }.toTypedArray()
        val currentId = when (slotKey) {
            "left" -> prefs.flickLeft
            "up_left" -> prefs.flickUpLeft
            "up" -> prefs.flickUp
            "up_right" -> prefs.flickUpRight
            "right" -> prefs.flickRight
            "down_right" -> prefs.flickDownRight
            "down" -> prefs.flickDown
            "down_left" -> prefs.flickDownLeft
            else -> QuickFlickCatalog.ACTION_NONE
        }
        val checkedIdx = options.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("選擇「$slotTitle」功能")
            .setSingleChoiceItems(labels, checkedIdx) { dialog, which ->
                val picked = options[which].id
                val next = when (slotKey) {
                    "left" -> prefs.copy(flickLeft = picked)
                    "up_left" -> prefs.copy(flickUpLeft = picked)
                    "up" -> prefs.copy(flickUp = picked)
                    "up_right" -> prefs.copy(flickUpRight = picked)
                    "right" -> prefs.copy(flickRight = picked)
                    "down_right" -> prefs.copy(flickDownRight = picked)
                    "down" -> prefs.copy(flickDown = picked)
                    "down_left" -> prefs.copy(flickDownLeft = picked)
                    else -> prefs
                }
                updatePrefs(next, persistNow = true)
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun buildGestureGuideTab(parent: LinearLayout) {
        parent.addView(makeSectionTitle("鍵盤漫遊 手勢與快捷操作圖解", SettingsIcon.KEYBOARD))

        data class GuideItem(val kind: GestureGuideKind, val title: String, val desc: String)
        val guides = listOf(
            GuideItem(
                GestureGuideKind.FLICK_CROSS,
                "1. [123] 八向極速盲撥十字鍵",
                "• 短按 [123]：立即開啟計算機數字與符號頁。\n• 0.1 秒盲撥：按住往 8 個方向（←↖↑↗→↘↓↙）滑開即觸發（零畫面遮擋）。\n• 按住 0.34 秒偷看：展開空間快捷地圖，中央永遠為安全取消；左下角因易遮擋預設停用，全部方向皆可在「十字快捷」分頁自訂。",
            ),
            GuideItem(
                GestureGuideKind.SPACE_TRACKPAD,
                "2. 空白鍵：左右滑移游標 ＋ 長按 4 向觸控板",
                "• 左右輕滑空白鍵：精準單行左右移動游標。\n• 長按空白鍵 0.34 秒：全鍵盤化為空白 4 向觸控板，手指上下左右滑動直接精細定位游標。",
            ),
            GuideItem(
                GestureGuideKind.BACKSPACE_SWIPE,
                "3. 退格鍵 [⌫]：左滑整詞刪除 ＋ 10 秒全文清空",
                "• 從 [⌫] 向左滑動：即時高亮選取前幾個詞，放手整段刪除（工具列提供 1 鍵「復原」）。\n• 按住 [⌫] 連刪 10 秒：跳出「確定刪除／取消」安全確認防誤刪。",
            ),
            GuideItem(
                GestureGuideKind.KEY_FLICK_TRAD_SIMP,
                "4. 下拉副符號 ＆ [中/En] 長按繁簡高亮切換",
                "• 任一注音／英文鍵向下微撥或長按：直接輸出右上角數字或符號。\n• 長按左下 [中/En]（或點工具列 繁/簡）：一鍵切換繁體／簡體，簡體模式下 [簡] 會以主題高亮色醒目標示。",
            ),
            GuideItem(
                GestureGuideKind.FULLSCREEN_HANDWRITING,
                "5. 免額外權限「全螢幕透明手寫」",
                "• 開啟離線手寫板後，點擊空白鍵右側 [⤢] 縮放鈕：底列自動收斂為 2 排精簡工具，整個螢幕瞬間變身透明書寫區（可透視下方聊天或搜尋畫面連續書寫），再按一次縮放鈕即可恢復。",
            ),
            GuideItem(
                GestureGuideKind.INCOGNITO_AND_RESIZE,
                "6. 隱身無痕、現場調尺寸 ＆ 字卡／語音切換",
                "• 在「十字快捷」把任一方向綁定為「隱身模式」或「調整鍵盤尺寸」，可直接拖拉頂部／底部拉桿即時調高度與間距。\n• 想純打全聲調注音或關閉英文字卡，可於「一般設定 → 中文輸入法、鍵盤尺寸與手感」個別關閉「注音首碼簡拼與無聲調即時聯想」與「英文模式顯示拼字建議字卡」。\n• 語音預設 100% 離線，亦可在「離線語音」分頁切為不跳離鍵盤的 Google 系統語音。",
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
            themeAppliers.add { p ->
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

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()
}

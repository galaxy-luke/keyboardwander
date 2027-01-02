package com.keyboardwander.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.AppLocaleResolver
import com.keyboardwander.ipc.ExtLanguageCatalog
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.KwFeatureFlags
import com.keyboardwander.ipc.OfflineModelRegistry
import com.keyboardwander.ipc.ThemeCatalog
import com.keyboardwander.ipc.TranslateLanguageCatalog
import java.util.Locale

/**
 * Tab 0 (`基本`) lightweight UI section.
 *
 * Strictly delegates all preference decisions and field-level undo generation to
 * [BasicSettingsProjection] via [onBasicAction], consumes [DownloadUiState] directly for
 * offline AI model downloads, and keeps [basicThemeAppliers] static after construction.
 */
class BasicSettingsSection(
    private val activity: Activity,
    private val onBasicAction: (BasicAction) -> Unit,
    private val onJumpToAdvanced: (categoryId: String, sectionHint: String?) -> Unit,
    private val onLaunchLiveResize: () -> Unit,
    private val onStartVoiceDownload: (VoiceModelDownloader.Pack) -> Unit,
    private val onCancelVoiceDownload: () -> Unit,
    private val onStartHandwritingDownload: () -> Unit,
    private val onStartBasicFourTranslateDownload: () -> Unit,
    private val onRetryFailedTranslateBatch: () -> Unit,
    private val onRequestWizardPermissions: () -> Unit,
    private val onRefreshWizardStatus: () -> Unit = {},
    private val onLaunchOnboardingCards: () -> Unit = {},
    private val onPreviewHaptic: (KeyboardWanderPrefs) -> Unit = {},
    private val onPreviewSound: (KeyboardWanderPrefs) -> Unit = {},
    private val onOpenAppLanguagePicker: () -> Unit = {},
) {
    private val basicThemeAppliers = ArrayList<(ImeThemePalette) -> Unit>()
    private var currentPalette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, false)

    private var lastPrefs: KeyboardWanderPrefs? = null
    private var lastViewState: BasicViewState? = null
    private var lastDownloadState: DownloadUiState? = null
    private var stagedVoiceMode: Int? = null
    private var stagedVoiceAction: BasicAction? = null
    private var wizardStep1Ok: Boolean = false
    private var wizardStep2Ok: Boolean = false
    private var wizardStep3Ok: Boolean = false
    private var wizardVoicePermOk: Boolean = false
    private var wizardNotifPermOk: Boolean = false
    private var wizardManualExpand: Boolean = false

    val rootView: LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
    }

    val quickTryInput: EditText

    // Wizard views
    private lateinit var wizardCard: LinearLayout
    private lateinit var wizardCollapsedBar: LinearLayout
    private lateinit var wizardCollapsedIcon: SettingsIconDrawable
    private lateinit var wizardCollapsedLabel: TextView
    private lateinit var wizardExpandHint: TextView
    private lateinit var wizardExpandedBody: LinearLayout
    private lateinit var wizardProgressPill: TextView
    private lateinit var step1Circle: TextView
    private lateinit var step1Label: TextView
    private lateinit var step2Circle: TextView
    private lateinit var step2Label: TextView
    private lateinit var step3Circle: TextView
    private lateinit var step3Label: TextView
    private lateinit var wizardCtaBtn: TextView
    private var step1SubText: String = AppI18n.t("basic.wiz.s1_sub_init", "前往系統輸入法清單開啟 鍵盤漫遊")
    private var step2SubText: String = AppI18n.t("basic.wiz.s2_sub_init", "點選彈出系統輸入法選單")
    private var step3SubText: String = AppI18n.t("basic.wiz.s3_sub_init", "離線語音必備，全程本機運算不上傳")

    // Card 0: App UI Language & Keyboard Languages
    private lateinit var langUiIcon: SettingsIconDrawable
    private lateinit var langUiStatusTv: TextView
    private lateinit var langUiSwitchBtn: TextView
    private var langExtStatusTv: TextView? = null
    private var langExtManageBtn: TextView? = null
    private var sysLangBanner: LinearLayout? = null
    private var sysLangBannerTv: TextView? = null
    private var sysLangBannerBtn: TextView? = null
    private var sysSuggestedExtLangId: String? = null

    // Card 1: Chinese input mode & shorthand
    private lateinit var zhModeBadge: TextView
    private lateinit var renderZhModePills: (Int?, ImeThemePalette) -> Unit
    private lateinit var shorthandSwitch: KeyboardWanderToggleSwitch

    // Card 2: Theme
    private lateinit var followSystemBtn: TextView
    private val featuredThemeTiles = ArrayList<Pair<ImeThemePalette, TextView>>()
    private lateinit var advThemeSwatch: ThemeSwatchDrawable
    private lateinit var advThemeBadge: TextView

    // Card 3: Height, Font & Live Resize
    private lateinit var heightCustomBadge: TextView
    private lateinit var renderHeightPills: (HeightTier?, ImeThemePalette) -> Unit
    private lateinit var fontCustomBadge: TextView
    private lateinit var renderFontPills: (FontTier?, ImeThemePalette) -> Unit
    private lateinit var oneHandedSubTv: TextView

    // Card 4: 5 Common Toggles
    private lateinit var numberRowEnSwitch: KeyboardWanderToggleSwitch
    private lateinit var candidateAutoCollapseSwitch: KeyboardWanderToggleSwitch
    private lateinit var candidateHiddenBadge: TextView
    private lateinit var smartAssistSwitch: KeyboardWanderToggleSwitch
    private lateinit var smartAssistPartialBadge: TextView
    private lateinit var smartAssistHiddenBadge: TextView
    private lateinit var toolbarAutoCollapseSwitch: KeyboardWanderToggleSwitch
    private lateinit var toolbarHiddenBadge: TextView
    private lateinit var hapticCustomBadge: TextView
    private lateinit var renderHapticPills: (HapticTier?, ImeThemePalette) -> Unit
    private lateinit var soundCustomBadge: TextView
    private lateinit var renderSoundPillsRow1: (SoundTier?, ImeThemePalette) -> Unit
    private lateinit var renderSoundPillsRow2: (SoundTier?, ImeThemePalette) -> Unit

    // Card 5: Voice & Handwriting
    private lateinit var card5View: LinearLayout
    private lateinit var renderVoiceSourcePills: (VoiceSource?, ImeThemePalette) -> Unit
    private val voiceSourcePills = LinkedHashMap<VoiceSource, TextView>()
    private var lockedVoiceSource: VoiceSource? = null
    private lateinit var voiceSourceHintTv: TextView
    private lateinit var voiceConfirmStrip: VoiceSwitchConfirmStrip
    private lateinit var voicePacksContainer: LinearLayout
    private lateinit var tinyAsrRowLabel: TextView
    private lateinit var tinyAsrPill: TextView
    private lateinit var tinyAsrManageBtn: TextView
    private lateinit var zipformerCtcRowLabel: TextView
    private lateinit var zipformerCtcPill: TextView
    private lateinit var fireRedCtcRowLabel: TextView
    private lateinit var fireRedCtcPill: TextView
    private lateinit var voiceDlContainer: LinearLayout
    private lateinit var voiceDlStatusTv: TextView
    private lateinit var voiceCancelBtn: TextView
    private lateinit var voiceProgressBar: ProgressBar
    private lateinit var hwRowView: LinearLayout
    private lateinit var hwRowLabel: TextView
    private lateinit var hwPill: TextView
    private lateinit var hwProgressBar: ProgressBar
    private var hwSubText: String = AppI18n.t("basic.hw.sub_default", "長按句號 . 開啟 · 支援鍵盤疊寫與生僻字讀音反查")

    // Card 6: Basic 4-Language Translation
    private lateinit var card6View: LinearLayout
    private lateinit var txStatusTv: TextView
    private lateinit var txProgressBar: ProgressBar
    private lateinit var txActionBtn: TextView
    private val txCapsules = LinkedHashMap<String, TextView>()

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, activity.resources.displayMetrics).toInt()

    private val strokePx: Float
        get() = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 1.85f, activity.resources.displayMetrics)

    init {
        // 1. Dynamic 3-step onboarding wizard + always-visible prominent 4-step guide banner
        buildOnboardingWizard(rootView)
        rootView.addView(
            buildOnboardingGuideBanner(
                context = activity,
                themeAppliers = basicThemeAppliers,
                onClick = onLaunchOnboardingCards,
            ),
        )

        // 2. Always-visible quick-try typing bar (reused by launchLiveKeyboardResize)
        val kbIcon = SettingsIconDrawable(SettingsIcon.KEYBOARD, dp(18f), currentPalette.accentBg, strokePx)
        quickTryInput = EditText(activity).apply {
            hint = AppI18n.t("basic.quick_try_hint", "點這裡立刻試打，測試主題、字體與鍵盤高度")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            imeOptions = EditorInfo.IME_ACTION_DONE
            maxLines = 2
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(12f), dp(11f), dp(12f), dp(11f))
            setCompoundDrawables(kbIcon, null, null, null)
            compoundDrawablePadding = dp(9f)
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
        }
        basicThemeAppliers.add { p ->
            kbIcon.setIconColor(p.accentBg)
            quickTryInput.setTextColor(p.appTextPrimary)
            quickTryInput.setHintTextColor(p.appTextSecondary)
            (quickTryInput.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1.2f), p.appBorder)
            }
        }
        rootView.addView(
            quickTryInput,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(14f) },
        )

        // 3. Upper group: Language & Local Settings
        rootView.addView(makeGroupHeader(AppI18n.t("basic.group_local", "本機設定")))
        buildCard0Language(rootView)
        buildCard1ZhInputAndShorthand(rootView)
        buildCard2Themes(rootView)
        buildCard3HeightFontAndResize(rootView)
        buildCard4TypingExperience(rootView)

        // 4. Lower group: Optional Offline AI Packs (2 cards)
        rootView.addView(makeGroupHeader(AppI18n.t("basic.group_offline_ai", "選用離線 AI 資源包（選用，免下載即可打字）")))
        buildCard5VoiceAndHandwriting(rootView)
        buildCard6TranslateFourLangs(rootView)

        applyPalette(currentPalette)
    }

    fun applyPalette(palette: ImeThemePalette) {
        currentPalette = palette
        for (applier in basicThemeAppliers) {
            applier(palette)
        }
        styleWizardDynamic(palette)
        styleCard0LanguageDynamic(palette)
        styleCard1Dynamic(palette)
        styleCard2Dynamic(palette)
        styleCard3Dynamic(palette)
        styleCard4Dynamic(palette)
        styleCard5Dynamic(palette)
        styleCard6Dynamic(palette)
    }

    fun renderPrefs(
        prefs: KeyboardWanderPrefs,
        preferredOfflineVoiceMode: Int,
        voiceAvailability: VoiceAvailability,
    ) {
        lastPrefs = prefs
        val state = BasicSettingsProjection.project(
            prefs = prefs,
            preferredOfflineVoiceMode = preferredOfflineVoiceMode,
            voiceAvailability = voiceAvailability,
        )
        lastViewState = state
        pruneStagedVoiceIfInvalid()

        // Card 0: Language & System Locale Suggestion (rendered once inside styleCard0LanguageDynamic)
        styleCard0LanguageDynamic(currentPalette)

        // Card 1
        shorthandSwitch.isChecked = state.zhuyinShorthandEnabled
        val zhAdv = state.zhModeAdvancedBadge
        zhModeBadge.text = zhAdv.orEmpty()
        zhModeBadge.visibility = if (zhAdv != null) View.VISIBLE else View.GONE
        styleCard1Dynamic(currentPalette)

        // Card 2
        val advPreview = state.advancedThemePreview
        if (advPreview != null) {
            advThemeSwatch.setColors(advPreview.swatchColors)
            advThemeBadge.text = advPreview.badgeText
            advThemeBadge.visibility = View.VISIBLE
        } else {
            advThemeBadge.visibility = View.GONE
        }
        styleCard2Dynamic(currentPalette)

        // Card 3
        heightCustomBadge.text = state.heightCustomBadge.orEmpty()
        heightCustomBadge.visibility = if (state.heightCustomBadge != null) View.VISIBLE else View.GONE
        fontCustomBadge.text = state.fontCustomBadge.orEmpty()
        fontCustomBadge.visibility = if (state.fontCustomBadge != null) View.VISIBLE else View.GONE
        val resizeSub = state.liveResizeSubtitle
        oneHandedSubTv.text = resizeSub.orEmpty()
        oneHandedSubTv.visibility = if (resizeSub != null) View.VISIBLE else View.GONE
        styleCard3Dynamic(currentPalette)

        // Card 4
        numberRowEnSwitch.isChecked = state.numberRowEnglish
        candidateAutoCollapseSwitch.isChecked = state.candidateAutoCollapseChecked
        candidateHiddenBadge.text = state.candidateBarHiddenBadge.orEmpty()
        candidateHiddenBadge.visibility = if (state.candidateBarHiddenBadge != null) View.VISIBLE else View.GONE

        smartAssistSwitch.isChecked = state.smartAssistChecked
        smartAssistPartialBadge.text = state.smartAssistPartialBadge.orEmpty()
        smartAssistPartialBadge.visibility = if (state.smartAssistPartialBadge != null) View.VISIBLE else View.GONE
        smartAssistHiddenBadge.text = state.smartAssistHiddenBadge.orEmpty()
        smartAssistHiddenBadge.visibility = if (state.smartAssistHiddenBadge != null) View.VISIBLE else View.GONE

        toolbarAutoCollapseSwitch.isChecked = state.toolbarAutoCollapseChecked
        toolbarHiddenBadge.text = state.toolbarHiddenBadge.orEmpty()
        toolbarHiddenBadge.visibility = if (state.toolbarHiddenBadge != null) View.VISIBLE else View.GONE

        hapticCustomBadge.text = state.hapticCustomBadge.orEmpty()
        hapticCustomBadge.visibility = if (state.hapticCustomBadge != null) View.VISIBLE else View.GONE
        soundCustomBadge.text = state.soundCustomBadge.orEmpty()
        soundCustomBadge.visibility = if (state.soundCustomBadge != null) View.VISIBLE else View.GONE
        styleCard4Dynamic(currentPalette)

        // Card 5
        styleCard5Dynamic(currentPalette)
    }

    fun renderDownloads(state: DownloadUiState) {
        lastDownloadState = state
        pruneStagedVoiceIfInvalid()
        styleCard5Dynamic(currentPalette)
        styleCard6Dynamic(currentPalette)
    }

    fun renderWizardStatus(
        step1Ok: Boolean,
        step2Ok: Boolean,
        step3Ok: Boolean,
        voicePermOk: Boolean,
        notifPermOk: Boolean,
    ) {
        wizardStep1Ok = step1Ok
        wizardStep2Ok = step2Ok
        wizardStep3Ok = step3Ok
        wizardVoicePermOk = voicePermOk
        wizardNotifPermOk = notifPermOk

        val doneCount = listOf(step1Ok, step2Ok, step3Ok).count { it }
        wizardProgressPill.text = AppI18n.tf("basic.wiz.progress", "進度 {done}/3", "done" to doneCount)
        step1SubText = if (step1Ok) {
            AppI18n.t("basic.wiz.s1_done", "已在系統輸入法清單開啟")
        } else {
            AppI18n.t("basic.wiz.s1_todo", "點擊前往系統設定開啟 鍵盤漫遊")
        }
        step2SubText = if (step2Ok) {
            AppI18n.t("basic.wiz.s2_done", "已設為目前預設輸入法")
        } else {
            AppI18n.t("basic.wiz.s2_todo", "點擊彈出系統輸入法選單切換")
        }
        step3SubText = when {
            step3Ok && voicePermOk && notifPermOk -> AppI18n.t("basic.wiz.s3_all", "已授權麥克風與背景下載通知（純離線本機辨識）")
            step3Ok && voicePermOk -> AppI18n.t("basic.wiz.s3_mic", "已授權麥克風（純離線本機辨識）")
            voicePermOk -> AppI18n.t("basic.wiz.s3_wait", "已授權麥克風，尚待確認系統權限")
            else -> AppI18n.t("basic.wiz.s3_todo", "點擊授予麥克風權限（離線語音必備，全程不上傳）")
        }

        wizardCtaBtn.text = when {
            !step1Ok -> AppI18n.t("basic.wiz.cta1", "1. 立即啟用 鍵盤漫遊 輸入法")
            !step2Ok -> AppI18n.t("basic.wiz.cta2", "2. 立即切換為預設鍵盤")
            !step3Ok -> AppI18n.t("basic.wiz.cta3", "3. 授予離線語音麥克風權限")
            else -> AppI18n.t("basic.wiz.cta_collapse", "收合精靈")
        }
        updateWizardVisibility()
        styleWizardDynamic(currentPalette)
    }

    fun getAnchorView(anchor: DeepLinkAnchor): View? = when (anchor) {
        DeepLinkAnchor.BASIC_CARD_5_VOICE -> card5View
        DeepLinkAnchor.BASIC_CARD_5_HANDWRITING -> hwRowView
        DeepLinkAnchor.BASIC_CARD_6_TRANSLATE -> card6View
        else -> null
    }

    // -------------------------------------------------------------------------
    // Wizard Builder
    // -------------------------------------------------------------------------
    private fun buildOnboardingWizard(parent: LinearLayout) {
        wizardCard = makeCard(bottomMarginDp = 12f)

        wizardCollapsedIcon = SettingsIconDrawable(SettingsIcon.SHIELD_CHECK, dp(16f), 0xFF16A34A.toInt(), strokePx)
        wizardCollapsedLabel = TextView(activity).apply {
            text = AppI18n.t("basic.wiz.ready", "鍵盤漫遊 已完整就緒（3/3）")
            setCompoundDrawables(wizardCollapsedIcon, null, null, null)
            compoundDrawablePadding = dp(7f)
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        wizardExpandHint = TextView(activity).apply {
            text = AppI18n.t("basic.wiz.expand", "展開")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
        }
        wizardCollapsedBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
            visibility = View.GONE
            setOnClickListener {
                wizardManualExpand = !wizardManualExpand
                updateWizardVisibility()
                onRefreshWizardStatus()
            }
            addView(wizardCollapsedLabel, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(wizardExpandHint, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }

        wizardExpandedBody = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }

        val headerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8f))
        }
        val wizTitle = TextView(activity).apply {
            text = AppI18n.t("basic.wiz.title", "快速啟用設定")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        wizardProgressPill = TextView(activity).apply {
            text = AppI18n.tf("basic.wiz.progress", "進度 {done}/3", "done" to 0)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(9f), dp(3f), dp(9f), dp(3f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
        }
        headerRow.addView(wizTitle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(wizardProgressPill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        wizardExpandedBody.addView(headerRow)

        fun buildStepRow(num: String, onClick: () -> Unit): Pair<LinearLayout, Pair<TextView, TextView>> {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2f), dp(8f), dp(2f), dp(8f))
                setOnClickListener { onClick() }
            }
            val circle = TextView(activity).apply {
                text = num
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL }
            }
            val label = TextView(activity).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setLineSpacing(dp(2f).toFloat(), 1f)
                setPadding(dp(11f), 0, 0, 0)
            }
            row.addView(circle, LinearLayout.LayoutParams(dp(26f), dp(26f)))
            row.addView(label, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            return row to (circle to label)
        }

        val (r1, c1l1) = buildStepRow("1") {
            runCatching { activity.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        }
        val (r2, c2l2) = buildStepRow("2") {
            val imm = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showInputMethodPicker()
        }
        val (r3, c3l3) = buildStepRow("3") {
            onRequestWizardPermissions()
        }
        step1Circle = c1l1.first; step1Label = c1l1.second
        step2Circle = c2l2.first; step2Label = c2l2.second
        step3Circle = c3l3.first; step3Label = c3l3.second

        wizardExpandedBody.addView(r1)
        wizardExpandedBody.addView(makeHairline())
        wizardExpandedBody.addView(r2)
        wizardExpandedBody.addView(makeHairline())
        wizardExpandedBody.addView(r3)

        val batteryLink = TextView(activity).apply {
            text = AppI18n.t("basic.wiz.battery", "電池無限制設定（HyperOS / MIUI 防語音進程被殺）")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(37f), dp(2f), 0, dp(8f))
            setOnClickListener {
                runCatching {
                    activity.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }.onFailure {
                    runCatching { activity.startActivity(Intent(Settings.ACTION_SETTINGS)) }
                }
            }
        }
        wizardExpandedBody.addView(batteryLink)

        wizardCtaBtn = TextView(activity).apply {
            text = AppI18n.t("basic.wiz.cta1", "1. 立即啟用 鍵盤漫遊 輸入法")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.DEFAULT_BOLD
            minimumHeight = dp(44f)
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(11f).toFloat() }
            setOnClickListener {
                when {
                    !wizardStep1Ok -> runCatching {
                        activity.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                    }
                    !wizardStep2Ok -> {
                        val imm = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                        imm?.showInputMethodPicker()
                    }
                    !wizardStep3Ok -> onRequestWizardPermissions()
                    else -> {
                        wizardManualExpand = false
                        updateWizardVisibility()
                    }
                }
            }
        }
        wizardExpandedBody.addView(
            wizardCtaBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(2f) },
        )

        wizardCard.addView(wizardCollapsedBar)
        wizardCard.addView(wizardExpandedBody)

        basicThemeAppliers.add { p ->
            wizTitle.setTextColor(p.appTextPrimary)
            wizardProgressPill.setTextColor(p.candPrimaryText)
            (wizardProgressPill.background as? GradientDrawable)?.setColor(p.candPrimaryBg)
            batteryLink.setTextColor(p.accentBg)
            wizardCtaBtn.setTextColor(p.accentText)
            (wizardCtaBtn.background as? GradientDrawable)?.setColor(p.accentBg)
        }
        parent.addView(wizardCard)
    }

    private fun updateWizardVisibility() {
        val allDone = wizardStep1Ok && wizardStep2Ok && wizardStep3Ok
        if (allDone && !wizardManualExpand) {
            wizardCollapsedBar.visibility = View.VISIBLE
            wizardExpandedBody.visibility = View.GONE
            wizardExpandHint.text = AppI18n.t("basic.wiz.expand", "展開")
            (wizardExpandedBody.layoutParams as? LinearLayout.LayoutParams)?.topMargin = 0
        } else {
            wizardCollapsedBar.visibility = if (allDone) View.VISIBLE else View.GONE
            wizardExpandedBody.visibility = View.VISIBLE
            wizardExpandHint.text = AppI18n.t("basic.wiz.collapse", "收合")
            (wizardExpandedBody.layoutParams as? LinearLayout.LayoutParams)?.topMargin = if (allDone) dp(10f) else 0
        }
    }

    private fun styleWizardDynamic(p: ImeThemePalette) {
        val greenBg = if (p.isDark) 0xFF102A1C.toInt() else 0xFFECFDF5.toInt()
        val greenStroke = if (p.isDark) 0xFF22C55E.toInt() else 0xFF16A34A.toInt()
        val greenText = if (p.isDark) 0xFF86EFAC.toInt() else 0xFF15803D.toInt()

        wizardCollapsedIcon.setIconColor(greenStroke)
        wizardCollapsedLabel.setTextColor(greenText)
        wizardExpandHint.setTextColor(greenStroke)
        (wizardCollapsedBar.background as? GradientDrawable)?.apply {
            setColor(greenBg)
            setStroke(dp(1f), greenStroke)
        }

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

        formatTitleSubtitle(step1Label, AppI18n.t("basic.wiz.s1_title", "啟用 鍵盤漫遊 輸入法"), step1SubText, p)
        formatTitleSubtitle(step2Label, AppI18n.t("basic.wiz.s2_title", "切換為預設鍵盤"), step2SubText, p)
        formatTitleSubtitle(step3Label, AppI18n.t("basic.wiz.s3_title", "麥克風權限與防殺進程"), step3SubText, p)
    }

    // -------------------------------------------------------------------------
    // Card 0: App UI Language (Auto-Detect / 19 Locales) + Keyboard Languages
    // -------------------------------------------------------------------------
    private fun buildCard0Language(parent: LinearLayout) {
        val card = makeCard()
        val uiRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2f), 0, if (KwFeatureFlags.MULTILINGUAL) dp(8f) else dp(2f))
            isClickable = true
            isFocusable = true
            setOnClickListener { onOpenAppLanguagePicker() }
        }
        langUiIcon = SettingsIconDrawable(SettingsIcon.GLOBE, dp(20f), currentPalette.accentBg, strokePx)
        val iconView = android.widget.ImageView(activity).apply {
            setImageDrawable(langUiIcon)
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        langUiStatusTv = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(dp(10f), 0, dp(10f), 0)
        }
        langUiSwitchBtn = TextView(activity).apply {
            text = AppI18n.t("basic.lang_switch_btn", "切換")
            gravity = Gravity.CENTER
            maxLines = 1
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            setOnClickListener { onOpenAppLanguagePicker() }
        }
        uiRow.addView(iconView, LinearLayout.LayoutParams(dp(22f), dp(22f)))
        uiRow.addView(langUiStatusTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        uiRow.addView(langUiSwitchBtn)
        card.addView(uiRow)

        if (KwFeatureFlags.MULTILINGUAL) {
            card.addView(makeHairline())
            val extRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8f), 0, dp(2f))
                isClickable = true
                isFocusable = true
                setOnClickListener { onJumpToAdvanced("ext_languages", null) }
            }
            val statusTv = TextView(activity).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setLineSpacing(dp(2f).toFloat(), 1f)
                setPadding(0, 0, dp(10f), 0)
            }
            val manageBtn = TextView(activity).apply {
                text = AppI18n.t("basic.lang_manage_btn", "管理")
                gravity = Gravity.CENTER
                maxLines = 1
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
                background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
                setOnClickListener { onJumpToAdvanced("ext_languages", null) }
            }
            langExtStatusTv = statusTv
            langExtManageBtn = manageBtn
            extRow.addView(statusTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            extRow.addView(manageBtn)
            card.addView(extRow)

            val banner = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                visibility = View.GONE
                setPadding(dp(11f), dp(9f), dp(9f), dp(9f))
                background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(8f) }
            }
            val bannerTv = TextView(activity).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setLineSpacing(dp(1.5f).toFloat(), 1f)
                setPadding(0, 0, dp(8f), 0)
            }
            val bannerBtn = TextView(activity).apply {
                text = AppI18n.t("basic.lang_enable_btn", "一鍵啟用")
                gravity = Gravity.CENTER
                maxLines = 1
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(11f), dp(6f), dp(11f), dp(6f))
                background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
                setOnClickListener {
                    val targetId = sysSuggestedExtLangId ?: return@setOnClickListener
                    onBasicAction(BasicAction.EnableExtLanguage(targetId))
                }
            }
            sysLangBanner = banner
            sysLangBannerTv = bannerTv
            sysLangBannerBtn = bannerBtn
            banner.addView(bannerTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            banner.addView(bannerBtn)
            card.addView(banner)
        }
        parent.addView(card)
    }

    private fun renderCard0Language(prefs: KeyboardWanderPrefs) {
        val activeMeta = AppLocaleResolver.metaOf(AppI18n.activeSlug)
        val isAuto = AppLocaleResolver.sanitizePrefLang(prefs.appUiLang) == AppLocaleResolver.LANG_SYSTEM
        val uiSub = if (isAuto) {
            AppI18n.tf("basic.lang_ui_auto_sub", "跟隨系統 · {lang}", "lang" to activeMeta.nativeName)
        } else {
            activeMeta.nativeName
        }
        formatTitleSubtitle(langUiStatusTv, AppI18n.t("basic.lang_ui_title", "App 介面語言"), uiSub, currentPalette)

        if (KwFeatureFlags.MULTILINGUAL) {
            val enabledIds = prefs.effectiveEnabledExtLangs()
            val extSub = if (enabledIds.isEmpty()) {
                AppI18n.t("basic.lang_ext_none", "目前：繁中／簡中／英文")
            } else {
                AppI18n.tf("basic.lang_ext_count", "已啟用 {count} 種亞歐鍵盤", "count" to enabledIds.size)
            }
            langExtStatusTv?.let {
                formatTitleSubtitle(it, AppI18n.t("basic.lang_ext_title", "多國語言鍵盤"), extSub, currentPalette)
            }
            val suggested = AppLocaleResolver.matchingExtLangIdForSystem(AppLocaleResolver.detectSystemLocales(activity))
            if (suggested != null && suggested !in enabledIds) {
                sysSuggestedExtLangId = suggested
                val entryName = ExtLanguageCatalog.entryOf(suggested)?.let {
                    ExtLanguageCatalog.localizedDisplayName(it)
                } ?: suggested
                sysLangBannerTv?.text = AppI18n.tf(
                    "basic.lang_sys_banner",
                    "偵測到系統語言：{lang} — 可一鍵加入鍵盤",
                    "lang" to entryName,
                )
                sysLangBanner?.visibility = View.VISIBLE
            } else {
                sysSuggestedExtLangId = null
                sysLangBanner?.visibility = View.GONE
            }
        }
    }

    private fun styleCard0LanguageDynamic(p: ImeThemePalette) {
        if (!::langUiIcon.isInitialized) return
        langUiIcon.setIconColor(p.accentBg)
        langUiSwitchBtn.setTextColor(p.accentText)
        (langUiSwitchBtn.background as? GradientDrawable)?.setColor(p.accentBg)
        langExtManageBtn?.let { btn ->
            btn.setTextColor(p.appTextPrimary)
            (btn.background as? GradientDrawable)?.apply {
                setColor(p.appBg)
                setStroke(dp(1f), p.appBorder)
            }
        }
        sysLangBanner?.let { banner ->
            (banner.background as? GradientDrawable)?.apply {
                setColor(p.candPrimaryBg)
                setStroke(dp(1f), p.accentBg)
            }
        }
        sysLangBannerTv?.setTextColor(p.candPrimaryText)
        sysLangBannerBtn?.let { btn ->
            btn.setTextColor(p.accentText)
            (btn.background as? GradientDrawable)?.setColor(p.accentBg)
        }
        lastPrefs?.let { renderCard0Language(it) }
    }

    // -------------------------------------------------------------------------
    // Card 1: Chinese Input Mode (4-way) + Zhuyin Shorthand
    // -------------------------------------------------------------------------
    private fun buildCard1ZhInputAndShorthand(parent: LinearLayout) {
        val card = makeCard()
        val header = makeCardHeaderRow(AppI18n.t("basic.c1.title", "中文輸入方式"))
        zhModeBadge = makeBadgeView { onJumpToAdvanced("ergonomics", null) }
        header.addView(zhModeBadge)
        card.addView(header)

        val options = listOf(
            KeyboardWanderPrefs.ZH_MODE_DAQIAN_41 to AppI18n.t("search.badge.zh_daqian41", "大千 41"),
            KeyboardWanderPrefs.ZH_MODE_ZHUYIN_3X4 to AppI18n.t("search.badge.zh_3x4", "九宮格"),
            KeyboardWanderPrefs.ZH_MODE_PINYIN_FULL to AppI18n.t("search.badge.zh_py_full", "全拼"),
            KeyboardWanderPrefs.ZH_MODE_PINYIN_DOUBLE to AppI18n.t("search.badge.zh_py_double", "雙拼"),
        )
        renderZhModePills = buildSegmentedBar(card, options) { mode ->
            onBasicAction(BasicAction.SelectZhInputMode(mode))
        }
        card.addView(makeHairline().apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1f),
            ).apply {
                topMargin = dp(10f)
                bottomMargin = dp(2f)
            }
        })

        shorthandSwitch = addSwitchRow(
            parent = card,
            title = AppI18n.t("basic.c1.short_title", "注音首碼簡拼與無聲調即時聯想"),
            subtitle = AppI18n.t("basic.c1.short_sub", "開啟時打單一注音或免聲調首碼（如 ㄋㄕㄅㄕ）即自動推薦詞彙；關閉後需完整輸入聲調（含一聲空白鍵）才顯示候選字"),
            addHairlineAfter = false,
        ) { checked ->
            onBasicAction(BasicAction.SetZhuyinShorthand(checked))
        }
        parent.addView(card)
    }

    private fun styleCard1Dynamic(p: ImeThemePalette) {
        renderZhModePills(lastViewState?.selectedBasicZhMode, p)
        styleBadge(zhModeBadge, p, warn = false)
    }

    // -------------------------------------------------------------------------
    // Card 2: Theme Style (Follow System + 6 Featured Swatches + See All 22)
    // -------------------------------------------------------------------------
    private fun buildCard2Themes(parent: LinearLayout) {
        val card = makeCard()
        val header = makeCardHeaderRow(AppI18n.t("basic.c2.title", "色系風格"))
        followSystemBtn = TextView(activity).apply {
            text = AppI18n.t("search.badge.follow_sys", "跟隨系統")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(11f), dp(5f), dp(11f), dp(5f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            setOnClickListener {
                onBasicAction(BasicAction.SelectTheme(ThemeCatalog.SYSTEM_AUTO_ID))
            }
        }
        header.addView(followSystemBtn)
        card.addView(header)

        val featuredPalettes = ThemeCatalog.FEATURED_THEME_IDS.mapNotNull { ThemeCatalog.findById(it) }
        featuredThemeTiles.clear()
        val gap = dp(7f)
        var idx = 0
        while (idx < featuredPalettes.size) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            for (col in 0 until 3) {
                val theme = featuredPalettes.getOrNull(idx + col)
                if (theme != null) {
                    val swatch = ThemeSwatchDrawable(
                        colors = listOf(theme.imeBg, theme.keyBg, theme.accentBg),
                        swatchSizePx = dp(13f),
                        gapPx = dp(4f),
                        borderColor = Color.argb(60, 128, 128, 128),
                    )
                    val tile = TextView(activity).apply {
                        text = ThemeCatalog.localizedName(theme)
                        gravity = Gravity.CENTER
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setPadding(dp(6f), dp(9f), dp(6f), dp(9f))
                        setCompoundDrawables(null, swatch, null, null)
                        compoundDrawablePadding = dp(6f)
                        background = GradientDrawable().apply { cornerRadius = dp(11f).toFloat() }
                        setOnClickListener {
                            onBasicAction(BasicAction.SelectTheme(theme.id))
                        }
                    }
                    featuredThemeTiles.add(theme to tile)
                    row.addView(
                        tile,
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (col > 0) marginStart = gap
                        },
                    )
                } else {
                    row.addView(
                        View(activity),
                        LinearLayout.LayoutParams(0, 1, 1f).apply {
                            if (col > 0) marginStart = gap
                        },
                    )
                }
            }
            card.addView(
                row,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = gap },
            )
            idx += 3
        }

        advThemeSwatch = ThemeSwatchDrawable(
            colors = listOf(currentPalette.imeBg, currentPalette.keyBg, currentPalette.accentBg),
            swatchSizePx = dp(12f),
            gapPx = dp(3f),
            borderColor = Color.argb(60, 128, 128, 128),
        )
        advThemeBadge = TextView(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setCompoundDrawables(advThemeSwatch, null, null, null)
            compoundDrawablePadding = dp(7f)
            setPadding(dp(11f), dp(6f), dp(11f), dp(6f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            visibility = View.GONE
            setOnClickListener { onJumpToAdvanced("theme", null) }
        }
        card.addView(
            advThemeBadge,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(2f)
                bottomMargin = dp(8f)
            },
        )

        val seeAllBtn = TextView(activity).apply {
            text = AppI18n.t("basic.c2.see_all", "看全部 26 款主題 →")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
            setOnClickListener { onJumpToAdvanced("theme", null) }
        }
        basicThemeAppliers.add { p ->
            seeAllBtn.setTextColor(p.accentBg)
            (seeAllBtn.background as? GradientDrawable)?.apply {
                setColor(p.appBg)
                setStroke(dp(1f), p.appBorder)
            }
        }
        card.addView(
            seeAllBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(2f) },
        )
        parent.addView(card)

        // Prominent dual-color quick jump strip for One-Handed & Floating modes
        val modeStrip = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2f), 0, dp(10f))
        }
        val ohJump = TextView(activity).apply {
            text = AppI18n.t("basic.c2.oh_jump", "單手模式（左／右）\n點此設定 ›")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.6f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(dp(10f), dp(11f), dp(10f), dp(11f))
            setOnClickListener { onJumpToAdvanced("ergonomics", "layout_one_handed") }
        }
        val flJump = TextView(activity).apply {
            text = AppI18n.t("basic.c2.fl_jump", "漂浮模式（可拖移）\n點此設定 ›")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.6f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(dp(10f), dp(11f), dp(10f), dp(11f))
            setOnClickListener { onJumpToAdvanced("ergonomics", "layout_floating") }
        }
        basicThemeAppliers.add { p ->
            KeyboardModeLayoutSection.applyModeBannerBackground(
                view = ohJump,
                isFloating = false,
                isDark = p.isDark,
                cornerRadiusPx = dp(12f).toFloat(),
                strokePx = dp(1.4f),
            )
            KeyboardModeLayoutSection.applyModeBannerBackground(
                view = flJump,
                isFloating = true,
                isDark = p.isDark,
                cornerRadiusPx = dp(12f).toFloat(),
                strokePx = dp(1.4f),
            )
        }
        modeStrip.addView(ohJump, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) })
        modeStrip.addView(flJump, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        parent.addView(modeStrip)
    }

    private fun styleCard2Dynamic(p: ImeThemePalette) {
        val state = lastViewState
        val isAuto = state?.isFollowSystemTheme ?: (currentPalette.id == ThemeCatalog.SYSTEM_AUTO_ID)
        followSystemBtn.setTextColor(if (isAuto) p.accentText else p.appTextPrimary)
        (followSystemBtn.background as? GradientDrawable)?.apply {
            setColor(if (isAuto) p.accentBg else p.appBg)
            setStroke(if (isAuto) 0 else dp(1f), p.appBorder)
        }

        val selectedId = state?.selectedFeaturedThemeId
        for ((theme, tile) in featuredThemeTiles) {
            val active = (theme.id == selectedId)
            tile.setTextColor(if (active) p.candPrimaryText else p.appTextPrimary)
            tile.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            (tile.background as? GradientDrawable)?.apply {
                setColor(if (active) p.candPrimaryBg else p.appBg)
                setStroke(if (active) dp(2f) else dp(1f), if (active) p.accentBg else p.appBorder)
            }
        }

        if (advThemeBadge.visibility == View.VISIBLE) {
            advThemeBadge.setTextColor(p.candPrimaryText)
            (advThemeBadge.background as? GradientDrawable)?.apply {
                setColor(p.candPrimaryBg)
                setStroke(dp(1f), p.accentBg)
            }
        }
    }

    // -------------------------------------------------------------------------
    // Card 3: Keyboard Height (3-tier) + Font Size (3-tier) + Live Resize
    // -------------------------------------------------------------------------
    private fun buildCard3HeightFontAndResize(parent: LinearLayout) {
        val card = makeCard()
        card.addView(makeCardHeaderRow(AppI18n.t("basic.c3.title", "鍵盤高度與字體大小")))

        // Height row
        val heightHeader = makeSubHeaderRow(AppI18n.t("basic.c3.height", "鍵盤高度"))
        heightCustomBadge = makeBadgeView { onJumpToAdvanced("ergonomics", null) }
        heightHeader.addView(heightCustomBadge)
        card.addView(heightHeader)

        val heightOptions = HeightTier.entries.map { it to "${it.localizedLabel()} ${it.percent}%" }
        renderHeightPills = buildSegmentedBar(card, heightOptions) { tier ->
            onBasicAction(BasicAction.SelectHeightTier(tier))
        }

        card.addView(makeHairline().apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1f),
            ).apply {
                topMargin = dp(10f)
                bottomMargin = dp(10f)
            }
        })

        // Font row
        val fontHeader = makeSubHeaderRow(AppI18n.t("basic.c3.font", "字體大小"))
        fontCustomBadge = makeBadgeView { onJumpToAdvanced("ergonomics", null) }
        fontHeader.addView(fontCustomBadge)
        card.addView(fontHeader)

        val fontOptions = FontTier.entries.map { it to it.localizedLabel() }
        renderFontPills = buildSegmentedBar(card, fontOptions) { tier ->
            onBasicAction(BasicAction.SelectFontTier(tier))
        }

        card.addView(makeHairline().apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1f),
            ).apply {
                topMargin = dp(10f)
                bottomMargin = dp(10f)
            }
        })

        val slidersIcon = SettingsIconDrawable(SettingsIcon.SLIDERS, dp(16f), currentPalette.appTextPrimary, strokePx)
        val liveResizeBtn = TextView(activity).apply {
            text = AppI18n.t("basic.c3.live_resize", "開啟真實鍵盤四邊拖拉")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setCompoundDrawables(slidersIcon, null, null, null)
            compoundDrawablePadding = dp(7f)
            minimumHeight = dp(42f)
            setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
            setOnClickListener { onLaunchLiveResize() }
        }
        oneHandedSubTv = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            setPadding(0, dp(6f), 0, 0)
            visibility = View.GONE
        }
        basicThemeAppliers.add { p ->
            slidersIcon.setIconColor(p.appTextPrimary)
            liveResizeBtn.setTextColor(p.appTextPrimary)
            (liveResizeBtn.background as? GradientDrawable)?.apply {
                setColor(p.appBg)
                setStroke(dp(1f), p.appBorder)
            }
            oneHandedSubTv.setTextColor(p.accentBg)
        }
        card.addView(liveResizeBtn)
        card.addView(oneHandedSubTv)
        parent.addView(card)
    }

    private fun styleCard3Dynamic(p: ImeThemePalette) {
        renderHeightPills(lastViewState?.selectedHeightTier, p)
        renderFontPills(lastViewState?.selectedFontTier, p)
        styleBadge(heightCustomBadge, p, warn = false)
        styleBadge(fontCustomBadge, p, warn = false)
    }

    // -------------------------------------------------------------------------
    // Card 4: 5 Common Typing Experience Toggles
    // -------------------------------------------------------------------------
    private fun buildCard4TypingExperience(parent: LinearLayout) {
        val card = makeCard()
        card.addView(makeCardHeaderRow(AppI18n.t("basic.c4.title", "常用打字體驗")))

        numberRowEnSwitch = addSwitchRow(
            parent = card,
            title = AppI18n.t("basic.c4.num_en_t", "英文頂部數字列"),
            subtitle = AppI18n.t("basic.c4.num_en_s", "於英文鍵盤上方常駐 1–0 數字排（僅影響英文鍵盤）"),
            addHairlineAfter = true,
        ) { checked ->
            onBasicAction(BasicAction.SetNumberRowEnglish(checked))
        }

        candidateHiddenBadge = makeBadgeView { onJumpToAdvanced("ergonomics", null) }
        candidateAutoCollapseSwitch = addSwitchRow(
            parent = card,
            title = AppI18n.t("basic.c4.cand_t", "候選列空時自動收合"),
            subtitle = AppI18n.t("basic.c4.cand_s", "無候選字詞時自動收合，保留更大瀏覽空間"),
            addHairlineAfter = true,
            badges = listOf(candidateHiddenBadge),
        ) { checked ->
            onBasicAction(BasicAction.SetCandidateAutoCollapse(checked))
        }

        smartAssistPartialBadge = makeBadgeView { onJumpToAdvanced("ergonomics", null) }
        smartAssistHiddenBadge = makeBadgeView { onJumpToAdvanced("ergonomics", null) }
        smartAssistSwitch = addSwitchRow(
            parent = card,
            title = AppI18n.t("basic.c4.smart_t", "智慧聯想與拼字建議"),
            subtitle = AppI18n.t("basic.c4.smart_s", "同時開關中文下一詞預測與英文拼字建議"),
            addHairlineAfter = true,
            badges = listOf(smartAssistPartialBadge, smartAssistHiddenBadge),
        ) { checked ->
            onBasicAction(BasicAction.SetSmartAssist(checked))
        }

        toolbarHiddenBadge = makeBadgeView { onJumpToAdvanced("ergonomics", null) }
        toolbarAutoCollapseSwitch = addSwitchRow(
            parent = card,
            title = AppI18n.t("basic.c4.tb_t", "頂部工具列自動收合"),
            subtitle = AppI18n.t("basic.c4.tb_s", "空輸入框時自動收合，打字或複製時即刻展開"),
            addHairlineAfter = true,
            badges = listOf(toolbarHiddenBadge),
        ) { checked ->
            onBasicAction(BasicAction.SetToolbarAutoCollapse(checked))
        }

        val hapticHeader = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10f), 0, dp(6f))
        }
        val hapticTitleTv = TextView(activity).apply {
            text = AppI18n.t("basic.c4.haptic_t", "按鍵震動手感")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val hapticAdvLink = TextView(activity).apply {
            text = AppI18n.t("basic.c4.adv_tune", "進階微調 ›")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { onJumpToAdvanced("ergonomics", null) }
        }
        hapticCustomBadge = makeBadgeView { onJumpToAdvanced("ergonomics", null) }
        basicThemeAppliers.add { p ->
            hapticTitleTv.setTextColor(p.appTextPrimary)
            hapticAdvLink.setTextColor(p.accentBg)
        }
        hapticHeader.addView(hapticTitleTv)
        hapticHeader.addView(
            hapticCustomBadge,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(8f)
            },
        )
        hapticHeader.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
        hapticHeader.addView(hapticAdvLink)
        card.addView(hapticHeader)

        renderHapticPills = buildSegmentedBar(
            card,
            HapticTier.entries.map { it to it.localizedLabel() },
        ) { tier ->
            onBasicAction(BasicAction.SelectHapticTier(tier))
            if (tier.enabled) {
                val base = lastPrefs ?: KeyboardWanderPrefs()
                onPreviewHaptic(
                    base.copy(
                        hapticEnabled = true,
                        hapticDurationMs = tier.durationMs,
                        hapticAmplitudePercent = tier.amplitudePercent,
                        hapticWaveformMode = tier.waveformMode,
                    ),
                )
            }
        }
        card.addView(
            makeHairline().apply {
                (layoutParams as LinearLayout.LayoutParams).topMargin = dp(10f)
            },
        )

        val soundHeader = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10f), 0, dp(6f))
        }
        val soundTitleTv = TextView(activity).apply {
            text = AppI18n.t("basic.c4.sound_t", "按鍵音效（含機械軸合成音）")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val soundAdvLink = TextView(activity).apply {
            text = AppI18n.t("basic.c4.adv_tune", "進階微調 ›")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { onJumpToAdvanced("ergonomics", null) }
        }
        soundCustomBadge = makeBadgeView { onJumpToAdvanced("ergonomics", null) }
        basicThemeAppliers.add { p ->
            soundTitleTv.setTextColor(p.appTextPrimary)
            soundAdvLink.setTextColor(p.accentBg)
        }
        soundHeader.addView(soundTitleTv)
        soundHeader.addView(
            soundCustomBadge,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(8f)
            },
        )
        soundHeader.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
        soundHeader.addView(soundAdvLink)
        card.addView(soundHeader)

        val onSoundTierClick: (SoundTier) -> Unit = { tier ->
            onBasicAction(BasicAction.SelectSoundTier(tier))
            if (tier.enabled) {
                val base = lastPrefs ?: KeyboardWanderPrefs()
                onPreviewSound(
                    base.copy(
                        keySoundEnabled = true,
                        keySoundProfile = tier.profile,
                        keySoundVolume = if (base.keySoundVolume == 0) 50 else base.keySoundVolume,
                    ),
                )
            }
        }
        renderSoundPillsRow1 = buildSegmentedBar(
            card,
            listOf(SoundTier.MUTE, SoundTier.SYSTEM, SoundTier.SOFT).map { it to it.localizedLabel() },
            onSelect = onSoundTierClick,
        )
        val soundRowSpacer = View(activity).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(6f))
        }
        card.addView(soundRowSpacer)
        renderSoundPillsRow2 = buildSegmentedBar(
            card,
            listOf(SoundTier.RED, SoundTier.BROWN, SoundTier.BLUE).map { it to it.localizedLabel() },
            onSelect = onSoundTierClick,
        )

        parent.addView(card)
    }

    private fun styleCard4Dynamic(p: ImeThemePalette) {
        val state = lastViewState
        styleBadge(candidateHiddenBadge, p, warn = true)
        styleBadge(smartAssistPartialBadge, p, warn = false)
        styleBadge(smartAssistHiddenBadge, p, warn = true)
        styleBadge(toolbarHiddenBadge, p, warn = true)
        styleBadge(hapticCustomBadge, p, warn = false)
        styleBadge(soundCustomBadge, p, warn = false)
        if (::renderHapticPills.isInitialized) {
            renderHapticPills(state?.selectedHapticTier, p)
        }
        if (::renderSoundPillsRow1.isInitialized) {
            renderSoundPillsRow1(state?.selectedSoundTier, p)
        }
        if (::renderSoundPillsRow2.isInitialized) {
            renderSoundPillsRow2(state?.selectedSoundTier, p)
        }
    }

    // -------------------------------------------------------------------------
    // Card 5: Offline Voice Dual-Source & 3-Tier Offline Packs + Handwriting Row
    // -------------------------------------------------------------------------
    private fun buildCard5VoiceAndHandwriting(parent: LinearLayout) {
        card5View = makeCard()
        val header = makeCardHeaderRow(AppI18n.t("basic.c5.title", "離線語音與手寫"))
        card5View.addView(header)

        renderVoiceSourcePills = buildSegmentedBar(
            card5View,
            listOf(
                VoiceSource.OFFLINE to AppI18n.t("basic.c5.src_offline", "離線語音"),
                VoiceSource.GOOGLE to AppI18n.t("basic.c5.src_google", "Google 語音"),
            ),
            outPills = voiceSourcePills,
        ) { source ->
            if (lockedVoiceSource == source) return@buildSegmentedBar
            stageVoiceAction(BasicAction.SelectVoiceSource(source))
        }

        voiceConfirmStrip = VoiceSwitchConfirmStrip(
            context = activity,
            onCancel = {
                stagedVoiceMode = null
                stagedVoiceAction = null
                styleCard5Dynamic(currentPalette)
            },
            onConfirm = { targetMode ->
                val act = stagedVoiceAction
                val curPrefs = lastPrefs
                val vs = lastViewState
                stagedVoiceMode = null
                stagedVoiceAction = null
                if (act != null && curPrefs != null && vs != null) {
                    val liveAvail = effectiveVoiceAvailability(vs, lastDownloadState?.voice)
                    val check = BasicSettingsProjection.applyAction(
                        prefs = curPrefs,
                        preferredOfflineVoiceMode = vs.preferredOfflineVoiceMode,
                        voiceAvailability = liveAvail,
                        action = act,
                    )
                    if (check.blockedMessage != null) {
                        SettingsFeedbackGuard.showToast(activity, check.blockedMessage, Toast.LENGTH_LONG)
                    } else {
                        onBasicAction(act)
                        VoiceSwitchConfirmStrip.showConfirmedToast(activity, targetMode)
                    }
                }
                styleCard5Dynamic(currentPalette)
            },
        )
        card5View.addView(
            voiceConfirmStrip,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8f) },
        )

        voiceSourceHintTv = TextView(activity).apply {
            text = AppI18n.t("basic.c5.hint_free", "可自由選擇下方離線語音包（免下載仍可正常打字）")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(6f), 0, dp(6f))
        }
        basicThemeAppliers.add { p ->
            voiceSourceHintTv.setTextColor(p.appTextSecondary)
        }
        card5View.addView(voiceSourceHintTv)

        // 3 offline voice tiers container (Light TinyASR / Mid X-ASR / High Qwen3-ASR): NEVER hidden in Google mode
        voicePacksContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }

        val (tinyRow, tinyLabel, tinyPill) = buildPackRow {
            if (TinyAsrPackDownloader.isDownloading()) {
                onJumpToAdvanced("offline_ai", "tinyasr")
                return@buildPackRow
            }
            val installed = lastViewState?.voiceAvailability?.tinyAsrInstalled
                ?: OfflineModelRegistry.isTinyAsrReady(activity)
            if (installed) {
                stageVoiceAction(BasicAction.SelectOfflineVoicePack(KeyboardWanderPrefs.VOICE_TINYASR))
            } else {
                stagedVoiceMode = null
                stagedVoiceAction = null
                styleCard5Dynamic(currentPalette)
                onJumpToAdvanced("offline_ai", "tinyasr")
            }
        }
        tinyAsrRowLabel = tinyLabel
        tinyAsrPill = tinyPill
        tinyAsrManageBtn = TextView(activity).apply {
            text = AppI18n.t("basic.c5.manage_short", "語系")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8f), dp(5f), dp(8f), dp(5f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            visibility = View.GONE
            setOnClickListener { onJumpToAdvanced("offline_ai", "tinyasr") }
        }
        tinyRow.addView(
            tinyAsrManageBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = dp(6f) },
        )
        voicePacksContainer.addView(tinyRow)
        voicePacksContainer.addView(makeHairline())

        lateinit var zCtcRowRef: LinearLayout
        val (zCtcRow, zCtcLabel, zCtcPill) = buildPackRow {
            val pack = VoiceModelDownloader.Pack.ZIPFORMER_CTC_ZH
            val dl = lastDownloadState?.voice
            if (dl?.isBusy == true && dl.activePack == pack) {
                return@buildPackRow
            }
            if (VoiceDownloadQueue.isMainQueued(pack)) {
                if (VoiceDownloadQueue.removeQueuedMain(pack)) {
                    SettingsFeedbackGuard.showToast(
                        activity,
                        AppI18n.tf("dl.queue.removed", "已從下載佇列移除：{name}", "name" to pack.localizedDisplayName()),
                        Toast.LENGTH_SHORT,
                    )
                }
                return@buildPackRow
            }
            val installed = dl?.zipformerCtcInstalled ?: lastViewState?.voiceAvailability?.zipformerCtcInstalled ?: false
            if (installed) {
                stageVoiceAction(BasicAction.SelectOfflineVoicePack(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC))
            } else {
                stagedVoiceMode = null
                stagedVoiceAction = null
                styleCard5Dynamic(currentPalette)
                onStartVoiceDownload(pack)
            }
        }
        zCtcRowRef = zCtcRow
        zipformerCtcRowLabel = zCtcLabel
        zipformerCtcPill = zCtcPill
        voicePacksContainer.addView(zCtcRow)
        voicePacksContainer.addView(makeHairline())

        lateinit var fCtcRowRef: LinearLayout
        val (fCtcRow, fCtcLabel, fCtcPill) = buildPackRow {
            val pack = VoiceModelDownloader.Pack.FIRERED_ASR2_CTC
            val dl = lastDownloadState?.voice
            if (dl?.isBusy == true && dl.activePack == pack) {
                return@buildPackRow
            }
            if (VoiceDownloadQueue.isMainQueued(pack)) {
                if (VoiceDownloadQueue.removeQueuedMain(pack)) {
                    SettingsFeedbackGuard.showToast(
                        activity,
                        AppI18n.tf("dl.queue.removed", "已從下載佇列移除：{name}", "name" to pack.localizedDisplayName()),
                        Toast.LENGTH_SHORT,
                    )
                }
                return@buildPackRow
            }
            val installed = dl?.fireRedCtcInstalled ?: lastViewState?.voiceAvailability?.fireRedCtcInstalled ?: false
            if (installed) {
                stageVoiceAction(BasicAction.SelectOfflineVoicePack(KeyboardWanderPrefs.VOICE_FIRERED_CTC))
            } else {
                stagedVoiceMode = null
                stagedVoiceAction = null
                styleCard5Dynamic(currentPalette)
                onStartVoiceDownload(pack)
            }
        }
        fCtcRowRef = fCtcRow
        fireRedCtcRowLabel = fCtcLabel
        fireRedCtcPill = fCtcPill
        voicePacksContainer.addView(fCtcRow)

        // Voice download progress + cancel strip
        voiceDlContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4f), 0, dp(6f))
            visibility = View.GONE
        }
        val dlTopRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        voiceDlStatusTv = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        voiceCancelBtn = TextView(activity).apply {
            text = AppI18n.t("basic.dl.cancel", "取消下載")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
            background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
            setOnClickListener { onCancelVoiceDownload() }
        }
        dlTopRow.addView(voiceDlStatusTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        dlTopRow.addView(voiceCancelBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        voiceProgressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = 0
        }
        voiceDlContainer.addView(dlTopRow)
        voiceDlContainer.addView(
            voiceProgressBar,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(6f),
            ).apply { topMargin = dp(5f) },
        )
        basicThemeAppliers.add { p ->
            voiceCancelBtn.setTextColor(p.warnText)
            (voiceCancelBtn.background as? GradientDrawable)?.setColor(p.warnBg)
            voiceProgressBar.progressTintList = ColorStateList.valueOf(p.accentBg)
            voiceProgressBar.progressBackgroundTintList = ColorStateList.valueOf(p.appBorder)
        }
        voicePacksContainer.addView(voiceDlContainer)

        card5View.addView(voicePacksContainer)
        card5View.addView(makeHairline())

        // Handwriting download row (direct start on click, zero POST_NOTIFICATIONS prompt)
        val (hRow, hLabel, hPill) = buildPackRow {
            val hw = lastDownloadState?.handwriting
            when {
                hw == null -> onStartHandwritingDownload()
                hw.inFlight -> SettingsFeedbackGuard.showToast(activity, AppI18n.t("basic.hw.toast_dl", "離線手寫模型下載中，請稍候…"), Toast.LENGTH_SHORT)
                hw.modelDownloaded -> SettingsFeedbackGuard.showToast(activity, AppI18n.t("basic.hw.toast_ready", "繁體草書離線手寫包已就緒，長按句號 . 即可開啟"), Toast.LENGTH_SHORT)
                else -> onStartHandwritingDownload()
            }
        }
        hwRowView = hRow
        hwRowLabel = hLabel
        hwPill = hPill
        card5View.addView(hwRowView)

        hwProgressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
        }
        basicThemeAppliers.add { p ->
            hwProgressBar.indeterminateTintList = ColorStateList.valueOf(p.accentBg)
        }
        card5View.addView(
            hwProgressBar,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(6f),
            ).apply { topMargin = dp(2f) },
        )

        parent.addView(card5View)
    }

    private fun buildPackRow(onClick: () -> Unit): Triple<LinearLayout, TextView, TextView> {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10f), 0, dp(10f))
            isClickable = true
            setOnClickListener { onClick() }
        }
        val label = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, 0, dp(10f), 0)
        }
        val pill = TextView(activity).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
        }
        row.addView(label, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(pill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        return Triple(row, label, pill)
    }

    private fun effectiveVoiceAvailability(vs: BasicViewState, dl: VoiceDownloadState?): VoiceAvailability {
        val base = vs.voiceAvailability
        if (dl == null) return base
        return base.copy(
            zipformerCtcInstalled = dl.zipformerCtcInstalled,
            fireRedCtcInstalled = dl.fireRedCtcInstalled,
        )
    }

    private fun isVoiceModeReady(mode: Int, avail: VoiceAvailability?): Boolean {
        if (avail == null) return false
        return if (mode == KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM) {
            avail.speechServiceReady
        } else {
            avail.isModeReady(mode)
        }
    }

    private fun pruneStagedVoiceIfInvalid() {
        val staged = stagedVoiceMode ?: return
        val vs = lastViewState
        val liveAvail = vs?.let { effectiveVoiceAvailability(it, lastDownloadState?.voice) }
        if (vs == null || staged == vs.voiceEngineMode || !isVoiceModeReady(staged, liveAvail)) {
            stagedVoiceMode = null
            stagedVoiceAction = null
        }
    }

    private fun stageVoiceAction(action: BasicAction) {
        val vs = lastViewState ?: return
        val curPrefs = lastPrefs ?: return
        val liveAvail = effectiveVoiceAvailability(vs, lastDownloadState?.voice)
        val mutation = BasicSettingsProjection.applyAction(
            prefs = curPrefs,
            preferredOfflineVoiceMode = vs.preferredOfflineVoiceMode,
            voiceAvailability = liveAvail,
            action = action,
        )
        if (mutation.blockedMessage != null) {
            stagedVoiceMode = null
            stagedVoiceAction = null
            val sourceToLock = (action as? BasicAction.SelectVoiceSource)?.source
            SettingsFeedbackGuard.showToast(
                context = activity,
                message = mutation.blockedMessage,
                duration = Toast.LENGTH_LONG,
                lockKey = sourceToLock?.let { "voice_source_${it.name}" },
                onLockChanged = if (sourceToLock != null) {
                    { locked ->
                        lockedVoiceSource = if (locked) {
                            sourceToLock
                        } else if (lockedVoiceSource == sourceToLock) {
                            null
                        } else {
                            lockedVoiceSource
                        }
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            styleCard5Dynamic(currentPalette)
                        }
                    }
                } else {
                    null
                },
            )
            styleCard5Dynamic(currentPalette)
            return
        }
        val targetMode = mutation.applyToPrefs(curPrefs).voiceEngineMode
        if (targetMode == vs.voiceEngineMode) {
            stagedVoiceMode = null
            stagedVoiceAction = null
            VoiceSwitchConfirmStrip.showAlreadyActiveToast(activity, vs.voiceEngineMode)
        } else {
            stagedVoiceMode = targetMode
            stagedVoiceAction = action
        }
        styleCard5Dynamic(currentPalette)
    }

    private fun styleCard5Dynamic(p: ImeThemePalette) {
        val vs = lastViewState
        val dl = lastDownloadState
        val voiceDl = dl?.voice
        val activeMode = vs?.voiceEngineMode ?: KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC
        val liveAvail = vs?.let { effectiveVoiceAvailability(it, voiceDl) }
        val activeReady = isVoiceModeReady(activeMode, liveAvail)
        val pendingMode = stagedVoiceMode?.takeIf { it != activeMode && isVoiceModeReady(it, liveAvail) }

        val displaySource = when {
            pendingMode == KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM -> VoiceSource.GOOGLE
            pendingMode != null -> VoiceSource.OFFLINE
            else -> vs?.voiceSource
        }
        renderVoiceSourcePills(displaySource, p)
        for ((src, pill) in voiceSourcePills) {
            val isLocked = lockedVoiceSource == src
            pill.isEnabled = !isLocked
            pill.isClickable = !isLocked
            pill.alpha = if (isLocked) 0.45f else 1.0f
        }
        voiceConfirmStrip.render(activeMode, activeReady, pendingMode, p)

        val dimmed = (pendingMode ?: activeMode) == KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM
        voicePacksContainer.alpha = if (dimmed) 0.62f else 1.0f

        voiceSourceHintTv.text = when {
            pendingMode != null -> AppI18n.t("basic.c5.hint_pending", "已預選切換目標，請點擊上方「確定啟用」才會真正切換")
            vs?.isGoogleVoiceActive == true -> AppI18n.t("basic.c5.hint_google", "目前使用 Google 語音（下方離線語音包目前非使用中，點選可切換或下載）")
            liveAvail != null && !liveAvail.anyOfflineReady -> AppI18n.t("basic.c5.hint_none", "尚未安裝離線語音包；可點選下方任一語音包下載")
            !activeReady -> AppI18n.t("basic.c5.hint_missing", "目前設定的語音包尚未下載；請點選已安裝包並按「確定啟用」或下載目前語音包")
            else -> AppI18n.t("basic.c5.hint_ready", "100% 本機離線語音運作中；點選已安裝包並按「確定啟用」即可切換")
        }

        val tinyInstalled = vs?.voiceAvailability?.tinyAsrInstalled ?: false
        val zCtcInstalled = voiceDl?.zipformerCtcInstalled ?: vs?.voiceAvailability?.zipformerCtcInstalled ?: false
        val fCtcInstalled = voiceDl?.fireRedCtcInstalled ?: vs?.voiceAvailability?.fireRedCtcInstalled ?: false
        val zCtcDownloading = voiceDl?.isBusy == true && voiceDl.activePack == VoiceModelDownloader.Pack.ZIPFORMER_CTC_ZH
        val fCtcDownloading = voiceDl?.isBusy == true && voiceDl.activePack == VoiceModelDownloader.Pack.FIRERED_ASR2_CTC

        formatTitleSubtitle(
            tinyAsrRowLabel,
            AppI18n.t("basic.c5.light_t", "輕量（極速）· TinyASR (~29–38 MB／語)"),
            AppI18n.t("basic.c5.light_s", "18 國語系＋粵語 · 切換鍵盤語系自動載入對應包，極速省電"),
            p,
        )
        formatTitleSubtitle(
            zipformerCtcRowLabel,
            AppI18n.t("basic.c5.mid_t", "中階（平衡）· X-ASR (~168 MB)"),
            AppI18n.t("basic.c5.mid_s", "中英混說極準、自動標點、零幻覺省電（僅中英，全機型推薦）"),
            p,
        )
        formatTitleSubtitle(
            fireRedCtcRowLabel,
            AppI18n.t("basic.c5.high_t", "高階（識別度高）· Qwen3-ASR (~941 MB)"),
            AppI18n.t("basic.c5.high_s", "多國語系、台語／粵語與中英混說（建議 12 GB RAM 以上）"),
            p,
        )

        val tinyDownloading = TinyAsrPackDownloader.isDownloading()
        val tinyFirstQueuePos = com.keyboardwander.ipc.TinyAsrCatalog.PACKS
            .map { VoiceDownloadQueue.positionOfTiny(it) }
            .filter { it > 0 }
            .minOrNull() ?: 0
        if (tinyDownloading) {
            styleVoicePackPill(
                pill = tinyAsrPill,
                downloading = true,
                cancelling = TinyAsrPackDownloader.isCancelling(),
                installed = tinyInstalled,
                selected = vs?.tinyAsrSelected == true,
                pending = false,
                p = p,
            )
            tinyAsrManageBtn.visibility = View.GONE
        } else if (tinyInstalled) {
            styleVoicePackPill(
                pill = tinyAsrPill,
                downloading = false,
                cancelling = false,
                installed = true,
                selected = vs?.tinyAsrSelected == true,
                pending = pendingMode == KeyboardWanderPrefs.VOICE_TINYASR,
                p = p,
            )
            tinyAsrManageBtn.visibility = View.VISIBLE
            tinyAsrManageBtn.text = AppI18n.t("basic.c5.manage_short", "語系")
            tinyAsrManageBtn.setTextColor(p.candPrimaryText)
            (tinyAsrManageBtn.background as? GradientDrawable)?.apply {
                setColor(p.candPrimaryBg)
                setStroke(dp(1f), p.appBorder)
            }
        } else if (tinyFirstQueuePos > 0) {
            tinyAsrPill.text = AppI18n.tf("dl.queue.badge", "排隊中 #{pos}", "pos" to tinyFirstQueuePos)
            tinyAsrPill.setTextColor(p.candPrimaryText)
            (tinyAsrPill.background as? GradientDrawable)?.apply {
                setColor(p.candPrimaryBg)
                setStroke(dp(1.2f), p.accentBg)
            }
            tinyAsrManageBtn.visibility = View.GONE
        } else {
            tinyAsrPill.text = AppI18n.t("basic.c5.manage_langs", "管理語系 →")
            tinyAsrPill.setTextColor(p.candPrimaryText)
            (tinyAsrPill.background as? GradientDrawable)?.apply {
                setColor(p.candPrimaryBg)
                setStroke(dp(1f), p.appBorder)
            }
            tinyAsrManageBtn.visibility = View.GONE
        }
        styleVoicePackPill(
            pill = zipformerCtcPill,
            downloading = zCtcDownloading,
            cancelling = zCtcDownloading && (voiceDl?.isCancelling == true),
            installed = zCtcInstalled,
            selected = vs?.zipformerCtcSelected == true,
            pending = pendingMode == KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
            p = p,
            queuePosition = VoiceDownloadQueue.positionOfMain(VoiceModelDownloader.Pack.ZIPFORMER_CTC_ZH),
        )
        styleVoicePackPill(
            pill = fireRedCtcPill,
            downloading = fCtcDownloading,
            cancelling = fCtcDownloading && (voiceDl?.isCancelling == true),
            installed = fCtcInstalled,
            selected = vs?.fireRedCtcSelected == true,
            pending = pendingMode == KeyboardWanderPrefs.VOICE_FIRERED_CTC,
            p = p,
            queuePosition = VoiceDownloadQueue.positionOfMain(VoiceModelDownloader.Pack.FIRERED_ASR2_CTC),
        )

        if (voiceDl != null && voiceDl.isBusy) {
            voiceDlContainer.visibility = View.VISIBLE
            voiceProgressBar.visibility = View.VISIBLE
            val pct = if (voiceDl.totalBytes > 0L) {
                ((voiceDl.downloadedBytes * 1000L) / voiceDl.totalBytes).toInt().coerceIn(0, 1000)
            } else {
                0
            }
            voiceProgressBar.progress = pct
            val doneMb = voiceDl.downloadedBytes / (1024.0 * 1024.0)
            val totMb = voiceDl.totalBytes / (1024.0 * 1024.0)
            val baseStatus = voiceDl.statusLine.ifEmpty { AppI18n.t("basic.dl.downloading", "正在下載…") }
            voiceDlStatusTv.text = VoiceDownloadQueue.appendQueueSummary(
                String.format(Locale.US, "%s (%.1f / %.1f MB · %d%%)", baseStatus, doneMb, totMb, pct / 10),
            )
            voiceDlStatusTv.setTextColor(p.accentBg)
            voiceCancelBtn.visibility = View.VISIBLE
            voiceCancelBtn.isEnabled = !voiceDl.isCancelling
            voiceCancelBtn.alpha = if (voiceDl.isCancelling) 0.55f else 1f
            voiceCancelBtn.text = if (voiceDl.isCancelling) {
                AppI18n.t("basic.dl.cancelling", "取消中…")
            } else {
                AppI18n.t("basic.dl.cancel", "取消下載")
            }
        } else if (voiceDl != null && !voiceDl.lastError.isNullOrEmpty()) {
            voiceDlContainer.visibility = View.VISIBLE
            voiceProgressBar.visibility = View.GONE
            voiceCancelBtn.visibility = View.GONE
            voiceDlStatusTv.text = AppI18n.tf(
                "basic.dl.aborted",
                "下載中止：{err}（點擊上方語音包即可重試）",
                "err" to voiceDl.lastError.orEmpty(),
            )
            voiceDlStatusTv.setTextColor(p.warnText)
        } else {
            voiceDlContainer.visibility = View.GONE
        }

        // Handwriting row
        val hw = dl?.handwriting
        hwSubText = when {
            hw?.inFlight == true -> AppI18n.t("basic.hw.sub_dl", "長按句號 . 開啟 · 正在下載離線草書模型 (~18 MB)…")
            hw?.modelDownloaded == true -> AppI18n.t("basic.hw.sub_ok", "長按句號 . 開啟 · 已就緒，飛航模式也能離線手寫")
            !hw?.lastError.isNullOrEmpty() -> AppI18n.tf("basic.hw.sub_err", "長按句號 . 開啟 · 下載失敗：{err}", "err" to hw?.lastError.orEmpty())
            else -> AppI18n.t("basic.hw.sub_default", "長按句號 . 開啟 · 支援鍵盤疊寫與生僻字讀音反查")
        }
        formatTitleSubtitle(hwRowLabel, AppI18n.t("basic.hw.title", "繁體草書離線手寫包 (~18 MB)"), hwSubText, p)
        hwProgressBar.visibility = if (hw?.inFlight == true) View.VISIBLE else View.GONE

        when {
            hw?.inFlight == true -> {
                hwPill.text = AppI18n.t("basic.pill.downloading", "下載中…")
                hwPill.setTextColor(p.accentText)
                (hwPill.background as? GradientDrawable)?.apply {
                    setColor(p.accentBg)
                    setStroke(0, Color.TRANSPARENT)
                }
            }
            hw?.modelDownloaded == true -> {
                hwPill.text = AppI18n.t("basic.pill.ready", "已就緒 ✓")
                hwPill.setTextColor(p.candPrimaryText)
                (hwPill.background as? GradientDrawable)?.apply {
                    setColor(p.candPrimaryBg)
                    setStroke(0, Color.TRANSPARENT)
                }
            }
            !hw?.lastError.isNullOrEmpty() -> {
                hwPill.text = AppI18n.t("basic.pill.retry", "失敗・重試")
                hwPill.setTextColor(p.warnText)
                (hwPill.background as? GradientDrawable)?.apply {
                    setColor(p.warnBg)
                    setStroke(dp(1f), p.warnText)
                }
            }
            else -> {
                hwPill.text = AppI18n.t("basic.pill.download", "點擊下載")
                hwPill.setTextColor(p.appTextPrimary)
                (hwPill.background as? GradientDrawable)?.apply {
                    setColor(p.appBg)
                    setStroke(dp(1f), p.appBorder)
                }
            }
        }
    }

    private fun styleVoicePackPill(
        pill: TextView,
        downloading: Boolean,
        cancelling: Boolean,
        installed: Boolean,
        selected: Boolean,
        pending: Boolean,
        p: ImeThemePalette,
        queuePosition: Int = 0,
    ) {
        when {
            downloading -> {
                pill.text = if (cancelling) {
                    AppI18n.t("basic.pill.cancelling", "取消中…")
                } else {
                    AppI18n.t("basic.pill.downloading", "下載中…")
                }
                pill.setTextColor(p.accentText)
                (pill.background as? GradientDrawable)?.apply {
                    setColor(p.accentBg)
                    setStroke(0, Color.TRANSPARENT)
                }
            }
            !installed && queuePosition > 0 -> {
                pill.text = AppI18n.tf("dl.queue.badge", "排隊中 #{pos}", "pos" to queuePosition)
                pill.setTextColor(p.candPrimaryText)
                (pill.background as? GradientDrawable)?.apply {
                    setColor(p.candPrimaryBg)
                    setStroke(dp(1.2f), p.accentBg)
                }
            }
            installed && pending -> {
                pill.text = AppI18n.t("basic.pill.pending", "待確定啟用 ●")
                pill.setTextColor(p.candPrimaryText)
                (pill.background as? GradientDrawable)?.apply {
                    setColor(p.candPrimaryBg)
                    setStroke(dp(1.4f), p.accentBg)
                }
            }
            installed && selected -> {
                pill.text = AppI18n.t("basic.pill.active", "使用中 ✓")
                pill.setTextColor(p.accentText)
                (pill.background as? GradientDrawable)?.apply {
                    setColor(p.accentBg)
                    setStroke(0, Color.TRANSPARENT)
                }
            }
            installed -> {
                pill.text = AppI18n.t("basic.pill.switch_confirm", "切換（需確定）")
                pill.setTextColor(p.candPrimaryText)
                (pill.background as? GradientDrawable)?.apply {
                    setColor(p.candPrimaryBg)
                    setStroke(0, Color.TRANSPARENT)
                }
            }
            else -> {
                pill.text = AppI18n.t("basic.pill.download", "點擊下載")
                pill.setTextColor(p.appTextPrimary)
                (pill.background as? GradientDrawable)?.apply {
                    setColor(p.appBg)
                    setStroke(dp(1f), p.appBorder)
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Card 6: Offline Translation (zh / en / ja / ko)
    // -------------------------------------------------------------------------
    private fun buildCard6TranslateFourLangs(parent: LinearLayout) {
        card6View = makeCard()
        card6View.addView(makeCardHeaderRow(AppI18n.t("basic.c6.title", "離線翻譯包（10 國語言互譯）")))

        val descTv = TextView(activity).apply {
            text = AppI18n.t("basic.c6.desc", "下載後可在鍵盤工具列即時雙向翻譯，飛航模式也能使用，文字絕不上傳。")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, 0, 0, dp(8f))
        }
        txStatusTv = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, 0, 0, dp(6f))
            visibility = View.GONE
        }
        txProgressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
        }
        txActionBtn = TextView(activity).apply {
            text = AppI18n.t("basic.c6.checking", "正在檢查已安裝語言包…")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            minimumHeight = dp(42f)
            setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
            isEnabled = false
            setOnClickListener {
                val tx = lastDownloadState?.translate ?: return@setOnClickListener
                if (tx.isDownloading) {
                    val hasUnqueued = tx.missingBasicFourLangs.any {
                        it != tx.activeLangCode && it !in tx.pendingQueue
                    }
                    if (hasUnqueued) {
                        onStartBasicFourTranslateDownload()
                    }
                    return@setOnClickListener
                }
                if (!tx.modelsLoaded) {
                    if (!tx.lastError.isNullOrEmpty()) {
                        onRetryFailedTranslateBatch()
                    }
                    return@setOnClickListener
                }
                if (tx.missingBasicFourLangs.isEmpty()) return@setOnClickListener
                if (tx.failedBatchRemaining.isNotEmpty() || tx.failedLangCode != null) {
                    onRetryFailedTranslateBatch()
                } else {
                    onStartBasicFourTranslateDownload()
                }
            }
        }

        val pillsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        txCapsules.clear()
        DownloadStateMachine.BASIC_FOUR_LANGS.forEachIndexed { idx, code ->
            val cap = TextView(activity).apply {
                text = "$code ${TranslateLanguageCatalog.localizedShortName(code)}"
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(4f), dp(6f), dp(4f), dp(6f))
                background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            }
            txCapsules[code] = cap
            pillsRow.addView(
                cap,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = dp(6f)
                },
            )
        }

        val manageAllBtn = TextView(activity).apply {
            text = AppI18n.t("basic.c6.manage_all", "管理全部 10 國語言 →")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
            setOnClickListener { onJumpToAdvanced("offline_ai", "translate") }
        }

        basicThemeAppliers.add { p ->
            descTv.setTextColor(p.appTextSecondary)
            txProgressBar.indeterminateTintList = ColorStateList.valueOf(p.accentBg)
            manageAllBtn.setTextColor(p.accentBg)
            (manageAllBtn.background as? GradientDrawable)?.apply {
                setColor(p.appBg)
                setStroke(dp(1f), p.appBorder)
            }
        }

        card6View.addView(descTv)
        card6View.addView(txStatusTv)
        card6View.addView(
            txProgressBar,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(6f),
            ).apply { bottomMargin = dp(8f) },
        )
        card6View.addView(
            txActionBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(10f) },
        )
        card6View.addView(
            pillsRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(10f) },
        )
        card6View.addView(manageAllBtn)
        parent.addView(card6View)
    }

    private fun styleCard6Dynamic(p: ImeThemePalette) {
        val tx = lastDownloadState?.translate

        if (tx == null || !tx.modelsLoaded) {
            val initError = tx?.lastError
            if (!initError.isNullOrEmpty()) {
                txStatusTv.visibility = View.VISIBLE
                txStatusTv.text = AppI18n.tf("basic.c6.fail", "操作失敗：{err}", "err" to initError)
                txStatusTv.setTextColor(p.warnText)
                txProgressBar.visibility = View.GONE
                txActionBtn.text = AppI18n.t("basic.c6.reinit", "重新初始化離線翻譯模組")
                txActionBtn.isEnabled = true
                txActionBtn.alpha = 1f
                txActionBtn.setTextColor(p.warnText)
                (txActionBtn.background as? GradientDrawable)?.apply {
                    setColor(p.warnBg)
                    setStroke(dp(1f), p.warnText)
                }
            } else {
                txStatusTv.visibility = View.GONE
                txProgressBar.visibility = View.GONE
                txActionBtn.text = AppI18n.t("basic.c6.checking", "正在檢查已安裝語言包…")
                txActionBtn.isEnabled = false
                txActionBtn.alpha = 0.6f
                txActionBtn.setTextColor(p.appTextSecondary)
                (txActionBtn.background as? GradientDrawable)?.apply {
                    setColor(p.appBg)
                    setStroke(dp(1f), p.appBorder)
                }
            }
        } else if (tx.isDownloading) {
            val activeCode = tx.activeLangCode!!
            val remaining = tx.pendingQueue.size
            txStatusTv.visibility = View.VISIBLE
            val name = TranslateLanguageCatalog.localizedDisplayName(activeCode)
            val shortName = TranslateLanguageCatalog.localizedShortName(activeCode)
            txStatusTv.text = if (remaining > 0) {
                AppI18n.tf("basic.c6.dl_queue", "正在下載 {name}（其餘 {count} 語排隊中）…", "name" to name, "count" to remaining)
            } else {
                AppI18n.tf("basic.c6.dl_one", "正在下載 {name}…", "name" to name)
            }
            txStatusTv.setTextColor(p.accentBg)
            txProgressBar.visibility = View.VISIBLE
            val hasUnqueuedBasic = tx.missingBasicFourLangs.any {
                it != tx.activeLangCode && it !in tx.pendingQueue
            }
            if (hasUnqueuedBasic) {
                val n = tx.missingBasicFourLangs.count { it != tx.activeLangCode && it !in tx.pendingQueue }
                txActionBtn.text = AppI18n.tf("basic.c6.dl_btn", "下載中：{name}…", "name" to shortName) + " (+" + n + ")"
                txActionBtn.isEnabled = true
                txActionBtn.alpha = 1f
            } else {
                txActionBtn.text = AppI18n.tf("basic.c6.dl_btn", "下載中：{name}…", "name" to shortName)
                txActionBtn.isEnabled = false
                txActionBtn.alpha = 0.65f
            }
            txActionBtn.setTextColor(p.accentText)
            (txActionBtn.background as? GradientDrawable)?.apply {
                setColor(p.accentBg)
                setStroke(0, Color.TRANSPARENT)
            }
        } else if (tx.missingBasicFourLangs.isEmpty()) {
            txStatusTv.visibility = View.GONE
            txProgressBar.visibility = View.GONE
            txActionBtn.text = AppI18n.t("basic.c6.all_ready", "常用四語已全部就緒 ✓")
            txActionBtn.isEnabled = false
            txActionBtn.alpha = 1f
            txActionBtn.setTextColor(p.candPrimaryText)
            (txActionBtn.background as? GradientDrawable)?.apply {
                setColor(p.candPrimaryBg)
                setStroke(0, Color.TRANSPARENT)
            }
        } else if (tx.failedBatchRemaining.isNotEmpty() || tx.failedLangCode != null) {
            val retryCount = tx.remainingRetryCount.takeIf { it > 0 } ?: tx.missingBasicFourLangs.size
            txProgressBar.visibility = View.GONE
            if (!tx.lastError.isNullOrEmpty()) {
                txStatusTv.visibility = View.VISIBLE
                txStatusTv.text = tx.lastError
                txStatusTv.setTextColor(p.warnText)
            } else {
                txStatusTv.visibility = View.GONE
            }
            txActionBtn.text = AppI18n.tf("basic.c6.retry_n", "重試剩餘 {n} 語（約 {mb} MB）", "n" to retryCount, "mb" to (retryCount * 30))
            txActionBtn.isEnabled = true
            txActionBtn.alpha = 1f
            txActionBtn.setTextColor(p.warnText)
            (txActionBtn.background as? GradientDrawable)?.apply {
                setColor(p.warnBg)
                setStroke(dp(1f), p.warnText)
            }
        } else {
            val n = tx.missingBasicFourLangs.size
            txProgressBar.visibility = View.GONE
            if (!tx.lastError.isNullOrEmpty()) {
                txStatusTv.visibility = View.VISIBLE
                txStatusTv.text = tx.lastError
                txStatusTv.setTextColor(p.warnText)
            } else {
                txStatusTv.visibility = View.GONE
            }
            txActionBtn.text = AppI18n.tf("basic.c6.dl_all_n", "一鍵下載常用四語（剩餘 {n} 語，約 {mb} MB）", "n" to n, "mb" to (n * 30))
            txActionBtn.isEnabled = true
            txActionBtn.alpha = 1f
            txActionBtn.setTextColor(p.accentText)
            (txActionBtn.background as? GradientDrawable)?.apply {
                setColor(p.accentBg)
                setStroke(0, Color.TRANSPARENT)
            }
        }

        for ((code, cap) in txCapsules) {
            val installed = tx?.isLangInstalled(code) == true
            val downloading = tx?.isLangDownloading(code) == true
            val short = TranslateLanguageCatalog.localizedShortName(code)
            when {
                downloading -> {
                    cap.text = "$code $short ↓"
                    cap.setTextColor(p.accentText)
                    (cap.background as? GradientDrawable)?.apply {
                        setColor(p.accentBg)
                        setStroke(0, Color.TRANSPARENT)
                    }
                }
                installed -> {
                    cap.text = "$code $short ✓"
                    cap.setTextColor(p.candPrimaryText)
                    (cap.background as? GradientDrawable)?.apply {
                        setColor(p.candPrimaryBg)
                        setStroke(0, Color.TRANSPARENT)
                    }
                }
                else -> {
                    cap.text = "$code $short"
                    cap.setTextColor(p.appTextSecondary)
                    (cap.background as? GradientDrawable)?.apply {
                        setColor(p.appBg)
                        setStroke(dp(1f), p.appBorder)
                    }
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Shared UI Builders (Static Theme Registration, Minimal View Count)
    // -------------------------------------------------------------------------
    private fun makeGroupHeader(text: String): TextView {
        return TextView(activity).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(2f), dp(2f), dp(2f), dp(8f))
            basicThemeAppliers.add { p -> setTextColor(p.accentBg) }
        }
    }

    private fun makeCard(bottomMarginDp: Float = 12f): LinearLayout {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(13f), dp(14f), dp(13f))
            background = GradientDrawable().apply { cornerRadius = dp(16f).toFloat() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(bottomMarginDp) }
        }
        basicThemeAppliers.add { p ->
            (card.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
        }
        return card
    }

    private fun makeCardHeaderRow(title: String): LinearLayout {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8f))
        }
        val tv = TextView(activity).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        basicThemeAppliers.add { p -> tv.setTextColor(p.appTextPrimary) }
        row.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    private fun makeSubHeaderRow(title: String): LinearLayout {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6f))
        }
        val tv = TextView(activity).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        basicThemeAppliers.add { p -> tv.setTextColor(p.appTextPrimary) }
        row.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    private fun makeBadgeView(onClick: (() -> Unit)? = null): TextView {
        return TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(9f), dp(3f), dp(9f), dp(3f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            visibility = View.GONE
            if (onClick != null) {
                isClickable = true
                setOnClickListener { onClick() }
            }
        }
    }

    private fun styleBadge(badge: TextView, p: ImeThemePalette, warn: Boolean) {
        if (badge.visibility != View.VISIBLE) return
        badge.setTextColor(if (warn) p.warnText else p.candPrimaryText)
        (badge.background as? GradientDrawable)?.apply {
            setColor(if (warn) p.warnBg else p.candPrimaryBg)
            setStroke(if (warn) dp(1f) else 0, p.warnText)
        }
    }

    private fun makeHairline(): View {
        return View(activity).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1f))
            basicThemeAppliers.add { p -> setBackgroundColor(p.appBorder) }
        }
    }

    private fun <T> buildSegmentedBar(
        parent: LinearLayout,
        options: List<Pair<T, String>>,
        outPills: MutableMap<T, TextView>? = null,
        onSelect: (T) -> Unit,
    ): (T?, ImeThemePalette) -> Unit {
        val bar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(3f), dp(3f), dp(3f), dp(3f))
            background = GradientDrawable().apply { cornerRadius = dp(11f).toFloat() }
        }
        val pills = ArrayList<Pair<T, TextView>>(options.size)
        options.forEachIndexed { idx, (value, label) ->
            val pill = TextView(activity).apply {
                text = label
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(dp(4f), dp(8f), dp(4f), dp(8f))
                background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
                setOnClickListener { onSelect(value) }
            }
            pills.add(value to pill)
            outPills?.put(value, pill)
            bar.addView(
                pill,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = dp(3f)
                },
            )
        }
        parent.addView(bar)
        return { selected, p ->
            (bar.background as? GradientDrawable)?.apply {
                setColor(p.appBg)
                setStroke(dp(1f), p.appBorder)
            }
            for ((value, tv) in pills) {
                val active = (value == selected)
                tv.setTextColor(if (active) p.accentText else p.appTextPrimary)
                tv.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                (tv.background as? GradientDrawable)?.setColor(if (active) p.accentBg else Color.TRANSPARENT)
            }
        }
    }

    private fun addSwitchRow(
        parent: LinearLayout,
        title: String,
        subtitle: String,
        addHairlineAfter: Boolean,
        badges: List<TextView> = emptyList(),
        onChange: (Boolean) -> Unit,
    ): KeyboardWanderToggleSwitch {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(9f), 0, dp(9f))
        }
        val labelTv = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, 0, dp(10f), 0)
        }
        val sw = KeyboardWanderToggleSwitch(activity).apply {
            setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
        }
        row.setOnClickListener { sw.toggle() }

        basicThemeAppliers.add { p ->
            formatTitleSubtitle(labelTv, title, subtitle, p)
            sw.applyTheme(p)
        }

        if (badges.isEmpty()) {
            row.addView(labelTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        } else {
            val leftCol = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 0, dp(10f), 0)
            }
            leftCol.addView(labelTv)
            for (badge in badges) {
                leftCol.addView(
                    badge,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = dp(4f) },
                )
            }
            row.addView(leftCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        row.addView(sw, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        parent.addView(row)
        if (addHairlineAfter) {
            parent.addView(makeHairline())
        }
        return sw
    }

    private fun formatTitleSubtitle(
        tv: TextView,
        title: String,
        subtitle: String,
        p: ImeThemePalette,
    ) {
        val sb = SpannableStringBuilder()
        sb.append(title)
        sb.setSpan(StyleSpan(Typeface.BOLD), 0, title.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(ForegroundColorSpan(p.appTextPrimary), 0, title.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (subtitle.isNotEmpty()) {
            val subStart = sb.length + 1
            sb.append('\n').append(subtitle)
            sb.setSpan(RelativeSizeSpan(0.84f), subStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(ForegroundColorSpan(p.appTextSecondary), subStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        tv.text = sb
    }
}

private class ThemeSwatchDrawable(
    colors: List<Int>,
    private val swatchSizePx: Int,
    private val gapPx: Int,
    borderColor: Int,
) : Drawable() {

    private var colorList: List<Int> = colors
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        color = borderColor
    }
    private val rect = RectF()

    init {
        setBounds(0, 0, intrinsicWidth, intrinsicHeight)
    }

    fun setColors(newColors: List<Int>) {
        colorList = newColors
        setBounds(0, 0, intrinsicWidth, intrinsicHeight)
        invalidateSelf()
    }

    override fun getIntrinsicWidth(): Int =
        if (colorList.isEmpty()) 0 else colorList.size * swatchSizePx + (colorList.size - 1) * gapPx

    override fun getIntrinsicHeight(): Int = swatchSizePx

    override fun draw(canvas: Canvas) {
        if (colorList.isEmpty()) return
        val b = bounds
        val r = swatchSizePx * 0.28f
        var x = b.left.toFloat()
        val y = b.top + (b.height() - swatchSizePx) * 0.5f
        for (c in colorList) {
            rect.set(x, y, x + swatchSizePx, y + swatchSizePx)
            fillPaint.color = c
            canvas.drawRoundRect(rect, r, r, fillPaint)
            canvas.drawRoundRect(rect, r, r, strokePaint)
            x += swatchSizePx + gapPx
        }
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        strokePaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        strokePaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

package com.keyboardwander.settings

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.KwFeatureFlags
import java.util.concurrent.ExecutorService

/**
 * Shared internal UI building blocks for Advanced Settings sub-sections.
 * All theme callbacks are registered once during view creation (never during render).
 */
internal object AdvancedSectionUi {

    fun dp(context: Context, v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, context.resources.displayMetrics).toInt()

    fun strokePx(context: Context): Float =
        1.85f * context.resources.displayMetrics.density

    fun makeSectionTitle(
        context: Context,
        title: String,
        icon: SettingsIcon,
        themeAppliers: MutableList<(ImeThemePalette) -> Unit>,
        initialPalette: ImeThemePalette,
        anchorTag: String = title,
    ): TextView {
        val drawable = SettingsIconDrawable(icon, dp(context, 16f), initialPalette.accentBg, strokePx(context))
        return TextView(context).apply {
            tag = anchorTag
            text = title
            setCompoundDrawables(drawable, null, null, null)
            compoundDrawablePadding = dp(context, 7f)
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(context, 20f), 0, dp(context, 8f))
            themeAppliers.add { p ->
                setTextColor(p.accentBg)
                drawable.setIconColor(p.accentBg)
            }
        }
    }

    fun makeHairline(
        context: Context,
        themeAppliers: MutableList<(ImeThemePalette) -> Unit>,
    ): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 1f))
        themeAppliers.add { p -> setBackgroundColor(p.appBorder) }
    }

    fun addHairlineSwitchRow(
        context: Context,
        parent: LinearLayout,
        title: String,
        subtitle: String,
        initial: Boolean,
        themeAppliers: MutableList<(ImeThemePalette) -> Unit>,
        anchorTag: String = title,
        onChange: (Boolean) -> Unit,
    ): KeyboardWanderToggleSwitch {
        val rowLabel = if (subtitle.isNotBlank()) "$title, $subtitle" else title
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = rowLabel
            setPadding(0, dp(context, 12f), 0, dp(context, 12f))
        }
        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setPadding(0, 0, dp(context, 12f), 0)
        }
        val tView = TextView(context).apply {
            tag = anchorTag
            text = title
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val sView = TextView(context).apply {
            text = subtitle
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(context, 2f), 0, 0)
        }
        val sw = KeyboardWanderToggleSwitch(context).apply {
            isChecked = initial
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setOnCheckedChangeListener { _, isChecked ->
                onChange(isChecked)
                if (row.isAttachedToWindow) {
                    row.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
                }
            }
        }
        row.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(
                host: View,
                info: android.view.accessibility.AccessibilityNodeInfo,
            ) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = "android.widget.Switch"
                info.isCheckable = true
                info.isChecked = sw.isChecked
                info.contentDescription = rowLabel
            }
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
        parent.addView(makeHairline(context, themeAppliers))
        return sw
    }

    /**
     * Builds a slider row separating [onLiveChange] (drag preview) from [onCommitChange] (disk write).
     * Returns a silent programmatic setter that updates SeekBar & value badge without firing callbacks.
     */
    fun addHairlineSliderRow(
        context: Context,
        parent: LinearLayout,
        label: String,
        minVal: Int,
        maxVal: Int,
        initial: Int,
        unit: String,
        themeAppliers: MutableList<(ImeThemePalette) -> Unit>,
        subtitle: String? = null,
        anchorTag: String = label,
        onLiveChange: (Int) -> Unit,
        onCommitChange: (Int) -> Unit,
    ): (Int) -> Unit {
        val block = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(context, 11f), 0, dp(context, 10f))
        }
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val labelTv = TextView(context).apply {
            tag = anchorTag
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val clampedInit = initial.coerceIn(minVal, maxVal)
        val valueTv = TextView(context).apply {
            text = "$clampedInit$unit"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(context, 8f), dp(context, 2f), dp(context, 8f), dp(context, 2f))
            background = GradientDrawable().apply { cornerRadius = dp(context, 999f).toFloat() }
        }
        header.addView(labelTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(valueTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val subTv = if (!subtitle.isNullOrBlank()) {
            TextView(context).apply {
                text = subtitle
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, dp(context, 3f), 0, 0)
            }
        } else {
            null
        }

        var isTrackingTouch = false
        var hasUserProgressDelta = false
        val sb = SeekBar(context).apply {
            max = maxVal - minVal
            progress = (clampedInit - minVal).coerceIn(0, max)
            setPadding(dp(context, 4f), dp(context, 10f), dp(context, 4f), dp(context, 4f))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = minVal + p
                    valueTv.text = "$v$unit"
                    if (fromUser) {
                        hasUserProgressDelta = true
                        onLiveChange(v)
                        if (!isTrackingTouch) {
                            onCommitChange(v)
                        }
                    }
                }

                override fun onStartTrackingTouch(s: SeekBar?) {
                    isTrackingTouch = true
                    hasUserProgressDelta = false
                }

                override fun onStopTrackingTouch(s: SeekBar?) {
                    val shouldCommit = hasUserProgressDelta
                    isTrackingTouch = false
                    hasUserProgressDelta = false
                    if (shouldCommit) {
                        val v = minVal + (s?.progress ?: 0)
                        onCommitChange(v)
                    }
                }
            })
        }

        themeAppliers.add { p ->
            labelTv.setTextColor(p.appTextPrimary)
            subTv?.setTextColor(p.appTextSecondary)
            valueTv.setTextColor(p.candPrimaryText)
            (valueTv.background as? GradientDrawable)?.setColor(p.candPrimaryBg)
            sb.progressTintList = ColorStateList.valueOf(p.accentBg)
            sb.thumbTintList = ColorStateList.valueOf(p.accentBg)
            sb.progressBackgroundTintList = ColorStateList.valueOf(p.appBorder)
        }

        block.addView(header)
        if (subTv != null) block.addView(subTv)
        block.addView(sb)
        parent.addView(block)
        parent.addView(makeHairline(context, themeAppliers))

        return { newVal ->
            if (!isTrackingTouch) {
                val clamped = newVal.coerceIn(minVal, maxVal)
                val targetProgress = clamped - minVal
                if (sb.progress != targetProgress) {
                    sb.progress = targetProgress
                }
                valueTv.text = "$clamped$unit"
            }
        }
    }

    /**
     * Equal-width single-line horizontal pill selector.
     * Returns a silent programmatic updater `(Int) -> Unit` that never triggers [onSelected].
     */
    fun addHorizontalPillGroup(
        context: Context,
        parent: LinearLayout,
        options: List<Pair<Int, String>>,
        selectedId: Int,
        themeAppliers: MutableList<(ImeThemePalette) -> Unit>,
        paletteProvider: () -> ImeThemePalette,
        onSelected: (Int) -> Unit,
    ): (Int) -> Unit {
        var currentSelected = selectedId
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 3f), dp(context, 3f), dp(context, 3f), dp(context, 3f))
            background = GradientDrawable().apply { cornerRadius = dp(context, 11f).toFloat() }
        }
        val pills = ArrayList<Pair<Int, TextView>>(options.size)

        fun restylePills(p: ImeThemePalette) {
            (bar.background as? GradientDrawable)?.apply {
                setColor(p.appBg)
                setStroke(dp(context, 1f), p.appBorder)
            }
            for ((value, tv) in pills) {
                val active = (value == currentSelected)
                tv.setTextColor(if (active) p.accentText else p.appTextPrimary)
                tv.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                (tv.background as? GradientDrawable)?.setColor(if (active) p.accentBg else Color.TRANSPARENT)
            }
        }

        options.forEachIndexed { idx, (value, label) ->
            val pill = TextView(context).apply {
                tag = label
                text = label
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(dp(context, 4f), dp(context, 8f), dp(context, 4f), dp(context, 8f))
                background = GradientDrawable().apply { cornerRadius = dp(context, 8f).toFloat() }
                setOnClickListener {
                    if (currentSelected != value) {
                        currentSelected = value
                        restylePills(paletteProvider())
                        onSelected(value)
                    }
                }
            }
            pills.add(value to pill)
            bar.addView(
                pill,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = dp(context, 3f)
                },
            )
        }
        themeAppliers.add { p -> restylePills(p) }
        restylePills(paletteProvider())
        parent.addView(
            bar,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(context, 4f)
                bottomMargin = dp(context, 8f)
            },
        )
        parent.addView(makeHairline(context, themeAppliers))

        return { newId ->
            currentSelected = newId
            restylePills(paletteProvider())
        }
    }

    /**
     * Silent vertical clickable-row selector replacing Android's re-entrant vertical RadioGroup.
     * Returns a silent programmatic updater `(Int) -> Unit` that never triggers [onSelected].
     */
    fun addVerticalChoiceRows(
        context: Context,
        parent: LinearLayout,
        options: List<Pair<Int, String>>,
        selectedId: Int,
        allowReselect: Boolean = false,
        themeAppliers: MutableList<(ImeThemePalette) -> Unit>,
        paletteProvider: () -> ImeThemePalette,
        onSelected: (Int) -> Unit,
    ): (Int) -> Unit {
        var currentSelected = selectedId
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(context, 6f), 0, dp(context, 4f))
        }

        data class ChoiceRowRefs(
            val value: Int,
            val row: LinearLayout,
            val outerRing: LinearLayout,
            val innerDot: View,
            val labelTv: TextView,
        )

        val rows = ArrayList<ChoiceRowRefs>(options.size)

        fun restyleRows(p: ImeThemePalette) {
            for (r in rows) {
                val active = r.value == currentSelected
                (r.row.background as? GradientDrawable)?.apply {
                    cornerRadius = dp(context, 10f).toFloat()
                    setColor(if (active) p.candPrimaryBg else p.appBg)
                    setStroke(dp(context, if (active) 1.5f else 1f), if (active) p.accentBg else p.appBorder)
                }
                (r.outerRing.background as? GradientDrawable)?.apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.TRANSPARENT)
                    setStroke(dp(context, 1.8f), if (active) p.accentBg else p.appTextSecondary)
                }
                (r.innerDot.background as? GradientDrawable)?.apply {
                    shape = GradientDrawable.OVAL
                    setColor(p.accentBg)
                }
                r.innerDot.visibility = if (active) View.VISIBLE else View.INVISIBLE
                r.labelTv.setTextColor(if (active) p.appTextPrimary else p.appTextSecondary)
                r.labelTv.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
        }

        for ((value, label) in options) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(context, 10f), dp(context, 9f), dp(context, 10f), dp(context, 9f))
                background = GradientDrawable().apply { cornerRadius = dp(context, 10f).toFloat() }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (allowReselect || currentSelected != value) {
                        currentSelected = value
                        restyleRows(paletteProvider())
                        onSelected(value)
                    }
                }
            }
            val outerRing = LinearLayout(context).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL }
            }
            val innerDot = View(context).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL }
            }
            outerRing.addView(innerDot, LinearLayout.LayoutParams(dp(context, 10f), dp(context, 10f)))

            val labelTv = TextView(context).apply {
                tag = label
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setPadding(dp(context, 10f), 0, 0, 0)
            }

            row.addView(outerRing, LinearLayout.LayoutParams(dp(context, 18f), dp(context, 18f)))
            row.addView(labelTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            rows.add(ChoiceRowRefs(value, row, outerRing, innerDot, labelTv))
            container.addView(
                row,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(context, 6f)
                },
            )
        }

        themeAppliers.add { p -> restyleRows(p) }
        restyleRows(paletteProvider())
        parent.addView(container)
        parent.addView(makeHairline(context, themeAppliers))

        return { newId ->
            currentSelected = newId
            restyleRows(paletteProvider())
        }
    }

    fun makePrimaryButton(
        context: Context,
        label: String,
        themeAppliers: MutableList<(ImeThemePalette) -> Unit>,
        anchorTag: String = label,
        onClick: () -> Unit,
    ): TextView = TextView(context).apply {
        tag = anchorTag
        text = label
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
        typeface = Typeface.DEFAULT_BOLD
        minimumHeight = dp(context, 46f)
        setPadding(dp(context, 16f), dp(context, 11f), dp(context, 16f), dp(context, 11f))
        background = GradientDrawable().apply { cornerRadius = dp(context, 12f).toFloat() }
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            topMargin = dp(context, 4f)
            bottomMargin = dp(context, 10f)
        }
        themeAppliers.add { p ->
            setTextColor(p.accentText)
            (background as? GradientDrawable)?.setColor(p.accentBg)
        }
    }

    fun makeSecondaryButton(
        context: Context,
        label: String,
        icon: SettingsIcon?,
        themeAppliers: MutableList<(ImeThemePalette) -> Unit>,
        initialPalette: ImeThemePalette,
        anchorTag: String = label,
        onClick: () -> Unit,
    ): TextView {
        val drawable = icon?.let {
            SettingsIconDrawable(it, dp(context, 15f), initialPalette.appTextPrimary, strokePx(context))
        }
        return TextView(context).apply {
            tag = anchorTag
            text = label
            if (drawable != null) {
                setCompoundDrawables(drawable, null, null, null)
                compoundDrawablePadding = dp(context, 6f)
            }
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            minimumHeight = dp(context, 44f)
            setPadding(dp(context, 14f), dp(context, 10f), dp(context, 14f), dp(context, 10f))
            background = GradientDrawable().apply { cornerRadius = dp(context, 12f).toFloat() }
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(context, 4f)
                bottomMargin = dp(context, 10f)
            }
            themeAppliers.add { p ->
                setTextColor(p.appTextPrimary)
                drawable?.setIconColor(p.appTextPrimary)
                (background as? GradientDrawable)?.apply {
                    setColor(p.appSurface)
                    setStroke(dp(context, 1f), p.appBorder)
                }
            }
        }
    }
}

/**
 * Lightweight container for Tab 1 (`進階`), organizing 3 semantic groups and 9 collapsible categories:
 * - Group 1 (輸入與快捷): `ergonomics`, `flick`, `gestures`
 * - Group 2 (外觀與離線資源): `theme`, `offline_ai`
 * - Group 3 (安全備份與系統): `vault`, `sandbox`, `pqc_updates`, `about_licenses`
 */
class AdvancedSettingsSection(
    private val activity: Activity,
    private val ioExecutor: ExecutorService,
    private val networkExecutor: ExecutorService = ioExecutor,
    private val downloadCoordinator: SettingsDownloadCoordinator,
    private val uiStore: SettingsUiStore,
    private val isDebuggable: Boolean,
    initialPalette: ImeThemePalette,
    initialPrefs: KeyboardWanderPrefs,
    initialPreviewEnabled: Boolean = false,
    initialPreviewAlpha: Float = 0.72f,
    private val onMutatePrefs: ((KeyboardWanderPrefs) -> KeyboardWanderPrefs) -> Unit,
    private val onLivePreview: (KeyboardWanderPrefs) -> Unit = {},
    private val onPreviewOverlayChanged: (enabled: Boolean, alpha: Float) -> Unit = { _, _ -> },
    private val onLaunchLiveResize: () -> Unit = {},
    private val onLaunchOnboardingCards: () -> Unit = {},
    private val onPaletteSelected: (ImeThemePalette) -> Unit = {},
    private val onBackupRestored: () -> Unit = {},
    private val onRequestVoiceDownload: ((VoiceModelDownloader.Pack) -> Unit)? = null,
    private val onPreviewHaptic: (KeyboardWanderPrefs) -> Unit = {},
    private val onPreviewSound: (KeyboardWanderPrefs) -> Unit = {},
    private val onPreviewInvalidAlert: (KeyboardWanderPrefs) -> Unit = {},
) {
    private val themeAppliers = ArrayList<(ImeThemePalette) -> Unit>()
    private var activePalette: ImeThemePalette = initialPalette
    private var currentPrefs: KeyboardWanderPrefs = initialPrefs

    private val categoryExpanders = LinkedHashMap<String, (Boolean) -> Unit>()
    private val categoryCards = LinkedHashMap<String, LinearLayout>()
    private val expandedStates = LinkedHashMap<String, Boolean>()

    private val ergonomicsAndGesturesSection: ErgonomicsAndGesturesSection
    private val quickInputSettingsSection: QuickInputSettingsSection
    private val flickCustomizerSection: FlickCustomizerSection
    private val themeGallerySection: ThemeGallerySection
    private val offlineAiModelsSection: OfflineAiModelsSection
    private var extLanguagesSection: ExtLanguagesSection? = null
    private lateinit var vaultSection: EncryptedVaultSection
    private lateinit var overlayPacksSection: OverlayPacksSection
    private var pixelBoardSection: PixelBoardSettingsSection? = null
    private var pixelBoardCard: LinearLayout? = null
    private var devTouchLabCard: LinearLayout? = null
    private var zeroPiiSection: ZeroPiiDebugSection? = null
    private lateinit var noticesSection: ThirdPartyNoticesSection

    private var metricsView: TextView? = null
    private var devExpanded: Boolean = false

    val rootView: LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
    }

    private fun dp(v: Float): Int = AdvancedSectionUi.dp(activity, v)
    private val strokePx: Float get() = AdvancedSectionUi.strokePx(activity)

    init {
        ergonomicsAndGesturesSection = ErgonomicsAndGesturesSection(
            context = activity,
            ioExecutor = ioExecutor,
            initialPalette = activePalette,
            initialPrefs = currentPrefs,
            initialPreviewEnabled = initialPreviewEnabled,
            initialPreviewAlpha = initialPreviewAlpha,
            prefsProvider = { currentPrefs },
            onMutatePrefs = onMutatePrefs,
            onLivePreview = onLivePreview,
            onPreviewOverlayChanged = onPreviewOverlayChanged,
            onLaunchLiveResize = onLaunchLiveResize,
            onPreviewHaptic = onPreviewHaptic,
            onPreviewSound = onPreviewSound,
            onPreviewInvalidAlert = onPreviewInvalidAlert,
        )

        quickInputSettingsSection = QuickInputSettingsSection(
            context = activity,
            initialPalette = activePalette,
            initialPrefs = currentPrefs,
            onMutatePrefs = onMutatePrefs,
            onJumpToEightWayFlick = {
                categoryExpanders["flick"]?.invoke(true)
            },
        )

        flickCustomizerSection = FlickCustomizerSection(
            activity = activity,
            initialPalette = activePalette,
            initialPrefs = currentPrefs,
            prefsProvider = { currentPrefs },
            onMutatePrefs = onMutatePrefs,
        )

        themeGallerySection = ThemeGallerySection(
            context = activity,
            initialPalette = activePalette,
            initialPrefs = currentPrefs,
            onMutatePrefs = onMutatePrefs,
            onPaletteSelected = onPaletteSelected,
        )

        offlineAiModelsSection = OfflineAiModelsSection(
            activity = activity,
            ioExecutor = ioExecutor,
            downloadCoordinator = downloadCoordinator,
            uiStore = uiStore,
            initialPalette = activePalette,
            initialPrefs = currentPrefs,
            prefsProvider = { currentPrefs },
            onMutatePrefs = onMutatePrefs,
            onRequestVoiceDownload = onRequestVoiceDownload,
        )

        buildLayout()
        applyPalette(activePalette)
        renderPrefs(currentPrefs)
        renderDownloads(downloadCoordinator.currentState)
    }

    private fun buildLayout() {
        rootView.addView(
            buildOnboardingGuideBanner(
                context = activity,
                themeAppliers = themeAppliers,
                onClick = onLaunchOnboardingCards,
            ),
        )
        buildCategoryQuickControls(rootView)

        // ==================== Group 1: 輸入與快捷 ====================
        addGroupHeader(AppI18n.t("adv.grp.input", "輸入與快捷"))
        addCollapsibleCategory(
            id = "ergonomics",
            icon = SettingsIcon.SLIDERS,
            title = AppI18n.t("adv.cat.ergonomics.title", "中文輸入法、鍵盤尺寸與手感"),
            subtitle = AppI18n.t("adv.cat.ergonomics.sub", "大千 / 倚天26 / 許氏26 / 九宮格 / 筆畫 / 全拼 / 雙拼 · 高度、邊距與長輩大字"),
            defaultExpanded = true,
        ) { body ->
            ergonomicsAndGesturesSection.buildErgonomicsInto(body)
        }

        addCollapsibleCategory(
            id = "quick_input",
            icon = SettingsIcon.SLIDERS,
            title = AppI18n.t("adv.cat.quick_input.title", "快捷輸入設定"),
            subtitle = AppI18n.t("adv.cat.quick_input.sub", "逗號標點盤與下滑麥克風 · 注音／英文雙向快滑（上滑／下滑）· 長按多選膠囊"),
            defaultExpanded = false,
        ) { body ->
            quickInputSettingsSection.buildInto(body)
        }

        if (KwFeatureFlags.MULTILINGUAL) {
            addCollapsibleCategory(
                id = "ext_languages",
                icon = SettingsIcon.KEYBOARD,
                title = AppI18n.t("adv.cat.ext_languages.title", "多國語言鍵盤（15 國亞歐語系 · 18 種版面）"),
                subtitle = AppI18n.t("adv.cat.ext_languages.sub", "亞洲 9 國（日／韓／越／泰／印馬／菲／緬／高棉／寮）＋歐洲 6 國（西／法／德／葡／義／俄）· 預設全關閉"),
                defaultExpanded = false,
            ) { body ->
                extLanguagesSection = ExtLanguagesSection(
                    activity = activity,
                    initialPrefs = currentPrefs,
                    ioExecutor = ioExecutor,
                    networkExecutor = networkExecutor,
                    themeAppliers = themeAppliers,
                    onMutatePrefs = onMutatePrefs,
                ).also { it.buildInto(body) }
            }
        }

        addCollapsibleCategory(
            id = "flick",
            icon = SettingsIcon.SLIDERS,
            title = AppI18n.t("adv.cat.flick.title", "八方向十字快捷鍵自訂（[123] 鍵）"),
            subtitle = AppI18n.t("adv.cat.flick.sub", "自訂 [123] 盲撥 8 個方向功能（設定／翻譯／語音／手寫／隱身）"),
            defaultExpanded = false,
        ) { body ->
            flickCustomizerSection.buildInto(body)
        }

        addCollapsibleCategory(
            id = "gestures",
            icon = SettingsIcon.KEYBOARD,
            title = AppI18n.t("adv.cat.gestures.title", "手勢操作、繁簡詞彙、剪貼簿與信箱"),
            subtitle = AppI18n.t("adv.cat.gestures.sub", "游標微調 · OpenCC 兩岸轉換 · 裝甲剪貼簿 · 常用信箱"),
            defaultExpanded = false,
        ) { body ->
            ergonomicsAndGesturesSection.buildGesturesInto(body)
        }

        // ==================== Group 2: 外觀與離線資源 ====================
        addGroupHeader(AppI18n.t("adv.grp.appearance", "外觀與離線資源"))
        addCollapsibleCategory(
            id = "theme",
            icon = SettingsIcon.PALETTE,
            title = AppI18n.t("adv.cat.theme.title", "外觀與 26 款主題色系"),
            subtitle = AppI18n.t("adv.cat.theme.sub", "跟隨系統深淺模式 · 26 款精選配色即時換膚"),
            defaultExpanded = false,
        ) { body ->
            themeGallerySection.buildInto(body)
        }

        addCollapsibleCategory(
            id = "offline_ai",
            icon = SettingsIcon.MIC,
            title = AppI18n.t("adv.cat.offline_ai.title", "本機離線 AI 模型（語音 ＆ 手寫 ＆ 翻譯）"),
            subtitle = AppI18n.t("adv.cat.offline_ai.sub", "離線語音（X-ASR 中英 / Qwen3-ASR 旗艦）· 10 色波紋 · 手寫 · 10 國翻譯"),
            defaultExpanded = false,
        ) { body ->
            offlineAiModelsSection.buildInto(body)
        }

        addCollapsibleCategory(
            id = "overlay_packs",
            icon = SettingsIcon.SHIELD_CHECK,
            title = AppI18n.t("adv.cat.overlay_packs.title", "擴充詞包與宣告式熱修 (.fkdict)"),
            subtitle = AppI18n.t("adv.cat.overlay_packs.sub", "TopicPack · DictPatch · NgramTable · 來源／授權／一鍵回滾"),
            defaultExpanded = false,
            onExpand = { if (::overlayPacksSection.isInitialized) overlayPacksSection.refresh() },
        ) { body ->
            overlayPacksSection = OverlayPacksSection(
                activity = activity,
                ioExecutor = ioExecutor,
                themeAppliers = themeAppliers,
                paletteProvider = { activePalette },
            ).also { it.buildInto(body) }
        }

        // Hidden Developer-Mode Pixel Board section (unlocked via *7533967# on numeric pad)
        val pbCard = addCollapsibleCategory(
            id = "pixel_board_dev",
            icon = SettingsIcon.WRENCH,
            title = "像素白板（開發者模式）",
            subtitle = "Casio LCD 點陣動畫 · 僅開啟時接收雲端圖包推播",
            defaultExpanded = false,
            onExpand = { pixelBoardSection?.refreshSummaryAsync() },
        ) { body ->
            pixelBoardSection = PixelBoardSettingsSection(
                activity = activity,
                initialPrefs = currentPrefs,
                ioExecutor = ioExecutor,
                networkExecutor = networkExecutor,
                themeAppliers = themeAppliers,
                paletteProvider = { activePalette },
                onMutatePrefs = { transform -> onMutatePrefs(transform) },
                onVisibilityChanged = { visible ->
                    val vis = if (visible) View.VISIBLE else View.GONE
                    pixelBoardCard?.visibility = vis
                    devTouchLabCard?.visibility = vis
                },
            ).also { it.buildInto(body) }
        }
        pixelBoardCard = pbCard
        pbCard.visibility = if (currentPrefs.pixelBoardDevUnlocked) View.VISIBLE else View.GONE

        // Hidden Developer-Mode Unlimited Touch Lab (unlocked simultaneously via *7533967#)
        val labCard = addCollapsibleCategory(
            id = "dev_touch_lab",
            icon = SettingsIcon.WRENCH,
            title = "鍵盤手感測驗室（開發者模式）",
            subtitle = "無限中英實戰盲打 · 真實落點 Log · 8 向鄰鍵誤觸與細分區塊模擬",
            defaultExpanded = false,
        ) { body ->
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
            }
            val descTv = TextView(activity).apply {
                text = "開發者專屬調校工具（與像素白板共用 *7533967# 同步開關，一般用戶完全隱藏）。直接於真實鍵盤進行無限制中文大千／英文單字連打，僅在本測驗室頁面紀錄純幾何座標 Log，結束後立即分析 8 向鄰鍵誤觸率、視覺字心偏移、按下 vs 離手精度與 M0–M4 區塊細分重播模擬。"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setLineSpacing(dp(2f).toFloat(), 1f)
                setPadding(0, 0, 0, dp(8f))
            }
            val launchBtn = TextView(activity).apply {
                text = "開啟無限鍵盤手感測驗室 ▸"
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
                setOnClickListener {
                    activity.startActivity(Intent(activity, DevTouchLabActivity::class.java))
                }
            }
            val wipeBtn = TextView(activity).apply {
                text = "清除所有本機測驗暫存 Log"
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
                background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
                setOnClickListener {
                    ioExecutor.execute {
                        val removed = com.keyboardwander.ipc.DevTouchLabContract.deleteAllSessions(activity)
                        activity.runOnUiThread {
                            if (!activity.isFinishing && !activity.isDestroyed) {
                                SettingsFeedbackGuard.showToast(
                                    activity,
                                    "已清除 $removed 份本機測驗暫存 Log",
                                    Toast.LENGTH_SHORT,
                                )
                            }
                        }
                    }
                }
            }
            card.addView(descTv)
            card.addView(
                launchBtn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(6f) },
            )
            card.addView(
                wipeBtn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
            themeAppliers.add { p ->
                descTv.setTextColor(p.appTextSecondary)
                launchBtn.setTextColor(p.accentText)
                (launchBtn.background as? GradientDrawable)?.setColor(p.accentBg)
                wipeBtn.setTextColor(p.appTextPrimary)
                (wipeBtn.background as? GradientDrawable)?.apply {
                    setColor(p.appSurface)
                    setStroke(dp(1f), p.appBorder)
                }
                (card.background as? GradientDrawable)?.apply {
                    setColor(p.candPrimaryBg)
                    setStroke(dp(1f), p.appBorder)
                }
            }
            body.addView(card)
        }
        devTouchLabCard = labCard
        labCard.visibility = if (currentPrefs.pixelBoardDevUnlocked) View.VISIBLE else View.GONE

        // ==================== Group 3: 安全備份與系統 ====================
        addGroupHeader(AppI18n.t("adv.grp.security", "安全備份與系統"))
        addCollapsibleCategory(
            id = "vault",
            icon = SettingsIcon.SHIELD_CHECK,
            title = AppI18n.t("adv.cat.vault.title", "加密個人字典 ＆ 換機備份 (.keyboardwanderbak)"),
            subtitle = AppI18n.t("adv.cat.vault.sub", "SQLCipher AES-256 · StrongBox/TEE · 零帳號端對端備份"),
            defaultExpanded = false,
        ) { body ->
            vaultSection = EncryptedVaultSection(
                activity = activity,
                ioExecutor = ioExecutor,
                themeAppliers = themeAppliers,
                paletteProvider = { activePalette },
                onRestoredCallback = {
                    ergonomicsAndGesturesSection.refreshDynamicLists()
                    offlineAiModelsSection.refreshVoicePunctRules()
                    onBackupRestored()
                },
                initialAutoLearnEnabled = currentPrefs.autoLearnDictEnabled,
                onMutatePrefs = { transform -> onMutatePrefs(transform) },
            )
            vaultSection.buildInto(body)
        }

        addCollapsibleCategory(
            id = "sandbox",
            icon = SettingsIcon.WRENCH,
            title = if (isDebuggable) {
                AppI18n.t("adv.cat.sandbox.title_dbg", "即時打字試煉場 ＆ 開發者診斷")
            } else {
                AppI18n.t("adv.cat.sandbox.title", "即時打字試煉場")
            },
            subtitle = if (isDebuggable) {
                AppI18n.t("adv.cat.sandbox.sub_dbg", "實測打字手感、密碼框裝甲驗證與零個資效能統計")
            } else {
                AppI18n.t("adv.cat.sandbox.sub", "實測打字手感、主題外觀與密碼框裝甲驗證")
            },
            defaultExpanded = false,
        ) { body ->
            buildSandboxSection(body)
            if (isDebuggable) {
                buildDeveloperDiagnosticsSection(body)
            }
        }

        addCollapsibleCategory(
            id = "pqc_updates",
            icon = SettingsIcon.SHIELD_CHECK,
            title = AppI18n.t("adv.cat.pqc.title", "抗量子雙簽章更新核驗 ＆ 零個資回報"),
            subtitle = AppI18n.t("adv.cat.pqc.sub", "BLAKE3-512 / SHA-512 · 透明診斷 JSON · 即時效能偵測"),
            defaultExpanded = false,
            onExpand = { zeroPiiSection?.refreshPerfMetricsIfEnabled() },
        ) { body ->
            zeroPiiSection = ZeroPiiDebugSection(
                activity = activity,
                themeAppliers = themeAppliers,
                initialPerfMonitorEnabled = currentPrefs.debugPerfHudEnabled,
                onTogglePerfMonitor = { on ->
                    onMutatePrefs { cur -> cur.copy(debugPerfHudEnabled = on) }
                },
            ).also { it.buildInto(body) }
        }

        noticesSection = ThirdPartyNoticesSection(
            activity = activity,
            themeAppliers = themeAppliers,
            paletteProvider = { activePalette },
        )
        addCollapsibleCategory(
            id = "about_licenses",
            icon = SettingsIcon.SHIELD_CHECK,
            title = AppI18n.t("adv.cat.licenses.title", "關於與開放原始碼授權"),
            subtitle = AppI18n.t("adv.cat.licenses.sub", "第三方開源元件與專有 SDK 完整版權宣告與授權全文（離線內建）"),
            defaultExpanded = false,
            onExpand = { noticesSection.ensureLoadedAsync(ioExecutor) },
        ) { body ->
            noticesSection.buildInto(body)
        }
    }

    fun applyPalette(palette: ImeThemePalette) {
        activePalette = palette
        for (applier in themeAppliers) {
            applier(palette)
        }
        ergonomicsAndGesturesSection.applyPalette(palette)
        quickInputSettingsSection.applyPalette(palette)
        flickCustomizerSection.applyPalette(palette)
        themeGallerySection.applyPalette(palette)
        offlineAiModelsSection.applyPalette(palette)
    }

    fun renderPrefs(prefs: KeyboardWanderPrefs) {
        currentPrefs = prefs
        ergonomicsAndGesturesSection.renderPrefs(prefs)
        quickInputSettingsSection.renderPrefs(prefs)
        extLanguagesSection?.renderPrefs(prefs)
        flickCustomizerSection.renderPrefs(prefs)
        themeGallerySection.renderPrefs(prefs)
        offlineAiModelsSection.renderPrefs(prefs)
        val devVis = if (prefs.pixelBoardDevUnlocked) View.VISIBLE else View.GONE
        pixelBoardCard?.visibility = devVis
        devTouchLabCard?.visibility = devVis
        pixelBoardSection?.renderPrefs(prefs)
        zeroPiiSection?.renderPrefs(prefs)
    }

    fun renderDownloads(state: DownloadUiState) {
        offlineAiModelsSection.renderDownloads(state)
    }

    fun expandAndGetAnchor(categoryId: String, sectionHint: String? = null): View? {
        categoryExpanders[categoryId]?.invoke(true)
        return when (categoryId) {
            "offline_ai" -> offlineAiModelsSection.getAnchorView(sectionHint) ?: categoryCards[categoryId]
            "ergonomics" -> if (sectionHint == "layout_modes" || sectionHint == "layout_one_handed" || sectionHint == "layout_floating") {
                ergonomicsAndGesturesSection.expandLayoutMode(sectionHint)
                ergonomicsAndGesturesSection.layoutModeAnchorView(sectionHint) ?: categoryCards[categoryId]
            } else {
                categoryCards[categoryId]
            }
            "gestures" -> if (sectionHint == "clipboard") {
                ergonomicsAndGesturesSection.clipboardAnchorView ?: categoryCards[categoryId]
            } else {
                categoryCards[categoryId]
            }
            else -> categoryCards[categoryId]
        }
    }

    fun getCategoryCardView(categoryId: String): View? = categoryCards[categoryId]

    fun setPreviewOverlayEnabled(enabled: Boolean) {
        ergonomicsAndGesturesSection.setPreviewOverlayEnabled(enabled)
    }

    fun getExpandedCategoryIds(): ArrayList<String> =
        ArrayList(expandedStates.filterValues { it }.keys)

    fun restoreExpandedCategoryIds(ids: Collection<String>) {
        val targetSet = ids.toSet()
        for ((id, expander) in categoryExpanders) {
            expander(id in targetSet)
        }
    }

    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (::vaultSection.isInitialized) {
            vaultSection.handleActivityResult(requestCode, resultCode, data)
        }
        if (::overlayPacksSection.isInitialized) {
            overlayPacksSection.handleActivityResult(requestCode, resultCode, data)
        }
        extLanguagesSection?.handleActivityResult(requestCode, resultCode, data)
        pixelBoardSection?.handleActivityResult(requestCode, resultCode, data)
    }

    fun onResume() {
        ergonomicsAndGesturesSection.refreshDynamicLists()
        offlineAiModelsSection.refreshVoiceReadiness()
        if (::vaultSection.isInitialized) {
            vaultSection.refresh()
        }
        if (::overlayPacksSection.isInitialized) {
            overlayPacksSection.refresh()
        }
        extLanguagesSection?.refreshPackStatus()
        pixelBoardSection?.refreshSummaryAsync()
        metricsView?.let { mv ->
            val m = KeyboardWanderPrefs.readImeMetricsSnapshot(activity)
            mv.text = if (m == "{}") {
                AppI18n.t("adv.dev.metrics_empty", "尚未收起鍵盤，請於上方試打區輸入並收起鍵盤後更新效能指標。")
            } else {
                m
            }
        }
        zeroPiiSection?.refreshPerfMetricsIfEnabled()
    }

    fun refreshVoiceQueueUi() {
        offlineAiModelsSection.refreshVoiceQueueUi()
    }

    fun onDestroy() {
        offlineAiModelsSection.onDestroy()
        zeroPiiSection?.shutdown()
    }

    private fun buildCategoryQuickControls(parent: LinearLayout) {
        val bar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2f), dp(2f), dp(2f), dp(8f))
        }
        val hintTv = TextView(activity).apply {
            text = AppI18n.t("adv.quick_hint", "設定類別（點擊標題可各自展開／收合）")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        val expandAllBtn = TextView(activity).apply {
            text = AppI18n.t("adv.expand_all", "全部展開")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            setOnClickListener { categoryExpanders.values.forEach { it(true) } }
        }
        val collapseAllBtn = TextView(activity).apply {
            text = AppI18n.t("adv.collapse_all", "全部收合")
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

    private fun addGroupHeader(title: String) {
        val label = TextView(activity).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.04f
            setPadding(dp(4f), dp(10f), dp(4f), dp(6f))
        }
        themeAppliers.add { p -> label.setTextColor(p.accentBg) }
        rootView.addView(label)
    }

    private fun addCollapsibleCategory(
        id: String,
        icon: SettingsIcon,
        title: String,
        subtitle: String,
        defaultExpanded: Boolean,
        onExpand: (() -> Unit)? = null,
        buildBody: (LinearLayout) -> Unit,
    ): LinearLayout {
        var expanded = defaultExpanded
        expandedStates[id] = defaultExpanded

        val card = LinearLayout(activity).apply {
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

        val iconView = ImageView(activity).apply {
            setImageDrawable(catIcon)
            scaleType = ImageView.ScaleType.CENTER
        }
        val titleTv = TextView(activity).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val subTv = TextView(activity).apply {
            text = subtitle
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2f), 0, 0)
        }
        val textCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10f), 0, dp(8f), 0)
            addView(titleTv)
            addView(subTv)
        }
        val chevView = ImageView(activity).apply {
            setImageDrawable(if (expanded) chevDown else chevRight)
            scaleType = ImageView.ScaleType.CENTER
        }

        val divider = View(activity).apply {
            visibility = if (expanded) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1f))
        }
        val bodyContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(4f), dp(14f), dp(12f))
            visibility = if (expanded) View.VISIBLE else View.GONE
        }

        fun setExpanded(open: Boolean) {
            expanded = open
            expandedStates[id] = open
            bodyContainer.visibility = if (open) View.VISIBLE else View.GONE
            divider.visibility = if (open) View.VISIBLE else View.GONE
            chevView.setImageDrawable(if (open) chevDown else chevRight)
            if (open) onExpand?.invoke()
        }
        categoryExpanders[id] = ::setExpanded
        categoryCards[id] = card

        val headerRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), dp(13f), dp(14f), dp(13f))
            isClickable = true
            isFocusable = true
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

        rootView.addView(card)
        return card
    }

    private fun buildSandboxSection(parent: LinearLayout) {
        parent.addView(
            AdvancedSectionUi.makeSectionTitle(
                context = activity,
                title = AppI18n.t("adv.sandbox.title", "即時試打與密碼框裝甲測試"),
                icon = SettingsIcon.KEYBOARD,
                themeAppliers = themeAppliers,
                initialPalette = activePalette,
                anchorTag = "即時試打與密碼框裝甲測試",
            ),
        )

        val normalInput = EditText(activity).apply {
            hint = AppI18n.t("adv.sandbox.normal_hint", "試打：首碼簡拼 (ㄋㄕㄅㄕ)、按反容錯 (ㄜㄓˋ→這)、長句分段改詞、中英混打 (meetign)、長按空白鍵移游標")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
        }
        val passwordInput = EditText(activity).apply {
            hint = AppI18n.t("adv.sandbox.pw_hint", "密碼框測試（自動顯示 1–0 數字列、裝甲徽章、停學詞與禁語音）")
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

    private fun buildDeveloperDiagnosticsSection(parent: LinearLayout) {
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            background = GradientDrawable().apply { cornerRadius = dp(14f).toFloat() }
        }

        val wrenchIcon = SettingsIconDrawable(SettingsIcon.WRENCH, dp(16f), activePalette.appTextSecondary, strokePx)
        val chevronRight = SettingsIconDrawable(SettingsIcon.CHEVRON_RIGHT, dp(16f), activePalette.appTextSecondary, strokePx)
        val chevronDown = SettingsIconDrawable(SettingsIcon.CHEVRON_DOWN, dp(16f), activePalette.appTextSecondary, strokePx)

        val headerTitle = TextView(activity).apply {
            text = "進階 / 開發者診斷"
            setCompoundDrawables(wrenchIcon, null, null, null)
            compoundDrawablePadding = dp(8f)
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val devChevronView = ImageView(activity).apply {
            setImageDrawable(chevronRight)
            scaleType = ImageView.ScaleType.CENTER
        }
        val devBodyContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(10f), 0, 0)
        }
        val headerRow = LinearLayout(activity).apply {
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

        val airgapNote = TextView(activity).apply {
            text = "鍵盤核心 (:ime)：實體 0 網路庫／0 網路符號（獨立進程隔離，零個資遙測）"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, 0, 0, dp(8f))
        }
        devBodyContainer.addView(airgapNote)

        devBodyContainer.addView(
            AdvancedSectionUi.makeSecondaryButton(
                context = activity,
                label = "複製離線語音模型 adb 推入指令（開發版）",
                icon = null,
                themeAppliers = themeAppliers,
                initialPalette = activePalette,
            ) {
                val cmd = "powershell -File scripts/push_whisper_model.ps1"
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("adb_cmd", cmd))
                Toast.makeText(activity, "已複製：$cmd", Toast.LENGTH_SHORT).show()
            },
        )

        val mv = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.MONOSPACE
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
        }
        metricsView = mv
        devBodyContainer.addView(
            mv,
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
            mv.setTextColor(p.appTextPrimary)
            (mv.background as? GradientDrawable)?.apply {
                setColor(p.appBg)
                setStroke(dp(1f), p.appBorder)
            }
        }

        container.addView(headerRow)
        container.addView(devBodyContainer)
        parent.addView(container)
    }
}

package com.keyboardwander.settings

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.EmailHistoryStore
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.PinnedClipboardStore
import java.util.concurrent.ExecutorService

/**
 * Modular Ergonomics & Gestures/Clipboard/Email sections for Advanced Settings
 * (Categories: `ergonomics` and `gestures`).
 *
 * Holds an isolated [themeAppliers] list, separates live slider preview ([onLivePreview])
 * from atomic disk commits ([onMutatePrefs]), removes the redundant resize mode switcher bar,
 * and updates [KeyboardWanderPrefs.showToolbarVoiceIcon] copy.
 */
class ErgonomicsAndGesturesSection(
    private val context: Context,
    private val ioExecutor: ExecutorService? = null,
    initialPalette: ImeThemePalette,
    initialPrefs: KeyboardWanderPrefs,
    initialPreviewEnabled: Boolean = false,
    initialPreviewAlpha: Float = 0.72f,
    private val prefsProvider: () -> KeyboardWanderPrefs,
    private val onMutatePrefs: ((KeyboardWanderPrefs) -> KeyboardWanderPrefs) -> Unit,
    private val onLivePreview: (KeyboardWanderPrefs) -> Unit = {},
    private val onPreviewOverlayChanged: (enabled: Boolean, alpha: Float) -> Unit = { _, _ -> },
    private val onLaunchLiveResize: () -> Unit = {},
    private val onPreviewHaptic: (KeyboardWanderPrefs) -> Unit = {},
    private val onPreviewSound: (KeyboardWanderPrefs) -> Unit = {},
    private val onPreviewInvalidAlert: (KeyboardWanderPrefs) -> Unit = {},
) {
    private val themeAppliers = ArrayList<(ImeThemePalette) -> Unit>()
    private val prefRenderers = ArrayList<(KeyboardWanderPrefs) -> Unit>()

    private var activePalette: ImeThemePalette = initialPalette
    private var currentPrefs: KeyboardWanderPrefs = initialPrefs
    private var previewOverlayEnabled: Boolean = initialPreviewEnabled
    private var previewOverlayAlpha: Float = initialPreviewAlpha
    private var previewSwitchView: KeyboardWanderToggleSwitch? = null
    private var previewAlphaContainer: LinearLayout? = null

    private var refreshInputModeCarousel: (() -> Unit)? = null
    private var refreshPinyinSettings: (() -> Unit)? = null
    private lateinit var candPreviewScroll: HorizontalScrollView
    private lateinit var candPreviewRow: LinearLayout

    private var clipboardSectionView: View? = null
    private var layoutModesAnchor: View? = null
    private var modeLayoutSection: KeyboardModeLayoutSection? = null
    private var hapticSystemWarningCard: LinearLayout? = null
    private lateinit var pinnedClipsContainer: LinearLayout
    private lateinit var emailListContainer: LinearLayout

    val clipboardAnchorView: View?
        get() = clipboardSectionView

    val layoutModesAnchorView: View?
        get() = layoutModesAnchor

    fun layoutModeAnchorView(sectionHint: String?): View? =
        modeLayoutSection?.getAnchorView(sectionHint) ?: layoutModesAnchor

    fun expandLayoutMode(sectionHint: String?) {
        modeLayoutSection?.expandMode(sectionHint)
    }

    fun setPreviewOverlayEnabled(enabled: Boolean) {
        previewOverlayEnabled = enabled
        previewSwitchView?.isChecked = enabled
        previewAlphaContainer?.visibility = if (enabled) View.VISIBLE else View.GONE
    }

    private fun dp(v: Float): Int = AdvancedSectionUi.dp(context, v)

    fun buildErgonomicsInto(parent: LinearLayout) {
        parent.addView(
            AdvancedSectionUi.makeSectionTitle(
                context = context,
                title = AppI18n.t("ergo.title", "中文輸入模式與鍵盤手感"),
                icon = SettingsIcon.SLIDERS,
                themeAppliers = themeAppliers,
                initialPalette = activePalette,
                anchorTag = "中文輸入模式與鍵盤手感",
            ),
        )

        refreshInputModeCarousel = InputModeCarouselHelper.buildInto(
            context = context,
            parent = parent,
            themeAppliers = themeAppliers,
            paletteProvider = { activePalette },
            prefsProvider = prefsProvider,
        ) { selectedMode ->
            onMutatePrefs { it.copy(zhInputMode = selectedMode) }
            currentPrefs = currentPrefs.copy(zhInputMode = selectedMode)
            refreshPinyinSettings?.invoke()
            val label = when (selectedMode) {
                KeyboardWanderPrefs.ZH_MODE_ZHUYIN_3X4 -> AppI18n.t("modecard.zy3x4.title", "注音 3×4 九宮格")
                KeyboardWanderPrefs.ZH_MODE_STROKE -> AppI18n.t("modecard.stroke.title", "五筆畫輸入法")
                KeyboardWanderPrefs.ZH_MODE_ZHUYIN_ETEN26 -> AppI18n.t("modecard.eten26.title", "倚天 26 鍵注音")
                KeyboardWanderPrefs.ZH_MODE_ZHUYIN_HSU26 -> AppI18n.t("modecard.hsu26.title", "許氏 26 鍵注音")
                KeyboardWanderPrefs.ZH_MODE_PINYIN_FULL -> AppI18n.t("modecard.py_full.title", "漢語全拼 26 鍵")
                KeyboardWanderPrefs.ZH_MODE_PINYIN_DOUBLE -> AppI18n.t("modecard.py_double.title", "雙拼 26 鍵")
                else -> AppI18n.t("modecard.daqian41.title", "標準大千 41 鍵注音")
            }
            SettingsFeedbackGuard.showToast(context, AppI18n.tf("ergo.mode_enabled_toast", "已啟用：{mode}", "mode" to label), Toast.LENGTH_SHORT)
        }

        refreshPinyinSettings = PinyinSettingsHelper.buildInto(
            context = context,
            parent = parent,
            themeAppliers = themeAppliers,
            paletteProvider = { activePalette },
            prefsProvider = prefsProvider,
            onMutatePrefs = onMutatePrefs,
        )

        val section = KeyboardModeLayoutSection(
            context = context,
            themeAppliers = themeAppliers,
            prefsProvider = prefsProvider,
            onMutatePrefs = onMutatePrefs,
        )
        modeLayoutSection = section
        section.buildInto(parent)
        layoutModesAnchor = section.anchorView
        prefRenderers.add { p -> section.renderPrefs(p) }

        val alphaContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (previewOverlayEnabled) View.VISIBLE else View.GONE
        }
        previewAlphaContainer = alphaContainer

        val previewSwitch = AdvancedSectionUi.addHairlineSwitchRow(
            context = context,
            parent = parent,
            title = AppI18n.t("ergo.preview.title", "底部即時鍵盤預覽疊層"),
            subtitle = AppI18n.t("ergo.preview.sub", "半透明穿透預覽，調整高度、圓角、字級與主題立即看見變化"),
            initial = previewOverlayEnabled,
            themeAppliers = themeAppliers,
            anchorTag = "底部即時鍵盤預覽疊層",
        ) { on ->
            previewOverlayEnabled = on
            alphaContainer.visibility = if (on) View.VISIBLE else View.GONE
            onPreviewOverlayChanged(previewOverlayEnabled, previewOverlayAlpha)
        }
        previewSwitchView = previewSwitch

        val initialAlphaPct = (previewOverlayAlpha * 100f).toInt().coerceIn(15, 95)
        AdvancedSectionUi.addHairlineSliderRow(
            context = context,
            parent = alphaContainer,
            label = AppI18n.t("ergo.preview_alpha.title", "預覽疊層透明度"),
            minVal = 15,
            maxVal = 95,
            initial = initialAlphaPct,
            unit = "%",
            themeAppliers = themeAppliers,
            onLiveChange = { pct ->
                previewOverlayAlpha = pct / 100f
                if (previewOverlayEnabled) {
                    onPreviewOverlayChanged(true, previewOverlayAlpha)
                }
            },
            onCommitChange = { pct ->
                previewOverlayAlpha = pct / 100f
                if (previewOverlayEnabled) {
                    onPreviewOverlayChanged(true, previewOverlayAlpha)
                }
            },
        )
        parent.addView(
            alphaContainer,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        // Direct numeric sliders + live keyboard drag button (no redundant resizeModeBtns bar)
        val updateBottomOffsetSlider = AdvancedSectionUi.addHairlineSliderRow(
            context = context,
            parent = parent,
            label = AppI18n.t("ergo.bottom_offset.title", "底部抬高間距（避開系統導覽列）"),
            minVal = 0,
            maxVal = 160,
            initial = currentPrefs.bottomOffsetDp,
            unit = " dp",
            themeAppliers = themeAppliers,
            anchorTag = "底部抬高間距",
            onLiveChange = { v -> onLivePreview(prefsProvider().copy(bottomOffsetDp = v)) },
            onCommitChange = { v -> onMutatePrefs { it.copy(bottomOffsetDp = v) } },
        )
        prefRenderers.add { p -> updateBottomOffsetSlider(p.bottomOffsetDp) }

        val updateHeightSlider = AdvancedSectionUi.addHairlineSliderRow(
            context = context,
            parent = parent,
            label = AppI18n.t("ergo.height.title", "鍵盤高度比例"),
            minVal = 75,
            maxVal = 140,
            initial = currentPrefs.heightPercent,
            unit = "%",
            themeAppliers = themeAppliers,
            anchorTag = "鍵盤高度比例",
            onLiveChange = { v -> onLivePreview(prefsProvider().copy(heightPercent = v)) },
            onCommitChange = { v -> onMutatePrefs { it.copy(heightPercent = v) } },
        )
        prefRenderers.add { p -> updateHeightSlider(p.heightPercent) }

        val updateSideEdgeSlider = AdvancedSectionUi.addHairlineSliderRow(
            context = context,
            parent = parent,
            label = AppI18n.t("ergo.side_edge.title", "左右防殼留白（邊緣保護空區）"),
            minVal = 0,
            maxVal = 20,
            initial = currentPrefs.sideEdgePaddingDp,
            unit = " dp",
            themeAppliers = themeAppliers,
            anchorTag = "左右防殼留白",
            onLiveChange = { v -> onLivePreview(prefsProvider().copy(sideEdgePaddingDp = v)) },
            onCommitChange = { v -> onMutatePrefs { it.copy(sideEdgePaddingDp = v) } },
        )
        prefRenderers.add { p -> updateSideEdgeSlider(p.sideEdgePaddingDp) }

        val updateLeftMarginSlider = AdvancedSectionUi.addHairlineSliderRow(
            context = context,
            parent = parent,
            label = AppI18n.t("ergo.oh_left_margin.title", "單手模式左邊距（靠右打字內縮）"),
            minVal = 0,
            maxVal = 90,
            initial = currentPrefs.sideMarginLeftDp,
            unit = " dp",
            themeAppliers = themeAppliers,
            onLiveChange = { v -> onLivePreview(prefsProvider().copy(sideMarginLeftDp = v)) },
            onCommitChange = { v -> onMutatePrefs { it.copy(sideMarginLeftDp = v) } },
        )
        prefRenderers.add { p -> updateLeftMarginSlider(p.sideMarginLeftDp) }

        val updateRightMarginSlider = AdvancedSectionUi.addHairlineSliderRow(
            context = context,
            parent = parent,
            label = AppI18n.t("ergo.oh_right_margin.title", "單手模式右邊距（靠左打字內縮）"),
            minVal = 0,
            maxVal = 90,
            initial = currentPrefs.sideMarginRightDp,
            unit = " dp",
            themeAppliers = themeAppliers,
            onLiveChange = { v -> onLivePreview(prefsProvider().copy(sideMarginRightDp = v)) },
            onCommitChange = { v -> onMutatePrefs { it.copy(sideMarginRightDp = v) } },
        )
        prefRenderers.add { p -> updateRightMarginSlider(p.sideMarginRightDp) }

        parent.addView(
            AdvancedSectionUi.makePrimaryButton(
                context = context,
                label = AppI18n.t("ergo.live_resize_btn", "開啟真實鍵盤四邊拖拉"),
                themeAppliers = themeAppliers,
                anchorTag = "開啟真實鍵盤四邊拖拉",
            ) {
                onLaunchLiveResize()
            },
        )
        val liveResizeTip = TextView(context).apply {
            text = AppI18n.t("ergo.live_resize_tip", "點擊立即叫出真實鍵盤，直接拖拉上下左右拖柄與中央移動鍵即時調整高度與位置。")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(2f), 0, dp(2f), dp(8f))
        }
        themeAppliers.add { p -> liveResizeTip.setTextColor(p.appTextSecondary) }
        parent.addView(liveResizeTip)

        val updateCornerRadiusSlider = AdvancedSectionUi.addHairlineSliderRow(
            context = context,
            parent = parent,
            label = AppI18n.t("ergo.corner_radius.title", "按鍵圓角半徑（數值自訂）"),
            minVal = 0,
            maxVal = 14,
            initial = currentPrefs.keyCornerRadiusDp,
            unit = " dp",
            themeAppliers = themeAppliers,
            anchorTag = "按鍵圓角半徑",
            onLiveChange = { v -> onLivePreview(prefsProvider().copy(keyCornerRadiusDp = v)) },
            onCommitChange = { v -> onMutatePrefs { it.copy(keyCornerRadiusDp = v) } },
        )
        prefRenderers.add { p -> updateCornerRadiusSlider(p.keyCornerRadiusDp) }

        val updateFontScaleSlider = AdvancedSectionUi.addHairlineSliderRow(
            context = context,
            parent = parent,
            label = AppI18n.t("ergo.font_scale.title", "按鍵字體比例"),
            minVal = 80,
            maxVal = 140,
            initial = currentPrefs.fontScalePercent,
            unit = "%",
            themeAppliers = themeAppliers,
            anchorTag = "按鍵字體比例",
            onLiveChange = { v -> onLivePreview(prefsProvider().copy(fontScalePercent = v)) },
            onCommitChange = { v -> onMutatePrefs { it.copy(fontScalePercent = v) } },
        )
        prefRenderers.add { p -> updateFontScaleSlider(p.fontScalePercent) }

        val updateSubLabelScaleSlider = AdvancedSectionUi.addHairlineSliderRow(
            context = context,
            parent = parent,
            label = AppI18n.t("ergo.sub_scale.title", "角符號大小"),
            subtitle = AppI18n.t("ergo.sub_scale.sub", "同步調整按鍵右上角與右下角符號（含長按小圖示、雙向快滑與英文提示）大小（預設 100%，自動保留安全間距不重疊）。"),
            minVal = 70,
            maxVal = 160,
            initial = currentPrefs.subLabelScalePercent,
            unit = "%",
            themeAppliers = themeAppliers,
            anchorTag = "角符號大小",
            onLiveChange = { v -> onLivePreview(prefsProvider().copy(subLabelScalePercent = v)) },
            onCommitChange = { v -> onMutatePrefs { it.copy(subLabelScalePercent = v) } },
        )
        prefRenderers.add { p -> updateSubLabelScaleSlider(p.subLabelScalePercent) }

        val updateCandFontSlider = AdvancedSectionUi.addHairlineSliderRow(
            context = context,
            parent = parent,
            label = AppI18n.t("ergo.cand_font.title", "長輩友善大字候選詞（選字列字級）"),
            minVal = 14,
            maxVal = 32,
            initial = currentPrefs.candidateFontSp,
            unit = " sp",
            themeAppliers = themeAppliers,
            anchorTag = "長輩友善大字候選詞",
            onLiveChange = { v ->
                renderCandPreview(v)
                onLivePreview(prefsProvider().copy(candidateFontSp = v))
            },
            onCommitChange = { v ->
                renderCandPreview(v)
                onMutatePrefs { it.copy(candidateFontSp = v) }
            },
        )
        prefRenderers.add { p ->
            updateCandFontSlider(p.candidateFontSp)
            renderCandPreview(p.candidateFontSp)
        }

        candPreviewRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        candPreviewScroll = HorizontalScrollView(context).apply {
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
        renderCandPreview(currentPrefs.candidateFontSp)

        val updateLongPressSlider = AdvancedSectionUi.addHairlineSliderRow(
            context = context,
            parent = parent,
            label = AppI18n.t("ergo.long_press.title", "長按輸入副符號毫秒"),
            minVal = 150,
            maxVal = 650,
            initial = currentPrefs.longPressMs,
            unit = " ms",
            themeAppliers = themeAppliers,
            anchorTag = "長按輸入副符號毫秒",
            onLiveChange = { v -> onLivePreview(prefsProvider().copy(longPressMs = v)) },
            onCommitChange = { v -> onMutatePrefs { it.copy(longPressMs = v) } },
        )
        prefRenderers.add { p -> updateLongPressSlider(p.longPressMs) }

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("ergo.gap_sensing.title", "空白區智慧邊界感應（8 方向比重，防壓空）"),
            subtitle = AppI18n.t("ergo.gap_sensing.sub", "開啟時（預設）按到按鍵間灰色空白區會依按壓點周圍 8 方向（上下左右＋四斜角）與各鍵重疊比重自動判定按鍵；關閉時改用最近邊緣距離判定。"),
            anchorTag = "空白區智慧邊界感應",
            selector = { it.keyGapBoundarySensing },
            mutator = { cur, on -> cur.copy(keyGapBoundarySensing = on) },
        )

        val updateKeyGapSlider = AdvancedSectionUi.addHairlineSliderRow(
            context = context,
            parent = parent,
            label = AppI18n.t("ergo.key_gap.title", "按鍵左右間隙寬度（智慧感應區）"),
            subtitle = AppI18n.t("ergo.key_gap.sub", "拉寬按鍵間的灰色間隙可讓 8 方向智慧邊界感應有更多發揮空間（預設 3 dp；0 dp 為無縫貼齊）。"),
            minVal = 0,
            maxVal = 10,
            initial = currentPrefs.keyGapDp,
            unit = " dp",
            themeAppliers = themeAppliers,
            onLiveChange = { v -> onLivePreview(prefsProvider().copy(keyGapDp = v)) },
            onCommitChange = { v -> onMutatePrefs { it.copy(keyGapDp = v) } },
        )
        prefRenderers.add { p -> updateKeyGapSlider(p.keyGapDp) }

        val updateRowGapSlider = AdvancedSectionUi.addHairlineSliderRow(
            context = context,
            parent = parent,
            label = AppI18n.t("ergo.row_gap.title", "按鍵上下列距（智慧感應區）"),
            subtitle = AppI18n.t("ergo.row_gap.sub", "調整相鄰按鍵列的垂直間距（預設 5 dp；0 dp 為無縫貼齊）。"),
            minVal = 0,
            maxVal = 12,
            initial = currentPrefs.rowGapDp,
            unit = " dp",
            themeAppliers = themeAppliers,
            onLiveChange = { v -> onLivePreview(prefsProvider().copy(rowGapDp = v)) },
            onCommitChange = { v -> onMutatePrefs { it.copy(rowGapDp = v) } },
        )
        prefRenderers.add { p -> updateRowGapSlider(p.rowGapDp) }

        val touchBiasSection = TouchBiasCalibrationSection(
            context = context,
            themeAppliers = themeAppliers,
            prefsProvider = prefsProvider,
            onMutatePrefs = onMutatePrefs,
        )
        touchBiasSection.buildInto(parent)
        prefRenderers.add { p -> touchBiasSection.renderPrefs(p) }

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("ergo.tb_force.title", "強制顯示頂部工具列（左右游標鍵與快速設定）"),
            subtitle = AppI18n.t("ergo.tb_force.sub", "關閉可隱藏上方橫條省空間（長按 中/En 切繁簡、長按 123 撥快選、下滑逗號開語音、長按逗號開標點盤、長按句號開手寫）；開啟時若無語音按鈕將自動加寬左右游標鍵"),
            anchorTag = "強制顯示頂部工具列",
            selector = { it.showTopToolbar },
            mutator = { cur, on -> cur.copy(showTopToolbar = on) },
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("ergo.tb_voice.title", "工具列顯示語音按鈕（翻譯鍵右側）"),
            subtitle = AppI18n.t("ergo.tb_voice.sub", "於翻譯鍵 [a文] 正右側顯示語音按鈕（未下載離線包時點擊引導下載，密碼框與離線裝甲自動隱藏）；關閉後仍可下滑逗號鍵啟動離線語音"),
            anchorTag = "工具列顯示語音按鈕",
            selector = { it.showToolbarVoiceIcon },
            mutator = { cur, on -> cur.copy(showToolbarVoiceIcon = on) },
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("ergo.tb_tx.title", "工具列顯示離線即時翻譯按鈕（a文）"),
            subtitle = AppI18n.t("ergo.tb_tx.sub", "點擊即可開啟 100% 離線邊打邊譯功能，密碼框自動鎖定停用"),
            selector = { it.showToolbarTranslateIcon },
            mutator = { cur, on -> cur.copy(showToolbarTranslateIcon = on) },
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("ergo.numrow_zh.title", "注音鍵盤常駐頂部數字列（1–0）"),
            subtitle = AppI18n.t("ergo.numrow_zh.sub", "於大千 41 鍵最上方額外保留獨立數字排"),
            anchorTag = "注音鍵盤常駐頂部數字列",
            selector = { it.numberRowZhuyin },
            mutator = { cur, on -> cur.copy(numberRowZhuyin = on) },
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("ergo.hide_zh_period.title", "隱藏注音底排「。」鍵（置中空白鍵 · 下滑「，」出「。」）"),
            subtitle = AppI18n.t(
                "ergo.hide_zh_period.sub",
                "預設開啟：隱藏注音鍵盤底列「。」鍵，將寬度併給空白鍵使其加寬置中，並將「，」右下角改為「。」（輕往下滑直出句號，長按仍開標點盤）；關閉即恢復「。」鍵與「，」下滑麥克風（手寫可由 123 八方向快捷鍵或工具列開啟）",
            ),
            anchorTag = "隱藏注音底排句號鍵",
            selector = { it.hideZhuyinPeriodKey },
            mutator = { cur, on -> cur.copy(hideZhuyinPeriodKey = on) },
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("ergo.numrow_en.title", "英文鍵盤常駐頂部數字列（1–0）"),
            subtitle = AppI18n.t("ergo.numrow_en.sub", "於 QWERTY 鍵盤最上方額外保留獨立數字排"),
            anchorTag = "英文鍵盤常駐頂部數字列",
            selector = { it.numberRowEnglish },
            mutator = { cur, on -> cur.copy(numberRowEnglish = on) },
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("ergo.zh_mix_en.title", "中文模式自動混打英文（預設關閉）"),
            subtitle = AppI18n.t("ergo.zh_mix_en.sub", "關閉時保留純正注音（可打出純注音符號）；開啟後免切換即可在中文盤直接混打英文並於鍵帽右下顯示 QWERTY"),
            anchorTag = "中文模式自動混打英文",
            selector = { it.zhuyinMixedEnglish },
            mutator = { cur, on -> cur.copy(zhuyinMixedEnglish = on) },
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("ergo.cand_collapse.title", "關聯字卡自動收合（無候選詞不佔空間）"),
            subtitle = AppI18n.t("ergo.cand_collapse.sub", "預設收合，有輸入字或聯想詞時自動展開，清爽無大空格"),
            anchorTag = "關聯字卡自動收合",
            selector = { it.candidateAutoCollapse },
            mutator = { cur, on -> cur.copy(candidateAutoCollapse = on) },
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("ergo.cand_show.title", "顯示候選與關聯字卡列"),
            subtitle = AppI18n.t("ergo.cand_show.sub", "關閉後完全隱藏字卡列（0dp 不佔畫面高度）；仍可按空白鍵直出首選字"),
            selector = { it.showCandidateBar },
            mutator = { cur, on -> cur.copy(showCandidateBar = on) },
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("ergo.zh_pred.title", "中文關聯聯想字（打完字後推薦下一詞）"),
            subtitle = AppI18n.t("ergo.zh_pred.sub", "可單獨關閉中文輸入完成後的聯想詞推薦（保留正常注音／拼音選字）"),
            anchorTag = "中文關聯聯想字",
            selector = { it.zhNextWordPredictions },
            mutator = { cur, on -> cur.copy(zhNextWordPredictions = on) },
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("ergo.zh_short.title", "注音首碼簡拼與無聲調即時聯想"),
            subtitle = AppI18n.t("ergo.zh_short.sub", "開啟時打單一注音或免聲調首碼（如 ㄋㄕㄅㄕ）即自動推薦詞彙；關閉後需完整輸入聲調（含一聲空白鍵）才顯示候選字"),
            anchorTag = "注音首碼簡拼與無聲調即時聯想",
            selector = { it.zhuyinShorthandEnabled },
            mutator = { cur, on -> cur.copy(zhuyinShorthandEnabled = on) },
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("ergo.zh_order.title", "大千注音「聲韻母按反」容錯重排"),
            subtitle = AppI18n.t("ergo.zh_order.sub", "同一音節誤將韻母／介音先按於聲母前（如 ㄜㄓˋ → 這、ㄠㄏˇ → 好、ㄍㄤㄨ → 光）時自動重排補入候選，不影響正常連打"),
            anchorTag = "聲韻母按反",
            selector = { it.zhuyinOrderTolerance },
            mutator = { cur, on -> cur.copy(zhuyinOrderTolerance = on) },
        )

        val repairCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(8f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
        }
        val repairTitleTv = TextView(context).apply {
            tag = "大千注音鄰鍵誤觸修復"
            text = AppI18n.t("ergo.repair.title", "大千注音鄰鍵誤觸修復 ＆ 不成字警示")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(6f))
        }
        fun describeRepairLevel(level: Int): String = when (level) {
            KeyboardWanderPrefs.ZHUYIN_REPAIR_OFF ->
                AppI18n.t("ergo.repair.desc_off", "關閉：完全照實際按鍵輸出，不主動替換鄰鍵；僅依下方開關在拼不出國字時提示。")
            KeyboardWanderPrefs.ZHUYIN_REPAIR_BALANCED ->
                AppI18n.t("ergo.repair.desc_bal", "溫和：含保守死路救援；連打詞組時若緊鄰鍵可組成高信心多字詞（如 電考→電腦），優先提為第 1 候選並於第 2 候選保留原輸入。")
            KeyboardWanderPrefs.ZHUYIN_REPAIR_AGGRESSIVE ->
                AppI18n.t("ergo.repair.desc_agg", "積極：含保守死路救援；放寬斜角鄰鍵與相鄰聲調誤觸（如 ˋ↔ˇ）並降低上下文門檻，仍於第 2 候選保留原輸入隨時點回。")
            else ->
                AppI18n.t("ergo.repair.desc_cons", "保守（預設）：僅在音節完全拼不出任何國字時（如 ㄒ˙→ㄒㄧ、ㄇㄩˇ→女），依大千物理鄰鍵自動救援，對合法音節零誤改。")
        }
        val repairDescTv = TextView(context).apply {
            text = describeRepairLevel(currentPrefs.zhuyinNeighborRepairLevel)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setLineSpacing(dp(1.5f).toFloat(), 1f)
            setPadding(dp(2f), dp(6f), dp(2f), dp(6f))
        }
        repairCard.addView(repairTitleTv)
        val updateRepairPills = AdvancedSectionUi.addHorizontalPillGroup(
            context = context,
            parent = repairCard,
            options = listOf(
                KeyboardWanderPrefs.ZHUYIN_REPAIR_OFF to AppI18n.t("search.badge.repair_off", "關閉"),
                KeyboardWanderPrefs.ZHUYIN_REPAIR_CONSERVATIVE to AppI18n.t("search.badge.repair_cons", "保守"),
                KeyboardWanderPrefs.ZHUYIN_REPAIR_BALANCED to AppI18n.t("search.badge.repair_bal", "溫和"),
                KeyboardWanderPrefs.ZHUYIN_REPAIR_AGGRESSIVE to AppI18n.t("search.badge.repair_agg", "積極"),
            ),
            selectedId = currentPrefs.zhuyinNeighborRepairLevel,
            themeAppliers = themeAppliers,
            paletteProvider = { activePalette },
        ) { level ->
            onMutatePrefs { it.copy(zhuyinNeighborRepairLevel = level) }
            repairDescTv.text = describeRepairLevel(level)
        }
        repairCard.addView(repairDescTv)
        prefRenderers.add { p ->
            updateRepairPills(p.zhuyinNeighborRepairLevel)
            repairDescTv.text = describeRepairLevel(p.zhuyinNeighborRepairLevel)
        }
        addBoundSwitch(
            parent = repairCard,
            title = AppI18n.t("ergo.alert_haptic.title", "不成字警示 · 震動回饋"),
            subtitle = AppI18n.t("ergo.alert_haptic.sub", "按完聲調或空白鍵仍拼不出國字時，以短促雙脈衝震動提醒（預設開啟）"),
            selector = { it.zhuyinInvalidAlertHaptic },
            mutator = { cur, on -> cur.copy(zhuyinInvalidAlertHaptic = on) },
        )
        addBoundSwitch(
            parent = repairCard,
            title = AppI18n.t("ergo.alert_flash.title", "不成字警示 · 注音框閃紅"),
            subtitle = AppI18n.t("ergo.alert_flash.sub", "不成字時浮動注音條以淡紅底暈＋粗紅框＋輕微左右抖動提示 0.9 秒，按退格或下一鍵立即消退（預設開啟）"),
            selector = { it.zhuyinInvalidAlertFlash },
            mutator = { cur, on -> cur.copy(zhuyinInvalidAlertFlash = on) },
        )
        addBoundSwitch(
            parent = repairCard,
            title = AppI18n.t("ergo.alert_sound.title", "不成字警示 · 柔和提示音"),
            subtitle = AppI18n.t("ergo.alert_sound.sub", "不成字時播放短促柔和的本機提示音，遵循手機靜音模式且零權限（預設關閉）"),
            selector = { it.zhuyinInvalidAlertSound },
            mutator = { cur, on -> cur.copy(zhuyinInvalidAlertSound = on) },
        )

        val alertPreviewRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2f), dp(8f), dp(2f), dp(4f))
        }
        val demoPillBg = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
        val demoPillTv = TextView(context).apply {
            text = "ㄅㄩㄥˋ"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
            background = demoPillBg
        }
        val demoHintTv = TextView(context).apply {
            text = AppI18n.t("ergo.alert_preview", "紅框預覽")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(8f), 0, dp(8f), 0)
        }
        val testAlertBtnBg = GradientDrawable().apply { cornerRadius = dp(16f).toFloat() }
        val testAlertBtn = TextView(context).apply {
            text = AppI18n.t("ergo.alert_test_btn", "試震／試聽警示")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14f), dp(7f), dp(14f), dp(7f))
            background = testAlertBtnBg
            isClickable = true
            isFocusable = true
        }
        var demoResetRunnable: Runnable? = null
        var demoShakeAnim: android.animation.ObjectAnimator? = null
        fun styleDemoPillNormal(p: ImeThemePalette) {
            demoPillBg.setColor(if (p.isDark) p.keyBg else p.imeBg)
            demoPillBg.setStroke(dp(1f).coerceAtLeast(1), p.appBorder)
            demoPillTv.setTextColor(p.keyMainText)
            demoPillTv.translationX = 0f
        }
        testAlertBtn.setOnClickListener {
            val latest = prefsProvider()
            if (!latest.zhuyinInvalidAlertHaptic &&
                !latest.zhuyinInvalidAlertFlash &&
                !latest.zhuyinInvalidAlertSound
            ) {
                SettingsFeedbackGuard.showToast(context, AppI18n.t("ergo.alert_need_one", "請先開啟上方至少一項不成字警示開關"), Toast.LENGTH_SHORT)
                return@setOnClickListener
            }
            onPreviewInvalidAlert(latest)
            if (latest.zhuyinInvalidAlertFlash) {
                demoResetRunnable?.let { demoPillTv.removeCallbacks(it) }
                demoShakeAnim?.cancel()
                val p = activePalette
                demoPillBg.setColor(if (p.isDark) 0xFF4A1C1C.toInt() else 0xFFFEE2E2.toInt())
                demoPillBg.setStroke(dp(2.5f).coerceAtLeast(3), 0xFFEF4444.toInt())
                val amp = dp(4.5f).toFloat()
                demoShakeAnim = android.animation.ObjectAnimator.ofFloat(
                    demoPillTv,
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
                val r = Runnable { styleDemoPillNormal(activePalette) }
                demoResetRunnable = r
                demoPillTv.postDelayed(r, 900L)
            }
        }
        alertPreviewRow.addView(demoPillTv)
        alertPreviewRow.addView(
            demoHintTv,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        alertPreviewRow.addView(testAlertBtn)
        repairCard.addView(alertPreviewRow)

        themeAppliers.add { p ->
            repairTitleTv.setTextColor(p.appTextPrimary)
            repairDescTv.setTextColor(p.appTextSecondary)
            demoHintTv.setTextColor(p.appTextSecondary)
            styleDemoPillNormal(p)
            testAlertBtn.setTextColor(p.candPrimaryText)
            testAlertBtnBg.setColor(p.candPrimaryBg)
            (repairCard.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
        }
        parent.addView(
            repairCard,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(8f)
                bottomMargin = dp(8f)
            },
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("ergo.seg_edit.title", "長句分段改詞（點選局部候選不清空整句）"),
            subtitle = AppI18n.t("ergo.seg_edit.sub", "多音節組字時可使用 [◄] [►] 或點擊注音條音節切換局部選詞並保留整句，最後按確認鍵一次送出"),
            anchorTag = "長句分段改詞",
            selector = { it.zhuyinSegmentEditEnabled },
            mutator = { cur, on -> cur.copy(zhuyinSegmentEditEnabled = on) },
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("ergo.ctx_assoc.title", "首碼注音「前 1～2 字」上下文習慣關聯"),
            subtitle = AppI18n.t("ergo.ctx_assoc.sub", "輸入第 1 個注音符號時結合游標前 1～2 字詞與加密 SQLCipher 習慣優先推薦接續詞（密碼框與離線裝甲嚴格停用）"),
            selector = { it.zhuyinFirstSymbolContextAssoc },
            mutator = { cur, on -> cur.copy(zhuyinFirstSymbolContextAssoc = on) },
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("ergo.punct_sug.title", "離線一鍵補標點建議（預設關閉）"),
            subtitle = AppI18n.t("ergo.punct_sug.sub", "輸入長句後於候選列提供「補「。」／補「？」」提示，僅點擊才插入，絕不改寫 Enter；自動排除密碼、裝甲、網址與程式碼"),
            anchorTag = "離線一鍵補標點建議",
            selector = { it.offlinePunctSuggestEnabled },
            mutator = { cur, on -> cur.copy(offlinePunctSuggestEnabled = on) },
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("ergo.en_sug.title", "英文模式顯示拼字建議字卡"),
            subtitle = AppI18n.t("ergo.en_sug.sub", "關閉後英文鍵盤改為純直出輸入，不組字、不顯示英文字卡、絕不自動變字"),
            anchorTag = "英文模式顯示拼字建議字卡",
            selector = { it.englishSuggestionsEnabled },
            mutator = { cur, on -> cur.copy(englishSuggestionsEnabled = on) },
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("ergo.en_ac.title", "英文空白鍵自動校正（預設關閉）"),
            subtitle = AppI18n.t("ergo.en_ac.sub", "關閉時永遠保留你實際輸入的英文字母（如 fo 不會被自動改成 of），只有主動點擊字卡才會替換"),
            anchorTag = "英文空白鍵自動校正",
            selector = { it.englishAutoCorrect },
            mutator = { cur, on -> cur.copy(englishAutoCorrect = on) },
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("ergo.per_app.title", "依各 App 獨立記憶中英與繁簡狀態"),
            subtitle = AppI18n.t("ergo.per_app.sub", "各個 App 分別記住上次使用的中／英與繁／簡模式（僅存於記憶體、不寫入硬碟，密碼／網址／無痕欄不會覆蓋記憶）"),
            anchorTag = "依各 App 獨立記憶",
            selector = { it.perAppLanguageMemory },
            mutator = { cur, on -> cur.copy(perAppLanguageMemory = on) },
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("ergo.tb_collapse.title", "頂部工具列自動收合（有複製或輸入即展開）"),
            subtitle = AppI18n.t("ergo.tb_collapse.sub", "空白框預設收合；複製文字、打字或啟用工具時立即展開"),
            selector = { it.toolbarAutoCollapse },
            mutator = { cur, on -> cur.copy(toolbarAutoCollapse = on) },
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("ergo.globe_key.title", "鍵盤內顯示地球輸入法切換鍵"),
            subtitle = AppI18n.t("ergo.globe_key.sub", "預設關閉以避免與系統導覽列地球鍵重複"),
            selector = { it.showGlobeKey },
            mutator = { cur, on -> cur.copy(showGlobeKey = on) },
        )

        applyPalette(activePalette)
    }

    fun buildGesturesInto(parent: LinearLayout) {
        parent.addView(
            AdvancedSectionUi.makeSectionTitle(
                context = context,
                title = AppI18n.t("gest.title", "手勢、游標與兩岸詞彙"),
                icon = SettingsIcon.KEYBOARD,
                themeAppliers = themeAppliers,
                initialPalette = activePalette,
                anchorTag = "手勢、游標與兩岸詞彙",
            ),
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("gest.cursor_arrows.title", "工具列游標左右微調鈕"),
            subtitle = AppI18n.t("gest.cursor_arrows.sub", "支援長按連發逐字微調游標位置"),
            anchorTag = "工具列游標左右微調鈕",
            selector = { it.showCursorArrows },
            mutator = { cur, on -> cur.copy(showCursorArrows = on) },
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("gest.haptic.title", "按鍵震動回饋"),
            subtitle = AppI18n.t("gest.haptic.sub", "遵循 Android 系統「觸覺回饋／觸控震動」總開關（總開關關閉時依規範不震動；小米手機請併檢「音效與震動 → 觸覺回饋」強度）"),
            anchorTag = "按鍵震動回饋",
            selector = { it.hapticEnabled },
            mutator = { cur, on -> cur.copy(hapticEnabled = on) },
        )

        val warnCard = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(8f), dp(10f), dp(8f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
            visibility = View.GONE
        }
        val warnTv = TextView(context).apply {
            text = AppI18n.t("gest.haptic_sys_off", "偵測到手機系統「觸覺回饋」已關閉，按鍵暫時不會震動（符合 Android 13+ 標準聯動行為）。")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setLineSpacing(dp(1.5f).toFloat(), 1f)
        }
        val warnBtn = TextView(context).apply {
            text = AppI18n.t("gest.open_settings", "開啟設定")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
            background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
            setOnClickListener {
                runCatching {
                    val intent = Intent(Settings.ACTION_SOUND_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                }.onFailure {
                    SettingsFeedbackGuard.showToast(
                        context,
                        AppI18n.t("gest.haptic_sys_toast", "請至手機「設定 → 音效與震動」開啟觸覺回饋"),
                        Toast.LENGTH_SHORT,
                    )
                }
            }
        }
        warnCard.addView(warnTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) })
        warnCard.addView(warnBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        themeAppliers.add { p ->
            warnTv.setTextColor(p.warnText)
            warnBtn.setTextColor(p.accentText)
            (warnBtn.background as? GradientDrawable)?.setColor(p.accentBg)
            (warnCard.background as? GradientDrawable)?.apply {
                setColor(p.warnBg)
                setStroke(dp(1f), p.warnText)
            }
        }
        hapticSystemWarningCard = warnCard
        parent.addView(
            warnCard,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(6f)
                bottomMargin = dp(4f)
            },
        )
        prefRenderers.add { p -> refreshHapticSystemWarning(p) }
        refreshHapticSystemWarning(currentPrefs)

        val hapticWaveLabel = TextView(context).apply {
            text = AppI18n.t("gest.haptic_wave.title", "震動波形模式")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(8f), 0, dp(4f))
        }
        themeAppliers.add { p -> hapticWaveLabel.setTextColor(p.appTextPrimary) }
        parent.addView(hapticWaveLabel)
        val updateHapticWave = AdvancedSectionUi.addHorizontalPillGroup(
            context = context,
            parent = parent,
            options = listOf(
                KeyboardWanderPrefs.HAPTIC_WAVE_CRISP to AppI18n.t("gest.haptic_wave.crisp", "單擊俐落"),
                KeyboardWanderPrefs.HAPTIC_WAVE_TACTILE_DUAL to AppI18n.t("gest.haptic_wave.tactile", "段落雙脈衝"),
                KeyboardWanderPrefs.HAPTIC_WAVE_SOFT to AppI18n.t("gest.haptic_wave.soft", "柔和觸底"),
            ),
            selectedId = currentPrefs.hapticWaveformMode,
            themeAppliers = themeAppliers,
            paletteProvider = { activePalette },
        ) { wave ->
            onMutatePrefs { it.copy(hapticWaveformMode = wave) }
            onPreviewHaptic(prefsProvider().copy(hapticEnabled = true, hapticWaveformMode = wave))
        }
        prefRenderers.add { p -> updateHapticWave(p.hapticWaveformMode) }

        val updateHapticAmpSlider = AdvancedSectionUi.addHairlineSliderRow(
            context = context,
            parent = parent,
            label = AppI18n.t("gest.haptic_amp.title", "震動強度（強弱）"),
            minVal = 10,
            maxVal = 100,
            initial = currentPrefs.hapticAmplitudePercent,
            unit = "%",
            themeAppliers = themeAppliers,
            onLiveChange = { v -> onLivePreview(prefsProvider().copy(hapticAmplitudePercent = v)) },
            onCommitChange = { v ->
                onMutatePrefs { it.copy(hapticAmplitudePercent = v) }
                onPreviewHaptic(prefsProvider().copy(hapticEnabled = true, hapticAmplitudePercent = v))
            },
        )
        prefRenderers.add { p -> updateHapticAmpSlider(p.hapticAmplitudePercent) }

        val updateHapticSlider = AdvancedSectionUi.addHairlineSliderRow(
            context = context,
            parent = parent,
            label = AppI18n.t("gest.haptic_dur.title", "震動回饋時長（長短／毫秒）"),
            minVal = 5,
            maxVal = 40,
            initial = currentPrefs.hapticDurationMs,
            unit = " ms",
            themeAppliers = themeAppliers,
            onLiveChange = { v -> onLivePreview(prefsProvider().copy(hapticDurationMs = v)) },
            onCommitChange = { v ->
                onMutatePrefs { it.copy(hapticDurationMs = v) }
                onPreviewHaptic(prefsProvider().copy(hapticEnabled = true, hapticDurationMs = v))
            },
        )
        prefRenderers.add { p -> updateHapticSlider(p.hapticDurationMs) }

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("gest.sound.title", "按鍵音效"),
            subtitle = AppI18n.t("gest.sound.sub", "支援系統原生音與免版稅機械軸合成音，遵循手機靜音模式且語音收音時自動靜音"),
            anchorTag = "按鍵音效",
            selector = { it.keySoundEnabled },
            mutator = { cur, on -> cur.copy(keySoundEnabled = on) },
        )

        val soundProfileHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8f), 0, dp(4f))
        }
        val soundProfileLabel = TextView(context).apply {
            text = AppI18n.t("gest.sound_profile.title", "按鍵音色（物理鍵盤／常見音效）")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val previewSoundBtn = TextView(context).apply {
            text = AppI18n.t("gest.sound_preview_btn", "試聽按鍵音")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            setOnClickListener {
                val p = prefsProvider()
                onPreviewSound(
                    p.copy(
                        keySoundEnabled = true,
                        keySoundVolume = if (p.keySoundVolume == 0) 50 else p.keySoundVolume,
                    ),
                )
            }
        }
        themeAppliers.add { p ->
            soundProfileLabel.setTextColor(p.appTextPrimary)
            previewSoundBtn.setTextColor(p.candPrimaryText)
            (previewSoundBtn.background as? GradientDrawable)?.setColor(p.candPrimaryBg)
        }
        soundProfileHeader.addView(soundProfileLabel, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        soundProfileHeader.addView(previewSoundBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        parent.addView(soundProfileHeader)

        val updateSoundProfile = AdvancedSectionUi.addHorizontalPillGroup(
            context = context,
            parent = parent,
            options = listOf(
                KeyboardWanderPrefs.SOUND_PROFILE_SYSTEM to AppI18n.t("basic.tier.sound.system", "系統"),
                KeyboardWanderPrefs.SOUND_PROFILE_SOFT_TAP to AppI18n.t("basic.tier.sound.soft", "柔音"),
                KeyboardWanderPrefs.SOUND_PROFILE_MECH_RED to AppI18n.t("basic.tier.sound.red", "紅軸"),
                KeyboardWanderPrefs.SOUND_PROFILE_MECH_BROWN to AppI18n.t("basic.tier.sound.brown", "茶軸"),
                KeyboardWanderPrefs.SOUND_PROFILE_MECH_BLUE to AppI18n.t("basic.tier.sound.blue", "青軸"),
            ),
            selectedId = currentPrefs.keySoundProfile,
            themeAppliers = themeAppliers,
            paletteProvider = { activePalette },
        ) { profile ->
            onMutatePrefs { cur ->
                cur.copy(
                    keySoundProfile = profile,
                    keySoundVolume = if (cur.keySoundVolume == 0) 50 else cur.keySoundVolume,
                )
            }
            val p = prefsProvider()
            onPreviewSound(
                p.copy(
                    keySoundEnabled = true,
                    keySoundProfile = profile,
                    keySoundVolume = if (p.keySoundVolume == 0) 50 else p.keySoundVolume,
                ),
            )
        }
        prefRenderers.add { p -> updateSoundProfile(p.keySoundProfile) }

        val updateKeySoundSlider = AdvancedSectionUi.addHairlineSliderRow(
            context = context,
            parent = parent,
            label = AppI18n.t("gest.sound_vol.title", "按鍵音效音量"),
            minVal = 0,
            maxVal = 100,
            initial = currentPrefs.keySoundVolume,
            unit = "%",
            themeAppliers = themeAppliers,
            onLiveChange = { v -> onLivePreview(prefsProvider().copy(keySoundVolume = v)) },
            onCommitChange = { v ->
                onMutatePrefs { it.copy(keySoundVolume = v) }
                if (v > 0) {
                    onPreviewSound(prefsProvider().copy(keySoundEnabled = true, keySoundVolume = v))
                }
            },
        )
        prefRenderers.add { p -> updateKeySoundSlider(p.keySoundVolume) }

        val updateKeyPitchSlider = AdvancedSectionUi.addHairlineSliderRow(
            context = context,
            parent = parent,
            label = AppI18n.t("gest.sound_pitch.title", "按鍵音調手感（低沉 ↔ 清脆）"),
            minVal = 80,
            maxVal = 125,
            initial = currentPrefs.keySoundPitchPercent,
            unit = "%",
            themeAppliers = themeAppliers,
            onLiveChange = { v -> onLivePreview(prefsProvider().copy(keySoundPitchPercent = v)) },
            onCommitChange = { v ->
                onMutatePrefs { it.copy(keySoundPitchPercent = v) }
                onPreviewSound(prefsProvider().copy(keySoundEnabled = true, keySoundPitchPercent = v))
            },
        )
        prefRenderers.add { p -> updateKeyPitchSlider(p.keySoundPitchPercent) }

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("gest.en_glide.title", "英文滑行輸入（Glide Typing）"),
            subtitle = AppI18n.t("gest.en_glide.sub", "在英文鍵盤手指連續滑過字母即可 100% 離線組字，上方候選列可即時改選"),
            anchorTag = "英文滑行輸入",
            selector = { it.glideTypingEnabled },
            mutator = { cur, on -> cur.copy(glideTypingEnabled = on) },
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("gest.zh_glide.title", "注音滑行輸入（大千 41／倚天 26／許氏 26）"),
            subtitle = AppI18n.t("gest.zh_glide.sub", "在注音鍵盤一筆滑過「聲母→介音→韻母→聲調」即可連續整句組字，單鍵純垂直上／下滑仍保留角標快輸入"),
            selector = { it.zhuyinGlideEnabled },
            mutator = { cur, on -> cur.copy(zhuyinGlideEnabled = on) },
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("gest.glide_trail.title", "顯示滑行軌跡線"),
            subtitle = AppI18n.t("gest.glide_trail.sub", "滑行時於鍵盤上繪製流暢主題漸層軌跡（零額外記憶體配置）"),
            anchorTag = "顯示滑行軌跡線",
            selector = { it.glideTrailEnabled },
            mutator = { cur, on -> cur.copy(glideTrailEnabled = on) },
        )

        val glideSensTitle = TextView(context).apply {
            text = AppI18n.t("gest.glide_sens.title", "滑行輸入靈敏度（中／英文共用）")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(10f), 0, dp(4f))
        }
        themeAppliers.add { p -> glideSensTitle.setTextColor(p.appTextPrimary) }
        parent.addView(glideSensTitle)

        val updateGlideSens = AdvancedSectionUi.addHorizontalPillGroup(
            context = context,
            parent = parent,
            options = listOf(
                0 to AppI18n.t("gest.glide_sens.low", "精準（低）"),
                1 to AppI18n.t("gest.glide_sens.mid", "標準（中）"),
                2 to AppI18n.t("gest.glide_sens.high", "靈敏（高）"),
            ),
            selectedId = currentPrefs.glideSensitivity,
            themeAppliers = themeAppliers,
            paletteProvider = { activePalette },
        ) { sens ->
            onMutatePrefs { it.copy(glideSensitivity = sens) }
        }
        prefRenderers.add { p -> updateGlideSens(p.glideSensitivity) }

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("gest.fin_armor.title", "金融／支付／密碼管家自動裝甲"),
            subtitle = AppI18n.t("gest.fin_armor.sub", "於台灣各大銀行、行動支付、加密錢包與密碼管家 App 自動凍結詞頻學習、剪貼簿與 AI 模組"),
            anchorTag = "金融／支付／密碼管家自動裝甲",
            selector = { it.financialAutoArmorEnabled },
            mutator = { cur, on -> cur.copy(financialAutoArmorEnabled = on) },
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("gest.dbl_space.title", "連點兩下空白鍵插入句號"),
            subtitle = AppI18n.t("gest.dbl_space.sub", "中文插入「。」，英文插入「. 」"),
            anchorTag = "連點兩下空白鍵插入句號",
            selector = { it.doubleSpacePeriod },
            mutator = { cur, on -> cur.copy(doubleSpacePeriod = on) },
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("gest.opencc.title", "OpenCC 兩岸慣用詞彙自動互轉"),
            subtitle = AppI18n.t("gest.opencc.sub", "繁簡切換時自動轉換慣用詞（例如：軟體 ↔ 软件）"),
            anchorTag = "OpenCC 兩岸慣用詞彙自動互轉",
            selector = { it.openccRegionalIdioms },
            mutator = { cur, on -> cur.copy(openccRegionalIdioms = on) },
        )

        // ==================== Armored Clipboard & Pinned Snippets ====================
        val clipTitle = AdvancedSectionUi.makeSectionTitle(
            context = context,
            title = AppI18n.t("gest.clip.title", "裝甲型剪貼簿、加密釘選與信箱記憶"),
            icon = SettingsIcon.LOCK,
            themeAppliers = themeAppliers,
            initialPalette = activePalette,
            anchorTag = "裝甲型剪貼簿、加密釘選與信箱記憶",
        )
        clipboardSectionView = clipTitle
        parent.addView(clipTitle)

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("gest.clip_enable.title", "啟用裝甲型剪貼簿（含雙欄面板與加密釘選）"),
            subtitle = AppI18n.t("gest.clip_enable.sub", "一般複製僅存於記憶體到期焚毀，自動過濾密碼／卡號；手動釘選項目以 KeyStore AES-256-GCM 加密保存"),
            selector = { it.clipboardHistoryEnabled },
            mutator = { cur, on -> cur.copy(clipboardHistoryEnabled = on) },
        )

        val updateTtl = AdvancedSectionUi.addHorizontalPillGroup(
            context = context,
            parent = parent,
            options = listOf(
                5 to AppI18n.t("gest.clip_ttl.5", "5 分鐘焚毀"),
                15 to AppI18n.t("gest.clip_ttl.15", "15 分鐘焚毀"),
                30 to AppI18n.t("gest.clip_ttl.30", "30 分鐘焚毀"),
            ),
            selectedId = currentPrefs.clipboardTtlMinutes,
            themeAppliers = themeAppliers,
            paletteProvider = { activePalette },
        ) { mins ->
            onMutatePrefs { it.copy(clipboardTtlMinutes = mins) }
        }
        prefRenderers.add { p -> updateTtl(p.clipboardTtlMinutes) }

        val addPinRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8f), 0, dp(8f))
        }
        val addPinInput = EditText(context).apply {
            hint = AppI18n.t("gest.clip_pin_hint", "新增釘選常用片語（地址、統編、常用回覆…）")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            isSingleLine = true
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
        }
        val addPinBtn = TextView(context).apply {
            text = AppI18n.t("gest.clip_pin_btn", "釘選")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
            setOnClickListener {
                val raw = addPinInput.text.toString().trim()
                if (raw.isNotEmpty()) {
                    addPinInput.setText("")
                    runDbAsync({ PinnedClipboardStore.pinItem(context, raw) }) {
                        refreshPinnedClipsList()
                        Toast.makeText(context, AppI18n.t("gest.clip_pin_toast", "已以 AES-256-GCM 硬體加密釘選"), Toast.LENGTH_SHORT).show()
                    }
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

        pinnedClipsContainer = LinearLayout(context).apply {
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
        parent.addView(
            AdvancedSectionUi.makeSecondaryButton(
                context = context,
                label = AppI18n.t("gest.clip_clear_btn", "清空全部已釘選片語（安全覆寫刪除）"),
                icon = SettingsIcon.TRASH,
                themeAppliers = themeAppliers,
                initialPalette = activePalette,
            ) {
                runDbAsync({ PinnedClipboardStore.clearAllPinned(context) }) {
                    refreshPinnedClipsList()
                    Toast.makeText(context, AppI18n.t("gest.clip_clear_toast", "已安全清空全部釘選片語"), Toast.LENGTH_SHORT).show()
                }
            },
        )

        // ==================== Email History ====================
        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("gest.email.title", "自動記憶常用信箱與網域"),
            subtitle = AppI18n.t("gest.email.sub", "僅存於本機加密區，密碼與無痕框絕不紀錄"),
            anchorTag = "自動記憶常用信箱與網域",
            selector = { it.emailHistoryEnabled },
            mutator = { cur, on -> cur.copy(emailHistoryEnabled = on) },
        )

        val addEmailRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8f), 0, dp(8f))
        }
        val addEmailInput = EditText(context).apply {
            hint = AppI18n.t("gest.email_hint", "新增信箱或網域（例：name@gmail.com）")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            isSingleLine = true
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
        }
        val addEmailBtn = TextView(context).apply {
            text = AppI18n.t("common.add", "新增")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
            setOnClickListener {
                val raw = addEmailInput.text.toString().trim()
                runDbAsync({ EmailHistoryStore.recordEntry(context, raw) }) { ok ->
                    if (ok) {
                        addEmailInput.setText("")
                        refreshEmailHistoryList()
                        Toast.makeText(context, AppI18n.tf("gest.email_added_toast", "已加入信箱優先清單：{email}", "email" to raw), Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, AppI18n.t("gest.email_invalid_toast", "請輸入有效的信箱或網域"), Toast.LENGTH_SHORT).show()
                    }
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

        emailListContainer = LinearLayout(context).apply {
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
        parent.addView(
            AdvancedSectionUi.makeSecondaryButton(
                context = context,
                label = AppI18n.t("gest.email_clear_btn", "清空全部信箱歷史紀錄"),
                icon = SettingsIcon.TRASH,
                themeAppliers = themeAppliers,
                initialPalette = activePalette,
            ) {
                runDbAsync({ EmailHistoryStore.clearAll(context) }) {
                    refreshEmailHistoryList()
                    Toast.makeText(context, AppI18n.t("gest.email_clear_toast", "已清空全部信箱歷史紀錄"), Toast.LENGTH_SHORT).show()
                }
            },
        )

        applyPalette(activePalette)
        refreshDynamicLists()
    }

    fun renderPrefs(prefs: KeyboardWanderPrefs) {
        currentPrefs = prefs
        for (renderer in prefRenderers) {
            renderer(prefs)
        }
        refreshInputModeCarousel?.invoke()
        refreshPinyinSettings?.invoke()
    }

    fun applyPalette(palette: ImeThemePalette) {
        activePalette = palette
        for (applier in themeAppliers) {
            applier(palette)
        }
        renderCandPreview(currentPrefs.candidateFontSp)
        refreshDynamicLists()
    }

    fun refreshDynamicLists() {
        refreshPinnedClipsList()
        refreshEmailHistoryList()
        refreshHapticSystemWarning(prefsProvider())
    }

    private fun refreshHapticSystemWarning(prefs: KeyboardWanderPrefs) {
        val card = hapticSystemWarningCard ?: return
        @Suppress("DEPRECATION")
        val sysHapticVal = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1)
        }.getOrDefault(1)
        val shouldWarn = prefs.hapticEnabled && sysHapticVal == 0
        card.visibility = if (shouldWarn) View.VISIBLE else View.GONE
    }

    private fun addBoundSwitch(
        parent: LinearLayout,
        title: String,
        subtitle: String,
        anchorTag: String = title,
        selector: (KeyboardWanderPrefs) -> Boolean,
        mutator: (KeyboardWanderPrefs, Boolean) -> KeyboardWanderPrefs,
    ) {
        val sw = AdvancedSectionUi.addHairlineSwitchRow(
            context = context,
            parent = parent,
            title = title,
            subtitle = subtitle,
            initial = selector(currentPrefs),
            themeAppliers = themeAppliers,
            anchorTag = anchorTag,
        ) { on ->
            onMutatePrefs { cur -> mutator(cur, on) }
        }
        prefRenderers.add { p -> sw.isChecked = selector(p) }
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
        val samples = listOf(
            AppI18n.t("ergo.cand_sample.1", "今天"),
            AppI18n.t("ergo.cand_sample.2", "天氣"),
            AppI18n.t("ergo.cand_sample.3", "真好"),
            AppI18n.t("ergo.cand_sample.4", "漫遊"),
            AppI18n.t("ergo.cand_sample.5", "謝謝"),
        )
        val hPad = dp((fontSp * 0.65f).coerceIn(10f, 22f))
        val minW = dp((fontSp * 2.55f).coerceIn(46f, 88f))
        val p = activePalette
        val normalBg = if (p.isDark) p.keyBg else p.appBg
        samples.forEachIndexed { i, word ->
            val isTop = i == 0
            val tv = TextView(context).apply {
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

    private fun <T> runDbAsync(work: () -> T, onDone: (T) -> Unit) {
        val exec = ioExecutor
        if (exec == null || exec.isShutdown) {
            onDone(work())
            return
        }
        runCatching {
            exec.execute {
                val res = work()
                val hostView = when {
                    ::pinnedClipsContainer.isInitialized -> pinnedClipsContainer
                    ::emailListContainer.isInitialized -> emailListContainer
                    else -> null
                }
                if (hostView != null) {
                    hostView.post { onDone(res) }
                }
            }
        }
    }

    private fun refreshPinnedClipsList() {
        if (!::pinnedClipsContainer.isInitialized) return
        runDbAsync({ PinnedClipboardStore.loadPinned(context) }) { items ->
            renderPinnedClipsList(items)
        }
    }

    private fun renderPinnedClipsList(items: List<String>) {
        if (!::pinnedClipsContainer.isInitialized) return
        pinnedClipsContainer.removeAllViews()
        val p = activePalette
        if (items.isEmpty()) {
            val emptyTv = TextView(context).apply {
                text = AppI18n.t("gest.clip_empty", "尚無已釘選片語。可於上方新增，或在鍵盤剪貼簿面板中點擊卡片右上角釘選圖示（以 KeyStore AES-256-GCM 加密）。")
                setTextColor(p.appTextSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            }
            pinnedClipsContainer.addView(emptyTv)
            return
        }
        items.forEachIndexed { idx, entry ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2f), dp(6f), dp(2f), dp(6f))
            }
            val tv = TextView(context).apply {
                text = "${idx + 1}. ${entry.replace('\n', ' ')}"
                maxLines = 2
                setTextColor(p.appTextPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            }
            val delBtn = TextView(context).apply {
                text = AppI18n.t("common.delete", "刪除")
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
                    runDbAsync({ PinnedClipboardStore.unpinItem(context, entry) }) { updated ->
                        renderPinnedClipsList(updated)
                    }
                }
            }
            row.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(delBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            pinnedClipsContainer.addView(row)
        }
    }

    private fun refreshEmailHistoryList() {
        if (!::emailListContainer.isInitialized) return
        runDbAsync({ EmailHistoryStore.loadEntries(context) }) { entries ->
            renderEmailHistoryList(entries)
        }
    }

    private fun renderEmailHistoryList(entries: List<String>) {
        if (!::emailListContainer.isInitialized) return
        emailListContainer.removeAllViews()
        val p = activePalette
        if (entries.isEmpty()) {
            val emptyTv = TextView(context).apply {
                text = AppI18n.t("gest.email_empty", "目前尚無記憶的信箱。在一般輸入框打完完整信箱，或於上方手動新增，即會列於此並優先推薦。")
                setTextColor(p.appTextSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            }
            emailListContainer.addView(emptyTv)
            return
        }
        entries.forEachIndexed { idx, entry ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2f), dp(6f), dp(2f), dp(6f))
            }
            val tv = TextView(context).apply {
                text = "${idx + 1}. $entry"
                setTextColor(p.appTextPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            }
            val delBtn = TextView(context).apply {
                text = AppI18n.t("common.delete", "刪除")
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
                    runDbAsync({ EmailHistoryStore.deleteEntry(context, entry) }) { updated ->
                        renderEmailHistoryList(updated)
                    }
                }
            }
            row.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(delBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            emailListContainer.addView(row)
        }
    }
}

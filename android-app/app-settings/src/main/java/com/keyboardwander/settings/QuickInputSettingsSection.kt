package com.keyboardwander.settings

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.widget.LinearLayout
import android.widget.TextView
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.KeyboardWanderPrefs

/**
 * Dedicated Quick-Input Settings section (`快捷輸入設定`) in Advanced Settings (Category: `quick_input`).
 *
 * Centralizes all fast-gesture keyboard controls cleanly in one place:
 *  - Comma key ([，]/[,]) flick-down microphone toggle (long-press always opens 4x7 punctuation grid)
 *  - Zhuyin dual-direction flick mode (Off / Up EN + Down Sym / Up Sym + Down EN)
 *  - English QWERTY dual-direction flick mode (Off / Up Uppercase + Down Sym / Up Sym + Down Uppercase)
 *  - General key downward flick symbols toggle
 *  - Quick jump to [123] 8-way quick-flick customizer
 */
class QuickInputSettingsSection(
    private val context: Context,
    initialPalette: ImeThemePalette,
    initialPrefs: KeyboardWanderPrefs,
    private val onMutatePrefs: ((KeyboardWanderPrefs) -> KeyboardWanderPrefs) -> Unit,
    private val onJumpToEightWayFlick: () -> Unit = {},
) {
    private val themeAppliers = ArrayList<(ImeThemePalette) -> Unit>()
    private val prefRenderers = ArrayList<(KeyboardWanderPrefs) -> Unit>()

    private var activePalette: ImeThemePalette = initialPalette
    private var currentPrefs: KeyboardWanderPrefs = initialPrefs

    private fun dp(v: Float): Int = AdvancedSectionUi.dp(context, v)

    fun buildInto(parent: LinearLayout) {
        parent.addView(
            AdvancedSectionUi.makeSectionTitle(
                context = context,
                title = AppI18n.t("qi.title", "快捷輸入設定（標點盤 · 雙向快滑 · 長按多選）"),
                icon = SettingsIcon.SLIDERS,
                themeAppliers = themeAppliers,
                initialPalette = activePalette,
                anchorTag = "快捷輸入設定（標點盤 · 雙向快滑 · 長按多選）",
            ),
        )

        val introTv = TextView(context).apply {
            text = AppI18n.t("qi.intro", "集中管理鍵盤快捷手勢：長按逗號鍵（，/ ,）彈出 4×7 常用標點滑選盤（含 … …… 「」『』“”‘’）；長按一般數字與字鍵顯示多選膠囊（首格預選原本副符號，相容舊習慣，附 ①–⑩、羅馬數字 Ⅰ–Ⅹ 與延伸符號）。")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, 0, 0, dp(8f))
        }
        themeAppliers.add { p -> introTv.setTextColor(p.appTextSecondary) }
        parent.addView(introTv)

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("qi.comma_voice.title", "逗號鍵（，/ ,）下滑開啟麥克風"),
            subtitle = AppI18n.t("qi.comma_voice.sub", "預設開啟：在底列逗號鍵輕往下滑即啟動語音輸入，長按逗號鍵則開常用標點盤；若開啟「隱藏注音底排『。』鍵」，注音盤逗號下滑將優先輸入「。」（密碼框與離線裝甲一律停用麥克風）"),
            anchorTag = "逗號鍵（，/ ,）下滑開啟麥克風",
            selector = { it.commaFlickDownVoice },
            mutator = { cur, on -> cur.copy(commaFlickDownVoice = on) },
        )

        addBoundSwitch(
            parent = parent,
            title = AppI18n.t("qi.flick_sym.title", "一般鍵上下撥動（快滑 Flick）輸入角標字元"),
            subtitle = AppI18n.t("qi.flick_sym.sub", "預設開啟：統一採「右上＝上滑、右下＝下滑、長按＝多選」規則；單角符號鍵（如注音第一排 1–0 與標點）上滑必出右上角字元，並相容下滑觸發"),
            anchorTag = "一般鍵上下撥動",
            selector = { it.flickDownSymbols },
            mutator = { cur, on -> cur.copy(flickDownSymbols = on) },
        )

        val zhFlickLabel = TextView(context).apply {
            tag = "注音鍵盤雙向快滑"
            text = AppI18n.t("qi.zh_flick.title", "注音鍵盤雙向快滑（右上＝上滑 · 右下＝下滑）")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(10f), 0, dp(2f))
        }
        val zhFlickSub = TextView(context).apply {
            text = AppI18n.t("qi.zh_flick.sub", "按鍵右上角為「上滑」字元、右下角為「下滑」字元，所見即所得；單角鍵（如第一排 1–0 與標點）一律支援上滑，純垂直快滑不與注音滑行衝突。")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, 0, 0, dp(4f))
        }
        themeAppliers.add { p ->
            zhFlickLabel.setTextColor(p.appTextPrimary)
            zhFlickSub.setTextColor(p.appTextSecondary)
        }
        parent.addView(zhFlickLabel)
        parent.addView(zhFlickSub)

        val updateZhFlick = AdvancedSectionUi.addVerticalChoiceRows(
            context = context,
            parent = parent,
            options = listOf(
                KeyboardWanderPrefs.FLICK_MODE_OFF to AppI18n.t("qi.zh_flick.opt_off", "單角符號（右上 1–0／標點：上滑皆可出，亦相容下滑，預設）"),
                KeyboardWanderPrefs.FLICK_MODE_UP_ALT_DOWN_SYM to AppI18n.t("qi.zh_flick.opt_up_alt", "右上英文（上滑） · 右下符號（下滑）"),
                KeyboardWanderPrefs.FLICK_MODE_UP_SYM_DOWN_ALT to AppI18n.t("qi.zh_flick.opt_up_sym", "右上符號（上滑） · 右下英文（下滑）"),
            ),
            selectedId = currentPrefs.zhuyinFlickMode,
            themeAppliers = themeAppliers,
            paletteProvider = { activePalette },
        ) { mode ->
            onMutatePrefs { cur -> cur.copy(zhuyinFlickMode = mode) }
        }
        prefRenderers.add { p -> updateZhFlick(p.zhuyinFlickMode) }

        val enFlickLabel = TextView(context).apply {
            text = AppI18n.t("qi.en_flick.title", "英文鍵盤雙向快滑（右上＝上滑 · 右下＝下滑，預設開啟）")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(10f), 0, dp(2f))
        }
        val enFlickSub = TextView(context).apply {
            text = AppI18n.t("qi.en_flick.sub", "預設啟用「右上反向大小寫（上滑）· 右下數字／符號（下滑）」，免按 Shift 即時輸入大寫（大寫鎖定時上滑可輸入小寫），長按維持延伸符號膠囊。")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, 0, 0, dp(4f))
        }
        themeAppliers.add { p ->
            enFlickLabel.setTextColor(p.appTextPrimary)
            enFlickSub.setTextColor(p.appTextSecondary)
        }
        parent.addView(enFlickLabel)
        parent.addView(enFlickSub)

        val updateEnFlick = AdvancedSectionUi.addVerticalChoiceRows(
            context = context,
            parent = parent,
            options = listOf(
                KeyboardWanderPrefs.FLICK_MODE_OFF to AppI18n.t("qi.en_flick.opt_off", "單角極簡（僅右上符號：上滑／下滑皆出符號）"),
                KeyboardWanderPrefs.FLICK_MODE_UP_ALT_DOWN_SYM to AppI18n.t("qi.en_flick.opt_up_alt", "右上大小寫（上滑） · 右下數字／符號（下滑，預設）"),
                KeyboardWanderPrefs.FLICK_MODE_UP_SYM_DOWN_ALT to AppI18n.t("qi.en_flick.opt_up_sym", "右上數字／符號（上滑） · 右下大小寫（下滑）"),
            ),
            selectedId = currentPrefs.englishFlickMode,
            themeAppliers = themeAppliers,
            paletteProvider = { activePalette },
        ) { mode ->
            onMutatePrefs { cur -> cur.copy(englishFlickMode = mode) }
        }
        prefRenderers.add { p -> updateEnFlick(p.englishFlickMode) }

        parent.addView(
            AdvancedSectionUi.makeSecondaryButton(
                context = context,
                label = AppI18n.t("qi.jump_8way", "前往自訂 [123] 八方向十字快滑捷徑"),
                icon = SettingsIcon.SLIDERS,
                themeAppliers = themeAppliers,
                initialPalette = activePalette,
            ) {
                onJumpToEightWayFlick()
            },
        )

        applyPalette(activePalette)
    }

    private fun addBoundSwitch(
        parent: LinearLayout,
        title: String,
        subtitle: String,
        anchorTag: String = title,
        selector: (KeyboardWanderPrefs) -> Boolean,
        mutator: (KeyboardWanderPrefs, Boolean) -> KeyboardWanderPrefs,
    ) {
        var syncing = false
        val sw = AdvancedSectionUi.addHairlineSwitchRow(
            context = context,
            parent = parent,
            title = title,
            subtitle = subtitle,
            initial = selector(currentPrefs),
            themeAppliers = themeAppliers,
            anchorTag = anchorTag,
        ) { checked ->
            if (!syncing) {
                onMutatePrefs { cur -> mutator(cur, checked) }
            }
        }
        prefRenderers.add { p ->
            val target = selector(p)
            if (sw.isChecked != target) {
                syncing = true
                sw.isChecked = target
                syncing = false
            }
        }
    }

    fun renderPrefs(prefs: KeyboardWanderPrefs) {
        currentPrefs = prefs
        for (renderer in prefRenderers) {
            renderer(prefs)
        }
    }

    fun applyPalette(palette: ImeThemePalette) {
        activePalette = palette
        for (applier in themeAppliers) {
            applier(palette)
        }
    }
}

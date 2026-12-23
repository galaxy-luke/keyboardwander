package com.keyboardwander.settings

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.widget.LinearLayout
import android.widget.TextView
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
                title = "快捷輸入設定（標點盤 · 雙向快滑 · 長按多選）",
                icon = SettingsIcon.SLIDERS,
                themeAppliers = themeAppliers,
                initialPalette = activePalette,
            ),
        )

        val introTv = TextView(context).apply {
            text = "集中管理鍵盤快捷手勢：長按逗號鍵（，/ ,）彈出 4×7 常用標點滑選盤（含 … …… 「」『』“”‘’）；長按一般數字與字鍵顯示多選膠囊（首格預選原本副符號，相容舊習慣，附 ①–⑩、羅馬數字 Ⅰ–Ⅹ 與延伸符號）。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, 0, 0, dp(8f))
        }
        themeAppliers.add { p -> introTv.setTextColor(p.appTextSecondary) }
        parent.addView(introTv)

        addBoundSwitch(
            parent = parent,
            title = "逗號鍵（，/ ,）下滑開啟麥克風",
            subtitle = "預設開啟：在底列逗號鍵輕往下滑即啟動語音輸入，長按逗號鍵則開常用標點盤；關閉後僅停用下滑麥克風（密碼框與離線裝甲一律自動停用）",
            selector = { it.commaFlickDownVoice },
            mutator = { cur, on -> cur.copy(commaFlickDownVoice = on) },
        )

        addBoundSwitch(
            parent = parent,
            title = "一般鍵向下撥動（下拉 Flick）輸入副符號",
            subtitle = "單指向下滑動鍵帽直接輸入右上角數字或標點符號",
            selector = { it.flickDownSymbols },
            mutator = { cur, on -> cur.copy(flickDownSymbols = on) },
        )

        val zhFlickLabel = TextView(context).apply {
            text = "注音鍵盤雙向快滑（上滑／下滑，預設關閉）"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(10f), 0, dp(2f))
        }
        val zhFlickSub = TextView(context).apply {
            text = "開啟後按鍵右上角為「上滑」字元、右下角為「下滑」字元，兩組自動成對互斥；單指純垂直快滑不與注音滑行衝突。"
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
                KeyboardWanderPrefs.FLICK_MODE_OFF to "關閉（僅下滑符號，預設）",
                KeyboardWanderPrefs.FLICK_MODE_UP_ALT_DOWN_SYM to "上滑英文 · 下滑符號",
                KeyboardWanderPrefs.FLICK_MODE_UP_SYM_DOWN_ALT to "上滑符號 · 下滑英文",
            ),
            selectedId = currentPrefs.zhuyinFlickMode,
            themeAppliers = themeAppliers,
            paletteProvider = { activePalette },
        ) { mode ->
            onMutatePrefs { cur -> cur.copy(zhuyinFlickMode = mode) }
        }
        prefRenderers.add { p -> updateZhFlick(p.zhuyinFlickMode) }

        val enFlickLabel = TextView(context).apply {
            text = "英文鍵盤雙向快滑（上滑／下滑，預設關閉）"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(10f), 0, dp(2f))
        }
        val enFlickSub = TextView(context).apply {
            text = "開啟後可在英文 QWERTY 免按 Shift 直接上滑（或下滑）輸入大寫字母，另一方向維持數字／半形符號，鍵面不增加額外雜訊。"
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
                KeyboardWanderPrefs.FLICK_MODE_OFF to "關閉（僅下滑數字／符號，預設）",
                KeyboardWanderPrefs.FLICK_MODE_UP_ALT_DOWN_SYM to "上滑大寫 · 下滑數字／符號",
                KeyboardWanderPrefs.FLICK_MODE_UP_SYM_DOWN_ALT to "上滑數字／符號 · 下滑大寫",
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
                label = "前往自訂 [123] 八方向十字快滑捷徑",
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

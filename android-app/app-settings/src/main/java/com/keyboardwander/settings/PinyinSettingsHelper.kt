package com.keyboardwander.settings

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.keyboardwander.coreffi.NativeCoreEngine
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.ImeThemePalette

/**
 * Modular Double-Pinyin scheme selector (小鶴 / 自然碼 / 微軟 / 國標) + 11-pair Fuzzy Pinyin chip grid.
 */
object PinyinSettingsHelper {

    private val SCHEMES: List<Pair<Int, String>> = listOf(
        KeyboardWanderPrefs.DOUBLE_PINYIN_XIAOHE to "小鶴雙拼",
        KeyboardWanderPrefs.DOUBLE_PINYIN_ZIRANMA to "自然碼",
        KeyboardWanderPrefs.DOUBLE_PINYIN_MSPY to "微軟雙拼",
        KeyboardWanderPrefs.DOUBLE_PINYIN_GUOBIAO to "國標/ABC",
    )

    private val FUZZY_PAIRS: List<Pair<Int, String>> = listOf(
        NativeCoreEngine.FUZZY_Z_ZH to "z ↔ zh",
        NativeCoreEngine.FUZZY_C_CH to "c ↔ ch",
        NativeCoreEngine.FUZZY_S_SH to "s ↔ sh",
        NativeCoreEngine.FUZZY_N_L to "n ↔ l",
        NativeCoreEngine.FUZZY_F_H to "f ↔ h",
        NativeCoreEngine.FUZZY_R_L to "r ↔ l",
        NativeCoreEngine.FUZZY_AN_ANG to "an ↔ ang",
        NativeCoreEngine.FUZZY_EN_ENG to "en ↔ eng",
        NativeCoreEngine.FUZZY_IN_ING to "in ↔ ing",
        NativeCoreEngine.FUZZY_IAN_IANG to "ian ↔ iang",
        NativeCoreEngine.FUZZY_UAN_UANG to "uan ↔ uang",
    )

    fun buildInto(
        context: Context,
        parent: LinearLayout,
        themeAppliers: MutableList<(ImeThemePalette) -> Unit>,
        paletteProvider: () -> ImeThemePalette,
        prefsProvider: () -> KeyboardWanderPrefs,
        onMutatePrefs: ((KeyboardWanderPrefs) -> KeyboardWanderPrefs) -> Unit,
    ): () -> Unit {
        fun dp(v: Float): Int =
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, context.resources.displayMetrics).toInt()

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
        }

        val schemeContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val schemeLabel = TextView(context).apply {
            text = "雙拼方案（鍵帽右下自動顯示韻母提示）"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(6f))
        }
        schemeContainer.addView(schemeLabel)

        val schemeBtns = ArrayList<Pair<Int, TextView>>()
        val schemeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun styleSchemes() {
            val p = paletteProvider()
            val cur = prefsProvider().doublePinyinScheme
            for ((id, tv) in schemeBtns) {
                val active = id == cur
                tv.setTextColor(if (active) p.accentText else p.appTextPrimary)
                (tv.background as? GradientDrawable)?.apply {
                    setColor(if (active) p.accentBg else p.appBg)
                    setStroke(if (active) 0 else dp(1f), p.appBorder)
                }
            }
        }
        for ((id, title) in SCHEMES) {
            val tv = TextView(context).apply {
                text = title
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(6f), dp(8f), dp(6f), dp(8f))
                background = GradientDrawable().apply { cornerRadius = dp(9f).toFloat() }
                setOnClickListener {
                    onMutatePrefs { cur -> cur.copy(doublePinyinScheme = id) }
                    styleSchemes()
                }
            }
            schemeBtns.add(id to tv)
            schemeRow.addView(
                tv,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(5f) },
            )
        }
        schemeContainer.addView(
            schemeRow,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10f)
            },
        )
        card.addView(schemeContainer)

        val fuzzyLabel = TextView(context).apply {
            text = "拼音模糊音開關（全拼／雙拼通用，點擊獨立啟用）"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(6f))
        }
        card.addView(fuzzyLabel)

        val fuzzyBtns = ArrayList<Pair<Int, TextView>>()
        fun styleFuzzy() {
            val p = paletteProvider()
            val mask = prefsProvider().fuzzyPinyinMask
            for ((bit, tv) in fuzzyBtns) {
                val active = (mask and bit) != 0
                tv.setTextColor(if (active) p.accentText else p.appTextSecondary)
                (tv.background as? GradientDrawable)?.apply {
                    setColor(if (active) p.accentBg else p.appBg)
                    setStroke(if (active) 0 else dp(1f), p.appBorder)
                }
            }
        }

        // 3 chips per row
        for (chunk in FUZZY_PAIRS.chunked(3)) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            for ((bit, label) in chunk) {
                val chip = TextView(context).apply {
                    text = label
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(dp(6f), dp(7f), dp(6f), dp(7f))
                    background = GradientDrawable().apply { cornerRadius = dp(9f).toFloat() }
                    setOnClickListener {
                        onMutatePrefs { cur -> cur.copy(fuzzyPinyinMask = cur.fuzzyPinyinMask xor bit) }
                        styleFuzzy()
                    }
                }
                fuzzyBtns.add(bit to chip)
                row.addView(
                    chip,
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(5f) },
                )
            }
            repeat(3 - chunk.size) {
                row.addView(android.view.View(context), LinearLayout.LayoutParams(0, 1, 1f))
            }
            card.addView(
                row,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(5f)
                },
            )
        }

        fun syncVisibility() {
            val m = prefsProvider().zhInputMode
            val isPy = (m == KeyboardWanderPrefs.ZH_MODE_PINYIN_FULL || m == KeyboardWanderPrefs.ZH_MODE_PINYIN_DOUBLE)
            card.visibility = if (isPy) android.view.View.VISIBLE else android.view.View.GONE
            schemeContainer.visibility =
                if (m == KeyboardWanderPrefs.ZH_MODE_PINYIN_DOUBLE) android.view.View.VISIBLE else android.view.View.GONE
        }

        fun renderPrefs() {
            syncVisibility()
            styleSchemes()
            styleFuzzy()
        }

        themeAppliers.add { p ->
            (card.background as? GradientDrawable)?.apply {
                setColor(p.appSurface)
                setStroke(dp(1f), p.appBorder)
            }
            schemeLabel.setTextColor(p.appTextPrimary)
            fuzzyLabel.setTextColor(p.appTextPrimary)
            renderPrefs()
        }

        parent.addView(
            card,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4f)
                bottomMargin = dp(10f)
            },
        )
        renderPrefs()
        return ::renderPrefs
    }

    @Deprecated("Legacy bridge until SettingsActivity refactor")
    @JvmName("buildIntoLegacy")
    fun buildInto(
        context: Context,
        parent: LinearLayout,
        themeAppliers: MutableList<(ImeThemePalette) -> Unit>,
        paletteProvider: () -> ImeThemePalette,
        prefsProvider: () -> KeyboardWanderPrefs,
        onPrefsChanged: (KeyboardWanderPrefs) -> Unit,
    ): () -> Unit = buildInto(
        context = context,
        parent = parent,
        themeAppliers = themeAppliers,
        paletteProvider = paletteProvider,
        prefsProvider = prefsProvider,
        onMutatePrefs = { transform -> onPrefsChanged(transform(prefsProvider())) },
    )
}

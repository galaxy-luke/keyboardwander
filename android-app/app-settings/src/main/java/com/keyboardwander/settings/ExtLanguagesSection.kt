package com.keyboardwander.settings

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.keyboardwander.ipc.ExtLanguageCatalog
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.KeyboardWanderPrefs

/**
 * Pure View-based settings section for opt-in external / Asian multilingual keyboards.
 * Strictly gated at mount time by `KwFeatureFlags.MULTILINGUAL`.
 */
internal class ExtLanguagesSection(
    private val context: Context,
    initialPrefs: KeyboardWanderPrefs,
    private val themeAppliers: MutableList<(ImeThemePalette) -> Unit>,
    private val onMutatePrefs: ((KeyboardWanderPrefs) -> KeyboardWanderPrefs) -> Unit,
) {
    private val switches = LinkedHashMap<String, KeyboardWanderToggleSwitch>()
    private var suppressCallbacks: Boolean = false
    private var currentPrefs: KeyboardWanderPrefs = initialPrefs

    private fun dp(v: Float): Int = AdvancedSectionUi.dp(context, v)

    fun buildInto(parent: LinearLayout) {
        val tipCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(4f)
                bottomMargin = dp(8f)
            }
        }
        val tipTv = TextView(context).apply {
            text = "預設全不勾選時，鍵盤與 [中/En] 行為維持 100% 不變、零額外記憶體佔用。勾選任一語言後：\n• 短按 [中/En] 依序輪換中文、英文與已啟用語言\n• 長按 [中/En] 展開直選膠囊列（同時保留繁↔簡切換）\n• 全部語言均為純本機零聯網演算法，密碼框與未解鎖前維持安全防護。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(2f).toFloat(), 1f)
        }
        tipCard.addView(tipTv)
        themeAppliers.add { p ->
            (tipCard.background as? GradientDrawable)?.apply {
                setColor(p.candPrimaryBg)
                setStroke(dp(1f), p.appBorder)
            }
            tipTv.setTextColor(p.candPrimaryText)
        }
        parent.addView(tipCard)

        val enabledSet = ExtLanguageCatalog.parseEnabledIds(currentPrefs.enabledExtLangsCsv).toSet()
        for (entry in ExtLanguageCatalog.SUPPORTED) {
            val sw = AdvancedSectionUi.addHairlineSwitchRow(
                context = context,
                parent = parent,
                title = entry.displayName,
                subtitle = entry.scriptSummary,
                initial = entry.id in enabledSet,
                themeAppliers = themeAppliers,
                onChange = { checked ->
                    if (suppressCallbacks) return@addHairlineSwitchRow
                    toggleLanguage(entry.id, checked)
                },
            )
            switches[entry.id] = sw
        }

        val hintFooter = TextView(context).apply {
            text = "說明：日文首版支援平假名／片假名／羅馬字即時切換（ra-men → らーめん / ラーメン）；長音 ー 可由 。 鍵上滑／長按、P 鍵長按或符號頁長按 — 直打。泰文版面固定 4 排不疊加數字列。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT
            gravity = Gravity.START
            setPadding(0, dp(8f), 0, dp(2f))
        }
        themeAppliers.add { p -> hintFooter.setTextColor(p.appTextSecondary) }
        parent.addView(hintFooter)
    }

    private fun toggleLanguage(langId: String, enabled: Boolean) {
        onMutatePrefs { cur ->
            val currentSet = ExtLanguageCatalog.parseEnabledIds(cur.enabledExtLangsCsv).toMutableSet()
            if (enabled) currentSet.add(langId) else currentSet.remove(langId)
            val ordered = ExtLanguageCatalog.SUPPORTED_IDS.filter { it in currentSet }
            val nextCsv = ordered.joinToString(",")
            val nextActive = ExtLanguageCatalog.sanitizeActiveId(cur.activeExtLang, ordered)
            cur.copy(
                enabledExtLangsCsv = nextCsv,
                activeExtLang = nextActive,
            )
        }
    }

    fun renderPrefs(prefs: KeyboardWanderPrefs) {
        currentPrefs = prefs
        val enabledSet = ExtLanguageCatalog.parseEnabledIds(prefs.enabledExtLangsCsv).toSet()
        suppressCallbacks = true
        try {
            for ((id, sw) in switches) {
                val want = id in enabledSet
                if (sw.isChecked != want) {
                    sw.isChecked = want
                }
            }
        } finally {
            suppressCallbacks = false
        }
    }
}

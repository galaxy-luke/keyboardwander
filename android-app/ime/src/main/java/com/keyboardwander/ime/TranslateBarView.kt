package com.keyboardwander.ime

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.BackgroundColorSpan
import android.text.style.StrikethroughSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.ThemeCatalog
import com.keyboardwander.ipc.TranslateLanguageCatalog

/**
 * SwiftKey-inspired 100% Offline Live Translation Bar (pure native Android View, zero Compose, zero network).
 *
 * Layout:
 *  - Row 1: [Source Lang ▾]   [⇄ Swap]   [Target Lang ▾]
 *  - Optional expandable language picker strip (tapped when choosing source or target)
 *  - Row 2: [< Exit]  [ ✎ source text |  × Clear ]
 *  - Optional missing-model trust banner with 1-tap jump to Settings offline language downloader
 */
class TranslateBarView(context: Context) : LinearLayout(context) {

    interface Listener {
        fun onCloseTranslate()
        fun onLanguagesChanged(sourceCode: String, targetCode: String)
        fun onClearSourceText()
        fun onGoDownloadModelsClick()
    }

    var listener: Listener? = null

    private enum class PickingSide { NONE, SOURCE, TARGET }

    private val density = resources.displayMetrics.density
    private val strokePx = 1.85f * density
    private var palette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, isSystemDark = false)

    private var sourceCode: String = "zh"
    private var targetCode: String = "en"
    private var pickingSide: PickingSide = PickingSide.NONE

    private val swapIcon: VectorIconDrawable
    private val backIcon: VectorIconDrawable
    private val penIcon: VectorIconDrawable
    private val clearIcon: VectorIconDrawable
    private val shieldIcon: VectorIconDrawable

    private val sourceLangBtn: TextView
    private val swapBtn: ImageView
    private val targetLangBtn: TextView
    private val langPickerScroll: HorizontalScrollView
    private val langPickerRow: LinearLayout

    private val backBtn: ImageView
    private val inputPill: LinearLayout
    private val sourceTextView: TextView
    private val clearBtn: ImageView

    private val missingBanner: LinearLayout
    private val missingMsgTv: TextView
    private val missingActionBtn: TextView

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    init {
        orientation = VERTICAL
        visibility = View.GONE
        setPadding(dp(8f), dp(5f), dp(8f), dp(5f))

        swapIcon = VectorIconDrawable(ImeIcon.SWAP_HORIZ, dp(18f), palette.accentBg, strokePx)
        backIcon = VectorIconDrawable(ImeIcon.CHEVRON_LEFT, dp(18f), palette.keyMainText, strokePx)
        penIcon = VectorIconDrawable(ImeIcon.PEN, dp(14f), palette.keySubText, strokePx)
        clearIcon = VectorIconDrawable(ImeIcon.CLOSE, dp(14f), palette.keySubText, strokePx)
        shieldIcon = VectorIconDrawable(ImeIcon.SHIELD_LOCK, dp(15f), palette.warnText, strokePx)

        // Row 1: Language pair header
        val langRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        sourceLangBtn = TextView(context).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
            setOnClickListener { togglePicker(PickingSide.SOURCE) }
        }
        swapBtn = ImageView(context).apply {
            setImageDrawable(swapIcon)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = AppI18n.t("txbar.swap_cd", "互換語言")
            background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
            setOnClickListener {
                val oldSrc = sourceCode
                sourceCode = targetCode
                targetCode = oldSrc
                pickingSide = PickingSide.NONE
                langPickerScroll.visibility = View.GONE
                refreshLangLabels()
                listener?.onLanguagesChanged(sourceCode, targetCode)
            }
        }
        targetLangBtn = TextView(context).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
            setOnClickListener { togglePicker(PickingSide.TARGET) }
        }
        langRow.addView(sourceLangBtn, LayoutParams(0, dp(30f), 1f))
        langRow.addView(
            swapBtn,
            LayoutParams(dp(42f), dp(30f)).apply {
                marginStart = dp(6f)
                marginEnd = dp(6f)
            },
        )
        langRow.addView(targetLangBtn, LayoutParams(0, dp(30f), 1f))
        addView(
            langRow,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(5f)
            },
        )

        // Expandable horizontal language picker strip
        langPickerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        langPickerScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            setPadding(0, dp(2f), 0, dp(6f))
            addView(langPickerRow)
        }
        addView(langPickerScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Row 2: [<]  [ ✎ sourceText...  × ]
        val inputRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        backBtn = ImageView(context).apply {
            setImageDrawable(backIcon)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = AppI18n.t("txbar.close_cd", "結束翻譯")
            background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
            setOnClickListener { listener?.onCloseTranslate() }
        }
        sourceTextView = TextView(context).apply {
            hint = AppI18n.t("txbar.hint", "在此輸入原文（注音／英文／手寫／語音皆可即時離線翻譯）")
            setCompoundDrawables(penIcon, null, null, null)
            compoundDrawablePadding = dp(7f)
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.START
            setPadding(dp(10f), dp(6f), dp(6f), dp(6f))
        }
        clearBtn = ImageView(context).apply {
            setImageDrawable(clearIcon)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = AppI18n.t("txbar.clear_cd", "清除原文")
            visibility = View.GONE
            setOnClickListener { listener?.onClearSourceText() }
        }
        inputPill = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat() }
            addView(sourceTextView, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(clearBtn, LayoutParams(dp(32f), dp(32f)))
        }
        inputRow.addView(backBtn, LayoutParams(dp(34f), dp(36f)).apply { marginEnd = dp(6f) })
        inputRow.addView(inputPill, LayoutParams(0, dp(36f), 1f))
        addView(inputRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // Missing model banner with security assurance + 1-tap download jump
        missingMsgTv = TextView(context).apply {
            setCompoundDrawables(shieldIcon, null, null, null)
            compoundDrawablePadding = dp(6f)
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setLineSpacing(dp(1.5f).toFloat(), 1.0f)
        }
        missingActionBtn = TextView(context).apply {
            text = AppI18n.t("txbar.btn_download", "前往下載")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
            background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
            setOnClickListener { listener?.onGoDownloadModelsClick() }
        }
        missingBanner = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(dp(9f), dp(6f), dp(8f), dp(6f))
            background = GradientDrawable().apply { cornerRadius = dp(9f).toFloat() }
            addView(missingMsgTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) })
            addView(missingActionBtn, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
        addView(
            missingBanner,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6f)
            },
        )

        refreshLangLabels()
        applyTheme(palette)
    }

    fun setLanguages(src: String, dst: String) {
        sourceCode = src
        targetCode = dst
        refreshLangLabels()
        if (pickingSide != PickingSide.NONE) {
            rebuildLanguagePicker()
        }
    }

    fun setSourceDisplay(
        committed: String,
        composing: String,
        translating: Boolean = false,
        deletePreviewChars: Int = 0,
    ) {
        val full = committed + composing
        if (full.isEmpty()) {
            sourceTextView.text = ""
            clearBtn.visibility = View.GONE
        } else if (deletePreviewChars > 0 && committed.isNotEmpty()) {
            val delLen = deletePreviewChars.coerceAtMost(committed.length)
            val start = committed.length - delLen
            val end = committed.length
            val display = if (translating) "$full …" else full
            sourceTextView.text = SpannableString(display).apply {
                setSpan(StrikethroughSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(BackgroundColorSpan(0x44EF4444), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            clearBtn.visibility = View.VISIBLE
        } else {
            sourceTextView.text = if (translating) "$full …" else full
            clearBtn.visibility = View.VISIBLE
        }
    }

    private var lastMissingLangCodes: List<String> = emptyList()

    fun showMissingModels(missingLangCodes: List<String>) {
        lastMissingLangCodes = missingLangCodes
        if (missingLangCodes.isEmpty()) {
            missingBanner.visibility = View.GONE
            return
        }
        val sep = if (AppI18n.activeSlug == "zh-tw" || AppI18n.activeSlug == "zh-cn" || AppI18n.activeSlug == "ja") "、" else ", "
        val names = missingLangCodes.joinToString(sep) { TranslateLanguageCatalog.localizedShortName(it) }
        missingMsgTv.text = AppI18n.tf(
            "txbar.missing_msg",
            "尚未下載「{names}」離線語言包（約 30 MB/語種）。官方離線模型（已移除遙測），下載一次永久離線翻譯、對話絕不上傳。",
            "names" to names,
        )
        missingBanner.visibility = View.VISIBLE
    }

    fun refreshLocalizedTexts() {
        swapBtn.contentDescription = AppI18n.t("txbar.swap_cd", "互換語言")
        backBtn.contentDescription = AppI18n.t("txbar.close_cd", "結束翻譯")
        sourceTextView.hint = AppI18n.t("txbar.hint", "在此輸入原文（注音／英文／手寫／語音皆可即時離線翻譯）")
        clearBtn.contentDescription = AppI18n.t("txbar.clear_cd", "清除原文")
        missingActionBtn.text = AppI18n.t("txbar.btn_download", "前往下載")
        refreshLangLabels()
        if (lastMissingLangCodes.isNotEmpty() && missingBanner.visibility == View.VISIBLE) {
            showMissingModels(lastMissingLangCodes)
        }
        if (pickingSide != PickingSide.NONE) {
            rebuildLanguagePicker()
        }
    }

    fun showStatusError(message: String?) {
        if (message.isNullOrEmpty()) {
            missingBanner.visibility = View.GONE
        } else {
            missingMsgTv.text = message
            missingBanner.visibility = View.VISIBLE
        }
    }

    fun hideMissingBanner() {
        missingBanner.visibility = View.GONE
    }

    private fun togglePicker(side: PickingSide) {
        pickingSide = if (pickingSide == side) PickingSide.NONE else side
        if (pickingSide == PickingSide.NONE) {
            langPickerScroll.visibility = View.GONE
        } else {
            rebuildLanguagePicker()
            langPickerScroll.visibility = View.VISIBLE
        }
    }

    private fun rebuildLanguagePicker() {
        langPickerRow.removeAllViews()
        val currentSelected = if (pickingSide == PickingSide.SOURCE) sourceCode else targetCode
        for (lang in TranslateLanguageCatalog.SUPPORTED) {
            val isSelected = (lang.code == currentSelected)
            val pill = TextView(context).apply {
                text = TranslateLanguageCatalog.localizedShortName(lang.code)
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = if (isSelected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (isSelected) palette.accentText else palette.keyMainText)
                setPadding(dp(11f), dp(5f), dp(11f), dp(5f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(999f).toFloat()
                    setColor(if (isSelected) palette.accentBg else palette.keyBg)
                    if (!isSelected) setStroke(dp(1f), palette.appBorder)
                }
                setOnClickListener {
                    if (pickingSide == PickingSide.SOURCE) {
                        if (lang.code == targetCode) targetCode = sourceCode
                        sourceCode = lang.code
                    } else if (pickingSide == PickingSide.TARGET) {
                        if (lang.code == sourceCode) sourceCode = targetCode
                        targetCode = lang.code
                    }
                    pickingSide = PickingSide.NONE
                    langPickerScroll.visibility = View.GONE
                    refreshLangLabels()
                    listener?.onLanguagesChanged(sourceCode, targetCode)
                }
            }
            langPickerRow.addView(
                pill,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(6f)
                },
            )
        }
    }

    private fun refreshLangLabels() {
        sourceLangBtn.text = "${TranslateLanguageCatalog.localizedShortName(sourceCode)} ▾"
        targetLangBtn.text = "${TranslateLanguageCatalog.localizedShortName(targetCode)} ▾"
    }

    fun applyTheme(newPalette: ImeThemePalette) {
        palette = newPalette
        setBackgroundColor(newPalette.imeToolbarBg)

        sourceLangBtn.setTextColor(newPalette.keyMainText)
        (sourceLangBtn.background as? GradientDrawable)?.setColor(newPalette.fnKeyBg)

        targetLangBtn.setTextColor(newPalette.candPrimaryText)
        (targetLangBtn.background as? GradientDrawable)?.setColor(newPalette.candPrimaryBg)

        swapIcon.setIconColor(newPalette.accentBg)
        (swapBtn.background as? GradientDrawable)?.setColor(newPalette.fnKeyBg)

        backIcon.setIconColor(newPalette.keyMainText)
        (backBtn.background as? GradientDrawable)?.setColor(newPalette.fnKeyBg)

        penIcon.setIconColor(newPalette.keySubText)
        clearIcon.setIconColor(newPalette.keySubText)
        sourceTextView.setTextColor(newPalette.keyMainText)
        sourceTextView.setHintTextColor(newPalette.keySubText)
        (inputPill.background as? GradientDrawable)?.apply {
            setColor(newPalette.keyBg)
            setStroke(dp(1f), newPalette.appBorder)
        }

        shieldIcon.setIconColor(newPalette.warnText)
        missingMsgTv.setTextColor(newPalette.warnText)
        (missingBanner.background as? GradientDrawable)?.setColor(newPalette.warnBg)
        missingActionBtn.setTextColor(newPalette.accentText)
        (missingActionBtn.background as? GradientDrawable)?.setColor(newPalette.accentBg)

        if (pickingSide != PickingSide.NONE) {
            rebuildLanguagePicker()
        }
    }
}

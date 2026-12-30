package com.keyboardwander.ime

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.ThemeCatalog

/**
 * Ergonomic 2-row compact voice control pad (zero Emoji, full ImeThemePalette theming).
 */
class CompactVoiceStripView(context: Context) : LinearLayout(context) {

    interface Listener {
        fun onExpandKeyboardClick()
        fun onQuickLiteralClick(literal: String)
        fun onQuickSpaceClick()
        fun onQuickNewlineClick()
        fun onQuickBackspaceStep()
        fun onQuickEnterActionClick()
    }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private val strokePx = 1.85f * density
    private var palette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, isSystemDark = false)

    private val kbIcon: VectorIconDrawable
    private val nlIcon: VectorIconDrawable
    private val normalKeys = ArrayList<TextView>(6)
    private val fnKeys = ArrayList<TextView>(3)
    private val nlOrPauseBtn: TextView
    private val bsBtn: TextView
    private val kbBtn: TextView
    private val spaceBtn: TextView
    private val enterBtn: TextView
    private var enterIsNewlineMode = false

    private val handler = Handler(Looper.getMainLooper())
    private var bsHeld = false
    private val bsRepeater = object : Runnable {
        override fun run() {
            if (bsHeld) {
                listener?.onQuickBackspaceStep()
                handler.postDelayed(this, 65L)
            }
        }
    }

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    init {
        orientation = VERTICAL
        setPadding(dp(5f), dp(4f), dp(5f), dp(5f))
        visibility = View.GONE

        kbIcon = VectorIconDrawable(ImeIcon.KEYBOARD, dp(16f), palette.keyMainText, strokePx)
        nlIcon = VectorIconDrawable(ImeIcon.NEWLINE, dp(14f), palette.candPrimaryText, strokePx)

        val gap = dp(5f)
        val row1H = dp(40f)
        val row2H = dp(44f)

        val row1 = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val commaBtn = makeBtn("，", 18f) { listener?.onQuickLiteralClick("，") }
        val periodBtn = makeBtn("。", 18f) { listener?.onQuickLiteralClick("。") }
        val qBtn = makeBtn("？", 17f) { listener?.onQuickLiteralClick("？") }
        val exBtn = makeBtn("！", 17f) { listener?.onQuickLiteralClick("！") }
        normalKeys.addAll(listOf(commaBtn, periodBtn, qBtn, exBtn))

        nlOrPauseBtn = makeBtn(AppI18n.t("voice.compact.newline", "換行"), 14.5f) {
            if (enterIsNewlineMode) {
                listener?.onQuickLiteralClick("、")
            } else {
                listener?.onQuickNewlineClick()
            }
        }.apply {
            setCompoundDrawables(nlIcon, null, null, null)
            compoundDrawablePadding = dp(4f)
            setPadding(dp(6f), 0, dp(6f), 0)
        }

        bsBtn = makeBtn("⌫", 22f) {}.apply {
            setOnClickListener(null)
            setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        bsHeld = true
                        listener?.onQuickBackspaceStep()
                        handler.removeCallbacks(bsRepeater)
                        handler.postDelayed(bsRepeater, 340L)
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        bsHeld = false
                        handler.removeCallbacks(bsRepeater)
                        true
                    }
                    else -> true
                }
            }
        }
        fnKeys.add(bsBtn)

        row1.addView(commaBtn, LayoutParams(0, row1H, 1.0f).apply { marginEnd = gap })
        row1.addView(periodBtn, LayoutParams(0, row1H, 1.0f).apply { marginEnd = gap })
        row1.addView(qBtn, LayoutParams(0, row1H, 1.0f).apply { marginEnd = gap })
        row1.addView(exBtn, LayoutParams(0, row1H, 1.0f).apply { marginEnd = gap })
        row1.addView(nlOrPauseBtn, LayoutParams(0, row1H, 1.55f).apply { marginEnd = gap })
        row1.addView(bsBtn, LayoutParams(0, row1H, 1.85f))

        val row2 = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        kbBtn = makeBtn(AppI18n.t("voice.compact.keyboard", "鍵盤"), 14.5f) { listener?.onExpandKeyboardClick() }.apply {
            setCompoundDrawables(kbIcon, null, null, null)
            compoundDrawablePadding = dp(5f)
            setPadding(dp(8f), 0, dp(8f), 0)
        }
        fnKeys.add(kbBtn)
        spaceBtn = makeBtn(AppI18n.t("voice.compact.space", "空白鍵"), 14.5f) { listener?.onQuickSpaceClick() }
        normalKeys.add(spaceBtn)
        enterBtn = makeBtn(AppI18n.t("voice.compact.enter_search", "搜尋"), 16f) { listener?.onQuickEnterActionClick() }

        row2.addView(kbBtn, LayoutParams(0, row2H, 1.75f).apply { marginEnd = gap })
        row2.addView(spaceBtn, LayoutParams(0, row2H, 3.65f).apply { marginEnd = gap })
        row2.addView(enterBtn, LayoutParams(0, row2H, 2.0f))

        addView(row1, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(5f) })
        addView(row2, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        applyTheme(palette)
    }

    fun applyTheme(newPalette: ImeThemePalette) {
        palette = newPalette
        val radius = newPalette.keyCornerRadiusDp * density
        setBackgroundColor(newPalette.imeBg)
        for (btn in normalKeys) {
            btn.setTextColor(newPalette.keyMainText)
            (btn.background as? GradientDrawable)?.apply {
                setColor(newPalette.keyBg)
                cornerRadius = radius
            }
        }
        for (btn in fnKeys) {
            btn.setTextColor(newPalette.keyMainText)
            (btn.background as? GradientDrawable)?.apply {
                setColor(newPalette.fnKeyBg)
                cornerRadius = radius
            }
        }
        kbIcon.setIconColor(newPalette.keyMainText)
        nlIcon.setIconColor(newPalette.candPrimaryText)
        enterBtn.setTextColor(newPalette.accentText)
        (enterBtn.background as? GradientDrawable)?.apply {
            setColor(newPalette.accentBg)
            cornerRadius = radius
        }
        refreshNewlineButtonAppearance()
    }

    fun setEnterActionLabel(label: String, isNewline: Boolean) {
        enterIsNewlineMode = isNewline
        enterBtn.text = label
        refreshNewlineButtonAppearance()
    }

    private fun refreshNewlineButtonAppearance() {
        val radius = palette.keyCornerRadiusDp * density
        val nlBg = nlOrPauseBtn.background as? GradientDrawable
        if (enterIsNewlineMode) {
            nlOrPauseBtn.setCompoundDrawables(null, null, null, null)
            nlOrPauseBtn.text = "、"
            nlOrPauseBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            nlOrPauseBtn.setTextColor(palette.keyMainText)
            nlBg?.apply {
                setColor(palette.keyBg)
                cornerRadius = radius
            }
        } else {
            nlOrPauseBtn.setCompoundDrawables(nlIcon, null, null, null)
            nlOrPauseBtn.text = AppI18n.t("voice.compact.newline", "換行")
            nlOrPauseBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            nlOrPauseBtn.setTextColor(palette.candPrimaryText)
            nlBg?.apply {
                setColor(palette.candPrimaryBg)
                cornerRadius = radius
            }
        }
    }

    fun refreshLocalizedTexts() {
        kbBtn.text = AppI18n.t("voice.compact.keyboard", "鍵盤")
        spaceBtn.text = AppI18n.t("voice.compact.space", "空白鍵")
        refreshNewlineButtonAppearance()
    }

    private fun makeBtn(label: String, sp: Float, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            typeface = Typeface.DEFAULT_BOLD
            isSoundEffectsEnabled = false
            background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
            setOnClickListener { onClick() }
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != View.VISIBLE) {
            bsHeld = false
            handler.removeCallbacks(bsRepeater)
        }
    }

    override fun onDetachedFromWindow() {
        bsHeld = false
        handler.removeCallbacks(bsRepeater)
        super.onDetachedFromWindow()
    }
}

package com.keyboardwander.ime

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.ThemeCatalog

/**
 * Pure native side control rail shown beside the keyboard in One-Handed mode (zero Emoji).
 * Provides 3 clear vector actions:
 *  - Expand back to full width
 *  - Flip keyboard side (Left <-> Right)
 *  - Open live resize overlay
 */
class OneHandedSideRailView(context: Context) : LinearLayout(context) {

    interface Listener {
        fun onExpandFullWidth()
        fun onFlipSide()
        fun onOpenResize()
    }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private val strokePx = 1.85f * density
    private var palette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, false)

    private val expandIcon = VectorIconDrawable(ImeIcon.EXPAND_FULL, dp(19f), palette.keyMainText, strokePx)
    private val flipLeftIcon = VectorIconDrawable(ImeIcon.CHEVRON_LEFT, dp(20f), palette.keyMainText, strokePx)
    private val flipRightIcon = VectorIconDrawable(ImeIcon.CHEVRON_RIGHT, dp(20f), palette.keyMainText, strokePx)
    private val resizeIcon = VectorIconDrawable(ImeIcon.RESIZE, dp(19f), palette.keyMainText, strokePx)

    private val expandBtn: ImageView
    private val flipBtn: ImageView
    private val resizeBtn: ImageView

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(4f), dp(12f), dp(4f), dp(12f))

        expandBtn = makeCircleBtn(expandIcon, "展開為全寬鍵盤") { listener?.onExpandFullWidth() }
        flipBtn = makeCircleBtn(flipRightIcon, "切換單手左右側") { listener?.onFlipSide() }
        resizeBtn = makeCircleBtn(resizeIcon, "調整鍵盤尺寸與位置") { listener?.onOpenResize() }

        val btnSz = dp(42f)
        addView(expandBtn, LayoutParams(btnSz, btnSz).apply { bottomMargin = dp(18f) })
        addView(flipBtn, LayoutParams(btnSz, btnSz).apply { bottomMargin = dp(18f) })
        addView(resizeBtn, LayoutParams(btnSz, btnSz))
        applyTheme(palette)
    }

    private fun makeCircleBtn(
        icon: VectorIconDrawable,
        desc: String,
        onClick: () -> Unit,
    ): ImageView = ImageView(context).apply {
        setImageDrawable(icon)
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = desc
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
        }
        setOnClickListener { onClick() }
    }

    fun setDockedLeft(isLeft: Boolean) {
        flipBtn.setImageDrawable(if (isLeft) flipRightIcon else flipLeftIcon)
        flipBtn.contentDescription = if (isLeft) "移至右側（右手單手）" else "移至左側（左手單手）"
    }

    fun applyTheme(newPalette: ImeThemePalette) {
        palette = newPalette
        setBackgroundColor(newPalette.imeBg)
        val btnBg = newPalette.fnKeyBg
        val strokeColor = if (newPalette.isDark) Color.argb(60, 255, 255, 255) else Color.argb(28, 0, 0, 0)
        listOf(expandBtn, flipBtn, resizeBtn).forEach { btn ->
            (btn.background as? GradientDrawable)?.apply {
                setColor(btnBg)
                setStroke(dp(1f).coerceAtLeast(1), strokeColor)
            }
        }
        expandIcon.setIconColor(newPalette.keyMainText)
        flipLeftIcon.setIconColor(newPalette.keyMainText)
        flipRightIcon.setIconColor(newPalette.keyMainText)
        resizeIcon.setIconColor(newPalette.keyMainText)
    }
}

/**
 * Sleek bottom handle bar rendered inside the rounded Floating Keyboard card (zero Emoji).
 *  - Left: Collapse / hide keyboard
 *  - Center: Pill drag handle (free X/Y dragging with zero disk writes during MOVE)
 *  - Right: Snap / dock back to full-width bottom keyboard
 */
class FloatingDragHandleBarView(context: Context) : LinearLayout(context) {

    interface Listener {
        fun onHideKeyboard()
        fun onDockBottom()
        fun onDragDelta(dxPx: Float, dyPx: Float)
        fun onDragFinished()
    }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private val strokePx = 1.85f * density
    private var palette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, false)

    private val downIcon = VectorIconDrawable(ImeIcon.CHEVRON_DOWN, dp(18f), palette.keyMainText, strokePx)
    private val dockIcon = VectorIconDrawable(ImeIcon.DOCK_BOTTOM, dp(17f), palette.keyMainText, strokePx)

    private val hideBtn: ImageView
    private val handleTouchZone: FrameLayout
    private val handlePill: View
    private val dockBtn: ImageView

    private var lastRawX = 0f
    private var lastRawY = 0f
    private var dragging = false

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8f), dp(2f), dp(8f), dp(4f))

        hideBtn = ImageView(context).apply {
            setImageDrawable(downIcon)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = "收起鍵盤"
            setOnClickListener { listener?.onHideKeyboard() }
        }

        handlePill = View(context).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(999f).toFloat()
            }
        }
        handleTouchZone = FrameLayout(context).apply {
            contentDescription = "拖曳移動漂浮鍵盤位置"
            addView(
                handlePill,
                FrameLayout.LayoutParams(dp(56f), dp(4.5f), Gravity.CENTER),
            )
            setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        lastRawX = ev.rawX
                        lastRawY = ev.rawY
                        dragging = true
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (dragging) {
                            val dx = ev.rawX - lastRawX
                            val dy = ev.rawY - lastRawY
                            lastRawX = ev.rawX
                            lastRawY = ev.rawY
                            listener?.onDragDelta(dx, dy)
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (dragging) {
                            dragging = false
                            listener?.onDragFinished()
                            if (ev.actionMasked == MotionEvent.ACTION_UP) {
                                v.performClick()
                            }
                        }
                        true
                    }
                    else -> false
                }
            }
        }

        dockBtn = ImageView(context).apply {
            setImageDrawable(dockIcon)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = "結束漂浮模式並貼齊底部"
            setOnClickListener { listener?.onDockBottom() }
        }

        addView(hideBtn, LayoutParams(dp(38f), dp(30f)))
        addView(handleTouchZone, LayoutParams(0, dp(30f), 1f))
        addView(dockBtn, LayoutParams(dp(38f), dp(30f)))
        applyTheme(palette)
    }

    fun applyTheme(newPalette: ImeThemePalette) {
        palette = newPalette
        setBackgroundColor(newPalette.imeBg)
        downIcon.setIconColor(newPalette.keySubText)
        dockIcon.setIconColor(newPalette.accentBg)
        val pillColor = if (newPalette.isDark) Color.argb(120, 255, 255, 255) else Color.argb(85, 18, 32, 30)
        (handlePill.background as? GradientDrawable)?.setColor(pillColor)
    }
}

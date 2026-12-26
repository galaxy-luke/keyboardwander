package com.keyboardwander.ime

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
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
    private var resizeActive: Boolean = false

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
        resizeBtn = makeCircleBtn(resizeIcon, "調整單手鍵盤寬度與高度") { listener?.onOpenResize() }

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

    fun setResizeModeActive(active: Boolean) {
        if (resizeActive == active) return
        resizeActive = active
        applyTheme(palette)
    }

    fun applyTheme(newPalette: ImeThemePalette) {
        palette = newPalette
        setBackgroundColor(newPalette.imeBg)
        val btnBg = newPalette.fnKeyBg
        val strokeColor = if (newPalette.isDark) Color.argb(60, 255, 255, 255) else Color.argb(28, 0, 0, 0)
        listOf(expandBtn, flipBtn).forEach { btn ->
            (btn.background as? GradientDrawable)?.apply {
                setColor(btnBg)
                setStroke(dp(1f).coerceAtLeast(1), strokeColor)
            }
        }
        expandIcon.setIconColor(newPalette.keyMainText)
        flipLeftIcon.setIconColor(newPalette.keyMainText)
        flipRightIcon.setIconColor(newPalette.keyMainText)
        if (resizeActive) {
            (resizeBtn.background as? GradientDrawable)?.apply {
                setColor(Color.parseColor("#0F766E"))
                setStroke(dp(1.4f).coerceAtLeast(2), Color.parseColor("#5EEAD4"))
            }
            resizeIcon.setIconColor(Color.WHITE)
        } else {
            (resizeBtn.background as? GradientDrawable)?.apply {
                setColor(btnBg)
                setStroke(dp(1f).coerceAtLeast(1), strokeColor)
            }
            resizeIcon.setIconColor(newPalette.keyMainText)
        }
    }
}

/**
 * Gboard-style bottom handle bar rendered inside the rounded Floating Keyboard card (zero Emoji).
 *  - Left: Collapse / hide keyboard
 *  - Center: Prominent pill drag handle (drag freely X/Y; long-press toggles resize mode!)
 *  - Right: Resize (width/height scaling frame) + Dock back to full-width bottom keyboard
 */
class FloatingDragHandleBarView(context: Context) : LinearLayout(context) {

    interface Listener {
        fun onHideKeyboard()
        fun onToggleResize()
        fun onDockBottom()
        fun onDragDelta(dxPx: Float, dyPx: Float)
        fun onDragFinished()
    }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private val strokePx = 1.85f * density
    private var palette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, false)
    private var resizeActive: Boolean = false

    private val downIcon = VectorIconDrawable(ImeIcon.CHEVRON_DOWN, dp(19f), palette.keyMainText, strokePx)
    private val resizeIcon = VectorIconDrawable(ImeIcon.RESIZE, dp(16f), palette.keyMainText, strokePx)
    private val dockIcon = VectorIconDrawable(ImeIcon.DOCK_BOTTOM, dp(17f), palette.keyMainText, strokePx)

    private val hideBtn: ImageView
    private val handleTouchZone: FrameLayout
    private val handlePill: View
    private val resizeBtn: ImageView
    private val dockBtn: ImageView

    private var lastRawX = 0f
    private var lastRawY = 0f
    private var downRawX = 0f
    private var downRawY = 0f
    private var dragging = false
    private var longPressFired = false
    private val touchSlopPx = 8f * density
    private val longPressRunnable = Runnable {
        if (dragging && !longPressFired) {
            longPressFired = true
            dragging = false
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            listener?.onToggleResize()
        }
    }

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8f), dp(4f), dp(8f), dp(6f))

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
            contentDescription = "拖曳移動漂浮鍵盤位置，長按切換放大縮小"
            addView(
                handlePill,
                FrameLayout.LayoutParams(dp(68f), dp(5f), Gravity.CENTER),
            )
            setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = ev.rawX
                        downRawY = ev.rawY
                        lastRawX = ev.rawX
                        lastRawY = ev.rawY
                        dragging = true
                        longPressFired = false
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        v.removeCallbacks(longPressRunnable)
                        v.postDelayed(longPressRunnable, 360L)
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (dragging) {
                            val totalMove = kotlin.math.hypot(ev.rawX - downRawX, ev.rawY - downRawY)
                            if (totalMove > touchSlopPx) {
                                v.removeCallbacks(longPressRunnable)
                            }
                            val dx = ev.rawX - lastRawX
                            val dy = ev.rawY - lastRawY
                            lastRawX = ev.rawX
                            lastRawY = ev.rawY
                            listener?.onDragDelta(dx, dy)
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.removeCallbacks(longPressRunnable)
                        if (dragging) {
                            dragging = false
                            listener?.onDragFinished()
                            if (ev.actionMasked == MotionEvent.ACTION_UP && !longPressFired) {
                                v.performClick()
                            }
                        }
                        true
                    }
                    else -> false
                }
            }
        }

        resizeBtn = ImageView(context).apply {
            setImageDrawable(resizeIcon)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = "放大縮小漂浮鍵盤"
            background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
            setOnClickListener { listener?.onToggleResize() }
        }

        dockBtn = ImageView(context).apply {
            setImageDrawable(dockIcon)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = "結束漂浮模式並貼齊底部"
            setOnClickListener { listener?.onDockBottom() }
        }

        addView(hideBtn, LayoutParams(dp(36f), dp(34f)))
        addView(handleTouchZone, LayoutParams(0, dp(34f), 1f))
        addView(resizeBtn, LayoutParams(dp(34f), dp(32f)).apply { marginEnd = dp(4f) })
        addView(dockBtn, LayoutParams(dp(36f), dp(34f)))
        applyTheme(palette)
    }

    fun setResizeModeActive(active: Boolean) {
        resizeActive = active
        applyTheme(palette)
    }

    override fun onDetachedFromWindow() {
        handleTouchZone.removeCallbacks(longPressRunnable)
        super.onDetachedFromWindow()
    }

    fun applyTheme(newPalette: ImeThemePalette) {
        palette = newPalette
        setBackgroundColor(newPalette.imeBg)
        downIcon.setIconColor(newPalette.keySubText)
        dockIcon.setIconColor(Color.parseColor("#7C3AED"))
        if (resizeActive) {
            (resizeBtn.background as? GradientDrawable)?.apply {
                setColor(Color.parseColor("#7C3AED"))
                setStroke(dp(1.2f).coerceAtLeast(1), Color.parseColor("#DDD6FE"))
            }
            resizeIcon.setIconColor(Color.WHITE)
        } else {
            (resizeBtn.background as? GradientDrawable)?.apply {
                setColor(Color.TRANSPARENT)
                setStroke(0, Color.TRANSPARENT)
            }
            resizeIcon.setIconColor(newPalette.keySubText)
        }
        val pillColor = if (newPalette.isDark) Color.argb(148, 255, 255, 255) else Color.argb(110, 18, 32, 30)
        (handlePill.background as? GradientDrawable)?.setColor(pillColor)
    }
}

/**
 * Gboard-style in-place Floating Keyboard resize frame (width & height drag handles + quick -/+ buttons).
 * Pure native Views, zero Bitmap, zero extra permissions.
 */
class FloatingResizeOverlayView(context: Context) : FrameLayout(context) {

    interface Listener {
        fun onAdjustSize(widthDeltaPct: Int, heightDeltaPct: Int)
        fun onSizeDragDelta(edge: Edge, dxPx: Float, dyPx: Float)
        fun onSizeDragFinished()
        fun onDone()
    }

    enum class Edge { LEFT, RIGHT, TOP, BOTTOM }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private val readoutTv: TextView
    private val borderView: View
    private val panelView: LinearLayout
    private val doneBtn: TextView
    private val leftHandle: FrameLayout
    private val rightHandle: FrameLayout
    private val topHandle: FrameLayout
    private val bottomHandle: FrameLayout
    private val edgeGrips = ArrayList<View>(4)
    private var oneHandedStyle: Boolean = false

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    init {
        isClickable = true
        isFocusable = true
        setBackgroundColor(Color.argb(44, 15, 23, 42))

        borderView = View(context).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(18f).toFloat()
                setColor(Color.TRANSPARENT)
                setStroke(dp(2.5f).coerceAtLeast(3), Color.parseColor("#8B5CF6"))
            }
        }
        addView(borderView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        // Draggable edge bars (Left, Right, Top, Bottom)
        leftHandle = makeEdgeHandle(Edge.LEFT, vertical = true)
        rightHandle = makeEdgeHandle(Edge.RIGHT, vertical = true)
        topHandle = makeEdgeHandle(Edge.TOP, vertical = false)
        bottomHandle = makeEdgeHandle(Edge.BOTTOM, vertical = false)
        addView(leftHandle, LayoutParams(dp(24f), LayoutParams.MATCH_PARENT, Gravity.START))
        addView(rightHandle, LayoutParams(dp(24f), LayoutParams.MATCH_PARENT, Gravity.END))
        addView(topHandle, LayoutParams(LayoutParams.MATCH_PARENT, dp(24f), Gravity.TOP))
        addView(bottomHandle, LayoutParams(LayoutParams.MATCH_PARENT, dp(24f), Gravity.BOTTOM))

        // Centered control card with live readout + quick +/- width/height buttons + Done
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply {
                cornerRadius = dp(14f).toFloat()
                setColor(Color.parseColor("#EE1E1B4B"))
                setStroke(dp(1.2f).coerceAtLeast(1), Color.parseColor("#C4B5FD"))
            }
        }
        panelView = panel
        readoutTv = TextView(context).apply {
            text = "寬 78% · 高 100%"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        panel.addView(readoutTv)

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(8f), 0, dp(8f))
        }
        btnRow.addView(makeStepBtn("寬−") { listener?.onAdjustSize(-4, 0) })
        btnRow.addView(makeStepBtn("寬+") { listener?.onAdjustSize(+4, 0) })
        btnRow.addView(makeStepBtn("高−") { listener?.onAdjustSize(0, -5) })
        btnRow.addView(makeStepBtn("高+") { listener?.onAdjustSize(0, +5) })
        panel.addView(btnRow)

        doneBtn = TextView(context).apply {
            text = "完成調整"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#1E1B4B"))
            gravity = Gravity.CENTER
            setPadding(dp(20f), dp(6f), dp(20f), dp(6f))
            background = GradientDrawable().apply {
                cornerRadius = dp(999f).toFloat()
                setColor(Color.WHITE)
            }
            setOnClickListener { listener?.onDone() }
        }
        panel.addView(doneBtn)

        addView(
            panel,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER),
        )
    }

    private fun makeStepBtn(label: String, onClick: () -> Unit): TextView = TextView(context).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setPadding(dp(9f), dp(6f), dp(9f), dp(6f))
        background = GradientDrawable().apply {
            cornerRadius = dp(8f).toFloat()
            setColor(Color.argb(56, 255, 255, 255))
            setStroke(dp(1f).coerceAtLeast(1), Color.argb(120, 221, 214, 254))
        }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { marginStart = dp(3f); marginEnd = dp(3f) }
        setOnClickListener { onClick() }
    }

    private fun makeEdgeHandle(edge: Edge, vertical: Boolean): FrameLayout = FrameLayout(context).apply {
        val grip = View(context).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(999f).toFloat()
                setColor(Color.parseColor("#C4B5FD"))
            }
        }
        edgeGrips.add(grip)
        addView(
            grip,
            if (vertical) {
                LayoutParams(dp(4.5f), dp(36f), Gravity.CENTER)
            } else {
                LayoutParams(dp(36f), dp(4.5f), Gravity.CENTER)
            },
        )
        contentDescription = when (edge) {
            Edge.LEFT, Edge.RIGHT -> "拖曳調整漂浮鍵盤寬度"
            Edge.TOP, Edge.BOTTOM -> "拖曳調整漂浮鍵盤高度"
        }
        var lastRawX = 0f
        var lastRawY = 0f
        setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastRawX = ev.rawX
                    lastRawY = ev.rawY
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - lastRawX
                    val dy = ev.rawY - lastRawY
                    lastRawX = ev.rawX
                    lastRawY = ev.rawY
                    listener?.onSizeDragDelta(edge, dx, dy)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    listener?.onSizeDragFinished()
                    if (ev.actionMasked == MotionEvent.ACTION_UP) v.performClick()
                    true
                }
                else -> false
            }
        }
    }

    fun setModeStyle(isOneHanded: Boolean, dockLeft: Boolean = true) {
        oneHandedStyle = isOneHanded
        val strokeCol = if (isOneHanded) Color.parseColor("#14B8A6") else Color.parseColor("#8B5CF6")
        val panelBg = if (isOneHanded) Color.parseColor("#EE0F2E2C") else Color.parseColor("#EE1E1B4B")
        val accentLight = if (isOneHanded) Color.parseColor("#5EEAD4") else Color.parseColor("#C4B5FD")
        val doneFg = if (isOneHanded) Color.parseColor("#0F2E2C") else Color.parseColor("#1E1B4B")
        (borderView.background as? GradientDrawable)?.apply {
            cornerRadius = dp(if (isOneHanded) 6f else 18f).toFloat()
            setStroke(dp(2.5f).coerceAtLeast(3), strokeCol)
        }
        (panelView.background as? GradientDrawable)?.apply {
            setColor(panelBg)
            setStroke(dp(1.2f).coerceAtLeast(1), accentLight)
        }
        doneBtn.setTextColor(doneFg)
        edgeGrips.forEach { g ->
            (g.background as? GradientDrawable)?.setColor(accentLight)
        }
        if (isOneHanded) {
            leftHandle.visibility = if (dockLeft) View.GONE else View.VISIBLE
            rightHandle.visibility = if (dockLeft) View.VISIBLE else View.GONE
            topHandle.visibility = View.VISIBLE
            bottomHandle.visibility = View.GONE
        } else {
            leftHandle.visibility = View.VISIBLE
            rightHandle.visibility = View.VISIBLE
            topHandle.visibility = View.VISIBLE
            bottomHandle.visibility = View.VISIBLE
        }
    }

    fun updateReadout(widthPercent: Int, heightPercent: Int) {
        readoutTv.text = if (oneHandedStyle) {
            "單手寬 $widthPercent% · 高 $heightPercent%\n拖曳內側／上緣或按按鈕"
        } else {
            "漂浮寬 $widthPercent% · 高 $heightPercent%\n拖曳紫框或按按鈕"
        }
    }
}

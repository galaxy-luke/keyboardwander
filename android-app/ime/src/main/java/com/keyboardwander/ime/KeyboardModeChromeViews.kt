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
import com.keyboardwander.ipc.AppI18n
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
    private var dockedLeft: Boolean = true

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
        setPadding(dp(2f), dp(12f), dp(2f), dp(12f))

        expandBtn = makeCircleBtn(expandIcon, AppI18n.t("mode.onehand.expand_cd", "展開為全寬鍵盤")) { listener?.onExpandFullWidth() }
        flipBtn = makeCircleBtn(flipRightIcon, AppI18n.t("mode.onehand.flip_cd", "切換單手左右側")) { listener?.onFlipSide() }
        resizeBtn = makeCircleBtn(resizeIcon, AppI18n.t("mode.onehand.resize_cd", "調整單手鍵盤寬度與高度")) { listener?.onOpenResize() }

        val btnSz = dp(40f)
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
        dockedLeft = isLeft
        flipBtn.setImageDrawable(if (isLeft) flipRightIcon else flipLeftIcon)
        flipBtn.contentDescription = if (isLeft) {
            AppI18n.t("mode.onehand.move_right_cd", "移至右側（右手單手）")
        } else {
            AppI18n.t("mode.onehand.move_left_cd", "移至左側（左手單手）")
        }
    }

    fun refreshLocalizedTexts() {
        expandBtn.contentDescription = AppI18n.t("mode.onehand.expand_cd", "展開為全寬鍵盤")
        resizeBtn.contentDescription = AppI18n.t("mode.onehand.resize_cd", "調整單手鍵盤寬度與高度")
        setDockedLeft(dockedLeft)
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
            contentDescription = AppI18n.t("mode.float.hide_cd", "收起鍵盤")
            setOnClickListener { listener?.onHideKeyboard() }
        }

        handlePill = View(context).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(999f).toFloat()
            }
        }
        handleTouchZone = FrameLayout(context).apply {
            contentDescription = AppI18n.t("mode.float.drag_cd", "拖曳移動漂浮鍵盤位置，長按切換放大縮小")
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
            contentDescription = AppI18n.t("mode.float.resize_cd", "放大縮小漂浮鍵盤")
            background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
            setOnClickListener { listener?.onToggleResize() }
        }

        dockBtn = ImageView(context).apply {
            setImageDrawable(dockIcon)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = AppI18n.t("mode.float.dock_cd", "結束漂浮模式並貼齊底部")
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

    fun refreshLocalizedTexts() {
        hideBtn.contentDescription = AppI18n.t("mode.float.hide_cd", "收起鍵盤")
        handleTouchZone.contentDescription = AppI18n.t("mode.float.drag_cd", "拖曳移動漂浮鍵盤位置，長按切換放大縮小")
        resizeBtn.contentDescription = AppI18n.t("mode.float.resize_cd", "放大縮小漂浮鍵盤")
        dockBtn.contentDescription = AppI18n.t("mode.float.dock_cd", "結束漂浮模式並貼齊底部")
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
 * Drag-first in-place resize frame for One-Handed & Floating keyboard modes.
 * Features prominent draggable edge handles (≡ / ‖), live mode readout, independent [重設] / [完成調整],
 * and vivid RED limit feedback whenever width or height reaches its minimum/maximum bound.
 * Pure native Views, zero Bitmap, zero extra permissions.
 */
class FloatingResizeOverlayView(context: Context) : FrameLayout(context) {

    interface Listener {
        fun onSizeDragDelta(edge: Edge, dxPx: Float, dyPx: Float)
        fun onSizeDragFinished()
        fun onReset()
        fun onDone()
    }

    enum class Edge { LEFT, RIGHT, TOP, BOTTOM }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private val readoutTv: TextView
    private val hintTv: TextView
    private val borderView: View
    private val panelView: LinearLayout
    private val resetBtn: TextView
    private val doneBtn: TextView
    private val leftHandle: FrameLayout
    private val rightHandle: FrameLayout
    private val topHandle: FrameLayout
    private val bottomHandle: FrameLayout
    private val widthGrips = ArrayList<TextView>(2)
    private val heightGrips = ArrayList<TextView>(2)
    private var oneHandedStyle: Boolean = false
    private var lastWidthPct: Int = 80
    private var lastHeightPct: Int = 100
    private var lastWasAtLimit: Boolean = false

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    init {
        isClickable = true
        isFocusable = true
        isSoundEffectsEnabled = false
        setBackgroundColor(Color.argb(88, 15, 23, 42))

        borderView = View(context).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(18f).toFloat()
                setColor(Color.TRANSPARENT)
                setStroke(dp(3f).coerceAtLeast(3), Color.parseColor("#8B5CF6"))
            }
        }
        addView(borderView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        // Generous 36dp draggable edge strips with prominent visual handle pills (≡ / ‖)
        leftHandle = makeEdgeHandle(Edge.LEFT, vertical = true)
        rightHandle = makeEdgeHandle(Edge.RIGHT, vertical = true)
        topHandle = makeEdgeHandle(Edge.TOP, vertical = false)
        bottomHandle = makeEdgeHandle(Edge.BOTTOM, vertical = false)
        addView(leftHandle, LayoutParams(dp(36f), LayoutParams.MATCH_PARENT, Gravity.START))
        addView(rightHandle, LayoutParams(dp(36f), LayoutParams.MATCH_PARENT, Gravity.END))
        addView(topHandle, LayoutParams(LayoutParams.MATCH_PARENT, dp(36f), Gravity.TOP))
        addView(bottomHandle, LayoutParams(LayoutParams.MATCH_PARENT, dp(36f), Gravity.BOTTOM))

        // Compact centered control card: live readout + drag/limit hint + [重設] [完成調整].
        // Every child uses explicit WRAP_CONTENT width so LinearLayout never shrinks readoutTv or
        // actionRow down to hintTv's narrower width (which previously clipped height % and made doneBtn blank).
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            elevation = dp(4f).toFloat()
            background = GradientDrawable().apply {
                cornerRadius = dp(14f).toFloat()
                setColor(Color.parseColor("#EE1E1B4B"))
                setStroke(dp(1.2f).coerceAtLeast(1), Color.parseColor("#C4B5FD"))
            }
        }
        panelView = panel
        readoutTv = TextView(context).apply {
            text = AppI18n.tf(
                "mode.resize.readout",
                "{mode} · 寬 {w}% · 高 {h}%",
                "mode" to AppI18n.t("mode.float.title", "漂浮模式"),
                "w" to 78,
                "h" to 100,
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            maxLines = 1
            isSingleLine = true
            includeFontPadding = false
        }
        panel.addView(
            readoutTv,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        hintTv = TextView(context).apply {
            text = AppI18n.t("mode.resize.hint_edges", "拖曳邊緣把手調整寬度與高度")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(Color.parseColor("#E2E8F0"))
            gravity = Gravity.CENTER
            maxLines = 1
            isSingleLine = true
            setPadding(dp(8f), dp(3f), dp(8f), dp(3f))
            background = GradientDrawable().apply {
                cornerRadius = dp(999f).toFloat()
                setColor(Color.TRANSPARENT)
            }
        }
        panel.addView(
            hintTv,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(5f)
                bottomMargin = dp(8f)
            },
        )

        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        resetBtn = TextView(context).apply {
            text = AppI18n.t("common.reset", "重設")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            maxLines = 1
            isSingleLine = true
            includeFontPadding = false
            isSoundEffectsEnabled = false
            setPadding(dp(13f), dp(7f), dp(13f), dp(7f))
            background = GradientDrawable().apply {
                cornerRadius = dp(999f).toFloat()
                setColor(Color.argb(46, 255, 255, 255))
                setStroke(dp(1f).coerceAtLeast(1), Color.argb(120, 255, 255, 255))
            }
            setOnClickListener { listener?.onReset() }
        }
        doneBtn = TextView(context).apply {
            text = AppI18n.t("mode.resize.done", "完成調整")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#1E1B4B"))
            gravity = Gravity.CENTER
            maxLines = 1
            isSingleLine = true
            includeFontPadding = false
            isSoundEffectsEnabled = false
            setPadding(dp(15f), dp(7f), dp(15f), dp(7f))
            background = GradientDrawable().apply {
                cornerRadius = dp(999f).toFloat()
                setColor(Color.WHITE)
            }
            setOnClickListener { listener?.onDone() }
        }
        actionRow.addView(
            resetBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = dp(10f) },
        )
        actionRow.addView(
            doneBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        panel.addView(
            actionRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        addView(
            panel,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
                marginStart = dp(12f)
                marginEnd = dp(12f)
            },
        )
    }

    private fun makeEdgeHandle(edge: Edge, vertical: Boolean): FrameLayout = FrameLayout(context).apply {
        isSoundEffectsEnabled = false
        val grip = TextView(context).apply {
            text = if (vertical) "‖" else "≡"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (vertical) 14f else 17f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            includeFontPadding = false
            elevation = dp(4f).toFloat()
            background = GradientDrawable().apply {
                cornerRadius = dp(999f).toFloat()
                setColor(Color.parseColor("#8B5CF6"))
                setStroke(dp(1.5f).coerceAtLeast(2), Color.argb(235, 255, 255, 255))
            }
        }
        if (vertical) {
            widthGrips.add(grip)
        } else {
            heightGrips.add(grip)
        }
        val gripGravity = when (edge) {
            Edge.LEFT -> Gravity.START or Gravity.CENTER_VERTICAL
            Edge.RIGHT -> Gravity.END or Gravity.CENTER_VERTICAL
            Edge.TOP -> Gravity.TOP or Gravity.CENTER_HORIZONTAL
            Edge.BOTTOM -> Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        }
        val gripLp = if (vertical) {
            LayoutParams(dp(19f), dp(54f), gripGravity).apply {
                if (edge == Edge.LEFT) marginStart = dp(2f) else marginEnd = dp(2f)
            }
        } else {
            LayoutParams(dp(56f), dp(19f), gripGravity).apply {
                if (edge == Edge.TOP) topMargin = dp(1f) else bottomMargin = dp(2f)
            }
        }
        addView(grip, gripLp)
        contentDescription = when (edge) {
            Edge.LEFT, Edge.RIGHT -> AppI18n.t("mode.resize.width_handle_cd", "拖曳調整鍵盤寬度")
            Edge.TOP, Edge.BOTTOM -> AppI18n.t("mode.resize.height_handle_cd", "拖曳調整鍵盤高度")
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
        applyVisualState(lastWidthPct, lastHeightPct, triggerHapticOnNewLimit = false)
    }

    fun updateReadout(widthPercent: Int, heightPercent: Int, triggerHapticOnNewLimit: Boolean = true) {
        lastWidthPct = widthPercent
        lastHeightPct = heightPercent
        applyVisualState(widthPercent, heightPercent, triggerHapticOnNewLimit = triggerHapticOnNewLimit)
    }

    fun refreshLocalizedTexts() {
        resetBtn.text = AppI18n.t("common.reset", "重設")
        doneBtn.text = AppI18n.t("mode.resize.done", "完成調整")
        leftHandle.contentDescription = AppI18n.t("mode.resize.width_handle_cd", "拖曳調整鍵盤寬度")
        rightHandle.contentDescription = AppI18n.t("mode.resize.width_handle_cd", "拖曳調整鍵盤寬度")
        topHandle.contentDescription = AppI18n.t("mode.resize.height_handle_cd", "拖曳調整鍵盤高度")
        bottomHandle.contentDescription = AppI18n.t("mode.resize.height_handle_cd", "拖曳調整鍵盤高度")
        applyVisualState(lastWidthPct, lastHeightPct, triggerHapticOnNewLimit = false)
    }

    private fun applyVisualState(widthPercent: Int, heightPercent: Int, triggerHapticOnNewLimit: Boolean) {
        val limit = KeyboardLayoutModeMath.computeResizeLimitState(
            isOneHanded = oneHandedStyle,
            widthPercent = widthPercent,
            heightPercent = heightPercent,
        )
        if (triggerHapticOnNewLimit && limit.anyAtLimit && !lastWasAtLimit) {
            performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
        }
        lastWasAtLimit = limit.anyAtLimit

        val baseAccent = if (oneHandedStyle) Color.parseColor("#0D9488") else Color.parseColor("#7C3AED")
        val accentLight = if (oneHandedStyle) Color.parseColor("#5EEAD4") else Color.parseColor("#C4B5FD")
        val panelBg = if (oneHandedStyle) Color.parseColor("#EE0F2E2C") else Color.parseColor("#EE1E1B4B")
        val doneFg = if (oneHandedStyle) Color.parseColor("#0F2E2C") else Color.parseColor("#1E1B4B")
        val limitRed = Color.parseColor("#EF4444")
        val limitRedBorder = Color.parseColor("#FCA5A5")

        val borderCol = if (limit.anyAtLimit) limitRed else baseAccent
        (borderView.background as? GradientDrawable)?.apply {
            cornerRadius = dp(if (oneHandedStyle) 6f else 18f).toFloat()
            setStroke(dp(3f).coerceAtLeast(3), borderCol)
        }
        (panelView.background as? GradientDrawable)?.apply {
            setColor(panelBg)
            setStroke(dp(1.2f).coerceAtLeast(1), if (limit.anyAtLimit) limitRedBorder else accentLight)
        }
        doneBtn.setTextColor(doneFg)

        val widthGripCol = if (limit.widthAtLimit) limitRed else baseAccent
        widthGrips.forEach { g ->
            (g.background as? GradientDrawable)?.setColor(widthGripCol)
        }
        val heightGripCol = if (limit.heightAtLimit) limitRed else baseAccent
        heightGrips.forEach { g ->
            (g.background as? GradientDrawable)?.setColor(heightGripCol)
        }

        val modeTitle = if (oneHandedStyle) {
            AppI18n.t("mode.onehand.title", "單手模式")
        } else {
            AppI18n.t("mode.float.title", "漂浮模式")
        }
        readoutTv.text = AppI18n.tf(
            "mode.resize.readout",
            "{mode} · 寬 {w}% · 高 {h}%",
            "mode" to modeTitle,
            "w" to widthPercent,
            "h" to heightPercent,
        )

        val limitMsg = limit.limitHintLabel()
        if (limitMsg != null) {
            hintTv.text = "● $limitMsg"
            hintTv.setTextColor(Color.WHITE)
            hintTv.typeface = Typeface.DEFAULT_BOLD
            (hintTv.background as? GradientDrawable)?.setColor(limitRed)
        } else {
            hintTv.text = if (oneHandedStyle) {
                AppI18n.t("mode.resize.hint_onehand", "拖曳內側或上緣把手調整寬高")
            } else {
                AppI18n.t("mode.resize.hint_float", "拖曳四邊把手調整寬高")
            }
            hintTv.setTextColor(Color.parseColor("#E2E8F0"))
            hintTv.typeface = Typeface.DEFAULT
            (hintTv.background as? GradientDrawable)?.setColor(Color.TRANSPARENT)
        }
        panelView.requestLayout()
    }
}

package com.keyboardwander.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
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
 * SwiftKey-grade live interactive on-keyboard resize overlay rendered directly over the real
 * keyboard in ANY app (LINE, Chrome, Google Search, or Settings sandbox):
 *  - TOP handle (≡): drag up/down to resize keyboard height (75%..140%) in real time
 *  - BOTTOM handle (≡): drag up/down to adjust bottom lift spacing (0..160dp) in real time
 *  - LEFT / RIGHT handles (||): drag inward/outward to narrow or one-hand align keyboard (0..90dp)
 *  - CENTER circular 4-way move button (✣): drag vertically to lift/lower the ENTIRE keyboard block,
 *    or horizontally to slide a narrowed keyboard left/right!
 *  - Floating [重設] & [確定] action pills.
 */
class KeyboardResizeOverlayView(context: Context) : FrameLayout(context) {

    interface Listener {
        fun onLiveResizeChanged(
            heightPercent: Int,
            bottomOffsetDp: Int,
            sideMarginLeftDp: Int,
            sideMarginRightDp: Int,
        )
        fun onResizeReset()
        fun onResizeConfirm(
            heightPercent: Int,
            bottomOffsetDp: Int,
            sideMarginLeftDp: Int,
            sideMarginRightDp: Int,
        )
    }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private val strokePx = 2.0f * density
    private var palette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, false)

    private var currentHeightPct: Int = 100
    private var currentBottomOffsetDp: Int = 46
    private var currentLeftDp: Int = 0
    private var currentRightDp: Int = 0

    private val frameOverlay: ResizeFrameCanvas
    private val topHandle: TextView
    private val bottomHandle: TextView
    private val leftHandle: TextView
    private val rightHandle: TextView
    private val centerMoveBtn: ImageView
    private val moveIcon: VectorIconDrawable
    private val readoutPill: TextView
    private val resetBtn: TextView
    private val confirmBtn: TextView

    private var dragStartRawX = 0f
    private var dragStartRawY = 0f
    private var dragStartHeightPct = 100
    private var dragStartBottomDp = 46
    private var dragStartLeftDp = 0
    private var dragStartRightDp = 0

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    init {
        visibility = View.GONE
        isClickable = true
        isFocusable = true

        frameOverlay = ResizeFrameCanvas(context)
        addView(
            frameOverlay,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )

        // TOP handle (≡): resize keyboard height vertically
        topHandle = TextView(context).apply {
            text = "≡"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
            background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
            setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        dragStartRawY = ev.rawY
                        dragStartHeightPct = currentHeightPct
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val deltaDp = (dragStartRawY - ev.rawY) / density
                        val nextPct = (dragStartHeightPct + (deltaDp / 2.0f).toInt()).coerceIn(75, 140)
                        if (nextPct != currentHeightPct) {
                            currentHeightPct = nextPct
                            emitLiveChange()
                        }
                        true
                    }
                    else -> true
                }
            }
        }
        addView(
            topHandle,
            LayoutParams(dp(50f), dp(26f), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = dp(2f)
            },
        )

        // Live compact readout badge just below top handle
        readoutPill = TextView(context).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(3f), dp(10f), dp(3f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
        }
        addView(
            readoutPill,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = dp(32f)
            },
        )

        // LEFT edge handle (||): narrow from left edge
        leftHandle = TextView(context).apply {
            text = "‖"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
            background = GradientDrawable().apply { cornerRadius = dp(6f).toFloat() }
            setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        dragStartRawX = ev.rawX
                        dragStartLeftDp = currentLeftDp
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val deltaDp = ((ev.rawX - dragStartRawX) / density).toInt()
                        val maxLeft = (90 - currentRightDp).coerceAtLeast(0)
                        val nextLeft = (dragStartLeftDp + deltaDp).coerceIn(0, maxLeft)
                        if (nextLeft != currentLeftDp) {
                            currentLeftDp = nextLeft
                            emitLiveChange()
                        }
                        true
                    }
                    else -> true
                }
            }
        }
        addView(
            leftHandle,
            LayoutParams(dp(20f), dp(46f), Gravity.START or Gravity.CENTER_VERTICAL).apply {
                marginStart = dp(1f)
            },
        )

        // RIGHT edge handle (||): narrow from right edge
        rightHandle = TextView(context).apply {
            text = "‖"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
            background = GradientDrawable().apply { cornerRadius = dp(6f).toFloat() }
            setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        dragStartRawX = ev.rawX
                        dragStartRightDp = currentRightDp
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val deltaDp = ((dragStartRawX - ev.rawX) / density).toInt()
                        val maxRight = (90 - currentLeftDp).coerceAtLeast(0)
                        val nextRight = (dragStartRightDp + deltaDp).coerceIn(0, maxRight)
                        if (nextRight != currentRightDp) {
                            currentRightDp = nextRight
                            emitLiveChange()
                        }
                        true
                    }
                    else -> true
                }
            }
        }
        addView(
            rightHandle,
            LayoutParams(dp(20f), dp(46f), Gravity.END or Gravity.CENTER_VERTICAL).apply {
                marginEnd = dp(1f)
            },
        )

        // CENTER circular 4-way move handle (SwiftKey style): drag vertically to lift/lower whole keyboard block,
        // or horizontally to shift a narrowed keyboard left/right!
        moveIcon = VectorIconDrawable(ImeIcon.MOVE_ARROWS, dp(24f), Color.WHITE, strokePx)
        centerMoveBtn = ImageView(context).apply {
            setImageDrawable(moveIcon)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = "拖拉移動整塊鍵盤"
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL }
            setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        dragStartRawX = ev.rawX
                        dragStartRawY = ev.rawY
                        dragStartBottomDp = currentBottomOffsetDp
                        dragStartLeftDp = currentLeftDp
                        dragStartRightDp = currentRightDp
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val deltaYDp = ((dragStartRawY - ev.rawY) / density).toInt()
                        val deltaXDp = ((ev.rawX - dragStartRawX) / density).toInt()
                        val nextBottom = (dragStartBottomDp + deltaYDp).coerceIn(0, 160)
                        val totalSide = dragStartLeftDp + dragStartRightDp
                        var nextLeft = currentLeftDp
                        var nextRight = currentRightDp
                        if (totalSide > 0) {
                            nextLeft = (dragStartLeftDp + deltaXDp).coerceIn(0, totalSide)
                            nextRight = totalSide - nextLeft
                        }
                        if (nextBottom != currentBottomOffsetDp || nextLeft != currentLeftDp || nextRight != currentRightDp) {
                            currentBottomOffsetDp = nextBottom
                            currentLeftDp = nextLeft
                            currentRightDp = nextRight
                            emitLiveChange()
                        }
                        true
                    }
                    else -> true
                }
            }
        }
        addView(
            centerMoveBtn,
            LayoutParams(dp(48f), dp(48f), Gravity.CENTER),
        )

        // Floating [重設] & [確定] action buttons near bottom (exact SwiftKey placement)
        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        resetBtn = TextView(context).apply {
            text = "重設"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(24f), dp(8f), dp(24f), dp(8f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            setOnClickListener {
                currentHeightPct = 100
                currentBottomOffsetDp = 46
                currentLeftDp = 0
                currentRightDp = 0
                updateReadout()
                listener?.onResizeReset()
            }
        }
        confirmBtn = TextView(context).apply {
            text = "確定"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(26f), dp(8f), dp(26f), dp(8f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            setOnClickListener {
                listener?.onResizeConfirm(currentHeightPct, currentBottomOffsetDp, currentLeftDp, currentRightDp)
            }
        }
        actionRow.addView(resetBtn, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(18f)
        })
        actionRow.addView(confirmBtn, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(
            actionRow,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(34f)
            },
        )

        // BOTTOM handle (≡): lift or lower bottom spacing
        bottomHandle = TextView(context).apply {
            text = "≡"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
            background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
            setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        dragStartRawY = ev.rawY
                        dragStartBottomDp = currentBottomOffsetDp
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val deltaDp = ((dragStartRawY - ev.rawY) / density).toInt()
                        val nextOff = (dragStartBottomDp + deltaDp).coerceIn(0, 160)
                        if (nextOff != currentBottomOffsetDp) {
                            currentBottomOffsetDp = nextOff
                            emitLiveChange()
                        }
                        true
                    }
                    else -> true
                }
            }
        }
        addView(
            bottomHandle,
            LayoutParams(dp(50f), dp(24f), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(2f)
            },
        )

        applyTheme(palette)
        updateReadout()
    }

    fun startSession(heightPct: Int, bottomOffsetDp: Int, leftDp: Int, rightDp: Int) {
        currentHeightPct = heightPct.coerceIn(75, 140)
        currentBottomOffsetDp = bottomOffsetDp.coerceIn(0, 160)
        currentLeftDp = leftDp.coerceIn(0, 90)
        currentRightDp = rightDp.coerceIn(0, 90)
        updateReadout()
    }

    private fun emitLiveChange() {
        updateReadout()
        listener?.onLiveResizeChanged(currentHeightPct, currentBottomOffsetDp, currentLeftDp, currentRightDp)
    }

    private fun updateReadout() {
        val sideTxt = if (currentLeftDp > 0 || currentRightDp > 0) " · 內縮 ${currentLeftDp}/${currentRightDp}dp" else ""
        readoutPill.text = "高度 ${currentHeightPct}% · 抬高 ${currentBottomOffsetDp}dp$sideTxt"
    }

    fun applyTheme(newPalette: ImeThemePalette) {
        palette = newPalette
        frameOverlay.applyTheme(newPalette)

        // Always use fixed vivid bright red for unmistakable resize frame & drag handle visibility across ALL themes
        val handleBg = 0xFFFF3B30.toInt()
        val handleFg = Color.WHITE
        (topHandle.background as? GradientDrawable)?.setColor(handleBg)
        topHandle.setTextColor(handleFg)

        (bottomHandle.background as? GradientDrawable)?.setColor(handleBg)
        bottomHandle.setTextColor(handleFg)

        (leftHandle.background as? GradientDrawable)?.setColor(handleBg)
        leftHandle.setTextColor(handleFg)

        (rightHandle.background as? GradientDrawable)?.setColor(handleBg)
        rightHandle.setTextColor(handleFg)

        (centerMoveBtn.background as? GradientDrawable)?.setColor(handleBg)
        moveIcon.setIconColor(handleFg)

        (readoutPill.background as? GradientDrawable)?.apply {
            setColor(newPalette.imeCandidateBg)
            setStroke(dp(1.5f), handleBg)
        }
        readoutPill.setTextColor(newPalette.keyMainText)

        (resetBtn.background as? GradientDrawable)?.apply {
            setColor(Color.WHITE)
            setStroke(dp(1f), newPalette.appBorder)
        }
        resetBtn.setTextColor(0xFF111827.toInt())

        (confirmBtn.background as? GradientDrawable)?.setColor(Color.WHITE)
        confirmBtn.setTextColor(0xFF111827.toInt())
    }

    private class ResizeFrameCanvas(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val scrimPaint = Paint().apply { color = Color.argb(115, 0, 0, 0) }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3.0f * density
            color = 0xFFFF3B30.toInt()
        }
        private val rect = RectF()

        fun applyTheme(p: ImeThemePalette) {
            scrimPaint.color = if (p.isDark) Color.argb(120, 0, 0, 0) else Color.argb(90, 12, 22, 20)
            borderPaint.color = 0xFFFF3B30.toInt()
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)
            val inset = 2f * density
            rect.set(inset, inset, width - inset, height - inset)
            canvas.drawRoundRect(rect, 6f * density, 6f * density, borderPaint)
        }
    }
}

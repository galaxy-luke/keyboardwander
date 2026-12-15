package com.fongkey.ime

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
import android.widget.LinearLayout
import android.widget.TextView
import com.fongkey.ipc.ImeThemePalette
import com.fongkey.ipc.ThemeCatalog

/**
 * SwiftKey-inspired interactive on-keyboard height & bottom-lift resize overlay.
 * Pure native Android View (zero Compose, zero external deps):
 *  - Drag TOP handle vertically to adjust keyboard heightPercent (80%..130%) in real time
 *  - Drag BOTTOM handle vertically to adjust bottomOffsetDp (0..80dp) in real time
 *  - Tap [重設] to restore defaults (100% / 46dp) or [確定] to persist atomically
 */
class KeyboardResizeOverlayView(context: Context) : FrameLayout(context) {

    interface Listener {
        fun onLiveResizeChanged(heightPercent: Int, bottomOffsetDp: Int)
        fun onResizeReset()
        fun onResizeConfirm(heightPercent: Int, bottomOffsetDp: Int)
    }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private var palette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, false)

    private var currentHeightPct: Int = 100
    private var currentBottomOffsetDp: Int = 46

    private val frameOverlay: ResizeFrameCanvas
    private val topHandle: TextView
    private val centerMoveHandle: TextView
    private val bottomHandle: TextView
    private val readoutPill: TextView
    private val resetBtn: TextView
    private val confirmBtn: TextView

    private var dragStartRawY = 0f
    private var dragStartHeightPct = 100
    private var dragStartBottomDp = 46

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

        topHandle = TextView(context).apply {
            text = "≡ 上下拖拉調高度"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14f), dp(5f), dp(14f), dp(5f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        dragStartRawY = ev.rawY
                        dragStartHeightPct = currentHeightPct
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val deltaDp = (dragStartRawY - ev.rawY) / density
                        val nextPct = (dragStartHeightPct + (deltaDp / 2.2f).toInt()).coerceIn(80, 130)
                        if (nextPct != currentHeightPct) {
                            currentHeightPct = nextPct
                            updateReadout()
                            listener?.onLiveResizeChanged(currentHeightPct, currentBottomOffsetDp)
                        }
                        true
                    }
                    else -> true
                }
            }
        }
        addView(
            topHandle,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = dp(4f)
            },
        )

        readoutPill = TextView(context).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12f), dp(5f), dp(12f), dp(5f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
        }
        addView(
            readoutPill,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = dp(38f)
            },
        )

        // SwiftKey-style center circular drag handle: drags the ENTIRE keyboard block up/down!
        centerMoveHandle = TextView(context).apply {
            text = "↕ 移動整塊"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14f), dp(8f), dp(14f), dp(8f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        dragStartRawY = ev.rawY
                        dragStartBottomDp = currentBottomOffsetDp
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val deltaDp = (dragStartRawY - ev.rawY) / density
                        val nextOff = (dragStartBottomDp + deltaDp.toInt()).coerceIn(0, 80)
                        if (nextOff != currentBottomOffsetDp) {
                            currentBottomOffsetDp = nextOff
                            updateReadout()
                            listener?.onLiveResizeChanged(currentHeightPct, currentBottomOffsetDp)
                        }
                        true
                    }
                    else -> true
                }
            }
        }
        addView(
            centerMoveHandle,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER),
        )

        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        resetBtn = TextView(context).apply {
            text = "重設"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(22f), dp(8f), dp(22f), dp(8f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            setOnClickListener {
                currentHeightPct = 100
                currentBottomOffsetDp = 46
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
                listener?.onResizeConfirm(currentHeightPct, currentBottomOffsetDp)
            }
        }
        actionRow.addView(resetBtn, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(14f)
        })
        actionRow.addView(confirmBtn, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(
            actionRow,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(38f)
            },
        )

        bottomHandle = TextView(context).apply {
            text = "═ 拖拉調底部抬高"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12f), dp(4f), dp(12f), dp(4f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        dragStartRawY = ev.rawY
                        dragStartBottomDp = currentBottomOffsetDp
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val deltaDp = (dragStartRawY - ev.rawY) / density
                        val nextOff = (dragStartBottomDp + deltaDp.toInt()).coerceIn(0, 80)
                        if (nextOff != currentBottomOffsetDp) {
                            currentBottomOffsetDp = nextOff
                            updateReadout()
                            listener?.onLiveResizeChanged(currentHeightPct, currentBottomOffsetDp)
                        }
                        true
                    }
                    else -> true
                }
            }
        }
        addView(
            bottomHandle,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(4f)
            },
        )

        applyTheme(palette)
        updateReadout()
    }

    fun startSession(heightPct: Int, bottomOffsetDp: Int) {
        currentHeightPct = heightPct.coerceIn(80, 130)
        currentBottomOffsetDp = bottomOffsetDp.coerceIn(0, 80)
        updateReadout()
    }

    private fun updateReadout() {
        readoutPill.text = "鍵盤高度 ${currentHeightPct}%  ·  底部抬高 ${currentBottomOffsetDp}dp"
    }

    fun applyTheme(newPalette: ImeThemePalette) {
        palette = newPalette
        frameOverlay.applyTheme(newPalette)

        (topHandle.background as? GradientDrawable)?.setColor(newPalette.accentBg)
        topHandle.setTextColor(newPalette.accentText)

        (centerMoveHandle.background as? GradientDrawable)?.setColor(newPalette.accentBg)
        centerMoveHandle.setTextColor(newPalette.accentText)

        (bottomHandle.background as? GradientDrawable)?.setColor(newPalette.fnKeyBg)
        bottomHandle.setTextColor(newPalette.keyMainText)

        (readoutPill.background as? GradientDrawable)?.apply {
            setColor(newPalette.imeCandidateBg)
            setStroke(dp(1.2f), newPalette.accentBg)
        }
        readoutPill.setTextColor(newPalette.keyMainText)

        (resetBtn.background as? GradientDrawable)?.apply {
            setColor(newPalette.imeCandidateBg)
            setStroke(dp(1.2f), newPalette.appBorder)
        }
        resetBtn.setTextColor(newPalette.keyMainText)

        (confirmBtn.background as? GradientDrawable)?.setColor(newPalette.accentBg)
        confirmBtn.setTextColor(newPalette.accentText)
    }

    private class ResizeFrameCanvas(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val scrimPaint = Paint().apply { color = Color.argb(128, 12, 18, 22) }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.6f * density
        }
        private val rect = RectF()

        fun applyTheme(p: ImeThemePalette) {
            scrimPaint.color = if (p.isDark) Color.argb(145, 0, 0, 0) else Color.argb(110, 16, 28, 26)
            borderPaint.color = p.accentBg
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)
            val inset = 2f * density
            rect.set(inset, inset, width - inset, height - inset)
            canvas.drawRoundRect(rect, 8f * density, 8f * density, borderPaint)
        }
    }
}

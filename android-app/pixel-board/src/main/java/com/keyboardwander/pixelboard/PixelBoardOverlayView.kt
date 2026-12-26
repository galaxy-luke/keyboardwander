package com.keyboardwander.pixelboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.util.TypedValue
import android.view.View

/**
 * Zero-allocation-in-onDraw Casio LCD / Yijing monochrome dot-matrix renderer.
 * Designed to sit inside the keyboard's existing 38dp transparent floating overlay bar.
 */
class PixelBoardOverlayView(context: Context) : View(context) {

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val onPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val colorPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val offPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val badgeRect = RectF()
    private val dotRect = RectF()

    private val density: Float = context.resources.displayMetrics.density
    private val badgePaddingX: Float = 9f * density
    private val badgePaddingY: Float = 3.5f * density
    private val cornerRadiusPx: Float = 8f * density

    private var activeItem: PixelItem? = null
    private var startedAtMs: Long = 0L
    private var isDismissing: Boolean = false
    var onVisibilityChanged: ((Boolean) -> Unit)? = null

    private val tickRunnable = object : Runnable {
        override fun run() {
            val item = activeItem ?: return
            val elapsed = SystemClock.uptimeMillis() - startedAtMs
            if (elapsed >= item.durationMs) {
                dismiss(immediate = false)
                return
            }
            invalidate()
            val frameStepMs = (1000L / item.fps.coerceAtLeast(1)).coerceIn(80L, 1000L)
            postDelayed(this, frameStepMs)
        }
    }

    init {
        visibility = INVISIBLE
        alpha = 0f
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        applyColors(
            bgColor = Color.parseColor("#C5D3B7"),
            onColor = Color.parseColor("#19241A"),
            offColor = Color.argb(30, 25, 36, 26),
            borderColor = Color.argb(90, 25, 36, 26),
        )
    }

    fun applyColors(bgColor: Int, onColor: Int, offColor: Int, borderColor: Int) {
        bgPaint.color = bgColor
        onPaint.color = onColor
        offPaint.color = offColor
        borderPaint.color = borderColor
        borderPaint.strokeWidth = 1f * density
        invalidate()
    }

    fun play(item: PixelItem) {
        removeCallbacks(tickRunnable)
        animate().cancel()
        val wasVisible = visibility == VISIBLE
        activeItem = item
        startedAtMs = SystemClock.uptimeMillis()
        isDismissing = false
        visibility = VISIBLE
        requestLayout()
        invalidate()
        if (!wasVisible) onVisibilityChanged?.invoke(true)
        animate().alpha(1f).setDuration(110L).start()
        val frameStepMs = (1000L / item.fps.coerceAtLeast(1)).coerceIn(80L, 1000L)
        postDelayed(tickRunnable, frameStepMs)
    }

    fun dismiss(immediate: Boolean = false) {
        removeCallbacks(tickRunnable)
        if (activeItem == null && visibility != VISIBLE) return
        if (immediate) {
            animate().cancel()
            val wasVisible = visibility == VISIBLE
            activeItem = null
            isDismissing = false
            alpha = 0f
            visibility = INVISIBLE
            if (wasVisible) onVisibilityChanged?.invoke(false)
            return
        }
        if (isDismissing) return
        isDismissing = true
        animate()
            .alpha(0f)
            .setDuration(190L)
            .withEndAction {
                if (isDismissing) {
                    activeItem = null
                    isDismissing = false
                    visibility = INVISIBLE
                    onVisibilityChanged?.invoke(false)
                }
            }
            .start()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val item = activeItem
        val targetH = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            34f,
            resources.displayMetrics,
        ).toInt()
        if (item == null) {
            setMeasuredDimension(0, targetH)
            return
        }
        val innerH = (targetH - badgePaddingY * 2f).coerceAtLeast(8f)
        val cell = innerH / item.rows.coerceAtLeast(1)
        val drawW = (cell * item.cols + badgePaddingX * 2f).toInt().coerceAtLeast(targetH)
        setMeasuredDimension(resolveSize(drawW, widthMeasureSpec), resolveSize(targetH, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val item = activeItem ?: return
        if (item.frames.isEmpty()) return

        val elapsed = (SystemClock.uptimeMillis() - startedAtMs).coerceAtLeast(0L)
        val frameFloat = elapsed * item.fps / 1000L
        val frameIndex = if (item.loop) {
            (frameFloat % item.frames.size).toInt()
        } else {
            frameFloat.toInt().coerceAtMost(item.frames.size - 1)
        }
        val rows = item.frames[frameIndex].rows

        val w = width.toFloat()
        val h = height.toFloat()
        val inset = borderPaint.strokeWidth * 0.5f
        badgeRect.set(inset, inset, w - inset, h - inset)
        canvas.drawRoundRect(badgeRect, cornerRadiusPx, cornerRadiusPx, bgPaint)
        canvas.drawRoundRect(badgeRect, cornerRadiusPx, cornerRadiusPx, borderPaint)

        val availW = (w - badgePaddingX * 2f).coerceAtLeast(1f)
        val availH = (h - badgePaddingY * 2f).coerceAtLeast(1f)
        val cell = minOf(availW / item.cols, availH / item.rows)
        val gap = (cell * 0.14f).coerceIn(0.4f, 1.5f * density)
        val dotSize = (cell - gap).coerceAtLeast(0.8f)
        val startX = (w - cell * item.cols) * 0.5f + gap * 0.5f
        val startY = (h - cell * item.rows) * 0.5f + gap * 0.5f
        val radius = when (item.style) {
            PixelRenderStyle.LCD_SQUARE -> 0f
            PixelRenderStyle.LCD_ROUND -> dotSize * 0.22f
            PixelRenderStyle.MATRIX_DOT -> dotSize * 0.5f
        }

        val colorLut = item.colorLut
        for (r in 0 until rows.size) {
            val row = rows[r]
            val top = startY + r * cell
            val bottom = top + dotSize
            for (c in 0 until row.length) {
                val left = startX + c * cell
                val chCode = row[c].code
                val lutVal = if (chCode in 0..127) colorLut[chCode] else PixelColor256.LUT_OFF
                val paint = when (lutVal) {
                    PixelColor256.LUT_OFF -> offPaint
                    PixelColor256.LUT_THEME_INK -> onPaint
                    else -> {
                        colorPaint.color = lutVal
                        colorPaint
                    }
                }
                if (radius == 0f) {
                    canvas.drawRect(left, top, left + dotSize, bottom, paint)
                } else if (item.style == PixelRenderStyle.MATRIX_DOT) {
                    canvas.drawCircle(left + dotSize * 0.5f, top + dotSize * 0.5f, radius, paint)
                } else {
                    dotRect.set(left, top, left + dotSize, bottom)
                    canvas.drawRoundRect(dotRect, radius, radius, paint)
                }
            }
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tickRunnable)
        animate().cancel()
        activeItem = null
        isDismissing = false
        alpha = 0f
        visibility = INVISIBLE
        super.onDetachedFromWindow()
    }
}

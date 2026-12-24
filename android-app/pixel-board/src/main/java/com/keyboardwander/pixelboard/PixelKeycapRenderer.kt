package com.keyboardwander.pixelboard

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF

/**
 * Zero-allocation-in-onDraw Casio LCD monochrome dot-matrix renderer embedded directly inside
 * the Space keycap (`KeyAction.SPACE`).
 *
 * When a trigger fires, the Space bar label briefly gives way to this recessed LCD animation
 * without overlapping the target app's text field, Bopomofo composing pill, or IME insets.
 */
class PixelKeycapRenderer(
    private val density: Float,
) {
    data class FrameState(
        val frameIndex: Int,
        val alpha: Float,
    )

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val onPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val offPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lcdRect = RectF()
    private val dotRect = RectF()

    private var baseBgColor: Int = Color.parseColor("#C5D3B7")
    private var baseOnColor: Int = Color.parseColor("#19241A")
    private var baseOffColor: Int = Color.argb(30, 25, 36, 26)
    private var baseBorderColor: Int = Color.argb(120, 25, 36, 26)

    private var activeItem: PixelItem? = null
    private var startedAtMs: Long = 0L

    fun applyColors(bgColor: Int, onColor: Int, offColor: Int, borderColor: Int) {
        baseBgColor = bgColor
        baseOnColor = onColor
        baseOffColor = offColor
        baseBorderColor = borderColor
    }

    fun play(item: PixelItem, nowUptimeMs: Long) {
        activeItem = item
        startedAtMs = nowUptimeMs
    }

    fun dismiss() {
        activeItem = null
        startedAtMs = 0L
    }

    fun isActive(nowUptimeMs: Long): Boolean {
        val item = activeItem ?: return false
        if (item.frames.isEmpty()) {
            activeItem = null
            return false
        }
        val elapsed = (nowUptimeMs - startedAtMs).coerceAtLeast(0L)
        if (elapsed >= item.durationMs) {
            activeItem = null
            return false
        }
        return true
    }

    fun nextTickDelayMs(nowUptimeMs: Long): Long {
        val item = activeItem ?: return -1L
        val elapsed = (nowUptimeMs - startedAtMs).coerceAtLeast(0L)
        if (elapsed >= item.durationMs) {
            activeItem = null
            return -1L
        }
        val remaining = item.durationMs - elapsed
        if (elapsed < FADE_IN_MS || remaining <= FADE_OUT_MS) {
            return FADE_STEP_MS.coerceAtMost(remaining.coerceAtLeast(16L))
        }
        val frameStep = (1000L / item.fps.coerceAtLeast(1)).coerceIn(80L, 1000L)
        val untilFadeOut = remaining - FADE_OUT_MS
        return frameStep.coerceAtMost(untilFadeOut.coerceAtLeast(16L))
    }

    fun drawIntoKeycap(
        canvas: Canvas,
        keyRect: RectF,
        cornerRadius: Float,
        nowUptimeMs: Long,
    ): Boolean {
        val item = activeItem ?: return false
        val state = computeFrameState(
            elapsedMs = (nowUptimeMs - startedAtMs).coerceAtLeast(0L),
            durationMs = item.durationMs.toLong(),
            fps = item.fps,
            frameCount = item.frames.size,
            loop = item.loop,
        )
        if (state == null) {
            activeItem = null
            return false
        }

        val insetX = 2.5f * density
        val insetY = 2.5f * density
        lcdRect.set(
            keyRect.left + insetX,
            keyRect.top + insetY,
            keyRect.right - insetX,
            keyRect.bottom - insetY,
        )
        if (lcdRect.width() <= 6f || lcdRect.height() <= 6f) return true

        val a = state.alpha.coerceIn(0f, 1f)
        bgPaint.color = scaleAlpha(baseBgColor, a)
        borderPaint.color = scaleAlpha(baseBorderColor, a)
        onPaint.color = scaleAlpha(baseOnColor, a)
        offPaint.color = scaleAlpha(baseOffColor, a)

        val innerRadius = (cornerRadius - 1.5f * density).coerceAtLeast(3f * density)
        canvas.drawRoundRect(lcdRect, innerRadius, innerRadius, bgPaint)
        canvas.drawRoundRect(lcdRect, innerRadius, innerRadius, borderPaint)

        val padX = 6f * density
        val padY = 3.5f * density
        val availW = (lcdRect.width() - padX * 2f).coerceAtLeast(1f)
        val availH = (lcdRect.height() - padY * 2f).coerceAtLeast(1f)
        val cell = minOf(availW / item.cols.coerceAtLeast(1), availH / item.rows.coerceAtLeast(1))
        val gap = (cell * 0.14f).coerceIn(0.4f, 1.4f * density)
        val dotSize = (cell - gap).coerceAtLeast(0.8f)
        val startX = lcdRect.centerX() - (cell * item.cols) * 0.5f + gap * 0.5f
        val startY = lcdRect.centerY() - (cell * item.rows) * 0.5f + gap * 0.5f
        val radius = when (item.style) {
            PixelRenderStyle.LCD_SQUARE -> 0f
            PixelRenderStyle.LCD_ROUND -> dotSize * 0.22f
            PixelRenderStyle.MATRIX_DOT -> dotSize * 0.5f
        }

        val rows = item.frames[state.frameIndex].rows
        for (r in 0 until rows.size) {
            val row = rows[r]
            val top = startY + r * cell
            val bottom = top + dotSize
            for (c in 0 until row.length) {
                val left = startX + c * cell
                val paint = if (row[c] == '#') onPaint else offPaint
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
        return true
    }

    private fun scaleAlpha(color: Int, factor: Float): Int {
        val origA = (color ushr 24) and 0xFF
        val scaledA = (origA * factor).toInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (scaledA shl 24)
    }

    companion object {
        const val FADE_IN_MS = 120L
        const val FADE_OUT_MS = 180L
        const val FADE_STEP_MS = 33L

        fun computeFrameState(
            elapsedMs: Long,
            durationMs: Long,
            fps: Int,
            frameCount: Int,
            loop: Boolean,
        ): FrameState? {
            if (frameCount <= 0 || durationMs <= 0L || elapsedMs < 0L || elapsedMs >= durationMs) {
                return null
            }
            val safeFps = fps.coerceAtLeast(1)
            val rawFrame = elapsedMs * safeFps / 1000L
            val frameIndex = if (loop) {
                (rawFrame % frameCount).toInt()
            } else {
                rawFrame.toInt().coerceAtMost(frameCount - 1)
            }
            val remaining = durationMs - elapsedMs
            val alpha = when {
                elapsedMs < FADE_IN_MS -> (elapsedMs.toFloat() / FADE_IN_MS.toFloat()).coerceIn(0.15f, 1f)
                remaining < FADE_OUT_MS -> (remaining.toFloat() / FADE_OUT_MS.toFloat()).coerceIn(0f, 1f)
                else -> 1f
            }
            return FrameState(frameIndex = frameIndex, alpha = alpha)
        }
    }
}

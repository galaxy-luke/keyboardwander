package com.keyboardwander.settings

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * Pure native Android Canvas vector icons for :app-settings (zero Emoji, zero third-party UI libs).
 */
internal enum class SettingsIcon {
    SHIELD_CHECK,
    CHECK,
    EYE,
    PALETTE,
    SLIDERS,
    MIC,
    PEN,
    KEYBOARD,
    TRASH,
    CHEVRON_DOWN,
    CHEVRON_RIGHT,
    WRENCH,
    LOCK,
    SEARCH,
    ARROW_LEFT,
    CLOSE,
    SPARKLE,
    COMPASS,
    GLOBE,
}

/**
 * Style 02 Japanese Zen Minimalist Seal Brand Logo for Keyboard-Wander (鍵盤漫遊):
 * Warm washi rounded square framed in soft sage, deep sumi keycap arch + flowing W trail,
 * and vermilion-clay artist seal dot. Adapts cleanly across light & dark themes.
 */
internal class KeyboardWanderLogoDrawable(
    private val sizePx: Int,
    accentBg: Int,
    accentText: Int,
) : Drawable() {

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFF7F1E5.toInt()
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.0f
        color = 0xFF3A6A52.toInt()
    }
    private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4.8f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = 0xFF1F2837.toInt()
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFC6694D.toInt()
    }
    private val rect = RectF()
    private val keycapPath = Path()
    private val wavePath = Path()

    init {
        buildPaths()
        setPaletteColors(accentBg, accentText)
        setBounds(0, 0, sizePx, sizePx)
    }

    private fun buildPaths() {
        keycapPath.reset()
        keycapPath.moveTo(31.5f, 31.5f)
        keycapPath.cubicTo(43.5f, 28.2f, 56.5f, 28.2f, 68.5f, 31.5f)
        keycapPath.cubicTo(71.6f, 32.4f, 73.2f, 35.1f, 73.9f, 39.2f)
        keycapPath.lineTo(77.4f, 61.5f)
        keycapPath.cubicTo(78.4f, 67.6f, 74.6f, 71.5f, 68.4f, 71.5f)
        keycapPath.lineTo(31.6f, 71.5f)
        keycapPath.cubicTo(25.4f, 71.5f, 21.6f, 67.6f, 22.6f, 61.5f)
        keycapPath.lineTo(26.1f, 39.2f)
        keycapPath.cubicTo(26.8f, 35.1f, 28.4f, 32.4f, 31.5f, 31.5f)
        keycapPath.close()

        wavePath.reset()
        wavePath.moveTo(32.8f, 40.2f)
        wavePath.cubicTo(36.2f, 44.0f, 37.8f, 57.8f, 41.2f, 58.6f)
        wavePath.cubicTo(44.5f, 59.4f, 47.0f, 44.8f, 50.0f, 44.8f)
        wavePath.cubicTo(53.0f, 44.8f, 55.5f, 59.4f, 58.8f, 58.6f)
        wavePath.cubicTo(62.3f, 57.8f, 64.8f, 41.8f, 72.8f, 36.6f)
    }

    fun setPaletteColors(accentBg: Int, accentText: Int) {
        // Keep signature Zen Seal identity consistent across all 22 themes
        bgPaint.color = 0xFFF7F1E5.toInt()
        borderPaint.color = 0xFF3A6A52.toInt()
        inkPaint.color = 0xFF1F2837.toInt()
        dotPaint.color = 0xFFC6694D.toInt()
        invalidateSelf()
    }

    override fun getIntrinsicWidth(): Int = sizePx
    override fun getIntrinsicHeight(): Int = sizePx

    override fun draw(canvas: Canvas) {
        val b = bounds
        val s = minOf(b.width(), b.height()) / 100f
        if (s <= 0f) return
        canvas.save()
        canvas.translate(b.left.toFloat(), b.top.toFloat())
        canvas.scale(s, s)
        rect.set(3f, 3f, 97f, 97f)
        canvas.drawRoundRect(rect, 21f, 21f, bgPaint)
        canvas.drawRoundRect(rect, 21f, 21f, borderPaint)
        canvas.drawPath(keycapPath, inkPaint)
        canvas.drawPath(wavePath, inkPaint)
        canvas.drawCircle(82.5f, 70.8f, 3.8f, dotPaint)
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {
        bgPaint.alpha = alpha
        borderPaint.alpha = alpha
        inkPaint.alpha = alpha
        dotPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        bgPaint.colorFilter = colorFilter
        borderPaint.colorFilter = colorFilter
        inkPaint.colorFilter = colorFilter
        dotPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

internal class SettingsIconDrawable(
    icon: SettingsIcon,
    private val sizePx: Int,
    color: Int,
    strokePx: Float,
) : Drawable() {

    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = strokePx
    }

    init {
        buildPath(icon, path)
        setBounds(0, 0, sizePx, sizePx)
    }

    fun setIconColor(newColor: Int) {
        if (paint.color != newColor) {
            paint.color = newColor
            invalidateSelf()
        }
    }

    override fun getIntrinsicWidth(): Int = sizePx
    override fun getIntrinsicHeight(): Int = sizePx

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        val s = minOf(w, h) / 24f
        if (s <= 0f) return
        val prev = paint.strokeWidth
        paint.strokeWidth = (prev / s).coerceIn(1.6f, 2.6f)
        canvas.save()
        canvas.translate(b.left + (w - 24f * s) * 0.5f, b.top + (h - 24f * s) * 0.5f)
        canvas.scale(s, s)
        canvas.drawPath(path, paint)
        canvas.restore()
        paint.strokeWidth = prev
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    private fun buildPath(icon: SettingsIcon, out: Path) {
        out.reset()
        when (icon) {
            SettingsIcon.SHIELD_CHECK -> {
                out.moveTo(12f, 2.5f)
                out.lineTo(19.5f, 5.5f)
                out.lineTo(19.5f, 11.8f)
                out.cubicTo(19.5f, 16.6f, 16.2f, 20.1f, 12f, 21.6f)
                out.cubicTo(7.8f, 20.1f, 4.5f, 16.6f, 4.5f, 11.8f)
                out.lineTo(4.5f, 5.5f)
                out.close()
                out.moveTo(9f, 12.2f); out.lineTo(11.1f, 14.3f); out.lineTo(15.2f, 9.8f)
            }
            SettingsIcon.CHECK -> {
                out.moveTo(5f, 12.5f); out.lineTo(10f, 17.5f); out.lineTo(19f, 7f)
            }
            SettingsIcon.EYE -> {
                out.moveTo(2.5f, 12f)
                out.cubicTo(5.5f, 6.5f, 18.5f, 6.5f, 21.5f, 12f)
                out.cubicTo(18.5f, 17.5f, 5.5f, 17.5f, 2.5f, 12f)
                out.addCircle(12f, 12f, 3f, Path.Direction.CW)
            }
            SettingsIcon.PALETTE -> {
                out.addCircle(12f, 12f, 9f, Path.Direction.CW)
                out.addCircle(8.5f, 10f, 1.1f, Path.Direction.CW)
                out.addCircle(12f, 7.8f, 1.1f, Path.Direction.CW)
                out.addCircle(15.5f, 10f, 1.1f, Path.Direction.CW)
                out.addCircle(15f, 14.5f, 1.5f, Path.Direction.CW)
            }
            SettingsIcon.SLIDERS -> {
                out.moveTo(4f, 7f); out.lineTo(20f, 7f)
                out.addCircle(9f, 7f, 2f, Path.Direction.CW)
                out.moveTo(4f, 12f); out.lineTo(20f, 12f)
                out.addCircle(15f, 12f, 2f, Path.Direction.CW)
                out.moveTo(4f, 17f); out.lineTo(20f, 17f)
                out.addCircle(10.5f, 17f, 2f, Path.Direction.CW)
            }
            SettingsIcon.MIC -> {
                out.addRoundRect(RectF(9f, 2.8f, 15f, 13.2f), 3f, 3f, Path.Direction.CW)
                out.addArc(RectF(5.5f, 6.5f, 18.5f, 17.2f), 0f, 180f)
                out.moveTo(12f, 17.2f); out.lineTo(12f, 21f)
                out.moveTo(8.8f, 21f); out.lineTo(15.2f, 21f)
            }
            SettingsIcon.PEN -> {
                out.moveTo(16.8f, 3.8f); out.lineTo(20.2f, 7.2f); out.lineTo(8.4f, 19f)
                out.lineTo(4f, 20f); out.lineTo(5f, 15.6f); out.close()
                out.moveTo(12.5f, 20f); out.lineTo(20.5f, 20f)
            }
            SettingsIcon.KEYBOARD -> {
                out.addRoundRect(RectF(2.5f, 5.5f, 21.5f, 18.5f), 2.5f, 2.5f, Path.Direction.CW)
                out.moveTo(6f, 9.5f); out.lineTo(7.5f, 9.5f)
                out.moveTo(10.5f, 9.5f); out.lineTo(13.5f, 9.5f)
                out.moveTo(16.5f, 9.5f); out.lineTo(18f, 9.5f)
                out.moveTo(8f, 15.5f); out.lineTo(16f, 15.5f)
            }
            SettingsIcon.TRASH -> {
                out.moveTo(4f, 6.5f); out.lineTo(20f, 6.5f)
                out.moveTo(9f, 6.5f); out.lineTo(9f, 4.2f); out.lineTo(15f, 4.2f); out.lineTo(15f, 6.5f)
                out.moveTo(6.5f, 6.5f); out.lineTo(7.5f, 20.5f); out.lineTo(16.5f, 20.5f); out.lineTo(17.5f, 6.5f)
                out.moveTo(10.2f, 10.5f); out.lineTo(10.2f, 17f)
                out.moveTo(13.8f, 10.5f); out.lineTo(13.8f, 17f)
            }
            SettingsIcon.CHEVRON_DOWN -> {
                out.moveTo(6f, 9f); out.lineTo(12f, 15f); out.lineTo(18f, 9f)
            }
            SettingsIcon.CHEVRON_RIGHT -> {
                out.moveTo(9f, 6f); out.lineTo(15f, 12f); out.lineTo(9f, 18f)
            }
            SettingsIcon.WRENCH -> {
                out.moveTo(14.7f, 6.3f)
                out.cubicTo(16.5f, 4.5f, 19f, 4.7f, 20.3f, 6.2f)
                out.lineTo(17.5f, 9f)
                out.lineTo(19f, 10.5f)
                out.lineTo(21.8f, 7.7f)
                out.cubicTo(22.5f, 9.8f, 21.5f, 12.2f, 19.5f, 13.3f)
                out.lineTo(10.2f, 20.5f)
                out.cubicTo(9f, 21.4f, 7.2f, 21.3f, 6.2f, 20.2f)
                out.cubicTo(5.1f, 19.1f, 5f, 17.4f, 6f, 16.2f)
                out.lineTo(13.2f, 7f)
                out.close()
            }
            SettingsIcon.LOCK -> {
                out.addRoundRect(RectF(5f, 11f, 19f, 20.5f), 2f, 2f, Path.Direction.CW)
                out.moveTo(8f, 11f); out.lineTo(8f, 7.8f)
                out.cubicTo(8f, 5.2f, 10f, 3.5f, 12f, 3.5f)
                out.cubicTo(14f, 3.5f, 16f, 5.2f, 16f, 7.8f)
                out.lineTo(16f, 11f)
            }
            SettingsIcon.SEARCH -> {
                out.addCircle(10.5f, 10.5f, 6.5f, Path.Direction.CW)
                out.moveTo(15.3f, 15.3f); out.lineTo(20.5f, 20.5f)
            }
            SettingsIcon.ARROW_LEFT -> {
                out.moveTo(19f, 12f); out.lineTo(5.5f, 12f)
                out.moveTo(11f, 6.5f); out.lineTo(5.5f, 12f); out.lineTo(11f, 17.5f)
            }
            SettingsIcon.CLOSE -> {
                out.moveTo(6.5f, 6.5f); out.lineTo(17.5f, 17.5f)
                out.moveTo(17.5f, 6.5f); out.lineTo(6.5f, 17.5f)
            }
            SettingsIcon.SPARKLE -> {
                out.moveTo(12f, 3f); out.lineTo(14.1f, 9.9f); out.lineTo(21f, 12f)
                out.lineTo(14.1f, 14.1f); out.lineTo(12f, 21f); out.lineTo(9.9f, 14.1f)
                out.lineTo(3f, 12f); out.lineTo(9.9f, 9.9f); out.close()
            }
            SettingsIcon.COMPASS -> {
                out.addCircle(12f, 12f, 9f, Path.Direction.CW)
                out.moveTo(16.2f, 7.8f)
                out.lineTo(14.1f, 14.1f)
                out.lineTo(7.8f, 16.2f)
                out.lineTo(9.9f, 9.9f)
                out.close()
            }
            SettingsIcon.GLOBE -> {
                out.addCircle(12f, 12f, 9f, Path.Direction.CW)
                out.addOval(RectF(8f, 3f, 16f, 21f), Path.Direction.CW)
                out.moveTo(3f, 12f); out.lineTo(21f, 12f)
                out.moveTo(4.6f, 7.8f); out.quadTo(12f, 9.6f, 19.4f, 7.8f)
                out.moveTo(4.6f, 16.2f); out.quadTo(12f, 14.4f, 19.4f, 16.2f)
            }
        }
    }
}

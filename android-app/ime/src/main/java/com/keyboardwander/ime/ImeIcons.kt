package com.keyboardwander.ime

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * Pure native Android Canvas vector icon set for :ime (zero XML inflation, zero Emoji,
 * unified 1.85dp rounded-cap stroke, zero per-frame allocations during draw()).
 */
enum class ImeIcon {
    SHIELD_LOCK,
    MIC,
    CLIPBOARD,
    SETTINGS,
    CHEVRON_LEFT,
    CHEVRON_RIGHT,
    PEN,
    TRASH,
    WARNING,
    CLOSE,
    UNDO,
    KEYBOARD,
    GLOBE,
    KEY,
    NEWLINE,
    SEARCH,
    SEND,
    GO_ARROW,
    DONE_CHECK,
    NEXT_TAB,
    PIN,
    TRANSLATE,
    SWAP_HORIZ,
    MOVE_ARROWS,
    FLICK_CROSS,
    INCOGNITO,
    RESIZE,
    EXPAND_FULL,
    COLLAPSE_FULL,
    SMILE,
    SLIDERS,
    PUNCT_GRID,
    ONE_HANDED,
    FLOATING_MODE,
    DOCK_BOTTOM,
    CHEVRON_DOWN,
}

internal object ImeIconPaths {
    /** Populate [out] with icon geometry in a normalized 0..24 coordinate box. */
    fun buildNormalizedPath(icon: ImeIcon, out: Path) {
        out.reset()
        when (icon) {
            ImeIcon.SHIELD_LOCK -> {
                out.moveTo(12f, 2.5f)
                out.lineTo(19.5f, 5.5f)
                out.lineTo(19.5f, 11.8f)
                out.cubicTo(19.5f, 16.6f, 16.2f, 20.1f, 12f, 21.6f)
                out.cubicTo(7.8f, 20.1f, 4.5f, 16.6f, 4.5f, 11.8f)
                out.lineTo(4.5f, 5.5f)
                out.close()
                // Inner checkmark
                out.moveTo(9f, 12.2f)
                out.lineTo(11.1f, 14.3f)
                out.lineTo(15.2f, 9.8f)
            }
            ImeIcon.MIC -> {
                out.addRoundRect(RectF(9f, 2.8f, 15f, 13.2f), 3f, 3f, Path.Direction.CW)
                out.addArc(RectF(5.5f, 6.5f, 18.5f, 17.2f), 0f, 180f)
                out.moveTo(12f, 17.2f)
                out.lineTo(12f, 21f)
                out.moveTo(8.8f, 21f)
                out.lineTo(15.2f, 21f)
            }
            ImeIcon.CLIPBOARD -> {
                out.addRoundRect(RectF(8.5f, 2.5f, 15.5f, 6f), 1.3f, 1.3f, Path.Direction.CW)
                out.moveTo(15.5f, 4.5f)
                out.lineTo(17.5f, 4.5f)
                out.quadTo(19.5f, 4.5f, 19.5f, 6.5f)
                out.lineTo(19.5f, 19.5f)
                out.quadTo(19.5f, 21.5f, 17.5f, 21.5f)
                out.lineTo(6.5f, 21.5f)
                out.quadTo(4.5f, 21.5f, 4.5f, 19.5f)
                out.lineTo(4.5f, 6.5f)
                out.quadTo(4.5f, 4.5f, 6.5f, 4.5f)
                out.lineTo(8.5f, 4.5f)
                out.moveTo(8.5f, 11f)
                out.lineTo(15.5f, 11f)
                out.moveTo(8.5f, 15.2f)
                out.lineTo(13.5f, 15.2f)
            }
            ImeIcon.SETTINGS -> {
                out.addCircle(12f, 12f, 3.2f, Path.Direction.CW)
                out.addCircle(12f, 12f, 7.2f, Path.Direction.CW)
                // 4 cardinal + 4 diagonal gear teeth
                out.moveTo(12f, 2.5f); out.lineTo(12f, 4.8f)
                out.moveTo(12f, 19.2f); out.lineTo(12f, 21.5f)
                out.moveTo(2.5f, 12f); out.lineTo(4.8f, 12f)
                out.moveTo(19.2f, 12f); out.lineTo(21.5f, 12f)
                out.moveTo(5.3f, 5.3f); out.lineTo(6.9f, 6.9f)
                out.moveTo(17.1f, 17.1f); out.lineTo(18.7f, 18.7f)
                out.moveTo(18.7f, 5.3f); out.lineTo(17.1f, 6.9f)
                out.moveTo(6.9f, 17.1f); out.lineTo(5.3f, 18.7f)
            }
            ImeIcon.CHEVRON_LEFT -> {
                out.moveTo(15f, 5.5f)
                out.lineTo(8.5f, 12f)
                out.lineTo(15f, 18.5f)
            }
            ImeIcon.CHEVRON_RIGHT -> {
                out.moveTo(9f, 5.5f)
                out.lineTo(15.5f, 12f)
                out.lineTo(9f, 18.5f)
            }
            ImeIcon.PEN -> {
                out.moveTo(16.8f, 3.8f)
                out.lineTo(20.2f, 7.2f)
                out.lineTo(8.4f, 19f)
                out.lineTo(4f, 20f)
                out.lineTo(5f, 15.6f)
                out.close()
                out.moveTo(12.5f, 20f)
                out.lineTo(20.5f, 20f)
            }
            ImeIcon.TRASH -> {
                out.moveTo(4f, 6.5f); out.lineTo(20f, 6.5f)
                out.moveTo(9f, 6.5f); out.lineTo(9f, 4.2f); out.lineTo(15f, 4.2f); out.lineTo(15f, 6.5f)
                out.moveTo(6.5f, 6.5f); out.lineTo(7.4f, 19.5f)
                out.quadTo(7.5f, 21f, 9f, 21f)
                out.lineTo(15f, 21f)
                out.quadTo(16.5f, 21f, 16.6f, 19.5f)
                out.lineTo(17.5f, 6.5f)
                out.moveTo(10.2f, 10.5f); out.lineTo(10.2f, 17f)
                out.moveTo(13.8f, 10.5f); out.lineTo(13.8f, 17f)
            }
            ImeIcon.WARNING -> {
                out.moveTo(12f, 3.2f)
                out.lineTo(21f, 19.6f)
                out.lineTo(3f, 19.6f)
                out.close()
                out.moveTo(12f, 9.5f); out.lineTo(12f, 14f)
                out.moveTo(12f, 16.8f); out.lineTo(12f, 17.1f)
            }
            ImeIcon.CLOSE -> {
                out.moveTo(6f, 6f); out.lineTo(18f, 18f)
                out.moveTo(18f, 6f); out.lineTo(6f, 18f)
            }
            ImeIcon.UNDO -> {
                out.moveTo(8.5f, 6.5f); out.lineTo(4.5f, 10.5f); out.lineTo(8.5f, 14.5f)
                out.moveTo(5f, 10.5f); out.lineTo(14.5f, 10.5f)
                out.cubicTo(18.5f, 10.5f, 20f, 13f, 20f, 15.5f)
                out.cubicTo(20f, 18f, 18f, 19.5f, 14.5f, 19.5f)
                out.lineTo(11f, 19.5f)
            }
            ImeIcon.KEYBOARD -> {
                out.addRoundRect(RectF(2.5f, 5.5f, 21.5f, 18.5f), 2.5f, 2.5f, Path.Direction.CW)
                out.moveTo(6f, 9.5f); out.lineTo(7.5f, 9.5f)
                out.moveTo(10.5f, 9.5f); out.lineTo(13.5f, 9.5f)
                out.moveTo(16.5f, 9.5f); out.lineTo(18f, 9.5f)
                out.moveTo(6f, 12.8f); out.lineTo(8f, 12.8f)
                out.moveTo(11f, 12.8f); out.lineTo(13f, 12.8f)
                out.moveTo(16f, 12.8f); out.lineTo(18f, 12.8f)
                out.moveTo(8f, 15.8f); out.lineTo(16f, 15.8f)
            }
            ImeIcon.GLOBE -> {
                out.addCircle(12f, 12f, 8.8f, Path.Direction.CW)
                out.addOval(RectF(8.2f, 3.2f, 15.8f, 20.8f), Path.Direction.CW)
                out.moveTo(3.5f, 12f); out.lineTo(20.5f, 12f)
                out.moveTo(5f, 7.6f); out.lineTo(19f, 7.6f)
                out.moveTo(5f, 16.4f); out.lineTo(19f, 16.4f)
            }
            ImeIcon.KEY -> {
                out.addCircle(8f, 12f, 4f, Path.Direction.CW)
                out.moveTo(12f, 12f); out.lineTo(20.5f, 12f)
                out.moveTo(17.5f, 12f); out.lineTo(17.5f, 15.2f)
                out.moveTo(20.2f, 12f); out.lineTo(20.2f, 14.5f)
            }
            ImeIcon.NEWLINE -> {
                out.moveTo(18.5f, 5.5f)
                out.lineTo(18.5f, 13.5f)
                out.lineTo(6f, 13.5f)
                out.moveTo(10f, 9.5f)
                out.lineTo(5.8f, 13.5f)
                out.lineTo(10f, 17.5f)
            }
            ImeIcon.SEARCH -> {
                out.addCircle(10.5f, 10.5f, 6.2f, Path.Direction.CW)
                out.moveTo(15.2f, 15.2f)
                out.lineTo(20.5f, 20.5f)
            }
            ImeIcon.SEND -> {
                out.moveTo(3.5f, 5f)
                out.lineTo(20.8f, 12f)
                out.lineTo(3.5f, 19f)
                out.lineTo(6.6f, 12f)
                out.close()
                out.moveTo(6.6f, 12f)
                out.lineTo(14.5f, 12f)
            }
            ImeIcon.GO_ARROW -> {
                out.moveTo(4.5f, 12f)
                out.lineTo(19.5f, 12f)
                out.moveTo(13.5f, 6.2f)
                out.lineTo(19.5f, 12f)
                out.lineTo(13.5f, 17.8f)
            }
            ImeIcon.DONE_CHECK -> {
                out.moveTo(4.8f, 12.5f)
                out.lineTo(9.8f, 17.5f)
                out.lineTo(19.5f, 6.8f)
            }
            ImeIcon.NEXT_TAB -> {
                out.moveTo(4f, 12f)
                out.lineTo(15.5f, 12f)
                out.moveTo(10.5f, 7f)
                out.lineTo(15.5f, 12f)
                out.lineTo(10.5f, 17f)
                out.moveTo(19.2f, 6.5f)
                out.lineTo(19.2f, 17.5f)
            }
            ImeIcon.PIN -> {
                // Clean pushpin silhouette
                out.moveTo(8f, 4.5f)
                out.lineTo(16f, 4.5f)
                out.lineTo(14.8f, 10.5f)
                out.lineTo(17.5f, 13.5f)
                out.lineTo(6.5f, 13.5f)
                out.lineTo(9.2f, 10.5f)
                out.close()
                out.moveTo(12f, 13.5f)
                out.lineTo(12f, 20.5f)
            }
            ImeIcon.TRANSLATE -> {
                // Clean 'A' + '文' bilingual translate glyph
                out.moveTo(3.5f, 13.5f); out.lineTo(6.8f, 4.5f); out.lineTo(10.1f, 13.5f)
                out.moveTo(4.7f, 10.8f); out.lineTo(8.9f, 10.8f)
                out.moveTo(13.2f, 8.8f); out.lineTo(20.5f, 8.8f)
                out.moveTo(16.8f, 6.2f); out.lineTo(16.8f, 8.8f)
                out.moveTo(19.2f, 8.8f); out.quadTo(17.6f, 15.2f, 12.6f, 19.2f)
                out.moveTo(14.2f, 11.4f); out.quadTo(16.4f, 15.6f, 20.4f, 19.2f)
            }
            ImeIcon.SWAP_HORIZ -> {
                out.moveTo(4.5f, 8.5f); out.lineTo(19.5f, 8.5f)
                out.moveTo(15.5f, 5f); out.lineTo(19.5f, 8.5f); out.lineTo(15.5f, 12f)
                out.moveTo(19.5f, 15.5f); out.lineTo(4.5f, 15.5f)
                out.moveTo(8.5f, 12f); out.lineTo(4.5f, 15.5f); out.lineTo(8.5f, 19f)
            }
            ImeIcon.MOVE_ARROWS -> {
                out.moveTo(12f, 3.5f); out.lineTo(12f, 20.5f)
                out.moveTo(3.5f, 12f); out.lineTo(20.5f, 12f)
                out.moveTo(9.2f, 6.2f); out.lineTo(12f, 3.5f); out.lineTo(14.8f, 6.2f)
                out.moveTo(9.2f, 17.8f); out.lineTo(12f, 20.5f); out.lineTo(14.8f, 17.8f)
                out.moveTo(6.2f, 9.2f); out.lineTo(3.5f, 12f); out.lineTo(6.2f, 14.8f)
                out.moveTo(17.8f, 9.2f); out.lineTo(20.5f, 12f); out.lineTo(17.8f, 14.8f)
            }
            ImeIcon.FLICK_CROSS -> {
                // Clean Keyboard-Wander 4-way directional reticle (razor-sharp at 9.5dp corner legend)
                out.addCircle(12f, 12f, 2.3f, Path.Direction.CW)
                out.moveTo(12f, 3.0f); out.lineTo(12f, 7.2f)
                out.moveTo(12f, 16.8f); out.lineTo(12f, 21.0f)
                out.moveTo(3.0f, 12f); out.lineTo(7.2f, 12f)
                out.moveTo(16.8f, 12f); out.lineTo(21.0f, 12f)
            }
            ImeIcon.INCOGNITO -> {
                // Clean detective hat + round glasses silhouette
                out.moveTo(3f, 11.2f); out.lineTo(21f, 11.2f)
                out.moveTo(5.8f, 11.2f); out.lineTo(7.6f, 5.2f)
                out.quadTo(8.3f, 3.8f, 9.8f, 4.3f)
                out.lineTo(12f, 5.2f); out.lineTo(14.2f, 4.3f)
                out.quadTo(15.7f, 3.8f, 16.4f, 5.2f)
                out.lineTo(18.2f, 11.2f)
                out.addCircle(8f, 16.8f, 3.1f, Path.Direction.CW)
                out.addCircle(16f, 16.8f, 3.1f, Path.Direction.CW)
                out.moveTo(11.1f, 16.6f); out.lineTo(12.9f, 16.6f)
            }
            ImeIcon.RESIZE -> {
                // Clean keyboard height/bounds resize icon
                out.addRoundRect(RectF(3.5f, 4.5f, 20.5f, 19.5f), 2.2f, 2.2f, Path.Direction.CW)
                out.moveTo(12f, 7.5f); out.lineTo(12f, 16.5f)
                out.moveTo(9.5f, 9.8f); out.lineTo(12f, 7.3f); out.lineTo(14.5f, 9.8f)
                out.moveTo(9.5f, 14.2f); out.lineTo(12f, 16.7f); out.lineTo(14.5f, 14.2f)
            }
            ImeIcon.EXPAND_FULL -> {
                // Diagonal outward arrows for Full-Screen Handwriting
                out.moveTo(14.5f, 4.5f); out.lineTo(19.5f, 4.5f); out.lineTo(19.5f, 9.5f)
                out.moveTo(19.5f, 4.5f); out.lineTo(13.8f, 10.2f)
                out.moveTo(9.5f, 19.5f); out.lineTo(4.5f, 19.5f); out.lineTo(4.5f, 14.5f)
                out.moveTo(4.5f, 19.5f); out.lineTo(10.2f, 13.8f)
            }
            ImeIcon.COLLAPSE_FULL -> {
                // Diagonal inward arrows to restore normal Handwriting pad
                out.moveTo(19.5f, 4.5f); out.lineTo(14f, 10f)
                out.moveTo(18.5f, 10f); out.lineTo(14f, 10f); out.lineTo(14f, 5.5f)
                out.moveTo(4.5f, 19.5f); out.lineTo(10f, 14f)
                out.moveTo(5.5f, 14f); out.lineTo(10f, 14f); out.lineTo(10f, 18.5f)
            }
            ImeIcon.SMILE -> {
                // Clean vector smiley icon for offline Emoji/Kaomoji picker
                out.addCircle(12f, 12f, 8.8f, Path.Direction.CW)
                out.addCircle(9.0f, 9.8f, 0.9f, Path.Direction.CW)
                out.addCircle(15.0f, 9.8f, 0.9f, Path.Direction.CW)
                out.moveTo(8.3f, 14.3f)
                out.quadTo(12f, 17.6f, 15.7f, 14.3f)
            }
            ImeIcon.SLIDERS -> {
                out.moveTo(4f, 7f); out.lineTo(20f, 7f)
                out.addCircle(9f, 7f, 2f, Path.Direction.CW)
                out.moveTo(4f, 12f); out.lineTo(20f, 12f)
                out.addCircle(15f, 12f, 2f, Path.Direction.CW)
                out.moveTo(4f, 17f); out.lineTo(20f, 17f)
                out.addCircle(10.5f, 17f, 2f, Path.Direction.CW)
            }
            ImeIcon.PUNCT_GRID -> {
                // Crisp 2x2 rounded-square grid representing the 4x7 punctuation popup panel
                out.addRoundRect(RectF(3.5f, 3.5f, 10.5f, 10.5f), 1.8f, 1.8f, Path.Direction.CW)
                out.addRoundRect(RectF(13.5f, 3.5f, 20.5f, 10.5f), 1.8f, 1.8f, Path.Direction.CW)
                out.addRoundRect(RectF(3.5f, 13.5f, 10.5f, 20.5f), 1.8f, 1.8f, Path.Direction.CW)
                out.addRoundRect(RectF(13.5f, 13.5f, 20.5f, 20.5f), 1.8f, 1.8f, Path.Direction.CW)
            }
            ImeIcon.ONE_HANDED -> {
                // Phone frame with left-docked mini keyboard block
                out.addRoundRect(RectF(3.5f, 3.5f, 20.5f, 20.5f), 2.5f, 2.5f, Path.Direction.CW)
                out.addRoundRect(RectF(5.5f, 10.5f, 15.5f, 18.2f), 1.4f, 1.4f, Path.Direction.CW)
                out.moveTo(17.8f, 12.2f); out.lineTo(17.8f, 16.4f)
            }
            ImeIcon.FLOATING_MODE -> {
                // Outer frame with elevated inner floating rounded keyboard card
                out.addRoundRect(RectF(3.0f, 3.5f, 21.0f, 20.5f), 2.6f, 2.6f, Path.Direction.CW)
                out.addRoundRect(RectF(6.0f, 7.2f, 18.0f, 15.2f), 1.8f, 1.8f, Path.Direction.CW)
                out.moveTo(9.5f, 17.8f); out.lineTo(14.5f, 17.8f)
            }
            ImeIcon.DOCK_BOTTOM -> {
                // Down arrow snapping floating card back to bottom dock line
                out.moveTo(12f, 4.5f); out.lineTo(12f, 14.5f)
                out.moveTo(8f, 10.8f); out.lineTo(12f, 14.8f); out.lineTo(16f, 10.8f)
                out.moveTo(4.5f, 19.2f); out.lineTo(19.5f, 19.2f)
            }
            ImeIcon.CHEVRON_DOWN -> {
                out.moveTo(6.5f, 9.2f)
                out.lineTo(12f, 14.8f)
                out.lineTo(17.5f, 9.2f)
            }
        }
    }
}

/**
 * Zero-allocation Canvas stamp for onDraw() inside KeyboardCanvasView / VoiceWaveCircleView.
 */
class CanvasIconStamp(icon: ImeIcon) {
    private val path = Path()

    init {
        ImeIconPaths.buildNormalizedPath(icon, path)
    }

    fun draw(canvas: Canvas, cx: Float, cy: Float, sizePx: Float, strokePaint: Paint) {
        val scale = sizePx / 24f
        if (scale <= 0f) return
        val prevStroke = strokePaint.strokeWidth
        strokePaint.strokeWidth = 2.0f
        canvas.save()
        canvas.translate(cx - sizePx * 0.5f, cy - sizePx * 0.5f)
        canvas.scale(scale, scale)
        canvas.drawPath(path, strokePaint)
        canvas.restore()
        strokePaint.strokeWidth = prevStroke
    }
}

/**
 * Lightweight tintable Drawable for TextView compound icons & ImageView toolbar buttons.
 */
class VectorIconDrawable(
    icon: ImeIcon,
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
        ImeIconPaths.buildNormalizedPath(icon, path)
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
        val b: Rect = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        val s = minOf(w, h) / 24f
        if (s <= 0f) return
        val prevStroke = paint.strokeWidth
        paint.strokeWidth = (prevStroke / s).coerceIn(1.5f, 2.6f)
        canvas.save()
        canvas.translate(b.left + (w - 24f * s) * 0.5f, b.top + (h - 24f * s) * 0.5f)
        canvas.scale(s, s)
        canvas.drawPath(path, paint)
        canvas.restore()
        paint.strokeWidth = prevStroke
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

package com.keyboardwander.settings

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.QuickFlickCatalog
import com.keyboardwander.ipc.ThemeCatalog

/**
 * Live 2x3 spatial diagram showing the user's current 5-Way Quick-Flick Cross assignments
 * (Center is always Cancel; Left/Up-Left/Up/Up-Right/Right are fully customizable).
 */
class FlickCrossPreviewCanvas(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private var palette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, false)
    private var prefs: KeyboardWanderPrefs = KeyboardWanderPrefs()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val chipBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val chipBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
    }
    private val centerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val keyBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 12f * density
        typeface = Typeface.DEFAULT_BOLD
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 10f * density
    }
    private val rect = RectF()

    fun updateState(newPrefs: KeyboardWanderPrefs, newPalette: ImeThemePalette) {
        prefs = newPrefs
        palette = newPalette
        bgPaint.color = newPalette.imeBg
        chipBgPaint.color = newPalette.imeCandidateBg
        chipBorderPaint.color = newPalette.appBorder
        centerBgPaint.color = newPalette.candPrimaryBg
        keyBgPaint.color = newPalette.fnKeyBg
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, (204f * density).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, 14f * density, 14f * density, bgPaint)

        val chipW = ((w - 44f * density) / 3f).coerceIn(72f * density, 108f * density)
        val chipH = 32f * density
        val gap = 7f * density
        val cx = w * 0.5f
        val row1Top = 16f * density
        val row2Top = row1Top + chipH + gap
        val row3Top = row2Top + chipH + gap
        val r = 16f * density

        fun drawChip(left: Float, top: Float, arrow: String, actionId: String, isCenter: Boolean = false, warnHint: Boolean = false) {
            val disabled = !isCenter && actionId == QuickFlickCatalog.ACTION_NONE
            rect.set(left, top, left + chipW, top + chipH)
            if (isCenter) {
                canvas.drawRoundRect(rect, r, r, centerBgPaint)
                labelPaint.color = palette.candPrimaryText
                val ty = rect.centerY() - (labelPaint.descent() + labelPaint.ascent()) * 0.5f
                canvas.drawText(AppI18n.t("guide.diag.cancel_default", "✕ 取消（預設）"), rect.centerX(), ty, labelPaint)
            } else {
                chipBgPaint.alpha = if (disabled) 110 else 255
                canvas.drawRoundRect(rect, r, r, chipBgPaint)
                canvas.drawRoundRect(rect, r, r, chipBorderPaint)
                labelPaint.color = when {
                    warnHint -> palette.warnText
                    disabled -> palette.keySubText
                    else -> palette.keyMainText
                }
                val txt = if (warnHint && disabled) {
                    AppI18n.tf("guide.diag.not_recommended", "{arrow} 不建議", "arrow" to arrow)
                } else {
                    "$arrow ${QuickFlickCatalog.shortLabelFor(actionId)}"
                }
                val ty = rect.centerY() - (labelPaint.descent() + labelPaint.ascent()) * 0.5f
                canvas.drawText(txt, rect.centerX(), ty, labelPaint)
            }
        }

        // Row 1: ↖ | ↑ | ↗
        drawChip(cx - chipW * 1.5f - gap, row1Top + 3f * density, "↖", prefs.flickUpLeft)
        drawChip(cx - chipW * 0.5f, row1Top - 2f * density, "↑", prefs.flickUp)
        drawChip(cx + chipW * 0.5f + gap, row1Top + 3f * density, "↗", prefs.flickUpRight)

        // Row 2: ← | ✕ 取消 | →
        drawChip(cx - chipW * 1.5f - gap, row2Top + 3f * density, "←", prefs.flickLeft)
        drawChip(cx - chipW * 0.5f, row2Top + 3f * density, "", "", isCenter = true)
        drawChip(cx + chipW * 0.5f + gap, row2Top + 3f * density, "→", prefs.flickRight)

        // Row 3: ↙ (warning hint) | ↓ | ↘
        drawChip(cx - chipW * 1.5f - gap, row3Top + 3f * density, "↙", prefs.flickDownLeft, warnHint = true)
        drawChip(cx - chipW * 0.5f, row3Top + 3f * density, "↓", prefs.flickDown)
        drawChip(cx + chipW * 0.5f + gap, row3Top + 3f * density, "↘", prefs.flickDownRight)

        // Anchor [123] keycap below 3x3 grid
        val kw = 58f * density
        val kh = 30f * density
        val ky = row3Top + chipH + 12f * density
        rect.set(cx - kw * 0.5f, ky, cx + kw * 0.5f, ky + kh)
        canvas.drawRoundRect(rect, 6f * density, 6f * density, keyBgPaint)
        canvas.drawRoundRect(rect, 6f * density, 6f * density, chipBorderPaint)
        labelPaint.color = palette.keyMainText
        val kyText = rect.centerY() - (labelPaint.descent() + labelPaint.ascent()) * 0.5f
        canvas.drawText("123 +", rect.centerX(), kyText, labelPaint)

        subPaint.color = palette.keySubText
        canvas.drawText(AppI18n.t("guide.diag.cross_note", "8 方向皆可自訂（↙ 左下不建議但仍可設定）· 中央固定取消"), cx, h - 7f * density, subPaint)
    }
}

enum class GestureGuideKind {
    FLICK_CROSS,
    SPACE_TRACKPAD,
    BACKSPACE_SWIPE,
    KEY_FLICK_TRAD_SIMP,
    FULLSCREEN_HANDWRITING,
    INCOGNITO_AND_RESIZE,
}

/**
 * Compact vector mini-diagram rendered natively on Canvas (follows all 22 themes, zero bitmap bloat).
 */
class GestureMiniDiagramView(
    context: Context,
    private val kind: GestureGuideKind,
) : View(context) {
    private val density = resources.displayMetrics.density
    private var palette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, false)

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tilePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val softAccentPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 2f * density
    }
    private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        pathEffect = DashPathEffect(floatArrayOf(5f * density, 4f * density), 0f)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 11f * density
        typeface = Typeface.DEFAULT_BOLD
    }
    private val rect = RectF()
    private val badgeRect = RectF()
    private val path = Path()

    fun applyTheme(p: ImeThemePalette) {
        palette = p
        bgPaint.color = p.imeBg
        tilePaint.color = p.keyBg
        accentPaint.color = p.accentBg
        softAccentPaint.color = p.candPrimaryBg
        strokePaint.color = p.accentBg
        dashPaint.color = p.accentBg
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension((104f * density).toInt(), (74f * density).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, 10f * density, 10f * density, bgPaint)

        when (kind) {
            GestureGuideKind.FLICK_CROSS -> {
                // Mini 5-way directional pills around [123]
                val cx = w * 0.5f
                val ky = h - 22f * density
                rect.set(cx - 18f * density, ky, cx + 18f * density, ky + 16f * density)
                canvas.drawRoundRect(rect, 4f * density, 4f * density, tilePaint)
                textPaint.color = palette.keyMainText
                textPaint.textSize = 9.5f * density
                canvas.drawText("123", cx, rect.centerY() + 3.5f * density, textPaint)

                // Active up-arrow pill
                rect.set(cx - 16f * density, 8f * density, cx + 16f * density, 24f * density)
                canvas.drawRoundRect(rect, 8f * density, 8f * density, accentPaint)
                textPaint.color = palette.accentText
                canvas.drawText(AppI18n.t("guide.diag.up_voice", "↑ 語音"), cx, rect.centerY() + 3.5f * density, textPaint)

                // Side muted chips
                rect.set(8f * density, 28f * density, 34f * density, 42f * density)
                canvas.drawRoundRect(rect, 7f * density, 7f * density, softAccentPaint)
                rect.set(w - 34f * density, 28f * density, w - 8f * density, 42f * density)
                canvas.drawRoundRect(rect, 7f * density, 7f * density, softAccentPaint)

                canvas.drawLine(cx, ky - 2f * density, cx, 26f * density, strokePaint)
            }

            GestureGuideKind.SPACE_TRACKPAD -> {
                // Dimmed tiles + 4-way cursor arrows + highlighted Spacebar
                val pad = 8f * density
                rect.set(pad, 10f * density, w - pad, 44f * density)
                canvas.drawRoundRect(rect, 6f * density, 6f * density, softAccentPaint)
                val cx = w * 0.5f
                val cy = 27f * density
                canvas.drawLine(cx - 14f * density, cy, cx + 14f * density, cy, strokePaint)
                canvas.drawLine(cx, cy - 11f * density, cx, cy + 11f * density, strokePaint)

                rect.set(16f * density, 50f * density, w - 16f * density, 66f * density)
                canvas.drawRoundRect(rect, 5f * density, 5f * density, accentPaint)
                textPaint.color = palette.accentText
                textPaint.textSize = 9.5f * density
                canvas.drawText(AppI18n.t("guide.diag.space_arrows", "←  空白鍵  →"), cx, rect.centerY() + 3.5f * density, textPaint)
            }

            GestureGuideKind.BACKSPACE_SWIPE -> {
                // Highlighted words being selected + swipe-left arrow from [⌫]
                rect.set(10f * density, 14f * density, 62f * density, 32f * density)
                canvas.drawRoundRect(rect, 5f * density, 5f * density, softAccentPaint)
                textPaint.color = palette.candPrimaryText
                textPaint.textSize = 10f * density
                canvas.drawText(AppI18n.t("guide.diag.word_select", "整詞選取"), rect.centerX(), rect.centerY() + 3.5f * density, textPaint)

                rect.set(w - 34f * density, 44f * density, w - 8f * density, 64f * density)
                canvas.drawRoundRect(rect, 5f * density, 5f * density, accentPaint)
                textPaint.color = palette.accentText
                canvas.drawText("⌫", rect.centerX(), rect.centerY() + 3.5f * density, textPaint)

                val ay = 54f * density
                canvas.drawLine(w - 38f * density, ay, 18f * density, ay, strokePaint)
                canvas.drawLine(25f * density, ay - 5f * density, 18f * density, ay, strokePaint)
                canvas.drawLine(25f * density, ay + 5f * density, 18f * density, ay, strokePaint)
            }

            GestureGuideKind.KEY_FLICK_TRAD_SIMP -> {
                // Left: keycap with WYSIWYG flick-up arrow toward top-right 1 (+ permissive down); Right: [中/En] with [簡]
                rect.set(10f * density, 16f * density, 44f * density, 52f * density)
                canvas.drawRoundRect(rect, 6f * density, 6f * density, tilePaint)
                textPaint.color = palette.keyMainText
                textPaint.textSize = 13f * density
                canvas.drawText("ㄅ", rect.centerX() - 3f * density, rect.centerY() + 5f * density, textPaint)
                textPaint.color = palette.accentBg
                textPaint.textSize = 9f * density
                canvas.drawText("1", rect.right - 6f * density, rect.top + 11f * density, textPaint)
                // Upward arrow above keycap (WYSIWYG top-right -> swipe UP)
                canvas.drawLine(rect.centerX(), 13f * density, rect.centerX(), 4f * density, strokePaint)
                canvas.drawLine(rect.centerX() - 3.5f * density, 7.5f * density, rect.centerX(), 4f * density, strokePaint)
                canvas.drawLine(rect.centerX() + 3.5f * density, 7.5f * density, rect.centerX(), 4f * density, strokePaint)
                // Downward arrow below keycap (permissive down / bottom-right flick)
                canvas.drawLine(rect.centerX(), 55f * density, rect.centerX(), 64f * density, strokePaint)
                canvas.drawLine(rect.centerX() - 3.5f * density, 60.5f * density, rect.centerX(), 64f * density, strokePaint)
                canvas.drawLine(rect.centerX() + 3.5f * density, 60.5f * density, rect.centerX(), 64f * density, strokePaint)

                rect.set(54f * density, 14f * density, w - 10f * density, 50f * density)
                canvas.drawRoundRect(rect, 6f * density, 6f * density, tilePaint)
                textPaint.color = palette.keyMainText
                textPaint.textSize = 10f * density
                canvas.drawText("中/En", rect.centerX(), rect.centerY() + 6f * density, textPaint)
                val bx = rect.right - 16f * density
                val by = rect.top + 2f * density
                badgeRect.set(bx, by, rect.right - 2f * density, by + 13f * density)
                canvas.drawRoundRect(badgeRect, 3f * density, 3f * density, accentPaint)
                textPaint.color = palette.accentText
                textPaint.textSize = 8.5f * density
                canvas.drawText("簡", badgeRect.centerX(), badgeRect.centerY() + 3f * density, textPaint)
            }

            GestureGuideKind.FULLSCREEN_HANDWRITING -> {
                // Full dashed writing area + flowing ink stroke + compact bottom strip
                rect.set(8f * density, 8f * density, w - 8f * density, 46f * density)
                canvas.drawRoundRect(rect, 6f * density, 6f * density, dashPaint)
                path.reset()
                path.moveTo(24f * density, 22f * density)
                path.quadTo(44f * density, 12f * density, 52f * density, 28f * density)
                path.quadTo(62f * density, 40f * density, 78f * density, 20f * density)
                canvas.drawPath(path, strokePaint)

                rect.set(8f * density, 52f * density, w - 34f * density, 66f * density)
                canvas.drawRoundRect(rect, 4f * density, 4f * density, tilePaint)
                rect.set(w - 30f * density, 52f * density, w - 8f * density, 66f * density)
                canvas.drawRoundRect(rect, 4f * density, 4f * density, accentPaint)
                textPaint.color = palette.accentText
                textPaint.textSize = 10f * density
                canvas.drawText("⤢", rect.centerX(), rect.centerY() + 3.5f * density, textPaint)
            }

            GestureGuideKind.INCOGNITO_AND_RESIZE -> {
                // Resize dashed frame with top handle + incognito pill
                rect.set(10f * density, 16f * density, w - 10f * density, 62f * density)
                canvas.drawRoundRect(rect, 6f * density, 6f * density, tilePaint)
                canvas.drawRoundRect(rect, 6f * density, 6f * density, dashPaint)
                val cx = w * 0.5f
                rect.set(cx - 16f * density, 9f * density, cx + 16f * density, 22f * density)
                canvas.drawRoundRect(rect, 6f * density, 6f * density, accentPaint)
                textPaint.color = palette.accentText
                textPaint.textSize = 9f * density
                canvas.drawText(AppI18n.t("guide.diag.resize_handle", "≡ 調高"), cx, rect.centerY() + 3f * density, textPaint)

                textPaint.color = palette.keyMainText
                textPaint.textSize = 10.5f * density
                canvas.drawText(AppI18n.t("guide.diag.incognito_note", "隱身 · 零學習"), cx, 44f * density, textPaint)
            }
        }
    }
}

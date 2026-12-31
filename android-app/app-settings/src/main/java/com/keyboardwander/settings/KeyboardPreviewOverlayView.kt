package com.keyboardwander.settings

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.ThemeCatalog

/**
 * 100% touch-through, real-scale translucent live preview overlay of the Keyboard-Wander keyboard
 * pinned to the bottom of SettingsActivity.
 *
 * Updates at 60fps as the user switches themes or drags height, bottom offset, key font scale,
 * candidate font size, or toggles the permanent 1-0 number row, using exact :ime metrics and tokens.
 */
class KeyboardPreviewOverlayView(context: Context) : View(context) {

    private var prefs: KeyboardWanderPrefs = KeyboardWanderPrefs()
    private var palette: ImeThemePalette = ThemeCatalog.resolve(
        ThemeCatalog.SYSTEM_AUTO_ID,
        isSystemDark = isSystemDarkMode(),
    )
    private var systemNavBottomPx: Int = 0

    private val density = resources.displayMetrics.density
    private val spDensity = resources.displayMetrics.scaledDensity
    private val shadowOffsetPx = 1.2f * density

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val toolbarPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val candBarPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val candCardPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val candTopPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val keyShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fnPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val enterPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bsPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spacerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spacerBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        pathEffect = DashPathEffect(floatArrayOf(8f * density, 5f * density), 0f)
    }
    private val topEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 2f * density
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT
        typeface = Typeface.DEFAULT_BOLD
    }
    private val spacerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 12f * density
        typeface = Typeface.DEFAULT_BOLD
    }
    var onDismissRequested: (() -> Unit)? = null

    private val rect = RectF()
    private val shadowRect = RectF()
    private val closeBtnRect = RectF()
    private val closeHitRect = RectF()
    private val closeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val closeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 2.0f * density
    }
    private var trackingCloseTap: Boolean = false

    init {
        isClickable = false
        isFocusable = false
        alpha = 0.72f
        applyPalette(palette)
    }

    private fun isSystemDarkMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun applyPalette(p: ImeThemePalette) {
        palette = p
        bgPaint.color = p.imeBg
        toolbarPaint.color = p.imeToolbarBg
        candBarPaint.color = p.imeCandidateBg
        candCardPaint.color = if (p.isDark) p.keyBg else p.appBg
        candTopPaint.color = p.candPrimaryBg
        keyShadowPaint.color = p.keyShadow
        keyPaint.color = p.keyBg
        fnPaint.color = p.fnKeyBg
        enterPaint.color = p.accentBg
        bsPaint.color = p.fnKeyBg
        spacerPaint.color = p.warnBg
        spacerBorderPaint.color = p.warnText
        topEdgePaint.color = p.accentBg
        spacerTextPaint.color = p.warnText
        closeBgPaint.color = p.accentBg
        closeStrokePaint.color = p.accentText
    }

    override fun onTouchEvent(event: MotionEvent?): Boolean {
        val ev = event ?: return false
        if (onDismissRequested == null || closeHitRect.isEmpty) return false
        return when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                trackingCloseTap = closeHitRect.contains(ev.x, ev.y)
                trackingCloseTap
            }
            MotionEvent.ACTION_MOVE -> trackingCloseTap
            MotionEvent.ACTION_UP -> {
                val hit = trackingCloseTap && closeHitRect.contains(ev.x, ev.y)
                trackingCloseTap = false
                if (hit) {
                    onDismissRequested?.invoke()
                }
                hit
            }
            MotionEvent.ACTION_CANCEL -> {
                val wasTracking = trackingCloseTap
                trackingCloseTap = false
                wasTracking
            }
            else -> false
        }
    }

    fun updatePreview(newPrefs: KeyboardWanderPrefs, resolvedPalette: ImeThemePalette? = null) {
        prefs = newPrefs
        val targetPalette = resolvedPalette ?: ThemeCatalog.resolve(newPrefs.themeId, isSystemDarkMode())
        applyPalette(targetPalette)
        requestLayout()
        invalidate()
    }

    fun setSystemNavBottomPx(px: Int) {
        if (systemNavBottomPx != px) {
            systemNavBottomPx = px
            requestLayout()
            invalidate()
        }
    }

    private fun dp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    private fun computeSectionsPx(): IntArray {
        val headerH = if (prefs.showTopToolbar) dp(44f).toInt() else 0
        val candH = dp((prefs.candidateFontSp * 2.0f + 14f).coerceIn(44f, 82f)).toInt()
        val rowCount = if (prefs.numberRowZhuyin) 6 else 5
        val baseRowDp = if (rowCount >= 6) 43f else 48f
        val scale = prefs.heightPercent / 100f
        val kbH = rowCount * (baseRowDp * scale * density).toInt() + (10f * density).toInt()
        val spacerH = maxOf(systemNavBottomPx, (prefs.bottomOffsetDp * density).toInt())
        return intArrayOf(headerH, candH, kbH, spacerH)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val s = computeSectionsPx()
        val totalH = s[0] + s[1] + s[2] + s[3]
        setMeasuredDimension(w, totalH)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        if (w <= 0f) return
        val s = computeSectionsPx()
        val headerH = s[0].toFloat()
        val candH = s[1].toFloat()
        val kbH = s[2].toFloat()
        val spacerH = s[3].toFloat()

        var y = 0f

        // 1. Top Toolbar (44dp when enabled)
        if (headerH > 0f) {
            canvas.drawRect(0f, y, w, y + headerH, toolbarPaint)
            canvas.drawLine(0f, y + density, w, y + density, topEdgePaint)
            textPaint.textSize = 12f * density
            textPaint.color = palette.keySubText
            val tbTextY = y + headerH * 0.5f - (textPaint.descent() + textPaint.ascent()) * 0.5f
            canvas.drawText(
                AppI18n.tf(
                    "preview.toolbar_summary",
                    "{name}  ·  高度 {h}%  ·  字體 {f}%  ·  抬高 {b}dp",
                    "name" to ThemeCatalog.localizedName(palette),
                    "h" to prefs.heightPercent,
                    "f" to prefs.fontScalePercent,
                    "b" to prefs.bottomOffsetDp,
                ),
                (w - dp(36f)) * 0.5f,
                tbTextY,
                textPaint,
            )
            y += headerH
        } else {
            canvas.drawLine(0f, y + density, w, y + density, topEdgePaint)
        }

        // 2. Candidate Card Strip (exact candidateFontSp height!)
        canvas.drawRect(0f, y, w, y + candH, candBarPaint)
        val edgeDp = prefs.sideEdgePaddingDp.coerceIn(0, 20)
        val barSidePx = maxOf(dp(6f), dp(2.5f + edgeDp))
        val candSamples = listOf(
            AppI18n.t("preview.cand.1", "繁體"),
            AppI18n.t("preview.cand.2", "好"),
            AppI18n.t("preview.cand.3", "用"),
            AppI18n.t("preview.cand.4", "漫遊"),
            AppI18n.t("preview.cand.5", "謝謝"),
        )
        val hPad = dp((prefs.candidateFontSp * 0.65f).coerceIn(10f, 22f))
        val minCardW = dp((prefs.candidateFontSp * 2.55f).coerceIn(46f, 88f))
        val gap = dp(6f)
        var cx = barSidePx
        val cardTop = y + dp(4f)
        val cardBottom = y + candH - dp(4f)
        candSamples.forEachIndexed { i, word ->
            val isTop = i == 0
            textPaint.textSize = (if (isTop) (prefs.candidateFontSp + 1f).coerceAtMost(33f) else prefs.candidateFontSp.toFloat()) * spDensity
            val cardW = maxOf(minCardW, textPaint.measureText(word) + hPad * 2f)
            if (cx < w - barSidePx) {
                rect.set(cx, cardTop, (cx + cardW).coerceAtMost(w - barSidePx), cardBottom)
                val pillR = (cardBottom - cardTop) * 0.5f
                canvas.drawRoundRect(rect, pillR, pillR, if (isTop) candTopPaint else candCardPaint)
                textPaint.color = if (isTop) palette.candPrimaryText else palette.keyMainText
                val ty = rect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f
                canvas.drawText(word, rect.centerX(), ty, textPaint)
            }
            cx += cardW + gap
        }
        y += candH

        // 3. Keyboard Body (exact 5 or 6 rows)
        canvas.drawRect(0f, y, w, y + kbH, bgPaint)
        val spaceSample = AppI18n.t("preview.key.space", "空白 / 一聲")
        val enterSample = AppI18n.t("preview.key.search", "搜尋")
        val rows = buildList {
            if (prefs.numberRowZhuyin) {
                add(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"))
            }
            add(listOf("ㄅ", "ㄉ", "ˇ", "ˋ", "ㄓ", "ˊ", "˙", "ㄚ", "ㄞ", "ㄢ", "ㄦ"))
            add(listOf("ㄆ", "ㄊ", "ㄍ", "ㄐ", "ㄔ", "ㄗ", "ㄧ", "ㄛ", "ㄟ", "ㄣ"))
            add(listOf("ㄇ", "ㄋ", "ㄎ", "ㄑ", "ㄕ", "ㄘ", "ㄨ", "ㄜ", "ㄠ", "ㄤ"))
            add(listOf("ㄈ", "ㄌ", "ㄏ", "ㄒ", "ㄖ", "ㄙ", "ㄩ", "ㄝ", "ㄡ", "ㄥ", "⌫"))
            add(listOf("中/En", "123", "，", spaceSample, "。", enterSample))
        }
        val padLeft = dp(2.5f + edgeDp + prefs.sideMarginLeftDp.coerceIn(0, 90))
        val padRight = dp(2.5f + edgeDp + prefs.sideMarginRightDp.coerceIn(0, 90))
        val padY = 4f * density
        val kGap = prefs.keyGapDp.coerceIn(0, 10) * density
        val rGap = prefs.rowGapDp.coerceIn(0, 12) * density
        val rowH = ((kbH - padY * 2f - rGap * (rows.size - 1)) / rows.size).coerceAtLeast(1f)
        val fontScale = prefs.fontScalePercent / 100f
        val subScale = prefs.subLabelScalePercent.coerceIn(70, 160) / 100f
        val corner = prefs.keyCornerRadiusDp.coerceIn(0, 14) * density
        val topSubSymbols = arrayOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "")
        subTextPaint.color = palette.keySubText

        rows.forEachIndexed { rIdx, row ->
            val weights = if (rIdx == rows.lastIndex) {
                floatArrayOf(1.32f, 1.42f, 1.12f, 3.75f, 1.12f, 2.15f)
            } else if (rIdx == rows.lastIndex - 1) {
                FloatArray(row.size) { i -> if (i == row.lastIndex) 1.75f else 1f }
            } else {
                FloatArray(row.size) { 1f }
            }
            val totalW = weights.sum()
            val usableW = (w - padLeft - padRight - kGap * (row.size - 1)).coerceAtLeast(1f)
            val unitW = usableW / totalW
            val top = y + padY + rIdx * (rowH + rGap)
            val bottom = top + rowH
            var kx = padLeft
            row.forEachIndexed { cIdx, lbl ->
                val kw = unitW * weights[cIdx]
                rect.set(kx, top, kx + kw, bottom)
                val isBs = lbl == "⌫"
                val isEnter = (rIdx == rows.lastIndex && cIdx == row.lastIndex)
                val isFn = lbl == "123" || lbl == "中/En"
                if (!isEnter) {
                    shadowRect.set(rect.left, rect.top + shadowOffsetPx, rect.right, rect.bottom + shadowOffsetPx)
                    canvas.drawRoundRect(shadowRect, corner, corner, keyShadowPaint)
                }
                val p = when {
                    isEnter -> enterPaint
                    isBs -> bsPaint
                    isFn -> fnPaint
                    else -> keyPaint
                }
                canvas.drawRoundRect(rect, corner, corner, p)
                textPaint.color = if (isEnter) palette.accentText else palette.keyMainText
                textPaint.textSize = when {
                    isBs -> 21f * fontScale * density
                    isEnter -> 15.5f * fontScale * density
                    lbl.length <= 1 -> 17.5f * fontScale * density
                    else -> 12.5f * fontScale * density
                }
                val ty = rect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f
                canvas.drawText(lbl, rect.centerX(), ty, textPaint)
                val symRowIdx = if (prefs.numberRowZhuyin) rIdx - 1 else rIdx
                if (symRowIdx == 0 && cIdx in topSubSymbols.indices && topSubSymbols[cIdx].isNotEmpty()) {
                    val baseSubDp = (8.5f + (fontScale - 1f) * 2.5f).coerceIn(8.0f, 10.2f)
                    val maxSubPx = (rect.height() * 0.38f).coerceAtLeast(10f * density)
                    subTextPaint.textSize = (baseSubDp * subScale * density).coerceIn(6.5f * density, minOf(15.5f * density, maxSubPx))
                    canvas.drawText(
                        topSubSymbols[cIdx],
                        rect.right - 2.2f * density,
                        rect.top + subTextPaint.textSize + 1.2f * density,
                        subTextPaint,
                    )
                }
                kx += kw + kGap
            }
        }
        y += kbH

        // 4. Bottom Offset Clearance Band
        if (spacerH > 0f) {
            canvas.drawRect(0f, y, w, y + spacerH, spacerPaint)
            rect.set(dp(4f), y + dp(2f), w - dp(4f), y + spacerH - dp(2f))
            canvas.drawRect(rect, spacerBorderPaint)
            val ty = y + spacerH * 0.5f - (spacerTextPaint.descent() + spacerTextPaint.ascent()) * 0.5f
            canvas.drawText(
                AppI18n.tf("preview.bottom_lift", "底部抬高 {dp} dp（避開系統導覽列）", "dp" to prefs.bottomOffsetDp),
                w * 0.5f,
                ty,
                spacerTextPaint,
            )
        }

        // 5. Top-right one-tap close button (drawn last so it always sits above toolbar/candidates)
        val btnSize = dp(28f)
        val btnRight = w - dp(8f)
        val btnTop = if (headerH > 0f) (headerH - btnSize) * 0.5f else dp(6f)
        closeBtnRect.set(btnRight - btnSize, btnTop, btnRight, btnTop + btnSize)
        val hitPad = dp(10f)
        closeHitRect.set(
            (closeBtnRect.left - hitPad).coerceAtLeast(0f),
            (closeBtnRect.top - hitPad).coerceAtLeast(0f),
            (closeBtnRect.right + hitPad).coerceAtMost(w),
            closeBtnRect.bottom + hitPad,
        )
        canvas.drawOval(closeBtnRect, closeBgPaint)
        val closeCx = closeBtnRect.centerX()
        val closeCy = closeBtnRect.centerY()
        val closeHalf = dp(5f)
        canvas.drawLine(closeCx - closeHalf, closeCy - closeHalf, closeCx + closeHalf, closeCy + closeHalf, closeStrokePaint)
        canvas.drawLine(closeCx + closeHalf, closeCy - closeHalf, closeCx - closeHalf, closeCy + closeHalf, closeStrokePaint)
    }
}

package com.keyboardwander.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View
import kotlin.math.ceil
import kotlin.math.max

/**
 * Pure parser and layout sizing math for authentic Taiwanese vertical Bopomofo ruby annotations
 * displayed to the right of a Chinese character (top-to-bottom symbols, neutral tone `˙` at top,
 * tones `ˊ ˇ ˋ` beside the bottom symbol).
 */
internal object BopomofoRubyLayout {

    data class ParsedRuby(
        val symbols: List<Char>,
        val neutralTone: Boolean,
        val sideTone: Char?, // 'ˊ', 'ˇ', 'ˋ', or null
    )

    fun isBopomofoSymbol(ch: Char): Boolean = ch in '\u3105'..'\u312F'

    fun isToneMark(ch: Char): Boolean = ch == 'ˊ' || ch == 'ˇ' || ch == 'ˋ' || ch == '˙'

    /**
     * Parses a Bopomofo syllable reading (supporting both leading `˙ㄉㄜ` and trailing `ㄉㄜ˙`
     * neutral-tone forms from McBopomofo/data.txt). Returns null for non-Bopomofo strings (e.g. Pinyin).
     */
    fun parse(reading: String): ParsedRuby? {
        val s = reading.trim()
        if (s.isEmpty()) return null
        val syms = ArrayList<Char>(3)
        var neutral = false
        var sideTone: Char? = null
        for (ch in s) {
            when {
                isBopomofoSymbol(ch) -> syms.add(ch)
                ch == '˙' -> neutral = true
                ch == 'ˊ' || ch == 'ˇ' || ch == 'ˋ' -> sideTone = ch
                else -> return null
            }
        }
        if (syms.isEmpty()) return null
        return ParsedRuby(
            symbols = syms,
            neutralTone = neutral,
            sideTone = if (neutral) null else sideTone,
        )
    }

    fun isBopomofoReading(reading: String): Boolean = parse(reading) != null

    /**
     * Computes exact CandidateBar height in pixels so single-line cards, right-side Taiwanese
     * vertical Bopomofo ruby cards, and bottom Pinyin sub-label cards NEVER clip at any
     * candidateFontSp (14..32) or system fontScale (including Xiaomi HyperOS enlarged fonts).
     */
    fun recommendedBarHeightPx(
        candidateFontSp: Int,
        twoRowMode: Boolean,
        hasVerticalRuby: Boolean,
        hasBottomSubLabel: Boolean,
        density: Float,
        scaledDensity: Float,
    ): Int {
        val sp = candidateFontSp.coerceIn(14, 32)
        val effScale = (scaledDensity / density.coerceAtLeast(0.5f)).coerceIn(0.85f, 1.45f)
        val mainFontPx = (sp + 1f).coerceAtMost(33f) * density * effScale
        val baseSinglePx = ((sp * 1.55f + 7f).coerceIn(34f, 64f)) * density
        var singlePx = max(baseSinglePx, mainFontPx * 1.32f + 10f * density)

        if (hasVerticalRuby) {
            val rubySp = rubySymbolSpFor(sp)
            val rubyPx = rubySp * density * effScale.coerceAtMost(1.30f)
            // Vertical ruby holds up to 3 stacked Bopomofo symbols (+ optional neutral-tone dot at top)
            // plus bar vertical padding (4dp) + card vertical padding (4dp) + safety margin (4dp).
            val rubyStackPx = rubyPx * 3.65f + 12f * density
            singlePx = max(singlePx, rubyStackPx)
        }
        if (hasBottomSubLabel) {
            val mainSubPx = (sp * 0.86f).coerceAtLeast(14f) * density * effScale
            val subPx = (sp * 0.46f).coerceIn(9.5f, 12.5f) * density * effScale
            val stackedPx = mainSubPx * 1.28f + subPx * 1.34f + 14f * density
            singlePx = max(singlePx, stackedPx)
        }

        val totalPx = if (twoRowMode) {
            max(singlePx * 1.82f, 68f * density).coerceAtMost(128f * density)
        } else {
            singlePx
        }
        return ceil(totalPx).toInt()
    }

    fun rubySymbolSpFor(candidateFontSp: Int): Float =
        (candidateFontSp * 0.45f).coerceIn(8.5f, 12.5f)
}

/**
 * Lightweight zero-allocation Canvas View rendering Taiwanese vertical Bopomofo to the right of a
 * Chinese character:
 *   - 1–3 Bopomofo symbols stacked cleanly top-to-bottom
 *   - Neutral tone `˙` centered directly above the top symbol
 *   - Tones `ˊ`, `ˇ`, `ˋ` placed neatly to the right of the bottom symbol
 */
internal class VerticalBopomofoView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT
    }
    private val charBuf = CharArray(1)

    private var parsed: BopomofoRubyLayout.ParsedRuby? = null
    private var symbolSizePx: Float = 9.5f * density

    fun bind(ruby: BopomofoRubyLayout.ParsedRuby?, textSizePx: Float, color: Int) {
        val changedSize = kotlin.math.abs(symbolSizePx - textSizePx) > 0.5f
        val changedRuby = parsed != ruby
        parsed = ruby
        symbolSizePx = textSizePx
        paint.textSize = textSizePx
        paint.color = color
        if (changedRuby || changedSize) {
            requestLayout()
        }
        invalidate()
    }

    fun setTextColor(color: Int) {
        if (paint.color != color) {
            paint.color = color
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val r = parsed
        if (r == null) {
            setMeasuredDimension(0, 0)
            return
        }
        val symPx = symbolSizePx
        val stepPx = symPx * 1.02f
        val dotExtraPx = if (r.neutralTone) symPx * 0.52f else 0f
        val colW = symPx * 1.08f
        val toneW = if (r.sideTone != null) symPx * 0.72f else 0f
        val desiredW = ceil(colW + toneW + 2f * density).toInt()
        val desiredH = ceil(r.symbols.size * stepPx + dotExtraPx + 2f * density).toInt()
        setMeasuredDimension(
            resolveSize(desiredW, widthMeasureSpec),
            resolveSize(desiredH, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        val r = parsed ?: return
        val syms = r.symbols
        if (syms.isEmpty()) return

        val symPx = symbolSizePx
        paint.textSize = symPx
        val stepPx = symPx * 1.02f
        val dotH = if (r.neutralTone) symPx * 0.52f else 0f
        val totalStackH = dotH + syms.size * stepPx

        val startTop = (height - totalStackH) * 0.5f
        val colW = symPx * 1.08f
        val symCenterX = 1f * density + colW * 0.5f
        val baselineShift = -(paint.descent() + paint.ascent()) * 0.5f

        var cursorTop = startTop
        if (r.neutralTone) {
            charBuf[0] = '˙'
            val dotCy = cursorTop + dotH * 0.62f
            canvas.drawText(charBuf, 0, 1, symCenterX, dotCy + baselineShift, paint)
            cursorTop += dotH
        }

        var lastSymCy = cursorTop + stepPx * 0.5f
        for (i in syms.indices) {
            val cy = cursorTop + i * stepPx + stepPx * 0.5f
            charBuf[0] = syms[i]
            canvas.drawText(charBuf, 0, 1, symCenterX, cy + baselineShift, paint)
            lastSymCy = cy
        }

        val tone = r.sideTone
        if (tone != null) {
            charBuf[0] = tone
            val toneX = symCenterX + symPx * 0.74f
            // Authentic Taiwanese placement: tone mark sits neatly to the right of the last symbol
            // (slightly raised for crisp visual balance with ˊ / ˇ / ˋ glyphs).
            val toneY = lastSymCy - symPx * 0.04f + baselineShift
            canvas.drawText(charBuf, 0, 1, toneX, toneY, paint)
        }
    }
}

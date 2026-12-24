package com.keyboardwander.ime

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.ThemeCatalog

/**
 * Full-width candidate & next-word recommendation card strip (zero Jetpack Compose, zero Emoji).
 * Supports single-row, two-row (Compact Voice Mode), trackpad banner, and clear-all confirm bar.
 */
class CandidateBarView(context: Context) : LinearLayout(context) {

    interface Listener {
        fun onCandidateClick(index: Int)
        fun onCandidateLongClick(index: Int, phrase: String): Boolean = false
        fun onConfirmClearAll()
        fun onCancelClearAll()
    }

    var listener: Listener? = null
    var onContentChanged: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val strokePx = 1.85f * density
    private var palette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, isSystemDark = false)

    private val moveIcon: VectorIconDrawable
    private val warnIcon: VectorIconDrawable
    private val trashIcon: VectorIconDrawable

    private val trackpadBanner: TextView
    private val clearAllConfirmBar: LinearLayout
    private val clearAllMsg: TextView
    private val clearAllConfirmBtn: TextView
    private val clearAllCancelBtn: TextView
    private val candScroll: HorizontalScrollView
    private val candStack: LinearLayout
    private val candRowTop: LinearLayout
    private val candRowBottom: LinearLayout

    private data class CardSlot(
        val container: LinearLayout,
        val textCol: LinearLayout,
        val mainTv: TextView,
        val subTv: TextView,
        val rubyView: VerticalBopomofoView,
        val bg: GradientDrawable,
        var lastBgColor: Int = Color.TRANSPARENT,
        var lastMainTextSizePx: Float = -1f,
        var lastSubTextSizePx: Float = -1f,
    )

    private val topSlots = ArrayList<CardSlot>(24)
    private val bottomSlots = ArrayList<CardSlot>(16)
    private var colCardDefaultBg = palette.candPrimaryBg
    private var colCardNormalBg = palette.appBg
    private var colCardDefaultFg = palette.candPrimaryText
    private var colCardNormalFg = palette.keyMainText
    private var colCardSubFg = palette.keySubText

    private val sharedCardClick = OnClickListener { v ->
        val idx = (v.tag as? Int) ?: return@OnClickListener
        listener?.onCandidateClick(idx)
    }

    private val sharedCardLongClick = OnLongClickListener { v ->
        val idx = (v.tag as? Int) ?: return@OnLongClickListener false
        val phrase = lastCandidates.getOrNull(idx) ?: return@OnLongClickListener false
        listener?.onCandidateLongClick(idx, phrase) ?: false
    }

    private var candidateFontSp: Int = 20
    private var twoRowMode: Boolean = false
    private var hasActiveVerticalRuby: Boolean = false
    private var hasActiveBottomSubLabel: Boolean = false
    private var lastCandidates: List<String> = emptyList()
    private var lastSubLabels: List<String> = emptyList()
    private var lastHighlightFirst: Boolean = false
    private var lastConfirmFirstCard: Boolean = false
    private var clearAllPromptVisible: Boolean = false

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(5f), dp(2f), dp(5f), dp(2f))

        moveIcon = VectorIconDrawable(ImeIcon.MOVE_ARROWS, dp(16f), palette.accentBg, strokePx)
        warnIcon = VectorIconDrawable(ImeIcon.WARNING, dp(16f), palette.warnText, strokePx)
        trashIcon = VectorIconDrawable(ImeIcon.TRASH, dp(14f), Color.WHITE, strokePx)

        trackpadBanner = TextView(context).apply {
            text = "拖曳手指可移動游標（支援上下左右）"
            gravity = Gravity.CENTER
            setCompoundDrawables(moveIcon, null, null, null)
            compoundDrawablePadding = dp(6f)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            visibility = View.GONE
        }

        clearAllMsg = TextView(context).apply {
            text = "確定要清空整篇文字？"
            setCompoundDrawables(warnIcon, null, null, null)
            compoundDrawablePadding = dp(6f)
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(4f), 0, dp(8f), 0)
        }
        clearAllConfirmBtn = TextView(context).apply {
            text = "確定刪除"
            setCompoundDrawables(trashIcon, null, null, null)
            compoundDrawablePadding = dp(4f)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12f), dp(4f), dp(12f), dp(4f))
            background = GradientDrawable().apply {
                setColor(0xFFC62828.toInt())
                cornerRadius = dp(7f).toFloat()
            }
            setOnClickListener {
                showClearAllConfirm(false)
                listener?.onConfirmClearAll()
            }
        }
        clearAllCancelBtn = TextView(context).apply {
            text = "取消"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12f), dp(4f), dp(12f), dp(4f))
            background = GradientDrawable().apply {
                cornerRadius = dp(7f).toFloat()
            }
            setOnClickListener {
                showClearAllConfirm(false)
                listener?.onCancelClearAll()
            }
        }

        clearAllConfirmBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            addView(clearAllMsg, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(
                clearAllConfirmBtn,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply { marginEnd = dp(6f) },
            )
            addView(clearAllCancelBtn, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        }

        candRowTop = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        candRowBottom = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        candStack = LinearLayout(context).apply {
            orientation = VERTICAL
            addView(candRowTop, LayoutParams(LayoutParams.WRAP_CONTENT, 0, 1f))
            addView(
                candRowBottom,
                LayoutParams(LayoutParams.WRAP_CONTENT, 0, 1f).apply { topMargin = dp(4f) },
            )
        }
        candScroll = ClampedHorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(candStack, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        }

        addView(trackpadBanner, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(clearAllConfirmBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(candScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        // Pre-warm candidate slots off the first-keystroke hot path
        val initCorner = dp(999f).toFloat()
        for (i in 0 until 20) {
            obtainSlot(candRowTop, topSlots, i, initCorner).container.visibility = View.GONE
        }

        applyTheme(palette)
    }

    fun applyTheme(newPalette: ImeThemePalette) {
        palette = newPalette
        setBackgroundColor(newPalette.imeCandidateBg)

        val bannerColor = if (newPalette.isDark) newPalette.candPrimaryText else newPalette.accentBg
        trackpadBanner.setTextColor(bannerColor)
        moveIcon.setIconColor(bannerColor)

        clearAllMsg.setTextColor(newPalette.warnText)
        warnIcon.setIconColor(newPalette.warnText)

        clearAllCancelBtn.setTextColor(newPalette.keyMainText)
        (clearAllCancelBtn.background as? GradientDrawable)?.setColor(newPalette.fnKeyBg)

        colCardDefaultBg = newPalette.candPrimaryBg
        colCardNormalBg = if (newPalette.isDark) newPalette.keyBg else newPalette.appBg
        colCardDefaultFg = newPalette.candPrimaryText
        colCardNormalFg = newPalette.keyMainText
        colCardSubFg = newPalette.keySubText

        for (slot in topSlots) {
            slot.subTv.setTextColor(colCardSubFg)
            slot.rubyView.setTextColor(colCardSubFg)
        }
        for (slot in bottomSlots) {
            slot.subTv.setTextColor(colCardSubFg)
            slot.rubyView.setTextColor(colCardSubFg)
        }
        if (lastCandidates.isNotEmpty()) {
            renderCandidateCards(lastCandidates, lastHighlightFirst, lastSubLabels, lastConfirmFirstCard)
        }
    }

    fun recommendedHeightPx(): Int {
        val scaledDensity = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            1f,
            resources.displayMetrics,
        )
        return BopomofoRubyLayout.recommendedBarHeightPx(
            candidateFontSp = candidateFontSp,
            twoRowMode = twoRowMode,
            hasVerticalRuby = hasActiveVerticalRuby,
            hasBottomSubLabel = hasActiveBottomSubLabel,
            density = density,
            scaledDensity = scaledDensity,
        )
    }

    fun hasDisplayContent(): Boolean =
        lastCandidates.isNotEmpty() || trackpadBanner.visibility == View.VISIBLE || clearAllPromptVisible

    fun setTwoRowMode(enabled: Boolean) {
        if (twoRowMode == enabled) return
        twoRowMode = enabled
        candRowBottom.visibility = if (enabled) View.VISIBLE else View.GONE
        renderCandidateCards(lastCandidates, lastHighlightFirst, lastSubLabels, lastConfirmFirstCard)
    }

    fun applyCandidateFontSp(fontSp: Int) {
        val clamped = fontSp.coerceIn(14, 32)
        if (candidateFontSp == clamped) return
        candidateFontSp = clamped
        trackpadBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, (clamped * 0.78f).coerceIn(14f, 22f))
        if (lastCandidates.isNotEmpty()) {
            renderCandidateCards(lastCandidates, lastHighlightFirst, lastSubLabels, lastConfirmFirstCard)
        }
    }

    fun setTrackpadMode(active: Boolean) {
        if (active) clearAllPromptVisible = false
        trackpadBanner.visibility = if (active) View.VISIBLE else View.GONE
        clearAllConfirmBar.visibility = View.GONE
        candScroll.visibility = if (active) View.GONE else View.VISIBLE
        onContentChanged?.invoke()
    }

    fun showClearAllConfirm(show: Boolean) {
        clearAllPromptVisible = show
        trackpadBanner.visibility = View.GONE
        clearAllConfirmBar.visibility = if (show) View.VISIBLE else View.GONE
        candScroll.visibility = if (show) View.GONE else View.VISIBLE
        onContentChanged?.invoke()
    }

    fun isClearAllConfirmShowing(): Boolean = clearAllPromptVisible

    fun setCandidates(
        candidates: List<String>,
        highlightFirstAsDefault: Boolean = false,
        subLabels: List<String> = emptyList(),
        confirmFirstCard: Boolean = false,
    ) {
        if (candidates == lastCandidates &&
            highlightFirstAsDefault == lastHighlightFirst &&
            subLabels == lastSubLabels &&
            confirmFirstCard == lastConfirmFirstCard
        ) {
            return
        }
        val hadContent = hasDisplayContent()
        val prevRecommendedH = recommendedHeightPx()
        var nextVerticalRuby = false
        var nextBottomSub = false
        for (lbl in subLabels) {
            if (lbl.isEmpty()) continue
            if (BopomofoRubyLayout.isBopomofoReading(lbl)) {
                nextVerticalRuby = true
            } else {
                nextBottomSub = true
            }
        }
        hasActiveVerticalRuby = nextVerticalRuby
        hasActiveBottomSubLabel = nextBottomSub
        lastCandidates = candidates
        lastSubLabels = subLabels
        lastHighlightFirst = highlightFirstAsDefault
        lastConfirmFirstCard = confirmFirstCard
        if (candScroll.scrollX != 0) {
            candScroll.scrollTo(0, 0)
        }
        renderCandidateCards(candidates, highlightFirstAsDefault, subLabels, confirmFirstCard)
        if (hadContent != hasDisplayContent() || prevRecommendedH != recommendedHeightPx()) {
            onContentChanged?.invoke()
        }
    }

    private fun obtainSlot(row: LinearLayout, pool: ArrayList<CardSlot>, slotIdx: Int, corner: Float): CardSlot {
        if (slotIdx < pool.size) return pool[slotIdx]
        val bg = GradientDrawable().apply {
            setColor(colCardNormalBg)
            cornerRadius = corner
        }
        val mainTv = TextView(context).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
        }
        val subTv = TextView(context).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
            setTextColor(colCardSubFg)
            visibility = View.GONE
        }
        val textCol = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            // CRITICAL: Explicit WRAP_CONTENT width on children so TextView.checkForRelayout()
            // ALWAYS re-measures when a recycled slot shrinks from a long phrase to a single char!
            addView(mainTv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            addView(subTv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
        val rubyView = VerticalBopomofoView(context).apply {
            visibility = View.GONE
        }
        val container = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
            background = bg
            addView(textCol, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            addView(
                rubyView,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(2f)
                },
            )
            setOnClickListener(sharedCardClick)
            setOnLongClickListener(sharedCardLongClick)
        }
        row.addView(container)
        return CardSlot(container, textCol, mainTv, subTv, rubyView, bg).also { pool.add(it) }
    }

    private fun renderCandidateCards(
        candidates: List<String>,
        highlightFirstAsDefault: Boolean,
        subLabels: List<String>,
        confirmFirstCard: Boolean = false,
    ) {
        if (candidates.isEmpty()) {
            for (s in topSlots) s.container.visibility = View.GONE
            for (s in bottomSlots) s.container.visibility = View.GONE
            return
        }

        val hPad = dp((candidateFontSp * 0.56f).coerceIn(10f, 18f))
        val minCardW = dp((candidateFontSp * 2.55f).coerceIn(48f, 84f))
        val corner = dp(999f).toFloat()
        val gap = dp(6f)

        val splitIdx = if (twoRowMode && candidates.size >= 4) (candidates.size + 1) / 2 else candidates.size
        val topCount = splitIdx
        val bottomCount = (candidates.size - splitIdx).coerceAtLeast(0)
        val stretchTop = twoRowMode && topCount in 1..7
        val stretchBottom = twoRowMode && bottomCount in 1..7
        candScroll.isFillViewport = stretchTop || stretchBottom
        (candRowTop.layoutParams as? LayoutParams)?.let { lp ->
            val wantW = if (stretchTop) LayoutParams.MATCH_PARENT else LayoutParams.WRAP_CONTENT
            if (lp.width != wantW) {
                lp.width = wantW
                candRowTop.layoutParams = lp
            }
        }
        (candRowBottom.layoutParams as? LayoutParams)?.let { lp ->
            val wantW = if (stretchBottom) LayoutParams.MATCH_PARENT else LayoutParams.WRAP_CONTENT
            if (lp.width != wantW) {
                lp.width = wantW
                candRowBottom.layoutParams = lp
            }
        }

        for (i in candidates.indices) {
            val isConfirmCard = (i == 0 && confirmFirstCard)
            val isDefaultTop = (i == 0 && highlightFirstAsDefault)
            val sp = if (isConfirmCard || isDefaultTop) (candidateFontSp + 1f).coerceAtMost(33f) else candidateFontSp.toFloat()
            val rawWord = candidates[i]
            val word = if (isConfirmCard) "\u2713 $rawWord" else rawWord
            val reading = subLabels.getOrNull(i).orEmpty()

            val inTop = i < splitIdx
            val targetRow = if (inTop) candRowTop else candRowBottom
            val pool = if (inTop) topSlots else bottomSlots
            val rowSlotIdx = if (inTop) i else (i - splitIdx)
            val slot = obtainSlot(targetRow, pool, rowSlotIdx, corner)

            if (slot.container.visibility != View.VISIBLE) {
                slot.container.visibility = View.VISIBLE
            }
            slot.container.tag = i
            if (slot.container.minimumWidth != minCardW) {
                slot.container.minimumWidth = minCardW
            }
            val wantBgColor = when {
                isConfirmCard -> palette.accentBg
                isDefaultTop -> colCardDefaultBg
                else -> colCardNormalBg
            }
            if (slot.lastBgColor != wantBgColor) {
                slot.lastBgColor = wantBgColor
                slot.bg.setColor(wantBgColor)
            }
            val wantCorner = if (reading.isNotEmpty() || twoRowMode) dp(10f).toFloat() else corner
            if (slot.bg.cornerRadius != wantCorner) {
                slot.bg.cornerRadius = wantCorner
            }

            if (slot.mainTv.text != word) {
                slot.mainTv.text = word
            }
            val wantTypeface = if (isConfirmCard || isDefaultTop) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            if (slot.mainTv.typeface !== wantTypeface) {
                slot.mainTv.typeface = wantTypeface
            }
            val wantFg = when {
                isConfirmCard -> palette.accentText
                isDefaultTop -> colCardDefaultFg
                else -> colCardNormalFg
            }
            if (slot.mainTv.currentTextColor != wantFg) {
                slot.mainTv.setTextColor(wantFg)
            }
            val padV = dp(2f)
            if (slot.container.paddingLeft != hPad || slot.container.paddingTop != padV) {
                slot.container.setPadding(hPad, padV, hPad, padV)
            }
            val parsedRuby = if (reading.isNotEmpty()) BopomofoRubyLayout.parse(reading) else null
            if (parsedRuby != null) {
                // Taiwanese vertical Bopomofo ruby to the RIGHT of the Hanzi character
                val wantMainPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)
                if (kotlin.math.abs(slot.lastMainTextSizePx - wantMainPx) > 0.5f) {
                    slot.lastMainTextSizePx = wantMainPx
                    slot.mainTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
                }
                if (slot.subTv.visibility != View.GONE) slot.subTv.visibility = View.GONE
                val rubySp = BopomofoRubyLayout.rubySymbolSpFor(candidateFontSp)
                val effScale = (TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1f, resources.displayMetrics) / density.coerceAtLeast(0.5f))
                    .coerceIn(0.85f, 1.30f)
                val rubyPx = rubySp * density * effScale
                val rubyColor = if (isConfirmCard) palette.accentText else colCardSubFg
                slot.rubyView.bind(parsedRuby, rubyPx, rubyColor)
                if (slot.rubyView.visibility != View.VISIBLE) slot.rubyView.visibility = View.VISIBLE
            } else if (reading.isNotEmpty()) {
                // Non-Bopomofo sub-label (e.g. Latin Pinyin): stacked below with dynamically expanded bar height
                val wantMainSp = (sp * 0.86f).coerceAtLeast(14f)
                val wantMainPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, wantMainSp, resources.displayMetrics)
                if (kotlin.math.abs(slot.lastMainTextSizePx - wantMainPx) > 0.5f) {
                    slot.lastMainTextSizePx = wantMainPx
                    slot.mainTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, wantMainSp)
                }
                if (slot.subTv.text != reading) slot.subTv.text = reading
                val subColor = if (isConfirmCard) palette.accentText else colCardSubFg
                if (slot.subTv.currentTextColor != subColor) slot.subTv.setTextColor(subColor)
                val wantSubSp = (sp * 0.46f).coerceIn(9.5f, 12.5f)
                val wantSubPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, wantSubSp, resources.displayMetrics)
                if (kotlin.math.abs(slot.lastSubTextSizePx - wantSubPx) > 0.5f) {
                    slot.lastSubTextSizePx = wantSubPx
                    slot.subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, wantSubSp)
                }
                if (slot.subTv.visibility != View.VISIBLE) slot.subTv.visibility = View.VISIBLE
                if (slot.rubyView.visibility != View.GONE) slot.rubyView.visibility = View.GONE
            } else {
                val wantPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)
                if (kotlin.math.abs(slot.lastMainTextSizePx - wantPx) > 0.5f) {
                    slot.lastMainTextSizePx = wantPx
                    slot.mainTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
                }
                if (slot.subTv.visibility != View.GONE) slot.subTv.visibility = View.GONE
                if (slot.rubyView.visibility != View.GONE) slot.rubyView.visibility = View.GONE
            }

            val stretch = if (inTop) stretchTop else stretchBottom
            val isLastInRow = if (inTop) (i == splitIdx - 1) else (i == candidates.lastIndex)
            val existingLp = slot.container.layoutParams as? LayoutParams
            val lp = existingLp ?: LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT)
            val wantWidth = if (stretch) 0 else LayoutParams.WRAP_CONTENT
            val wantWeight = if (stretch) {
                val measured = (slot.mainTv.paint.measureText(word) + hPad * 2f).coerceAtLeast(minCardW.toFloat())
                measured.coerceAtMost(minCardW * 3.2f)
            } else {
                0f
            }
            val wantMarginEnd = if (isLastInRow) 0 else gap
            if (existingLp == null ||
                lp.width != wantWidth ||
                lp.height != LayoutParams.MATCH_PARENT ||
                lp.weight != wantWeight ||
                lp.marginEnd != wantMarginEnd
            ) {
                lp.width = wantWidth
                lp.height = LayoutParams.MATCH_PARENT
                lp.weight = wantWeight
                lp.marginEnd = wantMarginEnd
                slot.container.layoutParams = lp
            }
        }

        for (idx in topCount until topSlots.size) {
            if (topSlots[idx].container.visibility != View.GONE) {
                topSlots[idx].container.visibility = View.GONE
            }
        }
        for (idx in bottomCount until bottomSlots.size) {
            if (bottomSlots[idx].container.visibility != View.GONE) {
                bottomSlots[idx].container.visibility = View.GONE
            }
        }
        if (candScroll.scrollX != 0) {
            candScroll.scrollTo(0, 0)
        }
    }

    /**
     * Strictly clamps horizontal scroll to [0, maxScrollX] with zero overscroll/stretch,
     * so dragging the candidate strip stops flush against the right edge of the last card.
     */
    private class ClampedHorizontalScrollView(context: Context) : HorizontalScrollView(context) {
        private fun maxScrollX(): Int {
            val child = getChildAt(0) ?: return 0
            val avail = width - paddingLeft - paddingRight
            return (child.width - avail).coerceAtLeast(0)
        }

        override fun scrollTo(x: Int, y: Int) {
            super.scrollTo(x.coerceIn(0, maxScrollX()), y)
        }

        override fun overScrollBy(
            deltaX: Int,
            deltaY: Int,
            scrollX: Int,
            scrollY: Int,
            scrollRangeX: Int,
            scrollRangeY: Int,
            maxOverScrollX: Int,
            maxOverScrollY: Int,
            isTouchEvent: Boolean,
        ): Boolean {
            val clampedRange = maxScrollX()
            return super.overScrollBy(
                deltaX,
                deltaY,
                scrollX,
                scrollY,
                clampedRange,
                scrollRangeY,
                0,
                0,
                isTouchEvent,
            )
        }
    }
}

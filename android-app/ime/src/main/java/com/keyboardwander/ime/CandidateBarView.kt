package com.keyboardwander.ime

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.ThemeCatalog

/**
 * Full-width candidate & next-word recommendation card strip (zero Jetpack Compose, zero Emoji).
 * Supports single-row, two-row (Compact Voice Mode), trackpad banner, and clear-all confirm bar.
 */
class CandidateBarView(context: Context) : LinearLayout(context) {

    interface Listener {
        /** Returns true if the tap was consumed (e.g. text committed), gating the confirm ghost. */
        fun onCandidateClick(index: Int): Boolean
        fun onCandidateLongClick(index: Int, phrase: String): Boolean = false
        fun onConfirmClearAll()
        fun onCancelClearAll()
    }

    var listener: Listener? = null
    var onContentChanged: (() -> Unit)? = null
    /** Optional ancestor ViewGroup (e.g. `imeWindowRoot`) hosting the Plan A confirmation ghost
     *  so the 5dp upward float never clips at CandidateBar's top edge or shifts on auto-collapse. */
    var ghostOverlayHost: ViewGroup? = null

    private val density = resources.displayMetrics.density
    private val strokePx = 1.85f * density
    private val touchSlopPx = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var palette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, isSystemDark = false)
    private val activeGhostCancels = ArrayList<() -> Unit>(4)

    private val moveIcon: VectorIconDrawable
    private val warnIcon: VectorIconDrawable
    private val trashIcon: VectorIconDrawable

    private val trackpadBanner: TextView
    private val clearAllConfirmBar: LinearLayout
    private val clearAllMsg: TextView
    private val clearAllConfirmBtn: TextView
    private val clearAllCancelBtn: TextView
    private val clearAllCancelBg: GradientDrawable
    private val clearAllCancelRipple: RippleDrawable
    private var lastCancelRippleColor: Int = Color.TRANSPARENT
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
        val ripple: RippleDrawable,
        var lastBgColor: Int = Color.TRANSPARENT,
        var lastFgColor: Int = Color.TRANSPARENT,
        var lastRippleColor: Int = Color.TRANSPARENT,
        var lastMainTextSizePx: Float = -1f,
        var lastSubTextSizePx: Float = -1f,
        var candidateIndex: Int = -1,
        var isTouchPressed: Boolean = false,
        var pressDownRawX: Float = 0f,
        var pressDownRawY: Float = 0f,
    )

    private val topSlots = ArrayList<CardSlot>(24)
    private val bottomSlots = ArrayList<CardSlot>(16)
    private var colCardDefaultBg = palette.candPrimaryBg
    private var colCardNormalBg = palette.appBg
    private var colCardDefaultFg = palette.candPrimaryText
    private var colCardNormalFg = palette.keyMainText
    private var colCardSubFg = palette.keySubText

    private val sharedCardClick = OnClickListener { v ->
        val slot = (v.tag as? CardSlot) ?: return@OnClickListener
        val idx = slot.candidateIndex
        if (idx < 0) return@OnClickListener
        setSlotPressed(slot, pressed = false)
        val snapshot = captureGhostSnapshot(slot)
        val consumed = listener?.onCandidateClick(idx) ?: false
        if (consumed && snapshot != null) {
            spawnConfirmGhost(snapshot)
        }
    }

    private val sharedCardLongClick = OnLongClickListener { v ->
        val slot = (v.tag as? CardSlot) ?: return@OnLongClickListener false
        val idx = slot.candidateIndex
        if (idx < 0) return@OnLongClickListener false
        setSlotPressed(slot, pressed = false)
        val phrase = lastCandidates.getOrNull(idx) ?: return@OnLongClickListener false
        listener?.onCandidateLongClick(idx, phrase) ?: false
    }

    private val sharedCardTouch = OnTouchListener { v, ev ->
        val slot = (v.tag as? CardSlot) ?: return@OnTouchListener false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                slot.pressDownRawX = ev.rawX
                slot.pressDownRawY = ev.rawY
                setSlotPressed(slot, pressed = true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (slot.isTouchPressed &&
                    shouldCancelTouchPress(
                        dxPx = ev.rawX - slot.pressDownRawX,
                        dyPx = ev.rawY - slot.pressDownRawY,
                        touchSlopPx = touchSlopPx,
                    )
                ) {
                    setSlotPressed(slot, pressed = false)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                setSlotPressed(slot, pressed = false)
            }
        }
        false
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
    private var lastStretchGapPx: Int = 0
    private var lastTopCount: Int = 0
    private var lastBottomCount: Int = 0
    private var lastTopWeights: FloatArray = EMPTY_FLOATS
    private var lastBottomWeights: FloatArray = EMPTY_FLOATS
    private var lastAppliedStretchWidthPx: Int = -1

    companion object {
        private val EMPTY_FLOATS = FloatArray(0)
        internal const val GHOST_DURATION_MS = 220L
        internal const val GHOST_LIFT_DP = 5f
        internal const val MAX_CONCURRENT_GHOSTS = 4

        internal data class GhostFrame(
            val alpha: Float,
            val translateYPx: Float,
            val scale: Float,
        )

        /** Pure scroll-vs-tap press cancellation predicate (cancels press as soon as movement exceeds touchSlop). */
        internal fun shouldCancelTouchPress(dxPx: Float, dyPx: Float, touchSlopPx: Float): Boolean {
            val slop = touchSlopPx.coerceAtLeast(0f)
            return kotlin.math.abs(dxPx) > slop || kotlin.math.abs(dyPx) > slop
        }

        /** Evicts oldest active ghosts until size < [maxConcurrent] so rapid multi-taps stay bounded. */
        internal fun evictOldestGhosts(activeCancels: MutableList<() -> Unit>, maxConcurrent: Int = MAX_CONCURRENT_GHOSTS) {
            val cap = maxConcurrent.coerceAtLeast(1)
            while (activeCancels.size >= cap) {
                val oldest = activeCancels.firstOrNull() ?: break
                oldest()
                if (activeCancels.firstOrNull() === oldest) {
                    activeCancels.removeAt(0)
                }
            }
        }

        /**
         * Pure animation curve for the non-blocking confirmation ghost (Plan A):
         *  - 0.00..0.22: instant bright flash peak (`alpha = 1.0`, crisp `1.00 -> 1.04` pop, gentle lift)
         *  - 0.22..1.00: smooth upward float to `-liftPx` and fade-out to `0.0`
         */
        internal fun computeGhostFrame(fraction: Float, liftPx: Float): GhostFrame {
            val t = fraction.coerceIn(0f, 1f)
            val safeLift = liftPx.coerceAtLeast(0f)
            val translateY = -safeLift * t
            return if (t <= 0.22f) {
                val p = t / 0.22f
                GhostFrame(alpha = 1f, translateYPx = translateY, scale = 1f + 0.04f * p)
            } else {
                val p = (t - 0.22f) / 0.78f
                val alpha = (1f - p * p).coerceIn(0f, 1f)
                val scale = 1.04f - 0.06f * p
                GhostFrame(alpha = alpha, translateYPx = translateY, scale = scale)
            }
        }

        /**
         * Instant `ACTION_DOWN` press fill (bypasses HorizontalScrollView's 100ms pressed-state delay):
         * blends the card fill subtly toward [accentBg] (or gently darkens/lightens away from [fgColor]
         * when `bgColor == accentBg`, such as `confirmFirstCard`) while preserving >= 4.5:1 WCAG AA
         * foreground readability across all 26 light and dark themes.
         */
        internal fun computePressedBgColor(bgColor: Int, accentBg: Int, fgColor: Int = Color.BLACK): Int {
            val bgLum = relativeLuminance(bgColor)
            val fgLum = relativeLuminance(fgColor)
            val awayTarget = if (fgLum < bgLum) Color.WHITE else Color.BLACK
            if ((bgColor and 0x00FFFFFF) != (accentBg and 0x00FFFFFF)) {
                val c20 = blendRgb(bgColor, accentBg, 0.20f)
                if ((c20 and 0x00FFFFFF) != (bgColor and 0x00FFFFFF) && contrastRatio(fgColor, c20) >= 4.5) {
                    return c20
                }
                val c12 = blendRgb(bgColor, accentBg, 0.12f)
                if ((c12 and 0x00FFFFFF) != (bgColor and 0x00FFFFFF) && contrastRatio(fgColor, c12) >= 4.5) {
                    return c12
                }
            }
            val shifted = blendRgb(bgColor, awayTarget, 0.22f)
            if ((shifted and 0x00FFFFFF) != (bgColor and 0x00FFFFFF) && contrastRatio(fgColor, shifted) >= 4.5) {
                return shifted
            }
            // Pure white/black edge case: step slightly toward fgColor while staying >= 4.5:1
            return blendRgb(bgColor, fgColor, 0.12f)
        }

        private fun blendRgb(a: Int, b: Int, weightB: Float): Int {
            val inv = 1f - weightB
            val r = (((a shr 16) and 0xFF) * inv + ((b shr 16) and 0xFF) * weightB).toInt().coerceIn(0, 255)
            val g = (((a shr 8) and 0xFF) * inv + ((b shr 8) and 0xFF) * weightB).toInt().coerceIn(0, 255)
            val bl = ((a and 0xFF) * inv + (b and 0xFF) * weightB).toInt().coerceIn(0, 255)
            return (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
        }

        internal fun relativeLuminance(argb: Int): Double =
            0.2126 * srgbChannelToLinear(argb shr 16) +
                0.7152 * srgbChannelToLinear(argb shr 8) +
                0.0722 * srgbChannelToLinear(argb)

        internal fun contrastRatio(fg: Int, bg: Int): Double {
            val l1 = relativeLuminance(fg)
            val l2 = relativeLuminance(bg)
            return (maxOf(l1, l2) + 0.05) / (minOf(l1, l2) + 0.05)
        }

        private fun srgbChannelToLinear(channel8: Int): Double {
            val c = (channel8 and 0xFF) / 255.0
            return if (c <= 0.04045) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
        }

        /**
         * Computes a theme-aware ripple overlay color from the card's actual fill relative
         * luminance (linearized WCAG sRGB) and foreground RGB so taps show crisp visual
         * feedback across all 26 light, dark, and mid-tone themes.
         */
        internal fun computeRippleColor(bgColor: Int, fgColor: Int): Int {
            val lum = 0.2126 * srgbChannelToLinear(bgColor shr 16) +
                0.7152 * srgbChannelToLinear(bgColor shr 8) +
                0.0722 * srgbChannelToLinear(bgColor)
            val alpha = if (lum < 0.5) 0x3D else 0x2E
            return (alpha shl 24) or (fgColor and 0x00FFFFFF)
        }

        private fun wrapRipple(bg: GradientDrawable, bgColor: Int, fgColor: Int): RippleDrawable =
            RippleDrawable(
                ColorStateList.valueOf(computeRippleColor(bgColor, fgColor)),
                bg,
                null,
            )

        /**
         * Splits [candidatesSize] across 2 rows when [twoRowMode] has at least 4 cards,
         * and returns whether both rows fit cleanly edge-to-edge without horizontal scrolling.
         */
        internal fun computeTwoRowPlan(twoRowMode: Boolean, candidatesSize: Int): Triple<Int, Int, Boolean> {
            val splitIdx = if (twoRowMode && candidatesSize >= 4) (candidatesSize + 1) / 2 else candidatesSize
            val topCount = splitIdx
            val bottomCount = (candidatesSize - splitIdx).coerceAtLeast(0)
            val stretchBoth = twoRowMode && topCount in 1..7 && bottomCount in 0..7
            return Triple(splitIdx, bottomCount, stretchBoth)
        }

        /**
         * Computes exact integer card widths for a stretched row so that:
         * `sum(widths) + gapPx * (n - 1) == availableWidthPx` (when `availableWidthPx >= totalGap`).
         * Eliminates Android `HorizontalScrollView` + `LinearLayout(weight)` double-measure overflow.
         */
        internal fun computeStretchedWidths(
            availableWidthPx: Int,
            gapPx: Int,
            weights: FloatArray,
        ): IntArray {
            val n = weights.size
            if (n == 0) return IntArray(0)
            if (availableWidthPx <= 0) return IntArray(n)
            val safeGap = gapPx.coerceAtLeast(0)
            val totalGap = safeGap.toLong() * (n - 1).toLong()
            val netWidth = (availableWidthPx.toLong() - totalGap).coerceAtLeast(0L)
            if (netWidth == 0L) return IntArray(n)

            var sumW = 0.0
            val safeWeights = DoubleArray(n) { i ->
                val w = weights[i]
                val clean = if (w.isFinite() && w > 0f) w.toDouble() else 1.0
                sumW += clean
                clean
            }
            val result = IntArray(n)
            var assigned = 0L
            for (i in 0 until n) {
                val share = ((netWidth.toDouble() * safeWeights[i]) / sumW).toInt()
                result[i] = share
                assigned += share
            }
            var rem = (netWidth - assigned).toInt()
            var idx = 0
            while (rem > 0) {
                result[idx] += 1
                rem--
                idx = (idx + 1) % n
            }
            return result
        }
    }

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
            text = AppI18n.t("cand.trackpad_banner", "拖曳手指可移動游標（支援上下左右）")
            gravity = Gravity.CENTER
            setCompoundDrawables(moveIcon, null, null, null)
            compoundDrawablePadding = dp(6f)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            visibility = View.GONE
        }

        clearAllMsg = TextView(context).apply {
            text = AppI18n.t("cand.clear_all_msg", "確定要清空整篇文字？")
            setCompoundDrawables(warnIcon, null, null, null)
            compoundDrawablePadding = dp(6f)
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(4f), 0, dp(8f), 0)
        }
        clearAllConfirmBtn = TextView(context).apply {
            text = AppI18n.t("cand.clear_all_confirm", "確定刪除")
            setCompoundDrawables(trashIcon, null, null, null)
            compoundDrawablePadding = dp(4f)
            gravity = Gravity.CENTER
            isSoundEffectsEnabled = false
            isHapticFeedbackEnabled = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12f), dp(4f), dp(12f), dp(4f))
            val confirmBgColor = 0xFFC62828.toInt()
            val confirmBg = GradientDrawable().apply {
                setColor(confirmBgColor)
                cornerRadius = dp(7f).toFloat()
            }
            background = wrapRipple(confirmBg, confirmBgColor, Color.WHITE)
            setOnClickListener {
                showClearAllConfirm(false)
                listener?.onConfirmClearAll()
            }
        }
        clearAllCancelBg = GradientDrawable().apply {
            cornerRadius = dp(7f).toFloat()
        }
        clearAllCancelRipple = wrapRipple(clearAllCancelBg, palette.fnKeyBg, palette.keyMainText)
        lastCancelRippleColor = computeRippleColor(palette.fnKeyBg, palette.keyMainText)
        clearAllCancelBtn = TextView(context).apply {
            text = AppI18n.t("common.cancel", "取消")
            gravity = Gravity.CENTER
            isSoundEffectsEnabled = false
            isHapticFeedbackEnabled = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12f), dp(4f), dp(12f), dp(4f))
            background = clearAllCancelRipple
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
            onBeforeClampedMeasure = { viewportW -> applyStretchedRowWidths(viewportW) }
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

    fun refreshLocalizedTexts() {
        trackpadBanner.text = AppI18n.t("cand.trackpad_banner", "拖曳手指可移動游標（支援上下左右）")
        clearAllMsg.text = AppI18n.t("cand.clear_all_msg", "確定要清空整篇文字？")
        clearAllConfirmBtn.text = AppI18n.t("cand.clear_all_confirm", "確定刪除")
        clearAllCancelBtn.text = AppI18n.t("common.cancel", "取消")
    }

    fun applyTheme(newPalette: ImeThemePalette) {
        cancelActiveGhosts()
        palette = newPalette
        setBackgroundColor(newPalette.imeCandidateBg)

        val bannerColor = if (newPalette.isDark) newPalette.candPrimaryText else newPalette.accentBg
        trackpadBanner.setTextColor(bannerColor)
        moveIcon.setIconColor(bannerColor)

        clearAllMsg.setTextColor(newPalette.warnText)
        warnIcon.setIconColor(newPalette.warnText)

        clearAllCancelBtn.setTextColor(newPalette.keyMainText)
        clearAllCancelBg.setColor(newPalette.fnKeyBg)
        val wantCancelRipple = computeRippleColor(newPalette.fnKeyBg, newPalette.keyMainText)
        if (lastCancelRippleColor != wantCancelRipple) {
            lastCancelRippleColor = wantCancelRipple
            clearAllCancelRipple.setColor(ColorStateList.valueOf(wantCancelRipple))
        }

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
        val ripple = wrapRipple(bg, colCardNormalBg, colCardNormalFg)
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
            isSoundEffectsEnabled = false
            isHapticFeedbackEnabled = false
            background = ripple
            addView(textCol, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            addView(
                rubyView,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(2f)
                },
            )
            setOnClickListener(sharedCardClick)
            setOnLongClickListener(sharedCardLongClick)
            setOnTouchListener(sharedCardTouch)
        }
        row.addView(container)
        val slot = CardSlot(container, textCol, mainTv, subTv, rubyView, bg, ripple)
        container.tag = slot
        pool.add(slot)
        return slot
    }

    private fun hideSlot(slot: CardSlot) {
        slot.candidateIndex = -1
        setSlotPressed(slot, pressed = false)
        if (slot.container.visibility != View.GONE) {
            slot.ripple.jumpToCurrentState()
            slot.container.visibility = View.GONE
        }
    }

    private fun renderCandidateCards(
        candidates: List<String>,
        highlightFirstAsDefault: Boolean,
        subLabels: List<String>,
        confirmFirstCard: Boolean = false,
    ) {
        if (candidates.isEmpty()) {
            (candScroll as? ClampedHorizontalScrollView)?.clampChildToViewportWidth = false
            candScroll.isFillViewport = false
            lastTopCount = 0
            lastBottomCount = 0
            lastTopWeights = EMPTY_FLOATS
            lastBottomWeights = EMPTY_FLOATS
            lastAppliedStretchWidthPx = -1
            for (s in topSlots) hideSlot(s)
            for (s in bottomSlots) hideSlot(s)
            return
        }

        val hPad = dp((candidateFontSp * 0.56f).coerceIn(10f, 18f))
        val minCardW = dp((candidateFontSp * 2.55f).coerceIn(48f, 84f))
        val corner = dp(999f).toFloat()
        val gap = dp(6f)

        val (splitIdx, bottomCount, stretchRows) = computeTwoRowPlan(twoRowMode, candidates.size)
        val topCount = splitIdx
        (candScroll as? ClampedHorizontalScrollView)?.clampChildToViewportWidth = stretchRows
        candScroll.isFillViewport = stretchRows
        (candRowTop.layoutParams as? LayoutParams)?.let { lp ->
            val wantW = if (stretchRows) LayoutParams.MATCH_PARENT else LayoutParams.WRAP_CONTENT
            if (lp.width != wantW) {
                lp.width = wantW
                candRowTop.layoutParams = lp
            }
        }
        (candRowBottom.layoutParams as? LayoutParams)?.let { lp ->
            val wantW = if (stretchRows && bottomCount > 0) LayoutParams.MATCH_PARENT else LayoutParams.WRAP_CONTENT
            if (lp.width != wantW) {
                lp.width = wantW
                candRowBottom.layoutParams = lp
            }
        }
        val topWeights = if (stretchRows) FloatArray(topCount) else EMPTY_FLOATS
        val bottomWeights = if (stretchRows && bottomCount > 0) FloatArray(bottomCount) else EMPTY_FLOATS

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
            slot.candidateIndex = i
            val wantMinW = if (stretchRows) 0 else minCardW
            if (slot.container.minimumWidth != wantMinW) {
                slot.container.minimumWidth = wantMinW
            }
            if (slot.isTouchPressed) {
                setSlotPressed(slot, pressed = false)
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
                if (slot.container.visibility == View.VISIBLE) {
                    slot.ripple.jumpToCurrentState()
                }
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
            slot.lastFgColor = wantFg
            if (slot.mainTv.currentTextColor != wantFg) {
                slot.mainTv.setTextColor(wantFg)
            }
            val wantRippleColor = computeRippleColor(wantBgColor, wantFg)
            if (slot.lastRippleColor != wantRippleColor) {
                slot.lastRippleColor = wantRippleColor
                slot.ripple.setColor(ColorStateList.valueOf(wantRippleColor))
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

            val isLastInRow = if (inTop) (i == splitIdx - 1) else (i == candidates.lastIndex)
            val existingLp = slot.container.layoutParams as? LayoutParams
            val lp = existingLp ?: LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT)
            if (stretchRows) {
                val measured = (slot.mainTv.paint.measureText(word) + hPad * 2f).coerceAtLeast(minCardW.toFloat())
                val clampedWeight = measured.coerceAtMost(minCardW * 3.2f)
                if (inTop) {
                    topWeights[rowSlotIdx] = clampedWeight
                } else {
                    bottomWeights[rowSlotIdx] = clampedWeight
                }
            }
            val wantWidth = if (stretchRows) 0 else LayoutParams.WRAP_CONTENT
            val wantMarginEnd = if (isLastInRow) 0 else gap
            if (existingLp == null ||
                (!stretchRows && lp.width != wantWidth) ||
                lp.height != LayoutParams.MATCH_PARENT ||
                lp.weight != 0f ||
                lp.marginEnd != wantMarginEnd
            ) {
                if (!stretchRows) lp.width = wantWidth
                lp.height = LayoutParams.MATCH_PARENT
                lp.weight = 0f
                lp.marginEnd = wantMarginEnd
                slot.container.layoutParams = lp
            }
        }

        lastStretchGapPx = gap
        lastTopCount = topCount
        lastBottomCount = bottomCount
        lastTopWeights = topWeights
        lastBottomWeights = bottomWeights
        lastAppliedStretchWidthPx = -1
        if (stretchRows) {
            val knownW = (candScroll.width - candScroll.paddingLeft - candScroll.paddingRight)
                .takeIf { it > 0 }
                ?: (width - paddingLeft - paddingRight).coerceAtLeast(0)
            if (knownW > 0) {
                applyStretchedRowWidths(knownW)
                candStack.requestLayout()
            }
        }

        for (idx in topCount until topSlots.size) hideSlot(topSlots[idx])
        for (idx in bottomCount until bottomSlots.size) hideSlot(bottomSlots[idx])
        if (candScroll.scrollX != 0) {
            candScroll.scrollTo(0, 0)
        }
    }

    override fun onDetachedFromWindow() {
        cancelActiveGhosts()
        for (slot in topSlots) setSlotPressed(slot, pressed = false)
        for (slot in bottomSlots) setSlotPressed(slot, pressed = false)
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != View.VISIBLE) {
            cancelActiveGhosts()
            for (slot in topSlots) setSlotPressed(slot, pressed = false)
            for (slot in bottomSlots) setSlotPressed(slot, pressed = false)
        }
    }

    private fun setSlotPressed(slot: CardSlot, pressed: Boolean) {
        if (slot.isTouchPressed == pressed) return
        slot.isTouchPressed = pressed
        val fg = if (slot.lastFgColor != Color.TRANSPARENT) slot.lastFgColor else colCardNormalFg
        val targetBg = if (pressed && slot.lastBgColor != Color.TRANSPARENT) {
            computePressedBgColor(slot.lastBgColor, palette.accentBg, fg)
        } else if (slot.lastBgColor != Color.TRANSPARENT) {
            slot.lastBgColor
        } else {
            colCardNormalBg
        }
        slot.bg.setColor(targetBg)
        if (ValueAnimator.areAnimatorsEnabled()) {
            slot.container.animate().cancel()
            if (pressed) {
                slot.container.animate()
                    .scaleX(0.96f)
                    .scaleY(0.96f)
                    .setDuration(45L)
                    .start()
            } else {
                slot.container.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(75L)
                    .start()
            }
        } else {
            slot.container.scaleX = 1f
            slot.container.scaleY = 1f
        }
    }

    private data class GhostSnapshot(
        val host: ViewGroup,
        val cardRect: Rect,
        val label: String,
        val subLabel: String,
        val textSizePx: Float,
        val subTextSizePx: Float,
        val cornerRadiusPx: Float,
    )

    private fun captureGhostSnapshot(slot: CardSlot): GhostSnapshot? {
        if (!ValueAnimator.areAnimatorsEnabled()) return null
        val container = slot.container
        if (!container.isAttachedToWindow || container.width <= 0 || container.height <= 0) return null
        val label = slot.mainTv.text?.toString().orEmpty()
        if (label.isEmpty()) return null
        val subLabel = if (slot.subTv.visibility == View.VISIBLE) slot.subTv.text?.toString().orEmpty() else ""

        // Prefer imeWindowRoot (fixed full window bounds above rootContainer) so the 5dp upward float
        // never clips when toolbar is collapsed or in Floating Mode, and never shifts on bar collapse.
        val host: ViewGroup = ghostOverlayHost?.takeIf { it.isAttachedToWindow }
            ?: (parent as? ViewGroup)?.takeIf { it.isAttachedToWindow }
            ?: this
        val cardRect = Rect(0, 0, container.width, container.height)
        try {
            host.offsetDescendantRectToMyCoords(container, cardRect)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (cardRect.width() <= 0 || cardRect.height() <= 0) return null
        return GhostSnapshot(
            host = host,
            cardRect = cardRect,
            label = label,
            subLabel = subLabel,
            textSizePx = slot.mainTv.textSize,
            subTextSizePx = slot.subTv.textSize,
            cornerRadiusPx = slot.bg.cornerRadius,
        )
    }

    private fun spawnConfirmGhost(snap: GhostSnapshot) {
        if (!snap.host.isAttachedToWindow) return
        evictOldestGhosts(activeGhostCancels, MAX_CONCURRENT_GHOSTS)

        val liftPx = GHOST_LIFT_DP * density
        val ghost = ConfirmGhostDrawable(
            baseBounds = snap.cardRect,
            maxLiftPx = liftPx,
            text = snap.label,
            subText = snap.subLabel,
            textSizePx = snap.textSizePx,
            subTextSizePx = snap.subTextSizePx,
            typeface = Typeface.DEFAULT_BOLD,
            cornerRadiusPx = snap.cornerRadiusPx,
            fillColor = palette.accentBg,
            textColor = palette.accentText,
            borderColor = palette.accentText,
            strokeWidthPx = (1.25f * density).coerceAtLeast(1f),
        )
        val overlay = snap.host.overlay
        overlay.add(ghost)

        var cleaned = false
        var animator: ValueAnimator? = null
        lateinit var cancelFn: () -> Unit
        cancelFn = {
            if (!cleaned) {
                cleaned = true
                animator?.cancel()
                overlay.remove(ghost)
                activeGhostCancels.remove(cancelFn)
            }
        }
        activeGhostCancels.add(cancelFn)

        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = GHOST_DURATION_MS
            interpolator = DecelerateInterpolator(1.5f)
            addUpdateListener { anim ->
                if (!cleaned) {
                    ghost.updateFrame(computeGhostFrame(anim.animatedValue as Float, liftPx))
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = cancelFn()
                override fun onAnimationCancel(animation: Animator) = cancelFn()
            })
            start()
        }
    }

    fun cancelActiveGhosts() {
        val snapshot = activeGhostCancels.toList()
        for (cancel in snapshot) {
            cancel()
        }
        activeGhostCancels.clear()
    }

    /** Zero-layout-overhead overlay drawable for Plan A candidate confirmation flash + float.
     *  Uses fixed union bounds covering the full upward lift & pop scale so `invalidateSelf()`
     *  redrawn dirty rects never force a full-keyboard `rootContainer.invalidate()`. */
    private class ConfirmGhostDrawable(
        private val baseBounds: Rect,
        maxLiftPx: Float,
        private val text: String,
        private val subText: String,
        textSizePx: Float,
        subTextSizePx: Float,
        typeface: Typeface,
        private val cornerRadiusPx: Float,
        fillColor: Int,
        textColor: Int,
        borderColor: Int,
        strokeWidthPx: Float,
    ) : Drawable() {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = fillColor
        }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeWidthPx
            color = borderColor
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            textSize = textSizePx
            this.typeface = typeface
            textAlign = Paint.Align.CENTER
        }
        private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            textSize = subTextSizePx.coerceAtLeast(1f)
            textAlign = Paint.Align.CENTER
        }
        private val drawRect = RectF(baseBounds)
        private var currentFrame = GhostFrame(alpha = 1f, translateYPx = 0f, scale = 1f)

        init {
            val padX = kotlin.math.ceil(baseBounds.width() * 0.06f + strokeWidthPx).toInt()
            val padTop = kotlin.math.ceil(maxLiftPx + baseBounds.height() * 0.06f + strokeWidthPx).toInt()
            val padBottom = kotlin.math.ceil(baseBounds.height() * 0.06f + strokeWidthPx).toInt()
            setBounds(
                baseBounds.left - padX,
                baseBounds.top - padTop,
                baseBounds.right + padX,
                baseBounds.bottom + padBottom,
            )
        }

        fun updateFrame(frame: GhostFrame) {
            currentFrame = frame
            invalidateSelf()
        }

        override fun draw(canvas: Canvas) {
            val a = (currentFrame.alpha * 255f).toInt().coerceIn(0, 255)
            if (a <= 0) return
            fillPaint.alpha = a
            borderPaint.alpha = (a * 0.55f).toInt().coerceIn(0, 255)
            textPaint.alpha = a
            subPaint.alpha = (a * 0.85f).toInt().coerceIn(0, 255)

            val cx = baseBounds.exactCenterX()
            val cy = baseBounds.exactCenterY() + currentFrame.translateYPx
            val halfW = (baseBounds.width() * 0.5f) * currentFrame.scale
            val halfH = (baseBounds.height() * 0.5f) * currentFrame.scale
            drawRect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)

            val r = cornerRadiusPx.coerceAtMost(halfH)
            canvas.drawRoundRect(drawRect, r, r, fillPaint)
            canvas.drawRoundRect(drawRect, r, r, borderPaint)

            val saved = canvas.save()
            canvas.clipRect(drawRect)
            val fm = textPaint.fontMetrics
            if (subText.isEmpty()) {
                val textBaselineY = cy - (fm.ascent + fm.descent) * 0.5f
                canvas.drawText(text, cx, textBaselineY, textPaint)
            } else {
                val sfm = subPaint.fontMetrics
                val mainH = fm.descent - fm.ascent
                val subH = sfm.descent - sfm.ascent
                val totalH = mainH + subH
                val topY = cy - totalH * 0.5f
                canvas.drawText(text, cx, topY - fm.ascent, textPaint)
                canvas.drawText(subText, cx, topY + mainH - sfm.ascent, subPaint)
            }
            canvas.restoreToCount(saved)
        }

        override fun setAlpha(alpha: Int) {
            fillPaint.alpha = alpha
            borderPaint.alpha = alpha
            textPaint.alpha = alpha
            subPaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            fillPaint.colorFilter = colorFilter
            borderPaint.colorFilter = colorFilter
            textPaint.colorFilter = colorFilter
            subPaint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private fun applyStretchedRowWidths(viewportWidthPx: Int) {
        if (viewportWidthPx <= 0 || lastAppliedStretchWidthPx == viewportWidthPx) return
        if (lastTopWeights.isEmpty()) return
        val topWidths = computeStretchedWidths(viewportWidthPx, lastStretchGapPx, lastTopWeights)
        for (i in 0 until lastTopCount) {
            val lp = topSlots.getOrNull(i)?.container?.layoutParams as? LayoutParams ?: continue
            lp.width = topWidths[i]
            lp.weight = 0f
        }
        if (lastBottomCount > 0 && lastBottomWeights.isNotEmpty()) {
            val botWidths = computeStretchedWidths(viewportWidthPx, lastStretchGapPx, lastBottomWeights)
            for (i in 0 until lastBottomCount) {
                val lp = bottomSlots.getOrNull(i)?.container?.layoutParams as? LayoutParams ?: continue
                lp.width = botWidths[i]
                lp.weight = 0f
            }
        }
        lastAppliedStretchWidthPx = viewportWidthPx
    }

    /**
     * Strictly clamps horizontal scroll to [0, maxScrollX] with zero overscroll/stretch,
     * so dragging the candidate strip stops flush against the right edge of the last card.
     * In stretched 2-row mode (`clampChildToViewportWidth == true`), measures the child at the
     * exact viewport width in a single pass with exact pixel card widths (never overflowing).
     */
    private class ClampedHorizontalScrollView(context: Context) : HorizontalScrollView(context) {
        var clampChildToViewportWidth: Boolean = false
        var onBeforeClampedMeasure: ((viewportWidthPx: Int) -> Unit)? = null

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val child = getChildAt(0)
            if (clampChildToViewportWidth &&
                child != null &&
                child.visibility != View.GONE &&
                MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED
            ) {
                val availW = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
                val childLp = child.layoutParams as MarginLayoutParams
                val targetChildW = (availW - childLp.leftMargin - childLp.rightMargin).coerceAtLeast(0)
                onBeforeClampedMeasure?.invoke(targetChildW)
                val childWSpec = MeasureSpec.makeMeasureSpec(targetChildW, MeasureSpec.EXACTLY)
                val childHSpec = getChildMeasureSpec(
                    heightMeasureSpec,
                    paddingTop + paddingBottom + childLp.topMargin + childLp.bottomMargin,
                    childLp.height,
                )
                child.measure(childWSpec, childHSpec)
                setMeasuredDimension(
                    MeasureSpec.getSize(widthMeasureSpec),
                    resolveSize(
                        child.measuredHeight + paddingTop + paddingBottom + childLp.topMargin + childLp.bottomMargin,
                        heightMeasureSpec,
                    ),
                )
                return
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }

        private fun maxScrollX(): Int {
            if (clampChildToViewportWidth) return 0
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

package com.keyboardwander.ime

import org.junit.Assert.assertTrue
import org.junit.Test

class CornerLegendLayoutMathTest {

    @Test
    fun dualTextCorners_shrinkProportionallyOnShortKeyWithoutOverlap() {
        val out = CornerLegendLayoutMath.Out()
        val density = 3f
        // Extreme case: very short 30dp key height + max fontScale 1.4 + max subScale 1.6
        val keyH = 30f * density
        CornerLegendLayoutMath.solve(
            out = out,
            keyWidth = 34f * density,
            keyHeight = keyH,
            density = density,
            fontScale = 1.4f,
            subScale = 1.6f,
            desiredMainPx = 19f * 1.4f * density,
            isShort = true,
            isEnter = false,
            hasTopText = true,
            hasTopIcon = false,
            isSimplifiedBadge = false,
            hasBottomText = true,
            hasBottomIcon = false,
        )
        val availH = keyH - out.padTopPx - out.padBottomPx
        val gap = availH - out.topVisualHeightPx - out.bottomVisualHeightPx
        assertTrue("Expected positive vertical gap between top & bottom text legends, got $gap", gap > 0f)
        assertTrue("Top legend must shrink proportionally", out.topTextSizePx < 15f * density)
        assertTrue("Bottom legend must shrink proportionally", out.bottomTextSizePx < 14f * density)
        assertTrue("Main glyph must shift left of corner column", out.mainCenterXOffsetPx < 0f)
    }

    @Test
    fun commaKeyDualIcons_neverCollideEvenOnUltraCompactHeight() {
        val out = CornerLegendLayoutMath.Out()
        val density = 3f
        val keyH = 28f * density
        CornerLegendLayoutMath.solve(
            out = out,
            keyWidth = 32f * density,
            keyHeight = keyH,
            density = density,
            fontScale = 1.2f,
            subScale = 1.6f,
            desiredMainPx = 19f * 1.2f * density,
            isShort = true,
            isEnter = false,
            hasTopText = false,
            hasTopIcon = true, // PUNCT_GRID
            isSimplifiedBadge = false,
            hasBottomText = false,
            hasBottomIcon = true, // MIC
        )
        val availH = keyH - out.padTopPx - out.padBottomPx
        val gap = availH - out.topIconSizePx - out.bottomIconSizePx
        assertTrue("Comma dual icons must leave positive vertical gap, got $gap", gap > 0f)
        // Both icons scale symmetrically
        assertTrue("Top and bottom icon sizes should stay equal", kotlin.math.abs(out.topIconSizePx - out.bottomIconSizePx) < 0.01f)
    }

    @Test
    fun multiCharFunctionKeys_123AndZhEn_stackTopCornerCleanlyWithoutOverlap() {
        val out = CornerLegendLayoutMath.Out()
        val density = 3f
        val keyH = 34f * density
        CornerLegendLayoutMath.solve(
            out = out,
            keyWidth = 44f * density,
            keyHeight = keyH,
            density = density,
            fontScale = 1.2f,
            subScale = 1.5f,
            desiredMainPx = 13.5f * 1.2f * density,
            isShort = false,
            isEnter = false,
            hasTopText = false,
            hasTopIcon = true, // FLICK_CROSS on [123]
            isSimplifiedBadge = false,
            hasBottomText = false,
            hasBottomIcon = false,
        )
        val availH = keyH - out.padTopPx - out.padBottomPx
        val usedH = out.topVisualHeightPx + out.mainSizePx * 1.12f
        assertTrue("Expected stacked [123] icon + label ($usedH) <= availH ($availH)", usedH <= availH + 0.5f)
        assertTrue("Main label must shift downward below top-right icon", out.mainCenterYOffsetPx > 0f)
        assertTrue("Main label must shift slightly left away from top-right icon", out.mainCenterXOffsetPx < 0f)
    }

    @Test
    fun wideSpacebar_nudgesLabelDownLeftAwayFromMoveArrowsIcon() {
        val out = CornerLegendLayoutMath.Out()
        val density = 3f
        val keyW = 108f * density
        val keyH = 44f * density
        CornerLegendLayoutMath.solve(
            out = out,
            keyWidth = keyW,
            keyHeight = keyH,
            density = density,
            fontScale = 1.0f,
            subScale = 1.4f,
            desiredMainPx = 13.5f * density,
            isShort = false,
            isEnter = false,
            hasTopText = false,
            hasTopIcon = true, // MOVE_ARROWS
            isSimplifiedBadge = false,
            hasBottomText = false,
            hasBottomIcon = false,
        )
        assertTrue("Wide spacebar nudges label slightly down below MOVE_ARROWS icon", out.mainCenterYOffsetPx > 0f)
        assertTrue("Wide spacebar nudges label slightly left away from MOVE_ARROWS icon", out.mainCenterXOffsetPx < 0f)
        assertTrue("Wide spacebar restricts maxWidth to avoid MOVE_ARROWS icon", out.mainMaxWidthPx < keyW * 0.88f)
    }

    @Test
    fun normalHeightKey_preservesComfortableDualCornerSizes() {
        val out = CornerLegendLayoutMath.Out()
        val density = 3f
        CornerLegendLayoutMath.solve(
            out = out,
            keyWidth = 36f * density,
            keyHeight = 51f * density,
            density = density,
            fontScale = 1.0f,
            subScale = 1.0f,
            desiredMainPx = 19f * density,
            isShort = true,
            isEnter = false,
            hasTopText = true,
            hasTopIcon = false,
            isSimplifiedBadge = false,
            hasBottomText = true,
            hasBottomIcon = false,
        )
        assertTrue("Top text at 100% on 51dp key should stay ~8.5dp", out.topTextSizePx >= 8.0f * density)
        assertTrue("Bottom text at 100% on 51dp key should stay ~8.0dp", out.bottomTextSizePx >= 7.5f * density)
        val availH = 51f * density - out.padTopPx - out.padBottomPx
        assertTrue("Comfortable vertical breathing room", availH - out.topVisualHeightPx - out.bottomVisualHeightPx >= 12f * density)
    }
}

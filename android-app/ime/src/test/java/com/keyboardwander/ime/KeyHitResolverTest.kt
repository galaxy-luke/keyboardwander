package com.keyboardwander.ime

import com.keyboardwander.ipc.KeyboardWanderPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyHitResolverTest {

    @Test
    fun fivePercentInsetShrinksEdgesAndAbsorbsBorderAndGapTaps() {
        // Two 100x100 keys separated by a 10px visual gap: [0..100] and [110..210]
        val hb0 = KeyHitResolver.computeHitBounds(
            left = 0f, top = 0f, right = 100f, bottom = 100f,
            rowHeight = 100f, insetPercent = 5, minHitSizePx = 32f,
        )
        val hb1 = KeyHitResolver.computeHitBounds(
            left = 110f, top = 0f, right = 210f, bottom = 100f,
            rowHeight = 100f, insetPercent = 5, minHitSizePx = 32f,
        )
        assertEquals(5f, hb0.left, 0.01f)
        assertEquals(95f, hb0.right, 0.01f)
        assertEquals(5f, hb0.top, 0.01f)
        assertEquals(95f, hb0.bottom, 0.01f)

        val entries = listOf(
            KeyHitResolver.KeyHitEntry(hb0.left, hb0.top, hb0.right, hb0.bottom),
            KeyHitResolver.KeyHitEntry(hb1.left, hb1.top, hb1.right, hb1.bottom),
        )

        // Center of key 0 & key 1 hit cleanly
        assertEquals(0, KeyHitResolver.findKeyIndex(entries, 50f, 50f, insetPercent = 5))
        assertEquals(1, KeyHitResolver.findKeyIndex(entries, 160f, 50f, insetPercent = 5))

        // Inside visual edge of key 0 (x=97, within outer 5% moat) -> absorbed (-1)
        assertEquals(-1, KeyHitResolver.findKeyIndex(entries, 97f, 50f, insetPercent = 5))
        // Inside visual gap between key 0 and key 1 (x=105) -> absorbed (-1)
        assertEquals(-1, KeyHitResolver.findKeyIndex(entries, 105f, 50f, insetPercent = 5))
        // Inside visual edge of key 1 (x=113, within outer 5% moat) -> absorbed (-1)
        assertEquals(-1, KeyHitResolver.findKeyIndex(entries, 113f, 50f, insetPercent = 5))
        // Just inside key 1 inner hit zone (x=116) -> hits key 1
        assertEquals(1, KeyHitResolver.findKeyIndex(entries, 116f, 50f, insetPercent = 5))
    }

    @Test
    fun zeroPercentInsetUsesNearestEdgeSoWideSpacebarIsNotStolenByNarrowNeighbor() {
        // Narrow comma key [0..80] and wide Spacebar [90..490], gap [80..90]
        val entries = listOf(
            KeyHitResolver.KeyHitEntry(0f, 0f, 80f, 100f),
            KeyHitResolver.KeyHitEntry(90f, 0f, 490f, 100f),
        )

        // Tap at x=88 (2px from Spacebar edge, 8px from comma edge):
        // Old center-distance math would wrongly pick comma (center=40 -> dist=48 vs Spacebar center=290 -> dist=202).
        // Nearest-edge distance correctly picks Spacebar (index 1)!
        assertEquals(1, KeyHitResolver.findKeyIndex(entries, 88f, 50f, insetPercent = 0))
        // Tap at x=82 (2px from comma edge, 8px from Spacebar edge) -> picks comma (index 0)
        assertEquals(0, KeyHitResolver.findKeyIndex(entries, 82f, 50f, insetPercent = 0))
    }

    @Test
    fun wideKeyInsetCapsProportionallyAndPreservesMinimumClickableCore() {
        // Ultra-wide Spacebar (400px wide, 100px tall) at 10% inset
        val wide = KeyHitResolver.computeHitBounds(
            left = 0f, top = 0f, right = 400f, bottom = 100f,
            rowHeight = 100f, insetPercent = 10, minHitSizePx = 48f,
        )
        // Capped at rowHeight * 0.10 * 1.4 = 14px instead of 40px
        assertEquals(14f, wide.left, 0.01f)
        assertEquals(386f, wide.right, 0.01f)
        assertEquals(10f, wide.top, 0.01f)
        assertEquals(90f, wide.bottom, 0.01f)

        // Tiny key (50px wide) at 20% inset with minHitSizePx = 44px -> preserves >= 44px core
        val tiny = KeyHitResolver.computeHitBounds(
            left = 0f, top = 0f, right = 50f, bottom = 50f,
            rowHeight = 50f, insetPercent = 20, minHitSizePx = 44f,
        )
        assertTrue((tiny.right - tiny.left) >= 43.99f)
        assertFalse(tiny.right < tiny.left)
    }

    @Test
    fun unifiedHitInsetHandlesZeroAndFivePercentConsistentlyWithoutSpecialFrame() {
        val hb0 = KeyHitResolver.computeHitBounds(
            left = 0f, top = 0f, right = 100f, bottom = 100f,
            rowHeight = 100f, insetPercent = 0, minHitSizePx = 32f,
        )
        assertEquals(0f, hb0.left, 0.01f)
        assertEquals(0f, hb0.top, 0.01f)
        assertEquals(100f, hb0.right, 0.01f)
        assertEquals(100f, hb0.bottom, 0.01f)
        val entry0 = KeyHitResolver.KeyHitEntry(hb0.left, hb0.top, hb0.right, hb0.bottom)
        assertEquals(0, KeyHitResolver.findKeyIndex(listOf(entry0), 5f, 50f, insetPercent = 0))

        val hb5 = KeyHitResolver.computeHitBounds(
            left = 0f, top = 0f, right = 100f, bottom = 100f,
            rowHeight = 100f, insetPercent = 5, minHitSizePx = 32f,
        )
        assertEquals(5f, hb5.left, 0.01f)
        assertEquals(95f, hb5.right, 0.01f)
        val entry5 = KeyHitResolver.KeyHitEntry(hb5.left, hb5.top, hb5.right, hb5.bottom)
        assertEquals(-1, KeyHitResolver.findKeyIndex(listOf(entry5), 3f, 50f, insetPercent = 5))
        assertEquals(0, KeyHitResolver.findKeyIndex(listOf(entry5), 50f, 50f, insetPercent = 5))
    }

    @Test
    fun horizontalEdgePaddingAlignsBarsWithKeysAndPreservesOneHandedMargins() {
        val density = 3f

        val zero = KeyboardWanderImeService.computeHorizontalEdgePaddingPx(
            sideEdgePaddingDp = 0,
            sideMarginLeftDp = 0,
            sideMarginRightDp = 0,
            density = density,
        )
        assertEquals(0, zero.bodyLeftPx)
        assertEquals(0, zero.bodyRightPx)
        assertEquals(15, zero.barSidePx)
        assertEquals(24, zero.voiceLeftPx)
        assertEquals(30, zero.voiceRightPx)
        assertEquals(24, zero.translateSidePx)
        assertEquals(0, zero.bopomofoMarginPx)

        val narrowDef = KeyboardWanderImeService.computeHorizontalEdgePaddingPx(
            sideEdgePaddingDp = KeyboardWanderPrefs.DEFAULT_SIDE_EDGE_PADDING_DP,
            sideMarginLeftDp = 0,
            sideMarginRightDp = 0,
            density = density,
        )
        assertEquals(12, narrowDef.bodyLeftPx)
        assertEquals(12, narrowDef.bodyRightPx)
        assertEquals(19, narrowDef.barSidePx)
        assertEquals(24, narrowDef.voiceLeftPx)
        assertEquals(30, narrowDef.voiceRightPx)
        assertEquals(24, narrowDef.translateSidePx)
        assertEquals(12, narrowDef.bopomofoMarginPx)

        val narrowOneHanded = KeyboardWanderImeService.computeHorizontalEdgePaddingPx(
            sideEdgePaddingDp = KeyboardWanderPrefs.DEFAULT_SIDE_EDGE_PADDING_DP,
            sideMarginLeftDp = 20,
            sideMarginRightDp = 10,
            density = density,
        )
        assertEquals(72, narrowOneHanded.bodyLeftPx)
        assertEquals(42, narrowOneHanded.bodyRightPx)

        val def = KeyboardWanderImeService.computeHorizontalEdgePaddingPx(
            sideEdgePaddingDp = 8,
            sideMarginLeftDp = 0,
            sideMarginRightDp = 0,
            density = density,
        )
        assertEquals(24, def.bodyLeftPx)
        assertEquals(24, def.bodyRightPx)
        assertEquals(31, def.barSidePx)
        assertEquals(31, def.voiceLeftPx)
        assertEquals(31, def.voiceRightPx)
        assertEquals(31, def.translateSidePx)
        assertEquals(24, def.bopomofoMarginPx)

        val oneHanded = KeyboardWanderImeService.computeHorizontalEdgePaddingPx(
            sideEdgePaddingDp = 8,
            sideMarginLeftDp = 40,
            sideMarginRightDp = 0,
            density = density,
        )
        assertEquals(144, oneHanded.bodyLeftPx)
        assertEquals(24, oneHanded.bodyRightPx)

        val clamped = KeyboardWanderImeService.computeHorizontalEdgePaddingPx(
            sideEdgePaddingDp = 99,
            sideMarginLeftDp = -10,
            sideMarginRightDp = 200,
            density = density,
        )
        assertEquals(60, clamped.bodyLeftPx)
        assertEquals(330, clamped.bodyRightPx)
        assertEquals(67, clamped.barSidePx)
        assertEquals(60, clamped.bopomofoMarginPx)
    }
}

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
    fun boundarySensingResolvesAllEightDirectionsAndNeverDropsGapTaps() {
        // 3x3 grid of 100x100 keys with 10px horizontal gap & 12px vertical gap (5% inset moat on each)
        val keys = ArrayList<KeyHitResolver.KeyHitEntry>(9)
        for (r in 0 until 3) {
            for (c in 0 until 3) {
                val vl = c * 110f
                val vt = r * 112f
                val vr = vl + 100f
                val vb = vt + 100f
                val hb = KeyHitResolver.computeHitBounds(vl, vt, vr, vb, rowHeight = 100f, insetPercent = 5, minHitSizePx = 32f)
                keys.add(KeyHitResolver.KeyHitEntry(hb.left, hb.top, hb.right, hb.bottom, vl, vt, vr, vb))
            }
        }
        // Corner junction around center key (idx=4, [110..210, 112..212]):
        // NW junction center = (105, 106); leaning slightly SE hits center key (4), NW hits (0), NE hits (1), SW hits (3)
        assertEquals(0, KeyHitResolver.findKeyIndex(keys, 103f, 104f, insetPercent = 5, boundarySensing = true, rowHeightPx = 100f))
        assertEquals(1, KeyHitResolver.findKeyIndex(keys, 107f, 104f, insetPercent = 5, boundarySensing = true, rowHeightPx = 100f))
        assertEquals(3, KeyHitResolver.findKeyIndex(keys, 103f, 108f, insetPercent = 5, boundarySensing = true, rowHeightPx = 100f))
        assertEquals(4, KeyHitResolver.findKeyIndex(keys, 107f, 108f, insetPercent = 5, boundarySensing = true, rowHeightPx = 100f))

        // SE junction around center key (idx=4): center = (215, 218); leaning SE hits bottom-right key (8), S/E/SW/NE resolve cleanly
        assertEquals(8, KeyHitResolver.findKeyIndex(keys, 218f, 221f, insetPercent = 5, boundarySensing = true, rowHeightPx = 100f))
        assertEquals(7, KeyHitResolver.findKeyIndex(keys, 212f, 221f, insetPercent = 5, boundarySensing = true, rowHeightPx = 100f))
        assertEquals(5, KeyHitResolver.findKeyIndex(keys, 218f, 215f, insetPercent = 5, boundarySensing = true, rowHeightPx = 100f))

        // Visual edge inside 5% moat hits its own key instead of returning -1
        assertEquals(4, KeyHitResolver.findKeyIndex(keys, 112f, 160f, insetPercent = 5, boundarySensing = true, rowHeightPx = 100f))
        // Cardinal horizontal & vertical gaps
        assertEquals(3, KeyHitResolver.findKeyIndex(keys, 103f, 160f, insetPercent = 5, boundarySensing = true, rowHeightPx = 100f))
        assertEquals(4, KeyHitResolver.findKeyIndex(keys, 107f, 160f, insetPercent = 5, boundarySensing = true, rowHeightPx = 100f))
        assertEquals(1, KeyHitResolver.findKeyIndex(keys, 160f, 104f, insetPercent = 5, boundarySensing = true, rowHeightPx = 100f))
        assertEquals(4, KeyHitResolver.findKeyIndex(keys, 160f, 108f, insetPercent = 5, boundarySensing = true, rowHeightPx = 100f))
    }

    @Test
    fun boundarySensingFavorsDownwardStaggeredKeyAndProtectsNarrowKeyNextToSpacebar() {
        // Staggered row: Q [0..100, 0..100], W [110..210, 0..100], staggered A [50..150, 112..212]
        val staggered = listOf(
            KeyHitResolver.KeyHitEntry(5f, 5f, 95f, 95f, 0f, 0f, 100f, 100f),
            KeyHitResolver.KeyHitEntry(115f, 5f, 205f, 95f, 110f, 0f, 210f, 100f),
            KeyHitResolver.KeyHitEntry(55f, 117f, 145f, 207f, 50f, 112f, 150f, 212f),
        )
        // Gap at (105, 108) sits directly above staggered key A -> highest overlap proportion picks A (index 2)
        assertEquals(2, KeyHitResolver.findKeyIndex(staggered, 105f, 108f, insetPercent = 5, boundarySensing = true, rowHeightPx = 100f))

        // Tiny narrow key [66..80] next to wide Spacebar [90..490]
        val narrowVsWide = listOf(
            KeyHitResolver.KeyHitEntry(68f, 5f, 78f, 95f, 66f, 0f, 80f, 100f),
            KeyHitResolver.KeyHitEntry(95f, 5f, 485f, 95f, 90f, 0f, 490f, 100f),
        )
        // 2px from tiny key -> tiny key wins (0); 2px from Spacebar -> Spacebar wins (1)
        assertEquals(0, KeyHitResolver.findKeyIndex(narrowVsWide, 82f, 50f, insetPercent = 5, boundarySensing = true, rowHeightPx = 100f))
        assertEquals(1, KeyHitResolver.findKeyIndex(narrowVsWide, 88f, 50f, insetPercent = 5, boundarySensing = true, rowHeightPx = 100f))

        // Outer perimeter padding beyond sensing patch still snaps cleanly to nearest edge key
        assertEquals(1, KeyHitResolver.findKeyIndex(narrowVsWide, 560f, 50f, insetPercent = 5, boundarySensing = true, rowHeightPx = 100f))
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

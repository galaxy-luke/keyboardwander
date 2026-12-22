package com.keyboardwander.ime

import com.keyboardwander.ipc.KeyboardWanderPrefs
import org.junit.Assert.assertEquals
import org.junit.Test

class KeyHitResolverTest {

    @Test
    fun boundarySensingResolvesAllEightDirectionsAndNeverDropsGapTaps() {
        // 3x3 grid of 100x100 keys with 10px horizontal gap & 12px vertical gap (full visual bounds)
        val keys = ArrayList<KeyHitResolver.KeyHitEntry>(9)
        for (r in 0 until 3) {
            for (c in 0 until 3) {
                val vl = c * 110f
                val vt = r * 112f
                val vr = vl + 100f
                val vb = vt + 100f
                keys.add(KeyHitResolver.KeyHitEntry(vl, vt, vr, vb))
            }
        }
        // Corner junction around center key (idx=4, [110..210, 112..212]):
        // NW junction center = (105, 106); leaning slightly SE hits center key (4), NW hits (0), NE hits (1), SW hits (3)
        assertEquals(0, KeyHitResolver.findKeyIndex(keys, 103f, 104f, boundarySensing = true, rowHeightPx = 100f))
        assertEquals(1, KeyHitResolver.findKeyIndex(keys, 107f, 104f, boundarySensing = true, rowHeightPx = 100f))
        assertEquals(3, KeyHitResolver.findKeyIndex(keys, 103f, 108f, boundarySensing = true, rowHeightPx = 100f))
        assertEquals(4, KeyHitResolver.findKeyIndex(keys, 107f, 108f, boundarySensing = true, rowHeightPx = 100f))

        // SE junction around center key (idx=4): center = (215, 218); leaning SE hits bottom-right key (8), S/E/SW/NE resolve cleanly
        assertEquals(8, KeyHitResolver.findKeyIndex(keys, 218f, 221f, boundarySensing = true, rowHeightPx = 100f))
        assertEquals(7, KeyHitResolver.findKeyIndex(keys, 212f, 221f, boundarySensing = true, rowHeightPx = 100f))
        assertEquals(5, KeyHitResolver.findKeyIndex(keys, 218f, 215f, boundarySensing = true, rowHeightPx = 100f))

        // Direct visual edge always hits its own key immediately (no inset moat)
        assertEquals(4, KeyHitResolver.findKeyIndex(keys, 112f, 160f, boundarySensing = true, rowHeightPx = 100f))
        // Cardinal horizontal & vertical gaps
        assertEquals(3, KeyHitResolver.findKeyIndex(keys, 103f, 160f, boundarySensing = true, rowHeightPx = 100f))
        assertEquals(4, KeyHitResolver.findKeyIndex(keys, 107f, 160f, boundarySensing = true, rowHeightPx = 100f))
        assertEquals(1, KeyHitResolver.findKeyIndex(keys, 160f, 104f, boundarySensing = true, rowHeightPx = 100f))
        assertEquals(4, KeyHitResolver.findKeyIndex(keys, 160f, 108f, boundarySensing = true, rowHeightPx = 100f))
    }

    @Test
    fun boundarySensingHandlesWidenedMaxGapsWithoutDeadDrops() {
        // 3x3 grid simulating max gaps at 3x density: ~90px keycaps, 30px h-gap (10dp), 36px v-gap (12dp)
        val keys = ArrayList<KeyHitResolver.KeyHitEntry>(9)
        for (r in 0 until 3) {
            for (c in 0 until 3) {
                val vl = c * 120f
                val vt = r * 180f
                keys.add(KeyHitResolver.KeyHitEntry(vl, vt, vl + 90f, vt + 144f))
            }
        }
        // Horizontal gap between center (idx=4, x=120..210) and left (idx=3, x=0..90): midpoint x=105
        assertEquals(3, KeyHitResolver.findKeyIndex(keys, 101f, 250f, boundarySensing = true, rowHeightPx = 144f))
        assertEquals(4, KeyHitResolver.findKeyIndex(keys, 109f, 250f, boundarySensing = true, rowHeightPx = 144f))
        // Vertical gap between center (idx=4, y=180..324) and top (idx=1, y=0..144): midpoint y=162
        assertEquals(1, KeyHitResolver.findKeyIndex(keys, 165f, 158f, boundarySensing = true, rowHeightPx = 144f))
        assertEquals(4, KeyHitResolver.findKeyIndex(keys, 165f, 166f, boundarySensing = true, rowHeightPx = 144f))
        // Diagonal 4-way corner junction (105, 162): leaning into each quadrant hits its key
        assertEquals(0, KeyHitResolver.findKeyIndex(keys, 98f, 154f, boundarySensing = true, rowHeightPx = 144f))
        assertEquals(1, KeyHitResolver.findKeyIndex(keys, 112f, 154f, boundarySensing = true, rowHeightPx = 144f))
        assertEquals(3, KeyHitResolver.findKeyIndex(keys, 98f, 170f, boundarySensing = true, rowHeightPx = 144f))
        assertEquals(4, KeyHitResolver.findKeyIndex(keys, 112f, 170f, boundarySensing = true, rowHeightPx = 144f))
    }

    @Test
    fun boundarySensingFavorsDownwardStaggeredKeyAndProtectsNarrowKeyNextToSpacebar() {
        // Staggered row: Q [0..100, 0..100], W [110..210, 0..100], staggered A [50..150, 112..212]
        val staggered = listOf(
            KeyHitResolver.KeyHitEntry(0f, 0f, 100f, 100f),
            KeyHitResolver.KeyHitEntry(110f, 0f, 210f, 100f),
            KeyHitResolver.KeyHitEntry(50f, 112f, 150f, 212f),
        )
        // Gap at (105, 108) sits directly above staggered key A -> highest overlap proportion picks A (index 2)
        assertEquals(2, KeyHitResolver.findKeyIndex(staggered, 105f, 108f, boundarySensing = true, rowHeightPx = 100f))

        // Tiny narrow key [66..80] next to wide Spacebar [90..490]
        val narrowVsWide = listOf(
            KeyHitResolver.KeyHitEntry(66f, 0f, 80f, 100f),
            KeyHitResolver.KeyHitEntry(90f, 0f, 490f, 100f),
        )
        // 2px from tiny key -> tiny key wins (0); 2px from Spacebar -> Spacebar wins (1)
        assertEquals(0, KeyHitResolver.findKeyIndex(narrowVsWide, 82f, 50f, boundarySensing = true, rowHeightPx = 100f))
        assertEquals(1, KeyHitResolver.findKeyIndex(narrowVsWide, 88f, 50f, boundarySensing = true, rowHeightPx = 100f))

        // Outer perimeter padding beyond sensing patch still snaps cleanly to nearest edge key
        assertEquals(1, KeyHitResolver.findKeyIndex(narrowVsWide, 560f, 50f, boundarySensing = true, rowHeightPx = 100f))
    }

    @Test
    fun fallbackNearestEdgeUsesVisualBoundsWithoutDroppingOrWideKeyBias() {
        // Narrow comma key [0..80] and wide Spacebar [90..490], gap [80..90]
        val entries = listOf(
            KeyHitResolver.KeyHitEntry(0f, 0f, 80f, 100f),
            KeyHitResolver.KeyHitEntry(90f, 0f, 490f, 100f),
        )

        // Tap inside outer edge of comma (x=2) always hits comma cleanly (zero moat drop)
        assertEquals(0, KeyHitResolver.findKeyIndex(entries, 2f, 50f, boundarySensing = false))
        // Tap at x=88 (2px from Spacebar edge, 8px from comma edge) -> picks Spacebar (index 1)
        assertEquals(1, KeyHitResolver.findKeyIndex(entries, 88f, 50f, boundarySensing = false))
        // Tap at x=82 (2px from comma edge, 8px from Spacebar edge) -> picks comma (index 0)
        assertEquals(0, KeyHitResolver.findKeyIndex(entries, 82f, 50f, boundarySensing = false))
        // Empty entries still return -1
        assertEquals(-1, KeyHitResolver.findKeyIndex(emptyList(), 50f, 50f, boundarySensing = false))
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

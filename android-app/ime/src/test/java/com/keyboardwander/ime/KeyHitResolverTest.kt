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
    fun splitHandTouchBiasCompensatesLeftAndRightThumbParallaxWithSmoothCenterBlend() {
        // 4 columns x 2 rows across 440px width (keys 100x100 with 10px gap)
        val keys = ArrayList<KeyHitResolver.KeyHitEntry>(8)
        for (r in 0 until 2) {
            for (c in 0 until 4) {
                val vl = c * 110f
                val vt = r * 110f
                keys.add(KeyHitResolver.KeyHitEntry(vl, vt, vl + 100f, vt + 100f))
            }
        }
        // Left thumb lands up-right -> compensate down-left (-12px X, +12px Y)
        // Right thumb lands up-left -> compensate down-right (+12px X, +12px Y)
        val bias = KeyHitResolver.TouchBiasConfig(
            leftDxPx = -12f,
            leftDyPx = 12f,
            rightDxPx = 12f,
            rightDyPx = 12f,
        )
        val kbW = 440f

        // Left half: intending to tap bottom-left key (idx=4, [0..100, 110..210]),
        // finger lands slightly up-right inside top-second key's corner (106, 102) -> shifted to (94, 114) = key 4!
        assertEquals(
            4,
            KeyHitResolver.findKeyIndex(keys, 106f, 102f, boundarySensing = true, rowHeightPx = 100f, keyboardWidthPx = kbW, touchBias = bias),
        )

        // Right half: intending to tap bottom-right key (idx=7, [330..430, 110..210]),
        // finger lands slightly up-left at (324, 102) -> shifted to (336, 114) = key 7!
        assertEquals(
            7,
            KeyHitResolver.findKeyIndex(keys, 324f, 102f, boundarySensing = true, rowHeightPx = 100f, keyboardWidthPx = kbW, touchBias = bias),
        )

        // Center midpoint (x = 50% width = 220f): leftDx(-12) and rightDx(+12) blend smoothly to 0f!
        assertEquals(220f, KeyHitResolver.effectiveX(220f, 100f, kbW, 220f, bias), 0.001f)
        assertEquals(112f, KeyHitResolver.effectiveY(220f, 100f, kbW, 220f, bias), 0.001f)

        // Left edge clamping never goes negative
        assertEquals(0f, KeyHitResolver.effectiveX(4f, 100f, kbW, 220f, bias), 0.001f)

        // 12-zone (3x4) 2D bilinear spatial grid captures top vs bottom & outer vs inner differences!
        val gDx = FloatArray(12)
        val gDy = FloatArray(12)
        // Row 0 (top): left-outer=(-8, +10), left-inner=(-4, +6), right-inner=(+4, +6), right-outer=(+8, +10)
        // Row 2 (bottom): left-outer=(-2, -6), left-inner=(0, -4), right-inner=(0, -4), right-outer=(+2, -6)
        gDx[0] = -8f; gDy[0] = 10f
        gDx[1] = -4f; gDy[1] = 6f
        gDx[2] = 4f; gDy[2] = 6f
        gDx[3] = 8f; gDy[3] = 10f
        gDx[8] = -2f; gDy[8] = -6f
        gDx[9] = 0f; gDy[9] = -4f
        gDx[10] = 0f; gDy[10] = -4f
        gDx[11] = 2f; gDy[11] = -6f
        val spatial = KeyHitResolver.TouchBiasConfig(gridDxPx = gDx, gridDyPx = gDy)
        // Exact top-left-outer anchor (u=0.12, v=0.12) -> (-8, +10)
        assertEquals(100f - 8f, KeyHitResolver.effectiveX(100f, 30f, 1000f, 300f, spatial), 0.1f)
        assertEquals(30f + 10f, KeyHitResolver.effectiveY(100f, 30f, 1000f, 300f, spatial), 0.1f)
        // Exact bottom-right-outer anchor (u=0.88, v=0.72, real bottom letter row) -> (+2, -6)
        assertEquals(900f + 2f, KeyHitResolver.effectiveX(900f, 216f, 1000f, 300f, spatial), 0.1f)
        assertEquals(216f - 6f, KeyHitResolver.effectiveY(900f, 216f, 1000f, 300f, spatial), 0.1f)
        // Exact mid-row center midpoint (u=0.50, v=0.42) between row 1 anchors (all 0) -> (0, 0)
        assertEquals(500f, KeyHitResolver.effectiveX(500f, 126f, 1000f, 300f, spatial), 0.01f)
        assertEquals(126f, KeyHitResolver.effectiveY(500f, 126f, 1000f, 300f, spatial), 0.01f)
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

    @Test
    fun retargetGuardLocksFastTapsAndTinyMicroRollsOnOriginalKey() {
        val density = 3f // 12 dp = 36 px
        // Row 0 neighbor `˙` [100..200, 0..100], Row 1 pressed `ㄧ` [100..200, 108..208]
        // 1. Fast tap (< 140 ms) even with large 45 px upward thumb roll -> NEVER retarget
        assertEquals(
            false,
            KeyHitResolver.shouldRetargetPressedKey(
                holdMs = 80L,
                dragDistPx = 45f,
                density = density,
                effCurX = 150f,
                effCurY = 50f,
                pressedLeft = 100f,
                pressedTop = 108f,
                pressedRight = 200f,
                pressedBottom = 208f,
                hoveredLeft = 100f,
                hoveredTop = 0f,
                hoveredRight = 200f,
                hoveredBottom = 100f,
            ),
        )
        // 2. Slow hold (>= 140 ms) with tiny 18 px (6 dp < 12 dp) micro-roll -> NEVER retarget
        assertEquals(
            false,
            KeyHitResolver.shouldRetargetPressedKey(
                holdMs = 220L,
                dragDistPx = 18f,
                density = density,
                effCurX = 150f,
                effCurY = 50f,
                pressedLeft = 100f,
                pressedTop = 108f,
                pressedRight = 200f,
                pressedBottom = 208f,
                hoveredLeft = 100f,
                hoveredTop = 0f,
                hoveredRight = 200f,
                hoveredBottom = 100f,
            ),
        )
        // 3. Deliberate hold + >= 12 dp slide, but only grazing neighbor's outer bottom 10% edge -> NEVER retarget
        assertEquals(
            false,
            KeyHitResolver.shouldRetargetPressedKey(
                holdMs = 220L,
                dragDistPx = 42f,
                density = density,
                effCurX = 150f,
                effCurY = 92f, // within outer 16% margin of [0..100]
                pressedLeft = 100f,
                pressedTop = 108f,
                pressedRight = 200f,
                pressedBottom = 208f,
                hoveredLeft = 100f,
                hoveredTop = 0f,
                hoveredRight = 200f,
                hoveredBottom = 100f,
            ),
        )
        // 4. Deliberate hold >= 140 ms + >= 12 dp slide solidly into neighbor's inner core -> RETARGET
        assertEquals(
            true,
            KeyHitResolver.shouldRetargetPressedKey(
                holdMs = 220L,
                dragDistPx = 60f,
                density = density,
                effCurX = 150f,
                effCurY = 50f,
                pressedLeft = 100f,
                pressedTop = 108f,
                pressedRight = 200f,
                pressedBottom = 208f,
                hoveredLeft = 100f,
                hoveredTop = 0f,
                hoveredRight = 200f,
                hoveredBottom = 100f,
            ),
        )
    }

    @Test
    fun visualAnchorRowGradientAndSpaceRowDecay_alignCharRowsWithoutPullingSpacebar() {
        val kbW = 1000f
        val kbH = 500f
        val bias = KeyHitResolver.TouchBiasConfig(
            leftDxPx = 0f,
            leftDyPx = -10f,
            rightDxPx = 0f,
            rightDyPx = -10f,
            visualAnchorDxPx = 6f,
            visualAnchorDyPx = -4f,
            spaceRowFadeStartV = 0.78f,
            verticalRowGradient = true,
        )
        // Top row (v = 0.10): rowGradientScale ≈ 0.743 -> userDy ≈ -7.43, totalDy ≈ -11.43; dx = +6
        val topEffX = KeyHitResolver.effectiveX(200f, 50f, kbW, kbH, bias)
        val topEffY = KeyHitResolver.effectiveY(200f, 50f, kbW, kbH, bias)
        assertEquals(206f, topEffX, 0.2f)
        assertEquals(50f - 11.43f, topEffY, 0.4f)

        // Bottom char row (v = 0.75): rowGradientScale = 1.35 -> userDy = -13.5, totalDy = -17.5 (stronger upward!)
        val botCharEffY = KeyHitResolver.effectiveY(200f, 375f, kbW, kbH, bias)
        assertEquals(375f - 17.5f, botCharEffY, 0.4f)

        // Spacebar row (v = 0.92 >= 0.90): spaceRowAttenuation = 0.0 -> ZERO shift, never pulls Spacebar/ㄦ up!
        assertEquals(500f, KeyHitResolver.effectiveX(500f, 460f, kbW, kbH, bias), 0.01f)
        assertEquals(460f, KeyHitResolver.effectiveY(500f, 460f, kbW, kbH, bias), 0.01f)
    }

    @Test
    fun spaceRow_preservesExplicitUserHorizontalBiasWhileDecayingVisualAnchorAndVerticalBias() {
        val kbW = 1000f
        val kbH = 500f
        // 4-axis mode: leftDx = -12, rightDx = -10, plus vertical & optical offsets
        val simpleBias = KeyHitResolver.TouchBiasConfig(
            leftDxPx = -12f,
            leftDyPx = -10f,
            rightDxPx = -10f,
            rightDyPx = -8f,
            visualAnchorDxPx = 6f,
            visualAnchorDyPx = -4f,
            spaceRowFadeStartV = 0.78f,
            verticalRowGradient = true,
        )
        // Spacebar row (v = 0.92 >= 0.90): visualAnchorDxPx & all vertical dy decay to 0, userDx stays active!
        assertEquals(200f - 12f, KeyHitResolver.effectiveX(200f, 460f, kbW, kbH, simpleBias), 0.01f)
        assertEquals(800f - 10f, KeyHitResolver.effectiveX(800f, 460f, kbW, kbH, simpleBias), 0.01f)
        assertEquals(500f - 11f, KeyHitResolver.effectiveX(500f, 460f, kbW, kbH, simpleBias), 0.01f)
        assertEquals(460f, KeyHitResolver.effectiveY(200f, 460f, kbW, kbH, simpleBias), 0.01f)
        assertEquals(460f, KeyHitResolver.effectiveY(800f, 460f, kbW, kbH, simpleBias), 0.01f)

        // 12-zone grid mode: row 2 gridDx remains active on Spacebar row while gridDy decays to 0
        val gDx = FloatArray(12)
        val gDy = FloatArray(12)
        gDx[8] = -9f; gDx[9] = -7f; gDx[10] = -5f; gDx[11] = -3f
        gDy[8] = -10f; gDy[9] = -10f; gDy[10] = -10f; gDy[11] = -10f
        val gridBias = KeyHitResolver.TouchBiasConfig(
            gridDxPx = gDx,
            gridDyPx = gDy,
            visualAnchorDxPx = 6f,
            visualAnchorDyPx = -4f,
            spaceRowFadeStartV = 0.78f,
        )
        assertEquals(120f - 9f, KeyHitResolver.effectiveX(120f, 460f, kbW, kbH, gridBias), 0.01f)
        assertEquals(880f - 3f, KeyHitResolver.effectiveX(880f, 460f, kbW, kbH, gridBias), 0.01f)
        assertEquals(460f, KeyHitResolver.effectiveY(120f, 460f, kbW, kbH, gridBias), 0.01f)
    }

    @Test
    fun zhuyinLegalKeyEdgeGravity_rescuesOuterFringeSlipWithoutHijackingCenterTap() {
        // Simulated Daqian keys: idx 0 = 'ㄧ' [100..200, 0..100], idx 1 = 'ㄨ' [100..200, 108..208]
        // After typing 'ㄐ', 'ㄧ' is phonologically legal while 'ㄨ' is impossible!
        val specs = listOf(
            KeySpec(label = "ㄧ", code = 'u'.code, action = KeyAction.CHAR),
            KeySpec(label = "ㄨ", code = 'j'.code, action = KeyAction.CHAR),
            KeySpec(label = "空白 / 一聲", code = ' '.code, action = KeyAction.SPACE),
        )
        val maskAfterJi = ZhuyinLegalNextKeys.computeLegalKeyIndexMask("ㄐ", specs)
        assertEquals(1L, maskAfterJi) // ONLY 'ㄧ' (bit 0) is legal after 'ㄐ' (neither 'ㄨ' nor bare Space!)

        // After 'ㄐㄧ', Space (1st tone) IS legal while 'ㄨ' is not
        val maskAfterJiYi = ZhuyinLegalNextKeys.computeLegalKeyIndexMask("ㄐㄧ", specs)
        assertEquals(1L shl 2, maskAfterJiYi)

        // After completed tone 'ㄐㄧˋ', mask is 0 (disabled)
        assertEquals(0L, ZhuyinLegalNextKeys.computeLegalKeyIndexMask("ㄐㄧˋ", specs))

        val entries = listOf(
            KeyHitResolver.KeyHitEntry(100f, 0f, 200f, 100f),   // idx 0: ㄧ (legal)
            KeyHitResolver.KeyHitEntry(100f, 104f, 200f, 204f), // idx 1: ㄨ (illegal after ㄐ), 4px gap
        )
        // Outer fringe tap inside 'ㄨ' at y=105 (1px inside top edge, 5px from 'ㄧ' <= gravity 8px) -> rescued to 'ㄧ' (0)!
        assertEquals(
            0,
            KeyHitResolver.findKeyIndex(
                entries = entries,
                x = 150f,
                y = 105f,
                legalKeyBitmask = maskAfterJi,
                legalGravityPx = 8f,
            ),
        )
        // Dead-center tap inside 'ㄨ' at y=154 -> NEVER hijacked, stays on 'ㄨ' (1)!
        assertEquals(
            1,
            KeyHitResolver.findKeyIndex(
                entries = entries,
                x = 150f,
                y = 154f,
                legalKeyBitmask = maskAfterJi,
                legalGravityPx = 8f,
            ),
        )
    }
}

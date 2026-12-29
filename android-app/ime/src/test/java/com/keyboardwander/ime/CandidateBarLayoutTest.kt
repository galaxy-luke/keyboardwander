package com.keyboardwander.ime

import com.keyboardwander.ipc.ThemeCatalog
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidateBarLayoutTest {

    @Test
    fun twoRowPlan_fourSingleCharCards_splitsEvenlyAndStretches() {
        val (splitIdx, bottomCount, stretch) = CandidateBarView.computeTwoRowPlan(
            twoRowMode = true,
            candidatesSize = 4,
        )
        assertEquals(2, splitIdx)
        assertEquals(2, bottomCount)
        assertTrue(stretch)
    }

    @Test
    fun twoRowPlan_threeOrLessCards_staysTopRowAndStretches() {
        val (splitIdx, bottomCount, stretch) = CandidateBarView.computeTwoRowPlan(
            twoRowMode = true,
            candidatesSize = 3,
        )
        assertEquals(3, splitIdx)
        assertEquals(0, bottomCount)
        assertTrue(stretch)
    }

    @Test
    fun twoRowPlan_fifteenOrMoreCards_disablesStretchForConsistentScroll() {
        val (splitIdx, bottomCount, stretch) = CandidateBarView.computeTwoRowPlan(
            twoRowMode = true,
            candidatesSize = 15,
        )
        assertEquals(8, splitIdx)
        assertEquals(7, bottomCount)
        assertFalse(stretch)
    }

    @Test
    fun twoRowPlan_singleRowMode_neverStretches() {
        val (splitIdx, bottomCount, stretch) = CandidateBarView.computeTwoRowPlan(
            twoRowMode = false,
            candidatesSize = 4,
        )
        assertEquals(4, splitIdx)
        assertEquals(0, bottomCount)
        assertFalse(stretch)
    }

    @Test
    fun stretchedWidths_equalWeights_fitViewportExactlyWithoutOverflow() {
        val widths = CandidateBarView.computeStretchedWidths(
            availableWidthPx = 870,
            gapPx = 16,
            weights = floatArrayOf(140f, 140f),
        )
        assertArrayEquals(intArrayOf(427, 427), widths)
        assertEquals(870, widths.sum() + 16 * (widths.size - 1))
    }

    @Test
    fun stretchedWidths_oddRemainderAndUnequalWeights_sumExactToPixel() {
        val equal3 = CandidateBarView.computeStretchedWidths(
            availableWidthPx = 870,
            gapPx = 16,
            weights = floatArrayOf(1f, 1f, 1f),
        )
        assertArrayEquals(intArrayOf(280, 279, 279), equal3)
        assertEquals(870, equal3.sum() + 16 * 2)

        val prop = CandidateBarView.computeStretchedWidths(
            availableWidthPx = 1000,
            gapPx = 10,
            weights = floatArrayOf(100f, 200f, 100f),
        )
        assertEquals(1000, prop.sum() + 10 * 2)
        assertTrue(prop[1] > prop[0] && prop[0] == prop[2])
    }

    @Test
    fun stretchedWidths_edgeCases_neverNegativeOrOverflow() {
        assertArrayEquals(IntArray(0), CandidateBarView.computeStretchedWidths(500, 10, floatArrayOf()))
        assertArrayEquals(intArrayOf(0, 0), CandidateBarView.computeStretchedWidths(0, 10, floatArrayOf(1f, 1f)))
        assertArrayEquals(intArrayOf(0, 0, 0), CandidateBarView.computeStretchedWidths(10, 10, floatArrayOf(1f, 1f, 1f)))
        val badWeights = CandidateBarView.computeStretchedWidths(
            availableWidthPx = 300,
            gapPx = 10,
            weights = floatArrayOf(Float.NaN, -5f, 0f),
        )
        assertEquals(300, badWeights.sum() + 10 * 2)
        assertTrue(badWeights.all { it > 0 })
    }

    @Test
    fun rippleColor_adaptsAlphaToCardSurfaceLuminanceAndPreservesFgRgb() {
        val lightSurface = CandidateBarView.computeRippleColor(
            bgColor = 0xFFF6FAF9.toInt(),
            fgColor = 0xFF12201E.toInt(),
        )
        assertEquals(0x2E, (lightSurface ushr 24) and 0xFF)
        assertEquals(0x12201E, lightSurface and 0x00FFFFFF)

        val darkSurface = CandidateBarView.computeRippleColor(
            bgColor = 0xFF0F766E.toInt(),
            fgColor = 0xFFFFFFFF.toInt(),
        )
        assertEquals(0x3D, (darkSurface ushr 24) and 0xFF)
        assertEquals(0xFFFFFF, darkSurface and 0x00FFFFFF)

        val confirmDanger = CandidateBarView.computeRippleColor(
            bgColor = 0xFFC62828.toInt(),
            fgColor = 0xFFFFFFFF.toInt(),
        )
        assertEquals(0x3D, (confirmDanger ushr 24) and 0xFF)
        assertEquals(0xFFFFFF, confirmDanger and 0x00FFFFFF)

        // Mid-gray #808080 has WCAG linear luminance ~0.216 (< 0.5), unlike raw sRGB ~0.502
        val midGray = CandidateBarView.computeRippleColor(
            bgColor = 0xFF808080.toInt(),
            fgColor = 0xAAFFFFFF.toInt(),
        )
        assertEquals(0x3D, (midGray ushr 24) and 0xFF)
        assertEquals(0xFFFFFF, midGray and 0x00FFFFFF)
    }

    @Test
    fun pressedBgColor_blendsVisiblyIncludingConfirmCardAndPreservesWcagAcrossAllThemes() {
        for (p in ThemeCatalog.all) {
            val normalBg = if (p.isDark) p.keyBg else p.appBg
            val cases = listOf(
                Triple("normal", normalBg, p.keyMainText),
                Triple("primary", p.candPrimaryBg, p.candPrimaryText),
                Triple("confirm", p.accentBg, p.accentText),
            )
            for ((kind, bg, fg) in cases) {
                val pressed = CandidateBarView.computePressedBgColor(bg, p.accentBg, fg)
                assertEquals("${p.id}/$kind opaque", 0xFF, (pressed ushr 24) and 0xFF)
                assertFalse("${p.id}/$kind press must visibly change fill", pressed == bg)
                val baseRatio = CandidateBarView.contrastRatio(fg, bg)
                if (baseRatio >= 4.5) {
                    val pressedRatio = CandidateBarView.contrastRatio(fg, pressed)
                    assertTrue(
                        "${p.id}/$kind pressed contrast=$pressedRatio < 4.5 (base=$baseRatio)",
                        pressedRatio >= 4.5,
                    )
                }
            }
        }
    }

    @Test
    fun touchPressCancellationAndGhostCapEnforcedCleanly() {
        assertFalse(CandidateBarView.shouldCancelTouchPress(0f, 0f, 24f))
        assertFalse(CandidateBarView.shouldCancelTouchPress(24f, -24f, 24f))
        assertTrue(CandidateBarView.shouldCancelTouchPress(25f, 0f, 24f))
        assertTrue(CandidateBarView.shouldCancelTouchPress(0f, -25f, 24f))

        val cancels = ArrayList<() -> Unit>()
        val evicted = ArrayList<Int>()
        for (i in 1..6) {
            CandidateBarView.evictOldestGhosts(cancels, maxConcurrent = 4)
            lateinit var fn: () -> Unit
            fn = {
                evicted.add(i)
                cancels.remove(fn)
            }
            cancels.add(fn)
            assertTrue(cancels.size <= 4)
        }
        assertEquals(listOf(1, 2), evicted)
        assertEquals(4, cancels.size)
    }

    @Test
    fun ghostFrame_flashesBrightThenFloatsUpAndFadesOutCleanly() {
        val liftPx = 15f
        val start = CandidateBarView.computeGhostFrame(0f, liftPx)
        assertEquals(1f, start.alpha, 0.0001f)
        assertEquals(0f, start.translateYPx, 0.0001f)
        assertEquals(1f, start.scale, 0.0001f)

        val flashPeak = CandidateBarView.computeGhostFrame(0.22f, liftPx)
        assertEquals(1f, flashPeak.alpha, 0.0001f)
        assertTrue(flashPeak.scale > 1.03f)
        assertTrue(flashPeak.translateYPx < 0f)

        val mid = CandidateBarView.computeGhostFrame(0.60f, liftPx)
        assertTrue(mid.alpha in 0.5f..0.95f)
        assertTrue(mid.translateYPx < flashPeak.translateYPx)

        val end = CandidateBarView.computeGhostFrame(1f, liftPx)
        assertEquals(0f, end.alpha, 0.0001f)
        assertEquals(-liftPx, end.translateYPx, 0.0001f)

        // Out-of-range inputs clamp cleanly
        assertEquals(1f, CandidateBarView.computeGhostFrame(-0.5f, liftPx).alpha, 0.0001f)
        assertEquals(0f, CandidateBarView.computeGhostFrame(1.5f, liftPx).alpha, 0.0001f)
    }
}

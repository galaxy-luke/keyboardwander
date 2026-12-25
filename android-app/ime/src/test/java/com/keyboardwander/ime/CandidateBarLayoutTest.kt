package com.keyboardwander.ime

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
}

package com.keyboardwander.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class VoiceSegmentSplitterTest {

    @Test
    fun findQuietestSplitIndex_picksNaturalBreathDipInsideTail() {
        val sr = VoiceSegmentSplitter.DEFAULT_SAMPLE_RATE
        val len = sr * 8 // 8 seconds
        val pcm = FloatArray(len) { i ->
            (0.45 * sin(i * 0.09)).toFloat()
        }
        // Carve a 60ms quiet micro-breath centered at 7.20s
        val dipStart = (sr * 7.17f).toInt()
        val dipEnd = (sr * 7.23f).toInt()
        for (i in dipStart until dipEnd) {
            pcm[i] = 0.002f
        }

        val split = VoiceSegmentSplitter.findQuietestSplitIndex(pcm, len)
        assertTrue(
            "Expected split inside breath dip [$dipStart, $dipEnd), got $split",
            split in dipStart until dipEnd,
        )
    }

    @Test
    fun findQuietestSplitIndex_respectsMinTailAndSafeBoundsForContinuousEnergy() {
        val sr = VoiceSegmentSplitter.DEFAULT_SAMPLE_RATE
        val len = sr * 8
        val pcm = FloatArray(len) { 0.35f } // constant steady energy, no silence
        val split = VoiceSegmentSplitter.findQuietestSplitIndex(pcm, len)
        val minTail = VoiceSegmentSplitter.DEFAULT_MIN_TAIL_SAMPLES
        assertTrue("Split ($split) must leave >= minTail ($minTail)", len - split >= minTail - VoiceSegmentSplitter.DEFAULT_WINDOW_SAMPLES)
        assertTrue("Split ($split) must stay inside last search tail", split >= len - VoiceSegmentSplitter.DEFAULT_SEARCH_TAIL_SAMPLES)
    }

    @Test
    fun findQuietestSplitIndex_handlesEmptyAndTinyBuffersSafely() {
        assertEquals(0, VoiceSegmentSplitter.findQuietestSplitIndex(FloatArray(0), 0))
        val tiny = FloatArray(100) { 0.2f }
        val split = VoiceSegmentSplitter.findQuietestSplitIndex(tiny, tiny.size)
        assertTrue(split in 1..tiny.size)
    }
}

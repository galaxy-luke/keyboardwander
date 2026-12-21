package com.keyboardwander.ipc

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VoicePreRollRingBufferTest {

    @Test
    fun ringBuffer_hasZeroAndroidImports() {
        val candidates = listOf(
            File("src/main/java/com/keyboardwander/ipc/VoicePreRollRingBuffer.kt"),
            File("ipc-contract/src/main/java/com/keyboardwander/ipc/VoicePreRollRingBuffer.kt"),
            File("android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/VoicePreRollRingBuffer.kt"),
        )
        val file = candidates.firstOrNull { it.isFile }
        assertTrue("VoicePreRollRingBuffer.kt not found", file != null)
        assertTrue(!file!!.readText().contains("import android."))
    }

    @Test
    fun prependPreRoll_restoresLeadSamplesWithoutCrossingStreamStart() {
        val ring = VoicePreRollRingBuffer(capacitySamples = 100)
        val stream = FloatArray(20) { (it + 1).toFloat() }
        ring.append(stream)

        val seg = FloatArray(5) { (it + 11).toFloat() }
        val padded = ring.prependPreRoll(segmentStart = 10L, segmentSamples = seg, leadSamples = 4)
        assertArrayEquals(
            floatArrayOf(7f, 8f, 9f, 10f, 11f, 12f, 13f, 14f, 15f),
            padded,
            0.0001f,
        )

        val ring2 = VoicePreRollRingBuffer(capacitySamples = 100)
        ring2.append(stream)
        val clampedAtZero = ring2.prependPreRoll(segmentStart = 2L, segmentSamples = floatArrayOf(3f, 4f), leadSamples = 10)
        assertArrayEquals(floatArrayOf(1f, 2f, 3f, 4f), clampedAtZero, 0.0001f)
    }

    @Test
    fun prependPreRoll_preventsDuplicatingPreviousSegmentTailAndHandlesWrapAround() {
        val ring = VoicePreRollRingBuffer(capacitySamples = 10)
        val stream1 = FloatArray(14) { it.toFloat() } // 0..13 wrapped in cap=10 -> holds 4..13
        ring.append(stream1)

        // Segment 1: [6..10) with lead 3 -> prepends [4,5] (since oldestAvailable = 4)
        val seg1 = ring.prependPreRoll(segmentStart = 6L, segmentSamples = floatArrayOf(6f, 7f, 8f, 9f), leadSamples = 3)
        assertArrayEquals(floatArrayOf(4f, 5f, 6f, 7f, 8f, 9f), seg1, 0.0001f)
        assertEquals(10L, ring.lastSegmentEndSample)

        // Segment 2: [11..14) with lead 5 -> clamped by lastSegmentEndSample=10, prepends ONLY [10]
        val seg2 = ring.prependPreRoll(segmentStart = 11L, segmentSamples = floatArrayOf(11f, 12f, 13f), leadSamples = 5)
        assertArrayEquals(floatArrayOf(10f, 11f, 12f, 13f), seg2, 0.0001f)
    }

    @Test
    fun reset_invokesWipeAndClearsCounters() {
        val ring = VoicePreRollRingBuffer(capacitySamples = 8)
        ring.append(floatArrayOf(1f, 2f, 3f, 4f))
        var wiped = false
        ring.reset { buf ->
            wiped = true
            buf.fill(0f)
        }
        assertTrue(wiped)
        assertEquals(0L, ring.totalWritten)
        assertEquals(0L, ring.lastSegmentEndSample)
    }

    @Test
    fun copyTailSamples_returnsChronologicalTailAcrossWrapAround() {
        val ring = VoicePreRollRingBuffer(capacitySamples = 6)
        assertArrayEquals(floatArrayOf(), ring.copyTailSamples(4), 0.0001f)

        ring.append(floatArrayOf(1f, 2f, 3f))
        assertArrayEquals(floatArrayOf(2f, 3f), ring.copyTailSamples(2), 0.0001f)
        assertArrayEquals(floatArrayOf(1f, 2f, 3f), ring.copyTailSamples(10), 0.0001f)

        // Wrap around capacity=6: append 4..10 -> buffer holds [5, 6, 7, 8, 9, 10]
        ring.append(floatArrayOf(4f, 5f, 6f, 7f, 8f, 9f, 10f))
        assertArrayEquals(floatArrayOf(7f, 8f, 9f, 10f), ring.copyTailSamples(4), 0.0001f)
        assertArrayEquals(floatArrayOf(5f, 6f, 7f, 8f, 9f, 10f), ring.copyTailSamples(12), 0.0001f)
    }
}

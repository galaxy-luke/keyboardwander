package com.keyboardwander.ipc

/**
 * Pure Kotlin fixed circular PCM buffer aligned 1:1 with Silero VAD sample offsets.
 * Allows prepending exact pre-roll audio before [SpeechSegment.start] so soft initial
 * syllables (first 1-2 characters) are never clipped, without duplicating the tail of
 * the previous segment onto the head of the next segment.
 *
 * Zero android.* imports (100% JVM unit-testable and Gate 4C1 clean).
 */
class VoicePreRollRingBuffer(
    private val capacitySamples: Int = DEFAULT_CAPACITY_SAMPLES,
) {
    init {
        require(capacitySamples > 0) { "capacitySamples must be > 0" }
    }

    private val buffer = FloatArray(capacitySamples)
    var totalWritten: Long = 0L
        private set
    var lastSegmentEndSample: Long = 0L
        private set

    fun append(src: FloatArray, offset: Int = 0, length: Int = src.size - offset) {
        if (length <= 0) return
        val safeOff = offset.coerceIn(0, src.size)
        val safeLen = length.coerceIn(0, src.size - safeOff)
        if (safeLen <= 0) return

        val srcStart: Int
        val copyLen: Int
        if (safeLen >= capacitySamples) {
            srcStart = safeOff + (safeLen - capacitySamples)
            copyLen = capacitySamples
            totalWritten += (safeLen - capacitySamples)
        } else {
            srcStart = safeOff
            copyLen = safeLen
        }

        val writePos = (totalWritten % capacitySamples).toInt()
        val firstChunk = minOf(copyLen, capacitySamples - writePos)
        System.arraycopy(src, srcStart, buffer, writePos, firstChunk)
        val rem = copyLen - firstChunk
        if (rem > 0) {
            System.arraycopy(src, srcStart + firstChunk, buffer, 0, rem)
        }
        totalWritten += copyLen
    }

    fun prependPreRoll(
        segmentStart: Long,
        segmentSamples: FloatArray,
        leadSamples: Int,
    ): FloatArray {
        val safeStart = segmentStart.coerceAtLeast(0L)
        val safeLead = leadSamples.coerceAtLeast(0)
        val oldestAvailable = (totalWritten - capacitySamples).coerceAtLeast(0L)
        val desiredStart = (safeStart - safeLead)
            .coerceAtLeast(lastSegmentEndSample)
            .coerceAtLeast(oldestAvailable)
        val availableEnd = minOf(safeStart, totalWritten)
        val prependLen = (availableEnd - desiredStart).coerceIn(0L, safeLead.toLong()).toInt()

        val segEnd = safeStart + segmentSamples.size
        if (segEnd > lastSegmentEndSample) {
            lastSegmentEndSample = segEnd
        }

        if (prependLen <= 0) {
            return segmentSamples.copyOf()
        }

        val out = FloatArray(prependLen + segmentSamples.size)
        val ringStart = (desiredStart % capacitySamples).toInt()
        val firstChunk = minOf(prependLen, capacitySamples - ringStart)
        System.arraycopy(buffer, ringStart, out, 0, firstChunk)
        val rem = prependLen - firstChunk
        if (rem > 0) {
            System.arraycopy(buffer, 0, out, firstChunk, rem)
        }
        System.arraycopy(segmentSamples, 0, out, prependLen, segmentSamples.size)
        return out
    }

    /** Copies up to [maxSamples] of the most recently appended audio in chronological order. */
    fun copyTailSamples(maxSamples: Int): FloatArray {
        val available = minOf(totalWritten, capacitySamples.toLong()).toInt()
        val take = minOf(maxSamples.coerceAtLeast(0), available)
        if (take <= 0) return FloatArray(0)
        val startSample = totalWritten - take
        val out = FloatArray(take)
        val ringStart = (startSample % capacitySamples).toInt()
        val firstChunk = minOf(take, capacitySamples - ringStart)
        System.arraycopy(buffer, ringStart, out, 0, firstChunk)
        val rem = take - firstChunk
        if (rem > 0) {
            System.arraycopy(buffer, 0, out, firstChunk, rem)
        }
        return out
    }

    fun reset(wipeAction: (FloatArray) -> Unit = { it.fill(0f) }) {
        wipeAction(buffer)
        totalWritten = 0L
        lastSegmentEndSample = 0L
    }

    companion object {
        const val DEFAULT_CAPACITY_SAMPLES = 16_000 * 18 // 18s @ 16 kHz (~1.15 MB)
    }
}

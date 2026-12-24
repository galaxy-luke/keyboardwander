package com.keyboardwander.ipc

/**
 * Pure Kotlin energy-dip splitter for long continuous offline-voice monologues.
 * When a speaker talks past the auto-split horizon (~8s) without a Silero VAD silence pause,
 * finds the quietest short RMS frame near the tail (natural inter-syllable micro-breath) so
 * audio commits seamlessly without freezing preview, overflowing the PCM buffer, or clipping words.
 *
 * Zero android.* imports (100% JVM unit-testable and Gate 4C1 clean).
 */
object VoiceSegmentSplitter {
    const val DEFAULT_SAMPLE_RATE = 16_000
    const val DEFAULT_SEARCH_TAIL_SAMPLES = (DEFAULT_SAMPLE_RATE * 1.4f).toInt() // last 1.4s
    const val DEFAULT_MIN_TAIL_SAMPLES = (DEFAULT_SAMPLE_RATE * 0.16f).toInt()   // retain >= 160ms
    const val DEFAULT_WINDOW_SAMPLES = 256 // 16ms RMS frame @ 16 kHz
    const val DEFAULT_STEP_SAMPLES = 128   // 8ms stride

    /**
     * Returns the optimal split offset within [0 .. length] at the midpoint of the lowest-energy
     * frame in `[length - searchTailSamples .. length - minTailSamples]`.
     */
    fun findQuietestSplitIndex(
        samples: FloatArray,
        length: Int = samples.size,
        searchTailSamples: Int = DEFAULT_SEARCH_TAIL_SAMPLES,
        minTailSamples: Int = DEFAULT_MIN_TAIL_SAMPLES,
        windowSamples: Int = DEFAULT_WINDOW_SAMPLES,
        stepSamples: Int = DEFAULT_STEP_SAMPLES,
    ): Int {
        val safeLen = length.coerceIn(0, samples.size)
        if (safeLen <= 0) return 0
        val safeMinTail = minTailSamples.coerceIn(0, safeLen / 2)
        val fallback = (safeLen - safeMinTail).coerceIn(1, safeLen)
        val safeWin = windowSamples.coerceAtLeast(1)
        val safeStep = stepSamples.coerceAtLeast(1)
        if (safeLen <= safeWin + safeMinTail) return fallback

        val searchEndExclusive = safeLen - safeMinTail
        val searchStart = (safeLen - searchTailSamples.coerceAtLeast(safeWin))
            .coerceIn(0, (searchEndExclusive - safeWin).coerceAtLeast(0))
        if (searchEndExclusive - searchStart < safeWin) return fallback

        var bestStart = searchStart
        var bestEnergy = Double.POSITIVE_INFINITY
        var pos = searchStart
        val lastStart = searchEndExclusive - safeWin
        while (pos <= lastStart) {
            var sumSq = 0.0
            val end = pos + safeWin
            for (i in pos until end) {
                val v = samples[i].toDouble()
                sumSq += v * v
            }
            if (sumSq < bestEnergy) {
                bestEnergy = sumSq
                bestStart = pos
            }
            pos += safeStep
        }
        return (bestStart + safeWin / 2).coerceIn(1, safeLen - 1)
    }
}

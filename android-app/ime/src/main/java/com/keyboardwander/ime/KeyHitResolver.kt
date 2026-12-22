package com.keyboardwander.ime

/**
 * Pure geometry & hit-testing helper for key touch zones.
 *
 * Guarantees:
 *  - Visual keycap bounds and visual label bounds are NEVER altered or shrunk.
 *  - Direct hits inside a key's visual bounds always win immediately.
 *  - When `boundarySensing == true` (default): taps landing in inter-key gaps are resolved across
 *    all 8 surrounding directions (N/NE/E/SE/S/SW/W/NW) by computing each neighbor's overlap area
 *    inside a fingertip sensing patch centered on `(x, y)`, weighted by normalized edge proximity
 *    (so narrow keys hug nearby taps and wide keys never steal edges).
 *  - When `boundarySensing == false`: inter-key gaps resolve directly by nearest-edge squared
 *    distance (fixing wide-key vs narrow-key center-distance bias without any dead-zone drop).
 */
internal object KeyHitResolver {

    data class KeyHitEntry(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    ) {
        fun contains(x: Float, y: Float): Boolean =
            x >= left && x <= right && y >= top && y <= bottom
    }

    /**
     * Resolves a touch coordinate `(x, y)` to a key index in [entries], or `-1` only if empty.
     */
    fun findKeyIndex(
        entries: List<KeyHitEntry>,
        x: Float,
        y: Float,
        boundarySensing: Boolean = true,
        rowHeightPx: Float = 0f,
    ): Int {
        if (entries.isEmpty()) return -1

        // 1. Direct hit inside a key's full visual bounds always wins immediately.
        for (i in entries.indices) {
            if (entries[i].contains(x, y)) return i
        }

        // 2. Smart 8-direction boundary sensing: zero dead gaps inside the keyboard grid.
        if (boundarySensing) {
            return findBestGapNeighbor(entries, x, y, rowHeightPx)
        }

        // 3. Fallback when smart sensing is disabled: nearest-edge squared distance.
        return findNearestEdgeFallback(entries, x, y)
    }

    /**
     * Projects a square fingertip sensing patch centered on `(x, y)` and picks the surrounding
     * key with the strongest 8-direction overlap proportion weighted by normalized edge proximity.
     * Zero heap allocations; O(N) over ~40-60 keys (< 2 µs per tap).
     */
    private fun findBestGapNeighbor(
        entries: List<KeyHitEntry>,
        x: Float,
        y: Float,
        rowHeightPx: Float,
    ): Int {
        val refHeight = if (rowHeightPx > 0f) {
            rowHeightPx
        } else {
            var maxH = 0f
            for (i in entries.indices) {
                val h = entries[i].bottom - entries[i].top
                if (h > maxH) maxH = h
            }
            if (maxH > 0f) maxH else 48f
        }
        val radius = (refHeight * 0.35f).coerceAtLeast(10f)
        val patchL = x - radius
        val patchT = y - radius
        val patchR = x + radius
        val patchB = y + radius

        var bestIdx = -1
        var bestScore = -1f
        var bestEdgeDistSq = Float.MAX_VALUE
        var bestNormCenterDistSq = Float.MAX_VALUE

        for (i in entries.indices) {
            val e = entries[i]
            val ovW = (minOf(patchR, e.right) - maxOf(patchL, e.left)).coerceAtLeast(0f)
            val ovH = (minOf(patchB, e.bottom) - maxOf(patchT, e.top)).coerceAtLeast(0f)
            val overlapArea = ovW * ovH
            if (overlapArea <= 0f) continue

            val dx = when {
                x < e.left -> e.left - x
                x > e.right -> x - e.right
                else -> 0f
            }
            val dy = when {
                y < e.top -> e.top - y
                y > e.bottom -> y - e.bottom
                else -> 0f
            }
            val edgeDistSq = dx * dx + dy * dy
            val edgeDist = kotlin.math.sqrt(edgeDistSq)
            val score = overlapArea / ((edgeDist / radius) + 0.05f)

            val hw = ((e.right - e.left) * 0.5f).coerceAtLeast(1f)
            val hh = ((e.bottom - e.top) * 0.5f).coerceAtLeast(1f)
            val ncx = (x - (e.left + e.right) * 0.5f) / hw
            val ncy = (y - (e.top + e.bottom) * 0.5f) / hh
            val normCenterSq = ncx * ncx + ncy * ncy

            val isTie = bestIdx >= 0 && kotlin.math.abs(score - bestScore) <= bestScore * 0.01f
            if (bestIdx < 0 || (score > bestScore && !isTie)) {
                bestScore = score
                bestEdgeDistSq = edgeDistSq
                bestNormCenterDistSq = normCenterSq
                bestIdx = i
            } else if (isTie && (
                    edgeDistSq < bestEdgeDistSq - 0.5f ||
                        (kotlin.math.abs(edgeDistSq - bestEdgeDistSq) <= 0.5f && normCenterSq < bestNormCenterDistSq)
                    )
            ) {
                bestScore = score
                bestEdgeDistSq = edgeDistSq
                bestNormCenterDistSq = normCenterSq
                bestIdx = i
            }
        }

        return if (bestIdx >= 0) bestIdx else findNearestEdgeFallback(entries, x, y)
    }

    private fun findNearestEdgeFallback(
        entries: List<KeyHitEntry>,
        x: Float,
        y: Float,
    ): Int {
        var bestIdx = -1
        var bestEdgeDistSq = Float.MAX_VALUE
        var bestNormCenterDistSq = Float.MAX_VALUE
        for (i in entries.indices) {
            val e = entries[i]
            val dx = when {
                x < e.left -> e.left - x
                x > e.right -> x - e.right
                else -> 0f
            }
            val dy = when {
                y < e.top -> e.top - y
                y > e.bottom -> y - e.bottom
                else -> 0f
            }
            val edgeDistSq = dx * dx + dy * dy
            val hw = ((e.right - e.left) * 0.5f).coerceAtLeast(1f)
            val hh = ((e.bottom - e.top) * 0.5f).coerceAtLeast(1f)
            val ncx = (x - (e.left + e.right) * 0.5f) / hw
            val ncy = (y - (e.top + e.bottom) * 0.5f) / hh
            val normCenterSq = ncx * ncx + ncy * ncy

            if (edgeDistSq < bestEdgeDistSq - 0.5f ||
                (kotlin.math.abs(edgeDistSq - bestEdgeDistSq) <= 0.5f && normCenterSq < bestNormCenterDistSq)
            ) {
                bestEdgeDistSq = edgeDistSq
                bestNormCenterDistSq = normCenterSq
                bestIdx = i
            }
        }
        return bestIdx
    }
}

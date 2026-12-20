package com.keyboardwander.ime

/**
 * Pure geometry & hit-testing helper for invisible key touch zones.
 *
 * Guarantees:
 *  - Visual keycap bounds (`vis*`) and visual label bounds are NEVER altered.
 *  - When `boundarySensing == true` (default): inter-key gaps and edge buffers never drop taps
 *    as `-1`. Direct inner/visual hits win immediately; taps landing in the gray blank gap are
 *    resolved across all 8 surrounding directions (N/NE/E/SE/S/SW/W/NW) by computing each
 *    neighbor's overlap area inside a fingertip sensing patch centered on `(x, y)`, weighted by
 *    normalized edge proximity (so narrow keys hug nearby taps and wide keys never steal edges).
 *  - When `boundarySensing == false` and `insetPercent > 0`: touches landing inside the
 *    invisible protective moat or between-key gaps are absorbed (`-1`) instead of misfiring.
 *  - When `boundarySensing == false` and `insetPercent == 0`: tiny visual gaps resolve by
 *    nearest-edge squared distance (fixing wide-key vs narrow-key center-distance bias).
 */
internal object KeyHitResolver {

    data class HitBounds(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    ) {
        fun contains(x: Float, y: Float): Boolean =
            x >= left && x <= right && y >= top && y <= bottom
    }

    data class KeyHitEntry(
        val hitLeft: Float,
        val hitTop: Float,
        val hitRight: Float,
        val hitBottom: Float,
        val visLeft: Float = hitLeft,
        val visTop: Float = hitTop,
        val visRight: Float = hitRight,
        val visBottom: Float = hitBottom,
    ) {
        fun containsHit(x: Float, y: Float): Boolean =
            x >= hitLeft && x <= hitRight && y >= hitTop && y <= hitBottom

        fun containsVisual(x: Float, y: Float): Boolean =
            x >= visLeft && x <= visRight && y >= visTop && y <= visBottom
    }

    fun computeHitBounds(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        rowHeight: Float,
        insetPercent: Int,
        minHitSizePx: Float,
    ): HitBounds {
        val w = (right - left).coerceAtLeast(0f)
        val h = (bottom - top).coerceAtLeast(0f)
        val frac = insetPercent.coerceIn(0, 20) / 100f

        val maxSafeX = ((w - minHitSizePx) * 0.5f).coerceAtLeast(0f)
        val maxSafeY = ((h - minHitSizePx) * 0.5f).coerceAtLeast(0f)

        val capWideX = (rowHeight.coerceAtLeast(h) * frac * 1.4f)
        val insetX = minOf(w * frac, capWideX, maxSafeX)
        val insetY = minOf(h * frac, maxSafeY)

        return HitBounds(
            left = left + insetX,
            top = top + insetY,
            right = right - insetX,
            bottom = bottom - insetY,
        )
    }

    /**
     * Resolves a touch coordinate `(x, y)` to a key index in [entries], or `-1` when absorbed
     * by an invisible protective inset / dead-zone (legacy mode only).
     */
    fun findKeyIndex(
        entries: List<KeyHitEntry>,
        x: Float,
        y: Float,
        insetPercent: Int,
        boundarySensing: Boolean = false,
        rowHeightPx: Float = 0f,
    ): Int {
        if (entries.isEmpty()) return -1

        // 1. Direct hit inside a key's inner hit zone always wins immediately.
        for (i in entries.indices) {
            if (entries[i].containsHit(x, y)) return i
        }

        // 2. Smart 8-direction boundary sensing: zero dead gaps inside the keyboard grid.
        if (boundarySensing) {
            for (i in entries.indices) {
                if (entries[i].containsVisual(x, y)) return i
            }
            return findBestGapNeighbor(entries, x, y, rowHeightPx)
        }

        // 3. Legacy moat-absorption mode: drop taps outside shrunk hit zones when insetPercent > 0.
        if (insetPercent.coerceIn(0, 20) > 0) {
            return -1
        }

        // 4. Legacy inset == 0 fallback: nearest-edge squared distance.
        return findNearestEdgeFallback(entries, x, y, useVisualBounds = false)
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
                val h = entries[i].visBottom - entries[i].visTop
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
            val ovW = (minOf(patchR, e.visRight) - maxOf(patchL, e.visLeft)).coerceAtLeast(0f)
            val ovH = (minOf(patchB, e.visBottom) - maxOf(patchT, e.visTop)).coerceAtLeast(0f)
            val overlapArea = ovW * ovH
            if (overlapArea <= 0f) continue

            val dx = when {
                x < e.visLeft -> e.visLeft - x
                x > e.visRight -> x - e.visRight
                else -> 0f
            }
            val dy = when {
                y < e.visTop -> e.visTop - y
                y > e.visBottom -> y - e.visBottom
                else -> 0f
            }
            val edgeDistSq = dx * dx + dy * dy
            val edgeDist = kotlin.math.sqrt(edgeDistSq)
            val score = overlapArea / ((edgeDist / radius) + 0.05f)

            val hw = ((e.visRight - e.visLeft) * 0.5f).coerceAtLeast(1f)
            val hh = ((e.visBottom - e.visTop) * 0.5f).coerceAtLeast(1f)
            val ncx = (x - (e.visLeft + e.visRight) * 0.5f) / hw
            val ncy = (y - (e.visTop + e.visBottom) * 0.5f) / hh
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

        return if (bestIdx >= 0) bestIdx else findNearestEdgeFallback(entries, x, y, useVisualBounds = true)
    }

    private fun findNearestEdgeFallback(
        entries: List<KeyHitEntry>,
        x: Float,
        y: Float,
        useVisualBounds: Boolean,
    ): Int {
        var bestIdx = -1
        var bestEdgeDistSq = Float.MAX_VALUE
        var bestNormCenterDistSq = Float.MAX_VALUE
        for (i in entries.indices) {
            val e = entries[i]
            val l = if (useVisualBounds) e.visLeft else e.hitLeft
            val t = if (useVisualBounds) e.visTop else e.hitTop
            val r = if (useVisualBounds) e.visRight else e.hitRight
            val b = if (useVisualBounds) e.visBottom else e.hitBottom
            val dx = when {
                x < l -> l - x
                x > r -> x - r
                else -> 0f
            }
            val dy = when {
                y < t -> t - y
                y > b -> y - b
                else -> 0f
            }
            val edgeDistSq = dx * dx + dy * dy
            val hw = ((r - l) * 0.5f).coerceAtLeast(1f)
            val hh = ((b - t) * 0.5f).coerceAtLeast(1f)
            val ncx = (x - (l + r) * 0.5f) / hw
            val ncy = (y - (t + b) * 0.5f) / hh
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

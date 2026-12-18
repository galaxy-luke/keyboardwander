package com.keyboardwander.ime

/**
 * Pure geometry & hit-testing helper for invisible key touch zones.
 *
 * Guarantees:
 *  - Visual keycap bounds (`rect`) and visual label bounds (`contentRect`) are NEVER altered.
 *  - When `insetPercent > 0` (default 5%), every key's invisible hit zone shrinks inward by
 *    `insetPercent`% per edge (capped safely on ultra-wide keys like Spacebar and preserving a
 *    minimum clickable core). Touches landing inside the invisible protective moat or between-key
 *    gaps are absorbed (`-1`) instead of misfiring a neighboring key.
 *  - When `insetPercent == 0`, tiny visual gaps between keys resolve by nearest-edge squared
 *    distance (fixing wide-key vs narrow-key center-distance bias), while still honoring the
 *    `[中/En]` protective frame.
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
        val visualLeft: Float,
        val visualTop: Float,
        val visualRight: Float,
        val visualBottom: Float,
        val hitLeft: Float,
        val hitTop: Float,
        val hitRight: Float,
        val hitBottom: Float,
        val isLangToggle: Boolean,
    ) {
        fun containsVisual(x: Float, y: Float): Boolean =
            x >= visualLeft && x <= visualRight && y >= visualTop && y <= visualBottom

        fun containsHit(x: Float, y: Float): Boolean =
            x >= hitLeft && x <= hitRight && y >= hitTop && y <= hitBottom
    }

    fun computeHitBounds(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        rowHeight: Float,
        insetPercent: Int,
        minHitSizePx: Float,
        isLangToggle: Boolean = false,
        langFrameInsetPx: Float = 0f,
    ): HitBounds {
        val w = (right - left).coerceAtLeast(0f)
        val h = (bottom - top).coerceAtLeast(0f)
        val frac = insetPercent.coerceIn(0, 20) / 100f

        val maxSafeX = ((w - minHitSizePx) * 0.5f).coerceAtLeast(0f)
        val maxSafeY = ((h - minHitSizePx) * 0.5f).coerceAtLeast(0f)

        val capWideX = (rowHeight.coerceAtLeast(h) * frac * 1.4f)
        var insetX = minOf(w * frac, capWideX, maxSafeX)
        var insetY = minOf(h * frac, maxSafeY)

        if (isLangToggle && langFrameInsetPx > 0f) {
            insetX = maxOf(insetX, langFrameInsetPx.coerceAtMost(maxSafeX))
            insetY = maxOf(insetY, langFrameInsetPx.coerceAtMost(maxSafeY))
        }

        return HitBounds(
            left = left + insetX,
            top = top + insetY,
            right = right - insetX,
            bottom = bottom - insetY,
        )
    }

    /**
     * Resolves a touch coordinate `(x, y)` to a key index in [entries], or `-1` when absorbed
     * by an invisible protective inset / dead-zone.
     */
    fun findKeyIndex(
        entries: List<KeyHitEntry>,
        x: Float,
        y: Float,
        insetPercent: Int,
    ): Int {
        for (i in entries.indices) {
            if (entries[i].containsHit(x, y)) return i
        }

        // When user enables invisible hit-area inset (> 0%), touches outside every shrunk hit zone
        // (i.e. inside the invisible edge buffer or between-key gap) are absorbed cleanly so they
        // never misfire an unintended neighboring key.
        if (insetPercent.coerceIn(0, 20) > 0) {
            return -1
        }

        // 0% inset mode: preserve [中/En] protective frame dead-zone first.
        for (i in entries.indices) {
            val e = entries[i]
            if (e.isLangToggle && e.containsVisual(x, y)) {
                return -1
            }
        }

        // Resolve tiny visual gaps between keys using nearest-edge squared distance
        // (so wide keys like Spacebar are never stolen by a narrower neighbor's closer center).
        var bestIdx = -1
        var bestEdgeDistSq = Float.MAX_VALUE
        var bestNormCenterDistSq = Float.MAX_VALUE
        for (i in entries.indices) {
            val e = entries[i]
            if (e.isLangToggle && (y < e.hitTop || x > e.hitRight)) {
                continue
            }
            val dx = when {
                x < e.hitLeft -> e.hitLeft - x
                x > e.hitRight -> x - e.hitRight
                else -> 0f
            }
            val dy = when {
                y < e.hitTop -> e.hitTop - y
                y > e.hitBottom -> y - e.hitBottom
                else -> 0f
            }
            val edgeDistSq = dx * dx + dy * dy
            val hw = ((e.hitRight - e.hitLeft) * 0.5f).coerceAtLeast(1f)
            val hh = ((e.hitBottom - e.hitTop) * 0.5f).coerceAtLeast(1f)
            val ncx = (x - (e.hitLeft + e.hitRight) * 0.5f) / hw
            val ncy = (y - (e.hitTop + e.hitBottom) * 0.5f) / hh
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

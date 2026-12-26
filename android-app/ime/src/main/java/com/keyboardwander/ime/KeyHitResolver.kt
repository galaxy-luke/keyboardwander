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
     * Spatial ergonomic touch offset compensation in pixels.
     * Supports two modes (zero allocations during `findKeyIndex`):
     *  1. **12-Zone 2D Bilinear Field (`gridDxPx`/`gridDyPx`, 3 rows × 4 cols)**:
     *     Captures Left-Outer / Left-Inner / Right-Inner / Right-Outer × Top / Mid / Bottom
     *     thumb-reach parallax with C⁰ smooth bilinear interpolation across the entire keyboard.
     *  2. **Split-Hand 1D Horizontal Blend (`leftDxPx/DyPx`, `rightDxPx/DyPx`)**:
     *     Left zone (`x <= 40%`) -> linear blend (`40%..60%`) -> Right zone (`x >= 60%`).
     * Sign convention: positive `dx` shifts lookup right, positive `dy` shifts lookup down.
     */
    class TouchBiasConfig(
        val leftDxPx: Float = 0f,
        val leftDyPx: Float = 0f,
        val rightDxPx: Float = 0f,
        val rightDyPx: Float = 0f,
        val gridDxPx: FloatArray? = null,
        val gridDyPx: FloatArray? = null,
    ) {
        val hasSpatialGrid: Boolean =
            gridDxPx != null && gridDyPx != null &&
                gridDxPx.size == GRID_ZONES && gridDyPx.size == GRID_ZONES

        val isZero: Boolean =
            !hasSpatialGrid && leftDxPx == 0f && leftDyPx == 0f && rightDxPx == 0f && rightDyPx == 0f

        companion object {
            const val GRID_ROWS = 3
            const val GRID_COLS = 4
            const val GRID_ZONES = GRID_ROWS * GRID_COLS
            val COL_ANCHORS = floatArrayOf(0.12f, 0.38f, 0.62f, 0.88f)
            // Aligned with real character rows (top row ~12%, mid rows ~42%, bottom letter row ~72%;
            // Spacebar row below 72% smoothly clamps to the calibrated bottom-row bias).
            val ROW_ANCHORS = floatArrayOf(0.12f, 0.42f, 0.72f)
            val ZERO = TouchBiasConfig()
        }
    }

    internal fun blendRatio(x: Float, keyboardWidthPx: Float): Float {
        if (keyboardWidthPx <= 0f) return 0.5f
        return ((x / keyboardWidthPx - 0.40f) / 0.20f).coerceIn(0f, 1f)
    }

    private fun sampleBilinearGrid(
        grid: FloatArray,
        uNorm: Float,
        vNorm: Float,
    ): Float {
        val colAnchors = TouchBiasConfig.COL_ANCHORS
        val rowAnchors = TouchBiasConfig.ROW_ANCHORS

        val c0: Int
        val c1: Int
        val tx: Float
        when {
            uNorm <= colAnchors[0] -> { c0 = 0; c1 = 0; tx = 0f }
            uNorm >= colAnchors[3] -> { c0 = 3; c1 = 3; tx = 0f }
            uNorm <= colAnchors[1] -> { c0 = 0; c1 = 1; tx = (uNorm - colAnchors[0]) / (colAnchors[1] - colAnchors[0]) }
            uNorm <= colAnchors[2] -> { c0 = 1; c1 = 2; tx = (uNorm - colAnchors[1]) / (colAnchors[2] - colAnchors[1]) }
            else -> { c0 = 2; c1 = 3; tx = (uNorm - colAnchors[2]) / (colAnchors[3] - colAnchors[2]) }
        }

        val r0: Int
        val r1: Int
        val ty: Float
        when {
            vNorm <= rowAnchors[0] -> { r0 = 0; r1 = 0; ty = 0f }
            vNorm >= rowAnchors[2] -> { r0 = 2; r1 = 2; ty = 0f }
            vNorm <= rowAnchors[1] -> { r0 = 0; r1 = 1; ty = (vNorm - rowAnchors[0]) / (rowAnchors[1] - rowAnchors[0]) }
            else -> { r0 = 1; r1 = 2; ty = (vNorm - rowAnchors[1]) / (rowAnchors[2] - rowAnchors[1]) }
        }

        val cols = TouchBiasConfig.GRID_COLS
        val v00 = grid[r0 * cols + c0]
        val v10 = grid[r0 * cols + c1]
        val v01 = grid[r1 * cols + c0]
        val v11 = grid[r1 * cols + c1]
        val top = v00 + (v10 - v00) * tx
        val bot = v01 + (v11 - v01) * tx
        return top + (bot - top) * ty
    }

    internal fun effectiveX(
        x: Float,
        y: Float,
        keyboardWidthPx: Float,
        keyboardHeightPx: Float,
        bias: TouchBiasConfig,
    ): Float {
        if (bias.isZero || keyboardWidthPx <= 0f) return x
        val dx = if (bias.hasSpatialGrid && keyboardHeightPx > 0f) {
            sampleBilinearGrid(
                bias.gridDxPx!!,
                (x / keyboardWidthPx).coerceIn(0f, 1f),
                (y / keyboardHeightPx).coerceIn(0f, 1f),
            )
        } else {
            val t = blendRatio(x, keyboardWidthPx)
            bias.leftDxPx + (bias.rightDxPx - bias.leftDxPx) * t
        }
        return (x + dx).coerceIn(0f, keyboardWidthPx)
    }

    internal fun effectiveY(
        x: Float,
        y: Float,
        keyboardWidthPx: Float,
        keyboardHeightPx: Float,
        bias: TouchBiasConfig,
    ): Float {
        if (bias.isZero || keyboardWidthPx <= 0f) return y
        val dy = if (bias.hasSpatialGrid && keyboardHeightPx > 0f) {
            sampleBilinearGrid(
                bias.gridDyPx!!,
                (x / keyboardWidthPx).coerceIn(0f, 1f),
                (y / keyboardHeightPx).coerceIn(0f, 1f),
            )
        } else {
            val t = blendRatio(x, keyboardWidthPx)
            bias.leftDyPx + (bias.rightDyPx - bias.leftDyPx) * t
        }
        return if (keyboardHeightPx > 0f) (y + dy).coerceIn(0f, keyboardHeightPx) else (y + dy)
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
        keyboardWidthPx: Float = 0f,
        keyboardHeightPx: Float = 0f,
        touchBias: TouchBiasConfig = TouchBiasConfig.ZERO,
    ): Int {
        if (entries.isEmpty()) return -1
        val effX = effectiveX(x, y, keyboardWidthPx, keyboardHeightPx, touchBias)
        val effY = effectiveY(x, y, keyboardWidthPx, keyboardHeightPx, touchBias)

        // 1. Direct hit inside a key's full visual bounds always wins immediately.
        for (i in entries.indices) {
            if (entries[i].contains(effX, effY)) return i
        }

        // 2. Smart 8-direction boundary sensing: zero dead gaps inside the keyboard grid.
        if (boundarySensing) {
            return findBestGapNeighbor(entries, effX, effY, rowHeightPx)
        }

        // 3. Fallback when smart sensing is disabled: nearest-edge squared distance.
        return findNearestEdgeFallback(entries, effX, effY)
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

    const val RETARGET_MIN_HOLD_MS = 140L
    const val RETARGET_MIN_DRAG_DP = 12f
    const val RETARGET_INNER_MARGIN_FRAC = 0.16f

    /**
     * Guards slide-to-retarget during `ACTION_MOVE` so normal fast thumb taps (< 140 ms) and
     * natural 3–8 dp fingertip lift-off rolls NEVER hijack the key hit at `ACTION_DOWN`
     * (e.g., preventing `ㄧ` from randomly flipping to `˙` right above it).
     *
     * Deliberate press-and-slide correction still works once the finger holds >= 140 ms,
     * drags >= 12 dp, exits the original key, and enters the inner core of the neighbor key.
     */
    fun shouldRetargetPressedKey(
        holdMs: Long,
        dragDistPx: Float,
        density: Float,
        effCurX: Float,
        effCurY: Float,
        pressedLeft: Float,
        pressedTop: Float,
        pressedRight: Float,
        pressedBottom: Float,
        hoveredLeft: Float,
        hoveredTop: Float,
        hoveredRight: Float,
        hoveredBottom: Float,
    ): Boolean {
        if (holdMs < RETARGET_MIN_HOLD_MS) return false
        if (dragDistPx < RETARGET_MIN_DRAG_DP * density) return false
        val stillInPressed = effCurX >= pressedLeft && effCurX <= pressedRight &&
            effCurY >= pressedTop && effCurY <= pressedBottom
        if (stillInPressed) return false
        val padX = ((hoveredRight - hoveredLeft) * RETARGET_INNER_MARGIN_FRAC).coerceAtLeast(0f)
        val padY = ((hoveredBottom - hoveredTop) * RETARGET_INNER_MARGIN_FRAC).coerceAtLeast(0f)
        return effCurX >= hoveredLeft + padX &&
            effCurX <= hoveredRight - padX &&
            effCurY >= hoveredTop + padY &&
            effCurY <= hoveredBottom - padY
    }
}

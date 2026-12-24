package com.keyboardwander.ime

import kotlin.math.hypot

/**
 * Pure geometry & drag hit-test math for long-press multi-option capsules and Gboard-style
 * punctuation grids. Extracted from KeyboardCanvasView for zero-allocation reuse & JVM unit testing.
 *
 * Key invariant: stationary finger jitter on Row-1 keys (where the popup clamps directly over the
 * anchor key) NEVER unlocks drag selection; deliberate movement >= [DRAG_UNLOCK_DP] is required so
 * hold-and-release without dragging always preserves the pre-selected default option (index 0).
 */
internal object LongPressPopupMath {

    const val DRAG_UNLOCK_DP = 14f

    data class PopupBounds(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val cols: Int,
        val rows: Int,
        val cellW: Float,
        val cellH: Float,
        val pad: Float,
        val reversed: Boolean = false,
    )

    fun optionIndexForCell(
        row: Int,
        col: Int,
        optionCount: Int,
        cols: Int,
        rows: Int,
        reversed: Boolean,
    ): Int {
        if (optionCount <= 0) return 0
        val idx = if (reversed && rows <= 1) {
            (optionCount - 1) - col
        } else {
            row * cols + col
        }
        return idx.coerceIn(0, optionCount - 1)
    }

    fun computeBounds(
        optionCount: Int,
        gridCols: Int,
        anchorCenterX: Float,
        anchorTop: Float,
        viewWidth: Float,
        viewHeight: Float,
        density: Float,
    ): PopupBounds? {
        if (optionCount <= 0 || viewWidth <= 0f || viewHeight <= 0f) return null
        val margin = 6f * density
        val pad = 5f * density
        val availW = (viewWidth - margin * 2f - pad * 2f).coerceAtLeast(120f * density)
        val cols: Int
        val rows: Int
        val cellW: Float
        val cellH: Float
        if (gridCols > 0) {
            cols = minOf(gridCols, optionCount)
            rows = (optionCount + cols - 1) / cols
            cellW = minOf(44f * density, availW / cols)
            val maxGridH = (anchorTop - 10f * density - pad * 2f).coerceAtLeast(rows * 30f * density)
            cellH = minOf(38f * density, maxGridH / rows).coerceAtLeast(28f * density)
        } else {
            cols = optionCount
            rows = 1
            cellW = minOf(40f * density, availW / cols).coerceAtLeast(26f * density)
            cellH = 42f * density
        }
        val totalW = cols * cellW + pad * 2f
        val totalH = rows * cellH + pad * 2f
        // Gboard-style edge ergonomics: single-row multi-option capsules on the right half of the
        // keyboard anchor index 0 at the rightmost cell directly above the key and extend leftward.
        val reversed = (rows == 1 && optionCount > 1 && anchorCenterX > viewWidth * 0.5f)
        val left = if (reversed) {
            val preferredRight = anchorCenterX + cellW * 0.5f + pad
            val maxLeft = (viewWidth - totalW - margin).coerceAtLeast(margin)
            (preferredRight - totalW).coerceIn(margin, maxLeft)
        } else {
            val cx = if (viewWidth > totalW + margin * 2f) {
                anchorCenterX.coerceIn(totalW * 0.5f + margin, viewWidth - totalW * 0.5f - margin)
            } else {
                viewWidth * 0.5f
            }
            (cx - totalW * 0.5f).coerceAtLeast(margin)
        }
        val bottom = (anchorTop - 6f * density).coerceIn(
            totalH + margin,
            (viewHeight - margin).coerceAtLeast(totalH + margin),
        )
        val top = (bottom - totalH).coerceAtLeast(margin)
        return PopupBounds(
            left = left,
            top = top,
            right = left + totalW,
            bottom = top + totalH,
            cols = cols,
            rows = rows,
            cellW = cellW,
            cellH = cellH,
            pad = pad,
            reversed = reversed,
        )
    }

    /**
     * Resolves whether drag selection is unlocked and which option index should be highlighted.
     * Deliberately ignores raw `bounds.contains(curX, curY)` until pointer moves >= [DRAG_UNLOCK_DP]
     * from `(downX, downY)` so Row-1 keys overlapping the popup never jump off index 0 on jitter.
     */
    fun resolveSelection(
        curX: Float,
        curY: Float,
        downX: Float,
        downY: Float,
        alreadyDragged: Boolean,
        currentIndex: Int,
        optionCount: Int,
        boundsLeft: Float,
        boundsTop: Float,
        cols: Int,
        rows: Int,
        cellW: Float,
        cellH: Float,
        pad: Float,
        density: Float,
        reversed: Boolean = false,
    ): Pair<Boolean, Int> {
        if (optionCount <= 0 || cellW <= 0f || cellH <= 0f) return alreadyDragged to 0
        val unlocked = alreadyDragged || hypot(curX - downX, curY - downY) >= DRAG_UNLOCK_DP * density
        if (!unlocked) {
            return false to currentIndex.coerceIn(0, optionCount - 1)
        }
        val col = ((curX - (boundsLeft + pad)) / cellW).toInt().coerceIn(0, (cols - 1).coerceAtLeast(0))
        val row = if (rows <= 1) {
            0
        } else {
            ((curY - (boundsTop + pad)) / cellH).toInt().coerceIn(0, (rows - 1).coerceAtLeast(0))
        }
        val nextIdx = optionIndexForCell(row, col, optionCount, cols, rows, reversed)
        return true to nextIdx
    }
}

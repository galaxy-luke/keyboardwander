package com.keyboardwander.ime

import com.keyboardwander.ipc.KeyboardWanderPrefs

/**
 * Pure JVM-testable geometry and mode-resolution math for One-Handed and Floating keyboard modes.
 * Zero Android dependencies, zero PII, safe across phones, foldables, split-screen, and HyperOS edge-to-edge.
 */
internal object KeyboardLayoutModeMath {

    enum class EffectiveLayoutMode {
        NORMAL,
        ONE_HANDED_LEFT,
        ONE_HANDED_RIGHT,
        FLOATING,
    }

    data class OneHandedGeometry(
        val cardWidthPx: Int,
        val railWidthPx: Int,
        val showRail: Boolean,
    )

    data class FloatingPlacement(
        val leftPx: Int,
        val topPx: Int,
        val clampedOffsetXPx: Int,
        val clampedOffsetYPx: Int,
    )

    fun resolveEffectiveMode(
        oneHandedMode: Int,
        floatingModeEnabled: Boolean,
        fullScreenHandwritingActive: Boolean,
    ): EffectiveLayoutMode {
        if (fullScreenHandwritingActive) return EffectiveLayoutMode.NORMAL
        if (floatingModeEnabled) return EffectiveLayoutMode.FLOATING
        return when (oneHandedMode) {
            KeyboardWanderPrefs.ONE_HANDED_LEFT -> EffectiveLayoutMode.ONE_HANDED_LEFT
            KeyboardWanderPrefs.ONE_HANDED_RIGHT -> EffectiveLayoutMode.ONE_HANDED_RIGHT
            else -> EffectiveLayoutMode.NORMAL
        }
    }

    fun computeOneHandedGeometry(
        availableWidthPx: Int,
        widthPercent: Int,
        minCardWidthPx: Int,
        minRailWidthPx: Int,
    ): OneHandedGeometry {
        val avail = availableWidthPx.coerceAtLeast(0)
        if (avail == 0) return OneHandedGeometry(cardWidthPx = 0, railWidthPx = 0, showRail = false)
        val clampedPct = widthPercent.coerceIn(
            KeyboardWanderPrefs.ONE_HANDED_WIDTH_MIN,
            KeyboardWanderPrefs.ONE_HANDED_WIDTH_MAX,
        )
        val safeMinCard = minCardWidthPx.coerceIn(0, avail)
        val maxCardWithRail = (avail - minRailWidthPx.coerceAtLeast(0)).coerceAtLeast(safeMinCard)
        val desired = (avail * (clampedPct / 100f)).toInt()
        val cardW = desired.coerceIn(safeMinCard, maxCardWithRail)
        val railW = (avail - cardW).coerceAtLeast(0)
        return OneHandedGeometry(
            cardWidthPx = cardW,
            railWidthPx = railW,
            showRail = railW >= minRailWidthPx.coerceAtLeast(1),
        )
    }

    fun computeFloatingWidthPx(
        availableWidthPx: Int,
        widthPercent: Int,
        minCardWidthPx: Int,
    ): Int {
        val avail = availableWidthPx.coerceAtLeast(0)
        if (avail == 0) return 0
        val clampedPct = widthPercent.coerceIn(
            KeyboardWanderPrefs.FLOATING_WIDTH_MIN,
            KeyboardWanderPrefs.FLOATING_WIDTH_MAX,
        )
        val safeMin = minCardWidthPx.coerceIn(0, avail)
        return (avail * (clampedPct / 100f)).toInt().coerceIn(safeMin, avail)
    }

    fun computeFloatingPlacement(
        windowWidthPx: Int,
        windowHeightPx: Int,
        safeLeftPx: Int,
        safeTopPx: Int,
        safeRightPx: Int,
        safeBottomPx: Int,
        cardWidthPx: Int,
        cardHeightPx: Int,
        offsetXPx: Int,
        offsetYPx: Int,
    ): FloatingPlacement {
        val minLeft = safeLeftPx.coerceAtLeast(0)
        val maxLeft = (windowWidthPx - safeRightPx.coerceAtLeast(0) - cardWidthPx.coerceAtLeast(0))
            .coerceAtLeast(minLeft)
        val centeredLeft = minLeft + (maxLeft - minLeft) / 2
        val left = (centeredLeft + offsetXPx).coerceIn(minLeft, maxLeft)

        val minTop = safeTopPx.coerceAtLeast(0)
        val maxTop = (windowHeightPx - safeBottomPx.coerceAtLeast(0) - cardHeightPx.coerceAtLeast(0))
            .coerceAtLeast(minTop)
        val top = (maxTop - offsetYPx).coerceIn(minTop, maxTop)

        return FloatingPlacement(
            leftPx = left,
            topPx = top,
            clampedOffsetXPx = left - centeredLeft,
            clampedOffsetYPx = maxTop - top,
        )
    }
}

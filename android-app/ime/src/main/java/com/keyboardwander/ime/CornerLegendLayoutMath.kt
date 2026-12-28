package com.keyboardwander.ime

import kotlin.math.max
import kotlin.math.min

/**
 * Zero-allocation proportional layout solver for key main glyphs + top-right / bottom-right
 * corner legends (text, Simplified pill badge, and vector stamps).
 *
 * Guarantees that even on ultra-compact keyboard heights or at max font (140%) / corner (160%)
 * settings, top-right and bottom-right legends shrink proportionally and NEVER overlap each
 * other or collide with the main glyph (including [123], [中/En], [，], and [空白 / 一聲]).
 */
internal object CornerLegendLayoutMath {

    /** Approximate visual height ratio (ascent-to-descent box) relative to Paint.textSize. */
    const val TEXT_VISUAL_HEIGHT_RATIO = 1.18f

    class Out {
        var mainSizePx = 0f
        var mainCenterXOffsetPx = 0f
        var mainCenterYOffsetPx = 0f
        var mainMaxWidthPx = 0f
        var topTextSizePx = 0f
        var topIconSizePx = 0f
        var topBadgeW = 0f
        var topBadgeH = 0f
        var bottomTextSizePx = 0f
        var bottomIconSizePx = 0f
        var padTopPx = 0f
        var padBottomPx = 0f
        var padRightPx = 0f
        // Exposed for unit-test invariant checks
        var topVisualHeightPx = 0f
        var bottomVisualHeightPx = 0f
        var topVisualWidthPx = 0f
        var bottomVisualWidthPx = 0f
    }

    fun solve(
        out: Out,
        keyWidth: Float,
        keyHeight: Float,
        density: Float,
        fontScale: Float,
        subScale: Float,
        desiredMainPx: Float,
        isShort: Boolean,
        isEnter: Boolean,
        hasTopText: Boolean,
        hasTopIcon: Boolean,
        isSimplifiedBadge: Boolean,
        hasBottomText: Boolean,
        hasBottomIcon: Boolean,
        topTextWidthFactor: Float = 0.65f,
        bottomTextWidthFactor: Float = 0.65f,
    ) {
        val h = max(keyHeight, 1f)
        val w = max(keyWidth, 1f)
        val hasTop = hasTopText || hasTopIcon
        val hasBottom = hasBottomText || hasBottomIcon

        val padTop = min(2.0f * density, h * 0.08f)
        val padBottom = min(2.0f * density, h * 0.08f)
        val padRight = min(2.4f * density, w * 0.09f)
        val availH = max(h - padTop - padBottom, 8f * density)

        out.padTopPx = padTop
        out.padBottomPx = padBottom
        out.padRightPx = padRight
        out.topTextSizePx = 0f
        out.topIconSizePx = 0f
        out.topBadgeW = 0f
        out.topBadgeH = 0f
        out.bottomTextSizePx = 0f
        out.bottomIconSizePx = 0f
        out.topVisualHeightPx = 0f
        out.bottomVisualHeightPx = 0f
        out.topVisualWidthPx = 0f
        out.bottomVisualWidthPx = 0f

        // 1. Desired (unclamped) corner sizes
        val baseTopDp = if (isEnter) 8.8f else (8.5f + (fontScale - 1f) * 2.5f).coerceIn(8.0f, 10.2f)
        val baseBottomDp = (8.0f + (fontScale - 1f) * 1.5f).coerceIn(7.8f, 9.2f)
        val desiredTopTextPx = if (hasTopText && !isSimplifiedBadge) {
            (baseTopDp * subScale).coerceIn(6.5f, if (isEnter) 13.5f else 15.0f) * density
        } else 0f
        val desiredTopBadgeH = if (isSimplifiedBadge) (11.5f * subScale).coerceIn(8.5f, 16.0f) * density else 0f
        val desiredTopBadgeW = if (isSimplifiedBadge) (14.5f * subScale).coerceIn(10.5f, 20.5f) * density else 0f
        val desiredTopIconPx = if (hasTopIcon) (9.5f * subScale).coerceIn(7.0f, 14.5f) * density else 0f

        val desiredBottomTextPx = if (hasBottomText) {
            (baseBottomDp * subScale).coerceIn(6.5f, 14.0f) * density
        } else 0f
        val desiredBottomIconPx = if (hasBottomIcon) (9.5f * subScale).coerceIn(7.0f, 14.5f) * density else 0f

        var topVisH = when {
            isSimplifiedBadge -> desiredTopBadgeH
            hasTopText -> desiredTopTextPx * TEXT_VISUAL_HEIGHT_RATIO
            hasTopIcon -> desiredTopIconPx
            else -> 0f
        }
        var bottomVisH = when {
            hasBottomText -> desiredBottomTextPx * TEXT_VISUAL_HEIGHT_RATIO
            hasBottomIcon -> desiredBottomIconPx
            else -> 0f
        }

        // 2. Proportional vertical shrink when BOTH top-right & bottom-right corners exist
        var cornerScale = 1f
        if (hasTop && hasBottom) {
            val minCenterGap = min(3.2f * density, availH * 0.16f)
            val maxDualH = max(availH - minCenterGap, 6f * density)
            val totalCornerH = topVisH + bottomVisH
            if (totalCornerH > maxDualH && totalCornerH > 0f) {
                cornerScale = maxDualH / totalCornerH
            }
            // Cap each corner visually at 40% of availH so neither corner ever crowds past center
            val perCornerCap = availH * 0.40f
            val scaledMax = max(topVisH, bottomVisH) * cornerScale
            if (scaledMax > perCornerCap && scaledMax > 0f) {
                cornerScale *= perCornerCap / scaledMax
            }
        } else if (hasTop) {
            val singleCap = availH * 0.42f
            if (topVisH > singleCap && topVisH > 0f) {
                cornerScale = singleCap / topVisH
            }
        } else if (hasBottom) {
            val singleCap = availH * 0.42f
            if (bottomVisH > singleCap && bottomVisH > 0f) {
                cornerScale = singleCap / bottomVisH
            }
        }

        // 3. Apply cornerScale to top & bottom visual boxes
        var topTextPx = desiredTopTextPx * cornerScale
        var topBadgeH = desiredTopBadgeH * cornerScale
        var topBadgeW = desiredTopBadgeW * cornerScale
        var topIconPx = desiredTopIconPx * cornerScale
        var bottomTextPx = desiredBottomTextPx * cornerScale
        var bottomIconPx = desiredBottomIconPx * cornerScale

        topVisH *= cornerScale
        bottomVisH *= cornerScale

        var topVisW = when {
            isSimplifiedBadge -> topBadgeW
            hasTopText -> topTextPx * topTextWidthFactor
            hasTopIcon -> topIconPx
            else -> 0f
        }
        var bottomVisW = when {
            hasBottomText -> bottomTextPx * bottomTextWidthFactor
            hasBottomIcon -> bottomIconPx
            else -> 0f
        }

        // 4. Solve main glyph size & offsets proportionally so it NEVER collides with corners
        var mainPx = desiredMainPx
        var mainXOffset = 0f
        var mainYOffset = 0f
        var mainMaxW = w * 0.86f

        if (isEnter) {
            mainMaxW = w * 0.84f
            mainYOffset = if (hasTop) min(3f * density, topVisH * 0.25f) else 0f
            val safeMainH = if (hasTop) max(availH - topVisH * 0.65f, 10f * density) else availH * 0.80f
            if (mainPx > safeMainH) mainPx = safeMainH
        } else if (isShort) {
            // Single-glyph key (ㄅ, ㄆ, ，, 。, etc.): shift main glyph left of right-edge corner column
            val maxCornerW = max(topVisW, bottomVisW)
            val hasAnyCorner = hasTop || hasBottom
            if (hasAnyCorner) {
                val safeMainH = when {
                    hasTop && hasBottom -> availH * 0.72f
                    else -> max(availH - max(topVisH, bottomVisH) * 0.45f, 11f * density)
                }
                if (mainPx > safeMainH) mainPx = safeMainH

                val gapPx = min(2.4f * density, w * 0.06f)
                val leftRoom = max(w - padRight - maxCornerW - gapPx - 2.2f * density, w * 0.40f)
                mainMaxW = leftRoom
                // Keep single-glyph keys optically balanced near geometric center (capped at -6.5%
                // instead of -16% so real-world visual aiming does not crowd the left keycap edge).
                val freeCenterX = (w - padRight - maxCornerW - gapPx) * 0.5f
                mainXOffset = (freeCenterX - w * 0.5f).coerceIn(-w * 0.065f, 0f)
                mainYOffset = when {
                    hasTop && hasBottom -> 0f
                    hasTop -> min(topVisH * 0.12f, 1.8f * density)
                    hasBottom -> -min(bottomVisH * 0.12f, 1.8f * density)
                    else -> 0f
                }
            } else {
                val safeMainH = availH * 0.80f
                if (mainPx > safeMainH) mainPx = safeMainH
            }
        } else {
            // Multi-char keys ([中/En], [123], [空白 / 一聲], etc.)
            val isWideKey = w >= h * 1.95f
            if (hasTop && !hasBottom && isWideKey) {
                // Wide key (e.g. Spacebar): nudge label subtly down-left away from the top-right icon
                val reserveRight = topVisW + padRight + 4.5f * density
                mainMaxW = max(w - reserveRight - 6.0f * density, w * 0.54f)
                mainXOffset = -(topVisW * 0.42f + 1.5f * density).coerceAtMost(w * 0.08f)
                val safeMainH = availH * 0.72f
                if (mainPx > safeMainH) mainPx = safeMainH
                val maxShiftDown = max((availH - mainPx * 1.08f) * 0.42f, 0f)
                mainYOffset = min(topVisH * 0.34f, 4.0f * density).coerceAtMost(maxShiftDown)
            } else if (hasTop || hasBottom) {
                // Compact/medium multi-char key ([中/En], [123]): stack cleanly & nudge subtly down-left
                val vGap = min(3.0f * density, availH * 0.09f)
                val mainVisH = mainPx * 1.12f
                val totalStackH = (if (hasTop) topVisH + vGap else 0f) + mainVisH + (if (hasBottom) bottomVisH + vGap else 0f)
                if (totalStackH > availH && totalStackH > 0f) {
                    val stackFit = max(availH / totalStackH, 0.52f)
                    mainPx *= stackFit
                    topTextPx *= stackFit
                    topBadgeH *= stackFit
                    topBadgeW *= stackFit
                    topIconPx *= stackFit
                    bottomTextPx *= stackFit
                    bottomIconPx *= stackFit
                    topVisH *= stackFit
                    bottomVisH *= stackFit
                    topVisW *= stackFit
                    bottomVisW *= stackFit
                }
                val topReserve = if (hasTop) topVisH + vGap else 0f
                val bottomReserve = if (hasBottom) bottomVisH + vGap else 0f
                val maxShiftDown = max((availH - mainPx * 1.08f) * 0.48f, 0f)
                mainYOffset = ((topReserve - bottomReserve) * 0.5f + if (hasTop && !hasBottom) 1.0f * density else 0f)
                    .coerceIn(-maxShiftDown, maxShiftDown)
                mainXOffset = if (hasTop && !hasBottom) {
                    -(topVisW * 0.24f + 1.0f * density).coerceAtMost(w * 0.07f)
                } else {
                    0f
                }
                mainMaxW = if (hasTop && !hasBottom) {
                    max(w - padRight - topVisW * 0.35f - 2.5f * density, w * 0.62f)
                } else {
                    w * 0.86f
                }
            } else {
                val safeMainH = availH * 0.78f
                if (mainPx > safeMainH) mainPx = safeMainH
            }
        }

        out.mainSizePx = mainPx
        out.mainCenterXOffsetPx = mainXOffset
        out.mainCenterYOffsetPx = mainYOffset
        out.mainMaxWidthPx = mainMaxW
        out.topTextSizePx = topTextPx
        out.topIconSizePx = topIconPx
        out.topBadgeW = topBadgeW
        out.topBadgeH = topBadgeH
        out.bottomTextSizePx = bottomTextPx
        out.bottomIconSizePx = bottomIconPx
        out.topVisualHeightPx = topVisH
        out.bottomVisualHeightPx = bottomVisH
        out.topVisualWidthPx = topVisW
        out.bottomVisualWidthPx = bottomVisW
    }
}

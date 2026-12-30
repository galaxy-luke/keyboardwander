package com.keyboardwander.pixelboard

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF

/**
 * Zero-allocation-in-onDraw Casio LCD monochrome dot-matrix renderer embedded directly inside
 * the Space keycap (`KeyAction.SPACE`).
 *
 * Visual features:
 *  - Fills the ENTIRE Space keycap edge-to-edge with a continuous LCD dot-matrix background grid
 *    (micro-rounded corners ~1.5–2.5 px) so neither Zhuyin nor wide English Space bars look empty.
 *  - Automatically selects `item.enVariant` on English keyboards when customized, or falls back to
 *    the shared Zhuyin artwork centered cleanly on the full-width English dot matrix.
 *  - Classic CRT TV power-on / power-off transition:
 *    Open:  center dot -> horizontal scanline -> vertical screen expansion
 *    Close: vertical collapse -> horizontal line -> center afterglow dot -> off
 */
class PixelKeycapRenderer(
    private val density: Float,
) {
    enum class TransitionPhase {
        OPEN_DOT,
        OPEN_LINE,
        OPEN_EXPAND,
        STEADY,
        CLOSE_LINE,
        CLOSE_DOT_SHRINK,
        CLOSE_DOT_FADE,
    }

    data class FrameState(
        val phase: TransitionPhase,
        val frameIndex: Int,
        val scaleX: Float,
        val scaleY: Float,
        val contentAlpha: Float,
        val beamAlpha: Float,
        val backdropAlpha: Float,
    ) {
        val isTransitioning: Boolean get() = phase != TransitionPhase.STEADY
    }

    private val backdropPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val onPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val colorPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val offPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val beamPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val beamGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lcdRect = RectF()
    private val clipRect = RectF()
    private val beamRect = RectF()
    private val dotRect = RectF()

    private var baseBgColor: Int = Color.parseColor("#C5D3B7")
    private var baseOnColor: Int = Color.parseColor("#19241A")
    private var baseOffColor: Int = Color.argb(30, 25, 36, 26)
    private var baseBorderColor: Int = Color.argb(120, 25, 36, 26)
    private var baseBeamColor: Int = Color.parseColor("#E6FFF6")

    data class RenderStats(
        val stateCode: String, // "idle" | "playing" | "persistent"
        val triggerCount: Long,
        val frameDraws: Long,
        val lastDrawUs: Long,
        val avgDrawUs: Long,
        val maxDrawUs: Long,
    )

    private class MutableFrameState(
        var phase: TransitionPhase = TransitionPhase.STEADY,
        var frameIndex: Int = 0,
        var scaleX: Float = 1f,
        var scaleY: Float = 1f,
        var contentAlpha: Float = 1f,
        var beamAlpha: Float = 0f,
        var backdropAlpha: Float = 0f,
        var camCx: Float = 0.5f,
        var camCy: Float = 0.5f,
        var camZoom: Float = 1f,
    ) {
        fun set(
            phase: TransitionPhase,
            frameIndex: Int,
            scaleX: Float,
            scaleY: Float,
            contentAlpha: Float,
            beamAlpha: Float,
            backdropAlpha: Float,
        ) {
            this.phase = phase
            this.frameIndex = frameIndex
            this.scaleX = scaleX
            this.scaleY = scaleY
            this.contentAlpha = contentAlpha
            this.beamAlpha = beamAlpha
            this.backdropAlpha = backdropAlpha
        }

        fun toImmutable(): FrameState = FrameState(
            phase = phase,
            frameIndex = frameIndex,
            scaleX = scaleX,
            scaleY = scaleY,
            contentAlpha = contentAlpha,
            beamAlpha = beamAlpha,
            backdropAlpha = backdropAlpha,
        )
    }

    private val scratchState = MutableFrameState()

    @Volatile private var activeItem: PixelItem? = null
    @Volatile private var activeGrid: PixelGridVariant? = null
    @Volatile private var activeDurationMs: Long = 2200L
    @Volatile private var activeHoldFreezeMs: Long = -1L
    @Volatile private var persistentMode: Boolean = false
    @Volatile private var startedAtMs: Long = 0L

    // Channel-switch (1B) state: rapid CRT shutdown (~190ms) -> auto CRT power-on for latest item (0 queue/alloc)
    @Volatile private var closingOverrideMs: Long = 0L
    @Volatile private var closingStartedAtMs: Long = 0L
    @Volatile private var pendingItem: PixelItem? = null
    @Volatile private var pendingGrid: PixelGridVariant? = null
    @Volatile private var pendingDurationMs: Long = 2200L
    @Volatile private var pendingHoldFreezeMs: Long = -1L
    @Volatile private var pendingPersistent: Boolean = false

    // Zero-PII numeric telemetry counters (primitive fields -> 0 allocations in onDraw)
    @Volatile private var statTriggerCount: Long = 0L
    @Volatile private var statFrameDraws: Long = 0L
    @Volatile private var statTotalDrawNs: Long = 0L
    @Volatile private var statLastDrawUs: Long = 0L
    @Volatile private var statMaxDrawUs: Long = 0L

    fun applyColors(
        bgColor: Int,
        onColor: Int,
        offColor: Int,
        borderColor: Int,
        beamColor: Int = onColor,
    ) {
        baseBgColor = bgColor
        baseOnColor = onColor
        baseOffColor = offColor
        baseBorderColor = borderColor
        baseBeamColor = beamColor
    }

    fun play(
        item: PixelItem,
        nowUptimeMs: Long,
        isEnglishSpace: Boolean = false,
        durationOverrideMs: Int = 0,
    ) {
        val targetGrid = item.resolveGrid(isEnglishSpace)
        val targetPersistent = durationOverrideMs == PixelBoardLimits.PERSISTENT_DURATION_MS
        val isAutoCloseMode = !targetPersistent &&
            durationOverrideMs !in PixelBoardLimits.MIN_DURATION_MS..PixelBoardLimits.MAX_DURATION_MS
        val targetHoldFreezeMs = if (isAutoCloseMode) {
            computeAutoCloseHoldFreezeMs(item, targetGrid)
        } else {
            -1L
        }
        val targetDurationMs = if (targetPersistent) {
            Long.MAX_VALUE
        } else if (durationOverrideMs in PixelBoardLimits.MIN_DURATION_MS..PixelBoardLimits.MAX_DURATION_MS) {
            durationOverrideMs.toLong()
        } else {
            computeAutoCloseDurationMs(item, targetGrid)
        }

        val hasVisibleActive = activeItem != null && activeGrid != null && (
            closingOverrideMs > 0L ||
                persistentMode ||
                (nowUptimeMs - startedAtMs).coerceAtLeast(0L) < activeDurationMs
            )
        statTriggerCount += 1L

        if (!hasVisibleActive) {
            clearPending()
            closingOverrideMs = 0L
            closingStartedAtMs = 0L
            activeItem = item
            activeGrid = targetGrid
            persistentMode = targetPersistent
            activeDurationMs = targetDurationMs
            activeHoldFreezeMs = targetHoldFreezeMs
            startedAtMs = nowUptimeMs
            return
        }

        // Channel-switch (1B): always keep only the latest target and transition via quick CRT close -> open.
        pendingItem = item
        pendingGrid = targetGrid
        pendingPersistent = targetPersistent
        pendingDurationMs = targetDurationMs
        pendingHoldFreezeMs = targetHoldFreezeMs
        if (closingOverrideMs <= 0L) {
            closingOverrideMs = CHANNEL_SWITCH_CLOSE_MS
            closingStartedAtMs = nowUptimeMs
            persistentMode = false
        }
    }

    private fun clearPending() {
        pendingItem = null
        pendingGrid = null
        pendingPersistent = false
        pendingDurationMs = 2200L
        pendingHoldFreezeMs = -1L
    }

    private fun promotePendingIfDue(nowUptimeMs: Long): Boolean {
        val closeDur = closingOverrideMs
        if (closeDur <= 0L) return false
        val closeElapsed = (nowUptimeMs - closingStartedAtMs).coerceAtLeast(0L)
        if (closeElapsed < closeDur) return false
        val nextItem = pendingItem
        val nextGrid = pendingGrid
        closingOverrideMs = 0L
        closingStartedAtMs = 0L
        if (nextItem != null && nextGrid != null && nextGrid.frames.isNotEmpty()) {
            activeItem = nextItem
            activeGrid = nextGrid
            persistentMode = pendingPersistent
            activeDurationMs = pendingDurationMs
            activeHoldFreezeMs = pendingHoldFreezeMs
            startedAtMs = nowUptimeMs
            clearPending()
            return true
        }
        dismiss()
        return false
    }

    fun snapshotStats(nowUptimeMs: Long): RenderStats {
        val draws = statFrameDraws
        val avgUs = if (draws > 0L) (statTotalDrawNs / draws) / 1000L else 0L
        val state = when {
            activeItem == null || activeGrid == null -> "idle"
            closingOverrideMs > 0L -> "playing"
            persistentMode -> "persistent"
            (nowUptimeMs - startedAtMs).coerceAtLeast(0L) < activeDurationMs -> "playing"
            else -> "idle"
        }
        return RenderStats(
            stateCode = state,
            triggerCount = statTriggerCount,
            frameDraws = draws,
            lastDrawUs = statLastDrawUs,
            avgDrawUs = avgUs,
            maxDrawUs = statMaxDrawUs,
        )
    }

    fun isPersistentActive(): Boolean =
        (persistentMode && activeItem != null && activeGrid != null) ||
            (closingOverrideMs > 0L && pendingItem != null && pendingPersistent)

    /**
     * Smoothly closes a persistent animation (or cancels a pending persistent channel switch)
     * using the classic CRT TV shutdown sequence (screen -> horizontal line -> center dot -> off).
     */
    fun requestGracefulClose(nowUptimeMs: Long): Boolean {
        if (activeItem == null || activeGrid == null) return false
        if (closingOverrideMs > 0L) {
            if (pendingItem != null && pendingPersistent) {
                clearPending()
                return true
            }
            return false
        }
        if (!persistentMode) return false
        clearPending()
        closingOverrideMs = CLOSE_TOTAL_MS
        closingStartedAtMs = nowUptimeMs
        persistentMode = false
        return true
    }

    fun dismiss() {
        clearPending()
        closingOverrideMs = 0L
        closingStartedAtMs = 0L
        activeItem = null
        activeGrid = null
        persistentMode = false
        startedAtMs = 0L
    }

    fun isActive(nowUptimeMs: Long): Boolean {
        if (closingOverrideMs > 0L) {
            val closeElapsed = (nowUptimeMs - closingStartedAtMs).coerceAtLeast(0L)
            if (closeElapsed >= closingOverrideMs) {
                return promotePendingIfDue(nowUptimeMs)
            }
            return activeItem != null && activeGrid != null
        }
        val grid = activeGrid ?: return false
        if (activeItem == null || grid.frames.isEmpty()) {
            dismiss()
            return false
        }
        if (persistentMode) return true
        val elapsed = (nowUptimeMs - startedAtMs).coerceAtLeast(0L)
        if (elapsed >= activeDurationMs) {
            dismiss()
            return false
        }
        return true
    }

    fun nextTickDelayMs(nowUptimeMs: Long): Long {
        if (closingOverrideMs > 0L) {
            val closeElapsed = (nowUptimeMs - closingStartedAtMs).coerceAtLeast(0L)
            if (closeElapsed >= closingOverrideMs) {
                if (!promotePendingIfDue(nowUptimeMs)) return -1L
            } else {
                val remaining = closingOverrideMs - closeElapsed
                return CRT_TICK_MS.coerceAtMost(remaining.coerceAtLeast(12L))
            }
        }
        val item = activeItem ?: return -1L
        val grid = activeGrid ?: return -1L
        if (grid.frames.isEmpty()) {
            dismiss()
            return -1L
        }
        val elapsed = (nowUptimeMs - startedAtMs).coerceAtLeast(0L)
        val hasCamera = item.camera != null && item.camera.keyframes.size >= 2
        if (persistentMode) {
            if (elapsed < OPEN_TOTAL_MS) {
                return CRT_TICK_MS.coerceAtMost((OPEN_TOTAL_MS - elapsed).coerceAtLeast(12L))
            }
            val camMoving = hasCamera && (
                item.camera!!.loop || (elapsed - OPEN_TOTAL_MS) < item.camera.keyframes.last().atMs.toLong()
                )
            if (camMoving) return CAMERA_TICK_MS
            if (grid.frames.size <= 1) return -1L
            if (!item.loop) {
                val safeFps = item.fps.coerceAtLeast(1)
                val steadyElapsed = (elapsed - OPEN_TOTAL_MS).coerceAtLeast(0L)
                val rawFrame = steadyElapsed * safeFps / 1000L
                if (rawFrame >= grid.frames.lastIndex) return -1L
            }
            return (1000L / item.fps.coerceAtLeast(1)).coerceIn(80L, 1000L)
        }
        if (elapsed >= activeDurationMs) {
            dismiss()
            return -1L
        }
        val remaining = activeDurationMs - elapsed
        val openTotal = openDurationFor(activeDurationMs)
        val closeTotal = closeDurationFor(activeDurationMs)
        if (elapsed < openTotal || remaining <= closeTotal) {
            return CRT_TICK_MS.coerceAtMost(remaining.coerceAtLeast(12L))
        }
        val untilClose = remaining - closeTotal
        val holdFreezeAt = activeHoldFreezeMs
        val steadyElapsed = (elapsed - openTotal).coerceAtLeast(0L)
        if (holdFreezeAt >= 0L && steadyElapsed >= holdFreezeAt) {
            return untilClose.coerceAtLeast(16L)
        }
        val camMoving = hasCamera && (
            item.camera!!.loop || steadyElapsed < item.camera.keyframes.last().atMs.toLong()
            )
        val frameStep = if (camMoving) {
            CAMERA_TICK_MS
        } else {
            (1000L / item.fps.coerceAtLeast(1)).coerceIn(80L, 1000L)
        }
        return frameStep.coerceAtMost(untilClose.coerceAtLeast(16L))
    }

    fun drawIntoKeycap(
        canvas: Canvas,
        keyRect: RectF,
        @Suppress("UNUSED_PARAMETER") cornerRadius: Float,
        nowUptimeMs: Long,
    ): Boolean {
        val t0Ns = System.nanoTime()
        if (closingOverrideMs > 0L) {
            val closeElapsed = (nowUptimeMs - closingStartedAtMs).coerceAtLeast(0L)
            if (closeElapsed >= closingOverrideMs) {
                if (!promotePendingIfDue(nowUptimeMs)) return false
            }
        }
        val item = activeItem ?: return false
        val grid = activeGrid ?: return false
        val ok = if (closingOverrideMs > 0L) {
            val closeElapsed = (nowUptimeMs - closingStartedAtMs).coerceAtLeast(0L)
            val p = (closeElapsed.toFloat() / closingOverrideMs.toFloat()).coerceIn(0f, 1f)
            val safeFps = item.fps.coerceAtLeast(1)
            val steadyElapsed = (nowUptimeMs - startedAtMs - OPEN_TOTAL_MS).coerceAtLeast(0L)
            val rawFrame = steadyElapsed * safeFps / 1000L
            val frameIdx = if (item.loop) {
                (rawFrame % grid.frames.size).toInt()
            } else {
                rawFrame.toInt().coerceAtMost(grid.frames.lastIndex)
            }
            fillCameraState(item.camera, steadyElapsed, scratchState)
            fillClosePhase(p, frameIdx, scratchState)
            true
        } else {
            val elapsedMs = (nowUptimeMs - startedAtMs).coerceAtLeast(0L)
            val openTotal = if (persistentMode) OPEN_TOTAL_MS else openDurationFor(activeDurationMs)
            val steadyElapsed = (elapsedMs - openTotal).coerceAtLeast(0L)
            val holdFreezeAt = activeHoldFreezeMs
            val inAutoCloseHold = !persistentMode && holdFreezeAt >= 0L && steadyElapsed >= holdFreezeAt
            val camElapsed = if (inAutoCloseHold) holdFreezeAt else steadyElapsed
            fillCameraState(item.camera, camElapsed, scratchState, forceNoLoop = inAutoCloseHold)
            fillFrameState(
                elapsedMs = elapsedMs,
                durationMs = activeDurationMs,
                fps = item.fps,
                frameCount = grid.frames.size,
                loop = item.loop,
                persistent = persistentMode,
                holdFreezeAtSteadyMs = if (persistentMode) -1L else holdFreezeAt,
                out = scratchState,
            )
        }
        if (!ok) {
            dismiss()
            return false
        }

        val drawn = drawFrameInternal(canvas, keyRect, item, grid, scratchState)
        val elapsedNs = (System.nanoTime() - t0Ns).coerceAtLeast(0L)
        val elapsedUs = elapsedNs / 1000L
        statFrameDraws += 1L
        statTotalDrawNs += elapsedNs
        statLastDrawUs = elapsedUs
        if (elapsedUs > statMaxDrawUs) statMaxDrawUs = elapsedUs
        return drawn
    }

    /** Current active item ID (exposed for JVM transition tests, zero allocations). */
    internal fun activeItemIdForTest(): String? = activeItem?.id

    internal fun isChannelSwitchingForTest(): Boolean = closingOverrideMs > 0L && pendingItem != null

    private fun drawFrameInternal(
        canvas: Canvas,
        keyRect: RectF,
        item: PixelItem,
        grid: PixelGridVariant,
        state: MutableFrameState,
    ): Boolean {

        // Fill the entire Space keycap with a minimal bezel and subtle 1.5–2.5 px micro-rounded corners.
        val inset = (1.0f * density).coerceIn(1f, 3f)
        lcdRect.set(
            keyRect.left + inset,
            keyRect.top + inset,
            keyRect.right - inset,
            keyRect.bottom - inset,
        )
        val lcdW = lcdRect.width()
        val lcdH = lcdRect.height()
        if (lcdW <= 6f || lcdH <= 6f) return true

        val microCorner = (0.75f * density).coerceIn(1.5f, 2.5f)
        val cx = lcdRect.centerX()
        val cy = lcdRect.centerY()

        // Dark CRT housing backdrop during open/close so the dot -> line -> screen contrast pops.
        if (state.backdropAlpha > 0.01f) {
            backdropPaint.color = scaleAlpha(baseBgColor, state.backdropAlpha * 0.35f)
            canvas.drawRoundRect(lcdRect, microCorner, microCorner, backdropPaint)
        }

        // CRT aperture clip (expands vertically on open, squashes vertically on close)
        if (state.contentAlpha > 0.01f && state.scaleX > 0.01f && state.scaleY > 0.01f) {
            val halfW = (lcdW * 0.5f * state.scaleX).coerceAtLeast(1f)
            val halfH = (lcdH * 0.5f * state.scaleY).coerceAtLeast(1f)
            clipRect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)

            val saveCount = canvas.save()
            canvas.clipRect(clipRect)

            bgPaint.color = scaleAlpha(baseBgColor, state.contentAlpha)
            borderPaint.color = scaleAlpha(baseBorderColor, state.contentAlpha)
            onPaint.color = scaleAlpha(baseOnColor, state.contentAlpha)
            offPaint.color = scaleAlpha(baseOffColor, state.contentAlpha)

            canvas.drawRoundRect(lcdRect, microCorner, microCorner, bgPaint)
            canvas.drawRoundRect(lcdRect, microCorner, microCorner, borderPaint)

            // Tile off-pixels edge-to-edge across the full Space bar when no zoom/pan camera is active,
            // or render only visible cells under the virtual camera (zoom in / pan / zoom out) for huge artworks.
            val padX = (2.5f * density).coerceIn(2f, 6f)
            val padY = (2.5f * density).coerceIn(2f, 6f)
            val availLeft = lcdRect.left + padX
            val availTop = lcdRect.top + padY
            val availW = (lcdW - padX * 2f).coerceAtLeast(1f)
            val availH = (lcdH - padY * 2f).coerceAtLeast(1f)
            val artCols = grid.cols.coerceAtLeast(1)
            val artRows = grid.rows.coerceAtLeast(1)
            val baseCell = minOf(availW / artCols, availH / artRows)
            val hasCamera = item.camera != null && item.camera.keyframes.size >= 2
            val camZoom = if (hasCamera) state.camZoom.coerceIn(PixelBoardLimits.MIN_CAMERA_ZOOM, PixelBoardLimits.MAX_CAMERA_ZOOM) else 1f
            val cell = baseCell * camZoom
            val gap = (cell * 0.14f).coerceIn(0.25f, 1.35f * density)
            val dotSize = (cell - gap).coerceAtLeast(0.65f)
            val dotCorner = when (item.style) {
                PixelRenderStyle.LCD_SQUARE -> 0f
                PixelRenderStyle.LCD_ROUND -> dotSize * 0.22f
                PixelRenderStyle.MATRIX_DOT -> dotSize * 0.5f
            }
            val rows = grid.frames[state.frameIndex].rows
            val colorLut = item.colorLut
            val contentAlpha = state.contentAlpha

            if (!hasCamera) {
                // Wide scenes (artCols / artRows > 1.25) fill the full Space LCD edge-to-edge with
                // ZERO unreachable padding columns so col 0 touches far-left and col artCols-1 far-right.
                // Square emblems (<= 1.25, e.g. 11x11 Taiwan) keep 1:1 square dots centered without squishing.
                val isWideScene = artCols * 4 > artRows * 5
                if (isWideScene) {
                    val cellX = availW / artCols
                    val cellY = availH / artRows
                    val gapX = (cellX * 0.14f).coerceIn(0.25f, 1.35f * density)
                    val gapY = (cellY * 0.14f).coerceIn(0.25f, 1.35f * density)
                    val dotW = (cellX - gapX).coerceAtLeast(0.65f)
                    val dotH = (cellY - gapY).coerceAtLeast(0.65f)
                    val minDot = minOf(dotW, dotH)
                    val wideCorner = when (item.style) {
                        PixelRenderStyle.LCD_SQUARE -> 0f
                        PixelRenderStyle.LCD_ROUND -> minDot * 0.22f
                        PixelRenderStyle.MATRIX_DOT -> minDot * 0.44f
                    }
                    val startX = availLeft + gapX * 0.5f
                    val startY = availTop + gapY * 0.5f
                    val drawOffWide = minOf(cellX, cellY) >= 2.2f
                    for (r in 0 until artRows) {
                        val artRowStr = if (r < rows.size) rows[r] else null
                        val top = startY + r * cellY
                        val bottom = top + dotH
                        for (c in 0 until artCols) {
                            val chCode = if (artRowStr != null && c < artRowStr.length) artRowStr[c].code else 0
                            val lutVal = if (chCode in 0..127) colorLut[chCode] else PixelColor256.LUT_OFF
                            if (lutVal == PixelColor256.LUT_OFF && !drawOffWide) continue
                            val left = startX + c * cellX
                            val paint = when (lutVal) {
                                PixelColor256.LUT_OFF -> offPaint
                                PixelColor256.LUT_THEME_INK -> onPaint
                                else -> {
                                    colorPaint.color = scaleAlpha(lutVal, contentAlpha)
                                    colorPaint
                                }
                            }
                            if (wideCorner == 0f) {
                                canvas.drawRect(left, top, left + dotW, bottom, paint)
                            } else if (item.style == PixelRenderStyle.MATRIX_DOT) {
                                canvas.drawCircle(left + dotW * 0.5f, top + dotH * 0.5f, wideCorner, paint)
                            } else {
                                dotRect.set(left, top, left + dotW, bottom)
                                canvas.drawRoundRect(dotRect, wideCorner, wideCorner, paint)
                            }
                        }
                    }
                } else {
                    val totalCols = (availW / cell).toInt().coerceAtLeast(artCols)
                    val totalRows = (availH / cell).toInt().coerceAtLeast(artRows)
                    val colOffset = (totalCols - artCols) / 2
                    val rowOffset = (totalRows - artRows) / 2
                    val startX = cx - (cell * totalCols) * 0.5f + gap * 0.5f
                    val startY = cy - (cell * totalRows) * 0.5f + gap * 0.5f
                    val drawOffDots = cell >= 2.2f
                    for (r in 0 until totalRows) {
                        val artR = r - rowOffset
                        val artRowStr = if (artR in 0 until rows.size) rows[artR] else null
                        val top = startY + r * cell
                        val bottom = top + dotSize
                        for (c in 0 until totalCols) {
                            val artC = c - colOffset
                            val chCode = if (artRowStr != null && artC in 0 until artRowStr.length) artRowStr[artC].code else 0
                            val lutVal = if (chCode in 0..127) colorLut[chCode] else PixelColor256.LUT_OFF
                            if (lutVal == PixelColor256.LUT_OFF && !drawOffDots) continue
                            val left = startX + c * cell
                            val paint = when (lutVal) {
                                PixelColor256.LUT_OFF -> offPaint
                                PixelColor256.LUT_THEME_INK -> onPaint
                                else -> {
                                    colorPaint.color = scaleAlpha(lutVal, contentAlpha)
                                    colorPaint
                                }
                            }
                            if (dotCorner == 0f) {
                                canvas.drawRect(left, top, left + dotSize, bottom, paint)
                            } else if (item.style == PixelRenderStyle.MATRIX_DOT) {
                                canvas.drawCircle(left + dotSize * 0.5f, top + dotSize * 0.5f, dotCorner, paint)
                            } else {
                                dotRect.set(left, top, left + dotSize, bottom)
                                canvas.drawRoundRect(dotRect, dotCorner, dotCorner, paint)
                            }
                        }
                    }
                }
            } else {
                val artPixelW = artCols * cell
                val artPixelH = artRows * cell
                val originX = if (artPixelW <= availW) {
                    cx - artPixelW * 0.5f
                } else {
                    (cx - state.camCx * artPixelW).coerceIn(availLeft + availW - artPixelW, availLeft)
                }
                val originY = if (artPixelH <= availH) {
                    cy - artPixelH * 0.5f
                } else {
                    (cy - state.camCy * artPixelH).coerceIn(availTop + availH - artPixelH, availTop)
                }
                val cMin = kotlin.math.floor(((availLeft - originX) / cell).toDouble()).toInt().coerceIn(0, artCols - 1)
                val cMax = kotlin.math.ceil(((availLeft + availW - originX) / cell).toDouble()).toInt().coerceIn(0, artCols - 1)
                val rMin = kotlin.math.floor(((availTop - originY) / cell).toDouble()).toInt().coerceIn(0, artRows - 1)
                val rMax = kotlin.math.ceil(((availTop + availH - originY) / cell).toDouble()).toInt().coerceIn(0, artRows - 1)
                val drawOffDots = cell >= 2.2f
                val halfGap = gap * 0.5f
                for (r in rMin..rMax) {
                    val artRowStr = if (r in 0 until rows.size) rows[r] else null
                    val top = originY + r * cell + halfGap
                    val bottom = top + dotSize
                    for (c in cMin..cMax) {
                        val chCode = if (artRowStr != null && c in 0 until artRowStr.length) artRowStr[c].code else 0
                        val lutVal = if (chCode in 0..127) colorLut[chCode] else PixelColor256.LUT_OFF
                        if (lutVal == PixelColor256.LUT_OFF && !drawOffDots) continue
                        val left = originX + c * cell + halfGap
                        val paint = when (lutVal) {
                            PixelColor256.LUT_OFF -> offPaint
                            PixelColor256.LUT_THEME_INK -> onPaint
                            else -> {
                                colorPaint.color = scaleAlpha(lutVal, contentAlpha)
                                colorPaint
                            }
                        }
                        if (dotCorner == 0f) {
                            canvas.drawRect(left, top, left + dotSize, bottom, paint)
                        } else if (item.style == PixelRenderStyle.MATRIX_DOT) {
                            canvas.drawCircle(left + dotSize * 0.5f, top + dotSize * 0.5f, dotCorner, paint)
                        } else {
                            dotRect.set(left, top, left + dotSize, bottom)
                            canvas.drawRoundRect(dotRect, dotCorner, dotCorner, paint)
                        }
                    }
                }
            }
            canvas.restoreToCount(saveCount)
        }

        // CRT phosphor scanline / glowing center dot overlay during power-on & power-off
        if (state.beamAlpha > 0.01f) {
            val isDotStage = state.phase == TransitionPhase.OPEN_DOT ||
                state.phase == TransitionPhase.CLOSE_DOT_FADE
            val beamHalfW = if (isDotStage) {
                (2.2f * density * (0.45f + 0.55f * state.beamAlpha)).coerceAtLeast(1.2f)
            } else {
                (lcdW * 0.5f * state.scaleX).coerceAtLeast(2f * density)
            }
            val beamHalfH = if (isDotStage) {
                (2.0f * density * (0.45f + 0.55f * state.beamAlpha)).coerceAtLeast(1.2f)
            } else {
                (1.1f * density).coerceAtLeast(1.2f)
            }
            // Soft outer glow halo
            beamGlowPaint.color = scaleAlpha(baseBeamColor, state.beamAlpha * 0.35f)
            beamRect.set(
                cx - beamHalfW - 2f * density,
                cy - beamHalfH - 1.5f * density,
                cx + beamHalfW + 2f * density,
                cy + beamHalfH + 1.5f * density,
            )
            canvas.drawRoundRect(beamRect, beamHalfH + 1.5f * density, beamHalfH + 1.5f * density, beamGlowPaint)
            // Crisp scanline / phosphor core
            beamPaint.color = scaleAlpha(baseBeamColor, state.beamAlpha)
            beamRect.set(cx - beamHalfW, cy - beamHalfH, cx + beamHalfW, cy + beamHalfH)
            canvas.drawRoundRect(beamRect, beamHalfH, beamHalfH, beamPaint)
        }
        return true
    }

    private fun scaleAlpha(color: Int, factor: Float): Int {
        val origA = (color ushr 24) and 0xFF
        val scaledA = (origA * factor).toInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (scaledA shl 24)
    }

    companion object {
        const val OPEN_DOT_MS = 45L
        const val OPEN_LINE_MS = 85L
        const val OPEN_EXPAND_MS = 100L
        const val OPEN_TOTAL_MS = OPEN_DOT_MS + OPEN_LINE_MS + OPEN_EXPAND_MS // 230ms
        const val HOLD_AFTER_PLAY_MS = 1_000L // 1s hold on final frame before CRT auto-close

        const val CLOSE_LINE_MS = 100L
        const val CLOSE_DOT_SHRINK_MS = 80L
        const val CLOSE_DOT_FADE_MS = 50L
        const val CLOSE_TOTAL_MS = CLOSE_LINE_MS + CLOSE_DOT_SHRINK_MS + CLOSE_DOT_FADE_MS // 230ms
        const val CHANNEL_SWITCH_CLOSE_MS = 190L

        const val CRT_TICK_MS = 16L
        const val CAMERA_TICK_MS = 24L

        data class CameraPose(
            val cx: Float,
            val cy: Float,
            val zoom: Float,
        )

        private fun easeInOutCubic(t: Float): Float {
            val c = t.coerceIn(0f, 1f)
            return if (c < 0.5f) 4f * c * c * c else 1f - ((-2f * c + 2f) * (-2f * c + 2f) * (-2f * c + 2f)) / 2f
        }

        private fun fillCameraState(
            camera: PixelCameraSpec?,
            steadyElapsedMs: Long,
            out: MutableFrameState,
            forceNoLoop: Boolean = false,
        ) {
            if (camera == null || camera.keyframes.isEmpty()) {
                out.camCx = 0.5f
                out.camCy = 0.5f
                out.camZoom = 1f
                return
            }
            val kfs = camera.keyframes
            if (kfs.size == 1) {
                out.camCx = kfs[0].cx
                out.camCy = kfs[0].cy
                out.camZoom = kfs[0].zoom
                return
            }
            val totalSpan = kfs.last().atMs.toLong()
            val tMs = when {
                totalSpan <= 0L -> 0L
                camera.loop && !forceNoLoop -> steadyElapsedMs.coerceAtLeast(0L) % totalSpan
                else -> steadyElapsedMs.coerceIn(0L, totalSpan)
            }
            if (tMs <= kfs.first().atMs.toLong()) {
                out.camCx = kfs.first().cx
                out.camCy = kfs.first().cy
                out.camZoom = kfs.first().zoom
                return
            }
            for (i in 1 until kfs.size) {
                val k0 = kfs[i - 1]
                val k1 = kfs[i]
                val t1 = k1.atMs.toLong()
                if (tMs <= t1) {
                    val t0 = k0.atMs.toLong()
                    val span = (t1 - t0).coerceAtLeast(1L)
                    val e = easeInOutCubic((tMs - t0).toFloat() / span.toFloat())
                    out.camCx = k0.cx + (k1.cx - k0.cx) * e
                    out.camCy = k0.cy + (k1.cy - k0.cy) * e
                    out.camZoom = k0.zoom + (k1.zoom - k0.zoom) * e
                    return
                }
            }
            val last = kfs.last()
            out.camCx = last.cx
            out.camCy = last.cy
            out.camZoom = last.zoom
        }

        fun evaluateCameraPose(camera: PixelCameraSpec?, steadyElapsedMs: Long): CameraPose {
            val out = MutableFrameState()
            fillCameraState(camera, steadyElapsedMs, out)
            return CameraPose(cx = out.camCx, cy = out.camCy, zoom = out.camZoom)
        }

        private fun easeOutCubic(t: Float): Float {
            val inv = 1f - t.coerceIn(0f, 1f)
            return 1f - inv * inv * inv
        }

        private fun easeInCubic(t: Float): Float {
            val c = t.coerceIn(0f, 1f)
            return c * c * c
        }

        private fun openDurationFor(durationMs: Long): Long =
            OPEN_TOTAL_MS.coerceAtMost((durationMs / 3L).coerceAtLeast(60L))

        private fun closeDurationFor(durationMs: Long): Long =
            CLOSE_TOTAL_MS.coerceAtMost((durationMs / 3L).coerceAtLeast(60L))

        private fun fillClosePhase(
            p: Float,
            frameIndex: Int,
            out: MutableFrameState,
        ) {
            val lineEnd = CLOSE_LINE_MS.toFloat() / CLOSE_TOTAL_MS.toFloat()
            val shrinkEnd = (CLOSE_LINE_MS + CLOSE_DOT_SHRINK_MS).toFloat() / CLOSE_TOTAL_MS.toFloat()
            when {
                p < lineEnd -> {
                    val u = p / lineEnd
                    val e = easeInCubic(u)
                    out.set(
                        phase = TransitionPhase.CLOSE_LINE,
                        frameIndex = frameIndex,
                        scaleX = 1f,
                        scaleY = 1f - 0.93f * e,
                        contentAlpha = 1f - 0.65f * e,
                        beamAlpha = e * 0.95f,
                        backdropAlpha = e * 0.9f,
                    )
                }
                p < shrinkEnd -> {
                    val u = (p - lineEnd) / (shrinkEnd - lineEnd)
                    val e = easeInCubic(u)
                    out.set(
                        phase = TransitionPhase.CLOSE_DOT_SHRINK,
                        frameIndex = frameIndex,
                        scaleX = 1f - 0.94f * e,
                        scaleY = 0.07f,
                        contentAlpha = 0f,
                        beamAlpha = 1f,
                        backdropAlpha = (1f - e) * 0.7f,
                    )
                }
                else -> {
                    val u = (p - shrinkEnd) / (1f - shrinkEnd)
                    out.set(
                        phase = TransitionPhase.CLOSE_DOT_FADE,
                        frameIndex = frameIndex,
                        scaleX = 0.06f * (1f - u),
                        scaleY = 0.07f * (1f - u),
                        contentAlpha = 0f,
                        beamAlpha = (1f - easeInCubic(u)).coerceIn(0f, 1f),
                        backdropAlpha = 0f,
                    )
                }
            }
        }

        private fun fillFrameState(
            elapsedMs: Long,
            durationMs: Long,
            fps: Int,
            frameCount: Int,
            loop: Boolean,
            persistent: Boolean,
            holdFreezeAtSteadyMs: Long = -1L,
            out: MutableFrameState,
        ): Boolean {
            if (frameCount <= 0 || elapsedMs < 0L) return false
            if (!persistent && (durationMs <= 0L || elapsedMs >= durationMs)) {
                return false
            }
            val safeFps = fps.coerceAtLeast(1)
            val openTotal = if (persistent) OPEN_TOTAL_MS else openDurationFor(durationMs)
            val closeTotal = if (persistent) 0L else closeDurationFor(durationMs)
            val steadyElapsed = (elapsedMs - openTotal).coerceAtLeast(0L)
            val frameIndex = if (!persistent && holdFreezeAtSteadyMs >= 0L && steadyElapsed >= holdFreezeAtSteadyMs) {
                // Freeze cleanly on the final frame during the post-playback hold & CRT close, even if loop = true.
                frameCount - 1
            } else {
                val rawFrame = steadyElapsed * safeFps / 1000L
                if (loop) {
                    (rawFrame % frameCount).toInt()
                } else {
                    rawFrame.toInt().coerceAtMost(frameCount - 1)
                }
            }

            // 1. CRT Power-On: Dot -> Horizontal Line -> Full Screen Expand
            if (elapsedMs < openTotal) {
                val p = elapsedMs.toFloat() / openTotal.toFloat()
                val dotEnd = OPEN_DOT_MS.toFloat() / OPEN_TOTAL_MS.toFloat()
                val lineEnd = (OPEN_DOT_MS + OPEN_LINE_MS).toFloat() / OPEN_TOTAL_MS.toFloat()
                when {
                    p < dotEnd -> {
                        val u = p / dotEnd
                        out.set(
                            phase = TransitionPhase.OPEN_DOT,
                            frameIndex = 0,
                            scaleX = 0.04f + 0.04f * u,
                            scaleY = 0.07f,
                            contentAlpha = 0f,
                            beamAlpha = 0.35f + 0.65f * easeOutCubic(u),
                            backdropAlpha = u * 0.5f,
                        )
                    }
                    p < lineEnd -> {
                        val u = (p - dotEnd) / (lineEnd - dotEnd)
                        out.set(
                            phase = TransitionPhase.OPEN_LINE,
                            frameIndex = 0,
                            scaleX = 0.08f + 0.92f * easeOutCubic(u),
                            scaleY = 0.07f,
                            contentAlpha = 0f,
                            beamAlpha = 1f,
                            backdropAlpha = 0.5f + 0.5f * u,
                        )
                    }
                    else -> {
                        val u = (p - lineEnd) / (1f - lineEnd)
                        val e = easeOutCubic(u)
                        out.set(
                            phase = TransitionPhase.OPEN_EXPAND,
                            frameIndex = 0,
                            scaleX = 1f,
                            scaleY = 0.07f + 0.93f * e,
                            contentAlpha = 0.35f + 0.65f * e,
                            beamAlpha = (1f - e) * 0.85f,
                            backdropAlpha = 1f - e,
                        )
                    }
                }
                return true
            }

            // 2. CRT Power-Off: Full Screen -> Horizontal Line -> Center Dot -> Off
            if (!persistent) {
                val remaining = durationMs - elapsedMs
                if (remaining <= closeTotal) {
                    val closeElapsed = (closeTotal - remaining).toFloat()
                    val p = (closeElapsed / closeTotal.toFloat()).coerceIn(0f, 1f)
                    fillClosePhase(p, frameIndex, out)
                    return true
                }
            }

            // 3. Steady LCD Playback
            out.set(
                phase = TransitionPhase.STEADY,
                frameIndex = frameIndex,
                scaleX = 1f,
                scaleY = 1f,
                contentAlpha = 1f,
                beamAlpha = 0f,
                backdropAlpha = 0f,
            )
            return true
        }

        /**
         * Returns the steady-playback duration after which auto-close mode freezes on the final frame
         * for [HOLD_AFTER_PLAY_MS], or `-1L` for single-frame static artwork without camera motion
         * (whose display length is defined directly by `item.durationMs`).
         */
        fun computeAutoCloseHoldFreezeMs(
            item: PixelItem,
            grid: PixelGridVariant,
        ): Long {
            val safeFps = item.fps.coerceAtLeast(1)
            val frameCount = grid.frames.size.coerceAtLeast(1)
            val framesMs = (frameCount * 1000L) / safeFps
            val camMs = item.camera
                ?.takeIf { it.keyframes.size >= 2 }
                ?.keyframes
                ?.last()
                ?.atMs
                ?.toLong()
                ?: 0L
            return if (camMs <= 0L && frameCount <= 1) -1L else maxOf(framesMs, camMs)
        }

        /**
         * Computes auto-close duration so the artwork finishes playing all frames AND any camera pan,
         * holds on the final frame for [HOLD_AFTER_PLAY_MS] (1s), then runs CRT TV shutdown.
         * Single-frame static items without camera motion preserve `item.durationMs`.
         */
        fun computeAutoCloseDurationMs(
            item: PixelItem,
            grid: PixelGridVariant,
            holdMs: Long = HOLD_AFTER_PLAY_MS,
        ): Long {
            val contentPlayMs = computeAutoCloseHoldFreezeMs(item, grid)
            val total = if (contentPlayMs < 0L) {
                item.durationMs.toLong()
            } else {
                OPEN_TOTAL_MS + contentPlayMs + holdMs.coerceAtLeast(0L) + CLOSE_TOTAL_MS
            }
            return total.coerceIn(
                PixelBoardLimits.MIN_DURATION_MS.toLong(),
                PixelBoardLimits.MAX_DURATION_MS.toLong(),
            )
        }

        fun computeFrameState(
            elapsedMs: Long,
            durationMs: Long,
            fps: Int,
            frameCount: Int,
            loop: Boolean,
            persistent: Boolean = false,
            holdFreezeAtSteadyMs: Long = -1L,
        ): FrameState? {
            val out = MutableFrameState()
            return if (fillFrameState(elapsedMs, durationMs, fps, frameCount, loop, persistent, holdFreezeAtSteadyMs, out)) {
                out.toImmutable()
            } else {
                null
            }
        }
    }
}

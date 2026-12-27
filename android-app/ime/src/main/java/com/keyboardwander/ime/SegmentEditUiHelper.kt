package com.keyboardwander.ime

import com.keyboardwander.coreffi.NativeCoreEngine
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.VoiceContract

/**
 * Pure-Kotlin helper functions for V1.1 Zhuyin feature flag packing, interactive segment editing,
 * floating reading parsing, and privacy-gated preceding-context snapshot rules (host JVM testable).
 */
internal object SegmentEditUiHelper {

    fun packRepairLevelFlag(level: Int): Int =
        (level.coerceIn(0, 3) shl NativeCoreEngine.FLAG_REPAIR_LEVEL_SHIFT) and
            NativeCoreEngine.FLAG_REPAIR_LEVEL_MASK

    fun buildZhuyinFeatureFlags(
        isZhuyinMode: Boolean,
        shorthandEnabled: Boolean,
        orderTolerance: Boolean,
        segmentEditEnabled: Boolean,
        firstSymbolContextAssoc: Boolean,
        neighborRepairLevel: Int = 0,
    ): Int {
        if (!isZhuyinMode) return 0
        var flags = 0
        if (!shorthandEnabled) flags = flags or NativeCoreEngine.FLAG_NO_TONELESS_SHORTHAND
        if (!orderTolerance) flags = flags or NativeCoreEngine.FLAG_NO_ORDER_TOLERANCE
        if (!segmentEditEnabled) flags = flags or NativeCoreEngine.FLAG_NO_SEGMENT_EDIT
        if (!firstSymbolContextAssoc) flags = flags or NativeCoreEngine.FLAG_NO_FIRST_SYMBOL_ASSOC
        flags = flags or packRepairLevelFlag(neighborRepairLevel)
        return flags
    }

    fun resolveCursorArrowMove(
        hasActiveComposing: Boolean,
        segmentEditEnabled: Boolean,
        syllableCount: Int,
        deltaX: Int,
        blockedByOtherMode: Boolean,
    ): Int? {
        if (!hasActiveComposing || !segmentEditEnabled || syllableCount < 2 ||
            deltaX == 0 || blockedByOtherMode
        ) {
            return null
        }
        return if (deltaX < 0) NativeCoreEngine.MOVE_CURSOR_LEFT else NativeCoreEngine.MOVE_CURSOR_RIGHT
    }

    fun parseSegmentedReading(
        segmentedReadingText: String,
        fallbackReadingText: String,
    ): List<String> {
        val parts = if (segmentedReadingText.isNotEmpty()) {
            segmentedReadingText.split('|').filter { it.isNotEmpty() }
        } else {
            emptyList()
        }
        if (parts.isNotEmpty()) return parts
        return if (fallbackReadingText.isNotEmpty()) listOf(fallbackReadingText) else emptyList()
    }

    fun clampSegmentSpan(
        textLength: Int,
        utf16Start: Int,
        utf16End: Int,
    ): IntRange? {
        if (textLength <= 0) return null
        val start = utf16Start.coerceIn(0, textLength)
        val end = utf16End.coerceIn(0, textLength)
        return if (end > start) start until end else null
    }

    fun shouldReadPrecedingContext(
        hasActiveComposing: Boolean,
        isZhuyinMode: Boolean,
        featureEnabled: Boolean,
        isPasswordField: Boolean,
        armorActive: Boolean,
        learningBlocked: Boolean,
    ): Boolean =
        !hasActiveComposing && isZhuyinMode && featureEnabled &&
            !isPasswordField && !armorActive && !learningBlocked

    /**
     * Safety gate for passing our own in-memory [lastCommittedTail] to the native engine for
     * contextual single-character bigram chain learning (`zh_ctx`) even when external editor
     * text inspection for first-symbol association is turned off. Still strictly blocked in
     * password fields, Armor Mode, incognito, or non-Zhuyin layouts.
     */
    fun canSyncLocalPrecedingContext(
        hasActiveComposing: Boolean,
        isZhuyinMode: Boolean,
        isPasswordField: Boolean,
        armorActive: Boolean,
        learningBlocked: Boolean,
    ): Boolean =
        !hasActiveComposing && isZhuyinMode && !isPasswordField && !armorActive && !learningBlocked

    fun shouldUseConfirmCard(
        segmentEditActive: Boolean,
        candidateMetas: List<NativeCoreEngine.CandidateMeta>,
        candidateCount: Int,
    ): Boolean =
        segmentEditActive && candidateCount > 0 && (candidateMetas.firstOrNull()?.isFullSentence == true)

    internal data class BopomofoPillColors(
        val fillColor: Int,
        val borderColor: Int,
    )

    fun shouldShowBopomofoPill(
        reading: String,
        handwritingOpen: Boolean,
        voiceBarVisible: Boolean,
        voiceState: Int,
        compactVoiceActive: Boolean = false,
    ): Boolean {
        if (reading.isEmpty() || handwritingOpen || compactVoiceActive) return false
        val voiceActivelyCapturing = voiceBarVisible && (
            voiceState == VoiceContract.STATE_LISTENING ||
                voiceState == VoiceContract.STATE_TRANSCRIBING
            )
        return !voiceActivelyCapturing
    }

    internal data class FloatingOverlayInsets(
        val contentTopInsets: Int,
        val visibleTopInsets: Int,
        val useTouchableRegion: Boolean,
    )

    fun computeFloatingBopomofoPillMaxWidthPx(
        availableWidthPx: Int,
    ): Int {
        if (availableWidthPx <= 0) return 1
        return (availableWidthPx * 0.85f).toInt().coerceAtLeast(1)
    }

    fun computeFloatingOverlayInsets(
        imeStackTop: Int,
        kbTop: Int,
        pillVisible: Boolean,
        syllableCount: Int,
        segmentEditEnabled: Boolean,
        pillWidth: Int,
        pillHeight: Int,
        extraOverlayVisible: Boolean = false,
    ): FloatingOverlayInsets {
        val safeVisibleTop = if (pillVisible || extraOverlayVisible) imeStackTop.coerceAtMost(kbTop) else kbTop
        val touchablePill = pillVisible &&
            syllableCount >= 2 &&
            segmentEditEnabled &&
            pillWidth > 0 &&
            pillHeight > 0
        return FloatingOverlayInsets(
            contentTopInsets = kbTop,
            visibleTopInsets = safeVisibleTop,
            useTouchableRegion = touchablePill,
        )
    }

    const val BOPOMOFO_PILL_ALERT_DURATION_MS: Long = 900L

    fun resolveBopomofoPillColors(palette: ImeThemePalette): BopomofoPillColors {
        val fillColor = if (palette.isDark) palette.keyBg else palette.imeBg
        val borderColor = blendRgbOpaque(palette.appBorder, palette.accentBg, 0.50f)
        return BopomofoPillColors(fillColor = fillColor, borderColor = borderColor)
    }

    fun resolveBopomofoPillAlertColors(palette: ImeThemePalette): BopomofoPillColors {
        val fillColor = if (palette.isDark) 0xFF4A1C1C.toInt() else 0xFFFEE2E2.toInt()
        val borderColor = 0xFFEF4444.toInt()
        return BopomofoPillColors(fillColor = fillColor, borderColor = borderColor)
    }

    private fun blendRgbOpaque(base: Int, tint: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val inv = 1f - t
        val r = (((base ushr 16) and 0xFF) * inv + ((tint ushr 16) and 0xFF) * t).toInt().coerceIn(0, 255)
        val g = (((base ushr 8) and 0xFF) * inv + ((tint ushr 8) and 0xFF) * t).toInt().coerceIn(0, 255)
        val b = ((base and 0xFF) * inv + (tint and 0xFF) * t).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}

package com.keyboardwander.ime

import com.keyboardwander.coreffi.NativeCoreEngine

/**
 * Pure-Kotlin helper functions for V1.1 Zhuyin feature flag packing, interactive segment editing,
 * floating reading parsing, and privacy-gated preceding-context snapshot rules (host JVM testable).
 */
internal object SegmentEditUiHelper {

    fun buildZhuyinFeatureFlags(
        isZhuyinMode: Boolean,
        shorthandEnabled: Boolean,
        orderTolerance: Boolean,
        segmentEditEnabled: Boolean,
        firstSymbolContextAssoc: Boolean,
    ): Int {
        if (!isZhuyinMode) return 0
        var flags = 0
        if (!shorthandEnabled) flags = flags or NativeCoreEngine.FLAG_NO_TONELESS_SHORTHAND
        if (!orderTolerance) flags = flags or NativeCoreEngine.FLAG_NO_ORDER_TOLERANCE
        if (!segmentEditEnabled) flags = flags or NativeCoreEngine.FLAG_NO_SEGMENT_EDIT
        if (!firstSymbolContextAssoc) flags = flags or NativeCoreEngine.FLAG_NO_FIRST_SYMBOL_ASSOC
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

    fun shouldUseConfirmCard(
        segmentEditActive: Boolean,
        candidateMetas: List<NativeCoreEngine.CandidateMeta>,
        candidateCount: Int,
    ): Boolean =
        segmentEditActive && candidateCount > 0 && (candidateMetas.firstOrNull()?.isFullSentence == true)
}

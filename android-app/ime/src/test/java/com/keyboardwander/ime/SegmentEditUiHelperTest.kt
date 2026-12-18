package com.keyboardwander.ime

import com.keyboardwander.coreffi.NativeCoreEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmentEditUiHelperTest {

    @Test
    fun buildZhuyinFeatureFlags_respectsAllFourTogglesAndReturnsZeroOutsideZhuyin() {
        assertEquals(
            0,
            SegmentEditUiHelper.buildZhuyinFeatureFlags(
                isZhuyinMode = false,
                shorthandEnabled = false,
                orderTolerance = false,
                segmentEditEnabled = false,
                firstSymbolContextAssoc = false,
            ),
        )

        assertEquals(
            0,
            SegmentEditUiHelper.buildZhuyinFeatureFlags(
                isZhuyinMode = true,
                shorthandEnabled = true,
                orderTolerance = true,
                segmentEditEnabled = true,
                firstSymbolContextAssoc = true,
            ),
        )

        val expectedAllOff = NativeCoreEngine.FLAG_NO_TONELESS_SHORTHAND or
            NativeCoreEngine.FLAG_NO_ORDER_TOLERANCE or
            NativeCoreEngine.FLAG_NO_SEGMENT_EDIT or
            NativeCoreEngine.FLAG_NO_FIRST_SYMBOL_ASSOC
        assertEquals(
            expectedAllOff,
            SegmentEditUiHelper.buildZhuyinFeatureFlags(
                isZhuyinMode = true,
                shorthandEnabled = false,
                orderTolerance = false,
                segmentEditEnabled = false,
                firstSymbolContextAssoc = false,
            ),
        )

        assertEquals(
            NativeCoreEngine.FLAG_NO_ORDER_TOLERANCE or NativeCoreEngine.FLAG_NO_FIRST_SYMBOL_ASSOC,
            SegmentEditUiHelper.buildZhuyinFeatureFlags(
                isZhuyinMode = true,
                shorthandEnabled = true,
                orderTolerance = false,
                segmentEditEnabled = true,
                firstSymbolContextAssoc = false,
            ),
        )
    }

    @Test
    fun resolveCursorArrowMove_routesLeftRightOnlyWhenMultiSyllableAndUnblocked() {
        assertEquals(
            NativeCoreEngine.MOVE_CURSOR_LEFT,
            SegmentEditUiHelper.resolveCursorArrowMove(
                hasActiveComposing = true,
                segmentEditEnabled = true,
                syllableCount = 4,
                deltaX = -1,
                blockedByOtherMode = false,
            ),
        )
        assertEquals(
            NativeCoreEngine.MOVE_CURSOR_RIGHT,
            SegmentEditUiHelper.resolveCursorArrowMove(
                hasActiveComposing = true,
                segmentEditEnabled = true,
                syllableCount = 2,
                deltaX = 1,
                blockedByOtherMode = false,
            ),
        )
        assertNull(
            SegmentEditUiHelper.resolveCursorArrowMove(
                hasActiveComposing = true,
                segmentEditEnabled = true,
                syllableCount = 1,
                deltaX = -1,
                blockedByOtherMode = false,
            ),
        )
        assertNull(
            SegmentEditUiHelper.resolveCursorArrowMove(
                hasActiveComposing = true,
                segmentEditEnabled = false,
                syllableCount = 5,
                deltaX = 1,
                blockedByOtherMode = false,
            ),
        )
        assertNull(
            SegmentEditUiHelper.resolveCursorArrowMove(
                hasActiveComposing = true,
                segmentEditEnabled = true,
                syllableCount = 5,
                deltaX = 1,
                blockedByOtherMode = true,
            ),
        )
        assertNull(
            SegmentEditUiHelper.resolveCursorArrowMove(
                hasActiveComposing = false,
                segmentEditEnabled = true,
                syllableCount = 5,
                deltaX = -1,
                blockedByOtherMode = false,
            ),
        )
    }

    @Test
    fun parseSegmentedReading_splitsPipesAndFallsBackCleanly() {
        assertEquals(
            listOf("ㄐㄧㄣ", "ㄊㄧㄢ", "ㄊㄧㄢ", "ㄑㄧˋ"),
            SegmentEditUiHelper.parseSegmentedReading("ㄐㄧㄣ|ㄊㄧㄢ|ㄊㄧㄢ|ㄑㄧˋ", "ㄐㄧㄣㄊㄧㄢㄊㄧㄢㄑㄧˋ"),
        )
        assertEquals(
            listOf("ㄓㄜˋ"),
            SegmentEditUiHelper.parseSegmentedReading("", "ㄓㄜˋ"),
        )
        assertEquals(
            listOf("ㄐㄧㄣ", "ㄊㄧㄢ"),
            SegmentEditUiHelper.parseSegmentedReading("|ㄐㄧㄣ||ㄊㄧㄢ|", "ㄐㄧㄣㄊㄧㄢ"),
        )
        assertTrue(SegmentEditUiHelper.parseSegmentedReading("", "").isEmpty())
    }

    @Test
    fun clampSegmentSpan_handlesValidOutOfBoundsAndEmptyRanges() {
        assertEquals(0 until 2, SegmentEditUiHelper.clampSegmentSpan(6, 0, 2))
        assertEquals(2 until 6, SegmentEditUiHelper.clampSegmentSpan(6, 2, 99))
        assertNull(SegmentEditUiHelper.clampSegmentSpan(6, 3, 3))
        assertNull(SegmentEditUiHelper.clampSegmentSpan(6, 4, 2))
        assertNull(SegmentEditUiHelper.clampSegmentSpan(0, 0, 2))
    }

    @Test
    fun shouldReadPrecedingContext_strictlyBlocksPasswordArmorAndMidComposing() {
        assertTrue(
            SegmentEditUiHelper.shouldReadPrecedingContext(
                hasActiveComposing = false,
                isZhuyinMode = true,
                featureEnabled = true,
                isPasswordField = false,
                armorActive = false,
                learningBlocked = false,
            ),
        )
        assertFalse(
            SegmentEditUiHelper.shouldReadPrecedingContext(
                hasActiveComposing = true,
                isZhuyinMode = true,
                featureEnabled = true,
                isPasswordField = false,
                armorActive = false,
                learningBlocked = false,
            ),
        )
        assertFalse(
            SegmentEditUiHelper.shouldReadPrecedingContext(
                hasActiveComposing = false,
                isZhuyinMode = false,
                featureEnabled = true,
                isPasswordField = false,
                armorActive = false,
                learningBlocked = false,
            ),
        )
        assertFalse(
            SegmentEditUiHelper.shouldReadPrecedingContext(
                hasActiveComposing = false,
                isZhuyinMode = true,
                featureEnabled = true,
                isPasswordField = true,
                armorActive = false,
                learningBlocked = false,
            ),
        )
        assertFalse(
            SegmentEditUiHelper.shouldReadPrecedingContext(
                hasActiveComposing = false,
                isZhuyinMode = true,
                featureEnabled = true,
                isPasswordField = false,
                armorActive = true,
                learningBlocked = false,
            ),
        )
        assertFalse(
            SegmentEditUiHelper.shouldReadPrecedingContext(
                hasActiveComposing = false,
                isZhuyinMode = true,
                featureEnabled = false,
                isPasswordField = false,
                armorActive = false,
                learningBlocked = false,
            ),
        )
    }

    @Test
    fun shouldUseConfirmCard_requiresSegmentEditAndFullSentenceFirstCandidate() {
        val confirmMetas = listOf(
            NativeCoreEngine.CandidateMeta(NativeCoreEngine.CAND_ZHUYIN_FULL, 0, 4, true),
            NativeCoreEngine.CandidateMeta(NativeCoreEngine.CAND_ZHUYIN_FULL, 0, 2, false),
        )
        assertTrue(SegmentEditUiHelper.shouldUseConfirmCard(true, confirmMetas, 2))
        assertFalse(SegmentEditUiHelper.shouldUseConfirmCard(false, confirmMetas, 2))
        assertFalse(SegmentEditUiHelper.shouldUseConfirmCard(true, confirmMetas, 0))
        val nonFullMetas = listOf(
            NativeCoreEngine.CandidateMeta(NativeCoreEngine.CAND_ZHUYIN_FULL, 0, 1, false),
        )
        assertFalse(SegmentEditUiHelper.shouldUseConfirmCard(true, nonFullMetas, 1))
    }
}

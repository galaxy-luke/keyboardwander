package com.keyboardwander.ime

import com.keyboardwander.coreffi.NativeCoreEngine
import com.keyboardwander.ipc.ThemeCatalog
import com.keyboardwander.ipc.VoiceContract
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

        assertEquals(
            1 shl NativeCoreEngine.FLAG_REPAIR_LEVEL_SHIFT,
            SegmentEditUiHelper.buildZhuyinFeatureFlags(
                isZhuyinMode = true,
                shorthandEnabled = true,
                orderTolerance = true,
                segmentEditEnabled = true,
                firstSymbolContextAssoc = true,
                neighborRepairLevel = 1,
            ),
        )
        assertEquals(
            3 shl NativeCoreEngine.FLAG_REPAIR_LEVEL_SHIFT,
            SegmentEditUiHelper.buildZhuyinFeatureFlags(
                isZhuyinMode = true,
                shorthandEnabled = true,
                orderTolerance = true,
                segmentEditEnabled = true,
                firstSymbolContextAssoc = true,
                neighborRepairLevel = 99,
            ),
        )
        assertEquals(
            0,
            SegmentEditUiHelper.buildZhuyinFeatureFlags(
                isZhuyinMode = false,
                shorthandEnabled = true,
                orderTolerance = true,
                segmentEditEnabled = true,
                firstSymbolContextAssoc = true,
                neighborRepairLevel = 3,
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
        // Local preceding context for zh_ctx stays allowed when first-symbol assoc is off,
        // but strictly blocked in password/armor/incognito/non-Zhuyin/mid-composing states.
        assertTrue(
            SegmentEditUiHelper.canSyncLocalPrecedingContext(
                hasActiveComposing = false,
                isZhuyinMode = true,
                isPasswordField = false,
                armorActive = false,
                learningBlocked = false,
            ),
        )
        assertFalse(
            SegmentEditUiHelper.canSyncLocalPrecedingContext(
                hasActiveComposing = false,
                isZhuyinMode = true,
                isPasswordField = true,
                armorActive = false,
                learningBlocked = false,
            ),
        )
        assertFalse(
            SegmentEditUiHelper.canSyncLocalPrecedingContext(
                hasActiveComposing = false,
                isZhuyinMode = true,
                isPasswordField = false,
                armorActive = true,
                learningBlocked = false,
            ),
        )
        assertFalse(
            SegmentEditUiHelper.canSyncLocalPrecedingContext(
                hasActiveComposing = false,
                isZhuyinMode = true,
                isPasswordField = false,
                armorActive = false,
                learningBlocked = true,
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

    @Test
    fun shouldShowBopomofoPill_hidesOnlyDuringActiveVoiceListeningOrTranscribing() {
        assertFalse(
            SegmentEditUiHelper.shouldShowBopomofoPill(
                reading = "",
                handwritingOpen = false,
                voiceBarVisible = false,
                voiceState = VoiceContract.STATE_IDLE,
            ),
        )
        assertFalse(
            SegmentEditUiHelper.shouldShowBopomofoPill(
                reading = "ㄏ",
                handwritingOpen = true,
                voiceBarVisible = false,
                voiceState = VoiceContract.STATE_IDLE,
            ),
        )
        assertFalse(
            SegmentEditUiHelper.shouldShowBopomofoPill(
                reading = "ㄏ",
                handwritingOpen = false,
                voiceBarVisible = false,
                voiceState = VoiceContract.STATE_IDLE,
                compactVoiceActive = true,
            ),
        )
        assertTrue(
            SegmentEditUiHelper.shouldShowBopomofoPill(
                reading = "ㄏ",
                handwritingOpen = false,
                voiceBarVisible = false,
                voiceState = VoiceContract.STATE_IDLE,
            ),
        )
        // Error / permission / timeout leaves state in STATE_PAUSED_MANUAL; typing must still show pill!
        assertTrue(
            SegmentEditUiHelper.shouldShowBopomofoPill(
                reading = "ㄏㄨ",
                handwritingOpen = false,
                voiceBarVisible = true,
                voiceState = VoiceContract.STATE_PAUSED_MANUAL,
            ),
        )
        assertTrue(
            SegmentEditUiHelper.shouldShowBopomofoPill(
                reading = "ㄏㄨ",
                handwritingOpen = false,
                voiceBarVisible = true,
                voiceState = VoiceContract.STATE_LOADING,
            ),
        )
        assertFalse(
            SegmentEditUiHelper.shouldShowBopomofoPill(
                reading = "ㄏㄨ",
                handwritingOpen = false,
                voiceBarVisible = true,
                voiceState = VoiceContract.STATE_LISTENING,
            ),
        )
        assertFalse(
            SegmentEditUiHelper.shouldShowBopomofoPill(
                reading = "ㄏㄨ",
                handwritingOpen = false,
                voiceBarVisible = true,
                voiceState = VoiceContract.STATE_TRANSCRIBING,
            ),
        )
        assertTrue(
            SegmentEditUiHelper.shouldShowBopomofoPill(
                reading = "ㄏㄨ",
                handwritingOpen = false,
                voiceBarVisible = false,
                voiceState = VoiceContract.STATE_LISTENING,
            ),
        )
    }

    @Test
    fun computeFloatingBopomofoPillMaxWidthPx_capsAt85PercentWithMinOne() {
        assertEquals(850, SegmentEditUiHelper.computeFloatingBopomofoPillMaxWidthPx(1000))
        assertEquals(1, SegmentEditUiHelper.computeFloatingBopomofoPillMaxWidthPx(0))
        assertEquals(1, SegmentEditUiHelper.computeFloatingBopomofoPillMaxWidthPx(-100))
    }

    @Test
    fun computeFloatingOverlayInsets_keepsContentStableExtendsVisibleAndGatesTouchableRegion() {
        val hidden = SegmentEditUiHelper.computeFloatingOverlayInsets(
            imeStackTop = 1000,
            kbTop = 1114,
            pillVisible = false,
            syllableCount = 2,
            segmentEditEnabled = true,
            pillWidth = 220,
            pillHeight = 80,
        )
        assertEquals(1114, hidden.contentTopInsets)
        assertEquals(1114, hidden.visibleTopInsets)
        assertFalse(hidden.useTouchableRegion)

        val singleSyllable = SegmentEditUiHelper.computeFloatingOverlayInsets(
            imeStackTop = 1000,
            kbTop = 1114,
            pillVisible = true,
            syllableCount = 1,
            segmentEditEnabled = true,
            pillWidth = 140,
            pillHeight = 80,
        )
        assertEquals(1114, singleSyllable.contentTopInsets)
        assertEquals(1000, singleSyllable.visibleTopInsets)
        assertFalse(singleSyllable.useTouchableRegion)

        val multiInteractive = SegmentEditUiHelper.computeFloatingOverlayInsets(
            imeStackTop = 1000,
            kbTop = 1114,
            pillVisible = true,
            syllableCount = 3,
            segmentEditEnabled = true,
            pillWidth = 260,
            pillHeight = 80,
        )
        assertEquals(1114, multiInteractive.contentTopInsets)
        assertEquals(1000, multiInteractive.visibleTopInsets)
        assertTrue(multiInteractive.useTouchableRegion)

        val segEditDisabled = SegmentEditUiHelper.computeFloatingOverlayInsets(
            imeStackTop = 1000,
            kbTop = 1114,
            pillVisible = true,
            syllableCount = 3,
            segmentEditEnabled = false,
            pillWidth = 260,
            pillHeight = 80,
        )
        assertEquals(1000, segEditDisabled.visibleTopInsets)
        assertFalse(segEditDisabled.useTouchableRegion)

        val zeroSize = SegmentEditUiHelper.computeFloatingOverlayInsets(
            imeStackTop = 1000,
            kbTop = 1114,
            pillVisible = true,
            syllableCount = 3,
            segmentEditEnabled = true,
            pillWidth = 0,
            pillHeight = 80,
        )
        assertEquals(1000, zeroSize.visibleTopInsets)
        assertFalse(zeroSize.useTouchableRegion)

        val toastOnly = SegmentEditUiHelper.computeFloatingOverlayInsets(
            imeStackTop = 1000,
            kbTop = 1114,
            pillVisible = false,
            syllableCount = 3,
            segmentEditEnabled = true,
            pillWidth = 220,
            pillHeight = 80,
            extraOverlayVisible = true,
        )
        assertEquals(1114, toastOnly.contentTopInsets)
        assertEquals(1000, toastOnly.visibleTopInsets)
        assertFalse(toastOnly.useTouchableRegion)
    }

    @Test
    fun resolveBopomofoPillColors_ensuresDistinctBorderOnDeepMintAndBreezeMint() {
        fun luminance(argb: Int): Double {
            fun ch(v: Int): Double {
                val c = v / 255.0
                return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * ch((argb ushr 16) and 0xFF) +
                0.7152 * ch((argb ushr 8) and 0xFF) +
                0.0722 * ch(argb and 0xFF)
        }

        fun contrast(a: Int, b: Int): Double {
            val l1 = maxOf(luminance(a), luminance(b))
            val l2 = minOf(luminance(a), luminance(b))
            return (l1 + 0.05) / (l2 + 0.05)
        }

        val deepMint = ThemeCatalog.findById("deep_mint")!!
        val deepColors = SegmentEditUiHelper.resolveBopomofoPillColors(deepMint)
        assertEquals(deepMint.keyBg, deepColors.fillColor)
        assertTrue("deep_mint border/fill contrast too low", contrast(deepColors.borderColor, deepColors.fillColor) >= 3.0)
        assertTrue("deep_mint border/candBg contrast too low", contrast(deepColors.borderColor, deepMint.imeCandidateBg) >= 3.0)
        assertTrue("deep_mint text/fill contrast too low", contrast(deepMint.keyMainText, deepColors.fillColor) >= 4.5)

        val breezeMint = ThemeCatalog.findById("breeze_mint")!!
        val breezeColors = SegmentEditUiHelper.resolveBopomofoPillColors(breezeMint)
        assertEquals(breezeMint.imeBg, breezeColors.fillColor)
        assertTrue("breeze_mint border/fill contrast too low", contrast(breezeColors.borderColor, breezeColors.fillColor) >= 2.0)
        assertTrue("breeze_mint border/candBg contrast too low", contrast(breezeColors.borderColor, breezeMint.imeCandidateBg) >= 2.0)
        assertTrue("breeze_mint text/fill contrast too low", contrast(breezeMint.keyMainText, breezeColors.fillColor) >= 4.5)
    }

    @Test
    fun resolveBopomofoPillAlertColors_providesOpaqueHighVisibilityRedOnLightAndDark() {
        val light = ThemeCatalog.findById("breeze_mint")!!
        val dark = ThemeCatalog.findById("deep_mint")!!

        val lightAlert = SegmentEditUiHelper.resolveBopomofoPillAlertColors(light)
        val darkAlert = SegmentEditUiHelper.resolveBopomofoPillAlertColors(dark)

        assertEquals(0xFFEF4444.toInt(), lightAlert.borderColor)
        assertEquals(0xFFEF4444.toInt(), darkAlert.borderColor)
        assertEquals(0xFF, (lightAlert.fillColor ushr 24) and 0xFF)
        assertEquals(0xFF, (darkAlert.fillColor ushr 24) and 0xFF)
        assertTrue(lightAlert.fillColor != SegmentEditUiHelper.resolveBopomofoPillColors(light).fillColor)
        assertTrue(darkAlert.fillColor != SegmentEditUiHelper.resolveBopomofoPillColors(dark).fillColor)
        assertEquals(900L, SegmentEditUiHelper.BOPOMOFO_PILL_ALERT_DURATION_MS)
    }
}

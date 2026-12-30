package com.keyboardwander.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardModeTraitsTest {

    @Test
    fun allModes_matchV1577TruthTable() {
        val expected = mapOf(
            KeyboardMode.DAQIAN_41 to KeyboardModeTraits(
                remembersAsAlpha = true,
                isChineseIme = true,
                isZhuyinTyping = true,
                supportsZhuyinGlide = true,
                togglesToEnglish = true,
                nonChineseForPrediction = false,
                allowsAutoLearn = true,
                hasCharAndSpaceRows = true,
            ),
            KeyboardMode.ZHUYIN_ETEN26 to KeyboardModeTraits(
                remembersAsAlpha = true,
                isChineseIme = true,
                isZhuyinTyping = true,
                supportsZhuyinGlide = true,
                togglesToEnglish = true,
                nonChineseForPrediction = false,
                allowsAutoLearn = true,
                hasCharAndSpaceRows = true,
            ),
            KeyboardMode.ZHUYIN_HSU26 to KeyboardModeTraits(
                remembersAsAlpha = true,
                isChineseIme = true,
                isZhuyinTyping = true,
                supportsZhuyinGlide = true,
                togglesToEnglish = true,
                nonChineseForPrediction = false,
                allowsAutoLearn = true,
                hasCharAndSpaceRows = true,
            ),
            KeyboardMode.ZHUYIN_3X4 to KeyboardModeTraits(
                remembersAsAlpha = true,
                isChineseIme = true,
                isZhuyinTyping = true,
                supportsZhuyinGlide = false,
                togglesToEnglish = true,
                nonChineseForPrediction = false,
                allowsAutoLearn = true,
                hasCharAndSpaceRows = false,
            ),
            KeyboardMode.STROKE_5 to KeyboardModeTraits(
                remembersAsAlpha = true,
                isChineseIme = true,
                isZhuyinTyping = false,
                supportsZhuyinGlide = false,
                togglesToEnglish = true,
                nonChineseForPrediction = false,
                allowsAutoLearn = true,
                hasCharAndSpaceRows = false,
            ),
            KeyboardMode.PINYIN_26 to KeyboardModeTraits(
                remembersAsAlpha = true,
                isChineseIme = true,
                isZhuyinTyping = false,
                supportsZhuyinGlide = false,
                togglesToEnglish = true,
                nonChineseForPrediction = false,
                allowsAutoLearn = true,
                hasCharAndSpaceRows = true,
            ),
            KeyboardMode.QWERTY_EN to KeyboardModeTraits(
                remembersAsAlpha = true,
                isChineseIme = false,
                isZhuyinTyping = false,
                supportsZhuyinGlide = false,
                togglesToEnglish = false,
                nonChineseForPrediction = true,
                allowsAutoLearn = false,
                hasCharAndSpaceRows = true,
            ),
            KeyboardMode.QWERTY_PASSWORD to KeyboardModeTraits(
                remembersAsAlpha = true,
                isChineseIme = false,
                isZhuyinTyping = false,
                supportsZhuyinGlide = false,
                togglesToEnglish = false,
                nonChineseForPrediction = true,
                allowsAutoLearn = false,
                hasCharAndSpaceRows = true,
            ),
            KeyboardMode.NUMPAD to KeyboardModeTraits(
                remembersAsAlpha = false,
                isChineseIme = false,
                isZhuyinTyping = false,
                supportsZhuyinGlide = false,
                togglesToEnglish = false,
                nonChineseForPrediction = true,
                allowsAutoLearn = false,
                hasCharAndSpaceRows = false,
            ),
            KeyboardMode.SYMBOLS_123 to KeyboardModeTraits(
                remembersAsAlpha = false,
                isChineseIme = false,
                isZhuyinTyping = false,
                supportsZhuyinGlide = false,
                togglesToEnglish = false,
                nonChineseForPrediction = false,
                allowsAutoLearn = true,
                hasCharAndSpaceRows = false,
            ),
            KeyboardMode.SYMBOLS_MORE to KeyboardModeTraits(
                remembersAsAlpha = false,
                isChineseIme = false,
                isZhuyinTyping = false,
                supportsZhuyinGlide = false,
                togglesToEnglish = false,
                nonChineseForPrediction = false,
                allowsAutoLearn = true,
                hasCharAndSpaceRows = false,
            ),
            KeyboardMode.EXT_LANG to KeyboardModeTraits(
                remembersAsAlpha = true,
                isChineseIme = false,
                isZhuyinTyping = false,
                supportsZhuyinGlide = false,
                togglesToEnglish = false,
                nonChineseForPrediction = true,
                allowsAutoLearn = false,
                hasCharAndSpaceRows = true,
            ),
        )

        for ((mode, traits) in expected) {
            assertEquals("Mismatch for $mode", traits, mode.traits)
        }
        assertEquals(expected.keys, KeyboardMode.entries.toSet())
    }

    @Test
    fun zhuyin3x4_typingAndGlidePredicatesRemainDistinct() {
        assertTrue(KeyboardMode.ZHUYIN_3X4.traits.isZhuyinTyping)
        assertFalse(KeyboardMode.ZHUYIN_3X4.traits.supportsZhuyinGlide)
    }

    @Test
    fun symbols_preserveV1577NonChinesePredictionAndAutoLearnBehavior() {
        assertFalse(KeyboardMode.SYMBOLS_123.traits.nonChineseForPrediction)
        assertFalse(KeyboardMode.SYMBOLS_MORE.traits.nonChineseForPrediction)
        assertTrue(KeyboardMode.SYMBOLS_123.traits.allowsAutoLearn)
        assertTrue(KeyboardMode.SYMBOLS_MORE.traits.allowsAutoLearn)
    }
}

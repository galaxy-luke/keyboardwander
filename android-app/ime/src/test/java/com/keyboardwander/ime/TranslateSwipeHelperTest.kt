package com.keyboardwander.ime

import org.junit.Assert.assertEquals
import org.junit.Test

class TranslateSwipeHelperTest {

    @Test
    fun computeDeleteLen_handlesAsciiWordsSpacesAndOvershoot() {
        val text = "hello world  "
        assertEquals(7, TranslateSwipeHelper.computeDeleteLen(text, 1))
        assertEquals("hello ", text.substring(0, text.length - 7))
        assertEquals(text.length, TranslateSwipeHelper.computeDeleteLen(text, 2))
        assertEquals(text.length, TranslateSwipeHelper.computeDeleteLen(text, 5))
        assertEquals(0, TranslateSwipeHelper.computeDeleteLen(text, 0))
        assertEquals(0, TranslateSwipeHelper.computeDeleteLen("", 1))
    }

    @Test
    fun computeDeleteLen_handlesCjkChunksAndPunctuationStops() {
        val text = "今天天氣，真不錯啊"
        assertEquals(3, TranslateSwipeHelper.computeDeleteLen(text, 1))
        assertEquals("今天天氣，真", text.substring(0, text.length - 3))
        assertEquals(4, TranslateSwipeHelper.computeDeleteLen(text, 2))
        assertEquals(5, TranslateSwipeHelper.computeDeleteLen(text, 3))
        assertEquals(8, TranslateSwipeHelper.computeDeleteLen(text, 4))
    }

    @Test
    fun computeDeleteLen_respectsSurrogatePairEmojis() {
        val emoji = "\uD83D\uDE00" // 😀 (2 UTF-16 code units, 1 code point)
        val text = "hi $emoji$emoji"
        val del1 = TranslateSwipeHelper.computeDeleteLen(text, 1)
        assertEquals(4, del1)
        assertEquals("hi ", text.substring(0, text.length - del1))
        val text4 = "$emoji$emoji$emoji$emoji"
        val del4 = TranslateSwipeHelper.computeDeleteLen(text4, 1)
        assertEquals(6, del4) // 3 code points * 2 UTF-16 code units
        assertEquals(emoji, text4.substring(0, text4.length - del4))
    }

    @Test
    fun computeDeleteLen_shrinkingStepsIsNonDestructive() {
        val text = "one two three"
        val twoSteps = TranslateSwipeHelper.computeDeleteLen(text, 2)
        val oneStep = TranslateSwipeHelper.computeDeleteLen(text, 1)
        assertEquals(9, twoSteps)
        assertEquals(5, oneStep)
        assertEquals("one two ", text.substring(0, text.length - oneStep))
    }
}

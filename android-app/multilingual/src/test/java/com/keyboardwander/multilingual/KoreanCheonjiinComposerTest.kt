package com.keyboardwander.multilingual

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KoreanCheonjiinComposerTest {

    private fun typeAll(seq: String): String {
        val c = KoreanCheonjiinComposer()
        val committed = StringBuilder()
        var composing = ""
        for (ch in seq) {
            val out = c.onChar(ch.code)
            committed.append(out.commitText)
            composing = out.composingText
        }
        return committed.toString() + composing
    }

    @Test
    fun all21Vowels_reachableViaCheonjiinKeys() {
        val cases = listOf(
            "ㅣㆍ" to "ㅏ",
            "ㅣㆍㅣ" to "ㅐ",
            "ㅣㆍㆍ" to "ㅑ",
            "ㅣㆍㆍㅣ" to "ㅒ",
            "ㆍㅣ" to "ㅓ",
            "ㆍㅣㅣ" to "ㅔ",
            "ㆍㆍㅣ" to "ㅕ",
            "ㆍㆍㅣㅣ" to "ㅖ",
            "ㆍㅡ" to "ㅗ",
            "ㆍㅡㅣㆍ" to "ㅘ",
            "ㆍㅡㅣㆍㅣ" to "ㅙ",
            "ㆍㅡㅣ" to "ㅚ",
            "ㆍㆍㅡ" to "ㅛ",
            "ㅡㆍ" to "ㅜ",
            "ㅡㆍㆍㅣ" to "ㅝ",
            "ㅡㆍㆍㅣㅣ" to "ㅞ",
            "ㅡㆍㅣ" to "ㅟ",
            "ㅡㆍㆍ" to "ㅠ",
            "ㅡ" to "ㅡ",
            "ㅡㅣ" to "ㅢ",
            "ㅣ" to "ㅣ",
        )
        for ((keys, expected) in cases) {
            assertEquals("Failed vowel for $keys", expected, typeAll(keys))
        }
    }

    @Test
    fun consonantCyclingAndSeparator_composeWordsCorrectly() {
        assertEquals("ㄱ", typeAll("ㄱ"))
        assertEquals("ㅋ", typeAll("ㄱㄱ"))
        assertEquals("ㄲ", typeAll("ㄱㄱㄱ"))
        assertEquals("ㄱ", typeAll("ㄱㄱㄱㄱ"))
        assertEquals("ㄹ", typeAll("ㄴㄴ"))
        assertEquals("ㅁ", typeAll("ㅇㅇ"))

        // 학교: ㅎ(ㅅㅅ) + ㅏ(ㅣㆍ) + ㄱ + → + ㄱ + ㅛ(ㆍㆍㅡ)
        assertEquals("학교", typeAll("ㅅㅅㅣㆍㄱ→ㄱㆍㆍㅡ"))
        // 안녕: ㅇ + ㅏ(ㅣㆍ) + ㄴ + → + ㄴ + ㅕ(ㆍㆍㅣ) + ㅇ
        assertEquals("안녕", typeAll("ㅇㅣㆍㄴ→ㄴㆍㆍㅣㅇ"))
    }

    @Test
    fun disallowedFinalAutoDetaches_andDoubleFinalResyllabifies() {
        // 오빠: ㅇ + ㅗ(ㆍㅡ) + ㅂㅂㅂ(옵→옾→오+ㅃ) + ㅏ(ㅣㆍ)
        assertEquals("오빠", typeAll("ㅇㆍㅡㅂㅂㅂㅣㆍ"))
        // 가따: ㄱ + ㅏ(ㅣㆍ) + ㄷㄷㄷ(갇→같→가+ㄸ) + ㅏ(ㅣㆍ)
        assertEquals("가따", typeAll("ㄱㅣㆍㄷㄷㄷㅣㆍ"))
        // 어쩌: ㅇ + ㅓ(ㆍㅣ) + ㅈㅈㅈ(엏/멎→어+ㅉ) + ㅓ(ㆍㅣ)
        assertEquals("어쩌", typeAll("ㅇㆍㅣㅈㅈㅈㆍㅣ"))

        // 닭 + ㅣ -> 달기
        assertEquals("닭", typeAll("ㄷㅣㆍㄴㄴㄱ"))
        assertEquals("달기", typeAll("ㄷㅣㆍㄴㄴㄱㅣ"))
    }

    @Test
    fun doubleFinalCycling_keepsFirstTailWhenRecombineFails() {
        // 달콤: ㄷ+ㅏ+ㄹ(ㄴㄴ)+ㄱ(닭) + ㄱ(ㅋ -> 달+ㅋ) + ㅗ(ㆍㅡ) + ㅁ(ㅇㅇ)
        assertEquals("달콤", typeAll("ㄷㅣㆍㄴㄴㄱㄱㆍㅡㅇㅇ"))
        // 밥해: ㅂ+ㅏ+ㅂ+ㅅ(밦) + ㅅ(ㅎ -> 밥+ㅎ) + ㅐ(ㅣㆍㅣ)
        assertEquals("밥해", typeAll("ㅂㅣㆍㅂㅅㅅㅣㆍㅣ"))
        // 안차: ㅇ+ㅏ+ㄴ+ㅈ(앉) + ㅈ(ㅊ -> 안+ㅊ) + ㅏ(ㅣㆍ)
        assertEquals("안차", typeAll("ㅇㅣㆍㄴㅈㅈㅣㆍ"))
        // 읊: ㅇ+ㅡ+ㄹ(ㄴㄴ)+ㅂ+ㅂ(ㅍ recombines into double final 읊)
        assertEquals("읊", typeAll("ㅇㅡㄴㄴㅂㅂ"))
        // 을빠: ㅇ+ㅡ+ㄹ(ㄴㄴ)+ㅂ+ㅂ+ㅂ(ㅃ cannot recombine -> 을+ㅃ) + ㅏ(ㅣㆍ)
        assertEquals("을빠", typeAll("ㅇㅡㄴㄴㅂㅂㅂㅣㆍ"))
    }

    @Test
    fun stepwiseBackspace_decomposesDoubleFinalAndCompoundVowels() {
        val c = KoreanCheonjiinComposer()
        for (ch in "ㄷㅣㆍㄴㄴㄱ") c.onChar(ch.code) // 닭
        assertEquals("달", c.onBackspace().composingText)
        assertEquals("다", c.onBackspace().composingText)
        assertEquals("디", c.onBackspace().composingText)
        assertEquals("ㄷ", c.onBackspace().composingText)
        assertEquals("", c.onBackspace().composingText)
        assertFalse(c.hasComposing)

        val c2 = KoreanCheonjiinComposer()
        for (ch in "ㆍㅡㅣㆍㅣ") c2.onChar(ch.code) // ㅙ
        assertEquals("ㅘ", c2.onBackspace().composingText)
        assertEquals("ㅚ", c2.onBackspace().composingText)
        assertEquals("ㅗ", c2.onBackspace().composingText)
        assertEquals("ㆍ", c2.onBackspace().composingText)
        assertEquals("", c2.onBackspace().composingText)

        val c3 = KoreanCheonjiinComposer()
        for (ch in "ㅡㆍㆍㅣㅣ") c3.onChar(ch.code) // ㅞ
        assertEquals("ㅝ", c3.onBackspace().composingText)
        assertEquals("ㅠ", c3.onBackspace().composingText)
        assertEquals("ㅜ", c3.onBackspace().composingText)
        assertEquals("ㅡ", c3.onBackspace().composingText)
        assertEquals("", c3.onBackspace().composingText)
    }

    @Test
    fun layout_hasFourRowsAllSevenGroupsAndControls() {
        val rows = KoreanCheonjiinLayout.buildRows(ExtLayoutRequest(ExtShiftState.OFF, withNumberRow = true))
        assertEquals(4, rows.size)
        val codes = rows.flatten().filter { it.kind == ExtKeyKind.CHAR }.map { it.code.toChar() }.toSet()
        for (ch in listOf('ㅣ', 'ㆍ', 'ㅡ', 'ㄱ', 'ㄴ', 'ㄷ', 'ㅂ', 'ㅅ', 'ㅈ', 'ㅇ', '→')) {
            assertTrue("Missing Cheonjiin key $ch", ch in codes)
        }
        assertEquals("천/中", rows.last().first().label)
        val consonantKeys = rows.flatten().filter {
            it.code.toChar() in listOf('ㄱ', 'ㄷ', 'ㅂ', 'ㅅ', 'ㅈ')
        }
        assertEquals(5, consonantKeys.size)
        for (k in consonantKeys) {
            assertEquals("Inert tense subLabel must stay empty on ${k.label}", "", k.subLabel)
        }
    }

    @Test
    fun vowelTransitions_eoPlusDotToA_and_yeoPlusDotToYa() {
        val c1 = KoreanCheonjiinComposer()
        var out1 = ExtComposeOutcome()
        for (ch in "ㅇㆍㅣㆍ") out1 = c1.onChar(ch.code) // ㅇ + ㅓ + ㆍ -> 아
        assertEquals("아", out1.composingText)

        val c2 = KoreanCheonjiinComposer()
        var out2 = ExtComposeOutcome()
        for (ch in "ㅇㆍㆍㅣㆍ") out2 = c2.onChar(ch.code) // ㅇ + ㅕ + ㆍ -> 야
        assertEquals("야", out2.composingText)
    }
}

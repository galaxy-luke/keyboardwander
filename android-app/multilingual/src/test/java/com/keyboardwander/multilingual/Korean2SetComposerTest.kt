package com.keyboardwander.multilingual

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Korean2SetComposerTest {

    private fun typeAll(c: Korean2SetComposer, seq: String): Pair<String, String> {
        val committed = StringBuilder()
        var composing = ""
        for (ch in seq) {
            val out = c.onChar(ch.code, shifted = ch in 'A'..'Z')
            committed.append(out.commitText)
            composing = out.composingText
        }
        return committed.toString() to composing
    }

    @Test
    fun basicSyllable_LV_and_LVT() {
        val c = Korean2SetComposer()
        val (com, cur) = typeAll(c, "rk") // ㄱ + ㅏ = 가
        assertEquals("", com)
        assertEquals("가", cur)
        val out = c.onChar('s'.code) // + ㄴ = 간
        assertEquals("", out.commitText)
        assertEquals("간", out.composingText)
    }

    @Test
    fun standaloneInitialConsonant_emitsSingleCompatibilityJamo_noFiller() {
        val c = Korean2SetComposer()
        val out = c.onChar('ㄱ'.code)
        assertEquals("ㄱ", out.composingText)
        assertEquals(1, out.composingText.length)
        assertEquals('\u3131', out.composingText[0])
        assertFalse(out.composingText.contains('\u1160'))
        assertFalse(out.composingText.contains('\u1100'))
    }

    @Test
    fun repeatedConsonants_produceCompatJamoStream() {
        val c = Korean2SetComposer()
        val (com, cur) = typeAll(c, "rrr")
        assertEquals("ㄱㄱ", com)
        assertEquals("ㄱ", cur)
        assertEquals(2, com.length)
        assertEquals(1, cur.length)
    }

    @Test
    fun allSevenCompoundVowels_composeCorrectly() {
        val cases = listOf(
            "rhk" to "과",  // ㄱ + ㅗ + ㅏ = ㅘ
            "rho" to "괘",  // ㄱ + ㅗ + ㅐ = ㅙ
            "rhl" to "괴",  // ㄱ + ㅗ + ㅣ = ㅚ
            "rnj" to "궈",  // ㄱ + ㅜ + ㅓ = ㅝ
            "rnp" to "궤",  // ㄱ + ㅜ + ㅔ = ㅞ
            "rnl" to "귀",  // ㄱ + ㅜ + ㅣ = ㅟ
            "dml" to "의",  // ㅇ + ㅡ + ㅣ = ㅢ
        )
        for ((keys, expected) in cases) {
            val c = Korean2SetComposer()
            val (com, cur) = typeAll(c, keys)
            assertEquals("Failed for $keys", expected, com + cur)
        }
    }

    @Test
    fun standaloneCompoundVowel_composesAndBackspaces() {
        val c = Korean2SetComposer()
        assertEquals("ㅗ", c.onChar('ㅗ'.code).composingText)
        assertEquals("ㅘ", c.onChar('ㅏ'.code).composingText)
        assertEquals("ㅗ", c.onBackspace().composingText)
        assertEquals("", c.onBackspace().composingText)
        assertFalse(c.hasComposing)
    }

    @Test
    fun allElevenDoubleFinals_composeCorrectly() {
        val cases = listOf(
            "ㄱㅏㄱㅅ" to "갃", // ㄳ
            "ㄱㅏㄴㅈ" to "갅", // ㄵ
            "ㄱㅏㄴㅎ" to "갆", // ㄶ
            "ㄱㅏㄹㄱ" to "갉", // ㄺ
            "ㄱㅏㄹㅁ" to "갊", // ㄻ
            "ㄱㅏㄹㅂ" to "갋", // ㄼ
            "ㄱㅏㄹㅅ" to "갌", // ㄽ
            "ㄱㅏㄹㅌ" to "갍", // ㄾ
            "ㄱㅏㄹㅍ" to "갎", // ㄿ
            "ㄱㅏㄹㅎ" to "갏", // ㅀ
            "ㄱㅏㅂㅅ" to "값", // ㅄ
        )
        for ((keys, expected) in cases) {
            val c = Korean2SetComposer()
            val (com, cur) = typeAll(c, keys)
            assertEquals("Failed for $keys", expected, com + cur)
        }
        assertEquals("갃", typeAll(Korean2SetComposer(), "rkrt").let { it.first + it.second })
    }

    @Test
    fun disallowedFinals_doubleTenseConsonants_startNextSyllable() {
        for (ch in listOf('ㄸ', 'ㅃ', 'ㅉ')) {
            val c = Korean2SetComposer()
            typeAll(c, "ㄱㅏ")
            val out = c.onChar(ch.code)
            assertEquals("가", out.commitText)
            assertEquals(ch.toString(), out.composingText)
            assertEquals(1, out.composingText.length)
        }
    }

    @Test
    fun resyllabification_singleFinalMovesToNextInitial() {
        val c = Korean2SetComposer()
        val (com, cur) = typeAll(c, "ㅎㅏㄴㅏ")
        assertEquals("하", com)
        assertEquals("나", cur)
    }

    @Test
    fun resyllabification_doubleFinalSplitsCleanly() {
        val c = Korean2SetComposer()
        val (com, cur) = typeAll(c, "ㄷㅏㄹㄱㅣ")
        assertEquals("달", com)
        assertEquals("기", cur)
    }

    @Test
    fun stepwiseBackspace_doubleFinalToEmpty() {
        val c = Korean2SetComposer()
        typeAll(c, "ㄷㅏㄹㄱ") // 닭
        assertEquals("달", c.onBackspace().composingText)
        assertEquals("다", c.onBackspace().composingText)
        val leadOnly = c.onBackspace().composingText
        assertEquals("ㄷ", leadOnly)
        assertEquals(1, leadOnly.length)
        assertEquals('\u3137', leadOnly[0])
        assertEquals("", c.onBackspace().composingText)
        assertFalse(c.hasComposing)
    }

    @Test
    fun stepwiseBackspace_compoundVowelDecomposes() {
        val c = Korean2SetComposer()
        typeAll(c, "ㄱㅗㅏ") // 과
        assertEquals("고", c.onBackspace().composingText)
        assertEquals("ㄱ", c.onBackspace().composingText)
        val last = c.onBackspace()
        assertTrue(last.handled)
        assertEquals("", last.composingText)
        assertFalse(c.onBackspace().handled)
    }

    @Test
    fun stepwiseBackspace_precomposedCompoundVowel_treatedAsSingleKey() {
        val c = Korean2SetComposer()
        c.onChar('ㄱ'.code)
        c.onChar('ㅘ'.code)
        // Since ㅘ was typed as a single key, backspace removes it directly to ㄱ.
        assertEquals("ㄱ", c.onBackspace().composingText)
    }

    @Test
    fun shiftDoubleConsonantsAndVowels_composeCorrectly() {
        val c = Korean2SetComposer()
        val (com, cur) = typeAll(c, "Qk") // ㅃ + ㅏ = 빠
        assertEquals("", com)
        assertEquals("빠", cur)
        assertEquals("짜", typeAll(Korean2SetComposer(), "Wk").second)
        assertEquals("따", typeAll(Korean2SetComposer(), "Ek").second)
        assertEquals("까", typeAll(Korean2SetComposer(), "Rk").second)
        assertEquals("싸", typeAll(Korean2SetComposer(), "Tk").second)
        assertEquals("얘", typeAll(Korean2SetComposer(), "dO").second)
        assertEquals("예", typeAll(Korean2SetComposer(), "dP").second)
    }

    @Test
    fun spaceCommitsComposingPlusAsciiSpace() {
        val c = Korean2SetComposer()
        typeAll(c, "dkssud") // 안녕? no, dkssud -> 안녕 = dkssud? d+k=아, +s=안, s+u=녀, +d=녕
        val out = c.onSpace()
        assertEquals("녕 ", out.commitText)
        assertEquals("", out.composingText)
        assertFalse(c.hasComposing)
    }

    @Test
    fun helloWorld_dkssudgktpdy() {
        val c = Korean2SetComposer()
        val (com, cur) = typeAll(c, "dkssudgktpdy")
        assertEquals("안녕하세요", com + cur)
    }

    @Test
    fun enter_commitsWhenComposing_elseNotHandled() {
        val c = Korean2SetComposer()
        assertFalse(c.onEnter().handled)
        typeAll(c, "ㅎㅏㄴ")
        val out = c.onEnter()
        assertTrue(out.handled)
        assertEquals("한", out.commitText)
        assertFalse(c.hasComposing)
    }

    @Test
    fun nonHangulChar_flushesActiveSyllable() {
        val c = Korean2SetComposer()
        typeAll(c, "ㄱㅏ")
        val out = c.onChar('!'.code)
        assertEquals("가!", out.commitText)
        assertEquals("", out.composingText)
    }

    @Test
    fun layout_followEnNumberRow_andShiftLayer() {
        val off = Korean2SetLayout.buildRows(ExtLayoutRequest(ExtShiftState.OFF))
        assertEquals(4, off.size)
        assertEquals("ㅂ", off[0][0].label)

        val shiftedWithNum = Korean2SetLayout.buildRows(
            ExtLayoutRequest(ExtShiftState.SINGLE, withNumberRow = true, showGlobeKey = true),
        )
        assertEquals(5, shiftedWithNum.size)
        assertEquals("1", shiftedWithNum[0][0].label)
        assertEquals("ㅃ", shiftedWithNum[1][0].label)
        assertEquals("ㅒ", shiftedWithNum[1][8].label)
        assertEquals("ㅖ", shiftedWithNum[1][9].label)
        assertTrue(shiftedWithNum.last().any { it.kind == ExtKeyKind.GLOBE })

        // Unshifted row 1 exposes tense/compound Hangul via flick-up & long-press while keeping flick-down digits.
        val expectedPairs = listOf(
            0 to ("ㅃ" to "1"),
            1 to ("ㅉ" to "2"),
            2 to ("ㄸ" to "3"),
            3 to ("ㄲ" to "4"),
            4 to ("ㅆ" to "5"),
            8 to ("ㅒ" to "9"),
            9 to ("ㅖ" to "0"),
        )
        for ((idx, pair) in expectedPairs) {
            val (tense, sym) = pair
            val cell = off[0][idx]
            assertEquals(tense, cell.subLabel)
            assertEquals(tense, cell.flickUpLiteral)
            assertEquals(tense, cell.longPressFallback)
            assertEquals(sym, cell.flickDownLiteral)
            assertEquals(listOf(tense, sym), cell.longPressOptions)
        }
    }
}

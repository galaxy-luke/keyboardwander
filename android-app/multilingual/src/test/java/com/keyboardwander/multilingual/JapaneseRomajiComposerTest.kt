package com.keyboardwander.multilingual

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JapaneseRomajiComposerTest {

    private fun typeAll(c: JapaneseRomajiComposer, seq: String): ExtComposeOutcome {
        var last = ExtComposeOutcome()
        for (ch in seq) {
            last = c.onChar(ch.code)
        }
        return last
    }

    @Test
    fun gojuonVowelsAndConsonants() {
        assertEquals("あいうえお", typeAll(JapaneseRomajiComposer(), "aiueo").composingText)
        assertEquals("かきくけこ", typeAll(JapaneseRomajiComposer(), "kakikukeko").composingText)
        assertEquals("さしすせそ", typeAll(JapaneseRomajiComposer(), "sashisuseso").composingText)
        assertEquals("さしすせそ", typeAll(JapaneseRomajiComposer(), "sasisuseso").composingText)
    }

    @Test
    fun dakutenAndHandakuten() {
        assertEquals("がぎぐげご", typeAll(JapaneseRomajiComposer(), "gagigugego").composingText)
        assertEquals("ぱぴぷぺぽ", typeAll(JapaneseRomajiComposer(), "papipupepo").composingText)
        assertEquals("じづ", typeAll(JapaneseRomajiComposer(), "zidu").composingText)
    }

    @Test
    fun msImePriority_tiAndDi_vs_thiAndDhi() {
        val ti = typeAll(JapaneseRomajiComposer(), "ti")
        assertEquals(listOf("ち", "チ", "ti"), ti.candidates)

        val di = typeAll(JapaneseRomajiComposer(), "di")
        assertEquals(listOf("ぢ", "ヂ", "di"), di.candidates)

        val thi = typeAll(JapaneseRomajiComposer(), "thi")
        assertEquals(listOf("てぃ", "ティ", "thi"), thi.candidates)

        val dhi = typeAll(JapaneseRomajiComposer(), "dhi")
        assertEquals(listOf("でぃ", "ディ", "dhi"), dhi.candidates)
    }

    @Test
    fun youonCombinations() {
        assertEquals("きゃきゅきょ", typeAll(JapaneseRomajiComposer(), "kyakyukyo").composingText)
        assertEquals("しゃしゅしょ", typeAll(JapaneseRomajiComposer(), "shashusho").composingText)
        assertEquals("ちゃちゅちょ", typeAll(JapaneseRomajiComposer(), "chachucho").composingText)
        assertEquals("じゃじゅじょ", typeAll(JapaneseRomajiComposer(), "jajujo").composingText)
    }

    @Test
    fun loanwords_fa_va_wi() {
        assertEquals("ふぁふぃふぇふぉ", typeAll(JapaneseRomajiComposer(), "fafifefo").composingText)
        val va = typeAll(JapaneseRomajiComposer(), "va")
        assertEquals("ヴぁ", va.composingText)
        assertEquals("ヴァ", va.candidates[1])
        assertEquals("うぃうぇ", typeAll(JapaneseRomajiComposer(), "wiwe").composingText)
    }

    @Test
    fun smallKana_xAndLPrefixes() {
        assertEquals("ぁぃぅぇぉ", typeAll(JapaneseRomajiComposer(), "xaxixuxexo").composingText)
        assertEquals("ぁっゃ", typeAll(JapaneseRomajiComposer(), "laltulya").composingText)
    }

    @Test
    fun sokuon_doubleConsonantsAndTch() {
        assertEquals("きって", typeAll(JapaneseRomajiComposer(), "kitte").composingText)
        assertEquals("がっこう", typeAll(JapaneseRomajiComposer(), "gakkou").composingText)
        assertEquals("まっちゃ", typeAll(JapaneseRomajiComposer(), "matcha").composingText)
    }

    @Test
    fun hatsuo_nn_apostrophe_andBeforeConsonant() {
        assertEquals("ん", typeAll(JapaneseRomajiComposer(), "nn").composingText)
        assertEquals("んあ", typeAll(JapaneseRomajiComposer(), "n'a").composingText)
        val nihongo = typeAll(JapaneseRomajiComposer(), "nihongo")
        assertEquals(listOf("にほんご", "ニホンゴ", "nihongo"), nihongo.candidates)
    }

    @Test
    fun ramen_hyphenLongVowel_vs_doubleA() {
        val hyphen = typeAll(JapaneseRomajiComposer(), "ra-men")
        assertEquals(listOf("らーめん", "ラーメン", "ra-men"), hyphen.candidates)

        val doubleA = typeAll(JapaneseRomajiComposer(), "raamen")
        assertEquals(listOf("らあめん", "ラアメン", "raamen"), doubleA.candidates)
    }

    @Test
    fun directLongVowelMark_U30FC() {
        val out = typeAll(JapaneseRomajiComposer(), "koーhiー")
        assertEquals(listOf("こーひー", "コーヒー", "koーhiー"), out.candidates)
    }

    @Test
    fun spaceCommitsTopCandidate_withoutTrailingSpace_whenComposing() {
        val c = JapaneseRomajiComposer()
        typeAll(c, "nihon")
        val out = c.onSpace()
        assertEquals("にほん", out.commitText)
        assertEquals("", out.composingText)
        assertFalse(c.hasComposing)
    }

    @Test
    fun spaceEmitsAsciiSpace_whenIdle() {
        val c = JapaneseRomajiComposer()
        val out = c.onSpace()
        assertEquals(" ", out.commitText)
    }

    @Test
    fun selectCandidate_hiraganaKatakanaRomaji() {
        val c1 = JapaneseRomajiComposer()
        typeAll(c1, "arigatou")
        assertEquals("ありがとう", c1.onSelectCandidate(0).commitText)

        val c2 = JapaneseRomajiComposer()
        typeAll(c2, "arigatou")
        assertEquals("アリガトウ", c2.onSelectCandidate(1).commitText)

        val c3 = JapaneseRomajiComposer()
        typeAll(c3, "arigatou")
        assertEquals("arigatou", c3.onSelectCandidate(2).commitText)
    }

    @Test
    fun punctuation_commaAndPeriod_flushAndCommitJapanesePunct() {
        val c = JapaneseRomajiComposer()
        typeAll(c, "nihon")
        val out = c.onChar(','.code)
        assertEquals("にほん、", out.commitText)
        assertFalse(c.hasComposing)
        assertEquals("。", c.onChar('.'.code).commitText)
    }

    @Test
    fun kanaLevelBackspace_deletesPendingThenKanaSegment() {
        val c = JapaneseRomajiComposer()
        typeAll(c, "ra-men")
        assertEquals("らーめ", c.onBackspace().composingText)
        assertEquals("らー", c.onBackspace().composingText)
        assertEquals("ら", c.onBackspace().composingText)
        assertEquals("", c.onBackspace().composingText)
        assertFalse(c.onBackspace().handled)
    }

    @Test
    fun backspaceInsidePendingRomaji() {
        val c = JapaneseRomajiComposer()
        typeAll(c, "sh")
        assertEquals("s", c.onBackspace().composingText)
        assertEquals("", c.onBackspace().composingText)
        assertFalse(c.hasComposing)
    }

    @Test
    fun backspaceOnMultiKanaSegment_mapsRemainingKanaToValidRomaji() {
        val cases = listOf(
            "kya" to listOf("き", "キ", "ki"),
            "sha" to listOf("し", "シ", "shi"),
            "thi" to listOf("て", "テ", "te"),
            "fa" to listOf("ふ", "フ", "fu"),
            "va" to listOf("ヴ", "vu"),
        )
        for ((input, expectedCandidates) in cases) {
            val c = JapaneseRomajiComposer()
            typeAll(c, input)
            val afterBs = c.onBackspace()
            assertEquals("Unexpected composing after BS on $input", expectedCandidates[0], afterBs.composingText)
            assertEquals("Unexpected candidates after BS on $input", expectedCandidates, afterBs.candidates)
        }
    }

    @Test
    fun enterCommitsComposing_elseNotHandled() {
        val c = JapaneseRomajiComposer()
        assertFalse(c.onEnter().handled)
        typeAll(c, "neko")
        val out = c.onEnter()
        assertTrue(out.handled)
        assertEquals("ねこ", out.commitText)
    }

    @Test
    fun layout_exposesFastLongVowelOnPeriodAndP_andPreservesParenOnL() {
        val rows = JapaneseRomajiLayout.buildRows(ExtLayoutRequest(ExtShiftState.OFF))
        val lKey = rows.flatten().first { it.label == "l" }
        assertEquals(")", lKey.subLabel)
        val pKey = rows.flatten().first { it.label == "p" }
        assertTrue("ー" in pKey.longPressOptions)

        val periodKey = rows.last().first { it.literal == "。" }
        assertEquals("ー", periodKey.subLabel)
        assertEquals("ー", periodKey.flickUpLiteral)
        assertEquals("-", periodKey.flickDownLiteral)
        assertTrue("ー" in periodKey.longPressOptions)
    }

    @Test
    fun composingLength_cappedAt64AndFlushesOldestPrefixWithoutLoss() {
        val c = JapaneseRomajiComposer()
        val committed = StringBuilder()
        repeat(80) {
            for (ch in "ka") {
                val out = c.onChar(ch.code)
                assertTrue(
                    "composingText exceeded 64 chars: ${out.composingText.length}",
                    out.composingText.length <= 64,
                )
                committed.append(out.commitText)
            }
        }
        committed.append(c.flush())
        assertEquals("か".repeat(80), committed.toString())
    }
}

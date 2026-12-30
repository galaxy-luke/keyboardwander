package com.keyboardwander.multilingual

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VietnameseTelexComposerTest {

    private fun compose(seq: String): String {
        val c = VietnameseTelexComposer()
        val committed = StringBuilder()
        var composing = ""
        for (ch in seq) {
            val out = c.onChar(ch.code, shifted = false)
            committed.append(out.commitText)
            composing = out.composingText
        }
        return committed.toString() + composing
    }

    @Test
    fun vowelModifiers_circumflexBreveHornStroke() {
        assertEquals("â", compose("aa"))
        assertEquals("ă", compose("aw"))
        assertEquals("ê", compose("ee"))
        assertEquals("ô", compose("oo"))
        assertEquals("ơ", compose("ow"))
        assertEquals("ư", compose("uw"))
        assertEquals("ư", compose("w"))
        assertEquals("tư", compose("tw"))
        assertEquals("đ", compose("dd"))
    }

    @Test
    fun allFiveTones_andClearZ() {
        assertEquals("á", compose("as"))
        assertEquals("à", compose("af"))
        assertEquals("ả", compose("ar"))
        assertEquals("ã", compose("ax"))
        assertEquals("ạ", compose("aj"))
        assertEquals("a", compose("asz"))
        assertEquals("a", compose("afz"))
    }

    @Test
    fun uppercasePreserved_forModifiersAndTones() {
        assertEquals("Â", compose("Aa"))
        assertEquals("Ă", compose("Aw"))
        assertEquals("Ê", compose("Ee"))
        assertEquals("Ô", compose("Oo"))
        assertEquals("Ơ", compose("Ow"))
        assertEquals("Ư", compose("Uw"))
        assertEquals("Đ", compose("Dd"))
        assertEquals("Việt", compose("Vieetj"))
        assertEquals("Đà", compose("DDaF"))
        assertEquals("ĐÀ", compose("DDAF"))
    }

    @Test
    fun commonVietnameseWords_withModifiedVowels() {
        assertEquals("tiếng", compose("tieengs"))
        assertEquals("người", compose("nguowif"))
        assertEquals("người", compose("nguwoiwf"))
        assertEquals("được", compose("dduowcj"))
        assertEquals("việt", compose("vieetj"))
        assertEquals("nước", compose("nuowcs"))
        assertEquals("cảm", compose("carm"))
        assertEquals("ơn", compose("own"))
    }

    @Test
    fun newStyleOrthography_oa_oe_uy_placesToneOnSecondVowel() {
        assertEquals("hoà", compose("hoaf"))
        assertEquals("hoá", compose("hoas"))
        assertEquals("hoè", compose("hoef"))
        assertEquals("thuỷ", compose("thuyr"))
    }

    @Test
    fun codaShiftsToneToSecondVowel() {
        assertEquals("hoàn", compose("hoanf"))
        assertEquals("toán", compose("toans"))
        assertEquals("hiểu", compose("hieeur"))
    }

    @Test
    fun quAndGiOnsetClusters_handledProperly() {
        assertEquals("quả", compose("quar"))
        assertEquals("quá", compose("quas"))
        assertEquals("già", compose("giaf"))
        assertEquals("gì", compose("gif"))
    }

    @Test
    fun escapeDoubleToneKey_pass() {
        assertEquals("pass", compose("pass"))
        assertEquals("passing", compose("passing"))
    }

    @Test
    fun escapeTripleVowel_boook_goood_freee() {
        assertEquals("book", compose("boook"))
        assertEquals("good", compose("goood"))
        assertEquals("free", compose("freee"))
    }

    @Test
    fun escapeTripleD_adddress_yieldsAddressWithoutToneLeak() {
        assertEquals("address", compose("adddress"))
    }

    @Test
    fun spaceAndPunctuation_flushWord() {
        val c = VietnameseTelexComposer()
        for (ch in "tieengs") c.onChar(ch.code)
        val out = c.onSpace()
        assertEquals("tiếng ", out.commitText)
        assertFalse(c.hasComposing)

        val c2 = VietnameseTelexComposer()
        for (ch in "hoaf") c2.onChar(ch.code)
        val pOut = c2.onChar(','.code)
        assertEquals("hoà,", pOut.commitText)
        assertFalse(c2.hasComposing)
    }

    @Test
    fun backspaceReplaysDeterministically() {
        val c = VietnameseTelexComposer()
        for (ch in "tieengs") c.onChar(ch.code)
        assertEquals("tiêng", c.onBackspace().composingText)
        assertEquals("tiên", c.onBackspace().composingText)
        assertEquals("tiê", c.onBackspace().composingText)
        assertEquals("tiê", c.onChar('n'.code).let { c.onBackspace().composingText })
    }

    @Test
    fun backspaceOnPass_revertsCleanly() {
        val c = VietnameseTelexComposer()
        for (ch in "pass") c.onChar(ch.code)
        assertEquals("pá", c.onBackspace().composingText)
        assertEquals("pa", c.onBackspace().composingText)
        assertEquals("p", c.onBackspace().composingText)
        assertEquals("", c.onBackspace().composingText)
        assertFalse(c.onBackspace().handled)
    }

    @Test
    fun enterCommitsWhenComposing_elseNotHandled() {
        val c = VietnameseTelexComposer()
        assertFalse(c.onEnter().handled)
        for (ch in "toans") c.onChar(ch.code)
        val out = c.onEnter()
        assertTrue(out.handled)
        assertEquals("toán", out.commitText)
    }

    @Test
    fun shiftedFlag_uppercasesAsciiInputAndRequestsReset() {
        val c = VietnameseTelexComposer()
        val out = c.onChar('a'.code, shifted = true)
        assertEquals("A", out.composingText)
        assertTrue(out.resetShift)
    }

    @Test
    fun layout_followsEnglishNumberRow() {
        val rowsNoNum = VietnameseTelexLayout.buildRows(ExtLayoutRequest(ExtShiftState.OFF, withNumberRow = false))
        val rowsNum = VietnameseTelexLayout.buildRows(ExtLayoutRequest(ExtShiftState.OFF, withNumberRow = true))
        assertEquals(4, rowsNoNum.size)
        assertEquals(5, rowsNum.size)
        assertEquals("越/中", rowsNoNum.last().first().label)
    }

    @Test
    fun standaloneToneKeyWithoutVowel_staysLiteral() {
        assertEquals("s", compose("s"))
        assertEquals("f", compose("f"))
        assertEquals("r", compose("r"))
    }

    @Test
    fun toneReplacement_latestToneWins() {
        assertEquals("à", compose("asf"))
        assertEquals("ạ", compose("afrxj"))
    }

    @Test
    fun codeReviewRegressions_quow_ruouw_huouw_tenw_ww() {
        assertEquals("quơ", compose("quow"))
        assertEquals("quở", compose("quowr"))
        assertEquals("rươu", compose("ruouw"))
        assertEquals("rượu", compose("ruouwj"))
        assertEquals("hươu", compose("huouw"))
        assertEquals("tenw", compose("tenw"))
        assertEquals("tiw", compose("tiw"))
        assertEquals("w", compose("ww"))
        assertEquals("ww", compose("www"))
    }

    @Test
    fun nonBmpCodePoint_flushesWithoutTruncation() {
        val c = VietnameseTelexComposer()
        c.onChar('a'.code)
        c.onChar('s'.code)
        val out = c.onChar("😀".codePointAt(0))
        assertEquals("á😀", out.commitText)
        assertFalse(c.hasComposing)
    }
}

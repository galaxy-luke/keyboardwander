package com.keyboardwander.multilingual

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VietnameseVniAndAutoRestoreTest {

    private fun compose(composer: ExtComposer, seq: String): String {
        val committed = StringBuilder()
        var composing = ""
        for (ch in seq) {
            val out = composer.onChar(ch.code, shifted = false)
            committed.append(out.commitText)
            composing = out.composingText
        }
        return committed.toString() + composing
    }

    @Test
    fun telexAutoRestore_restoresEnglishWordsAndExposesAlternateCandidate() {
        val englishWords = listOf(
            "good", "book", "free", "address", "window", "water",
            "work", "server", "text", "next", "google",
        )
        for (word in englishWords) {
            val c = VietnameseTelexComposer()
            var last = ExtComposeOutcome()
            for (ch in word) {
                last = c.onChar(ch.code)
            }
            assertEquals("Expected auto-restore for '$word'", word, last.composingText)
            assertTrue("Expected alternate candidate for '$word'", last.candidates.size == 2)
            assertEquals(word, last.candidates[0])
            assertTrue(last.candidates[1] != word)
        }
        // "error" (double 'r') and "coffee" (double 'f') escape natively so rendered == raw with empty candidates.
        for (escapedWord in listOf("error", "coffee")) {
            val escComposer = VietnameseTelexComposer()
            var escOut = ExtComposeOutcome()
            for (ch in escapedWord) escOut = escComposer.onChar(ch.code)
            assertEquals(escapedWord, escOut.composingText)
            assertTrue(escOut.candidates.isEmpty())
        }

        // Valid Vietnamese words keep Vietnamese primary and raw ASCII as candidate #2.
        val c = VietnameseTelexComposer()
        var out = ExtComposeOutcome()
        for (ch in "tieengs") out = c.onChar(ch.code)
        assertEquals("tiếng", out.composingText)
        assertEquals(listOf("tiếng", "tieengs"), out.candidates)
        assertEquals("tieengs", c.onSelectCandidate(1).commitText)
        assertFalse(c.hasComposing)
    }

    @Test
    fun vniComposer_supportsAllModifiersDoubleDigitEscapeAndEmptyBufferDigits() {
        assertEquals("á", compose(VietnameseVniComposer(), "a1"))
        assertEquals("à", compose(VietnameseVniComposer(), "a2"))
        assertEquals("ả", compose(VietnameseVniComposer(), "a3"))
        assertEquals("ã", compose(VietnameseVniComposer(), "a4"))
        assertEquals("ạ", compose(VietnameseVniComposer(), "a5"))
        assertEquals("a", compose(VietnameseVniComposer(), "a10"))
        assertEquals("â", compose(VietnameseVniComposer(), "a6"))
        assertEquals("ê", compose(VietnameseVniComposer(), "e6"))
        assertEquals("ô", compose(VietnameseVniComposer(), "o6"))
        assertEquals("ư", compose(VietnameseVniComposer(), "u7"))
        assertEquals("ơ", compose(VietnameseVniComposer(), "o7"))
        assertEquals("ươ", compose(VietnameseVniComposer(), "uo7"))
        assertEquals("ă", compose(VietnameseVniComposer(), "a8"))
        assertEquals("đ", compose(VietnameseVniComposer(), "d9"))
        assertEquals("đi", compose(VietnameseVniComposer(), "di9"))
        assertEquals("được", compose(VietnameseVniComposer(), "duoc975"))
        assertEquals("được", compose(VietnameseVniComposer(), "d9uoc75"))
        assertEquals("Việt", compose(VietnameseVniComposer(), "Vie65t"))
        assertEquals("Việt", compose(VietnameseVniComposer(), "Viet65"))
        assertEquals("người", compose(VietnameseVniComposer(), "nguoi72"))
        assertEquals("tiếng", compose(VietnameseVniComposer(), "tieng61"))
        assertEquals("a6", compose(VietnameseVniComposer(), "a66"))
        assertEquals("a1", compose(VietnameseVniComposer(), "a11"))

        val c = VietnameseVniComposer()
        val digits = StringBuilder()
        for (ch in "2026") {
            val out = c.onChar(ch.code)
            digits.append(out.commitText)
            assertEquals("", out.composingText)
        }
        assertEquals("2026", digits.toString())
        assertFalse(c.hasComposing)
    }

    @Test
    fun vniAutoRestore_restoresAlphanumericTokensAndPreservesValidVietnamese() {
        val c = VietnameseVniComposer()
        var out = ExtComposeOutcome()
        for (ch in "covid19") out = c.onChar(ch.code)
        assertEquals("covid19", out.composingText)
        assertEquals(listOf("covid19", "covíđ"), out.candidates)
        assertEquals("covid19 ", c.onSpace().commitText)
        assertFalse(c.hasComposing)

        val cPick = VietnameseVniComposer()
        for (ch in "covid19") cPick.onChar(ch.code)
        assertEquals("covíđ", cPick.onSelectCandidate(1).commitText)
        assertFalse(cPick.hasComposing)

        for (token in listOf("iphone15", "test1", "room101", "bee1")) {
            val ct = VietnameseVniComposer()
            var last = ExtComposeOutcome()
            for (ch in token) last = ct.onChar(ch.code)
            assertEquals("Expected VNI auto-restore for '$token'", token, last.composingText)
            assertEquals(2, last.candidates.size)
            assertEquals(token, last.candidates[0])
            assertTrue(last.candidates[1] != token)
        }

        // Valid Vietnamese VNI words (including double-o words) & explicit double-digit escapes remain intact.
        assertEquals("tiếng", compose(VietnameseVniComposer(), "tieng61"))
        assertEquals("được", compose(VietnameseVniComposer(), "duoc975"))
        assertEquals("moóc", compose(VietnameseVniComposer(), "mooc1"))
        assertEquals("boòng", compose(VietnameseVniComposer(), "boong2"))
        assertEquals("a", compose(VietnameseVniComposer(), "a10"))
        for (escaped in listOf("a66" to "a6", "a11" to "a1")) {
            val ce = VietnameseVniComposer()
            var last = ExtComposeOutcome()
            for (ch in escaped.first) last = ce.onChar(ch.code)
            assertEquals(escaped.second, last.composingText)
            assertTrue(last.candidates.isEmpty())
        }
    }

    @Test
    fun vniLayout_alwaysShowsCharDigitRow() {
        val rows = VietnameseVniLayout.buildRows(ExtLayoutRequest(ExtShiftState.OFF, withNumberRow = true))
        assertEquals(5, rows.size)
        assertEquals(10, rows[0].size)
        assertEquals("1", rows[0][0].label)
        assertEquals("0", rows[0][9].label)
        for (cell in rows[0]) {
            assertEquals(ExtKeyKind.CHAR, cell.kind)
        }
        assertEquals("VN/中", rows.last().first().label)
    }
}

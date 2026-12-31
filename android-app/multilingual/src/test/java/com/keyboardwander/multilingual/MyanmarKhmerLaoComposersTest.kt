package com.keyboardwander.multilingual

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MyanmarKhmerLaoComposersTest {

    private fun runSeq(composer: ExtComposer, seq: String): String {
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
    fun myanmar_visualAndLogicalReordering_preventsDottedCircles() {
        assertEquals("က\u1031", runSeq(MyanmarUnicodeComposer(), "\u1031က")) // ေ + က → ကေ
        assertEquals("က\u103C", runSeq(MyanmarUnicodeComposer(), "\u103Cက")) // ြ + က → ကြ
        assertEquals("က\u103C\u1031", runSeq(MyanmarUnicodeComposer(), "\u1031\u103Cက")) // ေ + ြ + က → ကြေ
        assertEquals("က\u103C\u1031", runSeq(MyanmarUnicodeComposer(), "က\u1031\u103C")) // က + ေ + ြ → ကြေ
        assertEquals("က\u102D\u102F", runSeq(MyanmarUnicodeComposer(), "က\u102F\u102D")) // က + ု + ိ → ကို
        assertEquals("က\u1031\u102C\u103A", runSeq(MyanmarUnicodeComposer(), "က\u1031\u102C\u103A")) // ကော်
        assertEquals("က\u1031\u102C\u1004\u103A\u1038", runSeq(MyanmarUnicodeComposer(), "က\u1031\u102Cင\u103A\u1038")) // ကောင်း
    }

    @Test
    fun myanmar_stackedViramaKinziDuplicateGuardAndBackspace() {
        assertEquals("က\u1039ခ\u1031", runSeq(MyanmarUnicodeComposer(), "\u1031က\u1039ခ")) // ေ + က + ္ + ခ → က္ခေ
        assertEquals("အင\u103A\u1039ဂ", runSeq(MyanmarUnicodeComposer(), "အင\u103A\u1039ဂ")) // Kinzi အင်္ဂ

        val c = MyanmarUnicodeComposer()
        c.onChar('က'.code)
        c.onChar('\u103C'.code)
        assertEquals("က\u103C", c.onChar('\u103C'.code).composingText) // duplicate medial ignored
        assertEquals("က", c.onBackspace().composingText)
        assertEquals("", c.onBackspace().composingText)
        assertFalse(c.hasComposing)
        assertFalse(c.onBackspace().handled)
    }

    @Test
    fun myanmar_consecutiveVisualOrderSyllablesAndClosedClusters() {
        assertEquals("မ\u1031မ\u1031", runSeq(MyanmarUnicodeComposer(), "\u1031မ\u1031မ")) // မေမေ
        assertEquals("က\u103Cက\u103C", runSeq(MyanmarUnicodeComposer(), "\u103Cက\u103Cက")) // ကြကြ
        assertEquals("က\u103C\u1031က\u103C\u1031", runSeq(MyanmarUnicodeComposer(), "\u1031\u103Cက\u1031\u103Cက")) // ကြေကြေ
        assertEquals("လက\u103Aမ\u1031", runSeq(MyanmarUnicodeComposer(), "လက\u103A\u1031မ")) // လက်မေ
        assertEquals("လ\u102Cပ\u1031\u1038", runSeq(MyanmarUnicodeComposer(), "လ\u102C\u1031ပ\u1038")) // လာပေး
        assertEquals("လက\u103Aက\u103C", runSeq(MyanmarUnicodeComposer(), "လက\u103A\u103Cက")) // လက်ကြ
        assertEquals("မ\u1031", runSeq(MyanmarUnicodeComposer(), "\u1031\u1031မ")) // duplicate pre-base ignored

        // Backspace undo after starting 2nd syllable pre-base ေ
        val c = MyanmarUnicodeComposer()
        assertEquals("မ\u1031", c.onChar('\u1031'.code).let { c.onChar('မ'.code).composingText })
        val startSecond = c.onChar('\u1031'.code)
        assertEquals("မ\u1031", startSecond.commitText)
        assertEquals("\u1031", startSecond.composingText)
        assertEquals("", c.onBackspace().composingText)
        assertFalse(c.hasComposing)
    }

    @Test
    fun khmer_canonicalClusterOrderingDuplicateGuardAndBackspace() {
        assertEquals("ក\u17C9\u17B7", runSeq(KhmerNidaComposer(), "ក\u17B7\u17C9")) // ក + ិ + ៉ → ក៉ិ
        assertEquals("ក\u17B6\u17C6", runSeq(KhmerNidaComposer(), "ក\u17C6\u17B6")) // ក + ំ + ា → កាំ
        assertEquals("ក\u17D2រ\u17B6", runSeq(KhmerNidaComposer(), "ក\u17B6\u17D2រ")) // ក + ា + ្ + រ → ក្រា

        val c = KhmerNidaComposer()
        c.onChar('ក'.code)
        c.onChar('\u17D2'.code)
        assertEquals("ក\u17D2", c.onChar('\u17D2'.code).composingText) // duplicate Coeng ignored
        c.onChar('រ'.code)
        c.onChar('\u17B7'.code)
        assertEquals("ក្រ\u17B8", c.onChar('\u17B8'.code).composingText) // vowel replaced
        assertEquals("ក្រ\u17B7", c.onBackspace().composingText)
        assertEquals("ក្រ", c.onBackspace().composingText)
        assertEquals("ក\u17D2", c.onBackspace().composingText)
        assertEquals("ក", c.onBackspace().composingText)
        assertEquals("", c.onBackspace().composingText)
        assertFalse(c.onBackspace().handled)
    }

    @Test
    fun lao_preBaseUntouchedToneReorderingAndBackspace() {
        assertEquals("\u0EC0ກ", runSeq(LaoStandardComposer(), "\u0EC0ກ")) // ເ + ກ stays visual order
        assertEquals("ກ\u0EB4\u0EC9", runSeq(LaoStandardComposer(), "ກ\u0EC9\u0EB4")) // ກ + ້ + ິ → ກິ້
        assertEquals("ຫ\u0EBC\u0EB4\u0EC9", runSeq(LaoStandardComposer(), "ຫ\u0EC9\u0EBC\u0EB4")) // ຫ + ້ + ຼ + ິ → ຫຼິ້
        assertEquals("ກ\u0ECD\u0EC8", runSeq(LaoStandardComposer(), "ກ\u0ECD\u0EC8")) // ກ + ໍ + ່ → ກໍ່
        assertEquals("ກ\u0ECD\u0EC8", runSeq(LaoStandardComposer(), "ກ\u0EC8\u0ECD")) // ກ + ່ + ໍ → ກໍ່
        assertEquals("ກ\u0EC9\u0EB3", runSeq(LaoStandardComposer(), "ກ\u0EB3\u0EC9")) // ກ + ຳ + ້ → ກ້ຳ

        val c = LaoStandardComposer()
        c.onChar('ກ'.code)
        c.onChar('\u0EC8'.code)
        assertEquals("ກ\u0EC9", c.onChar('\u0EC9'.code).composingText) // tone replaced
        assertEquals("ກ\u0EB4\u0EC9", c.onChar('\u0EB4'.code).composingText)
        assertEquals("ກ\u0EC9", c.onBackspace().composingText)
        assertEquals("ກ\u0EC8", c.onBackspace().composingText)
        assertEquals("ກ", c.onBackspace().composingText)
        assertEquals("", c.onBackspace().composingText)
        assertTrue(c.onSpace().commitText == " ")
    }

    @Test
    fun khmerAndMyanmar_clearDanglingCoengOrViramaWhenMarkArrives() {
        val km = KhmerNidaComposer()
        km.onChar('ក'.code)
        km.onChar('\u17D2'.code)
        assertEquals("ក\u17B6", km.onChar('\u17B6'.code).composingText)
        assertEquals("ក\u17D2", km.onBackspace().composingText)
        assertEquals("ក\u17B6", runSeq(KhmerNidaComposer(), "ក\u17B6\u17D2\u17B6"))

        val my = MyanmarUnicodeComposer()
        my.onChar('က'.code)
        my.onChar('\u1039'.code)
        assertEquals("က\u102C", my.onChar('\u102C'.code).composingText)
        assertEquals("က\u1039", my.onBackspace().composingText)
        assertEquals("က\u1031", runSeq(MyanmarUnicodeComposer(), "က\u1039\u1031"))
    }
}

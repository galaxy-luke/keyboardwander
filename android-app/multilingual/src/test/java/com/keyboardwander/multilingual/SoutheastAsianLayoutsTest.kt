package com.keyboardwander.multilingual

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SoutheastAsianLayoutsTest {

    private fun collectCharLabels(
        factory: (ExtLayoutRequest) -> List<List<ExtKeyCell>>,
    ): Set<String> {
        val out = LinkedHashSet<String>()
        for (state in listOf(ExtShiftState.OFF, ExtShiftState.SINGLE)) {
            val rows = factory(ExtLayoutRequest(state, withNumberRow = true))
            assertEquals(5, rows.size)
            for (row in rows) {
                for (cell in row) {
                    if (cell.kind == ExtKeyKind.CHAR) {
                        assertTrue("Blank label in layout", cell.label.isNotEmpty())
                        assertEquals("Expected single code point for '${cell.label}'", 1, cell.label.codePointCount(0, cell.label.length))
                        assertEquals(cell.label.codePointAt(0), cell.code)
                        out.add(cell.label)
                    } else if (cell.kind != ExtKeyKind.GLOBE) {
                        assertTrue("Blank non-globe label", cell.label.isNotEmpty())
                    }
                }
            }
        }
        return out
    }

    @Test
    fun indonesianMalayLayout_supportsAccentsAndNumberRow() {
        val offNoNum = IndonesianMalayLayout.buildRows(ExtLayoutRequest(ExtShiftState.OFF, withNumberRow = false))
        assertEquals(4, offNoNum.size)
        val eLower = offNoNum.flatten().first { it.label == "e" }
        assertTrue("é" in eLower.longPressOptions && "è" in eLower.longPressOptions)

        val upperWithNum = IndonesianMalayLayout.buildRows(ExtLayoutRequest(ExtShiftState.SINGLE, withNumberRow = true))
        assertEquals(5, upperWithNum.size)
        val eUpper = upperWithNum.flatten().first { it.label == "E" }
        assertTrue("É" in eUpper.longPressOptions && "È" in eUpper.longPressOptions)
    }

    @Test
    fun filipinoLayout_exposesEnyeAndVowelAccents() {
        val lower = FilipinoLayout.buildRows(ExtLayoutRequest(ExtShiftState.OFF, withNumberRow = true))
        assertEquals(5, lower.size)
        val nKey = lower.flatten().first { it.label == "n" }
        assertEquals("ñ", nKey.subLabel)
        assertEquals("ñ", nKey.flickUpLiteral)
        assertEquals("ñ", nKey.longPressFallback)
        assertTrue("ñ" in nKey.longPressOptions)
        for (v in listOf("a", "e", "i", "o", "u")) {
            val k = lower.flatten().first { it.label == v }
            assertTrue("Expected accent longPressOptions for $v", k.longPressOptions.size >= 4)
        }

        val upper = FilipinoLayout.buildRows(ExtLayoutRequest(ExtShiftState.SINGLE, withNumberRow = false))
        assertEquals(4, upper.size)
        val nUpper = upper.flatten().first { it.label == "N" }
        assertEquals("Ñ", nUpper.subLabel)
        assertTrue("Ñ" in nUpper.longPressOptions)
    }

    @Test
    fun myanmarUnicodeLayout_coversAllStandardCodePointsWithoutZawgyi() {
        val chars = collectCharLabels(MyanmarUnicodeLayout::buildRows)
        // All 34 standard Myanmar letters U+1000..U+1021
        for (cp in 0x1000..0x1021) {
            val s = String(Character.toChars(cp))
            assertTrue("Missing Myanmar letter U+${cp.toString(16)} ($s)", s in chars)
        }
        // All 4 medials U+103B..U+103E
        for (cp in 0x103B..0x103E) {
            assertTrue("Missing Myanmar medial U+${cp.toString(16)}", String(Character.toChars(cp)) in chars)
        }
        // Core vowels, Asat, Virama, tone marks
        for (cp in listOf(0x102B, 0x102C, 0x102D, 0x102E, 0x102F, 0x1030, 0x1031, 0x1032, 0x1036, 0x1037, 0x1038, 0x1039, 0x103A)) {
            assertTrue("Missing Myanmar vowel/mark U+${cp.toString(16)}", String(Character.toChars(cp)) in chars)
        }
        // Digits U+1040..U+1049
        for (cp in 0x1040..0x1049) {
            assertTrue("Missing Myanmar digit U+${cp.toString(16)}", String(Character.toChars(cp)) in chars)
        }
        // Zero Zawgyi private-use or misused code points
        for (s in chars) {
            val cp = s.codePointAt(0)
            assertFalse("Forbidden PUA/Zawgyi code point U+${cp.toString(16)}", cp in 0xE000..0xF8FF)
            assertFalse("Forbidden Zawgyi-repurposed code point U+${cp.toString(16)}", cp in 0x105A..0x109F)
        }
        val bottom = MyanmarUnicodeLayout.buildRows(ExtLayoutRequest(ExtShiftState.OFF, withNumberRow = true)).last()
        assertTrue(bottom.any { it.literal == "\u104A" })
        assertTrue(bottom.any { it.literal == "\u104B" })
    }

    @Test
    fun khmerNidaLayout_coversAllConsonantsVowelsCoengDigitsAndPunctuation() {
        val chars = collectCharLabels(KhmerNidaLayout::buildRows)
        // All 33 modern consonants: U+1780..U+179C and U+179F..U+17A2
        for (cp in (0x1780..0x179C).toList() + (0x179F..0x17A2).toList()) {
            val s = String(Character.toChars(cp))
            assertTrue("Missing Khmer consonant U+${cp.toString(16)} ($s)", s in chars)
        }
        // All 16 dependent vowels: U+17B6..U+17C5
        for (cp in 0x17B6..0x17C5) {
            assertTrue("Missing Khmer vowel U+${cp.toString(16)}", String(Character.toChars(cp)) in chars)
        }
        // Coeng U+17D2 + digits U+17E0..U+17E9
        assertTrue("\u17D2" in chars)
        for (cp in 0x17E0..0x17E9) {
            assertTrue("Missing Khmer digit U+${cp.toString(16)}", String(Character.toChars(cp)) in chars)
        }
        val bottom = KhmerNidaLayout.buildRows(ExtLayoutRequest(ExtShiftState.OFF, withNumberRow = true)).last()
        assertTrue(bottom.any { it.literal == "។" })
        assertTrue(bottom.any { it.literal == "៕" })
    }

    @Test
    fun laoStandardLayout_coversAllConsonantsDigraphsTonesAndDigits() {
        val chars = collectCharLabels(LaoStandardLayout::buildRows)
        val consonants = listOf(
            "ກ", "ຂ", "ຄ", "ງ", "ຈ", "ຊ", "ຍ", "ດ", "ຕ", "ຖ", "ທ", "ນ", "ບ", "ປ",
            "ຜ", "ຝ", "ພ", "ຟ", "ມ", "ຢ", "ຣ", "ລ", "ວ", "ສ", "ຫ", "ອ", "ຮ",
        )
        for (c in consonants) {
            assertTrue("Missing Lao consonant $c", c in chars)
        }
        assertTrue("Missing Lao digraph ໜ", "ໜ" in chars)
        assertTrue("Missing Lao digraph ໝ", "ໝ" in chars)
        // All 4 tone marks U+0EC8..U+0ECB
        for (cp in 0x0EC8..0x0ECB) {
            assertTrue("Missing Lao tone U+${cp.toString(16)}", String(Character.toChars(cp)) in chars)
        }
        // Core vowels
        for (v in listOf("ະ", "ັ", "າ", "ຳ", "ິ", "ີ", "ຶ", "ື", "ຸ", "ູ", "ເ", "ແ", "ໂ", "ໃ", "ໄ", "ົ", "ຽ", "ໍ")) {
            assertTrue("Missing Lao vowel $v", v in chars)
        }
        // Digits U+0ED0..U+0ED9
        for (cp in 0x0ED0..0x0ED9) {
            assertTrue("Missing Lao digit U+${cp.toString(16)}", String(Character.toChars(cp)) in chars)
        }
    }

    @Test
    fun coordinator_directAndSmartClusterModesResetShiftProperly() {
        val directSamples = listOf(
            ExtLanguageId.ID_MS to "E",
            ExtLanguageId.TL_PH to "Ñ",
        )
        val coord = ExtInputCoordinator()
        for ((id, sample) in directSamples) {
            assertEquals("", coord.selectLanguage(id))
            val out = coord.onChar(sample.codePointAt(0), shifted = true)
            assertEquals(sample, out.commitText)
            assertTrue(out.handled)
            assertTrue(out.resetShift)
            assertFalse(coord.onBackspace().handled)
            assertFalse(coord.hasComposing)
        }

        val composingSamples = listOf(
            ExtLanguageId.MY_MM to "က",
            ExtLanguageId.KM_KH to "ក",
            ExtLanguageId.LO_LA to "ກ",
        )
        for ((id, sample) in composingSamples) {
            assertEquals("", coord.selectLanguage(id))
            val out = coord.onChar(sample.codePointAt(0), shifted = true)
            assertEquals("", out.commitText)
            assertEquals(sample, out.composingText)
            assertTrue(out.handled)
            assertTrue(out.resetShift)
            assertTrue(coord.hasComposing)
            val flushed = coord.onEnter()
            assertEquals(sample, flushed.commitText)
            assertFalse(coord.hasComposing)
            coord.onChar(sample.codePointAt(0))
            assertTrue(coord.onBackspace().handled)
            assertFalse(coord.hasComposing)
        }
    }
}

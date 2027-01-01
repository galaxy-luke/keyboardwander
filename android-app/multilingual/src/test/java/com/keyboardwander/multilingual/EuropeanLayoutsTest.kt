package com.keyboardwander.multilingual

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EuropeanLayoutsTest {

    private fun labelsOf(rows: List<List<ExtKeyCell>>): Set<String> =
        rows.flatten().filter { it.kind == ExtKeyKind.CHAR }.map { it.label }.toSet()

    @Test
    fun spanishQwerty_exposesEnyeAndInvertedPunctuation() {
        val off = EuropeanLayouts.buildSpanishRows(ExtLayoutRequest(ExtShiftState.OFF))
        assertEquals(4, off.size)
        assertTrue("ñ" in labelsOf(off))
        val period = off.last().first { it.literal == "." }
        assertTrue("¿" in period.longPressOptions && "¡" in period.longPressOptions)
        assertEquals("¿", period.subLabel)
        assertEquals("¿", period.flickDownLiteral)
        val aKey = off.flatten().first { it.label == "a" }
        assertEquals("á", aKey.subLabel)
        assertEquals("á", aKey.flickUpLiteral)
        assertEquals("á", aKey.flickDownLiteral)
        val upper = EuropeanLayouts.buildSpanishRows(ExtLayoutRequest(ExtShiftState.SINGLE, withNumberRow = true))
        assertEquals(5, upper.size)
        assertTrue("Ñ" in labelsOf(upper))
        assertEquals("Á", upper[1][0].subLabel.let { upper.flatten().first { k -> k.label == "A" }.subLabel })
    }

    @Test
    fun frenchAzerty_usesAzertyOrderAndAccents() {
        val off = EuropeanLayouts.buildFrenchRows(ExtLayoutRequest(ExtShiftState.OFF))
        assertEquals("a", off[0][0].label)
        assertEquals("z", off[0][1].label)
        assertEquals("q", off[1][0].label)
        assertEquals("m", off[1][9].label)
        assertEquals("w", off[2][1].label)
        assertEquals("ç", off.flatten().first { it.label == "c" }.subLabel)
        val eKey = off.flatten().first { it.label == "e" }
        assertEquals("é", eKey.subLabel)
        assertTrue("è" in eKey.longPressOptions && "ê" in eKey.longPressOptions)
        assertTrue("3" in eKey.longPressOptions)

        val withNum = EuropeanLayouts.buildFrenchRows(ExtLayoutRequest(ExtShiftState.OFF, withNumberRow = true))
        val eKeyNum = withNum.flatten().first { it.label == "e" }
        assertTrue("~" in eKeyNum.longPressOptions)
    }

    @Test
    fun germanQwertz_swapsZYAndExposesUmlautsAndEszett() {
        val off = EuropeanLayouts.buildGermanRows(ExtLayoutRequest(ExtShiftState.OFF))
        assertEquals("z", off[0][5].label)
        assertEquals("y", off[2][1].label)
        assertEquals("ä", off.flatten().first { it.label == "a" }.subLabel)
        assertEquals("ö", off.flatten().first { it.label == "o" }.subLabel)
        assertEquals("ü", off.flatten().first { it.label == "u" }.subLabel)
        assertEquals("ß", off.flatten().first { it.label == "s" }.subLabel)

        val upper = EuropeanLayouts.buildGermanRows(ExtLayoutRequest(ExtShiftState.SINGLE))
        assertEquals("ẞ", upper.flatten().first { it.label == "S" }.subLabel)
    }

    @Test
    fun portugueseAndItalian_exposeNativeDiacritics() {
        val pt = EuropeanLayouts.buildPortugueseRows(ExtLayoutRequest(ExtShiftState.OFF))
        assertEquals("ç", pt.flatten().first { it.label == "c" }.subLabel)
        assertTrue("ã" in pt.flatten().first { it.label == "a" }.longPressOptions)
        assertTrue("õ" in pt.flatten().first { it.label == "o" }.longPressOptions)

        val itRows = EuropeanLayouts.buildItalianRows(ExtLayoutRequest(ExtShiftState.OFF))
        for ((base, acc) in listOf("a" to "à", "e" to "è", "i" to "ì", "o" to "ò", "u" to "ù")) {
            assertEquals(acc, itRows.flatten().first { k -> k.label == base }.subLabel)
        }
    }

    @Test
    fun russianYcuken_coversAll33CyrillicLettersLowerAndUpper() {
        val lower = EuropeanLayouts.buildRussianRows(ExtLayoutRequest(ExtShiftState.OFF))
        assertEquals("й", lower[0][0].label)
        assertEquals("ц", lower[0][1].label)
        assertEquals("у", lower[0][2].label)
        assertEquals("к", lower[0][3].label)
        assertEquals("е", lower[0][4].label)
        assertEquals("н", lower[0][5].label)
        assertEquals("ё", lower.flatten().first { it.label == "е" }.subLabel)
        assertEquals("ъ", lower.flatten().first { it.label == "ь" }.subLabel)

        val lowerAll = labelsOf(lower) + setOf("ё", "ъ")
        val alphabet = "абвгдеёжзийклмнопрстуфхцчшщъыьэюя"
        assertEquals(33, alphabet.length)
        for (ch in alphabet) {
            assertTrue("Missing Cyrillic letter $ch", ch.toString() in lowerAll)
        }

        val upper = EuropeanLayouts.buildRussianRows(ExtLayoutRequest(ExtShiftState.SINGLE))
        val upperAll = labelsOf(upper) + setOf("Ё", "Ъ")
        for (ch in alphabet.uppercase()) {
            assertTrue("Missing uppercase Cyrillic letter $ch", ch.toString() in upperAll)
        }
    }

    @Test
    fun coordinator_europeanLayoutsAreZeroComposerDirectCommit() {
        val coord = ExtInputCoordinator()
        for ((id, sample) in listOf(
            ExtLanguageId.ES_ES to "Ñ",
            ExtLanguageId.FR_FR to "É",
            ExtLanguageId.DE_DE to "Ä",
            ExtLanguageId.PT_BR to "Ç",
            ExtLanguageId.IT_IT to "À",
            ExtLanguageId.RU_RU to "Я",
        )) {
            assertEquals("", coord.selectLanguage(id))
            val out = coord.onChar(sample.codePointAt(0), shifted = true)
            assertEquals(sample, out.commitText)
            assertTrue(out.handled)
            assertTrue(out.resetShift)
            assertFalse(coord.hasComposing)
            assertFalse(coord.onBackspace().handled)
        }
    }
}

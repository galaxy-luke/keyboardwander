package com.keyboardwander.multilingual

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThaiKedmaneeLayoutTest {

    @Test
    fun unshiftedLayout_hasFiveRowsAndForcesNumberRowOff() {
        val rows = ThaiKedmaneeLayout.buildRows(
            ExtLayoutRequest(
                shiftState = ExtShiftState.OFF,
                withNumberRow = true, // MUST be ignored
                showGlobeKey = false,
                enterLabel = "↵",
                enterSubLabel = "",
            ),
        )
        assertEquals(5, rows.size)
        assertEquals(ThaiKedmaneeLayout.ROW1_UNSHIFTED, rows[0].map { it.label })
        assertEquals(ThaiKedmaneeLayout.ROW2_UNSHIFTED, rows[1].map { it.label })
        assertEquals(ThaiKedmaneeLayout.ROW3_UNSHIFTED, rows[2].map { it.label })
        assertEquals(12, rows[3].size) // [⇧] + 10 keys + [⌫]
        assertEquals("泰/中", rows[4].first().label)
    }

    @Test
    fun shiftedLayout_matchesKedmaneeShiftedLayerAndThaiDigits() {
        val rows = ThaiKedmaneeLayout.buildRows(
            ExtLayoutRequest(
                shiftState = ExtShiftState.SINGLE,
                withNumberRow = false,
                showGlobeKey = true,
                enterLabel = "↵",
                enterSubLabel = "",
            ),
        )
        assertEquals(5, rows.size)
        assertEquals(ThaiKedmaneeLayout.ROW1_SHIFTED, rows[0].map { it.label })
        assertEquals(ThaiKedmaneeLayout.ROW2_SHIFTED, rows[1].map { it.label })
        assertEquals(ThaiKedmaneeLayout.ROW3_SHIFTED, rows[2].map { it.label })
        val allLabels = rows.flatten().map { it.label }.toSet()
        for (digit in listOf("๐", "๑", "๒", "๓", "๔", "๕", "๖", "๗", "๘", "๙")) {
            assertTrue("Missing Thai digit $digit", digit in allLabels)
        }
        assertTrue(rows.last().any { it.kind == ExtKeyKind.GLOBE })
    }

    @Test
    fun noEmptyLabels_onNonGlobeKeys() {
        for (shift in listOf(ExtShiftState.OFF, ExtShiftState.SINGLE)) {
            val rows = ThaiKedmaneeLayout.buildRows(ExtLayoutRequest(shift))
            for (cell in rows.flatten()) {
                assertTrue("Empty label in $cell", cell.label.isNotEmpty())
            }
        }
    }

    @Test
    fun rareConsonants_khoKhuatAndKhoKhon_presentInLongPress() {
        val rows = ThaiKedmaneeLayout.buildRows(ExtLayoutRequest(ExtShiftState.OFF))
        val khoKhai = rows[0].first { it.label == "ข" }
        val khoKhwai = rows[0].first { it.label == "ค" }
        assertTrue("ฃ" in khoKhai.longPressOptions)
        assertTrue("ฅ" in khoKhwai.longPressOptions)
    }

    @Test
    fun allFourThaiToneMarks_areReachable() {
        val unshifted = ThaiKedmaneeLayout.buildRows(ExtLayoutRequest(ExtShiftState.OFF)).flatten().map { it.label }
        val shifted = ThaiKedmaneeLayout.buildRows(ExtLayoutRequest(ExtShiftState.SINGLE)).flatten().map { it.label }
        val combined = (unshifted + shifted).toSet()
        for (tone in listOf("่", "้", "๊", "๋")) {
            assertTrue("Missing Thai tone mark $tone", tone in combined)
        }
    }

    @Test
    fun coordinator_thaiDirectOutput_andBackspaceNotHandled() {
        val coord = ExtInputCoordinator()
        coord.selectLanguage(ExtLanguageId.TH_KEDMANEE)
        assertFalse(coord.effectiveHasNumberRow(numberRowEnglish = true))
        val out = coord.onChar("ก".codePointAt(0))
        assertEquals("ก", out.commitText)
        assertFalse(coord.hasComposing)
        assertFalse(coord.onBackspace().handled)
    }

    @Test
    fun coordinator_thaiSpaceEmitsAsciiSpace() {
        val coord = ExtInputCoordinator()
        coord.selectLanguage(ExtLanguageId.TH_KEDMANEE)
        val out = coord.onSpace()
        assertEquals(" ", out.commitText)
    }

    @Test
    fun subLabelsMirrorOppositeShiftLayer() {
        val unshifted = ThaiKedmaneeLayout.buildRows(ExtLayoutRequest(ExtShiftState.OFF))
        assertEquals(ThaiKedmaneeLayout.ROW1_SHIFTED, unshifted[0].map { it.subLabel })
        val shifted = ThaiKedmaneeLayout.buildRows(ExtLayoutRequest(ExtShiftState.SINGLE))
        assertEquals(ThaiKedmaneeLayout.ROW1_UNSHIFTED, shifted[0].map { it.subLabel })
    }

    @Test
    fun thaiKeysUseCharKind_andResetSingleShift() {
        val rows = ThaiKedmaneeLayout.buildRows(ExtLayoutRequest(ExtShiftState.SINGLE))
        assertEquals(ExtKeyKind.CHAR, rows[0][0].kind)
        val coord = ExtInputCoordinator()
        coord.selectLanguage(ExtLanguageId.TH_KEDMANEE)
        val out = coord.onChar("ฆ".codePointAt(0), shifted = true)
        assertEquals("ฆ", out.commitText)
        assertTrue(out.resetShift)
    }
}

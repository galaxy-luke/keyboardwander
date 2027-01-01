package com.keyboardwander.ime

import org.junit.Assert.assertFalse
import org.junit.Test

class CrossFlickLayoutAuditTest {
    @Test
    fun allKeyboardModes_neverPlaceQuickFlick123InLeftmostColumn() {
        for (mode in KeyboardMode.values()) {
            for (showGlobe in listOf(false, true)) {
                for (withNumRow in listOf(false, true)) {
                    for (hideZhPeriod in listOf(false, true)) {
                        val rows = LayoutSpec.buildRows(
                            mode = mode,
                            shiftState = ShiftState.OFF,
                            enterLabel = "↵",
                            enterSubLabel = "",
                            showGlobeKey = showGlobe,
                            numberRowZhuyin = withNumRow,
                            numberRowEnglish = withNumRow,
                            hideZhuyinPeriodKey = hideZhPeriod,
                        )
                        for ((rowIdx, row) in rows.withIndex()) {
                            assertFalse(
                                "Mode $mode row $rowIdx places QUICK_FLICK_123 at column 0 (showGlobe=$showGlobe, withNumRow=$withNumRow, hideZhPeriod=$hideZhPeriod)",
                                row.firstOrNull()?.action == KeyAction.QUICK_FLICK_123,
                            )
                        }
                    }
                }
            }
        }
    }
}

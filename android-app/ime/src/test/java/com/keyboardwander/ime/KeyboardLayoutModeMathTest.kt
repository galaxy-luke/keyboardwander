package com.keyboardwander.ime

import com.keyboardwander.ipc.KeyboardWanderPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardLayoutModeMathTest {

    @Test
    fun resolveEffectiveMode_prioritizesFullScreenHandwritingThenFloatingThenOneHanded() {
        assertEquals(
            KeyboardLayoutModeMath.EffectiveLayoutMode.NORMAL,
            KeyboardLayoutModeMath.resolveEffectiveMode(
                oneHandedMode = KeyboardWanderPrefs.ONE_HANDED_OFF,
                floatingModeEnabled = false,
                fullScreenHandwritingActive = false,
            ),
        )
        assertEquals(
            KeyboardLayoutModeMath.EffectiveLayoutMode.ONE_HANDED_LEFT,
            KeyboardLayoutModeMath.resolveEffectiveMode(
                oneHandedMode = KeyboardWanderPrefs.ONE_HANDED_LEFT,
                floatingModeEnabled = false,
                fullScreenHandwritingActive = false,
            ),
        )
        assertEquals(
            KeyboardLayoutModeMath.EffectiveLayoutMode.ONE_HANDED_RIGHT,
            KeyboardLayoutModeMath.resolveEffectiveMode(
                oneHandedMode = KeyboardWanderPrefs.ONE_HANDED_RIGHT,
                floatingModeEnabled = false,
                fullScreenHandwritingActive = false,
            ),
        )
        assertEquals(
            KeyboardLayoutModeMath.EffectiveLayoutMode.FLOATING,
            KeyboardLayoutModeMath.resolveEffectiveMode(
                oneHandedMode = KeyboardWanderPrefs.ONE_HANDED_LEFT,
                floatingModeEnabled = true,
                fullScreenHandwritingActive = false,
            ),
        )
        assertEquals(
            KeyboardLayoutModeMath.EffectiveLayoutMode.NORMAL,
            KeyboardLayoutModeMath.resolveEffectiveMode(
                oneHandedMode = KeyboardWanderPrefs.ONE_HANDED_RIGHT,
                floatingModeEnabled = true,
                fullScreenHandwritingActive = true,
            ),
        )
    }

    @Test
    fun computeOneHandedGeometry_reservesSideRailAndClampsBounds() {
        val g = KeyboardLayoutModeMath.computeOneHandedGeometry(
            availableWidthPx = 1080,
            widthPercent = 80,
            minCardWidthPx = 740,
            minRailWidthPx = 144,
        )
        assertEquals(864, g.cardWidthPx)
        assertEquals(216, g.railWidthPx)
        assertTrue(g.showRail)

        val clampedHigh = KeyboardLayoutModeMath.computeOneHandedGeometry(
            availableWidthPx = 1080,
            widthPercent = 99,
            minCardWidthPx = 740,
            minRailWidthPx = 144,
        )
        assertEquals(936, clampedHigh.cardWidthPx)
        assertEquals(144, clampedHigh.railWidthPx)
        assertTrue(clampedHigh.showRail)

        val tiny = KeyboardLayoutModeMath.computeOneHandedGeometry(
            availableWidthPx = 400,
            widthPercent = 80,
            minCardWidthPx = 380,
            minRailWidthPx = 100,
        )
        assertEquals(380, tiny.cardWidthPx)
        assertEquals(20, tiny.railWidthPx)
        assertFalse(tiny.showRail)
    }

    @Test
    fun computeFloatingPlacement_clampsSafelyInsideCutoutsAndStatusNavBars() {
        val w = KeyboardLayoutModeMath.computeFloatingWidthPx(
            availableWidthPx = 1080,
            widthPercent = 78,
            minCardWidthPx = 720,
        )
        assertEquals(842, w)

        val centered = KeyboardLayoutModeMath.computeFloatingPlacement(
            windowWidthPx = 1080,
            windowHeightPx = 2400,
            safeLeftPx = 0,
            safeTopPx = 100,
            safeRightPx = 0,
            safeBottomPx = 120,
            cardWidthPx = w,
            cardHeightPx = 900,
            offsetXPx = 0,
            offsetYPx = 36,
        )
        assertEquals(119, centered.leftPx)
        assertEquals(2400 - 120 - 900 - 36, centered.topPx)
        assertEquals(0, centered.clampedOffsetXPx)
        assertEquals(36, centered.clampedOffsetYPx)

        // Drag far beyond top-left corner -> safely clamped!
        val clampedTL = KeyboardLayoutModeMath.computeFloatingPlacement(
            windowWidthPx = 1080,
            windowHeightPx = 2400,
            safeLeftPx = 24,
            safeTopPx = 100,
            safeRightPx = 24,
            safeBottomPx = 120,
            cardWidthPx = 800,
            cardHeightPx = 900,
            offsetXPx = -999,
            offsetYPx = 9999,
        )
        assertEquals(24, clampedTL.leftPx)
        assertEquals(100, clampedTL.topPx)
        assertEquals(-116, clampedTL.clampedOffsetXPx)
        assertEquals(1280, clampedTL.clampedOffsetYPx)

        // Drag far beyond bottom-right corner -> safely clamped!
        val clampedBR = KeyboardLayoutModeMath.computeFloatingPlacement(
            windowWidthPx = 1080,
            windowHeightPx = 2400,
            safeLeftPx = 24,
            safeTopPx = 100,
            safeRightPx = 24,
            safeBottomPx = 120,
            cardWidthPx = 800,
            cardHeightPx = 900,
            offsetXPx = 999,
            offsetYPx = -500,
        )
        assertEquals(256, clampedBR.leftPx)
        assertEquals(1380, clampedBR.topPx)
        assertEquals(116, clampedBR.clampedOffsetXPx)
        assertEquals(0, clampedBR.clampedOffsetYPx)
    }

    @Test
    fun resolveResizeTarget_andLimitState_andIsolatedActiveHeight() {
        assertEquals(
            KeyboardLayoutModeMath.ResizeTarget.NORMAL,
            KeyboardLayoutModeMath.resolveResizeTarget(KeyboardLayoutModeMath.EffectiveLayoutMode.NORMAL),
        )
        assertEquals(
            KeyboardLayoutModeMath.ResizeTarget.ONE_HANDED,
            KeyboardLayoutModeMath.resolveResizeTarget(KeyboardLayoutModeMath.EffectiveLayoutMode.ONE_HANDED_LEFT),
        )
        assertEquals(
            KeyboardLayoutModeMath.ResizeTarget.ONE_HANDED,
            KeyboardLayoutModeMath.resolveResizeTarget(KeyboardLayoutModeMath.EffectiveLayoutMode.ONE_HANDED_RIGHT),
        )
        assertEquals(
            KeyboardLayoutModeMath.ResizeTarget.FLOATING,
            KeyboardLayoutModeMath.resolveResizeTarget(KeyboardLayoutModeMath.EffectiveLayoutMode.FLOATING),
        )

        val midOh = KeyboardLayoutModeMath.computeResizeLimitState(isOneHanded = true, widthPercent = 80, heightPercent = 100)
        assertFalse(midOh.anyAtLimit)
        assertEquals(null, midOh.limitHintLabel())

        val maxOh = KeyboardLayoutModeMath.computeResizeLimitState(isOneHanded = true, widthPercent = 88, heightPercent = 100)
        assertTrue(maxOh.widthAtMax)
        assertTrue(maxOh.widthAtLimit)
        assertFalse(maxOh.heightAtLimit)
        assertTrue(maxOh.limitHintLabel()!!.contains("寬度已達上限"))

        val minMaxFloat = KeyboardLayoutModeMath.computeResizeLimitState(isOneHanded = false, widthPercent = 62, heightPercent = 140)
        assertTrue(minMaxFloat.widthAtMin)
        assertTrue(minMaxFloat.heightAtMax)
        assertTrue(minMaxFloat.anyAtLimit)
        assertTrue(minMaxFloat.limitHintLabel()!!.contains("寬度已達下限"))
        assertTrue(minMaxFloat.limitHintLabel()!!.contains("高度已達上限"))

        // Three modes MUST keep independent height percentages!
        val isolated = KeyboardWanderPrefs(
            heightPercent = 100,
            oneHandedHeightPercent = 120,
            floatingHeightPercent = 85,
            oneHandedMode = KeyboardWanderPrefs.ONE_HANDED_OFF,
            floatingModeEnabled = false,
        )
        assertEquals(100, isolated.activeHeightPercent())
        assertEquals(120, isolated.copy(oneHandedMode = KeyboardWanderPrefs.ONE_HANDED_RIGHT).activeHeightPercent())
        assertEquals(85, isolated.copy(oneHandedMode = KeyboardWanderPrefs.ONE_HANDED_RIGHT, floatingModeEnabled = true).activeHeightPercent())
    }

    @Test
    fun localizedLimitHintAndFinancialArmorCategory_switchUnderEnglish() {
        try {
            com.keyboardwander.ipc.AppI18n.installForTest(
                slug = "en",
                entries = mapOf(
                    "mode.resize.width_max" to "Max width reached",
                    "mode.resize.height_min" to "Min height reached",
                    "armor.cat.bank" to "Banking",
                    "armor.cat.password" to "Password Manager",
                ),
            )
            val lim = KeyboardLayoutModeMath.computeResizeLimitState(
                isOneHanded = true,
                widthPercent = 88,
                heightPercent = 75,
            )
            assertEquals("Max width reached · Min height reached", lim.limitHintLabel())
            assertEquals("Banking", FinancialArmorRegistry.localizedCategory("金融銀行"))
            assertEquals("Password Manager", FinancialArmorRegistry.localizedCategory("密碼管家"))
        } finally {
            com.keyboardwander.ipc.AppI18n.resetForTest()
        }
        assertEquals("金融銀行", FinancialArmorRegistry.localizedCategory("金融銀行"))
    }
}

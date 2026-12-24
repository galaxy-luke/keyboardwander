package com.keyboardwander.ime

import com.keyboardwander.ipc.KeyboardWanderPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickInputLayoutTest {

    @Test
    fun daqianCommaKey_has4x7PunctuationGridAndConfigurableFlickDownVoice() {
        val rowsOn = LayoutSpec.buildRows(
            mode = KeyboardMode.DAQIAN_41,
            shiftState = ShiftState.OFF,
            enterLabel = "↵",
            commaFlickDownVoice = true,
        )
        val commaOn = rowsOn.last().first { it.label == "，" }
        assertEquals(KeyAction.START_VOICE, commaOn.flickDownAction)
        assertNull(commaOn.longPressAction)
        assertEquals(KeyLongPressCatalog.COMMA_GRID_COLS, commaOn.longPressGridCols)
        assertEquals(28, commaOn.longPressOptions.size)
        assertEquals("。", commaOn.longPressOptions[commaOn.longPressDefaultIndex])
        for (req in listOf("，", "。", "！", "？", "、", "：", "…", "……", "「", "」", "『", "』", "“", "”", "‘", "’")) {
            assertTrue("Missing $req in ZH comma grid", req in commaOn.longPressOptions)
        }

        val rowsOff = LayoutSpec.buildRows(
            mode = KeyboardMode.DAQIAN_41,
            shiftState = ShiftState.OFF,
            enterLabel = "↵",
            commaFlickDownVoice = false,
        )
        val commaOff = rowsOff.last().first { it.label == "，" }
        assertNull(commaOff.flickDownAction)
        assertEquals(28, commaOff.longPressOptions.size)
    }

    @Test
    fun qwertyCommaAndPasswordMode_respectSecurityBoundaries() {
        val enRows = LayoutSpec.buildRows(
            mode = KeyboardMode.QWERTY_EN,
            shiftState = ShiftState.OFF,
            enterLabel = "↵",
            commaFlickDownVoice = true,
        )
        val enComma = enRows.last().first { it.label == "," }
        assertEquals(KeyAction.START_VOICE, enComma.flickDownAction)
        assertEquals(KeyLongPressCatalog.COMMA_GRID_COLS, enComma.longPressGridCols)
        assertEquals(".", enComma.longPressOptions[enComma.longPressDefaultIndex])

        val pwRows = LayoutSpec.buildRows(
            mode = KeyboardMode.QWERTY_PASSWORD,
            shiftState = ShiftState.OFF,
            enterLabel = "↵",
            commaFlickDownVoice = true,
            isPasswordMode = true,
        )
        val pwComma = pwRows.last().first { it.label == "," }
        assertNull(pwComma.flickDownAction)
        assertTrue(pwComma.longPressOptions.isEmpty())
        val pwKeyA = pwRows.flatten().first { it.label == "a" }
        assertTrue(pwKeyA.longPressOptions.isEmpty())
    }

    @Test
    fun zhuyinDualDirectionFlick_modesAreMutuallyExclusiveAndWysiwyg() {
        val offRows = LayoutSpec.buildRows(
            mode = KeyboardMode.DAQIAN_41,
            shiftState = ShiftState.OFF,
            enterLabel = "↵",
            showMixedEnHints = false,
            zhuyinFlickMode = KeyboardWanderPrefs.FLICK_MODE_OFF,
        )
        val pOff = offRows.flatten().first { it.label == "ㄆ" }
        assertEquals("@", pOff.subLabel)
        assertEquals("", pOff.bottomRightLabel)
        assertEquals("", pOff.flickUpLiteral)
        assertEquals("@", pOff.flickLiteral)

        val upEnRows = LayoutSpec.buildRows(
            mode = KeyboardMode.DAQIAN_41,
            shiftState = ShiftState.OFF,
            enterLabel = "↵",
            zhuyinFlickMode = KeyboardWanderPrefs.FLICK_MODE_UP_ALT_DOWN_SYM,
        )
        val pUpEn = upEnRows.flatten().first { it.label == "ㄆ" }
        assertEquals("q", pUpEn.subLabel)
        assertEquals("@", pUpEn.bottomRightLabel)
        assertEquals("q", pUpEn.flickUpLiteral)
        assertEquals("@", pUpEn.flickLiteral)

        val upSymRows = LayoutSpec.buildRows(
            mode = KeyboardMode.DAQIAN_41,
            shiftState = ShiftState.OFF,
            enterLabel = "↵",
            zhuyinFlickMode = KeyboardWanderPrefs.FLICK_MODE_UP_SYM_DOWN_ALT,
        )
        val pUpSym = upSymRows.flatten().first { it.label == "ㄆ" }
        assertEquals("@", pUpSym.subLabel)
        assertEquals("q", pUpSym.bottomRightLabel)
        assertEquals("@", pUpSym.flickUpLiteral)
        assertEquals("q", pUpSym.flickLiteral)
    }

    @Test
    fun englishDualDirectionFlick_supportsUppercaseSwapWithoutVisualClutter() {
        val upUpper = LayoutSpec.buildRows(
            mode = KeyboardMode.QWERTY_EN,
            shiftState = ShiftState.OFF,
            enterLabel = "↵",
            englishFlickMode = KeyboardWanderPrefs.FLICK_MODE_UP_ALT_DOWN_SYM,
        )
        val aUpUpper = upUpper.flatten().first { it.label == "a" }
        assertEquals("@", aUpUpper.subLabel)
        assertEquals("", aUpUpper.bottomRightLabel)
        assertEquals("A", aUpUpper.flickUpLiteral)
        assertEquals("@", aUpUpper.flickLiteral)

        val shiftedRows = LayoutSpec.buildRows(
            mode = KeyboardMode.QWERTY_EN,
            shiftState = ShiftState.SINGLE,
            enterLabel = "↵",
            englishFlickMode = KeyboardWanderPrefs.FLICK_MODE_UP_ALT_DOWN_SYM,
        )
        val bigA = shiftedRows.flatten().first { it.label == "A" }
        assertEquals("a", bigA.flickUpLiteral)

        val upSym = LayoutSpec.buildRows(
            mode = KeyboardMode.QWERTY_EN,
            shiftState = ShiftState.OFF,
            enterLabel = "↵",
            englishFlickMode = KeyboardWanderPrefs.FLICK_MODE_UP_SYM_DOWN_ALT,
        )
        val aUpSym = upSym.flatten().first { it.label == "a" }
        assertEquals("@", aUpSym.flickUpLiteral)
        assertEquals("A", aUpSym.flickLiteral)
    }

    @Test
    fun generalKeyLongPressCapsules_preserveDefaultSymbolAtIndexZeroAndIncludeRomanCircled() {
        val zhRows = LayoutSpec.buildRows(
            mode = KeyboardMode.DAQIAN_41,
            shiftState = ShiftState.OFF,
            enterLabel = "↵",
            zhuyinFlickMode = KeyboardWanderPrefs.FLICK_MODE_OFF,
        )
        val bKey = zhRows[0][0] // ㄅ -> 1
        assertEquals("1", bKey.longPressOptions.first())
        assertTrue("①" in bKey.longPressOptions)
        assertTrue("Ⅰ" in bKey.longPressOptions)

        for (key in zhRows.flatten()) {
            if (key.action == KeyAction.CHAR && key.flickLiteral.isNotEmpty() && key.longPressOptions.isNotEmpty()) {
                assertEquals(
                    "First capsule option must match default symbol for ${key.label}",
                    key.flickLiteral,
                    key.longPressOptions.first(),
                )
            }
        }

        val moreRows = LayoutSpec.buildRows(
            mode = KeyboardMode.SYMBOLS_MORE,
            shiftState = ShiftState.OFF,
            enterLabel = "↵",
        )
        val allMoreOpts = moreRows.flatten().flatMap { it.longPressOptions }
        for (req in listOf("……", "“", "”", "‘", "’")) {
            assertTrue("Missing $req in SYMBOLS_MORE long-press", req in allMoreOpts)
        }

        val pwMoreRows = LayoutSpec.buildRows(
            mode = KeyboardMode.SYMBOLS_MORE,
            shiftState = ShiftState.OFF,
            enterLabel = "↵",
            isPasswordMode = true,
        )
        assertTrue(pwMoreRows.flatten().all { it.longPressOptions.isEmpty() })
    }

    @Test
    fun qwertySuperscriptsAndNoSingleItemCapsules_andZhuyin26DualFlick() {
        val enNoNum = LayoutSpec.buildRows(
            mode = KeyboardMode.QWERTY_EN,
            shiftState = ShiftState.OFF,
            enterLabel = "↵",
            numberRowEnglish = false,
        ).flatten()
        val expectedSuperscripts = mapOf("e" to "³", "u" to "⁷", "i" to "⁸", "o" to "⁹")
        for ((letter, sup) in expectedSuperscripts) {
            val key = enNoNum.first { it.label == letter }
            assertTrue("Missing $sup on $letter", sup in key.longPressOptions)
        }

        val enWithNum = LayoutSpec.buildRows(
            mode = KeyboardMode.QWERTY_EN,
            shiftState = ShiftState.OFF,
            enterLabel = "↵",
            numberRowEnglish = true,
        ).flatten()
        for (key in enWithNum) {
            if (key.longPressOptions.isNotEmpty()) {
                assertTrue(
                    "Single-item capsule pointless for ${key.label}",
                    key.longPressOptions.size >= 2,
                )
            }
        }

        val etenRows = LayoutSpec.buildRows(
            mode = KeyboardMode.ZHUYIN_ETEN26,
            shiftState = ShiftState.OFF,
            enterLabel = "↵",
            zhuyinFlickMode = KeyboardWanderPrefs.FLICK_MODE_UP_ALT_DOWN_SYM,
        ).flatten()
        val etenA = etenRows.first { it.code == 'a'.code }
        assertEquals("a", etenA.flickUpLiteral)
        assertEquals("@", etenA.flickLiteral)
        assertTrue(etenA.longPressOptions.isNotEmpty())
    }

    @Test
    fun row1LongPressPopup_stationaryJitterStaysLockedOnIndexZeroUntilDeliberateDrag() {
        val density = 3f
        val bounds = LongPressPopupMath.computeBounds(
            optionCount = 5,
            gridCols = 0,
            anchorCenterX = 342f * density, // rightmost Row-1 key (ㄢ/0)
            anchorTop = 4f * density,
            viewWidth = 360f * density,
            viewHeight = 260f * density,
            density = density,
        )
        assertNotNull(bounds)
        bounds!!
        // Finger resting over right-edge key sits INSIDE the clamped popup rect!
        val downX = 342f * density
        val downY = 24f * density
        assertTrue(downX >= bounds.left && downX <= bounds.right)
        assertTrue(downY >= bounds.top && downY <= bounds.bottom)

        // 3dp stationary thumb jitter MUST NOT unlock drag or jump off index 0
        val (unlockedJitter, idxJitter) = LongPressPopupMath.resolveSelection(
            curX = downX + 2f * density,
            curY = downY + 2f * density,
            downX = downX,
            downY = downY,
            alreadyDragged = false,
            currentIndex = 0,
            optionCount = 5,
            boundsLeft = bounds.left,
            boundsTop = bounds.top,
            cols = bounds.cols,
            rows = bounds.rows,
            cellW = bounds.cellW,
            cellH = bounds.cellH,
            pad = bounds.pad,
            density = density,
        )
        assertFalse(unlockedJitter)
        assertEquals(0, idxJitter)

        // Deliberate 60dp drag left onto column 2 MUST unlock and select index 2
        val targetX = bounds.left + bounds.pad + bounds.cellW * 2.5f
        val (unlockedDrag, idxDrag) = LongPressPopupMath.resolveSelection(
            curX = targetX,
            curY = downY,
            downX = downX,
            downY = downY,
            alreadyDragged = false,
            currentIndex = 0,
            optionCount = 5,
            boundsLeft = bounds.left,
            boundsTop = bounds.top,
            cols = bounds.cols,
            rows = bounds.rows,
            cellW = bounds.cellW,
            cellH = bounds.cellH,
            pad = bounds.pad,
            density = density,
        )
        assertTrue(unlockedDrag)
        assertEquals(2, idxDrag)
    }

    @Test
    fun rightSideLongPressCapsule_reversesOptionsGboardStyle() {
        val density = 3f
        val pOpts = KeyLongPressCatalog.daqianOptions('p', "」") // [」, 』, 】, 》, p, P]
        assertEquals(listOf("」", "』", "】", "》", "p", "P"), pOpts)

        val rightBounds = LongPressPopupMath.computeBounds(
            optionCount = pOpts.size,
            gridCols = 0,
            anchorCenterX = 342f * density, // rightmost key (ㄣ/p)
            anchorTop = 48f * density,
            viewWidth = 360f * density,
            viewHeight = 260f * density,
            density = density,
        )!!
        assertTrue(rightBounds.reversed)
        // Visual order left-to-right must be: P p 》 】 』 」
        val visualOrder = (0 until pOpts.size).map { col ->
            pOpts[LongPressPopupMath.optionIndexForCell(0, col, pOpts.size, rightBounds.cols, rightBounds.rows, rightBounds.reversed)]
        }
        assertEquals(listOf("P", "p", "》", "】", "』", "」"), visualOrder)

        // Sliding to leftmost cell (col 0) selects "P" (logical index 5)
        val leftCellX = rightBounds.left + rightBounds.pad + rightBounds.cellW * 0.5f
        val (uP, idxP) = LongPressPopupMath.resolveSelection(
            curX = leftCellX,
            curY = rightBounds.top + rightBounds.cellH * 0.5f,
            downX = 342f * density,
            downY = 64f * density,
            alreadyDragged = false,
            currentIndex = 0,
            optionCount = pOpts.size,
            boundsLeft = rightBounds.left,
            boundsTop = rightBounds.top,
            cols = rightBounds.cols,
            rows = rightBounds.rows,
            cellW = rightBounds.cellW,
            cellH = rightBounds.cellH,
            pad = rightBounds.pad,
            density = density,
            reversed = rightBounds.reversed,
        )
        assertTrue(uP)
        assertEquals("P", pOpts[idxP])

        // Sliding to col 1 selects "p" (logical index 4)
        val secondCellX = rightBounds.left + rightBounds.pad + rightBounds.cellW * 1.5f
        val (_, idxp) = LongPressPopupMath.resolveSelection(
            curX = secondCellX,
            curY = rightBounds.top + rightBounds.cellH * 0.5f,
            downX = 342f * density,
            downY = 64f * density,
            alreadyDragged = true,
            currentIndex = 0,
            optionCount = pOpts.size,
            boundsLeft = rightBounds.left,
            boundsTop = rightBounds.top,
            cols = rightBounds.cols,
            rows = rightBounds.rows,
            cellW = rightBounds.cellW,
            cellH = rightBounds.cellH,
            pad = rightBounds.pad,
            density = density,
            reversed = rightBounds.reversed,
        )
        assertEquals("p", pOpts[idxp])

        // Left-side key keeps normal left-to-right order
        val leftBounds = LongPressPopupMath.computeBounds(
            optionCount = 3,
            gridCols = 0,
            anchorCenterX = 54f * density,
            anchorTop = 48f * density,
            viewWidth = 360f * density,
            viewHeight = 260f * density,
            density = density,
        )!!
        assertFalse(leftBounds.reversed)

        // Multi-row 4x7 comma grid is never reversed
        val gridBounds = LongPressPopupMath.computeBounds(
            optionCount = 28,
            gridCols = 7,
            anchorCenterX = 300f * density,
            anchorTop = 200f * density,
            viewWidth = 360f * density,
            viewHeight = 260f * density,
            density = density,
        )!!
        assertFalse(gridBounds.reversed)
        assertEquals(LongPressPopupMath.AnchorZone.LEFT, gridBounds.zone)
    }

    @Test
    fun fourZoneLongPressCapsule_40_10_10_40_placesDefaultAboveKeyAndPreservesCompatibility() {
        val density = 3f
        val viewW = 360f * density
        val opts = listOf("」", "』", "】", "》", "p", "P")

        fun visual(anchorFrac: Float): Pair<LongPressPopupMath.PopupBounds, List<String>> {
            val b = LongPressPopupMath.computeBounds(
                optionCount = opts.size,
                gridCols = 0,
                anchorCenterX = viewW * anchorFrac,
                anchorTop = 60f * density,
                viewWidth = viewW,
                viewHeight = 260f * density,
                density = density,
            )!!
            val order = (0 until opts.size).map { col ->
                opts[LongPressPopupMath.optionIndexForCell(0, col, opts.size, b.cols, b.rows, b.reversed, b.zone)]
            }
            return b to order
        }

        // Left 40% (e.g. 20%): default index 0 ("」") at col 0, extends right
        val (bL, vL) = visual(0.20f)
        assertEquals(LongPressPopupMath.AnchorZone.LEFT, bL.zone)
        assertEquals(listOf("」", "』", "】", "》", "p", "P"), vL)

        // Center-Left 10% (40%..50%, e.g. 45%): default index 0 ("」") at col 1, 1 step left = "』"
        val (bCL, vCL) = visual(0.45f)
        assertEquals(LongPressPopupMath.AnchorZone.CENTER_LEFT, bCL.zone)
        assertFalse(bCL.reversed)
        assertEquals(listOf("』", "」", "】", "》", "p", "P"), vCL)

        // Center-Right 10% (50%..60%, e.g. 55%): reversed, default index 0 ("」") at col n-2, 1 step right = "』"
        val (bCR, vCR) = visual(0.55f)
        assertEquals(LongPressPopupMath.AnchorZone.CENTER_RIGHT, bCR.zone)
        assertTrue(bCR.reversed)
        assertEquals(listOf("P", "p", "》", "】", "」", "』"), vCR)

        // Right 40% (e.g. 95%): reversed, default index 0 ("」") at col n-1, extends left
        val (bR, vR) = visual(0.95f)
        assertEquals(LongPressPopupMath.AnchorZone.RIGHT, bR.zone)
        assertTrue(bR.reversed)
        assertEquals(listOf("P", "p", "》", "】", "』", "」"), vR)

        // Verify dragging to col 0 on CENTER_LEFT selects "』" (logical index 1)
        val (_, idxCL0) = LongPressPopupMath.resolveSelection(
            curX = bCL.left + bCL.pad + bCL.cellW * 0.5f,
            curY = bCL.top + bCL.cellH * 0.5f,
            downX = viewW * 0.45f,
            downY = 70f * density,
            alreadyDragged = true,
            currentIndex = 0,
            optionCount = opts.size,
            boundsLeft = bCL.left,
            boundsTop = bCL.top,
            cols = bCL.cols,
            rows = bCL.rows,
            cellW = bCL.cellW,
            cellH = bCL.cellH,
            pad = bCL.pad,
            density = density,
            reversed = bCL.reversed,
            zone = bCL.zone,
        )
        assertEquals("』", opts[idxCL0])

        // Verify dragging to rightmost cell on CENTER_RIGHT selects "』" (logical index 1)
        val (_, idxCRLast) = LongPressPopupMath.resolveSelection(
            curX = bCR.left + bCR.pad + bCR.cellW * 5.5f,
            curY = bCR.top + bCR.cellH * 0.5f,
            downX = viewW * 0.55f,
            downY = 70f * density,
            alreadyDragged = true,
            currentIndex = 0,
            optionCount = opts.size,
            boundsLeft = bCR.left,
            boundsTop = bCR.top,
            cols = bCR.cols,
            rows = bCR.rows,
            cellW = bCR.cellW,
            cellH = bCR.cellH,
            pad = bCR.pad,
            density = density,
            reversed = bCR.reversed,
            zone = bCR.zone,
        )
        assertEquals("』", opts[idxCRLast])
    }
}

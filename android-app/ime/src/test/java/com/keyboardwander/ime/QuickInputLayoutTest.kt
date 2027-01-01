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
            hideZhuyinPeriodKey = false,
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
            hideZhuyinPeriodKey = false,
        )
        val commaOff = rowsOff.last().first { it.label == "，" }
        assertNull(commaOff.flickDownAction)
        assertEquals(28, commaOff.longPressOptions.size)
    }

    @Test
    fun zhuyinHidePeriodKey_defaultHidesPeriodWidensAndCentersSpaceAndSwapsCommaFlick() {
        // Daqian 41 default (hideZhuyinPeriodKey = true, showGlobeKey = false)
        val dqDefault = LayoutSpec.buildRows(
            mode = KeyboardMode.DAQIAN_41,
            shiftState = ShiftState.OFF,
            enterLabel = "↵",
            commaFlickDownVoice = true,
        ).last()
        assertFalse("Default Daqian bottom row must hide [。]", dqDefault.any { it.label == "。" })
        val dqComma = dqDefault.first { it.label == "，" }
        assertEquals("。", dqComma.bottomRightLabel)
        assertTrue(dqComma.bottomRightPrimary)
        assertEquals("。", dqComma.flickLiteral)
        assertTrue(dqComma.alwaysAllowFastFlickDown)
        assertEquals("", dqComma.flickUpLiteral)
        assertNull(dqComma.flickDownAction)
        assertEquals(KeyLongPressCatalog.COMMA_GRID_COLS, dqComma.longPressGridCols)
        assertEquals(28, dqComma.longPressOptions.size)
        val dqTotal = dqDefault.sumOf { it.weight.toDouble() }.toFloat()
        assertEquals(10.00f, dqTotal, 0.001f)
        val dqSpace = dqDefault.first { it.action == KeyAction.SPACE }
        assertEquals(3.26f, dqSpace.weight, 0.001f)
        val leftWeight = dqDefault.takeWhile { it.action != KeyAction.SPACE }.sumOf { it.weight.toDouble() }.toFloat()
        val spaceCenterRatio = (leftWeight + dqSpace.weight * 0.5f) / dqTotal
        assertEquals(0.481f, spaceCenterRatio, 0.001f)

        // Daqian 41 with Globe key keeps total weight 10.00f and widened Space 2.56f
        val dqGlobe = LayoutSpec.buildRows(
            mode = KeyboardMode.DAQIAN_41,
            shiftState = ShiftState.OFF,
            enterLabel = "↵",
            showGlobeKey = true,
            commaFlickDownVoice = true,
            hideZhuyinPeriodKey = true,
        ).last()
        assertEquals(10.00f, dqGlobe.sumOf { it.weight.toDouble() }.toFloat(), 0.001f)
        assertEquals(2.56f, dqGlobe.first { it.action == KeyAction.SPACE }.weight, 0.001f)

        // Daqian 41 with hideZhuyinPeriodKey = false restores [。] (handwriting) and comma mic flick
        val dqRestored = LayoutSpec.buildRows(
            mode = KeyboardMode.DAQIAN_41,
            shiftState = ShiftState.OFF,
            enterLabel = "↵",
            commaFlickDownVoice = true,
            hideZhuyinPeriodKey = false,
        ).last()
        val dqPeriod = dqRestored.first { it.label == "。" }
        assertEquals(0.88f, dqPeriod.weight, 0.001f)
        assertEquals(KeyAction.TOGGLE_HANDWRITING, dqPeriod.longPressAction)
        assertEquals(2.22f, dqRestored.first { it.action == KeyAction.SPACE }.weight, 0.001f)
        assertEquals(10.00f, dqRestored.sumOf { it.weight.toDouble() }.toFloat(), 0.001f)
        val dqCommaRestored = dqRestored.first { it.label == "，" }
        assertEquals("", dqCommaRestored.bottomRightLabel)
        assertEquals("", dqCommaRestored.flickLiteral)
        assertFalse(dqCommaRestored.alwaysAllowFastFlickDown)
        assertEquals(KeyAction.START_VOICE, dqCommaRestored.flickDownAction)

        // ETen26, Hsu26, and Zhuyin 3x4 follow hideZhuyinPeriodKey toggle cleanly
        val zhCases = listOf(
            Triple(KeyboardMode.ZHUYIN_ETEN26, 4.10f, 3.25f),
            Triple(KeyboardMode.ZHUYIN_HSU26, 4.10f, 3.25f),
            Triple(KeyboardMode.ZHUYIN_3X4, 3.30f, 2.42f),
        )
        for ((mode, hiddenSpaceW, shownSpaceW) in zhCases) {
            val hiddenRow = LayoutSpec.buildRows(mode, ShiftState.OFF, "↵", commaFlickDownVoice = true, hideZhuyinPeriodKey = true).last()
            val shownRow = LayoutSpec.buildRows(mode, ShiftState.OFF, "↵", commaFlickDownVoice = true, hideZhuyinPeriodKey = false).last()
            assertFalse("$mode hidden must drop [。]", hiddenRow.any { it.label == "。" })
            assertEquals("$mode hidden space weight", hiddenSpaceW, hiddenRow.first { it.action == KeyAction.SPACE }.weight, 0.001f)
            assertEquals("$mode hidden comma flick", "。", hiddenRow.first { it.label == "，" }.flickLiteral)
            assertNull("$mode hidden comma mic must be null", hiddenRow.first { it.label == "，" }.flickDownAction)
            assertTrue("$mode shown must keep [。]", shownRow.any { it.label == "。" })
            assertEquals("$mode shown space weight", shownSpaceW, shownRow.first { it.action == KeyAction.SPACE }.weight, 0.001f)
            assertEquals("$mode shown comma mic", KeyAction.START_VOICE, shownRow.first { it.label == "，" }.flickDownAction)
            assertEquals(
                "$mode total row weight preserved",
                shownRow.sumOf { it.weight.toDouble() }.toFloat(),
                hiddenRow.sumOf { it.weight.toDouble() }.toFloat(),
                0.001f,
            )
        }

        // Non-Zhuyin layouts (QWERTY_EN, PINYIN_26, STROKE_5) remain untouched even when hideZhuyinPeriodKey = true
        val enRow = LayoutSpec.buildRows(KeyboardMode.QWERTY_EN, ShiftState.OFF, "↵", commaFlickDownVoice = true, hideZhuyinPeriodKey = true).last()
        assertTrue(enRow.any { it.label == "." })
        assertEquals(KeyAction.START_VOICE, enRow.first { it.label == "," }.flickDownAction)
        val pyRow = LayoutSpec.buildRows(KeyboardMode.PINYIN_26, ShiftState.OFF, "↵", commaFlickDownVoice = true, hideZhuyinPeriodKey = true).last()
        assertTrue(pyRow.any { it.label == "。" })
        assertEquals(KeyAction.START_VOICE, pyRow.first { it.label == "，" }.flickDownAction)
        val stRow = LayoutSpec.buildRows(KeyboardMode.STROKE_5, ShiftState.OFF, "↵", commaFlickDownVoice = true, hideZhuyinPeriodKey = true).last()
        assertTrue(stRow.any { it.label == "。" })
        assertEquals(KeyAction.START_VOICE, stRow.first { it.label == "：" }.flickDownAction)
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
        assertEquals("@", pOff.flickUpLiteral)
        assertEquals("@", pOff.flickLiteral)
        assertFalse(pOff.subLabelMuted)
        assertFalse(pOff.bottomRightPrimary)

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
        assertTrue(pUpEn.subLabelMuted)
        assertTrue(pUpEn.bottomRightPrimary)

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
        assertFalse(pUpSym.subLabelMuted)
        assertFalse(pUpSym.bottomRightPrimary)
    }

    @Test
    fun zhuyinSingleCornerKeys_alwaysSupportSwipeUpAcrossAllFlickModes() {
        val singleCornerExpected = mapOf(
            "ㄅ" to "1", "ㄉ" to "2", "ˇ" to "3", "ˋ" to "4", "ㄓ" to "5",
            "ˊ" to "6", "˙" to "7", "ㄚ" to "8", "ㄞ" to "9", "ㄢ" to "0",
            "ㄤ" to "_", "ㄝ" to "，", "ㄡ" to "。", "ㄥ" to "？", "ㄦ" to "-",
        )
        val modes = listOf(
            KeyboardWanderPrefs.FLICK_MODE_OFF,
            KeyboardWanderPrefs.FLICK_MODE_UP_ALT_DOWN_SYM,
            KeyboardWanderPrefs.FLICK_MODE_UP_SYM_DOWN_ALT,
        )
        for (flickMode in modes) {
            val keys = LayoutSpec.buildRows(
                mode = KeyboardMode.DAQIAN_41,
                shiftState = ShiftState.OFF,
                enterLabel = "↵",
                numberRowZhuyin = false,
                zhuyinFlickMode = flickMode,
            ).flatten()
            for ((label, expectedSym) in singleCornerExpected) {
                val key = keys.first { it.label == label }
                assertEquals("Mode $flickMode top-right for $label", expectedSym, key.subLabel)
                assertEquals("Mode $flickMode bottom-right must stay empty for $label", "", key.bottomRightLabel)
                assertEquals("Mode $flickMode swipe UP must emit $expectedSym for $label", expectedSym, key.flickUpLiteral)
                assertEquals("Mode $flickMode permissive swipe DOWN must emit $expectedSym for $label", expectedSym, key.flickLiteral)
                assertFalse("Mode $flickMode single symbol must not be muted for $label", key.subLabelMuted)
            }
        }

        // When permanent number row is ON, Row 1 Zhuyin keys have no corner legend and no phantom flicks
        val withNumRow1 = LayoutSpec.buildRows(
            mode = KeyboardMode.DAQIAN_41,
            shiftState = ShiftState.OFF,
            enterLabel = "↵",
            numberRowZhuyin = true,
            zhuyinFlickMode = KeyboardWanderPrefs.FLICK_MODE_UP_ALT_DOWN_SYM,
        )[1]
        for (key in withNumRow1) {
            assertEquals("", key.subLabel)
            assertEquals("", key.flickUpLiteral)
            assertEquals("", key.flickLiteral)
        }
    }

    @Test
    fun englishDualDirectionFlick_isWysiwygWithTopRightCaseAndBottomRightSymbol() {
        // Default mode: Up Opposite Case (top-right, muted) / Down Symbol (bottom-right, primary)
        val defaultRows = LayoutSpec.buildRows(
            mode = KeyboardMode.QWERTY_EN,
            shiftState = ShiftState.OFF,
            enterLabel = "↵",
        )
        val qDef = defaultRows.flatten().first { it.label == "q" }
        assertEquals("Q", qDef.subLabel)
        assertEquals("1", qDef.bottomRightLabel)
        assertEquals("Q", qDef.flickUpLiteral)
        assertEquals("1", qDef.flickLiteral)
        assertEquals("1", qDef.longPressFallback)
        assertTrue(qDef.subLabelMuted)
        assertTrue(qDef.bottomRightPrimary)

        val aUpUpper = defaultRows.flatten().first { it.label == "a" }
        assertEquals("A", aUpUpper.subLabel)
        assertEquals("@", aUpUpper.bottomRightLabel)
        assertEquals("A", aUpUpper.flickUpLiteral)
        assertEquals("@", aUpUpper.flickLiteral)
        assertEquals("@", aUpUpper.longPressOptions.first())

        // Shifted / Caps Lock flips top-right to lowercase while keeping bottom-right symbol
        val shiftedRows = LayoutSpec.buildRows(
            mode = KeyboardMode.QWERTY_EN,
            shiftState = ShiftState.SINGLE,
            enterLabel = "↵",
            englishFlickMode = KeyboardWanderPrefs.FLICK_MODE_UP_ALT_DOWN_SYM,
        )
        val bigA = shiftedRows.flatten().first { it.label == "A" }
        assertEquals("a", bigA.subLabel)
        assertEquals("@", bigA.bottomRightLabel)
        assertEquals("a", bigA.flickUpLiteral)
        assertEquals("@", bigA.flickLiteral)

        // With permanent number row, Row 1 bottom-right switches to %^~|[]<>{}
        val withNum = LayoutSpec.buildRows(
            mode = KeyboardMode.QWERTY_EN,
            shiftState = ShiftState.OFF,
            enterLabel = "↵",
            numberRowEnglish = true,
        )
        val qNum = withNum.flatten().first { it.label == "q" }
        assertEquals("Q", qNum.subLabel)
        assertEquals("%", qNum.bottomRightLabel)
        assertEquals("Q", qNum.flickUpLiteral)
        assertEquals("%", qNum.flickLiteral)

        // Swapped mode: Up Symbol (top-right, primary) / Down Opposite Case (bottom-right, muted)
        val upSym = LayoutSpec.buildRows(
            mode = KeyboardMode.QWERTY_EN,
            shiftState = ShiftState.OFF,
            enterLabel = "↵",
            englishFlickMode = KeyboardWanderPrefs.FLICK_MODE_UP_SYM_DOWN_ALT,
        )
        val aUpSym = upSym.flatten().first { it.label == "a" }
        assertEquals("@", aUpSym.subLabel)
        assertEquals("A", aUpSym.bottomRightLabel)
        assertEquals("@", aUpSym.flickUpLiteral)
        assertEquals("A", aUpSym.flickLiteral)
        assertFalse(aUpSym.subLabelMuted)
        assertFalse(aUpSym.bottomRightPrimary)

        // Minimal single-corner opt-out: top-right symbol supports BOTH swipe UP & permissive swipe DOWN
        val offRows = LayoutSpec.buildRows(
            mode = KeyboardMode.QWERTY_EN,
            shiftState = ShiftState.OFF,
            enterLabel = "↵",
            englishFlickMode = KeyboardWanderPrefs.FLICK_MODE_OFF,
        )
        val aOff = offRows.flatten().first { it.label == "a" }
        assertEquals("@", aOff.subLabel)
        assertEquals("", aOff.bottomRightLabel)
        assertEquals("@", aOff.flickUpLiteral)
        assertEquals("@", aOff.flickLiteral)
        assertFalse(aOff.subLabelMuted)

        // Password mode preserves symbol on longPressFallback while exposing WYSIWYG up/down flicks
        val pwRows = LayoutSpec.buildRows(
            mode = KeyboardMode.QWERTY_PASSWORD,
            shiftState = ShiftState.OFF,
            enterLabel = "↵",
            isPasswordMode = true,
        )
        val pwA = pwRows.flatten().first { it.label == "a" }
        assertEquals("A", pwA.subLabel)
        assertEquals("@", pwA.bottomRightLabel)
        assertEquals("A", pwA.flickUpLiteral)
        assertEquals("@", pwA.flickLiteral)
        assertEquals("@", pwA.longPressFallback)
        val pwUnderscore = pwRows.flatten().first { it.label == "_" }
        assertEquals("-", pwUnderscore.subLabel)
        assertEquals("-", pwUnderscore.flickUpLiteral)
        assertEquals("-", pwUnderscore.flickLiteral)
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
        assertEquals("a", etenA.subLabel)
        assertEquals("@", etenA.bottomRightLabel)
        assertEquals("a", etenA.flickUpLiteral)
        assertEquals("@", etenA.flickLiteral)
        assertTrue(etenA.subLabelMuted)
        assertTrue(etenA.bottomRightPrimary)
        assertTrue(etenA.longPressOptions.isNotEmpty())
        // Key with secondary Bopomofo preserves secLbl at top-right while showing symbol at bottom-right
        val etenQ = etenRows.first { it.code == 'q'.code }
        assertEquals("ㄟ", etenQ.subLabel)
        assertEquals("1", etenQ.bottomRightLabel)
        assertEquals("q", etenQ.flickUpLiteral)
        assertEquals("1", etenQ.flickLiteral)
        assertFalse(etenQ.subLabelMuted)
        assertTrue(etenQ.bottomRightPrimary)

        // Pinyin, 3x4, Numpad, Symbols123, SymbolsMore top-right symbols all support swipe UP
        val pyQ = LayoutSpec.buildRows(KeyboardMode.PINYIN_26, ShiftState.OFF, "↵").flatten().first { it.label == "q" }
        assertEquals("1", pyQ.subLabel)
        assertEquals("1", pyQ.flickUpLiteral)
        assertEquals("1", pyQ.flickLiteral)

        val er3x4 = LayoutSpec.buildRows(KeyboardMode.ZHUYIN_3X4, ShiftState.OFF, "↵").flatten().first { it.label == "ㄦ" }
        assertEquals("-", er3x4.subLabel)
        assertEquals("-", er3x4.flickUpLiteral)

        val numPlus = LayoutSpec.buildRows(KeyboardMode.NUMPAD, ShiftState.OFF, "↵").flatten().first { it.label == "+" }
        assertEquals("*", numPlus.subLabel)
        assertEquals("*", numPlus.flickUpLiteral)

        val symQ = LayoutSpec.buildRows(KeyboardMode.SYMBOLS_123, ShiftState.OFF, "↵").flatten().first { it.label == "?" }
        assertEquals("？", symQ.subLabel)
        assertEquals("？", symQ.flickUpLiteral)

        val moreEllipsis = LayoutSpec.buildRows(KeyboardMode.SYMBOLS_MORE, ShiftState.OFF, "↵").flatten().first { it.label == "…" }
        assertEquals("……", moreEllipsis.subLabel)
        assertEquals("……", moreEllipsis.flickUpLiteral)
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

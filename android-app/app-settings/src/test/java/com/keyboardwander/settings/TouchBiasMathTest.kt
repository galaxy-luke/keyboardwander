package com.keyboardwander.settings

import com.keyboardwander.ipc.KeyboardWanderPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchBiasMathTest {

    @Test
    fun computeTrimmedMeanHalfDp_rejectsOutliersAndConvertsToHalfDpSteps() {
        val density = 3f // 1 dp = 3 px, 0.5 dp = 1.5 px
        val samples = floatArrayOf(-4.5f, -4.5f, -4.4f, -4.6f, -30f, 18f)
        assertEquals(-3, TouchBiasMath.computeTrimmedMeanHalfDp(samples, density))

        val huge = floatArrayOf(60f, 60f, 60f, 60f)
        assertEquals(KeyboardWanderPrefs.TOUCH_BIAS_MAX_HALF_DP, TouchBiasMath.computeTrimmedMeanHalfDp(huge, density))
        val hugeNeg = floatArrayOf(-60f, -60f, -60f, -60f)
        assertEquals(KeyboardWanderPrefs.TOUCH_BIAS_MIN_HALF_DP, TouchBiasMath.computeTrimmedMeanHalfDp(hugeNeg, density))
    }

    @Test
    fun computeZoneGridHalfDp_computesAll12ZonesAndHandAverages() {
        val density = 3f // 0.5 dp = 1.5 px
        val zones = KeyboardWanderPrefs.TOUCH_BIAS_GRID_ZONES
        val dx = Array(zones) { z ->
            val col = z % 4
            val row = z / 4
            // Outer-left top needs -3 half-dp (-4.5px), inner-left needs -1 (-1.5px), right-inner +1, right-outer +3
            val targetHalfX = when (col) {
                0 -> -3
                1 -> -1
                2 -> 1
                else -> 3
            }
            val px = targetHalfX * 1.5f
            floatArrayOf(px, px)
        }
        val dy = Array(zones) { z ->
            val row = z / 4
            // Top row needs +4 half-dp (+6px), mid needs 0, bottom needs -2 (-3px)
            val targetHalfY = when (row) {
                0 -> 4
                1 -> 0
                else -> -2
            }
            val px = targetHalfY * 1.5f
            floatArrayOf(px, px)
        }

        val res = TouchBiasMath.computeZoneGridHalfDp(dx, dy, density)
        assertEquals(24, res.gridHalfDp24.size)
        // Conservative 0.75x shrinkage damping: raw (-3, +4) -> (-2, +3); raw (+3, -2) -> (+2, -1) (roundToInt(-1.5) == -1)
        assertEquals(-2, res.gridHalfDp24[0])
        assertEquals(3, res.gridHalfDp24[1])
        assertEquals(2, res.gridHalfDp24[22])
        assertEquals(-1, res.gridHalfDp24[23])
        // Hand averages after damping: left X avg(-2,-1)=-1, right X avg(+1,+2)=+2, Y avg(3,0,-1)=+1
        assertEquals(-1, res.avgLeftXHalfDp)
        assertEquals(1, res.avgLeftYHalfDp)
        assertEquals(2, res.avgRightXHalfDp)
        assertEquals(1, res.avgRightYHalfDp)

        // Auto-calibration damping caps extreme raw ±12 half-dp to ±8 half-dp (±4.0 dp)
        assertEquals(TouchBiasMath.AUTO_CAL_MAX_HALF_DP, TouchBiasMath.applyAutoCalibrationDamping(12))
        assertEquals(-TouchBiasMath.AUTO_CAL_MAX_HALF_DP, TouchBiasMath.applyAutoCalibrationDamping(-12))
    }

    @Test
    fun isValidTapSample_filtersAccidentalFarTaps() {
        val density = 3f
        assertTrue(TouchBiasMath.isValidTapSample(12f, -9f, density)) // 5 dp
        assertFalse(TouchBiasMath.isValidTapSample(90f, 0f, density)) // 30 dp > 24 dp limit
    }

    @Test
    fun presetModeAndFormatting_matchErgonomicLabels() {
        val zero = KeyboardWanderPrefs()
        assertEquals(0, TouchBiasMath.presetModeOf(zero))
        val preset = zero.copy(
            touchBiasLeftXHalfDp = KeyboardWanderPrefs.TOUCH_BIAS_PRESET_LEFT_X,
            touchBiasLeftYHalfDp = KeyboardWanderPrefs.TOUCH_BIAS_PRESET_LEFT_Y,
            touchBiasRightXHalfDp = KeyboardWanderPrefs.TOUCH_BIAS_PRESET_RIGHT_X,
            touchBiasRightYHalfDp = KeyboardWanderPrefs.TOUCH_BIAS_PRESET_RIGHT_Y,
        )
        assertTrue("Ergonomic preset Y must compensate upward (negative)", KeyboardWanderPrefs.TOUCH_BIAS_PRESET_LEFT_Y < 0)
        assertTrue("Ergonomic preset Y must compensate upward (negative)", KeyboardWanderPrefs.TOUCH_BIAS_PRESET_RIGHT_Y < 0)
        assertEquals(1, TouchBiasMath.presetModeOf(preset))
        assertEquals(2, TouchBiasMath.presetModeOf(zero.copy(touchBiasLeftXHalfDp = -1)))

        val gridStr = KeyboardWanderPrefs.encodeTouchBiasGridHalfDp(IntArray(24) { 0 })
        assertEquals(2, TouchBiasMath.presetModeOf(zero.copy(touchBiasGridHalfDp = gridStr)))

        assertTrue(TouchBiasMath.shouldShowFirstTimeCalibrationPrompt(zero))
        assertTrue(TouchBiasMath.shouldShowFirstTimeCalibrationPrompt(zero, imeEnabledAndSelected = true))
        assertFalse(TouchBiasMath.shouldShowFirstTimeCalibrationPrompt(zero, imeEnabledAndSelected = false))
        assertFalse(TouchBiasMath.shouldShowFirstTimeCalibrationPrompt(zero.copy(touchBiasPromptDismissed = true)))
        assertFalse(TouchBiasMath.shouldShowFirstTimeCalibrationPrompt(zero.copy(touchBiasGridHalfDp = gridStr)))
        assertFalse(TouchBiasMath.shouldShowFirstTimeCalibrationPrompt(zero.copy(touchBiasLeftXHalfDp = -2)))

        assertEquals("正中 (0 dp)", TouchBiasMath.formatAxisX(0))
        assertEquals("← 往左補 1.5 dp", TouchBiasMath.formatAxisX(-3))
        assertEquals("往右補 2.0 dp →", TouchBiasMath.formatAxisX(4))
        assertEquals("↓ 往下補 1.5 dp", TouchBiasMath.formatAxisY(3))
        assertEquals("↑ 往上補 1.0 dp", TouchBiasMath.formatAxisY(-2))
    }

    @Test
    fun formatGuideAndStepPrompt_areHandAgnosticAndFullKeyboardRandom() {
        val startHead = TouchBiasMath.formatGuideHeadline(0, TouchBiasMath.TOTAL_CALIBRATION_STEPS, badTap = false, done = false)
        assertTrue(startHead.contains("智慧檢測"))
        assertTrue(startHead.contains("不限左右手"))
        assertFalse(startHead.contains("左手拇指"))
        val startPrompt = TouchBiasMath.formatStepPrompt(0, TouchBiasMath.TOTAL_CALIBRATION_STEPS, "ㄅ", "最上·最左區", badTap = false, done = false)
        assertTrue(startPrompt.contains("「ㄅ」"))
        assertTrue(startPrompt.contains("第 1/36 下"))
        assertFalse(startPrompt.contains("左手"))

        // Mid-point step must NOT force a hand switch anymore
        val midHead = TouchBiasMath.formatGuideHeadline(18, TouchBiasMath.TOTAL_CALIBRATION_STEPS, badTap = false, done = false)
        assertFalse(midHead.contains("換手"))
        assertFalse(midHead.contains("右手拇指"))

        val badHead = TouchBiasMath.formatGuideHeadline(3, TouchBiasMath.TOTAL_CALIBRATION_STEPS, badTap = true, done = false)
        assertTrue(badHead.contains("偏離"))
        val badPrompt = TouchBiasMath.formatStepPrompt(3, TouchBiasMath.TOTAL_CALIBRATION_STEPS, "ㄐ", "中排·左中區", badTap = true, done = false)
        assertTrue(badPrompt.contains("「ㄐ」"))

        val doneHead = TouchBiasMath.formatGuideHeadline(36, TouchBiasMath.TOTAL_CALIBRATION_STEPS, badTap = false, done = true)
        assertTrue(doneHead.contains("完成"))
        assertTrue(doneHead.contains("36"))

        // Full-keyboard randomized zone builder: 12 zones x 3 taps (2 distinct keys + 1 repeated key) = 36 taps,
        // no left/right partitioning, and no adjacent same-zone repeats.
        val pools = (0 until 12).map { z -> listOf(z to "A", z to "B", z to "C") }
        val shuffled = TouchBiasMath.buildRandomizedZoneSteps(pools, zoneOf = { it.first }, random = kotlin.random.Random(42))
        assertEquals(36, shuffled.size)
        val countsByZone = shuffled.groupingBy { it.first }.eachCount()
        assertEquals(12, countsByZone.size)
        assertTrue(countsByZone.values.all { it == 3 })
        // Each zone must include one key tested twice for intra-key averaging
        for (z in 0 until 12) {
            val keysInZone = shuffled.filter { it.first == z }.map { it.second }
            val keyFreqs = keysInZone.groupingBy { it }.eachCount().values.sorted()
            assertEquals(listOf(1, 2), keyFreqs)
        }
        for (i in 1 until shuffled.size) {
            assertFalse(
                "Adjacent taps should not repeat the same spatial zone",
                shuffled[i].first == shuffled[i - 1].first,
            )
        }
        // Verify first half spans both left (col 0..1) and right (col 2..3) halves
        val firstHalfCols = shuffled.take(18).map { it.first % 4 }.toSet()
        assertTrue(firstHalfCols.any { it < 2 } && firstHalfCols.any { it >= 2 })

        assertEquals("① 注音 4×10（待測）", TouchBiasMath.formatDualModeTabLabel(false, false))
        assertEquals("① 注音 4×10  ✓已測", TouchBiasMath.formatDualModeTabLabel(false, true))
        assertEquals("② 英文 QWERTY（待測）", TouchBiasMath.formatDualModeTabLabel(true, false))
        assertEquals("② 英文 QWERTY  ✓已測", TouchBiasMath.formatDualModeTabLabel(true, true))
        assertTrue(TouchBiasMath.formatDualProgressBadge(false, false).contains("0/2"))
        assertTrue(TouchBiasMath.formatDualProgressBadge(true, false).contains("1/2"))
        assertTrue(TouchBiasMath.formatDualProgressBadge(false, true).contains("1/2"))
        assertTrue(TouchBiasMath.formatDualProgressBadge(true, true).contains("2/2"))
        assertTrue(TouchBiasMath.formatDualProgressBadge(true, true).contains("「套用」"))

        val zhDx = Array(12) { floatArrayOf(1.5f, 1.5f) }
        val enDx = Array(12) { floatArrayOf(4.5f, 4.5f) }
        val merged = TouchBiasMath.mergeZoneSamples(zhDx, enDx)
        assertEquals(4, merged[0].size)
        // Trimmed mean of [1.5, 1.5, 4.5, 4.5] is 3.0 px = 1.0 dp = 2 half-dp at density 3f
        assertEquals(2, TouchBiasMath.computeTrimmedMeanHalfDp(merged[0], 3f))
    }

    @Test
    fun calibrationSessionSnapshot_roundTripsAndRejectsCorruptInput() {
        val steps = listOf(
            TouchBiasCalibrationSection.EncodedCalibrationStep(0, 1, 0, 0, "最上·最左區"),
            TouchBiasCalibrationSection.EncodedCalibrationStep(2, 7, 2, 3, "最下·最右區"),
        )
        val activeDx = Array(12) { i -> if (i == 0) floatArrayOf(1.25f, -0.5f) else FloatArray(0) }
        val activeDy = Array(12) { i -> if (i == 0) floatArrayOf(-2.0f, 0.75f) else FloatArray(0) }
        val zhDx = Array(12) { floatArrayOf(1.0f) }
        val zhDy = Array(12) { floatArrayOf(-1.5f) }
        val orig = TouchBiasCalibrationSection.CalibrationSessionSnapshot(
            activeIsEn = true,
            zhDone = true,
            enDone = false,
            activeStepIdx = 1,
            activeSteps = steps,
            activeSamples = activeDx to activeDy,
            zhSamples = zhDx to zhDy,
            enSamples = null,
        )
        val encoded = TouchBiasCalibrationSection.encodeCalibrationSnapshot(orig)
        val decoded = TouchBiasCalibrationSection.decodeCalibrationSnapshot(encoded)
        assertTrue(decoded != null)
        decoded!!
        assertEquals(true, decoded.activeIsEn)
        assertEquals(true, decoded.zhDone)
        assertEquals(false, decoded.enDone)
        assertEquals(1, decoded.activeStepIdx)
        assertEquals(steps, decoded.activeSteps)
        assertEquals(1.25f, decoded.activeSamples.first[0][0], 0.001f)
        assertEquals(-0.5f, decoded.activeSamples.first[0][1], 0.001f)
        assertEquals(-1.5f, decoded.zhSamples!!.second[5][0], 0.001f)
        assertEquals(null, decoded.enSamples)

        // Corrupt / out-of-range / wrong-version inputs must return null safely
        assertEquals(null, TouchBiasCalibrationSection.decodeCalibrationSnapshot(null))
        assertEquals(null, TouchBiasCalibrationSection.decodeCalibrationSnapshot("v2|bad"))
        assertEquals(null, TouchBiasCalibrationSection.decodeCalibrationSnapshot(encoded.replace("v1|1|", "v1|9|")))
        assertEquals(null, TouchBiasCalibrationSection.decodeCalibrationSnapshot(encoded.replace("|1|0:1:", "|9|0:1:")))
    }
}

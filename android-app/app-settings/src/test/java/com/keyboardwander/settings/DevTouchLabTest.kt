package com.keyboardwander.settings

import com.keyboardwander.ipc.DevTouchLabContract
import com.keyboardwander.ipc.DevTouchLabContract.LayoutKeyGeom
import com.keyboardwander.ipc.DevTouchLabContract.LayoutSnapshot
import com.keyboardwander.ipc.DevTouchLabContract.TouchEventRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class DevTouchLabTest {

    @Test
    fun corpusCoversAll37BopomofoAllTonesAndAll26EnglishLetters() {
        val coveredZh = HashSet<Int>()
        for (e in DevTouchLabCorpus.ZH_ENTRIES) {
            val codes = DevTouchLabCorpus.bopomofoToDaqianCodes(e.bopomofo)
            assertTrue("Zhuyin entry '${e.word}' produced empty codes", codes.isNotEmpty())
            coveredZh.addAll(codes)
        }
        for ((sym, code) in DevTouchLabCorpus.BOPOMOFO_TO_DAQIAN) {
            assertTrue("Missing Bopomofo symbol '$sym' in ZH_ENTRIES", code in coveredZh)
        }
        assertTrue("Missing 1st-tone space in ZH_ENTRIES", ' '.code in coveredZh)

        val enLetterCounts = HashMap<Char, Int>()
        for (w in DevTouchLabCorpus.EN_ENTRIES) {
            for (ch in w.lowercase()) {
                if (ch in 'a'..'z') enLetterCounts[ch] = (enLetterCounts[ch] ?: 0) + 1
            }
        }
        for (ch in 'a'..'z') {
            val cnt = enLetterCounts[ch] ?: 0
            assertTrue("Letter '$ch' under-represented ($cnt < 5)", cnt >= 5)
        }

        // Unlimited generator works continuously and respects mixed 3-ZH / 2-EN cadence
        val gen = DevTouchLabCorpus.PromptGenerator(DevTouchLabCorpus.LabMode.MIXED, Random(7))
        val langs = (0 until 10).map { gen.nextPrompt().lang }
        assertEquals(6, langs.count { it == DevTouchLabCorpus.PromptLang.ZH })
        assertEquals(4, langs.count { it == DevTouchLabCorpus.PromptLang.EN })
    }

    private fun buildSyntheticDaqianLayout(density: Float = 3f): LayoutSnapshot {
        val gridLabels = arrayOf(
            arrayOf("ㄅ" to '1', "ㄉ" to '2', "ˇ" to '3', "ˋ" to '4', "ㄓ" to '5', "ˊ" to '6', "˙" to '7', "ㄚ" to '8', "ㄞ" to '9', "ㄢ" to '0'),
            arrayOf("ㄆ" to 'q', "ㄊ" to 'w', "ㄍ" to 'e', "ㄐ" to 'r', "ㄔ" to 't', "ㄗ" to 'y', "ㄧ" to 'u', "ㄛ" to 'i', "ㄟ" to 'o', "ㄣ" to 'p'),
            arrayOf("ㄇ" to 'a', "ㄋ" to 's', "ㄎ" to 'd', "ㄑ" to 'f', "ㄕ" to 'g', "ㄘ" to 'h', "ㄨ" to 'j', "ㄜ" to 'k', "ㄠ" to 'l', "ㄤ" to ';'),
            arrayOf("ㄈ" to 'z', "ㄌ" to 'x', "ㄏ" to 'c', "ㄒ" to 'v', "ㄖ" to 'b', "ㄙ" to 'n', "ㄩ" to 'm', "ㄝ" to ',', "ㄡ" to '.', "ㄥ" to '/'),
        )
        val kbW = 1080f
        val rowH = 144f // 48 dp at density 3
        val rowGap = 15f // 5 dp
        val keyGap = 9f // 3 dp
        val keyW = (kbW - 15f - keyGap * 9f) / 10f
        val keys = ArrayList<LayoutKeyGeom>(45)
        var idx = 0
        for (r in 0 until 4) {
            val top = 12f + r * (rowH + rowGap)
            for (c in 0 until 10) {
                val left = 7.5f + c * (keyW + keyGap)
                val (lbl, ch) = gridLabels[r][c]
                // Simulate CornerLegendLayoutMath pushing main glyph down +2.5 dp (7.5 px)
                keys.add(
                    LayoutKeyGeom(
                        index = idx++,
                        label = lbl,
                        code = ch.code,
                        action = "CHAR",
                        row = r,
                        col = c,
                        left = left,
                        top = top,
                        right = left + keyW,
                        bottom = top + rowH,
                        visCx = left + keyW * 0.45f,
                        visCy = top + rowH * 0.5f + 2.5f * density,
                        isFunc = false,
                    ),
                )
            }
        }
        val r4Top = 12f + 4 * (rowH + rowGap)
        keys.add(
            LayoutKeyGeom(
                index = idx++,
                label = "空白 / 一聲",
                code = ' '.code,
                action = "SPACE",
                row = 4,
                col = 3,
                left = 260f,
                top = r4Top,
                right = 680f,
                bottom = r4Top + rowH,
                visCx = 470f,
                visCy = r4Top + rowH * 0.5f,
                isFunc = false,
            ),
        )
        keys.add(
            LayoutKeyGeom(
                index = idx++,
                label = "⌫",
                code = 0,
                action = "BACKSPACE",
                row = 4,
                col = 6,
                left = 800f,
                top = r4Top,
                right = 930f,
                bottom = r4Top + rowH,
                visCx = 865f,
                visCy = r4Top + rowH * 0.5f,
                isFunc = true,
            ),
        )
        return LayoutSnapshot(
            layoutSeq = 1,
            mode = "DAQIAN_41",
            kbW = kbW,
            kbH = r4Top + rowH + 12f,
            rowH = rowH,
            density = density,
            rowCount = 5,
            hasNumberRow = false,
            keyGapDp = 3,
            rowGapDp = 5,
            heightPercent = 100,
            keys = keys,
        )
    }

    @Test
    fun analyzerDetectsDownwardBiasAndWhatIfReplayDemonstratesRecovery() {
        val density = 3f
        val layout = buildSyntheticDaqianLayout(density)
        val keyByCode = layout.keys.filter { it.action == "CHAR" || it.action == "SPACE" }.associateBy { it.code }
        val bsKey = layout.keys.first { it.action == "BACKSPACE" }

        // Simulate a user whose thumb systematically lands BELOW target keys:
        // Row 0..2: systematically +21 dp down on half of taps (crossing into the key below -> S mis-tap!)
        // and +4 dp down on hits. Because a single global/per-row upward shift rescues the boundary mis-taps,
        // M1/M2/M3 LOO replay must dramatically beat M0!
        val events = ArrayList<TouchEventRecord>()
        val attempts = ArrayList<DevTouchLabAnalyzer.PromptAttempt>()
        val rng = Random(123)
        var seq = 1
        var ts = 1_700_000_000_000L

        val sampleWords = DevTouchLabCorpus.ZH_ENTRIES.take(24)
        for ((pIdx, entry) in sampleWords.withIndex()) {
            val codes = DevTouchLabCorpus.bopomofoToDaqianCodes(entry.bopomofo)
            val startTs = ts
            for (code in codes) {
                val intended = keyByCode[code] ?: continue
                // Systematic downward shift: +5.0 dp on normal hits; on 28% of Row 0..2 taps,
                // finger overshoots past the gap midpoint (26.5 dp) to +27.5 dp -> crosses into key directly below!
                // A global upward compensation (~ -5 dp) pulls +27.5 dp back to +22.5 dp (inside intended key!).
                val isHeavySlip = intended.row <= 2 && rng.nextFloat() < 0.28f
                val downDyDp = if (isHeavySlip) 27.5f else (4.5f + (rng.nextFloat() - 0.5f) * 2.0f)
                val downDxDp = (rng.nextFloat() - 0.5f) * 2.0f
                // Only keep slips within realistic boundary overshoot (~26.5 dp at 48dp key height = ~2.5 dp past lower border)
                val rawX = intended.geomCx + downDxDp * density
                val rawY = intended.geomCy + downDyDp * density
                val hitIdx = DevTouchLabAnalyzer.replayHitKeyIndex(layout, rawX, rawY)
                val actual = layout.keys.first { it.index == hitIdx }

                events.add(
                    TouchEventRecord(
                        seq = seq++,
                        tsMs = ts,
                        layoutSeq = 1,
                        mode = "DAQIAN_41",
                        actionName = actual.action,
                        keyLabel = actual.label,
                        keyCode = actual.code,
                        keyIndex = actual.index,
                        keyRow = actual.row,
                        keyCol = actual.col,
                        rawDownX = rawX,
                        rawDownY = rawY,
                        rawUpX = rawX,
                        rawUpY = rawY - 1.5f * density,
                        effX = rawX,
                        effY = rawY,
                        keyLeft = actual.left,
                        keyTop = actual.top,
                        keyRight = actual.right,
                        keyBottom = actual.bottom,
                        visCx = actual.visCx,
                        visCy = actual.visCy,
                        touchMajorPx = 26f,
                        touchMinorPx = 20f,
                        holdMs = 55L,
                        dragDistPx = 4.5f,
                        wasRetargeted = false,
                        wasGapFallback = false,
                        kbW = layout.kbW,
                        kbH = layout.kbH,
                        rowH = layout.rowH,
                        density = density,
                    ),
                )
                ts += 90L

                // If user slipped into the row below, simulate hitting Backspace and then hitting the intended key!
                if (actual.index != intended.index) {
                    events.add(
                        TouchEventRecord(
                            seq = seq++,
                            tsMs = ts,
                            layoutSeq = 1,
                            mode = "DAQIAN_41",
                            actionName = "BACKSPACE",
                            keyLabel = "⌫",
                            keyCode = 0,
                            keyIndex = bsKey.index,
                            keyRow = bsKey.row,
                            keyCol = bsKey.col,
                            rawDownX = bsKey.geomCx,
                            rawDownY = bsKey.geomCy,
                            rawUpX = bsKey.geomCx,
                            rawUpY = bsKey.geomCy,
                            effX = bsKey.geomCx,
                            effY = bsKey.geomCy,
                            keyLeft = bsKey.left,
                            keyTop = bsKey.top,
                            keyRight = bsKey.right,
                            keyBottom = bsKey.bottom,
                            visCx = bsKey.visCx,
                            visCy = bsKey.visCy,
                            touchMajorPx = 24f,
                            touchMinorPx = 18f,
                            holdMs = 45L,
                            dragDistPx = 1f,
                            wasRetargeted = false,
                            wasGapFallback = false,
                            kbW = layout.kbW,
                            kbH = layout.kbH,
                            rowH = layout.rowH,
                            density = density,
                        ),
                    )
                    ts += 80L
                    val fixY = intended.geomCy + 3.0f * density
                    events.add(
                        TouchEventRecord(
                            seq = seq++,
                            tsMs = ts,
                            layoutSeq = 1,
                            mode = "DAQIAN_41",
                            actionName = intended.action,
                            keyLabel = intended.label,
                            keyCode = intended.code,
                            keyIndex = intended.index,
                            keyRow = intended.row,
                            keyCol = intended.col,
                            rawDownX = intended.geomCx,
                            rawDownY = fixY,
                            rawUpX = intended.geomCx,
                            rawUpY = fixY - 1f * density,
                            effX = intended.geomCx,
                            effY = fixY,
                            keyLeft = intended.left,
                            keyTop = intended.top,
                            keyRight = intended.right,
                            keyBottom = intended.bottom,
                            visCx = intended.visCx,
                            visCy = intended.visCy,
                            touchMajorPx = 24f,
                            touchMinorPx = 18f,
                            holdMs = 50L,
                            dragDistPx = 2f,
                            wasRetargeted = false,
                            wasGapFallback = false,
                            kbW = layout.kbW,
                            kbH = layout.kbH,
                            rowH = layout.rowH,
                            density = density,
                        ),
                    )
                    ts += 90L
                }
            }
            attempts.add(
                DevTouchLabAnalyzer.PromptAttempt(
                    promptId = pIdx + 1,
                    lang = DevTouchLabCorpus.PromptLang.ZH,
                    targetText = entry.word,
                    expectedCodes = codes,
                    startTsMs = startTs,
                    endTsMs = ts,
                    submittedText = entry.word,
                ),
            )
            ts += 200L
        }

        val session = DevTouchLabContract.ParsedSession(layouts = mapOf(1 to layout), events = events)
        val report = DevTouchLabAnalyzer.analyze(session, attempts)

        assertTrue("Expected >= 100 aligned taps, got ${report.totalAlignedTaps}", report.totalAlignedTaps >= 100)
        assertTrue("Expected Backspace corrections captured, got ${report.backspaceCorrectionCount}", report.backspaceCorrectionCount >= 10)
        assertTrue("Expected downward mis-taps to dominate (>= 80%), got ${report.downwardMisTapSharePct}", report.downwardMisTapSharePct >= 80f)
        assertTrue("Expected positive meanGeomDyDp (finger lands below), got ${report.meanGeomDyDp}", report.meanGeomDyDp > 3f)
        assertTrue("Expected positive meanGeomDyPctKeyH, got ${report.meanGeomDyPctKeyH}", report.meanGeomDyPctKeyH > 6f)
        assertTrue("Visual glyph error should be smaller than geom error", report.meanVisDyDp < report.meanGeomDyDp - 1.5f)
        assertTrue("Visual glyph % keyH should be smaller than geom % keyH", report.meanVisDyPctKeyH < report.meanGeomDyPctKeyH)

        val m0 = report.replayModels.first { it.id == "M0_CURRENT" }
        val m1 = report.replayModels.first { it.id == "M1_GLOBAL" }
        val m4 = report.replayModels.first { it.id == "M4_CTX" }
        assertTrue("Global upward LOO compensation must cut mis-taps (${m1.misTapPct}% < ${m0.misTapPct}%)", m1.misTapPct < m0.misTapPct)
        assertTrue("Context gravity M4 must be <= best geometric model (${m4.misTapPct}% <= ${m1.misTapPct}%)", m4.misTapPct <= m1.misTapPct + 0.01f)

        // Recommended TouchBias must suggest NEGATIVE Y (upward compensation)
        val rec = report.recommendedTouchBias
        assertNotNull(rec)
        assertTrue("Recommended left Y must be negative (upward), got ${rec!!.avgLeftYHalfDp}", rec.avgLeftYHalfDp < 0)
        assertTrue("Recommended right Y must be negative (upward), got ${rec.avgRightYHalfDp}", rec.avgRightYHalfDp < 0)

        // Export JSON contains schema + all required sections including % keyH and recommendedMode
        val json = report.toExportJson()
        assertTrue(json.contains("\"schema\": \"dev-touch-lab-report-v1\""))
        assertTrue(json.contains("\"meanGeomDyPctKeyH\""))
        assertTrue(json.contains("\"neighborDirCounts\""))
        assertTrue(json.contains("\"replayModels\""))
        assertTrue(json.contains("\"recommendedGrid3x4HalfDp\""))
        assertTrue(json.contains("\"recommendedMode\": \"four_axis_row_gradient\""))
        assertTrue("Uniform bias must prefer 4-axis+gradient over sparse 12-zone grid", report.recommendedUseFourAxisGradient)
    }

    @Test
    fun englishSequenceAlignment_detectsUnbackspacedNeighborMisTap() {
        val density = 3f
        // Simple 2-row English subset: q/w/e/r/t on row 0, a/s/d/f/g on row 1
        val keys = listOf(
            LayoutKeyGeom(0, "q", 'q'.code, "CHAR", 0, 0, 10f, 10f, 110f, 150f, 60f, 86f, false),
            LayoutKeyGeom(1, "w", 'w'.code, "CHAR", 0, 1, 120f, 10f, 220f, 150f, 170f, 86f, false),
            LayoutKeyGeom(2, "e", 'e'.code, "CHAR", 0, 2, 230f, 10f, 330f, 150f, 280f, 86f, false),
            LayoutKeyGeom(3, "a", 'a'.code, "CHAR", 1, 0, 10f, 165f, 110f, 305f, 60f, 241f, false),
            LayoutKeyGeom(4, "s", 's'.code, "CHAR", 1, 1, 120f, 165f, 220f, 305f, 170f, 241f, false),
            LayoutKeyGeom(5, "d", 'd'.code, "CHAR", 1, 2, 230f, 165f, 330f, 305f, 280f, 241f, false),
        )
        val layout = LayoutSnapshot(
            layoutSeq = 1,
            mode = "QWERTY_EN",
            kbW = 350f,
            kbH = 320f,
            rowH = 140f,
            density = density,
            rowCount = 2,
            hasNumberRow = false,
            keyGapDp = 3,
            rowGapDp = 5,
            heightPercent = 100,
            keys = keys,
        )
        fun mkEv(seq: Int, ts: Long, k: LayoutKeyGeom, rx: Float, ry: Float) = TouchEventRecord(
            seq = seq, tsMs = ts, layoutSeq = 1, mode = "QWERTY_EN", actionName = "CHAR",
            keyLabel = k.label, keyCode = k.code, keyIndex = k.index, keyRow = k.row, keyCol = k.col,
            rawDownX = rx, rawDownY = ry, rawUpX = rx, rawUpY = ry, effX = rx, effY = ry,
            keyLeft = k.left, keyTop = k.top, keyRight = k.right, keyBottom = k.bottom,
            visCx = k.visCx, visCy = k.visCy, touchMajorPx = 20f, touchMinorPx = 18f,
            holdMs = 50L, dragDistPx = 1f, wasRetargeted = false, wasGapFallback = false,
            kbW = layout.kbW, kbH = layout.kbH, rowH = layout.rowH, density = density,
        )
        // Intended "we" -> user actually hit 's' (directly below 'w') then 'e'
        val events = listOf(
            mkEv(1, 1000L, keys[4], 170f, 162f), // hit 's' (below 'w')
            mkEv(2, 1100L, keys[2], 280f, 88f),  // hit 'e'
        )
        val attempts = listOf(
            DevTouchLabAnalyzer.PromptAttempt(
                promptId = 1,
                lang = DevTouchLabCorpus.PromptLang.EN,
                targetText = "we",
                expectedCodes = listOf('w'.code, 'e'.code),
                startTsMs = 900L,
                endTsMs = 1200L,
                submittedText = "se",
            ),
        )
        val report = DevTouchLabAnalyzer.analyze(
            DevTouchLabContract.ParsedSession(mapOf(1 to layout), events),
            attempts,
        )
        assertEquals(2, report.totalAlignedTaps)
        assertEquals(1, report.misTapCount)
        assertEquals(1, report.dirCounts[DevTouchLabAnalyzer.NeighborDir.S])
        assertEquals(100f, report.downwardMisTapSharePct, 0.1f)
        assertEquals("w", report.topConfusions.first().intendedLabel)
        assertEquals("s", report.topConfusions.first().actualLabel)
    }
}

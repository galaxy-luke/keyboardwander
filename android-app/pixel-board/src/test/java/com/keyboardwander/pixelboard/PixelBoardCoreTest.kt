package com.keyboardwander.pixelboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PixelBoardCoreTest {

    @Test
    fun starterAssetContainsExactSixPresetsAndMatchesSharedSource() {
        val asset = File("src/main/assets/${PixelBoardLimits.BUILTIN_ASSET_PATH}")
        assertTrue("Starter asset missing at ${asset.absolutePath}", asset.isFile)
        val shared = File("../../shared/pixel-board/packs/classic-v1.kwpixel.json")
        assertTrue("Shared starter pack missing at ${shared.absolutePath}", shared.isFile)
        assertEquals("Android asset drifted from shared pack", shared.readText(Charsets.UTF_8), asset.readText(Charsets.UTF_8))
        val parsed = PixelPackParser.parse(asset.readText(Charsets.UTF_8))
        assertNull(parsed.error, parsed.error)
        val pack = parsed.pack!!
        assertEquals(6, pack.items.size)
        assertEquals(
            listOf("pony", "taiwan", "xmas_tree", "duck", "scooter", "zelda_triforce"),
            pack.items.map { it.id },
        )
        assertEquals(
            listOf("小馬", "台灣", "聖誕樹", "小鴨", "機車", "薩爾達(三角形)"),
            pack.items.map { it.name },
        )
    }

    @Test
    fun triggerMatcherMatchesLongestSuffixAndRespectsBlockedFlag() {
        val asset = File("src/main/assets/${PixelBoardLimits.BUILTIN_ASSET_PATH}")
        val pack = PixelPackParser.parse(asset.readText(Charsets.UTF_8)).pack!!
        val matcher = PixelTriggerMatcher(pack.items)

        assertEquals("taiwan", matcher.matchTail("我愛台灣", blocked = false)?.id)
        assertEquals("xmas_tree", matcher.matchTail("今年聖誕樹", blocked = false)?.id)
        assertEquals("pony", matcher.matchTail("可愛小馬", blocked = false)?.id)
        assertEquals("duck", matcher.matchTail("黃色小鴨", blocked = false)?.id)
        assertEquals("scooter", matcher.matchTail("騎機車", blocked = false)?.id)
        assertEquals("zelda_triforce", matcher.matchTail("想玩薩爾達", blocked = false)?.id)
        assertEquals("zelda_triforce", matcher.matchTail("三角形", blocked = false)?.id)
        assertEquals("zelda_triforce", matcher.matchTail("Play Zelda", blocked = false)?.id)

        assertNull(matcher.matchTail("台灣", blocked = true))
        assertNull(matcher.matchTail("薩爾達", blocked = true))
        assertNull(matcher.matchTail("完全沒關係", blocked = false))
    }

    @Test
    fun secretUnlockCodeMatchesExactSequenceOnlyWhenAllowed() {
        val m = PixelSecretCodeMatcher()
        val seq = "*7533967#"
        for (i in 0 until seq.lastIndex) {
            assertFalse("Premature match at index $i", m.onNumericSymbolKey(seq[i].toString(), allowed = true))
        }
        assertTrue(m.onNumericSymbolKey("#", allowed = true))
        assertEquals(8, m.prefixDeleteCount)
        assertEquals("*7533967", m.secretPrefix)

        for (ch in seq) {
            assertFalse(m.onNumericSymbolKey(ch.toString(), allowed = false))
        }

        for (ch in "*753396") {
            assertFalse(m.onNumericSymbolKey(ch.toString(), allowed = true))
        }
        assertFalse(m.onNumericSymbolKey("8", allowed = true))
        m.onBackspace()
        assertFalse(m.onNumericSymbolKey("7", allowed = true))
        assertTrue(m.onNumericSymbolKey("#", allowed = true))
    }

    @Test
    fun parserStrictlyEnforcesSchemaParity() {
        val baseItem = """"id":"x","name":"X","triggers":["x"],"cols":3,"rows":3,"frames":[["...",".#.","..."]]"""
        fun wrap(itemExtra: String = "", rootExtra: String = "", triggers: String = """["x"]"""): String {
            val item = baseItem.replace(""""triggers":["x"]""", """"triggers":$triggers""") + itemExtra
            return """{"schema":"kw-pixel-v1","pack_id":"ok-pack","version":"1.0.0","title":"OK"$rootExtra,"items":[{$item}]}"""
        }

        assertNull(PixelPackParser.parse(wrap()).error)
        assertNotNull(PixelPackParser.parse(wrap(rootExtra = ""","extra":1""")).error)
        assertNotNull(PixelPackParser.parse(wrap(itemExtra = ""","extra":1""")).error)
        assertNotNull(PixelPackParser.parse(wrap(itemExtra = ""","category":"unknown"""")).error)
        assertNotNull(PixelPackParser.parse(wrap(itemExtra = ""","category":" custom """")).error)
        assertNotNull(PixelPackParser.parse(wrap().replace(""""pack_id":"ok-pack"""", """"pack_id":" ok-pack"""")).error)
        assertNotNull(PixelPackParser.parse(wrap().replace(""""version":"1.0.0"""", """"version":"1.0.0 """")).error)
        assertNotNull(PixelPackParser.parse(wrap().replace(""""title":"OK"""", """"title":" OK"""")).error)
        assertNotNull(PixelPackParser.parse(wrap().replace(""""id":"x"""", """"id":"x """")).error)
        assertNotNull(PixelPackParser.parse(wrap().replace(""""name":"X"""", """"name":" X"""")).error)
        assertNotNull(PixelPackParser.parse(wrap(itemExtra = ""","fps":99""")).error)
        assertNotNull(PixelPackParser.parse(wrap(itemExtra = ""","duration_ms":100""")).error)
        assertNotNull(PixelPackParser.parse(wrap(itemExtra = ""","loop":"yes"""")).error)
        assertNotNull(PixelPackParser.parse(wrap(itemExtra = ""","pixel_style":"neon"""")).error)
        assertNotNull(PixelPackParser.parse(wrap(triggers = """["dup","dup"]""")).error)
        assertNotNull(PixelPackParser.parse(wrap(triggers = """[" padded"]""")).error)
        assertNotNull(PixelPackParser.parse(wrap(triggers = """["padded "]""")).error)
        assertNotNull(
            PixelPackParser.parse(
                """{"schema":"kw-pixel-v1","pack_id":"bad-pack","version":"1.0.0","title":"Bad",
                   "items":[{"id":"x","name":"X","triggers":["x"],"cols":3,"rows":3,"frames":[["...",".X.","..."]]}]}""",
            ).error,
        )
        assertNotNull(
            PixelPackParser.parse(
                """{"schema":"kw-pixel-v1","pack_id":"bad-pack","version":"1.0.0","title":"Bad",
                   "items":[{"id":"x","name":"X","triggers":["x"],"cols":3,"rows":3,"frames":[["...","..","..."]]}]}""",
            ).error,
        )
    }

    @Test
    fun keycapFrameStateTracksCrtOpenSteadyCloseAndVariants() {
        val openDot = PixelKeycapRenderer.computeFrameState(
            elapsedMs = 15L, durationMs = 2000L, fps = 4, frameCount = 3, loop = true,
        )
        assertNotNull(openDot)
        assertEquals(PixelKeycapRenderer.TransitionPhase.OPEN_DOT, openDot!!.phase)
        assertEquals(0f, openDot.contentAlpha, 0.001f)
        assertTrue(openDot.beamAlpha > 0.35f)

        val openLine = PixelKeycapRenderer.computeFrameState(
            elapsedMs = 90L, durationMs = 2000L, fps = 4, frameCount = 3, loop = true,
        )
        assertNotNull(openLine)
        assertEquals(PixelKeycapRenderer.TransitionPhase.OPEN_LINE, openLine!!.phase)
        assertTrue(openLine.scaleX > 0.1f && openLine.scaleY < 0.1f)

        val openExpand = PixelKeycapRenderer.computeFrameState(
            elapsedMs = 180L, durationMs = 2000L, fps = 4, frameCount = 3, loop = true,
        )
        assertNotNull(openExpand)
        assertEquals(PixelKeycapRenderer.TransitionPhase.OPEN_EXPAND, openExpand!!.phase)
        assertEquals(1f, openExpand.scaleX, 0.001f)
        assertTrue(openExpand.scaleY > 0.2f && openExpand.contentAlpha > 0.35f)

        val steady = PixelKeycapRenderer.computeFrameState(
            elapsedMs = 1230L, durationMs = 2000L, fps = 4, frameCount = 3, loop = true,
        )
        assertNotNull(steady)
        assertEquals(PixelKeycapRenderer.TransitionPhase.STEADY, steady!!.phase)
        assertEquals(1, steady.frameIndex) // (1230 - 230) = 1000ms -> 4 % 3 = 1
        assertEquals(1f, steady.contentAlpha, 0.001f)
        assertEquals(0f, steady.beamAlpha, 0.001f)

        val closeLine = PixelKeycapRenderer.computeFrameState(
            elapsedMs = 1820L, durationMs = 2000L, fps = 4, frameCount = 3, loop = true,
        )
        assertNotNull(closeLine)
        assertEquals(PixelKeycapRenderer.TransitionPhase.CLOSE_LINE, closeLine!!.phase)
        assertTrue(closeLine.scaleY < 1f && closeLine.beamAlpha > 0f)

        val closeShrink = PixelKeycapRenderer.computeFrameState(
            elapsedMs = 1910L, durationMs = 2000L, fps = 4, frameCount = 3, loop = true,
        )
        assertNotNull(closeShrink)
        assertEquals(PixelKeycapRenderer.TransitionPhase.CLOSE_DOT_SHRINK, closeShrink!!.phase)
        assertTrue(closeShrink.scaleX < 1f && closeShrink.beamAlpha > 0.9f)

        val closeFade = PixelKeycapRenderer.computeFrameState(
            elapsedMs = 1980L, durationMs = 2000L, fps = 4, frameCount = 3, loop = true,
        )
        assertNotNull(closeFade)
        assertEquals(PixelKeycapRenderer.TransitionPhase.CLOSE_DOT_FADE, closeFade!!.phase)
        assertTrue(closeFade.beamAlpha in 0f..1f)

        // Persistent mode stays in STEADY even after 5 minutes (0 allocations, never expires on timer)
        val persistentSteady = PixelKeycapRenderer.computeFrameState(
            elapsedMs = 300_000L,
            durationMs = Long.MAX_VALUE,
            fps = 4,
            frameCount = 3,
            loop = true,
            persistent = true,
        )
        assertNotNull(persistentSteady)
        assertEquals(PixelKeycapRenderer.TransitionPhase.STEADY, persistentSteady!!.phase)
        assertEquals(1f, persistentSteady.contentAlpha, 0.001f)

        assertNull(
            PixelKeycapRenderer.computeFrameState(
                elapsedMs = 2000L, durationMs = 2000L, fps = 4, frameCount = 3, loop = true,
            ),
        )

        // Verify optional en_variant parsing & fallback
        val withEnJson = """{"schema":"kw-pixel-v1","pack_id":"en-pack","version":"1.0.0","title":"EN",
            "items":[{"id":"pony","name":"小馬","triggers":["小馬"],"cols":3,"rows":3,"duration_ms":6000,
            "frames":[["...",".#.","..."]],
            "en_variant":{"cols":6,"rows":3,"frames":[["......","..##..","......"]]}}]}"""
        val parsed = PixelPackParser.parse(withEnJson)
        assertNull(parsed.error, parsed.error)
        val item = parsed.pack!!.items.first()
        assertEquals(3, item.resolveGrid(isEnglishSpace = false).cols)
        assertEquals(6, item.resolveGrid(isEnglishSpace = true).cols)

        val noEnJson = """{"schema":"kw-pixel-v1","pack_id":"zh-pack","version":"1.0.0","title":"ZH",
            "items":[{"id":"pony","name":"小馬","triggers":["小馬"],"cols":3,"rows":3,
            "frames":[["...",".#.","..."]]}]}"""
        val parsedZhOnly = PixelPackParser.parse(noEnJson).pack!!.items.first()
        assertEquals(3, parsedZhOnly.resolveGrid(isEnglishSpace = true).cols)
    }

    @Test
    fun channelSwitchClosesPreviousItemThenOpensLatestAndRespectsSpaceCancel() {
        fun item(id: String): PixelItem = PixelItem(
            id = id,
            name = id,
            category = "custom",
            triggers = listOf(id),
            cols = 3,
            rows = 3,
            fps = 4,
            durationMs = 2000,
            loop = true,
            style = PixelRenderStyle.LCD_SQUARE,
            frames = listOf(PixelFrame(listOf("...", ".#.", "..."))),
        )

        val renderer = PixelKeycapRenderer(density = 1f)
        val a = item("taiwan")
        val b = item("pony")
        val c = item("duck")

        // 1. First persistent item starts immediately
        renderer.play(a, nowUptimeMs = 1000L, durationOverrideMs = PixelBoardLimits.PERSISTENT_DURATION_MS)
        assertEquals("taiwan", renderer.activeItemIdForTest())
        assertTrue(renderer.isPersistentActive())
        assertFalse(renderer.isChannelSwitchingForTest())

        // 2. Second item triggers quick CRT close (~190ms) while keeping A visible
        renderer.play(b, nowUptimeMs = 1500L, durationOverrideMs = PixelBoardLimits.PERSISTENT_DURATION_MS)
        assertEquals("taiwan", renderer.activeItemIdForTest())
        assertTrue(renderer.isChannelSwitchingForTest())
        assertTrue(renderer.isPersistentActive())
        assertEquals("playing", renderer.snapshotStats(1550L).stateCode)
        assertTrue(renderer.nextTickDelayMs(1550L) in 1L..PixelKeycapRenderer.CRT_TICK_MS)

        // 3. Rapid third item overwrites pending target without resetting close timer (no queue buildup)
        renderer.play(c, nowUptimeMs = 1580L, durationOverrideMs = PixelBoardLimits.PERSISTENT_DURATION_MS)
        assertEquals("taiwan", renderer.activeItemIdForTest())
        assertTrue(renderer.isChannelSwitchingForTest())

        // 4. Right before 190ms completes, still closing A
        assertTrue(renderer.isActive(1689L))
        assertEquals("taiwan", renderer.activeItemIdForTest())

        // 5. At 190ms, promotes straight to latest item C in persistent mode
        assertTrue(renderer.isActive(1690L))
        assertEquals("duck", renderer.activeItemIdForTest())
        assertFalse(renderer.isChannelSwitchingForTest())
        assertTrue(renderer.isPersistentActive())
        assertEquals(3L, renderer.snapshotStats(1700L).triggerCount)

        // 6. Channel switch followed by Space tap cancels pending persistent item and finishes closing cleanly
        renderer.play(a, nowUptimeMs = 2000L, durationOverrideMs = PixelBoardLimits.PERSISTENT_DURATION_MS)
        assertTrue(renderer.isChannelSwitchingForTest())
        assertTrue(renderer.requestGracefulClose(2050L))
        assertFalse(renderer.isChannelSwitchingForTest())
        assertFalse(renderer.isPersistentActive())
        assertFalse(renderer.isActive(2000L + PixelKeycapRenderer.CHANNEL_SWITCH_CLOSE_MS))
        assertNull(renderer.activeItemIdForTest())
    }
}

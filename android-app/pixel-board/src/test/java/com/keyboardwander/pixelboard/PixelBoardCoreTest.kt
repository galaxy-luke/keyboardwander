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
    fun keycapFrameStateTracksLoopingFadeAndExpiry() {
        val start = PixelKeycapRenderer.computeFrameState(
            elapsedMs = 0L, durationMs = 2000L, fps = 4, frameCount = 3, loop = true,
        )
        assertNotNull(start)
        assertEquals(0, start!!.frameIndex)
        assertTrue(start.alpha < 1f)

        val mid = PixelKeycapRenderer.computeFrameState(
            elapsedMs = 1000L, durationMs = 2000L, fps = 4, frameCount = 3, loop = true,
        )
        assertNotNull(mid)
        assertEquals(1, mid!!.frameIndex) // 4 % 3 = 1
        assertEquals(1f, mid.alpha, 0.001f)

        val nonLoop = PixelKeycapRenderer.computeFrameState(
            elapsedMs = 1500L, durationMs = 2000L, fps = 4, frameCount = 3, loop = false,
        )
        assertNotNull(nonLoop)
        assertEquals(2, nonLoop!!.frameIndex) // clamped to last frame

        val fadeOut = PixelKeycapRenderer.computeFrameState(
            elapsedMs = 1910L, durationMs = 2000L, fps = 4, frameCount = 3, loop = true,
        )
        assertNotNull(fadeOut)
        assertTrue(fadeOut!!.alpha < 1f && fadeOut.alpha > 0f)

        assertNull(
            PixelKeycapRenderer.computeFrameState(
                elapsedMs = 2000L, durationMs = 2000L, fps = 4, frameCount = 3, loop = true,
            ),
        )
    }
}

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
    fun starterAssetContainsExactSixPresetsAndValidSchema() {
        val asset = File("src/main/assets/${PixelBoardLimits.BUILTIN_ASSET_PATH}")
        assertTrue("Starter asset missing at ${asset.absolutePath}", asset.isFile)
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

        // Blocked (password / armor / incognito) must NEVER trigger.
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

        // Typing code while blocked (password / armor) must NOT trigger.
        for (ch in seq) {
            assertFalse(m.onNumericSymbolKey(ch.toString(), allowed = false))
        }

        // Backspace trims buffer cleanly.
        for (ch in "*753396") {
            assertFalse(m.onNumericSymbolKey(ch.toString(), allowed = true))
        }
        assertFalse(m.onNumericSymbolKey("8", allowed = true))
        m.onBackspace()
        assertFalse(m.onNumericSymbolKey("7", allowed = true))
        assertTrue(m.onNumericSymbolKey("#", allowed = true))
    }

    @Test
    fun parserRejectsInvalidCharsAndOutOfBoundsGrid() {
        val badChar = """
            {"schema":"kw-pixel-v1","pack_id":"bad-pack","version":"1.0.0","title":"Bad",
             "items":[{"id":"x","name":"X","triggers":["x"],"cols":3,"rows":3,"frames":[["...",".X.","..."]]}]}
        """.trimIndent()
        assertNotNull(PixelPackParser.parse(badChar).error)

        val badDims = """
            {"schema":"kw-pixel-v1","pack_id":"bad-pack","version":"1.0.0","title":"Bad",
             "items":[{"id":"x","name":"X","triggers":["x"],"cols":33,"rows":3,"frames":[["..."]]}]}
        """.trimIndent()
        assertNotNull(PixelPackParser.parse(badDims).error)

        val wrongRowLen = """
            {"schema":"kw-pixel-v1","pack_id":"bad-pack","version":"1.0.0","title":"Bad",
             "items":[{"id":"x","name":"X","triggers":["x"],"cols":3,"rows":3,"frames":[["...","..","..."]]}]}
        """.trimIndent()
        assertNotNull(PixelPackParser.parse(wrongRowLen).error)
    }
}

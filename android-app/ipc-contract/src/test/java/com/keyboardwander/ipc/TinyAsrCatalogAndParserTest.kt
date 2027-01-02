package com.keyboardwander.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TinyAsrCatalogAndParserTest {

    private val hex128 = Regex("^[0-9a-f]{128}$")

    @Test
    fun catalogAssets_allPinnedToCommitShaWithValidDualDigests() {
        assertEquals(12, TinyAsrCatalog.PACKS.size)
        val allAssets = listOf(TinyAsrCatalog.SHARED_VAD) + TinyAsrCatalog.PACKS.map { it.asset }
        for (a in allAssets) {
            assertTrue("Must be HTTPS: ${a.url}", a.url.startsWith("https://huggingface.co/TelegramMessenger/TinyASR/resolve/${TinyAsrCatalog.HF_COMMIT_SHA}/models/"))
            assertFalse("Must not use floating main branch: ${a.url}", a.url.contains("/resolve/main/"))
            assertTrue("Expected positive size for ${a.gzFileName}", a.expectedGzBytes > 0L)
            assertTrue("Invalid SHA-512 hex for ${a.gzFileName}", hex128.matches(a.sha512Hex))
            assertTrue("Invalid BLAKE3-512 hex for ${a.gzFileName}", hex128.matches(a.blake3Hex512))
            assertTrue("Expected positive cap for ${a.gzFileName}", a.maxUncompressedBytes > 0L)
        }
    }

    @Test
    fun resolveTargetForSpeechLocale_covers18LanguagesAndCantoneseAndExcludesFilipino() {
        val allInstalled = TinyAsrCatalog.PACKS.map { it.id }.toSet()
        val cases = listOf(
            "zh-TW" to ("zh" to "zh-Hant"),
            "zh-CN" to ("zh" to "zh-Hans"),
            "zh-HK" to ("yue" to "yue"),
            "yue" to ("yue" to "yue"),
            "en-US" to ("en_ru_uk" to "en"),
            "ja-JP" to ("ja" to "ja"),
            "ko-KR" to ("ko" to "ko"),
            "vi-VN" to ("vi" to "vi"),
            "th-TH" to ("th_lo" to "th"),
            "lo-LA" to ("th_lo" to "lo"),
            "id-ID" to ("id_ms" to "id"),
            "ms-MY" to ("id_ms" to "ms"),
            "my-MM" to ("my" to "my"),
            "km-KH" to ("en_km" to "km"),
            "es-ES" to ("en_es_it_pt" to "es"),
            "pt-BR" to ("en_es_it_pt" to "pt"),
            "it-IT" to ("en_es_it_pt" to "it"),
            "fr-FR" to ("fr_de" to "fr"),
            "de-DE" to ("fr_de" to "de"),
            "ru-RU" to ("en_ru_uk" to "ru"),
        )
        for ((loc, expected) in cases) {
            val got = TinyAsrCatalog.resolveTargetForSpeechLocale(loc, allInstalled)
            assertNotNull("Expected match for $loc", got)
            assertEquals("Pack mismatch for $loc", expected.first, got!!.first.id)
            assertEquals("Lang mismatch for $loc", expected.second, got.second)
        }
        assertNull(TinyAsrCatalog.resolveTargetForSpeechLocale("fil-PH", allInstalled))
        assertNull(TinyAsrCatalog.resolveTargetForSpeechLocale("tl-PH", allInstalled))
    }

    @Test
    fun resolveTargetForSpeechLocale_supportsEnglishMultiPackAndBlocksMandarinToCantonese() {
        assertEquals("en_es_it_pt" to "en", TinyAsrCatalog.resolveTargetForSpeechLocale("en-US", setOf("en_es_it_pt"))?.let { it.first.id to it.second })
        assertEquals("en_km" to "en", TinyAsrCatalog.resolveTargetForSpeechLocale("en-US", setOf("en_km"))?.let { it.first.id to it.second })
        // Cantonese-only install MUST NOT silently mis-decode Mandarin locales as Cantonese.
        assertNull(TinyAsrCatalog.resolveTargetForSpeechLocale("zh-TW", setOf("yue")))
        assertNull(TinyAsrCatalog.resolveTargetForSpeechLocale("zh-CN", setOf("yue")))
        assertNull(TinyAsrCatalog.resolveTargetForSpeechLocale("zh-SG", setOf("yue")))
        // Regional Chinese routing checks.
        assertEquals("zh" to "zh-Hans", TinyAsrCatalog.resolveTargetForSpeechLocale("zh-SG", setOf("zh"))?.let { it.first.id to it.second })
        assertEquals("yue" to "yue", TinyAsrCatalog.resolveTargetForSpeechLocale("zh-Hant-HK", setOf("yue", "zh"))?.let { it.first.id to it.second })
        assertEquals("yue" to "yue", TinyAsrCatalog.resolveTargetForSpeechLocale("zh-MO", setOf("yue", "zh"))?.let { it.first.id to it.second })
        assertEquals("yue" to "yue", TinyAsrCatalog.resolveTargetForSpeechLocale("zh-Hant-MO", setOf("yue"))?.let { it.first.id to it.second })
        assertEquals("zh" to "zh-Hant", TinyAsrCatalog.resolveTargetForSpeechLocale("zh-HK", setOf("zh"))?.let { it.first.id to it.second })
        assertNull(TinyAsrCatalog.resolveTargetForSpeechLocale("ja-JP", setOf("zh")))
    }

    @Test
    fun eventParser_handlesJoinSpacesPartialReplaceEouAndCorruptJson() {
        val sample = """
            [
              {"type":"commit","words":[{"text":"你","start":0.1,"end":0.2},{"text":"好","start":0.2,"end":0.3,"join":true},{"text":"。","start":0.3,"end":0.4,"join":true}]},
              {"type":"partial","open":[{"text":"Hello","start":0.5,"end":0.8}],"tail":[{"text":"world","start":0.8,"end":1.1}]},
              {"type":"replace","words":[{"text":"Line1\n","start":0.1,"end":0.5},{"text":"Line2","start":0.6,"end":1.0}]},
              {"type":"eou","at":1.25,"p":0.91}
            ]
        """.trimIndent()
        val evs = TinyAsrEventParser.parseEvents(sample)
        assertEquals(4, evs.size)
        assertEquals(TinyAsrEventParser.ParsedEvent.Commit("你好。"), evs[0])
        assertEquals(TinyAsrEventParser.ParsedEvent.Partial("Hello world"), evs[1])
        assertEquals(TinyAsrEventParser.ParsedEvent.Replace("Line1\nLine2"), evs[2])
        assertEquals(TinyAsrEventParser.ParsedEvent.Eou(1.25, 0.91), evs[3])
        assertTrue(TinyAsrEventParser.parseEvents("").isEmpty())
        assertTrue(TinyAsrEventParser.parseEvents("{not-an-array").isEmpty())
    }

    @Test
    fun prefsConstants_acceptTinyAsrAsValidOfflineMode() {
        assertEquals(5, KeyboardWanderPrefs.VOICE_TINYASR)
        assertTrue(KeyboardWanderPrefs.isOfflineVoiceMode(KeyboardWanderPrefs.VOICE_TINYASR))
        assertTrue(KeyboardWanderPrefs.isValidVoiceMode(KeyboardWanderPrefs.VOICE_TINYASR))
    }
}

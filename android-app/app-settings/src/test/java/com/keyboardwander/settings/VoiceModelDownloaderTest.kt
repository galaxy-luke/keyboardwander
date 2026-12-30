package com.keyboardwander.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceModelDownloaderTest {

    @Test
    fun resolveCandidateUrls_preservesPrimaryAndDeduplicatesMirrors() {
        val spec = VoiceModelDownloader.VerifiedFile(
            name = "model.int8.onnx",
            url = "https://huggingface.co/example/model.int8.onnx",
            expectedBytes = 1234L,
            sha512Hex = "ab",
            mirrorUrls = listOf(
                "https://huggingface.co/example/model.int8.onnx",
                "  https://keyboardwander.kiliancraft.com/packs/v1/model.int8.onnx  ",
                "",
                "https://github.com/galaxy-luke/keyboardwander/releases/download/v1/model.int8.onnx",
            ),
        )
        assertEquals(
            listOf(
                "https://huggingface.co/example/model.int8.onnx",
                "https://keyboardwander.kiliancraft.com/packs/v1/model.int8.onnx",
                "https://github.com/galaxy-luke/keyboardwander/releases/download/v1/model.int8.onnx",
            ),
            VoiceModelDownloader.resolveCandidateUrls(spec),
        )
    }

    @Test
    fun isStrictHttpsUrl_acceptsOnlyHttps() {
        assertTrue(VoiceModelDownloader.isStrictHttpsUrl("https://keyboardwander.kiliancraft.com/manifest.json"))
        assertFalse(VoiceModelDownloader.isStrictHttpsUrl("http://keyboardwander.kiliancraft.com/manifest.json"))
        assertFalse(VoiceModelDownloader.isStrictHttpsUrl("file:///data/local/tmp/model.onnx"))
        assertFalse(VoiceModelDownloader.isStrictHttpsUrl("not-a-url"))
    }

    @Test
    fun builtInVoicePacks_haveValidHttpsUrlsByteTotalsAndSha512Digests() {
        val hex128 = Regex("^[0-9a-f]{128}$")
        for (pack in VoiceModelDownloader.Pack.values()) {
            assertTrue("Pack ${pack.id} must declare files", pack.files.isNotEmpty())
            assertEquals(
                "Pack ${pack.id} totalBytes must equal sum of file expectedBytes",
                pack.files.sumOf { it.expectedBytes },
                pack.totalBytes,
            )
            for (f in pack.files) {
                assertTrue("URL must be HTTPS: ${f.url}", VoiceModelDownloader.isStrictHttpsUrl(f.url))
                assertTrue("SHA-512 must be 128 lowercase hex: ${f.name}", hex128.matches(f.sha512Hex))
                assertTrue("expectedBytes must be positive: ${f.name}", f.expectedBytes > 0L)
            }
        }
        assertEquals(4, VoiceModelDownloader.Pack.ZIPFORMER_CTC_ZH.files.size)
        assertEquals(6, VoiceModelDownloader.Pack.FIRERED_ASR2_CTC.files.size)
        assertTrue(
            VoiceModelDownloader.Pack.FIRERED_ASR2_CTC.files.any { it.name.startsWith("tokenizer/") },
        )
    }

    @Test
    fun packLocalizedHelpers_useAppI18nKeysAndFallbackToZhTw() {
        try {
            com.keyboardwander.ipc.AppI18n.installForTest(
                slug = "en",
                entries = mapOf(
                    "voice.pack.x_asr_zh_en.name" to "X-ASR ZH/EN Core",
                    "voice.pack.x_asr_zh_en.tier" to "Mid · Fast ZH/EN",
                    "voice.pack.x_asr_zh_en.license" to "Apache-2.0 · Zero hallucination",
                    "voice.pack.x_asr_zh_en.adv" to "Fast offline bilingual ASR",
                ),
            )
            val pack = VoiceModelDownloader.Pack.ZIPFORMER_CTC_ZH
            assertEquals("X-ASR ZH/EN Core", pack.localizedDisplayName())
            assertEquals("Mid · Fast ZH/EN", pack.localizedTierLabel())
            assertEquals("Apache-2.0 · Zero hallucination", pack.localizedLicenseLabel())
            assertEquals("Fast offline bilingual ASR", pack.localizedAdvantage())
        } finally {
            com.keyboardwander.ipc.AppI18n.resetForTest()
        }
        assertEquals("X-ASR 中英主力", VoiceModelDownloader.Pack.ZIPFORMER_CTC_ZH.localizedDisplayName())
    }
}

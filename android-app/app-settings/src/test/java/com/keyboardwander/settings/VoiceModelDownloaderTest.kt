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
            blake3Hex512 = "cd",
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
                assertTrue("BLAKE3-512 must be 128 lowercase hex: ${f.name}", hex128.matches(f.blake3Hex512))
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

    @Test
    fun prepareStagingDirForDownload_resumesMatchingSidecarAndWipesOnMismatch() {
        val root = createTempDir(prefix = "kw_resume_test_")
        try {
            val pack = VoiceModelDownloader.Pack.ZIPFORMER_CTC_ZH
            val staging = VoiceModelDownloader.stagingDirForPack(root, pack)
            val nowMs = 1_750_000_000_000L

            // Initial setup writes fresh resume.json
            assertFalse(VoiceModelDownloader.prepareStagingDirForDownload(staging, pack, nowMs))
            val partialFile = java.io.File(staging, pack.files.first().name)
            partialFile.writeBytes(ByteArray(1024) { 7 })
            assertEquals(1024L, VoiceModelDownloader.stagedBytesIn(staging, pack))

            // Matching sidecar preserves partial bytes for HTTP Range continuation
            assertTrue(VoiceModelDownloader.prepareStagingDirForDownload(staging, pack, nowMs + 60_000L))
            assertTrue(partialFile.isFile)
            assertEquals(1024L, partialFile.length())

            // Hash mismatch wipes staging immediately
            val sidecar = java.io.File(staging, com.keyboardwander.ipc.OfflineModelRegistry.RESUME_SIDECAR_NAME)
            val tampered = sidecar.readText(Charsets.UTF_8).replace(pack.files.first().blake3Hex512, "0".repeat(128))
            sidecar.writeText(tampered, Charsets.UTF_8)
            assertFalse(VoiceModelDownloader.prepareStagingDirForDownload(staging, pack, nowMs + 120_000L))
            assertFalse(partialFile.exists())

            // Expired sidecar (> 7 days) wipes staging
            partialFile.writeBytes(ByteArray(512) { 3 })
            assertFalse(
                VoiceModelDownloader.prepareStagingDirForDownload(
                    staging,
                    pack,
                    nowMs + 120_000L + com.keyboardwander.ipc.OfflineModelRegistry.RESUME_SIDECAR_MAX_AGE_MS + 1L,
                ),
            )
            assertFalse(partialFile.exists())

            // URL mismatch wipes staging
            partialFile.writeBytes(ByteArray(256) { 5 })
            val badUrl = sidecar.readText(Charsets.UTF_8).replace(pack.files.first().url, "https://example.com/evil.onnx")
            sidecar.writeText(badUrl, Charsets.UTF_8)
            assertFalse(VoiceModelDownloader.prepareStagingDirForDownload(staging, pack, nowMs + 120_000L))
            assertFalse(partialFile.exists())

            // Oversized partial file wipes staging
            val smallSpecFile = java.io.File(staging, pack.files.last().name)
            smallSpecFile.writeBytes(ByteArray(pack.files.last().expectedBytes.toInt() + 10) { 1 })
            assertFalse(VoiceModelDownloader.prepareStagingDirForDownload(staging, pack, nowMs + 120_000L))
            assertFalse(smallSpecFile.exists())
        } finally {
            root.deleteRecursively()
        }
    }
}

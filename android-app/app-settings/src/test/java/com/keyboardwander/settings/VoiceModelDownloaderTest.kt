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
}

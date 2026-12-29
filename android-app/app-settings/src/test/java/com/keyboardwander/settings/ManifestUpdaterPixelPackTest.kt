package com.keyboardwander.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManifestUpdaterPixelPackTest {

    private val validSha512 = "a".repeat(128)
    private val validBlake3 = "b".repeat(128)
    private val validUrl = "https://keyboardwander.kiliancraft.com/packs/pixel/safe-v1-1.1.0.kwpixel.json"

    @Test
    fun parsePixelPackEntry_requiresBothSha512AndBlake3Hex512() {
        // Missing BLAKE3-512 must be rejected
        assertNull(
            ManifestUpdater.parsePixelPackEntry(
                category = "pixel_pack",
                targetFlag = "pixel_board_dev",
                downloadUrl = validUrl,
                sizeBytes = 4096L,
                sha512 = validSha512,
                blake3Hex512 = "",
                packId = "safe-v1",
                version = "1.1.0",
                title = "Safe Pack",
            ),
        )

        // Malformed BLAKE3-512 must be rejected
        assertNull(
            ManifestUpdater.parsePixelPackEntry(
                category = "pixel_pack",
                targetFlag = "pixel_board_dev",
                downloadUrl = validUrl,
                sizeBytes = 4096L,
                sha512 = validSha512,
                blake3Hex512 = "g".repeat(128),
                packId = "safe-v1",
            ),
        )

        // Missing SHA-512 must be rejected
        assertNull(
            ManifestUpdater.parsePixelPackEntry(
                category = "pixel_pack",
                targetFlag = "pixel_board_dev",
                downloadUrl = validUrl,
                sizeBytes = 4096L,
                sha512 = "",
                blake3Hex512 = validBlake3,
                packId = "safe-v1",
            ),
        )

        // Valid uppercase dual hashes are accepted and normalized to lowercase
        val parsed = ManifestUpdater.parsePixelPackEntry(
            category = "pixel_pack",
            targetFlag = "pixel_board_dev",
            downloadUrl = validUrl,
            sizeBytes = 4096L,
            sha512 = validSha512.uppercase(),
            blake3Hex512 = validBlake3.uppercase(),
            packId = "safe-v1",
            version = "1.1.0",
            title = "Safe Pack",
        )
        assertNotNull(parsed)
        assertEquals(validSha512, parsed!!.sha512)
        assertEquals(validBlake3, parsed.blake3Hex512)
        assertTrue(ManifestUpdater.hasValidDualHashes(parsed))
    }

    @Test
    fun hasValidDualHashes_rejectsEmptyOrShortBlake3() {
        val entryMissingB3 = ManifestUpdater.PixelPackManifestEntry(
            packId = "demo",
            version = "1.0.0",
            title = "Demo",
            sizeBytes = 1024L,
            sha512 = validSha512,
            blake3Hex512 = "",
            downloadUrl = validUrl,
            targetFlag = "pixel_board_dev",
        )
        assertFalse(ManifestUpdater.hasValidDualHashes(entryMissingB3))

        val entryShortB3 = entryMissingB3.copy(blake3Hex512 = "b".repeat(64))
        assertFalse(ManifestUpdater.hasValidDualHashes(entryShortB3))
    }

    @Test
    fun parsePixelPackEntry_enforcesUrlSizeAndTargetFlagBounds() {
        assertNull(
            ManifestUpdater.parsePixelPackEntry(
                category = "pixel_pack",
                targetFlag = "pixel_board_dev",
                downloadUrl = "https://evil.example/packs/pixel/safe.kwpixel.json",
                sizeBytes = 4096L,
                sha512 = validSha512,
                blake3Hex512 = validBlake3,
                packId = "safe-v1",
            ),
        )
        assertNull(
            ManifestUpdater.parsePixelPackEntry(
                category = "pixel_pack",
                targetFlag = "pixel_board_dev",
                downloadUrl = validUrl,
                sizeBytes = 1_048_577L,
                sha512 = validSha512,
                blake3Hex512 = validBlake3,
                packId = "safe-v1",
            ),
        )
        assertNull(
            ManifestUpdater.parsePixelPackEntry(
                category = "pixel_pack",
                targetFlag = "unexpected_flag",
                downloadUrl = validUrl,
                sizeBytes = 4096L,
                sha512 = validSha512,
                blake3Hex512 = validBlake3,
                packId = "safe-v1",
            ),
        )
    }
}

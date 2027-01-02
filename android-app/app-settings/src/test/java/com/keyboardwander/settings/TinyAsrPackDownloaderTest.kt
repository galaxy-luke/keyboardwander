package com.keyboardwander.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.util.zip.GZIPOutputStream

class TinyAsrPackDownloaderTest {

    private fun gzipBytes(src: File, payload: ByteArray) {
        GZIPOutputStream(FileOutputStream(src)).use { gz ->
            gz.write(payload)
        }
    }

    @Test
    fun gunzipBoundedToFile_acceptsValidTzfMagic() {
        val dir = createTempDir("tinyasr_dl_ok")
        try {
            val gz = File(dir, "zh.tzf.gz")
            val dest = File(dir, "zh.tzf")
            val payload = "TZF7test-payload-data".toByteArray(Charsets.UTF_8)
            gzipBytes(gz, payload)

            val written = TinyAsrPackDownloader.gunzipBoundedToFile(
                gzFile = gz,
                destFile = dest,
                maxUncompressedBytes = 1024L,
                expectedMagic = byteArrayOf('T'.code.toByte(), 'Z'.code.toByte(), 'F'.code.toByte()),
            )
            assertEquals(payload.size.toLong(), written)
            assertTrue(dest.isFile)
            assertEquals("TZF7test-payload-data", dest.readText(Charsets.UTF_8))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun gunzipBoundedToFile_rejectsOversizeZipBombAndDeletesDest() {
        val dir = createTempDir("tinyasr_dl_bomb")
        try {
            val gz = File(dir, "bomb.tzf.gz")
            val dest = File(dir, "bomb.tzf")
            val payload = ByteArray(128 * 1024) { 'A'.code.toByte() }
            payload[0] = 'T'.code.toByte()
            payload[1] = 'Z'.code.toByte()
            payload[2] = 'F'.code.toByte()
            gzipBytes(gz, payload)

            try {
                TinyAsrPackDownloader.gunzipBoundedToFile(
                    gzFile = gz,
                    destFile = dest,
                    maxUncompressedBytes = 16 * 1024L,
                    expectedMagic = byteArrayOf('T'.code.toByte(), 'Z'.code.toByte(), 'F'.code.toByte()),
                )
                fail("Expected SecurityException for oversize decompressed payload")
            } catch (_: SecurityException) {
                // expected
            }
            assertFalse(dest.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun gunzipBoundedToFile_rejectsBadMagicAndDeletesDest() {
        val dir = createTempDir("tinyasr_dl_magic")
        try {
            val gz = File(dir, "bad.tzf.gz")
            val dest = File(dir, "bad.tzf")
            gzipBytes(gz, "NOT_TZF_HEADER".toByteArray(Charsets.UTF_8))

            try {
                TinyAsrPackDownloader.gunzipBoundedToFile(
                    gzFile = gz,
                    destFile = dest,
                    maxUncompressedBytes = 1024L,
                    expectedMagic = byteArrayOf('T'.code.toByte(), 'Z'.code.toByte(), 'F'.code.toByte()),
                )
                fail("Expected SecurityException for bad magic")
            } catch (_: SecurityException) {
                // expected
            }
            assertFalse(dest.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun gunzipBoundedToFile_rejectsEmptyPayload() {
        val dir = createTempDir("tinyasr_dl_empty")
        try {
            val gz = File(dir, "empty.gz")
            val dest = File(dir, "empty.out")
            gzipBytes(gz, ByteArray(0))

            try {
                TinyAsrPackDownloader.gunzipBoundedToFile(
                    gzFile = gz,
                    destFile = dest,
                    maxUncompressedBytes = 1024L,
                    expectedMagic = null,
                )
                fail("Expected SecurityException for empty payload")
            } catch (_: SecurityException) {
                // expected
            }
            assertFalse(dest.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}

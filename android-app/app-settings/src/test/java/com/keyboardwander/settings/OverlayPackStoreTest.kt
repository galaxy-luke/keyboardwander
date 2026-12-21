package com.keyboardwander.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.security.MessageDigest

class OverlayPackStoreTest {

    private fun buildSyntheticFkDict(
        kind: Int = OverlayPackStore.KIND_DICTPATCH,
        minAbi: Int = 3,
        entryCount: Int = 2,
        corruptPayload: Boolean = false,
    ): ByteArray {
        val stride = if (kind == OverlayPackStore.KIND_NGRAM) 24 else 20
        val payloadBuf = ByteBuffer.allocate(entryCount * stride).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until entryCount) {
            if (kind == OverlayPackStore.KIND_NGRAM) {
                payloadBuf.putLong((i + 1).toLong()) // prev_hash strictly sorted
                payloadBuf.putLong((i + 10).toLong()) // cur_hash
                payloadBuf.putShort(10)
                payloadBuf.putShort(10)
                payloadBuf.putInt(0)
            } else {
                payloadBuf.putLong((i + 1).toLong()) // key_hash sorted
                payloadBuf.putInt(0)   // text_off
                payloadBuf.putShort(0) // text_len
                payloadBuf.putShort(10) // score_delta_x100
                payloadBuf.put(0)      // action = boost
                payloadBuf.put(0)      // style_mask = all
                payloadBuf.putShort(0) // flags
            }
        }
        val payload = payloadBuf.array()
        val sha8 = MessageDigest.getInstance("SHA-256").digest(payload).copyOfRange(0, 8)
        if (corruptPayload) {
            payload[0] = (payload[0].toInt() xor 0xFF).toByte()
        }
        val hdr = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)
        hdr.put("FKDICT01".toByteArray(Charsets.US_ASCII))
        hdr.putInt(1)             // format_version
        hdr.putInt(minAbi)        // min_abi_version
        hdr.putInt(kind)
        hdr.putInt(0)             // flags
        hdr.putInt(64)            // table0_offset
        hdr.putInt(entryCount)    // table0_count
        hdr.putInt(0)             // table1_offset
        hdr.putInt(0)             // table1_count
        hdr.putInt(0)             // table2_offset
        hdr.putInt(0)             // table2_count
        hdr.putInt(64 + payload.size) // strpool_offset
        hdr.putInt(0)             // strpool_size
        hdr.put(sha8)
        return hdr.array() + payload
    }

    @Test
    fun inspectFkDict_validatesHeaderBoundsAndSha256() {
        val dir = Files.createTempDirectory("kw_pack_inspect").toFile()
        try {
            val valid = File(dir, "ok.fkdict").apply {
                writeBytes(buildSyntheticFkDict(OverlayPackStore.KIND_NGRAM, minAbi = 4, entryCount = 5))
            }
            val rOk = OverlayPackStore.inspectFkDict(valid)
            assertTrue(rOk is OverlayPackStore.InspectResult.Valid)
            rOk as OverlayPackStore.InspectResult.Valid
            assertEquals(OverlayPackStore.KIND_NGRAM, rOk.info.kind)
            assertEquals(5, rOk.info.entryCount)

            val tampered = File(dir, "bad_sha.fkdict").apply {
                writeBytes(buildSyntheticFkDict(corruptPayload = true))
            }
            assertTrue(OverlayPackStore.inspectFkDict(tampered) is OverlayPackStore.InspectResult.Invalid)

            val futureAbi = File(dir, "future_abi.fkdict").apply {
                writeBytes(buildSyntheticFkDict(minAbi = 99))
            }
            assertTrue(OverlayPackStore.inspectFkDict(futureAbi) is OverlayPackStore.InspectResult.Invalid)

            val unsupportedKind = File(dir, "bad_kind.fkdict").apply {
                writeBytes(buildSyntheticFkDict(kind = 1))
            }
            assertTrue(OverlayPackStore.inspectFkDict(unsupportedKind) is OverlayPackStore.InspectResult.Invalid)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun installRollbackRemove_preservesPrevAndEnforcesTopicCap() {
        val root = Files.createTempDirectory("kw_pack_store").toFile()
        val staging = Files.createTempDirectory("kw_pack_src").toFile()
        try {
            val v1 = File(staging, "v1.fkdict").apply { writeBytes(buildSyntheticFkDict(entryCount = 2)) }
            val v2 = File(staging, "v2.fkdict").apply { writeBytes(buildSyntheticFkDict(entryCount = 6)) }

            val r1 = OverlayPackStore.installPackFromFile(
                root, v1, sourceUrl = "https://example.invalid/v1", licenseLabel = "MIT",
            )
            assertTrue(r1.message, r1.ok)
            var list = OverlayPackStore.listInstalledPacks(root)
            assertEquals(1, list.size)
            assertEquals(2, list[0].entryCount)
            assertFalse(list[0].hasPrevious)

            // Replace with v2 -> v1 must be backed up as .prev
            val r2 = OverlayPackStore.installPackFromFile(
                root, v2, sourceUrl = "https://example.invalid/v2", licenseLabel = "CC0",
            )
            assertTrue(r2.message, r2.ok)
            list = OverlayPackStore.listInstalledPacks(root)
            assertEquals(6, list[0].entryCount)
            assertTrue(list[0].hasPrevious)

            // Rollback swaps v2 -> .prev and restores v1
            assertTrue(OverlayPackStore.rollbackPack(root, OverlayPackStore.ACTIVE_DICTPATCH_NAME))
            list = OverlayPackStore.listInstalledPacks(root)
            assertEquals(2, list[0].entryCount)
            assertEquals("MIT", list[0].licenseLabel)
            assertTrue(list[0].hasPrevious)

            // Topic pack cap at MAX_TOPIC_PACKS (8)
            val topicSrc = File(staging, "topic.fkdict").apply {
                writeBytes(buildSyntheticFkDict(kind = OverlayPackStore.KIND_TOPIC_PACK, entryCount = 3))
            }
            for (i in 0 until OverlayPackStore.MAX_TOPIC_PACKS) {
                assertTrue(OverlayPackStore.installPackFromFile(root, topicSrc, topicId = "t$i").ok)
            }
            assertFalse(OverlayPackStore.installPackFromFile(root, topicSrc, topicId = "overflow").ok)
            // Overwriting an existing topic pack slot at MAX_TOPIC_PACKS (8) must succeed
            assertTrue(OverlayPackStore.installPackFromFile(root, topicSrc, topicId = "t0").ok)

            // Path traversal guard
            assertFalse(OverlayPackStore.isAllowedTargetName("../evil.fkdict"))
            assertFalse(OverlayPackStore.rollbackPack(root, "../evil.fkdict"))
            assertTrue(OverlayPackStore.removePack(root, OverlayPackStore.ACTIVE_DICTPATCH_NAME))
        } finally {
            root.deleteRecursively()
            staging.deleteRecursively()
        }
    }
}

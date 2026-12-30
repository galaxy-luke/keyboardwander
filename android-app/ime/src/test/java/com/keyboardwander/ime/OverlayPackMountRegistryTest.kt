package com.keyboardwander.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class OverlayPackMountRegistryTest {

    @Test
    fun resolveMountPlan_handlesMissingDirAndEnforcesBoundsAndCap() {
        val root = Files.createTempDirectory("kw_overlay_test").toFile()
        try {
            val emptyPlan = OverlayPackMountRegistry.resolveMountPlan(root)
            assertNull(emptyPlan.dictPatch)
            assertNull(emptyPlan.ngramTable)
            assertTrue(emptyPlan.topicPacks.isEmpty())

            val packsDir = File(root, OverlayPackMountRegistry.PACKS_DIR_REL).apply { mkdirs() }
            val validPayload = ByteArray(128) { 1 }
            File(packsDir, OverlayPackMountRegistry.ACTIVE_DICTPATCH_NAME).writeBytes(validPayload)
            File(packsDir, OverlayPackMountRegistry.ACTIVE_NGRAM_NAME).writeBytes(validPayload)
            // Undersized file must be rejected
            File(packsDir, "topic_too_small.fkdict").writeBytes(ByteArray(16))
            // Create 10 valid topic packs -> must cap at MAX_TOPIC_PACKS (8), sorted
            for (i in 0 until 10) {
                File(packsDir, "topic_pack_${"%02d".format(i)}.fkdict").writeBytes(validPayload)
            }
            File(packsDir, "ignore_me.txt").writeBytes(validPayload)
            // Sidecar directories owned by :app-settings OverlayPackStore must be ignored.
            File(packsDir, ".meta").apply { mkdirs() }.let { File(it, "active_dictpatch.fkdict.json").writeText("{}") }
            File(packsDir, ".prev").apply { mkdirs() }.let { File(it, "active_dictpatch.fkdict.prev").writeBytes(validPayload) }

            val plan = OverlayPackMountRegistry.resolveMountPlan(root)
            assertNotNull(plan.dictPatch)
            assertNotNull(plan.ngramTable)
            assertEquals(OverlayPackMountRegistry.MAX_TOPIC_PACKS, plan.topicPacks.size)
            assertEquals("pack_00", plan.topicPacks.first().first)
            assertEquals("pack_07", plan.topicPacks.last().first)

            val stamp1 = OverlayPackMountRegistry.computeStamp(root)
            val stamp2 = OverlayPackMountRegistry.computeStamp(root)
            assertTrue(stamp1.isNotEmpty())
            assertEquals(stamp1, stamp2)

            File(packsDir, OverlayPackMountRegistry.ACTIVE_DICTPATCH_NAME).delete()
            val stamp3 = OverlayPackMountRegistry.computeStamp(root)
            assertTrue(stamp3 != stamp1)

            // External language packs (lang_*.fkdict) mount cleanly and contribute to computeStamp.
            File(packsDir, "lang_too_small.fkdict").writeBytes(ByteArray(12))
            val langFile = File(packsDir, "lang_ja_kanji.fkdict").apply { writeBytes(validPayload) }
            val planWithLang = OverlayPackMountRegistry.resolveMountPlan(root)
            assertEquals(setOf("ja_kanji"), planWithLang.langDicts.keys)
            val stamp4 = OverlayPackMountRegistry.computeStamp(root)
            assertTrue(stamp4 != stamp3)
            assertTrue(stamp4.contains("l:ja_kanji:"))
            langFile.delete()
            assertTrue(OverlayPackMountRegistry.resolveMountPlan(root).langDicts.isEmpty())
            assertEquals(stamp3, OverlayPackMountRegistry.computeStamp(root))
        } finally {
            root.deleteRecursively()
        }
    }
}

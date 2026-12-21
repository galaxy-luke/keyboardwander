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

            val plan = OverlayPackMountRegistry.resolveMountPlan(root)
            assertNotNull(plan.dictPatch)
            assertNotNull(plan.ngramTable)
            assertEquals(OverlayPackMountRegistry.MAX_TOPIC_PACKS, plan.topicPacks.size)
            assertEquals("pack_00", plan.topicPacks.first().first)
            assertEquals("pack_07", plan.topicPacks.last().first)
        } finally {
            root.deleteRecursively()
        }
    }
}

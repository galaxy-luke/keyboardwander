package com.keyboardwander.settings

import com.keyboardwander.ipc.TinyAsrCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceDownloadQueueStateTest {

    private fun main(pack: VoiceModelDownloader.Pack) =
        VoiceDownloadQueueState.Entry.MainPack(pack, selectOnComplete = true, notifyBackgroundProgress = true)

    private fun tiny(id: String) =
        VoiceDownloadQueueState.Entry.TinyPack(TinyAsrCatalog.packById(id)!!)

    @Test
    fun enqueueStartsWhenIdle_queuesFifoAcrossMainAndTiny_andDeduplicates() {
        val q = VoiceDownloadQueueState()
        val xAsr = main(VoiceModelDownloader.Pack.ZIPFORMER_CTC_ZH)
        val qwen = main(VoiceModelDownloader.Pack.FIRERED_ASR2_CTC)
        val ja = tiny("ja")
        val ko = tiny("ko")

        val r1 = q.tryEnqueue(xAsr, activeKey = null)
        assertEquals(VoiceDownloadQueueState.EnqueueOutcome.STARTED, r1.outcome)
        assertEquals(0, q.size())

        // Duplicate while active
        assertEquals(
            VoiceDownloadQueueState.EnqueueOutcome.ALREADY_ACTIVE,
            q.tryEnqueue(xAsr, activeKey = xAsr.key).outcome,
        )

        // Queue mixed TinyASR + Main packs behind active X-ASR
        val r2 = q.tryEnqueue(ja, activeKey = xAsr.key)
        assertEquals(VoiceDownloadQueueState.EnqueueOutcome.QUEUED, r2.outcome)
        assertEquals(1, r2.position)

        val r3 = q.tryEnqueue(ko, activeKey = xAsr.key)
        assertEquals(VoiceDownloadQueueState.EnqueueOutcome.QUEUED, r3.outcome)
        assertEquals(2, r3.position)

        val r4 = q.tryEnqueue(qwen, activeKey = xAsr.key)
        assertEquals(VoiceDownloadQueueState.EnqueueOutcome.QUEUED, r4.outcome)
        assertEquals(3, r4.position)

        // Duplicate queued item keeps original position
        val dup = q.tryEnqueue(ko, activeKey = xAsr.key)
        assertEquals(VoiceDownloadQueueState.EnqueueOutcome.ALREADY_QUEUED, dup.outcome)
        assertEquals(2, dup.position)
        assertEquals(3, q.size())

        // Remove middle item shifts positions cleanly
        assertNotNull(q.removeQueued(ko.key))
        assertNull(q.removeQueued(ko.key))
        assertEquals(1, q.positionOf(ja.key))
        assertEquals(2, q.positionOf(qwen.key))
        assertEquals(0, q.positionOf(ko.key))

        // Poll order stays FIFO
        assertEquals(ja.key, q.pollNext()?.key)
        assertEquals(qwen.key, q.pollNext()?.key)
        assertNull(q.pollNext())
    }

    @Test
    fun requeueFront_keepsItemAtHeadWithoutDuplication() {
        val q = VoiceDownloadQueueState()
        val zh = tiny("zh")
        val ja = tiny("ja")

        q.tryEnqueue(ja, activeKey = "main:zipformer_ctc_zh")
        q.requeueFront(zh)
        q.requeueFront(zh)

        assertEquals(2, q.size())
        assertEquals(1, q.positionOf(zh.key))
        assertEquals(2, q.positionOf(ja.key))
    }
}

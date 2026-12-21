package com.keyboardwander.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AutoDictLearnerTest {

    @Test
    fun typingCommitPromotesValidCjkPhraseAfterThreeRepeatsAndSkipsInvalidOrDuplicate() {
        val learner = AutoDictLearner()

        // Invalid: single char, ASCII mixed, punctuation, empty reading
        assertNull(learner.recordTypingCommit("書", "ㄕㄨ"))
        assertNull(learner.recordTypingCommit("App測試", "ㄘㄜˋ-ㄕˋ"))
        assertNull(learner.recordTypingCommit("花書", ""))
        assertNull(learner.recordTypingCommit("花書", "huashu"))

        // Valid 2-char phrase promotes exactly on 3rd commit and not again after
        assertNull(learner.recordTypingCommit("花書", "ㄏㄨㄚ ㄕㄨ"))
        assertNull(learner.recordTypingCommit("花書", "ㄏㄨㄚ-ㄕㄨ"))
        val promoted = learner.recordTypingCommit("花書", "ㄏㄨㄚ-ㄕㄨ")
        assertNotNull(promoted)
        assertEquals("花書", promoted!!.phrase)
        assertEquals("ㄏㄨㄚ-ㄕㄨ", promoted.reading)
        assertEquals(100, promoted.weight)

        // Already promoted -> no duplicate emit
        assertNull(learner.recordTypingCommit("花書", "ㄏㄨㄚ-ㄕㄨ"))
        assertNull(learner.recordTypingCommit("花書", "ㄏㄨㄚ-ㄕㄨ"))
        assertNull(learner.recordTypingCommit("花書", "ㄏㄨㄚ-ㄕㄨ"))
    }

    @Test
    fun voiceCorrectionLearnsAfterDeletingTailAndReplacingTwice() {
        val learner = AutoDictLearner()

        // First correction: voice outputs "我在看花蘇", user backspaces 蘇, 花 and types "花書"
        learner.onVoiceFinalCommitted("我在看花蘇", nowMs = 1_000L)
        learner.onDeletedCharAfterVoice("蘇", nowMs = 1_500L)
        learner.onDeletedCharAfterVoice("花", nowMs = 1_800L)
        assertNull(learner.onManualCommitAfterVoice("花書", "ㄏㄨㄚ-ㄕㄨ", nowMs = 2_400L))

        // Second correction promotes "花蘇" -> "花書"
        learner.onVoiceFinalCommitted("這本花蘇", nowMs = 5_000L)
        learner.onDeletedCharAfterVoice("蘇", nowMs = 5_400L)
        learner.onDeletedCharAfterVoice("花", nowMs = 5_600L)
        val fix = learner.onManualCommitAfterVoice("花書", "ㄏㄨㄚ-ㄕㄨ", nowMs = 6_200L)
        assertNotNull(fix)
        assertEquals("花蘇", fix!!.wrongSpoken)
        assertEquals("花書", fix.rightText)
        assertEquals("ㄏㄨㄚ-ㄕㄨ", fix.reading)

        // Already promoted -> no duplicate emit
        learner.onVoiceFinalCommitted("又見花蘇", nowMs = 10_000L)
        learner.onDeletedCharAfterVoice("蘇", nowMs = 10_300L)
        learner.onDeletedCharAfterVoice("花", nowMs = 10_500L)
        assertNull(learner.onManualCommitAfterVoice("花書", "ㄏㄨㄚ-ㄕㄨ", nowMs = 11_000L))
    }

    @Test
    fun voiceCorrectionRejectsSingleCharTimeoutNonContiguousOrClearAll() {
        val learner = AutoDictLearner()

        // Single-char deletion must NEVER create global single-char replacement
        learner.onVoiceFinalCommitted("我在看花蘇", nowMs = 1_000L)
        learner.onDeletedCharAfterVoice("蘇", nowMs = 1_300L)
        assertNull(learner.onManualCommitAfterVoice("書", "ㄕㄨ", nowMs = 1_600L))
        learner.onVoiceFinalCommitted("我在看花蘇", nowMs = 2_000L)
        learner.onDeletedCharAfterVoice("蘇", nowMs = 2_200L)
        assertNull(learner.onManualCommitAfterVoice("書", "ㄕㄨ", nowMs = 2_500L))

        // Expired window (> 12s) drops pending voice tail
        learner.onVoiceFinalCommitted("我在看花蘇", nowMs = 10_000L)
        learner.onDeletedCharAfterVoice("蘇", nowMs = 25_000L)
        learner.onDeletedCharAfterVoice("花", nowMs = 25_200L)
        assertNull(learner.onManualCommitAfterVoice("花書", "ㄏㄨㄚ-ㄕㄨ", nowMs = 25_500L))

        // clearAll wipes pending state & counters (Armor / Screen Off invariant)
        learner.onVoiceFinalCommitted("我在看花蘇", nowMs = 30_000L)
        learner.onDeletedCharAfterVoice("蘇", nowMs = 30_300L)
        learner.onDeletedCharAfterVoice("花", nowMs = 30_500L)
        learner.clearAll()
        assertNull(learner.onManualCommitAfterVoice("花書", "ㄏㄨㄚ-ㄕㄨ", nowMs = 31_000L))

        // normalizePhraseSource accepts manual, external, auto
        assertEquals(EncryptedUserDb.SOURCE_AUTO, EncryptedUserDb.normalizePhraseSource("auto"))
        assertEquals(EncryptedUserDb.SOURCE_EXTERNAL, EncryptedUserDb.normalizePhraseSource("external"))
        assertEquals(EncryptedUserDb.SOURCE_MANUAL, EncryptedUserDb.normalizePhraseSource("unknown"))
    }
}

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

    @Test
    fun pipeSeparatedSegmentedReadingPromotesThreeCharPhraseAndRejectsCountMismatch() {
        val learner = AutoDictLearner()

        // Mismatched syllable count must be rejected (prevents corrupting user_phrase)
        assertNull(learner.recordTypingCommit("阿薩斯", "ㄚ|ㄙㄚˋ"))
        assertNull(learner.recordTypingCommit("阿薩斯", "ㄚ|ㄙㄚˋ"))
        assertNull(learner.recordTypingCommit("阿薩斯", "ㄚ|ㄙㄚˋ"))

        // C++ runtime segmented_reading format uses '|' between syllables ("ㄚ|ㄙㄚˋ|ㄙ")
        assertNull(learner.recordTypingCommit("阿薩斯", "ㄚ|ㄙㄚˋ|ㄙ"))
        assertNull(learner.recordTypingCommit("阿薩斯", "ㄚ|ㄙㄚˋ|ㄙ"))
        val promoted = learner.recordTypingCommit("阿薩斯", "ㄚ|ㄙㄚˋ|ㄙ")
        assertNotNull(promoted)
        assertEquals("阿薩斯", promoted!!.phrase)
        assertEquals("ㄚ-ㄙㄚˋ-ㄙ", promoted.reading)

        // Voice correction also preserves normalized pipe-separated reading for McBopomofo user_phrase
        learner.onVoiceFinalCommitted("啊卅司", nowMs = 1_000L)
        learner.onDeletedCharAfterVoice("司", nowMs = 1_200L)
        learner.onDeletedCharAfterVoice("卅", nowMs = 1_300L)
        learner.onDeletedCharAfterVoice("啊", nowMs = 1_400L)
        assertNull(learner.onManualCommitAfterVoice("阿薩斯", "ㄚ|ㄙㄚˋ|ㄙ", nowMs = 2_000L))
        learner.onVoiceFinalCommitted("啊卅司", nowMs = 4_000L)
        learner.onDeletedCharAfterVoice("司", nowMs = 4_200L)
        learner.onDeletedCharAfterVoice("卅", nowMs = 4_300L)
        learner.onDeletedCharAfterVoice("啊", nowMs = 4_400L)
        val fix = learner.onManualCommitAfterVoice("阿薩斯", "ㄚ|ㄙㄚˋ|ㄙ", nowMs = 5_000L)
        assertNotNull(fix)
        assertEquals("ㄚ-ㄙㄚˋ-ㄙ", fix!!.reading)

        // Leading neutral tone '˙' canonicalizes to trailing tone for McBopomofo compatibility
        assertEquals("ㄉㄜ˙-ㄏㄠˇ", AutoDictLearner.normalizeReadingForPhrase("˙ㄉㄜ|ㄏㄠˇ"))
        assertNull(AutoDictLearner.normalizeReadingForPhrase("ㄉˊㄜ|ㄏㄠˇ"))
    }

    @Test
    fun sequentialSingleAndTwoCharCommitsStitchAndPromoteThreeAndFourCharPhrases() {
        val learner = AutoDictLearner()

        // 3-char phrase typed 1+1+1 ("阿"+"薩"+"斯") x2, then 2+1 ("阿薩"+"斯") on 3rd time
        assertEquals(emptyList<AutoDictLearner.PhrasePromotion>(), learner.recordTypingCommitWithStitch("阿", "ㄚ", 1_000L))
        assertEquals(emptyList<AutoDictLearner.PhrasePromotion>(), learner.recordTypingCommitWithStitch("薩", "ㄙㄚˋ", 1_800L))
        assertEquals(emptyList<AutoDictLearner.PhrasePromotion>(), learner.recordTypingCommitWithStitch("斯", "ㄙ", 2_500L))
        assertEquals(emptyList<AutoDictLearner.PhrasePromotion>(), learner.flushTypingBurst())

        assertEquals(emptyList<AutoDictLearner.PhrasePromotion>(), learner.recordTypingCommitWithStitch("阿", "ㄚ", 10_000L))
        assertEquals(emptyList<AutoDictLearner.PhrasePromotion>(), learner.recordTypingCommitWithStitch("薩", "ㄙㄚˋ", 10_900L))
        assertEquals(emptyList<AutoDictLearner.PhrasePromotion>(), learner.recordTypingCommitWithStitch("斯", "ㄙ", 11_700L))
        assertEquals(emptyList<AutoDictLearner.PhrasePromotion>(), learner.flushTypingBurst())

        assertEquals(emptyList<AutoDictLearner.PhrasePromotion>(), learner.recordTypingCommitWithStitch("阿薩", "ㄚ|ㄙㄚˋ", 20_000L))
        assertEquals(emptyList<AutoDictLearner.PhrasePromotion>(), learner.recordTypingCommitWithStitch("斯", "ㄙ", 20_900L))
        val promoted3 = learner.flushTypingBurst()
        assertEquals(1, promoted3.size)
        assertEquals("阿薩斯", promoted3[0].phrase)
        assertEquals("ㄚ-ㄙㄚˋ-ㄙ", promoted3[0].reading)

        // 4-char phrase typed 1+1+1+1 ("艾"+"澤"+"拉"+"斯") x2, then 2+2 ("艾澤"+"拉斯")
        for (base in listOf(30_000L, 40_000L)) {
            assertEquals(emptyList<AutoDictLearner.PhrasePromotion>(), learner.recordTypingCommitWithStitch("艾", "ㄞˋ", base))
            assertEquals(emptyList<AutoDictLearner.PhrasePromotion>(), learner.recordTypingCommitWithStitch("澤", "ㄗㄜˊ", base + 700L))
            assertEquals(emptyList<AutoDictLearner.PhrasePromotion>(), learner.recordTypingCommitWithStitch("拉", "ㄌㄚ", base + 1_400L))
            assertEquals(emptyList<AutoDictLearner.PhrasePromotion>(), learner.recordTypingCommitWithStitch("斯", "ㄙ", base + 2_100L))
            assertEquals(emptyList<AutoDictLearner.PhrasePromotion>(), learner.flushTypingBurst())
        }
        assertEquals(emptyList<AutoDictLearner.PhrasePromotion>(), learner.recordTypingCommitWithStitch("艾澤", "ㄞˋ|ㄗㄜˊ", 50_000L))
        assertEquals(emptyList<AutoDictLearner.PhrasePromotion>(), learner.recordTypingCommitWithStitch("拉斯", "ㄌㄚ|ㄙ", 50_900L))
        // Gap > STITCH_GAP_MS auto-flushes previous burst when next commit arrives
        val promoted4 = learner.recordTypingCommitWithStitch("好", "ㄏㄠˇ", 60_000L)
        assertEquals(1, promoted4.size)
        assertEquals("艾澤拉斯", promoted4[0].phrase)
        assertEquals("ㄞˋ-ㄗㄜˊ-ㄌㄚ-ㄙ", promoted4[0].reading)
    }

    @Test
    fun stitchBufferSplitsStopParticlesDropsOnBackspaceAndRejectsBareInitialShorthand() {
        val learner = AutoDictLearner()

        // Bare non-standalone initial shorthand (e.g. "ㄏ" for "好") must never be accepted
        assertNull(AutoDictLearner.normalizeReadingForPhrase("ㄏ"))
        assertNull(AutoDictLearner.normalizeReadingForPhrase("ㄅ|ㄏ"))
        assertEquals("ㄙ", AutoDictLearner.normalizeReadingForPhrase("ㄙ"))
        assertEquals("ㄚ", AutoDictLearner.normalizeReadingForPhrase("ㄚ"))

        // Clause with particles ("我的阿薩斯嗎") splits cleanly on stop chars -> extracts only "阿薩斯"
        for (i in 0 until 2) {
            val t = (i + 1) * 10_000L
            learner.recordTypingCommitWithStitch("我", "ㄨㄛˇ", t)
            learner.recordTypingCommitWithStitch("的", "ㄉㄜ˙", t + 300L)
            learner.recordTypingCommitWithStitch("阿", "ㄚ", t + 600L)
            learner.recordTypingCommitWithStitch("薩", "ㄙㄚˋ", t + 900L)
            learner.recordTypingCommitWithStitch("斯", "ㄙ", t + 1_200L)
            learner.recordTypingCommitWithStitch("嗎", "ㄇㄚ˙", t + 1_500L)
            assertEquals(emptyList<AutoDictLearner.PhrasePromotion>(), learner.flushTypingBurst())
        }
        // Mistyped sequence dropped via Backspace must NOT increment count
        learner.recordTypingCommitWithStitch("阿", "ㄚ", 30_000L)
        learner.recordTypingCommitWithStitch("薩", "ㄙㄚˋ", 30_300L)
        learner.recordTypingCommitWithStitch("斯", "ㄙ", 30_600L)
        learner.dropTypingStitchBuffer()
        assertEquals(emptyList<AutoDictLearner.PhrasePromotion>(), learner.flushTypingBurst())

        // Actual 3rd clean burst promotes "阿薩斯" (and never promotes "我的" or "阿薩斯嗎")
        learner.recordTypingCommitWithStitch("阿", "ㄚ", 40_000L)
        learner.recordTypingCommitWithStitch("薩", "ㄙㄚˋ", 40_400L)
        learner.recordTypingCommitWithStitch("斯", "ㄙ", 40_800L)
        val promoted = learner.flushTypingBurst()
        assertEquals(1, promoted.size)
        assertEquals("阿薩斯", promoted[0].phrase)
        assertEquals("ㄚ-ㄙㄚˋ-ㄙ", promoted[0].reading)
    }

    @Test
    fun voiceCorrectionAccumulatesMultiCommitThreeCharReplacementAndLengthDeltaFlush() {
        val learner = AutoDictLearner()

        // 1st correction: delete 3 chars "啊卅司", then type "阿"+"薩"+"斯" one char at a time
        learner.onVoiceFinalCommitted("這是啊卅司", nowMs = 1_000L)
        learner.onDeletedCharAfterVoice("司", nowMs = 1_200L)
        learner.onDeletedCharAfterVoice("卅", nowMs = 1_300L)
        learner.onDeletedCharAfterVoice("啊", nowMs = 1_400L)
        assertNull(learner.onManualCommitAfterVoice("阿", "ㄚ", nowMs = 1_800L))
        assertNull(learner.onManualCommitAfterVoice("薩", "ㄙㄚˋ", nowMs = 2_200L))
        assertNull(learner.onManualCommitAfterVoice("斯", "ㄙ", nowMs = 2_600L))

        // 2nd correction: delete "啊卅司", then type "阿薩"+"斯" -> promotes voice rule + full reading
        learner.onVoiceFinalCommitted("找到啊卅司", nowMs = 5_000L)
        learner.onDeletedCharAfterVoice("司", nowMs = 5_200L)
        learner.onDeletedCharAfterVoice("卅", nowMs = 5_300L)
        learner.onDeletedCharAfterVoice("啊", nowMs = 5_400L)
        assertNull(learner.onManualCommitAfterVoice("阿薩", "ㄚ|ㄙㄚˋ", nowMs = 5_900L))
        val fix = learner.onManualCommitAfterVoice("斯", "ㄙ", nowMs = 6_400L)
        assertNotNull(fix)
        assertEquals("啊卅司", fix!!.wrongSpoken)
        assertEquals("阿薩斯", fix.rightText)
        assertEquals("ㄚ-ㄙㄚˋ-ㄙ", fix.reading)

        // Shorter replacement (3 chars deleted -> 2 chars typed, lenDiff == 1) finalized on boundary flush
        learner.onVoiceFinalCommitted("買花蘇蘇", nowMs = 10_000L)
        learner.onDeletedCharAfterVoice("蘇", nowMs = 10_200L)
        learner.onDeletedCharAfterVoice("蘇", nowMs = 10_300L)
        learner.onDeletedCharAfterVoice("花", nowMs = 10_400L)
        assertNull(learner.onManualCommitAfterVoice("花", "ㄏㄨㄚ", nowMs = 10_700L))
        assertNull(learner.onManualCommitAfterVoice("書", "ㄕㄨ", nowMs = 11_000L))
        assertNull(learner.flushPendingVoiceCorrection(nowMs = 11_400L))

        learner.onVoiceFinalCommitted("看花蘇蘇", nowMs = 15_000L)
        learner.onDeletedCharAfterVoice("蘇", nowMs = 15_200L)
        learner.onDeletedCharAfterVoice("蘇", nowMs = 15_300L)
        learner.onDeletedCharAfterVoice("花", nowMs = 15_400L)
        assertNull(learner.onManualCommitAfterVoice("花書", "ㄏㄨㄚ|ㄕㄨ", nowMs = 15_800L))
        val shorterFix = learner.flushPendingVoiceCorrection(nowMs = 16_100L)
        assertNotNull(shorterFix)
        assertEquals("花蘇蘇", shorterFix!!.wrongSpoken)
        assertEquals("花書", shorterFix.rightText)
        assertEquals("ㄏㄨㄚ-ㄕㄨ", shorterFix.reading)
    }

    @Test
    fun resolveManualPhraseReadingValidatesExactSyllableAlignmentForLongPressLearn() {
        assertEquals("ㄚ-ㄙㄚˋ-ㄙ", AutoDictLearner.resolveManualPhraseReading("阿薩斯", "ㄚ|ㄙㄚˋ|ㄙ"))
        assertEquals("ㄉㄜ˙-ㄏㄠˇ", AutoDictLearner.resolveManualPhraseReading("的好", "˙ㄉㄜ|ㄏㄠˇ"))
        assertEquals("ㄏㄨㄚ-ㄕㄨ", AutoDictLearner.resolveManualPhraseReading(" 花書 ", "ㄏㄨㄚ ㄕㄨ"))

        // Reject single char, >6 chars, non-CJK, empty reading, bare initial, and syllable mismatch
        assertNull(AutoDictLearner.resolveManualPhraseReading("書", "ㄕㄨ"))
        assertNull(AutoDictLearner.resolveManualPhraseReading("一二三四五六七", "ㄧ|ㄦˋ|ㄙㄢ|ㄙˋ|ㄨˇ|ㄌㄧㄡˋ|ㄑㄧ"))
        assertNull(AutoDictLearner.resolveManualPhraseReading("App測試", "ㄘㄜˋ|ㄕˋ"))
        assertNull(AutoDictLearner.resolveManualPhraseReading("阿薩斯", ""))
        assertNull(AutoDictLearner.resolveManualPhraseReading("阿薩斯", "ㄚ|ㄙㄚˋ"))
        assertNull(AutoDictLearner.resolveManualPhraseReading("好棒", "ㄏ|ㄅㄤˋ"))
    }
}

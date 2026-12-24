package com.keyboardwander.ipc

/**
 * Pure Kotlin in-memory auto-learning gate for personal phrases and voice correction pairs.
 * Zero android.* imports, zero disk plaintext writes, zero PII logged.
 *
 * Design guardrails:
 *  - NEVER blindly promotes unconfirmed raw voice transcripts (prevents ASR errors from poisoning UserDb).
 *  - Direct typing promotion: requires >= [TYPING_PROMOTE_THRESHOLD] commits of the same 2..6 char CJK phrase.
 *  - Sequential 3..4 char (and 2 char from 1+1) commit stitching: combines contiguous 1..2 char CJK commits
 *    on natural clause boundaries (punctuation, Space, Enter, cursor move, idle pause) while splitting on
 *    grammar particles and rejecting incomplete bare-initial shorthand readings.
 *  - Voice correction promotion: requires user to delete the trailing 2..6 CJK chars of a recent voice
 *    commit (within [VOICE_CORRECTION_WINDOW_MS]) and manually type a different 2..6 CJK replacement
 *    (single commit OR consecutive 1..2 char commits, length delta <= 1) at least [VOICE_CORRECTION_THRESHOLD] times.
 */
class AutoDictLearner(
    private val typingThreshold: Int = TYPING_PROMOTE_THRESHOLD,
    private val voiceCorrectionThreshold: Int = VOICE_CORRECTION_THRESHOLD,
) {
    data class PhrasePromotion(
        val phrase: String,
        val reading: String,
        val weight: Int = 100,
    )

    data class VoiceCorrectionPromotion(
        val wrongSpoken: String,
        val rightText: String,
        val reading: String,
    )

    private data class TypingChunk(
        val text: String,
        val reading: String,
        val charLen: Int,
        val timeMs: Long,
    )

    private val typingCounts = object : LinkedHashMap<String, Int>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?): Boolean =
            size > MAX_TYPING_TRACKED
    }
    private val promotedTypingKeys = object : LinkedHashMap<String, Boolean>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean =
            size > MAX_PROMOTED_CACHE
    }
    private val voiceFixCounts = object : LinkedHashMap<String, Int>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?): Boolean =
            size > MAX_VOICE_FIX_TRACKED
    }
    private val promotedVoiceFixes = object : LinkedHashMap<String, Boolean>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean =
            size > MAX_PROMOTED_CACHE
    }

    private val stitchBuffer = ArrayDeque<TypingChunk>(8)
    private var stitchBufferChars: Int = 0

    private var lastVoiceText: String = ""
    private var lastVoiceTimeMs: Long = 0L
    private var deletedFromVoiceTail: String = ""
    private var lastBackspaceTimeMs: Long = 0L
    private var pendingVoiceReplacement: String = ""
    private var pendingVoiceReplacementReading: String = ""
    private var pendingVoiceReadingValid: Boolean = true

    @Synchronized
    fun recordTypingCommit(rawPhrase: String, rawReading: String): PhrasePromotion? =
        recordTypingCommitWithStitch(rawPhrase, rawReading, nowMs = 0L).firstOrNull()

    /**
     * Records a manual CJK typing commit, directly counting 2..6 char commits AND buffering
     * contiguous 1..2 char commits so piece-by-piece 3..4 char phrases (e.g. 阿+薩+斯, 艾澤+拉斯)
     * can be learned cleanly on clause boundaries without polluting UserDb with sub-fragments.
     */
    @Synchronized
    fun recordTypingCommitWithStitch(
        rawPhrase: String,
        rawReading: String,
        nowMs: Long,
    ): List<PhrasePromotion> {
        val promotions = ArrayList<PhrasePromotion>(2)
        if (stitchBuffer.isNotEmpty() && nowMs > 0L) {
            val prevTime = stitchBuffer.last().timeMs
            if (prevTime > 0L && nowMs - prevTime > STITCH_GAP_MS) {
                promotions.addAll(flushTypingBurstLocked())
            }
        }

        val phrase = rawPhrase.trim()
        val reading = normalizeReadingForPhrase(rawReading)
        val charLen = if (phrase.isNotEmpty()) codePointLength(phrase) else 0
        val validChunk = reading != null &&
            isValidCjkSegment(phrase, minLen = 1, maxLen = MAX_PHRASE_LEN) &&
            readingSyllableCount(reading) == charLen

        if (!validChunk) {
            promotions.addAll(flushTypingBurstLocked())
            return promotions
        }

        val validReading = reading!!
        if (charLen >= MIN_PHRASE_LEN) {
            recordPhraseCountLocked(phrase, validReading)?.let { promotions.add(it) }
        }

        if (charLen <= MAX_STITCH_CHUNK_LEN) {
            if (stitchBufferChars + charLen > MAX_STITCH_BUFFER_CHARS) {
                promotions.addAll(flushTypingBurstLocked())
            }
            stitchBuffer.addLast(TypingChunk(phrase, validReading, charLen, nowMs))
            stitchBufferChars += charLen
        } else {
            // Direct 3..6 char commit acts as a natural phrase boundary; flush any prior short burst.
            promotions.addAll(flushTypingBurstLocked())
        }
        return promotions
    }

    /** Evaluates and clears any buffered 1..2 char typing sequence at a clause/submit boundary. */
    @Synchronized
    fun flushTypingBurst(): List<PhrasePromotion> = flushTypingBurstLocked()

    /** Discards the in-progress stitch buffer without learning (e.g. on Backspace typo correction). */
    @Synchronized
    fun dropTypingStitchBuffer() {
        stitchBuffer.clear()
        stitchBufferChars = 0
    }

    @Synchronized
    fun hasPendingTypingStitch(): Boolean = stitchBuffer.isNotEmpty()

    private fun flushTypingBurstLocked(): List<PhrasePromotion> {
        if (stitchBuffer.isEmpty()) return emptyList()
        val snapshot = ArrayList<TypingChunk>(stitchBuffer.size)
        snapshot.addAll(stitchBuffer)
        stitchBuffer.clear()
        stitchBufferChars = 0
        if (snapshot.size < 2) return emptyList()

        val promotions = ArrayList<PhrasePromotion>(2)
        val currentRun = ArrayList<TypingChunk>(4)

        fun evaluateRun() {
            if (currentRun.size >= 2) {
                var totalLen = 0
                for (c in currentRun) totalLen += c.charLen
                if (totalLen in MIN_STITCH_LEN..MAX_STITCH_LEN) {
                    val combinedPhrase = buildString(totalLen) {
                        for (c in currentRun) append(c.text)
                    }
                    val firstCp = Character.codePointAt(combinedPhrase, 0)
                    val lastCp = Character.codePointBefore(combinedPhrase, combinedPhrase.length)
                    if (!isStitchBoundaryStopCodePoint(firstCp) && !isStitchBoundaryStopCodePoint(lastCp)) {
                        val combinedReading = currentRun.joinToString("-") { it.reading }
                        if (readingSyllableCount(combinedReading) == totalLen) {
                            recordPhraseCountLocked(combinedPhrase, combinedReading)?.let { promotions.add(it) }
                        }
                    }
                }
            }
            currentRun.clear()
        }

        for (chunk in snapshot) {
            if (chunk.charLen == 1 && isStitchBoundaryStopCodePoint(Character.codePointAt(chunk.text, 0))) {
                evaluateRun()
            } else {
                currentRun.add(chunk)
            }
        }
        evaluateRun()
        return promotions
    }

    private fun recordPhraseCountLocked(phrase: String, reading: String): PhrasePromotion? {
        val key = "$phrase\u001f$reading"
        if (promotedTypingKeys.containsKey(key)) return null
        val next = (typingCounts[key] ?: 0) + 1
        typingCounts[key] = next
        if (next >= typingThreshold) {
            typingCounts.remove(key)
            promotedTypingKeys[key] = true
            return PhrasePromotion(phrase = phrase, reading = reading, weight = 100)
        }
        return null
    }

    @Synchronized
    fun onVoiceFinalCommitted(text: String, nowMs: Long) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        lastVoiceText = if (cleaned.length > 32) cleaned.takeLast(32) else cleaned
        lastVoiceTimeMs = nowMs
        deletedFromVoiceTail = ""
        lastBackspaceTimeMs = 0L
        pendingVoiceReplacement = ""
        pendingVoiceReplacementReading = ""
        pendingVoiceReadingValid = true
    }

    /** Records a single deleted character immediately preceding cursor when Backspace fires after voice. */
    @Synchronized
    fun onDeletedCharAfterVoice(deletedChar: String, nowMs: Long) {
        if (lastVoiceText.isEmpty() || deletedChar.isEmpty()) return
        if (nowMs - lastVoiceTimeMs > VOICE_CORRECTION_WINDOW_MS) {
            clearPendingVoiceState()
            return
        }
        // Only track contiguous suffix deletions from the tail of the latest voice commit
        if (!lastVoiceText.endsWith(deletedChar)) {
            clearPendingVoiceState()
            return
        }
        if (codePointLength(deletedFromVoiceTail + deletedChar) > MAX_PHRASE_LEN) {
            clearPendingVoiceState()
            return
        }
        lastVoiceText = lastVoiceText.dropLast(deletedChar.length)
        deletedFromVoiceTail = deletedChar + deletedFromVoiceTail
        lastBackspaceTimeMs = nowMs
        pendingVoiceReplacement = ""
        pendingVoiceReplacementReading = ""
        pendingVoiceReadingValid = true
    }

    @Synchronized
    fun onManualCommitAfterVoice(
        rawReplacement: String,
        rawReading: String,
        nowMs: Long,
    ): VoiceCorrectionPromotion? {
        if (deletedFromVoiceTail.isEmpty()) return null
        if (nowMs - lastVoiceTimeMs > VOICE_CORRECTION_WINDOW_MS ||
            nowMs - lastBackspaceTimeMs > VOICE_CORRECTION_WINDOW_MS
        ) {
            clearPendingVoiceState()
            return null
        }
        val chunk = rawReplacement.trim()
        if (!isValidCjkSegment(chunk, minLen = 1, maxLen = MAX_PHRASE_LEN)) {
            clearPendingVoiceState()
            return null
        }
        val chunkLen = codePointLength(chunk)
        val normChunkReading = normalizeReadingForPhrase(rawReading)
        if (normChunkReading != null && readingSyllableCount(normChunkReading) == chunkLen) {
            if (pendingVoiceReadingValid) {
                pendingVoiceReplacementReading = if (pendingVoiceReplacementReading.isEmpty()) {
                    normChunkReading
                } else {
                    "$pendingVoiceReplacementReading-$normChunkReading"
                }
            }
        } else {
            pendingVoiceReadingValid = false
            pendingVoiceReplacementReading = ""
        }
        pendingVoiceReplacement += chunk
        lastBackspaceTimeMs = nowMs

        val wrongLen = codePointLength(deletedFromVoiceTail)
        val rightLen = codePointLength(pendingVoiceReplacement)
        if (rightLen < wrongLen && wrongLen >= MIN_PHRASE_LEN) {
            // Wait for remaining chars when user replaces a 2..6 char voice error piece-by-piece
            return null
        }
        return finalizePendingVoiceCorrectionLocked()
    }

    /**
     * Finalizes an accumulated voice replacement at a clause/submit boundary (handles length-1 shorter
     * replacements such as deleting 3 voice chars and manually typing a 2-char replacement).
     */
    @Synchronized
    fun flushPendingVoiceCorrection(nowMs: Long): VoiceCorrectionPromotion? {
        if (deletedFromVoiceTail.isEmpty() || pendingVoiceReplacement.isEmpty()) return null
        if (nowMs - lastVoiceTimeMs > VOICE_CORRECTION_WINDOW_MS ||
            nowMs - lastBackspaceTimeMs > VOICE_CORRECTION_WINDOW_MS
        ) {
            clearPendingVoiceState()
            return null
        }
        return finalizePendingVoiceCorrectionLocked()
    }

    private fun finalizePendingVoiceCorrectionLocked(): VoiceCorrectionPromotion? {
        val wrong = deletedFromVoiceTail.trim()
        val right = pendingVoiceReplacement.trim()
        val reading = if (pendingVoiceReadingValid &&
            pendingVoiceReplacementReading.isNotEmpty() &&
            readingSyllableCount(pendingVoiceReplacementReading) == codePointLength(right)
        ) {
            pendingVoiceReplacementReading
        } else {
            ""
        }
        clearPendingVoiceState()
        if (!isValidCjkPhrase(wrong) || !isValidCjkPhrase(right)) return null
        if (wrong == right) return null
        val lenDiff = kotlin.math.abs(codePointLength(wrong) - codePointLength(right))
        if (lenDiff > 1) return null
        val key = "$wrong\u001f$right"
        if (promotedVoiceFixes.containsKey(key)) return null
        val next = (voiceFixCounts[key] ?: 0) + 1
        voiceFixCounts[key] = next
        if (next >= voiceCorrectionThreshold) {
            voiceFixCounts.remove(key)
            promotedVoiceFixes[key] = true
            // Avoid double-promoting the same phrase via typing stitch buffer
            dropTypingStitchBuffer()
            return VoiceCorrectionPromotion(
                wrongSpoken = wrong,
                rightText = right,
                reading = reading,
            )
        }
        return null
    }

    @Synchronized
    fun clearPendingVoiceState() {
        lastVoiceText = ""
        lastVoiceTimeMs = 0L
        deletedFromVoiceTail = ""
        lastBackspaceTimeMs = 0L
        pendingVoiceReplacement = ""
        pendingVoiceReplacementReading = ""
        pendingVoiceReadingValid = true
    }

    @Synchronized
    fun clearAll() {
        typingCounts.clear()
        promotedTypingKeys.clear()
        voiceFixCounts.clear()
        promotedVoiceFixes.clear()
        dropTypingStitchBuffer()
        clearPendingVoiceState()
    }

    companion object {
        const val TYPING_PROMOTE_THRESHOLD = 3
        const val VOICE_CORRECTION_THRESHOLD = 2
        const val MIN_PHRASE_LEN = 2
        const val MAX_PHRASE_LEN = 6
        const val MIN_STITCH_LEN = 2
        const val MAX_STITCH_LEN = 4
        const val MAX_STITCH_CHUNK_LEN = 2
        const val MAX_STITCH_BUFFER_CHARS = 8
        const val STITCH_GAP_MS = 5_000L
        const val VOICE_CORRECTION_WINDOW_MS = 12_000L
        private const val MAX_TYPING_TRACKED = 256
        private const val MAX_VOICE_FIX_TRACKED = 128
        private const val MAX_PROMOTED_CACHE = 256

        // Non-standalone Bopomofo initials that cannot form a complete Mandarin syllable alone
        // (guards against storing incomplete initial-only shorthand readings like "ㄏ-ㄅ-ㄏ").
        private const val BARE_NON_STANDALONE_INITIALS = "ㄅㄆㄇㄈㄉㄊㄋㄌㄍㄎㄏㄐㄑㄒ"

        // Pure grammar particles & pronouns used to segment stitched multi-commit clauses cleanly
        // without splitting real 3..4 char proper nouns (e.g. 太平洋, 真善美, 和平島, 阿薩斯, 艾澤拉斯).
        private const val STITCH_BOUNDARY_STOP_CHARS = "的了嗎呢吧啊哦喔嘛呀耶囉啦是在有把被讓給從就也都我你他她它這那"

        internal fun codePointLength(s: String): Int = s.codePointCount(0, s.length)

        internal fun isValidCjkPhrase(s: String): Boolean =
            isValidCjkSegment(s, minLen = MIN_PHRASE_LEN, maxLen = MAX_PHRASE_LEN)

        internal fun isValidCjkSegment(s: String, minLen: Int, maxLen: Int): Boolean {
            val len = codePointLength(s)
            if (len !in minLen..maxLen) return false
            var i = 0
            while (i < s.length) {
                val cp = Character.codePointAt(s, i)
                val isHan = Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN
                if (!isHan) return false
                i += Character.charCount(cp)
            }
            return true
        }

        internal fun isStitchBoundaryStopCodePoint(cp: Int): Boolean =
            cp <= 0xFFFF && STITCH_BOUNDARY_STOP_CHARS.indexOf(cp.toChar()) >= 0

        internal fun readingSyllableCount(normalizedReading: String): Int =
            if (normalizedReading.isEmpty()) 0 else normalizedReading.count { it == '-' } + 1

        /**
         * Resolves a canonical hyphen-delimited Bopomofo reading (trailing tone) for direct
         * manual learning on candidate long-press. Only accepts valid 2..6 char CJK phrases
         * whose syllable count matches [rawReading] exactly (prevents misaligned corruption).
         */
        fun resolveManualPhraseReading(rawPhrase: String, rawReading: String): String? {
            val phrase = rawPhrase.trim()
            if (!isValidCjkPhrase(phrase)) return null
            val normalized = normalizeReadingForPhrase(rawReading) ?: return null
            return if (readingSyllableCount(normalized) == codePointLength(phrase)) normalized else null
        }

        internal fun normalizeReadingForPhrase(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            // C++ KeyboardWanderEngine emits segmented_reading separated by '|' (e.g. "ㄚ|ㄙㄚˋ|ㄙ").
            val normalized = trimmed
                .replace('|', '-')
                .replace(' ', '-')
                .replace(Regex("-+"), "-")
                .trim('-')
            if (normalized.isEmpty() || normalized.length > 64) return null
            val syllables = normalized.split('-')
            val out = ArrayList<String>(syllables.size)
            for (syl in syllables) {
                if (syl.isEmpty()) return null
                var symCount = 0
                var toneCount = 0
                var lastToneIdx = -1
                var singleSym: Char = '\u0000'
                for (i in syl.indices) {
                    val ch = syl[i]
                    when {
                        ch in '\u3105'..'\u3129' -> {
                            symCount++
                            singleSym = ch
                        }
                        ch in "ˊˇˋ˙" -> {
                            toneCount++
                            lastToneIdx = i
                        }
                        else -> return null
                    }
                }
                if (symCount == 0 || toneCount > 1) return null
                // Reject incomplete bare-initial shorthand (e.g. "ㄏ" from "ㄏ" -> "好")
                if (symCount == 1 && BARE_NON_STANDALONE_INITIALS.indexOf(singleSym) >= 0) {
                    return null
                }
                // Canonicalize trailing tone so EncryptedUserDb.sanitizeReadingToken() & McBopomofo accept it.
                val fixed = if (toneCount == 1 && lastToneIdx != syl.lastIndex) {
                    if (lastToneIdx == 0 && syl[0] == '˙') {
                        syl.substring(1) + '˙'
                    } else {
                        return null
                    }
                } else {
                    syl
                }
                out.add(fixed)
            }
            return out.joinToString("-")
        }
    }
}

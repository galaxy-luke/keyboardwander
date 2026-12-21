package com.keyboardwander.ipc

/**
 * Pure Kotlin in-memory auto-learning gate for personal phrases and voice correction pairs.
 * Zero android.* imports, zero disk plaintext writes, zero PII logged.
 *
 * Design guardrails:
 *  - NEVER blindly promotes unconfirmed raw voice transcripts (prevents ASR errors from poisoning UserDb).
 *  - Typing promotion: requires >= [TYPING_PROMOTE_THRESHOLD] commits of the same 2..6 char CJK phrase.
 *  - Voice correction promotion: requires user to delete the trailing 2..6 CJK chars of a recent voice
 *    commit (within [VOICE_CORRECTION_WINDOW_MS]) and manually type a different 2..6 CJK replacement
 *    (length delta <= 1) at least [VOICE_CORRECTION_THRESHOLD] times.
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

    private var lastVoiceText: String = ""
    private var lastVoiceTimeMs: Long = 0L
    private var deletedFromVoiceTail: String = ""
    private var lastBackspaceTimeMs: Long = 0L

    @Synchronized
    fun recordTypingCommit(rawPhrase: String, rawReading: String): PhrasePromotion? {
        val phrase = rawPhrase.trim()
        val reading = normalizeReadingForPhrase(rawReading) ?: return null
        if (!isValidCjkPhrase(phrase)) return null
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
        val wrong = deletedFromVoiceTail.trim()
        val right = rawReplacement.trim()
        // Consume pending state once a replacement commit arrives
        clearPendingVoiceState()
        if (!isValidCjkPhrase(wrong) || !isValidCjkPhrase(right)) return null
        if (wrong == right) return null
        val lenDiff = kotlin.math.abs(codePointLength(wrong) - codePointLength(right))
        if (lenDiff > 1) return null
        val reading = normalizeReadingForPhrase(rawReading) ?: ""
        val key = "$wrong\u001f$right"
        if (promotedVoiceFixes.containsKey(key)) return null
        val next = (voiceFixCounts[key] ?: 0) + 1
        voiceFixCounts[key] = next
        if (next >= voiceCorrectionThreshold) {
            voiceFixCounts.remove(key)
            promotedVoiceFixes[key] = true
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
    }

    @Synchronized
    fun clearAll() {
        typingCounts.clear()
        promotedTypingKeys.clear()
        voiceFixCounts.clear()
        promotedVoiceFixes.clear()
        clearPendingVoiceState()
    }

    companion object {
        const val TYPING_PROMOTE_THRESHOLD = 3
        const val VOICE_CORRECTION_THRESHOLD = 2
        const val MIN_PHRASE_LEN = 2
        const val MAX_PHRASE_LEN = 6
        const val VOICE_CORRECTION_WINDOW_MS = 12_000L
        private const val MAX_TYPING_TRACKED = 256
        private const val MAX_VOICE_FIX_TRACKED = 128
        private const val MAX_PROMOTED_CACHE = 256

        internal fun codePointLength(s: String): Int = s.codePointCount(0, s.length)

        internal fun isValidCjkPhrase(s: String): Boolean {
            val len = codePointLength(s)
            if (len !in MIN_PHRASE_LEN..MAX_PHRASE_LEN) return false
            var i = 0
            while (i < s.length) {
                val cp = Character.codePointAt(s, i)
                val isHan = Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN
                if (!isHan) return false
                i += Character.charCount(cp)
            }
            return true
        }

        internal fun normalizeReadingForPhrase(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val normalized = trimmed
                .replace(' ', '-')
                .replace(Regex("-+"), "-")
                .trim('-')
            if (normalized.isEmpty() || normalized.length > 64) return null
            for (ch in normalized) {
                val valid = ch == '-' || ch in '\u3105'..'\u3129' || ch in "ˊˇˋ˙"
                if (!valid) return null
            }
            return normalized
        }
    }
}

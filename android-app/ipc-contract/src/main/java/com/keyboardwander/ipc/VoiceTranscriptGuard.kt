package com.keyboardwander.ipc

/**
 * Pure Kotlin offline voice transcript sanitizer (Whisper hallucination filter & CTC spacing normalizer)
 * plus legacy reconciliation helpers. Zero Android, network, or ML dependencies (safe for :ipc-contract,
 * :offline_ai, and air-gapped :ime).
 */
object VoiceTranscriptGuard {
    const val HYBRID_MIN_CJK_CHARS_FOR_WHISPER = 5
    const val HYBRID_MIN_CORE_CHARS_FOR_WHISPER = 6
    const val HYBRID_MIN_ACTIVE_SPEECH_MS_FOR_WHISPER = 1_200L

    private val WHISPER_SPECIAL_TOKEN_REGEX = Regex("""<\|[^|>]{1,32}\|>""")
    private val CTC_SPECIAL_TOKEN_REGEX = Regex("""<\s*(?:sil|blk|eps|blank|unk|/?s)\s*>""", RegexOption.IGNORE_CASE)
    private val MUSIC_NOTE_REGEX = Regex("""[♪♫♬]+""")

    // Intentionally matches bracketed tags only so natural speech like "為什麼會有字幕啊" stays intact.
    // NOTE: Android's ICU regex engine rejects (?U) and backslash-escaped non-ASCII punctuation; keep pure ICU-safe syntax.
    private val BRACKETED_NON_SPEECH_REGEX = Regex(
        """[(\[（【「『]\s*(?:字幕|音樂|音乐|背景音樂|背景音乐|笑聲|笑声|笑|掌聲|掌声|鼓掌|沉默|無聲|无声|靜音|静音|嘆氣|叹气|咳嗽|雜音|杂音|噪音|音樂聲|音乐声|音效|片頭|片头|片尾|旁白|喘氣|喘气|呼吸聲|呼吸声|拍手|歡呼|欢呼|subtitles?|music|applause|laughter|laughing|silence|silent|blank_audio|inaudible|noise|sigh|cough|cheering|clapping|no_speech)[^)\]）】」』]{0,16}[)\]）】」』]""",
        RegexOption.IGNORE_CASE,
    )

    private val HALLUCINATION_SUBSTRINGS = listOf(
        "字幕由", "字幕提供", "字幕組", "字幕组", "字幕製作", "字幕制作",
        "字幕校對", "字幕校对", "中文字幕", "雙語字幕", "双语字幕",
        "請不吝點贊", "请不吝点赞", "點讚訂閱", "点赞订阅",
        "訂閱轉發", "订阅转发", "請訂閱", "请订阅",
        "點擊訂閱", "点击订阅", "請大家訂閱", "请大家订阅",
        "轉發評論", "转发评论", "本集節目", "本集节目",
        "Amara.org", "Subtitles by",
        "Thank you for watching", "Thanks for watching", "Please subscribe",
        "ご視聴ありがとう", "チャンネル登録", "字幕制作", "高評価よろしく",
        "시청해 주셔서", "구독과 좋아요", "자막 제공",
    )

    // Short / generic phrases that appear as standalone Whisper silence hallucinations
    // but can legitimately occur inside longer spoken sentences.
    private val HALLUCINATION_EXACT_ONLY = listOf(
        "謝謝觀看", "谢谢观看", "感謝觀看", "感谢观看",
        "謝謝收看", "谢谢收看", "感謝收看", "感谢收看",
        "歡迎訂閱", "欢迎订阅", "小鈴鐺", "小铃铛",
        "請關注", "请关注", "未完待續", "未完待续",
        "下集待續", "下集待续", "敬請期待", "敬请期待",
        "純屬虛構", "纯属虚构", "MBC",
    )

    fun extractCoreText(text: String): String {
        if (text.isEmpty()) return ""
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = Character.codePointAt(text, i)
            if (Character.isLetterOrDigit(cp)) {
                if (cp in 'A'.code..'Z'.code) {
                    sb.append((cp + 32).toChar())
                } else {
                    sb.appendCodePoint(cp)
                }
            }
            i += Character.charCount(cp)
        }
        return sb.toString()
    }

    fun sanitizeWhisperText(raw: String): String {
        if (raw.isEmpty()) return ""
        var cleaned = WHISPER_SPECIAL_TOKEN_REGEX.replace(raw, " ")
        cleaned = MUSIC_NOTE_REGEX.replace(cleaned, " ")
        cleaned = BRACKETED_NON_SPEECH_REGEX.replace(cleaned, " ")
        cleaned = collapseUnicodeWhitespace(cleaned)
        if (cleaned.isEmpty()) return ""
        if (cleaned.codePoints().noneMatch { Character.isLetterOrDigit(it) }) return ""
        for (bad in HALLUCINATION_SUBSTRINGS) {
            if (cleaned.contains(bad, ignoreCase = true)) return ""
        }
        val core = extractCoreText(cleaned)
        if (core.isEmpty()) return ""
        for (bad in HALLUCINATION_EXACT_ONLY) {
            val badCore = extractCoreText(bad)
            if (core.equals(badCore, ignoreCase = true) ||
                (badCore.length >= 4 && core.length <= badCore.length + 2 && core.contains(badCore, ignoreCase = true))
            ) {
                return ""
            }
        }
        if (hasSingleCharRun(core, minRepeat = 4, ignoreDigits = true)) return ""
        if (hasConsecutiveNgramRepeat(core, minUnit = 2, maxUnit = 8, minRepeats = 3) != null) return ""
        if (core.length >= 8) {
            val run = hasConsecutiveNgramRepeat(core, minUnit = 2, maxUnit = 6, minRepeats = 2)
            if (run != null && run.totalLen * 100 >= core.length * 75) return ""
        }
        return cleaned
    }

    /**
     * Normalizes CTC offline ASR text: collapses Unicode whitespace (including U+3000), strips spaces
     * between CJK ideographs and/or CJK fullwidth punctuation (preserving English word boundaries and
     * CJK↔Latin/digit spaces like "打開 Google Maps"), and drops punctuation-only outputs.
     */
    fun sanitizeCtcText(raw: String): String {
        if (raw.isEmpty()) return ""
        val withoutSpecial = CTC_SPECIAL_TOKEN_REGEX.replace(raw, " ")
        val collapsed = collapseUnicodeWhitespace(withoutSpecial)
        if (collapsed.isEmpty()) return ""
        val sb = StringBuilder(collapsed.length)
        var i = 0
        while (i < collapsed.length) {
            val cp = Character.codePointAt(collapsed, i)
            if (cp == ' '.code && i > 0 && i + 1 < collapsed.length) {
                val prevCp = Character.codePointBefore(collapsed, i)
                val nextCp = Character.codePointAt(collapsed, i + 1)
                val dropSpace = (isCjkCharOrRadical(prevCp) && isCjkCharOrRadical(nextCp)) ||
                    (isCjkCharOrRadical(prevCp) && isCjkPunctuation(nextCp)) ||
                    (isCjkPunctuation(prevCp) && isCjkCharOrRadical(nextCp)) ||
                    (isCjkPunctuation(prevCp) && isCjkPunctuation(nextCp))
                if (dropSpace) {
                    i++
                    continue
                }
            }
            sb.appendCodePoint(cp)
            i += Character.charCount(cp)
        }
        val cleaned = sb.toString().trim()
        if (cleaned.isEmpty() || cleaned.codePoints().noneMatch { Character.isLetterOrDigit(it) }) return ""
        return cleaned
    }

    /**
     * Resolves Two-Pass final transcript without letting the lightweight Stage-1 streaming model
     * interfere with or veto the high-accuracy Stage-2 engine:
     *  - CTC engines (Zipformer-CTC / FireRedASR2-CTC) are zero-hallucination: unconditionally return Stage-2.
     *  - Whisper-small runs independent hallucination filtering only; falls back to Stage-1 draft solely when
     *    Whisper was filtered down to empty text so genuine speech is never silently erased.
     */
    fun resolveTwoPassFinal(
        stage1Draft: String,
        stage2Text: String,
        stage2EngineMode: Int,
    ): String {
        return if (stage2EngineMode == KeyboardWanderPrefs.VOICE_WHISPER_SMALL) {
            val cleanedStage2 = sanitizeWhisperText(stage2Text)
            if (cleanedStage2.isNotEmpty()) cleanedStage2 else sanitizeCtcText(stage1Draft)
        } else {
            sanitizeCtcText(stage2Text)
        }
    }

    fun shouldSkipWhisperRefinement(zipformerDraft: String, activeSpeechMs: Long): Boolean {
        val core = extractCoreText(zipformerDraft)
        if (core.isEmpty()) return false
        if (activeSpeechMs < HYBRID_MIN_ACTIVE_SPEECH_MS_FOR_WHISPER) return true
        val cjkCount = countCjkIdeographs(core)
        return if (cjkCount > 0) {
            cjkCount < HYBRID_MIN_CJK_CHARS_FOR_WHISPER && core.length < HYBRID_MIN_CORE_CHARS_FOR_WHISPER
        } else {
            core.length < HYBRID_MIN_CORE_CHARS_FOR_WHISPER
        }
    }

    fun reconcileHybridPreOpenCc(zipformerDraft: String, whisperRefined: String): String {
        val cleanDraft = zipformerDraft.trim()
        val cleanWhisper = sanitizeWhisperText(whisperRefined)
        if (cleanDraft.isEmpty()) return cleanWhisper
        if (cleanWhisper.isEmpty()) return cleanDraft

        val zCore = extractCoreText(cleanDraft)
        val wCore = extractCoreText(cleanWhisper)
        if (zCore.isEmpty()) return cleanWhisper
        if (wCore.isEmpty()) return cleanDraft

        if (hasNewRepetitionAnomaly(wCore, zCore)) return cleanDraft

        val minAllowedLen = ((zCore.length * 55 + 99) / 100).coerceAtLeast(1)
        val maxAllowedLen = (zCore.length * 145) / 100 + 2
        if (wCore.length < minAllowedLen || wCore.length > maxAllowedLen) return cleanDraft

        if ((containsJapaneseKana(wCore) && !containsJapaneseKana(zCore)) ||
            (containsKoreanHangul(wCore) && !containsKoreanHangul(zCore))
        ) {
            return cleanDraft
        }

        val zCjkRatio = countCjkIdeographs(zCore).toFloat() / zCore.codePointCount(0, zCore.length)
        val wCjkRatio = countCjkIdeographs(wCore).toFloat() / wCore.codePointCount(0, wCore.length)
        if (zCjkRatio >= 0.60f && wCjkRatio < 0.40f) return cleanDraft

        return cleanWhisper
    }

    fun reconcileSameScriptHybrid(convertedDraft: String, convertedRefined: String): String {
        val cleanDraft = convertedDraft.trim()
        val cleanRefined = convertedRefined.trim()
        if (cleanDraft.isEmpty()) return sanitizeWhisperText(cleanRefined)
        if (cleanRefined.isEmpty()) return cleanDraft

        val preChecked = reconcileHybridPreOpenCc(cleanDraft, cleanRefined)
        if (preChecked == cleanDraft && cleanRefined != cleanDraft) {
            return cleanDraft
        }

        val zNorm = normalizeDigits(extractCoreText(cleanDraft))
        val wNorm = normalizeDigits(extractCoreText(preChecked))
        if (zNorm.isEmpty()) return preChecked
        if (wNorm.isEmpty()) return cleanDraft
        if (zNorm == wNorm) return preChecked

        val sharedCount = multisetIntersectionCount(zNorm, wNorm)
        val overlapRatio = sharedCount.toFloat() / minOf(zNorm.length, wNorm.length)
        val accepted = if (zNorm.length <= 4) {
            overlapRatio >= 0.50f
        } else {
            overlapRatio >= 0.25f && sharedCount >= 2
        }
        return if (accepted) preChecked else cleanDraft
    }

    private data class RepeatRun(val repeats: Int, val totalLen: Int)

    private fun hasNewRepetitionAnomaly(wCore: String, zCore: String): Boolean {
        if (hasSingleCharRun(wCore, minRepeat = 3, ignoreDigits = true) &&
            !hasSingleCharRun(zCore, minRepeat = 3, ignoreDigits = true)
        ) {
            return true
        }
        val zHasNgramRepeat = hasConsecutiveNgramRepeat(zCore, minUnit = 2, maxUnit = 8, minRepeats = 2) != null
        if (!zHasNgramRepeat) {
            val wRun = hasConsecutiveNgramRepeat(wCore, minUnit = 2, maxUnit = 8, minRepeats = 2)
            if (wRun != null && (wRun.repeats >= 3 || wRun.totalLen * 100 >= wCore.length * 35)) {
                return true
            }
        }
        return false
    }

    private fun hasSingleCharRun(text: String, minRepeat: Int, ignoreDigits: Boolean): Boolean {
        if (text.length < minRepeat) return false
        var run = 1
        for (i in 1 until text.length) {
            val ch = text[i]
            if (ch == text[i - 1] && (!ignoreDigits || !ch.isDigit())) {
                run++
                if (run >= minRepeat) return true
            } else {
                run = 1
            }
        }
        return false
    }

    private fun hasConsecutiveNgramRepeat(
        text: String,
        minUnit: Int,
        maxUnit: Int,
        minRepeats: Int,
    ): RepeatRun? {
        var best: RepeatRun? = null
        val upperUnit = minOf(maxUnit, text.length / minRepeats)
        for (unit in minUnit..upperUnit) {
            val maxStart = text.length - unit * minRepeats
            var start = 0
            while (start <= maxStart) {
                var repeats = 1
                while (start + (repeats + 1) * unit <= text.length &&
                    matchesRange(text, start, start + repeats * unit, unit)
                ) {
                    repeats++
                }
                if (repeats >= minRepeats) {
                    val totalLen = repeats * unit
                    if (best == null || totalLen > best.totalLen || (totalLen == best.totalLen && repeats > best.repeats)) {
                        best = RepeatRun(repeats = repeats, totalLen = totalLen)
                    }
                    start += totalLen
                } else {
                    start++
                }
            }
        }
        return best
    }

    private fun matchesRange(text: String, startA: Int, startB: Int, len: Int): Boolean {
        for (i in 0 until len) {
            if (text[startA + i] != text[startB + i]) return false
        }
        return true
    }

    private fun multisetIntersectionCount(a: String, b: String): Int {
        val counts = HashMap<Char, Int>(a.length)
        for (ch in a) {
            counts[ch] = (counts[ch] ?: 0) + 1
        }
        var shared = 0
        for (ch in b) {
            val rem = counts[ch] ?: 0
            if (rem > 0) {
                shared++
                counts[ch] = rem - 1
            }
        }
        return shared
    }

    private fun normalizeDigits(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            sb.append(
                when (ch) {
                    '〇', '零' -> '0'
                    '一' -> '1'
                    '二', '兩', '两' -> '2'
                    '三' -> '3'
                    '四' -> '4'
                    '五' -> '5'
                    '六' -> '6'
                    '七' -> '7'
                    '八' -> '8'
                    '九' -> '9'
                    else -> ch
                },
            )
        }
        return sb.toString()
    }

    private fun countCjkIdeographs(text: String): Int {
        var count = 0
        var i = 0
        while (i < text.length) {
            val cp = Character.codePointAt(text, i)
            if (isCjkIdeograph(cp)) count++
            i += Character.charCount(cp)
        }
        return count
    }

    private fun collapseUnicodeWhitespace(text: String): String {
        if (text.isEmpty()) return ""
        val sb = StringBuilder(text.length)
        var pendingSpace = false
        var i = 0
        while (i < text.length) {
            val cp = Character.codePointAt(text, i)
            val isWs = Character.isWhitespace(cp) || Character.isSpaceChar(cp) || cp == 0xFEFF
            if (isWs) {
                if (sb.isNotEmpty()) pendingSpace = true
            } else {
                if (pendingSpace) {
                    sb.append(' ')
                    pendingSpace = false
                }
                sb.appendCodePoint(cp)
            }
            i += Character.charCount(cp)
        }
        return sb.toString()
    }

    private fun isCjkIdeograph(cp: Int): Boolean =
        cp in 0x4E00..0x9FFF ||
            cp in 0x3400..0x4DBF ||
            cp in 0xF900..0xFAFF ||
            cp in 0x20000..0x323AF ||
            cp in 0x2F800..0x2FA1F

    private fun isCjkRadical(cp: Int): Boolean =
        cp in 0x2E80..0x2EFF || cp in 0x2F00..0x2FDF

    private fun isCjkCharOrRadical(cp: Int): Boolean =
        isCjkIdeograph(cp) || isCjkRadical(cp)

    private fun isCjkPunctuation(cp: Int): Boolean =
        cp in 0x3001..0x303F || cp in 0xFF01..0xFF60

    private fun containsJapaneseKana(text: String): Boolean =
        text.any { it.code in 0x3040..0x30FF || it.code in 0x31F0..0x31FF }

    private fun containsKoreanHangul(text: String): Boolean =
        text.any { it.code in 0xAC00..0xD7AF || it.code in 0x1100..0x11FF }
}

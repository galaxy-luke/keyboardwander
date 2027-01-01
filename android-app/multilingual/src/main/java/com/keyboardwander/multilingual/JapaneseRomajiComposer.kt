package com.keyboardwander.multilingual

/**
 * Original MIT-licensed Japanese Romaji -> Hiragana / Katakana composer.
 *
 * Conventions (per design plan):
 *  - MS-IME priority: `ti` -> ち, `di` -> ぢ; loanwords use `thi` -> てぃ (ティ), `dhi` -> でぃ (ディ).
 *  - Long vowel mark: both `-` and `ー` emit `ー` (`ra-men` -> らーめん / ラーメン / ra-men),
 *    while `raamen` produces `らあめん / ラアメン / raamen`.
 *  - Punctuation: `,` -> `、`, `.` -> `。`, `'` preserved for explicit hatsuo `n'` -> ん.
 *  - Space policy: with active composing, commits candidate #0 with NO trailing space;
 *    when idle, emits ASCII space.
 *  - Zero Regex, zero external dependencies.
 */
class JapaneseRomajiComposer : ExtComposer {

    private data class Segment(
        val kana: String,
        val raw: String,
    )

    private val segments = ArrayList<Segment>()
    private val pending = StringBuilder()

    override val hasComposing: Boolean
        get() = segments.isNotEmpty() || pending.isNotEmpty()

    private fun buildDisplayHiragana(finalizeTrailingN: Boolean): String {
        val sb = StringBuilder()
        for (seg in segments) sb.append(seg.kana)
        if (pending.isNotEmpty()) {
            val p = pending.toString()
            if (finalizeTrailingN && p == "n") {
                sb.append('ん')
            } else {
                sb.append(p)
            }
        }
        return sb.toString()
    }

    private fun buildRawRomaji(): String {
        val sb = StringBuilder()
        for (seg in segments) sb.append(seg.raw)
        sb.append(pending)
        return sb.toString()
    }

    private fun buildCandidates(): List<String> {
        if (!hasComposing) return emptyList()
        val hira = buildDisplayHiragana(finalizeTrailingN = true)
        val kata = hiraganaToKatakana(hira)
        val raw = buildRawRomaji()
        val out = ArrayList<String>(3)
        if (hira.isNotEmpty()) out.add(hira)
        if (kata.isNotEmpty() && kata !in out) out.add(kata)
        if (raw.isNotEmpty() && raw !in out) out.add(raw)
        return out
    }

    private fun currentOutcome(commit: String = "", resetShift: Boolean = false): ExtComposeOutcome {
        val composing = buildDisplayHiragana(finalizeTrailingN = false)
        return ExtComposeOutcome(
            commitText = commit,
            composingText = composing,
            candidates = buildCandidates(),
            handled = true,
            resetShift = resetShift,
        )
    }

    override fun onChar(codePoint: Int, shifted: Boolean): ExtComposeOutcome {
        if (!Character.isBmpCodePoint(codePoint)) {
            val committed = flush() + String(Character.toChars(codePoint))
            return ExtComposeOutcome(
                commitText = committed,
                composingText = "",
                candidates = emptyList(),
                handled = true,
                resetShift = shifted,
            )
        }
        val ch = codePoint.toChar()
        if (ch == '-' || ch == 'ー') {
            flushPendingTrailingN()
            segments.add(Segment("ー", ch.toString()))
            val prefixCommit = trimExcessToCommit()
            return currentOutcome(commit = prefixCommit, resetShift = shifted)
        }
        if (ch == ',' || ch == '、') {
            val committed = flush() + "、"
            return ExtComposeOutcome(commitText = committed, composingText = "", candidates = emptyList(), handled = true, resetShift = shifted)
        }
        if (ch == '.' || ch == '。') {
            val committed = flush() + "。"
            return ExtComposeOutcome(commitText = committed, composingText = "", candidates = emptyList(), handled = true, resetShift = shifted)
        }
        if (ch == '\'') {
            if (pending.length == 1 && pending[0] == 'n') {
                segments.add(Segment("ん", "n'"))
                pending.setLength(0)
                val prefixCommit = trimExcessToCommit()
                return currentOutcome(commit = prefixCommit, resetShift = shifted)
            }
            val committed = flush() + "'"
            return ExtComposeOutcome(commitText = committed, composingText = "", candidates = emptyList(), handled = true, resetShift = shifted)
        }
        val lower = ch.lowercaseChar()
        if (lower !in 'a'..'z') {
            val committed = flush() + ch.toString()
            return ExtComposeOutcome(commitText = committed, composingText = "", candidates = emptyList(), handled = true, resetShift = shifted)
        }

        pending.append(lower)
        drainPending()
        val prefixCommit = trimExcessToCommit()
        return currentOutcome(commit = prefixCommit, resetShift = shifted)
    }

    private fun trimExcessToCommit(): String {
        var totalLen = pending.length
        for (seg in segments) totalLen += seg.kana.length
        if (totalLen <= MAX_COMPOSING_LEN) return ""
        val out = StringBuilder()
        while (totalLen > MAX_COMPOSING_LEN && segments.isNotEmpty()) {
            val head = segments.removeAt(0)
            out.append(head.kana)
            totalLen -= head.kana.length
        }
        if (totalLen > MAX_COMPOSING_LEN && pending.isNotEmpty()) {
            val overflow = (totalLen - MAX_COMPOSING_LEN).coerceAtMost(pending.length)
            out.append(pending.substring(0, overflow))
            pending.delete(0, overflow)
        }
        return out.toString()
    }

    private fun flushPendingTrailingN() {
        if (pending.length == 1 && pending[0] == 'n') {
            segments.add(Segment("ん", "n"))
            pending.setLength(0)
        } else if (pending.isNotEmpty()) {
            val p = pending.toString()
            segments.add(Segment(p, p))
            pending.setLength(0)
        }
    }

    private fun drainPending() {
        while (pending.isNotEmpty()) {
            val s = pending.toString()

            // 1. Exact full match in Romaji table (e.g. "ka", "shi", "thi", "kya", "tsu", "nn").
            val exact = ROMAJI_MAP[s]
            if (exact != null) {
                segments.add(Segment(exact, s))
                pending.setLength(0)
                return
            }

            // 2. Hatsuo: 'n' followed by non-vowel, non-'y' (note "nn" is already matched in ROMAJI_MAP).
            if (s.length >= 2 && s[0] == 'n') {
                val c2 = s[1]
                if (c2 !in VOWELS && c2 != 'y') {
                    segments.add(Segment("ん", "n"))
                    pending.deleteCharAt(0)
                    continue
                }
            }

            // 3. Sokuon: double consonant (excluding vowels and 'n') or "tch".
            if (s.length >= 2) {
                val c1 = s[0]
                val c2 = s[1]
                if (c1 !in VOWELS && c1 != 'n' && c1 == c2) {
                    segments.add(Segment("っ", c1.toString()))
                    pending.deleteCharAt(0)
                    continue
                }
                if (s.length >= 3 && s.startsWith("tch")) {
                    segments.add(Segment("っ", "t"))
                    pending.deleteCharAt(0)
                    continue
                }
            }

            // 4. If current buffer is a valid prefix of any Romaji sequence, wait for more keys.
            if (s in ROMAJI_PREFIXES) {
                return
            }

            // 5. Fallback: emit first char literally and retry the rest (e.g. "xk" -> "x" + "k").
            val head = s[0].toString()
            segments.add(Segment(head, head))
            pending.deleteCharAt(0)
        }
    }

    override fun onBackspace(): ExtComposeOutcome {
        if (!hasComposing) {
            return ExtComposeOutcome(handled = false)
        }
        if (pending.isNotEmpty()) {
            pending.setLength(pending.length - 1)
        } else if (segments.isNotEmpty()) {
            val last = segments.removeAt(segments.lastIndex)
            if (last.kana.length > 1) {
                val newKana = last.kana.substring(0, last.kana.length - 1)
                val newRaw = SINGLE_KANA_TO_ROMAJI[newKana] ?: newKana
                segments.add(Segment(newKana, newRaw))
            }
        }
        return if (hasComposing) {
            currentOutcome()
        } else {
            ExtComposeOutcome(commitText = "", composingText = "", candidates = emptyList(), handled = true)
        }
    }

    override fun onSpace(): ExtComposeOutcome {
        if (!hasComposing) {
            return ExtComposeOutcome(commitText = " ", composingText = "", candidates = emptyList(), handled = true)
        }
        // Space commits top candidate (Hiragana) with NO trailing space.
        return ExtComposeOutcome(commitText = flush(), composingText = "", candidates = emptyList(), handled = true)
    }

    override fun onEnter(): ExtComposeOutcome {
        if (!hasComposing) return ExtComposeOutcome(handled = false)
        return ExtComposeOutcome(commitText = flush(), composingText = "", candidates = emptyList(), handled = true)
    }

    override fun onSelectCandidate(index: Int): ExtComposeOutcome {
        val cands = buildCandidates()
        val picked = cands.getOrNull(index) ?: return ExtComposeOutcome(handled = false)
        reset()
        return ExtComposeOutcome(commitText = picked, composingText = "", candidates = emptyList(), handled = true)
    }

    override fun flush(): String {
        val out = buildDisplayHiragana(finalizeTrailingN = true)
        reset()
        return out
    }

    override fun reset() {
        segments.clear()
        pending.setLength(0)
    }

    companion object {
        private val VOWELS = charArrayOf('a', 'i', 'u', 'e', 'o')

        fun hiraganaToKatakana(text: String): String {
            val sb = StringBuilder(text.length)
            for (ch in text) {
                if (ch in '\u3041'..'\u3096') {
                    sb.append((ch.code + 0x60).toChar())
                } else {
                    sb.append(ch)
                }
            }
            return sb.toString()
        }

        private val ROMAJI_MAP: Map<String, String> = linkedMapOf(
            // Basic vowels
            "a" to "あ", "i" to "い", "u" to "う", "e" to "え", "o" to "お",
            // K
            "ka" to "か", "ki" to "き", "ku" to "く", "ke" to "け", "ko" to "こ",
            "kya" to "きゃ", "kyi" to "きぃ", "kyu" to "きゅ", "kye" to "きぇ", "kyo" to "きょ",
            // G
            "ga" to "が", "gi" to "ぎ", "gu" to "ぐ", "ge" to "げ", "go" to "ご",
            "gya" to "ぎゃ", "gyi" to "ぎぃ", "gyu" to "ぎゅ", "gye" to "ぎぇ", "gyo" to "ぎょ",
            // S
            "sa" to "さ", "si" to "し", "shi" to "し", "su" to "す", "se" to "せ", "so" to "そ",
            "sya" to "しゃ", "syi" to "しぃ", "syu" to "しゅ", "sye" to "しぇ", "syo" to "しょ",
            "sha" to "しゃ", "shu" to "しゅ", "she" to "しぇ", "sho" to "しょ",
            // Z / J
            "za" to "ざ", "zi" to "じ", "ji" to "じ", "zu" to "ず", "ze" to "ぜ", "zo" to "ぞ",
            "zya" to "じゃ", "zyi" to "じぃ", "zyu" to "じゅ", "zye" to "じぇ", "zyo" to "じょ",
            "ja" to "じゃ", "ju" to "じゅ", "je" to "じぇ", "jo" to "じょ",
            "jya" to "じゃ", "jyi" to "じぃ", "jyu" to "じゅ", "jye" to "じぇ", "jyo" to "じょ",
            // T / CH (MS-IME: ti -> ち, thi -> てぃ)
            "ta" to "た", "ti" to "ち", "chi" to "ち", "tu" to "つ", "tsu" to "つ", "te" to "て", "to" to "と",
            "tya" to "ちゃ", "tyi" to "ちぃ", "tyu" to "ちゅ", "tye" to "ちぇ", "tyo" to "ちょ",
            "cha" to "ちゃ", "chu" to "ちゅ", "che" to "ちぇ", "cho" to "ちょ",
            "cya" to "ちゃ", "cyi" to "ちぃ", "cyu" to "ちゅ", "cye" to "ちぇ", "cyo" to "ちょ",
            "tsa" to "つぁ", "tsi" to "つぃ", "tse" to "つぇ", "tso" to "つぉ",
            "tha" to "てゃ", "thi" to "てぃ", "thu" to "てゅ", "the" to "てぇ", "tho" to "てょ",
            // D (MS-IME: di -> ぢ, dhi -> でぃ)
            "da" to "だ", "di" to "ぢ", "du" to "づ", "de" to "で", "do" to "ど",
            "dya" to "ぢゃ", "dyi" to "ぢぃ", "dyu" to "ぢゅ", "dye" to "ぢぇ", "dyo" to "ぢょ",
            "dha" to "でゃ", "dhi" to "でぃ", "dhu" to "でゅ", "dhe" to "でぇ", "dho" to "でょ",
            "dwa" to "どぁ", "dwi" to "どぃ", "dwu" to "どぅ", "dwe" to "どぇ", "dwo" to "どぉ",
            "twa" to "とぁ", "twi" to "とぃ", "twu" to "とぅ", "twe" to "とぇ", "two" to "とぉ",
            // N
            "na" to "な", "ni" to "に", "nu" to "ぬ", "ne" to "ね", "no" to "の",
            "nya" to "にゃ", "nyi" to "にぃ", "nyu" to "にゅ", "nye" to "にぇ", "nyo" to "にょ",
            // H / F
            "ha" to "は", "hi" to "ひ", "hu" to "ふ", "fu" to "ふ", "he" to "へ", "ho" to "ほ",
            "hya" to "ひゃ", "hyi" to "ひぃ", "hyu" to "ひゅ", "hye" to "ひぇ", "hyo" to "ひょ",
            "fa" to "ふぁ", "fi" to "ふぃ", "fe" to "ふぇ", "fo" to "ふぉ",
            "fya" to "ふゃ", "fyu" to "ふゅ", "fyo" to "ふょ",
            // B
            "ba" to "ば", "bi" to "び", "bu" to "ぶ", "be" to "べ", "bo" to "ぼ",
            "bya" to "びゃ", "byi" to "びぃ", "byu" to "びゅ", "bye" to "びぇ", "byo" to "びょ",
            // P
            "pa" to "ぱ", "pi" to "ぴ", "pu" to "ぷ", "pe" to "ぺ", "po" to "ぽ",
            "pya" to "ぴゃ", "pyi" to "ぴぃ", "pyu" to "ぴゅ", "pye" to "ぴぇ", "pyo" to "ぴょ",
            // M
            "ma" to "ま", "mi" to "み", "mu" to "む", "me" to "め", "mo" to "も",
            "mya" to "みゃ", "myi" to "みぃ", "myu" to "みゅ", "mye" to "みぇ", "myo" to "みょ",
            // Y
            "ya" to "や", "yu" to "ゆ", "ye" to "いぇ", "yo" to "よ",
            // R
            "ra" to "ら", "ri" to "り", "ru" to "る", "re" to "れ", "ro" to "ろ",
            "rya" to "りゃ", "ryi" to "りぃ", "ryu" to "りゅ", "rye" to "りぇ", "ryo" to "りょ",
            // W
            "wa" to "わ", "wi" to "うぃ", "we" to "うぇ", "wo" to "を",
            // V
            "va" to "ヴぁ", "vi" to "ヴぃ", "vu" to "ヴ", "ve" to "ヴぇ", "vo" to "ヴぉ",
            // Small kana (x / l prefixes)
            "xa" to "ぁ", "xi" to "ぃ", "xu" to "ぅ", "xe" to "ぇ", "xo" to "ぉ",
            "la" to "ぁ", "li" to "ぃ", "lu" to "ぅ", "le" to "ぇ", "lo" to "ぉ",
            "xtu" to "っ", "xtsu" to "っ", "ltu" to "っ", "ltsu" to "っ",
            "xya" to "ゃ", "xyu" to "ゅ", "xyo" to "ょ",
            "lya" to "ゃ", "lyu" to "ゅ", "lyo" to "ょ",
            "xwa" to "ゎ", "lwa" to "ゎ",
            // Explicit hatsuo
            "nn" to "ん", "xn" to "ん",
            // C-shortcuts
            "ca" to "か", "ci" to "し", "cu" to "く", "ce" to "せ", "co" to "こ",
            // Q-shortcuts
            "qa" to "くぁ", "qi" to "くぃ", "qu" to "く", "qe" to "くぇ", "qo" to "くぉ",
        )

        private val SINGLE_KANA_TO_ROMAJI: Map<String, String> = buildMap {
            for ((romaji, kana) in ROMAJI_MAP) {
                if (kana.length == 1 && kana !in this) {
                    put(kana, romaji)
                }
            }
            put("し", "shi")
            put("じ", "ji")
            put("ち", "chi")
            put("つ", "tsu")
            put("ふ", "fu")
        }

        private const val MAX_COMPOSING_LEN = 64

        private val ROMAJI_PREFIXES: Set<String> = buildSet {
            for (key in ROMAJI_MAP.keys) {
                for (len in 1 until key.length) {
                    add(key.substring(0, len))
                }
            }
            add("tc") // prefix for "tch" sokuon
        }
    }
}

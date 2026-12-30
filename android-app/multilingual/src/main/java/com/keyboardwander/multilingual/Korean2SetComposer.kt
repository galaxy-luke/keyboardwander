package com.keyboardwander.multilingual

/**
 * Original MIT-licensed KS X 5002 Korean 2-Set (Dubeolsik) Hangul composer.
 *
 * Key invariants:
 *  - Standalone initial consonant emits a single Hangul Compatibility Jamo (U+3131..U+314E),
 *    never U+1100 + U+1160.
 *  - Syllable composition uses Unicode Hangul formula: 0xAC00 + (L * 21 + V) * 28 + T.
 *  - Automatic re-syllabification splits single and double finals when followed by a vowel.
 *  - Stepwise backspace decomposes double final -> single final -> compound vowel -> vowel -> lead.
 */
class Korean2SetComposer : ExtComposer {

    private var lead: Int = -1
    private var vowel: Int = -1
    private var vowelComposedFrom: Int = -1
    private var tail: Int = 0
    private var tailComposedFrom: Int = 0

    override val hasComposing: Boolean
        get() = lead >= 0 || vowel >= 0

    private fun composingText(): String = when {
        lead >= 0 && vowel >= 0 -> {
            val code = 0xAC00 + (lead * 21 + vowel) * 28 + tail
            code.toChar().toString()
        }
        lead >= 0 -> COMPAT_LEAD[lead].toString()
        vowel >= 0 -> COMPAT_VOWEL[vowel].toString()
        else -> ""
    }

    private fun clearState() {
        lead = -1
        vowel = -1
        vowelComposedFrom = -1
        tail = 0
        tailComposedFrom = 0
    }

    private fun outcome(
        commit: String = "",
        handled: Boolean = true,
        resetShift: Boolean = false,
    ): ExtComposeOutcome =
        ExtComposeOutcome(
            commitText = commit,
            composingText = composingText(),
            candidates = emptyList(),
            handled = handled,
            resetShift = resetShift,
        )

    override fun onChar(codePoint: Int, shifted: Boolean): ExtComposeOutcome {
        if (!Character.isBmpCodePoint(codePoint)) {
            val committed = composingText() + String(Character.toChars(codePoint))
            clearState()
            return ExtComposeOutcome(commitText = committed, composingText = "", handled = true, resetShift = shifted)
        }
        val ch = codePoint.toChar()
        val mappedLead = mapToLeadIndex(ch, shifted)
        if (mappedLead >= 0) {
            return handleConsonant(mappedLead, resetShift = shifted)
        }
        val mappedVowel = mapToVowelIndex(ch, shifted)
        if (mappedVowel >= 0) {
            return handleVowel(mappedVowel, resetShift = shifted)
        }
        // Non-Hangul character flushes any active syllable and passes through.
        val committed = composingText() + codePoint.toChar().toString()
        clearState()
        return ExtComposeOutcome(commitText = committed, composingText = "", handled = true, resetShift = shifted)
    }

    private fun handleConsonant(c: Int, resetShift: Boolean): ExtComposeOutcome {
        var commit = ""
        when {
            lead < 0 && vowel < 0 -> {
                lead = c
            }
            lead >= 0 && vowel < 0 -> {
                commit = composingText()
                clearState()
                lead = c
            }
            lead < 0 && vowel >= 0 -> {
                // Standalone vowel followed by consonant starts a new syllable.
                commit = composingText()
                clearState()
                lead = c
            }
            tail == 0 -> {
                val asTail = LEAD_TO_TAIL[c]
                if (asTail > 0) {
                    tail = asTail
                    tailComposedFrom = 0
                } else {
                    // ㄸ, ㅃ, ㅉ cannot appear as Hangul finals.
                    commit = composingText()
                    clearState()
                    lead = c
                }
            }
            else -> {
                val secondTail = LEAD_TO_TAIL[c]
                val combined = if (tailComposedFrom == 0 && secondTail > 0) {
                    combineDoubleFinal(tail, secondTail)
                } else {
                    0
                }
                if (combined > 0) {
                    tailComposedFrom = tail
                    tail = combined
                } else {
                    commit = composingText()
                    clearState()
                    lead = c
                }
            }
        }
        return outcome(commit = commit, handled = true, resetShift = resetShift)
    }

    private fun handleVowel(v: Int, resetShift: Boolean): ExtComposeOutcome {
        var commit = ""
        when {
            lead < 0 && vowel < 0 -> {
                vowel = v
                vowelComposedFrom = -1
            }
            lead >= 0 && vowel < 0 -> {
                vowel = v
                vowelComposedFrom = -1
            }
            tail == 0 -> {
                val combined = if (vowelComposedFrom < 0) combineCompoundVowel(vowel, v) else -1
                if (combined >= 0) {
                    vowelComposedFrom = vowel
                    vowel = combined
                } else {
                    commit = composingText()
                    clearState()
                    vowel = v
                }
            }
            else -> {
                // Re-syllabification: detach final (or second part of double final) as next syllable's initial.
                val split = splitDoubleFinal(tail)
                val nextLead: Int
                if (split != null) {
                    val prevTail = split.first
                    nextLead = TAIL_TO_LEAD[split.second]
                    tail = prevTail
                    tailComposedFrom = 0
                } else {
                    nextLead = TAIL_TO_LEAD[tail]
                    tail = 0
                    tailComposedFrom = 0
                }
                commit = composingText()
                clearState()
                if (nextLead >= 0) {
                    lead = nextLead
                }
                vowel = v
            }
        }
        return outcome(commit = commit, handled = true, resetShift = resetShift)
    }

    override fun onBackspace(): ExtComposeOutcome {
        if (!hasComposing) {
            return ExtComposeOutcome(handled = false)
        }
        when {
            tail > 0 && tailComposedFrom > 0 -> {
                tail = tailComposedFrom
                tailComposedFrom = 0
            }
            tail > 0 -> {
                tail = 0
            }
            vowel >= 0 && vowelComposedFrom >= 0 -> {
                vowel = vowelComposedFrom
                vowelComposedFrom = -1
            }
            vowel >= 0 -> {
                vowel = -1
            }
            lead >= 0 -> {
                lead = -1
            }
        }
        return outcome(handled = true)
    }

    override fun onSpace(): ExtComposeOutcome {
        val flushed = flush()
        return ExtComposeOutcome(commitText = "$flushed ", composingText = "", handled = true)
    }

    override fun onEnter(): ExtComposeOutcome {
        if (!hasComposing) return ExtComposeOutcome(handled = false)
        return ExtComposeOutcome(commitText = flush(), composingText = "", handled = true)
    }

    override fun onSelectCandidate(index: Int): ExtComposeOutcome = ExtComposeOutcome(handled = false)

    override fun flush(): String {
        val text = composingText()
        clearState()
        return text
    }

    override fun reset() {
        clearState()
    }

    companion object {
        // Single Hangul Compatibility Jamo (U+3131..U+314E) — zero U+1160 filler.
        val COMPAT_LEAD: CharArray = charArrayOf(
            'ㄱ', 'ㄲ', 'ㄴ', 'ㄷ', 'ㄸ', 'ㄹ', 'ㅁ', 'ㅂ', 'ㅃ', 'ㅅ',
            'ㅆ', 'ㅇ', 'ㅈ', 'ㅉ', 'ㅊ', 'ㅋ', 'ㅌ', 'ㅍ', 'ㅎ',
        )

        // Hangul Compatibility Vowels (U+314F..U+3163).
        val COMPAT_VOWEL: CharArray = charArrayOf(
            'ㅏ', 'ㅐ', 'ㅑ', 'ㅒ', 'ㅓ', 'ㅔ', 'ㅕ', 'ㅖ', 'ㅗ', 'ㅘ',
            'ㅙ', 'ㅚ', 'ㅛ', 'ㅜ', 'ㅝ', 'ㅞ', 'ㅟ', 'ㅠ', 'ㅡ', 'ㅢ', 'ㅣ',
        )

        // Lead index (0..18) -> Tail index (1..27), or -1 if disallowed as final (ㄸ, ㅃ, ㅉ).
        internal val LEAD_TO_TAIL = intArrayOf(
            1, 2, 4, 7, -1, 8, 16, 17, -1, 19,
            20, 21, 22, -1, 23, 24, 25, 26, 27,
        )

        // Tail index (0..27) -> Lead index (0..18), or -1 for none / double finals.
        internal val TAIL_TO_LEAD = intArrayOf(
            -1, // 0 none
            0,  // 1 ㄱ
            1,  // 2 ㄲ
            -1, // 3 ㄳ
            2,  // 4 ㄴ
            -1, // 5 ㄵ
            -1, // 6 ㄶ
            3,  // 7 ㄷ
            5,  // 8 ㄹ
            -1, // 9 ㄺ
            -1, // 10 ㄻ
            -1, // 11 ㄼ
            -1, // 12 ㄽ
            -1, // 13 ㄾ
            -1, // 14 ㄿ
            -1, // 15 ㅀ
            6,  // 16 ㅁ
            7,  // 17 ㅂ
            -1, // 18 ㅄ
            9,  // 19 ㅅ
            10, // 20 ㅆ
            11, // 21 ㅇ
            12, // 22 ㅈ
            14, // 23 ㅊ
            15, // 24 ㅋ
            16, // 25 ㅌ
            17, // 26 ㅍ
            18, // 27 ㅎ
        )

        internal fun combineCompoundVowel(v1: Int, v2: Int): Int = when {
            v1 == 8 && v2 == 0 -> 9    // ㅗ + ㅏ = ㅘ
            v1 == 8 && v2 == 1 -> 10   // ㅗ + ㅐ = ㅙ
            v1 == 8 && v2 == 20 -> 11  // ㅗ + ㅣ = ㅚ
            v1 == 13 && v2 == 4 -> 14  // ㅜ + ㅓ = ㅝ
            v1 == 13 && v2 == 5 -> 15  // ㅜ + ㅔ = ㅞ
            v1 == 13 && v2 == 20 -> 16 // ㅜ + ㅣ = ㅟ
            v1 == 18 && v2 == 20 -> 19 // ㅡ + ㅣ = ㅢ
            else -> -1
        }

        internal fun combineDoubleFinal(t1: Int, t2: Int): Int = when {
            t1 == 1 && t2 == 19 -> 3   // ㄱ + ㅅ = ㄳ
            t1 == 4 && t2 == 22 -> 5   // ㄴ + ㅈ = ㄵ
            t1 == 4 && t2 == 27 -> 6   // ㄴ + ㅎ = ㄶ
            t1 == 8 && t2 == 1 -> 9    // ㄹ + ㄱ = ㄺ
            t1 == 8 && t2 == 16 -> 10  // ㄹ + ㅁ = ㄻ
            t1 == 8 && t2 == 17 -> 11  // ㄹ + ㅂ = ㄼ
            t1 == 8 && t2 == 19 -> 12  // ㄹ + ㅅ = ㄽ
            t1 == 8 && t2 == 25 -> 13  // ㄹ + ㅌ = ㄾ
            t1 == 8 && t2 == 26 -> 14  // ㄹ + ㅍ = ㄿ
            t1 == 8 && t2 == 27 -> 15  // ㄹ + ㅎ = ㅀ
            t1 == 17 && t2 == 19 -> 18 // ㅂ + ㅅ = ㅄ
            else -> 0
        }

        internal fun splitDoubleFinal(t: Int): Pair<Int, Int>? = when (t) {
            3 -> 1 to 19
            5 -> 4 to 22
            6 -> 4 to 27
            9 -> 8 to 1
            10 -> 8 to 16
            11 -> 8 to 17
            12 -> 8 to 19
            13 -> 8 to 25
            14 -> 8 to 26
            15 -> 8 to 27
            18 -> 17 to 19
            else -> null
        }

        private fun mapToLeadIndex(ch: Char, shifted: Boolean): Int {
            val direct = COMPAT_LEAD.indexOf(ch)
            if (direct >= 0) return direct
            val useShift = shifted || ch in 'A'..'Z'
            return when (ch.lowercaseChar()) {
                'r' -> if (useShift) 1 else 0   // ㄱ / ㄲ
                's' -> 2                         // ㄴ
                'e' -> if (useShift) 4 else 3   // ㄷ / ㄸ
                'f' -> 5                         // ㄹ
                'a' -> 6                         // ㅁ
                'q' -> if (useShift) 8 else 7   // ㅂ / ㅃ
                't' -> if (useShift) 10 else 9  // ㅅ / ㅆ
                'd' -> 11                        // ㅇ
                'w' -> if (useShift) 13 else 12 // ㅈ / ㅉ
                'c' -> 14                        // ㅊ
                'z' -> 15                        // ㅋ
                'x' -> 16                        // ㅌ
                'v' -> 17                        // ㅍ
                'g' -> 18                        // ㅎ
                else -> -1
            }
        }

        private fun mapToVowelIndex(ch: Char, shifted: Boolean): Int {
            val direct = COMPAT_VOWEL.indexOf(ch)
            if (direct >= 0) return direct
            val useShift = shifted || ch in 'A'..'Z'
            return when (ch.lowercaseChar()) {
                'k' -> 0                         // ㅏ
                'o' -> if (useShift) 3 else 1   // ㅐ / ㅒ
                'i' -> 2                         // ㅑ
                'j' -> 4                         // ㅓ
                'p' -> if (useShift) 7 else 5   // ㅔ / ㅖ
                'u' -> 6                         // ㅕ
                'h' -> 8                         // ㅗ
                'y' -> 12                        // ㅛ
                'n' -> 13                        // ㅜ
                'b' -> 17                        // ㅠ
                'm' -> 18                        // ㅡ
                'l' -> 20                        // ㅣ
                else -> -1
            }
        }
    }
}

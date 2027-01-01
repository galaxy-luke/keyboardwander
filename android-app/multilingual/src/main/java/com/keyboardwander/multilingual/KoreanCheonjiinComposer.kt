package com.keyboardwander.multilingual

/**
 * Original MIT-licensed Samsung Cheonjiin (천지인) 10-key Hangul composer.
 *
 * Implements:
 *  - Authentic `ㅣ` / `ㆍ` (U+318D) / `ㅡ` vowel state machine covering all 21 Hangul vowels.
 *  - 7 cycling consonant groups (`ㄱㅋㄲ`, `ㄴㄹ`, `ㄷㅌㄸ`, `ㅂㅍㅃ`, `ㅅㅎㅆ`, `ㅈㅊㅉ`, `ㅇㅁ`).
 *  - Explicit `→` (U+2192) confirm-separator key for same-group adjacent syllables (`학교`, `안녕`).
 *  - Disallowed-final auto-detach (`오빠`, `가따`, `어쩌`), double finals (`닭`), and automatic
 *    re-syllabification (`달기`).
 *  - Lossless stepwise backspace via bounded vowel history stack. Zero Regex, zero deps.
 */
class KoreanCheonjiinComposer : ExtComposer {

    private var lead: Int = -1
    private var leadGroup: Int = -1
    private var leadCycle: Int = 0
    private var vowelState: Int = V_NONE
    private val vowelHistory = ArrayList<Int>(MAX_VOWEL_HISTORY)
    private var tail: Int = 0
    private var tailComposedFrom: Int = 0
    private var tailGroup: Int = -1
    private var tailCycle: Int = 0

    override val hasComposing: Boolean
        get() = lead >= 0 || vowelState != V_NONE

    private fun isFinalVowel(): Boolean = vowelState in 0..20

    private fun composingText(l: Int = lead, v: Int = vowelState, t: Int = tail): String = when {
        l >= 0 && v in 0..20 -> (0xAC00 + (l * 21 + v) * 28 + t).toChar().toString()
        l >= 0 && v == V_DOT1 -> "${Korean2SetComposer.COMPAT_LEAD[l]}$DOT1_CHAR"
        l >= 0 && v == V_DOT2 -> "${Korean2SetComposer.COMPAT_LEAD[l]}$DOT2_CHAR"
        l >= 0 -> Korean2SetComposer.COMPAT_LEAD[l].toString()
        v in 0..20 -> Korean2SetComposer.COMPAT_VOWEL[v].toString()
        v == V_DOT1 -> DOT1_CHAR.toString()
        v == V_DOT2 -> DOT2_CHAR.toString()
        else -> ""
    }

    private fun clearState() {
        lead = -1
        leadGroup = -1
        leadCycle = 0
        vowelState = V_NONE
        vowelHistory.clear()
        tail = 0
        tailComposedFrom = 0
        tailGroup = -1
        tailCycle = 0
    }

    private fun outcome(commit: String = "", handled: Boolean = true, resetShift: Boolean = false): ExtComposeOutcome =
        ExtComposeOutcome(
            commitText = commit,
            composingText = composingText(),
            candidates = emptyList(),
            handled = handled,
            resetShift = resetShift,
        )

    override fun onChar(codePoint: Int, shifted: Boolean): ExtComposeOutcome {
        if (!Character.isBmpCodePoint(codePoint)) {
            val committed = flush() + String(Character.toChars(codePoint))
            return ExtComposeOutcome(commitText = committed, composingText = "", handled = true, resetShift = shifted)
        }
        val ch = codePoint.toChar()
        if (ch == SEP_CHAR) {
            return ExtComposeOutcome(commitText = flush(), composingText = "", handled = true, resetShift = shifted)
        }
        if (ch == I_CHAR || ch == DOT1_CHAR || ch == EU_CHAR) {
            return handleVowelKey(ch, resetShift = shifted)
        }
        val groupIdx = groupIndexOf(ch)
        if (groupIdx >= 0) {
            return handleConsonantGroup(groupIdx, resetShift = shifted)
        }
        val committed = flush() + ch.toString()
        return ExtComposeOutcome(commitText = committed, composingText = "", handled = true, resetShift = shifted)
    }

    private fun handleConsonantGroup(groupIdx: Int, resetShift: Boolean): ExtComposeOutcome {
        val group = CONSONANT_GROUPS[groupIdx]
        var commit = ""

        when {
            // Case 1: Empty or lead-only state.
            vowelState == V_NONE -> {
                if (lead >= 0 && leadGroup == groupIdx) {
                    leadCycle = (leadCycle + 1) % group.size
                    lead = group[leadCycle]
                } else {
                    if (lead >= 0) {
                        commit = composingText()
                        clearState()
                    }
                    lead = group[0]
                    leadGroup = groupIdx
                    leadCycle = 0
                }
            }

            // Case 2: Standalone vowel or pending dot (no initial lead) -> start new syllable.
            lead < 0 || !isFinalVowel() -> {
                commit = composingText()
                clearState()
                lead = group[0]
                leadGroup = groupIdx
                leadCycle = 0
            }

            // Case 3: Complete L+V with no final yet.
            tail == 0 -> {
                val firstTail = Korean2SetComposer.LEAD_TO_TAIL[group[0]]
                if (firstTail > 0) {
                    tail = firstTail
                    tailComposedFrom = 0
                    tailGroup = groupIdx
                    tailCycle = 0
                } else {
                    commit = composingText()
                    clearState()
                    lead = group[0]
                    leadGroup = groupIdx
                    leadCycle = 0
                }
            }

            // Case 4: Single final consonant present.
            tailComposedFrom == 0 -> {
                if (tailGroup == groupIdx) {
                    val nextCycle = (tailCycle + 1) % group.size
                    val nextLead = group[nextCycle]
                    val nextTail = Korean2SetComposer.LEAD_TO_TAIL[nextLead]
                    if (nextTail > 0) {
                        tail = nextTail
                        tailCycle = nextCycle
                    } else {
                        // Disallowed final (ㄸ, ㅃ, ㅉ): detach cleanly (e.g. 옵 → 옾 → 오 + ㅃ).
                        commit = composingText(lead, vowelState, 0)
                        clearState()
                        lead = nextLead
                        leadGroup = groupIdx
                        leadCycle = nextCycle
                    }
                } else {
                    val secondTail = Korean2SetComposer.LEAD_TO_TAIL[group[0]]
                    val combined = if (secondTail > 0) Korean2SetComposer.combineDoubleFinal(tail, secondTail) else 0
                    if (combined > 0) {
                        tailComposedFrom = tail
                        tail = combined
                        tailGroup = groupIdx
                        tailCycle = 0
                    } else {
                        commit = composingText()
                        clearState()
                        lead = group[0]
                        leadGroup = groupIdx
                        leadCycle = 0
                    }
                }
            }

            // Case 5: Double final consonant present.
            else -> {
                if (tailGroup == groupIdx) {
                    val nextCycle = (tailCycle + 1) % group.size
                    val nextLead = group[nextCycle]
                    val nextTail = Korean2SetComposer.LEAD_TO_TAIL[nextLead]
                    val recombined = if (nextTail > 0) {
                        Korean2SetComposer.combineDoubleFinal(tailComposedFrom, nextTail)
                    } else {
                        0
                    }
                    if (recombined > 0) {
                        tail = recombined
                        tailCycle = nextCycle
                    } else {
                        commit = composingText(lead, vowelState, tailComposedFrom)
                        clearState()
                        lead = nextLead
                        leadGroup = groupIdx
                        leadCycle = nextCycle
                    }
                } else {
                    commit = composingText()
                    clearState()
                    lead = group[0]
                    leadGroup = groupIdx
                    leadCycle = 0
                }
            }
        }
        return outcome(commit = commit, handled = true, resetShift = resetShift)
    }

    private fun handleVowelKey(key: Char, resetShift: Boolean): ExtComposeOutcome {
        var commit = ""
        if (tail > 0) {
            // Re-syllabify: detach single final (or 2nd part of double final) as next syllable's initial.
            val split = Korean2SetComposer.splitDoubleFinal(tail)
            val nextLead: Int
            if (split != null) {
                commit = composingText(lead, vowelState, split.first)
                nextLead = Korean2SetComposer.TAIL_TO_LEAD[split.second]
            } else {
                commit = composingText(lead, vowelState, 0)
                nextLead = Korean2SetComposer.TAIL_TO_LEAD[tail]
            }
            clearState()
            if (nextLead >= 0) {
                lead = nextLead
                val lg = findLeadGroup(nextLead)
                leadGroup = lg.first
                leadCycle = lg.second
            }
        }

        val next = transitionVowel(vowelState, key)
        if (next != V_NONE) {
            if (vowelHistory.size >= MAX_VOWEL_HISTORY) vowelHistory.removeAt(0)
            vowelHistory.add(vowelState)
            vowelState = next
        } else {
            // Unreachable continuation from current vowel -> commit and start fresh with key.
            commit += composingText()
            clearState()
            val fresh = transitionVowel(V_NONE, key)
            vowelHistory.add(V_NONE)
            vowelState = fresh
        }
        return outcome(commit = commit, handled = true, resetShift = resetShift)
    }

    override fun onBackspace(): ExtComposeOutcome {
        if (!hasComposing) return ExtComposeOutcome(handled = false)
        when {
            tail > 0 && tailComposedFrom > 0 -> {
                tail = tailComposedFrom
                tailComposedFrom = 0
                val firstLead = Korean2SetComposer.TAIL_TO_LEAD[tail]
                if (firstLead >= 0) {
                    val lg = findLeadGroup(firstLead)
                    tailGroup = lg.first
                    tailCycle = lg.second
                } else {
                    tailGroup = -1
                    tailCycle = 0
                }
            }
            tail > 0 -> {
                tail = 0
                tailGroup = -1
                tailCycle = 0
            }
            vowelState != V_NONE -> {
                vowelState = if (vowelHistory.isNotEmpty()) {
                    vowelHistory.removeAt(vowelHistory.lastIndex)
                } else {
                    V_NONE
                }
            }
            lead >= 0 -> {
                lead = -1
                leadGroup = -1
                leadCycle = 0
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
        const val I_CHAR = 'ㅣ'
        const val DOT1_CHAR = 'ㆍ' // U+318D Hangul Letter Araea
        private const val DOT2_CHAR = 'ᆢ' // U+318E Hangul Letter Araeae
        const val EU_CHAR = 'ㅡ'
        const val SEP_CHAR = '→' // U+2192

        private const val MAX_VOWEL_HISTORY = 12
        private const val V_NONE = -1
        private const val V_DOT1 = 21
        private const val V_DOT2 = 22

        private val CONSONANT_GROUPS = arrayOf(
            intArrayOf(0, 15, 1),   // 0: ㄱ ㅋ ㄲ
            intArrayOf(2, 5),       // 1: ㄴ ㄹ
            intArrayOf(3, 16, 4),   // 2: ㄷ ㅌ ㄸ
            intArrayOf(7, 17, 8),   // 3: ㅂ ㅍ ㅃ
            intArrayOf(9, 18, 10),  // 4: ㅅ ㅎ ㅆ
            intArrayOf(12, 14, 13), // 5: ㅈ ㅊ ㅉ
            intArrayOf(11, 6),      // 6: ㅇ ㅁ
        )

        private fun groupIndexOf(ch: Char): Int = when (ch) {
            'ㄱ' -> 0
            'ㄴ' -> 1
            'ㄷ' -> 2
            'ㅂ' -> 3
            'ㅅ' -> 4
            'ㅈ' -> 5
            'ㅇ' -> 6
            else -> -1
        }

        private fun findLeadGroup(leadIdx: Int): Pair<Int, Int> {
            for (g in CONSONANT_GROUPS.indices) {
                val arr = CONSONANT_GROUPS[g]
                for (c in arr.indices) {
                    if (arr[c] == leadIdx) return g to c
                }
            }
            return -1 to 0
        }

        private fun transitionVowel(cur: Int, key: Char): Int = when (cur) {
            V_NONE -> when (key) {
                I_CHAR -> 20      // ㅣ
                DOT1_CHAR -> V_DOT1
                EU_CHAR -> 18     // ㅡ
                else -> V_NONE
            }
            V_DOT1 -> when (key) {
                DOT1_CHAR -> V_DOT2
                I_CHAR -> 4       // ㅓ
                EU_CHAR -> 8      // ㅗ
                else -> V_NONE
            }
            V_DOT2 -> when (key) {
                DOT1_CHAR -> V_DOT1
                I_CHAR -> 6       // ㅕ
                EU_CHAR -> 12     // ㅛ
                else -> V_NONE
            }
            20 -> if (key == DOT1_CHAR) 0 else V_NONE  // ㅣ + ㆍ → ㅏ
            0 -> when (key) {                          // ㅏ
                DOT1_CHAR -> 2    // ㅑ
                I_CHAR -> 1       // ㅐ
                else -> V_NONE
            }
            2 -> when (key) {                          // ㅑ
                DOT1_CHAR -> 0    // ㅏ
                I_CHAR -> 3       // ㅒ
                else -> V_NONE
            }
            4 -> when (key) {                          // ㅓ
                I_CHAR -> 5       // ㅔ
                DOT1_CHAR -> 0    // ㅏ
                else -> V_NONE
            }
            6 -> when (key) {                          // ㅕ
                I_CHAR -> 7       // ㅖ
                DOT1_CHAR -> 2    // ㅑ
                else -> V_NONE
            }
            8 -> if (key == I_CHAR) 11 else V_NONE     // ㅗ + ㅣ → ㅚ
            11 -> if (key == DOT1_CHAR) 9 else V_NONE  // ㅚ + ㆍ → ㅘ
            9 -> if (key == I_CHAR) 10 else V_NONE     // ㅘ + ㅣ → ㅙ
            18 -> when (key) {                         // ㅡ
                DOT1_CHAR -> 13   // ㅜ
                I_CHAR -> 19      // ㅢ
                else -> V_NONE
            }
            13 -> when (key) {                         // ㅜ
                DOT1_CHAR -> 17   // ㅠ
                I_CHAR -> 16      // ㅟ
                else -> V_NONE
            }
            17 -> when (key) {                         // ㅠ
                DOT1_CHAR -> 13   // ㅜ
                I_CHAR -> 14      // ㅝ
                else -> V_NONE
            }
            14 -> if (key == I_CHAR) 15 else V_NONE    // ㅝ + ㅣ → ㅞ
            else -> V_NONE
        }
    }
}

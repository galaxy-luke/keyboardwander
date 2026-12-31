package com.keyboardwander.multilingual

/**
 * Original MIT-licensed Khmer NiDA smart syllable cluster composer.
 *
 * Canonical storage order:
 *  `Base` + `(Coeng ្ + Sub)*` + `Register Shifter (៉/៊)` + `Dependent Vowel` + `Above Sign` + `Final Sign`.
 *
 * Prevents dotted circles (`◌`) caused by reversed keystroke order (e.g. `ក + ិ + ៉ → ក៉ិ`,
 * `ក + ំ + ា → កាំ`, `ក + ា + ្ + រ → ក្រា`), guards duplicate Coeng/signs, and provides
 * lossless stepwise backspace via a snapshot stack. Zero Regex, zero `java.text.Normalizer`.
 */
class KhmerNidaComposer : ExtComposer {

    private data class ClusterState(
        val base: Char = '\u0000',
        val subscripts: List<Char> = emptyList(),
        val pendingCoeng: Boolean = false,
        val shifter: Char = '\u0000',
        val vowel: Char = '\u0000',
        val aboveSign: Char = '\u0000',
        val finalSign: Char = '\u0000',
    ) {
        val isEmpty: Boolean
            get() = base == '\u0000' &&
                subscripts.isEmpty() &&
                !pendingCoeng &&
                shifter == '\u0000' &&
                vowel == '\u0000' &&
                aboveSign == '\u0000' &&
                finalSign == '\u0000'

        fun render(): String {
            if (isEmpty) return ""
            val sb = StringBuilder(10)
            if (base != '\u0000') sb.append(base)
            for (sub in subscripts) {
                sb.append(COENG)
                sb.append(sub)
            }
            if (pendingCoeng) sb.append(COENG)
            if (shifter != '\u0000') sb.append(shifter)
            if (vowel != '\u0000') sb.append(vowel)
            if (aboveSign != '\u0000') sb.append(aboveSign)
            if (finalSign != '\u0000') sb.append(finalSign)
            return sb.toString()
        }
    }

    private var state = ClusterState()
    private val history = ArrayList<ClusterState>(12)

    override val hasComposing: Boolean
        get() = !state.isEmpty

    override fun onChar(codePoint: Int, shifted: Boolean): ExtComposeOutcome {
        if (!Character.isBmpCodePoint(codePoint)) {
            val committed = flush() + String(Character.toChars(codePoint))
            return ExtComposeOutcome(commitText = committed, composingText = "", handled = true, resetShift = shifted)
        }
        val ch = codePoint.toChar()

        // 1. Base consonant or independent vowel.
        if (isBaseChar(ch)) {
            if (state.base != '\u0000' && state.pendingCoeng && isConsonant(ch) && state.subscripts.size < MAX_SUBSCRIPTS) {
                pushAndSet(state.copy(subscripts = state.subscripts + ch, pendingCoeng = false))
                return ExtComposeOutcome(composingText = state.render(), handled = true, resetShift = shifted)
            }
            if (state.base == '\u0000') {
                pushAndSet(ClusterState(base = ch))
                return ExtComposeOutcome(composingText = state.render(), handled = true, resetShift = shifted)
            }
            val committed = flush()
            pushAndSet(ClusterState(base = ch))
            return ExtComposeOutcome(commitText = committed, composingText = state.render(), handled = true, resetShift = shifted)
        }

        // 2. Coeng subscript marker (្ U+17D2).
        if (ch == COENG) {
            if (state.base == '\u0000') {
                val committed = flush() + ch.toString()
                return ExtComposeOutcome(commitText = committed, composingText = "", handled = true, resetShift = shifted)
            }
            if (state.pendingCoeng || state.subscripts.size >= MAX_SUBSCRIPTS) {
                return ExtComposeOutcome(composingText = state.render(), handled = true, resetShift = shifted)
            }
            pushAndSet(state.copy(pendingCoeng = true))
            return ExtComposeOutcome(composingText = state.render(), handled = true, resetShift = shifted)
        }

        // 3. Register shifters (៉ U+17C9 / ៊ U+17CA).
        if (isShifter(ch)) {
            return applyMark(ch) { if (it.shifter == ch) null else it.copy(shifter = ch) }.copy(resetShift = shifted)
        }

        // 4. Dependent vowels (U+17B6..U+17C5).
        if (isDependentVowel(ch)) {
            return applyMark(ch) { if (it.vowel == ch) null else it.copy(vowel = ch) }.copy(resetShift = shifted)
        }

        // 5. Above signs (U+17CB..U+17D1, U+17D3).
        if (isAboveSign(ch)) {
            return applyMark(ch) { if (it.aboveSign == ch) null else it.copy(aboveSign = ch) }.copy(resetShift = shifted)
        }

        // 6. Final signs (ំ U+17C6, ះ U+17C7, ៈ U+17C8).
        if (isFinalSign(ch)) {
            return applyMark(ch) { if (it.finalSign == ch) null else it.copy(finalSign = ch) }.copy(resetShift = shifted)
        }

        // 7. Digits, punctuation (។ ៕), or non-Khmer chars flush active cluster.
        val committed = flush() + ch.toString()
        return ExtComposeOutcome(commitText = committed, composingText = "", handled = true, resetShift = shifted)
    }

    private fun applyMark(
        ch: Char,
        transform: (ClusterState) -> ClusterState?,
    ): ExtComposeOutcome {
        if (state.base == '\u0000') {
            val committed = flush() + ch.toString()
            return ExtComposeOutcome(commitText = committed, composingText = "", handled = true)
        }
        val next = transform(state)
        if (next == null) {
            if (state.pendingCoeng) {
                pushAndSet(state.copy(pendingCoeng = false))
            }
            return ExtComposeOutcome(composingText = state.render(), handled = true)
        }
        val cleaned = if (next.pendingCoeng) next.copy(pendingCoeng = false) else next
        pushAndSet(cleaned)
        return ExtComposeOutcome(composingText = state.render(), handled = true)
    }

    private fun pushAndSet(next: ClusterState) {
        if (history.size < MAX_HISTORY) {
            history.add(state)
        }
        state = next
    }

    override fun onBackspace(): ExtComposeOutcome {
        if (!hasComposing) return ExtComposeOutcome(handled = false)
        state = if (history.isNotEmpty()) {
            history.removeAt(history.lastIndex)
        } else {
            ClusterState()
        }
        return ExtComposeOutcome(composingText = state.render(), handled = true)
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
        val out = state.render()
        reset()
        return out
    }

    override fun reset() {
        state = ClusterState()
        history.clear()
    }

    companion object {
        private const val MAX_SUBSCRIPTS = 2
        private const val MAX_HISTORY = 24
        private const val COENG = '\u17D2'

        private fun isConsonant(ch: Char): Boolean = ch in '\u1780'..'\u17A2'

        private fun isBaseChar(ch: Char): Boolean =
            isConsonant(ch) || ch in '\u17A3'..'\u17B3'

        private fun isDependentVowel(ch: Char): Boolean = ch in '\u17B6'..'\u17C5'

        private fun isShifter(ch: Char): Boolean = ch == '\u17C9' || ch == '\u17CA'

        private fun isAboveSign(ch: Char): Boolean =
            ch in '\u17CB'..'\u17D1' || ch == '\u17D3'

        private fun isFinalSign(ch: Char): Boolean =
            ch == '\u17C6' || ch == '\u17C7' || ch == '\u17C8'
    }
}

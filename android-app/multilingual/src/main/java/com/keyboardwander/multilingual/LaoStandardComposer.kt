package com.keyboardwander.multilingual

/**
 * Original MIT-licensed Lao Unicode smart syllable cluster composer.
 *
 * Canonical storage order:
 *  `Base Consonant` + `Subjoined Lo (ຼ)` + `Above/Below Vowel` + `Tone/Cancel Mark` + `ຳ/ໍ`.
 *
 * Keeps visual pre-base vowels (`ເ ແ ໂ ໃ ໄ`) directly in front of the consonant without
 * reordering, while auto-reordering above/below vowels before tone marks (`ກ + ້ + ິ → ກິ້`,
 * `ຫ + ້ + ຼ + ິ → ຫຼິ້`, `ກ + ໍ + ່ → ກໍ່`, `ກ + ຳ + ້ → ກ້ຳ`). Zero Regex, zero `Normalizer`.
 */
class LaoStandardComposer : ExtComposer {

    private data class ClusterState(
        val base: Char = '\u0000',
        val subLo: Boolean = false,
        val vowel: Char = '\u0000',
        val tone: Char = '\u0000',
        val amOrNikhahit: Char = '\u0000',
    ) {
        val isEmpty: Boolean
            get() = base == '\u0000' &&
                !subLo &&
                vowel == '\u0000' &&
                tone == '\u0000' &&
                amOrNikhahit == '\u0000'

        fun render(): String {
            if (isEmpty) return ""
            val sb = StringBuilder(6)
            if (base != '\u0000') sb.append(base)
            if (subLo) sb.append(SUB_LO)
            if (vowel != '\u0000') sb.append(vowel)
            if (tone != '\u0000') sb.append(tone)
            if (amOrNikhahit != '\u0000') sb.append(amOrNikhahit)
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

        // 1. Base consonant starts a cluster.
        if (isBaseConsonant(ch)) {
            val committed = flush()
            pushAndSet(ClusterState(base = ch))
            return ExtComposeOutcome(commitText = committed, composingText = state.render(), handled = true, resetShift = shifted)
        }

        // 2. Subjoined Lo (ຼ U+0EBC).
        if (ch == SUB_LO) {
            return applyMark(ch) { if (it.subLo) null else it.copy(subLo = true) }.copy(resetShift = shifted)
        }

        // 3. Combining above/below vowels.
        if (isCombiningVowel(ch)) {
            return applyMark(ch) { if (it.vowel == ch) null else it.copy(vowel = ch) }.copy(resetShift = shifted)
        }

        // 4. Tone marks (U+0EC8..U+0ECB) and cancellation mark (໌ U+0ECC).
        if (isToneOrCancel(ch)) {
            return applyMark(ch) { if (it.tone == ch) null else it.copy(tone = ch) }.copy(resetShift = shifted)
        }

        // 5. AM (ຳ U+0EB3) and Nikhahit (ໍ U+0ECD) emitted after tone.
        if (isAmOrNikhahit(ch)) {
            return applyMark(ch) { if (it.amOrNikhahit == ch) null else it.copy(amOrNikhahit = ch) }.copy(resetShift = shifted)
        }

        // 6. Visual pre-base vowels (ເ ແ ໂ ໃ ໄ), spacing vowels (ະ າ ຽ), digits, ໆ/ຯ/₭, or non-Lao.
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
        val next = transform(state) ?: return ExtComposeOutcome(composingText = state.render(), handled = true)
        pushAndSet(next)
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
        private const val MAX_HISTORY = 24
        private const val SUB_LO = '\u0EBC'

        private fun isBaseConsonant(ch: Char): Boolean =
            ch in '\u0E81'..'\u0EAE' || ch == '\u0EDC' || ch == '\u0EDD'

        private fun isCombiningVowel(ch: Char): Boolean = when (ch) {
            '\u0EB1', // ັ
            '\u0EB4', // ິ
            '\u0EB5', // ີ
            '\u0EB6', // ຶ
            '\u0EB7', // ື
            '\u0EB8', // ຸ
            '\u0EB9', // ູ
            '\u0EBB', // ົ
            -> true
            else -> false
        }

        private fun isToneOrCancel(ch: Char): Boolean = ch in '\u0EC8'..'\u0ECC'

        private fun isAmOrNikhahit(ch: Char): Boolean = ch == '\u0EB3' || ch == '\u0ECD'
    }
}

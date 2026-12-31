package com.keyboardwander.multilingual

/**
 * Original MIT-licensed Myanmar Unicode smart syllable composer (UTN #11 / HarfBuzz order).
 *
 * Ergonomic invariants:
 *  - Supports Bagan Keyboard / Gboard visual-order typing where `ေ` (U+1031) or `ြ` (U+103C)
 *    is pressed before the base consonant (`ေ + က → ကေ`, `ြ + က → ကြ`, `ေ + ြ + က → ကြေ`).
 *  - Reorders stacked consonants (`္`), medials (`ျ < ြ < ွ < ှ`), pre-vowel `ေ`,
 *    above/below/post vowels (`ိ/ီ/ဲ` before `ု/ူ` before `ာ/ါ`), anusvara (`ံ`), asat (`်`),
 *    dot below (`့`), and visarga (`း`) into canonical Unicode storage order to prevent dotted circles.
 *  - Handles Kinzi (`င + ် + ္ + C → င်္C`).
 *  - Zero Regex, zero `java.text.Normalizer`, lossless stepwise backspace via snapshot stack.
 */
class MyanmarUnicodeComposer : ExtComposer {

    private data class ClusterState(
        val kinziPrefix: Boolean = false,
        val base: Char = '\u0000',
        val stacked: List<Char> = emptyList(),
        val pendingVirama: Boolean = false,
        val hasY: Boolean = false,
        val hasR: Boolean = false,
        val preBaseR: Boolean = false,
        val hasW: Boolean = false,
        val hasH: Boolean = false,
        val eVowel: Boolean = false,
        val aboveVowel: Char = '\u0000',
        val belowVowel: Char = '\u0000',
        val postVowel: Char = '\u0000',
        val anusvara: Boolean = false,
        val asat: Boolean = false,
        val dotBelow: Boolean = false,
        val visarga: Boolean = false,
    ) {
        val isEmpty: Boolean
            get() = !kinziPrefix &&
                base == '\u0000' &&
                stacked.isEmpty() &&
                !pendingVirama &&
                !hasY && !hasR && !hasW && !hasH &&
                !eVowel &&
                aboveVowel == '\u0000' &&
                belowVowel == '\u0000' &&
                postVowel == '\u0000' &&
                !anusvara && !asat && !dotBelow && !visarga

        fun render(): String {
            if (isEmpty) return ""
            val sb = StringBuilder(12)
            if (kinziPrefix) {
                sb.append('\u1004') // င
                sb.append('\u103A') // ်
                sb.append('\u1039') // ္
            }
            if (base == '\u0000') {
                // Visual preview while waiting for the base consonant after pre-base ေ / ြ.
                if (eVowel) sb.append(E_VOWEL)
                if (hasR) sb.append(MEDIAL_R)
                if (hasY) sb.append(MEDIAL_Y)
                if (hasW) sb.append(MEDIAL_W)
                if (hasH) sb.append(MEDIAL_H)
                return sb.toString()
            }
            sb.append(base)
            for (sub in stacked) {
                sb.append(VIRAMA)
                sb.append(sub)
            }
            if (pendingVirama) sb.append(VIRAMA)
            if (hasY) sb.append(MEDIAL_Y)
            if (hasR) sb.append(MEDIAL_R)
            if (hasW) sb.append(MEDIAL_W)
            if (hasH) sb.append(MEDIAL_H)
            if (eVowel) sb.append(E_VOWEL)
            if (aboveVowel != '\u0000') sb.append(aboveVowel)
            if (belowVowel != '\u0000') sb.append(belowVowel)
            if (postVowel != '\u0000') sb.append(postVowel)
            if (anusvara) sb.append(ANUSVARA)
            if (asat) sb.append(ASAT)
            if (dotBelow) sb.append(DOT_BELOW)
            if (visarga) sb.append(VISARGA)
            return sb.toString()
        }

        fun hasPostEVowelOrFinal(): Boolean =
            aboveVowel != '\u0000' ||
                belowVowel != '\u0000' ||
                postVowel != '\u0000' ||
                anusvara || asat || dotBelow || visarga

        fun hasAnyVowelOrFinal(): Boolean = eVowel || hasPostEVowelOrFinal()

        fun isPureNgaAsat(): Boolean =
            !kinziPrefix &&
                base == '\u1004' &&
                stacked.isEmpty() &&
                !pendingVirama &&
                !hasY && !hasR && !hasW && !hasH &&
                !eVowel &&
                aboveVowel == '\u0000' &&
                belowVowel == '\u0000' &&
                postVowel == '\u0000' &&
                !anusvara &&
                asat &&
                !dotBelow &&
                !visarga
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
            if (state.base != '\u0000' && state.pendingVirama && isConsonant(ch) && state.stacked.size < MAX_STACKED) {
                val next = state.copy(stacked = state.stacked + ch, pendingVirama = false)
                pushAndSet(next)
                return ExtComposeOutcome(composingText = state.render(), handled = true, resetShift = shifted)
            }
            if (state.base == '\u0000') {
                val next = state.copy(base = ch, pendingVirama = false)
                pushAndSet(next)
                return ExtComposeOutcome(composingText = state.render(), handled = true, resetShift = shifted)
            }
            val committed = flush()
            pushAndSet(ClusterState(base = ch))
            return ExtComposeOutcome(commitText = committed, composingText = state.render(), handled = true, resetShift = shifted)
        }

        // 2. Virama / subjoined stacker (္ U+1039) or Kinzi trigger (င + ် + ္).
        if (ch == VIRAMA) {
            if (state.isPureNgaAsat()) {
                pushAndSet(ClusterState(kinziPrefix = true))
                return ExtComposeOutcome(composingText = state.render(), handled = true, resetShift = shifted)
            }
            if (state.base == '\u0000' || state.pendingVirama || state.stacked.size >= MAX_STACKED) {
                return ExtComposeOutcome(composingText = state.render(), handled = true, resetShift = shifted)
            }
            pushAndSet(state.copy(pendingVirama = true))
            return ExtComposeOutcome(composingText = state.render(), handled = true, resetShift = shifted)
        }

        // 3. Medials (ျ ြ ွ ှ). Allow visual pre-base ြ before consonant.
        when (ch) {
            MEDIAL_Y -> return applyMark(ch, requireBase = true) { if (it.hasY) null else it.copy(hasY = true) }.copy(resetShift = shifted)
            MEDIAL_R -> {
                if (state.base != '\u0000' &&
                    (state.hasPostEVowelOrFinal() || (state.hasR && (state.preBaseR || state.hasAnyVowelOrFinal())))
                ) {
                    val committed = flush()
                    pushAndSet(ClusterState(hasR = true, preBaseR = true))
                    return ExtComposeOutcome(commitText = committed, composingText = state.render(), handled = true, resetShift = shifted)
                }
                return applyMark(ch, requireBase = false) {
                    if (it.hasR) null else it.copy(hasR = true, preBaseR = it.preBaseR || it.base == '\u0000')
                }.copy(resetShift = shifted)
            }
            MEDIAL_W -> return applyMark(ch, requireBase = true) { if (it.hasW) null else it.copy(hasW = true) }.copy(resetShift = shifted)
            MEDIAL_H -> return applyMark(ch, requireBase = true) { if (it.hasH) null else it.copy(hasH = true) }.copy(resetShift = shifted)
        }

        // 4. Pre-base visual vowel ေ (U+1031).
        if (ch == E_VOWEL) {
            if (state.base != '\u0000' && (state.eVowel || state.hasPostEVowelOrFinal())) {
                val committed = flush()
                pushAndSet(ClusterState(eVowel = true))
                return ExtComposeOutcome(commitText = committed, composingText = state.render(), handled = true, resetShift = shifted)
            }
            return applyMark(ch, requireBase = false) { if (it.eVowel) null else it.copy(eVowel = true) }.copy(resetShift = shifted)
        }

        // 5. Mutually exclusive above / below / post vowels.
        if (isAboveVowel(ch)) {
            return applyMark(ch, requireBase = true) { if (it.aboveVowel == ch) null else it.copy(aboveVowel = ch) }.copy(resetShift = shifted)
        }
        if (isBelowVowel(ch)) {
            return applyMark(ch, requireBase = true) { if (it.belowVowel == ch) null else it.copy(belowVowel = ch) }.copy(resetShift = shifted)
        }
        if (isPostVowel(ch)) {
            return applyMark(ch, requireBase = true) { if (it.postVowel == ch) null else it.copy(postVowel = ch) }.copy(resetShift = shifted)
        }

        // 6. Anusvara, Asat, Dot Below, Visarga.
        when (ch) {
            ANUSVARA -> return applyMark(ch, requireBase = true) { if (it.anusvara) null else it.copy(anusvara = true) }.copy(resetShift = shifted)
            ASAT -> return applyMark(ch, requireBase = true) { if (it.asat) null else it.copy(asat = true) }.copy(resetShift = shifted)
            DOT_BELOW -> return applyMark(ch, requireBase = true) { if (it.dotBelow) null else it.copy(dotBelow = true) }.copy(resetShift = shifted)
            VISARGA -> return applyMark(ch, requireBase = true) { if (it.visarga) null else it.copy(visarga = true) }.copy(resetShift = shifted)
        }

        // 7. Digits, punctuation (၊ ။), or non-Myanmar characters flush active cluster.
        val committed = flush() + ch.toString()
        return ExtComposeOutcome(commitText = committed, composingText = "", handled = true, resetShift = shifted)
    }

    private fun applyMark(
        ch: Char,
        requireBase: Boolean,
        transform: (ClusterState) -> ClusterState?,
    ): ExtComposeOutcome {
        if (requireBase && state.base == '\u0000') {
            val committed = flush() + ch.toString()
            return ExtComposeOutcome(commitText = committed, composingText = "", handled = true)
        }
        val next = transform(state)
        if (next == null) {
            if (state.pendingVirama) {
                pushAndSet(state.copy(pendingVirama = false))
            }
            return ExtComposeOutcome(composingText = state.render(), handled = true)
        }
        val cleaned = if (next.pendingVirama) next.copy(pendingVirama = false) else next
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
        private const val MAX_STACKED = 2
        private const val MAX_HISTORY = 24
        private const val VIRAMA = '\u1039'
        private const val ASAT = '\u103A'
        private const val MEDIAL_Y = '\u103B'
        private const val MEDIAL_R = '\u103C'
        private const val MEDIAL_W = '\u103D'
        private const val MEDIAL_H = '\u103E'
        private const val E_VOWEL = '\u1031'
        private const val ANUSVARA = '\u1036'
        private const val DOT_BELOW = '\u1037'
        private const val VISARGA = '\u1038'

        private fun isConsonant(ch: Char): Boolean = ch in '\u1000'..'\u1021' || ch == '\u103F'

        private fun isBaseChar(ch: Char): Boolean =
            isConsonant(ch) || ch in '\u1023'..'\u102A' || ch == '\u104E'

        private fun isAboveVowel(ch: Char): Boolean =
            ch == '\u102D' || ch == '\u102E' || ch == '\u1032'

        private fun isBelowVowel(ch: Char): Boolean =
            ch == '\u102F' || ch == '\u1030'

        private fun isPostVowel(ch: Char): Boolean =
            ch == '\u102C' || ch == '\u102B'
    }
}

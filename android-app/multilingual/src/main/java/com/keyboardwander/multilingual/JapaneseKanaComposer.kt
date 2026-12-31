package com.keyboardwander.multilingual

/**
 * Original MIT-licensed direct-kana composer for the Japanese 12-key 50-on Flick keyboard.
 *
 * Pure-flick semantics: tapping the same key twice emits repeated kana (`あ` + `あ` → `ああ`),
 * while `゛゜小` (U+309B) cycles dakuten / handakuten / small-kana on the trailing character.
 * Outputs `[hiragana, katakana]` candidates so `ExtModeBridge` can prepend exact, DP sentence,
 * and prefix Kanji results from the optional `lang_ja_kanji.fkdict` pack (mounted via `"ja_kanji"` slot).
 */
class JapaneseKanaComposer : ExtComposer {

    private val kanaBuf = StringBuilder()

    override val hasComposing: Boolean
        get() = kanaBuf.isNotEmpty()

    private fun buildCandidates(): List<String> {
        if (kanaBuf.isEmpty()) return emptyList()
        val hira = kanaBuf.toString()
        val kata = JapaneseRomajiComposer.hiraganaToKatakana(hira)
        return if (kata.isNotEmpty() && kata != hira) listOf(hira, kata) else listOf(hira)
    }

    private fun currentOutcome(commit: String = "", resetShift: Boolean = false): ExtComposeOutcome =
        ExtComposeOutcome(
            commitText = commit,
            composingText = kanaBuf.toString(),
            candidates = buildCandidates(),
            handled = true,
            resetShift = resetShift,
        )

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
        if (codePoint == DAKUTEN_CYCLE_CODE) {
            if (kanaBuf.isNotEmpty()) {
                val lastIdx = kanaBuf.length - 1
                val next = cycleVariant(kanaBuf[lastIdx])
                if (next != '\u0000') {
                    kanaBuf.setCharAt(lastIdx, next)
                }
            }
            return currentOutcome(resetShift = shifted)
        }
        val ch = codePoint.toChar()
        if (isComposableKana(ch)) {
            var prefixCommit = ""
            if (kanaBuf.length >= MAX_COMPOSING_LEN) {
                prefixCommit = flush()
            }
            kanaBuf.append(ch)
            return currentOutcome(commit = prefixCommit, resetShift = shifted)
        }
        val committed = flush() + ch.toString()
        return ExtComposeOutcome(
            commitText = committed,
            composingText = "",
            candidates = emptyList(),
            handled = true,
            resetShift = shifted,
        )
    }

    override fun onBackspace(): ExtComposeOutcome {
        if (kanaBuf.isEmpty()) return ExtComposeOutcome(handled = false)
        kanaBuf.setLength(kanaBuf.length - 1)
        return if (kanaBuf.isEmpty()) {
            ExtComposeOutcome(commitText = "", composingText = "", candidates = emptyList(), handled = true)
        } else {
            currentOutcome()
        }
    }

    override fun onSpace(): ExtComposeOutcome {
        if (kanaBuf.isEmpty()) {
            return ExtComposeOutcome(commitText = " ", composingText = "", candidates = emptyList(), handled = true)
        }
        return ExtComposeOutcome(commitText = flush(), composingText = "", candidates = emptyList(), handled = true)
    }

    override fun onEnter(): ExtComposeOutcome {
        if (kanaBuf.isEmpty()) return ExtComposeOutcome(handled = false)
        return ExtComposeOutcome(commitText = flush(), composingText = "", candidates = emptyList(), handled = true)
    }

    override fun onSelectCandidate(index: Int): ExtComposeOutcome {
        val picked = buildCandidates().getOrNull(index) ?: return ExtComposeOutcome(handled = false)
        reset()
        return ExtComposeOutcome(commitText = picked, composingText = "", candidates = emptyList(), handled = true)
    }

    override fun flush(): String {
        val out = kanaBuf.toString()
        kanaBuf.setLength(0)
        return out
    }

    override fun reset() {
        kanaBuf.setLength(0)
    }

    companion object {
        const val DAKUTEN_CYCLE_CODE: Int = '゛'.code // U+309B standard Kana block
        private const val MAX_COMPOSING_LEN = 48

        private fun isComposableKana(ch: Char): Boolean =
            ch in '\u3041'..'\u3096' || ch in '\u30A1'..'\u30F6' || ch == 'ー'

        private fun cycleVariant(ch: Char): Char = when (ch) {
            'あ' -> 'ぁ'; 'ぁ' -> 'あ'
            'い' -> 'ぃ'; 'ぃ' -> 'い'
            'う' -> 'ぅ'; 'ぅ' -> 'ゔ'; 'ゔ' -> 'う'
            'え' -> 'ぇ'; 'ぇ' -> 'え'
            'お' -> 'ぉ'; 'ぉ' -> 'お'
            'か' -> 'が'; 'が' -> 'か'
            'き' -> 'ぎ'; 'ぎ' -> 'き'
            'く' -> 'ぐ'; 'ぐ' -> 'く'
            'け' -> 'げ'; 'げ' -> 'け'
            'こ' -> 'ご'; 'ご' -> 'こ'
            'さ' -> 'ざ'; 'ざ' -> 'さ'
            'し' -> 'じ'; 'じ' -> 'し'
            'す' -> 'ず'; 'ず' -> 'す'
            'せ' -> 'ぜ'; 'ぜ' -> 'せ'
            'そ' -> 'ぞ'; 'ぞ' -> 'そ'
            'た' -> 'だ'; 'だ' -> 'た'
            'ち' -> 'ぢ'; 'ぢ' -> 'ち'
            'つ' -> 'っ'; 'っ' -> 'づ'; 'づ' -> 'つ'
            'て' -> 'で'; 'で' -> 'て'
            'と' -> 'ど'; 'ど' -> 'と'
            'は' -> 'ば'; 'ば' -> 'ぱ'; 'ぱ' -> 'は'
            'ひ' -> 'び'; 'び' -> 'ぴ'; 'ぴ' -> 'ひ'
            'ふ' -> 'ぶ'; 'ぶ' -> 'ぷ'; 'ぷ' -> 'ふ'
            'へ' -> 'べ'; 'べ' -> 'ぺ'; 'ぺ' -> 'へ'
            'ほ' -> 'ぼ'; 'ぼ' -> 'ぽ'; 'ぽ' -> 'ほ'
            'や' -> 'ゃ'; 'ゃ' -> 'や'
            'ゆ' -> 'ゅ'; 'ゅ' -> 'ゆ'
            'よ' -> 'ょ'; 'ょ' -> 'よ'
            'わ' -> 'ゎ'; 'ゎ' -> 'わ'
            else -> '\u0000'
        }
    }
}

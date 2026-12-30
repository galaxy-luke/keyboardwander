package com.keyboardwander.multilingual

/**
 * Original MIT-licensed Vietnamese Telex composer.
 *
 * Strict ART/JVM parity invariants:
 *  - ZERO Regex usage (Android ICU4C safety).
 *  - ZERO `java.text.Normalizer` usage; uses precomposed Unicode lookup tables.
 *  - Deterministic replay from `rawKeys` so stepwise backspace never leaks stale state.
 *  - New-style orthography for oa/oe/uy (tone placed on the 2nd vowel: hoà, hoè, thuỷ).
 *  - Explicit escape rules: double tone key (`pass`), triple vowel (`boook` -> `book`,
 *    `goood` -> `good`, `freee` -> `free`), and non-standard triple `d` (`adddress` -> `address`).
 */
class VietnameseTelexComposer : ExtComposer {

    private val rawKeys = StringBuilder()

    override val hasComposing: Boolean
        get() = rawKeys.isNotEmpty()

    override fun onChar(codePoint: Int, shifted: Boolean): ExtComposeOutcome {
        val rawCh = codePoint.toChar()
        val ch = if (shifted && rawCh in 'a'..'z') rawCh.uppercaseChar() else rawCh
        if (!isAsciiLetter(ch)) {
            val committed = render(rawKeys.toString()) + ch.toString()
            rawKeys.setLength(0)
            return ExtComposeOutcome(
                commitText = committed,
                composingText = "",
                handled = true,
                resetShift = shifted,
            )
        }
        var prefixCommit = ""
        if (rawKeys.length >= MAX_WORD_LEN) {
            prefixCommit = render(rawKeys.toString())
            rawKeys.setLength(0)
        }
        rawKeys.append(ch)
        return ExtComposeOutcome(
            commitText = prefixCommit,
            composingText = render(rawKeys.toString()),
            handled = true,
            resetShift = shifted,
        )
    }

    override fun onBackspace(): ExtComposeOutcome {
        if (rawKeys.isEmpty()) return ExtComposeOutcome(handled = false)
        rawKeys.setLength(rawKeys.length - 1)
        return ExtComposeOutcome(composingText = render(rawKeys.toString()), handled = true)
    }

    override fun onSpace(): ExtComposeOutcome {
        val flushed = flush()
        return ExtComposeOutcome(commitText = "$flushed ", composingText = "", handled = true)
    }

    override fun onEnter(): ExtComposeOutcome {
        if (rawKeys.isEmpty()) return ExtComposeOutcome(handled = false)
        return ExtComposeOutcome(commitText = flush(), composingText = "", handled = true)
    }

    override fun onSelectCandidate(index: Int): ExtComposeOutcome = ExtComposeOutcome(handled = false)

    override fun flush(): String {
        val out = render(rawKeys.toString())
        rawKeys.setLength(0)
        return out
    }

    override fun reset() {
        rawKeys.setLength(0)
    }

    private data class LetterCell(
        var base: Char,       // lowercase ASCII base: a, e, i, o, u, y, d, or consonant
        var mod: Int = MOD_NONE,
        val upper: Boolean = false,
    )

    private sealed class LastTransform {
        data class VowelMod(val idx: Int, val triggerLower: Char, val prevMod: Int) : LastTransform()
        data class HornPair(val uIdx: Int, val oIdx: Int, val triggerLower: Char) : LastTransform()
        data class StandaloneW(val idx: Int) : LastTransform()
        data class StrokeD(val idx: Int) : LastTransform()
        data class Tone(val toneId: Int, val origChar: Char) : LastTransform()
    }

    private fun render(input: String): String {
        if (input.isEmpty()) return ""
        val cells = ArrayList<LetterCell>(input.length)
        var tone = 0
        var escaped = false
        var lastTx: LastTransform? = null

        for (rawCh in input) {
            val lower = rawCh.lowercaseChar()
            val isUpper = rawCh.isUpperCase()

            if (escaped) {
                cells.add(LetterCell(base = lower, upper = isUpper))
                continue
            }

            // 1. Check explicit escape/undo triggers against immediately preceding transform.
            when (val prev = lastTx) {
                is LastTransform.Tone -> if (lower == prev.triggerToneChar()) {
                    tone = 0
                    cells.add(LetterCell(base = prev.origChar.lowercaseChar(), upper = prev.origChar.isUpperCase()))
                    cells.add(LetterCell(base = lower, upper = isUpper))
                    escaped = true
                    lastTx = null
                    continue
                }
                is LastTransform.StrokeD -> if (lower == 'd') {
                    cells[prev.idx].mod = MOD_NONE
                    cells.add(LetterCell(base = lower, upper = isUpper))
                    escaped = true
                    lastTx = null
                    continue
                }
                is LastTransform.VowelMod -> if (lower == prev.triggerLower) {
                    cells[prev.idx].mod = prev.prevMod
                    cells.add(LetterCell(base = lower, upper = isUpper))
                    escaped = true
                    lastTx = null
                    continue
                }
                is LastTransform.HornPair -> if (lower == prev.triggerLower) {
                    cells[prev.uIdx].mod = MOD_NONE
                    cells[prev.oIdx].mod = MOD_NONE
                    cells.add(LetterCell(base = lower, upper = isUpper))
                    escaped = true
                    lastTx = null
                    continue
                }
                is LastTransform.StandaloneW -> if (lower == 'w') {
                    cells[prev.idx].base = 'w'
                    cells[prev.idx].mod = MOD_NONE
                    cells.add(LetterCell(base = lower, upper = isUpper))
                    escaped = true
                    lastTx = null
                    continue
                }
                null -> Unit
            }

            // 2. Tone clear ('z').
            if (lower == 'z' && tone != 0) {
                tone = 0
                lastTx = null
                continue
            }

            // 3. Tone marks (s/f/r/x/j) when at least one vowel nucleus exists.
            val newTone = toneIdFor(lower)
            if (newTone != 0 && findToneTargetIndex(cells) >= 0) {
                tone = newTone
                lastTx = LastTransform.Tone(newTone, rawCh)
                continue
            }

            // 4. dd -> đ (supports both contiguous "dd" and immediate previous 'd').
            if (lower == 'd' && cells.isNotEmpty()) {
                val prevCell = cells.last()
                if (prevCell.base == 'd' && prevCell.mod == MOD_NONE) {
                    prevCell.mod = MOD_STROKE
                    lastTx = LastTransform.StrokeD(cells.lastIndex)
                    continue
                }
            }

            // 5. Circumflex vowel doubling: aa->â, ee->ê, oo->ô (in active vowel cluster).
            if (lower == 'a' || lower == 'e' || lower == 'o') {
                val targetIdx = findLastModifiableVowel(cells, lower)
                if (targetIdx >= 0 && cells[targetIdx].mod == MOD_NONE) {
                    val prevMod = cells[targetIdx].mod
                    cells[targetIdx].mod = MOD_CIRCUMFLEX
                    lastTx = LastTransform.VowelMod(targetIdx, lower, prevMod)
                    continue
                }
            }

            // 6. 'w' modifiers: aw->ă, ow->ơ, uw->ư, uo+w->ươ, ưo+w->ươ, else standalone w->ư.
            if (lower == 'w') {
                val applied = applyWModifier(cells, isUpper)
                if (applied != null) {
                    lastTx = applied
                    continue
                }
            }

            cells.add(LetterCell(base = lower, upper = isUpper))
            lastTx = null
        }

        val toneIdx = if (tone != 0) findToneTargetIndex(cells) else -1
        val sb = StringBuilder(cells.size)
        for (i in cells.indices) {
            val c = cells[i]
            val t = if (i == toneIdx) tone else 0
            sb.append(resolveGlyph(c.base, c.mod, t, c.upper))
        }
        return sb.toString()
    }

    private fun LastTransform.Tone.triggerToneChar(): Char = when (toneId) {
        1 -> 's'
        2 -> 'f'
        3 -> 'r'
        4 -> 'x'
        5 -> 'j'
        else -> '\u0000'
    }

    private fun applyWModifier(cells: MutableList<LetterCell>, isUpper: Boolean): LastTransform? {
        if (cells.isNotEmpty()) {
            // Check uo -> ươ when ending with o preceded by u (e.g. nguowif -> người, duocw -> được).
            val lastIdx = cells.lastIndex
            for (i in lastIdx downTo 0) {
                if (!isVowelBase(cells[i].base)) continue
                if (i >= 1 && cells[i].base == 'o' && cells[i].mod == MOD_NONE &&
                    cells[i - 1].base == 'u' && cells[i - 1].mod == MOD_NONE
                ) {
                    cells[i - 1].mod = MOD_HORN
                    cells[i].mod = MOD_HORN
                    return LastTransform.HornPair(i - 1, i, 'w')
                }
                if (i >= 1 && cells[i].base == 'o' && cells[i].mod == MOD_NONE &&
                    cells[i - 1].base == 'u' && cells[i - 1].mod == MOD_HORN
                ) {
                    cells[i].mod = MOD_HORN
                    return LastTransform.VowelMod(i, 'w', MOD_NONE)
                }
                if (cells[i].base == 'a' && cells[i].mod == MOD_NONE) {
                    cells[i].mod = MOD_BREVE
                    return LastTransform.VowelMod(i, 'w', MOD_NONE)
                }
                if (cells[i].base == 'o' && cells[i].mod == MOD_NONE) {
                    cells[i].mod = MOD_HORN
                    return LastTransform.VowelMod(i, 'w', MOD_NONE)
                }
                if (cells[i].base == 'u' && cells[i].mod == MOD_NONE) {
                    cells[i].mod = MOD_HORN
                    return LastTransform.VowelMod(i, 'w', MOD_NONE)
                }
                break
            }
            // If trailing vowel was already modified with no un-modified candidate, fall back to u+horn? No, check earlier o/u only within trailing vowel run.
            if (isVowelBase(cells.last().base)) {
                val uoIdx = cells.lastIndex
                if (uoIdx >= 2 && cells[uoIdx].base == 'i' &&
                    cells[uoIdx - 1].base == 'o' && cells[uoIdx - 1].mod == MOD_NONE &&
                    cells[uoIdx - 2].base == 'u'
                ) {
                    if (cells[uoIdx - 2].mod == MOD_NONE) {
                        cells[uoIdx - 2].mod = MOD_HORN
                        cells[uoIdx - 1].mod = MOD_HORN
                        return LastTransform.HornPair(uoIdx - 2, uoIdx - 1, 'w')
                    }
                    cells[uoIdx - 1].mod = MOD_HORN
                    return LastTransform.VowelMod(uoIdx - 1, 'w', MOD_NONE)
                }
                return null
            }
        }
        // Check uo/ưo separated by a consonant? Standard Telex checks trailing vowel before consonant (e.g. nuocw -> nước).
        val lastVowelIdx = (cells.lastIndex downTo 0).firstOrNull { isVowelBase(cells[it].base) } ?: -1
        if (lastVowelIdx >= 0) {
            if (lastVowelIdx >= 1 && cells[lastVowelIdx].base == 'o' && cells[lastVowelIdx].mod == MOD_NONE &&
                cells[lastVowelIdx - 1].base == 'u'
            ) {
                if (cells[lastVowelIdx - 1].mod == MOD_NONE) {
                    cells[lastVowelIdx - 1].mod = MOD_HORN
                    cells[lastVowelIdx].mod = MOD_HORN
                    return LastTransform.HornPair(lastVowelIdx - 1, lastVowelIdx, 'w')
                }
                cells[lastVowelIdx].mod = MOD_HORN
                return LastTransform.VowelMod(lastVowelIdx, 'w', MOD_NONE)
            }
            val c = cells[lastVowelIdx]
            if (c.mod == MOD_NONE && (c.base == 'a' || c.base == 'o' || c.base == 'u')) {
                c.mod = if (c.base == 'a') MOD_BREVE else MOD_HORN
                return LastTransform.VowelMod(lastVowelIdx, 'w', MOD_NONE)
            }
        }
        // Standalone or post-consonant 'w' -> 'ư'.
        cells.add(LetterCell(base = 'u', mod = MOD_HORN, upper = isUpper))
        return LastTransform.StandaloneW(cells.lastIndex)
    }

    private fun findLastModifiableVowel(cells: List<LetterCell>, target: Char): Int {
        // Look backwards from end across at most the current syllable's vowel run.
        var i = cells.lastIndex
        while (i >= 0 && !isVowelBase(cells[i].base)) i--
        val runEnd = i
        if (runEnd < 0) return -1
        while (i >= 0 && isVowelBase(cells[i].base)) {
            if (cells[i].base == target && cells[i].mod == MOD_NONE) {
                return i
            }
            i--
        }
        return -1
    }

    private fun findToneTargetIndex(cells: List<LetterCell>): Int {
        // Locate the last contiguous vowel run.
        var end = cells.lastIndex
        while (end >= 0 && !isVowelBase(cells[end].base)) end--
        if (end < 0) return -1
        var start = end
        while (start > 0 && isVowelBase(cells[start - 1].base)) start--

        // Treat leading "qu" and "gi" as onset consonants ONLY when followed by another vowel.
        if (start < end && start > 0) {
            val onset = cells[start - 1].base
            if (onset == 'q' && cells[start].base == 'u') {
                start++
            } else if (onset == 'g' && cells[start].base == 'i') {
                start++
            }
        }
        val len = end - start + 1
        if (len == 1) return start

        // 1. Prefer ơ in ươ (e.g. người, được, mười).
        for (i in start until end) {
            if (cells[i].base == 'u' && cells[i].mod == MOD_HORN &&
                cells[i + 1].base == 'o' && cells[i + 1].mod == MOD_HORN
            ) {
                return i + 1
            }
        }

        // 2. Prefer any vowel carrying circumflex, breve, or horn (tiếng, mắt, của? no, u is plain).
        for (i in end downTo start) {
            if (cells[i].mod != MOD_NONE && cells[i].base != 'd') {
                return i
            }
        }

        // 3. Triphthong -> middle vowel (oai -> a, oeo -> e).
        if (len >= 3) {
            return start + 1
        }

        // 4. Diphthong:
        val hasCoda = end < cells.lastIndex
        if (hasCoda) {
            return end
        }
        // New-style orthography for oa / oe / uy: tone sits on the 2nd vowel (hoà, hoè, thuỷ).
        val v1 = cells[start].base
        val v2 = cells[end].base
        if ((v1 == 'o' && (v2 == 'a' || v2 == 'e')) || (v1 == 'u' && v2 == 'y')) {
            return end
        }
        return start
    }

    companion object {
        private const val MAX_WORD_LEN = 32
        private const val MOD_NONE = 0
        private const val MOD_CIRCUMFLEX = 1 // â, ê, ô
        private const val MOD_BREVE = 2      // ă
        private const val MOD_HORN = 3       // ơ, ư
        private const val MOD_STROKE = 4     // đ

        // Precomposed tables: index 0=none, 1=s(acute), 2=f(grave), 3=r(hook), 4=x(tilde), 5=j(dot)
        private val LOWER_TABLE = arrayOf(
            "aáàảãạ", // 0 a
            "ăắằẳẵặ", // 1 ă
            "âấầẩẫậ", // 2 â
            "eéèẻẽẹ", // 3 e
            "êếềểễệ", // 4 ê
            "iíìỉĩị", // 5 i
            "oóòỏõọ", // 6 o
            "ôốồổỗộ", // 7 ô
            "ơớờởỡợ", // 8 ơ
            "uúùủũụ", // 9 u
            "ưứừửữự", // 10 ư
            "yýỳỷỹỵ", // 11 y
        )

        private val UPPER_TABLE = arrayOf(
            "AÁÀẢÃẠ", // 0 A
            "ĂẮẰẲẴẶ", // 1 Ă
            "ÂẤẦẨẪẬ", // 2 Â
            "EÉÈẺẼẸ", // 3 E
            "ÊẾỀỂỄỆ", // 4 Ê
            "IÍÌỈĨỊ", // 5 I
            "OÓÒỎÕỌ", // 6 O
            "ÔỐỒỔỖỘ", // 7 Ô
            "ƠỚỜỞỠỢ", // 8 Ơ
            "UÚÙỦŨỤ", // 9 U
            "ƯỨỪỬỮỰ", // 10 Ư
            "YÝỲỶỸỴ", // 11 Y
        )

        private fun isAsciiLetter(ch: Char): Boolean = (ch in 'a'..'z') || (ch in 'A'..'Z')

        private fun isVowelBase(ch: Char): Boolean =
            ch == 'a' || ch == 'e' || ch == 'i' || ch == 'o' || ch == 'u' || ch == 'y'

        private fun toneIdFor(lower: Char): Int = when (lower) {
            's' -> 1
            'f' -> 2
            'r' -> 3
            'x' -> 4
            'j' -> 5
            else -> 0
        }

        private fun resolveGlyph(base: Char, mod: Int, tone: Int, upper: Boolean): Char {
            if (base == 'd') {
                return if (mod == MOD_STROKE) {
                    if (upper) 'Đ' else 'đ'
                } else {
                    if (upper) 'D' else 'd'
                }
            }
            val row = when {
                base == 'a' && mod == MOD_NONE -> 0
                base == 'a' && mod == MOD_BREVE -> 1
                base == 'a' && mod == MOD_CIRCUMFLEX -> 2
                base == 'e' && mod == MOD_NONE -> 3
                base == 'e' && mod == MOD_CIRCUMFLEX -> 4
                base == 'i' -> 5
                base == 'o' && mod == MOD_NONE -> 6
                base == 'o' && mod == MOD_CIRCUMFLEX -> 7
                base == 'o' && mod == MOD_HORN -> 8
                base == 'u' && mod == MOD_NONE -> 9
                base == 'u' && mod == MOD_HORN -> 10
                base == 'y' -> 11
                else -> -1
            }
            if (row < 0) return if (upper) base.uppercaseChar() else base
            val table = if (upper) UPPER_TABLE else LOWER_TABLE
            return table[row][tone]
        }
    }
}

package com.keyboardwander.multilingual

import com.keyboardwander.multilingual.VietnameseOrthography.HornApplyResult
import com.keyboardwander.multilingual.VietnameseOrthography.LetterCell
import com.keyboardwander.multilingual.VietnameseOrthography.MOD_CIRCUMFLEX
import com.keyboardwander.multilingual.VietnameseOrthography.MOD_HORN
import com.keyboardwander.multilingual.VietnameseOrthography.MOD_NONE
import com.keyboardwander.multilingual.VietnameseOrthography.MOD_STROKE
import com.keyboardwander.multilingual.VietnameseOrthography.findLastModifiableVowel
import com.keyboardwander.multilingual.VietnameseOrthography.findToneTargetIndex
import com.keyboardwander.multilingual.VietnameseOrthography.isAsciiLetter
import com.keyboardwander.multilingual.VietnameseOrthography.isVowelBase

/**
 * Original MIT-licensed Vietnamese Telex composer with Laban Key-style phonology auto-restore.
 *
 * Strict ART/JVM parity invariants:
 *  - ZERO Regex usage (Android ICU4C safety).
 *  - ZERO `java.text.Normalizer` usage; uses precomposed Unicode lookup tables.
 *  - Deterministic replay from `rawKeys` so stepwise backspace never leaks stale state.
 *  - New-style orthography for oa/oe/uy (tone placed on the 2nd vowel: hoà, hoè, thuỷ).
 *  - Explicit escape rules: double tone key (`pass`), triple vowel (`boook` -> `book`,
 *    `goood` -> `good`, `freee` -> `free`), and non-standard triple `d` (`adddress` -> `address`).
 *  - Phonology auto-restore: invalid English words (e.g. `good`, `book`, `free`, `address`,
 *    `window`, `water`, `work`, `server`, `error`, `text`, `coffee`, `google`) auto-restore
 *    to raw ASCII while keeping the alternate form selectable as candidate #2.
 */
class VietnameseTelexComposer : ExtComposer {

    private val rawKeys = StringBuilder()

    override val hasComposing: Boolean
        get() = rawKeys.isNotEmpty()

    private fun outcomeForCurrent(commit: String = "", resetShift: Boolean = false): ExtComposeOutcome {
        val raw = rawKeys.toString()
        val (primary, cands) = evaluate(raw)
        return ExtComposeOutcome(
            commitText = commit,
            composingText = primary,
            candidates = cands,
            handled = true,
            resetShift = resetShift,
        )
    }

    override fun onChar(codePoint: Int, shifted: Boolean): ExtComposeOutcome {
        if (!Character.isBmpCodePoint(codePoint)) {
            val committed = evaluate(rawKeys.toString()).first + String(Character.toChars(codePoint))
            rawKeys.setLength(0)
            return ExtComposeOutcome(
                commitText = committed,
                composingText = "",
                candidates = emptyList(),
                handled = true,
                resetShift = shifted,
            )
        }
        val rawCh = codePoint.toChar()
        val ch = if (shifted && rawCh in 'a'..'z') rawCh.uppercaseChar() else rawCh
        if (!isAsciiLetter(ch)) {
            val committed = evaluate(rawKeys.toString()).first + ch.toString()
            rawKeys.setLength(0)
            return ExtComposeOutcome(
                commitText = committed,
                composingText = "",
                candidates = emptyList(),
                handled = true,
                resetShift = shifted,
            )
        }
        var prefixCommit = ""
        if (rawKeys.length >= VietnameseOrthography.MAX_WORD_LEN) {
            prefixCommit = evaluate(rawKeys.toString()).first
            rawKeys.setLength(0)
        }
        rawKeys.append(ch)
        return outcomeForCurrent(commit = prefixCommit, resetShift = shifted)
    }

    override fun onBackspace(): ExtComposeOutcome {
        if (rawKeys.isEmpty()) return ExtComposeOutcome(handled = false)
        rawKeys.setLength(rawKeys.length - 1)
        return outcomeForCurrent()
    }

    override fun onSpace(): ExtComposeOutcome {
        val flushed = flush()
        return ExtComposeOutcome(commitText = "$flushed ", composingText = "", candidates = emptyList(), handled = true)
    }

    override fun onEnter(): ExtComposeOutcome {
        if (rawKeys.isEmpty()) return ExtComposeOutcome(handled = false)
        return ExtComposeOutcome(commitText = flush(), composingText = "", candidates = emptyList(), handled = true)
    }

    override fun onSelectCandidate(index: Int): ExtComposeOutcome {
        if (rawKeys.isEmpty()) return ExtComposeOutcome(handled = false)
        val picked = evaluate(rawKeys.toString()).second.getOrNull(index) ?: return ExtComposeOutcome(handled = false)
        rawKeys.setLength(0)
        return ExtComposeOutcome(commitText = picked, composingText = "", candidates = emptyList(), handled = true)
    }

    override fun flush(): String {
        val out = evaluate(rawKeys.toString()).first
        rawKeys.setLength(0)
        return out
    }

    override fun reset() {
        rawKeys.setLength(0)
    }

    private sealed class LastTransform {
        data class VowelMod(val idx: Int, val triggerLower: Char, val prevMod: Int) : LastTransform()
        data class HornPair(val uIdx: Int, val oIdx: Int, val triggerLower: Char) : LastTransform()
        data class StandaloneW(val idx: Int) : LastTransform()
        data class StrokeD(val idx: Int) : LastTransform()
        data class Tone(val toneId: Int, val origChar: Char) : LastTransform()
    }

    private fun evaluate(input: String): Pair<String, List<String>> {
        if (input.isEmpty()) return "" to emptyList()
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

            // 4. dd -> đ.
            if (lower == 'd' && cells.isNotEmpty()) {
                val prevCell = cells.last()
                if (prevCell.base == 'd' && prevCell.mod == MOD_NONE) {
                    prevCell.mod = MOD_STROKE
                    lastTx = LastTransform.StrokeD(cells.lastIndex)
                    continue
                }
            }

            // 5. Circumflex vowel doubling: aa->â, ee->ê, oo->ô.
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

        val rendered = VietnameseOrthography.renderCells(cells, tone)
        if (rendered == input) {
            return rendered to emptyList()
        }
        if (VietnameseOrthography.isValidVietnameseSyllable(cells, tone)) {
            return rendered to listOf(rendered, input)
        }
        if (escaped && !VietnameseOrthography.hasAnyModification(cells, tone)) {
            // Pure ASCII explicit escape (e.g. boook -> book, goood -> good, adddress -> address, ww -> w).
            return rendered to emptyList()
        }
        // Invalid Vietnamese syllable (e.g. good->gôd, book->bôk, free->frê, address->ađess, window, text):
        // auto-restore raw English as primary while offering the Telex form as candidate #2.
        return input to listOf(input, rendered)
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
        var runEnd = cells.lastIndex
        while (runEnd >= 0 && !isVowelBase(cells[runEnd].base)) runEnd--
        if (runEnd < 0) {
            cells.add(LetterCell(base = 'u', mod = MOD_HORN, upper = isUpper))
            return LastTransform.StandaloneW(cells.lastIndex)
        }
        return when (val res = VietnameseOrthography.applyHornOrBreve(cells, allowBreveA = true)) {
            is HornApplyResult.Pair -> LastTransform.HornPair(res.uIdx, res.oIdx, 'w')
            is HornApplyResult.Single -> LastTransform.VowelMod(res.idx, 'w', MOD_NONE)
            null -> null
        }
    }

    companion object {
        private fun toneIdFor(lower: Char): Int = when (lower) {
            's' -> 1
            'f' -> 2
            'r' -> 3
            'x' -> 4
            'j' -> 5
            else -> 0
        }
    }
}

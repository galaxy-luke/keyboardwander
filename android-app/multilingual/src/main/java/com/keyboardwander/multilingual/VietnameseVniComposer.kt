package com.keyboardwander.multilingual

import com.keyboardwander.multilingual.VietnameseOrthography.HornApplyResult
import com.keyboardwander.multilingual.VietnameseOrthography.LetterCell
import com.keyboardwander.multilingual.VietnameseOrthography.MOD_BREVE
import com.keyboardwander.multilingual.VietnameseOrthography.MOD_CIRCUMFLEX
import com.keyboardwander.multilingual.VietnameseOrthography.MOD_NONE
import com.keyboardwander.multilingual.VietnameseOrthography.MOD_STROKE
import com.keyboardwander.multilingual.VietnameseOrthography.findLastModifiableVowel
import com.keyboardwander.multilingual.VietnameseOrthography.findToneTargetIndex
import com.keyboardwander.multilingual.VietnameseOrthography.isAsciiLetter

/**
 * Original MIT-licensed Vietnamese VNI digit-modifier composer.
 *
 * Rules:
 *  - `1..5`: tones (sắc, huyền, hỏi, ngã, nặng); `0`: clear tone (or literal `0` if untoned).
 *  - `6`: circumflex (`â`, `ê`, `ô`), `7`: horn (`ư`, `ơ`, `uo→ươ`), `8`: breve (`ă`), `9`: stroke (`đ`).
 *  - Double modifier digit escapes back to literal digit (e.g. `a66 → a6`, `a11 → a1`).
 *  - Phonology auto-restore: invalid Vietnamese syllables (e.g. `covid19`, `iphone15`, `test1`)
 *    auto-restore raw ASCII as primary while offering the VNI form as candidate #2.
 *  - Digits typed on an empty buffer pass through immediately (`2026 → 2026`).
 *  - Zero Regex, zero `java.text.Normalizer`, deterministic replay from `rawKeys`.
 */
class VietnameseVniComposer : ExtComposer {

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
            val committed = flush() + String(Character.toChars(codePoint))
            return ExtComposeOutcome(commitText = committed, composingText = "", candidates = emptyList(), handled = true, resetShift = shifted)
        }
        val rawCh = codePoint.toChar()
        val ch = if (shifted && rawCh in 'a'..'z') rawCh.uppercaseChar() else rawCh
        val isDigit = ch in '0'..'9'
        if (rawKeys.isEmpty() && isDigit) {
            return ExtComposeOutcome(commitText = ch.toString(), composingText = "", candidates = emptyList(), handled = true, resetShift = shifted)
        }
        if (!isAsciiLetter(ch) && !isDigit) {
            val committed = flush() + ch.toString()
            return ExtComposeOutcome(commitText = committed, composingText = "", candidates = emptyList(), handled = true, resetShift = shifted)
        }
        var prefixCommit = ""
        if (rawKeys.length >= VietnameseOrthography.MAX_WORD_LEN) {
            prefixCommit = flush()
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

    private sealed class LastTx {
        data class Tone(val toneId: Int, val digit: Char) : LastTx()
        data class VowelMod(val idx: Int, val digit: Char, val prevMod: Int) : LastTx()
        data class HornPair(val uIdx: Int, val oIdx: Int, val digit: Char) : LastTx()
        data class StrokeD(val idx: Int) : LastTx()
    }

    private fun evaluate(input: String): Pair<String, List<String>> {
        if (input.isEmpty()) return "" to emptyList()
        val cells = ArrayList<LetterCell>(input.length)
        var tone = 0
        var escaped = false
        var lastTx: LastTx? = null

        for (rawCh in input) {
            val lower = rawCh.lowercaseChar()
            val isUpper = rawCh.isUpperCase()

            if (escaped) {
                cells.add(LetterCell(base = lower, upper = isUpper))
                continue
            }

            // 1. Escape on repeated modifier digit.
            when (val prev = lastTx) {
                is LastTx.Tone -> if (lower == prev.digit) {
                    tone = 0
                    cells.add(LetterCell(base = lower))
                    escaped = true
                    lastTx = null
                    continue
                }
                is LastTx.VowelMod -> if (lower == prev.digit) {
                    cells[prev.idx].mod = prev.prevMod
                    cells.add(LetterCell(base = lower))
                    escaped = true
                    lastTx = null
                    continue
                }
                is LastTx.HornPair -> if (lower == prev.digit) {
                    cells[prev.uIdx].mod = MOD_NONE
                    cells[prev.oIdx].mod = MOD_NONE
                    cells.add(LetterCell(base = lower))
                    escaped = true
                    lastTx = null
                    continue
                }
                is LastTx.StrokeD -> if (lower == '9') {
                    cells[prev.idx].mod = MOD_NONE
                    cells.add(LetterCell(base = lower))
                    escaped = true
                    lastTx = null
                    continue
                }
                null -> Unit
            }

            // 2. Tone clear ('0').
            if (lower == '0') {
                if (tone != 0) {
                    tone = 0
                    lastTx = null
                    continue
                }
                cells.add(LetterCell(base = '0'))
                lastTx = null
                continue
            }

            // 3. Tone marks ('1'..'5').
            if (lower in '1'..'5' && findToneTargetIndex(cells) >= 0) {
                val id = lower - '0'
                tone = id
                lastTx = LastTx.Tone(id, lower)
                continue
            }

            // 4. Circumflex ('6'): â, ê, ô.
            if (lower == '6') {
                val idx = findLastCircumflexCandidate(cells)
                if (idx >= 0) {
                    val prevMod = cells[idx].mod
                    cells[idx].mod = MOD_CIRCUMFLEX
                    lastTx = LastTx.VowelMod(idx, '6', prevMod)
                    continue
                }
            }

            // 5. Horn ('7'): uo/ưo → ươ, else o/u → ơ/ư.
            if (lower == '7') {
                val applied = VietnameseOrthography.applyHornOrBreve(cells, allowBreveA = false)
                if (applied != null) {
                    lastTx = when (applied) {
                        is HornApplyResult.Pair -> LastTx.HornPair(applied.uIdx, applied.oIdx, '7')
                        is HornApplyResult.Single -> LastTx.VowelMod(applied.idx, '7', MOD_NONE)
                    }
                    continue
                }
            }

            // 6. Breve ('8'): a → ă.
            if (lower == '8') {
                val idx = findLastModifiableVowel(cells, 'a')
                if (idx >= 0) {
                    cells[idx].mod = MOD_BREVE
                    lastTx = LastTx.VowelMod(idx, '8', MOD_NONE)
                    continue
                }
            }

            // 7. Stroke ('9'): scan backward across word for nearest unmodified 'd' (di9 -> đi, duoc975 -> được).
            if (lower == '9') {
                var dIdx = -1
                for (i in cells.lastIndex downTo 0) {
                    if (cells[i].base == 'd' && cells[i].mod == MOD_NONE) {
                        dIdx = i
                        break
                    }
                }
                if (dIdx >= 0) {
                    cells[dIdx].mod = MOD_STROKE
                    lastTx = LastTx.StrokeD(dIdx)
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
            // Pure ASCII explicit double-digit escape (e.g. a66 -> a6, a11 -> a1).
            return rendered to emptyList()
        }
        // Invalid Vietnamese syllable (e.g. covid19, iphone15, test1):
        // auto-restore raw alphanumeric token as primary while keeping VNI form as candidate #2.
        return input to listOf(input, rendered)
    }

    private fun findLastCircumflexCandidate(cells: List<LetterCell>): Int {
        var i = cells.lastIndex
        while (i >= 0 && !VietnameseOrthography.isVowelBase(cells[i].base)) i--
        if (i < 0) return -1
        while (i >= 0 && VietnameseOrthography.isVowelBase(cells[i].base)) {
            val c = cells[i]
            if (c.mod == MOD_NONE && (c.base == 'a' || c.base == 'e' || c.base == 'o')) {
                return i
            }
            i--
        }
        return -1
    }
}

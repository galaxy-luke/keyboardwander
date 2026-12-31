package com.keyboardwander.multilingual

/**
 * Shared pure-Kotlin Vietnamese orthography tables, tone placement, and syllable phonology
 * validator used by both `VietnameseTelexComposer` and `VietnameseVniComposer`.
 * Zero Regex, zero `java.text.Normalizer` (100% ART/JVM parity).
 */
internal object VietnameseOrthography {
    const val MAX_WORD_LEN = 32
    const val MOD_NONE = 0
    const val MOD_CIRCUMFLEX = 1 // â, ê, ô
    const val MOD_BREVE = 2      // ă
    const val MOD_HORN = 3       // ơ, ư
    const val MOD_STROKE = 4     // đ

    data class LetterCell(
        var base: Char, // lowercase ASCII base: a, e, i, o, u, y, d, or consonant
        var mod: Int = MOD_NONE,
        val upper: Boolean = false,
    )

    sealed class HornApplyResult {
        data class Pair(val uIdx: Int, val oIdx: Int) : HornApplyResult()
        data class Single(val idx: Int) : HornApplyResult()
    }

    // Precomposed tables: index 0=none, 1=acute(s/1), 2=grave(f/2), 3=hook(r/3), 4=tilde(x/4), 5=dot(j/5)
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

    private val VALID_ONSETS: Set<String> = setOf(
        "", "b", "c", "ch", "d", "đ", "g", "gh", "h", "k", "kh",
        "l", "m", "n", "ng", "ngh", "nh", "p", "ph", "r", "s",
        "t", "th", "tr", "v", "x",
    )

    private val VALID_CODAS: Set<String> = setOf(
        "", "c", "ch", "m", "n", "ng", "nh", "p", "t",
    )

    fun isAsciiLetter(ch: Char): Boolean = (ch in 'a'..'z') || (ch in 'A'..'Z')

    fun isVowelBase(ch: Char): Boolean =
        ch == 'a' || ch == 'e' || ch == 'i' || ch == 'o' || ch == 'u' || ch == 'y'

    fun findLastModifiableVowel(cells: List<LetterCell>, target: Char): Int {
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

    /**
     * Applies horn (`ơ`/`ư`) within the last vowel run, preferring the `uo`/`ưo → ươ` pair
     * before falling back to a single unmodified `o`/`u` (and `a → ă` when [allowBreveA] is true).
     */
    fun applyHornOrBreve(cells: MutableList<LetterCell>, allowBreveA: Boolean): HornApplyResult? {
        var runEnd = cells.lastIndex
        while (runEnd >= 0 && !isVowelBase(cells[runEnd].base)) runEnd--
        if (runEnd < 0) return null
        var runStart = runEnd
        while (runStart > 0 && isVowelBase(cells[runStart - 1].base)) runStart--

        val nucStart = if (runStart < runEnd && runStart > 0 &&
            cells[runStart - 1].base == 'q' && cells[runStart].base == 'u'
        ) {
            runStart + 1
        } else {
            runStart
        }

        // Priority 1: uo / ưo pair -> ươ BEFORE single-vowel modification.
        for (i in runEnd downTo nucStart + 1) {
            if (cells[i].base == 'o' && cells[i].mod == MOD_NONE && cells[i - 1].base == 'u') {
                if (cells[i - 1].mod == MOD_NONE) {
                    cells[i - 1].mod = MOD_HORN
                    cells[i].mod = MOD_HORN
                    return HornApplyResult.Pair(i - 1, i)
                } else if (cells[i - 1].mod == MOD_HORN) {
                    cells[i].mod = MOD_HORN
                    return HornApplyResult.Single(i)
                }
            }
        }

        // Priority 2: single modifiable vowel within nucleus.
        for (i in runEnd downTo nucStart) {
            val c = cells[i]
            if (c.mod == MOD_NONE && (c.base == 'o' || c.base == 'u' || (allowBreveA && c.base == 'a'))) {
                c.mod = if (c.base == 'a') MOD_BREVE else MOD_HORN
                return HornApplyResult.Single(i)
            }
        }
        return null
    }

    fun findToneTargetIndex(cells: List<LetterCell>): Int {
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

        // 1. Prefer ơ in ươ (người, được, mười).
        for (i in start until end) {
            if (cells[i].base == 'u' && cells[i].mod == MOD_HORN &&
                cells[i + 1].base == 'o' && cells[i + 1].mod == MOD_HORN
            ) {
                return i + 1
            }
        }

        // 2. Prefer any vowel carrying circumflex, breve, or horn.
        for (i in end downTo start) {
            if (cells[i].mod != MOD_NONE && cells[i].base != 'd') {
                return i
            }
        }

        // 3. Triphthong -> middle vowel.
        if (len >= 3) {
            return start + 1
        }

        // 4. Diphthong: coda shifts tone to 2nd vowel; new-style oa/oe/uy places on 2nd vowel.
        val hasCoda = end < cells.lastIndex
        if (hasCoda) return end
        val v1 = cells[start].base
        val v2 = cells[end].base
        if ((v1 == 'o' && (v2 == 'a' || v2 == 'e')) || (v1 == 'u' && v2 == 'y')) {
            return end
        }
        return start
    }

    fun resolveGlyph(base: Char, mod: Int, tone: Int, upper: Boolean): Char {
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

    fun renderCells(cells: List<LetterCell>, tone: Int): String {
        val toneIdx = if (tone != 0) findToneTargetIndex(cells) else -1
        val sb = StringBuilder(cells.size)
        for (i in cells.indices) {
            val c = cells[i]
            val t = if (i == toneIdx) tone else 0
            sb.append(resolveGlyph(c.base, c.mod, t, c.upper))
        }
        return sb.toString()
    }

    fun hasAnyModification(cells: List<LetterCell>, tone: Int): Boolean {
        if (tone != 0) return true
        for (c in cells) {
            if (c.mod != MOD_NONE) return true
        }
        return false
    }

    /**
     * Strict Vietnamese syllable phonology check for Laban Key-style Telex auto-restore.
     * Rejects multi-syllable English words, invalid English onsets/codas, and forbidden stop-coda tones.
     */
    fun isValidVietnameseSyllable(cells: List<LetterCell>, tone: Int): Boolean {
        if (cells.isEmpty()) return true
        var runStart = -1
        var runEnd = -1
        for (i in cells.indices) {
            if (isVowelBase(cells[i].base)) {
                if (runStart < 0) {
                    runStart = i
                    runEnd = i
                } else if (i == runEnd + 1) {
                    runEnd = i
                } else {
                    // Two or more disjoint vowel runs -> English multi-syllable word.
                    return false
                }
            }
        }
        if (runStart < 0) {
            // Standalone stroked 'đ' / 'Đ' is valid during typing (e.g. "dd" -> "đ").
            return cells.size == 1 && cells[0].base == 'd' && cells[0].mod == MOD_STROKE
        }

        // Validate onset.
        val onsetSb = StringBuilder(runStart)
        for (i in 0 until runStart) {
            val c = cells[i]
            if (c.base == 'd' && c.mod == MOD_STROKE) {
                onsetSb.append('đ')
            } else if (c.mod != MOD_NONE) {
                return false
            } else {
                onsetSb.append(c.base)
            }
        }
        val onset = onsetSb.toString()
        val isQuOnset = onset == "q" && runStart < runEnd &&
            cells[runStart].base == 'u' && cells[runStart].mod == MOD_NONE
        if (!isQuOnset && onset !in VALID_ONSETS) {
            return false
        }

        // Validate nucleus length (allow up to 4 when leading qu/gi sits in the vowel run).
        val isGiOnset = onset == "g" && runStart < runEnd &&
            cells[runStart].base == 'i' && cells[runStart].mod == MOD_NONE
        val nucLen = (runEnd - runStart + 1) - if (isQuOnset || isGiOnset) 1 else 0
        if (nucLen > 3) {
            return false
        }

        // Validate coda.
        val codaSb = StringBuilder(cells.size - runEnd - 1)
        for (i in runEnd + 1 until cells.size) {
            val c = cells[i]
            if (c.mod != MOD_NONE) return false
            codaSb.append(c.base)
        }
        val coda = codaSb.toString()
        if (coda !in VALID_CODAS) {
            return false
        }

        // Reject identical consecutive unmodified vowels (aa, ee, ii, uu, yy, and oo outside -c/-ng codas like xoong/moóc).
        for (i in runStart until runEnd) {
            val a = cells[i]
            val b = cells[i + 1]
            if (a.base == b.base && a.mod == MOD_NONE && b.mod == MOD_NONE) {
                val validDoubleO = a.base == 'o' && (coda == "ng" || coda == "c" || coda == "n" || coda.isEmpty())
                if (!validDoubleO) return false
            }
        }

        // Stop codas (-c, -ch, -p, -t) only allow tone 0 (composing), 1 (sắc), or 5 (nặng).
        if ((coda == "c" || coda == "ch" || coda == "p" || coda == "t") &&
            (tone == 2 || tone == 3 || tone == 4)
        ) {
            return false
        }

        return true
    }
}

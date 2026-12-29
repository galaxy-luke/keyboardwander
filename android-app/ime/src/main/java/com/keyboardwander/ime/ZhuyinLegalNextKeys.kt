package com.keyboardwander.ime

/**
 * Zero-allocation Mandarin Bopomofo phonological legality helper for Daqian 41-key
 * subtle boundary-zone dynamic hitbox gravity.
 *
 * Guarantees:
 *  - NEVER hijacks direct center hits (caller only uses this mask inside outer 2.2 dp fringes / gaps).
 *  - Returns `0L` whenever there is no active incomplete syllable (idle, after tone, non-Daqian mode),
 *    so Track B shorthand initials and normal typing remain 100% unobstructed.
 */
internal object ZhuyinLegalNextKeys {

    private const val INITIALS = "ㄅㄆㄇㄈㄉㄊㄋㄌㄍㄎㄏㄐㄑㄒㄓㄔㄕㄖㄗㄘㄙ"
    private const val MEDIALS = "ㄧㄨㄩ"
    private const val FINALS = "ㄚㄛㄜㄝㄞㄟㄠㄡㄢㄣㄤㄥㄦ"
    private const val TONES = "ˊˇˋ˙"

    /**
     * Extracts the trailing incomplete Bopomofo syllable from `readingText` (e.g. `"ㄒㄧㄥ ㄐㄧ"` -> `"ㄐㄧ"`).
     * Returns empty string if idle or the last syllable already ended with a tone/space.
     */
    fun activeIncompleteSyllable(readingText: String): String {
        if (readingText.isEmpty()) return ""
        var end = readingText.length
        while (end > 0 && readingText[end - 1] == ' ') return ""
        var start = end
        while (start > 0) {
            val ch = readingText[start - 1]
            if (ch == ' ' || ch == '-' || ch in TONES) {
                break
            }
            start--
        }
        if (start >= end) return ""
        val tail = readingText.substring(start, end)
        // Must contain only valid Bopomofo symbols
        for (c in tail) {
            if (c !in INITIALS && c !in MEDIALS && c !in FINALS) return ""
        }
        return tail
    }

    /**
     * Returns the set of phonologically legal next Daqian ASCII keycodes (including `' '` for 1st tone)
     * given an incomplete Bopomofo syllable, or empty if none / invalid.
     * Writes directly into a 128-bit ASCII pair or checks against a key list to produce a 64-bit keyIndex bitmask.
     */
    fun computeLegalKeyIndexMask(
        readingText: String,
        keySpecs: List<KeySpec>,
    ): Long {
        val tail = activeIncompleteSyllable(readingText)
        if (tail.isEmpty() || keySpecs.isEmpty()) return 0L

        var initCh = '\u0000'
        var medCh = '\u0000'
        var finalCh = '\u0000'
        for (c in tail) {
            when {
                c in INITIALS -> initCh = c
                c in MEDIALS -> medCh = c
                c in FINALS -> finalCh = c
            }
        }
        if (initCh == '\u0000' && medCh == '\u0000' && finalCh == '\u0000') return 0L

        // Determine legal Bopomofo symbols + whether tones (including Space) are legal next
        val allowTones: Boolean
        val legalSymbols: String = when {
            finalCh != '\u0000' -> {
                // Final already entered -> only tone keys (ˊˇˋ˙ or Space) complete the syllable
                allowTones = true
                ""
            }
            medCh != '\u0000' -> {
                allowTones = true
                when (medCh) {
                    'ㄧ' -> "ㄚㄛㄝㄠㄡㄢㄣㄤㄥ"
                    'ㄨ' -> "ㄚㄛㄞㄟㄢㄣㄤㄥ"
                    'ㄩ' -> "ㄝㄢㄣㄥ"
                    else -> ""
                }
            }
            else -> {
                // Only Initial entered so far
                when (initCh) {
                    'ㄐ', 'ㄑ', 'ㄒ' -> {
                        allowTones = false
                        "ㄧㄩ"
                    }
                    'ㄓ', 'ㄔ', 'ㄕ', 'ㄖ', 'ㄗ', 'ㄘ', 'ㄙ' -> {
                        allowTones = true
                        "ㄨㄚㄜㄞㄟㄠㄡㄢㄣㄤㄥ"
                    }
                    'ㄅ', 'ㄆ' -> {
                        allowTones = false
                        "ㄧㄨㄚㄛㄞㄟㄠㄡㄢㄣㄤㄥ"
                    }
                    'ㄇ' -> {
                        allowTones = false
                        "ㄧㄨㄚㄛㄜㄞㄟㄠㄡㄢㄣㄤㄥ"
                    }
                    'ㄈ' -> {
                        allowTones = false
                        "ㄨㄚㄛㄟㄡㄢㄣㄤㄥ"
                    }
                    'ㄉ', 'ㄊ' -> {
                        allowTones = false
                        "ㄧㄨㄚㄜㄞㄟㄠㄡㄢㄣㄤㄥ"
                    }
                    'ㄋ', 'ㄌ' -> {
                        allowTones = false
                        "ㄧㄨㄩㄚㄛㄜㄞㄟㄠㄡㄢㄣㄤㄥ"
                    }
                    'ㄍ', 'ㄎ', 'ㄏ' -> {
                        allowTones = false
                        "ㄨㄚㄜㄞㄟㄠㄡㄢㄣㄤㄥ"
                    }
                    else -> {
                        allowTones = true
                        ""
                    }
                }
            }
        }

        var mask = 0L
        val limit = minOf(keySpecs.size, 64)
        for (i in 0 until limit) {
            val spec = keySpecs[i]
            val legal = when {
                spec.action == KeyAction.SPACE -> allowTones
                spec.action == KeyAction.CHAR && spec.label.length == 1 -> {
                    val ch = spec.label[0]
                    (allowTones && ch in TONES) || (legalSymbols.isNotEmpty() && ch in legalSymbols)
                }
                else -> false
            }
            if (legal) {
                mask = mask or (1L shl i)
            }
        }
        return mask
    }
}

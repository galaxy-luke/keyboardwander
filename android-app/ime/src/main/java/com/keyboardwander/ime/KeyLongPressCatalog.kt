package com.keyboardwander.ime

/**
 * Pure declarative catalog of long-press multi-option capsules and Gboard-style punctuation grids
 * for :ime Canvas rendering (zero allocations during onDraw).
 *
 * Invariants:
 *  - General key capsules ALWAYS place the key's existing secondary symbol at index 0 so a simple
 *    hold-and-release without dragging remains 100% backward-compatible with prior behavior.
 *  - Comma punctuation grids use 4x7 (28) common symbols with highest-frequency punctuation along
 *    the bottom row closest to the thumb, and pre-select column 1 on the bottom row (。 / .).
 */
object KeyLongPressCatalog {

    const val COMMA_GRID_COLS = 7

    /** Chinese mode [，] long-press 4x7 punctuation grid (bottom row closest to thumb). */
    val COMMA_PUNCT_ZH: List<String> = listOf(
        // Row 0 (top)
        "‘", "’", "（", "）", "【", "】", "《",
        // Row 1
        "》", "「", "」", "『", "』", "“", "”",
        // Row 2
        "……", "；", "～", "—", "·", "／", "＠",
        // Row 3 (bottom, closest to [，] key; col 1 = 「。」 pre-selected)
        "，", "。", "！", "？", "、", "：", "…",
    )
    const val COMMA_PUNCT_ZH_DEFAULT_INDEX = 22 // "。"

    /** English QWERTY [,] long-press 4x7 half-width priority punctuation grid. */
    val COMMA_PUNCT_EN: List<String> = listOf(
        // Row 0 (top)
        "{", "}", "[", "]", "<", ">", "|",
        // Row 1
        "(", ")", "\"", "'", "“", "”", "~",
        // Row 2
        "@", "#", "$", "%", "&", "*", "…",
        // Row 3 (bottom, closest to [,] key; col 1 = "." pre-selected)
        "!", ".", ",", "?", ":", ";", "-",
    )
    const val COMMA_PUNCT_EN_DEFAULT_INDEX = 22 // "."

    /** Circled digits, Roman numerals, superscripts & common fractions for digits 1..0. */
    private val DIGIT_CAPSULES: Map<String, List<String>> = mapOf(
        "1" to listOf("1", "①", "Ⅰ", "¹", "½"),
        "2" to listOf("2", "②", "Ⅱ", "²", "⅔"),
        "3" to listOf("3", "③", "Ⅲ", "³", "¾"),
        "4" to listOf("4", "④", "Ⅳ", "⁴"),
        "5" to listOf("5", "⑤", "Ⅴ", "⁵"),
        "6" to listOf("6", "⑥", "Ⅵ", "⁶"),
        "7" to listOf("7", "⑦", "Ⅶ", "⁷"),
        "8" to listOf("8", "⑧", "Ⅷ", "⁸"),
        "9" to listOf("9", "⑨", "Ⅸ", "⁹"),
        "0" to listOf("0", "⑩", "Ⅹ", "⁰", "°"),
    )

    fun digitOptions(digit: String): List<String> = DIGIT_CAPSULES[digit].orEmpty()

    /**
     * Multi-option capsule for Daqian 41-key character keys.
     * Index 0 ALWAYS matches [defaultSym] for 100% hold-and-release compatibility.
     */
    fun daqianOptions(code: Char, defaultSym: String): List<String> {
        if (defaultSym.isEmpty()) return emptyList()
        DIGIT_CAPSULES[defaultSym]?.let { return it }
        return when (code) {
            'q' -> listOf("@", "q", "Q")
            'w' -> listOf("#", "w", "W", "№")
            'e' -> listOf("$", "e", "E", "NT$", "€", "¥")
            'r' -> listOf("%", "r", "R", "‰")
            't' -> listOf("&", "t", "T", "§")
            'y' -> listOf("*", "y", "Y", "×", "※")
            'u' -> listOf("(", "（", "u", "U", "{")
            'i' -> listOf(")", "）", "i", "I", "}")
            'o' -> listOf("「", "『", "【", "《", "o", "O")
            'p' -> listOf("」", "』", "】", "》", "p", "P")

            'a' -> listOf("！", "!", "a", "A")
            's' -> listOf("？", "?", "s", "S")
            'd' -> listOf("：", ":", "d", "D")
            'f' -> listOf("；", ";", "f", "F")
            'g' -> listOf("、", "·", "g", "G")
            'h' -> listOf("～", "~", "—", "h", "H")
            'j' -> listOf("/", "／", "\\", "÷", "j", "J")
            'k' -> listOf("+", "±", "k", "K")
            'l' -> listOf("=", "≠", "≈", "l", "L")
            ';' -> listOf("_", "-", "—", "…")

            'z' -> listOf("\"", "“", "”", "z", "Z")
            'x' -> listOf("'", "‘", "’", "x", "X")
            'c' -> listOf("[", "【", "{", "c", "C")
            'v' -> listOf("]", "】", "}", "v", "V")
            'b' -> listOf("<", "《", "≤", "b", "B")
            'n' -> listOf(">", "》", "≥", "n", "N")
            'm' -> listOf(":", "：", ";", "m", "M")
            ',' -> listOf("，", ",", "、")
            '.' -> listOf("。", ".", "…", "……")
            '/' -> listOf("？", "?", "！", "!")
            '-' -> listOf("-", "—", "–", "～")
            else -> listOf(defaultSym)
        }
    }

    /**
     * Multi-option capsule for English QWERTY keys (non-password mode).
     * Index 0 ALWAYS matches [defaultSym] for 100% hold-and-release compatibility.
     */
    fun qwertyOptions(lowerChar: Char, defaultSym: String): List<String> {
        if (defaultSym.isEmpty()) return emptyList()
        return when (lowerChar) {
            'q' -> if (defaultSym == "1") listOf("1", "①", "Ⅰ", "¹", "½") else listOf(defaultSym, "‰")
            'w' -> if (defaultSym == "2") listOf("2", "②", "Ⅱ", "²") else listOf(defaultSym, "ˇ")
            'e' -> if (defaultSym == "3") {
                listOf("3", "é", "è", "ê", "ë", "③", "Ⅲ", "³")
            } else {
                listOf(defaultSym, "é", "è", "ê", "ë")
            }
            'r' -> if (defaultSym == "4") listOf("4", "④", "Ⅳ", "⁴") else listOf(defaultSym, "\\")
            't' -> if (defaultSym == "5") listOf("5", "⑤", "Ⅴ", "⁵") else listOf(defaultSym, "【")
            'y' -> if (defaultSym == "6") listOf("6", "⑥", "Ⅵ", "⁶") else listOf(defaultSym, "】")
            'u' -> if (defaultSym == "7") {
                listOf("7", "ú", "ù", "û", "ü", "⑦", "Ⅶ", "⁷")
            } else {
                listOf(defaultSym, "ú", "ù", "û", "ü")
            }
            'i' -> if (defaultSym == "8") {
                listOf("8", "í", "ì", "î", "ï", "⑧", "Ⅷ", "⁸")
            } else {
                listOf(defaultSym, "í", "ì", "î", "ï")
            }
            'o' -> if (defaultSym == "9") {
                listOf("9", "ó", "ò", "ô", "ö", "õ", "⑨", "Ⅸ", "⁹")
            } else {
                listOf(defaultSym, "ó", "ò", "ô", "ö", "õ")
            }
            'p' -> if (defaultSym == "0") listOf("0", "⑩", "Ⅹ", "⁰", "°") else listOf(defaultSym, "】", "」")

            'a' -> listOf("@", "á", "à", "â", "ä", "ã", "å", "æ")
            's' -> listOf("#", "ß", "ś", "š")
            'd' -> listOf("&", "°", "†")
            'f' -> listOf("*", "×", "※")
            'g' -> listOf("-", "—", "–")
            'h' -> listOf("+", "±")
            'j' -> listOf("=", "≠", "≈")
            'k' -> listOf("(", "[", "{")
            'l' -> listOf(")", "]", "}")

            'z' -> listOf("_", "ž", "ź")
            'x' -> listOf("$", "€", "£", "¥", "¢")
            'c' -> listOf("\"", "“", "”", "ç", "ć", "č")
            'v' -> listOf("'", "‘", "’", "`")
            'b' -> listOf(":", "：")
            'n' -> listOf(";", "ñ", "ń")
            'm' -> listOf("/", "\\", "÷", "?")
            else -> listOf(defaultSym)
        }
    }
}

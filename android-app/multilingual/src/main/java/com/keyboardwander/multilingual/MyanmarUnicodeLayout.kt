package com.keyboardwander.multilingual

/**
 * Standard Myanmar Unicode 4-row layout (U+1000..U+109F, strictly ZERO Zawgyi mappings).
 * Forces the optional number row OFF so the keyboard never compresses to 6 rows.
 * Every character key uses `ExtKeyKind.CHAR` (single code point) so Shift resets automatically.
 */
object MyanmarUnicodeLayout {
    val ROW1_UNSHIFTED = listOf("၁", "၂", "၃", "၄", "၅", "၆", "၇", "၈", "၉", "၀", "ဟ")
    val ROW1_SHIFTED = listOf("ဍ", "ဎ", "ဋ", "ဌ", "၌", "၍", "၎", "၏", "ဃ", "ဠ", "ဿ")

    val ROW2_UNSHIFTED = listOf("ဆ", "တ", "န", "မ", "အ", "ပ", "က", "င", "သ", "စ")
    val ROW2_SHIFTED = listOf("ဈ", "ဉ", "ဣ", "ဤ", "ဥ", "ဦ", "ဧ", "ဩ", "ဪ", "ဏ")

    val ROW3_UNSHIFTED = listOf("ေ", "ျ", "ိ", "်", "ာ", "့", "ြ", "ု", "ူ", "း", "ဒ")
    val ROW3_SHIFTED = listOf("ဗ", "ှ", "ီ", "္", "ါ", "ံ", "ဲ", "ွ", "ဂ", "ဇ", "ဓ")

    val ROW4_UNSHIFTED = listOf("ဖ", "ထ", "ခ", "လ", "ဘ", "ည", "ရ", "ယ", "ဝ")
    val ROW4_SHIFTED = listOf("(", ")", "?", "\"", "'", "-", "/", ":", "!")

    fun buildRows(req: ExtLayoutRequest): List<List<ExtKeyCell>> = ExtLayoutHelpers.fourRowDirect(
        req = req,
        row1Unshifted = ROW1_UNSHIFTED,
        row1Shifted = ROW1_SHIFTED,
        row2Unshifted = ROW2_UNSHIFTED,
        row2Shifted = ROW2_SHIFTED,
        row3Unshifted = ROW3_UNSHIFTED,
        row3Shifted = ROW3_SHIFTED,
        row4Unshifted = ROW4_UNSHIFTED,
        row4Shifted = ROW4_SHIFTED,
        keyBadge = "緬",
        spaceLabel = "မြန်မာ",
        commaLabel = "၊",
        periodLabel = "။",
    )
}

package com.keyboardwander.multilingual

/**
 * Standard Cambodia NiDA Khmer Unicode 4-row layout (U+1780..U+17FF).
 * Forces the optional number row OFF so the keyboard never compresses to 6 rows.
 * Covers all 33 modern consonants, 16 dependent vowels, Coeng (`្`), digits, and punctuation.
 */
object KhmerNidaLayout {
    val ROW1_UNSHIFTED = listOf("១", "២", "៣", "៤", "៥", "៦", "៧", "៨", "៩", "០", "ឥ")
    val ROW1_SHIFTED = listOf("ឦ", "ៗ", "ឧ", "៛", "ឪ", "៍", "័", "៏", "ឯ", "ឱ", "ឫ")

    val ROW2_UNSHIFTED = listOf("ឆ", "ឹ", "េ", "រ", "ត", "យ", "ុ", "ិ", "ោ", "ផ", "ៀ")
    val ROW2_SHIFTED = listOf("ឈ", "ឺ", "ែ", "ឬ", "ទ", "ួ", "ូ", "ី", "ៅ", "ភ", "ឿ")

    val ROW3_UNSHIFTED = listOf("ា", "ស", "ដ", "ថ", "ង", "ហ", "្", "ក", "ល", "ើ", "់")
    val ROW3_SHIFTED = listOf("ៃ", "ឌ", "ឭ", "ធ", "អ", "ះ", "ញ", "គ", "ឡ", "៉", "៊")

    val ROW4_UNSHIFTED = listOf("ឋ", "ខ", "ច", "វ", "ប", "ន", "ម", "ំ", "ៈ")
    val ROW4_SHIFTED = listOf("ឍ", "ឃ", "ជ", "ព", "ណ", "៌", "?", "(", ")")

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
        keyBadge = "高",
        spaceLabel = "ខ្មែរ",
        commaLabel = "។",
        periodLabel = "៕",
    )
}

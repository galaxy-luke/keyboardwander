package com.keyboardwander.multilingual

/**
 * Standard Lao Unicode 4-row layout (U+0E80..U+0EFF plus Kip symbol `₭`).
 * Forces the optional number row OFF so the keyboard never compresses to 6 rows.
 * Covers all 27 consonants, digraphs `ໜ`/`ໝ`, 4 tone marks, core vowels, and Lao digits.
 */
object LaoStandardLayout {
    val ROW1_UNSHIFTED = listOf("ຢ", "ຟ", "ໂ", "ຖ", "ຸ", "ູ", "ຄ", "ຕ", "ຈ", "ຂ", "ຊ", "ໍ")
    val ROW1_SHIFTED = listOf("໑", "໒", "໓", "໔", "໌", "ຼ", "໕", "໖", "໗", "໘", "໙", "໐")

    val ROW2_UNSHIFTED = listOf("ໆ", "ໄ", "ຳ", "ພ", "ະ", "ິ", "ີ", "ຮ", "ນ", "ຍ", "ບ")
    val ROW2_SHIFTED = listOf("ໜ", "ໝ", "\"", "₭", "%", "ຶ", "ື", "ຣ", "(", ")", "ຯ")

    val ROW3_UNSHIFTED = listOf("ຫ", "ກ", "ດ", "ເ", "້", "່", "າ", "ສ", "ວ", "ງ", "ລ")
    val ROW3_SHIFTED = listOf("໊", "໋", "ົ", "ຽ", "!", "?", "-", "/", ":", ";", "'")

    val ROW4_UNSHIFTED = listOf("ຜ", "ປ", "ແ", "ອ", "ັ", "ທ", "ມ", "ໃ", "ຝ")
    val ROW4_SHIFTED = listOf("+", "=", "*", "@", "#", "$", "_", "[", "]")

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
        keyBadge = "寮",
        spaceLabel = "ລາວ",
        commaLabel = ",",
        periodLabel = ".",
    )
}

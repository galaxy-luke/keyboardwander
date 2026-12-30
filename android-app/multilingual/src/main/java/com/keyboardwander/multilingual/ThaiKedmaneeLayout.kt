package com.keyboardwander.multilingual

/**
 * Standard TIS 820-2538 Thai Kedmanee 4-row layout (plus bottom bar = 5 rows total).
 * Always forces the optional number row OFF so the keyboard never compresses to 6 rows.
 * Uses direct output (no composer); backspace delegates to system code-point deletion.
 */
object ThaiKedmaneeLayout {
    val ROW1_UNSHIFTED = listOf("ๅ", "/", "-", "ภ", "ถ", "ุ", "ึ", "ค", "ต", "จ", "ข", "ช")
    val ROW1_SHIFTED = listOf("+", "๑", "๒", "๓", "๔", "ู", "฿", "๕", "๖", "๗", "๘", "๙")

    val ROW2_UNSHIFTED = listOf("ๆ", "ไ", "ำ", "พ", "ะ", "ั", "ี", "ร", "น", "ย", "บ", "ล")
    val ROW2_SHIFTED = listOf("๐", "\"", "ฎ", "ฑ", "ธ", "ํ", "๊", "ณ", "ฯ", "ญ", "ฐ", ",")

    val ROW3_UNSHIFTED = listOf("ฟ", "ห", "ก", "ด", "เ", "้", "่", "า", "ส", "ว", "ง")
    val ROW3_SHIFTED = listOf("ฤ", "ฆ", "ฏ", "โ", "ฌ", "็", "๋", "ษ", "ศ", "ซ", ".")

    val ROW4_UNSHIFTED = listOf("ผ", "ป", "แ", "อ", "ิ", "ื", "ท", "ม", "ใ", "ฝ")
    val ROW4_SHIFTED = listOf("(", ")", "ฉ", "ฮ", "ฺ", "์", "?", "ฒ", "ฬ", "ฦ")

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
        keyBadge = "泰",
        spaceLabel = "ไทย",
        commaLabel = ",",
        periodLabel = ".",
        row1LongPressOptions = { ch ->
            when (ch) {
                "ข" -> listOf("ข", "ฃ")
                "ค" -> listOf("ค", "ฅ")
                else -> emptyList()
            }
        },
    )
}

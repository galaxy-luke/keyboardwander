package com.keyboardwander.multilingual

/**
 * Vietnamese VNI QWERTY layout with a permanent top modifier digit row (`NumberRowPolicy.FORCE_ON`).
 * Every digit key `1..9, 0` uses `ExtKeyKind.CHAR` so it routes through `VietnameseVniComposer`.
 */
object VietnameseVniLayout {
    private val VNI_DIGITS = arrayOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
    private val VNI_HINTS = arrayOf("´", "`", "̉", "~", ".", "^", "̛", "˘", "đ", "✕")

    private fun vniNumberRow(): List<ExtKeyCell> = VNI_DIGITS.mapIndexed { i, d ->
        ExtKeyCell(
            label = d,
            kind = ExtKeyKind.CHAR,
            code = d[0].code,
            subLabel = VNI_HINTS[i],
            weight = 1f,
        )
    }

    fun buildRows(req: ExtLayoutRequest): List<List<ExtKeyCell>> = ExtLayoutHelpers.qwertyRows(
        req = req,
        keyBadge = "VN",
        spaceLabel = "Tiếng Việt (VNI)",
        commaLabel = ",",
        periodLabel = ".",
        numberRowBuilder = ::vniNumberRow,
    )
}

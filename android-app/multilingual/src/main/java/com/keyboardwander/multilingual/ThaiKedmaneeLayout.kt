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

    private fun thaiKey(primary: String, secondary: String, lpOptions: List<String> = emptyList()): ExtKeyCell =
        ExtKeyCell(
            label = primary,
            kind = ExtKeyKind.LITERAL,
            code = primary.codePointAt(0),
            literal = primary,
            subLabel = secondary,
            flickUpLiteral = secondary,
            flickDownLiteral = secondary,
            longPressFallback = secondary,
            longPressOptions = lpOptions,
            weight = 1f,
        )

    fun buildRows(
        shiftState: ExtShiftState,
        @Suppress("UNUSED_PARAMETER") withNumberRow: Boolean,
        showGlobeKey: Boolean,
        enterLabel: String,
        enterSubLabel: String,
    ): List<List<ExtKeyCell>> {
        val shifted = shiftState != ExtShiftState.OFF
        val r1 = if (shifted) ROW1_SHIFTED else ROW1_UNSHIFTED
        val r1Sub = if (shifted) ROW1_UNSHIFTED else ROW1_SHIFTED
        val r2 = if (shifted) ROW2_SHIFTED else ROW2_UNSHIFTED
        val r2Sub = if (shifted) ROW2_UNSHIFTED else ROW2_SHIFTED
        val r3 = if (shifted) ROW3_SHIFTED else ROW3_UNSHIFTED
        val r3Sub = if (shifted) ROW3_UNSHIFTED else ROW3_SHIFTED
        val r4 = if (shifted) ROW4_SHIFTED else ROW4_UNSHIFTED
        val r4Sub = if (shifted) ROW4_UNSHIFTED else ROW4_SHIFTED

        return listOf(
            r1.mapIndexed { i, ch ->
                val opts = when (ch) {
                    "ข" -> listOf("ข", "ฃ")
                    "ค" -> listOf("ค", "ฅ")
                    else -> emptyList()
                }
                thaiKey(ch, r1Sub[i], opts)
            },
            r2.mapIndexed { i, ch -> thaiKey(ch, r2Sub[i]) },
            r3.mapIndexed { i, ch -> thaiKey(ch, r3Sub[i]) },
            buildList {
                add(
                    ExtKeyCell(
                        label = ExtLayoutHelpers.shiftLabel(shiftState),
                        subLabel = ExtLayoutHelpers.shiftSubLabel(shiftState),
                        kind = ExtKeyKind.SHIFT,
                        weight = 1.25f,
                        isFunctional = true,
                    ),
                )
                addAll(r4.mapIndexed { i, ch -> thaiKey(ch, r4Sub[i]) })
                add(
                    ExtKeyCell(
                        label = "⌫",
                        kind = ExtKeyKind.BACKSPACE,
                        weight = 1.25f,
                        isFunctional = true,
                    ),
                )
            },
            ExtLayoutHelpers.bottomRow(
                keyBadge = "泰",
                spaceLabel = "ไทย",
                commaLabel = ",",
                periodLabel = ".",
                showGlobeKey = showGlobeKey,
                enterLabel = enterLabel,
                enterSubLabel = enterSubLabel,
            ),
        )
    }
}

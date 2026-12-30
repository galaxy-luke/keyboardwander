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

    private fun laoKey(primary: String, secondary: String): ExtKeyCell =
        ExtKeyCell(
            label = primary,
            kind = ExtKeyKind.CHAR,
            code = primary.codePointAt(0),
            literal = primary,
            subLabel = secondary,
            flickUpLiteral = secondary,
            flickDownLiteral = secondary,
            longPressFallback = secondary,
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
            r1.mapIndexed { i, ch -> laoKey(ch, r1Sub[i]) },
            r2.mapIndexed { i, ch -> laoKey(ch, r2Sub[i]) },
            r3.mapIndexed { i, ch -> laoKey(ch, r3Sub[i]) },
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
                addAll(r4.mapIndexed { i, ch -> laoKey(ch, r4Sub[i]) })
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
                keyBadge = "寮",
                spaceLabel = "ລາວ",
                commaLabel = ",",
                periodLabel = ".",
                showGlobeKey = showGlobeKey,
                enterLabel = enterLabel,
                enterSubLabel = enterSubLabel,
            ),
        )
    }
}

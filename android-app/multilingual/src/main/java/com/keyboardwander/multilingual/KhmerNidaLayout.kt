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

    private fun khmerKey(primary: String, secondary: String): ExtKeyCell =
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
            r1.mapIndexed { i, ch -> khmerKey(ch, r1Sub[i]) },
            r2.mapIndexed { i, ch -> khmerKey(ch, r2Sub[i]) },
            r3.mapIndexed { i, ch -> khmerKey(ch, r3Sub[i]) },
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
                addAll(r4.mapIndexed { i, ch -> khmerKey(ch, r4Sub[i]) })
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
                keyBadge = "高",
                spaceLabel = "ខ្មែរ",
                commaLabel = "។",
                periodLabel = "៕",
                showGlobeKey = showGlobeKey,
                enterLabel = enterLabel,
                enterSubLabel = enterSubLabel,
            ),
        )
    }
}

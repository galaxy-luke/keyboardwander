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

    private fun myanmarKey(primary: String, secondary: String): ExtKeyCell =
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
            r1.mapIndexed { i, ch -> myanmarKey(ch, r1Sub[i]) },
            r2.mapIndexed { i, ch -> myanmarKey(ch, r2Sub[i]) },
            r3.mapIndexed { i, ch -> myanmarKey(ch, r3Sub[i]) },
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
                addAll(r4.mapIndexed { i, ch -> myanmarKey(ch, r4Sub[i]) })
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
                keyBadge = "緬",
                spaceLabel = "မြန်မာ",
                commaLabel = "၊",
                periodLabel = "။",
                showGlobeKey = showGlobeKey,
                enterLabel = enterLabel,
                enterSubLabel = enterSubLabel,
            ),
        )
    }
}

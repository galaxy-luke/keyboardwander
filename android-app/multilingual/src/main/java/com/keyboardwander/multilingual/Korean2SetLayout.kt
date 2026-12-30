package com.keyboardwander.multilingual

object Korean2SetLayout {
    private val ROW1_LOWER = charArrayOf('ㅂ', 'ㅈ', 'ㄷ', 'ㄱ', 'ㅅ', 'ㅛ', 'ㅕ', 'ㅑ', 'ㅐ', 'ㅔ')
    private val ROW1_UPPER = charArrayOf('ㅃ', 'ㅉ', 'ㄸ', 'ㄲ', 'ㅆ', 'ㅛ', 'ㅕ', 'ㅑ', 'ㅒ', 'ㅖ')
    private val ROW2 = charArrayOf('ㅁ', 'ㄴ', 'ㅇ', 'ㄹ', 'ㅎ', 'ㅗ', 'ㅓ', 'ㅏ', 'ㅣ')
    private val ROW3 = charArrayOf('ㅋ', 'ㅌ', 'ㅊ', 'ㅍ', 'ㅠ', 'ㅜ', 'ㅡ')

    fun buildRows(req: ExtLayoutRequest): List<List<ExtKeyCell>> {
        val shifted = req.shiftState != ExtShiftState.OFF
        val row1Chars = if (shifted) ROW1_UPPER else ROW1_LOWER
        val row1Flicks = if (req.withNumberRow) "%^~|[]<>{}" else "1234567890"
        val row2Flicks = "@#&*-+=()"
        val row3Flicks = "_\$\"':;/"

        fun jamoCell(ch: Char, sym: String, shiftedCh: Char? = null): ExtKeyCell =
            if (shiftedCh != null && shiftedCh != ch) {
                val up = shiftedCh.toString()
                ExtKeyCell(
                    label = ch.toString(),
                    kind = ExtKeyKind.CHAR,
                    code = ch.code,
                    subLabel = up,
                    flickUpLiteral = up,
                    flickDownLiteral = sym,
                    longPressFallback = up,
                    longPressOptions = listOf(up, sym),
                    weight = 1f,
                )
            } else {
                ExtKeyCell(
                    label = ch.toString(),
                    kind = ExtKeyKind.CHAR,
                    code = ch.code,
                    subLabel = sym,
                    flickUpLiteral = sym,
                    flickDownLiteral = sym,
                    longPressFallback = sym,
                    weight = 1f,
                )
            }

        val rows = ArrayList<List<ExtKeyCell>>(5)
        if (req.withNumberRow) rows.add(ExtLayoutHelpers.numberRow())
        rows.add(
            row1Chars.mapIndexed { i, ch ->
                val pair = if (!shifted) ROW1_UPPER[i] else null
                jamoCell(ch, row1Flicks[i].toString(), shiftedCh = pair)
            },
        )
        rows.add(ROW2.mapIndexed { i, ch -> jamoCell(ch, row2Flicks[i].toString()) })
        rows.add(
            buildList {
                add(
                    ExtKeyCell(
                        label = ExtLayoutHelpers.shiftLabel(req.shiftState),
                        subLabel = ExtLayoutHelpers.shiftSubLabel(req.shiftState),
                        kind = ExtKeyKind.SHIFT,
                        weight = 1.50f,
                        isFunctional = true,
                    ),
                )
                addAll(ROW3.mapIndexed { i, ch -> jamoCell(ch, row3Flicks[i].toString()) })
                add(
                    ExtKeyCell(
                        label = "⌫",
                        kind = ExtKeyKind.BACKSPACE,
                        weight = 1.50f,
                        isFunctional = true,
                    ),
                )
            },
        )
        rows.add(
            ExtLayoutHelpers.bottomRow(
                keyBadge = "韓",
                spaceLabel = "한국어",
                commaLabel = ",",
                periodLabel = ".",
                showGlobeKey = req.showGlobeKey,
                enterLabel = req.enterLabel,
                enterSubLabel = req.enterSubLabel,
            ),
        )
        return rows
    }
}

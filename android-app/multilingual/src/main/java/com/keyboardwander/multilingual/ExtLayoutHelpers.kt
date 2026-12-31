package com.keyboardwander.multilingual

internal object ExtLayoutHelpers {
    fun numberRow(): List<ExtKeyCell> =
        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0").map { d ->
            ExtKeyCell(
                label = d,
                kind = ExtKeyKind.LITERAL,
                literal = d,
                weight = 1f,
            )
        }

    fun shiftLabel(shiftState: ExtShiftState): String = when (shiftState) {
        ExtShiftState.OFF -> "⇧"
        ExtShiftState.SINGLE -> "⬆"
        ExtShiftState.CAPS_LOCK -> "⇪"
    }

    fun shiftSubLabel(shiftState: ExtShiftState): String =
        if (shiftState == ExtShiftState.CAPS_LOCK) "LOCK" else ""

    fun bottomRow(
        keyBadge: String,
        spaceLabel: String,
        commaLabel: String = ",",
        periodLabel: String = ".",
        periodSubLabel: String = "",
        periodFlickUp: String = "",
        periodFlickDown: String = "",
        periodLongPressFallback: String = "",
        periodLongPressOptions: List<String> = emptyList(),
        showGlobeKey: Boolean,
        enterLabel: String,
        enterSubLabel: String,
    ): List<ExtKeyCell> = buildList {
        add(
            ExtKeyCell(
                label = "$keyBadge/中",
                kind = ExtKeyKind.MODE_TOGGLE,
                weight = 1.28f,
                isFunctional = true,
            ),
        )
        add(
            ExtKeyCell(
                label = "123",
                kind = ExtKeyKind.SYMBOLS,
                weight = 1.22f,
                isFunctional = true,
            ),
        )
        add(
            ExtKeyCell(
                label = commaLabel,
                kind = ExtKeyKind.LITERAL,
                literal = commaLabel,
                weight = 0.95f,
            ),
        )
        add(
            ExtKeyCell(
                label = spaceLabel,
                kind = ExtKeyKind.SPACE,
                weight = if (showGlobeKey) 3.05f else 3.85f,
            ),
        )
        add(
            ExtKeyCell(
                label = periodLabel,
                kind = ExtKeyKind.LITERAL,
                literal = periodLabel,
                subLabel = periodSubLabel,
                flickUpLiteral = periodFlickUp,
                flickDownLiteral = periodFlickDown,
                longPressFallback = periodLongPressFallback,
                longPressOptions = periodLongPressOptions,
                weight = 0.95f,
            ),
        )
        if (showGlobeKey) {
            add(
                ExtKeyCell(
                    label = "",
                    kind = ExtKeyKind.GLOBE,
                    weight = 0.80f,
                    isFunctional = true,
                ),
            )
        }
        add(
            ExtKeyCell(
                label = enterLabel,
                subLabel = enterSubLabel,
                flickDownLiteral = if (enterSubLabel.isNotEmpty()) "\n" else "",
                kind = ExtKeyKind.ENTER,
                weight = 1.75f,
                isFunctional = true,
            ),
        )
    }

    fun qwertyRows(
        req: ExtLayoutRequest,
        keyBadge: String,
        spaceLabel: String,
        commaLabel: String,
        periodLabel: String,
        numberRowBuilder: () -> List<ExtKeyCell> = ::numberRow,
        keyCustomizer: ((ch: Char, defaultSym: String, base: ExtKeyCell) -> ExtKeyCell)? = null,
    ): List<List<ExtKeyCell>> = latinRows(
        req = req,
        row1Chars = "qwertyuiop",
        row2Chars = "asdfghjkl",
        row3Chars = "zxcvbnm",
        keyBadge = keyBadge,
        spaceLabel = spaceLabel,
        commaLabel = commaLabel,
        periodLabel = periodLabel,
        numberRowBuilder = numberRowBuilder,
        keyCustomizer = keyCustomizer,
    )

    fun latinRows(
        req: ExtLayoutRequest,
        row1Chars: String,
        row2Chars: String,
        row3Chars: String,
        keyBadge: String,
        spaceLabel: String,
        commaLabel: String = ",",
        periodLabel: String = ".",
        periodSubLabel: String = "",
        periodFlickUp: String = "",
        periodFlickDown: String = periodFlickUp,
        periodLongPressOptions: List<String> = emptyList(),
        numberRowBuilder: () -> List<ExtKeyCell> = ::numberRow,
        keyCustomizer: ((ch: Char, defaultSym: String, base: ExtKeyCell) -> ExtKeyCell)? = null,
    ): List<List<ExtKeyCell>> {
        val uppercase = req.shiftState != ExtShiftState.OFF
        val row1Flicks = if (req.withNumberRow) "%^~|[]<>{}_" else "1234567890-"
        val row2Flicks = "@#&*-+=()!?"
        val row3Flicks = "_\$\"':;/,."
        val sideWeight = if (row3Chars.length >= 9) 1.25f else 1.50f

        fun cell(ch: Char, sym: String): ExtKeyCell {
            val outCh = if (uppercase) ch.uppercaseChar() else ch
            val base = ExtKeyCell(
                label = outCh.toString(),
                kind = ExtKeyKind.CHAR,
                code = outCh.code,
                subLabel = sym,
                flickUpLiteral = sym,
                flickDownLiteral = sym,
                longPressFallback = sym,
                weight = 1f,
            )
            return keyCustomizer?.invoke(ch, sym, base) ?: base
        }

        val rows = ArrayList<List<ExtKeyCell>>(5)
        if (req.withNumberRow) rows.add(numberRowBuilder())
        rows.add(row1Chars.mapIndexed { i, ch -> cell(ch, row1Flicks.getOrNull(i)?.toString().orEmpty()) })
        rows.add(row2Chars.mapIndexed { i, ch -> cell(ch, row2Flicks.getOrNull(i)?.toString().orEmpty()) })
        rows.add(
            buildList {
                add(
                    ExtKeyCell(
                        label = shiftLabel(req.shiftState),
                        subLabel = shiftSubLabel(req.shiftState),
                        kind = ExtKeyKind.SHIFT,
                        weight = sideWeight,
                        isFunctional = true,
                    ),
                )
                addAll(row3Chars.mapIndexed { i, ch -> cell(ch, row3Flicks.getOrNull(i)?.toString().orEmpty()) })
                add(
                    ExtKeyCell(
                        label = "⌫",
                        kind = ExtKeyKind.BACKSPACE,
                        weight = sideWeight,
                        isFunctional = true,
                    ),
                )
            },
        )
        rows.add(
            bottomRow(
                keyBadge = keyBadge,
                spaceLabel = spaceLabel,
                commaLabel = commaLabel,
                periodLabel = periodLabel,
                periodSubLabel = periodSubLabel,
                periodFlickUp = periodFlickUp,
                periodFlickDown = periodFlickDown,
                periodLongPressFallback = periodFlickUp,
                periodLongPressOptions = periodLongPressOptions,
                showGlobeKey = req.showGlobeKey,
                enterLabel = req.enterLabel,
                enterSubLabel = req.enterSubLabel,
            ),
        )
        return rows
    }

    fun fourRowDirect(
        req: ExtLayoutRequest,
        row1Unshifted: List<String>,
        row1Shifted: List<String>,
        row2Unshifted: List<String>,
        row2Shifted: List<String>,
        row3Unshifted: List<String>,
        row3Shifted: List<String>,
        row4Unshifted: List<String>,
        row4Shifted: List<String>,
        keyBadge: String,
        spaceLabel: String,
        commaLabel: String,
        periodLabel: String,
        row1LongPressOptions: ((String) -> List<String>)? = null,
    ): List<List<ExtKeyCell>> {
        val shifted = req.shiftState != ExtShiftState.OFF
        val r1 = if (shifted) row1Shifted else row1Unshifted
        val r1Sub = if (shifted) row1Unshifted else row1Shifted
        val r2 = if (shifted) row2Shifted else row2Unshifted
        val r2Sub = if (shifted) row2Unshifted else row2Shifted
        val r3 = if (shifted) row3Shifted else row3Unshifted
        val r3Sub = if (shifted) row3Unshifted else row3Shifted
        val r4 = if (shifted) row4Shifted else row4Unshifted
        val r4Sub = if (shifted) row4Unshifted else row4Shifted

        fun directKey(primary: String, secondary: String, lpOptions: List<String> = emptyList()): ExtKeyCell =
            ExtKeyCell(
                label = primary,
                kind = ExtKeyKind.CHAR,
                code = primary.codePointAt(0),
                literal = primary,
                subLabel = secondary,
                flickUpLiteral = secondary,
                flickDownLiteral = secondary,
                longPressFallback = secondary,
                longPressOptions = lpOptions,
                weight = 1f,
            )

        return listOf(
            r1.mapIndexed { i, ch -> directKey(ch, r1Sub[i], row1LongPressOptions?.invoke(ch).orEmpty()) },
            r2.mapIndexed { i, ch -> directKey(ch, r2Sub[i]) },
            r3.mapIndexed { i, ch -> directKey(ch, r3Sub[i]) },
            buildList {
                add(
                    ExtKeyCell(
                        label = shiftLabel(req.shiftState),
                        subLabel = shiftSubLabel(req.shiftState),
                        kind = ExtKeyKind.SHIFT,
                        weight = 1.25f,
                        isFunctional = true,
                    ),
                )
                addAll(r4.mapIndexed { i, ch -> directKey(ch, r4Sub[i]) })
                add(
                    ExtKeyCell(
                        label = "⌫",
                        kind = ExtKeyKind.BACKSPACE,
                        weight = 1.25f,
                        isFunctional = true,
                    ),
                )
            },
            bottomRow(
                keyBadge = keyBadge,
                spaceLabel = spaceLabel,
                commaLabel = commaLabel,
                periodLabel = periodLabel,
                showGlobeKey = req.showGlobeKey,
                enterLabel = req.enterLabel,
                enterSubLabel = req.enterSubLabel,
            ),
        )
    }
}

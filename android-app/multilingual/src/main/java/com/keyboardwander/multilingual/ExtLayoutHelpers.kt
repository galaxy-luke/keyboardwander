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
        shiftState: ExtShiftState,
        withNumberRow: Boolean,
        keyBadge: String,
        spaceLabel: String,
        commaLabel: String,
        periodLabel: String,
        showGlobeKey: Boolean,
        enterLabel: String,
        enterSubLabel: String,
        keyCustomizer: ((ch: Char, defaultSym: String, base: ExtKeyCell) -> ExtKeyCell)? = null,
    ): List<List<ExtKeyCell>> {
        val uppercase = shiftState != ExtShiftState.OFF
        val row1Flicks = if (withNumberRow) "%^~|[]<>{}" else "1234567890"
        val row2Flicks = "@#&*-+=()"
        val row3Flicks = "_\$\"':;/"

        fun qCell(ch: Char, sym: String): ExtKeyCell {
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
        if (withNumberRow) rows.add(numberRow())
        rows.add("qwertyuiop".mapIndexed { i, ch -> qCell(ch, row1Flicks[i].toString()) })
        rows.add("asdfghjkl".mapIndexed { i, ch -> qCell(ch, row2Flicks[i].toString()) })
        rows.add(
            buildList {
                add(
                    ExtKeyCell(
                        label = shiftLabel(shiftState),
                        subLabel = shiftSubLabel(shiftState),
                        kind = ExtKeyKind.SHIFT,
                        weight = 1.50f,
                        isFunctional = true,
                    ),
                )
                addAll("zxcvbnm".mapIndexed { i, ch -> qCell(ch, row3Flicks[i].toString()) })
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
            bottomRow(
                keyBadge = keyBadge,
                spaceLabel = spaceLabel,
                commaLabel = commaLabel,
                periodLabel = periodLabel,
                showGlobeKey = showGlobeKey,
                enterLabel = enterLabel,
                enterSubLabel = enterSubLabel,
            ),
        )
        return rows
    }
}

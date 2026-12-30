package com.keyboardwander.multilingual

object JapaneseRomajiLayout {
    private val PERIOD_LONG_PRESS = listOf("ー", "。", "、", "？", "！", "「", "」")
    private val L_LONG_PRESS = listOf("ー", "-")

    fun buildRows(
        shiftState: ExtShiftState,
        withNumberRow: Boolean,
        showGlobeKey: Boolean,
        enterLabel: String,
        enterSubLabel: String,
    ): List<List<ExtKeyCell>> {
        val baseRows = ExtLayoutHelpers.qwertyRows(
            shiftState = shiftState,
            withNumberRow = withNumberRow,
            keyBadge = "日",
            spaceLabel = "日本語",
            commaLabel = "、",
            periodLabel = "。",
            showGlobeKey = showGlobeKey,
            enterLabel = enterLabel,
            enterSubLabel = enterSubLabel,
            keyCustomizer = { ch, _, base ->
                if (ch == 'l') {
                    base.copy(
                        subLabel = "ー",
                        flickUpLiteral = "ー",
                        flickDownLiteral = "-",
                        longPressFallback = "ー",
                        longPressOptions = L_LONG_PRESS,
                    )
                } else {
                    base
                }
            },
        )
        // Upgrade the `。` key in the bottom row with fast `ー` flick/long-press access.
        val lastRow = baseRows.last().map { cell ->
            if (cell.kind == ExtKeyKind.LITERAL && cell.literal == "。") {
                cell.copy(
                    subLabel = "ー",
                    flickUpLiteral = "ー",
                    flickDownLiteral = "-",
                    longPressFallback = "ー",
                    longPressOptions = PERIOD_LONG_PRESS,
                )
            } else {
                cell
            }
        }
        return baseRows.dropLast(1) + listOf(lastRow)
    }
}

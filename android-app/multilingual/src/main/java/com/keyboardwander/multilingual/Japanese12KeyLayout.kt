package com.keyboardwander.multilingual

/**
 * Authentic iOS / Gboard / Simeji 4-row x 5-column Japanese 12-key 50-on Flick layout.
 * Forces the optional number row OFF and shares `FKDICT_KIND_JA_KANJI` (`lang_ja_kanji.fkdict`, mounted via `"ja_kanji"` slot).
 */
object Japanese12KeyLayout {
    private fun flickKana(
        center: String,
        left: String,
        up: String,
        right: String,
        down: String,
        hint: String,
    ): ExtKeyCell = ExtKeyCell(
        label = center,
        kind = ExtKeyKind.CHAR,
        code = center.codePointAt(0),
        subLabel = hint,
        flickLeftLiteral = left,
        flickUpLiteral = up,
        flickRightLiteral = right,
        flickDownLiteral = down,
        weight = 1.20f,
    )

    fun buildRows(req: ExtLayoutRequest): List<List<ExtKeyCell>> = listOf(
        // Row 1
        listOf(
            if (req.showGlobeKey) {
                ExtKeyCell(label = "", kind = ExtKeyKind.GLOBE, weight = 1.05f, isFunctional = true)
            } else {
                ExtKeyCell(
                    label = "「",
                    kind = ExtKeyKind.CHAR,
                    code = '「'.code,
                    subLabel = "」",
                    flickLeftLiteral = "（",
                    flickUpLiteral = "『",
                    flickRightLiteral = "」",
                    flickDownLiteral = "）",
                    weight = 1.05f,
                    isFunctional = true,
                )
            },
            flickKana("あ", "い", "う", "え", "お", "いうえお"),
            flickKana("か", "き", "く", "け", "こ", "きくけこ"),
            flickKana("さ", "し", "す", "せ", "そ", "しすせそ"),
            ExtKeyCell(label = "⌫", kind = ExtKeyKind.BACKSPACE, weight = 1.15f, isFunctional = true),
        ),
        // Row 2
        listOf(
            ExtKeyCell(label = "、", kind = ExtKeyKind.LITERAL, literal = "、", weight = 1.05f),
            flickKana("た", "ち", "つ", "て", "と", "ちつてと"),
            flickKana("な", "に", "ぬ", "ね", "の", "にぬねの"),
            flickKana("は", "ひ", "ふ", "へ", "ほ", "ひふへほ"),
            ExtKeyCell(
                label = "ー",
                kind = ExtKeyKind.CHAR,
                code = 'ー'.code,
                subLabel = "〜",
                flickLeftLiteral = "〜",
                flickUpLiteral = "・",
                flickRightLiteral = "…",
                flickDownLiteral = "っ",
                weight = 1.15f,
            ),
        ),
        // Row 3
        listOf(
            ExtKeyCell(
                label = "゛゜小",
                kind = ExtKeyKind.CHAR,
                code = JapaneseKanaComposer.DAKUTEN_CYCLE_CODE,
                weight = 1.05f,
                isFunctional = true,
            ),
            flickKana("ま", "み", "む", "め", "も", "みむめも"),
            flickKana("や", "（", "ゆ", "）", "よ", "ゆよ"),
            flickKana("ら", "り", "る", "れ", "ろ", "りるれろ"),
            ExtKeyCell(label = "空白", kind = ExtKeyKind.SPACE, weight = 1.15f),
        ),
        // Row 4
        listOf(
            ExtKeyCell(label = "あ/中", kind = ExtKeyKind.MODE_TOGGLE, weight = 1.05f, isFunctional = true),
            ExtKeyCell(label = "123", kind = ExtKeyKind.SYMBOLS, weight = 1.20f, isFunctional = true),
            flickKana("わ", "を", "ん", "ー", "〜", "をんー"),
            flickKana("。", "、", "？", "！", "…", "、?!"),
            ExtKeyCell(
                label = req.enterLabel,
                subLabel = req.enterSubLabel,
                flickDownLiteral = if (req.enterSubLabel.isNotEmpty()) "\n" else "",
                kind = ExtKeyKind.ENTER,
                weight = 1.15f,
                isFunctional = true,
            ),
        ),
    )
}

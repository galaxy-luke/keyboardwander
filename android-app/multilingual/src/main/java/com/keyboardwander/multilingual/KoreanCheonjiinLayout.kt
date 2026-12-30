package com.keyboardwander.multilingual

/**
 * Authentic Samsung Cheonjiin (천지인) 4-row large-key Korean layout.
 * Forces the optional number row OFF so the 10-key thumb grid remains spacious.
 */
object KoreanCheonjiinLayout {
    fun buildRows(req: ExtLayoutRequest): List<List<ExtKeyCell>> = listOf(
        listOf(
            ExtKeyCell(label = "ㅣ", kind = ExtKeyKind.CHAR, code = 'ㅣ'.code, weight = 1f),
            ExtKeyCell(label = "ㆍ", kind = ExtKeyKind.CHAR, code = 'ㆍ'.code, weight = 1f),
            ExtKeyCell(label = "ㅡ", kind = ExtKeyKind.CHAR, code = 'ㅡ'.code, weight = 1f),
            ExtKeyCell(label = "⌫", kind = ExtKeyKind.BACKSPACE, weight = 1.15f, isFunctional = true),
        ),
        listOf(
            ExtKeyCell(label = "ㄱ ㅋ", kind = ExtKeyKind.CHAR, code = 'ㄱ'.code, subLabel = "ㄲ", weight = 1f),
            ExtKeyCell(label = "ㄴ ㄹ", kind = ExtKeyKind.CHAR, code = 'ㄴ'.code, weight = 1f),
            ExtKeyCell(label = "ㄷ ㅌ", kind = ExtKeyKind.CHAR, code = 'ㄷ'.code, subLabel = "ㄸ", weight = 1f),
            ExtKeyCell(label = "→", kind = ExtKeyKind.CHAR, code = '→'.code, subLabel = "확정", weight = 1.15f, isFunctional = true),
        ),
        listOf(
            ExtKeyCell(label = "ㅂ ㅍ", kind = ExtKeyKind.CHAR, code = 'ㅂ'.code, subLabel = "ㅃ", weight = 1f),
            ExtKeyCell(label = "ㅅ ㅎ", kind = ExtKeyKind.CHAR, code = 'ㅅ'.code, subLabel = "ㅆ", weight = 1f),
            ExtKeyCell(label = "ㅈ ㅊ", kind = ExtKeyKind.CHAR, code = 'ㅈ'.code, subLabel = "ㅉ", weight = 1f),
            ExtKeyCell(label = "ㅇ ㅁ", kind = ExtKeyKind.CHAR, code = 'ㅇ'.code, weight = 1.15f),
        ),
        ExtLayoutHelpers.bottomRow(
            keyBadge = "천",
            spaceLabel = "천지인",
            commaLabel = ",",
            periodLabel = ".",
            showGlobeKey = req.showGlobeKey,
            enterLabel = req.enterLabel,
            enterSubLabel = req.enterSubLabel,
        ),
    )
}

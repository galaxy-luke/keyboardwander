package com.keyboardwander.multilingual

object VietnameseTelexLayout {
    fun buildRows(req: ExtLayoutRequest): List<List<ExtKeyCell>> = ExtLayoutHelpers.qwertyRows(
        req = req,
        keyBadge = "越",
        spaceLabel = "Tiếng Việt",
        commaLabel = ",",
        periodLabel = ".",
    )
}

package com.keyboardwander.multilingual

object VietnameseTelexLayout {
    fun buildRows(
        shiftState: ExtShiftState,
        withNumberRow: Boolean,
        showGlobeKey: Boolean,
        enterLabel: String,
        enterSubLabel: String,
    ): List<List<ExtKeyCell>> = ExtLayoutHelpers.qwertyRows(
        shiftState = shiftState,
        withNumberRow = withNumberRow,
        keyBadge = "越",
        spaceLabel = "Tiếng Việt",
        commaLabel = ",",
        periodLabel = ".",
        showGlobeKey = showGlobeKey,
        enterLabel = enterLabel,
        enterSubLabel = enterSubLabel,
    )
}

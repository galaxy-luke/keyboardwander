package com.keyboardwander.multilingual

/**
 * Indonesian / Malay Latin QWERTY layout.
 * Zero composer overhead (direct ASCII / accented vowel output).
 * Long-press `e`/`E` provides `é`/`è` for common loanwords and disambiguation.
 */
object IndonesianMalayLayout {
    fun buildRows(
        shiftState: ExtShiftState,
        withNumberRow: Boolean,
        showGlobeKey: Boolean,
        enterLabel: String,
        enterSubLabel: String,
    ): List<List<ExtKeyCell>> = ExtLayoutHelpers.qwertyRows(
        shiftState = shiftState,
        withNumberRow = withNumberRow,
        keyBadge = "印",
        spaceLabel = "Bahasa Indonesia",
        commaLabel = ",",
        periodLabel = ".",
        showGlobeKey = showGlobeKey,
        enterLabel = enterLabel,
        enterSubLabel = enterSubLabel,
    ) { ch, defaultSym, base ->
        val upper = shiftState != ExtShiftState.OFF
        when (ch) {
            'e' -> base.copy(
                longPressOptions = if (upper) {
                    listOf("E", "É", "È", defaultSym)
                } else {
                    listOf("e", "é", "è", defaultSym)
                },
            )
            else -> base
        }
    }
}

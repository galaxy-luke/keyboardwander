package com.keyboardwander.multilingual

/**
 * Indonesian / Malay Latin QWERTY layout.
 * Zero composer overhead (direct ASCII / accented vowel output).
 * Long-press `e`/`E` provides `é`/`è` for common loanwords and disambiguation.
 */
object IndonesianMalayLayout {
    fun buildRows(req: ExtLayoutRequest): List<List<ExtKeyCell>> = ExtLayoutHelpers.qwertyRows(
        req = req,
        keyBadge = "印",
        spaceLabel = "Bahasa Indonesia",
        commaLabel = ",",
        periodLabel = ".",
    ) { ch, defaultSym, base ->
        val upper = req.shiftState != ExtShiftState.OFF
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

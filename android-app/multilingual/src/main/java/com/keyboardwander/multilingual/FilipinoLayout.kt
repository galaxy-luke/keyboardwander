package com.keyboardwander.multilingual

/**
 * Filipino / Tagalog Latin QWERTY layout.
 * Exposes `ñ`/`Ñ` on `N`/`n` (subLabel, flick up, long-press) and acute/grave/circumflex
 * vowel accents via long-press options.
 */
object FilipinoLayout {
    fun buildRows(
        shiftState: ExtShiftState,
        withNumberRow: Boolean,
        showGlobeKey: Boolean,
        enterLabel: String,
        enterSubLabel: String,
    ): List<List<ExtKeyCell>> = ExtLayoutHelpers.qwertyRows(
        shiftState = shiftState,
        withNumberRow = withNumberRow,
        keyBadge = "菲",
        spaceLabel = "Filipino",
        commaLabel = ",",
        periodLabel = ".",
        showGlobeKey = showGlobeKey,
        enterLabel = enterLabel,
        enterSubLabel = enterSubLabel,
    ) { ch, defaultSym, base ->
        val upper = shiftState != ExtShiftState.OFF
        when (ch) {
            'n' -> {
                val enye = if (upper) "Ñ" else "ñ"
                base.copy(
                    subLabel = enye,
                    flickUpLiteral = enye,
                    flickDownLiteral = enye,
                    longPressFallback = enye,
                    longPressOptions = listOf(enye, defaultSym),
                )
            }
            'a' -> base.copy(
                longPressOptions = if (upper) listOf("Á", "À", "Â", defaultSym) else listOf("á", "à", "â", defaultSym),
            )
            'e' -> base.copy(
                longPressOptions = if (upper) listOf("É", "È", "Ê", defaultSym) else listOf("é", "è", "ê", defaultSym),
            )
            'i' -> base.copy(
                longPressOptions = if (upper) listOf("Í", "Ì", "Î", defaultSym) else listOf("í", "ì", "î", defaultSym),
            )
            'o' -> base.copy(
                longPressOptions = if (upper) listOf("Ó", "Ò", "Ô", defaultSym) else listOf("ó", "ò", "ô", defaultSym),
            )
            'u' -> base.copy(
                longPressOptions = if (upper) listOf("Ú", "Ù", "Û", defaultSym) else listOf("ú", "ù", "û", defaultSym),
            )
            else -> base
        }
    }
}

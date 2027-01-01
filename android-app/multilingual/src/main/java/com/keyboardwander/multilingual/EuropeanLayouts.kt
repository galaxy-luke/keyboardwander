package com.keyboardwander.multilingual

/**
 * Compact declarative layouts for the 6 major European languages (`es_es`, `fr_fr`, `de_de`,
 * `pt_br`, `it_it`, `ru_ru`). Zero composers, zero dictionaries, zero `:ime` changes.
 */
object EuropeanLayouts {

    private fun accentedCell(
        base: ExtKeyCell,
        sym: String,
        primaryAccent: String?,
        options: List<String>,
    ): ExtKeyCell = when {
        primaryAccent != null -> base.copy(
            subLabel = primaryAccent,
            flickUpLiteral = primaryAccent,
            flickDownLiteral = primaryAccent,
            longPressFallback = primaryAccent,
            longPressOptions = options,
        )
        options.isNotEmpty() -> base.copy(longPressOptions = options)
        else -> base
    }

    fun buildSpanishRows(req: ExtLayoutRequest): List<List<ExtKeyCell>> {
        val up = req.shiftState != ExtShiftState.OFF
        fun c(l: String, u: String) = if (up) u else l
        return ExtLayoutHelpers.latinRows(
            req = req,
            row1Chars = "qwertyuiop",
            row2Chars = "asdfghjklñ",
            row3Chars = "zxcvbnm",
            keyBadge = "ES",
            spaceLabel = "Español",
            periodSubLabel = "¿",
            periodFlickUp = "¿",
            periodFlickDown = "¿",
            periodLongPressOptions = listOf("?", "¿", "!", "¡", "…"),
        ) { ch, sym, base ->
            when (ch) {
                'a' -> accentedCell(base, sym, c("á", "Á"), listOf(c("á", "Á"), c("à", "À"), sym))
                'e' -> accentedCell(base, sym, c("é", "É"), listOf(c("é", "É"), c("è", "È"), "€", sym))
                'i' -> accentedCell(base, sym, c("í", "Í"), listOf(c("í", "Í"), c("ì", "Ì"), sym))
                'o' -> accentedCell(base, sym, c("ó", "Ó"), listOf(c("ó", "Ó"), c("ò", "Ò"), sym))
                'u' -> accentedCell(base, sym, c("ú", "Ú"), listOf(c("ú", "Ú"), c("ü", "Ü"), sym))
                'n' -> accentedCell(base, sym, null, listOf(c("ñ", "Ñ"), sym))
                else -> base
            }
        }
    }

    fun buildFrenchRows(req: ExtLayoutRequest): List<List<ExtKeyCell>> {
        val up = req.shiftState != ExtShiftState.OFF
        fun c(l: String, u: String) = if (up) u else l
        return ExtLayoutHelpers.latinRows(
            req = req,
            row1Chars = "azertyuiop",
            row2Chars = "qsdfghjklm",
            row3Chars = "wxcvbn",
            keyBadge = "FR",
            spaceLabel = "Français",
            periodLongPressOptions = listOf("'", "«", "»", "?", "!"),
        ) { ch, sym, base ->
            when (ch) {
                'c' -> accentedCell(base, sym, c("ç", "Ç"), listOf(c("ç", "Ç"), sym))
                'e' -> accentedCell(
                    base,
                    sym,
                    c("é", "É"),
                    listOf(c("é", "É"), c("è", "È"), c("ê", "Ê"), c("ë", "Ë"), "€", sym),
                )
                'a' -> accentedCell(
                    base,
                    sym,
                    null,
                    listOf(c("à", "À"), c("â", "Â"), c("æ", "Æ"), c("á", "Á")),
                )
                'u' -> accentedCell(base, sym, null, listOf(c("ù", "Ù"), c("û", "Û"), c("ü", "Ü")))
                'i' -> accentedCell(base, sym, null, listOf(c("î", "Î"), c("ï", "Ï")))
                'o' -> accentedCell(base, sym, null, listOf(c("ô", "Ô"), c("œ", "Œ")))
                else -> base
            }
        }
    }

    fun buildGermanRows(req: ExtLayoutRequest): List<List<ExtKeyCell>> {
        val up = req.shiftState != ExtShiftState.OFF
        fun c(l: String, u: String) = if (up) u else l
        return ExtLayoutHelpers.latinRows(
            req = req,
            row1Chars = "qwertzuiop",
            row2Chars = "asdfghjkl",
            row3Chars = "yxcvbnm",
            keyBadge = "DE",
            spaceLabel = "Deutsch",
        ) { ch, sym, base ->
            when (ch) {
                'a' -> accentedCell(base, sym, c("ä", "Ä"), listOf(c("ä", "Ä"), sym))
                'o' -> accentedCell(base, sym, c("ö", "Ö"), listOf(c("ö", "Ö"), sym))
                'u' -> accentedCell(base, sym, c("ü", "Ü"), listOf(c("ü", "Ü"), sym))
                's' -> {
                    val primary = if (up) "ẞ" else "ß"
                    val opts = if (up) listOf("ẞ", "ß", sym) else listOf("ß", sym)
                    accentedCell(base, sym, primary, opts)
                }
                'e' -> accentedCell(base, sym, null, listOf("€", c("é", "É"), c("è", "È")))
                else -> base
            }
        }
    }

    fun buildPortugueseRows(req: ExtLayoutRequest): List<List<ExtKeyCell>> {
        val up = req.shiftState != ExtShiftState.OFF
        fun c(l: String, u: String) = if (up) u else l
        return ExtLayoutHelpers.latinRows(
            req = req,
            row1Chars = "qwertyuiop",
            row2Chars = "asdfghjkl",
            row3Chars = "zxcvbnm",
            keyBadge = "PT",
            spaceLabel = "Português",
        ) { ch, sym, base ->
            when (ch) {
                'c' -> accentedCell(base, sym, c("ç", "Ç"), listOf(c("ç", "Ç"), sym))
                'a' -> accentedCell(
                    base,
                    sym,
                    null,
                    listOf(c("á", "Á"), c("ã", "Ã"), c("â", "Â"), c("à", "À")),
                )
                'e' -> accentedCell(base, sym, null, listOf(c("é", "É"), c("ê", "Ê"), "€"))
                'i' -> accentedCell(base, sym, null, listOf(c("í", "Í")))
                'o' -> accentedCell(base, sym, null, listOf(c("ó", "Ó"), c("õ", "Õ"), c("ô", "Ô")))
                'u' -> accentedCell(base, sym, null, listOf(c("ú", "Ú")))
                else -> base
            }
        }
    }

    fun buildItalianRows(req: ExtLayoutRequest): List<List<ExtKeyCell>> {
        val up = req.shiftState != ExtShiftState.OFF
        fun c(l: String, u: String) = if (up) u else l
        return ExtLayoutHelpers.latinRows(
            req = req,
            row1Chars = "qwertyuiop",
            row2Chars = "asdfghjkl",
            row3Chars = "zxcvbnm",
            keyBadge = "IT",
            spaceLabel = "Italiano",
        ) { ch, sym, base ->
            when (ch) {
                'a' -> accentedCell(base, sym, c("à", "À"), listOf(c("à", "À"), c("á", "Á"), sym))
                'e' -> accentedCell(base, sym, c("è", "È"), listOf(c("è", "È"), c("é", "É"), "€"))
                'i' -> accentedCell(base, sym, c("ì", "Ì"), listOf(c("ì", "Ì"), c("í", "Í"), sym))
                'o' -> accentedCell(base, sym, c("ò", "Ò"), listOf(c("ò", "Ò"), c("ó", "Ó"), sym))
                'u' -> accentedCell(base, sym, c("ù", "Ù"), listOf(c("ù", "Ù"), c("ú", "Ú"), sym))
                else -> base
            }
        }
    }

    fun buildRussianRows(req: ExtLayoutRequest): List<List<ExtKeyCell>> {
        val up = req.shiftState != ExtShiftState.OFF
        fun c(l: String, u: String) = if (up) u else l
        return ExtLayoutHelpers.latinRows(
            req = req,
            row1Chars = "йцукенгшщзх",
            row2Chars = "фывапролджэ",
            row3Chars = "ячсмитьбю",
            keyBadge = "RU",
            spaceLabel = "Русский",
        ) { ch, sym, base ->
            when (ch) {
                'е' -> {
                    val primary = c("ё", "Ё")
                    val opts = if (sym.isNotEmpty()) listOf(primary, sym) else listOf(primary)
                    accentedCell(base, sym, primary, opts)
                }
                'ь' -> {
                    val primary = c("ъ", "Ъ")
                    val opts = if (sym.isNotEmpty()) listOf(primary, sym) else listOf(primary)
                    accentedCell(base, sym, primary, opts)
                }
                else -> base
            }
        }
    }
}

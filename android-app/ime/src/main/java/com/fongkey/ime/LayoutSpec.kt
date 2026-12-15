package com.fongkey.ime

/**
 * Declarative keyboard layout specs shared by Canvas rendering & hit-testing.
 *
 * Ergonomic design:
 *  - 100% WYSIWYG Daqian Zhuyin hints (every top-right subLabel matches exact long-press/flick output)
 *  - SwiftKey-style 3x4 highlighted Calculator Numpad + Symbols on ?123 (+ Page 2 [更多])
 *  - Bottom-row long-press shortcuts: [123] -> ⚙ Settings, [，]/[,] -> 🎤 Offline Voice, [。]/[.] -> ？/?
 *  - Stable bottom-right Enter key (never auto-morphs); 0.45s long-press -> ↵ newline when showing 搜尋/傳送
 */
enum class KeyboardMode {
    DAQIAN_41,
    QWERTY_EN,
    QWERTY_PASSWORD,
    SYMBOLS_123,
    SYMBOLS_MORE,
}

enum class ShiftState {
    OFF,
    SINGLE,
    CAPS_LOCK,
}

enum class EnterKeyVisual {
    NEWLINE,
    SEARCH,
    SEND,
    GO,
    DONE,
    NEXT,
}

enum class KeyAction {
    CHAR,
    SPACE,
    BACKSPACE,
    ENTER,
    SHIFT,
    CAPS_LOCK_TOGGLE,
    MODE_TOGGLE_ZH_EN,
    TOGGLE_TRAD_SIMP,
    MODE_SYMBOLS,
    QUICK_FLICK_123,
    MODE_SYMBOLS_MORE,
    MODE_RETURN_ALPHA,
    MODE_IME_SWITCH,
    LITERAL_TEXT,
    OPEN_SETTINGS,
    START_VOICE,
    TOGGLE_HANDWRITING,
    TOGGLE_CLIPBOARD,
    TOGGLE_TRANSLATE,
    TOGGLE_INCOGNITO,
    OPEN_RESIZE_OVERLAY,
}

data class KeySpec(
    val label: String,
    val subLabel: String = "",
    val bottomRightLabel: String = "",
    val flickLiteral: String = "",
    val code: Int = 0,
    val action: KeyAction = KeyAction.CHAR,
    val longPressAction: KeyAction? = null,
    val weight: Float = 1.0f,
    val literal: String = "",
    val isFunctional: Boolean = false,
    val isNumericHighlight: Boolean = false,
)

object LayoutSpec {
    fun buildRows(
        mode: KeyboardMode,
        shiftState: ShiftState,
        enterLabel: String,
        enterSubLabel: String = "",
        showGlobeKey: Boolean = false,
        numberRowZhuyin: Boolean = false,
        numberRowEnglish: Boolean = false,
        showMixedEnHints: Boolean = true,
        simplifiedMode: Boolean = false,
    ): List<List<KeySpec>> {
        return when (mode) {
            KeyboardMode.DAQIAN_41 -> buildDaqianRows(
                enterLabel,
                enterSubLabel,
                showGlobeKey,
                numberRowZhuyin,
                showMixedEnHints,
                simplifiedMode,
            )
            KeyboardMode.QWERTY_EN -> buildQwertyRows(
                shiftState,
                enterLabel,
                enterSubLabel,
                numberRowEnglish,
                showGlobeKey,
                isPasswordMode = false,
                simplifiedMode = simplifiedMode,
            )
            KeyboardMode.QWERTY_PASSWORD -> buildQwertyRows(
                shiftState,
                enterLabel,
                enterSubLabel,
                withNumberRow = true,
                showGlobeKey = showGlobeKey,
                isPasswordMode = true,
                simplifiedMode = simplifiedMode,
            )
            KeyboardMode.SYMBOLS_123 -> buildSymbolsNumpadRows(enterLabel, enterSubLabel)
            KeyboardMode.SYMBOLS_MORE -> buildSymbolsMoreRows(enterLabel, enterSubLabel)
        }
    }

    private fun k(
        label: String,
        sub: String,
        code: Char,
        flick: String = sub,
        w: Float = 1f,
        enHint: String = "",
    ) = KeySpec(
        label = label,
        subLabel = sub,
        bottomRightLabel = enHint,
        flickLiteral = flick,
        code = code.code,
        action = KeyAction.CHAR,
        weight = w,
    )

    private fun fn(
        label: String,
        action: KeyAction,
        w: Float = 1.2f,
        sub: String = "",
        flick: String = "",
        longPressAction: KeyAction? = null,
    ) = KeySpec(
        label = label,
        subLabel = sub,
        flickLiteral = flick,
        action = action,
        longPressAction = longPressAction,
        weight = w,
        isFunctional = true,
    )

    private fun lit(
        label: String,
        text: String = label,
        w: Float = 1f,
        sub: String = "",
        flick: String = "",
        longPressAction: KeyAction? = null,
        numericHighlight: Boolean = false,
    ) = KeySpec(
        label = label,
        subLabel = sub,
        flickLiteral = flick,
        action = KeyAction.LITERAL_TEXT,
        longPressAction = longPressAction,
        weight = w,
        literal = text,
        isNumericHighlight = numericHighlight,
    )

    private fun enterKey(enterLabel: String, enterSubLabel: String, w: Float = 2.15f): KeySpec {
        return fn(
            label = enterLabel,
            action = KeyAction.ENTER,
            w = w,
            sub = enterSubLabel,
            flick = if (enterSubLabel.isNotEmpty()) "\n" else "",
        )
    }

    private fun numberRow(): List<KeySpec> =
        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0").map { lit(it) }

    private fun buildDaqianRows(
        enterLabel: String,
        enterSubLabel: String,
        showGlobeKey: Boolean,
        withNumberRow: Boolean,
        showMixedEnHints: Boolean,
        simplifiedMode: Boolean,
    ): List<List<KeySpec>> {
        fun eh(letter: String) = if (showMixedEnHints) letter else ""
        val rows = mutableListOf<List<KeySpec>>()
        if (withNumberRow) {
            rows.add(numberRow())
        }
        // Row 1: 10 equal columns (ㄅㄉˇˋㄓˊ˙ㄚㄞㄢ) — aligned 4x10 ChaoZhuyin/SwiftKey grid!
        rows.add(
            listOf(
                k("ㄅ", if (withNumberRow) "" else "1", '1', if (withNumberRow) "" else "1"),
                k("ㄉ", if (withNumberRow) "" else "2", '2', if (withNumberRow) "" else "2"),
                k("ˇ", if (withNumberRow) "" else "3", '3', if (withNumberRow) "" else "3"),
                k("ˋ", if (withNumberRow) "" else "4", '4', if (withNumberRow) "" else "4"),
                k("ㄓ", if (withNumberRow) "" else "5", '5', if (withNumberRow) "" else "5"),
                k("ˊ", if (withNumberRow) "" else "6", '6', if (withNumberRow) "" else "6"),
                k("˙", if (withNumberRow) "" else "7", '7', if (withNumberRow) "" else "7"),
                k("ㄚ", if (withNumberRow) "" else "8", '8', if (withNumberRow) "" else "8"),
                k("ㄞ", if (withNumberRow) "" else "9", '9', if (withNumberRow) "" else "9"),
                k("ㄢ", if (withNumberRow) "" else "0", '0', if (withNumberRow) "" else "0"),
            )
        )
        // Row 2: 10 equal columns — Top-right = WYSIWYG long-press symbol; Bottom-right = optional QWERTY mixed-EN hint
        rows.add(
            listOf(
                k("ㄆ", "@", 'q', enHint = eh("q")), k("ㄊ", "#", 'w', enHint = eh("w")), k("ㄍ", "$", 'e', enHint = eh("e")),
                k("ㄐ", "%", 'r', enHint = eh("r")), k("ㄔ", "&", 't', enHint = eh("t")), k("ㄗ", "*", 'y', enHint = eh("y")),
                k("ㄧ", "(", 'u', enHint = eh("u")), k("ㄛ", ")", 'i', enHint = eh("i")), k("ㄟ", "「", 'o', enHint = eh("o")),
                k("ㄣ", "」", 'p', enHint = eh("p")),
            )
        )
        // Row 3: 10 equal columns — Top-right = WYSIWYG symbol; Bottom-right = optional QWERTY mixed-EN hint
        rows.add(
            listOf(
                k("ㄇ", "！", 'a', enHint = eh("a")), k("ㄋ", "？", 's', enHint = eh("s")), k("ㄎ", "：", 'd', enHint = eh("d")),
                k("ㄑ", "；", 'f', enHint = eh("f")), k("ㄕ", "、", 'g', enHint = eh("g")), k("ㄘ", "～", 'h', enHint = eh("h")),
                k("ㄨ", "/", 'j', enHint = eh("j")), k("ㄜ", "+", 'k', enHint = eh("k")), k("ㄠ", "=", 'l', enHint = eh("l")),
                k("ㄤ", "_", ';'),
            )
        )
        // Row 4: 10 equal columns (ㄈㄌㄏㄒㄖㄙㄩㄝㄡㄥ) — aligned cleanly with Rows 1-3!
        rows.add(
            listOf(
                k("ㄈ", "\"", 'z', enHint = eh("z")), k("ㄌ", "'", 'x', enHint = eh("x")), k("ㄏ", "[", 'c', enHint = eh("c")),
                k("ㄒ", "]", 'v', enHint = eh("v")), k("ㄖ", "<", 'b', enHint = eh("b")), k("ㄙ", ">", 'n', enHint = eh("n")),
                k("ㄩ", ":", 'm', enHint = eh("m")), k("ㄝ", "，", ','), k("ㄡ", "。", '.'),
                k("ㄥ", "？", '/'),
            )
        )
        // Row 5: FongKey ergonomic bottom row ([中/En] [123 4-Way Flick] [，] [空白/一聲] [。] [ㄦ] [⌫] [↵/🔍])
        rows.add(
            buildList {
                add(
                    fn(
                        label = "中/En",
                        action = KeyAction.MODE_TOGGLE_ZH_EN,
                        w = 1.18f,
                        sub = if (simplifiedMode) "簡" else "繁",
                        longPressAction = KeyAction.TOGGLE_TRAD_SIMP,
                    )
                )
                add(fn("123", KeyAction.QUICK_FLICK_123, 1.12f))
                add(lit("，", "，", 0.88f, longPressAction = KeyAction.START_VOICE))
                add(
                    KeySpec(
                        label = "空白 / 一聲",
                        action = KeyAction.SPACE,
                        weight = if (showGlobeKey) 1.52f else 2.22f,
                        isFunctional = false,
                    )
                )
                add(lit("。", "。", 0.88f, longPressAction = KeyAction.TOGGLE_HANDWRITING))
                add(k("ㄦ", "-", '-', "-", w = 0.96f))
                add(fn("⌫", KeyAction.BACKSPACE, 1.30f))
                if (showGlobeKey) {
                    add(fn("", KeyAction.MODE_IME_SWITCH, 0.70f))
                }
                add(enterKey(enterLabel, enterSubLabel, 1.46f))
            }
        )
        return rows
    }

    private fun buildQwertyRows(
        shiftState: ShiftState,
        enterLabel: String,
        enterSubLabel: String,
        withNumberRow: Boolean,
        showGlobeKey: Boolean,
        isPasswordMode: Boolean = false,
        simplifiedMode: Boolean = false,
    ): List<List<KeySpec>> {
        val uppercase = (shiftState != ShiftState.OFF)
        val row1Flicks = if (withNumberRow) "%^~|[]<>{}" else "1234567890"
        val row2Flicks = "@#&*-+=()"
        val row3Flicks = "_\$\"':;/"

        fun qKey(ch: Char, flick: String = ""): KeySpec {
            val c = if (uppercase) ch.uppercaseChar() else ch
            return KeySpec(
                label = c.toString(),
                subLabel = flick,
                flickLiteral = flick,
                code = c.code,
                action = KeyAction.CHAR,
                weight = 1f,
            )
        }

        val shiftLabel = when (shiftState) {
            ShiftState.OFF -> "⇧"
            ShiftState.SINGLE -> "⬆"
            ShiftState.CAPS_LOCK -> "⇪"
        }
        val shiftSub = if (shiftState == ShiftState.CAPS_LOCK) "LOCK" else ""

        val rows = mutableListOf<List<KeySpec>>()
        if (withNumberRow) {
            rows.add(numberRow())
        }
        rows.add("qwertyuiop".mapIndexed { i, ch -> qKey(ch, row1Flicks[i].toString()) })
        rows.add("asdfghjkl".mapIndexed { i, ch -> qKey(ch, row2Flicks[i].toString()) })
        rows.add(
            buildList {
                add(
                    fn(
                        label = shiftLabel,
                        action = KeyAction.SHIFT,
                        w = 1.50f,
                        sub = shiftSub,
                        longPressAction = KeyAction.CAPS_LOCK_TOGGLE,
                    )
                )
                addAll("zxcvbnm".mapIndexed { i, ch -> qKey(ch, row3Flicks[i].toString()) })
                add(fn("⌫", KeyAction.BACKSPACE, 1.50f))
            }
        )
        rows.add(
            buildList {
                if (isPasswordMode) {
                    // Password Armor Mode: strictly lock out Zhuyin/QWERTY_EN switch and 4-Way Flick shortcuts!
                    add(fn("123", KeyAction.MODE_SYMBOLS, 1.20f))
                    add(lit("_", "_", 1.30f, sub = "-", flick = "-"))
                    add(lit(",", ",", 0.95f))
                } else {
                    add(
                        fn(
                            label = "En/中",
                            action = KeyAction.MODE_TOGGLE_ZH_EN,
                            w = 1.28f,
                            sub = if (simplifiedMode) "簡" else "繁",
                            longPressAction = KeyAction.TOGGLE_TRAD_SIMP,
                        )
                    )
                    add(fn("123", KeyAction.QUICK_FLICK_123, 1.22f))
                    add(lit(",", ",", 0.95f, longPressAction = KeyAction.START_VOICE))
                }
                add(
                    KeySpec(
                        label = if (isPasswordMode) "裝甲 Space" else "Space",
                        action = KeyAction.SPACE,
                        weight = if (showGlobeKey) 3.05f else 3.85f,
                    )
                )
                if (isPasswordMode) {
                    add(lit(".", ".", 0.95f))
                } else {
                    add(lit(".", ".", 0.95f, longPressAction = KeyAction.TOGGLE_HANDWRITING))
                }
                if (showGlobeKey) {
                    add(fn("", KeyAction.MODE_IME_SWITCH, 0.80f))
                }
                add(enterKey(enterLabel, enterSubLabel, 1.75f))
            }
        )
        return rows
    }

    /**
     * SwiftKey-style 4-row Calculator Numpad + Symbols layout:
     * Left (weight 4.50): High-frequency symbols
     * Right (weight 4.05): Elevated 3x4 Numpad (1-9, 0) with bold highlighted tiles
     * Far right (weight 1.25): ? / ! / Backspace / Enter
     */
    private fun buildSymbolsNumpadRows(enterLabel: String, enterSubLabel: String): List<List<KeySpec>> = listOf(
        listOf(
            lit("#", "#", 0.90f), lit("$", "$", 0.90f), lit("&", "&", 0.90f), lit("_", "_", 0.90f), lit("-", "-", 0.90f),
            lit("1", "1", 1.35f, numericHighlight = true),
            lit("2", "2", 1.35f, numericHighlight = true),
            lit("3", "3", 1.35f, numericHighlight = true),
            lit("?", "?", 1.25f, sub = "？", flick = "？"),
        ),
        listOf(
            lit("@", "@", 0.90f), lit("(", "(", 0.90f), lit(")", ")", 0.90f), lit("=", "=", 0.90f), lit("+", "+", 0.90f),
            lit("4", "4", 1.35f, numericHighlight = true),
            lit("5", "5", 1.35f, numericHighlight = true),
            lit("6", "6", 1.35f, numericHighlight = true),
            lit("!", "!", 1.25f, sub = "！", flick = "！"),
        ),
        listOf(
            fn("更多", KeyAction.MODE_SYMBOLS_MORE, 1.35f),
            lit(":", ":", 0.7875f), lit(";", ";", 0.7875f), lit("%", "%", 0.7875f), lit("/", "/", 0.7875f),
            lit("7", "7", 1.35f, numericHighlight = true),
            lit("8", "8", 1.35f, numericHighlight = true),
            lit("9", "9", 1.35f, numericHighlight = true),
            fn("⌫", KeyAction.BACKSPACE, 1.25f),
        ),
        listOf(
            fn("返回", KeyAction.MODE_RETURN_ALPHA, 1.35f),
            lit("。", "。", 0.7875f),
            KeySpec(label = "空白", action = KeyAction.SPACE, weight = 1.575f),
            lit("*", "*", 0.7875f),
            lit(",", ",", 1.35f, sub = "，", flick = "，"),
            lit("0", "0", 1.35f, numericHighlight = true),
            lit(".", ".", 1.35f),
            enterKey(enterLabel, enterSubLabel, 1.25f),
        ),
    )

    /** Page 2 Symbols: Taiwan Chinese brackets, punctuation, currency & math */
    private fun buildSymbolsMoreRows(enterLabel: String, enterSubLabel: String): List<List<KeySpec>> = listOf(
        listOf("「", "」", "『", "』", "《", "》", "【", "】", "（", "）").map { lit(it) },
        listOf("，", "。", "、", "？", "！", "：", "；", "～", "…", "—").map { lit(it) },
        listOf(
            fn("123", KeyAction.MODE_SYMBOLS, 1.35f),
            lit("\""), lit("'"), lit("["), lit("]"), lit("{"), lit("}"), lit("\\"), lit("|"),
            fn("⌫", KeyAction.BACKSPACE, 1.50f),
        ),
        listOf(
            fn("返回", KeyAction.MODE_RETURN_ALPHA, 1.45f),
            lit("€"), lit("¥"), lit("°"),
            KeySpec(label = "空白", action = KeyAction.SPACE, weight = 2.60f),
            lit("±"), lit("×"), lit("÷"),
            enterKey(enterLabel, enterSubLabel, 1.95f),
        ),
    )
}

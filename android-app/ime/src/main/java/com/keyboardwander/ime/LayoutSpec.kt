package com.keyboardwander.ime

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
    ZHUYIN_ETEN26,
    ZHUYIN_HSU26,
    ZHUYIN_3X4,
    STROKE_5,
    PINYIN_26,
    QWERTY_EN,
    QWERTY_PASSWORD,
    NUMPAD,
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
    GROUP_ZHUYIN,
    STROKE_INPUT,
    CLEAR_COMPOSING,
    CYCLE_ZH_MODE,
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
    TOGGLE_EMOJI,
    CYCLE_STYLE_PROFILE,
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
    val groupLabels: List<String> = emptyList(),
    val groupCodes: IntArray = IntArray(0),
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
        doublePinyinScheme: Int = 0, // 0 = Full Pinyin, 1..4 = Xiaohe/Ziranma/MSPY/Guobiao
        isPasswordMode: Boolean = false,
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
            KeyboardMode.ZHUYIN_ETEN26 -> buildZhuyin26Rows(
                isHsu = false,
                enterLabel = enterLabel,
                enterSubLabel = enterSubLabel,
                withNumberRow = numberRowZhuyin,
                showGlobeKey = showGlobeKey,
                simplifiedMode = simplifiedMode,
                showMixedEnHints = showMixedEnHints,
            )
            KeyboardMode.ZHUYIN_HSU26 -> buildZhuyin26Rows(
                isHsu = true,
                enterLabel = enterLabel,
                enterSubLabel = enterSubLabel,
                withNumberRow = numberRowZhuyin,
                showGlobeKey = showGlobeKey,
                simplifiedMode = simplifiedMode,
                showMixedEnHints = showMixedEnHints,
            )
            KeyboardMode.ZHUYIN_3X4 -> buildZhuyin3x4Rows(
                enterLabel,
                enterSubLabel,
                showGlobeKey,
                simplifiedMode,
            )
            KeyboardMode.STROKE_5 -> buildStrokeRows(
                enterLabel,
                enterSubLabel,
                showGlobeKey,
                simplifiedMode,
            )
            KeyboardMode.PINYIN_26 -> buildPinyin26Rows(
                enterLabel = enterLabel,
                enterSubLabel = enterSubLabel,
                withNumberRow = numberRowZhuyin,
                showGlobeKey = showGlobeKey,
                simplifiedMode = simplifiedMode,
                doublePinyinScheme = doublePinyinScheme,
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
            KeyboardMode.NUMPAD -> buildNumpadRows(enterLabel, enterSubLabel)
            KeyboardMode.SYMBOLS_123 -> buildSymbolsNumpadRows(enterLabel, enterSubLabel, isPasswordMode)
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
        // Row 5: Keyboard-Wander ergonomic bottom row ([中/En] [123 4-Way Flick] [，] [空白/一聲] [。] [ㄦ] [⌫] [↵/🔍])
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

    private fun groupKey(
        symbols: List<String>,
        daqianChars: String,
        w: Float = 1.38f,
    ): KeySpec = KeySpec(
        label = symbols.joinToString(""),
        action = KeyAction.GROUP_ZHUYIN,
        weight = w,
        groupLabels = symbols,
        groupCodes = IntArray(daqianChars.length) { daqianChars[it].code },
    )

    private fun strokeKey(
        label: String,
        digit: String,
        sub: String = "",
        w: Float = 1.38f,
    ): KeySpec = KeySpec(
        label = label,
        subLabel = sub,
        action = KeyAction.STROKE_INPUT,
        literal = digit,
        weight = w,
    )

    /**
     * One-handed 3x4 Zhuyin (T9) layout covering all 37 Bopomofo symbols + 4 tones in canonical
     * Taiwanese order; supports both 0.1s horizontal slide-pick ribbon and multi-tap cycling.
     */
    private fun buildZhuyin3x4Rows(
        enterLabel: String,
        enterSubLabel: String,
        showGlobeKey: Boolean,
        simplifiedMode: Boolean,
    ): List<List<KeySpec>> = listOf(
        listOf(
            lit("？", "？", 0.88f),
            groupKey(listOf("ㄅ", "ㄆ", "ㄇ", "ㄈ"), "1qaz"),
            groupKey(listOf("ㄉ", "ㄊ", "ㄋ", "ㄌ"), "2wsx"),
            groupKey(listOf("ㄍ", "ㄎ", "ㄏ"), "edc"),
            fn("⌫", KeyAction.BACKSPACE, 1.18f),
        ),
        listOf(
            lit("！", "！", 0.88f),
            groupKey(listOf("ㄐ", "ㄑ", "ㄒ"), "rfv"),
            groupKey(listOf("ㄓ", "ㄔ", "ㄕ", "ㄖ"), "5tgb"),
            groupKey(listOf("ㄗ", "ㄘ", "ㄙ"), "yhn"),
            fn("清空", KeyAction.CLEAR_COMPOSING, 1.18f),
        ),
        listOf(
            lit("…", "…", 0.88f),
            groupKey(listOf("ㄧ", "ㄨ", "ㄩ"), "ujm"),
            groupKey(listOf("ㄚ", "ㄛ", "ㄜ", "ㄝ"), "8ik,"),
            groupKey(listOf("ㄞ", "ㄟ", "ㄠ", "ㄡ"), "9ol."),
            lit("@", "@", 1.18f),
        ),
        listOf(
            lit("：", "：", 0.88f),
            groupKey(listOf("ㄢ", "ㄣ", "ㄤ", "ㄥ"), "0p;/"),
            groupKey(listOf("ˇ", "ˋ", "ˊ", "˙"), "3467"),
            k("ㄦ", "-", '-', "-", w = 1.38f),
            fn("中排", KeyAction.CYCLE_ZH_MODE, 1.18f),
        ),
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
                    weight = if (showGlobeKey) 1.72f else 2.42f,
                )
            )
            add(lit("。", "。", 0.88f, longPressAction = KeyAction.TOGGLE_HANDWRITING))
            if (showGlobeKey) {
                add(fn("", KeyAction.MODE_IME_SWITCH, 0.70f))
            }
            add(enterKey(enterLabel, enterSubLabel, 1.62f))
        },
    )

    /**
     * 5-Stroke Chinese Input layout (一 丨 丿 丶 ┐ + 通配 wildcard), backed by CC0-1.0 stroke table
     * ranked with Taiwan frequencies.
     */
    private fun buildStrokeRows(
        enterLabel: String,
        enterSubLabel: String,
        showGlobeKey: Boolean,
        simplifiedMode: Boolean,
    ): List<List<KeySpec>> = listOf(
        listOf(
            lit("？", "？", 0.90f),
            strokeKey("一", "1", "橫"),
            strokeKey("丨", "2", "豎"),
            strokeKey("丿", "3", "撇"),
            fn("⌫", KeyAction.BACKSPACE, 1.18f),
        ),
        listOf(
            lit("！", "！", 0.90f),
            strokeKey("丶", "4", "捺"),
            strokeKey("┐", "5", "折"),
            strokeKey("通配", "*", "萬用"),
            fn("清空", KeyAction.CLEAR_COMPOSING, 1.18f),
        ),
        listOf(
            lit("…", "…", 0.90f),
            fn("分詞", KeyAction.SPACE, 1.38f),
            lit("，", "，", 1.38f),
            lit("；", "；", 1.38f),
            lit("@", "@", 1.18f),
        ),
        buildList {
            add(
                fn(
                    label = "中/En",
                    action = KeyAction.MODE_TOGGLE_ZH_EN,
                    w = 1.16f,
                    sub = if (simplifiedMode) "簡" else "繁",
                    longPressAction = KeyAction.TOGGLE_TRAD_SIMP,
                )
            )
            add(fn("123", KeyAction.QUICK_FLICK_123, 1.10f))
            add(lit("：", "：", 0.82f, longPressAction = KeyAction.START_VOICE))
            add(
                KeySpec(
                    label = "筆畫 · 空白",
                    action = KeyAction.SPACE,
                    weight = if (showGlobeKey) 1.50f else 2.15f,
                )
            )
            add(lit("。", "。", 0.82f, longPressAction = KeyAction.TOGGLE_HANDWRITING))
            add(fn("中排", KeyAction.CYCLE_ZH_MODE, 0.95f))
            if (showGlobeKey) {
                add(fn("", KeyAction.MODE_IME_SWITCH, 0.65f))
            }
            add(enterKey(enterLabel, enterSubLabel, 1.45f))
        },
    )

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

    private fun buildZhuyin26Rows(
        isHsu: Boolean,
        enterLabel: String,
        enterSubLabel: String,
        withNumberRow: Boolean,
        showGlobeKey: Boolean,
        simplifiedMode: Boolean,
        showMixedEnHints: Boolean,
    ): List<List<KeySpec>> {
        // 100% WYSIWYG mappings matching third_party/McBopomofo/Source/Engine/Mandarin/Mandarin.cpp
        fun legendOf(ch: Char): Pair<String, String> = if (!isHsu) {
            // ETen26 (倚天 26 鍵)
            when (ch) {
                'q' -> "ㄗ" to "ㄟ"; 'w' -> "ㄘ" to "ㄝ"; 'e' -> "ㄧ" to ""; 'r' -> "ㄜ" to ""
                't' -> "ㄊ" to "ㄤ"; 'y' -> "ㄔ" to ""; 'u' -> "ㄩ" to ""; 'i' -> "ㄞ" to ""
                'o' -> "ㄛ" to ""; 'p' -> "ㄆ" to "ㄡ"
                'a' -> "ㄚ" to ""; 's' -> "ㄙ" to ""; 'd' -> "ㄉ" to "˙"; 'f' -> "ㄈ" to "ˊ"
                'g' -> "ㄓ" to "ㄐ"; 'h' -> "ㄏ" to "ㄦ"; 'j' -> "ㄖ" to "ˇ"; 'k' -> "ㄎ" to "ˋ"
                'l' -> "ㄌ" to "ㄥ"
                'z' -> "ㄠ" to ""; 'x' -> "ㄨ" to ""; 'c' -> "ㄕ" to "ㄒ"; 'v' -> "ㄍ" to "ㄑ"
                'b' -> "ㄅ" to ""; 'n' -> "ㄋ" to "ㄣ"; 'm' -> "ㄇ" to "ㄢ"
                else -> ch.toString() to ""
            }
        } else {
            // Hsu 26-key (許氏 26 鍵)
            when (ch) {
                'q' -> "q" to ""; 'w' -> "ㄠ" to ""; 'e' -> "ㄧ" to "ㄝ"; 'r' -> "ㄖ" to ""
                't' -> "ㄊ" to ""; 'y' -> "ㄚ" to ""; 'u' -> "ㄩ" to ""; 'i' -> "ㄞ" to ""
                'o' -> "ㄡ" to ""; 'p' -> "ㄆ" to ""
                'a' -> "ㄘ" to "ㄟ"; 's' -> "ㄙ" to "˙"; 'd' -> "ㄉ" to "ˊ"; 'f' -> "ㄈ" to "ˇ"
                'g' -> "ㄍ" to "ㄜ"; 'h' -> "ㄏ" to "ㄛ"; 'j' -> "ㄐㄓ" to "ˋ"; 'k' -> "ㄎ" to "ㄤ"
                'l' -> "ㄌㄥ" to "ㄦ"
                'z' -> "ㄗ" to ""; 'x' -> "ㄨ" to ""; 'c' -> "ㄒ" to "ㄕ"; 'v' -> "ㄑ" to "ㄔ"
                'b' -> "ㄅ" to ""; 'n' -> "ㄋ" to "ㄣ"; 'm' -> "ㄇ" to "ㄢ"
                else -> ch.toString() to ""
            }
        }

        val row1Flicks = if (withNumberRow) "%^~|[]<>{}" else "1234567890"
        fun z26Key(ch: Char, flick: String = ""): KeySpec {
            val (mainLbl, secLbl) = legendOf(ch)
            return KeySpec(
                label = mainLbl,
                subLabel = secLbl.ifEmpty { flick },
                bottomRightLabel = if (showMixedEnHints) ch.toString() else ch.uppercaseChar().toString(),
                flickLiteral = flick,
                code = ch.code,
                action = KeyAction.CHAR,
                weight = 1f,
            )
        }

        val rows = mutableListOf<List<KeySpec>>()
        if (withNumberRow) rows.add(numberRow())
        rows.add("qwertyuiop".mapIndexed { i, ch -> z26Key(ch, row1Flicks[i].toString()) })
        rows.add("asdfghjkl".map { ch -> z26Key(ch) })
        rows.add(
            buildList {
                add(fn("中排", KeyAction.CYCLE_ZH_MODE, 1.35f))
                addAll("zxcvbnm".map { ch -> z26Key(ch) })
                add(fn("⌫", KeyAction.BACKSPACE, 1.65f))
            }
        )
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
                add(lit("，", "，", 0.85f, longPressAction = KeyAction.START_VOICE))
                add(
                    KeySpec(
                        label = if (isHsu) "許氏 · 一聲" else "倚天 · 一聲",
                        action = KeyAction.SPACE,
                        weight = if (showGlobeKey) 2.50f else 3.25f,
                    )
                )
                add(lit("。", "。", 0.85f, longPressAction = KeyAction.TOGGLE_HANDWRITING))
                if (showGlobeKey) {
                    add(fn("", KeyAction.MODE_IME_SWITCH, 0.75f))
                }
                add(enterKey(enterLabel, enterSubLabel, 1.65f))
            }
        )
        return rows
    }

    private fun doublePinyinLegend(scheme: Int, ch: Char): String = when (scheme) {
        1 -> when (ch) { // 小鶴雙拼
            'q' -> "iu"; 'w' -> "ei"; 'r' -> "uan"; 't' -> "ue"; 'y' -> "un"
            'u' -> "sh"; 'i' -> "ch"; 'o' -> "uo"; 'p' -> "ie"
            's' -> "ong"; 'd' -> "ai"; 'f' -> "en"; 'g' -> "eng"; 'h' -> "ang"
            'j' -> "an"; 'k' -> "ing"; 'l' -> "iang"
            'z' -> "ou"; 'x' -> "ia"; 'c' -> "ao"; 'v' -> "zh/ui"; 'b' -> "in"
            'n' -> "iao"; 'm' -> "ian"; else -> ""
        }
        2 -> when (ch) { // 自然碼雙拼
            'q' -> "iu"; 'w' -> "ia"; 'r' -> "uan"; 't' -> "ue"; 'y' -> "ing"
            'u' -> "sh"; 'i' -> "ch"; 'o' -> "uo"; 'p' -> "un"
            's' -> "ong"; 'd' -> "iang"; 'f' -> "en"; 'g' -> "eng"; 'h' -> "ang"
            'j' -> "an"; 'k' -> "ao"; 'l' -> "ai"
            'z' -> "ei"; 'x' -> "ie"; 'c' -> "iao"; 'v' -> "zh/ui"; 'b' -> "ou"
            'n' -> "in"; 'm' -> "ian"; else -> ""
        }
        3 -> when (ch) { // 微軟雙拼
            'q' -> "iu"; 'w' -> "ia"; 'r' -> "uan"; 't' -> "ue"; 'y' -> "uai"
            'u' -> "sh"; 'i' -> "ch"; 'o' -> "uo"; 'p' -> "un"
            's' -> "ong"; 'd' -> "iang"; 'f' -> "en"; 'g' -> "eng"; 'h' -> "ang"
            'j' -> "an"; 'k' -> "ao"; 'l' -> "ai"; ';' -> "ing"
            'z' -> "ei"; 'x' -> "ie"; 'c' -> "iao"; 'v' -> "zh/ui"; 'b' -> "ou"
            'n' -> "in"; 'm' -> "ian"; else -> ""
        }
        4 -> when (ch) { // 國標 / 智能ABC
            'q' -> "ei"; 'w' -> "ian"; 'e' -> "ch"; 'r' -> "iu"; 't' -> "iang"; 'y' -> "ing"
            'o' -> "uo"; 'p' -> "uan"
            'a' -> "zh"; 's' -> "ong"; 'd' -> "ia"; 'f' -> "en"; 'g' -> "eng"; 'h' -> "ang"
            'j' -> "an"; 'k' -> "ao"; 'l' -> "ai"
            'z' -> "iao"; 'x' -> "ie"; 'c' -> "in"; 'v' -> "sh/ü"; 'b' -> "ou"
            'n' -> "un"; 'm' -> "ui"; else -> ""
        }
        else -> ""
    }

    private fun buildPinyin26Rows(
        enterLabel: String,
        enterSubLabel: String,
        withNumberRow: Boolean,
        showGlobeKey: Boolean,
        simplifiedMode: Boolean,
        doublePinyinScheme: Int,
    ): List<List<KeySpec>> {
        val row1Flicks = if (withNumberRow) "%^~|[]<>{}" else "1234567890"
        val row2Flicks = "@#&*-+=()"
        val row3Flicks = "_\$\"':;/"
        val isMspy = (doublePinyinScheme == 3)

        fun pyKey(ch: Char, flick: String): KeySpec = KeySpec(
            label = ch.toString(),
            subLabel = flick,
            bottomRightLabel = doublePinyinLegend(doublePinyinScheme, ch),
            flickLiteral = flick,
            code = ch.code,
            action = KeyAction.CHAR,
            weight = 1f,
        )

        val spaceLabel = when (doublePinyinScheme) {
            1 -> "小鶴雙拼"
            2 -> "自然碼雙拼"
            3 -> "微軟雙拼"
            4 -> "國標雙拼"
            else -> "漢語全拼"
        }

        val rows = mutableListOf<List<KeySpec>>()
        if (withNumberRow) rows.add(numberRow())
        rows.add("qwertyuiop".mapIndexed { i, ch -> pyKey(ch, row1Flicks[i].toString()) })
        rows.add(
            buildList {
                addAll("asdfghjkl".mapIndexed { i, ch -> pyKey(ch, row2Flicks[i].toString()) })
                if (isMspy) {
                    add(pyKey(';', "；"))
                }
            }
        )
        rows.add(
            buildList {
                add(
                    KeySpec(
                        label = "'",
                        subLabel = "分詞",
                        flickLiteral = "'",
                        code = '\''.code,
                        action = KeyAction.CHAR,
                        weight = 1.40f,
                        isFunctional = true,
                    )
                )
                addAll("zxcvbnm".mapIndexed { i, ch -> pyKey(ch, row3Flicks[i].toString()) })
                add(fn("⌫", KeyAction.BACKSPACE, 1.60f))
            }
        )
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
                add(fn("123", KeyAction.QUICK_FLICK_123, 1.10f))
                add(lit("，", "，", 0.84f, longPressAction = KeyAction.START_VOICE))
                add(
                    KeySpec(
                        label = spaceLabel,
                        action = KeyAction.SPACE,
                        weight = if (showGlobeKey) 2.35f else 3.00f,
                    )
                )
                add(lit("。", "。", 0.84f, longPressAction = KeyAction.TOGGLE_HANDWRITING))
                add(fn("中排", KeyAction.CYCLE_ZH_MODE, 0.92f))
                if (showGlobeKey) {
                    add(fn("", KeyAction.MODE_IME_SWITCH, 0.65f))
                }
                add(enterKey(enterLabel, enterSubLabel, 1.50f))
            }
        )
        return rows
    }

    /**
     * SwiftKey-style dedicated 4x5 Numpad for numeric / decimal / amount / phone / datetime / numeric-PIN fields:
     * Aligned columns [1.4f, 2.4f, 2.4f, 2.4f, 1.4f] = 10.0f total width.
     */
    private fun buildNumpadRows(enterLabel: String, enterSubLabel: String): List<List<KeySpec>> = listOf(
        listOf(
            lit("-", "-", 1.4f),
            lit("1", "1", 2.4f, numericHighlight = true),
            lit("2", "2", 2.4f, numericHighlight = true),
            lit("3", "3", 2.4f, numericHighlight = true),
            lit("+", "+", 1.4f, sub = "*", flick = "*"),
        ),
        listOf(
            lit("/", "/", 1.4f, sub = ":", flick = ":"),
            lit("4", "4", 2.4f, numericHighlight = true),
            lit("5", "5", 2.4f, numericHighlight = true),
            lit("6", "6", 2.4f, numericHighlight = true),
            KeySpec(label = "空白", action = KeyAction.SPACE, weight = 1.4f),
        ),
        listOf(
            fn("符號", KeyAction.MODE_SYMBOLS, 1.4f),
            lit("7", "7", 2.4f, numericHighlight = true),
            lit("8", "8", 2.4f, numericHighlight = true),
            lit("9", "9", 2.4f, numericHighlight = true),
            fn("⌫", KeyAction.BACKSPACE, 1.4f),
        ),
        listOf(
            fn("返回", KeyAction.MODE_RETURN_ALPHA, 1.4f),
            lit(",", ",", 2.4f, sub = "#", flick = "#"),
            lit("0", "0", 2.4f, numericHighlight = true),
            lit(".", ".", 2.4f),
            enterKey(enterLabel, enterSubLabel, 1.4f),
        ),
    )

    /**
     * SwiftKey-style 4-row Calculator Numpad + Symbols layout:
     * Left (weight 4.50): High-frequency symbols
     * Right (weight 4.05): Elevated 3x4 Numpad (1-9, 0) with bold highlighted tiles
     * Far right (weight 1.25): ? / ! / Backspace / Enter
     */
    private fun buildSymbolsNumpadRows(
        enterLabel: String,
        enterSubLabel: String,
        isPasswordMode: Boolean = false,
    ): List<List<KeySpec>> = listOf(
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
            if (isPasswordMode) lit("#", "#", 0.90f) else fn("表情", KeyAction.TOGGLE_EMOJI, 0.90f),
            KeySpec(label = "空白", action = KeyAction.SPACE, weight = 1.4625f),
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

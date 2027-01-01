package com.keyboardwander.ime

import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ExtLanguageCatalog
import com.keyboardwander.ipc.KeyboardWanderPrefs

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
    EXT_LANG,
}

/**
 * Exhaustive per-mode behavioral traits table preserving exact v1.5.77 semantics.
 * Note: [isZhuyinTyping] includes [KeyboardMode.ZHUYIN_3X4] whereas [supportsZhuyinGlide]
 * intentionally excludes it; do not merge these two predicates.
 */
data class KeyboardModeTraits(
    val remembersAsAlpha: Boolean,
    val isChineseIme: Boolean,
    val isZhuyinTyping: Boolean,
    val supportsZhuyinGlide: Boolean,
    val togglesToEnglish: Boolean,
    val nonChineseForPrediction: Boolean,
    val allowsAutoLearn: Boolean,
    val hasCharAndSpaceRows: Boolean,
)

val KeyboardMode.traits: KeyboardModeTraits
    get() = when (this) {
        KeyboardMode.DAQIAN_41,
        KeyboardMode.ZHUYIN_ETEN26,
        KeyboardMode.ZHUYIN_HSU26,
        -> KeyboardModeTraits(
            remembersAsAlpha = true,
            isChineseIme = true,
            isZhuyinTyping = true,
            supportsZhuyinGlide = true,
            togglesToEnglish = true,
            nonChineseForPrediction = false,
            allowsAutoLearn = true,
            hasCharAndSpaceRows = true,
        )
        KeyboardMode.ZHUYIN_3X4 -> KeyboardModeTraits(
            remembersAsAlpha = true,
            isChineseIme = true,
            isZhuyinTyping = true,
            supportsZhuyinGlide = false,
            togglesToEnglish = true,
            nonChineseForPrediction = false,
            allowsAutoLearn = true,
            hasCharAndSpaceRows = false,
        )
        KeyboardMode.STROKE_5 -> KeyboardModeTraits(
            remembersAsAlpha = true,
            isChineseIme = true,
            isZhuyinTyping = false,
            supportsZhuyinGlide = false,
            togglesToEnglish = true,
            nonChineseForPrediction = false,
            allowsAutoLearn = true,
            hasCharAndSpaceRows = false,
        )
        KeyboardMode.PINYIN_26 -> KeyboardModeTraits(
            remembersAsAlpha = true,
            isChineseIme = true,
            isZhuyinTyping = false,
            supportsZhuyinGlide = false,
            togglesToEnglish = true,
            nonChineseForPrediction = false,
            allowsAutoLearn = true,
            hasCharAndSpaceRows = true,
        )
        KeyboardMode.QWERTY_EN -> KeyboardModeTraits(
            remembersAsAlpha = true,
            isChineseIme = false,
            isZhuyinTyping = false,
            supportsZhuyinGlide = false,
            togglesToEnglish = false,
            nonChineseForPrediction = true,
            allowsAutoLearn = false,
            hasCharAndSpaceRows = true,
        )
        KeyboardMode.QWERTY_PASSWORD -> KeyboardModeTraits(
            remembersAsAlpha = true,
            isChineseIme = false,
            isZhuyinTyping = false,
            supportsZhuyinGlide = false,
            togglesToEnglish = false,
            nonChineseForPrediction = true,
            allowsAutoLearn = false,
            hasCharAndSpaceRows = true,
        )
        KeyboardMode.NUMPAD -> KeyboardModeTraits(
            remembersAsAlpha = false,
            isChineseIme = false,
            isZhuyinTyping = false,
            supportsZhuyinGlide = false,
            togglesToEnglish = false,
            nonChineseForPrediction = true,
            allowsAutoLearn = false,
            hasCharAndSpaceRows = false,
        )
        KeyboardMode.SYMBOLS_123,
        KeyboardMode.SYMBOLS_MORE,
        -> KeyboardModeTraits(
            remembersAsAlpha = false,
            isChineseIme = false,
            isZhuyinTyping = false,
            supportsZhuyinGlide = false,
            togglesToEnglish = false,
            nonChineseForPrediction = false,
            allowsAutoLearn = true,
            hasCharAndSpaceRows = false,
        )
        KeyboardMode.EXT_LANG -> KeyboardModeTraits(
            remembersAsAlpha = true,
            isChineseIme = false,
            isZhuyinTyping = false,
            supportsZhuyinGlide = false,
            togglesToEnglish = false,
            nonChineseForPrediction = true,
            allowsAutoLearn = false,
            hasCharAndSpaceRows = true,
        )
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
    TOGGLE_ONE_HANDED,
    TOGGLE_FLOATING_MODE,
    OPEN_LANG_PICKER,
}

data class KeySpec(
    val label: String,
    val subLabel: String = "",
    val bottomRightLabel: String = "",
    val flickLiteral: String = "",
    val flickUpLiteral: String = "",
    val flickLeftLiteral: String = "",
    val flickRightLiteral: String = "",
    val longPressFallback: String = "",
    val subLabelMuted: Boolean = false,
    val bottomRightPrimary: Boolean = false,
    val code: Int = 0,
    val action: KeyAction = KeyAction.CHAR,
    val longPressAction: KeyAction? = null,
    val flickDownAction: KeyAction? = null,
    val alwaysAllowFastFlickDown: Boolean = false,
    val longPressOptions: List<String> = emptyList(),
    val longPressGridCols: Int = 0,
    val longPressDefaultIndex: Int = 0,
    val weight: Float = 1.0f,
    val literal: String = "",
    val isFunctional: Boolean = false,
    val isNumericHighlight: Boolean = false,
    val groupLabels: List<String> = emptyList(),
    val groupCodes: IntArray = IntArray(0),
)

object LayoutSpec {
    private fun zhScriptBadge(simplifiedMode: Boolean): String {
        val id = if (simplifiedMode) ExtLanguageCatalog.BUILTIN_ZH_CN else ExtLanguageCatalog.BUILTIN_ZH_TW
        val fallback = if (simplifiedMode) "簡中" else "繁中"
        return ExtLanguageCatalog.localizedQuickCapsuleLabel(id) ?: fallback
    }

    private fun enShortBadge(): String =
        ExtLanguageCatalog.localizedQuickCapsuleLabel(ExtLanguageCatalog.BUILTIN_EN) ?: "En"

    fun resolveLangToggleLabel(
        mode: KeyboardMode,
        simplifiedMode: Boolean,
        activeExtLangId: String,
        enabledExtLangIds: List<String>,
    ): Pair<String, String> {
        val scriptBadge = zhScriptBadge(simplifiedMode)
        val enBadge = enShortBadge()
        if (enabledExtLangIds.isEmpty()) {
            val baseLabel = if (mode == KeyboardMode.QWERTY_EN) "$enBadge/$scriptBadge" else "$scriptBadge/$enBadge"
            return baseLabel to scriptBadge
        }
        val badges = ArrayList<String>(2 + enabledExtLangIds.size)
        badges.add(scriptBadge)
        badges.add(enBadge)
        for (id in enabledExtLangIds) {
            badges.add(
                ExtLanguageCatalog.localizedQuickCapsuleLabel(id)
                    ?: ExtLanguageCatalog.entryOf(id)?.keyBadge
                    ?: id.take(2),
            )
        }
        val curIdx = when {
            mode == KeyboardMode.EXT_LANG -> {
                val extIdx = enabledExtLangIds.indexOf(activeExtLangId)
                if (extIdx >= 0) 2 + extIdx else 0
            }
            mode == KeyboardMode.QWERTY_EN -> 1
            else -> 0
        }
        val nextIdx = (curIdx + 1) % badges.size
        return "${badges[curIdx]}/${badges[nextIdx]}" to ""
    }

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
        commaFlickDownVoice: Boolean = true,
        hideZhuyinPeriodKey: Boolean = true,
        zhuyinFlickMode: Int = KeyboardWanderPrefs.FLICK_MODE_OFF,
        englishFlickMode: Int = KeyboardWanderPrefs.DEFAULT_ENGLISH_FLICK_MODE,
        hasExtLangs: Boolean = false,
        langToggleLabelOverride: String? = null,
        langToggleSubOverride: String? = null,
    ): List<List<KeySpec>> {
        return when (mode) {
            KeyboardMode.DAQIAN_41 -> buildDaqianRows(
                enterLabel,
                enterSubLabel,
                showGlobeKey,
                numberRowZhuyin,
                showMixedEnHints,
                simplifiedMode,
                commaFlickDownVoice,
                hideZhuyinPeriodKey,
                zhuyinFlickMode,
                hasExtLangs,
                langToggleLabelOverride,
                langToggleSubOverride,
            )
            KeyboardMode.ZHUYIN_ETEN26 -> buildZhuyin26Rows(
                isHsu = false,
                enterLabel = enterLabel,
                enterSubLabel = enterSubLabel,
                withNumberRow = numberRowZhuyin,
                showGlobeKey = showGlobeKey,
                simplifiedMode = simplifiedMode,
                showMixedEnHints = showMixedEnHints,
                commaFlickDownVoice = commaFlickDownVoice,
                hideZhuyinPeriodKey = hideZhuyinPeriodKey,
                zhuyinFlickMode = zhuyinFlickMode,
                hasExtLangs = hasExtLangs,
                langToggleLabelOverride = langToggleLabelOverride,
                langToggleSubOverride = langToggleSubOverride,
            )
            KeyboardMode.ZHUYIN_HSU26 -> buildZhuyin26Rows(
                isHsu = true,
                enterLabel = enterLabel,
                enterSubLabel = enterSubLabel,
                withNumberRow = numberRowZhuyin,
                showGlobeKey = showGlobeKey,
                simplifiedMode = simplifiedMode,
                showMixedEnHints = showMixedEnHints,
                commaFlickDownVoice = commaFlickDownVoice,
                hideZhuyinPeriodKey = hideZhuyinPeriodKey,
                zhuyinFlickMode = zhuyinFlickMode,
                hasExtLangs = hasExtLangs,
                langToggleLabelOverride = langToggleLabelOverride,
                langToggleSubOverride = langToggleSubOverride,
            )
            KeyboardMode.ZHUYIN_3X4 -> buildZhuyin3x4Rows(
                enterLabel,
                enterSubLabel,
                showGlobeKey,
                simplifiedMode,
                commaFlickDownVoice,
                hideZhuyinPeriodKey,
                hasExtLangs,
                langToggleLabelOverride,
                langToggleSubOverride,
            )
            KeyboardMode.STROKE_5 -> buildStrokeRows(
                enterLabel,
                enterSubLabel,
                showGlobeKey,
                simplifiedMode,
                commaFlickDownVoice,
                hasExtLangs,
                langToggleLabelOverride,
                langToggleSubOverride,
            )
            KeyboardMode.PINYIN_26 -> buildPinyin26Rows(
                enterLabel = enterLabel,
                enterSubLabel = enterSubLabel,
                withNumberRow = numberRowZhuyin,
                showGlobeKey = showGlobeKey,
                simplifiedMode = simplifiedMode,
                doublePinyinScheme = doublePinyinScheme,
                commaFlickDownVoice = commaFlickDownVoice,
                hasExtLangs = hasExtLangs,
                langToggleLabelOverride = langToggleLabelOverride,
                langToggleSubOverride = langToggleSubOverride,
            )
            KeyboardMode.QWERTY_EN,
            KeyboardMode.EXT_LANG,
            -> buildQwertyRows(
                shiftState,
                enterLabel,
                enterSubLabel,
                numberRowEnglish,
                showGlobeKey,
                isPasswordMode = false,
                simplifiedMode = simplifiedMode,
                commaFlickDownVoice = commaFlickDownVoice,
                englishFlickMode = englishFlickMode,
                hasExtLangs = hasExtLangs,
                langToggleLabelOverride = langToggleLabelOverride,
                langToggleSubOverride = langToggleSubOverride,
            )
            KeyboardMode.QWERTY_PASSWORD -> buildQwertyRows(
                shiftState,
                enterLabel,
                enterSubLabel,
                withNumberRow = true,
                showGlobeKey = showGlobeKey,
                isPasswordMode = true,
                simplifiedMode = simplifiedMode,
                commaFlickDownVoice = false,
                englishFlickMode = englishFlickMode,
                hasExtLangs = false,
            )
            KeyboardMode.NUMPAD -> buildNumpadRows(enterLabel, enterSubLabel)
            KeyboardMode.SYMBOLS_123 -> buildSymbolsNumpadRows(enterLabel, enterSubLabel, isPasswordMode)
            KeyboardMode.SYMBOLS_MORE -> buildSymbolsMoreRows(enterLabel, enterSubLabel, isPasswordMode)
        }
    }

    private fun langToggleLongPress(hasExtLangs: Boolean): KeyAction =
        if (hasExtLangs) KeyAction.OPEN_LANG_PICKER else KeyAction.TOGGLE_TRAD_SIMP

    private fun k(
        label: String,
        sub: String,
        code: Char,
        flick: String = sub,
        flickUp: String = sub,
        longPressFallback: String = "",
        subLabelMuted: Boolean = false,
        bottomRightPrimary: Boolean = false,
        w: Float = 1f,
        enHint: String = "",
        longPressOptions: List<String> = emptyList(),
    ) = KeySpec(
        label = label,
        subLabel = sub,
        bottomRightLabel = enHint,
        flickLiteral = flick,
        flickUpLiteral = flickUp,
        longPressFallback = longPressFallback,
        subLabelMuted = subLabelMuted,
        bottomRightPrimary = bottomRightPrimary,
        code = code.code,
        action = KeyAction.CHAR,
        longPressOptions = longPressOptions,
        weight = w,
    )

    private fun commaKeyZh(
        w: Float,
        commaFlickDownVoice: Boolean,
        label: String = "，",
        flickDownPeriod: Boolean = false,
    ): KeySpec = KeySpec(
        label = label,
        bottomRightLabel = if (flickDownPeriod) "。" else "",
        bottomRightPrimary = flickDownPeriod,
        flickLiteral = if (flickDownPeriod) "。" else "",
        alwaysAllowFastFlickDown = flickDownPeriod,
        literal = label,
        action = KeyAction.LITERAL_TEXT,
        flickDownAction = if (!flickDownPeriod && commaFlickDownVoice) KeyAction.START_VOICE else null,
        longPressOptions = KeyLongPressCatalog.COMMA_PUNCT_ZH,
        longPressGridCols = KeyLongPressCatalog.COMMA_GRID_COLS,
        longPressDefaultIndex = KeyLongPressCatalog.COMMA_PUNCT_ZH_DEFAULT_INDEX,
        weight = w,
    )

    private fun commaKeyEn(
        w: Float,
        commaFlickDownVoice: Boolean,
    ): KeySpec = KeySpec(
        label = ",",
        literal = ",",
        action = KeyAction.LITERAL_TEXT,
        flickDownAction = if (commaFlickDownVoice) KeyAction.START_VOICE else null,
        longPressOptions = KeyLongPressCatalog.COMMA_PUNCT_EN,
        longPressGridCols = KeyLongPressCatalog.COMMA_GRID_COLS,
        longPressDefaultIndex = KeyLongPressCatalog.COMMA_PUNCT_EN_DEFAULT_INDEX,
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
        flickUp: String = if (sub.isNotEmpty()) flick else "",
        longPressAction: KeyAction? = null,
        longPressOptions: List<String> = emptyList(),
        numericHighlight: Boolean = false,
    ) = KeySpec(
        label = label,
        subLabel = sub,
        flickLiteral = flick,
        flickUpLiteral = flickUp,
        action = KeyAction.LITERAL_TEXT,
        longPressAction = longPressAction,
        longPressOptions = longPressOptions,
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

    private fun numberRow(isPasswordMode: Boolean = false): List<KeySpec> =
        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0").map { digit ->
            lit(
                label = digit,
                longPressOptions = if (isPasswordMode) emptyList() else KeyLongPressCatalog.digitOptions(digit),
            )
        }

    /**
     * Resolves (flickUp, flickDown) under the unified WYSIWYG corner rule:
     *  - Top-right corner legend -> ALWAYS triggered by swipe UP.
     *  - Bottom-right corner legend -> ALWAYS triggered by swipe DOWN.
     *  - Single top-right symbol (no bottom-right legend) -> swipe UP ALWAYS triggers it,
     *    and swipe DOWN also permissively triggers the same symbol for backward compatibility.
     */
    private fun resolveDualFlickPair(
        flickMode: Int,
        sym: String,
        alt: String,
    ): Pair<String, String> = when (flickMode) {
        KeyboardWanderPrefs.FLICK_MODE_UP_ALT_DOWN_SYM ->
            if (alt.isNotEmpty()) alt to sym else sym to sym
        KeyboardWanderPrefs.FLICK_MODE_UP_SYM_DOWN_ALT ->
            if (alt.isNotEmpty()) sym to alt else sym to sym
        else -> sym to sym
    }

    private fun buildDaqianRows(
        enterLabel: String,
        enterSubLabel: String,
        showGlobeKey: Boolean,
        withNumberRow: Boolean,
        showMixedEnHints: Boolean,
        simplifiedMode: Boolean,
        commaFlickDownVoice: Boolean,
        hideZhuyinPeriodKey: Boolean,
        zhuyinFlickMode: Int,
        hasExtLangs: Boolean = false,
        langToggleLabelOverride: String? = null,
        langToggleSubOverride: String? = null,
    ): List<List<KeySpec>> {
        fun dk(
            label: String,
            sym: String,
            code: Char,
            enLetter: String = "",
            w: Float = 1f,
        ): KeySpec {
            val lpOpts = KeyLongPressCatalog.daqianOptions(code, sym)
            val (flickUp, flickDown) = resolveDualFlickPair(zhuyinFlickMode, sym, enLetter)
            val hasDualAlt = enLetter.isNotEmpty()
            val isUpAltDownSym = zhuyinFlickMode == KeyboardWanderPrefs.FLICK_MODE_UP_ALT_DOWN_SYM && hasDualAlt
            val topSub = if (isUpAltDownSym) enLetter else sym
            val bottomHint = when {
                isUpAltDownSym -> sym
                zhuyinFlickMode == KeyboardWanderPrefs.FLICK_MODE_UP_SYM_DOWN_ALT && hasDualAlt -> enLetter
                zhuyinFlickMode == KeyboardWanderPrefs.FLICK_MODE_OFF && showMixedEnHints -> enLetter
                else -> ""
            }
            return k(
                label = label,
                sub = topSub,
                code = code,
                flick = flickDown,
                flickUp = flickUp,
                longPressFallback = sym,
                subLabelMuted = isUpAltDownSym,
                bottomRightPrimary = isUpAltDownSym && sym.isNotEmpty(),
                w = w,
                enHint = bottomHint,
                longPressOptions = lpOpts,
            )
        }
        val rows = mutableListOf<List<KeySpec>>()
        if (withNumberRow) {
            rows.add(numberRow())
        }
        // Row 1: 10 equal columns (ㄅㄉˇˋㄓˊ˙ㄚㄞㄢ) — aligned 4x10 ChaoZhuyin/SwiftKey grid!
        rows.add(
            listOf(
                dk("ㄅ", if (withNumberRow) "" else "1", '1'),
                dk("ㄉ", if (withNumberRow) "" else "2", '2'),
                dk("ˇ", if (withNumberRow) "" else "3", '3'),
                dk("ˋ", if (withNumberRow) "" else "4", '4'),
                dk("ㄓ", if (withNumberRow) "" else "5", '5'),
                dk("ˊ", if (withNumberRow) "" else "6", '6'),
                dk("˙", if (withNumberRow) "" else "7", '7'),
                dk("ㄚ", if (withNumberRow) "" else "8", '8'),
                dk("ㄞ", if (withNumberRow) "" else "9", '9'),
                dk("ㄢ", if (withNumberRow) "" else "0", '0'),
            )
        )
        // Row 2: 10 equal columns — WYSIWYG top-right / bottom-right flick legends + multi-option long-press capsule
        rows.add(
            listOf(
                dk("ㄆ", "@", 'q', "q"), dk("ㄊ", "#", 'w', "w"), dk("ㄍ", "$", 'e', "e"),
                dk("ㄐ", "%", 'r', "r"), dk("ㄔ", "&", 't', "t"), dk("ㄗ", "*", 'y', "y"),
                dk("ㄧ", "(", 'u', "u"), dk("ㄛ", ")", 'i', "i"), dk("ㄟ", "「", 'o', "o"),
                dk("ㄣ", "」", 'p', "p"),
            )
        )
        // Row 3: 10 equal columns
        rows.add(
            listOf(
                dk("ㄇ", "！", 'a', "a"), dk("ㄋ", "？", 's', "s"), dk("ㄎ", "：", 'd', "d"),
                dk("ㄑ", "；", 'f', "f"), dk("ㄕ", "、", 'g', "g"), dk("ㄘ", "～", 'h', "h"),
                dk("ㄨ", "/", 'j', "j"), dk("ㄜ", "+", 'k', "k"), dk("ㄠ", "=", 'l', "l"),
                dk("ㄤ", "_", ';'),
            )
        )
        // Row 4: 10 equal columns (ㄈㄌㄏㄒㄖㄙㄩㄝㄡㄥ) — aligned cleanly with Rows 1-3!
        rows.add(
            listOf(
                dk("ㄈ", "\"", 'z', "z"), dk("ㄌ", "'", 'x', "x"), dk("ㄏ", "[", 'c', "c"),
                dk("ㄒ", "]", 'v', "v"), dk("ㄖ", "<", 'b', "b"), dk("ㄙ", ">", 'n', "n"),
                dk("ㄩ", ":", 'm', "m"), dk("ㄝ", "，", ','), dk("ㄡ", "。", '.'),
                dk("ㄥ", "？", '/'),
            )
        )
        // Row 5: Keyboard-Wander ergonomic bottom row ([中/En] [123 8-Way Flick] [，] [空白/一聲] [。] [ㄦ] [⌫] [↵/🔍])
        rows.add(
            buildList {
                add(
                    fn(
                        label = langToggleLabelOverride ?: "${zhScriptBadge(simplifiedMode)}/${enShortBadge()}",
                        action = KeyAction.MODE_TOGGLE_ZH_EN,
                        w = 1.18f,
                        sub = langToggleSubOverride ?: zhScriptBadge(simplifiedMode),
                        longPressAction = langToggleLongPress(hasExtLangs),
                    )
                )
                add(fn("123", KeyAction.QUICK_FLICK_123, 1.12f))
                add(commaKeyZh(0.88f, commaFlickDownVoice, flickDownPeriod = hideZhuyinPeriodKey))
                add(
                    KeySpec(
                        label = AppI18n.t("kb.key.space_tone1", "空白 / 一聲"),
                        action = KeyAction.SPACE,
                        weight = if (hideZhuyinPeriodKey) {
                            if (showGlobeKey) 2.56f else 3.26f
                        } else {
                            if (showGlobeKey) 1.52f else 2.22f
                        },
                        isFunctional = false,
                    )
                )
                if (!hideZhuyinPeriodKey) {
                    add(lit("。", "。", 0.88f, longPressAction = KeyAction.TOGGLE_HANDWRITING))
                }
                add(dk("ㄦ", "-", '-', w = if (hideZhuyinPeriodKey) 0.92f else 0.96f))
                add(fn("⌫", KeyAction.BACKSPACE, if (hideZhuyinPeriodKey) 1.24f else 1.30f))
                if (showGlobeKey) {
                    add(fn("", KeyAction.MODE_IME_SWITCH, 0.70f))
                }
                add(enterKey(enterLabel, enterSubLabel, if (hideZhuyinPeriodKey) 1.40f else 1.46f))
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
        commaFlickDownVoice: Boolean,
        hideZhuyinPeriodKey: Boolean,
        hasExtLangs: Boolean = false,
        langToggleLabelOverride: String? = null,
        langToggleSubOverride: String? = null,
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
            fn(AppI18n.t("kb.key.clear", "清空"), KeyAction.CLEAR_COMPOSING, 1.18f),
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
            fn(AppI18n.t("kb.key.zh_layout", "中排"), KeyAction.CYCLE_ZH_MODE, 1.18f),
        ),
        buildList {
            add(
                fn(
                    label = langToggleLabelOverride ?: "${zhScriptBadge(simplifiedMode)}/${enShortBadge()}",
                    action = KeyAction.MODE_TOGGLE_ZH_EN,
                    w = 1.18f,
                    sub = langToggleSubOverride ?: zhScriptBadge(simplifiedMode),
                    longPressAction = langToggleLongPress(hasExtLangs),
                )
            )
            add(fn("123", KeyAction.QUICK_FLICK_123, 1.12f))
            add(commaKeyZh(0.88f, commaFlickDownVoice, flickDownPeriod = hideZhuyinPeriodKey))
            add(
                KeySpec(
                    label = AppI18n.t("kb.key.space_tone1", "空白 / 一聲"),
                    action = KeyAction.SPACE,
                    weight = if (hideZhuyinPeriodKey) {
                        if (showGlobeKey) 2.60f else 3.30f
                    } else {
                        if (showGlobeKey) 1.72f else 2.42f
                    },
                )
            )
            if (!hideZhuyinPeriodKey) {
                add(lit("。", "。", 0.88f, longPressAction = KeyAction.TOGGLE_HANDWRITING))
            }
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
        commaFlickDownVoice: Boolean,
        hasExtLangs: Boolean = false,
        langToggleLabelOverride: String? = null,
        langToggleSubOverride: String? = null,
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
            fn(AppI18n.t("kb.key.clear", "清空"), KeyAction.CLEAR_COMPOSING, 1.18f),
        ),
        listOf(
            lit("…", "…", 0.90f),
            fn(AppI18n.t("kb.key.segment", "分詞"), KeyAction.SPACE, 1.38f),
            lit("，", "，", 1.38f),
            lit("；", "；", 1.38f),
            lit("@", "@", 1.18f),
        ),
        buildList {
            add(
                fn(
                    label = langToggleLabelOverride ?: "${zhScriptBadge(simplifiedMode)}/${enShortBadge()}",
                    action = KeyAction.MODE_TOGGLE_ZH_EN,
                    w = 1.16f,
                    sub = langToggleSubOverride ?: zhScriptBadge(simplifiedMode),
                    longPressAction = langToggleLongPress(hasExtLangs),
                )
            )
            add(fn("123", KeyAction.QUICK_FLICK_123, 1.10f))
            add(commaKeyZh(0.82f, commaFlickDownVoice, label = "："))
            add(
                KeySpec(
                    label = AppI18n.t("kb.key.space_stroke", "筆畫 · 空白"),
                    action = KeyAction.SPACE,
                    weight = if (showGlobeKey) 1.50f else 2.15f,
                )
            )
            add(lit("。", "。", 0.82f, longPressAction = KeyAction.TOGGLE_HANDWRITING))
            add(fn(AppI18n.t("kb.key.zh_layout", "中排"), KeyAction.CYCLE_ZH_MODE, 0.95f))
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
        commaFlickDownVoice: Boolean = true,
        englishFlickMode: Int = KeyboardWanderPrefs.DEFAULT_ENGLISH_FLICK_MODE,
        hasExtLangs: Boolean = false,
        langToggleLabelOverride: String? = null,
        langToggleSubOverride: String? = null,
    ): List<List<KeySpec>> {
        val uppercase = (shiftState != ShiftState.OFF)
        val row1Flicks = if (withNumberRow) "%^~|[]<>{}" else "1234567890"
        val row2Flicks = "@#&*-+=()"
        val row3Flicks = "_\$\"':;/"

        fun qKey(ch: Char, sym: String = ""): KeySpec {
            val c = if (uppercase) ch.uppercaseChar() else ch
            val altCase = (if (uppercase) ch.lowercaseChar() else ch.uppercaseChar()).toString()
            val lpOpts = if (isPasswordMode) emptyList() else KeyLongPressCatalog.qwertyOptions(ch, sym)
            val (flickUp, flickDown) = resolveDualFlickPair(englishFlickMode, sym, altCase)
            val isUpCaseDownSym = englishFlickMode == KeyboardWanderPrefs.FLICK_MODE_UP_ALT_DOWN_SYM
            val isUpSymDownCase = englishFlickMode == KeyboardWanderPrefs.FLICK_MODE_UP_SYM_DOWN_ALT
            val topSub = if (isUpCaseDownSym) altCase else sym
            val bottomSub = when {
                isUpCaseDownSym -> sym
                isUpSymDownCase -> altCase
                else -> ""
            }
            return KeySpec(
                label = c.toString(),
                subLabel = topSub,
                bottomRightLabel = bottomSub,
                flickLiteral = flickDown,
                flickUpLiteral = flickUp,
                longPressFallback = sym,
                subLabelMuted = isUpCaseDownSym,
                bottomRightPrimary = isUpCaseDownSym && sym.isNotEmpty(),
                code = c.code,
                action = KeyAction.CHAR,
                longPressOptions = lpOpts,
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
            rows.add(numberRow(isPasswordMode))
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
                    // Password Armor Mode: strictly lock out Zhuyin/QWERTY_EN switch and 8-Way Flick shortcuts!
                    add(fn("123", KeyAction.MODE_SYMBOLS, 1.20f))
                    add(lit("_", "_", 1.30f, sub = "-", flick = "-"))
                    add(lit(",", ",", 0.95f))
                } else {
                    add(
                        fn(
                            label = langToggleLabelOverride ?: "${enShortBadge()}/${zhScriptBadge(simplifiedMode)}",
                            action = KeyAction.MODE_TOGGLE_ZH_EN,
                            w = 1.28f,
                            sub = langToggleSubOverride ?: zhScriptBadge(simplifiedMode),
                            longPressAction = langToggleLongPress(hasExtLangs),
                        )
                    )
                    add(fn("123", KeyAction.QUICK_FLICK_123, 1.22f))
                    add(commaKeyEn(0.95f, commaFlickDownVoice))
                }
                add(
                    KeySpec(
                        label = if (isPasswordMode) AppI18n.t("kb.key.space_armor", "裝甲 Space") else AppI18n.t("kb.key.space", "空白"),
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
        commaFlickDownVoice: Boolean,
        hideZhuyinPeriodKey: Boolean,
        zhuyinFlickMode: Int = KeyboardWanderPrefs.FLICK_MODE_OFF,
        hasExtLangs: Boolean = false,
        langToggleLabelOverride: String? = null,
        langToggleSubOverride: String? = null,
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
        val row2Flicks = "@#&*-+=()"
        val row3Flicks = "_\$\"':;/"
        fun z26Key(ch: Char, sym: String = ""): KeySpec {
            val (mainLbl, secLbl) = legendOf(ch)
            val enLetter = ch.toString()
            val (flickUp, flickDown) = resolveDualFlickPair(zhuyinFlickMode, sym, enLetter)
            val lpOpts = KeyLongPressCatalog.qwertyOptions(ch, sym)
            val isUpAltDownSym = zhuyinFlickMode == KeyboardWanderPrefs.FLICK_MODE_UP_ALT_DOWN_SYM
            val topSub = secLbl.ifEmpty { if (isUpAltDownSym) enLetter else sym }
            return KeySpec(
                label = mainLbl,
                subLabel = topSub,
                bottomRightLabel = when {
                    isUpAltDownSym && sym.isNotEmpty() -> sym
                    zhuyinFlickMode == KeyboardWanderPrefs.FLICK_MODE_UP_SYM_DOWN_ALT -> enLetter
                    showMixedEnHints -> enLetter
                    else -> ch.uppercaseChar().toString()
                },
                flickLiteral = flickDown,
                flickUpLiteral = flickUp,
                longPressFallback = sym,
                subLabelMuted = secLbl.isEmpty() && isUpAltDownSym,
                bottomRightPrimary = isUpAltDownSym && sym.isNotEmpty(),
                code = ch.code,
                action = KeyAction.CHAR,
                longPressOptions = lpOpts,
                weight = 1f,
            )
        }

        val rows = mutableListOf<List<KeySpec>>()
        if (withNumberRow) rows.add(numberRow())
        rows.add("qwertyuiop".mapIndexed { i, ch -> z26Key(ch, row1Flicks[i].toString()) })
        rows.add("asdfghjkl".mapIndexed { i, ch -> z26Key(ch, row2Flicks[i].toString()) })
        rows.add(
            buildList {
                add(fn(AppI18n.t("kb.key.zh_layout", "中排"), KeyAction.CYCLE_ZH_MODE, 1.35f))
                addAll("zxcvbnm".mapIndexed { i, ch -> z26Key(ch, row3Flicks[i].toString()) })
                add(fn("⌫", KeyAction.BACKSPACE, 1.65f))
            }
        )
        rows.add(
            buildList {
                add(
                    fn(
                        label = langToggleLabelOverride ?: "${zhScriptBadge(simplifiedMode)}/${enShortBadge()}",
                        action = KeyAction.MODE_TOGGLE_ZH_EN,
                        w = 1.18f,
                        sub = langToggleSubOverride ?: zhScriptBadge(simplifiedMode),
                        longPressAction = langToggleLongPress(hasExtLangs),
                    )
                )
                add(fn("123", KeyAction.QUICK_FLICK_123, 1.12f))
                add(commaKeyZh(0.85f, commaFlickDownVoice, flickDownPeriod = hideZhuyinPeriodKey))
                add(
                    KeySpec(
                        label = if (isHsu) {
                            AppI18n.t("kb.key.space_hsu", "許氏 · 一聲")
                        } else {
                            AppI18n.t("kb.key.space_eten", "倚天 · 一聲")
                        },
                        action = KeyAction.SPACE,
                        weight = if (hideZhuyinPeriodKey) {
                            if (showGlobeKey) 3.35f else 4.10f
                        } else {
                            if (showGlobeKey) 2.50f else 3.25f
                        },
                    )
                )
                if (!hideZhuyinPeriodKey) {
                    add(lit("。", "。", 0.85f, longPressAction = KeyAction.TOGGLE_HANDWRITING))
                }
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
        commaFlickDownVoice: Boolean,
        hasExtLangs: Boolean = false,
        langToggleLabelOverride: String? = null,
        langToggleSubOverride: String? = null,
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
            flickUpLiteral = flick,
            longPressFallback = flick,
            code = ch.code,
            action = KeyAction.CHAR,
            weight = 1f,
        )

        val spaceLabel = when (doublePinyinScheme) {
            1 -> AppI18n.t("kb.key.py_xiaohe", "小鶴雙拼")
            2 -> AppI18n.t("kb.key.py_ziranma", "自然碼雙拼")
            3 -> AppI18n.t("kb.key.py_mspy", "微軟雙拼")
            4 -> AppI18n.t("kb.key.py_guobiao", "國標雙拼")
            else -> AppI18n.t("kb.key.py_full", "漢語全拼")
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
                        subLabel = AppI18n.t("kb.key.segment", "分詞"),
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
                        label = langToggleLabelOverride ?: "${zhScriptBadge(simplifiedMode)}/${enShortBadge()}",
                        action = KeyAction.MODE_TOGGLE_ZH_EN,
                        w = 1.18f,
                        sub = langToggleSubOverride ?: zhScriptBadge(simplifiedMode),
                        longPressAction = langToggleLongPress(hasExtLangs),
                    )
                )
                add(fn("123", KeyAction.QUICK_FLICK_123, 1.10f))
                add(commaKeyZh(0.84f, commaFlickDownVoice))
                add(
                    KeySpec(
                        label = spaceLabel,
                        action = KeyAction.SPACE,
                        weight = if (showGlobeKey) 2.35f else 3.00f,
                    )
                )
                add(lit("。", "。", 0.84f, longPressAction = KeyAction.TOGGLE_HANDWRITING))
                add(fn(AppI18n.t("kb.key.zh_layout", "中排"), KeyAction.CYCLE_ZH_MODE, 0.92f))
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
            KeySpec(label = AppI18n.t("kb.key.space", "空白"), action = KeyAction.SPACE, weight = 1.4f),
        ),
        listOf(
            fn(AppI18n.t("kb.key.symbols", "符號"), KeyAction.MODE_SYMBOLS, 1.4f),
            lit("7", "7", 2.4f, numericHighlight = true),
            lit("8", "8", 2.4f, numericHighlight = true),
            lit("9", "9", 2.4f, numericHighlight = true),
            fn("⌫", KeyAction.BACKSPACE, 1.4f),
        ),
        listOf(
            fn(AppI18n.t("kb.key.back", "返回"), KeyAction.MODE_RETURN_ALPHA, 1.4f),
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
            fn(AppI18n.t("kb.key.more", "更多"), KeyAction.MODE_SYMBOLS_MORE, 1.35f),
            lit(":", ":", 0.7875f), lit(";", ";", 0.7875f), lit("%", "%", 0.7875f), lit("/", "/", 0.7875f),
            lit("7", "7", 1.35f, numericHighlight = true),
            lit("8", "8", 1.35f, numericHighlight = true),
            lit("9", "9", 1.35f, numericHighlight = true),
            fn("⌫", KeyAction.BACKSPACE, 1.25f),
        ),
        listOf(
            fn(AppI18n.t("kb.key.back", "返回"), KeyAction.MODE_RETURN_ALPHA, 1.35f),
            if (isPasswordMode) lit("#", "#", 0.90f) else fn(AppI18n.t("kb.key.emoji", "表情"), KeyAction.TOGGLE_EMOJI, 0.90f),
            KeySpec(label = AppI18n.t("kb.key.space", "空白"), action = KeyAction.SPACE, weight = 1.4625f),
            lit("*", "*", 0.7875f),
            lit(",", ",", 1.35f, sub = "，", flick = "，"),
            lit("0", "0", 1.35f, numericHighlight = true),
            lit(".", ".", 1.35f),
            enterKey(enterLabel, enterSubLabel, 1.25f),
        ),
    )

    /** Page 2 Symbols: Taiwan Chinese brackets, punctuation, currency & math */
    private fun buildSymbolsMoreRows(
        enterLabel: String,
        enterSubLabel: String,
        isPasswordMode: Boolean = false,
    ): List<List<KeySpec>> = listOf(
        listOf("「", "」", "『", "』", "《", "》", "【", "】", "（", "）").map { lit(it) },
        listOf(
            lit("，"), lit("。"), lit("、"), lit("？"), lit("！"),
            lit("："), lit("；"), lit("～"),
            lit(
                "…",
                "…",
                sub = "……",
                flick = "……",
                longPressOptions = if (isPasswordMode) emptyList() else listOf("……", "…"),
            ),
            lit(
                "—",
                "—",
                sub = if (isPasswordMode) "" else "ー",
                flick = if (isPasswordMode) "" else "ー",
                longPressOptions = if (isPasswordMode) emptyList() else listOf("ー", "—", "-"),
            ),
        ),
        listOf(
            fn("123", KeyAction.MODE_SYMBOLS, 1.35f),
            lit(
                "\"",
                "\"",
                sub = if (isPasswordMode) "" else "“",
                flick = if (isPasswordMode) "" else "“",
                longPressOptions = if (isPasswordMode) emptyList() else listOf("“", "”", "\""),
            ),
            lit(
                "'",
                "'",
                sub = if (isPasswordMode) "" else "‘",
                flick = if (isPasswordMode) "" else "‘",
                longPressOptions = if (isPasswordMode) emptyList() else listOf("‘", "’", "'"),
            ),
            lit("["), lit("]"), lit("{"), lit("}"), lit("\\"), lit("|"),
            fn("⌫", KeyAction.BACKSPACE, 1.50f),
        ),
        listOf(
            fn(AppI18n.t("kb.key.back", "返回"), KeyAction.MODE_RETURN_ALPHA, 1.45f),
            lit("€"), lit("¥"), lit("°"),
            KeySpec(label = AppI18n.t("kb.key.space", "空白"), action = KeyAction.SPACE, weight = 2.60f),
            lit("±"), lit("×"), lit("÷"),
            enterKey(enterLabel, enterSubLabel, 1.95f),
        ),
    )
}

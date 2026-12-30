package com.keyboardwander.multilingual

/**
 * Pure data key cell model emitted by `:multilingual` layouts.
 * Deliberately free of any `:ime` or Android View types so `:multilingual` stays a
 * zero-dependency leaf module; `:ime`'s `ExtModeBridge` maps this to `KeySpec`.
 */
enum class ExtKeyKind {
    CHAR,
    LITERAL,
    SHIFT,
    BACKSPACE,
    SPACE,
    ENTER,
    MODE_TOGGLE,
    SYMBOLS,
    GLOBE,
}

enum class ExtShiftState {
    OFF,
    SINGLE,
    CAPS_LOCK,
}

data class ExtKeyCell(
    val label: String,
    val kind: ExtKeyKind = ExtKeyKind.CHAR,
    val code: Int = 0,
    val literal: String = "",
    val subLabel: String = "",
    val flickUpLiteral: String = "",
    val flickDownLiteral: String = "",
    val flickLeftLiteral: String = "",
    val flickRightLiteral: String = "",
    val longPressFallback: String = "",
    val longPressOptions: List<String> = emptyList(),
    val weight: Float = 1.0f,
    val isFunctional: Boolean = false,
)

package com.keyboardwander.ipc

/**
 * Pure Kotlin semantic theme palette shared between :app-settings and :ime.
 * Zero external dependencies and zero runtime string parsing (pre-encoded ARGB ints).
 */
enum class ThemeCategory(val id: String, val displayName: String) {
    BASIC("basic", "基礎"),
    MATURE("mature", "沉穩成熟"),
    ZEN("zen", "禪風護眼"),
    CUTE("cute", "可愛"),
    PLAYFUL("playful", "俏皮"),
    TECH("tech", "科技"),
    PSYCHEDELIC("psychedelic", "迷幻・強對比"),
}

data class ImeThemePalette(
    val id: String,
    val displayName: String,
    val category: ThemeCategory,
    val isDark: Boolean,
    val appBg: Int,
    val appSurface: Int,
    val appBorder: Int,
    val appTextPrimary: Int,
    val appTextSecondary: Int,
    val imeBg: Int,
    val imeToolbarBg: Int,
    val imeCandidateBg: Int,
    val keyBg: Int,
    val keyPressedBg: Int,
    val keyShadow: Int,
    val fnKeyBg: Int,
    val accentBg: Int,
    val accentText: Int,
    val keyMainText: Int,
    val keySubText: Int,
    val keyEnHintText: Int,
    val candPrimaryBg: Int,
    val candPrimaryText: Int,
    val warnBg: Int,
    val warnText: Int,
    val keyCornerRadiusDp: Float = 8.0f,
)

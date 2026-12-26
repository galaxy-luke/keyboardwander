package com.keyboardwander.pixelboard

/**
 * Standard xterm-256 basic color code table (0..255) for declarative `kw-pixel-v1` packs.
 * Pure Kotlin bit-packing (zero Android Color dependency, 100% host-JVM testable, zero allocations
 * during onDraw via pre-baked 128-entry ASCII LUT).
 *
 * Index layout (standard xterm-256):
 *  - 0..15:    16 classic system & bright ANSI colors
 *  - 16..231:  6x6x6 RGB color cube (levels: 0, 95, 135, 175, 215, 255)
 *  - 232..255: 24 smooth grayscale steps (8..238 in steps of 10)
 */
object PixelColor256 {

    const val MIN_INDEX = 0
    const val MAX_INDEX = 255

    /** Sentinel in the 128-entry ASCII LUT meaning "off / background dot" ('.'). */
    const val LUT_OFF = 0

    /** Sentinel in the 128-entry ASCII LUT meaning "use active theme monochrome LCD ink" ('#'). */
    const val LUT_THEME_INK = 1

    private val CUBE_LEVELS = intArrayOf(0, 95, 135, 175, 215, 255)

    private val ANSI_16 = intArrayOf(
        0xFF000000.toInt(), // 0  Black
        0xFF800000.toInt(), // 1  Maroon
        0xFF008000.toInt(), // 2  Green
        0xFF808000.toInt(), // 3  Olive
        0xFF000080.toInt(), // 4  Navy
        0xFF800080.toInt(), // 5  Purple
        0xFF008080.toInt(), // 6  Teal
        0xFFC0C0C0.toInt(), // 7  Silver
        0xFF808080.toInt(), // 8  Gray
        0xFFFF0000.toInt(), // 9  Red
        0xFF00FF00.toInt(), // 10 Lime
        0xFFFFFF00.toInt(), // 11 Yellow
        0xFF0000FF.toInt(), // 12 Blue
        0xFFFF00FF.toInt(), // 13 Fuchsia
        0xFF00FFFF.toInt(), // 14 Aqua
        0xFFFFFFFF.toInt(), // 15 White
    )

    private val TABLE_256: IntArray = IntArray(256) { idx ->
        when {
            idx < 16 -> ANSI_16[idx]
            idx < 232 -> {
                val n = idx - 16
                val r = CUBE_LEVELS[n / 36]
                val g = CUBE_LEVELS[(n % 36) / 6]
                val b = CUBE_LEVELS[n % 6]
                (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            else -> {
                val v = 8 + (idx - 232) * 10
                (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
        }
    }

    /** Returns opaque ARGB (`0xFFRRGGBB`) for xterm-256 index `0..255`. */
    fun argbForIndex(index: Int): Int = TABLE_256[index.coerceIn(MIN_INDEX, MAX_INDEX)]

    /**
     * Allowed single-character ASCII palette keys ('.' is reserved for off-dot, '#' is reserved
     * for theme default monochrome ink).
     */
    fun isValidPaletteSymbol(ch: Char): Boolean {
        return ch in 'A'..'Z' ||
            ch in 'a'..'z' ||
            ch in '0'..'9' ||
            ch == '!' || ch == '@' || ch == '$' || ch == '%' || ch == '^' ||
            ch == '&' || ch == '*' || ch == '+' || ch == '-' || ch == '_' ||
            ch == '=' || ch == '?' || ch == '~'
    }

    /**
     * Builds a 128-entry ASCII lookup table for O(1), zero-allocation rendering in `onDraw`:
     *  - `'.'` -> [LUT_OFF] (0)
     *  - `'#'` -> [LUT_THEME_INK] (1)
     *  - palette symbol -> opaque ARGB (`0xFFRRGGBB`, always non-zero and != 1)
     */
    fun buildColorLut(palette: Map<Char, Int>): IntArray {
        val lut = IntArray(128)
        lut['#'.code] = LUT_THEME_INK
        for ((ch, colorIdx) in palette) {
            val code = ch.code
            if (code in 0..127 && isValidPaletteSymbol(ch)) {
                lut[code] = argbForIndex(colorIdx)
            }
        }
        return lut
    }
}

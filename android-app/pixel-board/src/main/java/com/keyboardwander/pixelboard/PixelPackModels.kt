package com.keyboardwander.pixelboard

/**
 * Pure declarative Casio LCD / Yijing monochrome dot-matrix models (`kw-pixel-v1`).
 * Matches `shared/pixel-board/kw-pixel-v1.schema.json`.
 */
object PixelBoardLimits {
    const val SCHEMA_VERSION = "kw-pixel-v1"
    const val MAX_PACK_BYTES = 1_048_576 // 1 MiB
    const val MAX_ITEMS = 200
    const val MIN_COLS = 3
    const val MAX_COLS = 96
    const val MIN_ROWS = 3
    const val MAX_ROWS = 96
    const val MAX_FRAME_CELLS = 4_096
    const val MAX_FRAMES = 16
    const val MIN_FPS = 1
    const val MAX_FPS = 12
    const val MIN_DURATION_MS = 600
    const val MAX_DURATION_MS = 60_000
    const val PERSISTENT_DURATION_MS = -1
    const val MIN_CAMERA_KEYFRAMES = 2
    const val MAX_CAMERA_KEYFRAMES = 12
    const val MIN_CAMERA_ZOOM = 1.0f
    const val MAX_CAMERA_ZOOM = 8.0f
    const val MAX_TRIGGERS = 16
    const val MAX_TRIGGER_LEN = 16
    const val MAX_PALETTE_COLORS = 64
    const val TRIGGER_PROBABILITY_DENOMINATOR = 4 // Independent 25% (1-in-4) chance on every keyword match
    const val TRIGGER_PROBABILITY_PERCENT = 100 / TRIGGER_PROBABILITY_DENOMINATOR

    const val BUILTIN_ASSET_PATH = "pixel-board/safe-v1.kwpixel.json"
    const val CUSTOM_PACK_DIR = "pixel-board"
    const val CUSTOM_PACK_FILE = "custom.kwpixel.json"
}

enum class PixelRenderStyle {
    LCD_SQUARE,
    LCD_ROUND,
    MATRIX_DOT;

    companion object {
        fun fromJson(raw: String?): PixelRenderStyle = when (raw) {
            "lcd_round" -> LCD_ROUND
            "matrix_dot" -> MATRIX_DOT
            else -> LCD_SQUARE
        }
    }
}

data class PixelFrame(
    val rows: List<String>,
)

data class PixelGridVariant(
    val cols: Int,
    val rows: Int,
    val frames: List<PixelFrame>,
)

data class PixelCameraKeyframe(
    val atMs: Int,
    val cx: Float,
    val cy: Float,
    val zoom: Float,
)

data class PixelCameraSpec(
    val loop: Boolean,
    val keyframes: List<PixelCameraKeyframe>,
)

data class PixelItem(
    val id: String,
    val name: String,
    val category: String,
    val triggers: List<String>,
    val cols: Int,
    val rows: Int,
    val fps: Int,
    val durationMs: Int,
    val loop: Boolean,
    val style: PixelRenderStyle,
    val frames: List<PixelFrame>,
    val enVariant: PixelGridVariant? = null,
    val camera: PixelCameraSpec? = null,
    val palette: Map<Char, Int> = emptyMap(),
) {
    /** Pre-baked 128-entry ASCII LUT for zero-allocation O(1) color lookup inside `onDraw`. */
    val colorLut: IntArray = PixelColor256.buildColorLut(palette)

    /** Returns the English wide-space variant if explicitly defined, otherwise shares the main Zhuyin artwork. */
    fun resolveGrid(isEnglishSpace: Boolean): PixelGridVariant =
        if (isEnglishSpace && enVariant != null) {
            enVariant
        } else {
            PixelGridVariant(cols = cols, rows = rows, frames = frames)
        }
}

data class PixelPack(
    val packId: String,
    val version: String,
    val title: String,
    val description: String,
    val author: String,
    val license: String,
    val items: List<PixelItem>,
)

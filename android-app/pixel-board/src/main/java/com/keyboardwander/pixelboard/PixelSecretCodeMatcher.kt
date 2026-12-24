package com.keyboardwander.pixelboard

/**
 * In-memory secret developer unlock code detector (`*7533967#`).
 * Strictly accepts keystrokes ONLY from the numeric/symbol keypad outside password/armor/incognito fields.
 */
class PixelSecretCodeMatcher(
    private val secretCode: String = UNLOCK_CODE,
) {
    private val buf = StringBuilder(secretCode.length)

    /**
     * Feeds a single literal key pressed on the numeric/symbol keypad.
     * Returns `true` exactly when the full code (`*7533967#`) completes, then clears buffer.
     * Caller should delete the preceding [prefixDeleteCount] chars (`*7533967`) and skip committing `#`.
     */
    fun onNumericSymbolKey(literal: String, allowed: Boolean): Boolean {
        if (!allowed || literal.length != 1) {
            reset()
            return false
        }
        val ch = literal[0]
        if (ch !in ALLOWED_CHARS) {
            reset()
            return false
        }
        buf.append(ch)
        if (buf.length > secretCode.length) {
            buf.delete(0, buf.length - secretCode.length)
        }
        if (buf.toString() == secretCode) {
            reset()
            return true
        }
        return false
    }

    fun onBackspace() {
        if (buf.isNotEmpty()) {
            buf.setLength(buf.length - 1)
        }
    }

    fun reset() {
        buf.setLength(0)
    }

    val secretPrefix: String get() = secretCode.dropLast(1)
    val prefixDeleteCount: Int get() = secretCode.length - 1

    companion object {
        const val UNLOCK_CODE = "*7533967#"
        private const val ALLOWED_CHARS = "0123456789*#"
    }
}

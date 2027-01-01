package com.keyboardwander.ime

/**
 * Pure, non-destructive trailing-delete length calculator for translate-mode backspace swipe.
 * Matches the existing word / 3-CJK-char / code-point chunking of handleBackspaceSwipePreview().
 */
internal object TranslateSwipeHelper {

    fun computeDeleteLen(buf: CharSequence, wordSteps: Int): Int {
        if (buf.isEmpty() || wordSteps <= 0) return 0
        var pos = buf.length
        var remaining = wordSteps
        while (remaining > 0 && pos > 0) {
            while (pos > 0 && buf[pos - 1] == ' ') pos--
            if (pos == 0) break
            if (buf[pos - 1].code < 128 && buf[pos - 1].isLetterOrDigit()) {
                while (pos > 0 && buf[pos - 1].code < 128 && buf[pos - 1].isLetterOrDigit()) pos--
            } else {
                var taken = 0
                while (pos > 0 && taken < 3 && buf[pos - 1].code >= 128 &&
                    buf[pos - 1] !in "，。、？！：；（）"
                ) {
                    pos = Character.offsetByCodePoints(buf, pos, -1)
                    taken++
                }
                if (taken == 0 && pos > 0) {
                    pos = Character.offsetByCodePoints(buf, pos, -1)
                }
            }
            remaining--
        }
        return buf.length - pos
    }
}

package com.keyboardwander.ime

/**
 * Pure, non-destructive Phase 4 offline punctuation suggestion helper.
 *
 * Security & UX invariants:
 *  - Zero network, zero ML model dependency, never mutates `Enter` output automatically.
 *  - Returns `null` for armor/password fields, URLs, emails, code-like snippets, short chat
 *    clauses (< 6 CJK chars), or text already ending with terminal/clause punctuation.
 *  - Intended strictly for optional 1-tap preview chips in `:ime`.
 */
internal object OfflinePunctuationSuggester {

    const val MIN_DECLARATIVE_CJK = 8
    const val MIN_QUESTION_CJK = 6

    data class Suggestion(
        val appendPunct: String,
        val reason: String,
    )

    private const val TERMINAL_PUNCT = "。？！，、；：.?!,;:\"'」』）】》)~～…—]"
    private val QUESTION_SUFFIX_TOKENS = listOf("嗎", "呢", "對不對", "是不是", "好不好", "可不可以", "能不能", "有沒有")
    private val QUESTION_MARKER_TOKENS = listOf("為什麼", "怎麼", "哪裡", "哪些", "幾個", "多久", "多少錢", "是否", "能否", "會不會")
    private val URL_OR_CODE_CHARS = setOf('/', '\\', '@', '{', '}', ';', '=', '<', '>', '`', '$')

    fun suggest(
        rawClause: String?,
        armorActive: Boolean = false,
        isPasswordField: Boolean = false,
        isUrlOrEmailField: Boolean = false,
    ): Suggestion? {
        if (armorActive || isPasswordField || isUrlOrEmailField) return null
        val text = rawClause?.trim().orEmpty()
        if (text.isEmpty()) return null
        if (text.last() in TERMINAL_PUNCT) return null

        val lower = text.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.contains("www.")) {
            return null
        }

        var cjkCount = 0
        var asciiCodeSignals = 0
        for (ch in text) {
            if (ch in URL_OR_CODE_CHARS) return null
            if (ch.code in 0x4E00..0x9FFF) {
                cjkCount++
            } else if (ch == '_' || ch == '(' || ch == ')' || ch == '[' || ch == ']') {
                asciiCodeSignals++
            }
        }
        if (asciiCodeSignals > 0 || cjkCount < MIN_QUESTION_CJK) return null

        if (QUESTION_SUFFIX_TOKENS.any { text.endsWith(it) } ||
            QUESTION_MARKER_TOKENS.any { text.contains(it) }
        ) {
            return Suggestion(appendPunct = "？", reason = "question_cue")
        }
        if (cjkCount >= MIN_DECLARATIVE_CJK) {
            return Suggestion(appendPunct = "。", reason = "declarative_clause")
        }
        return null
    }
}

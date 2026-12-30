package com.keyboardwander.ipc

import java.util.concurrent.ConcurrentHashMap

/**
 * Pure Kotlin spoken punctuation & custom word->symbol/phrase replacement engine.
 * Works identically across all offline ASR tiers and Google Voice IME output.
 * Zero android.* imports and zero regexes (100% ICU4C-safe and JVM unit-testable).
 */
object VoiceSpokenPunctuationEngine {
    const val MAX_CUSTOM_RULES = 64
    private const val DEDUP_PUNCT_CHARS = "，。？！：；、"

    data class CustomRule(
        val spoken: String,
        val output: String,
    )

    data class BuiltinSpec(
        val bit: Int,
        val label: String,
        val output: String,
        val triggers: List<String>,
        val isNewline: Boolean = false,
    ) {
        fun localizedLabel(): String = AppI18n.t("voice.punct.$bit", label)
    }

    val BUILTIN_SPECS: List<BuiltinSpec> = listOf(
        BuiltinSpec(
            bit = KeyboardWanderPrefs.VOICE_PUNCT_COMMA,
            label = "逗號 ，",
            output = "，",
            // Include rare unambiguous CTC homophones only (never add "都好" / "逗好" to avoid false positives).
            triggers = listOf("逗號", "逗号", "豆號", "斗號", "豆号", "斗号"),
        ),
        BuiltinSpec(
            bit = KeyboardWanderPrefs.VOICE_PUNCT_PERIOD,
            label = "句號 。",
            output = "。",
            triggers = listOf("句號", "句号", "據號", "具號", "巨號", "据号", "具号", "巨号"),
        ),
        BuiltinSpec(
            bit = KeyboardWanderPrefs.VOICE_PUNCT_QUESTION,
            label = "問號 ？",
            output = "？",
            // Intentionally omit "問好" so greetings like "向你問好" remain untouched.
            triggers = listOf("問號", "问号"),
        ),
        BuiltinSpec(
            bit = KeyboardWanderPrefs.VOICE_PUNCT_EXCLAIM,
            label = "驚嘆號 ！",
            output = "！",
            triggers = listOf("驚嘆號", "感嘆號", "惊叹号", "感叹号"),
        ),
        BuiltinSpec(
            bit = KeyboardWanderPrefs.VOICE_PUNCT_COLON,
            label = "冒號 ：",
            output = "：",
            triggers = listOf("冒號", "冒号", "帽號", "貌號", "帽号", "貌号"),
        ),
        BuiltinSpec(
            bit = KeyboardWanderPrefs.VOICE_PUNCT_SEMICOLON,
            label = "分號 ；",
            output = "；",
            // Intentionally omit "分好" so phrases like "已經分好了" remain untouched.
            triggers = listOf("分號", "分号"),
        ),
        BuiltinSpec(
            bit = KeyboardWanderPrefs.VOICE_PUNCT_ENUM_COMMA,
            label = "頓號 、",
            output = "、",
            triggers = listOf("頓號", "顿号", "鈍號", "盾號", "钝号", "盾号"),
        ),
        BuiltinSpec(
            bit = KeyboardWanderPrefs.VOICE_PUNCT_NEWLINE,
            label = "換行 ↵",
            output = "\n",
            triggers = listOf("換行", "换行", "下一行"),
            isNewline = true,
        ),
    )

    // Natural phrases where built-in punctuation words refer to the concept itself (never applied to user custom rules)
    private val PROTECTED_PHRASES: List<String> = listOf(
        "畫下句號", "畫上句號", "画下句号", "画上句号",
        "打上句號", "打上句号", "劃下句號", "划下句号",
        "一個問號", "一个问号", "滿臉問號", "满脸问号",
        "黑人問號", "黑人问号", "大問號", "大问号",
        "逗號怎麼打", "逗号怎么打", "句號怎麼打", "句号怎么打",
    )

    private data class CompiledRule(
        val spoken: String,
        val output: String,
        val isCustom: Boolean,
        val isNewline: Boolean,
        val isPureAsciiWord: Boolean,
    )

    private data class CustomRuleCacheEntry(
        val mask: Int,
        val customRules: List<CustomRule>,
        val ordered: List<CompiledRule>,
    )

    private val builtinOnlyCache = ConcurrentHashMap<Int, List<CompiledRule>>()
    @Volatile private var lastCustomRuleCache: CustomRuleCacheEntry? = null

    private fun resolveCompiledRules(safeMask: Int, customRules: List<CustomRule>): List<CompiledRule> {
        if (customRules.isEmpty()) {
            return builtinOnlyCache.computeIfAbsent(safeMask) { mask ->
                compileOrderedRules(mask, emptyList())
            }
        }
        val cached = lastCustomRuleCache
        if (cached != null && cached.mask == safeMask && cached.customRules == customRules) {
            return cached.ordered
        }
        val snapshot = customRules.toList()
        val compiled = compileOrderedRules(safeMask, snapshot)
        lastCustomRuleCache = CustomRuleCacheEntry(safeMask, snapshot, compiled)
        return compiled
    }

    private fun compileOrderedRules(safeMask: Int, customRules: List<CustomRule>): List<CompiledRule> {
        val merged = LinkedHashMap<String, CompiledRule>()
        // Custom rules take precedence over built-in triggers sharing the same lowercase spoken text
        for (rule in customRules.take(MAX_CUSTOM_RULES)) {
            val spoken = rule.spoken.trim()
            if (spoken.isEmpty() || rule.output.isEmpty()) continue
            val key = spoken.lowercase()
            merged[key] = CompiledRule(
                spoken = spoken,
                output = rule.output,
                isCustom = true,
                isNewline = rule.output == "\n",
                isPureAsciiWord = isPureAsciiWord(spoken),
            )
        }
        for (spec in BUILTIN_SPECS) {
            if ((safeMask and spec.bit) == 0) continue
            for (trigger in spec.triggers) {
                val key = trigger.lowercase()
                if (!merged.containsKey(key)) {
                    merged[key] = CompiledRule(
                        spoken = trigger,
                        output = spec.output,
                        isCustom = false,
                        isNewline = spec.isNewline,
                        isPureAsciiWord = false,
                    )
                }
            }
        }
        return if (merged.isEmpty()) emptyList() else merged.values.sortedByDescending { it.spoken.length }
    }

    fun apply(
        text: String,
        enabled: Boolean,
        builtinMask: Int,
        customRules: List<CustomRule> = emptyList(),
        allowNewline: Boolean = true,
        precedingChar: Char? = null,
    ): String {
        if (!enabled || text.isEmpty()) return text

        val safeMask = builtinMask and KeyboardWanderPrefs.VOICE_PUNCT_MASK_ALL
        val ordered = resolveCompiledRules(safeMask, customRules)
        if (ordered.isEmpty()) return text

        val protectedRanges = findProtectedRanges(text)

        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            var matched: CompiledRule? = null
            for (rule in ordered) {
                val len = rule.spoken.length
                if (i + len > text.length) continue
                if (!text.regionMatches(i, rule.spoken, 0, len, ignoreCase = true)) continue
                if (rule.isPureAsciiWord) {
                    val prevIsAsciiLetter = i > 0 && isAsciiLetter(text[i - 1])
                    val nextIsAsciiLetter = (i + len) < text.length && isAsciiLetter(text[i + len])
                    if (prevIsAsciiLetter || nextIsAsciiLetter) continue
                }
                if (!rule.isCustom && isInsideProtectedRange(i, i + len, protectedRanges)) continue
                matched = rule
                break
            }

            if (matched != null) {
                if (matched.isNewline) {
                    if (allowNewline) {
                        if (sb.isNotEmpty() && sb[sb.length - 1] == ' ') {
                            sb.deleteCharAt(sb.length - 1)
                        }
                        sb.append('\n')
                    }
                } else {
                    val out = matched.output
                    val isDedupSinglePunct = out.length == 1 && DEDUP_PUNCT_CHARS.indexOf(out[0]) >= 0
                    val prevOutChar = if (sb.isNotEmpty()) sb[sb.length - 1] else precedingChar
                    if (!(isDedupSinglePunct && prevOutChar == out[0])) {
                        sb.append(out)
                    }
                }
                i += matched.spoken.length
            } else {
                sb.append(text[i])
                i++
            }
        }
        return sb.toString()
    }

    fun unescapeUserOutput(raw: String): String {
        if (!raw.contains('\\')) return raw
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (ch == '\\' && i + 1 < raw.length) {
                when (raw[i + 1]) {
                    'n' -> {
                        sb.append('\n')
                        i += 2
                    }
                    't' -> {
                        sb.append('\t')
                        i += 2
                    }
                    '\\' -> {
                        sb.append('\\')
                        i += 2
                    }
                    else -> {
                        sb.append(ch)
                        i++
                    }
                }
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }

    fun formatOutputForDisplay(output: String): String =
        output.replace("\n", "↵").replace("\t", "⇥")

    private fun isAsciiLetter(ch: Char): Boolean = ch in 'a'..'z' || ch in 'A'..'Z'

    private fun isPureAsciiWord(s: String): Boolean =
        s.isNotEmpty() && s.all { isAsciiLetter(it) }

    private fun findProtectedRanges(text: String): List<IntRange> {
        val ranges = ArrayList<IntRange>()
        for (phrase in PROTECTED_PHRASES) {
            var start = 0
            while (start < text.length) {
                val idx = text.indexOf(phrase, start)
                if (idx < 0) break
                ranges.add(idx until (idx + phrase.length))
                start = idx + 1
            }
        }
        return ranges
    }

    private fun isInsideProtectedRange(start: Int, endExclusive: Int, ranges: List<IntRange>): Boolean {
        for (r in ranges) {
            if (start >= r.first && endExclusive <= r.last + 1) return true
        }
        return false
    }
}

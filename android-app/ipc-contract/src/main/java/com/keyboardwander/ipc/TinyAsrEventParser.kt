package com.keyboardwander.ipc

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure Kotlin parser for `tinyasr_session_push` / `tinyasr_session_finish` UTF-8 JSON events.
 * Zero Android/network dependencies so it stays Gate 4C1 clean and JVM unit-testable.
 */
object TinyAsrEventParser {

    sealed class ParsedEvent {
        data class Commit(val text: String) : ParsedEvent()
        data class Partial(val text: String) : ParsedEvent()
        data class Replace(val text: String) : ParsedEvent()
        data class Eou(val atSec: Double, val prob: Double) : ParsedEvent()
    }

    fun parseEvents(jsonText: String): List<ParsedEvent> {
        val trimmed = jsonText.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("[")) return emptyList()
        return runCatching {
            val arr = JSONArray(trimmed)
            val out = ArrayList<ParsedEvent>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                when (obj.optString("type", "")) {
                    "commit" -> {
                        val txt = joinWords(obj.optJSONArray("words"))
                        if (txt.isNotEmpty()) out.add(ParsedEvent.Commit(txt))
                    }
                    "partial" -> {
                        val txt = joinWords(obj.optJSONArray("open"), obj.optJSONArray("tail"))
                        out.add(ParsedEvent.Partial(txt))
                    }
                    "replace" -> {
                        val txt = joinWords(obj.optJSONArray("words"))
                        if (txt.isNotEmpty()) out.add(ParsedEvent.Replace(txt))
                    }
                    "eou" -> {
                        val at = obj.optDouble("at", 0.0)
                        val p = obj.optDouble("p", 0.0)
                        out.add(ParsedEvent.Eou(at, p))
                    }
                }
            }
            out
        }.getOrDefault(emptyList())
    }

    fun joinWords(words: JSONArray?, extraWords: JSONArray? = null): String {
        val sb = StringBuilder()
        appendWords(sb, words)
        appendWords(sb, extraWords)
        return sb.toString()
    }

    private fun appendWords(sb: StringBuilder, arr: JSONArray?) {
        if (arr == null) return
        for (i in 0 until arr.length()) {
            val obj: JSONObject = arr.optJSONObject(i) ?: continue
            val text = obj.optString("text", "")
            if (text.isEmpty()) continue
            val join = obj.optBoolean("join", false)
            if (sb.isNotEmpty() && !join && !sb.endsWith(' ') && !sb.endsWith('\n')) {
                sb.append(' ')
            }
            sb.append(text)
        }
    }
}

package com.keyboardwander.ime

import android.content.res.AssetManager
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.Executor

/**
 * Pure offline, Direct-Boot-safe 5-Stroke Chinese Input Engine (一丨丿丶┐ + * wildcard).
 * Backed by CC0-1.0 han-ideographs-stroke-order ranked with MIT McBopomofo Taiwan frequencies
 * (assets/dicts/fk_stroke.txt). Lazy-loaded on first use with zero networking & zero RAM cost when unused.
 */
class StrokeInputEngine(private val assets: AssetManager) {

    private data class Entry(val ch: String, val strokes: String)

    @Volatile
    private var entries: Array<Entry>? = null

    fun preloadAsync(executor: Executor) {
        if (entries != null) return
        executor.execute { ensureLoaded() }
    }

    fun trimMemory() {
        entries = null
    }

    private fun ensureLoaded(): Array<Entry> {
        entries?.let { return it }
        synchronized(this) {
            entries?.let { return it }
            val list = ArrayList<Entry>(28_000)
            runCatching {
                assets.open("dicts/fk_stroke.txt").use { stream ->
                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                        while (true) {
                            val line = reader.readLine() ?: break
                            val tab = line.indexOf('\t')
                            if (tab <= 0 || tab >= line.length - 1) continue
                            val ch = line.substring(0, tab)
                            val st = line.substring(tab + 1)
                            list.add(Entry(ch, st))
                        }
                    }
                }
            }
            val arr = list.toTypedArray()
            if (arr.isNotEmpty()) {
                entries = arr
            }
            return arr
        }
    }

    /**
     * Query up to [limit] candidates matching [pattern] (digits '1'..'5' and '*' wildcard).
     * Exact-length matches are placed before longer prefix matches, preserving Taiwan frequency order.
     */
    fun lookup(pattern: String, limit: Int = 24): List<String> {
        if (pattern.isEmpty()) return emptyList()
        val dict = ensureLoaded()
        val pLen = pattern.length
        val exact = ArrayList<String>(limit)
        val prefix = ArrayList<String>(limit)

        for (e in dict) {
            val s = e.strokes
            if (s.length < pLen) continue
            var matched = true
            for (i in 0 until pLen) {
                val pc = pattern[i]
                if (pc != '*' && s[i] != pc) {
                    matched = false
                    break
                }
            }
            if (!matched) continue
            if (s.length == pLen) {
                if (exact.size < limit) exact.add(e.ch)
            } else if (prefix.size < limit) {
                prefix.add(e.ch)
            }
            if (exact.size >= limit) break
        }

        if (exact.size >= limit) return exact
        val out = ArrayList<String>(minOf(limit, exact.size + prefix.size))
        out.addAll(exact)
        for (ch in prefix) {
            if (out.size >= limit) break
            out.add(ch)
        }
        return out
    }

    companion object {
        fun formatStrokePreview(pattern: String): String {
            val sb = StringBuilder(pattern.length)
            for (c in pattern) {
                sb.append(
                    when (c) {
                        '1' -> '一'
                        '2' -> '丨'
                        '3' -> '丿'
                        '4' -> '丶'
                        '5' -> '┐'
                        '*' -> '？'
                        else -> c
                    },
                )
            }
            return sb.toString()
        }
    }
}

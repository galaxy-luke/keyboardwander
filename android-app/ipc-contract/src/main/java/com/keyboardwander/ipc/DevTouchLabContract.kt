package com.keyboardwander.ipc

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID

/**
 * Zero-PII Cross-Process Contract for Developer-Mode Touch Lab (`*7533967#`).
 *
 * Security Invariants (AGENTS.md §3):
 *  - Strictly disabled for all normal users and all external apps.
 *  - `:ime` activates telemetry ONLY when ALL THREE locks pass simultaneously:
 *      1. `devUnlocked == true` (`*7533967#` unlocked)
 *      2. `editorPackageName == hostPackageName` (`com.keyboardwander.ime`)
 *      3. `privateImeOptions` contains a valid ephemeral lab session token
 *    plus `!isPasswordField && !armorActive && !manualIncognito && userUnlocked`.
 *  - Pure local CE storage (`filesDir/dev_touch_lab/`, `allowBackup=false`), zero network,
 *    bounded size cap, and auto-cleanup of stale sessions (> 24h).
 *  - Pure Kotlin serialization (zero external JSON/network deps; Gate 4B & 4C1 clean).
 */
object DevTouchLabContract {

    const val PRIVATE_IME_OPT_PREFIX = "com.keyboardwander.ime.dev_touch_lab_session="
    const val MAX_SESSION_BYTES = 8L * 1024L * 1024L
    const val MAX_SESSION_LINES = 50_000
    const val STALE_SESSION_MS = 24L * 3_600_000L
    private const val DIR_NAME = "dev_touch_lab"
    private const val FILE_PREFIX = "session_"
    private const val FILE_SUFFIX = ".jsonl"

    data class LayoutKeyGeom(
        val index: Int,
        val label: String,
        val code: Int,
        val action: String,
        val row: Int,
        val col: Int,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val visCx: Float,
        val visCy: Float,
        val isFunc: Boolean,
    ) {
        val geomCx: Float get() = (left + right) * 0.5f
        val geomCy: Float get() = (top + bottom) * 0.5f
        val width: Float get() = (right - left).coerceAtLeast(1f)
        val height: Float get() = (bottom - top).coerceAtLeast(1f)
    }

    data class LayoutSnapshot(
        val layoutSeq: Int,
        val mode: String,
        val kbW: Float,
        val kbH: Float,
        val rowH: Float,
        val density: Float,
        val rowCount: Int,
        val hasNumberRow: Boolean,
        val keyGapDp: Int,
        val rowGapDp: Int,
        val heightPercent: Int,
        val keys: List<LayoutKeyGeom>,
    )

    data class TouchEventRecord(
        val seq: Int,
        val tsMs: Long,
        val layoutSeq: Int,
        val mode: String,
        val actionName: String,
        val keyLabel: String,
        val keyCode: Int,
        val keyIndex: Int,
        val keyRow: Int,
        val keyCol: Int,
        val rawDownX: Float,
        val rawDownY: Float,
        val rawUpX: Float,
        val rawUpY: Float,
        val effX: Float,
        val effY: Float,
        val keyLeft: Float,
        val keyTop: Float,
        val keyRight: Float,
        val keyBottom: Float,
        val visCx: Float,
        val visCy: Float,
        val touchMajorPx: Float,
        val touchMinorPx: Float,
        val holdMs: Long,
        val dragDistPx: Float,
        val wasRetargeted: Boolean,
        val wasGapFallback: Boolean,
        val kbW: Float,
        val kbH: Float,
        val rowH: Float,
        val density: Float,
    )

    data class ParsedSession(
        val layouts: Map<Int, LayoutSnapshot>,
        val events: List<TouchEventRecord>,
    )

    fun newSessionToken(): String =
        UUID.randomUUID().toString().replace("-", "").take(16)

    fun isValidToken(token: String?): Boolean {
        if (token.isNullOrEmpty() || token.length !in 8..48) return false
        for (c in token) {
            val ok = (c in 'a'..'z') || (c in 'A'..'Z') || (c in '0'..'9') || c == '_' || c == '-'
            if (!ok) return false
        }
        return true
    }

    fun buildPrivateImeOptions(token: String): String {
        require(isValidToken(token)) { "Invalid DevTouchLab session token" }
        return PRIVATE_IME_OPT_PREFIX + token
    }

    /**
     * 3-Lock Zero-PII gate: returns session token ONLY when developer mode is unlocked,
     * editor belongs to this exact app package, and privateImeOptions carries a valid token.
     */
    fun extractSessionToken(
        privateImeOptions: String?,
        editorPackageName: String?,
        hostPackageName: String,
        devUnlocked: Boolean,
    ): String? {
        if (!devUnlocked) return null
        if (editorPackageName.isNullOrEmpty() || editorPackageName != hostPackageName) return null
        if (privateImeOptions.isNullOrEmpty()) return null
        val parts = privateImeOptions.split(',')
        for (raw in parts) {
            val trimmed = raw.trim()
            if (trimmed.startsWith(PRIVATE_IME_OPT_PREFIX)) {
                val candidate = trimmed.substring(PRIVATE_IME_OPT_PREFIX.length).trim()
                if (isValidToken(candidate)) return candidate
            }
        }
        return null
    }

    fun sessionDir(context: Context): File = File(context.filesDir, DIR_NAME)

    fun sessionFile(context: Context, token: String): File? {
        if (!isValidToken(token)) return null
        return File(sessionDir(context), "$FILE_PREFIX$token$FILE_SUFFIX")
    }

    fun appendLineCapped(file: File, line: String): Boolean {
        return try {
            val parent = file.parentFile
            if (parent != null && !parent.exists()) {
                parent.mkdirs()
            }
            if (file.exists() && file.length() >= MAX_SESSION_BYTES) {
                return false
            }
            FileOutputStream(file, true).use { fos ->
                fos.write(line.toByteArray(Charsets.UTF_8))
                fos.write('\n'.code)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun cleanupStaleSessions(
        context: Context,
        maxAgeMs: Long = STALE_SESSION_MS,
        keepToken: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): Int {
        val dir = sessionDir(context)
        if (!dir.isDirectory) return 0
        val keepName = keepToken?.takeIf { isValidToken(it) }?.let { "$FILE_PREFIX$it$FILE_SUFFIX" }
        var removed = 0
        dir.listFiles()?.forEach { f ->
            if (!f.isFile) return@forEach
            if (keepName != null && f.name == keepName) return@forEach
            if (nowMs - f.lastModified() > maxAgeMs) {
                if (f.delete()) removed++
            }
        }
        return removed
    }

    fun deleteAllSessions(context: Context): Int {
        val dir = sessionDir(context)
        if (!dir.isDirectory) return 0
        var removed = 0
        dir.listFiles()?.forEach { f ->
            if (f.isFile && f.delete()) removed++
        }
        return removed
    }

    fun readSession(file: File): ParsedSession {
        if (!file.isFile) return ParsedSession(emptyMap(), emptyList())
        return try {
            file.bufferedReader(Charsets.UTF_8).use { reader ->
                parseSessionLines(reader.lineSequence())
            }
        } catch (_: Exception) {
            ParsedSession(emptyMap(), emptyList())
        }
    }

    private fun f2(v: Float): String =
        if (v.isFinite()) String.format(Locale.US, "%.2f", v) else "0.00"

    private fun esc(s: String): String {
        val sb = StringBuilder(s.length + 4)
        for (c in s) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c.code < 0x20) {
                    sb.append(String.format(Locale.US, "\\u%04x", c.code))
                } else {
                    sb.append(c)
                }
            }
        }
        return sb.toString()
    }

    fun encodeLayoutLine(snap: LayoutSnapshot): String {
        val sb = StringBuilder(256 + snap.keys.size * 56)
        sb.append("{\"t\":\"L\",\"seq\":").append(snap.layoutSeq)
        sb.append(",\"mode\":\"").append(esc(snap.mode)).append('"')
        sb.append(",\"w\":").append(f2(snap.kbW))
        sb.append(",\"h\":").append(f2(snap.kbH))
        sb.append(",\"rh\":").append(f2(snap.rowH))
        sb.append(",\"d\":").append(f2(snap.density))
        sb.append(",\"rows\":").append(snap.rowCount)
        sb.append(",\"num\":").append(if (snap.hasNumberRow) 1 else 0)
        sb.append(",\"kg\":").append(snap.keyGapDp)
        sb.append(",\"rg\":").append(snap.rowGapDp)
        sb.append(",\"hp\":").append(snap.heightPercent)
        sb.append(",\"keys\":[")
        for (i in snap.keys.indices) {
            if (i > 0) sb.append(',')
            val k = snap.keys[i]
            sb.append('[').append(k.index)
            sb.append(",\"").append(esc(k.label)).append('"')
            sb.append(',').append(k.code)
            sb.append(",\"").append(esc(k.action)).append('"')
            sb.append(',').append(k.row)
            sb.append(',').append(k.col)
            sb.append(',').append(f2(k.left))
            sb.append(',').append(f2(k.top))
            sb.append(',').append(f2(k.right))
            sb.append(',').append(f2(k.bottom))
            sb.append(',').append(f2(k.visCx))
            sb.append(',').append(f2(k.visCy))
            sb.append(',').append(if (k.isFunc) 1 else 0)
            sb.append(']')
        }
        sb.append("]}")
        return sb.toString()
    }

    fun encodeEventLine(ev: TouchEventRecord): String {
        val sb = StringBuilder(320)
        sb.append("{\"t\":\"K\",\"seq\":").append(ev.seq)
        sb.append(",\"ts\":").append(ev.tsMs)
        sb.append(",\"ls\":").append(ev.layoutSeq)
        sb.append(",\"mode\":\"").append(esc(ev.mode)).append('"')
        sb.append(",\"act\":\"").append(esc(ev.actionName)).append('"')
        sb.append(",\"lbl\":\"").append(esc(ev.keyLabel)).append('"')
        sb.append(",\"code\":").append(ev.keyCode)
        sb.append(",\"ki\":").append(ev.keyIndex)
        sb.append(",\"kr\":").append(ev.keyRow)
        sb.append(",\"kc\":").append(ev.keyCol)
        sb.append(",\"dx\":").append(f2(ev.rawDownX))
        sb.append(",\"dy\":").append(f2(ev.rawDownY))
        sb.append(",\"ux\":").append(f2(ev.rawUpX))
        sb.append(",\"uy\":").append(f2(ev.rawUpY))
        sb.append(",\"ex\":").append(f2(ev.effX))
        sb.append(",\"ey\":").append(f2(ev.effY))
        sb.append(",\"kl\":").append(f2(ev.keyLeft))
        sb.append(",\"kt\":").append(f2(ev.keyTop))
        sb.append(",\"krx\":").append(f2(ev.keyRight))
        sb.append(",\"kb\":").append(f2(ev.keyBottom))
        sb.append(",\"vx\":").append(f2(ev.visCx))
        sb.append(",\"vy\":").append(f2(ev.visCy))
        sb.append(",\"tmj\":").append(f2(ev.touchMajorPx))
        sb.append(",\"tmn\":").append(f2(ev.touchMinorPx))
        sb.append(",\"hms\":").append(ev.holdMs)
        sb.append(",\"dd\":").append(f2(ev.dragDistPx))
        sb.append(",\"rt\":").append(if (ev.wasRetargeted) 1 else 0)
        sb.append(",\"gf\":").append(if (ev.wasGapFallback) 1 else 0)
        sb.append(",\"w\":").append(f2(ev.kbW))
        sb.append(",\"h\":").append(f2(ev.kbH))
        sb.append(",\"rh\":").append(f2(ev.rowH))
        sb.append(",\"d\":").append(f2(ev.density))
        sb.append('}')
        return sb.toString()
    }

    fun parseSessionLines(lines: Sequence<String>): ParsedSession {
        val layouts = LinkedHashMap<Int, LayoutSnapshot>()
        val events = ArrayList<TouchEventRecord>()
        var count = 0
        for (rawLine in lines) {
            if (count >= MAX_SESSION_LINES) break
            val line = rawLine.trim()
            if (line.isEmpty() || line[0] != '{') continue
            count++
            val p = MiniJsonParser(line)
            val obj = p.parseObject() ?: continue
            when (obj["t"] as? String) {
                "L" -> decodeLayout(obj)?.let { layouts[it.layoutSeq] = it }
                "K" -> decodeEvent(obj)?.let { events.add(it) }
            }
        }
        return ParsedSession(layouts = layouts, events = events)
    }

    private fun num(v: Any?): Double = (v as? Number)?.toDouble() ?: 0.0
    private fun intOf(v: Any?): Int = (v as? Number)?.toInt() ?: 0
    private fun longOf(v: Any?): Long = (v as? Number)?.toLong() ?: 0L
    private fun floatOf(v: Any?): Float = num(v).toFloat()
    private fun strOf(v: Any?): String = (v as? String).orEmpty()

    private fun decodeLayout(obj: Map<String, Any?>): LayoutSnapshot? {
        val seq = intOf(obj["seq"])
        if (seq <= 0) return null
        val rawKeys = obj["keys"] as? List<*> ?: return null
        val keys = ArrayList<LayoutKeyGeom>(rawKeys.size)
        for (item in rawKeys) {
            val arr = item as? List<*> ?: continue
            if (arr.size < 13) continue
            keys.add(
                LayoutKeyGeom(
                    index = intOf(arr[0]),
                    label = strOf(arr[1]),
                    code = intOf(arr[2]),
                    action = strOf(arr[3]),
                    row = intOf(arr[4]),
                    col = intOf(arr[5]),
                    left = floatOf(arr[6]),
                    top = floatOf(arr[7]),
                    right = floatOf(arr[8]),
                    bottom = floatOf(arr[9]),
                    visCx = floatOf(arr[10]),
                    visCy = floatOf(arr[11]),
                    isFunc = intOf(arr[12]) != 0,
                ),
            )
        }
        return LayoutSnapshot(
            layoutSeq = seq,
            mode = strOf(obj["mode"]),
            kbW = floatOf(obj["w"]),
            kbH = floatOf(obj["h"]),
            rowH = floatOf(obj["rh"]),
            density = floatOf(obj["d"]).coerceAtLeast(1f),
            rowCount = intOf(obj["rows"]).coerceAtLeast(1),
            hasNumberRow = intOf(obj["num"]) != 0,
            keyGapDp = intOf(obj["kg"]),
            rowGapDp = intOf(obj["rg"]),
            heightPercent = intOf(obj["hp"]).coerceIn(75, 140),
            keys = keys,
        )
    }

    private fun decodeEvent(obj: Map<String, Any?>): TouchEventRecord? {
        val seq = intOf(obj["seq"])
        if (seq <= 0) return null
        return TouchEventRecord(
            seq = seq,
            tsMs = longOf(obj["ts"]),
            layoutSeq = intOf(obj["ls"]),
            mode = strOf(obj["mode"]),
            actionName = strOf(obj["act"]),
            keyLabel = strOf(obj["lbl"]),
            keyCode = intOf(obj["code"]),
            keyIndex = intOf(obj["ki"]),
            keyRow = intOf(obj["kr"]),
            keyCol = intOf(obj["kc"]),
            rawDownX = floatOf(obj["dx"]),
            rawDownY = floatOf(obj["dy"]),
            rawUpX = floatOf(obj["ux"]),
            rawUpY = floatOf(obj["uy"]),
            effX = floatOf(obj["ex"]),
            effY = floatOf(obj["ey"]),
            keyLeft = floatOf(obj["kl"]),
            keyTop = floatOf(obj["kt"]),
            keyRight = floatOf(obj["krx"]),
            keyBottom = floatOf(obj["kb"]),
            visCx = floatOf(obj["vx"]),
            visCy = floatOf(obj["vy"]),
            touchMajorPx = floatOf(obj["tmj"]),
            touchMinorPx = floatOf(obj["tmn"]),
            holdMs = longOf(obj["hms"]),
            dragDistPx = floatOf(obj["dd"]),
            wasRetargeted = intOf(obj["rt"]) != 0,
            wasGapFallback = intOf(obj["gf"]) != 0,
            kbW = floatOf(obj["w"]),
            kbH = floatOf(obj["h"]),
            rowH = floatOf(obj["rh"]),
            density = floatOf(obj["d"]).coerceAtLeast(1f),
        )
    }

    /** Zero-dependency recursive-descent mini JSON parser for lab session JSONL lines. */
    private class MiniJsonParser(private val src: String) {
        private var pos = 0

        private fun skipWs() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        fun parseObject(): Map<String, Any?>? {
            skipWs()
            if (pos >= src.length || src[pos] != '{') return null
            pos++
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return map
            }
            while (pos < src.length) {
                skipWs()
                val key = parseString() ?: return null
                skipWs()
                if (pos >= src.length || src[pos] != ':') return null
                pos++
                val value = parseValue()
                map[key] = value
                skipWs()
                if (pos >= src.length) return null
                when (src[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> return null
                }
            }
            return null
        }

        private fun parseArray(): List<Any?>? {
            skipWs()
            if (pos >= src.length || src[pos] != '[') return null
            pos++
            val list = ArrayList<Any?>()
            skipWs()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return list
            }
            while (pos < src.length) {
                list.add(parseValue())
                skipWs()
                if (pos >= src.length) return null
                when (src[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> return null
                }
            }
            return null
        }

        private fun parseValue(): Any? {
            skipWs()
            if (pos >= src.length) return null
            return when (src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> if (src.startsWith("true", pos)) { pos += 4; true } else null
                'f' -> if (src.startsWith("false", pos)) { pos += 5; false } else null
                'n' -> if (src.startsWith("null", pos)) { pos += 4; null } else null
                else -> parseNumber()
            }
        }

        private fun parseString(): String? {
            skipWs()
            if (pos >= src.length || src[pos] != '"') return null
            pos++
            val sb = StringBuilder()
            while (pos < src.length) {
                val c = src[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) return null
                        when (val e = src[pos++]) {
                            '"', '\\', '/' -> sb.append(e)
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'u' -> {
                                if (pos + 4 > src.length) return null
                                val hex = src.substring(pos, pos + 4)
                                pos += 4
                                sb.append(hex.toInt(16).toChar())
                            }
                            else -> sb.append(e)
                        }
                    }
                    else -> sb.append(c)
                }
            }
            return null
        }

        private fun parseNumber(): Number? {
            val start = pos
            var isFloat = false
            if (pos < src.length && src[pos] == '-') pos++
            while (pos < src.length) {
                val c = src[pos]
                if (c in '0'..'9') {
                    pos++
                } else if (c == '.' || c == 'e' || c == 'E' || c == '+' || (c == '-' && pos > start)) {
                    isFloat = true
                    pos++
                } else {
                    break
                }
            }
            if (pos == start) return null
            val token = src.substring(start, pos)
            return if (isFloat) token.toDoubleOrNull() else token.toLongOrNull() ?: token.toDoubleOrNull()
        }
    }
}

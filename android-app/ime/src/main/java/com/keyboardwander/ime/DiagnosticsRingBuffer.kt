package com.keyboardwander.ime

import android.os.SystemClock

/**
 * Fixed-capacity zero-PII diagnostic ring buffer (64 KB ceiling).
 * Stores ONLY monotonic timestamps, session nonces, numeric event codes, and numeric args.
 * Architecturally incapable of recording keystrokes, text, readings, or audio.
 */
class DiagnosticsRingBuffer(private val capacity: Int = 1024) {
    private val tsMs = LongArray(capacity)
    private val nonces = LongArray(capacity)
    private val codes = IntArray(capacity)
    private val arg0s = IntArray(capacity)
    private val arg1s = IntArray(capacity)
    private var cursor = 0
    private var count = 0

    companion object {
        const val EVT_ENGINE_INIT_MS = 100
        const val EVT_ARMOR_TOGGLED = 101
        const val EVT_OPENCC_TOGGLED = 102
        const val EVT_VOICE_START = 200
        const val EVT_VOICE_TTFT_MS = 201
        const val EVT_VOICE_STOP = 202
        const val EVT_VOICE_ERROR = 203
        const val EVT_OFFLINE_AI_DIED = 204
        const val EVT_TRIM_MEMORY = 300
        const val EVT_EXT_LANG_FUSE = 400
    }

    @Synchronized
    fun record(code: Int, nonce: Long = 0L, arg0: Int = 0, arg1: Int = 0) {
        tsMs[cursor] = SystemClock.elapsedRealtime()
        nonces[cursor] = nonce
        codes[cursor] = code
        arg0s[cursor] = arg0
        arg1s[cursor] = arg1
        cursor = (cursor + 1) % capacity
        if (count < capacity) count++
    }

    @Synchronized
    fun dumpRecentJson(limit: Int = 64): String {
        val n = minOf(count, limit)
        val sb = StringBuilder(n * 48 + 4)
        sb.append('[')
        val start = (cursor - n + capacity) % capacity
        for (i in 0 until n) {
            val idx = (start + i) % capacity
            if (i > 0) sb.append(',')
            sb.append("{\"t\":").append(tsMs[idx])
                .append(",\"n\":").append(nonces[idx])
                .append(",\"c\":").append(codes[idx])
                .append(",\"a0\":").append(arg0s[idx])
                .append(",\"a1\":").append(arg1s[idx])
                .append('}')
        }
        sb.append(']')
        return sb.toString()
    }
}

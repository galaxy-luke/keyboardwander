package com.keyboardwander.multilingual

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Zero-copy read-only `MappedByteBuffer` reader for `FKDICT01` (`kind = 7`, `JA_KANJI`).
 *
 * Strictly Fail-Open: any corrupt header, wrong kind, out-of-bounds table/string offset,
 * or I/O error returns `null` / empty candidates without throwing.
 * Thread-safe concurrent reads via `buf.duplicate()`.
 */
class JaKanjiMmapReader private constructor(
    private val raf: RandomAccessFile,
    private val channel: FileChannel,
    private val mapped: ByteBuffer,
    private val table0Offset: Int,
    private val table0Count: Int,
    private val table1Offset: Int,
    private val table1Count: Int,
    private val strpoolOffset: Int,
    private val strpoolSize: Int,
) : JaKanjiLookup {

    private class PrefixHit(
        val sOff: Int,
        val sLen: Int,
        val cost: Int,
        val rowIdx: Int,
        val subIdx: Int,
    )

    @Volatile
    private var closed: Boolean = false

    override fun lookup(hiragana: String, exactLimit: Int, prefixLimit: Int): List<String> {
        if (closed || hiragana.isEmpty() || hiragana.length > 64) return emptyList()
        if (exactLimit <= 0 && prefixLimit <= 0) return emptyList()
        return runCatching {
            val dup = mapped.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            val target = hiragana.toByteArray(Charsets.UTF_8)
            val out = LinkedHashSet<String>()
            val tmp = ByteArray(256)

            // O(log N) binary search over strictly ascending UTF-8 readings in table0.
            var lo = 0
            var hi = table0Count - 1
            var exactIdx = -1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val cmp = compareReadingAt(dup, mid, target)
                when {
                    cmp == 0 -> {
                        exactIdx = mid
                        break
                    }
                    cmp < 0 -> lo = mid + 1
                    else -> hi = mid - 1
                }
            }

            if (exactIdx >= 0 && exactLimit > 0) {
                collectSurfaces(dup, exactIdx, exactLimit, tmp, out)
            }

            // Two-phase cost-ranked prefix completion for readings >= 2 chars
            // (e.g. ありが scans past higher-cost ありがた* conjugations to surface ありがとう first).
            if (hiragana.length >= 2 && prefixLimit > 0) {
                val startIdx = if (exactIdx >= 0) exactIdx + 1 else lo
                val endIdx = minOf(table0Count, startIdx + MAX_PREFIX_SCAN_ROWS)
                val prefixHits = ArrayList<PrefixHit>()
                for (i in startIdx until endIdx) {
                    if (!hasStrictPrefixAt(dup, i, target)) break
                    val rowOff = table0Offset + i * TABLE0_STRIDE
                    val entryStart = dup.getInt(rowOff + 4).toLong() and 0xFFFFFFFFL
                    val entryCount = dup.getShort(rowOff + 10).toInt() and 0xFFFF
                    if (entryCount <= 0 || entryStart + entryCount > table1Count.toLong()) continue
                    val take = minOf(entryCount, 2)
                    for (j in 0 until take) {
                        val t1Off = table1Offset + (entryStart.toInt() + j) * TABLE1_STRIDE
                        val sOff = dup.getInt(t1Off).toLong() and 0xFFFFFFFFL
                        val sLen = dup.getShort(t1Off + 4).toInt() and 0xFFFF
                        if (sLen <= 0 || sOff + sLen > strpoolSize.toLong()) continue
                        val cost = dup.getShort(t1Off + 6).toInt() and 0xFFFF
                        prefixHits.add(PrefixHit(sOff.toInt(), sLen, cost, i, j))
                    }
                }
                if (prefixHits.isNotEmpty()) {
                    prefixHits.sortWith(compareBy<PrefixHit>({ it.cost }, { it.rowIdx }, { it.subIdx }))
                    var addedPrefix = 0
                    for (hit in prefixHits) {
                        if (addedPrefix >= prefixLimit) break
                        val surface = decodeSurface(dup, hit.sOff, hit.sLen, tmp)
                        if (surface.isNotEmpty() && out.add(surface)) {
                            addedPrefix++
                        }
                    }
                }
            }

            out.toList()
        }.getOrDefault(emptyList())
    }

    override fun close() {
        closed = true
        runCatching { channel.close() }
        runCatching { raf.close() }
    }

    private fun compareReadingAt(buf: ByteBuffer, rowIdx: Int, target: ByteArray): Int {
        val rowOff = table0Offset + rowIdx * TABLE0_STRIDE
        val rOff = buf.getInt(rowOff).toLong() and 0xFFFFFFFFL
        val rLen = buf.getShort(rowOff + 8).toInt() and 0xFFFF
        if (rLen <= 0 || rOff + rLen > strpoolSize.toLong()) return -1
        val base = strpoolOffset + rOff.toInt()
        val minLen = minOf(rLen, target.size)
        for (i in 0 until minLen) {
            val a = buf.get(base + i).toInt() and 0xFF
            val b = target[i].toInt() and 0xFF
            if (a != b) return a - b
        }
        return rLen - target.size
    }

    private fun hasStrictPrefixAt(buf: ByteBuffer, rowIdx: Int, prefix: ByteArray): Boolean {
        val rowOff = table0Offset + rowIdx * TABLE0_STRIDE
        val rOff = buf.getInt(rowOff).toLong() and 0xFFFFFFFFL
        val rLen = buf.getShort(rowOff + 8).toInt() and 0xFFFF
        if (rLen <= prefix.size || rOff + rLen > strpoolSize.toLong()) return false
        val base = strpoolOffset + rOff.toInt()
        for (i in prefix.indices) {
            if (buf.get(base + i) != prefix[i]) return false
        }
        return true
    }

    private fun collectSurfaces(buf: ByteBuffer, rowIdx: Int, limit: Int, tmp: ByteArray, out: MutableSet<String>) {
        if (limit <= 0) return
        val rowOff = table0Offset + rowIdx * TABLE0_STRIDE
        val entryStart = buf.getInt(rowOff + 4).toLong() and 0xFFFFFFFFL
        val entryCount = buf.getShort(rowOff + 10).toInt() and 0xFFFF
        if (entryCount <= 0 || entryStart + entryCount > table1Count.toLong()) return
        val take = minOf(entryCount, limit)
        for (j in 0 until take) {
            val t1Off = table1Offset + (entryStart.toInt() + j) * TABLE1_STRIDE
            val sOff = buf.getInt(t1Off).toLong() and 0xFFFFFFFFL
            val sLen = buf.getShort(t1Off + 4).toInt() and 0xFFFF
            if (sLen <= 0 || sOff + sLen > strpoolSize.toLong()) continue
            val surface = decodeSurface(buf, sOff.toInt(), sLen, tmp)
            if (surface.isNotEmpty()) out.add(surface)
        }
    }

    private fun decodeSurface(buf: ByteBuffer, sOff: Int, sLen: Int, tmp: ByteArray): String {
        val abs = strpoolOffset + sOff
        return if (sLen <= tmp.size) {
            for (k in 0 until sLen) tmp[k] = buf.get(abs + k)
            String(tmp, 0, sLen, Charsets.UTF_8)
        } else {
            val big = ByteArray(sLen)
            for (k in 0 until sLen) big[k] = buf.get(abs + k)
            String(big, Charsets.UTF_8)
        }
    }

    companion object {
        const val HEADER_BYTES = 64
        const val FORMAT_VERSION = 1
        const val SUPPORTED_MAX_ABI_VERSION = 7
        const val FKDICT_KIND_JA_KANJI = 7
        const val TABLE0_STRIDE = 12
        const val TABLE1_STRIDE = 8
        const val MIN_FILE_BYTES = 64L
        const val MAX_FILE_BYTES = 32L * 1024L * 1024L
        const val MAX_ROWS = 2_000_000L
        private const val MAX_PREFIX_SCAN_ROWS = 512

        private val MAGIC = "FKDICT01".toByteArray(Charsets.US_ASCII)

        fun open(file: File): JaKanjiMmapReader? {
            if (!file.isFile) return null
            val size = file.length()
            if (size < MIN_FILE_BYTES || size > MAX_FILE_BYTES) return null

            var raf: RandomAccessFile? = null
            var channel: FileChannel? = null
            return try {
                raf = RandomAccessFile(file, "r")
                channel = raf.channel
                val mapped = channel.map(FileChannel.MapMode.READ_ONLY, 0L, size).order(ByteOrder.LITTLE_ENDIAN)

                for (i in MAGIC.indices) {
                    if (mapped.get(i) != MAGIC[i]) {
                        closeQuietly(channel, raf)
                        return null
                    }
                }
                val formatVersion = mapped.getInt(8)
                val minAbiVersion = mapped.getInt(12)
                val kind = mapped.getInt(16)
                val t0Off = mapped.getInt(24).toLong() and 0xFFFFFFFFL
                val t0Cnt = mapped.getInt(28).toLong() and 0xFFFFFFFFL
                val t1Off = mapped.getInt(32).toLong() and 0xFFFFFFFFL
                val t1Cnt = mapped.getInt(36).toLong() and 0xFFFFFFFFL
                val t2Cnt = mapped.getInt(44).toLong() and 0xFFFFFFFFL
                val spOff = mapped.getInt(48).toLong() and 0xFFFFFFFFL
                val spSize = mapped.getInt(52).toLong() and 0xFFFFFFFFL

                if (formatVersion != FORMAT_VERSION ||
                    minAbiVersion !in 1..SUPPORTED_MAX_ABI_VERSION ||
                    kind != FKDICT_KIND_JA_KANJI ||
                    t0Cnt !in 1L..MAX_ROWS ||
                    t1Cnt !in 1L..MAX_ROWS ||
                    t2Cnt != 0L ||
                    spSize <= 0L ||
                    t0Off < HEADER_BYTES || t0Off > size || (size - t0Off) / TABLE0_STRIDE < t0Cnt ||
                    t1Off < HEADER_BYTES || t1Off > size || (size - t1Off) / TABLE1_STRIDE < t1Cnt ||
                    spOff < HEADER_BYTES || spOff > size || (size - spOff) < spSize
                ) {
                    closeQuietly(channel, raf)
                    return null
                }

                // Sanity check first and last rows in table0 and table1.
                for (rowIdx in listOf(0, (t0Cnt - 1L).toInt())) {
                    val off = t0Off.toInt() + rowIdx * TABLE0_STRIDE
                    val rOff = mapped.getInt(off).toLong() and 0xFFFFFFFFL
                    val es = mapped.getInt(off + 4).toLong() and 0xFFFFFFFFL
                    val rLen = mapped.getShort(off + 8).toInt() and 0xFFFF
                    val ec = mapped.getShort(off + 10).toInt() and 0xFFFF
                    if (rLen <= 0 || ec <= 0 || rOff + rLen > spSize || es + ec > t1Cnt) {
                        closeQuietly(channel, raf)
                        return null
                    }
                }
                for (rowIdx in listOf(0, (t1Cnt - 1L).toInt())) {
                    val off = t1Off.toInt() + rowIdx * TABLE1_STRIDE
                    val sOff = mapped.getInt(off).toLong() and 0xFFFFFFFFL
                    val sLen = mapped.getShort(off + 4).toInt() and 0xFFFF
                    if (sLen <= 0 || sOff + sLen > spSize) {
                        closeQuietly(channel, raf)
                        return null
                    }
                }
                if (!isValidUtf8Slice(mapped, spOff.toInt(), spSize.toInt())) {
                    closeQuietly(channel, raf)
                    return null
                }

                JaKanjiMmapReader(
                    raf = raf,
                    channel = channel,
                    mapped = mapped,
                    table0Offset = t0Off.toInt(),
                    table0Count = t0Cnt.toInt(),
                    table1Offset = t1Off.toInt(),
                    table1Count = t1Cnt.toInt(),
                    strpoolOffset = spOff.toInt(),
                    strpoolSize = spSize.toInt(),
                )
            } catch (_: Throwable) {
                closeQuietly(channel, raf)
                null
            }
        }

        private fun isValidUtf8Slice(buf: ByteBuffer, offset: Int, length: Int): Boolean {
            var i = offset
            val end = offset + length
            while (i < end) {
                val b0 = buf.get(i).toInt() and 0xFF
                when {
                    b0 <= 0x7F -> i += 1
                    b0 in 0xC2..0xDF -> {
                        if (i + 1 >= end) return false
                        val b1 = buf.get(i + 1).toInt() and 0xFF
                        if ((b1 and 0xC0) != 0x80) return false
                        i += 2
                    }
                    b0 in 0xE0..0xEF -> {
                        if (i + 2 >= end) return false
                        val b1 = buf.get(i + 1).toInt() and 0xFF
                        val b2 = buf.get(i + 2).toInt() and 0xFF
                        if ((b1 and 0xC0) != 0x80 || (b2 and 0xC0) != 0x80) return false
                        if (b0 == 0xE0 && b1 < 0xA0) return false // overlong
                        if (b0 == 0xED && b1 >= 0xA0) return false // UTF-16 surrogate
                        i += 3
                    }
                    b0 in 0xF0..0xF4 -> {
                        if (i + 3 >= end) return false
                        val b1 = buf.get(i + 1).toInt() and 0xFF
                        val b2 = buf.get(i + 2).toInt() and 0xFF
                        val b3 = buf.get(i + 3).toInt() and 0xFF
                        if ((b1 and 0xC0) != 0x80 || (b2 and 0xC0) != 0x80 || (b3 and 0xC0) != 0x80) return false
                        if (b0 == 0xF0 && b1 < 0x90) return false // overlong
                        if (b0 == 0xF4 && b1 >= 0x90) return false // > U+10FFFF
                        i += 4
                    }
                    else -> return false
                }
            }
            return true
        }

        private fun closeQuietly(channel: FileChannel?, raf: RandomAccessFile?) {
            runCatching { channel?.close() }
            runCatching { raf?.close() }
        }
    }
}

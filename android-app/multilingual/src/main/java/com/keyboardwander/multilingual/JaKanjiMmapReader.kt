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

    private class DpResult(
        val candidates: List<String>,
        val totalCost: Long,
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
                val cmp = compareReadingSliceAt(dup, mid, target, 0, target.size)
                when {
                    cmp == 0 -> {
                        exactIdx = mid
                        break
                    }
                    cmp < 0 -> lo = mid + 1
                    else -> hi = mid - 1
                }
            }

            if (exactIdx >= 0) {
                if (exactLimit > 0) {
                    collectSurfaces(dup, exactIdx, exactLimit, tmp, out)
                }
                if (hiragana.length >= 2 && prefixLimit > 0) {
                    val prefixHits = scanPrefixHits(dup, exactIdx + 1, target)
                    appendPrefixHits(dup, prefixHits, prefixLimit, tmp, out)
                }
                return@runCatching out.toList()
            }

            // No exact reading hit: combine cost-ranked prefix completion with bounded DP sentence segmentation.
            val prefixHits = if (hiragana.length >= 2 && prefixLimit > 0) {
                scanPrefixHits(dup, lo, target)
            } else {
                emptyList()
            }
            val dpResult = if (hiragana.length in 2..MAX_DP_CHARS && exactLimit > 0) {
                segmentSentence(dup, hiragana, target, tmp)
            } else {
                null
            }

            val dpFirst = dpResult != null && (
                hiragana.length >= 4 ||
                    prefixHits.isEmpty() ||
                    dpResult.totalCost < prefixHits[0].cost.toLong() + DP_PRIORITY_MARGIN
                )

            if (dpFirst) {
                var added = 0
                for (c in dpResult.candidates) {
                    if (added >= exactLimit) break
                    if (out.add(c)) added++
                }
                appendPrefixHits(dup, prefixHits, prefixLimit, tmp, out)
            } else {
                appendPrefixHits(dup, prefixHits, prefixLimit, tmp, out)
                if (dpResult != null) {
                    var added = 0
                    for (c in dpResult.candidates) {
                        if (added >= exactLimit) break
                        if (out.add(c)) added++
                    }
                }
            }

            out.toList()
        }.getOrDefault(emptyList())
    }

    private fun scanPrefixHits(dup: ByteBuffer, startIdx: Int, target: ByteArray): List<PrefixHit> {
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
        }
        return prefixHits
    }

    private fun appendPrefixHits(
        dup: ByteBuffer,
        prefixHits: List<PrefixHit>,
        prefixLimit: Int,
        tmp: ByteArray,
        out: MutableSet<String>,
    ) {
        if (prefixLimit <= 0 || prefixHits.isEmpty()) return
        var addedPrefix = 0
        for (hit in prefixHits) {
            if (addedPrefix >= prefixLimit) break
            val surface = decodeSurface(dup, hit.sOff, hit.sLen, tmp)
            if (surface.isNotEmpty() && out.add(surface)) {
                addedPrefix++
            }
        }
    }

    private fun segmentSentence(
        buf: ByteBuffer,
        hiragana: String,
        target: ByteArray,
        tmp: ByteArray,
    ): DpResult? {
        val n = hiragana.length
        // Map UTF-16 char indices to UTF-8 byte offsets without allocating substrings.
        val byteOff = IntArray(n + 1)
        var bPos = 0
        for (i in 0 until n) {
            byteOff[i] = bPos
            val c = hiragana[i].code
            bPos += when {
                c <= 0x7F -> 1
                c <= 0x7FF -> 2
                c in 0xD800..0xDBFF -> 4
                c in 0xDC00..0xDFFF -> 0
                else -> 3
            }
        }
        byteOff[n] = target.size
        if (bPos != target.size) return null

        val inf = Long.MAX_VALUE / 4
        val dpCost = LongArray(n + 1) { inf }
        val prevIdx = IntArray(n + 1) { -1 }
        val segRow = IntArray(n + 1) { -1 }
        dpCost[0] = 0L

        for (i in 0 until n) {
            val baseCost = dpCost[i]
            if (baseCost >= Long.MAX_VALUE / 8) continue
            val maxLen = minOf(MAX_DP_WORD_LEN, n - i)
            val offI = byteOff[i]
            for (len in 1..maxLen) {
                val endIdx = i + len
                val sliceLen = byteOff[endIdx] - offI
                if (sliceLen <= 0) continue
                val rowIdx = findExactReadingSlice(buf, target, offI, sliceLen)
                if (rowIdx >= 0) {
                    val wordCost = readTopEntryCost(buf, rowIdx)
                    if (wordCost >= 0) {
                        val candCost = baseCost + wordCost.toLong() + SEGMENT_BOUNDARY_PENALTY
                        if (candCost < dpCost[endIdx]) {
                            dpCost[endIdx] = candCost
                            prevIdx[endIdx] = i
                            segRow[endIdx] = rowIdx
                        }
                    }
                }
            }
            // Single-char passthrough fallback keeps partial phrases convertible.
            val next = i + 1
            val passCost = baseCost + UNKNOWN_CHAR_COST + SEGMENT_BOUNDARY_PENALTY
            if (passCost < dpCost[next]) {
                dpCost[next] = passCost
                prevIdx[next] = i
                segRow[next] = -1
            }
        }

        if (prevIdx[n] < 0) return null

        // Backtrack segment spans [start, end, rowIdx].
        val segStarts = IntArray(n)
        val segEnds = IntArray(n)
        val segRows = IntArray(n)
        var segCount = 0
        var cur = n
        while (cur > 0) {
            val p = prevIdx[cur]
            if (p < 0) return null
            segStarts[segCount] = p
            segEnds[segCount] = cur
            segRows[segCount] = segRow[cur]
            segCount++
            cur = p
        }

        var matchedWords = 0
        var matchedChars = 0
        var maxMatchedLen = 0
        val primarySb = StringBuilder(n)
        var altSegPos = -1
        for (k in segCount - 1 downTo 0) {
            val s = segStarts[k]
            val e = segEnds[k]
            val r = segRows[k]
            val spanLen = e - s
            if (r >= 0) {
                matchedWords++
                matchedChars += spanLen
                if (spanLen > maxMatchedLen) maxMatchedLen = spanLen
                val surface = readEntrySurface(buf, r, 0, tmp)
                primarySb.append(if (surface.isNotEmpty()) surface else hiragana.substring(s, e))
                if (altSegPos < 0 && spanLen >= 2 && readEntryCount(buf, r) >= 2) {
                    altSegPos = k
                }
            } else {
                primarySb.append(hiragana, s, e)
            }
        }

        val primarySentence = primarySb.toString()
        if (matchedWords == 0 ||
            matchedChars < (n + 1) / 2 ||
            (matchedWords < 2 && maxMatchedLen < 2) ||
            primarySentence == hiragana
        ) {
            return null
        }

        val results = ArrayList<String>(2)
        results.add(primarySentence)

        if (altSegPos >= 0) {
            val altSb = StringBuilder(n)
            for (k in segCount - 1 downTo 0) {
                val s = segStarts[k]
                val e = segEnds[k]
                val r = segRows[k]
                if (r >= 0) {
                    val subIdx = if (k == altSegPos) 1 else 0
                    val surface = readEntrySurface(buf, r, subIdx, tmp)
                    altSb.append(if (surface.isNotEmpty()) surface else hiragana.substring(s, e))
                } else {
                    altSb.append(hiragana, s, e)
                }
            }
            val altSentence = altSb.toString()
            if (altSentence.isNotEmpty() && altSentence != hiragana && altSentence != primarySentence) {
                results.add(altSentence)
            }
        }

        return DpResult(results, dpCost[n])
    }

    private fun findExactReadingSlice(buf: ByteBuffer, target: ByteArray, sliceOff: Int, sliceLen: Int): Int {
        var lo = 0
        var hi = table0Count - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val cmp = compareReadingSliceAt(buf, mid, target, sliceOff, sliceLen)
            when {
                cmp == 0 -> return mid
                cmp < 0 -> lo = mid + 1
                else -> hi = mid - 1
            }
        }
        return -1
    }

    private fun readEntryCount(buf: ByteBuffer, rowIdx: Int): Int {
        val rowOff = table0Offset + rowIdx * TABLE0_STRIDE
        return buf.getShort(rowOff + 10).toInt() and 0xFFFF
    }

    private fun readTopEntryCost(buf: ByteBuffer, rowIdx: Int): Int {
        val rowOff = table0Offset + rowIdx * TABLE0_STRIDE
        val entryStart = buf.getInt(rowOff + 4).toLong() and 0xFFFFFFFFL
        val entryCount = buf.getShort(rowOff + 10).toInt() and 0xFFFF
        if (entryCount <= 0 || entryStart + entryCount > table1Count.toLong()) return -1
        val t1Off = table1Offset + entryStart.toInt() * TABLE1_STRIDE
        return buf.getShort(t1Off + 6).toInt() and 0xFFFF
    }

    private fun readEntrySurface(buf: ByteBuffer, rowIdx: Int, subIdx: Int, tmp: ByteArray): String {
        val rowOff = table0Offset + rowIdx * TABLE0_STRIDE
        val entryStart = buf.getInt(rowOff + 4).toLong() and 0xFFFFFFFFL
        val entryCount = buf.getShort(rowOff + 10).toInt() and 0xFFFF
        if (subIdx < 0 || subIdx >= entryCount || entryStart + entryCount > table1Count.toLong()) return ""
        val t1Off = table1Offset + (entryStart.toInt() + subIdx) * TABLE1_STRIDE
        val sOff = buf.getInt(t1Off).toLong() and 0xFFFFFFFFL
        val sLen = buf.getShort(t1Off + 4).toInt() and 0xFFFF
        if (sLen <= 0 || sOff + sLen > strpoolSize.toLong()) return ""
        return decodeSurface(buf, sOff.toInt(), sLen, tmp)
    }

    override fun close() {
        closed = true
        runCatching { channel.close() }
        runCatching { raf.close() }
    }

    private fun compareReadingSliceAt(
        buf: ByteBuffer,
        rowIdx: Int,
        target: ByteArray,
        sliceOff: Int,
        sliceLen: Int,
    ): Int {
        val rowOff = table0Offset + rowIdx * TABLE0_STRIDE
        val rOff = buf.getInt(rowOff).toLong() and 0xFFFFFFFFL
        val rLen = buf.getShort(rowOff + 8).toInt() and 0xFFFF
        if (rLen <= 0 || rOff + rLen > strpoolSize.toLong()) return -1
        val base = strpoolOffset + rOff.toInt()
        val minLen = minOf(rLen, sliceLen)
        for (i in 0 until minLen) {
            val a = buf.get(base + i).toInt() and 0xFF
            val b = target[sliceOff + i].toInt() and 0xFF
            if (a != b) return a - b
        }
        return rLen - sliceLen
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
        private const val MAX_DP_CHARS = 32
        private const val MAX_DP_WORD_LEN = 12
        private const val SEGMENT_BOUNDARY_PENALTY = 1500L
        private const val UNKNOWN_CHAR_COST = 16000L
        private const val DP_PRIORITY_MARGIN = 2500L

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

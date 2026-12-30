package com.keyboardwander.multilingual

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class JaKanjiMmapReaderTest {

    private fun align64(n: Int): Int = (n + 63) and 63.inv()

    private fun buildDictBytes(
        entries: List<Triple<String, String, Int>>,
        kind: Int = 7,
        minAbi: Int = 7,
        magic: String = "FKDICT01",
    ): ByteArray {
        val grouped = entries.groupBy { it.first }
        val sortedReadings = grouped.keys.sortedWith { a, b ->
            val ab = a.toByteArray(Charsets.UTF_8)
            val bb = b.toByteArray(Charsets.UTF_8)
            val len = minOf(ab.size, bb.size)
            for (i in 0 until len) {
                val d = (ab[i].toInt() and 0xFF) - (bb[i].toInt() and 0xFF)
                if (d != 0) return@sortedWith d
            }
            ab.size - bb.size
        }

        val strpool = ByteArrayOutputStream()
        val cache = HashMap<String, Pair<Int, Int>>()
        fun intern(s: String): Pair<Int, Int> {
            cache[s]?.let { return it }
            val b = s.toByteArray(Charsets.UTF_8)
            val off = strpool.size()
            strpool.write(b)
            return (off to b.size).also { cache[s] = it }
        }

        val t0 = ByteBuffer.allocate(sortedReadings.size * 12).order(ByteOrder.LITTLE_ENDIAN)
        val t1List = ArrayList<Triple<Int, Int, Int>>()
        var cursor = 0
        for (reading in sortedReadings) {
            val (rOff, rLen) = intern(reading)
            val surfaces = grouped[reading]!!.sortedBy { it.third }
            t0.putInt(rOff)
            t0.putInt(cursor)
            t0.putShort(rLen.toShort())
            t0.putShort(surfaces.size.toShort())
            for ((_, surface, cost) in surfaces) {
                val (sOff, sLen) = intern(surface)
                t1List.add(Triple(sOff, sLen, cost))
            }
            cursor += surfaces.size
        }
        val t1 = ByteBuffer.allocate(t1List.size * 8).order(ByteOrder.LITTLE_ENDIAN)
        for ((sOff, sLen, cost) in t1List) {
            t1.putInt(sOff)
            t1.putShort(sLen.toShort())
            t1.putShort(cost.toShort())
        }

        val spBytes = strpool.toByteArray()
        val t0Off = 64
        val t1Off = align64(t0Off + t0.capacity())
        val spOff = align64(t1Off + t1.capacity())
        val payload = ByteArrayOutputStream()
        payload.write(t0.array())
        payload.write(ByteArray(t1Off - (t0Off + t0.capacity())))
        payload.write(t1.array())
        payload.write(ByteArray(spOff - (t1Off + t1.capacity())))
        payload.write(spBytes)
        val payloadBytes = payload.toByteArray()
        val sha8 = MessageDigest.getInstance("SHA-256").digest(payloadBytes).copyOfRange(0, 8)

        val hdr = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)
        hdr.put(magic.toByteArray(Charsets.US_ASCII).copyOf(8))
        hdr.putInt(1)
        hdr.putInt(minAbi)
        hdr.putInt(kind)
        hdr.putInt(0)
        hdr.putInt(t0Off)
        hdr.putInt(sortedReadings.size)
        hdr.putInt(t1Off)
        hdr.putInt(t1List.size)
        hdr.putInt(0)
        hdr.putInt(0)
        hdr.putInt(spOff)
        hdr.putInt(spBytes.size)
        hdr.put(sha8)
        return hdr.array() + payloadBytes
    }

    private val sampleEntries = listOf(
        Triple("ありがとう", "ありがとう", 2500),
        Triple("ありがとう", "有難う", 3800),
        Triple("ありったけ", "有ったけ", 5000),
        Triple("こーひー", "コーヒー", 2700),
        Triple("にほん", "日本", 2100),
        Triple("にほんご", "ニホンゴ", 4200),
        Triple("にほんご", "日本語", 2800),
        Triple("らーめん", "ラーメン", 2600),
    )

    @Test
    fun openAndLookup_returnsCostOrderedExactAndPrefixCandidates() {
        val dir = Files.createTempDirectory("kw_ja_mmap").toFile()
        try {
            val file = File(dir, "lang_ja_kanji.fkdict").apply { writeBytes(buildDictBytes(sampleEntries)) }
            val reader = JaKanjiMmapReader.open(file)
            assertNotNull(reader)
            reader!!
            try {
                assertEquals(listOf("日本語", "ニホンゴ"), reader.lookup("にほんご", exactLimit = 12, prefixLimit = 0))
                assertEquals(listOf("日本", "日本語", "ニホンゴ"), reader.lookup("にほん", exactLimit = 12, prefixLimit = 4))
                assertEquals(listOf("ありがとう", "有難う"), reader.lookup("ありが", exactLimit = 12, prefixLimit = 4))
                assertEquals(listOf("ラーメン"), reader.lookup("らーめん"))
                assertEquals(listOf("コーヒー"), reader.lookup("こーひー"))
                assertTrue(reader.lookup("そんざいしない").isEmpty())
            } finally {
                reader.close()
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun open_rejectsCorruptUtf8InStrpool() {
        val dir = Files.createTempDirectory("kw_ja_bad_utf8").toFile()
        try {
            val bytes = buildDictBytes(sampleEntries).copyOf()
            val spOff = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(48)
            bytes[spOff] = 0xFF.toByte()
            val badFile = File(dir, "bad_utf8.fkdict").apply { writeBytes(bytes) }
            assertNull(JaKanjiMmapReader.open(badFile))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun open_rejectsBadMagicKindAbiAndBounds() {
        val dir = Files.createTempDirectory("kw_ja_bad").toFile()
        try {
            assertNull(JaKanjiMmapReader.open(File(dir, "missing.fkdict")))

            val tiny = File(dir, "tiny.fkdict").apply { writeBytes(ByteArray(32)) }
            assertNull(JaKanjiMmapReader.open(tiny))

            val badMagic = File(dir, "bad_magic.fkdict").apply { writeBytes(buildDictBytes(sampleEntries, magic = "BADMAGIC")) }
            assertNull(JaKanjiMmapReader.open(badMagic))

            val badKind = File(dir, "bad_kind.fkdict").apply { writeBytes(buildDictBytes(sampleEntries, kind = 5)) }
            assertNull(JaKanjiMmapReader.open(badKind))

            val futureAbi = File(dir, "bad_abi.fkdict").apply { writeBytes(buildDictBytes(sampleEntries, minAbi = 99)) }
            assertNull(JaKanjiMmapReader.open(futureAbi))

            val oob = buildDictBytes(sampleEntries).copyOf()
            ByteBuffer.wrap(oob).order(ByteOrder.LITTLE_ENDIAN).putInt(48, oob.size + 64)
            val oobFile = File(dir, "oob.fkdict").apply { writeBytes(oob) }
            assertNull(JaKanjiMmapReader.open(oobFile))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun lookup_afterCloseReturnsEmpty() {
        val dir = Files.createTempDirectory("kw_ja_close").toFile()
        try {
            val file = File(dir, "lang_ja_kanji.fkdict").apply { writeBytes(buildDictBytes(sampleEntries)) }
            val reader = JaKanjiMmapReader.open(file)!!
            assertEquals(listOf("ラーメン"), reader.lookup("らーめん"))
            reader.close()
            assertTrue(reader.lookup("らーめん").isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun lookup_singleCharSkipsPrefixCompletion_andRespectsLimits() {
        val dir = Files.createTempDirectory("kw_ja_limits").toFile()
        try {
            val file = File(dir, "lang_ja_kanji.fkdict").apply { writeBytes(buildDictBytes(sampleEntries)) }
            val reader = JaKanjiMmapReader.open(file)!!
            try {
                assertTrue(reader.lookup("あ", exactLimit = 12, prefixLimit = 4).isEmpty())
                assertEquals(listOf("日本語"), reader.lookup("にほんご", exactLimit = 1, prefixLimit = 0))
                assertTrue(reader.lookup("").isEmpty())
                assertTrue(reader.lookup("あ".repeat(65)).isEmpty())
            } finally {
                reader.close()
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun lookup_prefixCompletionRanksByLowestCostAcrossLexicographicalRows() {
        val dir = Files.createTempDirectory("kw_ja_cost_prefix").toFile()
        try {
            val entries = ArrayList<Triple<String, String, Int>>()
            // 25 higher-cost readings starting with ありがた* sort strictly BEFORE ありがとう in UTF-8.
            for (i in 0 until 25) {
                val suffix = ('あ' + (i % 20))
                entries.add(Triple("ありがた$suffix", "有り難た$i", 7000 + i))
            }
            entries.add(Triple("ありがとう", "ありがとう", 384))
            entries.add(Triple("ありがとう", "有り難う", 1149))
            entries.add(Triple("ありがとうございます", "ありがとうございます", 920))

            val file = File(dir, "lang_ja_kanji.fkdict").apply { writeBytes(buildDictBytes(entries)) }
            val reader = JaKanjiMmapReader.open(file)!!
            try {
                val hits = reader.lookup("ありが", exactLimit = 12, prefixLimit = 4)
                assertEquals(4, hits.size)
                assertEquals(
                    listOf("ありがとう", "ありがとうございます", "有り難う", "有り難た0"),
                    hits,
                )
            } finally {
                reader.close()
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun lookup_isThreadSafeUnderConcurrentReads() {
        val dir = Files.createTempDirectory("kw_ja_conc").toFile()
        try {
            val file = File(dir, "lang_ja_kanji.fkdict").apply { writeBytes(buildDictBytes(sampleEntries)) }
            val reader = JaKanjiMmapReader.open(file)!!
            try {
                val pool = Executors.newFixedThreadPool(4)
                val errors = ArrayList<Throwable>()
                val lock = Any()
                for (t in 0 until 4) {
                    pool.execute {
                        try {
                            repeat(200) {
                                val res = reader.lookup("にほんご")
                                if (res != listOf("日本語", "ニホンゴ")) {
                                    error("Unexpected concurrent result: $res")
                                }
                            }
                        } catch (e: Throwable) {
                            synchronized(lock) { errors.add(e) }
                        }
                    }
                }
                pool.shutdown()
                assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS))
                assertTrue("Concurrent errors: $errors", errors.isEmpty())
            } finally {
                reader.close()
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}

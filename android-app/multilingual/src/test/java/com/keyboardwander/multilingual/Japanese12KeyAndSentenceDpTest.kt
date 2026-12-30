package com.keyboardwander.multilingual

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.security.MessageDigest

class Japanese12KeyAndSentenceDpTest {

    private fun align64(n: Int): Int = (n + 63) and 63.inv()

    private fun buildDictBytes(entries: List<Triple<String, String, Int>>): ByteArray {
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
        hdr.put("FKDICT01".toByteArray(Charsets.US_ASCII))
        hdr.putInt(1)
        hdr.putInt(7)
        hdr.putInt(7)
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

    @Test
    fun kanaComposer_pureFlickDakutenSmallKanaLongVowelAndPunct() {
        val c = JapaneseKanaComposer()
        assertEquals("あ", c.onChar('あ'.code).composingText)
        assertEquals("ああ", c.onChar('あ'.code).composingText)
        c.onBackspace()
        assertEquals("ぁ", c.onChar(JapaneseKanaComposer.DAKUTEN_CYCLE_CODE).composingText)
        assertEquals("あ", c.onChar(JapaneseKanaComposer.DAKUTEN_CYCLE_CODE).composingText)

        // う → ぅ → ゔ → う
        c.reset()
        c.onChar('う'.code)
        assertEquals("ぅ", c.onChar(JapaneseKanaComposer.DAKUTEN_CYCLE_CODE).composingText)
        assertEquals("ゔ", c.onChar(JapaneseKanaComposer.DAKUTEN_CYCLE_CODE).composingText)
        assertEquals("う", c.onChar(JapaneseKanaComposer.DAKUTEN_CYCLE_CODE).composingText)

        // か ↔ が, は → ば → ぱ → は, つ → っ → づ → つ
        c.reset()
        c.onChar('か'.code)
        assertEquals("が", c.onChar(JapaneseKanaComposer.DAKUTEN_CYCLE_CODE).composingText)
        assertEquals("か", c.onChar(JapaneseKanaComposer.DAKUTEN_CYCLE_CODE).composingText)
        c.onChar('は'.code)
        assertEquals("かば", c.onChar(JapaneseKanaComposer.DAKUTEN_CYCLE_CODE).composingText)
        assertEquals("かぱ", c.onChar(JapaneseKanaComposer.DAKUTEN_CYCLE_CODE).composingText)
        assertEquals("かは", c.onChar(JapaneseKanaComposer.DAKUTEN_CYCLE_CODE).composingText)
        c.onChar('つ'.code)
        assertEquals("かはっ", c.onChar(JapaneseKanaComposer.DAKUTEN_CYCLE_CODE).composingText)
        assertEquals("かはづ", c.onChar(JapaneseKanaComposer.DAKUTEN_CYCLE_CODE).composingText)
        assertEquals("かはつ", c.onChar(JapaneseKanaComposer.DAKUTEN_CYCLE_CODE).composingText)

        // Long vowel mark stays inside composing and yields Katakana candidate.
        c.reset()
        for (ch in "らーめん") c.onChar(ch.code)
        assertEquals(listOf("らーめん", "ラーメン"), c.onChar('ー'.code).let { c.onBackspace().candidates })
        assertEquals("らーめん。", c.onChar('。'.code).commitText)
        assertFalse(c.hasComposing)
    }

    @Test
    fun japanese12KeyLayout_coversAll46BasicKanaAndControls() {
        val rows = Japanese12KeyLayout.buildRows(ExtLayoutRequest(ExtShiftState.OFF, showGlobeKey = false))
        assertEquals(4, rows.size)
        for (r in rows) assertEquals(5, r.size)
        val reachable = LinkedHashSet<String>()
        for (cell in rows.flatten()) {
            if (cell.kind == ExtKeyKind.CHAR) {
                reachable.add(cell.label)
                if (cell.flickLeftLiteral.isNotEmpty()) reachable.add(cell.flickLeftLiteral)
                if (cell.flickUpLiteral.isNotEmpty()) reachable.add(cell.flickUpLiteral)
                if (cell.flickRightLiteral.isNotEmpty()) reachable.add(cell.flickRightLiteral)
                if (cell.flickDownLiteral.isNotEmpty()) reachable.add(cell.flickDownLiteral)
            }
        }
        val expected46 = "あいうえおかきくけこさしすせそたちつてとなにぬねのはひふへほまみむめもやゆよらりるれろわをん"
        for (ch in expected46) {
            assertTrue("Missing kana $ch in 12-key layout", ch.toString() in reachable)
        }
        assertTrue(rows.flatten().any { it.label == "゛゜小" })
        assertTrue(rows.flatten().any { it.kind == ExtKeyKind.SYMBOLS })
        assertEquals("゛゜小", rows[2][0].label)
        assertEquals(ExtKeyKind.SYMBOLS, rows[3][1].kind)
        assertTrue(rows.flatten().any { it.kind == ExtKeyKind.MODE_TOGGLE && it.label == "あ/中" })
        assertTrue(rows.flatten().any { it.kind == ExtKeyKind.LITERAL && it.literal == "、" })
        assertTrue(rows.flatten().any { it.kind == ExtKeyKind.SPACE })
        assertTrue(rows.flatten().any { it.kind == ExtKeyKind.ENTER })

        val withGlobe = Japanese12KeyLayout.buildRows(ExtLayoutRequest(ExtShiftState.OFF, showGlobeKey = true))
        assertEquals(ExtKeyKind.GLOBE, withGlobe[0][0].kind)
    }

    @Test
    fun allMultilingualLayouts_neverPlaceSymbolsCrossFlickInLeftmostColumn() {
        for (spec in LanguageRegistry.PROFILES) {
            for (showGlobe in listOf(false, true)) {
                for (withNumRow in listOf(false, true)) {
                    val rows = spec.layoutFactory(
                        ExtLayoutRequest(
                            shiftState = ExtShiftState.OFF,
                            withNumberRow = withNumRow,
                            showGlobeKey = showGlobe,
                        ),
                    )
                    for ((rowIdx, row) in rows.withIndex()) {
                        assertFalse(
                            "Layout ${spec.id} row $rowIdx places SYMBOLS cross-flick at column 0 (showGlobe=$showGlobe, withNumRow=$withNumRow)",
                            row.firstOrNull()?.kind == ExtKeyKind.SYMBOLS,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun dpSentenceConversion_handlesMultiWordAndProtectsShortPrefixAndExactHits() {
        val dir = Files.createTempDirectory("kw_ja_dp").toFile()
        try {
            val entries = listOf(
                Triple("あり", "有り", 3000),
                Triple("ありがとう", "ありがとう", 384),
                Triple("いい", "良い", 2000),
                Triple("が", "が", 1000),
                Triple("きょう", "今日", 2100),
                Triple("てんき", "天気", 2200),
                Triple("にほんご", "日本語", 2300),
                Triple("は", "は", 1000),
                Triple("べんきょう", "勉強", 2400),
                Triple("を", "を", 1000),
            )
            val file = File(dir, "lang_ja_kanji.fkdict").apply { writeBytes(buildDictBytes(entries)) }
            val reader = JaKanjiMmapReader.open(file)!!
            try {
                assertEquals("今日は", reader.lookup("きょうは").first())
                assertEquals("日本語を勉強", reader.lookup("にほんごをべんきょう").first())
                // Short unfinished prefix keeps lowest-cost completion ahead of choppy 2-word DP.
                assertEquals("ありがとう", reader.lookup("ありが").first())
                // Exact hit skips DP completely.
                assertEquals(listOf("日本語"), reader.lookup("にほんご"))
                // >32-char reading safely skips DP without throwing.
                assertTrue(reader.lookup("あ".repeat(40)).isEmpty())
            } finally {
                reader.close()
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun dpSentenceConversion_returnsAltSentenceDpFirstAndPassthroughFallback() {
        val dir = Files.createTempDirectory("kw_ja_dp_ext").toFile()
        try {
            val entries = listOf(
                Triple("あした", "明日", 1800),
                Triple("あした", "あした", 2500),
                Triple("は", "は", 1000),
                Triple("はれ", "晴れ", 1900),
                Triple("はれ", "腫れ", 2600),
                Triple("きょうははれたいいひ", "今日は晴れたいい日", 9500),
                Triple("が", "が", 1000),
                Triple("で", "で", 1000),
                Triple("にほん", "日本", 1800),
                Triple("にほんでくらす", "日本で暮らす", 12000),
            )
            val file = File(dir, "lang_ja_kanji.fkdict").apply { writeBytes(buildDictBytes(entries)) }
            val reader = JaKanjiMmapReader.open(file)!!
            try {
                // Alt sentence picks the 2nd surface of the first 2+ char multi-entry segment.
                val results = reader.lookup("あしたははれ")
                assertEquals("明日は晴れ", results.first())
                assertTrue("Expected altSentence in $results", "あしたは晴れ" in results)

                // No exact hit + length >= 4 + high-cost prefix still places DP sentence conversion first.
                val dpFirstResults = reader.lookup("にほんで")
                assertEquals("日本で", dpFirstResults.first())
                assertTrue("Expected prefix hit after DP in $dpFirstResults", "日本で暮らす" in dpFirstResults)

                // Single-char passthrough preserves unmatched char when matchedChars >= (n+1)/2.
                val passthrough = reader.lookup("にほんX")
                assertEquals("日本X", passthrough.first())
            } finally {
                reader.close()
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}

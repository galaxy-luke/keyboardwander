package com.keyboardwander.settings

import com.keyboardwander.ipc.EncryptedUserDb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ExternalDictImporterTest {

    private val mockReadings = mapOf(
        "鍵" to "ㄐㄧㄢˋ",
        "盤" to "ㄆㄢˊ",
        "漫" to "ㄇㄢˋ",
        "遊" to "ㄧㄡˊ",
        "人" to "ㄖㄣˊ",
        "工" to "ㄍㄨㄥ",
        "智" to "ㄓˋ",
        "慧" to "ㄏㄨㄟˋ",
        "台" to "ㄊㄞˊ",
        "積" to "ㄐㄧ",
        "電" to "ㄉㄧㄢˋ",
        "好" to "ㄏㄠˇ",
        "你" to "ㄋㄧˇ",
        "的" to "ㄉㄜ˙",
    )

    private fun lookup(ch: String): String = mockReadings[ch].orEmpty()

    private fun buildZip(entries: List<Pair<String, ByteArray>>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, bytes) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    @Test
    fun parseKwCsv_handlesHeaderQuotesNeutralToneAndShortcuts() {
        val csv = """
            # kw-dict-v1
            type,word,reading,weight,group
            phrase,鍵盤漫遊,ㄐㄧㄢˋ ㄆㄢˊ ㄇㄢˋ 一ㄡˊ,150,zh_tw
            phrase,好的,ㄏㄠˇ ˙ㄉㄜ,40,zh_tw
            phrase,人工智慧,,10,zh_tw
            shortcut,"台北市, 信義區市府路1號",addr,,all
        """.trimIndent()

        val res = ExternalDictImporter.parseBytes(csv.toByteArray(Charsets.UTF_8), "my.csv", ::lookup)
        assertTrue(res is ExternalDictImporter.ParseResult.Success)
        val p = (res as ExternalDictImporter.ParseResult.Success).preview
        assertEquals(ExternalDictImporter.FORMAT_KW_CSV, p.detectedFormat)
        assertEquals(3, p.phrases.size)
        assertEquals("ㄐㄧㄢˋ-ㄆㄢˊ-ㄇㄢˋ-ㄧㄡˊ", p.phrases[0].reading)
        assertEquals(150, p.phrases[0].weight)
        assertEquals("ㄏㄠˇ-ㄉㄜ˙", p.phrases[1].reading)
        assertEquals("ㄖㄣˊ-ㄍㄨㄥ-ㄓˋ-ㄏㄨㄟˋ", p.phrases[2].reading)
        assertEquals(1, p.autoReadingCount)
        assertEquals(1, p.shortcuts.size)
        assertEquals("addr", p.shortcuts[0].trigger)
        assertEquals("台北市, 信義區市府路1號", p.shortcuts[0].expansion)
        assertEquals(EncryptedUserDb.GROUP_ALL, p.shortcuts[0].group)
    }

    @Test
    fun parseKwJson_roundTripsAndRejectsInvalidVersion() {
        val json = """
            {
              "format": "keyboard-wander-dict",
              "version": 1,
              "phrases": [
                { "word": "鍵盤漫遊", "reading": "ㄐㄧㄢˋ-ㄆㄢˊ-ㄇㄢˋ-ㄧㄡˊ", "weight": 200 }
              ],
              "shortcuts": [
                { "trigger": "mail", "expansion": "a\"b\\c@example.com", "group": "en" }
              ]
            }
        """.trimIndent()

        val ok = ExternalDictImporter.parseBytes(json.toByteArray(Charsets.UTF_8), "dict.json", ::lookup)
        assertTrue(ok is ExternalDictImporter.ParseResult.Success)
        val p = (ok as ExternalDictImporter.ParseResult.Success).preview
        assertEquals(ExternalDictImporter.FORMAT_KW_JSON, p.detectedFormat)
        assertEquals(1, p.phrases.size)
        assertEquals(200, p.phrases[0].weight)
        assertEquals(1, p.shortcuts.size)
        assertEquals("a\"b\\c@example.com", p.shortcuts[0].expansion)
        assertEquals(EncryptedUserDb.GROUP_EN, p.shortcuts[0].group)

        val badVer = """{"format":"keyboard-wander-dict","version":2,"phrases":[]}"""
        val fail = ExternalDictImporter.parseBytes(badVer.toByteArray(Charsets.UTF_8), "dict.json")
        assertTrue(fail is ExternalDictImporter.ParseResult.Failure)
    }

    @Test
    fun parsePlainText_supportsChewingNatureMcBopomofoAndMsBopomofo() {
        // Chewing user_dict.csv: word,reading,boost
        val chewing = "鍵盤漫遊,ㄐㄧㄢˋ ㄆㄢˊ ㄇㄢˋ ㄧㄡˊ,5\n好的,ㄏㄠˇ ㄉㄜ˙,0\n"
        val rChewing = ExternalDictImporter.parseBytes(chewing.toByteArray(Charsets.UTF_8), "user_dict.csv")
        assertTrue(rChewing is ExternalDictImporter.ParseResult.Success)
        val pChewing = (rChewing as ExternalDictImporter.ParseResult.Success).preview
        assertEquals(2, pChewing.phrases.size)
        assertEquals("ㄐㄧㄢˋ-ㄆㄢˊ-ㄇㄢˋ-ㄧㄡˊ", pChewing.phrases[0].reading)
        assertEquals(5, pChewing.phrases[0].weight)
        assertEquals(100, pChewing.phrases[1].weight)

        // Nature CSV: word,freq,reading AND word-only with auto-reading
        val nature = "中文字詞,使用次數,注音\n台積電,88,ㄊㄞˊ ㄐㄧ ㄉㄧㄢˋ\n人工智慧\n"
        val rNature = ExternalDictImporter.parseBytes(nature.toByteArray(Charsets.UTF_8), "nature.csv", ::lookup)
        assertTrue(rNature is ExternalDictImporter.ParseResult.Success)
        val pNature = (rNature as ExternalDictImporter.ParseResult.Success).preview
        assertEquals(2, pNature.phrases.size)
        assertEquals("台積電", pNature.phrases[0].phrase)
        assertEquals(88, pNature.phrases[0].weight)
        assertEquals("ㄖㄣˊ-ㄍㄨㄥ-ㄓˋ-ㄏㄨㄟˋ", pNature.phrases[1].reading)

        // McBopomofo data.txt format: reading word score
        val mcb = "# comment\nㄐㄧㄢˋ-ㄆㄢˊ-ㄇㄢˋ-ㄧㄡˊ 鍵盤漫遊 -3.5\n"
        val rMcb = ExternalDictImporter.parseBytes(mcb.toByteArray(Charsets.UTF_8), "data.txt")
        assertTrue(rMcb is ExternalDictImporter.ParseResult.Success)
        val pMcb = (rMcb as ExternalDictImporter.ParseResult.Success).preview
        assertEquals(1, pMcb.phrases.size)
        assertEquals("鍵盤漫遊", pMcb.phrases[0].phrase)
        assertEquals("ㄐㄧㄢˋ-ㄆㄢˊ-ㄇㄢˋ-ㄧㄡˊ", pMcb.phrases[0].reading)

        // MS Bopomofo / space-separated txt: word syl1 syl2
        val msTxt = "台積電 ㄊㄞˊ ㄐㄧ ㄉㄧㄢˋ\n"
        val rMs = ExternalDictImporter.parseBytes(msTxt.toByteArray(Charsets.UTF_8), "ms.txt")
        assertTrue(rMs is ExternalDictImporter.ParseResult.Success)
        assertEquals("ㄊㄞˊ-ㄐㄧ-ㄉㄧㄢˋ", (rMs as ExternalDictImporter.ParseResult.Success).preview.phrases[0].reading)
    }

    @Test
    fun parseRime_handlesYamlAndUserdbAndSkipsPinyinCleanly() {
        val yaml = """
            ---
            name: my_custom
            version: "1.0"
            ...
            鍵盤漫遊	ㄐㄧㄢˋ ㄆㄢˊ ㄇㄢˋ ㄧㄡˊ	50
            世界	shi jie	20
        """.trimIndent()
        val rYaml = ExternalDictImporter.parseBytes(yaml.toByteArray(Charsets.UTF_8), "my.dict.yaml")
        assertTrue(rYaml is ExternalDictImporter.ParseResult.Success)
        val pYaml = (rYaml as ExternalDictImporter.ParseResult.Success).preview
        assertEquals(ExternalDictImporter.FORMAT_RIME_YAML, pYaml.detectedFormat)
        assertEquals(1, pYaml.phrases.size)
        assertEquals(1, pYaml.skippedCount)
        assertTrue(pYaml.warnings.any { it.contains("拼音") })

        val userdb = "# Rime user dictionary\nㄊㄞˊ ㄐㄧ ㄉㄧㄢˋ\t台積電\tc=12 d=1.0 t=1\nnihao\t你好\tc=5\n"
        val rUdb = ExternalDictImporter.parseBytes(userdb.toByteArray(Charsets.UTF_8), "bopomofo.userdb.txt")
        assertTrue(rUdb is ExternalDictImporter.ParseResult.Success)
        val pUdb = (rUdb as ExternalDictImporter.ParseResult.Success).preview
        assertEquals(ExternalDictImporter.FORMAT_RIME_USERDB, pUdb.detectedFormat)
        assertEquals(1, pUdb.phrases.size)
        assertEquals(12, pUdb.phrases[0].weight)
        assertEquals(1, pUdb.skippedCount)
    }

    @Test
    fun parseGboardZip_parsesAndBlocksZipBombAndArbitraryZip() {
        val gboardTxt = "# Gboard Dictionary version:1\nbtw\t順便一提\tzh-TW\n\t鍵盤漫遊\tzh-TW\n"
        val zipBytes = buildZip(listOf("dictionary.txt" to gboardTxt.toByteArray(Charsets.UTF_8)))
        val ok = ExternalDictImporter.parseBytes(zipBytes, "PersonalDictionary.zip", ::lookup)
        assertTrue(ok is ExternalDictImporter.ParseResult.Success)
        val p = (ok as ExternalDictImporter.ParseResult.Success).preview
        assertEquals(ExternalDictImporter.FORMAT_GBOARD, p.detectedFormat)
        assertEquals(1, p.shortcuts.size)
        assertEquals(EncryptedUserDb.GROUP_ZH_TW, p.shortcuts[0].group)
        assertEquals(1, p.phrases.size)
        assertEquals("ㄐㄧㄢˋ-ㄆㄢˊ-ㄇㄢˋ-ㄧㄡˊ", p.phrases[0].reading)

        // Zip Bomb > 5 MiB uncompressed must be rejected
        val hugeBytes = ByteArray(ExternalDictImporter.MAX_ZIP_UNCOMPRESSED_BYTES + 1024) { 'a'.code.toByte() }
        val bombZip = buildZip(listOf("dictionary.txt" to hugeBytes))
        assertTrue(ExternalDictImporter.parseBytes(bombZip, "bomb.zip") is ExternalDictImporter.ParseResult.Failure)

        // Arbitrary ZIP lacking .txt must be rejected
        val junkZip = buildZip(listOf("readme.md" to "hello".toByteArray(Charsets.UTF_8)))
        assertTrue(ExternalDictImporter.parseBytes(junkZip, "junk.zip") is ExternalDictImporter.ParseResult.Failure)

        // Review M3: ZIP with a plain .txt lacking Gboard header must be rejected
        val nonGboardZip = buildZip(listOf("words.txt" to "鍵盤\tㄐㄧㄢˋ-ㄆㄢˊ\n".toByteArray(Charsets.UTF_8)))
        assertTrue(ExternalDictImporter.parseBytes(nonGboardZip, "words.zip") is ExternalDictImporter.ParseResult.Failure)
    }

    @Test
    fun parseApplePlist_unescapesEntitiesAndBlocksXxe() {
        val plist = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
            <plist version="1.0">
            <array>
              <dict>
                <key>phrase</key>
                <string>Tom &amp; Jerry &lt;3&gt;</string>
                <key>shortcut</key>
                <string>tj</string>
              </dict>
            </array>
            </plist>
        """.trimIndent()
        val ok = ExternalDictImporter.parseBytes(plist.toByteArray(Charsets.UTF_8), "Text Substitutions.plist")
        assertTrue(ok is ExternalDictImporter.ParseResult.Success)
        val p = (ok as ExternalDictImporter.ParseResult.Success).preview
        assertEquals(ExternalDictImporter.FORMAT_APPLE_PLIST, p.detectedFormat)
        assertEquals(1, p.shortcuts.size)
        assertEquals("Tom & Jerry <3>", p.shortcuts[0].expansion)

        val xxe = """
            <?xml version="1.0"?>
            <!DOCTYPE plist [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
            <plist><array></array></plist>
        """.trimIndent()
        val fail = ExternalDictImporter.parseBytes(xxe.toByteArray(Charsets.UTF_8), "evil.plist")
        assertTrue(fail is ExternalDictImporter.ParseResult.Failure)
    }

    @Test
    fun encodingAndBinaryMagicFirewall_strictlyRejectsUnsafeInputs() {
        // UTF-8 BOM & UTF-16LE BOM succeed
        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "鍵盤漫遊,ㄐㄧㄢˋ ㄆㄢˊ ㄇㄢˋ ㄧㄡˊ\n".toByteArray(Charsets.UTF_8)
        assertTrue(ExternalDictImporter.parseBytes(utf8Bom, "bom.csv") is ExternalDictImporter.ParseResult.Success)

        val utf16Le = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
            "台積電\tㄊㄞˊ ㄐㄧ ㄉㄧㄢˋ\n".toByteArray(Charsets.UTF_16LE)
        assertTrue(ExternalDictImporter.parseBytes(utf16Le, "ms16.txt") is ExternalDictImporter.ParseResult.Success)

        // Malformed UTF-8 (e.g. Big5 bytes) rejected cleanly
        val big5Like = byteArrayOf(0xA4.toByte(), 0xA4.toByte(), 0xA4.toByte(), 0xE5.toByte())
        assertTrue(ExternalDictImporter.parseBytes(big5Like, "big5.txt") is ExternalDictImporter.ParseResult.Failure)

        // Binary magic rejections: SQLite, FKBAK01, FKDICT01
        val sqliteMagic = "SQLite format 3\u0000".toByteArray(Charsets.ISO_8859_1) + ByteArray(32)
        assertTrue(ExternalDictImporter.parseBytes(sqliteMagic, "user.db") is ExternalDictImporter.ParseResult.Failure)

        val bakMagic = "FKBAK01".toByteArray(Charsets.US_ASCII) + ByteArray(64)
        assertTrue(ExternalDictImporter.parseBytes(bakMagic, "backup.keyboardwanderbak") is ExternalDictImporter.ParseResult.Failure)

        val dictMagic = "FKDICT01".toByteArray(Charsets.US_ASCII) + ByteArray(64)
        assertTrue(ExternalDictImporter.parseBytes(dictMagic, "pack.fkdict") is ExternalDictImporter.ParseResult.Failure)
    }

    @Test
    fun truncationCapAndDataTxtLoaderWorkAsExpected() {
        val sb = StringBuilder()
        for (i in 0 until ExternalDictImporter.MAX_IMPORT_PHRASES + 25) {
            sb.append("詞").append(i).append(",ㄘˊ\n")
        }
        val res = ExternalDictImporter.parseBytes(sb.toString().toByteArray(Charsets.UTF_8), "big.csv")
        assertTrue(res is ExternalDictImporter.ParseResult.Success)
        val p = (res as ExternalDictImporter.ParseResult.Success).preview
        assertEquals(ExternalDictImporter.MAX_IMPORT_PHRASES, p.phrases.size)
        assertTrue(p.truncated)

        val sampleDataTxt = """
            # format org.openvanilla.mcbopomofo.sorted
            _punctuation_list ， -99.0
            ㄐㄧㄢˋ 鍵 -3.2
            ㄐㄧㄢˋ 劍 -5.5
            ㄐㄧㄢˋ-ㄆㄢˊ 鍵盤 -4.0
        """.trimIndent()
        val map = ExternalDictImporter.loadCharReadingMapFromDataTxt(sampleDataTxt.byteInputStream(Charsets.UTF_8))
        assertEquals("ㄐㄧㄢˋ", map["鍵"])
        assertEquals("ㄐㄧㄢˋ", map["劍"])
        assertEquals(2, map.size)
    }

    @Test
    fun reviewRegressions_h3_h4_m4_m6_m8_l2() {
        // H3: unrelated multi-column CSV (contacts / Pinyin) must NOT auto-read words
        val contactsCsv = "王小明,wang@example.com,0912345678\n"
        assertTrue(ExternalDictImporter.parseBytes(contactsCsv.toByteArray(Charsets.UTF_8), "contacts.csv", ::lookup) is ExternalDictImporter.ParseResult.Failure)

        val pinyinCsv = "你好,ni hao,100\n"
        val pyRes = ExternalDictImporter.parseBytes(pinyinCsv.toByteArray(Charsets.UTF_8), "pinyin.csv", ::lookup)
        assertTrue(pyRes is ExternalDictImporter.ParseResult.Failure)
        assertTrue((pyRes as ExternalDictImporter.ParseResult.Failure).reason.contains("非注音"))

        val wordFreqCsv = "人工智慧,100\n"
        val wfRes = ExternalDictImporter.parseBytes(wordFreqCsv.toByteArray(Charsets.UTF_8), "nature_freq.csv", ::lookup)
        assertTrue(wfRes is ExternalDictImporter.ParseResult.Success)
        assertEquals("ㄖㄣˊ-ㄍㄨㄥ-ㄓˋ-ㄏㄨㄟˋ", (wfRes as ExternalDictImporter.ParseResult.Success).preview.phrases[0].reading)

        // H4: CSV mentioning "<plist" in content must NOT be misclassified as Apple plist
        val csvWithPlistLiteral = "# kw-dict-v1\ntype,word,reading,weight,group\nshortcut,\"tag is <plist>\",pl,,all\n"
        val plistLitRes = ExternalDictImporter.parseBytes(csvWithPlistLiteral.toByteArray(Charsets.UTF_8), "notes.csv")
        assertTrue(plistLitRes is ExternalDictImporter.ParseResult.Success)
        assertEquals(ExternalDictImporter.FORMAT_KW_CSV, (plistLitRes as ExternalDictImporter.ParseResult.Success).preview.detectedFormat)

        // M4: malformed non-array "phrases" and oversized JSON value count rejected
        val nonArrJson = """{"format":"keyboard-wander-dict","version":1,"phrases":"bad"}"""
        assertTrue(ExternalDictImporter.parseBytes(nonArrJson.toByteArray(Charsets.UTF_8), "bad.json") is ExternalDictImporter.ParseResult.Failure)
        val hugeArrJson = buildString {
            append("""{"format":"keyboard-wander-dict","version":1,"phrases":[""")
            for (i in 0 until 100_005) {
                if (i > 0) append(',')
                append('1')
            }
            append("]}")
        }
        assertTrue(ExternalDictImporter.parseBytes(hugeArrJson.toByteArray(Charsets.UTF_8), "huge.json") is ExternalDictImporter.ParseResult.Failure)

        // M6: direct inferAutoReading ignores file syntax and rejects invalid tokens
        assertEquals("ㄐㄧㄢˋ-ㄆㄢˊ-ㄇㄢˋ-ㄧㄡˊ", ExternalDictImporter.inferAutoReading("鍵盤漫遊", ::lookup))
        assertEquals(null, ExternalDictImporter.inferAutoReading("#鍵盤", ::lookup))

        // M8: uppercase plist closing tags, unpaired surrogate blocked, shortcut trigger with whitespace skipped
        val upperPlist = "<plist><array><dict><key>phrase</KEY><string>ok &#xD800;!</STRING><key>shortcut</key><string>sp</string></dict></array></plist>"
        val upRes = ExternalDictImporter.parseBytes(upperPlist.toByteArray(Charsets.UTF_8), "upper.plist")
        assertTrue(upRes is ExternalDictImporter.ParseResult.Success)
        val exp = (upRes as ExternalDictImporter.ParseResult.Success).preview.shortcuts[0].expansion
        assertTrue(!exp.contains('\uD800'))

        val wsShortcut = "# kw-dict-v1\ntype,word,reading,weight,group\nshortcut,hello,has space,,all\nphrase,鍵盤漫遊,ㄐㄧㄢˋ-ㄆㄢˊ-ㄇㄢˋ-ㄧㄡˊ,10,zh_tw\n"
        val wsRes = ExternalDictImporter.parseBytes(wsShortcut.toByteArray(Charsets.UTF_8), "ws.csv")
        assertTrue(wsRes is ExternalDictImporter.ParseResult.Success)
        assertEquals(0, (wsRes as ExternalDictImporter.ParseResult.Success).preview.shortcuts.size)
        assertEquals(1, (wsRes as ExternalDictImporter.ParseResult.Success).preview.skippedCount)

        // L2: leading space-separated Bopomofo and space before opening quote in CSV
        val leadBpmf = "ㄐㄧㄢˋ ㄆㄢˊ 鍵盤\n"
        val leadRes = ExternalDictImporter.parseBytes(leadBpmf.toByteArray(Charsets.UTF_8), "lead.txt")
        assertTrue(leadRes is ExternalDictImporter.ParseResult.Success)
        assertEquals("鍵盤", (leadRes as ExternalDictImporter.ParseResult.Success).preview.phrases[0].phrase)
        assertEquals("ㄐㄧㄢˋ-ㄆㄢˊ", leadRes.preview.phrases[0].reading)

        val spacedQuote = "# kw-dict-v1\ntype,word,reading,weight,group\nshortcut, \"台北市, 信義區\",addr,,all\n"
        val sqRes = ExternalDictImporter.parseBytes(spacedQuote.toByteArray(Charsets.UTF_8), "sq.csv")
        assertTrue(sqRes is ExternalDictImporter.ParseResult.Success)
        assertEquals("台北市, 信義區", (sqRes as ExternalDictImporter.ParseResult.Success).preview.shortcuts[0].expansion)

        // Review M2: mid-syllable tone mark rejected; leading neutral tone still normalized to trailing
        assertEquals(null, ExternalDictImporter.normalizeBopomofoReading("ㄉˊㄜ"))
        assertEquals("ㄉㄜ˙", ExternalDictImporter.normalizeBopomofoReading("˙ㄉㄜ"))

        // Review M4: strict JSON format/version types (reject numeric format, string/float version)
        for (badJson in listOf(
            """{"format":123,"phrases":[]}""",
            """{"format":"keyboard-wander-dict","version":"2","phrases":[]}""",
            """{"format":"keyboard-wander-dict","version":1.5,"phrases":[]}""",
        )) {
            assertTrue(ExternalDictImporter.parseBytes(badJson.toByteArray(Charsets.UTF_8), "bad.json") is ExternalDictImporter.ParseResult.Failure)
        }
    }

    @Test
    fun parseWeights_preservesFractionalPercentAndNegativeLogOrdering() {
        val yaml = """
            ---
            name: weights
            ...
            低權重	ㄉㄧ-ㄑㄩㄢˊ-ㄓㄨㄥˋ	0.2
            中權重	ㄓㄨㄥ-ㄑㄩㄢˊ-ㄓㄨㄥˋ	0.5
            高權重	ㄍㄠ-ㄑㄩㄢˊ-ㄓㄨㄥˋ	0.85
            百分比	ㄅㄞˇ-ㄈㄣ-ㄅㄧˇ	75%
            負對數低	ㄈㄨˋ-ㄉㄨㄟˋ-ㄕㄨˋ-ㄉㄧ	-8.0
            負對數高	ㄈㄨˋ-ㄉㄨㄟˋ-ㄕㄨˋ-ㄍㄠ	-2.0
        """.trimIndent()
        val res = ExternalDictImporter.parseBytes(yaml.toByteArray(Charsets.UTF_8), "weights.dict.yaml")
        assertTrue(res is ExternalDictImporter.ParseResult.Success)
        val byPhrase = (res as ExternalDictImporter.ParseResult.Success).preview.phrases.associateBy { it.phrase }
        assertEquals(20, byPhrase["低權重"]!!.weight)
        assertEquals(50, byPhrase["中權重"]!!.weight)
        assertEquals(85, byPhrase["高權重"]!!.weight)
        assertEquals(75, byPhrase["百分比"]!!.weight)
        assertEquals(20, byPhrase["負對數低"]!!.weight)
        assertEquals(80, byPhrase["負對數高"]!!.weight)
        assertTrue(byPhrase["高權重"]!!.weight > byPhrase["中權重"]!!.weight)
        assertTrue(byPhrase["中權重"]!!.weight > byPhrase["低權重"]!!.weight)
        assertTrue(byPhrase["負對數高"]!!.weight > byPhrase["負對數低"]!!.weight)
    }
}

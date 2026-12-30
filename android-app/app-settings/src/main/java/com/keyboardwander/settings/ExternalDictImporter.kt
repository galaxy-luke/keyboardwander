package com.keyboardwander.settings

import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.EncryptedUserDb
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipInputStream
import kotlin.math.roundToInt

/**
 * Clean-room, zero-dependency, pure-text auto-detect external dictionary importer owned strictly
 * by `:app-settings` (never linked into `:ime`).
 *
 * Conservative Legal & Security Policy:
 *  - Pure-text open/exported personal dictionary formats ONLY.
 *  - Explicitly refuses closed/binary/SQLite databases (e.g. .db, .sqlite3, .czy, .upt, .gox, .scel)
 *    with zero reverse-engineering.
 *  - Zero plaintext written to disk; all parsing runs strictly in RAM under hard caps
 *    (5 MiB input, 5 MiB ZIP uncompressed, 10,000 phrases, 500 shortcuts, 1,024 chars/line).
 *  - Zero XML external entity expansion (rejects `<!ENTITY`).
 *  - Zero regexes using Unicode flags (100% Android ART ICU4C safe).
 */
object ExternalDictImporter {

    const val MAX_FILE_BYTES = 5 * 1024 * 1024
    const val MAX_ZIP_UNCOMPRESSED_BYTES = 5 * 1024 * 1024
    const val MAX_ZIP_ENTRIES = 16
    const val MAX_IMPORT_PHRASES = EncryptedUserDb.MAX_USER_PHRASES
    const val MAX_IMPORT_SHORTCUTS = 500
    const val MAX_LINE_CHARS = 1024
    private const val MAX_JSON_DEPTH = 16
    private const val MAX_JSON_VALUES = 100_000

    const val FORMAT_KW_JSON = "Keyboard-Wander Dict v1 (JSON)"
    const val FORMAT_KW_CSV = "Keyboard-Wander Dict v1 (CSV/TSV)"
    const val FORMAT_APPLE_PLIST = "Apple 替代文字 (plist)"
    const val FORMAT_GBOARD = "Gboard 個人字典"
    const val FORMAT_RIME_USERDB = "Rime 使用者詞庫 (userdb.txt)"
    const val FORMAT_RIME_YAML = "Rime 詞典 (dict.yaml)"
    const val FORMAT_PLAIN_TEXT = "通用純文字詞庫 (CSV/TSV/TXT)"

    fun localizedFormatName(raw: String): String = when (raw) {
        FORMAT_APPLE_PLIST -> AppI18n.t("extdict.format.apple_plist", "Apple 替代文字 (plist)")
        FORMAT_GBOARD -> AppI18n.t("extdict.format.gboard", "Gboard 個人字典")
        FORMAT_RIME_USERDB -> AppI18n.t("extdict.format.rime_userdb", "Rime 使用者詞庫 (userdb.txt)")
        FORMAT_RIME_YAML -> AppI18n.t("extdict.format.rime_yaml", "Rime 詞典 (dict.yaml)")
        FORMAT_PLAIN_TEXT -> AppI18n.t("extdict.format.plain_text", "通用純文字詞庫 (CSV/TSV/TXT)")
        else -> raw
    }

    val SAMPLE_CSV_SPEC: String = """
        # kw-dict-v1
        type,word,reading,weight,group
        phrase,鍵盤漫遊,ㄐㄧㄢˋ-ㄆㄢˊ-ㄇㄢˋ-ㄧㄡˊ,100,zh_tw
        phrase,台積電,ㄊㄞˊ ㄐㄧ ㄉㄧㄢˋ,50,zh_tw
        phrase,人工智慧,,10,zh_tw
        shortcut,台北市信義區市府路1號,addr,,all
    """.trimIndent()

    val SAMPLE_JSON_SPEC: String = """
        {
          "format": "keyboard-wander-dict",
          "version": 1,
          "phrases": [
            { "word": "鍵盤漫遊", "reading": "ㄐㄧㄢˋ-ㄆㄢˊ-ㄇㄢˋ-ㄧㄡˊ", "weight": 100 }
          ],
          "shortcuts": [
            { "trigger": "addr", "expansion": "台北市信義區市府路1號", "group": "all" }
          ]
        }
    """.trimIndent()

    data class ImportPreview(
        val detectedFormat: String,
        val phrases: List<EncryptedUserDb.UserPhraseEntry>,
        val shortcuts: List<EncryptedUserDb.ShortcutEntry>,
        val autoReadingCount: Int,
        val skippedCount: Int,
        val truncated: Boolean,
        val warnings: List<String>,
    )

    sealed class ParseResult {
        data class Success(val preview: ImportPreview) : ParseResult()
        data class Failure(val reason: String) : ParseResult()
    }

    private class Collector(
        val readingLookup: ((String) -> String)?,
    ) {
        val phraseMap = LinkedHashMap<Pair<String, String>, EncryptedUserDb.UserPhraseEntry>()
        val shortcutMap = LinkedHashMap<Pair<String, String>, EncryptedUserDb.ShortcutEntry>()
        var autoReadingCount = 0
        var skippedCount = 0
        var truncated = false
        var pinyinSkippedCount = 0
        val warnings = ArrayList<String>()

        fun addPhrase(rawWord: String, rawReading: String, weight: Int = 100) {
            if (phraseMap.size >= MAX_IMPORT_PHRASES) {
                truncated = true
                return
            }
            val word = EncryptedUserDb.sanitizePhraseToken(rawWord)
            if (word == null) {
                skippedCount++
                return
            }
            val normalizedReading: String
            if (rawReading.isBlank()) {
                val auto = tryAutoReading(word, readingLookup)
                if (auto == null) {
                    skippedCount++
                    return
                }
                normalizedReading = auto
                autoReadingCount++
            } else {
                val norm = normalizeBopomofoReading(rawReading)
                if (norm == null) {
                    if (looksLikeLatinPinyin(rawReading)) pinyinSkippedCount++
                    skippedCount++
                    return
                }
                normalizedReading = norm
            }
            val safeWeight = weight.coerceIn(1, 1_000_000)
            val key = word to normalizedReading
            val existing = phraseMap[key]
            if (existing == null || safeWeight > existing.weight) {
                phraseMap[key] = EncryptedUserDb.UserPhraseEntry(
                    phrase = word,
                    reading = normalizedReading,
                    weight = safeWeight,
                    source = EncryptedUserDb.SOURCE_EXTERNAL,
                )
            }
        }

        fun addShortcut(rawTrigger: String, rawExpansion: String, rawGroup: String = EncryptedUserDb.GROUP_ALL) {
            if (shortcutMap.size >= MAX_IMPORT_SHORTCUTS) {
                truncated = true
                return
            }
            val trigger = rawTrigger.trim().lowercase()
            val expansion = rawExpansion.trim()
            if (trigger.isEmpty() || expansion.isEmpty() || trigger.length > 32 || expansion.length > 512) {
                skippedCount++
                return
            }
            if (containsControlChar(trigger) || containsControlChar(expansion) || trigger.any { it.isWhitespace() }) {
                skippedCount++
                return
            }
            val group = EncryptedUserDb.normalizeGroup(rawGroup).let {
                if (it == EncryptedUserDb.GROUP_VOICE_PUNCT) EncryptedUserDb.GROUP_ALL else it
            }
            shortcutMap[group to trigger] = EncryptedUserDb.ShortcutEntry(
                group = group,
                trigger = trigger,
                expansion = expansion,
            )
        }

        fun buildPreview(format: String): ParseResult {
            if (pinyinSkippedCount > 0) {
                warnings.add(AppI18n.tf("extdict.warn_pinyin", "已略過 {count} 筆非注音（拼音／拉丁）讀音詞條。", "count" to pinyinSkippedCount))
            }
            if (autoReadingCount > 0) {
                warnings.add(AppI18n.tf("extdict.warn_auto_reading", "其中 {count} 筆未附注音，已自動補上預設讀音（破音字請於預覽確認）。", "count" to autoReadingCount))
            }
            if (truncated) {
                warnings.add(
                    AppI18n.tf(
                        "extdict.warn_truncated",
                        "已達安全上限（詞庫 {phrases} 筆／快捷 {shortcuts} 筆），其餘項目已截斷。",
                        "phrases" to MAX_IMPORT_PHRASES,
                        "shortcuts" to MAX_IMPORT_SHORTCUTS,
                    ),
                )
            }
            if (phraseMap.isEmpty() && shortcutMap.isEmpty()) {
                val hint = if (pinyinSkippedCount > 0) {
                    AppI18n.tf("extdict.err_only_pinyin", "偵測到 {count} 筆非注音讀音，目前個人整句詞庫僅支援台灣注音。", "count" to pinyinSkippedCount)
                } else {
                    AppI18n.tf("extdict.err_none_valid", "未解析到任何有效詞條或快捷片語（略過 {count} 筆）。", "count" to skippedCount)
                }
                return ParseResult.Failure(hint)
            }
            return ParseResult.Success(
                ImportPreview(
                    detectedFormat = format,
                    phrases = phraseMap.values.toList(),
                    shortcuts = shortcutMap.values.toList(),
                    autoReadingCount = autoReadingCount,
                    skippedCount = skippedCount,
                    truncated = truncated,
                    warnings = warnings,
                ),
            )
        }
    }

    /**
     * Parses a single-syllable Hanzi -> Bopomofo lookup map from MIT McBopomofo `data.txt`.
     * Keeps the highest-scoring reading per character for offline auto-reading fallback.
     */
    fun loadCharReadingMapFromDataTxt(input: InputStream): Map<String, String> {
        val best = HashMap<String, Pair<String, Float>>(24_000)
        input.bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (raw in lines) {
                if (raw.isEmpty() || raw[0] == '#' || raw[0] == '_') continue
                val sp1 = raw.indexOf(' ')
                if (sp1 <= 0) continue
                val readingRaw = raw.substring(0, sp1)
                if (readingRaw.indexOf('-') >= 0) continue
                val restStart = sp1 + 1
                val sp2 = raw.indexOf(' ', restStart)
                val word = if (sp2 > restStart) raw.substring(restStart, sp2) else raw.substring(restStart)
                if (word.isEmpty()) continue
                val cpCount = word.codePointCount(0, word.length)
                if (cpCount != 1) continue
                val cp = word.codePointAt(0)
                if (!isCjkHanziCodepoint(cp)) continue
                val score = if (sp2 > restStart && sp2 + 1 < raw.length) {
                    raw.substring(sp2 + 1).trim().toFloatOrNull() ?: -100f
                } else {
                    -100f
                }
                val normReading = normalizeBopomofoReading(readingRaw) ?: continue
                val prev = best[word]
                if (prev == null || score > prev.second) {
                    best[word] = normReading to score
                }
            }
        }
        val out = HashMap<String, String>(best.size)
        for ((k, v) in best) out[k] = v.first
        return out
    }

    fun isCjkHanziCodepoint(cp: Int): Boolean =
        (cp in 0x4E00..0x9FFF) ||
            (cp in 0x3400..0x4DBF) ||
            (cp in 0xF900..0xFAFF) ||
            (cp in 0x20000..0x2EBEF)

    fun isPureCjkPhrase(word: String): Boolean {
        if (word.isEmpty()) return false
        var i = 0
        while (i < word.length) {
            val cp = word.codePointAt(i)
            if (!isCjkHanziCodepoint(cp)) return false
            i += Character.charCount(cp)
        }
        return true
    }

    private fun containsControlChar(s: String): Boolean {
        for (ch in s) {
            if (ch < ' ' && ch != '\t') return true
            if (ch == '\u007f') return true
        }
        return false
    }

    /**
     * Normalizes Bopomofo readings across IME conventions:
     *  - Spaces, full-width spaces (`　`), `␣`, and `-` separators -> `-`
     *  - Common typo `一` (U+4E00) inside syllables -> `ㄧ` (U+3127)
     *  - Leading neutral tone `˙` (`˙ㄉㄜ`) -> trailing (`ㄉㄜ˙`) to match McBopomofo `data.txt`
     * Returns null if any syllable is invalid.
     */
    fun normalizeBopomofoReading(raw: String): String? {
        val sb = StringBuilder(raw.length)
        var lastWasDash = true
        for (ch in raw.trim()) {
            when (ch) {
                ' ', '\t', '\u3000', '␣', '-', '_' -> {
                    if (!lastWasDash) {
                        sb.append('-')
                        lastWasDash = true
                    }
                }
                '一' -> {
                    sb.append('ㄧ')
                    lastWasDash = false
                }
                '\u030D' -> {
                    // Rare combining dot variant -> standard neutral tone mark
                    sb.append('˙')
                    lastWasDash = false
                }
                else -> {
                    sb.append(ch)
                    lastWasDash = false
                }
            }
        }
        var cleaned = sb.toString()
        while (cleaned.endsWith('-')) cleaned = cleaned.dropLast(1)
        if (cleaned.isEmpty()) return null

        val parts = cleaned.split('-')
        if (parts.isEmpty() || parts.size > 16) return null
        val normalizedParts = ArrayList<String>(parts.size)
        for (part in parts) {
            if (part.isEmpty() || part.length > 4) return null
            // Move leading neutral tone mark `˙` to trailing position (McBopomofo convention)
            val reordered = if (part[0] == '˙' && part.length > 1) {
                part.substring(1) + '˙'
            } else {
                part
            }
            var symCount = 0
            var toneCount = 0
            for (idx in reordered.indices) {
                when (reordered[idx]) {
                    in '\u3105'..'\u3129' -> symCount++
                    'ˊ', 'ˇ', 'ˋ', '˙' -> {
                        if (idx != reordered.lastIndex) return null
                        toneCount++
                    }
                    else -> return null
                }
            }
            if (symCount == 0 || toneCount > 1) return null
            normalizedParts.add(reordered)
        }
        val joined = normalizedParts.joinToString("-")
        return EncryptedUserDb.sanitizeReadingToken(joined)
    }

    /** Directly infers hyphenated Bopomofo reading for a manual single phrase (never runs file format detection). */
    fun inferAutoReading(phrase: String, readingLookup: (String) -> String): String? {
        val clean = EncryptedUserDb.sanitizePhraseToken(phrase) ?: return null
        return tryAutoReading(clean, readingLookup)
    }

    private fun tryAutoReading(phrase: String, lookup: ((String) -> String)?): String? {
        if (lookup == null || !isPureCjkPhrase(phrase)) return null
        val syls = ArrayList<String>(phrase.length)
        var i = 0
        while (i < phrase.length) {
            val cp = phrase.codePointAt(i)
            val step = Character.charCount(cp)
            val chStr = phrase.substring(i, i + step)
            val r = normalizeBopomofoReading(lookup(chStr)) ?: return null
            if (r.indexOf('-') >= 0) return null
            syls.add(r)
            if (syls.size > 16) return null
            i += step
        }
        if (syls.isEmpty()) return null
        return EncryptedUserDb.sanitizeReadingToken(syls.joinToString("-"))
    }

    private fun looksLikeBopomofoText(s: String): Boolean {
        val t = s.trim()
        if (t.isEmpty()) return false
        var hasSym = false
        for (ch in t) {
            when (ch) {
                in '\u3105'..'\u3129' -> hasSym = true
                'ˊ', 'ˇ', 'ˋ', '˙', ' ', '\t', '\u3000', '␣', '-', '_', '一' -> {}
                else -> return false
            }
        }
        return hasSym
    }

    private fun looksLikeLatinPinyin(s: String): Boolean {
        val t = s.trim()
        if (t.isEmpty()) return false
        var hasAsciiLetter = false
        for (ch in t) {
            if (ch in 'a'..'z' || ch in 'A'..'Z') {
                hasAsciiLetter = true
            } else if (ch in '0'..'5' || ch == ' ' || ch == '-' || ch == '\'' || ch == '\t') {
                // allowed separators / tone numbers
            } else {
                return false
            }
        }
        return hasAsciiLetter
    }

    /**
     * Main entry point: inspects magic bytes, rejects proprietary/binary/SQLite formats,
     * safely extracts Gboard ZIP in memory if applicable, decodes strict UTF-8 / UTF-16,
     * and dispatches to the detected plain-text format adapter.
     */
    fun parseBytes(
        bytes: ByteArray,
        fileName: String = "",
        readingLookup: ((String) -> String)? = null,
    ): ParseResult {
        if (bytes.isEmpty()) {
            return ParseResult.Failure(AppI18n.t("extdict.err_empty", "檔案是空的，沒有可匯入的資料。"))
        }
        if (bytes.size > MAX_FILE_BYTES) {
            return ParseResult.Failure(AppI18n.t("extdict.err_size", "檔案超過安全大小上限（5 MB）。"))
        }

        // 1. Magic-byte firewall against closed/binary/SQLite/internal formats
        if (startsWithAscii(bytes, "SQLite format 3\u0000")) {
            return ParseResult.Failure(AppI18n.t("extdict.err_sqlite", "不支援直接匯入 SQLite 資料庫檔（例如超注音或舊版新酷音 .db）。基於資安與合規原則，請先匯出為純文字 CSV / JSON 後再匯入。"))
        }
        if (startsWithAscii(bytes, "FKBAK01")) {
            return ParseResult.Failure(AppI18n.t("extdict.err_fkbak", "這是 Keyboard-Wander 加密備份檔 (.keyboardwanderbak)，請改用上方「匯入還原備份」按鈕並輸入密碼還原。"))
        }
        if (startsWithAscii(bytes, "FKDICT01")) {
            return ParseResult.Failure(AppI18n.t("extdict.err_fkdict", "這是宣告式擴充詞包 (.fkdict)，請改至「宣告式擴充詞包與錯詞熱修」區塊匯入。"))
        }

        // 2. Gboard PersonalDictionary.zip handling (in-memory only, Zip-Bomb & traversal guarded)
        val isZipMagic = bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
            ((bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()) ||
                (bytes[2] == 0x05.toByte() && bytes[3] == 0x06.toByte()) ||
                (bytes[2] == 0x07.toByte() && bytes[3] == 0x08.toByte()))
        if (isZipMagic) {
            val extracted = extractGboardDictFromZip(bytes)
                ?: return ParseResult.Failure(AppI18n.t("extdict.err_zip_missing", "ZIP 內找不到安全的 Gboard 個人字典純文字檔（dictionary.txt），或解壓大小超過 5 MB 上限。"))
            val text = decodeStrictText(extracted)
                ?: return ParseResult.Failure(AppI18n.t("extdict.err_zip_encoding", "ZIP 內的文字檔編碼無法辨識（請使用 UTF-8 編碼）。"))
            val firstNonEmpty = text.replace("\r\n", "\n").replace('\r', '\n')
                .lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
            if (!firstNonEmpty.startsWith("# Gboard Dictionary version:")) {
                return ParseResult.Failure(AppI18n.t("extdict.err_zip_header", "ZIP 內的文字檔不是有效的 Gboard 個人字典（缺少 # Gboard Dictionary version: 標頭）。"))
            }
            return parseText(text, fileName = "dictionary.txt", fromGboardZip = true, readingLookup = readingLookup)
        }

        val text = decodeStrictText(bytes)
            ?: return ParseResult.Failure(AppI18n.t("extdict.err_encoding", "檔案包含無法辨識的二進位內容或非 UTF-8 編碼（例如 Big5）。請將檔案轉存為 UTF-8 純文字後再匯入。"))
        return parseText(text, fileName = fileName, fromGboardZip = false, readingLookup = readingLookup)
    }

    private fun startsWithAscii(bytes: ByteArray, prefix: String): Boolean {
        if (bytes.size < prefix.length) return false
        for (i in prefix.indices) {
            if (bytes[i] != prefix[i].code.toByte()) return false
        }
        return true
    }

    private fun extractGboardDictFromZip(zipBytes: ByteArray): ByteArray? {
        return runCatching {
            var totalReadAll = 0
            var entriesSeen = 0
            var preferredBytes: ByteArray? = null
            var fallbackTxtBytes: ByteArray? = null
            var txtCount = 0

            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    entriesSeen++
                    if (entriesSeen > MAX_ZIP_ENTRIES) return null
                    if (entry.isDirectory) {
                        zis.closeEntry()
                        continue
                    }
                    val rawName = entry.name.replace('\\', '/')
                    if (rawName.contains("..")) return null
                    val baseName = rawName.substringAfterLast('/').lowercase()
                    val isPreferred = baseName == "dictionary.txt"
                    val isTxt = baseName.endsWith(".txt")
                    if (!isPreferred && !isTxt) {
                        zis.closeEntry()
                        continue
                    }
                    if (entry.size > MAX_ZIP_UNCOMPRESSED_BYTES) return null

                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8 * 1024)
                    var entryBytes = 0
                    while (true) {
                        val n = zis.read(buf)
                        if (n <= 0) break
                        entryBytes += n
                        totalReadAll += n
                        if (entryBytes > MAX_ZIP_UNCOMPRESSED_BYTES || totalReadAll > MAX_ZIP_UNCOMPRESSED_BYTES) {
                            return null
                        }
                        out.write(buf, 0, n)
                    }
                    zis.closeEntry()
                    val content = out.toByteArray()
                    if (isPreferred) {
                        preferredBytes = content
                    } else if (isTxt) {
                        txtCount++
                        fallbackTxtBytes = content
                    }
                }
            }
            preferredBytes ?: if (txtCount == 1) fallbackTxtBytes else null
        }.getOrNull()
    }

    internal fun decodeStrictText(bytes: ByteArray): String? {
        if (bytes.isEmpty()) return ""
        // UTF-8 BOM
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
        ) {
            return decodeStrict(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        // UTF-16LE BOM
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return decodeStrict(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        // UTF-16BE BOM
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return decodeStrict(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        // Reject raw NUL bytes in non-BOM inputs (likely binary/proprietary format)
        for (b in bytes) {
            if (b == 0.toByte()) return null
        }
        return decodeStrict(bytes, 0, bytes.size, Charsets.UTF_8)
    }

    private fun decodeStrict(bytes: ByteArray, off: Int, len: Int, charset: java.nio.charset.Charset): String? {
        return try {
            val decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            val decoded = decoder.decode(ByteBuffer.wrap(bytes, off, len)).toString()
            if (decoded.indexOf('\u0000') >= 0) null else decoded
        } catch (_: CharacterCodingException) {
            null
        }
    }

    fun parseText(
        rawText: String,
        fileName: String = "",
        fromGboardZip: Boolean = false,
        readingLookup: ((String) -> String)? = null,
    ): ParseResult {
        val normalized = rawText.replace("\r\n", "\n").replace('\r', '\n')
        val trimmedStart = normalized.trimStart()
        if (trimmedStart.isEmpty()) {
            return ParseResult.Failure(AppI18n.t("extdict.err_blank", "檔案內容為空白。"))
        }
        val lowerName = fileName.lowercase()

        // Priority 1: kw-dict-v1 JSON
        if (trimmedStart.startsWith('{') || lowerName.endsWith(".json")) {
            return parseKwJson(normalized, readingLookup)
        }

        // Priority 2: Apple Text Substitutions.plist (strict zero-XXE, inspect only leading 512 chars)
        val head = trimmedStart.take(512)
        val looksLikePlistHead =
            (head.startsWith("<?xml", ignoreCase = true) ||
                head.startsWith("<!DOCTYPE plist", ignoreCase = true) ||
                head.startsWith("<plist", ignoreCase = true)) &&
                (head.contains("<plist", ignoreCase = true) || head.contains("<!DOCTYPE plist", ignoreCase = true))
        if (lowerName.endsWith(".plist") || looksLikePlistHead) {
            return parseApplePlist(normalized)
        }

        val lines = normalized.split('\n')
        val firstNonEmpty = lines.firstOrNull { it.isNotBlank() }?.trim().orEmpty()

        // Priority 3: Gboard Personal Dictionary
        if (fromGboardZip || firstNonEmpty.startsWith("# Gboard Dictionary version:")) {
            return parseGboard(lines, readingLookup)
        }

        // Priority 4: Rime userdb.txt or dict.yaml
        if (firstNonEmpty.startsWith("# Rime user dictionary") || looksLikeRimeUserDb(lines)) {
            return parseRimeUserDb(lines, readingLookup)
        }
        if (lowerName.endsWith(".dict.yaml") || lowerName.endsWith(".yaml") || lowerName.endsWith(".yml") ||
            looksLikeRimeDictYaml(lines)
        ) {
            return parseRimeDictYaml(lines, readingLookup)
        }

        // Priority 5: kw-dict-v1 CSV/TSV
        if (firstNonEmpty.startsWith("# kw-dict-v1") || looksLikeKwCsvHeader(lines)) {
            return parseKwCsv(lines, readingLookup)
        }

        // Priority 6: Universal Plain CSV / TSV / TXT (Chewing, Nature, McBopomofo, MS Bopomofo)
        return parseUniversalPlainText(lines, readingLookup)
    }

    private fun parseKwJson(text: String, readingLookup: ((String) -> String)?): ParseResult {
        val rootObj = JsonReader(text).parseRootObject()
            ?: return ParseResult.Failure(AppI18n.t("extdict.err_json_bad", "JSON 格式無效或巢狀過深，請確認符合 kw-dict-v1 規範。"))
        if (rootObj.containsKey("format")) {
            val fmt = rootObj["format"] as? String
            if (fmt != "keyboard-wander-dict") {
                return ParseResult.Failure(AppI18n.t("extdict.err_json_format", "不支援的 JSON format（僅接受字串 \"keyboard-wander-dict\"）。"))
            }
        }
        if (rootObj.containsKey("version")) {
            val rawVer = rootObj["version"]
            if (rawVer !is Long || rawVer != 1L) {
                return ParseResult.Failure(AppI18n.t("extdict.err_json_ver", "不支援的 JSON version（目前僅支援整數 1）。"))
            }
        }
        if (!rootObj.containsKey("phrases") && !rootObj.containsKey("shortcuts")) {
            return ParseResult.Failure(AppI18n.t("extdict.err_json_missing", "JSON 缺少 phrases 或 shortcuts 陣列。"))
        }

        val collector = Collector(readingLookup)
        val rawPhrases = rootObj["phrases"]
        if (rawPhrases != null && rawPhrases !is List<*>) {
            return ParseResult.Failure(AppI18n.t("extdict.err_json_phrases_arr", "JSON 欄位 phrases 必須為陣列。"))
        }
        val rawShortcuts = rootObj["shortcuts"]
        if (rawShortcuts != null && rawShortcuts !is List<*>) {
            return ParseResult.Failure(AppI18n.t("extdict.err_json_shortcuts_arr", "JSON 欄位 shortcuts 必須為陣列。"))
        }
        val phrasesArr = rawPhrases as? List<*>
        if (phrasesArr != null) {
            for (item in phrasesArr) {
                val obj = item as? Map<*, *> ?: run { collector.skippedCount++; continue }
                val word = (obj["word"] ?: obj["phrase"]) as? String ?: ""
                val reading = (obj["reading"] ?: obj["bopomofo"]) as? String ?: ""
                val weight = parseWeightNumber(obj["weight"])
                collector.addPhrase(word, reading, weight)
            }
        }
        val shortcutsArr = rawShortcuts as? List<*>
        if (shortcutsArr != null) {
            for (item in shortcutsArr) {
                val obj = item as? Map<*, *> ?: run { collector.skippedCount++; continue }
                val trigger = (obj["trigger"] ?: obj["shortcut"]) as? String ?: ""
                val expansion = (obj["expansion"] ?: obj["phrase"]) as? String ?: ""
                val group = (obj["group"] ?: obj["lang"]) as? String ?: EncryptedUserDb.GROUP_ALL
                collector.addShortcut(trigger, expansion, group)
            }
        }
        return collector.buildPreview(FORMAT_KW_JSON)
    }

    private fun parseApplePlist(text: String): ParseResult {
        if (text.contains("<!ENTITY", ignoreCase = true)) {
            return ParseResult.Failure(AppI18n.t("extdict.err_xxe", "偵測到不安全的 XML ENTITY 宣告，已基於資安原則拒收。"))
        }
        val collector = Collector(null)
        var pos = 0
        while (pos < text.length) {
            val startDict = indexOfTag(text, "<dict", pos)
            if (startDict < 0) break
            val openEnd = text.indexOf('>', startDict)
            if (openEnd < 0) break
            val endDict = indexOfTag(text, "</dict>", openEnd + 1)
            if (endDict < 0) break
            val block = text.substring(openEnd + 1, endDict)
            pos = endDict + "</dict>".length

            var curKey = ""
            var phrase = ""
            var shortcut = ""
            var bPos = 0
            while (bPos < block.length) {
                val nextKey = indexOfTag(block, "<key>", bPos)
                if (nextKey < 0) break
                val keyClose = indexOfTag(block, "</key>", nextKey + 5)
                if (keyClose < 0) break
                curKey = unescapeXml(block.substring(nextKey + 5, keyClose)).trim()
                var afterKey = keyClose + 6
                while (afterKey < block.length && block[afterKey].isWhitespace()) afterKey++
                if (!block.startsWith("<string>", afterKey, ignoreCase = true)) {
                    bPos = afterKey
                    continue
                }
                val strClose = indexOfTag(block, "</string>", afterKey + 8)
                if (strClose < 0) break
                val value = unescapeXml(block.substring(afterKey + 8, strClose))
                if (curKey == "phrase") phrase = value
                if (curKey == "shortcut") shortcut = value
                bPos = strClose + 9
            }
            if (shortcut.isNotBlank() && phrase.isNotBlank()) {
                collector.addShortcut(shortcut, phrase, EncryptedUserDb.GROUP_ALL)
            } else {
                collector.skippedCount++
            }
        }
        return collector.buildPreview(FORMAT_APPLE_PLIST)
    }

    private fun indexOfTag(src: String, tag: String, fromIndex: Int): Int =
        src.indexOf(tag, fromIndex, ignoreCase = true)

    private fun unescapeXml(s: String): String {
        if (s.indexOf('&') < 0) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            if (s[i] == '&') {
                val semi = s.indexOf(';', i + 1)
                if (semi in (i + 2)..(i + 12)) {
                    val entity = s.substring(i + 1, semi)
                    val decoded = when {
                        entity == "lt" -> "<"
                        entity == "gt" -> ">"
                        entity == "amp" -> "&"
                        entity == "quot" -> "\""
                        entity == "apos" -> "'"
                        entity.startsWith("#x") || entity.startsWith("#X") -> {
                            entity.substring(2).toIntOrNull(16)
                                ?.takeIf { it in 0x20..0x10FFFF && it !in 0xD800..0xDFFF }
                                ?.let { String(Character.toChars(it)) }
                        }
                        entity.startsWith("#") -> {
                            entity.substring(1).toIntOrNull(10)
                                ?.takeIf { it in 0x20..0x10FFFF && it !in 0xD800..0xDFFF }
                                ?.let { String(Character.toChars(it)) }
                        }
                        else -> null
                    }
                    if (decoded != null) {
                        sb.append(decoded)
                        i = semi + 1
                        continue
                    }
                }
            }
            sb.append(s[i])
            i++
        }
        return sb.toString()
    }

    private fun mapLocaleToGroup(rawLocale: String): String {
        val loc = rawLocale.trim().lowercase().replace('_', '-')
        return when {
            loc.isEmpty() -> EncryptedUserDb.GROUP_ALL
            loc.startsWith("zh-tw") || loc.startsWith("zh-hk") || loc.startsWith("zh-hant") -> EncryptedUserDb.GROUP_ZH_TW
            loc.startsWith("zh-cn") || loc.startsWith("zh-sg") || loc.startsWith("zh-hans") -> EncryptedUserDb.GROUP_ZH_CN
            loc.startsWith("en") -> EncryptedUserDb.GROUP_EN
            else -> EncryptedUserDb.GROUP_ALL
        }
    }

    private fun parseGboard(lines: List<String>, readingLookup: ((String) -> String)?): ParseResult {
        val collector = Collector(readingLookup)
        for (raw in lines) {
            if (raw.length > MAX_LINE_CHARS) { collector.skippedCount++; continue }
            val line = raw.trimEnd('\n')
            if (line.isBlank() || line.trimStart().startsWith('#')) continue
            val cols = line.split('\t')
            if (cols.size < 2) { collector.skippedCount++; continue }
            val shortcut = cols[0].trim()
            val word = cols[1].trim()
            val locale = cols.getOrNull(2)?.trim().orEmpty()
            if (word.isEmpty()) { collector.skippedCount++; continue }
            if (shortcut.isNotEmpty()) {
                collector.addShortcut(shortcut, word, mapLocaleToGroup(locale))
            } else {
                collector.addPhrase(word, "", weight = 100)
            }
        }
        return collector.buildPreview(FORMAT_GBOARD)
    }

    private fun looksLikeRimeUserDb(lines: List<String>): Boolean {
        var checked = 0
        for (raw in lines) {
            val t = raw.trim()
            if (t.isEmpty() || t.startsWith('#')) continue
            val cols = t.split('\t')
            if (cols.size >= 3 && cols[2].trimStart().startsWith("c=")) return true
            if (++checked >= 8) break
        }
        return false
    }

    private fun parseRimeUserDb(lines: List<String>, readingLookup: ((String) -> String)?): ParseResult {
        val collector = Collector(readingLookup)
        for (raw in lines) {
            if (raw.length > MAX_LINE_CHARS) { collector.skippedCount++; continue }
            val t = raw.trim()
            if (t.isEmpty() || t.startsWith('#')) continue
            val cols = raw.split('\t')
            if (cols.size < 2) { collector.skippedCount++; continue }
            val code = cols[0].trim()
            val word = cols[1].trim()
            var weight = 100
            val meta = cols.getOrNull(2).orEmpty()
            if (meta.isNotEmpty()) {
                for (tok in meta.split(' ')) {
                    if (tok.startsWith("c=")) {
                        weight = tok.substring(2).toIntOrNull()?.coerceIn(1, 1_000_000) ?: 100
                        break
                    }
                }
            }
            collector.addPhrase(word, code, weight)
        }
        return collector.buildPreview(FORMAT_RIME_USERDB)
    }

    private fun looksLikeRimeDictYaml(lines: List<String>): Boolean {
        var sawDash = false
        for (i in 0 until minOf(lines.size, 32)) {
            val t = lines[i].trim()
            if (t == "---") sawDash = true
            else if (sawDash && t == "...") return true
        }
        return false
    }

    private fun parseRimeDictYaml(lines: List<String>, readingLookup: ((String) -> String)?): ParseResult {
        val collector = Collector(readingLookup)
        var sawHeaderEnd = false
        for (raw in lines) {
            if (raw.trim() == "...") {
                sawHeaderEnd = true
                break
            }
        }
        var passedMarker = !sawHeaderEnd
        for (raw in lines) {
            if (!passedMarker) {
                if (raw.trim() == "...") passedMarker = true
                continue
            }
            if (raw.length > MAX_LINE_CHARS) { collector.skippedCount++; continue }
            val t = raw.trim()
            if (t.isEmpty() || t.startsWith('#')) continue
            val cols = raw.split('\t')
            val word = cols.getOrNull(0)?.trim().orEmpty()
            val reading = cols.getOrNull(1)?.trim().orEmpty()
            val weight = cols.getOrNull(2)?.let { parseWeightString(it) } ?: 100
            if (word.isEmpty()) { collector.skippedCount++; continue }
            collector.addPhrase(word, reading, weight)
        }
        return collector.buildPreview(FORMAT_RIME_YAML)
    }

    private fun looksLikeKwCsvHeader(lines: List<String>): Boolean {
        for (raw in lines) {
            val t = raw.trim()
            if (t.isEmpty() || t.startsWith('#')) continue
            val delim = if (t.indexOf('\t') >= 0) '\t' else ','
            val cols = splitCsvLine(t, delim).map { it.trim().lowercase() }
            return cols.size >= 2 && cols[0] == "type" && (cols[1] == "word" || cols[1] == "phrase")
        }
        return false
    }

    private fun parseKwCsv(lines: List<String>, readingLookup: ((String) -> String)?): ParseResult {
        val collector = Collector(readingLookup)
        var fixedDelim: Char? = null
        var headerSkipped = false
        for (raw in lines) {
            if (raw.length > MAX_LINE_CHARS) { collector.skippedCount++; continue }
            val t = raw.trim()
            if (t.isEmpty() || t.startsWith('#')) continue
            val delim = fixedDelim ?: (if (t.indexOf('\t') >= 0) '\t' else ',').also { fixedDelim = it }
            val cols = splitCsvLine(t, delim)
            if (!headerSkipped && cols.size >= 2 && cols[0].trim().equals("type", ignoreCase = true)) {
                headerSkipped = true
                continue
            }
            headerSkipped = true
            val rowType = cols.getOrNull(0)?.trim()?.lowercase().orEmpty()
            val word = cols.getOrNull(1)?.trim().orEmpty()
            val readingOrTrigger = cols.getOrNull(2)?.trim().orEmpty()
            val weight = cols.getOrNull(3)?.let { parseWeightString(it) } ?: 100
            val group = cols.getOrNull(4)?.trim().orEmpty().ifEmpty { EncryptedUserDb.GROUP_ALL }
            when (rowType) {
                "phrase", "詞", "字詞" -> collector.addPhrase(word, readingOrTrigger, weight)
                "shortcut", "快捷" -> collector.addShortcut(readingOrTrigger, word, group)
                else -> collector.skippedCount++
            }
        }
        return collector.buildPreview(FORMAT_KW_CSV)
    }

    private fun parseUniversalPlainText(lines: List<String>, readingLookup: ((String) -> String)?): ParseResult {
        val collector = Collector(readingLookup)
        var headerChecked = false
        for (raw in lines) {
            if (raw.length > MAX_LINE_CHARS) { collector.skippedCount++; continue }
            val t = raw.trim()
            if (t.isEmpty() || t.startsWith('#') || t.startsWith(';')) continue
            val cols = when {
                t.indexOf('\t') >= 0 -> t.split('\t').map { it.trim() }
                t.indexOf(',') >= 0 -> splitCsvLine(t, ',').map { it.trim() }
                else -> splitWhitespaceCols(t)
            }
            if (!headerChecked) {
                headerChecked = true
                if (isPlainHeaderRow(cols)) continue
            }
            if (cols.isEmpty() || cols[0].isEmpty()) continue

            var word = ""
            var reading = ""
            var extraNonNumeric: String? = null
            var weight = 100
            var hasWeight = false
            for (c in cols) {
                if (c.isEmpty()) continue
                when {
                    reading.isEmpty() && looksLikeBopomofoText(c) -> reading = c
                    !hasWeight && isNumericToken(c) -> {
                        weight = parseWeightString(c)
                        hasWeight = true
                    }
                    word.isEmpty() -> word = c
                    extraNonNumeric == null -> extraNonNumeric = c
                }
            }
            if (word.isEmpty()) {
                // Single-column Bopomofo-only or malformed row
                collector.skippedCount++
                continue
            }
            // Reject unrelated multi-column rows (e.g. Pinyin CSV or contact lists) instead of
            // silently discarding the 2nd non-numeric column and auto-reading the word.
            val effectiveReading = if (reading.isEmpty() && extraNonNumeric != null) {
                extraNonNumeric
            } else {
                reading
            }
            // If McBopomofo `data.txt` puts reading first (e.g. `ㄐㄧㄢˋ-ㄆㄢˊ 鍵盤 -5.5`), the loop
            // above already classifies reading + word + weight correctly regardless of column order!
            collector.addPhrase(word, effectiveReading, weight)
        }
        return collector.buildPreview(FORMAT_PLAIN_TEXT)
    }

    private fun isPlainHeaderRow(cols: List<String>): Boolean {
        val known = setOf(
            "word", "phrase", "text", "詞", "詞彙", "中文字詞", "字詞",
            "reading", "bopomofo", "zhuyin", "注音", "讀音",
            "weight", "freq", "count", "boost", "score", "詞頻", "頻率", "權重", "使用次數",
        )
        val matches = cols.count { it.trim().lowercase() in known }
        return matches >= 2 || (cols.size == 1 && cols[0].trim().lowercase() in known)
    }

    private fun splitWhitespaceCols(line: String): List<String> {
        // Handle both "詞 注音-注音 [score]" and "詞 ㄅㄛ ㄆㄛ" (multi-space reading at tail)
        val rawTokens = ArrayList<String>(6)
        var i = 0
        val n = line.length
        while (i < n) {
            while (i < n && (line[i] == ' ' || line[i] == '\u3000')) i++
            if (i >= n) break
            val start = i
            while (i < n && line[i] != ' ' && line[i] != '\u3000') i++
            rawTokens.add(line.substring(start, i))
        }
        if (rawTokens.size <= 2) return rawTokens
        // If tokens from index 1..end are Bopomofo syllables separated by spaces, join them into one reading col
        if (!looksLikeBopomofoText(rawTokens[0]) && looksLikeBopomofoText(rawTokens[1])) {
            val out = ArrayList<String>(3)
            out.add(rawTokens[0])
            val syls = ArrayList<String>()
            var idx = 1
            while (idx < rawTokens.size && looksLikeBopomofoText(rawTokens[idx])) {
                syls.add(rawTokens[idx])
                idx++
            }
            out.add(syls.joinToString("-"))
            while (idx < rawTokens.size) {
                out.add(rawTokens[idx])
                idx++
            }
            return out
        }
        // Also merge leading space-separated Bopomofo tokens (e.g. "ㄐㄧㄢˋ ㄆㄢˊ 鍵盤 [score]")
        if (looksLikeBopomofoText(rawTokens[0]) && looksLikeBopomofoText(rawTokens[1])) {
            val out = ArrayList<String>(3)
            val syls = ArrayList<String>()
            var idx = 0
            while (idx < rawTokens.size && looksLikeBopomofoText(rawTokens[idx])) {
                syls.add(rawTokens[idx])
                idx++
            }
            out.add(syls.joinToString("-"))
            while (idx < rawTokens.size) {
                out.add(rawTokens[idx])
                idx++
            }
            return out
        }
        return rawTokens
    }

    private fun splitCsvLine(line: String, delim: Char): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < line.length && line[i + 1] == '"') {
                        sb.append('"')
                        i += 2
                        continue
                    } else {
                        inQuotes = false
                    }
                } else {
                    sb.append(ch)
                }
            } else {
                when {
                    ch == '"' && (sb.isEmpty() || sb.all { it == ' ' }) -> {
                        sb.setLength(0)
                        inQuotes = true
                    }
                    ch == delim -> {
                        out.add(sb.toString())
                        sb.setLength(0)
                    }
                    else -> sb.append(ch)
                }
            }
            i++
        }
        out.add(sb.toString())
        return out
    }

    private fun isNumericToken(s: String): Boolean {
        var t = s.trim()
        if (t.isEmpty()) return false
        if (t.endsWith('%')) {
            t = t.dropLast(1).trimEnd()
            if (t.isEmpty()) return false
        }
        var idx = 0
        if (t[0] == '-' || t[0] == '+') {
            if (t.length == 1) return false
            idx = 1
        }
        var digits = 0
        var dots = 0
        while (idx < t.length) {
            val ch = t[idx]
            if (ch in '0'..'9') {
                digits++
            } else if (ch == '.' && dots == 0) {
                dots++
            } else {
                return false
            }
            idx++
        }
        return digits > 0
    }

    private fun parseWeightString(raw: String): Int {
        val trimmed = raw.trim()
        if (trimmed.endsWith('%')) {
            val pct = trimmed.dropLast(1).trim().toDoubleOrNull() ?: return 100
            if (pct.isNaN() || pct.isInfinite()) return 100
            return pct.roundToInt().coerceIn(1, 1_000_000)
        }
        val d = trimmed.toDoubleOrNull() ?: return 100
        return parseWeightDouble(d)
    }

    private fun parseWeightNumber(num: Any?): Int {
        val d = (num as? Number)?.toDouble() ?: return 100
        return parseWeightDouble(d)
    }

    /**
     * Normalizes heterogeneous external weight conventions into positive integer `[1..1_000_000]`:
     *  - `>= 1.0`: integer frequency count (Rime `dict.yaml` / Chewing / CSV / JSON, e.g. `5`, `100`, `50000`)
     *  - `(0.0, 1.0)`: strictly fractional relative weight (mapped linearly to `1..99`)
     *  - `0.0`: unspecified default (`100`)
     *  - `< 0.0`: McBopomofo negative log10 score (`-2.0 -> 80`, `-8.0 -> 20`, clamped `1..99`)
     */
    private fun parseWeightDouble(d: Double): Int {
        if (d.isNaN() || d.isInfinite()) return 100
        return when {
            d >= 1.0 -> d.roundToInt().coerceIn(1, 1_000_000)
            d > 0.0 -> (d * 100.0).roundToInt().coerceIn(1, 99)
            d == 0.0 -> 100
            else -> (100.0 + d * 10.0).roundToInt().coerceIn(1, 99)
        }
    }

    /** Zero-dependency RFC 8259 JSON parser (nested objects/arrays, depth-bounded). */
    private class JsonReader(private val src: String) {
        private var i = 0
        private val n = src.length
        private var valueCount = 0

        @Suppress("UNCHECKED_CAST")
        fun parseRootObject(): Map<String, Any?>? {
            skipWs()
            val v = parseValue(0) ?: return null
            skipWs()
            if (i != n) return null
            return v as? Map<String, Any?>
        }

        private fun skipWs() {
            while (i < n) {
                when (src[i]) {
                    ' ', '\t', '\n', '\r' -> i++
                    else -> return
                }
            }
        }

        private fun parseValue(depth: Int): Any? {
            if (depth > MAX_JSON_DEPTH || ++valueCount > MAX_JSON_VALUES) return null
            skipWs()
            if (i >= n) return null
            return when (src[i]) {
                '{' -> parseObject(depth + 1)
                '[' -> parseArray(depth + 1)
                '"' -> parseString()
                't' -> if (src.startsWith("true", i)) { i += 4; true } else null
                'f' -> if (src.startsWith("false", i)) { i += 5; false } else null
                'n' -> if (src.startsWith("null", i)) { i += 4; null } else null
                '-', in '0'..'9' -> parseNumber()
                else -> null
            }
        }

        private fun parseObject(depth: Int): Map<String, Any?>? {
            i++ // skip '{'
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (i < n && src[i] == '}') {
                i++
                return map
            }
            while (i < n) {
                skipWs()
                if (i >= n || src[i] != '"') return null
                val key = parseString() ?: return null
                skipWs()
                if (i >= n || src[i] != ':') return null
                i++
                skipWs()
                val startCheck = i
                val valObj = parseValue(depth)
                if (valObj == null && !src.startsWith("null", startCheck)) return null
                map[key] = valObj
                skipWs()
                if (i >= n) return null
                when (src[i]) {
                    ',' -> i++
                    '}' -> { i++; return map }
                    else -> return null
                }
            }
            return null
        }

        private fun parseArray(depth: Int): List<Any?>? {
            i++ // skip '['
            val list = ArrayList<Any?>()
            skipWs()
            if (i < n && src[i] == ']') {
                i++
                return list
            }
            while (i < n) {
                skipWs()
                val startCheck = i
                val item = parseValue(depth)
                if (item == null && !src.startsWith("null", startCheck)) return null
                list.add(item)
                skipWs()
                if (i >= n) return null
                when (src[i]) {
                    ',' -> i++
                    ']' -> { i++; return list }
                    else -> return null
                }
            }
            return null
        }

        private fun parseString(): String? {
            if (i >= n || src[i] != '"') return null
            i++
            val sb = StringBuilder()
            while (i < n) {
                val ch = src[i++]
                if (ch == '"') return sb.toString()
                if (ch < ' ') return null
                if (ch == '\\') {
                    if (i >= n) return null
                    when (val esc = src[i++]) {
                        '"', '\\', '/' -> sb.append(esc)
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'u' -> {
                            if (i + 4 > n) return null
                            val hex = src.substring(i, i + 4)
                            i += 4
                            val code = hex.toIntOrNull(16) ?: return null
                            sb.append(code.toChar())
                        }
                        else -> return null
                    }
                } else {
                    sb.append(ch)
                }
            }
            return null
        }

        private fun parseNumber(): Number? {
            val start = i
            if (src[i] == '-') i++
            if (i >= n || src[i] !in '0'..'9') return null
            while (i < n && src[i] in '0'..'9') i++
            var isFloat = false
            if (i < n && src[i] == '.') {
                isFloat = true
                i++
                if (i >= n || src[i] !in '0'..'9') return null
                while (i < n && src[i] in '0'..'9') i++
            }
            if (i < n && (src[i] == 'e' || src[i] == 'E')) {
                isFloat = true
                i++
                if (i < n && (src[i] == '+' || src[i] == '-')) i++
                if (i >= n || src[i] !in '0'..'9') return null
                while (i < n && src[i] in '0'..'9') i++
            }
            val token = src.substring(start, i)
            return if (isFloat) token.toDoubleOrNull() else token.toLongOrNull() ?: token.toDoubleOrNull()
        }
    }
}

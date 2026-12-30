package com.keyboardwander.settings

import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.FkDictKind
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.security.MessageDigest

/**
 * Pure, Fail-Closed declarative overlay pack store (`filesDir/packs/`) owned strictly by
 * `:app-settings` (never written by `:ime`).
 *
 * Security & Integrity invariants:
 *  - Zero executable code: validates exact 64-byte `FKDICT01` header for `kind` 4/5/6 only.
 *  - Enforces file bounds (`64B..32MB`), `format_version == 1`, `min_abi_version <= 7`,
 *    overflow-safe table/strpool bounds, AND verifies `payload_sha256[8]` over bytes `[64..size)`.
 *  - Atomic promote with `.prev/<name>.prev` backup enabling 1-click rollback (swappable).
 *  - Sidecar directories (`.meta/`, `.prev/`) are ignored by `:ime`'s `OverlayPackMountRegistry`.
 */
object OverlayPackStore {

    const val PACKS_DIR_REL = "packs"
    const val META_DIR_NAME = ".meta"
    const val PREV_DIR_NAME = ".prev"
    const val ACTIVE_DICTPATCH_NAME = "active_dictpatch.fkdict"
    const val ACTIVE_NGRAM_NAME = "active_ngram.fkdict"
    const val TOPIC_PREFIX = "topic_"
    const val LANG_PREFIX = "lang_"
    const val LANG_JA_KANJI_NAME = "lang_ja_kanji.fkdict"
    const val FKDICT_SUFFIX = ".fkdict"

    const val HEADER_BYTES = 64
    const val FORMAT_VERSION = 1
    /** Mirrors `NativeCoreEngine.EXPECTED_ABI_VERSION` without loading native libs during JVM tests. */
    const val SUPPORTED_MAX_ABI_VERSION = 7
    const val KIND_TOPIC_PACK = FkDictKind.TOPIC_PACK
    const val KIND_DICTPATCH = FkDictKind.DICT_PATCH
    const val KIND_NGRAM = FkDictKind.NGRAM
    const val KIND_JA_KANJI = FkDictKind.JA_KANJI
    const val MAX_TOPIC_PACKS = 8
    const val MIN_OVERLAY_BYTES = 64L
    const val MAX_OVERLAY_BYTES = 32L * 1024L * 1024L

    private val MAGIC = "FKDICT01".toByteArray(Charsets.US_ASCII)
    private val storeLock = Any()
    private val INVALID_TOPIC_ID_REGEX = Regex("[^a-z0-9_-]+")
    private val ALLOWED_TARGET_NAME_REGEX = Regex("^(active_dictpatch\\.fkdict|active_ngram\\.fkdict|topic_[a-z0-9_-]{1,48}\\.fkdict|lang_[a-z0-9_]{1,32}\\.fkdict)$")

    data class FkDictInfo(
        val kind: Int,
        val formatVersion: Int,
        val minAbiVersion: Int,
        val flags: Int,
        val entryCount: Int,
        val strpoolSize: Int,
        val sizeBytes: Long,
        val sha256PrefixHex: String,
    ) {
        val kindLabel: String
            get() = when (kind) {
                KIND_TOPIC_PACK -> "TopicPack"
                KIND_DICTPATCH -> "DictPatch"
                KIND_NGRAM -> "NgramTable"
                KIND_JA_KANJI -> "日文漢字詞庫 (JaKanjiDict)"
                else -> "Unknown($kind)"
            }

        fun localizedKindLabel(): String = when (kind) {
            KIND_JA_KANJI -> AppI18n.t("overlay.kind.ja_kanji", "日文漢字詞庫 (JaKanjiDict)")
            else -> kindLabel
        }
    }

    sealed class InspectResult {
        data class Valid(val info: FkDictInfo) : InspectResult()
        data class Invalid(val reason: String) : InspectResult()
    }

    data class InstalledPack(
        val targetName: String,
        val kind: Int,
        val entryCount: Int,
        val minAbiVersion: Int,
        val sizeBytes: Long,
        val sha256PrefixHex: String,
        val blake3PrefixHex: String,
        val sha512PrefixHex: String,
        val sourceUrl: String,
        val licenseLabel: String,
        val installedAtMs: Long,
        val hasPrevious: Boolean,
    ) {
        val kindLabel: String
            get() = when (kind) {
                KIND_TOPIC_PACK -> "TopicPack"
                KIND_DICTPATCH -> "DictPatch"
                KIND_NGRAM -> "NgramTable"
                KIND_JA_KANJI -> "日文漢字詞庫 (JaKanjiDict)"
                else -> "Overlay($kind)"
            }

        fun localizedKindLabel(): String = when (kind) {
            KIND_JA_KANJI -> AppI18n.t("overlay.kind.ja_kanji", "日文漢字詞庫 (JaKanjiDict)")
            else -> kindLabel
        }
    }

    data class InstallOutcome(
        val ok: Boolean,
        val targetName: String = "",
        val message: String,
    )

    fun sanitizeTopicId(raw: String): String {
        val cleaned = raw.trim().lowercase().replace(INVALID_TOPIC_ID_REGEX, "_").trim('_', '-')
        val bounded = cleaned.take(48)
        return if (bounded.isEmpty()) "custom" else bounded
    }

    fun targetNameForPack(kind: Int, topicId: String = ""): String? = when (kind) {
        KIND_DICTPATCH -> ACTIVE_DICTPATCH_NAME
        KIND_NGRAM -> ACTIVE_NGRAM_NAME
        KIND_TOPIC_PACK -> "${TOPIC_PREFIX}${sanitizeTopicId(topicId)}${FKDICT_SUFFIX}"
        KIND_JA_KANJI -> LANG_JA_KANJI_NAME
        else -> null
    }

    fun isAllowedTargetName(name: String): Boolean = ALLOWED_TARGET_NAME_REGEX.matches(name)

    fun inspectFkDict(file: File): InspectResult {
        if (!file.isFile) return InspectResult.Invalid(AppI18n.t("overlay.store.file_missing", "找不到檔案"))
        val size = file.length()
        if (size < MIN_OVERLAY_BYTES || size > MAX_OVERLAY_BYTES) {
            return InspectResult.Invalid(
                AppI18n.tf("overlay.store.size_oob", "檔案大小超出安全範圍（64 B – 32 MB）：{size} B", "size" to size),
            )
        }

        val header = ByteArray(HEADER_BYTES)
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            var got = 0
            while (got < HEADER_BYTES) {
                val n = input.read(header, got, HEADER_BYTES - got)
                if (n <= 0) return InspectResult.Invalid(AppI18n.t("overlay.store.header_short", "標頭讀取不完整"))
                got += n
            }
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }

        for (i in MAGIC.indices) {
            if (header[i] != MAGIC[i]) {
                return InspectResult.Invalid(AppI18n.t("overlay.store.bad_magic", "檔案魔術標記錯誤（非 FKDICT01）"))
            }
        }

        val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        bb.position(8)
        val formatVersion = bb.int
        val minAbiVersion = bb.int
        val kind = bb.int
        val flags = bb.int
        val table0Offset = bb.int.toLong() and 0xFFFFFFFFL
        val table0Count = bb.int.toLong() and 0xFFFFFFFFL
        val table1Offset = bb.int.toLong() and 0xFFFFFFFFL
        val table1Count = bb.int.toLong() and 0xFFFFFFFFL
        val table2Offset = bb.int.toLong() and 0xFFFFFFFFL
        val table2Count = bb.int.toLong() and 0xFFFFFFFFL
        val strpoolOffset = bb.int.toLong() and 0xFFFFFFFFL
        val strpoolSize = bb.int.toLong() and 0xFFFFFFFFL
        val expectedSha8 = header.copyOfRange(56, 64)

        if (formatVersion != FORMAT_VERSION) {
            return InspectResult.Invalid(
                AppI18n.tf("overlay.store.bad_format", "不支援的格式版本：{ver}", "ver" to formatVersion),
            )
        }
        if (minAbiVersion <= 0 || minAbiVersion > SUPPORTED_MAX_ABI_VERSION) {
            return InspectResult.Invalid(
                AppI18n.tf(
                    "overlay.store.bad_abi",
                    "需求 ABI 版本不相容（需要 v{need}，本機支援 <= v{max}）",
                    "need" to minAbiVersion,
                    "max" to SUPPORTED_MAX_ABI_VERSION,
                ),
            )
        }
        if (kind == KIND_JA_KANJI) {
            if (table0Count == 0L || table0Count > 2_000_000L || table1Count == 0L || table1Count > 2_000_000L) {
                return InspectResult.Invalid(
                    AppI18n.tf("overlay.store.ja_count_bad", "日文詞庫索引筆數異常：t0={t0}, t1={t1}", "t0" to table0Count, "t1" to table1Count),
                )
            }
            if (table2Count != 0L) {
                return InspectResult.Invalid(AppI18n.t("overlay.store.ja_t2", "日文詞庫不允許 table2 區段"))
            }
            if (table0Offset < HEADER_BYTES || table0Offset > size || (size - table0Offset) / 12L < table0Count) {
                return InspectResult.Invalid(AppI18n.t("overlay.store.ja_t0_oob", "日文詞庫 table0 區段邊界越界"))
            }
            if (table1Offset < HEADER_BYTES || table1Offset > size || (size - table1Offset) / 8L < table1Count) {
                return InspectResult.Invalid(AppI18n.t("overlay.store.ja_t1_oob", "日文詞庫 table1 區段邊界越界"))
            }
            if (strpoolSize == 0L || strpoolOffset < HEADER_BYTES || strpoolOffset > size || size - strpoolOffset < strpoolSize) {
                return InspectResult.Invalid(AppI18n.t("overlay.store.ja_strpool_oob", "日文詞庫 strpool 區段邊界越界"))
            }
            RandomAccessFile(file, "r").use { raf ->
                raf.channel.use { ch ->
                    val mapped = ch.map(FileChannel.MapMode.READ_ONLY, 0L, size).order(ByteOrder.LITTLE_ENDIAN)
                    var prevReadingOff = -1
                    var prevReadingLen = 0
                    for (idx in 0 until table0Count.toInt()) {
                        val off = table0Offset.toInt() + idx * 12
                        val rOff = mapped.getInt(off).toLong() and 0xFFFFFFFFL
                        val es = mapped.getInt(off + 4).toLong() and 0xFFFFFFFFL
                        val rLen = mapped.getShort(off + 8).toInt() and 0xFFFF
                        val ec = mapped.getShort(off + 10).toInt() and 0xFFFF
                        if (rLen <= 0 || ec <= 0 || rOff + rLen > strpoolSize || es + ec > table1Count) {
                            return InspectResult.Invalid(
                                AppI18n.tf("overlay.store.ja_t0_entry_oob", "日文詞庫 table0 偏移或筆數越界（idx={idx}）", "idx" to idx),
                            )
                        }
                        val absOff = strpoolOffset.toInt() + rOff.toInt()
                        if (idx > 0) {
                            val prevAbs = strpoolOffset.toInt() + prevReadingOff
                            val minLen = minOf(prevReadingLen, rLen)
                            var cmp = 0
                            for (k in 0 until minLen) {
                                val a = mapped.get(prevAbs + k).toInt() and 0xFF
                                val b = mapped.get(absOff + k).toInt() and 0xFF
                                if (a != b) {
                                    cmp = a - b
                                    break
                                }
                            }
                            if (cmp == 0) cmp = prevReadingLen - rLen
                            if (cmp >= 0) {
                                return InspectResult.Invalid(
                                    AppI18n.tf("overlay.store.ja_t0_unsorted", "日文詞庫 table0 未依 UTF-8 嚴格遞增排序（idx={idx}）", "idx" to idx),
                                )
                            }
                        }
                        prevReadingOff = rOff.toInt()
                        prevReadingLen = rLen
                    }
                    for (idx in 0 until table1Count.toInt()) {
                        val off = table1Offset.toInt() + idx * 8
                        val sOff = mapped.getInt(off).toLong() and 0xFFFFFFFFL
                        val sLen = mapped.getShort(off + 4).toInt() and 0xFFFF
                        if (sLen <= 0 || sOff + sLen > strpoolSize) {
                            return InspectResult.Invalid(
                                AppI18n.tf("overlay.store.ja_t1_entry_oob", "日文詞庫 table1 字串偏移越界（idx={idx}）", "idx" to idx),
                            )
                        }
                    }
                    if (!isValidUtf8Slice(mapped, strpoolOffset.toInt(), strpoolSize.toInt())) {
                        return InspectResult.Invalid(AppI18n.t("overlay.store.ja_bad_utf8", "日文詞庫 strpool 含無效 UTF-8 字節序列"))
                    }
                }
            }
        } else {
            val stride = when (kind) {
                KIND_TOPIC_PACK, KIND_DICTPATCH -> 20L
                KIND_NGRAM -> 24L
                else -> return InspectResult.Invalid(
                    AppI18n.tf("overlay.store.bad_kind", "不支援的擴充包種類：kind={kind}（僅允許 4/5/6/7）", "kind" to kind),
                )
            }
            if (table0Count == 0L || table0Count > 2_000_000L) {
                return InspectResult.Invalid(
                    AppI18n.tf("overlay.store.count_bad", "索引筆數異常：{count}", "count" to table0Count),
                )
            }
            if (table0Offset < HEADER_BYTES || table0Offset > size || (size - table0Offset) / stride < table0Count) {
                return InspectResult.Invalid(AppI18n.t("overlay.store.t0_oob", "table0 區段邊界越界"))
            }
            if (table1Count != 0L || table2Count != 0L) {
                return InspectResult.Invalid(AppI18n.t("overlay.store.extra_sections", "擴充包不允許額外區段（table1/table2 須為空）"))
            }
            if (kind == KIND_NGRAM && (table0Offset % 8L) != 0L) {
                return InspectResult.Invalid(AppI18n.t("overlay.store.ngram_align", "NgramTable table0 偏移未達 8-byte 對齊"))
            }
            if (strpoolSize > 0L && (strpoolOffset < HEADER_BYTES || strpoolOffset > size || size - strpoolOffset < strpoolSize)) {
                return InspectResult.Invalid(AppI18n.t("overlay.store.strpool_oob", "strpool 區段邊界越界"))
            }

            // Validate entry sort order, action enum, and string bounds matching C++ bind() invariants.
            FileInputStream(file).use { input ->
                var skipRem = table0Offset
                while (skipRem > 0L) {
                    val skipped = input.skip(skipRem)
                    if (skipped <= 0L) {
                        if (input.read() < 0) return InspectResult.Invalid(AppI18n.t("overlay.store.t0_read_fail", "table0 讀取失敗"))
                        skipRem -= 1L
                    } else {
                        skipRem -= skipped
                    }
                }
                val rowBuf = ByteArray(stride.toInt())
                val rowBb = ByteBuffer.wrap(rowBuf).order(ByteOrder.LITTLE_ENDIAN)
                var prevHash = 0uL
                var prevCur = 0uL
                for (idx in 0L until table0Count) {
                    var got = 0
                    while (got < rowBuf.size) {
                        val n = input.read(rowBuf, got, rowBuf.size - got)
                        if (n <= 0) return InspectResult.Invalid(AppI18n.t("overlay.store.t0_truncated", "table0 資料截斷"))
                        got += n
                    }
                    rowBb.position(0)
                    if (kind == KIND_NGRAM) {
                        val ph = rowBb.long.toULong()
                        val ch = rowBb.long.toULong()
                        if (idx > 0L && (ph < prevHash || (ph == prevHash && ch <= prevCur))) {
                            return InspectResult.Invalid(AppI18n.t("overlay.store.ngram_unsorted", "NgramTable 未嚴格遞增或含重複邊"))
                        }
                        prevHash = ph
                        prevCur = ch
                    } else {
                        val kh = rowBb.long.toULong()
                        val textOff = rowBb.int.toLong() and 0xFFFFFFFFL
                        val textLen = rowBb.short.toLong() and 0xFFFFL
                        rowBb.short // score_delta_x100
                        val action = rowBb.get().toInt() and 0xFF
                        if (idx > 0L && kh < prevHash) {
                            return InspectResult.Invalid(AppI18n.t("overlay.store.unsorted", "擴充包索引未依 key_hash 排序"))
                        }
                        if (textOff + textLen > strpoolSize) {
                            return InspectResult.Invalid(AppI18n.t("overlay.store.text_oob", "擴充包文字偏移超出 strpool 邊界"))
                        }
                        if (action > 2) {
                            return InspectResult.Invalid(
                                AppI18n.tf("overlay.store.bad_action", "擴充包包含未知 action={action}", "action" to action),
                            )
                        }
                        prevHash = kh
                    }
                }
            }
        }

        val actualSha8 = digest.digest().copyOfRange(0, 8)
        if (!actualSha8.contentEquals(expectedSha8)) {
            return InspectResult.Invalid(AppI18n.t("overlay.store.sha256_mismatch", "payload_sha256[8] 完整性驗證失敗（檔案可能已損毀或遭竄改）"))
        }

        return InspectResult.Valid(
            FkDictInfo(
                kind = kind,
                formatVersion = formatVersion,
                minAbiVersion = minAbiVersion,
                flags = flags,
                entryCount = table0Count.toInt(),
                strpoolSize = strpoolSize.toInt(),
                sizeBytes = size,
                sha256PrefixHex = expectedSha8.joinToString("") { "%02x".format(it) },
            ),
        )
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
                    if (b0 == 0xE0 && b1 < 0xA0) return false
                    if (b0 == 0xED && b1 >= 0xA0) return false
                    i += 3
                }
                b0 in 0xF0..0xF4 -> {
                    if (i + 3 >= end) return false
                    val b1 = buf.get(i + 1).toInt() and 0xFF
                    val b2 = buf.get(i + 2).toInt() and 0xFF
                    val b3 = buf.get(i + 3).toInt() and 0xFF
                    if ((b1 and 0xC0) != 0x80 || (b2 and 0xC0) != 0x80 || (b3 and 0xC0) != 0x80) return false
                    if (b0 == 0xF0 && b1 < 0x90) return false
                    if (b0 == 0xF4 && b1 >= 0x90) return false
                    i += 4
                }
                else -> return false
            }
        }
        return true
    }

    private fun readHeaderKindOrNull(file: File): Int? = runCatching {
        val hdr = ByteArray(20)
        FileInputStream(file).use { input ->
            var got = 0
            while (got < hdr.size) {
                val n = input.read(hdr, got, hdr.size - got)
                if (n <= 0) return@runCatching null
                got += n
            }
        }
        ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN).getInt(16)
    }.getOrNull()

    fun installPackFromFile(
        filesDir: File,
        sourceFile: File,
        topicId: String = "",
        sourceUrl: String = "local-import",
        licenseLabel: String = AppI18n.t("overlay.license.default", "本機匯入（請確認為寬鬆商用授權）"),
        blake3Hex512: String = "",
        sha512Hex: String = "",
        preInspected: FkDictInfo? = null,
    ): InstallOutcome {
        val info = preInspected ?: when (val inspected = inspectFkDict(sourceFile)) {
            is InspectResult.Invalid -> return InstallOutcome(false, message = inspected.reason)
            is InspectResult.Valid -> inspected.info
        }
        val targetName = targetNameForPack(info.kind, topicId)
            ?: return InstallOutcome(false, message = AppI18n.t("overlay.store.unsupported_kind", "不支援的擴充包種類"))
        if (!isAllowedTargetName(targetName)) {
            return InstallOutcome(false, message = AppI18n.t("overlay.store.bad_filename", "目標檔名不合法"))
        }

        return synchronized(storeLock) {
            val packsDir = File(filesDir, PACKS_DIR_REL).apply { mkdirs() }
            val metaDir = File(packsDir, META_DIR_NAME).apply { mkdirs() }
            val prevDir = File(packsDir, PREV_DIR_NAME).apply { mkdirs() }

            if (info.kind == KIND_TOPIC_PACK) {
                val targetExists = File(packsDir, targetName).isFile
                val existingTopics = packsDir.listFiles().orEmpty().count { f ->
                    f.isFile && f.name.startsWith(TOPIC_PREFIX) && f.name.endsWith(FKDICT_SUFFIX)
                }
                if (!targetExists && existingTopics >= MAX_TOPIC_PACKS) {
                    return@synchronized InstallOutcome(
                        false,
                        message = AppI18n.tf("overlay.store.topic_limit", "主題詞包已達上限（最多 {max} 個），請先移除舊詞包。", "max" to MAX_TOPIC_PACKS),
                    )
                }
            }

            val targetFile = File(packsDir, targetName)
            val metaFile = File(metaDir, "$targetName.json")
            val prevFile = File(prevDir, "$targetName.prev")
            val prevMetaFile = File(prevDir, "$targetName.meta.json")
            val stagingFile = File(packsDir, ".staging_${System.nanoTime()}.tmp")
            val hadTarget = targetFile.isFile
            val hadMeta = metaFile.isFile
            var movedTargetToPrev = false
            var movedMetaToPrev = false
            val savedOldPrev = File(prevDir, ".old_${targetName}.${System.nanoTime()}.prev")
            val savedOldPrevMeta = File(prevDir, ".old_${targetName}.${System.nanoTime()}.meta")
            val hadOldPrev = prevFile.isFile
            val hadOldPrevMeta = prevMetaFile.isFile

            try {
                FileInputStream(sourceFile).use { input ->
                    FileOutputStream(stagingFile).use { out ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                        out.flush()
                        runCatching { out.fd.sync() }
                    }
                }
                if (hadTarget) {
                    if (hadOldPrev) {
                        prevFile.renameTo(savedOldPrev)
                    }
                    if (!targetFile.renameTo(prevFile)) {
                        targetFile.copyTo(prevFile, overwrite = true)
                        targetFile.delete()
                    }
                    movedTargetToPrev = true
                    if (hadMeta) {
                        if (hadOldPrevMeta) {
                            prevMetaFile.renameTo(savedOldPrevMeta)
                        }
                        if (!metaFile.renameTo(prevMetaFile)) {
                            metaFile.copyTo(prevMetaFile, overwrite = true)
                            metaFile.delete()
                        }
                        movedMetaToPrev = true
                    }
                }
                if (!stagingFile.renameTo(targetFile)) {
                    stagingFile.copyTo(targetFile, overwrite = true)
                    stagingFile.delete()
                }
                val metaText = encodeMetaJson(
                    mapOf(
                        "kind" to info.kind,
                        "entryCount" to info.entryCount,
                        "minAbiVersion" to info.minAbiVersion,
                        "sha256PrefixHex" to info.sha256PrefixHex,
                        "blake3PrefixHex" to blake3Hex512.trim().take(24),
                        "sha512PrefixHex" to sha512Hex.trim().take(24),
                        "sourceUrl" to sourceUrl.trim().take(256),
                        "licenseLabel" to licenseLabel.trim().take(128),
                        "installedAtMs" to System.currentTimeMillis(),
                    ),
                )
                writeAtomicText(metaFile, metaText)
                runCatching { if (savedOldPrev.exists()) savedOldPrev.delete() }
                runCatching { if (savedOldPrevMeta.exists()) savedOldPrevMeta.delete() }
                InstallOutcome(
                    true,
                    targetName,
                    AppI18n.tf(
                        "overlay.store.installed",
                        "已驗證並掛載 {kind}（{count} 筆）",
                        "kind" to info.localizedKindLabel(),
                        "count" to info.entryCount,
                    ),
                )
            } catch (t: Throwable) {
                runCatching { stagingFile.delete() }
                if (movedTargetToPrev && prevFile.isFile) {
                    runCatching {
                        targetFile.delete()
                        if (!prevFile.renameTo(targetFile)) {
                            prevFile.copyTo(targetFile, overwrite = true)
                        }
                        if (hadOldPrev && savedOldPrev.isFile) {
                            prevFile.delete()
                            savedOldPrev.renameTo(prevFile)
                        }
                    }
                }
                if (movedMetaToPrev && prevMetaFile.isFile) {
                    runCatching {
                        metaFile.delete()
                        if (!prevMetaFile.renameTo(metaFile)) {
                            prevMetaFile.copyTo(metaFile, overwrite = true)
                        }
                        if (hadOldPrevMeta && savedOldPrevMeta.isFile) {
                            prevMetaFile.delete()
                            savedOldPrevMeta.renameTo(prevMetaFile)
                        }
                    }
                }
                InstallOutcome(
                    false,
                    message = AppI18n.tf("overlay.store.install_failed", "安裝失敗：{msg}", "msg" to (t.message ?: t.javaClass.simpleName)),
                )
            }
        }
    }

    fun listInstalledPacks(filesDir: File): List<InstalledPack> = synchronized(storeLock) {
        val packsDir = File(filesDir, PACKS_DIR_REL)
        if (!packsDir.isDirectory) return@synchronized emptyList()
        val metaDir = File(packsDir, META_DIR_NAME)
        val prevDir = File(packsDir, PREV_DIR_NAME)
        packsDir.listFiles()
            .orEmpty()
            .filter { it.isFile && isAllowedTargetName(it.name) }
            .sortedBy { it.name }
            .map { file ->
                val meta = runCatching {
                    val mf = File(metaDir, "${file.name}.json")
                    if (mf.isFile) decodeMetaJson(mf.readText(Charsets.UTF_8)) else null
                }.getOrNull()
                val fallbackKind = when {
                    file.name == ACTIVE_DICTPATCH_NAME -> KIND_DICTPATCH
                    file.name == ACTIVE_NGRAM_NAME -> KIND_NGRAM
                    file.name == LANG_JA_KANJI_NAME -> KIND_JA_KANJI
                    file.name.startsWith(LANG_PREFIX) -> readHeaderKindOrNull(file) ?: -1
                    else -> KIND_TOPIC_PACK
                }
                InstalledPack(
                    targetName = file.name,
                    kind = (meta?.get("kind") as? Long)?.toInt() ?: fallbackKind,
                    entryCount = (meta?.get("entryCount") as? Long)?.toInt() ?: 0,
                    minAbiVersion = (meta?.get("minAbiVersion") as? Long)?.toInt() ?: 0,
                    sizeBytes = file.length(),
                    sha256PrefixHex = meta?.get("sha256PrefixHex") as? String ?: "",
                    blake3PrefixHex = meta?.get("blake3PrefixHex") as? String ?: "",
                    sha512PrefixHex = meta?.get("sha512PrefixHex") as? String ?: "",
                    sourceUrl = meta?.get("sourceUrl") as? String ?: "",
                    licenseLabel = meta?.get("licenseLabel") as? String ?: AppI18n.t("overlay.license.unknown", "未標註"),
                    installedAtMs = (meta?.get("installedAtMs") as? Long) ?: file.lastModified(),
                    hasPrevious = File(prevDir, "${file.name}.prev").isFile,
                )
            }
    }

    /** Atomically swaps active pack with `.prev/<name>.prev` so rollback itself is reversible. */
    fun rollbackPack(filesDir: File, targetName: String): Boolean {
        if (!isAllowedTargetName(targetName)) return false
        return synchronized(storeLock) {
            val packsDir = File(filesDir, PACKS_DIR_REL)
            val metaDir = File(packsDir, META_DIR_NAME)
            val prevDir = File(packsDir, PREV_DIR_NAME)
            val activeFile = File(packsDir, targetName)
            val prevFile = File(prevDir, "$targetName.prev")
            if (!prevFile.isFile) return@synchronized false
            val tempSwap = File(packsDir, ".swap_${System.nanoTime()}.tmp")
            var movedActive = false
            var movedPrev = false
            try {
                if (activeFile.isFile) {
                    if (!activeFile.renameTo(tempSwap)) {
                        activeFile.copyTo(tempSwap, overwrite = true)
                        activeFile.delete()
                    }
                    movedActive = true
                }
                if (!prevFile.renameTo(activeFile)) {
                    prevFile.copyTo(activeFile, overwrite = true)
                    prevFile.delete()
                }
                movedPrev = true
                if (tempSwap.isFile) {
                    if (!tempSwap.renameTo(prevFile)) {
                        tempSwap.copyTo(prevFile, overwrite = true)
                        tempSwap.delete()
                    }
                }
                swapFiles(File(metaDir, "$targetName.json"), File(prevDir, "$targetName.meta.json"), packsDir)
                true
            } catch (_: Throwable) {
                if (movedPrev && !prevFile.isFile && activeFile.isFile) {
                    runCatching { activeFile.renameTo(prevFile) }
                }
                if (movedActive && !activeFile.isFile && tempSwap.isFile) {
                    runCatching { tempSwap.renameTo(activeFile) }
                }
                runCatching { tempSwap.delete() }
                false
            }
        }
    }

    fun removePack(filesDir: File, targetName: String): Boolean {
        if (!isAllowedTargetName(targetName)) return false
        return synchronized(storeLock) {
            val packsDir = File(filesDir, PACKS_DIR_REL)
            val metaDir = File(packsDir, META_DIR_NAME)
            val prevDir = File(packsDir, PREV_DIR_NAME)
            val activeFile = File(packsDir, targetName)
            val existed = activeFile.exists()
            val deleted = !existed || activeFile.delete()
            File(metaDir, "$targetName.json").delete()
            File(prevDir, "$targetName.prev").delete()
            File(prevDir, "$targetName.meta.json").delete()
            existed && deleted
        }
    }

    private fun swapFiles(a: File, b: File, scratchDir: File) {
        if (!a.isFile && !b.isFile) return
        val tmp = File(scratchDir, ".metaswap_${System.nanoTime()}.tmp")
        try {
            if (a.isFile) {
                if (!a.renameTo(tmp)) { a.copyTo(tmp, overwrite = true); a.delete() }
            }
            if (b.isFile) {
                if (!b.renameTo(a)) { b.copyTo(a, overwrite = true); b.delete() }
            }
            if (tmp.isFile) {
                if (!tmp.renameTo(b)) { tmp.copyTo(b, overwrite = true); tmp.delete() }
            }
        } finally {
            runCatching { tmp.delete() }
        }
    }

    private fun writeAtomicText(target: File, text: String) {
        val tmp = File(target.parentFile, ".${target.name}.${System.nanoTime()}.tmp")
        try {
            FileOutputStream(tmp).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
                runCatching { out.fd.sync() }
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } catch (t: Throwable) {
            runCatching { tmp.delete() }
            throw t
        }
    }

    /** Zero-dependency RFC 8259 flat object codec so JVM unit tests never hit Android `org.json` stubs. */
    private fun escapeJsonString(s: String): String {
        val sb = StringBuilder(s.length + 2).append('"')
        for (ch in s) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) {
                    sb.append("\\u%04x".format(ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
        return sb.append('"').toString()
    }

    private fun encodeMetaJson(fields: Map<String, Any>): String {
        val sb = StringBuilder("{")
        var first = true
        for ((k, v) in fields) {
            if (!first) sb.append(',')
            first = false
            sb.append(escapeJsonString(k)).append(':')
            when (v) {
                is Number -> sb.append(v.toLong())
                else -> sb.append(escapeJsonString(v.toString()))
            }
        }
        return sb.append('}').toString()
    }

    private fun decodeMetaJson(raw: String): Map<String, Any> {
        val out = LinkedHashMap<String, Any>()
        var i = 0
        val n = raw.length
        fun skipWs() {
            while (i < n && raw[i].isWhitespace()) i++
        }
        fun readJsonString(): String? {
            skipWs()
            if (i >= n || raw[i] != '"') return null
            i++
            val sb = StringBuilder()
            while (i < n) {
                val ch = raw[i++]
                if (ch == '"') return sb.toString()
                if (ch == '\\') {
                    if (i >= n) return null
                    when (val esc = raw[i++]) {
                        '"', '\\', '/' -> sb.append(esc)
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'u' -> {
                            if (i + 4 > n) return null
                            val hex = raw.substring(i, i + 4)
                            i += 4
                            hex.toIntOrNull(16)?.let { sb.append(it.toChar()) } ?: return null
                        }
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(ch)
                }
            }
            return null
        }
        skipWs()
        if (i >= n || raw[i] != '{') return out
        i++
        while (i < n) {
            skipWs()
            if (i < n && raw[i] == '}') break
            val key = readJsonString() ?: break
            skipWs()
            if (i >= n || raw[i] != ':') break
            i++
            skipWs()
            if (i >= n) break
            if (raw[i] == '"') {
                val valStr = readJsonString() ?: break
                out[key] = valStr
            } else {
                val start = i
                if (raw[i] == '-') i++
                while (i < n && raw[i].isDigit()) i++
                raw.substring(start, i).toLongOrNull()?.let { out[key] = it }
            }
            skipWs()
            if (i < n && raw[i] == ',') i++
        }
        return out
    }
}

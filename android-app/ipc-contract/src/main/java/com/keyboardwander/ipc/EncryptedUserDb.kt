package com.keyboardwander.ipc

import android.app.KeyguardManager
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.UserManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Bank-grade SQLCipher (AES-256) encrypted UserDb stored strictly in Credential-Encrypted (CE) storage.
 *
 * Security & Compliance invariants (AGENTS.md §2.3, §3.3; MASTER-BLUEPRINT.md §4.2.5):
 *  - SQLCipher Community Edition (BSD-style license), AES-256-CBC + HMAC-SHA512 + PBKDF2-HMAC-SHA512.
 *  - 256-bit random DB passphrase wrapped by AndroidKeyStore AES-256-GCM:
 *      * Prefers hardware StrongBox on API 28+, gracefully falls back to TEE if unavailable.
 *      * Enables setUnlockedDeviceRequired(true) ONLY on API 35+ with secure lock screen
 *        (explicitly avoiding Android 12-14 KeyStore bug).
 *  - Strictly fail-closed during Direct Boot (BFU) and on Device-Protected (DE) contexts.
 *  - Zero plaintext .userdb.txt snapshots ever written; PRAGMA secure_delete = ON; TRUNCATE journal.
 *  - Cross-process FileChannel lock so :ime and :app-settings safely share fk_user.db without SQLITE_BUSY.
 */
object EncryptedUserDb {

    const val GROUP_ALL = "all"
    const val GROUP_EN = "en"
    const val GROUP_ZH_TW = "zh_tw"
    const val GROUP_ZH_CN = "zh_cn"
    const val GROUP_VOICE_PUNCT = "voice_punct"
    const val MAX_VOICE_PUNCT_RULES = 64

    val ALL_GROUPS: List<Pair<String, String>> = listOf(
        GROUP_ALL to "所有語言",
        GROUP_EN to "英文",
        GROUP_ZH_TW to "繁體中文",
        GROUP_ZH_CN to "簡體中文",
    )

    fun localizedGroupLabel(groupKey: String): String = when (groupKey) {
        GROUP_ALL -> AppI18n.t("vault.lang.all", "所有語言")
        GROUP_EN -> AppI18n.t("vault.lang.en", "英文")
        GROUP_ZH_TW -> AppI18n.t("vault.lang.zh_tw", "繁體中文")
        GROUP_ZH_CN -> AppI18n.t("vault.lang.zh_cn", "簡體中文")
        else -> groupKey
    }

    const val NS_ZHUYIN = "zh"
    const val NS_PINYIN = "py"
    const val NS_CTX1 = "ctx1"
    const val NS_CTX2 = "ctx2"
    const val NS_ZH_SYL = "zh_syl"
    const val NS_ZH_CTX = "zh_ctx"

    private const val DB_FILE_NAME = "fk_user.db"
    private const val KEY_WRAP_FILE_NAME = "fk_user_db.key.enc"
    private const val LOCK_FILE_NAME = "fk_user_db.lock"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS_STRONGBOX = "keyboardwander_sqlcipher_wrap_sb_v1"
    private const val KEY_ALIAS_TEE = "keyboardwander_sqlcipher_wrap_tee_v1"
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val SCHEMA_VERSION = 3
    const val MAX_BOOST_ROWS = 6144
    const val MAX_USER_PHRASES = 10_000
    const val MAX_USER_PHRASES_UTF8_BYTES = 1_900_000
    const val MAX_PHRASE_LEN = 32
    const val MAX_READING_LEN = 128
    const val SOURCE_MANUAL = "manual"
    const val SOURCE_EXTERNAL = "external"
    const val SOURCE_AUTO = "auto"
    private const val MAX_SHORTCUTS = 500
    private const val MAX_TRIGGER_LEN = 32
    private const val MAX_EXPANSION_LEN = 512

    internal const val PERSONAL_SHORTCUT_TABLE_SQL = """
        CREATE TABLE IF NOT EXISTS personal_shortcut (
            group_code TEXT NOT NULL,
            trigger_key TEXT NOT NULL,
            expansion TEXT NOT NULL,
            updated_at INTEGER NOT NULL,
            PRIMARY KEY (group_code, trigger_key)
        );
    """
    internal const val COL_GROUP_CODE = "group_code"
    internal const val COL_TRIGGER_KEY = "trigger_key"
    internal const val COL_EXPANSION = "expansion"
    internal const val COL_UPDATED_AT = "updated_at"
    internal const val SQL_COUNT_VOICE_RULE_BY_TRIGGER =
        "SELECT COUNT(*) FROM personal_shortcut WHERE group_code = ? AND trigger_key = ?"
    internal const val SQL_COUNT_VOICE_RULES =
        "SELECT COUNT(*) FROM personal_shortcut WHERE group_code = ?"
    internal const val SQL_USER_PHRASE_SOURCE_MERGE =
        "CASE " +
            "WHEN user_phrase.source = 'manual' OR excluded.source = 'manual' THEN 'manual' " +
            "WHEN user_phrase.source = 'external' OR excluded.source = 'external' THEN 'external' " +
            "WHEN user_phrase.source = 'auto' OR excluded.source = 'auto' THEN 'auto' " +
            "ELSE 'external' END"
    internal const val SQL_USER_PHRASE_PRIORITY_ORDER =
        "CASE WHEN source = 'manual' THEN 0 WHEN source = 'auto' THEN 1 ELSE 2 END ASC, weight DESC, updated_at DESC"

    private const val TAG = "KeyboardWanderUserDb"
    private val inProcessLock = Any()
    @Volatile private var nativeLoaded = false
    @Volatile private var lastErrorDetail: String? = null
    // Persistent SQLCipher handle & stamp-validated caches eliminate repeated StrongBox + 256k-iter PBKDF2
    // opens while the device is unlocked. Closed immediately on screen-off / background trim / destroy / wipeAll.
    private var cachedDb: SQLiteDatabase? = null
    private var cachedDbPath: String? = null
    private var cachedDbFileKey: Any? = null
    private var cachedDbTier: String = ""
    @Volatile private var cachedStatusKey: String? = null
    internal data class FileStamp(
        val dbExists: Boolean,
        val dbMtimeNs: Long,
        val dbSize: Long,
        val dbFileKey: Any?,
        val journalExists: Boolean,
        val journalMtimeNs: Long,
        val journalSize: Long,
        val journalFileKey: Any?,
    ) {
        fun toCompactHash(): Long {
            if (!dbExists && !journalExists) return 0L
            val dbFkey = dbFileKey?.hashCode()?.toLong() ?: 0L
            val jFkey = journalFileKey?.hashCode()?.toLong() ?: 0L
            val dbPart = dbMtimeNs xor (dbSize shl 20) xor (dbFkey shl 32)
            val jPart = if (journalExists) {
                (journalMtimeNs * 31L) xor (journalSize shl 18) xor (jFkey shl 30) xor 0x5A5A5A5AL
            } else {
                0L
            }
            return dbPart xor jPart
        }
    }

    @Volatile private var cachedStatusStamp: FileStamp? = null
    @Volatile private var cachedStatusValue: DbStatus? = null
    @Volatile private var cachedShortcutsKey: String? = null
    @Volatile private var cachedShortcutsStamp: FileStamp? = null
    @Volatile private var cachedAllShortcuts: List<ShortcutEntry>? = null

    data class BoostEntry(
        val ns: String,
        val key: String,
        val phrase: String,
        val count: Int,
    )

    data class ShortcutEntry(
        val group: String,
        val trigger: String,
        val expansion: String,
    )

    data class UserPhraseEntry(
        val phrase: String,
        val reading: String,
        val weight: Int = 100,
        val source: String = SOURCE_MANUAL,
    )

    data class DbStatus(
        val mounted: Boolean,
        val hardwareTier: String,
        val boostCount: Int,
        val shortcutCount: Int,
        val errorDetail: String? = null,
        val userPhraseCount: Int = 0,
    )

    fun lastError(): String? = lastErrorDetail

    fun isUserUnlocked(context: Context): Boolean =
        UserUnlockCache.isUserUnlocked(context, fallbackWhenServiceMissing = false)

    fun closeSessionCache() {
        synchronized(inProcessLock) {
            closeCachedDbLocked()
            invalidateReadCachesLocked()
        }
    }

    private fun closeCachedDbLocked() {
        val db = cachedDb
        cachedDb = null
        cachedDbPath = null
        cachedDbFileKey = null
        cachedDbTier = ""
        if (db != null) {
            runCatching { db.close() }
        }
    }

    private fun invalidateReadCachesLocked() {
        cachedStatusKey = null
        cachedStatusStamp = null
        cachedStatusValue = null
        cachedShortcutsKey = null
        cachedShortcutsStamp = null
        cachedAllShortcuts = null
    }

    private fun dbFileKey(f: File): Any? =
        if (!f.isFile) null else runCatching {
            Files.readAttributes(f.toPath(), BasicFileAttributes::class.java).fileKey()
        }.getOrNull()

    private fun readFileAttrs(f: File): Triple<Long, Long, Any?> {
        if (!f.isFile) return Triple(0L, 0L, null)
        return runCatching {
            val attrs = Files.readAttributes(f.toPath(), BasicFileAttributes::class.java)
            val mtimeNs = attrs.lastModifiedTime().to(java.util.concurrent.TimeUnit.NANOSECONDS)
            Triple(mtimeNs, attrs.size(), attrs.fileKey())
        }.getOrElse {
            Triple(f.lastModified() * 1_000_000L, f.length(), null)
        }
    }

    internal fun dbStampForDir(dir: File): FileStamp {
        // EncryptedUserDb uses PRAGMA journal_mode = TRUNCATE (no -wal file); track db + -journal.
        val dbFile = File(dir, DB_FILE_NAME)
        val journalFile = File(dir, "$DB_FILE_NAME-journal")
        val dbExists = dbFile.isFile
        val journalExists = journalFile.isFile
        val (dbMtimeNs, dbSize, dbKey) = if (dbExists) readFileAttrs(dbFile) else Triple(0L, 0L, null)
        val (jMtimeNs, jSize, jKey) = if (journalExists) readFileAttrs(journalFile) else Triple(0L, 0L, null)
        return FileStamp(
            dbExists = dbExists,
            dbMtimeNs = dbMtimeNs,
            dbSize = dbSize,
            dbFileKey = dbKey,
            journalExists = journalExists,
            journalMtimeNs = jMtimeNs,
            journalSize = jSize,
            journalFileKey = jKey,
        )
    }

    private fun ceFilesDir(context: Context): File? {
        if (context.isDeviceProtectedStorage) return null
        if (!isUserUnlocked(context)) return null
        return runCatching { context.filesDir }.getOrNull()
    }

    private fun ensureSqlCipherLoaded() {
        if (nativeLoaded) return
        synchronized(inProcessLock) {
            if (!nativeLoaded) {
                System.loadLibrary("sqlcipher")
                nativeLoaded = true
            }
        }
    }

    private fun isDeviceSecure(context: Context): Boolean {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return false
        return km.isDeviceSecure
    }

    private fun loadExistingKey(ks: KeyStore, alias: String): SecretKey? {
        return runCatching { ks.getKey(alias, null) as? SecretKey }.getOrNull()
    }

    private fun generateTeeKey(requireUnlocked: Boolean): SecretKey {
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val builder = KeyGenParameterSpec.Builder(
            KEY_ALIAS_TEE,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
        if (requireUnlocked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            builder.setUnlockedDeviceRequired(true)
        }
        kg.init(builder.build())
        return kg.generateKey()
    }

    private fun resolveOrCreateWrappingKey(context: Context): Pair<SecretKey, String> {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        loadExistingKey(ks, KEY_ALIAS_STRONGBOX)?.let { return it to "StrongBox" }
        loadExistingKey(ks, KEY_ALIAS_TEE)?.let { return it to "TEE" }

        // Only set setUnlockedDeviceRequired on Android 15+ (API 35+) when device has a secure lock screen
        // to avoid known Android 12-14 KeyStore UserNotAuthenticatedException bug (MASTER-BLUEPRINT §4.2.5).
        val requireUnlocked = Build.VERSION.SDK_INT >= 35 && isDeviceSecure(context)

        // Try hardware StrongBox first (API 28+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val sbKey = runCatching {
                val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
                val builder = KeyGenParameterSpec.Builder(
                    KEY_ALIAS_STRONGBOX,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setIsStrongBoxBacked(true)
                if (requireUnlocked) {
                    builder.setUnlockedDeviceRequired(true)
                }
                kg.init(builder.build())
                kg.generateKey()
            }.getOrNull()
            if (sbKey != null) return sbKey to "StrongBox"
        }

        // Fallback to TEE hardware-backed KeyStore (gracefully drop setUnlockedDeviceRequired if OEM KeyStore rejects it)
        val teeKey = runCatching { generateTeeKey(requireUnlocked) }
            .getOrElse { generateTeeKey(requireUnlocked = false) }
        return teeKey to "TEE"
    }

    private fun wrapPassphraseWithFallback(
        context: Context,
        initialKey: SecretKey,
        initialTier: String,
        hexKey: ByteArray,
    ): Pair<ByteArray, String> {
        fun encryptWith(key: SecretKey): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val ct = cipher.doFinal(hexKey)
            val blob = ByteArray(iv.size + ct.size)
            System.arraycopy(iv, 0, blob, 0, iv.size)
            System.arraycopy(ct, 0, blob, iv.size, ct.size)
            return blob
        }

        // First attempt with resolved key (StrongBox or TEE)
        val firstAttempt = runCatching { encryptWith(initialKey) to initialTier }
        if (firstAttempt.isSuccess) return firstAttempt.getOrThrow()

        // If StrongBox or API-35 unlockedDeviceRequired key failed at Cipher.init/doFinal on an OEM ROM,
        // clean up the unusable alias and fall back cleanly to standard TEE hardware-backed AES-256-GCM.
        runCatching {
            val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            if (initialTier == "StrongBox" && ks.containsAlias(KEY_ALIAS_STRONGBOX)) {
                ks.deleteEntry(KEY_ALIAS_STRONGBOX)
            }
            if (ks.containsAlias(KEY_ALIAS_TEE)) {
                ks.deleteEntry(KEY_ALIAS_TEE)
            }
        }
        val fallbackTeeKey = generateTeeKey(requireUnlocked = false)
        return encryptWith(fallbackTeeKey) to "TEE"
    }

    private fun getOrCreateDbPassphraseLocked(context: Context, dir: File): Pair<ByteArray, String> {
        val (wrapKey, tier) = resolveOrCreateWrappingKey(context)
        val keyFile = File(dir, KEY_WRAP_FILE_NAME)
        val dbFile = File(dir, DB_FILE_NAME)
        if (keyFile.isFile) {
            val blob = keyFile.readBytes()
            if (blob.size <= GCM_IV_BYTES + 16) {
                throw IllegalStateException("Wrapped SQLCipher key file corrupted (${blob.size}B); refusing destructive rotation")
            }
            val iv = blob.copyOfRange(0, GCM_IV_BYTES)
            val ct = blob.copyOfRange(GCM_IV_BYTES, blob.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, wrapKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            val rawKey = cipher.doFinal(ct)
            return rawKey to tier
        }
        if (dbFile.isFile && dbFile.length() > 0L) {
            throw IllegalStateException("Existing encrypted DB present without key wrapper; refusing destructive key regeneration")
        }

        // Generate 32-byte cryptographically strong random key -> 64 hex ASCII bytes for SQLCipher
        val randomBytes = ByteArray(32)
        SecureRandom().nextBytes(randomBytes)
        val hexKey = ByteArray(64)
        var persistSucceeded = false
        try {
            val hexChars = "0123456789abcdef".toByteArray(Charsets.US_ASCII)
            for (i in 0 until 32) {
                val v = randomBytes[i].toInt() and 0xFF
                hexKey[i * 2] = hexChars[v ushr 4]
                hexKey[i * 2 + 1] = hexChars[v and 0x0F]
            }
            randomBytes.fill(0)

            val (blob, actualTier) = wrapPassphraseWithFallback(context, wrapKey, tier, hexKey)

            val tmp = File(dir, "$KEY_WRAP_FILE_NAME.${Process.myPid()}.${System.nanoTime()}.tmp")
            FileOutputStream(tmp).use { fos ->
                fos.write(blob)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            if (!tmp.renameTo(keyFile)) {
                tmp.delete()
                throw IllegalStateException("Failed to persist wrapped SQLCipher key")
            }
            persistSucceeded = true
            return hexKey to actualTier
        } finally {
            randomBytes.fill(0)
            if (!persistSucceeded) hexKey.fill(0)
        }
    }

    private inline fun <T> withCrossProcessLock(dir: File, block: () -> T): T {
        synchronized(inProcessLock) {
            dir.mkdirs()
            val lockFile = File(dir, LOCK_FILE_NAME)
            RandomAccessFile(lockFile, "rw").use { raf ->
                raf.channel.lock().use {
                    return block()
                }
            }
        }
    }

    private inline fun <T> withEncryptedDb(
        context: Context,
        block: (db: SQLiteDatabase, hardwareTier: String) -> T,
    ): T? {
        val dir = ceFilesDir(context)
        if (dir == null) {
            lastErrorDetail = null
            return null
        }
        return runCatching {
            ensureSqlCipherLoaded()
            withCrossProcessLock(dir) {
                val dbFile = File(dir, DB_FILE_NAME)
                val targetPath = dbFile.absolutePath
                val curFileKey = dbFileKey(dbFile)
                val existing = cachedDb
                val canReuse = existing != null &&
                    existing.isOpen &&
                    cachedDbPath == targetPath &&
                    dbFile.isFile &&
                    (cachedDbFileKey == null || curFileKey == null || cachedDbFileKey == curFileKey)

                val db: SQLiteDatabase
                val tier: String
                if (canReuse) {
                    db = existing!!
                    tier = cachedDbTier
                } else {
                    closeCachedDbLocked()
                    val (passphrase, resolvedTier) = getOrCreateDbPassphraseLocked(context, dir)
                    val opened = try {
                        SQLiteDatabase.openOrCreateDatabase(dbFile, passphrase, null, null, null)
                    } finally {
                        passphrase.fill(0)
                    }
                    try {
                        ensureSchemaLocked(opened)
                    } catch (t: Throwable) {
                        runCatching { opened.close() }
                        throw t
                    }
                    cachedDb = opened
                    cachedDbPath = targetPath
                    cachedDbFileKey = dbFileKey(dbFile)
                    cachedDbTier = resolvedTier
                    db = opened
                    tier = resolvedTier
                }

                lastErrorDetail = null
                try {
                    block(db, tier)
                } catch (t: Throwable) {
                    // Drop the cached handle on unexpected SQLite failure so the next call recovers cleanly
                    closeCachedDbLocked()
                    invalidateReadCachesLocked()
                    throw t
                }
            }
        }.onFailure { err ->
            val msg = "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
            lastErrorDetail = msg
            runCatching { Log.w(TAG, "withEncryptedDb failed: $msg") }
        }.getOrNull()
    }

    private fun execPragmaQuery(db: SQLiteDatabase, pragmaSql: String) {
        // SQLite/SQLCipher PRAGMAs such as secure_delete and journal_mode return a result row.
        // Using db.execSQL() throws SQLiteException ("Queries can be performed using rawQuery only").
        db.rawQuery(pragmaSql, null).use { c ->
            c.moveToFirst()
        }
    }

    private fun ensureSchemaLocked(db: SQLiteDatabase) {
        execPragmaQuery(db, "PRAGMA busy_timeout = 3000;")
        execPragmaQuery(db, "PRAGMA secure_delete = ON;")
        execPragmaQuery(db, "PRAGMA journal_mode = TRUNCATE;")
        if (db.version < SCHEMA_VERSION) {
            db.beginTransaction()
            try {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS selection_boost (
                        ns TEXT NOT NULL,
                        reading_key TEXT NOT NULL,
                        phrase TEXT NOT NULL,
                        boost_count INTEGER NOT NULL DEFAULT 1,
                        updated_at INTEGER NOT NULL,
                        PRIMARY KEY (ns, reading_key, phrase)
                    );
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE INDEX IF NOT EXISTS idx_selection_boost_rank
                    ON selection_boost(boost_count DESC, updated_at DESC);
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE INDEX IF NOT EXISTS idx_selection_boost_ns_key
                    ON selection_boost(ns, reading_key, boost_count DESC, updated_at DESC);
                    """.trimIndent(),
                )
                db.execSQL(PERSONAL_SHORTCUT_TABLE_SQL.trimIndent())
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS user_phrase (
                        phrase TEXT NOT NULL,
                        reading TEXT NOT NULL,
                        weight INTEGER NOT NULL DEFAULT 100,
                        source TEXT NOT NULL DEFAULT 'manual',
                        updated_at INTEGER NOT NULL,
                        PRIMARY KEY (phrase, reading)
                    );
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE INDEX IF NOT EXISTS idx_user_phrase_rank
                    ON user_phrase(weight DESC, updated_at DESC);
                    """.trimIndent(),
                )
                db.version = SCHEMA_VERSION
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    private fun secureDelete(file: File) {
        if (!file.isFile) return
        runCatching {
            val len = file.length()
            if (len > 0L && len <= 16L * 1024L * 1024L) {
                RandomAccessFile(file, "rws").use { raf ->
                    raf.seek(0L)
                    val zeroBuf = ByteArray(minOf(len, 65536L).toInt())
                    var rem = len
                    while (rem > 0L) {
                        val n = minOf(rem, zeroBuf.size.toLong()).toInt()
                        raf.write(zeroBuf, 0, n)
                        rem -= n
                    }
                }
            }
            file.delete()
        }
    }

    fun normalizeGroup(group: String): String = when (group.trim().lowercase()) {
        GROUP_EN -> GROUP_EN
        GROUP_ZH_TW -> GROUP_ZH_TW
        GROUP_ZH_CN -> GROUP_ZH_CN
        GROUP_VOICE_PUNCT -> GROUP_VOICE_PUNCT
        else -> GROUP_ALL
    }

    fun normalizePhraseSource(source: String): String = when (source.trim().lowercase()) {
        SOURCE_EXTERNAL -> SOURCE_EXTERNAL
        SOURCE_AUTO -> SOURCE_AUTO
        else -> SOURCE_MANUAL
    }

    /**
     * Validates and trims a personal phrase value before DB storage or McBopomofo formatting.
     * Rejects empty, oversized, whitespace, NUL, and control characters so lines remain well-formed.
     */
    fun sanitizePhraseToken(raw: String): String? {
        val s = raw.trim()
        if (s.isEmpty() || s.length > MAX_PHRASE_LEN) return null
        if (s.startsWith('#') || s.startsWith("MACRO@")) return null
        for (ch in s) {
            if (ch <= ' ' || ch == '\u007f' || ch == '\u3000') return null
        }
        return s
    }

    /**
     * Validates a hyphen-separated Bopomofo reading key for McBopomofoLM (e.g. "ㄐㄧㄢˋ-ㄇㄢˋ").
     * Strictly allows Bopomofo symbols U+3105..U+3129 plus tone marks {ˊ, ˇ, ˋ, ˙} and '-'.
     */
    fun sanitizeReadingToken(raw: String): String? {
        val s = raw.trim()
        if (s.isEmpty() || s.length > MAX_READING_LEN) return null
        if (s.startsWith('-') || s.endsWith('-')) return null
        val syllables = s.split('-')
        if (syllables.isEmpty() || syllables.size > 16) return null
        for (syl in syllables) {
            if (syl.isEmpty() || syl.length > 4) return null
            var toneCount = 0
            var symCount = 0
            for (idx in syl.indices) {
                when (syl[idx]) {
                    in '\u3105'..'\u3129' -> symCount++
                    'ˊ', 'ˇ', 'ˋ', '˙' -> {
                        if (idx != syl.lastIndex) return null
                        toneCount++
                    }
                    else -> return null
                }
            }
            if (symCount == 0 || toneCount > 1) return null
        }
        return s
    }

    fun sourceCodeForEngine(source: String): String = when (normalizePhraseSource(source)) {
        SOURCE_MANUAL -> "m"
        SOURCE_AUTO -> "a"
        else -> "e"
    }

    /** Pure serializer producing CompositeLanguageModel in-memory lines ("phrase reading weight src\n"),
     *  bounded strictly by [maxUtf8Bytes] (< C++ 2 MiB hard cap) so highest-priority rows stay loaded. */
    fun formatForMcBopomofo(
        entries: List<UserPhraseEntry>,
        maxUtf8Bytes: Int = MAX_USER_PHRASES_UTF8_BYTES,
    ): String {
        if (entries.isEmpty() || maxUtf8Bytes <= 0) return ""
        val sb = StringBuilder(minOf(entries.size * 34, maxUtf8Bytes))
        var usedBytes = 0
        for (entry in entries) {
            val p = sanitizePhraseToken(entry.phrase) ?: continue
            val r = sanitizeReadingToken(entry.reading) ?: continue
            val w = entry.weight.coerceIn(1, 1_000_000)
            val src = sourceCodeForEngine(entry.source)
            val line = "$p $r $w $src\n"
            val lineBytes = line.toByteArray(Charsets.UTF_8).size
            if (usedBytes + lineBytes > maxUtf8Bytes) break
            sb.append(line)
            usedBytes += lineBytes
        }
        return sb.toString()
    }

    fun getStatus(context: Context): DbStatus {
        val dir = ceFilesDir(context)
        if (dir != null) {
            val stamp = dbStampForDir(dir)
            val snap = cachedStatusValue
            if (snap != null && cachedStatusKey == dir.absolutePath && cachedStatusStamp == stamp) {
                return snap
            }
        }
        return withEncryptedDb(context) { db, tier ->
            val status = queryStatusLocked(db, tier)
            if (dir != null) {
                cachedStatusKey = dir.absolutePath
                cachedStatusStamp = dbStampForDir(dir)
                cachedStatusValue = status
            }
            status
        } ?: DbStatus(
            mounted = false,
            hardwareTier = if (isUserUnlocked(context) && !context.isDeviceProtectedStorage) "InitError" else "BFU/Locked",
            boostCount = 0,
            shortcutCount = 0,
            errorDetail = lastErrorDetail,
        )
    }

    private fun queryStatusLocked(db: SQLiteDatabase, tier: String): DbStatus {
        var boosts = 0
        var shortcuts = 0
        var userPhrases = 0
        db.rawQuery("SELECT COUNT(*) FROM selection_boost", null).use { c ->
            if (c.moveToFirst()) boosts = c.getInt(0)
        }
        db.rawQuery("SELECT COUNT(*) FROM personal_shortcut", null).use { c ->
            if (c.moveToFirst()) shortcuts = c.getInt(0)
        }
        db.rawQuery("SELECT COUNT(*) FROM user_phrase", null).use { c ->
            if (c.moveToFirst()) userPhrases = c.getInt(0)
        }
        return DbStatus(
            mounted = true,
            hardwareTier = tier,
            boostCount = boosts,
            shortcutCount = shortcuts,
            userPhraseCount = userPhrases,
        )
    }

    private fun queryAllShortcutsLocked(db: SQLiteDatabase): List<ShortcutEntry> {
        val out = ArrayList<ShortcutEntry>()
        db.rawQuery(
            "SELECT group_code, trigger_key, expansion FROM personal_shortcut " +
                "ORDER BY updated_at DESC LIMIT ?",
            arrayOf(MAX_SHORTCUTS.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    ShortcutEntry(
                        group = c.getString(0),
                        trigger = c.getString(1),
                        expansion = c.getString(2),
                    ),
                )
            }
        }
        return out
    }

    /** Loads status + filtered shortcuts under a single lock/handle (used by EncryptedVaultSection). */
    fun loadVaultSnapshot(context: Context, groupFilter: String? = null): Pair<DbStatus, List<ShortcutEntry>> {
        val dir = ceFilesDir(context)
        val normFilter = groupFilter?.let { normalizeGroup(it) }
        if (dir != null) {
            val stamp = dbStampForDir(dir)
            val st = cachedStatusValue
            val sc = cachedAllShortcuts
            if (st != null && sc != null &&
                cachedStatusKey == dir.absolutePath && cachedStatusStamp == stamp &&
                cachedShortcutsKey == dir.absolutePath && cachedShortcutsStamp == stamp
            ) {
                val filtered = if (normFilter != null) sc.filter { it.group == normFilter } else sc
                return st to filtered
            }
        }
        val loaded = withEncryptedDb(context) { db, tier ->
            val st = queryStatusLocked(db, tier)
            val allSc = queryAllShortcutsLocked(db)
            if (dir != null) {
                val postStamp = dbStampForDir(dir)
                cachedStatusKey = dir.absolutePath
                cachedStatusStamp = postStamp
                cachedStatusValue = st
                cachedShortcutsKey = dir.absolutePath
                cachedShortcutsStamp = postStamp
                cachedAllShortcuts = allSc
            }
            val filtered = if (normFilter != null) allSc.filter { it.group == normFilter } else allSc
            st to filtered
        }
        return loaded ?: (
            DbStatus(
                mounted = false,
                hardwareTier = if (isUserUnlocked(context) && !context.isDeviceProtectedStorage) "InitError" else "BFU/Locked",
                boostCount = 0,
                shortcutCount = 0,
                errorDetail = lastErrorDetail,
            ) to emptyList()
            )
    }

    fun loadTopBoosts(context: Context, limit: Int = 2048): List<BoostEntry> {
        val capped = limit.coerceIn(1, MAX_BOOST_ROWS)
        val ctxCap = minOf(capped, 1024)
        return withEncryptedDb(context) { db, _ ->
            val out = ArrayList<BoostEntry>()
            fun queryInto(sql: String, args: Array<String>) {
                db.rawQuery(sql, args).use { c ->
                    while (c.moveToNext()) {
                        out.add(
                            BoostEntry(
                                ns = c.getString(0),
                                key = c.getString(1),
                                phrase = c.getString(2),
                                count = c.getInt(3).coerceAtLeast(1),
                            ),
                        )
                    }
                }
            }
            queryInto(
                "SELECT ns, reading_key, phrase, boost_count FROM selection_boost " +
                    "WHERE ns NOT IN (?, ?) ORDER BY boost_count DESC, updated_at DESC LIMIT ?",
                arrayOf(NS_CTX1, NS_CTX2, capped.toString()),
            )
            queryInto(
                "SELECT ns, reading_key, phrase, boost_count FROM selection_boost " +
                    "WHERE ns IN (?, ?) ORDER BY boost_count DESC, updated_at DESC LIMIT ?",
                arrayOf(NS_CTX2, NS_CTX1, ctxCap.toString()),
            )
            out
        } ?: emptyList()
    }

    fun dbLastModified(context: Context): Long {
        val dir = ceFilesDir(context) ?: return 0L
        return dbStampForDir(dir).toCompactHash()
    }

    fun recordBoost(context: Context, ns: String, key: String, phrase: String): Boolean =
        recordBoostBatch(context, listOf(Triple(ns, key, phrase)))

    fun recordBoostBatch(context: Context, items: List<Triple<String, String, String>>): Boolean {
        val valid = items.filter { (ns, key, phrase) ->
            ns.isNotEmpty() && key.isNotEmpty() && phrase.isNotEmpty() &&
                key.length <= 128 && phrase.length <= 256
        }
        if (valid.isEmpty()) return false
        val now = System.currentTimeMillis()
        return withEncryptedDb(context) { db, _ ->
            db.beginTransaction()
            try {
                for ((ns, key, phrase) in valid) {
                    db.execSQL(
                        """
                        INSERT INTO selection_boost(ns, reading_key, phrase, boost_count, updated_at)
                        VALUES (?, ?, ?, 1, ?)
                        ON CONFLICT(ns, reading_key, phrase) DO UPDATE SET
                            boost_count = MIN(boost_count + 1, 1000000),
                            updated_at = excluded.updated_at
                        """.trimIndent(),
                        arrayOf<Any>(ns, key, phrase, now),
                    )
                }
                // Keep DB bounded to MAX_BOOST_ROWS (run once per batch instead of per keystroke!)
                db.execSQL(
                    """
                    DELETE FROM selection_boost WHERE rowid IN (
                        SELECT rowid FROM selection_boost
                        ORDER BY boost_count DESC, updated_at DESC
                        LIMIT -1 OFFSET ?
                    )
                    """.trimIndent(),
                    arrayOf(MAX_BOOST_ROWS),
                )
                db.setTransactionSuccessful()
                invalidateReadCachesLocked()
                true
            } finally {
                db.endTransaction()
            }
        } ?: false
    }

    fun clearBoosts(context: Context): Boolean {
        return withEncryptedDb(context) { db, _ ->
            db.execSQL("DELETE FROM selection_boost")
            db.execSQL("VACUUM")
            invalidateReadCachesLocked()
            true
        } ?: false
    }

    internal fun buildBoostWhere(
        nsFilter: String?,
        searchQuery: String,
    ): Pair<String, ArrayList<String>> {
        val q = searchQuery.trim()
        val ns = nsFilter?.trim()?.takeIf { it.isNotEmpty() }
        val clauses = ArrayList<String>()
        val args = ArrayList<String>()
        if (ns != null) {
            when (ns) {
                "ctx" -> {
                    clauses.add("(ns = ? OR ns = ? OR ns = ?)")
                    args.add(NS_CTX1)
                    args.add(NS_CTX2)
                    args.add(NS_ZH_CTX)
                }
                NS_ZHUYIN -> {
                    clauses.add("(ns = ? OR ns = ?)")
                    args.add(NS_ZHUYIN)
                    args.add(NS_ZH_SYL)
                }
                else -> {
                    clauses.add("ns = ?")
                    args.add(ns)
                }
            }
        }
        if (q.isNotEmpty()) {
            val escaped = q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
            val pattern = "%$escaped%"
            clauses.add("(phrase LIKE ? ESCAPE '\\' OR reading_key LIKE ? ESCAPE '\\')")
            args.add(pattern)
            args.add(pattern)
        }
        val whereSql = if (clauses.isEmpty()) "" else "WHERE " + clauses.joinToString(" AND ")
        return whereSql to args
    }

    /**
     * Searches learned word/context boosts inside the encrypted CE vault (FLAG_SECURE UI only).
     * Supports offset pagination up to [MAX_BOOST_ROWS]. Strictly parameterized SQL; zero plaintext files.
     */
    fun queryBoosts(
        context: Context,
        nsFilter: String? = null,
        searchQuery: String = "",
        limit: Int = 30,
        offset: Int = 0,
    ): List<BoostEntry> {
        val capped = limit.coerceIn(1, MAX_BOOST_ROWS)
        val safeOffset = offset.coerceAtLeast(0)
        return withEncryptedDb(context) { db, _ ->
            val (whereSql, args) = buildBoostWhere(nsFilter, searchQuery)
            args.add(capped.toString())
            args.add(safeOffset.toString())
            val out = ArrayList<BoostEntry>()
            db.rawQuery(
                "SELECT ns, reading_key, phrase, boost_count FROM selection_boost $whereSql " +
                    "ORDER BY boost_count DESC, updated_at DESC LIMIT ? OFFSET ?",
                args.toTypedArray(),
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        BoostEntry(
                            ns = c.getString(0),
                            key = c.getString(1),
                            phrase = c.getString(2),
                            count = c.getInt(3).coerceAtLeast(1),
                        ),
                    )
                }
            }
            out
        } ?: emptyList()
    }

    /** Counts learned boosts matching the given namespace & search filter for paginated UI views. */
    fun countBoosts(
        context: Context,
        nsFilter: String? = null,
        searchQuery: String = "",
    ): Int {
        return withEncryptedDb(context) { db, _ ->
            val (whereSql, args) = buildBoostWhere(nsFilter, searchQuery)
            db.rawQuery(
                "SELECT COUNT(*) FROM selection_boost $whereSql",
                args.toTypedArray(),
            ).use { c ->
                if (c.moveToFirst()) c.getInt(0).coerceAtLeast(0) else 0
            }
        } ?: 0
    }

    /** Exact phrase lookup used by single-entry long-press forget (avoids LIKE wildcards & limit truncation). */
    fun queryBoostsExactPhrase(
        context: Context,
        phrase: String,
        limit: Int = 64,
    ): List<BoostEntry> {
        if (phrase.isEmpty()) return emptyList()
        val capped = limit.coerceIn(1, 200)
        return withEncryptedDb(context) { db, _ ->
            val out = ArrayList<BoostEntry>()
            db.rawQuery(
                "SELECT ns, reading_key, phrase, boost_count FROM selection_boost " +
                    "WHERE phrase = ? ORDER BY boost_count DESC, updated_at DESC LIMIT ?",
                arrayOf(phrase, capped.toString()),
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        BoostEntry(
                            ns = c.getString(0),
                            key = c.getString(1),
                            phrase = c.getString(2),
                            count = c.getInt(3).coerceAtLeast(1),
                        ),
                    )
                }
            }
            out
        } ?: emptyList()
    }

    /**
     * Pure helper building (reading_key, phrase) lookup pairs for `zh_ctx` contextual single-char
     * bigram chains given a multi-character candidate [phrase] and its Bopomofo reading [rawReading].
     * Uses codepoint iteration so CJK Extension B-F surrogate pairs are handled safely.
     */
    internal fun buildContextualChainPairs(
        phrase: String,
        rawReading: String,
    ): List<Pair<String, String>> {
        val normReading = AutoDictLearner.normalizeReadingForPhrase(rawReading) ?: return emptyList()
        val syls = normReading.split('-')
        if (syls.size < 2) return emptyList()
        val chars = ArrayList<String>(syls.size)
        var i = 0
        while (i < phrase.length) {
            val cp = Character.codePointAt(phrase, i)
            val step = Character.charCount(cp)
            chars.add(phrase.substring(i, i + step))
            i += step
        }
        if (chars.size != syls.size) return emptyList()
        val pairs = ArrayList<Pair<String, String>>(chars.size - 1)
        for (idx in 1 until chars.size) {
            pairs.add("${chars[idx - 1]}\u001f${syls[idx]}" to chars[idx])
        }
        return pairs
    }

    /**
     * Queries all `zh_ctx` bigram links in [selection_boost] that participate in recalling
     * [phrase] under [rawReading], enabling long-press candidate forget for contextual chains.
     */
    fun queryContextualChainBoosts(
        context: Context,
        phrase: String,
        rawReading: String,
    ): List<BoostEntry> {
        val pairs = buildContextualChainPairs(phrase, rawReading)
        if (pairs.isEmpty()) return emptyList()
        return withEncryptedDb(context) { db, _ ->
            val out = ArrayList<BoostEntry>(pairs.size)
            val seen = HashSet<String>(pairs.size)
            for ((key, targetChar) in pairs) {
                if (!seen.add("$key\u0000$targetChar")) continue
                db.rawQuery(
                    "SELECT ns, reading_key, phrase, boost_count FROM selection_boost " +
                        "WHERE ns = ? AND reading_key = ? AND phrase = ? LIMIT 1",
                    arrayOf(NS_ZH_CTX, key, targetChar),
                ).use { c ->
                    if (c.moveToFirst()) {
                        out.add(
                            BoostEntry(
                                ns = c.getString(0),
                                key = c.getString(1),
                                phrase = c.getString(2),
                                count = c.getInt(3).coerceAtLeast(1),
                            ),
                        )
                    }
                }
            }
            out
        } ?: emptyList()
    }

    /** Deletes a single learned frequency/habit entry and invalidates read caches. */
    fun deleteBoost(context: Context, ns: String, key: String, phrase: String): Boolean {
        if (ns.isEmpty() || key.isEmpty() || phrase.isEmpty()) return false
        return withEncryptedDb(context) { db, _ ->
            val deleted = db.delete(
                "selection_boost",
                "ns = ? AND reading_key = ? AND phrase = ?",
                arrayOf(ns, key, phrase),
            ) > 0
            if (deleted) invalidateReadCachesLocked()
            deleted
        } ?: false
    }

    fun loadShortcuts(context: Context, groupFilter: String? = null): List<ShortcutEntry> {
        val dir = ceFilesDir(context)
        val normFilter = groupFilter?.let { normalizeGroup(it) }
        if (dir != null) {
            val stamp = dbStampForDir(dir)
            val snap = cachedAllShortcuts
            if (snap != null && cachedShortcutsKey == dir.absolutePath && cachedShortcutsStamp == stamp) {
                return if (normFilter != null) snap.filter { it.group == normFilter } else snap
            }
        }
        return withEncryptedDb(context) { db, _ ->
            val all = queryAllShortcutsLocked(db)
            if (dir != null) {
                cachedShortcutsKey = dir.absolutePath
                cachedShortcutsStamp = dbStampForDir(dir)
                cachedAllShortcuts = all
            }
            if (normFilter != null) all.filter { it.group == normFilter } else all
        } ?: emptyList()
    }

    fun upsertShortcut(
        context: Context,
        group: String,
        rawTrigger: String,
        rawExpansion: String,
    ): Boolean {
        val g = normalizeGroup(group)
        val trigger = rawTrigger.trim().lowercase()
        val expansion = if (g == GROUP_VOICE_PUNCT) rawExpansion else rawExpansion.trim()
        if (trigger.isEmpty() || trigger.length > MAX_TRIGGER_LEN) return false
        if (expansion.isEmpty() || expansion.length > MAX_EXPANSION_LEN) return false
        val now = System.currentTimeMillis()
        return withEncryptedDb(context) { db, _ ->
            val cv = ContentValues().apply {
                put("group_code", g)
                put("trigger_key", trigger)
                put("expansion", expansion)
                put("updated_at", now)
            }
            db.insertWithOnConflict("personal_shortcut", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            if (g == GROUP_VOICE_PUNCT) {
                db.execSQL(
                    """
                    DELETE FROM personal_shortcut
                    WHERE group_code = ? AND rowid NOT IN (
                        SELECT rowid FROM personal_shortcut
                        WHERE group_code = ?
                        ORDER BY updated_at DESC LIMIT ?
                    )
                    """.trimIndent(),
                    arrayOf<Any>(GROUP_VOICE_PUNCT, GROUP_VOICE_PUNCT, MAX_VOICE_PUNCT_RULES),
                )
            } else {
                db.execSQL(
                    """
                    DELETE FROM personal_shortcut
                    WHERE group_code != ? AND rowid NOT IN (
                        SELECT rowid FROM personal_shortcut
                        WHERE group_code != ?
                        ORDER BY updated_at DESC LIMIT ?
                    )
                    """.trimIndent(),
                    arrayOf<Any>(GROUP_VOICE_PUNCT, GROUP_VOICE_PUNCT, MAX_SHORTCUTS),
                )
            }
            invalidateReadCachesLocked()
            true
        } ?: false
    }

    fun deleteShortcut(context: Context, group: String, trigger: String): Boolean {
        val g = normalizeGroup(group)
        val t = trigger.trim().lowercase()
        return withEncryptedDb(context) { db, _ ->
            val deleted = db.delete("personal_shortcut", "group_code = ? AND trigger_key = ?", arrayOf(g, t)) > 0
            if (deleted) invalidateReadCachesLocked()
            deleted
        } ?: false
    }

    fun loadVoicePunctRules(context: Context): List<ShortcutEntry> =
        loadShortcuts(context, groupFilter = GROUP_VOICE_PUNCT).take(MAX_VOICE_PUNCT_RULES)

    fun upsertVoicePunctRule(context: Context, rawTrigger: String, rawOutput: String): Boolean =
        upsertShortcut(context, GROUP_VOICE_PUNCT, rawTrigger, rawOutput)

    fun deleteVoicePunctRule(context: Context, trigger: String): Boolean =
        deleteShortcut(context, GROUP_VOICE_PUNCT, trigger)

    /** Lightweight fingerprint so :ime skips reloading 10k user phrases on unrelated selection_boost writes.
     *  Includes source-tier checksum so upgrading an external/auto entry to manual always invalidates cache. */
    fun getUserPhraseFingerprint(context: Context): String? {
        return withEncryptedDb(context) { db, _ ->
            db.rawQuery(
                "SELECT COUNT(*), COALESCE(MAX(updated_at), 0), COALESCE(SUM(weight), 0), " +
                    "COALESCE(SUM(CASE WHEN source = 'manual' THEN 3 WHEN source = 'auto' THEN 2 ELSE 1 END), 0) " +
                    "FROM user_phrase",
                null,
            ).use { c ->
                if (c.moveToFirst()) "${c.getInt(0)}:${c.getLong(1)}:${c.getLong(2)}:${c.getLong(3)}" else "0:0:0:0"
            }
        }
    }

    fun loadUserPhrases(context: Context, limit: Int = MAX_USER_PHRASES): List<UserPhraseEntry> {
        val capped = limit.coerceIn(1, MAX_USER_PHRASES)
        return withEncryptedDb(context) { db, _ ->
            val out = ArrayList<UserPhraseEntry>()
            db.rawQuery(
                "SELECT phrase, reading, weight, source FROM user_phrase " +
                    "ORDER BY $SQL_USER_PHRASE_PRIORITY_ORDER LIMIT ?",
                arrayOf(capped.toString()),
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        UserPhraseEntry(
                            phrase = c.getString(0),
                            reading = c.getString(1),
                            weight = c.getInt(2).coerceIn(1, 1_000_000),
                            source = normalizePhraseSource(c.getString(3)),
                        ),
                    )
                }
            }
            out
        } ?: emptyList()
    }

    fun queryUserPhrases(
        context: Context,
        searchQuery: String = "",
        sourceFilter: String? = null,
        limit: Int = 40,
    ): List<UserPhraseEntry> {
        val capped = limit.coerceIn(1, 200)
        val q = searchQuery.trim()
        val src = sourceFilter?.trim()?.takeIf { it == SOURCE_MANUAL || it == SOURCE_EXTERNAL || it == SOURCE_AUTO }
        return withEncryptedDb(context) { db, _ ->
            val clauses = ArrayList<String>()
            val args = ArrayList<String>()
            if (src != null) {
                clauses.add("source = ?")
                args.add(src)
            }
            if (q.isNotEmpty()) {
                val escaped = q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
                val pattern = "%$escaped%"
                clauses.add("(phrase LIKE ? ESCAPE '\\' OR reading LIKE ? ESCAPE '\\')")
                args.add(pattern)
                args.add(pattern)
            }
            val whereSql = if (clauses.isEmpty()) "" else "WHERE " + clauses.joinToString(" AND ")
            args.add(capped.toString())
            val out = ArrayList<UserPhraseEntry>()
            db.rawQuery(
                "SELECT phrase, reading, weight, source FROM user_phrase $whereSql " +
                    "ORDER BY weight DESC, updated_at DESC LIMIT ?",
                args.toTypedArray(),
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        UserPhraseEntry(
                            phrase = c.getString(0),
                            reading = c.getString(1),
                            weight = c.getInt(2).coerceIn(1, 1_000_000),
                            source = normalizePhraseSource(c.getString(3)),
                        ),
                    )
                }
            }
            out
        } ?: emptyList()
    }

    private fun upsertUserPhraseRowLocked(
        db: SQLiteDatabase,
        phrase: String,
        reading: String,
        weight: Int,
        source: String,
        now: Long,
    ) {
        db.execSQL(
            """
            INSERT INTO user_phrase(phrase, reading, weight, source, updated_at)
            VALUES (?, ?, ?, ?, ?)
            ON CONFLICT(phrase, reading) DO UPDATE SET
                weight = MAX(weight, excluded.weight),
                source = $SQL_USER_PHRASE_SOURCE_MERGE,
                updated_at = excluded.updated_at
            """.trimIndent(),
            arrayOf<Any>(phrase, reading, weight, source, now),
        )
    }

    private fun pruneUserPhrasesToCapLocked(db: SQLiteDatabase) {
        db.execSQL(
            """
            DELETE FROM user_phrase WHERE rowid IN (
                SELECT rowid FROM user_phrase
                ORDER BY $SQL_USER_PHRASE_PRIORITY_ORDER
                LIMIT -1 OFFSET ?
            )
            """.trimIndent(),
            arrayOf(MAX_USER_PHRASES),
        )
    }

    fun upsertUserPhrase(
        context: Context,
        rawPhrase: String,
        rawReading: String,
        weight: Int = 100,
        source: String = SOURCE_MANUAL,
    ): Boolean {
        val p = sanitizePhraseToken(rawPhrase) ?: return false
        val r = sanitizeReadingToken(rawReading) ?: return false
        val w = weight.coerceIn(1, 1_000_000)
        val s = normalizePhraseSource(source)
        val now = System.currentTimeMillis()
        return withEncryptedDb(context) { db, _ ->
            db.beginTransaction()
            try {
                upsertUserPhraseRowLocked(db, p, r, w, s, now)
                pruneUserPhrasesToCapLocked(db)
                db.setTransactionSuccessful()
                invalidateReadCachesLocked()
                true
            } finally {
                db.endTransaction()
            }
        } ?: false
    }

    /** Exact phrase lookup used by candidate long-press toggle learn/forget (avoids LIKE wildcards). */
    fun queryUserPhrasesExactPhrase(
        context: Context,
        phrase: String,
        limit: Int = 32,
    ): List<UserPhraseEntry> {
        val p = sanitizePhraseToken(phrase) ?: return emptyList()
        val capped = limit.coerceIn(1, 100)
        return withEncryptedDb(context) { db, _ ->
            val out = ArrayList<UserPhraseEntry>()
            db.rawQuery(
                "SELECT phrase, reading, weight, source FROM user_phrase " +
                    "WHERE phrase = ? ORDER BY weight DESC, updated_at DESC LIMIT ?",
                arrayOf(p, capped.toString()),
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        UserPhraseEntry(
                            phrase = c.getString(0),
                            reading = c.getString(1),
                            weight = c.getInt(2).coerceIn(1, 1_000_000),
                            source = normalizePhraseSource(c.getString(3)),
                        ),
                    )
                }
            }
            out
        } ?: emptyList()
    }

    fun deleteUserPhrase(context: Context, rawPhrase: String, rawReading: String): Boolean {
        val p = sanitizePhraseToken(rawPhrase) ?: return false
        val r = sanitizeReadingToken(rawReading) ?: return false
        return withEncryptedDb(context) { db, _ ->
            val deleted = db.delete(
                "user_phrase",
                "phrase = ? AND reading = ?",
                arrayOf(p, r),
            ) > 0
            if (deleted) invalidateReadCachesLocked()
            deleted
        } ?: false
    }

    fun clearExternalUserPhrases(context: Context): Int {
        return withEncryptedDb(context) { db, _ ->
            val deleted = db.delete("user_phrase", "source = ?", arrayOf(SOURCE_EXTERNAL))
            if (deleted > 0) invalidateReadCachesLocked()
            deleted
        } ?: 0
    }

    internal fun insertVoiceRuleIfAbsentCore(
        rawTrigger: String,
        rawExpansion: String,
        nowMs: Long,
        queryCount: (sql: String, args: Array<String>) -> Int,
        insertRow: (table: String, values: Map<String, Any>) -> Long,
        onInserted: () -> Unit = {},
    ): Boolean {
        val trigger = rawTrigger.trim().lowercase()
        val expansion = rawExpansion.trim()
        if (!isValidVoiceRule(trigger, expansion)) return false
        if (queryCount(SQL_COUNT_VOICE_RULE_BY_TRIGGER, arrayOf(GROUP_VOICE_PUNCT, trigger)) > 0) {
            return false
        }
        if (queryCount(SQL_COUNT_VOICE_RULES, arrayOf(GROUP_VOICE_PUNCT)) >= MAX_VOICE_PUNCT_RULES) {
            return false
        }
        val rowId = insertRow(
            "personal_shortcut",
            linkedMapOf(
                COL_GROUP_CODE to GROUP_VOICE_PUNCT,
                COL_TRIGGER_KEY to trigger,
                COL_EXPANSION to expansion,
                COL_UPDATED_AT to nowMs,
            ),
        )
        if (rowId >= 0L) onInserted()
        return rowId >= 0L
    }

    private fun isValidVoiceRule(trigger: String, expansion: String): Boolean =
        trigger.isNotEmpty() && expansion.isNotEmpty() &&
            trigger.length <= MAX_TRIGGER_LEN && expansion.length <= MAX_EXPANSION_LEN &&
            trigger != expansion

    /** Inserts a voice correction rule only when absent so auto-learning never overwrites user rules. */
    fun insertVoiceRuleIfAbsent(
        context: Context,
        rawTrigger: String,
        rawExpansion: String,
    ): Boolean {
        val trigger = rawTrigger.trim().lowercase()
        val expansion = rawExpansion.trim()
        if (!isValidVoiceRule(trigger, expansion)) return false
        val now = System.currentTimeMillis()
        return withEncryptedDb(context) { db, _ ->
            insertVoiceRuleIfAbsentCore(
                rawTrigger = trigger,
                rawExpansion = expansion,
                nowMs = now,
                queryCount = { sql, args ->
                    db.rawQuery(sql, args).use { c ->
                        if (c.moveToFirst()) c.getInt(0) else 0
                    }
                },
                insertRow = { table, values ->
                    val cv = ContentValues().apply {
                        for ((k, v) in values) {
                            when (v) {
                                is String -> put(k, v)
                                is Long -> put(k, v)
                                is Int -> put(k, v)
                            }
                        }
                    }
                    db.insert(table, null, cv)
                },
                onInserted = { invalidateReadCachesLocked() },
            )
        } ?: false
    }

    fun clearAutoUserPhrases(context: Context): Int {
        return withEncryptedDb(context) { db, _ ->
            val deleted = db.delete("user_phrase", "source = ?", arrayOf(SOURCE_AUTO))
            if (deleted > 0) invalidateReadCachesLocked()
            deleted
        } ?: 0
    }

    /**
     * Atomically imports external plain-text phrases & shortcuts into the encrypted CE vault.
     * When [replaceExternalPhrases] is true, removes only rows with source='external' first,
     * preserving manual phrases, manual shortcuts, and learned boosts.
     * Returns (insertedPhrases, insertedShortcuts), or null if DB is unavailable/locked.
     */
    fun importExternalBatch(
        context: Context,
        phrases: List<UserPhraseEntry>,
        shortcuts: List<ShortcutEntry>,
        replaceExternalPhrases: Boolean = false,
    ): Pair<Int, Int>? {
        val now = System.currentTimeMillis()
        return withEncryptedDb(context) { db, _ ->
            var phraseInserted = 0
            var shortcutInserted = 0
            db.beginTransaction()
            try {
                if (replaceExternalPhrases) {
                    db.delete("user_phrase", "source = ?", arrayOf(SOURCE_EXTERNAL))
                }
                for (item in phrases.take(MAX_USER_PHRASES)) {
                    val p = sanitizePhraseToken(item.phrase) ?: continue
                    val r = sanitizeReadingToken(item.reading) ?: continue
                    val w = item.weight.coerceIn(1, 1_000_000)
                    upsertUserPhraseRowLocked(db, p, r, w, SOURCE_EXTERNAL, now)
                    phraseInserted++
                }
                for (sc in shortcuts.take(MAX_SHORTCUTS)) {
                    val g = normalizeGroup(sc.group)
                    if (g == GROUP_VOICE_PUNCT) continue
                    val t = sc.trigger.trim().lowercase()
                    val e = sc.expansion.trim()
                    if (t.isEmpty() || e.isEmpty() || t.length > MAX_TRIGGER_LEN || e.length > MAX_EXPANSION_LEN) continue
                    val cv = ContentValues().apply {
                        put("group_code", g)
                        put("trigger_key", t)
                        put("expansion", e)
                        put("updated_at", now)
                    }
                    db.insertWithOnConflict("personal_shortcut", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                    shortcutInserted++
                }
                pruneUserPhrasesToCapLocked(db)
                db.execSQL(
                    """
                    DELETE FROM personal_shortcut
                    WHERE group_code != ? AND rowid NOT IN (
                        SELECT rowid FROM personal_shortcut
                        WHERE group_code != ?
                        ORDER BY updated_at DESC LIMIT ?
                    )
                    """.trimIndent(),
                    arrayOf<Any>(GROUP_VOICE_PUNCT, GROUP_VOICE_PUNCT, MAX_SHORTCUTS),
                )
                db.setTransactionSuccessful()
                invalidateReadCachesLocked()
                phraseInserted to shortcutInserted
            } finally {
                db.endTransaction()
            }
        }
    }

    fun exportUserPhrases(context: Context): List<UserPhraseEntry> = loadUserPhrases(context, MAX_USER_PHRASES)

    fun importUserPhrases(
        context: Context,
        phrases: List<UserPhraseEntry>,
        replaceExisting: Boolean = false,
    ): Boolean {
        val now = System.currentTimeMillis()
        return withEncryptedDb(context) { db, _ ->
            db.beginTransaction()
            try {
                if (replaceExisting) {
                    db.execSQL("DELETE FROM user_phrase")
                }
                for (item in phrases.take(MAX_USER_PHRASES)) {
                    val p = sanitizePhraseToken(item.phrase) ?: continue
                    val r = sanitizeReadingToken(item.reading) ?: continue
                    val w = item.weight.coerceIn(1, 1_000_000)
                    val s = normalizePhraseSource(item.source)
                    upsertUserPhraseRowLocked(db, p, r, w, s, now)
                }
                pruneUserPhrasesToCapLocked(db)
                db.setTransactionSuccessful()
                invalidateReadCachesLocked()
                true
            } finally {
                db.endTransaction()
            }
        } ?: false
    }

    fun exportPayload(context: Context): Pair<List<BoostEntry>, List<ShortcutEntry>>? {
        return withEncryptedDb(context) { db, _ ->
            val boosts = ArrayList<BoostEntry>()
            db.rawQuery(
                "SELECT ns, reading_key, phrase, boost_count FROM selection_boost " +
                    "ORDER BY boost_count DESC, updated_at DESC LIMIT ?",
                arrayOf(MAX_BOOST_ROWS.toString()),
            ).use { c ->
                while (c.moveToNext()) {
                    boosts.add(BoostEntry(c.getString(0), c.getString(1), c.getString(2), c.getInt(3)))
                }
            }
            val shortcuts = ArrayList<ShortcutEntry>()
            db.rawQuery(
                "SELECT group_code, trigger_key, expansion FROM personal_shortcut " +
                    "ORDER BY updated_at DESC LIMIT ?",
                arrayOf(MAX_SHORTCUTS.toString()),
            ).use { c ->
                while (c.moveToNext()) {
                    shortcuts.add(ShortcutEntry(c.getString(0), c.getString(1), c.getString(2)))
                }
            }
            boosts to shortcuts
        }
    }

    fun importPayload(
        context: Context,
        boosts: List<BoostEntry>,
        shortcuts: List<ShortcutEntry>,
        replaceExisting: Boolean = false,
    ): Boolean {
        val now = System.currentTimeMillis()
        return withEncryptedDb(context) { db, _ ->
            db.beginTransaction()
            try {
                if (replaceExisting) {
                    db.execSQL("DELETE FROM selection_boost")
                    db.execSQL("DELETE FROM personal_shortcut")
                }
                for (b in boosts.take(MAX_BOOST_ROWS)) {
                    if (b.ns.isEmpty() || b.key.isEmpty() || b.phrase.isEmpty()) continue
                    if (b.ns.length > 16 || b.key.length > 128 || b.phrase.length > 256) continue
                    db.execSQL(
                        """
                        INSERT INTO selection_boost(ns, reading_key, phrase, boost_count, updated_at)
                        VALUES (?, ?, ?, ?, ?)
                        ON CONFLICT(ns, reading_key, phrase) DO UPDATE SET
                            boost_count = MAX(boost_count, excluded.boost_count),
                            updated_at = excluded.updated_at
                        """.trimIndent(),
                        arrayOf<Any>(b.ns, b.key, b.phrase, b.count.coerceIn(1, 1_000_000), now),
                    )
                }
                for (s in shortcuts.take(MAX_SHORTCUTS)) {
                    val g = normalizeGroup(s.group)
                    val t = s.trigger.trim().lowercase()
                    val e = if (g == GROUP_VOICE_PUNCT) s.expansion else s.expansion.trim()
                    if (t.isEmpty() || e.isEmpty() || t.length > MAX_TRIGGER_LEN || e.length > MAX_EXPANSION_LEN) continue
                    val cv = ContentValues().apply {
                        put("group_code", g)
                        put("trigger_key", t)
                        put("expansion", e)
                        put("updated_at", now)
                    }
                    db.insertWithOnConflict("personal_shortcut", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                }
                db.execSQL(
                    """
                    DELETE FROM selection_boost
                    WHERE rowid NOT IN (
                        SELECT rowid FROM selection_boost ORDER BY boost_count DESC, updated_at DESC LIMIT ?
                    )
                    """.trimIndent(),
                    arrayOf(MAX_BOOST_ROWS),
                )
                db.execSQL(
                    """
                    DELETE FROM personal_shortcut
                    WHERE group_code != ? AND rowid NOT IN (
                        SELECT rowid FROM personal_shortcut
                        WHERE group_code != ?
                        ORDER BY updated_at DESC LIMIT ?
                    )
                    """.trimIndent(),
                    arrayOf<Any>(GROUP_VOICE_PUNCT, GROUP_VOICE_PUNCT, MAX_SHORTCUTS),
                )
                db.setTransactionSuccessful()
                invalidateReadCachesLocked()
                true
            } finally {
                db.endTransaction()
            }
        } ?: false
    }

    fun wipeAll(context: Context) {
        val dir = ceFilesDir(context) ?: return
        runCatching {
            withCrossProcessLock(dir) {
                closeCachedDbLocked()
                invalidateReadCachesLocked()
                secureDelete(File(dir, DB_FILE_NAME))
                secureDelete(File(dir, "$DB_FILE_NAME-journal"))
                secureDelete(File(dir, "$DB_FILE_NAME-wal"))
                secureDelete(File(dir, "$DB_FILE_NAME-shm"))
                secureDelete(File(dir, KEY_WRAP_FILE_NAME))
            }
        }
    }
}

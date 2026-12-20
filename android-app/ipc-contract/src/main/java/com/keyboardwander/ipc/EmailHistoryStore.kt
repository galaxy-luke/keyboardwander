package com.keyboardwander.ipc

import android.content.Context
import android.os.Process
import android.os.UserManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Local-only, Android KeyStore AES-256-GCM encrypted email & custom-domain history store
 * shared across :ime and :app-settings.
 *
 * Security & Zero-PII guarantees (AGENTS.md §3.3):
 * - Application-layer AES-256-GCM encryption backed by hardware AndroidKeyStore (unique 12-byte IV per write).
 * - Stored strictly in Credential-Encrypted (CE) internal storage; fail-closed during Direct Boot (BFU)
 *   and rejects Device-Protected contexts so PII can never land in DE storage.
 * - Cross-process FileChannel lock + PID/nanotime temp file + fsync + atomic rename prevents corruption.
 * - Transparently migrates & securely zero-overwrites any legacy plaintext fk_email_history.txt.
 * - clearAll() zero-overwrites ciphertext bytes before deleting.
 */
object EmailHistoryStore {

    private const val ENC_FILE_NAME = "fk_email_history.enc"
    private const val LEGACY_PLAIN_FILE_NAME = "fk_email_history.txt"
    private const val LOCK_NAME = "fk_email_history.lock"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "keyboardwander_email_history_aes256_v1"
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val MAX_ENTRIES = 60

    private val EMAIL_REGEX = Regex("""^[A-Za-z0-9._%+\-]{1,64}@[A-Za-z0-9.\-]+\.[A-Za-z]{2,16}$""")
    private val DOMAIN_REGEX = Regex("""^[A-Za-z0-9.\-]+\.[A-Za-z]{2,16}$""")
    private val inProcessLock = Any()
    private data class EmailCache(val dirPath: String, val stamp: Long, val entries: List<String>)
    @Volatile private var cache: EmailCache? = null
    @Volatile private var cachedKey: SecretKey? = null

    fun clearKeyCache() {
        cachedKey = null
    }

    private fun fileStamp(dir: File): Long {
        val enc = File(dir, ENC_FILE_NAME)
        val leg = File(dir, LEGACY_PLAIN_FILE_NAME)
        if (leg.isFile) return -1L // Force migration read
        if (!enc.isFile) return 0L
        return enc.lastModified() xor (enc.length() shl 20)
    }

    private fun invalidateCache() {
        cache = null
    }

    private fun isUnlocked(context: Context): Boolean =
        UserUnlockCache.isUserUnlocked(context, fallbackWhenServiceMissing = false)

    private fun ceFilesDir(context: Context): File? {
        if (context.isDeviceProtectedStorage) return null
        if (!isUnlocked(context)) return null
        return runCatching { context.filesDir }.getOrNull()
    }

    private fun getOrCreateAesKey(forceRefresh: Boolean = false): SecretKey {
        if (!forceRefresh) {
            cachedKey?.let { return it }
        }
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) {
            cachedKey = existing.secretKey
            return existing.secretKey
        }

        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        kg.init(spec)
        return kg.generateKey().also { cachedKey = it }
    }

    private fun encryptUtf8(plaintext: String): ByteArray {
        fun runOnce(forceRefresh: Boolean): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateAesKey(forceRefresh))
            val iv = cipher.iv // 12-byte KeyStore-generated random IV
            val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val out = ByteArray(iv.size + ciphertext.size)
            System.arraycopy(iv, 0, out, 0, iv.size)
            System.arraycopy(ciphertext, 0, out, iv.size, ciphertext.size)
            return out
        }
        return try {
            runOnce(forceRefresh = false)
        } catch (_: Throwable) {
            cachedKey = null
            runOnce(forceRefresh = true)
        }
    }

    private fun decryptUtf8(blob: ByteArray): String? {
        if (blob.size <= GCM_IV_BYTES + 16) return null
        val iv = blob.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = blob.copyOfRange(GCM_IV_BYTES, blob.size)
        fun runOnce(forceRefresh: Boolean): String {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateAesKey(forceRefresh), GCMParameterSpec(GCM_TAG_BITS, iv))
            val plainBytes = cipher.doFinal(ciphertext)
            return try {
                String(plainBytes, Charsets.UTF_8)
            } finally {
                plainBytes.fill(0)
            }
        }
        return try {
            runOnce(forceRefresh = false)
        } catch (_: Throwable) {
            cachedKey = null
            runCatching { runOnce(forceRefresh = true) }.getOrNull()
        }
    }

    private fun secureDelete(file: File) {
        if (!file.isFile) return
        runCatching {
            val len = file.length()
            if (len > 0L && len <= 1024L * 1024L) {
                RandomAccessFile(file, "rws").use { raf ->
                    raf.seek(0L)
                    raf.write(ByteArray(len.toInt()))
                }
            }
            file.delete()
        }
    }

    private inline fun <T> withCrossProcessLock(dir: File, block: () -> T): T {
        synchronized(inProcessLock) {
            dir.mkdirs()
            val lockFile = File(dir, LOCK_NAME)
            RandomAccessFile(lockFile, "rw").use { raf ->
                raf.channel.lock().use {
                    return block()
                }
            }
        }
    }

    private fun loadLocked(dir: File): List<String> {
        val encFile = File(dir, ENC_FILE_NAME)
        val legacyFile = File(dir, LEGACY_PLAIN_FILE_NAME)

        // Transparently migrate any legacy plaintext file to AES-256-GCM and zero-wipe the legacy file
        if (legacyFile.isFile) {
            val legacyEntries = runCatching {
                parseValidLines(legacyFile.readText())
            }.getOrDefault(emptyList())
            if (legacyEntries.isNotEmpty() && !encFile.isFile) {
                writeEncryptedLocked(dir, encFile, legacyEntries)
            }
            secureDelete(legacyFile)
        }

        if (!encFile.isFile) return emptyList()
        return runCatching {
            val raw = encFile.readBytes()
            val plain = decryptUtf8(raw) ?: return@runCatching emptyList()
            parseValidLines(plain)
        }.getOrDefault(emptyList())
    }

    private fun writeEncryptedLocked(dir: File, target: File, lines: List<String>): Boolean {
        val tmp = File(dir, "$ENC_FILE_NAME.${Process.myPid()}.${System.nanoTime()}.tmp")
        return try {
            val blob = encryptUtf8(lines.joinToString("\n"))
            FileOutputStream(tmp).use { fos ->
                fos.write(blob)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            if (!tmp.renameTo(target)) {
                tmp.delete()
                false
            } else {
                true
            }
        } catch (_: Throwable) {
            runCatching { tmp.delete() }
            false
        }
    }

    internal fun parseValidLines(rawText: String): List<String> =
        rawText.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && isValidEntry(it) }
            .distinctBy { it.lowercase() }
            .take(MAX_ENTRIES)
            .toList()

    /** Returns remembered emails/domains ordered most-recently-used first (mtime-cached to avoid KeyStore IPC spam). */
    fun loadEntries(context: Context): List<String> {
        val dir = ceFilesDir(context) ?: return emptyList()
        val dirPath = dir.absolutePath
        val stamp = fileStamp(dir)
        val snap = cache
        if (stamp != -1L && snap != null && snap.dirPath == dirPath && snap.stamp == stamp) {
            return snap.entries
        }
        return runCatching {
            withCrossProcessLock(dir) {
                val loaded = loadLocked(dir)
                cache = EmailCache(dirPath, fileStamp(dir), loaded)
                loaded
            }
        }.getOrDefault(emptyList())
    }

    /** Records a valid full email (e.g. luke@company.com.tw) or custom domain, promoting it to top priority. */
    fun recordEntry(context: Context, rawEntry: String): Boolean {
        val clean = rawEntry.trim().lowercase()
        if (!isValidEntry(clean)) return false
        val dir = ceFilesDir(context) ?: return false
        return runCatching {
            withCrossProcessLock(dir) {
                val current = loadLocked(dir).filterNot { it.equals(clean, ignoreCase = true) }
                val updated = (listOf(clean) + current).take(MAX_ENTRIES)
                val ok = writeEncryptedLocked(dir, File(dir, ENC_FILE_NAME), updated)
                cache = if (ok) EmailCache(dir.absolutePath, fileStamp(dir), updated) else null
                ok
            }
        }.getOrDefault(false)
    }

    /** Deletes a single remembered email/domain by exact match (case-insensitive). */
    fun deleteEntry(context: Context, entry: String): List<String> {
        val dir = ceFilesDir(context) ?: return emptyList()
        return runCatching {
            withCrossProcessLock(dir) {
                val updated = loadLocked(dir).filterNot { it.equals(entry.trim(), ignoreCase = true) }
                val ok = writeEncryptedLocked(dir, File(dir, ENC_FILE_NAME), updated)
                cache = if (ok) EmailCache(dir.absolutePath, fileStamp(dir), updated) else null
                updated
            }
        }.getOrDefault(emptyList())
    }

    /** Wipes the entire remembered email list immediately with byte overwrite before delete. */
    fun clearAll(context: Context) {
        val dir = ceFilesDir(context) ?: return
        runCatching {
            withCrossProcessLock(dir) {
                secureDelete(File(dir, ENC_FILE_NAME))
                secureDelete(File(dir, LEGACY_PLAIN_FILE_NAME))
                cache = EmailCache(dir.absolutePath, 0L, emptyList())
            }
        }
    }

    /** Extracts a valid trailing email address from text right before cursor (if present). */
    fun extractTrailingEmail(textBeforeCursor: String): String? {
        if (textBeforeCursor.isEmpty()) return null
        val trimmed = textBeforeCursor.trimEnd(' ', '\n', '\r', '\t', ',', ';', '，', '。', '；', '、')
        if (trimmed.isEmpty()) return null
        var start = trimmed.length
        while (start > 0) {
            val ch = trimmed[start - 1]
            if (ch.isLetterOrDigit() || ch == '@' || ch == '.' || ch == '_' || ch == '-' || ch == '+' || ch == '%') {
                start--
            } else {
                break
            }
        }
        val token = trimmed.substring(start)
        return if (EMAIL_REGEX.matches(token)) token.lowercase() else null
    }

    fun isValidEntry(value: String): Boolean {
        val v = value.trim()
        return EMAIL_REGEX.matches(v) || DOMAIN_REGEX.matches(v)
    }
}

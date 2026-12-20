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
 * Hardware-backed Android KeyStore AES-256-GCM encrypted store for user-pinned clipboard snippets.
 * Shared across :ime and :app-settings with ZERO network dependencies (Gate 4C1 clean).
 *
 * Security & Zero-PII invariants:
 *  - Only explicitly user-pinned snippets are persisted; normal copied clips stay RAM-only and burn on TTL.
 *  - Encrypted with a dedicated AndroidKeyStore 256-bit AES-GCM key (unique 12-byte random IV per write).
 *  - Stored strictly in Credential-Encrypted (CE) storage; fail-closed on Direct Boot (BFU) and DE contexts.
 *  - Cross-process FileChannel lock + PID/nanotime temp file + fsync + atomic rename.
 *  - clearAll() securely zero-overwrites ciphertext bytes before deletion.
 */
object PinnedClipboardStore {

    private const val ENC_FILE_NAME = "fk_pinned_clips.enc"
    private const val LOCK_NAME = "fk_pinned_clips.lock"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "keyboardwander_pinned_clips_aes256_v1"
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val MAX_PINNED = 30
    private const val MAX_ITEM_LEN = 2000

    private val inProcessLock = Any()

    private data class PinnedCache(val dirPath: String, val stamp: Long, val items: List<String>)
    @Volatile private var cache: PinnedCache? = null
    @Volatile private var cachedKey: SecretKey? = null

    fun clearKeyCache() {
        cachedKey = null
    }

    private fun fileStamp(dir: File): Long {
        val f = File(dir, ENC_FILE_NAME)
        return if (f.isFile) (f.lastModified() xor (f.length() shl 20)) else 0L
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
            val iv = cipher.iv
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
            if (len > 0L && len <= 2L * 1024L * 1024L) {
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

    internal fun serializeList(items: List<String>): String =
        items.take(MAX_PINNED).joinToString("\n") { s ->
            s.replace("\\", "\\\\").replace("\r", "\\r").replace("\n", "\\n")
        }

    internal fun parseList(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        val out = ArrayList<String>()
        val seen = HashSet<String>()
        for (line in raw.lineSequence()) {
            if (line.isEmpty()) continue
            val sb = StringBuilder(line.length)
            var i = 0
            while (i < line.length) {
                val c = line[i]
                if (c == '\\' && i + 1 < line.length) {
                    when (line[i + 1]) {
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        '\\' -> sb.append('\\')
                        else -> {
                            sb.append(c)
                            sb.append(line[i + 1])
                        }
                    }
                    i += 2
                } else {
                    sb.append(c)
                    i++
                }
            }
            val clean = sb.toString().trim()
            if (clean.isNotEmpty() && clean.length <= MAX_ITEM_LEN && seen.add(clean)) {
                out.add(clean)
                if (out.size >= MAX_PINNED) break
            }
        }
        return out
    }

    private fun loadLocked(dir: File): List<String> {
        val encFile = File(dir, ENC_FILE_NAME)
        if (!encFile.isFile) return emptyList()
        return runCatching {
            val plain = decryptUtf8(encFile.readBytes()) ?: return@runCatching emptyList()
            parseList(plain)
        }.getOrDefault(emptyList())
    }

    private fun writeEncryptedLocked(dir: File, items: List<String>): Boolean {
        val target = File(dir, ENC_FILE_NAME)
        if (items.isEmpty()) {
            secureDelete(target)
            return true
        }
        val tmp = File(dir, "$ENC_FILE_NAME.${Process.myPid()}.${System.nanoTime()}.tmp")
        return try {
            val blob = encryptUtf8(serializeList(items))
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

    fun loadPinned(context: Context): List<String> {
        val dir = ceFilesDir(context) ?: return emptyList()
        val dirPath = dir.absolutePath
        val stamp = fileStamp(dir)
        val snap = cache
        if (snap != null && snap.dirPath == dirPath && snap.stamp == stamp) {
            return snap.items
        }
        return runCatching {
            withCrossProcessLock(dir) {
                val loaded = loadLocked(dir)
                cache = PinnedCache(dirPath, fileStamp(dir), loaded)
                loaded
            }
        }.getOrDefault(emptyList())
    }

    fun pinItem(context: Context, rawText: String): List<String> {
        val clean = rawText.trim()
        if (clean.isEmpty() || clean.length > MAX_ITEM_LEN) return loadPinned(context)
        val dir = ceFilesDir(context) ?: return emptyList()
        return runCatching {
            withCrossProcessLock(dir) {
                val cur = loadLocked(dir).filterNot { it == clean }
                val updated = (listOf(clean) + cur).take(MAX_PINNED)
                val ok = writeEncryptedLocked(dir, updated)
                cache = if (ok) PinnedCache(dir.absolutePath, fileStamp(dir), updated) else null
                updated
            }
        }.getOrDefault(emptyList())
    }

    fun unpinItem(context: Context, rawText: String): List<String> {
        val clean = rawText.trim()
        val dir = ceFilesDir(context) ?: return emptyList()
        return runCatching {
            withCrossProcessLock(dir) {
                val updated = loadLocked(dir).filterNot { it == clean }
                val ok = writeEncryptedLocked(dir, updated)
                cache = if (ok) PinnedCache(dir.absolutePath, fileStamp(dir), updated) else null
                updated
            }
        }.getOrDefault(emptyList())
    }

    fun clearAllPinned(context: Context) {
        val dir = ceFilesDir(context) ?: return
        runCatching {
            withCrossProcessLock(dir) {
                secureDelete(File(dir, ENC_FILE_NAME))
                cache = PinnedCache(dir.absolutePath, fileStamp(dir), emptyList())
            }
        }
    }
}

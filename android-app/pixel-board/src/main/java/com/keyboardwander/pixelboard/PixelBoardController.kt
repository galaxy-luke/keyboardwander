package com.keyboardwander.pixelboard

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Thread-safe, UI-thread-non-blocking coordinator for `:pixel-board`.
 *
 * Performance & Security Invariants:
 *  - [matchCommitted] performs STRICTLY in-memory lookup against a volatile snapshot (ZERO disk I/O / JSON parsing on UI thread).
 *  - Disk loads run strictly on a caller-provided background [Executor] via [preloadAsync],
 *    using full `Files.readAttributes` [FileStamp] (`size + mtime + fileKey`) to avoid coarse cache misses.
 *  - Custom packs live in CE storage (`context.filesDir`) because Pixel Board is disabled before unlock.
 */
class PixelBoardController(
    private val context: Context,
) {
    private data class FileStamp(
        val sizeBytes: Long,
        val lastModifiedMillis: Long,
        val fileKey: String,
    )

    private data class Snapshot(
        val stamp: FileStamp?,
        val hasLoadedBuiltin: Boolean,
        val matcher: PixelTriggerMatcher,
    )

    private val secretMatcher = PixelSecretCodeMatcher()
    private val loadInFlight = AtomicBoolean(false)
    private val pendingReload = AtomicBoolean(false)

    @Volatile
    private var snapshot: Snapshot = Snapshot(
        stamp = null,
        hasLoadedBuiltin = false,
        matcher = PixelTriggerMatcher(),
    )

    fun preloadAsync(executor: Executor) {
        pendingReload.set(true)
        drainPreloadLoop(executor)
    }

    private fun drainPreloadLoop(executor: Executor) {
        if (!loadInFlight.compareAndSet(false, true)) return
        executor.execute {
            try {
                while (pendingReload.getAndSet(false)) {
                    reloadBlocking()
                }
            } finally {
                loadInFlight.set(false)
                if (pendingReload.get()) {
                    drainPreloadLoop(executor)
                }
            }
        }
    }

    private fun reloadBlocking() {
        val customFile = customPackFile(context)
        val curStamp = readFileStamp(customFile)
        val prev = snapshot
        if (prev.hasLoadedBuiltin && prev.stamp == curStamp) return

        val merged = LinkedHashMap<String, PixelItem>()
        // 1. Load bundled starter pack (小馬, 台灣, 聖誕樹, 小鴨, 機車, 薩爾達)
        runCatching {
            context.assets.open(PixelBoardLimits.BUILTIN_ASSET_PATH).bufferedReader(Charsets.UTF_8).use {
                val res = PixelPackParser.parse(it.readText())
                res.pack?.items?.forEach { item -> merged[item.id] = item }
            }
        }
        // 2. Overlay user/admin custom pack if present & valid
        if (curStamp != null && curStamp.sizeBytes <= PixelBoardLimits.MAX_PACK_BYTES) {
            runCatching {
                val res = PixelPackParser.parse(customFile.readText(Charsets.UTF_8))
                res.pack?.items?.forEach { item -> merged[item.id] = item }
            }
        }
        snapshot = Snapshot(
            stamp = curStamp,
            hasLoadedBuiltin = true,
            matcher = PixelTriggerMatcher(merged.values.toList()),
        )
    }

    /** Pure in-memory match — safe on the UI thread (zero filesystem or JSON calls). */
    fun matchCommitted(tail: String, enabled: Boolean, blocked: Boolean): PixelItem? {
        if (!enabled || blocked) return null
        val snap = snapshot
        if (!snap.hasLoadedBuiltin) return null
        return snap.matcher.matchTail(tail, blocked = false)
    }

    fun onNumericSymbolKey(literal: String, allowed: Boolean): Boolean =
        secretMatcher.onNumericSymbolKey(literal, allowed)

    fun onSecretBackspace() {
        secretMatcher.onBackspace()
    }

    fun resetSecretBuffer() {
        secretMatcher.reset()
    }

    val secretPrefix: String get() = secretMatcher.secretPrefix
    val secretPrefixDeleteCount: Int get() = secretMatcher.prefixDeleteCount

    companion object {
        private fun readFileStamp(file: File): FileStamp? {
            if (!file.isFile) return null
            return runCatching {
                val attrs = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
                FileStamp(
                    sizeBytes = attrs.size(),
                    lastModifiedMillis = attrs.lastModifiedTime().toMillis(),
                    fileKey = attrs.fileKey()?.toString() ?: "",
                )
            }.getOrNull()
        }

        /** CE storage — Pixel Board is disabled before unlock (BFU). */
        fun ceDir(context: Context): File =
            File(context.filesDir, PixelBoardLimits.CUSTOM_PACK_DIR)

        fun customPackFile(context: Context): File =
            File(ceDir(context), PixelBoardLimits.CUSTOM_PACK_FILE)

        fun writeCustomPackAtomic(context: Context, rawJson: String): Boolean {
            val dir = ceDir(context)
            if (!dir.exists() && !dir.mkdirs()) return false
            val target = customPackFile(context)
            val tmp = File(dir, "custom.${System.nanoTime()}.tmp")
            return try {
                FileOutputStream(tmp).use { fos ->
                    fos.write(rawJson.toByteArray(Charsets.UTF_8))
                    fos.flush()
                    runCatching { fos.fd.sync() }
                }
                if (!tmp.renameTo(target)) {
                    runCatching { tmp.delete() }
                    false
                } else {
                    true
                }
            } catch (_: Throwable) {
                runCatching { tmp.delete() }
                false
            }
        }

        fun readCustomPackSummary(context: Context): String? {
            val f = customPackFile(context)
            val stamp = readFileStamp(f) ?: return null
            if (stamp.sizeBytes > PixelBoardLimits.MAX_PACK_BYTES) return null
            val parsed = runCatching { PixelPackParser.parse(f.readText(Charsets.UTF_8)) }.getOrNull()
            val pack = parsed?.pack ?: return null
            return "${pack.title}（${pack.packId} v${pack.version} · ${pack.items.size} 組）"
        }
    }
}

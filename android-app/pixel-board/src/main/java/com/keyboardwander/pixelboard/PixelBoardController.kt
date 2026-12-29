package com.keyboardwander.pixelboard

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.Executor
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Thread-safe, UI-thread-non-blocking coordinator for `:pixel-board`.
 *
 * Performance & Security Invariants:
 *  - [matchCommitted] performs STRICTLY in-memory lookup against a volatile snapshot (ZERO disk I/O / JSON parsing on UI thread).
 *  - Disk loads run strictly on a caller-provided background [Executor] via [preloadAsync],
 *    using full `Files.readAttributes` [FileStamp] (`size + mtime + fileKey`) to avoid coarse cache misses.
 *  - Custom/pushed packs live in CE storage (`context.filesDir`) and are overlaid ONLY when
 *    `allowCustomPack = true` (Developer Mode); general users always load the fixed bundled safe pack only.
 */
class PixelBoardController(
    private val context: Context,
    private val triggerRoll: () -> Boolean = {
        ThreadLocalRandom.current().nextInt(PixelBoardLimits.TRIGGER_PROBABILITY_DENOMINATOR) == 0
    },
) {
    data class PackStats(
        val loaded: Boolean = false,
        val itemCount: Int = 0,
        val enVariantCount: Int = 0,
        val totalFrames: Int = 0,
        val packBytes: Long = 0L,
        val hasCustomPack: Boolean = false,
    )

    private data class FileStamp(
        val sizeBytes: Long,
        val lastModifiedMillis: Long,
        val fileKey: String,
    )

    private data class Snapshot(
        val stamp: FileStamp?,
        val allowCustomPack: Boolean,
        val hasLoadedBuiltin: Boolean,
        val matcher: PixelTriggerMatcher,
        val stats: PackStats = PackStats(),
    )

    private val secretMatcher = PixelSecretCodeMatcher()
    private val loadInFlight = AtomicBoolean(false)
    private val pendingReload = AtomicBoolean(false)
    private val pendingAllowCustom = AtomicBoolean(false)

    @Volatile
    private var snapshot: Snapshot = Snapshot(
        stamp = null,
        allowCustomPack = false,
        hasLoadedBuiltin = false,
        matcher = PixelTriggerMatcher(),
    )

    fun preloadAsync(executor: Executor, allowCustomPack: Boolean = false) {
        pendingAllowCustom.set(allowCustomPack)
        pendingReload.set(true)
        drainPreloadLoop(executor)
    }

    fun loadedWithCustomAllowed(): Boolean = snapshot.allowCustomPack

    private fun drainPreloadLoop(executor: Executor) {
        if (!loadInFlight.compareAndSet(false, true)) return
        executor.execute {
            try {
                while (pendingReload.getAndSet(false)) {
                    reloadBlocking(pendingAllowCustom.get())
                }
            } finally {
                loadInFlight.set(false)
                if (pendingReload.get()) {
                    drainPreloadLoop(executor)
                }
            }
        }
    }

    private fun reloadBlocking(allowCustomPack: Boolean) {
        val customFile = customPackFile(context)
        val curStamp = if (allowCustomPack) readFileStamp(customFile) else null
        val prev = snapshot
        if (prev.hasLoadedBuiltin && prev.allowCustomPack == allowCustomPack && prev.stamp == curStamp) return

        val merged = LinkedHashMap<String, PixelItem>()
        var totalBytes = 0L
        var customLoaded = false
        // 1. Load bundled IP-safe starter pack (40 original/public-domain dual-width items; zero warn/risk assets)
        runCatching {
            context.assets.open(PixelBoardLimits.BUILTIN_ASSET_PATH).bufferedReader(Charsets.UTF_8).use {
                val raw = it.readText()
                val res = PixelPackParser.parse(raw)
                res.pack?.items?.forEach { item -> merged[item.id] = item }
                if (res.pack != null) totalBytes += raw.toByteArray(Charsets.UTF_8).size.toLong()
            }
        }
        // 2. Overlay user/admin custom pack ONLY in Developer Mode when present & valid
        if (allowCustomPack && curStamp != null && curStamp.sizeBytes <= PixelBoardLimits.MAX_PACK_BYTES) {
            runCatching {
                val raw = customFile.readText(Charsets.UTF_8)
                val res = PixelPackParser.parse(raw)
                res.pack?.items?.forEach { item -> merged[item.id] = item }
                if (res.pack != null) {
                    customLoaded = true
                    totalBytes += curStamp.sizeBytes
                }
            }
        }
        val items = merged.values.toList()
        var enCount = 0
        var framesCount = 0
        for (it in items) {
            framesCount += it.frames.size
            val ev = it.enVariant
            if (ev != null) {
                enCount++
                framesCount += ev.frames.size
            }
        }
        snapshot = Snapshot(
            stamp = curStamp,
            allowCustomPack = allowCustomPack,
            hasLoadedBuiltin = true,
            matcher = PixelTriggerMatcher(items),
            stats = PackStats(
                loaded = true,
                itemCount = items.size,
                enVariantCount = enCount,
                totalFrames = framesCount,
                packBytes = totalBytes,
                hasCustomPack = customLoaded,
            ),
        )
    }

    /** Zero-PII numeric stats of currently loaded pixel pack(s) in RAM. */
    fun getPackStats(): PackStats = snapshot.stats

    /** Pure in-memory match — safe on the UI thread (zero filesystem or JSON calls). */
    fun matchCommitted(tail: String, enabled: Boolean, blocked: Boolean): PixelItem? {
        if (!enabled || blocked) return null
        val snap = snapshot
        if (!snap.hasLoadedBuiltin) return null
        return snap.matcher.matchTail(tail, blocked = false)
    }

    /** Returns true with an independent 25% (1-in-4) probability on each call (or per injected [triggerRoll] in tests). */
    fun rollDisplayChance(): Boolean = triggerRoll()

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

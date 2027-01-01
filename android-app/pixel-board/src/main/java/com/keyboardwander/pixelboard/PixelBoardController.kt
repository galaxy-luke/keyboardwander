package com.keyboardwander.pixelboard

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.Executor
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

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
class PixelBoardController internal constructor(
    private val builtinJsonProvider: () -> String?,
    private val customFileProvider: () -> File?,
    private val triggerRoll: () -> Boolean = {
        ThreadLocalRandom.current().nextInt(PixelBoardLimits.TRIGGER_PROBABILITY_DENOMINATOR) == 0
    },
) {
    constructor(
        context: Context,
        triggerRoll: () -> Boolean = {
            ThreadLocalRandom.current().nextInt(PixelBoardLimits.TRIGGER_PROBABILITY_DENOMINATOR) == 0
        },
    ) : this(
        builtinJsonProvider = {
            try {
                context.assets.open(PixelBoardLimits.BUILTIN_ASSET_PATH).bufferedReader(Charsets.UTF_8).use {
                    it.readText()
                }
            } catch (_: Throwable) {
                null
            }
        },
        customFileProvider = { PixelBoardController.customPackFile(context) },
        triggerRoll = triggerRoll,
    )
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
    // Single atomic reload request state to avoid non-atomic (pendingReload, pendingAllowCustom) skew:
    // 0 = none, 1 = reload safe-only, 2 = reload with custom pack allowed.
    private val pendingReloadState = AtomicInteger(PENDING_NONE)

    @Volatile
    private var snapshot: Snapshot = EMPTY_SNAPSHOT

    fun preloadAsync(executor: Executor, allowCustomPack: Boolean = false) {
        // Immediately revoke any in-memory custom pack snapshot when leaving Developer Mode
        // so UI-thread matchCommitted() can NEVER transiently leak custom items while reloading.
        if (!allowCustomPack && snapshot.allowCustomPack) {
            snapshot = EMPTY_SNAPSHOT
        }
        pendingReloadState.set(if (allowCustomPack) PENDING_ALLOW_CUSTOM else PENDING_SAFE_ONLY)
        drainPreloadLoop(executor)
    }

    fun loadedWithCustomAllowed(): Boolean = snapshot.allowCustomPack

    private fun drainPreloadLoop(executor: Executor) {
        if (!loadInFlight.compareAndSet(false, true)) return
        try {
            executor.execute {
                try {
                    while (true) {
                        val req = pendingReloadState.getAndSet(PENDING_NONE)
                        if (req == PENDING_NONE) break
                        reloadBlocking(allowCustomPack = (req == PENDING_ALLOW_CUSTOM))
                    }
                } finally {
                    loadInFlight.set(false)
                    if (pendingReloadState.get() != PENDING_NONE) {
                        drainPreloadLoop(executor)
                    }
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            loadInFlight.set(false)
        }
    }

    private fun reloadBlocking(allowCustomPack: Boolean) {
        val customFile = if (allowCustomPack) customFileProvider() else null
        val curStamp = if (allowCustomPack && customFile != null) readFileStamp(customFile) else null
        val prev = snapshot
        if (prev.hasLoadedBuiltin && prev.allowCustomPack == allowCustomPack && prev.stamp == curStamp) return

        val merged = LinkedHashMap<String, PixelItem>()
        var totalBytes = 0L
        var customLoaded = false
        // 1. Load bundled IP-safe starter pack (40 original/public-domain dual-width items; zero warn/risk assets)
        runCatching {
            val raw = builtinJsonProvider()
            if (raw != null) {
                val res = PixelPackParser.parse(raw)
                res.pack?.items?.forEach { item -> merged[item.id] = item }
                if (res.pack != null) totalBytes += raw.toByteArray(Charsets.UTF_8).size.toLong()
            }
        }
        // 2. Overlay user/admin custom pack ONLY in Developer Mode when present & valid
        if (allowCustomPack && customFile != null && curStamp != null && curStamp.sizeBytes <= PixelBoardLimits.MAX_PACK_BYTES) {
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
    fun matchCommitted(
        tail: String,
        enabled: Boolean,
        blocked: Boolean,
        allowCustomPack: Boolean = false,
    ): PixelItem? {
        if (!enabled || blocked) return null
        val snap = snapshot
        if (!snap.hasLoadedBuiltin) return null
        if (!allowCustomPack && snap.allowCustomPack) return null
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
        private const val PENDING_NONE = 0
        private const val PENDING_SAFE_ONLY = 1
        private const val PENDING_ALLOW_CUSTOM = 2

        private val EMPTY_SNAPSHOT = Snapshot(
            stamp = null,
            allowCustomPack = false,
            hasLoadedBuiltin = false,
            matcher = PixelTriggerMatcher(),
        )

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

        fun writeCustomPackAtomic(
            context: Context,
            rawJson: String,
            shouldCommit: () -> Boolean = { true },
        ): Boolean {
            if (!shouldCommit()) return false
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
                if (!shouldCommit() || !tmp.renameTo(target)) {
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

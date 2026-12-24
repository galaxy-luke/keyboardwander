package com.keyboardwander.pixelboard

import android.content.Context
import java.io.File

/**
 * Thin lifecycle-safe coordinator for `:pixel-board`.
 * Loads the built-in 6-item starter pack from assets + optional custom `.kwpixel.json` from DE storage.
 * Performs strictly in-memory matching with zero network, zero disk writes, and zero PII logging.
 */
class PixelBoardController(
    private val context: Context,
) {
    private val matcher = PixelTriggerMatcher()
    private val secretMatcher = PixelSecretCodeMatcher()
    private var loadedStamp: String = ""
    private var loadedItems: List<PixelItem> = emptyList()

    fun reloadIfNeeded() {
        val customFile = customPackFile(context)
        val stamp = if (customFile.isFile) {
            "${customFile.length()}:${customFile.lastModified()}"
        } else {
            "builtin"
        }
        if (stamp == loadedStamp && loadedItems.isNotEmpty()) return

        val merged = LinkedHashMap<String, PixelItem>()
        // 1. Load bundled starter pack (小馬, 台灣, 聖誕樹, 小鴨, 機車, 薩爾達)
        runCatching {
            context.assets.open(PixelBoardLimits.BUILTIN_ASSET_PATH).bufferedReader(Charsets.UTF_8).use {
                val res = PixelPackParser.parse(it.readText())
                res.pack?.items?.forEach { item -> merged[item.id] = item }
            }
        }
        // 2. Overlay user/admin custom pack if present & valid
        if (customFile.isFile && customFile.length() <= PixelBoardLimits.MAX_PACK_BYTES) {
            runCatching {
                val res = PixelPackParser.parse(customFile.readText(Charsets.UTF_8))
                res.pack?.items?.forEach { item -> merged[item.id] = item }
            }
        }
        val next = merged.values.toList()
        loadedItems = next
        loadedStamp = stamp
        matcher.replaceItems(next)
    }

    fun matchCommitted(tail: String, enabled: Boolean, blocked: Boolean): PixelItem? {
        if (!enabled || blocked) return null
        reloadIfNeeded()
        return matcher.matchTail(tail, blocked = false)
    }

    fun previewSampleItem(): PixelItem? {
        reloadIfNeeded()
        return loadedItems.firstOrNull { it.id == "zelda_triforce" } ?: loadedItems.firstOrNull()
    }

    fun onNumericSymbolKey(literal: String, allowed: Boolean): Boolean =
        secretMatcher.onNumericSymbolKey(literal, allowed)

    fun onSecretBackspace() {
        secretMatcher.onBackspace()
    }

    fun resetSecretBuffer() {
        secretMatcher.reset()
    }

    val secretPrefixDeleteCount: Int get() = secretMatcher.prefixDeleteCount

    companion object {
        fun deDir(context: Context): File {
            val deCtx = context.createDeviceProtectedStorageContext()
            return File(deCtx.filesDir, PixelBoardLimits.CUSTOM_PACK_DIR)
        }

        fun customPackFile(context: Context): File =
            File(deDir(context), PixelBoardLimits.CUSTOM_PACK_FILE)

        fun readCustomPackSummary(context: Context): String? {
            val f = customPackFile(context)
            if (!f.isFile || f.length() > PixelBoardLimits.MAX_PACK_BYTES) return null
            val parsed = runCatching { PixelPackParser.parse(f.readText(Charsets.UTF_8)) }.getOrNull()
            val pack = parsed?.pack ?: return null
            return "${pack.title}（${pack.packId} v${pack.version} · ${pack.items.size} 組）"
        }
    }
}

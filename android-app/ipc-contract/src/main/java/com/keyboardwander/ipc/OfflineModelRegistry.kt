package com.keyboardwander.ipc

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.UserManager
import java.io.File

/**
 * Pure local-filesystem voice model availability resolver (ZERO networking, Gate 4C1 air-gap clean).
 * Shared across :ime (strict pre-check before allowing voice UI), :offline_ai, and :app-settings.
 */
object OfflineModelRegistry {

    const val ZIPFORMER_CTC_DIR_REL = "models/x-asr-zh-en-punct-int8"
    const val FIRERED_CTC_DIR_REL = "models/qwen3-asr-0.6b-int8"
    const val TINYASR_DIR_REL = TinyAsrCatalog.TINYASR_DIR_REL
    const val RESUME_SIDECAR_NAME = "resume.json"
    const val RESUME_SIDECAR_MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L
    private const val RESUME_MAX_FUTURE_SKEW_MS = 24L * 60L * 60L * 1000L
    private const val RESUME_SIDECAR_MAX_BYTES = 64 * 1024

    internal val LEGACY_MODEL_DIR_RELS = listOf(
        "models/whisper-base-int8",
        "models/zipformer-small-zh-en",
        "models/whisper-small-int8",
        "models/streaming-zipformer-zh-14m",
        "models/zipformer-ctc-zh-2025",
        "models/firered-asr2-ctc-zh-en",
    )

    private const val DIR_CACHE_TTL_NS = 15_000_000_000L
    private data class DirCacheEntry(val dir: File, val expiresAtNs: Long)
    private data class PackIdsCacheEntry(val ids: Set<String>, val expiresAtNs: Long)
    private val dirCache = java.util.concurrent.ConcurrentHashMap<String, DirCacheEntry>()
    private val tinyAsrPackIdsCache = java.util.concurrent.ConcurrentHashMap<String, PackIdsCacheEntry>()

    fun invalidateCache() {
        dirCache.clear()
        tinyAsrPackIdsCache.clear()
    }

    private fun isDebuggableBuild(context: Context): Boolean =
        (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    /** Direct Boot (BFU) guard: CE filesDir throws IllegalStateException before first user unlock! */
    private fun isUserUnlockedSafe(context: Context): Boolean =
        UserUnlockCache.isUserUnlocked(context, fallbackWhenServiceMissing = true)

    fun zipformerCtcInternalDir(context: Context): File = File(context.filesDir, ZIPFORMER_CTC_DIR_REL)

    fun fireRedCtcInternalDir(context: Context): File = File(context.filesDir, FIRERED_CTC_DIR_REL)

    fun tinyAsrInternalDir(context: Context): File = File(context.filesDir, TINYASR_DIR_REL)

    private fun resolveDir(context: Context, relDir: String, validator: (File) -> Boolean): File? {
        if (!isUserUnlockedSafe(context)) return null
        val cacheKey = runCatching { "${context.filesDir.absolutePath}|$relDir" }.getOrDefault(relDir)
        val nowNs = System.nanoTime()
        dirCache[cacheKey]?.let { entry ->
            if (nowNs < entry.expiresAtNs && entry.dir.isDirectory) return entry.dir
            dirCache.remove(cacheKey)
        }
        val resolved = runCatching {
            val candidates = buildList {
                add(File(context.filesDir, relDir))
                if (isDebuggableBuild(context)) {
                    context.getExternalFilesDir(null)?.let { add(File(it, relDir)) }
                }
            }
            candidates.firstOrNull { validator(it) }
        }.getOrNull()
        // Only cache positive hits so newly installed models in another process are detected immediately.
        if (resolved != null) {
            dirCache[cacheKey] = DirCacheEntry(resolved, nowNs + DIR_CACHE_TTL_NS)
        }
        return resolved
    }

    fun resolveZipformerCtcDir(context: Context): File? =
        resolveDir(context, ZIPFORMER_CTC_DIR_REL, ::isValidZipformerCtcDir)

    fun resolveFireRedCtcDir(context: Context): File? =
        resolveDir(context, FIRERED_CTC_DIR_REL, ::isValidFireRedCtcDir)

    fun resolveTinyAsrDir(context: Context): File? =
        resolveDir(context, TINYASR_DIR_REL, ::isValidTinyAsrDir)

    fun resolveDirForEngine(context: Context, engineMode: Int): File? = when (engineMode) {
        KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC -> resolveZipformerCtcDir(context)
        KeyboardWanderPrefs.VOICE_FIRERED_CTC -> resolveFireRedCtcDir(context)
        KeyboardWanderPrefs.VOICE_TINYASR -> resolveTinyAsrDir(context)
        else -> null
    }

    fun isValidZipformerCtcDir(dir: File): Boolean {
        if (!dir.isDirectory) return false
        val enc = File(dir, "encoder-epoch-99-avg-1.int8.onnx")
        val dec = File(dir, "decoder-epoch-99-avg-1.onnx")
        val join = File(dir, "joiner-epoch-99-avg-1.int8.onnx")
        val tok = File(dir, "tokens.txt")
        return enc.isFile && enc.length() > 1024L &&
            dec.isFile && dec.length() > 1024L &&
            join.isFile && join.length() > 1024L &&
            tok.isFile && tok.length() > 128L
    }

    fun isValidFireRedCtcDir(dir: File): Boolean {
        if (!dir.isDirectory) return false
        val conv = File(dir, "conv_frontend.onnx")
        val enc = File(dir, "encoder.int8.onnx")
        val dec = File(dir, "decoder.int8.onnx")
        val merges = File(dir, "tokenizer/merges.txt")
        val vocab = File(dir, "tokenizer/vocab.json")
        val tokCfg = File(dir, "tokenizer/tokenizer_config.json")
        return conv.isFile && conv.length() > 1024L &&
            enc.isFile && enc.length() > 1024L &&
            dec.isFile && dec.length() > 1024L &&
            merges.isFile && merges.length() > 128L &&
            vocab.isFile && vocab.length() > 128L &&
            tokCfg.isFile && tokCfg.length() > 16L
    }

    fun isValidTinyAsrVadFile(file: File): Boolean =
        file.isFile &&
            file.length() > 512L * 1024L &&
            file.length() <= TinyAsrCatalog.VAD_MAX_UNCOMPRESSED_BYTES

    fun isValidTinyAsrTzfFile(file: File): Boolean {
        if (!file.isFile) return false
        val len = file.length()
        if (len <= 1024L || len > TinyAsrCatalog.MODEL_MAX_UNCOMPRESSED_BYTES) return false
        return runCatching {
            file.inputStream().use { input ->
                val magic = ByteArray(3)
                var got = 0
                while (got < 3) {
                    val n = input.read(magic, got, 3 - got)
                    if (n <= 0) break
                    got += n
                }
                got == 3 &&
                    magic[0] == 'T'.code.toByte() &&
                    magic[1] == 'Z'.code.toByte() &&
                    magic[2] == 'F'.code.toByte()
            }
        }.getOrDefault(false)
    }

    fun isValidTinyAsrDir(dir: File): Boolean {
        if (!dir.isDirectory) return false
        if (!isValidTinyAsrVadFile(File(dir, TinyAsrCatalog.VAD_FILE_NAME))) return false
        return TinyAsrCatalog.PACKS.any { pack -> isValidTinyAsrTzfFile(File(dir, pack.asset.fileName)) }
    }

    fun installedTinyAsrPackIds(context: Context): Set<String> {
        if (!isUserUnlockedSafe(context)) return emptySet()
        val cacheKey = runCatching { context.filesDir.absolutePath }.getOrDefault("default")
        val nowNs = System.nanoTime()
        tinyAsrPackIdsCache[cacheKey]?.let { entry ->
            if (nowNs < entry.expiresAtNs) return entry.ids
            tinyAsrPackIdsCache.remove(cacheKey)
        }
        val dir = resolveTinyAsrDir(context) ?: return emptySet()
        val ids = TinyAsrCatalog.PACKS.mapNotNull { pack ->
            if (isValidTinyAsrTzfFile(File(dir, pack.asset.fileName))) pack.id else null
        }.toSet()
        if (ids.isNotEmpty()) {
            tinyAsrPackIdsCache[cacheKey] = PackIdsCacheEntry(ids, nowNs + DIR_CACHE_TTL_NS)
        }
        return ids
    }

    fun resolveTinyAsrVadFile(context: Context): File? {
        val dir = resolveTinyAsrDir(context) ?: return null
        return File(dir, TinyAsrCatalog.VAD_FILE_NAME).takeIf(::isValidTinyAsrVadFile)
    }

    fun resolveTinyAsrPackFile(context: Context, packId: String): File? {
        val pack = TinyAsrCatalog.packById(packId) ?: return null
        val dir = resolveTinyAsrDir(context) ?: return null
        return File(dir, pack.asset.fileName).takeIf(::isValidTinyAsrTzfFile)
    }

    fun isZipformerCtcReady(context: Context): Boolean = resolveZipformerCtcDir(context) != null

    fun isFireRedCtcReady(context: Context): Boolean = resolveFireRedCtcDir(context) != null

    fun isTinyAsrReady(context: Context): Boolean = resolveTinyAsrDir(context) != null

    fun isEngineReady(context: Context, engineMode: Int): Boolean = when (engineMode) {
        KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC -> isZipformerCtcReady(context)
        KeyboardWanderPrefs.VOICE_FIRERED_CTC -> isFireRedCtcReady(context)
        KeyboardWanderPrefs.VOICE_TINYASR -> isTinyAsrReady(context)
        KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM -> true
        else -> false
    }

    fun isAnyVoiceModelReady(context: Context): Boolean =
        isZipformerCtcReady(context) || isFireRedCtcReady(context) || isTinyAsrReady(context)

    /** Best-effort reclamation of removed legacy v1.4.x voice packs once storage is unlocked. */
    fun purgeLegacyVoiceModels(context: Context) {
        if (!isUserUnlockedSafe(context)) return
        runCatching {
            for (rel in LEGACY_MODEL_DIR_RELS) {
                val internal = File(context.filesDir, rel)
                if (internal.exists()) internal.deleteRecursively()
                if (isDebuggableBuild(context)) {
                    context.getExternalFilesDir(null)?.let { extRoot ->
                        val ext = File(extRoot, rel)
                        if (ext.exists()) ext.deleteRecursively()
                    }
                }
            }
        }
    }

    /**
     * Checks whether a fixed `.staging_<packId>` directory holds a fresh, structurally valid
     * `resume.json` sidecar so resumable partial downloads survive process death without being swept.
     */
    internal fun hasValidFreshResumeSidecar(
        stagingDir: File,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val sidecar = File(stagingDir, RESUME_SIDECAR_NAME)
        if (!sidecar.isFile) return false
        val size = sidecar.length()
        if (size < 2L || size > RESUME_SIDECAR_MAX_BYTES.toLong()) return false
        return runCatching {
            val json = org.json.JSONObject(sidecar.readText(Charsets.UTF_8))
            val schemaVersion = json.optInt("schemaVersion", 0)
            val packId = json.optString("packId", "").trim()
            val updatedAtMs = json.optLong("updatedAtMs", 0L)
            val files = json.optJSONArray("files")
            schemaVersion == 1 &&
                packId.isNotEmpty() &&
                updatedAtMs > 0L &&
                updatedAtMs <= nowMs + RESUME_MAX_FUTURE_SKEW_MS &&
                (nowMs - updatedAtMs) <= RESUME_SIDECAR_MAX_AGE_MS &&
                files != null &&
                files.length() > 0
        }.getOrDefault(false)
    }

    /**
     * Sweeps orphaned `.staging_*` and `*.old_*` directories under `filesDir/models`.
     * Preserves fixed `.staging_<packId>` directories listed in [preservePackIds] or carrying a
     * fresh valid `resume.json` sidecar for HTTP Range continuation after process death.
     */
    fun purgeOrphanedStagingDirs(context: Context, preservePackIds: Set<String> = emptySet()) {
        if (!isUserUnlockedSafe(context)) return
        runCatching {
            val modelsRoot = File(context.filesDir, "models")
            purgeOrphanedStagingDirsIn(modelsRoot, preservePackIds = preservePackIds)
        }
    }

    internal fun purgeOrphanedStagingDirsIn(
        modelsRoot: File,
        preservePackIds: Set<String> = emptySet(),
        nowMs: Long = System.currentTimeMillis(),
    ) {
        if (!modelsRoot.isDirectory) return
        modelsRoot.listFiles().orEmpty().forEach { entry ->
            val name = entry.name
            if (name.contains(".old_")) {
                entry.deleteRecursively()
            } else if (name.startsWith(".staging_")) {
                val suffix = name.removePrefix(".staging_")
                val isFreshTinyAsrStaging = name.startsWith(".staging_tinyasr_") &&
                    (nowMs - entry.lastModified()) in 0L..(10L * 60L * 1000L)
                val keep = suffix in preservePackIds ||
                    isFreshTinyAsrStaging ||
                    hasValidFreshResumeSidecar(entry, nowMs)
                if (!keep) {
                    entry.deleteRecursively()
                }
            }
        }
    }

    fun engineDisplayName(engineMode: Int): String = when (engineMode) {
        KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC -> AppI18n.t("voice.engine.mid_full", "X-ASR 中英主力包 (~168 MB)")
        KeyboardWanderPrefs.VOICE_FIRERED_CTC -> AppI18n.t("voice.engine.high_full", "Qwen3-ASR 旗艦多語包 (~941 MB)")
        KeyboardWanderPrefs.VOICE_TINYASR -> AppI18n.t("voice.engine.tinyasr_full", "TinyASR 輕量多語包 (~29–38 MB／語)")
        KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM -> AppI18n.t("voice.engine.sys_full", "系統／Google 線上語音服務（由用戶自主開啟）")
        else -> AppI18n.t("voice.engine.mid_full", "X-ASR 中英主力包 (~168 MB)")
    }

    /** Compact pill badge label shared across IME quick-switch confirmation UI. */
    fun engineShortLabel(engineMode: Int): String = when (engineMode) {
        KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC -> AppI18n.t("voice.engine.mid_short", "離線·中階")
        KeyboardWanderPrefs.VOICE_FIRERED_CTC -> AppI18n.t("voice.engine.high_short", "離線·旗艦")
        KeyboardWanderPrefs.VOICE_TINYASR -> AppI18n.t("voice.engine.tinyasr_short", "離線·多語")
        KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM -> "Google"
        else -> AppI18n.t("voice.engine.mid_short", "離線·中階")
    }

    /** Ultra-compact pill label for narrow IME VoiceBarView so status text stays readable on 360dp phones. */
    fun engineBarPillLabel(engineMode: Int): String = when (engineMode) {
        KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC -> AppI18n.t("voice.engine.mid_pill", "中階")
        KeyboardWanderPrefs.VOICE_FIRERED_CTC -> AppI18n.t("voice.engine.high_pill", "旗艦")
        KeyboardWanderPrefs.VOICE_TINYASR -> AppI18n.t("voice.engine.tinyasr_pill", "多語")
        KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM -> "Google"
        else -> AppI18n.t("voice.engine.mid_pill", "中階")
    }

    /** Explicit user-facing engine label shown on confirm buttons and active-state banners. */
    fun engineConfirmLabel(engineMode: Int): String = when (engineMode) {
        KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC -> AppI18n.t("voice.engine.mid_confirm", "離線語音（X-ASR 中英主力）")
        KeyboardWanderPrefs.VOICE_FIRERED_CTC -> AppI18n.t("voice.engine.high_confirm", "離線語音（Qwen3-ASR 旗艦多語）")
        KeyboardWanderPrefs.VOICE_TINYASR -> AppI18n.t("voice.engine.tinyasr_confirm", "離線語音（TinyASR 輕量多語）")
        KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM -> AppI18n.t("voice.engine.sys_confirm", "Google 系統語音")
        else -> AppI18n.t("voice.engine.mid_confirm", "離線語音（X-ASR 中英主力）")
    }
}

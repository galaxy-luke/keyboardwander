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

    const val ZIPFORMER_CTC_DIR_REL = "models/zipformer-ctc-zh-2025"
    const val WHISPER_SMALL_DIR_REL = "models/whisper-small-int8"
    const val FIRERED_CTC_DIR_REL = "models/firered-asr2-ctc-zh-en"
    const val STREAMING_ZH_DIR_REL = "models/streaming-zipformer-zh-14m"

    private val LEGACY_MODEL_DIR_RELS = listOf(
        "models/whisper-base-int8",
        "models/zipformer-small-zh-en",
    )

    private const val DIR_CACHE_TTL_NS = 15_000_000_000L
    private data class DirCacheEntry(val dir: File, val expiresAtNs: Long)
    private val dirCache = java.util.concurrent.ConcurrentHashMap<String, DirCacheEntry>()

    fun invalidateCache() {
        dirCache.clear()
    }

    private fun isDebuggableBuild(context: Context): Boolean =
        (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    /** Direct Boot (BFU) guard: CE filesDir throws IllegalStateException before first user unlock! */
    private fun isUserUnlockedSafe(context: Context): Boolean =
        UserUnlockCache.isUserUnlocked(context, fallbackWhenServiceMissing = true)

    fun zipformerCtcInternalDir(context: Context): File = File(context.filesDir, ZIPFORMER_CTC_DIR_REL)

    fun whisperSmallInternalDir(context: Context): File = File(context.filesDir, WHISPER_SMALL_DIR_REL)

    fun fireRedCtcInternalDir(context: Context): File = File(context.filesDir, FIRERED_CTC_DIR_REL)

    fun streamingZhInternalDir(context: Context): File = File(context.filesDir, STREAMING_ZH_DIR_REL)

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

    fun resolveWhisperSmallDir(context: Context): File? =
        resolveDir(context, WHISPER_SMALL_DIR_REL, ::isValidWhisperSmallDir)

    fun resolveFireRedCtcDir(context: Context): File? =
        resolveDir(context, FIRERED_CTC_DIR_REL, ::isValidFireRedCtcDir)

    fun resolveStreamingZhDir(context: Context): File? =
        resolveDir(context, STREAMING_ZH_DIR_REL, ::isValidStreamingZhDir)

    fun resolveDirForEngine(context: Context, engineMode: Int): File? = when (engineMode) {
        KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC -> resolveZipformerCtcDir(context)
        KeyboardWanderPrefs.VOICE_WHISPER_SMALL -> resolveWhisperSmallDir(context)
        KeyboardWanderPrefs.VOICE_FIRERED_CTC -> resolveFireRedCtcDir(context)
        KeyboardWanderPrefs.VOICE_STREAMING_ZH -> resolveStreamingZhDir(context)
        else -> null
    }

    fun isValidZipformerCtcDir(dir: File): Boolean {
        if (!dir.isDirectory) return false
        val model = File(dir, "model.int8.onnx")
        val tok = File(dir, "tokens.txt")
        return model.isFile && model.length() > 1024L &&
            tok.isFile && tok.length() > 128L
    }

    fun isValidWhisperSmallDir(dir: File): Boolean {
        if (!dir.isDirectory) return false
        val enc = File(dir, "small-encoder.int8.onnx")
        val dec = File(dir, "small-decoder.int8.onnx")
        val tok = File(dir, "small-tokens.txt")
        return enc.isFile && enc.length() > 1024L &&
            dec.isFile && dec.length() > 1024L &&
            tok.isFile && tok.length() > 128L
    }

    fun isValidFireRedCtcDir(dir: File): Boolean {
        if (!dir.isDirectory) return false
        val model = File(dir, "model.int8.onnx")
        val tok = File(dir, "tokens.txt")
        return model.isFile && model.length() > 1024L &&
            tok.isFile && tok.length() > 128L
    }

    fun isValidStreamingZhDir(dir: File): Boolean {
        if (!dir.isDirectory) return false
        val enc = File(dir, "encoder-epoch-99-avg-1.int8.onnx")
        val dec = File(dir, "decoder-epoch-99-avg-1.int8.onnx")
        val join = File(dir, "joiner-epoch-99-avg-1.int8.onnx")
        val tok = File(dir, "tokens.txt")
        return enc.isFile && enc.length() > 1024L &&
            dec.isFile && dec.length() > 1024L &&
            join.isFile && join.length() > 1024L &&
            tok.isFile && tok.length() > 128L
    }

    fun isZipformerCtcReady(context: Context): Boolean = resolveZipformerCtcDir(context) != null

    fun isWhisperSmallReady(context: Context): Boolean = resolveWhisperSmallDir(context) != null

    fun isFireRedCtcReady(context: Context): Boolean = resolveFireRedCtcDir(context) != null

    fun isStreamingZhReady(context: Context): Boolean = resolveStreamingZhDir(context) != null

    fun isEngineReady(context: Context, engineMode: Int): Boolean = when (engineMode) {
        KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC -> isZipformerCtcReady(context)
        KeyboardWanderPrefs.VOICE_WHISPER_SMALL -> isWhisperSmallReady(context)
        KeyboardWanderPrefs.VOICE_FIRERED_CTC -> isFireRedCtcReady(context)
        KeyboardWanderPrefs.VOICE_STREAMING_ZH -> isStreamingZhReady(context)
        KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM -> true
        else -> false
    }

    fun isAnyVoiceModelReady(context: Context): Boolean =
        isZipformerCtcReady(context) || isWhisperSmallReady(context) || isFireRedCtcReady(context) || isStreamingZhReady(context)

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
     * Sweeps orphaned `.staging_*` and `*.old_*` directories under `filesDir/models`.
     * Call ONLY when no voice model download is in flight (e.g., right after acquiring download lock).
     */
    fun purgeOrphanedStagingDirs(context: Context) {
        if (!isUserUnlockedSafe(context)) return
        runCatching {
            val modelsRoot = File(context.filesDir, "models")
            purgeOrphanedStagingDirsIn(modelsRoot)
        }
    }

    internal fun purgeOrphanedStagingDirsIn(modelsRoot: File) {
        if (!modelsRoot.isDirectory) return
        modelsRoot.listFiles().orEmpty().forEach { entry ->
            val name = entry.name
            if (name.startsWith(".staging_") || name.contains(".old_")) {
                entry.deleteRecursively()
            }
        }
    }

    fun engineDisplayName(engineMode: Int): String = when (engineMode) {
        KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC -> "Zipformer-CTC 極速中文包 (~350 MB)"
        KeyboardWanderPrefs.VOICE_WHISPER_SMALL -> "Whisper-small 標點多語包 (~358 MB)"
        KeyboardWanderPrefs.VOICE_FIRERED_CTC -> "FireRedASR2-CTC 旗艦中英包 (~740 MB)"
        KeyboardWanderPrefs.VOICE_STREAMING_ZH -> "Streaming Zipformer 串流即時中文包 (~25 MB)"
        KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM -> "系統／Google 線上語音服務（由用戶自主開啟）"
        else -> "Zipformer-CTC 極速中文包 (~350 MB)"
    }

    /** Compact pill badge label shared across IME quick-switch confirmation UI. */
    fun engineShortLabel(engineMode: Int): String = when (engineMode) {
        KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC -> "離線·極速"
        KeyboardWanderPrefs.VOICE_WHISPER_SMALL -> "離線·標點"
        KeyboardWanderPrefs.VOICE_FIRERED_CTC -> "離線·旗艦"
        KeyboardWanderPrefs.VOICE_STREAMING_ZH -> "離線·串流"
        KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM -> "Google"
        else -> "離線·極速"
    }

    /** Ultra-compact pill label for narrow IME VoiceBarView so status text stays readable on 360dp phones. */
    fun engineBarPillLabel(engineMode: Int): String = when (engineMode) {
        KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC -> "極速"
        KeyboardWanderPrefs.VOICE_WHISPER_SMALL -> "標點"
        KeyboardWanderPrefs.VOICE_FIRERED_CTC -> "旗艦"
        KeyboardWanderPrefs.VOICE_STREAMING_ZH -> "串流"
        KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM -> "Google"
        else -> "極速"
    }

    /** Explicit user-facing engine label shown on confirm buttons and active-state banners. */
    fun engineConfirmLabel(engineMode: Int): String = when (engineMode) {
        KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC -> "離線語音（Zipformer 極速中文）"
        KeyboardWanderPrefs.VOICE_WHISPER_SMALL -> "離線語音（Whisper-small 標點多語）"
        KeyboardWanderPrefs.VOICE_FIRERED_CTC -> "離線語音（FireRedASR2 旗艦中英）"
        KeyboardWanderPrefs.VOICE_STREAMING_ZH -> "離線語音（Streaming 串流即時中文）"
        KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM -> "Google 系統語音"
        else -> "離線語音（Zipformer 極速中文）"
    }
}

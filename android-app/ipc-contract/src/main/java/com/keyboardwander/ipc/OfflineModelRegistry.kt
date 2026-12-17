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

    const val WHISPER_DIR_REL = "models/whisper-base-int8"
    const val ZIPFORMER_DIR_REL = "models/zipformer-small-zh-en"

    private fun isDebuggableBuild(context: Context): Boolean =
        (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    /** Direct Boot (BFU) guard: CE filesDir throws IllegalStateException before first user unlock! */
    private fun isUserUnlockedSafe(context: Context): Boolean = runCatching {
        val um = context.getSystemService(Context.USER_SERVICE) as? UserManager
        um?.isUserUnlocked ?: true
    }.getOrDefault(false)

    fun whisperInternalDir(context: Context): File = File(context.filesDir, WHISPER_DIR_REL)

    fun zipformerInternalDir(context: Context): File = File(context.filesDir, ZIPFORMER_DIR_REL)

    fun resolveWhisperDir(context: Context): File? {
        if (!isUserUnlockedSafe(context)) return null
        return runCatching {
            val candidates = buildList {
                add(whisperInternalDir(context))
                if (isDebuggableBuild(context)) {
                    context.getExternalFilesDir(null)?.let { add(File(it, WHISPER_DIR_REL)) }
                }
            }
            candidates.firstOrNull { isValidWhisperDir(it) }
        }.getOrNull()
    }

    fun resolveZipformerDir(context: Context): File? {
        if (!isUserUnlockedSafe(context)) return null
        return runCatching {
            val candidates = buildList {
                add(zipformerInternalDir(context))
                if (isDebuggableBuild(context)) {
                    context.getExternalFilesDir(null)?.let { add(File(it, ZIPFORMER_DIR_REL)) }
                }
            }
            candidates.firstOrNull { isValidZipformerDir(it) }
        }.getOrNull()
    }

    fun isValidWhisperDir(dir: File): Boolean {
        if (!dir.isDirectory) return false
        val enc = File(dir, "base-encoder.int8.onnx")
        val dec = File(dir, "base-decoder.int8.onnx")
        val tok = File(dir, "base-tokens.txt")
        return enc.isFile && enc.length() > 1024L &&
            dec.isFile && dec.length() > 1024L &&
            tok.isFile && tok.length() > 128L
    }

    fun isValidZipformerDir(dir: File): Boolean {
        if (!dir.isDirectory) return false
        val tok = File(dir, "tokens.txt")
        if (!tok.isFile || tok.length() <= 128L) return false
        val files = dir.listFiles().orEmpty()
        val hasEnc = files.any { it.isFile && it.length() > 1024L && it.name.contains("encoder") && it.name.endsWith(".onnx") }
        val hasDec = files.any { it.isFile && it.length() > 1024L && it.name.contains("decoder") && it.name.endsWith(".onnx") }
        val hasJoin = files.any { it.isFile && it.length() > 1024L && it.name.contains("joiner") && it.name.endsWith(".onnx") }
        return hasEnc && hasDec && hasJoin
    }

    fun isWhisperReady(context: Context): Boolean = resolveWhisperDir(context) != null

    fun isZipformerReady(context: Context): Boolean = resolveZipformerDir(context) != null

    fun isEngineReady(context: Context, engineMode: Int): Boolean = when (engineMode) {
        KeyboardWanderPrefs.VOICE_ZIPFORMER -> isZipformerReady(context)
        KeyboardWanderPrefs.VOICE_HYBRID -> isZipformerReady(context) && isWhisperReady(context)
        KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM -> true
        else -> isWhisperReady(context)
    }

    fun isAnyVoiceModelReady(context: Context): Boolean =
        isWhisperReady(context) || isZipformerReady(context)

    fun engineDisplayName(engineMode: Int): String = when (engineMode) {
        KeyboardWanderPrefs.VOICE_ZIPFORMER -> "Zipformer-small 流式語音包 (~190 MB)"
        KeyboardWanderPrefs.VOICE_HYBRID -> "兩段式混合語音（需同時安裝 Zipformer 與 Whisper）"
        KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM -> "系統／Google 線上語音服務（由用戶自主開啟）"
        else -> "Whisper-base int8 離線語音包 (~153 MB)"
    }

    /** Compact pill badge label shared across IME voice bar & quick-switch confirmation UI. */
    fun engineShortLabel(engineMode: Int): String = when (engineMode) {
        KeyboardWanderPrefs.VOICE_ZIPFORMER -> "離線·Z"
        KeyboardWanderPrefs.VOICE_HYBRID -> "離線·雙"
        KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM -> "Google"
        else -> "離線·W"
    }

    /** Explicit user-facing engine label shown on confirm buttons and active-state banners. */
    fun engineConfirmLabel(engineMode: Int): String = when (engineMode) {
        KeyboardWanderPrefs.VOICE_ZIPFORMER -> "離線語音（Zipformer 即時）"
        KeyboardWanderPrefs.VOICE_HYBRID -> "離線雙擎混合（Zipformer＋Whisper）"
        KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM -> "Google 系統語音"
        else -> "離線語音（Whisper 精準）"
    }
}

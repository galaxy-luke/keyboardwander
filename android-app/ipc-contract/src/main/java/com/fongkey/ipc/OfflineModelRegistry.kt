package com.fongkey.ipc

import android.content.Context
import android.content.pm.ApplicationInfo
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

    fun whisperInternalDir(context: Context): File = File(context.filesDir, WHISPER_DIR_REL)

    fun zipformerInternalDir(context: Context): File = File(context.filesDir, ZIPFORMER_DIR_REL)

    fun resolveWhisperDir(context: Context): File? {
        val candidates = buildList {
            add(whisperInternalDir(context))
            if (isDebuggableBuild(context)) {
                context.getExternalFilesDir(null)?.let { add(File(it, WHISPER_DIR_REL)) }
            }
        }
        return candidates.firstOrNull { isValidWhisperDir(it) }
    }

    fun resolveZipformerDir(context: Context): File? {
        val candidates = buildList {
            add(zipformerInternalDir(context))
            if (isDebuggableBuild(context)) {
                context.getExternalFilesDir(null)?.let { add(File(it, ZIPFORMER_DIR_REL)) }
            }
        }
        return candidates.firstOrNull { isValidZipformerDir(it) }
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
        FongKeyPrefs.VOICE_ZIPFORMER -> isZipformerReady(context)
        else -> isWhisperReady(context)
    }

    fun isAnyVoiceModelReady(context: Context): Boolean =
        isWhisperReady(context) || isZipformerReady(context)

    fun engineDisplayName(engineMode: Int): String = when (engineMode) {
        FongKeyPrefs.VOICE_ZIPFORMER -> "Zipformer-small 流式語音包 (~190 MB)"
        else -> "Whisper-base int8 離線語音包 (~153 MB)"
    }
}

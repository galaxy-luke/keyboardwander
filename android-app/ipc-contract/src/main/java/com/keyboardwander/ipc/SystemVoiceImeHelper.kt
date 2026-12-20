package com.keyboardwander.ipc

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/**
 * Discovers built-in Android / Google Speech Recognition services (`RecognitionService`)
 * via PackageManager for opt-in in-keyboard VoiceBar dictation (zero SpeechRecognizer/network APIs in :ime).
 */
object SystemVoiceImeHelper {

    private const val ACTION_RECOGNITION_SERVICE = "android.speech.RecognitionService"
    private const val CACHE_TTL_NS = 30_000_000_000L

    private data class MatchCache(val match: RecognitionMatch?, val expiresAtNs: Long)
    @Volatile private var matchCache: MatchCache? = null

    fun invalidateCache() {
        matchCache = null
    }

    private val GOOGLE_RECOGNITION_PKGS = listOf(
        "com.google.android.googlequicksearchbox",
        "com.google.android.tts",
        "com.google.android.voicesearch",
        "com.google.android.as",
    )

    data class RecognitionMatch(
        val component: ComponentName,
        val label: String,
        val isGoogle: Boolean,
    )

    fun isSpeechServiceReady(context: Context, forceRefresh: Boolean = false): Boolean =
        findPreferredRecognitionService(context, forceRefresh = forceRefresh) != null

    fun findPreferredRecognitionService(context: Context, forceRefresh: Boolean = false): RecognitionMatch? {
        val nowNs = System.nanoTime()
        if (!forceRefresh) {
            matchCache?.let { snap ->
                if (nowNs < snap.expiresAtNs) return snap.match
            }
        }
        val pm = context.packageManager
        val intent = Intent(ACTION_RECOGNITION_SERVICE)
        val services = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentServices(intent, 0)
            }
        }.getOrDefault(emptyList())

        var bestRank = Int.MAX_VALUE
        var bestMatch: RecognitionMatch? = null

        for (ri in services) {
            val si = ri.serviceInfo ?: continue
            val pkg = si.packageName ?: continue
            val googleIdx = GOOGLE_RECOGNITION_PKGS.indexOf(pkg)
            val rank = when {
                googleIdx >= 0 -> googleIdx
                pkg.startsWith("com.google.android.") -> GOOGLE_RECOGNITION_PKGS.size
                else -> GOOGLE_RECOGNITION_PKGS.size + 1
            }
            if (rank < bestRank) {
                bestRank = rank
                val label = runCatching { ri.loadLabel(pm).toString() }
                    .getOrDefault(pkg)
                    .ifBlank { pkg }
                bestMatch = RecognitionMatch(
                    component = ComponentName(pkg, si.name),
                    label = label,
                    isGoogle = (googleIdx >= 0 || pkg.startsWith("com.google.android.")),
                )
            }
        }
        matchCache = MatchCache(bestMatch, nowNs + CACHE_TTL_NS)
        return bestMatch
    }

    fun describeAvailability(context: Context): String {
        val match = findPreferredRecognitionService(context)
        if (match != null) {
            val tag = if (match.isGoogle) "Google 系統語音服務" else match.label
            return "已偵測到內建「$tag」（將於鍵盤內直接收音轉譯，僅語音時由系統處理；可隨時切回完全離線語音）"
        }
        return "本機未偵測到 Google／系統語音辨識服務；建議使用下方 100% 離線語音包"
    }
}

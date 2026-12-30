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

    private data class CandidatesCache(val matches: List<RecognitionMatch>, val expiresAtNs: Long)
    @Volatile private var candidatesCache: CandidatesCache? = null

    fun invalidateCache() {
        candidatesCache = null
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
        findRecognitionServiceCandidates(context, forceRefresh = forceRefresh).isNotEmpty()

    fun findPreferredRecognitionService(context: Context, forceRefresh: Boolean = false): RecognitionMatch? =
        findRecognitionServiceCandidates(context, forceRefresh = forceRefresh).firstOrNull()

    fun findRecognitionServiceCandidates(
        context: Context,
        forceRefresh: Boolean = false,
    ): List<RecognitionMatch> {
        val nowNs = System.nanoTime()
        if (!forceRefresh) {
            candidatesCache?.let { snap ->
                if (nowNs < snap.expiresAtNs) return snap.matches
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

        val seen = HashSet<ComponentName>()
        val ranked = ArrayList<Pair<Int, RecognitionMatch>>()

        for (ri in services) {
            val si = ri.serviceInfo ?: continue
            if (!si.exported) continue
            val pkg = si.packageName ?: continue
            val name = si.name ?: continue
            val component = ComponentName(pkg, name)
            if (!seen.add(component)) continue
            val rank = rankPackage(pkg)
            val label = runCatching { ri.loadLabel(pm).toString() }
                .getOrDefault(pkg)
                .ifBlank { pkg }
            ranked.add(
                rank to RecognitionMatch(
                    component = component,
                    label = label,
                    isGoogle = isGooglePackage(pkg),
                ),
            )
        }
        val sorted = ranked.sortedBy { it.first }.map { it.second }
        candidatesCache = CandidatesCache(sorted, nowNs + CACHE_TTL_NS)
        return sorted
    }

    /**
     * Pure JVM-testable package preference ranking (lower = higher priority).
     */
    internal fun rankPackage(pkg: String): Int {
        val googleIdx = GOOGLE_RECOGNITION_PKGS.indexOf(pkg)
        return when {
            googleIdx >= 0 -> googleIdx
            pkg.startsWith("com.google.android.") -> GOOGLE_RECOGNITION_PKGS.size
            else -> GOOGLE_RECOGNITION_PKGS.size + 1
        }
    }

    internal fun isGooglePackage(pkg: String): Boolean =
        GOOGLE_RECOGNITION_PKGS.contains(pkg) || pkg.startsWith("com.google.android.")

    /**
     * Builds the ordered fallback list for SpeechRecognizer creation.
     * `null` represents the OS default `SpeechRecognizer.createSpeechRecognizer(context)`.
     */
    fun <T> planFallbackOrder(candidates: List<T>): List<T?> {
        if (candidates.isEmpty()) return listOf(null)
        val out = ArrayList<T?>(candidates.size + 1)
        out.addAll(candidates)
        // Always include the OS default recognizer as an independent fallback in case
        // explicit component binding hangs or fails on Android 12-17 / HyperOS.
        out.add(null)
        return out
    }

    /**
     * Zero-PII ASCII provider tag for `voice_diag` (never emits arbitrary third-party package names).
     */
    fun classifyProviderTag(component: ComponentName?): String =
        classifyProviderTagByPackage(component?.packageName)

    internal fun classifyProviderTagByPackage(pkg: String?): String = when {
        pkg.isNullOrBlank() -> "default"
        pkg == "com.google.android.googlequicksearchbox" -> "google_qsb"
        pkg == "com.google.android.tts" -> "google_tts"
        pkg == "com.google.android.voicesearch" -> "google_vs"
        pkg == "com.google.android.as" -> "google_as"
        pkg.startsWith("com.google.android.") -> "google_other"
        else -> "system_other"
    }

    fun describeAvailability(context: Context): String {
        val match = findPreferredRecognitionService(context)
        if (match != null) {
            val tag = if (match.isGoogle) {
                AppI18n.t("voice.sys_service_name", "Google 系統語音服務")
            } else {
                match.label
            }
            return AppI18n.tf(
                "voice.sys_detected",
                "已偵測到內建「{tag}」（將於鍵盤內直接收音轉譯，僅語音時由系統處理；可隨時切回完全離線語音）",
                "tag" to tag,
            )
        }
        return AppI18n.t(
            "voice.sys_missing",
            "本機未偵測到 Google／系統語音辨識服務；建議使用下方 100% 離線語音包",
        )
    }
}

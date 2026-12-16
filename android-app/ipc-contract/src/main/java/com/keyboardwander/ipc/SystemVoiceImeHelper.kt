package com.keyboardwander.ipc

import android.content.Context
import android.view.inputmethod.InputMethodInfo
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodSubtype

/**
 * Discovers built-in Android / Google Voice Typing IMEs via [InputMethodManager] only
 * (zero networking code, safe for air-gapped `:ime` and shared with `:app-settings`).
 */
object SystemVoiceImeHelper {

    data class VoiceImeMatch(
        val id: String,
        val packageName: String,
        val subtype: InputMethodSubtype?,
        val label: String,
        val isGoogle: Boolean,
        val enabled: Boolean,
    )

    private val GOOGLE_VOICE_PKGS = setOf(
        "com.google.android.tts",
        "com.google.android.googlequicksearchbox",
        "com.google.android.voicesearch",
        "com.google.android.as",
    )

    fun findEnabledVoiceIme(context: Context): VoiceImeMatch? =
        findBestVoiceIme(context, onlyEnabled = true)

    fun findAnyInstalledVoiceIme(context: Context): VoiceImeMatch? =
        findBestVoiceIme(context, onlyEnabled = false)

    fun describeAvailability(context: Context): String {
        val enabled = findEnabledVoiceIme(context)
        if (enabled != null) {
            return "偵測到系統語音服務：${enabled.label}（僅於您主動切換／使用時由系統處理）"
        }
        val installed = findAnyInstalledVoiceIme(context)
        return if (installed != null) {
            "偵測到 ${installed.label}，但尚未於系統「螢幕小鍵盤管理」勾選啟用；使用時將引導切換"
        } else {
            "本機未偵測到獨立 Google／系統語音輸入法，點擊語音鍵時將開啟系統輸入法選單"
        }
    }

    private fun findBestVoiceIme(context: Context, onlyEnabled: Boolean): VoiceImeMatch? {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            ?: return null
        val pm = context.packageManager
        val enabledList = runCatching { imm.enabledInputMethodList }.getOrDefault(emptyList())
        val enabledIds = enabledList.asSequence().map { it.id }.toHashSet()
        val candidates = if (onlyEnabled) {
            enabledList
        } else {
            runCatching { imm.inputMethodList }.getOrDefault(emptyList())
        }

        var bestScore = -1
        var bestMatch: VoiceImeMatch? = null

        for (info in candidates) {
            if (info.packageName == context.packageName) continue
            val scoreAndSubtype = scoreCandidate(info) ?: continue
            val (score, voiceSubtype) = scoreAndSubtype
            if (score > bestScore) {
                bestScore = score
                val label = runCatching { info.loadLabel(pm).toString() }
                    .getOrDefault(info.packageName)
                    .ifBlank { info.packageName }
                val pkg = info.packageName
                val isGoogle = pkg in GOOGLE_VOICE_PKGS || pkg.startsWith("com.google.android.")
                bestMatch = VoiceImeMatch(
                    id = info.id,
                    packageName = pkg,
                    subtype = voiceSubtype,
                    label = label,
                    isGoogle = isGoogle,
                    enabled = info.id in enabledIds,
                )
            }
        }
        return bestMatch
    }

    private fun scoreCandidate(info: InputMethodInfo): Pair<Int, InputMethodSubtype?>? {
        val pkg = info.packageName
        val svcName = info.serviceName.orEmpty()
        var voiceSubtype: InputMethodSubtype? = null
        var hasVoiceSubtype = false
        var allVoiceSubtypes = info.subtypeCount > 0

        for (i in 0 until info.subtypeCount) {
            val st = info.getSubtypeAt(i)
            if (st.mode.equals("voice", ignoreCase = true)) {
                if (!hasVoiceSubtype) voiceSubtype = st
                hasVoiceSubtype = true
            } else {
                allVoiceSubtypes = false
            }
        }

        val isGoogleStandalonePkg = pkg in GOOGLE_VOICE_PKGS
        val isVoiceServiceClass = svcName.contains("Voice", ignoreCase = true)

        val baseScore = when {
            isGoogleStandalonePkg && (hasVoiceSubtype || isVoiceServiceClass || info.subtypeCount == 0) -> 100
            isVoiceServiceClass && (allVoiceSubtypes || info.subtypeCount == 0) -> 85
            hasVoiceSubtype && allVoiceSubtypes -> 75
            pkg.startsWith("com.google.android.") && hasVoiceSubtype -> 60
            hasVoiceSubtype -> 45
            else -> return null
        }

        val googleBoost = if (pkg.startsWith("com.google.android.")) 10 else 0
        return (baseScore + googleBoost) to voiceSubtype
    }
}

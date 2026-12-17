package com.keyboardwander.settings

import android.content.Context
import android.content.SharedPreferences
import com.keyboardwander.ipc.KeyboardWanderPrefs

/**
 * Credential-Encrypted (CE) private UI-state store for :app-settings.
 * Strictly isolated from DE KeyboardWanderPrefs so pure UI memory never pollutes :ime or backups.
 */
class SettingsUiStore private constructor(
    private val prefs: SharedPreferences,
) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
    )

    /**
     * Returns the last selected primary tab index: [TAB_BASIC] (0) or [TAB_ADVANCED] (1).
     * Defaults to [TAB_BASIC] when unset or out of range.
     */
    fun readLastPrimaryTab(): Int {
        val raw = prefs.getInt(KEY_LAST_PRIMARY_TAB, TAB_BASIC)
        return if (raw == TAB_BASIC || raw == TAB_ADVANCED) raw else TAB_BASIC
    }

    /**
     * Persists [tab] only when it is [TAB_BASIC] (0) or [TAB_ADVANCED] (1).
     * Secondary tabs (Guide, Sponsor) and deep-links do not overwrite or normalize stored memory.
     */
    fun writeLastPrimaryTab(tab: Int) {
        if (tab != TAB_BASIC && tab != TAB_ADVANCED) return
        prefs.edit().putInt(KEY_LAST_PRIMARY_TAB, tab).apply()
    }

    /**
     * Returns the user's preferred offline voice engine mode in 1..3
     * (1=Whisper, 2=Zipformer, 3=Hybrid). Defaults to [KeyboardWanderPrefs.VOICE_WHISPER] (1).
     */
    fun readPreferredOfflineVoiceMode(): Int {
        val raw = prefs.getInt(KEY_PREFERRED_OFFLINE_VOICE_MODE, KeyboardWanderPrefs.VOICE_WHISPER)
        return if (raw in OFFLINE_VOICE_MODE_MIN..OFFLINE_VOICE_MODE_MAX) {
            raw
        } else {
            KeyboardWanderPrefs.VOICE_WHISPER
        }
    }

    /**
     * Persists [mode] only when it is an offline voice mode in 1..3.
     * Opt-in Google/system mode (4) or invalid values are ignored so offline preference is preserved.
     */
    fun writePreferredOfflineVoiceMode(mode: Int) {
        if (mode !in OFFLINE_VOICE_MODE_MIN..OFFLINE_VOICE_MODE_MAX) return
        prefs.edit().putInt(KEY_PREFERRED_OFFLINE_VOICE_MODE, mode).apply()
    }

    companion object {
        const val PREFS_NAME = "fk_settings_ui"
        const val KEY_LAST_PRIMARY_TAB = "last_primary_tab"
        const val KEY_PREFERRED_OFFLINE_VOICE_MODE = "preferred_offline_voice_mode"

        const val TAB_BASIC = 0
        const val TAB_ADVANCED = 1

        private const val OFFLINE_VOICE_MODE_MIN = KeyboardWanderPrefs.VOICE_WHISPER // 1
        private const val OFFLINE_VOICE_MODE_MAX = KeyboardWanderPrefs.VOICE_HYBRID  // 3
    }
}

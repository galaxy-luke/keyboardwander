package com.keyboardwander.settings

import android.content.Context
import android.content.SharedPreferences
import com.keyboardwander.ipc.KeyboardWanderPrefs

/**
 * Credential-Encrypted (CE) private UI-state store for :app-settings.
 * Strictly isolated from DE KeyboardWanderPrefs so pure UI memory never pollutes :ime or backups.
 */
class SettingsUiStore internal constructor(
    private val prefs: SharedPreferences,
) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
    )

    init {
        migrateIfNeeded()
    }

    private fun migrateIfNeeded() {
        val storedSchema = prefs.getInt(KEY_UI_SCHEMA_VERSION, 0)
        if (storedSchema >= CURRENT_UI_SCHEMA_VERSION) return
        val editor = prefs.edit()
        if (prefs.contains(KEY_PREFERRED_OFFLINE_VOICE_MODE)) {
            val legacyMode = prefs.getInt(KEY_PREFERRED_OFFLINE_VOICE_MODE, KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC)
            val migratedMode = when (legacyMode) {
                1 -> KeyboardWanderPrefs.VOICE_WHISPER_SMALL   // legacy Whisper-base -> Whisper-small
                2 -> KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC   // legacy Zipformer-small -> Zipformer-CTC
                3 -> KeyboardWanderPrefs.VOICE_FIRERED_CTC     // legacy Hybrid -> FireRedASR2-CTC
                else -> KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC
            }
            editor.putInt(KEY_PREFERRED_OFFLINE_VOICE_MODE, migratedMode)
        }
        editor.putInt(KEY_UI_SCHEMA_VERSION, CURRENT_UI_SCHEMA_VERSION).apply()
    }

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
     * (1=Zipformer-CTC, 2=Whisper-small, 3=FireRedASR2-CTC). Defaults to [KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC] (1).
     */
    fun readPreferredOfflineVoiceMode(): Int {
        val raw = prefs.getInt(KEY_PREFERRED_OFFLINE_VOICE_MODE, KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC)
        return if (raw in OFFLINE_VOICE_MODE_MIN..OFFLINE_VOICE_MODE_MAX) {
            raw
        } else {
            KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC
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
        const val KEY_UI_SCHEMA_VERSION = "ui_schema_version"
        const val CURRENT_UI_SCHEMA_VERSION = 13

        const val TAB_BASIC = 0
        const val TAB_ADVANCED = 1

        private const val OFFLINE_VOICE_MODE_MIN = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC // 1
        private const val OFFLINE_VOICE_MODE_MAX = KeyboardWanderPrefs.VOICE_FIRERED_CTC   // 3
    }
}

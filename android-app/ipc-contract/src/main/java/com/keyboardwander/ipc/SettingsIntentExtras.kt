package com.keyboardwander.ipc

/**
 * Shared Intent extra keys for cross-process deep-linking from :ime / notifications into :app-settings.
 * Pure Kotlin (zero android.* dependencies) to keep :ipc-contract platform-agnostic.
 */
object SettingsIntentExtras {
    const val EXTRA_SCROLL_TO_HANDWRITING = "scroll_to_handwriting"
    const val EXTRA_SCROLL_TO_VOICE = "scroll_to_voice"
    const val EXTRA_SCROLL_TO_VOICE_PUNCT = "scroll_to_voice_punct"
    const val EXTRA_SCROLL_TO_TRANSLATE = "scroll_to_translate"
    const val EXTRA_SCROLL_TO_CLIPBOARD = "scroll_to_clipboard"
    const val EXTRA_MISSING_LANGS = "missing_translate_langs"
}

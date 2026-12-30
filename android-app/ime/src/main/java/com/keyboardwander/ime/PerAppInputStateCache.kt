package com.keyboardwander.ime

/**
 * Pure in-RAM LRU cache remembering each host app's last intentionally chosen
 * language state (Chinese vs English, and Traditional vs Simplified).
 *
 * Zero-PII & Security Invariants:
 * - Never written to disk, never backed up, never included in Zero-PII reports.
 * - Never records or reads inside sensitive / password / financial-armor / incognito /
 *   numeric / ASCII-only (Email/URI) fields so special fields never pollute an app's
 *   normal text-field language preference.
 */
internal class PerAppInputStateCache(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    data class AppLanguageState(
        val englishMode: Boolean,
        val simplifiedMode: Boolean,
        val styleProfile: Int = STYLE_BALANCED,
        val extLangId: String? = null,
    )

    private val lru = object : LinkedHashMap<String, AppLanguageState>(
        maxEntries + 1,
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, AppLanguageState>?,
        ): Boolean = size > maxEntries
    }

    @Synchronized
    fun record(
        packageName: String?,
        englishMode: Boolean,
        simplifiedMode: Boolean,
        enabled: Boolean,
        eligibleField: Boolean,
        styleProfile: Int = STYLE_BALANCED,
        extLangId: String? = null,
    ) {
        if (!enabled || !eligibleField || packageName.isNullOrBlank()) return
        val normalizedStyle = if (styleProfile in STYLE_BALANCED..STYLE_FORMAL) styleProfile else STYLE_BALANCED
        lru[packageName] = AppLanguageState(
            englishMode = englishMode,
            simplifiedMode = simplifiedMode,
            styleProfile = normalizedStyle,
            extLangId = extLangId?.takeIf { it.isNotBlank() },
        )
    }

    @Synchronized
    fun lookup(
        packageName: String?,
        enabled: Boolean,
        eligibleField: Boolean,
    ): AppLanguageState? {
        if (!enabled || !eligibleField || packageName.isNullOrBlank()) return null
        return lru[packageName]
    }

    @Synchronized
    fun clear() {
        lru.clear()
    }

    @Synchronized
    fun size(): Int = lru.size

    companion object {
        const val DEFAULT_MAX_ENTRIES = 64
        const val STYLE_BALANCED = 0
        const val STYLE_CHAT = 1
        const val STYLE_FORMAL = 2
    }
}

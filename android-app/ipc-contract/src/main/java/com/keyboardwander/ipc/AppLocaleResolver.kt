package com.keyboardwander.ipc

import android.content.Context
import java.util.Locale

/**
 * Pure Kotlin resolver for Keyboard-Wander's 19-language App UI & system-locale auto-detection.
 *
 * Zero network, zero external dependencies, 100% JVM unit-testable.
 * Matches `web-site/i18n.js` and `ExtLanguageCatalog.kt` canonically.
 */
object AppLocaleResolver {

    const val LANG_SYSTEM = "system"
    const val DEFAULT_ZH_TW = "zh-tw"
    const val DEFAULT_ZH_CN = "zh-cn"
    const val DEFAULT_EN = "en"

    enum class LocaleGroup { CORE, ASIA, EUROPE }

    data class UiLocaleMeta(
        val slug: String,
        val bcp47: String,
        val nativeName: String,
        val shortChip: String,
        val group: LocaleGroup,
        val defaultExtLangId: String? = null,
    )

    val SUPPORTED: List<UiLocaleMeta> = listOf(
        // Core (3)
        UiLocaleMeta("zh-tw", "zh-Hant", "繁體中文", "繁中", LocaleGroup.CORE, null),
        UiLocaleMeta("zh-cn", "zh-Hans", "简体中文", "简中", LocaleGroup.CORE, null),
        UiLocaleMeta("en", "en", "English", "EN", LocaleGroup.CORE, null),
        // Asia (10)
        UiLocaleMeta("ja", "ja", "日本語", "日本語", LocaleGroup.ASIA, "ja_romaji"),
        UiLocaleMeta("ko", "ko", "한국어", "한국어", LocaleGroup.ASIA, "ko_2set"),
        UiLocaleMeta("vi", "vi", "Tiếng Việt", "VI", LocaleGroup.ASIA, "vi_telex"),
        UiLocaleMeta("th", "th", "ไทย", "ไทย", LocaleGroup.ASIA, "th_kedmanee"),
        UiLocaleMeta("id", "id", "Bahasa Indonesia", "ID", LocaleGroup.ASIA, "id_ms"),
        UiLocaleMeta("ms", "ms", "Bahasa Melayu", "MS", LocaleGroup.ASIA, "id_ms"),
        UiLocaleMeta("fil", "fil", "Filipino", "FIL", LocaleGroup.ASIA, "tl_ph"),
        UiLocaleMeta("my", "my", "မြန်မာ", "မြန်မာ", LocaleGroup.ASIA, "my_mm"),
        UiLocaleMeta("km", "km", "ខ្មែរ", "ខ្មែរ", LocaleGroup.ASIA, "km_kh"),
        UiLocaleMeta("lo", "lo", "ລາວ", "ລາວ", LocaleGroup.ASIA, "lo_la"),
        // Europe (6)
        UiLocaleMeta("es", "es", "Español", "ES", LocaleGroup.EUROPE, "es_es"),
        UiLocaleMeta("fr", "fr", "Français", "FR", LocaleGroup.EUROPE, "fr_fr"),
        UiLocaleMeta("de", "de", "Deutsch", "DE", LocaleGroup.EUROPE, "de_de"),
        UiLocaleMeta("pt", "pt", "Português", "PT", LocaleGroup.EUROPE, "pt_br"),
        UiLocaleMeta("it", "it", "Italiano", "IT", LocaleGroup.EUROPE, "it_it"),
        UiLocaleMeta("ru", "ru", "Русский", "RU", LocaleGroup.EUROPE, "ru_ru"),
    )

    val SUPPORTED_SLUGS: List<String> = SUPPORTED.map { it.slug }

    /** Slugs shipped as JSON packs in `assets/i18n/app_<slug>.json` (zh-tw uses inline Kotlin defaults). */
    val BUNDLED_ASSET_SLUGS: List<String> = SUPPORTED_SLUGS.filter { it != DEFAULT_ZH_TW }

    private val bySlug: Map<String, UiLocaleMeta> = SUPPORTED.associateBy { it.slug }

    private val TRAD_ZH_REGIONS: Set<String> = setOf("TW", "HK", "MO")
    private val SIMP_ZH_REGIONS: Set<String> = setOf("CN", "SG")

    fun metaOf(slug: String?): UiLocaleMeta =
        bySlug[slug?.lowercase(Locale.ROOT)] ?: bySlug.getValue(DEFAULT_ZH_TW)

    fun isValidSlug(slug: String?): Boolean =
        slug != null && bySlug.containsKey(slug.trim().lowercase(Locale.ROOT))

    fun sanitizePrefLang(raw: String?): String {
        val clean = raw?.trim()?.lowercase(Locale.ROOT)?.replace('_', '-') ?: return LANG_SYSTEM
        if (clean.isEmpty() || clean == LANG_SYSTEM) return LANG_SYSTEM
        return if (bySlug.containsKey(clean)) clean else LANG_SYSTEM
    }

    /** Matches a single [Locale] to a supported UI slug, or `null` if unsupported. */
    fun matchSingleLocale(locale: Locale?): String? {
        if (locale == null) return null
        val lang = locale.language.orEmpty().lowercase(Locale.ROOT)
        if (lang.isEmpty()) return null
        if (lang == "zh") {
            val script = locale.script.orEmpty()
            val country = locale.country.orEmpty().uppercase(Locale.ROOT)
            return when {
                script.equals("Hant", ignoreCase = true) || country in TRAD_ZH_REGIONS -> DEFAULT_ZH_TW
                script.equals("Hans", ignoreCase = true) || country in SIMP_ZH_REGIONS -> DEFAULT_ZH_CN
                else -> DEFAULT_ZH_CN
            }
        }
        return when (lang) {
            "en" -> "en"
            "ja" -> "ja"
            "ko" -> "ko"
            "vi" -> "vi"
            "th" -> "th"
            "id", "in" -> "id" // Android legacy ISO code "in" maps to Indonesian
            "ms" -> "ms"
            "fil", "tl" -> "fil"
            "my" -> "my"
            "km" -> "km"
            "lo" -> "lo"
            "es" -> "es"
            "fr" -> "fr"
            "de" -> "de"
            "pt" -> "pt"
            "it" -> "it"
            "ru" -> "ru"
            else -> null
        }
    }

    /**
     * Resolves the effective UI locale slug:
     *  - Explicit valid [prefLang] wins immediately.
     *  - `"system"` walks [systemLocales] in priority order.
     *  - Non-empty unmatched non-Chinese system locales fall back to `"en"` (never trap non-Chinese users in Chinese).
     *  - Empty [systemLocales] falls back to `"zh-tw"`.
     */
    fun resolveEffectiveSlug(prefLang: String, systemLocales: List<Locale>): String {
        val sanitized = sanitizePrefLang(prefLang)
        if (sanitized != LANG_SYSTEM) return sanitized
        if (systemLocales.isEmpty()) return DEFAULT_ZH_TW
        var sawNonEmpty = false
        for (loc in systemLocales) {
            if (loc.language.isNullOrBlank()) continue
            sawNonEmpty = true
            val matched = matchSingleLocale(loc)
            if (matched != null) return matched
        }
        return if (sawNonEmpty) DEFAULT_EN else DEFAULT_ZH_TW
    }

    /**
     * Returns the suggested external keyboard layout ID for the user's primary matched system locale,
     * or `null` for `zh-tw`, `zh-cn`, `en`, or unsupported locales.
     */
    fun matchingExtLangIdForSystem(systemLocales: List<Locale>): String? {
        for (loc in systemLocales) {
            val matchedSlug = matchSingleLocale(loc) ?: continue
            return bySlug[matchedSlug]?.defaultExtLangId
        }
        return null
    }

    fun detectSystemLocales(context: Context): List<Locale> {
        val list = ArrayList<Locale>(4)
        runCatching {
            val cfgLocales = context.resources.configuration.locales
            for (i in 0 until cfgLocales.size()) {
                cfgLocales.get(i)?.let { list.add(it) }
            }
        }
        if (list.isEmpty()) {
            Locale.getDefault()?.let { list.add(it) }
        }
        return list
    }
}

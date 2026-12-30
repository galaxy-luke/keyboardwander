package com.keyboardwander.ipc

import android.content.Context
import org.json.JSONObject
import java.util.Locale

/**
 * Lightweight, zero-network, Direct-Boot (BFU) safe runtime i18n resolver shared across
 * `:ipc-contract`, `:app-settings`, `:ime`, and `:offline_ai`.
 *
 * Reads bundled APK assets (`assets/i18n/app_<slug>.json`) only — zero CE storage access,
 * zero network calls, zero third-party deps, and zero RAM overhead on the default `zh-tw` path.
 */
object AppI18n {

    @Volatile
    var activeSlug: String = AppLocaleResolver.DEFAULT_ZH_TW
        private set

    @Volatile
    var activePrefLang: String = AppLocaleResolver.LANG_SYSTEM
        private set

    @Volatile
    private var activeMap: Map<String, String> = emptyMap()

    @Volatile
    private var fallbackEnMap: Map<String, String> = emptyMap()

    private val lock = Any()
    private val cache = HashMap<String, Map<String, String>>(4)
    private val placeholderRegex = Regex("\\{([a-zA-Z0-9_]+)\\}")

    fun init(context: Context, prefLang: String) {
        val sanitizedPref = AppLocaleResolver.sanitizePrefLang(prefLang)
        val effective = AppLocaleResolver.resolveEffectiveSlug(
            sanitizedPref,
            AppLocaleResolver.detectSystemLocales(context),
        )
        if (effective == activeSlug && sanitizedPref == activePrefLang) {
            return
        }
        synchronized(lock) {
            activePrefLang = sanitizedPref
            if (effective == AppLocaleResolver.DEFAULT_ZH_TW) {
                activeMap = emptyMap()
                activeSlug = AppLocaleResolver.DEFAULT_ZH_TW
                return
            }
            val appCtx = context.applicationContext ?: context
            if (fallbackEnMap.isEmpty()) {
                fallbackEnMap = loadAssetPackLocked(appCtx, AppLocaleResolver.DEFAULT_EN)
            }
            activeMap = if (effective == AppLocaleResolver.DEFAULT_EN) {
                fallbackEnMap
            } else {
                loadAssetPackLocked(appCtx, effective)
            }
            activeSlug = effective
        }
    }

    private fun loadAssetPackLocked(context: Context, slug: String): Map<String, String> {
        cache[slug]?.let { return it }
        val parsed = runCatching {
            val raw = context.assets.open("i18n/app_$slug.json").bufferedReader(Charsets.UTF_8).use {
                it.readText()
            }
            val obj = JSONObject(raw)
            val map = HashMap<String, String>(obj.length() + 16)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k, "")
                if (v.isNotEmpty()) {
                    map[k] = v
                }
            }
            map
        }.getOrElse { emptyMap() }
        if (parsed.isNotEmpty()) {
            cache[slug] = parsed
        }
        return parsed
    }

    fun t(key: String, zhTwFallback: String): String {
        val slug = activeSlug
        if (slug == AppLocaleResolver.DEFAULT_ZH_TW) return zhTwFallback
        return activeMap[key] ?: fallbackEnMap[key] ?: zhTwFallback
    }

    fun tf(key: String, zhTwFallback: String, vararg args: Pair<String, Any>): String {
        val template = t(key, zhTwFallback)
        if (args.isEmpty()) return template
        val lookup = HashMap<String, String>(args.size * 2)
        for ((k, v) in args) {
            lookup[k] = v.toString()
        }
        return placeholderRegex.replace(template) { m ->
            lookup[m.groupValues[1]] ?: m.value
        }
    }

    /** Translates a literal `zh-tw` label/subtitle directly by exact text key (used with `View.tag` anchors). */
    fun tr(zhTwText: String): String {
        if (zhTwText.isBlank()) return zhTwText
        if (activeSlug == AppLocaleResolver.DEFAULT_ZH_TW) return zhTwText
        return activeMap[zhTwText] ?: fallbackEnMap[zhTwText] ?: zhTwText
    }

    /** Formats a UI locale label suitable for display (`跟隨系統` or native name). */
    fun activeShortChip(): String = AppLocaleResolver.metaOf(activeSlug).shortChip

    /** Returns the resolved system default locale metadata (ignoring manual override). */
    fun detectedSystemMeta(context: Context): AppLocaleResolver.UiLocaleMeta {
        val slug = AppLocaleResolver.resolveEffectiveSlug(
            AppLocaleResolver.LANG_SYSTEM,
            AppLocaleResolver.detectSystemLocales(context),
        )
        return AppLocaleResolver.metaOf(slug)
    }

    /** Test-only hook: injects an in-memory translation table without Android Assets. */
    fun installForTest(
        slug: String,
        entries: Map<String, String>,
        enFallback: Map<String, String> = emptyMap(),
        prefLang: String = slug,
    ) {
        synchronized(lock) {
            activeSlug = AppLocaleResolver.metaOf(slug).slug.lowercase(Locale.ROOT)
            activePrefLang = AppLocaleResolver.sanitizePrefLang(prefLang)
            activeMap = entries
            fallbackEnMap = enFallback
        }
    }

    /** Test-only hook: restores default `zh-tw` state. */
    fun resetForTest() {
        synchronized(lock) {
            activeSlug = AppLocaleResolver.DEFAULT_ZH_TW
            activePrefLang = AppLocaleResolver.LANG_SYSTEM
            activeMap = emptyMap()
            fallbackEnMap = emptyMap()
            cache.clear()
        }
    }
}

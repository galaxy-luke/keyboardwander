package com.keyboardwander.ipc

import android.content.Context
import org.json.JSONException
import org.json.JSONObject
import java.io.FileNotFoundException
import java.util.Locale

/**
 * Lightweight, zero-network, Direct-Boot (BFU) safe runtime i18n resolver shared across
 * `:ipc-contract`, `:app-settings`, `:ime`, and `:offline_ai`.
 *
 * Reads bundled APK assets (`assets/i18n/app_<slug>.json`) only — zero CE storage access,
 * zero network calls, zero third-party deps, and zero RAM overhead on the default `zh-tw` path.
 * Uses a single immutable [State] snapshot so readers never observe torn slug/map state.
 */
object AppI18n {

    private data class State(
        val activeSlug: String = AppLocaleResolver.DEFAULT_ZH_TW,
        val requestedEffectiveSlug: String = AppLocaleResolver.DEFAULT_ZH_TW,
        val activePrefLang: String = AppLocaleResolver.LANG_SYSTEM,
        val activeMap: Map<String, String> = emptyMap(),
        val fallbackEnMap: Map<String, String> = emptyMap(),
        val loadFailed: Boolean = false,
    )

    @Volatile
    private var state: State = State()

    val activeSlug: String get() = state.activeSlug
    val requestedEffectiveSlug: String get() = state.requestedEffectiveSlug
    val activePrefLang: String get() = state.activePrefLang

    private val lock = Any()
    private val cache = HashMap<String, Map<String, String>>(4)
    private val failedSlugs = HashSet<String>(4)
    private val placeholderRegex = Regex("\\{([a-zA-Z0-9_]+)\\}")

    /** Pure in-memory readiness check safe to call on `:ime`'s main thread without disk I/O. */
    fun isReadyFor(context: Context, prefLang: String): Boolean {
        val sanitizedPref = AppLocaleResolver.sanitizePrefLang(prefLang)
        val effective = AppLocaleResolver.resolveEffectiveSlug(
            sanitizedPref,
            AppLocaleResolver.detectSystemLocales(context),
        )
        val cur = state
        return cur.requestedEffectiveSlug == effective && cur.activePrefLang == sanitizedPref
    }

    fun init(context: Context, prefLang: String) {
        val sanitizedPref = AppLocaleResolver.sanitizePrefLang(prefLang)
        val effective = AppLocaleResolver.resolveEffectiveSlug(
            sanitizedPref,
            AppLocaleResolver.detectSystemLocales(context),
        )
        val cur = state
        if (effective == cur.requestedEffectiveSlug && sanitizedPref == cur.activePrefLang) {
            return
        }
        synchronized(lock) {
            val lockedCur = state
            if (effective == lockedCur.requestedEffectiveSlug && sanitizedPref == lockedCur.activePrefLang) {
                return
            }
            if (effective == AppLocaleResolver.DEFAULT_ZH_TW) {
                state = State(
                    activeSlug = AppLocaleResolver.DEFAULT_ZH_TW,
                    requestedEffectiveSlug = AppLocaleResolver.DEFAULT_ZH_TW,
                    activePrefLang = sanitizedPref,
                    activeMap = emptyMap(),
                    fallbackEnMap = lockedCur.fallbackEnMap,
                    loadFailed = false,
                )
                return
            }
            val appCtx = context.applicationContext ?: context
            // Clear any prior failure mark when user explicitly switches to this language.
            if (sanitizedPref != AppLocaleResolver.LANG_SYSTEM) {
                failedSlugs.remove(effective)
            }
            val targetMap = if (effective == AppLocaleResolver.DEFAULT_EN) {
                lockedCur.fallbackEnMap.ifEmpty { loadAssetPackLocked(appCtx, AppLocaleResolver.DEFAULT_EN) }
            } else {
                loadAssetPackLocked(appCtx, effective)
            }
            val failed = targetMap.isEmpty()
            // Lazy English fallback: avoid eagerly parsing 1,983 extra EN keys in every process when
            // the target pack loaded cleanly (verify_app_i18n.py guarantees 100% key coverage).
            val enMap = if (effective == AppLocaleResolver.DEFAULT_EN) {
                targetMap
            } else if (failed) {
                lockedCur.fallbackEnMap.ifEmpty { loadAssetPackLocked(appCtx, AppLocaleResolver.DEFAULT_EN) }
            } else {
                lockedCur.fallbackEnMap
            }
            state = State(
                activeSlug = if (failed && enMap.isNotEmpty()) AppLocaleResolver.DEFAULT_EN else if (failed) AppLocaleResolver.DEFAULT_ZH_TW else effective,
                requestedEffectiveSlug = effective,
                activePrefLang = sanitizedPref,
                activeMap = if (failed) enMap else targetMap,
                fallbackEnMap = enMap,
                loadFailed = failed,
            )
        }
    }

    /** Releases non-active cached locale packs (retaining active and `en` fallback) under memory pressure. */
    fun trimCacheExceptActive() {
        synchronized(lock) {
            val keep = state.activeSlug
            val it = cache.keys.iterator()
            while (it.hasNext()) {
                val slug = it.next()
                if (slug != keep && slug != AppLocaleResolver.DEFAULT_EN) {
                    it.remove()
                }
            }
        }
    }

    private fun loadAssetPackLocked(context: Context, slug: String): Map<String, String> {
        cache[slug]?.let { return it }
        if (slug in failedSlugs) return emptyMap()
        var deterministicError = false
        val parsed = try {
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
        } catch (_: FileNotFoundException) {
            deterministicError = true
            emptyMap()
        } catch (_: JSONException) {
            deterministicError = true
            emptyMap()
        } catch (_: Throwable) {
            // Do not permanently poison failedSlugs on transient errors (e.g. OOM / I/O hiccup).
            emptyMap()
        }
        if (parsed.isNotEmpty()) {
            cache[slug] = parsed
        } else if (deterministicError) {
            failedSlugs.add(slug)
        }
        return parsed
    }

    fun t(key: String, zhTwFallback: String): String {
        val snap = state
        if (snap.activeSlug == AppLocaleResolver.DEFAULT_ZH_TW) return zhTwFallback
        return snap.activeMap[key] ?: snap.fallbackEnMap[key] ?: zhTwFallback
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

    /** Formats a UI locale label suitable for display (`跟隨系統` or native name). */
    fun activeShortChip(): String = AppLocaleResolver.metaOf(state.activeSlug).shortChip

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
        loadFailed: Boolean = false,
        requestedEffectiveSlug: String = slug,
    ) {
        synchronized(lock) {
            val normalizedSlug = AppLocaleResolver.metaOf(slug).slug.lowercase(Locale.ROOT)
            val normalizedReq = AppLocaleResolver.metaOf(requestedEffectiveSlug).slug.lowercase(Locale.ROOT)
            state = State(
                activeSlug = normalizedSlug,
                requestedEffectiveSlug = normalizedReq,
                activePrefLang = AppLocaleResolver.sanitizePrefLang(prefLang),
                activeMap = entries,
                fallbackEnMap = enFallback,
                loadFailed = loadFailed,
            )
            if (entries.isNotEmpty()) {
                cache[normalizedSlug] = entries
                failedSlugs.remove(normalizedSlug)
            }
        }
    }

    /** Test-only hook: inspects cached slug count (for trim-memory verification). */
    internal fun cachedSlugsForTest(): Set<String> = synchronized(lock) { cache.keys.toSet() }

    /** Test-only hook: restores default `zh-tw` state. */
    fun resetForTest() {
        synchronized(lock) {
            state = State()
            cache.clear()
            failedSlugs.clear()
        }
    }
}

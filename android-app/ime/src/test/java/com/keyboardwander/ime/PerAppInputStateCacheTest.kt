package com.keyboardwander.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PerAppInputStateCacheTest {

    @Test
    fun remembersEnglishAndTraditionalChinesePerAppIndependently() {
        val cache = PerAppInputStateCache()

        // App A switched to English
        cache.record(
            packageName = "com.example.browser",
            englishMode = true,
            simplifiedMode = false,
            enabled = true,
            eligibleField = true,
        )
        // App B explicitly uses Traditional Chinese
        cache.record(
            packageName = "com.example.chat",
            englishMode = false,
            simplifiedMode = false,
            enabled = true,
            eligibleField = true,
        )
        // App C uses Simplified Chinese
        cache.record(
            packageName = "com.example.notes",
            englishMode = false,
            simplifiedMode = true,
            enabled = true,
            eligibleField = true,
        )

        assertEquals(
            PerAppInputStateCache.AppLanguageState(englishMode = true, simplifiedMode = false),
            cache.lookup("com.example.browser", enabled = true, eligibleField = true),
        )
        assertEquals(
            PerAppInputStateCache.AppLanguageState(englishMode = false, simplifiedMode = false),
            cache.lookup("com.example.chat", enabled = true, eligibleField = true),
        )
        assertEquals(
            PerAppInputStateCache.AppLanguageState(englishMode = false, simplifiedMode = true),
            cache.lookup("com.example.notes", enabled = true, eligibleField = true),
        )
        // Unseen App D returns null -> caller defaults to Traditional Chinese
        assertNull(cache.lookup("com.example.unseen", enabled = true, eligibleField = true))
    }

    @Test
    fun ineligibleFieldsNeverRecordOrPolluteExistingAppState() {
        val cache = PerAppInputStateCache()

        cache.record(
            packageName = "com.example.browser",
            englishMode = false,
            simplifiedMode = false,
            enabled = true,
            eligibleField = true,
        )
        // Password / URI / Email / Incognito / Armor field in the same app must NOT overwrite saved state
        cache.record(
            packageName = "com.example.browser",
            englishMode = true,
            simplifiedMode = true,
            enabled = true,
            eligibleField = false,
        )

        assertNull(cache.lookup("com.example.browser", enabled = true, eligibleField = false))
        assertEquals(
            PerAppInputStateCache.AppLanguageState(englishMode = false, simplifiedMode = false),
            cache.lookup("com.example.browser", enabled = true, eligibleField = true),
        )
    }

    @Test
    fun disabledPreferenceBypassesCacheAndClearPurgesAllEntries() {
        val cache = PerAppInputStateCache()
        cache.record("com.example.a", englishMode = true, simplifiedMode = false, enabled = false, eligibleField = true)
        assertEquals(0, cache.size())

        cache.record("com.example.a", englishMode = true, simplifiedMode = false, enabled = true, eligibleField = true)
        assertNull(cache.lookup("com.example.a", enabled = false, eligibleField = true))
        assertEquals(1, cache.size())

        cache.clear()
        assertEquals(0, cache.size())
        assertNull(cache.lookup("com.example.a", enabled = true, eligibleField = true))
    }

    @Test
    fun lruEvictsLeastRecentlyUsedAppBeyondCapacity() {
        val cache = PerAppInputStateCache(maxEntries = 2)
        cache.record("pkg.a", englishMode = true, simplifiedMode = false, enabled = true, eligibleField = true)
        cache.record("pkg.b", englishMode = false, simplifiedMode = true, enabled = true, eligibleField = true)

        // Touch pkg.a so pkg.b becomes least recently used
        assertEquals(
            PerAppInputStateCache.AppLanguageState(englishMode = true, simplifiedMode = false),
            cache.lookup("pkg.a", enabled = true, eligibleField = true),
        )

        cache.record("pkg.c", englishMode = true, simplifiedMode = true, enabled = true, eligibleField = true)
        assertEquals(2, cache.size())
        assertNull(cache.lookup("pkg.b", enabled = true, eligibleField = true))
        assertEquals(
            PerAppInputStateCache.AppLanguageState(englishMode = true, simplifiedMode = false),
            cache.lookup("pkg.a", enabled = true, eligibleField = true),
        )
        assertEquals(
            PerAppInputStateCache.AppLanguageState(englishMode = true, simplifiedMode = true),
            cache.lookup("pkg.c", enabled = true, eligibleField = true),
        )
    }

    @Test
    fun blankOrNullPackageNameIsIgnored() {
        val cache = PerAppInputStateCache()
        cache.record(null, englishMode = true, simplifiedMode = false, enabled = true, eligibleField = true)
        cache.record("   ", englishMode = true, simplifiedMode = false, enabled = true, eligibleField = true)
        assertEquals(0, cache.size())
        assertNull(cache.lookup(null, enabled = true, eligibleField = true))
        assertNull(cache.lookup("", enabled = true, eligibleField = true))
    }

    @Test
    fun remembersStyleProfileAndClampsInvalidValues() {
        val cache = PerAppInputStateCache()
        cache.record(
            packageName = "com.example.mail",
            englishMode = false,
            simplifiedMode = false,
            enabled = true,
            eligibleField = true,
            styleProfile = PerAppInputStateCache.STYLE_FORMAL,
        )
        cache.record(
            packageName = "com.example.chat",
            englishMode = false,
            simplifiedMode = false,
            enabled = true,
            eligibleField = true,
            styleProfile = PerAppInputStateCache.STYLE_CHAT,
        )
        cache.record(
            packageName = "com.example.weird",
            englishMode = false,
            simplifiedMode = false,
            enabled = true,
            eligibleField = true,
            styleProfile = 99,
        )
        assertEquals(
            PerAppInputStateCache.STYLE_FORMAL,
            cache.lookup("com.example.mail", enabled = true, eligibleField = true)?.styleProfile,
        )
        assertEquals(
            PerAppInputStateCache.STYLE_CHAT,
            cache.lookup("com.example.chat", enabled = true, eligibleField = true)?.styleProfile,
        )
        assertEquals(
            PerAppInputStateCache.STYLE_BALANCED,
            cache.lookup("com.example.weird", enabled = true, eligibleField = true)?.styleProfile,
        )
    }
}

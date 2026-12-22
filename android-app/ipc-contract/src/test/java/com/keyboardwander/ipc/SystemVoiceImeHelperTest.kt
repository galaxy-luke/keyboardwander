package com.keyboardwander.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemVoiceImeHelperTest {

    @Test
    fun rankPackagePrefersGoogleQuickSearchThenTtsThenOtherGoogleThenSystem() {
        val qsb = SystemVoiceImeHelper.rankPackage("com.google.android.googlequicksearchbox")
        val tts = SystemVoiceImeHelper.rankPackage("com.google.android.tts")
        val vs = SystemVoiceImeHelper.rankPackage("com.google.android.voicesearch")
        val gAs = SystemVoiceImeHelper.rankPackage("com.google.android.as")
        val gOther = SystemVoiceImeHelper.rankPackage("com.google.android.something")
        val sys = SystemVoiceImeHelper.rankPackage("com.vendor.speech")

        assertTrue(qsb < tts)
        assertTrue(tts < vs)
        assertTrue(vs < gAs)
        assertTrue(gAs < gOther)
        assertTrue(gOther < sys)

        assertTrue(SystemVoiceImeHelper.isGooglePackage("com.google.android.tts"))
        assertTrue(SystemVoiceImeHelper.isGooglePackage("com.google.android.custom"))
        assertFalse(SystemVoiceImeHelper.isGooglePackage("com.vendor.speech"))
    }

    @Test
    fun planFallbackOrderAlwaysAppendsDefaultNullRecognizer() {
        assertEquals(listOf<String?>(null), SystemVoiceImeHelper.planFallbackOrder(emptyList<String>()))
        assertEquals(
            listOf("qsb", "tts", null),
            SystemVoiceImeHelper.planFallbackOrder(listOf("qsb", "tts")),
        )
        assertNull(SystemVoiceImeHelper.planFallbackOrder(listOf("qsb")).last())
    }

    @Test
    fun classifyProviderTagByPackageEmitsOnlyZeroPiiTags() {
        assertEquals("default", SystemVoiceImeHelper.classifyProviderTagByPackage(null))
        assertEquals("default", SystemVoiceImeHelper.classifyProviderTagByPackage(""))
        assertEquals("google_qsb", SystemVoiceImeHelper.classifyProviderTagByPackage("com.google.android.googlequicksearchbox"))
        assertEquals("google_tts", SystemVoiceImeHelper.classifyProviderTagByPackage("com.google.android.tts"))
        assertEquals("google_vs", SystemVoiceImeHelper.classifyProviderTagByPackage("com.google.android.voicesearch"))
        assertEquals("google_as", SystemVoiceImeHelper.classifyProviderTagByPackage("com.google.android.as"))
        assertEquals("google_other", SystemVoiceImeHelper.classifyProviderTagByPackage("com.google.android.foo"))
        assertEquals("system_other", SystemVoiceImeHelper.classifyProviderTagByPackage("com.xiaomi.secretpkg"))
    }
}

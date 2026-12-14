package com.fongkey.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FongKeyIpcUnitTest {

    @Test
    fun prefsLoadClampsOutOfRangeValuesAndMigratesSchemaV1() {
        val tmp = File.createTempFile("fk_prefs_test", ".properties")
        try {
            tmp.writeText(
                """
                schemaVersion=1
                heightPercent=999
                fontScalePercent=10
                candidateFontSp=80
                showToolbarVoiceIcon=true
                handwritingAutoCommitMs=50
                voiceSilenceTimeoutSec=99
                """.trimIndent()
            )
            val p = FongKeyPrefs.loadFromFile(tmp)
            assertEquals(130, p.heightPercent)
            assertEquals(80, p.fontScalePercent)
            assertEquals(32, p.candidateFontSp)
            // Schema v1 -> v2 de-duplicates toolbar mic icon
            assertFalse(p.showToolbarVoiceIcon)
            assertEquals(400, p.handwritingAutoCommitMs)
            assertEquals(15, p.voiceSilenceTimeoutSec)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun emailHistoryValidationAndExtraction() {
        assertTrue(EmailHistoryStore.isValidEntry("luke@gmail.com"))
        assertTrue(EmailHistoryStore.isValidEntry("company.com.tw"))
        assertFalse(EmailHistoryStore.isValidEntry("not_an_email"))
        assertFalse(EmailHistoryStore.isValidEntry("user@localhost"))

        assertEquals(
            "luke.chen@example.com.tw",
            EmailHistoryStore.extractTrailingEmail("請寄到 luke.chen@example.com.tw，"),
        )
        assertNull(EmailHistoryStore.extractTrailingEmail("hello world"))

        val parsed = EmailHistoryStore.parseValidLines("A@gmail.com\na@gmail.com\ninvalid\nB@yahoo.com.tw\n")
        assertEquals(listOf("A@gmail.com", "B@yahoo.com.tw"), parsed)
    }

    @Test
    fun themeCatalogHas22UniqueThemesAndPassesWcagContrast() {
        assertEquals(22, ThemeCatalog.all.size)
        assertEquals(22, ThemeCatalog.all.map { it.id }.toSet().size)

        // System auto resolution
        assertEquals("breeze_mint", ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, isSystemDark = false).id)
        assertEquals("deep_mint", ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, isSystemDark = true).id)
        assertEquals("vapor_neon", ThemeCatalog.resolve("vapor_neon", isSystemDark = false).id)
        assertEquals("breeze_mint", ThemeCatalog.resolve("unknown_theme", isSystemDark = false).id)

        // Mathematical WCAG 2.1 contrast audit (>= 4.5:1) across every theme
        for (t in ThemeCatalog.all) {
            val keyContrast = contrastRatio(t.keyMainText, t.keyBg)
            val accentContrast = contrastRatio(t.accentText, t.accentBg)
            val appBgContrast = contrastRatio(t.appTextPrimary, t.appBg)
            val appSurfaceContrast = contrastRatio(t.appTextPrimary, t.appSurface)
            val candContrast = contrastRatio(t.candPrimaryText, t.candPrimaryBg)
            val warnContrast = contrastRatio(t.warnText, t.warnBg)
            assertTrue("${t.id} keyMainText/keyBg=$keyContrast < 4.5", keyContrast >= 4.5)
            assertTrue("${t.id} accentText/accentBg=$accentContrast < 4.5", accentContrast >= 4.5)
            assertTrue("${t.id} appTextPrimary/appBg=$appBgContrast < 4.5", appBgContrast >= 4.5)
            assertTrue("${t.id} appTextPrimary/appSurface=$appSurfaceContrast < 4.5", appSurfaceContrast >= 4.5)
            assertTrue("${t.id} candPrimaryText/candPrimaryBg=$candContrast < 4.5", candContrast >= 4.5)
            assertTrue("${t.id} warnText/warnBg=$warnContrast < 4.5", warnContrast >= 4.5)
        }
    }

    @Test
    fun themeIdPersistsAndSanitizesUnknownIds() {
        val tmp = File.createTempFile("fk_theme_test", ".properties")
        try {
            val props = FongKeyPrefs.toProperties(FongKeyPrefs(themeId = "aurora_dream"))
            tmp.outputStream().use { props.store(it, null) }
            assertEquals("aurora_dream", FongKeyPrefs.loadFromFile(tmp).themeId)

            tmp.writeText("schemaVersion=2\nthemeId=does_not_exist\n")
            assertEquals(ThemeCatalog.SYSTEM_AUTO_ID, FongKeyPrefs.loadFromFile(tmp).themeId)
        } finally {
            tmp.delete()
        }
    }

    private fun contrastRatio(fg: Int, bg: Int): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun relativeLuminance(argb: Int): Double {
        fun channel(v: Int): Double {
            val s = v / 255.0
            return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
        }
        val r = channel((argb ushr 16) and 0xFF)
        val g = channel((argb ushr 8) and 0xFF)
        val b = channel(argb and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }
}

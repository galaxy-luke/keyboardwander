package com.keyboardwander.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class KeyboardWanderIpcUnitTest {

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
            val p = KeyboardWanderPrefs.loadFromFile(tmp)
            assertEquals(140, p.heightPercent)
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
    fun voiceEngineMode_defaultsToOfflineWhisper_andSupportsOptInGoogleSystemMode() {
        val defaultProps = java.util.Properties()
        val defaultPrefs = KeyboardWanderPrefs.fromProperties(defaultProps)
        assertEquals(KeyboardWanderPrefs.VOICE_WHISPER, defaultPrefs.voiceEngineMode)

        val googleProps = KeyboardWanderPrefs.toProperties(KeyboardWanderPrefs(voiceEngineMode = KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM))
        val loadedGoogle = KeyboardWanderPrefs.fromProperties(googleProps)
        assertEquals(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM, loadedGoogle.voiceEngineMode)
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
            val props = KeyboardWanderPrefs.toProperties(KeyboardWanderPrefs(themeId = "aurora_dream"))
            tmp.outputStream().use { props.store(it, null) }
            assertEquals("aurora_dream", KeyboardWanderPrefs.loadFromFile(tmp).themeId)

            tmp.writeText("schemaVersion=2\nthemeId=does_not_exist\n")
            assertEquals(ThemeCatalog.SYSTEM_AUTO_ID, KeyboardWanderPrefs.loadFromFile(tmp).themeId)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun pinnedClipboardSerializationRoundTripAndDeduplication() {
        val items = listOf(
            "台北市信義區市府路 1 號\n收件人：Luke",
            "統一編號：12345678",
            "path\\to\\file\\nliteral",
            "統一編號：12345678",
        )
        val encoded = PinnedClipboardStore.serializeList(items)
        val decoded = PinnedClipboardStore.parseList(encoded)
        assertEquals(3, decoded.size)
        assertEquals("台北市信義區市府路 1 號\n收件人：Luke", decoded[0])
        assertEquals("統一編號：12345678", decoded[1])
        assertEquals("path\\to\\file\\nliteral", decoded[2])
    }

    @Test
    fun translateCatalogAndPrefsSchemaV3Defaults() {
        assertTrue(TranslateLanguageCatalog.SUPPORTED.size >= 10)
        assertTrue(TranslateLanguageCatalog.isValidCode("zh"))
        assertTrue(TranslateLanguageCatalog.isValidCode("en"))
        assertTrue(TranslateLanguageCatalog.isValidCode("ja"))
        assertFalse(TranslateLanguageCatalog.isValidCode("xx"))

        val tmp = File.createTempFile("fk_tx_prefs_test", ".properties")
        try {
            val props = KeyboardWanderPrefs.toProperties(
                KeyboardWanderPrefs(
                    clipboardHistoryEnabled = false,
                    showToolbarTranslateIcon = false,
                    translateSourceLang = "ja",
                    translateTargetLang = "zh",
                )
            )
            tmp.outputStream().use { props.store(it, null) }
            val loaded = KeyboardWanderPrefs.loadFromFile(tmp)
            assertFalse(loaded.clipboardHistoryEnabled)
            assertFalse(loaded.showToolbarTranslateIcon)
            assertEquals("ja", loaded.translateSourceLang)
            assertEquals("zh", loaded.translateTargetLang)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun quickFlickCatalogAndSchemaV5PrefsRoundTrip() {
        assertTrue(QuickFlickCatalog.ALL.size >= 10)
        assertTrue(QuickFlickCatalog.isValidAction(QuickFlickCatalog.ACTION_INCOGNITO))
        assertTrue(QuickFlickCatalog.isValidAction(QuickFlickCatalog.ACTION_RESIZE))
        assertTrue(QuickFlickCatalog.isValidAction(QuickFlickCatalog.ACTION_ZH_LAYOUT))
        assertFalse(QuickFlickCatalog.isValidAction("nonexistent_action"))

        val custom = KeyboardWanderPrefs(
            keyCornerRadiusDp = 11,
            resizeEditorMode = 1,
            zhInputMode = KeyboardWanderPrefs.ZH_MODE_ZHUYIN_ETEN26,
            doublePinyinScheme = KeyboardWanderPrefs.DOUBLE_PINYIN_MSPY,
            fuzzyPinyinMask = 0x055,
            hapticDurationMs = 22,
            keySoundEnabled = true,
            keySoundVolume = 75,
            glideTypingEnabled = true,
            glideTrailEnabled = false,
            glideSensitivity = 2,
            financialAutoArmorEnabled = false,
            voiceEngineMode = KeyboardWanderPrefs.VOICE_HYBRID,
            toolbarAutoCollapse = false,
            showCandidateBar = false,
            candidateAutoCollapse = false,
            zhNextWordPredictions = false,
            zhuyinShorthandEnabled = false,
            englishSuggestionsEnabled = false,
            englishAutoCorrect = true,
            flickLeft = QuickFlickCatalog.ACTION_INCOGNITO,
            flickUpLeft = QuickFlickCatalog.ACTION_ZH_LAYOUT,
            flickUp = QuickFlickCatalog.ACTION_VOICE,
            flickUpRight = QuickFlickCatalog.ACTION_RESIZE,
            flickRight = QuickFlickCatalog.ACTION_EMOJI,
            flickDownRight = QuickFlickCatalog.ACTION_CLIPBOARD,
            flickDown = QuickFlickCatalog.ACTION_INCOGNITO,
            flickDownLeft = QuickFlickCatalog.ACTION_SETTINGS,
        )
        val tmp = File.createTempFile("fk_prefs_v9_", ".properties")
        try {
            val props = KeyboardWanderPrefs.toProperties(custom)
            assertEquals("9", props.getProperty("schemaVersion"))
            tmp.outputStream().use { props.store(it, "test v9") }
            val loaded = KeyboardWanderPrefs.loadFromFile(tmp)
            assertEquals(11, loaded.keyCornerRadiusDp)
            assertEquals(1, loaded.resizeEditorMode)
            assertEquals(KeyboardWanderPrefs.ZH_MODE_ZHUYIN_ETEN26, loaded.zhInputMode)
            assertEquals(KeyboardWanderPrefs.DOUBLE_PINYIN_MSPY, loaded.doublePinyinScheme)
            assertEquals(0x055, loaded.fuzzyPinyinMask)
            assertEquals(22, loaded.hapticDurationMs)
            assertEquals(true, loaded.keySoundEnabled)
            assertEquals(75, loaded.keySoundVolume)
            assertEquals(true, loaded.glideTypingEnabled)
            assertEquals(false, loaded.glideTrailEnabled)
            assertEquals(2, loaded.glideSensitivity)
            assertEquals(false, loaded.financialAutoArmorEnabled)
            assertEquals(KeyboardWanderPrefs.VOICE_HYBRID, loaded.voiceEngineMode)
            assertEquals(false, loaded.toolbarAutoCollapse)
            assertEquals(false, loaded.showCandidateBar)
            assertEquals(false, loaded.candidateAutoCollapse)
            assertEquals(false, loaded.zhNextWordPredictions)
            assertEquals(false, loaded.zhuyinShorthandEnabled)
            assertEquals(false, loaded.englishSuggestionsEnabled)
            assertEquals(true, loaded.englishAutoCorrect)
            assertEquals(QuickFlickCatalog.ACTION_INCOGNITO, loaded.flickLeft)
            assertEquals(QuickFlickCatalog.ACTION_ZH_LAYOUT, loaded.flickUpLeft)
            assertEquals(QuickFlickCatalog.ACTION_RESIZE, loaded.flickUpRight)
            assertEquals(QuickFlickCatalog.ACTION_EMOJI, loaded.flickRight)
            assertEquals(QuickFlickCatalog.ACTION_CLIPBOARD, loaded.flickDownRight)
            assertEquals(QuickFlickCatalog.ACTION_INCOGNITO, loaded.flickDown)
            assertEquals(QuickFlickCatalog.ACTION_SETTINGS, loaded.flickDownLeft)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun backupCodecRoundTripAndValidation() {
        val snap = KeyboardWanderBackupCodec.BackupSnapshot(
            schemaVersion = KeyboardWanderBackupCodec.SCHEMA_VERSION,
            exportedAtMs = 1_735_000_000_000L,
            prefsProperties = "schemaVersion=5\nheightPercent=115\n",
            boosts = listOf(
                EncryptedUserDb.BoostEntry("zh", "su3cl3", "你好", 7),
                EncryptedUserDb.BoostEntry("py", "nihao", "你好", 4),
            ),
            shortcuts = listOf(
                EncryptedUserDb.ShortcutEntry(EncryptedUserDb.GROUP_ALL, "addr", "台北市信義區市府路1號"),
                EncryptedUserDb.ShortcutEntry(EncryptedUserDb.GROUP_EN, "brb", "be right back"),
            ),
            pinnedClips = listOf("重要片語 A", "Line1\nLine2"),
            emailHistory = listOf("luke@example.com"),
        )
        val encoded = KeyboardWanderBackupCodec.encodeToUtf8(snap)
        val decoded = KeyboardWanderBackupCodec.decodeFromUtf8(encoded)
        assertNotNull(decoded)
        assertEquals(snap.exportedAtMs, decoded!!.exportedAtMs)
        assertEquals(2, decoded.boosts.size)
        assertEquals("你好", decoded.boosts[0].phrase)
        assertEquals(7, decoded.boosts[0].count)
        assertEquals(2, decoded.shortcuts.size)
        assertEquals("addr", decoded.shortcuts[0].trigger)
        assertEquals("台北市信義區市府路1號", decoded.shortcuts[0].expansion)
        assertEquals(2, decoded.pinnedClips.size)
        assertEquals(listOf("luke@example.com"), decoded.emailHistory)

        // Reject corrupt or unsupported schema version
        assertNull(KeyboardWanderBackupCodec.decodeFromUtf8("{not-json".toByteArray()))
        assertNull(KeyboardWanderBackupCodec.decodeFromUtf8("""{"schemaVersion":999}""".toByteArray()))
    }

    @Test
    fun prefsLoadCacheInvalidatesOnFileUpdateAndDeletion() {
        val tmp = File.createTempFile("fk_prefs_cache_", ".properties")
        try {
            tmp.writeText("schemaVersion=9\nheightPercent=105\n")
            val first = KeyboardWanderPrefs.loadFromFile(tmp)
            assertEquals(105, first.heightPercent)

            // Same mtime & size -> cache hit returns equivalent value
            val cached = KeyboardWanderPrefs.loadFromFile(tmp)
            assertEquals(105, cached.heightPercent)

            // Update content & advance mtime -> cache invalidates and reloads
            val prevMtime = tmp.lastModified()
            tmp.writeText("schemaVersion=9\nheightPercent=122\nfontScalePercent=115\n")
            tmp.setLastModified(prevMtime + 2000L)
            val updated = KeyboardWanderPrefs.loadFromFile(tmp)
            assertEquals(122, updated.heightPercent)
            assertEquals(115, updated.fontScalePercent)

            // Delete file -> falls back to defaults without returning stale cached values
            assertTrue(tmp.delete())
            val afterDelete = KeyboardWanderPrefs.loadFromFile(tmp)
            assertEquals(KeyboardWanderPrefs().heightPercent, afterDelete.heightPercent)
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

package com.keyboardwander.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import java.time.Instant
import java.util.Properties
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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
            // Schema v1 -> v10 enables toolbar voice icon by default
            assertTrue(p.showToolbarVoiceIcon)
            assertEquals(400, p.handwritingAutoCommitMs)
            assertEquals(15, p.voiceSilenceTimeoutSec)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun voiceEngineMode_defaultsToZipformerCtc_migratesLegacyModes_andSupportsOptInGoogleSystemMode() {
        val defaultPrefs = KeyboardWanderPrefs.fromProperties(Properties())
        assertEquals(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC, defaultPrefs.voiceEngineMode)

        // Schema v17 -> v18 migrates removed modes (2=Whisper-small, 5=Streaming-zh-14M) to VOICE_ZIPFORMER_CTC (1)
        for (legacy in listOf("2", "5", "99")) {
            val props = Properties().apply {
                setProperty("schemaVersion", "17")
                setProperty("voiceEngineMode", legacy)
            }
            assertEquals(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC, KeyboardWanderPrefs.fromProperties(props).voiceEngineMode)
        }
        val v17Zipformer = Properties().apply {
            setProperty("schemaVersion", "17")
            setProperty("voiceEngineMode", "1")
        }
        assertEquals(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC, KeyboardWanderPrefs.fromProperties(v17Zipformer).voiceEngineMode)

        val v17FireRed = Properties().apply {
            setProperty("schemaVersion", "17")
            setProperty("voiceEngineMode", "3")
        }
        assertEquals(KeyboardWanderPrefs.VOICE_FIRERED_CTC, KeyboardWanderPrefs.fromProperties(v17FireRed).voiceEngineMode)

        val v17Google = Properties().apply {
            setProperty("schemaVersion", "17")
            setProperty("voiceEngineMode", "4")
        }
        assertEquals(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM, KeyboardWanderPrefs.fromProperties(v17Google).voiceEngineMode)

        val googleProps = KeyboardWanderPrefs.toProperties(KeyboardWanderPrefs(voiceEngineMode = KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM))
        assertEquals(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM, KeyboardWanderPrefs.fromProperties(googleProps).voiceEngineMode)
    }

    @Test
    fun keyGapBoundarySensing_defaultsToTrue_andRoundTrips() {
        val def = KeyboardWanderPrefs.fromProperties(Properties())
        assertTrue(def.keyGapBoundarySensing)

        val savedGapOff = KeyboardWanderPrefs.toProperties(KeyboardWanderPrefs(keyGapBoundarySensing = false))
        assertFalse(KeyboardWanderPrefs.fromProperties(savedGapOff).keyGapBoundarySensing)
        assertTrue(KeyboardWanderPrefs.fromProperties(Properties().apply { setProperty("schemaVersion", "13") }).keyGapBoundarySensing)

        val legacyProps = Properties().apply {
            setProperty("keyHitInsetPercent", "12")
            setProperty("keyGapBoundarySensing", "true")
        }
        assertTrue(KeyboardWanderPrefs.fromProperties(legacyProps).keyGapBoundarySensing)
    }

    @Test
    fun keyGapAndRowGap_defaultRoundTripAndClampSafely() {
        val def = KeyboardWanderPrefs.fromProperties(Properties())
        assertEquals(5, def.keyGapDp)
        assertEquals(6, def.rowGapDp)
        assertEquals(KeyboardWanderPrefs.DEFAULT_KEY_GAP_DP, def.keyGapDp)
        assertEquals(KeyboardWanderPrefs.DEFAULT_ROW_GAP_DP, def.rowGapDp)

        val migratedLegacy = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "37")
                setProperty("keyGapDp", "3")
                setProperty("rowGapDp", "5")
            },
        )
        assertEquals(5, migratedLegacy.keyGapDp)
        assertEquals(6, migratedLegacy.rowGapDp)

        val preservedCustom = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "37")
                setProperty("keyGapDp", "2")
                setProperty("rowGapDp", "5")
            },
        )
        assertEquals(2, preservedCustom.keyGapDp)
        assertEquals(5, preservedCustom.rowGapDp)

        val preservedExplicitV38 = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "38")
                setProperty("keyGapDp", "3")
                setProperty("rowGapDp", "5")
            },
        )
        assertEquals(3, preservedExplicitV38.keyGapDp)
        assertEquals(5, preservedExplicitV38.rowGapDp)

        val saved = KeyboardWanderPrefs.toProperties(KeyboardWanderPrefs(keyGapDp = 7, rowGapDp = 9))
        val loaded = KeyboardWanderPrefs.fromProperties(saved)
        assertEquals(7, loaded.keyGapDp)
        assertEquals(9, loaded.rowGapDp)

        val high = Properties().apply {
            setProperty("keyGapDp", "99")
            setProperty("rowGapDp", "99")
        }
        assertEquals(10, KeyboardWanderPrefs.fromProperties(high).keyGapDp)
        assertEquals(12, KeyboardWanderPrefs.fromProperties(high).rowGapDp)

        val low = Properties().apply {
            setProperty("keyGapDp", "-3")
            setProperty("rowGapDp", "-5")
        }
        assertEquals(0, KeyboardWanderPrefs.fromProperties(low).keyGapDp)
        assertEquals(0, KeyboardWanderPrefs.fromProperties(low).rowGapDp)
    }

    @Test
    fun subLabelScalePercent_defaultsTo100_roundTripsAndClamps70Through160() {
        val def = KeyboardWanderPrefs.fromProperties(Properties())
        assertEquals(KeyboardWanderPrefs.DEFAULT_SUB_LABEL_SCALE_PERCENT, def.subLabelScalePercent)

        val saved = KeyboardWanderPrefs.toProperties(KeyboardWanderPrefs(subLabelScalePercent = 135))
        assertEquals(135, KeyboardWanderPrefs.fromProperties(saved).subLabelScalePercent)

        assertEquals(160, KeyboardWanderPrefs.fromProperties(Properties().apply { setProperty("subLabelScalePercent", "250") }).subLabelScalePercent)
        assertEquals(70, KeyboardWanderPrefs.fromProperties(Properties().apply { setProperty("subLabelScalePercent", "10") }).subLabelScalePercent)
    }

    @Test
    fun sideEdgePaddingDp_defaultsTo4_migratesLegacyV12Default8_andClampsTo0Through20() {
        assertEquals(4, KeyboardWanderPrefs().sideEdgePaddingDp)
        assertEquals(4, KeyboardWanderPrefs.fromProperties(Properties()).sideEdgePaddingDp)

        val legacyV11 = Properties().apply {
            setProperty("schemaVersion", "11")
            setProperty("heightPercent", "105")
        }
        assertEquals(4, KeyboardWanderPrefs.fromProperties(legacyV11).sideEdgePaddingDp)

        val legacyV12Default = Properties().apply {
            setProperty("schemaVersion", "12")
            setProperty("sideEdgePaddingDp", "8")
        }
        assertEquals(4, KeyboardWanderPrefs.fromProperties(legacyV12Default).sideEdgePaddingDp)

        val legacyV12Custom = Properties().apply {
            setProperty("schemaVersion", "12")
            setProperty("sideEdgePaddingDp", "12")
        }
        assertEquals(12, KeyboardWanderPrefs.fromProperties(legacyV12Custom).sideEdgePaddingDp)

        for (valid in listOf(0, 8, 14)) {
            val saved = KeyboardWanderPrefs.toProperties(KeyboardWanderPrefs(sideEdgePaddingDp = valid))
            assertEquals(valid, KeyboardWanderPrefs.fromProperties(saved).sideEdgePaddingDp)
        }

        val tooLow = Properties().apply { setProperty("sideEdgePaddingDp", "-3") }
        assertEquals(0, KeyboardWanderPrefs.fromProperties(tooLow).sideEdgePaddingDp)

        val tooHigh = Properties().apply { setProperty("sideEdgePaddingDp", "50") }
        assertEquals(20, KeyboardWanderPrefs.fromProperties(tooHigh).sideEdgePaddingDp)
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
    fun themeCatalogHas26UniqueThemesAndPassesWcagContrast() {
        assertEquals(26, ThemeCatalog.all.size)
        assertEquals(26, ThemeCatalog.all.map { it.id }.toSet().size)

        // System auto resolution
        assertEquals("breeze_mint", ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, isSystemDark = false).id)
        assertEquals("deep_mint", ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, isSystemDark = true).id)
        assertEquals("vapor_neon", ThemeCatalog.resolve("vapor_neon", isSystemDark = false).id)
        assertEquals("game_of_death_yellow", ThemeCatalog.resolve("game_of_death_yellow", isSystemDark = false).id)
        assertEquals("champagne_rosso_red", ThemeCatalog.resolve("champagne_rosso_red", isSystemDark = false).id)
        assertEquals("eva_unit01_violet", ThemeCatalog.resolve("eva_unit01_violet", isSystemDark = true).id)
        assertEquals("berserk_iron_crimson", ThemeCatalog.resolve("berserk_iron_crimson", isSystemDark = true).id)
        assertEquals("breeze_mint", ThemeCatalog.resolve("unknown_theme", isSystemDark = false).id)

        // Mathematical WCAG 2.1 contrast audit (>= 4.5:1) across every theme
        for (t in ThemeCatalog.all) {
            val keyContrast = contrastRatio(t.keyMainText, t.keyBg)
            val keySubContrast = contrastRatio(t.keySubText, t.keyBg)
            val keyEnContrast = contrastRatio(t.keyEnHintText, t.keyBg)
            val fnKeyContrast = contrastRatio(t.keyMainText, t.fnKeyBg)
            val accentContrast = contrastRatio(t.accentText, t.accentBg)
            val accentOnAppBg = contrastRatio(t.accentBg, t.appBg)
            val accentOnSurface = contrastRatio(t.accentBg, t.appSurface)
            val accentOnCand = contrastRatio(t.accentBg, t.candPrimaryBg)
            val appBgContrast = contrastRatio(t.appTextPrimary, t.appBg)
            val appBgSecContrast = contrastRatio(t.appTextSecondary, t.appBg)
            val appSurfaceContrast = contrastRatio(t.appTextPrimary, t.appSurface)
            val appSurfaceSecContrast = contrastRatio(t.appTextSecondary, t.appSurface)
            val candContrast = contrastRatio(t.candPrimaryText, t.candPrimaryBg)
            val warnContrast = contrastRatio(t.warnText, t.warnBg)
            assertTrue("${t.id} keyMainText/keyBg=$keyContrast < 4.5", keyContrast >= 4.5)
            assertTrue("${t.id} keySubText/keyBg=$keySubContrast < 4.5", keySubContrast >= 4.5)
            assertTrue("${t.id} keyEnHintText/keyBg=$keyEnContrast < 4.5", keyEnContrast >= 4.5)
            assertTrue("${t.id} keyMainText/fnKeyBg=$fnKeyContrast < 4.5", fnKeyContrast >= 4.5)
            assertTrue("${t.id} accentText/accentBg=$accentContrast < 4.5", accentContrast >= 4.5)
            assertTrue("${t.id} accentBg/appBg=$accentOnAppBg < 4.5", accentOnAppBg >= 4.5)
            assertTrue("${t.id} accentBg/appSurface=$accentOnSurface < 4.5", accentOnSurface >= 4.5)
            assertTrue("${t.id} accentBg/candPrimaryBg=$accentOnCand < 4.5", accentOnCand >= 4.5)
            assertTrue("${t.id} appTextPrimary/appBg=$appBgContrast < 4.5", appBgContrast >= 4.5)
            assertTrue("${t.id} appTextSecondary/appBg=$appBgSecContrast < 4.5", appBgSecContrast >= 4.5)
            assertTrue("${t.id} appTextPrimary/appSurface=$appSurfaceContrast < 4.5", appSurfaceContrast >= 4.5)
            assertTrue("${t.id} appTextSecondary/appSurface=$appSurfaceSecContrast < 4.5", appSurfaceSecContrast >= 4.5)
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
            voiceEngineMode = KeyboardWanderPrefs.VOICE_FIRERED_CTC,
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
            assertEquals(KeyboardWanderPrefs.CURRENT_SCHEMA_VERSION.toString(), props.getProperty("schemaVersion"))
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
            assertEquals(KeyboardWanderPrefs.VOICE_FIRERED_CTC, loaded.voiceEngineMode)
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

    @Test
    fun schemaV9ToV10MigrationAndVoiceCapsuleColorSanitization() {
        val v9Props = Properties().apply {
            setProperty("schemaVersion", "9")
            setProperty("showToolbarVoiceIcon", "false")
        }
        val migrated = KeyboardWanderPrefs.fromProperties(v9Props)
        assertTrue(migrated.showToolbarVoiceIcon)
        assertEquals(KeyboardWanderPrefs.DEFAULT_VOICE_CAPSULE_COLOR, migrated.voiceCapsuleColor)
        assertEquals(KeyboardWanderPrefs.VOICE_CAPSULE_COLOR_SEA_SALT_MINT, migrated.voiceCapsuleColor)

        val v10ExplicitOff = Properties().apply {
            setProperty("schemaVersion", "10")
            setProperty("showToolbarVoiceIcon", "false")
            setProperty("voiceCapsuleColor", "3")
        }
        val preserved = KeyboardWanderPrefs.fromProperties(v10ExplicitOff)
        assertFalse(preserved.showToolbarVoiceIcon)
        assertEquals(3, preserved.voiceCapsuleColor)

        val outOfRangeLow = Properties().apply {
            setProperty("schemaVersion", "10")
            setProperty("voiceCapsuleColor", "0")
        }
        assertEquals(1, KeyboardWanderPrefs.fromProperties(outOfRangeLow).voiceCapsuleColor)

        val validHigh = Properties().apply {
            setProperty("schemaVersion", "13")
            setProperty("voiceCapsuleColor", "10")
        }
        assertEquals(10, KeyboardWanderPrefs.fromProperties(validHigh).voiceCapsuleColor)

        val outOfRangeHigh = Properties().apply {
            setProperty("schemaVersion", "13")
            setProperty("voiceCapsuleColor", "99")
        }
        assertEquals(10, KeyboardWanderPrefs.fromProperties(outOfRangeHigh).voiceCapsuleColor)

        val roundTrip = KeyboardWanderPrefs.fromProperties(
            KeyboardWanderPrefs.toProperties(
                KeyboardWanderPrefs(showToolbarVoiceIcon = false, voiceCapsuleColor = 8),
            ),
        )
        assertFalse(roundTrip.showToolbarVoiceIcon)
        assertEquals(8, roundTrip.voiceCapsuleColor)
    }

    @Test
    fun voiceCapsuleColorsPassWcagNonTextContrast() {
        assertEquals(10, KeyboardWanderPrefs.VOICE_CAPSULE_COLORS.size)
        assertEquals(10, KeyboardWanderPrefs.VOICE_CAPSULE_BAR_COLORS.size)
        assertEquals(10, KeyboardWanderPrefs.VOICE_CAPSULE_COLOR_NAMES.size)
        assertEquals(
            (1..10).toSet(),
            KeyboardWanderPrefs.VOICE_CAPSULE_DISPLAY_ORDER.toSet(),
        )
        assertEquals(10, KeyboardWanderPrefs.VOICE_CAPSULE_DISPLAY_ORDER.size)
        assertEquals(
            KeyboardWanderPrefs.DEFAULT_VOICE_CAPSULE_COLOR,
            KeyboardWanderPrefs.VOICE_CAPSULE_DISPLAY_ORDER.first(),
        )
        for ((idx, bgColor) in KeyboardWanderPrefs.VOICE_CAPSULE_COLORS.withIndex()) {
            val fgColor = KeyboardWanderPrefs.VOICE_CAPSULE_BAR_COLORS[idx]
            val ratio = contrastRatio(fgColor, bgColor)
            val minRatio = if (idx >= 4) 4.5 else 3.0
            assertTrue(
                "Voice capsule color #${idx + 1} (${KeyboardWanderPrefs.VOICE_CAPSULE_COLOR_NAMES[idx]}) contrast=$ratio < $minRatio",
                ratio >= minRatio,
            )
        }
        assertEquals(KeyboardWanderPrefs.VOICE_CAPSULE_COLORS[0], KeyboardWanderPrefs.resolveVoiceCapsuleColor(0))
        assertEquals(KeyboardWanderPrefs.VOICE_CAPSULE_COLORS[9], KeyboardWanderPrefs.resolveVoiceCapsuleColor(99))
        assertEquals(0xFF0B524B.toInt(), KeyboardWanderPrefs.resolveVoiceCapsuleBarColor(KeyboardWanderPrefs.VOICE_CAPSULE_COLOR_SEA_SALT_MINT))
        assertEquals("海鹽薄荷", KeyboardWanderPrefs.voiceCapsuleColorName(KeyboardWanderPrefs.DEFAULT_VOICE_CAPSULE_COLOR))
        assertEquals("警示紅", KeyboardWanderPrefs.voiceCapsuleColorName(1))
        assertEquals("天空霧藍", KeyboardWanderPrefs.voiceCapsuleColorName(10))
    }

    @Test
    fun featuredThemeIdsResolveInThemeCatalog() {
        assertEquals(6, ThemeCatalog.FEATURED_THEME_IDS.size)
        assertEquals(6, ThemeCatalog.FEATURED_THEME_IDS.toSet().size)
        for (id in ThemeCatalog.FEATURED_THEME_IDS) {
            val found = ThemeCatalog.findById(id)
            assertNotNull("Featured theme '$id' missing from ThemeCatalog", found)
            assertEquals(id, found!!.id)
        }
    }

    @Test
    fun backupCodecLegacyV9AndCurrentV10RoundTripKeepsSchemaV1() {
        assertEquals(1, KeyboardWanderBackupCodec.SCHEMA_VERSION)

        val legacySnap = KeyboardWanderBackupCodec.BackupSnapshot(
            schemaVersion = KeyboardWanderBackupCodec.SCHEMA_VERSION,
            exportedAtMs = 1_735_000_000_000L,
            prefsProperties = "schemaVersion=9\nheightPercent=115\nshowToolbarVoiceIcon=false\n",
        )
        val legacyDecoded = KeyboardWanderBackupCodec.decodeFromUtf8(
            KeyboardWanderBackupCodec.encodeToUtf8(legacySnap),
        )
        assertNotNull(legacyDecoded)
        assertEquals(1, legacyDecoded!!.schemaVersion)
        val legacyProps = Properties().apply {
            java.io.StringReader(legacyDecoded.prefsProperties).use { load(it) }
        }
        val legacyPrefs = KeyboardWanderPrefs.fromProperties(legacyProps)
        assertEquals(115, legacyPrefs.heightPercent)
        assertTrue(legacyPrefs.showToolbarVoiceIcon)
        assertEquals(KeyboardWanderPrefs.DEFAULT_VOICE_CAPSULE_COLOR, legacyPrefs.voiceCapsuleColor)

        val v10Serialized = KeyboardWanderPrefs.toProperties(
            KeyboardWanderPrefs(
                heightPercent = 122,
                showToolbarVoiceIcon = false,
                voiceCapsuleColor = 4,
            ),
        )
        val sw = java.io.StringWriter()
        v10Serialized.store(sw, null)
        val v10Snap = KeyboardWanderBackupCodec.BackupSnapshot(
            schemaVersion = KeyboardWanderBackupCodec.SCHEMA_VERSION,
            exportedAtMs = 1_735_000_123_456L,
            prefsProperties = sw.toString(),
        )
        val v10Decoded = KeyboardWanderBackupCodec.decodeFromUtf8(
            KeyboardWanderBackupCodec.encodeToUtf8(v10Snap),
        )
        assertNotNull(v10Decoded)
        assertEquals(1, v10Decoded!!.schemaVersion)
        val v10Props = Properties().apply {
            java.io.StringReader(v10Decoded.prefsProperties).use { load(it) }
        }
        val v10Prefs = KeyboardWanderPrefs.fromProperties(v10Props)
        assertEquals(122, v10Prefs.heightPercent)
        assertFalse(v10Prefs.showToolbarVoiceIcon)
        assertEquals(4, v10Prefs.voiceCapsuleColor)
    }

    @Test
    fun fileStampInvalidatesCacheOnSameSecondSameLengthNanoUpdate() {
        val tmp = File.createTempFile("fk_prefs_stamp_", ".properties")
        try {
            val contentA = "schemaVersion=10\nheightPercent=105\n"
            val contentB = "schemaVersion=10\nheightPercent=122\n"
            assertEquals(contentA.toByteArray().size, contentB.toByteArray().size)

            tmp.writeText(contentA)
            Files.setLastModifiedTime(tmp.toPath(), FileTime.from(Instant.ofEpochSecond(1_700_000_000L, 100_000L)))
            val first = KeyboardWanderPrefs.loadFromFile(tmp)
            assertEquals(105, first.heightPercent)

            tmp.writeText(contentB)
            Files.setLastModifiedTime(tmp.toPath(), FileTime.from(Instant.ofEpochSecond(1_700_000_000L, 200_000L)))
            val updated = KeyboardWanderPrefs.loadFromFile(tmp)
            assertEquals(122, updated.heightPercent)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun voiceAudioMeterSeparatesQuietAmbientFromClearSpeech() {
        // Silence & low ambient room noise stay strictly in quiet ripple band (0..10)
        assertEquals(0, VoiceAudioMeter.computePerceptualPcmLevel(0f))
        assertEquals(0, VoiceAudioMeter.computePerceptualPcmLevel(Float.NaN))
        assertTrue(VoiceAudioMeter.computePerceptualPcmLevel(0.010f) <= 10)
        assertTrue(VoiceAudioMeter.computePerceptualPcmLevel(0.012f) <= 10)

        // Soft/unclear murmur (0.015..0.022) stays below clear-speech wave band (< 24)
        val softLevel = VoiceAudioMeter.computePerceptualPcmLevel(0.018f)
        assertTrue(softLevel in 10..22)

        // Clear speaking voice expands decisively across 24..100
        val clearLevel = VoiceAudioMeter.computePerceptualPcmLevel(0.06f)
        assertTrue("Expected clear speech level >= 50, got $clearLevel", clearLevel >= 50)
        assertEquals(100, VoiceAudioMeter.computePerceptualPcmLevel(0.25f))
    }

    @Test
    fun voiceAudioMeterPreventsAmbientNoiseFromBypassingVadOrSilenceTimeout() {
        // Steady 0.016f room noise MUST NOT bypass Silero VAD when VAD says false
        assertFalse(VoiceAudioMeter.isPcmSpeechActive(rms = 0.016f, vadReady = true, vadDetected = false))
        assertFalse(VoiceAudioMeter.isPcmSpeechActive(rms = 0.030f, vadReady = true, vadDetected = false))
        // True VAD detection or unmistakable loud speech (> 0.045f) triggers active speech
        assertTrue(VoiceAudioMeter.isPcmSpeechActive(rms = 0.016f, vadReady = true, vadDetected = true))
        assertTrue(VoiceAudioMeter.isPcmSpeechActive(rms = 0.055f, vadReady = true, vadDetected = false))

        // Before VAD loads, soft 0.018f audio stays quiet so it doesn't fight the <22 low wave band
        assertFalse(VoiceAudioMeter.isPcmSpeechActive(rms = 0.018f, vadReady = false, vadDetected = false))
        assertTrue(VoiceAudioMeter.isPcmSpeechActive(rms = 0.030f, vadReady = false, vadDetected = false))
    }

    @Test
    fun voiceAudioMeterGoogleRmsAndSilenceCountdownContract() {
        // Ambient room hum (0..2.2 dB) stays gently in 0..12, well below active reset threshold (30)
        val quietSys = VoiceAudioMeter.computeSystemRmsLevel(1.5f)
        assertTrue(quietSys in 0..12)
        assertTrue(quietSys < VoiceAudioMeter.SYSTEM_RMS_ACTIVE_LEVEL)

        // Clear speech (6.5 dB) jumps well above active threshold
        val clearSys = VoiceAudioMeter.computeSystemRmsLevel(6.5f)
        assertTrue("Expected clear Google speech >= 60, got $clearSys", clearSys >= 60)

        // Countdown only activates in final 3.5s when no active speech is seen
        assertEquals(-1, VoiceAudioMeter.computeGoogleCountdownSec(speechSeen = false, silentMs = 4_000L, silenceTimeoutMs = 8_000L))
        assertEquals(3, VoiceAudioMeter.computeGoogleCountdownSec(speechSeen = false, silentMs = 5_200L, silenceTimeoutMs = 8_000L))
        assertEquals(1, VoiceAudioMeter.computeGoogleCountdownSec(speechSeen = false, silentMs = 7_100L, silenceTimeoutMs = 8_000L))
        assertEquals(-1, VoiceAudioMeter.computeGoogleCountdownSec(speechSeen = true, silentMs = 7_100L, silenceTimeoutMs = 8_000L))

        // Canonical protocol & state constants stay consistent
        assertEquals(5, VoiceContract.PROTOCOL_VERSION)
        assertEquals("com.keyboardwander.offlineai.OfflineVoiceService", VoiceContract.SERVICE_CLASS_NAME)
        assertEquals(5, VoiceContract.STATE_CLOSED_SILENCE_TIMEOUT)

        // Engine short/confirm labels cover every kept mode distinctly (2 offline + opt-in Google)
        val shortLabels = listOf(
            KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
            KeyboardWanderPrefs.VOICE_FIRERED_CTC,
            KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM,
        ).map { OfflineModelRegistry.engineShortLabel(it) to OfflineModelRegistry.engineConfirmLabel(it) }
        assertEquals(3, shortLabels.map { it.first }.toSet().size)
        assertEquals(3, shortLabels.map { it.second }.toSet().size)
        assertEquals("Google", OfflineModelRegistry.engineShortLabel(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM))
    }

    @Test
    fun prefsLoadDoesNotBlockWhileMetricsLockIsHeld() {
        val dir = Files.createTempDirectory("fk_prefs_lock_split_test").toFile()
        try {
            val prefsFile = File(dir, "fk_prefs.properties")
            val props = KeyboardWanderPrefs.toProperties(KeyboardWanderPrefs(heightPercent = 115))
            prefsFile.outputStream().use { props.store(it, null) }

            val enteredMetricsLock = CountDownLatch(1)
            val releaseMetricsLock = CountDownLatch(1)
            val lockerThread = Thread {
                KeyboardWanderPrefs.withMetricsLockForTest {
                    enteredMetricsLock.countDown()
                    releaseMetricsLock.await(5, TimeUnit.SECONDS)
                }
            }
            lockerThread.start()
            assertTrue("Background thread failed to acquire metricsLock", enteredMetricsLock.await(2, TimeUnit.SECONDS))

            val t0 = System.nanoTime()
            val loaded = KeyboardWanderPrefs.loadFromFile(prefsFile)
            val elapsedMs = (System.nanoTime() - t0) / 1_000_000L

            assertEquals(115, loaded.heightPercent)
            assertTrue("loadFromFile blocked on metricsLock for ${elapsedMs}ms", elapsedMs < 500L)

            releaseMetricsLock.countDown()
            lockerThread.join(2_000L)

            val wroteMetrics = KeyboardWanderPrefs.writeImeMetricsToDir(dir, "{\"ok\":true}")
            assertTrue(wroteMetrics)
            assertEquals("{\"ok\":true}", File(dir, "fk_ime_metrics.json").readText())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun adaptiveSystemRmsLevelStaysFlatOnAmbientAndRisesOnSpeech() {
        // Ambient steady hum stays <= 10
        assertTrue(VoiceAudioMeter.computeAdaptiveSystemRmsLevel(-1.5f, ambientRmsDb = -1.5f) <= 10)
        assertTrue(VoiceAudioMeter.computeAdaptiveSystemRmsLevel(-0.5f, ambientRmsDb = -1.5f) <= 10)

        // Speech rising +2.5 dB over -1.5 dB ambient jumps sharply (>= 45) even though raw rmsdB is still <= 2.2 dB!
        val softSpeech = VoiceAudioMeter.computeAdaptiveSystemRmsLevel(1.0f, ambientRmsDb = -1.5f)
        assertTrue("Expected adaptive speech >= 45 for +2.5dB rise, got $softSpeech", softSpeech >= 45)

        // NaN / Infinity safely returns 0
        assertEquals(0, VoiceAudioMeter.computeAdaptiveSystemRmsLevel(Float.NaN, ambientRmsDb = 0f))
        assertEquals(0, VoiceAudioMeter.computeAdaptiveSystemRmsLevel(Float.POSITIVE_INFINITY, ambientRmsDb = 0f))
        assertEquals(0, VoiceAudioMeter.computeAdaptiveSystemRmsLevel(Float.NEGATIVE_INFINITY, ambientRmsDb = 0f))
    }

    @Test
    fun adaptivePcmLevelSuppressesRoomNoiseAndExpandsOnSpeech() {
        // Steady indoor noise (0.016..0.022 around 0.018 ambient) MUST stay flat in 0..10 (< quiet floor 14)
        for (noiseRms in listOf(0.016f, 0.018f, 0.022f)) {
            val lvl = VoiceAudioMeter.computeAdaptivePcmLevel(noiseRms, ambientRms = 0.018f)
            assertTrue("Expected quiet noise rms=$noiseRms <= 10, got $lvl", lvl in 0..10)
            assertTrue("Expected quiet noise rms=$noiseRms < WAVE_QUIET_FLOOR_LEVEL", lvl < VoiceAudioMeter.WAVE_QUIET_FLOOR_LEVEL)
        }

        // Clear speaking voice expands decisively (>= 50)
        val speechLvl = VoiceAudioMeter.computeAdaptivePcmLevel(0.06f, ambientRms = 0.018f)
        assertTrue("Expected clear speech >= 50, got $speechLvl", speechLvl >= 50)

        // NaN / Infinity safely returns 0
        assertEquals(0, VoiceAudioMeter.computeAdaptivePcmLevel(Float.NaN, ambientRms = 0.018f))
        assertEquals(0, VoiceAudioMeter.computeAdaptivePcmLevel(Float.POSITIVE_INFINITY, ambientRms = 0.018f))
        assertEquals(0, VoiceAudioMeter.computeAdaptivePcmLevel(Float.NEGATIVE_INFINITY, ambientRms = 0.018f))
    }

    @Test
    fun schemaV11ZhuyinFeaturesDefaultTrueAndRoundTrip() {
        val def = KeyboardWanderPrefs()
        assertTrue(def.zhuyinOrderTolerance)
        assertTrue(def.zhuyinSegmentEditEnabled)
        assertTrue(def.zhuyinFirstSymbolContextAssoc)

        val v10Legacy = Properties().apply {
            setProperty("schemaVersion", "10")
            setProperty("heightPercent", "108")
        }
        val migrated = KeyboardWanderPrefs.fromProperties(v10Legacy)
        assertEquals(108, migrated.heightPercent)
        assertTrue(migrated.zhuyinOrderTolerance)
        assertTrue(migrated.zhuyinSegmentEditEnabled)
        assertTrue(migrated.zhuyinFirstSymbolContextAssoc)

        val explicitOff = KeyboardWanderPrefs(
            zhuyinOrderTolerance = false,
            zhuyinSegmentEditEnabled = false,
            zhuyinFirstSymbolContextAssoc = false,
        )
        val roundTripped = KeyboardWanderPrefs.fromProperties(KeyboardWanderPrefs.toProperties(explicitOff))
        assertFalse(roundTripped.zhuyinOrderTolerance)
        assertFalse(roundTripped.zhuyinSegmentEditEnabled)
        assertFalse(roundTripped.zhuyinFirstSymbolContextAssoc)
    }

    @Test
    fun schemaV15PunctSuggestDefaultsFalseRoundTripsAndIgnoresLegacyRawKeys() {
        val def = KeyboardWanderPrefs()
        assertFalse(def.offlinePunctSuggestEnabled)

        val v14Legacy = Properties().apply {
            setProperty("schemaVersion", "14")
            setProperty("zhuyinShowRawKeys", "true")
        }
        val migrated = KeyboardWanderPrefs.fromProperties(v14Legacy)
        assertFalse(migrated.offlinePunctSuggestEnabled)

        val explicitOn = KeyboardWanderPrefs(
            offlinePunctSuggestEnabled = true,
        )
        val emittedProps = KeyboardWanderPrefs.toProperties(explicitOn)
        assertEquals(null, emittedProps.getProperty("zhuyinShowRawKeys"))
        val roundTripped = KeyboardWanderPrefs.fromProperties(emittedProps)
        assertTrue(roundTripped.offlinePunctSuggestEnabled)
    }

    @Test
    fun backupCodecRoundTripsCtx2AndCtx1BoostsWithUnitSeparator() {
        val snap = KeyboardWanderBackupCodec.BackupSnapshot(
            schemaVersion = KeyboardWanderBackupCodec.SCHEMA_VERSION,
            exportedAtMs = 1_735_000_999_000L,
            prefsProperties = "schemaVersion=11\nzhuyinOrderTolerance=false\n",
            boosts = listOf(
                EncryptedUserDb.BoostEntry(EncryptedUserDb.NS_CTX2, "台北\u001fㄐ", "捷運", 3),
                EncryptedUserDb.BoostEntry(EncryptedUserDb.NS_CTX1, "北\u001fㄐ", "捷運", 2),
                EncryptedUserDb.BoostEntry(EncryptedUserDb.NS_ZHUYIN, "rup wu0 wu0 fu4", "今天天氣", 5),
            ),
        )
        val encoded = KeyboardWanderBackupCodec.encodeToUtf8(snap)
        val decoded = KeyboardWanderBackupCodec.decodeFromUtf8(encoded)
        assertNotNull(decoded)
        assertEquals(3, decoded!!.boosts.size)
        assertEquals(EncryptedUserDb.NS_CTX2, decoded.boosts[0].ns)
        assertEquals("台北\u001fㄐ", decoded.boosts[0].key)
        assertEquals("捷運", decoded.boosts[0].phrase)
        assertEquals(3, decoded.boosts[0].count)
        assertEquals(EncryptedUserDb.NS_CTX1, decoded.boosts[1].ns)
        assertEquals("北\u001fㄐ", decoded.boosts[1].key)
        assertEquals("捷運", decoded.boosts[1].phrase)
        assertEquals(2, decoded.boosts[1].count)
    }

    @Test
    fun v18VoiceEngineModeRoundTripAndClampingAndRegistryValidation() {
        for (mode in listOf(
            KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
            KeyboardWanderPrefs.VOICE_FIRERED_CTC,
            KeyboardWanderPrefs.VOICE_TINYASR,
            KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM,
        )) {
            val props = KeyboardWanderPrefs.toProperties(KeyboardWanderPrefs(voiceEngineMode = mode))
            assertEquals(mode, KeyboardWanderPrefs.fromProperties(props).voiceEngineMode)
        }
        assertTrue(KeyboardWanderPrefs.isOfflineVoiceMode(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC))
        assertTrue(KeyboardWanderPrefs.isOfflineVoiceMode(KeyboardWanderPrefs.VOICE_FIRERED_CTC))
        assertTrue(KeyboardWanderPrefs.isOfflineVoiceMode(KeyboardWanderPrefs.VOICE_TINYASR))
        assertFalse(KeyboardWanderPrefs.isOfflineVoiceMode(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM))
        assertFalse(KeyboardWanderPrefs.isOfflineVoiceMode(2))
        assertFalse(KeyboardWanderPrefs.isOfflineVoiceMode(6))
        assertFalse(KeyboardWanderPrefs.isValidVoiceMode(2))
        assertTrue(KeyboardWanderPrefs.isValidVoiceMode(KeyboardWanderPrefs.VOICE_TINYASR))
        assertFalse(KeyboardWanderPrefs.isValidVoiceMode(6))

        val low = Properties().apply {
            setProperty("schemaVersion", KeyboardWanderPrefs.CURRENT_SCHEMA_VERSION.toString())
            setProperty("voiceEngineMode", "0")
        }
        val high = Properties().apply {
            setProperty("schemaVersion", KeyboardWanderPrefs.CURRENT_SCHEMA_VERSION.toString())
            setProperty("voiceEngineMode", "99")
        }
        assertEquals(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC, KeyboardWanderPrefs.fromProperties(low).voiceEngineMode)
        assertEquals(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC, KeyboardWanderPrefs.fromProperties(high).voiceEngineMode)
        assertTrue(KeyboardWanderPrefs().autoLearnDictEnabled)
        assertFalse(
            KeyboardWanderPrefs.fromProperties(
                KeyboardWanderPrefs.toProperties(KeyboardWanderPrefs(autoLearnDictEnabled = false)),
            ).autoLearnDictEnabled,
        )
        assertEquals(38, KeyboardWanderPrefs.CURRENT_SCHEMA_VERSION)
        // Schema 36 exact legacy cross-flick defaults migrate to new v37 layout
        val migratedCross = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "36")
                setProperty("flickUpLeft", QuickFlickCatalog.ACTION_TRANSLATE)
                setProperty("flickUpRight", QuickFlickCatalog.ACTION_HANDWRITING)
                setProperty("flickRight", QuickFlickCatalog.ACTION_CLIPBOARD)
                setProperty("flickDown", QuickFlickCatalog.ACTION_INCOGNITO)
            },
        )
        assertEquals(QuickFlickCatalog.ACTION_INCOGNITO, migratedCross.flickUpLeft)
        assertEquals(QuickFlickCatalog.ACTION_TRANSLATE, migratedCross.flickUpRight)
        assertEquals(QuickFlickCatalog.ACTION_HANDWRITING, migratedCross.flickRight)
        assertEquals(QuickFlickCatalog.ACTION_CLIPBOARD, migratedCross.flickDown)
        // Customized cross-flick layout from schema 36 is preserved untouched
        val customCross = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "36")
                setProperty("flickUpLeft", QuickFlickCatalog.ACTION_EMOJI)
                setProperty("flickUpRight", QuickFlickCatalog.ACTION_HANDWRITING)
                setProperty("flickRight", QuickFlickCatalog.ACTION_CLIPBOARD)
                setProperty("flickDown", QuickFlickCatalog.ACTION_INCOGNITO)
            },
        )
        assertEquals(QuickFlickCatalog.ACTION_EMOJI, customCross.flickUpLeft)
        assertEquals(QuickFlickCatalog.ACTION_HANDWRITING, customCross.flickUpRight)
        assertEquals(QuickFlickCatalog.ACTION_CLIPBOARD, customCross.flickRight)
        assertEquals(QuickFlickCatalog.ACTION_INCOGNITO, customCross.flickDown)
        // Schema 37 keeps user choice even if matching the old default values
        val explicitLegacy37 = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "37")
                setProperty("flickUpLeft", QuickFlickCatalog.ACTION_TRANSLATE)
                setProperty("flickUpRight", QuickFlickCatalog.ACTION_HANDWRITING)
                setProperty("flickRight", QuickFlickCatalog.ACTION_CLIPBOARD)
                setProperty("flickDown", QuickFlickCatalog.ACTION_INCOGNITO)
            },
        )
        assertEquals(QuickFlickCatalog.ACTION_TRANSLATE, explicitLegacy37.flickUpLeft)
        assertEquals(QuickFlickCatalog.ACTION_HANDWRITING, explicitLegacy37.flickUpRight)
        assertEquals(QuickFlickCatalog.ACTION_CLIPBOARD, explicitLegacy37.flickRight)
        assertEquals(QuickFlickCatalog.ACTION_INCOGNITO, explicitLegacy37.flickDown)
        assertTrue(KeyboardWanderPrefs().hideZhuyinPeriodKey)
        // Schema 35 missing hideZhuyinPeriodKey migrates to default ON (true)
        assertTrue(
            KeyboardWanderPrefs.fromProperties(
                Properties().apply {
                    setProperty("schemaVersion", "35")
                },
            ).hideZhuyinPeriodKey,
        )
        assertFalse(
            KeyboardWanderPrefs.fromProperties(
                KeyboardWanderPrefs.toProperties(KeyboardWanderPrefs(hideZhuyinPeriodKey = false)),
            ).hideZhuyinPeriodKey,
        )
        // Handwriting ink color defaults to Theme Accent (2), expands to 10 swatches, and migrates legacy default 1 -> 2 on schema < 29
        assertEquals(KeyboardWanderPrefs.HANDWRITING_INK_THEME_ACCENT, KeyboardWanderPrefs().handwritingInkColor)
        assertEquals(10, KeyboardWanderPrefs.HANDWRITING_INK_DISPLAY_ORDER.size)
        assertEquals(
            KeyboardWanderPrefs.HANDWRITING_INK_THEME_ACCENT,
            KeyboardWanderPrefs.fromProperties(
                Properties().apply {
                    setProperty("schemaVersion", "28")
                    setProperty("handwritingInkColor", "1")
                },
            ).handwritingInkColor,
        )
        assertEquals(
            KeyboardWanderPrefs.HANDWRITING_INK_MAGENTA,
            KeyboardWanderPrefs.fromProperties(
                Properties().apply {
                    setProperty("schemaVersion", "29")
                    setProperty("handwritingInkColor", "1")
                },
            ).handwritingInkColor,
        )
        assertEquals(
            KeyboardWanderPrefs.HANDWRITING_INK_MAX_COLOR,
            KeyboardWanderPrefs.fromProperties(
                Properties().apply {
                    setProperty("schemaVersion", "29")
                    setProperty("handwritingInkColor", "99")
                },
            ).handwritingInkColor,
        )
        assertEquals(0xFF0F766E.toInt(), KeyboardWanderPrefs.resolveHandwritingInkColor(2, isDark = false, accentBg = 0xFF0F766E.toInt(), keyMainText = 0xFF12201E.toInt()))
        assertEquals(0xFF2DD4BF.toInt(), KeyboardWanderPrefs.resolveHandwritingInkColor(2, isDark = true, accentBg = 0xFF2DD4BF.toInt(), keyMainText = 0xFFECF6F4.toInt()))
        assertEquals(0xFF4FC3F7.toInt(), KeyboardWanderPrefs.resolveHandwritingInkColor(2, isDark = true, accentBg = 0xFF111827.toInt(), keyMainText = 0xFFECF6F4.toInt()))
        assertEquals(-12, KeyboardWanderPrefs.TOUCH_BIAS_MIN_HALF_DP)
        assertEquals(12, KeyboardWanderPrefs.TOUCH_BIAS_MAX_HALF_DP)
        assertEquals(-2, KeyboardWanderPrefs.TOUCH_BIAS_PRESET_LEFT_X)
        assertEquals(-4, KeyboardWanderPrefs.TOUCH_BIAS_PRESET_LEFT_Y)
        assertEquals(2, KeyboardWanderPrefs.TOUCH_BIAS_PRESET_RIGHT_X)
        assertEquals(-4, KeyboardWanderPrefs.TOUCH_BIAS_PRESET_RIGHT_Y)
        // Schema < 28 migration upgrades legacy presets ((-3,+3,+3,+3) or (-3,-3,+3,-3)) to (-2,-4,+2,-4)
        val migratedLegacyPreset = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "26")
                setProperty("touchBiasLeftXHalfDp", "-3")
                setProperty("touchBiasLeftYHalfDp", "3")
                setProperty("touchBiasRightXHalfDp", "3")
                setProperty("touchBiasRightYHalfDp", "3")
            },
        )
        assertEquals(-2, migratedLegacyPreset.touchBiasLeftXHalfDp)
        assertEquals(-4, migratedLegacyPreset.touchBiasLeftYHalfDp)
        assertEquals(2, migratedLegacyPreset.touchBiasRightXHalfDp)
        assertEquals(-4, migratedLegacyPreset.touchBiasRightYHalfDp)
        val migratedV27Preset = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "27")
                setProperty("touchBiasLeftXHalfDp", "-3")
                setProperty("touchBiasLeftYHalfDp", "-3")
                setProperty("touchBiasRightXHalfDp", "3")
                setProperty("touchBiasRightYHalfDp", "-3")
            },
        )
        assertEquals(-4, migratedV27Preset.touchBiasLeftYHalfDp)
        assertEquals(-4, migratedV27Preset.touchBiasRightYHalfDp)
        // Custom user calibration on schema 26 is preserved untouched
        val preservedCustom = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "26")
                setProperty("touchBiasLeftXHalfDp", "-2")
                setProperty("touchBiasLeftYHalfDp", "3")
                setProperty("touchBiasRightXHalfDp", "3")
                setProperty("touchBiasRightYHalfDp", "3")
            },
        )
        assertEquals(3, preservedCustom.touchBiasLeftYHalfDp)
        assertEquals(3, preservedCustom.touchBiasRightYHalfDp)
        val defaultPrefs = KeyboardWanderPrefs()
        assertFalse(defaultPrefs.pixelBoardDevUnlocked)
        assertTrue(defaultPrefs.pixelBoardEnabled)
        assertFalse(defaultPrefs.pixelBoardPushEnabled)
        assertEquals(KeyboardWanderPrefs.PIXEL_BOARD_DURATION_PACK_DEFAULT, defaultPrefs.pixelBoardDurationMs)
        val migratedEnableGeneralV32 = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "31")
                setProperty("pixelBoardDevUnlocked", "false")
                setProperty("pixelBoardEnabled", "false")
            },
        )
        assertTrue(migratedEnableGeneralV32.pixelBoardEnabled)
        assertFalse(migratedEnableGeneralV32.pixelBoardPushEnabled)
        val preservedDevOffV31 = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "31")
                setProperty("pixelBoardDevUnlocked", "true")
                setProperty("pixelBoardEnabled", "false")
            },
        )
        assertFalse(preservedDevOffV31.pixelBoardEnabled)
        assertFalse(preservedDevOffV31.pixelBoardPushEnabled)
        val preservedGeneralOffV32 = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "32")
                setProperty("pixelBoardDevUnlocked", "false")
                setProperty("pixelBoardEnabled", "false")
            },
        )
        assertFalse(preservedGeneralOffV32.pixelBoardEnabled)
        val migratedFromLegacyPersistent = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "30")
                setProperty("pixelBoardDurationMs", KeyboardWanderPrefs.PIXEL_BOARD_DURATION_PERSISTENT.toString())
            },
        )
        assertEquals(KeyboardWanderPrefs.PIXEL_BOARD_DURATION_PACK_DEFAULT, migratedFromLegacyPersistent.pixelBoardDurationMs)
        val preservedPersistentV31 = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "31")
                setProperty("pixelBoardDurationMs", KeyboardWanderPrefs.PIXEL_BOARD_DURATION_PERSISTENT.toString())
            },
        )
        assertEquals(KeyboardWanderPrefs.PIXEL_BOARD_DURATION_PERSISTENT, preservedPersistentV31.pixelBoardDurationMs)
        val pbRoundTrip = KeyboardWanderPrefs.fromProperties(
            KeyboardWanderPrefs.toProperties(
                defaultPrefs.copy(
                    pixelBoardDevUnlocked = true,
                    pixelBoardEnabled = false,
                    pixelBoardPushEnabled = true,
                    pixelBoardDurationMs = 3500,
                ),
            ),
        )
        assertTrue(pbRoundTrip.pixelBoardDevUnlocked)
        assertFalse(pbRoundTrip.pixelBoardEnabled)
        assertTrue(pbRoundTrip.pixelBoardPushEnabled)
        assertEquals(3500, pbRoundTrip.pixelBoardDurationMs)
        val pbPersistent = KeyboardWanderPrefs.fromProperties(
            KeyboardWanderPrefs.toProperties(
                defaultPrefs.copy(pixelBoardDurationMs = KeyboardWanderPrefs.PIXEL_BOARD_DURATION_PERSISTENT),
            ),
        )
        assertEquals(KeyboardWanderPrefs.PIXEL_BOARD_DURATION_PERSISTENT, pbPersistent.pixelBoardDurationMs)
        val pbClampedLow = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "22")
                setProperty("pixelBoardDurationMs", "-50")
            },
        )
        assertEquals(0, pbClampedLow.pixelBoardDurationMs)
        val pbClampedMinPositive = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "22")
                setProperty("pixelBoardDurationMs", "200")
            },
        )
        assertEquals(600, pbClampedMinPositive.pixelBoardDurationMs)
        val pbClampedHigh = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "22")
                setProperty("pixelBoardDurationMs", "99999")
            },
        )
        assertEquals(60_000, pbClampedHigh.pixelBoardDurationMs)

        assertEquals(0, defaultPrefs.touchBiasLeftXHalfDp)
        assertEquals(0, defaultPrefs.touchBiasLeftYHalfDp)
        assertEquals(0, defaultPrefs.touchBiasRightXHalfDp)
        assertEquals(0, defaultPrefs.touchBiasRightYHalfDp)
        val tbRoundTrip = KeyboardWanderPrefs.fromProperties(
            KeyboardWanderPrefs.toProperties(
                defaultPrefs.copy(
                    touchBiasLeftXHalfDp = -3,
                    touchBiasLeftYHalfDp = 4,
                    touchBiasRightXHalfDp = 5,
                    touchBiasRightYHalfDp = 2,
                ),
            ),
        )
        assertEquals(-3, tbRoundTrip.touchBiasLeftXHalfDp)
        assertEquals(4, tbRoundTrip.touchBiasLeftYHalfDp)
        assertEquals(5, tbRoundTrip.touchBiasRightXHalfDp)
        assertEquals(2, tbRoundTrip.touchBiasRightYHalfDp)
        val tbClamped = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "22")
                setProperty("touchBiasLeftXHalfDp", "-99")
                setProperty("touchBiasLeftYHalfDp", "99")
                setProperty("touchBiasRightXHalfDp", "50")
                setProperty("touchBiasRightYHalfDp", "-20")
            },
        )
        assertEquals(KeyboardWanderPrefs.TOUCH_BIAS_MIN_HALF_DP, tbClamped.touchBiasLeftXHalfDp)
        assertEquals(KeyboardWanderPrefs.TOUCH_BIAS_MAX_HALF_DP, tbClamped.touchBiasLeftYHalfDp)
        assertEquals(KeyboardWanderPrefs.TOUCH_BIAS_MAX_HALF_DP, tbClamped.touchBiasRightXHalfDp)
        assertEquals(KeyboardWanderPrefs.TOUCH_BIAS_MIN_HALF_DP, tbClamped.touchBiasRightYHalfDp)

        val gridValues = IntArray(KeyboardWanderPrefs.TOUCH_BIAS_GRID_ZONES * 2) { idx ->
            if (idx == 0) -99 else if (idx == 1) 99 else (idx % 5) - 2
        }
        val encodedGrid = KeyboardWanderPrefs.encodeTouchBiasGridHalfDp(gridValues)
        val gridRoundTrip = KeyboardWanderPrefs.fromProperties(
            KeyboardWanderPrefs.toProperties(defaultPrefs.copy(touchBiasGridHalfDp = encodedGrid)),
        )
        val decodedGrid = KeyboardWanderPrefs.parseTouchBiasGridHalfDp(gridRoundTrip.touchBiasGridHalfDp)
        assertNotNull(decodedGrid)
        assertEquals(24, decodedGrid!!.size)
        assertEquals(KeyboardWanderPrefs.TOUCH_BIAS_MIN_HALF_DP, decodedGrid[0])
        assertEquals(KeyboardWanderPrefs.TOUCH_BIAS_MAX_HALF_DP, decodedGrid[1])
        assertEquals(null, KeyboardWanderPrefs.parseTouchBiasGridHalfDp("1,2,3"))
        assertFalse(defaultPrefs.touchBiasPromptDismissed)
        assertTrue(
            KeyboardWanderPrefs.fromProperties(
                KeyboardWanderPrefs.toProperties(defaultPrefs.copy(touchBiasPromptDismissed = true)),
            ).touchBiasPromptDismissed,
        )
        assertTrue(defaultPrefs.commaFlickDownVoice)
        assertEquals(KeyboardWanderPrefs.FLICK_MODE_OFF, defaultPrefs.zhuyinFlickMode)
        assertEquals(KeyboardWanderPrefs.FLICK_MODE_UP_ALT_DOWN_SYM, defaultPrefs.englishFlickMode)
        // Schema < 30 upgrades legacy untouched default (0 = OFF) to unified WYSIWYG (1 = Up Opposite Case / Down Sym)
        assertEquals(
            KeyboardWanderPrefs.FLICK_MODE_UP_ALT_DOWN_SYM,
            KeyboardWanderPrefs.fromProperties(
                Properties().apply {
                    setProperty("schemaVersion", "29")
                    setProperty("englishFlickMode", "0")
                },
            ).englishFlickMode,
        )
        // Schema < 30 preserves explicit mode 2 (Up Sym / Down Opposite Case)
        assertEquals(
            KeyboardWanderPrefs.FLICK_MODE_UP_SYM_DOWN_ALT,
            KeyboardWanderPrefs.fromProperties(
                Properties().apply {
                    setProperty("schemaVersion", "29")
                    setProperty("englishFlickMode", "2")
                },
            ).englishFlickMode,
        )
        // Schema >= 30 preserves explicit user opt-out (0 = OFF)
        assertEquals(
            KeyboardWanderPrefs.FLICK_MODE_OFF,
            KeyboardWanderPrefs.fromProperties(
                Properties().apply {
                    setProperty("schemaVersion", "30")
                    setProperty("englishFlickMode", "0")
                },
            ).englishFlickMode,
        )
        val customQuick = KeyboardWanderPrefs(
            commaFlickDownVoice = false,
            zhuyinFlickMode = KeyboardWanderPrefs.FLICK_MODE_UP_SYM_DOWN_ALT,
            englishFlickMode = KeyboardWanderPrefs.FLICK_MODE_OFF,
        )
        val roundTripQuick = KeyboardWanderPrefs.fromProperties(KeyboardWanderPrefs.toProperties(customQuick))
        assertFalse(roundTripQuick.commaFlickDownVoice)
        assertEquals(KeyboardWanderPrefs.FLICK_MODE_UP_SYM_DOWN_ALT, roundTripQuick.zhuyinFlickMode)
        assertEquals(KeyboardWanderPrefs.FLICK_MODE_OFF, roundTripQuick.englishFlickMode)
        val clampedQuick = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", KeyboardWanderPrefs.CURRENT_SCHEMA_VERSION.toString())
                setProperty("zhuyinFlickMode", "99")
                setProperty("englishFlickMode", "-5")
            },
        )
        assertEquals(KeyboardWanderPrefs.FLICK_MODE_UP_SYM_DOWN_ALT, clampedQuick.zhuyinFlickMode)
        assertEquals(KeyboardWanderPrefs.FLICK_MODE_OFF, clampedQuick.englishFlickMode)

        assertEquals("離線·輕量", OfflineModelRegistry.engineShortLabel(KeyboardWanderPrefs.VOICE_TINYASR))
        assertEquals("離線·中階", OfflineModelRegistry.engineShortLabel(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC))
        assertEquals("離線·高階", OfflineModelRegistry.engineShortLabel(KeyboardWanderPrefs.VOICE_FIRERED_CTC))
        assertEquals("Google", OfflineModelRegistry.engineShortLabel(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM))

        assertEquals("輕量", OfflineModelRegistry.engineBarPillLabel(KeyboardWanderPrefs.VOICE_TINYASR))
        assertEquals("中階", OfflineModelRegistry.engineBarPillLabel(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC))
        assertEquals("高階", OfflineModelRegistry.engineBarPillLabel(KeyboardWanderPrefs.VOICE_FIRERED_CTC))
        assertEquals("Google", OfflineModelRegistry.engineBarPillLabel(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM))

        assertTrue(OfflineModelRegistry.engineConfirmLabel(KeyboardWanderPrefs.VOICE_TINYASR).contains("TinyASR"))
        assertTrue(OfflineModelRegistry.engineConfirmLabel(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC).contains("X-ASR"))
        assertTrue(OfflineModelRegistry.engineConfirmLabel(KeyboardWanderPrefs.VOICE_FIRERED_CTC).contains("Qwen3-ASR"))
        assertTrue(OfflineModelRegistry.engineDisplayName(KeyboardWanderPrefs.VOICE_TINYASR).contains("29–38 MB"))
        assertTrue(OfflineModelRegistry.engineDisplayName(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC).contains("168 MB"))
        assertTrue(OfflineModelRegistry.engineDisplayName(KeyboardWanderPrefs.VOICE_FIRERED_CTC).contains("941 MB"))

        val root = java.nio.file.Files.createTempDirectory("fk_reg_test").toFile()
        try {
            val zDir = File(root, OfflineModelRegistry.ZIPFORMER_CTC_DIR_REL).apply { mkdirs() }
            assertFalse(OfflineModelRegistry.isValidZipformerCtcDir(zDir))
            File(zDir, "encoder-epoch-99-avg-1.int8.onnx").writeBytes(ByteArray(2048) { 2 })
            File(zDir, "decoder-epoch-99-avg-1.onnx").writeBytes(ByteArray(2048) { 2 })
            File(zDir, "joiner-epoch-99-avg-1.int8.onnx").writeBytes(ByteArray(2048) { 2 })
            File(zDir, "tokens.txt").writeText("0 a\n".repeat(64))
            assertTrue(OfflineModelRegistry.isValidZipformerCtcDir(zDir))

            val fDir = File(root, OfflineModelRegistry.FIRERED_CTC_DIR_REL).apply { mkdirs() }
            assertFalse(OfflineModelRegistry.isValidFireRedCtcDir(fDir))
            File(fDir, "conv_frontend.onnx").writeBytes(ByteArray(2048) { 3 })
            File(fDir, "encoder.int8.onnx").writeBytes(ByteArray(2048) { 3 })
            File(fDir, "decoder.int8.onnx").writeBytes(ByteArray(2048) { 3 })
            val tokDir = File(fDir, "tokenizer").apply { mkdirs() }
            File(tokDir, "merges.txt").writeText("a b\n".repeat(64))
            File(tokDir, "vocab.json").writeText("{\"a\":1}".repeat(32))
            File(tokDir, "tokenizer_config.json").writeText("{\"model_max_length\":512}")
            assertTrue(OfflineModelRegistry.isValidFireRedCtcDir(fDir))

            val modelsRoot = File(root, "models")
            val staleStaging = File(modelsRoot, ".staging_firered_ctc_123").apply { mkdirs() }
            File(staleStaging, "model.int8.onnx").writeBytes(ByteArray(64))
            val staleOld = File(modelsRoot, "whisper-small-int8.old_456").apply { mkdirs() }
            File(staleOld, "old.bin").writeBytes(ByteArray(64))

            OfflineModelRegistry.purgeOrphanedStagingDirsIn(modelsRoot)
            assertFalse(staleStaging.exists())
            assertFalse(staleOld.exists())
            assertTrue(zDir.exists())
            assertTrue(fDir.exists())

            assertTrue(OfflineModelRegistry.LEGACY_MODEL_DIR_RELS.contains("models/whisper-small-int8"))
            assertTrue(OfflineModelRegistry.LEGACY_MODEL_DIR_RELS.contains("models/streaming-zipformer-zh-14m"))
            assertTrue(OfflineModelRegistry.LEGACY_MODEL_DIR_RELS.contains("models/zipformer-ctc-zh-2025"))
            assertTrue(OfflineModelRegistry.LEGACY_MODEL_DIR_RELS.contains("models/firered-asr2-ctc-zh-en"))
            assertFalse(OfflineModelRegistry.LEGACY_MODEL_DIR_RELS.contains(OfflineModelRegistry.ZIPFORMER_CTC_DIR_REL))
            assertFalse(OfflineModelRegistry.LEGACY_MODEL_DIR_RELS.contains(OfflineModelRegistry.FIRERED_CTC_DIR_REL))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun perAppLanguageMemoryDefaultsTrueAndPersistsRoundTrip() {
        assertTrue(KeyboardWanderPrefs().perAppLanguageMemory)
        val tmp = File.createTempFile("fk_per_app_lang_test", ".properties")
        try {
            tmp.writeText("schemaVersion=13\n")
            assertTrue(KeyboardWanderPrefs.loadFromFile(tmp).perAppLanguageMemory)

            val offProps = KeyboardWanderPrefs.toProperties(KeyboardWanderPrefs(perAppLanguageMemory = false))
            tmp.outputStream().use { offProps.store(it, null) }
            assertFalse(KeyboardWanderPrefs.loadFromFile(tmp).perAppLanguageMemory)

            val onProps = KeyboardWanderPrefs.toProperties(KeyboardWanderPrefs(perAppLanguageMemory = true))
            tmp.outputStream().use { onProps.store(it, null) }
            assertTrue(KeyboardWanderPrefs.loadFromFile(tmp).perAppLanguageMemory)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun hapticSoundAndVoicePunctPrefsRoundTripAndClamp() {
        val defaults = KeyboardWanderPrefs()
        assertEquals(65, defaults.hapticAmplitudePercent)
        assertEquals(KeyboardWanderPrefs.HAPTIC_WAVE_CRISP, defaults.hapticWaveformMode)
        assertEquals(KeyboardWanderPrefs.SOUND_PROFILE_SYSTEM, defaults.keySoundProfile)
        assertEquals(100, defaults.keySoundPitchPercent)
        assertFalse(defaults.voiceSpokenPunctuationEnabled)
        assertFalse(defaults.voicePunctPromptDismissed)
        assertEquals(KeyboardWanderPrefs.VOICE_PUNCT_MASK_ALL, defaults.voiceBuiltinPunctMask)

        val tmp = File.createTempFile("fk_feedback_vpunct_test", ".properties")
        try {
            val custom = KeyboardWanderPrefs(
                hapticAmplitudePercent = 90,
                hapticWaveformMode = KeyboardWanderPrefs.HAPTIC_WAVE_TACTILE_DUAL,
                keySoundProfile = KeyboardWanderPrefs.SOUND_PROFILE_MECH_BROWN,
                keySoundPitchPercent = 112,
                voiceSpokenPunctuationEnabled = true,
                voicePunctPromptDismissed = true,
                voiceBuiltinPunctMask = KeyboardWanderPrefs.VOICE_PUNCT_COMMA or KeyboardWanderPrefs.VOICE_PUNCT_NEWLINE,
            )
            val props = KeyboardWanderPrefs.toProperties(custom)
            tmp.outputStream().use { props.store(it, null) }
            val loaded = KeyboardWanderPrefs.loadFromFile(tmp)
            assertEquals(90, loaded.hapticAmplitudePercent)
            assertEquals(KeyboardWanderPrefs.HAPTIC_WAVE_TACTILE_DUAL, loaded.hapticWaveformMode)
            assertEquals(KeyboardWanderPrefs.SOUND_PROFILE_MECH_BROWN, loaded.keySoundProfile)
            assertEquals(112, loaded.keySoundPitchPercent)
            assertTrue(loaded.voiceSpokenPunctuationEnabled)
            assertTrue(loaded.voicePunctPromptDismissed)
            assertEquals(
                KeyboardWanderPrefs.VOICE_PUNCT_COMMA or KeyboardWanderPrefs.VOICE_PUNCT_NEWLINE,
                loaded.voiceBuiltinPunctMask,
            )

            // Out-of-range values clamp safely
            tmp.writeText(
                "schemaVersion=13\nhapticAmplitudePercent=999\nhapticWaveformMode=9\n" +
                    "keySoundProfile=7\nkeySoundPitchPercent=20\nvoiceBuiltinPunctMask=65535\n",
            )
            val clamped = KeyboardWanderPrefs.loadFromFile(tmp)
            assertEquals(100, clamped.hapticAmplitudePercent)
            assertEquals(2, clamped.hapticWaveformMode)
            assertEquals(4, clamped.keySoundProfile)
            assertEquals(80, clamped.keySoundPitchPercent)
            assertEquals(KeyboardWanderPrefs.VOICE_PUNCT_MASK_ALL, clamped.voiceBuiltinPunctMask)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun voicePunctGroupNormalizationAndBackupCodecPreserveWhitespaceAndNewline() {
        assertEquals(EncryptedUserDb.GROUP_VOICE_PUNCT, EncryptedUserDb.normalizeGroup("voice_punct"))
        assertEquals(EncryptedUserDb.GROUP_VOICE_PUNCT, EncryptedUserDb.normalizeGroup(" VOICE_PUNCT "))

        val snapshot = KeyboardWanderBackupCodec.BackupSnapshot(
            shortcuts = listOf(
                EncryptedUserDb.ShortcutEntry(EncryptedUserDb.GROUP_VOICE_PUNCT, "空行", "\n"),
                EncryptedUserDb.ShortcutEntry(EncryptedUserDb.GROUP_VOICE_PUNCT, "空格", " "),
                EncryptedUserDb.ShortcutEntry(EncryptedUserDb.GROUP_ZH_TW, "addr", "  台北市  "),
            ),
        )
        val encoded = KeyboardWanderBackupCodec.encodeToUtf8(snapshot)
        val decoded = KeyboardWanderBackupCodec.decodeFromUtf8(encoded)
        assertNotNull(decoded)
        assertEquals(3, decoded!!.shortcuts.size)
        assertEquals("\n", decoded.shortcuts[0].expansion)
        assertEquals(" ", decoded.shortcuts[1].expansion)
        assertEquals("台北市", decoded.shortcuts[2].expansion)
    }

    @Test
    fun oneHandedAndFloatingPrefs_defaultOff_notInDefaultFlickSlots_roundTripAndClamp() {
        val def = KeyboardWanderPrefs()
        assertEquals(KeyboardWanderPrefs.ONE_HANDED_OFF, def.oneHandedMode)
        assertEquals(KeyboardWanderPrefs.ONE_HANDED_RIGHT, def.lastOneHandedSide)
        assertEquals(80, def.oneHandedWidthPercent)
        assertFalse(def.floatingModeEnabled)
        assertEquals(78, def.floatingWidthPercent)
        assertEquals(0, def.floatingOffsetXDp)
        assertEquals(KeyboardWanderPrefs.DEFAULT_FLOATING_OFFSET_Y_DP, def.floatingOffsetYDp)
        assertFalse(def.showToolbarOneHandedIcon)
        assertFalse(def.showToolbarFloatingIcon)

        assertTrue(QuickFlickCatalog.isValidAction(QuickFlickCatalog.ACTION_ONE_HANDED))
        assertTrue(QuickFlickCatalog.isValidAction(QuickFlickCatalog.ACTION_FLOATING_MODE))
        val defaults = setOf(
            def.flickLeft, def.flickUpLeft, def.flickUp, def.flickUpRight,
            def.flickRight, def.flickDownRight, def.flickDown, def.flickDownLeft,
        )
        assertFalse(defaults.contains(QuickFlickCatalog.ACTION_ONE_HANDED))
        assertFalse(defaults.contains(QuickFlickCatalog.ACTION_FLOATING_MODE))

        val custom = def.copy(
            oneHandedMode = KeyboardWanderPrefs.ONE_HANDED_LEFT,
            lastOneHandedSide = KeyboardWanderPrefs.ONE_HANDED_LEFT,
            oneHandedWidthPercent = 76,
            floatingModeEnabled = true,
            floatingWidthPercent = 85,
            floatingOffsetXDp = -48,
            floatingOffsetYDp = 120,
            showToolbarOneHandedIcon = true,
            showToolbarFloatingIcon = true,
            flickDownLeft = QuickFlickCatalog.ACTION_ONE_HANDED,
        )
        val rt = KeyboardWanderPrefs.fromProperties(KeyboardWanderPrefs.toProperties(custom))
        assertEquals(KeyboardWanderPrefs.ONE_HANDED_LEFT, rt.oneHandedMode)
        assertEquals(KeyboardWanderPrefs.ONE_HANDED_LEFT, rt.lastOneHandedSide)
        // Turning One-Handed OFF must preserve lastOneHandedSide = LEFT
        val turnedOff = KeyboardWanderPrefs.fromProperties(
            KeyboardWanderPrefs.toProperties(custom.copy(oneHandedMode = KeyboardWanderPrefs.ONE_HANDED_OFF)),
        )
        assertEquals(KeyboardWanderPrefs.ONE_HANDED_OFF, turnedOff.oneHandedMode)
        assertEquals(KeyboardWanderPrefs.ONE_HANDED_LEFT, turnedOff.lastOneHandedSide)
        // Migrating legacy schema with oneHandedMode=LEFT and missing lastOneHandedSide preserves LEFT
        val migrated = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "23")
                setProperty("oneHandedMode", KeyboardWanderPrefs.ONE_HANDED_LEFT.toString())
            },
        )
        assertEquals(KeyboardWanderPrefs.ONE_HANDED_LEFT, migrated.lastOneHandedSide)
        assertEquals(76, rt.oneHandedWidthPercent)
        assertTrue(rt.floatingModeEnabled)
        assertEquals(85, rt.floatingWidthPercent)
        assertEquals(-48, rt.floatingOffsetXDp)
        assertEquals(120, rt.floatingOffsetYDp)
        assertTrue(rt.showToolbarOneHandedIcon)
        assertTrue(rt.showToolbarFloatingIcon)
        assertEquals(QuickFlickCatalog.ACTION_ONE_HANDED, rt.flickDownLeft)

        val clamped = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "23")
                setProperty("oneHandedMode", "99")
                setProperty("oneHandedWidthPercent", "40")
                setProperty("floatingWidthPercent", "120")
                setProperty("floatingOffsetXDp", "-9999")
                setProperty("floatingOffsetYDp", "9999")
            },
        )
        assertEquals(KeyboardWanderPrefs.ONE_HANDED_RIGHT, clamped.oneHandedMode)
        assertEquals(KeyboardWanderPrefs.ONE_HANDED_WIDTH_MIN, clamped.oneHandedWidthPercent)
        assertEquals(KeyboardWanderPrefs.FLOATING_WIDTH_MAX, clamped.floatingWidthPercent)
        assertEquals(KeyboardWanderPrefs.FLOATING_OFFSET_X_MIN_DP, clamped.floatingOffsetXDp)
        assertEquals(KeyboardWanderPrefs.FLOATING_OFFSET_Y_MAX_DP, clamped.floatingOffsetYDp)
    }

    @Test
    fun vadThresholdX100_usesResponsiveOnsetCalibration() {
        assertEquals(35, KeyboardWanderPrefs(voiceNoiseFilterLevel = 1).vadThresholdX100())
        assertEquals(45, KeyboardWanderPrefs(voiceNoiseFilterLevel = 2).vadThresholdX100())
        assertEquals(62, KeyboardWanderPrefs(voiceNoiseFilterLevel = 3).vadThresholdX100())
    }

    @Test
    fun zhuyinNeighborRepairAndInvalidAlertPrefsRoundTripAndClamp() {
        val def = KeyboardWanderPrefs()
        assertEquals(KeyboardWanderPrefs.ZHUYIN_REPAIR_CONSERVATIVE, def.zhuyinNeighborRepairLevel)
        assertTrue(def.zhuyinInvalidAlertHaptic)
        assertTrue(def.zhuyinInvalidAlertFlash)
        assertFalse(def.zhuyinInvalidAlertSound)

        val custom = def.copy(
            zhuyinNeighborRepairLevel = KeyboardWanderPrefs.ZHUYIN_REPAIR_AGGRESSIVE,
            zhuyinInvalidAlertHaptic = false,
            zhuyinInvalidAlertFlash = false,
            zhuyinInvalidAlertSound = true,
        )
        val rt = KeyboardWanderPrefs.fromProperties(KeyboardWanderPrefs.toProperties(custom))
        assertEquals(KeyboardWanderPrefs.ZHUYIN_REPAIR_AGGRESSIVE, rt.zhuyinNeighborRepairLevel)
        assertFalse(rt.zhuyinInvalidAlertHaptic)
        assertFalse(rt.zhuyinInvalidAlertFlash)
        assertTrue(rt.zhuyinInvalidAlertSound)

        val clampedHigh = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "25")
                setProperty("zhuyinNeighborRepairLevel", "99")
            },
        )
        assertEquals(KeyboardWanderPrefs.ZHUYIN_REPAIR_AGGRESSIVE, clampedHigh.zhuyinNeighborRepairLevel)

        val clampedLow = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "25")
                setProperty("zhuyinNeighborRepairLevel", "-5")
            },
        )
        assertEquals(KeyboardWanderPrefs.ZHUYIN_REPAIR_OFF, clampedLow.zhuyinNeighborRepairLevel)

        val alertWav = KeySoundSynthesizer.synthesizeInvalidAlertWav()
        assertTrue(alertWav.size > 44)
        assertEquals('R'.code.toByte(), alertWav[0])
        assertEquals('I'.code.toByte(), alertWav[1])
        assertEquals('W'.code.toByte(), alertWav[8])

        val tapWav = KeySoundSynthesizer.synthesizeOnboardingTapWav()
        assertTrue(tapWav.size > 44 + 2000)
        assertEquals('R'.code.toByte(), tapWav[0])
        assertEquals('W'.code.toByte(), tapWav[8])
        assertTrue(tapWav.drop(44).any { it.toInt() != 0 })

        val celebrateWav = KeySoundSynthesizer.synthesizeOnboardingCelebrateWav()
        assertTrue(celebrateWav.size > tapWav.size)
        assertEquals('R'.code.toByte(), celebrateWav[0])
        assertEquals('W'.code.toByte(), celebrateWav[8])
        assertTrue(celebrateWav.drop(44).any { it.toInt() != 0 })
    }

    @Test
    fun bottomOffsetDefaultIsZeroAndMigratesLegacy46ToZeroPreservingCustom() {
        assertEquals(0, KeyboardWanderPrefs().bottomOffsetDp)
        val legacyDefault = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "25")
                setProperty("bottomOffsetDp", "46")
            },
        )
        assertEquals(0, legacyDefault.bottomOffsetDp)

        val legacyCustom = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "25")
                setProperty("bottomOffsetDp", "68")
            },
        )
        assertEquals(68, legacyCustom.bottomOffsetDp)

        val v26Explicit46 = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "26")
                setProperty("bottomOffsetDp", "46")
            },
        )
        assertEquals(46, v26Explicit46.bottomOffsetDp)
    }

    @Test
    fun encryptedUserDb_buildBoostWhereAndContextualChainPairsCoverZhSylAndZhCtx() {
        val (zhWhere, zhArgs) = EncryptedUserDb.buildBoostWhere("zh", "")
        assertEquals("WHERE (ns = ? OR ns = ?)", zhWhere)
        assertEquals(listOf(EncryptedUserDb.NS_ZHUYIN, EncryptedUserDb.NS_ZH_SYL), zhArgs)

        val (ctxWhere, ctxArgs) = EncryptedUserDb.buildBoostWhere("ctx", "蔡")
        assertEquals("WHERE (ns = ? OR ns = ? OR ns = ?) AND (phrase LIKE ? ESCAPE '\\' OR reading_key LIKE ? ESCAPE '\\')", ctxWhere)
        assertEquals(
            listOf(EncryptedUserDb.NS_CTX1, EncryptedUserDb.NS_CTX2, EncryptedUserDb.NS_ZH_CTX, "%蔡%", "%蔡%"),
            ctxArgs,
        )

        val pairs = EncryptedUserDb.buildContextualChainPairs("蔡峰維", "ㄘㄞˋ|ㄈㄥ|ㄨㄟˊ")
        assertEquals(
            listOf(
                "蔡\u001fㄈㄥ" to "峰",
                "峰\u001fㄨㄟˊ" to "維",
            ),
            pairs,
        )
        // Neutral tone canonicalization + longer sentence
        val sentPairs = EncryptedUserDb.buildContextualChainPairs("我是蔡峰維", "ㄨㄛˇ|ㄕˋ|ㄘㄞˋ|ㄈㄥ|ㄨㄟˊ")
        assertEquals(4, sentPairs.size)
        assertEquals("蔡\u001fㄈㄥ" to "峰", sentPairs[2])
        assertEquals("峰\u001fㄨㄟˊ" to "維", sentPairs[3])

        // Mismatched syllable count or single char yields empty
        assertTrue(EncryptedUserDb.buildContextualChainPairs("蔡", "ㄘㄞˋ").isEmpty())
        assertTrue(EncryptedUserDb.buildContextualChainPairs("蔡峰維", "ㄘㄞˋ|ㄈㄥ").isEmpty())
    }

    @Test
    fun fkDictKind_valuesAreUniqueAndMatchRegistry() {
        val kinds = FkDictKind.ALL_DEFINED_KINDS
        assertEquals(8, kinds.size)
        assertEquals(kinds.size, kinds.values.toSet().size)
        assertEquals(1, FkDictKind.SHORTHAND)
        assertEquals(2, FkDictKind.SYMSPELL_EN)
        assertEquals(3, FkDictKind.PINYIN)
        assertEquals(4, FkDictKind.TOPIC_PACK)
        assertEquals(5, FkDictKind.DICT_PATCH)
        assertEquals(6, FkDictKind.NGRAM)
        assertEquals(7, FkDictKind.JA_KANJI)
        assertEquals(8, FkDictKind.YUE_JYUTPING)
    }

    @Test
    fun extLanguageCatalogAndPrefs_sanitizeWhitelistAndHonorFeatureFlag() {
        assertEquals(
            listOf(
                "ja_romaji",
                "ja_flick",
                "ko_2set",
                "ko_cheonjiin",
                "vi_telex",
                "vi_vni",
                "th_kedmanee",
                "id_ms",
                "tl_ph",
                "my_mm",
                "km_kh",
                "lo_la",
                "es_es",
                "fr_fr",
                "de_de",
                "pt_br",
                "it_it",
                "ru_ru",
            ),
            ExtLanguageCatalog.SUPPORTED_IDS,
        )
        assertTrue(ExtLanguageCatalog.isValidId("ja_romaji"))
        assertTrue(ExtLanguageCatalog.isValidId("ja_flick"))
        assertTrue(ExtLanguageCatalog.isValidId("ko_cheonjiin"))
        assertTrue(ExtLanguageCatalog.isValidId("vi_vni"))
        assertTrue(ExtLanguageCatalog.isValidId("id_ms"))
        assertTrue(ExtLanguageCatalog.isValidId("my_mm"))
        assertTrue(ExtLanguageCatalog.isValidId("de_de"))
        assertTrue(ExtLanguageCatalog.isValidId("fr_fr"))
        assertTrue(ExtLanguageCatalog.isValidId("ru_ru"))
        assertFalse(ExtLanguageCatalog.isValidId("unknown_lang"))
        assertEquals(
            "ja_romaji,ja_flick,ko_2set,ko_cheonjiin,vi_vni,de_de,fr_fr,ru_ru",
            ExtLanguageCatalog.sanitizeCsv(" ja_romaji , ja_flick , bogus , ko_2set , ko_cheonjiin , vi_vni , de_de , fr_fr , ru_ru , ja_romaji , "),
        )
        assertEquals("", ExtLanguageCatalog.sanitizeActiveId("th_kedmanee", listOf("ja_romaji", "ko_2set")))
        assertEquals("ko_2set", ExtLanguageCatalog.sanitizeActiveId("ko_2set", listOf("ja_romaji", "ko_2set")))

        val defaults = KeyboardWanderPrefs()
        assertEquals("", defaults.enabledExtLangsCsv)
        assertEquals("", defaults.activeExtLang)
        assertTrue(defaults.effectiveEnabledExtLangs(featureEnabled = true).isEmpty())

        val populated = KeyboardWanderPrefs(
            enabledExtLangsCsv = "vi_telex,bad,ko_2set,vi_telex",
            activeExtLang = "ko_2set",
        )
        val roundTripped = KeyboardWanderPrefs.fromProperties(KeyboardWanderPrefs.toProperties(populated))
        assertEquals("vi_telex,ko_2set", roundTripped.enabledExtLangsCsv)
        assertEquals("ko_2set", roundTripped.activeExtLang)
        assertEquals(listOf("vi_telex", "ko_2set"), roundTripped.effectiveEnabledExtLangs(featureEnabled = true))
        assertEquals("ko_2set", roundTripped.effectiveActiveExtLang(featureEnabled = true))
        assertTrue(roundTripped.effectiveEnabledExtLangs(featureEnabled = false).isEmpty())
        assertEquals("", roundTripped.effectiveActiveExtLang(featureEnabled = false))

        // Invalid activeExtLang dropped when not in enabled list
        val droppedActive = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", KeyboardWanderPrefs.CURRENT_SCHEMA_VERSION.toString())
                setProperty("enabledExtLangsCsv", "ja_romaji,evil_pack")
                setProperty("activeExtLang", "th_kedmanee")
            },
        )
        assertEquals("ja_romaji", droppedActive.enabledExtLangsCsv)
        assertEquals("", droppedActive.activeExtLang)

        // Backup codec carries sanitized ext prefs while dropping invalid IDs
        val backupBytes = KeyboardWanderBackupCodec.encodeToUtf8(
            KeyboardWanderBackupCodec.BackupSnapshot(
                prefsProperties = """
                    schemaVersion=33
                    enabledExtLangsCsv=ja_romaji,hacker_id,th_kedmanee
                    activeExtLang=th_kedmanee
                """.trimIndent(),
            ),
        )
        val decodedBackup = KeyboardWanderBackupCodec.decodeFromUtf8(backupBytes)!!
        val restoredProps = Properties().apply {
            java.io.StringReader(decodedBackup.prefsProperties).use { load(it) }
        }
        val restoredPrefs = KeyboardWanderPrefs.fromProperties(restoredProps)
        assertEquals("ja_romaji,th_kedmanee", restoredPrefs.enabledExtLangsCsv)
        assertEquals("th_kedmanee", restoredPrefs.activeExtLang)

        // Quick language capsule: default zh_tw,zh_cn,en; max 5; drops disabled ext IDs; legacy schema 33 defaults cleanly
        assertEquals(
            "zh_tw,zh_cn,en",
            ExtLanguageCatalog.sanitizeQuickCapsuleCsv("", listOf("ja_romaji")),
        )
        assertEquals(
            "zh_tw,zh_cn,en,ja_romaji,ko_2set",
            ExtLanguageCatalog.sanitizeQuickCapsuleCsv(
                "zh_tw,zh_cn,en,ja_romaji,ko_2set,de_de,fr_fr",
                listOf("ja_romaji", "ko_2set", "de_de", "fr_fr"),
            ),
        )
        assertEquals(
            "zh_tw,en,ja_romaji",
            ExtLanguageCatalog.sanitizeQuickCapsuleCsv("zh_tw,en,disabled_ext,ja_romaji,bogus", listOf("ja_romaji")),
        )
        val legacy33 = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "33")
                setProperty("enabledExtLangsCsv", "ja_romaji")
            },
        )
        assertEquals("zh_tw,zh_cn,en", legacy33.quickLangCapsuleCsv)
    }

    @Test
    fun appLocaleResolverAndPrefsSchema35_autoDetectAndFallbackCleanly() {
        // Default pref is "system" and schema 34 -> 35 migrates smoothly to "system"
        assertEquals(AppLocaleResolver.LANG_SYSTEM, KeyboardWanderPrefs().appUiLang)
        val legacy34 = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", "34")
            },
        )
        assertEquals(AppLocaleResolver.LANG_SYSTEM, legacy34.appUiLang)

        // Round-trip & invalid value sanitization
        val saved = KeyboardWanderPrefs.toProperties(KeyboardWanderPrefs(appUiLang = "ja"))
        assertEquals("ja", KeyboardWanderPrefs.fromProperties(saved).appUiLang)
        val bogus = KeyboardWanderPrefs.fromProperties(
            Properties().apply {
                setProperty("schemaVersion", KeyboardWanderPrefs.CURRENT_SCHEMA_VERSION.toString())
                setProperty("appUiLang", "xx_invalid")
            },
        )
        assertEquals(AppLocaleResolver.LANG_SYSTEM, bogus.appUiLang)

        // All 19 supported locales resolve directly when set explicitly
        assertEquals(19, AppLocaleResolver.SUPPORTED.size)
        assertEquals(18, AppLocaleResolver.BUNDLED_ASSET_SLUGS.size)
        for (meta in AppLocaleResolver.SUPPORTED) {
            assertEquals(meta.slug, AppLocaleResolver.resolveEffectiveSlug(meta.slug, emptyList()))
        }

        // System locale mapping edge cases
        assertEquals("zh-tw", AppLocaleResolver.resolveEffectiveSlug("system", listOf(java.util.Locale("zh", "TW"))))
        assertEquals("zh-tw", AppLocaleResolver.resolveEffectiveSlug("system", listOf(java.util.Locale("zh", "HK"))))
        assertEquals("zh-tw", AppLocaleResolver.resolveEffectiveSlug("system", listOf(java.util.Locale("zh", "MO"))))
        assertEquals("zh-cn", AppLocaleResolver.resolveEffectiveSlug("system", listOf(java.util.Locale("zh", "CN"))))
        assertEquals("zh-cn", AppLocaleResolver.resolveEffectiveSlug("system", listOf(java.util.Locale("zh", "SG"))))
        assertEquals("id", AppLocaleResolver.resolveEffectiveSlug("system", listOf(java.util.Locale("in", "ID"))))
        assertEquals("fil", AppLocaleResolver.resolveEffectiveSlug("system", listOf(java.util.Locale("tl", "PH"))))
        assertEquals("ja", AppLocaleResolver.resolveEffectiveSlug("system", listOf(java.util.Locale("ja", "JP"))))
        assertEquals("ko", AppLocaleResolver.resolveEffectiveSlug("system", listOf(java.util.Locale("ko", "KR"))))
        assertEquals("vi", AppLocaleResolver.resolveEffectiveSlug("system", listOf(java.util.Locale("vi", "VN"))))
        assertEquals("de", AppLocaleResolver.resolveEffectiveSlug("system", listOf(java.util.Locale("de", "DE"))))
        assertEquals("ru", AppLocaleResolver.resolveEffectiveSlug("system", listOf(java.util.Locale("ru", "RU"))))
        // Unsupported non-Chinese system locale falls back to "en" (never traps user in Chinese)
        assertEquals("en", AppLocaleResolver.resolveEffectiveSlug("system", listOf(java.util.Locale("sv", "SE"))))
        // Empty locale list defaults to "zh-tw"
        assertEquals("zh-tw", AppLocaleResolver.resolveEffectiveSlug("system", emptyList()))

        // Suggested external keyboard layout
        assertEquals("ja_romaji", AppLocaleResolver.matchingExtLangIdForSystem(listOf(java.util.Locale("ja", "JP"))))
        assertEquals("de_de", AppLocaleResolver.matchingExtLangIdForSystem(listOf(java.util.Locale("de", "DE"))))
        assertEquals(null, AppLocaleResolver.matchingExtLangIdForSystem(listOf(java.util.Locale("zh", "TW"))))
        assertEquals(null, AppLocaleResolver.matchingExtLangIdForSystem(listOf(java.util.Locale("en", "US"))))

        // AppI18n fallback chain: active -> en -> zh-tw + placeholder interpolation + cache trim + failed-load flag
        try {
            AppI18n.installForTest(
                slug = "ja",
                entries = mapOf(
                    "greet" to "こんにちは {name}",
                    "voice.cap.5" to "シーミント",
                    "flick.short.settings" to "設定",
                ),
                enFallback = mapOf("only_en" to "English Fallback"),
            )
            AppI18n.installForTest(
                slug = "fr",
                entries = mapOf("greet" to "Bonjour {name}"),
                enFallback = mapOf("only_en" to "English Fallback"),
            )
            assertEquals("Bonjour Luke", AppI18n.tf("greet", "你好 {name}", "name" to "Luke"))
            assertEquals("English Fallback", AppI18n.t("only_en", "繁中預設"))
            assertEquals("繁中預設", AppI18n.t("missing_key", "繁中預設"))
            // Precomputed QuickFlickCatalog keys avoid per-frame string interpolation
            val settingsOpt = QuickFlickCatalog.optionFor(QuickFlickCatalog.ACTION_SETTINGS)
            assertEquals("flick.short.settings", settingsOpt.shortKey)
            assertEquals("flick.title.settings", settingsOpt.titleKey)
            assertEquals("flick.desc.settings", settingsOpt.descKey)
            // Cache trim keeps active slug and drops inactive non-en packs
            assertTrue("ja" in AppI18n.cachedSlugsForTest())
            AppI18n.trimCacheExceptActive()
            assertFalse("ja" in AppI18n.cachedSlugsForTest())
            assertTrue("fr" in AppI18n.cachedSlugsForTest())
            // voiceCapsuleColorName resolves via voice.cap.* key
            AppI18n.installForTest(
                slug = "en",
                entries = mapOf(
                    "voice.cap.5" to "Breeze Mint",
                    "ext.cap.ja_flick" to "JA12",
                    "ext.cap.ko_cheonjiin" to "KO10",
                ),
            )
            assertEquals("Breeze Mint", KeyboardWanderPrefs.voiceCapsuleColorName(5))
            // resolveQuickCapsuleEntries uses localized ext.cap.* labels (P2-1)
            val enCapsules = ExtLanguageCatalog.resolveQuickCapsuleEntries(
                "zh_tw,ja_flick,ko_cheonjiin",
                listOf("ja_flick", "ko_cheonjiin"),
            )
            assertEquals(listOf("繁中", "JA12", "KO10"), enCapsules.map { it.label })
            // Failed asset load retains requestedEffectiveSlug to prevent SettingsActivity recreate loops (P3 R2-1)
            AppI18n.installForTest(
                slug = "en",
                entries = mapOf("k" to "EN"),
                prefLang = "de",
                loadFailed = true,
                requestedEffectiveSlug = "de",
            )
            assertEquals("en", AppI18n.activeSlug)
            assertEquals("de", AppI18n.requestedEffectiveSlug)
        } finally {
            AppI18n.resetForTest()
        }
        assertEquals("zh-tw", AppI18n.activeSlug)
        assertEquals("zh-tw", AppI18n.requestedEffectiveSlug)
        assertEquals("繁中預設", AppI18n.t("greet", "繁中預設"))
        assertEquals("海鹽薄荷", KeyboardWanderPrefs.voiceCapsuleColorName(5))
        val zhCapsules = ExtLanguageCatalog.resolveQuickCapsuleEntries(
            "zh_tw,ja_flick,ko_cheonjiin",
            listOf("ja_flick", "ko_cheonjiin"),
        )
        assertEquals(listOf("繁中", "日12", "天地人"), zhCapsules.map { it.label })
    }

    @Test
    fun extLanguageCatalogResolvesAll18SpeechLocalesIncludingIdMsDisambiguation() {
        assertEquals(18, ExtLanguageCatalog.SUPPORTED.size)
        val bcp47 = Regex("^[a-z]{2,3}-[A-Z]{2}$")
        for (entry in ExtLanguageCatalog.SUPPORTED) {
            assertTrue("Bad speechLocale on ${entry.id}: ${entry.speechLocale}", bcp47.matches(entry.speechLocale))
            assertEquals(entry.speechLocale, ExtLanguageCatalog.resolveSpeechLocale(entry.id, appUiLang = "zh-tw"))
        }
        assertEquals("ja-JP", ExtLanguageCatalog.resolveSpeechLocale("ja_romaji"))
        assertEquals("ja-JP", ExtLanguageCatalog.resolveSpeechLocale("ja_flick"))
        assertEquals("ko-KR", ExtLanguageCatalog.resolveSpeechLocale("ko_2set"))
        assertEquals("ko-KR", ExtLanguageCatalog.resolveSpeechLocale("ko_cheonjiin"))
        assertEquals("id-ID", ExtLanguageCatalog.resolveSpeechLocale("id_ms", appUiLang = "id"))
        assertEquals("ms-MY", ExtLanguageCatalog.resolveSpeechLocale("id_ms", appUiLang = "ms"))
        assertEquals(null, ExtLanguageCatalog.resolveSpeechLocale("", appUiLang = "zh-tw"))
        assertEquals(null, ExtLanguageCatalog.resolveSpeechLocale("bogus_id", appUiLang = "zh-tw"))
    }

    @Test
    fun backupPropsValidationAndRestoreRejectCorruptPropertiesFailClosed() {
        assertEquals(null, KeyboardWanderPrefs.validateAndParseBackupProps(""))
        assertEquals(null, KeyboardWanderPrefs.validateAndParseBackupProps("notAValidSchema=123"))
        assertEquals(null, KeyboardWanderPrefs.validateAndParseBackupProps("schemaVersion=abc"))
        assertEquals(null, KeyboardWanderPrefs.validateAndParseBackupProps("schemaVersion=0"))
        assertEquals(null, KeyboardWanderPrefs.validateAndParseBackupProps("heightPercent=110\nbad=\\uZZZZ"))
        val valid = KeyboardWanderPrefs.validateAndParseBackupProps("schemaVersion=35\nheightPercent=112")
        assertTrue(valid != null)
        assertEquals("112", valid!!.getProperty("heightPercent"))

        // F3: corrupt prefsProperties fails before touching EncryptedUserDb / Context.
        val dummySnap = KeyboardWanderBackupCodec.BackupSnapshot(
            schemaVersion = KeyboardWanderBackupCodec.SCHEMA_VERSION,
            prefsProperties = "corrupt_without_schema=true",
        )
        assertEquals(
            false,
            KeyboardWanderBackupCodec.restoreToDevice(
                context = android.content.ContextWrapper(null),
                snapshot = dummySnap,
                replaceExisting = true,
            ),
        )
    }

    @Test
    fun purgeOrphanedStagingDirsIn_preservesFreshResumeSidecarAndExplicitPackIds() {
        val root = createTempDir(prefix = "kw_staging_purge_")
        try {
            val modelsRoot = File(root, "models").apply { mkdirs() }
            val nowMs = 1_750_000_000_000L

            val freshResumeDir = File(modelsRoot, ".staging_qwen3_asr_06b").apply { mkdirs() }
            File(freshResumeDir, OfflineModelRegistry.RESUME_SIDECAR_NAME).writeText(
                """{"schemaVersion":1,"packId":"qwen3_asr_06b","updatedAtMs":${nowMs - 10_000L},"files":[{"name":"a.onnx"}]}""",
                Charsets.UTF_8,
            )

            val expiredResumeDir = File(modelsRoot, ".staging_expired").apply { mkdirs() }
            File(expiredResumeDir, OfflineModelRegistry.RESUME_SIDECAR_NAME).writeText(
                """{"schemaVersion":1,"packId":"expired","updatedAtMs":${nowMs - OfflineModelRegistry.RESUME_SIDECAR_MAX_AGE_MS - 1L},"files":[{"name":"a.onnx"}]}""",
                Charsets.UTF_8,
            )

            val badJsonDir = File(modelsRoot, ".staging_badjson").apply { mkdirs() }
            File(badJsonDir, OfflineModelRegistry.RESUME_SIDECAR_NAME).writeText("{not-json", Charsets.UTF_8)

            val legacyTsDir = File(modelsRoot, ".staging_x_asr_zh_en_12345").apply { mkdirs() }
            val explicitPreserveDir = File(modelsRoot, ".staging_x_asr_zh_en").apply { mkdirs() }
            val oldBackupDir = File(modelsRoot, "qwen3-asr.old_999").apply { mkdirs() }

            OfflineModelRegistry.purgeOrphanedStagingDirsIn(
                modelsRoot = modelsRoot,
                preservePackIds = setOf("x_asr_zh_en"),
                nowMs = nowMs,
            )
            assertTrue(freshResumeDir.exists())
            assertTrue(explicitPreserveDir.exists())
            assertFalse(expiredResumeDir.exists())
            assertFalse(badJsonDir.exists())
            assertFalse(legacyTsDir.exists())
            assertFalse(oldBackupDir.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun encryptedUserDbFileStamp_detectsSameSecondMtimeSizeAndJournalChanges() {
        val dir = createTempDir(prefix = "kw_dbstamp_")
        try {
            val dbFile = File(dir, "fk_user.db")
            dbFile.writeBytes(ByteArray(128) { 1 })
            val baseTimeMs = 1_750_000_000_000L
            java.nio.file.Files.setLastModifiedTime(
                dbFile.toPath(),
                java.nio.file.attribute.FileTime.from(java.time.Instant.ofEpochMilli(baseTimeMs).plusNanos(111_000L)),
            )
            val s1 = EncryptedUserDb.dbStampForDir(dir)

            // Same second, different nanoseconds
            java.nio.file.Files.setLastModifiedTime(
                dbFile.toPath(),
                java.nio.file.attribute.FileTime.from(java.time.Instant.ofEpochMilli(baseTimeMs).plusNanos(222_000L)),
            )
            val s2 = EncryptedUserDb.dbStampForDir(dir)
            assertTrue(s1 != s2)
            assertTrue(s1.toCompactHash() != s2.toCompactHash())

            // Size change
            dbFile.writeBytes(ByteArray(192) { 2 })
            val s3 = EncryptedUserDb.dbStampForDir(dir)
            assertTrue(s2 != s3)

            // -journal creation/change
            val journalFile = File(dir, "fk_user.db-journal")
            journalFile.writeBytes(ByteArray(32) { 9 })
            val s4 = EncryptedUserDb.dbStampForDir(dir)
            assertTrue(s3 != s4)
            assertTrue(s3.toCompactHash() != s4.toCompactHash())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun backupPasswordCharArrayToUtf8Bytes_matchesStringUtf8AndZerosBuffer() {
        val sample = "Pw密碼🔐!"
        val chars = sample.toCharArray()
        val byteBuf = Charsets.UTF_8.encode(java.nio.CharBuffer.wrap(chars))
        chars.fill('\u0000')
        val out = ByteArray(byteBuf.remaining())
        byteBuf.get(out)
        if (byteBuf.hasArray()) byteBuf.array().fill(0)

        assertTrue(sample.toByteArray(Charsets.UTF_8).contentEquals(out))
        assertTrue(chars.all { it == '\u0000' })
        out.fill(0)
        assertTrue(out.all { it == 0.toByte() })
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

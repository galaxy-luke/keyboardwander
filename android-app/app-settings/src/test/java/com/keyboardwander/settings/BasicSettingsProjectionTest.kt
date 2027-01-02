package com.keyboardwander.settings

import android.content.SharedPreferences
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.ThemeCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BasicSettingsProjectionTest {

    private val allReadyVoice = VoiceAvailability(
        zipformerCtcInstalled = true,
        fireRedCtcInstalled = true,
        speechServiceReady = true,
    )

    @Test
    fun basicSettingsProjection_containsZeroAndroidImports() {
        val candidates = listOf(
            File("src/main/java/com/keyboardwander/settings/BasicSettingsProjection.kt"),
            File("app-settings/src/main/java/com/keyboardwander/settings/BasicSettingsProjection.kt"),
            File("android-app/app-settings/src/main/java/com/keyboardwander/settings/BasicSettingsProjection.kt"),
        )
        val sourceFile = candidates.firstOrNull { it.isFile }
        assertNotNull(
            "BasicSettingsProjection.kt not found from user.dir=${System.getProperty("user.dir")}",
            sourceFile,
        )
        val source = sourceFile!!.readText()
        assertFalse(
            "BasicSettingsProjection.kt must have ZERO `import android.` references!",
            source.contains("import android."),
        )
    }

    @Test
    fun heightTiers_projectAndRevertFieldLevelWithoutTouchingUnrelatedPrefs() {
        val base = KeyboardWanderPrefs(
            heightPercent = 107,
            bottomOffsetDp = 72,
            sideMarginLeftDp = 18,
            recentEmojisCsv = "😀,🎉,🔥",
        )
        val customView = BasicSettingsProjection.project(base, 1, allReadyVoice)
        assertNull(customView.selectedHeightTier)
        assertEquals("進階自訂（107%）", customView.heightCustomBadge)
        assertTrue(customView.hasOneHandedMargin)
        assertEquals("已啟用單手邊距", customView.liveResizeSubtitle)

        val mut = BasicSettingsProjection.applyAction(
            prefs = base,
            preferredOfflineVoiceMode = 1,
            voiceAvailability = allReadyVoice,
            action = BasicAction.SelectHeightTier(HeightTier.HIGH),
        )
        assertNull(mut.blockedMessage)
        assertNotNull(mut.revertPrefs)
        assertNotNull(mut.undoLabel)

        val updated = mut.applyToPrefs(base)
        assertEquals(116, updated.heightPercent)
        assertEquals(72, updated.bottomOffsetDp)
        assertEquals(18, updated.sideMarginLeftDp)
        assertEquals("😀,🎉,🔥", updated.recentEmojisCsv)

        val updatedView = BasicSettingsProjection.project(updated, 1, allReadyVoice)
        assertEquals(HeightTier.HIGH, updatedView.selectedHeightTier)
        assertNull(updatedView.heightCustomBadge)

        // Simulate :ime updating recentEmojisCsv before user clicks Undo
        val afterImeEmoji = updated.copy(recentEmojisCsv = "😀,🎉,🔥,🚀")
        val reverted = mut.revertPrefs!!.invoke(afterImeEmoji)
        assertEquals(107, reverted.heightPercent)
        assertEquals("😀,🎉,🔥,🚀", reverted.recentEmojisCsv)

        // Switching between standard tiers produces no undo banner
        val stdToLow = BasicSettingsProjection.applyAction(
            prefs = KeyboardWanderPrefs(heightPercent = 88),
            preferredOfflineVoiceMode = 1,
            voiceAvailability = allReadyVoice,
            action = BasicAction.SelectHeightTier(HeightTier.STANDARD),
        )
        assertNull(stdToLow.revertPrefs)
        assertEquals(100, stdToLow.applyToPrefs(KeyboardWanderPrefs(heightPercent = 88)).heightPercent)
    }

    @Test
    fun fontTiers_projectAndRevertFieldLevelWithoutTouchingUnrelatedPrefs() {
        val base = KeyboardWanderPrefs(
            fontScalePercent = 112,
            candidateFontSp = 26,
            recentEmojisCsv = "❤️,👍",
        )
        val customView = BasicSettingsProjection.project(base, 1, allReadyVoice)
        assertNull(customView.selectedFontTier)
        assertEquals("進階自訂（112% · 26sp）", customView.fontCustomBadge)

        // Partial mismatch (only candidateFontSp differs) is still treated as custom
        val partialCustom = BasicSettingsProjection.project(
            KeyboardWanderPrefs(fontScalePercent = 115, candidateFontSp = 22),
            1,
            allReadyVoice,
        )
        assertNull(partialCustom.selectedFontTier)
        assertEquals("進階自訂（115% · 22sp）", partialCustom.fontCustomBadge)

        val mut = BasicSettingsProjection.applyAction(
            prefs = base,
            preferredOfflineVoiceMode = 1,
            voiceAvailability = allReadyVoice,
            action = BasicAction.SelectFontTier(FontTier.LARGE),
        )
        assertNotNull(mut.revertPrefs)
        val updated = mut.applyToPrefs(base)
        assertEquals(115, updated.fontScalePercent)
        assertEquals(24, updated.candidateFontSp)
        assertEquals("❤️,👍", updated.recentEmojisCsv)

        val updatedView = BasicSettingsProjection.project(updated, 1, allReadyVoice)
        assertEquals(FontTier.LARGE, updatedView.selectedFontTier)
        assertNull(updatedView.fontCustomBadge)

        val afterImeChange = updated.copy(recentEmojisCsv = "❤️,👍,✨")
        val reverted = mut.revertPrefs!!.invoke(afterImeChange)
        assertEquals(112, reverted.fontScalePercent)
        assertEquals(26, reverted.candidateFontSp)
        assertEquals("❤️,👍,✨", reverted.recentEmojisCsv)

        // Standard -> Extra Large requires no undo
        val stdToXl = BasicSettingsProjection.applyAction(
            prefs = KeyboardWanderPrefs(fontScalePercent = 100, candidateFontSp = 20),
            preferredOfflineVoiceMode = 1,
            voiceAvailability = allReadyVoice,
            action = BasicAction.SelectFontTier(FontTier.EXTRA_LARGE),
        )
        assertNull(stdToXl.revertPrefs)
        val xlPrefs = stdToXl.applyToPrefs(KeyboardWanderPrefs())
        assertEquals(130, xlPrefs.fontScalePercent)
        assertEquals(28, xlPrefs.candidateFontSp)
    }

    @Test
    fun themes_featuredSixAndSystemAutoVs20AdvancedThemes() {
        assertEquals(6, ThemeCatalog.FEATURED_THEME_IDS.size)

        val autoView = BasicSettingsProjection.project(
            KeyboardWanderPrefs(themeId = ThemeCatalog.SYSTEM_AUTO_ID),
            1,
            allReadyVoice,
        )
        assertTrue(autoView.isFollowSystemTheme)
        assertNull(autoView.selectedFeaturedThemeId)
        assertNull(autoView.advancedThemePreview)

        for (featuredId in ThemeCatalog.FEATURED_THEME_IDS) {
            val view = BasicSettingsProjection.project(
                KeyboardWanderPrefs(themeId = featuredId),
                1,
                allReadyVoice,
            )
            assertFalse(view.isFollowSystemTheme)
            assertEquals(featuredId, view.selectedFeaturedThemeId)
            assertNull(view.advancedThemePreview)
        }

        val nonFeatured = ThemeCatalog.all.filter { it.id !in ThemeCatalog.FEATURED_THEME_IDS }
        assertEquals(20, nonFeatured.size)

        val advTheme = nonFeatured.first()
        val advPrefs = KeyboardWanderPrefs(themeId = advTheme.id, recentEmojisCsv = "🌙")
        val advView = BasicSettingsProjection.project(advPrefs, 1, allReadyVoice)
        assertFalse(advView.isFollowSystemTheme)
        assertNull(advView.selectedFeaturedThemeId)
        assertNotNull(advView.advancedThemePreview)
        assertEquals(advTheme.displayName, advView.advancedThemePreview!!.displayName)
        assertEquals(3, advView.advancedThemePreview!!.swatchColors.size)

        val mut = BasicSettingsProjection.applyAction(
            prefs = advPrefs,
            preferredOfflineVoiceMode = 1,
            voiceAvailability = allReadyVoice,
            action = BasicAction.SelectTheme("oled_black"),
        )
        assertNotNull(mut.revertPrefs)
        val updated = mut.applyToPrefs(advPrefs)
        assertEquals("oled_black", updated.themeId)

        val reverted = mut.revertPrefs!!.invoke(updated.copy(recentEmojisCsv = "🌙,⭐"))
        assertEquals(advTheme.id, reverted.themeId)
        assertEquals("🌙,⭐", reverted.recentEmojisCsv)
    }

    @Test
    fun zhInputModes_basic4WayVsAdvanced256AndShorthand() {
        for (basicMode in BasicSettingsProjection.BASIC_ZH_MODES) {
            val view = BasicSettingsProjection.project(
                KeyboardWanderPrefs(zhInputMode = basicMode),
                1,
                allReadyVoice,
            )
            assertEquals(basicMode, view.selectedBasicZhMode)
            assertNull(view.zhModeAdvancedBadge)
        }

        for (advMode in BasicSettingsProjection.ADVANCED_ZH_MODES) {
            val prefs = KeyboardWanderPrefs(zhInputMode = advMode, recentEmojisCsv = "🇹🇼")
            val view = BasicSettingsProjection.project(prefs, 1, allReadyVoice)
            assertNull(view.selectedBasicZhMode)
            assertNotNull(view.zhModeAdvancedBadge)

            val mut = BasicSettingsProjection.applyAction(
                prefs = prefs,
                preferredOfflineVoiceMode = 1,
                voiceAvailability = allReadyVoice,
                action = BasicAction.SelectZhInputMode(KeyboardWanderPrefs.ZH_MODE_DAQIAN_41),
            )
            assertNotNull(mut.revertPrefs)
            val updated = mut.applyToPrefs(prefs)
            assertEquals(KeyboardWanderPrefs.ZH_MODE_DAQIAN_41, updated.zhInputMode)

            val reverted = mut.revertPrefs!!.invoke(updated.copy(recentEmojisCsv = "🇹🇼,🧋"))
            assertEquals(advMode, reverted.zhInputMode)
            assertEquals("🇹🇼,🧋", reverted.recentEmojisCsv)
        }

        val shorthandMut = BasicSettingsProjection.applyAction(
            prefs = KeyboardWanderPrefs(zhuyinShorthandEnabled = true),
            preferredOfflineVoiceMode = 1,
            voiceAvailability = allReadyVoice,
            action = BasicAction.SetZhuyinShorthand(false),
        )
        assertNull(shorthandMut.revertPrefs)
        assertFalse(shorthandMut.applyToPrefs(KeyboardWanderPrefs()).zhuyinShorthandEnabled)
    }

    @Test
    fun smartAssist_four2BitCombinationsAndMasterBarRestoration() {
        // 1) Both ON
        val bothOn = BasicSettingsProjection.project(
            KeyboardWanderPrefs(zhNextWordPredictions = true, englishSuggestionsEnabled = true),
            1,
            allReadyVoice,
        )
        assertTrue(bothOn.smartAssistChecked)
        assertNull(bothOn.smartAssistPartialBadge)
        assertNull(bothOn.smartAssistHiddenBadge)

        // 2) Both OFF
        val bothOff = BasicSettingsProjection.project(
            KeyboardWanderPrefs(zhNextWordPredictions = false, englishSuggestionsEnabled = false),
            1,
            allReadyVoice,
        )
        assertFalse(bothOff.smartAssistChecked)
        assertNull(bothOff.smartAssistPartialBadge)

        // 3) Zh ONLY (true, false)
        val zhOnlyPrefs = KeyboardWanderPrefs(
            zhNextWordPredictions = true,
            englishSuggestionsEnabled = false,
            englishAutoCorrect = false,
            recentEmojisCsv = "😊",
        )
        val zhOnlyView = BasicSettingsProjection.project(zhOnlyPrefs, 1, allReadyVoice)
        assertTrue(zhOnlyView.smartAssistChecked)
        assertEquals("進階自訂（僅開中文）", zhOnlyView.smartAssistPartialBadge)

        val turnOffFromZhOnly = BasicSettingsProjection.applyAction(
            zhOnlyPrefs,
            1,
            allReadyVoice,
            BasicAction.SetSmartAssist(false),
        )
        assertNotNull(turnOffFromZhOnly.revertPrefs)
        val afterOff = turnOffFromZhOnly.applyToPrefs(zhOnlyPrefs)
        assertFalse(afterOff.zhNextWordPredictions)
        assertFalse(afterOff.englishSuggestionsEnabled)
        assertFalse(afterOff.englishAutoCorrect)
        val revertedZhOnly = turnOffFromZhOnly.revertPrefs!!.invoke(afterOff.copy(recentEmojisCsv = "😊,🙏"))
        assertTrue(revertedZhOnly.zhNextWordPredictions)
        assertFalse(revertedZhOnly.englishSuggestionsEnabled)
        assertEquals("😊,🙏", revertedZhOnly.recentEmojisCsv)

        // 4) En ONLY (false, true)
        val enOnlyPrefs = KeyboardWanderPrefs(
            zhNextWordPredictions = false,
            englishSuggestionsEnabled = true,
        )
        val enOnlyView = BasicSettingsProjection.project(enOnlyPrefs, 1, allReadyVoice)
        assertTrue(enOnlyView.smartAssistChecked)
        assertEquals("進階自訂（僅開英文）", enOnlyView.smartAssistPartialBadge)

        val turnOnFromEnOnly = BasicSettingsProjection.applyAction(
            enOnlyPrefs,
            1,
            allReadyVoice,
            BasicAction.SetSmartAssist(true),
        )
        assertNotNull(turnOnFromEnOnly.revertPrefs)
        val afterOn = turnOnFromEnOnly.applyToPrefs(enOnlyPrefs)
        assertTrue(afterOn.zhNextWordPredictions)
        assertTrue(afterOn.englishSuggestionsEnabled)
        val revertedEnOnly = turnOnFromEnOnly.revertPrefs!!.invoke(afterOn)
        assertFalse(revertedEnOnly.zhNextWordPredictions)
        assertTrue(revertedEnOnly.englishSuggestionsEnabled)

        // 5) Hidden candidate bar & hidden toolbar restoration
        val hiddenBarsPrefs = KeyboardWanderPrefs(
            showCandidateBar = false,
            candidateAutoCollapse = false,
            zhNextWordPredictions = true,
            englishSuggestionsEnabled = false,
            showTopToolbar = false,
            toolbarAutoCollapse = false,
        )
        val hiddenView = BasicSettingsProjection.project(hiddenBarsPrefs, 1, allReadyVoice)
        assertFalse(hiddenView.candidateAutoCollapseChecked)
        assertEquals("進階已完全隱藏", hiddenView.candidateBarHiddenBadge)
        assertFalse(hiddenView.smartAssistChecked)
        assertEquals("進階自訂（僅開中文）", hiddenView.smartAssistPartialBadge)
        assertEquals("進階已完全隱藏", hiddenView.smartAssistHiddenBadge)
        assertFalse(hiddenView.toolbarAutoCollapseChecked)
        assertEquals("進階已隱藏工具列", hiddenView.toolbarHiddenBadge)

        val restoreCandMut = BasicSettingsProjection.applyAction(
            hiddenBarsPrefs,
            1,
            allReadyVoice,
            BasicAction.SetCandidateAutoCollapse(true),
        )
        assertNotNull(restoreCandMut.revertPrefs)
        val restoredCand = restoreCandMut.applyToPrefs(hiddenBarsPrefs)
        assertTrue(restoredCand.showCandidateBar)
        assertTrue(restoredCand.candidateAutoCollapse)
        val revertedCand = restoreCandMut.revertPrefs!!.invoke(restoredCand)
        assertFalse(revertedCand.showCandidateBar)
        assertFalse(revertedCand.candidateAutoCollapse)

        val restoreToolbarMut = BasicSettingsProjection.applyAction(
            hiddenBarsPrefs,
            1,
            allReadyVoice,
            BasicAction.SetToolbarAutoCollapse(true),
        )
        assertNotNull(restoreToolbarMut.revertPrefs)
        val restoredToolbar = restoreToolbarMut.applyToPrefs(hiddenBarsPrefs)
        assertTrue(restoredToolbar.showTopToolbar)
        assertTrue(restoredToolbar.toolbarAutoCollapse)
        val revertedToolbar = restoreToolbarMut.revertPrefs!!.invoke(restoredToolbar)
        assertFalse(revertedToolbar.showTopToolbar)
        assertFalse(revertedToolbar.toolbarAutoCollapse)
    }

    @Test
    fun voiceProjectionAndActions_twoOfflineModelsGoogleDimAndGuardRails() {
        // Guard: Google unavailable -> blocked, voiceEngineMode unchanged
        val noGoogle = VoiceAvailability(
            zipformerCtcInstalled = true,
            fireRedCtcInstalled = false,
            speechServiceReady = false,
        )
        val zipformerPrefs = KeyboardWanderPrefs(voiceEngineMode = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC)
        val blockedGoogle = BasicSettingsProjection.applyAction(
            zipformerPrefs,
            KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
            noGoogle,
            BasicAction.SelectVoiceSource(VoiceSource.GOOGLE),
        )
        assertNotNull(blockedGoogle.blockedMessage)
        assertEquals(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC, blockedGoogle.applyToPrefs(zipformerPrefs).voiceEngineMode)

        // Guard: 0 offline models -> switching to Offline blocked, remains VOICE_GOOGLE_SYSTEM
        val zeroModelsWithGoogle = VoiceAvailability(
            zipformerCtcInstalled = false,
            fireRedCtcInstalled = false,
            speechServiceReady = true,
        )
        val googlePrefs = KeyboardWanderPrefs(voiceEngineMode = KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM)
        val blockedOffline = BasicSettingsProjection.applyAction(
            googlePrefs,
            KeyboardWanderPrefs.VOICE_FIRERED_CTC,
            zeroModelsWithGoogle,
            BasicAction.SelectVoiceSource(VoiceSource.OFFLINE),
        )
        assertNotNull(blockedOffline.blockedMessage)
        assertEquals(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM, blockedOffline.applyToPrefs(googlePrefs).voiceEngineMode)

        // Google active dims offline packs without hiding, and preserves preferredOfflineVoiceMode (FireRed)
        val switchGoogle = BasicSettingsProjection.applyAction(
            KeyboardWanderPrefs(voiceEngineMode = KeyboardWanderPrefs.VOICE_FIRERED_CTC),
            KeyboardWanderPrefs.VOICE_FIRERED_CTC,
            allReadyVoice,
            BasicAction.SelectVoiceSource(VoiceSource.GOOGLE),
        )
        assertNull(switchGoogle.blockedMessage)
        assertEquals(KeyboardWanderPrefs.VOICE_FIRERED_CTC, switchGoogle.nextPreferredOfflineVoiceMode)
        val nowGoogle = switchGoogle.applyToPrefs(zipformerPrefs)
        assertEquals(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM, nowGoogle.voiceEngineMode)
        val googleView = BasicSettingsProjection.project(
            nowGoogle,
            switchGoogle.nextPreferredOfflineVoiceMode,
            allReadyVoice,
        )
        assertEquals(VoiceSource.GOOGLE, googleView.voiceSource)
        assertTrue(googleView.isGoogleVoiceActive)
        assertTrue(googleView.offlinePacksDimmed)

        // Switching back to Offline restores preferredOfflineVoiceMode (FireRedASR2-CTC)
        val switchBackOffline = BasicSettingsProjection.applyAction(
            nowGoogle,
            KeyboardWanderPrefs.VOICE_FIRERED_CTC,
            allReadyVoice,
            BasicAction.SelectVoiceSource(VoiceSource.OFFLINE),
        )
        assertNull(switchBackOffline.blockedMessage)
        assertEquals(KeyboardWanderPrefs.VOICE_FIRERED_CTC, switchBackOffline.applyToPrefs(nowGoogle).voiceEngineMode)

        // Selecting Zipformer-CTC 2025 (mode 1) works cleanly
        val selectZipformer = BasicSettingsProjection.applyAction(
            KeyboardWanderPrefs(voiceEngineMode = KeyboardWanderPrefs.VOICE_FIRERED_CTC),
            KeyboardWanderPrefs.VOICE_FIRERED_CTC,
            allReadyVoice,
            BasicAction.SelectOfflineVoicePack(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC),
        )
        assertNull(selectZipformer.blockedMessage)
        assertEquals(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC, selectZipformer.nextPreferredOfflineVoiceMode)
        val afterZipformer = selectZipformer.applyToPrefs(zipformerPrefs)
        val zipformerView = BasicSettingsProjection.project(afterZipformer, selectZipformer.nextPreferredOfflineVoiceMode, allReadyVoice)
        assertTrue(zipformerView.zipformerCtcSelected)
        assertFalse(zipformerView.fireRedCtcSelected)
        assertFalse(zipformerView.isGoogleVoiceActive)
        assertEquals(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC, zipformerView.activeOfflineVoiceMode)

        // Switching to Google and back preserves VOICE_ZIPFORMER_CTC preference
        val toGoogle = BasicSettingsProjection.applyAction(
            afterZipformer,
            selectZipformer.nextPreferredOfflineVoiceMode,
            allReadyVoice,
            BasicAction.SelectVoiceSource(VoiceSource.GOOGLE),
        )
        assertEquals(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC, toGoogle.nextPreferredOfflineVoiceMode)
        val googleFromZipformer = toGoogle.applyToPrefs(afterZipformer)
        val backOffline = BasicSettingsProjection.applyAction(
            googleFromZipformer,
            toGoogle.nextPreferredOfflineVoiceMode,
            allReadyVoice,
            BasicAction.SelectVoiceSource(VoiceSource.OFFLINE),
        )
        assertEquals(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC, backOffline.applyToPrefs(googleFromZipformer).voiceEngineMode)
    }

    @Test
    fun resolveDeepLink_allSixBranchesAndPriorityOrder() {
        // 1) Clipboard always wins priority and routes to Tab 1 gestures/clipboard
        val clipboardWins = BasicSettingsProjection.resolveDeepLink(
            scrollToClipboard = true,
            scrollToTranslate = true,
            missingTranslateLangs = listOf("zh"),
            scrollToVoice = true,
            anyVoiceModelReady = false,
            scrollToHandwriting = true,
        )
        assertEquals(
            DeepLinkTarget(1, DeepLinkAnchor.ADV_GESTURES_CLIPBOARD, "gestures", "clipboard"),
            clipboardWins,
        )

        // 2) Translate missing only {zh, en, ja, ko} -> Tab 0 Card 6 (and beats voice/handwriting)
        val txBasicFour = BasicSettingsProjection.resolveDeepLink(
            scrollToClipboard = false,
            scrollToTranslate = true,
            missingTranslateLangs = listOf("ja", "ko"),
            scrollToVoice = true,
            anyVoiceModelReady = false,
            scrollToHandwriting = true,
        )
        assertEquals(
            DeepLinkTarget(0, DeepLinkAnchor.BASIC_CARD_6_TRANSLATE, null, "translate"),
            txBasicFour,
        )

        // 3) Translate with empty missingLangs -> Tab 1 offline_ai/translate
        val txEmpty = BasicSettingsProjection.resolveDeepLink(
            scrollToClipboard = false,
            scrollToTranslate = true,
            missingTranslateLangs = emptyList(),
            scrollToVoice = false,
            anyVoiceModelReady = false,
            scrollToHandwriting = false,
        )
        assertEquals(
            DeepLinkTarget(1, DeepLinkAnchor.ADV_OFFLINE_AI_TRANSLATE, "offline_ai", "translate"),
            txEmpty,
        )

        // 4) Translate with non-basic language (e.g. th) -> Tab 1 offline_ai/translate
        val txThai = BasicSettingsProjection.resolveDeepLink(
            scrollToClipboard = false,
            scrollToTranslate = true,
            missingTranslateLangs = listOf("zh", "th"),
            scrollToVoice = false,
            anyVoiceModelReady = false,
            scrollToHandwriting = false,
        )
        assertEquals(
            DeepLinkTarget(1, DeepLinkAnchor.ADV_OFFLINE_AI_TRANSLATE, "offline_ai", "translate"),
            txThai,
        )

        // 5) Voice when !anyVoiceModelReady -> Tab 0 Card 5 (and beats handwriting)
        val voiceNotReady = BasicSettingsProjection.resolveDeepLink(
            scrollToClipboard = false,
            scrollToTranslate = false,
            missingTranslateLangs = emptyList(),
            scrollToVoice = true,
            anyVoiceModelReady = false,
            scrollToHandwriting = true,
        )
        assertEquals(
            DeepLinkTarget(0, DeepLinkAnchor.BASIC_CARD_5_VOICE, null, "voice"),
            voiceNotReady,
        )

        // 6) Voice when anyVoiceModelReady -> Tab 1 offline_ai/voice
        val voiceReady = BasicSettingsProjection.resolveDeepLink(
            scrollToClipboard = false,
            scrollToTranslate = false,
            missingTranslateLangs = emptyList(),
            scrollToVoice = true,
            anyVoiceModelReady = true,
            scrollToHandwriting = false,
        )
        assertEquals(
            DeepLinkTarget(1, DeepLinkAnchor.ADV_OFFLINE_AI_VOICE, "offline_ai", "voice"),
            voiceReady,
        )

        // 7) Handwriting -> always Tab 0 Card 5
        val hw = BasicSettingsProjection.resolveDeepLink(
            scrollToClipboard = false,
            scrollToTranslate = false,
            missingTranslateLangs = emptyList(),
            scrollToVoice = false,
            anyVoiceModelReady = true,
            scrollToHandwriting = true,
        )
        assertEquals(
            DeepLinkTarget(0, DeepLinkAnchor.BASIC_CARD_5_HANDWRITING, null, "handwriting"),
            hw,
        )

        // 8) None -> null
        assertNull(
            BasicSettingsProjection.resolveDeepLink(
                scrollToClipboard = false,
                scrollToTranslate = false,
                missingTranslateLangs = emptyList(),
                scrollToVoice = false,
                anyVoiceModelReady = false,
                scrollToHandwriting = false,
            ),
        )
    }

    @Test
    fun voiceFallbackPriority_andSelectOfflineGuardRails_andOutOfRangeSanitize() {
        assertEquals(
            KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
            BasicSettingsProjection.sanitizeOfflineVoiceMode(0),
        )
        assertEquals(
            KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
            BasicSettingsProjection.sanitizeOfflineVoiceMode(2),
        )
        assertEquals(
            KeyboardWanderPrefs.VOICE_TINYASR,
            BasicSettingsProjection.sanitizeOfflineVoiceMode(KeyboardWanderPrefs.VOICE_TINYASR),
        )
        assertEquals(
            KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
            BasicSettingsProjection.sanitizeOfflineVoiceMode(6),
        )
        assertEquals(
            KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
            BasicSettingsProjection.sanitizeOfflineVoiceMode(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM),
        )
        assertEquals(
            KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
            BasicSettingsProjection.sanitizeOfflineVoiceMode(-1),
        )

        val googlePrefs = KeyboardWanderPrefs(voiceEngineMode = KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM)
        val onlyFireRed = VoiceAvailability(
            zipformerCtcInstalled = false,
            fireRedCtcInstalled = true,
            speechServiceReady = true,
        )
        val fallbackToFireRed = BasicSettingsProjection.applyAction(
            prefs = googlePrefs,
            preferredOfflineVoiceMode = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
            voiceAvailability = onlyFireRed,
            action = BasicAction.SelectVoiceSource(VoiceSource.OFFLINE),
        )
        assertNull(fallbackToFireRed.blockedMessage)
        assertEquals(KeyboardWanderPrefs.VOICE_FIRERED_CTC, fallbackToFireRed.applyToPrefs(googlePrefs).voiceEngineMode)

        val onlyZipformer = VoiceAvailability(
            zipformerCtcInstalled = true,
            fireRedCtcInstalled = false,
            speechServiceReady = true,
        )
        val fallbackToZipformer = BasicSettingsProjection.applyAction(
            prefs = googlePrefs,
            preferredOfflineVoiceMode = KeyboardWanderPrefs.VOICE_FIRERED_CTC,
            voiceAvailability = onlyZipformer,
            action = BasicAction.SelectVoiceSource(VoiceSource.OFFLINE),
        )
        assertEquals(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC, fallbackToZipformer.applyToPrefs(googlePrefs).voiceEngineMode)

        val blockedUninstalled = BasicSettingsProjection.applyAction(
            prefs = googlePrefs,
            preferredOfflineVoiceMode = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
            voiceAvailability = onlyZipformer,
            action = BasicAction.SelectOfflineVoicePack(KeyboardWanderPrefs.VOICE_FIRERED_CTC),
        )
        assertNotNull(blockedUninstalled.blockedMessage)

        val blockedRemovedMode = BasicSettingsProjection.applyAction(
            prefs = googlePrefs,
            preferredOfflineVoiceMode = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
            voiceAvailability = allReadyVoice,
            action = BasicAction.SelectOfflineVoicePack(5),
        )
        assertNotNull(blockedRemovedMode.blockedMessage)

        val blockedGoogleId = BasicSettingsProjection.applyAction(
            prefs = googlePrefs,
            preferredOfflineVoiceMode = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
            voiceAvailability = allReadyVoice,
            action = BasicAction.SelectOfflineVoicePack(KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM),
        )
        assertNotNull(blockedGoogleId.blockedMessage)

        val blockedInvalidId = BasicSettingsProjection.applyAction(
            prefs = googlePrefs,
            preferredOfflineVoiceMode = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
            voiceAvailability = allReadyVoice,
            action = BasicAction.SelectOfflineVoicePack(99),
        )
        assertNotNull(blockedInvalidId.blockedMessage)

        val directFromGoogle = BasicSettingsProjection.applyAction(
            prefs = googlePrefs,
            preferredOfflineVoiceMode = KeyboardWanderPrefs.VOICE_FIRERED_CTC,
            voiceAvailability = onlyZipformer,
            action = BasicAction.SelectOfflineVoicePack(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC),
        )
        assertNull(directFromGoogle.blockedMessage)
        assertEquals(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC, directFromGoogle.applyToPrefs(googlePrefs).voiceEngineMode)
        assertEquals(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC, directFromGoogle.nextPreferredOfflineVoiceMode)
    }

    @Test
    fun settingsUiStore_migratesLegacyPreferredOfflineVoiceModesToZipformerOrFireRed() {
        for (legacy in listOf(2, 5, 99)) {
            val sp = InMemorySharedPreferences().apply {
                putIntDirect(SettingsUiStore.KEY_PREFERRED_OFFLINE_VOICE_MODE, legacy)
            }
            val store = SettingsUiStore(sp)
            assertEquals(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC, store.readPreferredOfflineVoiceMode())
            assertEquals(
                SettingsUiStore.CURRENT_UI_SCHEMA_VERSION,
                sp.getInt(SettingsUiStore.KEY_UI_SCHEMA_VERSION, 0),
            )
        }

        val spFireRed = InMemorySharedPreferences().apply {
            putIntDirect(SettingsUiStore.KEY_PREFERRED_OFFLINE_VOICE_MODE, 3)
        }
        assertEquals(KeyboardWanderPrefs.VOICE_FIRERED_CTC, SettingsUiStore(spFireRed).readPreferredOfflineVoiceMode())
    }

    @Test
    fun hapticAndSoundTiers_projectCustomBadgesAndRevertFieldLevel() {
        val customHaptic = KeyboardWanderPrefs(
            hapticEnabled = true,
            hapticDurationMs = 19,
            hapticAmplitudePercent = 82,
            hapticWaveformMode = KeyboardWanderPrefs.HAPTIC_WAVE_SOFT,
            keySoundEnabled = true,
            keySoundProfile = KeyboardWanderPrefs.SOUND_PROFILE_MECH_RED,
            keySoundVolume = 60,
            keySoundPitchPercent = 115,
            recentEmojisCsv = "🔥",
        )
        val view = BasicSettingsProjection.project(customHaptic, 1, allReadyVoice)
        assertNull(view.selectedHapticTier)
        assertEquals("進階自訂（19ms · 82%）", view.hapticCustomBadge)
        assertEquals(SoundTier.RED, view.selectedSoundTier)
        assertEquals("音調 115%", view.soundCustomBadge)

        val mut = BasicSettingsProjection.applyAction(
            prefs = customHaptic,
            preferredOfflineVoiceMode = 1,
            voiceAvailability = allReadyVoice,
            action = BasicAction.SelectHapticTier(HapticTier.TACTILE),
        )
        assertNotNull(mut.revertPrefs)
        assertNotNull(mut.undoLabel)
        val applied = mut.applyToPrefs(customHaptic)
        assertEquals(HapticTier.TACTILE.durationMs, applied.hapticDurationMs)
        assertEquals(HapticTier.TACTILE.amplitudePercent, applied.hapticAmplitudePercent)
        assertEquals(HapticTier.TACTILE.waveformMode, applied.hapticWaveformMode)
        assertEquals(HapticTier.TACTILE, BasicSettingsProjection.project(applied, 1, allReadyVoice).selectedHapticTier)

        val reverted = mut.revertPrefs!!.invoke(applied.copy(recentEmojisCsv = "🔥,✨"))
        assertEquals(19, reverted.hapticDurationMs)
        assertEquals(82, reverted.hapticAmplitudePercent)
        assertEquals(KeyboardWanderPrefs.HAPTIC_WAVE_SOFT, reverted.hapticWaveformMode)
        assertEquals("🔥,✨", reverted.recentEmojisCsv)

        // Selecting an audible sound tier when volume is 0 automatically lifts volume to 50%
        val mutedVolPrefs = KeyboardWanderPrefs(keySoundEnabled = false, keySoundVolume = 0)
        val soundMut = BasicSettingsProjection.applyAction(
            prefs = mutedVolPrefs,
            preferredOfflineVoiceMode = 1,
            voiceAvailability = allReadyVoice,
            action = BasicAction.SelectSoundTier(SoundTier.BLUE),
        )
        val afterSound = soundMut.applyToPrefs(mutedVolPrefs)
        assertTrue(afterSound.keySoundEnabled)
        assertEquals(KeyboardWanderPrefs.SOUND_PROFILE_MECH_BLUE, afterSound.keySoundProfile)
        assertEquals(50, afterSound.keySoundVolume)
    }

    @Test
    fun resolveDeepLink_routesVoicePunctToOfflineAiSection() {
        val target = BasicSettingsProjection.resolveDeepLink(
            scrollToClipboard = false,
            scrollToTranslate = false,
            missingTranslateLangs = emptyList(),
            scrollToVoice = false,
            anyVoiceModelReady = false,
            scrollToHandwriting = false,
            scrollToVoicePunct = true,
        )
        assertNotNull(target)
        assertEquals(BasicSettingsProjection.TAB_ADVANCED, target!!.primaryTab)
        assertEquals(DeepLinkAnchor.ADV_OFFLINE_AI_VOICE_PUNCT, target.anchor)
        assertEquals("offline_ai", target.advancedCategoryId)
        assertEquals("voice_punct", target.sectionHint)
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()
        fun putIntDirect(key: String, value: Int) { data[key] = value }
        override fun getAll(): MutableMap<String, *> = HashMap(data)
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private val removals = HashSet<String>()
            private var clearAll = false
            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
                if (key != null) pending[key] = values?.toSet()
            }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) removals.add(key) }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (clearAll) data.clear()
                removals.forEach { data.remove(it) }
                data.putAll(pending)
            }
        }
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    @Test
    fun englishLocale_projectionBadgesAndTiersLocalizeWithoutChineseLeak() {
        try {
            com.keyboardwander.ipc.AppI18n.installForTest(
                slug = "en",
                entries = mapOf(
                    "basic.badge.smart_zh_only" to "Custom (ZH only)",
                    "basic.badge.smart_en_only" to "Custom (EN only)",
                    "basic.badge.bar_hidden" to "Hidden in Advanced",
                    "basic.badge.toolbar_hidden" to "Toolbar hidden",
                    "basic.tier.height.standard" to "Standard",
                    "basic.tier.font.large" to "Large",
                    "basic.tier.haptic.crisp" to "Crisp",
                    "basic.tier.sound.mute" to "Mute",
                ),
            )
            val zhOnly = BasicSettingsProjection.project(
                KeyboardWanderPrefs(
                    zhNextWordPredictions = true,
                    englishSuggestionsEnabled = false,
                    showCandidateBar = false,
                    showTopToolbar = false,
                ),
                1,
                allReadyVoice,
            )
            assertEquals("Custom (ZH only)", zhOnly.smartAssistPartialBadge)
            assertEquals("Hidden in Advanced", zhOnly.candidateBarHiddenBadge)
            assertEquals("Toolbar hidden", zhOnly.toolbarHiddenBadge)
            assertEquals("Standard", HeightTier.STANDARD.localizedLabel())
            assertEquals("Large", FontTier.LARGE.localizedLabel())
            assertEquals("Crisp", HapticTier.CRISP.localizedLabel())
            assertEquals("Mute", SoundTier.MUTE.localizedLabel())
        } finally {
            com.keyboardwander.ipc.AppI18n.resetForTest()
        }
    }
}

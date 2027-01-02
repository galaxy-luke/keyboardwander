package com.keyboardwander.settings

import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.KeyboardWanderPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchCatalogTest {

    @Test
    fun catalogHasSixStepOneAnswersBoundedDepthPlainHintsAndValidUniqueRoutes() {
        assertEquals(6, SettingsSearchCatalog.categories.size)
        assertTrue(SettingsSearchCatalog.categories.size <= SettingsSearchCatalog.MAX_ANSWERS_PER_PAGE)
        assertEquals("帶我去", SettingsSearchCatalog.FAB_LABEL)
        assertEquals(SettingsIcon.COMPASS, SettingsSearchCatalog.FAB_ICON)
        assertTrue(SettingsSearchCatalog.HOME_QUESTION.isNotBlank())
        assertTrue(SettingsSearchCatalog.HOME_HINT.isNotBlank())

        val seenIds = HashSet<String>()
        for (cat in SettingsSearchCatalog.categories) {
            assertTrue("Duplicate category id: ${cat.id}", seenIds.add(cat.id))
            assertTrue(cat.title.isNotBlank())
            assertTrue("Step 1 title too long (${cat.title})", cat.title.length <= 6)
            assertTrue(cat.subtitle.isNotBlank())
            assertTrue("Category ${cat.id} must have a Step 2 question", cat.question.isNotBlank())
            assertTrue("Category ${cat.id} must have branches", cat.branches.isNotEmpty())
            assertTrue(
                "Category ${cat.id} has ${cat.branches.size} answers (> ${SettingsSearchCatalog.MAX_ANSWERS_PER_PAGE})",
                cat.branches.size <= SettingsSearchCatalog.MAX_ANSWERS_PER_PAGE,
            )

            for (br in cat.branches) {
                assertTrue("Duplicate branch id: ${br.id}", seenIds.add(br.id))
                assertTrue(br.label.isNotBlank())
                assertTrue(br.hint.isNotBlank())
                val hasDirect = br.directTarget != null
                val hasLeaves = br.leaves.isNotEmpty()
                assertTrue("Branch ${br.id} must have either directTarget or leaves", hasDirect xor hasLeaves)
                if (hasLeaves) {
                    assertTrue(
                        "Branch ${br.id} with leaves must declare a Step 3 question",
                        !br.question.isNullOrBlank(),
                    )
                    assertTrue(
                        "Branch ${br.id} has ${br.leaves.size} answers (> ${SettingsSearchCatalog.MAX_ANSWERS_PER_PAGE})",
                        br.leaves.size <= SettingsSearchCatalog.MAX_ANSWERS_PER_PAGE,
                    )
                }
                br.directTarget?.let { assertValidTarget(it) }
                for (leaf in br.leaves) {
                    assertTrue("Duplicate leaf id: ${leaf.id}", seenIds.add(leaf.id))
                    assertTrue(leaf.label.isNotBlank())
                    assertTrue("Leaf ${leaf.id} must have a plain-language hint", leaf.hint.isNotBlank())
                    assertValidTarget(leaf.target)
                }
            }
        }
    }

    @Test
    fun developerHiddenItemsStrictlyFilteredUntilUnlocked() {
        val vaultOther = SettingsSearchCatalog.categoryById("vault_other")
        assertNotNull(vaultOther)
        val hiddenBranches = SettingsSearchCatalog.visibleBranches(vaultOther!!, devUnlocked = false)
        assertTrue(
            "Hidden dev branch must not leak when devUnlocked=false",
            hiddenBranches.none { it.devOnly || it.id == "br_dev_hidden" },
        )
        for (cat in SettingsSearchCatalog.categories) {
            for (br in SettingsSearchCatalog.visibleBranches(cat, devUnlocked = false)) {
                assertFalse(br.devOnly)
                val targets = listOfNotNull(br.directTarget) +
                    SettingsSearchCatalog.visibleLeaves(br, devUnlocked = false).map { it.target }
                for (t in targets) {
                    if (t is SettingsSearchTarget.AdvancedItem) {
                        assertFalse("Dev category leaked: ${t.categoryId}", t.categoryId == "pixel_board_dev")
                        assertFalse("Dev category leaked: ${t.categoryId}", t.categoryId == "dev_touch_lab")
                    }
                }
            }
        }

        val unlockedBranches = SettingsSearchCatalog.visibleBranches(vaultOther, devUnlocked = true)
        val devBranch = unlockedBranches.firstOrNull { it.id == "br_dev_hidden" }
        assertNotNull("Unlocked dev branch must appear when devUnlocked=true", devBranch)
        assertEquals(2, SettingsSearchCatalog.visibleLeaves(devBranch!!, devUnlocked = true).size)
    }

    @Test
    fun fabIdleAlphaIs80PercentVisible() {
        assertEquals(0.80f, SettingsSearchCatalog.FAB_IDLE_ALPHA, 0.0001f)
        assertTrue("Idle alpha must stay clearly visible (>= 0.80)", SettingsSearchCatalog.FAB_IDLE_ALPHA >= 0.80f)
        assertTrue("Idle delay must be positive", SettingsSearchCatalog.FAB_IDLE_DELAY_MS >= 2000L)
        assertEquals(1.0f, SettingsSearchCatalog.FAB_ACTIVE_ALPHA, 0.0001f)
    }

    @Test
    fun modalStateMachineNavigatesThreeStepsAndBackStackCleanly() {
        val initial = SettingsSearchModalState()
        assertFalse(initial.isOpen)
        assertEquals(1, initial.step)
        assertFalse(initial.handleBack().second)

        val step1 = initial.open()
        assertTrue(step1.isOpen)
        assertEquals(1, step1.step)
        assertNull(step1.selectedCategoryId)
        assertNull(step1.selectedBranchId)
        assertEquals(step1, step1.selectBranch("br_visual_details"))

        val step2 = step1.selectCategory("color_look")
        assertEquals(2, step2.step)
        assertEquals("color_look", step2.selectedCategoryId)
        assertNull(step2.selectedBranchId)

        val step3 = step2.selectBranch("br_visual_details")
        assertEquals(3, step3.step)
        assertEquals("color_look", step3.selectedCategoryId)
        assertEquals("br_visual_details", step3.selectedBranchId)

        val (backTo2, consumed1) = step3.handleBack()
        assertTrue(consumed1)
        assertTrue(backTo2.isOpen)
        assertEquals(2, backTo2.step)
        assertEquals("color_look", backTo2.selectedCategoryId)
        assertNull(backTo2.selectedBranchId)

        val (backTo1, consumed2) = backTo2.handleBack()
        assertTrue(consumed2)
        assertTrue(backTo1.isOpen)
        assertEquals(1, backTo1.step)
        assertNull(backTo1.selectedCategoryId)
        assertNull(backTo1.selectedBranchId)

        val (closed, consumed3) = backTo1.handleBack()
        assertTrue(consumed3)
        assertFalse(closed.isOpen)
    }

    @Test
    fun liveStatusBadgesReflectExactTargetPreferences() {
        val defaultPrefs = KeyboardWanderPrefs()
        assertEquals("跟隨系統", SettingsSearchCatalog.themeBadge(defaultPrefs))
        assertEquals("大千 41", SettingsSearchCatalog.zhInputModeBadge(defaultPrefs))
        assertEquals("中階", SettingsSearchCatalog.voiceEngineBadge(defaultPrefs))
        assertEquals("震動開", SettingsSearchCatalog.hapticAndSoundBadge(defaultPrefs))
        assertEquals("上大寫", SettingsSearchCatalog.englishFlickBadge(defaultPrefs))
        assertEquals("保守", SettingsSearchCatalog.repairLevelBadge(defaultPrefs))

        val customPrefs = defaultPrefs.copy(
            themeId = "breeze_mint",
            zhInputMode = KeyboardWanderPrefs.ZH_MODE_ZHUYIN_ETEN26,
            voiceEngineMode = KeyboardWanderPrefs.VOICE_FIRERED_CTC,
            hapticEnabled = true,
            keySoundEnabled = true,
            englishFlickMode = KeyboardWanderPrefs.FLICK_MODE_OFF,
            zhuyinNeighborRepairLevel = KeyboardWanderPrefs.ZHUYIN_REPAIR_BALANCED,
        )
        assertEquals("海鹽薄荷", SettingsSearchCatalog.themeBadge(customPrefs))
        assertEquals("倚天 26", SettingsSearchCatalog.zhInputModeBadge(customPrefs))
        assertEquals("高階", SettingsSearchCatalog.voiceEngineBadge(customPrefs))
        assertEquals("輕量", SettingsSearchCatalog.voiceEngineBadge(defaultPrefs.copy(voiceEngineMode = KeyboardWanderPrefs.VOICE_TINYASR)))
        assertEquals("震＋音", SettingsSearchCatalog.hapticAndSoundBadge(customPrefs))
        assertEquals("單角", SettingsSearchCatalog.englishFlickBadge(customPrefs))
        assertEquals("溫和", SettingsSearchCatalog.repairLevelBadge(customPrefs))

        // Regression guard: leaf_cand_bar tracks candidateAutoCollapse (not showCandidateBar)
        val candLeaf = findLeaf("size_layout", "br_bars_numbers", "leaf_cand_bar")
        assertEquals(
            "關",
            candLeaf.liveBadge?.invoke(defaultPrefs.copy(showCandidateBar = true, candidateAutoCollapse = false)),
        )
        assertEquals(
            "開",
            candLeaf.liveBadge?.invoke(defaultPrefs.copy(showCandidateBar = false, candidateAutoCollapse = true)),
        )

        // Regression guard: leaf_gap_sensing tracks keyGapBoundarySensing boolean (not keyGapDp)
        val gapLeaf = findLeaf("gesture_sound", "br_touch_accuracy", "leaf_gap_sensing")
        assertEquals("開", gapLeaf.liveBadge?.invoke(defaultPrefs.copy(keyGapBoundarySensing = true)))
        assertEquals("關", gapLeaf.liveBadge?.invoke(defaultPrefs.copy(keyGapBoundarySensing = false)))

        // Regression guard: hideZhuyinPeriodKey leaves reflect default ON and toggle OFF
        val hideZhPerLeaf = findLeaf("size_layout", "br_bars_numbers", "leaf_hide_zh_period")
        assertEquals("開", hideZhPerLeaf.liveBadge?.invoke(defaultPrefs))
        assertEquals("關", hideZhPerLeaf.liveBadge?.invoke(defaultPrefs.copy(hideZhuyinPeriodKey = false)))
        val flickZhPerLeaf = findLeaf("gesture_sound", "br_vertical_flick", "leaf_flick_zh_period")
        assertEquals("開", flickZhPerLeaf.liveBadge?.invoke(defaultPrefs))
        assertEquals("關", flickZhPerLeaf.liveBadge?.invoke(defaultPrefs.copy(hideZhuyinPeriodKey = false)))

        // Regression guard: leaf_perf_pqc uses plain-language label instead of "HUD" jargon
        val perfLeaf = findLeaf("vault_other", "br_help_more", "leaf_perf_pqc")
        assertEquals("效能顯示開", perfLeaf.liveBadge?.invoke(defaultPrefs.copy(debugPerfHudEnabled = true)))
        assertNull(perfLeaf.liveBadge?.invoke(defaultPrefs.copy(debugPerfHudEnabled = false)))

        // Multilingual badge & direct jump route
        assertEquals("中／英", SettingsSearchCatalog.extLanguagesBadge(defaultPrefs))
        assertEquals(
            "已開 2 語",
            SettingsSearchCatalog.extLanguagesBadge(defaultPrefs.copy(enabledExtLangsCsv = "ja_romaji,de_de")),
        )

        // App UI language badge & localized catalog via AppI18n
        assertEquals("系統 · 繁中", SettingsSearchCatalog.appUiLangBadge(defaultPrefs))
        assertEquals("EN", SettingsSearchCatalog.appUiLangBadge(defaultPrefs.copy(appUiLang = "en")))
        try {
            AppI18n.installForTest(
                slug = "en",
                entries = mapOf(
                    "search.cat.typing.title" to "Lang & Typing",
                    "search.badge.lang_system" to "Sys · {chip}",
                ),
            )
            assertEquals("Lang & Typing", SettingsSearchCatalog.categoryById("typing_zh_en")?.title)
            assertEquals("Sys · EN", SettingsSearchCatalog.appUiLangBadge(defaultPrefs))
        } finally {
            AppI18n.resetForTest()
        }
    }

    @Test
    fun appLanguageBranchIsTopOfTypingCategoryAndDirectAction() {
        val typingCat = SettingsSearchCatalog.categoryById("typing_zh_en")
        assertNotNull(typingCat)
        val firstBranch = typingCat!!.branches.first()
        assertEquals("br_app_ui_lang", firstBranch.id)
        assertEquals(
            SettingsSearchTarget.DirectAction(SettingsSearchCatalog.ACTION_APP_LANGUAGE),
            firstBranch.directTarget,
        )
    }

    @Test
    fun multilingualBranchRespectsFeatureFlag() {
        val typingCat = SettingsSearchCatalog.categoryById("typing_zh_en")
        assertNotNull(typingCat)
        val hiddenWhenDisabled = SettingsSearchCatalog.visibleBranches(
            typingCat!!,
            devUnlocked = false,
            multilingualEnabled = false,
        )
        assertTrue(hiddenWhenDisabled.none { it.id == "br_ext_languages" })

        val shownWhenEnabled = SettingsSearchCatalog.visibleBranches(
            typingCat,
            devUnlocked = false,
            multilingualEnabled = true,
        )
        assertTrue(shownWhenEnabled.any { it.id == "br_ext_languages" })
    }

    @Test
    fun lightGuideSheetColorsAndAccentsPassWcagAaContrast() {
        assertTrue(
            "TEXT_PRIMARY on SHEET_BG",
            contrastRatio(GuideSheetColors.TEXT_PRIMARY, GuideSheetColors.SHEET_BG) >= 4.5,
        )
        assertTrue(
            "TEXT_SECONDARY on SHEET_BG",
            contrastRatio(GuideSheetColors.TEXT_SECONDARY, GuideSheetColors.SHEET_BG) >= 4.5,
        )
        assertTrue(
            "HOME_ACCENT on SHEET_BG",
            contrastRatio(GuideSheetColors.HOME_ACCENT, GuideSheetColors.SHEET_BG) >= 4.5,
        )
        assertTrue(
            "TEXT_PRIMARY on CARD_BG",
            contrastRatio(GuideSheetColors.TEXT_PRIMARY, GuideSheetColors.CARD_BG) >= 4.5,
        )
        for (accent in SearchAccent.values()) {
            val bgRatio = contrastRatio(accent.ink, accent.bg)
            val chipRatio = contrastRatio(accent.ink, accent.chipBg)
            val directBtnRatio = contrastRatio(0xFFFFFFFF.toInt(), accent.ink)
            val primaryOnBgRatio = contrastRatio(GuideSheetColors.TEXT_PRIMARY, accent.bg)
            val secondaryOnBgRatio = contrastRatio(GuideSheetColors.TEXT_SECONDARY, accent.bg)
            assertTrue("${accent.name} ink on bg=$bgRatio < 4.5", bgRatio >= 4.5)
            assertTrue("${accent.name} ink on chipBg=$chipRatio < 4.5", chipRatio >= 4.5)
            assertTrue("${accent.name} white on ink=$directBtnRatio < 4.5", directBtnRatio >= 4.5)
            assertTrue("${accent.name} primary on bg=$primaryOnBgRatio < 4.5", primaryOnBgRatio >= 4.5)
            assertTrue("${accent.name} secondary on bg=$secondaryOnBgRatio < 4.5", secondaryOnBgRatio >= 4.5)
        }
    }

    private fun findLeaf(catId: String, branchId: String, leafId: String): SearchLeaf {
        val cat = SettingsSearchCatalog.categoryById(catId)
        assertNotNull(cat)
        val br = SettingsSearchCatalog.branchById(cat, branchId)
        assertNotNull(br)
        val leaf = br!!.leaves.firstOrNull { it.id == leafId }
        assertNotNull(leaf)
        return leaf!!
    }

    private fun contrastRatio(fg: Int, bg: Int): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun relativeLuminance(argb: Int): Double {
        fun lin(c: Int): Double {
            val s = c / 255.0
            return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
        }
        val r = lin((argb ushr 16) and 0xFF)
        val g = lin((argb ushr 8) and 0xFF)
        val b = lin(argb and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun assertValidTarget(target: SettingsSearchTarget) {
        when (target) {
            is SettingsSearchTarget.AdvancedItem -> {
                assertTrue(
                    "Invalid AdvancedSettings categoryId: ${target.categoryId}",
                    target.categoryId in SettingsSearchCatalog.VALID_ADVANCED_CATEGORY_IDS,
                )
            }
            is SettingsSearchTarget.TabPage -> {
                assertTrue("Tab index out of range: ${target.tabIndex}", target.tabIndex in 0..4)
            }
            is SettingsSearchTarget.DirectAction -> {
                assertTrue(
                    "Unknown DirectAction: ${target.actionId}",
                    target.actionId == SettingsSearchCatalog.ACTION_LIVE_RESIZE ||
                        target.actionId == SettingsSearchCatalog.ACTION_ONBOARDING_WIZARD ||
                        target.actionId == SettingsSearchCatalog.ACTION_APP_LANGUAGE,
                )
            }
        }
    }

    @Test
    fun homeGuideLabels_localizeViaAppI18nWithoutDroppingFallback() {
        try {
            com.keyboardwander.ipc.AppI18n.installForTest(
                slug = "en",
                entries = mapOf(
                    "search.fab_label" to "Take me",
                    "search.home_question" to "What do you want to adjust?",
                    "search.home_hint" to "Tap to jump step by step",
                ),
            )
            assertEquals("Take me", SettingsSearchCatalog.fabLabel())
            assertEquals("What do you want to adjust?", SettingsSearchCatalog.homeQuestion())
            assertEquals("Tap to jump step by step", SettingsSearchCatalog.homeHint())
        } finally {
            com.keyboardwander.ipc.AppI18n.resetForTest()
        }
        assertEquals("帶我去", SettingsSearchCatalog.fabLabel())
    }
}

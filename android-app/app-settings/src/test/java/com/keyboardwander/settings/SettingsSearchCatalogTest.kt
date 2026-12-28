package com.keyboardwander.settings

import com.keyboardwander.ipc.KeyboardWanderPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchCatalogTest {

    @Test
    fun catalogHasExactlySixBalancedCategoriesAndValidUniqueRoutes() {
        assertEquals(6, SettingsSearchCatalog.categories.size)
        assertEquals(7, SettingsSearchCatalog.quickShortcuts.size)

        val seenIds = HashSet<String>()
        for (shortcut in SettingsSearchCatalog.quickShortcuts) {
            assertTrue("Duplicate shortcut id: ${shortcut.id}", seenIds.add(shortcut.id))
            assertTrue(shortcut.label.isNotBlank())
            assertValidTarget(shortcut.target)
        }

        for (cat in SettingsSearchCatalog.categories) {
            assertTrue("Duplicate category id: ${cat.id}", seenIds.add(cat.id))
            assertTrue(cat.title.isNotBlank())
            assertTrue(cat.subtitle.isNotBlank())
            assertTrue("Category ${cat.id} must have branches", cat.branches.isNotEmpty())
            for (br in cat.branches) {
                assertTrue("Duplicate branch id: ${br.id}", seenIds.add(br.id))
                assertTrue(br.label.isNotBlank())
                assertTrue(br.hint.isNotBlank())
                val hasDirect = br.directTarget != null
                val hasLeaves = br.leaves.isNotEmpty()
                assertTrue("Branch ${br.id} must have either directTarget or leaves", hasDirect xor hasLeaves)
                br.directTarget?.let { assertValidTarget(it) }
                for (leaf in br.leaves) {
                    assertTrue("Duplicate leaf id: ${leaf.id}", seenIds.add(leaf.id))
                    assertTrue(leaf.label.isNotBlank())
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
    fun fabIdleAlphaRespectsMinimum20PercentFloor() {
        assertEquals(0.20f, SettingsSearchCatalog.FAB_IDLE_ALPHA, 0.0001f)
        assertTrue("Idle alpha must never drop below 20%", SettingsSearchCatalog.FAB_IDLE_ALPHA >= 0.20f)
        assertTrue("Idle delay must be positive", SettingsSearchCatalog.FAB_IDLE_DELAY_MS >= 2000L)
        assertEquals(1.0f, SettingsSearchCatalog.FAB_ACTIVE_ALPHA, 0.0001f)
    }

    @Test
    fun modalStateMachineTransitionsAndBackStackWorkCleanly() {
        val initial = SettingsSearchModalState()
        assertFalse(initial.isOpen)
        assertFalse(initial.handleBack().second)

        val opened = initial.open()
        assertTrue(opened.isOpen)
        assertNull(opened.selectedCategoryId)
        assertNull(opened.expandedBranchId)

        val inColor = opened.selectCategory("color_look")
        assertEquals("color_look", inColor.selectedCategoryId)
        assertNull(inColor.expandedBranchId)

        val expanded = inColor.toggleBranch("br_visual_details")
        assertEquals("br_visual_details", expanded.expandedBranchId)

        // Tapping same branch collapses it; tapping another switches cleanly
        assertNull(expanded.toggleBranch("br_visual_details").expandedBranchId)
        assertEquals("br_other", expanded.toggleBranch("br_other").expandedBranchId)

        // First Back from L2 returns to Home (not closing modal yet)
        val (afterBack1, consumed1) = expanded.handleBack()
        assertTrue(consumed1)
        assertTrue(afterBack1.isOpen)
        assertNull(afterBack1.selectedCategoryId)
        assertNull(afterBack1.expandedBranchId)

        // Second Back from Home closes modal cleanly
        val (afterBack2, consumed2) = afterBack1.handleBack()
        assertTrue(consumed2)
        assertFalse(afterBack2.isOpen)
    }

    @Test
    fun liveStatusBadgesReflectCurrentPreferencesAccurately() {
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
        assertEquals("旗艦", SettingsSearchCatalog.voiceEngineBadge(customPrefs))
        assertEquals("震＋音", SettingsSearchCatalog.hapticAndSoundBadge(customPrefs))
        assertEquals("單角", SettingsSearchCatalog.englishFlickBadge(customPrefs))
        assertEquals("溫和", SettingsSearchCatalog.repairLevelBadge(customPrefs))
    }

    @Test
    fun searchAccentPalettesPassWcagAaContrastInLightAndDarkModes() {
        for (accent in SearchAccent.values()) {
            val lightBgRatio = contrastRatio(accent.lightInk, accent.lightBg)
            val lightChipRatio = contrastRatio(accent.lightInk, accent.lightChipBg)
            val lightDirectBtnRatio = contrastRatio(0xFFFFFFFF.toInt(), accent.lightInk)
            assertTrue("${accent.name} lightInk on lightBg=$lightBgRatio < 4.5", lightBgRatio >= 4.5)
            assertTrue("${accent.name} lightInk on lightChipBg=$lightChipRatio < 4.5", lightChipRatio >= 4.5)
            assertTrue("${accent.name} white on lightInk=$lightDirectBtnRatio < 4.5", lightDirectBtnRatio >= 4.5)

            val darkBgRatio = contrastRatio(accent.darkInk, accent.darkBg)
            val darkChipRatio = contrastRatio(accent.darkInk, accent.darkChipBg)
            val darkDirectBtnRatio = contrastRatio(0xFF0F172A.toInt(), accent.darkInk)
            assertTrue("${accent.name} darkInk on darkBg=$darkBgRatio < 4.5", darkBgRatio >= 4.5)
            assertTrue("${accent.name} darkInk on darkChipBg=$darkChipRatio < 4.5", darkChipRatio >= 4.5)
            assertTrue("${accent.name} slate on darkInk=$darkDirectBtnRatio < 4.5", darkDirectBtnRatio >= 4.5)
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
                        target.actionId == SettingsSearchCatalog.ACTION_ONBOARDING_WIZARD,
                )
            }
        }
    }
}

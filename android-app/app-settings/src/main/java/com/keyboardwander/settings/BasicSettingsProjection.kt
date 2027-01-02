package com.keyboardwander.settings

import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ExtLanguageCatalog
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.ThemeCatalog

/**
 * Runtime availability snapshot of voice recognition backends.
 */
data class VoiceAvailability(
    val zipformerCtcInstalled: Boolean,
    val fireRedCtcInstalled: Boolean,
    val speechServiceReady: Boolean,
    val tinyAsrInstalled: Boolean = false,
) {
    val anyOfflineReady: Boolean
        get() = zipformerCtcInstalled || fireRedCtcInstalled || tinyAsrInstalled

    fun isModeReady(mode: Int): Boolean = when (mode) {
        KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC -> zipformerCtcInstalled
        KeyboardWanderPrefs.VOICE_FIRERED_CTC -> fireRedCtcInstalled
        KeyboardWanderPrefs.VOICE_TINYASR -> tinyAsrInstalled
        KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM -> speechServiceReady
        else -> false
    }
}

enum class HeightTier(val percent: Int, val label: String) {
    LOW(88, "偏低"),
    STANDARD(100, "標準"),
    HIGH(116, "偏高");

    fun localizedLabel(): String = AppI18n.t("basic.tier.height.${name.lowercase()}", label)
}

enum class FontTier(
    val fontScalePercent: Int,
    val candidateFontSp: Int,
    val label: String,
) {
    STANDARD(100, 20, "標準"),
    LARGE(115, 24, "大字"),
    EXTRA_LARGE(130, 28, "最大");

    fun localizedLabel(): String = AppI18n.t("basic.tier.font.${name.lowercase()}", label)
}

enum class VoiceSource {
    OFFLINE,
    GOOGLE,
}

enum class HapticTier(
    val label: String,
    val enabled: Boolean,
    val durationMs: Int,
    val amplitudePercent: Int,
    val waveformMode: Int,
) {
    OFF("關閉", false, 14, 65, KeyboardWanderPrefs.HAPTIC_WAVE_CRISP),
    LIGHT("輕觸", true, 8, 35, KeyboardWanderPrefs.HAPTIC_WAVE_CRISP),
    CRISP("清脆", true, 14, 65, KeyboardWanderPrefs.HAPTIC_WAVE_CRISP),
    FIRM("紮實", true, 22, 90, KeyboardWanderPrefs.HAPTIC_WAVE_CRISP),
    TACTILE("段落", true, 16, 75, KeyboardWanderPrefs.HAPTIC_WAVE_TACTILE_DUAL);

    fun localizedLabel(): String = AppI18n.t("basic.tier.haptic.${name.lowercase()}", label)
}

enum class SoundTier(
    val label: String,
    val enabled: Boolean,
    val profile: Int,
) {
    MUTE("靜音", false, KeyboardWanderPrefs.SOUND_PROFILE_SYSTEM),
    SYSTEM("系統", true, KeyboardWanderPrefs.SOUND_PROFILE_SYSTEM),
    SOFT("柔音", true, KeyboardWanderPrefs.SOUND_PROFILE_SOFT_TAP),
    RED("紅軸", true, KeyboardWanderPrefs.SOUND_PROFILE_MECH_RED),
    BROWN("茶軸", true, KeyboardWanderPrefs.SOUND_PROFILE_MECH_BROWN),
    BLUE("青軸", true, KeyboardWanderPrefs.SOUND_PROFILE_MECH_BLUE);

    fun localizedLabel(): String = AppI18n.t("basic.tier.sound.${name.lowercase()}", label)
}

data class AdvancedThemePreview(
    val themeId: String,
    val displayName: String,
    val badgeText: String,
    val palette: ImeThemePalette,
    val swatchColors: List<Int>,
)

/**
 * Pure Kotlin UI projection of [KeyboardWanderPrefs] for Tab 0 (基本) 6 cards.
 */
data class BasicViewState(
    // Card 1: Chinese input mode & shorthand
    val zhInputMode: Int,
    val selectedBasicZhMode: Int?,
    val zhModeAdvancedBadge: String?,
    val zhuyinShorthandEnabled: Boolean,
    // Card 2: Theme
    val themeId: String,
    val isFollowSystemTheme: Boolean,
    val selectedFeaturedThemeId: String?,
    val advancedThemePreview: AdvancedThemePreview?,
    // Card 3: Keyboard height, font tier & live resize subtitle
    val heightPercent: Int,
    val selectedHeightTier: HeightTier?,
    val heightCustomBadge: String?,
    val fontScalePercent: Int,
    val candidateFontSp: Int,
    val selectedFontTier: FontTier?,
    val fontCustomBadge: String?,
    val hasOneHandedMargin: Boolean,
    val liveResizeSubtitle: String?,
    // Card 4: 5 Common toggles
    val numberRowEnglish: Boolean,
    val showCandidateBar: Boolean,
    val candidateAutoCollapse: Boolean,
    val candidateAutoCollapseChecked: Boolean,
    val candidateBarHiddenBadge: String?,
    val zhNextWordPredictions: Boolean,
    val englishSuggestionsEnabled: Boolean,
    val smartAssistChecked: Boolean,
    val smartAssistPartialBadge: String?,
    val smartAssistHiddenBadge: String?,
    val showTopToolbar: Boolean,
    val toolbarAutoCollapse: Boolean,
    val toolbarAutoCollapseChecked: Boolean,
    val toolbarHiddenBadge: String?,
    val hapticEnabled: Boolean,
    val selectedHapticTier: HapticTier?,
    val hapticCustomBadge: String?,
    val selectedSoundTier: SoundTier?,
    val soundCustomBadge: String?,
    // Card 5: Dual voice source & 2 offline packs (Zipformer-CTC ~350 MB Mid / FireRedASR2-CTC ~740 MB High)
    val voiceEngineMode: Int,
    val voiceSource: VoiceSource,
    val isGoogleVoiceActive: Boolean,
    val offlinePacksDimmed: Boolean,
    val activeOfflineVoiceMode: Int?,
    val zipformerCtcSelected: Boolean,
    val fireRedCtcSelected: Boolean,
    val tinyAsrSelected: Boolean = false,
    val preferredOfflineVoiceMode: Int,
    val voiceAvailability: VoiceAvailability,
)

sealed interface BasicAction {
    data class SelectZhInputMode(val mode: Int) : BasicAction
    data class SetZhuyinShorthand(val enabled: Boolean) : BasicAction
    data class SelectTheme(val themeId: String) : BasicAction
    data class SelectHeightTier(val tier: HeightTier) : BasicAction
    data class SelectFontTier(val tier: FontTier) : BasicAction
    data class SetNumberRowEnglish(val enabled: Boolean) : BasicAction
    data class SetCandidateAutoCollapse(val enabled: Boolean) : BasicAction
    data class SetSmartAssist(val enabled: Boolean) : BasicAction
    data class SetToolbarAutoCollapse(val enabled: Boolean) : BasicAction
    data class SetHapticEnabled(val enabled: Boolean) : BasicAction
    data class SelectHapticTier(val tier: HapticTier) : BasicAction
    data class SelectSoundTier(val tier: SoundTier) : BasicAction
    data class SelectVoiceSource(val source: VoiceSource) : BasicAction
    data class SelectOfflineVoicePack(val mode: Int) : BasicAction
    data class EnableExtLanguage(val extLangId: String) : BasicAction
}

/**
 * Pure state-transition result produced by [BasicSettingsProjection.applyAction].
 * [revertPrefs] performs field-level undo only on fields modified by the action.
 */
data class ProjectionMutation(
    val applyToPrefs: (KeyboardWanderPrefs) -> KeyboardWanderPrefs,
    val revertPrefs: ((KeyboardWanderPrefs) -> KeyboardWanderPrefs)?,
    val nextPreferredOfflineVoiceMode: Int,
    val undoLabel: String?,
    val blockedMessage: String? = null,
)

enum class DeepLinkAnchor {
    BASIC_CARD_5_VOICE,
    BASIC_CARD_5_HANDWRITING,
    BASIC_CARD_6_TRANSLATE,
    ADV_GESTURES_CLIPBOARD,
    ADV_OFFLINE_AI_VOICE,
    ADV_OFFLINE_AI_VOICE_PUNCT,
    ADV_OFFLINE_AI_TRANSLATE,
}

data class DeepLinkTarget(
    val primaryTab: Int,
    val anchor: DeepLinkAnchor,
    val advancedCategoryId: String?,
    val sectionHint: String,
)

/**
 * Pure Kotlin projection, field-level undo mutation builder, and deep-link router for Basic Settings.
 * Strictly ZERO Android framework dependencies so it stays isolated from :ime and runs on pure JVM.
 */
object BasicSettingsProjection {

    const val TAB_BASIC = 0
    const val TAB_ADVANCED = 1

    val BASIC_ZH_MODES: List<Int> = listOf(
        KeyboardWanderPrefs.ZH_MODE_DAQIAN_41,
        KeyboardWanderPrefs.ZH_MODE_ZHUYIN_3X4,
        KeyboardWanderPrefs.ZH_MODE_PINYIN_FULL,
        KeyboardWanderPrefs.ZH_MODE_PINYIN_DOUBLE,
    )

    val ADVANCED_ZH_MODES: Set<Int> = setOf(
        KeyboardWanderPrefs.ZH_MODE_STROKE,
        KeyboardWanderPrefs.ZH_MODE_ZHUYIN_ETEN26,
        KeyboardWanderPrefs.ZH_MODE_ZHUYIN_HSU26,
    )

    val BASIC_TRANSLATE_LANGS: Set<String> = setOf("zh", "en", "ja", "ko")

    fun zhModeDisplayName(mode: Int): String = when (mode) {
        KeyboardWanderPrefs.ZH_MODE_DAQIAN_41 -> AppI18n.t("zh.mode.daqian41", "標準大千 41 鍵")
        KeyboardWanderPrefs.ZH_MODE_ZHUYIN_3X4 -> AppI18n.t("zh.mode.zhuyin3x4", "九宮格注音 3×4")
        KeyboardWanderPrefs.ZH_MODE_STROKE -> AppI18n.t("zh.mode.stroke", "五筆畫")
        KeyboardWanderPrefs.ZH_MODE_PINYIN_FULL -> AppI18n.t("zh.mode.pinyin_full", "漢語全拼")
        KeyboardWanderPrefs.ZH_MODE_PINYIN_DOUBLE -> AppI18n.t("zh.mode.pinyin_double", "雙拼 26 鍵")
        KeyboardWanderPrefs.ZH_MODE_ZHUYIN_ETEN26 -> AppI18n.t("zh.mode.eten26", "倚天 26 鍵")
        KeyboardWanderPrefs.ZH_MODE_ZHUYIN_HSU26 -> AppI18n.t("zh.mode.hsu26", "許氏 26 鍵")
        else -> AppI18n.t("zh.mode.daqian41", "標準大千 41 鍵")
    }

    fun project(
        prefs: KeyboardWanderPrefs,
        preferredOfflineVoiceMode: Int,
        voiceAvailability: VoiceAvailability,
    ): BasicViewState {
        val safePreferredOffline = sanitizeOfflineVoiceMode(preferredOfflineVoiceMode)

        // Card 1
        val isBasicZhMode = prefs.zhInputMode in BASIC_ZH_MODES
        val selectedBasicZhMode = if (isBasicZhMode) prefs.zhInputMode else null
        val zhModeAdvancedBadge = if (prefs.zhInputMode in ADVANCED_ZH_MODES) {
            AppI18n.tf("basic.badge.zh_adv", "進階模式：{mode}", "mode" to zhModeDisplayName(prefs.zhInputMode))
        } else {
            null
        }

        // Card 2
        val isFollowSystem = prefs.themeId == ThemeCatalog.SYSTEM_AUTO_ID
        val isFeatured = prefs.themeId in ThemeCatalog.FEATURED_THEME_IDS
        val advancedThemePreview = if (!isFollowSystem && !isFeatured) {
            ThemeCatalog.findById(prefs.themeId)?.let { palette ->
                val locName = ThemeCatalog.localizedName(palette)
                AdvancedThemePreview(
                    themeId = palette.id,
                    displayName = locName,
                    badgeText = AppI18n.tf("basic.badge.theme_cur", "目前使用：{name}", "name" to locName),
                    palette = palette,
                    swatchColors = listOf(palette.imeBg, palette.keyBg, palette.accentBg),
                )
            }
        } else {
            null
        }

        // Card 3
        val selectedHeightTier = HeightTier.entries.firstOrNull { it.percent == prefs.heightPercent }
        val heightCustomBadge = if (selectedHeightTier == null) {
            AppI18n.tf("basic.badge.height_custom", "進階自訂（{pct}%）", "pct" to prefs.heightPercent)
        } else {
            null
        }
        val selectedFontTier = FontTier.entries.firstOrNull {
            it.fontScalePercent == prefs.fontScalePercent && it.candidateFontSp == prefs.candidateFontSp
        }
        val fontCustomBadge = if (selectedFontTier == null) {
            AppI18n.tf(
                "basic.badge.font_custom",
                "進階自訂（{scale}% · {sp}sp）",
                "scale" to prefs.fontScalePercent,
                "sp" to prefs.candidateFontSp,
            )
        } else {
            null
        }
        val hasOneHandedMargin = prefs.sideMarginLeftDp > 0 || prefs.sideMarginRightDp > 0
        val liveResizeSubtitle = if (hasOneHandedMargin) {
            AppI18n.t("basic.sub.one_handed_active", "已啟用單手邊距")
        } else {
            null
        }

        // Card 4
        val candidateAutoCollapseChecked = prefs.showCandidateBar && prefs.candidateAutoCollapse
        val candidateBarHiddenBadge = if (!prefs.showCandidateBar) {
            AppI18n.t("basic.badge.bar_hidden", "進階已完全隱藏")
        } else {
            null
        }

        val smartAssistChecked =
            prefs.showCandidateBar && (prefs.zhNextWordPredictions || prefs.englishSuggestionsEnabled)
        val smartAssistPartialBadge = when {
            prefs.zhNextWordPredictions && !prefs.englishSuggestionsEnabled -> AppI18n.t("basic.badge.smart_zh_only", "進階自訂（僅開中文）")
            !prefs.zhNextWordPredictions && prefs.englishSuggestionsEnabled -> AppI18n.t("basic.badge.smart_en_only", "進階自訂（僅開英文）")
            else -> null
        }
        val smartAssistHiddenBadge = if (!prefs.showCandidateBar) {
            AppI18n.t("basic.badge.bar_hidden", "進階已完全隱藏")
        } else {
            null
        }

        val toolbarAutoCollapseChecked = prefs.showTopToolbar && prefs.toolbarAutoCollapse
        val toolbarHiddenBadge = if (!prefs.showTopToolbar) {
            AppI18n.t("basic.badge.toolbar_hidden", "進階已隱藏工具列")
        } else {
            null
        }

        val selectedHapticTier = when {
            !prefs.hapticEnabled -> HapticTier.OFF
            else -> HapticTier.entries.firstOrNull {
                it.enabled &&
                    it.durationMs == prefs.hapticDurationMs &&
                    it.amplitudePercent == prefs.hapticAmplitudePercent &&
                    it.waveformMode == prefs.hapticWaveformMode
            }
        }
        val hapticCustomBadge = if (prefs.hapticEnabled && selectedHapticTier == null) {
            AppI18n.tf(
                "basic.badge.haptic_custom",
                "進階自訂（{ms}ms · {amp}%）",
                "ms" to prefs.hapticDurationMs,
                "amp" to prefs.hapticAmplitudePercent,
            )
        } else {
            null
        }
        val selectedSoundTier = if (!prefs.keySoundEnabled || prefs.keySoundVolume == 0) {
            SoundTier.MUTE
        } else {
            SoundTier.entries.firstOrNull { it.enabled && it.profile == prefs.keySoundProfile }
        }
        val soundCustomBadge = if (prefs.keySoundEnabled && prefs.keySoundVolume > 0 && prefs.keySoundPitchPercent != 100) {
            AppI18n.tf("basic.badge.sound_pitch", "音調 {pct}%", "pct" to prefs.keySoundPitchPercent)
        } else {
            null
        }

        // Card 5
        val voiceSource = if (prefs.voiceEngineMode == KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM) {
            VoiceSource.GOOGLE
        } else {
            VoiceSource.OFFLINE
        }
        val isGoogleActive = voiceSource == VoiceSource.GOOGLE
        val activeOfflineVoiceMode = if (!isGoogleActive) prefs.voiceEngineMode else null

        return BasicViewState(
            zhInputMode = prefs.zhInputMode,
            selectedBasicZhMode = selectedBasicZhMode,
            zhModeAdvancedBadge = zhModeAdvancedBadge,
            zhuyinShorthandEnabled = prefs.zhuyinShorthandEnabled,
            themeId = prefs.themeId,
            isFollowSystemTheme = isFollowSystem,
            selectedFeaturedThemeId = if (isFeatured) prefs.themeId else null,
            advancedThemePreview = advancedThemePreview,
            heightPercent = prefs.heightPercent,
            selectedHeightTier = selectedHeightTier,
            heightCustomBadge = heightCustomBadge,
            fontScalePercent = prefs.fontScalePercent,
            candidateFontSp = prefs.candidateFontSp,
            selectedFontTier = selectedFontTier,
            fontCustomBadge = fontCustomBadge,
            hasOneHandedMargin = hasOneHandedMargin,
            liveResizeSubtitle = liveResizeSubtitle,
            numberRowEnglish = prefs.numberRowEnglish,
            showCandidateBar = prefs.showCandidateBar,
            candidateAutoCollapse = prefs.candidateAutoCollapse,
            candidateAutoCollapseChecked = candidateAutoCollapseChecked,
            candidateBarHiddenBadge = candidateBarHiddenBadge,
            zhNextWordPredictions = prefs.zhNextWordPredictions,
            englishSuggestionsEnabled = prefs.englishSuggestionsEnabled,
            smartAssistChecked = smartAssistChecked,
            smartAssistPartialBadge = smartAssistPartialBadge,
            smartAssistHiddenBadge = smartAssistHiddenBadge,
            showTopToolbar = prefs.showTopToolbar,
            toolbarAutoCollapse = prefs.toolbarAutoCollapse,
            toolbarAutoCollapseChecked = toolbarAutoCollapseChecked,
            toolbarHiddenBadge = toolbarHiddenBadge,
            hapticEnabled = prefs.hapticEnabled,
            selectedHapticTier = selectedHapticTier,
            hapticCustomBadge = hapticCustomBadge,
            selectedSoundTier = selectedSoundTier,
            soundCustomBadge = soundCustomBadge,
            voiceEngineMode = prefs.voiceEngineMode,
            voiceSource = voiceSource,
            isGoogleVoiceActive = isGoogleActive,
            offlinePacksDimmed = isGoogleActive,
            activeOfflineVoiceMode = activeOfflineVoiceMode,
            zipformerCtcSelected = prefs.voiceEngineMode == KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
            fireRedCtcSelected = prefs.voiceEngineMode == KeyboardWanderPrefs.VOICE_FIRERED_CTC,
            tinyAsrSelected = prefs.voiceEngineMode == KeyboardWanderPrefs.VOICE_TINYASR,
            preferredOfflineVoiceMode = safePreferredOffline,
            voiceAvailability = voiceAvailability,
        )
    }

    fun applyAction(
        prefs: KeyboardWanderPrefs,
        preferredOfflineVoiceMode: Int,
        voiceAvailability: VoiceAvailability,
        action: BasicAction,
    ): ProjectionMutation {
        val safePreferredOffline = sanitizeOfflineVoiceMode(preferredOfflineVoiceMode)

        return when (action) {
            is BasicAction.SelectZhInputMode -> {
                val targetMode = action.mode
                if (targetMode !in 0..KeyboardWanderPrefs.ZH_MODE_ZHUYIN_HSU26) {
                    return noOp(safePreferredOffline, blockedMessage = AppI18n.t("basic.err.unsupported_zh", "不支援的中文輸入模式"))
                }
                val prevMode = prefs.zhInputMode
                val wasAdvanced = prevMode in ADVANCED_ZH_MODES
                val revert: ((KeyboardWanderPrefs) -> KeyboardWanderPrefs)? =
                    if (wasAdvanced && targetMode != prevMode) {
                        { cur -> cur.copy(zhInputMode = prevMode) }
                    } else {
                        null
                    }
                val undoLabel = if (revert != null) {
                    AppI18n.tf(
                        "basic.undo.zh_mode",
                        "已切換為{next}（原：{prev}）",
                        "next" to zhModeDisplayName(targetMode),
                        "prev" to zhModeDisplayName(prevMode),
                    )
                } else {
                    null
                }
                ProjectionMutation(
                    applyToPrefs = { cur -> cur.copy(zhInputMode = targetMode) },
                    revertPrefs = revert,
                    nextPreferredOfflineVoiceMode = safePreferredOffline,
                    undoLabel = undoLabel,
                )
            }

            is BasicAction.SetZhuyinShorthand -> ProjectionMutation(
                applyToPrefs = { cur -> cur.copy(zhuyinShorthandEnabled = action.enabled) },
                revertPrefs = null,
                nextPreferredOfflineVoiceMode = safePreferredOffline,
                undoLabel = null,
            )

            is BasicAction.SelectTheme -> {
                if (!ThemeCatalog.isValidThemeSelection(action.themeId)) {
                    return noOp(safePreferredOffline, blockedMessage = AppI18n.t("basic.err.invalid_theme", "無效的主題設定"))
                }
                val prevThemeId = prefs.themeId
                val wasNonFeatured =
                    prevThemeId != ThemeCatalog.SYSTEM_AUTO_ID &&
                        prevThemeId !in ThemeCatalog.FEATURED_THEME_IDS
                val revert: ((KeyboardWanderPrefs) -> KeyboardWanderPrefs)? =
                    if (wasNonFeatured && action.themeId != prevThemeId) {
                        { cur -> cur.copy(themeId = prevThemeId) }
                    } else {
                        null
                    }
                val prevName = ThemeCatalog.findById(prevThemeId)?.let { ThemeCatalog.localizedName(it) } ?: prevThemeId
                val undoLabel = if (revert != null) {
                    AppI18n.tf("basic.undo.theme", "已更換色系（原：{prev}）", "prev" to prevName)
                } else {
                    null
                }
                ProjectionMutation(
                    applyToPrefs = { cur -> cur.copy(themeId = action.themeId) },
                    revertPrefs = revert,
                    nextPreferredOfflineVoiceMode = safePreferredOffline,
                    undoLabel = undoLabel,
                )
            }

            is BasicAction.SelectHeightTier -> {
                val prevHeight = prefs.heightPercent
                val wasCustom = HeightTier.entries.none { it.percent == prevHeight }
                val targetHeight = action.tier.percent
                val revert: ((KeyboardWanderPrefs) -> KeyboardWanderPrefs)? =
                    if (wasCustom && targetHeight != prevHeight) {
                        { cur -> cur.copy(heightPercent = prevHeight) }
                    } else {
                        null
                    }
                val undoLabel = if (revert != null) {
                    AppI18n.tf(
                        "basic.undo.height",
                        "已設為高度{tier}（原：{prev}%）",
                        "tier" to action.tier.localizedLabel(),
                        "prev" to prevHeight,
                    )
                } else {
                    null
                }
                ProjectionMutation(
                    applyToPrefs = { cur -> cur.copy(heightPercent = targetHeight) },
                    revertPrefs = revert,
                    nextPreferredOfflineVoiceMode = safePreferredOffline,
                    undoLabel = undoLabel,
                )
            }

            is BasicAction.SelectFontTier -> {
                val prevFontScale = prefs.fontScalePercent
                val prevCandidateSp = prefs.candidateFontSp
                val wasCustom = FontTier.entries.none {
                    it.fontScalePercent == prevFontScale && it.candidateFontSp == prevCandidateSp
                }
                val targetScale = action.tier.fontScalePercent
                val targetSp = action.tier.candidateFontSp
                val revert: ((KeyboardWanderPrefs) -> KeyboardWanderPrefs)? =
                    if (wasCustom && (targetScale != prevFontScale || targetSp != prevCandidateSp)) {
                        { cur -> cur.copy(fontScalePercent = prevFontScale, candidateFontSp = prevCandidateSp) }
                    } else {
                        null
                    }
                val undoLabel = if (revert != null) {
                    AppI18n.tf(
                        "basic.undo.font",
                        "已設為{tier}字體（原：{scale}% · {sp}sp）",
                        "tier" to action.tier.localizedLabel(),
                        "scale" to prevFontScale,
                        "sp" to prevCandidateSp,
                    )
                } else {
                    null
                }
                ProjectionMutation(
                    applyToPrefs = { cur ->
                        cur.copy(fontScalePercent = targetScale, candidateFontSp = targetSp)
                    },
                    revertPrefs = revert,
                    nextPreferredOfflineVoiceMode = safePreferredOffline,
                    undoLabel = undoLabel,
                )
            }

            is BasicAction.SetNumberRowEnglish -> ProjectionMutation(
                applyToPrefs = { cur -> cur.copy(numberRowEnglish = action.enabled) },
                revertPrefs = null,
                nextPreferredOfflineVoiceMode = safePreferredOffline,
                undoLabel = null,
            )

            is BasicAction.SetCandidateAutoCollapse -> {
                val prevShow = prefs.showCandidateBar
                val prevCollapse = prefs.candidateAutoCollapse
                if (action.enabled) {
                    val revert: ((KeyboardWanderPrefs) -> KeyboardWanderPrefs)? =
                        if (!prevShow) {
                            { cur -> cur.copy(showCandidateBar = prevShow, candidateAutoCollapse = prevCollapse) }
                        } else {
                            null
                        }
                    val undoLabel = if (revert != null) {
                        AppI18n.t("basic.undo.cand_restore", "已恢復顯示候選列並開啟自動收合")
                    } else {
                        null
                    }
                    ProjectionMutation(
                        applyToPrefs = { cur -> cur.copy(showCandidateBar = true, candidateAutoCollapse = true) },
                        revertPrefs = revert,
                        nextPreferredOfflineVoiceMode = safePreferredOffline,
                        undoLabel = undoLabel,
                    )
                } else {
                    ProjectionMutation(
                        applyToPrefs = { cur -> cur.copy(candidateAutoCollapse = false) },
                        revertPrefs = null,
                        nextPreferredOfflineVoiceMode = safePreferredOffline,
                        undoLabel = null,
                    )
                }
            }

            is BasicAction.SetSmartAssist -> {
                val prevShow = prefs.showCandidateBar
                val prevZh = prefs.zhNextWordPredictions
                val prevEn = prefs.englishSuggestionsEnabled
                val wasHalfOn = (prevZh != prevEn)
                if (action.enabled) {
                    val needsUndo = wasHalfOn || !prevShow
                    val revert: ((KeyboardWanderPrefs) -> KeyboardWanderPrefs)? =
                        if (needsUndo) {
                            { cur ->
                                cur.copy(
                                    showCandidateBar = prevShow,
                                    zhNextWordPredictions = prevZh,
                                    englishSuggestionsEnabled = prevEn,
                                )
                            }
                        } else {
                            null
                        }
                    val undoLabel = when {
                        !prevShow -> AppI18n.t("basic.undo.smart_restore", "已恢復顯示候選列並開啟智慧聯想")
                        wasHalfOn -> AppI18n.t("basic.undo.smart_on", "已開啟中英智慧聯想（原為進階自訂）")
                        else -> null
                    }
                    ProjectionMutation(
                        applyToPrefs = { cur ->
                            cur.copy(
                                showCandidateBar = true,
                                zhNextWordPredictions = true,
                                englishSuggestionsEnabled = true,
                            )
                        },
                        revertPrefs = revert,
                        nextPreferredOfflineVoiceMode = safePreferredOffline,
                        undoLabel = undoLabel,
                    )
                } else {
                    val revert: ((KeyboardWanderPrefs) -> KeyboardWanderPrefs)? =
                        if (wasHalfOn) {
                            { cur ->
                                cur.copy(
                                    zhNextWordPredictions = prevZh,
                                    englishSuggestionsEnabled = prevEn,
                                )
                            }
                        } else {
                            null
                        }
                    val undoLabel = if (wasHalfOn) {
                        AppI18n.t("basic.undo.smart_off", "已關閉智慧聯想（原為進階自訂）")
                    } else {
                        null
                    }
                    ProjectionMutation(
                        applyToPrefs = { cur ->
                            cur.copy(
                                zhNextWordPredictions = false,
                                englishSuggestionsEnabled = false,
                            )
                        },
                        revertPrefs = revert,
                        nextPreferredOfflineVoiceMode = safePreferredOffline,
                        undoLabel = undoLabel,
                    )
                }
            }

            is BasicAction.SetToolbarAutoCollapse -> {
                val prevShow = prefs.showTopToolbar
                val prevCollapse = prefs.toolbarAutoCollapse
                if (action.enabled) {
                    val revert: ((KeyboardWanderPrefs) -> KeyboardWanderPrefs)? =
                        if (!prevShow) {
                            { cur -> cur.copy(showTopToolbar = prevShow, toolbarAutoCollapse = prevCollapse) }
                        } else {
                            null
                        }
                    val undoLabel = if (revert != null) {
                        AppI18n.t("basic.undo.toolbar_restore", "已恢復顯示頂部工具列並開啟自動收合")
                    } else {
                        null
                    }
                    ProjectionMutation(
                        applyToPrefs = { cur -> cur.copy(showTopToolbar = true, toolbarAutoCollapse = true) },
                        revertPrefs = revert,
                        nextPreferredOfflineVoiceMode = safePreferredOffline,
                        undoLabel = undoLabel,
                    )
                } else {
                    ProjectionMutation(
                        applyToPrefs = { cur -> cur.copy(toolbarAutoCollapse = false) },
                        revertPrefs = null,
                        nextPreferredOfflineVoiceMode = safePreferredOffline,
                        undoLabel = null,
                    )
                }
            }

            is BasicAction.SetHapticEnabled -> ProjectionMutation(
                applyToPrefs = { cur -> cur.copy(hapticEnabled = action.enabled) },
                revertPrefs = null,
                nextPreferredOfflineVoiceMode = safePreferredOffline,
                undoLabel = null,
            )

            is BasicAction.SelectHapticTier -> {
                val tier = action.tier
                val prevEnabled = prefs.hapticEnabled
                val prevMs = prefs.hapticDurationMs
                val prevAmp = prefs.hapticAmplitudePercent
                val prevWave = prefs.hapticWaveformMode
                val wasCustom = prevEnabled && HapticTier.entries.none {
                    it.enabled && it.durationMs == prevMs && it.amplitudePercent == prevAmp && it.waveformMode == prevWave
                }
                val revert: ((KeyboardWanderPrefs) -> KeyboardWanderPrefs)? =
                    if (wasCustom) {
                        { cur ->
                            cur.copy(
                                hapticEnabled = prevEnabled,
                                hapticDurationMs = prevMs,
                                hapticAmplitudePercent = prevAmp,
                                hapticWaveformMode = prevWave,
                            )
                        }
                    } else {
                        null
                    }
                val undoLabel = if (revert != null) {
                    AppI18n.tf(
                        "basic.undo.haptic",
                        "已套用震動「{tier}」（原：{ms}ms · {amp}%）",
                        "tier" to tier.localizedLabel(),
                        "ms" to prevMs,
                        "amp" to prevAmp,
                    )
                } else {
                    null
                }
                ProjectionMutation(
                    applyToPrefs = { cur ->
                        if (!tier.enabled) {
                            cur.copy(hapticEnabled = false)
                        } else {
                            cur.copy(
                                hapticEnabled = true,
                                hapticDurationMs = tier.durationMs,
                                hapticAmplitudePercent = tier.amplitudePercent,
                                hapticWaveformMode = tier.waveformMode,
                            )
                        }
                    },
                    revertPrefs = revert,
                    nextPreferredOfflineVoiceMode = safePreferredOffline,
                    undoLabel = undoLabel,
                )
            }

            is BasicAction.SelectSoundTier -> {
                val tier = action.tier
                ProjectionMutation(
                    applyToPrefs = { cur ->
                        if (!tier.enabled) {
                            cur.copy(keySoundEnabled = false)
                        } else {
                            cur.copy(
                                keySoundEnabled = true,
                                keySoundProfile = tier.profile,
                                keySoundVolume = if (cur.keySoundVolume == 0) 50 else cur.keySoundVolume,
                            )
                        }
                    },
                    revertPrefs = null,
                    nextPreferredOfflineVoiceMode = safePreferredOffline,
                    undoLabel = null,
                )
            }

            is BasicAction.SelectVoiceSource -> handleVoiceSourceAction(
                prefs = prefs,
                safePreferredOffline = safePreferredOffline,
                voiceAvailability = voiceAvailability,
                source = action.source,
            )

            is BasicAction.SelectOfflineVoicePack -> handleSelectOfflinePackAction(
                prefs = prefs,
                safePreferredOffline = safePreferredOffline,
                voiceAvailability = voiceAvailability,
                targetMode = action.mode,
            )

            is BasicAction.EnableExtLanguage -> handleEnableExtLanguage(
                prefs = prefs,
                safePreferredOffline = safePreferredOffline,
                extLangId = action.extLangId,
            )
        }
    }

    private fun handleEnableExtLanguage(
        prefs: KeyboardWanderPrefs,
        safePreferredOffline: Int,
        extLangId: String,
    ): ProjectionMutation {
        if (!ExtLanguageCatalog.isValidId(extLangId)) {
            return noOp(safePreferredOffline, blockedMessage = AppI18n.t("basic.err_invalid_lang", "不支援的鍵盤語系"))
        }
        val prevEnabledCsv = prefs.enabledExtLangsCsv
        val prevCapsuleCsv = prefs.quickLangCapsuleCsv
        val enabledIds = ExtLanguageCatalog.parseEnabledIds(prevEnabledCsv).toMutableList()
        if (extLangId in enabledIds) {
            return noOp(safePreferredOffline, blockedMessage = null)
        }
        enabledIds.add(extLangId)
        val nextEnabledCsv = enabledIds.joinToString(",")
        val capsuleIds = ExtLanguageCatalog.parseQuickCapsuleIds(prevCapsuleCsv, enabledIds).toMutableList()
        if (extLangId !in capsuleIds && capsuleIds.size < ExtLanguageCatalog.MAX_QUICK_CAPSULE_ITEMS) {
            capsuleIds.add(extLangId)
        }
        val nextCapsuleCsv = ExtLanguageCatalog.sanitizeQuickCapsuleCsv(capsuleIds.joinToString(","), enabledIds)
        val displayName = ExtLanguageCatalog.entryOf(extLangId)?.let {
            ExtLanguageCatalog.localizedDisplayName(it)
        } ?: extLangId
        return ProjectionMutation(
            applyToPrefs = { cur ->
                cur.copy(
                    enabledExtLangsCsv = nextEnabledCsv,
                    quickLangCapsuleCsv = nextCapsuleCsv,
                )
            },
            revertPrefs = { cur ->
                cur.copy(
                    enabledExtLangsCsv = prevEnabledCsv,
                    quickLangCapsuleCsv = prevCapsuleCsv,
                )
            },
            nextPreferredOfflineVoiceMode = safePreferredOffline,
            undoLabel = AppI18n.tf("basic.lang_enabled_undo", "已啟用 {lang} 鍵盤", "lang" to displayName),
        )
    }

    private fun handleVoiceSourceAction(
        prefs: KeyboardWanderPrefs,
        safePreferredOffline: Int,
        voiceAvailability: VoiceAvailability,
        source: VoiceSource,
    ): ProjectionMutation {
        val currentOfflinePref = if (KeyboardWanderPrefs.isOfflineVoiceMode(prefs.voiceEngineMode)) {
            prefs.voiceEngineMode
        } else {
            safePreferredOffline
        }

        return when (source) {
            VoiceSource.GOOGLE -> {
                if (!voiceAvailability.speechServiceReady) {
                    return noOp(
                        preferredOffline = currentOfflinePref,
                        blockedMessage = AppI18n.t("basic.err.no_sys_voice", "此裝置未偵測到可用的系統／Google 語音辨識服務，請點選下方任一離線語音包下載使用。"),
                    )
                }
                ProjectionMutation(
                    applyToPrefs = { cur ->
                        cur.copy(voiceEngineMode = KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM)
                    },
                    revertPrefs = null,
                    nextPreferredOfflineVoiceMode = currentOfflinePref,
                    undoLabel = null,
                )
            }

            VoiceSource.OFFLINE -> {
                if (!voiceAvailability.anyOfflineReady) {
                    return noOp(
                        preferredOffline = currentOfflinePref,
                        blockedMessage = AppI18n.t("basic.err.no_offline_voice", "尚未安裝任何離線語音模型，請點選下方任一語音包進行下載。"),
                    )
                }
                val resolvedOfflineMode = when {
                    voiceAvailability.isModeReady(currentOfflinePref) -> currentOfflinePref
                    voiceAvailability.zipformerCtcInstalled -> KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC
                    voiceAvailability.fireRedCtcInstalled -> KeyboardWanderPrefs.VOICE_FIRERED_CTC
                    voiceAvailability.tinyAsrInstalled -> KeyboardWanderPrefs.VOICE_TINYASR
                    else -> currentOfflinePref
                }
                ProjectionMutation(
                    applyToPrefs = { cur -> cur.copy(voiceEngineMode = resolvedOfflineMode) },
                    revertPrefs = null,
                    nextPreferredOfflineVoiceMode = resolvedOfflineMode,
                    undoLabel = null,
                )
            }
        }
    }

    private fun handleSelectOfflinePackAction(
        prefs: KeyboardWanderPrefs,
        safePreferredOffline: Int,
        voiceAvailability: VoiceAvailability,
        targetMode: Int,
    ): ProjectionMutation {
        val isTargetPack = KeyboardWanderPrefs.isOfflineVoiceMode(targetMode)
        if (!isTargetPack) {
            return noOp(safePreferredOffline, blockedMessage = AppI18n.t("basic.err.unsupported_pack", "不支援的離線語音包"))
        }
        if (!voiceAvailability.isModeReady(targetMode)) {
            return noOp(safePreferredOffline, blockedMessage = AppI18n.t("basic.err.pack_not_installed", "該離線語音包尚未下載安裝"))
        }
        return ProjectionMutation(
            applyToPrefs = { cur -> cur.copy(voiceEngineMode = targetMode) },
            revertPrefs = null,
            nextPreferredOfflineVoiceMode = targetMode,
            undoLabel = null,
        )
    }

    /**
     * Pure deep-link router for :ime / notification intents.
     * Priority: CLIPBOARD > TRANSLATE > VOICE_PUNCT > VOICE > HANDWRITING.
     */
    fun resolveDeepLink(
        scrollToClipboard: Boolean,
        scrollToTranslate: Boolean,
        missingTranslateLangs: List<String>,
        scrollToVoice: Boolean,
        anyVoiceModelReady: Boolean,
        scrollToHandwriting: Boolean,
        scrollToVoicePunct: Boolean = false,
    ): DeepLinkTarget? {
        if (scrollToClipboard) {
            return DeepLinkTarget(
                primaryTab = TAB_ADVANCED,
                anchor = DeepLinkAnchor.ADV_GESTURES_CLIPBOARD,
                advancedCategoryId = "gestures",
                sectionHint = "clipboard",
            )
        }
        if (scrollToTranslate) {
            val cleanedLangs = missingTranslateLangs.map { it.trim() }.filter { it.isNotEmpty() }
            val allInBasicFour = cleanedLangs.isNotEmpty() && cleanedLangs.all { it in BASIC_TRANSLATE_LANGS }
            return if (allInBasicFour) {
                DeepLinkTarget(
                    primaryTab = TAB_BASIC,
                    anchor = DeepLinkAnchor.BASIC_CARD_6_TRANSLATE,
                    advancedCategoryId = null,
                    sectionHint = "translate",
                )
            } else {
                DeepLinkTarget(
                    primaryTab = TAB_ADVANCED,
                    anchor = DeepLinkAnchor.ADV_OFFLINE_AI_TRANSLATE,
                    advancedCategoryId = "offline_ai",
                    sectionHint = "translate",
                )
            }
        }
        if (scrollToVoicePunct) {
            return DeepLinkTarget(
                primaryTab = TAB_ADVANCED,
                anchor = DeepLinkAnchor.ADV_OFFLINE_AI_VOICE_PUNCT,
                advancedCategoryId = "offline_ai",
                sectionHint = "voice_punct",
            )
        }
        if (scrollToVoice) {
            return if (!anyVoiceModelReady) {
                DeepLinkTarget(
                    primaryTab = TAB_BASIC,
                    anchor = DeepLinkAnchor.BASIC_CARD_5_VOICE,
                    advancedCategoryId = null,
                    sectionHint = "voice",
                )
            } else {
                DeepLinkTarget(
                    primaryTab = TAB_ADVANCED,
                    anchor = DeepLinkAnchor.ADV_OFFLINE_AI_VOICE,
                    advancedCategoryId = "offline_ai",
                    sectionHint = "voice",
                )
            }
        }
        if (scrollToHandwriting) {
            return DeepLinkTarget(
                primaryTab = TAB_BASIC,
                anchor = DeepLinkAnchor.BASIC_CARD_5_HANDWRITING,
                advancedCategoryId = null,
                sectionHint = "handwriting",
            )
        }
        return null
    }

    internal fun sanitizeOfflineVoiceMode(mode: Int): Int =
        if (KeyboardWanderPrefs.isOfflineVoiceMode(mode)) {
            mode
        } else {
            KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC
        }

    private fun noOp(preferredOffline: Int, blockedMessage: String?): ProjectionMutation =
        ProjectionMutation(
            applyToPrefs = { it },
            revertPrefs = null,
            nextPreferredOfflineVoiceMode = preferredOffline,
            undoLabel = null,
            blockedMessage = blockedMessage,
        )
}

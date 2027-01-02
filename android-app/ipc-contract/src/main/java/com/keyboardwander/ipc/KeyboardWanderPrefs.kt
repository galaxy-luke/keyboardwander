package com.keyboardwander.ipc

import android.content.Context
import android.os.Process
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.util.Properties

/**
 * Cross-process, Direct-Boot (DE) safe configuration store.
 * Uses FileChannel cross-process locking + PID/nanotime unique temp file + fsync + atomic rename
 * so concurrent writes from :ime and :app-settings never truncate or corrupt preferences.
 */
data class KeyboardWanderPrefs(
    val heightPercent: Int = 100,             // 75..140
    val fontScalePercent: Int = 100,          // 80..140
    val subLabelScalePercent: Int = DEFAULT_SUB_LABEL_SCALE_PERCENT, // 70..160 % top-right & bottom-right corner sub-symbol & stamp scale
    val keyCornerRadiusDp: Int = 5,           // 0..14 dp customizable keycap corner radius
    val keyGapDp: Int = DEFAULT_KEY_GAP_DP,   // 0..10 dp horizontal inter-key gap (expands smart boundary sensing zone)
    val rowGapDp: Int = DEFAULT_ROW_GAP_DP,   // 0..12 dp vertical inter-row gap (expands smart boundary sensing zone)
    val keyGapBoundarySensing: Boolean = true, // true = 8-direction overlap-weighted gap sensing (zero missed taps); false = nearest-edge distance
    val touchBiasLeftXHalfDp: Int = 0,        // -12..+12 (-6.0..+6.0 dp) left-half horizontal hit compensation
    val touchBiasLeftYHalfDp: Int = 0,        // -12..+12 (-6.0..+6.0 dp) left-half vertical hit compensation
    val touchBiasRightXHalfDp: Int = 0,       // -12..+12 (-6.0..+6.0 dp) right-half horizontal hit compensation
    val touchBiasRightYHalfDp: Int = 0,       // -12..+12 (-6.0..+6.0 dp) right-half vertical hit compensation
    val touchBiasGridHalfDp: String = "",     // Optional 3x4 (12-zone, 24 half-dp ints) spatial bilinear touch bias field
    val touchBiasPromptDismissed: Boolean = false, // One-shot first-run calibration prompt guard (resets only on reinstall)
    val resizeEditorMode: Int = 0,            // 0 = numeric sliders, 1 = SwiftKey-style live visual drag
    val zhInputMode: Int = ZH_MODE_DAQIAN_41, // 0=Daqian41, 1=Zhuyin3x4, 2=5-Stroke, 3=FullPinyin, 4=DoublePinyin, 5=ETen26, 6=Hsu26
    val doublePinyinScheme: Int = 1,          // 1 = 小鶴, 2 = 自然碼, 3 = 微軟, 4 = 國標/智能ABC
    val fuzzyPinyinMask: Int = 0,             // Bitmask of 11 Fuzzy Pinyin pairs (FK_FUZZY_*)
    val candidateFontSp: Int = 20,            // 14..32 sp (senior-friendly candidate/recommendation cards)
    val bottomOffsetDp: Int = DEFAULT_BOTTOM_OFFSET_DP, // 0..160 dp (WindowInsets auto-clears system nav bar; optional extra lift)
    val sideEdgePaddingDp: Int = DEFAULT_SIDE_EDGE_PADDING_DP, // 0..20 dp symmetric phone-case bezel clearance
    val sideMarginLeftDp: Int = 0,            // 0..90 dp (SwiftKey left edge resize / one-handed right align)
    val sideMarginRightDp: Int = 0,           // 0..90 dp (SwiftKey right edge resize / one-handed left align)
    val oneHandedMode: Int = ONE_HANDED_OFF,  // 0 = OFF, 1 = LEFT, 2 = RIGHT
    val lastOneHandedSide: Int = ONE_HANDED_RIGHT, // Remembered side (LEFT or RIGHT) restored on keyboard toggle
    val oneHandedWidthPercent: Int = DEFAULT_ONE_HANDED_WIDTH_PERCENT, // 72..88 % of safe screen width
    val oneHandedHeightPercent: Int = DEFAULT_HEIGHT_PERCENT,          // 75..140 % (isolated from Normal & Floating)
    val floatingModeEnabled: Boolean = false, // Opt-in Gboard-style draggable rounded floating keyboard
    val floatingWidthPercent: Int = DEFAULT_FLOATING_WIDTH_PERCENT,    // 62..96 % of safe screen width
    val floatingHeightPercent: Int = DEFAULT_HEIGHT_PERCENT,           // 75..140 % (isolated from Normal & One-Handed)
    val floatingOffsetXDp: Int = 0,           // -300..300 dp from horizontal center
    val floatingOffsetYDp: Int = DEFAULT_FLOATING_OFFSET_Y_DP, // 0..600 dp lifted above bottom safe inset (0 = docked at bottom)
    val showToolbarOneHandedIcon: Boolean = false, // Default OFF: user opts in via Settings
    val showToolbarFloatingIcon: Boolean = false,  // Default OFF: user opts in via Settings
    val longPressMs: Int = 340,               // 150..650
    val hapticEnabled: Boolean = true,
    val hapticDurationMs: Int = 14,           // 5..40 ms tactile pulse duration
    val hapticAmplitudePercent: Int = 65,     // 10..100 % vibration intensity (scaled when hardware supports amplitude control)
    val hapticWaveformMode: Int = HAPTIC_WAVE_CRISP, // 0 = crisp one-shot, 1 = tactile dual pulse, 2 = soft ramp
    val keySoundEnabled: Boolean = false,     // Off by default; native or synthesized low-latency key tap sound
    val keySoundVolume: Int = 50,             // 0..100 % relative key tap sound volume
    val keySoundProfile: Int = SOUND_PROFILE_SYSTEM, // 0=System, 1=SoftTap, 2=MechRed, 3=MechBrown, 4=MechBlue
    val keySoundPitchPercent: Int = 100,      // 80..125 % key sound pitch / tonal brightness
    val glideTypingEnabled: Boolean = true,   // Offline English QWERTY swipe/glide typing
    val zhuyinGlideEnabled: Boolean = true,   // Offline Zhuyin glide typing (Daqian 41 / ETen 26 / Hsu 26)
    val glideTrailEnabled: Boolean = true,    // Show smooth fading trail while gliding
    val glideSensitivity: Int = 1,            // 0 = 精準(低), 1 = 標準(中), 2 = 靈敏(高)
    val financialAutoArmorEnabled: Boolean = true, // Auto-enable Offline Armor inside banking/wallet/password apps
    val recentEmojisCsv: String = "",         // Local recent Unicode emojis (never updated in Armor/Incognito)
    val doubleSpacePeriod: Boolean = true,
    val flickDownSymbols: Boolean = true,
    val commaFlickDownVoice: Boolean = true,  // Flick-down on [，]/[,] launches voice (disabled in Password/Armor)
    val hideZhuyinPeriodKey: Boolean = true,  // Hide bottom-row [。] on Zhuyin layouts to widen & center Spacebar; swaps [，] bottom-right flick-down from Mic -> [。]
    val zhuyinFlickMode: Int = FLICK_MODE_OFF, // 0=Single corner (up/down sym), 1=Up EN / Down Sym, 2=Up Sym / Down EN
    val englishFlickMode: Int = DEFAULT_ENGLISH_FLICK_MODE, // 0=Single corner, 1=Up Opposite Case / Down Sym (default), 2=Up Sym / Down Opposite Case
    val showGlobeKey: Boolean = false,        // Off by default (system bar already shows globe)
    val showTopToolbar: Boolean = true,       // Show top utility bar (can hide completely)
    val toolbarAutoCollapse: Boolean = true,  // Collapse top bar when idle; auto-expands on copy/typing/tools
    val showCandidateBar: Boolean = true,     // Master toggle for candidate / association bar (OFF = completely hidden)
    val candidateAutoCollapse: Boolean = true, // Collapse candidate strip when empty; auto-expands when candidates exist
    val zhNextWordPredictions: Boolean = true, // Show Chinese post-commit associated next-word suggestions
    val zhuyinShorthandEnabled: Boolean = true, // Show toneless / single-symbol / initial-only Zhuyin predictions before tone key
    val zhuyinOrderTolerance: Boolean = true,   // Daqian 41-key out-of-order transposition tolerance (Track R)
    val zhuyinSegmentEditEnabled: Boolean = true, // Interactive ReadingGrid segment editing in long sentences
    val zhuyinFirstSymbolContextAssoc: Boolean = true, // Context-aware prev 1-2 char association on 1st Bopomofo symbol
    val zhuyinNeighborRepairLevel: Int = ZHUYIN_REPAIR_CONSERVATIVE, // 0=Off, 1=Conservative (default), 2=Balanced, 3=Aggressive
    val zhuyinInvalidAlertHaptic: Boolean = true, // Short reject vibration when completed Zhuyin syllable has no valid character
    val zhuyinInvalidAlertFlash: Boolean = true,  // Brief red border flash on floating Bopomofo pill
    val zhuyinInvalidAlertSound: Boolean = false, // Optional gentle local alert tone (OFF by default)
    val offlinePunctSuggestEnabled: Boolean = false, // Optional non-destructive 1-tap offline punctuation chip (default OFF)
    val englishSuggestionsEnabled: Boolean = true, // Show English spelling suggestion cards (OFF = raw direct char output)
    val englishAutoCorrect: Boolean = false,  // Off by default: Space keeps literal typed letters (e.g. 'fo' stays 'fo')
    val perAppLanguageMemory: Boolean = true, // Remember per-app CN/EN & Trad/Simp state in RAM only (Zero-PII)
    val showToolbarVoiceIcon: Boolean = true, // Shown by default to the right of [a文] on TopToolbar; hidden in password/armor modes
    val numberRowZhuyin: Boolean = false,     // Permanent 1-0 row above Daqian 41-key
    val numberRowEnglish: Boolean = false,    // Permanent 1-0 row above English QWERTY
    val zhuyinMixedEnglish: Boolean = false,  // Off by default: pure Zhuyin output; opt-in for CN/EN mixed typing + QWERTY legends
    val showCursorArrows: Boolean = true,     // Precision [◄] [►] nudge buttons on candidate bar
    val clipboardHistoryEnabled: Boolean = true,  // Armored RAM-only clipboard + AES-GCM pinned snippets
    val clipboardTtlMinutes: Int = 15,        // 5 / 15 / 30 minutes auto-burn
    val showToolbarTranslateIcon: Boolean = true, // Show [a文] 100% offline live translate button on TopToolbar
    val translateSourceLang: String = "zh",   // Source language code (TranslateLanguageCatalog)
    val translateTargetLang: String = "en",   // Target language code (TranslateLanguageCatalog)
    val emailHistoryEnabled: Boolean = true,  // Remember used emails/domains locally for priority '@' suggestions
    val autoLearnDictEnabled: Boolean = true, // Auto-promote repeated typing phrases & voice corrections into SQLCipher UserDb
    val openccRegionalIdioms: Boolean = true, // true: tw2sp/s2twp (軟體↔软件), false: char-only
    val voiceEngineMode: Int = VOICE_ZIPFORMER_CTC, // 1 = Apache-2.0 Zipformer-CTC 2025 (~350 MB, Mid/default), 3 = Apache-2.0 FireRedASR2-CTC (~740 MB, High), 4 = Opt-in Google/System Voice IME
    val voiceCompactMode: Boolean = true,     // Default: hide full keyboard during voice + 2-row candidates for max screen visibility
    val voiceSilenceTimeoutSec: Int = 8,      // 5..15s continuous no-human-speech auto-stop
    val voiceNoiseFilterLevel: Int = 2,       // 1 = relaxed (0.35), 2 = standard (0.45), 3 = strong (0.62)
    val voiceCapsuleColor: Int = DEFAULT_VOICE_CAPSULE_COLOR, // 1..10 (default 5 = 海鹽薄荷)
    val voiceSpokenPunctuationEnabled: Boolean = false, // Spoken punctuation conversion (default OFF)
    val voicePunctPromptDismissed: Boolean = false,     // True once user answers the first-time voice punctuation prompt
    val voiceBuiltinPunctMask: Int = VOICE_PUNCT_MASK_ALL, // 8-bit mask for built-in spoken punctuation symbols
    val handwritingInkColor: Int = DEFAULT_HANDWRITING_INK_COLOR, // 1..10; default 2 = Theme Accent (主題亮色)
    val handwritingShowBopomofo: Boolean = true, // Annotate single-char handwriting candidates with Zhuyin reading
    val handwritingAutoCommitMs: Int = 700,   // 400..1600ms pause after last stroke -> auto-commit & clear canvas
    val handwritingAdaptiveSpeed: Boolean = true, // Auto-learn & adapt auto-commit pause to user's writing rhythm
    val debugPerfHudEnabled: Boolean = false, // Live RAM & CPU telemetry strip above keyboard
    val pixelBoardDevUnlocked: Boolean = false, // Hidden dev feature unlocked by numeric code *7533967#
    val pixelBoardEnabled: Boolean = true,      // Default ON for general users (fixed bundled safe pack, 25% independent chance); toggle hidden in Dev Mode
    val pixelBoardPushEnabled: Boolean = false, // Strictly OFF by default; gates cloud pixel pack push checks/downloads in Dev Mode
    val pixelBoardDurationMs: Int = PIXEL_BOARD_DURATION_PACK_DEFAULT, // 0 = play once + hold 1s + CRT close (default); -1 = persistent until Space tap / hide; 600..60000 = override (ms)
    val enabledExtLangsCsv: String = "",      // Comma-separated ExtLanguageCatalog IDs (empty = zero impact to zh/en users)
    val activeExtLang: String = "",           // Last active external language ID (must be in enabledExtLangsCsv)
    val quickLangCapsuleCsv: String = ExtLanguageCatalog.DEFAULT_QUICK_CAPSULE_CSV, // Up to 5 finger-held quick capsule IDs
    val appUiLang: String = AppLocaleResolver.LANG_SYSTEM, // "system" (auto-detect) or one of 19 AppLocaleResolver slugs
    val themeId: String = ThemeCatalog.SYSTEM_AUTO_ID, // "system_auto" or one of 26 ThemeCatalog IDs
    val flickLeft: String = QuickFlickCatalog.DEFAULT_LEFT,
    val flickUpLeft: String = QuickFlickCatalog.DEFAULT_UP_LEFT,
    val flickUp: String = QuickFlickCatalog.DEFAULT_UP,
    val flickUpRight: String = QuickFlickCatalog.DEFAULT_UP_RIGHT,
    val flickRight: String = QuickFlickCatalog.DEFAULT_RIGHT,
    val flickDownRight: String = QuickFlickCatalog.DEFAULT_DOWN_RIGHT,
    val flickDown: String = QuickFlickCatalog.DEFAULT_DOWN,
    val flickDownLeft: String = QuickFlickCatalog.DEFAULT_DOWN_LEFT,
) {
    fun vadThresholdX100(): Int = when (voiceNoiseFilterLevel) {
        1 -> 35
        3 -> 62
        else -> 45
    }

    fun activeHeightPercent(): Int = when {
        floatingModeEnabled -> floatingHeightPercent.coerceIn(HEIGHT_MIN_PERCENT, HEIGHT_MAX_PERCENT)
        oneHandedMode == ONE_HANDED_LEFT || oneHandedMode == ONE_HANDED_RIGHT ->
            oneHandedHeightPercent.coerceIn(HEIGHT_MIN_PERCENT, HEIGHT_MAX_PERCENT)
        else -> heightPercent.coerceIn(HEIGHT_MIN_PERCENT, HEIGHT_MAX_PERCENT)
    }

    fun withFloatingPositionReset(): KeyboardWanderPrefs = copy(
        floatingOffsetXDp = 0,
        floatingOffsetYDp = DEFAULT_FLOATING_OFFSET_Y_DP,
    )

    fun effectiveEnabledExtLangs(featureEnabled: Boolean = KwFeatureFlags.MULTILINGUAL): List<String> =
        if (!featureEnabled) emptyList() else ExtLanguageCatalog.parseEnabledIds(enabledExtLangsCsv)

    fun effectiveActiveExtLang(featureEnabled: Boolean = KwFeatureFlags.MULTILINGUAL): String =
        if (!featureEnabled) "" else ExtLanguageCatalog.sanitizeActiveId(activeExtLang, effectiveEnabledExtLangs(true))

    fun effectiveQuickLangCapsuleIds(featureEnabled: Boolean = KwFeatureFlags.MULTILINGUAL): List<String> =
        ExtLanguageCatalog.parseQuickCapsuleIds(quickLangCapsuleCsv, effectiveEnabledExtLangs(featureEnabled))

    companion object {
        const val CURRENT_SCHEMA_VERSION = 38
        const val DEFAULT_BOTTOM_OFFSET_DP = 0
        private const val LEGACY_DEFAULT_BOTTOM_OFFSET_DP = 46
        const val HEIGHT_MIN_PERCENT = 75
        const val HEIGHT_MAX_PERCENT = 140
        const val DEFAULT_HEIGHT_PERCENT = 100
        const val DEFAULT_ONE_HANDED_WIDTH_PERCENT = 80
        const val DEFAULT_FLOATING_WIDTH_PERCENT = 78
        const val ZHUYIN_REPAIR_OFF = 0
        const val ZHUYIN_REPAIR_CONSERVATIVE = 1
        const val ZHUYIN_REPAIR_BALANCED = 2
        const val ZHUYIN_REPAIR_AGGRESSIVE = 3
        const val ONE_HANDED_OFF = 0
        const val ONE_HANDED_LEFT = 1
        const val ONE_HANDED_RIGHT = 2
        const val ONE_HANDED_WIDTH_MIN = 72
        const val ONE_HANDED_WIDTH_MAX = 88
        const val FLOATING_WIDTH_MIN = 62
        const val FLOATING_WIDTH_MAX = 96
        const val FLOATING_OFFSET_X_MIN_DP = -300
        const val FLOATING_OFFSET_X_MAX_DP = 300
        const val FLOATING_OFFSET_Y_MIN_DP = 0
        const val FLOATING_OFFSET_Y_MAX_DP = 600
        const val DEFAULT_FLOATING_OFFSET_Y_DP = 0
        const val PIXEL_BOARD_DURATION_PACK_DEFAULT = 0
        const val PIXEL_BOARD_DURATION_PERSISTENT = -1
        const val PIXEL_BOARD_DURATION_MIN_MS = 600
        const val PIXEL_BOARD_DURATION_MAX_MS = 60_000
        const val TOUCH_BIAS_MIN_HALF_DP = -12 // -6.0 dp
        const val TOUCH_BIAS_MAX_HALF_DP = 12  // +6.0 dp
        const val TOUCH_BIAS_PRESET_LEFT_X = -2
        const val TOUCH_BIAS_PRESET_LEFT_Y = -4
        const val TOUCH_BIAS_PRESET_RIGHT_X = 2
        const val TOUCH_BIAS_PRESET_RIGHT_Y = -4
        const val TOUCH_BIAS_GRID_ROWS = 3
        const val TOUCH_BIAS_GRID_COLS = 4
        const val TOUCH_BIAS_GRID_ZONES = TOUCH_BIAS_GRID_ROWS * TOUCH_BIAS_GRID_COLS // 12
        const val FLICK_MODE_OFF = 0
        const val FLICK_MODE_UP_ALT_DOWN_SYM = 1
        const val FLICK_MODE_UP_SYM_DOWN_ALT = 2
        const val DEFAULT_ENGLISH_FLICK_MODE = FLICK_MODE_UP_ALT_DOWN_SYM
        const val DEFAULT_SUB_LABEL_SCALE_PERCENT = 100
        const val DEFAULT_KEY_GAP_DP = 5
        const val DEFAULT_ROW_GAP_DP = 6
        private const val LEGACY_DEFAULT_KEY_GAP_DP = 3
        private const val LEGACY_DEFAULT_ROW_GAP_DP = 5
        const val DEFAULT_SIDE_EDGE_PADDING_DP = 4
        const val VOICE_ZIPFORMER_CTC = 1
        const val VOICE_FIRERED_CTC = 3
        const val VOICE_GOOGLE_SYSTEM = 4
        const val VOICE_TINYASR = 5

        fun isOfflineVoiceMode(mode: Int): Boolean =
            mode == VOICE_ZIPFORMER_CTC || mode == VOICE_FIRERED_CTC || mode == VOICE_TINYASR

        fun isValidVoiceMode(mode: Int): Boolean =
            isOfflineVoiceMode(mode) || mode == VOICE_GOOGLE_SYSTEM

        fun normalizePixelBoardDurationMs(raw: Int): Int = when {
            raw == PIXEL_BOARD_DURATION_PERSISTENT -> PIXEL_BOARD_DURATION_PERSISTENT
            raw <= 0 -> PIXEL_BOARD_DURATION_PACK_DEFAULT
            else -> raw.coerceIn(PIXEL_BOARD_DURATION_MIN_MS, PIXEL_BOARD_DURATION_MAX_MS)
        }

        /**
         * Parses a 24-integer CSV string representing 12 spatial zones (3 rows x 4 cols) of `(dx, dy)`
         * in 0.5 dp units (`-12..+12`). Returns null if empty or malformed.
         */
        fun parseTouchBiasGridHalfDp(raw: String): IntArray? {
            if (raw.isBlank()) return null
            val parts = raw.split(',')
            if (parts.size != TOUCH_BIAS_GRID_ZONES * 2) return null
            val out = IntArray(TOUCH_BIAS_GRID_ZONES * 2)
            for (i in out.indices) {
                val v = parts[i].trim().toIntOrNull() ?: return null
                out[i] = v.coerceIn(TOUCH_BIAS_MIN_HALF_DP, TOUCH_BIAS_MAX_HALF_DP)
            }
            return out
        }

        fun encodeTouchBiasGridHalfDp(values: IntArray?): String {
            if (values == null || values.size != TOUCH_BIAS_GRID_ZONES * 2) return ""
            val sb = StringBuilder(values.size * 3)
            for (i in values.indices) {
                if (i > 0) sb.append(',')
                sb.append(values[i].coerceIn(TOUCH_BIAS_MIN_HALF_DP, TOUCH_BIAS_MAX_HALF_DP))
            }
            return sb.toString()
        }

        fun normalizeTouchBiasGridHalfDp(raw: String?): String {
            val parsed = parseTouchBiasGridHalfDp(raw.orEmpty()) ?: return ""
            return encodeTouchBiasGridHalfDp(parsed)
        }
        const val ZH_MODE_DAQIAN_41 = 0
        const val ZH_MODE_ZHUYIN_3X4 = 1
        const val ZH_MODE_STROKE = 2
        const val ZH_MODE_PINYIN_FULL = 3
        const val ZH_MODE_PINYIN_DOUBLE = 4
        const val ZH_MODE_ZHUYIN_ETEN26 = 5
        const val ZH_MODE_ZHUYIN_HSU26 = 6
        const val DOUBLE_PINYIN_XIAOHE = 1
        const val DOUBLE_PINYIN_ZIRANMA = 2
        const val DOUBLE_PINYIN_MSPY = 3
        const val DOUBLE_PINYIN_GUOBIAO = 4
        const val VOICE_CAPSULE_COLOR_RED = 1
        const val VOICE_CAPSULE_COLOR_CYAN = 2
        const val VOICE_CAPSULE_COLOR_GREEN = 3
        const val VOICE_CAPSULE_COLOR_ORANGE = 4
        const val VOICE_CAPSULE_COLOR_SEA_SALT_MINT = 5
        const val VOICE_CAPSULE_COLOR_MINT_GREEN = 6
        const val VOICE_CAPSULE_COLOR_SAKURA_PINK = 7
        const val VOICE_CAPSULE_COLOR_CREAM_BEIGE = 8
        const val VOICE_CAPSULE_COLOR_LAVENDER = 9
        const val VOICE_CAPSULE_COLOR_MIST_BLUE = 10
        const val DEFAULT_VOICE_CAPSULE_COLOR = VOICE_CAPSULE_COLOR_SEA_SALT_MINT

        const val HAPTIC_WAVE_CRISP = 0
        const val HAPTIC_WAVE_TACTILE_DUAL = 1
        const val HAPTIC_WAVE_SOFT = 2

        const val SOUND_PROFILE_SYSTEM = 0
        const val SOUND_PROFILE_SOFT_TAP = 1
        const val SOUND_PROFILE_MECH_RED = 2
        const val SOUND_PROFILE_MECH_BROWN = 3
        const val SOUND_PROFILE_MECH_BLUE = 4

        const val VOICE_PUNCT_COMMA = 1 shl 0
        const val VOICE_PUNCT_PERIOD = 1 shl 1
        const val VOICE_PUNCT_QUESTION = 1 shl 2
        const val VOICE_PUNCT_EXCLAIM = 1 shl 3
        const val VOICE_PUNCT_COLON = 1 shl 4
        const val VOICE_PUNCT_SEMICOLON = 1 shl 5
        const val VOICE_PUNCT_ENUM_COMMA = 1 shl 6
        const val VOICE_PUNCT_NEWLINE = 1 shl 7
        const val VOICE_PUNCT_MASK_ALL = 0xFF

        /**
         * Listening capsule fill colors (indices 1..10; 1..4 preserved for backward compatibility).
         * Every color pairs with [VOICE_CAPSULE_BAR_COLORS] and satisfies WCAG 2.1 non-text
         * contrast >= 3.0:1 (pastel colors 5..10 exceed >= 5.3:1).
         */
        val VOICE_CAPSULE_COLORS: List<Int> = listOf(
            0xFFE11D48.toInt(), // 1: 警示紅 (vs #FFFFFF = 4.70:1)
            0xFF0284C7.toInt(), // 2: 亮海青 (vs #FFFFFF = 4.10:1)
            0xFF059669.toInt(), // 3: 訊號翠綠 (vs #FFFFFF = 3.77:1)
            0xFFEA580C.toInt(), // 4: 暖亮橘 (vs #FFFFFF = 3.56:1)
            0xFFA8DCD2.toInt(), // 5: 海鹽薄荷 (default, vs #0B524B = 5.96:1)
            0xFF9BEAC2.toInt(), // 6: 薄荷綠 (vs #065F46 = 5.47:1)
            0xFFF9C5D5.toInt(), // 7: 櫻花粉 (vs #9A1B4D = 5.30:1)
            0xFFF3E3C3.toInt(), // 8: 奶油米黃 (vs #6E4412 = 6.64:1)
            0xFFD8CCF8.toInt(), // 9: 薰衣草紫 (vs #4C1D95 = 7.26:1)
            0xFFBFDDFB.toInt(), // 10: 天空霧藍 (vs #1E40AF = 6.21:1)
        )

        /**
         * Paired equalizer-bar & checkmark foreground colors matching [VOICE_CAPSULE_COLORS].
         * Vivid capsules (1..4) use pure white; pastel capsules (5..10) use deep matching ink.
         */
        val VOICE_CAPSULE_BAR_COLORS: List<Int> = listOf(
            0xFFFFFFFF.toInt(), // 1: 警示紅
            0xFFFFFFFF.toInt(), // 2: 亮海青
            0xFFFFFFFF.toInt(), // 3: 訊號翠綠
            0xFFFFFFFF.toInt(), // 4: 暖亮橘
            0xFF0B524B.toInt(), // 5: 海鹽薄荷
            0xFF065F46.toInt(), // 6: 薄荷綠
            0xFF9A1B4D.toInt(), // 7: 櫻花粉
            0xFF6E4412.toInt(), // 8: 奶油米黃
            0xFF4C1D95.toInt(), // 9: 薰衣草紫
            0xFF1E40AF.toInt(), // 10: 天空霧藍
        )

        val VOICE_CAPSULE_COLOR_NAMES: List<String> = listOf(
            "警示紅",
            "亮海青",
            "訊號翠綠",
            "暖亮橘",
            "海鹽薄荷",
            "薄荷綠",
            "櫻花粉",
            "奶油米黃",
            "薰衣草紫",
            "天空霧藍",
        )

        /** Display order in Settings swatch grid (default 海鹽薄荷 first, pastel row then vivid row). */
        val VOICE_CAPSULE_DISPLAY_ORDER: List<Int> = listOf(5, 6, 7, 8, 9, 10, 1, 2, 3, 4)

        const val HANDWRITING_INK_MAGENTA = 1
        const val HANDWRITING_INK_THEME_ACCENT = 2
        const val HANDWRITING_INK_HIGH_CONTRAST = 3
        const val HANDWRITING_INK_SKY_BLUE = 4
        const val HANDWRITING_INK_EMERALD = 5
        const val HANDWRITING_INK_AMBER = 6
        const val HANDWRITING_INK_CORAL_ORANGE = 7
        const val HANDWRITING_INK_SAKURA_ROSE = 8
        const val HANDWRITING_INK_LAVENDER = 9
        const val HANDWRITING_INK_LIME = 10
        const val HANDWRITING_INK_MAX_COLOR = 10
        const val DEFAULT_HANDWRITING_INK_COLOR = HANDWRITING_INK_THEME_ACCENT

        /** Display order in Settings 2x5 swatch grid (default 主題亮色 first). */
        val HANDWRITING_INK_DISPLAY_ORDER: List<Int> = listOf(2, 3, 1, 8, 7, 6, 10, 5, 4, 9)

        fun handwritingInkColorName(colorMode: Int): String = when (colorMode) {
            HANDWRITING_INK_MAGENTA -> AppI18n.t("hw.ink.1", "霓虹紫紅")
            HANDWRITING_INK_THEME_ACCENT -> AppI18n.t("hw.ink.2", "主題亮色")
            HANDWRITING_INK_HIGH_CONTRAST -> AppI18n.t("hw.ink.3", "高對比")
            HANDWRITING_INK_SKY_BLUE -> AppI18n.t("hw.ink.4", "天空青藍")
            HANDWRITING_INK_EMERALD -> AppI18n.t("hw.ink.5", "翡翠薄荷")
            HANDWRITING_INK_AMBER -> AppI18n.t("hw.ink.6", "暖陽琥珀")
            HANDWRITING_INK_CORAL_ORANGE -> AppI18n.t("hw.ink.7", "珊瑚亮橘")
            HANDWRITING_INK_SAKURA_ROSE -> AppI18n.t("hw.ink.8", "櫻花桃紅")
            HANDWRITING_INK_LAVENDER -> AppI18n.t("hw.ink.9", "薰衣草紫")
            HANDWRITING_INK_LIME -> AppI18n.t("hw.ink.10", "青檸亮綠")
            else -> AppI18n.t("hw.ink.2", "主題亮色")
        }

        /** Single source of truth for handwriting stroke color across IME pad, fullscreen overlay, and Settings swatches. */
        fun resolveHandwritingInkColor(
            colorMode: Int,
            isDark: Boolean,
            accentBg: Int,
            keyMainText: Int,
        ): Int = when (colorMode) {
            HANDWRITING_INK_MAGENTA -> if (isDark) 0xFFE040FB.toInt() else 0xFFB81D9C.toInt()
            HANDWRITING_INK_THEME_ACCENT -> {
                if (isDark) {
                    val r = ((accentBg ushr 16) and 0xFF) / 255.0
                    val g = ((accentBg ushr 8) and 0xFF) / 255.0
                    val b = (accentBg and 0xFF) / 255.0
                    val lum = 0.2126 * r + 0.7152 * g + 0.0722 * b
                    if (lum >= 0.18) accentBg else 0xFF4FC3F7.toInt()
                } else {
                    accentBg
                }
            }
            HANDWRITING_INK_HIGH_CONTRAST -> keyMainText
            HANDWRITING_INK_SKY_BLUE -> if (isDark) 0xFF38BDF8.toInt() else 0xFF0284C7.toInt()
            HANDWRITING_INK_EMERALD -> if (isDark) 0xFF34D399.toInt() else 0xFF059669.toInt()
            HANDWRITING_INK_AMBER -> if (isDark) 0xFFFBBF24.toInt() else 0xFFD97706.toInt()
            HANDWRITING_INK_CORAL_ORANGE -> if (isDark) 0xFFFB923C.toInt() else 0xFFEA580C.toInt()
            HANDWRITING_INK_SAKURA_ROSE -> if (isDark) 0xFFFB7185.toInt() else 0xFFE11D48.toInt()
            HANDWRITING_INK_LAVENDER -> if (isDark) 0xFFA78BFA.toInt() else 0xFF7C3AED.toInt()
            HANDWRITING_INK_LIME -> if (isDark) 0xFFA3E635.toInt() else 0xFF4D7C0F.toInt()
            else -> if (isDark) 0xFF4FC3F7.toInt() else accentBg
        }

        fun resolveVoiceCapsuleColor(colorIndex: Int): Int =
            VOICE_CAPSULE_COLORS[colorIndex.coerceIn(1, VOICE_CAPSULE_COLORS.size) - 1]

        fun resolveVoiceCapsuleBarColor(colorIndex: Int): Int =
            VOICE_CAPSULE_BAR_COLORS[colorIndex.coerceIn(1, VOICE_CAPSULE_BAR_COLORS.size) - 1]

        fun voiceCapsuleColorName(colorIndex: Int): String {
            val idx = colorIndex.coerceIn(1, VOICE_CAPSULE_COLOR_NAMES.size)
            return AppI18n.t("voice.cap.$idx", VOICE_CAPSULE_COLOR_NAMES[idx - 1])
        }

        private const val FILE_NAME = "fk_prefs.properties"
        private const val LOCK_NAME = "fk_prefs.lock"
        private const val METRICS_FILE_NAME = "fk_ime_metrics.json"
        private const val METRICS_LOCK_NAME = "fk_ime_metrics.lock"
        private const val VOICE_DIAG_FILE_NAME = "fk_voice_diag.json"
        private const val VOICE_DIAG_LOCK_NAME = "fk_voice_diag.lock"
        private const val IME_RUNTIME_DIAG_FILE_NAME = "fk_ime_runtime_diag.json"
        private const val IME_RUNTIME_DIAG_LOCK_NAME = "fk_ime_runtime_diag.lock"
        private const val PIXEL_DIAG_FILE_NAME = "fk_pixel_diag.json"
        private const val PIXEL_DIAG_LOCK_NAME = "fk_pixel_diag.lock"
        private const val RESIZE_TRIGGER_FILE = "fk_open_resize.flag"

        internal data class FileStamp(
            val fileKey: Any?,
            val epochSec: Long,
            val nano: Int,
            val size: Long,
        )

        private val MISSING_STAMP = FileStamp(
            fileKey = null,
            epochSec = Long.MIN_VALUE,
            nano = -1,
            size = -1L,
        )

        private val prefsLock = Any()
        private val metricsLock = Any()
        private val voiceDiagLock = Any()
        private val imeRuntimeDiagLock = Any()
        private val pixelDiagLock = Any()
        private data class PrefsCache(val path: String, val stamp: FileStamp, val value: KeyboardWanderPrefs)
        @Volatile private var prefsCache: PrefsCache? = null

        private fun fileStamp(f: File): FileStamp? {
            if (!f.isFile) return MISSING_STAMP
            return runCatching {
                val attrs = Files.readAttributes(f.toPath(), BasicFileAttributes::class.java)
                if (!attrs.isRegularFile) return MISSING_STAMP
                val mtime = attrs.lastModifiedTime().toInstant()
                FileStamp(
                    fileKey = attrs.fileKey(),
                    epochSec = mtime.epochSecond,
                    nano = mtime.nano,
                    size = attrs.size(),
                )
            }.getOrNull()
        }

        private fun deFilesDir(context: Context): File =
            context.createDeviceProtectedStorageContext().filesDir

        private fun prefsFile(context: Context): File = File(deFilesDir(context), FILE_NAME)
        private fun metricsFile(context: Context): File = File(deFilesDir(context), METRICS_FILE_NAME)
        private fun voiceDiagFile(context: Context): File = File(deFilesDir(context), VOICE_DIAG_FILE_NAME)
        private fun imeRuntimeDiagFile(context: Context): File = File(deFilesDir(context), IME_RUNTIME_DIAG_FILE_NAME)
        private fun pixelDiagFile(context: Context): File = File(deFilesDir(context), PIXEL_DIAG_FILE_NAME)

        private inline fun <T> withCrossProcessLock(
            inProcessMutex: Any,
            dir: File,
            lockName: String,
            block: () -> T,
        ): T {
            synchronized(inProcessMutex) {
                dir.mkdirs()
                val lockFile = File(dir, lockName)
                RandomAccessFile(lockFile, "rw").use { raf ->
                    raf.channel.lock().use {
                        return block()
                    }
                }
            }
        }

        private fun writeAtomicLocked(target: File, writeBody: (FileOutputStream) -> Unit): Boolean {
            val dir = target.parentFile ?: return false
            dir.mkdirs()
            val pid = runCatching { Process.myPid().toLong() }.getOrElse { System.identityHashCode(Thread.currentThread()).toLong() }
            val tmp = File(dir, "${target.name}.$pid.${System.nanoTime()}.tmp")
            return try {
                FileOutputStream(tmp).use { fos ->
                    writeBody(fos)
                    fos.flush()
                    runCatching { fos.fd.sync() }
                }
                if (!tmp.renameTo(target)) {
                    tmp.delete()
                    false
                } else {
                    true
                }
            } catch (_: Throwable) {
                runCatching { tmp.delete() }
                false
            }
        }

        fun load(context: Context): KeyboardWanderPrefs = loadFromFile(prefsFile(context))

        internal fun loadFromFile(f: File): KeyboardWanderPrefs {
            synchronized(prefsLock) {
                val path = f.absolutePath
                val stamp = fileStamp(f)
                val snap = prefsCache
                if (stamp != null && snap != null && snap.path == path && snap.stamp == stamp) {
                    return snap.value
                }
                var readOk = true
                val parsed = if (!f.isFile) {
                    KeyboardWanderPrefs()
                } else {
                    val p = Properties()
                    val loadRes = runCatching { f.inputStream().use { p.load(it) } }
                    if (loadRes.isFailure) {
                        readOk = false
                        snap?.takeIf { it.path == path }?.value ?: KeyboardWanderPrefs()
                    } else {
                        fromProperties(p)
                    }
                }
                if (readOk && stamp != null) {
                    prefsCache = PrefsCache(path, stamp, parsed)
                } else if (readOk) {
                    prefsCache = null
                }
                return parsed
            }
        }

        internal fun fromProperties(p: Properties): KeyboardWanderPrefs {
            val schema = p.getProperty("schemaVersion")?.toIntOrNull() ?: 1
            // Schema v10 enables the toolbar voice icon to the right of [a文] by default (one-time migration)
            val toolbarVoiceDefault =
                if (schema < 10) true else (p.getProperty("showToolbarVoiceIcon")?.toBooleanStrictOrNull() ?: true)
            // Schema v3 enables the upgraded 2-column armored clipboard + offline translate toolbar button by default
            val clipboardDefault =
                if (schema < 3) true else (p.getProperty("clipboardHistoryEnabled")?.toBooleanStrictOrNull() ?: true)
            val translateIconDefault =
                if (schema < 3) true else (p.getProperty("showToolbarTranslateIcon")?.toBooleanStrictOrNull() ?: true)
            val toolbarAutoCollapseDefault =
                if (schema < 4) true else (p.getProperty("toolbarAutoCollapse")?.toBooleanStrictOrNull() ?: true)
            val candidateAutoCollapseDefault =
                if (schema < 4) true else (p.getProperty("candidateAutoCollapse")?.toBooleanStrictOrNull() ?: true)
            // Schema v7 defaults auto CN/EN mixed typing in Chinese mode to OFF so pure Bopomofo/Zhuyin works cleanly out of the box
            val zhuyinMixedEnglishDefault =
                if (schema < 7) false else (p.getProperty("zhuyinMixedEnglish")?.toBooleanStrictOrNull() ?: false)
            fun loadFlick(key: String, def: String): String =
                p.getProperty(key)?.takeIf { QuickFlickCatalog.isValidAction(it) } ?: def
            val srcLang = p.getProperty("translateSourceLang")
                ?.takeIf { TranslateLanguageCatalog.isValidCode(it) } ?: "zh"
            val dstLang = p.getProperty("translateTargetLang")
                ?.takeIf { TranslateLanguageCatalog.isValidCode(it) && it != srcLang }
                ?: if (srcLang == "en") "zh" else "en"
            val rawSideEdge = p.getProperty("sideEdgePaddingDp")?.toIntOrNull()
            val migratedSideEdge = when {
                rawSideEdge == null -> DEFAULT_SIDE_EDGE_PADDING_DP
                schema < 13 && rawSideEdge == 8 -> DEFAULT_SIDE_EDGE_PADDING_DP
                else -> rawSideEdge.coerceIn(0, 20)
            }
            val rawBottomOffset = p.getProperty("bottomOffsetDp")?.toIntOrNull()
            val migratedBottomOffset = when {
                rawBottomOffset == null -> DEFAULT_BOTTOM_OFFSET_DP
                schema < 26 && rawBottomOffset == LEGACY_DEFAULT_BOTTOM_OFFSET_DP -> DEFAULT_BOTTOM_OFFSET_DP
                else -> rawBottomOffset.coerceIn(0, 160)
            }
            val rawVoiceMode = p.getProperty("voiceEngineMode")?.toIntOrNull()
            // Schema v18 removes legacy Whisper-small (2) and Streaming Zipformer-14M (5); keep ONLY
            // Zipformer-CTC 2025 (1, Mid/default) and FireRedASR2-CTC (3, High) + opt-in Google (4).
            val migratedVoiceMode = if (schema < 18) {
                when (rawVoiceMode) {
                    VOICE_ZIPFORMER_CTC -> VOICE_ZIPFORMER_CTC
                    VOICE_FIRERED_CTC -> VOICE_FIRERED_CTC
                    VOICE_GOOGLE_SYSTEM -> VOICE_GOOGLE_SYSTEM
                    else -> VOICE_ZIPFORMER_CTC
                }
            } else {
                rawVoiceMode?.takeIf { isValidVoiceMode(it) } ?: VOICE_ZIPFORMER_CTC
            }
            val rawBiasLx = p.getProperty("touchBiasLeftXHalfDp")?.toIntOrNull()?.coerceIn(TOUCH_BIAS_MIN_HALF_DP, TOUCH_BIAS_MAX_HALF_DP) ?: 0
            val rawBiasLy = p.getProperty("touchBiasLeftYHalfDp")?.toIntOrNull()?.coerceIn(TOUCH_BIAS_MIN_HALF_DP, TOUCH_BIAS_MAX_HALF_DP) ?: 0
            val rawBiasRx = p.getProperty("touchBiasRightXHalfDp")?.toIntOrNull()?.coerceIn(TOUCH_BIAS_MIN_HALF_DP, TOUCH_BIAS_MAX_HALF_DP) ?: 0
            val rawBiasRy = p.getProperty("touchBiasRightYHalfDp")?.toIntOrNull()?.coerceIn(TOUCH_BIAS_MIN_HALF_DP, TOUCH_BIAS_MAX_HALF_DP) ?: 0
            val normBiasGrid = normalizeTouchBiasGridHalfDp(p.getProperty("touchBiasGridHalfDp"))
            // Schema v27/v28 migrates legacy ergonomic dual-thumb presets ((-3,+3,+3,+3) or (-3,-3,+3,-3))
            // to the empirically tuned upward-row-gradient preset (-2,-4,+2,-4) while preserving custom values.
            val isLegacyErgonomicPreset = schema < 28 &&
                normBiasGrid.isEmpty() &&
                rawBiasLx == -3 &&
                rawBiasRx == 3 &&
                ((rawBiasLy == 3 && rawBiasRy == 3) || (rawBiasLy == -3 && rawBiasRy == -3))
            val migratedBiasLx = if (isLegacyErgonomicPreset) TOUCH_BIAS_PRESET_LEFT_X else rawBiasLx
            val migratedBiasLy = if (isLegacyErgonomicPreset) TOUCH_BIAS_PRESET_LEFT_Y else rawBiasLy
            val migratedBiasRx = if (isLegacyErgonomicPreset) TOUCH_BIAS_PRESET_RIGHT_X else rawBiasRx
            val migratedBiasRy = if (isLegacyErgonomicPreset) TOUCH_BIAS_PRESET_RIGHT_Y else rawBiasRy
            val devUnlocked = p.getProperty("pixelBoardDevUnlocked")?.toBooleanStrictOrNull() ?: false
            val sanitizedExtCsv = ExtLanguageCatalog.sanitizeCsv(p.getProperty("enabledExtLangsCsv"))
            val sanitizedExtIds = ExtLanguageCatalog.parseEnabledIds(sanitizedExtCsv)
            val sanitizedActiveExt = ExtLanguageCatalog.sanitizeActiveId(p.getProperty("activeExtLang"), sanitizedExtIds)
            val sanitizedQuickCapsuleCsv = ExtLanguageCatalog.sanitizeQuickCapsuleCsv(
                p.getProperty("quickLangCapsuleCsv"),
                sanitizedExtIds,
            )
            val rawFlickUpLeft = loadFlick("flickUpLeft", QuickFlickCatalog.DEFAULT_UP_LEFT)
            val rawFlickUpRight = loadFlick("flickUpRight", QuickFlickCatalog.DEFAULT_UP_RIGHT)
            val rawFlickRight = loadFlick("flickRight", QuickFlickCatalog.DEFAULT_RIGHT)
            val rawFlickDown = loadFlick("flickDown", QuickFlickCatalog.DEFAULT_DOWN)
            // Schema v37 migrates the exact legacy 4-slot default cross layout
            // (↖=translate, ↗=handwriting, →=clipboard, ↓=incognito) to
            // (↖=incognito, ↗=translate, →=handwriting, ↓=clipboard) while preserving custom edits.
            val isLegacyCrossDefault = schema < 37 &&
                rawFlickUpLeft == QuickFlickCatalog.ACTION_TRANSLATE &&
                rawFlickUpRight == QuickFlickCatalog.ACTION_HANDWRITING &&
                rawFlickRight == QuickFlickCatalog.ACTION_CLIPBOARD &&
                rawFlickDown == QuickFlickCatalog.ACTION_INCOGNITO
            val migratedFlickUpLeft = if (isLegacyCrossDefault) QuickFlickCatalog.DEFAULT_UP_LEFT else rawFlickUpLeft
            val migratedFlickUpRight = if (isLegacyCrossDefault) QuickFlickCatalog.DEFAULT_UP_RIGHT else rawFlickUpRight
            val migratedFlickRight = if (isLegacyCrossDefault) QuickFlickCatalog.DEFAULT_RIGHT else rawFlickRight
            val migratedFlickDown = if (isLegacyCrossDefault) QuickFlickCatalog.DEFAULT_DOWN else rawFlickDown
            val rawKeyGap = p.getProperty("keyGapDp")?.toIntOrNull()?.coerceIn(0, 10)
            val rawRowGap = p.getProperty("rowGapDp")?.toIntOrNull()?.coerceIn(0, 12)
            // Schema v38 migrates the exact untouched legacy gap defaults (3 dp, 5 dp) to (5 dp, 6 dp)
            // while preserving custom edits and explicit (3, 5) selections under schema >= 38.
            val isLegacyGapDefault = schema < 38 &&
                rawKeyGap == LEGACY_DEFAULT_KEY_GAP_DP &&
                rawRowGap == LEGACY_DEFAULT_ROW_GAP_DP
            val migratedKeyGap = if (rawKeyGap == null || isLegacyGapDefault) DEFAULT_KEY_GAP_DP else rawKeyGap
            val migratedRowGap = if (rawRowGap == null || isLegacyGapDefault) DEFAULT_ROW_GAP_DP else rawRowGap
            return KeyboardWanderPrefs(
                heightPercent = p.getProperty("heightPercent")?.toIntOrNull()?.coerceIn(75, 140) ?: 100,
                fontScalePercent = p.getProperty("fontScalePercent")?.toIntOrNull()?.coerceIn(80, 140) ?: 100,
                subLabelScalePercent = p.getProperty("subLabelScalePercent")?.toIntOrNull()?.coerceIn(70, 160) ?: DEFAULT_SUB_LABEL_SCALE_PERCENT,
                keyCornerRadiusDp = p.getProperty("keyCornerRadiusDp")?.toIntOrNull()?.coerceIn(0, 14) ?: 5,
                keyGapDp = migratedKeyGap,
                rowGapDp = migratedRowGap,
                keyGapBoundarySensing = p.getProperty("keyGapBoundarySensing")?.toBooleanStrictOrNull() ?: true,
                touchBiasLeftXHalfDp = migratedBiasLx,
                touchBiasLeftYHalfDp = migratedBiasLy,
                touchBiasRightXHalfDp = migratedBiasRx,
                touchBiasRightYHalfDp = migratedBiasRy,
                touchBiasGridHalfDp = normBiasGrid,
                touchBiasPromptDismissed = p.getProperty("touchBiasPromptDismissed")?.toBooleanStrictOrNull() ?: false,
                resizeEditorMode = p.getProperty("resizeEditorMode")?.toIntOrNull()?.coerceIn(0, 1) ?: 0,
                zhInputMode = p.getProperty("zhInputMode")?.toIntOrNull()?.coerceIn(0, 6) ?: ZH_MODE_DAQIAN_41,
                doublePinyinScheme = p.getProperty("doublePinyinScheme")?.toIntOrNull()?.coerceIn(1, 4) ?: DOUBLE_PINYIN_XIAOHE,
                fuzzyPinyinMask = p.getProperty("fuzzyPinyinMask")?.toIntOrNull()?.and(0x7FF) ?: 0,
                candidateFontSp = p.getProperty("candidateFontSp")?.toIntOrNull()?.coerceIn(14, 32) ?: 20,
                bottomOffsetDp = migratedBottomOffset,
                sideEdgePaddingDp = migratedSideEdge,
                sideMarginLeftDp = p.getProperty("sideMarginLeftDp")?.toIntOrNull()?.coerceIn(0, 90) ?: 0,
                sideMarginRightDp = p.getProperty("sideMarginRightDp")?.toIntOrNull()?.coerceIn(0, 90) ?: 0,
                oneHandedMode = p.getProperty("oneHandedMode")?.toIntOrNull()?.coerceIn(ONE_HANDED_OFF, ONE_HANDED_RIGHT) ?: ONE_HANDED_OFF,
                lastOneHandedSide = p.getProperty("lastOneHandedSide")?.toIntOrNull()?.let { v ->
                    if (v == ONE_HANDED_LEFT) ONE_HANDED_LEFT else ONE_HANDED_RIGHT
                } ?: p.getProperty("oneHandedMode")?.toIntOrNull()?.let { v ->
                    if (v == ONE_HANDED_LEFT) ONE_HANDED_LEFT else ONE_HANDED_RIGHT
                } ?: ONE_HANDED_RIGHT,
                oneHandedWidthPercent = p.getProperty("oneHandedWidthPercent")?.toIntOrNull()?.coerceIn(ONE_HANDED_WIDTH_MIN, ONE_HANDED_WIDTH_MAX) ?: DEFAULT_ONE_HANDED_WIDTH_PERCENT,
                oneHandedHeightPercent = p.getProperty("oneHandedHeightPercent")?.toIntOrNull()?.coerceIn(HEIGHT_MIN_PERCENT, HEIGHT_MAX_PERCENT) ?: DEFAULT_HEIGHT_PERCENT,
                floatingModeEnabled = p.getProperty("floatingModeEnabled")?.toBooleanStrictOrNull() ?: false,
                floatingWidthPercent = p.getProperty("floatingWidthPercent")?.toIntOrNull()?.coerceIn(FLOATING_WIDTH_MIN, FLOATING_WIDTH_MAX) ?: DEFAULT_FLOATING_WIDTH_PERCENT,
                floatingHeightPercent = p.getProperty("floatingHeightPercent")?.toIntOrNull()?.coerceIn(HEIGHT_MIN_PERCENT, HEIGHT_MAX_PERCENT) ?: DEFAULT_HEIGHT_PERCENT,
                floatingOffsetXDp = p.getProperty("floatingOffsetXDp")?.toIntOrNull()?.coerceIn(FLOATING_OFFSET_X_MIN_DP, FLOATING_OFFSET_X_MAX_DP) ?: 0,
                floatingOffsetYDp = p.getProperty("floatingOffsetYDp")?.toIntOrNull()?.coerceIn(FLOATING_OFFSET_Y_MIN_DP, FLOATING_OFFSET_Y_MAX_DP) ?: DEFAULT_FLOATING_OFFSET_Y_DP,
                showToolbarOneHandedIcon = p.getProperty("showToolbarOneHandedIcon")?.toBooleanStrictOrNull() ?: false,
                showToolbarFloatingIcon = p.getProperty("showToolbarFloatingIcon")?.toBooleanStrictOrNull() ?: false,
                longPressMs = p.getProperty("longPressMs")?.toIntOrNull()?.coerceIn(150, 650) ?: 340,
                hapticEnabled = p.getProperty("hapticEnabled")?.toBooleanStrictOrNull() ?: true,
                hapticDurationMs = p.getProperty("hapticDurationMs")?.toIntOrNull()?.coerceIn(5, 40) ?: 14,
                hapticAmplitudePercent = p.getProperty("hapticAmplitudePercent")?.toIntOrNull()?.coerceIn(10, 100) ?: 65,
                hapticWaveformMode = p.getProperty("hapticWaveformMode")?.toIntOrNull()?.coerceIn(0, 2) ?: HAPTIC_WAVE_CRISP,
                keySoundEnabled = p.getProperty("keySoundEnabled")?.toBooleanStrictOrNull() ?: false,
                keySoundVolume = p.getProperty("keySoundVolume")?.toIntOrNull()?.coerceIn(0, 100) ?: 50,
                keySoundProfile = p.getProperty("keySoundProfile")?.toIntOrNull()?.coerceIn(0, 4) ?: SOUND_PROFILE_SYSTEM,
                keySoundPitchPercent = p.getProperty("keySoundPitchPercent")?.toIntOrNull()?.coerceIn(80, 125) ?: 100,
                glideTypingEnabled = p.getProperty("glideTypingEnabled")?.toBooleanStrictOrNull() ?: true,
                zhuyinGlideEnabled = p.getProperty("zhuyinGlideEnabled")?.toBooleanStrictOrNull() ?: true,
                glideTrailEnabled = p.getProperty("glideTrailEnabled")?.toBooleanStrictOrNull() ?: true,
                glideSensitivity = p.getProperty("glideSensitivity")?.toIntOrNull()?.coerceIn(0, 2) ?: 1,
                financialAutoArmorEnabled = p.getProperty("financialAutoArmorEnabled")?.toBooleanStrictOrNull() ?: true,
                recentEmojisCsv = p.getProperty("recentEmojisCsv")?.take(256).orEmpty(),
                doubleSpacePeriod = p.getProperty("doubleSpacePeriod")?.toBooleanStrictOrNull() ?: true,
                flickDownSymbols = p.getProperty("flickDownSymbols")?.toBooleanStrictOrNull() ?: true,
                commaFlickDownVoice = p.getProperty("commaFlickDownVoice")?.toBooleanStrictOrNull() ?: true,
                hideZhuyinPeriodKey = p.getProperty("hideZhuyinPeriodKey")?.toBooleanStrictOrNull() ?: true,
                zhuyinFlickMode = p.getProperty("zhuyinFlickMode")?.toIntOrNull()?.coerceIn(0, 2) ?: FLICK_MODE_OFF,
                englishFlickMode = p.getProperty("englishFlickMode")?.toIntOrNull()?.let { raw ->
                    val clamped = raw.coerceIn(0, 2)
                    // Schema v30 upgrades legacy untouched default (0 = OFF) to unified WYSIWYG (1 = Up Opposite Case / Down Sym)
                    // while preserving explicit user choices under schema >= 30 and existing mode 2.
                    if (schema < 30 && clamped == FLICK_MODE_OFF) DEFAULT_ENGLISH_FLICK_MODE else clamped
                } ?: DEFAULT_ENGLISH_FLICK_MODE,
                showGlobeKey = p.getProperty("showGlobeKey")?.toBooleanStrictOrNull() ?: false,
                showTopToolbar = p.getProperty("showTopToolbar")?.toBooleanStrictOrNull() ?: true,
                toolbarAutoCollapse = toolbarAutoCollapseDefault,
                showCandidateBar = p.getProperty("showCandidateBar")?.toBooleanStrictOrNull() ?: true,
                candidateAutoCollapse = candidateAutoCollapseDefault,
                zhNextWordPredictions = p.getProperty("zhNextWordPredictions")?.toBooleanStrictOrNull() ?: true,
                zhuyinShorthandEnabled = p.getProperty("zhuyinShorthandEnabled")?.toBooleanStrictOrNull() ?: true,
                zhuyinOrderTolerance = p.getProperty("zhuyinOrderTolerance")?.toBooleanStrictOrNull() ?: true,
                zhuyinSegmentEditEnabled = p.getProperty("zhuyinSegmentEditEnabled")?.toBooleanStrictOrNull() ?: true,
                zhuyinFirstSymbolContextAssoc = p.getProperty("zhuyinFirstSymbolContextAssoc")?.toBooleanStrictOrNull() ?: true,
                zhuyinNeighborRepairLevel = p.getProperty("zhuyinNeighborRepairLevel")?.toIntOrNull()
                    ?.coerceIn(ZHUYIN_REPAIR_OFF, ZHUYIN_REPAIR_AGGRESSIVE) ?: ZHUYIN_REPAIR_CONSERVATIVE,
                zhuyinInvalidAlertHaptic = p.getProperty("zhuyinInvalidAlertHaptic")?.toBooleanStrictOrNull() ?: true,
                zhuyinInvalidAlertFlash = p.getProperty("zhuyinInvalidAlertFlash")?.toBooleanStrictOrNull() ?: true,
                zhuyinInvalidAlertSound = p.getProperty("zhuyinInvalidAlertSound")?.toBooleanStrictOrNull() ?: false,
                offlinePunctSuggestEnabled = p.getProperty("offlinePunctSuggestEnabled")?.toBooleanStrictOrNull() ?: false,
                englishSuggestionsEnabled = p.getProperty("englishSuggestionsEnabled")?.toBooleanStrictOrNull() ?: true,
                englishAutoCorrect = p.getProperty("englishAutoCorrect")?.toBooleanStrictOrNull() ?: false,
                perAppLanguageMemory = p.getProperty("perAppLanguageMemory")?.toBooleanStrictOrNull() ?: true,
                showToolbarVoiceIcon = toolbarVoiceDefault,
                numberRowZhuyin = p.getProperty("numberRowZhuyin")?.toBooleanStrictOrNull() ?: false,
                numberRowEnglish = p.getProperty("numberRowEnglish")?.toBooleanStrictOrNull() ?: false,
                zhuyinMixedEnglish = zhuyinMixedEnglishDefault,
                showCursorArrows = p.getProperty("showCursorArrows")?.toBooleanStrictOrNull() ?: true,
                clipboardHistoryEnabled = clipboardDefault,
                clipboardTtlMinutes = p.getProperty("clipboardTtlMinutes")?.toIntOrNull()?.coerceIn(5, 30) ?: 15,
                showToolbarTranslateIcon = translateIconDefault,
                translateSourceLang = srcLang,
                translateTargetLang = dstLang,
                emailHistoryEnabled = p.getProperty("emailHistoryEnabled")?.toBooleanStrictOrNull() ?: true,
                autoLearnDictEnabled = p.getProperty("autoLearnDictEnabled")?.toBooleanStrictOrNull() ?: true,
                openccRegionalIdioms = p.getProperty("openccRegionalIdioms")?.toBooleanStrictOrNull() ?: true,
                voiceEngineMode = migratedVoiceMode,
                voiceCompactMode = p.getProperty("voiceCompactMode")?.toBooleanStrictOrNull() ?: true,
                voiceSilenceTimeoutSec = p.getProperty("voiceSilenceTimeoutSec")?.toIntOrNull()?.coerceIn(5, 15) ?: 8,
                voiceNoiseFilterLevel = p.getProperty("voiceNoiseFilterLevel")?.toIntOrNull()?.coerceIn(1, 3) ?: 2,
                voiceCapsuleColor = p.getProperty("voiceCapsuleColor")?.toIntOrNull()?.coerceIn(1, VOICE_CAPSULE_COLORS.size) ?: DEFAULT_VOICE_CAPSULE_COLOR,
                voiceSpokenPunctuationEnabled = p.getProperty("voiceSpokenPunctuationEnabled")?.toBooleanStrictOrNull() ?: false,
                voicePunctPromptDismissed = p.getProperty("voicePunctPromptDismissed")?.toBooleanStrictOrNull() ?: false,
                voiceBuiltinPunctMask = p.getProperty("voiceBuiltinPunctMask")?.toIntOrNull()?.and(VOICE_PUNCT_MASK_ALL) ?: VOICE_PUNCT_MASK_ALL,
                handwritingInkColor = p.getProperty("handwritingInkColor")?.toIntOrNull()?.let { raw ->
                    val clamped = raw.coerceIn(1, HANDWRITING_INK_MAX_COLOR)
                    if (schema < 29 && clamped == HANDWRITING_INK_MAGENTA) DEFAULT_HANDWRITING_INK_COLOR else clamped
                } ?: DEFAULT_HANDWRITING_INK_COLOR,
                handwritingShowBopomofo = p.getProperty("handwritingShowBopomofo")?.toBooleanStrictOrNull() ?: true,
                handwritingAutoCommitMs = p.getProperty("handwritingAutoCommitMs")?.toIntOrNull()?.coerceIn(400, 1600) ?: 700,
                handwritingAdaptiveSpeed = p.getProperty("handwritingAdaptiveSpeed")?.toBooleanStrictOrNull() ?: true,
                debugPerfHudEnabled = p.getProperty("debugPerfHudEnabled")?.toBooleanStrictOrNull() ?: false,
                pixelBoardDevUnlocked = devUnlocked,
                pixelBoardEnabled = if (schema < 32 && !devUnlocked) {
                    // Schema v32 enables the fixed bundled safe pixel board by default (25% independent chance) for general users.
                    true
                } else {
                    p.getProperty("pixelBoardEnabled")?.toBooleanStrictOrNull() ?: true
                },
                pixelBoardPushEnabled = p.getProperty("pixelBoardPushEnabled")?.toBooleanStrictOrNull() ?: false,
                pixelBoardDurationMs = p.getProperty("pixelBoardDurationMs")?.toIntOrNull()?.let { v ->
                    val norm = normalizePixelBoardDurationMs(v)
                    // Schema v31 switches default pixel duration from persistent (-1) to play-once + 1s hold + auto CRT close (0).
                    if (schema < 31 && norm == PIXEL_BOARD_DURATION_PERSISTENT) {
                        PIXEL_BOARD_DURATION_PACK_DEFAULT
                    } else {
                        norm
                    }
                } ?: PIXEL_BOARD_DURATION_PACK_DEFAULT,
                enabledExtLangsCsv = sanitizedExtCsv,
                activeExtLang = sanitizedActiveExt,
                quickLangCapsuleCsv = sanitizedQuickCapsuleCsv,
                appUiLang = AppLocaleResolver.sanitizePrefLang(p.getProperty("appUiLang")),
                themeId = p.getProperty("themeId")?.takeIf { ThemeCatalog.isValidThemeSelection(it) }
                    ?: ThemeCatalog.SYSTEM_AUTO_ID,
                flickLeft = loadFlick("flickLeft", QuickFlickCatalog.DEFAULT_LEFT),
                flickUpLeft = migratedFlickUpLeft,
                flickUp = loadFlick("flickUp", QuickFlickCatalog.DEFAULT_UP),
                flickUpRight = migratedFlickUpRight,
                flickRight = migratedFlickRight,
                flickDownRight = loadFlick("flickDownRight", QuickFlickCatalog.DEFAULT_DOWN_RIGHT),
                flickDown = migratedFlickDown,
                flickDownLeft = loadFlick("flickDownLeft", QuickFlickCatalog.DEFAULT_DOWN_LEFT),
            )
        }

        internal fun toProperties(prefs: KeyboardWanderPrefs): Properties = Properties().apply {
            setProperty("schemaVersion", CURRENT_SCHEMA_VERSION.toString())
            setProperty("heightPercent", prefs.heightPercent.toString())
            setProperty("fontScalePercent", prefs.fontScalePercent.toString())
            setProperty("subLabelScalePercent", prefs.subLabelScalePercent.coerceIn(70, 160).toString())
            setProperty("keyCornerRadiusDp", prefs.keyCornerRadiusDp.toString())
            setProperty("keyGapDp", prefs.keyGapDp.coerceIn(0, 10).toString())
            setProperty("rowGapDp", prefs.rowGapDp.coerceIn(0, 12).toString())
            setProperty("keyGapBoundarySensing", prefs.keyGapBoundarySensing.toString())
            setProperty("touchBiasLeftXHalfDp", prefs.touchBiasLeftXHalfDp.coerceIn(TOUCH_BIAS_MIN_HALF_DP, TOUCH_BIAS_MAX_HALF_DP).toString())
            setProperty("touchBiasLeftYHalfDp", prefs.touchBiasLeftYHalfDp.coerceIn(TOUCH_BIAS_MIN_HALF_DP, TOUCH_BIAS_MAX_HALF_DP).toString())
            setProperty("touchBiasRightXHalfDp", prefs.touchBiasRightXHalfDp.coerceIn(TOUCH_BIAS_MIN_HALF_DP, TOUCH_BIAS_MAX_HALF_DP).toString())
            setProperty("touchBiasRightYHalfDp", prefs.touchBiasRightYHalfDp.coerceIn(TOUCH_BIAS_MIN_HALF_DP, TOUCH_BIAS_MAX_HALF_DP).toString())
            setProperty("touchBiasGridHalfDp", normalizeTouchBiasGridHalfDp(prefs.touchBiasGridHalfDp))
            setProperty("touchBiasPromptDismissed", prefs.touchBiasPromptDismissed.toString())
            setProperty("resizeEditorMode", prefs.resizeEditorMode.toString())
            setProperty("zhInputMode", prefs.zhInputMode.toString())
            setProperty("doublePinyinScheme", prefs.doublePinyinScheme.toString())
            setProperty("fuzzyPinyinMask", prefs.fuzzyPinyinMask.toString())
            setProperty("candidateFontSp", prefs.candidateFontSp.toString())
            setProperty("bottomOffsetDp", prefs.bottomOffsetDp.toString())
            setProperty("sideEdgePaddingDp", prefs.sideEdgePaddingDp.coerceIn(0, 20).toString())
            setProperty("sideMarginLeftDp", prefs.sideMarginLeftDp.toString())
            setProperty("sideMarginRightDp", prefs.sideMarginRightDp.toString())
            setProperty("oneHandedMode", prefs.oneHandedMode.coerceIn(ONE_HANDED_OFF, ONE_HANDED_RIGHT).toString())
            setProperty(
                "lastOneHandedSide",
                (if (prefs.lastOneHandedSide == ONE_HANDED_LEFT) ONE_HANDED_LEFT else ONE_HANDED_RIGHT).toString(),
            )
            setProperty("oneHandedWidthPercent", prefs.oneHandedWidthPercent.coerceIn(ONE_HANDED_WIDTH_MIN, ONE_HANDED_WIDTH_MAX).toString())
            setProperty("oneHandedHeightPercent", prefs.oneHandedHeightPercent.coerceIn(HEIGHT_MIN_PERCENT, HEIGHT_MAX_PERCENT).toString())
            setProperty("floatingModeEnabled", prefs.floatingModeEnabled.toString())
            setProperty("floatingWidthPercent", prefs.floatingWidthPercent.coerceIn(FLOATING_WIDTH_MIN, FLOATING_WIDTH_MAX).toString())
            setProperty("floatingHeightPercent", prefs.floatingHeightPercent.coerceIn(HEIGHT_MIN_PERCENT, HEIGHT_MAX_PERCENT).toString())
            setProperty("floatingOffsetXDp", prefs.floatingOffsetXDp.coerceIn(FLOATING_OFFSET_X_MIN_DP, FLOATING_OFFSET_X_MAX_DP).toString())
            setProperty("floatingOffsetYDp", prefs.floatingOffsetYDp.coerceIn(FLOATING_OFFSET_Y_MIN_DP, FLOATING_OFFSET_Y_MAX_DP).toString())
            setProperty("showToolbarOneHandedIcon", prefs.showToolbarOneHandedIcon.toString())
            setProperty("showToolbarFloatingIcon", prefs.showToolbarFloatingIcon.toString())
            setProperty("longPressMs", prefs.longPressMs.toString())
            setProperty("hapticEnabled", prefs.hapticEnabled.toString())
            setProperty("hapticDurationMs", prefs.hapticDurationMs.toString())
            setProperty("hapticAmplitudePercent", prefs.hapticAmplitudePercent.coerceIn(10, 100).toString())
            setProperty("hapticWaveformMode", prefs.hapticWaveformMode.coerceIn(0, 2).toString())
            setProperty("keySoundEnabled", prefs.keySoundEnabled.toString())
            setProperty("keySoundVolume", prefs.keySoundVolume.toString())
            setProperty("keySoundProfile", prefs.keySoundProfile.coerceIn(0, 4).toString())
            setProperty("keySoundPitchPercent", prefs.keySoundPitchPercent.coerceIn(80, 125).toString())
            setProperty("glideTypingEnabled", prefs.glideTypingEnabled.toString())
            setProperty("zhuyinGlideEnabled", prefs.zhuyinGlideEnabled.toString())
            setProperty("glideTrailEnabled", prefs.glideTrailEnabled.toString())
            setProperty("glideSensitivity", prefs.glideSensitivity.toString())
            setProperty("financialAutoArmorEnabled", prefs.financialAutoArmorEnabled.toString())
            setProperty("recentEmojisCsv", prefs.recentEmojisCsv)
            setProperty("doubleSpacePeriod", prefs.doubleSpacePeriod.toString())
            setProperty("flickDownSymbols", prefs.flickDownSymbols.toString())
            setProperty("commaFlickDownVoice", prefs.commaFlickDownVoice.toString())
            setProperty("hideZhuyinPeriodKey", prefs.hideZhuyinPeriodKey.toString())
            setProperty("zhuyinFlickMode", prefs.zhuyinFlickMode.coerceIn(0, 2).toString())
            setProperty("englishFlickMode", prefs.englishFlickMode.coerceIn(0, 2).toString())
            setProperty("showGlobeKey", prefs.showGlobeKey.toString())
            setProperty("showTopToolbar", prefs.showTopToolbar.toString())
            setProperty("toolbarAutoCollapse", prefs.toolbarAutoCollapse.toString())
            setProperty("showCandidateBar", prefs.showCandidateBar.toString())
            setProperty("candidateAutoCollapse", prefs.candidateAutoCollapse.toString())
            setProperty("zhNextWordPredictions", prefs.zhNextWordPredictions.toString())
            setProperty("zhuyinShorthandEnabled", prefs.zhuyinShorthandEnabled.toString())
            setProperty("zhuyinOrderTolerance", prefs.zhuyinOrderTolerance.toString())
            setProperty("zhuyinSegmentEditEnabled", prefs.zhuyinSegmentEditEnabled.toString())
            setProperty("zhuyinFirstSymbolContextAssoc", prefs.zhuyinFirstSymbolContextAssoc.toString())
            setProperty(
                "zhuyinNeighborRepairLevel",
                prefs.zhuyinNeighborRepairLevel.coerceIn(ZHUYIN_REPAIR_OFF, ZHUYIN_REPAIR_AGGRESSIVE).toString(),
            )
            setProperty("zhuyinInvalidAlertHaptic", prefs.zhuyinInvalidAlertHaptic.toString())
            setProperty("zhuyinInvalidAlertFlash", prefs.zhuyinInvalidAlertFlash.toString())
            setProperty("zhuyinInvalidAlertSound", prefs.zhuyinInvalidAlertSound.toString())
            setProperty("offlinePunctSuggestEnabled", prefs.offlinePunctSuggestEnabled.toString())
            setProperty("englishSuggestionsEnabled", prefs.englishSuggestionsEnabled.toString())
            setProperty("englishAutoCorrect", prefs.englishAutoCorrect.toString())
            setProperty("perAppLanguageMemory", prefs.perAppLanguageMemory.toString())
            setProperty("showToolbarVoiceIcon", prefs.showToolbarVoiceIcon.toString())
            setProperty("numberRowZhuyin", prefs.numberRowZhuyin.toString())
            setProperty("numberRowEnglish", prefs.numberRowEnglish.toString())
            setProperty("zhuyinMixedEnglish", prefs.zhuyinMixedEnglish.toString())
            setProperty("showCursorArrows", prefs.showCursorArrows.toString())
            setProperty("clipboardHistoryEnabled", prefs.clipboardHistoryEnabled.toString())
            setProperty("clipboardTtlMinutes", prefs.clipboardTtlMinutes.toString())
            setProperty("showToolbarTranslateIcon", prefs.showToolbarTranslateIcon.toString())
            setProperty("translateSourceLang", prefs.translateSourceLang)
            setProperty("translateTargetLang", prefs.translateTargetLang)
            setProperty("emailHistoryEnabled", prefs.emailHistoryEnabled.toString())
            setProperty("autoLearnDictEnabled", prefs.autoLearnDictEnabled.toString())
            setProperty("openccRegionalIdioms", prefs.openccRegionalIdioms.toString())
            setProperty("voiceEngineMode", prefs.voiceEngineMode.toString())
            setProperty("voiceCompactMode", prefs.voiceCompactMode.toString())
            setProperty("voiceSilenceTimeoutSec", prefs.voiceSilenceTimeoutSec.toString())
            setProperty("voiceNoiseFilterLevel", prefs.voiceNoiseFilterLevel.toString())
            setProperty("voiceCapsuleColor", prefs.voiceCapsuleColor.coerceIn(1, VOICE_CAPSULE_COLORS.size).toString())
            setProperty("voiceSpokenPunctuationEnabled", prefs.voiceSpokenPunctuationEnabled.toString())
            setProperty("voicePunctPromptDismissed", prefs.voicePunctPromptDismissed.toString())
            setProperty("voiceBuiltinPunctMask", prefs.voiceBuiltinPunctMask.and(VOICE_PUNCT_MASK_ALL).toString())
            setProperty("handwritingInkColor", prefs.handwritingInkColor.toString())
            setProperty("handwritingShowBopomofo", prefs.handwritingShowBopomofo.toString())
            setProperty("handwritingAutoCommitMs", prefs.handwritingAutoCommitMs.toString())
            setProperty("handwritingAdaptiveSpeed", prefs.handwritingAdaptiveSpeed.toString())
            setProperty("debugPerfHudEnabled", prefs.debugPerfHudEnabled.toString())
            setProperty("pixelBoardDevUnlocked", prefs.pixelBoardDevUnlocked.toString())
            setProperty("pixelBoardEnabled", prefs.pixelBoardEnabled.toString())
            setProperty("pixelBoardPushEnabled", prefs.pixelBoardPushEnabled.toString())
            setProperty(
                "pixelBoardDurationMs",
                normalizePixelBoardDurationMs(prefs.pixelBoardDurationMs).toString(),
            )
            val sanitizedExtCsv = ExtLanguageCatalog.sanitizeCsv(prefs.enabledExtLangsCsv)
            val sanitizedExtIds = ExtLanguageCatalog.parseEnabledIds(sanitizedExtCsv)
            val sanitizedActiveExt = ExtLanguageCatalog.sanitizeActiveId(prefs.activeExtLang, sanitizedExtIds)
            val sanitizedQuickCapsuleCsv = ExtLanguageCatalog.sanitizeQuickCapsuleCsv(
                prefs.quickLangCapsuleCsv,
                sanitizedExtIds,
            )
            setProperty("enabledExtLangsCsv", sanitizedExtCsv)
            setProperty("activeExtLang", sanitizedActiveExt)
            setProperty("quickLangCapsuleCsv", sanitizedQuickCapsuleCsv)
            setProperty("appUiLang", AppLocaleResolver.sanitizePrefLang(prefs.appUiLang))
            setProperty("themeId", prefs.themeId)
            setProperty("flickLeft", prefs.flickLeft)
            setProperty("flickUpLeft", prefs.flickUpLeft)
            setProperty("flickUp", prefs.flickUp)
            setProperty("flickUpRight", prefs.flickUpRight)
            setProperty("flickRight", prefs.flickRight)
            setProperty("flickDownRight", prefs.flickDownRight)
            setProperty("flickDown", prefs.flickDown)
            setProperty("flickDownLeft", prefs.flickDownLeft)
        }

        fun save(context: Context, prefs: KeyboardWanderPrefs) {
            val dir = deFilesDir(context)
            val target = File(dir, FILE_NAME)
            val p = toProperties(prefs)
            runCatching {
                withCrossProcessLock(prefsLock, dir, LOCK_NAME) {
                    val ok = writeAtomicLocked(target) { fos -> p.store(fos, "Keyboard-Wander DE Prefs") }
                    val newStamp = if (ok) fileStamp(target) else null
                    prefsCache = if (newStamp != null) PrefsCache(target.absolutePath, newStamp, prefs) else null
                }
            }
        }

        fun exportPropertiesString(context: Context): String {
            val cur = load(context)
            val p = toProperties(cur)
            val sw = java.io.StringWriter()
            p.store(sw, "Keyboard-Wander Backup Prefs")
            return sw.toString()
        }

        fun validateAndParseBackupProps(rawProps: String): Properties? {
            if (rawProps.isBlank()) return null
            val p = Properties()
            val parsedOk = runCatching { java.io.StringReader(rawProps).use { p.load(it) } }.isSuccess
            if (!parsedOk) return null
            val schema = p.getProperty("schemaVersion")?.trim()?.toIntOrNull() ?: return null
            return if (schema >= 1) p else null
        }

        fun importValidatedProperties(context: Context, validatedProps: Properties): Boolean {
            val dir = deFilesDir(context)
            val target = File(dir, FILE_NAME)
            val parsed = fromProperties(validatedProps)
            return runCatching {
                withCrossProcessLock(prefsLock, dir, LOCK_NAME) {
                    val current = loadFromFile(target)
                    // Monotonic latch: restoring an older pre-v22 backup never re-triggers one-time prompts.
                    val merged = if (current.touchBiasPromptDismissed && !parsed.touchBiasPromptDismissed) {
                        parsed.copy(touchBiasPromptDismissed = true)
                    } else {
                        parsed
                    }
                    val p = toProperties(merged)
                    val ok = writeAtomicLocked(target) { fos -> p.store(fos, "Keyboard-Wander DE Prefs") }
                    val newStamp = if (ok) fileStamp(target) else null
                    prefsCache = if (newStamp != null) PrefsCache(target.absolutePath, newStamp, merged) else null
                    ok
                }
            }.getOrDefault(false)
        }

        fun importPropertiesString(context: Context, rawProps: String): KeyboardWanderPrefs {
            // Parse strictly in RAM via StringReader (ZERO plaintext temp file in DE storage, full UTF-8 support!)
            val p = validateAndParseBackupProps(rawProps) ?: return load(context)
            importValidatedProperties(context, p)
            return load(context)
        }

        /** Atomic cross-process read-modify-write so :ime adaptive learning never clobbers Settings changes. */
        fun updateAtomic(context: Context, transform: (KeyboardWanderPrefs) -> KeyboardWanderPrefs): KeyboardWanderPrefs {
            val dir = deFilesDir(context)
            val target = File(dir, FILE_NAME)
            return runCatching {
                withCrossProcessLock(prefsLock, dir, LOCK_NAME) {
                    val updated = transform(loadFromFile(target))
                    val p = toProperties(updated)
                    val ok = writeAtomicLocked(target) { fos -> p.store(fos, "Keyboard-Wander DE Prefs") }
                    val newStamp = if (ok) fileStamp(target) else null
                    prefsCache = if (newStamp != null) PrefsCache(target.absolutePath, newStamp, updated) else null
                    updated
                }
            }.getOrElse { load(context) }
        }

        internal fun <T> withMetricsLockForTest(block: () -> T): T = synchronized(metricsLock, block)

        internal fun writeImeMetricsToDir(dir: File, json: String): Boolean {
            val target = File(dir, METRICS_FILE_NAME)
            return withCrossProcessLock(metricsLock, dir, METRICS_LOCK_NAME) {
                writeAtomicLocked(target) { fos -> fos.write(json.toByteArray(Charsets.UTF_8)) }
            }
        }

        fun writeImeMetricsSnapshot(context: Context, json: String) {
            runCatching {
                writeImeMetricsToDir(deFilesDir(context), json)
            }
        }

        fun readImeMetricsSnapshot(context: Context): String {
            val f = metricsFile(context)
            return if (f.isFile) runCatching { f.readText() }.getOrDefault("{}") else "{}"
        }

        fun writeVoiceDiagSnapshot(context: Context, json: String) {
            runCatching {
                val dir = deFilesDir(context)
                val target = File(dir, VOICE_DIAG_FILE_NAME)
                withCrossProcessLock(voiceDiagLock, dir, VOICE_DIAG_LOCK_NAME) {
                    writeAtomicLocked(target) { fos -> fos.write(json.toByteArray(Charsets.UTF_8)) }
                }
            }
        }

        fun readVoiceDiagSnapshot(context: Context): String {
            val f = voiceDiagFile(context)
            return if (f.isFile) runCatching { f.readText() }.getOrDefault("{}") else "{}"
        }

        fun writeImeRuntimeDiagSnapshot(context: Context, json: String) {
            runCatching {
                val dir = deFilesDir(context)
                val target = File(dir, IME_RUNTIME_DIAG_FILE_NAME)
                withCrossProcessLock(imeRuntimeDiagLock, dir, IME_RUNTIME_DIAG_LOCK_NAME) {
                    writeAtomicLocked(target) { fos -> fos.write(json.toByteArray(Charsets.UTF_8)) }
                }
            }
        }

        fun readImeRuntimeDiagSnapshot(context: Context): String {
            val f = imeRuntimeDiagFile(context)
            return if (f.isFile) runCatching { f.readText() }.getOrDefault("{}") else "{}"
        }

        fun writePixelDiagSnapshot(context: Context, json: String) {
            runCatching {
                val dir = deFilesDir(context)
                val target = File(dir, PIXEL_DIAG_FILE_NAME)
                withCrossProcessLock(pixelDiagLock, dir, PIXEL_DIAG_LOCK_NAME) {
                    writeAtomicLocked(target) { fos -> fos.write(json.toByteArray(Charsets.UTF_8)) }
                }
            }
        }

        fun readPixelDiagSnapshot(context: Context): String {
            val f = pixelDiagFile(context)
            return if (f.isFile) runCatching { f.readText() }.getOrDefault("{}") else "{}"
        }

        /** One-shot DE flag so Settings can launch the REAL live keyboard directly into Resize Mode. */
        fun requestOpenResizeOverlay(context: Context) {
            runCatching {
                val f = File(deFilesDir(context), RESIZE_TRIGGER_FILE)
                writeAtomicLocked(f) { fos ->
                    fos.write(System.currentTimeMillis().toString().toByteArray(Charsets.UTF_8))
                }
            }
        }

        fun consumeOpenResizeOverlayRequest(context: Context): Boolean {
            return runCatching {
                val f = File(deFilesDir(context), RESIZE_TRIGGER_FILE)
                if (!f.isFile) return false
                val ts = f.readText().trim().toLongOrNull() ?: 0L
                f.delete()
                (System.currentTimeMillis() - ts) in 0L..12_000L
            }.getOrDefault(false)
        }
    }
}

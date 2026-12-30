package com.keyboardwander.settings

import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.KwFeatureFlags
import com.keyboardwander.ipc.OfflineModelRegistry
import com.keyboardwander.ipc.ThemeCatalog

/**
 * Pure Kotlin question tree & modal state machine for the Settings 「帶我去」 guide.
 *
 * Design principles:
 *  - Zero Android View dependencies -> 100% JVM unit-testable.
 *  - Uses native vector [SettingsIcon] everywhere (zero system Emoji on UI buttons).
 *  - One question per page, plain words a child can read: Step 1 「你想調什麼？」 (6 big
 *    answers) -> Step 2 category question -> optional Step 3 branch question -> jump & highlight.
 *  - Never more than 3 steps and never more than [MAX_ANSWERS_PER_PAGE] answers on one page.
 *  - The sheet is always a light "paper card" ([GuideSheetColors]) so it never blends into a
 *    dark-themed Settings page behind it.
 *  - Hidden developer items (`*7533967#`) are dynamically filtered out unless explicitly unlocked.
 *  - Floating bottom-left capsule fades to [SettingsSearchCatalog.FAB_IDLE_ALPHA] (80% visible).
 */
internal sealed class SettingsSearchTarget {
    data class AdvancedItem(
        val categoryId: String,
        val sectionHint: String? = null,
        val matchText: String? = null,
    ) : SettingsSearchTarget()

    data class TabPage(
        val tabIndex: Int,
    ) : SettingsSearchTarget()

    data class DirectAction(
        val actionId: String,
    ) : SettingsSearchTarget()
}

/** Light-only accent set: the guide sheet is always light, so only light variants exist. */
internal enum class SearchAccent(
    val bg: Int,
    val border: Int,
    val ink: Int,
    val chipBg: Int,
) {
    CORAL(bg = 0xFFFFF1F2.toInt(), border = 0xFFFDA4AF.toInt(), ink = 0xFFBE123C.toInt(), chipBg = 0xFFFFE4E6.toInt()),
    SKY(bg = 0xFFF0F9FF.toInt(), border = 0xFF7DD3FC.toInt(), ink = 0xFF0369A1.toInt(), chipBg = 0xFFE0F2FE.toInt()),
    EMERALD(bg = 0xFFECFDF5.toInt(), border = 0xFF6EE7B7.toInt(), ink = 0xFF047857.toInt(), chipBg = 0xFFD1FAE5.toInt()),
    AMBER(bg = 0xFFFFFBEB.toInt(), border = 0xFFFCD34D.toInt(), ink = 0xFF9A3412.toInt(), chipBg = 0xFFFEF3C7.toInt()),
    VIOLET(bg = 0xFFF5F3FF.toInt(), border = 0xFFC4B5FD.toInt(), ink = 0xFF6D28D9.toInt(), chipBg = 0xFFEDE9FE.toInt()),
    INDIGO(bg = 0xFFEEF2FF.toInt(), border = 0xFFA5B4FC.toInt(), ink = 0xFF3730A3.toInt(), chipBg = 0xFFE0E7FF.toInt()),
}

/** Fixed light "paper card" colors for the guide sheet, independent of the app theme. */
internal object GuideSheetColors {
    const val SHEET_BG = 0xFFFFFFFF.toInt()
    const val CARD_BG = 0xFFF8FAFC.toInt()
    const val BORDER = 0xFFE2E8F0.toInt()
    const val HANDLE = 0xFFCBD5E1.toInt()
    const val TEXT_PRIMARY = 0xFF0F172A.toInt()
    const val TEXT_SECONDARY = 0xFF475569.toInt()
    const val HOME_ACCENT = 0xFF0F766E.toInt()
    const val SCRIM_ON_DARK_THEME = 0xB3000000.toInt()
    const val SCRIM_ON_LIGHT_THEME = 0x8A000000.toInt()
}

/** Step 3 answer: tapping it jumps straight to the setting. */
internal data class SearchLeaf(
    val id: String,
    val label: String,
    val hint: String,
    val target: SettingsSearchTarget,
    val devOnly: Boolean = false,
    val liveBadge: ((KeyboardWanderPrefs) -> String?)? = null,
)

/** Step 2 answer: either jumps directly ([directTarget]) or asks a Step 3 [question]. */
internal data class SearchBranch(
    val id: String,
    val icon: SettingsIcon,
    val label: String,
    val hint: String,
    val question: String? = null,
    val directTarget: SettingsSearchTarget? = null,
    val leaves: List<SearchLeaf> = emptyList(),
    val devOnly: Boolean = false,
    val multilingualOnly: Boolean = false,
    val liveBadge: ((KeyboardWanderPrefs) -> String?)? = null,
) {
    val isDirect: Boolean get() = directTarget != null && leaves.isEmpty()
}

/** Step 1 answer; [question] is asked on Step 2. */
internal data class SearchCategory(
    val id: String,
    val icon: SettingsIcon,
    val title: String,
    val subtitle: String,
    val question: String,
    val accent: SearchAccent,
    val branches: List<SearchBranch>,
)

internal data class SettingsSearchModalState(
    val isOpen: Boolean = false,
    val selectedCategoryId: String? = null,
    val selectedBranchId: String? = null,
) {
    /** 1 = 你想調什麼？, 2 = category question, 3 = branch question. */
    val step: Int
        get() = when {
            selectedBranchId != null -> 3
            selectedCategoryId != null -> 2
            else -> 1
        }

    fun open(): SettingsSearchModalState = SettingsSearchModalState(isOpen = true)

    fun close(): SettingsSearchModalState = SettingsSearchModalState(isOpen = false)

    fun selectCategory(categoryId: String): SettingsSearchModalState = copy(
        isOpen = true,
        selectedCategoryId = categoryId,
        selectedBranchId = null,
    )

    fun selectBranch(branchId: String): SettingsSearchModalState =
        if (selectedCategoryId == null) this else copy(selectedBranchId = branchId)

    /** Goes back exactly one question. */
    fun stepBack(): SettingsSearchModalState = when {
        selectedBranchId != null -> copy(selectedBranchId = null)
        selectedCategoryId != null -> copy(selectedCategoryId = null)
        else -> this
    }

    /** Handles Android Back press: Step 3 -> Step 2 -> Step 1 -> Close. Returns (nextState, consumed). */
    fun handleBack(): Pair<SettingsSearchModalState, Boolean> = when {
        !isOpen -> this to false
        step > 1 -> stepBack() to true
        else -> close() to true
    }
}

internal object SettingsSearchCatalog {
    const val FAB_LABEL = "帶我去"
    val FAB_ICON: SettingsIcon = SettingsIcon.COMPASS
    const val FAB_IDLE_DELAY_MS = 3500L
    const val FAB_IDLE_ALPHA = 0.80f
    const val FAB_ACTIVE_ALPHA = 1.0f
    const val FAB_FADE_OUT_MS = 600L
    const val FAB_WAKE_IN_MS = 140L

    const val MAX_STEPS = 3
    const val MAX_ANSWERS_PER_PAGE = 6
    const val HOME_QUESTION = "你想調什麼？"
    const val HOME_HINT = "點一下，我一步一步帶你去"

    const val ACTION_LIVE_RESIZE = "action_live_resize"
    const val ACTION_ONBOARDING_WIZARD = "action_onboarding_wizard"
    const val TAB_GUIDE_INDEX = 2

    val VALID_ADVANCED_CATEGORY_IDS: Set<String> = setOf(
        "ergonomics",
        "ext_languages",
        "quick_input",
        "flick",
        "gestures",
        "theme",
        "offline_ai",
        "overlay_packs",
        "pixel_board_dev",
        "dev_touch_lab",
        "vault",
        "sandbox",
        "pqc_updates",
        "about_licenses",
    )

    fun themeBadge(prefs: KeyboardWanderPrefs): String {
        if (prefs.themeId == ThemeCatalog.SYSTEM_AUTO_ID) return "跟隨系統"
        return ThemeCatalog.all.firstOrNull { it.id == prefs.themeId }?.displayName ?: "預設主題"
    }

    fun zhInputModeBadge(prefs: KeyboardWanderPrefs): String = when (prefs.zhInputMode) {
        KeyboardWanderPrefs.ZH_MODE_ZHUYIN_3X4 -> "九宮格"
        KeyboardWanderPrefs.ZH_MODE_STROKE -> "五筆畫"
        KeyboardWanderPrefs.ZH_MODE_ZHUYIN_ETEN26 -> "倚天 26"
        KeyboardWanderPrefs.ZH_MODE_ZHUYIN_HSU26 -> "許氏 26"
        KeyboardWanderPrefs.ZH_MODE_PINYIN_FULL -> "全拼"
        KeyboardWanderPrefs.ZH_MODE_PINYIN_DOUBLE -> "雙拼"
        else -> "大千 41"
    }

    fun voiceEngineBadge(prefs: KeyboardWanderPrefs): String =
        OfflineModelRegistry.engineBarPillLabel(prefs.voiceEngineMode)

    fun hapticAndSoundBadge(prefs: KeyboardWanderPrefs): String = when {
        prefs.hapticEnabled && prefs.keySoundEnabled -> "震＋音"
        prefs.hapticEnabled -> "震動開"
        prefs.keySoundEnabled -> "音效開"
        else -> "靜音"
    }

    fun englishFlickBadge(prefs: KeyboardWanderPrefs): String = when (prefs.englishFlickMode) {
        KeyboardWanderPrefs.FLICK_MODE_UP_ALT_DOWN_SYM -> "上大寫"
        KeyboardWanderPrefs.FLICK_MODE_UP_SYM_DOWN_ALT -> "上符號"
        else -> "單角"
    }

    fun repairLevelBadge(prefs: KeyboardWanderPrefs): String = when (prefs.zhuyinNeighborRepairLevel) {
        KeyboardWanderPrefs.ZHUYIN_REPAIR_OFF -> "關閉"
        KeyboardWanderPrefs.ZHUYIN_REPAIR_BALANCED -> "溫和"
        KeyboardWanderPrefs.ZHUYIN_REPAIR_AGGRESSIVE -> "積極"
        else -> "保守"
    }

    fun onOffBadge(enabled: Boolean): String = if (enabled) "開" else "關"

    fun extLanguagesBadge(prefs: KeyboardWanderPrefs): String {
        val cnt = prefs.effectiveEnabledExtLangs().size
        return if (cnt == 0) "中／英" else "已開 ${cnt} 語"
    }

    val categories: List<SearchCategory> = listOf(
        // 1. 換顏色
        SearchCategory(
            id = "color_look",
            icon = SettingsIcon.PALETTE,
            title = "換顏色",
            subtitle = "鍵盤、手寫筆、波紋",
            question = "想換哪裡的顏色？",
            accent = SearchAccent.CORAL,
            branches = listOf(
                SearchBranch(
                    id = "br_theme",
                    icon = SettingsIcon.PALETTE,
                    label = "整個鍵盤的顏色",
                    hint = "26 款深淺配色，或跟著手機自動換",
                    directTarget = SettingsSearchTarget.AdvancedItem("theme"),
                    liveBadge = ::themeBadge,
                ),
                SearchBranch(
                    id = "br_hw_ink",
                    icon = SettingsIcon.PEN,
                    label = "手寫筆的顏色",
                    hint = "用手指寫字時，畫出來的線條顏色",
                    directTarget = SettingsSearchTarget.AdvancedItem("offline_ai", sectionHint = "handwriting_ink_color"),
                    liveBadge = { KeyboardWanderPrefs.handwritingInkColorName(it.handwritingInkColor) },
                ),
                SearchBranch(
                    id = "br_voice_capsule",
                    icon = SettingsIcon.MIC,
                    label = "說話時的波紋顏色",
                    hint = "用講的打字時，右上角跳動的小膠囊",
                    directTarget = SettingsSearchTarget.AdvancedItem("offline_ai", sectionHint = "voice_capsule_color"),
                    liveBadge = { KeyboardWanderPrefs.voiceCapsuleColorName(it.voiceCapsuleColor) },
                ),
                SearchBranch(
                    id = "br_visual_details",
                    icon = SettingsIcon.EYE,
                    label = "按鍵的樣子",
                    hint = "按鍵圓不圓、滑動時要不要畫線",
                    question = "想改按鍵的哪個樣子？",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_corner_radius",
                            label = "按鍵圓角",
                            hint = "數字越大，按鍵越圓潤",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "按鍵圓角半徑"),
                            liveBadge = { "${it.keyCornerRadiusDp}dp" },
                        ),
                        SearchLeaf(
                            id = "leaf_glide_trail",
                            label = "滑動打字時畫出線條",
                            hint = "手指滑過字母時顯示彩線",
                            target = SettingsSearchTarget.AdvancedItem("gestures", matchText = "顯示滑行軌跡線"),
                            liveBadge = { onOffBadge(it.glideTrailEnabled) },
                        ),
                        SearchLeaf(
                            id = "leaf_live_preview",
                            label = "設定頁下方的鍵盤預覽",
                            hint = "一邊調整、一邊看鍵盤長怎樣",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "底部即時鍵盤預覽疊層"),
                        ),
                    ),
                ),
            ),
        ),

        // 2. 調大小
        SearchCategory(
            id = "size_layout",
            icon = SettingsIcon.SLIDERS,
            title = "調大小",
            subtitle = "高矮、大字、單手",
            question = "想調哪個大小？",
            accent = SearchAccent.SKY,
            branches = listOf(
                SearchBranch(
                    id = "br_keyboard_size",
                    icon = SettingsIcon.SLIDERS,
                    label = "整個鍵盤和按鍵大小",
                    hint = "拉高按鍵就變大，太擋畫面就拉低",
                    question = "要怎麼調鍵盤大小？",
                    liveBadge = { "${it.heightPercent}%" },
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_live_resize",
                            label = "直接用手拉真的鍵盤",
                            hint = "最直覺：叫出鍵盤，拉邊邊就好",
                            target = SettingsSearchTarget.DirectAction(ACTION_LIVE_RESIZE),
                            liveBadge = { "${it.heightPercent}%" },
                        ),
                        SearchLeaf(
                            id = "leaf_height_pct",
                            label = "用滑桿調高度",
                            hint = "左右拖動數字，精準微調高矮",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "鍵盤高度比例"),
                            liveBadge = { "${it.heightPercent}%" },
                        ),
                        SearchLeaf(
                            id = "leaf_bottom_offset",
                            label = "鍵盤往上抬一點",
                            hint = "避開手機最下面的橫條",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "底部抬高間距"),
                            liveBadge = { "${it.bottomOffsetDp}dp" },
                        ),
                        SearchLeaf(
                            id = "leaf_side_bezel",
                            label = "左右留一點邊",
                            hint = "戴手機殼時比較不會按錯",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "左右防殼留白"),
                            liveBadge = { "${it.sideEdgePaddingDp}dp" },
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_font_size",
                    icon = SettingsIcon.EYE,
                    label = "按鍵上的字",
                    hint = "字太小看不清楚，就來這裡放大",
                    question = "想放大哪裡的字？",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_key_font",
                            label = "按鍵中間的大字",
                            hint = "放大注音和英文字母",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "按鍵字體比例"),
                            liveBadge = { "${it.fontScalePercent}%" },
                        ),
                        SearchLeaf(
                            id = "leaf_sub_scale",
                            label = "按鍵角落的小符號",
                            hint = "放大按鍵右上與右下的小字",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "角符號大小"),
                            liveBadge = { "${it.subLabelScalePercent}%" },
                        ),
                        SearchLeaf(
                            id = "leaf_cand_font",
                            label = "選字列的字（長輩大字）",
                            hint = "放大上面要挑的國字",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "長輩友善大字候選詞"),
                            liveBadge = { "${it.candidateFontSp}sp" },
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_one_handed_floating",
                    icon = SettingsIcon.KEYBOARD,
                    label = "單手打字或漂浮鍵盤",
                    hint = "手機太大，一隻手按不到另一邊",
                    question = "想用哪一種？",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_one_handed",
                            label = "單手模式（靠左或靠右）",
                            hint = "鍵盤縮到一邊，大拇指好按",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", sectionHint = "layout_one_handed"),
                            liveBadge = {
                                when (it.oneHandedMode) {
                                    KeyboardWanderPrefs.ONE_HANDED_LEFT -> "左手"
                                    KeyboardWanderPrefs.ONE_HANDED_RIGHT -> "右手"
                                    else -> "關"
                                }
                            },
                        ),
                        SearchLeaf(
                            id = "leaf_floating",
                            label = "漂浮鍵盤（可以拖著走）",
                            hint = "縮小浮在畫面上，隨時移位",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", sectionHint = "layout_floating"),
                            liveBadge = { onOffBadge(it.floatingModeEnabled) },
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_bars_numbers",
                    icon = SettingsIcon.WRENCH,
                    label = "上面的數字和工具列",
                    hint = "多一排 1 到 0，或收起上方橫條",
                    question = "想改上面的哪一條？",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_num_row_zh",
                            label = "注音鍵盤多一排數字",
                            hint = "最上面常駐 1 到 0 數字鍵",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "注音鍵盤常駐頂部數字列"),
                            liveBadge = { onOffBadge(it.numberRowZhuyin) },
                        ),
                        SearchLeaf(
                            id = "leaf_num_row_en",
                            label = "英文鍵盤多一排數字",
                            hint = "打英文時也能直接按數字",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "英文鍵盤常駐頂部數字列"),
                            liveBadge = { onOffBadge(it.numberRowEnglish) },
                        ),
                        SearchLeaf(
                            id = "leaf_top_toolbar",
                            label = "最上面的工具列",
                            hint = "選擇要不要一直顯示工具按鈕",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "強制顯示頂部工具列"),
                            liveBadge = { onOffBadge(it.showTopToolbar) },
                        ),
                        SearchLeaf(
                            id = "leaf_cand_bar",
                            label = "選字列要不要自動收起",
                            hint = "沒在選字時自動收起，省空間",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "關聯字卡自動收合"),
                            liveBadge = { onOffBadge(it.candidateAutoCollapse) },
                        ),
                        SearchLeaf(
                            id = "leaf_toolbar_icons",
                            label = "工具列上的麥克風、翻譯鈕",
                            hint = "挑選工具列上要放哪些按鈕",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "工具列顯示語音按鈕"),
                        ),
                    ),
                ),
            ),
        ),

        // 3. 打字更順
        SearchCategory(
            id = "typing_zh_en",
            icon = SettingsIcon.KEYBOARD,
            title = "打字更順",
            subtitle = "注音、英文、選字",
            question = "打字時哪裡想變好？",
            accent = SearchAccent.EMERALD,
            branches = listOf(
                SearchBranch(
                    id = "br_zh_mode",
                    icon = SettingsIcon.KEYBOARD,
                    label = "換一種中文鍵盤",
                    hint = "大千、倚天、九宮格、筆畫、拼音",
                    directTarget = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "中文輸入模式與鍵盤手感"),
                    liveBadge = ::zhInputModeBadge,
                ),
                SearchBranch(
                    id = "br_zhuyin_assist",
                    icon = SettingsIcon.CHECK,
                    label = "注音打錯也能對",
                    hint = "沒打聲調、順序打反、按到隔壁鍵",
                    question = "想要哪一種幫忙？",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_shorthand",
                            label = "只打第一個注音就出字",
                            hint = "不用打聲調，馬上猜出常用詞",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "注音首碼簡拼與無聲調即時聯想"),
                            liveBadge = { onOffBadge(it.zhuyinShorthandEnabled) },
                        ),
                        SearchLeaf(
                            id = "leaf_order_tol",
                            label = "注音順序打反自動排好",
                            hint = "先按韻母再按聲母也能出字",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "聲韻母按反"),
                            liveBadge = { onOffBadge(it.zhuyinOrderTolerance) },
                        ),
                        SearchLeaf(
                            id = "leaf_neighbor_repair",
                            label = "按到旁邊的鍵自動修正",
                            hint = "不小心按歪一格也會幫你救回來",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "大千注音鄰鍵誤觸修復"),
                            liveBadge = ::repairLevelBadge,
                        ),
                        SearchLeaf(
                            id = "leaf_segment_edit",
                            label = "長句子只改其中一段",
                            hint = "點錯的字直接改，不用整句重打",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "長句分段改詞"),
                            liveBadge = { onOffBadge(it.zhuyinSegmentEditEnabled) },
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_en_mixed",
                    icon = SettingsIcon.SLIDERS,
                    label = "英文和中英混打",
                    hint = "中文盤直接打英文、英文拼字幫忙",
                    question = "英文想怎麼打？",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_zh_mixed_en",
                            label = "中文鍵盤也能打英文",
                            hint = "不用切換就能打出常用英文單字",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "中文模式自動混打英文"),
                            liveBadge = { onOffBadge(it.zhuyinMixedEnglish) },
                        ),
                        SearchLeaf(
                            id = "leaf_en_suggest",
                            label = "英文拼字建議",
                            hint = "打英文時在上方列出單字給你選",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "英文模式顯示拼字建議字卡"),
                            liveBadge = { onOffBadge(it.englishSuggestionsEnabled) },
                        ),
                        SearchLeaf(
                            id = "leaf_en_autocorrect",
                            label = "按空白自動改英文錯字",
                            hint = "拼錯一點時，按空白幫你改對",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "英文空白鍵自動校正"),
                            liveBadge = { onOffBadge(it.englishAutoCorrect) },
                        ),
                        SearchLeaf(
                            id = "leaf_per_app_lang",
                            label = "每個 App 記住中英文",
                            hint = "回聊天用中文、寫程式維持英文",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "依各 App 獨立記憶"),
                            liveBadge = { onOffBadge(it.perAppLanguageMemory) },
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_predict_opencc",
                    icon = SettingsIcon.SPARKLE,
                    label = "猜下一個字和繁簡",
                    hint = "猜你要打的字、補標點、兩岸用詞",
                    question = "想開哪一種小幫手？",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_zh_next_word",
                            label = "自動猜下一個字",
                            hint = "打完一個詞，馬上猜下一句",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "中文關聯聯想字"),
                            liveBadge = { onOffBadge(it.zhNextWordPredictions) },
                        ),
                        SearchLeaf(
                            id = "leaf_offline_punct",
                            label = "幫你補句號、問號",
                            hint = "打完句子自動建議適合的標點",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "離線一鍵補標點建議"),
                            liveBadge = { onOffBadge(it.offlinePunctSuggestEnabled) },
                        ),
                        SearchLeaf(
                            id = "leaf_opencc",
                            label = "兩岸用詞自動轉換",
                            hint = "繁簡切換時一併轉成慣用詞",
                            target = SettingsSearchTarget.AdvancedItem("gestures", matchText = "OpenCC 兩岸慣用詞彙自動互轉"),
                            liveBadge = { onOffBadge(it.openccRegionalIdioms) },
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_ext_languages",
                    icon = SettingsIcon.KEYBOARD,
                    label = "多國語言鍵盤（亞歐 15 國）",
                    hint = "日韓越泰東南亞＋西法德葡義俄，與長按 5 語快選膠囊",
                    directTarget = SettingsSearchTarget.AdvancedItem("ext_languages"),
                    multilingualOnly = true,
                    liveBadge = ::extLanguagesBadge,
                ),
            ),
        ),

        // 4. 手感與聲音
        SearchCategory(
            id = "gesture_sound",
            icon = SettingsIcon.SPARKLE,
            title = "手感與聲音",
            subtitle = "防按錯、震動、聲音",
            question = "想調哪一種感覺？",
            accent = SearchAccent.AMBER,
            branches = listOf(
                SearchBranch(
                    id = "br_touch_accuracy",
                    icon = SettingsIcon.CHECK,
                    label = "常常按錯鍵",
                    hint = "讓鍵盤學會你習慣按的位置",
                    question = "想怎麼修正？",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_touch_wizard",
                            label = "打一段字，自動幫你校正",
                            hint = "最推薦：跟著畫面打字就好",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "鍵盤感應區智慧檢測"),
                        ),
                        SearchLeaf(
                            id = "leaf_touch_sliders",
                            label = "自己微調左右偏移",
                            hint = "手動調左右半區的感應位置",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "左半區 · 水平補償"),
                        ),
                        SearchLeaf(
                            id = "leaf_gap_sensing",
                            label = "按鍵縫隙的感應",
                            hint = "按到兩個鍵中間時自動判斷",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "空白區智慧邊界感應"),
                            liveBadge = { onOffBadge(it.keyGapBoundarySensing) },
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_haptic_sound",
                    icon = SettingsIcon.SPARKLE,
                    label = "震動和按鍵聲音",
                    hint = "按下去要不要震、要不要有聲音",
                    question = "想調震動還是聲音？",
                    liveBadge = ::hapticAndSoundBadge,
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_haptic",
                            label = "按鍵震動",
                            hint = "強弱、長短和手感都可以調",
                            target = SettingsSearchTarget.AdvancedItem("gestures", matchText = "按鍵震動回饋"),
                            liveBadge = { if (it.hapticEnabled) "${it.hapticAmplitudePercent}%" else "關" },
                        ),
                        SearchLeaf(
                            id = "leaf_sound",
                            label = "按鍵聲音",
                            hint = "音量、音調和機械鍵盤聲",
                            target = SettingsSearchTarget.AdvancedItem("gestures", matchText = "按鍵音效"),
                            liveBadge = { if (it.keySoundEnabled) "${it.keySoundVolume}%" else "關" },
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_vertical_flick",
                    icon = SettingsIcon.SLIDERS,
                    label = "往上、往下滑打字",
                    hint = "上滑打右上小字，下滑打右下小字",
                    question = "想調哪一種滑法？",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_flick_master",
                            label = "上下滑打角落小字（總開關）",
                            hint = "開啟後滑一下就能打出小字",
                            target = SettingsSearchTarget.AdvancedItem("quick_input", matchText = "一般鍵上下撥動"),
                            liveBadge = { onOffBadge(it.flickDownSymbols) },
                        ),
                        SearchLeaf(
                            id = "leaf_dual_flick",
                            label = "注音和英文的滑法",
                            hint = "決定英文上滑要大寫還是符號",
                            target = SettingsSearchTarget.AdvancedItem("quick_input", matchText = "注音鍵盤雙向快滑"),
                            liveBadge = ::englishFlickBadge,
                        ),
                        SearchLeaf(
                            id = "leaf_comma_voice",
                            label = "逗號往下滑開始說話",
                            hint = "逗號鍵往下拉一下就能講話",
                            target = SettingsSearchTarget.AdvancedItem("quick_input", matchText = "逗號鍵（，/ ,）下滑開啟麥克風"),
                            liveBadge = { onOffBadge(it.commaFlickDownVoice) },
                        ),
                        SearchLeaf(
                            id = "leaf_eight_way",
                            label = "[123] 鍵八個方向快捷",
                            hint = "按住 [123] 往八個方向滑出符號",
                            target = SettingsSearchTarget.AdvancedItem("flick"),
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_glide_press",
                    icon = SettingsIcon.PEN,
                    label = "滑行、長按和游標",
                    hint = "一筆滑過字母、長按多久出符號",
                    question = "想調哪一個？",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_glide",
                            label = "一筆滑過字母打字",
                            hint = "手指不離開鍵盤直接連滑成詞",
                            target = SettingsSearchTarget.AdvancedItem("gestures", matchText = "英文滑行輸入"),
                            liveBadge = { onOffBadge(it.glideTypingEnabled || it.zhuyinGlideEnabled) },
                        ),
                        SearchLeaf(
                            id = "leaf_long_press_ms",
                            label = "長按多久出符號",
                            hint = "決定按住幾毫秒會跳出小符號",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "長按輸入副符號毫秒"),
                            liveBadge = { "${it.longPressMs}ms" },
                        ),
                        SearchLeaf(
                            id = "leaf_double_space",
                            label = "空白鍵點兩下打句號",
                            hint = "快速按兩下空白就自動補句號",
                            target = SettingsSearchTarget.AdvancedItem("gestures", matchText = "連點兩下空白鍵插入句號"),
                            liveBadge = { onOffBadge(it.doubleSpacePeriod) },
                        ),
                        SearchLeaf(
                            id = "leaf_cursor_arrows",
                            label = "移動游標的左右鍵",
                            hint = "在工具列加上左右微調游標鈕",
                            target = SettingsSearchTarget.AdvancedItem("gestures", matchText = "工具列游標左右微調鈕"),
                            liveBadge = { onOffBadge(it.showCursorArrows) },
                        ),
                    ),
                ),
            ),
        ),

        // 5. 說話與手寫
        SearchCategory(
            id = "voice_hw_tx",
            icon = SettingsIcon.MIC,
            title = "說話與手寫",
            subtitle = "語音、手寫、翻譯",
            question = "想用哪一種方式打字？",
            accent = SearchAccent.VIOLET,
            branches = listOf(
                SearchBranch(
                    id = "br_voice",
                    icon = SettingsIcon.MIC,
                    label = "用講的打字",
                    hint = "說話就變成字，不用網路",
                    question = "語音想調什麼？",
                    liveBadge = ::voiceEngineBadge,
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_voice_engine",
                            label = "下載或換語音模型",
                            hint = "挑選中階省空間或旗艦高準度",
                            target = SettingsSearchTarget.AdvancedItem("offline_ai", sectionHint = "voice"),
                            liveBadge = ::voiceEngineBadge,
                        ),
                        SearchLeaf(
                            id = "leaf_voice_silence",
                            label = "不講話多久自動停",
                            hint = "靜音幾秒後自動關掉麥克風",
                            target = SettingsSearchTarget.AdvancedItem("offline_ai", sectionHint = "voice", matchText = "連續無人聲自動中斷秒數"),
                            liveBadge = { "${it.voiceSilenceTimeoutSec}秒" },
                        ),
                        SearchLeaf(
                            id = "leaf_voice_punct",
                            label = "說「逗號」就打出標點",
                            hint = "唸出標點名稱自動轉成符號",
                            target = SettingsSearchTarget.AdvancedItem("offline_ai", sectionHint = "voice_punct"),
                            liveBadge = { onOffBadge(it.voiceSpokenPunctuationEnabled) },
                        ),
                        SearchLeaf(
                            id = "leaf_voice_color_link",
                            label = "說話時的波紋顏色",
                            hint = "挑右上角收音聲波膠囊的底色",
                            target = SettingsSearchTarget.AdvancedItem("offline_ai", sectionHint = "voice_capsule_color"),
                            liveBadge = { KeyboardWanderPrefs.voiceCapsuleColorName(it.voiceCapsuleColor) },
                        ),
                        SearchLeaf(
                            id = "leaf_voice_comma_link",
                            label = "逗號往下滑開始說話",
                            hint = "不用找麥克風，逗號下滑就能講",
                            target = SettingsSearchTarget.AdvancedItem("quick_input", matchText = "逗號鍵（，/ ,）下滑開啟麥克風"),
                            liveBadge = { onOffBadge(it.commaFlickDownVoice) },
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_handwriting",
                    icon = SettingsIcon.PEN,
                    label = "用手寫字",
                    hint = "用手指寫字，草書也認得",
                    question = "手寫想調什麼？",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_hw_model",
                            label = "下載手寫模型（約 18 MB）",
                            hint = "裝一次就能永久離線手寫",
                            target = SettingsSearchTarget.AdvancedItem("offline_ai", sectionHint = "handwriting"),
                        ),
                        SearchLeaf(
                            id = "leaf_hw_ink_link",
                            label = "手寫筆的顏色",
                            hint = "換手指畫出來的筆跡顏色",
                            target = SettingsSearchTarget.AdvancedItem("offline_ai", sectionHint = "handwriting_ink_color"),
                            liveBadge = { KeyboardWanderPrefs.handwritingInkColorName(it.handwritingInkColor) },
                        ),
                        SearchLeaf(
                            id = "leaf_hw_bopomofo",
                            label = "寫出來的字標上注音",
                            hint = "忘記怎麼唸的字，寫出來看讀音",
                            target = SettingsSearchTarget.AdvancedItem("offline_ai", sectionHint = "handwriting", matchText = "手寫候選字自動標註注音讀音"),
                            liveBadge = { onOffBadge(it.handwritingShowBopomofo) },
                        ),
                        SearchLeaf(
                            id = "leaf_hw_speed",
                            label = "寫完多久自動送出",
                            hint = "停筆幾毫秒後自動上字清畫布",
                            target = SettingsSearchTarget.AdvancedItem("offline_ai", sectionHint = "handwriting", matchText = "停筆自動上字並清畫布間隔"),
                            liveBadge = { "${it.handwritingAutoCommitMs}ms" },
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_translate",
                    icon = SettingsIcon.COMPASS,
                    label = "翻譯成其他語言",
                    hint = "下載語言包，不用網路也能翻譯",
                    directTarget = SettingsSearchTarget.AdvancedItem("offline_ai", sectionHint = "translate"),
                ),
            ),
        ),

        // 6. 詞庫與安全
        SearchCategory(
            id = "vault_other",
            icon = SettingsIcon.SHIELD_CHECK,
            title = "詞庫與安全",
            subtitle = "常用詞、備份、教學",
            question = "想處理什麼？",
            accent = SearchAccent.INDIGO,
            branches = listOf(
                SearchBranch(
                    id = "br_personal_dict",
                    icon = SettingsIcon.PEN,
                    label = "我自己的詞",
                    hint = "加入常用詞，或從別的輸入法搬來",
                    question = "想對自己的詞做什麼？",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_user_phrases",
                            label = "加入我的常用詞",
                            hint = "建立名字、專有名詞與常用片語",
                            target = SettingsSearchTarget.AdvancedItem("vault", matchText = "個人自造詞庫"),
                        ),
                        SearchLeaf(
                            id = "leaf_external_import",
                            label = "從別的輸入法搬過來",
                            hint = "支援 CSV、JSON 與新酷音詞庫",
                            target = SettingsSearchTarget.AdvancedItem("vault", matchText = "匯入外部個人詞庫"),
                        ),
                        SearchLeaf(
                            id = "leaf_learned_words",
                            label = "看學了哪些詞、刪掉",
                            hint = "查看自動學到的詞並單筆忘記",
                            target = SettingsSearchTarget.AdvancedItem("vault", matchText = "已學詞彙檢視"),
                            liveBadge = { onOffBadge(it.autoLearnDictEnabled) },
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_backup",
                    icon = SettingsIcon.LOCK,
                    label = "換手機備份",
                    hint = "把設定和詞加密存起來，新機還原",
                    directTarget = SettingsSearchTarget.AdvancedItem("vault", matchText = "零帳號換機備份"),
                ),
                SearchBranch(
                    id = "br_clipboard_armor",
                    icon = SettingsIcon.SHIELD_CHECK,
                    label = "剪貼簿和安全",
                    hint = "複製過的字、信箱、銀行 App 保護",
                    question = "想調哪一個？",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_clipboard",
                            label = "剪貼簿紀錄",
                            hint = "管理複製歷史、釘選與自動清除",
                            target = SettingsSearchTarget.AdvancedItem("gestures", sectionHint = "clipboard"),
                            liveBadge = { if (it.clipboardHistoryEnabled) "${it.clipboardTtlMinutes}分" else "關" },
                        ),
                        SearchLeaf(
                            id = "leaf_email_history",
                            label = "記住常用信箱",
                            hint = "輸入帳號時快速帶出常用 Email",
                            target = SettingsSearchTarget.AdvancedItem("gestures", matchText = "自動記憶常用信箱與網域"),
                            liveBadge = { onOffBadge(it.emailHistoryEnabled) },
                        ),
                        SearchLeaf(
                            id = "leaf_financial_armor",
                            label = "銀行和付款 App 自動保護",
                            hint = "進入銀行或付款畫面自動切裝甲",
                            target = SettingsSearchTarget.AdvancedItem("gestures", matchText = "金融／支付／密碼管家自動裝甲"),
                            liveBadge = { onOffBadge(it.financialAutoArmorEnabled) },
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_overlay_packs",
                    icon = SettingsIcon.WRENCH,
                    label = "擴充詞包",
                    hint = "加裝更多專門詞彙，也能一鍵還原",
                    directTarget = SettingsSearchTarget.AdvancedItem("overlay_packs"),
                ),
                SearchBranch(
                    id = "br_help_more",
                    icon = SettingsIcon.EYE,
                    label = "教學和其他",
                    hint = "試打、新手引導、手勢教學、授權",
                    question = "想看哪一個？",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_sandbox",
                            label = "試打看看",
                            hint = "馬上打字體驗密碼裝甲與手感",
                            target = SettingsSearchTarget.AdvancedItem("sandbox"),
                        ),
                        SearchLeaf(
                            id = "leaf_onboarding",
                            label = "重看新手引導",
                            hint = "用 4 張問答卡快速重新設定",
                            target = SettingsSearchTarget.DirectAction(ACTION_ONBOARDING_WIZARD),
                        ),
                        SearchLeaf(
                            id = "leaf_gesture_guide",
                            label = "手勢動畫教學",
                            hint = "看圖一次學會所有滑動手勢",
                            target = SettingsSearchTarget.TabPage(TAB_GUIDE_INDEX),
                        ),
                        SearchLeaf(
                            id = "leaf_perf_pqc",
                            label = "效能數字和問題回報",
                            hint = "看打字延遲數字或匯出安全回報",
                            target = SettingsSearchTarget.AdvancedItem("pqc_updates"),
                            liveBadge = { if (it.debugPerfHudEnabled) "效能顯示開" else null },
                        ),
                        SearchLeaf(
                            id = "leaf_licenses",
                            label = "關於和授權",
                            hint = "查看版本號與開放原始碼授權",
                            target = SettingsSearchTarget.AdvancedItem("about_licenses"),
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_dev_hidden",
                    icon = SettingsIcon.WRENCH,
                    label = "開發者工具",
                    hint = "像素白板與鍵盤手感測驗室（已解鎖）",
                    question = "要開哪個開發者工具？",
                    devOnly = true,
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_pixel_board",
                            label = "像素白板",
                            hint = "空白鍵液晶點陣彩蛋與圖包管理",
                            target = SettingsSearchTarget.AdvancedItem("pixel_board_dev"),
                            devOnly = true,
                            liveBadge = { onOffBadge(it.pixelBoardEnabled) },
                        ),
                        SearchLeaf(
                            id = "leaf_dev_touch_lab",
                            label = "鍵盤手感測驗室",
                            hint = "分析觸控偏移與各排誤觸報表",
                            target = SettingsSearchTarget.AdvancedItem("dev_touch_lab"),
                            devOnly = true,
                        ),
                    ),
                ),
            ),
        ),
    )

    fun categoryById(id: String?): SearchCategory? =
        if (id == null) null else categories.firstOrNull { it.id == id }

    fun branchById(category: SearchCategory?, id: String?): SearchBranch? =
        if (category == null || id == null) null else category.branches.firstOrNull { it.id == id }

    fun visibleBranches(
        category: SearchCategory,
        devUnlocked: Boolean,
        multilingualEnabled: Boolean = KwFeatureFlags.MULTILINGUAL,
    ): List<SearchBranch> =
        category.branches.filter {
            (!it.devOnly || devUnlocked) && (!it.multilingualOnly || multilingualEnabled)
        }

    fun visibleLeaves(branch: SearchBranch, devUnlocked: Boolean): List<SearchLeaf> =
        branch.leaves.filter { !it.devOnly || devUnlocked }
}

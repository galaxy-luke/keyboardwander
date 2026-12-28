package com.keyboardwander.settings

import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.OfflineModelRegistry
import com.keyboardwander.ipc.ThemeCatalog

/**
 * Pure Kotlin hierarchical chip-card catalog & modal state machine for Settings quick navigation.
 *
 * Design principles:
 *  - Zero Android View dependencies -> 100% JVM unit-testable.
 *  - Organized by everyday human intent (6 balanced color-coded categories + top 1-tap hot shortcuts)
 *    instead of internal developer/module structure.
 *  - Maximum 3 layers (Category -> Branch -> Leaf); direct 2-layer jumps skip needless drilling.
 *  - Hidden developer items (`*7533967#`) are dynamically filtered out unless explicitly unlocked.
 *  - Floating bottom-left capsule smoothly fades to [FAB_IDLE_ALPHA] (`0.20f` floor, never 0%).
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

internal enum class SearchAccent(
    val lightBg: Int,
    val lightBorder: Int,
    val lightInk: Int,
    val lightChipBg: Int,
    val darkBg: Int,
    val darkBorder: Int,
    val darkInk: Int,
    val darkChipBg: Int,
) {
    CORAL(
        lightBg = 0xFFFFF1F2.toInt(),
        lightBorder = 0xFFFDA4AF.toInt(),
        lightInk = 0xFFBE123C.toInt(),
        lightChipBg = 0xFFFFE4E6.toInt(),
        darkBg = 0xFF33151E.toInt(),
        darkBorder = 0xFFFB7185.toInt(),
        darkInk = 0xFFFDA4AF.toInt(),
        darkChipBg = 0xFF4C1D2A.toInt(),
    ),
    SKY(
        lightBg = 0xFFF0F9FF.toInt(),
        lightBorder = 0xFF7DD3FC.toInt(),
        lightInk = 0xFF0369A1.toInt(),
        lightChipBg = 0xFFE0F2FE.toInt(),
        darkBg = 0xFF0E293B.toInt(),
        darkBorder = 0xFF38BDF8.toInt(),
        darkInk = 0xFF7DD3FC.toInt(),
        darkChipBg = 0xFF163D57.toInt(),
    ),
    EMERALD(
        lightBg = 0xFFECFDF5.toInt(),
        lightBorder = 0xFF6EE7B7.toInt(),
        lightInk = 0xFF047857.toInt(),
        lightChipBg = 0xFFD1FAE5.toInt(),
        darkBg = 0xFF0D2E25.toInt(),
        darkBorder = 0xFF34D399.toInt(),
        darkInk = 0xFF6EE7B7.toInt(),
        darkChipBg = 0xFF144538.toInt(),
    ),
    AMBER(
        lightBg = 0xFFFFFBEB.toInt(),
        lightBorder = 0xFFFCD34D.toInt(),
        lightInk = 0xFF9A3412.toInt(),
        lightChipBg = 0xFFFEF3C7.toInt(),
        darkBg = 0xFF33230C.toInt(),
        darkBorder = 0xFFFBBF24.toInt(),
        darkInk = 0xFFFDE68A.toInt(),
        darkChipBg = 0xFF4A3311.toInt(),
    ),
    VIOLET(
        lightBg = 0xFFF5F3FF.toInt(),
        lightBorder = 0xFFC4B5FD.toInt(),
        lightInk = 0xFF6D28D9.toInt(),
        lightChipBg = 0xFFEDE9FE.toInt(),
        darkBg = 0xFF231842.toInt(),
        darkBorder = 0xFFA78BFA.toInt(),
        darkInk = 0xFFDDD6FE.toInt(),
        darkChipBg = 0xFF352463.toInt(),
    ),
    INDIGO(
        lightBg = 0xFFEEF2FF.toInt(),
        lightBorder = 0xFFA5B4FC.toInt(),
        lightInk = 0xFF3730A3.toInt(),
        lightChipBg = 0xFFE0E7FF.toInt(),
        darkBg = 0xFF181E3B.toInt(),
        darkBorder = 0xFF818CF8.toInt(),
        darkInk = 0xFFC7D2FE.toInt(),
        darkChipBg = 0xFF252D57.toInt(),
    ),
}

internal data class SearchLeaf(
    val id: String,
    val label: String,
    val target: SettingsSearchTarget,
    val isCrossLink: Boolean = false,
    val devOnly: Boolean = false,
    val liveBadge: ((KeyboardWanderPrefs) -> String?)? = null,
)

internal data class SearchBranch(
    val id: String,
    val label: String,
    val hint: String,
    val directTarget: SettingsSearchTarget? = null,
    val leaves: List<SearchLeaf> = emptyList(),
    val isCrossLink: Boolean = false,
    val devOnly: Boolean = false,
    val liveBadge: ((KeyboardWanderPrefs) -> String?)? = null,
) {
    val isDirect: Boolean get() = directTarget != null && leaves.isEmpty()
}

internal data class SearchCategory(
    val id: String,
    val title: String,
    val subtitle: String,
    val accent: SearchAccent,
    val icon: SettingsIcon,
    val branches: List<SearchBranch>,
)

internal data class QuickShortcut(
    val id: String,
    val label: String,
    val accent: SearchAccent,
    val target: SettingsSearchTarget,
    val liveBadge: ((KeyboardWanderPrefs) -> String?)? = null,
)

internal data class SettingsSearchModalState(
    val isOpen: Boolean = false,
    val selectedCategoryId: String? = null,
    val expandedBranchId: String? = null,
) {
    fun open(): SettingsSearchModalState = SettingsSearchModalState(
        isOpen = true,
        selectedCategoryId = null,
        expandedBranchId = null,
    )

    fun close(): SettingsSearchModalState = SettingsSearchModalState(
        isOpen = false,
        selectedCategoryId = null,
        expandedBranchId = null,
    )

    fun selectCategory(categoryId: String): SettingsSearchModalState = copy(
        isOpen = true,
        selectedCategoryId = categoryId,
        expandedBranchId = null,
    )

    fun goHome(): SettingsSearchModalState = copy(
        selectedCategoryId = null,
        expandedBranchId = null,
    )

    fun toggleBranch(branchId: String): SettingsSearchModalState = copy(
        expandedBranchId = if (expandedBranchId == branchId) null else branchId,
    )

    /** Handles Android Back press: L2/L3 -> Home -> Close. Returns (nextState, consumed). */
    fun handleBack(): Pair<SettingsSearchModalState, Boolean> = when {
        !isOpen -> this to false
        selectedCategoryId != null -> goHome() to true
        else -> close() to true
    }
}

internal object SettingsSearchCatalog {
    const val FAB_IDLE_DELAY_MS = 3500L
    const val FAB_IDLE_ALPHA = 0.20f
    const val FAB_ACTIVE_ALPHA = 1.0f
    const val FAB_FADE_OUT_MS = 600L
    const val FAB_WAKE_IN_MS = 140L

    const val ACTION_LIVE_RESIZE = "action_live_resize"
    const val ACTION_ONBOARDING_WIZARD = "action_onboarding_wizard"
    const val TAB_GUIDE_INDEX = 2

    val VALID_ADVANCED_CATEGORY_IDS: Set<String> = setOf(
        "ergonomics",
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

    val quickShortcuts: List<QuickShortcut> = listOf(
        QuickShortcut(
            id = "hot_theme",
            label = "換主題色",
            accent = SearchAccent.CORAL,
            target = SettingsSearchTarget.AdvancedItem("theme"),
            liveBadge = ::themeBadge,
        ),
        QuickShortcut(
            id = "hot_height",
            label = "調鍵盤高度",
            accent = SearchAccent.SKY,
            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "鍵盤高度比例"),
            liveBadge = { "${it.heightPercent}%" },
        ),
        QuickShortcut(
            id = "hot_haptic_sound",
            label = "震動與音效",
            accent = SearchAccent.AMBER,
            target = SettingsSearchTarget.AdvancedItem("gestures", matchText = "按鍵震動回饋"),
            liveBadge = ::hapticAndSoundBadge,
        ),
        QuickShortcut(
            id = "hot_touch_cal",
            label = "常按錯鍵校正",
            accent = SearchAccent.AMBER,
            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "鍵盤感應區智慧檢測"),
            liveBadge = { if (KeyboardWanderPrefs.parseTouchBiasGridHalfDp(it.touchBiasGridHalfDp) != null) "已校正" else null },
        ),
        QuickShortcut(
            id = "hot_voice",
            label = "離線語音",
            accent = SearchAccent.VIOLET,
            target = SettingsSearchTarget.AdvancedItem("offline_ai", sectionHint = "voice"),
            liveBadge = ::voiceEngineBadge,
        ),
        QuickShortcut(
            id = "hot_hw_ink",
            label = "手寫筆畫色",
            accent = SearchAccent.CORAL,
            target = SettingsSearchTarget.AdvancedItem("offline_ai", sectionHint = "handwriting_ink_color"),
            liveBadge = { KeyboardWanderPrefs.handwritingInkColorName(it.handwritingInkColor) },
        ),
        QuickShortcut(
            id = "hot_vault",
            label = "詞庫與備份",
            accent = SearchAccent.INDIGO,
            target = SettingsSearchTarget.AdvancedItem("vault"),
        ),
    )

    val categories: List<SearchCategory> = listOf(
        // 1. 顏色與外觀
        SearchCategory(
            id = "color_look",
            title = "顏色與外觀",
            subtitle = "26 款主題・筆畫色・波紋色",
            accent = SearchAccent.CORAL,
            icon = SettingsIcon.PALETTE,
            branches = listOf(
                SearchBranch(
                    id = "br_theme",
                    label = "鍵盤主題色系（26 款＋跟隨系統）",
                    hint = "海鹽薄荷、深海靜青、極黑與多款深淺配色即時換膚",
                    directTarget = SettingsSearchTarget.AdvancedItem("theme"),
                    liveBadge = ::themeBadge,
                ),
                SearchBranch(
                    id = "br_hw_ink",
                    label = "手寫筆畫顏色（10 色色塊）",
                    hint = "切換手寫軌跡色彩並即時預覽筆跡（預設主題亮色）",
                    directTarget = SettingsSearchTarget.AdvancedItem("offline_ai", sectionHint = "handwriting_ink_color"),
                    isCrossLink = true,
                    liveBadge = { KeyboardWanderPrefs.handwritingInkColorName(it.handwritingInkColor) },
                ),
                SearchBranch(
                    id = "br_voice_capsule",
                    label = "語音收音膠囊配色（10 色波紋）",
                    hint = "調整語音收音時右上動態聲波膠囊底色",
                    directTarget = SettingsSearchTarget.AdvancedItem("offline_ai", sectionHint = "voice_capsule_color"),
                    isCrossLink = true,
                    liveBadge = { KeyboardWanderPrefs.voiceCapsuleColorName(it.voiceCapsuleColor) },
                ),
                SearchBranch(
                    id = "br_visual_details",
                    label = "按鍵外觀細節",
                    hint = "按鍵圓角、滑行軌跡線與底部即時預覽疊層",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_corner_radius",
                            label = "按鍵圓角大小",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "按鍵圓角半徑"),
                            liveBadge = { "${it.keyCornerRadiusDp}dp" },
                        ),
                        SearchLeaf(
                            id = "leaf_glide_trail",
                            label = "滑行軌跡線",
                            target = SettingsSearchTarget.AdvancedItem("gestures", matchText = "顯示滑行軌跡線"),
                            liveBadge = { onOffBadge(it.glideTrailEnabled) },
                        ),
                        SearchLeaf(
                            id = "leaf_live_preview",
                            label = "底部即時鍵盤預覽疊層",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "底部即時鍵盤預覽疊層"),
                        ),
                    ),
                ),
            ),
        ),

        // 2. 大小、字體與版面
        SearchCategory(
            id = "size_layout",
            title = "大小、字體與版面",
            subtitle = "高度・大字・單手・工具列",
            accent = SearchAccent.SKY,
            icon = SettingsIcon.SLIDERS,
            branches = listOf(
                SearchBranch(
                    id = "br_live_resize",
                    label = "真實鍵盤四邊拖拉調整",
                    hint = "立即叫出真鍵盤，直接拖拉高度與左右位置",
                    directTarget = SettingsSearchTarget.DirectAction(ACTION_LIVE_RESIZE),
                    liveBadge = { "${it.heightPercent}%" },
                ),
                SearchBranch(
                    id = "br_height_margin",
                    label = "高度、抬高與邊緣留白",
                    hint = "調整鍵盤高度比例、避開導覽列與防手機殼誤觸",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_height_pct",
                            label = "鍵盤高度比例",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "鍵盤高度比例"),
                            liveBadge = { "${it.heightPercent}%" },
                        ),
                        SearchLeaf(
                            id = "leaf_bottom_offset",
                            label = "底部抬高（避導覽列）",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "底部抬高間距"),
                            liveBadge = { "${it.bottomOffsetDp}dp" },
                        ),
                        SearchLeaf(
                            id = "leaf_side_bezel",
                            label = "左右防手機殼留白",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "左右防殼留白"),
                            liveBadge = { "${it.sideEdgePaddingDp}dp" },
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_font_size",
                    label = "字體與角標大小",
                    hint = "放大按鍵字體、右上／右下角標或長輩友善大候選字",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_key_font",
                            label = "按鍵字體比例",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "按鍵字體比例"),
                            liveBadge = { "${it.fontScalePercent}%" },
                        ),
                        SearchLeaf(
                            id = "leaf_sub_scale",
                            label = "角符號大小（右上／右下）",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "角符號大小"),
                            liveBadge = { "${it.subLabelScalePercent}%" },
                        ),
                        SearchLeaf(
                            id = "leaf_cand_font",
                            label = "長輩友善大字候選詞",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "長輩友善大字候選詞"),
                            liveBadge = { "${it.candidateFontSp}sp" },
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_one_handed_floating",
                    label = "單手模式與漂浮鍵盤",
                    hint = "大螢幕縮排單手好打，或自由拖移懸浮鍵盤",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_one_handed",
                            label = "單手模式（左／右手縮排）",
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
                            label = "漂浮鍵盤（自由拖移）",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", sectionHint = "layout_floating"),
                            liveBadge = { onOffBadge(it.floatingModeEnabled) },
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_bars_numbers",
                    label = "工具列、數字列與鍵面精簡",
                    hint = "加開頂部 1–0 數字排，或隱藏上方橫條省出畫面空間",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_num_row_zh",
                            label = "注音常駐 1–0 數字列",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "注音鍵盤常駐頂部數字列"),
                            liveBadge = { onOffBadge(it.numberRowZhuyin) },
                        ),
                        SearchLeaf(
                            id = "leaf_num_row_en",
                            label = "英文常駐 1–0 數字列",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "英文鍵盤常駐頂部數字列"),
                            liveBadge = { onOffBadge(it.numberRowEnglish) },
                        ),
                        SearchLeaf(
                            id = "leaf_top_toolbar",
                            label = "頂部工具列顯示與自動收合",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "強制顯示頂部工具列"),
                            liveBadge = { onOffBadge(it.showTopToolbar) },
                        ),
                        SearchLeaf(
                            id = "leaf_cand_bar",
                            label = "候選字卡列顯示與自動收合",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "關聯字卡自動收合"),
                            liveBadge = { onOffBadge(it.showCandidateBar) },
                        ),
                        SearchLeaf(
                            id = "leaf_toolbar_icons",
                            label = "工具列語音／翻譯／地球鍵",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "工具列顯示語音按鈕"),
                        ),
                    ),
                ),
            ),
        ),

        // 3. 打字、注音與選字
        SearchCategory(
            id = "typing_zh_en",
            title = "打字、注音與選字",
            subtitle = "輸入法・注音容錯・中英繁簡",
            accent = SearchAccent.EMERALD,
            icon = SettingsIcon.KEYBOARD,
            branches = listOf(
                SearchBranch(
                    id = "br_zh_mode",
                    label = "切換中文輸入法配置",
                    hint = "大千 41、倚天 26、許氏 26、3×4 九宮格、五筆畫、全拼與雙拼",
                    directTarget = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "中文輸入模式與鍵盤手感"),
                    liveBadge = ::zhInputModeBadge,
                ),
                SearchBranch(
                    id = "br_zhuyin_assist",
                    label = "注音智慧容錯與改詞",
                    hint = "無聲調首碼、按反重排、鄰鍵誤觸修復與不成字警示",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_shorthand",
                            label = "首碼簡拼與無聲調聯想",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "注音首碼簡拼與無聲調即時聯想"),
                            liveBadge = { onOffBadge(it.zhuyinShorthandEnabled) },
                        ),
                        SearchLeaf(
                            id = "leaf_order_tol",
                            label = "聲韻母按反自動重排",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "聲韻母按反"),
                            liveBadge = { onOffBadge(it.zhuyinOrderTolerance) },
                        ),
                        SearchLeaf(
                            id = "leaf_neighbor_repair",
                            label = "鄰鍵修復等級與不成字警示",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "大千注音鄰鍵誤觸修復"),
                            liveBadge = ::repairLevelBadge,
                        ),
                        SearchLeaf(
                            id = "leaf_segment_edit",
                            label = "長句分段改詞（不清空整句）",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "長句分段改詞"),
                            liveBadge = { onOffBadge(it.zhuyinSegmentEditEnabled) },
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_en_mixed",
                    label = "英文輸入與中英混打",
                    hint = "中文盤直接混打英文、英文拼字字卡、空白鍵防亂改與各 App 記憶",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_zh_mixed_en",
                            label = "中文模式自動混打英文",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "中文模式自動混打英文"),
                            liveBadge = { onOffBadge(it.zhuyinMixedEnglish) },
                        ),
                        SearchLeaf(
                            id = "leaf_en_suggest",
                            label = "英文拼字建議字卡",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "英文模式顯示拼字建議字卡"),
                            liveBadge = { onOffBadge(it.englishSuggestionsEnabled) },
                        ),
                        SearchLeaf(
                            id = "leaf_en_autocorrect",
                            label = "英文空白鍵自動校正",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "英文空白鍵自動校正"),
                            liveBadge = { onOffBadge(it.englishAutoCorrect) },
                        ),
                        SearchLeaf(
                            id = "leaf_per_app_lang",
                            label = "依各 App 獨立記憶中英繁簡",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "依各 App 獨立記憶"),
                            liveBadge = { onOffBadge(it.perAppLanguageMemory) },
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_predict_opencc",
                    label = "聯想推薦、補標點與繁簡轉換",
                    hint = "下詞關聯、前文習慣、一鍵補句號問號與 OpenCC 兩岸慣用詞",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_zh_next_word",
                            label = "中文關聯聯想與前文習慣",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "中文關聯聯想字"),
                            liveBadge = { onOffBadge(it.zhNextWordPredictions) },
                        ),
                        SearchLeaf(
                            id = "leaf_offline_punct",
                            label = "離線一鍵補標點建議",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "離線一鍵補標點建議"),
                            liveBadge = { onOffBadge(it.offlinePunctSuggestEnabled) },
                        ),
                        SearchLeaf(
                            id = "leaf_opencc",
                            label = "OpenCC 兩岸慣用詞自動互轉",
                            target = SettingsSearchTarget.AdvancedItem("gestures", matchText = "OpenCC 兩岸慣用詞彙自動互轉"),
                            liveBadge = { onOffBadge(it.openccRegionalIdioms) },
                        ),
                    ),
                ),
            ),
        ),

        // 4. 手勢、手感與聲音震動
        SearchCategory(
            id = "gesture_sound",
            title = "手勢、手感與聲音震動",
            subtitle = "校正誤觸・上下滑・震動音效",
            accent = SearchAccent.AMBER,
            icon = SettingsIcon.SPARKLE,
            branches = listOf(
                SearchBranch(
                    id = "br_touch_accuracy",
                    label = "常按錯鍵？觸控準度校正",
                    hint = "36 點盲打智慧檢測、左右半區微調與按鍵間隙感應",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_touch_wizard",
                            label = "36 點盲打智慧校正精靈",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "鍵盤感應區智慧檢測"),
                        ),
                        SearchLeaf(
                            id = "leaf_touch_sliders",
                            label = "左右半區觸控補償滑桿",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "左半區 · 水平補償"),
                        ),
                        SearchLeaf(
                            id = "leaf_gap_sensing",
                            label = "按鍵間隙寬度與 8 向空白感應",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "空白區智慧邊界感應"),
                            liveBadge = { "${it.keyGapDp}dp" },
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_vertical_flick",
                    label = "上下滑快輸入與標點盤",
                    hint = "統一「右上＝上滑、右下＝下滑」、英文上滑大寫與 [123] 八向",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_flick_master",
                            label = "一般鍵上下撥動輸入角標",
                            target = SettingsSearchTarget.AdvancedItem("quick_input", matchText = "一般鍵上下撥動"),
                            liveBadge = { onOffBadge(it.flickDownSymbols) },
                        ),
                        SearchLeaf(
                            id = "leaf_dual_flick",
                            label = "注音／英文雙向快滑規則",
                            target = SettingsSearchTarget.AdvancedItem("quick_input", matchText = "注音鍵盤雙向快滑"),
                            liveBadge = ::englishFlickBadge,
                        ),
                        SearchLeaf(
                            id = "leaf_comma_voice",
                            label = "逗號下滑語音與 4×7 標點盤",
                            target = SettingsSearchTarget.AdvancedItem("quick_input", matchText = "逗號鍵（，/ ,）下滑開啟麥克風"),
                            liveBadge = { onOffBadge(it.commaFlickDownVoice) },
                        ),
                        SearchLeaf(
                            id = "leaf_eight_way",
                            label = "[123] 八方向十字快捷自訂",
                            target = SettingsSearchTarget.AdvancedItem("flick"),
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_glide_press",
                    label = "滑行輸入、長按與游標",
                    hint = "中英文一筆滑行、長按觸發秒數、連點空白句號與游標鍵",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_glide",
                            label = "英文與注音滑行輸入（含靈敏度）",
                            target = SettingsSearchTarget.AdvancedItem("gestures", matchText = "英文滑行輸入"),
                            liveBadge = { onOffBadge(it.glideTypingEnabled || it.zhuyinGlideEnabled) },
                        ),
                        SearchLeaf(
                            id = "leaf_long_press_ms",
                            label = "長按輸入副符號毫秒",
                            target = SettingsSearchTarget.AdvancedItem("ergonomics", matchText = "長按輸入副符號毫秒"),
                            liveBadge = { "${it.longPressMs}ms" },
                        ),
                        SearchLeaf(
                            id = "leaf_double_space",
                            label = "連點兩下空白鍵插入句號",
                            target = SettingsSearchTarget.AdvancedItem("gestures", matchText = "連點兩下空白鍵插入句號"),
                            liveBadge = { onOffBadge(it.doubleSpacePeriod) },
                        ),
                        SearchLeaf(
                            id = "leaf_cursor_arrows",
                            label = "工具列游標左右微調鈕",
                            target = SettingsSearchTarget.AdvancedItem("gestures", matchText = "工具列游標左右微調鈕"),
                            liveBadge = { onOffBadge(it.showCursorArrows) },
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_haptic_sound",
                    label = "按鍵震動與機械軸音效",
                    hint = "調整震動波形強度長短，以及紅軸／茶軸／青軸打字音效",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_haptic",
                            label = "按鍵震動（波形／強度／時長）",
                            target = SettingsSearchTarget.AdvancedItem("gestures", matchText = "按鍵震動回饋"),
                            liveBadge = { if (it.hapticEnabled) "${it.hapticAmplitudePercent}%" else "關" },
                        ),
                        SearchLeaf(
                            id = "leaf_sound",
                            label = "按鍵音效（機械軸／音量／音調）",
                            target = SettingsSearchTarget.AdvancedItem("gestures", matchText = "按鍵音效"),
                            liveBadge = { if (it.keySoundEnabled) "${it.keySoundVolume}%" else "關" },
                        ),
                    ),
                ),
            ),
        ),

        // 5. 語音、手寫與翻譯
        SearchCategory(
            id = "voice_hw_tx",
            title = "語音、手寫與翻譯",
            subtitle = "免聯網語音・草書手寫・翻譯",
            accent = SearchAccent.VIOLET,
            icon = SettingsIcon.MIC,
            branches = listOf(
                SearchBranch(
                    id = "br_voice",
                    label = "離線語音輸入設定",
                    hint = "下載中階／旗艦語音包、精簡模式、靜音秒數與口說標點",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_voice_engine",
                            label = "下載與切換語音引擎",
                            target = SettingsSearchTarget.AdvancedItem("offline_ai", sectionHint = "voice"),
                            liveBadge = ::voiceEngineBadge,
                        ),
                        SearchLeaf(
                            id = "leaf_voice_silence",
                            label = "靜音自動中斷與抗噪等級",
                            target = SettingsSearchTarget.AdvancedItem("offline_ai", sectionHint = "voice", matchText = "連續無人聲自動中斷秒數"),
                            liveBadge = { "${it.voiceSilenceTimeoutSec}秒" },
                        ),
                        SearchLeaf(
                            id = "leaf_voice_punct",
                            label = "口說標點與自訂關聯規則",
                            target = SettingsSearchTarget.AdvancedItem("offline_ai", sectionHint = "voice_punct"),
                            liveBadge = { onOffBadge(it.voiceSpokenPunctuationEnabled) },
                        ),
                        SearchLeaf(
                            id = "leaf_voice_color_link",
                            label = "收音膠囊配色（10 色）",
                            target = SettingsSearchTarget.AdvancedItem("offline_ai", sectionHint = "voice_capsule_color"),
                            isCrossLink = true,
                            liveBadge = { KeyboardWanderPrefs.voiceCapsuleColorName(it.voiceCapsuleColor) },
                        ),
                        SearchLeaf(
                            id = "leaf_voice_comma_link",
                            label = "逗號鍵下滑啟動語音",
                            target = SettingsSearchTarget.AdvancedItem("quick_input", matchText = "逗號鍵（，/ ,）下滑開啟麥克風"),
                            isCrossLink = true,
                            liveBadge = { onOffBadge(it.commaFlickDownVoice) },
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_handwriting",
                    label = "離線草書手寫設定",
                    hint = "下載繁體手寫模型、筆畫 10 色、注音標註與停筆速度",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_hw_model",
                            label = "下載繁體手寫模型 (~18 MB)",
                            target = SettingsSearchTarget.AdvancedItem("offline_ai", sectionHint = "handwriting"),
                        ),
                        SearchLeaf(
                            id = "leaf_hw_ink_link",
                            label = "手寫筆畫顏色（10 色色塊）",
                            target = SettingsSearchTarget.AdvancedItem("offline_ai", sectionHint = "handwriting_ink_color"),
                            isCrossLink = true,
                            liveBadge = { KeyboardWanderPrefs.handwritingInkColorName(it.handwritingInkColor) },
                        ),
                        SearchLeaf(
                            id = "leaf_hw_bopomofo",
                            label = "手寫候選自動標註注音讀音",
                            target = SettingsSearchTarget.AdvancedItem("offline_ai", sectionHint = "handwriting", matchText = "手寫候選字自動標註注音讀音"),
                            liveBadge = { onOffBadge(it.handwritingShowBopomofo) },
                        ),
                        SearchLeaf(
                            id = "leaf_hw_speed",
                            label = "停筆自動上字速度",
                            target = SettingsSearchTarget.AdvancedItem("offline_ai", sectionHint = "handwriting", matchText = "停筆自動上字並清畫布間隔"),
                            liveBadge = { "${it.handwritingAutoCommitMs}ms" },
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_translate",
                    label = "離線即時翻譯語言包（a文）",
                    hint = "一鍵下載繁中＋英文，或管理日韓泰越歐共 10 國離線語包",
                    directTarget = SettingsSearchTarget.AdvancedItem("offline_ai", sectionHint = "translate"),
                ),
            ),
        ),

        // 6. 詞庫、隱私與其他
        SearchCategory(
            id = "vault_other",
            title = "詞庫、隱私與其他",
            subtitle = "個人字典・備份・剪貼簿・教學",
            accent = SearchAccent.INDIGO,
            icon = SettingsIcon.SHIELD_CHECK,
            branches = listOf(
                SearchBranch(
                    id = "br_personal_dict",
                    label = "個人字典與外部匯入",
                    hint = "加密自造詞庫、匯入新酷音／CSV／Rime 與忘記已學詞",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_user_phrases",
                            label = "加密自造詞庫與常用片語",
                            target = SettingsSearchTarget.AdvancedItem("vault", matchText = "個人自造詞庫"),
                        ),
                        SearchLeaf(
                            id = "leaf_external_import",
                            label = "匯入外部字典（CSV／JSON／新酷音）",
                            target = SettingsSearchTarget.AdvancedItem("vault", matchText = "匯入外部個人詞庫"),
                        ),
                        SearchLeaf(
                            id = "leaf_learned_words",
                            label = "自動學習詞彙檢視與單筆忘記",
                            target = SettingsSearchTarget.AdvancedItem("vault", matchText = "已學詞彙檢視"),
                            liveBadge = { onOffBadge(it.autoLearnDictEnabled) },
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_backup",
                    label = "換機加密備份 (.keyboardwanderbak)",
                    hint = "零帳號端對端加密匯出與還原全部設定與個人詞庫",
                    directTarget = SettingsSearchTarget.AdvancedItem("vault", matchText = "零帳號換機備份"),
                ),
                SearchBranch(
                    id = "br_clipboard_armor",
                    label = "剪貼簿、信箱記憶與金融裝甲",
                    hint = "自動焚毀雙欄剪貼簿、加密釘選片語與銀行 App 自動裝甲",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_clipboard",
                            label = "裝甲剪貼簿與加密釘選",
                            target = SettingsSearchTarget.AdvancedItem("gestures", sectionHint = "clipboard"),
                            liveBadge = { if (it.clipboardHistoryEnabled) "${it.clipboardTtlMinutes}分" else "關" },
                        ),
                        SearchLeaf(
                            id = "leaf_email_history",
                            label = "自動記憶常用信箱與網域",
                            target = SettingsSearchTarget.AdvancedItem("gestures", matchText = "自動記憶常用信箱與網域"),
                            liveBadge = { onOffBadge(it.emailHistoryEnabled) },
                        ),
                        SearchLeaf(
                            id = "leaf_financial_armor",
                            label = "金融／支付／密碼管家自動裝甲",
                            target = SettingsSearchTarget.AdvancedItem("gestures", matchText = "金融／支付／密碼管家自動裝甲"),
                            liveBadge = { onOffBadge(it.financialAutoArmorEnabled) },
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_overlay_packs",
                    label = "擴充詞包與錯詞熱修 (.fkdict)",
                    hint = "匯入、驗證與一鍵回滾零拷貝擴充詞庫",
                    directTarget = SettingsSearchTarget.AdvancedItem("overlay_packs"),
                ),
                SearchBranch(
                    id = "br_help_more",
                    label = "試打、教學、效能與授權",
                    hint = "密碼裝甲試煉場、重開新手引導、手勢圖解與零個資回報",
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_sandbox",
                            label = "即時打字試煉場（密碼裝甲實測）",
                            target = SettingsSearchTarget.AdvancedItem("sandbox"),
                        ),
                        SearchLeaf(
                            id = "leaf_onboarding",
                            label = "重開新手引導（4 題快速設定）",
                            target = SettingsSearchTarget.DirectAction(ACTION_ONBOARDING_WIZARD),
                        ),
                        SearchLeaf(
                            id = "leaf_gesture_guide",
                            label = "手勢動畫教學頁",
                            target = SettingsSearchTarget.TabPage(TAB_GUIDE_INDEX),
                        ),
                        SearchLeaf(
                            id = "leaf_perf_pqc",
                            label = "即時效能 HUD 與零個資回報",
                            target = SettingsSearchTarget.AdvancedItem("pqc_updates"),
                            liveBadge = { if (it.debugPerfHudEnabled) "HUD開" else null },
                        ),
                        SearchLeaf(
                            id = "leaf_licenses",
                            label = "關於與開放原始碼授權",
                            target = SettingsSearchTarget.AdvancedItem("about_licenses"),
                        ),
                    ),
                ),
                SearchBranch(
                    id = "br_dev_hidden",
                    label = "開發者隱藏工具",
                    hint = "像素白板與鍵盤手感測驗室（已解鎖顯示）",
                    devOnly = true,
                    leaves = listOf(
                        SearchLeaf(
                            id = "leaf_pixel_board",
                            label = "像素白板（Casio LCD 點陣）",
                            target = SettingsSearchTarget.AdvancedItem("pixel_board_dev"),
                            devOnly = true,
                            liveBadge = { onOffBadge(it.pixelBoardEnabled) },
                        ),
                        SearchLeaf(
                            id = "leaf_dev_touch_lab",
                            label = "鍵盤手感測驗室",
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

    fun visibleBranches(category: SearchCategory, devUnlocked: Boolean): List<SearchBranch> =
        category.branches.filter { !it.devOnly || devUnlocked }

    fun visibleLeaves(branch: SearchBranch, devUnlocked: Boolean): List<SearchLeaf> =
        branch.leaves.filter { !it.devOnly || devUnlocked }
}

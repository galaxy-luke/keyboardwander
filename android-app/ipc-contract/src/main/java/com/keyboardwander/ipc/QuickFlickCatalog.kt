package com.keyboardwander.ipc

/**
 * Shared catalog of customizable actions for Keyboard-Wander's 5-Way Quick-Flick Cross key ([123]).
 * Pure Kotlin metadata shared by :ime (Canvas HUD & dispatch) and :app-settings (customizer UI).
 */
data class QuickFlickOption(
    val id: String,
    val title: String,
    val shortLabel: String,
    val description: String,
    val titleKey: String = "flick.title.$id",
    val shortKey: String = "flick.short.$id",
    val descKey: String = "flick.desc.$id",
)

object QuickFlickCatalog {
    const val ACTION_SETTINGS = "settings"
    const val ACTION_TRANSLATE = "translate"
    const val ACTION_VOICE = "voice"
    const val ACTION_HANDWRITING = "handwriting"
    const val ACTION_CLIPBOARD = "clipboard"
    const val ACTION_TRAD_SIMP = "trad_simp"
    const val ACTION_INCOGNITO = "incognito"
    const val ACTION_RESIZE = "resize"
    const val ACTION_ZH_LAYOUT = "zh_layout"
    const val ACTION_EMOJI = "emoji"
    const val ACTION_STYLE_PROFILE = "style_profile"
    const val ACTION_ONE_HANDED = "one_handed"
    const val ACTION_FLOATING_MODE = "floating_mode"
    const val ACTION_NONE = "none"

    const val DEFAULT_LEFT = ACTION_SETTINGS
    const val DEFAULT_UP_LEFT = ACTION_TRANSLATE
    const val DEFAULT_UP = ACTION_VOICE
    const val DEFAULT_UP_RIGHT = ACTION_HANDWRITING
    const val DEFAULT_RIGHT = ACTION_CLIPBOARD
    const val DEFAULT_DOWN_RIGHT = ACTION_RESIZE
    const val DEFAULT_DOWN = ACTION_INCOGNITO
    const val DEFAULT_DOWN_LEFT = ACTION_NONE

    val ALL: List<QuickFlickOption> = listOf(
        QuickFlickOption(ACTION_SETTINGS, "鍵盤漫遊 設定", "設定", "快速開啟主設定中心"),
        QuickFlickOption(ACTION_TRANSLATE, "離線即時翻譯", "翻譯", "100% 離線雙向即時翻譯列"),
        QuickFlickOption(ACTION_VOICE, "離線語音輸入", "語音", "啟動本機離線語音辨識"),
        QuickFlickOption(ACTION_HANDWRITING, "離線手寫輸入", "手寫", "開啟手寫板（支援全螢幕手寫）"),
        QuickFlickOption(ACTION_CLIPBOARD, "裝甲剪貼簿", "剪貼", "開啟雙欄暫存與加密釘選"),
        QuickFlickOption(ACTION_TRAD_SIMP, "繁／簡體切換", "繁簡", "OpenCC 台灣正體／大陸簡體即時互轉"),
        QuickFlickOption(ACTION_INCOGNITO, "隱身無痕模式", "隱身", "手動凍結詞頻學習與剪貼紀錄"),
        QuickFlickOption(ACTION_RESIZE, "調整鍵盤尺寸", "尺寸", "直接在鍵盤上拖拉調整高度與抬高"),
        QuickFlickOption(ACTION_ZH_LAYOUT, "切換中文輸入模式", "中排", "快速切換大千／倚天 26／許氏 26／3×4／筆畫／拼音"),
        QuickFlickOption(ACTION_EMOJI, "表情與顏文字", "表情", "開啟 100% 離線純 Unicode 表情與顏文字面板"),
        QuickFlickOption(ACTION_STYLE_PROFILE, "選字風格（均／聊／書）", "風格", "切換擴充詞包與 N-gram 風格（需掛載詞包才生效）"),
        QuickFlickOption(ACTION_ONE_HANDED, "單手模式（靠左／靠右）", "單手", "切換全寬／單手靠左或靠右（依設定偏好左右手）"),
        QuickFlickOption(ACTION_FLOATING_MODE, "漂浮模式（可自由拖移）", "漂浮", "切換圓角懸浮鍵盤，底部把手可自由拖移"),
        QuickFlickOption(ACTION_NONE, "停用此方向", "停用", "此方向不觸發任何動作"),
    )

    private val byId = ALL.associateBy { it.id }

    fun isValidAction(id: String?): Boolean = id != null && byId.containsKey(id)

    fun optionFor(id: String?): QuickFlickOption = byId[id] ?: byId.getValue(ACTION_NONE)

    fun shortLabelFor(id: String?): String {
        val opt = optionFor(id)
        return AppI18n.t(opt.shortKey, opt.shortLabel)
    }

    fun titleFor(id: String?): String {
        val opt = optionFor(id)
        return AppI18n.t(opt.titleKey, opt.title)
    }

    fun descriptionFor(id: String?): String {
        val opt = optionFor(id)
        return AppI18n.t(opt.descKey, opt.description)
    }
}

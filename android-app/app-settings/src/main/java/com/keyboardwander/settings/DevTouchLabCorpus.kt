package com.keyboardwander.settings

import kotlin.random.Random

/**
 * Pure JVM-testable unlimited prompt generator for Developer-Mode Touch Lab (`*7533967#`).
 *
 * Covers:
 *  - All 37 Bopomofo symbols + all 4 tone marks + 1st-tone space on Daqian 41-key layout.
 *  - All 26 English QWERTY letters (`a`..`z`) including cross-row vertical jumps & outer-edge keys.
 *  - Coverage-balanced sampling that dynamically targets under-sampled keys/zones without repeating recent prompts.
 */
internal object DevTouchLabCorpus {

    enum class LabMode(val label: String, val shortLabel: String) {
        ZHUYIN("中文注音（大千）", "中文注音"),
        ENGLISH("英文單字（QWERTY）", "英文單字"),
        MIXED("中英交錯（3中2英）", "中英交錯"),
        COVERAGE("全盤弱區強化", "弱區強化"),
    }

    enum class PromptLang { ZH, EN }

    data class LabPrompt(
        val id: Int,
        val lang: PromptLang,
        val text: String,
        val bopomofoHint: String,
        val expectedCodes: List<Int>,
    )

    /** Exact Daqian 41-key ASCII keycode mapping matching `:ime` `LayoutSpec.buildDaqianRows`. */
    val BOPOMOFO_TO_DAQIAN: Map<Char, Int> = mapOf(
        // Row 0
        'ㄅ' to '1'.code, 'ㄉ' to '2'.code, 'ˇ' to '3'.code, 'ˋ' to '4'.code, 'ㄓ' to '5'.code,
        'ˊ' to '6'.code, '˙' to '7'.code, 'ㄚ' to '8'.code, 'ㄞ' to '9'.code, 'ㄢ' to '0'.code,
        // Row 1
        'ㄆ' to 'q'.code, 'ㄊ' to 'w'.code, 'ㄍ' to 'e'.code, 'ㄐ' to 'r'.code, 'ㄔ' to 't'.code,
        'ㄗ' to 'y'.code, 'ㄧ' to 'u'.code, 'ㄛ' to 'i'.code, 'ㄟ' to 'o'.code, 'ㄣ' to 'p'.code,
        // Row 2
        'ㄇ' to 'a'.code, 'ㄋ' to 's'.code, 'ㄎ' to 'd'.code, 'ㄑ' to 'f'.code, 'ㄕ' to 'g'.code,
        'ㄘ' to 'h'.code, 'ㄨ' to 'j'.code, 'ㄜ' to 'k'.code, 'ㄠ' to 'l'.code, 'ㄤ' to ';'.code,
        // Row 3
        'ㄈ' to 'z'.code, 'ㄌ' to 'x'.code, 'ㄏ' to 'c'.code, 'ㄒ' to 'v'.code, 'ㄖ' to 'b'.code,
        'ㄙ' to 'n'.code, 'ㄩ' to 'm'.code, 'ㄝ' to ','.code, 'ㄡ' to '.'.code, 'ㄥ' to '/'.code,
        // Row 4
        'ㄦ' to '-'.code,
    )

    val DAQIAN_TO_BOPOMOFO: Map<Int, String> =
        BOPOMOFO_TO_DAQIAN.entries.associate { (k, v) -> v to k.toString() } + (32 to "空白")

    private val TONE_CHARS = setOf('ˊ', 'ˇ', 'ˋ', '˙')

    /**
     * Converts space-separated Bopomofo syllables (e.g. `"ㄊㄞˊ ㄨㄢ"`) into Daqian keycode stream.
     * 1st-tone syllables (no explicit tone mark) append Space (`32`) as optional 1st-tone terminator.
     */
    fun bopomofoToDaqianCodes(bopomofo: String): List<Int> {
        val out = ArrayList<Int>(bopomofo.length + 4)
        for (syllable in bopomofo.trim().split(' ')) {
            val s = syllable.trim()
            if (s.isEmpty()) continue
            var hasTone = false
            for (ch in s) {
                val code = BOPOMOFO_TO_DAQIAN[ch] ?: continue
                if (ch in TONE_CHARS) hasTone = true
                out.add(code)
            }
            if (!hasTone) {
                out.add(' '.code)
            }
        }
        return out
    }

    fun englishToCodes(word: String): List<Int> =
        word.lowercase().mapNotNull { ch -> if (ch in 'a'..'z') ch.code else null }

    data class ZhEntry(val word: String, val bopomofo: String)

    /**
     * Curated Taiwan daily vocabulary (144 entries) covering EVERY Bopomofo symbol (37),
     * all 4 tone marks (`ˊˇˋ˙`) and 1st-tone space, plus outer corners & cross-row transitions.
     */
    val ZH_ENTRIES: List<ZhEntry> = listOf(
        ZhEntry("台灣", "ㄊㄞˊ ㄨㄢ"),
        ZhEntry("鍵盤", "ㄐㄧㄢˋ ㄆㄢˊ"),
        ZhEntry("手機", "ㄕㄡˇ ㄐㄧ"),
        ZhEntry("星際戰士", "ㄒㄧㄥ ㄐㄧˋ ㄓㄢˋ ㄕˋ"),
        ZhEntry("沒問題", "ㄇㄟˊ ㄨㄣˋ ㄊㄧˊ"),
        ZhEntry("晚上吃飯", "ㄨㄢˇ ㄕㄤˋ ㄔ ㄈㄢˋ"),
        ZhEntry("電腦工程", "ㄉㄧㄢˋ ㄋㄠˇ ㄍㄨㄥ ㄔㄥˊ"),
        ZhEntry("怎麼辦", "ㄗㄣˇ ㄇㄜ˙ ㄅㄢˋ"),
        ZhEntry("什麼時候", "ㄕㄜˊ ㄇㄜ˙ ㄕˊ ㄏㄡˋ"),
        ZhEntry("其實還好", "ㄑㄧˊ ㄕˊ ㄏㄞˊ ㄏㄠˇ"),
        ZhEntry("而且", "ㄦˊ ㄑㄧㄝˇ"),
        ZhEntry("耳朵", "ㄦˇ ㄉㄨㄛ"),
        ZhEntry("兒子", "ㄦˊ ㄗ˙"),
        ZhEntry("自然", "ㄗˋ ㄖㄢˊ"),
        ZhEntry("資源", "ㄗ ㄩㄢˊ"),
        ZhEntry("彩色", "ㄘㄞˇ ㄙㄜˋ"),
        ZhEntry("速度", "ㄙㄨˋ ㄉㄨˋ"),
        ZhEntry("非常快樂", "ㄈㄟ ㄔㄤˊ ㄎㄨㄞˋ ㄌㄜˋ"),
        ZhEntry("方向", "ㄈㄤ ㄒㄧㄤˋ"),
        ZhEntry("朋友", "ㄆㄥˊ ㄧㄡˇ"),
        ZhEntry("經驗", "ㄐㄧㄥ ㄧㄢˋ"),
        ZhEntry("確認", "ㄑㄩㄝˋ ㄖㄣˋ"),
        ZhEntry("練習", "ㄌㄧㄢˋ ㄒㄧˊ"),
        ZhEntry("測試", "ㄘㄜˋ ㄕˋ"),
        ZhEntry("系統設定", "ㄒㄧˋ ㄊㄨㄥˇ ㄕㄜˋ ㄉㄧㄥˋ"),
        ZhEntry("調整手感", "ㄊㄧㄠˊ ㄓㄥˇ ㄕㄡˇ ㄍㄢˇ"),
        ZhEntry("靈敏精準", "ㄌㄧㄥˊ ㄇㄧㄣˇ ㄐㄧㄥ ㄓㄨㄣˇ"),
        ZhEntry("左右上下", "ㄗㄨㄛˇ ㄧㄡˋ ㄕㄤˋ ㄒㄧㄚˋ"),
        ZhEntry("中間旁邊", "ㄓㄨㄥ ㄐㄧㄢ ㄆㄤˊ ㄅㄧㄢ"),
        ZhEntry("螢幕觸控", "ㄧㄥˊ ㄇㄨˋ ㄔㄨˋ ㄎㄨㄥˋ"),
        ZhEntry("指腹誤觸", "ㄓˇ ㄈㄨˋ ㄨˋ ㄔㄨˋ"),
        ZhEntry("改善問題", "ㄍㄞˇ ㄕㄢˋ ㄨㄣˋ ㄊㄧˊ"),
        ZhEntry("解決方案", "ㄐㄧㄝˇ ㄐㄩㄝˊ ㄈㄤ ㄢˋ"),
        ZhEntry("資料統計", "ㄗ ㄌㄧㄠˋ ㄊㄨㄥˇ ㄐㄧˋ"),
        ZhEntry("結果分析", "ㄐㄧㄝˊ ㄍㄨㄛˇ ㄈㄣ ㄒㄧ"),
        ZhEntry("按鈕邊緣", "ㄢˋ ㄋㄧㄡˇ ㄅㄧㄢ ㄩㄢˊ"),
        ZhEntry("高度大小", "ㄍㄠ ㄉㄨˋ ㄉㄚˋ ㄒㄧㄠˇ"),
        ZhEntry("顏色深淺", "ㄧㄢˊ ㄙㄜˋ ㄕㄣ ㄑㄧㄢˇ"),
        ZhEntry("離線語音", "ㄌㄧˊ ㄒㄧㄢˋ ㄩˇ ㄧㄣ"),
        ZhEntry("手寫翻譯", "ㄕㄡˇ ㄒㄧㄝˇ ㄈㄢ ㄧˋ"),
        ZhEntry("備份加密", "ㄅㄟˋ ㄈㄣˋ ㄐㄧㄚ ㄇㄧˋ"),
        ZhEntry("安全隱私", "ㄢ ㄑㄩㄢˊ ㄧㄣˇ ㄙ"),
        ZhEntry("下載更新", "ㄒㄧㄚˋ ㄗㄞˇ ㄍㄥ ㄒㄧㄣ"),
        ZhEntry("模型詞庫", "ㄇㄛˊ ㄒㄧㄥˊ ㄘˊ ㄎㄨˋ"),
        ZhEntry("自動學習", "ㄗˋ ㄉㄨㄥˋ ㄒㄩㄝˊ ㄒㄧˊ"),
        ZhEntry("紀錄開關", "ㄐㄧˋ ㄌㄨˋ ㄎㄞ ㄍㄨㄢ"),
        ZhEntry("切換語言", "ㄑㄧㄝ ㄏㄨㄢˋ ㄩˇ ㄧㄢˊ"),
        ZhEntry("空白刪除", "ㄎㄨㄥˋ ㄅㄞˊ ㄕㄢ ㄔㄨˊ"),
        ZhEntry("取消完成", "ㄑㄩˇ ㄒㄧㄠ ㄨㄢˊ ㄔㄥˊ"),
        ZhEntry("繼續開始", "ㄐㄧˋ ㄒㄩˋ ㄎㄞ ㄕˇ"),
        ZhEntry("結束離開", "ㄐㄧㄝˊ ㄕㄨˋ ㄌㄧˊ ㄎㄞ"),
        ZhEntry("真的不錯", "ㄓㄣ ㄉㄜ˙ ㄅㄨˊ ㄘㄨㄛˋ"),
        ZhEntry("應該可以", "ㄧㄥ ㄍㄞ ㄎㄜˇ ㄧˇ"),
        ZhEntry("可能需要", "ㄎㄜˇ ㄋㄥˊ ㄒㄩ ㄧㄠˋ"),
        ZhEntry("喜歡習慣", "ㄒㄧˇ ㄏㄨㄢ ㄒㄧˊ ㄍㄨㄢˋ"),
        ZhEntry("重要方便", "ㄓㄨㄥˋ ㄧㄠˋ ㄈㄤ ㄅㄧㄢˋ"),
        ZhEntry("清楚簡單", "ㄑㄧㄥ ㄔㄨˇ ㄐㄧㄢˇ ㄉㄢ"),
        ZhEntry("複雜詳細", "ㄈㄨˋ ㄗㄚˊ ㄒㄧㄤˊ ㄒㄧˋ"),
        ZhEntry("完整正確", "ㄨㄢˊ ㄓㄥˇ ㄓㄥˋ ㄑㄩㄝˋ"),
        ZhEntry("錯誤修正", "ㄘㄨㄛˋ ㄨˋ ㄒㄧㄡ ㄓㄥˋ"),
        ZhEntry("優化體驗", "ㄧㄡ ㄏㄨㄚˋ ㄊㄧˇ ㄧㄢˋ"),
        ZhEntry("流暢順手", "ㄌㄧㄡˊ ㄔㄤˋ ㄕㄨㄣˋ ㄕㄡˇ"),
        ZhEntry("輕鬆專注", "ㄑㄧㄥ ㄙㄨㄥ ㄓㄨㄢ ㄓㄨˋ"),
        ZhEntry("工作效率", "ㄍㄨㄥ ㄗㄨㄛˋ ㄒㄧㄠˋ ㄌㄩˋ"),
        ZhEntry("生活天氣", "ㄕㄥ ㄏㄨㄛˊ ㄊㄧㄢ ㄑㄧˋ"),
        ZhEntry("台北高雄", "ㄊㄞˊ ㄅㄟˇ ㄍㄠ ㄒㄩㄥˊ"),
        ZhEntry("台中台南", "ㄊㄞˊ ㄓㄨㄥ ㄊㄞˊ ㄋㄢˊ"),
        ZhEntry("新竹桃園", "ㄒㄧㄣ ㄓㄨˊ ㄊㄠˊ ㄩㄢˊ"),
        ZhEntry("花蓮宜蘭", "ㄏㄨㄚ ㄌㄧㄢˊ ㄧˊ ㄌㄢˊ"),
        ZhEntry("冰美式", "ㄅㄧㄥ ㄇㄟˇ ㄕˋ"),
        ZhEntry("珍珠奶茶", "ㄓㄣ ㄓㄨ ㄋㄞˇ ㄔㄚˊ"),
        ZhEntry("早餐午餐", "ㄗㄠˇ ㄘㄢ ㄨˇ ㄘㄢ"),
        ZhEntry("晚餐宵夜", "ㄨㄢˇ ㄘㄢ ㄒㄧㄠ ㄧㄝˋ"),
        ZhEntry("電影音樂", "ㄉㄧㄢˋ ㄧㄥˇ ㄧㄣ ㄩㄝˋ"),
        ZhEntry("運動旅遊", "ㄩㄣˋ ㄉㄨㄥˋ ㄌㄩˇ ㄧㄡˊ"),
        ZhEntry("拍照聊天", "ㄆㄞ ㄓㄠˋ ㄌㄧㄠˊ ㄊㄧㄢ"),
        ZhEntry("訊息通知", "ㄒㄩㄣˋ ㄒㄧˊ ㄊㄨㄥ ㄓ"),
        ZhEntry("電話網路", "ㄉㄧㄢˋ ㄏㄨㄚˋ ㄨㄤˇ ㄌㄨˋ"),
        ZhEntry("密碼帳號", "ㄇㄧˋ ㄇㄚˇ ㄓㄤˋ ㄏㄠˋ"),
        ZhEntry("銀行卡片", "ㄧㄣˊ ㄏㄤˊ ㄎㄚˇ ㄆㄧㄢˋ"),
        ZhEntry("購物外送", "ㄍㄡˋ ㄨˋ ㄨㄞˋ ㄙㄨㄥˋ"),
        ZhEntry("捷運高鐵", "ㄐㄧㄝˊ ㄩㄣˋ ㄍㄠ ㄊㄧㄝˇ"),
        ZhEntry("公車開車", "ㄍㄨㄥ ㄔㄜ ㄎㄞ ㄔㄜ"),
        ZhEntry("走路散步", "ㄗㄡˇ ㄌㄨˋ ㄙㄢˋ ㄅㄨˋ"),
        ZhEntry("起床睡覺", "ㄑㄧˇ ㄔㄨㄤˊ ㄕㄨㄟˋ ㄐㄧㄠˋ"),
        ZhEntry("上班下班", "ㄕㄤˋ ㄅㄢ ㄒㄧㄚˋ ㄅㄢ"),
        ZhEntry("週末放假", "ㄓㄡ ㄇㄛˋ ㄈㄤˋ ㄐㄧㄚˋ"),
        ZhEntry("昨天明天", "ㄗㄨㄛˊ ㄊㄧㄢ ㄇㄧㄥˊ ㄊㄧㄢ"),
        ZhEntry("今天現在", "ㄐㄧㄣ ㄊㄧㄢ ㄒㄧㄢˋ ㄗㄞˋ"),
        ZhEntry("剛剛馬上", "ㄍㄤ ㄍㄤ ㄇㄚˇ ㄕㄤˋ"),
        ZhEntry("稍微等我", "ㄕㄠ ㄨㄟˊ ㄉㄥˇ ㄨㄛˇ"),
        ZhEntry("不要忘記", "ㄅㄨˊ ㄧㄠˋ ㄨㄤˋ ㄐㄧˋ"),
        ZhEntry("記得提醒", "ㄐㄧˋ ㄉㄜ˙ ㄊㄧˊ ㄒㄧㄥˇ"),
        ZhEntry("辛苦了", "ㄒㄧㄣ ㄎㄨˇ ㄌㄜ˙"),
        ZhEntry("沒關係", "ㄇㄟˊ ㄍㄨㄢ ㄒㄧ"),
        ZhEntry("太棒了", "ㄊㄞˋ ㄅㄤˋ ㄌㄜ˙"),
        ZhEntry("好主意", "ㄏㄠˇ ㄓㄨˇ ㄧˋ"),
        ZhEntry("慢慢來", "ㄇㄢˋ ㄇㄢˋ ㄌㄞˊ"),
        ZhEntry("看一下", "ㄎㄢˋ ㄧˊ ㄒㄧㄚˋ"),
        ZhEntry("試試看", "ㄕˋ ㄕˋ ㄎㄢˋ"),
        ZhEntry("差不多", "ㄔㄚ ㄅㄨˋ ㄉㄨㄛ"),
        ZhEntry("不一定", "ㄅㄨˋ ㄧˊ ㄉㄧㄥˋ"),
        ZhEntry("有時候", "ㄧㄡˇ ㄕˊ ㄏㄡˋ"),
        ZhEntry("基本上", "ㄐㄧ ㄅㄣˇ ㄕㄤˋ"),
        ZhEntry("特別明顯", "ㄊㄜˋ ㄅㄧㄝˊ ㄇㄧㄥˊ ㄒㄧㄢˇ"),
        ZhEntry("比較舒服", "ㄅㄧˇ ㄐㄧㄠˋ ㄕㄨ ㄈㄨˊ"),
        ZhEntry("完全正常", "ㄨㄢˊ ㄑㄩㄢˊ ㄓㄥˋ ㄔㄤˊ"),
        ZhEntry("突然出現", "ㄊㄨˊ ㄖㄢˊ ㄔㄨ ㄒㄧㄢˋ"),
        ZhEntry("直接進入", "ㄓˊ ㄐㄧㄝ ㄐㄧㄣˋ ㄖㄨˋ"),
        ZhEntry("重新整理", "ㄔㄨㄥˊ ㄒㄧㄣ ㄓㄥˇ ㄌㄧˇ"),
        ZhEntry("保存設定", "ㄅㄠˇ ㄘㄨㄣˊ ㄕㄜˋ ㄉㄧㄥˋ"),
        ZhEntry("檔案傳輸", "ㄉㄤˇ ㄢˋ ㄔㄨㄢˊ ㄕㄨ"),
        ZhEntry("軟體開發", "ㄖㄨㄢˇ ㄊㄧˇ ㄎㄞ ㄈㄚ"),
        ZhEntry("硬體效能", "ㄧㄥˋ ㄊㄧˇ ㄒㄧㄠˋ ㄋㄥˊ"),
        ZhEntry("記憶體", "ㄐㄧˋ ㄧˋ ㄊㄧˇ"),
        ZhEntry("處理器", "ㄔㄨˇ ㄌㄧˇ ㄑㄧˋ"),
        ZhEntry("電池續航", "ㄉㄧㄢˋ ㄔˊ ㄒㄩˋ ㄏㄤˊ"),
        ZhEntry("充電速度", "ㄔㄨㄥ ㄉㄧㄢˋ ㄙㄨˋ ㄉㄨˋ"),
        ZhEntry("聲音震動", "ㄕㄥ ㄧㄣ ㄓㄣˋ ㄉㄨㄥˋ"),
        ZhEntry("亮度對比", "ㄌㄧㄤˋ ㄉㄨˋ ㄉㄨㄟˋ ㄅㄧˇ"),
        ZhEntry("畫面流暢", "ㄏㄨㄚˋ ㄇㄧㄢˋ ㄌㄧㄡˊ ㄔㄤˋ"),
        ZhEntry("比例間距", "ㄅㄧˇ ㄌㄧˋ ㄐㄧㄢ ㄐㄩˋ"),
        ZhEntry("圓角外觀", "ㄩㄢˊ ㄐㄧㄠˇ ㄨㄞˋ ㄍㄨㄢ"),
        ZhEntry("預測選字", "ㄩˋ ㄘㄜˋ ㄒㄩㄢˇ ㄗˋ"),
        ZhEntry("斷詞權重", "ㄉㄨㄢˋ ㄘˊ ㄑㄩㄢˊ ㄓㄨㄥˋ"),
        ZhEntry("熱門關鍵", "ㄖㄜˋ ㄇㄣˊ ㄍㄨㄢ ㄐㄧㄢˋ"),
        ZhEntry("最新消息", "ㄗㄨㄟˋ ㄒㄧㄣ ㄒㄧㄠ ㄒㄧˊ"),
        ZhEntry("隨時聯絡", "ㄙㄨㄟˊ ㄕˊ ㄌㄧㄢˊ ㄌㄨㄛˋ"),
        ZhEntry("期待見面", "ㄑㄧˊ ㄉㄞˋ ㄐㄧㄢˋ ㄇㄧㄢˋ"),
        ZhEntry("感謝幫忙", "ㄍㄢˇ ㄒㄧㄝˋ ㄅㄤ ㄇㄤˊ"),
        ZhEntry("麻煩你了", "ㄇㄚˊ ㄈㄢˊ ㄋㄧˇ ㄌㄜ˙"),
        ZhEntry("請多指教", "ㄑㄧㄥˇ ㄉㄨㄛ ㄓˇ ㄐㄧㄠˋ"),
        ZhEntry("早安午安", "ㄗㄠˇ ㄢ ㄨˇ ㄢ"),
        ZhEntry("晚安好夢", "ㄨㄢˇ ㄢ ㄏㄠˇ ㄇㄥˋ"),
        ZhEntry("泡泡茶", "ㄆㄠˋ ㄆㄠˋ ㄔㄚˊ"),
        ZhEntry("牛肉麵", "ㄋㄧㄡˊ ㄖㄡˋ ㄇㄧㄢˋ"),
        ZhEntry("魯肉飯", "ㄌㄨˇ ㄖㄡˋ ㄈㄢˋ"),
        ZhEntry("臭豆腐", "ㄔㄡˋ ㄉㄡˋ ㄈㄨˇ"),
        ZhEntry("小籠包", "ㄒㄧㄠˇ ㄌㄨㄥˊ ㄅㄠ"),
        ZhEntry("鳳梨酥", "ㄈㄥˋ ㄌㄧˊ ㄙㄨ"),
        ZhEntry("芒果冰", "ㄇㄤˊ ㄍㄨㄛˇ ㄅㄧㄥ"),
        ZhEntry("波霸鮮奶", "ㄅㄛ ㄅㄚˋ ㄒㄧㄢ ㄋㄞˇ"),
        ZhEntry("二樓餐廳", "ㄦˋ ㄌㄡˊ ㄘㄢ ㄊㄧㄥ"),
        ZhEntry("兒童樂園", "ㄦˊ ㄊㄨㄥˊ ㄌㄜˋ ㄩㄢˊ"),
    )

    /** Curated English typing test vocabulary (164 words) covering all 26 letters >= 5x and cross-row transitions. */
    val EN_ENTRIES: List<String> = listOf(
        "keyboard", "wander", "mobile", "touch", "screen", "people", "world", "quick", "brown", "jumps",
        "typing", "layout", "height", "offset", "margin", "center", "bottom", "corner", "finger", "thumb",
        "system", "device", "memory", "buffer", "stream", "signal", "sensor", "matrix", "vector", "grid",
        "button", "switch", "toggle", "slider", "panel", "dialog", "window", "shadow", "border", "radius",
        "letter", "symbol", "number", "period", "comma", "space", "delete", "return", "shift", "enter",
        "search", "filter", "record", "replay", "export", "import", "backup", "cipher", "secure", "shield",
        "public", "private", "offline", "local", "native", "engine", "module", "kernel", "thread", "worker",
        "always", "better", "change", "during", "enough", "family", "ground", "happen", "inside", "jungle",
        "kernel", "launch", "market", "nation", "orange", "planet", "quartz", "rhythm", "simple", "travel",
        "update", "verify", "winter", "yellow", "zephyr", "zebra", "zombie", "zigzag", "puzzle", "wizard",
        "oxygen", "galaxy", "complex", "context", "example", "explain", "explore", "express", "extreme", "boxer",
        "jacket", "joyful", "jigsaw", "adjust", "object", "inject", "reject", "project", "subject", "journey",
        "velvet", "visual", "volume", "verify", "value", "version", "virtual", "vertical", "vivid", "voice",
        "quality", "quarter", "question", "quiet", "request", "require", "square", "unique", "equal", "liquid",
        "coffee", "pocket", "market", "ticket", "rocket", "socket", "bucket", "jacket", "packet", "target",
        "measure", "balance", "capture", "compare", "compute", "confirm", "connect", "control", "correct", "create",
        "freedom", "forward", "natural", "optimal",
    )

    class PromptGenerator(
        var mode: LabMode = LabMode.ZHUYIN,
        private val random: Random = Random.Default,
    ) {
        private var nextId = 1
        private var mixedCounter = 0
        private val recentKeys = ArrayDeque<String>(16)

        fun nextPrompt(keySampleCounts: Map<Int, Int> = emptyMap()): LabPrompt {
            val pickZh = when (mode) {
                LabMode.ZHUYIN -> true
                LabMode.ENGLISH -> false
                LabMode.MIXED -> {
                    val slot = mixedCounter % 5
                    mixedCounter++
                    slot < 3
                }
                LabMode.COVERAGE -> {
                    val zhAvg = averageCoverage(BOPOMOFO_TO_DAQIAN.values, keySampleCounts)
                    val enAvg = averageCoverage(('a'..'z').map { it.code }, keySampleCounts)
                    zhAvg <= enAvg
                }
            }
            return if (pickZh) pickZhPrompt(keySampleCounts) else pickEnPrompt(keySampleCounts)
        }

        private fun averageCoverage(codes: Collection<Int>, counts: Map<Int, Int>): Double {
            if (codes.isEmpty()) return 0.0
            var sum = 0.0
            for (c in codes) sum += (counts[c] ?: 0).coerceAtMost(20)
            return sum / codes.size
        }

        private fun pickZhPrompt(counts: Map<Int, Int>): LabPrompt {
            val candidates = ZH_ENTRIES.filter { "ZH:${it.word}" !in recentKeys }
            val pool = if (candidates.isNotEmpty()) candidates else ZH_ENTRIES
            val chosen = if (mode == LabMode.COVERAGE || counts.isNotEmpty()) {
                selectByCoverage(pool, counts) { bopomofoToDaqianCodes(it.bopomofo) }
            } else {
                pool[random.nextInt(pool.size)]
            }
            remember("ZH:${chosen.word}")
            return LabPrompt(
                id = nextId++,
                lang = PromptLang.ZH,
                text = chosen.word,
                bopomofoHint = chosen.bopomofo,
                expectedCodes = bopomofoToDaqianCodes(chosen.bopomofo),
            )
        }

        private fun pickEnPrompt(counts: Map<Int, Int>): LabPrompt {
            val candidates = EN_ENTRIES.filter { "EN:$it" !in recentKeys }
            val pool = if (candidates.isNotEmpty()) candidates else EN_ENTRIES
            val chosen = if (mode == LabMode.COVERAGE || counts.isNotEmpty()) {
                selectByCoverage(pool, counts) { englishToCodes(it) }
            } else {
                pool[random.nextInt(pool.size)]
            }
            remember("EN:$chosen")
            return LabPrompt(
                id = nextId++,
                lang = PromptLang.EN,
                text = chosen,
                bopomofoHint = "",
                expectedCodes = englishToCodes(chosen),
            )
        }

        private fun <T> selectByCoverage(
            pool: List<T>,
            counts: Map<Int, Int>,
            codesOf: (T) -> List<Int>,
        ): T {
            // Sample up to 16 random candidates and pick highest inverse-coverage score
            val sampleSize = minOf(16, pool.size)
            var best = pool[random.nextInt(pool.size)]
            var bestScore = Double.NEGATIVE_INFINITY
            for (i in 0 until sampleSize) {
                val cand = pool[random.nextInt(pool.size)]
                val codes = codesOf(cand)
                var score = 0.0
                for (code in codes) {
                    if (code == ' '.code) continue
                    val n = counts[code] ?: 0
                    score += 1.0 / (n + 1.0)
                }
                if (codes.isNotEmpty()) score /= codes.size
                // Small jitter prevents deterministic lock-in
                score += random.nextDouble() * 0.08
                if (score > bestScore) {
                    bestScore = score
                    best = cand
                }
            }
            return best
        }

        private fun remember(key: String) {
            if (recentKeys.size >= 12) recentKeys.removeFirst()
            recentKeys.addLast(key)
        }
    }
}

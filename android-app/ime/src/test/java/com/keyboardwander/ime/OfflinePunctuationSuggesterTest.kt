package com.keyboardwander.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OfflinePunctuationSuggesterTest {

    @Test
    fun suggest_returnsQuestionOrPeriodForEligibleTaiwanClauses() {
        val q1 = OfflinePunctuationSuggester.suggest("你明天下午有空嗎")
        assertEquals("？", q1?.appendPunct)

        val q2 = OfflinePunctuationSuggester.suggest("請問這個功能怎麼使用")
        assertEquals("？", q2?.appendPunct)

        val p1 = OfflinePunctuationSuggester.suggest("我們今天已經完成系統版本更新")
        assertEquals("。", p1?.appendPunct)
    }

    @Test
    fun suggest_skipsSensitiveShortPunctuatedUrlsAndCode() {
        // Armor / password / URL field strictly disabled
        assertNull(OfflinePunctuationSuggester.suggest("你明天下午有空嗎", armorActive = true))
        assertNull(OfflinePunctuationSuggester.suggest("你明天下午有空嗎", isPasswordField = true))
        assertNull(OfflinePunctuationSuggester.suggest("你明天下午有空嗎", isUrlOrEmailField = true))
        // Short chat (< 6 CJK chars)
        assertNull(OfflinePunctuationSuggester.suggest("好的知道了"))
        // Already punctuated
        assertNull(OfflinePunctuationSuggester.suggest("你明天下午有空嗎？"))
        assertNull(OfflinePunctuationSuggester.suggest("今天完成了版本更新。"))
        // URL / email / code-like
        assertNull(OfflinePunctuationSuggester.suggest("請開啟 https://example.com 查看文件"))
        assertNull(OfflinePunctuationSuggester.suggest("聯絡我 test@example.com 確認"))
        assertNull(OfflinePunctuationSuggester.suggest("請檢查 func_name() 是否正確"))
    }
}

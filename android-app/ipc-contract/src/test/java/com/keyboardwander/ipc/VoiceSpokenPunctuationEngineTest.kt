package com.keyboardwander.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VoiceSpokenPunctuationEngineTest {

    @Test
    fun engine_hasZeroAndroidImportsAndZeroRegexes() {
        val candidates = listOf(
            File("src/main/java/com/keyboardwander/ipc/VoiceSpokenPunctuationEngine.kt"),
            File("ipc-contract/src/main/java/com/keyboardwander/ipc/VoiceSpokenPunctuationEngine.kt"),
            File("android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/VoiceSpokenPunctuationEngine.kt"),
        )
        val file = candidates.firstOrNull { it.isFile }
        assertTrue("VoiceSpokenPunctuationEngine.kt not found", file != null)
        val src = file!!.readText()
        assertFalse(src.contains("import android."))
        assertFalse("Must stay pure index-based matching with zero regexes", src.contains("Regex("))
    }

    @Test
    fun disabledEngine_returnsOriginalTextUnchanged() {
        val input = "你好逗號世界句號換行"
        assertEquals(
            input,
            VoiceSpokenPunctuationEngine.apply(
                text = input,
                enabled = false,
                builtinMask = KeyboardWanderPrefs.VOICE_PUNCT_MASK_ALL,
            ),
        )
    }

    @Test
    fun builtinSymbols_convertBothTradAndSimp() {
        val trad = "你好逗號今天天氣如何問號太棒了驚嘆號換行重點冒號蘋果頓號香蕉分號謝謝句號"
        assertEquals(
            "你好，今天天氣如何？太棒了！\n重點：蘋果、香蕉；謝謝。",
            VoiceSpokenPunctuationEngine.apply(
                text = trad,
                enabled = true,
                builtinMask = KeyboardWanderPrefs.VOICE_PUNCT_MASK_ALL,
            ),
        )

        val simp = "你好逗号明天见句号下一行重点冒号苹果顿号香蕉分号"
        assertEquals(
            "你好，明天见。\n重点：苹果、香蕉；",
            VoiceSpokenPunctuationEngine.apply(
                text = simp,
                enabled = true,
                builtinMask = KeyboardWanderPrefs.VOICE_PUNCT_MASK_ALL,
            ),
        )
    }

    @Test
    fun perSymbolMask_disablesIndividualSymbols() {
        val maskWithoutQuestion = KeyboardWanderPrefs.VOICE_PUNCT_MASK_ALL xor KeyboardWanderPrefs.VOICE_PUNCT_QUESTION
        assertEquals(
            "這是問號，對嗎。",
            VoiceSpokenPunctuationEngine.apply(
                text = "這是問號逗號對嗎句號",
                enabled = true,
                builtinMask = maskWithoutQuestion,
            ),
        )
    }

    @Test
    fun naturalPhrases_areProtectedFromBuiltinConversion() {
        assertEquals(
            "這件事終於畫下句號",
            VoiceSpokenPunctuationEngine.apply(
                text = "這件事終於畫下句號",
                enabled = true,
                builtinMask = KeyboardWanderPrefs.VOICE_PUNCT_MASK_ALL,
            ),
        )
        assertEquals(
            "他滿臉問號。",
            VoiceSpokenPunctuationEngine.apply(
                text = "他滿臉問號句號",
                enabled = true,
                builtinMask = KeyboardWanderPrefs.VOICE_PUNCT_MASK_ALL,
            ),
        )
    }

    @Test
    fun duplicatePunctuation_isDeduplicatedIncludingPrecedingChar() {
        assertEquals(
            "明天見，",
            VoiceSpokenPunctuationEngine.apply(
                text = "明天見，逗號",
                enabled = true,
                builtinMask = KeyboardWanderPrefs.VOICE_PUNCT_MASK_ALL,
            ),
        )
        assertEquals(
            "好",
            "好" + VoiceSpokenPunctuationEngine.apply(
                text = "句號",
                enabled = true,
                builtinMask = KeyboardWanderPrefs.VOICE_PUNCT_MASK_ALL,
                precedingChar = '。',
            ),
        )
    }

    @Test
    fun allowNewlineFalse_suppressesNewlineInSingleLineField() {
        assertEquals(
            "第一行第二行",
            VoiceSpokenPunctuationEngine.apply(
                text = "第一行換行第二行",
                enabled = true,
                builtinMask = KeyboardWanderPrefs.VOICE_PUNCT_MASK_ALL,
                allowNewline = false,
            ),
        )
    }

    @Test
    fun customRules_longestMatchWins_asciiWordBoundaries_andOverridesBuiltin() {
        val rules = listOf(
            VoiceSpokenPunctuationEngine.CustomRule("括號", "()"),
            VoiceSpokenPunctuationEngine.CustomRule("左括號", "（"),
            VoiceSpokenPunctuationEngine.CustomRule("右括號", "）"),
            VoiceSpokenPunctuationEngine.CustomRule("at", "@"),
            VoiceSpokenPunctuationEngine.CustomRule("逗號", ";"),
            VoiceSpokenPunctuationEngine.CustomRule("分行符號", "\n"),
        )
        assertEquals(
            "cat （測試） @ home;\n完成",
            VoiceSpokenPunctuationEngine.apply(
                text = "cat 左括號測試右括號 at home逗號分行符號完成",
                enabled = true,
                builtinMask = KeyboardWanderPrefs.VOICE_PUNCT_MASK_ALL,
                customRules = rules,
            ),
        )
    }

    @Test
    fun unambiguousHomophones_convertWhileCommonPhrasesStayIntact() {
        assertEquals(
            "你好，明天見。注意：蘋果、香蕉",
            VoiceSpokenPunctuationEngine.apply(
                text = "你好豆號明天見據號注意帽號蘋果頓號香蕉",
                enabled = true,
                builtinMask = KeyboardWanderPrefs.VOICE_PUNCT_MASK_ALL,
            ),
        )
        assertEquals(
            "你好，明天见。注意：苹果、香蕉",
            VoiceSpokenPunctuationEngine.apply(
                text = "你好斗号明天见巨号注意貌号苹果盾号香蕉",
                enabled = true,
                builtinMask = KeyboardWanderPrefs.VOICE_PUNCT_MASK_ALL,
            ),
        )
        // High-frequency everyday words MUST NOT be misclassified as punctuation
        val everyday = "我都好，向你問好，東西已經分好了。"
        assertEquals(
            everyday,
            VoiceSpokenPunctuationEngine.apply(
                text = everyday,
                enabled = true,
                builtinMask = KeyboardWanderPrefs.VOICE_PUNCT_MASK_ALL,
            ),
        )
    }

    @Test
    fun unescapeAndDisplayHelpers_handleNewlinesAndTabs() {
        val unescaped = VoiceSpokenPunctuationEngine.unescapeUserOutput("第一行\\n\\t第二行\\\\結尾")
        assertEquals("第一行\n\t第二行\\結尾", unescaped)
        assertEquals("第一行↵⇥第二行\\結尾", VoiceSpokenPunctuationEngine.formatOutputForDisplay(unescaped))
    }

    @Test
    fun localizedLabels_switchUnderEnglishAndResetCleanly() {
        try {
            AppI18n.installForTest(
                slug = "en",
                entries = mapOf(
                    "voice.punct.${KeyboardWanderPrefs.VOICE_PUNCT_COMMA}" to "Comma ,",
                    "voice.punct.${KeyboardWanderPrefs.VOICE_PUNCT_NEWLINE}" to "Newline ↵",
                    "vault.lang.all" to "All languages",
                    "vault.lang.zh_tw" to "Traditional Chinese",
                ),
            )
            val commaSpec = VoiceSpokenPunctuationEngine.BUILTIN_SPECS.first {
                it.bit == KeyboardWanderPrefs.VOICE_PUNCT_COMMA
            }
            val newlineSpec = VoiceSpokenPunctuationEngine.BUILTIN_SPECS.first {
                it.bit == KeyboardWanderPrefs.VOICE_PUNCT_NEWLINE
            }
            assertEquals("Comma ,", commaSpec.localizedLabel())
            assertEquals("Newline ↵", newlineSpec.localizedLabel())
            assertEquals("All languages", EncryptedUserDb.localizedGroupLabel(EncryptedUserDb.GROUP_ALL))
            assertEquals("Traditional Chinese", EncryptedUserDb.localizedGroupLabel(EncryptedUserDb.GROUP_ZH_TW))
        } finally {
            AppI18n.resetForTest()
        }
        assertEquals("所有語言", EncryptedUserDb.localizedGroupLabel(EncryptedUserDb.GROUP_ALL))
    }
}

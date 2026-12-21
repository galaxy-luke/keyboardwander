package com.keyboardwander.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceTranscriptGuardTest {

    @Test
    fun sanitizeWhisperText_stripsBracketedTagsAndSpecialTokens_preservesRealSpeech() {
        assertEquals("現在可以", VoiceTranscriptGuard.sanitizeWhisperText("現在可以(字幕)"))
        assertEquals("你好", VoiceTranscriptGuard.sanitizeWhisperText("（字幕）你好[音樂]"))
        assertEquals("測試一下", VoiceTranscriptGuard.sanitizeWhisperText("【字幕】測試一下(笑聲)"))
        assertEquals("開始講話", VoiceTranscriptGuard.sanitizeWhisperText("<|nospeech|>[BLANK_AUDIO] 開始講話 ♪"))
        assertEquals("為什麼會有字幕啊", VoiceTranscriptGuard.sanitizeWhisperText("為什麼會有字幕啊"))
    }

    @Test
    fun sanitizeWhisperText_rejectsTemplatesAndStandaloneLoops_allowsNaturalRepeats() {
        assertEquals("", VoiceTranscriptGuard.sanitizeWhisperText("字幕由某某提供"))
        assertEquals("", VoiceTranscriptGuard.sanitizeWhisperText("謝謝觀看"))
        assertEquals("", VoiceTranscriptGuard.sanitizeWhisperText("請訂閱頻道"))
        assertEquals("", VoiceTranscriptGuard.sanitizeWhisperText("Thank you for watching"))
        assertEquals("", VoiceTranscriptGuard.sanitizeWhisperText("ご視聴ありがとうございました"))
        assertEquals("", VoiceTranscriptGuard.sanitizeWhisperText("チャンネル登録よろしくお願いします"))
        assertEquals("", VoiceTranscriptGuard.sanitizeWhisperText("시청해 주셔서 감사합니다"))
        assertEquals("", VoiceTranscriptGuard.sanitizeWhisperText("MBC"))
        assertEquals("昨天看到 MBC 新聞報導說颱風要來了", VoiceTranscriptGuard.sanitizeWhisperText("昨天看到 MBC 新聞報導說颱風要來了"))
        assertEquals("大家記得要開啟這個功能喔，不要只是純屬虛構而已", VoiceTranscriptGuard.sanitizeWhisperText("大家記得要開啟這個功能喔，不要只是純屬虛構而已"))

        assertEquals("", VoiceTranscriptGuard.sanitizeWhisperText("犯犯犯犯"))
        assertEquals("", VoiceTranscriptGuard.sanitizeWhisperText("中太中太中太"))
        assertEquals("", VoiceTranscriptGuard.sanitizeWhisperText("重態太太重態太太"))

        assertEquals("謝謝", VoiceTranscriptGuard.sanitizeWhisperText("謝謝"))
        assertEquals("哈哈", VoiceTranscriptGuard.sanitizeWhisperText("哈哈"))
        assertEquals("喂喂喂", VoiceTranscriptGuard.sanitizeWhisperText("喂喂喂"))
        assertEquals("10000", VoiceTranscriptGuard.sanitizeWhisperText("10000"))
    }

    @Test
    fun shouldSkipWhisperRefinement_skipsShortWordsAndShortSpeech() {
        assertTrue(VoiceTranscriptGuard.shouldSkipWhisperRefinement("状态", 550L))
        assertTrue(VoiceTranscriptGuard.shouldSkipWhisperRefinement("现在状态", 1_300L))
        assertTrue(VoiceTranscriptGuard.shouldSkipWhisperRefinement("test", 1_400L))
        assertTrue(VoiceTranscriptGuard.shouldSkipWhisperRefinement("为什么会有字幕啊", 1_199L))

        assertFalse(VoiceTranscriptGuard.shouldSkipWhisperRefinement("为什么会有字幕啊", 1_800L))
        assertFalse(VoiceTranscriptGuard.shouldSkipWhisperRefinement("今天几点了", 1_300L))
    }

    @Test
    fun reconcileHybridPreOpenCc_blocksHallucinationsAndAllowsCrossScriptRefinement() {
        assertEquals("状态", VoiceTranscriptGuard.reconcileHybridPreOpenCc("状态", "中太中太"))
        assertEquals("现在状态很好", VoiceTranscriptGuard.reconcileHybridPreOpenCc("现在状态很好", "犯犯犯犯狀態"))
        assertEquals("为什么会有字幕啊", VoiceTranscriptGuard.reconcileHybridPreOpenCc("为什么会有字幕啊", "Thank you very much"))
        assertEquals("现在状态是什么", VoiceTranscriptGuard.reconcileHybridPreOpenCc("现在状态是什么", "こんにちは狀態"))
        assertEquals("现在状态是什么", VoiceTranscriptGuard.reconcileHybridPreOpenCc("现在状态是什么", "안녕하세요狀態"))

        assertEquals("今天天氣", VoiceTranscriptGuard.reconcileHybridPreOpenCc("今天天气真不错", "今天天氣"))
        assertEquals(
            "今天天气不错",
            VoiceTranscriptGuard.reconcileHybridPreOpenCc("今天天气不错", "今天天氣不錯明天還會下雨很多很多很多字"),
        )

        assertEquals("語音識別測試。", VoiceTranscriptGuard.reconcileHybridPreOpenCc("语音识别测试", "語音識別測試。"))
    }

    @Test
    fun reconcileSameScriptHybrid_acceptsHomophonesAndDigits_rejectsUnrelatedHallucinations() {
        assertEquals(
            "為什麼會有字幕啊？",
            VoiceTranscriptGuard.reconcileSameScriptHybrid("為什麼會有字幕啊", "為什麼會有字幕啊？"),
        )
        assertEquals(
            "我要去麥當勞吃漢堡。",
            VoiceTranscriptGuard.reconcileSameScriptHybrid("我要去賣當老吃漢堡", "我要去麥當勞吃漢堡。"),
        )
        assertEquals(
            "今天是2026年5月3號",
            VoiceTranscriptGuard.reconcileSameScriptHybrid("今天是二零二六年五月三號", "今天是2026年5月3號"),
        )
        assertEquals(
            "現在狀態是什麼啊",
            VoiceTranscriptGuard.reconcileSameScriptHybrid("現在狀態是什麼啊", "大家可以關注頻道"),
        )
        assertEquals(
            "現在狀態呢",
            VoiceTranscriptGuard.reconcileSameScriptHybrid("現在狀態呢", "重態太太了"),
        )
    }

    @Test
    fun findActiveSpeechRange_trimsLeadingAndTrailingSilenceWithPads() {
        val sampleRate = 16_000
        val silent = FloatArray(sampleRate * 2)
        assertNull(VoiceAudioMeter.findActiveSpeechRange(silent, silent.size, sampleRate, ambientRms = 0.008f))

        val ambient = FloatArray(sampleRate) { if (it % 2 == 0) 0.004f else -0.004f }
        assertNull(VoiceAudioMeter.findActiveSpeechRange(ambient, ambient.size, sampleRate, ambientRms = 0.008f))

        // 1.5s silence + 0.6s speech + 0.5s silence = 2.6s total
        val leadingSamples = (sampleRate * 1.5f).toInt()
        val speechSamples = (sampleRate * 0.6f).toInt()
        val trailingSamples = (sampleRate * 0.5f).toInt()
        val total = leadingSamples + speechSamples + trailingSamples
        val pcm = FloatArray(total)
        for (i in leadingSamples until (leadingSamples + speechSamples)) {
            pcm[i] = if (i % 2 == 0) 0.10f else -0.10f
        }

        val range = VoiceAudioMeter.findActiveSpeechRange(
            samples = pcm,
            length = pcm.size,
            sampleRate = sampleRate,
            ambientRms = 0.008f,
            headPadMs = 160,
            tailPadMs = 220,
        )
        assertNotNull(range)
        range!!
        assertTrue("Expected activeSpeechMs near 600ms, got ${range.activeSpeechMs}", range.activeSpeechMs in 580L..640L)
        assertTrue("Expected start near 1.34s (21440), got ${range.startSample}", range.startSample in 21_100..21_600)
        assertTrue("Expected end near 2.32s (37120), got ${range.endSampleExclusive}", range.endSampleExclusive in 37_000..37_500)
    }

    @Test
    fun sanitizeCtcText_removesCjkSpacesPreservesEnglishSpacesAndRejectsPunctuationOnly() {
        assertEquals("今天天氣真好", VoiceTranscriptGuard.sanitizeCtcText("今 天 天 氣 真 好"))
        assertEquals("打開 Google Maps", VoiceTranscriptGuard.sanitizeCtcText("打 開  Google  Maps "))
        assertEquals("你好，世界！", VoiceTranscriptGuard.sanitizeCtcText("你 好 ， 世 界 ！"))
        assertEquals("你好，世界！", VoiceTranscriptGuard.sanitizeCtcText("你\u3000好\t，\n世\u00A0界\uFEFF！"))
        assertEquals("𠮷", VoiceTranscriptGuard.sanitizeCtcText("𠮷"))
        assertEquals("𠮷野家", VoiceTranscriptGuard.sanitizeCtcText("𠮷 野 家"))
        assertEquals("Hello World", VoiceTranscriptGuard.sanitizeCtcText("  Hello   World  "))
        assertEquals("好", VoiceTranscriptGuard.sanitizeCtcText("好"))
        assertEquals("有推動作用", VoiceTranscriptGuard.sanitizeCtcText("有 推 動 作 用 <sil> <sil>"))
        assertEquals("打開 Google Maps", VoiceTranscriptGuard.sanitizeCtcText("<sil> 打 開 <blk> Google Maps </s>"))
        assertEquals("會是⺡化氫", VoiceTranscriptGuard.sanitizeCtcText("會 是 ⺡ 化 氫"))
        assertEquals("", VoiceTranscriptGuard.sanitizeCtcText("<sil> <blk> </s>"))
        assertEquals("", VoiceTranscriptGuard.sanitizeCtcText("  ， 。 ！ "))
        assertEquals("", VoiceTranscriptGuard.sanitizeCtcText(""))
    }

    @Test
    fun resolveTwoPassFinal_neverLetsStage1VetoCtcAndOnlyFallsBackWhenWhisperFilteredEmpty() {
        // Stage-2 FireRedASR2-CTC & Zipformer-CTC unconditionally override Stage-1 14M errors (ZERO interference!)
        assertEquals(
            "MyASUS 裡的電池保養模式 4.05V",
            VoiceTranscriptGuard.resolveTwoPassFinal(
                stage1Draft = "買裡的電池保養模式四月零五噸",
                stage2Text = "MyASUS 裡 的 電 池 保 養 模 式 4.05V",
                stage2EngineMode = KeyboardWanderPrefs.VOICE_FIRERED_CTC,
            ),
        )
        assertEquals(
            "攝氏十六度氟化氫氣體",
            VoiceTranscriptGuard.resolveTwoPassFinal(
                stage1Draft = "設施十六度⺡化氫氣體",
                stage2Text = "攝 氏 十 六 度 氟 化 氫 氣 體",
                stage2EngineMode = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
            ),
        )
        // If CTC Stage-2 detects pure silence/noise, clear Stage-1 noise artifact cleanly
        assertEquals(
            "",
            VoiceTranscriptGuard.resolveTwoPassFinal(
                stage1Draft = "呃",
                stage2Text = "<sil>",
                stage2EngineMode = KeyboardWanderPrefs.VOICE_FIRERED_CTC,
            ),
        )
        // Whisper-small accepts valid refinement even when Stage-1 Mandarin model missed English completely
        assertEquals(
            "MyASUS 電池保養模式。",
            VoiceTranscriptGuard.resolveTwoPassFinal(
                stage1Draft = "買裡電池保養",
                stage2Text = "MyASUS 電池保養模式。",
                stage2EngineMode = KeyboardWanderPrefs.VOICE_WHISPER_SMALL,
            ),
        )
        // Whisper-small hallucination filtered to empty -> falls back to Stage-1 draft instead of losing speech
        assertEquals(
            "今天天氣很好",
            VoiceTranscriptGuard.resolveTwoPassFinal(
                stage1Draft = "今天天氣很好",
                stage2Text = "謝謝觀看",
                stage2EngineMode = KeyboardWanderPrefs.VOICE_WHISPER_SMALL,
            ),
        )
    }

    @Test
    fun voiceErrorClassifier_classifiesOomOrtShapeAndStripsPathsAndNonAscii() {
        val oomFireRed = VoiceErrorClassifier.classify(
            RuntimeException("OfflineRecognizer_decode: Failed to allocate memory for /data/user/0/pkg/model.int8.onnx 測試"),
            KeyboardWanderPrefs.VOICE_FIRERED_CTC,
            stage = "commit",
        )
        assertEquals("OOM", oomFireRed.code)
        assertEquals("旗艦記憶體不足，請切極速", oomFireRed.userMessage)
        assertTrue(oomFireRed.shouldReleaseRecognizer)
        assertFalse(oomFireRed.diagSummary.contains("/data/user"))
        assertFalse(oomFireRed.diagSummary.contains("測試"))
        assertTrue(oomFireRed.diagSummary.contains("<path>"))

        val oomZip = VoiceErrorClassifier.classify(
            OutOfMemoryError("std::bad_alloc"),
            KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
            stage = "load",
        )
        assertEquals("OOM", oomZip.code)
        assertEquals("記憶體不足，請重試 [OOM]", oomZip.userMessage)
        assertTrue(oomZip.shouldReleaseRecognizer)

        val shape = VoiceErrorClassifier.classify(
            RuntimeException("OfflineRecognizer_decode: Invalid Conv output dimension 0"),
            KeyboardWanderPrefs.VOICE_FIRERED_CTC,
            stage = "commit",
        )
        assertEquals("SHAPE", shape.code)
        assertFalse(shape.shouldReleaseRecognizer)

        val ort = VoiceErrorClassifier.classify(
            RuntimeException("OfflineRecognizer_decode: Non-zero status code returned"),
            KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
            stage = "tail",
        )
        assertEquals("ORT", ort.code)
        assertTrue(ort.shouldReleaseRecognizer)

        val cfg = VoiceErrorClassifier.classify(
            IllegalArgumentException("Invalid OfflineRecognizerConfig: failed to create"),
            KeyboardWanderPrefs.VOICE_WHISPER_SMALL,
            stage = "load",
        )
        assertEquals("CFG", cfg.code)
        assertTrue(cfg.shouldReleaseRecognizer)
    }

    @Test
    fun allRegexPatterns_areAndroidIcuCompatible() {
        val fields = VoiceTranscriptGuard::class.java.declaredFields
        var checked = 0
        for (f in fields) {
            if (f.type == Regex::class.java) {
                f.isAccessible = true
                val pattern = (f.get(VoiceTranscriptGuard) as Regex).pattern
                checked++
                assertFalse("Android ICU rejects (?U) flag in ${f.name}: $pattern", pattern.contains("(?U)"))
                assertFalse("Android ICU rejects (?...U) flag in ${f.name}: $pattern", Regex("""\(\?[a-zA-Z]*U""").containsMatchIn(pattern))
                for (i in 0 until pattern.length - 1) {
                    if (pattern[i] == '\\') {
                        val next = pattern[i + 1]
                        assertTrue(
                            "Avoid backslash-escaped non-ASCII char in ${f.name}: \\$next",
                            next.code < 0x80,
                        )
                    }
                }
            }
        }
        assertTrue("Expected Regex fields in VoiceTranscriptGuard", checked >= 4)
    }
}

package com.keyboardwander.ime

import com.keyboardwander.ipc.ExtLanguageCatalog
import com.keyboardwander.multilingual.ExtComposeOutcome
import com.keyboardwander.multilingual.ExtComposer
import com.keyboardwander.multilingual.ExtInputCoordinator
import com.keyboardwander.multilingual.ExtLanguageId
import com.keyboardwander.multilingual.ExtLayoutRequest
import com.keyboardwander.multilingual.LanguageProfile
import com.keyboardwander.multilingual.LanguageRegistry
import com.keyboardwander.multilingual.NumberRowPolicy
import com.keyboardwander.multilingual.SpacePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtModeBridgeTest {

    private class FakeSink : ExtModeBridge.CommitSink {
        val commits = ArrayList<String>()
        val composingHistory = ArrayList<String>()
        var finishComposingCalls = 0
        var lastCandidates: List<String> = emptyList()
        var clearShiftCalls = 0
        var deleteBackwardCalls = 0
        var defaultEnterCalls = 0
        val fuseTrips = ArrayList<Pair<Int, Boolean>>()

        override fun emitCommit(text: String) {
            commits.add(text)
        }

        override fun setComposing(text: String) {
            composingHistory.add(text)
        }

        override fun finishComposing() {
            finishComposingCalls++
        }

        override fun setCandidates(candidates: List<String>) {
            lastCandidates = candidates
        }

        override fun clearShiftIfSingle() {
            clearShiftCalls++
        }

        override fun deleteBackwardCodePoint() {
            deleteBackwardCalls++
        }

        override fun performDefaultEnter() {
            defaultEnterCalls++
        }

        override fun onFuseTripped(langOrdinal: Int, permanentlyDisabled: Boolean) {
            fuseTrips.add(langOrdinal to permanentlyDisabled)
        }
    }

    @Test
    fun catalogAndRegistry_areInExactParity() {
        assertEquals(ExtLanguageCatalog.SUPPORTED_IDS, LanguageRegistry.allIds)
        for (entry in ExtLanguageCatalog.SUPPORTED) {
            val profile = LanguageRegistry.profileOf(entry.id)!!
            assertEquals("dictKind mismatch for ${entry.id}", entry.dictKind, profile.dictKind)
            assertEquals("shortLabel mismatch for ${entry.id}", entry.shortLabel, profile.shortLabel)
            assertEquals("keyBadge mismatch for ${entry.id}", entry.keyBadge, profile.keyBadge)
        }
    }

    @Test
    fun cursorMovedAway_finishesComposingAndClearsCandidates() {
        val sink = FakeSink()
        val bridge = ExtModeBridge(sink)
        assertTrue(bridge.selectLanguage(ExtLanguageId.JA_ROMAJI))
        assertTrue(bridge.onChar('k'.code, false))
        assertTrue(bridge.onChar('a'.code, false))
        assertTrue(bridge.hasActiveComposing)
        assertTrue(sink.lastCandidates.isNotEmpty())

        bridge.onCursorMovedAway()
        assertFalse(bridge.hasActiveComposing)
        assertEquals(1, sink.finishComposingCalls)
        assertTrue(sink.lastCandidates.isEmpty())
        assertTrue(sink.commits.isEmpty())
    }

    @Test
    fun japaneseSpaceAndCandidateSelection_routeStrictlyThroughSink() {
        val sink = FakeSink()
        val bridge = ExtModeBridge(sink)
        bridge.selectLanguage(ExtLanguageId.JA_ROMAJI)
        for (ch in "ra-men") bridge.onChar(ch.code, false)
        assertEquals(listOf("らーめん", "ラーメン", "ra-men"), sink.lastCandidates)

        assertTrue(bridge.onSelectCandidate(1))
        assertEquals(listOf("ラーメン"), sink.commits)
        assertFalse(bridge.hasActiveComposing)

        for (ch in "nihon") bridge.onChar(ch.code, false)
        bridge.onSpace()
        assertEquals(listOf("ラーメン", "にほん"), sink.commits)
    }

    @Test
    fun thaiDirectMode_delegatesBackspaceAndEnterAndForcesNumberRowOff() {
        val sink = FakeSink()
        val bridge = ExtModeBridge(sink)
        bridge.selectLanguage(ExtLanguageId.TH_KEDMANEE)
        assertFalse(bridge.effectiveHasNumberRow(numberRowEnglish = true))
        val rows = bridge.buildKeyRows(ShiftState.OFF, true, false, "↵", "", false)
        assertEquals(5, rows.size)

        bridge.onChar("ก".codePointAt(0), false)
        assertEquals(listOf("ก"), sink.commits)
        bridge.onBackspace()
        assertEquals(1, sink.deleteBackwardCalls)
        bridge.onEnter()
        assertEquals(1, sink.defaultEnterCalls)
    }

    @Test
    fun otherExtLanguages_addNumberRowWhenEnglishNumberRowEnabled() {
        val sink = FakeSink()
        val bridge = ExtModeBridge(sink)
        for (id in listOf(
            ExtLanguageId.JA_ROMAJI,
            ExtLanguageId.KO_2SET,
            ExtLanguageId.VI_TELEX,
            ExtLanguageId.ID_MS,
            ExtLanguageId.TL_PH,
            ExtLanguageId.ES_ES,
            ExtLanguageId.FR_FR,
            ExtLanguageId.DE_DE,
            ExtLanguageId.PT_BR,
            ExtLanguageId.IT_IT,
            ExtLanguageId.RU_RU,
        )) {
            bridge.selectLanguage(id)
            assertTrue(bridge.effectiveHasNumberRow(numberRowEnglish = true))
            val rows = bridge.buildKeyRows(ShiftState.OFF, true, false, "↵", "", true)
            assertEquals("Expected 5 rows with number row for $id", 5, rows.size)
            val toggle = rows.last().first { it.action == KeyAction.MODE_TOGGLE_ZH_EN }
            assertEquals(KeyAction.OPEN_LANG_PICKER, toggle.longPressAction)
            val comma = rows.last().first { it.literal == "," || it.literal == "、" }
            assertEquals(KeyAction.START_VOICE, comma.flickDownAction)
        }
    }

    @Test
    fun forceOffLayouts_produceFiveRowsAndResetShift() {
        val sinkTh = FakeSink()
        val bridgeTh = ExtModeBridge(sinkTh)
        assertTrue(bridgeTh.selectLanguage(ExtLanguageId.TH_KEDMANEE))
        assertFalse(bridgeTh.effectiveHasNumberRow(numberRowEnglish = true))
        val thRows = bridgeTh.buildKeyRows(ShiftState.SINGLE, true, false, "↵", "", false)
        assertEquals(5, thRows.size)
        assertEquals(KeyAction.CHAR, thRows[0][0].action)
        assertTrue(bridgeTh.onChar("ฆ".codePointAt(0), shifted = true))
        assertEquals(listOf("ฆ"), sinkTh.commits)
        assertEquals(1, sinkTh.clearShiftCalls)
        bridgeTh.onBackspace()
        assertEquals(1, sinkTh.deleteBackwardCalls)
        bridgeTh.onEnter()
        assertEquals(1, sinkTh.defaultEnterCalls)

        val seaSamples = listOf(
            ExtLanguageId.MY_MM to "က",
            ExtLanguageId.KM_KH to "ក",
            ExtLanguageId.LO_LA to "ກ",
        )
        for ((id, ch) in seaSamples) {
            val sink = FakeSink()
            val bridge = ExtModeBridge(sink)
            assertTrue(bridge.selectLanguage(id))
            assertFalse("Expected number row FORCE_OFF for $id", bridge.effectiveHasNumberRow(numberRowEnglish = true))
            val rows = bridge.buildKeyRows(ShiftState.SINGLE, true, false, "↵", "", false)
            assertEquals("Expected 5 total rows for $id", 5, rows.size)
            assertEquals(KeyAction.CHAR, rows[0][0].action)
            assertTrue(bridge.onChar(ch.codePointAt(0), shifted = true))
            assertTrue(bridge.hasActiveComposing)
            assertEquals(1, sink.clearShiftCalls)
            bridge.onEnter()
            assertEquals(listOf(ch), sink.commits)
            assertFalse(bridge.hasActiveComposing)
            bridge.onBackspace()
            assertEquals(1, sink.deleteBackwardCalls)
            bridge.onEnter()
            assertEquals(1, sink.defaultEnterCalls)
        }
    }

    @Test
    fun japanese12Key_mountsKanjiLookupMapsFourWayFlicksAndCommitsWithoutSpace() {
        val pendingExec = ArrayList<Runnable>()
        val pendingMain = ArrayList<Runnable>()
        val sink = FakeSink()
        val bridge = ExtModeBridge(
            sink = sink,
            lookupExecutor = java.util.concurrent.Executor { pendingExec.add(it) },
            postToMain = { pendingMain.add(it) },
        )
        bridge.setJaKanjiLookupForTest(
            object : com.keyboardwander.multilingual.JaKanjiLookup {
                override fun lookup(hiragana: String, exactLimit: Int, prefixLimit: Int): List<String> =
                    if (hiragana == "あい") listOf("愛") else emptyList()
            },
        )
        assertTrue(bridge.selectLanguage(ExtLanguageId.JA_FLICK))
        assertFalse(bridge.effectiveHasNumberRow(numberRowEnglish = true))
        val rows = bridge.buildKeyRows(ShiftState.OFF, true, false, "↵", "", false)
        assertEquals(4, rows.size)
        val aKey = rows[0][1]
        assertEquals("あ", aKey.label)
        assertEquals("い", aKey.flickLeftLiteral)
        assertEquals("う", aKey.flickUpLiteral)
        assertEquals("え", aKey.flickRightLiteral)
        assertEquals("お", aKey.flickLiteral)

        bridge.onChar('あ'.code, false)
        bridge.onChar('い'.code, false)
        pendingExec.last().run()
        pendingMain.last().run()
        assertEquals(listOf("愛", "あい", "アイ"), sink.lastCandidates)
        bridge.onSpace()
        assertEquals(listOf("愛"), sink.commits)
        assertFalse(bridge.hasActiveComposing)
    }

    @Test
    fun handlesSecondaryCodePoint_routesComposerCharsAndBlocksNonComposerSymbols() {
        val bridge = ExtModeBridge(FakeSink())
        bridge.selectLanguage(ExtLanguageId.KO_2SET)
        assertTrue(bridge.handlesSecondaryCodePoint('ㅃ'.code))
        assertFalse(bridge.handlesSecondaryCodePoint('@'.code))
        assertFalse(bridge.handlesSecondaryCodePoint('#'.code))
        assertFalse(bridge.handlesSecondaryCodePoint('*'.code))

        bridge.selectLanguage(ExtLanguageId.KO_CHEONJIIN)
        assertTrue(bridge.handlesSecondaryCodePoint('ㆍ'.code))
        assertTrue(bridge.handlesSecondaryCodePoint('→'.code))

        bridge.selectLanguage(ExtLanguageId.JA_FLICK)
        assertTrue(bridge.handlesSecondaryCodePoint('い'.code))
        assertTrue(bridge.handlesSecondaryCodePoint('゛'.code))
        assertFalse(bridge.handlesSecondaryCodePoint('@'.code))

        bridge.selectLanguage(ExtLanguageId.VI_VNI)
        assertTrue(bridge.handlesSecondaryCodePoint('1'.code))
        assertTrue(bridge.handlesSecondaryCodePoint('9'.code))
        assertFalse(bridge.handlesSecondaryCodePoint('@'.code))

        bridge.selectLanguage(ExtLanguageId.MY_MM)
        assertTrue(bridge.handlesSecondaryCodePoint(0x1031))
        bridge.selectLanguage(ExtLanguageId.KM_KH)
        assertTrue(bridge.handlesSecondaryCodePoint(0x17D2))
        bridge.selectLanguage(ExtLanguageId.LO_LA)
        assertTrue(bridge.handlesSecondaryCodePoint(0x0EC9))

        bridge.selectLanguage(ExtLanguageId.DE_DE)
        assertFalse(bridge.handlesSecondaryCodePoint('ä'.code))
    }

    @Test
    fun vietnameseVni_forcesCharDigitNumberRowRegardlessOfSetting() {
        val sink = FakeSink()
        val bridge = ExtModeBridge(sink)
        assertTrue(bridge.selectLanguage(ExtLanguageId.VI_VNI))
        assertTrue(bridge.effectiveHasNumberRow(numberRowEnglish = false))
        val rows = bridge.buildKeyRows(ShiftState.OFF, numberRowEnglish = false, false, "↵", "", false)
        assertEquals(5, rows.size)
        assertEquals(10, rows[0].size)
        for (k in rows[0]) {
            assertEquals(KeyAction.CHAR, k.action)
        }
    }

    @Test
    fun europeanLayouts_commitDirectlyWithResetShiftAndNoComposing() {
        for ((id, sample) in listOf(
            ExtLanguageId.DE_DE to "ä",
            ExtLanguageId.RU_RU to "я",
            ExtLanguageId.FR_FR to "ç",
        )) {
            val sink = FakeSink()
            val bridge = ExtModeBridge(sink)
            assertTrue(bridge.selectLanguage(id))
            assertTrue(bridge.onChar(sample.codePointAt(0), shifted = true))
            assertEquals(listOf(sample), sink.commits)
            assertFalse(bridge.hasActiveComposing)
            assertEquals(1, sink.clearShiftCalls)
        }
    }

    @Test
    fun composerException_triggersThreeStrikeFuseAndFlushesPartialText() {
        var shouldBoom = false
        val fakeComposer = object : ExtComposer {
            private var buf = ""
            override val hasComposing: Boolean get() = buf.isNotEmpty()
            override fun onChar(codePoint: Int, shifted: Boolean): ExtComposeOutcome {
                if (shouldBoom) error("simulated crash")
                buf += codePoint.toChar()
                return ExtComposeOutcome(composingText = buf)
            }
            override fun onBackspace(): ExtComposeOutcome = ExtComposeOutcome(handled = false)
            override fun onSpace(): ExtComposeOutcome = ExtComposeOutcome(commitText = " ")
            override fun onEnter(): ExtComposeOutcome = ExtComposeOutcome(handled = false)
            override fun onSelectCandidate(index: Int): ExtComposeOutcome = ExtComposeOutcome(handled = false)
            override fun flush(): String = buf.also { buf = "" }
            override fun reset() { buf = "" }
        }
        val profile = LanguageProfile(
            id = ExtLanguageId.JA_ROMAJI,
            ordinalIndex = 1,
            displayName = "Test",
            shortLabel = "T",
            keyBadge = "T",
            spaceLabel = "T",
            numberRowPolicy = NumberRowPolicy.FOLLOW_EN,
            spacePolicy = SpacePolicy.COMMIT_AND_SPACE,
            layoutFactory = { _: ExtLayoutRequest -> emptyList() },
            composerFactory = { fakeComposer },
        )
        val sink = FakeSink()
        val bridge = ExtModeBridge(sink, ExtInputCoordinator { profile })
        bridge.selectLanguage(ExtLanguageId.JA_ROMAJI)

        // Build partial composing, then trip fuse 1
        assertTrue(bridge.onChar('a'.code, false))
        shouldBoom = true
        assertFalse(bridge.onChar('b'.code, false))
        assertEquals(listOf("a"), sink.commits)
        assertEquals(listOf(1 to false), sink.fuseTrips)
        assertFalse(bridge.isSessionFuseDisabled)

        // Trip fuse 2
        assertFalse(bridge.onChar('c'.code, false))
        assertEquals(2, sink.fuseTrips.size)
        assertFalse(bridge.isSessionFuseDisabled)

        // Trip fuse 3 -> permanently disabled for session
        assertFalse(bridge.onChar('d'.code, false))
        assertEquals(1 to true, sink.fuseTrips.last())
        assertTrue(bridge.isSessionFuseDisabled)
    }

    @Test
    fun layoutSpec_toggleLongPressPreservedWhenNoExtLangsEnabled() {
        for (mode in listOf(
            KeyboardMode.DAQIAN_41,
            KeyboardMode.ZHUYIN_ETEN26,
            KeyboardMode.ZHUYIN_HSU26,
            KeyboardMode.ZHUYIN_3X4,
            KeyboardMode.STROKE_5,
            KeyboardMode.PINYIN_26,
            KeyboardMode.QWERTY_EN,
        )) {
            val defaultRows = LayoutSpec.buildRows(mode, ShiftState.OFF, "↵", hasExtLangs = false)
            val defaultToggle = defaultRows.flatten().first { it.action == KeyAction.MODE_TOGGLE_ZH_EN }
            assertEquals("Default longPress mismatch for $mode", KeyAction.TOGGLE_TRAD_SIMP, defaultToggle.longPressAction)

            val extRows = LayoutSpec.buildRows(mode, ShiftState.OFF, "↵", hasExtLangs = true)
            val extToggle = extRows.flatten().first { it.action == KeyAction.MODE_TOGGLE_ZH_EN }
            assertEquals("Ext longPress mismatch for $mode", KeyAction.OPEN_LANG_PICKER, extToggle.longPressAction)
        }
    }

    @Test
    fun perAppInputStateCache_storesExtLangIdOnlyForEligibleFields() {
        val cache = PerAppInputStateCache()
        cache.record("com.chat.app", englishMode = false, simplifiedMode = false, enabled = true, eligibleField = true, extLangId = "ko_2set")
        assertEquals("ko_2set", cache.lookup("com.chat.app", enabled = true, eligibleField = true)?.extLangId)

        // Sensitive / ineligible field must not record or read extLangId
        cache.record("com.bank.app", englishMode = false, simplifiedMode = false, enabled = true, eligibleField = false, extLangId = "ja_romaji")
        assertNull(cache.lookup("com.bank.app", enabled = true, eligibleField = true))
        assertNull(cache.lookup("com.chat.app", enabled = true, eligibleField = false))
    }

    @Test
    fun onLiteral_flushesComposingEmitsLiteralAndResetsShift() {
        val sink = FakeSink()
        val bridge = ExtModeBridge(sink)
        bridge.selectLanguage(ExtLanguageId.JA_ROMAJI)
        bridge.onChar('n'.code, false)
        bridge.onChar('e'.code, false)
        assertTrue(bridge.hasActiveComposing)

        assertTrue(bridge.onLiteral("。"))
        assertEquals(listOf("ね。"), sink.commits)
        assertFalse(bridge.hasActiveComposing)
        assertEquals(1, sink.clearShiftCalls)
        assertTrue(sink.lastCandidates.isEmpty())
    }

    @Test
    fun thaiSpaceAndCommit_doNotCallFinishComposingAfterCommit() {
        val sink = FakeSink()
        val bridge = ExtModeBridge(sink)
        bridge.selectLanguage(ExtLanguageId.TH_KEDMANEE)
        val rows = bridge.buildKeyRows(ShiftState.SINGLE, false, false, "↵", "", false)
        assertEquals(KeyAction.CHAR, rows[0][0].action)
        bridge.onChar("ฆ".codePointAt(0), shifted = true)
        assertEquals(listOf("ฆ"), sink.commits)
        assertEquals(1, sink.clearShiftCalls)
        assertEquals(0, sink.finishComposingCalls)

        bridge.selectLanguage(ExtLanguageId.JA_ROMAJI)
        for (ch in "neko") bridge.onChar(ch.code, false)
        bridge.onSpace()
        assertEquals(listOf("ฆ", "ねこ"), sink.commits)
        assertEquals(0, sink.finishComposingCalls)
    }

    @Test
    fun buildKeyRowsException_tripsFuseSafelyWithoutThrowing() {
        val boomProfile = LanguageProfile(
            id = ExtLanguageId.JA_ROMAJI,
            ordinalIndex = 1,
            displayName = "Boom",
            shortLabel = "B",
            keyBadge = "B",
            spaceLabel = "B",
            numberRowPolicy = NumberRowPolicy.FOLLOW_EN,
            spacePolicy = SpacePolicy.COMMIT_AND_SPACE,
            layoutFactory = { _: ExtLayoutRequest -> error("layout boom") },
            composerFactory = null,
        )
        val sink = FakeSink()
        val bridge = ExtModeBridge(sink, ExtInputCoordinator { boomProfile })
        bridge.selectLanguage(ExtLanguageId.JA_ROMAJI)
        val rows = bridge.buildKeyRows(ShiftState.OFF, false, false, "↵", "", false)
        assertTrue(rows.isEmpty())
        assertEquals(listOf(1 to false), sink.fuseTrips)
    }

    @Test
    fun symbolsMore_exposesJapaneseLongVowelMark() {
        val rows = LayoutSpec.buildRows(KeyboardMode.SYMBOLS_MORE, ShiftState.OFF, "↵")
        val dashKey = rows.flatten().first { it.label == "—" }
        assertEquals("ー", dashKey.subLabel)
        assertTrue("ー" in dashKey.longPressOptions)
    }

    @Test
    fun asyncJaKanjiMerge_prependsKanjiAndCommitsSelectedOrTopOnSpace() {
        val pendingExec = ArrayList<Runnable>()
        val pendingMain = ArrayList<Runnable>()
        val sink = FakeSink()
        val bridge = ExtModeBridge(
            sink = sink,
            lookupExecutor = java.util.concurrent.Executor { pendingExec.add(it) },
            postToMain = { pendingMain.add(it) },
        )
        bridge.setJaKanjiLookupForTest(
            object : com.keyboardwander.multilingual.JaKanjiLookup {
                override fun lookup(hiragana: String, exactLimit: Int, prefixLimit: Int): List<String> =
                    if (hiragana == "にほんご") listOf("日本語") else emptyList()
            },
        )
        bridge.selectLanguage(ExtLanguageId.JA_ROMAJI)
        for (ch in "nihongo") bridge.onChar(ch.code, false)
        assertEquals(listOf("にほんご", "ニホンゴ", "nihongo"), sink.lastCandidates)

        // Drain only the latest async lookup
        pendingExec.last().run()
        pendingMain.last().run()
        assertEquals(listOf("日本語", "にほんご", "ニホンゴ", "nihongo"), sink.lastCandidates)

        // Space commits top merged Kanji candidate with NO trailing space
        bridge.onSpace()
        assertEquals(listOf("日本語"), sink.commits)
        assertFalse(bridge.hasActiveComposing)
    }

    @Test
    fun staleAsyncJaKanjiResult_isDiscardedByComposeGeneration() {
        val pendingExec = ArrayList<Runnable>()
        val pendingMain = ArrayList<Runnable>()
        val sink = FakeSink()
        val bridge = ExtModeBridge(
            sink = sink,
            lookupExecutor = java.util.concurrent.Executor { pendingExec.add(it) },
            postToMain = { pendingMain.add(it) },
        )
        bridge.setJaKanjiLookupForTest(
            object : com.keyboardwander.multilingual.JaKanjiLookup {
                override fun lookup(hiragana: String, exactLimit: Int, prefixLimit: Int): List<String> =
                    if (hiragana == "に") listOf("煮", "二") else listOf("日本語")
            },
        )
        bridge.selectLanguage(ExtLanguageId.JA_ROMAJI)
        bridge.onChar('n'.code, false)
        bridge.onChar('i'.code, false) // gen 1
        val staleExec = pendingExec.last()
        for (ch in "hongo") bridge.onChar(ch.code, false) // advances gen
        staleExec.run()
        val staleMain = pendingMain.removeAt(0)
        val before = sink.lastCandidates
        staleMain.run()
        assertEquals(before, sink.lastCandidates) // stale result ignored!
    }

    @Test
    fun mountLangDicts_lazyOpensOnlyForJapaneseAndBlocksAfterMarkClosing() {
        val dir = java.nio.file.Files.createTempDirectory("kw_bridge_lazy").toFile()
        try {
            val bad = java.io.File(dir, "lang_ja_kanji.fkdict").apply { writeBytes(ByteArray(128) { 0x42 }) }
            val sink = FakeSink()
            val bridge = ExtModeBridge(
                sink = sink,
                lookupExecutor = java.util.concurrent.Executor { it.run() },
                postToMain = { it.run() },
            )
            // Selecting Korean should not eagerly trigger Japanese kanji lookup
            bridge.selectLanguage(ExtLanguageId.KO_2SET)
            bridge.mountLangDicts(mapOf("ja_kanji" to bad))
            bridge.onChar('ㅎ'.code, false)
            assertEquals(emptyList<String>(), sink.lastCandidates)

            // Mark closing prevents future mountLangDicts from opening files
            bridge.markClosing()
            bridge.selectLanguage(ExtLanguageId.JA_ROMAJI)
            bridge.mountLangDicts(mapOf("ja_kanji" to bad))
            bridge.close()
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun mountLangDicts_corruptFileDegradesGracefullyToKanaOnly() {
        val dir = java.nio.file.Files.createTempDirectory("kw_bridge_corrupt").toFile()
        try {
            val bad = java.io.File(dir, "lang_ja_kanji.fkdict").apply { writeBytes(ByteArray(128) { 0x42 }) }
            val sink = FakeSink()
            val bridge = ExtModeBridge(
                sink = sink,
                lookupExecutor = java.util.concurrent.Executor { it.run() },
                postToMain = { it.run() },
            )
            bridge.mountLangDicts(mapOf("ja_kanji" to bad))
            bridge.selectLanguage(ExtLanguageId.JA_ROMAJI)
            for (ch in "neko") bridge.onChar(ch.code, false)
            assertEquals(listOf("ねこ", "ネコ", "neko"), sink.lastCandidates)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun mountLangDicts_emptyMapWhileOtherLanguageActive_unloadsStaleJaLookup() {
        var closedCalls = 0
        val sink = FakeSink()
        val bridge = ExtModeBridge(
            sink = sink,
            lookupExecutor = java.util.concurrent.Executor { it.run() },
            postToMain = { it.run() },
        )
        bridge.selectLanguage(ExtLanguageId.JA_ROMAJI)
        bridge.setJaKanjiLookupForTest(
            object : com.keyboardwander.multilingual.JaKanjiLookup {
                override fun lookup(hiragana: String, exactLimit: Int, prefixLimit: Int): List<String> =
                    if (hiragana == "ねこ") listOf("猫") else emptyList()

                override fun close() {
                    closedCalls++
                }
            },
        )
        for (ch in "neko") bridge.onChar(ch.code, false)
        assertEquals(listOf("猫", "ねこ", "ネコ", "neko"), sink.lastCandidates)

        // Switch to Korean and remove the Japanese dictionary while inactive.
        bridge.selectLanguage(ExtLanguageId.KO_2SET)
        bridge.mountLangDicts(emptyMap())
        assertEquals(1, closedCalls)

        // Switching back to Japanese must degrade cleanly to kana/romaji fallback.
        bridge.selectLanguage(ExtLanguageId.JA_ROMAJI)
        for (ch in "neko") bridge.onChar(ch.code, false)
        assertEquals(listOf("ねこ", "ネコ", "neko"), sink.lastCandidates)
    }

    @Test
    fun clearComposing_routesThroughCommitSinkAndReturnsFalseWhenIdle() {
        val sink = FakeSink()
        val bridge = ExtModeBridge(sink)
        assertFalse(bridge.clearComposing())
        assertEquals(0, sink.finishComposingCalls)

        bridge.selectLanguage(ExtLanguageId.JA_ROMAJI)
        bridge.onChar('k'.code, false)
        bridge.onChar('a'.code, false)
        assertTrue(bridge.hasActiveComposing)

        assertTrue(bridge.clearComposing())
        assertFalse(bridge.hasActiveComposing)
        assertEquals("", sink.composingHistory.last())
        assertEquals(1, sink.finishComposingCalls)
        assertTrue(sink.lastCandidates.isEmpty())
        assertFalse(bridge.clearComposing())
    }

    @Test
    fun ensureSetPendingThenSelectJa_mountsKanjiWithoutSelfUnloading() {
        val dir = java.nio.file.Files.createTempDirectory("kw_bridge_fifo").toFile()
        try {
            // Build minimal valid FKDICT01 kind=7 mapping "にほんご" -> "日本語"
            val rBytes = "にほんご".toByteArray(Charsets.UTF_8)
            val sBytes = "日本語".toByteArray(Charsets.UTF_8)
            val sp = rBytes + sBytes
            val t0 = java.nio.ByteBuffer.allocate(12).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
                putInt(0); putInt(0); putShort(rBytes.size.toShort()); putShort(1)
            }.array()
            val t1 = java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
                putInt(rBytes.size); putShort(sBytes.size.toShort()); putShort(2000)
            }.array()
            val payload = t0 + ByteArray(64 - 12) + t1 + ByteArray(64 - 8) + sp
            val sha8 = java.security.MessageDigest.getInstance("SHA-256").digest(payload).copyOfRange(0, 8)
            val hdr = java.nio.ByteBuffer.allocate(64).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
                put("FKDICT01".toByteArray(Charsets.US_ASCII))
                putInt(1); putInt(7); putInt(7); putInt(0)
                putInt(64); putInt(1); putInt(128); putInt(1); putInt(0); putInt(0)
                putInt(192); putInt(sp.size); put(sha8)
            }.array()
            val dictFile = java.io.File(dir, "lang_ja_kanji.fkdict").apply { writeBytes(hdr + payload) }

            val fifoQueue = ArrayDeque<Runnable>()
            val mainQueue = ArrayDeque<Runnable>()
            val sink = FakeSink()
            val bridge = ExtModeBridge(
                sink = sink,
                lookupExecutor = java.util.concurrent.Executor { fifoQueue.addLast(it) },
                postToMain = { mainQueue.addLast(it) },
            )
            // Production sequence: ensureExtModeBridge sets pending map synchronously, THEN selectLanguage(JA).
            bridge.setPendingLangDicts(mapOf("ja_kanji" to dictFile))
            bridge.selectLanguage(ExtLanguageId.JA_ROMAJI)
            while (fifoQueue.isNotEmpty()) fifoQueue.removeFirst().run()

            for (ch in "nihongo") bridge.onChar(ch.code, false)
            while (fifoQueue.isNotEmpty()) fifoQueue.removeFirst().run()
            while (mainQueue.isNotEmpty()) mainQueue.removeFirst().run()
            assertEquals("日本語", sink.lastCandidates.first())
            bridge.close()
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun trimMemory_unmountsKanjiMmapAndLazilyRemountsOnNextJaInput() {
        val dir = java.nio.file.Files.createTempDirectory("kw_bridge_trim").toFile()
        try {
            val rBytes = "にほんご".toByteArray(Charsets.UTF_8)
            val sBytes = "日本語".toByteArray(Charsets.UTF_8)
            val sp = rBytes + sBytes
            val t0 = java.nio.ByteBuffer.allocate(12).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
                putInt(0); putInt(0); putShort(rBytes.size.toShort()); putShort(1)
            }.array()
            val t1 = java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
                putInt(rBytes.size); putShort(sBytes.size.toShort()); putShort(2000)
            }.array()
            val payload = t0 + ByteArray(64 - 12) + t1 + ByteArray(64 - 8) + sp
            val sha8 = java.security.MessageDigest.getInstance("SHA-256").digest(payload).copyOfRange(0, 8)
            val hdr = java.nio.ByteBuffer.allocate(64).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
                put("FKDICT01".toByteArray(Charsets.US_ASCII))
                putInt(1); putInt(7); putInt(7); putInt(0)
                putInt(64); putInt(1); putInt(128); putInt(1); putInt(0); putInt(0)
                putInt(192); putInt(sp.size); put(sha8)
            }.array()
            val dictFile = java.io.File(dir, "lang_ja_kanji.fkdict").apply { writeBytes(hdr + payload) }

            val fifoQueue = ArrayDeque<Runnable>()
            val mainQueue = ArrayDeque<Runnable>()
            val sink = FakeSink()
            val bridge = ExtModeBridge(
                sink = sink,
                lookupExecutor = java.util.concurrent.Executor { fifoQueue.addLast(it) },
                postToMain = { mainQueue.addLast(it) },
            )
            bridge.setPendingLangDicts(mapOf("ja_kanji" to dictFile))
            bridge.selectLanguage(ExtLanguageId.JA_ROMAJI)
            while (fifoQueue.isNotEmpty()) fifoQueue.removeFirst().run()

            for (ch in "nihongo") bridge.onChar(ch.code, false)
            while (fifoQueue.isNotEmpty()) fifoQueue.removeFirst().run()
            while (mainQueue.isNotEmpty()) mainQueue.removeFirst().run()
            assertEquals("日本語", sink.lastCandidates.first())

            // No-op when releaseKanjiMmap == false
            bridge.reset()
            bridge.trimMemory(releaseKanjiMmap = false)
            assertTrue(fifoQueue.isEmpty())

            // Release mmap, then type JA again without calling selectLanguage()
            bridge.trimMemory(releaseKanjiMmap = true)
            while (fifoQueue.isNotEmpty()) fifoQueue.removeFirst().run()

            sink.lastCandidates = emptyList()
            for (ch in "nihongo") bridge.onChar(ch.code, false)
            while (fifoQueue.isNotEmpty()) fifoQueue.removeFirst().run()
            while (mainQueue.isNotEmpty()) mainQueue.removeFirst().run()
            assertEquals("日本語", sink.lastCandidates.first())
            bridge.close()
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun resolveLangToggleLabel_tracksCurrentSlashNextInCycleOrder() {
        // 0 external languages: localized zh/en short badges + Trad/Simp sub-badge
        assertEquals("繁中/En" to "繁中", LayoutSpec.resolveLangToggleLabel(KeyboardMode.DAQIAN_41, false, "", emptyList()))
        assertEquals("簡中/En" to "簡中", LayoutSpec.resolveLangToggleLabel(KeyboardMode.DAQIAN_41, true, "", emptyList()))
        assertEquals("En/繁中" to "繁中", LayoutSpec.resolveLangToggleLabel(KeyboardMode.QWERTY_EN, false, "", emptyList()))
        assertEquals("En/簡中" to "簡中", LayoutSpec.resolveLangToggleLabel(KeyboardMode.QWERTY_EN, true, "", emptyList()))

        // 1 external language (ja_romaji)
        val oneExt = listOf(ExtLanguageId.JA_ROMAJI)
        assertEquals("繁中/En" to "", LayoutSpec.resolveLangToggleLabel(KeyboardMode.DAQIAN_41, false, "", oneExt))
        assertEquals("簡中/En" to "", LayoutSpec.resolveLangToggleLabel(KeyboardMode.DAQIAN_41, true, "", oneExt))
        assertEquals("En/日文" to "", LayoutSpec.resolveLangToggleLabel(KeyboardMode.QWERTY_EN, false, "", oneExt))
        assertEquals("日文/繁中" to "", LayoutSpec.resolveLangToggleLabel(KeyboardMode.EXT_LANG, false, ExtLanguageId.JA_ROMAJI, oneExt))
        assertEquals("日文/簡中" to "", LayoutSpec.resolveLangToggleLabel(KeyboardMode.EXT_LANG, true, ExtLanguageId.JA_ROMAJI, oneExt))

        // 3 external languages
        val threeExt = listOf(ExtLanguageId.JA_ROMAJI, ExtLanguageId.KO_2SET, ExtLanguageId.DE_DE)
        assertEquals("En/日文" to "", LayoutSpec.resolveLangToggleLabel(KeyboardMode.QWERTY_EN, false, "", threeExt))
        assertEquals("日文/韓文" to "", LayoutSpec.resolveLangToggleLabel(KeyboardMode.EXT_LANG, false, ExtLanguageId.JA_ROMAJI, threeExt))
        assertEquals("韓文/德語" to "", LayoutSpec.resolveLangToggleLabel(KeyboardMode.EXT_LANG, false, ExtLanguageId.KO_2SET, threeExt))
        assertEquals("德語/繁中" to "", LayoutSpec.resolveLangToggleLabel(KeyboardMode.EXT_LANG, false, ExtLanguageId.DE_DE, threeExt))

        // Non-CJK locale override check
        try {
            com.keyboardwander.ipc.AppI18n.installForTest(
                slug = "de",
                entries = mapOf(
                    "ext.cap.zh_tw" to "ZH-T",
                    "ext.cap.zh_cn" to "ZH-S",
                    "ext.cap.en" to "En",
                    "ext.cap.ja_romaji" to "JA",
                ),
            )
            assertEquals("ZH-T/En" to "ZH-T", LayoutSpec.resolveLangToggleLabel(KeyboardMode.DAQIAN_41, false, "", emptyList()))
            assertEquals("JA/ZH-S" to "", LayoutSpec.resolveLangToggleLabel(KeyboardMode.EXT_LANG, true, ExtLanguageId.JA_ROMAJI, oneExt))
        } finally {
            com.keyboardwander.ipc.AppI18n.resetForTest()
        }
    }

    @Test
    fun virtualKeyFocusMapper_preservesFocusAcrossShiftRebuildAndClearsMissingKey() {
        val mapBefore = mapOf(
            VirtualKeyFocusMapper.stableId(0, 0, KeyAction.CHAR.name) to 0,
            VirtualKeyFocusMapper.stableId(3, 0, KeyAction.SHIFT.name) to 28,
            VirtualKeyFocusMapper.stableId(4, 2, KeyAction.SPACE.name) to 38,
        )
        val mapAfterShift = mapOf(
            VirtualKeyFocusMapper.stableId(0, 0, KeyAction.CHAR.name) to 0,
            VirtualKeyFocusMapper.stableId(3, 0, KeyAction.SHIFT.name) to 29,
        )
        assertEquals(
            29,
            VirtualKeyFocusMapper.remapFocusIndex(
                VirtualKeyFocusMapper.stableId(3, 0, KeyAction.SHIFT.name),
                mapAfterShift,
            ),
        )
        assertEquals(
            android.view.View.NO_ID,
            VirtualKeyFocusMapper.remapFocusIndex(
                VirtualKeyFocusMapper.stableId(4, 2, KeyAction.SPACE.name),
                mapAfterShift,
            ),
        )
        assertEquals(android.view.View.NO_ID, VirtualKeyFocusMapper.remapFocusIndex(null, mapBefore))
    }
}

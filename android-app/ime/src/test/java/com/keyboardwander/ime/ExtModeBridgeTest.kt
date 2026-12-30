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
    fun forceOffLayouts_produceFiveRowsDirectCommitAndResetShift() {
        val samples = listOf(
            ExtLanguageId.TH_KEDMANEE to "ฆ",
            ExtLanguageId.MY_MM to "က",
            ExtLanguageId.KM_KH to "ក",
            ExtLanguageId.LO_LA to "ກ",
        )
        for ((id, ch) in samples) {
            val sink = FakeSink()
            val bridge = ExtModeBridge(sink)
            assertTrue(bridge.selectLanguage(id))
            assertFalse("Expected number row FORCE_OFF for $id", bridge.effectiveHasNumberRow(numberRowEnglish = true))
            val rows = bridge.buildKeyRows(ShiftState.SINGLE, true, false, "↵", "", false)
            assertEquals("Expected 5 total rows for $id", 5, rows.size)
            assertEquals(KeyAction.CHAR, rows[0][0].action)
            assertTrue(bridge.onChar(ch.codePointAt(0), shifted = true))
            assertEquals(listOf(ch), sink.commits)
            assertEquals(1, sink.clearShiftCalls)
            bridge.onBackspace()
            assertEquals(1, sink.deleteBackwardCalls)
            bridge.onEnter()
            assertEquals(1, sink.defaultEnterCalls)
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
}

package com.keyboardwander.ime

import com.keyboardwander.multilingual.ExtComposeOutcome
import com.keyboardwander.multilingual.ExtInputCoordinator
import com.keyboardwander.multilingual.ExtKeyCell
import com.keyboardwander.multilingual.ExtKeyKind
import com.keyboardwander.multilingual.ExtLanguageId
import com.keyboardwander.multilingual.ExtShiftState
import com.keyboardwander.multilingual.JaKanjiLookup
import com.keyboardwander.multilingual.JaKanjiMmapReader
import com.keyboardwander.multilingual.LanguageRegistry
import com.keyboardwander.multilingual.SpacePolicy
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicLong

/**
 * Thin `:ime` adapter isolating all external-language composition, layout conversion,
 * and runtime auto-fuse logic from `KeyboardWanderImeService`.
 *
 * Output Isolation Invariant:
 *  - All text/composing/candidate output goes strictly through [CommitSink].
 *  - Zero references to `NativeCoreEngine`, `EncryptedUserDb`, `AutoDictLearner`,
 *    or `OfflinePunctuationSuggester`.
 */
class ExtModeBridge(
    private val sink: CommitSink,
    private val coordinator: ExtInputCoordinator = ExtInputCoordinator(),
    private val lookupExecutor: Executor? = null,
    private val postToMain: (Runnable) -> Unit = { it.run() },
) {
    interface CommitSink {
        fun emitCommit(text: String)
        fun setComposing(text: String)
        fun finishComposing()
        fun setCandidates(candidates: List<String>)
        fun clearShiftIfSingle()
        fun deleteBackwardCodePoint()
        fun performDefaultEnter()
        fun onFuseTripped(langOrdinal: Int, permanentlyDisabled: Boolean)
    }

    @Volatile
    var activeLangId: String = ""
        private set

    var hasActiveComposing: Boolean = false
        private set

    private var lastKnownComposing: String = ""
    private var activeCandidates: List<String> = emptyList()
    private val composeGeneration = AtomicLong(0L)
    @Volatile private var jaKanjiLookup: JaKanjiLookup? = null
    @Volatile private var pendingLangDicts: Map<String, File> = emptyMap()
    @Volatile private var closed: Boolean = false
    private var mountedJaPathStamp: String = ""
    @Volatile private var failedJaPathStamp: String = ""
    private val dictLock = Any()
    private var fuseTripCount: Int = 0

    val isSessionFuseDisabled: Boolean
        get() = fuseTripCount >= MAX_SESSION_FUSE_TRIPS

    private fun readFileStamp(file: File): String = runCatching {
        val attrs = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
        "${file.absolutePath}:${attrs.size()}:${attrs.lastModifiedTime().toMillis()}:${attrs.fileKey() ?: ""}"
    }.getOrElse { "${file.absolutePath}:${file.length()}:${file.lastModified()}" }

    fun markClosing() {
        closed = true
        composeGeneration.incrementAndGet()
    }

    private fun isJapaneseKanjiMode(langId: String): Boolean =
        langId == ExtLanguageId.JA_ROMAJI || langId == ExtLanguageId.JA_FLICK

    fun handlesSecondaryCodePoint(cp: Int): Boolean = when (activeLangId) {
        ExtLanguageId.JA_ROMAJI ->
            cp in 'a'.code..'z'.code || cp in 'A'.code..'Z'.code ||
                cp == '-'.code || cp == '\''.code || cp == 'ー'.code || cp in 0x3040..0x30FF
        ExtLanguageId.JA_FLICK ->
            cp in 0x3040..0x30FF || cp == '、'.code || cp == '。'.code ||
                cp == '？'.code || cp == '！'.code || cp == '「'.code || cp == '」'.code ||
                cp == '（'.code || cp == '）'.code || cp == '『'.code || cp == '…'.code ||
                cp == '・'.code || cp == '〜'.code
        ExtLanguageId.KO_2SET ->
            cp in 0x3131..0x3163 || cp in 'a'.code..'z'.code || cp in 'A'.code..'Z'.code
        ExtLanguageId.KO_CHEONJIIN ->
            cp in 0x3131..0x3163 || cp == 'ㆍ'.code || cp == '→'.code
        ExtLanguageId.VI_TELEX ->
            cp in 'a'.code..'z'.code || cp in 'A'.code..'Z'.code
        ExtLanguageId.VI_VNI ->
            cp in 'a'.code..'z'.code || cp in 'A'.code..'Z'.code || cp in '0'.code..'9'.code
        ExtLanguageId.MY_MM -> cp in 0x1000..0x109F
        ExtLanguageId.KM_KH -> cp in 0x1780..0x17FF
        ExtLanguageId.LO_LA -> cp in 0x0E80..0x0EFF
        else -> false
    }

    fun setPendingLangDicts(langDicts: Map<String, File>) {
        if (!closed) {
            pendingLangDicts = langDicts
        }
    }

    fun mountLangDicts(langDicts: Map<String, File>) {
        if (closed) return
        pendingLangDicts = langDicts
        val file = langDicts["ja_kanji"]
        val nextStamp = if (file != null && file.isFile) {
            readFileStamp(file)
        } else {
            ""
        }
        if (!isJapaneseKanjiMode(activeLangId)) {
            // Lazy mount: keep non-Japanese external modes free of the JA Kanji mmap,
            // release any previously mounted mmap if the pack changed, and clear stale failure
            // stamps whenever a newer/repaired pack arrives outside Japanese mode.
            synchronized(dictLock) {
                if (!closed) {
                    if (failedJaPathStamp.isNotEmpty() && nextStamp != failedJaPathStamp) {
                        failedJaPathStamp = ""
                    }
                    if (jaKanjiLookup != null && nextStamp != mountedJaPathStamp) {
                        val old = jaKanjiLookup
                        jaKanjiLookup = null
                        mountedJaPathStamp = ""
                        failedJaPathStamp = ""
                        old?.close()
                    }
                }
            }
            return
        }
        synchronized(dictLock) {
            if (closed || !isJapaneseKanjiMode(activeLangId)) return
            if (nextStamp == mountedJaPathStamp || (nextStamp.isNotEmpty() && nextStamp == failedJaPathStamp)) return
            val old = jaKanjiLookup
            val opened = if (file != null && nextStamp.isNotEmpty()) {
                JaKanjiMmapReader.open(file)
            } else {
                null
            }
            if (closed) {
                opened?.close()
                return
            }
            jaKanjiLookup = opened
            if (file == null || opened != null) {
                mountedJaPathStamp = nextStamp
                failedJaPathStamp = ""
            } else {
                mountedJaPathStamp = ""
                failedJaPathStamp = nextStamp
            }
            old?.close()
        }
    }

    internal fun setJaKanjiLookupForTest(lookup: JaKanjiLookup?) {
        synchronized(dictLock) {
            val old = jaKanjiLookup
            jaKanjiLookup = lookup
            mountedJaPathStamp = if (lookup != null) "test" else ""
            failedJaPathStamp = ""
            old?.close()
        }
    }

    fun trimMemory(releaseKanjiMmap: Boolean) {
        if (!releaseKanjiMmap || closed) return
        val release = Runnable {
            synchronized(dictLock) {
                if (closed) return@synchronized
                val old = jaKanjiLookup
                jaKanjiLookup = null
                mountedJaPathStamp = ""
                old?.close()
            }
        }
        val exec = lookupExecutor
        if (exec != null) {
            exec.execute(release)
        } else {
            release.run()
        }
    }

    fun close() {
        closed = true
        composeGeneration.incrementAndGet()
        synchronized(dictLock) {
            val old = jaKanjiLookup
            jaKanjiLookup = null
            mountedJaPathStamp = ""
            failedJaPathStamp = ""
            pendingLangDicts = emptyMap()
            old?.close()
        }
    }

    fun selectLanguage(langId: String): Boolean {
        return runGuarded {
            composeGeneration.incrementAndGet()
            val flushed = coordinator.selectLanguage(langId)
            if (flushed.isNotEmpty()) {
                sink.emitCommit(flushed)
            }
            val profile = coordinator.activeProfile
            activeLangId = profile?.id.orEmpty()
            syncComposingSnapshot("")
            activeCandidates = emptyList()
            sink.setCandidates(emptyList())
            if (isJapaneseKanjiMode(activeLangId) && !closed) {
                val snap = pendingLangDicts
                val exec = lookupExecutor
                if (exec != null) {
                    exec.execute { mountLangDicts(snap) }
                } else {
                    mountLangDicts(snap)
                }
            }
            profile != null
        }
    }

    fun effectiveHasNumberRow(numberRowEnglish: Boolean): Boolean =
        coordinator.effectiveHasNumberRow(numberRowEnglish)

    fun buildKeyRows(
        shiftState: ShiftState,
        numberRowEnglish: Boolean,
        showGlobeKey: Boolean,
        enterLabel: String,
        enterSubLabel: String,
        commaFlickDownVoice: Boolean,
        modeToggleLabelOverride: String? = null,
    ): List<List<KeySpec>> {
        var result: List<List<KeySpec>> = emptyList()
        runGuarded {
            val extShift = when (shiftState) {
                ShiftState.OFF -> ExtShiftState.OFF
                ShiftState.SINGLE -> ExtShiftState.SINGLE
                ShiftState.CAPS_LOCK -> ExtShiftState.CAPS_LOCK
            }
            val cells = coordinator.buildLayout(
                shiftState = extShift,
                numberRowEnglish = numberRowEnglish,
                showGlobeKey = showGlobeKey,
                enterLabel = enterLabel,
                enterSubLabel = enterSubLabel,
            )
            result = mapCellsToKeySpecs(cells, commaFlickDownVoice, modeToggleLabelOverride)
            true
        }
        return result
    }

    fun onChar(codePoint: Int, shifted: Boolean): Boolean = runGuarded {
        val outcome = coordinator.onChar(codePoint, shifted)
        applyOutcome(outcome)
        outcome.handled
    }

    fun onLiteral(literal: String): Boolean = runGuarded {
        composeGeneration.incrementAndGet()
        val flushed = coordinator.flushAndReset()
        val combined = flushed + literal
        if (combined.isNotEmpty()) {
            sink.emitCommit(combined)
        }
        syncComposingSnapshot("")
        activeCandidates = emptyList()
        sink.setCandidates(emptyList())
        sink.clearShiftIfSingle()
        true
    }

    fun onBackspace(): Boolean = runGuarded {
        val outcome = coordinator.onBackspace()
        if (!outcome.handled) {
            sink.deleteBackwardCodePoint()
            true
        } else {
            applyOutcome(outcome)
            true
        }
    }

    fun onSpace(): Boolean = runGuarded {
        val profile = coordinator.activeProfile
        if (profile?.spacePolicy == SpacePolicy.COMMIT_TOP_NO_SPACE_ELSE_SPACE && hasActiveComposing) {
            composeGeneration.incrementAndGet()
            val top = activeCandidates.firstOrNull()?.takeIf { it.isNotEmpty() } ?: coordinator.flushAndReset()
            coordinator.reset()
            activeCandidates = emptyList()
            syncComposingSnapshot("")
            if (top.isNotEmpty()) {
                sink.emitCommit(top)
            } else {
                sink.finishComposing()
            }
            sink.setCandidates(emptyList())
            return@runGuarded true
        }
        val outcome = coordinator.onSpace()
        applyOutcome(outcome)
        true
    }

    fun onEnter(): Boolean = runGuarded {
        val outcome = coordinator.onEnter()
        if (!outcome.handled) {
            sink.performDefaultEnter()
            true
        } else {
            applyOutcome(outcome)
            true
        }
    }

    fun onSelectCandidate(index: Int): Boolean = runGuarded {
        val picked = activeCandidates.getOrNull(index)
        if (picked != null && picked.isNotEmpty()) {
            composeGeneration.incrementAndGet()
            coordinator.reset()
            activeCandidates = emptyList()
            syncComposingSnapshot("")
            sink.emitCommit(picked)
            sink.setCandidates(emptyList())
            return@runGuarded true
        }
        val outcome = coordinator.onSelectCandidate(index)
        if (outcome.handled) {
            applyOutcome(outcome)
        }
        outcome.handled
    }

    fun commitAndReset() {
        runGuarded {
            composeGeneration.incrementAndGet()
            val flushed = coordinator.flushAndReset()
            if (flushed.isNotEmpty()) {
                // In Android InputConnection (and translate mode), emitCommit atomically replaces
                // any active composing span; calling finishComposing() before it would duplicate text.
                sink.emitCommit(flushed)
            } else if (hasActiveComposing) {
                sink.finishComposing()
            }
            activeCandidates = emptyList()
            syncComposingSnapshot("")
            sink.setCandidates(emptyList())
            true
        }
    }

    fun onCursorMovedAway() {
        if (!hasActiveComposing && lastKnownComposing.isEmpty()) return
        composeGeneration.incrementAndGet()
        coordinator.reset()
        activeCandidates = emptyList()
        syncComposingSnapshot("")
        sink.finishComposing()
        sink.setCandidates(emptyList())
    }

    fun clearComposing(): Boolean {
        if (!hasActiveComposing && lastKnownComposing.isEmpty()) return false
        composeGeneration.incrementAndGet()
        coordinator.reset()
        activeCandidates = emptyList()
        syncComposingSnapshot("")
        sink.setComposing("")
        sink.finishComposing()
        sink.setCandidates(emptyList())
        return true
    }

    fun reset() {
        composeGeneration.incrementAndGet()
        coordinator.reset()
        activeCandidates = emptyList()
        syncComposingSnapshot("")
        sink.setCandidates(emptyList())
    }

    private fun applyOutcome(outcome: ExtComposeOutcome) {
        val gen = composeGeneration.incrementAndGet()
        val nextComposing = outcome.composingText
        if (outcome.commitText.isNotEmpty()) {
            sink.emitCommit(outcome.commitText)
        }
        if (nextComposing.isNotEmpty()) {
            sink.setComposing(nextComposing)
        } else if (hasActiveComposing && outcome.commitText.isEmpty()) {
            sink.setComposing("")
            sink.finishComposing()
        }
        syncComposingSnapshot(nextComposing)
        activeCandidates = outcome.candidates
        sink.setCandidates(activeCandidates)
        if (outcome.resetShift) {
            sink.clearShiftIfSingle()
        }
        if (isJapaneseKanjiMode(activeLangId) && hasActiveComposing && outcome.candidates.isNotEmpty()) {
            val hira = outcome.candidates[0]
            val reader = jaKanjiLookup
            val exec = lookupExecutor
            val needsLazyMount = (reader == null && pendingLangDicts["ja_kanji"] != null && failedJaPathStamp.isEmpty() && !closed)
            if ((reader != null || needsLazyMount) && exec != null && hira.isNotEmpty()) {
                val langSnapshot = activeLangId
                val fallbackSnapshot = activeCandidates
                exec.execute {
                    if (jaKanjiLookup == null && !closed) {
                        mountLangDicts(pendingLangDicts)
                    }
                    val kanji = synchronized(dictLock) {
                        if (closed) return@synchronized emptyList()
                        val activeReader = jaKanjiLookup ?: return@synchronized emptyList()
                        runCatching { activeReader.lookup(hira, exactLimit = 12, prefixLimit = 4) }
                            .getOrDefault(emptyList())
                    }
                    if (kanji.isEmpty()) return@execute
                    postToMain {
                        if (composeGeneration.get() != gen || !hasActiveComposing || activeLangId != langSnapshot) {
                            return@postToMain
                        }
                        val merged = LinkedHashSet<String>(kanji.size + fallbackSnapshot.size).apply {
                            addAll(kanji)
                            addAll(fallbackSnapshot)
                        }.toList()
                        activeCandidates = merged
                        sink.setCandidates(merged)
                    }
                }
            }
        }
    }

    private fun syncComposingSnapshot(text: String) {
        lastKnownComposing = text
        hasActiveComposing = coordinator.hasComposing || text.isNotEmpty()
    }

    private fun runGuarded(block: () -> Boolean): Boolean {
        return try {
            block()
        } catch (_: Throwable) {
            val ordinal = LanguageRegistry.profileOf(activeLangId)?.ordinalIndex ?: 0
            val partial = lastKnownComposing
            composeGeneration.incrementAndGet()
            runCatching { coordinator.reset() }
            activeCandidates = emptyList()
            lastKnownComposing = ""
            hasActiveComposing = false
            if (partial.isNotEmpty()) {
                runCatching { sink.emitCommit(partial) }
            }
            runCatching { sink.finishComposing() }
            runCatching { sink.setCandidates(emptyList()) }
            fuseTripCount++
            sink.onFuseTripped(ordinal, permanentlyDisabled = isSessionFuseDisabled)
            false
        }
    }

    companion object {
        const val MAX_SESSION_FUSE_TRIPS = 3

        fun mapCellsToKeySpecs(
            rows: List<List<ExtKeyCell>>,
            commaFlickDownVoice: Boolean,
            modeToggleLabelOverride: String? = null,
        ): List<List<KeySpec>> = rows.map { row ->
            row.map { cell ->
                val isComma = cell.kind == ExtKeyKind.LITERAL && (cell.literal == "," || cell.literal == "、")
                when (cell.kind) {
                    ExtKeyKind.CHAR -> KeySpec(
                        label = cell.label,
                        subLabel = cell.subLabel,
                        flickLiteral = cell.flickDownLiteral,
                        flickUpLiteral = cell.flickUpLiteral,
                        flickLeftLiteral = cell.flickLeftLiteral,
                        flickRightLiteral = cell.flickRightLiteral,
                        longPressFallback = cell.longPressFallback,
                        code = cell.code,
                        action = KeyAction.CHAR,
                        longPressOptions = cell.longPressOptions,
                        weight = cell.weight,
                        isFunctional = cell.isFunctional,
                    )
                    ExtKeyKind.LITERAL -> KeySpec(
                        label = cell.label,
                        subLabel = cell.subLabel,
                        flickLiteral = cell.flickDownLiteral,
                        flickUpLiteral = cell.flickUpLiteral,
                        flickLeftLiteral = cell.flickLeftLiteral,
                        flickRightLiteral = cell.flickRightLiteral,
                        longPressFallback = cell.longPressFallback,
                        code = cell.code,
                        action = KeyAction.LITERAL_TEXT,
                        flickDownAction = if (isComma && commaFlickDownVoice) KeyAction.START_VOICE else null,
                        longPressOptions = cell.longPressOptions,
                        weight = cell.weight,
                        literal = cell.literal,
                        isFunctional = cell.isFunctional,
                    )
                    ExtKeyKind.SHIFT -> KeySpec(
                        label = cell.label,
                        subLabel = cell.subLabel,
                        action = KeyAction.SHIFT,
                        longPressAction = KeyAction.CAPS_LOCK_TOGGLE,
                        weight = cell.weight,
                        isFunctional = true,
                    )
                    ExtKeyKind.BACKSPACE -> KeySpec(
                        label = cell.label,
                        action = KeyAction.BACKSPACE,
                        weight = cell.weight,
                        isFunctional = true,
                    )
                    ExtKeyKind.SPACE -> KeySpec(
                        label = cell.label,
                        action = KeyAction.SPACE,
                        weight = cell.weight,
                        isFunctional = false,
                    )
                    ExtKeyKind.ENTER -> KeySpec(
                        label = cell.label,
                        subLabel = cell.subLabel,
                        flickLiteral = cell.flickDownLiteral,
                        action = KeyAction.ENTER,
                        weight = cell.weight,
                        isFunctional = true,
                    )
                    ExtKeyKind.MODE_TOGGLE -> KeySpec(
                        label = modeToggleLabelOverride ?: cell.label,
                        action = KeyAction.MODE_TOGGLE_ZH_EN,
                        longPressAction = KeyAction.OPEN_LANG_PICKER,
                        weight = cell.weight,
                        isFunctional = true,
                    )
                    ExtKeyKind.SYMBOLS -> KeySpec(
                        label = cell.label,
                        action = KeyAction.QUICK_FLICK_123,
                        weight = cell.weight,
                        isFunctional = true,
                    )
                    ExtKeyKind.GLOBE -> KeySpec(
                        label = cell.label,
                        action = KeyAction.MODE_IME_SWITCH,
                        weight = cell.weight,
                        isFunctional = true,
                    )
                }
            }
        }
    }
}

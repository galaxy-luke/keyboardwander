package com.keyboardwander.ime

import com.keyboardwander.multilingual.ExtComposeOutcome
import com.keyboardwander.multilingual.ExtInputCoordinator
import com.keyboardwander.multilingual.ExtKeyCell
import com.keyboardwander.multilingual.ExtKeyKind
import com.keyboardwander.multilingual.ExtShiftState
import com.keyboardwander.multilingual.LanguageRegistry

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

    var activeLangId: String = ""
        private set

    var hasActiveComposing: Boolean = false
        private set

    private var lastKnownComposing: String = ""
    private var fuseTripCount: Int = 0

    val isSessionFuseDisabled: Boolean
        get() = fuseTripCount >= MAX_SESSION_FUSE_TRIPS

    fun selectLanguage(langId: String): Boolean {
        return runGuarded {
            val flushed = coordinator.selectLanguage(langId)
            if (flushed.isNotEmpty()) {
                sink.emitCommit(flushed)
            }
            val profile = coordinator.activeProfile
            activeLangId = profile?.id.orEmpty()
            syncComposingSnapshot("")
            sink.setCandidates(emptyList())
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
            result = mapCellsToKeySpecs(cells, commaFlickDownVoice)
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
        val flushed = coordinator.flushAndReset()
        val combined = flushed + literal
        if (combined.isNotEmpty()) {
            sink.emitCommit(combined)
        }
        syncComposingSnapshot("")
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
        val outcome = coordinator.onSelectCandidate(index)
        if (outcome.handled) {
            applyOutcome(outcome)
        }
        outcome.handled
    }

    fun commitAndReset() {
        runGuarded {
            val flushed = coordinator.flushAndReset()
            if (flushed.isNotEmpty()) {
                // In Android InputConnection (and translate mode), emitCommit atomically replaces
                // any active composing span; calling finishComposing() before it would duplicate text.
                sink.emitCommit(flushed)
            } else if (hasActiveComposing) {
                sink.finishComposing()
            }
            syncComposingSnapshot("")
            sink.setCandidates(emptyList())
            true
        }
    }

    fun onCursorMovedAway() {
        if (!hasActiveComposing && lastKnownComposing.isEmpty()) return
        coordinator.reset()
        syncComposingSnapshot("")
        sink.finishComposing()
        sink.setCandidates(emptyList())
    }

    fun reset() {
        coordinator.reset()
        syncComposingSnapshot("")
        sink.setCandidates(emptyList())
    }

    private fun applyOutcome(outcome: ExtComposeOutcome) {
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
        sink.setCandidates(outcome.candidates)
        if (outcome.resetShift) {
            sink.clearShiftIfSingle()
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
            runCatching { coordinator.reset() }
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
        ): List<List<KeySpec>> = rows.map { row ->
            row.map { cell ->
                val isComma = cell.kind == ExtKeyKind.LITERAL && (cell.literal == "," || cell.literal == "、")
                when (cell.kind) {
                    ExtKeyKind.CHAR -> KeySpec(
                        label = cell.label,
                        subLabel = cell.subLabel,
                        flickLiteral = cell.flickDownLiteral,
                        flickUpLiteral = cell.flickUpLiteral,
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
                        label = cell.label,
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

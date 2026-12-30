package com.keyboardwander.settings

import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.KeyboardWanderPrefs

/**
 * Pure-Kotlin state machine governing the post-install card-based onboarding Q&A wizard.
 * Zero android.* imports so every branch, skip path, back-transition, mute toggle, and
 * completion summary is verified in host JVM unit tests.
 */
enum class OnboardingStep {
    ENTRY,
    CALIBRATION,
    THEME,
    VOICE_MODEL,
    HEIGHT,
    COMPLETE,
}

data class OnboardingWizardState(
    val step: OnboardingStep = OnboardingStep.ENTRY,
    val soundMuted: Boolean = false,
    val themePickerExpanded: Boolean = false,
    val heightResizeActive: Boolean = false,
    val calibrationApplied: Boolean = false,
    val selectedThemeName: String? = null,
    val voiceChoiceLabel: String? = null,
    val heightAdjustedPercent: Int? = null,
    val dismissedEarly: Boolean = false,
    val completed: Boolean = false,
) {
    /** 0 on ENTRY, 1..4 on Q1..Q4, 5 on COMPLETE. */
    val stepIndexOneBased: Int
        get() = when (step) {
            OnboardingStep.ENTRY -> 0
            OnboardingStep.CALIBRATION -> 1
            OnboardingStep.THEME -> 2
            OnboardingStep.VOICE_MODEL -> 3
            OnboardingStep.HEIGHT -> 4
            OnboardingStep.COMPLETE -> 5
        }

    val isQuestionStep: Boolean
        get() = stepIndexOneBased in 1..4

    /** Builds concise recap bullets shown on the final heart celebration card. */
    fun buildCompletionHighlights(): List<String> = buildList {
        if (calibrationApplied) {
            add(AppI18n.t("onb.done.cal", "12 區按鍵感應智慧檢測已完成套用"))
        }
        if (!selectedThemeName.isNullOrBlank()) {
            add(AppI18n.tf("onb.done.theme", "已套用主題色系：{name}", "name" to selectedThemeName))
        }
        if (!voiceChoiceLabel.isNullOrBlank()) {
            add(AppI18n.tf("onb.done.voice", "離線語音：{label}", "label" to voiceChoiceLabel))
        }
        if (heightAdjustedPercent != null) {
            add(AppI18n.tf("onb.done.height", "已調整鍵盤高度：{pct}%", "pct" to heightAdjustedPercent))
        }
        if (isEmpty()) {
            add(AppI18n.t("onb.done.default", "已採用最佳化預設值，隨時可在設定頁自由微調"))
        }
    }
}

class OnboardingWizardStateMachine(
    initialState: OnboardingWizardState = OnboardingWizardState(),
) {
    var state: OnboardingWizardState = initialState
        private set

    /** Resets the wizard back to ENTRY so users can re-launch onboarding cleanly anytime. */
    fun reset(preserveMute: Boolean = true): OnboardingWizardState {
        val muted = if (preserveMute) state.soundMuted else false
        state = OnboardingWizardState(soundMuted = muted)
        return state
    }

    /** Restores a previously saved wizard state (e.g., across Activity recreation / rotation). */
    fun restoreState(saved: OnboardingWizardState): OnboardingWizardState {
        state = saved
        return state
    }

    fun toggleSoundMuted(): OnboardingWizardState {
        state = state.copy(soundMuted = !state.soundMuted)
        return state
    }

    /** Entry card Option A: immediately start using keyboard and skip step-by-step Q&A. */
    fun chooseUseImmediately(): OnboardingWizardState {
        state = state.copy(
            dismissedEarly = true,
            themePickerExpanded = false,
            heightResizeActive = false,
        )
        return state
    }

    /** Entry card Option B: start guided 4-question flow from Q1 Calibration. */
    fun chooseStepByStep(): OnboardingWizardState {
        state = state.copy(
            step = OnboardingStep.CALIBRATION,
            themePickerExpanded = false,
            heightResizeActive = false,
        )
        return state
    }

    /** Q1: user skipped touch bias calibration -> move directly to Q2 Theme. */
    fun skipCalibration(): OnboardingWizardState {
        if (state.step != OnboardingStep.CALIBRATION) return state
        state = state.copy(step = OnboardingStep.THEME)
        return state
    }

    /** Q1: 1:1 full-keyboard calibration dialog finished (applied or backed out) -> advance to Q2 Theme. */
    fun onCalibrationClosed(applied: Boolean): OnboardingWizardState {
        if (state.step != OnboardingStep.CALIBRATION) return state
        state = state.copy(
            calibrationApplied = state.calibrationApplied || applied,
            step = OnboardingStep.THEME,
        )
        return state
    }

    /** Q2: user wants to choose keyboard color theme -> expand inline 26-theme picker. */
    fun expandThemePicker(): OnboardingWizardState {
        if (state.step != OnboardingStep.THEME) return state
        state = state.copy(themePickerExpanded = true)
        return state
    }

    /** Q2: user tapped a theme tile inside the expanded picker. */
    fun recordThemeSelected(displayName: String): OnboardingWizardState {
        if (state.step != OnboardingStep.THEME) return state
        state = state.copy(selectedThemeName = displayName)
        return state
    }

    /** Q2: user confirmed selected theme -> advance to Q3 Offline Voice Model. */
    fun confirmThemeAndNext(): OnboardingWizardState {
        if (state.step != OnboardingStep.THEME) return state
        state = state.copy(
            themePickerExpanded = false,
            step = OnboardingStep.VOICE_MODEL,
        )
        return state
    }

    /** Q2: user skipped theme selection -> advance to Q3 Offline Voice Model. */
    fun skipTheme(): OnboardingWizardState {
        if (state.step != OnboardingStep.THEME) return state
        state = state.copy(
            themePickerExpanded = false,
            step = OnboardingStep.VOICE_MODEL,
        )
        return state
    }

    /** Q3: user chose an offline voice model (background download started or already ready) -> advance to Q4 Height. */
    fun chooseVoiceModel(choiceLabel: String): OnboardingWizardState {
        if (state.step != OnboardingStep.VOICE_MODEL) return state
        state = state.copy(
            voiceChoiceLabel = choiceLabel,
            step = OnboardingStep.HEIGHT,
        )
        return state
    }

    /** Q3: user skipped voice model download -> advance to Q4 Height. */
    fun skipVoiceModel(): OnboardingWizardState {
        if (state.step != OnboardingStep.VOICE_MODEL) return state
        state = state.copy(step = OnboardingStep.HEIGHT)
        return state
    }

    /** Q4: user wants to adjust keyboard height -> launch real live keyboard drag-resize overlay. */
    fun enterLiveHeightResize(): OnboardingWizardState {
        if (state.step != OnboardingStep.HEIGHT) return state
        state = state.copy(heightResizeActive = true)
        return state
    }

    /** Q4: user finished live keyboard drag-resize -> advance to COMPLETE heart animation card. */
    fun confirmHeightAndFinish(heightPercent: Int): OnboardingWizardState {
        if (state.step != OnboardingStep.HEIGHT) return state
        val clamped = heightPercent.coerceIn(
            KeyboardWanderPrefs.HEIGHT_MIN_PERCENT,
            KeyboardWanderPrefs.HEIGHT_MAX_PERCENT,
        )
        state = state.copy(
            heightResizeActive = false,
            heightAdjustedPercent = clamped,
            step = OnboardingStep.COMPLETE,
            completed = true,
        )
        return state
    }

    /** Q4: user kept default height -> advance to COMPLETE heart animation card. */
    fun skipHeight(): OnboardingWizardState {
        if (state.step != OnboardingStep.HEIGHT) return state
        state = state.copy(
            heightResizeActive = false,
            step = OnboardingStep.COMPLETE,
            completed = true,
        )
        return state
    }

    /** Dismisses wizard via close icon or system Back press. */
    fun dismissViaCancel(): OnboardingWizardState {
        state = state.copy(
            dismissedEarly = !state.completed,
            themePickerExpanded = false,
            heightResizeActive = false,
        )
        return state
    }

    companion object {
        const val TOTAL_QUESTIONS = 4
    }
}

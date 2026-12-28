package com.keyboardwander.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingWizardStateMachineTest {

    @Test
    fun entryUseImmediately_dismissesCleanlyWithoutAdvancing() {
        val sm = OnboardingWizardStateMachine()
        assertEquals(OnboardingStep.ENTRY, sm.state.step)
        assertEquals(0, sm.state.stepIndexOneBased)
        assertFalse(sm.state.isQuestionStep)

        val next = sm.chooseUseImmediately()
        assertTrue(next.dismissedEarly)
        assertFalse(next.completed)
        assertEquals(OnboardingStep.ENTRY, next.step)
    }

    @Test
    fun fullGuidedFlow_walksExactOrderCalibrationThemeVoiceHeightComplete() {
        val sm = OnboardingWizardStateMachine()

        // Entry -> Q1 Calibration
        sm.chooseStepByStep()
        assertEquals(OnboardingStep.CALIBRATION, sm.state.step)
        assertEquals(1, sm.state.stepIndexOneBased)
        assertTrue(sm.state.isQuestionStep)

        // Q1 Calibration applied -> Q2 Theme
        sm.onCalibrationClosed(applied = true)
        assertEquals(OnboardingStep.THEME, sm.state.step)
        assertTrue(sm.state.calibrationApplied)
        assertEquals(2, sm.state.stepIndexOneBased)

        // Q2 Expand theme picker, select a theme, confirm -> Q3 Voice Model
        sm.expandThemePicker()
        assertTrue(sm.state.themePickerExpanded)
        sm.recordThemeSelected("初號機迷幻紫")
        sm.confirmThemeAndNext()
        assertEquals(OnboardingStep.VOICE_MODEL, sm.state.step)
        assertFalse(sm.state.themePickerExpanded)
        assertEquals("初號機迷幻紫", sm.state.selectedThemeName)
        assertEquals(3, sm.state.stepIndexOneBased)

        // Q3 Choose offline voice background download -> Q4 Height
        sm.chooseVoiceModel("旗艦 FireRedASR2-CTC（背景下載中）")
        assertEquals(OnboardingStep.HEIGHT, sm.state.step)
        assertEquals("旗艦 FireRedASR2-CTC（背景下載中）", sm.state.voiceChoiceLabel)
        assertEquals(4, sm.state.stepIndexOneBased)

        // Q4 Enter real live keyboard resize & confirm -> COMPLETE heart card
        sm.enterLiveHeightResize()
        assertTrue(sm.state.heightResizeActive)
        sm.confirmHeightAndFinish(115)
        assertEquals(OnboardingStep.COMPLETE, sm.state.step)
        assertFalse(sm.state.heightResizeActive)
        assertEquals(115, sm.state.heightAdjustedPercent)
        assertTrue(sm.state.completed)
        assertFalse(sm.state.dismissedEarly)
        assertEquals(5, sm.state.stepIndexOneBased)

        val summary = sm.state.buildCompletionHighlights()
        assertEquals(4, summary.size)
        assertTrue(summary[0].contains("12 區"))
        assertTrue(summary[1].contains("初號機迷幻紫"))
        assertTrue(summary[2].contains("FireRedASR2-CTC"))
        assertTrue(summary[3].contains("115%"))
    }

    @Test
    fun allSkipPath_stillReachesCompleteWithFriendlyFallbackSummary() {
        val sm = OnboardingWizardStateMachine()
        sm.chooseStepByStep()
        sm.skipCalibration()
        assertEquals(OnboardingStep.THEME, sm.state.step)
        assertFalse(sm.state.calibrationApplied)

        sm.skipTheme()
        assertEquals(OnboardingStep.VOICE_MODEL, sm.state.step)
        assertNull(sm.state.selectedThemeName)

        sm.skipVoiceModel()
        assertEquals(OnboardingStep.HEIGHT, sm.state.step)
        assertNull(sm.state.voiceChoiceLabel)

        sm.skipHeight()
        assertEquals(OnboardingStep.COMPLETE, sm.state.step)
        assertTrue(sm.state.completed)
        assertNull(sm.state.heightAdjustedPercent)

        val summary = sm.state.buildCompletionHighlights()
        assertEquals(1, summary.size)
        assertTrue(summary[0].contains("預設值"))
    }

    @Test
    fun calibrationDismissedWithoutApply_stillAdvancesToThemeAndRecordsNotApplied() {
        val sm = OnboardingWizardStateMachine()
        sm.chooseStepByStep()
        sm.onCalibrationClosed(applied = false)
        assertEquals(OnboardingStep.THEME, sm.state.step)
        assertFalse(sm.state.calibrationApplied)
    }

    @Test
    fun muteToggleAndHeightClampingAndCancelBehaveSafely() {
        val sm = OnboardingWizardStateMachine()
        assertFalse(sm.state.soundMuted)
        assertTrue(sm.toggleSoundMuted().soundMuted)
        assertFalse(sm.toggleSoundMuted().soundMuted)

        sm.chooseStepByStep()
        sm.skipCalibration()
        sm.skipTheme()
        sm.skipVoiceModel()
        sm.enterLiveHeightResize()
        sm.confirmHeightAndFinish(999)
        assertEquals(140, sm.state.heightAdjustedPercent)

        // Preserves 75% minimum height bound (matching KeyboardWanderPrefs.HEIGHT_MIN_PERCENT)
        val smMin = OnboardingWizardStateMachine()
        smMin.chooseStepByStep()
        smMin.skipCalibration()
        smMin.skipTheme()
        smMin.skipVoiceModel()
        smMin.enterLiveHeightResize()
        smMin.confirmHeightAndFinish(50)
        assertEquals(75, smMin.state.heightAdjustedPercent)

        // Cancelling after completion does not flip dismissedEarly
        sm.dismissViaCancel()
        assertFalse(sm.state.dismissedEarly)
        assertTrue(sm.state.completed)

        // Cancelling mid-flow marks dismissedEarly
        val sm2 = OnboardingWizardStateMachine()
        sm2.chooseStepByStep()
        sm2.dismissViaCancel()
        assertTrue(sm2.state.dismissedEarly)
        assertFalse(sm2.state.completed)

        // Reset restores ENTRY while preserving mute choice
        sm2.toggleSoundMuted()
        val restarted = sm2.reset(preserveMute = true)
        assertEquals(OnboardingStep.ENTRY, restarted.step)
        assertTrue(restarted.soundMuted)
        assertFalse(restarted.dismissedEarly)
        assertFalse(restarted.completed)

        // restoreState preserves step & accumulated highlights across Activity rotation
        val snapshot = sm.state
        val restored = OnboardingWizardStateMachine().restoreState(snapshot)
        assertEquals(snapshot, restored)
    }
}

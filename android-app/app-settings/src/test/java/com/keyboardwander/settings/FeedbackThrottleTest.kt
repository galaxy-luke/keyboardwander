package com.keyboardwander.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedbackThrottleTest {

    @Test
    fun rapidSameToastIsDebouncedWithinCooldownAndAllowedAfter() {
        val throttle = FeedbackThrottle(toastCooldownMs = 1_200L, dialogCooldownMs = 650L)
        assertTrue(throttle.shouldShowToast("尚未安裝任何離線語音模型", nowMs = 1_000L))
        assertFalse(throttle.shouldShowToast("尚未安裝任何離線語音模型", nowMs = 1_400L))
        assertFalse(throttle.shouldShowToast("尚未安裝任何離線語音模型", nowMs = 2_199L))
        assertTrue(throttle.shouldShowToast("尚未安裝任何離線語音模型", nowMs = 2_200L))
    }

    @Test
    fun distinctToastMessageReplacesImmediately() {
        val throttle = FeedbackThrottle(toastCooldownMs = 1_200L, dialogCooldownMs = 650L)
        assertTrue(throttle.shouldShowToast("訊息 A", nowMs = 1_000L))
        assertTrue(throttle.shouldShowToast("訊息 B", nowMs = 1_100L))
    }

    @Test
    fun dialogBlockedWhileShowingOrWithinPostDismissCooldown() {
        val throttle = FeedbackThrottle(toastCooldownMs = 1_200L, dialogCooldownMs = 650L)
        assertTrue(throttle.shouldShowDialog(isCurrentlyShowing = false, nowMs = 1_000L))
        assertFalse(throttle.shouldShowDialog(isCurrentlyShowing = true, nowMs = 5_000L))
        throttle.recordDialogDismissed(nowMs = 5_000L)
        assertFalse(throttle.shouldShowDialog(isCurrentlyShowing = false, nowMs = 5_300L))
        assertTrue(throttle.shouldShowDialog(isCurrentlyShowing = false, nowMs = 5_650L))
    }
}

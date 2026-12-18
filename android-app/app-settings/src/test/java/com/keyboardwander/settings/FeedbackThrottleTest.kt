package com.keyboardwander.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedbackThrottleTest {

    @Test
    fun blocksSameShortToastWhileShowingAndWithinCooldown() {
        val throttle = FeedbackThrottle(shortToastCooldownMs = 2_100L, longToastCooldownMs = 3_600L)
        assertTrue(throttle.shouldShowToast("請先下載離線語音包", 10_000L, isLong = false))
        assertFalse(throttle.shouldShowToast("請先下載離線語音包", 10_200L, isLong = false))
        assertFalse(throttle.shouldShowToast("請先下載離線語音包", 12_099L, isLong = false))
        // Even past cooldown, stays blocked if Toast has not yet hidden
        assertFalse(throttle.shouldShowToast("請先下載離線語音包", 12_500L, isLong = false))
        throttle.recordToastHidden()
        assertTrue(throttle.shouldShowToast("請先下載離線語音包", 12_500L, isLong = false))
    }

    @Test
    fun blocksLongToastForFullLongDurationEvenAfterEarlyHide() {
        val throttle = FeedbackThrottle(shortToastCooldownMs = 2_100L, longToastCooldownMs = 3_600L)
        assertTrue(throttle.shouldShowToast("尚未下載離線語音包", 10_000L, isLong = true))
        throttle.recordToastHidden()
        assertFalse(throttle.shouldShowToast("尚未下載離線語音包", 13_599L, isLong = true))
        assertTrue(throttle.shouldShowToast("尚未下載離線語音包", 13_600L, isLong = true))
    }

    @Test
    fun allowsDistinctToastMessageImmediately() {
        val throttle = FeedbackThrottle(shortToastCooldownMs = 2_100L, longToastCooldownMs = 3_600L)
        assertTrue(throttle.shouldShowToast("訊息 A", 10_000L, isLong = true))
        assertTrue(throttle.shouldShowToast("訊息 B", 10_050L, isLong = false))
    }

    @Test
    fun blocksDialogWhileShowingAndDuringPostDismissCooldown() {
        val throttle = FeedbackThrottle(dialogCooldownMs = 650L)
        assertTrue(throttle.shouldShowDialog(isCurrentlyShowing = false, nowMs = 1_000L))
        // Rapid second tap before dialog is even rendered
        assertFalse(throttle.shouldShowDialog(isCurrentlyShowing = false, nowMs = 1_100L))
        // While dialog is showing, even well past cooldown
        assertFalse(throttle.shouldShowDialog(isCurrentlyShowing = true, nowMs = 5_000L))
        // Immediately after dismiss, still in cooldown
        throttle.recordDialogDismissed(5_000L)
        assertFalse(throttle.shouldShowDialog(isCurrentlyShowing = false, nowMs = 5_400L))
        // Past post-dismiss cooldown
        assertTrue(throttle.shouldShowDialog(isCurrentlyShowing = false, nowMs = 5_650L))
    }
}

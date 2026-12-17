package com.keyboardwander.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.SystemClock
import android.widget.Toast
import java.lang.ref.WeakReference

/**
 * Pure debounce / cooldown state machine for Toasts and AlertDialogs so rapid repeated taps
 * never queue back-to-back Toasts or stack duplicate AlertDialogs.
 */
internal class FeedbackThrottle(
    private val toastCooldownMs: Long = 1_200L,
    private val dialogCooldownMs: Long = 650L,
) {
    private var lastToastText: String? = null
    private var lastToastAtMs: Long = Long.MIN_VALUE
    private var lastDialogAtMs: Long = Long.MIN_VALUE
    private var lastDialogDismissedAtMs: Long = Long.MIN_VALUE

    fun shouldShowToast(message: String, nowMs: Long): Boolean {
        if (lastToastText == message && lastToastAtMs != Long.MIN_VALUE && (nowMs - lastToastAtMs) < toastCooldownMs) {
            return false
        }
        lastToastText = message
        lastToastAtMs = nowMs
        return true
    }

    fun shouldShowDialog(isCurrentlyShowing: Boolean, nowMs: Long): Boolean {
        if (isCurrentlyShowing) return false
        if (lastDialogAtMs != Long.MIN_VALUE && (nowMs - lastDialogAtMs) < dialogCooldownMs) {
            return false
        }
        if (lastDialogDismissedAtMs != Long.MIN_VALUE && (nowMs - lastDialogDismissedAtMs) < dialogCooldownMs) {
            return false
        }
        lastDialogAtMs = nowMs
        return true
    }

    fun recordDialogDismissed(nowMs: Long) {
        lastDialogDismissedAtMs = nowMs
    }
}

/**
 * Shared single-toast & single-dialog guard for Settings UI actions (main-thread only).
 */
internal object SettingsFeedbackGuard {
    private val throttle = FeedbackThrottle()
    private var activeToastRef: WeakReference<Toast>? = null
    private var activeDialogRef: WeakReference<AlertDialog>? = null

    fun showToast(context: Context, message: String, duration: Int = Toast.LENGTH_SHORT) {
        val now = SystemClock.uptimeMillis()
        if (!throttle.shouldShowToast(message, now)) return
        activeToastRef?.get()?.cancel()
        val toast = Toast.makeText(context.applicationContext, message, duration)
        activeToastRef = WeakReference(toast)
        toast.show()
    }

    fun showDialog(activity: Activity, builder: () -> AlertDialog): AlertDialog? {
        if (activity.isFinishing || activity.isDestroyed) return null
        val now = SystemClock.uptimeMillis()
        val showing = activeDialogRef?.get()?.isShowing == true
        if (!throttle.shouldShowDialog(showing, now)) return null
        val dialog = builder()
        dialog.setOnDismissListener {
            throttle.recordDialogDismissed(SystemClock.uptimeMillis())
            if (activeDialogRef?.get() === dialog) {
                activeDialogRef = null
            }
        }
        activeDialogRef = WeakReference(dialog)
        dialog.show()
        return dialog
    }

    fun dismissActiveDialog() {
        runCatching { activeDialogRef?.get()?.dismiss() }
        activeDialogRef = null
    }
}

package com.keyboardwander.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.Toast
import java.lang.ref.WeakReference

/**
 * Pure debounce / cooldown state machine for Toasts and AlertDialogs so rapid repeated taps
 * never queue back-to-back Toasts or stack duplicate AlertDialogs.
 */
internal class FeedbackThrottle(
    private val shortToastCooldownMs: Long = 2_100L,
    private val longToastCooldownMs: Long = 3_600L,
    private val dialogCooldownMs: Long = 650L,
) {
    private var lastToastText: String? = null
    private var lastToastAtMs: Long = Long.MIN_VALUE
    private var lastToastCooldownMs: Long = shortToastCooldownMs
    private var toastShowing: Boolean = false
    private var lastDialogAtMs: Long = Long.MIN_VALUE
    private var lastDialogDismissedAtMs: Long = Long.MIN_VALUE

    fun cooldownForToast(isLong: Boolean): Long =
        if (isLong) longToastCooldownMs else shortToastCooldownMs

    fun shouldShowToast(message: String, nowMs: Long, isLong: Boolean = false): Boolean {
        if (toastShowing && lastToastText == message) {
            return false
        }
        if (
            lastToastText == message &&
            lastToastAtMs != Long.MIN_VALUE &&
            (nowMs - lastToastAtMs) < lastToastCooldownMs
        ) {
            return false
        }
        lastToastText = message
        lastToastAtMs = nowMs
        lastToastCooldownMs = cooldownForToast(isLong)
        toastShowing = true
        return true
    }

    fun recordToastHidden() {
        toastShowing = false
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
 * Supports temporarily locking a trigger View while a Toast notification is on screen so
 * repeated taps cannot queue additional Toasts on OEM Android builds.
 */
internal object SettingsFeedbackGuard {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val throttle = FeedbackThrottle()
    private var activeToastRef: WeakReference<Toast>? = null
    private var activeDialogRef: WeakReference<AlertDialog>? = null
    private var toastLockGen: Long = 0L
    private var activeLockRelease: (() -> Unit)? = null
    private var activeUnlockRunnable: Runnable? = null

    fun showToast(
        context: Context,
        message: String,
        duration: Int = Toast.LENGTH_SHORT,
        lockView: View? = null,
        onLockChanged: ((locked: Boolean) -> Unit)? = null,
    ): Boolean {
        val isLong = duration == Toast.LENGTH_LONG
        val now = SystemClock.uptimeMillis()
        if (!throttle.shouldShowToast(message, now, isLong)) return false

        releaseActiveToastLock()
        activeToastRef?.get()?.cancel()

        val gen = ++toastLockGen
        val viewRef = lockView?.let { WeakReference(it) }
        if (lockView != null || onLockChanged != null) {
            lockView?.isEnabled = false
            lockView?.isClickable = false
            onLockChanged?.invoke(true)
            activeLockRelease = {
                viewRef?.get()?.let { v ->
                    v.isEnabled = true
                    v.isClickable = true
                }
                onLockChanged?.invoke(false)
            }
        }

        val unlockIfCurrent = Runnable {
            if (toastLockGen == gen) {
                throttle.recordToastHidden()
                releaseActiveToastLock()
            }
        }
        activeUnlockRunnable = unlockIfCurrent

        val toast = Toast.makeText(context.applicationContext, message, duration)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            toast.addCallback(
                object : Toast.Callback() {
                    override fun onToastHidden() {
                        mainHandler.post(unlockIfCurrent)
                    }
                },
            )
        }
        // Fallback timeout in case an OEM build drops Toast.Callback.onToastHidden() or on API < 30.
        val fallbackMs = throttle.cooldownForToast(isLong) + 250L
        mainHandler.postDelayed(unlockIfCurrent, fallbackMs)

        activeToastRef = WeakReference(toast)
        toast.show()
        return true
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
        releaseActiveToastLock()
        throttle.recordToastHidden()
    }

    private fun releaseActiveToastLock() {
        activeUnlockRunnable?.let { mainHandler.removeCallbacks(it) }
        activeUnlockRunnable = null
        val release = activeLockRelease
        activeLockRelease = null
        release?.invoke()
    }
}

package com.keyboardwander.settings

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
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
 *
 * - Scopes dialogs and UI view locks to their owning [Activity] so destroying a stale
 *   Activity instance never clears a newly recreated Activity's active dialog or toast lock.
 * - Tracks view locks per key (`lockKey` / `lockView` identity) so showing a distinct Toast
 *   from another control NEVER prematurely unlocks an already-locked button.
 * - Single view-state owner: if [onLockChanged] is supplied, caller owns view styling/enabled
 *   state; otherwise [SettingsFeedbackGuard] toggles `lockView.isEnabled` / `isClickable` directly.
 */
internal object SettingsFeedbackGuard {
    private class LockEntry(
        val ownerActivityId: Int?,
        val gen: Long,
        val unlockRunnable: Runnable,
        val release: () -> Unit,
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val throttle = FeedbackThrottle()
    private var activeToastRef: WeakReference<Toast>? = null
    private var activeToastOwnerActivityId: Int? = null
    private var activeToastGen: Long = 0L
    private var activeDialogRef: WeakReference<Dialog>? = null
    private var activeDialogOwnerActivityId: Int? = null
    private var lockSeq: Long = 0L
    private val activeLocks = LinkedHashMap<String, LockEntry>()

    fun showToast(
        context: Context,
        message: String,
        duration: Int = Toast.LENGTH_SHORT,
        lockView: View? = null,
        lockKey: String? = null,
        onLockChanged: ((locked: Boolean) -> Unit)? = null,
    ): Boolean {
        val isLong = duration == Toast.LENGTH_LONG
        val now = SystemClock.uptimeMillis()
        if (!throttle.shouldShowToast(message, now, isLong)) return false

        activeToastRef?.get()?.cancel()
        val toastGen = ++activeToastGen
        val ownerActivityId = (context as? Activity)?.let { System.identityHashCode(it) }
        activeToastOwnerActivityId = ownerActivityId

        val resolvedKey: String? = when {
            lockKey != null -> lockKey
            lockView != null -> "view:${System.identityHashCode(lockView)}"
            onLockChanged != null -> "cb:$toastGen"
            else -> null
        }

        val fallbackMs = throttle.cooldownForToast(isLong) + 250L
        var perLockUnlock: Runnable? = null

        if (resolvedKey != null) {
            releaseLockKey(resolvedKey)
            val thisLockGen = ++lockSeq
            val releaseFn: () -> Unit = if (onLockChanged != null) {
                onLockChanged(true);
                { onLockChanged(false) }
            } else {
                val viewRef = lockView?.let { WeakReference(it) }
                lockView?.isEnabled = false
                lockView?.isClickable = false
                val restoreView: () -> Unit = {
                    viewRef?.get()?.let { v ->
                        v.isEnabled = true
                        v.isClickable = true
                    }
                }
                restoreView
            }
            val unlockTask = Runnable {
                val cur = activeLocks[resolvedKey]
                if (cur != null && cur.gen == thisLockGen) {
                    activeLocks.remove(resolvedKey)
                    cur.release()
                }
            }
            perLockUnlock = unlockTask
            activeLocks[resolvedKey] = LockEntry(
                ownerActivityId = ownerActivityId,
                gen = thisLockGen,
                unlockRunnable = unlockTask,
                release = releaseFn,
            )
            mainHandler.postDelayed(unlockTask, fallbackMs)
        }

        val onToastFinished = Runnable {
            if (activeToastGen == toastGen) {
                throttle.recordToastHidden()
                activeToastRef = null
                activeToastOwnerActivityId = null
                perLockUnlock?.let {
                    mainHandler.removeCallbacks(it)
                    it.run()
                }
            }
        }

        val toast = Toast.makeText(context.applicationContext, message, duration)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            toast.addCallback(
                object : Toast.Callback() {
                    override fun onToastHidden() {
                        mainHandler.post(onToastFinished)
                    }
                },
            )
        }
        mainHandler.postDelayed(
            {
                if (activeToastGen == toastGen) {
                    throttle.recordToastHidden()
                    activeToastRef = null
                    activeToastOwnerActivityId = null
                }
            },
            fallbackMs,
        )

        activeToastRef = WeakReference(toast)
        toast.show()
        return true
    }

    fun showDialog(
        activity: Activity,
        onDismiss: (() -> Unit)? = null,
        builder: () -> AlertDialog,
    ): AlertDialog? = showManagedDialog(
        activity = activity,
        onDismiss = onDismiss,
        bypassCooldown = false,
        builder = builder,
    ) as? AlertDialog

    fun showManagedDialog(
        activity: Activity,
        onDismiss: (() -> Unit)? = null,
        bypassCooldown: Boolean = false,
        builder: () -> Dialog,
    ): Dialog? {
        if (activity.isFinishing || activity.isDestroyed) return null
        val now = SystemClock.uptimeMillis()
        val showing = activeDialogRef?.get()?.isShowing == true
        if (showing) return null
        if (!bypassCooldown && !throttle.shouldShowDialog(false, now)) return null
        val dialog = builder()
        dialog.window?.let { w ->
            w.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching { w.setHideOverlayWindows(true) }
            }
            w.decorView.filterTouchesWhenObscured = true
        }
        val ownerId = System.identityHashCode(activity)
        dialog.setOnDismissListener {
            throttle.recordDialogDismissed(SystemClock.uptimeMillis())
            if (activeDialogRef?.get() === dialog) {
                activeDialogRef = null
                activeDialogOwnerActivityId = null
            }
            onDismiss?.invoke()
        }
        activeDialogRef = WeakReference(dialog)
        activeDialogOwnerActivityId = ownerId
        val shown = runCatching { dialog.show(); true }.getOrDefault(false)
        if (!shown) {
            if (activeDialogRef?.get() === dialog) {
                activeDialogRef = null
                activeDialogOwnerActivityId = null
            }
            return null
        }
        return dialog
    }

    /**
     * Releases only the dialog, active toast, and UI locks owned by [activity] so an old
     * Activity's `onDestroy()` never disturbs a newly recreated Activity instance.
     */
    fun clearForActivity(activity: Activity) {
        val ownerId = System.identityHashCode(activity)
        if (activeDialogOwnerActivityId == ownerId) {
            runCatching { activeDialogRef?.get()?.dismiss() }
            activeDialogRef = null
            activeDialogOwnerActivityId = null
        }
        if (activeToastOwnerActivityId == ownerId) {
            runCatching { activeToastRef?.get()?.cancel() }
            activeToastRef = null
            activeToastOwnerActivityId = null
            ++activeToastGen
            throttle.recordToastHidden()
        }
        val toRelease = ArrayList<LockEntry>()
        val it = activeLocks.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next().value
            if (entry.ownerActivityId == ownerId) {
                mainHandler.removeCallbacks(entry.unlockRunnable)
                it.remove()
                toRelease.add(entry)
            }
        }
        for (entry in toRelease) {
            runCatching { entry.release() }
        }
    }

    private fun releaseLockKey(key: String) {
        val prev = activeLocks.remove(key) ?: return
        mainHandler.removeCallbacks(prev.unlockRunnable)
        runCatching { prev.release() }
    }
}

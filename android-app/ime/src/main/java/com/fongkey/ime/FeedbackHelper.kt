package com.fongkey.ime

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import com.fongkey.ipc.FongKeyPrefs

/**
 * Low-latency tactile haptics (millisecond duration) and system key-tap sound helper (Stage 1B).
 * Zero audio files bundled, respects device ringer/silent mode, zero allocations on hot path.
 */
class FeedbackHelper(private val context: Context) {

    private val audioManager: AudioManager? =
        runCatching { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }.getOrNull()

    private val vibrator: Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }.getOrNull()

    fun triggerKeyFeedback(view: View, prefs: FongKeyPrefs, action: KeyAction) {
        if (prefs.hapticEnabled) {
            val ms = prefs.hapticDurationMs.coerceIn(5, 40).toLong()
            val vib = vibrator
            if (vib != null && vib.hasVibrator() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching {
                    vib.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
                }.onFailure {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
            } else {
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            }
        }

        if (prefs.keySoundEnabled && prefs.keySoundVolume > 0) {
            val am = audioManager ?: return
            if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
            val fx = when (action) {
                KeyAction.BACKSPACE -> AudioManager.FX_KEYPRESS_DELETE
                KeyAction.SPACE -> AudioManager.FX_KEYPRESS_SPACEBAR
                KeyAction.ENTER -> AudioManager.FX_KEYPRESS_RETURN
                else -> AudioManager.FX_KEYPRESS_STANDARD
            }
            val vol = (prefs.keySoundVolume.coerceIn(0, 100) / 100f)
            runCatching {
                am.playSoundEffect(fx, vol)
            }
        }
    }
}

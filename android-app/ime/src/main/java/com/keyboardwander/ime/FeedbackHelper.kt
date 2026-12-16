package com.keyboardwander.ime

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import com.keyboardwander.ipc.KeyboardWanderPrefs

/**
 * Low-latency tactile haptics (millisecond duration) and system key-tap sound helper (Stage 1B).
 * Zero audio files bundled, respects device ringer/silent mode, zero Binder IPC / allocations on hot path.
 */
class FeedbackHelper(context: Context) {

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

    private val hasHardwareVibrator: Boolean = runCatching { vibrator?.hasVibrator() == true }.getOrDefault(false)

    private val legacyAudioAttrs: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    fun triggerKeyFeedback(view: View, prefs: KeyboardWanderPrefs, action: KeyAction) {
        if (prefs.hapticEnabled) {
            val ms = prefs.hapticDurationMs.coerceIn(5, 40).toLong()
            val vib = vibrator
            if (vib != null && hasHardwareVibrator && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching {
                    val effect = VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val attrs = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)
                        vib.vibrate(effect, attrs)
                    } else {
                        @Suppress("DEPRECATION")
                        vib.vibrate(effect, legacyAudioAttrs)
                    }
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

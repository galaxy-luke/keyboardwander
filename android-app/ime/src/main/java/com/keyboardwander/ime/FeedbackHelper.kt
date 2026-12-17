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
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Ultra-low-latency tactile haptics and system key-tap sound helper.
 *
 * Offloads Vibrator / AudioManager Binder IPCs to a high-priority daemon worker with burst
 * coalescing so rapid typing NEVER stalls the UI thread on system_server Binder contention.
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

    private val touchVibrationAttrs: VibrationAttributes? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)
        } else {
            null
        }

    // Cached VibrationEffect (rebuilt only when duration changes -> 0 allocations on hot path)
    @Volatile private var cachedMs: Long = -1L
    @Volatile private var cachedEffect: VibrationEffect? = null

    private val pendingSeq = AtomicInteger(0)
    private val feedbackExecutor: ExecutorService = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        LinkedBlockingQueue(),
        { r ->
            Thread(r, "fk-key-feedback").apply {
                isDaemon = true
                priority = Thread.MAX_PRIORITY
            }
        },
        ThreadPoolExecutor.DiscardPolicy(),
    )

    fun shutdown() {
        feedbackExecutor.shutdownNow()
    }

    private fun obtainEffect(ms: Long): VibrationEffect {
        val existing = cachedEffect
        if (existing != null && cachedMs == ms) return existing
        val created = VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)
        cachedMs = ms
        cachedEffect = created
        return created
    }

    fun triggerKeyFeedback(view: View, prefs: KeyboardWanderPrefs, action: KeyAction) {
        val doHaptic = prefs.hapticEnabled
        val doSound = prefs.keySoundEnabled && prefs.keySoundVolume > 0
        if (!doHaptic && !doSound) return

        val ms = if (doHaptic) prefs.hapticDurationMs.coerceIn(5, 40).toLong() else 0L
        val vib = vibrator
        val useDirectVib = doHaptic && vib != null && hasHardwareVibrator && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
        if (doHaptic && !useDirectVib) {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }

        if (!useDirectVib && !doSound) return

        val fx = if (doSound) {
            when (action) {
                KeyAction.BACKSPACE -> AudioManager.FX_KEYPRESS_DELETE
                KeyAction.SPACE -> AudioManager.FX_KEYPRESS_SPACEBAR
                KeyAction.ENTER -> AudioManager.FX_KEYPRESS_RETURN
                else -> AudioManager.FX_KEYPRESS_STANDARD
            }
        } else {
            -1
        }
        val vol = if (doSound) prefs.keySoundVolume.coerceIn(0, 100) / 100f else 0f
        val seq = pendingSeq.incrementAndGet()

        feedbackExecutor.execute {
            // Coalesce burst queue: if a newer key press already arrived, skip stale haptic/sound
            if (seq != pendingSeq.get()) return@execute
            if (useDirectVib) {
                runCatching {
                    val effect = obtainEffect(ms)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && touchVibrationAttrs != null) {
                        vib!!.vibrate(effect, touchVibrationAttrs)
                    } else {
                        @Suppress("DEPRECATION")
                        vib!!.vibrate(effect, legacyAudioAttrs)
                    }
                }
            }
            if (doSound) {
                val am = audioManager
                if (am != null) {
                    runCatching {
                        if (am.ringerMode == AudioManager.RINGER_MODE_NORMAL) {
                            am.playSoundEffect(fx, vol)
                        }
                    }
                }
            }
        }
    }
}

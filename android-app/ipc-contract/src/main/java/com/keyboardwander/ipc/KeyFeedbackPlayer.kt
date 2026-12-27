package com.keyboardwander.ipc

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Shared Direct-Boot-safe tactile haptic & synthesized mechanical sound player
 * used by both :ime (air-gapped) and :app-settings (preset/slider preview).
 *
 * Strictly zero network / telemetry / ad / billing / WebView / ML references (Gate 4C1 clean).
 */
class KeyFeedbackPlayer(context: Context) {

    private val appContext: Context = context.applicationContext ?: context
    private val deCacheDir: File = File(
        appContext.createDeviceProtectedStorageContext().cacheDir,
        "fk_keysounds_${KeySoundSynthesizer.SYNTH_CACHE_VERSION}",
    )

    private val audioManager: AudioManager? =
        runCatching { appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }.getOrNull()

    // Cached ringer mode updated via system broadcast -> ZERO AudioManager Binder IPC per keystroke
    @Volatile private var cachedRingerNormal: Boolean =
        runCatching { audioManager?.ringerMode == AudioManager.RINGER_MODE_NORMAL }.getOrDefault(false)
    @Volatile private var ringerReceiverRegistered: Boolean = false
    private val ringerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.RINGER_MODE_CHANGED_ACTION) {
                val mode = intent.getIntExtra(
                    AudioManager.EXTRA_RINGER_MODE,
                    audioManager?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL,
                )
                cachedRingerNormal = (mode == AudioManager.RINGER_MODE_NORMAL)
            }
        }
    }

    init {
        runCatching {
            val filter = IntentFilter(AudioManager.RINGER_MODE_CHANGED_ACTION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(ringerReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                appContext.registerReceiver(ringerReceiver, filter)
            }
            ringerReceiverRegistered = true
        }
    }

    private val vibrator: Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }.getOrNull()

    private val hasHardwareVibrator: Boolean = runCatching { vibrator?.hasVibrator() == true }.getOrDefault(false)
    private val hasAmplitudeControl: Boolean = runCatching {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && vibrator?.hasAmplitudeControl() == true
    }.getOrDefault(false)

    private val sonificationAudioAttrs: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val touchVibrationAttrs: VibrationAttributes? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)
        } else {
            null
        }

    // Cached VibrationEffect keyed by (ms, amp, waveMode) -> zero allocations on typing hot path
    @Volatile private var cachedMs: Long = -1L
    @Volatile private var cachedAmp: Int = -1
    @Volatile private var cachedWaveMode: Int = -1
    @Volatile private var cachedEffect: VibrationEffect? = null

    private class OneShotSoundSlot(
        val fileName: String,
        val synth: () -> ByteArray,
    ) {
        var soundId: Int = 0
        var ready: Boolean = false
        var pendingVol: Float = 0f
        var cachedFile: File? = null
    }

    // Lazy SoundPool state (never allocated when muted or SYSTEM sound profile is selected)
    private val soundLock = Any()
    private var soundPool: SoundPool? = null
    private var loadedProfile: Int = -1
    private val slotSoundIds = IntArray(KeySoundSynthesizer.SLOT_COUNT)
    private val slotReady = BooleanArray(KeySoundSynthesizer.SLOT_COUNT)
    private val alertSlot = OneShotSoundSlot("fk_invalid_alert.wav") {
        KeySoundSynthesizer.synthesizeInvalidAlertWav()
    }
    private val onboardingTapSlot = OneShotSoundSlot("onboarding_tap.wav") {
        KeySoundSynthesizer.synthesizeOnboardingTapWav()
    }
    private val onboardingCelebrateSlot = OneShotSoundSlot("onboarding_celebrate.wav") {
        KeySoundSynthesizer.synthesizeOnboardingCelebrateWav()
    }
    private val oneShotSlots = arrayOf(alertSlot, onboardingTapSlot, onboardingCelebrateSlot)
    private val cachedWavPaths = Array(5) { arrayOfNulls<File>(KeySoundSynthesizer.SLOT_COUNT) }
    @Volatile private var cacheDirEnsured: Boolean = false
    private var pendingPreviewProfile: Int = -1
    private var pendingPreviewSlot: Int = -1
    private var pendingPreviewVol: Float = 0f
    private var pendingPreviewRate: Float = 1f
    @Volatile private var isShutdown: Boolean = false

    private val jitterCounter = AtomicLong(0L)
    private val pendingHapticSeq = AtomicInteger(0)
    private val pendingSoundSeq = AtomicInteger(0)
    private val feedbackExecutor: ExecutorService = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        LinkedBlockingQueue(),
        { r ->
            Thread(r, "fk-key-feedback").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY
            }
        },
        ThreadPoolExecutor.DiscardPolicy(),
    )

    fun shutdown() {
        if (ringerReceiverRegistered) {
            runCatching { appContext.unregisterReceiver(ringerReceiver) }
            ringerReceiverRegistered = false
        }
        val poolToRelease: SoundPool?
        synchronized(soundLock) {
            isShutdown = true
            pendingPreviewProfile = -1
            pendingPreviewSlot = -1
            poolToRelease = soundPool
            soundPool = null
            loadedProfile = -1
            slotSoundIds.fill(0)
            slotReady.fill(false)
            for (slot in oneShotSlots) {
                slot.soundId = 0
                slot.ready = false
                slot.pendingVol = 0f
            }
        }
        feedbackExecutor.shutdownNow()
        // Release outside soundLock so UI onDestroy() never blocks on background synthesis/load
        if (poolToRelease != null) {
            runCatching { poolToRelease.release() }
        }
    }

    fun triggerKeyFeedback(
        view: View?,
        prefs: KeyboardWanderPrefs,
        slot: Int,
        suppressSound: Boolean = false,
    ) {
        val doHaptic = prefs.hapticEnabled
        val ringerMayBeNormal = !ringerReceiverRegistered || cachedRingerNormal
        val doSound = !suppressSound && prefs.keySoundEnabled && prefs.keySoundVolume > 0 && ringerMayBeNormal
        if (!doHaptic && !doSound) return

        val safeSlot = slot.coerceIn(0, KeySoundSynthesizer.SLOT_COUNT - 1)
        val ms = if (doHaptic) prefs.hapticDurationMs.coerceIn(5, 40).toLong() else 0L
        val ampPct = prefs.hapticAmplitudePercent.coerceIn(10, 100)
        val waveMode = prefs.hapticWaveformMode.coerceIn(0, 2)
        val vib = vibrator
        val useDirectVib = doHaptic && vib != null && hasHardwareVibrator && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
        if (doHaptic && !useDirectVib && view != null) {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
        if (!useDirectVib && !doSound) return

        val profile = prefs.keySoundProfile.coerceIn(0, 4)
        val vol = if (doSound) prefs.keySoundVolume.coerceIn(0, 100) / 100f else 0f
        val baseRate = prefs.keySoundPitchPercent.coerceIn(80, 125) / 100f
        val hSeq = if (useDirectVib) pendingHapticSeq.incrementAndGet() else 0
        val sSeq = if (doSound) pendingSoundSeq.incrementAndGet() else 0

        feedbackExecutor.execute {
            if (useDirectVib && hSeq == pendingHapticSeq.get()) {
                playHapticInternal(vib!!, ms, ampPct, waveMode)
            }
            if (doSound && sSeq == pendingSoundSeq.get()) {
                playSoundInternal(profile, safeSlot, vol, baseRate, applyJitter = true, allowPendingPreview = false)
            }
        }
    }

    fun previewHaptic(view: View?, prefs: KeyboardWanderPrefs) {
        val ms = prefs.hapticDurationMs.coerceIn(5, 40).toLong()
        val ampPct = prefs.hapticAmplitudePercent.coerceIn(10, 100)
        val waveMode = prefs.hapticWaveformMode.coerceIn(0, 2)
        val vib = vibrator
        val useDirectVib = vib != null && hasHardwareVibrator && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
        if (!useDirectVib) {
            view?.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            return
        }
        val seq = pendingHapticSeq.incrementAndGet()
        feedbackExecutor.execute {
            if (seq != pendingHapticSeq.get()) return@execute
            playHapticInternal(vib!!, ms, ampPct, waveMode)
        }
    }

    fun previewSound(prefs: KeyboardWanderPrefs, slot: Int = KeySoundSynthesizer.SLOT_STANDARD) {
        val vol = prefs.keySoundVolume.coerceIn(0, 100).let { if (it == 0) 50 else it } / 100f
        val profile = prefs.keySoundProfile.coerceIn(0, 4)
        val baseRate = prefs.keySoundPitchPercent.coerceIn(80, 125) / 100f
        val safeSlot = slot.coerceIn(0, KeySoundSynthesizer.SLOT_COUNT - 1)
        val seq = pendingSoundSeq.incrementAndGet()
        feedbackExecutor.execute {
            if (seq != pendingSoundSeq.get()) return@execute
            playSoundInternal(profile, safeSlot, vol, baseRate, applyJitter = false, allowPendingPreview = true)
        }
    }

    /**
     * Triggers distinct reject haptic and/or gentle muted alert tone when a completed Zhuyin
     * syllable has no valid Mandarin character. Each channel is independently gated by prefs.
     */
    fun triggerInvalidSyllableAlert(
        view: View?,
        prefs: KeyboardWanderPrefs,
        suppressSound: Boolean = false,
    ) {
        val doHaptic = prefs.zhuyinInvalidAlertHaptic
        val ringerMayBeNormal = !ringerReceiverRegistered || cachedRingerNormal
        val doSound = !suppressSound && prefs.zhuyinInvalidAlertSound && ringerMayBeNormal
        if (!doHaptic && !doSound) return

        val vib = vibrator
        val useDirectVib = doHaptic && vib != null && hasHardwareVibrator && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
        if (doHaptic && !useDirectVib && view != null) {
            val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                HapticFeedbackConstants.REJECT
            } else {
                HapticFeedbackConstants.LONG_PRESS
            }
            view.performHapticFeedback(constant)
        }
        if (!useDirectVib && !doSound) return

        val ampPct = prefs.hapticAmplitudePercent.coerceIn(35, 100)
        val alertVol = (prefs.keySoundVolume.coerceIn(35, 85) / 100f) * 0.78f
        if (useDirectVib) {
            // Invalidate any queued key-down tap runnable so it never overrides the reject buzz
            pendingHapticSeq.incrementAndGet()
        }
        feedbackExecutor.execute {
            if (useDirectVib) {
                playRejectHapticInternal(vib!!, ampPct)
            }
            if (doSound) {
                playOneShotSoundInternal(alertSlot, alertVol)
            }
        }
    }

    private fun playRejectHapticInternal(vib: Vibrator, ampPct: Int) {
        runCatching {
            val boostPct = (ampPct * 135 / 100).coerceIn(75, 100)
            val amp = if (hasAmplitudeControl) {
                ((boostPct * 255) / 100).coerceIn(190, 255)
            } else {
                VibrationEffect.DEFAULT_AMPLITUDE
            }
            val effect = if (hasAmplitudeControl) {
                VibrationEffect.createWaveform(
                    longArrayOf(0L, 30L, 45L, 42L),
                    intArrayOf(0, amp, 0, amp),
                    -1,
                )
            } else {
                VibrationEffect.createWaveform(longArrayOf(0L, 30L, 45L, 42L), -1)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && touchVibrationAttrs != null) {
                vib.vibrate(effect, touchVibrationAttrs)
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(effect, sonificationAudioAttrs)
            }
        }
    }

    /**
     * Plays a gentle synthesized UI chime for the post-install onboarding card wizard.
     * Strictly respects system ringer mode (silent/vibrate = silent) and the card mute toggle.
     */
    fun playOnboardingChime(celebrate: Boolean, muted: Boolean = false) {
        if (muted || isShutdown) return
        val ringerMayBeNormal = if (ringerReceiverRegistered) cachedRingerNormal else true
        if (!ringerMayBeNormal) return
        val vol = if (celebrate) 0.56f else 0.44f
        val slot = if (celebrate) onboardingCelebrateSlot else onboardingTapSlot
        feedbackExecutor.execute {
            playOneShotSoundInternal(slot, vol)
        }
    }

    private fun isRingerNormalNow(): Boolean {
        val am = audioManager ?: return false
        return if (ringerReceiverRegistered) {
            cachedRingerNormal
        } else {
            runCatching { am.ringerMode == AudioManager.RINGER_MODE_NORMAL }.getOrDefault(false)
                .also { cachedRingerNormal = it }
        }
    }

    private fun playOneShotSoundInternal(slot: OneShotSoundSlot, vol: Float) {
        if (!isRingerNormalNow()) return
        var fastPool: SoundPool? = null
        var fastId = 0
        synchronized(soundLock) {
            if (isShutdown) return
            val existing = soundPool
            if (existing != null && slot.ready && slot.soundId != 0) {
                fastPool = existing
                fastId = slot.soundId
            }
        }
        if (fastPool != null && fastId != 0) {
            runCatching { fastPool?.play(fastId, vol, vol, 1, 0, 1.0f) }
            return
        }

        val wavFile = ensureOneShotWavCached(slot) ?: return
        synchronized(soundLock) {
            if (isShutdown) return
            val pool = ensureSoundPoolCreatedLocked() ?: return
            if (slot.ready && slot.soundId != 0) {
                runCatching { pool.play(slot.soundId, vol, vol, 1, 0, 1.0f) }
            } else {
                slot.pendingVol = vol
                if (slot.soundId == 0) {
                    slot.soundId = runCatching { pool.load(wavFile.absolutePath, 1) }.getOrDefault(0)
                }
            }
        }
    }

    private fun ensureOneShotWavCached(slot: OneShotSoundSlot): File? {
        slot.cachedFile?.takeIf { it.isFile && it.length() > 44L }?.let { return it }
        if (!cacheDirEnsured) {
            runCatching { deCacheDir.mkdirs() }
            cacheDirEnsured = true
        }
        val target = File(deCacheDir, slot.fileName)
        if (target.isFile && target.length() > 44L) {
            slot.cachedFile = target
            return target
        }
        return runCatching {
            val wavBytes = slot.synth()
            val tmp = File(deCacheDir, "${slot.fileName}.${System.nanoTime()}.tmp")
            FileOutputStream(tmp).use { fos ->
                fos.write(wavBytes)
                fos.flush()
            }
            if (!tmp.renameTo(target)) {
                tmp.delete()
                if (target.isFile && target.length() > 44L) {
                    slot.cachedFile = target
                    return@runCatching target
                }
                return@runCatching null
            }
            slot.cachedFile = target
            target
        }.getOrNull()
    }

    private fun obtainEffect(ms: Long, ampPct: Int, waveMode: Int): VibrationEffect {
        val effectiveAmp = if (hasAmplitudeControl) {
            ((ampPct * 255) / 100).coerceIn(1, 255)
        } else {
            VibrationEffect.DEFAULT_AMPLITUDE
        }
        val existing = cachedEffect
        if (existing != null && cachedMs == ms && cachedAmp == effectiveAmp && cachedWaveMode == waveMode) {
            return existing
        }
        val created = when (waveMode) {
            KeyboardWanderPrefs.HAPTIC_WAVE_TACTILE_DUAL -> {
                val primaryMs = (ms * 60 / 100).coerceAtLeast(4L)
                val reboundMs = (ms * 35 / 100).coerceAtLeast(3L)
                if (hasAmplitudeControl) {
                    val reboundAmp = (effectiveAmp * 45 / 100).coerceAtLeast(1)
                    VibrationEffect.createWaveform(
                        longArrayOf(0L, primaryMs, 10L, reboundMs),
                        intArrayOf(0, effectiveAmp, 0, reboundAmp),
                        -1,
                    )
                } else {
                    VibrationEffect.createWaveform(longArrayOf(0L, primaryMs, 12L, reboundMs), -1)
                }
            }

            KeyboardWanderPrefs.HAPTIC_WAVE_SOFT -> {
                if (hasAmplitudeControl) {
                    val step1 = (ms * 30 / 100).coerceAtLeast(2L)
                    val step2 = (ms * 45 / 100).coerceAtLeast(3L)
                    val step3 = (ms - step1 - step2).coerceAtLeast(2L)
                    val a1 = (effectiveAmp * 45 / 100).coerceAtLeast(1)
                    val a3 = (effectiveAmp * 35 / 100).coerceAtLeast(1)
                    VibrationEffect.createWaveform(
                        longArrayOf(0L, step1, step2, step3),
                        intArrayOf(0, a1, effectiveAmp, a3),
                        -1,
                    )
                } else {
                    VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)
                }
            }

            else -> VibrationEffect.createOneShot(ms, effectiveAmp)
        }
        cachedMs = ms
        cachedAmp = effectiveAmp
        cachedWaveMode = waveMode
        cachedEffect = created
        return created
    }

    private fun playHapticInternal(vib: Vibrator, ms: Long, ampPct: Int, waveMode: Int) {
        runCatching {
            val effect = obtainEffect(ms, ampPct, waveMode)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && touchVibrationAttrs != null) {
                vib.vibrate(effect, touchVibrationAttrs)
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(effect, sonificationAudioAttrs)
            }
        }
    }

    private fun playSoundInternal(
        profile: Int,
        slot: Int,
        vol: Float,
        baseRate: Float,
        applyJitter: Boolean,
        allowPendingPreview: Boolean,
    ) {
        val am = audioManager ?: return
        val ringerNormal = if (ringerReceiverRegistered) {
            cachedRingerNormal
        } else {
            runCatching { am.ringerMode == AudioManager.RINGER_MODE_NORMAL }.getOrDefault(false)
                .also { cachedRingerNormal = it }
        }
        if (!ringerNormal) return

        if (!KeySoundSynthesizer.isSynthesizedProfile(profile)) {
            val fx = when (slot) {
                KeySoundSynthesizer.SLOT_DELETE -> AudioManager.FX_KEYPRESS_DELETE
                KeySoundSynthesizer.SLOT_SPACE -> AudioManager.FX_KEYPRESS_SPACEBAR
                KeySoundSynthesizer.SLOT_ENTER -> AudioManager.FX_KEYPRESS_RETURN
                else -> AudioManager.FX_KEYPRESS_STANDARD
            }
            runCatching { am.playSoundEffect(fx, vol) }
            return
        }

        val rate = if (applyJitter) {
            val c = jitterCounter.incrementAndGet()
            // Subtle deterministic +/-3% micro-jitter avoids robotic repetition during rapid typing
            val delta = ((c * 37L) % 7L - 3L) * 0.01f
            (baseRate + delta).coerceIn(0.5f, 2.0f)
        } else {
            baseRate.coerceIn(0.5f, 2.0f)
        }

        // Fast path: profile already loaded in SoundPool (zero synthesis, zero disk I/O)
        val fastPool: SoundPool?
        val fastSoundId: Int
        val needLoadProfile: Boolean
        synchronized(soundLock) {
            if (isShutdown) return
            val existing = soundPool
            if (existing != null && loadedProfile == profile) {
                if (slotReady[slot] && slotSoundIds[slot] != 0) {
                    fastPool = existing
                    fastSoundId = slotSoundIds[slot]
                    needLoadProfile = false
                } else {
                    if (allowPendingPreview) {
                        pendingPreviewProfile = profile
                        pendingPreviewSlot = slot
                        pendingPreviewVol = vol
                        pendingPreviewRate = rate
                    }
                    return
                }
            } else {
                fastPool = null
                fastSoundId = 0
                needLoadProfile = true
            }
        }
        if (!needLoadProfile) {
            runCatching { fastPool?.play(fastSoundId, vol, vol, 1, 0, rate) }
            return
        }

        // Synthesize & cache WAV files strictly OUTSIDE soundLock so shutdown()/UI never stalls
        val wavFiles = prepareProfileWavFiles(profile)
        synchronized(soundLock) {
            if (isShutdown) return
            val pool = ensureSoundPoolAndLoadLocked(profile, wavFiles) ?: return
            if (loadedProfile == profile && slotReady[slot] && slotSoundIds[slot] != 0) {
                val sid = slotSoundIds[slot]
                runCatching { pool.play(sid, vol, vol, 1, 0, rate) }
            } else if (allowPendingPreview) {
                pendingPreviewProfile = profile
                pendingPreviewSlot = slot
                pendingPreviewVol = vol
                pendingPreviewRate = rate
            }
        }
    }

    private fun prepareProfileWavFiles(profile: Int): Array<File?> {
        if (!cacheDirEnsured) {
            runCatching { deCacheDir.mkdirs() }
            cacheDirEnsured = true
        }
        val out = arrayOfNulls<File>(KeySoundSynthesizer.SLOT_COUNT)
        val profileIdx = profile.coerceIn(0, cachedWavPaths.size - 1)
        for (slot in 0 until KeySoundSynthesizer.SLOT_COUNT) {
            val cached = cachedWavPaths[profileIdx][slot]
            if (cached != null) {
                out[slot] = cached
            } else {
                val ensured = ensureWavCached(profile, slot)
                if (ensured != null) {
                    cachedWavPaths[profileIdx][slot] = ensured
                    out[slot] = ensured
                }
            }
        }
        return out
    }

    private fun ensureSoundPoolCreatedLocked(): SoundPool? {
        if (isShutdown) return null
        val existing = soundPool
        if (existing != null) return existing
        val created = runCatching {
            SoundPool.Builder()
                .setMaxStreams(6)
                .setAudioAttributes(sonificationAudioAttrs)
                .build()
                .also { spCreated ->
                    spCreated.setOnLoadCompleteListener { sp, sampleId, status ->
                        if (status != 0) return@setOnLoadCompleteListener
                        var fireVol = 0f
                        var fireRate = 1f
                        var shouldFire = false
                        synchronized(soundLock) {
                            if (isShutdown || sp !== soundPool) return@setOnLoadCompleteListener
                            val matchedOneShot = oneShotSlots.firstOrNull { it.soundId != 0 && it.soundId == sampleId }
                            if (matchedOneShot != null) {
                                matchedOneShot.ready = true
                                if (matchedOneShot.pendingVol > 0f) {
                                    shouldFire = true
                                    fireVol = matchedOneShot.pendingVol
                                    fireRate = 1.0f
                                    matchedOneShot.pendingVol = 0f
                                }
                            } else {
                                val idx = slotSoundIds.indexOf(sampleId)
                                if (idx >= 0) {
                                    slotReady[idx] = true
                                    if (pendingPreviewProfile == loadedProfile && pendingPreviewSlot == idx) {
                                        shouldFire = true
                                        fireVol = pendingPreviewVol
                                        fireRate = pendingPreviewRate
                                        pendingPreviewProfile = -1
                                        pendingPreviewSlot = -1
                                    }
                                }
                            }
                        }
                        if (shouldFire) {
                            val ringerNormal = if (ringerReceiverRegistered) {
                                cachedRingerNormal
                            } else {
                                runCatching { audioManager?.ringerMode == AudioManager.RINGER_MODE_NORMAL }
                                    .getOrDefault(false)
                            }
                            if (ringerNormal) {
                                runCatching { sp.play(sampleId, fireVol, fireVol, 1, 0, fireRate) }
                            }
                        }
                    }
                }
        }.getOrNull() ?: return null
        soundPool = created
        return created
    }

    private fun ensureSoundPoolAndLoadLocked(profile: Int, wavFiles: Array<File?>): SoundPool? {
        val pool = ensureSoundPoolCreatedLocked() ?: return null
        if (loadedProfile == profile) return pool

        // Unload previous profile slots so RAM stays <= ~200 KB
        for (i in 0 until KeySoundSynthesizer.SLOT_COUNT) {
            val oldId = slotSoundIds[i]
            if (oldId != 0) {
                runCatching { pool.unload(oldId) }
                slotSoundIds[i] = 0
            }
            slotReady[i] = false
        }
        loadedProfile = profile
        pendingPreviewProfile = -1
        pendingPreviewSlot = -1

        for (slot in 0 until KeySoundSynthesizer.SLOT_COUNT) {
            val wavFile = wavFiles[slot] ?: continue
            val id = runCatching { pool.load(wavFile.absolutePath, 1) }.getOrDefault(0)
            slotSoundIds[slot] = id
        }
        return pool
    }

    private fun ensureWavCached(profile: Int, slot: Int): File? {
        val target = File(deCacheDir, "p${profile}_s${slot}.wav")
        if (target.isFile && target.length() > 44L) return target
        return runCatching {
            val wavBytes = KeySoundSynthesizer.synthesizeWav(profile, slot)
            val tmp = File(deCacheDir, "p${profile}_s${slot}.${System.nanoTime()}.tmp")
            FileOutputStream(tmp).use { fos ->
                fos.write(wavBytes)
                fos.flush()
            }
            if (!tmp.renameTo(target)) {
                tmp.delete()
                if (target.isFile && target.length() > 44L) return@runCatching target
                return@runCatching null
            }
            target
        }.getOrNull()
    }
}

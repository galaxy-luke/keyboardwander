package com.keyboardwander.ipc

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Pure Kotlin procedural synthesizer for royalty-free mobile & mechanical keyboard tap sounds.
 * Zero android.* imports, zero copyrighted samples, deterministic PRNG per (profile, slot).
 */
object KeySoundSynthesizer {
    const val SLOT_STANDARD = 0
    const val SLOT_SPACE = 1
    const val SLOT_DELETE = 2
    const val SLOT_ENTER = 3
    const val SLOT_COUNT = 4

    const val SAMPLE_RATE = 44100
    const val SYNTH_CACHE_VERSION = "v1"

    fun isSynthesizedProfile(profile: Int): Boolean =
        profile in KeyboardWanderPrefs.SOUND_PROFILE_SOFT_TAP..KeyboardWanderPrefs.SOUND_PROFILE_MECH_BLUE

    fun synthesizeWav(profile: Int, slot: Int): ByteArray {
        val safeSlot = slot.coerceIn(0, SLOT_COUNT - 1)
        val pcm = when (profile) {
            KeyboardWanderPrefs.SOUND_PROFILE_SOFT_TAP -> synthesizeSoftTap(safeSlot)
            KeyboardWanderPrefs.SOUND_PROFILE_MECH_RED -> synthesizeMechRed(safeSlot)
            KeyboardWanderPrefs.SOUND_PROFILE_MECH_BROWN -> synthesizeMechBrown(safeSlot)
            KeyboardWanderPrefs.SOUND_PROFILE_MECH_BLUE -> synthesizeMechBlue(safeSlot)
            else -> synthesizeSoftTap(safeSlot)
        }
        return buildWav(pcm, SAMPLE_RATE)
    }

    /**
     * Royalty-free gentle two-step muted marimba reject tone (~62 ms) for invalid Zhuyin syllables.
     * Distinct from mechanical key taps while staying soft and non-intrusive.
     */
    fun synthesizeInvalidAlertWav(): ByteArray {
        val durationMs = 62
        val n = (SAMPLE_RATE * durationMs) / 1000
        val out = DoubleArray(n)
        var phase1 = 0.0
        var phase2 = 0.0
        val splitIdx = (SAMPLE_RATE * 28) / 1000
        for (i in 0 until n) {
            val t = i.toDouble() / SAMPLE_RATE
            val s1 = if (i < splitIdx) {
                phase1 += 2.0 * PI * 480.0 / SAMPLE_RATE
                (sin(phase1) * 0.72 + sin(phase1 * 2.0) * 0.14) * exp(-t * 95.0)
            } else {
                0.0
            }
            val t2 = t - 0.026
            val s2 = if (t2 >= 0.0) {
                phase2 += 2.0 * PI * 330.0 / SAMPLE_RATE
                (sin(phase2) * 0.80 + sin(phase2 * 2.0) * 0.12) * exp(-t2 * 85.0)
            } else {
                0.0
            }
            out[i] = s1 + s2
        }
        return buildWav(finalizePcm(out, peakGain = 0.62), SAMPLE_RATE)
    }

    /**
     * Royalty-free soft marimba card-tap chime (~48 ms) for the post-install onboarding wizard.
     */
    fun synthesizeOnboardingTapWav(): ByteArray {
        val durationMs = 48
        val n = (SAMPLE_RATE * durationMs) / 1000
        val out = DoubleArray(n)
        var phase = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / SAMPLE_RATE
            val env = (1.0 - exp(-t * 900.0)) * exp(-t * 82.0)
            phase += 2.0 * PI * 660.0 / SAMPLE_RATE
            out[i] = (sin(phase) * 0.84 + sin(phase * 2.0) * 0.16) * env
        }
        return buildWav(finalizePcm(out, peakGain = 0.50), SAMPLE_RATE)
    }

    /**
     * Royalty-free warm ascending C-major triad chime (~320 ms: C5 -> E5 -> G5)
     * played when the onboarding heart celebration card appears.
     */
    fun synthesizeOnboardingCelebrateWav(): ByteArray {
        val durationMs = 320
        val n = (SAMPLE_RATE * durationMs) / 1000
        val out = DoubleArray(n)
        val freqs = doubleArrayOf(523.25, 659.25, 783.99)
        val starts = doubleArrayOf(0.0, 0.082, 0.164)
        val decays = doubleArrayOf(18.0, 16.0, 12.5)
        for (i in 0 until n) {
            val t = i.toDouble() / SAMPLE_RATE
            var sum = 0.0
            for (k in freqs.indices) {
                val dt = t - starts[k]
                if (dt >= 0.0) {
                    val env = (1.0 - exp(-dt * 420.0)) * exp(-dt * decays[k])
                    val w = 2.0 * PI * freqs[k] * dt
                    sum += (sin(w) * 0.78 + sin(w * 2.0) * 0.18 + sin(w * 3.0) * 0.04) * env
                }
            }
            out[i] = sum * 0.58
        }
        return buildWav(finalizePcm(out, peakGain = 0.56), SAMPLE_RATE)
    }

    fun buildWav(pcm16: ShortArray, sampleRate: Int = SAMPLE_RATE): ByteArray {
        val dataSize = pcm16.size * 2
        val buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put('R'.code.toByte()).put('I'.code.toByte()).put('F'.code.toByte()).put('F'.code.toByte())
        buf.putInt(36 + dataSize)
        buf.put('W'.code.toByte()).put('A'.code.toByte()).put('V'.code.toByte()).put('E'.code.toByte())
        buf.put('f'.code.toByte()).put('m'.code.toByte()).put('t'.code.toByte()).put(' '.code.toByte())
        buf.putInt(16) // PCM chunk size
        buf.putShort(1) // PCM format
        buf.putShort(1) // mono
        buf.putInt(sampleRate)
        buf.putInt(sampleRate * 2) // byte rate
        buf.putShort(2) // block align
        buf.putShort(16) // bits per sample
        buf.put('d'.code.toByte()).put('a'.code.toByte()).put('t'.code.toByte()).put('a'.code.toByte())
        buf.putInt(dataSize)
        for (sample in pcm16) {
            buf.putShort(sample)
        }
        return buf.array()
    }

    private fun synthesizeSoftTap(slot: Int): ShortArray {
        val durationMs = when (slot) {
            SLOT_SPACE -> 30
            SLOT_DELETE -> 22
            SLOT_ENTER -> 28
            else -> 24
        }
        val fStart = when (slot) {
            SLOT_SPACE -> 260.0
            SLOT_DELETE -> 640.0
            SLOT_ENTER -> 320.0
            else -> 440.0
        }
        val fEnd = when (slot) {
            SLOT_SPACE -> 120.0
            SLOT_DELETE -> 260.0
            SLOT_ENTER -> 150.0
            else -> 180.0
        }
        val n = (SAMPLE_RATE * durationMs) / 1000
        val out = DoubleArray(n)
        var phase = 0.0
        val rng = DeterministicRng(1001L + slot * 97L)
        for (i in 0 until n) {
            val t = i.toDouble() / SAMPLE_RATE
            val progress = i.toDouble() / n
            val freq = fStart + (fEnd - fStart) * progress
            phase += 2.0 * PI * freq / SAMPLE_RATE
            val body = sin(phase) * exp(-t * 145.0) * 0.78
            val transient = rng.nextSigned() * exp(-t * 950.0) * 0.16
            out[i] = body + transient
        }
        return finalizePcm(out, peakGain = 0.80)
    }

    private fun synthesizeMechRed(slot: Int): ShortArray {
        // Linear Red switch: smooth deep PBT bottom-out "thock" with muted plastic top-tap
        val durationMs = when (slot) {
            SLOT_SPACE -> 44
            SLOT_DELETE -> 34
            SLOT_ENTER -> 40
            else -> 36
        }
        val bodyFreq = when (slot) {
            SLOT_SPACE -> 130.0
            SLOT_DELETE -> 230.0
            SLOT_ENTER -> 155.0
            else -> 195.0
        }
        val overtoneFreq = when (slot) {
            SLOT_SPACE -> 280.0
            SLOT_DELETE -> 520.0
            SLOT_ENTER -> 340.0
            else -> 420.0
        }
        val n = (SAMPLE_RATE * durationMs) / 1000
        val out = DoubleArray(n)
        val rng = DeterministicRng(2003L + slot * 131L)
        var lpState = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / SAMPLE_RATE
            val impact = sin(2.0 * PI * 950.0 * t) * exp(-t * 620.0) * 0.28
            val rawNoise = rng.nextSigned()
            lpState += 0.22 * (rawNoise - lpState)
            val noiseBurst = lpState * exp(-t * 420.0) * 0.34
            val thock = sin(2.0 * PI * bodyFreq * t) * exp(-t * 98.0) * 0.74
            val hollow = sin(2.0 * PI * overtoneFreq * t) * exp(-t * 165.0) * 0.22
            out[i] = thock + hollow + impact + noiseBurst
        }
        return finalizePcm(out, peakGain = 0.88)
    }

    private fun synthesizeMechBrown(slot: Int): ShortArray {
        // Tactile Brown switch: subtle early stem bump (t=0..4ms) + solid bottom-out thock (t=6ms)
        val durationMs = when (slot) {
            SLOT_SPACE -> 45
            SLOT_DELETE -> 36
            SLOT_ENTER -> 42
            else -> 38
        }
        val bumpFreq = when (slot) {
            SLOT_SPACE -> 920.0
            SLOT_DELETE -> 1320.0
            SLOT_ENTER -> 1040.0
            else -> 1150.0
        }
        val bodyFreq = when (slot) {
            SLOT_SPACE -> 165.0
            SLOT_DELETE -> 295.0
            SLOT_ENTER -> 195.0
            else -> 250.0
        }
        val n = (SAMPLE_RATE * durationMs) / 1000
        val out = DoubleArray(n)
        val rng = DeterministicRng(3007L + slot * 163L)
        var lpState = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / SAMPLE_RATE
            val rawNoise = rng.nextSigned()
            lpState += 0.35 * (rawNoise - lpState)
            val bump = (sin(2.0 * PI * bumpFreq * t) * 0.42 + lpState * 0.30) * exp(-t * 580.0)
            val tBottom = t - 0.006
            val bottom = if (tBottom >= 0.0) {
                val thock = sin(2.0 * PI * bodyFreq * tBottom) * exp(-tBottom * 115.0) * 0.78
                val knock = sin(2.0 * PI * (bodyFreq * 2.55) * tBottom) * exp(-tBottom * 240.0) * 0.24
                val grit = lpState * exp(-tBottom * 460.0) * 0.22
                thock + knock + grit
            } else {
                0.0
            }
            out[i] = bump + bottom
        }
        return finalizePcm(out, peakGain = 0.88)
    }

    private fun synthesizeMechBlue(slot: Int): ShortArray {
        // Clicky Blue switch: crisp metallic click-jacket double transient + bright bottom-out
        val durationMs = when (slot) {
            SLOT_SPACE -> 45
            SLOT_DELETE -> 38
            SLOT_ENTER -> 42
            else -> 40
        }
        val pitchMul = when (slot) {
            SLOT_SPACE -> 0.82
            SLOT_DELETE -> 1.14
            SLOT_ENTER -> 0.90
            else -> 1.0
        }
        val n = (SAMPLE_RATE * durationMs) / 1000
        val out = DoubleArray(n)
        val rng = DeterministicRng(4009L + slot * 197L)
        var prevNoise = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / SAMPLE_RATE
            val rawNoise = rng.nextSigned()
            val hpNoise = rawNoise - 0.65 * prevNoise
            prevNoise = rawNoise

            val clickEnv1 = exp(-t * 880.0)
            val click1 = (
                sin(2.0 * PI * 3100.0 * pitchMul * t) * 0.40 +
                    sin(2.0 * PI * 4400.0 * pitchMul * t) * 0.28 +
                    hpNoise * 0.34
                ) * clickEnv1

            val tClick2 = t - 0.0022
            val click2 = if (tClick2 >= 0.0) {
                (sin(2.0 * PI * 3650.0 * pitchMul * tClick2) * 0.24 + hpNoise * 0.22) * exp(-tClick2 * 960.0)
            } else {
                0.0
            }

            val tBottom = t - 0.008
            val bottom = if (tBottom >= 0.0) {
                (
                    sin(2.0 * PI * 290.0 * pitchMul * tBottom) * exp(-tBottom * 125.0) * 0.66 +
                        sin(2.0 * PI * 1400.0 * pitchMul * tBottom) * exp(-tBottom * 360.0) * 0.24 +
                        rawNoise * exp(-tBottom * 500.0) * 0.16
                    )
            } else {
                0.0
            }
            out[i] = click1 + click2 + bottom
        }
        return finalizePcm(out, peakGain = 0.86)
    }

    private fun finalizePcm(samples: DoubleArray, peakGain: Double): ShortArray {
        val n = samples.size
        if (n == 0) return ShortArray(0)
        // Remove DC offset
        var mean = 0.0
        for (v in samples) mean += v
        mean /= n

        val fadeInSamples = maxOf(1, (SAMPLE_RATE * 0.0008).toInt()) // 0.8 ms
        val fadeOutSamples = maxOf(1, (SAMPLE_RATE * 0.003).toInt()) // 3.0 ms

        var maxAbs = 0.0
        for (i in 0 until n) {
            var v = samples[i] - mean
            if (i < fadeInSamples) {
                v *= i.toDouble() / fadeInSamples
            }
            val rem = n - 1 - i
            if (rem < fadeOutSamples) {
                v *= rem.toDouble() / fadeOutSamples
            }
            samples[i] = v
            val a = if (v < 0.0) -v else v
            if (a > maxAbs) maxAbs = a
        }

        val scale = if (maxAbs > 1e-9) peakGain / maxAbs else 1.0
        val pcm = ShortArray(n)
        for (i in 0 until n) {
            val shaped = tanh(samples[i] * scale * 1.15) / tanh(1.15)
            val s = (shaped * 32000.0).toInt().coerceIn(-32000, 32000)
            pcm[i] = s.toShort()
        }
        return pcm
    }

    private class DeterministicRng(seed: Long) {
        private var state = seed

        fun nextSigned(): Double {
            state = state * 6364136223846793005L + 1442695040888963407L
            val bits = (state ushr 33).toInt()
            return (bits.toDouble() / Int.MAX_VALUE.toDouble()) * 2.0 - 1.0
        }
    }
}

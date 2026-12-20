package com.keyboardwander.ipc

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class KeySoundSynthesizerTest {

    @Test
    fun keySoundSynthesizer_containsZeroAndroidImports() {
        val candidates = listOf(
            File("src/main/java/com/keyboardwander/ipc/KeySoundSynthesizer.kt"),
            File("ipc-contract/src/main/java/com/keyboardwander/ipc/KeySoundSynthesizer.kt"),
            File("android-app/ipc-contract/src/main/java/com/keyboardwander/ipc/KeySoundSynthesizer.kt"),
        )
        val file = candidates.firstOrNull { it.isFile }
        assertTrue("KeySoundSynthesizer.kt not found", file != null)
        assertFalse(file!!.readText().contains("import android."))
    }

    @Test
    fun synthesizedProfiles_produceValidDistinctPcm16MonoWavs() {
        val profiles = listOf(
            KeyboardWanderPrefs.SOUND_PROFILE_SOFT_TAP,
            KeyboardWanderPrefs.SOUND_PROFILE_MECH_RED,
            KeyboardWanderPrefs.SOUND_PROFILE_MECH_BROWN,
            KeyboardWanderPrefs.SOUND_PROFILE_MECH_BLUE,
        )
        val standardWavs = ArrayList<ByteArray>(profiles.size)

        for (profile in profiles) {
            assertTrue(KeySoundSynthesizer.isSynthesizedProfile(profile))
            for (slot in 0 until KeySoundSynthesizer.SLOT_COUNT) {
                val wav = KeySoundSynthesizer.synthesizeWav(profile, slot)
                assertTrue("WAV too small: ${wav.size}", wav.size in 1500..6000)
                val bb = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
                assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
                assertEquals(wav.size - 8, bb.getInt(4))
                assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
                assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
                assertEquals(16, bb.getInt(16))
                assertEquals(1.toShort(), bb.getShort(20)) // PCM
                assertEquals(1.toShort(), bb.getShort(22)) // mono
                assertEquals(KeySoundSynthesizer.SAMPLE_RATE, bb.getInt(24))
                assertEquals(16.toShort(), bb.getShort(34))
                assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))
                val dataLen = bb.getInt(40)
                assertEquals(wav.size - 44, dataLen)
                assertTrue("dataLen must be even", dataLen % 2 == 0)

                // Verify deterministic output
                val wavAgain = KeySoundSynthesizer.synthesizeWav(profile, slot)
                assertArrayEquals(wav, wavAgain)

                // Verify audible non-clipped PCM amplitude and clean endpoints
                var maxAbs = 0
                val sampleCount = dataLen / 2
                for (i in 0 until sampleCount) {
                    val s = bb.getShort(44 + i * 2).toInt()
                    val a = if (s < 0) -s else s
                    if (a > maxAbs) maxAbs = a
                }
                assertTrue("Peak amplitude too low ($maxAbs) for p=$profile s=$slot", maxAbs > 10000)
                assertTrue("Peak amplitude too high ($maxAbs) for p=$profile s=$slot", maxAbs <= 32000)
                assertEquals(0.toShort(), bb.getShort(44))
                assertEquals(0.toShort(), bb.getShort(44 + (sampleCount - 1) * 2))

                if (slot == KeySoundSynthesizer.SLOT_STANDARD) {
                    standardWavs.add(wav)
                }
            }
        }

        assertFalse(KeySoundSynthesizer.isSynthesizedProfile(KeyboardWanderPrefs.SOUND_PROFILE_SYSTEM))

        // Verify all 4 switch profiles are acoustically distinct
        for (i in standardWavs.indices) {
            for (j in (i + 1) until standardWavs.size) {
                assertFalse("Profiles $i and $j produced identical WAVs", standardWavs[i].contentEquals(standardWavs[j]))
            }
        }
    }
}

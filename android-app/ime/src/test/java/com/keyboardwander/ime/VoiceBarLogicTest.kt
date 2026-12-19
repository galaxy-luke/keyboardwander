package com.keyboardwander.ime

import com.keyboardwander.ipc.VoiceAudioMeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceBarLogicTest {

    @Test
    fun listeningStatusTextRemainsFixedWithoutFlickering() {
        assertEquals("即時轉譯中", VoiceBarView.resolveListeningStatusText(flashText = null, silenceRemainingSec = -1))
        assertEquals("即時轉譯中", VoiceBarView.resolveListeningStatusText(flashText = null, silenceRemainingSec = 0))
        assertEquals("即時轉譯中", VoiceBarView.resolveListeningStatusText(flashText = null, silenceRemainingSec = 5))
        assertFalse(VoiceBarView.resolveListeningStatusText(null, -1).contains("收音轉譯"))

        assertEquals("（3 秒後自動關閉）", VoiceBarView.resolveListeningStatusText(null, 3))
        assertEquals("（2 秒後自動關閉）", VoiceBarView.resolveListeningStatusText(null, 2))
        assertEquals("（1 秒後自動關閉）", VoiceBarView.resolveListeningStatusText(null, 1))

        assertEquals(
            "已啟用 Whisper",
            VoiceBarView.resolveListeningStatusText(flashText = "已啟用 Whisper", silenceRemainingSec = 2),
        )
        assertEquals(
            "已啟用 Whisper",
            VoiceBarView.resolveListeningStatusText(flashText = "已啟用 Whisper", silenceRemainingSec = -1),
        )
    }

    @Test
    fun targetLevelStaysFlatWhenQuietAndExpandsOnSpeech() {
        val floor = VoiceAudioMeter.WAVE_QUIET_FLOOR_LEVEL
        assertEquals(0f, VoiceBarView.computeTargetLevel(0, speechDetected = false), 0.0001f)
        assertEquals(0f, VoiceBarView.computeTargetLevel(10, speechDetected = false), 0.0001f)
        assertEquals(0f, VoiceBarView.computeTargetLevel(floor - 1, speechDetected = false), 0.0001f)

        // Quiet-unflagged spikes at or above quiet floor gently ripple above the 0.16f deadzone.
        val gentleRipple = VoiceBarView.computeTargetLevel(floor, speechDetected = false)
        assertTrue("Expected gentle ripple >= 0.20f, got $gentleRipple", gentleRipple >= 0.20f)

        // Active speech ALWAYS clears the 0.16f deadzone even when device rmsdB reports low levels.
        val softDetected = VoiceBarView.computeTargetLevel(5, speechDetected = true)
        assertTrue("Expected soft active speech >= 0.46f, got $softDetected", softDetected >= 0.46f)

        val mid = VoiceBarView.computeTargetLevel(40, speechDetected = true)
        val loud = VoiceBarView.computeTargetLevel(80, speechDetected = true)
        val peak = VoiceBarView.computeTargetLevel(100, speechDetected = true)
        assertTrue("Expected mid > soft ($mid vs $softDetected)", mid > softDetected)
        assertTrue("Expected loud > mid ($loud vs $mid)", loud > mid)
        assertEquals(1.0f, peak, 0.0001f)
    }
}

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
        val threshold = VoiceAudioMeter.SYSTEM_RMS_LIVE_WAVE_LEVEL
        assertEquals(0f, VoiceBarView.computeTargetLevel(0, speechDetected = false), 0.0001f)
        assertEquals(0f, VoiceBarView.computeTargetLevel(10, speechDetected = false), 0.0001f)
        assertEquals(0f, VoiceBarView.computeTargetLevel(threshold - 1, speechDetected = false), 0.0001f)

        // Even with speechDetected = true, levels below live-wave threshold stay inside the 0.16f flat deadzone.
        val softDetected = VoiceBarView.computeTargetLevel(threshold - 1, speechDetected = true)
        assertTrue("Expected soft level below 0.16f deadzone, got $softDetected", softDetected < 0.16f)

        // At/above live-wave threshold with speechDetected = true, jumps to >= 0.36f and scales monotonically to 1.0f.
        val onset = VoiceBarView.computeTargetLevel(threshold, speechDetected = true)
        val mid = VoiceBarView.computeTargetLevel(30, speechDetected = true)
        val loud = VoiceBarView.computeTargetLevel(80, speechDetected = true)
        val peak = VoiceBarView.computeTargetLevel(100, speechDetected = true)
        assertTrue("Expected onset >= 0.36f, got $onset", onset >= 0.36f)
        assertTrue("Expected mid >= onset ($mid vs $onset)", mid >= onset)
        assertTrue("Expected loud > mid ($loud vs $mid)", loud > mid)
        assertEquals(1.0f, peak, 0.0001f)
    }
}

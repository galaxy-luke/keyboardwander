package com.keyboardwander.ime

import com.keyboardwander.ipc.KeyboardWanderPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PerfHudViewTest {

    @Test
    fun formatTwoLineHud_displaysImeAndOfflineAiMetricsWithoutTruncation() {
        val text = PerfHudView.formatTwoLineHud(
            dirtyMb = 87.6,
            gfxMb = 17.9,
            pssMb = 102.9,
            cpuPct = 16.1,
            voiceStateTag = "聆聽中",
            voiceEngineMode = KeyboardWanderPrefs.VOICE_FIRERED_CTC,
            voicePssKb = 1_003_520,
            voiceDirtyKb = 870_400,
            voiceTtftMs = 1716L,
            voiceRtfX100 = 20,
            voiceErrorCode = "",
            hasVoiceDiag = true,
        )
        val lines = text.split('\n')
        assertEquals(2, lines.size)
        assertEquals(":ime Dirty 87.6M (Gfx 17.9M · PSS 102.9M) │ CPU 16.1%", lines[0])
        assertEquals(":ai 旗艦·聆聽中 │ PSS 980M(D 850M) │ 1716ms 0.20×", lines[1])

        val twoPassText = PerfHudView.formatTwoLineHud(
            dirtyMb = 72.0,
            gfxMb = 14.0,
            pssMb = 92.0,
            cpuPct = 4.2,
            voiceStateTag = "聆聽中",
            voiceEngineMode = KeyboardWanderPrefs.VOICE_FIRERED_CTC,
            voicePssKb = 1_048_576,
            voiceDirtyKb = 911_360,
            voiceTtftMs = 820L,
            voiceRtfX100 = 18,
            voiceErrorCode = "",
            hasVoiceDiag = true,
            voiceTwoPass = true,
        )
        assertTrue(twoPassText.contains(":ai 快顯→旗艦·聆聽中 │ PSS 1024M(D 890M) │ 820ms 0.18×"))
    }

    @Test
    fun formatTwoLineHud_handlesEmptyAndErrorVoiceDiag() {
        val empty = PerfHudView.formatTwoLineHud(
            dirtyMb = 42.0,
            gfxMb = 8.5,
            pssMb = 55.2,
            cpuPct = 1.2,
            voiceStateTag = "待機",
            voiceEngineMode = 0,
            voicePssKb = 0,
            voiceDirtyKb = 0,
            voiceTtftMs = 0L,
            voiceRtfX100 = 0,
            voiceErrorCode = "",
            hasVoiceDiag = false,
        )
        assertTrue(empty.contains(":ai 語音:待機 │ 尚無離線語音數據"))
        assertEquals("串流", PerfHudView.voiceEngineShortLabel(KeyboardWanderPrefs.VOICE_STREAMING_ZH))

        val err = PerfHudView.formatTwoLineHud(
            dirtyMb = 81.0,
            gfxMb = 14.0,
            pssMb = 96.0,
            cpuPct = 5.0,
            voiceStateTag = "待機",
            voiceEngineMode = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
            voicePssKb = 409_600,
            voiceDirtyKb = 358_400,
            voiceTtftMs = 0L,
            voiceRtfX100 = 0,
            voiceErrorCode = "OOM",
            hasVoiceDiag = true,
        )
        assertTrue(err.contains(":ai 極速·待機 │ PSS 400M(D 350M) │ 異常[OOM]"))
    }
}

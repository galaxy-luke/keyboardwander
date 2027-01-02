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
        assertEquals(":ai 高階·聆聽中 │ PSS 980M(D 850M) │ 1716ms 0.20×", lines[1])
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
        assertEquals("輕量", PerfHudView.voiceEngineShortLabel(KeyboardWanderPrefs.VOICE_TINYASR))
        assertEquals("中階", PerfHudView.voiceEngineShortLabel(KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC))
        assertEquals("高階", PerfHudView.voiceEngineShortLabel(KeyboardWanderPrefs.VOICE_FIRERED_CTC))

        val err = PerfHudView.formatTwoLineHud(
            dirtyMb = 81.0,
            gfxMb = 14.0,
            pssMb = 96.0,
            cpuPct = 5.0,
            voiceStateTag = "待機",
            voiceEngineMode = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
            voicePssKb = 112_640,
            voiceDirtyKb = 87_040,
            voiceTtftMs = 0L,
            voiceRtfX100 = 0,
            voiceErrorCode = "OOM",
            hasVoiceDiag = true,
        )
        assertTrue(err.contains(":ai 中階·待機 │ PSS 110M(D 85M) │ 異常[OOM]"))

        val reclaimed = PerfHudView.formatTwoLineHud(
            dirtyMb = 41.8,
            gfxMb = 24.3,
            pssMb = 120.4,
            cpuPct = 5.2,
            voiceStateTag = "待機",
            voiceEngineMode = KeyboardWanderPrefs.VOICE_FIRERED_CTC,
            voicePssKb = 768_340,
            voiceDirtyKb = 181_860,
            voiceTtftMs = 0L,
            voiceRtfX100 = 0,
            voiceErrorCode = "",
            hasVoiceDiag = true,
            voiceUnloaded = true,
            voiceProcessAlive = false,
        )
        assertTrue(reclaimed.contains(":ai 高階·已釋放 │ 0M"))

        val withPixel = PerfHudView.formatTwoLineHud(
            dirtyMb = 44.0,
            gfxMb = 16.5,
            pssMb = 98.0,
            cpuPct = 2.5,
            voiceStateTag = "待機",
            voiceEngineMode = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
            voicePssKb = 0,
            voiceDirtyKb = 0,
            voiceTtftMs = 0L,
            voiceRtfX100 = 0,
            voiceErrorCode = "",
            hasVoiceDiag = false,
            pixel = PerfHudView.PixelHudSnapshot(
                visible = true,
                enabled = true,
                devUnlocked = true,
                durationMs = KeyboardWanderPrefs.PIXEL_BOARD_DURATION_PERSISTENT,
                stateCode = "persistent",
                loaded = true,
                itemCount = 6,
                enVariantCount = 1,
                totalFrames = 14,
                packBytes = 3_276L,
                triggerCount = 4L,
                frameDraws = 32L,
                avgDrawUs = 120L,
                maxDrawUs = 380L,
            ),
        )
        val pxLines = withPixel.split('\n')
        assertEquals(3, pxLines.size)
        assertEquals(":px 常駐中(常駐) │ 6組 3.2K │ 觸發4 格32 │ 120µs(max 380µs)", pxLines[2])
    }
}

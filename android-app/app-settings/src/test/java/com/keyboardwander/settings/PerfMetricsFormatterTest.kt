package com.keyboardwander.settings

import com.keyboardwander.ipc.KeyboardWanderPrefs
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PerfMetricsFormatterTest {

    @Test
    fun formatSummary_rendersFullImeAndVoiceNumbers() {
        val text = PerfMetricsFormatter.formatSummary(
            ime = ImePerfSnapshot(
                abi = 2,
                coldStartUs = 132,
                keystrokes = 42,
                p50Us = 320,
                p95Us = 1850,
                p99Us = 2400,
                mappedBytes = 25_704_336L,
                arenaPeak = 120L,
                openccLoaded = true,
                armorActive = false,
                userDbMode = 2,
                errors = 0,
                activePacks = 2,
                dictPatchLoaded = true,
                ngramLoaded = true,
                styleProfile = 2,
                ngramHitRatePermille = 625,
            ),
            voice = VoiceDiagSnapshot(
                engineMode = KeyboardWanderPrefs.VOICE_FIRERED_CTC,
                errorCode = "",
                diag = "",
                errors = 0,
                ttftMs = 1716,
                rtfX100 = 20,
                memPssKb = 1_048_576,
                memDirtyKb = 921_600,
            ),
            vaultMounted = true,
            vaultHwTier = "StrongBox",
        )
        assertTrue(text.contains("冷啟動：132 µs"))
        assertTrue(text.contains("累計按鍵：42 次"))
        assertTrue(text.contains("p50 320 / p95 1850 / p99 2400 µs"))
        assertTrue(text.contains("24.5 MB"))
        assertTrue(text.contains("詞包：2 個 · 熱修：已套用 · N-gram：已載入 (62.5%) · 風格：書面正式"))
        assertTrue(text.contains("SQLCipher 加密 (StrongBox)"))
        assertTrue(text.contains("旗艦 FireRedASR2-CTC"))
        assertTrue(text.contains("TTFT：1716 ms"))
        assertTrue(text.contains("RTF：0.20×"))
        assertTrue(text.contains("PSS 1024.0 MB · Dirty 900.0 MB"))
        assertTrue(text.contains("狀態：正常"))
    }

    @Test
    fun formatSummary_handlesEmptySnapshotsGracefully() {
        val text = PerfMetricsFormatter.formatSummary(
            ime = null,
            voice = null,
            vaultMounted = false,
            vaultHwTier = "BFU/Locked",
        )
        assertTrue(text.contains("尚未取得快照"))
        assertTrue(text.contains("尚無語音推論紀錄"))
        assertFalse(text.contains("null"))
    }

    @Test
    fun formatSummary_displaysVoiceErrorCodeAndDiag() {
        val text = PerfMetricsFormatter.formatSummary(
            ime = null,
            voice = VoiceDiagSnapshot(
                engineMode = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC,
                errorCode = "OOM",
                diag = "commit:OOM:OutOfMemoryError",
                errors = 2,
                ttftMs = 0,
                rtfX100 = 0,
            ),
            vaultMounted = true,
            vaultHwTier = "TEE",
        )
        assertTrue(text.contains("極速 Zipformer-CTC"))
        assertTrue(text.contains("異常 [OOM]（累計 2） · commit:OOM:OutOfMemoryError"))
    }

    @Test
    fun formatSummary_marksTwoPassFastPreviewWhenActive() {
        val text = PerfMetricsFormatter.formatSummary(
            ime = null,
            voice = VoiceDiagSnapshot(
                engineMode = KeyboardWanderPrefs.VOICE_FIRERED_CTC,
                errorCode = "",
                diag = "",
                errors = 0,
                ttftMs = 640,
                rtfX100 = 18,
                memPssKb = 1_048_576,
                memDirtyKb = 900_000,
                twoPass = true,
            ),
            vaultMounted = true,
            vaultHwTier = "StrongBox",
        )
        assertTrue(text.contains("旗艦 FireRedASR2-CTC（雙關：25MB 串流快顯 → 停頓單次精修）"))
    }
}

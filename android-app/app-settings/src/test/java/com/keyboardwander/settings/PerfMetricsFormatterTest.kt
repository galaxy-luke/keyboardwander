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
        assertTrue(text.contains("中階 Zipformer-CTC"))
        assertTrue(text.contains("異常 [OOM]（累計 2） · commit:OOM:OutOfMemoryError"))
    }

    @Test
    fun formatSummary_includesImeRuntimeAndPixelBoardDiagnostics() {
        val text = PerfMetricsFormatter.formatSummary(
            ime = null,
            voice = null,
            vaultMounted = true,
            vaultHwTier = "StrongBox",
            imeRuntime = ImeRuntimeDiagSnapshot(
                dirtyMbX10 = 421,
                peakDirtyMbX10 = 583,
                javaMbX10 = 148,
                nativeMbX10 = 109,
                gfxMbX10 = 164,
                pssMbX10 = 985,
                peakPssMbX10 = 1120,
                cpuPctX10 = 24,
                peakCpuPctX10 = 96,
            ),
            pixel = PixelDiagSnapshot(
                enabled = true,
                devUnlocked = true,
                durationMs = KeyboardWanderPrefs.PIXEL_BOARD_DURATION_PERSISTENT,
                state = "persistent",
                loaded = true,
                hasCustomPack = false,
                itemCount = 6,
                enVariantCount = 1,
                totalFrames = 14,
                packBytes = 3_276L,
                triggerCount = 5L,
                frameDraws = 40L,
                avgDrawUs = 115L,
                maxDrawUs = 340L,
            ),
        )
        assertTrue(text.contains("Dirty 42.1M (峰值 58.3M)（Java 14.8M · Native 10.9M · Gfx 16.4M）"))
        assertTrue(text.contains("CPU 2.4% (峰值 9.6%)"))
        assertTrue(text.contains("[像素白板 :px]"))
        assertTrue(text.contains("已啟用（常駐） · 即時：常駐中"))
        assertTrue(text.contains("6 組（英文寬版 1 組 · 14 影格 · 3.2 KB · 預設 6 款）"))
        assertTrue(text.contains("觸發 5 次 · 重繪 40 格 · 平均 115 µs（峰值 340 µs）"))
    }
}

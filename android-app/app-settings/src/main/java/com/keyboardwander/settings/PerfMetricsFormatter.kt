package com.keyboardwander.settings

import com.keyboardwander.ipc.KeyboardWanderPrefs
import java.util.Locale

internal data class ImePerfSnapshot(
    val abi: Int,
    val coldStartUs: Long,
    val keystrokes: Long,
    val p50Us: Long,
    val p95Us: Long,
    val p99Us: Long,
    val mappedBytes: Long,
    val arenaPeak: Long,
    val openccLoaded: Boolean,
    val armorActive: Boolean,
    val userDbMode: Int,
    val errors: Long,
    val activePacks: Int = 0,
    val dictPatchLoaded: Boolean = false,
    val ngramLoaded: Boolean = false,
    val styleProfile: Int = 0,
    val ngramHitRatePermille: Int = 0,
)

internal data class ImeRuntimeDiagSnapshot(
    val dirtyMbX10: Int = 0,
    val peakDirtyMbX10: Int = 0,
    val javaMbX10: Int = 0,
    val nativeMbX10: Int = 0,
    val gfxMbX10: Int = 0,
    val pssMbX10: Int = 0,
    val peakPssMbX10: Int = 0,
    val cpuPctX10: Int = 0,
    val peakCpuPctX10: Int = 0,
)

internal data class PixelDiagSnapshot(
    val enabled: Boolean = false,
    val devUnlocked: Boolean = false,
    val durationMs: Int = 0,
    val state: String = "idle",
    val loaded: Boolean = false,
    val hasCustomPack: Boolean = false,
    val itemCount: Int = 0,
    val enVariantCount: Int = 0,
    val totalFrames: Int = 0,
    val packBytes: Long = 0L,
    val triggerCount: Long = 0L,
    val frameDraws: Long = 0L,
    val lastDrawUs: Long = 0L,
    val avgDrawUs: Long = 0L,
    val maxDrawUs: Long = 0L,
)

internal data class VoiceDiagSnapshot(
    val engineMode: Int,
    val errorCode: String,
    val diag: String,
    val errors: Long,
    val ttftMs: Long,
    val rtfX100: Int,
    val memPssKb: Int = 0,
    val memDirtyKb: Int = 0,
)

/**
 * Pure-Kotlin formatter turning zero-PII numeric snapshots into a readable performance panel
 * inside Advanced Settings -> Zero-PII Debug section. Zero user text, zero PII.
 */
internal object PerfMetricsFormatter {

    fun voiceEngineLabel(mode: Int): String = when (mode) {
        KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC -> "中階 Zipformer-CTC"
        KeyboardWanderPrefs.VOICE_FIRERED_CTC -> "旗艦 FireRedASR2-CTC"
        KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM -> "Google 系統語音"
        else -> "未設定 ($mode)"
    }

    fun userDbModeLabel(mode: Int): String = when (mode) {
        0 -> "RAM 記憶體"
        1 -> "唯讀裝甲"
        2 -> "SQLCipher 加密"
        else -> "模式 $mode"
    }

    fun styleProfileLabel(style: Int): String = when (style) {
        1 -> "聊天口語"
        2 -> "書面正式"
        else -> "均衡"
    }

    fun pixelDurationLabel(ms: Int): String = when {
        ms == KeyboardWanderPrefs.PIXEL_BOARD_DURATION_PERSISTENT -> "常駐"
        ms <= 0 -> "依圖包預設"
        ms % 1000 == 0 -> "${ms / 1000} 秒"
        else -> String.format(Locale.US, "%.1f 秒", ms / 1000.0)
    }

    fun pixelStateLabel(state: String): String = when (state) {
        "persistent" -> "常駐中"
        "playing" -> "播放中"
        else -> "待機"
    }

    fun formatSummary(
        ime: ImePerfSnapshot?,
        voice: VoiceDiagSnapshot?,
        vaultMounted: Boolean,
        vaultHwTier: String,
        imeRuntime: ImeRuntimeDiagSnapshot? = null,
        pixel: PixelDiagSnapshot? = null,
    ): String {
        val sb = StringBuilder(384)
        sb.append("[鍵盤核心 :ime]\n")
        if (ime == null) {
            sb.append("尚未取得快照（喚出鍵盤打字並收起鍵盤後更新）\n")
        } else {
            val mappedMb = String.format(Locale.US, "%.1f MB", ime.mappedBytes / (1024.0 * 1024.0))
            val vaultTag = if (vaultMounted) "${userDbModeLabel(ime.userDbMode)} ($vaultHwTier)" else "未掛載 ($vaultHwTier)"
            sb.append("冷啟動：${ime.coldStartUs} µs · 累計按鍵：${ime.keystrokes} 次\n")
            sb.append("延遲：p50 ${ime.p50Us} / p95 ${ime.p95Us} / p99 ${ime.p99Us} µs\n")
            sb.append("詞庫 mmap：$mappedMb · Arena：${ime.arenaPeak} B · ABI v${ime.abi}\n")
            val ngramStr = if (ime.ngramLoaded) {
                if (ime.ngramHitRatePermille > 0) {
                    val pct = String.format(Locale.US, "%.1f%%", ime.ngramHitRatePermille / 10.0)
                    "已載入 ($pct)"
                } else {
                    "已載入"
                }
            } else {
                "未載入"
            }
            sb.append("詞包：${ime.activePacks} 個 · 熱修：${if (ime.dictPatchLoaded) "已套用" else "無"} · N-gram：$ngramStr · 風格：${styleProfileLabel(ime.styleProfile)}\n")
            sb.append("OpenCC：${if (ime.openccLoaded) "已載入" else "未載入"} · 裝甲：${if (ime.armorActive) "啟用" else "待機"} · 錯誤：${ime.errors}\n")
            sb.append("個人詞庫：$vaultTag\n")
        }
        if (imeRuntime != null && (imeRuntime.pssMbX10 > 0 || imeRuntime.dirtyMbX10 > 0)) {
            val heapSplit = if (imeRuntime.javaMbX10 > 0 || imeRuntime.nativeMbX10 > 0) {
                String.format(
                    Locale.US,
                    "（Java %.1fM · Native %.1fM · Gfx %.1fM）",
                    imeRuntime.javaMbX10 / 10.0,
                    imeRuntime.nativeMbX10 / 10.0,
                    imeRuntime.gfxMbX10 / 10.0,
                )
            } else {
                String.format(Locale.US, " · Gfx %.1fM", imeRuntime.gfxMbX10 / 10.0)
            }
            sb.append(
                String.format(
                    Locale.US,
                    "行程監測：Dirty %.1fM (峰值 %.1fM)%s · PSS %.1fM (峰值 %.1fM) · CPU %.1f%% (峰值 %.1f%%)\n",
                    imeRuntime.dirtyMbX10 / 10.0,
                    imeRuntime.peakDirtyMbX10 / 10.0,
                    heapSplit,
                    imeRuntime.pssMbX10 / 10.0,
                    imeRuntime.peakPssMbX10 / 10.0,
                    imeRuntime.cpuPctX10 / 10.0,
                    imeRuntime.peakCpuPctX10 / 10.0,
                ),
            )
        }

        if (pixel != null && pixel.devUnlocked) {
            sb.append("\n[像素白板 :px]\n")
            val modeTag = if (pixel.enabled) "已啟用（${pixelDurationLabel(pixel.durationMs)}）" else "已暫停"
            val packKb = String.format(Locale.US, "%.1f KB", pixel.packBytes / 1024.0)
            val customTag = if (pixel.hasCustomPack) "含自訂圖包" else "預設 6 款"
            sb.append("狀態：$modeTag · 即時：${pixelStateLabel(pixel.state)}\n")
            sb.append("圖包：${pixel.itemCount} 組（英文寬版 ${pixel.enVariantCount} 組 · ${pixel.totalFrames} 影格 · $packKb · $customTag）\n")
            sb.append("繪製效能：觸發 ${pixel.triggerCount} 次 · 重繪 ${pixel.frameDraws} 格 · 平均 ${pixel.avgDrawUs} µs（峰值 ${pixel.maxDrawUs} µs）\n")
        }

        sb.append("\n[離線語音 :offline_ai]\n")
        if (voice == null) {
            sb.append("尚無語音推論紀錄（啟用離線語音後自動更新）")
        } else {
            val rtfStr = String.format(Locale.US, "%.2f×", voice.rtfX100 / 100.0)
            sb.append("引擎：${voiceEngineLabel(voice.engineMode)}\n")
            sb.append("首字耗時 TTFT：${voice.ttftMs} ms · 即時倍速 RTF：$rtfStr\n")
            if (voice.memPssKb > 0 || voice.memDirtyKb > 0) {
                val pssMb = String.format(Locale.US, "%.1f MB", voice.memPssKb / 1024.0)
                val dirtyMb = String.format(Locale.US, "%.1f MB", voice.memDirtyKb / 1024.0)
                sb.append("行程記憶體：PSS $pssMb · Dirty $dirtyMb\n")
            }
            val statusStr = if (voice.errorCode.isBlank() || voice.errorCode.equals("NONE", ignoreCase = true)) {
                "正常（累計錯誤 ${voice.errors}）"
            } else {
                val detail = voice.diag.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                "異常 [${voice.errorCode}]（累計 ${voice.errors}）$detail"
            }
            sb.append("狀態：$statusStr")
        }
        return sb.toString()
    }
}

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

internal data class VoiceDiagSnapshot(
    val engineMode: Int,
    val errorCode: String,
    val diag: String,
    val errors: Long,
    val ttftMs: Long,
    val rtfX100: Int,
    val memPssKb: Int = 0,
    val memDirtyKb: Int = 0,
    val twoPass: Boolean = false,
)

/**
 * Pure-Kotlin formatter turning zero-PII numeric snapshots into a readable performance panel
 * inside Advanced Settings -> Zero-PII Debug section. Zero user text, zero PII.
 */
internal object PerfMetricsFormatter {

    fun voiceEngineLabel(mode: Int): String = when (mode) {
        KeyboardWanderPrefs.VOICE_STREAMING_ZH -> "串流 Streaming Zipformer"
        KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC -> "極速 Zipformer-CTC"
        KeyboardWanderPrefs.VOICE_WHISPER_SMALL -> "標點 Whisper-small"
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

    fun formatSummary(
        ime: ImePerfSnapshot?,
        voice: VoiceDiagSnapshot?,
        vaultMounted: Boolean,
        vaultHwTier: String,
    ): String {
        val sb = StringBuilder(256)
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

        sb.append("\n[離線語音 :offline_ai]\n")
        if (voice == null) {
            sb.append("尚無語音推論紀錄（啟用離線語音後自動更新）")
        } else {
            val rtfStr = String.format(Locale.US, "%.2f×", voice.rtfX100 / 100.0)
            val twoPassSuffix = if (voice.twoPass &&
                voice.engineMode != KeyboardWanderPrefs.VOICE_STREAMING_ZH &&
                voice.engineMode != KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM
            ) {
                "（雙關：25MB 串流快顯 → 停頓單次精修）"
            } else {
                ""
            }
            sb.append("引擎：${voiceEngineLabel(voice.engineMode)}$twoPassSuffix\n")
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

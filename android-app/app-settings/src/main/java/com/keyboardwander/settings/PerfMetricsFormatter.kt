package com.keyboardwander.settings

import com.keyboardwander.ipc.AppI18n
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
        KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC -> AppI18n.t("perf.voice.xasr", "中階 X-ASR 中英")
        KeyboardWanderPrefs.VOICE_FIRERED_CTC -> AppI18n.t("perf.voice.qwen", "旗艦 Qwen3-ASR")
        KeyboardWanderPrefs.VOICE_TINYASR -> AppI18n.t("perf.voice.tinyasr", "輕量 TinyASR 多語")
        KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM -> AppI18n.t("perf.voice.sys", "Google 系統語音")
        else -> AppI18n.tf("perf.voice.unknown", "未設定 ({mode})", "mode" to mode)
    }

    fun userDbModeLabel(mode: Int): String = when (mode) {
        0 -> AppI18n.t("perf.db.ram", "RAM 記憶體")
        1 -> AppI18n.t("perf.db.ro_armor", "唯讀裝甲")
        2 -> AppI18n.t("perf.db.sqlcipher", "SQLCipher 加密")
        else -> AppI18n.tf("perf.db.mode", "模式 {mode}", "mode" to mode)
    }

    fun styleProfileLabel(style: Int): String = when (style) {
        1 -> AppI18n.t("perf.style.chat", "聊天口語")
        2 -> AppI18n.t("perf.style.formal", "書面正式")
        else -> AppI18n.t("perf.style.balanced", "均衡")
    }

    fun pixelDurationLabel(ms: Int): String = when {
        ms == KeyboardWanderPrefs.PIXEL_BOARD_DURATION_PERSISTENT -> "常駐"
        ms <= 0 -> "播完停 1 秒"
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
        sb.append(AppI18n.t("perf.hdr.ime", "[鍵盤核心 :ime]")).append('\n')
        if (ime == null) {
            sb.append(AppI18n.t("perf.ime.empty", "尚未取得快照（喚出鍵盤打字並收起鍵盤後更新）")).append('\n')
        } else {
            val mappedMb = String.format(Locale.US, "%.1f MB", ime.mappedBytes / (1024.0 * 1024.0))
            val vaultTag = if (vaultMounted) {
                "${userDbModeLabel(ime.userDbMode)} ($vaultHwTier)"
            } else {
                AppI18n.tf("perf.db.unmounted", "未掛載 ({tier})", "tier" to vaultHwTier)
            }
            sb.append(AppI18n.tf("perf.ime.cold_keys", "冷啟動：{cold} µs · 累計按鍵：{keys} 次", "cold" to ime.coldStartUs, "keys" to ime.keystrokes)).append('\n')
            sb.append(AppI18n.tf("perf.ime.latency", "延遲：p50 {p50} / p95 {p95} / p99 {p99} µs", "p50" to ime.p50Us, "p95" to ime.p95Us, "p99" to ime.p99Us)).append('\n')
            sb.append(AppI18n.tf("perf.ime.mmap", "詞庫 mmap：{mb} · Arena：{arena} B · ABI v{abi}", "mb" to mappedMb, "arena" to ime.arenaPeak, "abi" to ime.abi)).append('\n')
            val ngramStr = if (ime.ngramLoaded) {
                if (ime.ngramHitRatePermille > 0) {
                    val pct = String.format(Locale.US, "%.1f%%", ime.ngramHitRatePermille / 10.0)
                    AppI18n.tf("perf.state.loaded_pct", "已載入 ({pct})", "pct" to pct)
                } else {
                    AppI18n.t("perf.state.loaded", "已載入")
                }
            } else {
                AppI18n.t("perf.state.not_loaded", "未載入")
            }
            val patchStr = if (ime.dictPatchLoaded) AppI18n.t("perf.state.applied", "已套用") else AppI18n.t("perf.state.none", "無")
            sb.append(
                AppI18n.tf(
                    "perf.ime.packs",
                    "詞包：{packs} 個 · 熱修：{patch} · N-gram：{ngram} · 風格：{style}",
                    "packs" to ime.activePacks,
                    "patch" to patchStr,
                    "ngram" to ngramStr,
                    "style" to styleProfileLabel(ime.styleProfile),
                ),
            ).append('\n')
            val openccStr = if (ime.openccLoaded) AppI18n.t("perf.state.loaded", "已載入") else AppI18n.t("perf.state.not_loaded", "未載入")
            val armorStr = if (ime.armorActive) AppI18n.t("perf.state.active", "啟用") else AppI18n.t("perf.state.standby", "待機")
            sb.append(
                AppI18n.tf(
                    "perf.ime.flags",
                    "OpenCC：{opencc} · 裝甲：{armor} · 錯誤：{errors}",
                    "opencc" to openccStr,
                    "armor" to armorStr,
                    "errors" to ime.errors,
                ),
            ).append('\n')
            sb.append(AppI18n.tf("perf.ime.vault", "個人詞庫：{tag}", "tag" to vaultTag)).append('\n')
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
                AppI18n.tf(
                    "perf.ime.runtime",
                    "行程監測：Dirty {dirty}M (峰值 {pdirty}M){split} · PSS {pss}M (峰值 {ppss}M) · CPU {cpu}% (峰值 {pcpu}%)",
                    "dirty" to String.format(Locale.US, "%.1f", imeRuntime.dirtyMbX10 / 10.0),
                    "pdirty" to String.format(Locale.US, "%.1f", imeRuntime.peakDirtyMbX10 / 10.0),
                    "split" to heapSplit,
                    "pss" to String.format(Locale.US, "%.1f", imeRuntime.pssMbX10 / 10.0),
                    "ppss" to String.format(Locale.US, "%.1f", imeRuntime.peakPssMbX10 / 10.0),
                    "cpu" to String.format(Locale.US, "%.1f", imeRuntime.cpuPctX10 / 10.0),
                    "pcpu" to String.format(Locale.US, "%.1f", imeRuntime.peakCpuPctX10 / 10.0),
                ),
            ).append('\n')
        }

        if (pixel != null && pixel.devUnlocked) {
            sb.append("\n[像素白板 :px]\n")
            val modeTag = if (pixel.enabled) "已啟用（${pixelDurationLabel(pixel.durationMs)}）" else "已暫停"
            val packKb = String.format(Locale.US, "%.1f KB", pixel.packBytes / 1024.0)
            val customTag = if (pixel.hasCustomPack) "含自訂圖包" else "內建安全包"
            sb.append("狀態：$modeTag · 即時：${pixelStateLabel(pixel.state)}\n")
            sb.append("圖包：${pixel.itemCount} 組（英文寬版 ${pixel.enVariantCount} 組 · ${pixel.totalFrames} 影格 · $packKb · $customTag）\n")
            sb.append("繪製效能：觸發 ${pixel.triggerCount} 次 · 重繪 ${pixel.frameDraws} 格 · 平均 ${pixel.avgDrawUs} µs（峰值 ${pixel.maxDrawUs} µs）\n")
        }

        sb.append('\n').append(AppI18n.t("perf.hdr.voice", "[離線語音 :offline_ai]")).append('\n')
        if (voice == null) {
            sb.append(AppI18n.t("perf.voice.empty", "尚無語音推論紀錄（啟用離線語音後自動更新）"))
        } else {
            val rtfStr = String.format(Locale.US, "%.2f×", voice.rtfX100 / 100.0)
            sb.append(AppI18n.tf("perf.voice.engine", "引擎：{engine}", "engine" to voiceEngineLabel(voice.engineMode))).append('\n')
            sb.append(AppI18n.tf("perf.voice.ttft", "首字耗時 TTFT：{ttft} ms · 即時倍速 RTF：{rtf}", "ttft" to voice.ttftMs, "rtf" to rtfStr)).append('\n')
            if (voice.memPssKb > 0 || voice.memDirtyKb > 0) {
                val pssMb = String.format(Locale.US, "%.1f MB", voice.memPssKb / 1024.0)
                val dirtyMb = String.format(Locale.US, "%.1f MB", voice.memDirtyKb / 1024.0)
                sb.append(AppI18n.tf("perf.voice.mem", "行程記憶體：PSS {pss} · Dirty {dirty}", "pss" to pssMb, "dirty" to dirtyMb)).append('\n')
            }
            val statusStr = if (voice.errorCode.isBlank() || voice.errorCode.equals("NONE", ignoreCase = true)) {
                AppI18n.tf("perf.voice.ok", "正常（累計錯誤 {errors}）", "errors" to voice.errors)
            } else {
                val detail = voice.diag.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                AppI18n.tf("perf.voice.err", "異常 [{code}]（累計 {errors}）{detail}", "code" to voice.errorCode, "errors" to voice.errors, "detail" to detail)
            }
            sb.append(AppI18n.tf("perf.voice.status", "狀態：{status}", "status" to statusStr))
        }
        return sb.toString()
    }
}

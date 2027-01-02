package com.keyboardwander.ime

import android.app.ActivityManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.TextView
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.KeyboardWanderPrefs
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Zero-network, zero-UI-jank live 2-to-3-line Performance HUD sitting above the keyboard:
 *  - Line 1: :ime process Dirty / Gfx / PSS memory + CPU %
 *  - Line 2: :offline_ai voice state, engine, PSS / Dirty memory, TTFT & RTF (from zero-PII voice_diag)
 *  - Line 3 (shown when Pixel Board is unlocked & enabled): :px state, pack size, triggers/draws & µs cost
 * All kernel & file sampling executes on a dedicated lazy background HandlerThread so the main UI
 * thread never stalls during typing. Also persists zero-PII numeric snapshots for the Diagnostic Log.
 */
class PerfHudView(context: Context) : TextView(context) {

    data class PixelHudSnapshot(
        val visible: Boolean = false,
        val enabled: Boolean = false,
        val devUnlocked: Boolean = false,
        val durationMs: Int = 0,
        val stateCode: String = "idle", // "idle" | "playing" | "persistent"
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
    ) {
        fun toDiagJson(): String = JSONObject().apply {
            put("enabled", enabled)
            put("dev_unlocked", devUnlocked)
            put("duration_ms", durationMs)
            put("state", stateCode)
            put("loaded", loaded)
            put("has_custom_pack", hasCustomPack)
            put("item_count", itemCount)
            put("en_variant_count", enVariantCount)
            put("total_frames", totalFrames)
            put("pack_bytes", packBytes)
            put("trigger_count", triggerCount)
            put("frame_draws", frameDraws)
            put("last_draw_us", lastDrawUs)
            put("avg_draw_us", avgDrawUs)
            put("max_draw_us", maxDrawUs)
            put("ts_epoch_s", System.currentTimeMillis() / 1000L)
        }.toString()
    }

    companion object {
        internal const val DIRTY_WARN_MB = 80.0
        internal const val DIRTY_HIGH_MB = 120.0

        internal fun voiceEngineShortLabel(mode: Int): String = when (mode) {
            KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC -> AppI18n.t("hud.voice.eng_mid", "中階")
            KeyboardWanderPrefs.VOICE_FIRERED_CTC -> AppI18n.t("hud.voice.eng_flagship", "旗艦")
            KeyboardWanderPrefs.VOICE_TINYASR -> AppI18n.t("hud.voice.eng_tinyasr", "多語")
            KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM -> "Google"
            else -> AppI18n.t("hud.voice.eng_default", "語音")
        }

        internal fun localizedVoiceState(tag: String): String = when (tag) {
            "載入中" -> AppI18n.t("hud.voice.loading", "載入中")
            "聆聽中" -> AppI18n.t("hud.voice.listening", "聆聽中")
            "轉寫中" -> AppI18n.t("hud.voice.transcribing", "轉寫中")
            "已暫停" -> AppI18n.t("hud.voice.paused", "已暫停")
            "待機" -> AppI18n.t("hud.voice.idle", "待機")
            else -> tag
        }

        internal fun formatPixelDurationShort(durationMs: Int): String = when {
            durationMs == KeyboardWanderPrefs.PIXEL_BOARD_DURATION_PERSISTENT -> "常駐"
            durationMs <= 0 -> "停1s關"
            durationMs % 1000 == 0 -> "${durationMs / 1000}s"
            else -> String.format(Locale.US, "%.1fs", durationMs / 1000.0)
        }

        internal fun formatPixelLine(px: PixelHudSnapshot): String {
            val stateLabel = when (px.stateCode) {
                "persistent" -> "常駐中"
                "playing" -> "播放中"
                else -> "待機"
            }
            val durTag = formatPixelDurationShort(px.durationMs)
            val kbStr = String.format(Locale.US, "%.1fK", px.packBytes / 1024.0)
            val drawStr = if (px.maxDrawUs > 0L) {
                "${px.avgDrawUs}µs(max ${px.maxDrawUs}µs)"
            } else {
                "${px.avgDrawUs}µs"
            }
            return ":px $stateLabel($durTag) │ ${px.itemCount}組 $kbStr │ 觸發${px.triggerCount} 格${px.frameDraws} │ $drawStr"
        }

        internal fun formatTwoLineHud(
            dirtyMb: Double,
            gfxMb: Double,
            pssMb: Double,
            cpuPct: Double,
            voiceStateTag: String,
            voiceEngineMode: Int,
            voicePssKb: Int,
            voiceDirtyKb: Int,
            voiceTtftMs: Long,
            voiceRtfX100: Int,
            voiceErrorCode: String,
            hasVoiceDiag: Boolean,
            voiceUnloaded: Boolean = false,
            voiceProcessAlive: Boolean = true,
            pixel: PixelHudSnapshot? = null,
        ): String {
            val line1 = String.format(
                Locale.US,
                ":ime Dirty %.1fM (Gfx %.1fM · PSS %.1fM) │ CPU %.1f%%",
                dirtyMb,
                gfxMb,
                pssMb,
                cpuPct,
            )
            val line2 = if (!hasVoiceDiag) {
                ":ai ${AppI18n.t("hud.voice.eng_default", "語音")}:${localizedVoiceState(voiceStateTag)} │ ${AppI18n.t("hud.voice.no_data", "尚無離線語音數據")}"
            } else {
                val eng = voiceEngineShortLabel(voiceEngineMode)
                val idleUnloaded = voiceUnloaded && voiceStateTag == "待機"
                val displayState = when {
                    idleUnloaded && !voiceProcessAlive -> AppI18n.t("hud.voice.released", "已釋放")
                    idleUnloaded -> AppI18n.t("hud.voice.unloaded", "已卸載")
                    else -> localizedVoiceState(voiceStateTag)
                }
                val sb = StringBuilder(64)
                sb.append(":ai ").append(eng).append('·').append(displayState)
                if (idleUnloaded && !voiceProcessAlive) {
                    sb.append(" │ 0M")
                } else if (voicePssKb > 0 || voiceDirtyKb > 0) {
                    val vPssM = voicePssKb / 1024.0
                    val vDirtyM = voiceDirtyKb / 1024.0
                    sb.append(String.format(Locale.US, " │ PSS %.0fM(D %.0fM)", vPssM, vDirtyM))
                }
                if (voiceErrorCode.isNotBlank() && !voiceErrorCode.equals("NONE", ignoreCase = true)) {
                    sb.append(" │ ").append(AppI18n.t("hud.voice.error_prefix", "異常")).append('[').append(voiceErrorCode).append(']')
                } else if (voiceTtftMs > 0L) {
                    sb.append(String.format(Locale.US, " │ %dms %.2f×", voiceTtftMs, voiceRtfX100 / 100.0))
                }
                sb.toString()
            }
            return if (pixel != null && pixel.visible) {
                "$line1\n$line2\n${formatPixelLine(pixel)}"
            } else {
                "$line1\n$line2"
            }
        }
    }

    private val uiHandler = Handler(Looper.getMainLooper())
    private val clkTck = runCatching { Os.sysconf(OsConstants._SC_CLK_TCK) }.getOrDefault(100L).coerceAtLeast(1L)

    private val colorGood = Color.parseColor("#81C784")
    private val colorWarn = Color.parseColor("#FFD54F")
    private val colorHigh = Color.parseColor("#EF5350")

    private var bgThread: HandlerThread? = null
    private var bgHandler: Handler? = null

    @Volatile private var monitoring = false
    @Volatile private var hostWindowVisible = true
    @Volatile private var voiceStateTag = "待機"
    @Volatile var pixelSnapshotProvider: (() -> PixelHudSnapshot)? = null

    // Accessed strictly on bgThread (or snapshotted via volatile copies for flush)
    private val memInfo = Debug.MemoryInfo()
    private var lastCpuTicks = -1L
    private var lastWallMs = 0L
    private var lastFormatted = ""
    private var sampleSeq = 0
    @Volatile private var lastDirtyMb = 0.0
    @Volatile private var peakDirtyMb = 0.0
    @Volatile private var lastJavaMb = 0.0
    @Volatile private var lastNativeMb = 0.0
    @Volatile private var lastGfxMb = 0.0
    @Volatile private var lastPssMb = 0.0
    @Volatile private var peakPssMb = 0.0
    @Volatile private var lastCpuPct = 0.0
    @Volatile private var peakCpuPct = 0.0

    private val bgSampler = object : Runnable {
        override fun run() {
            if (!monitoring) return
            if (hostWindowVisible) {
                sampleOnBackgroundThread()
            }
            bgHandler?.postDelayed(this, 3000L)
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        hostWindowVisible = (visibility == View.VISIBLE)
    }

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    init {
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(Color.parseColor("#0B0E14"))
        setTextColor(colorGood)
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9.5f)
        typeface = Typeface.MONOSPACE
        includeFontPadding = false
        setLineSpacing(dp(2f).toFloat(), 1f)
        minLines = 2
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(8f), dp(3f), dp(8f), dp(3f))
        visibility = View.GONE
    }

    fun setVoiceStateTag(tag: String) {
        voiceStateTag = tag
    }

    fun refreshIfMonitoring() {
        if (!monitoring) return
        bgHandler?.post { sampleOnBackgroundThread(forcePersist = false) }
    }

    fun refreshLocalizedTexts() {
        lastFormatted = ""
        refreshIfMonitoring()
    }

    fun buildImeRuntimeDiagJson(): String = JSONObject().apply {
        put("dirty_mb_x10", kotlin.math.round(lastDirtyMb * 10.0).toInt())
        put("peak_dirty_mb_x10", kotlin.math.round(peakDirtyMb * 10.0).toInt())
        put("java_mb_x10", kotlin.math.round(lastJavaMb * 10.0).toInt())
        put("native_mb_x10", kotlin.math.round(lastNativeMb * 10.0).toInt())
        put("gfx_mb_x10", kotlin.math.round(lastGfxMb * 10.0).toInt())
        put("pss_mb_x10", kotlin.math.round(lastPssMb * 10.0).toInt())
        put("peak_pss_mb_x10", kotlin.math.round(peakPssMb * 10.0).toInt())
        put("cpu_pct_x10", kotlin.math.round(lastCpuPct * 10.0).toInt())
        put("peak_cpu_pct_x10", kotlin.math.round(peakCpuPct * 10.0).toInt())
        put("ts_epoch_s", System.currentTimeMillis() / 1000L)
    }.toString()

    fun persistSnapshotsBlocking() {
        if (lastPssMb == 0.0 && lastDirtyMb == 0.0) {
            // Ensure default users (with Perf HUD off) still get complete :ime RAM metrics in Zero-PII Debug JSON.
            val oneShotMem = Debug.MemoryInfo()
            Debug.getMemoryInfo(oneShotMem)
            val pssMb = oneShotMem.totalPss / 1024.0
            val dirtyMb = oneShotMem.totalPrivateDirty / 1024.0
            val javaMb = (oneShotMem.getMemoryStat("summary.java-heap")?.toDoubleOrNull() ?: 0.0) / 1024.0
            val nativeMb = (oneShotMem.getMemoryStat("summary.native-heap")?.toDoubleOrNull() ?: 0.0) / 1024.0
            val gfxMb = (oneShotMem.getMemoryStat("summary.graphics")?.toDoubleOrNull() ?: 0.0) / 1024.0
            lastPssMb = pssMb
            if (pssMb > peakPssMb) peakPssMb = pssMb
            lastDirtyMb = dirtyMb
            if (dirtyMb > peakDirtyMb) peakDirtyMb = dirtyMb
            lastJavaMb = javaMb
            lastNativeMb = nativeMb
            lastGfxMb = gfxMb
        }
        if (lastPssMb > 0.0 || lastDirtyMb > 0.0) {
            KeyboardWanderPrefs.writeImeRuntimeDiagSnapshot(context, buildImeRuntimeDiagJson())
        }
        pixelSnapshotProvider?.invoke()?.let { px ->
            KeyboardWanderPrefs.writePixelDiagSnapshot(context, px.toDiagJson())
        }
    }

    fun setHudActive(active: Boolean) {
        if (active == monitoring) return
        monitoring = active
        if (active) {
            visibility = View.VISIBLE
            val t = HandlerThread("KeyboardWanderPerfHud").apply { start() }
            bgThread = t
            val h = Handler(t.looper)
            bgHandler = h
            h.post {
                lastCpuTicks = readProcCpuTicks()
                lastWallMs = SystemClock.elapsedRealtime()
                sampleOnBackgroundThread()
                h.postDelayed(bgSampler, 1000L)
            }
        } else {
            visibility = View.GONE
            stopBackgroundSampler()
        }
    }

    private fun stopBackgroundSampler() {
        bgHandler?.removeCallbacks(bgSampler)
        bgHandler = null
        bgThread?.quitSafely()
        bgThread = null
    }

    private fun sampleOnBackgroundThread(forcePersist: Boolean = false) {
        Debug.getMemoryInfo(memInfo)
        val pssMb = memInfo.totalPss / 1024.0
        val dirtyMb = memInfo.totalPrivateDirty / 1024.0
        val javaMb = (memInfo.getMemoryStat("summary.java-heap")?.toDoubleOrNull() ?: 0.0) / 1024.0
        val nativeMb = (memInfo.getMemoryStat("summary.native-heap")?.toDoubleOrNull() ?: 0.0) / 1024.0
        val gfxMb = (memInfo.getMemoryStat("summary.graphics")?.toDoubleOrNull() ?: 0.0) / 1024.0

        val nowWall = SystemClock.elapsedRealtime()
        val nowTicks = readProcCpuTicks()
        val cpuPct = if (lastCpuTicks >= 0L && nowTicks >= lastCpuTicks && nowWall > lastWallMs) {
            val deltaCpuSec = (nowTicks - lastCpuTicks).toDouble() / clkTck.toDouble()
            val deltaWallSec = (nowWall - lastWallMs).toDouble() / 1000.0
            ((deltaCpuSec / deltaWallSec) * 100.0).coerceIn(0.0, 800.0)
        } else {
            0.0
        }
        lastCpuTicks = nowTicks
        lastWallMs = nowWall

        lastDirtyMb = dirtyMb
        if (dirtyMb > peakDirtyMb) peakDirtyMb = dirtyMb
        lastJavaMb = javaMb
        lastNativeMb = nativeMb
        lastGfxMb = gfxMb
        lastPssMb = pssMb
        if (pssMb > peakPssMb) peakPssMb = pssMb
        lastCpuPct = cpuPct
        if (cpuPct > peakCpuPct) peakCpuPct = cpuPct

        val voiceRaw = KeyboardWanderPrefs.readVoiceDiagSnapshot(context)
        val voiceObj = runCatching { JSONObject(voiceRaw) }.getOrNull()?.takeIf { it.length() > 0 }
        val voiceUnloaded = voiceObj?.optBoolean("unloaded", false) ?: false
        val voiceAlive = if (voiceUnloaded) isOfflineAiProcessAlive() else true
        val pixelSnap = runCatching { pixelSnapshotProvider?.invoke() }.getOrNull()
        val formatted = formatTwoLineHud(
            dirtyMb = dirtyMb,
            gfxMb = gfxMb,
            pssMb = pssMb,
            cpuPct = cpuPct,
            voiceStateTag = voiceStateTag,
            voiceEngineMode = voiceObj?.optInt("engine_mode", 0) ?: 0,
            voicePssKb = voiceObj?.optInt("mem_pss_kb", 0) ?: 0,
            voiceDirtyKb = voiceObj?.optInt("mem_dirty_kb", 0) ?: 0,
            voiceTtftMs = voiceObj?.optLong("ttft_ms", 0L) ?: 0L,
            voiceRtfX100 = voiceObj?.optInt("rtf_x100", 0) ?: 0,
            voiceErrorCode = voiceObj?.optString("error_code", "").orEmpty(),
            hasVoiceDiag = voiceObj != null,
            voiceUnloaded = voiceUnloaded,
            voiceProcessAlive = voiceAlive,
            pixel = pixelSnap,
        )

        sampleSeq += 1
        if (forcePersist || sampleSeq == 1 || sampleSeq % 2 == 0) {
            KeyboardWanderPrefs.writeImeRuntimeDiagSnapshot(context, buildImeRuntimeDiagJson())
            if (pixelSnap != null) {
                KeyboardWanderPrefs.writePixelDiagSnapshot(context, pixelSnap.toDiagJson())
            }
        }

        val color = when {
            dirtyMb >= DIRTY_HIGH_MB -> colorHigh
            dirtyMb >= DIRTY_WARN_MB -> colorWarn
            else -> colorGood
        }
        val wantLines = if (pixelSnap != null && pixelSnap.visible) 3 else 2
        if (formatted == lastFormatted) return
        lastFormatted = formatted
        uiHandler.post {
            if (!monitoring) return@post
            if (minLines != wantLines) minLines = wantLines
            setTextColor(color)
            text = formatted
        }
    }

    private fun isOfflineAiProcessAlive(): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return true
        val target = "${context.packageName}:offline_ai"
        return runCatching {
            am.runningAppProcesses?.any { it.processName == target } ?: true
        }.getOrDefault(true)
    }

    private fun readProcCpuTicks(): Long {
        return runCatching {
            val raw = File("/proc/self/stat").readText()
            val rparen = raw.lastIndexOf(')')
            if (rparen < 0) return -1L
            val parts = raw.substring(rparen + 2).trim().split(' ')
            val utime = parts.getOrNull(11)?.toLongOrNull() ?: 0L
            val stime = parts.getOrNull(12)?.toLongOrNull() ?: 0L
            utime + stime
        }.getOrDefault(-1L)
    }

    override fun onDetachedFromWindow() {
        monitoring = false
        stopBackgroundSampler()
        super.onDetachedFromWindow()
    }
}

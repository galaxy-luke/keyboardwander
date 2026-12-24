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
import com.keyboardwander.ipc.KeyboardWanderPrefs
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Zero-network, zero-UI-jank live 2-line Performance HUD sitting above the keyboard:
 *  - Line 1: :ime process Dirty / Gfx / PSS memory + CPU %
 *  - Line 2: :offline_ai voice state, engine, PSS / Dirty memory, TTFT & RTF (from zero-PII voice_diag)
 * All kernel & file sampling executes on a dedicated lazy background HandlerThread so the main UI
 * thread never stalls during typing.
 */
class PerfHudView(context: Context) : TextView(context) {

    companion object {
        internal const val DIRTY_WARN_MB = 80.0
        internal const val DIRTY_HIGH_MB = 120.0

        internal fun voiceEngineShortLabel(mode: Int): String = when (mode) {
            KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC -> "中階"
            KeyboardWanderPrefs.VOICE_FIRERED_CTC -> "旗艦"
            KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM -> "Google"
            else -> "語音"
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
                ":ai 語音:$voiceStateTag │ 尚無離線語音數據"
            } else {
                val eng = voiceEngineShortLabel(voiceEngineMode)
                val idleUnloaded = voiceUnloaded && voiceStateTag == "待機"
                val displayState = when {
                    idleUnloaded && !voiceProcessAlive -> "已釋放"
                    idleUnloaded -> "已卸載"
                    else -> voiceStateTag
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
                    sb.append(" │ 異常[").append(voiceErrorCode).append(']')
                } else if (voiceTtftMs > 0L) {
                    sb.append(String.format(Locale.US, " │ %dms %.2f×", voiceTtftMs, voiceRtfX100 / 100.0))
                }
                sb.toString()
            }
            return "$line1\n$line2"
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
    @Volatile private var voiceStateTag = "待機"

    // Accessed strictly on bgThread
    private val memInfo = Debug.MemoryInfo()
    private var lastCpuTicks = -1L
    private var lastWallMs = 0L
    private var lastFormatted = ""

    private val bgSampler = object : Runnable {
        override fun run() {
            if (!monitoring) return
            if (windowVisibility == View.VISIBLE) {
                sampleOnBackgroundThread()
            }
            bgHandler?.postDelayed(this, 3000L)
        }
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
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(8f), dp(3f), dp(8f), dp(3f))
        visibility = View.GONE
    }

    fun setVoiceStateTag(tag: String) {
        voiceStateTag = tag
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

    private fun sampleOnBackgroundThread() {
        Debug.getMemoryInfo(memInfo)
        val pssMb = memInfo.totalPss / 1024.0
        val dirtyMb = memInfo.totalPrivateDirty / 1024.0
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

        val voiceRaw = KeyboardWanderPrefs.readVoiceDiagSnapshot(context)
        val voiceObj = runCatching { JSONObject(voiceRaw) }.getOrNull()?.takeIf { it.length() > 0 }
        val voiceUnloaded = voiceObj?.optBoolean("unloaded", false) ?: false
        val voiceAlive = if (voiceUnloaded) isOfflineAiProcessAlive() else true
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
        )

        val color = when {
            dirtyMb >= DIRTY_HIGH_MB -> colorHigh
            dirtyMb >= DIRTY_WARN_MB -> colorWarn
            else -> colorGood
        }
        if (formatted == lastFormatted) return
        lastFormatted = formatted
        uiHandler.post {
            if (!monitoring) return@post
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

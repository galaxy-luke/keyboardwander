package com.keyboardwander.ime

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
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.TextView
import java.io.File
import java.util.Locale

/**
 * Zero-network, zero-UI-jank live Debug Performance HUD sitting above the keyboard.
 * All heavy kernel sampling (Debug.getMemoryInfo + /proc/self/stat) executes on a dedicated lazy
 * background HandlerThread so the main UI thread never stalls during typing.
 */
class PerfHudView(context: Context) : TextView(context) {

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
            sampleOnBackgroundThread()
            bgHandler?.postDelayed(this, 1500L)
        }
    }

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    init {
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(Color.parseColor("#0B0E14"))
        setTextColor(colorGood)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        typeface = Typeface.MONOSPACE
        maxLines = 1
        setPadding(dp(8f), dp(2f), dp(8f), dp(2f))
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

        val color = when {
            dirtyMb >= 85.0 -> colorHigh
            dirtyMb >= 55.0 -> colorWarn
            else -> colorGood
        }
        val formatted = String.format(
            Locale.US,
            ":ime Dirty %.1fM (Gfx %.1fM · PSS %.1fM) │ CPU %.1f%% │ 語音:%s",
            dirtyMb,
            gfxMb,
            pssMb,
            cpuPct,
            voiceStateTag,
        )
        if (formatted == lastFormatted) return
        lastFormatted = formatted
        uiHandler.post {
            if (!monitoring) return@post
            setTextColor(color)
            text = formatted
        }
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

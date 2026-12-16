package com.keyboardwander.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.ThemeCatalog

/**
 * Dedicated top Voice Dictation Bar (zero Emoji, full ImeThemePalette theming).
 * Left: [<] exit voice bar + [ZH] toggle + live status.
 * Right: [Gear] settings + animated circular Waveform / Thinking (...) / Vector Mic button.
 */
class VoiceBarView(context: Context) : LinearLayout(context) {

    interface Listener {
        fun onCloseVoiceBar()
        fun onToggleLanguageClick()
        fun onOpenSettingsClick()
        fun onMicCircleClick()
    }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private val strokePx = 1.85f * density
    private var palette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, isSystemDark = false)

    private val backIcon: VectorIconDrawable
    private val settingsIcon: VectorIconDrawable
    private val backBtn: ImageView
    private val langPill: TextView
    private val statusText: TextView
    private val settingsBtn: ImageView
    private val waveButton: VoiceWaveCircleView

    private var currentState = 0 // 0=IDLE, 1=LOADING, 2=LISTENING, 3=TRANSCRIBING, 4=PAUSED_TIMEOUT
    private var lastCustomMessage: String? = null
    private var googleSystemMode = false

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8f), dp(4f), dp(10f), dp(4f))
        visibility = View.GONE

        backIcon = VectorIconDrawable(ImeIcon.CHEVRON_LEFT, dp(18f), palette.keyMainText, strokePx)
        settingsIcon = VectorIconDrawable(ImeIcon.SETTINGS, dp(17f), palette.keyMainText, strokePx)

        backBtn = ImageView(context).apply {
            setImageDrawable(backIcon)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = "結束語音"
            setPadding(dp(6f), 0, dp(8f), 0)
            setOnClickListener { listener?.onCloseVoiceBar() }
        }

        langPill = TextView(context).apply {
            text = "ZH 繁"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10f), dp(3f), dp(10f), dp(3f))
            background = GradientDrawable().apply {
                cornerRadius = dp(14f).toFloat()
            }
            setOnClickListener { listener?.onToggleLanguageClick() }
        }

        statusText = TextView(context).apply {
            text = "正在聆聽…"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(12f), 0, dp(8f), 0)
        }

        settingsBtn = ImageView(context).apply {
            setImageDrawable(settingsIcon)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = "鍵盤漫遊 設定"
            background = GradientDrawable().apply {
                cornerRadius = dp(8f).toFloat()
            }
            setOnClickListener { listener?.onOpenSettingsClick() }
        }

        waveButton = VoiceWaveCircleView(context).apply {
            setOnClickListener { listener?.onMicCircleClick() }
        }

        addView(backBtn, LayoutParams(dp(34f), LayoutParams.MATCH_PARENT))
        addView(langPill, LayoutParams(LayoutParams.WRAP_CONTENT, dp(28f)))
        addView(statusText, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(settingsBtn, LayoutParams(dp(34f), dp(32f)).apply { marginEnd = dp(8f) })
        addView(waveButton, LayoutParams(dp(36f), dp(36f)))

        applyTheme(palette)
    }

    fun applyTheme(newPalette: ImeThemePalette) {
        palette = newPalette
        setBackgroundColor(newPalette.imeToolbarBg)
        backIcon.setIconColor(newPalette.keyMainText)

        langPill.setTextColor(newPalette.candPrimaryText)
        (langPill.background as? GradientDrawable)?.apply {
            setColor(newPalette.candPrimaryBg)
            setStroke(dp(1f), newPalette.appBorder)
        }

        settingsIcon.setIconColor(newPalette.keyMainText)
        (settingsBtn.background as? GradientDrawable)?.setColor(newPalette.fnKeyBg)

        waveButton.applyTheme(newPalette)
        refreshStatusColor()
    }

    private fun refreshStatusColor() {
        statusText.setTextColor(
            when {
                !lastCustomMessage.isNullOrEmpty() -> palette.warnText
                currentState == 4 -> palette.keySubText
                else -> palette.keyMainText
            }
        )
    }

    fun setSimplifiedMode(simplified: Boolean) {
        langPill.text = if (simplified) "ZH 简" else "ZH 繁"
    }

    fun setGoogleSystemMode(enabled: Boolean) {
        googleSystemMode = enabled
    }

    fun updateState(state: Int, customMessage: String? = null) {
        currentState = state
        lastCustomMessage = customMessage
        if (state == 0 && customMessage.isNullOrEmpty()) {
            visibility = View.GONE
            return
        }
        visibility = View.VISIBLE
        statusText.text = when {
            !customMessage.isNullOrEmpty() -> customMessage
            state == 1 -> if (googleSystemMode) "正在連接 Google 語音…" else "正在載入離線語音引擎…"
            state == 2 -> if (googleSystemMode) "Google 語音 · 即時轉譯" else "全程收音中 · 即時轉譯"
            state == 3 -> "辨識轉寫中…"
            state == 4 -> "點選麥克風以聽寫"
            else -> "點選麥克風以聽寫"
        }
        refreshStatusColor()
        waveButton.setVisualState(state)
    }

    fun updateAudioLevel(level0To100: Int, speechDetected: Boolean, silenceRemainingSec: Int) {
        if (currentState != 2 && currentState != 3) return
        waveButton.updateLevel(level0To100, speechDetected)
        if (currentState == 2) {
            statusText.text = when {
                speechDetected -> if (googleSystemMode) "Google 語音 · 轉譯中…" else "收音轉譯中…"
                silenceRemainingSec in 1..3 ->
                    if (googleSystemMode) "Google 語音…（${silenceRemainingSec} 秒後暫停）" else "全程收音中…（${silenceRemainingSec} 秒後暫停）"
                else -> if (googleSystemMode) "Google 語音 · 即時轉譯" else "全程收音中 · 即時轉譯"
            }
        }
    }

    /** Custom circular voice button rendering live waveform bars, thinking dots, or vector mic icon. */
    private class VoiceWaveCircleView(context: Context) : View(context) {
        private var state = 0
        private var level = 0
        private var speechActive = false
        private var phaseTick = 0

        private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND
        }
        private val micStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val micStamp = CanvasIconStamp(ImeIcon.MIC)

        private var colCircleActive = 0xFF0F766E.toInt()
        private var colCircleIdle = 0xFFD4E6E1.toInt()
        private var colBarActive = 0xFFFFFFFF.toInt()
        private var colBarIdle = 0xFF12201E.toInt()
        private var colCircleBusy = 0xFFD4E6E1.toInt()
        private var colCirclePaused = 0xFFD4E6E1.toInt()
        private var colMicFg = 0xFF12201E.toInt()

        fun applyTheme(p: ImeThemePalette) {
            colCircleActive = p.accentBg
            colBarActive = p.accentText
            colCircleIdle = p.fnKeyBg
            colBarIdle = p.keyMainText
            colCircleBusy = p.fnKeyBg
            colCirclePaused = p.candPrimaryBg
            colMicFg = p.candPrimaryText
            invalidate()
        }

        fun setVisualState(newState: Int) {
            state = newState
            if (newState != 2) {
                level = 0
                speechActive = false
            }
            invalidate()
        }

        private var lastDrawMs = 0L

        fun updateLevel(lvl: Int, speech: Boolean) {
            val clamped = lvl.coerceIn(0, 100)
            val now = android.os.SystemClock.elapsedRealtime()
            if (!speech && !speechActive && kotlin.math.abs(clamped - level) < 6 && now - lastDrawMs < 250L) {
                return
            }
            if (now - lastDrawMs < 85L) return
            lastDrawMs = now
            level = clamped
            speechActive = speech
            phaseTick = (phaseTick + 1) % 360
            invalidate()
        }

        private val barWeights = floatArrayOf(0.45f, 0.85f, 1.0f, 0.78f, 0.48f)

        override fun onDraw(canvas: Canvas) {
            val cx = width * 0.5f
            val cy = height * 0.5f
            val r = minOf(width, height) * 0.48f

            when (state) {
                2 -> {
                    circlePaint.color = if (speechActive) colCircleActive else colCircleIdle
                    canvas.drawCircle(cx, cy, r, circlePaint)
                    barPaint.color = if (speechActive) colBarActive else colBarIdle
                    barPaint.strokeWidth = r * 0.14f
                    val norm = (level / 100f).coerceIn(0.12f, 1f)
                    val spacing = r * 0.28f
                    for (i in 0..4) {
                        val x = cx + (i - 2) * spacing
                        val jitter = if (speechActive) (((phaseTick + i * 2) % 3) * 0.12f) else 0f
                        val halfH = (r * 0.16f) + (r * 0.36f * barWeights[i] * (norm + jitter)).coerceAtMost(r * 0.50f)
                        canvas.drawLine(x, cy - halfH, x, cy + halfH, barPaint)
                    }
                }
                3, 1 -> {
                    circlePaint.color = colCircleBusy
                    canvas.drawCircle(cx, cy, r, circlePaint)
                    barPaint.color = colBarIdle
                    val dotR = r * 0.10f
                    val sp = r * 0.32f
                    canvas.drawCircle(cx - sp, cy, dotR, barPaint)
                    canvas.drawCircle(cx, cy, dotR, barPaint)
                    canvas.drawCircle(cx + sp, cy, dotR, barPaint)
                }
                else -> {
                    circlePaint.color = colCirclePaused
                    canvas.drawCircle(cx, cy, r, circlePaint)
                    micStrokePaint.color = colMicFg
                    micStamp.draw(canvas, cx, cy, r * 1.1f, micStrokePaint)
                }
            }
        }
    }
}

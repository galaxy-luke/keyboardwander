package com.keyboardwander.ime

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.ThemeCatalog

/**
 * Dedicated top Voice Dictation Bar (zero Emoji, full ImeThemePalette theming).
 * Left: [<] exit voice bar + [ZH] toggle + live status.
 * Right: [Gear] settings + high-contrast 68x30dp capsule Waveform / Thinking (...) / Vector Mic button.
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
    private val waveButton: VoiceWaveCapsuleView

    private var currentState = 0 // 0=IDLE, 1=LOADING, 2=LISTENING, 3=TRANSCRIBING, 4=PAUSED_MANUAL, 5=CLOSED_SILENCE_TIMEOUT
    private var lastCustomMessage: String? = null
    private var googleSystemMode = false

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(8f), dp(2f), dp(10f), dp(2f))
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
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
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

        waveButton = VoiceWaveCapsuleView(context).apply {
            setOnClickListener { listener?.onMicCircleClick() }
        }

        addView(backBtn, LayoutParams(dp(34f), LayoutParams.MATCH_PARENT))
        addView(langPill, LayoutParams(LayoutParams.WRAP_CONTENT, dp(28f)))
        addView(statusText, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(settingsBtn, LayoutParams(dp(34f), dp(32f)).apply { marginEnd = dp(8f) })
        addView(waveButton, LayoutParams(dp(68f), dp(30f)))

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

    fun setVoiceCapsuleColor(colorIndex: Int) {
        waveButton.setCapsuleColor(KeyboardWanderPrefs.resolveVoiceCapsuleColor(colorIndex))
    }

    fun updateState(state: Int, customMessage: String? = null) {
        currentState = state
        lastCustomMessage = customMessage
        if (state == 0 && customMessage.isNullOrEmpty()) {
            waveButton.setVisualState(0)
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
                    if (googleSystemMode) "Google 語音…（${silenceRemainingSec} 秒後自動關閉）" else "全程收音中…（${silenceRemainingSec} 秒後自動關閉）"
                else -> if (googleSystemMode) "Google 語音 · 即時轉譯" else "全程收音中 · 即時轉譯"
            }
        }
    }

    /**
     * High-contrast 68dp x 30dp capsule voice button rendering an always-lit 4-color fill with 5
     * pure-white equalizer bars and an inset pulsing halo during listening, or themed capsule states
     * for loading/transcribing/paused.
     */
    private class VoiceWaveCapsuleView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private var state = 0
        private var level = 0
        private var speechActive = false
        private var phaseTick = 0
        private var pulseFraction = 0f
        private var listeningAnimator: ValueAnimator? = null

        private val capsulePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            strokeCap = Paint.Cap.ROUND
        }
        private val micStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val micStamp = CanvasIconStamp(ImeIcon.MIC)
        private val capsuleRect = RectF()
        private val haloRect = RectF()

        private var capsuleFillColor = KeyboardWanderPrefs.resolveVoiceCapsuleColor(1)
        private var colFgIdle = 0xFF12201E.toInt()
        private var colCapsuleBusy = 0xFFD4E6E1.toInt()
        private var colCapsulePaused = 0xFFD4E6E1.toInt()
        private var colMicFg = 0xFF12201E.toInt()

        private fun dpF(v: Float): Float = v * density

        fun setCapsuleColor(color: Int) {
            if (capsuleFillColor != color) {
                capsuleFillColor = color
                invalidate()
            }
        }

        fun applyTheme(p: ImeThemePalette) {
            colFgIdle = p.keyMainText
            colCapsuleBusy = p.fnKeyBg
            colCapsulePaused = p.candPrimaryBg
            colMicFg = p.candPrimaryText
            invalidate()
        }

        fun setVisualState(newState: Int) {
            val stateChanged = (state != newState)
            state = newState
            if (newState != 2) {
                level = 0
                speechActive = false
                stopListeningAnimator()
            } else if (isAttachedToWindow) {
                startListeningAnimator()
            }
            if (stateChanged || newState == 2) {
                invalidate()
            }
        }

        private fun startListeningAnimator() {
            if (listeningAnimator != null) return
            listeningAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 900L
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener { anim ->
                    pulseFraction = anim.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        private fun stopListeningAnimator() {
            listeningAnimator?.cancel()
            listeningAnimator = null
            pulseFraction = 0f
        }

        private var lastDrawMs = 0L

        fun updateLevel(lvl: Int, speech: Boolean) {
            val clamped = lvl.coerceIn(0, 100)
            val now = android.os.SystemClock.elapsedRealtime()
            if (!speech && !speechActive && kotlin.math.abs(clamped - level) < 6 && now - lastDrawMs < 200L) {
                return
            }
            if (now - lastDrawMs < 65L) return
            lastDrawMs = now
            level = clamped
            speechActive = speech
            phaseTick = (phaseTick + 1) % 360
            invalidate()
        }

        private val barWeights = floatArrayOf(0.45f, 0.85f, 1.0f, 0.78f, 0.48f)

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = resolveSize(dpF(68f).toInt(), widthMeasureSpec)
            val h = resolveSize(dpF(30f).toInt(), heightMeasureSpec)
            setMeasuredDimension(w, h)
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (state == 2) {
                startListeningAnimator()
            }
        }

        override fun onDetachedFromWindow() {
            stopListeningAnimator()
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val cx = w * 0.5f
            val cy = h * 0.5f
            val inset = dpF(2f).coerceAtMost(minOf(w, h) * 0.2f)
            capsuleRect.set(inset, inset, w - inset, h - inset)
            val innerH = capsuleRect.height()
            val capsuleRadius = innerH * 0.5f

            when (state) {
                2 -> {
                    // Pulsing outer halo drawn strictly within View bounds (2dp inset capsule)
                    val haloPad = inset * (1f - pulseFraction) * 0.5f
                    haloRect.set(haloPad, haloPad, w - haloPad, h - haloPad)
                    val haloRadius = haloRect.height() * 0.5f
                    haloPaint.color = capsuleFillColor
                    haloPaint.alpha = ((0.28f + 0.20f * pulseFraction) * 255f).toInt().coerceIn(0, 255)
                    canvas.drawRoundRect(haloRect, haloRadius, haloRadius, haloPaint)

                    // Always-lit high-contrast capsule fill
                    capsulePaint.color = capsuleFillColor
                    canvas.drawRoundRect(capsuleRect, capsuleRadius, capsuleRadius, capsulePaint)

                    // 5 pure-white (#FFFFFF) equalizer bars
                    barPaint.color = Color.WHITE
                    barPaint.strokeWidth = dpF(2.5f).coerceAtMost(innerH * 0.14f)
                    val spacing = dpF(7.5f).coerceAtMost(capsuleRect.width() * 0.16f)
                    val minHalfH = innerH * 0.11f
                    val maxHalfH = innerH * 0.36f
                    val speaking = speechActive || level > 8
                    val norm = if (speaking) (level / 100f).coerceIn(0.18f, 1f) else 0f
                    for (i in 0..4) {
                        val x = cx + (i - 2) * spacing
                        val halfH = if (speaking) {
                            val jitter = (((phaseTick + i * 2) % 3) * 0.10f)
                            (minHalfH + (maxHalfH - minHalfH) * barWeights[i] * (norm + jitter))
                                .coerceIn(minHalfH, maxHalfH)
                        } else {
                            val wave = 0.5f + 0.5f * kotlin.math.sin((pulseFraction * Math.PI + i * 0.75).toDouble()).toFloat()
                            (minHalfH + innerH * 0.055f * wave * barWeights[i])
                                .coerceIn(minHalfH, maxHalfH)
                        }
                        canvas.drawLine(x, cy - halfH, x, cy + halfH, barPaint)
                    }
                }
                3, 1 -> {
                    capsulePaint.color = colCapsuleBusy
                    canvas.drawRoundRect(capsuleRect, capsuleRadius, capsuleRadius, capsulePaint)
                    barPaint.color = colFgIdle
                    val dotR = innerH * 0.09f
                    val sp = dpF(7.5f).coerceAtMost(capsuleRect.width() * 0.18f)
                    canvas.drawCircle(cx - sp, cy, dotR, barPaint)
                    canvas.drawCircle(cx, cy, dotR, barPaint)
                    canvas.drawCircle(cx + sp, cy, dotR, barPaint)
                }
                else -> {
                    capsulePaint.color = colCapsulePaused
                    canvas.drawRoundRect(capsuleRect, capsuleRadius, capsuleRadius, capsulePaint)
                    micStrokePaint.color = colMicFg
                    micStamp.draw(canvas, cx, cy, innerH * 0.68f, micStrokePaint)
                }
            }
        }
    }
}

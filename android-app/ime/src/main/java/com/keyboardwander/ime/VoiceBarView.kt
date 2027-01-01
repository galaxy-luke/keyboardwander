package com.keyboardwander.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.OfflineModelRegistry
import com.keyboardwander.ipc.ThemeCatalog
import com.keyboardwander.ipc.VoiceAudioMeter
import com.keyboardwander.ipc.VoiceContract

/**
 * Dedicated top Voice Dictation Bar (zero Emoji, full ImeThemePalette theming).
 * Left: [<] exit voice bar + [ZH] toggle + clickable [Engine ▾] pill + live status.
 * Right: [Gear] settings + high-contrast 74x32dp capsule Waveform / Thinking (...) / Vector Mic button.
 */
class VoiceBarView(context: Context) : LinearLayout(context) {

    interface Listener {
        fun onCloseVoiceBar()
        fun onToggleLanguageClick()
        fun onSwitchEngineClick()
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
    private val enginePill: TextView
    private val statusText: TextView
    private val settingsBtn: ImageView
    private val waveButton: VoiceWaveCapsuleView

    private var currentState = VoiceContract.STATE_IDLE
    private var lastCustomMessage: String? = null
    private var simplifiedMode: Boolean = false
    private var currentEngineMode = KeyboardWanderPrefs.VOICE_ZIPFORMER_CTC
    private var googleSystemMode = false
    private var confirmFlashText: String? = null
    private var confirmFlashUntilMs: Long = 0L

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
            contentDescription = AppI18n.t("vbar.close_cd", "結束語音")
            isSoundEffectsEnabled = false
            setPadding(dp(4f), 0, dp(6f), 0)
            setOnClickListener { listener?.onCloseVoiceBar() }
        }

        langPill = TextView(context).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            isSoundEffectsEnabled = false
            setPadding(dp(7f), dp(3f), dp(7f), dp(3f))
            background = GradientDrawable().apply {
                cornerRadius = dp(14f).toFloat()
            }
            setOnClickListener { listener?.onToggleLanguageClick() }
        }
        refreshLangPill()

        enginePill = TextView(context).apply {
            text = "${OfflineModelRegistry.engineBarPillLabel(currentEngineMode)} ▾"
            gravity = Gravity.CENTER
            maxLines = 1
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            isSoundEffectsEnabled = false
            setPadding(dp(7f), dp(3f), dp(7f), dp(3f))
            contentDescription = AppI18n.t("vbar.switch_cd", "切換語音引擎")
            background = GradientDrawable().apply {
                cornerRadius = dp(14f).toFloat()
            }
            setOnClickListener { listener?.onSwitchEngineClick() }
        }

        statusText = TextView(context).apply {
            text = AppI18n.t("vbar.status_live", "即時轉譯中")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(6f), 0, dp(4f), 0)
        }

        settingsBtn = ImageView(context).apply {
            setImageDrawable(settingsIcon)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = AppI18n.t("vbar.settings_cd", "鍵盤漫遊 語音設定")
            isSoundEffectsEnabled = false
            background = GradientDrawable().apply {
                cornerRadius = dp(8f).toFloat()
            }
            setOnClickListener { listener?.onOpenSettingsClick() }
        }

        waveButton = VoiceWaveCapsuleView(context).apply {
            isSoundEffectsEnabled = false
            contentDescription = AppI18n.t("tb.voice_cd", "離線語音")
            setOnClickListener { listener?.onMicCircleClick() }
        }

        addView(backBtn, LayoutParams(dp(28f), LayoutParams.MATCH_PARENT))
        addView(langPill, LayoutParams(LayoutParams.WRAP_CONTENT, dp(28f)))
        addView(
            enginePill,
            LayoutParams(LayoutParams.WRAP_CONTENT, dp(28f)).apply {
                marginStart = dp(4f)
            },
        )
        addView(statusText, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(settingsBtn, LayoutParams(dp(30f), dp(30f)).apply { marginEnd = dp(5f) })
        addView(waveButton, LayoutParams(dp(64f), dp(32f)))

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

        refreshEnginePillStyle()
        waveButton.applyTheme(newPalette)
        refreshStatusColor()
    }

    private fun refreshEnginePillStyle() {
        enginePill.text = "${OfflineModelRegistry.engineBarPillLabel(currentEngineMode)} ▾"
        if (googleSystemMode) {
            enginePill.setTextColor(palette.keyMainText)
            (enginePill.background as? GradientDrawable)?.apply {
                setColor(palette.fnKeyBg)
                setStroke(dp(1f), palette.appBorder)
            }
        } else {
            enginePill.setTextColor(palette.accentText)
            (enginePill.background as? GradientDrawable)?.apply {
                setColor(palette.accentBg)
                setStroke(0, Color.TRANSPARENT)
            }
        }
    }

    private fun refreshStatusColor() {
        statusText.setTextColor(
            when {
                !lastCustomMessage.isNullOrEmpty() -> palette.warnText
                currentState == VoiceContract.STATE_PAUSED_MANUAL -> palette.keySubText
                else -> palette.keyMainText
            }
        )
    }

    private fun refreshLangPill() {
        val label = if (simplifiedMode) {
            AppI18n.t("ext.cap.zh_cn", "簡中")
        } else {
            AppI18n.t("ext.cap.zh_tw", "繁中")
        }
        langPill.text = label
        langPill.contentDescription = "${AppI18n.t("flick.title.trad_simp", "繁／簡體切換")}: $label"
    }

    fun setSimplifiedMode(simplified: Boolean) {
        simplifiedMode = simplified
        refreshLangPill()
    }

    fun setEngineMode(engineMode: Int) {
        currentEngineMode = engineMode
        googleSystemMode = (engineMode == KeyboardWanderPrefs.VOICE_GOOGLE_SYSTEM)
        refreshEnginePillStyle()
    }

    fun flashConfirmedEngine(engineMode: Int) {
        setEngineMode(engineMode)
        confirmFlashText = AppI18n.tf("vbar.confirmed_engine", "已啟用 {engine}", "engine" to OfflineModelRegistry.engineShortLabel(engineMode))
        confirmFlashUntilMs = SystemClock.uptimeMillis() + 1_600L
        statusText.text = confirmFlashText
        refreshStatusColor()
    }

    fun refreshLocalizedTexts() {
        refreshLangPill()
        backBtn.contentDescription = AppI18n.t("vbar.close_cd", "結束語音")
        enginePill.contentDescription = AppI18n.t("vbar.switch_cd", "切換語音引擎")
        settingsBtn.contentDescription = AppI18n.t("vbar.settings_cd", "鍵盤漫遊 語音設定")
        waveButton.contentDescription = if (currentState == VoiceContract.STATE_LISTENING || currentState == VoiceContract.STATE_LOADING) {
            AppI18n.t("vbar.close_cd", "結束語音")
        } else {
            AppI18n.t("tb.voice_cd", "離線語音")
        }
        refreshEnginePillStyle()
        if (currentState != VoiceContract.STATE_IDLE || !lastCustomMessage.isNullOrEmpty()) {
            updateState(currentState, lastCustomMessage)
        } else {
            statusText.text = AppI18n.t("vbar.status_live", "即時轉譯中")
        }
    }

    private fun activeFlashTextOrNull(): String? {
        val text = confirmFlashText ?: return null
        if (SystemClock.uptimeMillis() < confirmFlashUntilMs) return text
        confirmFlashText = null
        confirmFlashUntilMs = 0L
        return null
    }

    fun setVoiceCapsuleColor(colorIndex: Int) {
        waveButton.setCapsuleStyle(
            fillColor = KeyboardWanderPrefs.resolveVoiceCapsuleColor(colorIndex),
            barColor = KeyboardWanderPrefs.resolveVoiceCapsuleBarColor(colorIndex),
        )
    }

    fun updateState(state: Int, customMessage: String? = null) {
        currentState = state
        lastCustomMessage = customMessage
        waveButton.contentDescription = if (state == VoiceContract.STATE_LISTENING || state == VoiceContract.STATE_LOADING) {
            AppI18n.t("vbar.close_cd", "結束語音")
        } else {
            AppI18n.t("tb.voice_cd", "離線語音")
        }
        if (state == VoiceContract.STATE_IDLE && customMessage.isNullOrEmpty()) {
            confirmFlashText = null
            confirmFlashUntilMs = 0L
            waveButton.setVisualState(VoiceContract.STATE_IDLE)
            visibility = View.GONE
            return
        }
        visibility = View.VISIBLE
        val flash = activeFlashTextOrNull()
        statusText.text = when {
            !customMessage.isNullOrEmpty() -> customMessage
            flash != null -> flash
            state == VoiceContract.STATE_LOADING -> if (googleSystemMode) {
                AppI18n.t("vbar.status_connecting_google", "連接 Google…")
            } else {
                AppI18n.t("vbar.status_loading", "載入引擎…")
            }
            state == VoiceContract.STATE_LISTENING -> AppI18n.t("vbar.status_live", "即時轉譯中")
            state == VoiceContract.STATE_TRANSCRIBING -> AppI18n.t("vbar.status_transcribing", "辨識轉寫中…")
            state == VoiceContract.STATE_PAUSED_MANUAL -> AppI18n.t("vbar.status_tap_mic", "點麥克風聽寫")
            else -> AppI18n.t("vbar.status_tap_mic", "點麥克風聽寫")
        }
        refreshStatusColor()
        waveButton.setVisualState(state)
    }

    companion object {
        internal fun resolveListeningStatusText(flashText: String?, silenceRemainingSec: Int): String = when {
            flashText != null -> flashText
            silenceRemainingSec in 1..3 -> AppI18n.tf("vbar.status_closing_in", "{sec} 秒後關閉", "sec" to silenceRemainingSec)
            else -> AppI18n.t("vbar.status_live", "即時轉譯中")
        }

        internal fun computeTargetLevel(level0To100: Int, speechDetected: Boolean): Float {
            val clamped = level0To100.coerceIn(0, 100)
            val norm = clamped / 100f
            return when {
                !speechDetected && clamped < VoiceAudioMeter.WAVE_QUIET_FLOOR_LEVEL -> 0f
                !speechDetected -> {
                    val t = ((clamped - VoiceAudioMeter.WAVE_QUIET_FLOOR_LEVEL).toFloat() /
                        (100 - VoiceAudioMeter.WAVE_QUIET_FLOOR_LEVEL)).coerceIn(0f, 1f)
                    (0.20f + t * 0.80f).coerceIn(0.20f, 1.0f)
                }
                else -> (0.46f + norm * 0.54f).coerceIn(0.46f, 1.0f)
            }
        }
    }

    fun updateAudioLevel(level0To100: Int, speechDetected: Boolean, silenceRemainingSec: Int) {
        if (currentState != VoiceContract.STATE_LISTENING && currentState != VoiceContract.STATE_TRANSCRIBING) return
        waveButton.updateLevel(level0To100, speechDetected)
        if (currentState == VoiceContract.STATE_LISTENING) {
            if (speechDetected && level0To100 >= VoiceAudioMeter.WAVE_QUIET_FLOOR_LEVEL) {
                confirmFlashText = null
                confirmFlashUntilMs = 0L
            }
            val flash = activeFlashTextOrNull()
            val nextText = resolveListeningStatusText(flash, silenceRemainingSec)
            if (statusText.text != nextText) {
                statusText.text = nextText
            }
        }
    }

    fun notifyTranscriptActivity() {
        if (currentState == VoiceContract.STATE_LISTENING || currentState == VoiceContract.STATE_TRANSCRIBING) {
            waveButton.pulseSpeechActivity()
        }
    }

    /**
     * High-contrast 74dp x 32dp capsule voice button rendering an always-lit 4-color fill with 11
     * fine pure-white equalizer bars (flat quiet baseline, high-excursion traveling wave on speech)
     * and an inset pulsing halo during listening, or themed capsule states for loading/transcribing/paused.
     */
    private class VoiceWaveCapsuleView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private var state = VoiceContract.STATE_IDLE
        private var targetLevel = 0f
        private var smoothedLevel = 0f
        private var speechActive = false
        private var lastLevelRxMs = 0L
        private var animStartMs = 0L
        private var pulseFraction = 0f
        private var tickerRunning = false
        private val frameTicker: Runnable = object : Runnable {
            override fun run() {
                if (!tickerRunning) return
                if (state != VoiceContract.STATE_LISTENING ||
                    !isAttachedToWindow ||
                    visibility != View.VISIBLE ||
                    windowVisibility != View.VISIBLE
                ) {
                    tickerRunning = false
                    return
                }
                val tSec = ((SystemClock.elapsedRealtime() - animStartMs).coerceAtLeast(0L)) / 1000.0
                pulseFraction = (0.5 - 0.5 * kotlin.math.cos(tSec * Math.PI / 0.9)).toFloat()
                stepEnvelope()
                val settledQuiet = isWaveSettledQuiet()
                if (settledQuiet) {
                    pulseFraction = 0f
                    energyTrail.fill(0f)
                    invalidate()
                    // Hibernate completely during flat silence (0% :ime CPU & GPU wakeups until speech resumes)
                    tickerRunning = false
                    return
                }
                invalidate()
                // Cap active waveform redraws to ~20 FPS (cuts RenderThread/GPU load by ~33% in :ime while staying fluid)
                postDelayed(this, 50L)
            }
        }

        private fun isWaveSettledQuiet(): Boolean {
            if (targetLevel > 0f || smoothedLevel >= 0.005f) return false
            for (i in 0 until barCount) {
                if (energyTrail[i] >= 0.005f) return false
            }
            return true
        }

        private val capsulePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val capsuleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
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
        private val strokeRect = RectF()
        private val haloRect = RectF()

        private var capsuleFillColor = KeyboardWanderPrefs.resolveVoiceCapsuleColor(KeyboardWanderPrefs.DEFAULT_VOICE_CAPSULE_COLOR)
        private var capsuleBarColor = KeyboardWanderPrefs.resolveVoiceCapsuleBarColor(KeyboardWanderPrefs.DEFAULT_VOICE_CAPSULE_COLOR)
        private var colFgIdle = 0xFF12201E.toInt()
        private var colCapsuleBusy = 0xFFD4E6E1.toInt()
        private var colCapsulePaused = 0xFFD4E6E1.toInt()
        private var colMicFg = 0xFF12201E.toInt()

        private fun dpF(v: Float): Float = v * density

        fun setCapsuleStyle(fillColor: Int, barColor: Int) {
            if (capsuleFillColor != fillColor || capsuleBarColor != barColor) {
                capsuleFillColor = fillColor
                capsuleBarColor = barColor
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
            if (newState != VoiceContract.STATE_LISTENING) {
                targetLevel = 0f
                smoothedLevel = 0f
                speechActive = false
                energyTrail.fill(0f)
                lastTrailShiftMs = 0L
                stopListeningLoop()
            } else {
                syncLoopRunning()
            }
            if (stateChanged || newState == VoiceContract.STATE_LISTENING) {
                invalidate()
            }
        }

        private fun syncLoopRunning() {
            val shouldRun = (state == VoiceContract.STATE_LISTENING &&
                isAttachedToWindow &&
                visibility == View.VISIBLE &&
                windowVisibility == View.VISIBLE &&
                !isWaveSettledQuiet())
            if (shouldRun) {
                startListeningLoop()
            } else {
                stopListeningLoop()
            }
        }

        private fun startListeningLoop() {
            if (tickerRunning) return
            tickerRunning = true
            if (animStartMs == 0L) {
                animStartMs = SystemClock.elapsedRealtime()
            }
            removeCallbacks(frameTicker)
            post(frameTicker)
        }

        private fun stopListeningLoop() {
            tickerRunning = false
            removeCallbacks(frameTicker)
            pulseFraction = 0f
        }

        private fun stepEnvelope() {
            val now = SystemClock.elapsedRealtime()
            // Automatically decay toward flat quiet baseline if no fresh audio packet arrived recently
            if (lastLevelRxMs > 0L && now - lastLevelRxMs > 360L) {
                targetLevel *= 0.82f
                if (targetLevel < 0.02f) {
                    targetLevel = 0f
                    speechActive = false
                }
            }
            val desired = targetLevel
            // Crisp attack on voice onset, smooth release back to flat quiet baseline
            val alpha = if (desired >= smoothedLevel) 0.52f else 0.18f
            smoothedLevel += (desired - smoothedLevel) * alpha
            if (smoothedLevel < 0.005f) smoothedLevel = 0f

            // Shift scrolling energy trail across the 11 bars (~550ms sweep at 20 FPS)
            if (lastTrailShiftMs == 0L || now - lastTrailShiftMs >= 50L) {
                lastTrailShiftMs = now
                for (i in barCount - 1 downTo 1) {
                    energyTrail[i] = energyTrail[i - 1]
                }
                energyTrail[0] = smoothedLevel
            }
        }

        private var lastRxThrottleMs = 0L

        fun updateLevel(lvl: Int, speech: Boolean) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastRxThrottleMs < 40L && !speech) return
            lastRxThrottleMs = now
            lastLevelRxMs = now
            speechActive = speech
            // Keep quiet/background noise strictly flat below the quiet floor so
            // active voice capture stands out with dramatic dynamic contrast.
            targetLevel = computeTargetLevel(lvl, speech)
            if (targetLevel > 0f || smoothedLevel >= 0.005f) {
                syncLoopRunning()
                if (!tickerRunning) invalidate()
            }
        }

        fun pulseSpeechActivity() {
            val now = SystemClock.elapsedRealtime()
            lastLevelRxMs = now
            speechActive = true
            targetLevel = maxOf(targetLevel, 0.68f)
            syncLoopRunning()
            if (!tickerRunning) invalidate()
        }

        private val barCount = 11
        private val barWeights = floatArrayOf(0.34f, 0.50f, 0.66f, 0.80f, 0.93f, 1.0f, 0.93f, 0.80f, 0.66f, 0.50f, 0.34f)
        private val energyTrail = FloatArray(11)
        private var lastTrailShiftMs = 0L

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = resolveSize(dpF(74f).toInt(), widthMeasureSpec)
            val h = resolveSize(dpF(32f).toInt(), heightMeasureSpec)
            setMeasuredDimension(w, h)
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            syncLoopRunning()
        }

        override fun onDetachedFromWindow() {
            stopListeningLoop()
            super.onDetachedFromWindow()
        }

        override fun onVisibilityChanged(changedView: View, visibility: Int) {
            super.onVisibilityChanged(changedView, visibility)
            syncLoopRunning()
        }

        override fun onWindowVisibilityChanged(visibility: Int) {
            super.onWindowVisibilityChanged(visibility)
            syncLoopRunning()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val cx = w * 0.5f
            val cy = h * 0.5f
            val inset = dpF(1.5f).coerceAtMost(minOf(w, h) * 0.15f)
            capsuleRect.set(inset, inset, w - inset, h - inset)
            val innerH = capsuleRect.height()
            val capsuleRadius = innerH * 0.5f

            when (state) {
                VoiceContract.STATE_LISTENING -> {
                    val tSec = ((android.os.SystemClock.elapsedRealtime() - animStartMs).coerceAtLeast(0L)) / 1000.0
                    val voiceEnergy = ((smoothedLevel - 0.16f) / 0.84f).coerceIn(0f, 1f)

                    val isPastel = (capsuleBarColor != Color.WHITE)

                    // Outer halo glows brighter when voice is actively captured
                    val haloPad = inset * (1f - (pulseFraction * 0.5f + voiceEnergy * 0.5f).coerceIn(0f, 1f)) * 0.5f
                    haloRect.set(haloPad, haloPad, w - haloPad, h - haloPad)
                    val haloRadius = haloRect.height() * 0.5f
                    haloPaint.color = if (isPastel) capsuleBarColor else capsuleFillColor
                    val haloAlpha = if (isPastel) {
                        0.10f + 0.08f * pulseFraction + 0.16f * voiceEnergy
                    } else {
                        0.20f + 0.14f * pulseFraction + 0.28f * voiceEnergy
                    }
                    haloPaint.alpha = (haloAlpha * 255f).toInt().coerceIn(0, 255)
                    canvas.drawRoundRect(haloRect, haloRadius, haloRadius, haloPaint)

                    // Always-lit high-contrast capsule fill (+ subtle outline on light pastel capsules)
                    capsulePaint.color = capsuleFillColor
                    canvas.drawRoundRect(capsuleRect, capsuleRadius, capsuleRadius, capsulePaint)
                    if (isPastel) {
                        val sw = dpF(1.0f)
                        capsuleStrokePaint.strokeWidth = sw
                        capsuleStrokePaint.color = Color.argb(
                            104,
                            Color.red(capsuleBarColor),
                            Color.green(capsuleBarColor),
                            Color.blue(capsuleBarColor),
                        )
                        val half = sw * 0.5f
                        strokeRect.set(
                            capsuleRect.left + half,
                            capsuleRect.top + half,
                            capsuleRect.right - half,
                            capsuleRect.bottom - half,
                        )
                        val strokeRadius = strokeRect.height() * 0.5f
                        canvas.drawRoundRect(strokeRect, strokeRadius, strokeRadius, capsuleStrokePaint)
                    }

                    // 11 fine, dense high-contrast equalizer bars paired to the capsule background:
                    //  - Quiet / no voice: ultra-flat, calm baseline near center
                    //  - Active speech: high-contrast traveling wave rippling across all 11 bars
                    barPaint.color = capsuleBarColor
                    barPaint.strokeWidth = dpF(1.5f).coerceAtMost(innerH * 0.07f)
                    val spacing = dpF(4.4f).coerceAtMost(capsuleRect.width() * 0.068f)
                    val quietMinHalfH = dpF(0.45f)
                    val quietMaxHalfH = dpF(0.95f)
                    val activeMaxHalfH = innerH * 0.445f
                    val centerIdx = (barCount - 1) * 0.5f

                    for (i in 0 until barCount) {
                        val x = cx + (i - centerIdx) * spacing
                        // Ultra-flat gentle calm shimmer when silent
                        val idleWave = 0.5f + 0.5f * kotlin.math.sin(tSec * 2.4 - i * 0.48).toFloat()
                        val quietHalfH = quietMinHalfH + (quietMaxHalfH - quietMinHalfH) * idleWave * (0.45f + 0.55f * barWeights[i])

                        // Blend instantaneous voice energy with scrolling trail for crisp onset + traveling-wave motion
                        val trailEnergy = ((energyTrail[i] - 0.16f) / 0.84f).coerceIn(0f, 1f)
                        val barEnergy = (0.45f * voiceEnergy + 0.55f * trailEnergy).coerceIn(0f, 1f)

                        // Traveling multi-harmonic running wave across the 11 fine bars
                        val runPrimary = 0.5f + 0.5f * kotlin.math.sin(tSec * 16.0 - i * 0.72).toFloat()
                        val runDetail = 0.5f + 0.5f * kotlin.math.sin(tSec * 24.0 - i * 1.32).toFloat()
                        val dynamicMod = 0.22f + 0.78f * (0.65f * runPrimary + 0.35f * runDetail)
                        val activeRange = (activeMaxHalfH - quietHalfH).coerceAtLeast(0f)
                        val boostedEnergy = kotlin.math.sqrt(barEnergy.toDouble()).toFloat()
                        val halfH = (quietHalfH + activeRange * boostedEnergy * barWeights[i] * dynamicMod)
                            .coerceIn(quietMinHalfH, activeMaxHalfH)
                        canvas.drawLine(x, cy - halfH, x, cy + halfH, barPaint)
                    }
                }
                VoiceContract.STATE_TRANSCRIBING, VoiceContract.STATE_LOADING -> {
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

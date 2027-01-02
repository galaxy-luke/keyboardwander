package com.keyboardwander.settings

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.ThemeCatalog

internal enum class OnboardingVoiceStartResult {
    STARTED_BACKGROUND,
    PENDING_NOTIFICATION_PERMISSION,
    ALREADY_BUSY_OTHER,
}

/**
 * Full-screen dimmed overlay hosting the interactive post-install card Q&A wizard inside
 * [SettingsActivity]. Delegates all transitions to [OnboardingWizardStateMachine], reuses
 * existing 1:1 calibration, 26-theme catalog, background voice downloader, and the real
 * live keyboard drag-resize overlay, and finishes with [OnboardingHeartView].
 */
internal class OnboardingCardWizardOverlay(
    context: Context,
    initialPalette: ImeThemePalette,
    private val prefsProvider: () -> KeyboardWanderPrefs,
    private val voiceStateProvider: () -> VoiceDownloadState,
    private val onPlayChime: (celebrate: Boolean, muted: Boolean) -> Unit,
    private val onLaunchCalibration: (onClosed: (applied: Boolean) -> Unit) -> Boolean,
    private val onSelectTheme: (themeId: String) -> Unit,
    private val onStartVoiceBackgroundDownload: (pack: VoiceModelDownloader.Pack) -> OnboardingVoiceStartResult,
    private val onSelectAlreadyInstalledVoice: (pack: VoiceModelDownloader.Pack) -> Unit,
    private val onLaunchLiveHeightResize: () -> Boolean,
    private val onFinishLiveHeightResize: (onLoaded: (heightPercent: Int) -> Unit) -> Unit,
    private val onClosed: (completed: Boolean, focusQuickTry: Boolean) -> Unit,
) : FrameLayout(context) {

    private val stateMachine = OnboardingWizardStateMachine()
    private var activePalette: ImeThemePalette = initialPalette
    private var sysTopInsetPx: Int = 0
    private var sysBottomInsetPx: Int = 0
    private var imeBottomInsetPx: Int = 0
    private var savedThemeScrollY: Int = 0
    private var isShowing: Boolean = false
    private var suspendedForCalibration: Boolean = false
    private var showGeneration: Long = 0L

    private val cardContainer: LinearLayout
    private val topBar: LinearLayout
    private val stepBadgeTv: TextView
    private val progressDotsRow: LinearLayout
    private val progressDots = ArrayList<View>(OnboardingWizardStateMachine.TOTAL_QUESTIONS)
    private val muteBtn: TextView
    private val closeBtn: TextView
    private val contentScroll: ScrollView
    private val contentHost: LinearLayout
    private var activeHeartView: OnboardingHeartView? = null

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    private val strokePx: Float
        get() = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 1.85f, resources.displayMetrics)

    init {
        visibility = View.GONE
        isClickable = true
        isFocusable = true
        setBackgroundColor(Color.argb(186, 9, 13, 22))
        filterTouchesWhenObscured = true

        cardContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(14f), dp(18f), dp(18f))
            elevation = dp(14f).toFloat()
            background = GradientDrawable().apply { cornerRadius = dp(22f).toFloat() }
            isClickable = true
        }

        // Top progress + mute + close bar
        topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10f))
        }
        stepBadgeTv = TextView(context).apply {
            text = AppI18n.t("onb.badge.welcome", "歡迎使用")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(9f), dp(3f), dp(9f), dp(3f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
        }
        progressDotsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8f), 0, dp(8f), 0)
        }
        for (i in 0 until OnboardingWizardStateMachine.TOTAL_QUESTIONS) {
            val dot = View(context).apply {
                background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            }
            progressDots.add(dot)
            progressDotsRow.addView(
                dot,
                LinearLayout.LayoutParams(dp(14f), dp(5f)).apply {
                    if (i > 0) marginStart = dp(4f)
                },
            )
        }
        muteBtn = TextView(context).apply {
            text = AppI18n.t("onb.mute_off", "音效開")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(9f), dp(4f), dp(9f), dp(4f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            setOnClickListener {
                val st = stateMachine.toggleSoundMuted()
                styleHeaderChrome()
                if (!st.soundMuted) {
                    onPlayChime(false, false)
                }
            }
        }
        closeBtn = TextView(context).apply {
            text = "×"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.DEFAULT_BOLD
            contentDescription = AppI18n.t("onb.close_a11y", "關閉新手引導")
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL }
            setOnClickListener {
                val wasLiveResize = stateMachine.state.heightResizeActive
                stateMachine.dismissViaCancel()
                if (wasLiveResize) {
                    onFinishLiveHeightResize {}
                }
                dismiss(completed = stateMachine.state.completed, focusQuickTry = false)
            }
        }

        topBar.addView(stepBadgeTv)
        topBar.addView(progressDotsRow, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(
            muteBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(6f)
            },
        )
        topBar.addView(closeBtn, LinearLayout.LayoutParams(dp(30f), dp(30f)))

        contentHost = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        contentScroll = ScrollView(context).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(
                contentHost,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT),
            )
        }

        cardContainer.addView(topBar)
        cardContainer.addView(
            contentScroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        val maxCardW = minOf(resources.displayMetrics.widthPixels - dp(32f), dp(440f))
        addView(
            cardContainer,
            LayoutParams(maxCardW, LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
                marginStart = dp(16f)
                marginEnd = dp(16f)
            },
        )
    }

    fun isWizardActive(): Boolean = isShowing

    fun exportState(): OnboardingWizardState = stateMachine.state

    fun onViewportChanged() {
        if (isShowing) {
            updateCardPositioning()
        }
    }

    fun updateSystemInsets(topPx: Int, bottomPx: Int) {
        sysTopInsetPx = topPx
        sysBottomInsetPx = bottomPx
        updateCardPositioning()
    }

    fun updateImeBottomInset(imeBottomPx: Int) {
        if (imeBottomInsetPx == imeBottomPx) return
        imeBottomInsetPx = imeBottomPx
        if (isShowing && stateMachine.state.heightResizeActive) {
            updateCardPositioning()
        }
    }

    fun applyPalette(palette: ImeThemePalette) {
        activePalette = palette
        if (isShowing && !suspendedForCalibration) {
            renderCurrentStep(animate = false)
        }
    }

    fun open() {
        animate().cancel()
        contentHost.animate().cancel()
        showGeneration++
        stateMachine.reset(preserveMute = true)
        savedThemeScrollY = 0
        isShowing = true
        suspendedForCalibration = false
        visibility = View.VISIBLE
        alpha = 0f
        renderCurrentStep(animate = false)
        val animEnabled = runCatching { ValueAnimator.areAnimatorsEnabled() }.getOrDefault(true)
        if (animEnabled) {
            animate().alpha(1f).setDuration(200L).setInterpolator(DecelerateInterpolator()).start()
        } else {
            alpha = 1f
        }
        onPlayChime(false, stateMachine.state.soundMuted)
    }

    fun restoreAndOpen(savedState: OnboardingWizardState) {
        animate().cancel()
        contentHost.animate().cancel()
        showGeneration++
        stateMachine.restoreState(savedState)
        savedThemeScrollY = 0
        isShowing = true
        suspendedForCalibration = false
        visibility = View.VISIBLE
        alpha = 1f
        renderCurrentStep(animate = false)
    }

    /** Handles Android Back button cleanly while the wizard overlay is visible. */
    fun handleBackPress(): Boolean {
        if (!isShowing || suspendedForCalibration) return false
        val wasLiveResize = stateMachine.state.heightResizeActive
        stateMachine.dismissViaCancel()
        if (wasLiveResize) {
            onFinishLiveHeightResize {}
        }
        dismiss(completed = stateMachine.state.completed, focusQuickTry = false)
        return true
    }

    fun dismissNowSilently() {
        animate().cancel()
        contentHost.animate().cancel()
        showGeneration++
        if (!isShowing) return
        isShowing = false
        suspendedForCalibration = false
        activeHeartView?.stopAnimation()
        activeHeartView = null
        visibility = View.GONE
        alpha = 1f
    }

    override fun onDetachedFromWindow() {
        animate().cancel()
        contentHost.animate().cancel()
        activeHeartView?.stopAnimation()
        activeHeartView = null
        super.onDetachedFromWindow()
    }

    private fun dismiss(completed: Boolean, focusQuickTry: Boolean) {
        if (!isShowing) return
        animate().cancel()
        contentHost.animate().cancel()
        val gen = ++showGeneration
        isShowing = false
        suspendedForCalibration = false
        activeHeartView?.stopAnimation()
        activeHeartView = null
        val animEnabled = runCatching { ValueAnimator.areAnimatorsEnabled() }.getOrDefault(true)
        if (animEnabled) {
            animate()
                .alpha(0f)
                .setDuration(170L)
                .withEndAction {
                    if (gen != showGeneration) return@withEndAction
                    visibility = View.GONE
                    alpha = 1f
                    onClosed(completed, focusQuickTry)
                }
                .start()
        } else {
            visibility = View.GONE
            onClosed(completed, focusQuickTry)
        }
    }

    private fun updateCardPositioning() {
        val lp = cardContainer.layoutParams as? LayoutParams ?: return
        val dm = resources.displayMetrics
        val maxCardW = minOf(dm.widthPixels - dp(32f), dp(440f)).coerceAtLeast(dp(260f))
        lp.width = maxCardW
        val scrollLp = contentScroll.layoutParams as? LinearLayout.LayoutParams
        val inLiveResize = stateMachine.state.step == OnboardingStep.HEIGHT &&
            stateMachine.state.heightResizeActive
        topBar.visibility = View.VISIBLE
        if (inLiveResize) {
            // Keep a full dark dimmed scrim covering the Settings UI behind the keyboard so the
            // screen stays calm and focused. Android's IME window sits ABOVE this Activity window,
            // so the real keyboard remains 100% directly draggable; isFocusable=false prevents
            // accidental taps on the dimmed backdrop from stealing focus from quickTryInput.
            setBackgroundColor(Color.argb(212, 9, 13, 22))
            isClickable = true
            isFocusable = false
            cardContainer.setPadding(dp(16f), dp(12f), dp(16f), dp(14f))
            (cardContainer.background as? GradientDrawable)?.cornerRadius = dp(20f).toFloat()
            val reservedBottomPx = if (imeBottomInsetPx > 0) {
                imeBottomInsetPx + dp(12f)
            } else {
                maxOf(sysBottomInsetPx + dp(16f), (dm.heightPixels * 0.42f).toInt())
            }
            setPadding(0, sysTopInsetPx + dp(10f), 0, reservedBottomPx)
            lp.gravity = Gravity.CENTER
            lp.topMargin = 0
            lp.bottomMargin = 0
            if (scrollLp != null) {
                val maxScrollH = (dm.heightPixels - sysTopInsetPx - reservedBottomPx - dp(92f))
                    .coerceAtLeast(dp(96f))
                contentScroll.measure(
                    MeasureSpec.makeMeasureSpec(maxCardW - dp(32f), MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                )
                val targetH = if (contentScroll.measuredHeight > maxScrollH) {
                    maxScrollH
                } else {
                    LinearLayout.LayoutParams.WRAP_CONTENT
                }
                if (scrollLp.height != targetH) {
                    scrollLp.height = targetH
                    contentScroll.layoutParams = scrollLp
                }
            }
        } else {
            setBackgroundColor(Color.argb(186, 9, 13, 22))
            isClickable = true
            isFocusable = true
            cardContainer.setPadding(dp(18f), dp(14f), dp(18f), dp(18f))
            (cardContainer.background as? GradientDrawable)?.cornerRadius = dp(22f).toFloat()
            setPadding(0, sysTopInsetPx + dp(16f), 0, sysBottomInsetPx + dp(16f))
            lp.gravity = Gravity.CENTER
            lp.topMargin = 0
            lp.bottomMargin = 0
            if (scrollLp != null && scrollLp.height != LinearLayout.LayoutParams.WRAP_CONTENT) {
                scrollLp.height = LinearLayout.LayoutParams.WRAP_CONTENT
                contentScroll.layoutParams = scrollLp
            }
        }
        cardContainer.layoutParams = lp
    }

    private fun styleHeaderChrome() {
        val p = activePalette
        val st = stateMachine.state
        (cardContainer.background as? GradientDrawable)?.apply {
            setColor(p.appSurface)
            setStroke(dp(1.2f), p.appBorder)
        }

        stepBadgeTv.text = when (st.step) {
            OnboardingStep.ENTRY -> AppI18n.t("onb.badge.welcome", "歡迎使用")
            OnboardingStep.CALIBRATION -> AppI18n.tf("onb.badge.step", "第 {step} / 4 題", "step" to 1)
            OnboardingStep.THEME -> AppI18n.tf("onb.badge.step", "第 {step} / 4 題", "step" to 2)
            OnboardingStep.VOICE_MODEL -> AppI18n.tf("onb.badge.step", "第 {step} / 4 題", "step" to 3)
            OnboardingStep.HEIGHT -> AppI18n.tf("onb.badge.step", "第 {step} / 4 題", "step" to 4)
            OnboardingStep.COMPLETE -> AppI18n.t("onb.badge.done", "設定完成")
        }
        stepBadgeTv.setTextColor(p.candPrimaryText)
        (stepBadgeTv.background as? GradientDrawable)?.setColor(p.candPrimaryBg)

        progressDotsRow.visibility = if (st.isQuestionStep) View.VISIBLE else View.INVISIBLE
        val activeIdx = st.stepIndexOneBased
        for (i in progressDots.indices) {
            val dot = progressDots[i]
            val reached = (i + 1) <= activeIdx
            val current = (i + 1) == activeIdx
            val w = if (current) dp(22f) else dp(12f)
            (dot.layoutParams as? LinearLayout.LayoutParams)?.width = w
            (dot.background as? GradientDrawable)?.setColor(
                if (reached) p.accentBg else p.appBorder,
            )
            dot.requestLayout()
        }

        muteBtn.text = if (st.soundMuted) {
            AppI18n.t("onb.mute_on", "靜音中")
        } else {
            AppI18n.t("onb.mute_off", "音效開")
        }
        muteBtn.setTextColor(if (st.soundMuted) p.appTextSecondary else p.candPrimaryText)
        (muteBtn.background as? GradientDrawable)?.apply {
            setColor(if (st.soundMuted) p.appBg else p.candPrimaryBg)
            setStroke(dp(1f), p.appBorder)
        }

        closeBtn.setTextColor(p.appTextSecondary)
        (closeBtn.background as? GradientDrawable)?.apply {
            setColor(p.appBg)
            setStroke(dp(1f), p.appBorder)
        }
    }

    private fun renderCurrentStep(animate: Boolean) {
        activeHeartView?.stopAnimation()
        activeHeartView = null
        styleHeaderChrome()

        contentHost.removeAllViews()
        val st = stateMachine.state
        when (st.step) {
            OnboardingStep.ENTRY -> buildEntryStep(contentHost)
            OnboardingStep.CALIBRATION -> buildCalibrationStep(contentHost)
            OnboardingStep.THEME -> buildThemeStep(contentHost, st.themePickerExpanded)
            OnboardingStep.VOICE_MODEL -> buildVoiceStep(contentHost)
            OnboardingStep.HEIGHT -> buildHeightStep(contentHost, st.heightResizeActive)
            OnboardingStep.COMPLETE -> buildCompleteStep(contentHost, st)
        }
        updateCardPositioning()

        if (animate && runCatching { ValueAnimator.areAnimatorsEnabled() }.getOrDefault(true)) {
            contentHost.alpha = 0f
            contentHost.translationX = dp(20f).toFloat()
            contentHost.animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(210L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        } else {
            contentHost.alpha = 1f
            contentHost.translationX = 0f
        }
    }

    // -------------------------------------------------------------------------
    // Step 0: Entry Card
    // -------------------------------------------------------------------------
    private fun buildEntryStep(parent: LinearLayout) {
        val p = activePalette
        val logoIv = ImageView(context).apply {
            setImageDrawable(KeyboardWanderLogoDrawable(dp(54f), p.accentBg, p.accentText))
        }
        parent.addView(
            logoIv,
            LinearLayout.LayoutParams(dp(54f), dp(54f)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(4f)
                bottomMargin = dp(10f)
            },
        )
        parent.addView(
            makeHeadline(AppI18n.t("onb.entry.title", "鍵盤已啟用！怎麼開始最順手？"), centered = true),
        )
        parent.addView(
            makeSubtitle(
                AppI18n.t("onb.entry.sub", "您可以直接開始打字，或跟著 4 張小卡片依序把感應區、色系、離線語音與鍵盤高度一次調到位。"),
                centered = true,
            ),
        )

        parent.addView(
            makeChoiceCard(
                title = AppI18n.t("onb.entry.skip_t", "我要立馬使用，回頭再自行檢驗"),
                subtitle = AppI18n.t("onb.entry.skip_s", "立刻開始打字，所有設定之後都能在設定頁自由調整或重開引導"),
                accent = false,
            ) {
                playTap()
                stateMachine.chooseUseImmediately()
                dismiss(completed = false, focusQuickTry = false)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = dp(14f)
                    bottomMargin = dp(10f)
                }
            },
        )

        parent.addView(
            makeChoiceCard(
                title = AppI18n.t("onb.entry.guide_t", "逐一引導設定（4 題快速完成）"),
                subtitle = AppI18n.t("onb.entry.guide_s", "依序問答：感應檢測 → 顏色樣式 → 離線語音 → 鍵盤高度"),
                accent = true,
            ) {
                playTap()
                stateMachine.chooseStepByStep()
                renderCurrentStep(animate = true)
            },
        )
    }

    // -------------------------------------------------------------------------
    // Step 1: Touch Bias Smart Calibration
    // -------------------------------------------------------------------------
    private fun buildCalibrationStep(parent: LinearLayout) {
        parent.addView(makeStepIconBadge(SettingsIcon.SLIDERS, AppI18n.t("onb.s1.badge", "按鍵感應智慧檢測")))
        parent.addView(makeHeadline(AppI18n.t("onb.s1.title", "是否要進行「按鍵感應檢測」？")))
        parent.addView(
            makeSubtitle(
                AppI18n.t("onb.s1.sub", "左右手與上下排按鍵的觸碰視覺落點各有細微落差。花約 20 秒自然點擊全鍵盤隨機按鍵，系統自動建立 12 區補償、減少誤觸。"),
            ),
        )

        parent.addView(
            makePrimaryButton(AppI18n.t("onb.s1.yes", "是，立即進行智慧檢測")) {
                playTap()
                suspendedForCalibration = true
                visibility = View.GONE
                val launched = onLaunchCalibration { applied ->
                    suspendedForCalibration = false
                    if (!isShowing) return@onLaunchCalibration
                    visibility = View.VISIBLE
                    stateMachine.onCalibrationClosed(applied)
                    playTap()
                    renderCurrentStep(animate = true)
                }
                if (!launched) {
                    suspendedForCalibration = false
                    visibility = View.VISIBLE
                    stateMachine.skipCalibration()
                    renderCurrentStep(animate = true)
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = dp(16f)
                    bottomMargin = dp(8f)
                }
            },
        )

        parent.addView(
            makeSecondaryButton(AppI18n.t("onb.s1.skip", "先跳過，進入下一題")) {
                playTap()
                stateMachine.skipCalibration()
                renderCurrentStep(animate = true)
            },
        )
    }

    // -------------------------------------------------------------------------
    // Step 2: Color Theme Selection (26 themes inline)
    // -------------------------------------------------------------------------
    private fun buildThemeStep(parent: LinearLayout, expanded: Boolean) {
        val p = activePalette
        parent.addView(makeStepIconBadge(SettingsIcon.PALETTE, AppI18n.t("onb.s2.badge", "鍵盤顏色樣式")))
        parent.addView(makeHeadline(AppI18n.t("onb.s2.title", "是否要選擇鍵盤顏色樣式？")))

        val curThemeLabel = if (prefsProvider().themeId == ThemeCatalog.SYSTEM_AUTO_ID) {
            AppI18n.tf("onb.s2.follow_cur", "跟隨系統（{name}）", "name" to ThemeCatalog.localizedName(p))
        } else {
            ThemeCatalog.localizedName(p)
        }

        if (!expanded) {
            parent.addView(
                makeSubtitle(
                    AppI18n.tf("onb.s2.sub", "內建 26 款通過 WCAG AA 對比度驗證的深淺色系（目前：{name}），點擊即可即時換膚試看。", "name" to curThemeLabel),
                ),
            )
            parent.addView(
                makePrimaryButton(AppI18n.t("onb.s2.yes", "是，挑選喜歡色系")) {
                    playTap()
                    stateMachine.expandThemePicker()
                    renderCurrentStep(animate = true)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = dp(16f)
                        bottomMargin = dp(8f)
                    }
                },
            )
            parent.addView(
                makeSecondaryButton(AppI18n.t("onb.s2.skip", "先用目前色系，下一題")) {
                    playTap()
                    stateMachine.skipTheme()
                    renderCurrentStep(animate = true)
                },
            )
            return
        }

        // Expanded inline 26-theme picker
        val curPrefs = prefsProvider()
        val isAuto = curPrefs.themeId == ThemeCatalog.SYSTEM_AUTO_ID
        val autoPill = TextView(context).apply {
            text = if (isAuto) {
                AppI18n.tf("onb.s2.auto_on", "✓ 跟隨系統深淺模式（使用中 · {name}）", "name" to ThemeCatalog.localizedName(p))
            } else {
                AppI18n.t("onb.s2.auto_off", "跟隨系統深淺模式（海鹽薄荷 / 深海靜青）")
            }
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (isAuto) p.accentText else p.appTextPrimary)
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            background = GradientDrawable().apply {
                cornerRadius = dp(10f).toFloat()
                setColor(if (isAuto) p.accentBg else p.appBg)
                if (!isAuto) setStroke(dp(1f), p.appBorder)
            }
            setOnClickListener {
                playTap()
                stateMachine.recordThemeSelected(AppI18n.t("search.badge.follow_sys", "跟隨系統"))
                val before = activePalette
                onSelectTheme(ThemeCatalog.SYSTEM_AUTO_ID)
                // Only re-render directly if activePalette did not change (otherwise applyPalette already re-rendered)
                if (activePalette == before) {
                    renderCurrentStep(animate = false)
                }
            }
        }
        parent.addView(
            autoPill,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(8f)
                bottomMargin = dp(8f)
            },
        )

        val gridCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val themes = ThemeCatalog.all
        var idx = 0
        while (idx < themes.size) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            for (col in 0..1) {
                val t = themes.getOrNull(idx + col)
                if (t != null) {
                    val selected = !isAuto && curPrefs.themeId == t.id
                    val tile = buildCompactThemeTile(t, selected)
                    row.addView(
                        tile,
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (col == 0) marginEnd = dp(6f)
                        },
                    )
                } else {
                    row.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                }
            }
            gridCol.addView(
                row,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(6f) },
            )
            idx += 2
        }

        val maxGridH = minOf(dp(250f), (resources.displayMetrics.heightPixels * 0.34f).toInt())
        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            addView(gridCol)
            setOnScrollChangeListener { _, _, scrollY, _, _ ->
                savedThemeScrollY = scrollY
            }
        }
        if (savedThemeScrollY > 0) {
            val restoreY = savedThemeScrollY
            scroll.post { scroll.scrollTo(0, restoreY) }
        }
        parent.addView(
            scroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, maxGridH).apply {
                bottomMargin = dp(10f)
            },
        )

        parent.addView(
            makePrimaryButton(AppI18n.tf("onb.s2.confirm", "選好了（{name}），下一題 →", "name" to curThemeLabel)) {
                playTap()
                stateMachine.confirmThemeAndNext()
                renderCurrentStep(animate = true)
            },
        )
    }

    private fun buildCompactThemeTile(theme: ImeThemePalette, selected: Boolean): LinearLayout {
        val p = activePalette
        val swatchRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for (dotColor in listOf(theme.imeBg, theme.keyBg, theme.accentBg)) {
            val dot = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(dotColor)
                    setStroke(dp(0.8f), p.appBorder)
                }
            }
            swatchRow.addView(
                dot,
                LinearLayout.LayoutParams(dp(11f), dp(11f)).apply { marginEnd = dp(3f) },
            )
        }
        val nameTv = TextView(context).apply {
            val localizedName = ThemeCatalog.localizedName(theme)
            text = if (selected) "✓ $localizedName" else localizedName
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            setTextColor(if (selected) p.accentBg else p.appTextPrimary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(4f), 0, 0, 0)
        }
        swatchRow.addView(nameTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(9f), dp(9f), dp(9f), dp(9f))
            background = GradientDrawable().apply {
                cornerRadius = dp(11f).toFloat()
                setColor(if (selected) p.candPrimaryBg else p.appBg)
                setStroke(if (selected) dp(1.8f) else dp(1f), if (selected) p.accentBg else p.appBorder)
            }
            addView(swatchRow)
            setOnClickListener {
                playTap()
                stateMachine.recordThemeSelected(ThemeCatalog.localizedName(theme))
                val before = activePalette
                onSelectTheme(theme.id)
                if (activePalette == before) {
                    renderCurrentStep(animate = false)
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Step 3: Offline Voice Model Selection (Background Download)
    // -------------------------------------------------------------------------
    private fun buildVoiceStep(parent: LinearLayout) {
        val p = activePalette
        val voiceState = voiceStateProvider()
        parent.addView(makeStepIconBadge(SettingsIcon.MIC, AppI18n.t("onb.s3.badge", "100% 離線語音模型")))
        parent.addView(makeHeadline(AppI18n.t("onb.s3.title", "是否要選擇離線語音模型？")))

        // Reassurance callout: background download does NOT block continuing
        val bgHintCard = TextView(context).apply {
            text = AppI18n.t("onb.s3.bg_hint", "下載模型會在背景自動進行（HTTPS + SHA-512 驗證），您點選後可直接進入下一題與正常打字，無需停在畫面等待；下載完畢飛航模式也能離線語音輸入。")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setTextColor(p.candPrimaryText)
            setPadding(dp(11f), dp(9f), dp(11f), dp(9f))
            background = GradientDrawable().apply {
                cornerRadius = dp(11f).toFloat()
                setColor(p.candPrimaryBg)
                setStroke(dp(1f), p.appBorder)
            }
        }
        parent.addView(
            bgHintCard,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(8f)
                bottomMargin = dp(10f)
            },
        )

        fun addPackOption(pack: VoiceModelDownloader.Pack, ramBadge: String, highlight: Boolean) {
            val installed = voiceState.isPackInstalled(pack)
            val downloadingThis = voiceState.isBusy && voiceState.activePack == pack
            val actionHint = when {
                installed -> AppI18n.t("onb.s3.act_installed", "已安裝 · 直接選用並繼續 →")
                downloadingThis -> AppI18n.t("onb.s3.act_downloading", "背景下載中 · 繼續下一題 →")
                else -> AppI18n.tf("onb.s3.act_start_dl", "點選開始背景下載（~{mb} MB）→", "mb" to pack.approxMb)
            }
            val packName = pack.localizedDisplayName()
            val card = makeChoiceCard(
                title = "${pack.localizedTierLabel()} · $packName",
                subtitle = "$ramBadge\n$actionHint",
                accent = highlight,
            ) {
                playTap()
                val label = when {
                    installed -> {
                        onSelectAlreadyInstalledVoice(pack)
                        AppI18n.tf("onb.s3.lbl_selected", "{name}（已選用）", "name" to packName)
                    }
                    downloadingThis -> AppI18n.tf("onb.s3.lbl_downloading", "{name}（背景下載中）", "name" to packName)
                    else -> {
                        when (onStartVoiceBackgroundDownload(pack)) {
                            OnboardingVoiceStartResult.STARTED_BACKGROUND ->
                                AppI18n.tf("onb.s3.lbl_downloading", "{name}（背景下載中）", "name" to packName)
                            OnboardingVoiceStartResult.PENDING_NOTIFICATION_PERMISSION ->
                                AppI18n.tf("onb.s3.lbl_queued", "{name}（已排程下載）", "name" to packName)
                            OnboardingVoiceStartResult.ALREADY_BUSY_OTHER ->
                                AppI18n.tf(
                                    "onb.s3.lbl_downloading",
                                    "{name}（背景下載中）",
                                    "name" to (voiceState.activePack?.localizedDisplayName()
                                        ?: AppI18n.t("onb.s3.fallback_model", "語音模型")),
                                )
                        }
                    }
                }
                stateMachine.chooseVoiceModel(label)
                renderCurrentStep(animate = true)
            }
            parent.addView(
                card,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(8f) },
            )
        }

        addPackOption(
            pack = VoiceModelDownloader.Pack.ZIPFORMER_CTC_ZH,
            ramBadge = AppI18n.t("onb.s3.mid_desc", "全機型首選推薦 · 僅 ~168 MB、中英混說極準＋自動標點、極速省電"),
            highlight = true,
        )
        addPackOption(
            pack = VoiceModelDownloader.Pack.FIRERED_ASR2_CTC,
            ramBadge = AppI18n.t("onb.s3.high_desc", "12 GB RAM 以上旗艦推薦 · 支援中英混說、台語／粵語與多國口音"),
            highlight = false,
        )

        parent.addView(
            makeSecondaryButton(AppI18n.t("onb.s3.skip", "暫不下載，進入下一題")) {
                playTap()
                stateMachine.skipVoiceModel()
                renderCurrentStep(animate = true)
            },
        )
    }

    // -------------------------------------------------------------------------
    // Step 4: Keyboard Height Adjustment (Reuses Real Live Keyboard Resize)
    // -------------------------------------------------------------------------
    private fun buildHeightStep(parent: LinearLayout, liveResizeActive: Boolean) {
        val p = activePalette
        if (!liveResizeActive) {
            parent.addView(makeStepIconBadge(SettingsIcon.KEYBOARD, AppI18n.t("onb.s4.badge", "鍵盤高度微調")))
            val curH = prefsProvider().heightPercent.coerceIn(
                KeyboardWanderPrefs.HEIGHT_MIN_PERCENT,
                KeyboardWanderPrefs.HEIGHT_MAX_PERCENT,
            )
            parent.addView(makeHeadline(AppI18n.t("onb.s4.title", "最後一題：是否要調整鍵盤高度？")))
            parent.addView(
                makeSubtitle(
                    AppI18n.tf("onb.s4.sub", "目前高度為 {pct}%。點擊下方直接叫出真實鍵盤，與設定頁「調整鍵盤尺寸」完全相同，上下拖拉拉桿即可即時調整。", "pct" to curH),
                ),
            )
            parent.addView(
                makePrimaryButton(AppI18n.t("onb.s4.yes", "是，開啟真實鍵盤拖拉調整")) {
                    playTap()
                    if (onLaunchLiveHeightResize()) {
                        stateMachine.enterLiveHeightResize()
                        renderCurrentStep(animate = false)
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = dp(16f)
                        bottomMargin = dp(8f)
                    }
                },
            )
            parent.addView(
                makeSecondaryButton(AppI18n.tf("onb.s4.skip", "維持目前高度（{pct}%），完成設定", "pct" to curH)) {
                    stateMachine.skipHeight()
                    renderCurrentStep(animate = true)
                    onPlayChime(true, stateMachine.state.soundMuted)
                },
            )
            return
        }

        // Guided focus card centered inside the dimmed backdrop above the real draggable keyboard
        parent.addView(
            TextView(context).apply {
                text = AppI18n.t("onb.s4.live_title", "請直接拖拉下方鍵盤調整高度")
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(p.appTextPrimary)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(2f) }
            },
        )

        val stepsBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply {
                cornerRadius = dp(12f).toFloat()
                setColor(p.appBg)
                setStroke(dp(1f), p.appBorder)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(10f)
                bottomMargin = dp(12f)
            }
        }
        val guideLines = listOf(
            AppI18n.t("onb.s4.live_1", "① 上下拖拉下方紅框邊緣，調整到最順手的高度"),
            AppI18n.t("onb.s4.live_2", "② 調好後點鍵盤上的「確定」套用尺寸"),
            AppI18n.t("onb.s4.live_3", "③ 點下方按鈕結束引導並開始使用"),
        )
        guideLines.forEachIndexed { idx, line ->
            stepsBox.addView(
                TextView(context).apply {
                    text = line
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
                    setTextColor(if (idx == 0) p.appTextPrimary else p.appTextSecondary)
                    typeface = if (idx == 0) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    setLineSpacing(dp(2f).toFloat(), 1f)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        if (idx > 0) topMargin = dp(4f)
                    }
                },
            )
        }
        parent.addView(stepsBox)

        parent.addView(
            makePrimaryButton(AppI18n.t("onb.s4.live_done", "調好了，完成設定 →")) {
                val gen = showGeneration
                onFinishLiveHeightResize { latestHeightPct ->
                    if (!isShowing || gen != showGeneration) return@onFinishLiveHeightResize
                    stateMachine.confirmHeightAndFinish(latestHeightPct)
                    renderCurrentStep(animate = true)
                    onPlayChime(true, stateMachine.state.soundMuted)
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(6f) }
            },
        )
        parent.addView(
            makeSecondaryButton(AppI18n.t("onb.s4.live_skip", "不調整，直接完成")) {
                val gen = showGeneration
                onFinishLiveHeightResize { _ ->
                    if (!isShowing || gen != showGeneration) return@onFinishLiveHeightResize
                    stateMachine.skipHeight()
                    renderCurrentStep(animate = true)
                    onPlayChime(true, stateMachine.state.soundMuted)
                }
            },
        )
    }

    // -------------------------------------------------------------------------
    // Step 5: Completion Heart Celebration Card
    // -------------------------------------------------------------------------
    private fun buildCompleteStep(parent: LinearLayout, st: OnboardingWizardState) {
        val p = activePalette
        val heartView = OnboardingHeartView(context).apply {
            setThemeAccent(p.accentBg, p.isDark)
        }
        activeHeartView = heartView
        parent.addView(
            heartView,
            LinearLayout.LayoutParams(dp(132f), dp(132f)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(2f)
                bottomMargin = dp(4f)
            },
        )
        heartView.startAnimation()

        parent.addView(makeHeadline(AppI18n.t("onb.done.title", "已完成設定！"), centered = true))
        parent.addView(
            makeSubtitle(
                AppI18n.t("onb.done.sub", "鍵盤漫遊已經為您調校就緒，享受流暢、隱私又零廣告的打字體驗吧！"),
                centered = true,
            ),
        )

        val highlights = st.buildCompletionHighlights()
        val summaryBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            background = GradientDrawable().apply {
                cornerRadius = dp(12f).toFloat()
                setColor(p.candPrimaryBg)
                setStroke(dp(1f), p.appBorder)
            }
        }
        highlights.forEachIndexed { idx, line ->
            val tv = TextView(context).apply {
                text = "✓  $line"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(p.candPrimaryText)
                setLineSpacing(dp(2f).toFloat(), 1f)
            }
            summaryBox.addView(
                tv,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { if (idx > 0) topMargin = dp(4f) },
            )
        }
        parent.addView(
            summaryBox,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(12f)
                bottomMargin = dp(14f)
            },
        )

        parent.addView(
            makePrimaryButton(AppI18n.t("onb.done.start", "開始使用")) {
                playTap()
                dismiss(completed = true, focusQuickTry = true)
            },
        )
    }

    // -------------------------------------------------------------------------
    // Shared UI Builders
    // -------------------------------------------------------------------------
    private fun playTap() {
        onPlayChime(false, stateMachine.state.soundMuted)
    }

    private fun makeStepIconBadge(icon: SettingsIcon, label: String): LinearLayout {
        val p = activePalette
        val drawable = SettingsIconDrawable(icon, dp(16f), p.accentBg, strokePx)
        val tv = TextView(context).apply {
            text = label
            setCompoundDrawables(drawable, null, null, null)
            compoundDrawablePadding = dp(6f)
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.accentBg)
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2f), 0, dp(6f))
            addView(tv)
        }
    }

    private fun makeHeadline(text: String, centered: Boolean = false): TextView =
        TextView(context).apply {
            this.text = text
            gravity = if (centered) Gravity.CENTER else Gravity.START
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(activePalette.appTextPrimary)
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(0, 0, 0, dp(6f))
        }

    private fun makeSubtitle(text: String, centered: Boolean = false): TextView =
        TextView(context).apply {
            this.text = text
            gravity = if (centered) Gravity.CENTER else Gravity.START
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(activePalette.appTextSecondary)
            setLineSpacing(dp(2.5f).toFloat(), 1f)
        }

    private fun makeChoiceCard(
        title: String,
        subtitle: String,
        accent: Boolean,
        onClick: () -> Unit,
    ): LinearLayout {
        val p = activePalette
        val titleTv = TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (accent) p.accentText else p.appTextPrimary)
        }
        val subTv = TextView(context).apply {
            text = subtitle
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(2f).toFloat(), 1f)
            // Keep full opaque accentText so WCAG AA (>= 4.5:1) holds across all 26 themes
            setTextColor(if (accent) p.accentText else p.appTextSecondary)
            setPadding(0, dp(3f), 0, 0)
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            background = GradientDrawable().apply {
                cornerRadius = dp(14f).toFloat()
                setColor(if (accent) p.accentBg else p.appBg)
                if (!accent) setStroke(dp(1.2f), p.appBorder)
            }
            addView(titleTv)
            addView(subTv)
            setOnClickListener { onClick() }
        }
    }

    private fun makePrimaryButton(label: String, onClick: () -> Unit): TextView {
        val p = activePalette
        return TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.accentText)
            minimumHeight = dp(46f)
            setPadding(dp(16f), dp(11f), dp(16f), dp(11f))
            background = GradientDrawable().apply {
                cornerRadius = dp(13f).toFloat()
                setColor(p.accentBg)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun makeSecondaryButton(label: String, onClick: () -> Unit): TextView {
        val p = activePalette
        return TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.appTextSecondary)
            minimumHeight = dp(42f)
            setPadding(dp(14f), dp(9f), dp(14f), dp(9f))
            background = GradientDrawable().apply {
                cornerRadius = dp(12f).toFloat()
                setColor(p.appBg)
                setStroke(dp(1f), p.appBorder)
            }
            setOnClickListener { onClick() }
        }
    }
}

/**
 * Shared prominent, always-visible banner card launching the 4-step post-install onboarding
 * card wizard from both Basic (`基本`) and Advanced (`進階`) tabs so users who skip the
 * initial wizard always have an unmistakable entry point to re-run it.
 */
internal fun buildOnboardingGuideBanner(
    context: Context,
    themeAppliers: MutableList<(ImeThemePalette) -> Unit>,
    onClick: () -> Unit,
): LinearLayout {
    fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, context.resources.displayMetrics).toInt()
    val strokePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 1.85f, context.resources.displayMetrics)

    val iconDrawable = SettingsIconDrawable(SettingsIcon.SLIDERS, dp(18f), 0, strokePx)
    val iconBadge = ImageView(context).apply {
        setImageDrawable(iconDrawable)
        scaleType = ImageView.ScaleType.CENTER
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL }
    }
    val titleTv = TextView(context).apply {
        text = AppI18n.t("basic.wiz.guide_btn", "新手引導")
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
        typeface = Typeface.DEFAULT_BOLD
    }
    val subTv = TextView(context).apply {
        text = AppI18n.t("search.leaf.onboard.hint", "用 4 張問答卡快速重新設定")
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setLineSpacing(dp(1.5f).toFloat(), 1f)
    }
    val textCol = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(11f), 0, dp(10f), 0)
        addView(titleTv)
        addView(subTv)
    }
    val actionPill = TextView(context).apply {
        text = "→"
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
        background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
    }

    val card = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(58f)
        setPadding(dp(13f), dp(11f), dp(13f), dp(11f))
        background = GradientDrawable().apply { cornerRadius = dp(14f).toFloat() }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(12f) }
        setOnClickListener { onClick() }
        addView(iconBadge, LinearLayout.LayoutParams(dp(36f), dp(36f)))
        addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(
            actionPill,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )
    }

    themeAppliers.add { p ->
        (card.background as? GradientDrawable)?.apply {
            setColor(p.candPrimaryBg)
            setStroke(dp(1.4f), p.accentBg)
        }
        (iconBadge.background as? GradientDrawable)?.setColor(p.accentBg)
        iconDrawable.setIconColor(p.accentText)
        titleTv.setTextColor(p.candPrimaryText)
        subTv.setTextColor(p.appTextSecondary)
        (actionPill.background as? GradientDrawable)?.setColor(p.accentBg)
        actionPill.setTextColor(p.accentText)
    }
    return card
}

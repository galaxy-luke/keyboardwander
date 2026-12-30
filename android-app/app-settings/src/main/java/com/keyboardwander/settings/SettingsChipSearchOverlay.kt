package com.keyboardwander.settings

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.KeyboardWanderPrefs

/**
 * Floating bottom-left auto-fading 「帶我去」 compass capsule + one-question-per-page guide sheet.
 *
 * Ergonomic & accessibility invariants:
 *  - Pure native Android Canvas vector icons (`SettingsIconDrawable`, zero system Emoji).
 *  - Capsule idles down to [SettingsSearchCatalog.FAB_IDLE_ALPHA] (80% visible) after 3.5s.
 *  - Tapping the capsule immediately snaps to `1.0f` AND opens the guide in ONE tap.
 *  - Auto-hides cleanly whenever IME keyboard, Preview Overlay, or Onboarding Wizard is active.
 *  - The sheet is always light ([GuideSheetColors]) so it stands apart from dark-themed Settings.
 *  - Sheet height wraps snugly to content up to 78% of the live host window (API 37 multi-window safe).
 *  - Uses `ViewOverlay` for the 1.25s landing highlight pulse so target backgrounds are never mutated.
 */
internal class SettingsChipSearchOverlay(
    private val context: Context,
    initialPalette: ImeThemePalette,
    private val prefsProvider: () -> KeyboardWanderPrefs,
    private val onSelectTarget: (SettingsSearchTarget) -> Unit,
    private val onModalVisibilityChanged: (isOpen: Boolean) -> Unit,
    private val onOpenAppLanguagePicker: () -> Unit = {},
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val density: Float get() = context.resources.displayMetrics.density
    private val strokePx: Float get() = 1.85f * density

    private var palette: ImeThemePalette = initialPalette
    private var state: SettingsSearchModalState = SettingsSearchModalState()
    private var sysLeftInsetPx: Int = 0
    private var sysTopInsetPx: Int = 0
    private var sysRightInsetPx: Int = 0
    private var sysBottomInsetPx: Int = 0
    private var extraBottomOffsetPx: Int = 0
    private var obstructed: Boolean = false
    private var fabFadeAnimator: ValueAnimator? = null
    private var activeHighlightCancel: (() -> Unit)? = null
    private var modalAnimGeneration: Int = 0

    private val fabIdleRunnable = Runnable { fadeFabToIdle() }

    // 1. Floating Bottom-Left Capsule View (Vector Compass + 「帶我去」)
    private val fabIcon = SettingsIconDrawable(SettingsSearchCatalog.FAB_ICON, dp(19f), palette.accentText, strokePx)
    private val fabLabel = TextView(context).apply {
        text = SettingsSearchCatalog.fabLabel()
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = Typeface.DEFAULT_BOLD
        maxLines = 1
    }
    val fabView: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        isFocusable = true
        contentDescription = AppI18n.t("search.fab_a11y", "帶我去：一步一步找到想調的設定")
        elevation = dp(8f).toFloat()
        minimumHeight = dp(44f)
        setPadding(dp(13f), dp(9f), dp(16f), dp(9f))
        background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
        val iconView = ImageView(context).apply {
            setImageDrawable(fabIcon)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        addView(iconView, LinearLayout.LayoutParams(dp(20f), dp(20f)).apply { marginEnd = dp(6f) })
        addView(fabLabel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setOnClickListener {
            openModal()
        }
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                if (!obstructed && !state.isOpen) {
                    wakeFabAndScheduleIdle()
                }
            }

            override fun onViewDetachedFromWindow(v: View) {
                cancelFabFade()
            }
        })
    }

    // 2. Fullscreen Dimmed Scrim + Light Bottom-Sheet Guide
    private val sheetContainer: MaxHeightLinearLayout
    private val headerHost: LinearLayout
    private val bodyScroll: ScrollView
    private val bodyHost: LinearLayout
    private val dragHandle: View

    val modalView: FrameLayout = FrameLayout(context).apply {
        visibility = View.GONE
        isClickable = true
        isFocusable = true
        setBackgroundColor(GuideSheetColors.SCRIM_ON_LIGHT_THEME)
        setOnClickListener { closeModal() }
        addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if ((bottom - top) != (oldBottom - oldTop)) {
                updateSheetMaxHeight()
            }
        }
    }

    init {
        dragHandle = View(context).apply {
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
        }
        headerHost = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(2f), dp(14f), dp(12f))
        }
        bodyHost = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(2f), dp(16f), dp(16f))
        }
        bodyScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(
                bodyHost,
                ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }
        sheetContainer = MaxHeightLinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            elevation = dp(16f).toFloat()
            background = GradientDrawable().apply {
                val r = dp(24f).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            addView(
                dragHandle,
                LinearLayout.LayoutParams(dp(40f), dp(4f)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    topMargin = dp(10f)
                    bottomMargin = dp(8f)
                },
            )
            addView(
                headerHost,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            addView(
                bodyScroll,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }
        modalView.addView(
            sheetContainer,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM,
            ),
        )
        applyPalette(initialPalette)
    }

    fun attachTo(parent: FrameLayout) {
        if (fabView.parent == null) {
            parent.addView(
                fabView,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.LEFT,
                ).apply {
                    leftMargin = dp(16f)
                    bottomMargin = dp(16f)
                },
            )
        }
        if (modalView.parent == null) {
            parent.addView(
                modalView,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }
        updateSheetMaxHeight()
        updateFabLayout()
    }

    fun isModalOpen(): Boolean = state.isOpen

    fun exportState(): SettingsSearchModalState = state

    fun restoreState(restored: SettingsSearchModalState) {
        if (!restored.isOpen) {
            state = SettingsSearchModalState()
            modalView.visibility = View.GONE
            refreshFabVisibility()
            return
        }
        val devUnlocked = prefsProvider().pixelBoardDevUnlocked
        val validCat = SettingsSearchCatalog.categoryById(restored.selectedCategoryId)
        val validBranch = SettingsSearchCatalog.branchById(validCat, restored.selectedBranchId)
            ?.takeIf { !it.isDirect && (!it.devOnly || devUnlocked) }
        state = SettingsSearchModalState(
            isOpen = true,
            selectedCategoryId = validCat?.id,
            selectedBranchId = validBranch?.id,
        )
        cancelFabFade()
        fabView.visibility = View.GONE
        modalView.visibility = View.VISIBLE
        modalView.alpha = 1f
        sheetContainer.translationY = 0f
        renderModalContent(slideDir = 0, focusAccessibility = true)
        onModalVisibilityChanged(true)
    }

    fun applyPalette(newPalette: ImeThemePalette) {
        palette = newPalette
        styleFab()
        styleSheetChrome()
        if (state.isOpen) {
            renderModalContent(slideDir = 0, focusAccessibility = false)
        }
    }

    /** Re-renders live badges and dev-only gating if prefs changed (e.g. in Activity.onResume). */
    fun refreshIfOpen() {
        if (state.isOpen) {
            renderModalContent(slideDir = 0, focusAccessibility = false)
        }
    }

    fun updateInsets(
        sysLeftPx: Int,
        sysTopPx: Int,
        sysRightPx: Int,
        sysBottomPx: Int,
        extraBottomPx: Int,
    ) {
        sysLeftInsetPx = sysLeftPx
        sysTopInsetPx = sysTopPx
        sysRightInsetPx = sysRightPx
        sysBottomInsetPx = sysBottomPx
        extraBottomOffsetPx = extraBottomPx
        updateFabLayout()
        updateSheetMaxHeight()
    }

    fun updateObstructions(isObstructed: Boolean) {
        if (obstructed == isObstructed) return
        obstructed = isObstructed
        refreshFabVisibility()
    }

    fun onViewportChanged() {
        updateSheetMaxHeight()
        updateFabLayout()
    }

    fun notifyTabChanged() {
        if (!obstructed && !state.isOpen) {
            wakeFabAndScheduleIdle()
        }
    }

    fun openModal() {
        if (state.isOpen) return
        cancelFabFade()
        modalView.animate().setListener(null).cancel()
        sheetContainer.animate().cancel()
        headerHost.animate().cancel()
        bodyHost.animate().cancel()
        fabView.alpha = SettingsSearchCatalog.FAB_ACTIVE_ALPHA
        fabView.visibility = View.GONE
        state = state.open()
        modalAnimGeneration++
        renderModalContent(slideDir = 0, focusAccessibility = true)
        updateSheetMaxHeight()
        modalView.visibility = View.VISIBLE
        if (ValueAnimator.areAnimatorsEnabled()) {
            modalView.alpha = 0f
            sheetContainer.translationY = dp(42f).toFloat()
            modalView.animate()
                .alpha(1f)
                .setDuration(170L)
                .start()
            sheetContainer.animate()
                .translationY(0f)
                .setDuration(220L)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .start()
        } else {
            modalView.alpha = 1f
            sheetContainer.translationY = 0f
        }
        onModalVisibilityChanged(true)
    }

    fun closeModal(immediate: Boolean = false) {
        if (!state.isOpen) return
        state = state.close()
        val gen = ++modalAnimGeneration
        onModalVisibilityChanged(false)
        if (immediate || !ValueAnimator.areAnimatorsEnabled()) {
            modalView.animate().setListener(null).cancel()
            sheetContainer.animate().cancel()
            headerHost.animate().cancel()
            bodyHost.animate().cancel()
            modalView.visibility = View.GONE
            sheetContainer.translationY = 0f
            refreshFabVisibility()
            return
        }
        sheetContainer.animate()
            .translationY(dp(36f).toFloat())
            .setDuration(150L)
            .start()
        modalView.animate()
            .alpha(0f)
            .setDuration(150L)
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    modalView.animate().setListener(null)
                    if (gen == modalAnimGeneration && !state.isOpen) {
                        modalView.visibility = View.GONE
                        sheetContainer.translationY = 0f
                        refreshFabVisibility()
                    }
                }
            })
            .start()
    }

    fun handleBackPress(): Boolean {
        val (next, consumed) = state.handleBack()
        if (!consumed) return false
        if (!next.isOpen) {
            closeModal()
        } else {
            state = next
            renderModalContent(slideDir = -1, focusAccessibility = true)
        }
        return true
    }

    fun dismissNowSilently() {
        cancelFabFade()
        cancelActiveHighlight()
        mainHandler.removeCallbacksAndMessages(null)
        modalAnimGeneration++
        modalView.animate().setListener(null).cancel()
        sheetContainer.animate().cancel()
        headerHost.animate().cancel()
        bodyHost.animate().cancel()
        val wasOpen = state.isOpen
        state = state.close()
        modalView.visibility = View.GONE
        if (wasOpen) {
            onModalVisibilityChanged(false)
        }
    }

    // -------------------------------------------------------------------------
    // Floating Capsule Styling & Auto-Fade to 80% Visible
    // -------------------------------------------------------------------------
    private fun styleFab() {
        val p = palette
        fabIcon.setIconColor(p.accentText)
        fabLabel.setTextColor(p.accentText)
        (fabView.background as? GradientDrawable)?.apply {
            setColor(p.accentBg)
            setStroke(
                dp(1.5f).coerceAtLeast(1),
                Color.argb(
                    110,
                    Color.red(p.accentText),
                    Color.green(p.accentText),
                    Color.blue(p.accentText),
                ),
            )
        }
    }

    private fun styleSheetChrome() {
        (sheetContainer.background as? GradientDrawable)?.apply {
            setColor(GuideSheetColors.SHEET_BG)
            setStroke(dp(1f).coerceAtLeast(1), GuideSheetColors.BORDER)
        }
        (dragHandle.background as? GradientDrawable)?.setColor(GuideSheetColors.HANDLE)
        modalView.setBackgroundColor(
            if (palette.isDark) GuideSheetColors.SCRIM_ON_DARK_THEME else GuideSheetColors.SCRIM_ON_LIGHT_THEME,
        )
    }

    private fun updateFabLayout() {
        val lp = fabView.layoutParams as? FrameLayout.LayoutParams ?: return
        val desiredLeft = sysLeftInsetPx + dp(16f)
        val desiredBottom = maxOf(sysBottomInsetPx, extraBottomOffsetPx) + dp(14f)
        if (lp.leftMargin != desiredLeft || lp.bottomMargin != desiredBottom) {
            lp.leftMargin = desiredLeft
            lp.bottomMargin = desiredBottom
            fabView.layoutParams = lp
        }
    }

    private fun updateSheetMaxHeight() {
        val hostH = modalView.height.takeIf { it > 0 } ?: context.resources.displayMetrics.heightPixels
        val availH = (hostH - sysTopInsetPx - dp(24f)).coerceAtLeast(dp(180f))
        val targetMaxH = (availH * 0.78f).toInt().coerceAtMost(availH)
        if (sheetContainer.maxHeightPx != targetMaxH) {
            sheetContainer.maxHeightPx = targetMaxH
            sheetContainer.requestLayout()
        }
        val lp = sheetContainer.layoutParams as? FrameLayout.LayoutParams ?: return
        if (lp.leftMargin != sysLeftInsetPx || lp.rightMargin != sysRightInsetPx) {
            lp.leftMargin = sysLeftInsetPx
            lp.rightMargin = sysRightInsetPx
            sheetContainer.layoutParams = lp
        }
        sheetContainer.setPadding(0, 0, 0, sysBottomInsetPx + dp(10f))
    }

    private fun refreshFabVisibility() {
        if (obstructed || state.isOpen) {
            cancelFabFade()
            fabView.visibility = View.GONE
        } else {
            fabView.visibility = View.VISIBLE
            wakeFabAndScheduleIdle()
        }
    }

    private fun wakeFabAndScheduleIdle() {
        cancelFabFade()
        if (ValueAnimator.areAnimatorsEnabled() && fabView.alpha < SettingsSearchCatalog.FAB_ACTIVE_ALPHA - 0.01f) {
            fabFadeAnimator = ValueAnimator.ofFloat(fabView.alpha, SettingsSearchCatalog.FAB_ACTIVE_ALPHA).apply {
                duration = SettingsSearchCatalog.FAB_WAKE_IN_MS
                addUpdateListener { anim ->
                    fabView.alpha = (anim.animatedValue as Float).coerceIn(
                        SettingsSearchCatalog.FAB_IDLE_ALPHA,
                        SettingsSearchCatalog.FAB_ACTIVE_ALPHA,
                    )
                }
                start()
            }
        } else {
            fabView.alpha = SettingsSearchCatalog.FAB_ACTIVE_ALPHA
        }
        mainHandler.postDelayed(fabIdleRunnable, SettingsSearchCatalog.FAB_IDLE_DELAY_MS)
    }

    private fun fadeFabToIdle() {
        if (obstructed || state.isOpen || fabView.visibility != View.VISIBLE) return
        fabFadeAnimator?.cancel()
        val floor = SettingsSearchCatalog.FAB_IDLE_ALPHA
        if (!ValueAnimator.areAnimatorsEnabled()) {
            fabView.alpha = floor
            return
        }
        fabFadeAnimator = ValueAnimator.ofFloat(fabView.alpha, floor).apply {
            duration = SettingsSearchCatalog.FAB_FADE_OUT_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                fabView.alpha = (anim.animatedValue as Float).coerceAtLeast(floor)
            }
            start()
        }
    }

    private fun cancelFabFade() {
        mainHandler.removeCallbacks(fabIdleRunnable)
        fabFadeAnimator?.cancel()
        fabFadeAnimator = null
    }

    // -------------------------------------------------------------------------
    // Guide Rendering: one question per page (Step 1 grid | Step 2/3 answer list)
    // -------------------------------------------------------------------------
    private fun renderModalContent(slideDir: Int, focusAccessibility: Boolean = false) {
        val prefs = prefsProvider()
        val devUnlocked = prefs.pixelBoardDevUnlocked
        val category = SettingsSearchCatalog.categoryById(state.selectedCategoryId)
        val branch = SettingsSearchCatalog.branchById(category, state.selectedBranchId)
            ?.takeIf { !it.isDirect && (!it.devOnly || devUnlocked) }

        // Normalize stale branch/category IDs so Back never becomes a no-op if devUnlocked flipped.
        if (state.selectedCategoryId != category?.id || state.selectedBranchId != branch?.id) {
            state = state.copy(selectedCategoryId = category?.id, selectedBranchId = branch?.id)
        }

        headerHost.removeAllViews()
        bodyHost.removeAllViews()

        val questionView: TextView
        val paneTitle: String
        when {
            category == null -> {
                paneTitle = SettingsSearchCatalog.homeQuestion()
                questionView = buildHeader(
                    step = 1,
                    question = SettingsSearchCatalog.homeQuestion(),
                    hint = SettingsSearchCatalog.homeHint(),
                    accentInk = GuideSheetColors.HOME_ACCENT,
                )
                buildHomeGrid()
            }
            branch == null -> {
                paneTitle = category.question
                questionView = buildHeader(
                    step = 2,
                    question = category.question,
                    hint = category.title,
                    accentInk = category.accent.ink,
                )
                SettingsSearchCatalog.visibleBranches(category, devUnlocked).forEachIndexed { idx, br ->
                    addAnswerCard(
                        index = idx,
                        accent = category.accent,
                        icon = br.icon,
                        label = br.label,
                        hint = br.hint,
                        badge = br.liveBadge?.invoke(prefs),
                        isDirect = br.isDirect,
                    ) {
                        val direct = br.directTarget
                        if (br.isDirect && direct != null) {
                            triggerTarget(direct)
                        } else {
                            state = state.selectBranch(br.id)
                            renderModalContent(slideDir = 1, focusAccessibility = true)
                        }
                    }
                }
            }
            else -> {
                paneTitle = branch.question ?: branch.label
                questionView = buildHeader(
                    step = 3,
                    question = paneTitle,
                    hint = "${category.title}  ›  ${branch.label}",
                    accentInk = category.accent.ink,
                )
                SettingsSearchCatalog.visibleLeaves(branch, devUnlocked).forEachIndexed { idx, leaf ->
                    addAnswerCard(
                        index = idx,
                        accent = category.accent,
                        icon = null,
                        label = leaf.label,
                        hint = leaf.hint,
                        badge = leaf.liveBadge?.invoke(prefs),
                        isDirect = true,
                    ) { triggerTarget(leaf.target) }
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            sheetContainer.accessibilityPaneTitle = AppI18n.tf("search.pane_title", "帶我去，{title}", "title" to paneTitle)
        }
        if (focusAccessibility) {
            questionView.post {
                if (state.isOpen && questionView.isAttachedToWindow) {
                    questionView.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED)
                }
            }
        }

        bodyScroll.scrollTo(0, 0)
        if (slideDir != 0 && ValueAnimator.areAnimatorsEnabled()) {
            val offset = dp(28f).toFloat() * slideDir
            for (host in listOf(headerHost, bodyHost)) {
                host.animate().cancel()
                host.alpha = 0f
                host.translationX = offset
                host.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .setDuration(180L)
                    .setInterpolator(DecelerateInterpolator(1.5f))
                    .start()
            }
        } else {
            headerHost.alpha = 1f
            headerHost.translationX = 0f
            bodyHost.alpha = 1f
            bodyHost.translationX = 0f
        }
    }

    /** Top bar (← 上一步 · centered step dots · ×), then the big question and a small breadcrumb hint. */
    private fun buildHeader(step: Int, question: String, hint: String, accentInk: Int): TextView {
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (step > 1) {
            val backIcon = SettingsIconDrawable(SettingsIcon.ARROW_LEFT, dp(15f), GuideSheetColors.TEXT_PRIMARY, strokePx)
            val backPill = TextView(context).apply {
                text = AppI18n.t("search.btn_back", "上一步")
                setCompoundDrawables(backIcon, null, null, null)
                compoundDrawablePadding = dp(4f)
                gravity = Gravity.CENTER_VERTICAL
                maxLines = 1
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(GuideSheetColors.TEXT_PRIMARY)
                setPadding(dp(11f), dp(8f), dp(14f), dp(8f))
                minHeight = dp(44f)
                background = GradientDrawable().apply {
                    cornerRadius = dp(999f).toFloat()
                    setColor(GuideSheetColors.CARD_BG)
                    setStroke(dp(1f).coerceAtLeast(1), GuideSheetColors.BORDER)
                }
                setOnClickListener {
                    state = state.stepBack()
                    renderModalContent(slideDir = -1, focusAccessibility = true)
                }
            }
            topRow.addView(backPill)
        } else {
            // Surface a one-tap native-script Language pill right on Step 1 so non-Chinese users spot it immediately.
            val globeIcon = SettingsIconDrawable(SettingsIcon.GLOBE, dp(15f), GuideSheetColors.HOME_ACCENT, strokePx)
            val langPill = TextView(context).apply {
                text = AppI18n.activeShortChip()
                setCompoundDrawables(globeIcon, null, null, null)
                compoundDrawablePadding = dp(4f)
                gravity = Gravity.CENTER_VERTICAL
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(GuideSheetColors.HOME_ACCENT)
                setPadding(dp(11f), dp(8f), dp(12f), dp(8f))
                minHeight = dp(44f)
                contentDescription = AppI18n.t("common.lang_choose", "選擇語言 / Language")
                background = GradientDrawable().apply {
                    cornerRadius = dp(999f).toFloat()
                    setColor(SearchAccent.EMERALD.bg)
                    setStroke(dp(1.2f).coerceAtLeast(1), SearchAccent.EMERALD.border)
                }
                setOnClickListener {
                    closeModal(immediate = true)
                    onOpenAppLanguagePicker()
                }
            }
            topRow.addView(langPill)
        }
        val dotsWrap = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(6f), 0, dp(6f), 0)
            addView(makeStepDots(step, accentInk))
        }
        topRow.addView(dotsWrap, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topRow.addView(makeCloseButton(), LinearLayout.LayoutParams(dp(44f), dp(44f)))
        headerHost.addView(
            topRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        val questionTv = TextView(context).apply {
            text = question
            isFocusable = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                isAccessibilityHeading = true
            }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(GuideSheetColors.TEXT_PRIMARY)
            setPadding(dp(2f), dp(12f), 0, 0)
        }
        val hintTv = TextView(context).apply {
            text = hint
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = if (step > 1) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            setTextColor(if (step > 1) accentInk else GuideSheetColors.TEXT_SECONDARY)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(2f), dp(3f), 0, 0)
        }
        headerHost.addView(questionTv)
        headerHost.addView(hintTv)
        return questionTv
    }

    private fun makeStepDots(step: Int, accentInk: Int): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            contentDescription = AppI18n.tf(
                "search.step_a11y",
                "第 {step} 步，共 {total} 步",
                "step" to step,
                "total" to SettingsSearchCatalog.MAX_STEPS,
            )
        }
        for (i in 1..SettingsSearchCatalog.MAX_STEPS) {
            val active = i == step
            val dot = View(context).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(999f).toFloat()
                    setColor(if (i <= step) accentInk else GuideSheetColors.BORDER)
                }
            }
            row.addView(
                dot,
                LinearLayout.LayoutParams(if (active) dp(20f) else dp(8f), dp(8f)).apply {
                    if (i > 1) marginStart = dp(5f)
                },
            )
        }
        val label = TextView(context).apply {
            text = AppI18n.tf("search.step_label", "第 {step} 步", "step" to step)
            maxLines = 1
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(GuideSheetColors.TEXT_SECONDARY)
            setPadding(dp(8f), 0, 0, 0)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        row.addView(label)
        return row
    }

    private fun makeCloseButton(): View {
        val closeIcon = SettingsIconDrawable(SettingsIcon.CLOSE, dp(16f), GuideSheetColors.TEXT_SECONDARY, strokePx)
        return ImageView(context).apply {
            setImageDrawable(closeIcon)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = AppI18n.t("search.btn_close", "關閉帶我去")
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(GuideSheetColors.CARD_BG)
                setStroke(dp(1f).coerceAtLeast(1), GuideSheetColors.BORDER)
            }
            setOnClickListener { closeModal() }
        }
    }

    /** Step 1: 6 big vector-icon answers in a 2×3 grid. */
    private fun buildHomeGrid() {
        SettingsSearchCatalog.categories.chunked(2).forEachIndexed { rowIdx, pair ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
            }
            pair.forEachIndexed { colIdx, cat ->
                row.addView(
                    makeCategoryCard(cat),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                        if (colIdx > 0) marginStart = dp(10f)
                    },
                )
            }
            if (pair.size == 1) {
                row.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(10f) })
            }
            bodyHost.addView(
                row,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (rowIdx > 0) topMargin = dp(10f)
                },
            )
        }
    }

    private fun makeCategoryCard(category: SearchCategory): View {
        val accent = category.accent
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            contentDescription = "${category.title}：${category.subtitle}"
            setPadding(dp(14f), dp(13f), dp(12f), dp(13f))
            background = GradientDrawable().apply {
                cornerRadius = dp(18f).toFloat()
                setColor(accent.bg)
                setStroke(dp(1.4f).coerceAtLeast(1), accent.border)
            }
            attachPressScale(this)
            setOnClickListener {
                state = state.selectCategory(category.id)
                renderModalContent(slideDir = 1, focusAccessibility = true)
            }
        }
        val iconBadge = ImageView(context).apply {
            setImageDrawable(SettingsIconDrawable(category.icon, dp(22f), accent.ink, strokePx))
            scaleType = ImageView.ScaleType.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(accent.chipBg)
            }
        }
        val titleTv = TextView(context).apply {
            text = category.title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accent.ink)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(9f), 0, dp(3f))
        }
        val subTv = TextView(context).apply {
            text = category.subtitle
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(GuideSheetColors.TEXT_SECONDARY)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(dp(1.5f).toFloat(), 1f)
        }
        card.addView(iconBadge, LinearLayout.LayoutParams(dp(42f), dp(42f)))
        card.addView(titleTv)
        card.addView(subTv)
        return card
    }

    /**
     * Step 2/3 answer: big full-width card. [isDirect] answers jump straight to the setting
     * (「前往」); otherwise they ask one more question (vector chevron).
     */
    private fun addAnswerCard(
        index: Int,
        accent: SearchAccent,
        icon: SettingsIcon?,
        label: String,
        hint: String,
        badge: String?,
        isDirect: Boolean,
        onTap: () -> Unit,
    ) {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            minimumHeight = dp(64f)
            setPadding(dp(14f), dp(12f), dp(12f), dp(12f))
            background = GradientDrawable().apply {
                cornerRadius = dp(16f).toFloat()
                setColor(accent.bg)
                setStroke(dp(1.3f).coerceAtLeast(1), accent.border)
            }
            attachPressScale(this)
            setOnClickListener { onTap() }
        }
        if (icon != null) {
            val iconBadge = ImageView(context).apply {
                setImageDrawable(SettingsIconDrawable(icon, dp(20f), accent.ink, strokePx))
                scaleType = ImageView.ScaleType.CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(accent.chipBg)
                }
            }
            card.addView(
                iconBadge,
                LinearLayout.LayoutParams(dp(38f), dp(38f)).apply { marginEnd = dp(11f) },
            )
        }

        val textCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val titleLine = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleTv = TextView(context).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(GuideSheetColors.TEXT_PRIMARY)
        }
        titleLine.addView(titleTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (!badge.isNullOrBlank()) {
            val valPill = TextView(context).apply {
                text = badge
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(accent.ink)
                maxLines = 1
                setPadding(dp(7f), dp(2f), dp(7f), dp(2f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(999f).toFloat()
                    setColor(accent.chipBg)
                }
            }
            titleLine.addView(
                valPill,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(6f)
                },
            )
        }
        val hintTv = TextView(context).apply {
            text = hint
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(GuideSheetColors.TEXT_SECONDARY)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(dp(1.5f).toFloat(), 1f)
            setPadding(0, dp(3f), 0, 0)
        }
        textCol.addView(titleLine)
        textCol.addView(hintTv)
        card.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) })

        if (isDirect) {
            val goPill = TextView(context).apply {
                text = AppI18n.t("search.btn_go", "前往")
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                setPadding(dp(11f), dp(6f), dp(11f), dp(6f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(999f).toFloat()
                    setColor(accent.ink)
                }
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            card.addView(goPill)
        } else {
            val chevron = ImageView(context).apply {
                setImageDrawable(SettingsIconDrawable(SettingsIcon.CHEVRON_RIGHT, dp(18f), accent.ink, strokePx))
                scaleType = ImageView.ScaleType.CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            card.addView(chevron, LinearLayout.LayoutParams(dp(24f), dp(24f)))
        }
        card.contentDescription = buildString {
            append(label)
            if (!badge.isNullOrBlank()) {
                append(AppI18n.tf("search.a11y_current", "，目前：{badge}", "badge" to badge))
            }
            append(". ").append(hint)
            append(
                if (isDirect) {
                    AppI18n.t("search.a11y_go", "。點兩下前往")
                } else {
                    AppI18n.t("search.a11y_more", "。點兩下看更多")
                },
            )
        }

        bodyHost.addView(
            card,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (index > 0) topMargin = dp(10f)
            },
        )
    }

    private fun triggerTarget(target: SettingsSearchTarget) {
        closeModal(immediate = true)
        onSelectTarget(target)
    }

    private fun attachPressScale(view: View) {
        view.setOnTouchListener { v, ev ->
            if (!ValueAnimator.areAnimatorsEnabled()) return@setOnTouchListener false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN ->
                    v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(80L).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(110L).start()
            }
            false
        }
    }

    // -------------------------------------------------------------------------
    // Safe Target Discovery & ViewOverlay Highlight Glow (Zero Background Mutation!)
    // -------------------------------------------------------------------------
    fun findMatchingTargetView(root: View, matchText: String?): View? {
        if (matchText.isNullOrBlank()) return null
        val foundText = findFirstMatchingTextView(root, matchText) ?: return null
        // Climb 1 level to highlight the full switch/slider row if it's a compact container inside root.
        val parent = foundText.parent as? ViewGroup
        val parentH = if (parent != null) maxOf(parent.height, parent.measuredHeight) else 0
        return if (parent != null && parent !== root && parent.childCount <= 4 && (parentH == 0 || parentH <= dp(220f))) {
            parent
        } else {
            foundText
        }
    }

    private fun findFirstMatchingTextView(node: View, matchText: String): TextView? {
        if (node.visibility != View.VISIBLE) return null
        if (
            node is TextView &&
            ((node.tag as? String)?.contains(matchText) == true || node.text?.contains(matchText) == true)
        ) {
            return node
        }
        if (node is ViewGroup) {
            for (i in 0 until node.childCount) {
                val hit = findFirstMatchingTextView(node.getChildAt(i), matchText)
                if (hit != null) return hit
            }
        }
        return null
    }

    fun highlightTargetView(target: View) {
        cancelActiveHighlight()
        val accent = palette.accentBg
        val drawable = GradientDrawable().apply {
            cornerRadius = dp(12f).toFloat()
            setColor(Color.argb(42, Color.red(accent), Color.green(accent), Color.blue(accent)))
            setStroke(dp(2.5f).coerceAtLeast(3), accent)
        }
        val overlay = target.overlay
        var cleaned = false
        var animator: ValueAnimator? = null
        var postRunnable: Runnable? = null
        var fallbackRunnable: Runnable? = null
        lateinit var detachListener: View.OnAttachStateChangeListener
        lateinit var cleanup: () -> Unit
        cleanup = {
            if (!cleaned) {
                cleaned = true
                postRunnable?.let { target.removeCallbacks(it) }
                fallbackRunnable?.let { mainHandler.removeCallbacks(it) }
                animator?.cancel()
                overlay.remove(drawable)
                target.removeOnAttachStateChangeListener(detachListener)
                if (activeHighlightCancel === cleanup) {
                    activeHighlightCancel = null
                }
            }
        }
        detachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) = cleanup()
        }
        activeHighlightCancel = cleanup
        target.addOnAttachStateChangeListener(detachListener)

        val runHighlight = Runnable {
            if (cleaned || !target.isAttachedToWindow) {
                cleanup()
                return@Runnable
            }
            val w = target.width
            val h = target.height
            if (w <= 0 || h <= 0) {
                cleanup()
                return@Runnable
            }
            drawable.setBounds(0, 0, w, h)
            overlay.add(drawable)
            if (!ValueAnimator.areAnimatorsEnabled()) {
                val fb = Runnable { cleanup() }
                fallbackRunnable = fb
                mainHandler.postDelayed(fb, 1000L)
                return@Runnable
            }
            animator = ValueAnimator.ofInt(255, 70, 235, 0).apply {
                duration = 1250L
                addUpdateListener { anim ->
                    if (!cleaned) {
                        drawable.alpha = (anim.animatedValue as Int).coerceIn(0, 255)
                        target.invalidate()
                    }
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        cleanup()
                    }

                    override fun onAnimationCancel(animation: Animator) {
                        cleanup()
                    }
                })
                start()
            }
        }
        postRunnable = runHighlight
        target.post(runHighlight)
    }

    private fun cancelActiveHighlight() {
        activeHighlightCancel?.invoke()
        activeHighlightCancel = null
    }

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, context.resources.displayMetrics).toInt()

    /** LinearLayout that wraps content cleanly up to [maxHeightPx] for adaptive split-screen & short pages. */
    private class MaxHeightLinearLayout(context: Context) : LinearLayout(context) {
        var maxHeightPx: Int = Int.MAX_VALUE

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val cappedH = if (maxHeightPx in 1 until Int.MAX_VALUE) {
                val specSize = MeasureSpec.getSize(heightMeasureSpec)
                val specMode = MeasureSpec.getMode(heightMeasureSpec)
                val bound = if (specMode == MeasureSpec.UNSPECIFIED) maxHeightPx else minOf(specSize, maxHeightPx)
                MeasureSpec.makeMeasureSpec(bound, MeasureSpec.AT_MOST)
            } else {
                heightMeasureSpec
            }
            super.onMeasure(widthMeasureSpec, cappedH)
        }
    }
}

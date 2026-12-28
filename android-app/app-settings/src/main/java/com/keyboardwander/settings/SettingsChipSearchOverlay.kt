package com.keyboardwander.settings

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.KeyboardWanderPrefs

/**
 * Floating bottom-left auto-fading Search Capsule (`🔍 搜尋`) + Lively Hierarchical Chip-Card
 * Bottom-Sheet Modal for one-thumb Settings discovery without typing keywords.
 *
 * Ergonomic invariants:
 *  - Capsule idles down to `0.20f` alpha after 3.5s (NEVER 0% / invisible).
 *  - Tapping the capsule at `0.20f` immediately snaps to `1.0f` AND opens the modal in ONE tap.
 *  - Auto-hides cleanly whenever IME keyboard, Preview Overlay, or Onboarding Wizard is active.
 *  - Uses `ViewOverlay` for the 1.2s landing highlight pulse so target backgrounds are never mutated.
 */
internal class SettingsChipSearchOverlay(
    private val context: Context,
    initialPalette: ImeThemePalette,
    private val prefsProvider: () -> KeyboardWanderPrefs,
    private val onSelectTarget: (SettingsSearchTarget) -> Unit,
    private val onModalVisibilityChanged: (isOpen: Boolean) -> Unit,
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

    // 1. Floating Bottom-Left Capsule View
    private val fabIcon = SettingsIconDrawable(SettingsIcon.SEARCH, dp(17f), palette.accentText, strokePx)
    private val fabLabel = TextView(context).apply {
        text = "搜尋"
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        typeface = Typeface.DEFAULT_BOLD
        maxLines = 1
    }
    val fabView: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        isFocusable = true
        contentDescription = "快速搜尋設定字卡"
        elevation = dp(8f).toFloat()
        setPadding(dp(14f), dp(10f), dp(16f), dp(10f))
        background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
        val iconView = ImageView(context).apply {
            setImageDrawable(fabIcon)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
        addView(iconView, LinearLayout.LayoutParams(dp(18f), dp(18f)).apply { marginEnd = dp(6f) })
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

    // 2. Fullscreen Dimmed Scrim + Bottom-Sheet Chip Modal
    private val sheetContainer: LinearLayout
    private val headerHost: LinearLayout
    private val bodyScroll: ScrollView
    private val bodyHost: LinearLayout
    private val dragHandle: View

    val modalView: FrameLayout = FrameLayout(context).apply {
        visibility = View.GONE
        isClickable = true
        isFocusable = true
        setBackgroundColor(0x8A000000.toInt())
        setOnClickListener { closeModal() }
    }

    init {
        dragHandle = View(context).apply {
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
        }
        headerHost = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18f), dp(4f), dp(14f), dp(10f))
        }
        bodyHost = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(4f), dp(16f), dp(12f))
        }
        bodyScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(
                bodyHost,
                ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }
        sheetContainer = LinearLayout(context).apply {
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
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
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
                    Gravity.BOTTOM or Gravity.START,
                ).apply {
                    marginStart = dp(16f)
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
        val validCat = SettingsSearchCatalog.categoryById(restored.selectedCategoryId)?.id
        state = SettingsSearchModalState(
            isOpen = true,
            selectedCategoryId = validCat,
            expandedBranchId = if (validCat != null) restored.expandedBranchId else null,
        )
        cancelFabFade()
        fabView.visibility = View.GONE
        modalView.visibility = View.VISIBLE
        modalView.alpha = 1f
        sheetContainer.translationY = 0f
        renderModalContent(slideDir = 0)
        onModalVisibilityChanged(true)
    }

    fun applyPalette(newPalette: ImeThemePalette) {
        palette = newPalette
        styleFab()
        styleSheetChrome()
        if (state.isOpen) {
            renderModalContent(slideDir = 0)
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
        bodyHost.animate().cancel()
        fabView.alpha = SettingsSearchCatalog.FAB_ACTIVE_ALPHA
        fabView.visibility = View.GONE
        state = state.open()
        modalAnimGeneration++
        renderModalContent(slideDir = 0)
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
            renderModalContent(slideDir = -1)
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
        bodyHost.animate().cancel()
        state = state.close()
        modalView.visibility = View.GONE
    }

    // -------------------------------------------------------------------------
    // Floating Capsule Styling & Auto-Fade to 20% Floor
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
        val p = palette
        (sheetContainer.background as? GradientDrawable)?.apply {
            setColor(p.appSurface)
            setStroke(dp(1f).coerceAtLeast(1), p.appBorder)
        }
        (dragHandle.background as? GradientDrawable)?.setColor(p.appBorder)
    }

    private fun updateFabLayout() {
        val lp = fabView.layoutParams as? FrameLayout.LayoutParams ?: return
        val desiredStart = sysLeftInsetPx + dp(16f)
        val desiredBottom = maxOf(sysBottomInsetPx, extraBottomOffsetPx) + dp(14f)
        if (lp.marginStart != desiredStart || lp.bottomMargin != desiredBottom) {
            lp.marginStart = desiredStart
            lp.bottomMargin = desiredBottom
            fabView.layoutParams = lp
        }
    }

    private fun updateSheetMaxHeight() {
        val metrics = context.resources.displayMetrics
        val availH = (metrics.heightPixels - sysTopInsetPx - dp(36f)).coerceAtLeast(dp(260f))
        val targetMaxH = (availH * 0.76f).toInt().coerceAtLeast(dp(260f))
        val lp = sheetContainer.layoutParams as? FrameLayout.LayoutParams ?: return
        if (lp.height != targetMaxH || lp.leftMargin != sysLeftInsetPx || lp.rightMargin != sysRightInsetPx) {
            lp.height = targetMaxH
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
    // Modal Rendering (Home: Hot Shortcuts + 6 Color Cards | L2: Breadcrumb + Inline L3 Chips)
    // -------------------------------------------------------------------------
    private fun renderModalContent(slideDir: Int, resetScroll: Boolean = true, focusBranchId: String? = null) {
        val prefs = prefsProvider()
        val activeCategory = SettingsSearchCatalog.categoryById(state.selectedCategoryId)
        val preservedScrollY = if (resetScroll) 0 else bodyScroll.scrollY

        headerHost.removeAllViews()
        bodyHost.removeAllViews()

        if (activeCategory == null) {
            buildHomeHeader()
            buildHomeBody(prefs)
        } else {
            buildCategoryHeader(activeCategory)
            buildCategoryBody(activeCategory, prefs)
        }

        if (resetScroll) {
            bodyScroll.scrollTo(0, 0)
        } else {
            bodyScroll.post {
                bodyScroll.scrollTo(0, preservedScrollY)
                if (focusBranchId != null) {
                    val targetCard = bodyHost.findViewWithTag<View>(focusBranchId)
                    if (targetCard != null) {
                        val bottom = targetCard.bottom + bodyHost.paddingBottom
                        val visibleBottom = bodyScroll.scrollY + bodyScroll.height
                        if (bottom > visibleBottom) {
                            val targetY = (bottom - bodyScroll.height + dp(12f)).coerceAtMost(targetCard.top)
                            bodyScroll.smoothScrollTo(0, targetY.coerceAtLeast(0))
                        }
                    }
                }
            }
        }

        if (slideDir != 0 && ValueAnimator.areAnimatorsEnabled()) {
            val offset = dp(24f).toFloat() * slideDir
            bodyHost.alpha = 0f
            bodyHost.translationX = offset
            bodyHost.animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(170L)
                .setInterpolator(DecelerateInterpolator(1.5f))
                .start()
        } else {
            bodyHost.alpha = 1f
            bodyHost.translationX = 0f
        }
    }

    private fun buildHomeHeader() {
        val p = palette
        val titleCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val titleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val icon = SettingsIconDrawable(SettingsIcon.SEARCH, dp(18f), p.accentBg, strokePx)
        val titleTv = TextView(context).apply {
            text = "快速找設定"
            setCompoundDrawables(icon, null, null, null)
            compoundDrawablePadding = dp(7f)
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.appTextPrimary)
        }
        val subTv = TextView(context).apply {
            text = "點選字卡 1～2 步精準帶路，不用打字找開關"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(p.appTextSecondary)
            setPadding(0, dp(2f), 0, 0)
        }
        titleRow.addView(titleTv)
        titleCol.addView(titleRow)
        titleCol.addView(subTv)

        headerHost.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        headerHost.addView(makeCloseButton())
    }

    private fun buildCategoryHeader(category: SearchCategory) {
        val p = palette
        val accentInk = accentInk(category.accent, p.isDark)
        val accentChipBg = accentChipBg(category.accent, p.isDark)

        val backIcon = SettingsIconDrawable(SettingsIcon.ARROW_LEFT, dp(15f), p.appTextPrimary, strokePx)
        val backPill = TextView(context).apply {
            text = "全部"
            setCompoundDrawables(backIcon, null, null, null)
            compoundDrawablePadding = dp(4f)
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.appTextPrimary)
            setPadding(dp(10f), dp(6f), dp(11f), dp(6f))
            background = GradientDrawable().apply {
                cornerRadius = dp(999f).toFloat()
                setColor(p.appBg)
                setStroke(dp(1f), p.appBorder)
            }
            setOnClickListener {
                state = state.goHome()
                renderModalContent(slideDir = -1)
            }
        }
        val sep = TextView(context).apply {
            text = "›"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.appTextSecondary)
            setPadding(dp(7f), 0, dp(7f), 0)
        }
        val catIcon = SettingsIconDrawable(category.icon, dp(15f), accentInk, strokePx)
        val catPill = TextView(context).apply {
            text = category.title
            setCompoundDrawables(catIcon, null, null, null)
            compoundDrawablePadding = dp(5f)
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentInk)
            setPadding(dp(10f), dp(6f), dp(12f), dp(6f))
            background = GradientDrawable().apply {
                cornerRadius = dp(999f).toFloat()
                setColor(accentChipBg)
            }
        }

        val crumbRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(backPill)
            addView(sep)
            addView(catPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        headerHost.addView(crumbRow, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) })
        headerHost.addView(makeCloseButton())
    }

    private fun makeCloseButton(): View {
        val p = palette
        val closeIcon = SettingsIconDrawable(SettingsIcon.CLOSE, dp(16f), p.appTextSecondary, strokePx)
        return ImageView(context).apply {
            setImageDrawable(closeIcon)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = "關閉搜尋字卡"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(p.appBg)
                setStroke(dp(1f), p.appBorder)
            }
            layoutParams = LinearLayout.LayoutParams(dp(36f), dp(36f))
            setOnClickListener { closeModal() }
        }
    }

    private fun buildHomeBody(prefs: KeyboardWanderPrefs) {
        val p = palette

        // Section 1: 1-Tap Hot Shortcuts
        val hotLabel = TextView(context).apply {
            text = "最常找 · 一點直達"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.accentBg)
            setPadding(dp(2f), 0, dp(2f), dp(7f))
        }
        bodyHost.addView(hotLabel)

        val hotRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for (shortcut in SettingsSearchCatalog.quickShortcuts) {
            hotRow.addView(
                makeHotShortcutChip(shortcut, prefs),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(8f)
                },
            )
        }
        val hotScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            setPadding(0, 0, dp(4f), dp(14f))
            addView(hotRow)
        }
        bodyHost.addView(hotScroll)

        // Section 2: 6 Human-Centric Color-Coded Categories (2x3 Grid)
        val gridLabel = TextView(context).apply {
            text = "依功能分類（6 大類）"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.appTextSecondary)
            setPadding(dp(2f), 0, dp(2f), dp(8f))
        }
        bodyHost.addView(gridLabel)

        val devUnlocked = prefs.pixelBoardDevUnlocked
        val rows = SettingsSearchCatalog.categories.chunked(2)
        rows.forEachIndexed { rowIdx, pair ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
            }
            pair.forEachIndexed { colIdx, cat ->
                val card = makeCategoryCard(cat, devUnlocked)
                row.addView(
                    card,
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

    private fun makeHotShortcutChip(shortcut: QuickShortcut, prefs: KeyboardWanderPrefs): View {
        val isDark = palette.isDark
        val bg = accentBg(shortcut.accent, isDark)
        val border = accentBorder(shortcut.accent, isDark)
        val ink = accentInk(shortcut.accent, isDark)
        val badgeBg = accentChipBg(shortcut.accent, isDark)
        val badgeText = shortcut.liveBadge?.invoke(prefs)

        val chip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            background = GradientDrawable().apply {
                cornerRadius = dp(999f).toFloat()
                setColor(bg)
                setStroke(dp(1.2f).coerceAtLeast(1), border)
            }
            attachPressScale(this)
            setOnClickListener { triggerTarget(shortcut.target) }
        }
        val lbl = TextView(context).apply {
            text = shortcut.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
            maxLines = 1
        }
        chip.addView(lbl)
        if (!badgeText.isNullOrBlank()) {
            val badge = TextView(context).apply {
                text = badgeText
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ink)
                maxLines = 1
                setPadding(dp(6f), dp(2f), dp(6f), dp(2f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(999f).toFloat()
                    setColor(badgeBg)
                }
            }
            chip.addView(
                badge,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(6f)
                },
            )
        }
        return chip
    }

    private fun makeCategoryCard(category: SearchCategory, devUnlocked: Boolean): View {
        val isDark = palette.isDark
        val bg = accentBg(category.accent, isDark)
        val border = accentBorder(category.accent, isDark)
        val ink = accentInk(category.accent, isDark)
        val chipBg = accentChipBg(category.accent, isDark)
        val branchCount = SettingsSearchCatalog.visibleBranches(category, devUnlocked).size

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(dp(13f), dp(12f), dp(12f), dp(12f))
            background = GradientDrawable().apply {
                cornerRadius = dp(16f).toFloat()
                setColor(bg)
                setStroke(dp(1.3f).coerceAtLeast(1), border)
            }
            attachPressScale(this)
            setOnClickListener {
                state = state.selectCategory(category.id)
                renderModalContent(slideDir = 1)
            }
        }

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val iconCircle = ImageView(context).apply {
            setImageDrawable(SettingsIconDrawable(category.icon, dp(18f), ink, strokePx))
            scaleType = ImageView.ScaleType.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(chipBg)
            }
        }
        val countPill = TextView(context).apply {
            text = "${branchCount} 類"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
            setPadding(dp(7f), dp(2f), dp(7f), dp(2f))
            background = GradientDrawable().apply {
                cornerRadius = dp(999f).toFloat()
                setColor(chipBg)
            }
        }
        topRow.addView(iconCircle, LinearLayout.LayoutParams(dp(32f), dp(32f)))
        topRow.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        topRow.addView(countPill)

        val titleTv = TextView(context).apply {
            text = category.title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.2f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(palette.appTextPrimary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(9f), 0, dp(3f))
        }
        val subTv = TextView(context).apply {
            text = category.subtitle
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f)
            setTextColor(palette.appTextSecondary)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(dp(1.5f).toFloat(), 1f)
        }

        card.addView(topRow)
        card.addView(titleTv)
        card.addView(subTv)
        return card
    }

    private fun buildCategoryBody(category: SearchCategory, prefs: KeyboardWanderPrefs) {
        val devUnlocked = prefs.pixelBoardDevUnlocked
        val branches = SettingsSearchCatalog.visibleBranches(category, devUnlocked)

        val helperTv = TextView(context).apply {
            text = "點「直達」立刻帶路；點有細項的卡片展開小類字卡"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.8f)
            setTextColor(palette.appTextSecondary)
            setPadding(dp(2f), 0, dp(2f), dp(8f))
        }
        bodyHost.addView(helperTv)

        branches.forEachIndexed { idx, branch ->
            val card = makeBranchCard(category.accent, branch, prefs, devUnlocked)
            bodyHost.addView(
                card,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (idx > 0) topMargin = dp(9f)
                },
            )
        }
    }

    private fun makeBranchCard(
        accent: SearchAccent,
        branch: SearchBranch,
        prefs: KeyboardWanderPrefs,
        devUnlocked: Boolean,
    ): View {
        val p = palette
        val isDark = p.isDark
        val bg = accentBg(accent, isDark)
        val border = accentBorder(accent, isDark)
        val ink = accentInk(accent, isDark)
        val chipBg = accentChipBg(accent, isDark)
        val visibleLeaves = SettingsSearchCatalog.visibleLeaves(branch, devUnlocked)
        val isExpanded = !branch.isDirect && state.expandedBranchId == branch.id

        val card = LinearLayout(context).apply {
            tag = branch.id
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13f), dp(11f), dp(13f), dp(11f))
            background = GradientDrawable().apply {
                cornerRadius = dp(15f).toFloat()
                setColor(if (isExpanded || branch.isDirect) bg else p.appBg)
                setStroke(
                    if (isExpanded) dp(1.6f).coerceAtLeast(2) else dp(1.1f).coerceAtLeast(1),
                    if (isExpanded || branch.isDirect) border else p.appBorder,
                )
            }
        }

        val headRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setOnClickListener {
                val direct = branch.directTarget
                if (direct != null && visibleLeaves.isEmpty()) {
                    triggerTarget(direct)
                } else {
                    state = state.toggleBranch(branch.id)
                    renderModalContent(
                        slideDir = 0,
                        resetScroll = false,
                        focusBranchId = state.expandedBranchId,
                    )
                }
            }
        }

        val textCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val titleLine = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleTv = TextView(context).apply {
            text = if (branch.isCrossLink) "${branch.label} ↗" else branch.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.appTextPrimary)
        }
        titleLine.addView(titleTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val liveVal = branch.liveBadge?.invoke(prefs)
        if (!liveVal.isNullOrBlank()) {
            val valPill = TextView(context).apply {
                text = liveVal
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ink)
                setPadding(dp(7f), dp(2f), dp(7f), dp(2f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(999f).toFloat()
                    setColor(chipBg)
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
            text = branch.hint
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.6f)
            setTextColor(p.appTextSecondary)
            setLineSpacing(dp(1.5f).toFloat(), 1f)
            setPadding(0, dp(3f), 0, 0)
        }
        textCol.addView(titleLine)
        textCol.addView(hintTv)

        val directTextColor = if (isDark) 0xFF0F172A.toInt() else Color.WHITE
        val actionPill = TextView(context).apply {
            text = when {
                branch.isDirect -> "直達 →"
                isExpanded -> "收起 ▴"
                else -> "${visibleLeaves.size} 項 ▾"
            }
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (branch.isDirect) directTextColor else ink)
            setPadding(dp(9f), dp(5f), dp(9f), dp(5f))
            background = GradientDrawable().apply {
                cornerRadius = dp(999f).toFloat()
                setColor(if (branch.isDirect) ink else chipBg)
            }
        }
        headRow.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) })
        headRow.addView(actionPill)
        card.addView(headRow)

        if (isExpanded && visibleLeaves.isNotEmpty()) {
            val divider = View(context).apply {
                setBackgroundColor(border)
                alpha = 0.45f
            }
            card.addView(
                divider,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f).coerceAtLeast(1)).apply {
                    topMargin = dp(9f)
                    bottomMargin = dp(9f)
                },
            )
            val flow = WrapChipLayout(context, hGapPx = dp(7f), vGapPx = dp(7f))
            for (leaf in visibleLeaves) {
                flow.addView(makeLeafChip(accent, leaf, prefs))
            }
            card.addView(flow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        return card
    }

    private fun makeLeafChip(accent: SearchAccent, leaf: SearchLeaf, prefs: KeyboardWanderPrefs): View {
        val p = palette
        val isDark = p.isDark
        val ink = accentInk(accent, isDark)
        val border = accentBorder(accent, isDark)
        val chipBg = accentChipBg(accent, isDark)
        val liveVal = leaf.liveBadge?.invoke(prefs)

        val chip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(dp(11f), dp(7f), dp(11f), dp(7f))
            background = GradientDrawable().apply {
                cornerRadius = dp(12f).toFloat()
                setColor(p.appSurface)
                setStroke(dp(1.2f).coerceAtLeast(1), border)
            }
            attachPressScale(this)
            setOnClickListener { triggerTarget(leaf.target) }
        }
        val lbl = TextView(context).apply {
            text = if (leaf.isCrossLink) "${leaf.label} ↗" else leaf.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.6f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(p.appTextPrimary)
        }
        chip.addView(lbl)
        if (!liveVal.isNullOrBlank()) {
            val badge = TextView(context).apply {
                text = liveVal
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.2f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ink)
                setPadding(dp(6f), dp(1.5f), dp(6f), dp(1.5f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(999f).toFloat()
                    setColor(chipBg)
                }
            }
            chip.addView(
                badge,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(6f)
                },
            )
        }
        return chip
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
        return if (parent != null && parent !== root && parent.childCount <= 4 && parentH in 1..dp(220f)) {
            parent
        } else {
            foundText
        }
    }

    private fun findFirstMatchingTextView(node: View, matchText: String): TextView? {
        if (node.visibility != View.VISIBLE) return null
        if (node is TextView && node.text?.contains(matchText) == true) {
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
        val detachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                if (!cleaned) {
                    cleaned = true
                    postRunnable?.let { v.removeCallbacks(it) }
                    fallbackRunnable?.let { mainHandler.removeCallbacks(it) }
                    animator?.cancel()
                    overlay.remove(drawable)
                    v.removeOnAttachStateChangeListener(this)
                }
            }
        }
        val cleanup = {
            if (!cleaned) {
                cleaned = true
                postRunnable?.let { target.removeCallbacks(it) }
                fallbackRunnable?.let { mainHandler.removeCallbacks(it) }
                animator?.cancel()
                overlay.remove(drawable)
                target.removeOnAttachStateChangeListener(detachListener)
            }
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

    private fun accentBg(a: SearchAccent, dark: Boolean): Int = if (dark) a.darkBg else a.lightBg
    private fun accentBorder(a: SearchAccent, dark: Boolean): Int = if (dark) a.darkBorder else a.lightBorder
    private fun accentInk(a: SearchAccent, dark: Boolean): Int = if (dark) a.darkInk else a.lightInk
    private fun accentChipBg(a: SearchAccent, dark: Boolean): Int = if (dark) a.darkChipBg else a.lightChipBg

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, context.resources.displayMetrics).toInt()

    /** Lightweight zero-dependency multi-line flow layout for L3 pill chips. */
    private class WrapChipLayout(
        context: Context,
        private val hGapPx: Int,
        private val vGapPx: Int,
    ) : ViewGroup(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val maxW = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(1)
            val childWSpec = MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST)
            val childHSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            var x = 0
            var y = 0
            var rowH = 0
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                if (c.visibility == GONE) continue
                c.measure(childWSpec, childHSpec)
                val cw = c.measuredWidth
                val ch = c.measuredHeight
                if (x > 0 && x + cw > maxW) {
                    x = 0
                    y += rowH + vGapPx
                    rowH = 0
                }
                x += cw + hGapPx
                if (ch > rowH) rowH = ch
            }
            val totalH = y + rowH + paddingTop + paddingBottom
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), resolveSize(totalH, heightMeasureSpec))
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val maxW = (r - l - paddingLeft - paddingRight).coerceAtLeast(1)
            var x = paddingLeft
            var y = paddingTop
            var rowH = 0
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                if (c.visibility == GONE) continue
                val cw = c.measuredWidth
                val ch = c.measuredHeight
                if (x > paddingLeft && (x - paddingLeft) + cw > maxW) {
                    x = paddingLeft
                    y += rowH + vGapPx
                    rowH = 0
                }
                c.layout(x, y, x + cw, y + ch)
                x += cw + hGapPx
                if (ch > rowH) rowH = ch
            }
        }
    }
}

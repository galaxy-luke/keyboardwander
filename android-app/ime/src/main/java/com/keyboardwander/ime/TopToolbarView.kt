package com.keyboardwander.ime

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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.ThemeCatalog

/**
 * Pure native Android top utility toolbar with clean vector icons (zero Emoji), compact vertical
 * padding, high-contrast [簡] indicator, full-width quick-paste chip with inverted [貼上] badge,
 * and Incognito indicator.
 */
class TopToolbarView(context: Context) : LinearLayout(context) {

    interface Listener {
        fun onToggleTradSimp()
        fun onToggleIncognito()
        fun onVoiceButtonClick()
        fun onClipboardToggleClick()
        fun onTranslateToggleClick()
        fun onOneHandedToggleClick()
        fun onFloatingToggleClick()
        fun onQuickPasteClick()
        fun onUndoSwipeDelete()
        fun onCursorArrowStep(deltaX: Int)
        fun onOpenSettingsClick()
    }

    var listener: Listener? = null
    var onNoticeChanged: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val strokePx = 1.85f * density
    private var palette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, isSystemDark = false)

    private val armorIcon: VectorIconDrawable
    private val incognitoIcon: VectorIconDrawable
    private val voiceIcon: VectorIconDrawable
    private val clipboardIcon: VectorIconDrawable
    private val translateIcon: VectorIconDrawable
    private val oneHandedIcon: VectorIconDrawable
    private val floatingIcon: VectorIconDrawable
    private val quickPasteKeyIcon: VectorIconDrawable
    private val undoIcon: VectorIconDrawable
    private val leftArrowIcon: VectorIconDrawable
    private val rightArrowIcon: VectorIconDrawable
    private val settingsIcon: VectorIconDrawable

    private val armorBadge: ImageView
    private val incognitoBadge: ImageView
    private val tradSimpBtn: TextView
    private val voiceBtn: ImageView
    private val clipboardBtn: ImageView
    private val translateBtn: ImageView
    private val oneHandedBtn: ImageView
    private val floatingBtn: ImageView
    private val quickPasteChip: LinearLayout
    private val quickPasteTag: TextView
    private val quickPasteText: TextView
    private val undoChip: TextView
    private val statusBanner: TextView
    private val spacer: View
    private val cursorLeftBtn: ImageView
    private val cursorRightBtn: ImageView
    private val settingsBtn: ImageView

    private var simplifiedActive: Boolean = false
    private var translateActive: Boolean = false
    private var clipboardActive: Boolean = false
    private var oneHandedActive: Boolean = false
    private var floatingActive: Boolean = false
    private var voiceButtonVisible: Boolean = true
    private var voiceModelReady: Boolean = true
    private var showVoiceIconPref: Boolean = true
    private var armorActiveState: Boolean = false

    private val handler = Handler(Looper.getMainLooper())
    private val statusClearRunnable = Runnable {
        statusBanner.visibility = View.GONE
        refreshSpacerAndWidths()
        onNoticeChanged?.invoke()
    }
    private var activeArrowDelta = 0
    private val arrowRepeater = object : Runnable {
        override fun run() {
            if (activeArrowDelta != 0) {
                listener?.onCursorArrowStep(activeArrowDelta)
                handler.postDelayed(this, 75L)
            }
        }
    }

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(5f), dp(2f), dp(5f), dp(2f))

        val iconSz = dp(16f)
        val miniIconSz = dp(13f)
        armorIcon = VectorIconDrawable(ImeIcon.SHIELD_LOCK, iconSz, palette.warnText, strokePx)
        incognitoIcon = VectorIconDrawable(ImeIcon.INCOGNITO, iconSz, palette.accentText, strokePx)
        voiceIcon = VectorIconDrawable(ImeIcon.MIC, iconSz, palette.keyMainText, strokePx)
        clipboardIcon = VectorIconDrawable(ImeIcon.CLIPBOARD, iconSz, palette.keyMainText, strokePx)
        translateIcon = VectorIconDrawable(ImeIcon.TRANSLATE, dp(17f), palette.keyMainText, strokePx)
        oneHandedIcon = VectorIconDrawable(ImeIcon.ONE_HANDED, iconSz, palette.keyMainText, strokePx)
        floatingIcon = VectorIconDrawable(ImeIcon.FLOATING_MODE, iconSz, palette.keyMainText, strokePx)
        quickPasteKeyIcon = VectorIconDrawable(ImeIcon.KEY, miniIconSz, palette.accentText, strokePx)
        undoIcon = VectorIconDrawable(ImeIcon.UNDO, miniIconSz, palette.candPrimaryText, strokePx)
        leftArrowIcon = VectorIconDrawable(ImeIcon.CHEVRON_LEFT, dp(15f), palette.keyMainText, strokePx)
        rightArrowIcon = VectorIconDrawable(ImeIcon.CHEVRON_RIGHT, dp(15f), palette.keyMainText, strokePx)
        settingsIcon = VectorIconDrawable(ImeIcon.SETTINGS, iconSz, palette.keyMainText, strokePx)

        armorBadge = makeIconPill(armorIcon, AppI18n.t("tb.armor_cd", "離線裝甲")).apply {
            visibility = View.GONE
        }
        incognitoBadge = makeIconPill(incognitoIcon, AppI18n.t("tb.incognito_cd", "隱身模式（點擊關閉）")).apply {
            visibility = View.GONE
            setOnClickListener { listener?.onToggleIncognito() }
        }
        tradSimpBtn = makeTextPill("繁").apply {
            setOnClickListener { listener?.onToggleTradSimp() }
        }
        voiceBtn = makeIconPill(voiceIcon, AppI18n.t("tb.voice_cd", "離線語音")).apply {
            setOnClickListener { listener?.onVoiceButtonClick() }
        }
        clipboardBtn = makeIconPill(clipboardIcon, AppI18n.t("tb.clip_cd", "裝甲剪貼簿")).apply {
            visibility = View.GONE
            setOnClickListener { listener?.onClipboardToggleClick() }
        }
        translateBtn = makeIconPill(translateIcon, AppI18n.t("tb.tx_cd", "離線即時翻譯")).apply {
            setOnClickListener { listener?.onTranslateToggleClick() }
        }
        oneHandedBtn = makeIconPill(oneHandedIcon, AppI18n.t("tb.onehand_cd", "單手模式")).apply {
            visibility = View.GONE
            setOnClickListener { listener?.onOneHandedToggleClick() }
        }
        floatingBtn = makeIconPill(floatingIcon, AppI18n.t("tb.float_cd", "漂浮模式")).apply {
            visibility = View.GONE
            setOnClickListener { listener?.onFloatingToggleClick() }
        }

        // Full-width Quick-Paste chip with inverted [貼上] badge so users immediately recognize it's a paste button!
        quickPasteTag = TextView(context).apply {
            text = AppI18n.t("tb.paste_tag", "貼上")
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
            setPadding(dp(5f), dp(2f), dp(5f), dp(2f))
            background = GradientDrawable().apply { cornerRadius = dp(4f).toFloat() }
        }
        quickPasteText = TextView(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            setPadding(dp(5f), 0, dp(2f), 0)
        }
        quickPasteChip = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), dp(2f), dp(6f), dp(2f))
            background = GradientDrawable().apply { cornerRadius = dp(6f).toFloat() }
            visibility = View.GONE
            addView(quickPasteTag, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            addView(quickPasteText, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            setOnClickListener { listener?.onQuickPasteClick() }
        }

        undoChip = makeTextPill(AppI18n.t("tb.undo", "復原")).apply {
            setCompoundDrawables(undoIcon, null, null, null)
            compoundDrawablePadding = dp(4f)
            visibility = View.GONE
            setOnClickListener {
                visibility = View.GONE
                listener?.onUndoSwipeDelete()
            }
        }
        statusBanner = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(5f), 0, dp(5f), 0)
            visibility = View.GONE
        }

        spacer = View(context)

        cursorLeftBtn = makeArrowBtn(leftArrowIcon, AppI18n.t("tb.cursor_left_cd", "游標左移"), -1)
        cursorRightBtn = makeArrowBtn(rightArrowIcon, AppI18n.t("tb.cursor_right_cd", "游標右移"), +1)
        settingsBtn = makeIconPill(settingsIcon, AppI18n.t("tb.settings_cd", "鍵盤漫遊 設定")).apply {
            setOnClickListener { listener?.onOpenSettingsClick() }
        }

        addView(armorBadge, iconPillLp())
        addView(incognitoBadge, iconPillLp())
        addView(tradSimpBtn, pillLp())
        addView(clipboardBtn, iconPillLp())
        addView(translateBtn, iconPillLp())
        addView(voiceBtn, iconPillLp())
        addView(oneHandedBtn, iconPillLp())
        addView(floatingBtn, iconPillLp())
        addView(
            quickPasteChip,
            LayoutParams(0, dp(28f), 1f).apply { marginEnd = dp(4f) },
        )
        addView(undoChip, pillLp())
        addView(statusBanner, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(spacer, LayoutParams(0, 1, 1f))
        addView(cursorLeftBtn, arrowLp())
        addView(cursorRightBtn, arrowLp())
        addView(settingsBtn, LayoutParams(dp(32f), dp(28f)).apply { marginStart = dp(4f) })

        applyTheme(palette)
        refreshSpacerAndWidths()
    }

    fun applyTheme(newPalette: ImeThemePalette) {
        palette = newPalette
        setBackgroundColor(newPalette.imeToolbarBg)

        setPillBg(armorBadge, newPalette.warnBg)
        armorIcon.setIconColor(newPalette.warnText)

        setPillBg(incognitoBadge, newPalette.accentBg)
        incognitoIcon.setIconColor(newPalette.accentText)

        applyTradSimpStyle()

        setPillBg(voiceBtn, newPalette.fnKeyBg)
        voiceIcon.setIconColor(newPalette.keyMainText)

        applyIconPillState(clipboardBtn, clipboardIcon, clipboardActive, newPalette)
        applyIconPillState(translateBtn, translateIcon, translateActive, newPalette)
        applyModeToggleStyle(oneHandedBtn, oneHandedIcon, oneHandedActive, isFloating = false, p = newPalette)
        applyModeToggleStyle(floatingBtn, floatingIcon, floatingActive, isFloating = true, p = newPalette)

        setPillBg(quickPasteChip, newPalette.candPrimaryBg)
        (quickPasteTag.background as? GradientDrawable)?.setColor(newPalette.accentBg)
        quickPasteTag.setTextColor(newPalette.accentText)
        quickPasteKeyIcon.setIconColor(newPalette.accentText)
        quickPasteText.setTextColor(newPalette.candPrimaryText)

        setPillBg(undoChip, newPalette.candPrimaryBg)
        undoChip.setTextColor(newPalette.candPrimaryText)
        undoIcon.setIconColor(newPalette.candPrimaryText)

        statusBanner.setTextColor(newPalette.warnText)

        setPillBg(cursorLeftBtn, newPalette.fnKeyBg)
        leftArrowIcon.setIconColor(newPalette.keyMainText)
        setPillBg(cursorRightBtn, newPalette.fnKeyBg)
        rightArrowIcon.setIconColor(newPalette.keyMainText)

        setPillBg(settingsBtn, newPalette.fnKeyBg)
        settingsIcon.setIconColor(newPalette.keyMainText)
    }

    private fun applyTradSimpStyle() {
        if (simplifiedActive) {
            // Unmistakable theme-matched highlight when Simplified Chinese mode is active!
            setPillBg(tradSimpBtn, palette.accentBg)
            tradSimpBtn.setTextColor(palette.accentText)
        } else {
            setPillBg(tradSimpBtn, palette.fnKeyBg)
            tradSimpBtn.setTextColor(palette.keyMainText)
        }
    }

    private fun setPillBg(view: View, bgColor: Int) {
        val gd = (view.background as? GradientDrawable) ?: GradientDrawable().also { view.background = it }
        gd.setColor(bgColor)
        gd.cornerRadius = dp(6f).toFloat()
    }

    private fun pillLp(): LayoutParams =
        LayoutParams(LayoutParams.WRAP_CONTENT, dp(28f)).apply {
            marginEnd = dp(4f)
        }

    private fun iconPillLp(): LayoutParams =
        LayoutParams(dp(31f), dp(28f)).apply {
            marginEnd = dp(4f)
        }

    private fun arrowLp(): LayoutParams =
        LayoutParams(dp(31f), dp(28f)).apply {
            marginStart = dp(4f)
        }

    private fun makeTextPill(text: String): TextView {
        return TextView(context).apply {
            this.text = text
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
            setPadding(dp(8f), dp(1f), dp(8f), dp(1f))
            background = GradientDrawable().apply { cornerRadius = dp(6f).toFloat() }
        }
    }

    private fun makeIconPill(icon: VectorIconDrawable, desc: String): ImageView {
        return ImageView(context).apply {
            setImageDrawable(icon)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = desc
            background = GradientDrawable().apply { cornerRadius = dp(6f).toFloat() }
        }
    }

    private fun makeArrowBtn(icon: VectorIconDrawable, desc: String, delta: Int): ImageView {
        return makeIconPill(icon, desc).apply {
            setOnClickListener { listener?.onCursorArrowStep(delta) }
            setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        activeArrowDelta = delta
                        listener?.onCursorArrowStep(delta)
                        handler.removeCallbacks(arrowRepeater)
                        handler.postDelayed(arrowRepeater, 320L)
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        activeArrowDelta = 0
                        handler.removeCallbacks(arrowRepeater)
                        v.playSoundEffect(android.view.SoundEffectConstants.CLICK)
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        activeArrowDelta = 0
                        handler.removeCallbacks(arrowRepeater)
                        true
                    }
                    else -> true
                }
            }
        }
    }

    private fun syncVoiceButtonState() {
        voiceButtonVisible = showVoiceIconPref && !armorActiveState
        voiceBtn.visibility = if (voiceButtonVisible) View.VISIBLE else View.GONE
        voiceBtn.alpha = if (voiceModelReady) 1.0f else 0.50f
        voiceBtn.contentDescription = if (voiceModelReady) {
            AppI18n.t("tb.voice_cd", "離線語音")
        } else {
            AppI18n.t("tb.voice_missing_cd", "離線語音（尚未下載語音包）")
        }
    }

    fun refreshLocalizedTexts() {
        armorBadge.contentDescription = AppI18n.t("tb.armor_cd", "離線裝甲")
        incognitoBadge.contentDescription = AppI18n.t("tb.incognito_cd", "隱身模式（點擊關閉）")
        clipboardBtn.contentDescription = AppI18n.t("tb.clip_cd", "裝甲剪貼簿")
        translateBtn.contentDescription = AppI18n.t("tb.tx_cd", "離線即時翻譯")
        oneHandedBtn.contentDescription = AppI18n.t("tb.onehand_cd", "單手模式")
        floatingBtn.contentDescription = AppI18n.t("tb.float_cd", "漂浮模式")
        undoChip.text = AppI18n.t("tb.undo", "復原")
        cursorLeftBtn.contentDescription = AppI18n.t("tb.cursor_left_cd", "游標左移")
        cursorRightBtn.contentDescription = AppI18n.t("tb.cursor_right_cd", "游標右移")
        settingsBtn.contentDescription = AppI18n.t("tb.settings_cd", "鍵盤漫遊 設定")
        syncVoiceButtonState()
        quickPasteTag.text = if (quickPasteIsOtp) {
            AppI18n.t("tb.otp_tag", "驗證碼")
        } else {
            AppI18n.t("tb.paste_tag", "貼上")
        }
    }

    private var quickPasteIsOtp: Boolean = false

    fun configureToolbar(
        showArrows: Boolean,
        clipEnabled: Boolean,
        showVoiceIcon: Boolean = true,
        voiceReady: Boolean = voiceModelReady,
        showTranslateIcon: Boolean = true,
        showOneHandedIcon: Boolean = false,
        showFloatingIcon: Boolean = false,
    ) {
        showVoiceIconPref = showVoiceIcon
        voiceModelReady = voiceReady
        syncVoiceButtonState()
        clipboardBtn.visibility = if (clipEnabled) View.VISIBLE else View.GONE
        translateBtn.visibility = if (showTranslateIcon) View.VISIBLE else View.GONE
        oneHandedBtn.visibility = if (showOneHandedIcon) View.VISIBLE else View.GONE
        floatingBtn.visibility = if (showFloatingIcon) View.VISIBLE else View.GONE
        val arrowVis = if (showArrows) View.VISIBLE else View.GONE
        cursorLeftBtn.visibility = arrowVis
        cursorRightBtn.visibility = arrowVis
        refreshSpacerAndWidths()
    }

    private fun applyIconPillState(
        btn: ImageView,
        icon: VectorIconDrawable,
        active: Boolean,
        p: ImeThemePalette = palette,
    ) {
        setPillBg(btn, if (active) p.accentBg else p.fnKeyBg)
        icon.setIconColor(if (active) p.accentText else p.keyMainText)
        btn.alpha = 1.0f
        (btn.background as? GradientDrawable)?.setStroke(0, Color.TRANSPARENT)
    }

    /**
     * High-clarity ON/OFF pill for One-Handed (Teal) and Floating (Violet) toolbar toggles:
     * - OFF: soft muted fill + dimmer glyph (unmistakably inactive on both light & dark themes)
     * - ON: vibrant bright accent fill + crisp light rim + pure white glyph (matches Settings cards)
     */
    private fun applyModeToggleStyle(
        btn: ImageView,
        icon: VectorIconDrawable,
        active: Boolean,
        isFloating: Boolean,
        p: ImeThemePalette = palette,
    ) {
        val gd = (btn.background as? GradientDrawable) ?: GradientDrawable().also { btn.background = it }
        gd.cornerRadius = dp(7f).toFloat()
        if (active) {
            val fill = if (isFloating) Color.parseColor("#7C3AED") else Color.parseColor("#0F766E")
            val rim = if (isFloating) Color.parseColor("#DDD6FE") else Color.parseColor("#99F6E4")
            gd.setColor(fill)
            gd.setStroke(dp(1.4f).coerceAtLeast(2), rim)
            icon.setIconColor(Color.WHITE)
            btn.alpha = 1.0f
        } else {
            val offFill = if (p.isDark) Color.argb(26, 255, 255, 255) else Color.argb(20, 18, 32, 30)
            gd.setColor(offFill)
            gd.setStroke(0, Color.TRANSPARENT)
            icon.setIconColor(p.keySubText)
            btn.alpha = 0.68f
        }
    }

    fun setTranslateActive(active: Boolean) {
        translateActive = active
        applyIconPillState(translateBtn, translateIcon, active)
        onNoticeChanged?.invoke()
    }

    fun setOneHandedActive(active: Boolean) {
        oneHandedActive = active
        applyModeToggleStyle(oneHandedBtn, oneHandedIcon, active, isFloating = false)
    }

    fun setFloatingActive(active: Boolean) {
        floatingActive = active
        applyModeToggleStyle(floatingBtn, floatingIcon, active, isFloating = true)
    }

    fun setClipboardActive(active: Boolean) {
        clipboardActive = active
        applyIconPillState(clipboardBtn, clipboardIcon, active)
        onNoticeChanged?.invoke()
    }

    fun setQuickPasteEntry(entry: ArmoredClipboardManager.ClipEntry?) {
        if (entry == null) {
            quickPasteChip.visibility = View.GONE
        } else {
            val rawClean = entry.text.replace('\n', ' ').replace('\r', ' ').trim()
            val clean = if (rawClean.length > 80) rawClean.take(80) else rawClean
            quickPasteIsOtp = entry.isOtp
            if (entry.isOtp) {
                quickPasteTag.setCompoundDrawables(quickPasteKeyIcon, null, null, null)
                quickPasteTag.compoundDrawablePadding = dp(2f)
                quickPasteTag.text = AppI18n.t("tb.otp_tag", "驗證碼")
            } else {
                quickPasteTag.setCompoundDrawables(null, null, null, null)
                quickPasteTag.text = AppI18n.t("tb.paste_tag", "貼上")
            }
            quickPasteText.text = clean
            quickPasteChip.visibility = View.VISIBLE
        }
        refreshSpacerAndWidths()
        onNoticeChanged?.invoke()
    }

    fun hasQuickPaste(): Boolean = quickPasteChip.visibility == View.VISIBLE

    fun hasActiveNotice(): Boolean =
        quickPasteChip.visibility == View.VISIBLE ||
            undoChip.visibility == View.VISIBLE ||
            statusBanner.visibility == View.VISIBLE ||
            armorBadge.visibility == View.VISIBLE ||
            incognitoBadge.visibility == View.VISIBLE ||
            translateActive ||
            clipboardActive

    fun setVoiceModelReady(ready: Boolean) {
        voiceModelReady = ready
        syncVoiceButtonState()
        refreshSpacerAndWidths()
    }

    fun setArmorActive(active: Boolean) {
        armorActiveState = active
        armorBadge.visibility = if (active) View.VISIBLE else View.GONE
        syncVoiceButtonState()
        refreshSpacerAndWidths()
        onNoticeChanged?.invoke()
    }

    fun setIncognitoActive(active: Boolean) {
        incognitoBadge.visibility = if (active) View.VISIBLE else View.GONE
        refreshSpacerAndWidths()
        onNoticeChanged?.invoke()
    }

    fun setSimplifiedMode(simplified: Boolean) {
        simplifiedActive = simplified
        tradSimpBtn.text = if (simplified) "簡" else "繁"
        applyTradSimpStyle()
    }

    fun showStatus(msg: String?, autoDismissMs: Long = 0L) {
        handler.removeCallbacks(statusClearRunnable)
        val hasMsg = !msg.isNullOrEmpty()
        if (!hasMsg && statusBanner.visibility == View.GONE) {
            return
        }
        if (hasMsg) {
            val prevText = statusBanner.text
            val wasVisible = statusBanner.visibility == View.VISIBLE
            if (!wasVisible || prevText != msg) {
                statusBanner.text = msg
                statusBanner.visibility = View.VISIBLE
                if (!wasVisible) {
                    refreshSpacerAndWidths()
                    onNoticeChanged?.invoke()
                }
            }
            if (autoDismissMs > 0L) {
                handler.postDelayed(statusClearRunnable, autoDismissMs)
            }
        } else {
            statusBanner.visibility = View.GONE
            refreshSpacerAndWidths()
            onNoticeChanged?.invoke()
        }
    }

    fun showUndoChip(show: Boolean) {
        val targetVis = if (show) View.VISIBLE else View.GONE
        if (undoChip.visibility == targetVis) return
        undoChip.visibility = targetVis
        refreshSpacerAndWidths()
        onNoticeChanged?.invoke()
    }

    /**
     * When Quick-Paste or Status banner is visible, hide the empty spacer so Quick-Paste stretches
     * seamlessly right up to [<] [>] with zero awkward gap regardless of copied text length!
     */
    private fun refreshSpacerAndWidths() {
        val middleStretches = quickPasteChip.visibility == View.VISIBLE || statusBanner.visibility == View.VISIBLE
        spacer.visibility = if (middleStretches) View.GONE else View.VISIBLE

        if (cursorLeftBtn.visibility != View.VISIBLE) return
        val crowded = middleStretches || undoChip.visibility == View.VISIBLE
        var leftCount = 0
        if (armorBadge.visibility == View.VISIBLE) leftCount++
        if (incognitoBadge.visibility == View.VISIBLE) leftCount++
        if (voiceBtn.visibility == View.VISIBLE) leftCount++
        if (clipboardBtn.visibility == View.VISIBLE) leftCount++
        if (translateBtn.visibility == View.VISIBLE) leftCount++
        if (oneHandedBtn.visibility == View.VISIBLE) leftCount++
        if (floatingBtn.visibility == View.VISIBLE) leftCount++
        val targetDp = when {
            crowded -> 31f
            leftCount <= 1 -> 68f
            leftCount == 2 -> 52f
            else -> 40f
        }
        val targetW = dp(targetDp)
        fun updateW(btn: ImageView) {
            val lp = btn.layoutParams as? LayoutParams ?: return
            if (lp.width != targetW) {
                lp.width = targetW
                btn.layoutParams = lp
            }
        }
        updateW(cursorLeftBtn)
        updateW(cursorRightBtn)
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != View.VISIBLE) {
            activeArrowDelta = 0
            handler.removeCallbacks(arrowRepeater)
        }
    }

    override fun onDetachedFromWindow() {
        activeArrowDelta = 0
        handler.removeCallbacks(arrowRepeater)
        handler.removeCallbacks(statusClearRunnable)
        super.onDetachedFromWindow()
    }
}

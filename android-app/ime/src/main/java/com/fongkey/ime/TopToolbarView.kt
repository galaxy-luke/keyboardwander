package com.fongkey.ime

import android.content.Context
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
import com.fongkey.ipc.ImeThemePalette
import com.fongkey.ipc.ThemeCatalog

/**
 * Pure native Android top utility toolbar with clean vector icons (zero Emoji) and full ImeThemePalette support.
 *
 * Left: [Shield] Armor badge · [繁/簡] OpenCC · [Mic] Offline Voice · [Clipboard] · [a文] Offline Translate · [貼上/復原] chips
 * Right: [<] [>] Cursor nudge arrows (auto-widened when space allows) · [Gear] Direct shortcut to FongKey SettingsActivity
 */
class TopToolbarView(context: Context) : LinearLayout(context) {

    interface Listener {
        fun onToggleTradSimp()
        fun onVoiceButtonClick()
        fun onClipboardToggleClick()
        fun onTranslateToggleClick()
        fun onQuickPasteClick()
        fun onUndoSwipeDelete()
        fun onCursorArrowStep(deltaX: Int)
        fun onOpenSettingsClick()
    }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private val strokePx = 1.85f * density
    private var palette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, isSystemDark = false)

    private val armorIcon: VectorIconDrawable
    private val voiceIcon: VectorIconDrawable
    private val clipboardIcon: VectorIconDrawable
    private val translateIcon: VectorIconDrawable
    private val quickPasteKeyIcon: VectorIconDrawable
    private val undoIcon: VectorIconDrawable
    private val leftArrowIcon: VectorIconDrawable
    private val rightArrowIcon: VectorIconDrawable
    private val settingsIcon: VectorIconDrawable

    private val armorBadge: ImageView
    private val tradSimpBtn: TextView
    private val voiceBtn: ImageView
    private val clipboardBtn: ImageView
    private val translateBtn: ImageView
    private val quickPasteChip: TextView
    private val undoChip: TextView
    private val statusBanner: TextView
    private val cursorLeftBtn: ImageView
    private val cursorRightBtn: ImageView
    private val settingsBtn: ImageView

    private val handler = Handler(Looper.getMainLooper())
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
        setPadding(dp(6f), dp(4f), dp(6f), dp(4f))

        val iconSz = dp(17f)
        val miniIconSz = dp(14f)
        armorIcon = VectorIconDrawable(ImeIcon.SHIELD_LOCK, iconSz, palette.warnText, strokePx)
        voiceIcon = VectorIconDrawable(ImeIcon.MIC, iconSz, palette.keyMainText, strokePx)
        clipboardIcon = VectorIconDrawable(ImeIcon.CLIPBOARD, iconSz, palette.keyMainText, strokePx)
        translateIcon = VectorIconDrawable(ImeIcon.TRANSLATE, dp(18f), palette.keyMainText, strokePx)
        quickPasteKeyIcon = VectorIconDrawable(ImeIcon.KEY, miniIconSz, palette.candPrimaryText, strokePx)
        undoIcon = VectorIconDrawable(ImeIcon.UNDO, miniIconSz, palette.candPrimaryText, strokePx)
        leftArrowIcon = VectorIconDrawable(ImeIcon.CHEVRON_LEFT, dp(16f), palette.keyMainText, strokePx)
        rightArrowIcon = VectorIconDrawable(ImeIcon.CHEVRON_RIGHT, dp(16f), palette.keyMainText, strokePx)
        settingsIcon = VectorIconDrawable(ImeIcon.SETTINGS, iconSz, palette.keyMainText, strokePx)

        armorBadge = makeIconPill(armorIcon, "離線裝甲").apply {
            visibility = View.GONE
        }
        tradSimpBtn = makeTextPill("繁").apply {
            setOnClickListener { listener?.onToggleTradSimp() }
        }
        voiceBtn = makeIconPill(voiceIcon, "離線語音").apply {
            setOnClickListener { listener?.onVoiceButtonClick() }
        }
        clipboardBtn = makeIconPill(clipboardIcon, "裝甲剪貼簿").apply {
            visibility = View.GONE
            setOnClickListener { listener?.onClipboardToggleClick() }
        }
        translateBtn = makeIconPill(translateIcon, "離線即時翻譯").apply {
            setOnClickListener { listener?.onTranslateToggleClick() }
        }
        quickPasteChip = makeTextPill("").apply {
            maxWidth = dp(155f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            compoundDrawablePadding = dp(4f)
            visibility = View.GONE
            setOnClickListener { listener?.onQuickPasteClick() }
        }
        undoChip = makeTextPill("復原").apply {
            setCompoundDrawables(undoIcon, null, null, null)
            compoundDrawablePadding = dp(4f)
            visibility = View.GONE
            setOnClickListener {
                visibility = View.GONE
                listener?.onUndoSwipeDelete()
            }
        }
        statusBanner = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(6f), 0, dp(6f), 0)
            visibility = View.GONE
        }

        val spacer = View(context)

        cursorLeftBtn = makeArrowBtn(leftArrowIcon, "游標左移", -1)
        cursorRightBtn = makeArrowBtn(rightArrowIcon, "游標右移", +1)
        settingsBtn = makeIconPill(settingsIcon, "FongKey 設定").apply {
            setOnClickListener { listener?.onOpenSettingsClick() }
        }

        addView(armorBadge, iconPillLp())
        addView(tradSimpBtn, pillLp())
        addView(voiceBtn, iconPillLp())
        addView(clipboardBtn, iconPillLp())
        addView(translateBtn, iconPillLp())
        addView(quickPasteChip, pillLp())
        addView(undoChip, pillLp())
        addView(statusBanner, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(spacer, LayoutParams(0, 1, 1f))
        addView(cursorLeftBtn, arrowLp())
        addView(cursorRightBtn, arrowLp())
        addView(settingsBtn, LayoutParams(dp(36f), dp(32f)).apply { marginStart = dp(5f) })

        applyTheme(palette)
    }

    fun applyTheme(newPalette: ImeThemePalette) {
        palette = newPalette
        setBackgroundColor(newPalette.imeToolbarBg)

        setPillBg(armorBadge, newPalette.warnBg)
        armorIcon.setIconColor(newPalette.warnText)

        setPillBg(tradSimpBtn, newPalette.candPrimaryBg)
        tradSimpBtn.setTextColor(newPalette.candPrimaryText)

        setPillBg(voiceBtn, newPalette.fnKeyBg)
        voiceIcon.setIconColor(newPalette.keyMainText)

        setPillBg(clipboardBtn, newPalette.fnKeyBg)
        clipboardIcon.setIconColor(newPalette.keyMainText)

        setPillBg(translateBtn, newPalette.fnKeyBg)
        translateIcon.setIconColor(newPalette.keyMainText)

        setPillBg(quickPasteChip, newPalette.candPrimaryBg)
        quickPasteChip.setTextColor(newPalette.candPrimaryText)
        quickPasteKeyIcon.setIconColor(newPalette.candPrimaryText)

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

    private fun setPillBg(view: View, bgColor: Int) {
        val gd = (view.background as? GradientDrawable) ?: GradientDrawable().also { view.background = it }
        gd.setColor(bgColor)
        gd.cornerRadius = dp(8f).toFloat()
    }

    private fun pillLp(): LayoutParams =
        LayoutParams(LayoutParams.WRAP_CONTENT, dp(32f)).apply {
            marginEnd = dp(5f)
        }

    private fun iconPillLp(): LayoutParams =
        LayoutParams(dp(34f), dp(32f)).apply {
            marginEnd = dp(5f)
        }

    private fun arrowLp(): LayoutParams =
        LayoutParams(dp(34f), dp(32f)).apply {
            marginStart = dp(4f)
        }

    private fun makeTextPill(text: String): TextView {
        return TextView(context).apply {
            this.text = text
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(9f), dp(2f), dp(9f), dp(2f))
            background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
        }
    }

    private fun makeIconPill(icon: VectorIconDrawable, desc: String): ImageView {
        return ImageView(context).apply {
            setImageDrawable(icon)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = desc
            background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat() }
        }
    }

    private fun makeArrowBtn(icon: VectorIconDrawable, desc: String, delta: Int): ImageView {
        return makeIconPill(icon, desc).apply {
            setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        activeArrowDelta = delta
                        listener?.onCursorArrowStep(delta)
                        handler.removeCallbacks(arrowRepeater)
                        handler.postDelayed(arrowRepeater, 320L)
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        activeArrowDelta = 0
                        handler.removeCallbacks(arrowRepeater)
                        true
                    }
                    else -> true
                }
            }
        }
    }

    private var voiceButtonVisible: Boolean = true
    private var voiceModelReady: Boolean = true
    private var showVoiceIconPref: Boolean = true

    fun configureToolbar(
        showArrows: Boolean,
        clipEnabled: Boolean,
        showVoiceIcon: Boolean = true,
        voiceReady: Boolean = voiceModelReady,
        showTranslateIcon: Boolean = true,
    ) {
        showVoiceIconPref = showVoiceIcon
        voiceModelReady = voiceReady
        // Only show the toolbar voice button when BOTH pref is on AND voice pack is installed
        // (users can still long-press comma to see the download & security trust prompt)
        voiceButtonVisible = showVoiceIcon && voiceReady
        voiceBtn.visibility = if (voiceButtonVisible) View.VISIBLE else View.GONE
        clipboardBtn.visibility = if (clipEnabled) View.VISIBLE else View.GONE
        translateBtn.visibility = if (showTranslateIcon) View.VISIBLE else View.GONE
        val arrowVis = if (showArrows) View.VISIBLE else View.GONE
        cursorLeftBtn.visibility = arrowVis
        cursorRightBtn.visibility = arrowVis
        refreshArrowWidths()
    }

    fun setTranslateActive(active: Boolean) {
        setPillBg(translateBtn, if (active) palette.accentBg else palette.fnKeyBg)
        translateIcon.setIconColor(if (active) palette.accentText else palette.keyMainText)
    }

    fun setClipboardActive(active: Boolean) {
        setPillBg(clipboardBtn, if (active) palette.accentBg else palette.fnKeyBg)
        clipboardIcon.setIconColor(if (active) palette.accentText else palette.keyMainText)
    }

    fun setQuickPasteEntry(entry: ArmoredClipboardManager.ClipEntry?) {
        if (entry == null) {
            quickPasteChip.visibility = View.GONE
        } else {
            val clean = entry.text.replace('\n', ' ')
            val preview = if (clean.length > 9) clean.take(9) + "…" else clean
            if (entry.isOtp) {
                quickPasteChip.setCompoundDrawables(quickPasteKeyIcon, null, null, null)
                quickPasteChip.text = preview
            } else {
                quickPasteChip.setCompoundDrawables(null, null, null, null)
                quickPasteChip.text = "貼上 $preview"
            }
            quickPasteChip.visibility = View.VISIBLE
        }
        refreshArrowWidths()
    }

    fun setVoiceModelReady(ready: Boolean) {
        voiceModelReady = ready
        voiceButtonVisible = showVoiceIconPref && ready
        voiceBtn.visibility = if (voiceButtonVisible) View.VISIBLE else View.GONE
        voiceBtn.alpha = if (ready) 1.0f else 0.42f
        voiceBtn.contentDescription = if (ready) "離線語音" else "離線語音（尚未下載語音包）"
        refreshArrowWidths()
    }

    fun setArmorActive(active: Boolean) {
        armorBadge.visibility = if (active) View.VISIBLE else View.GONE
        refreshArrowWidths()
    }

    fun setSimplifiedMode(simplified: Boolean) {
        tradSimpBtn.text = if (simplified) "简" else "繁"
    }

    fun showStatus(msg: String?) {
        if (!msg.isNullOrEmpty()) {
            statusBanner.text = msg
            statusBanner.visibility = View.VISIBLE
        } else {
            statusBanner.visibility = View.GONE
        }
        refreshArrowWidths()
    }

    fun showUndoChip(show: Boolean) {
        undoChip.visibility = if (show) View.VISIBLE else View.GONE
        refreshArrowWidths()
    }

    /**
     * When voice button is hidden & no middle chip is crowding the toolbar, widen [<] and [>]
     * cursor buttons to a generous 72dp (2.1x wider!) so cursor nudging is effortless!
     */
    private fun refreshArrowWidths() {
        if (cursorLeftBtn.visibility != View.VISIBLE) return
        val crowded = quickPasteChip.visibility == View.VISIBLE ||
            undoChip.visibility == View.VISIBLE ||
            statusBanner.visibility == View.VISIBLE
        val leftCount = listOf(armorBadge, voiceBtn, clipboardBtn, translateBtn).count { it.visibility == View.VISIBLE }
        val targetDp = when {
            crowded -> 34f
            leftCount <= 1 -> 72f
            leftCount == 2 -> 56f
            else -> 44f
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
        super.onDetachedFromWindow()
    }
}

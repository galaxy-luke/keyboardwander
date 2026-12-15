package com.fongkey.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.fongkey.ipc.ImeThemePalette
import com.fongkey.ipc.ThemeCatalog

/**
 * Pure native Android Canvas SwiftKey-style Offline Handwriting Pad (lives in :ime with ZERO ML Kit
 * or network imports).
 *
 * Key UX features:
 *  - SwiftKey-style 0ms per-stroke live recognition immediately updating the input box on every stroke lift
 *  - Automatic pause-to-commit & clear canvas (default 700ms, adaptive to user's actual inter-stroke rhythm)
 *    with a sleek 3dp bottom-edge countdown progress bar so continuous multi-char writing never tangles!
 *  - Instant Rewrite: top-right button flips to bright amber [✕ 重寫] whenever strokes exist on canvas;
 *    [⌫] also clears active strokes first before deleting editor text.
 *  - Comma key [，🎤] long-press launches offline voice; Period key [。✍] long-press returns to keyboard.
 */
class HandwritingPadView(context: Context) : LinearLayout(context) {

    interface Listener {
        /** Fires on EVERY stroke touch-down so pending auto-commit/watchdog is ALWAYS cancelled! */
        fun onAnyStrokeDown()
        /** Fires ONLY on the first stroke of a new character (captures clean pre-context). */
        fun onStrokeStarted()
        fun onRecognizeStrokes(
            xs: FloatArray,
            ys: FloatArray,
            ts: LongArray,
            strokeLens: IntArray,
            canvasWidth: Int,
            canvasHeight: Int,
        )
        fun onAutoCommitTimeout()
        fun onAdaptiveCommitMsLearned(newAutoCommitMs: Int)
        fun onCanvasCleared()
        fun onQuickPunctuation(literal: String)
        fun onSpaceClick(hasStrokes: Boolean)
        fun onBackspaceClick(hadStrokes: Boolean)
        fun onEnterActionClick(hasStrokes: Boolean)
        fun onReturnKeyboardClick()
        fun onOpenSymbolsClick()
        fun onStartVoiceClick()
        fun onOpenHandwritingDownloadClick()
        fun onToggleFullScreenClick(enabled: Boolean)
    }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private val strokePx = 1.85f * density
    private var palette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, isSystemDark = false)
    private var inkColorMode: Int = 1
    private var keyCornerRadiusDp: Int = 5

    private val kbIcon: VectorIconDrawable
    private val micIcon: VectorIconDrawable
    private val penIcon: VectorIconDrawable
    private val closeIcon: VectorIconDrawable
    private val expandIcon: VectorIconDrawable
    private val collapseIcon: VectorIconDrawable

    private val middle: LinearLayout
    private val inkCanvas: InkCanvasView
    private val rightCol: LinearLayout
    private val compactPunctRow: LinearLayout
    private val compactPunctBtns = ArrayList<TextView>(7)
    private val bottomBar: LinearLayout
    private val missingModelBanner: TextView
    private val topRightBtn: TextView
    private val qMarkBtn: TextView
    private val exMarkBtn: TextView
    private val bsBtn: TextView
    private val kbBtn: TextView
    private val numBtn: TextView
    private val commaBtn: TextView
    private val spaceBtn: TextView
    private val expandBtn: android.widget.ImageView
    private val periodBtn: TextView
    private val enterBtn: TextView
    private var fullScreenMode: Boolean = false

    private val handler = Handler(Looper.getMainLooper())
    private var bsHeld = false
    private val bsRepeater = object : Runnable {
        override fun run() {
            if (bsHeld) {
                listener?.onBackspaceClick(hadStrokes = false)
                handler.postDelayed(this, 65L)
            }
        }
    }

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    init {
        orientation = VERTICAL
        visibility = View.GONE

        kbIcon = VectorIconDrawable(ImeIcon.KEYBOARD, dp(15f), palette.keyMainText, strokePx)
        micIcon = VectorIconDrawable(ImeIcon.MIC, dp(13f), palette.keySubText, strokePx)
        penIcon = VectorIconDrawable(ImeIcon.PEN, dp(13f), palette.keySubText, strokePx)
        closeIcon = VectorIconDrawable(ImeIcon.CLOSE, dp(13f), palette.warnText, strokePx)
        expandIcon = VectorIconDrawable(ImeIcon.EXPAND_FULL, dp(17f), palette.keyMainText, strokePx)
        collapseIcon = VectorIconDrawable(ImeIcon.COLLAPSE_FULL, dp(17f), palette.accentText, strokePx)

        middle = LinearLayout(context).apply {
            orientation = HORIZONTAL
        }

        inkCanvas = InkCanvasView(context).apply {
            onAnyTouchDown = {
                listener?.onAnyStrokeDown()
            }
            onStrokeBegan = {
                updateRewriteButtonState(hasInk = true)
                listener?.onStrokeStarted()
            }
            onTriggerRecognize = { xs, ys, ts, lens, w, h ->
                listener?.onRecognizeStrokes(xs, ys, ts, lens, w, h)
            }
            onTriggerAutoCommit = {
                listener?.onAutoCommitTimeout()
            }
            onAdaptiveMsChanged = { adaptedMs ->
                listener?.onAdaptiveCommitMsLearned(adaptedMs)
            }
            onEmptyStateChanged = { isEmpty ->
                updateRewriteButtonState(hasInk = !isEmpty)
            }
        }

        rightCol = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(4f), dp(4f), dp(5f), dp(4f))
        }
        val rightGap = dp(4f)
        fun addRightBtn(label: String, sp: Float, isLast: Boolean = false, onClick: () -> Unit): TextView {
            val tv = makeTile(label, sp).apply {
                setOnClickListener { onClick() }
            }
            rightCol.addView(
                tv,
                LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply {
                    if (!isLast) bottomMargin = rightGap
                },
            )
            return tv
        }
        topRightBtn = addRightBtn("～", 20f) {
            if (inkCanvas.hasStrokes()) {
                inkCanvas.clearStrokes()
                listener?.onCanvasCleared()
            } else {
                listener?.onQuickPunctuation("～")
            }
        }
        qMarkBtn = addRightBtn("？", 20f) { listener?.onQuickPunctuation("？") }
        exMarkBtn = addRightBtn("！", 20f) { listener?.onQuickPunctuation("！") }
        bsBtn = addRightBtn("⌫", 22f, isLast = true) {}
        bsBtn.setOnClickListener(null)
        bsBtn.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val had = inkCanvas.hasStrokes()
                    if (had) {
                        inkCanvas.clearStrokes()
                        listener?.onCanvasCleared()
                        listener?.onBackspaceClick(hadStrokes = true)
                    } else {
                        bsHeld = true
                        listener?.onBackspaceClick(hadStrokes = false)
                        handler.removeCallbacks(bsRepeater)
                        handler.postDelayed(bsRepeater, 340L)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    bsHeld = false
                    handler.removeCallbacks(bsRepeater)
                    true
                }
                else -> true
            }
        }

        missingModelBanner = TextView(context).apply {
            text = "尚未下載離線繁體中文手寫模型 (~18 MB)\n點此立即前往設定頁下載（下載後永久離線）"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            background = GradientDrawable().apply {
                cornerRadius = dp(10f).toFloat()
            }
            visibility = View.GONE
            setOnClickListener { listener?.onOpenHandwritingDownloadClick() }
        }

        val canvasHolder = FrameLayout(context).apply {
            addView(
                inkCanvas,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
            addView(
                missingModelBanner,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER,
                ).apply {
                    marginStart = dp(16f)
                    marginEnd = dp(16f)
                },
            )
        }

        middle.addView(canvasHolder, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        middle.addView(rightCol, LayoutParams(dp(58f), LayoutParams.MATCH_PARENT))

        // Compact 1-row punctuation + Backspace bar shown ONLY during Full-Screen Handwriting Mode
        compactPunctRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), dp(3f), dp(4f), dp(2f))
            visibility = View.GONE
        }
        val punctItems = listOf("、", "；", "：", "！", "？", "～")
        for (sym in punctItems) {
            val tv = makeTile(sym, 16f).apply {
                setOnClickListener { listener?.onQuickPunctuation(sym) }
            }
            compactPunctBtns.add(tv)
            compactPunctRow.addView(tv, LayoutParams(0, dp(38f), 1f).apply { marginEnd = dp(4f) })
        }
        val compactBs = makeTile("⌫", 20f).apply {
            setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        bsHeld = true
                        listener?.onBackspaceClick(hadStrokes = false)
                        handler.removeCallbacks(bsRepeater)
                        handler.postDelayed(bsRepeater, 340L)
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        bsHeld = false
                        handler.removeCallbacks(bsRepeater)
                        true
                    }
                    else -> true
                }
            }
        }
        compactPunctBtns.add(compactBs)
        compactPunctRow.addView(compactBs, LayoutParams(0, dp(38f), 1.35f))

        bottomBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), dp(3f), dp(4f), dp(4f))
        }
        val bGap = dp(4f)
        val bH = dp(40f)

        kbBtn = makeTile("鍵盤", 13f).apply {
            setCompoundDrawables(kbIcon, null, null, null)
            compoundDrawablePadding = dp(3f)
            setPadding(dp(5f), 0, dp(5f), 0)
            setOnClickListener { listener?.onReturnKeyboardClick() }
        }
        numBtn = makeTile("123", 13.5f).apply {
            setOnClickListener { listener?.onOpenSymbolsClick() }
        }
        commaBtn = makeTile("，", 15f).apply {
            setCompoundDrawables(null, null, micIcon, null)
            compoundDrawablePadding = dp(2f)
            setPadding(dp(3f), 0, dp(3f), 0)
            setOnClickListener { listener?.onQuickPunctuation("，") }
            setOnLongClickListener {
                listener?.onStartVoiceClick()
                true
            }
        }
        spaceBtn = makeTile("繁體台灣 · 空白", 13f).apply {
            setOnClickListener {
                val had = inkCanvas.hasStrokes()
                listener?.onSpaceClick(hasStrokes = had)
            }
        }
        expandBtn = android.widget.ImageView(context).apply {
            setImageDrawable(expandIcon)
            scaleType = android.widget.ImageView.ScaleType.CENTER
            contentDescription = "全螢幕書寫切換"
            background = GradientDrawable().apply { cornerRadius = dp(6f).toFloat() }
            setOnClickListener {
                listener?.onToggleFullScreenClick(!fullScreenMode)
            }
        }
        periodBtn = makeTile("。", 15f).apply {
            setCompoundDrawables(null, null, penIcon, null)
            compoundDrawablePadding = dp(2f)
            setPadding(dp(3f), 0, dp(3f), 0)
            setOnClickListener { listener?.onQuickPunctuation("。") }
            setOnLongClickListener {
                listener?.onReturnKeyboardClick()
                true
            }
        }
        enterBtn = makeTile("搜尋", 15f).apply {
            setOnClickListener {
                listener?.onEnterActionClick(hasStrokes = inkCanvas.hasStrokes())
            }
        }

        bottomBar.addView(kbBtn, LayoutParams(0, bH, 1.38f).apply { marginEnd = bGap })
        bottomBar.addView(numBtn, LayoutParams(0, bH, 0.92f).apply { marginEnd = bGap })
        bottomBar.addView(commaBtn, LayoutParams(0, bH, 1.02f).apply { marginEnd = bGap })
        bottomBar.addView(spaceBtn, LayoutParams(0, bH, 2.38f).apply { marginEnd = bGap })
        bottomBar.addView(expandBtn, LayoutParams(0, bH, 0.96f).apply { marginEnd = bGap })
        bottomBar.addView(periodBtn, LayoutParams(0, bH, 1.02f).apply { marginEnd = bGap })
        bottomBar.addView(enterBtn, LayoutParams(0, bH, 1.72f))

        addView(middle, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(compactPunctRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(bottomBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        applyTheme(palette)
    }

    fun setKeyCornerRadiusDp(radiusDp: Int) {
        keyCornerRadiusDp = radiusDp.coerceIn(0, 14)
        applyTheme(palette)
    }

    fun applyTheme(newPalette: ImeThemePalette) {
        palette = newPalette
        val radius = keyCornerRadiusDp * density
        setBackgroundColor(newPalette.imeBg)
        rightCol.setBackgroundColor(newPalette.imeBg)
        compactPunctRow.setBackgroundColor(newPalette.imeToolbarBg)
        bottomBar.setBackgroundColor(newPalette.imeToolbarBg)
        inkCanvas.applyTheme(newPalette)

        kbIcon.setIconColor(newPalette.keyMainText)
        micIcon.setIconColor(newPalette.keySubText)
        penIcon.setIconColor(newPalette.keySubText)
        closeIcon.setIconColor(newPalette.warnText)
        expandIcon.setIconColor(newPalette.keyMainText)
        collapseIcon.setIconColor(newPalette.accentText)

        fun styleTile(tv: TextView, bg: Int, fg: Int) {
            tv.setTextColor(fg)
            (tv.background as? GradientDrawable)?.apply {
                setColor(bg)
                cornerRadius = radius
            }
        }

        styleTile(qMarkBtn, newPalette.fnKeyBg, newPalette.keyMainText)
        styleTile(exMarkBtn, newPalette.fnKeyBg, newPalette.keyMainText)
        styleTile(bsBtn, newPalette.fnKeyBg, newPalette.keyMainText)
        for (idx in compactPunctBtns.indices) {
            val isBs = idx == compactPunctBtns.lastIndex
            styleTile(compactPunctBtns[idx], if (isBs) newPalette.fnKeyBg else newPalette.keyBg, newPalette.keyMainText)
        }
        styleTile(kbBtn, newPalette.fnKeyBg, newPalette.keyMainText)
        styleTile(numBtn, newPalette.fnKeyBg, newPalette.keyMainText)
        styleTile(commaBtn, newPalette.keyBg, newPalette.keyMainText)
        styleTile(spaceBtn, newPalette.keyBg, newPalette.keyMainText)
        styleTile(periodBtn, newPalette.keyBg, newPalette.keyMainText)
        styleTile(enterBtn, newPalette.accentBg, newPalette.accentText)
        applyExpandButtonStyle(radius)

        missingModelBanner.setTextColor(newPalette.warnText)
        (missingModelBanner.background as? GradientDrawable)?.apply {
            setColor(newPalette.warnBg)
            setStroke(dp(1.2f), newPalette.warnText)
        }

        updateRewriteButtonState(hasInk = inkCanvas.hasStrokes())
        setInkColorMode(inkColorMode)
    }

    private fun updateRewriteButtonState(hasInk: Boolean) {
        val radius = palette.keyCornerRadiusDp * density
        val bg = topRightBtn.background as? GradientDrawable
        if (hasInk) {
            topRightBtn.setCompoundDrawables(closeIcon, null, null, null)
            topRightBtn.compoundDrawablePadding = dp(2f)
            topRightBtn.text = "重寫"
            topRightBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            topRightBtn.setTextColor(palette.warnText)
            bg?.apply {
                setColor(palette.warnBg)
                cornerRadius = radius
            }
        } else {
            topRightBtn.setCompoundDrawables(null, null, null, null)
            topRightBtn.text = "～"
            topRightBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            topRightBtn.setTextColor(palette.keyMainText)
            bg?.apply {
                setColor(palette.fnKeyBg)
                cornerRadius = radius
            }
        }
    }

    private fun applyExpandButtonStyle(radius: Float = keyCornerRadiusDp * density) {
        expandBtn.setImageDrawable(if (fullScreenMode) collapseIcon else expandIcon)
        (expandBtn.background as? GradientDrawable)?.apply {
            setColor(if (fullScreenMode) palette.accentBg else palette.fnKeyBg)
            cornerRadius = radius
        }
    }

    fun setFullScreenMode(enabled: Boolean) {
        if (fullScreenMode == enabled) return
        fullScreenMode = enabled
        middle.visibility = if (enabled) View.GONE else View.VISIBLE
        compactPunctRow.visibility = if (enabled) View.VISIBLE else View.GONE
        applyExpandButtonStyle()
    }

    fun isFullScreenMode(): Boolean = fullScreenMode

    fun compactControlsHeightPx(): Int = dp(88f)

    fun configureTiming(autoCommitMs: Int, adaptiveSpeed: Boolean) {
        inkCanvas.configureTiming(autoCommitMs, adaptiveSpeed)
    }

    fun setInkColorMode(colorMode: Int) {
        inkColorMode = colorMode
        val resolvedColor = when (colorMode) {
            2 -> if (palette.isDark) 0xFF4FC3F7.toInt() else palette.accentBg
            3 -> palette.keyMainText
            else -> if (palette.isDark) 0xFFE040FB.toInt() else 0xFFB81D9C.toInt()
        }
        inkCanvas.setInkColor(resolvedColor)
    }

    fun setEnterActionLabel(label: String, isNewline: Boolean) {
        enterBtn.text = label
        (enterBtn.background as? GradientDrawable)?.setColor(palette.accentBg)
    }

    fun setSimplifiedMode(simplified: Boolean) {
        spaceBtn.text = if (simplified) "简体中文 · 空白" else "繁體台灣 · 空白"
    }

    fun setHintMessage(msg: String) {
        inkCanvas.setHintMessage(msg)
    }

    fun setModelDownloaded(downloaded: Boolean) {
        missingModelBanner.visibility = if (downloaded) View.GONE else View.VISIBLE
    }

    fun clearCanvas() {
        inkCanvas.clearStrokes()
    }

    fun hasStrokes(): Boolean = inkCanvas.hasStrokes()

    private fun makeTile(label: String, sp: Float): TextView {
        return TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                cornerRadius = dp(8f).toFloat()
            }
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != View.VISIBLE) {
            bsHeld = false
            handler.removeCallbacks(bsRepeater)
        }
    }

    override fun onDetachedFromWindow() {
        bsHeld = false
        handler.removeCallbacks(bsRepeater)
        super.onDetachedFromWindow()
    }

    /** Smooth Bézier ink canvas with 0ms per-stroke live recognition + adaptive auto-commit & clear countdown. */
    internal class InkCanvasView(context: Context) : View(context) {
        var onAnyTouchDown: (() -> Unit)? = null
        var onStrokeBegan: (() -> Unit)? = null
        var onTriggerRecognize: ((FloatArray, FloatArray, LongArray, IntArray, Int, Int) -> Unit)? = null
        var onTriggerAutoCommit: (() -> Unit)? = null
        var onAdaptiveMsChanged: ((Int) -> Unit)? = null
        var onEmptyStateChanged: ((Boolean) -> Unit)? = null
        /** In full-screen transparent overlay mode, touches starting at y >= bottomStripTop pass through to controls! */
        var bottomStripTopProvider: (() -> Int)? = null

        private data class StrokeBuf(
            val xs: ArrayList<Float> = ArrayList(64),
            val ys: ArrayList<Float> = ArrayList(64),
            val ts: ArrayList<Long> = ArrayList(64),
            val path: Path = Path(),
        )

        private val strokes = ArrayList<StrokeBuf>(16)
        private var activeStroke: StrokeBuf? = null
        private var activePointerId: Int = MotionEvent.INVALID_POINTER_ID
        private var totalBufferedPoints: Int = 0
        private var lastX = 0f
        private var lastY = 0f
        private var lastStrokeUpMs = 0L
        private var hintText = "在此手寫繁體中文／英文／數字（停筆自動上字清畫布）"

        // Adaptive writing rhythm state (SwiftKey cadence: 0ms per-stroke live recognition + ~700ms auto-commit)
        private var autoCommitMs = 700L
        private var adaptiveEnabled = true
        private var emaInterStrokeGapMs = 190.0
        private var gapSamplesCount = 0
        private var countdownStartMs = 0L
        private var countdownProgress = 0f

        private val density = resources.displayMetrics.density
        private val handler = Handler(Looper.getMainLooper())
        private val autoCommitTicker = object : Runnable {
            override fun run() {
                if (strokes.isEmpty() || activeStroke != null) {
                    countdownProgress = 0f
                    return
                }
                val elapsed = SystemClock.elapsedRealtime() - countdownStartMs
                if (elapsed >= autoCommitMs) {
                    countdownProgress = 0f
                    invalidate()
                    onTriggerAutoCommit?.invoke()
                } else {
                    countdownProgress = ((elapsed - 140f) / (autoCommitMs - 140f).coerceAtLeast(150f)).coerceIn(0f, 1f)
                    invalidate()
                    handler.postDelayed(this, 33L)
                }
            }
        }

        private var bgColor = 0xFFFFFFFF.toInt()
        private var transparentOverlayMode = false
        private val overlayTintPaint = Paint().apply { color = Color.argb(18, 0, 0, 0) }
        private val overlayBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f * density
        }
        private val overlayBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val overlayBadgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 11.5f * density
            typeface = Typeface.DEFAULT_BOLD
        }
        private val overlayBadgeRect = android.graphics.RectF()
        private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFE0ECE8.toInt()
            strokeWidth = 1f * density
            style = Paint.Style.STROKE
            pathEffect = DashPathEffect(floatArrayOf(6f * density, 6f * density), 0f)
        }
        private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF455D59.toInt()
            textAlign = Paint.Align.CENTER
            textSize = 13.5f * density
        }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#45E040FB")
            style = Paint.Style.STROKE
            strokeWidth = 10f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E040FB")
            style = Paint.Style.STROKE
            strokeWidth = 5.2f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val countdownBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF0F766E.toInt()
        }

        fun applyTheme(p: ImeThemePalette) {
            bgColor = p.appSurface
            guidePaint.color = p.appBorder
            hintPaint.color = p.keySubText
            overlayBorderPaint.color = Color.argb(120, Color.red(p.accentBg), Color.green(p.accentBg), Color.blue(p.accentBg))
            overlayBadgePaint.color = Color.argb(215, Color.red(p.accentBg), Color.green(p.accentBg), Color.blue(p.accentBg))
            overlayBadgeTextPaint.color = p.accentText
            invalidate()
        }

        fun setTransparentOverlayMode(enabled: Boolean) {
            transparentOverlayMode = enabled
            invalidate()
        }

        fun configureTiming(commitMs: Int, adaptive: Boolean) {
            autoCommitMs = commitMs.coerceIn(400, 1600).toLong()
            adaptiveEnabled = adaptive
            emaInterStrokeGapMs = ((autoCommitMs - 280.0) / 2.2).coerceIn(80.0, 550.0)
        }

        fun setInkColor(color: Int) {
            inkPaint.color = color
            glowPaint.color = Color.argb(0x45, Color.red(color), Color.green(color), Color.blue(color))
            countdownBarPaint.color = color
            invalidate()
        }

        fun setHintMessage(msg: String) {
            hintText = msg
            invalidate()
        }

        fun hasStrokes(): Boolean = strokes.isNotEmpty()

        fun clearStrokes() {
            handler.removeCallbacks(autoCommitTicker)
            strokes.clear()
            activeStroke = null
            activePointerId = MotionEvent.INVALID_POINTER_ID
            totalBufferedPoints = 0
            lastStrokeUpMs = 0L
            countdownProgress = 0f
            onEmptyStateChanged?.invoke(true)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (transparentOverlayMode) {
                val stripTop = (bottomStripTopProvider?.invoke() ?: height).toFloat().coerceIn(80f * density, h)
                // Ultra-light translucent writing tint ONLY above the bottom strip; ink strokes draw ON TOP of everything!
                canvas.drawRect(0f, 0f, w, stripTop, overlayTintPaint)
                val inset = 1.5f * density
                canvas.drawRect(inset, inset, w - inset, stripTop - inset, overlayBorderPaint)
                if (strokes.isEmpty()) {
                    val label = "全螢幕手寫中 · 直接在螢幕任意處書寫（點右下縮放鈕恢復）"
                    val tw = overlayBadgeTextPaint.measureText(label) + 22f * density
                    val th = 26f * density
                    val top = (stripTop - th - 10f * density).coerceAtLeast(10f * density)
                    overlayBadgeRect.set((w - tw) * 0.5f, top, (w + tw) * 0.5f, top + th)
                    canvas.drawRoundRect(overlayBadgeRect, 13f * density, 13f * density, overlayBadgePaint)
                    val ty = overlayBadgeRect.centerY() - (overlayBadgeTextPaint.descent() + overlayBadgeTextPaint.ascent()) * 0.5f
                    canvas.drawText(label, overlayBadgeRect.centerX(), ty, overlayBadgeTextPaint)
                    return
                }
            } else {
                canvas.drawColor(bgColor)
                canvas.drawLine(12f * density, h * 0.5f, w - 12f * density, h * 0.5f, guidePaint)
                canvas.drawLine(w * 0.5f, 12f * density, w * 0.5f, h - 12f * density, guidePaint)

                if (strokes.isEmpty()) {
                    val ty = h * 0.5f - (hintPaint.descent() + hintPaint.ascent()) * 0.5f
                    canvas.drawText(hintText, w * 0.5f, ty, hintPaint)
                    return
                }
            }
            for (s in strokes) {
                canvas.drawPath(s.path, glowPaint)
                canvas.drawPath(s.path, inkPaint)
            }
            if (countdownProgress > 0f) {
                val barH = 3f * density
                canvas.drawRect(0f, h - barH, w * countdownProgress, h, countdownBarPaint)
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val ptTime = event.eventTime
            val wallNow = SystemClock.elapsedRealtime()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (transparentOverlayMode) {
                        val stripTop = bottomStripTopProvider?.invoke() ?: height
                        // Let taps on the bottom toolbar / candidates / buttons pass cleanly underneath!
                        if (event.y >= stripTop) return false
                    }
                    handler.removeCallbacks(autoCommitTicker)
                    countdownProgress = 0f
                    onAnyTouchDown?.invoke()

                    if (strokes.size >= 40 || totalBufferedPoints >= 2048) {
                        return true
                    }
                    activePointerId = event.getPointerId(0)
                    val x = event.x
                    val y = event.y

                    // Measure natural inter-stroke gap within the SAME character to adapt writing speed!
                    if (adaptiveEnabled && strokes.isNotEmpty() && lastStrokeUpMs > 0L) {
                        val gap = wallNow - lastStrokeUpMs
                        if (gap in 40L..1200L) {
                            emaInterStrokeGapMs = emaInterStrokeGapMs * 0.80 + gap * 0.20
                            gapSamplesCount++
                            if (gapSamplesCount >= 4) {
                                gapSamplesCount = 0
                                val target = (emaInterStrokeGapMs * 2.2 + 280.0).toInt().coerceIn(460, 1400)
                                if (kotlin.math.abs(target - autoCommitMs.toInt()) >= 35) {
                                    autoCommitMs = target.toLong()
                                    onAdaptiveMsChanged?.invoke(target)
                                }
                            }
                        }
                    }

                    val wasEmpty = strokes.isEmpty()
                    val sb = StrokeBuf()
                    sb.xs.add(x)
                    sb.ys.add(y)
                    sb.ts.add(ptTime)
                    totalBufferedPoints++
                    sb.path.moveTo(x, y)
                    sb.path.lineTo(x + 0.5f, y + 0.5f)
                    strokes.add(sb)
                    activeStroke = sb
                    lastX = x
                    lastY = y
                    if (wasEmpty) {
                        onStrokeBegan?.invoke()
                    }
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val sb = activeStroke ?: return true
                    val pIdx = event.findPointerIndex(activePointerId)
                    if (pIdx < 0) return true
                    val minDistSq = (2f * density) * (2f * density)
                    for (hIdx in 0 until event.historySize) {
                        if (totalBufferedPoints >= 2048) break
                        val hx = event.getHistoricalX(pIdx, hIdx)
                        val hy = event.getHistoricalY(pIdx, hIdx)
                        val dx = hx - lastX
                        val dy = hy - lastY
                        if (dx * dx + dy * dy < minDistSq) continue
                        val ht = event.getHistoricalEventTime(hIdx)
                        sb.xs.add(hx)
                        sb.ys.add(hy)
                        sb.ts.add(ht)
                        totalBufferedPoints++
                        sb.path.quadTo(lastX, lastY, (lastX + hx) * 0.5f, (lastY + hy) * 0.5f)
                        lastX = hx
                        lastY = hy
                    }
                    val x = event.getX(pIdx)
                    val y = event.getY(pIdx)
                    val dx = x - lastX
                    val dy = y - lastY
                    if (totalBufferedPoints < 2048 && dx * dx + dy * dy >= minDistSq) {
                        sb.xs.add(x)
                        sb.ys.add(y)
                        sb.ts.add(ptTime)
                        totalBufferedPoints++
                        sb.path.quadTo(lastX, lastY, (lastX + x) * 0.5f, (lastY + y) * 0.5f)
                        lastX = x
                        lastY = y
                    }
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    val upIdx = event.actionIndex
                    if (event.getPointerId(upIdx) == activePointerId) {
                        finishActiveStroke(event.getX(upIdx), event.getY(upIdx), ptTime, wallNow)
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val pIdx = event.findPointerIndex(activePointerId)
                    if (pIdx >= 0) {
                        finishActiveStroke(event.getX(pIdx), event.getY(pIdx), ptTime, wallNow)
                    }
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    // Cancelled system gesture (e.g. edge back-swipe): discard active stroke, NEVER auto-commit!
                    val cancelled = activeStroke
                    activeStroke = null
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                    if (cancelled != null && strokes.isNotEmpty() && strokes.last() === cancelled) {
                        totalBufferedPoints = (totalBufferedPoints - cancelled.xs.size).coerceAtLeast(0)
                        strokes.removeAt(strokes.size - 1)
                        if (strokes.isEmpty()) {
                            handler.removeCallbacks(autoCommitTicker)
                            countdownProgress = 0f
                            onEmptyStateChanged?.invoke(true)
                        }
                    }
                    invalidate()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        private fun finishActiveStroke(x: Float, y: Float, ptTime: Long, wallNow: Long) {
            activeStroke?.let { sb ->
                if (totalBufferedPoints < 2048) {
                    sb.xs.add(x)
                    sb.ys.add(y)
                    sb.ts.add(ptTime)
                    totalBufferedPoints++
                }
                sb.path.lineTo(x, y)
            }
            activeStroke = null
            activePointerId = MotionEvent.INVALID_POINTER_ID
            lastStrokeUpMs = wallNow
            invalidate()
            if (strokes.isNotEmpty()) {
                dispatchRecognize()
                countdownStartMs = wallNow
                handler.removeCallbacks(autoCommitTicker)
                handler.postDelayed(autoCommitTicker, 140L)
            }
        }

        private fun dispatchRecognize() {
            if (strokes.isEmpty()) return
            var total = 0
            for (s in strokes) total += s.xs.size
            if (total == 0) return
            val xs = FloatArray(total)
            val ys = FloatArray(total)
            val ts = LongArray(total)
            val lens = IntArray(strokes.size)
            var idx = 0
            for (sIdx in strokes.indices) {
                val s = strokes[sIdx]
                lens[sIdx] = s.xs.size
                for (p in s.xs.indices) {
                    xs[idx] = s.xs[p]
                    ys[idx] = s.ys[p]
                    ts[idx] = s.ts[p]
                    idx++
                }
            }
            onTriggerRecognize?.invoke(xs, ys, ts, lens, width, height)
        }

        override fun onDetachedFromWindow() {
            handler.removeCallbacks(autoCommitTicker)
            super.onDetachedFromWindow()
        }
    }
}

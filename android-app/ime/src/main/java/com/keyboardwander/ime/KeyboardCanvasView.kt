package com.keyboardwander.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.QuickFlickCatalog
import com.keyboardwander.ipc.ThemeCatalog
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Pure native Android View + Canvas keyboard (zero Compose, zero per-frame allocations in onDraw).
 * Supports:
 *  - Dynamic keyboard height, font scale, independent Zhuyin/English number rows, optional globe key
 *  - Multi-touch thumb rollover + key preview popup
 *  - Flick-down quick symbols & long-press secondary symbols
 *  - Backspace hold-to-repeat + swipe-left word delete with live highlight preview
 *  - Gboard Spacebar horizontal cursor slide (instant 1-line)
 *  - SwiftKey-style Long-Press Spacebar 4-Way Full-Surface Trackpad Mode (dims all key labels into blank tiles!)
 *  - Android 15 setSystemGestureExclusionRects on outer left/right columns
 */
class KeyboardCanvasView(context: Context) : View(context) {

    interface Listener {
        fun onKeyTap(key: KeySpec, normX: Float, normY: Float, tsMs: Long)
        fun onGroupZhuyinPick(key: KeySpec, symbolIndex: Int, wasDragged: Boolean)
        fun onSecondarySymbol(literal: String)
        fun onLongPressAction(action: KeyAction)
        fun onEnterLongPress()
        fun onCursorMove(deltaX: Int, deltaY: Int)
        fun onTrackpadModeChanged(active: Boolean)
        fun onBackspaceSwipePreview(wordSteps: Int)
        fun onBackspaceSwipeCommit()
        fun onBackspaceSwipeCancel()
        fun onBackspaceClearAllCountdown(secondsRemaining: Int)
        fun onBackspaceClearAllPrompt()
        fun onGlideGesture(normXs: FloatArray, normYs: FloatArray)
    }

    var listener: Listener? = null
    private val feedbackHelper = FeedbackHelper(context)

    private data class KeyBox(
        val spec: KeySpec,
        val rect: RectF,
        val contentRect: RectF = rect,
        val hitRect: RectF = rect,
    )

    private enum class FlickDir {
        NONE,
        LEFT,
        UP_LEFT,
        UP,
        UP_RIGHT,
        RIGHT,
        DOWN_RIGHT,
        DOWN,
        DOWN_LEFT,
    }

    private var mode: KeyboardMode = KeyboardMode.DAQIAN_41
    private var shiftState: ShiftState = ShiftState.OFF
    private var simplifiedMode: Boolean = false
    private var isPasswordLayout: Boolean = false
    private var incognitoActive: Boolean = false
    private var enterLabel: String = "換行 ↵"
    private var enterSubLabel: String = ""
    private var enterVisual: EnterKeyVisual = EnterKeyVisual.NEWLINE
    private var enterIsNewlineVisual: Boolean = true
    private var prefs: KeyboardWanderPrefs = KeyboardWanderPrefs()
    private var rows: List<List<KeySpec>> = rebuildRows()
    private val keyBoxes = ArrayList<KeyBox>(72)
    private val keyHitEntries = ArrayList<KeyHitResolver.KeyHitEntry>(72)

    // Gesture & pointer state
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var pressedBox: KeyBox? = null
    private var downX = 0f
    private var downY = 0f
    private var spaceSlideActive = false
    private var trackpadModeActive = false
    private var spaceLastStepX = 0f
    private var spaceLastStepY = 0f
    private var backspaceSwipeActive = false
    private var backspaceLastSteps = 0
    private var flickDownActive = false
    private var longPressFired = false
    private var quickFlickActive = false
    private var quickFlickPeeking = false
    private var quickFlickEverLeftCenter = false
    private var quickFlickDir: FlickDir = FlickDir.NONE
    private var groupPickActive = false
    private var groupPickIndex = 0
    private var groupPickDragged = false

    // Offline QWERTY Glide typing state (pre-allocated buffers -> zero allocations in onDraw)
    private val maxGlidePoints = 160
    private val glidePtsX = FloatArray(maxGlidePoints)
    private val glidePtsY = FloatArray(maxGlidePoints)
    private var glideCount = 0
    private var glideActive = false
    private var glideEligibleDown = false
    private var glideLetterLeft = 0f
    private var glideLetterTop = 0f
    private var glideLetterRight = 1f
    private var glideLetterBottom = 1f

    // Timers
    private val handler = Handler(Looper.getMainLooper())
    private var repeatFired = false
    private var backspaceHoldStartMs = 0L
    private var backspaceLastCountdownSec = 0
    private var backspaceClearAllTriggered = false
    private val backspaceRepeater = object : Runnable {
        override fun run() {
            val box = pressedBox ?: return
            if (box.spec.action == KeyAction.BACKSPACE && !backspaceSwipeActive && !backspaceClearAllTriggered) {
                val elapsed = SystemClock.elapsedRealtime() - backspaceHoldStartMs
                if (elapsed >= 10_000L) {
                    backspaceClearAllTriggered = true
                    backspaceLastCountdownSec = 0
                    listener?.onBackspaceClearAllCountdown(0)
                    if (prefs.hapticEnabled) {
                        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    }
                    listener?.onBackspaceClearAllPrompt()
                    return
                }
                if (elapsed >= 5_000L) {
                    val rem = ((10_000L - elapsed + 999L) / 1000L).toInt().coerceIn(1, 5)
                    if (rem != backspaceLastCountdownSec) {
                        backspaceLastCountdownSec = rem
                        listener?.onBackspaceClearAllCountdown(rem)
                    }
                }
                repeatFired = true
                listener?.onKeyTap(box.spec, 0f, 0f, SystemClock.elapsedRealtime())
                handler.postDelayed(this, 55L)
            }
        }
    }

    private val longPressRunnable = Runnable {
        val box = pressedBox ?: return@Runnable
        if (!flickDownActive && !spaceSlideActive && !trackpadModeActive && !backspaceSwipeActive) {
            val lpAction = box.spec.longPressAction
            if (lpAction != null) {
                longPressFired = true
                if (prefs.hapticEnabled) {
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                }
                listener?.onLongPressAction(lpAction)
                invalidate()
            } else if (box.spec.flickLiteral.isNotEmpty()) {
                longPressFired = true
                if (prefs.hapticEnabled) {
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                }
                listener?.onSecondarySymbol(box.spec.flickLiteral)
                invalidate()
            }
        }
    }

    // Crisp 0.45s long-press on Enter (when showing 搜尋/傳送 -> inserts newline directly)
    private val enterLongPressRunnable = Runnable {
        val box = pressedBox ?: return@Runnable
        if (box.spec.action == KeyAction.ENTER && !longPressFired) {
            longPressFired = true
            if (prefs.hapticEnabled) {
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            }
            listener?.onEnterLongPress()
            invalidate()
        }
    }

    // SwiftKey-style long-press spacebar -> full-keyboard 4-way cursor trackpad mode!
    private val spaceTrackpadRunnable = Runnable {
        val box = pressedBox ?: return@Runnable
        if (box.spec.action == KeyAction.SPACE && !spaceSlideActive) {
            trackpadModeActive = true
            spaceLastStepX = downX
            spaceLastStepY = downY
            if (prefs.hapticEnabled) {
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            }
            listener?.onTrackpadModeChanged(true)
            invalidate()
        }
    }

    // Keyboard-Wander 4-Way Quick-Flick hold-to-peek micro-compass (zero-occlusion blind flick when dragged immediately)
    private val quickFlickPeekRunnable = Runnable {
        val box = pressedBox ?: return@Runnable
        if (box.spec.action == KeyAction.QUICK_FLICK_123 && quickFlickActive && !quickFlickEverLeftCenter) {
            quickFlickPeeking = true
            if (prefs.hapticEnabled) {
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            }
            invalidate()
        }
    }

    // Metrics — ChaoZhuyin / SwiftKey balanced gaps & comfortable tactile targets
    private val density = resources.displayMetrics.density
    private val keyGap = 3.0f * density
    private val rowGap = 5.0f * density
    private var cornerRadius = 8.0f * density
    private val shadowOffsetPx = 1.2f * density
    private val spaceDeadzonePx = 16f * density
    private val spaceStepXPx = 11f * density
    private val spaceStepYPx = 22f * density
    private val bsSwipeDeadzonePx = 24f * density
    private val bsSwipeStepPx = 28f * density
    private val flickDownPx = 24f * density
    private val flickCrossDeadzonePx = 20f * density
    private val exclusionWidthPx = (28f * density).toInt()

    // Current semantic theme palette (updated via applyTheme -> zero per-frame allocations in onDraw)
    private var palette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, isSystemDark = false)

    // Reusable Paints (all mutated only inside applyTheme / onDraw color swaps, zero allocations)
    private var bgColor = palette.imeBg
    private val keyShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val numpadKeyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fnKeyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val langFrameFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val langKeyBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.15f * density
    }
    private val backspaceKeyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val enterKeyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val enterNewlineKeyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val enterPressedPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackpadTilePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackpadSpacePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pressedPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val flickPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val popupPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val flickHudBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val flickHudSelectedPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val flickHudBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
    }
    private val flickHudShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val flickHudTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        textSize = 12.2f * density
        typeface = Typeface.DEFAULT_BOLD
    }
    private val flickPillTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        textSize = 14.5f * density
        typeface = Typeface.DEFAULT_BOLD
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 18.5f * density
        typeface = Typeface.DEFAULT_BOLD
    }
    private val subLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT
        textSize = 10.5f * density
    }
    private val bottomRightHintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT
        textSize = 8.5f * density
    }
    private val popupTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 24f * density
        typeface = Typeface.DEFAULT_BOLD
    }
    private val iconStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val subBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val subBadgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 9.0f * density
        typeface = Typeface.DEFAULT_BOLD
    }
    private val watermarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val glideTrailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val shadowRect = RectF()
    private val langBorderRect = RectF()
    private val popupRect = RectF()
    private val subBadgeRect = RectF()
    private val flickChipRect = RectF()
    private val flickShadowRect = RectF()
    private val stampSettings = CanvasIconStamp(ImeIcon.SETTINGS)
    private val stampMic = CanvasIconStamp(ImeIcon.MIC)
    private val stampPen = CanvasIconStamp(ImeIcon.PEN)
    private val stampClipboard = CanvasIconStamp(ImeIcon.CLIPBOARD)
    private val stampTranslate = CanvasIconStamp(ImeIcon.TRANSLATE)
    private val stampSwap = CanvasIconStamp(ImeIcon.SWAP_HORIZ)
    private val stampIncognito = CanvasIconStamp(ImeIcon.INCOGNITO)
    private val stampResize = CanvasIconStamp(ImeIcon.RESIZE)
    private val stampKeyboard = CanvasIconStamp(ImeIcon.KEYBOARD)
    private val stampSmile = CanvasIconStamp(ImeIcon.SMILE)
    private val stampClose = CanvasIconStamp(ImeIcon.CLOSE)
    private val stampFlickCross = CanvasIconStamp(ImeIcon.FLICK_CROSS)
    private val stampGlobe = CanvasIconStamp(ImeIcon.GLOBE)
    private val stampNewline = CanvasIconStamp(ImeIcon.NEWLINE)
    private val stampSearch = CanvasIconStamp(ImeIcon.SEARCH)
    private val stampSend = CanvasIconStamp(ImeIcon.SEND)
    private val stampGo = CanvasIconStamp(ImeIcon.GO_ARROW)
    private val stampDone = CanvasIconStamp(ImeIcon.DONE_CHECK)
    private val stampNext = CanvasIconStamp(ImeIcon.NEXT_TAB)
    private var colBackspaceFg = palette.keyMainText
    private var colSymNavFg = palette.accentBg
    private var colKeyFg = palette.keyMainText
    private var colEnterFg = palette.accentText
    private var colSubEnterFg = palette.accentText
    private var colSubKeyFg = palette.keySubText
    private var colFlickHudFg = 0xFF141820.toInt()
    private var colFlickHudSelectedFg = Color.WHITE

    init {
        applyTheme(palette)
    }

    fun applyTheme(newPalette: ImeThemePalette) {
        palette = newPalette
        cornerRadius = prefs.keyCornerRadiusDp.coerceIn(0, 14) * density
        bgColor = newPalette.imeBg
        keyShadowPaint.color = newPalette.keyShadow
        keyPaint.color = newPalette.keyBg
        numpadKeyPaint.color = newPalette.keyBg
        fnKeyPaint.color = newPalette.fnKeyBg
        // Background-harmonized non-clickable guard frame around [中/En]:
        // same tone as imeBg (slightly lighter on dark themes, slightly darker on light themes)
        // so outer height stays 100% flush with neighboring keys without visual clash.
        langFrameFillPaint.color = if (newPalette.isDark) {
            blendColor(newPalette.imeBg, Color.WHITE, 0.04f)
        } else {
            blendColor(newPalette.imeBg, Color.BLACK, 0.04f)
        }
        langKeyBorderPaint.color = if (newPalette.isDark) {
            blendColor(newPalette.imeBg, Color.WHITE, 0.15f)
        } else {
            blendColor(newPalette.imeBg, Color.BLACK, 0.14f)
        }
        backspaceKeyPaint.color = newPalette.fnKeyBg
        enterKeyPaint.color = newPalette.accentBg
        enterNewlineKeyPaint.color = newPalette.accentBg
        enterPressedPaint.color = blendColor(newPalette.accentBg, newPalette.keyMainText, 0.16f)
        trackpadTilePaint.color = newPalette.fnKeyBg
        trackpadSpacePaint.color = newPalette.keyPressedBg
        pressedPaint.color = newPalette.keyPressedBg
        flickPaint.color = newPalette.candPrimaryBg
        popupPaint.color = newPalette.accentBg
        popupTextPaint.color = newPalette.accentText
        subBadgePaint.color = newPalette.accentBg
        subBadgeTextPaint.color = newPalette.accentText
        watermarkPaint.color = Color.argb(
            if (newPalette.isDark) 34 else 24,
            Color.red(newPalette.keyMainText),
            Color.green(newPalette.keyMainText),
            Color.blue(newPalette.keyMainText),
        )
        // High-contrast inverted floating surface for 8-Way Quick-Flick 9-grid HUD & 3x4 ribbon
        // so floating chips leap off the keyboard behind them on ALL 22 light/dark themes!
        val warmSurface = (Color.red(newPalette.imeBg) - Color.blue(newPalette.imeBg)) >= 8
        val isBlueAccent = Color.blue(newPalette.accentBg) > Color.red(newPalette.accentBg) + 35 &&
            Color.blue(newPalette.accentBg) > Color.green(newPalette.accentBg) + 20
        if (newPalette.isDark) {
            flickHudBgPaint.color = if (warmSurface) 0xFFF5F2EC.toInt() else 0xFFF1F5F9.toInt()
            flickHudBorderPaint.color = if (warmSurface) 0xFFD6CEC2.toInt() else 0xFFCBD5E1.toInt()
            flickHudShadowPaint.color = Color.argb(175, 0, 0, 0)
            colFlickHudFg = 0xFF141820.toInt()
            flickHudSelectedPaint.color = if (isBlueAccent) 0xFF16A34A.toInt() else 0xFF2563EB.toInt()
            colFlickHudSelectedFg = Color.WHITE
        } else {
            flickHudBgPaint.color = if (warmSurface) 0xFF262320.toInt() else 0xFF1E242E.toInt()
            flickHudBorderPaint.color = if (warmSurface) 0xFF443F39.toInt() else 0xFF334155.toInt()
            flickHudShadowPaint.color = Color.argb(95, 0, 0, 0)
            colFlickHudFg = Color.WHITE
            flickHudSelectedPaint.color = if (isBlueAccent) 0xFF16A34A.toInt() else 0xFF2563EB.toInt()
            colFlickHudSelectedFg = Color.WHITE
        }
        bottomRightHintPaint.color = newPalette.keyEnHintText
        colBackspaceFg = newPalette.keyMainText
        colSymNavFg = if (newPalette.isDark) newPalette.candPrimaryText else newPalette.accentBg
        colKeyFg = newPalette.keyMainText
        colEnterFg = newPalette.accentText
        colSubEnterFg = Color.argb(
            210,
            Color.red(newPalette.accentText),
            Color.green(newPalette.accentText),
            Color.blue(newPalette.accentText),
        )
        colSubKeyFg = newPalette.keySubText
        invalidate()
    }

    private fun blendColor(a: Int, b: Int, ratio: Float): Int {
        val inv = 1f - ratio
        val r = (Color.red(a) * inv + Color.red(b) * ratio).toInt().coerceIn(0, 255)
        val g = (Color.green(a) * inv + Color.green(b) * ratio).toInt().coerceIn(0, 255)
        val bl = (Color.blue(a) * inv + Color.blue(b) * ratio).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, bl)
    }

    private fun rebuildRows(): List<List<KeySpec>> = LayoutSpec.buildRows(
        mode = mode,
        shiftState = shiftState,
        enterLabel = enterLabel,
        enterSubLabel = enterSubLabel,
        showGlobeKey = prefs.showGlobeKey,
        numberRowZhuyin = prefs.numberRowZhuyin,
        numberRowEnglish = prefs.numberRowEnglish,
        showMixedEnHints = prefs.zhuyinMixedEnglish,
        simplifiedMode = simplifiedMode,
        doublePinyinScheme = if (prefs.zhInputMode == KeyboardWanderPrefs.ZH_MODE_PINYIN_DOUBLE) {
            prefs.doublePinyinScheme
        } else {
            0
        },
        isPasswordMode = isPasswordLayout,
    )

    fun setIncognitoActive(active: Boolean) {
        if (incognitoActive == active) return
        incognitoActive = active
        invalidate()
    }

    fun applyPrefs(newPrefs: KeyboardWanderPrefs) {
        val layoutChanged = prefs.heightPercent != newPrefs.heightPercent ||
            prefs.showGlobeKey != newPrefs.showGlobeKey ||
            prefs.numberRowZhuyin != newPrefs.numberRowZhuyin ||
            prefs.numberRowEnglish != newPrefs.numberRowEnglish ||
            prefs.zhuyinMixedEnglish != newPrefs.zhuyinMixedEnglish ||
            prefs.zhInputMode != newPrefs.zhInputMode ||
            prefs.doublePinyinScheme != newPrefs.doublePinyinScheme
        val hitGeometryChanged = prefs.keyHitInsetPercent != newPrefs.keyHitInsetPercent
        prefs = newPrefs
        cornerRadius = newPrefs.keyCornerRadiusDp.coerceIn(0, 14) * density
        if (layoutChanged) {
            rows = rebuildRows()
            requestLayout()
            rebuildKeyBoxes()
        } else if (hitGeometryChanged) {
            rebuildKeyBoxes()
        }
        invalidate()
    }

    fun setLayoutState(
        newMode: KeyboardMode,
        newShiftState: ShiftState,
        newEnterLabel: String,
        newEnterSubLabel: String = "",
        isNewlineMode: Boolean = false,
        isSimplified: Boolean = false,
        newEnterVisual: EnterKeyVisual = if (isNewlineMode) EnterKeyVisual.NEWLINE else EnterKeyVisual.GO,
        isPasswordField: Boolean = false,
    ) {
        val structureUnchanged = rows.isNotEmpty() &&
            mode == newMode &&
            shiftState == newShiftState &&
            simplifiedMode == isSimplified &&
            isPasswordLayout == isPasswordField
        mode = newMode
        shiftState = newShiftState
        simplifiedMode = isSimplified
        isPasswordLayout = isPasswordField
        enterLabel = newEnterLabel
        enterSubLabel = newEnterSubLabel
        enterVisual = newEnterVisual
        enterIsNewlineVisual = (newEnterVisual == EnterKeyVisual.NEWLINE)
        if (structureUnchanged) {
            // Fast path: only Enter key icon/sub-label changed (e.g. composing start/commit);
            // skip rebuilding 45 KeySpecs & KeyBoxes on every word boundary!
            invalidate()
            return
        }
        val newRows = rebuildRows()
        val rowCountChanged = rows.size != newRows.size
        rows = newRows
        if (rowCountChanged) {
            requestLayout()
        }
        rebuildKeyBoxes()
        invalidate()
    }

    fun desiredHeightPx(): Int {
        val rowCount = rows.size.coerceAtLeast(4)
        val scale = prefs.heightPercent / 100f
        // ChaoZhuyin / SwiftKey comfortable row heights (5-row Zhuyin ~265dp, 4-row QWERTY ~234dp)
        val baseRowDp = when {
            rowCount <= 4 -> 56f
            rowCount >= 6 -> 44.5f
            else -> 51f
        }
        val rowHeightPx = (baseRowDp * scale * density).toInt()
        return rowCount * rowHeightPx + (10f * density).toInt()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, desiredHeightPx())
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildKeyBoxes()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && w > 0 && h > 0) {
            systemGestureExclusionRects = listOf(
                Rect(0, 0, exclusionWidthPx, h),
                Rect((w - exclusionWidthPx).coerceAtLeast(0), 0, w, h),
            )
        }
    }

    private fun rebuildKeyBoxes() {
        keyBoxes.clear()
        keyHitEntries.clear()
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || rows.isEmpty()) return

        val padX = 2.5f * density
        val padTop = 4f * density
        val padBottom = 4f * density
        val usableW = w - padX * 2f
        val usableH = h - padTop - padBottom
        val rowH = (usableH - rowGap * (rows.size - 1)) / rows.size
        val insetPercent = prefs.keyHitInsetPercent.coerceIn(0, 20)
        val minHitSizePx = 16f * density

        for (rIdx in rows.indices) {
            val row = rows[rIdx]
            var totalWeight = 0f
            for (k in row) totalWeight += k.weight
            val totalGap = keyGap * (row.size - 1)
            val unitW = (usableW - totalGap) / totalWeight

            val top = padTop + rIdx * (rowH + rowGap)
            val bottom = top + rowH
            var cursorX = padX
            for (k in row) {
                val kw = unitW * k.weight
                val rect = RectF(cursorX, top, cursorX + kw, bottom)
                val isLangToggle = (k.action == KeyAction.MODE_TOGGLE_ZH_EN)
                val langFrameW = if (isLangToggle) {
                    (4.2f * density)
                        .coerceAtMost(((kw - 26f * density) * 0.5f).coerceAtLeast(2.0f * density))
                        .coerceAtMost(((rowH - 26f * density) * 0.5f).coerceAtLeast(2.0f * density))
                } else {
                    0f
                }
                // Visual inner bounds stay 100% unchanged regardless of keyHitInsetPercent
                val contentRect = if (isLangToggle) {
                    RectF(rect.left + langFrameW, rect.top + langFrameW, rect.right - langFrameW, rect.bottom - langFrameW)
                } else {
                    rect
                }
                val hb = KeyHitResolver.computeHitBounds(
                    left = rect.left,
                    top = rect.top,
                    right = rect.right,
                    bottom = rect.bottom,
                    rowHeight = rowH,
                    insetPercent = insetPercent,
                    minHitSizePx = minHitSizePx,
                    isLangToggle = isLangToggle,
                    langFrameInsetPx = langFrameW,
                )
                val hitRect = RectF(hb.left, hb.top, hb.right, hb.bottom)
                keyBoxes.add(KeyBox(k, rect, contentRect, hitRect))
                keyHitEntries.add(
                    KeyHitResolver.KeyHitEntry(
                        visualLeft = rect.left,
                        visualTop = rect.top,
                        visualRight = rect.right,
                        visualBottom = rect.bottom,
                        hitLeft = hb.left,
                        hitTop = hb.top,
                        hitRight = hb.right,
                        hitBottom = hb.bottom,
                        isLangToggle = isLangToggle,
                    ),
                )
                cursorX += kw + keyGap
            }
        }
        // Cache exact letter/symbol grid bounds for normalized Glide coordinates:
        // - Daqian 41: 4x10 Zhuyin CHAR keys (excluding optional top number row LITERAL_TEXT & bottom '-')
        // - QWERTY / ETen26 / Hsu26: 3-row A-Z CHAR keys
        var minL = Float.MAX_VALUE
        var minT = Float.MAX_VALUE
        var maxR = 0f
        var maxB = 0f
        for (box in keyBoxes) {
            val c = box.spec.code
            val inGrid = if (mode == KeyboardMode.DAQIAN_41) {
                box.spec.action == KeyAction.CHAR && c != '-'.code
            } else {
                box.spec.action == KeyAction.CHAR && (c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code)
            }
            if (inGrid) {
                if (box.rect.left < minL) minL = box.rect.left
                if (box.rect.top < minT) minT = box.rect.top
                if (box.rect.right > maxR) maxR = box.rect.right
                if (box.rect.bottom > maxB) maxB = box.rect.bottom
            }
        }
        if (maxR > minL && maxB > minT) {
            glideLetterLeft = minL
            glideLetterTop = minT
            glideLetterRight = maxR
            glideLetterBottom = maxB
        } else {
            glideLetterLeft = 0f
            glideLetterTop = 0f
            glideLetterRight = w.coerceAtLeast(1f)
            glideLetterBottom = h.coerceAtLeast(1f)
        }
    }

    private fun findKeyAt(x: Float, y: Float): KeyBox? {
        val idx = KeyHitResolver.findKeyIndex(keyHitEntries, x, y, prefs.keyHitInsetPercent)
        return if (idx in keyBoxes.indices) keyBoxes[idx] else null
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(bgColor)

        // SwiftKey-style Trackpad Mode: blank muted tiles with zero text distraction
        if (trackpadModeActive) {
            for (box in keyBoxes) {
                val p = if (box.spec.action == KeyAction.SPACE) trackpadSpacePaint else trackpadTilePaint
                canvas.drawRoundRect(box.rect, cornerRadius, cornerRadius, p)
            }
            return
        }

        val fontScale = prefs.fontScalePercent / 100f
        for (box in keyBoxes) {
            val isPressed = (box === pressedBox)
            val isEnter = (box.spec.action == KeyAction.ENTER)
            val isBackspace = (box.spec.action == KeyAction.BACKSPACE)
            val isCapsLock = (box.spec.action == KeyAction.SHIFT && shiftState == ShiftState.CAPS_LOCK)
            val isSingleShift = (box.spec.action == KeyAction.SHIFT && shiftState == ShiftState.SINGLE)
            val isNumpadDigit = box.spec.isNumericHighlight
            val isSymNav = (box.spec.action == KeyAction.MODE_SYMBOLS_MORE || box.spec.action == KeyAction.MODE_RETURN_ALPHA)
            val paint = when {
                isPressed && (flickDownActive || (quickFlickActive && (quickFlickDir != FlickDir.NONE || quickFlickPeeking))) -> flickPaint
                isPressed && (isEnter || isCapsLock) -> enterPressedPaint
                isPressed -> pressedPaint
                isEnter && enterIsNewlineVisual -> enterNewlineKeyPaint
                isEnter || isCapsLock -> enterKeyPaint
                isSingleShift -> flickPaint
                isBackspace -> backspaceKeyPaint
                isNumpadDigit -> numpadKeyPaint
                box.spec.isFunctional -> fnKeyPaint
                else -> keyPaint
            }
            val isLangToggle = (box.spec.action == KeyAction.MODE_TOGGLE_ZH_EN)
            if (isLangToggle) {
                // 1) Full-height non-clickable soft protective frame (flush with neighboring keys)
                canvas.drawRoundRect(box.rect, cornerRadius, cornerRadius, langFrameFillPaint)
                val inset = langKeyBorderPaint.strokeWidth * 0.5f
                langBorderRect.set(
                    box.rect.left + inset,
                    box.rect.top + inset,
                    box.rect.right - inset,
                    box.rect.bottom - inset,
                )
                val borderRadius = (cornerRadius - inset).coerceAtLeast(0f)
                canvas.drawRoundRect(langBorderRect, borderRadius, borderRadius, langKeyBorderPaint)
                // 2) Clickable inner [中/En] keycap inset inside the protective frame (uses visual contentRect)
                val innerRadius = (cornerRadius - (box.contentRect.left - box.rect.left) * 0.65f).coerceAtLeast(3f * density)
                if (!isPressed) {
                    shadowRect.set(
                        box.contentRect.left,
                        box.contentRect.top + shadowOffsetPx * 0.8f,
                        box.contentRect.right,
                        box.contentRect.bottom + shadowOffsetPx * 0.8f,
                    )
                    canvas.drawRoundRect(shadowRect, innerRadius, innerRadius, keyShadowPaint)
                }
                canvas.drawRoundRect(box.contentRect, innerRadius, innerRadius, paint)
            } else {
                if (!isPressed && !isEnter && !isCapsLock) {
                    shadowRect.set(box.rect.left, box.rect.top + shadowOffsetPx, box.rect.right, box.rect.bottom + shadowOffsetPx)
                    canvas.drawRoundRect(shadowRect, cornerRadius, cornerRadius, keyShadowPaint)
                }
                canvas.drawRoundRect(box.rect, cornerRadius, cornerRadius, paint)
            }

            if (box.spec.action == KeyAction.MODE_IME_SWITCH) {
                iconStrokePaint.color = colKeyFg
                stampGlobe.draw(canvas, box.rect.centerX(), box.rect.centerY(), 17f * density, iconStrokePaint)
                continue
            }

            if (isEnter) {
                val enterStamp = when (enterVisual) {
                    EnterKeyVisual.NEWLINE -> stampNewline
                    EnterKeyVisual.SEARCH -> stampSearch
                    EnterKeyVisual.SEND -> stampSend
                    EnterKeyVisual.GO -> stampGo
                    EnterKeyVisual.DONE -> stampDone
                    EnterKeyVisual.NEXT -> stampNext
                }
                iconStrokePaint.color = colEnterFg
                val iconSz = (22f * fontScale).coerceIn(19f, 26f) * density
                enterStamp.draw(canvas, box.rect.centerX(), box.rect.centerY(), iconSz, iconStrokePaint)
                if (enterSubLabel.isNotEmpty()) {
                    subLabelPaint.color = colSubEnterFg
                    subLabelPaint.textSize = 9.2f * density
                    canvas.drawText(
                        enterSubLabel,
                        box.rect.right - 3.2f * density,
                        box.rect.top + subLabelPaint.textSize + 1.5f * density,
                        subLabelPaint,
                    )
                }
                continue
            }

            val isShort = box.spec.label.length <= 1
            val hasCornerSub = box.spec.subLabel.isNotEmpty()
            val hasBottomRight = box.spec.bottomRightLabel.isNotEmpty()
            labelPaint.color = when {
                isEnter || isCapsLock -> colEnterFg
                isSingleShift -> colSymNavFg
                isBackspace -> colBackspaceFg
                isSymNav -> colSymNavFg
                else -> colKeyFg
            }
            var targetSize = when {
                isNumpadDigit -> 23f * fontScale * density
                isBackspace -> 21f * fontScale * density
                isEnter -> 16.5f * fontScale * density
                box.spec.action == KeyAction.GROUP_ZHUYIN -> 16.5f * fontScale * density
                box.spec.action == KeyAction.STROKE_INPUT && isShort -> 23f * fontScale * density
                isShort -> 19f * fontScale * density
                else -> 13.5f * fontScale * density
            }
            val contentRect = box.contentRect
            // Safe-zone bounding-box clamp: even at 140% font scale, main glyphs NEVER collide
            // with top-right corner long-press symbols OR bottom-right QWERTY mixed-EN legends!
            val subSize = (8.5f + (fontScale - 1f) * 2.5f).coerceIn(8.0f, 10.2f) * density
            val safeMaxH = if (hasCornerSub && !isEnter) {
                (contentRect.height() - subSize - 5f * density).coerceAtLeast(11f * density)
            } else {
                contentRect.height() * 0.78f
            }
            if (targetSize > safeMaxH) {
                targetSize = safeMaxH
            }
            labelPaint.textSize = targetSize
            val maxW = contentRect.width() * when {
                (hasCornerSub || hasBottomRight) && !isEnter && isShort -> 0.66f
                else -> 0.86f
            }
            val measured = labelPaint.measureText(box.spec.label)
            if (measured > maxW && measured > 0f) {
                labelPaint.textSize = labelPaint.textSize * (maxW / measured)
            }

            // Shift main glyph cleanly into left safe-zone when right-edge corner legends exist
            val mainX = if ((hasCornerSub || hasBottomRight) && !isEnter && isShort) {
                contentRect.centerX() - (3.2f * density).coerceAtMost(contentRect.width() * 0.11f)
            } else {
                contentRect.centerX()
            }
            val mainYOffset = when {
                isEnter && hasCornerSub -> 3f * density
                hasCornerSub && hasBottomRight -> 0.5f * density
                hasCornerSub -> (subSize * 0.42f).coerceAtMost(5.5f * density)
                else -> 0f
            }
            val textY = contentRect.centerY() + mainYOffset - (labelPaint.descent() + labelPaint.ascent()) * 0.5f
            canvas.drawText(box.spec.label, mainX, textY, labelPaint)

            if (hasCornerSub) {
                if (box.spec.action == KeyAction.MODE_TOGGLE_ZH_EN && simplifiedMode) {
                    // High-contrast theme-matched highlight pill for Simplified mode ("簡") on [中/En]
                    val badgeW = 14.5f * density
                    val badgeH = 11.5f * density
                    val bRight = contentRect.right - 1.5f * density
                    val bTop = contentRect.top + 1.5f * density
                    subBadgeRect.set(bRight - badgeW, bTop, bRight, bTop + badgeH)
                    canvas.drawRoundRect(subBadgeRect, 3.5f * density, 3.5f * density, subBadgePaint)
                    val by = subBadgeRect.centerY() - (subBadgeTextPaint.descent() + subBadgeTextPaint.ascent()) * 0.5f
                    canvas.drawText(box.spec.subLabel, subBadgeRect.centerX(), by, subBadgeTextPaint)
                } else {
                    subLabelPaint.color = if (isEnter || isCapsLock) colSubEnterFg else colSubKeyFg
                    subLabelPaint.textSize = if (isEnter || isCapsLock) 8.8f * density else subSize
                    canvas.drawText(
                        box.spec.subLabel,
                        contentRect.right - 2.2f * density,
                        contentRect.top + subLabelPaint.textSize + 1.2f * density,
                        subLabelPaint,
                    )
                }
            } else {
                val cornerStamp = when {
                    box.spec.action == KeyAction.QUICK_FLICK_123 -> stampFlickCross
                    box.spec.longPressAction == KeyAction.OPEN_SETTINGS -> stampSettings
                    box.spec.longPressAction == KeyAction.START_VOICE -> stampMic
                    box.spec.longPressAction == KeyAction.TOGGLE_HANDWRITING -> stampPen
                    else -> null
                }
                if (cornerStamp != null) {
                    iconStrokePaint.color = colSubKeyFg
                    val iconSz = 9.5f * density
                    cornerStamp.draw(
                        canvas,
                        box.rect.right - iconSz * 0.65f - 2f * density,
                        box.rect.top + iconSz * 0.65f + 2f * density,
                        iconSz,
                        iconStrokePaint,
                    )
                }
            }

            if (hasBottomRight) {
                bottomRightHintPaint.textSize = (8.0f + (fontScale - 1f) * 1.5f).coerceIn(7.8f, 9.2f) * density
                canvas.drawText(
                    box.spec.bottomRightLabel,
                    box.rect.right - 2.6f * density,
                    box.rect.bottom - 2.6f * density,
                    bottomRightHintPaint,
                )
            }
        }

        // Subtle Incognito watermark centered over keyboard (non-obstructive, unmistakable visual state)
        if (incognitoActive) {
            val wmSize = (height * 0.46f).coerceIn(72f * density, 124f * density)
            stampIncognito.draw(canvas, width * 0.5f, height * 0.47f, wmSize, watermarkPaint)
        }

        // Offline QWERTY Glide trail (zero per-frame allocations, tapered fading segments)
        if (glideActive && prefs.glideTrailEnabled && glideCount >= 2) {
            val baseColor = palette.accentBg and 0x00FFFFFF
            val segs = glideCount - 1
            val startIdx = (glideCount - 28).coerceAtLeast(0)
            val span = (glideCount - 1 - startIdx).coerceAtLeast(1)
            for (i in startIdx until segs) {
                val frac = (i - startIdx + 1).toFloat() / span.toFloat()
                val alpha = (40f + 195f * frac).toInt().coerceIn(0, 235)
                glideTrailPaint.color = baseColor or (alpha shl 24)
                glideTrailPaint.strokeWidth = (2.2f + 5.8f * frac) * density
                canvas.drawLine(glidePtsX[i], glidePtsY[i], glidePtsX[i + 1], glidePtsY[i + 1], glideTrailPaint)
            }
        }

        val active = pressedBox
        if (active != null && !active.spec.isFunctional && !glideActive &&
            (active.spec.action == KeyAction.CHAR || active.spec.action == KeyAction.LITERAL_TEXT) &&
            !spaceSlideActive && !backspaceSwipeActive
        ) {
            val displayText = if ((flickDownActive || longPressFired) && active.spec.flickLiteral.isNotEmpty()) {
                active.spec.flickLiteral
            } else {
                active.spec.label
            }
            val pw = (active.rect.width() * 1.25f).coerceAtLeast(38f * density)
            val ph = 46f * density
            val cx = if (width > pw) {
                active.rect.centerX().coerceIn(pw * 0.5f, width - pw * 0.5f)
            } else {
                width * 0.5f
            }
            val bottom = (active.rect.top - 4f * density).coerceAtLeast(ph)
            popupRect.set(cx - pw * 0.5f, bottom - ph, cx + pw * 0.5f, bottom)
            canvas.drawRoundRect(
                popupRect,
                cornerRadius * 1.3f,
                cornerRadius * 1.3f,
                if (flickDownActive) flickPaint else popupPaint,
            )
            popupTextPaint.color = if (flickDownActive) palette.candPrimaryText else palette.accentText
            val py = popupRect.centerY() - (popupTextPaint.descent() + popupTextPaint.ascent()) * 0.5f
            canvas.drawText(displayText, popupRect.centerX(), py, popupTextPaint)
        }

        if (active != null && quickFlickActive && (quickFlickPeeking || quickFlickDir != FlickDir.NONE)) {
            drawQuickFlickHud(canvas, active)
        } else if (active != null && groupPickActive && active.spec.groupLabels.isNotEmpty()) {
            drawGroupZhuyinRibbon(canvas, active)
        }
    }

    private fun drawGroupZhuyinRibbon(canvas: Canvas, activeBox: KeyBox) {
        val labels = activeBox.spec.groupLabels
        val count = labels.size
        if (count == 0) return
        val cellW = 38f * density
        val pillH = 42f * density
        val pad = 4f * density
        val totalW = count * cellW + pad * 2f
        val margin = 6f * density
        val cx = if (width > totalW + margin * 2f) {
            activeBox.rect.centerX().coerceIn(totalW * 0.5f + margin, width - totalW * 0.5f - margin)
        } else {
            width * 0.5f
        }
        val bottom = (activeBox.rect.top - 8f * density).coerceAtLeast(pillH + margin)
        val top = bottom - pillH
        val left = cx - totalW * 0.5f

        flickShadowRect.set(left, top + 2.2f * density, left + totalW, bottom + 2.2f * density)
        canvas.drawRoundRect(flickShadowRect, 12f * density, 12f * density, flickHudShadowPaint)
        flickChipRect.set(left, top, left + totalW, bottom)
        canvas.drawRoundRect(flickChipRect, 12f * density, 12f * density, flickHudBgPaint)
        canvas.drawRoundRect(flickChipRect, 12f * density, 12f * density, flickHudBorderPaint)

        for (i in 0 until count) {
            val cLeft = left + pad + i * cellW
            val cRight = cLeft + cellW
            val selected = (i == groupPickIndex)
            if (selected) {
                popupRect.set(cLeft + 1f * density, top + pad, cRight - 1f * density, bottom - pad)
                canvas.drawRoundRect(popupRect, 8f * density, 8f * density, flickHudSelectedPaint)
            }
            popupTextPaint.color = if (selected) colFlickHudSelectedFg else colFlickHudFg
            popupTextPaint.textSize = 20f * density
            val ty = (top + bottom) * 0.5f - (popupTextPaint.descent() + popupTextPaint.ascent()) * 0.5f
            canvas.drawText(labels[i], (cLeft + cRight) * 0.5f, ty, popupTextPaint)
        }
        popupTextPaint.textSize = 24f * density
    }

    private fun flickActionIdFor(dir: FlickDir): String = when (dir) {
        FlickDir.LEFT -> prefs.flickLeft
        FlickDir.UP_LEFT -> prefs.flickUpLeft
        FlickDir.UP -> prefs.flickUp
        FlickDir.UP_RIGHT -> prefs.flickUpRight
        FlickDir.RIGHT -> prefs.flickRight
        FlickDir.DOWN_RIGHT -> prefs.flickDownRight
        FlickDir.DOWN -> prefs.flickDown
        FlickDir.DOWN_LEFT -> prefs.flickDownLeft
        FlickDir.NONE -> QuickFlickCatalog.ACTION_NONE
    }

    private fun flickKeyActionFor(actionId: String): KeyAction? = when (actionId) {
        QuickFlickCatalog.ACTION_SETTINGS -> KeyAction.OPEN_SETTINGS
        QuickFlickCatalog.ACTION_TRANSLATE -> KeyAction.TOGGLE_TRANSLATE
        QuickFlickCatalog.ACTION_VOICE -> KeyAction.START_VOICE
        QuickFlickCatalog.ACTION_HANDWRITING -> KeyAction.TOGGLE_HANDWRITING
        QuickFlickCatalog.ACTION_CLIPBOARD -> KeyAction.TOGGLE_CLIPBOARD
        QuickFlickCatalog.ACTION_TRAD_SIMP -> KeyAction.TOGGLE_TRAD_SIMP
        QuickFlickCatalog.ACTION_INCOGNITO -> KeyAction.TOGGLE_INCOGNITO
        QuickFlickCatalog.ACTION_RESIZE -> KeyAction.OPEN_RESIZE_OVERLAY
        QuickFlickCatalog.ACTION_ZH_LAYOUT -> KeyAction.CYCLE_ZH_MODE
        QuickFlickCatalog.ACTION_EMOJI -> KeyAction.TOGGLE_EMOJI
        else -> null
    }

    private fun flickStampFor(actionId: String): CanvasIconStamp = when (actionId) {
        QuickFlickCatalog.ACTION_SETTINGS -> stampSettings
        QuickFlickCatalog.ACTION_TRANSLATE -> stampTranslate
        QuickFlickCatalog.ACTION_VOICE -> stampMic
        QuickFlickCatalog.ACTION_HANDWRITING -> stampPen
        QuickFlickCatalog.ACTION_CLIPBOARD -> stampClipboard
        QuickFlickCatalog.ACTION_TRAD_SIMP -> stampSwap
        QuickFlickCatalog.ACTION_INCOGNITO -> stampIncognito
        QuickFlickCatalog.ACTION_RESIZE -> stampResize
        QuickFlickCatalog.ACTION_ZH_LAYOUT -> stampKeyboard
        QuickFlickCatalog.ACTION_EMOJI -> stampSmile
        else -> stampClose
    }

    private fun drawQuickFlickHud(canvas: Canvas, activeBox: KeyBox) {
        if (quickFlickPeeking) {
            val chipW = 66f * density
            val chipH = 30f * density
            val gap = 5.5f * density
            val chipR = 15f * density
            val margin = 6f * density
            val minAnchor = chipW * 1.5f + gap + margin
            val maxAnchor = (width - minAnchor).coerceAtLeast(minAnchor)
            val anchorX = activeBox.rect.centerX().coerceIn(minAnchor, maxAnchor)

            val hasBottomRow = prefs.flickDownLeft != QuickFlickCatalog.ACTION_NONE ||
                prefs.flickDown != QuickFlickCatalog.ACTION_NONE ||
                prefs.flickDownRight != QuickFlickCatalog.ACTION_NONE
            val rowCount = if (hasBottomRow) 3 else 2
            val upArchLift = 4f * density
            val totalHudH = chipH * rowCount + gap * (rowCount - 1) + upArchLift
            val bottomEdge = (activeBox.rect.top - 8f * density).coerceAtLeast(totalHudH + margin)

            val row3Bottom = bottomEdge
            val row3Top = row3Bottom - chipH
            val row2Bottom = if (hasBottomRow) row3Top - gap else bottomEdge
            val row2Top = row2Bottom - chipH
            val row1Bottom = row2Top - gap
            val row1Top = row1Bottom - chipH

            fun drawSlotChip(dir: FlickDir, l: Float, t: Float, r: Float, b: Float) {
                val actId = flickActionIdFor(dir)
                if (actId == QuickFlickCatalog.ACTION_NONE) return
                drawFlickChip(
                    canvas,
                    l,
                    t,
                    r,
                    b,
                    chipR,
                    flickStampFor(actId),
                    QuickFlickCatalog.shortLabelFor(actId),
                    selected = (quickFlickDir == dir),
                    isSinglePill = false,
                )
            }

            // Row 1: ↖ | ↑ | ↗
            drawSlotChip(
                FlickDir.UP_LEFT,
                anchorX - chipW * 1.5f - gap,
                row1Top,
                anchorX - chipW * 0.5f - gap,
                row1Bottom,
            )
            drawSlotChip(
                FlickDir.UP,
                anchorX - chipW * 0.5f,
                row1Top - upArchLift,
                anchorX + chipW * 0.5f,
                row1Bottom - upArchLift,
            )
            drawSlotChip(
                FlickDir.UP_RIGHT,
                anchorX + chipW * 0.5f + gap,
                row1Top,
                anchorX + chipW * 1.5f + gap,
                row1Bottom,
            )
            // Row 2: ← | ✕ 取消 (always safe default center!) | →
            drawSlotChip(
                FlickDir.LEFT,
                anchorX - chipW * 1.5f - gap,
                row2Top,
                anchorX - chipW * 0.5f - gap,
                row2Bottom,
            )
            drawFlickChip(
                canvas,
                anchorX - chipW * 0.5f,
                row2Top,
                anchorX + chipW * 0.5f,
                row2Bottom,
                chipR,
                stampClose,
                "取消",
                selected = (quickFlickDir == FlickDir.NONE),
                isSinglePill = false,
            )
            drawSlotChip(
                FlickDir.RIGHT,
                anchorX + chipW * 0.5f + gap,
                row2Top,
                anchorX + chipW * 1.5f + gap,
                row2Bottom,
            )
            // Row 3 (when any lower slot is configured): ↙ | ↓ | ↘
            if (hasBottomRow) {
                drawSlotChip(
                    FlickDir.DOWN_LEFT,
                    anchorX - chipW * 1.5f - gap,
                    row3Top,
                    anchorX - chipW * 0.5f - gap,
                    row3Bottom,
                )
                drawSlotChip(
                    FlickDir.DOWN,
                    anchorX - chipW * 0.5f,
                    row3Top,
                    anchorX + chipW * 0.5f,
                    row3Bottom,
                )
                drawSlotChip(
                    FlickDir.DOWN_RIGHT,
                    anchorX + chipW * 0.5f + gap,
                    row3Top,
                    anchorX + chipW * 1.5f + gap,
                    row3Bottom,
                )
            }
        } else {
            // Fast blind flick: zero-occlusion single floating pill above active key
            val actId = flickActionIdFor(quickFlickDir)
            if (quickFlickDir == FlickDir.NONE || actId == QuickFlickCatalog.ACTION_NONE) return
            val pillW = 104f * density
            val pillH = 38f * density
            val pillR = 19f * density
            val margin = 6f * density
            val cx = if (width > pillW + margin * 2f) {
                activeBox.rect.centerX().coerceIn(pillW * 0.5f + margin, width - pillW * 0.5f - margin)
            } else {
                width * 0.5f
            }
            val bottom = (activeBox.rect.top - 12f * density).coerceAtLeast(pillH + margin)
            val top = bottom - pillH
            val arrowPrefix = when (quickFlickDir) {
                FlickDir.LEFT -> "← "
                FlickDir.UP_LEFT -> "↖ "
                FlickDir.UP -> "↑ "
                FlickDir.UP_RIGHT -> "↗ "
                FlickDir.RIGHT -> "→ "
                FlickDir.DOWN_RIGHT -> "↘ "
                FlickDir.DOWN -> "↓ "
                FlickDir.DOWN_LEFT -> "↙ "
                FlickDir.NONE -> return
            }
            drawFlickChip(
                canvas,
                cx - pillW * 0.5f,
                top,
                cx + pillW * 0.5f,
                bottom,
                pillR,
                flickStampFor(actId),
                arrowPrefix + QuickFlickCatalog.shortLabelFor(actId),
                selected = true,
                isSinglePill = true,
            )
        }
    }

    private fun drawFlickChip(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        radius: Float,
        stamp: CanvasIconStamp,
        label: String,
        selected: Boolean,
        isSinglePill: Boolean,
    ) {
        val lift = if (selected && !isSinglePill) 1.5f * density else 0f
        val t = top - lift
        val b = bottom - lift
        flickShadowRect.set(left, t + 2.2f * density, right, b + 2.2f * density)
        canvas.drawRoundRect(flickShadowRect, radius, radius, flickHudShadowPaint)

        flickChipRect.set(left, t, right, b)
        if (selected) {
            canvas.drawRoundRect(flickChipRect, radius, radius, flickHudSelectedPaint)
        } else {
            canvas.drawRoundRect(flickChipRect, radius, radius, flickHudBgPaint)
            canvas.drawRoundRect(flickChipRect, radius, radius, flickHudBorderPaint)
        }

        val textPaint = if (isSinglePill) flickPillTextPaint else flickHudTextPaint
        val fgColor = if (selected) colFlickHudSelectedFg else colFlickHudFg
        textPaint.color = fgColor
        iconStrokePaint.color = fgColor

        val iconSz = if (isSinglePill) 16f * density else 13.5f * density
        val iconGap = if (isSinglePill) 6f * density else 4.5f * density
        val textW = textPaint.measureText(label)
        val totalW = iconSz + iconGap + textW
        val startX = (left + right - totalW) * 0.5f
        val cy = (t + b) * 0.5f

        stamp.draw(canvas, startX + iconSz * 0.5f, cy, iconSz, iconStrokePaint)
        val textY = cy - (textPaint.descent() + textPaint.ascent()) * 0.5f
        canvas.drawText(label, startX + iconSz + iconGap, textY, textPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val idx = event.actionIndex
        val pid = event.getPointerId(idx)

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                // Ignore accidental second finger while in active swipe-delete, space-slide, trackpad, or quick-flick mode
                if (action == MotionEvent.ACTION_POINTER_DOWN &&
                    (backspaceSwipeActive || trackpadModeActive || spaceSlideActive || quickFlickActive || groupPickActive)
                ) {
                    return true
                }
                if (activePointerId != MotionEvent.INVALID_POINTER_ID && pressedBox != null &&
                    !spaceSlideActive && !trackpadModeActive && !backspaceSwipeActive &&
                    !quickFlickActive && !groupPickActive && !repeatFired && !longPressFired
                ) {
                    val prev = pressedBox!!
                    if (flickDownActive && prev.spec.flickLiteral.isNotEmpty()) {
                        listener?.onSecondarySymbol(prev.spec.flickLiteral)
                    } else {
                        val nx = if (width > 0) (downX / width).coerceIn(0f, 1f) else 0f
                        val ny = if (height > 0) (downY / height).coerceIn(0f, 1f) else 0f
                        listener?.onKeyTap(prev.spec, nx, ny, event.eventTime)
                    }
                }
                cancelActiveGestures(notifyCancel = true)

                activePointerId = pid
                downX = event.getX(idx)
                downY = event.getY(idx)
                pressedBox = findKeyAt(downX, downY)
                repeatFired = false
                longPressFired = false
                flickDownActive = false

                val box = pressedBox
                glideActive = false
                glideCount = 0
                glideEligibleDown = false
                if (box != null) {
                    feedbackHelper.triggerKeyFeedback(this, prefs, box.spec.action)
                    val c = box.spec.code
                    val enGlideOk = mode == KeyboardMode.QWERTY_EN && prefs.glideTypingEnabled &&
                        box.spec.action == KeyAction.CHAR &&
                        (c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code)
                    val zhGlideOk = prefs.zhuyinGlideEnabled && box.spec.action == KeyAction.CHAR && when (mode) {
                        KeyboardMode.DAQIAN_41 -> true
                        KeyboardMode.ZHUYIN_ETEN26, KeyboardMode.ZHUYIN_HSU26 ->
                            (c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code)
                        else -> false
                    }
                    if (enGlideOk || zhGlideOk) {
                        glideEligibleDown = true
                        glidePtsX[0] = downX
                        glidePtsY[0] = downY
                        glideCount = 1
                    }
                    when (box.spec.action) {
                        KeyAction.BACKSPACE -> {
                            backspaceHoldStartMs = SystemClock.elapsedRealtime()
                            backspaceLastCountdownSec = 0
                            backspaceClearAllTriggered = false
                            handler.postDelayed(backspaceRepeater, 380L)
                        }
                        KeyAction.SPACE -> handler.postDelayed(spaceTrackpadRunnable, 340L)
                        KeyAction.ENTER -> if (box.spec.flickLiteral.isNotEmpty()) {
                            handler.postDelayed(enterLongPressRunnable, 450L)
                        }
                        KeyAction.QUICK_FLICK_123 -> {
                            quickFlickActive = true
                            quickFlickPeeking = false
                            quickFlickEverLeftCenter = false
                            quickFlickDir = FlickDir.NONE
                            handler.postDelayed(quickFlickPeekRunnable, 340L)
                        }
                        KeyAction.GROUP_ZHUYIN -> {
                            groupPickActive = true
                            groupPickIndex = 0
                            groupPickDragged = false
                        }
                        else -> if (box.spec.longPressAction != null || box.spec.flickLiteral.isNotEmpty()) {
                            handler.postDelayed(longPressRunnable, prefs.longPressMs.toLong())
                        }
                    }
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val pIdx = event.findPointerIndex(activePointerId)
                if (pIdx < 0) return true
                val curX = event.getX(pIdx)
                val curY = event.getY(pIdx)
                val box = pressedBox ?: return true

                // Full-surface 4-way cursor trackpad mode (long-press Spacebar)
                if (trackpadModeActive) {
                    val stepX = ((curX - spaceLastStepX) / spaceStepXPx).toInt()
                    val stepY = ((curY - spaceLastStepY) / spaceStepYPx).toInt()
                    if (stepX != 0 || stepY != 0) {
                        spaceLastStepX += stepX * spaceStepXPx
                        spaceLastStepY += stepY * spaceStepYPx
                        listener?.onCursorMove(stepX, stepY)
                    }
                    return true
                }

                // 3x4 Zhuyin grouped key: horizontal slide-pick across floating symbol ribbon
                if (groupPickActive && box.spec.groupLabels.isNotEmpty()) {
                    val count = box.spec.groupLabels.size
                    val dx = curX - downX
                    val stepPx = 26f * density
                    if (abs(dx) >= 14f * density) {
                        groupPickDragged = true
                    }
                    val nextIdx = if (!groupPickDragged) {
                        0
                    } else {
                        ((dx / stepPx).toInt()).coerceIn(0, count - 1)
                    }
                    if (nextIdx != groupPickIndex) {
                        groupPickIndex = nextIdx
                        if (prefs.hapticEnabled) {
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        invalidate()
                    }
                    return true
                }

                // Keyboard-Wander 8-Way Quick-Flick Cross (zero-occlusion blind flick + optional hold-to-peek, Center = Cancel)
                if (quickFlickActive) {
                    val dx = curX - downX
                    val dy = curY - downY
                    val dist = hypot(dx, dy)
                    val candidateDir = if (dist < flickCrossDeadzonePx) {
                        FlickDir.NONE
                    } else {
                        quickFlickEverLeftCenter = true
                        handler.removeCallbacks(quickFlickPeekRunnable)
                        val deg = Math.toDegrees(atan2((-dy).toDouble(), dx.toDouble()))
                        when {
                            deg >= -22.5 && deg < 22.5 -> FlickDir.RIGHT
                            deg >= 22.5 && deg < 67.5 -> FlickDir.UP_RIGHT
                            deg >= 67.5 && deg < 112.5 -> FlickDir.UP
                            deg >= 112.5 && deg < 157.5 -> FlickDir.UP_LEFT
                            deg >= 157.5 || deg < -157.5 -> FlickDir.LEFT
                            deg >= -157.5 && deg < -112.5 -> FlickDir.DOWN_LEFT
                            deg >= -112.5 && deg < -67.5 -> FlickDir.DOWN
                            else -> FlickDir.DOWN_RIGHT
                        }
                    }
                    val newDir = if (candidateDir != FlickDir.NONE &&
                        flickActionIdFor(candidateDir) == QuickFlickCatalog.ACTION_NONE
                    ) {
                        FlickDir.NONE
                    } else {
                        candidateDir
                    }
                    if (newDir != quickFlickDir) {
                        quickFlickDir = newDir
                        if (newDir != FlickDir.NONE && prefs.hapticEnabled) {
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        invalidate()
                    }
                    return true
                }

                // Instant horizontal spacebar cursor slide
                if (box.spec.action == KeyAction.SPACE) {
                    val dx = curX - downX
                    if (!spaceSlideActive && abs(dx) >= spaceDeadzonePx) {
                        handler.removeCallbacks(spaceTrackpadRunnable)
                        spaceSlideActive = true
                        spaceLastStepX = curX
                    }
                    if (spaceSlideActive) {
                        val stepDelta = ((curX - spaceLastStepX) / spaceStepXPx).toInt()
                        if (stepDelta != 0) {
                            spaceLastStepX += stepDelta * spaceStepXPx
                            listener?.onCursorMove(stepDelta, 0)
                        }
                    }
                    return true
                }

                if (box.spec.action == KeyAction.BACKSPACE) {
                    if (backspaceClearAllTriggered) return true
                    val dx = downX - curX
                    if (!backspaceSwipeActive && dx >= bsSwipeDeadzonePx) {
                        handler.removeCallbacks(backspaceRepeater)
                        if (backspaceLastCountdownSec > 0) {
                            backspaceLastCountdownSec = 0
                            listener?.onBackspaceClearAllCountdown(0)
                        }
                        backspaceSwipeActive = true
                        backspaceLastSteps = 1
                        listener?.onBackspaceSwipePreview(1)
                    } else if (backspaceSwipeActive) {
                        val steps = ((dx - bsSwipeDeadzonePx) / bsSwipeStepPx).toInt().coerceAtLeast(0) + 1
                        if (steps != backspaceLastSteps) {
                            backspaceLastSteps = steps
                            listener?.onBackspaceSwipePreview(steps)
                        }
                    }
                    return true
                }

                // Offline QWERTY Glide typing detection (3 sensitivity levels; ignores pure vertical symbol flicks)
                if (glideEligibleDown && !longPressFired && !flickDownActive) {
                    val moveDist = hypot(curX - downX, curY - downY)
                    val startThresholdPx = when (prefs.glideSensitivity) {
                        0 -> 30f * density
                        2 -> 15f * density
                        else -> 22f * density
                    }
                    val pureDownFlick = prefs.flickDownSymbols && box.spec.flickLiteral.isNotEmpty() &&
                        (curY - downY) > abs(curX - downX) * 1.45f && (curY - downY) > 0f && !glideActive
                    if (!glideActive && !pureDownFlick && moveDist >= startThresholdPx) {
                        val hoveredNow = findKeyAt(curX, curY)
                        if (hoveredNow != null && hoveredNow !== box) {
                            handler.removeCallbacks(longPressRunnable)
                            glideActive = true
                        }
                    }
                    if (glideActive) {
                        val lastX = glidePtsX[glideCount - 1]
                        val lastY = glidePtsY[glideCount - 1]
                        if (hypot(curX - lastX, curY - lastY) >= 4f * density && glideCount < maxGlidePoints) {
                            glidePtsX[glideCount] = curX
                            glidePtsY[glideCount] = curY
                            glideCount++
                        }
                        invalidate()
                        return true
                    }
                }

                if (prefs.flickDownSymbols && !longPressFired && !glideActive &&
                    (box.spec.action == KeyAction.CHAR || box.spec.action == KeyAction.LITERAL_TEXT) &&
                    box.spec.flickLiteral.isNotEmpty()
                ) {
                    val dy = curY - downY
                    val dx = abs(curX - downX)
                    if (!flickDownActive && dy >= flickDownPx && dy > dx * 1.2f) {
                        handler.removeCallbacks(longPressRunnable)
                        flickDownActive = true
                        invalidate()
                        return true
                    } else if (flickDownActive && dy < flickDownPx * 0.6f) {
                        flickDownActive = false
                        invalidate()
                        return true
                    }
                }

                // Sticky anti-slip hysteresis: slight thumb roll near key edge stays locked on the
                // original pressed key; only deliberate movement into another character key's inner
                // hit zone switches target (never jumping off functional keys or snapping via dead-zone).
                if (!flickDownActive && !longPressFired && !box.spec.isFunctional && !box.hitRect.contains(curX, curY)) {
                    val moveHysteresisPx = if (prefs.keyHitInsetPercent > 0) 6f * density else 4f * density
                    if (hypot(curX - downX, curY - downY) >= moveHysteresisPx) {
                        val hovered = findKeyAt(curX, curY)
                        if (hovered != null && hovered !== pressedBox &&
                            !hovered.spec.isFunctional && hovered.hitRect.contains(curX, curY)
                        ) {
                            handler.removeCallbacks(longPressRunnable)
                            pressedBox = hovered
                            downX = curX
                            downY = curY
                            invalidate()
                        }
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                if (pid != activePointerId) return true
                val box = pressedBox
                handler.removeCallbacks(backspaceRepeater)
                handler.removeCallbacks(longPressRunnable)
                handler.removeCallbacks(spaceTrackpadRunnable)
                handler.removeCallbacks(enterLongPressRunnable)
                handler.removeCallbacks(quickFlickPeekRunnable)

                if (glideActive && glideCount >= 2) {
                    val gw = (glideLetterRight - glideLetterLeft).coerceAtLeast(1f)
                    val gh = (glideLetterBottom - glideLetterTop).coerceAtLeast(1f)
                    val nxs = FloatArray(glideCount)
                    val nys = FloatArray(glideCount)
                    for (i in 0 until glideCount) {
                        nxs[i] = ((glidePtsX[i] - glideLetterLeft) / gw).coerceIn(0f, 1f)
                        nys[i] = ((glidePtsY[i] - glideLetterTop) / gh).coerceIn(0f, 1f)
                    }
                    listener?.onGlideGesture(nxs, nys)
                } else if (groupPickActive && box != null && box.spec.groupLabels.isNotEmpty()) {
                    listener?.onGroupZhuyinPick(box.spec, groupPickIndex, groupPickDragged)
                } else if (quickFlickActive) {
                    val mappedAction = flickKeyActionFor(flickActionIdFor(quickFlickDir))
                    if (mappedAction != null) {
                        listener?.onLongPressAction(mappedAction)
                    } else if (quickFlickDir == FlickDir.NONE && !quickFlickEverLeftCenter && !quickFlickPeeking && box != null) {
                        // Crisp short tap (< 340ms without leaving center) -> open 123 Symbols/Numpad
                        // Holding to peek and releasing at center is ALWAYS safe Cancel!
                        val upX = event.getX(idx)
                        val upY = event.getY(idx)
                        val nx = if (width > 0) (upX / width).coerceIn(0f, 1f) else 0f
                        val ny = if (height > 0) (upY / height).coerceIn(0f, 1f) else 0f
                        listener?.onKeyTap(box.spec, nx, ny, event.eventTime)
                    }
                } else if (backspaceSwipeActive) {
                    listener?.onBackspaceSwipeCommit()
                } else if (trackpadModeActive) {
                    listener?.onTrackpadModeChanged(false)
                } else if (flickDownActive && box != null && box.spec.flickLiteral.isNotEmpty()) {
                    listener?.onSecondarySymbol(box.spec.flickLiteral)
                } else if (!spaceSlideActive && !repeatFired && !longPressFired && box != null) {
                    val upX = event.getX(idx)
                    val upY = event.getY(idx)
                    val nx = if (width > 0) (upX / width).coerceIn(0f, 1f) else 0f
                    val ny = if (height > 0) (upY / height).coerceIn(0f, 1f) else 0f
                    listener?.onKeyTap(box.spec, nx, ny, event.eventTime)
                }

                cancelActiveGestures(notifyCancel = false)
                invalidate()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                cancelActiveGestures(notifyCancel = true)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != View.VISIBLE) {
            cancelActiveGestures(notifyCancel = true)
        }
    }

    override fun onDetachedFromWindow() {
        cancelActiveGestures(notifyCancel = true)
        super.onDetachedFromWindow()
    }

    private fun cancelActiveGestures(notifyCancel: Boolean) {
        handler.removeCallbacks(backspaceRepeater)
        handler.removeCallbacks(longPressRunnable)
        handler.removeCallbacks(spaceTrackpadRunnable)
        handler.removeCallbacks(enterLongPressRunnable)
        handler.removeCallbacks(quickFlickPeekRunnable)
        if (notifyCancel && backspaceSwipeActive) {
            listener?.onBackspaceSwipeCancel()
        }
        if (trackpadModeActive) {
            trackpadModeActive = false
            listener?.onTrackpadModeChanged(false)
        }
        if (backspaceLastCountdownSec > 0) {
            backspaceLastCountdownSec = 0
            listener?.onBackspaceClearAllCountdown(0)
        }
        backspaceClearAllTriggered = false
        activePointerId = MotionEvent.INVALID_POINTER_ID
        pressedBox = null
        spaceSlideActive = false
        backspaceSwipeActive = false
        backspaceLastSteps = 0
        flickDownActive = false
        longPressFired = false
        repeatFired = false
        quickFlickActive = false
        quickFlickPeeking = false
        quickFlickEverLeftCenter = false
        quickFlickDir = FlickDir.NONE
        groupPickActive = false
        groupPickIndex = 0
        groupPickDragged = false
        glideActive = false
        glideEligibleDown = false
        glideCount = 0
    }

    fun releaseResources() {
        cancelActiveGestures(notifyCancel = false)
        feedbackHelper.shutdown()
    }
}

package com.fongkey.ime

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
import com.fongkey.ipc.FongKeyPrefs
import com.fongkey.ipc.ImeThemePalette
import com.fongkey.ipc.ThemeCatalog
import kotlin.math.abs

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
    }

    var listener: Listener? = null

    private data class KeyBox(val spec: KeySpec, val rect: RectF)

    private var mode: KeyboardMode = KeyboardMode.DAQIAN_41
    private var shiftState: ShiftState = ShiftState.OFF
    private var simplifiedMode: Boolean = false
    private var enterLabel: String = "換行 ↵"
    private var enterSubLabel: String = ""
    private var enterVisual: EnterKeyVisual = EnterKeyVisual.NEWLINE
    private var enterIsNewlineVisual: Boolean = true
    private var prefs: FongKeyPrefs = FongKeyPrefs()
    private var rows: List<List<KeySpec>> = rebuildRows()
    private val keyBoxes = ArrayList<KeyBox>(72)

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

    // Metrics — tighter gaps maximize physical clickable key surface area (reduces typos!)
    private val density = resources.displayMetrics.density
    private val keyGap = 2.5f * density
    private val rowGap = 4.5f * density
    private var cornerRadius = 8.0f * density
    private val shadowOffsetPx = 1.2f * density
    private val spaceDeadzonePx = 16f * density
    private val spaceStepXPx = 11f * density
    private val spaceStepYPx = 22f * density
    private val bsSwipeDeadzonePx = 24f * density
    private val bsSwipeStepPx = 28f * density
    private val flickDownPx = 24f * density
    private val exclusionWidthPx = (28f * density).toInt()

    // Current semantic theme palette (updated via applyTheme -> zero per-frame allocations in onDraw)
    private var palette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, isSystemDark = false)

    // Reusable Paints (all mutated only inside applyTheme / onDraw color swaps, zero allocations)
    private var bgColor = palette.imeBg
    private val keyShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val numpadKeyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fnKeyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val backspaceKeyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val enterKeyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val enterNewlineKeyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val enterPressedPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackpadTilePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackpadSpacePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pressedPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val flickPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val popupPaint = Paint(Paint.ANTI_ALIAS_FLAG)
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
    private val shadowRect = RectF()
    private val popupRect = RectF()
    private val stampSettings = CanvasIconStamp(ImeIcon.SETTINGS)
    private val stampMic = CanvasIconStamp(ImeIcon.MIC)
    private val stampPen = CanvasIconStamp(ImeIcon.PEN)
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

    init {
        applyTheme(palette)
    }

    fun applyTheme(newPalette: ImeThemePalette) {
        palette = newPalette
        cornerRadius = newPalette.keyCornerRadiusDp * density
        bgColor = newPalette.imeBg
        keyShadowPaint.color = newPalette.keyShadow
        keyPaint.color = newPalette.keyBg
        numpadKeyPaint.color = newPalette.keyBg
        fnKeyPaint.color = newPalette.fnKeyBg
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
    )

    fun applyPrefs(newPrefs: FongKeyPrefs) {
        val layoutChanged = prefs.heightPercent != newPrefs.heightPercent ||
            prefs.showGlobeKey != newPrefs.showGlobeKey ||
            prefs.numberRowZhuyin != newPrefs.numberRowZhuyin ||
            prefs.numberRowEnglish != newPrefs.numberRowEnglish ||
            prefs.zhuyinMixedEnglish != newPrefs.zhuyinMixedEnglish
        prefs = newPrefs
        if (layoutChanged) {
            rows = rebuildRows()
            requestLayout()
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
    ) {
        mode = newMode
        shiftState = newShiftState
        simplifiedMode = isSimplified
        enterLabel = newEnterLabel
        enterSubLabel = newEnterSubLabel
        enterVisual = newEnterVisual
        enterIsNewlineVisual = (newEnterVisual == EnterKeyVisual.NEWLINE)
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
        // Keep 4-row Numpad extra tall and 6-row layouts comfortable without overflowing
        val baseRowDp = when {
            rowCount <= 4 -> 58f
            rowCount >= 6 -> 43f
            else -> 48f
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
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || rows.isEmpty()) return

        val padX = 2.5f * density
        val padTop = 4f * density
        val padBottom = 4f * density
        val usableW = w - padX * 2f
        val usableH = h - padTop - padBottom
        val rowH = (usableH - rowGap * (rows.size - 1)) / rows.size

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
                keyBoxes.add(KeyBox(k, RectF(cursorX, top, cursorX + kw, bottom)))
                cursorX += kw + keyGap
            }
        }
    }

    private fun findKeyAt(x: Float, y: Float): KeyBox? {
        for (box in keyBoxes) {
            if (box.rect.contains(x, y)) return box
        }
        var best: KeyBox? = null
        var bestDist = Float.MAX_VALUE
        for (box in keyBoxes) {
            val cx = box.rect.centerX()
            val cy = box.rect.centerY()
            val d = (x - cx) * (x - cx) + (y - cy) * (y - cy)
            if (d < bestDist) {
                bestDist = d
                best = box
            }
        }
        return best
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
                isPressed && flickDownActive -> flickPaint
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
            if (!isPressed && !isEnter && !isCapsLock) {
                shadowRect.set(box.rect.left, box.rect.top + shadowOffsetPx, box.rect.right, box.rect.bottom + shadowOffsetPx)
                canvas.drawRoundRect(shadowRect, cornerRadius, cornerRadius, keyShadowPaint)
            }
            canvas.drawRoundRect(box.rect, cornerRadius, cornerRadius, paint)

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
                if (box.spec.subLabel.isNotEmpty()) {
                    subLabelPaint.color = colSubEnterFg
                    subLabelPaint.textSize = 9.2f * density
                    canvas.drawText(
                        box.spec.subLabel,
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
                isBackspace -> 23.5f * fontScale * density
                isEnter -> 16.5f * fontScale * density
                isShort -> 18.5f * fontScale * density
                else -> 13.5f * fontScale * density
            }
            // Safe-zone bounding-box clamp: even at 140% font scale, main glyphs NEVER collide
            // with top-right corner long-press symbols OR bottom-right QWERTY mixed-EN legends!
            val subSize = (8.5f + (fontScale - 1f) * 2.5f).coerceIn(8.0f, 10.2f) * density
            val safeMaxH = if (hasCornerSub && !isEnter) {
                (box.rect.height() - subSize - 5f * density).coerceAtLeast(11f * density)
            } else {
                box.rect.height() * 0.78f
            }
            if (targetSize > safeMaxH) {
                targetSize = safeMaxH
            }
            labelPaint.textSize = targetSize
            val maxW = box.rect.width() * when {
                (hasCornerSub || hasBottomRight) && !isEnter && isShort -> 0.66f
                else -> 0.86f
            }
            val measured = labelPaint.measureText(box.spec.label)
            if (measured > maxW && measured > 0f) {
                labelPaint.textSize = labelPaint.textSize * (maxW / measured)
            }

            // Shift main glyph cleanly into left safe-zone when right-edge corner legends exist
            val mainX = if ((hasCornerSub || hasBottomRight) && !isEnter && isShort) {
                box.rect.centerX() - (3.2f * density).coerceAtMost(box.rect.width() * 0.11f)
            } else {
                box.rect.centerX()
            }
            val mainYOffset = when {
                isEnter && hasCornerSub -> 3f * density
                hasCornerSub && hasBottomRight -> 0.5f * density
                hasCornerSub -> (subSize * 0.42f).coerceAtMost(5.5f * density)
                else -> 0f
            }
            val textY = box.rect.centerY() + mainYOffset - (labelPaint.descent() + labelPaint.ascent()) * 0.5f
            canvas.drawText(box.spec.label, mainX, textY, labelPaint)

            if (hasCornerSub) {
                subLabelPaint.color = if (isEnter || isCapsLock) colSubEnterFg else colSubKeyFg
                subLabelPaint.textSize = if (isEnter || isCapsLock) 8.8f * density else subSize
                canvas.drawText(
                    box.spec.subLabel,
                    box.rect.right - 2.6f * density,
                    box.rect.top + subLabelPaint.textSize + 1.5f * density,
                    subLabelPaint,
                )
            } else {
                val cornerStamp = when (box.spec.longPressAction) {
                    KeyAction.OPEN_SETTINGS -> stampSettings
                    KeyAction.START_VOICE -> stampMic
                    KeyAction.TOGGLE_HANDWRITING -> stampPen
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

        val active = pressedBox
        if (active != null && !active.spec.isFunctional &&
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
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val idx = event.actionIndex
        val pid = event.getPointerId(idx)

        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                // Ignore accidental second finger while in active swipe-delete, space-slide, or trackpad mode
                if (action == MotionEvent.ACTION_POINTER_DOWN &&
                    (backspaceSwipeActive || trackpadModeActive || spaceSlideActive)
                ) {
                    return true
                }
                if (activePointerId != MotionEvent.INVALID_POINTER_ID && pressedBox != null &&
                    !spaceSlideActive && !trackpadModeActive && !backspaceSwipeActive &&
                    !repeatFired && !longPressFired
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
                if (box != null) {
                    if (prefs.hapticEnabled) {
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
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

                if (prefs.flickDownSymbols && !longPressFired &&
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

                if (!flickDownActive && !longPressFired) {
                    val hovered = findKeyAt(curX, curY)
                    if (hovered != null && hovered !== pressedBox && !hovered.spec.isFunctional) {
                        handler.removeCallbacks(longPressRunnable)
                        pressedBox = hovered
                        downX = curX
                        downY = curY
                        invalidate()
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

                if (backspaceSwipeActive) {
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
    }
}

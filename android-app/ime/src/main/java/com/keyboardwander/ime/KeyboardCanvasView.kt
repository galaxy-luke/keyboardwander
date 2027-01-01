package com.keyboardwander.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.DevTouchLabContract
import com.keyboardwander.ipc.ExtLanguageCatalog
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.QuickFlickCatalog
import com.keyboardwander.ipc.ThemeCatalog
import com.keyboardwander.pixelboard.PixelItem
import com.keyboardwander.pixelboard.PixelKeycapRenderer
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
        fun onLangPickerLongPressOpen() {}
        fun onQuickLangCapsulePick(langId: String) {}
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

    interface DevTouchTelemetryListener {
        fun onDevLayoutSnapshot(snapshot: DevTouchLabContract.LayoutSnapshot)
        fun onDevKeyTapEvent(record: DevTouchLabContract.TouchEventRecord)
    }

    var listener: Listener? = null
    var devTouchTelemetryListener: DevTouchTelemetryListener? = null
    var suppressKeySound: Boolean = false
    private val feedbackHelper = FeedbackHelper(context)

    private data class KeyBox(
        val spec: KeySpec,
        val rect: RectF,
        val rowIdx: Int,
        val colIdx: Int,
        val boxIdx: Int,
        val stableId: String,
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
    data class ExtLayoutKey(
        val langId: String,
        val shiftState: ShiftState,
        val hasNumberRow: Boolean,
        val showGlobe: Boolean,
        val commaVoice: Boolean,
        val modeToggleLabel: String = "",
    )

    private var simplifiedMode: Boolean = false
    private var isPasswordLayout: Boolean = false
    private var isVoiceBlocked: Boolean = false
    private var extRows: List<List<KeySpec>>? = null
    private var extLayoutKey: ExtLayoutKey? = null
    private var hasExtLangs: Boolean = false
    private var extHasNumberRow: Boolean = false
    private var langToggleLabelOverride: String? = null
    private var langToggleSubOverride: String? = null
    private var quickLangCapsuleEntries: List<Pair<String, String>> = emptyList()
    private var langCapsuleActive = false
    private var langCapsuleIndex = -1
    private val langCapsuleRect = RectF()
    private var langCapsuleCellW = 0f
    private var langCapsulePad = 0f
    private var incognitoActive: Boolean = false
    private var enterLabel: String = AppI18n.t("kb.key.enter_newline", "換行 ↵")
    private var flickVoicePillLabel: String = AppI18n.t("kb.flick.voice_pill", "↓ 語音")
    private var enterSubLabel: String = ""
    private var enterVisual: EnterKeyVisual = EnterKeyVisual.NEWLINE
    private var enterIsNewlineVisual: Boolean = true
    private var prefs: KeyboardWanderPrefs = KeyboardWanderPrefs()
    private var rows: List<List<KeySpec>> = rebuildRows()
    private val keyBoxes = ArrayList<KeyBox>(72)
    private val keyHitEntries = ArrayList<KeyHitResolver.KeyHitEntry>(72)
    private var cachedRowHeightPx = 0f

    // Gesture & pointer state
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var pressedBox: KeyBox? = null
    private var downX = 0f
    private var downY = 0f
    private var downEventTimeMs = 0L

    // Developer Touch Lab gated telemetry state (inactive & zero-overhead during normal typing)
    private var devTouchLabActive: Boolean = false
    private var devLayoutSeq: Int = 0
    private var devEventSeq: Int = 0
    private val devCornerLayoutOut = CornerLegendLayoutMath.Out()
    private val devVisCenterBuf = FloatArray(2)
    private var devInitialDownX = 0f
    private var devInitialDownY = 0f
    private var devInitialDownTimeMs = 0L
    private var devTouchMajorPx = 0f
    private var devTouchMinorPx = 0f
    private var devEffX = 0f
    private var devEffY = 0f
    private var devWasRetargeted = false
    private var devWasGapFallback = false
    private var spaceSlideActive = false
    private var trackpadModeActive = false
    private var spaceLastStepX = 0f
    private var spaceLastStepY = 0f
    private var backspaceSwipeActive = false
    private var backspaceLastSteps = 0
    private var flickDownActive = false
    private var flickUpActive = false
    private var flickLeftActive = false
    private var flickRightActive = false

    private fun isFourWayFlickKey(spec: KeySpec): Boolean =
        (spec.action == KeyAction.CHAR || spec.action == KeyAction.LITERAL_TEXT) &&
            (spec.flickLeftLiteral.isNotEmpty() || spec.flickRightLiteral.isNotEmpty())
    private var longPressFired = false
    private var longPressPopupActive = false
    private var longPressPopupIndex = 0
    private var longPressPopupDragged = false
    private val lpPopupRect = RectF()
    private var lpPopupCols = 1
    private var lpPopupRows = 1
    private var lpPopupReversed = false
    private var lpPopupZone = LongPressPopupMath.AnchorZone.LEFT
    private var lpCellW = 0f
    private var lpCellH = 0f
    private var lpPad = 0f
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

    // Optional Space-keycap Pixel Board dot-matrix animation (zero-alloc in onDraw, 0 ticks when idle)
    private val spacePixelRenderer = PixelKeycapRenderer(context.resources.displayMetrics.density)
    private val spacePixelTickRunnable = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            invalidate()
            val delay = spacePixelRenderer.nextTickDelayMs(now)
            if (delay > 0L) {
                handler.postDelayed(this, delay)
            }
        }
    }

    fun playSpacePixel(
        item: PixelItem,
        isEnglishSpace: Boolean = false,
        durationOverrideMs: Int = 0,
    ) {
        handler.removeCallbacks(spacePixelTickRunnable)
        val now = SystemClock.uptimeMillis()
        spacePixelRenderer.play(
            item = item,
            nowUptimeMs = now,
            isEnglishSpace = isEnglishSpace,
            durationOverrideMs = durationOverrideMs,
        )
        invalidate()
        val delay = spacePixelRenderer.nextTickDelayMs(now)
        if (delay > 0L) {
            handler.postDelayed(spacePixelTickRunnable, delay)
        }
    }

    fun closeSpacePixelGracefully() {
        val now = SystemClock.uptimeMillis()
        if (!spacePixelRenderer.requestGracefulClose(now)) return
        handler.removeCallbacks(spacePixelTickRunnable)
        invalidate()
        val delay = spacePixelRenderer.nextTickDelayMs(now)
        if (delay > 0L) {
            handler.postDelayed(spacePixelTickRunnable, delay)
        }
    }

    fun snapshotSpacePixelStats(): com.keyboardwander.pixelboard.PixelKeycapRenderer.RenderStats =
        spacePixelRenderer.snapshotStats(SystemClock.uptimeMillis())

    fun dismissSpacePixel() {
        handler.removeCallbacks(spacePixelTickRunnable)
        val wasActive = spacePixelRenderer.isActive(SystemClock.uptimeMillis())
        spacePixelRenderer.dismiss()
        if (wasActive) invalidate()
    }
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
        if (!flickDownActive && !flickUpActive && !spaceSlideActive && !trackpadModeActive && !backspaceSwipeActive) {
            val lpOpts = box.spec.longPressOptions
            val lpAction = box.spec.longPressAction
            if (lpOpts.isNotEmpty()) {
                longPressFired = true
                longPressPopupActive = true
                longPressPopupDragged = false
                longPressPopupIndex = box.spec.longPressDefaultIndex.coerceIn(0, lpOpts.lastIndex)
                computeLongPressPopupGeometry(box)
                if (prefs.hapticEnabled) {
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                }
                invalidate()
            } else if (lpAction == KeyAction.OPEN_LANG_PICKER && quickLangCapsuleEntries.isNotEmpty()) {
                longPressFired = true
                langCapsuleActive = true
                langCapsuleIndex = -1
                computeLangCapsuleGeometry(box)
                if (prefs.hapticEnabled) {
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                }
                invalidate()
            } else if (lpAction != null) {
                longPressFired = true
                if (prefs.hapticEnabled) {
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                }
                listener?.onLongPressAction(lpAction)
                invalidate()
            } else {
                val fallbackSymbol = box.spec.longPressFallback.ifEmpty {
                    box.spec.flickLiteral.ifEmpty { box.spec.flickUpLiteral }
                }
                if (fallbackSymbol.isNotEmpty()) {
                    longPressFired = true
                    if (prefs.hapticEnabled) {
                        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    }
                    listener?.onSecondarySymbol(fallbackSymbol)
                    invalidate()
                }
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
    private var keyGap = KeyboardWanderPrefs.DEFAULT_KEY_GAP_DP * density
    private var rowGap = KeyboardWanderPrefs.DEFAULT_ROW_GAP_DP * density
    private var cornerRadius = 8.0f * density
    private var touchBiasConfig = KeyHitResolver.TouchBiasConfig.ZERO
    private var layoutVisualAnchorDxPx = 0f
    private var layoutVisualAnchorDyPx = 0f
    private var activeBopomofoReading: String = ""
    private var legalKeyIndexMask: Long = 0L
    private val keySpecsFlat = ArrayList<KeySpec>(72)
    private val shadowOffsetPx = 1.2f * density
    private val spaceDeadzonePx = 16f * density
    private val spaceStepXPx = 11f * density
    private val spaceStepYPx = 22f * density
    private val bsSwipeDeadzonePx = 24f * density
    private val bsSwipeStepPx = 28f * density
    private val flickDownPx = 24f * density
    private val flickUpPx = 24f * density
    private val flickDownActionPx = 18f * density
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
    private val popupRect = RectF()
    private val cornerLayoutOut = CornerLegendLayoutMath.Out()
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
    private val stampSliders = CanvasIconStamp(ImeIcon.SLIDERS)
    private val stampOneHanded = CanvasIconStamp(ImeIcon.ONE_HANDED)
    private val stampFloating = CanvasIconStamp(ImeIcon.FLOATING_MODE)
    private val stampPunctGrid = CanvasIconStamp(ImeIcon.PUNCT_GRID)
    private val stampMove = CanvasIconStamp(ImeIcon.MOVE_ARROWS)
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
    private var colHintKeyFg = palette.keyEnHintText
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
            flickHudSelectedPaint.color = if (isBlueAccent) 0xFF15803D.toInt() else 0xFF2563EB.toInt()
            colFlickHudSelectedFg = Color.WHITE
        } else {
            flickHudBgPaint.color = if (warmSurface) 0xFF262320.toInt() else 0xFF1E242E.toInt()
            flickHudBorderPaint.color = if (warmSurface) 0xFF443F39.toInt() else 0xFF334155.toInt()
            flickHudShadowPaint.color = Color.argb(95, 0, 0, 0)
            colFlickHudFg = Color.WHITE
            flickHudSelectedPaint.color = if (isBlueAccent) 0xFF15803D.toInt() else 0xFF2563EB.toInt()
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
        colHintKeyFg = newPalette.keyEnHintText
        spacePixelRenderer.applyColors(
            bgColor = newPalette.imeCandidateBg,
            onColor = newPalette.keyMainText,
            offColor = (newPalette.keyMainText and 0x00FFFFFF) or 0x1E000000,
            borderColor = (newPalette.accentBg and 0x00FFFFFF) or 0x88000000.toInt(),
            beamColor = if (newPalette.isDark) 0xFFE6FFF6.toInt() else newPalette.accentBg,
        )
        flickVoicePillLabel = AppI18n.t("kb.flick.voice_pill", "↓ 語音")
        invalidate()
    }

    fun refreshLocalizedLabels() {
        flickVoicePillLabel = AppI18n.t("kb.flick.voice_pill", "↓ 語音")
        rows = rebuildRows()
        rebuildKeyBoxes()
        invalidate()
    }

    private fun blendColor(a: Int, b: Int, ratio: Float): Int {
        val inv = 1f - ratio
        val r = (Color.red(a) * inv + Color.red(b) * ratio).toInt().coerceIn(0, 255)
        val g = (Color.green(a) * inv + Color.green(b) * ratio).toInt().coerceIn(0, 255)
        val bl = (Color.blue(a) * inv + Color.blue(b) * ratio).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, bl)
    }

    private fun rebuildRows(): List<List<KeySpec>> {
        if (mode == KeyboardMode.EXT_LANG && !extRows.isNullOrEmpty()) {
            return extRows!!
        }
        return LayoutSpec.buildRows(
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
            commaFlickDownVoice = prefs.commaFlickDownVoice && !isPasswordLayout && !isVoiceBlocked,
            hideZhuyinPeriodKey = prefs.hideZhuyinPeriodKey,
            zhuyinFlickMode = prefs.zhuyinFlickMode,
            englishFlickMode = prefs.englishFlickMode,
            hasExtLangs = hasExtLangs,
            langToggleLabelOverride = langToggleLabelOverride,
            langToggleSubOverride = langToggleSubOverride,
        )
    }

    fun setIncognitoActive(active: Boolean) {
        if (incognitoActive == active) return
        incognitoActive = active
        invalidate()
    }

    fun applyPrefs(newPrefs: KeyboardWanderPrefs) {
        val layoutChanged = prefs.activeHeightPercent() != newPrefs.activeHeightPercent() ||
            prefs.heightPercent != newPrefs.heightPercent ||
            prefs.showGlobeKey != newPrefs.showGlobeKey ||
            prefs.numberRowZhuyin != newPrefs.numberRowZhuyin ||
            prefs.numberRowEnglish != newPrefs.numberRowEnglish ||
            prefs.zhuyinMixedEnglish != newPrefs.zhuyinMixedEnglish ||
            prefs.zhInputMode != newPrefs.zhInputMode ||
            prefs.doublePinyinScheme != newPrefs.doublePinyinScheme ||
            prefs.commaFlickDownVoice != newPrefs.commaFlickDownVoice ||
            prefs.hideZhuyinPeriodKey != newPrefs.hideZhuyinPeriodKey ||
            prefs.zhuyinFlickMode != newPrefs.zhuyinFlickMode ||
            prefs.englishFlickMode != newPrefs.englishFlickMode
        val gapChanged = prefs.keyGapDp != newPrefs.keyGapDp || prefs.rowGapDp != newPrefs.rowGapDp
        prefs = newPrefs
        cornerRadius = newPrefs.keyCornerRadiusDp.coerceIn(0, 14) * density
        keyGap = newPrefs.keyGapDp.coerceIn(0, 10) * density
        rowGap = newPrefs.rowGapDp.coerceIn(0, 12) * density
        if (layoutChanged) {
            rows = rebuildRows()
            requestLayout()
            rebuildKeyBoxes()
        } else if (gapChanged) {
            rebuildKeyBoxes()
        } else {
            refreshTouchBiasConfig()
        }
        invalidate()
    }

    private fun refreshTouchBiasConfig() {
        val halfDpPx = 0.5f * density
        val parsedGrid = KeyboardWanderPrefs.parseTouchBiasGridHalfDp(prefs.touchBiasGridHalfDp)
        var gridDx: FloatArray? = null
        var gridDy: FloatArray? = null
        if (parsedGrid != null) {
            val dxArr = FloatArray(KeyboardWanderPrefs.TOUCH_BIAS_GRID_ZONES)
            val dyArr = FloatArray(KeyboardWanderPrefs.TOUCH_BIAS_GRID_ZONES)
            for (z in 0 until KeyboardWanderPrefs.TOUCH_BIAS_GRID_ZONES) {
                dxArr[z] = parsedGrid[z * 2] * halfDpPx
                dyArr[z] = parsedGrid[z * 2 + 1] * halfDpPx
            }
            gridDx = dxArr
            gridDy = dyArr
        }
        val hasCharAndSpaceRows = rows.size >= 4 && mode.traits.hasCharAndSpaceRows
        touchBiasConfig = KeyHitResolver.TouchBiasConfig(
            leftDxPx = prefs.touchBiasLeftXHalfDp.coerceIn(
                KeyboardWanderPrefs.TOUCH_BIAS_MIN_HALF_DP,
                KeyboardWanderPrefs.TOUCH_BIAS_MAX_HALF_DP,
            ) * halfDpPx,
            leftDyPx = prefs.touchBiasLeftYHalfDp.coerceIn(
                KeyboardWanderPrefs.TOUCH_BIAS_MIN_HALF_DP,
                KeyboardWanderPrefs.TOUCH_BIAS_MAX_HALF_DP,
            ) * halfDpPx,
            rightDxPx = prefs.touchBiasRightXHalfDp.coerceIn(
                KeyboardWanderPrefs.TOUCH_BIAS_MIN_HALF_DP,
                KeyboardWanderPrefs.TOUCH_BIAS_MAX_HALF_DP,
            ) * halfDpPx,
            rightDyPx = prefs.touchBiasRightYHalfDp.coerceIn(
                KeyboardWanderPrefs.TOUCH_BIAS_MIN_HALF_DP,
                KeyboardWanderPrefs.TOUCH_BIAS_MAX_HALF_DP,
            ) * halfDpPx,
            gridDxPx = gridDx,
            gridDyPx = gridDy,
            visualAnchorDxPx = if (hasCharAndSpaceRows) layoutVisualAnchorDxPx else 0f,
            visualAnchorDyPx = if (hasCharAndSpaceRows) layoutVisualAnchorDyPx else 0f,
            spaceRowFadeStartV = if (hasCharAndSpaceRows) 0.78f else 1.0f,
            verticalRowGradient = hasCharAndSpaceRows && gridDx == null,
        )
    }

    fun setActiveBopomofoReading(reading: String) {
        if (activeBopomofoReading == reading) return
        activeBopomofoReading = reading
        recomputeLegalKeyMask()
    }

    private fun recomputeLegalKeyMask() {
        legalKeyIndexMask = if (mode == KeyboardMode.DAQIAN_41 && activeBopomofoReading.isNotEmpty()) {
            ZhuyinLegalNextKeys.computeLegalKeyIndexMask(activeBopomofoReading, keySpecsFlat)
        } else {
            0L
        }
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
        voiceBlocked: Boolean = isPasswordField,
        newExtRows: List<List<KeySpec>>? = null,
        newExtLayoutKey: ExtLayoutKey? = null,
        newHasExtLangs: Boolean = false,
        newExtHasNumberRow: Boolean = false,
        newLangToggleLabel: String? = null,
        newLangToggleSub: String? = null,
        newQuickLangCapsule: List<Pair<String, String>> = emptyList(),
    ) {
        val structureUnchanged = rows.isNotEmpty() &&
            mode == newMode &&
            shiftState == newShiftState &&
            simplifiedMode == isSimplified &&
            isPasswordLayout == isPasswordField &&
            isVoiceBlocked == voiceBlocked &&
            extLayoutKey == newExtLayoutKey &&
            hasExtLangs == newHasExtLangs &&
            extHasNumberRow == newExtHasNumberRow &&
            langToggleLabelOverride == newLangToggleLabel &&
            langToggleSubOverride == newLangToggleSub
        val modeChanged = mode != newMode
        mode = newMode
        if (modeChanged) {
            dismissSpacePixel()
        }
        shiftState = newShiftState
        simplifiedMode = isSimplified
        isPasswordLayout = isPasswordField
        isVoiceBlocked = voiceBlocked
        extRows = newExtRows
        extLayoutKey = newExtLayoutKey
        hasExtLangs = newHasExtLangs
        extHasNumberRow = newExtHasNumberRow
        langToggleLabelOverride = newLangToggleLabel
        langToggleSubOverride = newLangToggleSub
        quickLangCapsuleEntries = newQuickLangCapsule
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
        val scale = prefs.activeHeightPercent() / 100f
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
        keySpecsFlat.clear()
        stableIdToIndex.clear()
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || rows.isEmpty()) return

        val padX = 2.5f * density
        val padTop = 4f * density
        val padBottom = 4f * density
        val usableW = w - padX * 2f
        val usableH = h - padTop - padBottom
        val rowH = ((usableH - rowGap * (rows.size - 1)) / rows.size).coerceAtLeast(1f)
        cachedRowHeightPx = rowH

        for (rIdx in rows.indices) {
            val row = rows[rIdx]
            var totalWeight = 0f
            for (k in row) totalWeight += k.weight
            val totalGap = keyGap * (row.size - 1)
            val unitW = ((usableW - totalGap) / totalWeight.coerceAtLeast(1f)).coerceAtLeast(1f)

            val top = padTop + rIdx * (rowH + rowGap)
            val bottom = top + rowH
            var cursorX = padX
            for (cIdx in row.indices) {
                val k = row[cIdx]
                val kw = unitW * k.weight
                val rect = RectF(cursorX, top, cursorX + kw, bottom)
                val idx = keyBoxes.size
                val stableId = VirtualKeyFocusMapper.stableId(rIdx, cIdx, k.action.name)
                keyBoxes.add(KeyBox(k, rect, rowIdx = rIdx, colIdx = cIdx, boxIdx = idx, stableId = stableId))
                stableIdToIndex[stableId] = idx
                keySpecsFlat.add(k)
                keyHitEntries.add(
                    KeyHitResolver.KeyHitEntry(
                        left = rect.left,
                        top = rect.top,
                        right = rect.right,
                        bottom = rect.bottom,
                    ),
                )
                cursorX += kw + keyGap
            }
        }
        // Compute layout-level visual glyph anchor shift (average geomCenter - visCenter over
        // non-functional CHAR keys) so hit lookup automatically aligns with where letters are drawn.
        var anchorSx = 0.0
        var anchorSy = 0.0
        var anchorCnt = 0
        for (b in keyBoxes) {
            if (!b.spec.isFunctional && b.spec.action == KeyAction.CHAR) {
                computeVisualGlyphCenter(b, devVisCenterBuf)
                anchorSx += (b.rect.centerX() - devVisCenterBuf[0]).toDouble()
                anchorSy += (b.rect.centerY() - devVisCenterBuf[1]).toDouble()
                anchorCnt++
            }
        }
        if (anchorCnt > 0) {
            layoutVisualAnchorDxPx = (anchorSx / anchorCnt).toFloat()
            layoutVisualAnchorDyPx = (anchorSy / anchorCnt).toFloat()
        } else {
            layoutVisualAnchorDxPx = 0f
            layoutVisualAnchorDyPx = 0f
        }
        refreshTouchBiasConfig()
        recomputeLegalKeyMask()
        if (devTouchLabActive) {
            emitDevLayoutSnapshotIfReady()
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
        notifyAccessibilityTreeChanged()
    }

    fun setDevTouchLabActive(active: Boolean, forceSnapshot: Boolean = false) {
        val changed = devTouchLabActive != active
        devTouchLabActive = active
        if (active && (changed || forceSnapshot)) {
            emitDevLayoutSnapshotIfReady()
        }
    }

    private fun computeVisualGlyphCenter(box: KeyBox, outXY: FloatArray) {
        val rect = box.rect
        if (box.spec.action == KeyAction.MODE_IME_SWITCH || box.spec.action == KeyAction.ENTER) {
            outXY[0] = rect.centerX()
            outXY[1] = rect.centerY()
            return
        }
        val fontScale = prefs.fontScalePercent / 100f
        val subScale = prefs.subLabelScalePercent.coerceIn(70, 160) / 100f
        val isShort = box.spec.label.length <= 1
        val hasCornerSub = box.spec.subLabel.isNotEmpty()
        val isSimplifiedBadge = hasCornerSub && box.spec.action == KeyAction.MODE_TOGGLE_ZH_EN && simplifiedMode
        val hasTopIcon = !hasCornerSub && (
            box.spec.action == KeyAction.QUICK_FLICK_123 ||
                (
                    box.spec.action == KeyAction.SPACE &&
                        rect.width() >= 70f * density
                    ) ||
                box.spec.longPressAction == KeyAction.OPEN_SETTINGS ||
                box.spec.longPressGridCols > 0 ||
                box.spec.longPressAction == KeyAction.START_VOICE ||
                box.spec.longPressAction == KeyAction.TOGGLE_HANDWRITING
            )
        val hasBottomRight = box.spec.bottomRightLabel.isNotEmpty()
        val hasBottomRightMic = !hasBottomRight && box.spec.flickDownAction == KeyAction.START_VOICE
        val desiredMainPx = when {
            box.spec.isNumericHighlight -> 23f * fontScale * density
            box.spec.action == KeyAction.BACKSPACE -> 21f * fontScale * density
            box.spec.action == KeyAction.GROUP_ZHUYIN -> 16.5f * fontScale * density
            box.spec.action == KeyAction.STROKE_INPUT && isShort -> 23f * fontScale * density
            isShort -> 19f * fontScale * density
            else -> 13.5f * fontScale * density
        }
        CornerLegendLayoutMath.solve(
            out = devCornerLayoutOut,
            keyWidth = rect.width(),
            keyHeight = rect.height(),
            density = density,
            fontScale = fontScale,
            subScale = subScale,
            desiredMainPx = desiredMainPx,
            isShort = isShort,
            isEnter = false,
            hasTopText = hasCornerSub,
            hasTopIcon = hasTopIcon,
            isSimplifiedBadge = isSimplifiedBadge,
            hasBottomText = hasBottomRight,
            hasBottomIcon = hasBottomRightMic,
        )
        outXY[0] = rect.centerX() + devCornerLayoutOut.mainCenterXOffsetPx
        outXY[1] = rect.centerY() + devCornerLayoutOut.mainCenterYOffsetPx
    }

    private fun emitDevLayoutSnapshotIfReady() {
        val cb = devTouchTelemetryListener ?: return
        if (!devTouchLabActive || width <= 0 || height <= 0 || keyBoxes.isEmpty()) return
        val seq = ++devLayoutSeq
        val hasNumRow = when (mode) {
            KeyboardMode.QWERTY_EN -> prefs.numberRowEnglish
            KeyboardMode.QWERTY_PASSWORD -> true
            KeyboardMode.DAQIAN_41, KeyboardMode.ZHUYIN_ETEN26, KeyboardMode.ZHUYIN_HSU26, KeyboardMode.PINYIN_26 ->
                prefs.numberRowZhuyin
            KeyboardMode.EXT_LANG -> extHasNumberRow
            else -> false
        }
        val keys = ArrayList<DevTouchLabContract.LayoutKeyGeom>(keyBoxes.size)
        for (b in keyBoxes) {
            computeVisualGlyphCenter(b, devVisCenterBuf)
            keys.add(
                DevTouchLabContract.LayoutKeyGeom(
                    index = b.boxIdx,
                    label = b.spec.label,
                    code = b.spec.code,
                    action = b.spec.action.name,
                    row = b.rowIdx,
                    col = b.colIdx,
                    left = b.rect.left,
                    top = b.rect.top,
                    right = b.rect.right,
                    bottom = b.rect.bottom,
                    visCx = devVisCenterBuf[0],
                    visCy = devVisCenterBuf[1],
                    isFunc = b.spec.isFunctional,
                ),
            )
        }
        cb.onDevLayoutSnapshot(
            DevTouchLabContract.LayoutSnapshot(
                layoutSeq = seq,
                mode = mode.name,
                kbW = width.toFloat(),
                kbH = height.toFloat(),
                rowH = cachedRowHeightPx,
                density = density,
                rowCount = rows.size,
                hasNumberRow = hasNumRow,
                keyGapDp = prefs.keyGapDp,
                rowGapDp = prefs.rowGapDp,
                heightPercent = prefs.activeHeightPercent(),
                keys = keys,
            ),
        )
    }

    private fun emitDevKeyTapIfActive(box: KeyBox, upX: Float, upY: Float, eventTimeMs: Long) {
        val cb = devTouchTelemetryListener ?: return
        if (!devTouchLabActive || width <= 0 || height <= 0) return
        if (devLayoutSeq <= 0) emitDevLayoutSnapshotIfReady()
        computeVisualGlyphCenter(box, devVisCenterBuf)
        val holdMs = (eventTimeMs - devInitialDownTimeMs).coerceAtLeast(0L)
        val dragDist = hypot(upX - devInitialDownX, upY - devInitialDownY)
        cb.onDevKeyTapEvent(
            DevTouchLabContract.TouchEventRecord(
                seq = ++devEventSeq,
                tsMs = System.currentTimeMillis(),
                layoutSeq = devLayoutSeq,
                mode = mode.name,
                actionName = box.spec.action.name,
                keyLabel = box.spec.label,
                keyCode = box.spec.code,
                keyIndex = box.boxIdx,
                keyRow = box.rowIdx,
                keyCol = box.colIdx,
                rawDownX = devInitialDownX,
                rawDownY = devInitialDownY,
                rawUpX = upX,
                rawUpY = upY,
                effX = devEffX,
                effY = devEffY,
                keyLeft = box.rect.left,
                keyTop = box.rect.top,
                keyRight = box.rect.right,
                keyBottom = box.rect.bottom,
                visCx = devVisCenterBuf[0],
                visCy = devVisCenterBuf[1],
                touchMajorPx = devTouchMajorPx,
                touchMinorPx = devTouchMinorPx,
                holdMs = holdMs,
                dragDistPx = dragDist,
                wasRetargeted = devWasRetargeted,
                wasGapFallback = devWasGapFallback,
                kbW = width.toFloat(),
                kbH = height.toFloat(),
                rowH = cachedRowHeightPx,
                density = density,
            ),
        )
    }

    private fun findKeyAt(x: Float, y: Float): KeyBox? {
        val idx = KeyHitResolver.findKeyIndex(
            entries = keyHitEntries,
            x = x,
            y = y,
            boundarySensing = prefs.keyGapBoundarySensing,
            rowHeightPx = cachedRowHeightPx,
            keyboardWidthPx = width.toFloat(),
            keyboardHeightPx = height.toFloat(),
            touchBias = touchBiasConfig,
            legalKeyBitmask = legalKeyIndexMask,
            legalGravityPx = 2.0f * density,
        )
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
        val subScale = prefs.subLabelScalePercent.coerceIn(70, 160) / 100f
        for (box in keyBoxes) {
            val isPressed = (box === pressedBox)
            val isEnter = (box.spec.action == KeyAction.ENTER)
            val isBackspace = (box.spec.action == KeyAction.BACKSPACE)
            val isCapsLock = (box.spec.action == KeyAction.SHIFT && shiftState == ShiftState.CAPS_LOCK)
            val isSingleShift = (box.spec.action == KeyAction.SHIFT && shiftState == ShiftState.SINGLE)
            val isNumpadDigit = box.spec.isNumericHighlight
            val isSymNav = (box.spec.action == KeyAction.MODE_SYMBOLS_MORE || box.spec.action == KeyAction.MODE_RETURN_ALPHA)
            val paint = when {
                isPressed && (flickDownActive || flickUpActive || flickLeftActive || flickRightActive || (quickFlickActive && (quickFlickDir != FlickDir.NONE || quickFlickPeeking))) -> flickPaint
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
                if (enterSubLabel.isNotEmpty()) {
                    subLabelPaint.color = colSubEnterFg
                    subLabelPaint.textSize = (9.2f * subScale).coerceIn(7.0f, 14.0f) * density
                    canvas.drawText(
                        enterSubLabel,
                        box.rect.right - 3.2f * density,
                        box.rect.top + subLabelPaint.textSize + 1.5f * density,
                        subLabelPaint,
                    )
                }
                continue
            }

            if (box.spec.action == KeyAction.SPACE) {
                val nowMs = SystemClock.uptimeMillis()
                if (spacePixelRenderer.isActive(nowMs)) {
                    spacePixelRenderer.drawIntoKeycap(
                        canvas = canvas,
                        keyRect = box.rect,
                        cornerRadius = cornerRadius,
                        nowUptimeMs = nowMs,
                    )
                    continue
                }
            }

            val isShort = box.spec.label.length <= 1
            val hasCornerSub = box.spec.subLabel.isNotEmpty()
            val isSimplifiedBadge = hasCornerSub && box.spec.action == KeyAction.MODE_TOGGLE_ZH_EN && simplifiedMode
            val cornerStamp = if (!hasCornerSub) {
                when {
                    box.spec.action == KeyAction.QUICK_FLICK_123 -> stampFlickCross
                    box.spec.action == KeyAction.SPACE &&
                        box.rect.width() >= 70f * density -> stampMove
                    box.spec.longPressAction == KeyAction.OPEN_SETTINGS -> stampSettings
                    box.spec.longPressGridCols > 0 -> stampPunctGrid
                    box.spec.longPressAction == KeyAction.START_VOICE -> stampMic
                    box.spec.longPressAction == KeyAction.TOGGLE_HANDWRITING -> stampPen
                    else -> null
                }
            } else {
                null
            }
            val hasBottomRight = box.spec.bottomRightLabel.isNotEmpty()
            val hasBottomRightMic = !hasBottomRight && box.spec.flickDownAction == KeyAction.START_VOICE
            labelPaint.color = when {
                isEnter || isCapsLock -> colEnterFg
                isSingleShift -> colSymNavFg
                isBackspace -> colBackspaceFg
                isSymNav -> colSymNavFg
                else -> colKeyFg
            }
            val desiredMainPx = when {
                isNumpadDigit -> 23f * fontScale * density
                isBackspace -> 21f * fontScale * density
                isEnter -> 16.5f * fontScale * density
                box.spec.action == KeyAction.GROUP_ZHUYIN -> 16.5f * fontScale * density
                box.spec.action == KeyAction.STROKE_INPUT && isShort -> 23f * fontScale * density
                isShort -> 19f * fontScale * density
                else -> 13.5f * fontScale * density
            }
            val contentRect = box.rect
            CornerLegendLayoutMath.solve(
                out = cornerLayoutOut,
                keyWidth = contentRect.width(),
                keyHeight = contentRect.height(),
                density = density,
                fontScale = fontScale,
                subScale = subScale,
                desiredMainPx = desiredMainPx,
                isShort = isShort,
                isEnter = isEnter,
                hasTopText = hasCornerSub,
                hasTopIcon = cornerStamp != null,
                isSimplifiedBadge = isSimplifiedBadge,
                hasBottomText = hasBottomRight,
                hasBottomIcon = hasBottomRightMic,
            )

            labelPaint.textSize = cornerLayoutOut.mainSizePx
            val measured = labelPaint.measureText(box.spec.label)
            if (measured > cornerLayoutOut.mainMaxWidthPx && measured > 0f) {
                labelPaint.textSize = labelPaint.textSize * (cornerLayoutOut.mainMaxWidthPx / measured)
            }

            val mainX = contentRect.centerX() + cornerLayoutOut.mainCenterXOffsetPx
            val textY = contentRect.centerY() + cornerLayoutOut.mainCenterYOffsetPx -
                (labelPaint.descent() + labelPaint.ascent()) * 0.5f
            canvas.drawText(box.spec.label, mainX, textY, labelPaint)

            val padTop = cornerLayoutOut.padTopPx
            val padBottom = cornerLayoutOut.padBottomPx
            val padRight = cornerLayoutOut.padRightPx

            if (hasCornerSub) {
                if (isSimplifiedBadge) {
                    val maxBadgeW = (contentRect.width() - padRight * 2f).coerceAtLeast(cornerLayoutOut.topBadgeW)
                    var badgeW = cornerLayoutOut.topBadgeW
                    val badgeH = cornerLayoutOut.topBadgeH
                    var badgeTextPx = (badgeH * 0.78f).coerceAtLeast(6.0f * density)
                    subBadgeTextPaint.textSize = badgeTextPx
                    val neededW = subBadgeTextPaint.measureText(box.spec.subLabel) + 4f * density
                    if (neededW > badgeW) {
                        badgeW = neededW.coerceAtMost(maxBadgeW)
                        val availW = (badgeW - 3f * density).coerceAtLeast(1f)
                        val tw = subBadgeTextPaint.measureText(box.spec.subLabel)
                        if (tw > availW) {
                            badgeTextPx = (badgeTextPx * (availW / tw)).coerceAtLeast(5.5f * density)
                            subBadgeTextPaint.textSize = badgeTextPx
                        }
                    }
                    val bRight = contentRect.right - padRight
                    val bTop = contentRect.top + padTop
                    subBadgeRect.set(bRight - badgeW, bTop, bRight, bTop + badgeH)
                    canvas.drawRoundRect(subBadgeRect, 3.5f * density, 3.5f * density, subBadgePaint)
                    val by = subBadgeRect.centerY() - (subBadgeTextPaint.descent() + subBadgeTextPaint.ascent()) * 0.5f
                    canvas.drawText(box.spec.subLabel, subBadgeRect.centerX(), by, subBadgeTextPaint)
                } else {
                    subLabelPaint.color = when {
                        isEnter || isCapsLock -> colSubEnterFg
                        box.spec.subLabelMuted -> colHintKeyFg
                        else -> colSubKeyFg
                    }
                    subLabelPaint.textSize = cornerLayoutOut.topTextSizePx
                    val maxSubW = (contentRect.width() - padRight * 2f).coerceAtLeast(1f)
                    val subW = subLabelPaint.measureText(box.spec.subLabel)
                    if (subW > maxSubW) {
                        subLabelPaint.textSize = (subLabelPaint.textSize * (maxSubW / subW)).coerceAtLeast(5.5f * density)
                    }
                    val topBaselineY = contentRect.top + padTop - subLabelPaint.ascent()
                    canvas.drawText(
                        box.spec.subLabel,
                        contentRect.right - padRight,
                        topBaselineY,
                        subLabelPaint,
                    )
                }
            } else if (cornerStamp != null) {
                iconStrokePaint.color = colSubKeyFg
                val iconSz = cornerLayoutOut.topIconSizePx
                cornerStamp.draw(
                    canvas,
                    contentRect.right - padRight - iconSz * 0.5f,
                    contentRect.top + padTop + iconSz * 0.5f,
                    iconSz,
                    iconStrokePaint,
                )
            }

            if (hasBottomRight) {
                bottomRightHintPaint.color = if (box.spec.bottomRightPrimary) colSubKeyFg else colHintKeyFg
                bottomRightHintPaint.textSize = cornerLayoutOut.bottomTextSizePx
                val bottomBaselineY = contentRect.bottom - padBottom - bottomRightHintPaint.descent()
                canvas.drawText(
                    box.spec.bottomRightLabel,
                    contentRect.right - padRight,
                    bottomBaselineY,
                    bottomRightHintPaint,
                )
            } else if (hasBottomRightMic) {
                iconStrokePaint.color = colSubKeyFg
                val iconSz = cornerLayoutOut.bottomIconSizePx
                stampMic.draw(
                    canvas,
                    contentRect.right - padRight - iconSz * 0.5f,
                    contentRect.bottom - padBottom - iconSz * 0.5f,
                    iconSz,
                    iconStrokePaint,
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
        if (active != null && isFourWayFlickKey(active.spec) && !glideActive && !longPressPopupActive &&
            !spaceSlideActive && !backspaceSwipeActive
        ) {
            drawFourWayFlickCross(canvas, active)
        } else if (active != null && !active.spec.isFunctional && !glideActive && !longPressPopupActive &&
            (active.spec.action == KeyAction.CHAR || active.spec.action == KeyAction.LITERAL_TEXT) &&
            !spaceSlideActive && !backspaceSwipeActive
        ) {
            if (flickDownActive && active.spec.flickDownAction == KeyAction.START_VOICE) {
                val pillW = 92f * density
                val pillH = 38f * density
                val pillR = 19f * density
                val margin = 6f * density
                val cx = if (width > pillW + margin * 2f) {
                    active.rect.centerX().coerceIn(pillW * 0.5f + margin, width - pillW * 0.5f - margin)
                } else {
                    width * 0.5f
                }
                val bottom = (active.rect.top - 10f * density).coerceAtLeast(pillH + margin)
                drawFlickChip(
                    canvas,
                    cx - pillW * 0.5f,
                    bottom - pillH,
                    cx + pillW * 0.5f,
                    bottom,
                    pillR,
                    stampMic,
                    flickVoicePillLabel,
                    selected = true,
                    isSinglePill = true,
                )
            } else {
                val isFlickPreview = flickUpActive || flickDownActive
                val lpDisplay = active.spec.longPressFallback.ifEmpty {
                    active.spec.flickLiteral.ifEmpty { active.spec.flickUpLiteral }
                }
                val displayText = when {
                    flickUpActive && active.spec.flickUpLiteral.isNotEmpty() -> active.spec.flickUpLiteral
                    flickDownActive && active.spec.flickLiteral.isNotEmpty() -> active.spec.flickLiteral
                    longPressFired && lpDisplay.isNotEmpty() -> lpDisplay
                    else -> active.spec.label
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
                    if (isFlickPreview) flickPaint else popupPaint,
                )
                popupTextPaint.color = if (isFlickPreview) palette.candPrimaryText else palette.accentText
                val py = popupRect.centerY() - (popupTextPaint.descent() + popupTextPaint.ascent()) * 0.5f
                canvas.drawText(displayText, popupRect.centerX(), py, popupTextPaint)
            }
        }

        if (active != null && longPressPopupActive && active.spec.longPressOptions.isNotEmpty()) {
            drawLongPressPopup(canvas, active)
        } else if (active != null && quickFlickActive && (quickFlickPeeking || quickFlickDir != FlickDir.NONE)) {
            drawQuickFlickHud(canvas, active)
        } else if (active != null && groupPickActive && active.spec.groupLabels.isNotEmpty()) {
            drawGroupZhuyinRibbon(canvas, active)
        } else if (langCapsuleActive && quickLangCapsuleEntries.isNotEmpty() && !langCapsuleRect.isEmpty) {
            drawLangCapsulePopup(canvas)
        }
    }

    private fun computeLangCapsuleGeometry(anchorBox: KeyBox) {
        val count = quickLangCapsuleEntries.size
        if (count == 0) {
            langCapsuleRect.setEmpty()
            return
        }
        val pad = 5f * density
        val cellH = 40f * density
        val margin = 4f * density
        val availW = (width - margin * 2f).coerceAtLeast(120f * density)
        val maxFitCellW = ((availW - pad * 2f) / count).coerceAtLeast(24f * density)
        val cellW = minOf(68f * density, maxFitCellW)
        val totalW = cellW * count + pad * 2f
        val left = anchorBox.rect.left.coerceIn(margin, (width - totalW - margin).coerceAtLeast(margin))
        val bottom = (anchorBox.rect.top - 8f * density).coerceAtLeast(cellH + pad * 2f + margin)
        langCapsulePad = pad
        langCapsuleCellW = cellW
        langCapsuleRect.set(left, bottom - cellH - pad * 2f, left + totalW, bottom)
    }

    private fun drawLangCapsulePopup(canvas: Canvas) {
        val count = quickLangCapsuleEntries.size
        if (count == 0 || langCapsuleRect.isEmpty) return
        val outerR = 22f * density
        val innerR = 18f * density
        flickShadowRect.set(
            langCapsuleRect.left,
            langCapsuleRect.top + 2.5f * density,
            langCapsuleRect.right,
            langCapsuleRect.bottom + 2.5f * density,
        )
        canvas.drawRoundRect(flickShadowRect, outerR, outerR, flickHudShadowPaint)
        canvas.drawRoundRect(langCapsuleRect, outerR, outerR, flickHudBgPaint)
        canvas.drawRoundRect(langCapsuleRect, outerR, outerR, flickHudBorderPaint)

        val prevTextSize = popupTextPaint.textSize
        popupTextPaint.textSize = 13.5f * density
        val innerTop = langCapsuleRect.top + langCapsulePad
        val innerBottom = langCapsuleRect.bottom - langCapsulePad
        val padX = 2f * density
        for (i in 0 until count) {
            val l = langCapsuleRect.left + langCapsulePad + i * langCapsuleCellW + padX
            val r = l + langCapsuleCellW - padX * 2f
            flickChipRect.set(l, innerTop, r, innerBottom)
            val selected = i == langCapsuleIndex
            if (selected) {
                canvas.drawRoundRect(flickChipRect, innerR, innerR, flickHudSelectedPaint)
            }
            popupTextPaint.color = if (selected) colFlickHudSelectedFg else colFlickHudFg
            val label = quickLangCapsuleEntries[i].second
            popupTextPaint.textSize = 13.5f * density
            val maxTextW = (r - l - 4f * density).coerceAtLeast(16f * density)
            val measured = popupTextPaint.measureText(label)
            if (measured > maxTextW && measured > 0f) {
                popupTextPaint.textSize = popupTextPaint.textSize * (maxTextW / measured)
            }
            val ty = flickChipRect.centerY() - (popupTextPaint.descent() + popupTextPaint.ascent()) * 0.5f
            canvas.drawText(label, flickChipRect.centerX(), ty, popupTextPaint)
        }
        popupTextPaint.textSize = prevTextSize
    }

    private fun drawFlickPetal(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        radius: Float,
        text: String,
        selected: Boolean,
    ) {
        flickChipRect.set(left, top, right, bottom)
        if (selected) {
            canvas.drawRoundRect(flickChipRect, radius, radius, flickHudSelectedPaint)
        } else {
            canvas.drawRoundRect(flickChipRect, radius, radius, flickHudBgPaint)
            canvas.drawRoundRect(flickChipRect, radius, radius, flickHudBorderPaint)
        }
        popupTextPaint.color = if (selected) colFlickHudSelectedFg else colFlickHudFg
        val ty = flickChipRect.centerY() - (popupTextPaint.descent() + popupTextPaint.ascent()) * 0.5f
        canvas.drawText(text, flickChipRect.centerX(), ty, popupTextPaint)
    }

    private fun drawFourWayFlickCross(canvas: Canvas, active: KeyBox) {
        val cellW = 40f * density
        val cellH = 36f * density
        val gap = 3f * density
        val rad = 9f * density
        val margin = 4f * density
        val halfW = cellW * 1.5f + gap
        val halfH = cellH * 1.5f + gap
        val cx = if (width > (halfW + margin) * 2f) {
            active.rect.centerX().coerceIn(margin + halfW, width - margin - halfW)
        } else {
            width * 0.5f
        }
        val cy = if (height > (halfH + margin) * 2f) {
            (active.rect.centerY() - 10f * density).coerceIn(margin + halfH, height - margin - halfH)
        } else {
            height * 0.5f
        }
        val prevTextSize = popupTextPaint.textSize
        popupTextPaint.textSize = 17f * density
        val noneActive = !flickLeftActive && !flickUpActive && !flickRightActive && !flickDownActive
        drawFlickPetal(canvas, cx - cellW * 0.5f, cy - cellH * 0.5f, cx + cellW * 0.5f, cy + cellH * 0.5f, rad, active.spec.label, noneActive)
        if (active.spec.flickLeftLiteral.isNotEmpty()) {
            drawFlickPetal(canvas, cx - cellW * 1.5f - gap, cy - cellH * 0.5f, cx - cellW * 0.5f - gap, cy + cellH * 0.5f, rad, active.spec.flickLeftLiteral, flickLeftActive)
        }
        if (active.spec.flickUpLiteral.isNotEmpty()) {
            drawFlickPetal(canvas, cx - cellW * 0.5f, cy - cellH * 1.5f - gap, cx + cellW * 0.5f, cy - cellH * 0.5f - gap, rad, active.spec.flickUpLiteral, flickUpActive)
        }
        if (active.spec.flickRightLiteral.isNotEmpty()) {
            drawFlickPetal(canvas, cx + cellW * 0.5f + gap, cy - cellH * 0.5f, cx + cellW * 1.5f + gap, cy + cellH * 0.5f, rad, active.spec.flickRightLiteral, flickRightActive)
        }
        if (active.spec.flickLiteral.isNotEmpty()) {
            drawFlickPetal(canvas, cx - cellW * 0.5f, cy + cellH * 0.5f + gap, cx + cellW * 0.5f, cy + cellH * 1.5f + gap, rad, active.spec.flickLiteral, flickDownActive)
        }
        popupTextPaint.textSize = prevTextSize
    }

    private fun computeLongPressPopupGeometry(activeBox: KeyBox) {
        val bounds = LongPressPopupMath.computeBounds(
            optionCount = activeBox.spec.longPressOptions.size,
            gridCols = activeBox.spec.longPressGridCols,
            anchorCenterX = activeBox.rect.centerX(),
            anchorTop = activeBox.rect.top,
            viewWidth = width.toFloat(),
            viewHeight = height.toFloat(),
            density = density,
        )
        if (bounds == null) {
            lpPopupRect.setEmpty()
        lpPopupReversed = false
        lpPopupZone = LongPressPopupMath.AnchorZone.LEFT
            return
        }
        lpPopupCols = bounds.cols
        lpPopupRows = bounds.rows
        lpCellW = bounds.cellW
        lpCellH = bounds.cellH
        lpPad = bounds.pad
        lpPopupReversed = bounds.reversed
        lpPopupZone = bounds.zone
        lpPopupRect.set(bounds.left, bounds.top, bounds.right, bounds.bottom)
    }

    private fun drawLongPressPopup(canvas: Canvas, activeBox: KeyBox) {
        val opts = activeBox.spec.longPressOptions
        val count = opts.size
        if (count == 0 || lpPopupRect.isEmpty) return
        val r = if (lpPopupRows > 1) 14f * density else 12f * density
        flickShadowRect.set(lpPopupRect.left, lpPopupRect.top + 2.5f * density, lpPopupRect.right, lpPopupRect.bottom + 2.5f * density)
        canvas.drawRoundRect(flickShadowRect, r, r, flickHudShadowPaint)
        canvas.drawRoundRect(lpPopupRect, r, r, flickHudBgPaint)
        canvas.drawRoundRect(lpPopupRect, r, r, flickHudBorderPaint)

        val cellPad = 2f * density
        for (i in 0 until count) {
            val row = i / lpPopupCols
            val col = i % lpPopupCols
            val optIdx = LongPressPopupMath.optionIndexForCell(row, col, count, lpPopupCols, lpPopupRows, lpPopupReversed, lpPopupZone)
            val cLeft = lpPopupRect.left + lpPad + col * lpCellW
            val cTop = lpPopupRect.top + lpPad + row * lpCellH
            val cRight = cLeft + lpCellW
            val cBottom = cTop + lpCellH
            val selected = (optIdx == longPressPopupIndex)
            if (selected) {
                popupRect.set(cLeft + cellPad, cTop + cellPad, cRight - cellPad, cBottom - cellPad)
                canvas.drawRoundRect(popupRect, 9f * density, 9f * density, flickHudSelectedPaint)
            }
            val token = opts[optIdx]
            popupTextPaint.color = if (selected) colFlickHudSelectedFg else colFlickHudFg
            val baseSp = when {
                token.length >= 3 -> 12.5f
                token.length == 2 -> 15.5f
                lpPopupRows > 1 -> 18.5f
                else -> 19.5f
            }
            popupTextPaint.textSize = baseSp * density
            val measured = popupTextPaint.measureText(token)
            val maxTextW = (lpCellW - 4f * density).coerceAtLeast(12f * density)
            if (measured > maxTextW && measured > 0f) {
                popupTextPaint.textSize = popupTextPaint.textSize * (maxTextW / measured)
            }
            val ty = (cTop + cBottom) * 0.5f - (popupTextPaint.descent() + popupTextPaint.ascent()) * 0.5f
            canvas.drawText(token, (cLeft + cRight) * 0.5f, ty, popupTextPaint)
        }
        popupTextPaint.textSize = 24f * density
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
        QuickFlickCatalog.ACTION_STYLE_PROFILE -> KeyAction.CYCLE_STYLE_PROFILE
        QuickFlickCatalog.ACTION_ONE_HANDED -> KeyAction.TOGGLE_ONE_HANDED
        QuickFlickCatalog.ACTION_FLOATING_MODE -> KeyAction.TOGGLE_FLOATING_MODE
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
        QuickFlickCatalog.ACTION_STYLE_PROFILE -> stampSliders
        QuickFlickCatalog.ACTION_ONE_HANDED -> stampOneHanded
        QuickFlickCatalog.ACTION_FLOATING_MODE -> stampFloating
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
                AppI18n.t("common.cancel", "取消"),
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
                // Ignore accidental second finger while in active swipe-delete, space-slide, trackpad, quick-flick, glide, or long-press popup mode
                if (action == MotionEvent.ACTION_POINTER_DOWN &&
                    (backspaceSwipeActive || trackpadModeActive || spaceSlideActive || quickFlickActive || groupPickActive || longPressPopupActive || langCapsuleActive || glideActive)
                ) {
                    return true
                }
                if (activePointerId != MotionEvent.INVALID_POINTER_ID && pressedBox != null &&
                    !spaceSlideActive && !trackpadModeActive && !backspaceSwipeActive &&
                    !quickFlickActive && !groupPickActive && !longPressPopupActive && !langCapsuleActive && !glideActive && !repeatFired && !longPressFired
                ) {
                    val prev = pressedBox!!
                    if (flickLeftActive && prev.spec.flickLeftLiteral.isNotEmpty()) {
                        listener?.onSecondarySymbol(prev.spec.flickLeftLiteral)
                    } else if (flickRightActive && prev.spec.flickRightLiteral.isNotEmpty()) {
                        listener?.onSecondarySymbol(prev.spec.flickRightLiteral)
                    } else if (flickUpActive && prev.spec.flickUpLiteral.isNotEmpty()) {
                        listener?.onSecondarySymbol(prev.spec.flickUpLiteral)
                    } else if (flickDownActive && prev.spec.flickDownAction != null) {
                        listener?.onLongPressAction(prev.spec.flickDownAction)
                    } else if (flickDownActive && prev.spec.flickLiteral.isNotEmpty()) {
                        listener?.onSecondarySymbol(prev.spec.flickLiteral)
                    } else {
                        if (prev.spec.action == KeyAction.SPACE && spacePixelRenderer.isPersistentActive()) {
                            closeSpacePixelGracefully()
                        }
                        val nx = if (width > 0) (downX / width).coerceIn(0f, 1f) else 0f
                        val ny = if (height > 0) (downY / height).coerceIn(0f, 1f) else 0f
                        if (devTouchLabActive) {
                            val prevPtrIdx = event.findPointerIndex(activePointerId)
                            val pUpX = if (prevPtrIdx >= 0) event.getX(prevPtrIdx) else downX
                            val pUpY = if (prevPtrIdx >= 0) event.getY(prevPtrIdx) else downY
                            emitDevKeyTapIfActive(prev, pUpX, pUpY, event.eventTime)
                        }
                        listener?.onKeyTap(prev.spec, nx, ny, event.eventTime)
                    }
                }
                cancelActiveGestures(notifyCancel = true)

                activePointerId = pid
                downX = event.getX(idx)
                downY = event.getY(idx)
                downEventTimeMs = event.eventTime
                pressedBox = findKeyAt(downX, downY)
                if (devTouchLabActive) {
                    devInitialDownX = downX
                    devInitialDownY = downY
                    devInitialDownTimeMs = event.eventTime
                    devTouchMajorPx = event.getTouchMajor(idx)
                    devTouchMinorPx = event.getTouchMinor(idx)
                    devEffX = KeyHitResolver.effectiveX(downX, downY, width.toFloat(), height.toFloat(), touchBiasConfig)
                    devEffY = KeyHitResolver.effectiveY(downX, downY, width.toFloat(), height.toFloat(), touchBiasConfig)
                    devWasRetargeted = false
                    devWasGapFallback = pressedBox != null && !pressedBox!!.rect.contains(devEffX, devEffY)
                }
                repeatFired = false
                longPressFired = false
                longPressPopupActive = false
                longPressPopupDragged = false
                flickDownActive = false
                flickUpActive = false
                flickLeftActive = false
                flickRightActive = false

                val box = pressedBox
                glideActive = false
                glideCount = 0
                glideEligibleDown = false
                if (box != null) {
                    feedbackHelper.triggerKeyFeedback(this, prefs, box.spec.action, suppressSound = suppressKeySound)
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
                        else -> if (!isFourWayFlickKey(box.spec) && (
                            box.spec.longPressOptions.isNotEmpty() ||
                            box.spec.longPressAction != null ||
                            box.spec.longPressFallback.isNotEmpty() ||
                            box.spec.flickLiteral.isNotEmpty() ||
                            box.spec.flickUpLiteral.isNotEmpty()
                        )) {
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

                // Active long-press multi-option capsule or Gboard-style punctuation grid drag-to-select
                if (longPressPopupActive && box.spec.longPressOptions.isNotEmpty() && !lpPopupRect.isEmpty) {
                    val (unlocked, nextIdx) = LongPressPopupMath.resolveSelection(
                        curX = curX,
                        curY = curY,
                        downX = downX,
                        downY = downY,
                        alreadyDragged = longPressPopupDragged,
                        currentIndex = longPressPopupIndex,
                        optionCount = box.spec.longPressOptions.size,
                        boundsLeft = lpPopupRect.left,
                        boundsTop = lpPopupRect.top,
                        cols = lpPopupCols,
                        rows = lpPopupRows,
                        cellW = lpCellW,
                        cellH = lpCellH,
                        pad = lpPad,
                        density = density,
                        reversed = lpPopupReversed,
                        zone = lpPopupZone,
                    )
                    longPressPopupDragged = unlocked
                    if (nextIdx != longPressPopupIndex) {
                        longPressPopupIndex = nextIdx
                        if (prefs.hapticEnabled) {
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        invalidate()
                    }
                    return true
                }

                // Finger-held 5-language quick capsule above bottom-left toggle key.
                if (langCapsuleActive && quickLangCapsuleEntries.isNotEmpty()) {
                    val bandBottom = maxOf(langCapsuleRect.bottom + 4f * density, box.rect.top + 4f * density)
                    val inBandY = curY in (langCapsuleRect.top - 28f * density)..bandBottom
                    val inBandX = curX in (langCapsuleRect.left - 12f * density)..(langCapsuleRect.right + 12f * density)
                    val nextIdx = if (inBandY && inBandX && langCapsuleCellW > 0f) {
                        ((curX - (langCapsuleRect.left + langCapsulePad)) / langCapsuleCellW)
                            .toInt()
                            .coerceIn(0, quickLangCapsuleEntries.lastIndex)
                    } else {
                        -1
                    }
                    if (nextIdx != langCapsuleIndex) {
                        langCapsuleIndex = nextIdx
                        if (nextIdx >= 0 && prefs.hapticEnabled) {
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        invalidate()
                    }
                    return true
                }

                // 4-way cardinal flick (e.g. Japanese 12-key 50-on). Always active regardless of
                // flickDownSymbols and locked to ACTION_DOWN key so neighbor retargeting cannot steal taps.
                if (isFourWayFlickKey(box.spec)) {
                    val dx = curX - downX
                    val dy = curY - downY
                    val absDx = abs(dx)
                    val absDy = abs(dy)
                    val threshold = 18f * density
                    val releaseThreshold = threshold * 0.65f
                    var nextL = false
                    var nextU = false
                    var nextR = false
                    var nextD = false
                    if (absDx >= threshold || absDy >= threshold) {
                        if (absDx >= absDy) {
                            if (dx < 0f && box.spec.flickLeftLiteral.isNotEmpty()) nextL = true
                            else if (dx > 0f && box.spec.flickRightLiteral.isNotEmpty()) nextR = true
                        } else {
                            if (dy < 0f && box.spec.flickUpLiteral.isNotEmpty()) nextU = true
                            else if (dy > 0f && box.spec.flickLiteral.isNotEmpty()) nextD = true
                        }
                    } else if (absDx >= releaseThreshold || absDy >= releaseThreshold) {
                        nextL = flickLeftActive
                        nextU = flickUpActive
                        nextR = flickRightActive
                        nextD = flickDownActive
                    }
                    val changed = nextL != flickLeftActive || nextU != flickUpActive ||
                        nextR != flickRightActive || nextD != flickDownActive
                    if (changed) {
                        val entering = (nextL && !flickLeftActive) || (nextU && !flickUpActive) ||
                            (nextR && !flickRightActive) || (nextD && !flickDownActive)
                        flickLeftActive = nextL
                        flickUpActive = nextU
                        flickRightActive = nextR
                        flickDownActive = nextD
                        if (entering && prefs.hapticEnabled) {
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        invalidate()
                    }
                    return true
                }

                val canFlickUp = prefs.flickDownSymbols &&
                    (box.spec.action == KeyAction.CHAR || box.spec.action == KeyAction.LITERAL_TEXT) &&
                    box.spec.flickUpLiteral.isNotEmpty()
                val isFastLiteralFlickDown =
                    box.spec.alwaysAllowFastFlickDown && box.spec.flickLiteral.isNotEmpty()
                val canFlickDownAction = box.spec.flickDownAction != null
                val canFlickDownLiteral = (prefs.flickDownSymbols || isFastLiteralFlickDown) &&
                    (box.spec.action == KeyAction.CHAR || box.spec.action == KeyAction.LITERAL_TEXT) &&
                    box.spec.flickLiteral.isNotEmpty()

                // Escape vertical flick lock into Glide Typing when user clearly continues gliding
                // across the keyboard horizontally (e.g. vertical-start English words: "just", "in", "my", "on", "this").
                if (glideEligibleDown && !longPressFired && (flickUpActive || flickDownActive)) {
                    val dxAbs = abs(curX - downX)
                    val keyW = box.rect.width().coerceAtLeast(24f * density)
                    val hoveredNow = findKeyAt(curX, curY)
                    val escapedHorizontally = dxAbs >= keyW * 0.85f ||
                        (hoveredNow != null && hoveredNow !== box && dxAbs >= keyW * 0.55f && hypot(curX - downX, curY - downY) >= keyW * 1.15f)
                    if (escapedHorizontally) {
                        flickUpActive = false
                        flickDownActive = false
                        handler.removeCallbacks(longPressRunnable)
                        glideActive = true
                        if (glideCount <= 0) {
                            glidePtsX[0] = downX
                            glidePtsY[0] = downY
                            glideCount = 1
                        }
                        if (glideCount < maxGlidePoints) {
                            glidePtsX[glideCount] = curX
                            glidePtsY[glideCount] = curY
                            glideCount++
                        }
                        postInvalidateOnAnimation()
                        return true
                    }
                }

                // Offline QWERTY / Zhuyin Glide typing detection (3 sensitivity levels; ignores pure vertical flicks)
                if (glideEligibleDown && !longPressFired && !flickDownActive && !flickUpActive) {
                    val moveDist = hypot(curX - downX, curY - downY)
                    val startThresholdPx = when (prefs.glideSensitivity) {
                        0 -> 30f * density
                        2 -> 15f * density
                        else -> 22f * density
                    }
                    val pureDownFlick = (canFlickDownAction || canFlickDownLiteral) &&
                        (curY - downY) > abs(curX - downX) * 1.45f && (curY - downY) > 0f && !glideActive
                    val pureUpFlick = canFlickUp &&
                        (downY - curY) > abs(curX - downX) * 1.45f && (downY - curY) > 0f && !glideActive
                    if (!glideActive && !pureDownFlick && !pureUpFlick && moveDist >= startThresholdPx) {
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
                            postInvalidateOnAnimation()
                        }
                        return true
                    }
                }

                // Upward flick (opt-in dual-direction Zhuyin EN/Symbol or English Uppercase/Symbol)
                if (!longPressFired && !glideActive && !flickDownActive && canFlickUp) {
                    val upDy = downY - curY
                    val dx = abs(curX - downX)
                    if (!flickUpActive && upDy >= flickUpPx && upDy > dx * 1.2f) {
                        handler.removeCallbacks(longPressRunnable)
                        flickUpActive = true
                        invalidate()
                        return true
                    } else if (flickUpActive && upDy < flickUpPx * 0.6f) {
                        flickUpActive = false
                        invalidate()
                        return true
                    }
                }

                // Downward flick: [，]/[,] action (e.g. START_VOICE or fast [。] at 18dp) OR secondary symbol/letter at 24dp
                if (!longPressFired && !glideActive && !flickUpActive && (canFlickDownAction || canFlickDownLiteral)) {
                    val dy = curY - downY
                    val dx = abs(curX - downX)
                    val isFastBottomFlick = canFlickDownAction || isFastLiteralFlickDown
                    val threshold = if (isFastBottomFlick) flickDownActionPx else flickDownPx
                    val slopeRatio = if (isFastBottomFlick) 1.15f else 1.2f
                    if (!flickDownActive && dy >= threshold && dy > dx * slopeRatio) {
                        handler.removeCallbacks(longPressRunnable)
                        flickDownActive = true
                        if (isFastBottomFlick && prefs.hapticEnabled) {
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        invalidate()
                        return true
                    } else if (flickDownActive && dy < threshold * 0.6f) {
                        flickDownActive = false
                        invalidate()
                        return true
                    }
                }

                // Sticky tap-lock: fast normal taps (< 140 ms) and tiny fingertip lift-off rolls
                // (< 12 dp) ALWAYS stay locked on the ACTION_DOWN key; only deliberate hold-and-slide
                // into a neighbor key's inner core retargets pressedBox.
                val dySigned = curY - downY
                val dxAbs = abs(curX - downX)
                val verticalUpIntent = canFlickUp && (-dySigned) > dxAbs * 1.15f && (-dySigned) >= 4f * density
                val verticalDownIntent = (canFlickDownAction || canFlickDownLiteral) &&
                    dySigned > dxAbs * 1.15f && dySigned >= 4f * density
                val effCurX = KeyHitResolver.effectiveX(curX, curY, width.toFloat(), height.toFloat(), touchBiasConfig)
                val effCurY = KeyHitResolver.effectiveY(curX, curY, width.toFloat(), height.toFloat(), touchBiasConfig)
                if (!flickDownActive && !flickUpActive && !verticalUpIntent && !verticalDownIntent &&
                    !longPressFired && !box.spec.isFunctional && !box.rect.contains(effCurX, effCurY)
                ) {
                    val holdMs = (event.eventTime - downEventTimeMs).coerceAtLeast(0L)
                    val dragDist = hypot(curX - downX, curY - downY)
                    if (holdMs >= KeyHitResolver.RETARGET_MIN_HOLD_MS &&
                        dragDist >= KeyHitResolver.RETARGET_MIN_DRAG_DP * density
                    ) {
                        val hovered = findKeyAt(curX, curY)
                        if (hovered != null && hovered !== pressedBox && !hovered.spec.isFunctional &&
                            KeyHitResolver.shouldRetargetPressedKey(
                                holdMs = holdMs,
                                dragDistPx = dragDist,
                                density = density,
                                effCurX = effCurX,
                                effCurY = effCurY,
                                pressedLeft = box.rect.left,
                                pressedTop = box.rect.top,
                                pressedRight = box.rect.right,
                                pressedBottom = box.rect.bottom,
                                hoveredLeft = hovered.rect.left,
                                hoveredTop = hovered.rect.top,
                                hoveredRight = hovered.rect.right,
                                hoveredBottom = hovered.rect.bottom,
                            )
                        ) {
                            handler.removeCallbacks(longPressRunnable)
                            pressedBox = hovered
                            if (devTouchLabActive) {
                                devWasRetargeted = true
                                devEffX = effCurX
                                devEffY = effCurY
                                devWasGapFallback = !hovered.rect.contains(effCurX, effCurY)
                            }
                            downX = curX
                            downY = curY
                            downEventTimeMs = event.eventTime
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
                } else if (langCapsuleActive) {
                    val chosenId = quickLangCapsuleEntries.getOrNull(langCapsuleIndex)?.first
                    cancelActiveGestures(notifyCancel = false)
                    if (chosenId != null) {
                        listener?.onQuickLangCapsulePick(chosenId)
                    } else {
                        listener?.onLangPickerLongPressOpen()
                    }
                    invalidate()
                    return true
                } else if (longPressPopupActive && box != null && box.spec.longPressOptions.isNotEmpty()) {
                    val chosen = box.spec.longPressOptions[longPressPopupIndex.coerceIn(0, box.spec.longPressOptions.lastIndex)]
                    listener?.onSecondarySymbol(chosen)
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
                } else if (flickLeftActive && box != null && box.spec.flickLeftLiteral.isNotEmpty()) {
                    listener?.onSecondarySymbol(box.spec.flickLeftLiteral)
                } else if (flickRightActive && box != null && box.spec.flickRightLiteral.isNotEmpty()) {
                    listener?.onSecondarySymbol(box.spec.flickRightLiteral)
                } else if (flickUpActive && box != null && box.spec.flickUpLiteral.isNotEmpty()) {
                    listener?.onSecondarySymbol(box.spec.flickUpLiteral)
                } else if (flickDownActive && box != null && box.spec.flickDownAction != null) {
                    listener?.onLongPressAction(box.spec.flickDownAction)
                } else if (flickDownActive && box != null && box.spec.flickLiteral.isNotEmpty()) {
                    listener?.onSecondarySymbol(box.spec.flickLiteral)
                } else if (!spaceSlideActive && !repeatFired && !longPressFired && box != null) {
                    if (box.spec.action == KeyAction.SPACE && spacePixelRenderer.isPersistentActive()) {
                        closeSpacePixelGracefully()
                    }
                    val upX = event.getX(idx)
                    val upY = event.getY(idx)
                    val nx = if (width > 0) (upX / width).coerceIn(0f, 1f) else 0f
                    val ny = if (height > 0) (upY / height).coerceIn(0f, 1f) else 0f
                    if (devTouchLabActive) {
                        emitDevKeyTapIfActive(box, upX, upY, event.eventTime)
                    }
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
            dismissSpacePixel()
            clearAccessibilityVirtualState()
        }
    }

    override fun onDetachedFromWindow() {
        cancelActiveGestures(notifyCancel = true)
        dismissSpacePixel()
        clearAccessibilityVirtualState()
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
        flickUpActive = false
        flickLeftActive = false
        flickRightActive = false
        longPressFired = false
        longPressPopupActive = false
        longPressPopupIndex = 0
        longPressPopupDragged = false
        lpPopupRect.setEmpty()
        langCapsuleActive = false
        langCapsuleIndex = -1
        langCapsuleRect.setEmpty()
        lpPopupReversed = false
        lpPopupZone = LongPressPopupMath.AnchorZone.LEFT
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

    fun triggerKeyTapFeedback(suppressSound: Boolean = false) {
        feedbackHelper.triggerKeyFeedback(
            this,
            prefs,
            KeyAction.CHAR,
            suppressSound = suppressSound || suppressKeySound,
        )
    }

    fun triggerLongPressFeedback() {
        if (prefs.hapticEnabled) {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
    }

    fun triggerInvalidSyllableAlert(suppressSound: Boolean = false) {
        feedbackHelper.triggerInvalidSyllableAlert(
            this,
            prefs,
            suppressSound = suppressSound || suppressKeySound,
        )
    }

    fun releaseResources() {
        cancelActiveGestures(notifyCancel = false)
        feedbackHelper.shutdown()
    }

    // -------------------------------------------------------------------------
    // TalkBack / Switch Access virtual key tree (pure Android SDK, 0 deps, lazy)
    // Only invoked when an AccessibilityService (e.g. TalkBack) is actively running.
    // -------------------------------------------------------------------------
    private var hoveredVirtualKeyId: Int = View.NO_ID
    private var focusedVirtualKeyId: Int = View.NO_ID
    private var focusedVirtualKeyStableId: String? = null
    private val stableIdToIndex = HashMap<String, Int>()
    private var a11yProvider: AccessibilityNodeProvider? = null

    private fun keyContentDescription(spec: KeySpec): String = when (spec.action) {
        KeyAction.BACKSPACE -> AppI18n.t("hw.pad.backspace_cd", "退格")
        KeyAction.SPACE -> if (isPasswordLayout) {
            AppI18n.t("kb.key.space_armor", "裝甲 Space")
        } else {
            AppI18n.t("kb.key.space", "空白")
        }
        KeyAction.ENTER -> enterLabel.ifBlank { spec.label.ifBlank { "Enter" } }
        KeyAction.MODE_IME_SWITCH -> AppI18n.t("kb.key.globe_cd", "切換輸入法")
        KeyAction.SHIFT -> when (shiftState) {
            ShiftState.CAPS_LOCK -> AppI18n.t("kb.key.caps_lock_cd", "大寫鎖定")
            ShiftState.SINGLE, ShiftState.OFF -> AppI18n.t("kb.key.shift_cd", "Shift 大小寫切換")
        }
        KeyAction.MODE_TOGGLE_ZH_EN -> {
            val activeId = when {
                mode == KeyboardMode.EXT_LANG && extLayoutKey != null -> extLayoutKey!!.langId
                mode == KeyboardMode.QWERTY_EN -> ExtLanguageCatalog.BUILTIN_EN
                simplifiedMode -> ExtLanguageCatalog.BUILTIN_ZH_CN
                else -> ExtLanguageCatalog.BUILTIN_ZH_TW
            }
            ExtLanguageCatalog.localizedQuickCapsuleLabel(activeId) ?: spec.label.ifBlank { spec.action.name }
        }
        else -> spec.label.ifBlank { spec.subLabel.ifBlank { spec.action.name } }
    }

    private fun clearAccessibilityVirtualState() {
        val prevFocused = focusedVirtualKeyId
        focusedVirtualKeyId = View.NO_ID
        focusedVirtualKeyStableId = null
        hoveredVirtualKeyId = View.NO_ID
        if (prevFocused != View.NO_ID) {
            sendVirtualKeyEvent(prevFocused, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
        }
    }

    private fun notifyAccessibilityTreeChanged() {
        val prevFocused = focusedVirtualKeyId
        val mapped = VirtualKeyFocusMapper.remapFocusIndex(focusedVirtualKeyStableId, stableIdToIndex)
        hoveredVirtualKeyId = View.NO_ID
        if (mapped >= 0) {
            focusedVirtualKeyId = mapped
        } else {
            focusedVirtualKeyId = View.NO_ID
            focusedVirtualKeyStableId = null
            if (prevFocused != View.NO_ID) {
                sendVirtualKeyEvent(prevFocused, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
            }
        }
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager ?: return
        if (!am.isEnabled) return
        val parentView = parent ?: return
        @Suppress("DEPRECATION")
        val ev = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        ev.packageName = context.packageName
        ev.className = "android.inputmethodservice.KeyboardView"
        ev.contentChangeTypes = AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE
        ev.setSource(this)
        parentView.requestSendAccessibilityEvent(this, ev)
    }

    override fun getAccessibilityNodeProvider(): AccessibilityNodeProvider {
        return a11yProvider ?: object : AccessibilityNodeProvider() {
            override fun createAccessibilityNodeInfo(virtualViewId: Int): AccessibilityNodeInfo? {
                if (virtualViewId == HOST_VIEW_ID) {
                    @Suppress("DEPRECATION")
                    val info = AccessibilityNodeInfo.obtain(this@KeyboardCanvasView)
                    onInitializeAccessibilityNodeInfo(info)
                    info.className = "android.inputmethodservice.KeyboardView"
                    for (i in keyBoxes.indices) {
                        info.addChild(this@KeyboardCanvasView, i)
                    }
                    return info
                }
                val box = keyBoxes.getOrNull(virtualViewId) ?: return null
                @Suppress("DEPRECATION")
                val info = AccessibilityNodeInfo.obtain(this@KeyboardCanvasView, virtualViewId)
                info.packageName = context.packageName
                info.className = "android.widget.Button"
                info.setParent(this@KeyboardCanvasView)
                val desc = keyContentDescription(box.spec)
                info.text = desc
                info.contentDescription = desc
                info.isEnabled = true
                info.isClickable = true
                info.isLongClickable = box.spec.longPressAction != null ||
                    box.spec.longPressOptions.isNotEmpty() ||
                    box.spec.longPressFallback.isNotEmpty() ||
                    box.spec.flickLiteral.isNotEmpty()
                info.isFocusable = true
                info.isVisibleToUser = isShown
                val localRect = Rect(
                    box.rect.left.toInt(),
                    box.rect.top.toInt(),
                    box.rect.right.toInt(),
                    box.rect.bottom.toInt(),
                )
                @Suppress("DEPRECATION")
                info.setBoundsInParent(localRect)
                val loc = IntArray(2)
                getLocationOnScreen(loc)
                val screenRect = Rect(localRect).apply { offset(loc[0], loc[1]) }
                info.setBoundsInScreen(screenRect)
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
                if (info.isLongClickable) {
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK)
                }
                if (focusedVirtualKeyId == virtualViewId) {
                    info.isAccessibilityFocused = true
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLEAR_ACCESSIBILITY_FOCUS)
                } else {
                    info.isAccessibilityFocused = false
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_ACCESSIBILITY_FOCUS)
                }
                return info
            }

            override fun performAction(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean {
                if (virtualViewId == HOST_VIEW_ID) {
                    return performAccessibilityAction(action, arguments)
                }
                val box = keyBoxes.getOrNull(virtualViewId) ?: return false
                return when (action) {
                    AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> {
                        val prevFocused = focusedVirtualKeyId
                        if (prevFocused != View.NO_ID && prevFocused != virtualViewId) {
                            sendVirtualKeyEvent(prevFocused, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
                        }
                        focusedVirtualKeyId = virtualViewId
                        focusedVirtualKeyStableId = box.stableId
                        sendVirtualKeyEvent(virtualViewId, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
                        true
                    }
                    AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS -> {
                        if (focusedVirtualKeyId == virtualViewId) {
                            focusedVirtualKeyId = View.NO_ID
                            focusedVirtualKeyStableId = null
                        }
                        sendVirtualKeyEvent(virtualViewId, AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED)
                        true
                    }
                    AccessibilityNodeInfo.ACTION_CLICK -> {
                        val cx = box.rect.centerX()
                        val cy = box.rect.centerY()
                        val nx = if (width > 0) (cx / width).coerceIn(0f, 1f) else 0.5f
                        val ny = if (height > 0) (cy / height).coerceIn(0f, 1f) else 0.5f
                        feedbackHelper.triggerKeyFeedback(
                            this@KeyboardCanvasView,
                            prefs,
                            box.spec.action,
                            suppressSound = suppressKeySound,
                        )
                        listener?.onKeyTap(box.spec, nx, ny, SystemClock.uptimeMillis())
                        sendVirtualKeyEvent(virtualViewId, AccessibilityEvent.TYPE_VIEW_CLICKED)
                        true
                    }
                    AccessibilityNodeInfo.ACTION_LONG_CLICK -> {
                        val lpAction = box.spec.longPressAction
                        val lpOpts = box.spec.longPressOptions
                        val lpFallback = box.spec.longPressFallback.ifEmpty { box.spec.flickLiteral }
                        when {
                            lpAction != null -> listener?.onLongPressAction(lpAction)
                            lpOpts.isNotEmpty() -> {
                                val defIdx = box.spec.longPressDefaultIndex.coerceIn(0, lpOpts.lastIndex)
                                listener?.onSecondarySymbol(lpOpts[defIdx])
                            }
                            lpFallback.isNotEmpty() -> listener?.onSecondarySymbol(lpFallback)
                            else -> return false
                        }
                        sendVirtualKeyEvent(virtualViewId, AccessibilityEvent.TYPE_VIEW_LONG_CLICKED)
                        true
                    }
                    else -> false
                }
            }
        }.also { a11yProvider = it }
    }

    private fun sendVirtualKeyEvent(virtualViewId: Int, eventType: Int) {
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager ?: return
        if (!am.isEnabled) return
        val parentView = parent ?: return
        @Suppress("DEPRECATION")
        val ev = AccessibilityEvent.obtain(eventType)
        ev.packageName = context.packageName
        ev.className = "android.widget.Button"
        ev.setSource(this, virtualViewId)
        val hideKeyText = eventType == AccessibilityEvent.TYPE_VIEW_CLICKED &&
            (isPasswordLayout || incognitoActive)
        if (hideKeyText) {
            val masked = AppI18n.t("kb.a11y.key_tapped", "已輸入")
            ev.text.add(masked)
            ev.contentDescription = masked
        } else {
            keyBoxes.getOrNull(virtualViewId)?.let {
                val desc = keyContentDescription(it.spec)
                ev.text.add(desc)
                ev.contentDescription = desc
            }
        }
        parentView.requestSendAccessibilityEvent(this, ev)
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean {
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        if (am != null && am.isTouchExplorationEnabled) {
            when (event.actionMasked) {
                MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                    val found = findKeyAt(event.x, event.y)
                    val idx = if (found != null) keyBoxes.indexOf(found) else -1
                    val nextId = if (idx >= 0) idx else View.NO_ID
                    if (nextId != hoveredVirtualKeyId) {
                        val prevId = hoveredVirtualKeyId
                        hoveredVirtualKeyId = nextId
                        if (prevId != View.NO_ID) {
                            sendVirtualKeyEvent(prevId, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
                        }
                        if (nextId != View.NO_ID) {
                            sendVirtualKeyEvent(nextId, AccessibilityEvent.TYPE_VIEW_HOVER_ENTER)
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_HOVER_EXIT -> {
                    val prevId = hoveredVirtualKeyId
                    hoveredVirtualKeyId = View.NO_ID
                    if (prevId != View.NO_ID) {
                        sendVirtualKeyEvent(prevId, AccessibilityEvent.TYPE_VIEW_HOVER_EXIT)
                    }
                    return true
                }
            }
        }
        return super.dispatchHoverEvent(event)
    }
}

internal object VirtualKeyFocusMapper {
    fun stableId(rowIdx: Int, colIdx: Int, actionName: String): String =
        "$rowIdx:$colIdx:$actionName"

    fun remapFocusIndex(focusedStableId: String?, stableIdToIndex: Map<String, Int>): Int =
        if (focusedStableId == null) View.NO_ID else (stableIdToIndex[focusedStableId] ?: View.NO_ID)
}

package com.keyboardwander.settings

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.keyboardwander.ipc.KeyboardWanderPrefs
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.ThemeCatalog

/**
 * SwiftKey-style interactive visual keyboard block editor embedded right inside SettingsActivity.
 *  - Drag TOP accent bar (≡) vertically to resize keyboard height (80%..130%)
 *  - Drag CENTER circular handle (↕) or keyboard body vertically to move the ENTIRE keyboard block up/down (0..80dp)
 *  - Drag BOTTOM edge handle (═) to adjust bottom gap (0..80dp)
 * Calls parent.requestDisallowInterceptTouchEvent(true) during drag so ScrollView never steals touches.
 */
class VisualKeyboardResizeCard(context: Context) : LinearLayout(context) {

    interface Listener {
        fun onLiveChanged(heightPercent: Int, bottomOffsetDp: Int)
        fun onCommitChanged(heightPercent: Int, bottomOffsetDp: Int)
        fun onResetDefaults()
    }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private var palette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, false)
    private var prefs: KeyboardWanderPrefs = KeyboardWanderPrefs()

    private val readoutTv: TextView
    private val resetBtn: TextView
    private val stageView: InteractiveStageCanvas

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    init {
        orientation = VERTICAL
        setPadding(dp(12f), dp(12f), dp(12f), dp(12f))
        background = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }

        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8f))
        }
        readoutTv = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
        }
        resetBtn = TextView(context).apply {
            text = "重設"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12f), dp(5f), dp(12f), dp(5f))
            background = GradientDrawable().apply { cornerRadius = dp(999f).toFloat() }
            setOnClickListener {
                listener?.onResetDefaults()
            }
        }
        headerRow.addView(readoutTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(resetBtn, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        stageView = InteractiveStageCanvas(context).apply {
            onDragDelta = { hPct, bOff, finished ->
                prefs = prefs.copy(heightPercent = hPct, bottomOffsetDp = bOff)
                refreshReadout()
                if (finished) {
                    listener?.onCommitChanged(hPct, bOff)
                } else {
                    listener?.onLiveChanged(hPct, bOff)
                }
            }
        }

        val hintTv = TextView(context).apply {
            text = "拖拉上方色條調整鍵盤高度 · 拖拉中央圓鈕可將整塊鍵盤上下移動"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            gravity = Gravity.CENTER
            setPadding(0, dp(8f), 0, 0)
        }

        addView(headerRow)
        addView(stageView, LayoutParams(LayoutParams.MATCH_PARENT, dp(236f)))
        addView(hintTv)

        tag = hintTv
        updateState(prefs, palette)
    }

    fun updateState(newPrefs: KeyboardWanderPrefs, newPalette: ImeThemePalette) {
        prefs = newPrefs
        palette = newPalette
        (background as? GradientDrawable)?.apply {
            setColor(newPalette.appSurface)
            setStroke(dp(1f), newPalette.appBorder)
        }
        readoutTv.setTextColor(newPalette.appTextPrimary)
        (resetBtn.background as? GradientDrawable)?.setColor(newPalette.candPrimaryBg)
        resetBtn.setTextColor(newPalette.candPrimaryText)
        (tag as? TextView)?.setTextColor(newPalette.appTextSecondary)
        stageView.update(newPrefs, newPalette)
        refreshReadout()
    }

    private fun refreshReadout() {
        readoutTv.text = "高度 ${prefs.heightPercent}%  ·  底部間距 ${prefs.bottomOffsetDp} dp  ·  圓角 ${prefs.keyCornerRadiusDp} dp"
    }

    private class InteractiveStageCanvas(context: Context) : View(context) {
        var onDragDelta: ((heightPct: Int, bottomOffDp: Int, finished: Boolean) -> Unit)? = null

        private val density = resources.displayMetrics.density
        private var palette: ImeThemePalette = ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, false)
        private var heightPct: Int = 100
        private var bottomOffDp: Int = 46
        private var cornerDp: Int = 5

        private enum class DragMode { NONE, TOP_HEIGHT, MOVE_BLOCK }
        private var dragMode = DragMode.NONE
        private var downY = 0f
        private var startHeightPct = 100
        private var startBottomDp = 46

        private val stageBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val kbBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val fnPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.2f * density
        }
        private val gapPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val gapDashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.2f * density
            pathEffect = DashPathEffect(floatArrayOf(6f * density, 4f * density), 0f)
        }
        private val topHandlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val moveCirclePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 11f * density
            typeface = Typeface.DEFAULT_BOLD
        }
        private val kbRect = RectF()
        private val tmpRect = RectF()
        private val topHandleRect = RectF()
        private val moveCircleRect = RectF()

        fun update(p: KeyboardWanderPrefs, pal: ImeThemePalette) {
            heightPct = p.heightPercent.coerceIn(80, 130)
            bottomOffDp = p.bottomOffsetDp.coerceIn(0, 80)
            cornerDp = p.keyCornerRadiusDp.coerceIn(0, 14)
            palette = pal
            stageBgPaint.color = pal.appBg
            kbBgPaint.color = pal.imeBg
            keyPaint.color = pal.keyBg
            fnPaint.color = pal.fnKeyBg
            borderPaint.color = pal.accentBg
            gapPaint.color = pal.warnBg
            gapDashPaint.color = pal.warnText
            topHandlePaint.color = Color.parseColor("#DC2626")
            moveCirclePaint.color = pal.accentBg
            invalidate()
        }

        private fun computeKbRect() {
            val w = width.toFloat()
            val h = height.toFloat()
            val padX = 10f * density
            val bottomGapPx = (bottomOffDp / 80f) * (54f * density)
            val kbH = (86f + (heightPct - 80f) * 1.15f) * density
            val kbBottom = (h - 6f * density - bottomGapPx).coerceIn(kbH + 22f * density, h - 4f * density)
            val kbTop = (kbBottom - kbH).coerceAtLeast(18f * density)
            kbRect.set(padX, kbTop, w - padX, kbBottom)

            val hw = 58f * density
            val hh = 22f * density
            topHandleRect.set(kbRect.centerX() - hw * 0.5f, kbRect.top - hh * 0.5f, kbRect.centerX() + hw * 0.5f, kbRect.top + hh * 0.5f)

            val r = 21f * density
            moveCircleRect.set(kbRect.centerX() - r, kbRect.centerY() - r, kbRect.centerX() + r, kbRect.centerY() + r)
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            tmpRect.set(0f, 0f, w, h)
            canvas.drawRoundRect(tmpRect, 10f * density, 10f * density, stageBgPaint)

            computeKbRect()

            // Bottom spacing visual zone
            if (kbRect.bottom < h - 8f * density) {
                tmpRect.set(kbRect.left, kbRect.bottom + 2f * density, kbRect.right, h - 4f * density)
                canvas.drawRoundRect(tmpRect, 6f * density, 6f * density, gapPaint)
                canvas.drawRoundRect(tmpRect, 6f * density, 6f * density, gapDashPaint)
                textPaint.color = palette.warnText
                textPaint.textSize = 10f * density
                val gy = tmpRect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f
                canvas.drawText("底部抬高 ${bottomOffDp} dp", tmpRect.centerX(), gy, textPaint)
            }

            // Mini keyboard block + live corner-radius keys
            canvas.drawRoundRect(kbRect, 6f * density, 6f * density, kbBgPaint)
            val rows = 5
            val cols = 10
            val innerPad = 4f * density
            val kGap = 2.5f * density
            val rowH = (kbRect.height() - innerPad * 2f - kGap * (rows - 1)) / rows
            val keyW = (kbRect.width() - innerPad * 2f - kGap * (cols - 1)) / cols
            val rPx = (cornerDp * 0.65f * density).coerceAtMost(rowH * 0.45f)
            for (r in 0 until rows) {
                val top = kbRect.top + innerPad + r * (rowH + kGap)
                for (c in 0 until cols) {
                    val left = kbRect.left + innerPad + c * (keyW + kGap)
                    tmpRect.set(left, top, left + keyW, top + rowH)
                    val isFn = (r == rows - 1 && (c <= 1 || c >= 8))
                    canvas.drawRoundRect(tmpRect, rPx, rPx, if (isFn) fnPaint else keyPaint)
                }
            }
            canvas.drawRoundRect(kbRect, 6f * density, 6f * density, borderPaint)

            // Top red/accent Height Handle (≡)
            canvas.drawRoundRect(topHandleRect, 6f * density, 6f * density, topHandlePaint)
            textPaint.color = Color.WHITE
            textPaint.textSize = 11f * density
            val ty = topHandleRect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f
            canvas.drawText("≡ 調高", topHandleRect.centerX(), ty, textPaint)

            // Center circular Move-Whole-Block Handle (↕)
            canvas.drawOval(moveCircleRect, moveCirclePaint)
            textPaint.color = palette.accentText
            textPaint.textSize = 15f * density
            val cy = moveCircleRect.centerY() - (textPaint.descent() + textPaint.ascent()) * 0.5f
            canvas.drawText("↕", moveCircleRect.centerX(), cy, textPaint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    computeKbRect()
                    val x = event.x
                    val y = event.y
                    val expandTop = 18f * density
                    dragMode = when {
                        y in (topHandleRect.top - expandTop)..(topHandleRect.bottom + expandTop) &&
                            x in (kbRect.left)..(kbRect.right) -> DragMode.TOP_HEIGHT
                        y >= kbRect.top -> DragMode.MOVE_BLOCK
                        else -> DragMode.NONE
                    }
                    if (dragMode != DragMode.NONE) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                        downY = event.rawY
                        startHeightPct = heightPct
                        startBottomDp = bottomOffDp
                        return true
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (dragMode == DragMode.NONE) return false
                    val deltaDp = (downY - event.rawY) / density
                    if (dragMode == DragMode.TOP_HEIGHT) {
                        val nextH = (startHeightPct + (deltaDp / 1.4f).toInt()).coerceIn(80, 130)
                        if (nextH != heightPct) {
                            heightPct = nextH
                            invalidate()
                            onDragDelta?.invoke(heightPct, bottomOffDp, false)
                        }
                    } else if (dragMode == DragMode.MOVE_BLOCK) {
                        val nextOff = (startBottomDp + (deltaDp * 1.1f).toInt()).coerceIn(0, 80)
                        if (nextOff != bottomOffDp) {
                            bottomOffDp = nextOff
                            invalidate()
                            onDragDelta?.invoke(heightPct, bottomOffDp, false)
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragMode != DragMode.NONE) {
                        parent?.requestDisallowInterceptTouchEvent(false)
                        dragMode = DragMode.NONE
                        onDragDelta?.invoke(heightPct, bottomOffDp, true)
                        return true
                    }
                }
            }
            return super.onTouchEvent(event)
        }
    }
}

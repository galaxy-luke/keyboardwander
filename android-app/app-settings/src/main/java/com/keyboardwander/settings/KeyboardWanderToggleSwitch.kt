package com.keyboardwander.settings

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.animation.DecelerateInterpolator
import com.keyboardwander.ipc.AppI18n
import com.keyboardwander.ipc.ImeThemePalette
import com.keyboardwander.ipc.ThemeCatalog

/**
 * Custom 100%-opaque pill toggle switch replacing stock Android Switch's low-opacity washed-out track.
 *
 * Semantic & theme-harmonized color design:
 *  - ON  (Enabled) : Rich emerald green tuned to theme polarity & warmth (luminous #22C55E family on Dark,
 *                    refined #16A34A family on Light) + crisp pure-white sliding knob with subtle shadow.
 *  - OFF (Disabled): Distinct neutral slate grey (#4B5262 with subtle outline on Dark; #B6C0CE on Light)
 *                    + high-contrast left-aligned knob so OFF switches are ALWAYS unmistakable.
 *  - Zero per-frame allocations inside onDraw().
 */
class KeyboardWanderToggleSwitch(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private val trackW = (50f * density).toInt()
    private val trackH = (28f * density).toInt()

    private var checked: Boolean = false
    private var animProgress: Float = 0f // 0f = OFF, 1f = ON
    private var animator: ValueAnimator? = null
    private var listener: ((KeyboardWanderToggleSwitch, Boolean) -> Unit)? = null

    private var onTrackColor: Int = 0xFF22C55E.toInt()
    private var offTrackColor: Int = 0xFF4B5262.toInt()
    private var offBorderColor: Int = 0xFF646D80.toInt()
    private var onBorderColor: Int = Color.TRANSPARENT
    private var onThumbColor: Int = Color.WHITE
    private var offThumbColor: Int = 0xFFE2E8F0.toInt()
    private var shadowColor: Int = 0x40000000

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.1f * density
    }
    private val thumbShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 1.9f * density
        color = Color.WHITE
    }
    private val trackRect = RectF()

    var isChecked: Boolean
        get() = checked
        set(value) {
            setChecked(value, animate = false, notify = false)
        }

    init {
        isClickable = true
        isFocusable = true
        contentDescription = AppI18n.t("common.state_off", "已關閉")
        accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(
                host: View,
                info: android.view.accessibility.AccessibilityNodeInfo,
            ) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = "android.widget.Switch"
                info.isCheckable = true
                info.isChecked = checked
            }
        }
        applyTheme(ThemeCatalog.resolve(ThemeCatalog.SYSTEM_AUTO_ID, true))
        setOnClickListener {
            toggle()
        }
    }

    fun setOnCheckedChangeListener(l: (KeyboardWanderToggleSwitch, Boolean) -> Unit) {
        listener = l
    }

    fun toggle() {
        setChecked(!checked, animate = true, notify = true)
    }

    fun setChecked(value: Boolean, animate: Boolean = true, notify: Boolean = false) {
        if (checked == value && (!animate || animProgress == if (value) 1f else 0f)) return
        checked = value
        contentDescription = if (value) {
            AppI18n.t("common.state_on", "已開啟")
        } else {
            AppI18n.t("common.state_off", "已關閉")
        }
        val target = if (value) 1f else 0f
        animator?.cancel()
        if (animate && isAttachedToWindow) {
            animator = ValueAnimator.ofFloat(animProgress, target).apply {
                duration = 150L
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    animProgress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            animProgress = target
            invalidate()
        }
        if (notify) {
            listener?.invoke(this, checked)
        }
    }

    fun applyTheme(p: ImeThemePalette) {
        // Compute theme warmth (red - blue balance) to subtly harmonize emerald green & slate grey
        val r = Color.red(p.appSurface)
        val b = Color.blue(p.appSurface)
        val isWarmTheme = (r - b) >= 8

        if (p.isDark) {
            // Dark themes: luminous emerald ON, clearly lifted slate grey OFF
            onTrackColor = if (isWarmTheme) 0xFF2DC66D.toInt() else 0xFF22C55E.toInt()
            offTrackColor = if (isWarmTheme) 0xFF4F4B47.toInt() else 0xFF474F5E.toInt()
            offBorderColor = if (isWarmTheme) 0xFF6E6862.toInt() else 0xFF636D80.toInt()
            onBorderColor = Color.TRANSPARENT
            onThumbColor = Color.WHITE
            offThumbColor = if (isWarmTheme) 0xFFE7E5E4.toInt() else 0xFFDCE2EC.toInt()
            shadowColor = 0x4D000000
        } else {
            // Light themes: refined deep emerald ON, unmistakable cool/warm grey OFF
            onTrackColor = if (isWarmTheme) 0xFF189E52.toInt() else 0xFF16A34A.toInt()
            offTrackColor = if (isWarmTheme) 0xFFB8B2A8.toInt() else 0xFFB4BECA.toInt()
            offBorderColor = if (isWarmTheme) 0xFF9C958A.toInt() else 0xFF94A3B8.toInt()
            onBorderColor = Color.TRANSPARENT
            onThumbColor = Color.WHITE
            offThumbColor = Color.WHITE
            shadowColor = 0x2E000000
        }
        invalidate()
    }

    /**
     * High-contrast style for switches placed on saturated colored banner cards
     * (e.g., One-Handed teal banner & Floating violet banner):
     *  - OFF: solid neutral grey track (#6B7280) with crisp light-grey rim
     *  - ON : vivid emerald green track (#22C55E) with soft white rim so it pops clearly on teal/violet
     */
    fun applyBannerStyle() {
        onTrackColor = 0xFF22C55E.toInt()
        offTrackColor = 0xFF6B7280.toInt()
        offBorderColor = 0xFFD1D5DB.toInt()
        onBorderColor = 0xB8FFFFFF.toInt()
        onThumbColor = Color.WHITE
        offThumbColor = Color.WHITE
        shadowColor = 0x4D000000
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            resolveSize(trackW + paddingLeft + paddingRight, widthMeasureSpec),
            resolveSize(trackH + paddingTop + paddingBottom, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val left = paddingLeft.toFloat()
        val top = paddingTop.toFloat()
        val right = (width - paddingRight).toFloat()
        val bottom = (height - paddingBottom).toFloat()
        val h = bottom - top
        val w = right - left
        if (w <= 0f || h <= 0f) return

        val radius = h * 0.5f
        val halfStroke = borderPaint.strokeWidth * 0.5f
        trackRect.set(left + halfStroke, top + halfStroke, right - halfStroke, bottom - halfStroke)

        trackPaint.color = lerpColor(offTrackColor, onTrackColor, animProgress)
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint)

        // Crisp subtle outline when OFF (fades out cleanly or transitions to ON rim)
        val targetOnBorder = if (onBorderColor == Color.TRANSPARENT) {
            offBorderColor and 0x00FFFFFF
        } else {
            onBorderColor
        }
        val blendedBorder = lerpColor(offBorderColor, targetOnBorder, animProgress)
        if (Color.alpha(blendedBorder) > 4) {
            borderPaint.color = blendedBorder
            canvas.drawRoundRect(trackRect, radius, radius, borderPaint)
        }

        // Subtle crisp white checkmark on the left half of the green ON track for instant recognition
        if (animProgress > 0.35f) {
            val checkAlpha = (((animProgress - 0.35f) / 0.65f) * 230f).toInt().coerceIn(0, 230)
            checkPaint.alpha = checkAlpha
            val cx = left + h * 0.46f
            val cy = top + h * 0.52f
            val s = h * 0.14f
            canvas.drawLine(cx - s * 1.1f, cy, cx - s * 0.15f, cy + s * 0.95f, checkPaint)
            canvas.drawLine(cx - s * 0.15f, cy + s * 0.95f, cx + s * 1.35f, cy - s * 0.85f, checkPaint)
        }

        // Sliding circular thumb with soft drop shadow
        val thumbPad = 3.0f * density
        val thumbR = (h * 0.5f - thumbPad).coerceAtLeast(4f)
        val minCx = left + thumbPad + thumbR
        val maxCx = right - thumbPad - thumbR
        val thumbCx = minCx + (maxCx - minCx) * animProgress
        val thumbCy = top + h * 0.5f

        thumbShadowPaint.color = shadowColor
        canvas.drawCircle(thumbCx, thumbCy + 1.0f * density, thumbR + 0.4f * density, thumbShadowPaint)

        thumbPaint.color = lerpColor(offThumbColor, onThumbColor, animProgress)
        canvas.drawCircle(thumbCx, thumbCy, thumbR, thumbPaint)
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    private fun lerpColor(c0: Int, c1: Int, t: Float): Int {
        val inv = 1f - t
        val a = (Color.alpha(c0) * inv + Color.alpha(c1) * t).toInt().coerceIn(0, 255)
        val r = (Color.red(c0) * inv + Color.red(c1) * t).toInt().coerceIn(0, 255)
        val g = (Color.green(c0) * inv + Color.green(c1) * t).toInt().coerceIn(0, 255)
        val b = (Color.blue(c0) * inv + Color.blue(c1) * t).toInt().coerceIn(0, 255)
        return Color.argb(a, r, g, b)
    }
}

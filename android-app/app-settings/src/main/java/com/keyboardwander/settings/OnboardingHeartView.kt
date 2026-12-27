package com.keyboardwander.settings

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure native Android Canvas heart celebration animation for the final onboarding card.
 * Zero bitmaps, zero external animation libraries, zero allocations during [onDraw],
 * and automatic static fallback when system animations are disabled.
 */
internal class OnboardingHeartView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private val heartPath = Path()
    private val miniHeartPath = Path()

    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val heartFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val heartStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(95, 255, 255, 255)
    }
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    // 8 deterministic radiating particles (angleDeg, distanceFactor, radiusDp, isMiniHeart, phaseOffset)
    private val particleAngles = floatArrayOf(-150f, -118f, -82f, -48f, -20f, 22f, 152f, 185f)
    private val particleRadii = floatArrayOf(3.8f, 4.8f, 3.4f, 5.2f, 3.6f, 4.0f, 3.5f, 4.4f)
    private val particleDist = floatArrayOf(1.05f, 1.22f, 1.12f, 1.28f, 1.00f, 0.96f, 0.98f, 1.08f)
    private val particleMiniHeart = booleanArrayOf(false, true, false, true, false, true, false, true)
    private val particlePhase = floatArrayOf(0.00f, 0.14f, 0.28f, 0.42f, 0.56f, 0.68f, 0.80f, 0.90f)

    private var primaryRose: Int = Color.parseColor("#F43F5E")
    private var deepRose: Int = Color.parseColor("#E11D48")
    private var softAccent: Int = Color.parseColor("#FDA4AF")
    private var sparkleColor: Int = Color.parseColor("#F59E0B")

    private var popScale: Float = 1f
    private var pulsePhase: Float = 0f
    private var animationRequested: Boolean = false

    private var popAnimator: ValueAnimator? = null
    private var loopAnimator: ValueAnimator? = null

    fun setThemeAccent(accentColor: Int, isDark: Boolean) {
        primaryRose = if (isDark) Color.parseColor("#FB7185") else Color.parseColor("#F43F5E")
        deepRose = if (isDark) Color.parseColor("#F43F5E") else Color.parseColor("#BE123C")
        softAccent = accentColor
        sparkleColor = if (isDark) Color.parseColor("#FCD34D") else Color.parseColor("#F59E0B")
        invalidate()
    }

    fun startAnimation() {
        animationRequested = true
        if (windowVisibility != View.VISIBLE) {
            cancelAnimatorsOnly()
            return
        }
        startAnimatorsInternal()
    }

    private fun startAnimatorsInternal() {
        cancelAnimatorsOnly()
        val animEnabled = runCatching { ValueAnimator.areAnimatorsEnabled() }.getOrDefault(true)
        if (!animEnabled) {
            popScale = 1f
            pulsePhase = 0.35f
            invalidate()
            return
        }

        popScale = 0.15f
        popAnimator = ValueAnimator.ofFloat(0.15f, 1.0f).apply {
            duration = 520L
            interpolator = OvershootInterpolator(2.1f)
            addUpdateListener {
                popScale = it.animatedValue as Float
                invalidate()
            }
            start()
        }

        loopAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1600L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                pulsePhase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun cancelAnimatorsOnly() {
        popAnimator?.cancel()
        popAnimator = null
        loopAnimator?.cancel()
        loopAnimator = null
    }

    fun stopAnimation() {
        animationRequested = false
        cancelAnimatorsOnly()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == View.VISIBLE) {
            if (animationRequested && loopAnimator == null) {
                startAnimatorsInternal()
            }
        } else {
            cancelAnimatorsOnly()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desired = (132f * density).toInt()
        val w = resolveSize(desired, widthMeasureSpec)
        val h = resolveSize(desired, heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width * 0.5f
        val cy = height * 0.54f
        val baseSize = minOf(width, height) * 0.27f
        if (baseSize <= 1f) return

        // Gentle double-beat heartbeat curve during loop
        val beatAngle = pulsePhase * (2.0 * PI)
        val beat = 1.0f + 0.065f * sin(beatAngle).toFloat().coerceAtLeast(0f)
        val effectiveScale = (popScale * beat).coerceAtLeast(0.05f)

        // 1. Soft expanding ambient halo behind the heart
        val haloProgress = pulsePhase
        val haloRadius = baseSize * (1.25f + 0.55f * haloProgress) * popScale.coerceAtMost(1.1f)
        val haloAlpha = ((1f - haloProgress) * 52f).toInt().coerceIn(0, 56)
        haloPaint.color = Color.argb(haloAlpha, Color.red(primaryRose), Color.green(primaryRose), Color.blue(primaryRose))
        canvas.drawCircle(cx, cy - baseSize * 0.08f, haloRadius, haloPaint)

        // 2. Radiating sparkle dots & floating mini hearts
        val orbitBase = baseSize * 1.38f
        for (i in particleAngles.indices) {
            val localT = (pulsePhase + particlePhase[i]) % 1.0f
            val rad = Math.toRadians(particleAngles[i].toDouble())
            val dist = orbitBase * (0.62f + 0.62f * localT) * particleDist[i]
            val px = cx + (cos(rad) * dist).toFloat()
            val py = cy + (sin(rad) * dist).toFloat() - localT * 12f * density
            val alpha = (sin(localT * PI).toFloat() * 215f).toInt().coerceIn(0, 220)
            val colorChoice = when (i % 3) {
                0 -> primaryRose
                1 -> sparkleColor
                else -> softAccent
            }
            particlePaint.color = Color.argb(
                alpha,
                Color.red(colorChoice),
                Color.green(colorChoice),
                Color.blue(colorChoice),
            )
            val r = particleRadii[i] * density * (0.65f + 0.45f * sin(localT * PI).toFloat())
            if (particleMiniHeart[i]) {
                buildHeartPath(miniHeartPath, px, py, r * 1.45f)
                canvas.drawPath(miniHeartPath, particlePaint)
            } else {
                canvas.drawCircle(px, py, r, particlePaint)
            }
        }

        // 3. Main vector heart
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(effectiveScale, effectiveScale)
        buildHeartPath(heartPath, 0f, 0f, baseSize)
        heartFillPaint.color = primaryRose
        canvas.drawPath(heartPath, heartFillPaint)
        heartStrokePaint.color = deepRose
        canvas.drawPath(heartPath, heartStrokePaint)

        // Subtle top-left glossy highlight
        canvas.drawCircle(-baseSize * 0.44f, -baseSize * 0.46f, baseSize * 0.16f, highlightPaint)
        canvas.restore()
    }

    private fun buildHeartPath(path: Path, cx: Float, cy: Float, s: Float) {
        path.reset()
        // Smooth symmetric cubic-Bezier heart centered visually at (cx, cy)
        path.moveTo(cx, cy + s * 0.88f)
        path.cubicTo(
            cx - s * 1.38f, cy + s * 0.12f,
            cx - s * 1.36f, cy - s * 0.96f,
            cx - s * 0.56f, cy - s * 0.96f,
        )
        path.cubicTo(
            cx - s * 0.16f, cy - s * 0.96f,
            cx, cy - s * 0.62f,
            cx, cy - s * 0.44f,
        )
        path.cubicTo(
            cx, cy - s * 0.62f,
            cx + s * 0.16f, cy - s * 0.96f,
            cx + s * 0.56f, cy - s * 0.96f,
        )
        path.cubicTo(
            cx + s * 1.36f, cy - s * 0.96f,
            cx + s * 1.38f, cy + s * 0.12f,
            cx, cy + s * 0.88f,
        )
        path.close()
    }

    override fun onDetachedFromWindow() {
        stopAnimation()
        super.onDetachedFromWindow()
    }
}

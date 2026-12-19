package dev.likha.ide

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Decorative update hero: a breathing glow, expanding rings, a rotating orbit node, drifting
 * sparks and the Likha bracket/cursor mark. Drawn with plain Canvas primitives so it stays small
 * and works with every Material You palette.
 */
class UpdateHeroView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private var primary = 0xFF5CE1B9.toInt()
    private var accent = 0xFFFFC857.toInt()
    private var onSurface = 0xFFF2FBF7.toInt()
    private var phase = 0f

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val orbitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arcRect = RectF()
    private val bracketPath = Path()
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 4_200L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    fun setPalette(primaryColor: Int, accentColor: Int, textColor: Int) {
        primary = primaryColor
        accent = accentColor
        onSurface = textColor
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!isInEditMode && !animator.isStarted) animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f + dp(2f)
        val radius = min(width, height) * 0.255f
        if (radius <= 0f) return

        drawGlow(canvas, cx, cy, radius)
        drawRings(canvas, cx, cy, radius)
        drawOrbit(canvas, cx, cy, radius)
        drawSparks(canvas, cx, cy, radius)
        drawMark(canvas, cx, cy, radius)
    }

    private fun drawGlow(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val pulse = 0.72f + 0.28f * (0.5f + 0.5f * sin(phase * 2.0 * PI).toFloat())
        glowPaint.shader = RadialGradient(
            cx,
            cy,
            radius * 2.15f,
            intArrayOf(
                withAlpha(primary, (58 * pulse).toInt()),
                withAlpha(primary, 0),
            ),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, radius * 2.15f, glowPaint)
    }

    private fun drawRings(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        ringPaint.strokeWidth = dp(1.2f)
        for (index in 0 until 3) {
            val progress = (phase + index / 3f) % 1f
            val ringRadius = radius * (1.06f + progress * 1.0f)
            ringPaint.color = withAlpha(primary, ((1f - progress) * 74).toInt())
            canvas.drawCircle(cx, cy, ringRadius, ringPaint)
        }
    }

    private fun drawOrbit(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val orbitRadius = radius * 1.52f
        arcRect.set(cx - orbitRadius, cy - orbitRadius, cx + orbitRadius, cy + orbitRadius)
        canvas.save()
        canvas.rotate(phase * 360f, cx, cy)
        orbitPaint.strokeWidth = dp(1.5f)
        orbitPaint.color = withAlpha(primary, 148)
        canvas.drawArc(arcRect, -38f, 226f, false, orbitPaint)
        val nodeAngle = Math.toRadians((-38f + 226f).toDouble())
        val nodeX = cx + orbitRadius * cos(nodeAngle).toFloat()
        val nodeY = cy + orbitRadius * sin(nodeAngle).toFloat()
        sparkPaint.color = withAlpha(accent, 255)
        canvas.drawCircle(nodeX, nodeY, dp(4.6f), sparkPaint)
        sparkPaint.color = withAlpha(onSurface, 210)
        canvas.drawCircle(nodeX, nodeY, dp(1.6f), sparkPaint)
        canvas.restore()
    }

    private fun drawSparks(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        for (index in 0 until 28) {
            val seed = index * 0.6180339f
            val life = (phase * 0.85f + seed) % 1f
            val angle = (index * 137.50776f) * PI / 180.0
            val distance = radius * (0.7f + life * 1.42f)
            val x = cx + cos(angle).toFloat() * distance
            val y = cy + sin(angle).toFloat() * distance
            val alpha = ((1f - life) * 150).toInt().coerceIn(0, 255)
            sparkPaint.color = withAlpha(if (index % 3 == 0) accent else primary, alpha)
            val size = dp(0.9f + (index % 3) * 0.55f)
            canvas.drawCircle(x, y, size, sparkPaint)
        }
    }

    private fun drawMark(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val unit = radius * 0.52f
        markPaint.strokeWidth = dp(4.4f)
        markPaint.color = withAlpha(primary, 255)
        bracketPath.reset()
        bracketPath.moveTo(cx - unit * 0.46f, cy - unit * 0.66f)
        bracketPath.lineTo(cx - unit * 1.02f, cy)
        bracketPath.lineTo(cx - unit * 0.46f, cy + unit * 0.66f)
        bracketPath.moveTo(cx + unit * 0.46f, cy - unit * 0.66f)
        bracketPath.lineTo(cx + unit * 1.02f, cy)
        bracketPath.lineTo(cx + unit * 0.46f, cy + unit * 0.66f)
        canvas.drawPath(bracketPath, markPaint)

        val blink = 0.45f + 0.55f * (0.5f + 0.5f * sin(phase * 2.0 * PI * 2.0).toFloat())
        cursorPaint.color = withAlpha(accent, (255 * blink).toInt().coerceIn(90, 255))
        val halfWidth = unit * 0.24f
        val halfHeight = unit * 0.52f
        canvas.drawRoundRect(
            cx - halfWidth,
            cy - halfHeight,
            cx + halfWidth,
            cy + halfHeight,
            dp(2.4f),
            dp(2.4f),
            cursorPaint,
        )

        markPaint.color = withAlpha(accent, 210)
        markPaint.strokeWidth = dp(2.6f)
        canvas.drawLine(cx - unit * 0.52f, cy + unit * 0.88f, cx + unit * 0.52f, cy + unit * 0.88f, markPaint)
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}

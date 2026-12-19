package dev.likha.core.lua

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * A small expressive canvas used by the Canvas project template and Lua `setCanvas{...}`.
 * Everything is drawn in-process, with no WebView or external renderer.
 */
class LikhaCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var title: String = "Likha Canvas"
    var subtitle: String = "Drawn on device with Lua"
    var accentColor: Int = Color.parseColor("#5CE1B9")
    var secondaryColor: Int = Color.parseColor("#FFC857")
    var animate: Boolean = true

    private val density = resources.displayMetrics.density
    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
    }
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
    }
    private val bracketPath = Path()
    private val startedAt = SystemClock.uptimeMillis()

    private fun dp(value: Float): Float = value * density

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        backgroundPaint.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(Color.parseColor("#0B1417"), Color.parseColor("#123035"), Color.parseColor("#071013")),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, w, h, backgroundPaint)

        val cx = w / 2f
        val cy = h / 2f - dp(12f)
        val unit = min(w, h)
        val progress = ((SystemClock.uptimeMillis() - startedAt) % 8000L) / 8000f
        val angle = progress * Math.PI.toFloat() * 2f

        // Soft glow disc behind the mark.
        fillPaint.style = Paint.Style.FILL
        fillPaint.color = withAlpha(accentColor, 22)
        canvas.drawCircle(cx, cy, unit * 0.36f, fillPaint)

        // Orbit rings and satellites.
        for (i in 0..3) {
            linePaint.color = withAlpha(accentColor, 70 - i * 14)
            linePaint.strokeWidth = dp(1.1f)
            canvas.drawCircle(cx, cy, unit * (0.20f + i * 0.075f), linePaint)
        }
        for (i in 0..2) {
            val a = angle + i * (Math.PI.toFloat() * 2f / 3f)
            val radius = unit * (0.275f + 0.06f * i)
            val x = cx + cos(a) * radius
            val y = cy + sin(a) * radius
            fillPaint.color = if (i == 0) secondaryColor else accentColor
            canvas.drawCircle(x, y, dp(if (i == 0) 5.5f else 3.4f), fillPaint)
            fillPaint.color = withAlpha(if (i == 0) secondaryColor else accentColor, 50)
            canvas.drawCircle(x, y, dp(if (i == 0) 13f else 9f), fillPaint)
        }

        // Brackets cradling a terminal cursor — the Likha mark redrawn in Canvas.
        val s = unit * 0.075f
        linePaint.color = accentColor
        linePaint.strokeWidth = dp(5f)
        bracketPath.reset()
        bracketPath.moveTo(cx - s * 0.95f, cy - s * 1.35f)
        bracketPath.lineTo(cx - s * 2.15f, cy)
        bracketPath.lineTo(cx - s * 0.95f, cy + s * 1.35f)
        bracketPath.moveTo(cx + s * 0.95f, cy - s * 1.35f)
        bracketPath.lineTo(cx + s * 2.15f, cy)
        bracketPath.lineTo(cx + s * 0.95f, cy + s * 1.35f)
        canvas.drawPath(bracketPath, linePaint)

        fillPaint.color = secondaryColor
        canvas.drawRoundRect(cx - s * 0.42f, cy - s * 1.1f, cx + s * 0.42f, cy + s * 1.1f, dp(3f), dp(3f), fillPaint)
        linePaint.color = secondaryColor
        linePaint.strokeWidth = dp(3.4f)
        canvas.drawLine(cx - s * 0.7f, cy + s * 2.05f, cx + s * 0.7f, cy + s * 2.05f, linePaint)

        // Captions.
        textPaint.color = Color.parseColor("#F2FBF7")
        textPaint.textSize = dp(22f)
        textPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(title, cx, h - dp(58f), textPaint)

        subTextPaint.color = withAlpha(Color.parseColor("#D7E6E0"), 190)
        subTextPaint.textSize = dp(13f)
        subTextPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(subtitle, cx, h - dp(34f), subTextPaint)

        if (animate) postInvalidateOnAnimation()
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
}

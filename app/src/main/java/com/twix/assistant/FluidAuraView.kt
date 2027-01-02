package com.twix.assistant

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.*

class FluidAuraView(context: Context) : View(context) {

    private var phase = 0f
    private var animator: ValueAnimator? = null
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val asciiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.CENTER
        textSize = 18f
    }

    private data class GlowStar(val nx: Float, val ny: Float, val nr: Float, val col: Int, val pts: Int)
    private val bgStars = listOf(
        GlowStar(0.12f, 0.14f, 0.22f, Color.parseColor("#1809BBC8"), 8),
        GlowStar(0.88f, 0.20f, 0.26f, Color.parseColor("#1C405FFA"), 4),
        GlowStar(0.20f, 0.78f, 0.25f, Color.parseColor("#1A3B3664"), 8),
        GlowStar(0.84f, 0.82f, 0.24f, Color.parseColor("#1609BBC8"), 4)
    )
    private val glyphs = arrayOf("+", "π", "√", "0", "@", "8", "~")

    init { setLayerType(LAYER_TYPE_HARDWARE, null) }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animator = ValueAnimator.ofFloat(0f, (2 * Math.PI).toFloat()).apply {
            duration = 14000
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { phase = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        canvas.drawColor(Color.parseColor("#040906"))

        val step = 28f
        val cols = (w / step).toInt() + 1
        val rows = (h / step).toInt() + 1
        val minD = min(w, h)

        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val x = c * step + step * 0.5f
                val y = r * step + step * 0.5f
                for (s in bgStars) {
                    val dist = hypot(x - s.nx * w, y - s.ny * h)
                    val maxR = s.nr * minD * (0.94f + 0.06f * sin(phase + r * 0.1f))
                    if (dist < maxR) {
                        val ang = atan2(y - s.ny * h, x - s.nx * w) + phase * 0.1f
                        val ray = abs(cos(ang * (s.pts / 2f))).pow(1.6f)
                        if (dist < maxR * (0.35f + 0.65f * ray)) {
                            dotPaint.color = s.col
                            canvas.drawCircle(x, y, 4.2f, dotPaint)
                        }
                    }
                }
                if ((r * 11 + c * 17) % 37 == 0) {
                    val a = (24 + 22 * sin(phase * 1.5f + r + c)).toInt().coerceIn(8, 55)
                    asciiPaint.color = Color.argb(a, 217, 252, 237)
                    canvas.drawText(glyphs[(r + c) % glyphs.size], x, y, asciiPaint)
                }
            }
        }
    }
}

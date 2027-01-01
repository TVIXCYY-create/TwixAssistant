package com.twix.assistant

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.sin

class FluidAuraView(context: Context) : View(context) {

    private var t = 0f
    private var anim: ValueAnimator? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        anim = ValueAnimator.ofFloat(0f, (2 * Math.PI).toFloat()).apply {
            duration = 16000
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { t = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        anim?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        canvas.drawColor(Color.parseColor("#05070E"))

        drawBlob(canvas, w * (0.28f + 0.14f * cos(t)), h * (0.25f + 0.10f * sin(t)), w * 0.65f, Color.parseColor("#55405FFA"))
        drawBlob(canvas, w * (0.75f + 0.12f * sin(t * 0.8f)), h * (0.62f + 0.14f * cos(t)), w * 0.60f, Color.parseColor("#4409BBC8"))
        drawBlob(canvas, w * (0.45f + 0.15f * sin(t * 1.2f)), h * (0.85f + 0.08f * cos(t * 0.7f)), w * 0.55f, Color.parseColor("#443B3664"))
    }

    private fun drawBlob(canvas: Canvas, cx: Float, cy: Float, radius: Float, color: Int) {
        paint.shader = RadialGradient(cx, cy, radius.coerceAtLeast(10f), color, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, radius, paint)
    }
}

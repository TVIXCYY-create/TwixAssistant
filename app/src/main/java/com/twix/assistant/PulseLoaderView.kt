package com.twix.assistant

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.sin

class PulseLoaderView(context: Context) : View(context) {

    private var phase = 0f
    private var animator: ValueAnimator? = null

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4.5f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.parseColor("#09BBC8")
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 12f
        alpha = 85
        color = Color.parseColor("#405FFA")
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#D9FCED")
    }
    private val path = Path()

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1150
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
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val midY = h / 2f
        val headX = w * (0.10f + 0.80f * phase)

        path.reset()
        path.moveTo(16f, midY)
        var x = 16f
        while (x <= headX) {
            val beatPos = ((x / w) * 3f - phase * 2f) % 1f
            val spike = when {
                beatPos in 0.42f..0.46f -> -h * 0.36f
                beatPos in 0.46f..0.50f -> h * 0.38f
                beatPos in 0.50f..0.54f -> -h * 0.22f
                beatPos in 0.36f..0.42f -> -h * 0.12f * sin((beatPos - 0.36f) * 50f)
                else -> 0f
            }
            val damp = if (x > headX - 50f) ((headX - x) / 50f).coerceIn(0f, 1f) else 1f
            path.lineTo(x, midY + spike * damp)
            x += 6f
        }
        canvas.drawPath(path, glowPaint)
        canvas.drawPath(path, linePaint)
        canvas.drawCircle(headX, midY, 6.5f, dotPaint)
    }
}

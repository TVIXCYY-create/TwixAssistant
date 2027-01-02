package com.twix.assistant

import android.content.Context
import android.graphics.*
import android.view.View

class GlassFolderCardView(
    context: Context,
    private val title: String,
    private val subtitle: String,
    private val badge: String,
    private val accentHex: String,
    private val isPinned: Boolean = false
) : View(context) {

    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f }
    private val tabPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#D9FCED")
        textSize = 36f
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8FB5AA")
        textSize = 23f
        typeface = Typeface.MONOSPACE
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#07240F")
        textSize = 20f
        typeface = Typeface.MONOSPACE
    }

    init { setLayerType(LAYER_TYPE_HARDWARE, null) }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val accent = try { Color.parseColor(accentHex) } catch (_: Exception) { Color.parseColor("#405FFA") }

        val tabPath = Path().apply {
            moveTo(28f, 24f); lineTo(w * 0.44f, 24f); lineTo(w * 0.50f, 44f)
            lineTo(w - 28f, 44f); lineTo(w - 28f, 70f); lineTo(28f, 70f); close()
        }
        tabPaint.color = accent
        canvas.drawPath(tabPath, tabPaint)

        val rect = RectF(14f, 42f, w - 14f, h - 10f)
        cardPaint.color = Color.parseColor("#E607240F")
        canvas.drawRoundRect(rect, 48f, 48f, cardPaint)

        // Halftone-сетка в правом углу папки
        dotPaint.color = Color.argb(45, 217, 252, 237)
        for (gx in 0..5) {
            for (gy in 0..3) {
                canvas.drawCircle(w - 44f - gx * 18f, 72f + gy * 18f, 3f, dotPaint)
            }
        }

        strokePaint.color = if (isPinned) Color.parseColor("#09BBC8") else accent
        canvas.drawRoundRect(rect, 48f, 48f, strokePaint)

        val pillRect = RectF(34f, 62f, 220f, 100f)
        tabPaint.color = Color.parseColor("#D9FCED")
        canvas.drawRoundRect(pillRect, 24f, 24f, tabPaint)
        canvas.drawText((if (isPinned) "📌 " else "✦ ") + badge, 48f, 88f, badgePaint)

        canvas.drawText(title.take(22), 34f, h - 54f, titlePaint)
        canvas.drawText(subtitle, 34f, h - 24f, subPaint)
    }
}

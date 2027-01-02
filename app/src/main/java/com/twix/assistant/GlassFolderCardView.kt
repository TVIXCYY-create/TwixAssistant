package com.twix.assistant

import android.content.Context
import android.graphics.*
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

class GlassFolderCardView(
    context: Context,
    private val title: String,
    private val subtitle: String,
    private val badgeText: String,
    private val baseColorHex: String = "#3B3664",
    private val isPinned: Boolean = false
) : FrameLayout(context) {

    private val backPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheetPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheetLinePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pocketPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }

    init {
        setWillNotDraw(false)
        setLayerType(LAYER_TYPE_HARDWARE, null)
        setPadding(32, 92, 32, 24)

        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM
            layoutParams = LayoutParams(-1, -1)
        }
        content.addView(TextView(context).apply {
            text = (if (isPinned) "📌 " else "✦ ") + badgeText
            setTextColor(Color.parseColor("#09BBC8"))
            textSize = 10f
            typeface = Typeface.MONOSPACE
        })
        content.addView(TextView(context).apply {
            text = title
            setTextColor(Color.parseColor("#D9FCED"))
            textSize = 16f
            typeface = Typeface.SERIF
            maxLines = 1
            setPadding(0, 4, 0, 2)
        })
        content.addView(TextView(context).apply {
            text = subtitle
            setTextColor(Color.parseColor("#A7C4BC"))
            textSize = 11f
            maxLines = 1
        })
        addView(content)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val r = 48f // 24dp скругление
        val baseCol = try { Color.parseColor(baseColorHex) } catch (_: Exception) { Color.parseColor("#3B3664") }

        // 1. Задняя стенка 3D-папки
        backPaint.shader = LinearGradient(0f, 0f, 0f, h, baseCol, Color.parseColor("#07240F"), Shader.TileMode.CLAMP)
        canvas.drawRoundRect(RectF(4f, 12f, w - 4f, h - 4f), r, r, backPaint)

        // 2. Светлые карточки документов, выглядывающие сверху
        sheetPaint.color = Color.parseColor("#D9FCED")
        sheetLinePaint.color = Color.parseColor("#6607240F")
        sheetLinePaint.strokeWidth = 4f
        canvas.save()
        canvas.rotate(-3.5f, w * 0.35f, 45f)
        canvas.drawRoundRect(RectF(28f, 20f, w * 0.68f, h * 0.65f), 22f, 22f, sheetPaint)
        canvas.drawLine(46f, 42f, w * 0.52f, 42f, sheetLinePaint)
        canvas.restore()

        sheetPaint.color = Color.parseColor("#B8EBD8")
        canvas.drawRoundRect(RectF(w * 0.34f, 26f, w - 28f, h * 0.65f), 22f, 22f, sheetPaint)

        // 3. Передний полупрозрачный карман из матового стекла с вырезом
        val pocketTop = h * 0.36f
        val path = Path().apply {
            moveTo(4f, pocketTop + 26f)
            quadTo(4f, pocketTop, 30f, pocketTop)
            lineTo(w * 0.44f, pocketTop)
            cubicTo(w * 0.50f, pocketTop, w * 0.52f, pocketTop + 22f, w * 0.58f, pocketTop + 22f)
            lineTo(w - 30f, pocketTop + 22f)
            quadTo(w - 4f, pocketTop + 22f, w - 4f, pocketTop + 48f)
            lineTo(w - 4f, h - r - 4f)
            quadTo(w - 4f, h - 4f, w - r - 4f, h - 4f)
            lineTo(r + 4f, h - 4f)
            quadTo(4f, h - 4f, 4f, h - r - 4f)
            close()
        }
        pocketPaint.shader = LinearGradient(0f, pocketTop, 0f, h, Color.parseColor("#CC14292E"), Color.parseColor("#E607240F"), Shader.TileMode.CLAMP)
        canvas.drawPath(path, pocketPaint)
        borderPaint.color = Color.parseColor("#55D9FCED")
        canvas.drawPath(path, borderPaint)
    }
}

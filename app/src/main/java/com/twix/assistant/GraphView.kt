package com.twix.assistant

import android.app.AlertDialog
import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.*
import java.io.File
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class GraphView(ctx: Context) : View(ctx) {

    private data class NodePos(
        val node: VaultManager.GraphNode,
        var x: Float,
        var y: Float
    )

    private val nodePositions = mutableListOf<NodePos>()
    private var offsetX = 0f
    private var offsetY = 0f
    private var scaleFactor = 1f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var downX = 0f
    private var downY = 0f
    private var draggedNode: NodePos? = null

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4ADE80")
        alpha = 110
        strokeWidth = 3f
    }
    private val weakLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3A3F4B")
        strokeWidth = 2f
    }
    private val nodePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E2E4E9")
        textSize = 28f
        textAlign = Paint.Align.CENTER
    }
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8E929B")
        textSize = 21f
        textAlign = Paint.Align.CENTER
    }

    private val scaleDetector = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            scaleFactor = (scaleFactor * detector.scaleFactor).coerceIn(0.4f, 2.5f)
            invalidate()
            return true
        }
    })

    fun reload() {
        val nodes = VaultManager.getNodes(context)
        val oldMap = nodePositions.associateBy { it.node.id }
        nodePositions.clear()
        val cx = if (width > 0) width / 2f else 500f
        val cy = if (height > 0) height / 2f else 500f

        nodes.forEachIndexed { idx, n ->
            val prev = oldMap[n.id]
            if (prev != null) {
                nodePositions.add(NodePos(n, prev.x, prev.y))
            } else {
                val angle = (2.0 * Math.PI * idx) / nodes.size.coerceAtLeast(1)
                val radius = 200f + (idx % 3) * 110f
                nodePositions.add(
                    NodePos(
                        n,
                        cx + (radius * cos(angle)).toFloat(),
                        cy + (radius * sin(angle)).toFloat()
                    )
                )
            }
        }
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (nodePositions.isEmpty()) reload()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.parseColor("#16181D"))

        if (nodePositions.isEmpty()) {
            textPaint.textSize = 34f
            canvas.drawText("Граф пока пуст — скинь Твиксу идею, файл или картинку", width / 2f, height / 2f, textPaint)
            return
        }

        canvas.save()
        canvas.translate(offsetX, offsetY)
        canvas.scale(scaleFactor, scaleFactor, width / 2f, height / 2f)

        val titleMap = nodePositions.associateBy { it.node.title.lowercase() }
        for (i in nodePositions.indices) {
            val a = nodePositions[i]
            for (linkTitle in a.node.links) {
                val target = titleMap[linkTitle.lowercase()]
                if (target != null) {
                    canvas.drawLine(a.x, a.y, target.x, target.y, linePaint)
                }
            }
            for (j in i + 1 until nodePositions.size) {
                val b = nodePositions[j]
                val sharedTag = a.node.tags.any { b.node.tags.contains(it) }
                if (sharedTag) {
                    canvas.drawLine(a.x, a.y, b.x, b.y, weakLinePaint)
                }
            }
        }

        textPaint.textSize = 27f
        for (np in nodePositions) {
            nodePaint.color = when (np.node.folder) {
                "01_Обо_мне" -> Color.parseColor("#A78BFA")
                "02_Библиотека_дизайна" -> Color.parseColor("#4ADE80")
                "03_Моя_игра_Godot" -> Color.parseColor("#38BDF8")
                else -> Color.parseColor("#FBBF24")
            }
            val r = when {
                np.node.imagePaths.isNotEmpty() || np.node.docs.isNotEmpty() -> 28f
                else -> 21f
            }
            canvas.drawCircle(np.x, np.y, r, nodePaint)
            canvas.drawText(np.node.title, np.x, np.y + r + 32f, textPaint)
            canvas.drawText("[${np.node.layer}]", np.x, np.y + r + 58f, subTextPaint)
        }
        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        val wx = (event.x - offsetX - width / 2f) / scaleFactor + width / 2f
        val wy = (event.y - offsetY - height / 2f) / scaleFactor + height / 2f

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                lastTouchX = event.x
                lastTouchY = event.y
                draggedNode = nodePositions.find { hypot(it.x - wx, it.y - wy) <= 60f }
            }
            MotionEvent.ACTION_MOVE -> {
                if (!scaleDetector.isInProgress) {
                    val dx = event.x - lastTouchX
                    val dy = event.y - lastTouchY
                    if (draggedNode != null) {
                        draggedNode!!.x += dx / scaleFactor
                        draggedNode!!.y += dy / scaleFactor
                    } else {
                        offsetX += dx
                        offsetY += dy
                    }
                    lastTouchX = event.x
                    lastTouchY = event.y
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                if (hypot(event.x - downX, event.y - downY) < 18f && draggedNode != null) {
                    openNodeCard(draggedNode!!.node)
                }
                draggedNode = null
            }
        }
        return true
    }

    private fun openNodeCard(node: VaultManager.GraphNode) {
        val scroll = ScrollView(context)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 28, 40, 28)
        }

        box.addView(TextView(context).apply {
            text = "📁 ${node.folder}   |   Слой: ${node.layer}"
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 13f
            setPadding(0, 0, 0, 8)
        })

        if (node.tags.isNotEmpty()) {
            box.addView(TextView(context).apply {
                text = node.tags.joinToString("  ")
                setTextColor(Color.parseColor("#FBBF24"))
                textSize = 13f
                setPadding(0, 0, 0, 8)
            })
        }

        if (node.links.isNotEmpty()) {
            box.addView(TextView(context).apply {
                text = "Связи: " + node.links.joinToString("  ") { "[[$it]]" }
                setTextColor(Color.parseColor("#4ADE80"))
                textSize = 13f
                setPadding(0, 0, 0, 16)
            })
        }

        for (path in node.imagePaths) {
            if (File(path).exists()) {
                val bmp = BitmapFactory.decodeFile(path)
                if (bmp != null) {
                    box.addView(ImageView(context).apply {
                        setImageBitmap(bmp)
                        adjustViewBounds = true
                        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, 20) }
                    })
                }
            }
        }

        for (doc in node.docs) {
            box.addView(TextView(context).apply {
                text = "📄 Прикреплённый файл: ${doc.name}\n${doc.content.take(1500)}"
                setBackgroundColor(Color.parseColor("#1E2025"))
                setTextColor(Color.parseColor("#E2E4E9"))
                textSize = 12f
                setPadding(20, 16, 20, 16)
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, 16) }
            })
        }

        box.addView(TextView(context).apply {
            text = node.content
            textSize = 15f
            setLineSpacing(6f, 1f)
        })

        scroll.addView(box)
        AlertDialog.Builder(context)
            .setTitle(node.title)
            .setView(scroll)
            .setPositiveButton("Закрыть", null)
            .show()
    }
}


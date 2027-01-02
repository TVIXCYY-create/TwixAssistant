package com.twix.assistant

import android.app.AlertDialog
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.widget.*
import kotlin.math.*

class GraphView(context: Context) : View(context) {

    private var nodes = mutableListOf<VaultManager.GraphNode>()
    private val positions = mutableMapOf<String, PointF>()
    private var selectedNodeId: String? = null
    private var linkSourceId: String? = null
    private var panX = 0f
    private var panY = 0f
    private var scaleFactor = 1f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var isDraggingNode = false

    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f }
    private val nodeFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val nodeStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 25f; typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD) }
    private val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 18f; typeface = Typeface.MONOSPACE }

    init { setLayerType(LAYER_TYPE_HARDWARE, null); reload() }

    fun reload() {
        nodes = VaultManager.getNodes(context)
        val cx = (width.takeIf { it > 0 } ?: 900) / 2f
        val cy = (height.takeIf { it > 0 } ?: 1100) / 2f
        nodes.forEachIndexed { i, n ->
            if (!positions.containsKey(n.id)) {
                val angle = (2 * Math.PI * i) / max(1, nodes.size)
                val rad = 220f + (i % 3) * 110f
                positions[n.id] = PointF(cx + (rad * cos(angle)).toFloat(), cy + (rad * sin(angle)).toFloat())
            }
        }
        invalidate()
    }

    private fun colorForFolder(folder: String): Int = when (folder) {
        "01_Обо_мне" -> Color.parseColor("#09BBC8")
        "02_Библиотека_дизайна" -> Color.parseColor("#405FFA")
        "03_Моя_игра_Godot" -> Color.parseColor("#D9FCED")
        else -> Color.parseColor("#3B3664")
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.parseColor("#040906"))
        canvas.save()
        canvas.translate(panX, panY)
        canvas.scale(scaleFactor, scaleFactor)

        // Линии связей
        for (n in nodes) {
            val p1 = positions[n.id] ?: continue
            for (linkTitle in n.links) {
                val target = nodes.find { it.title.equals(linkTitle, true) } ?: continue
                val p2 = positions[target.id] ?: continue
                edgePaint.color = Color.argb(120, 9, 187, 200)
                canvas.drawLine(p1.x, p1.y, p2.x, p2.y, edgePaint)
            }
        }

        // Узлы-звёзды в стиле мудборда
        for (n in nodes) {
            val p = positions[n.id] ?: continue
            val col = colorForFolder(n.folder)
            val isSel = n.id == selectedNodeId || n.id == linkSourceId
            val r = if (isSel) 56f else 44f

            nodeFill.color = Color.parseColor("#07240F")
            canvas.drawCircle(p.x, p.y, r, nodeFill)
            nodeStroke.color = if (isSel) Color.parseColor("#D9FCED") else col
            canvas.drawCircle(p.x, p.y, r, nodeStroke)

            // 4-конечная звезда внутри узла
            nodeFill.color = col
            val star = Path().apply {
                moveTo(p.x, p.y - r * 0.55f); lineTo(p.x + r * 0.16f, p.y - r * 0.16f)
                lineTo(p.x + r * 0.55f, p.y); lineTo(p.x + r * 0.16f, p.y + r * 0.16f)
                lineTo(p.x, p.y + r * 0.55f); lineTo(p.x - r * 0.16f, p.y + r * 0.16f)
                lineTo(p.x - r * 0.55f, p.y); lineTo(p.x - r * 0.16f, p.y - r * 0.16f); close()
            }
            canvas.drawPath(star, nodeFill)

            labelPaint.color = Color.parseColor("#D9FCED")
            canvas.drawText(n.title.take(20), p.x, p.y + r + 32f, labelPaint)
            tagPaint.color = Color.parseColor("#8FB5AA")
            canvas.drawText("[" + n.layer + "]", p.x, p.y + r + 56f, tagPaint)
        }
        canvas.restore()

        if (nodes.isEmpty()) {
            labelPaint.color = Color.parseColor("#8FB5AA")
            canvas.drawText("✦ Граф пуст — общайся с Твиксом, и он заполнится сам", width / 2f, height / 2f, labelPaint)
        }
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val wx = (ev.x - panX) / scaleFactor
        val wy = (ev.y - panY) / scaleFactor
        when (ev.action) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = ev.x; lastTouchY = ev.y
                val hit = nodes.find { val p = positions[it.id]; p != null && hypot(wx - p.x, wy - p.y) < 65f }
                if (hit != null) {
                    if (linkSourceId != null && linkSourceId != hit.id) {
                        val linked = VaultManager.toggleLinkBetween(context, linkSourceId!!, hit.id)
                        Toast.makeText(context, if (linked) "✦ Связано" else "Связь удалена", Toast.LENGTH_SHORT).show()
                        linkSourceId = null; reload(); return true
                    }
                    selectedNodeId = hit.id; isDraggingNode = true; invalidate()
                } else {
                    isDraggingNode = false
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - lastTouchX; val dy = ev.y - lastTouchY
                if (isDraggingNode && selectedNodeId != null) {
                    positions[selectedNodeId!!]?.let { it.x += dx / scaleFactor; it.y += dy / scaleFactor }
                } else {
                    panX += dx; panY += dy
                }
                lastTouchX = ev.x; lastTouchY = ev.y; invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (isDraggingNode && selectedNodeId != null && hypot(ev.x - lastTouchX, ev.y - lastTouchY) < 8f) {
                    nodes.find { it.id == selectedNodeId }?.let { showNodeDialog(it) }
                }
                isDraggingNode = false; return true
            }
        }
        return super.onTouchEvent(ev)
    }

    private fun showNodeDialog(node: VaultManager.GraphNode) {
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(36, 24, 36, 12); setBackgroundColor(Color.parseColor("#07240F")) }
        val titleEd = EditText(context).apply { setText(node.title); setTextColor(Color.parseColor("#D9FCED")) }
        val contentEd = EditText(context).apply { setText(node.content); setTextColor(Color.parseColor("#D9FCED")); minLines = 4 }
        box.addView(titleEd); box.addView(contentEd)
        AlertDialog.Builder(context)
            .setTitle("✦ " + node.folder)
            .setView(box)
            .setPositiveButton("Сохранить") { _, _ ->
                VaultManager.upsertManualNode(context, node.copy(title = titleEd.text.toString().trim(), content = contentEd.text.toString().trim(), updatedAt = System.currentTimeMillis()))
                reload()
            }
            .setNeutralButton("🔗 Связать") { _, _ ->
                linkSourceId = node.id
                Toast.makeText(context, "Тапни по второму узлу для связи", Toast.LENGTH_SHORT).show()
                invalidate()
            }
            .setNegativeButton("🗑 Удалить") { _, _ -> VaultManager.deleteNode(context, node.id); reload() }
            .show()
    }
}


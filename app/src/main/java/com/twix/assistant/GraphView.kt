package com.twix.assistant

import android.app.AlertDialog
import android.content.Context
import android.graphics.*
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.*
import java.io.File
import java.util.UUID
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class GraphView(ctx: Context) : FrameLayout(ctx) {

    private data class NodePos(var node: VaultManager.GraphNode, var x: Float, var y: Float)

    private val nodePositions = mutableListOf<NodePos>()
    private var linkMode = false
    private var linkFirstNodeId: String? = null
    private lateinit var linkBtn: TextView
    private lateinit var canvasView: GraphCanvas

    init {
        canvasView = GraphCanvas(ctx).apply { layoutParams = LayoutParams(-1, -1) }
        addView(canvasView)

        val toolbar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(16, 16, 16, 16)
            layoutParams = LayoutParams(-2, -2, Gravity.TOP or Gravity.END)
        }

        val addBtn = TextView(ctx).apply {
            text = "+ Узел"
            setTextColor(Color.parseColor("#05070E"))
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setBackgroundColor(Color.parseColor("#D9FCED"))
            setPadding(24, 14, 24, 14)
            setOnClickListener { openEditNodeDialog(null) }
        }

        linkBtn = TextView(ctx).apply {
            text = "🔗 Связать"
            setTextColor(Color.WHITE)
            textSize = 12f
            setBackgroundColor(Color.parseColor("#3B3664"))
            setPadding(24, 14, 24, 14)
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(12, 0, 0, 0) }
            setOnClickListener {
                linkMode = !linkMode
                linkFirstNodeId = null
                text = if (linkMode) "Выбери 1-й узел..." else "🔗 Связать"
                setBackgroundColor(if (linkMode) Color.parseColor("#405FFA") else Color.parseColor("#3B3664"))
            }
        }

        toolbar.addView(addBtn)
        toolbar.addView(linkBtn)
        addView(toolbar)
    }

    fun reload() { canvasView.reloadNodes() }

    inner class GraphCanvas(ctx: Context) : View(ctx) {
        private var offsetX = 0f
        private var offsetY = 0f
        private var scaleFactor = 1f
        private var lastTouchX = 0f
        private var lastTouchY = 0f
        private var downX = 0f
        private var downY = 0f
        private var draggedNode: NodePos? = null

        private val strongLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#09BBC8"); alpha = 180; strokeWidth = 3.5f }
        private val layerLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#405FFA"); alpha = 75; strokeWidth = 2f }
        private val nodePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f; color = Color.parseColor("#D9FCED") }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#D9FCED"); textSize = 27f; textAlign = Paint.Align.CENTER }
        private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#8FA3BF"); textSize = 20f; textAlign = Paint.Align.CENTER }

        private val scaleDetector = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                scaleFactor = (scaleFactor * detector.scaleFactor).coerceIn(0.35f, 2.8f)
                invalidate()
                return true
            }
        })

        fun reloadNodes() {
            val nodes = VaultManager.getNodes(context)
            val oldMap = nodePositions.associateBy { it.node.id }
            nodePositions.clear()
            val cx = if (width > 0) width / 2f else 520f
            val cy = if (height > 0) height / 2f else 520f
            nodes.forEachIndexed { idx, n ->
                val prev = oldMap[n.id]
                if (prev != null) nodePositions.add(NodePos(n, prev.x, prev.y))
                else {
                    val angle = (2.0 * Math.PI * idx) / nodes.size.coerceAtLeast(1)
                    val radius = 170f + (idx % 3) * 95f
                    nodePositions.add(NodePos(n, cx + (radius * cos(angle)).toFloat(), cy + (radius * sin(angle)).toFloat()))
                }
            }
            stepPhysics(25)
            invalidate()
        }

        private fun stepPhysics(iterations: Int = 1) {
            if (nodePositions.size < 2) return
            repeat(iterations) {
                for (i in nodePositions.indices) {
                    val a = nodePositions[i]
                    for (j in i + 1 until nodePositions.size) {
                        val b = nodePositions[j]
                        val dx = b.x - a.x; val dy = b.y - a.y
                        val dist = hypot(dx, dy).coerceAtLeast(1f)
                        if (dist < 230f) {
                            val push = (230f - dist) * 0.03f
                            val fx = (dx / dist) * push; val fy = (dy / dist) * push
                            if (a != draggedNode) { a.x -= fx; a.y -= fy }
                            if (b != draggedNode) { b.x += fx; b.y += fy }
                        }
                        val isDirect = a.node.links.any { it.equals(b.node.title, true) || b.node.title.contains(it, true) } || b.node.links.any { it.equals(a.node.title, true) || a.node.title.contains(it, true) }
                        val isLayer = a.node.layer.equals(b.node.layer, true)
                        if ((isDirect || isLayer) && dist > 190f) {
                            val pull = (dist - 190f) * (if (isDirect) 0.025f else 0.008f)
                            val fx = (dx / dist) * pull; val fy = (dy / dist) * pull
                            if (a != draggedNode) { a.x += fx; a.y += fy }
                            if (b != draggedNode) { b.x -= fx; b.y -= fy }
                        }
                    }
                }
            }
        }
        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { super.onSizeChanged(w, h, oldw, oldh); if (nodePositions.isEmpty()) reloadNodes() }

        override fun onDraw(canvas: Canvas) {
            canvas.drawColor(Color.parseColor("#070B19"))
            if (nodePositions.isEmpty()) { textPaint.textSize = 32f; canvas.drawText("Граф пуст — нажми «+ Узел» или обсуди идею с Твиксом", width / 2f, height / 2f, textPaint); return }
            if (draggedNode != null) stepPhysics(2)
            canvas.save(); canvas.translate(offsetX, offsetY); canvas.scale(scaleFactor, scaleFactor, width / 2f, height / 2f)
            for (i in nodePositions.indices) {
                val a = nodePositions[i]
                for (j in i + 1 until nodePositions.size) {
                    val b = nodePositions[j]
                    val direct = a.node.links.any { it.equals(b.node.title, true) || b.node.title.contains(it, true) } || b.node.links.any { it.equals(a.node.title, true) || a.node.title.contains(it, true) }
                    val sharedTag = a.node.tags.any { b.node.tags.contains(it) }
                    val sameLayer = a.node.layer.equals(b.node.layer, true)
                    when { direct -> canvas.drawLine(a.x, a.y, b.x, b.y, strongLinePaint); sharedTag || sameLayer -> canvas.drawLine(a.x, a.y, b.x, b.y, layerLinePaint) }
                }
            }
            textPaint.textSize = 26f
            for (np in nodePositions) {
                nodePaint.color = when (np.node.folder) { "01_Обо_мне" -> Color.parseColor("#D9FCED"); "02_Библиотека_дизайна" -> Color.parseColor("#405FFA"); "03_Моя_игра_Godot" -> Color.parseColor("#09BBC8"); else -> Color.parseColor("#3B3664") }
                val r = if (np.node.imagePaths.isNotEmpty() || np.node.docs.isNotEmpty()) 26f else 20f
                canvas.drawCircle(np.x, np.y, r, nodePaint)
                if (np.node.id == linkFirstNodeId || np == draggedNode) canvas.drawCircle(np.x, np.y, r + 8f, ringPaint)
                canvas.drawText(np.node.title, np.x, np.y + r + 32f, textPaint)
                canvas.drawText("[${np.node.layer}]", np.x, np.y + r + 56f, subTextPaint)
            }
            canvas.restore()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            scaleDetector.onTouchEvent(event)
            val wx = (event.x - offsetX - width / 2f) / scaleFactor + width / 2f
            val wy = (event.y - offsetY - height / 2f) / scaleFactor + height / 2f
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y; lastTouchX = event.x; lastTouchY = event.y; draggedNode = nodePositions.find { hypot(it.x - wx, it.y - wy) <= 65f } }
                MotionEvent.ACTION_MOVE -> if (!scaleDetector.isInProgress) {
                    val dx = event.x - lastTouchX; val dy = event.y - lastTouchY
                    if (draggedNode != null) { draggedNode!!.x += dx / scaleFactor; draggedNode!!.y += dy / scaleFactor } else { offsetX += dx; offsetY += dy }
                    lastTouchX = event.x; lastTouchY = event.y; invalidate()
                }
                MotionEvent.ACTION_UP -> { if (hypot(event.x - downX, event.y - downY) < 18f && draggedNode != null) { val c = draggedNode!!.node; if (linkMode) handleLinkClick(c) else openEditNodeDialog(c) }; draggedNode = null; invalidate() }
            }
            return true
        }
    }

    private fun handleLinkClick(clicked: VaultManager.GraphNode) {
        if (linkFirstNodeId == null) { linkFirstNodeId = clicked.id; linkBtn.text = "Выбери 2-й узел..."; canvasView.invalidate() }
        else {
            val linked = VaultManager.toggleLinkBetween(context, linkFirstNodeId!!, clicked.id)
            Toast.makeText(context, if (linked) "Связь создана" else "Связь удалена", Toast.LENGTH_SHORT).show()
            linkMode = false; linkFirstNodeId = null; linkBtn.text = "🔗 Связать"; linkBtn.setBackgroundColor(Color.parseColor("#3B3664")); reload()
        }
    }

    private fun openEditNodeDialog(existing: VaultManager.GraphNode?) {
        val scroll = ScrollView(context); val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(36, 24, 36, 20) }
        val titleEd = EditText(context).apply { hint = "Название карточки"; setText(existing?.title ?: "") }
        val folderSpin = Spinner(context).apply { adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, VaultManager.folders); val idx = VaultManager.folders.indexOf(existing?.folder ?: "02_Библиотека_дизайна"); if (idx >= 0) setSelection(idx) }
        val layerEd = EditText(context).apply { hint = "Слой"; setText(existing?.layer ?: "Общий") }
        val tagsEd = EditText(context).apply { hint = "Теги (#дизайн)"; setText(existing?.tags?.joinToString(" ") ?: "") }
        val linksEd = EditText(context).apply { hint = "Связи через запятую"; setText(existing?.links?.joinToString(", ") ?: "") }
        val contentEd = EditText(context).apply { hint = "Суть / заметка"; minLines = 4; setText(existing?.content ?: "") }
        box.addView(titleEd); box.addView(folderSpin); box.addView(layerEd); box.addView(tagsEd); box.addView(linksEd); box.addView(contentEd)
        existing?.imagePaths?.forEach { p -> if (File(p).exists()) BitmapFactory.decodeFile(p)?.let { bmp -> box.addView(ImageView(context).apply { setImageBitmap(bmp); adjustViewBounds = true; layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 16, 0, 12) } }) } }
        existing?.docs?.forEach { d -> box.addView(TextView(context).apply { text = "📄 ${d.name}\n${d.content.take(1000)}"; textSize = 12f; setPadding(0, 12, 0, 12) }) }
        scroll.addView(box)
        val b = AlertDialog.Builder(context).setTitle(if (existing == null) "Новый узел" else "Карточка: ${existing.title}").setView(scroll)
            .setPositiveButton("Сохранить") { _, _ ->
                                    val updated = VaultManager.GraphNode(
                        id = existing?.id ?: UUID.randomUUID().toString(),
                        title = titleEd.text.toString().trim().ifEmpty { "Без названия" },
                        folder = VaultManager.folders[folderSpin.selectedItemPosition],
                        layer = layerEd.text.toString().trim().ifEmpty { "Общий" },
                        tags = tagsEd.text.toString().split(" ").map { it.trim() }.filter { it.isNotEmpty() }.map { if (it.startsWith("#")) it else "#$it" },
                        content = contentEd.text.toString().trim(),
                        links = linksEd.text.toString().split(",").map { it.trim() }.filter { it.isNotEmpty() },
                        imagePaths = existing?.imagePaths ?: emptyList(),
                        docs = existing?.docs ?: emptyList(),
                        updatedAt = System.currentTimeMillis()
                    )
                VaultManager.upsertManualNode(context, updated); reload()
            }.setNegativeButton("Закрыть", null)
        if (existing != null) b.setNeutralButton("🗑 Удалить") { _, _ -> VaultManager.deleteNode(context, existing.id); reload() }
        b.show()
    }
}

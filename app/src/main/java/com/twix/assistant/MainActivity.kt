package com.twix.assistant

import android.Manifest
import android.app.AlertDialog
import android.content.*
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.*
import android.util.Base64
import android.view.*
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.drawerlayout.widget.DrawerLayout
import kotlinx.coroutines.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private val providers = listOf("Google Gemini (AI Studio)", "RGRouter", "OpenRouter", "Groq")
    private val loadedModels = mutableListOf<String>()
    private lateinit var modelAdapter: ArrayAdapter<String>

    private val colBg = Color.parseColor("#05070E")
    private val colGlass = Color.parseColor("#CC0D1426")
    private val colSapphire = Color.parseColor("#405FFA")
    private val colCyan = Color.parseColor("#09BBC8")
    private val colFrozen = Color.parseColor("#D9FCED")
    private val colIndigo = Color.parseColor("#3B3664")
    private val colMuted = Color.parseColor("#8FA3BF")

    private lateinit var drawer: DrawerLayout
    private lateinit var drawerContent: LinearLayout
    private lateinit var messagesBox: LinearLayout
    private lateinit var chatScroll: ScrollView
    private lateinit var graphView: GraphView
    private lateinit var attachBadge: TextView
    private lateinit var headerTitle: TextView
    private lateinit var modelSpinner: Spinner
    private lateinit var thinkBtn: TextView

    private var currentChatId = ""
    private var openProjectFolderId: String? = null
    private var activeProjectForFile: String? = null
    private var pendingExportBlock: ArtifactPreview.CodeBlock? = null
    private var useReasoning = false

    private val pendingImagesB64 = mutableListOf<String>()
    private val pendingImagePaths = mutableListOf<String>()
    private val pendingFileTexts = mutableListOf<String>()
    private val pendingDocs = mutableListOf<VaultManager.AttachedDoc>()
    private val pendingAttachNames = mutableListOf<String>()

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
    private val exportFileLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val block = pendingExportBlock
        if (uri != null && block != null) {
            try {
                contentResolver.openOutputStream(uri)?.use { it.write(block.code.toByteArray()) }
                Toast.makeText(this, "Файл сохранён", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                Toast.makeText(this, "Не удалось сохранить файл", Toast.LENGTH_SHORT).show()
            }
        }
        pendingExportBlock = null
    }

    private val pickAttachments = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            if (activeProjectForFile != null) {
                for (uri in uris) {
                    val name = getFileName(uri)
                    val txt = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                    ChatStore.addFileToProject(this, activeProjectForFile!!, name, txt)
                }
                Toast.makeText(this, "Добавлено в проект: ${uris.size}", Toast.LENGTH_SHORT).show()
                refreshDrawer()
                activeProjectForFile = null
            } else {
                clearAttachment()
                val imgDir = File(filesDir, "chat_images").apply { if (!exists()) mkdirs() }
                for (uri in uris) {
                    val mime = contentResolver.getType(uri) ?: ""
                    val name = getFileName(uri)
                    pendingAttachNames.add(name)
                    if (mime.startsWith("image/")) {
                        contentResolver.openInputStream(uri)?.use { s ->
                            val bmp = BitmapFactory.decodeStream(s)
                            if (bmp != null) {
                                val origOut = ByteArrayOutputStream()
                                bmp.compress(Bitmap.CompressFormat.JPEG, 90, origOut)
                                val f = File(imgDir, UUID.randomUUID().toString() + ".jpg").apply { writeBytes(origOut.toByteArray()) }
                                pendingImagePaths.add(f.absolutePath)

                                val maxSide = 1024f
                                val scale = minOf(maxSide / bmp.width, maxSide / bmp.height, 1f)
                                val scaled = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
                                val apiOut = ByteArrayOutputStream()
                                scaled.compress(Bitmap.CompressFormat.JPEG, 75, apiOut)
                                pendingImagesB64.add(Base64.encodeToString(apiOut.toByteArray(), Base64.NO_WRAP))
                            }
                        }
                    } else {
                        val txt = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText().take(12000) } ?: ""
                        pendingFileTexts.add("Файл ($name):\n$txt")
                        pendingDocs.add(VaultManager.AttachedDoc(name, txt))
                    }
                }
                if (pendingAttachNames.isNotEmpty()) {
                    attachBadge.text = "📎 (${pendingAttachNames.size}): ${pendingAttachNames.joinToString(", ")}  ✕"
                    attachBadge.visibility = View.VISIBLE
                }
            }
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("twix_prefs", MODE_PRIVATE)
        drawer = DrawerLayout(this)

        val bgFrame = FrameLayout(this)
        bgFrame.addView(FluidAuraView(this).apply { layoutParams = FrameLayout.LayoutParams(-1, -1) })

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 28, 24, 18) }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, 14) }
        val menuBtn = TextView(this).apply { text = "☰"; setTextColor(colFrozen); textSize = 22f; setPadding(6, 4, 20, 4); setOnClickListener { refreshDrawer(); drawer.openDrawer(Gravity.START) } }
        headerTitle = TextView(this).apply { text = "TWIX"; setTextColor(Color.WHITE); textSize = 17f; typeface = Typeface.DEFAULT_BOLD; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }

        thinkBtn = TextView(this).apply {
            text = "⚡ Быстро"; textSize = 11f; setTextColor(colFrozen); background = glassBox(colIndigo, colCyan, 18f)
            setPadding(16, 10, 16, 10); layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, 0, 10, 0) }
            setOnClickListener {
                useReasoning = !useReasoning
                text = if (useReasoning) "🧠 Думать" else "⚡ Быстро"
                background = glassBox(if (useReasoning) colSapphire else colIndigo, colCyan, 18f)
            }
        }

        modelAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, loadedModels)
        modelSpinner = Spinner(this).apply {
            adapter = modelAdapter
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    (v as? TextView)?.apply { setTextColor(colFrozen); textSize = 11f }
                    if (pos in loadedModels.indices) prefs.edit().putString("selected_model", loadedModels[pos]).apply()
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        top.addView(menuBtn); top.addView(headerTitle); top.addView(thinkBtn); top.addView(modelSpinner); root.addView(top)

        val frame = FrameLayout(this).apply { layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) }
        val tChat = buildChat(prefs); val tObs = buildObs(); val tSet = buildSet(prefs)
        tObs.visibility = View.GONE; tSet.visibility = View.GONE
        frame.addView(tChat); frame.addView(tObs); frame.addView(tSet); root.addView(frame)

        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 12, 0, 0) }
        fun navBtn(txt: String, idx: Int) = TextView(this).apply {
            text = txt; gravity = Gravity.CENTER; textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(colFrozen)
            background = glassBox(colGlass, colSapphire, 22f); setPadding(0, 18, 0, 18)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(6, 0, 6, 0) }
            setOnClickListener { tChat.visibility = if (idx == 0) View.VISIBLE else View.GONE; tObs.visibility = if (idx == 1) View.VISIBLE else View.GONE; tSet.visibility = if (idx == 2) View.VISIBLE else View.GONE; if (idx == 1) refreshObsidian() }
        }
        nav.addView(navBtn("Чат", 0)); nav.addView(navBtn("Obsidian", 1)); nav.addView(navBtn("Настройки", 2))
        root.addView(nav)
        bgFrame.addView(root)

        val sideScroll = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#080C1A")); layoutParams = DrawerLayout.LayoutParams(700, -1, Gravity.START) }
        drawerContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(28, 44, 28, 28) }
        sideScroll.addView(drawerContent); drawer.addView(bgFrame); drawer.addView(sideScroll)
        setContentView(drawer)

        fetchModelsFromApi(prefs, silent = true)
        val chats = ChatStore.getChats(this)
        val first = if (chats.isEmpty()) ChatStore.createChat(this, null) else chats.first()
        loadChat(first.id, prefs)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            launchPortalSafely()
        }
    }
    private fun refreshDrawer() {
        val prefs = getSharedPreferences("twix_prefs", MODE_PRIVATE)
        drawerContent.removeAllViews()

        if (openProjectFolderId != null) {
            val proj = ChatStore.getProjects(this).find { it.id == openProjectFolderId }
            if (proj == null) { openProjectFolderId = null; refreshDrawer(); return }

            drawerContent.addView(TextView(this).apply { text = "← Назад ко всем проектам"; setTextColor(colCyan); textSize = 14f; setPadding(0, 0, 0, 18); setOnClickListener { openProjectFolderId = null; refreshDrawer() } })
            drawerContent.addView(TextView(this).apply { text = "📁 ${proj.name}"; setTextColor(Color.WHITE); textSize = 18f; typeface = Typeface.DEFAULT_BOLD; setPadding(0, 0, 0, 12) })

            val rulesEd = EditText(this).apply { setText(proj.rules); hint = "Правила проекта"; setTextColor(colFrozen); setHintTextColor(colMuted); background = glassBox(colGlass, colIndigo, 16f); setPadding(18, 14, 18, 14); minLines = 2 }
            drawerContent.addView(rulesEd)
            drawerContent.addView(TextView(this).apply { text = "Сохранить правила"; gravity = Gravity.CENTER; setTextColor(colBg); background = glassBox(colFrozen, colFrozen, 16f); setPadding(0, 14, 0, 14); layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 10, 0, 14) }; setOnClickListener { ChatStore.updateProject(this@MainActivity, proj.id, rulesEd.text.toString()); Toast.makeText(this@MainActivity, "Правила обновлены", Toast.LENGTH_SHORT).show() } })

            drawerContent.addView(TextView(this).apply { text = "ФАЙЛЫ ПАПКИ (${proj.files.size})"; setTextColor(colMuted); textSize = 11f; setPadding(0, 8, 0, 6) })
            for (f in proj.files) drawerContent.addView(TextView(this).apply { text = "📄 ${f.name}"; setTextColor(colFrozen); textSize = 13f; setPadding(8, 6, 8, 6) })
            drawerContent.addView(TextView(this).apply { text = "+ Добавить файл в папку"; gravity = Gravity.CENTER; setTextColor(Color.WHITE); background = glassBox(colIndigo, colCyan, 16f); setPadding(0, 14, 0, 14); layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 8, 0, 18) }; setOnClickListener { activeProjectForFile = proj.id; pickAttachments.launch(arrayOf("text/*", "application/*")) } })

            drawerContent.addView(TextView(this).apply { text = "+ Новый чат в папке"; gravity = Gravity.CENTER; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD; background = glassBox(colSapphire, colCyan, 18f); setPadding(0, 16, 0, 16); setOnClickListener { val c = ChatStore.createChat(this@MainActivity, proj.id, "Чат: ${proj.name}"); loadChat(c.id, prefs); drawer.closeDrawer(Gravity.START) } })
            drawerContent.addView(TextView(this).apply { text = "ЧАТЫ ПАПКИ"; setTextColor(colMuted); textSize = 11f; setPadding(0, 18, 0, 8) })
            for (c in ChatStore.getChats(this).filter { it.projectId == proj.id }) {
                drawerContent.addView(TextView(this).apply { text = "💬 ${c.title}"; setTextColor(if (c.id == currentChatId) colCyan else Color.WHITE); textSize = 14f; setPadding(10, 12, 10, 12); setOnClickListener { loadChat(c.id, prefs); drawer.closeDrawer(Gravity.START) } })
            }
            return
        }

        drawerContent.addView(TextView(this).apply { text = "+ Новый чат"; setTextColor(colBg); typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER; background = glassBox(colFrozen, colFrozen, 18f); setPadding(0, 18, 0, 18); setOnClickListener { val c = ChatStore.createChat(this@MainActivity, null); loadChat(c.id, prefs); drawer.closeDrawer(Gravity.START) } })
        drawerContent.addView(TextView(this).apply { text = "+ Новая папка проекта"; setTextColor(Color.WHITE); gravity = Gravity.CENTER; background = glassBox(colSapphire, colCyan, 18f); setPadding(0, 18, 0, 18); layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 12, 0, 22) }; setOnClickListener { showCreateProjectDialog(prefs) } })

        drawerContent.addView(TextView(this).apply { text = "ПАПКИ ПРОЕКТОВ"; setTextColor(colMuted); textSize = 11f; setPadding(0, 4, 0, 8) })
        for (p in ChatStore.getProjects(this)) drawerContent.addView(TextView(this).apply { text = "📁 ${p.name} →"; setTextColor(colFrozen); textSize = 15f; typeface = Typeface.DEFAULT_BOLD; setPadding(10, 14, 10, 14); setOnClickListener { openProjectFolderId = p.id; refreshDrawer() } })

        drawerContent.addView(TextView(this).apply { text = "ОБЩИЕ ЧАТЫ"; setTextColor(colMuted); textSize = 11f; setPadding(0, 20, 0, 8) })
        for (c in ChatStore.getChats(this).filter { it.projectId == null }) {
            drawerContent.addView(TextView(this).apply { text = "💬 ${c.title}"; setTextColor(if (c.id == currentChatId) colCyan else Color.WHITE); textSize = 14f; setPadding(10, 12, 10, 12); setOnClickListener { loadChat(c.id, prefs); drawer.closeDrawer(Gravity.START) } })
        }
    }

    private fun showCreateProjectDialog(prefs: SharedPreferences) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 24, 40, 10) }
        val nameEd = EditText(this).apply { hint = "Название папки проекта" }
        val rulesEd = EditText(this).apply { hint = "Правила и контекст проекта"; minLines = 3 }
        box.addView(nameEd); box.addView(rulesEd)
        AlertDialog.Builder(this).setTitle("Новая папка проекта").setView(box).setPositiveButton("Создать") { _, _ ->
            val n = nameEd.text.toString().trim().ifEmpty { "Проект" }
            val p = ChatStore.addProject(this, n, rulesEd.text.toString().trim())
            val c = ChatStore.createChat(this, p.id, "Чат: $n")
            openProjectFolderId = p.id; loadChat(c.id, prefs); drawer.closeDrawer(Gravity.START)
        }.setNegativeButton("Отмена", null).show()
    }
    private fun loadChat(chatId: String, prefs: SharedPreferences) {
        currentChatId = chatId; messagesBox.removeAllViews()
        val session = ChatStore.getChats(this).find { it.id == chatId } ?: return
        val proj = if (session.projectId != null) ChatStore.getProjects(this).find { it.id == session.projectId } else null
        headerTitle.text = if (proj != null) "📁 ${proj.name}" else session.title
        for (i in 0 until session.messages.length()) {
            val m = session.messages.getJSONObject(i)
            val imgsArr = m.optJSONArray("images")
            val imgs = mutableListOf<String>()
            if (imgsArr != null) for (j in 0 until imgsArr.length()) imgs.add(imgsArr.getString(j))
            if (m.getString("role") == "user") addUserBubble(i, m.getString("text"), imgs, prefs)
            else addBotBubble(i, m.getString("text"), prefs)
        }
    }

    private fun buildChat(prefs: SharedPreferences) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        chatScroll = ScrollView(this@MainActivity).apply { layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) }
        messagesBox = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(4, 8, 4, 16) }
        chatScroll.addView(messagesBox); addView(chatScroll)
        attachBadge = TextView(this@MainActivity).apply { visibility = View.GONE; setTextColor(colCyan); textSize = 12f; setPadding(16, 6, 16, 6); setOnClickListener { clearAttachment() } }
        addView(attachBadge)
        val capsule = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = glassBox(colGlass, colSapphire, 40f); setPadding(20, 10, 14, 10) }
        val attachBtn = TextView(this@MainActivity).apply { text = "📎"; textSize = 20f; setPadding(8, 8, 16, 8); setOnClickListener { activeProjectForFile = null; pickAttachments.launch(arrayOf("image/*", "text/*", "application/*")) } }
        val input = EditText(this@MainActivity).apply { hint = "Напишите Твиксу..."; setHintTextColor(colMuted); setTextColor(Color.WHITE); background = null; textSize = 15f; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        val sendBtn = TextView(this@MainActivity).apply {
            text = "↑"; textSize = 18f; typeface = Typeface.DEFAULT_BOLD; setTextColor(colBg); gravity = Gravity.CENTER; background = glassBox(colFrozen, colFrozen, 36f); layoutParams = LinearLayout.LayoutParams(72, 72)
            setOnClickListener {
                val q = input.text.toString().trim()
                if (q.isNotEmpty() || pendingAttachNames.isNotEmpty()) {
                    val nonImg = pendingAttachNames.drop(pendingImagePaths.size)
                    val head = if (nonImg.isNotEmpty()) "📎 ${nonImg.joinToString(", ")}\n" else ""
                    val label = (head + q).trim(); val imgs = pendingImagePaths.toList()
                    ChatStore.appendMessage(this@MainActivity, currentChatId, "user", label, imgs); input.setText("")
                    loadChat(currentChatId, prefs)
                    askTwix(q.ifEmpty { "Разбери прикреплённые файлы или картинки" }, prefs)
                }
            }
        }
        capsule.addView(attachBtn); capsule.addView(input); capsule.addView(sendBtn); addView(capsule)
    }

    private fun getFileName(uri: Uri): String {
        var name = "Файл"
        contentResolver.query(uri, null, null, null, null)?.use { c -> if (c.moveToFirst()) { val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME); if (idx >= 0) name = c.getString(idx) } }
        return name
    }

    private fun clearAttachment() { pendingImagesB64.clear(); pendingImagePaths.clear(); pendingFileTexts.clear(); pendingDocs.clear(); pendingAttachNames.clear(); attachBadge.visibility = View.GONE }

    private fun addUserBubble(msgIndex: Int, text: String, imagePaths: List<String>, prefs: SharedPreferences) {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END; setPadding(64, 8, 0, 8) }
        val bubble = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = glassBox(colSapphire, colCyan, 28f); setPadding(22, 18, 22, 18) }
        if (imagePaths.isNotEmpty()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 0, 0, if (text.isNotEmpty()) 12 else 0) }
            for (path in imagePaths) BitmapFactory.decodeFile(path)?.let { bmp -> row.addView(ImageView(this).apply { setImageBitmap(bmp); scaleType = ImageView.ScaleType.CENTER_CROP; layoutParams = LinearLayout.LayoutParams(210, 210).apply { setMargins(0, 0, 10, 0) } }) }
            bubble.addView(HorizontalScrollView(this).apply { addView(row) })
        }
        if (text.isNotEmpty()) bubble.addView(TextView(this).apply { this.text = text; setTextColor(Color.WHITE); textSize = 15f })

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END; setPadding(0, 6, 4, 0) }
        fun act(lbl: String, fn: () -> Unit) = TextView(this).apply { this.text = lbl; textSize = 11f; setTextColor(colMuted); setPadding(18, 4, 4, 4); setOnClickListener { fn() } }
        actions.addView(act("Изменить") {
            val ed = EditText(this).apply { setText(text) }
            AlertDialog.Builder(this).setTitle("Изменить сообщение").setView(ed).setPositiveButton("Отправить заново") { _, _ ->
                val nt = ed.text.toString().trim()
                if (nt.isNotEmpty()) { ChatStore.editMessageAndTrimAfter(this, currentChatId, msgIndex, nt); loadChat(currentChatId, prefs); askTwix(nt, prefs) }
            }.setNegativeButton("Отмена", null).show()
        })
        actions.addView(act("Копировать") { (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("User", text)); Toast.makeText(this, "Скопировано", Toast.LENGTH_SHORT).show() })
        actions.addView(act("Поделиться") { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }, "Поделиться")) })
        actions.addView(act("Удалить") { ChatStore.deleteMessage(this, currentChatId, msgIndex); loadChat(currentChatId, prefs) })

        wrap.addView(bubble); wrap.addView(actions); messagesBox.addView(wrap)
        chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }
    private fun addBotBubble(msgIndex: Int, rawReply: String, prefs: SharedPreferences) {
        val cleanNoSave = VaultManager.cleanReply(rawReply)
        val blocks = ArtifactPreview.extractCodeBlocks(cleanNoSave)
        val imgPrompts = ArtifactPreview.extractImagePrompts(cleanNoSave)
        val pureText = ArtifactPreview.stripTagsAndCode(cleanNoSave)

        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 10, 24, 14) }
        if (pureText.isNotEmpty()) {
            wrap.addView(TextView(this).apply { text = pureText; setTextColor(colFrozen); textSize = 15f; setLineSpacing(6f, 1f) })
        }

        for (block in blocks) {
            val fileCard = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = glassBox(colGlass, colCyan, 20f); setPadding(22, 18, 22, 18)
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 12, 0, 6) }
                setOnClickListener { ArtifactPreview.openWindow(this@MainActivity, block) { b -> pendingExportBlock = b; exportFileLauncher.launch(b.fileName) } }
            }
            val icon = when { block.is3D -> "🧊"; block.isInteractive -> "🌐"; else -> "📄" }
            fileCard.addView(TextView(this).apply { text = "$icon  ${block.fileName}"; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD; textSize = 14f; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
            fileCard.addView(TextView(this).apply { text = "Открыть →"; setTextColor(colCyan); textSize = 12f; typeface = Typeface.DEFAULT_BOLD })
            wrap.addView(fileCard)
        }

        if (imgPrompts.isNotEmpty()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 12, 0, 6) }
            imgPrompts.forEachIndexed { idx, p ->
                val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; layoutParams = LinearLayout.LayoutParams(320, 320).apply { setMargins(0, 0, 12, 0) }; setBackgroundColor(colIndigo) }
                row.addView(iv)
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val req = Request.Builder().url(ArtifactPreview.buildGenImageUrl(p, idx + 101)).build()
                        client.newCall(req).execute().use { r ->
                            val bytes = r.body?.bytes()
                            if (bytes != null) BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { bmp -> withContext(Dispatchers.Main) { iv.setImageBitmap(bmp) } }
                        }
                    } catch (_: Exception) {}
                }
            }
            wrap.addView(HorizontalScrollView(this).apply { addView(row) })
        }

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 8, 0, 0) }
        fun act(lbl: String, fn: () -> Unit) = TextView(this).apply { text = lbl; textSize = 11f; setTextColor(colMuted); setPadding(0, 4, 22, 4); setOnClickListener { fn() } }
        actions.addView(act("🔄 Заново") {
            val session = ChatStore.getChats(this).find { it.id == currentChatId } ?: return@act
            val prevUserIdx = (msgIndex - 1).coerceAtLeast(0)
            if (prevUserIdx < session.messages.length()) {
                val uTxt = session.messages.getJSONObject(prevUserIdx).getString("text")
                ChatStore.editMessageAndTrimAfter(this, currentChatId, prevUserIdx, uTxt)
                loadChat(currentChatId, prefs); askTwix(uTxt, prefs)
            }
        })
        actions.addView(act("Изменить") {
            val ed = EditText(this).apply { setText(cleanNoSave) }
            AlertDialog.Builder(this).setTitle("Изменить ответ").setView(ed).setPositiveButton("Сохранить") { _, _ ->
                ChatStore.updateSingleMessage(this, currentChatId, msgIndex, ed.text.toString()); loadChat(currentChatId, prefs)
            }.setNegativeButton("Отмена", null).show()
        })
        actions.addView(act("Копировать") { (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Twix", cleanNoSave)); Toast.makeText(this, "Скопировано", Toast.LENGTH_SHORT).show() })
        actions.addView(act("Поделиться") { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, cleanNoSave) }, "Поделиться")) })
        actions.addView(act("Удалить") { ChatStore.deleteMessage(this, currentChatId, msgIndex); loadChat(currentChatId, prefs) })

        wrap.addView(actions); messagesBox.addView(wrap); chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }
                private fun parseAndSaveKeys(rawInput: String, prefs: SharedPreferences): Pair<String, String> {
        val clean = rawInput.trim().replace("\\s+".toRegex(), "").replace("\"", "")
        var geminiKey = prefs.getString("api_key_gemini", "") ?: ""
        var rgKey = prefs.getString("api_key_rg", "") ?: ""

        val rgIdx = clean.indexOf("rgk-")
        val aqIdx = clean.indexOf("AQ.")

        when {
            aqIdx != -1 && rgIdx != -1 -> {
                if (aqIdx < rgIdx) {
                    geminiKey = clean.substring(aqIdx, rgIdx)
                    rgKey = clean.substring(rgIdx)
                } else {
                    rgKey = clean.substring(rgIdx, aqIdx)
                    geminiKey = clean.substring(aqIdx)
                }
            }
            clean.startsWith("AQ.") || clean.startsWith("AIza") -> {
                geminiKey = clean
                prefs.edit().putInt("provider_idx", 0).apply()
            }
            clean.startsWith("rgk-") -> {
                rgKey = clean
                prefs.edit().putInt("provider_idx", 1).apply()
            }
            clean.isNotEmpty() -> {
                val provIdx = prefs.getInt("provider_idx", 0)
                if (provIdx == 0) geminiKey = clean else rgKey = clean
            }
        }

        val activeKey = if (prefs.getInt("provider_idx", 0) == 0) {
            geminiKey.ifEmpty { rgKey }
        } else {
            rgKey.ifEmpty { geminiKey }
        }

        prefs.edit()
            .putString("api_key_gemini", geminiKey)
            .putString("api_key_rg", rgKey)
            .putString("api_key", activeKey)
            .apply()

        return Pair(geminiKey, rgKey)
    }

    private fun getActiveKey(prefs: SharedPreferences): String {
        val provIdx = prefs.getInt("provider_idx", 0)
        val gKey = prefs.getString("api_key_gemini", "") ?: ""
        val rKey = prefs.getString("api_key_rg", "") ?: ""
        val fallback = prefs.getString("api_key", "") ?: ""
        return when (provIdx) {
            0 -> gKey.ifEmpty { fallback }
            1 -> rKey.ifEmpty { fallback }
            else -> fallback
        }.trim()
    }

    private fun getBaseUrl(prefs: SharedPreferences, key: String): String {
        val provIdx = prefs.getInt("provider_idx", 0)
        return when {
            provIdx == 0 && key.startsWith("AQ.") ->
                "https://googleapis.com"
            provIdx == 0 ->
                "https://googleapis.com"
            provIdx == 1 || key.startsWith("rgk-") ->
                "https://rgrouter.ru"
            provIdx == 2 ->
                "https://openrouter.ai"
            else ->
                "https://groq.com"
        }
    }
    private fun fetchModelsFromApi(prefs: SharedPreferences, silent: Boolean = false) {
        val key = getActiveKey(prefs)
        if (key.isBlank()) {
            loadedModels.clear()
            loadedModels.add("Введи ключ в Настройках")
            modelAdapter.notifyDataSetChanged()
            return
        }

        if (key.startsWith("AQ.")) {
            loadedModels.clear()
            loadedModels.addAll(listOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash"))
            modelAdapter.notifyDataSetChanged()
            val savedModel = prefs.getString("selected_model", "")
            val selIdx = loadedModels.indexOf(savedModel).coerceAtLeast(0)
            modelSpinner.setSelection(selIdx)
            if (!silent) Toast.makeText(this, "Подключён Vertex AI Express (AQ...)", Toast.LENGTH_SHORT).show()
            return
        }

        val provIdx = prefs.getInt("provider_idx", 0)
        val baseUrl = getBaseUrl(prefs, key)
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val req = if (provIdx == 0 && key.startsWith("AIza")) {
                    Request.Builder().url("https://googleapis.com").build()
                } else {
                    Request.Builder().url("$baseUrl/models").addHeader("Authorization", "Bearer $key").build()
                }
                client.newCall(req).execute().use { r ->
                    val bodyStr = r.body?.string()?.trim() ?: ""
                    if (r.isSuccessful) {
                        val arr = if (bodyStr.startsWith("[")) JSONArray(bodyStr)
                        else JSONObject(bodyStr).optJSONArray("data") ?: JSONObject(bodyStr).optJSONArray("models") ?: JSONArray()
                        val list = mutableListOf<String>()
                        for (i in 0 until arr.length()) {
                            val item = arr.optJSONObject(i)
                            val id = (item?.optString("id")?.ifEmpty { item.optString("name") } ?: arr.optString(i)).removePrefix("models/")
                            if (id.isNotEmpty()) list.add(id)
                        }
                        val filtered = if ((provIdx == 1 || provIdx == 2) && list.any { it.contains("free") }) {
                            list.filter { it.contains("free") }
                        } else list

                        withContext(Dispatchers.Main) {
                            loadedModels.clear()
                            if (filtered.isEmpty()) loadedModels.add("Нет доступных моделей") else loadedModels.addAll(filtered)
                            modelAdapter.notifyDataSetChanged()
                            val savedModel = prefs.getString("selected_model", "")
                            val selIdx = loadedModels.indexOf(savedModel).coerceAtLeast(0)
                            if (loadedModels.isNotEmpty()) modelSpinner.setSelection(selIdx)
                            if (!silent) Toast.makeText(this@MainActivity, "Загружено моделей: ${filtered.size}", Toast.LENGTH_SHORT).show()
                        }
                    } else if (!silent) {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(this@MainActivity, "Код ${r.code}: ${bodyStr.take(120)}", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            } catch (e: Exception) {
                if (!silent) withContext(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity, "Сеть: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    private fun askTwix(prompt: String, prefs: SharedPreferences) {
        val key = getActiveKey(prefs)
        if (key.isBlank()) {
            Toast.makeText(this, "Введи API-ключ в Настройках", Toast.LENGTH_SHORT).show()
            return
        }
        val model = prefs.getString("selected_model", "")?.takeIf { it.isNotBlank() } ?: loadedModels.firstOrNull() ?: ""
        if (model.isBlank() || model.startsWith("Введи") || model.startsWith("Нет")) {
            Toast.makeText(this, "Нет активной модели по ключу", Toast.LENGTH_SHORT).show()
            return
        }

        val session = ChatStore.getChats(this).find { it.id == currentChatId }
        val proj = if (session?.projectId != null) ChatStore.getProjects(this).find { it.id == session.projectId } else null
        val pBlock = if (proj != null) "\nПРОЕКТ (${proj.name}):\n${proj.rules}\n" + proj.files.joinToString("\n") { "=== ${it.name} ===\n${it.content}" } + ChatStore.getProjectSharedHistory(this, proj.id, currentChatId) else ""
        val sys = VaultManager.systemPrompt + "\n" + VaultManager.readMemoryCompact(this) + pBlock

        val imgsB64 = pendingImagesB64.toList()
        val imgsPaths = pendingImagePaths.toList()
        val filesTxt = pendingFileTexts.joinToString("\n\n")
        val docsSnapshot = pendingDocs.toList()
        clearAttachment()

        val loaderView = PulseLoaderView(this).apply { layoutParams = LinearLayout.LayoutParams(-1, 84) }
        val streamTv = TextView(this).apply { setTextColor(colFrozen); textSize = 15f; setLineSpacing(6f, 1f); setPadding(0, 10, 24, 14); visibility = View.GONE }
        messagesBox.addView(loaderView)
        messagesBox.addView(streamTv)
        chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }

        val provIdx = prefs.getInt("provider_idx", 0)
        val isVertex = key.startsWith("AQ.")
        val baseUrl = getBaseUrl(prefs, key)
        val chatUrl = when {
            isVertex -> "$baseUrl/$model:streamGenerateContent?alt=sse&key=$key"
            provIdx == 0 && key.startsWith("AIza") -> "$baseUrl/chat/completions?key=$key"
            else -> "$baseUrl/chat/completions"
        }

        CoroutineScope(Dispatchers.IO).launch {
            val webCtx = if (WebSearch.needsSearch(prompt)) WebSearch.search(prompt) else ""
            val finalSys = if (webCtx.isNotEmpty()) "$sys\n\n$webCtx" else sys
            val fullAcc = StringBuilder()
            var errText = ""

            try {
                val payload = if (isVertex) {
                    val contents = JSONArray()
                    val hist = session?.messages ?: JSONArray()
                    for (h in (hist.length() - 7).coerceAtLeast(0) until hist.length() - 1) {
                        val item = hist.getJSONObject(h)
                        val role = if (item.getString("role") == "assistant") "model" else "user"
                        contents.put(JSONObject().put("role", role).put("parts", JSONArray().put(JSONObject().put("text", item.getString("text")))))
                    }
                    val uParts = JSONArray().put(JSONObject().put("text", if (filesTxt.isNotEmpty()) "$prompt\n\n$filesTxt" else prompt))
                    for (b64 in imgsB64) uParts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", b64)))
                    contents.put(JSONObject().put("role", "user").put("parts", uParts))

                    JSONObject()
                        .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", finalSys))))
                        .put("contents", contents)
                        .put("generationConfig", JSONObject().put("maxOutputTokens", 8192))
                } else {
                    val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", finalSys))
                    val hist = session?.messages ?: JSONArray()
                    for (h in (hist.length() - 7).coerceAtLeast(0) until hist.length() - 1) {
                        val item = hist.getJSONObject(h)
                        val cleanH = item.getString("text").replace("\u0000", "")
                        if (cleanH.isNotBlank()) msgs.put(JSONObject().put("role", item.getString("role")).put("content", cleanH))
                    }
                    val fullPrompt = if (filesTxt.isNotEmpty()) "$prompt\n\n$filesTxt" else prompt
                    val uContent: Any = if (imgsB64.isNotEmpty()) {
                        JSONArray().put(JSONObject().put("type", "text").put("text", fullPrompt)).apply {
                            for (b64 in imgsB64) put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$b64")))
                        }
                    } else fullPrompt
                    msgs.put(JSONObject().put("role", "user").put("content", uContent))
                    JSONObject().put("model", model).put("messages", msgs).put("stream", true).put("max_tokens", 8192).apply {
                        if (!useReasoning) put("reasoning_effort", "none")
                    }
                }

                val reqB = Request.Builder().url(chatUrl).post(payload.toString().toRequestBody("application/json".toMediaType()))
                if (!isVertex && !key.startsWith("AIza")) {
                    reqB.addHeader("Authorization", "Bearer $key")
                }

                client.newCall(reqB.build()).execute().use { r ->
                    if (!r.isSuccessful) {
                        errText = "Ошибка (${r.code}): ${r.body?.string()?.take(220)}"
                    } else {
                        val reader = r.body?.byteStream()?.bufferedReader()
                        var line: String?
                        while (reader?.readLine().also { line = it } != null) {
                            val l = line!!.trim()
                            if (!l.startsWith("data:")) continue
                            val dataStr = l.removePrefix("data:").trim()
                            if (dataStr == "[DONE]") break
                            try {
                                val json = JSONObject(dataStr)
                                val delta = if (isVertex) {
                                    json.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)?.optString("text", "") ?: ""
                                } else {
                                    json.getJSONArray("choices").getJSONObject(0).getJSONObject("delta").optString("content", "")
                                }
                                if (delta.isNotEmpty()) {
                                    fullAcc.append(delta)
                                    val previewNow = ArtifactPreview.stripTagsAndCode(VaultManager.cleanReply(fullAcc.toString()))
                                    withContext(Dispatchers.Main) {
                                        if (loaderView.visibility == View.VISIBLE) {
                                            loaderView.visibility = View.GONE
                                            streamTv.visibility = View.VISIBLE
                                        }
                                        streamTv.text = previewNow.ifEmpty { "Генерирую..." }
                                        chatScroll.fullScroll(View.FOCUS_DOWN)
                                    }
                                }
                            } catch (_: Exception) {}
                        }
                    }
                }
            } catch (e: Exception) {
                errText = "Сеть: ${e.message}"
            }

            withContext(Dispatchers.Main) {
                messagesBox.removeView(loaderView)
                messagesBox.removeView(streamTv)
                val finalAns = fullAcc.toString()
                if (finalAns.isNotEmpty()) {
                    ChatStore.appendMessage(this@MainActivity, currentChatId, "assistant", finalAns)
                    loadChat(currentChatId, prefs)
                    val saved = VaultManager.autoUpsertNode(this@MainActivity, finalAns, imgsPaths, docsSnapshot)
                    if (saved != null) Toast.makeText(this@MainActivity, saved, Toast.LENGTH_SHORT).show()
                } else {
                    ChatStore.appendMessage(this@MainActivity, currentChatId, "assistant", errText.ifEmpty { "Пустой ответ от модели." })
                    loadChat(currentChatId, prefs)
                }
            }
        }
    }
    private fun buildObs() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = glassBox(colGlass, colSapphire, 26f); setPadding(12, 12, 12, 12)
        graphView = GraphView(this@MainActivity).apply { layoutParams = LinearLayout.LayoutParams(-1, -1) }
        addView(graphView)
    }

    private fun buildSet(prefs: SharedPreferences) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = glassBox(colGlass, colSapphire, 26f); setPadding(24, 24, 24, 24)
        addView(TextView(this@MainActivity).apply { text = "Провайдер ИИ"; setTextColor(colMuted); textSize = 12f; setPadding(0, 0, 0, 8) })

        val keyEd = EditText(this@MainActivity).apply {
            hint = "Вставь ключ (AQ... или rgk-... или оба сразу)"
            setHintTextColor(colMuted)
            setTextColor(Color.WHITE)
            background = glassBox(colBg, colIndigo, 18f)
            setPadding(22, 18, 22, 18)
            setText(getActiveKey(prefs))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 14, 0, 0) }
        }

        val provSpin = Spinner(this@MainActivity).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, providers)
            setSelection(prefs.getInt("provider_idx", 0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    (v as? TextView)?.setTextColor(colFrozen)
                    prefs.edit().putInt("provider_idx", pos).apply()
                    val k = getActiveKey(prefs)
                    if (k.isNotEmpty()) {
                        keyEd.setText(k)
                        fetchModelsFromApi(prefs, silent = true)
                    }
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }

        addView(provSpin)
        addView(keyEd)
        addView(TextView(this@MainActivity).apply {
            text = "Сохранить ключ и загрузить модели"
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(colBg)
            background = glassBox(colFrozen, colFrozen, 18f)
            setPadding(0, 18, 0, 18)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 16, 0, 16) }
            setOnClickListener {
                val (gKey, rKey) = parseAndSaveKeys(keyEd.text.toString(), prefs)
                provSpin.setSelection(prefs.getInt("provider_idx", 0))
                keyEd.setText(getActiveKey(prefs))
                val msg = when {
                    gKey.isNotEmpty() && rKey.isNotEmpty() -> "Оба ключа сохранены (Gemini + RGRouter)"
                    gKey.isNotEmpty() -> "Ключ Gemini сохранён"
                    rKey.isNotEmpty() -> "Ключ RGRouter сохранён"
                    else -> "Ключ пустой"
                }
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                fetchModelsFromApi(prefs, silent = false)
            }
        })
        addView(TextView(this@MainActivity).apply {
            text = "Запустить портал поверх окон"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = glassBox(colSapphire, colCyan, 18f)
            setPadding(0, 18, 0, 18)
            setOnClickListener {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 101)
                } else {
                    launchPortalSafely()
                }
            }
        })
    }

    private fun launchPortalSafely() {
        if (!Settings.canDrawOverlays(this)) startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        else startForegroundService(Intent(this, OverlayService::class.java))
    }

    private fun refreshObsidian() { if (::graphView.isInitialized) graphView.reload() }
    private fun glassBox(fill: Int, strokeCol: Int, radius: Float) = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = radius; setColor(fill); setStroke(2, strokeCol) }
}

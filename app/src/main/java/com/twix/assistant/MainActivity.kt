package com.twix.assistant

import android.app.AlertDialog
import android.content.*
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

    private val models = listOf(
        "rg-nvidia-nemotron-3.5-super-vl-free",
        "rg-nvidia-nemotron-3-ultra-550b-a55b-free",
        "rg-google-gemma-4-31b-it-free",
        "rg-openrouter-free"
    )
    private val bgMain = Color.parseColor("#121316")
    private val bgSurface = Color.parseColor("#1E2025")
    private val bgUserBubble = Color.parseColor("#2A2D34")
    private val accentGreen = Color.parseColor("#4ADE80")
    private val textMuted = Color.parseColor("#8E929B")

    private lateinit var drawer: DrawerLayout
    private lateinit var drawerContent: LinearLayout
    private lateinit var messagesBox: LinearLayout
    private lateinit var chatScroll: ScrollView
    private lateinit var graphView: GraphView
    private lateinit var attachBadge: TextView
    private lateinit var headerTitle: TextView

    private var currentChatId = ""
    private var activeProjectForFile: String? = null
    private val pendingImagesB64 = mutableListOf<String>()
    private val pendingImagePaths = mutableListOf<String>()
    private val pendingFileTexts = mutableListOf<String>()
    private val pendingDocs = mutableListOf<VaultManager.AttachedDoc>()
    private val pendingAttachNames = mutableListOf<String>()
    private var lastUserImagePaths = emptyList<String>()

    private val client = OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    private val pickAttachments = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            if (activeProjectForFile != null) {
                for (uri in uris) {
                    val name = getFileName(uri)
                    val txt = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                    ChatStore.addFileToProject(this, activeProjectForFile!!, name, txt)
                }
                Toast.makeText(this, "Добавлено файлов: " + uris.size, Toast.LENGTH_SHORT).show()
                openProjectDialog(ChatStore.getProjects(this).first { it.id == activeProjectForFile })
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
                    attachBadge.text = "Прикреплено (" + pendingAttachNames.size + "): " + pendingAttachNames.joinToString(", ") + "  ✕"
                    attachBadge.visibility = View.VISIBLE
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("twix_prefs", MODE_PRIVATE)
        drawer = DrawerLayout(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bgMain); setPadding(28, 32, 28, 20) }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, 16) }
        val menuBtn = TextView(this).apply { text = "☰"; setTextColor(Color.WHITE); textSize = 22f; setPadding(4, 4, 24, 4); setOnClickListener { refreshDrawer(); drawer.openDrawer(Gravity.START) } }
        headerTitle = TextView(this).apply { text = "Твикс"; setTextColor(Color.WHITE); textSize = 18f; typeface = Typeface.DEFAULT_BOLD; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, models)
            setSelection(prefs.getInt("model_index", 0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { (v as? TextView)?.apply { setTextColor(accentGreen); textSize = 12f }; prefs.edit().putInt("model_index", pos).apply() }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        top.addView(menuBtn); top.addView(headerTitle); top.addView(spinner); root.addView(top)
        val frame = FrameLayout(this).apply { layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) }
        val tChat = buildChat(prefs); val tObs = buildObs(); val tSet = buildSet(prefs)
        tObs.visibility = View.GONE; tSet.visibility = View.GONE
        frame.addView(tChat); frame.addView(tObs); frame.addView(tSet); root.addView(frame)
        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 14, 0, 0) }
        fun navBtn(txt: String, idx: Int) = TextView(this).apply {
            text = txt; gravity = Gravity.CENTER; textSize = 13f; setTextColor(Color.WHITE); background = roundBox(bgSurface, 24f)
            setPadding(0, 20, 0, 20); layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(8, 0, 8, 0) }
            setOnClickListener { tChat.visibility = if (idx == 0) View.VISIBLE else View.GONE; tObs.visibility = if (idx == 1) View.VISIBLE else View.GONE; tSet.visibility = if (idx == 2) View.VISIBLE else View.GONE; if (idx == 1) refreshObsidian() }
        }
        nav.addView(navBtn("Чат", 0)); nav.addView(navBtn("Obsidian", 1)); nav.addView(navBtn("Настройки", 2))
        root.addView(nav)
        val sideScroll = ScrollView(this).apply { setBackgroundColor(bgSurface); layoutParams = DrawerLayout.LayoutParams(680, -1, Gravity.START) }
        drawerContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(28, 44, 28, 28) }
        sideScroll.addView(drawerContent); drawer.addView(root); drawer.addView(sideScroll)
        setContentView(drawer)
        val chats = ChatStore.getChats(this)
        val first = if (chats.isEmpty()) ChatStore.createChat(this, null) else chats.first()
        loadChat(first.id, prefs)
    }
    private fun refreshDrawer() {
        val prefs = getSharedPreferences("twix_prefs", MODE_PRIVATE)
        drawerContent.removeAllViews()
        drawerContent.addView(TextView(this).apply { text = "+ Новый чат"; setTextColor(bgMain); typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER; background = roundBox(accentGreen, 20f); setPadding(0, 20, 0, 20); setOnClickListener { val c = ChatStore.createChat(this@MainActivity, null); loadChat(c.id, prefs); drawer.closeDrawer(Gravity.START) } })
        drawerContent.addView(TextView(this).apply { text = "+ Новый проект"; setTextColor(Color.WHITE); gravity = Gravity.CENTER; background = roundBox(bgUserBubble, 20f); setPadding(0, 20, 0, 20); layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 14, 0, 24) }; setOnClickListener { showCreateProjectDialog(prefs) } })
        drawerContent.addView(TextView(this).apply { text = "ПРОЕКТЫ"; setTextColor(textMuted); textSize = 12f; setPadding(0, 8, 0, 10) })
        for (p in ChatStore.getProjects(this)) drawerContent.addView(TextView(this).apply { text = "📁 " + p.name + " (" + p.files.size + " ф.)"; setTextColor(Color.WHITE); textSize = 15f; setPadding(12, 16, 12, 16); setOnClickListener { drawer.closeDrawer(Gravity.START); openProjectDialog(p) } })
        drawerContent.addView(TextView(this).apply { text = "ЧАТЫ"; setTextColor(textMuted); textSize = 12f; setPadding(0, 24, 0, 10) })
        val projectsMap = ChatStore.getProjects(this).associateBy { it.id }
        for (c in ChatStore.getChats(this)) {
            val pName = if (c.projectId != null) projectsMap[c.projectId]?.name else null
            val tag = if (pName != null) "[$pName] " else ""
            drawerContent.addView(TextView(this).apply { text = "💬 " + tag + c.title; setTextColor(if (c.id == currentChatId) accentGreen else Color.WHITE); textSize = 14f; setPadding(12, 14, 12, 14); setOnClickListener { loadChat(c.id, prefs); drawer.closeDrawer(Gravity.START) } })
        }
    }

    private fun showCreateProjectDialog(prefs: SharedPreferences) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 24, 40, 10) }
        val nameEd = EditText(this).apply { hint = "Название проекта" }
        val rulesEd = EditText(this).apply { hint = "Системный промпт проекта"; minLines = 3 }
        box.addView(nameEd); box.addView(rulesEd)
        AlertDialog.Builder(this).setTitle("Новый проект").setView(box).setPositiveButton("Создать") { _, _ ->
            val n = nameEd.text.toString().trim().ifEmpty { "Проект" }
            val p = ChatStore.addProject(this, n, rulesEd.text.toString().trim())
            val c = ChatStore.createChat(this, p.id, "Чат: " + n)
            loadChat(c.id, prefs); drawer.closeDrawer(Gravity.START)
        }.setNegativeButton("Отмена", null).show()
    }

    private fun openProjectDialog(proj: ChatStore.Project) {
        val prefs = getSharedPreferences("twix_prefs", MODE_PRIVATE)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 10) }
        val rulesEd = EditText(this).apply { setText(proj.rules); minLines = 3 }
        val filesTv = TextView(this).apply { text = if (proj.files.isEmpty()) "Файлов нет." else proj.files.joinToString("\n") { "• " + it.name }; setPadding(0, 16, 0, 16) }
        val addFileBtn = Button(this).apply { text = "📎 Добавить файлы"; setOnClickListener { activeProjectForFile = proj.id; pickAttachments.launch(arrayOf("text/*", "application/*")) } }
        val newChatBtn = Button(this).apply { text = "+ Новый чат в проекте"; setOnClickListener { ChatStore.updateProject(this@MainActivity, proj.id, rulesEd.text.toString()); val c = ChatStore.createChat(this@MainActivity, proj.id, "Чат: " + proj.name); loadChat(c.id, prefs) } }
        box.addView(rulesEd); box.addView(filesTv); box.addView(addFileBtn); box.addView(newChatBtn)
        AlertDialog.Builder(this).setTitle("Проект: " + proj.name).setView(box).setPositiveButton("Сохранить") { _, _ -> ChatStore.updateProject(this, proj.id, rulesEd.text.toString()) }.setNegativeButton("Закрыть", null).show()
    }
    private fun loadChat(chatId: String, prefs: SharedPreferences) {
        currentChatId = chatId; messagesBox.removeAllViews(); lastUserImagePaths = emptyList()
        val session = ChatStore.getChats(this).find { it.id == chatId } ?: return
        val proj = if (session.projectId != null) ChatStore.getProjects(this).find { it.id == session.projectId } else null
        headerTitle.text = if (proj != null) "📁 " + proj.name else session.title
        for (i in 0 until session.messages.length()) {
            val m = session.messages.getJSONObject(i)
            val imgsArr = m.optJSONArray("images")
            val imgs = mutableListOf<String>()
            if (imgsArr != null) for (j in 0 until imgsArr.length()) imgs.add(imgsArr.getString(j))
            if (m.getString("role") == "user") { lastUserImagePaths = imgs; addUserBubble(m.getString("text"), imgs) }
            else addBotBubble(m.getString("text"), prefs)
        }
    }

    private fun buildChat(prefs: SharedPreferences) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        chatScroll = ScrollView(this@MainActivity).apply { layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) }
        messagesBox = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(4, 8, 4, 16) }
        chatScroll.addView(messagesBox); addView(chatScroll)
        attachBadge = TextView(this@MainActivity).apply { visibility = View.GONE; setTextColor(accentGreen); textSize = 12f; setPadding(16, 6, 16, 6); setOnClickListener { clearAttachment() } }
        addView(attachBadge)
        val capsule = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = roundBox(bgSurface, 44f); setPadding(20, 10, 14, 10) }
        val attachBtn = TextView(this@MainActivity).apply { text = "📎"; textSize = 20f; setPadding(8, 8, 16, 8); setOnClickListener { activeProjectForFile = null; pickAttachments.launch(arrayOf("image/*", "text/*", "application/*")) } }
        val input = EditText(this@MainActivity).apply { hint = "Напишите Твиксу..."; setHintTextColor(textMuted); setTextColor(Color.WHITE); background = null; textSize = 15f; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        val sendBtn = TextView(this@MainActivity).apply {
            text = "↑"; textSize = 18f; typeface = Typeface.DEFAULT_BOLD; setTextColor(bgMain); gravity = Gravity.CENTER; background = roundBox(Color.WHITE, 36f); layoutParams = LinearLayout.LayoutParams(72, 72)
            setOnClickListener {
                val q = input.text.toString().trim()
                if (q.isNotEmpty() || pendingAttachNames.isNotEmpty()) {
                    val nonImg = pendingAttachNames.drop(pendingImagePaths.size)
                    val head = if (nonImg.isNotEmpty()) "📎 " + nonImg.joinToString(", ") + "\n" else ""
                    val label = (head + q).trim(); val imgs = pendingImagePaths.toList(); lastUserImagePaths = imgs
                    addUserBubble(label, imgs); ChatStore.appendMessage(this@MainActivity, currentChatId, "user", label, imgs); input.setText("")
                    askTwix(q.ifEmpty { "Посмотри эти файлы или картинки" }, prefs)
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

    private fun addUserBubble(text: String, imagePaths: List<String> = emptyList()) {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END; setPadding(64, 8, 0, 8) }
        val bubble = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = roundBox(bgUserBubble, 32f); setPadding(24, 20, 24, 20) }
        if (imagePaths.isNotEmpty()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 0, 0, if (text.isNotEmpty()) 12 else 0) }
            for (path in imagePaths) BitmapFactory.decodeFile(path)?.let { bmp -> row.addView(ImageView(this).apply { setImageBitmap(bmp); scaleType = ImageView.ScaleType.CENTER_CROP; layoutParams = LinearLayout.LayoutParams(220, 220).apply { setMargins(0, 0, 12, 0) } }) }
            bubble.addView(HorizontalScrollView(this).apply { addView(row) })
        }
        if (text.isNotEmpty()) bubble.addView(TextView(this).apply { this.text = text; setTextColor(Color.WHITE); textSize = 15f })
        wrap.addView(bubble); messagesBox.addView(wrap); chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }
         private fun addBotBubble(rawReply: String, prefs: SharedPreferences) {
        val cleanText = VaultManager.cleanReply(rawReply)
        val codeBlock = ArtifactPreview.extractCodeBlock(cleanText)
        val textWithoutCode = if (codeBlock != null) {
               cleanText.replace(Regex("```[a-zA-Z0-9_-]*\\s*\\n.*?```", RegexOption.DOT_MATCHES_ALL), "").trim()
        } else cleanText

        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 10, 24, 16) }
        if (textWithoutCode.isNotEmpty()) {
            wrap.addView(TextView(this).apply { text = textWithoutCode; setTextColor(Color.parseColor("#ECECF1")); textSize = 15f; setLineSpacing(6f, 1f) })
        }

        if (codeBlock != null && codeBlock.isInteractive) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundBox(bgSurface, 24f)
                setPadding(14, 14, 14, 14)
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 12, 0, 8) }
            }
            card.addView(ArtifactPreview.createConfiguredWebView(this, codeBlock.code, 720))
            wrap.addView(card)
        }

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 10, 0, 0) }
        actions.addView(TextView(this).apply { text = "Копировать"; textSize = 12f; setTextColor(textMuted); setPadding(0, 6, 28, 6); setOnClickListener { (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Twix", cleanText)); Toast.makeText(this@MainActivity, "Скопировано", Toast.LENGTH_SHORT).show() } })
        if (codeBlock != null) {
            actions.addView(TextView(this).apply {
                text = if (codeBlock.isInteractive) "⛶ На весь экран / Код" else "📄 Открыть файл (.${codeBlock.lang})"
                textSize = 12f; typeface = Typeface.DEFAULT_BOLD; setTextColor(accentGreen); setPadding(0, 6, 24, 6)
                setOnClickListener { ArtifactPreview.openFullscreenDialog(this@MainActivity, codeBlock) }
            })
        }
        wrap.addView(actions); messagesBox.addView(wrap); chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

        private fun askTwix(prompt: String, prefs: SharedPreferences) {
        val key = prefs.getString("api_key", "") ?: ""; val url = String(Base64.decode("aHR0cHM6Ly9yZ3JvdXRlci5ydS92MS9jaGF0L2NvbXBsZXRpb25z", Base64.DEFAULT))
        val session = ChatStore.getChats(this).find { it.id == currentChatId }
        val proj = if (session?.projectId != null) ChatStore.getProjects(this).find { it.id == session.projectId } else null
        val pBlock = if (proj != null) "\n\nПРОЕКТ (" + proj.name + "):\n" + proj.rules + "\n" + proj.files.joinToString("\n") { "=== " + it.name + " ===\n" + it.content } else ""
        val sys = VaultManager.systemPrompt + "\n\nПАМЯТЬ:\n" + VaultManager.readMemory(this) + pBlock
        val start = prefs.getInt("model_index", 0)
        val imgsB64 = pendingImagesB64.toList(); val imgsPaths = pendingImagePaths.toList(); val filesTxt = pendingFileTexts.joinToString("\n\n"); val docsSnapshot = pendingDocs.toList()
        clearAttachment()
        CoroutineScope(Dispatchers.IO).launch {
            val webContext = if (WebSearch.needsSearch(prompt)) WebSearch.search(prompt) else ""
            val finalSys = if (webContext.isNotEmpty()) "$sys\n\n$webContext" else sys
            var ans: String? = null
            for (i in models.indices) {
                val m = models[(start + i) % models.size]
                try {
                    val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", finalSys))
                    val hist = session?.messages ?: JSONArray()
                    for (h in (hist.length() - 10).coerceAtLeast(0) until hist.length() - 1) msgs.put(JSONObject().put("role", hist.getJSONObject(h).getString("role")).put("content", hist.getJSONObject(h).getString("text")))
                    val fullPrompt = if (filesTxt.isNotEmpty()) prompt + "\n\n" + filesTxt else prompt
                    val uContent: Any = if (imgsB64.isNotEmpty()) JSONArray().put(JSONObject().put("type", "text").put("text", fullPrompt)).apply { for (b64 in imgsB64) put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64," + b64))) } else fullPrompt
                    msgs.put(JSONObject().put("role", "user").put("content", uContent))
                    val req = Request.Builder().url(url).addHeader("Authorization", "Bearer " + key).post(JSONObject().put("model", m).put("messages", msgs).toString().toRequestBody("application/json".toMediaType())).build()
                    client.newCall(req).execute().use { r -> if (r.isSuccessful) ans = JSONObject(r.body?.string() ?: "").getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content") }
                    if (ans != null) break
                } catch (_: Exception) {}
            }
            withContext(Dispatchers.Main) {
                if (ans != null) {
                    ChatStore.appendMessage(this@MainActivity, currentChatId, "assistant", ans!!)
                    addBotBubble(ans!!, prefs)
                    val saved = VaultManager.autoUpsertNode(this@MainActivity, ans!!, imgsPaths, docsSnapshot)
                    if (saved != null) Toast.makeText(this@MainActivity, saved, Toast.LENGTH_SHORT).show()
                } else addBotBubble("Ошибка связи с моделью.", prefs)
            }
        }
    }


    private fun buildObs() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = roundBox(bgSurface, 28f); setPadding(16, 16, 16, 16)
        graphView = GraphView(this@MainActivity).apply { layoutParams = LinearLayout.LayoutParams(-1, -1) }
        addView(graphView)
    }

    private fun buildSet(prefs: SharedPreferences) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = roundBox(bgSurface, 28f); setPadding(24, 24, 24, 24)
        val keyEd = EditText(this@MainActivity).apply { hint = "API-ключ RGRouter"; setHintTextColor(textMuted); setTextColor(Color.WHITE); background = roundBox(bgMain, 20f); setPadding(24, 20, 24, 20); setText(prefs.getString("api_key", "")) }
        addView(keyEd)
        addView(TextView(this@MainActivity).apply { text = "Сохранить ключ"; gravity = Gravity.CENTER; setTextColor(bgMain); background = roundBox(accentGreen, 20f); setPadding(0, 20, 0, 20); layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 16, 0, 16) }; setOnClickListener { prefs.edit().putString("api_key", keyEd.text.toString().trim()).apply(); Toast.makeText(this@MainActivity, "Сохранено", Toast.LENGTH_SHORT).show() } })
        addView(TextView(this@MainActivity).apply { text = "Запустить кружочек поверх окон"; gravity = Gravity.CENTER; setTextColor(Color.WHITE); background = roundBox(bgUserBubble, 20f); setPadding(0, 20, 0, 20); setOnClickListener { if (!Settings.canDrawOverlays(this@MainActivity)) startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName))) else startForegroundService(Intent(this@MainActivity, OverlayService::class.java)) } })
    }

    private fun refreshObsidian() { if (::graphView.isInitialized) graphView.reload() }
    private fun roundBox(fill: Int, radius: Float) = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = radius; setColor(fill) }
}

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
    private lateinit var obsList: TextView
    private lateinit var attachBadge: TextView
    private lateinit var headerTitle: TextView

    private var currentChatId: String = ""
    private var activeProjectForFile: String? = null
    private var pendingImageB64: String? = null
    private var pendingFileText: String? = null
    private var pendingAttachName: String? = null

    private val client = OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            getSharedPreferences("twix_prefs", MODE_PRIVATE).edit().putString("obsidian_uri", uri.toString()).apply()
            refreshObsidian()
        }
    }

    private val pickAttachment = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            if (activeProjectForFile != null) {
                val name = getFileName(uri)
                val txt = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                ChatStore.addFileToProject(this, activeProjectForFile!!, name, txt)
                Toast.makeText(this, "Файл $name добавлен в проект", Toast.LENGTH_SHORT).show()
                openProjectDialog(ChatStore.getProjects(this).first { it.id == activeProjectForFile })
                activeProjectForFile = null
            } else handleAttachment(uri)
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("twix_prefs", MODE_PRIVATE)

        drawer = DrawerLayout(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bgMain); setPadding(28, 32, 28, 20) }

        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, 16) }
        val menuBtn = TextView(this).apply {
            text = "☰"; setTextColor(Color.WHITE); textSize = 22f; setPadding(4, 4, 24, 4)
            setOnClickListener { refreshDrawer(); drawer.openDrawer(Gravity.START) }
        }
        headerTitle = TextView(this).apply {
            text = "Твикс"; setTextColor(Color.WHITE); textSize = 18f; typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, models)
            setSelection(prefs.getInt("model_index", 0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    (v as? TextView)?.apply { setTextColor(accentGreen); textSize = 12f }
                    prefs.edit().putInt("model_index", pos).apply()
                }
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
            setOnClickListener {
                tChat.visibility = if (idx == 0) View.VISIBLE else View.GONE
                tObs.visibility = if (idx == 1) View.VISIBLE else View.GONE
                tSet.visibility = if (idx == 2) View.VISIBLE else View.GONE
                if (idx == 1) refreshObsidian()
            }
        }
        nav.addView(navBtn("Чат", 0)); nav.addView(navBtn("Obsidian", 1)); nav.addView(navBtn("Настройки", 2))
        root.addView(nav)

        val sideScroll = ScrollView(this).apply {
            setBackgroundColor(bgSurface)
            layoutParams = DrawerLayout.LayoutParams(680, -1, Gravity.START)
        }
        drawerContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(28, 44, 28, 28) }
        sideScroll.addView(drawerContent)

        drawer.addView(root); drawer.addView(sideScroll)
        setContentView(drawer)

        val chats = ChatStore.getChats(this)
        val first = if (chats.isEmpty()) ChatStore.createChat(this, null) else chats.first()
        loadChat(first.id, prefs)
    }

    private fun refreshDrawer() {
        val prefs = getSharedPreferences("twix_prefs", MODE_PRIVATE)
        drawerContent.removeAllViews()

        drawerContent.addView(TextView(this).apply {
            text = "+ Новый чат"; setTextColor(bgMain); typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            background = roundBox(accentGreen, 20f); setPadding(0, 20, 0, 20)
            setOnClickListener {
                val c = ChatStore.createChat(this@MainActivity, null)
                loadChat(c.id, prefs); drawer.closeDrawer(Gravity.START)
            }
        })

        drawerContent.addView(TextView(this).apply {
            text = "+ Новый проект"; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            background = roundBox(bgUserBubble, 20f); setPadding(0, 20, 0, 20)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 14, 0, 24) }
            setOnClickListener { showCreateProjectDialog(prefs) }
        })

        drawerContent.addView(TextView(this).apply { text = "ПРОЕКТЫ"; setTextColor(textMuted); textSize = 12f; setPadding(0, 8, 0, 10) })
        for (p in ChatStore.getProjects(this)) {
            drawerContent.addView(TextView(this).apply {
                text = "📁 ${p.name} (${p.files.size} ф.)"; setTextColor(Color.WHITE); textSize = 15f; setPadding(12, 16, 12, 16)
                setOnClickListener { drawer.closeDrawer(Gravity.START); openProjectDialog(p) }
            })
        }

        drawerContent.addView(TextView(this).apply { text = "ЧАТЫ"; setTextColor(textMuted); textSize = 12f; setPadding(0, 24, 0, 10) })
        val projectsMap = ChatStore.getProjects(this).associateBy { it.id }
        for (c in ChatStore.getChats(this)) {
            val tag = c.projectId?.let { projectsMap[it]?.name }?.let { "[$it] " } ?: ""
            drawerContent.addView(TextView(this).apply {
                text = "💬 $tag${c.title}"; setTextColor(if (c.id == currentChatId) accentGreen else Color.WHITE)
                textSize = 14f; setPadding(12, 14, 12, 14)
                setOnClickListener { loadChat(c.id, prefs); drawer.closeDrawer(Gravity.START) }
            })
        }
    }
    private fun showCreateProjectDialog(prefs: SharedPreferences) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 24, 40, 10) }
        val nameEd = EditText(this).apply { hint = "Название проекта (напр. Игра Godot)" }
        val rulesEd = EditText(this).apply { hint = "Системный промпт проекта (правила, стиль, задачи)"; minLines = 3 }
        box.addView(nameEd); box.addView(rulesEd)
        AlertDialog.Builder(this).setTitle("Новый проект").setView(box)
            .setPositiveButton("Создать") { _, _ ->
                val n = nameEd.text.toString().trim().ifEmpty { "Проект" }
                val p = ChatStore.addProject(this, n, rulesEd.text.toString().trim())
                val c = ChatStore.createChat(this, p.id, "Чат: $n")
                loadChat(c.id, prefs); drawer.closeDrawer(Gravity.START)
            }.setNegativeButton("Отмена", null).show()
    }

    private fun openProjectDialog(proj: ChatStore.Project) {
        val prefs = getSharedPreferences("twix_prefs", MODE_PRIVATE)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 10) }
        val rulesEd = EditText(this).apply { setText(proj.rules); hint = "Системная инструкция проекта"; minLines = 3 }
        val filesTv = TextView(this).apply {
            text = if (proj.files.isEmpty()) "Файлов в проекте пока нет."
            else "Файлы проекта:\n" + proj.files.joinToString("\n") { "• ${it.name}" }
            setPadding(0, 16, 0, 16)
        }
        val addFileBtn = Button(this).apply {
            text = "📎 Добавить файл в проект"
            setOnClickListener { activeProjectForFile = proj.id; pickAttachment.launch(arrayOf("text/*", "application/*")) }
        }
        val newChatBtn = Button(this).apply {
            text = "+ Новый чат в этом проекте"
            setOnClickListener {
                ChatStore.updateProject(this@MainActivity, proj.id, rulesEd.text.toString())
                val c = ChatStore.createChat(this@MainActivity, proj.id, "Чат: ${proj.name}")
                loadChat(c.id, prefs)
            }
        }
        box.addView(rulesEd); box.addView(filesTv); box.addView(addFileBtn); box.addView(newChatBtn)
        AlertDialog.Builder(this).setTitle("Проект: ${proj.name}").setView(box)
            .setPositiveButton("Сохранить правила") { _, _ ->
                ChatStore.updateProject(this, proj.id, rulesEd.text.toString())
            }.setNegativeButton("Закрыть", null).show()
    }

    private fun loadChat(chatId: String, prefs: SharedPreferences) {
        currentChatId = chatId
        messagesBox.removeAllViews()
        val session = ChatStore.getChats(this).find { it.id == chatId } ?: return
        val proj = session.projectId?.let { pid -> ChatStore.getProjects(this).find { it.id == pid } }
        headerTitle.text = if (proj != null) "📁 ${proj.name}" else session.title

        for (i in 0 until session.messages.length()) {
            val m = session.messages.getJSONObject(i)
            if (m.getString("role") == "user") addUserBubble(m.getString("text"))
            else addBotBubble(m.getString("text"), prefs)
        }
    }

    private fun buildChat(prefs: SharedPreferences) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        chatScroll = ScrollView(this@MainActivity).apply { layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) }
        messagesBox = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(4, 8, 4, 16) }
        chatScroll.addView(messagesBox); addView(chatScroll)

        attachBadge = TextView(this@MainActivity).apply {
            visibility = View.GONE; setTextColor(accentGreen); textSize = 12f; setPadding(16, 6, 16, 6)
            setOnClickListener { clearAttachment() }
        }
        addView(attachBadge)

        val capsule = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = roundBox(bgSurface, 44f); setPadding(20, 10, 14, 10)
        }
        val attachBtn = TextView(this@MainActivity).apply {
            text = "📎"; textSize = 20f; setPadding(8, 8, 16, 8)
            setOnClickListener { activeProjectForFile = null; pickAttachment.launch(arrayOf("image/*", "text/*", "application/*")) }
        }
        val input = EditText(this@MainActivity).apply {
            hint = "Напишите Твиксу..."; setHintTextColor(textMuted); setTextColor(Color.WHITE)
            background = null; textSize = 15f; layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val sendBtn = TextView(this@MainActivity).apply {
            text = "↑"; textSize = 18f; typeface = Typeface.DEFAULT_BOLD; setTextColor(bgMain)
            gravity = Gravity.CENTER; background = roundBox(Color.WHITE, 36f); layoutParams = LinearLayout.LayoutParams(72, 72)
            setOnClickListener {
                val q = input.text.toString().trim()
                if (q.isNotEmpty() || pendingAttachName != null) {
                    val label = if (pendingAttachName != null) "📎 $pendingAttachName\n$q".trim() else q
                    addUserBubble(label)
                    ChatStore.appendMessage(this@MainActivity, currentChatId, "user", label)
                    input.setText("")
                    askTwix(q.ifEmpty { "Посмотри этот файл или картинку" }, prefs)
                }
            }
        }
        capsule.addView(attachBtn); capsule.addView(input); capsule.addView(sendBtn); addView(capsule)
    }
    private fun getFileName(uri: Uri): String {
        var name = "Файл"
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) { val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME); if (idx >= 0) name = c.getString(idx) }
        }
        return name
    }

    private fun handleAttachment(uri: Uri) {
        val mime = contentResolver.getType(uri) ?: ""; val name = getFileName(uri)
        clearAttachment(); pendingAttachName = name
        if (mime.startsWith("image/")) {
            contentResolver.openInputStream(uri)?.use { s ->
                val out = ByteArrayOutputStream(); BitmapFactory.decodeStream(s).compress(Bitmap.CompressFormat.JPEG, 82, out)
                pendingImageB64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            }
        } else pendingFileText = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText().take(12000) }
        attachBadge.text = "Прикреплено: $name  ✕"; attachBadge.visibility = View.VISIBLE
    }

    private fun clearAttachment() { pendingImageB64 = null; pendingFileText = null; pendingAttachName = null; attachBadge.visibility = View.GONE }

    private fun addUserBubble(text: String) {
        val wrap = LinearLayout(this).apply { gravity = Gravity.END; setPadding(64, 8, 0, 8) }
        val tv = TextView(this).apply { this.text = text; setTextColor(Color.WHITE); textSize = 15f; background = roundBox(bgUserBubble, 32f); setPadding(28, 20, 28, 20) }
        wrap.addView(tv); messagesBox.addView(wrap); chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun addBotBubble(rawReply: String, prefs: SharedPreferences) {
        val cleanText = VaultManager.cleanReply(rawReply)
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 10, 36, 14) }
        val tv = TextView(this).apply { text = cleanText; setTextColor(Color.parseColor("#ECECF1")); textSize = 15f; setLineSpacing(6f, 1f) }
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 12, 0, 0) }
        actions.addView(TextView(this).apply {
            text = "Копировать"; textSize = 12f; setTextColor(textMuted); setPadding(0, 6, 28, 6)
            setOnClickListener { (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Twix", cleanText)); Toast.makeText(this@MainActivity, "Скопировано", Toast.LENGTH_SHORT).show() }
        })
        actions.addView(TextView(this).apply {
            text = "+ В Obsidian"; textSize = 12f; setTextColor(accentGreen); setPadding(0, 6, 24, 6)
            setOnClickListener {
                val u = prefs.getString("obsidian_uri", null)
                if (u != null) { Toast.makeText(this@MainActivity, VaultManager.saveSmartCard(this@MainActivity, u, rawReply), Toast.LENGTH_LONG).show(); refreshObsidian() }
                else Toast.makeText(this@MainActivity, "Сначала выбери папку во вкладке Obsidian", Toast.LENGTH_SHORT).show()
            }
        })
        wrap.addView(tv); wrap.addView(actions); messagesBox.addView(wrap); chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun askTwix(prompt: String, prefs: SharedPreferences) {
        val key = prefs.getString("api_key", "") ?: ""; val url = String(Base64.decode("aHR0cHM6Ly9yZ3JvdXRlci5ydS92MS9jaGF0L2NvbXBsZXRpb25z", Base64.DEFAULT))
        val session = ChatStore.getChats(this).find { it.id == currentChatId }
        val proj = session?.projectId?.let { pid -> ChatStore.getProjects(this).find { it.id == pid } }
        val pBlock = if (proj != null) "\n\nПРОЕКТ (${proj.name}):\n${proj.rules}\n" + proj.files.joinToString("\n") { "=== ${it.name} ===\n${it.content}" } else ""
        val sys = "${VaultManager.systemPrompt}\n\nПАМЯТЬ:\n${VaultManager.readMemory(this, prefs.getString("obsidian_uri", null))}$pBlock"
        val start = prefs.getInt("model_index", 0); val imgB64 = pendingImageB64; val fileTxt = pendingFileText; val fName = pendingAttachName; clearAttachment()

        CoroutineScope(Dispatchers.IO).launch {
            var ans: String? = null
            for (i in models.indices) {
                val m = models[(start + i) % models.size]
                try {
                    val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", sys))
                    val hist = session?.messages ?: JSONArray()
                    for (h in (hist.length() - 10).coerceAtLeast(0) until hist.length() - 1) msgs.put(JSONObject().put("role", hist.getJSONObject(h).getString("role")).put("content", hist.getJSONObject(h).getString("text")))
                    val uContent: Any = if (imgB64 != null) JSONArray().put(JSONObject().put("type", "text").put("text", prompt)).put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$imgB64")))
                    else if (fileTxt != null) "$prompt\n\nФайл ($fName):\n$fileTxt" else prompt
                    msgs.put(JSONObject().put("role", "user").put("content", uContent))
                    val req = Request.Builder().url(url).addHeader("Authorization", "Bearer $key").post(JSONObject().put("model", m).put("messages", msgs).toString().toRequestBody("application/json".toMediaType())).build()
                    client.newCall(req).execute().use { r -> if (r.isSuccessful) ans = JSONObject(r.body?.string() ?: "").getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content") }
                    if (ans != null) break
                } catch (_: Exception) {}
            }
            withContext(Dispatchers.Main) {
                if (ans != null) { ChatStore.appendMessage(this@MainActivity, currentChatId, "assistant", ans!!); addBotBubble(ans!!, prefs) }
                else addBotBubble("Ошибка связи с моделью.", prefs)
            }
        }
    }

    private fun buildObs() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = roundBox(bgSurface, 28f); setPadding(24, 24, 24, 24)
        val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(TextView(this@MainActivity).apply { text = "Папка Vault"; gravity = Gravity.CENTER; textSize = 13f; setTextColor(bgMain); background = roundBox(accentGreen, 20f); setPadding(0, 18, 0, 18); layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(0, 0, 10, 0) }; setOnClickListener { pickFolder.launch(null) } })
        row.addView(TextView(this@MainActivity).apply { text = "Открыть Obsidian"; gravity = Gravity.CENTER; textSize = 13f; setTextColor(Color.WHITE); background = roundBox(bgUserBubble, 20f); setPadding(0, 18, 0, 18); layoutParams = LinearLayout.LayoutParams(0, -2, 1f); setOnClickListener { packageManager.getLaunchIntentForPackage("md.obsidian")?.let { startActivity(it) } } })
        addView(row); obsList = TextView(this@MainActivity).apply { text = "Выбери папку Vault."; setTextColor(Color.WHITE); textSize = 14f; setPadding(0, 20, 0, 0) }; addView(ScrollView(this@MainActivity).apply { addView(obsList) })
    }

    private fun buildSet(prefs: SharedPreferences) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = roundBox(bgSurface, 28f); setPadding(24, 24, 24, 24)
        val keyEd = EditText(this@MainActivity).apply { hint = "API-ключ RGRouter"; setHintTextColor(textMuted); setTextColor(Color.WHITE); background = roundBox(bgMain, 20f); setPadding(24, 20, 24, 20); setText(prefs.getString("api_key", "")) }
        addView(keyEd)
        addView(TextView(this@MainActivity).apply { text = "Сохранить ключ"; gravity = Gravity.CENTER; setTextColor(bgMain); background = roundBox(accentGreen, 20f); setPadding(0, 20, 0, 20); layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 16, 0, 16) }; setOnClickListener { prefs.edit().putString("api_key", keyEd.text.toString().trim()).apply(); Toast.makeText(this@MainActivity, "Сохранено", Toast.LENGTH_SHORT).show() } })
        addView(TextView(this@MainActivity).apply { text = "Запустить кружочек поверх окон"; gravity = Gravity.CENTER; setTextColor(Color.WHITE); background = roundBox(bgUserBubble, 20f); setPadding(0, 20, 0, 20); setOnClickListener { if (!Settings.canDrawOverlays(this@MainActivity)) startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) else startForegroundService(Intent(this@MainActivity, OverlayService::class.java)) } })
    }

    private fun refreshObsidian() { val u = getSharedPreferences("twix_prefs", MODE_PRIVATE).getString("obsidian_uri", null) ?: return; obsList.text = VaultManager.getTreeSummary(this, u) }
    private fun roundBox(fill: Int, radius: Float) = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = radius; setColor(fill) }
}


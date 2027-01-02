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
import android.view.animation.OvershootInterpolator
import android.webkit.WebView
import android.webkit.WebViewClient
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

    private val providers = listOf(
        "Google Gemini",
        "RGRouter",
        "OpenRouter",
        "Groq",
        "Свой URL #1",
        "Свой URL #2"
    )
    private val geminiDefaultModels = listOf(
        "gemini-3.5-flash-lite",
        "gemini-3.5-flash",
        "gemini-3.5-pro",
        "gemini-2.5-flash"
    )
    private val loadedModels = mutableListOf<String>()
    private lateinit var modelAdapter: ArrayAdapter<String>
    private lateinit var providerAdapter: ArrayAdapter<String>

    // Фирменная палитра с мудборда
    private val colEvergreen = Color.parseColor("#07240F")
    private val colCard = Color.parseColor("#CC0D291C")
    private val colGlass = Color.parseColor("#B3133629")
    private val colSapphire = Color.parseColor("#405FFA")
    private val colCyan = Color.parseColor("#09BBC8")
    private val colIndigo = Color.parseColor("#3B3664")
    private val colFrozen = Color.parseColor("#D9FCED")
    private val colMuted = Color.parseColor("#8FB5AA")

    private lateinit var drawer: DrawerLayout
    private lateinit var drawerContent: LinearLayout
    private lateinit var messagesBox: LinearLayout
    private lateinit var chatScroll: ScrollView
    private lateinit var graphView: GraphView
    private lateinit var attachBadge: TextView
    private lateinit var headerTitle: TextView
    private lateinit var providerSpinner: Spinner
    private lateinit var modelSpinner: Spinner
    private lateinit var thinkBtn: TextView

    // Вертикальный Split-Screen (50/50 справа только для сайтов/игр)
    private lateinit var splitContainer: LinearLayout
    private lateinit var splitWebView: WebView
    private lateinit var splitTitleTv: TextView
    private var splitCurrentBlocks: List<ArtifactPreview.CodeBlock> = emptyList()

    private lateinit var tabHome: View
    private lateinit var tabChat: View
    private lateinit var tabObs: View
    private lateinit var tabSet: View
    private val navButtons = mutableListOf<TextView>()

    private var currentChatId = ""
    private var openProjectFolderId: String? = null
    private var activeProjectForFile: String? = null
    private var pendingExportBlock: ArtifactPreview.CodeBlock? = null
    private var useReasoning = false
    private var autoScrollEnabled = true
    private var isProgrammaticProvSelect = false

    private val pendingImagesB64 = mutableListOf<String>()
    private val pendingImagePaths = mutableListOf<String>()
    private val pendingFileTexts = mutableListOf<String>()
    private val pendingDocs = mutableListOf<VaultManager.AttachedDoc>()
    private val pendingAttachNames = mutableListOf<String>()

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val exportFileLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val block = pendingExportBlock
        if (uri != null && block != null) {
            try {
                contentResolver.openOutputStream(uri)?.use { it.write(block.code.toByteArray()) }
                Toast.makeText(this, "Файл сохранён", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                Toast.makeText(this, "Ошибка сохранения", Toast.LENGTH_SHORT).show()
            }
        }
        pendingExportBlock = null
    }

    private val pickAttachments = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        if (activeProjectForFile != null) {
            for (uri in uris) {
                val name = getFileName(uri)
                val txt = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                ChatStore.addFileToProject(this, activeProjectForFile!!, name, txt)
            }
            Toast.makeText(this, "Добавлено в проект: ${uris.size}", Toast.LENGTH_SHORT).show()
            refreshDrawer(); activeProjectForFile = null
            return@registerForActivityResult
        }
        clearAttachment()
        val imgDir = File(filesDir, "chat_images").apply { if (!exists()) mkdirs() }
        for (uri in uris) {
            val mime = contentResolver.getType(uri) ?: ""
            val name = getFileName(uri)
            pendingAttachNames.add(name)
            if (mime.startsWith("image/")) {
                contentResolver.openInputStream(uri)?.use { s ->
                    val bmp = BitmapFactory.decodeStream(s) ?: return@use
                    val origOut = ByteArrayOutputStream()
                    bmp.compress(Bitmap.CompressFormat.JPEG, 90, origOut)
                    val f = File(imgDir, "${UUID.randomUUID()}.jpg").apply { writeBytes(origOut.toByteArray()) }
                    pendingImagePaths.add(f.absolutePath)

                    val scale = minOf(1024f / bmp.width, 1024f / bmp.height, 1f)
                    val scaled = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
                    val apiOut = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, 75, apiOut)
                    pendingImagesB64.add(Base64.encodeToString(apiOut.toByteArray(), Base64.NO_WRAP))
                }
            } else {
                val txt = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText().take(24000) } ?: ""
                pendingFileTexts.add("Файл ($name):\n$txt")
                pendingDocs.add(VaultManager.AttachedDoc(name, txt))
            }
        }
        if (pendingAttachNames.isNotEmpty()) {
            attachBadge.text = "📎 (${pendingAttachNames.size}): ${pendingAttachNames.joinToString(", ")}  ✕"
            attachBadge.visibility = View.VISIBLE
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("twix_prefs", MODE_PRIVATE)
        drawer = DrawerLayout(this)

        val bgFrame = FrameLayout(this)
        bgFrame.addView(FluidAuraView(this).apply { layoutParams = FrameLayout.LayoutParams(-1, -1) })

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(22, 20, 22, 16) }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(6, 0, 6, 12) }

        val menuBtn = TextView(this).apply {
            text = "☰"; setTextColor(colFrozen); textSize = 20f; setPadding(8, 6, 18, 6)
            setOnClickListener { tapSpring(this); refreshDrawer(); drawer.openDrawer(Gravity.START) }
        }
        headerTitle = TextView(this).apply {
            text = "✦ Твикс"; setTextColor(colFrozen); textSize = 15f; typeface = Typeface.SERIF
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        thinkBtn = TextView(this).apply {
            text = "⚡ Быстро"; textSize = 11f; setTextColor(colFrozen); background = glassPill(colIndigo, colCyan)
            setPadding(18, 10, 18, 10); layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = 8 }
            setOnClickListener {
                useReasoning = !useReasoning
                text = if (useReasoning) "✦ Глубоко" else "⚡ Быстро"
                background = glassPill(if (useReasoning) colSapphire else colIndigo, if (useReasoning) colFrozen else colCyan)
                tapSpring(this)
            }
        }

        // 2 отдельных выпадающих списка в шапке: Провайдер/URL + Модели
        providerAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, providers)
        providerSpinner = Spinner(this).apply {
            adapter = providerAdapter
            background = glassPill(colCard, colIndigo)
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = 8 }
            setSelection(prefs.getInt("provider_idx", 0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    (v as? TextView)?.apply { setTextColor(colCyan); textSize = 11f }
                    if (isProgrammaticProvSelect) { isProgrammaticProvSelect = false; return }
                    prefs.edit().putInt("provider_idx", pos).apply()
                    fetchModelsFromApi(prefs, silent = true)
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }

        modelAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, loadedModels)
        modelSpinner = Spinner(this).apply {
            adapter = modelAdapter
            background = glassPill(colCard, colCyan)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    (v as? TextView)?.apply { setTextColor(colFrozen); textSize = 11f }
                    val pIdx = prefs.getInt("provider_idx", 0)
                    if (pos in loadedModels.indices) prefs.edit().putString("selected_model_$pIdx", loadedModels[pos]).apply()
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }

        top.addView(menuBtn); top.addView(headerTitle); top.addView(thinkBtn); top.addView(providerSpinner); top.addView(modelSpinner)
        root.addView(top)

        val frame = FrameLayout(this).apply { layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) }
        tabHome = buildHome(prefs)
        tabChat = buildChat(prefs)
        tabObs = buildObs()
        tabSet = buildSet(prefs)
        frame.addView(tabHome); frame.addView(tabChat); frame.addView(tabObs); frame.addView(tabSet)
        root.addView(frame)

        // Русские названия всех вкладок
        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 12, 0, 0) }
        listOf("✦ Главная", "Чат", "Obsidian", "Настройки").forEachIndexed { idx, label ->
            val btn = TextView(this).apply {
                text = label; gravity = Gravity.CENTER; textSize = 12f; setTextColor(colFrozen)
                background = glassPill(colGlass, colIndigo); setPadding(0, 16, 0, 16)
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(6, 0, 6, 0) }
                setOnClickListener { tapSpring(this); switchTab(idx) }
            }
            navButtons.add(btn); nav.addView(btn)
        }
        root.addView(nav)
        bgFrame.addView(root)

        val sideScroll = ScrollView(this).apply { setBackgroundColor(colEvergreen); layoutParams = DrawerLayout.LayoutParams(720, -1, Gravity.START) }
        drawerContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(28, 40, 28, 28) }
        sideScroll.addView(drawerContent); drawer.addView(bgFrame); drawer.addView(sideScroll)
        setContentView(drawer)

        fetchModelsFromApi(prefs, silent = true)
        val chats = ChatStore.getChats(this)
        val first = if (chats.isEmpty()) ChatStore.createChat(this, null) else chats.first()
        loadChat(first.id, prefs)
        switchTab(0)
    }


    private fun switchTab(idx: Int) {
        val views = listOf(tabHome, tabChat, tabObs, tabSet)
        views.forEachIndexed { i, v ->
            if (i == idx) {
                v.alpha = 0f; v.translationY = 26f; v.visibility = View.VISIBLE
                v.animate().alpha(1f).translationY(0f).setDuration(300).setInterpolator(OvershootInterpolator(0.85f)).start()
            } else v.visibility = View.GONE
        }
        navButtons.forEachIndexed { i, btn ->
            val active = i == idx
            btn.background = glassPill(if (active) colFrozen else colGlass, if (active) colCyan else colIndigo)
            btn.setTextColor(if (active) colEvergreen else colFrozen)
        }
        if (idx == 2) refreshObsidian()
    }

    private fun tapSpring(v: View) {
        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        v.animate().scaleX(0.93f).scaleY(0.93f).setDuration(85).withEndAction {
            v.animate().scaleX(1f).scaleY(1f).setDuration(180).setInterpolator(OvershootInterpolator(1.6f)).start()
        }.start()
    }

    private fun buildHome(prefs: SharedPreferences): View {
        return LegoMosaicHomeView(
            context = this,
            onQuickSend = { prompt ->
                val c = ChatStore.createChat(this, null, prompt.take(26))
                loadChat(c.id, prefs)
                switchTab(1)
                ChatStore.appendMessage(this, currentChatId, "user", prompt)
                loadChat(currentChatId, prefs)
                askTwix(prompt, prefs)
            },
            onOpenChat = { switchTab(1) },
            onOpenVoice = {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 101)
                } else launchPortalSafely()
            }
        )
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) launchPortalSafely()
    }

    private fun refreshDrawer() {
        val prefs = getSharedPreferences("twix_prefs", MODE_PRIVATE)
        drawerContent.removeAllViews()

        if (openProjectFolderId != null) {
            val proj = ChatStore.getProjects(this).find { it.id == openProjectFolderId }
            if (proj == null) { openProjectFolderId = null; refreshDrawer(); return }

            drawerContent.addView(TextView(this).apply { text = "← Все проекты"; setTextColor(colCyan); textSize = 13f; setPadding(0, 0, 0, 16); setOnClickListener { openProjectFolderId = null; refreshDrawer() } })
            drawerContent.addView(TextView(this).apply { text = "✦ ${proj.name}"; setTextColor(colFrozen); textSize = 19f; typeface = Typeface.SERIF; setPadding(0, 0, 0, 12) })

            val rulesEd = EditText(this).apply { setText(proj.rules); hint = "Правила проекта"; setTextColor(colFrozen); setHintTextColor(colMuted); background = glassCard(colGlass, colIndigo); setPadding(20, 16, 20, 16); minLines = 2 }
            drawerContent.addView(rulesEd)
            drawerContent.addView(TextView(this).apply { text = "Сохранить правила"; gravity = Gravity.CENTER; textSize = 12f; setTextColor(colEvergreen); background = glassPill(colFrozen, colFrozen); setPadding(0, 14, 0, 14); layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 10, 0, 14) }; setOnClickListener { ChatStore.updateProject(this@MainActivity, proj.id, rulesEd.text.toString()); Toast.makeText(this@MainActivity, "Сохранено", Toast.LENGTH_SHORT).show() } })

            drawerContent.addView(TextView(this).apply { text = "Файлы проекта (${proj.files.size})"; setTextColor(colMuted); textSize = 11f; setPadding(0, 6, 0, 6) })
            for (f in proj.files) drawerContent.addView(TextView(this).apply { text = "📄 ${f.name}"; setTextColor(colFrozen); textSize = 13f; setPadding(8, 6, 8, 6) })
            drawerContent.addView(TextView(this).apply { text = "+ Добавить файл"; gravity = Gravity.CENTER; textSize = 12f; setTextColor(colFrozen); background = glassPill(colIndigo, colCyan); setPadding(0, 14, 0, 14); layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 8, 0, 16) }; setOnClickListener { activeProjectForFile = proj.id; pickAttachments.launch(arrayOf("text/*", "application/*")) } })

            drawerContent.addView(TextView(this).apply { text = "+ Новый чат в папке"; gravity = Gravity.CENTER; textSize = 12f; setTextColor(Color.WHITE); background = glassPill(colSapphire, colCyan); setPadding(0, 16, 0, 16); setOnClickListener { val c = ChatStore.createChat(this@MainActivity, proj.id, "Чат: ${proj.name}"); loadChat(c.id, prefs); switchTab(1); drawer.closeDrawer(Gravity.START) } })
            drawerContent.addView(TextView(this).apply { text = "Чаты папки (удержи для меню)"; setTextColor(colMuted); textSize = 11f; setPadding(0, 18, 0, 8) })
            for (c in ChatStore.getChats(this).filter { it.projectId == proj.id }) addChatRow(c, prefs)
            return
        }

        drawerContent.addView(TextView(this).apply { text = "+ Новый чат"; setTextColor(colEvergreen); textSize = 13f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER; background = glassPill(colFrozen, colFrozen); setPadding(0, 16, 0, 16); setOnClickListener { val c = ChatStore.createChat(this@MainActivity, null); loadChat(c.id, prefs); switchTab(1); drawer.closeDrawer(Gravity.START) } })
        drawerContent.addView(TextView(this).apply { text = "+ Новая папка проекта"; setTextColor(Color.WHITE); textSize = 13f; gravity = Gravity.CENTER; background = glassPill(colSapphire, colCyan); setPadding(0, 16, 0, 16); layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 10, 0, 20) }; setOnClickListener { showCreateProjectDialog(prefs) } })

        drawerContent.addView(TextView(this).apply { text = "Папки проектов (удержи для меню)"; setTextColor(colMuted); textSize = 11f; setPadding(0, 4, 0, 10) })
        for (p in ChatStore.getProjects(this)) {
            val folderCard = GlassFolderCardView(this, p.name, "Файлов: ${p.files.size}", "ПРОЕКТ", p.accentHex, p.isPinned).apply {
                layoutParams = LinearLayout.LayoutParams(-1, 210).apply { bottomMargin = 14 }
                setOnClickListener { tapSpring(this); openProjectFolderId = p.id; refreshDrawer() }
                setOnLongClickListener { showProjectMenu(p); true }
            }
            drawerContent.addView(folderCard)
        }

        drawerContent.addView(TextView(this).apply { text = "Чаты (удержи для меню)"; setTextColor(colMuted); textSize = 11f; setPadding(0, 14, 0, 8) })
        for (c in ChatStore.getChats(this).filter { it.projectId == null }) addChatRow(c, prefs)
    }

    private fun addChatRow(c: ChatStore.ChatSession, prefs: SharedPreferences) {
        val prefix = if (c.isPinned) "📌 " else "💬 "
        drawerContent.addView(TextView(this).apply {
            text = prefix + c.title
            setTextColor(if (c.id == currentChatId) colCyan else colFrozen)
            textSize = 14f
            background = if (c.id == currentChatId) glassPill(colGlass, colCyan) else null
            setPadding(18, 14, 18, 14)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 6 }
            setOnClickListener { loadChat(c.id, prefs); switchTab(1); drawer.closeDrawer(Gravity.START) }
            setOnLongClickListener { showChatMenu(c, prefs); true }
        })
    }

    private fun showChatMenu(c: ChatStore.ChatSession, prefs: SharedPreferences) {
        val items = arrayOf(
            if (c.isPinned) "📌 Открепить чат" else "📌 Закрепить наверху",
            "✎ Переименовать",
            "🗑 Удалить чат"
        )
        AlertDialog.Builder(this).setTitle(c.title).setItems(items) { _, which ->
            when (which) {
                0 -> { ChatStore.togglePinChat(this, c.id); refreshDrawer() }
                1 -> {
                    val ed = EditText(this).apply { setText(c.title) }
                    AlertDialog.Builder(this).setTitle("Новое название").setView(ed).setPositiveButton("Сохранить") { _, _ ->
                        ChatStore.renameChat(this, c.id, ed.text.toString()); refreshDrawer(); loadChat(currentChatId, prefs)
                    }.setNegativeButton("Отмена", null).show()
                }
                2 -> {
                    ChatStore.deleteChat(this, c.id)
                    val left = ChatStore.getChats(this)
                    val next = if (left.isEmpty()) ChatStore.createChat(this, null) else left.first()
                    loadChat(next.id, prefs); refreshDrawer()
                }
            }
        }.show()
    }

    private fun showProjectMenu(p: ChatStore.Project) {
        val items = arrayOf(
            if (p.isPinned) "📌 Открепить проект" else "📌 Закрепить наверху",
            "✎ Переименовать папку",
            "🗑 Удалить проект"
        )
        AlertDialog.Builder(this).setTitle(p.name).setItems(items) { _, which ->
            when (which) {
                0 -> { ChatStore.togglePinProject(this, p.id); refreshDrawer() }
                1 -> {
                    val ed = EditText(this).apply { setText(p.name) }
                    AlertDialog.Builder(this).setTitle("Новое имя проекта").setView(ed).setPositiveButton("Сохранить") { _, _ ->
                        ChatStore.renameProject(this, p.id, ed.text.toString()); refreshDrawer()
                    }.setNegativeButton("Отмена", null).show()
                }
                2 -> { ChatStore.deleteProject(this, p.id); refreshDrawer() }
            }
        }.show()
    }
    private fun showCreateProjectDialog(prefs: SharedPreferences) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 24, 40, 10) }
        val nameEd = EditText(this).apply { hint = "Название папки проекта" }
        val rulesEd = EditText(this).apply { hint = "Правила и контекст проекта"; minLines = 3 }
        box.addView(nameEd); box.addView(rulesEd)
        AlertDialog.Builder(this).setTitle("Новая папка проекта").setView(box).setPositiveButton("Создать") { _, _ ->
            val n = nameEd.text.toString().trim().ifEmpty { "Проект" }
            val accents = listOf("#3B3664", "#405FFA", "#09BBC8", "#164A38")
            val p = ChatStore.addProject(this, n, rulesEd.text.toString().trim(), accents.random())
            val c = ChatStore.createChat(this, p.id, "Чат: $n")
            openProjectFolderId = p.id; loadChat(c.id, prefs); switchTab(1); drawer.closeDrawer(Gravity.START)
        }.setNegativeButton("Отмена", null).show()
    }

    private fun loadChat(chatId: String, prefs: SharedPreferences) {
        currentChatId = chatId; messagesBox.removeAllViews(); autoScrollEnabled = true
        val session = ChatStore.getChats(this).find { it.id == chatId } ?: return
        val proj = if (session.projectId != null) ChatStore.getProjects(this).find { it.id == session.projectId } else null
        headerTitle.text = if (proj != null) "📁 ${proj.name}" else "✦ ${session.title}"
        for (i in 0 until session.messages.length()) {
            val m = session.messages.getJSONObject(i)
            val imgsArr = m.optJSONArray("images")
            val imgs = mutableListOf<String>()
            if (imgsArr != null) for (j in 0 until imgsArr.length()) imgs.add(imgsArr.getString(j))
            if (m.getString("role") == "user") addUserBubble(i, m.getString("text"), imgs, prefs)
            else addBotBubble(i, m.getString("text"), prefs, animateEntrance = false)
        }
    }

    private fun buildChat(prefs: SharedPreferences): View {
        val splitWrapper = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        val leftChat = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -1, 1f) }
        chatScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            setOnTouchListener { v, ev ->
                if (ev.action == MotionEvent.ACTION_MOVE) {
                    val child = (v as ScrollView).getChildAt(0)
                    if (child != null) autoScrollEnabled = child.bottom - (v.height + v.scrollY) <= 140
                }
                false
            }
        }
        messagesBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(4, 8, 4, 16) }
        chatScroll.addView(messagesBox); leftChat.addView(chatScroll)

        attachBadge = TextView(this).apply { visibility = View.GONE; setTextColor(colCyan); textSize = 11f; setPadding(16, 6, 16, 6); setOnClickListener { clearAttachment() } }
        leftChat.addView(attachBadge)

        val capsule = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = glassPill(colCard, colCyan); setPadding(20, 10, 14, 10) }
        val attachBtn = TextView(this).apply { text = "＋"; textSize = 18f; setTextColor(colCyan); setPadding(8, 6, 16, 6); setOnClickListener { activeProjectForFile = null; pickAttachments.launch(arrayOf("image/*", "text/*", "application/*")) } }
        val input = EditText(this).apply { hint = "Напиши Твиксу..."; setHintTextColor(colMuted); setTextColor(colFrozen); background = null; textSize = 14f; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        val sendBtn = TextView(this).apply {
            text = "→"; textSize = 18f; typeface = Typeface.DEFAULT_BOLD; setTextColor(colEvergreen); gravity = Gravity.CENTER; background = glassPill(colFrozen, colFrozen); layoutParams = LinearLayout.LayoutParams(72, 66)
            setOnClickListener {
                tapSpring(this)
                val q = input.text.toString().trim()
                if (q.isNotEmpty() || pendingAttachNames.isNotEmpty()) {
                    val nonImg = pendingAttachNames.drop(pendingImagePaths.size)
                    val head = if (nonImg.isNotEmpty()) "📎 ${nonImg.joinToString(", ")}\n" else ""
                    val label = (head + q).trim(); val imgs = pendingImagePaths.toList()
                    autoScrollEnabled = true
                    ChatStore.appendMessage(this@MainActivity, currentChatId, "user", label, imgs); input.setText("")
                    loadChat(currentChatId, prefs)
                    askTwix(q.ifEmpty { "Разбери прикреплённые файлы или картинки" }, prefs)
                }
            }
        }
        capsule.addView(attachBtn); capsule.addView(input); capsule.addView(sendBtn); leftChat.addView(capsule)
        splitContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = glassCard(colEvergreen, colCyan)
            setPadding(16, 14, 16, 14)
            layoutParams = LinearLayout.LayoutParams(0, -1, 1f).apply { leftMargin = 14 }
        }
        val splitTop = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(4, 0, 4, 10) }
        splitTitleTv = TextView(this).apply { text = "✦ Предпросмотр сайта"; setTextColor(colFrozen); textSize = 12f; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        val zipBtn = TextView(this).apply {
            text = "📦 .ZIP"; setTextColor(colEvergreen); textSize = 11f; background = glassPill(colFrozen, colFrozen); setPadding(18, 8, 18, 8)
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = 10 }
            setOnClickListener { if (splitCurrentBlocks.isNotEmpty()) ArtifactPreview.exportProjectAsZip(this@MainActivity, splitCurrentBlocks) }
        }
        val closeSplitBtn = TextView(this).apply {
            text = "✕"; setTextColor(colFrozen); textSize = 17f; setPadding(12, 4, 8, 4)
            setOnClickListener { splitContainer.visibility = View.GONE }
        }
        splitTop.addView(splitTitleTv); splitTop.addView(zipBtn); splitTop.addView(closeSplitBtn)

        splitWebView = WebView(this).apply {
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            settings.apply { javaScriptEnabled = true; domStorageEnabled = true; useWideViewPort = true; loadWithOverviewMode = true }
            webViewClient = WebViewClient()
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        }
        splitContainer.addView(splitTop); splitContainer.addView(splitWebView)

        splitWrapper.addView(leftChat)
        splitWrapper.addView(splitContainer)
        return splitWrapper
    }

    private fun openSplitScreen(html: String, blocks: List<ArtifactPreview.CodeBlock>) {
        splitCurrentBlocks = blocks
        splitTitleTv.text = "✦ Живой сайт (${blocks.size} файл.)"
        splitWebView.loadDataWithBaseURL("https://localhost/", html, "text/html", "UTF-8", null)
        if (splitContainer.visibility != View.VISIBLE) {
            splitContainer.alpha = 0f; splitContainer.translationX = 80f; splitContainer.visibility = View.VISIBLE
            splitContainer.animate().alpha(1f).translationX(0f).setDuration(320).setInterpolator(OvershootInterpolator(0.8f)).start()
        }
    }

    private fun getFileName(uri: Uri): String {
        var name = "Файл"
        contentResolver.query(uri, null, null, null, null)?.use { c -> if (c.moveToFirst()) { val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME); if (idx >= 0) name = c.getString(idx) } }
        return name
    }

    private fun clearAttachment() { pendingImagesB64.clear(); pendingImagePaths.clear(); pendingFileTexts.clear(); pendingDocs.clear(); pendingAttachNames.clear(); attachBadge.visibility = View.GONE }

    private fun addUserBubble(msgIndex: Int, text: String, imagePaths: List<String>, prefs: SharedPreferences) {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END; setPadding(64, 8, 0, 8) }
        val bubble = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = glassCard(colSapphire, colFrozen); setPadding(22, 16, 22, 16) }
        if (imagePaths.isNotEmpty()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 0, 0, if (text.isNotEmpty()) 12 else 0) }
            for (path in imagePaths) BitmapFactory.decodeFile(path)?.let { bmp -> row.addView(ImageView(this).apply { setImageBitmap(bmp); scaleType = ImageView.ScaleType.CENTER_CROP; layoutParams = LinearLayout.LayoutParams(200, 200).apply { rightMargin = 10 } }) }
            bubble.addView(HorizontalScrollView(this).apply { addView(row) })
        }
        if (text.isNotEmpty()) bubble.addView(TextView(this).apply { this.text = text; setTextColor(Color.WHITE); textSize = 14f })

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END; setPadding(0, 6, 4, 0) }
        fun act(lbl: String, fn: () -> Unit) = TextView(this).apply { this.text = lbl; textSize = 11f; setTextColor(colMuted); setPadding(16, 4, 4, 4); setOnClickListener { fn() } }
        actions.addView(act("Изменить") {
            val ed = EditText(this).apply { setText(text) }
            AlertDialog.Builder(this).setTitle("Изменить сообщение").setView(ed).setPositiveButton("Отправить") { _, _ ->
                val nt = ed.text.toString().trim()
                if (nt.isNotEmpty()) { ChatStore.editMessageAndTrimAfter(this, currentChatId, msgIndex, nt); loadChat(currentChatId, prefs); askTwix(nt, prefs) }
            }.setNegativeButton("Отмена", null).show()
        })
        actions.addView(act("Копия") { (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("User", text)); Toast.makeText(this, "Скопировано", Toast.LENGTH_SHORT).show() })
        actions.addView(act("Удалить") { ChatStore.deleteMessage(this, currentChatId, msgIndex); loadChat(currentChatId, prefs) })

        wrap.addView(bubble); wrap.addView(actions); messagesBox.addView(wrap)
        if (autoScrollEnabled) chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }
    private fun addBotBubble(msgIndex: Int, rawReply: String, prefs: SharedPreferences, animateEntrance: Boolean = true) {
        val cleanNoSave = VaultManager.cleanReply(rawReply)
        val blocks = ArtifactPreview.extractCodeBlocks(cleanNoSave)
        val imgPrompts = ArtifactPreview.extractImagePrompts(cleanNoSave)
        val pureText = ArtifactPreview.stripTagsAndCode(cleanNoSave)

        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 10, 20, 14) }
        if (pureText.isNotEmpty()) {
            wrap.addView(TextView(this).apply { text = pureText; setTextColor(colFrozen); textSize = 14f; setLineSpacing(6f, 1f) })
        }

        val webBundle = ArtifactPreview.bundleWebFiles(blocks)
        if (webBundle != null && blocks.size > 1) {
            val launchWebRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = glassCard(colSapphire, colFrozen); setPadding(22, 16, 22, 16)
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 12 }
                setOnClickListener { tapSpring(this); openSplitScreen(webBundle.combinedHtml, blocks) }
            }
            launchWebRow.addView(TextView(this).apply { text = "🌐 Открыть сайт в Split-Screen (${blocks.size} файла)"; setTextColor(Color.WHITE); textSize = 13f; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
            launchWebRow.addView(TextView(this).apply {
                text = "📦 .ZIP"; setTextColor(colEvergreen); textSize = 11f; background = glassPill(colFrozen, colFrozen); setPadding(18, 8, 18, 8)
                setOnClickListener { ArtifactPreview.exportProjectAsZip(this@MainActivity, blocks) }
            })
            wrap.addView(launchWebRow)
        }

        for (block in blocks) {
            if (block.targetApp == ArtifactPreview.TargetApp.INLINE_ONLY && block.isInteractive) {
                val inlineWeb = WebView(this).apply {
                    setLayerType(View.LAYER_TYPE_HARDWARE, null)
                    settings.apply { javaScriptEnabled = true; domStorageEnabled = true }
                    layoutParams = LinearLayout.LayoutParams(-1, 460).apply { topMargin = 12 }
                    loadDataWithBaseURL("https://localhost/", ArtifactPreview.wrapHtmlForPreview(block.code), "text/html", "UTF-8", null)
                }
                wrap.addView(inlineWeb)
            }

            val fileCard = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = glassCard(colCard, colCyan); setPadding(22, 16, 22, 16)
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 10 }
                setOnClickListener {
                    tapSpring(this)
                    ArtifactPreview.routePreview(
                        ctx = this@MainActivity,
                        block = block,
                        allBlocks = blocks,
                        onOpenSplitScreen = { html, all -> openSplitScreen(html, all) },
                        onSaveToDevice = { b -> pendingExportBlock = b; exportFileLauncher.launch(b.fileName) }
                    )
                }
            }
            val actionLabel = when (block.targetApp) {
                ArtifactPreview.TargetApp.NOMAD_SCULPT -> "Nomad Sculpt →"
                ArtifactPreview.TargetApp.WPS_OFFICE -> "WPS Office →"
                ArtifactPreview.TargetApp.FIGMA -> "Figma →"
                ArtifactPreview.TargetApp.SPLIT_WEB -> "Split-Screen →"
                ArtifactPreview.TargetApp.INLINE_ONLY -> "Открыть →"
            }
            fileCard.addView(TextView(this).apply { text = "${block.kindBadge}\n${block.fileName}"; setTextColor(colFrozen); textSize = 12f; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
            fileCard.addView(TextView(this).apply {
                text = "📋 КОПИРОВАТЬ"; setTextColor(colFrozen); textSize = 10f; background = glassPill(colIndigo, colCyan); setPadding(16, 10, 16, 10)
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = 10 }
                setOnClickListener {
                    (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(block.fileName, block.code))
                    Toast.makeText(this@MainActivity, "Код ${block.fileName} скопирован", Toast.LENGTH_SHORT).show()
                }
            })
            fileCard.addView(TextView(this).apply { text = actionLabel; setTextColor(colCyan); textSize = 11f })
            wrap.addView(fileCard)
        }
        if (imgPrompts.isNotEmpty()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 12, 0, 6) }
            imgPrompts.forEachIndexed { idx, p ->
                val url = ArtifactPreview.buildGenImageUrl(p, idx + 101)
                val imgBox = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; background = glassCard(colCard, colIndigo); setPadding(10, 10, 10, 10)
                    layoutParams = LinearLayout.LayoutParams(360, -2).apply { rightMargin = 14 }
                }
                val iv = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP; layoutParams = LinearLayout.LayoutParams(-1, 340)
                    setBackgroundColor(colIndigo)
                    setOnClickListener { ArtifactPreview.openImageFullscreen(this@MainActivity, url, p) }
                }
                val dlBtn = TextView(this).apply {
                    text = "📥 СКАЧАТЬ КАРТИНКУ"; gravity = Gravity.CENTER; textSize = 11f; setTextColor(colEvergreen)
                    background = glassPill(colFrozen, colFrozen); setPadding(12, 10, 12, 10)
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8 }
                    setOnClickListener {
                        text = "⏳ Сохраняю..."
                        CoroutineScope(Dispatchers.IO).launch {
                            val ok = ArtifactPreview.saveImageUrlToGallery(this@MainActivity, url)
                            withContext(Dispatchers.Main) { text = if (ok) "✓ В Галерее" else "✕ Ошибка" }
                        }
                    }
                }
                imgBox.addView(iv); imgBox.addView(dlBtn); row.addView(imgBox)

                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        client.newCall(Request.Builder().url(url).build()).execute().use { r ->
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
        actions.addView(act("↻ Повторить") {
            val session = ChatStore.getChats(this).find { it.id == currentChatId } ?: return@act
            val prevUserIdx = (msgIndex - 1).coerceAtLeast(0)
            if (prevUserIdx < session.messages.length()) {
                val uTxt = session.messages.getJSONObject(prevUserIdx).getString("text")
                ChatStore.editMessageAndTrimAfter(this, currentChatId, prevUserIdx, uTxt)
                loadChat(currentChatId, prefs); askTwix(uTxt, prefs)
            }
        })
        actions.addView(act("Продолжить →") {
            val contPrompt = "Продолжи код ровно с того места, где оборвался предыдущий ответ, не повторяй начало"
            ChatStore.appendMessage(this, currentChatId, "user", contPrompt)
            loadChat(currentChatId, prefs); askTwix(contPrompt, prefs)
        })
        actions.addView(act("Копия") { (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Twix", cleanNoSave)); Toast.makeText(this, "Скопировано", Toast.LENGTH_SHORT).show() })
        actions.addView(act("Удалить") { ChatStore.deleteMessage(this, currentChatId, msgIndex); loadChat(currentChatId, prefs) })

        wrap.addView(actions)
        if (animateEntrance) {
            wrap.alpha = 0f; wrap.translationY = 22f
            wrap.animate().alpha(1f).translationY(0f).setDuration(260).setInterpolator(OvershootInterpolator(0.9f)).start()
        }
        messagesBox.addView(wrap)
        if (autoScrollEnabled) chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }
    private fun getKeyForProvider(prefs: SharedPreferences, provIdx: Int): String {
        val specific = prefs.getString("key_prov_$provIdx", "") ?: ""
        if (specific.isNotEmpty()) return specific.trim()
        val legacy = prefs.getString("api_key", "") ?: ""
        return when {
            provIdx == 0 && (legacy.startsWith("AQ.") || legacy.startsWith("AIza")) -> legacy.trim()
            provIdx == 1 && legacy.startsWith("rgk-") -> legacy.trim()
            else -> ""
        }
    }

    private fun getBaseUrl(prefs: SharedPreferences, provIdx: Int): String {
        val gHost = "generativelanguage." + "googleapis.com"
        val rgHost = "rgrouter" + ".ru"
        val orHost = "openrouter" + ".ai"
        val grHost = "api.groq" + ".com"
        return when (provIdx) {
            0 -> "https://$gHost/v1beta/openai"
            1 -> "https://$rgHost/v1"
            2 -> "https://$orHost/api/v1"
            3 -> "https://$grHost/openai/v1"
            4 -> (prefs.getString("custom_url_1", "") ?: "").trim().removeSuffix("/")
            else -> (prefs.getString("custom_url_2", "") ?: "").trim().removeSuffix("/")
        }
    }

    private fun fetchModelsFromApi(prefs: SharedPreferences, silent: Boolean = false) {
        val provIdx = prefs.getInt("provider_idx", 0)
        val key = getKeyForProvider(prefs, provIdx)
        val baseUrl = getBaseUrl(prefs, provIdx)

        if (provIdx >= 4 && baseUrl.isBlank()) {
            loadedModels.clear(); loadedModels.add("Укажи URL в Настройках"); modelAdapter.notifyDataSetChanged(); return
        }
        if (key.isBlank() && provIdx < 4) {
            loadedModels.clear(); loadedModels.add("Введи ключ в Настройках"); modelAdapter.notifyDataSetChanged(); return
        }

        if (provIdx == 0) {
            loadedModels.clear(); loadedModels.addAll(geminiDefaultModels); modelAdapter.notifyDataSetChanged()
            val savedModel = prefs.getString("selected_model_0", "gemini-3.5-flash")
            modelSpinner.setSelection(loadedModels.indexOf(savedModel).coerceAtLeast(0))

            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val gHost = "generativelanguage." + "googleapis.com"
                    val url = if (key.startsWith("AIza")) "https://$gHost/v1beta/models?key=$key" else "https://$gHost/v1beta/models"
                    val reqB = Request.Builder().url(url)
                    if (!key.startsWith("AIza")) reqB.addHeader("Authorization", "Bearer $key")
                    client.newCall(reqB.build()).execute().use { r ->
                        if (r.isSuccessful) {
                            val arr = JSONObject(r.body?.string() ?: "").optJSONArray("models") ?: JSONArray()
                            val fetched = mutableListOf<String>()
                            for (i in 0 until arr.length()) {
                                val id = arr.optJSONObject(i)?.optString("name")?.removePrefix("models/") ?: ""
                                if (id.contains("gemini") && !id.contains("embedding") && !id.contains("aqa")) fetched.add(id)
                            }
                            if (fetched.isNotEmpty()) {
                                val merged = (geminiDefaultModels + fetched).distinct()
                                withContext(Dispatchers.Main) {
                                    loadedModels.clear(); loadedModels.addAll(merged); modelAdapter.notifyDataSetChanged()
                                    val cur = prefs.getString("selected_model_0", "gemini-3.5-flash")
                                    modelSpinner.setSelection(loadedModels.indexOf(cur).coerceAtLeast(0))
                                    if (!silent) Toast.makeText(this@MainActivity, "Google Gemini: ${merged.size} моделей", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                } catch (_: Exception) {}
            }
            return
        }

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val reqB = Request.Builder().url("$baseUrl/models")
                if (key.isNotEmpty()) reqB.addHeader("Authorization", "Bearer $key")
                client.newCall(reqB.build()).execute().use { r ->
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
                        withContext(Dispatchers.Main) {
                            loadedModels.clear()
                            if (list.isEmpty()) loadedModels.add("Нет моделей") else loadedModels.addAll(list)
                            modelAdapter.notifyDataSetChanged()
                            val savedModel = prefs.getString("selected_model_$provIdx", "")
                            if (loadedModels.isNotEmpty()) modelSpinner.setSelection(loadedModels.indexOf(savedModel).coerceAtLeast(0))
                            if (!silent) Toast.makeText(this@MainActivity, "Загружено моделей: ${list.size}", Toast.LENGTH_SHORT).show()
                        }
                    } else if (!silent) {
                        withContext(Dispatchers.Main) { Toast.makeText(this@MainActivity, "Код ${r.code}: ${bodyStr.take(120)}", Toast.LENGTH_LONG).show() }
                    }
                }
            } catch (e: Exception) {
                if (!silent) withContext(Dispatchers.Main) { Toast.makeText(this@MainActivity, "Сеть: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun resolveVisionModel(currentModel: String, provIdx: Int): String {
        val low = currentModel.lowercase()
        val supportsVision = low.contains("gemini") || low.contains("vl") || low.contains("vision") ||
            low.contains("gpt-4o") || low.contains("claude-3") || low.contains("pixtral") || low.contains("llava")
        if (supportsVision) return currentModel
        val visionInList = loadedModels.firstOrNull {
            val m = it.lowercase()
            m.contains("vl") || m.contains("vision") || m.contains("gemini") || m.contains("gpt-4o")
        }
        return visionInList ?: if (provIdx == 0) "gemini-3.5-flash" else "qwen/qwen2.5-vl-72b-instruct:free"
    }

        val chatUrl = if (provIdx == 0 && key.startsWith("AIza")) "\$baseUrl/chat/completions?key=key" else "baseUrl/chat/completions"

        CoroutineScope(Dispatchers.IO).launch {
            val webCtx = if (WebSearch.needsSearch(prompt) || WebSearch.needsVisualAssets(prompt)) WebSearch.search(prompt) else ""
            val finalSys = if (webCtx.isNotEmpty()) "\(sys\n\n\)webCtx" else sys
            val fullAcc = StringBuilder()
            var errText = ""
            val fallbackModels = if (provIdx == 0) (listOf(model) + geminiDefaultModels).distinct() else listOf(model)

            for (tryModel in fallbackModels) {
                errText = ""
                try {
                    val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", finalSys))
                    val hist = session?.messages ?: JSONArray()
                    for (h in (hist.length() - 600).coerceAtLeast(0) until hist.length() - 1) {
                        val item = hist.getJSONObject(h)
                        val cleanH = item.getString("text").replace("\u0000", "")
                        if (cleanH.isNotBlank()) msgs.put(JSONObject().put("role", item.getString("role")).put("content", cleanH))
                    }
                    val fullPrompt = if (filesTxt.isNotEmpty()) "\(prompt\n\n\)filesTxt" else prompt
                    val uContent: Any = if (imgsB64.isNotEmpty()) {
                        JSONArray().put(JSONObject().put("type", "text").put("text", fullPrompt)).apply {
                            for (b64 in imgsB64) put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,\$b64")))
                        }
                    } else fullPrompt

                    val payload = JSONObject().put("model", tryModel).put("messages", msgs.put(JSONObject().put("role", "user").put("content", uContent))).put("stream", true).put("max_tokens", 32768).apply {
                        if (!useReasoning && provIdx != 0) put("reasoning_effort", "none")
                    }

                    val reqB = Request.Builder().url(chatUrl).post(payload.toString().toRequestBody("application/json".toMediaType()))
                    if (key.isNotEmpty() && !(provIdx == 0 && key.startsWith("AIza"))) reqB.addHeader("Authorization", "Bearer \$key")

                    client.newCall(reqB.build()).execute().use { r ->
                        if (!r.isSuccessful) {
                            errText = "Ошибка (r.code): {r.body?.string()?.take(200)}"
                            if (r.code == 404 && fallbackModels.size > 1) return@use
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
                                    val delta = json.getJSONArray("choices").getJSONObject(0).getJSONObject("delta").optString("content", "")
                                    if (delta.isNotEmpty()) {
                                        fullAcc.append(delta)
                                        val cleanLive = VaultManager.cleanReply(fullAcc.toString())
                                        val previewNow = ArtifactPreview.stripTagsAndCode(cleanLive)
                                        val fenceCount = Regex("```").findAll(cleanLive).count()
                                        withContext(Dispatchers.Main) {
                                            if (loaderView.visibility == View.VISIBLE) {
                                                loaderView.visibility = View.GONE
                                                liveCounterTv.visibility = View.VISIBLE
                                                streamTv.visibility = View.VISIBLE
                                            }
                                            val stateLabel = if (fenceCount % 2 == 1) "⚡ Пишу код" else "✦ Генерирую ответ"
                                            liveCounterTv.text = "$stateLabel • ${fullAcc.length} симв."
                                            streamTv.text = previewNow.ifEmpty { "Формирую структуру файла..." }
                                            if (autoScrollEnabled) chatScroll.fullScroll(View.FOCUS_DOWN)
                                        }
                                    }
                                } catch (_: Exception) {}
                            }
                        }
                    }
                    if (fullAcc.isNotEmpty()) break
                } catch (e: Exception) {
                    errText = "Сеть: ${e.message}"
                }
            }
            val openFences = Regex("```").findAll(fullAcc.toString()).count()
            if (fullAcc.isNotEmpty() && openFences % 2 == 1) {
                withContext(Dispatchers.Main) {
                    liveCounterTv.text = "↻ Дописываю обрезанный код (\${fullAcc.length} симв.)..."
                }
                try {
                    val contMsgs = JSONArray()
                        .put(JSONObject().put("role", "system").put("content", finalSys))
                        .put(JSONObject().put("role", "user").put("content", prompt))
                        .put(JSONObject().put("role", "assistant").put("content", fullAcc.toString()))
                        .put(JSONObject().put("role", "user").put("content", "Продолжи код строго с последнего символа без повторений и закрой блок ```"))
                    val contPayload = JSONObject().put("model", model).put("messages", contMsgs).put("max_tokens", 16384)
                    val reqCont = Request.Builder().url(chatUrl).post(contPayload.toString().toRequestBody("application/json".toMediaType()))
                    if (key.isNotEmpty() && !(provIdx == 0 && key.startsWith("AIza"))) reqCont.addHeader("Authorization", "Bearer $key")
                    client.newCall(reqCont.build()).execute().use { r ->
                        if (r.isSuccessful) {
                            val extra = JSONObject(r.body?.string() ?: "").getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content", "")
                            if (extra.isNotEmpty()) fullAcc.append("\n").append(extra)
                        }
                    }
                } catch (_: Exception) {}
            }

            withContext(Dispatchers.Main) {
                messagesBox.removeView(loaderView)
                messagesBox.removeView(liveCounterTv)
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
        orientation = LinearLayout.VERTICAL
        background = glassCard(colCard, colCyan)
        setPadding(14, 14, 14, 14)
        graphView = GraphView(this@MainActivity).apply { layoutParams = LinearLayout.LayoutParams(-1, -1) }
        addView(graphView)
    }
    private fun buildSet(prefs: SharedPreferences) = ScrollView(this).apply {
        val box = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            background = glassCard(colCard, colIndigo)
            setPadding(26, 26, 26, 26)
        }

        box.addView(TextView(this@MainActivity).apply { text = "✦ Подключение нейросетей и API-ключи"; setTextColor(colCyan); textSize = 15f; typeface = Typeface.SERIF; setPadding(0, 0, 0, 12) })
        box.addView(TextView(this@MainActivity).apply { text = "1. Выбери активного провайдера:"; setTextColor(colMuted); textSize = 12f; setPadding(4, 0, 0, 6) })

        val keyEd = EditText(this@MainActivity).apply {
            hint = "Вставь API-ключ выбранного провайдера"; setHintTextColor(colMuted); setTextColor(colFrozen)
            background = glassPill(colEvergreen, colIndigo); setPadding(24, 16, 24, 16)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 8, 0, 18) }
        }

        val provSpin = Spinner(this@MainActivity).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, providers)
            background = glassPill(colEvergreen, colCyan)
            setSelection(prefs.getInt("provider_idx", 0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    (v as? TextView)?.setTextColor(colFrozen)
                    prefs.edit().putInt("provider_idx", pos).apply()
                    keyEd.setText(getKeyForProvider(prefs, pos))
                    isProgrammaticProvSelect = true
                    providerSpinner.setSelection(pos)
                    fetchModelsFromApi(prefs, silent = true)
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        box.addView(provSpin)
        box.addView(TextView(this@MainActivity).apply { text = "2. API-ключ для выбранного провайдера:"; setTextColor(colMuted); textSize = 12f; setPadding(4, 10, 0, 2) })
        box.addView(keyEd)

        box.addView(TextView(this@MainActivity).apply { text = "✦ Свой сервер #1 (OpenAI-совместимый URL)"; setTextColor(colCyan); textSize = 12f; setPadding(4, 8, 0, 4) })
        val url1Ed = EditText(this@MainActivity).apply {
            hint = "Адрес URL #1 (например: https://example.com)"; setHintTextColor(colMuted); setTextColor(colCyan)
            background = glassPill(colEvergreen, colIndigo); setPadding(22, 14, 22, 14)
            setText(prefs.getString("custom_url_1", ""))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 8 }
        }
        val key1Ed = EditText(this@MainActivity).apply {
            hint = "API-ключ для Своего URL #1 (если требуется)"; setHintTextColor(colMuted); setTextColor(colFrozen)
            background = glassPill(colEvergreen, colIndigo); setPadding(22, 14, 22, 14)
            setText(prefs.getString("key_prov_4", ""))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 16 }
        }

        box.addView(TextView(this@MainActivity).apply { text = "✦ Свой сервер #2 (Резервный URL)"; setTextColor(colCyan); textSize = 12f; setPadding(4, 4, 0, 4) })
        val url2Ed = EditText(this@MainActivity).apply {
            hint = "Адрес URL #2 (например: https://example.com)"; setHintTextColor(colMuted); setTextColor(colCyan)
            background = glassPill(colEvergreen, colIndigo); setPadding(22, 14, 22, 14)
            setText(prefs.getString("custom_url_2", ""))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 8 }
        }
        val key2Ed = EditText(this@MainActivity).apply {
            hint = "API-ключ для Своего URL #2 (если требуется)"; setHintTextColor(colMuted); setTextColor(colFrozen)
            background = glassPill(colEvergreen, colIndigo); setPadding(22, 14, 22, 14)
            setText(prefs.getString("key_prov_5", ""))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 18 }
        }

        box.addView(url1Ed); box.addView(key1Ed); box.addView(url2Ed); box.addView(key2Ed)

        box.addView(TextView(this@MainActivity).apply {
            text = "✓ Сохранить настройки и обновить модели"; gravity = Gravity.CENTER; textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(colEvergreen)
            background = glassPill(colFrozen, colFrozen); setPadding(0, 18, 0, 18)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 20 }
            setOnClickListener {
                tapSpring(this)
                val curProv = provSpin.selectedItemPosition
                val ed = prefs.edit()
                    .putString("custom_url_1", url1Ed.text.toString().trim())
                    .putString("key_prov_4", key1Ed.text.toString().trim())
                    .putString("custom_url_2", url2Ed.text.toString().trim())
                    .putString("key_prov_5", key2Ed.text.toString().trim())
                if (curProv < 4) ed.putString("key_prov_$curProv", keyEd.text.toString().trim())
                ed.apply()
                fetchModelsFromApi(prefs, silent = false)
            }
        })

        val portalRow = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
        portalRow.addView(TextView(this@MainActivity).apply {
            text = "▶ Запустить Портал"; gravity = Gravity.CENTER; textSize = 12f; setTextColor(Color.WHITE)
            background = glassPill(colSapphire, colCyan); setPadding(0, 16, 0, 16)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = 8 }
            setOnClickListener {
                tapSpring(this)
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 101)
                } else launchPortalSafely()
            }
        })
        portalRow.addView(TextView(this@MainActivity).apply {
            text = "■ Выключить Портал"; gravity = Gravity.CENTER; textSize = 12f; setTextColor(colFrozen)
            background = glassPill(colIndigo, colCyan); setPadding(0, 16, 0, 16)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = 8 }
            setOnClickListener {
                tapSpring(this)
                stopService(Intent(this@MainActivity, OverlayService::class.java))
                Toast.makeText(this@MainActivity, "Портал выключен", Toast.LENGTH_SHORT).show()
            }
        })
        box.addView(portalRow)
        addView(box)
    }

    private fun launchPortalSafely() {
        if (!Settings.canDrawOverlays(this)) startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        else startForegroundService(Intent(this, OverlayService::class.java))
    }

    private fun refreshObsidian() { if (::graphView.isInitialized) graphView.reload() }

    private fun glassCard(fill: Int, strokeCol: Int) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE; cornerRadius = 48f; setColor(fill); setStroke(2, strokeCol)
    }

    private fun glassPill(fill: Int, strokeCol: Int) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE; cornerRadius = 48f; setColor(fill); setStroke(2, strokeCol)
    }
}


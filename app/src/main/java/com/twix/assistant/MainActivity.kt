package com.twix.assistant

import android.Manifest
import android.animation.ValueAnimator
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
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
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
        "Google Gemini (AI Studio)",
        "RGRouter",
        "OpenRouter",
        "Groq",
        "Свой URL #1",
        "Свой URL #2"
    )
    private val loadedModels = mutableListOf<String>()
    private lateinit var modelAdapter: ArrayAdapter<String>

    private val colBg = Color.parseColor("#05080D")
    private val colEvergreen = Color.parseColor("#07240F")
    private val colCard = Color.parseColor("#E60B111C")
    private val colGlass = Color.parseColor("#CC11192B")
    private val colSapphire = Color.parseColor("#405FFA")
    private val colCyan = Color.parseColor("#09BBC8")
    private val colIndigo = Color.parseColor("#3B3664")
    private val colFrozen = Color.parseColor("#D9FCED")
    private val colOrange = Color.parseColor("#FF5E1A")
    private val colMuted = Color.parseColor("#7D94B0")
    private lateinit var drawer: DrawerLayout
    private lateinit var drawerContent: LinearLayout
    private lateinit var messagesBox: LinearLayout
    private lateinit var chatScroll: ScrollView
    private lateinit var graphView: GraphView
    private lateinit var attachBadge: TextView
    private lateinit var headerTitle: TextView
    private lateinit var modelSpinner: Spinner
    private lateinit var thinkBtn: TextView

    private lateinit var tabHome: View
    private lateinit var tabChat: View
    private lateinit var tabObs: View
    private lateinit var tabSet: View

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
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("twix_prefs", MODE_PRIVATE)
        drawer = DrawerLayout(this)

        val bgFrame = FrameLayout(this)
        bgFrame.addView(FluidAuraView(this).apply { layoutParams = FrameLayout.LayoutParams(-1, -1) })
        bgFrame.addView(PixelGridBackdropView(this).apply { layoutParams = FrameLayout.LayoutParams(-1, -1) })

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(22, 24, 22, 16) }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(4, 0, 4, 14) }
        val menuBtn = TextView(this).apply { text = "☰"; setTextColor(colFrozen); textSize = 20f; typeface = Typeface.MONOSPACE; setPadding(6, 4, 16, 4); setOnClickListener { refreshDrawer(); drawer.openDrawer(Gravity.START) } }
        headerTitle = TextView(this).apply { text = "TWIX // 01"; setTextColor(colFrozen); textSize = 15f; typeface = Typeface.MONOSPACE; letterSpacing = 0.08f; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        thinkBtn = TextView(this).apply {
            text = "⚡ FAST"; textSize = 10f; typeface = Typeface.MONOSPACE; setTextColor(colFrozen); background = brutalBox(colIndigo, colCyan, 6f)
            setPadding(14, 10, 14, 10); layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, 0, 10, 0) }
            setOnClickListener {
                useReasoning = !useReasoning
                text = if (useReasoning) "✦ DEEP" else "⚡ FAST"
                background = brutalBox(if (useReasoning) colSapphire else colIndigo, if (useReasoning) colOrange else colCyan, 6f)
                animatePulse(this)
            }
        }

        modelAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, loadedModels)
        modelSpinner = Spinner(this).apply {
            adapter = modelAdapter
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    (v as? TextView)?.apply { setTextColor(colFrozen); textSize = 11f; typeface = Typeface.MONOSPACE }
                    val pIdx = prefs.getInt("provider_idx", 0)
                    if (pos in loadedModels.indices) prefs.edit().putString("selected_model_$pIdx", loadedModels[pos]).apply()
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        top.addView(menuBtn); top.addView(headerTitle); top.addView(thinkBtn); top.addView(modelSpinner); root.addView(top)

        val frame = FrameLayout(this).apply { layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) }
        tabHome = buildHome(prefs)
        tabChat = buildChat(prefs)
        tabObs = buildObs()
        tabSet = buildSet(prefs)
        frame.addView(tabHome); frame.addView(tabChat); frame.addView(tabObs); frame.addView(tabSet)
        root.addView(frame)

        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 12, 0, 0) }
        fun navBtn(txt: String, idx: Int) = TextView(this).apply {
            text = txt; gravity = Gravity.CENTER; textSize = 11f; typeface = Typeface.MONOSPACE; setTextColor(colFrozen)
            background = brutalBox(colGlass, colIndigo, 8f); setPadding(0, 16, 0, 16)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(4, 0, 4, 0) }
            setOnClickListener { animatePulse(this); switchTab(idx) }
        }
        nav.addView(navBtn("✦ HUB", 0)); nav.addView(navBtn("CHAT", 1)); nav.addView(navBtn("GRAPH", 2)); nav.addView(navBtn("SYS", 3))
        root.addView(nav)
        bgFrame.addView(root)

        val sideScroll = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#060A12")); layoutParams = DrawerLayout.LayoutParams(700, -1, Gravity.START) }
        drawerContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(28, 44, 28, 28) }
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
                v.alpha = 0f
                v.translationY = 24f
                v.visibility = View.VISIBLE
                v.animate().alpha(1f).translationY(0f).setDuration(260).setInterpolator(DecelerateInterpolator()).start()
            } else {
                v.visibility = View.GONE
            }
        }
        if (idx == 2) refreshObsidian()
    }

    private fun animatePulse(v: View) {
        v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(90).withEndAction {
            v.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
        }.start()
    }
    private fun buildHome(prefs: SharedPreferences) = ScrollView(this).apply {
        val box = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(4, 6, 4, 24) }

        val metaRow = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; setPadding(4, 0, 4, 10) }
        metaRow.addView(TextView(this@MainActivity).apply { text = "think. design. repeat."; setTextColor(colMuted); textSize = 11f; typeface = Typeface.MONOSPACE; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
        metaRow.addView(TextView(this@MainActivity).apply { text = "01/10  ✦  2027"; setTextColor(colOrange); textSize = 11f; typeface = Typeface.MONOSPACE })
        box.addView(metaRow)

        val hero = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL; background = brutalBox(colCard, colCyan, 12f); setPadding(26, 26, 26, 26)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, 16) }
        }
        hero.addView(TextView(this@MainActivity).apply {
            text = "EVERYTHING YOU BUILD\nWANTS TO BE ALIVE"
            setTextColor(colFrozen); textSize = 21f; typeface = Typeface.SERIF; letterSpacing = 0.04f
        })
        hero.addView(TextView(this@MainActivity).apply {
            text = "Whispers across the cosmos // ИИ-студия дизайна, 3D-скульптинга и живого кода."
            setTextColor(colCyan); textSize = 12f; typeface = Typeface.MONOSPACE; setPadding(0, 10, 0, 18)
        })

        val btnRow = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(TextView(this@MainActivity).apply {
            text = "OPEN CHAT →"; gravity = Gravity.CENTER; typeface = Typeface.MONOSPACE; textSize = 12f; setTextColor(colBg)
            background = brutalBox(colFrozen, colFrozen, 6f); setPadding(0, 16, 0, 16)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(0, 0, 8, 0) }
            setOnClickListener { animatePulse(this); switchTab(1) }
        })
        btnRow.addView(TextView(this@MainActivity).apply {
            text = "✦ PORTAL VOICE"; gravity = Gravity.CENTER; typeface = Typeface.MONOSPACE; textSize = 12f; setTextColor(Color.WHITE)
            background = brutalBox(colSapphire, colOrange, 6f); setPadding(0, 16, 0, 16)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(8, 0, 0, 0) }
            setOnClickListener {
                animatePulse(this)
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 101)
                } else launchPortalSafely()
            }
        })
        hero.addView(btnRow)
        box.addView(hero)

        fun moduleCard(tag: String, title: String, desc: String, accent: Int, fill: Int, promptText: String) = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL; background = brutalBox(fill, accent, 10f); setPadding(22, 18, 22, 18)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, 12) }
            val topLine = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
            topLine.addView(TextView(this@MainActivity).apply { text = "✦ $tag"; setTextColor(accent); textSize = 10f; typeface = Typeface.MONOSPACE; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
            topLine.addView(TextView(this@MainActivity).apply { text = "[ + ]"; setTextColor(colMuted); textSize = 10f; typeface = Typeface.MONOSPACE })
            addView(topLine)
            addView(TextView(this@MainActivity).apply { text = title; setTextColor(colFrozen); textSize = 16f; typeface = Typeface.SERIF; setPadding(0, 6, 0, 4) })
            addView(TextView(this@MainActivity).apply { text = desc; setTextColor(colMuted); textSize = 12f })
            setOnClickListener {
                animatePulse(this)
                val c = ChatStore.createChat(this@MainActivity, null, title)
                loadChat(c.id, prefs)
                switchTab(1)
                ChatStore.appendMessage(this@MainActivity, currentChatId, "user", promptText)
                loadChat(currentChatId, prefs)
                askTwix(promptText, prefs)
            }
        }

        box.addView(moduleCard("NOMAD SCULPT // 3D", "Сгенерировать 3D-меш (.OBJ)", "Создание геометрии с предпросмотром на пол-экрана и импортом в Nomad Sculpt", colCyan, colCard, "Создай детализированную 3D-модель в формате .OBJ для импорта в Nomad Sculpt"))
        box.addView(moduleCard("EDITORIAL WEB // CODE", "Собрать полный лендинг", "Расширенный контекст 32K токенов: полный самодостаточный HTML/CSS/JS без обрывов", colOrange, colEvergreen, "Сверстай полный современный лендинг с анимациями, швейцарской типографикой и интерактивными блоками в одном HTML-файле"))
        box.addView(moduleCard("VISUAL SYNTHESIS", "Концепт-арт и референсы", "Генерация серии визуальных концептов по текстовому описанию", colSapphire, colCard, "Сгенерируй 2 концепт-арта в стиле космического нео-брутализма и пиксель-арта"))
        addView(box)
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

            drawerContent.addView(TextView(this).apply { text = "← ВСЕ ПРОЕКТЫ"; setTextColor(colCyan); textSize = 12f; typeface = Typeface.MONOSPACE; setPadding(0, 0, 0, 18); setOnClickListener { openProjectFolderId = null; refreshDrawer() } })
            drawerContent.addView(TextView(this).apply { text = "📁 ${proj.name}"; setTextColor(colFrozen); textSize = 18f; typeface = Typeface.SERIF; setPadding(0, 0, 0, 12) })

            val rulesEd = EditText(this).apply { setText(proj.rules); hint = "Правила проекта"; setTextColor(colFrozen); setHintTextColor(colMuted); background = brutalBox(colGlass, colIndigo, 8f); setPadding(18, 14, 18, 14); minLines = 2 }
            drawerContent.addView(rulesEd)
            drawerContent.addView(TextView(this).apply { text = "СОХРАНИТЬ ПРАВИЛА"; gravity = Gravity.CENTER; textSize = 11f; typeface = Typeface.MONOSPACE; setTextColor(colBg); background = brutalBox(colFrozen, colFrozen, 6f); setPadding(0, 14, 0, 14); layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 10, 0, 14) }; setOnClickListener { ChatStore.updateProject(this@MainActivity, proj.id, rulesEd.text.toString()); Toast.makeText(this@MainActivity, "Сохранено", Toast.LENGTH_SHORT).show() } })

            drawerContent.addView(TextView(this).apply { text = "ФАЙЛЫ (${proj.files.size})"; setTextColor(colMuted); textSize = 10f; typeface = Typeface.MONOSPACE; setPadding(0, 8, 0, 6) })
            for (f in proj.files) drawerContent.addView(TextView(this).apply { text = "📄 ${f.name}"; setTextColor(colFrozen); textSize = 13f; setPadding(8, 6, 8, 6) })
            drawerContent.addView(TextView(this).apply { text = "+ ДОБАВИТЬ ФАЙЛ"; gravity = Gravity.CENTER; textSize = 11f; typeface = Typeface.MONOSPACE; setTextColor(colFrozen); background = brutalBox(colIndigo, colCyan, 6f); setPadding(0, 14, 0, 14); layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 8, 0, 18) }; setOnClickListener { activeProjectForFile = proj.id; pickAttachments.launch(arrayOf("text/*", "application/*")) } })

            drawerContent.addView(TextView(this).apply { text = "+ НОВЫЙ ЧАТ В ПАПКЕ"; gravity = Gravity.CENTER; textSize = 11f; typeface = Typeface.MONOSPACE; setTextColor(Color.WHITE); background = brutalBox(colSapphire, colOrange, 6f); setPadding(0, 16, 0, 16); setOnClickListener { val c = ChatStore.createChat(this@MainActivity, proj.id, "Чат: ${proj.name}"); loadChat(c.id, prefs); switchTab(1); drawer.closeDrawer(Gravity.START) } })
            drawerContent.addView(TextView(this).apply { text = "ЧАТЫ ПАПКИ"; setTextColor(colMuted); textSize = 10f; typeface = Typeface.MONOSPACE; setPadding(0, 18, 0, 8) })
            for (c in ChatStore.getChats(this).filter { it.projectId == proj.id }) {
                drawerContent.addView(TextView(this).apply { text = "💬 ${c.title}"; setTextColor(if (c.id == currentChatId) colCyan else colFrozen); textSize = 14f; setPadding(10, 12, 10, 12); setOnClickListener { loadChat(c.id, prefs); switchTab(1); drawer.closeDrawer(Gravity.START) } })
            }
            return
        }

        drawerContent.addView(TextView(this).apply { text = "+ НОВЫЙ ЧАТ"; setTextColor(colBg); textSize = 12f; typeface = Typeface.MONOSPACE; gravity = Gravity.CENTER; background = brutalBox(colFrozen, colFrozen, 6f); setPadding(0, 16, 0, 16); setOnClickListener { val c = ChatStore.createChat(this@MainActivity, null); loadChat(c.id, prefs); switchTab(1); drawer.closeDrawer(Gravity.START) } })
        drawerContent.addView(TextView(this).apply { text = "+ НОВАЯ ПАПКА ПРОЕКТА"; setTextColor(Color.WHITE); textSize = 12f; typeface = Typeface.MONOSPACE; gravity = Gravity.CENTER; background = brutalBox(colSapphire, colCyan, 6f); setPadding(0, 16, 0, 16); layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 10, 0, 20) }; setOnClickListener { showCreateProjectDialog(prefs) } })

        drawerContent.addView(TextView(this).apply { text = "ПАПКИ ПРОЕКТОВ"; setTextColor(colMuted); textSize = 10f; typeface = Typeface.MONOSPACE; setPadding(0, 4, 0, 8) })
        for (p in ChatStore.getProjects(this)) drawerContent.addView(TextView(this).apply { text = "📁 ${p.name} →"; setTextColor(colFrozen); textSize = 14f; typeface = Typeface.SERIF; setPadding(10, 12, 10, 12); setOnClickListener { openProjectFolderId = p.id; refreshDrawer() } })

        drawerContent.addView(TextView(this).apply { text = "ОБЩИЕ ЧАТЫ"; setTextColor(colMuted); textSize = 10f; typeface = Typeface.MONOSPACE; setPadding(0, 18, 0, 8) })
        for (c in ChatStore.getChats(this).filter { it.projectId == null }) {
            drawerContent.addView(TextView(this).apply { text = "💬 ${c.title}"; setTextColor(if (c.id == currentChatId) colCyan else colFrozen); textSize = 14f; setPadding(10, 12, 10, 12); setOnClickListener { loadChat(c.id, prefs); switchTab(1); drawer.closeDrawer(Gravity.START) } })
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
            openProjectFolderId = p.id; loadChat(c.id, prefs); switchTab(1); drawer.closeDrawer(Gravity.START)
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
        attachBadge = TextView(this@MainActivity).apply { visibility = View.GONE; setTextColor(colOrange); textSize = 11f; typeface = Typeface.MONOSPACE; setPadding(16, 6, 16, 6); setOnClickListener { clearAttachment() } }
        addView(attachBadge)
        val capsule = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = brutalBox(colCard, colCyan, 10f); setPadding(18, 10, 14, 10) }
        val attachBtn = TextView(this@MainActivity).apply { text = "[+]"; textSize = 15f; typeface = Typeface.MONOSPACE; setTextColor(colCyan); setPadding(6, 8, 14, 8); setOnClickListener { activeProjectForFile = null; pickAttachments.launch(arrayOf("image/*", "text/*", "application/*")) } }
        val input = EditText(this@MainActivity).apply { hint = "Введи запрос для Твикса..."; setHintTextColor(colMuted); setTextColor(colFrozen); background = null; textSize = 14f; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        val sendBtn = TextView(this@MainActivity).apply {
            text = "→"; textSize = 18f; typeface = Typeface.MONOSPACE; setTextColor(colBg); gravity = Gravity.CENTER; background = brutalBox(colFrozen, colOrange, 8f); layoutParams = LinearLayout.LayoutParams(72, 68)
            setOnClickListener {
                animatePulse(this)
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
        val bubble = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = brutalBox(colSapphire, colFrozen, 10f); setPadding(20, 16, 20, 16) }
        if (imagePaths.isNotEmpty()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 0, 0, if (text.isNotEmpty()) 12 else 0) }
            for (path in imagePaths) BitmapFactory.decodeFile(path)?.let { bmp -> row.addView(ImageView(this).apply { setImageBitmap(bmp); scaleType = ImageView.ScaleType.CENTER_CROP; layoutParams = LinearLayout.LayoutParams(210, 210).apply { setMargins(0, 0, 10, 0) } }) }
            bubble.addView(HorizontalScrollView(this).apply { addView(row) })
        }
        if (text.isNotEmpty()) bubble.addView(TextView(this).apply { this.text = text; setTextColor(Color.WHITE); textSize = 14f })

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END; setPadding(0, 6, 4, 0) }
        fun act(lbl: String, fn: () -> Unit) = TextView(this).apply { this.text = lbl; textSize = 10f; typeface = Typeface.MONOSPACE; setTextColor(colMuted); setPadding(16, 4, 4, 4); setOnClickListener { fn() } }
        actions.addView(act("EDIT") {
            val ed = EditText(this).apply { setText(text) }
            AlertDialog.Builder(this).setTitle("Изменить сообщение").setView(ed).setPositiveButton("Отправить") { _, _ ->
                val nt = ed.text.toString().trim()
                if (nt.isNotEmpty()) { ChatStore.editMessageAndTrimAfter(this, currentChatId, msgIndex, nt); loadChat(currentChatId, prefs); askTwix(nt, prefs) }
            }.setNegativeButton("Отмена", null).show()
        })
        actions.addView(act("COPY") { (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("User", text)); Toast.makeText(this, "Скопировано", Toast.LENGTH_SHORT).show() })
        actions.addView(act("DEL") { ChatStore.deleteMessage(this, currentChatId, msgIndex); loadChat(currentChatId, prefs) })

        wrap.addView(bubble); wrap.addView(actions); messagesBox.addView(wrap)
        chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }
    private fun addBotBubble(msgIndex: Int, rawReply: String, prefs: SharedPreferences) {
        val cleanNoSave = VaultManager.cleanReply(rawReply)
        val blocks = ArtifactPreview.extractCodeBlocks(cleanNoSave)
        val imgPrompts = ArtifactPreview.extractImagePrompts(cleanNoSave)
        val pureText = ArtifactPreview.stripTagsAndCode(cleanNoSave)

        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 10, 20, 14) }
        if (pureText.isNotEmpty()) {
            wrap.addView(TextView(this).apply { text = pureText; setTextColor(colFrozen); textSize = 14f; setLineSpacing(6f, 1f) })
        }

        for (block in blocks) {
            val fileCard = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = brutalBox(colCard, colOrange, 10f); setPadding(22, 18, 22, 18)
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 12, 0, 6) }
                setOnClickListener { animatePulse(this); ArtifactPreview.openWindow(this@MainActivity, block) { b -> pendingExportBlock = b; exportFileLauncher.launch(b.fileName) } }
            }
            val icon = when { block.is3D -> "🧊"; block.isInteractive -> "🌐"; else -> "📄" }
            fileCard.addView(TextView(this).apply { text = "$icon  ${block.fileName}"; setTextColor(colFrozen); typeface = Typeface.MONOSPACE; textSize = 13f; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
            fileCard.addView(TextView(this).apply { text = "PREVIEW →"; setTextColor(colOrange); textSize = 11f; typeface = Typeface.MONOSPACE })
            wrap.addView(fileCard)
        }

        if (imgPrompts.isNotEmpty()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 12, 0, 6) }
            imgPrompts.forEachIndexed { idx, p ->
                val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; layoutParams = LinearLayout.LayoutParams(340, 340).apply { setMargins(0, 0, 12, 0) }; setBackgroundColor(colIndigo) }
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
        fun act(lbl: String, fn: () -> Unit) = TextView(this).apply { text = lbl; textSize = 10f; typeface = Typeface.MONOSPACE; setTextColor(colMuted); setPadding(0, 4, 20, 4); setOnClickListener { fn() } }
        actions.addView(act("↻ RETRY") {
            val session = ChatStore.getChats(this).find { it.id == currentChatId } ?: return@act
            val prevUserIdx = (msgIndex - 1).coerceAtLeast(0)
            if (prevUserIdx < session.messages.length()) {
                val uTxt = session.messages.getJSONObject(prevUserIdx).getString("text")
                ChatStore.editMessageAndTrimAfter(this, currentChatId, prevUserIdx, uTxt)
                loadChat(currentChatId, prefs); askTwix(uTxt, prefs)
            }
        })
        actions.addView(act("CONTINUE →") {
            val contPrompt = "Продолжи код ровно с того места, где оборвался предыдущий ответ, не повторяй начало"
            ChatStore.appendMessage(this, currentChatId, "user", contPrompt)
            loadChat(currentChatId, prefs); askTwix(contPrompt, prefs)
        })
        actions.addView(act("COPY") { (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Twix", cleanNoSave)); Toast.makeText(this, "Скопировано", Toast.LENGTH_SHORT).show() })
        actions.addView(act("DEL") { ChatStore.deleteMessage(this, currentChatId, msgIndex); loadChat(currentChatId, prefs) })

        wrap.addView(actions); messagesBox.addView(wrap); chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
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
            loadedModels.clear()
            loadedModels.add("Укажи URL в SYS")
            modelAdapter.notifyDataSetChanged()
            return
        }

        if (key.isBlank() && provIdx < 4) {
            loadedModels.clear()
            loadedModels.add("Введи ключ в SYS")
            modelAdapter.notifyDataSetChanged()
            return
        }

        if (provIdx == 0) {
            loadedModels.clear()
            loadedModels.addAll(listOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash", "gemini-2.0-flash-lite"))
            modelAdapter.notifyDataSetChanged()
            val savedModel = prefs.getString("selected_model_0", "")
            modelSpinner.setSelection(loadedModels.indexOf(savedModel).coerceAtLeast(0))
            if (!silent) Toast.makeText(this, "Готово: Google Gemini подключен", Toast.LENGTH_SHORT).show()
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
    private fun askTwix(prompt: String, prefs: SharedPreferences) {
        val provIdx = prefs.getInt("provider_idx", 0)
        val key = getKeyForProvider(prefs, provIdx)
        val baseUrl = getBaseUrl(prefs, provIdx)

        if (baseUrl.isBlank()) { Toast.makeText(this, "Укажи URL в SYS", Toast.LENGTH_SHORT).show(); return }
        if (key.isBlank() && provIdx < 4) { Toast.makeText(this, "Введи API-ключ в SYS", Toast.LENGTH_SHORT).show(); return }

        val model = (modelSpinner.selectedItem as? String)?.takeIf { it.isNotBlank() } ?: prefs.getString("selected_model_$provIdx", "") ?: ""
        if (model.isBlank() || model.startsWith("Введи") || model.startsWith("Нет") || model.startsWith("Укажи")) {
            Toast.makeText(this, "Выбери модель сверху", Toast.LENGTH_SHORT).show(); return
        }
        prefs.edit().putString("selected_model_$provIdx", model).apply()

        val session = ChatStore.getChats(this).find { it.id == currentChatId }
        val proj = if (session?.projectId != null) ChatStore.getProjects(this).find { it.id == session.projectId } else null
        val pBlock = if (proj != null) "\nПРОЕКТ (${proj.name}):\n${proj.rules}\n" + proj.files.joinToString("\n") { "=== ${it.name} ===\n${it.content}" } + ChatStore.getProjectSharedHistory(this, proj.id, currentChatId) else ""
        val sys = VaultManager.systemPrompt + "\nВАЖНО: Никогда не обрывай HTML, CSS, JS и 3D-код на середине — пиши полный, завершённый код от начала до конца без сокращений.\n" + VaultManager.readMemoryCompact(this) + pBlock

        val imgsB64 = pendingImagesB64.toList()
        val imgsPaths = pendingImagePaths.toList()
        val filesTxt = pendingFileTexts.joinToString("\n\n")
        val docsSnapshot = pendingDocs.toList()
        clearAttachment()

        val loaderView = PulseLoaderView(this).apply { layoutParams = LinearLayout.LayoutParams(-1, 84) }
        val streamTv = TextView(this).apply { setTextColor(colFrozen); textSize = 14f; setLineSpacing(6f, 1f); setPadding(0, 10, 20, 14); visibility = View.GONE }
        messagesBox.addView(loaderView); messagesBox.addView(streamTv)
        chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }

        val chatUrl = if (provIdx == 0 && key.startsWith("AIza")) "$baseUrl/chat/completions?key=$key" else "$baseUrl/chat/completions"

        CoroutineScope(Dispatchers.IO).launch {
            val webCtx = if (WebSearch.needsSearch(prompt)) WebSearch.search(prompt) else ""
            val finalSys = if (webCtx.isNotEmpty()) "$sys\n\n$webCtx" else sys
            val fullAcc = StringBuilder()
            var errText = ""

            try {
                val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", finalSys))
                val hist = session?.messages ?: JSONArray()
                for (h in (hist.length() - 600).coerceAtLeast(0) until hist.length() - 1) {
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

                val payload = JSONObject().put("model", model).put("messages", msgs.put(JSONObject().put("role", "user").put("content", uContent))).put("stream", true).put("max_tokens", 32768).apply {
                    if (!useReasoning && provIdx != 0) put("reasoning_effort", "none")
                }

                val reqB = Request.Builder().url(chatUrl).post(payload.toString().toRequestBody("application/json".toMediaType()))
                if (key.isNotEmpty() && !(provIdx == 0 && key.startsWith("AIza"))) reqB.addHeader("Authorization", "Bearer $key")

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
                                val delta = json.getJSONArray("choices").getJSONObject(0).getJSONObject("delta").optString("content", "")
                                if (delta.isNotEmpty()) {
                                    fullAcc.append(delta)
                                    val previewNow = ArtifactPreview.stripTagsAndCode(VaultManager.cleanReply(fullAcc.toString()))
                                    withContext(Dispatchers.Main) {
                                        if (loaderView.visibility == View.VISIBLE) { loaderView.visibility = View.GONE; streamTv.visibility = View.VISIBLE }
                                        streamTv.text = previewNow.ifEmpty { "Генерирую код (${fullAcc.length} симв.)..." }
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
                messagesBox.removeView(loaderView); messagesBox.removeView(streamTv)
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
        orientation = LinearLayout.VERTICAL; background = brutalBox(colCard, colCyan, 10f); setPadding(12, 12, 12, 12)
        graphView = GraphView(this@MainActivity).apply { layoutParams = LinearLayout.LayoutParams(-1, -1) }
        addView(graphView)
    }

    private fun buildSet(prefs: SharedPreferences) = ScrollView(this).apply {
        val box = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; background = brutalBox(colCard, colIndigo, 12f); setPadding(22, 22, 22, 22) }

        box.addView(TextView(this@MainActivity).apply { text = "ACTIVE PROVIDER // ВЫБОР СПИСКА МОДЕЛЕЙ"; setTextColor(colCyan); textSize = 11f; typeface = Typeface.MONOSPACE; setPadding(0, 0, 0, 8) })

        val keyEd = EditText(this@MainActivity).apply {
            hint = "API-ключ для выбранного провайдера"; setHintTextColor(colMuted); setTextColor(colFrozen); background = brutalBox(colBg, colIndigo, 8f); setPadding(20, 14, 20, 14)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 10, 0, 14) }
        }

        val provSpin = Spinner(this@MainActivity).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, providers)
            setSelection(prefs.getInt("provider_idx", 0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    (v as? TextView)?.setTextColor(colFrozen)
                    prefs.edit().putInt("provider_idx", pos).apply()
                    keyEd.setText(getKeyForProvider(prefs, pos))
                    fetchModelsFromApi(prefs, silent = true)
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        box.addView(provSpin)
        box.addView(keyEd)

        box.addView(TextView(this@MainActivity).apply { text = "CUSTOM ENDPOINTS // 2 НЕЗАВИСИМЫХ URL"; setTextColor(colOrange); textSize = 11f; typeface = Typeface.MONOSPACE; setPadding(0, 8, 0, 6) })

        val url1Ed = EditText(this@MainActivity).apply {
            hint = "URL #1 (например .../v1)"; setHintTextColor(colMuted); setTextColor(colCyan); background = brutalBox(colBg, colIndigo, 8f); setPadding(18, 12, 18, 12)
            setText(prefs.getString("custom_url_1", ""))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 4, 0, 6) }
        }
        val key1Ed = EditText(this@MainActivity).apply {
            hint = "Ключ для URL #1 (если нужен)"; setHintTextColor(colMuted); setTextColor(colFrozen); background = brutalBox(colBg, colIndigo, 8f); setPadding(18, 12, 18, 12)
            setText(prefs.getString("key_prov_4", ""))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, 12) }
        }

        val url2Ed = EditText(this@MainActivity).apply {
            hint = "URL #2 (второй сервер .../v1)"; setHintTextColor(colMuted); setTextColor(colCyan); background = brutalBox(colBg, colIndigo, 8f); setPadding(18, 12, 18, 12)
            setText(prefs.getString("custom_url_2", ""))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 4, 0, 6) }
        }
        val key2Ed = EditText(this@MainActivity).apply {
            hint = "Ключ для URL #2 (если нужен)"; setHintTextColor(colMuted); setTextColor(colFrozen); background = brutalBox(colBg, colIndigo, 8f); setPadding(18, 12, 18, 12)
            setText(prefs.getString("key_prov_5", ""))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, 14) }
        }

        box.addView(url1Ed); box.addView(key1Ed); box.addView(url2Ed); box.addView(key2Ed)

        box.addView(TextView(this@MainActivity).apply {
            text = "SAVE ALL & LOAD MODELS"; gravity = Gravity.CENTER; typeface = Typeface.MONOSPACE; textSize = 12f; setTextColor(colBg)
            background = brutalBox(colFrozen, colOrange, 8f); setPadding(0, 18, 0, 18)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 6, 0, 18) }
            setOnClickListener {
                animatePulse(this)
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
            text = "▶ START PORTAL"; gravity = Gravity.CENTER; textSize = 11f; typeface = Typeface.MONOSPACE; setTextColor(Color.WHITE)
            background = brutalBox(colSapphire, colCyan, 8f); setPadding(0, 16, 0, 16)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(0, 0, 8, 0) }
            setOnClickListener {
                animatePulse(this)
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 101)
                } else launchPortalSafely()
            }
        })
        portalRow.addView(TextView(this@MainActivity).apply {
            text = "■ STOP PORTAL"; gravity = Gravity.CENTER; textSize = 11f; typeface = Typeface.MONOSPACE; setTextColor(colFrozen)
            background = brutalBox(colIndigo, colOrange, 8f); setPadding(0, 16, 0, 16)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(8, 0, 0, 0) }
            setOnClickListener {
                animatePulse(this)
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
    private fun brutalBox(fill: Int, strokeCol: Int, radius: Float) = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = radius; setColor(fill); setStroke(2, strokeCol) }

    class PixelGridBackdropView(context: Context) : View(context) {
        private val linePaint = Paint().apply { color = Color.parseColor("#18D9FCED"); strokeWidth = 1f }
        private val crossPaint = Paint().apply { color = Color.parseColor("#55FF5E1A"); strokeWidth = 2f }
        private var pulseAlpha = 60

        init {
            ValueAnimator.ofInt(30, 130).apply {
                duration = 2400; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE
                interpolator = LinearInterpolator()
                addUpdateListener { pulseAlpha = it.animatedValue as Int; crossPaint.alpha = pulseAlpha; invalidate() }
                start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            val step = 120f
            var x = step
            while (x < width) {
                canvas.drawLine(x, 0f, x, height.toFloat(), linePaint)
                var y = step
                while (y < height) {
                    if (((x + y).toInt() / 120) % 3 == 0) {
                        canvas.drawLine(x - 6f, y, x + 6f, y, crossPaint)
                        canvas.drawLine(x, y - 6f, x, y + 6f, crossPaint)
                    }
                    y += step
                }
                x += step
            }
        }
    }
}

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
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.drawerlayout.widget.DrawerLayout
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

class MainActivity : AppCompatActivity() {

    private val loadedModels = mutableListOf<String>()
    private lateinit var modelAdapter: ArrayAdapter<String>

    private val colVoid = Color.parseColor("#040906")
    private val colEvergreen = Color.parseColor("#07240F")
    private val colCard = Color.parseColor("#E607240F")
    private val colGlass = Color.parseColor("#CC0D2E1C")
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

    private lateinit var splitContainer: LinearLayout
    private lateinit var splitWebView: WebView
    private lateinit var splitTitleTv: TextView
    private var splitCurrentBlocks: List<ArtifactPreview.CodeBlock> = emptyList()
    private var pendingZipBlocks: List<ArtifactPreview.CodeBlock> = emptyList()

    private lateinit var tabHome: View
    private lateinit var tabChat: View
    private lateinit var tabObs: View
    private lateinit var tabSet: View
    private val navButtons = mutableListOf<TextView>()

    private var currentChatId = ""
    private var openProjectFolderId: String? = null
    private var activeProjectForFile: String? = null
    private var useReasoning = false
    private var autoScrollEnabled = true
    private var isProgrammaticProvSelect = false

    private val pendingImagesB64 = mutableListOf<String>()
    private val pendingImagePaths = mutableListOf<String>()
    private val pendingFileTexts = mutableListOf<String>()
    private val pendingDocs = mutableListOf<VaultManager.AttachedDoc>()
    private val pendingAttachNames = mutableListOf<String>()
    inner class TwixJsBridge(private val prefs: SharedPreferences) {
        @JavascriptInterface
        fun saveToObsidian(folder: String, layer: String, title: String, summary: String, tags: String) {
            runOnUiThread {
                val tagStr = "[SAVE: " + folder + " | " + layer + " | " + title + " | " + summary + " | " + tags + "]"
                val res = VaultManager.autoUpsertNode(this@MainActivity, tagStr)
                if (res != null) Toast.makeText(this@MainActivity, res, Toast.LENGTH_SHORT).show()
            }
        }

        @JavascriptInterface
        fun send(text: String) {
            runOnUiThread {
                if (text.isNotBlank()) {
                    ChatStore.appendMessage(this@MainActivity, currentChatId, "user", text)
                    loadChat(currentChatId, prefs)
                    askTwix(text, prefs)
                }
            }
        }

        @JavascriptInterface
        fun toast(msg: String) {
            runOnUiThread { Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show() }
        }
    }

    private val exportZipLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val blocks = pendingZipBlocks
        if (uri != null && blocks.isNotEmpty()) {
            try {
                contentResolver.openOutputStream(uri)?.use { out -> ArtifactPreview.writeZipToStream(out, blocks) }
                Toast.makeText(this, "✓ Архив .ZIP сохранён в Загрузки", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, "Ошибка записи ZIP: " + e.message, Toast.LENGTH_SHORT).show()
            }
        }
        pendingZipBlocks = emptyList()
    }
    private val pickAttachments = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        if (activeProjectForFile != null) {
            for (uri in uris) {
                val name = getFileName(uri)
                val txt = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                ChatStore.addFileToProject(this, activeProjectForFile!!, name, txt)
            }
            Toast.makeText(this, "Добавлено в проект: " + uris.size, Toast.LENGTH_SHORT).show()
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
                    val f = File(imgDir, UUID.randomUUID().toString() + ".jpg").apply { writeBytes(origOut.toByteArray()) }
                    pendingImagePaths.add(f.absolutePath)

                    val scale = minOf(1024f / bmp.width, 1024f / bmp.height, 1f)
                    val scaled = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
                    val apiOut = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, 75, apiOut)
                    pendingImagesB64.add(Base64.encodeToString(apiOut.toByteArray(), Base64.NO_WRAP))
                }
            } else {
                val txt = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText().take(24000) } ?: ""
                pendingFileTexts.add("Файл (" + name + "):\n" + txt)
                pendingDocs.add(VaultManager.AttachedDoc(name, txt))
            }
        }
        if (pendingAttachNames.isNotEmpty()) {
            attachBadge.text = "[ATTACH // " + pendingAttachNames.size + "] " + pendingAttachNames.joinToString(", ") + "  ✕"
            attachBadge.visibility = View.VISIBLE
        }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val vChatId = intent.getStringExtra("open_voice_chat_id") ?: ""
        if (vChatId.isNotEmpty()) {
            val prefs = getSharedPreferences("twix_prefs", MODE_PRIVATE)
            loadChat(vChatId, prefs); switchTab(1)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("twix_prefs", MODE_PRIVATE)
        drawer = DrawerLayout(this)

        val bgFrame = FrameLayout(this)
        bgFrame.addView(FluidAuraView(this).apply { layoutParams = FrameLayout.LayoutParams(-1, -1) })

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(22, 18, 22, 16) }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = glassPill(colCard, colIndigo); setPadding(18, 10, 14, 10)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 10 }
        }

        val menuBtn = TextView(this).apply {
            text = "☰"; setTextColor(colFrozen); textSize = 19f; setPadding(8, 4, 16, 4)
            setOnClickListener { tapSpring(this); refreshDrawer(); drawer.openDrawer(Gravity.START) }
        }
        headerTitle = TextView(this).apply {
            text = "✦ TVIX // STUDIO"; setTextColor(colFrozen); textSize = 14f; typeface = Typeface.MONOSPACE
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        thinkBtn = TextView(this).apply {
            text = "⚡ FAST"; textSize = 10f; typeface = Typeface.MONOSPACE; setTextColor(colFrozen); background = glassPill(colIndigo, colCyan)
            setPadding(16, 10, 16, 10); layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = 8 }
            setOnClickListener {
                useReasoning = !useReasoning
                text = if (useReasoning) "✦ DEEP" else "⚡ FAST"
                background = glassPill(if (useReasoning) colSapphire else colIndigo, if (useReasoning) colFrozen else colCyan)
                tapSpring(this)
            }
        }
        providerSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, TwixApiClient.providers)
            background = glassPill(colEvergreen, colIndigo)
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = 8 }
            setSelection(prefs.getInt("provider_idx", 0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    (v as? TextView)?.apply { setTextColor(colCyan); textSize = 11f; typeface = Typeface.MONOSPACE }
                    if (isProgrammaticProvSelect) { isProgrammaticProvSelect = false; return }
                    prefs.edit().putInt("provider_idx", pos).apply()
                    reloadModels(prefs, silent = true)
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }

        modelAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, loadedModels)
        modelSpinner = Spinner(this).apply {
            adapter = modelAdapter
            background = glassPill(colEvergreen, colCyan)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    (v as? TextView)?.apply { setTextColor(colFrozen); textSize = 11f; typeface = Typeface.MONOSPACE }
                    val pIdx = prefs.getInt("provider_idx", 0)
                    if (pos in loadedModels.indices) prefs.edit().putString("selected_model_" + pIdx, loadedModels[pos]).apply()
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }

        top.addView(menuBtn); top.addView(headerTitle); top.addView(thinkBtn); top.addView(providerSpinner); top.addView(modelSpinner)
        root.addView(top)

        val frame = FrameLayout(this).apply { layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) }
        tabHome = buildHome(prefs); tabChat = buildChat(prefs); tabObs = buildObs(); tabSet = buildSet(prefs)
        frame.addView(tabHome); frame.addView(tabChat); frame.addView(tabObs); frame.addView(tabSet)
        root.addView(frame)

        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 10, 0, 0) }
        listOf("✦ TVIX", "ЧАТ", "OBSIDIAN", "НАСТРОЙКИ").forEachIndexed { idx, label ->
            val btn = TextView(this).apply {
                text = label; gravity = Gravity.CENTER; textSize = 11f; typeface = Typeface.MONOSPACE; setTextColor(colFrozen)
                background = glassPill(colCard, colIndigo); setPadding(0, 16, 0, 16)
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(6, 0, 6, 0) }
                setOnClickListener { tapSpring(this); switchTab(idx) }
            }
            navButtons.add(btn); nav.addView(btn)
        }
        root.addView(nav); bgFrame.addView(root)

        val sideScroll = ScrollView(this).apply { setBackgroundColor(colVoid); layoutParams = DrawerLayout.LayoutParams(720, -1, Gravity.START) }
        drawerContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(28, 36, 28, 28) }
        sideScroll.addView(drawerContent); drawer.addView(bgFrame); drawer.addView(sideScroll)
        setContentView(drawer)

        reloadModels(prefs, silent = true)
        val voiceChatId = intent?.getStringExtra("open_voice_chat_id") ?: ""
        if (voiceChatId.isNotEmpty()) {
            loadChat(voiceChatId, prefs); switchTab(1)
        } else {
            val chats = ChatStore.getChats(this)
            val first = if (chats.isEmpty()) ChatStore.createChat(this, null) else chats.first()
            loadChat(first.id, prefs); switchTab(0)
        }
    }
    private fun switchTab(idx: Int) {
        val views = listOf(tabHome, tabChat, tabObs, tabSet)
        views.forEachIndexed { i, v ->
            if (i == idx) {
                v.alpha = 0f; v.translationY = 24f; v.visibility = View.VISIBLE
                v.animate().alpha(1f).translationY(0f).setDuration(280).setInterpolator(OvershootInterpolator(0.85f)).start()
            } else v.visibility = View.GONE
        }
        navButtons.forEachIndexed { i, btn ->
            val active = i == idx
            btn.background = glassPill(if (active) colFrozen else colCard, if (active) colCyan else colIndigo)
            btn.setTextColor(if (active) colEvergreen else colFrozen)
        }
        if (idx == 2) refreshObsidian()
    }

    private fun tapSpring(v: View) {
        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        v.animate().scaleX(0.93f).scaleY(0.93f).setDuration(80).withEndAction {
            v.animate().scaleX(1f).scaleY(1f).setDuration(170).setInterpolator(OvershootInterpolator(1.6f)).start()
        }.start()
    }

    private fun buildHome(prefs: SharedPreferences): View {
        return LegoMosaicHomeView(
            context = this,
            onQuickSend = { prompt ->
                val c = ChatStore.createChat(this, null, prompt.take(26))
                loadChat(c.id, prefs); switchTab(1)
                ChatStore.appendMessage(this, currentChatId, "user", prompt)
                loadChat(currentChatId, prefs); askTwix(prompt, prefs)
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

            drawerContent.addView(TextView(this).apply { text = "← [PROJECTS]"; typeface = Typeface.MONOSPACE; setTextColor(colCyan); textSize = 12f; setPadding(0, 0, 0, 14); setOnClickListener { openProjectFolderId = null; refreshDrawer() } })
            drawerContent.addView(TextView(this).apply { text = "✦ " + proj.name; setTextColor(colFrozen); textSize = 20f; typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD); setPadding(0, 0, 0, 12) })

            val rulesEd = EditText(this).apply { setText(proj.rules); hint = "Правила проекта"; setTextColor(colFrozen); setHintTextColor(colMuted); background = glassCard(colCard, colIndigo); setPadding(20, 16, 20, 16); minLines = 2 }
            drawerContent.addView(rulesEd)
            drawerContent.addView(TextView(this).apply { text = "✓ СОХРАНИТЬ ПРАВИЛА"; typeface = Typeface.MONOSPACE; gravity = Gravity.CENTER; textSize = 11f; setTextColor(colEvergreen); background = glassPill(colFrozen, colFrozen); setPadding(0, 14, 0, 14); layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 10, 0, 14) }; setOnClickListener { ChatStore.updateProject(this@MainActivity, proj.id, rulesEd.text.toString()); Toast.makeText(this@MainActivity, "Сохранено", Toast.LENGTH_SHORT).show() } })

            drawerContent.addView(TextView(this).apply { text = "[FILES // " + proj.files.size + "]"; typeface = Typeface.MONOSPACE; setTextColor(colMuted); textSize = 11f; setPadding(0, 6, 0, 6) })
            for (f in proj.files) {
                drawerContent.addView(TextView(this).apply {
                    text = "✦ " + f.name; setTextColor(colFrozen); textSize = 13f; typeface = Typeface.MONOSPACE; setPadding(12, 8, 12, 8)
                    setOnClickListener {
                        val all = proj.files.map { ArtifactPreview.CodeBlock(it.name.substringAfterLast("."), it.name, it.content, true, false) }
                        val bundle = ArtifactPreview.bundleWebFiles(all)
                        openSplitScreen(bundle?.combinedHtml ?: ArtifactPreview.wrapHtmlForPreview(f.content), all)
                        switchTab(1); drawer.closeDrawer(Gravity.START)
                    }
                })
            }
            if (proj.files.isNotEmpty()) {
                drawerContent.addView(TextView(this).apply {
                    text = "📦 СКАЧАТЬ ВЕСЬ ПРОЕКТ .ZIP"; typeface = Typeface.MONOSPACE; gravity = Gravity.CENTER; textSize = 11f; setTextColor(colEvergreen); background = glassPill(colCyan, colFrozen); setPadding(0, 14, 0, 14)
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8 }
                    setOnClickListener {
                        val all = proj.files.map { ArtifactPreview.CodeBlock(it.name.substringAfterLast("."), it.name, it.content, true, false) }
                        triggerZipSave(all)
                    }
                })
            }
            drawerContent.addView(TextView(this).apply { text = "+ ДОБАВИТЬ ФАЙЛ"; typeface = Typeface.MONOSPACE; gravity = Gravity.CENTER; textSize = 11f; setTextColor(colFrozen); background = glassPill(colIndigo, colCyan); setPadding(0, 14, 0, 14); layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 8, 0, 16) }; setOnClickListener { activeProjectForFile = proj.id; pickAttachments.launch(arrayOf("text/*", "application/*")) } })
            drawerContent.addView(TextView(this).apply { text = "+ НОВЫЙ ЧАТ В ПАПКЕ"; typeface = Typeface.MONOSPACE; gravity = Gravity.CENTER; textSize = 11f; setTextColor(Color.WHITE); background = glassPill(colSapphire, colCyan); setPadding(0, 16, 0, 16); setOnClickListener { val c = ChatStore.createChat(this@MainActivity, proj.id, "Чат: " + proj.name); loadChat(c.id, prefs); switchTab(1); drawer.closeDrawer(Gravity.START) } })
            drawerContent.addView(TextView(this).apply { text = "[CHATS]"; typeface = Typeface.MONOSPACE; setTextColor(colMuted); textSize = 11f; setPadding(0, 18, 0, 8) })
            for (c in ChatStore.getChats(this).filter { it.projectId == proj.id }) addChatRow(c, prefs)
            return
        }

        drawerContent.addView(TextView(this).apply { text = "+ НОВЫЙ ЧАТ"; typeface = Typeface.MONOSPACE; setTextColor(colEvergreen); textSize = 12f; gravity = Gravity.CENTER; background = glassPill(colFrozen, colFrozen); setPadding(0, 16, 0, 16); setOnClickListener { val c = ChatStore.createChat(this@MainActivity, null); loadChat(c.id, prefs); switchTab(1); drawer.closeDrawer(Gravity.START) } })
        drawerContent.addView(TextView(this).apply { text = "+ НОВАЯ ПАПКА ПРОЕКТА"; typeface = Typeface.MONOSPACE; setTextColor(Color.WHITE); textSize = 12f; gravity = Gravity.CENTER; background = glassPill(colSapphire, colCyan); setPadding(0, 16, 0, 16); layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 10, 0, 20) }; setOnClickListener { showCreateProjectDialog(prefs) } })

        drawerContent.addView(TextView(this).apply { text = "[PROJECTS // ПАПКИ]"; typeface = Typeface.MONOSPACE; setTextColor(colMuted); textSize = 11f; setPadding(0, 4, 0, 10) })
        for (p in ChatStore.getProjects(this)) {
            drawerContent.addView(GlassFolderCardView(this, p.name, "FILES: " + p.files.size, "PROJECT", p.accentHex, p.isPinned).apply {
                layoutParams = LinearLayout.LayoutParams(-1, 200).apply { bottomMargin = 14 }
                setOnClickListener { tapSpring(this); openProjectFolderId = p.id; refreshDrawer() }
                setOnLongClickListener { showProjectMenu(p); true }
            })
        }

        drawerContent.addView(TextView(this).apply { text = "[SESSIONS // ЧАТЫ]"; typeface = Typeface.MONOSPACE; setTextColor(colMuted); textSize = 11f; setPadding(0, 14, 0, 8) })
        for (c in ChatStore.getChats(this).filter { it.projectId == null }) addChatRow(c, prefs)
    }
    private fun addChatRow(c: ChatStore.ChatSession, prefs: SharedPreferences) {
        val prefix = if (c.isPinned) "📌 " else "✦ "
        drawerContent.addView(TextView(this).apply {
            text = prefix + c.title; setTextColor(if (c.id == currentChatId) colCyan else colFrozen); textSize = 13f
            background = if (c.id == currentChatId) glassPill(colCard, colCyan) else null; setPadding(18, 14, 18, 14)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 6 }
            setOnClickListener { loadChat(c.id, prefs); switchTab(1); drawer.closeDrawer(Gravity.START) }
            setOnLongClickListener { showChatMenu(c, prefs); true }
        })
    }

    private fun showChatMenu(c: ChatStore.ChatSession, prefs: SharedPreferences) {
        val items = arrayOf(if (c.isPinned) "📌 Открепить" else "📌 Закрепить наверху", "✎ Переименовать", "🗑 Удалить")
        AlertDialog.Builder(this).setTitle(c.title).setItems(items) { _, w ->
            when (w) {
                0 -> { ChatStore.togglePinChat(this, c.id); refreshDrawer() }
                1 -> { val ed = EditText(this).apply { setText(c.title) }; AlertDialog.Builder(this).setTitle("Новое название").setView(ed).setPositiveButton("Сохранить") { _, _ -> ChatStore.renameChat(this, c.id, ed.text.toString()); refreshDrawer(); loadChat(currentChatId, prefs) }.setNegativeButton("Отмена", null).show() }
                2 -> { ChatStore.deleteChat(this, c.id); val next = ChatStore.getChats(this).firstOrNull() ?: ChatStore.createChat(this, null); loadChat(next.id, prefs); refreshDrawer() }
            }
        }.show()
    }

    private fun showProjectMenu(p: ChatStore.Project) {
        val items = arrayOf(if (p.isPinned) "📌 Открепить" else "📌 Закрепить наверху", "✎ Переименовать", "🗑 Удалить")
        AlertDialog.Builder(this).setTitle(p.name).setItems(items) { _, w ->
            when (w) {
                0 -> { ChatStore.togglePinProject(this, p.id); refreshDrawer() }
                1 -> { val ed = EditText(this).apply { setText(p.name) }; AlertDialog.Builder(this).setTitle("Новое имя").setView(ed).setPositiveButton("Сохранить") { _, _ -> ChatStore.renameProject(this, p.id, ed.text.toString()); refreshDrawer() }.setNegativeButton("Отмена", null).show() }
                2 -> { ChatStore.deleteProject(this, p.id); refreshDrawer() }
            }
        }.show()
    }

    private fun showCreateProjectDialog(prefs: SharedPreferences) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 24, 40, 10) }
        val nameEd = EditText(this).apply { hint = "Название папки" }
        val rulesEd = EditText(this).apply { hint = "Правила проекта"; minLines = 3 }
        box.addView(nameEd); box.addView(rulesEd)
        AlertDialog.Builder(this).setTitle("Новая папка проекта").setView(box).setPositiveButton("Создать") { _, _ ->
            val n = nameEd.text.toString().trim().ifEmpty { "Проект" }
            val p = ChatStore.addProject(this, n, rulesEd.text.toString().trim(), listOf("#3B3664", "#405FFA", "#09BBC8").random())
            val c = ChatStore.createChat(this, p.id, "Чат: " + n)
            openProjectFolderId = p.id; loadChat(c.id, prefs); switchTab(1); drawer.closeDrawer(Gravity.START)
        }.setNegativeButton("Отмена", null).show()
    }

    private fun loadChat(chatId: String, prefs: SharedPreferences) {
        currentChatId = chatId; messagesBox.removeAllViews(); autoScrollEnabled = true
        val session = ChatStore.getChats(this).find { it.id == chatId } ?: return
        val proj = if (session.projectId != null) ChatStore.getProjects(this).find { it.id == session.projectId } else null
        headerTitle.text = if (proj != null) "📁 " + proj.name else "✦ " + session.title
        for (i in 0 until session.messages.length()) {
            val m = session.messages.getJSONObject(i)
            val imgs = mutableListOf<String>()
            m.optJSONArray("images")?.let { arr -> for (j in 0 until arr.length()) imgs.add(arr.getString(j)) }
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

        attachBadge = TextView(this).apply { visibility = View.GONE; setTextColor(colCyan); textSize = 11f; typeface = Typeface.MONOSPACE; setPadding(16, 6, 16, 6); setOnClickListener { clearAttachment() } }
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
                    val head = if (nonImg.isNotEmpty()) "📎 " + nonImg.joinToString(", ") + "\n" else ""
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
            orientation = LinearLayout.VERTICAL; visibility = View.GONE; background = glassCard(colEvergreen, colCyan); setPadding(16, 14, 16, 14)
            layoutParams = LinearLayout.LayoutParams(0, -1, 1f).apply { leftMargin = 14 }
        }
        val splitTop = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(4, 0, 4, 10) }
        splitTitleTv = TextView(this).apply { text = "✦ PREVIEW"; typeface = Typeface.MONOSPACE; setTextColor(colFrozen); textSize = 12f; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        splitTop.addView(splitTitleTv)
        splitTop.addView(TextView(this).apply {
            text = "📦 .ZIP"; typeface = Typeface.MONOSPACE; setTextColor(colEvergreen); textSize = 11f; background = glassPill(colFrozen, colFrozen); setPadding(18, 8, 18, 8)
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = 10 }
            setOnClickListener { if (splitCurrentBlocks.isNotEmpty()) triggerZipSave(splitCurrentBlocks) }
        })
        splitTop.addView(TextView(this).apply { text = "✕"; setTextColor(colFrozen); textSize = 17f; setPadding(12, 4, 8, 4); setOnClickListener { splitContainer.visibility = View.GONE } })

        splitWebView = WebView(this).apply {
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            settings.apply { javaScriptEnabled = true; domStorageEnabled = true; useWideViewPort = true; loadWithOverviewMode = true }
            addJavascriptInterface(TwixJsBridge(prefs), "Twix")
            webViewClient = WebViewClient(); layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        }
        splitContainer.addView(splitTop); splitContainer.addView(splitWebView)
        splitWrapper.addView(leftChat); splitWrapper.addView(splitContainer)
        return splitWrapper
    }

    private fun triggerZipSave(blocks: List<ArtifactPreview.CodeBlock>) {
        pendingZipBlocks = blocks
        exportZipLauncher.launch("twix_project_" + (System.currentTimeMillis() % 10000) + ".zip")
    }

    private fun openSplitScreen(html: String, blocks: List<ArtifactPreview.CodeBlock>) {
        splitCurrentBlocks = blocks; splitTitleTv.text = "✦ PREVIEW // " + blocks.size + " FILE(S)"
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

    private fun renderEditorialText(container: LinearLayout, text: String) {
        for (rawLine in text.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("### ") || line.startsWith("## ") -> container.addView(TextView(this).apply {
                    this.text = line.removePrefix("### ").removePrefix("## ").replace("**", "")
                    setTextColor(colFrozen); textSize = 18f; typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD); setPadding(0, 12, 0, 6)
                })
                line.startsWith("# ") -> container.addView(TextView(this).apply {
                    this.text = line.removePrefix("# ").replace("**", "")
                    setTextColor(colCyan); textSize = 21f; typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD); setPadding(0, 14, 0, 8)
                })
                line.startsWith("> ") -> container.addView(TextView(this).apply {
                    this.text = "✦ " + line.removePrefix("> ").replace("**", "")
                    setTextColor(colCyan); textSize = 14f; background = glassCard(colGlass, colCyan); setPadding(20, 14, 20, 14)
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 6, 0, 6) }
                })
                else -> container.addView(TextView(this).apply {
                    this.text = line.replace("**", "")
                    setTextColor(colFrozen); textSize = 14f; setLineSpacing(6f, 1f); setPadding(0, 3, 0, 3)
                })
            }
        }
    }

    private fun addUserBubble(msgIndex: Int, text: String, imagePaths: List<String>, prefs: SharedPreferences) {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END; setPadding(90, 10, 0, 10) }
        val bubble = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = glassCard(colSapphire, colFrozen); setPadding(24, 16, 24, 16) }
        if (imagePaths.isNotEmpty()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 0, 0, if (text.isNotEmpty()) 12 else 0) }
            for (path in imagePaths) BitmapFactory.decodeFile(path)?.let { bmp -> row.addView(ImageView(this).apply { setImageBitmap(bmp); scaleType = ImageView.ScaleType.CENTER_CROP; layoutParams = LinearLayout.LayoutParams(200, 200).apply { rightMargin = 10 } }) }
            bubble.addView(HorizontalScrollView(this).apply { addView(row) })
        }
        if (text.isNotEmpty()) bubble.addView(TextView(this).apply { this.text = text; setTextColor(Color.WHITE); textSize = 14f })
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END; setPadding(0, 6, 4, 0) }
        fun act(lbl: String, fn: () -> Unit) = TextView(this).apply { this.text = lbl; textSize = 10f; typeface = Typeface.MONOSPACE; setTextColor(colMuted); setPadding(16, 4, 4, 4); setOnClickListener { fn() } }
        actions.addView(act("[EDIT]") {
            val ed = EditText(this).apply { setText(text) }
            AlertDialog.Builder(this).setTitle("Изменить").setView(ed).setPositiveButton("Отправить") { _, _ ->
                val nt = ed.text.toString().trim()
                if (nt.isNotEmpty()) { ChatStore.editMessageAndTrimAfter(this, currentChatId, msgIndex, nt); loadChat(currentChatId, prefs); askTwix(nt, prefs) }
            }.setNegativeButton("Отмена", null).show()
        })
        actions.addView(act("[COPY]") { (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("User", text)); Toast.makeText(this, "Скопировано", Toast.LENGTH_SHORT).show() })
        actions.addView(act("[DEL]") { ChatStore.deleteMessage(this, currentChatId, msgIndex); loadChat(currentChatId, prefs) })
        wrap.addView(bubble); wrap.addView(actions); messagesBox.addView(wrap)
        if (autoScrollEnabled) chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }
    private fun addBotBubble(msgIndex: Int, rawReply: String, prefs: SharedPreferences, animateEntrance: Boolean = true) {
        val cleanNoSave = VaultManager.cleanReply(rawReply)
        val blocks = ArtifactPreview.extractCodeBlocks(cleanNoSave)
        val quizItems = ArtifactPreview.extractQuizItems(cleanNoSave)
        val imgPrompts = ArtifactPreview.extractImagePrompts(cleanNoSave)
        val pureText = ArtifactPreview.stripTagsAndCode(cleanNoSave)

        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = glassCard(colCard, colIndigo); setPadding(24, 20, 24, 18)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 8, 12, 12) }
        }
        wrap.addView(TextView(this).apply { text = "✦ TVIX // RESPONSE"; typeface = Typeface.MONOSPACE; setTextColor(colCyan); textSize = 10f; setPadding(0, 0, 0, 8) })

        if (pureText.isNotEmpty()) renderEditorialText(wrap, pureText)

        if (quizItems.isNotEmpty()) {
            val selectedAnswers = mutableMapOf<Int, String>()
            val quizBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; background = glassCard(colGlass, colCyan); setPadding(20, 18, 20, 18)
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 12 }
            }
            quizItems.forEachIndexed { qIdx, qItem ->
                quizBox.addView(TextView(this).apply {
                    text = "✦ " + (qIdx + 1) + ". " + qItem.question; setTextColor(colFrozen); textSize = 15f; typeface = Typeface.SERIF; setPadding(0, if (qIdx == 0) 0 else 12, 0, 10)
                })
                val optionViews = mutableListOf<TextView>()
                for (opt in qItem.options) {
                    val optTv = TextView(this).apply {
                        text = "○  " + opt; setTextColor(colEvergreen); textSize = 13f; typeface = Typeface.DEFAULT_BOLD
                        background = glassPill(colFrozen, colCyan); setPadding(22, 14, 22, 14)
                        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 8 }
                    }
                    optionViews.add(optTv)
                    optTv.setOnClickListener {
                        tapSpring(optTv)
                        selectedAnswers[qIdx] = opt
                        optionViews.forEachIndexed { i, tv ->
                            val isChosen = qItem.options[i] == opt
                            tv.text = (if (isChosen) "✓  " else "○  ") + qItem.options[i]
                            tv.background = glassPill(if (isChosen) colCyan else colFrozen, if (isChosen) colFrozen else colCyan)
                        }
                    }
                    quizBox.addView(optTv)
                }
            }
            quizBox.addView(TextView(this).apply {
                text = "✓ ЗАВЕРШИТЬ ТЕСТ И ЗАПИСАТЬ В OBSIDIAN"; typeface = Typeface.MONOSPACE; gravity = Gravity.CENTER; textSize = 11f
                setTextColor(Color.WHITE); background = glassPill(colSapphire, colFrozen); setPadding(20, 16, 20, 16)
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8 }
                setOnClickListener {
                    tapSpring(this)
                    if (selectedAnswers.isEmpty()) { Toast.makeText(this@MainActivity, "Сначала выбери варианты", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
                    val summaryLines = quizItems.mapIndexedNotNull { idx, q -> selectedAnswers[idx]?.let { ans -> "• " + q.question + " → " + ans } }.joinToString("\n")
                    VaultManager.autoUpsertNode(this@MainActivity, "[SAVE: 01_Обо_мне | Профиль | Результаты теста | " + summaryLines.replace("\n", "; ") + " | #тест]")
                    val msg = "Мои ответы на тест:\n" + summaryLines
                    ChatStore.appendMessage(this@MainActivity, currentChatId, "user", msg)
                    loadChat(currentChatId, prefs)
                    askTwix(msg + "\nВсе ответы уже сохранены в Obsidian. Сделай краткий разбор без повторения вопросов.", prefs)
                }
            })
            wrap.addView(quizBox)
        }
        val webBundle = ArtifactPreview.bundleWebFiles(blocks)
        if (webBundle != null && blocks.size > 1) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = glassCard(colSapphire, colFrozen); setPadding(22, 16, 22, 16)
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 12 }
                setOnClickListener { tapSpring(this); openSplitScreen(webBundle.combinedHtml, blocks) }
            }
            row.addView(TextView(this).apply { text = "🌐 SPLIT-SCREEN (" + blocks.size + " FILE)"; typeface = Typeface.MONOSPACE; setTextColor(Color.WHITE); textSize = 12f; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
            row.addView(TextView(this).apply {
                text = "📦 .ZIP"; typeface = Typeface.MONOSPACE; setTextColor(colEvergreen); textSize = 11f; background = glassPill(colFrozen, colFrozen); setPadding(18, 10, 18, 10)
                setOnClickListener { triggerZipSave(blocks) }
            })
            wrap.addView(row)
        }

        for (block in blocks) {
            if (block.targetApp == ArtifactPreview.TargetApp.INLINE_ONLY && block.isInteractive) {
                wrap.addView(WebView(this).apply {
                    setLayerType(View.LAYER_TYPE_HARDWARE, null)
                    settings.apply { javaScriptEnabled = true; domStorageEnabled = true }
                    addJavascriptInterface(TwixJsBridge(prefs), "Twix")
                    layoutParams = LinearLayout.LayoutParams(-1, 520).apply { topMargin = 12 }
                    loadDataWithBaseURL("https://localhost/", ArtifactPreview.wrapHtmlForPreview(block.code), "text/html", "UTF-8", null)
                })
            }

            val fileCard = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = glassCard(colFrozen, colCyan); setPadding(22, 16, 22, 16)
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 10 }
                setOnClickListener { tapSpring(this); ArtifactPreview.routePreview(this@MainActivity, block, blocks) { html, all -> openSplitScreen(html, all) } }
            }
            val actLbl = when (block.targetApp) {
                ArtifactPreview.TargetApp.NOMAD_SCULPT -> "NOMAD →"
                ArtifactPreview.TargetApp.WPS_OFFICE -> "WPS →"
                ArtifactPreview.TargetApp.FIGMA -> "FIGMA →"
                ArtifactPreview.TargetApp.SPLIT_WEB -> "OPEN →"
                ArtifactPreview.TargetApp.INLINE_ONLY -> "VIEW →"
            }
            val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
            titleCol.addView(TextView(this).apply { text = block.kindBadge; setTextColor(colSapphire); textSize = 10f; typeface = Typeface.MONOSPACE })
            titleCol.addView(TextView(this).apply { text = block.fileName; setTextColor(colEvergreen); textSize = 14f; typeface = Typeface.SERIF })
            fileCard.addView(titleCol)

            fileCard.addView(TextView(this).apply {
                text = "📋"; setTextColor(colFrozen); textSize = 13f; background = glassPill(colIndigo, colIndigo); setPadding(16, 10, 16, 10)
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = 10 }
                setOnClickListener { (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(block.fileName, block.code)); Toast.makeText(this@MainActivity, "Скопировано", Toast.LENGTH_SHORT).show() }
            })
            fileCard.addView(TextView(this).apply {
                text = actLbl; setTextColor(Color.WHITE); textSize = 10f; typeface = Typeface.MONOSPACE
                background = glassPill(colEvergreen, colEvergreen); setPadding(18, 10, 18, 10)
            })
            wrap.addView(fileCard)
        }

        if (imgPrompts.isNotEmpty()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 14, 0, 6) }
            imgPrompts.forEachIndexed { idx, p ->
                val imgBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = glassCard(colGlass, colCyan); setPadding(12, 12, 12, 12); layoutParams = LinearLayout.LayoutParams(380, -2).apply { rightMargin = 14 } }
                val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; layoutParams = LinearLayout.LayoutParams(-1, 360); setBackgroundColor(colIndigo) }
                val statusBtn = TextView(this).apply {
                    text = "✦ RENDERING ART..."; gravity = Gravity.CENTER; textSize = 10f; typeface = Typeface.MONOSPACE; setTextColor(colEvergreen)
                    background = glassPill(colFrozen, colFrozen); setPadding(12, 10, 12, 10); layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8 }
                }
                imgBox.addView(iv); imgBox.addView(statusBtn); row.addView(imgBox)
                CoroutineScope(Dispatchers.Main).launch {
                    val localPath = TwixApiClient.generateHighResImage(this@MainActivity, prefs, p, idx + 101)
                    if (localPath != null) {
                        BitmapFactory.decodeFile(localPath)?.let { iv.setImageBitmap(it) }
                        iv.setOnClickListener { ArtifactPreview.openLocalImageFullscreen(this@MainActivity, localPath, p) }
                        statusBtn.text = "📥 SAVE TO GALLERY"
                        statusBtn.setOnClickListener { val ok = ArtifactPreview.saveLocalFileToGallery(this@MainActivity, localPath); statusBtn.text = if (ok) "✓ SAVED" else "✕ ERROR" }
                    } else statusBtn.text = "✕ CHECK API / VPN"
                }
            }
            wrap.addView(HorizontalScrollView(this).apply { addView(row) })
        }

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 12, 0, 0) }
        fun act(lbl: String, fn: () -> Unit) = TextView(this).apply { text = lbl; textSize = 10f; typeface = Typeface.MONOSPACE; setTextColor(colMuted); setPadding(0, 4, 22, 4); setOnClickListener { fn() } }
        actions.addView(act("[RETRY]") {
            val session = ChatStore.getChats(this).find { it.id == currentChatId } ?: return@act
            val prevIdx = (msgIndex - 1).coerceAtLeast(0)
            if (prevIdx < session.messages.length()) { val uTxt = session.messages.getJSONObject(prevIdx).getString("text"); ChatStore.editMessageAndTrimAfter(this, currentChatId, prevIdx, uTxt); loadChat(currentChatId, prefs); askTwix(uTxt, prefs) }
        })
        actions.addView(act("[COPY]") { (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Twix", cleanNoSave)); Toast.makeText(this, "Скопировано", Toast.LENGTH_SHORT).show() })
        actions.addView(act("[DEL]") { ChatStore.deleteMessage(this, currentChatId, msgIndex); loadChat(currentChatId, prefs) })
        wrap.addView(actions)

        if (animateEntrance) { wrap.alpha = 0f; wrap.translationY = 22f; wrap.animate().alpha(1f).translationY(0f).setDuration(260).setInterpolator(OvershootInterpolator(0.9f)).start() }
        messagesBox.addView(wrap)
        if (autoScrollEnabled) chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }
        private fun reloadModels(prefs: SharedPreferences, silent: Boolean = false) {
        val provIdx = prefs.getInt("provider_idx", 0)
        CoroutineScope(Dispatchers.Main).launch {
            val models = TwixApiClient.fetchModels(prefs)
            loadedModels.clear(); loadedModels.addAll(models); modelAdapter.notifyDataSetChanged()
            val saved = prefs.getString("selected_model_" + provIdx, "") ?: ""
            modelSpinner.setSelection(loadedModels.indexOf(saved).coerceAtLeast(0))
            if (!silent) Toast.makeText(this@MainActivity, "Моделей: " + models.size, Toast.LENGTH_SHORT).show()
        }
    }

    private fun askTwix(prompt: String, prefs: SharedPreferences) {
        val provIdx = prefs.getInt("provider_idx", 0)
        var model = (modelSpinner.selectedItem as? String)?.takeIf { it.isNotBlank() } ?: prefs.getString("selected_model_" + provIdx, "") ?: ""
        if (model.isBlank() || model.startsWith("Введи") || model.startsWith("Нет") || model.startsWith("Укажи") || model.startsWith("Ошибка") || model.startsWith("Google:") || model.startsWith("Сеть:")) {
            Toast.makeText(this, "Выбери рабочую модель сверху", Toast.LENGTH_SHORT).show(); return
        }
        prefs.edit().putString("selected_model_" + provIdx, model).apply()

        val imgsB64 = pendingImagesB64.toList(); val imgsPaths = pendingImagePaths.toList()
        val filesTxt = pendingFileTexts.joinToString("\n\n"); val docsSnapshot = pendingDocs.toList()
        clearAttachment()

        val (routed, reason) = TwixApiClient.routeModelForTask(prompt, model, loadedModels, provIdx, imgsB64.isNotEmpty(), prefs.getBoolean("auto_route_models", true))
        model = routed
        if (reason.isNotEmpty()) Toast.makeText(this, reason, Toast.LENGTH_SHORT).show()

        val session = ChatStore.getChats(this).find { it.id == currentChatId }
        val loaderView = PulseLoaderView(this).apply { layoutParams = LinearLayout.LayoutParams(-1, 80) }
        val liveCounterTv = TextView(this).apply { setTextColor(colCyan); textSize = 11f; typeface = Typeface.MONOSPACE; background = glassPill(colCard, colIndigo); setPadding(20, 10, 20, 10); visibility = View.GONE; layoutParams = LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = 8 } }
        val streamTv = TextView(this).apply { setTextColor(colFrozen); textSize = 14f; setLineSpacing(6f, 1f); setPadding(0, 6, 20, 14); visibility = View.GONE }
        messagesBox.addView(loaderView); messagesBox.addView(liveCounterTv); messagesBox.addView(streamTv)
        if (autoScrollEnabled) chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }

        CoroutineScope(Dispatchers.Main).launch {
            val finalAns = TwixApiClient.streamChatCompletion(this@MainActivity, prefs, provIdx, model, loadedModels, useReasoning, session, prompt, filesTxt, imgsB64) { acc, status ->
                withContext(Dispatchers.Main) {
                    if (loaderView.visibility == View.VISIBLE) { loaderView.visibility = View.GONE; liveCounterTv.visibility = View.VISIBLE; streamTv.visibility = View.VISIBLE }
                    liveCounterTv.text = status
                    val previewTxt = ArtifactPreview.stripTagsAndCode(VaultManager.cleanReply(acc))
                    streamTv.text = previewTxt.ifEmpty { "BUILDING ARTIFACT..." }
                    if (autoScrollEnabled) chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
                }
            }
            messagesBox.removeView(loaderView); messagesBox.removeView(liveCounterTv); messagesBox.removeView(streamTv)

            Regex("\\[TAP:\\s*(\\d+)\\s*,\\s*(\\d+)\\]").findAll(finalAns).forEach { m ->
                TwixAccessibilityService.instance?.clickAt(m.groupValues[1].toFloat(), m.groupValues[2].toFloat())
            }
            Regex("\\[SWIPE:\\s*([^\\]]+)\\]").findAll(finalAns).forEach { m ->
                TwixAccessibilityService.instance?.swipeDirection(m.groupValues[1].trim())
            }

            val cleanAns = finalAns.replace(Regex("\\[(TAP|SWIPE):[^\\]]+\\]"), "").trim()
            ChatStore.appendMessage(this@MainActivity, currentChatId, "assistant", cleanAns)
            loadChat(currentChatId, prefs)

            val blocks = ArtifactPreview.extractCodeBlocks(cleanAns)
            val bundle = ArtifactPreview.bundleWebFiles(blocks)
            if (bundle != null && blocks.size >= 2) {
                openSplitScreen(bundle.combinedHtml, blocks)
            } else if (blocks.any { it.is3D }) {
                val b3d = blocks.first { it.is3D }
                openSplitScreen(ArtifactPreview.buildRenderableHtmlForBlock(b3d, blocks), blocks)
            }

            val saved = VaultManager.autoUpsertNode(this@MainActivity, cleanAns, imgsPaths, docsSnapshot)
            if (saved != null) Toast.makeText(this@MainActivity, saved, Toast.LENGTH_SHORT).show()
        }
    }

    private fun buildObs() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = glassCard(colCard, colCyan); setPadding(14, 14, 14, 14)
        graphView = GraphView(this@MainActivity).apply { layoutParams = LinearLayout.LayoutParams(-1, -1) }
        addView(graphView)
    }
    private fun buildSet(prefs: SharedPreferences) = ScrollView(this).apply {
        val box = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; background = glassCard(colCard, colIndigo); setPadding(26, 26, 26, 26) }
        box.addView(TextView(this@MainActivity).apply { text = "✦ API & NEURAL PROVIDERS"; setTextColor(colCyan); textSize = 15f; typeface = Typeface.MONOSPACE; setPadding(0, 0, 0, 12) })
        box.addView(TextView(this@MainActivity).apply { text = "1. ПРОВАЙДЕР:"; typeface = Typeface.MONOSPACE; setTextColor(colMuted); textSize = 11f; setPadding(4, 0, 0, 6) })

        val keyEd = EditText(this@MainActivity).apply { hint = "API-ключ выбранного провайдера"; setHintTextColor(colMuted); setTextColor(colFrozen); background = glassPill(colEvergreen, colIndigo); setPadding(24, 16, 24, 16); layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 8, 0, 18) } }
        val provSpin = Spinner(this@MainActivity).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, TwixApiClient.providers)
            background = glassPill(colEvergreen, colCyan); setSelection(prefs.getInt("provider_idx", 0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    (v as? TextView)?.setTextColor(colFrozen); prefs.edit().putInt("provider_idx", pos).apply()
                    keyEd.setText(TwixApiClient.getKeyForProvider(prefs, pos)); isProgrammaticProvSelect = true; providerSpinner.setSelection(pos); reloadModels(prefs, silent = true)
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        box.addView(provSpin); box.addView(TextView(this@MainActivity).apply { text = "2. API-КЛЮЧ:"; typeface = Typeface.MONOSPACE; setTextColor(colMuted); textSize = 11f; setPadding(4, 10, 0, 2) }); box.addView(keyEd)

        box.addView(TextView(this@MainActivity).apply { text = "✦ CUSTOM NODE #1"; typeface = Typeface.MONOSPACE; setTextColor(colCyan); textSize = 11f; setPadding(4, 8, 0, 4) })
        val url1Ed = EditText(this@MainActivity).apply { hint = "URL #1 (https://.../v1)"; setHintTextColor(colMuted); setTextColor(colCyan); background = glassPill(colEvergreen, colIndigo); setPadding(22, 14, 22, 14); setText(prefs.getString("custom_url_1", "")); layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 8 } }
        val key1Ed = EditText(this@MainActivity).apply { hint = "Key #1"; setHintTextColor(colMuted); setTextColor(colFrozen); background = glassPill(colEvergreen, colIndigo); setPadding(22, 14, 22, 14); setText(prefs.getString("key_prov_4", "")); layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 16 } }

        box.addView(TextView(this@MainActivity).apply { text = "✦ CUSTOM NODE #2"; typeface = Typeface.MONOSPACE; setTextColor(colCyan); textSize = 11f; setPadding(4, 4, 0, 4) })
        val url2Ed = EditText(this@MainActivity).apply { hint = "URL #2 (https://.../v1)"; setHintTextColor(colMuted); setTextColor(colCyan); background = glassPill(colEvergreen, colIndigo); setPadding(22, 14, 22, 14); setText(prefs.getString("custom_url_2", "")); layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 8 } }
        val key2Ed = EditText(this@MainActivity).apply { hint = "Key #2"; setHintTextColor(colMuted); setTextColor(colFrozen); background = glassPill(colEvergreen, colIndigo); setPadding(22, 14, 22, 14); setText(prefs.getString("key_prov_5", "")); layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 18 } }
        box.addView(url1Ed); box.addView(key1Ed); box.addView(url2Ed); box.addView(key2Ed)

        box.addView(Switch(this@MainActivity).apply {
            text = "✦ AUTO-ROUTING МОДЕЛЕЙ (CODE / 3D / VISION / ART)"; setTextColor(colFrozen); textSize = 11f; typeface = Typeface.MONOSPACE; isChecked = prefs.getBoolean("auto_route_models", true); setPadding(8, 10, 8, 12)
            setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean("auto_route_models", checked).apply() }
        })

        box.addView(TextView(this@MainActivity).apply {
            text = "✓ СОХРАНИТЬ И ОБНОВИТЬ МОДЕЛИ"; typeface = Typeface.MONOSPACE; gravity = Gravity.CENTER; textSize = 12f; setTextColor(colEvergreen); background = glassPill(colFrozen, colFrozen); setPadding(0, 18, 0, 18); layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 20 }
            setOnClickListener {
                tapSpring(this); val curProv = provSpin.selectedItemPosition
                val ed = prefs.edit().putString("custom_url_1", url1Ed.text.toString().trim()).putString("key_prov_4", key1Ed.text.toString().trim()).putString("custom_url_2", url2Ed.text.toString().trim()).putString("key_prov_5", key2Ed.text.toString().trim())
                if (curProv < 4) ed.putString("key_prov_" + curProv, keyEd.text.toString().trim())
                ed.apply(); reloadModels(prefs, silent = false)
            }
        })

        val portalRow = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
        portalRow.addView(TextView(this@MainActivity).apply {
            text = "▶ ЗАПУСТИТЬ ПОРТАЛ"; typeface = Typeface.MONOSPACE; gravity = Gravity.CENTER; textSize = 11f; setTextColor(Color.WHITE); background = glassPill(colSapphire, colCyan); setPadding(0, 16, 0, 16); layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = 8 }
            setOnClickListener { tapSpring(this); if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 101) else launchPortalSafely() }
        })
        portalRow.addView(TextView(this@MainActivity).apply {
            text = "■ ВЫКЛЮЧИТЬ ПОРТАЛ"; typeface = Typeface.MONOSPACE; gravity = Gravity.CENTER; textSize = 11f; setTextColor(colFrozen); background = glassPill(colIndigo, colCyan); setPadding(0, 16, 0, 16); layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = 8 }
            setOnClickListener { tapSpring(this); stopService(Intent(this@MainActivity, OverlayService::class.java)); Toast.makeText(this@MainActivity, "Портал выключен", Toast.LENGTH_SHORT).show() }
        })
        box.addView(portalRow); addView(box)
    }

    private fun launchPortalSafely() {
        if (!Settings.canDrawOverlays(this)) startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName)))
        else startForegroundService(Intent(this, OverlayService::class.java))
    }

    private fun refreshObsidian() { if (::graphView.isInitialized) graphView.reload() }
    private fun glassCard(fill: Int, strokeCol: Int) = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = 48f; setColor(fill); setStroke(2, strokeCol) }
    private fun glassPill(fill: Int, strokeCol: Int) = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = 48f; setColor(fill); setStroke(2, strokeCol) }
}



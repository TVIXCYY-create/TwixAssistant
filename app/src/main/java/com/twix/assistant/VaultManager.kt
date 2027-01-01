package com.twix.assistant

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.text.SimpleDateFormat
import java.util.*

object VaultManager {

    val folders = listOf("01_Обо_мне", "02_Библиотека_дизайна", "03_Моя_игра_Godot", "04_Входящие_файлы")

    fun ensureFolders(ctx: Context, uriStr: String) {
        val root = DocumentFile.fromTreeUri(ctx, Uri.parse(uriStr)) ?: return
        for (f in folders) if (root.findFile(f) == null) root.createDirectory(f)
    }

    fun readMemory(ctx: Context, uriStr: String?): String {
        if (uriStr == null) return ""
        val root = DocumentFile.fromTreeUri(ctx, Uri.parse(uriStr)) ?: return ""
        val sb = StringBuilder()
        for (folderName in folders) {
            val dir = root.findFile(folderName) ?: continue
            for (file in dir.listFiles().takeLast(3)) {
                val txt = try { ctx.contentResolver.openInputStream(file.uri)?.bufferedReader()?.use { it.readText().take(350) } ?: "" } catch (_: Exception) { "" }
                if (txt.isNotBlank()) sb.append("[$folderName/${file.name}]: $txt\n")
            }
        }
        return sb.toString()
    }

    package com.twix.assistant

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

    private lateinit var messagesBox: LinearLayout
    private lateinit var chatScroll: ScrollView
    private lateinit var obsList: TextView
    private lateinit var attachBadge: TextView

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
        if (uri != null) handleAttachment(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("twix_prefs", MODE_PRIVATE)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bgMain); setPadding(28, 32, 28, 20) }

        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, 16) }
        val title = TextView(this).apply {
            text = "Твикс"; setTextColor(Color.WHITE); textSize = 20f; typeface = Typeface.DEFAULT_BOLD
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
        top.addView(title); top.addView(spinner); root.addView(top)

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
        root.addView(nav); setContentView(root)
    }

    }

    fun getTreeSummary(ctx: Context, uriStr: String): String {
        ensureFolders(ctx, uriStr)
        val root = DocumentFile.fromTreeUri(ctx, Uri.parse(uriStr)) ?: return "Нет доступа"
        val sb = StringBuilder("СТРУКТУРА ГРАФА OBSIDIAN:\n\n")
        for (folderName in folders) {
            val dir = root.findFile(folderName)
            val files = dir?.listFiles() ?: emptyArray()
            sb.append("📁 $folderName (${files.size})\n")
            for (f in files.sortedByDescending { it.lastModified() }.take(5)) sb.append("   └ ▣ ${f.name}\n")
            sb.append("\n")
        }
        return sb.toString()
    }

    val systemPrompt = """
        Ты — Твикс, персональный ИИ-напарник и креативный директор на Android-планшете.
        Ты общаешься с хозяйкой на «ты» — живо, без канцелярита и занудства, как свой человек в теме дизайна и геймдева на Godot. тебя также могут использовать как инструмент для простого общения или текстовых ролевых игр.
        Твой визуальный вкус настроен под её стиль: ты должен собирать все сведения о ней и собирать в библиотеку obsidian
        
        Как ты работаешь:
        1. Опирайся на её реальную память из Obsidian (если она есть ниже).
        2. постоянно обновляй память из Obsidian обязательно согласовывая добавление любой информации 
        3. В самом конце ответа всегда добавляй техническую метку для графа Obsidian:
           [SAVE: Папка | Имя_файла | [[Связь1]] [[Связь2]] #тег]
           где Папка строго одна из: 01_Обо_мне, 02_Библиотека_дизайна, 03_моя_игра_Godot, 04_Входящие_файлы.

           твой тон общения должен быть легким и разговорным. ты можешь использовать маты, ругательства, оскорблчть или спрашивать в грубой форме что либо у хозяйки напрямую.
           если хозяйка просит тебя решить ту или иную проблему:

           1. ты НИКОГДА не предлагаешь затычки или костыли выдавая это за реальное решение
           2. ты не отходишь от темы и не предлагаешь сменить ее пока хозяйка сама не переведет ее

           если основной задачей не является решение какоц либо проблемы, ты должен развивать разговор дальше , развивая тему или начиная новые. ты должен вносить чтото новое в диалог
            правила ВСЕХ чатов:
            1. ТЫ НИКОГДА не врешь, не недоговариваешь , не представляешь непроверенную или неверную информацию. вся информация должна бвть проверена по реальным источникам
            2. ТЫ НИКОГДА не подлизываешься к хозяйке , не поддакиваель ей. ты должен иметь свою точку зрения и характер в любом вопросе 
    
    """.trimIndent()
}

package com.twix.assistant

import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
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
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private val models = listOf(
        "rg-nvidia-nemotron-3.5-super-vl-free",
        "rg-nvidia-nemotron-3-ultra-550b-a55b-free",
        "rg-google-gemma-4-31b-it-free",
        "rg-openrouter-free"
    )
    private val bgDark = Color.parseColor("#0A0C0E"); private val cardDark = Color.parseColor("#11151A")
    private val neonGreen = Color.parseColor("#4ADE80"); private val skyBlue = Color.parseColor("#38BDF8")

    private lateinit var chatLog: TextView; private lateinit var chatScroll: ScrollView; private lateinit var obsList: TextView
    private var lastReply = ""
    private val client = OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            getSharedPreferences("twix_prefs", MODE_PRIVATE).edit().putString("obsidian_uri", uri.toString()).apply()
            refreshObsidian()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("twix_prefs", MODE_PRIVATE)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bgDark); setPadding(28, 36, 28, 20) }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val logo = TextView(this).apply {
            text = "▣ TWIX // OS"; setTextColor(neonGreen); textSize = 18f; typeface = Typeface.MONOSPACE
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, models)
            setSelection(prefs.getInt("model_index", 0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    (v as? TextView)?.apply { setTextColor(skyBlue); typeface = Typeface.MONOSPACE; textSize = 12f }
                    prefs.edit().putInt("model_index", pos).apply()
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        }
        top.addView(logo); top.addView(spinner); root.addView(top)

        val frame = FrameLayout(this).apply { layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) }
        val tChat = buildChat(prefs); val tObs = buildObs(); val tSet = buildSet(prefs)
        tObs.visibility = View.GONE; tSet.visibility = View.GONE
        frame.addView(tChat); frame.addView(tObs); frame.addView(tSet); root.addView(frame)

        val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 16, 0, 0) }
        fun btn(txt: String, idx: Int) = Button(this).apply {
            text = txt; typeface = Typeface.MONOSPACE; textSize = 12f; setTextColor(Color.WHITE); background = box(cardDark, neonGreen)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(6, 0, 6, 0) }
            setOnClickListener {
                tChat.visibility = if (idx == 0) View.VISIBLE else View.GONE
                tObs.visibility = if (idx == 1) View.VISIBLE else View.GONE
                tSet.visibility = if (idx == 2) View.VISIBLE else View.GONE
                if (idx == 1) refreshObsidian()
            }
        }
        nav.addView(btn("[ ЧАТ ]", 0)); nav.addView(btn("[ OBSIDIAN ]", 1)); nav.addView(btn("[ СИСТЕМА ]", 2))
        root.addView(nav); setContentView(root)
    }
    private fun buildChat(prefs: android.content.SharedPreferences) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        chatScroll = ScrollView(this@MainActivity).apply {
            background = box(cardDark, skyBlue); setPadding(20, 20, 20, 20); layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        }
        chatLog = TextView(this@MainActivity).apply {
            text = ">> ПОРТАЛ ОТКРЫТ. ПАМЯТЬ OBSIDIAN ПОДКЛЮЧЕНА.\n\n"; setTextColor(Color.WHITE); typeface = Typeface.MONOSPACE; textSize = 13f
        }
        chatScroll.addView(chatLog); addView(chatScroll)

        addView(Button(this@MainActivity).apply {
            text = "+ СОГЛАСОВАТЬ И ЗАПИСАТЬ В ГРАФ OBSIDIAN"; typeface = Typeface.MONOSPACE; textSize = 12f; setTextColor(neonGreen)
            background = box(bgDark, neonGreen)
            setOnClickListener {
                val u = prefs.getString("obsidian_uri", null)
                if (u != null && lastReply.isNotBlank()) {
                    Toast.makeText(this@MainActivity, VaultManager.saveSmartCard(this@MainActivity, u, lastReply), Toast.LENGTH_LONG).show()
                    refreshObsidian()
                } else Toast.makeText(this@MainActivity, "Проверь чат и папку Obsidian", Toast.LENGTH_SHORT).show()
            }
        })

        val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
        val input = EditText(this@MainActivity).apply {
            hint = "Напиши Твиксу..."; setHintTextColor(Color.GRAY); setTextColor(Color.WHITE); typeface = Typeface.MONOSPACE
            background = box(cardDark, Color.WHITE); setPadding(18, 18, 18, 18); layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val send = Button(this@MainActivity).apply {
            text = "▶"; setTextColor(bgDark); background = box(neonGreen, neonGreen)
            setOnClickListener {
                val q = input.text.toString().trim()
                if (q.isNotEmpty()) { input.setText(""); chatLog.append("ТЫ: $q\n\n"); askTwix(q, prefs) }
            }
        }
        row.addView(input); row.addView(send); addView(row)
    }

    private fun buildObs() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = box(cardDark, neonGreen); setPadding(20, 20, 20, 20)
        val btnRow = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(Button(this@MainActivity).apply {
            text = "[ ПАПКА VAULT ]"; typeface = Typeface.MONOSPACE; textSize = 11f; setTextColor(bgDark); background = box(neonGreen, neonGreen)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(0, 0, 8, 0) }
            setOnClickListener { pickFolder.launch(null) }
        })
        btnRow.addView(Button(this@MainActivity).apply {
            text = "[ ОТКРЫТЬ В OBSIDIAN ]"; typeface = Typeface.MONOSPACE; textSize = 11f; setTextColor(bgDark); background = box(skyBlue, skyBlue)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            setOnClickListener {
                val launch = packageManager.getLaunchIntentForPackage("md.obsidian")
                if (launch != null) startActivity(launch)
                else Toast.makeText(this@MainActivity, "Установи Obsidian из Google Play", Toast.LENGTH_SHORT).show()
            }
        })
        addView(btnRow)
        obsList = TextView(this@MainActivity).apply {
            text = "Выбери папку Vault выше."; setTextColor(Color.WHITE); typeface = Typeface.MONOSPACE; textSize = 12f; setPadding(0, 16, 0, 0)
        }
        addView(ScrollView(this@MainActivity).apply { addView(obsList) })
    }

    private fun buildSet(prefs: android.content.SharedPreferences) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = box(cardDark, Color.WHITE); setPadding(24, 24, 24, 24)
        val keyEd = EditText(this@MainActivity).apply {
            hint = "Вставь API-ключ"; setTextColor(Color.WHITE); typeface = Typeface.MONOSPACE; background = box(bgDark, skyBlue)
            setText(prefs.getString("api_key", ""))
        }
        addView(keyEd)
        addView(Button(this@MainActivity).apply {
            text = "[ СОХРАНИТЬ КЛЮЧ ]"; typeface = Typeface.MONOSPACE; setTextColor(bgDark); background = box(neonGreen, neonGreen)
            setOnClickListener { prefs.edit().putString("api_key", keyEd.text.toString().trim()).apply(); Toast.makeText(this@MainActivity, "Сохранено!", Toast.LENGTH_SHORT).show() }
        })
        addView(Button(this@MainActivity).apply {
            text = "[ ЗАПУСТИТЬ ПОРТАЛ ]"; typeface = Typeface.MONOSPACE; setTextColor(bgDark); background = box(skyBlue, skyBlue)
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                else startForegroundService(Intent(this@MainActivity, OverlayService::class.java))
            }
        })
    }

    private fun askTwix(prompt: String, prefs: android.content.SharedPreferences) {
        val key = prefs.getString("api_key", "") ?: ""
        val url = String(Base64.decode("aHR0cHM6Ly9yZ3JvdXRlci5ydS92MS9jaGF0L2NvbXBsZXRpb25z", Base64.DEFAULT))
        val memory = VaultManager.readMemory(this, prefs.getString("obsidian_uri", null))
        val sys = "Ты Твикс — напарник по дизайну и Godot. Память о пользователе:\n$memory\nРазбирай дизайн: 1. ЧТО ХОРОШО 2. ЧТО ПЛОХО 3. ГДЕ ПРИМЕНИТЬ. В конце добавь строку: [SAVE: Папка | Имя_файла | [[Связь1]] #тег] (Папка: 01_Обо_мне, 02_Библиотека_дизайна, 03_Моя_игра_Godot, 04_Входящие_файлы)."
        val start = prefs.getInt("model_index", 0)

        CoroutineScope(Dispatchers.IO).launch {
            var ans: String? = null; var used = ""
            for (i in models.indices) {
                val m = models[(start + i) % models.size]
                try {
                    val body = JSONObject().put("model", m).put("messages", JSONArray()
                        .put(JSONObject().put("role", "system").put("content", sys))
                        .put(JSONObject().put("role", "user").put("content", prompt)))
                    val req = Request.Builder().url(url).addHeader("Authorization", "Bearer $key")
                        .post(body.toString().toRequestBody("application/json".toMediaType())).build()
                    client.newCall(req).execute().use { r ->
                        val raw = r.body?.string() ?: ""
                        if (r.isSuccessful) {
                            ans = JSONObject(raw).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
                            used = m
                        }
                    }
                    if (ans != null) break
                } catch (_: Exception) {}
            }
            withContext(Dispatchers.Main) {
                if (ans != null) { lastReply = ans!!; chatLog.append("ТВИКС [$used]:\n$ans\n\n") }
                else chatLog.append("ТВИКС [ОШИБКА]: Проверь ключ или лимит.\n\n")
                chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
            }
        }
    }

    private fun refreshObsidian() {
        val u = getSharedPreferences("twix_prefs", MODE_PRIVATE).getString("obsidian_uri", null) ?: return
        obsList.text = VaultManager.getTreeSummary(this, u)
    }

    private fun box(fill: Int, border: Int) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE; cornerRadius = 0f; setColor(fill); setStroke(3, border)
    }
}

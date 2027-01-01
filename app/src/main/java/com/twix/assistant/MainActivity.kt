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
            else addBotBubble(m.getString("text"), prefs, lastUserImagePaths)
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

    private fun clearAttachment() { pendingImagesB64.clear(); pendingImagePaths.clear(); pendingFileTexts.clear(); pendingAttachNames.clear(); attachBadge.visibility = View.GONE }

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
    private fun addBotBubble(rawReply: String, prefs: SharedPreferences, attachedImages: List<String> = emptyList()) {
        val cleanText = VaultManager.cleanReply(rawReply)
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 10, 36, 14) }
        val tv = TextView(this).apply { text = cleanText; setTextColor(Color.parseColor("#ECECF1")); textSize = 15f; setLineSpacing(6f, 1f) }
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 12, 0, 0) }
        actions.addView(TextView(this).apply { text = "Копировать"; textSize = 12f; setTextColor(textMuted); setPadding(0, 6, 28, 6); setOnClickListener { (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Twix", cleanText)); Toast.makeText(this@MainActivity, "Скопировано", Toast.LENGTH_SHORT).show() } })
        actions.addView(TextView(this).apply {
            text = "+ В Obsidian"; textSize = 12f; setTextColor(accentGreen); setPadding(0, 6, 24, 6)
            setOnClickListener {
                val u = prefs.getString("obsidian_uri", null)
                if (u != null) { Toast.makeText(this@MainActivity, VaultManager.saveSmartCard(this@MainActivity, u, rawReply, attachedImages), Toast.LENGTH_LONG).show(); refreshObsidian() }
                else Toast.makeText(this@MainActivity, "Сначала выбери папку во вкладке Obsidian", Toast.LENGTH_SHORT).show()
            }
        })
        wrap.addView(tv); wrap.addView(actions); messagesBox.addView(wrap); chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun askTwix(prompt: String, prefs: SharedPreferences) {
        val key = prefs.getString("api_key", "") ?: ""; val url = String(Base64.decode("aHR0cHM6Ly9yZ3JvdXRlci5ydS92MS9jaGF0L2NvbXBsZXRpb25z", Base64.DEFAULT))
        val session = ChatStore.getChats(this).find { it.id == currentChatId }
        val proj = if (session?.projectId != null) ChatStore.getProjects(this).find { it.id == session.projectId } else null
        val pBlock = if (proj != null) "\n\nПРОЕКТ (" + proj.name + "):\n" + proj.rules + "\n" + proj.files.joinToString("\n") { "=== " + it.name + " ===\n" + it.content } else ""
        val sys = VaultManager.systemPrompt + "\n\nПАМЯТЬ:\n" + VaultManager.readMemory(this, prefs.getString("obsidian_uri", null)) + pBlock
        val start = prefs.getInt("model_index", 0); val imgsB64 = pendingImagesB64.toList(); val imgsPaths = pendingImagePaths.toList(); val filesTxt = pendingFileTexts.joinToString("\n\n"); clearAttachment()
        CoroutineScope(Dispatchers.IO).launch {
            var ans: String? = null
            for (i in models.indices) {
                val m = models[(start + i) % models.size]
                try {
                    val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", sys))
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
                if (ans != null) { ChatStore.appendMessage(this@MainActivity, currentChatId, "assistant", ans!!); addBotBubble(ans!!, prefs, imgsPaths) }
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
        addView(TextView(this@MainActivity).apply { text = "Запустить кружочек поверх окон"; gravity = Gravity.CENTER; setTextColor(Color.WHITE); background = roundBox(bgUserBubble, 20f); setPadding(0, 20, 0, 20); setOnClickListener { if (!Settings.canDrawOverlays(this@MainActivity)) startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName))) else startForegroundService(Intent(this@MainActivity, OverlayService::class.java)) } })
    }

    private fun refreshObsidian() { val u = getSharedPreferences("twix_prefs", MODE_PRIVATE).getString("obsidian_uri", null) ?: return; obsList.text = VaultManager.getTreeSummary(this, u) }
    private fun roundBox(fill: Int, radius: Float) = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = radius; setColor(fill) }
}

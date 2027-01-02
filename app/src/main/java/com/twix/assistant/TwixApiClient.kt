package com.twix.assistant

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit

object TwixApiClient {

    val providers = listOf(
        "Google Gemini",
        "RGRouter",
        "OpenRouter",
        "Groq",
        "Свой URL #1",
        "Свой URL #2"
    )

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    fun getKeyForProvider(prefs: SharedPreferences, provIdx: Int): String {
        val raw = prefs.getString("key_prov_" + provIdx, "") ?: ""
        val cleaned = raw.replace(Regex("[\\s\"']+"), "")
        if (cleaned.isNotEmpty()) return cleaned
        val legacy = (prefs.getString("api_key", "") ?: "").replace(Regex("[\\s\"']+"), "")
        return when {
            provIdx == 0 && (legacy.startsWith("AIza") || legacy.startsWith("AQ.")) -> legacy
            provIdx == 1 && legacy.startsWith("rgk-") -> legacy
            else -> ""
        }
    }

    fun getBaseUrl(prefs: SharedPreferences, provIdx: Int): String {
        val gHost = "generativelanguage." + "googleapis.com"
        val rgHost = "rgrouter" + ".ru"
        val orHost = "openrouter" + ".ai"
        val grHost = "api.groq" + ".com"
        return when (provIdx) {
            0 -> "https://" + gHost + "/v1beta"
            1 -> "https://" + rgHost + "/v1"
            2 -> "https://" + orHost + "/api/v1"
            3 -> "https://" + grHost + "/openai/v1"
            4 -> (prefs.getString("custom_url_1", "") ?: "").trim().removeSuffix("/")
            else -> (prefs.getString("custom_url_2", "") ?: "").trim().removeSuffix("/")
        }
    }

    fun isWebsiteCreationRequest(prompt: String): Boolean {
        val low = prompt.lowercase()
        val hasCreate = listOf("сделай", "создай", "сверстай", "напиши", "разработай", "собери").any { low.contains(it) }
        val hasWeb = listOf("сайт", "лендинг", "веб-страниц", "веб-приложен", "интернет-магазин", "портфолио").any { low.contains(it) }
        return hasCreate && hasWeb
    }

    fun resolveVisionModel(currentModel: String, loadedModels: List<String>, provIdx: Int): String {
        if (provIdx == 0) return currentModel
        val low = currentModel.lowercase()
        val ok = low.contains("vl") || low.contains("vision") || low.contains("gpt-4o") ||
            low.contains("claude-3") || low.contains("pixtral") || low.contains("gemini") || low.contains("qwen2.5-vl")
        if (ok) return currentModel
        return loadedModels.firstOrNull {
            val m = it.lowercase()
            m.contains("vl") || m.contains("vision") || m.contains("gemini") || m.contains("gpt-4o") || m.contains("claude")
        } ?: currentModel
    }

    fun routeModelForTask(
        prompt: String,
        selectedModel: String,
        loadedModels: List<String>,
        provIdx: Int,
        hasImages: Boolean,
        autoRouteEnabled: Boolean
    ): Pair<String, String> {
        if (!autoRouteEnabled || loadedModels.isEmpty()) return selectedModel to ""
        if (hasImages) {
            val vModel = resolveVisionModel(selectedModel, loadedModels, provIdx)
            return vModel to if (vModel != selectedModel) "👁 Vision → " + vModel else ""
        }
        val low = prompt.lowercase()
        val isHeavy = listOf("3d", "obj", "nomad", "сайт", "лендинг", "игру", "игра", "figma", "макет", "код").any { low.contains(it) }
        if (isHeavy && selectedModel.contains("lite", ignoreCase = true)) {
            val better = loadedModels.firstOrNull { it.contains("pro", true) }
                ?: loadedModels.firstOrNull { it.contains("flash", true) && !it.contains("lite", true) }
            if (better != null && better != selectedModel) return better to "⚡ Сложная задача → " + better
        }
        return selectedModel to ""
    }

    suspend fun fetchModels(prefs: SharedPreferences): List<String> = withContext(Dispatchers.IO) {
        val provIdx = prefs.getInt("provider_idx", 0)
        val key = getKeyForProvider(prefs, provIdx)
        val baseUrl = getBaseUrl(prefs, provIdx)

        if (provIdx >= 4 && baseUrl.isBlank()) return@withContext listOf("Укажи URL в Настройках")
        if (key.isBlank() && provIdx < 4) return@withContext listOf("Введи ключ в Настройках")

        if (provIdx == 0) {
            try {
                val url = if (key.startsWith("AIza")) baseUrl + "/models?key=" + key else baseUrl + "/models"
                val reqB = Request.Builder().url(url)
                if (!key.startsWith("AIza")) reqB.addHeader("Authorization", "Bearer " + key)
                client.newCall(reqB.build()).execute().use { r ->
                    val raw = r.body?.string() ?: ""
                    if (!r.isSuccessful) {
                        val googleMsg = try { JSONObject(raw).optJSONObject("error")?.optString("message", "") ?: "" } catch (_: Exception) { "" }
                        val reason = when {
                            googleMsg.contains("location", true) -> "Включи VPN (регион)"
                            googleMsg.contains("API key not valid", true) -> "Неверный ключ AIza..."
                            googleMsg.isNotEmpty() -> googleMsg.take(38)
                            else -> "Код " + r.code
                        }
                        return@withContext listOf("Google: " + reason)
                    }
                    val arr = JSONObject(raw).optJSONArray("models") ?: JSONArray()
                    val valid = mutableListOf<String>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val methods = obj.optJSONArray("supportedGenerationMethods")?.toString() ?: ""
                        val id = obj.optString("name").removePrefix("models/")
                        if (methods.contains("generateContent") && id.contains("gemini") && !id.contains("tts") && !id.contains("image")) {
                            valid.add(id)
                        }
                    }
                    val sorted = valid.sortedByDescending { it.contains("3.5") || it.contains("3-") || it.contains("2.5") }
                    return@withContext if (sorted.isEmpty()) listOf("Нет доступных моделей") else sorted
                }
            } catch (e: Exception) {
                return@withContext listOf("Сеть: " + (e.message ?: "нет связи").take(28))
            }
        }

        try {
            val reqB = Request.Builder().url(baseUrl + "/models")
            if (key.isNotEmpty()) reqB.addHeader("Authorization", "Bearer " + key)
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
                    return@withContext if (list.isEmpty()) listOf("Нет моделей") else list
                }
            }
        } catch (_: Exception) {}
        return@withContext listOf("Ошибка загрузки")
    }
        suspend fun generateHighResImage(ctx: Context, prefs: SharedPreferences, prompt: String, seed: Int): String? = withContext(Dispatchers.IO) {
        val gKey = getKeyForProvider(prefs, 0)
        val gBase = getBaseUrl(prefs, 0)
        val outDir = File(ctx.filesDir, "gen_images").apply { if (!exists()) mkdirs() }

        if (gKey.startsWith("AIza")) {
            val imageModels = listOf("imagen-3.0-generate-002", "gemini-2.5-flash-image", "gemini-2.0-flash-exp-image-generation")
            for (m in imageModels) {
                try {
                    if (m.startsWith("imagen")) {
                        val url = gBase + "/models/" + m + ":predict?key=" + gKey
                        val body = JSONObject()
                            .put("instances", JSONArray().put(JSONObject().put("prompt", prompt)))
                            .put("parameters", JSONObject().put("sampleCount", 1).put("aspectRatio", "1:1"))
                        val req = Request.Builder().url(url).post(body.toString().toRequestBody("application/json".toMediaType())).build()
                        client.newCall(req).execute().use { r ->
                            if (r.isSuccessful) {
                                val b64 = JSONObject(r.body?.string() ?: "").optJSONArray("predictions")?.optJSONObject(0)?.optString("bytesBase64Encoded") ?: ""
                                if (b64.isNotEmpty()) {
                                    val file = File(outDir, "twix_" + UUID.randomUUID() + ".png")
                                    file.writeBytes(Base64.decode(b64, Base64.DEFAULT))
                                    return@withContext file.absolutePath
                                }
                            }
                        }
                    } else {
                        val url = gBase + "/models/" + m + ":generateContent?key=" + gKey
                        val body = JSONObject()
                            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "Generate a high-resolution, detailed artistic image: " + prompt)))))
                            .put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("IMAGE")))
                        val req = Request.Builder().url(url).post(body.toString().toRequestBody("application/json".toMediaType())).build()
                        client.newCall(req).execute().use { r ->
                            if (r.isSuccessful) {
                                val parts = JSONObject(r.body?.string() ?: "").optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                                if (parts != null) {
                                    for (i in 0 until parts.length()) {
                                        val b64 = parts.optJSONObject(i)?.optJSONObject("inlineData")?.optString("data") ?: ""
                                        if (b64.isNotEmpty()) {
                                            val file = File(outDir, "twix_" + UUID.randomUUID() + ".png")
                                            file.writeBytes(Base64.decode(b64, Base64.DEFAULT))
                                            return@withContext file.absolutePath
                                        }
                                    }
                                }
                            }
                        }
                    }
                } catch (_: Exception) {}
            }
        }

        val enc = URLEncoder.encode(prompt, "UTF-8")
        val s = (System.currentTimeMillis() % 100000).toInt() + seed * 997
        val urls = listOf(
            "https://image.pollinations" + ".ai/prompt/" + enc + "?width=1024&height=1024&model=turbo&nologo=true&seed=" + s,
            "https://image.pollinations" + ".ai/prompt/" + enc + "?width=768&height=768&model=flux&nologo=true&seed=" + (s + 13)
        )
        for (u in urls) {
            try {
                val req = Request.Builder().url(u).header("User-Agent", "Mozilla/5.0").build()
                client.newCall(req).execute().use { r ->
                    val bytes = r.body?.bytes()
                    if (r.isSuccessful && bytes != null && bytes.size > 15000) {
                        val file = File(outDir, "twix_" + UUID.randomUUID() + ".png")
                        file.writeBytes(bytes)
                        return@withContext file.absolutePath
                    }
                }
            } catch (_: Exception) {}
        }
        return@withContext null
    }
    private suspend fun callSingleModel(
        prefs: SharedPreferences,
        provIdx: Int,
        model: String,
        useReasoning: Boolean,
        finalSys: String,
        historyMsgs: JSONArray,
        userPrompt: String,
        imgsB64: List<String>,
        onChunk: suspend (String, String) -> Unit
    ): Pair<String, String> {
        val key = getKeyForProvider(prefs, provIdx)
        val baseUrl = getBaseUrl(prefs, provIdx)
        val acc = StringBuilder()
        var err = ""

        if (provIdx == 0) {
            val cleanModel = model.removePrefix("models/")
            val url = if (key.startsWith("AIza")) baseUrl + "/models/" + cleanModel + ":streamGenerateContent?alt=sse&key=" + key
            else baseUrl + "/models/" + cleanModel + ":streamGenerateContent?alt=sse"

            val contents = JSONArray()
            for (h in 0 until historyMsgs.length()) {
                val item = historyMsgs.getJSONObject(h)
                val gRole = if (item.getString("role") == "assistant") "model" else "user"
                contents.put(JSONObject().put("role", gRole).put("parts", JSONArray().put(JSONObject().put("text", item.getString("text")))))
            }
            val uParts = JSONArray().put(JSONObject().put("text", userPrompt))
            for (b64 in imgsB64) uParts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", b64)))
            contents.put(JSONObject().put("role", "user").put("parts", uParts))

            val body = JSONObject()
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", finalSys))))
                .put("contents", contents)
                .put("generationConfig", JSONObject().put("maxOutputTokens", 32768))

            val reqB = Request.Builder().url(url).post(body.toString().toRequestBody("application/json".toMediaType()))
            if (!key.startsWith("AIza")) reqB.addHeader("Authorization", "Bearer " + key)

            client.newCall(reqB.build()).execute().use { r ->
                if (!r.isSuccessful) {
                    err = "Ошибка Gemini (" + r.code + "): " + (r.body?.string()?.take(220) ?: "")
                } else {
                    val reader = r.body?.byteStream()?.bufferedReader()
                    var line: String?
                    while (reader?.readLine().also { line = it } != null) {
                        val l = line!!.trim()
                        if (!l.startsWith("data:")) continue
                        try {
                            val parts = JSONObject(l.removePrefix("data:").trim()).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                            if (parts != null) {
                                for (p in 0 until parts.length()) {
                                    val delta = parts.optJSONObject(p)?.optString("text", "") ?: ""
                                    if (delta.isNotEmpty()) {
                                        acc.append(delta)
                                        val lbl = if (Regex("```").findAll(acc.toString()).count() % 2 == 1) "⚡ Пишу код" else "✦ Генерирую ответ"
                                        onChunk(acc.toString(), lbl + " • " + acc.length + " симв.")
                                    }
                                }
                            }
                        } catch (_: Exception) {}
                    }
                }
            }
            return acc.toString() to err
        }

        val chatUrl = baseUrl + "/chat/completions"
        val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", finalSys))
        for (h in 0 until historyMsgs.length()) {
            val item = historyMsgs.getJSONObject(h)
            msgs.put(JSONObject().put("role", item.getString("role")).put("content", item.getString("text")))
        }
        val uContent: Any = if (imgsB64.isNotEmpty()) {
            JSONArray().put(JSONObject().put("type", "text").put("text", userPrompt)).apply {
                for (b64 in imgsB64) put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64," + b64)))
            }
        } else userPrompt

        val payload = JSONObject().put("model", model).put("messages", msgs.put(JSONObject().put("role", "user").put("content", uContent))).put("stream", true).put("max_tokens", 32768).apply {
            val lowM = model.lowercase()
            if (!useReasoning && (lowM.contains("o1") || lowM.contains("o3") || lowM.contains("r1"))) put("reasoning_effort", "none")
        }
        val reqB = Request.Builder().url(chatUrl).post(payload.toString().toRequestBody("application/json".toMediaType()))
        if (key.isNotEmpty()) reqB.addHeader("Authorization", "Bearer " + key)

        client.newCall(reqB.build()).execute().use { r ->
            if (!r.isSuccessful) {
                err = "Ошибка (" + r.code + "): " + (r.body?.string()?.take(220) ?: "")
            } else {
                val reader = r.body?.byteStream()?.bufferedReader()
                var line: String?
                while (reader?.readLine().also { line = it } != null) {
                    val l = line!!.trim()
                    if (!l.startsWith("data:")) continue
                    val dataStr = l.removePrefix("data:").trim()
                    if (dataStr == "[DONE]") break
                    try {
                        val delta = JSONObject(dataStr).getJSONArray("choices").getJSONObject(0).getJSONObject("delta").optString("content", "")
                        if (delta.isNotEmpty()) {
                            acc.append(delta)
                            val lbl = if (Regex("```").findAll(acc.toString()).count() % 2 == 1) "⚡ Пишу код" else "✦ Генерирую ответ"
                            onChunk(acc.toString(), lbl + " • " + acc.length + " симв.")
                        }
                    } catch (_: Exception) {}
                }
            }
        }
        return acc.toString() to err
    }
    suspend fun streamChatCompletion(
        ctx: Context,
        prefs: SharedPreferences,
        provIdx: Int,
        model: String,
        loadedModels: List<String>,
        useReasoning: Boolean,
        session: ChatStore.ChatSession?,
        prompt: String,
        filesTxt: String,
        imgsB64: List<String>,
        onChunk: suspend (accumulated: String, statusLabel: String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        val proj = if (session?.projectId != null) ChatStore.getProjects(ctx).find { it.id == session.projectId } else null
        val pBlock = if (proj != null && session != null) {
            "\nПРОЕКТ (" + proj.name + "):\n" + proj.rules + "\n" +
                proj.files.joinToString("\n") { "=== " + it.name + " ===\n" + it.content } +
                ChatStore.getProjectSharedHistory(ctx, proj.id, session.id)
        } else ""
        val sys = VaultManager.systemPrompt + "\n" + VaultManager.readMemoryCompact(ctx) + pBlock
        val webCtx = if (WebSearch.needsSearch(prompt) || WebSearch.needsVisualAssets(prompt)) WebSearch.search(prompt) else ""
        val finalSys = if (webCtx.isNotEmpty()) sys + "\n\n" + webCtx else sys

        val cleanHist = JSONArray()
        val rawHist = session?.messages ?: JSONArray()
        for (h in (rawHist.length() - 80).coerceAtLeast(0) until rawHist.length() - 1) {
            val item = rawHist.getJSONObject(h)
            val t = item.getString("text").replace("\u0000", "")
            if (t.isNotBlank()) cleanHist.put(JSONObject().put("role", item.getString("role")).put("text", t))
        }

        val candidates = (listOf(model) + loadedModels.filter { !it.startsWith("Ошибка") && !it.startsWith("Введи") && !it.startsWith("Нет") && !it.startsWith("Google:") && !it.startsWith("Сеть:") }).distinct().take(4)

        if (isWebsiteCreationRequest(prompt)) {
            val siteName = prompt.take(28).ifEmpty { "Веб-сайт" }
            val activeProj = proj ?: ChatStore.addProject(ctx, "🌐 " + siteName, "Авто-проект сайта: " + prompt, "#405FFA").also { newP ->
                if (session != null) ChatStore.attachChatToProject(ctx, session.id, newP.id)
            }

            suspend fun runStep(stepPrompt: String, label: String): String {
                for (m in candidates) {
                    val (res, _) = callSingleModel(prefs, provIdx, m, useReasoning, finalSys, JSONArray(), stepPrompt, emptyList()) { acc, _ ->
                        onChunk("", label + " • " + acc.length + " симв.")
                    }
                    if (res.isNotBlank()) return res
                }
                return ""
            }

            val htmlRaw = runStep(
                "Задача: " + prompt + ".\nНапиши ТОЛЬКО файл ```index.html ... ``` (без CSS и JS внутри). Обязательно подключи <link rel=\"stylesheet\" href=\"style.css\"> и <script src=\"script.js\" defer></script>. Используй только проверенные ссылки из контекста.",
                "🌐 Этап 1/3: Создаю index.html"
            )
            val htmlCode = ArtifactPreview.extractCodeBlocks(htmlRaw).firstOrNull()?.code ?: htmlRaw

            val cssRaw = runStep(
                "Вот готовый index.html:\n```html\n" + htmlCode.take(12000) + "\n```\nНапиши к нему ТОЛЬКО полный, современный и красивый ```style.css ... ``` под все классы и теги из этого HTML.",
                "🎨 Этап 2/3: Пишу стили style.css"
            )
            val cssCode = ArtifactPreview.extractCodeBlocks(cssRaw).firstOrNull()?.code ?: cssRaw

            val jsRaw = runStep(
                "Вот готовый index.html:\n```html\n" + htmlCode.take(12000) + "\n```\nНапиши к нему ТОЛЬКО полный рабочий интерактивный ```script.js ... ``` для всех кнопок, расчётов и логики.",
                "⚡ Этап 3/3: Пишу логику script.js"
            )
            val jsCode = ArtifactPreview.extractCodeBlocks(jsRaw).firstOrNull()?.code ?: jsRaw

            ChatStore.addFileToProject(ctx, activeProj.id, "index.html", htmlCode)
            ChatStore.addFileToProject(ctx, activeProj.id, "style.css", cssCode)
            ChatStore.addFileToProject(ctx, activeProj.id, "script.js", jsCode)

            return@withContext "Создала папку проекта **«" + activeProj.name + "»** и собрала внутри все 3 связанных файла:\n\n" +
                "```index.html\n" + htmlCode + "\n```\n\n" +
                "```style.css\n" + cssCode + "\n```\n\n" +
                "```script.js\n" + jsCode + "\n```"
        }

        val fullPrompt = if (filesTxt.isNotEmpty()) prompt + "\n\n" + filesTxt else prompt
        var lastErr = ""
        for (tryModel in candidates) {
            try {
                val (res, err) = callSingleModel(prefs, provIdx, tryModel, useReasoning, finalSys, cleanHist, fullPrompt, imgsB64, onChunk)
                if (res.isNotBlank()) return@withContext res
                lastErr = err
            } catch (e: Exception) {
                lastErr = "Сеть: " + e.message
            }
        }
        return@withContext lastErr.ifEmpty { "Модель не вернула ответ." }
    }
}




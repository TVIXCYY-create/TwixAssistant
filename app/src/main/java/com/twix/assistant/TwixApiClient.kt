package com.twix.assistant

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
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

    val geminiDefaultModels = listOf(
        "gemini-3.5-flash-lite",
        "gemini-3.5-flash",
        "gemini-3.5-pro",
        "gemini-2.5-flash"
    )

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    fun getKeyForProvider(prefs: SharedPreferences, provIdx: Int): String {
        val specific = prefs.getString("key_prov_" + provIdx, "") ?: ""
        if (specific.isNotEmpty()) return specific.trim()
        val legacy = prefs.getString("api_key", "") ?: ""
        return when {
            provIdx == 0 && (legacy.startsWith("AQ.") || legacy.startsWith("AIza")) -> legacy.trim()
            provIdx == 1 && legacy.startsWith("rgk-") -> legacy.trim()
            else -> ""
        }
    }

    fun getBaseUrl(prefs: SharedPreferences, provIdx: Int): String {
        val gHost = "generativelanguage." + "googleapis.com"
        val rgHost = "rgrouter" + ".ru"
        val orHost = "openrouter" + ".ai"
        val grHost = "api.groq" + ".com"
        return when (provIdx) {
            0 -> "https://" + gHost + "/v1beta/openai"
            1 -> "https://" + rgHost + "/v1"
            2 -> "https://" + orHost + "/api/v1"
            3 -> "https://" + grHost + "/openai/v1"
            4 -> (prefs.getString("custom_url_1", "") ?: "").trim().removeSuffix("/")
            else -> (prefs.getString("custom_url_2", "") ?: "").trim().removeSuffix("/")
        }
    }
    fun resolveVisionModel(currentModel: String, loadedModels: List<String>, provIdx: Int): String {
        val low = currentModel.lowercase()
        val ok = low.contains("gemini") || low.contains("vl") || low.contains("vision") ||
            low.contains("gpt-4o") || low.contains("claude-3") || low.contains("pixtral") || low.contains("llava")
        if (ok) return currentModel
        val found = loadedModels.firstOrNull {
            val m = it.lowercase()
            m.contains("vl") || m.contains("vision") || m.contains("gemini") || m.contains("gpt-4o")
        }
        return found ?: if (provIdx == 0) "gemini-3.5-flash" else "qwen/qwen2.5-vl-72b-instruct:free"
    }

    fun routeModelForTask(
        prompt: String,
        selectedModel: String,
        loadedModels: List<String>,
        provIdx: Int,
        hasImages: Boolean,
        autoRouteEnabled: Boolean
    ): Pair<String, String> {
        if (!autoRouteEnabled) return selectedModel to ""
        if (hasImages) {
            val vModel = resolveVisionModel(selectedModel, loadedModels, provIdx)
            return vModel to if (vModel != selectedModel) "👁 Vision → " + vModel else ""
        }
        val low = prompt.lowercase()
        val isHeavy = listOf("3d", "obj", "nomad", "сайт", "лендинг", "игру", "игра", "figma", "макет", "презентац", "код").any { low.contains(it) }
        val isArt = listOf("нарисуй", "постер", "картинк", "иллюстрац", "арт", "изображен").any { low.contains(it) }

        if (isArt && provIdx == 0) {
            val coord = "gemini-3.5-flash"
            return coord to if (coord != selectedModel) "🎨 Координатор → " + coord else ""
        }
        if (isHeavy && provIdx == 0 && selectedModel.contains("lite", ignoreCase = true)) {
            val pro = if (loadedModels.contains("gemini-3.5-pro")) "gemini-3.5-pro" else "gemini-3.5-flash"
            return pro to "⚡ Сложная задача → " + pro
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
            val fetched = mutableListOf<String>()
            try {
                val gHost = "generativelanguage." + "googleapis.com"
                val url = if (key.startsWith("AIza")) "https://" + gHost + "/v1beta/models?key=" + key else "https://" + gHost + "/v1beta/models"
                val reqB = Request.Builder().url(url)
                if (!key.startsWith("AIza")) reqB.addHeader("Authorization", "Bearer " + key)
                client.newCall(reqB.build()).execute().use { r ->
                    if (r.isSuccessful) {
                        val arr = JSONObject(r.body?.string() ?: "").optJSONArray("models") ?: JSONArray()
                        for (i in 0 until arr.length()) {
                            val id = arr.optJSONObject(i)?.optString("name")?.removePrefix("models/") ?: ""
                            if (id.contains("gemini") && !id.contains("embedding") && !id.contains("aqa")) fetched.add(id)
                        }
                    }
                }
            } catch (_: Exception) {}
            return@withContext (geminiDefaultModels + fetched).distinct()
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

    suspend fun streamChatCompletion(
        ctx: Context,
        prefs: SharedPreferences,
        provIdx: Int,
        model: String,
        useReasoning: Boolean,
        session: ChatStore.ChatSession?,
        prompt: String,
        filesTxt: String,
        imgsB64: List<String>,
        onChunk: suspend (accumulated: String, statusLabel: String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        val key = getKeyForProvider(prefs, provIdx)
        val baseUrl = getBaseUrl(prefs, provIdx)
        val chatUrl = if (provIdx == 0 && key.startsWith("AIza")) baseUrl + "/chat/completions?key=" + key else baseUrl + "/chat/completions"

        val proj = if (session?.projectId != null) ChatStore.getProjects(ctx).find { it.id == session.projectId } else null
        val pBlock = if (proj != null && session != null) {
            "\nПРОЕКТ (" + proj.name + "):\n" + proj.rules + "\n" +
                proj.files.joinToString("\n") { "=== " + it.name + " ===\n" + it.content } +
                ChatStore.getProjectSharedHistory(ctx, proj.id, session.id)
        } else ""
        val sys = VaultManager.systemPrompt + "\nВАЖНО: Никогда не обрывай код на середине — пиши полный, завершённый код.\n" + VaultManager.readMemoryCompact(ctx) + pBlock

        val webCtx = if (WebSearch.needsSearch(prompt) || WebSearch.needsVisualAssets(prompt)) WebSearch.search(prompt) else ""
        val finalSys = if (webCtx.isNotEmpty()) sys + "\n\n" + webCtx else sys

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
                val fullPrompt = if (filesTxt.isNotEmpty()) prompt + "\n\n" + filesTxt else prompt
                val uContent: Any = if (imgsB64.isNotEmpty()) {
                    JSONArray().put(JSONObject().put("type", "text").put("text", fullPrompt)).apply {
                        for (b64 in imgsB64) put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64," + b64)))
                    }
                } else fullPrompt

                val payload = JSONObject().put("model", tryModel).put("messages", msgs.put(JSONObject().put("role", "user").put("content", uContent))).put("stream", true).put("max_tokens", 32768).apply {
                    if (!useReasoning && provIdx != 0) put("reasoning_effort", "none")
                }

                val reqB = Request.Builder().url(chatUrl).post(payload.toString().toRequestBody("application/json".toMediaType()))
                if (key.isNotEmpty() && !(provIdx == 0 && key.startsWith("AIza"))) reqB.addHeader("Authorization", "Bearer " + key)

                client.newCall(reqB.build()).execute().use { r ->
                    if (!r.isSuccessful) {
                        errText = "Ошибка (" + r.code + "): " + (r.body?.string()?.take(200) ?: "")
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
                                val delta = JSONObject(dataStr).getJSONArray("choices").getJSONObject(0).getJSONObject("delta").optString("content", "")
                                if (delta.isNotEmpty()) {
                                    fullAcc.append(delta)
                                    val fenceCount = Regex("```").findAll(fullAcc.toString()).count()
                                    val label = if (fenceCount % 2 == 1) "⚡ Пишу код" else "✦ Генерирую ответ"
                                    onChunk(fullAcc.toString(), label + " • " + fullAcc.length + " симв.")
                                }
                            } catch (_: Exception) {}
                        }
                    }
                }
                if (fullAcc.isNotEmpty()) break
            } catch (e: Exception) {
                errText = "Сеть: " + e.message
            }
        }

        val openFences = Regex("```").findAll(fullAcc.toString()).count()
        if (fullAcc.isNotEmpty() && openFences % 2 == 1) {
            onChunk(fullAcc.toString(), "↻ Дописываю обрезанный код (" + fullAcc.length + " симв.)...")
            try {
                val contMsgs = JSONArray()
                    .put(JSONObject().put("role", "system").put("content", finalSys))
                    .put(JSONObject().put("role", "user").put("content", prompt))
                    .put(JSONObject().put("role", "assistant").put("content", fullAcc.toString()))
                    .put(JSONObject().put("role", "user").put("content", "Продолжи код строго с последнего символа без повторений и закрой блок ```"))
                val contPayload = JSONObject().put("model", model).put("messages", contMsgs).put("max_tokens", 16384)
                val reqCont = Request.Builder().url(chatUrl).post(contPayload.toString().toRequestBody("application/json".toMediaType()))
                if (key.isNotEmpty() && !(provIdx == 0 && key.startsWith("AIza"))) reqCont.addHeader("Authorization", "Bearer " + key)
                client.newCall(reqCont.build()).execute().use { r ->
                    if (r.isSuccessful) {
                        val extra = JSONObject(r.body?.string() ?: "").getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content", "")
                        if (extra.isNotEmpty()) fullAcc.append("\n").append(extra)
                    }
                }
            } catch (_: Exception) {}
        }

        return@withContext fullAcc.toString().ifEmpty { errText.ifEmpty { "Пустой ответ от модели." } }
    }
}


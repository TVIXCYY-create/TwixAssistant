package com.twix.assistant

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object WebSearch {

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    fun needsSearch(query: String): Boolean {
        val low = query.lowercase()
        val triggers = listOf(
            "погода", "курс", "доллар", "евро", "биткоин", "новост", "сегодня",
            "сейчас", "2025", "2026", "2027", "цена", "сколько стоит", "найди в интернете",
            "поищи", "загугли", "актуальн", "свежи", "расписание", "счет матча", "результат"
        )
        return triggers.any { low.contains(it) }
    }

    fun needsVisualAssets(query: String): Boolean {
        val low = query.lowercase()
        val triggers = listOf(
            "сайт", "лендинг", "презентац", "слайд", "пинтерест", "pinterest",
            "веб-страниц", "интернет-магазин", "каталог", "портфолио", "блог",
            "карточк", "стать", "витрин", "галере"
        )
        return triggers.any { low.contains(it) }
    }

    fun fetchRealImageUrls(topic: String, count: Int = 6): List<String> {
        val urls = mutableListOf<String>()
        try {
            val cleanTopic = topic
                .replace(Regex("(?i)(сделай|создай|сверстай|напиши|сайт|лендинг|презентацию|слайды|в стиле пинтерест|про|о|для|с картинками|с фото)"), " ")
                .trim()
                .ifEmpty { "architecture art" }
            val enc = URLEncoder.encode("filetype:bitmap " + cleanTopic, "UTF-8")
            val apiUrl = "https://commons.wikimedia" + ".org/w/api.php?action=query&generator=search&gsrsearch=" + enc +
                "&gsrnamespace=6&gsrlimit=" + (count * 2) + "&prop=imageinfo&iiprop=url&iiurlwidth=1024&format=json"

            val req = Request.Builder().url(apiUrl).header("User-Agent", "TwixAssistant/1.0").build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string() ?: return@use
                val pages = JSONObject(raw).optJSONObject("query")?.optJSONObject("pages") ?: return@use
                val keys = pages.keys()
                while (keys.hasNext() && urls.size < count) {
                    val page = pages.optJSONObject(keys.next()) ?: continue
                    val info = page.optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
                    val thumb = info.optString("thumburl").ifEmpty { info.optString("url") }
                    if (thumb.startsWith("https://") && !thumb.endsWith(".svg", true)) {
                        urls.add(thumb)
                    }
                }
            }
        } catch (_: Exception) {}
        return urls
    }
    fun search(query: String): String {
        val sb = StringBuilder()

        if (needsVisualAssets(query)) {
            val photos = fetchRealImageUrls(query, 6)
            if (photos.isNotEmpty()) {
                sb.append("ПРОВЕРЕННЫЕ РЕАЛЬНЫЕ HTTPS-ФОТОГРАФИИ (используй ТОЛЬКО эти URL в тегах <img src=\"...\"> и добавляй onerror=\"this.style.display='none'\", НЕ выдумывай ссылки):\n")
                photos.forEachIndexed { idx, u -> sb.append((idx + 1).toString() + ". " + u + "\n") }
                sb.append("\n")
            }
        }

        if (!needsSearch(query)) return sb.toString().trim()

        try {
            val enc = URLEncoder.encode(query, "UTF-8")
            val req = Request.Builder()
                .url("https://html.duckduckgo" + ".com/html/?q=" + enc)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36")
                .build()

            client.newCall(req).execute().use { resp ->
                val html = resp.body?.string() ?: ""
                val snippets = Regex("class=\"result__snippet\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
                    .findAll(html)
                    .map { it.groupValues[1].replace(Regex("<[^>]+>"), "").trim() }
                    .filter { it.length > 20 }
                    .take(5)
                    .toList()

                if (snippets.isNotEmpty()) {
                    sb.append("СВЕЖИЕ ДАННЫЕ ИЗ ИНТЕРНЕТА ПО ЗАПРОСУ «" + query + "»:\n")
                    snippets.forEachIndexed { idx, s -> sb.append((idx + 1).toString() + ". " + s + "\n") }
                    return sb.toString().trim()
                }
            }
        } catch (_: Exception) {}

        return try {
            val enc = URLEncoder.encode(query, "UTF-8")
            val req = Request.Builder()
                .url("https://ru.wikipedia" + ".org/w/api.php?action=query&list=search&srsearch=" + enc + "&format=json&utf8=1")
                .header("User-Agent", "TwixAssistant/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                val json = JSONObject(resp.body?.string() ?: "")
                val arr = json.optJSONObject("query")?.optJSONArray("search")
                if (arr != null && arr.length() > 0) {
                    sb.append("СПРАВКА ИЗ WIKIPEDIA ПО ЗАПРОСУ «" + query + "»:\n")
                    for (i in 0 until minOf(3, arr.length())) {
                        val item = arr.getJSONObject(i)
                        val title = item.optString("title")
                        val snip = item.optString("snippet").replace(Regex("<[^>]+>"), "")
                        sb.append("- " + title + ": " + snip + "\n")
                    }
                }
                sb.toString().trim()
            }
        } catch (_: Exception) {
            sb.toString().trim()
        }
    }
}

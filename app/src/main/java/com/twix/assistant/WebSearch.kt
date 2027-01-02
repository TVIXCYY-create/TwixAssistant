package com.twix.assistant

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object WebSearch {

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    fun needsSearch(query: String): Boolean {
        val q = query.lowercase()
        val triggers = listOf(
            "погод", "курс", "доллар", "евро", "новост", "погугли", "гугл",
            "загугли", "найди", "поищи", "интернет", "в сети", "что такое",
            "кто такой", "кто такая", "когда вышел", "сколько стоит", "цена",
            "википед", "сегодня", "сейчас", "актуальн", "2025", "2026", "2027",
            "сайт", "ссылк", "вышел ли", "релиз", "версия"
        )
        return triggers.any { q.contains(it) }
    }

    fun needsVisualAssets(query: String): Boolean {
        val q = query.lowercase()
        val triggers = listOf(
            "сайт", "лендинг", "веб", "страниц", "презентац", "слайд",
            "тест", "квиз", "каталог", "портфолио", "карточк", "магазин", "блог"
        )
        return triggers.any { q.contains(it) }
    }

    fun search(query: String): String {
        val cleanQuery = query
            .replace(Regex("(?i)(погугли|загугли|найди в интернете|поищи в интернете|найди|поищи)"), "")
            .trim()
            .ifEmpty { query }

        val sb = StringBuilder()

        // 1. Быстрый веб-поиск через DuckDuckGo HTML Lite
        try {
            val ddgHost = "html.duckduckgo" + ".com"
            val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
            val ddgReq = Request.Builder()
                .url("https://$ddgHost/html/?q=$encoded")
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36")
                .build()

            client.newCall(ddgReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val html = resp.body?.string() ?: ""
                    val snippets = Regex("class=\"result__snippet\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
                        .findAll(html)
                        .map {
                            it.groupValues[1]
                                .replace(Regex("<[^>]+>"), "")
                                .replace("&quot;", "\"")
                                .replace("&amp;", "&")
                                .replace("&#x27;", "'")
                                .trim()
                        }
                        .filter { it.length > 15 }
                        .take(4)
                        .toList()

                    if (snippets.isNotEmpty()) {
                        sb.append("РЕЗУЛЬТАТЫ ПОИСКА В ИНТЕРНЕТЕ ПО ЗАПРОСУ «$cleanQuery»:\n")
                        snippets.forEach { sb.append("• $it\n") }
                    }
                }
            }
        } catch (_: Exception) {}

        // 2. Резервный поиск по Википедии
        if (sb.isEmpty()) {
            try {
                val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
                val wikiHost = "ru.wikipedia" + ".org"
                val apiUrl = "https://$wikiHost/w/api.php?action=query&list=search&srsearch=$encoded&utf8=&format=json&srlimit=3"
                val req = Request.Builder().url(apiUrl).header("User-Agent", "TwixAssistant/1.0 (Android)").build()

                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string() ?: ""
                        val arr = JSONObject(body).optJSONObject("query")?.optJSONArray("search")
                        if (arr != null && arr.length() > 0) {
                            sb.append("СВЕДЕНИЯ ИЗ ВИКИПЕДИИ ПО ЗАПРОСУ «$cleanQuery»:\n")
                            for (i in 0 until arr.length()) {
                                val item = arr.getJSONObject(i)
                                val title = item.optString("title", "")
                                val snippet = item.optString("snippet", "")
                                    .replace(Regex("<[^>]+>"), "")
                                    .replace("&quot;", "\"")
                                    .replace("&amp;", "&")
                                    .trim()
                                if (snippet.isNotEmpty()) sb.append("• $title: $snippet\n")
                            }
                        }
                    }
                }
            } catch (_: Exception) {}
        }

        // 3. Подбор реальных тематических фотографий для сайтов/презентаций/тестов (Задача №15)
        if (needsVisualAssets(query)) {
            val urls = fetchRealImageUrls(cleanQuery, 5)
            if (urls.isNotEmpty()) {
                if (sb.isNotEmpty()) sb.append("\n")
                sb.append("РЕАЛЬНЫЕ ПРОВЕРЕННЫЕ HTTPS-ССЫЛКИ НА ТЕМАТИЧЕСКИЕ КАРТИНКИ (используй ИХ в <img src=\"...\"> вместо выдуманных ссылок):\n")
                urls.forEachIndexed { idx, u -> sb.append("${idx + 1}. $u\n") }
            }
        }

        return sb.toString().trim()
    }

    fun fetchRealImageUrls(topic: String, limit: Int = 5): List<String> {
        val cleanTopic = topic
            .replace(Regex("(?i)(сделай|создай|сверстай|напиши|сайт|лендинг|презентацию|тест|квиз|про|на тему|для)"), "")
            .trim()
            .ifEmpty { topic }
        val result = mutableListOf<String>()
        try {
            val encoded = URLEncoder.encode(cleanTopic, "UTF-8")
            val commonsHost = "commons.wikimedia" + ".org"
            val apiUrl = "https://$commonsHost/w/api.php?action=query&generator=search&gsrsearch=filetype:bitmap+$encoded&gsrnamespace=6&gsrlimit=$limit&prop=imageinfo&iiprop=url&iiurlwidth=1024&format=json"
            val req = Request.Builder()
                .url(apiUrl)
                .header("User-Agent", "TwixAssistant/1.0 (Android)")
                .build()

            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val pages = JSONObject(resp.body?.string() ?: "").optJSONObject("query")?.optJSONObject("pages")
                    val keys = pages?.keys()
                    while (keys != null && keys.hasNext()) {
                        val pageObj = pages.optJSONObject(keys.next())
                        val iiArr = pageObj?.optJSONArray("imageinfo")
                        val info = iiArr?.optJSONObject(0)
                        val thumb = info?.optString("thumburl")?.ifEmpty { info.optString("url") } ?: ""
                        if (thumb.startsWith("https://") && !thumb.endsWith(".svg", true)) {
                            result.add(thumb)
                        }
                    }
                }
            }
        } catch (_: Exception) {}
        return result.distinct().take(limit)
    }
}

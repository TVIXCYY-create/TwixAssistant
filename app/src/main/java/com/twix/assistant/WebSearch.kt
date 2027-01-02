package com.twix.assistant

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object WebSearch {

    private val client = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(7, TimeUnit.SECONDS)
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

    fun search(query: String): String {
        val cleanQuery = query
            .replace(Regex("(?i)(погугли|загугли|найди в интернете|поищи в интернете|найди|поищи)"), "")
            .trim()
            .ifEmpty { query }

        val sb = StringBuilder()

        // 1. Быстрый веб-поиск через DuckDuckGo HTML Lite (без ключей и капчи)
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
                        .map { it.groupValues[1].replace(Regex("<[^>]+>"), "").replace("&quot;", "\"").replace("&amp;", "&").replace("&#x27;", "'").trim() }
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

        // 2. Резервный поиск по Википедии, если DuckDuckGo ничего не отдал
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

        return sb.toString().trim()
    }
}


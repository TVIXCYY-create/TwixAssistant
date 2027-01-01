package com.twix.assistant

import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object WebSearch {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    fun needsSearch(query: String): Boolean {
        val q = query.lowercase()
        val triggers = listOf(
             "погугли", "найди", "сведения", "расти в знаниях" 
            "найди в интернет", "загугли", "сколько стоит", "цена", "когда выйдет",
            ,  "погода"
        )
        return triggers.any { q.contains(it) }
    }

    fun search(query: String): String {
        return try {
            val encoded = URLEncoder.encode(query, "UTF-8")
             val url = "https://duckduckgo.com" + "/html/?q=" + encoded
            
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36")
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return ""
                val html = resp.body?.string() ?: return ""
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
                    .filter { it.isNotBlank() }
                    .take(5)
                    .toList()

                if (snippets.isEmpty()) ""
                else "РЕЗУЛЬТАТЫ ПОИСКА В ИНТЕРНЕТЕ ПО ЗАПРОСУ «$query»:\n" + snippets.joinToString("\n• ", prefix = "• ")
            }
        } catch (_: Exception) {
            ""
        }
    }
}

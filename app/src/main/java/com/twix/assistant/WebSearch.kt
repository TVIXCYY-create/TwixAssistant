package com.twix.assistant

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object WebSearch {

    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    fun needsSearch(query: String): Boolean {
        val q = query.lowercase()
        val triggers = listOf(
            "погод", "курс", "доллар", "евро", "новост", "погугли",
            "загугли", "найди в интернет", "что такое", "кто такой",
            "когда вышел", "сколько стоит", "цена", "википед"
        )
        return triggers.any { q.contains(it) }
    }

    fun search(query: String): String {
        return try {
            val cleanQuery = query.replace(Regex("(?i)(погугли|загугли|найди в интернете|что такое|кто такой)"), "").trim().ifEmpty { query }
            val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
            val apiUrl = "https://wikipedia.org" + "/w/api.php?action=query&list=search&srsearch=" + encoded + "&utf8=&format=json&srlimit=3"

            val req = Request.Builder()
                .url(apiUrl)
                .header("User-Agent", "TwixAssistant/1.0 (Android)")
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return ""
                val body = resp.body?.string() ?: return ""
                val arr = JSONObject(body).optJSONObject("query")?.optJSONArray("search") ?: return ""
                if (arr.length() == 0) return ""

                val sb = StringBuilder("СВЕДЕНИЯ ИЗ ИНТЕРНЕТА ПО ЗАПРОСУ «$cleanQuery»:\n")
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
                sb.toString().trim()
            }
        } catch (_: Exception) {
            ""
        }
    }
}

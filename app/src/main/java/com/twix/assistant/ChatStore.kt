package com.twix.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

object ChatStore {

    data class ProjectFile(val name: String, val content: String)
    data class Project(val id: String, val name: String, val rules: String, val files: MutableList<ProjectFile>)
    data class ChatSession(val id: String, val projectId: String?, val title: String, val messages: JSONArray)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("twix_chats_db", Context.MODE_PRIVATE)

    fun getProjects(ctx: Context): MutableList<Project> {
        val raw = prefs(ctx).getString("projects", "[]") ?: "[]"
        val arr = JSONArray(raw)
        val list = mutableListOf<Project>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val fArr = o.optJSONArray("files") ?: JSONArray()
            val files = mutableListOf<ProjectFile>()
            for (j in 0 until fArr.length()) {
                val fo = fArr.getJSONObject(j)
                files.add(ProjectFile(fo.getString("name"), fo.getString("content")))
            }
            list.add(Project(o.getString("id"), o.getString("name"), o.optString("rules", ""), files))
        }
        return list
    }

    private fun saveProjects(ctx: Context, list: List<Project>) {
        val arr = JSONArray()
        list.forEach { p ->
            val fArr = JSONArray()
            p.files.forEach { f -> fArr.put(JSONObject().put("name", f.name).put("content", f.content)) }
            arr.put(JSONObject().put("id", p.id).put("name", p.name).put("rules", p.rules).put("files", fArr))
        }
        prefs(ctx).edit().putString("projects", arr.toString()).apply()
    }

    fun addProject(ctx: Context, name: String, rules: String): Project {
        val list = getProjects(ctx)
        val p = Project(UUID.randomUUID().toString(), name, rules, mutableListOf())
        list.add(0, p)
        saveProjects(ctx, list)
        return p
    }

    fun updateProject(ctx: Context, projectId: String, newRules: String) {
        val list = getProjects(ctx)
        val idx = list.indexOfFirst { it.id == projectId }
        if (idx != -1) {
            list[idx] = list[idx].copy(rules = newRules)
            saveProjects(ctx, list)
        }
    }

    fun addFileToProject(ctx: Context, projectId: String, fileName: String, content: String) {
        val list = getProjects(ctx)
        val idx = list.indexOfFirst { it.id == projectId }
        if (idx != -1) {
            list[idx].files.add(ProjectFile(fileName, content.take(15000)))
            saveProjects(ctx, list)
        }
    }

    fun getProjectSharedHistory(ctx: Context, projectId: String, currentChatId: String): String {
        val projectChats = getChats(ctx).filter { it.projectId == projectId && it.id != currentChatId }
        if (projectChats.isEmpty()) return ""
        val sb = StringBuilder("\nОБЩАЯ ПАМЯТЬ ИЗ СОСЕДНИХ ЧАТОВ ПРОЕКТА:\n")
        for (c in projectChats.take(5)) {
            val len = c.messages.length()
            if (len == 0) continue
            sb.append("Чат «${c.title}»:\n")
            for (i in (len - 4).coerceAtLeast(0) until len) {
                val m = c.messages.getJSONObject(i)
                sb.append("- ${m.getString("role")}: ${m.getString("text").take(250)}\n")
            }
        }
        return sb.toString()
    }

    fun getChats(ctx: Context): MutableList<ChatSession> {
        val raw = prefs(ctx).getString("chats", "[]") ?: "[]"
        val arr = JSONArray(raw)
        val list = mutableListOf<ChatSession>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val pid = o.optString("projectId", "").ifEmpty { null }
            list.add(ChatSession(o.getString("id"), pid, o.getString("title"), o.getJSONArray("messages")))
        }
        return list
    }

    private fun saveChats(ctx: Context, list: List<ChatSession>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("id", it.id).put("projectId", it.projectId ?: "").put("title", it.title).put("messages", it.messages))
        }
        prefs(ctx).edit().putString("chats", arr.toString()).apply()
    }

    fun createChat(ctx: Context, projectId: String?, title: String = "Новый чат"): ChatSession {
        val list = getChats(ctx)
        val c = ChatSession(UUID.randomUUID().toString(), projectId, title, JSONArray())
        list.add(0, c)
        saveChats(ctx, list)
        return c
    }

    fun appendMessage(ctx: Context, chatId: String, role: String, text: String, imagePaths: List<String> = emptyList()) {
        val list = getChats(ctx)
        val idx = list.indexOfFirst { it.id == chatId }
        if (idx == -1) return
        val old = list[idx]
        val imgArr = JSONArray()
        imagePaths.forEach { imgArr.put(it) }
        old.messages.put(JSONObject().put("role", role).put("text", text).put("images", imgArr))
        val newTitle = if (old.title == "Новый чат" && role == "user") text.take(28).ifEmpty { "Референсы" } else old.title
        list[idx] = old.copy(title = newTitle)
        saveChats(ctx, list)
    }

    fun editMessageAndTrimAfter(ctx: Context, chatId: String, msgIndex: Int, newText: String) {
        val list = getChats(ctx)
        val idx = list.indexOfFirst { it.id == chatId }
        if (idx == -1) return
        val old = list[idx]
        val newArr = JSONArray()
        for (i in 0..msgIndex.coerceAtMost(old.messages.length() - 1)) {
            val item = old.messages.getJSONObject(i)
            if (i == msgIndex) item.put("text", newText)
            newArr.put(item)
        }
        list[idx] = old.copy(messages = newArr)
        saveChats(ctx, list)
    }

    fun updateSingleMessage(ctx: Context, chatId: String, msgIndex: Int, newText: String) {
        val list = getChats(ctx)
        val idx = list.indexOfFirst { it.id == chatId }
        if (idx == -1) return
        val old = list[idx]
        if (msgIndex in 0 until old.messages.length()) {
            old.messages.getJSONObject(msgIndex).put("text", newText)
            saveChats(ctx, list)
        }
    }

    fun deleteMessage(ctx: Context, chatId: String, msgIndex: Int) {
        val list = getChats(ctx)
        val idx = list.indexOfFirst { it.id == chatId }
        if (idx == -1) return
        val old = list[idx]
        val newArr = JSONArray()
        for (i in 0 until old.messages.length()) {
            if (i != msgIndex) newArr.put(old.messages.getJSONObject(i))
        }
        list[idx] = old.copy(messages = newArr)
        saveChats(ctx, list)
    }
}

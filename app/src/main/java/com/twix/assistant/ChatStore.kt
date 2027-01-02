package com.twix.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

object ChatStore {

    data class ProjectFile(val name: String, val content: String)
    data class Project(
        val id: String,
        val name: String,
        val rules: String,
        val files: MutableList<ProjectFile>,
        val isPinned: Boolean = false,
        val updatedAt: Long = System.currentTimeMillis(),
        val accentHex: String = "#3B3664"
    )
    data class ChatSession(
        val id: String,
        val projectId: String?,
        val title: String,
        val messages: JSONArray,
        val isPinned: Boolean = false,
        val updatedAt: Long = System.currentTimeMillis()
    )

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
            list.add(
                Project(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    rules = o.optString("rules", ""),
                    files = files,
                    isPinned = o.optBoolean("isPinned", false),
                    updatedAt = o.optLong("updatedAt", 0L),
                    accentHex = o.optString("accentHex", "#3B3664")
                )
            )
        }
        return list.sortedWith(
            compareByDescending<Project> { it.isPinned }.thenByDescending { it.updatedAt }
        ).toMutableList()
    }

    private fun saveProjects(ctx: Context, list: List<Project>) {
        val arr = JSONArray()
        list.forEach { p ->
            val fArr = JSONArray()
            p.files.forEach { f -> fArr.put(JSONObject().put("name", f.name).put("content", f.content)) }
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("rules", p.rules)
                    .put("files", fArr)
                    .put("isPinned", p.isPinned)
                    .put("updatedAt", p.updatedAt)
                    .put("accentHex", p.accentHex)
            )
        }
        prefs(ctx).edit().putString("projects", arr.toString()).apply()
    }

    fun addProject(ctx: Context, name: String, rules: String, accentHex: String = "#3B3664"): Project {
        val list = getProjects(ctx)
        val p = Project(UUID.randomUUID().toString(), name, rules, mutableListOf(), false, System.currentTimeMillis(), accentHex)
        list.add(0, p)
        saveProjects(ctx, list)
        return p
    }

    fun updateProject(ctx: Context, projectId: String, newRules: String) {
        val list = getProjects(ctx)
        val idx = list.indexOfFirst { it.id == projectId }
        if (idx != -1) {
            list[idx] = list[idx].copy(rules = newRules, updatedAt = System.currentTimeMillis())
            saveProjects(ctx, list)
        }
    }

    fun renameProject(ctx: Context, projectId: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        val list = getProjects(ctx)
        val idx = list.indexOfFirst { it.id == projectId }
        if (idx != -1) {
            list[idx] = list[idx].copy(name = clean, updatedAt = System.currentTimeMillis())
            saveProjects(ctx, list)
        }
    }

    fun togglePinProject(ctx: Context, projectId: String): Boolean {
        val list = getProjects(ctx)
        val idx = list.indexOfFirst { it.id == projectId }
        if (idx == -1) return false
        val nextPin = !list[idx].isPinned
        list[idx] = list[idx].copy(isPinned = nextPin, updatedAt = System.currentTimeMillis())
        saveProjects(ctx, list)
        return nextPin
    }

    fun deleteProject(ctx: Context, projectId: String) {
        val list = getProjects(ctx).filterNot { it.id == projectId }
        saveProjects(ctx, list)
        val chats = getChats(ctx).map { if (it.projectId == projectId) it.copy(projectId = null) else it }
        saveChats(ctx, chats)
    }

    fun addFileToProject(ctx: Context, projectId: String, fileName: String, content: String) {
        val list = getProjects(ctx)
        val idx = list.indexOfFirst { it.id == projectId }
        if (idx != -1) {
            list[idx].files.add(ProjectFile(fileName, content.take(15000)))
            list[idx] = list[idx].copy(updatedAt = System.currentTimeMillis())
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
            sb.append("Чат «" + c.title + "»:\n")
            for (i in (len - 4).coerceAtLeast(0) until len) {
                val m = c.messages.getJSONObject(i)
                sb.append("- " + m.getString("role") + ": " + m.getString("text").take(250) + "\n")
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
            list.add(
                ChatSession(
                    id = o.getString("id"),
                    projectId = pid,
                    title = o.getString("title"),
                    messages = o.getJSONArray("messages"),
                    isPinned = o.optBoolean("isPinned", false),
                    updatedAt = o.optLong("updatedAt", 0L)
                )
            )
        }
        return list.sortedWith(
            compareByDescending<ChatSession> { it.isPinned }.thenByDescending { it.updatedAt }
        ).toMutableList()
    }

    private fun saveChats(ctx: Context, list: List<ChatSession>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject()
                    .put("id", it.id)
                    .put("projectId", it.projectId ?: "")
                    .put("title", it.title)
                    .put("messages", it.messages)
                    .put("isPinned", it.isPinned)
                    .put("updatedAt", it.updatedAt)
            )
        }
        prefs(ctx).edit().putString("chats", arr.toString()).apply()
    }

    fun createChat(ctx: Context, projectId: String?, title: String = "Новый чат"): ChatSession {
        val list = getChats(ctx)
        val c = ChatSession(UUID.randomUUID().toString(), projectId, title, JSONArray(), false, System.currentTimeMillis())
        list.add(0, c)
        saveChats(ctx, list)
        return c
    }
        fun attachChatToProject(ctx: Context, chatId: String, projectId: String) {
        val list = getChats(ctx)
        val idx = list.indexOfFirst { it.id == chatId }
        if (idx != -1) {
            list[idx] = list[idx].copy(projectId = projectId, updatedAt = System.currentTimeMillis())
            saveChats(ctx, list)
        }
        }
        

    fun renameChat(ctx: Context, chatId: String, newTitle: String) {
        val clean = newTitle.trim()
        if (clean.isEmpty()) return
        val list = getChats(ctx)
        val idx = list.indexOfFirst { it.id == chatId }
        if (idx != -1) {
            list[idx] = list[idx].copy(title = clean, updatedAt = System.currentTimeMillis())
            saveChats(ctx, list)
        }
    }

    fun togglePinChat(ctx: Context, chatId: String): Boolean {
        val list = getChats(ctx)
        val idx = list.indexOfFirst { it.id == chatId }
        if (idx == -1) return false
        val nextPin = !list[idx].isPinned
        list[idx] = list[idx].copy(isPinned = nextPin, updatedAt = System.currentTimeMillis())
        saveChats(ctx, list)
        return nextPin
    }

    fun deleteChat(ctx: Context, chatId: String) {
        saveChats(ctx, getChats(ctx).filterNot { it.id == chatId })
    }

    fun appendMessage(ctx: Context, chatId: String, role: String, text: String, imagePaths: List<String> = emptyList()) {
        val list = getChats(ctx)
        val idx = list.indexOfFirst { it.id == chatId }
        if (idx == -1) return
        val old = list[idx]
        val imgArr = JSONArray().apply { imagePaths.forEach { put(it) } }
        old.messages.put(JSONObject().put("role", role).put("text", text).put("images", imgArr))
        val newTitle = if (old.title == "Новый чат" && role == "user") text.take(28).ifEmpty { "Референсы" } else old.title
        list[idx] = old.copy(title = newTitle, updatedAt = System.currentTimeMillis())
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
        list[idx] = old.copy(messages = newArr, updatedAt = System.currentTimeMillis())
        saveChats(ctx, list)
    }

    fun updateSingleMessage(ctx: Context, chatId: String, msgIndex: Int, newText: String) {
        val list = getChats(ctx)
        val idx = list.indexOfFirst { it.id == chatId }
        if (idx == -1) return
        val old = list[idx]
        if (msgIndex in 0 until old.messages.length()) {
            old.messages.getJSONObject(msgIndex).put("text", newText)
            list[idx] = old.copy(updatedAt = System.currentTimeMillis())
            saveChats(ctx, list)
        }
    }

    fun deleteMessage(ctx: Context, chatId: String, msgIndex: Int) {
        val list = getChats(ctx)
        val idx = list.indexOfFirst { it.id == chatId }
        if (idx == -1) return
        val old = list[idx]
        val newArr = JSONArray()
        for (i in 0 until old.messages.length()) if (i != msgIndex) newArr.put(old.messages.getJSONObject(i))
        list[idx] = old.copy(messages = newArr, updatedAt = System.currentTimeMillis())
        saveChats(ctx, list)
    }
}



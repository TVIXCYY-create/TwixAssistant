package com.twix.assistant

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.text.SimpleDateFormat
import java.util.*

object VaultManager {

    val folders = listOf("01_Обо_мне", "02_Библиотека_дизайна", "03_Моя_игра_Godot", "04_Входящие_файлы")

    fun ensureFolders(ctx: Context, uriStr: String) {
        val root = DocumentFile.fromTreeUri(ctx, Uri.parse(uriStr)) ?: return
        for (f in folders) if (root.findFile(f) == null) root.createDirectory(f)
    }

    fun readMemory(ctx: Context, uriStr: String?): String {
        if (uriStr == null) return ""
        val root = DocumentFile.fromTreeUri(ctx, Uri.parse(uriStr)) ?: return ""
        val sb = StringBuilder()
        for (folderName in folders) {
            val dir = root.findFile(folderName) ?: continue
            for (file in dir.listFiles().takeLast(3)) {
                val txt = try { ctx.contentResolver.openInputStream(file.uri)?.bufferedReader()?.use { it.readText().take(350) } ?: "" } catch (_: Exception) { "" }
                if (txt.isNotBlank()) sb.append("[$folderName/${file.name}]: $txt\n")
            }
        }
        return sb.toString()
    }

    fun saveSmartCard(ctx: Context, uriStr: String, content: String): String {
        ensureFolders(ctx, uriStr)
        val root = DocumentFile.fromTreeUri(ctx, Uri.parse(uriStr)) ?: return "Ошибка папки"
        val meta = Regex("\\[SAVE:\\s*([^|]+)\\|\\s*([^|]+)\\|\\s*([^\\]]+)\\]").find(content)
        val folderName = meta?.groupValues?.get(1)?.trim()?.takeIf { folders.contains(it) } ?: "02_Библиотека_дизайна"
        val stamp = SimpleDateFormat("MM-dd_HH-mm", Locale.getDefault()).format(Date())
        val title = meta?.groupValues?.get(2)?.trim()?.replace(Regex("[^а-яА-Яa-zA-Z0-9_-]"), "_") ?: "Note_$stamp"
        val links = meta?.groupValues?.get(3)?.trim() ?: "[[Дизайн]] #twix"

        val dir = root.findFile(folderName) ?: root.createDirectory(folderName)
        val file = dir?.createFile("text/markdown", "$title.md") ?: return "Ошибка файла"
        ctx.contentResolver.openOutputStream(file.uri)?.use {
            it.write("# $title\n\nСвязи: $links\n\n$content".toByteArray())
        }
        return "Сохранено в $folderName/$title.md"
    }

    fun getTreeSummary(ctx: Context, uriStr: String): String {
        ensureFolders(ctx, uriStr)
        val root = DocumentFile.fromTreeUri(ctx, Uri.parse(uriStr)) ?: return "Нет доступа"
        val sb = StringBuilder("СТРУКТУРА ГРАФА OBSIDIAN:\n\n")
        for (folderName in folders) {
            val dir = root.findFile(folderName)
            val files = dir?.listFiles() ?: emptyArray()
            sb.append("📁 $folderName (${files.size})\n")
            for (f in files.sortedByDescending { it.lastModified() }.take(5)) sb.append("   └ ▣ ${f.name}\n")
            sb.append("\n")
        }
        return sb.toString()
    }
}

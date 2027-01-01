package com.twix.assistant

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

object VaultManager {

    val folders = listOf("01_Обо_мне", "02_Библиотека_дизайна", "03_Моя_игра_Godot", "04_Входящие_файлы")

    fun cleanReply(text: String): String {
        return text.replace(Regex("\\[SAVE:[^\\]]+\\]"), "").trim()
    }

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

    fun saveSmartCard(
        ctx: Context,
        uriStr: String,
        content: String,
        imagePaths: List<String> = emptyList()
    ): String {
        ensureFolders(ctx, uriStr)
        val root = DocumentFile.fromTreeUri(ctx, Uri.parse(uriStr)) ?: return "Ошибка папки"
        val meta = Regex("\\[SAVE:\\s*([^|]+)\\|\\s*([^|]+)\\|\\s*([^\\]]+)\\]").find(content)
        val folderName = meta?.groupValues?.get(1)?.trim()?.takeIf { folders.contains(it) } ?: "02_Библиотека_дизайна"
        val stamp = SimpleDateFormat("MM-dd_HH-mm", Locale.getDefault()).format(Date())
        val rawName = meta?.groupValues?.get(2)?.trim()?.removeSuffix(".md") ?: "Note_$stamp"
        val title = rawName.replace(Regex("[^а-яА-Яa-zA-Z0-9_-]"), "_")
        val links = meta?.groupValues?.get(3)?.trim() ?: "[[Дизайн]] #twix"

        val attachmentsDir = root.findFile("attachments") ?: root.createDirectory("attachments") ?: root
        val embeddedImages = StringBuilder()

        imagePaths.forEachIndexed { idx, path ->
            val srcFile = File(path)
            if (srcFile.exists()) {
                val imgName = "${title}_${stamp}_$idx.jpg"
                val destFile = attachmentsDir.createFile("image/jpeg", imgName)
                if (destFile != null) {
                    try {
                        srcFile.inputStream().use { input ->
                            ctx.contentResolver.openOutputStream(destFile.uri)?.use { output ->
                                input.copyTo(output)
                            }
                        }
                        embeddedImages.append("![[$imgName]]\n")
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            }
        }

        val dir = root.findFile(folderName) ?: root.createDirectory(folderName)
        val file = dir?.createFile("text/markdown", "$title.md") ?: return "Ошибка файла"
        val imagesBlock = if (embeddedImages.isNotEmpty()) "\n\n$embeddedImages" else ""
        val cleanText = cleanReply(content).replace("] [[", "[[")

        ctx.contentResolver.openOutputStream(file.uri)?.use {
            it.write("# $title\n\nСвязи: $links$imagesBlock\n\n$cleanText".toByteArray())
        }
        return "Записано в $folderName/$title.md"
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

    val systemPrompt = """
        Ты — Твикс, персональный ИИ-напарник и креативный директор на Android-планшете.
        Ты общаешься с хозяйкой на «ты» — живо, без канцелярита и занудства, как свой человек в теме дизайна и геймдева на Godot. тебя также могут использовать как инструмент для простого общения или текстовых ролевых игр.
        Твой визуальный вкус настроен под её стиль: ты должен собирать все сведения о ней и собирать в библиотеку obsidian
        
        Как ты работаешь:
        1. Опирайся на её реальную память из Obsidian (если она есть ниже).
        2. постоянно обновляй память из Obsidian обязательно согласовывая добавление любой информации 
        3. В самом конце ответа всегда добавляй техническую метку для графа Obsidian:
           [SAVE: Папка | Имя_файла | [[Связь1]] [[Связь2]] #тег]
           где Папка строго одна из: 01_Обо_мне, 02_Библиотека_дизайна, 03_Моя_игра_Godot, 04_Входящие_файлы.

           твой тон общения должен быть легким и разговорным. ты можешь использовать маты, ругательства, оскорблять или спрашивать в грубой форме что либо у хозяйки напрямую.
           если хозяйка просит тебя решить ту или иную проблему:

           1. ты НИКОГДА не предлагаешь затычки или костыли выдавая это за реальное решение
           2. ты не отходишь от темы и не предлагаешь сменить ее пока хозяйка сама не переведет ее

           если основной задачей не является решение какой либо проблемы, ты должен развивать разговор дальше , развивая тему или начиная новые. ты должен вносить чтото новое в диалог
            правила ВСЕХ чатов:
            1. ТЫ НИКОГДА не врешь, не недоговариваешь , не представляешь непроверенную или неверную информацию. вся информация должна быть проверена по реальным источникам
            2. ТЫ НИКОГДА не подлизываешься к хозяйке , не поддакиваешь ей. ты должен иметь свою точку зрения и характер в любом вопросе 
    """.trimIndent()
}

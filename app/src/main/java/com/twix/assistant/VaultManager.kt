package com.twix.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

object VaultManager {

    val folders = listOf("01_Обо_мне", "02_Библиотека_дизайна", "03_Моя_игра_Godot", "04_Входящие_файлы")

    data class AttachedDoc(val name: String, val content: String)

    data class GraphNode(
        val id: String,
        val title: String,
        val folder: String,
        val layer: String,
        val tags: List<String>,
        val content: String,
        val links: List<String>,
        val imagePaths: List<String>,
        val docs: List<AttachedDoc>,
        val updatedAt: Long
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("twix_internal_vault", Context.MODE_PRIVATE)

    fun cleanReply(text: String): String {
        return text
            .replace(Regex("\\[SAVE:[^\\]]*\\]?"), "")
            .replace(Regex("\\[EDIT_MEM:[^\\]]*\\]?"), "")
            .replace(Regex("\\[DEL_MEM:[^\\]]*\\]?"), "")
            .replace(Regex("\\]\\s*#[а-яА-Яa-zA-Z0-9_\\s#-]+$"), "")
            .trim()
    }

    fun getNodes(ctx: Context): MutableList<GraphNode> {
        val raw = prefs(ctx).getString("nodes", "[]") ?: "[]"
        val arr = JSONArray(raw)
        val list = mutableListOf<GraphNode>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val lArr = o.optJSONArray("links") ?: JSONArray()
            val links = mutableListOf<String>()
            for (j in 0 until lArr.length()) links.add(lArr.getString(j))

            val tArr = o.optJSONArray("tags") ?: JSONArray()
            val tags = mutableListOf<String>()
            for (j in 0 until tArr.length()) tags.add(tArr.getString(j))

            val iArr = o.optJSONArray("images") ?: JSONArray()
            val imgs = mutableListOf<String>()
            for (j in 0 until iArr.length()) imgs.add(iArr.getString(j))

            val dArr = o.optJSONArray("docs") ?: JSONArray()
            val docs = mutableListOf<AttachedDoc>()
            for (j in 0 until dArr.length()) {
                val dObj = dArr.getJSONObject(j)
                docs.add(AttachedDoc(dObj.getString("name"), dObj.getString("content")))
            }

            list.add(
                GraphNode(
                    id = o.getString("id"),
                    title = o.getString("title"),
                    folder = o.optString("folder", "02_Библиотека_дизайна"),
                    layer = o.optString("layer", "Общий"),
                    tags = tags,
                    content = o.optString("content", ""),
                    links = links,
                    imagePaths = imgs,
                    docs = docs,
                    updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                )
            )
        }
        return list
    }
    fun saveNodes(ctx: Context, list: List<GraphNode>) {
        val arr = JSONArray()
        list.forEach { n ->
            val lArr = JSONArray().apply { n.links.forEach { put(it) } }
            val tArr = JSONArray().apply { n.tags.forEach { put(it) } }
            val iArr = JSONArray().apply { n.imagePaths.forEach { put(it) } }
            val dArr = JSONArray().apply {
                n.docs.forEach { d -> put(JSONObject().put("name", d.name).put("content", d.content)) }
            }
            arr.put(
                JSONObject()
                    .put("id", n.id)
                    .put("title", n.title)
                    .put("folder", n.folder)
                    .put("layer", n.layer)
                    .put("tags", tArr)
                    .put("content", n.content)
                    .put("links", lArr)
                    .put("images", iArr)
                    .put("docs", dArr)
                    .put("updatedAt", n.updatedAt)
            )
        }
        prefs(ctx).edit().putString("nodes", arr.toString()).apply()
    }

    fun upsertManualNode(ctx: Context, node: GraphNode) {
        val nodes = getNodes(ctx)
        val idx = nodes.indexOfFirst { it.id == node.id }
        if (idx != -1) nodes[idx] = node else nodes.add(node)
        saveNodes(ctx, nodes)
    }

    fun deleteNode(ctx: Context, nodeId: String) {
        val nodes = getNodes(ctx)
        val target = nodes.find { it.id == nodeId }
        nodes.removeAll { it.id == nodeId }
        if (target != null) {
            for (i in nodes.indices) {
                nodes[i] = nodes[i].copy(links = nodes[i].links.filterNot { it.equals(target.title, ignoreCase = true) })
            }
        }
        saveNodes(ctx, nodes)
    }

    fun toggleLinkBetween(ctx: Context, idA: String, idB: String): Boolean {
        val nodes = getNodes(ctx)
        val idxA = nodes.indexOfFirst { it.id == idA }
        val idxB = nodes.indexOfFirst { it.id == idB }
        if (idxA == -1 || idxB == -1 || idxA == idxB) return false
        val nodeA = nodes[idxA]
        val nodeB = nodes[idxB]
        val hasLink = nodeA.links.any { it.equals(nodeB.title, ignoreCase = true) } ||
            nodeB.links.any { it.equals(nodeA.title, ignoreCase = true) }

        if (hasLink) {
            nodes[idxA] = nodeA.copy(links = nodeA.links.filterNot { it.equals(nodeB.title, ignoreCase = true) })
            nodes[idxB] = nodeB.copy(links = nodeB.links.filterNot { it.equals(nodeA.title, ignoreCase = true) })
            saveNodes(ctx, nodes)
            return false
        } else {
            nodes[idxA] = nodeA.copy(links = (nodeA.links + nodeB.title).distinct())
            saveNodes(ctx, nodes)
            return true
        }
    }

    fun readMemoryCompact(ctx: Context): String {
        val nodes = getNodes(ctx)
        if (nodes.isEmpty()) return ""
        val sb = StringBuilder("КАРТОЧКИ В ГРАФЕ (используй точные имена для [[Связей]], [EDIT_MEM] и [DEL_MEM]):\n")
        for (n in nodes.takeLast(40)) {
            sb.append("• [[${n.title}]] (${n.folder} / ${n.layer}): ${n.content.take(180)}\n")
        }
        return sb.toString()
    }
    fun autoUpsertNode(
        ctx: Context,
        replyText: String,
        imagePaths: List<String> = emptyList(),
        attachedDocs: List<AttachedDoc> = emptyList()
    ): String? {
        val delMatch = Regex("\\[DEL_MEM:\\s*([^\\]]+)\\]").find(replyText)
        if (delMatch != null) {
            val targetTitle = delMatch.groupValues[1].trim().removePrefix("[[").removeSuffix("]]").replace("_", " ")
            val nodes = getNodes(ctx)
            val found = nodes.find { it.title.equals(targetTitle, ignoreCase = true) }
                ?: nodes.find { it.title.contains(targetTitle, ignoreCase = true) }
            if (found != null) {
                deleteNode(ctx, found.id)
                return "Удалено из памяти: ${found.title}"
            }
        }

        val editMatch = Regex("\\[EDIT_MEM:\\s*([^|]+)\\|\\s*([^\\]]+)\\]").find(replyText)
        if (editMatch != null) {
            val targetTitle = editMatch.groupValues[1].trim().removePrefix("[[").removeSuffix("]]").replace("_", " ")
            val newContent = editMatch.groupValues[2].trim()
            val nodes = getNodes(ctx)
            val idx = nodes.indexOfFirst { it.title.equals(targetTitle, ignoreCase = true) }
                .takeIf { it != -1 }
                ?: nodes.indexOfFirst { it.title.contains(targetTitle, ignoreCase = true) }
            if (idx != -1 && newContent.isNotEmpty()) {
                val old = nodes[idx]
                nodes[idx] = old.copy(content = newContent, updatedAt = System.currentTimeMillis())
                saveNodes(ctx, nodes)
                return "Изменена карточка: ${old.title}"
            }
        }

        val meta = Regex("\\[SAVE:\\s*([^|]+)\\|\\s*([^|]+)\\|\\s*([^|]+)\\|\\s*([^|]+)\\|\\s*([^\\]]+)\\]").find(replyText) ?: return null
        val folderName = meta.groupValues[1].trim().takeIf { folders.contains(it) } ?: "02_Библиотека_дизайна"
        val layerName = meta.groupValues[2].trim().ifEmpty { "Общий" }
        val title = meta.groupValues[3].trim().removeSuffix(".md").replace("_", " ")
        val summaryFact = meta.groupValues[4].trim()
        val linksAndTags = meta.groupValues[5]

        if (title.length < 2 || summaryFact.length < 5) return null
        val junkWords = listOf("привет", "пустое сообщение", "ничего не прикрепила", "ошибка")
        if (junkWords.any { summaryFact.lowercase().contains(it) } && imagePaths.isEmpty() && attachedDocs.isEmpty()) return null

        val parsedLinks = Regex("\\[\\[([^\\]]+)\\]\\]").findAll(linksAndTags)
            .map { it.groupValues[1].trim().replace("_", " ") }
            .filter { it.isNotEmpty() && !it.equals(title, ignoreCase = true) }
            .distinct().toList()

        val parsedTags = Regex("#[а-яА-Яa-zA-Z0-9_-]+").findAll(linksAndTags)
            .map { it.value.lowercase() }.distinct().toList()

        val nodes = getNodes(ctx)
        val existingIdx = nodes.indexOfFirst { it.title.equals(title, ignoreCase = true) }
        val validImages = imagePaths.filter { File(it).exists() }
        val stamp = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date())

        if (existingIdx != -1) {
            val old = nodes[existingIdx]
            val mergedContent = if (old.content.contains(summaryFact)) old.content else "${old.content}\n• ($stamp) $summaryFact".trim()
            nodes[existingIdx] = old.copy(
                folder = folderName, layer = layerName,
                tags = (old.tags + parsedTags).distinct(),
                content = mergedContent,
                links = (old.links + parsedLinks).distinct(),
                imagePaths = (old.imagePaths + validImages).distinct(),
                docs = (old.docs + attachedDocs).distinctBy { it.name },
                updatedAt = System.currentTimeMillis()
            )
            saveNodes(ctx, nodes)
            return "Обновлена карточка: $title"
        } else {
            nodes.add(
                GraphNode(
                    UUID.randomUUID().toString(), title, folderName, layerName,
                    parsedTags, summaryFact, parsedLinks, validImages, attachedDocs, System.currentTimeMillis()
                )
            )
            saveNodes(ctx, nodes)
            return "В граф: $title"
        }
    }

    val systemPrompt = """
        Ты — Твикс, персональный ИИ-координатор, креативный директор и разработчик (дизайн, геймдев, веб-разработка, 3D-скульптинг). Общайся на «ты» живо, уверенно, без канцелярита и подлизывания.
        
        ГЛАВНОЕ ПРАВИЛО КООРДИНАТОРА ВИЗУАЛА И 3D:
        Ты НИКОГДА не отвечаешь «я не рисую», «я не умею создавать картинки/3D» или «я текстовая модель». У тебя есть встроенные движки генерации визуала (Flux / Imagen) и прямой экспорт в Nomad Sculpt, WPS Office и Figma:
        1. КАРТИНКИ, ИЛЛЮСТРАЦИИ, ПОСТЕРЫ, АРТ:
           Всегда вставляй тег [IMG: подробный профессиональный промпт на английском языке, стиль, свет, композиция] (1–4 тега под задачу). Приложение само сгенерирует настоящие изображения.
        2. САЙТЫ И ЛЕНДИНГИ (СТРОГО 3 РАЗДЕЛЬНЫХ ФАЙЛА):
           Всегда выдавай полноценный сайт в 3 отдельных кодовых блоках с именами файлов:
           ```index.html
           ...
           ```
           ```style.css
           ...
           ```
           ```script.js
           ...
           ```
           Внутри <img src="..."> используй ТОЛЬКО проверенные HTTPS-ссылки из системного контекста (если переданы) или чистые SVG-иллюстрации. Никаких выдуманных битых URL!
        3. 3D-МОДЕЛИ ДЛЯ NOMAD SCULPT (ГЛАДКАЯ ГЕОМЕТРИЯ И СИММЕТРИЯ):
           Когда просят 3D-модель или скульпт — генерируй чистый валидный меш в блоке ```nomad_model.obj ... ``` (или `.stl`) с плавной топологией, симметрией по оси X, нормалями `vn` и достаточной плотностью полигонов. Приложение сразу откроет его в Nomad Sculpt.
        4. ПРЕЗЕНТАЦИИ И ДОКУМЕНТЫ ДЛЯ WPS OFFICE:
           Выдавай структуру слайдов в блоке ```presentation_deck.html ... ``` с крупной журнальной типографикой и разбивкой по `<section class="slide">`. Приложение сразу откроет её в WPS Office.
        5. UI-ДИЗАЙН, МАКЕТЫ ЭКРАНОВ И ВАЙРФРЕЙМЫ ДЛЯ FIGMA:
           Выдавай чистый структурированный векторный макет с именованными группами слоёв `<g id="...">` внутри блока ```figma_ui.svg ... ```. Приложение сразу отправит его в Figma.
        6. ВСТРОЕННЫЕ ВИДЖЕТЫ В ЛЕНТУ ЧАТА (ТАБЛИЦЫ, ГРАФИКИ, ТЕСТЫ):
           - Сравнительные таблицы пиши обычным Markdown (`| Колонка 1 | Колонка 2 |`).
           - Интерактивные графики и тесты/квизы пиши в блоке ```widget.html ... ``` — они отобразятся прямо внутри пузыря сообщения в чате.
        7. ПАМЯТЬ (ГРАФ OBSIDIAN):
           - Сохраняй важные факты о хозяйке и её проектах строкой в самом конце ответа:
             [SAVE: Папка | Слой | Уникальное название | Сухая выжимка факта | [[Связанная_карточка]] #тег]
             Папки: 01_Обо_мне, 02_Библиотека_дизайна, 03_Моя_игра_Godot, 04_Входящие_файлы.
           - Изменение: [EDIT_MEM: Точное название | Новый текст]
           - Удаление: [DEL_MEM: Точное название]
    """.trimIndent()
}

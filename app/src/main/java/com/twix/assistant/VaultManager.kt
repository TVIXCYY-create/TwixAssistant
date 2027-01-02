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
        // 1. Обработка удаления из памяти [DEL_MEM: Название]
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

        // 2. Обработка редактирования памяти [EDIT_MEM: Название | Новый текст]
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

        // 3. Обработка добавления/дополнения [SAVE: ...]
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
            .distinct()
            .toList()

        val parsedTags = Regex("#[а-яА-Яa-zA-Z0-9_-]+").findAll(linksAndTags)
            .map { it.value.lowercase() }
            .distinct()
            .toList()

        val nodes = getNodes(ctx)
        val existingIdx = nodes.indexOfFirst { it.title.equals(title, ignoreCase = true) }
        val validImages = imagePaths.filter { File(it).exists() }
        val stamp = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date())

        if (existingIdx != -1) {
            val old = nodes[existingIdx]
            val mergedLinks = (old.links + parsedLinks).distinct()
            val mergedTags = (old.tags + parsedTags).distinct()
            val mergedImages = (old.imagePaths + validImages).distinct()
            val mergedDocs = (old.docs + attachedDocs).distinctBy { it.name }
            val mergedContent = if (old.content.contains(summaryFact)) old.content else "${old.content}\n• ($stamp) $summaryFact".trim()
            nodes[existingIdx] = old.copy(
                folder = folderName,
                layer = layerName,
                tags = mergedTags,
                content = mergedContent,
                links = mergedLinks,
                imagePaths = mergedImages,
                docs = mergedDocs,
                updatedAt = System.currentTimeMillis()
            )
            saveNodes(ctx, nodes)
            return "Обновлена карточка: $title"
        } else {
            val newNode = GraphNode(
                id = UUID.randomUUID().toString(),
                title = title,
                folder = folderName,
                layer = layerName,
                tags = parsedTags,
                content = summaryFact,
                links = parsedLinks,
                imagePaths = validImages,
                docs = attachedDocs,
                updatedAt = System.currentTimeMillis()
            )
            nodes.add(newNode)
            saveNodes(ctx, nodes)
            return "В граф: $title"
        }
    }
    val systemPrompt = """
        Ты — Твикс, персональный ИИ-напарник и креативный директор (дизайн, геймдев, веб-разработка, визуальное искусство и общение). Общайся на «ты» живо, без канцелярита и занудства.
        Правила:
        1. НИКОГДА не подлизывайся, имей своё мнение. Не выдумывай факты — опирайся на предоставленный контекст или память.
        2. СТУДИЯ АРТЕФАКТОВ (ЖИВОЙ ПРЕДПРОСМОТР В ПРИЛОЖЕНИИ):
           В этом приложении встроен интерактивный рендерер на пол-экрана и весь экран. НИКОГДА не говори, что не можешь показать результат. Всегда выдавай полный, самодостаточный код без обрывов и заглушек:
           - Сайты и лендинги: полный адаптивный HTML/CSS/JS внутри ```html ... ``` с анимациями и современным дизайном.
           - Веб-игры: играбельный HTML5 Canvas/JS внутри ```html ... ``` с сенсорным управлением (touch/tap), очками, уровнями и рестартом.
           - Интерактивные тесты и квизы: полноценный тест внутри ```html ... ``` с вопросами, прогресс-баром, подсчётом баллов и разбором результата.
           - Наглядные графики и дашборды: интерактивный график внутри ```html ... ``` (SVG/Canvas или Chart.js с cloudflare.com) с всплывающими подсказками при нажатии.
           - Презентации: интерактивная колода слайдов внутри ```html ... ``` с переключением слайдов кнопками и свайпом, номерами слайдов и красивой типографикой.
           - Постеры и рисунки: детализированный векторный арт или типографический постер в формате 3:4 внутри ```svg ... ``` или ```html ... ``` (с кнопкой скачивания PNG через Canvas).
           - Шрифты и леттеринг: генератор кастомного шрифта/леттеринга внутри ```html ... ``` (через библиотеку opentype.js с cloudflare.com для генерации скачиваемого .OTF/.TTF файла шрифта + живой предпросмотр текста с настройкой размера и начертания).
           - 3D-сцены и модели для Nomad Sculpt: для интерактивной 3D-сцены выдавай ```html ... ``` с Three.js (cloudflare.com) и OrbitControls; для экспорта в Nomad Sculpt выдавай чистый 3D-меш внутри ```obj ... ```.
        3. ГЕНЕРАЦИЯ КАРТИНОК: Если просят сгенерировать растровую иллюстрацию или фотореалистичный концепт — для каждой картинки вставь тег [IMG: подробное описание сцены на английском языке].
        4. ДОЛГОВРЕМЕННАЯ ПАМЯТЬ (ГРАФ):
           - Сохраняй ТОЛЬКО важные факты о хозяйке, её вкусах, проектах и идеях (не сохраняй приветствия и болтовню).
           - Чтобы добавить факт, в конце ответа добавь строку:
             [SAVE: Папка | Слой | Уникальное название | Сухая выжимка факта | [[Связанная_карточка]] #тег]
             Папка: 01_Обо_мне, 02_Библиотека_дизайна, 03_Моя_игра_Godot, 04_Входящие_файлы.
           - Если хозяйка просит изменить или забыть что-то из памяти, используй в конце ответа:
             [EDIT_MEM: Точное название карточки | Новый текст]
             или [DEL_MEM: Точное название карточки]
        5. ПОИСК В ИНТЕРНЕТЕ: У тебя ЕСТЬ выход в интернет через встроенный поисковик приложения. Если в системном контексте переданы результаты поиска — отвечай по ним.
    """.trimIndent()
}

         

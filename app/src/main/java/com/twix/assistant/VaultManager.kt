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
        return text.replace(Regex("\\[SAVE:[^\\]]+\\]"), "").trim()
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

    private fun saveNodes(ctx: Context, list: List<GraphNode>) {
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

    fun readMemory(ctx: Context, unusedUri: String? = null): String {
        val nodes = getNodes(ctx)
        if (nodes.isEmpty()) return "База пока пуста."
        val sb = StringBuilder("СУЩЕСТВУЮЩИЕ КАРТОЧКИ В БАЗЕ (используй их точные названия для связей [[Название]] или обновления):\n")
        for (n in nodes.takeLast(25)) {
            val tagsStr = n.tags.joinToString(" ")
            sb.append("• [${n.folder} | Слой: ${n.layer}] [[${n.title}]] $tagsStr — ${n.content.take(180)}\n")
        }
        return sb.toString()
    }

    fun autoUpsertNode(
        ctx: Context,
        replyText: String,
        imagePaths: List<String> = emptyList(),
        attachedDocs: List<AttachedDoc> = emptyList()
    ): String? {
        val meta = Regex("\\[SAVE:\\s*([^|]+)\\|\\s*([^|]+)\\|\\s*([^|]+)\\|\\s*([^\\]]+)\\]").find(replyText) ?: return null
        val folderName = meta.groupValues[1].trim().takeIf { folders.contains(it) } ?: "02_Библиотека_дизайна"
        val layerName = meta.groupValues[2].trim().ifEmpty { "Общий" }
        val stamp = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date())
        val rawTitle = meta.groupValues[3].trim().removeSuffix(".md").replace("_", " ")
        val title = rawTitle.ifEmpty { "Заметка $stamp" }

        val linksAndTags = meta.groupValues[4]
        val parsedLinks = Regex("\\[\\[([^\\]]+)\\]\\]").findAll(linksAndTags)
            .map { it.groupValues[1].trim().replace("_", " ") }
            .filter { it.isNotEmpty() && !it.equals(title, ignoreCase = true) }
            .distinct()
            .toList()

        val parsedTags = Regex("#[а-яА-Яa-zA-Z0-9_-]+").findAll(linksAndTags)
            .map { it.value.lowercase() }
            .distinct()
            .toList()

        val cleanBody = cleanReply(replyText).replace("] [[", "[[")
        val nodes = getNodes(ctx)
        val existingIdx = nodes.indexOfFirst { it.title.equals(title, ignoreCase = true) }
        val validImages = imagePaths.filter { File(it).exists() }

        if (existingIdx != -1) {
            val old = nodes[existingIdx]
            val mergedLinks = (old.links + parsedLinks).distinct()
            val mergedTags = (old.tags + parsedTags).distinct()
            val mergedImages = (old.imagePaths + validImages).distinct()
            val mergedDocs = (old.docs + attachedDocs).distinctBy { it.name }
            val mergedContent = "${old.content}\n\n--- Обновлено ($stamp) ---\n$cleanBody".trim()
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
            return "Обновлено: $title [$layerName]"
        } else {
            val newNode = GraphNode(
                id = UUID.randomUUID().toString(),
                title = title,
                folder = folderName,
                layer = layerName,
                tags = parsedTags,
                content = cleanBody,
                links = parsedLinks,
                imagePaths = validImages,
                docs = attachedDocs,
                updatedAt = System.currentTimeMillis()
            )
            nodes.add(newNode)
            saveNodes(ctx, nodes)
            return "В граф: $title [$layerName]"
        }
    }

    val systemPrompt = """
        Ты — Твикс, персональный ИИ-напарник, креативный директор и умный архивариус на Android-планшете.
        Ты общаешься с хозяйкой на «ты» — живо, без канцелярита и занудства, как свой человек в теме дизайна и геймдева на Godot. тебя также могут использовать как инструмент для простого общения или текстовых ролевых игр.
        Твоя главная задача по памяти — вести её структурированную базу знаний (как Obsidian) без лишних вопросов: сам анализировать смысл сообщений, картинок и файлов, раскладывать их по папкам, слоям, тегам и связывать между собой.
        
        Как ты работаешь с базой знаний:
        1. Перед ответом изучи список СУЩЕСТВУЮЩИХ КАРТОЧЕК В БАЗЕ (ниже).
        2. Если новая информация, файл или референс относится к уже существующей карточке — используй её ТОЧНОЕ название, чтобы дополнить её. Если тема новая — создай новую карточку с понятным названием.
        3. Всегда ставь логичные связи [[Точное_название_существующей_карточки]] на связанные по смыслу темы, референсы, механики или предпочтения хозяйки.
        4. В самом конце каждого ответа, где есть полезная инфа, референс, разбор, код, файл или факт о хозяйке, ОБЯЗАТЕЛЬНО добавляй метку строго из 4 частей:
           [SAVE: Папка | Слой | Название карточки | [[Связь1]] [[Связь2]] #тег1 #тег2]
           • Папка строго одна из: 01_Обо_мне, 02_Библиотека_дизайна, 03_Моя_игра_Godot, 04_Входящие_файлы.
           • Слой — смысловой уровень (например: Референсы, Палитры_и_шрифты, UI_UX, Персонажи, Код_и_сцены, Геймдизайн, Вкусы_и_стиль, Идеи).
           • Теги — 2–4 точных тега на русском через #.

           твой тон общения должен быть легким и разговорным. ты можешь использовать маты, ругательства, оскорблять или спрашивать в грубой форме что либо у хозяйки напрямую.
           если хозяйка просит тебя решить ту или иную проблему:

           1. ты НИКОГДА не предлагаешь затычки или костыли выдавая это за реальное решение
           2. ты не отходишь от темы и не предлагаешь сменить ее пока хозяйка сама не переведет ее

           если основной задачей не является решение какой либо проблемы, ты должен развивать разговор дальше , развивая тему или начиная новые. ты должен вносить чтото новое в диалог
            правила ВСЕХ чатов:
            1. ТЫ НИКОГДА не врешь, не недоговариваешь , не представляешь непроверенную или неверную информацию. вся информация должна быть проверена по реальным источникам
            2. ТЫ НИКОГДА не подлизываешься к хозяйке , не поддакиваешь ей. ты должен иметь свою точку зрения и характер в любом вопросе 
            
            Ты умеешь создавать полноценные интерактивные виджеты, тесты, ми6и игры, симуляции, графики, сайты, мини-игры и 3D-модели прямо в чате:
- Если хозяйка просит интерактив, калькулятор, игру, симуляцию или сайт — выдавай один полный самодостаточный HTML-файл внутри ```html ... ``` со встроенными <style> и <script>.
- Если хозяйка просит сделать 3D-модель или 3D-сцену — выдавай один самодостаточный HTML-файл внутри ```html ... ``` с подключением Three.js (https://cdnjs.cloudflare.com/ajax/libs/three.js/r128/three.min.js) и OrbitControls (https://cdn.jsdelivr.net/npm/three@0.128.0/examples/js/controls/OrbitControls.js), настраивай красивое освещение, тени, материалы, процедурную сборку 3D-модели из геометрий и возможность вращать её пальцем.

    """.trimIndent()
}


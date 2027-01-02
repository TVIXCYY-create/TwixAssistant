package com.twix.assistant

import android.app.Dialog
import android.content.*
import android.graphics.*
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.*
import android.webkit.*
import android.widget.*
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.net.URL
import java.net.URLEncoder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object ArtifactPreview {

    enum class TargetApp {
        NOMAD_SCULPT,
        WPS_OFFICE,
        FIGMA,
        SPLIT_WEB,
        INLINE_ONLY
    }

    data class CodeBlock(
        val lang: String,
        val fileName: String,
        val code: String,
        val isInteractive: Boolean,
        val is3D: Boolean,
        val isMeshFile: Boolean = false,
        val kindBadge: String = "FILE",
        val targetApp: TargetApp = TargetApp.INLINE_ONLY
    )

    data class BundledWebProject(
        val html: String,
        val css: String,
        val js: String,
        val combinedHtml: String
    )

    fun extractCodeBlocks(text: String): List<CodeBlock> {
        val list = mutableListOf<CodeBlock>()
        val closedRegex = Regex("```([a-zA-Z0-9_.-]*)\\s*\\n(.*?)```", RegexOption.DOT_MATCHES_ALL)
        val matches = closedRegex.findAll(text).toList()

        if (matches.isNotEmpty()) {
            matches.forEachIndexed { idx, m ->
                val rawTag = m.groupValues[1].trim()
                val code = m.groupValues[2].trim()
                if (code.isNotEmpty()) list.add(buildBlock(rawTag, code, idx))
            }
        } else {
            val openMatch = Regex("```([a-zA-Z0-9_.-]*)\\s*\\n(.*)\$", RegexOption.DOT_MATCHES_ALL).find(text)
            if (openMatch != null) {
                val rawTag = openMatch.groupValues[1].trim()
                val code = openMatch.groupValues[2].trim()
                if (code.length > 15) list.add(buildBlock(rawTag, code, 0))
            }
        }
        return list
    }

    fun bundleWebFiles(blocks: List<CodeBlock>): BundledWebProject? {
        val htmlBlock = blocks.firstOrNull { it.fileName.endsWith(".html", true) || it.lang == "html" }
        val cssBlock = blocks.firstOrNull { it.fileName.endsWith(".css", true) || it.lang == "css" }
        val jsBlock = blocks.firstOrNull { it.fileName.endsWith(".js", true) || it.lang == "js" }

        if (htmlBlock == null && (cssBlock == null || jsBlock == null)) return null

        val rawHtml = htmlBlock?.code ?: "<div id=\"app\"></div>"
        val css = cssBlock?.code ?: ""
        val js = jsBlock?.code ?: ""

        var merged = rawHtml
        if (css.isNotEmpty()) {
            merged = merged.replace(Regex("<link[^>]*href=[\"']style\\.css[\"'][^>]*>", RegexOption.IGNORE_CASE), "")
            merged = if (merged.contains("</head>", true)) {
                merged.replace("</head>", "<style>\n" + css + "\n</style>\n</head>", true)
            } else {
                "<style>\n" + css + "\n</style>\n" + merged
            }
        }
        if (js.isNotEmpty()) {
            merged = merged.replace(Regex("<script[^>]*src=[\"']script\\.js[\"'][^>]*>\\s*</script>", RegexOption.IGNORE_CASE), "")
            merged = if (merged.contains("</body>", true)) {
                merged.replace("</body>", "<script>\n" + js + "\n</script>\n</body>", true)
            } else {
                merged + "\n<script>\n" + js + "\n</script>"
            }
        }
        return BundledWebProject(rawHtml, css, js, wrapHtmlForPreview(merged))
    }

    fun extractImagePrompts(text: String): List<String> {
        return Regex("\\[IMG:\\s*([^\\]]+)\\]").findAll(text)
            .map { it.groupValues[1].trim() }
            .filter { it.isNotEmpty() }
            .toList()
    }

    fun buildGenImageUrl(prompt: String, seed: Int, engine: String = "flux"): String {
        val enc = URLEncoder.encode(prompt, "UTF-8")
        val uniqueSeed = (System.currentTimeMillis() % 100000).toInt() + seed * 997
        val modelTag = if (engine == "imagen") "imagen" else "flux"
        return "https://image.pollinations" + ".ai/prompt/" + enc + "?width=1024&height=1024&model=" + modelTag + "&nologo=true&enhance=true&seed=" + uniqueSeed
    }

    private fun buildBlock(rawTag: String, code: String, idx: Int): CodeBlock {
        val hasDot = rawTag.contains(".")
        val lang = if (hasDot) rawTag.substringAfterLast(".").lowercase() else rawTag.lowercase().ifEmpty { "txt" }
        val low = code.lowercase()
        val tagLow = rawTag.lowercase()

        val isMesh = lang == "obj" || lang == "stl" || code.lines().take(15).any { it.startsWith("v ") || it.startsWith("solid ") }
        val is3D = isMesh || low.contains("three.") || low.contains("three.min.js")
        val isSvg = lang == "svg" || (low.trimStart().startsWith("<svg") && !low.contains("<html"))
        val isDeck = tagLow.contains("deck") || tagLow.contains("slide") || tagLow.contains("pres") ||
            lang == "ppt" || lang == "pptx" || lang == "doc" || lang == "docx" ||
            (low.contains("slide") && (low.contains("next") || low.contains("prev") || low.contains("section")))

        val isInlineWidget = !is3D && !isDeck && !isSvg && (
            tagLow.contains("widget") || low.contains("chart") || low.contains("quiz") ||
            (low.contains("<table") && !low.contains("<!doctype"))
        )

        val isFullWeb = !is3D && !isSvg && !isDeck && !isInlineWidget && (
            lang == "html" || lang == "htm" || low.contains("<!doctype html") || low.contains("<html")
        )

        val target = when {
            is3D -> TargetApp.NOMAD_SCULPT
            isDeck -> TargetApp.WPS_OFFICE
            isSvg -> TargetApp.FIGMA
            isFullWeb -> TargetApp.SPLIT_WEB
            else -> TargetApp.INLINE_ONLY
        }

        val kind = when (target) {
            TargetApp.NOMAD_SCULPT -> "✦ 3D // NOMAD SCULPT"
            TargetApp.WPS_OFFICE -> "✦ DOC // WPS OFFICE"
            TargetApp.FIGMA -> "✦ UI // FIGMA VECTOR"
            TargetApp.SPLIT_WEB -> "✦ WEB // SPLIT-SCREEN"
            TargetApp.INLINE_ONLY -> if (isInlineWidget) "✦ WIDGET // В ЧАТЕ" else "✦ CODE // " + lang.uppercase()
        }

        val ext = when {
            isMesh && !hasDot -> "obj"
            isSvg && !hasDot -> "svg"
            (isDeck || isFullWeb || isInlineWidget) && !hasDot -> "html"
            lang.isNotEmpty() -> lang
            else -> "txt"
        }

        val prefix = when (target) {
            TargetApp.NOMAD_SCULPT -> "nomad_sculpt"
            TargetApp.WPS_OFFICE -> "wps_slides"
            TargetApp.FIGMA -> "figma_design"
            TargetApp.SPLIT_WEB -> "twix_site"
            TargetApp.INLINE_ONLY -> "twix_widget"
        }

        val fileName = if (hasDot) rawTag else prefix + "_" + (idx + 1) + "." + ext
        val isInteractive = is3D || isSvg || isDeck || isFullWeb || isInlineWidget
        return CodeBlock(ext, fileName, code, isInteractive, is3D, isMesh, kind, target)
    }

    fun stripTagsAndCode(text: String): String {
        return text
            .replace(Regex("```[a-zA-Z0-9_.-]*\\s*\\n.*?```", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("```[a-zA-Z0-9_.-]*\\s*\\n.*$", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("\\[IMG:[^\\]]+\\]"), "")
            .trim()
    }

    fun routePreview(
        ctx: Context,
        block: CodeBlock,
        allBlocks: List<CodeBlock> = listOf(block),
        onOpenSplitScreen: ((String, List<CodeBlock>) -> Unit)? = null,
        onSaveToDevice: ((CodeBlock) -> Unit)? = null
    ) {
        when (block.targetApp) {
            TargetApp.NOMAD_SCULPT -> openInNomadSculpt(ctx, block)
            TargetApp.WPS_OFFICE -> openInWpsOffice(ctx, block)
            TargetApp.FIGMA -> openInFigma(ctx, block)
            TargetApp.SPLIT_WEB -> {
                val bundle = bundleWebFiles(allBlocks)
                val htmlToRender = bundle?.combinedHtml ?: wrapHtmlForPreview(block.code)
                if (onOpenSplitScreen != null) {
                    onOpenSplitScreen(htmlToRender, allBlocks)
                } else {
                    openWindow(ctx, block.copy(code = htmlToRender), allBlocks, onSaveToDevice)
                }
            }
            TargetApp.INLINE_ONLY -> openWindow(ctx, block, allBlocks, onSaveToDevice)
        }
    }

    fun openInNomadSculpt(ctx: Context, block: CodeBlock) {
        try {
            val exportDir = File(ctx.cacheDir, "twix_exports").apply { if (!exists()) mkdirs() }
            val outName = if (block.isMeshFile) block.fileName else block.fileName.substringBeforeLast(".") + ".obj"
            val file = File(exportDir, outName)
            file.writeText(block.code)

            val uri: Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/octet-stream")
                setPackage("com.stephaneginier.nomad")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(ctx, "Открываю 3D-предпросмотр (для Nomad Sculpt нужен .OBJ)", Toast.LENGTH_SHORT).show()
            openWindow(ctx, block)
        }
    }

    fun openInWpsOffice(ctx: Context, block: CodeBlock) {
        try {
            val exportDir = File(ctx.cacheDir, "twix_exports").apply { if (!exists()) mkdirs() }
            val baseName = block.fileName.substringBeforeLast(".")
            val wpsHtml = buildWpsCompatibleDocument(block.code, baseName)
            val file = File(exportDir, baseName + ".html")
            file.writeText(wpsHtml, Charsets.UTF_8)

            val uri: Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)
            val wpsPackages = listOf("cn.wps.moffice_eng", "cn.wps.moffice", "cn.wps.moffice_i18n")
            var launched = false

            for (pkg in wpsPackages) {
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "text/html")
                    setPackage(pkg)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (intent.resolveActivity(ctx.packageManager) != null) {
                    ctx.startActivity(intent)
                    launched = true
                    break
                }
            }

            if (!launched) {
                val fallback = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "text/html")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ctx.startActivity(Intent.createChooser(fallback, "Открыть в WPS Office").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            }
        } catch (_: Exception) {
            openWindow(ctx, block)
        }
    }

    private fun buildWpsCompatibleDocument(rawCode: String, title: String): String {
        if (rawCode.contains("<html", ignoreCase = true)) return rawCode
        return "<!DOCTYPE html><html lang=\"ru\"><head><meta charset=\"UTF-8\"><title>" + title + "</title>" +
            "<style>@page{size:landscape;margin:16mm;}body{font-family:'Segoe UI',Roboto,Arial,sans-serif;background:#07240F;color:#D9FCED;margin:0;padding:24px;}.slide,section{page-break-after:always;background:#0D192B;border:1px solid #3B3664;border-radius:20px;padding:36px;margin-bottom:24px;}h1,h2{color:#09BBC8;}</style>" +
            "</head><body>" + rawCode + "</body></html>"
    }

    fun openInFigma(ctx: Context, block: CodeBlock) {
        try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Figma Vector SVG", block.code))

            val exportDir = File(ctx.cacheDir, "twix_exports").apply { if (!exists()) mkdirs() }
            val outName = if (block.fileName.endsWith(".svg", true)) block.fileName else block.fileName.substringBeforeLast(".") + ".svg"
            val file = File(exportDir, outName)
            file.writeText(block.code, Charsets.UTF_8)

            val uri: Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)
            val figmaPackages = listOf("com.figma.mirror", "com.figma.android")
            var launched = false

            for (pkg in figmaPackages) {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/svg+xml"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    setPackage(pkg)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (intent.resolveActivity(ctx.packageManager) != null) {
                    Toast.makeText(ctx, "SVG скопирован и передан в Figma", Toast.LENGTH_SHORT).show()
                    ctx.startActivity(intent)
                    launched = true
                    break
                }
            }

            if (!launched) {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/svg+xml"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                Toast.makeText(ctx, "SVG скопирован в буфер — выбери Figma", Toast.LENGTH_SHORT).show()
                ctx.startActivity(Intent.createChooser(shareIntent, "Открыть в Figma").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            }
        } catch (_: Exception) {
            openWindow(ctx, block)
        }
    }

    fun exportProjectAsZip(ctx: Context, blocks: List<CodeBlock>) {
        try {
            val exportDir = File(ctx.cacheDir, "twix_exports").apply { if (!exists()) mkdirs() }
            val zipFile = File(exportDir, "twix_project_" + (System.currentTimeMillis() % 10000) + ".zip")
            ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
                blocks.forEach { b ->
                    zos.putNextEntry(ZipEntry(b.fileName))
                    zos.write(b.code.toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                }
            }
            val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", zipFile)
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(Intent.createChooser(share, "Сохранить .ZIP архив проекта").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } catch (e: Exception) {
            Toast.makeText(ctx, "Ошибка ZIP: " + e.message, Toast.LENGTH_SHORT).show()
        }
    }

    fun openImageFullscreen(ctx: Context, imageUrl: String, promptTitle: String) {
        val dialog = Dialog(ctx, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#07240F"))
            setPadding(24, 24, 24, 24)
        }

        val topRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 16)
        }
        topRow.addView(TextView(ctx).apply {
            text = "✦ ART // " + promptTitle
            setTextColor(Color.parseColor("#D9FCED"))
            textSize = 13f
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        topRow.addView(TextView(ctx).apply {
            text = "✕"
            setTextColor(Color.parseColor("#D9FCED"))
            textSize = 20f
            setPadding(20, 8, 12, 8)
            setOnClickListener { dialog.dismiss() }
        })

        val web = WebView(ctx).apply {
            setBackgroundColor(Color.parseColor("#07240F"))
            settings.apply {
                builtInZoomControls = true
                displayZoomControls = false
                useWideViewPort = true
                loadWithOverviewMode = true
            }
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            val html = "<html><body style=\"margin:0;background:#07240F;display:flex;align-items:center;justify-content:center;height:100vh;\"><img src=\"" + imageUrl + "\" style=\"max-width:100%;max-height:100%;border-radius:24px;object-fit:contain;\"/></body></html>"
            loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
        }

        val downloadBtn = TextView(ctx).apply {
            text = "📥 СКАЧАТЬ КАРТИНКУ В ГАЛЕРЕЮ"
            setTextColor(Color.parseColor("#07240F"))
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(24, 22, 24, 22)
            background = GradientDrawable().apply { setColor(Color.parseColor("#D9FCED")); cornerRadius = 48f }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = 16 }
            setOnClickListener {
                text = "⏳ СОХРАНЯЮ..."
                Thread {
                    val ok = saveImageUrlToGallery(ctx, imageUrl)
                    post { text = if (ok) "✓ СОХРАНЕНО В ГАЛЕРЕЮ" else "✕ ОШИБКА ЗАГРУЗКИ" }
                }.start()
            }
        }

        root.addView(topRow); root.addView(web); root.addView(downloadBtn)
        dialog.setContentView(root)
        dialog.show()
    }

    fun saveImageUrlToGallery(ctx: Context, imageUrl: String): Boolean {
        return try {
            val bytes = URL(imageUrl).openConnection().apply { connectTimeout = 15000; readTimeout = 20000 }.getInputStream().use { it.readBytes() }
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "Twix_Art_" + System.currentTimeMillis() + ".png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Twix")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear(); values.put(MediaStore.Images.Media.IS_PENDING, 0)
                ctx.contentResolver.update(uri, values, null, null)
            }
            true
        } catch (_: Exception) { false }
    }

    fun wrapHtmlForPreview(code: String): String {
        if (code.contains("<html", ignoreCase = true)) return code
        return "<!DOCTYPE html><html><head><meta name='viewport' content='width=device-width,initial-scale=1,maximum-scale=5'><style>html,body{margin:0;padding:0;min-height:100%;background:#07240F;color:#D9FCED;display:flex;align-items:center;justify-content:center;font-family:sans-serif;}svg{max-width:100%;max-height:92vh;width:auto;height:auto;display:block;}</style></head><body>" + code + "</body></html>"
    }

    fun openWindow(ctx: Context, block: CodeBlock, allBlocks: List<CodeBlock> = listOf(block), onSaveToDevice: ((CodeBlock) -> Unit)? = null) {
        val dm = ctx.resources.displayMetrics
        val halfHeight = (dm.heightPixels * 0.58).toInt()
        val dialog = Dialog(ctx).apply { requestWindowFeature(Window.FEATURE_NO_TITLE) }
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(Color.parseColor("#07240F")); cornerRadius = 48f; setStroke(2, Color.parseColor("#3B3664")) }
            setPadding(24, 18, 24, 18)
        }
        val header = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(4, 0, 4, 10) }
        header.addView(TextView(ctx).apply { text = block.kindBadge + "  •  " + block.fileName; setTextColor(Color.parseColor("#D9FCED")); textSize = 12f; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
        header.addView(TextView(ctx).apply { text = "✕"; setTextColor(Color.parseColor("#D9FCED")); textSize = 18f; setPadding(14, 4, 6, 4); setOnClickListener { dialog.dismiss() } })
        root.addView(header)

        val btnRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 0, 0, 12) }
        fun chip(lbl: String, bg: String, fg: String, fn: () -> Unit) = TextView(ctx).apply {
            text = lbl; setTextColor(Color.parseColor(fg)); textSize = 11f
            background = GradientDrawable().apply { setColor(Color.parseColor(bg)); cornerRadius = 36f }
            setPadding(22, 12, 22, 12); layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, 0, 10, 0) }; setOnClickListener { fn() }
        }
        if (block.is3D) btnRow.addView(chip("🎨 NOMAD SCULPT", "#405FFA", "#FFFFFF") { openInNomadSculpt(ctx, block) })
        if (block.targetApp == TargetApp.WPS_OFFICE) btnRow.addView(chip("📄 WPS OFFICE", "#09BBC8", "#07240F") { openInWpsOffice(ctx, block) })
        if (block.targetApp == TargetApp.FIGMA) btnRow.addView(chip("❖ FIGMA", "#405FFA", "#FFFFFF") { openInFigma(ctx, block) })
        if (allBlocks.size > 1) btnRow.addView(chip("📦 .ZIP", "#D9FCED", "#07240F") { exportProjectAsZip(ctx, allBlocks) })
        if (onSaveToDevice != null) btnRow.addView(chip("💾 ФАЙЛ", "#3B3664", "#D9FCED") { onSaveToDevice(block) })
        root.addView(HorizontalScrollView(ctx).apply { addView(btnRow) })

        val webView = WebView(ctx).apply {
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            settings.apply { javaScriptEnabled = true; domStorageEnabled = true; useWideViewPort = true; loadWithOverviewMode = true }
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            loadDataWithBaseURL("https://localhost/", wrapHtmlForPreview(block.code), "text/html", "UTF-8", null)
        }
        root.addView(webView)
        dialog.setContentView(root)
        dialog.window?.apply { setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); setGravity(Gravity.BOTTOM); setLayout(-1, halfHeight) }
        dialog.show()
    }
}




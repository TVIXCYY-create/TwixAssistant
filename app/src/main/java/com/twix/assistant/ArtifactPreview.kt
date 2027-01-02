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
import java.io.OutputStream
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

    data class QuizItem(
        val question: String,
        val options: List<String>
    )

    data class BundledWebProject(
        val html: String,
        val css: String,
        val js: String,
        val combinedHtml: String
    )

    fun extractQuizItems(text: String): List<QuizItem> {
        return Regex("\\[QUIZ:\\s*([^\\]]+)\\]").findAll(text).mapNotNull { m ->
            val parts = m.groupValues[1].split("|").map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size >= 2) QuizItem(parts[0], parts.drop(1)) else null
        }.toList()
    }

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
        val htmlBlock = blocks.lastOrNull { it.fileName.endsWith(".html", true) || it.lang == "html" }
        val cssBlock = blocks.lastOrNull { it.fileName.endsWith(".css", true) || it.lang == "css" }
        val jsBlock = blocks.lastOrNull { it.fileName.endsWith(".js", true) || it.lang == "js" }

        if (htmlBlock == null && cssBlock == null && jsBlock == null) return null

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

    fun normalizeObjText(raw: String): String {
        if (raw.lines().size > 8) return raw
        return raw
            .replace(Regex("\\s+(v\\s+[-0-9.])"), "\n$1")
            .replace(Regex("\\s+(vn\\s+[-0-9.])"), "\n$1")
            .replace(Regex("\\s+(vt\\s+[-0-9.])"), "\n$1")
            .replace(Regex("\\s+(f\\s+[0-9])"), "\n$1")
            .replace(Regex("\\s+(g\\s+)"), "\n$1")
            .replace(Regex("\\s+(o\\s+)"), "\n$1")
            .trim()
    }

    private fun buildBlock(rawTag: String, rawCode: String, idx: Int): CodeBlock {
        val hasDot = rawTag.contains(".")
        val lang = if (hasDot) rawTag.substringAfterLast(".").lowercase() else rawTag.lowercase().ifEmpty { "txt" }
        val low = rawCode.lowercase()
        val tagLow = rawTag.lowercase()

        val isMesh = lang == "obj" || lang == "stl" || rawCode.take(300).contains(Regex("(^|\\s)v\\s+[-0-9.]"))
        val code = if (isMesh && lang != "stl") normalizeObjText(rawCode) else rawCode
        val is3D = isMesh || low.contains("three.") || low.contains("three.min.js")
        val isSvg = lang == "svg" || (low.trimStart().startsWith("<svg") && !low.contains("<html"))

        val isInlineWidget = !is3D && !isSvg && (
            tagLow.contains("widget") || low.contains("chart") || low.contains("quiz") ||
            (low.contains("<table") && !low.contains("<!doctype"))
        )

        val isDeck = !is3D && !isSvg && !isInlineWidget && (
            tagLow.contains("deck") || tagLow.contains("slide") || tagLow.contains("pres") ||
            lang == "ppt" || lang == "pptx" || lang == "doc" || lang == "docx" ||
            (low.contains("class=\"slide\"") || low.contains("class='slide'"))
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
            .replace(Regex("\\[QUIZ:[^\\]]+\\]"), "")
            .trim()
    }

    fun buildRenderableHtmlForBlock(block: CodeBlock, allBlocks: List<CodeBlock>): String {
        if (block.isMeshFile) return wrapObjInNomadViewerHtml(block.code)
        val bundle = bundleWebFiles(allBlocks)
        if (bundle != null && (block.targetApp == TargetApp.SPLIT_WEB || block.lang in listOf("html", "css", "js"))) {
            return bundle.combinedHtml
        }
        return wrapHtmlForPreview(block.code)
    }

    fun routePreview(
        ctx: Context,
        block: CodeBlock,
        allBlocks: List<CodeBlock> = listOf(block),
        onOpenSplitScreen: ((String, List<CodeBlock>) -> Unit)? = null
    ) {
        val html = buildRenderableHtmlForBlock(block, allBlocks)
        onOpenSplitScreen?.invoke(html, allBlocks)

        when (block.targetApp) {
            TargetApp.NOMAD_SCULPT -> openInNomadSculpt(ctx, block)
            TargetApp.WPS_OFFICE -> openInWpsOffice(ctx, block)
            TargetApp.FIGMA -> openInFigma(ctx, block)
            else -> {}
        }
    }

    fun openInNomadSculpt(ctx: Context, block: CodeBlock) {
        try {
            val exportDir = File(ctx.cacheDir, "twix_exports").apply { if (!exists()) mkdirs() }
            val outName = if (block.isMeshFile) block.fileName else block.fileName.substringBeforeLast(".") + ".obj"
            val file = File(exportDir, outName)
            file.writeText(normalizeObjText(block.code), Charsets.UTF_8)

            val uri: Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "*/*")
                setPackage("com.stephaneginier.nomad")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (viewIntent.resolveActivity(ctx.packageManager) != null) {
                ctx.startActivity(viewIntent)
                return
            }
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/octet-stream"
                putExtra(Intent.EXTRA_STREAM, uri)
                setPackage("com.stephaneginier.nomad")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (sendIntent.resolveActivity(ctx.packageManager) != null) {
                ctx.startActivity(sendIntent)
            } else {
                Toast.makeText(ctx, "3D-модель открыта в правом Split-Screen (Nomad Sculpt не найден)", Toast.LENGTH_SHORT).show()
            }
        } catch (_: Exception) {
            Toast.makeText(ctx, "3D-модель открыта в правом Split-Screen", Toast.LENGTH_SHORT).show()
        }
    }

    fun openInWpsOffice(ctx: Context, block: CodeBlock) {
        try {
            val exportDir = File(ctx.cacheDir, "twix_exports").apply { if (!exists()) mkdirs() }
            val baseName = block.fileName.substringBeforeLast(".")
            val wpsHtml = if (block.code.contains("<html", true)) block.code else {
                "<!DOCTYPE html><html lang=\"ru\"><head><meta charset=\"UTF-8\"><title>" + baseName + "</title>" +
                    "<style>@page{size:landscape;margin:16mm;}body{font-family:sans-serif;background:#07240F;color:#D9FCED;padding:24px;}.slide,section{page-break-after:always;background:#0D192B;border:1px solid #3B3664;border-radius:20px;padding:36px;margin-bottom:24px;}h1,h2{color:#09BBC8;}</style>" +
                    "</head><body>" + block.code + "</body></html>"
            }
            val file = File(exportDir, baseName + ".html")
            file.writeText(wpsHtml, Charsets.UTF_8)

            val uri: Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)
            val wpsPackages = listOf("cn.wps.moffice_eng", "cn.wps.moffice", "cn.wps.moffice_i18n")
            for (pkg in wpsPackages) {
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "text/html")
                    setPackage(pkg)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (intent.resolveActivity(ctx.packageManager) != null) {
                    ctx.startActivity(intent)
                    return
                }
            }
        } catch (_: Exception) {}
    }

    fun openInFigma(ctx: Context, block: CodeBlock) {
        try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Figma Vector SVG", block.code))
            Toast.makeText(ctx, "SVG скопирован в буфер для Figma и открыт справа", Toast.LENGTH_SHORT).show()

            val exportDir = File(ctx.cacheDir, "twix_exports").apply { if (!exists()) mkdirs() }
            val outName = if (block.fileName.endsWith(".svg", true)) block.fileName else block.fileName.substringBeforeLast(".") + ".svg"
            val file = File(exportDir, outName)
            file.writeText(block.code, Charsets.UTF_8)

            val uri: Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)
            for (pkg in listOf("com.figma.mirror", "com.figma.android")) {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/svg+xml"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    setPackage(pkg)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (intent.resolveActivity(ctx.packageManager) != null) {
                    ctx.startActivity(intent)
                    return
                }
            }
        } catch (_: Exception) {}
    }

    fun writeZipToStream(out: OutputStream, blocks: List<CodeBlock>) {
        ZipOutputStream(out).use { zos ->
            val usedNames = mutableSetOf<String>()
            blocks.forEachIndexed { i, b ->
                var name = b.fileName
                if (!usedNames.add(name)) name = "file_" + (i + 1) + "_" + name
                zos.putNextEntry(ZipEntry(name))
                zos.write(b.code.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
    }

    fun openLocalImageFullscreen(ctx: Context, filePath: String, promptTitle: String) {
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

        val iv = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            BitmapFactory.decodeFile(filePath)?.let { setImageBitmap(it) }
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
                val ok = saveLocalFileToGallery(ctx, filePath)
                text = if (ok) "✓ СОХРАНЕНО В ГАЛЕРЕЮ" else "✕ ОШИБКА СОХРАНЕНИЯ"
            }
        }

        root.addView(topRow); root.addView(iv); root.addView(downloadBtn)
        dialog.setContentView(root)
        dialog.show()
    }

    fun saveLocalFileToGallery(ctx: Context, filePath: String): Boolean {
        return try {
            val f = File(filePath)
            if (!f.exists()) return false
            val bytes = f.readBytes()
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

    fun wrapObjInNomadViewerHtml(objData: String): String {
        val escaped = normalizeObjText(objData).replace("\\", "\\\\").replace("`", "\\`").replace("\$", "\\\$")
        val cdn = "cdnjs.cloudflare" + ".com"
        return "<!DOCTYPE html><html><head><meta name='viewport' content='width=device-width,initial-scale=1,user-scalable=no'>" +
            "<style>html,body{margin:0;padding:0;width:100%;height:100%;overflow:hidden;background:#07240F;}canvas{display:block;width:100%;height:100%;}</style>" +
            "<script src=\"https://" + cdn + "/ajax/libs/three.js/r128/three.min.js\"></script>" +
            "<script src=\"https://" + cdn + "/ajax/libs/three.js/r128/examples/js/controls/OrbitControls.js\"></script>" +
            "<script src=\"https://" + cdn + "/ajax/libs/three.js/r128/examples/js/loaders/OBJLoader.js\"></script></head><body><script>" +
            "const scene=new THREE.Scene();scene.background=new THREE.Color(0x07240F);" +
            "const camera=new THREE.PerspectiveCamera(45,window.innerWidth/window.innerHeight,0.01,1000);camera.position.set(0,1.5,4);" +
            "const renderer=new THREE.WebGLRenderer({antialias:true});renderer.setSize(window.innerWidth,window.innerHeight);renderer.setPixelRatio(window.devicePixelRatio);document.body.appendChild(renderer.domElement);" +
            "const controls=new THREE.OrbitControls(camera,renderer.domElement);controls.enableDamping=true;" +
            "scene.add(new THREE.AmbientLight(0xffffff,0.5));const k=new THREE.DirectionalLight(0xD9FCED,1.1);k.position.set(4,6,5);scene.add(k);" +
            "const r=new THREE.DirectionalLight(0x405FFA,0.6);r.position.set(-4,-2,-4);scene.add(r);" +
            "const mat=new THREE.MeshStandardMaterial({color:0x09BBC8,roughness:0.35,metalness:0.08});" +
            "const obj=new THREE.OBJLoader().parse(`" + escaped + "`);" +
            "obj.traverse(c=>{if(c.isMesh){c.material=mat;c.geometry.computeVertexNormals();}});" +
            "const box=new THREE.Box3().setFromObject(obj);const c=box.getCenter(new THREE.Vector3());const s=box.getSize(new THREE.Vector3()).length()||1;" +
            "obj.position.sub(c);obj.scale.setScalar(2.2/s);scene.add(obj);" +
            "function anim(){requestAnimationFrame(anim);controls.update();renderer.render(scene,camera);}anim();" +
            "</script></body></html>"
    }
}

 


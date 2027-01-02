 package com.twix.assistant

import android.app.Dialog
import android.content.*
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.*
import android.widget.*
import androidx.core.content.FileProvider
import java.io.File
import java.io.OutputStream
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
            tagLow.contains("widget") || low.contains("twix.savetoobsidian") ||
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
            TargetApp.INLINE_ONLY -> if (isInlineWidget) "✦ INTERACTIVE // В ЧАТЕ" else "✦ CODE // " + lang.uppercase()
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

    fun saveToPublicDownloads(ctx: Context, fileName: String, content: ByteArray, mimeType: String): Uri? {
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Twix")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(content) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                ctx.contentResolver.update(uri, values, null, null)
            }
            uri
        } catch (_: Exception) {
            null
        }
    }

    fun openInNomadSculpt(ctx: Context, block: CodeBlock) {
        val objClean = normalizeObjText(block.code)
        val outName = if (block.isMeshFile) block.fileName else block.fileName.substringBeforeLast(".") + ".obj"
        saveToPublicDownloads(ctx, outName, objClean.toByteArray(Charsets.UTF_8), "application/octet-stream")

        try {
            val exportDir = File(ctx.cacheDir, "twix_exports").apply { if (!exists()) mkdirs() }
            val file = File(exportDir, outName).apply { writeText(objClean, Charsets.UTF_8) }
            val uri: Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)

            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "*/*")
                setPackage("com.stephaneginier.nomad")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(viewIntent)
            Toast.makeText(ctx, "Открываю в Nomad Sculpt (Загрузки/Twix/$outName)", Toast.LENGTH_LONG).show()
            return
        } catch (_: Exception) {}

        try {
            val launch = ctx.packageManager.getLaunchIntentForPackage("com.stephaneginier.nomad")
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(launch)
                Toast.makeText(ctx, "Nomad Sculpt запущен! Импортируй из Загрузки/Twix/$outName", Toast.LENGTH_LONG).show()
                return
            }
        } catch (_: Exception) {}

        Toast.makeText(ctx, "3D-сцена открыта справа (файл в Загрузки/Twix/$outName)", Toast.LENGTH_LONG).show()
    }

    fun openInWpsOffice(ctx: Context, block: CodeBlock) {
        val baseName = block.fileName.substringBeforeLast(".")
        val wpsHtml = if (block.code.contains("<html", true)) block.code else {
            "<!DOCTYPE html><html lang=\"ru\"><head><meta charset=\"UTF-8\"><title>" + baseName + "</title>" +
                "<style>@page{size:landscape;margin:14mm;}body{font-family:sans-serif;background:#07240F;color:#D9FCED;padding:24px;}.slide,section{page-break-after:always;background:#0D192B;border:1px solid #3B3664;border-radius:20px;padding:36px;margin-bottom:24px;}h1,h2{color:#09BBC8;}img{max-width:100%;border-radius:14px;}</style>" +
                "</head><body>" + block.code + "</body></html>"
        }
        val outName = baseName + ".html"
        saveToPublicDownloads(ctx, outName, wpsHtml.toByteArray(Charsets.UTF_8), "text/html")

        val exportDir = File(ctx.cacheDir, "twix_exports").apply { if (!exists()) mkdirs() }
        val file = File(exportDir, outName).apply { writeText(wpsHtml, Charsets.UTF_8) }
        val uri: Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)

        val wpsPackages = listOf("cn.wps.moffice_eng", "cn.wps.moffice", "cn.wps.moffice_i18n")
        for (pkg in wpsPackages) {
            try {
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "text/html")
                    setPackage(pkg)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ctx.startActivity(intent)
                Toast.makeText(ctx, "Открыто в WPS Office (Загрузки/Twix/$outName)", Toast.LENGTH_LONG).show()
                return
            } catch (_: Exception) {}
        }

        try {
            val chooser = Intent.createChooser(
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "text/html")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                },
                "Открыть презентацию в WPS Office"
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            ctx.startActivity(chooser)
        } catch (_: Exception) {
            Toast.makeText(ctx, "Файл сохранён в Загрузки/Twix/$outName", Toast.LENGTH_LONG).show()
        }
    }

    fun openInFigma(ctx: Context, block: CodeBlock) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Figma Vector SVG", block.code))
        val outName = if (block.fileName.endsWith(".svg", true)) block.fileName else block.fileName.substringBeforeLast(".") + ".svg"
        saveToPublicDownloads(ctx, outName, block.code.toByteArray(Charsets.UTF_8), "image/svg+xml")

        val exportDir = File(ctx.cacheDir, "twix_exports").apply { if (!exists()) mkdirs() }
        val file = File(exportDir, outName).apply { writeText(block.code, Charsets.UTF_8) }
        val uri: Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", file)

        for (pkg in listOf("com.figma.mirror", "com.figma.android")) {
            try {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/svg+xml"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    setPackage(pkg)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ctx.startActivity(intent)
                Toast.makeText(ctx, "SVG передан в Figma и скопирован в буфер", Toast.LENGTH_SHORT).show()
                return
            } catch (_: Exception) {}
        }
        Toast.makeText(ctx, "SVG скопирован в буфер для Figma (Загрузки/Twix/$outName)", Toast.LENGTH_LONG).show()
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
        return "<!DOCTYPE html><html><head><meta name='viewport' content='width=device-width,initial-scale=1,user-scalable=no'>" +
            "<style>html,body{margin:0;padding:0;width:100%;height:100%;overflow:hidden;background:#07240F;color:#D9FCED;font-family:monospace;}" +
            "#hud{position:fixed;top:12px;left:12px;font-size:11px;background:rgba(11,38,24,0.85);padding:6px 12px;border-radius:16px;border:1px solid #09BBC8;}" +
            "canvas{display:block;width:100%;height:100%;touch-action:none;}</style></head><body>" +
            "<div id='hud'>✦ 3D VIEWPORT • Вращай пальцем</div><canvas id='c'></canvas><script>" +
            "const raw=`" + escaped + "`;const verts=[],faces=[];" +
            "raw.split(/\\r?\\n/).forEach(l=>{const p=l.trim().split(/\\s+/);" +
            "if(p[0]==='v'&&p.length>=4)verts.push([+p[1],+p[2],+p[3]]);" +
            "else if(p[0]==='f'&&p.length>=4){const idx=p.slice(1).map(s=>parseInt(s.split('/')[0],10)-1).filter(n=>!isNaN(n));if(idx.length>=3)faces.push(idx);}});" +
            "let minX=1e9,maxX=-1e9,minY=1e9,maxY=-1e9,minZ=1e9,maxZ=-1e9;" +
            "verts.forEach(v=>{if(v[0]<minX)minX=v[0];if(v[0]>maxX)maxX=v[0];if(v[1]<minY)minY=v[1];if(v[1]>maxY)maxY=v[1];if(v[2]<minZ)minZ=v[2];if(v[2]>maxZ)maxZ=v[2];});" +
            "const cx=(minX+maxX)/2||0,cy=(minY+maxY)/2||0,cz=(minZ+maxZ)/2||0,sc=2.2/(Math.max(maxX-minX,maxY-minY,maxZ-minZ)||1);" +
            "const nv=verts.map(v=>[(v[0]-cx)*sc,(v[1]-cy)*sc,(v[2]-cz)*sc]);" +
            "const cv=document.getElementById('c'),ctx=cv.getContext('2d');let W,H,rx=0.4,ry=0.6,drag=false,lx=0,ly=0;" +
            "function rs(){W=cv.width=innerWidth*devicePixelRatio;H=cv.height=innerHeight*devicePixelRatio;}addEventListener('resize',rs);rs();" +
            "cv.addEventListener('pointerdown',e=>{drag=true;lx=e.clientX;ly=e.clientY;});addEventListener('pointerup',()=>drag=false);" +
            "addEventListener('pointermove',e=>{if(!drag)return;ry+=(e.clientX-lx)*0.012;rx+=(e.clientY-ly)*0.012;lx=e.clientX;ly=e.clientY;});" +
            "function draw(){requestAnimationFrame(draw);if(!drag)ry+=0.006;ctx.clearRect(0,0,W,H);" +
            "if(!nv.length){ctx.fillStyle='#D9FCED';ctx.font='28px sans-serif';ctx.fillText('Пустая геометрия .OBJ',40,H/2);return;}" +
            "const cosY=Math.cos(ry),sinY=Math.sin(ry),cosX=Math.cos(rx),sinX=Math.sin(rx),fov=Math.min(W,H)*0.65;" +
            "const pr=nv.map(v=>{const x1=v[0]*cosY-v[2]*sinY,z1=v[0]*sinY+v[2]*cosY,y2=v[1]*cosX-z1*sinX,z2=v[1]*sinX+z1*cosX+4.2;const k=fov/z2;return [W/2+x1*k,H/2-y2*k,z2];});" +
            "if(faces.length){const sorted=faces.map(f=>({f,z:f.reduce((s,i)=>s+(pr[i]?pr[i][2]:0),0)/f.length})).sort((a,b)=>b.z-a.z);" +
            "sorted.forEach(({f})=>{const p0=pr[f[0]],p1=pr[f[1]],p2=pr[f[2]];if(!p0||!p1||!p2)return;" +
            "const cross=(p1[0]-p0[0])*(p2[1]-p0[1])-(p1[1]-p0[1])*(p2[0]-p0[0]);const shade=Math.min(1,Math.max(0.25,Math.abs(cross)/18000+0.35));" +
            "ctx.beginPath();ctx.moveTo(p0[0],p0[1]);for(let i=1;i<f.length;i++)if(pr[f[i]])ctx.lineTo(pr[f[i]][0],pr[f[i]][1]);ctx.closePath();" +
            "ctx.fillStyle='rgba(9,'+Math.round(187*shade)+','+Math.round(200*shade)+',0.88)';ctx.fill();ctx.strokeStyle='rgba(217,252,237,0.22)';ctx.lineWidth=1;ctx.stroke();});" +
            "}else{ctx.fillStyle='#D9FCED';pr.forEach(p=>ctx.fillRect(p[0],p[1],4,4));}}draw();" +
            "</script></body></html>"
    }
}


 


package com.twix.assistant

import android.app.Dialog
import android.content.*
import android.graphics.*
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.view.*
import android.webkit.*
import android.widget.*
import androidx.core.content.FileProvider
import java.io.File
import java.net.URLEncoder

object ArtifactPreview {

    data class CodeBlock(
        val lang: String,
        val fileName: String,
        val code: String,
        val isInteractive: Boolean,
        val is3D: Boolean,
        val isMeshFile: Boolean = false,
        val kindBadge: String = "FILE"
    )

    fun extractCodeBlocks(text: String): List<CodeBlock> {
        val list = mutableListOf<CodeBlock>()
        val closedRegex = Regex("```([a-zA-Z0-9_.-]*)\\s*\\n(.*?)```", RegexOption.DOT_MATCHES_ALL)
        val matches = closedRegex.findAll(text).toList()

        if (matches.isNotEmpty()) {
            matches.forEachIndexed { idx, m ->
                val rawTag = m.groupValues.get(1).trim()
                val code = m.groupValues.get(2).trim()
                if (code.isNotEmpty()) list.add(buildBlock(rawTag, code, idx))
            }
        } else {
            val openMatch = Regex("```([a-zA-Z0-9_.-]*)\\s*\\n(.*)\$", RegexOption.DOT_MATCHES_ALL).find(text)
            if (openMatch != null) {
                val rawTag = openMatch.groupValues.get(1).trim()
                val code = openMatch.groupValues.get(2).trim()
                if (code.length > 15) list.add(buildBlock(rawTag, code, 0))
            }
        }
        return list
    }

    fun extractImagePrompts(text: String): List<String> {
        return Regex("\\[IMG:\\s*([^\\]]+)\\]").findAll(text)
            .map { it.groupValues.get(1).trim() }
            .filter { it.isNotEmpty() }
            .toList()
    }

    fun buildGenImageUrl(prompt: String, seed: Int): String {
        val enc = URLEncoder.encode(prompt, "UTF-8")
        val uniqueSeed = (System.currentTimeMillis() % 100000).toInt() + seed * 997
        return "https://image.pollinations" + ".ai/prompt/" + enc + "?width=768&height=768&model=flux&nologo=true&enhance=true&seed=" + uniqueSeed
    }

    private fun buildBlock(rawTag: String, code: String, idx: Int): CodeBlock {
        val hasDot = rawTag.contains(".")
        val lang = if (hasDot) rawTag.substringAfterLast(".").lowercase() else rawTag.lowercase().ifEmpty { "txt" }
        val low = code.lowercase()

        val isMesh = lang == "obj" || lang == "stl" || (code.lines().take(15).any { it.startsWith("v ") || it.startsWith("solid ") })
        val is3D = isMesh || low.contains("three.") || low.contains("three.min.js")
        val isSvg = lang == "svg" || (low.trimStart().startsWith("<svg") && !low.contains("<html"))
        val isInteractive = is3D || isSvg || lang == "html" || lang == "htm" ||
            low.contains("<!doctype html") || low.contains("<html")

        val kind = when {
            isMesh -> "3D // NOMAD OBJ"
            is3D -> "3D // SCENE"
            low.contains("opentype") || low.contains("@font-face") -> "FONT // STUDIO"
            low.contains("slide") && (low.contains("next") || low.contains("prev") || low.contains("swiper")) -> "DECK // СЛАЙДЫ"
            low.contains("chart") || (low.contains("bar") && low.contains("canvas")) -> "DATA // ГРАФИК"
            low.contains("quiz") || (low.contains("вопрос") && low.contains("балл")) -> "QUIZ // ТЕСТ"
            low.contains("requestanimationframe") || low.contains("score") || low.contains("game") -> "GAME // ИГРА"
            isSvg || low.contains("poster") || low.contains("постер") -> "ART // ПОСТЕР"
            isInteractive -> "WEB // САЙТ"
            else -> "CODE // ФАЙЛ"
        }

        val ext = when {
            isMesh && !hasDot -> "obj"
            isSvg && !hasDot -> "svg"
            isInteractive && !hasDot -> "html"
            lang.isNotEmpty() -> lang
            else -> "txt"
        }

        val prefix = when {
            isMesh -> "nomad_model"
            is3D -> "scene_3d"
            isSvg -> "artwork"
            isInteractive -> "twix_app"
            else -> "twix_file"
        }
        val num = idx + 1
        val fileName = if (hasDot) rawTag else prefix + "_" + num + "." + ext
        return CodeBlock(ext, fileName, code, isInteractive, is3D, isMesh, kind)
    }

    fun stripTagsAndCode(text: String): String {
        return text
            .replace(Regex("```[a-zA-Z0-9_.-]*\\s*\\n.*?```", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("```[a-zA-Z0-9_.-]*\\s*\\n.*$", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("\\[IMG:[^\\]]+\\]"), "")
            .trim()
    }
    private fun wrapObjInNomadViewerHtml(objData: String): String {
        val escaped = objData.replace("\\", "\\\\").replace("`", "\\`").replace("\$", "\\\$")
        val cdn = "cdnjs.cloudflare" + ".com"
        return """
            <!DOCTYPE html><html><head>
            <meta name='viewport' content='width=device-width,initial-scale=1,user-scalable=no'>
            <style>html,body{margin:0;padding:0;width:100%;height:100%;overflow:hidden;background:#1C1F26;}canvas{display:block;width:100%;height:100%;}</style>
            <script src="https://$cdn/ajax/libs/three.js/r128/three.min.js"></script>
            <script src="https://$cdn/ajax/libs/three.js/r128/examples/js/controls/OrbitControls.js"></script>
            <script src="https://$cdn/ajax/libs/three.js/r128/examples/js/loaders/OBJLoader.js"></script>
            </head><body><script>
            const scene = new THREE.Scene();
            scene.background = new THREE.Color(0x1C1F26);
            const camera = new THREE.PerspectiveCamera(45, window.innerWidth/window.innerHeight, 0.01, 1000);
            camera.position.set(0, 1.5, 4);
            const renderer = new THREE.WebGLRenderer({antialias:true});
            renderer.setSize(window.innerWidth, window.innerHeight);
            renderer.setPixelRatio(window.devicePixelRatio);
            document.body.appendChild(renderer.domElement);
            const controls = new THREE.OrbitControls(camera, renderer.domElement);
            controls.enableDamping = true;
            scene.add(new THREE.AmbientLight(0xffffff, 0.45));
            const keyLight = new THREE.DirectionalLight(0xfff5eb, 1.1);
            keyLight.position.set(4, 6, 5);
            scene.add(keyLight);
            const rimLight = new THREE.DirectionalLight(0x60a5fa, 0.5);
            rimLight.position.set(-4, -2, -4);
            scene.add(rimLight);
            const grid = new THREE.GridHelper(6, 12, 0x3b4252, 0x2a2f3a);
            scene.add(grid);
            const clayMat = new THREE.MeshStandardMaterial({color: 0xd98a7c, roughness: 0.42, metalness: 0.05, flatShading: false});
            const loader = new THREE.OBJLoader();
            const obj = loader.parse(`$escaped`);
            obj.traverse(c => { if(c.isMesh) { c.material = clayMat; c.geometry.computeVertexNormals(); } });
            const box = new THREE.Box3().setFromObject(obj);
            const center = box.getCenter(new THREE.Vector3());
            const size = box.getSize(new THREE.Vector3()).length() || 1;
            obj.position.sub(center);
            obj.scale.setScalar(2.2 / size);
            scene.add(obj);
            window.addEventListener('resize', () => { camera.aspect = window.innerWidth/window.innerHeight; camera.updateProjectionMatrix(); renderer.setSize(window.innerWidth, window.innerHeight); });
            function anim(){ requestAnimationFrame(anim); controls.update(); renderer.render(scene, camera); }
            anim();
            </script></body></html>
        """.trimIndent()
    }

    private fun wrapHtmlForPreview(code: String): String {
        if (code.contains("<html", ignoreCase = true)) return code
        return """
            <!DOCTYPE html><html><head>
            <meta name='viewport' content='width=device-width,initial-scale=1,maximum-scale=5'>
            <style>
            html,body{margin:0;padding:0;min-height:100%;background:#05080D;color:#D9FCED;display:flex;align-items:center;justify-content:center;font-family:sans-serif;}
            svg{max-width:100%;max-height:92vh;width:auto;height:auto;display:block;}
            </style>
            </head><body>$code</body></html>
        """.trimIndent()
    }
    fun openWindow(ctx: Context, block: CodeBlock, onSaveToDevice: ((CodeBlock) -> Unit)? = null) {
        val dm = ctx.resources.displayMetrics
        val halfHeight = (dm.heightPixels * 0.54).toInt()
        var isFullScreen = false

        val dialog = Dialog(ctx)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#080D18"))
            setPadding(18, 14, 18, 14)
        }

        val headerRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(4, 0, 4, 8)
        }
        val titleTv = TextView(ctx).apply {
            text = "[" + block.kindBadge + "]  " + block.fileName
            setTextColor(Color.parseColor("#D9FCED"))
            typeface = Typeface.MONOSPACE
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val expandBtn = TextView(ctx).apply {
            text = "⤢ ВЕСЬ ЭКРАН"
            setTextColor(Color.parseColor("#FF5E1A"))
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setPadding(14, 8, 14, 8)
        }
        val closeBtn = TextView(ctx).apply {
            text = "✕"
            setTextColor(Color.parseColor("#7D94B0"))
            textSize = 18f
            setPadding(14, 4, 6, 4)
            setOnClickListener { dialog.dismiss() }
        }
        headerRow.addView(titleTv)
        headerRow.addView(expandBtn)
        headerRow.addView(closeBtn)
        root.addView(headerRow)

        val topBar = HorizontalScrollView(ctx).apply { setPadding(0, 0, 0, 10) }
        val btnRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

        val webView = if (block.isInteractive) {
            WebView(ctx).apply {
                setLayerType(View.LAYER_TYPE_HARDWARE, null)
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    allowFileAccess = true
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    builtInZoomControls = true
                    displayZoomControls = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                }
                webViewClient = WebViewClient()
                webChromeClient = WebChromeClient()
                layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
                val html = if (block.isMeshFile) wrapObjInNomadViewerHtml(block.code) else wrapHtmlForPreview(block.code)
                loadDataWithBaseURL("https://localhost/", html, "text/html", "UTF-8", null)
            }
        } else null

        val codeScroll = ScrollView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            visibility = if (block.isInteractive) View.GONE else View.VISIBLE
            setBackgroundColor(Color.parseColor("#0D1224"))
            setPadding(20, 16, 20, 16)
        }
        codeScroll.addView(TextView(ctx).apply {
            text = block.code
            setTextColor(Color.parseColor("#D9FCED"))
            typeface = Typeface.MONOSPACE
            textSize = 12f
        })

        fun makeChip(label: String, bgHex: String = "#1B2440", onClick: () -> Unit) = TextView(ctx).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setBackgroundColor(Color.parseColor(bgHex))
            setPadding(20, 12, 20, 12)
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, 0, 10, 0) }
            setOnClickListener { onClick() }
        }

        if (block.is3D) {
            btnRow.addView(makeChip("🎨 В NOMAD SCULPT", "#405FFA") {
                openInNomadSculpt(ctx, block)
            })
        }

        if (webView != null) {
            btnRow.addView(makeChip("↻ ПЕРЕЗАПУСК", "#2E2A54") {
                webView.reload()
            })
            btnRow.addView(makeChip("👁 ВИД / КОД") {
                if (webView.visibility == View.VISIBLE) {
                    webView.visibility = View.GONE
                    codeScroll.visibility = View.VISIBLE
                } else {
                    codeScroll.visibility = View.GONE
                    webView.visibility = View.VISIBLE
                }
            })
        }

        btnRow.addView(makeChip("📋 КОПИЯ") {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(block.fileName, block.code))
            Toast.makeText(ctx, "Скопировано", Toast.LENGTH_SHORT).show()
        })

        if (onSaveToDevice != null) {
            btnRow.addView(makeChip("💾 СОХРАНИТЬ") { onSaveToDevice(block) })
        }

        topBar.addView(btnRow)
        root.addView(topBar)
        if (webView != null) root.addView(webView)
        root.addView(codeScroll)

        dialog.setContentView(root)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.parseColor("#080D18")))
            setGravity(Gravity.BOTTOM)
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, halfHeight)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }

        expandBtn.setOnClickListener {
            isFullScreen = !isFullScreen
            expandBtn.text = if (isFullScreen) "⤡ ПОЛ-ЭКРАНА" else "⤢ ВЕСЬ ЭКРАН"
            dialog.window?.setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                if (isFullScreen) WindowManager.LayoutParams.MATCH_PARENT else halfHeight
            )
        }

        dialog.show()
    }

    private fun openInNomadSculpt(ctx: Context, block: CodeBlock) {
        try {
            val exportDir = File(ctx.cacheDir, "nomad_export").apply { if (!exists()) mkdirs() }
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
            Toast.makeText(ctx, "Для импорта в Nomad Sculpt попроси Твикса сгенерировать модель в формате .OBJ или выбери файл через 💾 СОХРАНИТЬ", Toast.LENGTH_LONG).show()
        }
    }
}


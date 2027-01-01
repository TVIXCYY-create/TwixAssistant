package com.twix.assistant

import android.app.AlertDialog
import android.content.*
import android.graphics.*
import android.view.Gravity
import android.view.View
import android.webkit.*
import android.widget.*
import java.net.URLEncoder

object ArtifactPreview {

    data class CodeBlock(
        val lang: String,
        val fileName: String,
        val code: String,
        val isInteractive: Boolean,
        val is3D: Boolean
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

    fun extractImagePrompts(text: String): List<String> {
        return Regex("\\[IMG:\\s*([^\\]]+)\\]").findAll(text)
            .map { it.groupValues[1].trim() }
            .filter { it.isNotEmpty() }
            .toList()
    }

    fun buildGenImageUrl(prompt: String, seed: Int): String {
        val enc = URLEncoder.encode(prompt, "UTF-8")
        return "https://pollinations.ai" + "/prompt/" + enc + "?width=768&height=768&nologo=true&seed=" + seed
    }

    private fun buildBlock(rawTag: String, code: String, idx: Int): CodeBlock {
        val hasDot = rawTag.contains(".")
        val lang = if (hasDot) rawTag.substringAfterLast(".").lowercase() else rawTag.lowercase().ifEmpty { "txt" }
        val is3D = code.contains("THREE.", ignoreCase = true) || code.contains("three.min.js", ignoreCase = true)
        val isInteractive = is3D || lang == "html" || lang == "htm" || lang == "svg" ||
            code.contains("<!doctype html", ignoreCase = true) || code.contains("<html", ignoreCase = true)
        val ext = when {
            isInteractive && !hasDot -> "html"
            lang.isNotEmpty() -> lang
            else -> "txt"
        }
        val fileName = if (hasDot) rawTag else if (is3D) "scene_3d_\${idx + 1}.html" else "twix_file_idx + 1.ext"
        return CodeBlock(ext, fileName, code, isInteractive, is3D)
    }

    fun stripTagsAndCode(text: String): String {
        return text
            .replace(Regex("```[a-zA-Z0-9_.-]*\\s*\\n.*?```", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("```[a-zA-Z0-9_.-]*\\s*\\n.*$", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("\\[IMG:[^\\]]+\\]"), "")
            .trim()
    }

    fun openWindow(ctx: Context, block: CodeBlock, onSaveToDevice: ((CodeBlock) -> Unit)? = null) {
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#05070E"))
            setPadding(20, 20, 20, 20)
        }

        val topBar = HorizontalScrollView(ctx).apply { setPadding(0, 0, 0, 14) }
        val btnRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

        val webView = if (block.isInteractive) {
            WebView(ctx).apply {
                setLayerType(View.LAYER_TYPE_HARDWARE, null)
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                }
                webViewClient = WebViewClient()
                webChromeClient = WebChromeClient()
                layoutParams = LinearLayout.LayoutParams(-1, 1050)
                val html = if (block.code.contains("<html", ignoreCase = true)) block.code
                else "<!DOCTYPE html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'></head><body style='margin:0;background:#05070E;color:#D9FCED'>${block.code}</body></html>"
                loadDataWithBaseURL("https://localhost/", html, "text/html", "UTF-8", null)
            }
        } else null

        val codeScroll = ScrollView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 1050)
            visibility = if (block.isInteractive) View.GONE else View.VISIBLE
            setBackgroundColor(Color.parseColor("#0D1224"))
            setPadding(24, 20, 24, 20)
        }
        codeScroll.addView(TextView(ctx).apply {
            text = block.code
            setTextColor(Color.parseColor("#D9FCED"))
            typeface = Typeface.MONOSPACE
            textSize = 12f
        })

        if (webView != null) {
            btnRow.addView(Button(ctx).apply {
                text = "👁 Вид / Код"
                setOnClickListener {
                    if (webView.visibility == View.VISIBLE) {
                        webView.visibility = View.GONE
                        codeScroll.visibility = View.VISIBLE
                    } else {
                        codeScroll.visibility = View.GONE
                        webView.visibility = View.VISIBLE
                    }
                }
            })
        }

        btnRow.addView(Button(ctx).apply {
            text = "📋 Копировать"
            setOnClickListener {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText(block.fileName, block.code))
                Toast.makeText(ctx, "Скопировано", Toast.LENGTH_SHORT).show()
            }
        })

        if (onSaveToDevice != null) {
            btnRow.addView(Button(ctx).apply {
                text = "💾 Сохранить файл"
                setOnClickListener { onSaveToDevice(block) }
            })
        }

        btnRow.addView(Button(ctx).apply {
            text = "📤 Поделиться"
            setOnClickListener {
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, block.fileName)
                    putExtra(Intent.EXTRA_TEXT, block.code)
                }
                ctx.startActivity(Intent.createChooser(sendIntent, "Отправить ${block.fileName}"))
            }
        })

        topBar.addView(btnRow)
        root.addView(topBar)
        if (webView != null) root.addView(webView)
        root.addView(codeScroll)

        val title = when {
            block.is3D -> "🧊 3D: ${block.fileName}"
            block.isInteractive -> "🌐 Интерактив: ${block.fileName}"
            else -> "📄 Файл: ${block.fileName}"
        }

        AlertDialog.Builder(ctx)
            .setTitle(title)
            .setView(root)
            .setPositiveButton("Закрыть", null)
            .show()
    }
}

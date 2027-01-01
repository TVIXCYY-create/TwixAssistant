package com.twix.assistant

import android.app.AlertDialog
import android.content.*
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import androidx.core.content.FileProvider
import java.io.File

object ArtifactPreview {

    data class CodeBlock(val lang: String, val code: String, val isInteractive: Boolean, val is3D: Boolean)

    fun extractCodeBlock(text: String): CodeBlock? {
        val match = Regex("```([a-zA-Z0-9_-]*)\\s*\\n(.*?)```", RegexOption.DOT_MATCHES_ALL).find(text) ?: return null
        val lang = match.groupValues[1].trim().lowercase().ifEmpty { "txt" }
        val code = match.groupValues[2].trim()
        if (code.isEmpty()) return null
        val is3D = code.contains("three", ignoreCase = true) || code.contains("THREE.") || code.contains("webgl", ignoreCase = true)
        val isInteractive = is3D || lang == "html" || lang == "htm" || lang == "svg" ||
            code.contains("<!doctype html", ignoreCase = true) || code.contains("<html", ignoreCase = true) || code.contains("<canvas", ignoreCase = true)
        return CodeBlock(lang, code, isInteractive, is3D)
    }

    fun createConfiguredWebView(ctx: Context, htmlCode: String, heightPx: Int): WebView {
        return WebView(ctx).apply {
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = true
                useWideViewPort = true
                loadWithOverviewMode = true
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            }
            webViewClient = WebViewClient()
            webChromeClient = WebChromeClient()
            layoutParams = LinearLayout.LayoutParams(-1, heightPx).apply { setMargins(0, 12, 0, 8) }
            val wrappedHtml = if (htmlCode.contains("<html", ignoreCase = true) || htmlCode.contains("<!doctype", ignoreCase = true)) {
                htmlCode
            } else {
                "<!DOCTYPE html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'><style>body{margin:0;background:#121316;color:#fff;font-family:sans-serif;}</style></head><body>$htmlCode</body></html>"
            }
            loadDataWithBaseURL("https://localhost/", wrappedHtml, "text/html", "UTF-8", null)
        }
    }

    fun openFullscreenDialog(ctx: Context, block: CodeBlock) {
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#121316"))
            setPadding(20, 20, 20, 20)
        }

        val topBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 12)
        }

        val webView = if (block.isInteractive) createConfiguredWebView(ctx, block.code, 1150) else null

        val codeScroll = ScrollView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 1150)
            visibility = if (block.isInteractive) View.GONE else View.VISIBLE
            setBackgroundColor(Color.parseColor("#1E2025"))
            setPadding(24, 20, 24, 20)
        }
        codeScroll.addView(TextView(ctx).apply {
            text = block.code
            setTextColor(Color.parseColor("#E2E4E9"))
            typeface = Typeface.MONOSPACE
            textSize = 12f
        })

        if (webView != null) {
            topBar.addView(Button(ctx).apply {
                text = "Код / Вид"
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

        topBar.addView(Button(ctx).apply {
            text = "📋 Копировать"
            setOnClickListener {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("TwixArtifact", block.code))
                Toast.makeText(ctx, "Скопировано", Toast.LENGTH_SHORT).show()
            }
        })

        root.addView(topBar)
        if (webView != null) root.addView(webView)
        root.addView(codeScroll)

        AlertDialog.Builder(ctx)
            .setTitle(when {
                block.is3D -> "🧊 3D-сцена / Модель"
                block.isInteractive -> "✨ Интерактив"
                else -> "📄 Файл (.${block.lang})"
            })
            .setView(root)
            .setPositiveButton("Закрыть", null)
            .show()
    }
}

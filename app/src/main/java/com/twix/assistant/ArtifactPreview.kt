package com.twix.assistant

import android.app.AlertDialog
import android.content.*
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.webkit.WebView
import android.widget.*

object ArtifactPreview {

    data class CodeBlock(val lang: String, val code: String, val isWeb: Boolean)

    fun extractCodeBlock(text: String): CodeBlock? {
        val match = Regex("```([a-zA-Z0-9_-]*)\\s*\\n([\\s\(\S\)]*?)```").find(text) ?: return null
        val lang = match.groupValues[1].trim().lowercase().ifEmpty { "txt" }
        val code = match.groupValues[2].trim()
        if (code.isEmpty()) return null
        val isWeb = lang == "html" || lang == "htm" || code.contains("<!doctype html", ignoreCase = true) || code.contains("<html", ignoreCase = true)
        return CodeBlock(lang, code, isWeb)
    }

    fun openPreviewDialog(ctx: Context, block: CodeBlock) {
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#121316"))
            setPadding(24, 24, 24, 24)
        }

        val topBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 16)
        }

        val webView = WebView(ctx).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            layoutParams = LinearLayout.LayoutParams(-1, 1100)
            if (block.isWeb) {
                loadDataWithBaseURL("https://localhost/", block.code, "text/html", "UTF-8", null)
            } else {
                visibility = View.GONE
            }
        }

        val codeScroll = ScrollView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 1100)
            visibility = if (block.isWeb) View.GONE else View.VISIBLE
            setBackgroundColor(Color.parseColor("#1E2025"))
            setPadding(24, 20, 24, 20)
        }
        val codeTv = TextView(ctx).apply {
            text = block.code
            setTextColor(Color.parseColor("#E2E4E9"))
            typeface = Typeface.MONOSPACE
            textSize = 12f
        }
        codeScroll.addView(codeTv)

        if (block.isWeb) {
            val toggleBtn = Button(ctx).apply {
                text = "Показать код"
                setOnClickListener {
                    if (webView.visibility == View.VISIBLE) {
                        webView.visibility = View.GONE
                        codeScroll.visibility = View.VISIBLE
                        text = "Показать сайт"
                    } else {
                        codeScroll.visibility = View.GONE
                        webView.visibility = View.VISIBLE
                        text = "Показать код"
                    }
                }
            }
            topBar.addView(toggleBtn)
        }

        val copyBtn = Button(ctx).apply {
            text = "📋 Скопировать код"
            setOnClickListener {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("TwixCode", block.code))
                Toast.makeText(ctx, "Код скопирован", Toast.LENGTH_SHORT).show()
            }
        }
        topBar.addView(copyBtn)

        root.addView(topBar)
        root.addView(webView)
        root.addView(codeScroll)

        AlertDialog.Builder(ctx)
            .setTitle(if (block.isWeb) "Предпросмотр сайта" else "Файл (.${block.lang})")
            .setView(root)
            .setPositiveButton("Закрыть", null)
            .show()
    }
}

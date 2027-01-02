package com.twix.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class TwixAccessibilityService : AccessibilityService() {

    companion object {
        var instance: TwixAccessibilityService? = null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    // Собирает карту всех видимых элементов на экране с их координатами [x, y]
    fun dumpScreenElements(): String {
        val root = rootInActiveWindow ?: return "Экран недоступен"
        val sb = StringBuilder()
        traverseNode(root, sb, 0)
        return sb.toString().take(4500)
    }

    private fun traverseNode(node: AccessibilityNodeInfo?, sb: StringBuilder, depth: Int) {
        if (node == null || depth > 14) return
        val text = node.text?.toString()?.trim() ?: ""
        val desc = node.contentDescription?.toString()?.trim() ?: ""
        val label = listOf(text, desc).filter { it.isNotEmpty() }.joinToString(" / ")

        if (label.isNotEmpty() || node.isClickable) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.width() > 5 && rect.height() > 5) {
                val cx = rect.centerX()
                val cy = rect.centerY()
                val tag = if (node.isClickable) "[КНОПКА]" else "[ТЕКСТ]"
                val showName = label.ifEmpty { "без подписи" }
                sb.append("$tag \"$showName\" -> координаты ($cx, $cy)\n")
            }
        }
        for (i in 0 until node.childCount) {
            traverseNode(node.getChild(i), sb, depth + 1)
        }
    }

    // Нажатие в точку (x, y)
    fun clickAt(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 60)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    // Свайп (вниз, вверх, влево, вправо)
    fun swipeDirection(dir: String) {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val path = Path()
        when (dir.lowercase()) {
            "вниз", "down" -> { path.moveTo(w / 2f, h * 0.75f); path.lineTo(w / 2f, h * 0.25f) }
            "вверх", "up" -> { path.moveTo(w / 2f, h * 0.25f); path.lineTo(w / 2f, h * 0.75f) }
            "влево", "left" -> { path.moveTo(w * 0.8f, h / 2f); path.lineTo(w * 0.2f, h / 2f) }
            "вправо", "right" -> { path.moveTo(w * 0.2f, h / 2f); path.lineTo(w * 0.8f, h / 2f) }
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, 280)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun goBack() = performGlobalAction(GLOBAL_ACTION_BACK)
    fun goHome() = performGlobalAction(GLOBAL_ACTION_HOME)
}

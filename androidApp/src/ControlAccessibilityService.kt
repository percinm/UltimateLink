package org.percin.ultimatelink

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Onaylı KONTROL oturumlarında gelen dokunma/kaydırma/yazma isteklerini uygular. Girdi yalnızca
 * `AppController` host tarafında yetki kontrolünden geçtikten sonra [AndroidInput.service] üzerinden gelir.
 */
class ControlAccessibilityService : AccessibilityService(), AndroidInputService {
    override fun onServiceConnected() {
        super.onServiceConnected()
        AndroidInput.service = this
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (AndroidInput.service === this) AndroidInput.service = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (AndroidInput.service === this) AndroidInput.service = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun stroke(points: List<Pair<Float, Float>>, durationMs: Long) {
        if (Build.VERSION.SDK_INT < 24 || points.isEmpty()) return
        val path = Path()
        points.forEachIndexed { index, point ->
            if (index == 0) path.moveTo(point.first, point.second) else path.lineTo(point.first, point.second)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs.coerceAtLeast(1)))
            .build()
        dispatchGesture(gesture, null, null)
    }

    override fun typeText(text: String) {
        val node = focusedInput() ?: return
        val (current, start, end) = textState(node)
        val updated = current.substring(0, start) + text + current.substring(end)
        setText(node, updated, start + text.length)
    }

    override fun backspace() {
        val node = focusedInput() ?: return
        val (current, start, end) = textState(node)
        if (start != end) {
            setText(node, current.substring(0, start) + current.substring(end), start)
        } else if (start > 0) {
            setText(node, current.substring(0, start - 1) + current.substring(end), start - 1)
        }
    }

    override fun enter() {
        val node = focusedInput() ?: return
        val handled = Build.VERSION.SDK_INT >= 30 &&
            node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        if (!handled) typeText("\n")
    }

    override fun global(key: GlobalKey) {
        performGlobalAction(
            when (key) {
                GlobalKey.BACK -> GLOBAL_ACTION_BACK
                GlobalKey.HOME -> GLOBAL_ACTION_HOME
                GlobalKey.RECENTS -> GLOBAL_ACTION_RECENTS
            },
        )
    }

    private fun focusedInput(): AccessibilityNodeInfo? = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)

    /** Metin, seçim başlangıcı ve sonu (imleç yoksa metnin sonu). İpucu (hint) metni gerçek metin sayılmaz. */
    private fun textState(node: AccessibilityNodeInfo): Triple<String, Int, Int> {
        val showingHint = Build.VERSION.SDK_INT >= 26 && node.isShowingHintText
        val text = if (showingHint) "" else node.text?.toString().orEmpty()
        val start = node.textSelectionStart.takeIf { it in 0..text.length } ?: text.length
        val end = node.textSelectionEnd.takeIf { it in start..text.length } ?: start
        return Triple(text, start, end)
    }

    private fun setText(node: AccessibilityNodeInfo, text: String, cursor: Int) {
        val arguments = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
        val selection = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursor)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursor)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selection)
    }
}

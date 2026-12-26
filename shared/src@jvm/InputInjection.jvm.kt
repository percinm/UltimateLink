package org.percin.ultimatelink

import org.percin.ultimatelink.protocol.*
import java.awt.*
import java.awt.datatransfer.StringSelection
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * java.awt.Robot ile fare ve klavye enjeksiyonu.
 * Notlar: macOS'ta Accessibility izni gerekir; Windows'ta yönetici (UAC) pencerelerine ve kilit
 * ekranına girdi gönderilemez; Wayland'de çalışmaz.
 */
/**
 * Yakalanan ve fareyle kontrol edilen ekran aynı olmalı. İndeks ULTIMATELINK_SCREEN ortam
 * değişkeniyle (0, 1, ...) değiştirilebilir; varsayılan 0.
 */
internal object HostScreen {
    val index: Int = System.getenv("ULTIMATELINK_SCREEN")?.toIntOrNull() ?: 0

    fun bounds(): java.awt.Rectangle {
        val devices = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices
        val device = devices.getOrNull(index.coerceIn(0, (devices.size - 1).coerceAtLeast(0)))
            ?: GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice
        return device.defaultConfiguration.bounds
    }
}

private class JvmInputInjector : InputInjector {
    private val robot = Robot()
    private val isMac = System.getProperty("os.name").orEmpty().lowercase().contains("mac")

    override val supportsTouchpad: Boolean get() = true

    // Göreli hareket: kesirli konum tutulur (yavaş hareketlerde piksel kaybolmasın); fiziksel fare
    // oynatılırsa gerçek konumdan devam edilir.
    private var fx = 0.0
    private var fy = 0.0
    private var lastSet: Point? = null
    private var scrollRemainder = 0f

    @Synchronized
    override fun moveBy(dx: Float, dy: Float) {
        val current = MouseInfo.getPointerInfo()?.location ?: return
        val last = lastSet
        if (last == null || abs(current.x - last.x) > 2 || abs(current.y - last.y) > 2) {
            fx = current.x.toDouble()
            fy = current.y.toDouble()
        }
        val screens = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices
            .map { it.defaultConfiguration.bounds }
        val minX = screens.minOfOrNull { it.x } ?: 0
        val minY = screens.minOfOrNull { it.y } ?: 0
        val maxX = screens.maxOfOrNull { it.x + it.width } ?: Int.MAX_VALUE
        val maxY = screens.maxOfOrNull { it.y + it.height } ?: Int.MAX_VALUE
        fx = (fx + dx).coerceIn(minX.toDouble(), (maxX - 1).toDouble())
        fy = (fy + dy).coerceIn(minY.toDouble(), (maxY - 1).toDouble())
        val x = fx.roundToInt()
        val y = fy.roundToInt()
        robot.mouseMove(x, y)
        lastSet = Point(x, y)
    }

    override fun button(action: PointerAction, button: PointerButton) {
        when (action) {
            PointerAction.DOWN -> robot.mousePress(buttonMask(button))
            PointerAction.UP -> robot.mouseRelease(buttonMask(button))
            else -> Unit
        }
    }

    @Synchronized
    override fun scrollBy(amount: Float) {
        scrollRemainder += amount
        val notches = scrollRemainder.toInt()
        if (notches != 0) {
            scrollRemainder -= notches
            robot.mouseWheel(notches.coerceIn(-MAX_NOTCHES, MAX_NOTCHES))
        }
    }

    @Volatile
    private var problemListener: ((String) -> Unit)? = null

    override fun setProblemListener(listener: ((String) -> Unit)?) {
        problemListener = listener
    }

    override fun pressMedia(key: MediaKey) = MediaKeys.press(key) { problemListener?.invoke(it) }

    override fun openService(service: RemoteService): String? = ServiceLauncher.open(service)

    override fun fullscreen(kind: FullscreenKind) {
        val mac = System.getProperty("os.name").orEmpty().lowercase().let { "mac" in it || "darwin" in it }
        val keys = when {
            kind == FullscreenKind.VIDEO -> intArrayOf(KeyEvent.VK_F)
            mac -> intArrayOf(KeyEvent.VK_CONTROL, KeyEvent.VK_META, KeyEvent.VK_F)
            else -> intArrayOf(KeyEvent.VK_F11)
        }
        keys.forEach { robot.keyPress(it) }
        keys.reversed().forEach { robot.keyRelease(it) }
    }

    override fun inject(event: RemotePointerEvent) {
        val bounds = HostScreen.bounds()
        val x = bounds.x + (event.x.coerceIn(0f, 1f) * (bounds.width - 1)).roundToInt()
        val y = bounds.y + (event.y.coerceIn(0f, 1f) * (bounds.height - 1)).roundToInt()
        robot.mouseMove(x, y)
        when (event.action) {
            PointerAction.MOVE -> Unit
            PointerAction.DOWN -> {
                // Önce imleç gerçekten oraya varsın: macOS ve bazı Windows uygulamaları, taşıma olayını görmeden gelen
                // basışı eski konuma ya da hiç saymaz (özellikle çift tıkta).
                robot.delay(CLICK_SETTLE_MS)
                robot.mousePress(buttonMask(event.button))
            }
            PointerAction.UP -> {
                robot.delay(CLICK_SETTLE_MS)
                robot.mouseRelease(buttonMask(event.button))
            }
            PointerAction.SCROLL -> {
                val notches = event.scrollY.roundToInt()
                    .let { if (it == 0 && event.scrollY != 0f) (if (event.scrollY > 0f) 1 else -1) else it }
                if (notches != 0) robot.mouseWheel(notches.coerceIn(-MAX_NOTCHES, MAX_NOTCHES))
            }
        }
    }

    /**
     * Metni panoya koyup yapıştırır (Ctrl/Cmd+V). Tek tek tuş basmak klavye düzenine ve Unicode'a
     * bağlı olduğundan bu yol Türkçe karakterlerde ve emojide de çalışır. Önceki pano içeriği
     * en iyi çabayla geri yüklenir.
     */
    override fun typeText(text: String) {
        if (text.isEmpty()) return
        if (text == "\n") {
            pressKey(SpecialKey.ENTER)
            return
        }
        // Bu geçici pano değişikliği otomatik pano eşitlemesine karşı tarafa gitmesin.
        ClipboardSync.paused = true
        try {
            val clipboard = Toolkit.getDefaultToolkit().systemClipboard
            val previous = runCatching { clipboard.getContents(null) }.getOrNull()
            clipboard.setContents(StringSelection(text.take(MAX_TEXT_LENGTH)), null)
            val modifier = if (isMac) KeyEvent.VK_META else KeyEvent.VK_CONTROL
            robot.keyPress(modifier)
            robot.keyPress(KeyEvent.VK_V)
            robot.keyRelease(KeyEvent.VK_V)
            robot.keyRelease(modifier)
            robot.delay(PASTE_SETTLE_MS) // Uygulama yapıştırmayı okumadan panoyu geri yükleme.
            previous?.let { runCatching { clipboard.setContents(it, null) } }
        } finally {
            ClipboardSync.paused = false
        }
    }

    override fun pressKey(key: SpecialKey) {
        val code = when (key) {
            SpecialKey.ENTER -> KeyEvent.VK_ENTER
            SpecialKey.BACKSPACE -> KeyEvent.VK_BACK_SPACE
            SpecialKey.DELETE -> KeyEvent.VK_DELETE
            SpecialKey.TAB -> KeyEvent.VK_TAB
            SpecialKey.ESCAPE -> KeyEvent.VK_ESCAPE
            SpecialKey.UP -> KeyEvent.VK_UP
            SpecialKey.DOWN -> KeyEvent.VK_DOWN
            SpecialKey.LEFT -> KeyEvent.VK_LEFT
            SpecialKey.RIGHT -> KeyEvent.VK_RIGHT
            SpecialKey.HOME -> KeyEvent.VK_HOME
            SpecialKey.END -> KeyEvent.VK_END
            SpecialKey.PAGE_UP -> KeyEvent.VK_PAGE_UP
            SpecialKey.PAGE_DOWN -> KeyEvent.VK_PAGE_DOWN
            SpecialKey.SPACE -> KeyEvent.VK_SPACE
        }
        robot.keyPress(code)
        robot.keyRelease(code)
    }

    override fun pressShortcut(shortcut: RemoteShortcutEvent): Boolean {
        val metaCode = if (isMac) KeyEvent.VK_META else KeyEvent.VK_WINDOWS
        val modifiers = buildList {
            if (shortcut.ctrl) add(KeyEvent.VK_CONTROL)
            if (shortcut.alt) add(KeyEvent.VK_ALT)
            if (shortcut.shift) add(KeyEvent.VK_SHIFT)
            if (shortcut.meta && shortcut.key != ShortcutKey.META) add(metaCode)
        }
        val code = if (shortcut.key == ShortcutKey.META) metaCode else shortcutCode(shortcut.key)
        val pressed = ArrayList<Int>()
        try {
            for (m in modifiers) { robot.keyPress(m); pressed += m }
            robot.keyPress(code)
            pressed += code
            robot.delay(SHORTCUT_HOLD_MS)
        } finally {
            // Ters sırayla bırak; hata olsa bile hiçbir tuş basılı kalmasın.
            for (c in pressed.asReversed()) runCatching { robot.keyRelease(c) }
        }
        return true
    }

    private fun shortcutCode(key: ShortcutKey): Int {
        val name = key.name
        return when {
            name.length == 1 -> KeyEvent.VK_A + (name[0] - 'A')
            name.length == 2 && name[0] == 'D' && name[1].isDigit() -> KeyEvent.VK_0 + (name[1] - '0')
            name.startsWith("F") && name.length <= 3 && name.drop(1).all { it.isDigit() } ->
                KeyEvent.VK_F1 + (name.drop(1).toInt() - 1).coerceIn(0, 11)
            else -> when (key) {
                ShortcutKey.ENTER -> KeyEvent.VK_ENTER
                ShortcutKey.BACKSPACE -> KeyEvent.VK_BACK_SPACE
                ShortcutKey.DELETE -> KeyEvent.VK_DELETE
                ShortcutKey.TAB -> KeyEvent.VK_TAB
                ShortcutKey.ESCAPE -> KeyEvent.VK_ESCAPE
                ShortcutKey.UP -> KeyEvent.VK_UP
                ShortcutKey.DOWN -> KeyEvent.VK_DOWN
                ShortcutKey.LEFT -> KeyEvent.VK_LEFT
                ShortcutKey.RIGHT -> KeyEvent.VK_RIGHT
                ShortcutKey.HOME -> KeyEvent.VK_HOME
                ShortcutKey.END -> KeyEvent.VK_END
                ShortcutKey.PAGE_UP -> KeyEvent.VK_PAGE_UP
                ShortcutKey.PAGE_DOWN -> KeyEvent.VK_PAGE_DOWN
                else -> KeyEvent.VK_SPACE
            }
        }
    }

    private fun buttonMask(button: PointerButton): Int = when (button) {
        PointerButton.LEFT -> InputEvent.BUTTON1_DOWN_MASK
        PointerButton.MIDDLE -> InputEvent.BUTTON2_DOWN_MASK
        PointerButton.RIGHT -> InputEvent.BUTTON3_DOWN_MASK
    }

    private companion object {
        const val SHORTCUT_HOLD_MS = 40
        const val MAX_NOTCHES = 10
        const val MAX_TEXT_LENGTH = 1000
        const val PASTE_SETTLE_MS = 120
        const val CLICK_SETTLE_MS = 12
    }
}

actual fun createInputInjector(): InputInjector? =
    if (GraphicsEnvironment.isHeadless()) null else runCatching { JvmInputInjector() }.getOrNull()

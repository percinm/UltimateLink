package org.percin.ultimatelink

import org.percin.ultimatelink.protocol.*
import java.awt.*
import java.awt.datatransfer.StringSelection
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Yakalanan ve fareyle kontrol edilen ekran aynı olmalı. İndeks ULTIMATELINK_SCREEN ortam
 * değişkeniyle (0, 1, ...) değiştirilebilir; varsayılan 0.
 */
internal object HostScreen {
    val index: Int = System.getenv("ULTIMATELINK_SCREEN")?.toIntOrNull() ?: 0

    fun bounds(): Rectangle {
        val devices = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices
        val device = devices.getOrNull(index.coerceIn(0, (devices.size - 1).coerceAtLeast(0)))
            ?: GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice
        return device.defaultConfiguration.bounds
    }
}

/**
 * java.awt.Robot ile fare ve klavye enjeksiyonu.
 * Notlar: macOS'ta Accessibility izni gerekir; Windows'ta yönetici (UAC) pencerelerine ve kilit
 * ekranına girdi gönderilemez; Wayland'de çalışmaz.
 */
private class JvmInputInjector : InputInjector {
    private val robot = Robot()

    /** macOS: sürükleme ve çift tık için tam fare olayları; `null` ise [robot]. */
    private val macMouse = MacMouse.create()

    private fun moveTo(x: Int, y: Int) = macMouse?.move(x, y) ?: robot.mouseMove(x, y)

    @Volatile
    private var lowLatency = false

    override fun setLowLatency(enabled: Boolean) {
        lowLatency = enabled
        macMouse?.settleMs = if (enabled) MacMouse.FAST_SETTLE_MS else MacMouse.SETTLE_MS
    }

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
        val area = desktopArea()
        fx = (fx + dx).coerceIn(area.x.toDouble(), (area.x + area.width - 1).toDouble())
        fy = (fy + dy).coerceIn(area.y.toDouble(), (area.y + area.height - 1).toDouble())
        val x = fx.roundToInt()
        val y = fy.roundToInt()
        moveTo(x, y)
        lastSet = Point(x, y)
    }

    private var area = Rectangle()
    private var areaReadAt = 0L

    /** Tüm ekranların birleşimi. Ekran listesi her fare olayında sorulmasın diye bir saniye saklanır. */
    private fun desktopArea(): Rectangle {
        val now = System.nanoTime()
        if (area.isEmpty || now - areaReadAt > 1_000_000_000L) {
            area = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices
                .map { it.defaultConfiguration.bounds }
                .reduceOrNull { all, next -> all.union(next) } ?: Rectangle(0, 0, 1, 1)
            areaReadAt = now
        }
        return area
    }

    /** Şu an basılı tutulan düğmeler: oturum koparsa [releaseAll] bırakır. */
    private val heldButtons = java.util.Collections.synchronizedSet(mutableSetOf<PointerButton>())

    private fun press(button: PointerButton) {
        heldButtons += button
        macMouse?.press(button) ?: robot.mousePress(buttonMask(button))
    }

    private fun release(button: PointerButton) {
        macMouse?.release(button) ?: robot.mouseRelease(buttonMask(button))
        heldButtons -= button
    }

    private val keys = KeyHolder(robot::keyPress, robot::keyRelease)

    override val supportsHeldKeys: Boolean get() = true

    override fun holdKey(key: ShortcutKey, down: Boolean, shift: Boolean) {
        // Türkçe Q'da VK_I "ı" yazar; "i" tırnak tuşundadır (Mac ve Windows).
        val turkishI = key == ShortcutKey.I && !shift
        if (down) {
            keys.press(if (turkishI && TurkishKeys.active()) KeyEvent.VK_QUOTE else keyCode(key), shift)
        } else {
            keys.release(keyCode(key))
            if (key == ShortcutKey.I) keys.release(KeyEvent.VK_QUOTE)
        }
    }

    override fun enlargePointer() = HostPointer.enlarge()

    override fun releaseAll() {
        HostPointer.restore()
        keys.releaseAll()
        for (button in PointerButton.entries) if (button in heldButtons) runCatching { release(button) }
    }

    override fun button(action: PointerAction, button: PointerButton) {
        when (action) {
            PointerAction.DOWN -> press(button)
            PointerAction.UP -> release(button)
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

    // Uygulama açmak saniyeler sürebilir: girdi kuyruğu beklemesin, sorun olursa dinleyiciyle bildirilir.
    override fun openService(service: RemoteService): String? {
        ServiceLauncher.openAsync(service) { problemListener?.invoke(it) }
        return null
    }

    override val supportsSearch: Boolean get() = true

    override fun focusSearch() {
        if (!SlashKey.press()) {
            robot.keyPress(KeyEvent.VK_SLASH)
            robot.keyRelease(KeyEvent.VK_SLASH)
        }
        // Kutu odaklansın; sonra eski arama seçilir ki yazılan onun yerine geçsin.
        robot.delay(SEARCH_FOCUS_MS)
        val modifier = if (HostOs.isMac) KeyEvent.VK_META else KeyEvent.VK_CONTROL
        robot.keyPress(modifier)
        robot.keyPress(KeyEvent.VK_A)
        robot.keyRelease(KeyEvent.VK_A)
        robot.keyRelease(modifier)
    }

    override fun fullscreen(kind: FullscreenKind) {
        val keys = when {
            kind == FullscreenKind.VIDEO -> intArrayOf(KeyEvent.VK_F)
            HostOs.isMac -> intArrayOf(KeyEvent.VK_CONTROL, KeyEvent.VK_META, KeyEvent.VK_F)
            else -> intArrayOf(KeyEvent.VK_F11)
        }
        keys.forEach { robot.keyPress(it) }
        keys.reversed().forEach { robot.keyRelease(it) }
    }

    override fun inject(event: RemotePointerEvent) {
        val bounds = HostScreen.bounds()
        val x = bounds.x + (event.x.coerceIn(0f, 1f) * (bounds.width - 1)).roundToInt()
        val y = bounds.y + (event.y.coerceIn(0f, 1f) * (bounds.height - 1)).roundToInt()
        moveTo(x, y)
        when (event.action) {
            PointerAction.MOVE -> Unit
            PointerAction.DOWN -> {
                // Önce imleç gerçekten oraya varsın: macOS ve bazı Windows uygulamaları, taşıma olayını görmeden gelen
                // basışı eski konuma ya da hiç saymaz (özellikle çift tıkta).
                robot.delay(CLICK_SETTLE_MS)
                press(event.button)
            }
            PointerAction.UP -> {
                robot.delay(CLICK_SETTLE_MS)
                release(event.button)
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
     * Düşük gecikmede kısa metin panoya uğramadan yazılır ([DirectText]).
     */
    override fun typeText(text: String) {
        if (text.isEmpty()) return
        if (text == "\n") {
            pressKey(SpecialKey.ENTER)
            return
        }
        keys.releaseShift() // Yoksa Ctrl+V, Ctrl+Shift+V olur.
        if (HostOs.isMac && typeTurkish(text)) return
        if (lowLatency && DirectText.type(text)) return
        // Bu geçici pano değişikliği otomatik pano eşitlemesine karşı tarafa gitmesin.
        ClipboardSync.paused = true
        try {
            val clipboard = Toolkit.getDefaultToolkit().systemClipboard
            val previous = runCatching { clipboard.getContents(null) }.getOrNull()
            clipboard.setContents(StringSelection(text.take(MAX_TEXT_LENGTH)), null)
            val modifier = if (HostOs.isMac) KeyEvent.VK_META else KeyEvent.VK_CONTROL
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

    /** Mac'te klavye Türkçe Q ise Türkçe harfleri kendi tuşlarıyla yazar: pano kullanılmaz, beklenmez. */
    private fun typeTurkish(text: String): Boolean {
        val letters = TurkishKeys.macKeys(text)?.takeIf { TurkishKeys.active() } ?: return false
        for (letter in letters) {
            if (letter.shift) robot.keyPress(KeyEvent.VK_SHIFT)
            try {
                robot.keyPress(letter.code)
                robot.keyRelease(letter.code)
            } finally {
                if (letter.shift) robot.keyRelease(KeyEvent.VK_SHIFT)
            }
        }
        return true
    }

    override fun pressKey(key: SpecialKey) {
        val code = keyCode(key.toShortcutKey())
        robot.keyPress(code)
        robot.keyRelease(code)
    }

    override fun pressShortcut(shortcut: RemoteShortcutEvent): Boolean {
        keys.releaseShift()
        val modifiers = buildList {
            if (shortcut.ctrl) add(KeyEvent.VK_CONTROL)
            if (shortcut.alt) add(KeyEvent.VK_ALT)
            if (shortcut.shift) add(KeyEvent.VK_SHIFT)
            if (shortcut.meta && shortcut.key != ShortcutKey.META) add(metaCode)
        }
        // Mac Türkçe Q: Cmd+I de "i" tuşuyla basılır; Windows kısayolda tuşun adına bakar.
        val turkishI = HostOs.isMac && shortcut.key == ShortcutKey.I && TurkishKeys.active()
        val code = if (turkishI) KeyEvent.VK_QUOTE else keyCode(shortcut.key)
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

    private val metaCode get() = if (HostOs.isMac) KeyEvent.VK_META else KeyEvent.VK_WINDOWS

    private fun keyCode(key: ShortcutKey): Int {
        val name = key.name
        return when {
            name.length == 1 -> KeyEvent.VK_A + (name[0] - 'A')
            name.length == 2 && name[0] == 'D' && name[1].isDigit() -> KeyEvent.VK_0 + (name[1] - '0')
            name.startsWith("F") && name.length <= 3 && name.drop(1).all { it.isDigit() } ->
                KeyEvent.VK_F1 + (name.drop(1).toInt() - 1).coerceIn(0, 11)
            else -> when (key) {
                ShortcutKey.META -> metaCode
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
        const val SEARCH_FOCUS_MS = 200
    }
}

actual fun createInputInjector(): InputInjector? =
    if (GraphicsEnvironment.isHeadless()) null else runCatching { JvmInputInjector() }.getOrNull()

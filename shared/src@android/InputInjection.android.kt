package org.percin.ultimatelink

import org.percin.ultimatelink.protocol.PointerAction
import org.percin.ultimatelink.protocol.RemotePointerEvent
import org.percin.ultimatelink.protocol.SpecialKey
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * Android'de girdi Erişilebilirlik Servisi ile enjekte edilir (kullanıcı Ayarlar'dan açmalıdır).
 * Servis bir hareketi ancak bütün olarak (yol + süre) verebildiğinden, parmak yolu bırakma (UP)
 * anında tek hareket olarak oynatılır: dokunma, uzun basma ve kaydırma çalışır; canlı sürükleme
 * parmak kalkınca gerçekleşir.
 */
private class AndroidInputInjector : InputInjector {
    private val metrics get() = AndroidPlatform.appContext.resources.displayMetrics
    private val path = mutableListOf<Pair<Float, Float>>()
    private var pressed = false
    private var downAt = 0L

    @Synchronized
    override fun inject(event: RemotePointerEvent) {
        val service = AndroidInput.service ?: return
        val width = metrics.widthPixels.toFloat()
        val height = metrics.heightPixels.toFloat()
        val x = event.x.coerceIn(0f, 1f) * (width - 1)
        val y = event.y.coerceIn(0f, 1f) * (height - 1)
        when (event.action) {
            PointerAction.DOWN -> {
                pressed = true
                path.clear()
                path += x to y
                downAt = System.nanoTime()
            }
            PointerAction.MOVE -> {
                val last = path.lastOrNull()
                if (pressed && path.size < MAX_POINTS && (last == null || hypot(x - last.first, y - last.second) >= MIN_STEP)) {
                    path += x to y
                }
            }
            PointerAction.UP -> {
                if (!pressed) return
                pressed = false
                path += x to y
                val heldMs = (System.nanoTime() - downAt) / 1_000_000
                val start = path.first()
                val moved = path.maxOf { hypot(it.first - start.first, it.second - start.second) }
                if (moved < TAP_SLOP) {
                    // Dokunma ya da uzun basma.
                    service.stroke(listOf(start), if (heldMs >= LONG_PRESS_MS) heldMs.coerceAtMost(2_000) else TAP_MS)
                } else {
                    service.stroke(path.toList(), heldMs.coerceIn(MIN_SWIPE_MS, MAX_SWIPE_MS))
                }
                path.clear()
            }
            PointerAction.SCROLL -> {
                // scrollY > 0: içerik aşağı kayar, yani parmak yukarı sürülür.
                val distance = min(abs(event.scrollY) * height * 0.12f, height * 0.4f).coerceAtLeast(height * 0.05f)
                val direction = if (event.scrollY > 0f) -1f else 1f
                val endY = (y + direction * distance).coerceIn(0f, height - 1)
                service.stroke(listOf(x to y, x to endY), SCROLL_MS)
            }
        }
    }

    override fun typeText(text: String) {
        AndroidInput.service?.typeText(text)
    }

    /**
     * Telefonda PC tuşlarının karşılığı: Backspace/Enter metin alanında; Esc = Geri, Home = Ana ekran,
     * End = Son uygulamalar; PgUp/PgDn = bir sayfa kaydır.
     */
    override fun pressKey(key: SpecialKey) {
        val service = AndroidInput.service ?: return
        val width = metrics.widthPixels.toFloat()
        val height = metrics.heightPixels.toFloat()
        when (key) {
            SpecialKey.BACKSPACE, SpecialKey.DELETE -> service.backspace()
            SpecialKey.ENTER -> service.enter()
            SpecialKey.ESCAPE -> service.global(GlobalKey.BACK)
            SpecialKey.HOME -> service.global(GlobalKey.HOME)
            SpecialKey.END -> service.global(GlobalKey.RECENTS)
            SpecialKey.PAGE_UP -> service.stroke(listOf(width / 2 to height * 0.3f, width / 2 to height * 0.8f), SCROLL_MS)
            SpecialKey.PAGE_DOWN -> service.stroke(listOf(width / 2 to height * 0.8f, width / 2 to height * 0.3f), SCROLL_MS)
            SpecialKey.TAB, SpecialKey.SPACE, SpecialKey.UP, SpecialKey.DOWN, SpecialKey.LEFT, SpecialKey.RIGHT -> Unit
        }
    }

    private companion object {
        const val MAX_POINTS = 200
        const val MIN_STEP = 3f
        const val TAP_SLOP = 16f
        const val TAP_MS = 50L
        const val LONG_PRESS_MS = 500L
        const val MIN_SWIPE_MS = 100L
        const val MAX_SWIPE_MS = 3_000L
        const val SCROLL_MS = 250L
    }
}

/** Servis açık değilse `null`: host KONTROL isteğini nedenini söyleyerek reddeder. */
actual fun createInputInjector(): InputInjector? =
    if (AndroidInput.service != null) AndroidInputInjector() else null

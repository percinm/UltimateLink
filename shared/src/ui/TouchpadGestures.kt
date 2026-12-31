package org.percin.ultimatelink.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import org.percin.ultimatelink.protocol.PointerAction
import org.percin.ultimatelink.protocol.PointerButton
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Parmak hareketinin hareket sayılması için dokunma toleransı (dp). */
private const val TAP_SLOP_DP = 8f

/** Bu süreden kısa dokunuş "tık" sayılır (ms). */
private const val TAP_MAX_MS = 250L

/** Tek parmak kıpırdamadan bu kadar basılı kalırsa sağ tık yapılır (ms), parmak kalkmayı beklemeden. */
private const val LONG_PRESS_MS = 450L

/** Tıktan sonra bu süre içinde yeniden basılıp tutulursa sürükleme (tık-basılı tut) başlar (ms). */
private const val DRAG_WINDOW_MS = 300L

/** Hareket mesajlarını en sık bu aralıkla göndeririz (ms): kanalı boğmadan akıcı kalır. */
private const val FLUSH_MS = 8L

/** İki parmakla bu kadar dp kaydırmak bir tekerlek çentiği eder. */
private const val SCROLL_DP_PER_NOTCH = 18f

private const val NEVER = Long.MIN_VALUE / 2

/** Touchpad hareketlerinin sonucu. */
internal interface TouchpadActions {
    fun move(dx: Float, dy: Float)
    fun button(action: PointerAction, button: PointerButton)
    fun scroll(amount: Float)
}

/**
 * Touchpad'e dokunuşları yorumlar; hareketlerin listesi `TouchpadScreen`'dedir. Sıra: [begin], ardından [move]'lar (ve en
 * çok bir [longPress]), sonunda [end]. Compose'dan bağımsızdır, testleri `TouchpadGesturesTest`'te.
 */
internal class TouchpadGestures(private val actions: TouchpadActions, private val sensitivity: () -> Float) {
    private var lastTapUpAt = NEVER

    // Süren dokunuşun durumu; her begin() sıfırlar.
    private var density = 1f
    private var startAt = 0L
    private var lastAt = 0L
    private var lastFlushAt = 0L
    private var dragging = false
    private var longPressed = false
    private var moving = false
    private var maxFingers = 1
    private var fingers = 1
    private var centroid = Offset.Zero
    private var travel = 0f
    private var pendingMove = Offset.Zero
    private var pendingScroll = 0f

    private val slop get() = TAP_SLOP_DP * density

    fun begin(position: Offset, at: Long, density: Float) {
        this.density = density
        startAt = at
        lastAt = at
        lastFlushAt = at
        longPressed = false
        moving = false
        maxFingers = 1
        fingers = 1
        centroid = position
        travel = 0f
        pendingMove = Offset.Zero
        pendingScroll = 0f
        dragging = at - lastTapUpAt <= DRAG_WINDOW_MS
        if (dragging) actions.button(PointerAction.DOWN, PointerButton.LEFT)
    }

    /** Parmak kıpırdamazsa kaç ms sonra [longPress] çağrılmalı; artık uzun basma olamayacaksa `null`. */
    fun longPressIn(): Long? {
        val possible = !dragging && !longPressed && !moving && maxFingers == 1 && travel <= slop
        return if (possible) (LONG_PRESS_MS - (lastAt - startAt)).coerceAtLeast(1L) else null
    }

    fun longPress() {
        longPressed = true
        lastTapUpAt = NEVER
        click(PointerButton.RIGHT)
    }

    /** [positions]: basılı parmakların konumları (en az bir). */
    fun move(positions: List<Offset>, at: Long) {
        // Sağ tıktan sonra parmak kalkana kadar hiçbir şey yapılmaz.
        if (longPressed) return
        lastAt = at
        maxFingers = max(maxFingers, positions.size)
        val center = positions.reduce(Offset::plus) / positions.size.toFloat()
        // Parmak sayısı değişince merkez sıçrar; o kareyi hareket sayma.
        val delta = if (positions.size == fingers) center - centroid else Offset.Zero
        centroid = center
        fingers = positions.size
        travel += delta.getDistance()
        // İki parmaktan biri kalktıysa kalan parmak imleci oynatmaz.
        if (fingers >= 2) scroll(delta) else if (maxFingers == 1) moveCursor(delta)
    }

    fun end() {
        if (moving && pendingMove != Offset.Zero) flushMove()
        val quick = lastAt - startAt <= TAP_MAX_MS
        when {
            longPressed -> Unit
            dragging -> {
                actions.button(PointerAction.UP, PointerButton.LEFT)
                lastTapUpAt = NEVER
            }
            maxFingers == 1 && quick && travel <= slop -> {
                click(PointerButton.LEFT)
                lastTapUpAt = lastAt
            }
            maxFingers == 2 && quick && travel <= slop * 2 -> click(PointerButton.RIGHT)
        }
    }

    private fun scroll(delta: Offset) {
        // Doğal kaydırma: parmak yukarı → içerik yukarı (tekerlek aşağı).
        pendingScroll -= delta.y
        val step = SCROLL_DP_PER_NOTCH * density
        if (abs(pendingScroll) >= step) {
            actions.scroll(pendingScroll / step)
            pendingScroll = 0f
        }
    }

    private fun moveCursor(delta: Offset) {
        // dp cinsinden hız → hızlanma eğrisi: yavaş harekette hassas, hızlıda uzun menzil.
        val deltaDp = delta / density
        val gain = (1.6f + min(deltaDp.getDistance(), 24f) * 0.12f) * sensitivity()
        pendingMove += deltaDp * gain
        if (travel > slop || dragging && travel > 0f) moving = true
        if (moving && lastAt - lastFlushAt >= FLUSH_MS) {
            flushMove()
            lastFlushAt = lastAt
        }
    }

    private fun flushMove() {
        actions.move(pendingMove.x, pendingMove.y)
        pendingMove = Offset.Zero
    }

    private fun click(button: PointerButton) {
        actions.button(PointerAction.DOWN, button)
        actions.button(PointerAction.UP, button)
    }
}

/** Alanı touchpad yapar. Dokunuşlar tüketilir: üstünde sürüklemek sayfayı kaydırmaz. */
internal fun Modifier.touchpad(gestures: TouchpadGestures, onTouched: () -> Unit): Modifier = pointerInput(gestures) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (down.type == PointerType.Mouse) return@awaitEachGesture // Gerçek fare: `touchpadMouse`.
        onTouched()
        gestures.begin(down.position, down.uptimeMillis, density)
        while (true) {
            // Parmak kıpırdamazsa olay gelmez: süre dolunca yine de uyanılır.
            val wait = gestures.longPressIn()
            val event = if (wait == null) awaitPointerEvent() else withTimeoutOrNull(wait) { awaitPointerEvent() }
            if (event == null) {
                gestures.longPress()
                continue
            }
            val pressed = event.changes.filter { it.pressed }
            if (pressed.isEmpty()) break
            gestures.move(pressed.map { it.position }, pressed.maxOf { it.uptimeMillis })
            event.changes.forEach { it.consume() }
        }
        gestures.end()
    }
}

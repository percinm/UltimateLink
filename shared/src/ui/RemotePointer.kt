package org.percin.ultimatelink.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.IntSize
import org.percin.ultimatelink.protocol.PointerAction
import org.percin.ultimatelink.protocol.PointerButton
import org.percin.ultimatelink.protocol.RemotePointerEvent
import kotlin.math.min

// Kontrol modunda dokunma ve fareyi uzak ekranın fare olaylarına çevirir.

private const val DOUBLE_TAP_MS = 300L

/** Fare hareketi gönderme aralığı (~125 Hz); host yetişemezse bekleyenleri birleştirir. */
private const val MOUSE_MOVE_INTERVAL_MS = 8L
private const val TOUCH_MOVE_INTERVAL_MS = 30L

/** Kaynağı kutuya sığdıran (ya da [fill] ise taşırarak dolduran) ölçek. */
internal fun fitScale(boxWidth: Float, boxHeight: Float, sourceWidth: Int, sourceHeight: Int, fill: Boolean): Float {
    val horizontal = boxWidth / sourceWidth
    val vertical = boxHeight / sourceHeight
    return if (fill) maxOf(horizontal, vertical) else min(horizontal, vertical)
}

/** Ekrandaki konumu, kutuda ortalanmış uzak görüntünün 0..1 koordinatına çevirip gönderir. */
internal class RemotePointer(private val onEvent: (RemotePointerEvent) -> Unit) {
    /** Görüntünün çizildiği kutu. */
    var box by mutableStateOf(IntSize.Zero)

    /** Uzak görüntünün boyutu; henüz görüntü yoksa `null`. */
    var source: IntSize? = null
    var fill = false

    var lastPosition = Offset(0.5f, 0.5f)
        private set

    /** Görüntünün dışında kalan konum için `null`. */
    fun normalize(position: Offset): Offset? {
        val size = source ?: return null
        if (box.width == 0 || box.height == 0 || size.width == 0 || size.height == 0) return null
        val scale = fitScale(box.width.toFloat(), box.height.toFloat(), size.width, size.height, fill)
        val width = size.width * scale
        val height = size.height * scale
        val x = (position.x - (box.width - width) / 2f) / width
        val y = (position.y - (box.height - height) / 2f) / height
        return if (x in 0f..1f && y in 0f..1f) Offset(x, y) else null
    }

    fun send(action: PointerAction, at: Offset, button: PointerButton = PointerButton.LEFT, scrollY: Float = 0f) {
        lastPosition = at
        onEvent(RemotePointerEvent(action, at.x, at.y, button, scrollY))
    }

    /** [position] görüntünün dışındaysa hiçbir şey gönderilmez. */
    fun sendAt(position: Offset, action: PointerAction, scrollY: Float = 0f) {
        normalize(position)?.let { send(action, it, scrollY = scrollY) }
    }

    fun clickAt(position: Offset, button: PointerButton) {
        val at = normalize(position) ?: return
        send(PointerAction.DOWN, at, button)
        send(PointerAction.UP, at, button)
    }

    /** Bırakma her zaman gider: düğme host'ta basılı kalmasın. */
    fun releaseAt(position: Offset, button: PointerButton = PointerButton.LEFT) =
        send(PointerAction.UP, normalize(position) ?: lastPosition, button)

    fun scroll(amount: Float) = send(PointerAction.SCROLL, lastPosition, scrollY = amount)
}

/** İkinci dokunuş ilkine yakın ve çabuksa aynı noktaya tıklatır: host çift tıkı doğru algılar. */
internal class DoubleTapTracker {
    private var lastAt = NEVER
    private var lastPosition = Offset.Zero

    /** [position] konumundaki dokunuşun tıklayacağı nokta. */
    fun target(position: Offset, at: Long, tolerance: Float): Offset {
        if (at - lastAt <= DOUBLE_TAP_MS && (position - lastPosition).getDistance() <= tolerance) {
            lastAt = NEVER
            return lastPosition
        }
        lastAt = at
        lastPosition = position
        return position
    }

    private companion object {
        const val NEVER = Long.MIN_VALUE / 2
    }
}

/**
 * Dokunma: tık • çift dokunma: çift tık • uzun basma: sağ tık • sürükleme: basılı tutarak taşı.
 *
 * Tıklama konumu PARMAĞIN İLK DEĞDİĞİ noktadır. (detectTapGestures/detectDragGestures bırakılan ya da kayma eşiği
 * aşılan konumu verir; telefonda bu, tıklamayı birkaç piksel kaydırırdı.)
 */
internal fun Modifier.touchAsMouse(pointer: RemotePointer): Modifier = pointerInput(pointer) {
    val taps = DoubleTapTracker()
    awaitEachGesture { trackTouch(pointer, taps) }
}

internal suspend fun AwaitPointerEventScope.trackTouch(pointer: RemotePointer, taps: DoubleTapTracker) {
    val down = awaitFirstDown(requireUnconsumed = false)
    val start = down.position
    val slop = viewConfiguration.touchSlop
    var change = down
    while (change.pressed && (change.position - start).getDistance() <= slop) {
        val left = (viewConfiguration.longPressTimeoutMillis - (change.uptimeMillis - down.uptimeMillis)).coerceAtLeast(1L)
        val event = withTimeoutOrNull(left) { awaitPointerEvent() }
        if (event == null) {
            pointer.clickAt(start, PointerButton.RIGHT)
            while (awaitChange(down.id)?.pressed == true) {
                // Parmak kalkana kadar başka bir şey yapılmaz.
            }
            return
        }
        change = event.changes.firstOrNull { it.id == down.id } ?: return
    }
    if ((change.position - start).getDistance() > slop) {
        pointer.sendAt(start, PointerAction.DOWN)
        drag(pointer, change)
    } else {
        pointer.clickAt(taps.target(start, change.uptimeMillis, slop * 4), PointerButton.LEFT)
    }
}

/** Sol düğme basılıyken parmağı izler; parmak kalkınca (ya da izi kaybolunca) düğmeyi bırakır. */
private suspend fun AwaitPointerEventScope.drag(pointer: RemotePointer, first: PointerInputChange) {
    var change = first
    while (true) {
        pointer.sendAt(change.position, PointerAction.MOVE)
        change.consume()
        // `changedToUp()` tüketilmiş değişimde her zaman `false` döner; o yüzden doğrudan `pressed`'e bakılır.
        if (!change.pressed) break
        change = awaitChange(first.id) ?: break
    }
    pointer.releaseAt(change.position)
}

private suspend fun AwaitPointerEventScope.awaitChange(id: PointerId): PointerInputChange? =
    awaitPointerEvent().changes.firstOrNull { it.id == id }

/**
 * Hareket ve tekerlek. [buttons] ise (masaüstü) farenin sol/sağ/orta düğmeleri ve sürükleme de olduğu gibi iletilir;
 * dokunmatik cihazda düğmelerin yerini [touchAsMouse] tutar.
 */
internal fun Modifier.mouseEvents(pointer: RemotePointer, buttons: Boolean): Modifier = pointerInput(pointer, buttons) {
    awaitPointerEventScope {
        val mouse = MouseTracker(pointer, buttons)
        while (true) {
            // Aralık dolmadan gelen hareket bekletilir; fare durursa son konum yine de gider.
            val event = if (mouse.hasPendingMove) {
                withTimeoutOrNull(MOUSE_MOVE_INTERVAL_MS) { awaitPointerEvent() }
            } else {
                awaitPointerEvent()
            }
            if (event == null) mouse.flushMove() else mouse.handle(event)
        }
    }
}

private class MouseTracker(private val pointer: RemotePointer, private val forwardButtons: Boolean) {
    private var lastMoveAt = 0L
    private var pendingMove: Offset? = null
    private var pressed = emptySet<PointerButton>()

    val hasPendingMove: Boolean get() = pendingMove != null

    fun flushMove() {
        pendingMove?.let { pointer.sendAt(it, PointerAction.MOVE) }
        pendingMove = null
    }

    fun handle(event: PointerEvent) {
        val change = event.changes.firstOrNull() ?: return
        // Diğer olaylar kendi konumunu taşır: bekleyen hareket onlardan sonra gitmemeli.
        pendingMove = null
        when (event.type) {
            PointerEventType.Press, PointerEventType.Release -> if (forwardButtons) updateButtons(event.buttons, change.position)
            PointerEventType.Scroll -> pointer.sendAt(change.position, PointerAction.SCROLL, scrollY = change.scrollDelta.y)
            PointerEventType.Move -> move(change)
            else -> Unit
        }
    }

    private fun move(change: PointerInputChange) {
        val mouse = change.type == PointerType.Mouse
        if (change.uptimeMillis - lastMoveAt >= if (mouse) MOUSE_MOVE_INTERVAL_MS else TOUCH_MOVE_INTERVAL_MS) {
            lastMoveAt = change.uptimeMillis
            pointer.sendAt(change.position, PointerAction.MOVE)
        } else if (mouse) {
            pendingMove = change.position
        }
    }

    /** Yeni basılanlar DOWN (görüntünün dışındaysa gitmez), bırakılanlar UP olarak gider. */
    private fun updateButtons(buttons: PointerButtons, position: Offset) {
        val now = buildSet {
            if (buttons.isPrimaryPressed) add(PointerButton.LEFT)
            if (buttons.isSecondaryPressed) add(PointerButton.RIGHT)
            if (buttons.isTertiaryPressed) add(PointerButton.MIDDLE)
        }
        val at = pointer.normalize(position)
        for (button in PointerButton.entries) {
            val isDown = button in now
            if (isDown == button in pressed) continue
            if (!isDown) pointer.releaseAt(position, button) else if (at != null) pointer.send(PointerAction.DOWN, at, button)
        }
        pressed = now
    }
}

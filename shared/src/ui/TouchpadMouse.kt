package org.percin.ultimatelink.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import org.percin.ultimatelink.protocol.PointerAction
import org.percin.ultimatelink.protocol.PointerButton

/** Basılı düğmeler, uygulamanın kendi düğme türüyle. */
internal fun PointerButtons.held(): Set<PointerButton> = buildSet {
    if (isPrimaryPressed) add(PointerButton.LEFT)
    if (isSecondaryPressed) add(PointerButton.RIGHT)
    if (isTertiaryPressed) add(PointerButton.MIDDLE)
}

/**
 * Touchpad yüzeyinde gerçek fare (masaüstü): hareket imleci oynatır, düğmeler olduğu gibi iletilir; sol tuşu basılı tutup
 * çekmek sürükler. Parmak hareketleri [TouchpadGestures]'ta. İmleç hızını işletim sistemi zaten ayarladığından ek
 * hızlanma yoktur.
 */
internal class TouchpadMouse(private val actions: TouchpadActions, private val sensitivity: () -> Float) {
    private var last: Offset? = null
    private var pressed = emptySet<PointerButton>()

    /** [position]: dp cinsinden. */
    fun move(position: Offset) {
        val delta = position - (last ?: position)
        last = position
        if (delta != Offset.Zero) actions.move(delta.x * sensitivity(), delta.y * sensitivity())
    }

    /** İmleç yüzeye başka yerden girdi: aradaki mesafe hareket sayılmaz. */
    fun enter(position: Offset) {
        if (pressed.isEmpty()) last = position
    }

    fun buttons(now: Set<PointerButton>) {
        for (button in PointerButton.entries) {
            if ((button in now) != (button in pressed)) {
                actions.button(if (button in now) PointerAction.DOWN else PointerAction.UP, button)
            }
        }
        pressed = now
    }
}

internal fun Modifier.touchpadMouse(mouse: TouchpadMouse, actions: TouchpadActions, onTouched: () -> Unit): Modifier =
    pointerInput(mouse) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull()?.takeIf { it.type == PointerType.Mouse } ?: continue
                val position = change.position / density
                when (event.type) {
                    PointerEventType.Enter -> mouse.enter(position)
                    PointerEventType.Move -> mouse.move(position)
                    PointerEventType.Press, PointerEventType.Release -> {
                        onTouched()
                        mouse.move(position)
                        mouse.buttons(event.buttons.held())
                    }
                    PointerEventType.Scroll -> actions.scroll(change.scrollDelta.y)
                    else -> continue
                }
                change.consume()
            }
        }
    }

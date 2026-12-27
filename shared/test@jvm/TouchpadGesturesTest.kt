package org.percin.ultimatelink.ui

import androidx.compose.ui.geometry.Offset
import org.percin.ultimatelink.protocol.PointerAction
import org.percin.ultimatelink.protocol.PointerButton
import kotlin.test.*

class TouchpadGesturesTest {
    private val log = mutableListOf<String>()
    private val pad = TouchpadGestures(
        object : TouchpadActions {
            override fun move(dx: Float, dy: Float) {
                log += "hareket ${if (dx > 0) "sağ" else "sol"}"
            }

            override fun button(action: PointerAction, button: PointerButton) {
                log += "$button $action"
            }

            override fun scroll(amount: Float) {
                log += "tekerlek $amount"
            }
        },
    ) { 1f }

    private fun at(x: Float, y: Float = 0f) = listOf(Offset(x, y))

    @Test
    fun tapClicksAndNextQuickTouchDrags() {
        pad.begin(Offset.Zero, 1000, 1f)
        pad.end()
        assertEquals(listOf("LEFT DOWN", "LEFT UP"), log)
        log.clear()
        pad.begin(Offset.Zero, 1200, 1f)
        assertNull(pad.longPressIn())
        pad.move(at(5f), 1220)
        pad.end()
        assertEquals(listOf("LEFT DOWN", "hareket sağ", "LEFT UP"), log)
    }

    @Test
    fun movingFingerNeverClicks() {
        pad.begin(Offset.Zero, 1000, 1f)
        pad.move(at(3f), 1010)
        assertEquals(emptyList(), log) // tolerans içinde
        pad.move(at(20f), 1020)
        pad.end()
        assertEquals(listOf("hareket sağ"), log)
    }

    @Test
    fun longPressRightClicksOnceAndIgnoresTheRest() {
        pad.begin(Offset.Zero, 1000, 1f)
        pad.move(at(1f), 1100)
        assertEquals(350, pad.longPressIn())
        pad.longPress()
        assertNull(pad.longPressIn())
        pad.move(at(80f), 1600)
        pad.end()
        assertEquals(listOf("RIGHT DOWN", "RIGHT UP"), log)
    }

    @Test
    fun twoFingersScrollOrRightClick() {
        pad.begin(Offset.Zero, 1000, 1f)
        pad.move(listOf(Offset.Zero, Offset(40f, 0f)), 1010)
        pad.end()
        assertEquals(listOf("RIGHT DOWN", "RIGHT UP"), log)
        log.clear()
        pad.begin(Offset.Zero, 5000, 1f)
        pad.move(listOf(Offset.Zero, Offset(40f, 0f)), 5010)
        pad.move(listOf(Offset(0f, -36f), Offset(40f, -36f)), 5030)
        pad.move(at(90f), 5050) // parmaklardan biri kalktı: imleç sıçramaz
        pad.move(at(140f), 5070)
        pad.end()
        assertEquals(listOf("tekerlek 2.0"), log)
    }
}

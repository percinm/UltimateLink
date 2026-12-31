package org.percin.ultimatelink.ui

import androidx.compose.ui.geometry.Offset
import org.percin.ultimatelink.protocol.PointerAction
import org.percin.ultimatelink.protocol.PointerButton
import kotlin.test.*

class TouchpadMouseTest {
    private val log = mutableListOf<String>()
    private val mouse = TouchpadMouse(
        object : TouchpadActions {
            override fun move(dx: Float, dy: Float) { log += "hareket $dx $dy" }
            override fun button(action: PointerAction, button: PointerButton) { log += "$button $action" }
            override fun scroll(amount: Float) = Unit
        },
    ) { 2f }

    @Test
    fun holdingTheLeftButtonDrags() {
        mouse.enter(Offset(100f, 50f))
        mouse.move(Offset(101f, 50f))
        mouse.buttons(setOf(PointerButton.LEFT))
        mouse.move(Offset(111f, 55f))
        mouse.buttons(emptySet())
        assertEquals(listOf("hareket 2.0 0.0", "LEFT DOWN", "hareket 20.0 10.0", "LEFT UP"), log)
    }

    /** Yüzeyden çıkıp başka yerden girmek imleci sıçratmaz; sürüklerken ise hareket sürer. */
    @Test
    fun reenteringDoesNotJumpUnlessDragging() {
        mouse.enter(Offset(0f, 0f))
        mouse.enter(Offset(300f, 0f))
        mouse.move(Offset(300f, 0f))
        assertEquals(emptyList(), log)
        mouse.buttons(setOf(PointerButton.LEFT))
        mouse.enter(Offset(310f, 0f))
        mouse.move(Offset(310f, 0f))
        assertEquals(listOf("LEFT DOWN", "hareket 20.0 0.0"), log)
    }
}

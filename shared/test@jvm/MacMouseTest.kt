package org.percin.ultimatelink

import org.percin.ultimatelink.protocol.PointerButton
import java.awt.Point
import kotlin.test.*

class MacMouseTest {
    private val mouse = MacMouseState()

    /** Sürükleme, başlatan basışın tıklama sayısını ve olay numarasını taşır. */
    @Test
    fun dragBelongsToItsPress() {
        assertEquals(MacMouseState.MOVED, mouse.move(Point(10, 10)).type)
        val down = mouse.press(PointerButton.LEFT, Point(10, 10), 1000)
        val drag = mouse.move(Point(30, 15))
        assertEquals(MacMouseEvent(6, 0, Point(30, 15), 1, down.number, 20, 5), drag)
        assertEquals(MacMouseEvent(2, 0, Point(30, 15), 1, down.number), mouse.release(PointerButton.LEFT, Point(30, 15)))
        assertEquals(MacMouseState.MOVED, mouse.move(Point(40, 15)).type)
    }

    @Test
    fun quickSecondPressAtTheSameSpotIsADoubleClick() {
        fun click(x: Int, at: Long, button: PointerButton = PointerButton.LEFT): Int {
            mouse.move(Point(x, 0))
            val clicks = mouse.press(button, Point(x, 0), at).clicks
            mouse.release(button, Point(x, 0))
            return clicks
        }
        assertEquals(listOf(1, 2, 1, 1, 1), listOf(click(0, 0), click(2, 300), click(100, 500), click(100, 2000), click(100, 2100, PointerButton.RIGHT)))
    }
}

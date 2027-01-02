package org.percin.ultimatelink

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.percin.ultimatelink.protocol.*
import java.awt.Point
import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class HostScreensTest {
    private val main = ScreenInfo("a", 1920, 1080, primary = true)
    private val side = ScreenInfo("b", 1080, 1920)
    private val third = ScreenInfo("c", 2560, 1440)

    private class FakeScreens(var screens: List<ScreenInfo>) : HostScreens {
        override var selected = screens.first().id
        override fun list() = screens
        override fun select(id: String) {
            selected = id
        }
    }

    private class Setup(vararg screens: ScreenInfo) {
        val screens = FakeScreens(screens.toList())
        val sent = mutableListOf<ScreenListEvent>()
        var changes = 0
        val share = ScreenShare(this.screens, { sent += it }, { changes++ })

        /** Tek izleme turu. */
        suspend fun tick() = withTimeoutOrNull(50.milliseconds) { share.watch(10.seconds) }
    }

    @Test
    fun selectionFollowsTheListOnly() = runBlocking {
        val setup = Setup(main, side, third)
        setup.tick()
        setup.share.select("c")
        setup.share.select("yok")
        setup.share.select(ScreenInfo.ALL)
        setup.tick()
        assertEquals(listOf("a", "c", ScreenInfo.ALL), setup.sent.map { it.selected })
        assertEquals(2, setup.changes)
    }

    /** Monitör bir an kopunca (giriş değişimi, uyku) ana ekrana geçilir, dönünce istenen ekrana geri dönülür. */
    @Test
    fun lostScreenFallsBackAndReturns() = runBlocking {
        val setup = Setup(main, side)
        setup.share.select("b")
        setup.screens.screens = emptyList()
        setup.tick()
        assertEquals("b", setup.screens.selected)
        setup.screens.screens = listOf(main)
        setup.tick()
        assertEquals("a", setup.screens.selected)
        setup.screens.screens = listOf(main, side)
        setup.tick()
        assertEquals("b", setup.screens.selected)
        assertEquals(3, setup.changes)
        assertEquals(ScreenListEvent(listOf(main, side), "b"), setup.sent.last())
    }

    /** macOS monitör kopup dönünce kimlikleri değiştirebilir, hatta eski kimliği başka ekrana verebilir. */
    @Test
    fun returningScreenIsFoundUnderItsNewId() = runBlocking {
        val setup = Setup(main, side)
        setup.share.select("b")
        setup.screens.screens = listOf(main)
        setup.tick()
        setup.screens.screens = listOf(main.copy(id = "b"), side.copy(id = "d"))
        setup.tick()
        assertEquals("d", setup.screens.selected)
        // Yalnızca çözünürlüğü değişen ekran aynı ekrandır.
        setup.screens.screens = listOf(main.copy(id = "b"), side.copy(id = "d", width = 900))
        setup.tick()
        assertEquals("d", setup.screens.selected)
    }

    @Test
    fun allScreensIsRecapturedWhenTheLayoutChanges() = runBlocking {
        val setup = Setup(main, side)
        setup.share.select(ScreenInfo.ALL)
        setup.tick()
        assertEquals(1, setup.changes)
        setup.screens.screens = listOf(main, side, third)
        setup.tick()
        assertEquals(2, setup.changes)
        setup.screens.screens = listOf(main)
        setup.tick()
        assertEquals("a", setup.screens.selected)
    }

    private fun display(bounds: Rectangle, pixels: Rectangle = bounds) = Display("", bounds, pixels, false, null)

    @Test
    fun pointsLandOnTheRightScreen() {
        val first = display(Rectangle(0, 0, 1920, 1080))
        val second = display(Rectangle(1920, -313, 1080, 1920))
        assertEquals(Point(1919, 1079), pointOn(listOf(first), 1f, 1f))
        assertEquals(Point(1920, -313), pointOn(listOf(second), 0f, 0f))
        val both = listOf(first, second)
        assertEquals(Point(2999, 1606), pointOn(both, 1f, 1f))
        assertEquals(Point(2999, -313), pointOn(both, 1f, 0f))
        assertEquals(Point(0, 0), pointOn(both, 0f, 0f)) // Birinci ekranın üstündeki boşluk.
        assertEquals(null, pointOn(emptyList(), 0f, 0f))
    }

    /** Ölçeği farklı ekranlarda görüntü gerçek piksel, fare ölçekli koordinattır. */
    @Test
    fun scaledScreensMapThroughTheirOwnScale() {
        val scaled = display(Rectangle(0, 0, 1920, 1080), Rectangle(0, 0, 3840, 2160))
        val plain = display(Rectangle(3840, 0, 1920, 1080))
        assertEquals(Point(960, 540), pointOn(listOf(scaled, plain), 1920f / 5759, 1080f / 2159))
        assertEquals(Point(3840, 0), pointOn(listOf(scaled, plain), 3840f / 5759, 0f))
    }

    @Test
    fun joinedPictureFitsTheEncoder() {
        assertEquals(3000 to 1920, encodableSize(3000, 1920))
        assertEquals(4096 to 1152, encodableSize(7680, 2160))
        for ((width, height) in listOf(5760 to 1080, 3840 to 4320, 9000 to 9000)) {
            val (w, h) = encodableSize(width, height)
            assert(w <= 4096 && h <= 4096 && w * h <= 4096 * 2304) { "$w×$h" }
            assertEquals(width.toDouble() / height, w.toDouble() / h, 0.01)
        }
    }

    /** Ana ekranın yukarısında başlayan ekran da yerine oturur; küçültülen görüntüde oranlar korunur. */
    @Test
    fun screensKeepTheirPlaceInTheJoinedPicture() {
        val main = Rectangle(0, 0, 1920, 1080)
        val side = Rectangle(1920, -313, 1080, 1920)
        val desktop = listOf(main, side).union()!!
        assertEquals(Rectangle(0, 312, 1920, 1080), placeInPicture(main, desktop, 3000, 1920))
        assertEquals(Rectangle(1920, 0, 1080, 1920), placeInPicture(side, desktop, 3000, 1920))
        assertEquals(Rectangle(960, 0, 540, 960), placeInPicture(side, desktop, 1500, 960))
    }

    @Test
    fun windowsScreensMatchInAnyOrder() {
        val windows = listOf(
            WindowsDisplay(0, Rectangle(1920, 0, 1920, 1080), false),
            WindowsDisplay(1, Rectangle(0, 0, 1920, 1080), true),
            WindowsDisplay(3, Rectangle(-3840, 0, 3840, 2160), false),
        )
        assertEquals(1, matchWindows(Rectangle(0, 0, 1920, 1080), true, 1.0, windows)?.index)
        assertEquals(0, matchWindows(Rectangle(1920, 0, 1920, 1080), false, 1.0, windows)?.index)
        assertEquals(3, matchWindows(Rectangle(-3840, 0, 1920, 1080), false, 2.0, windows)?.index)
        assertEquals(3, matchWindows(Rectangle(-1920, 0, 1920, 1080), false, 2.0, windows)?.index)
    }

    @Test
    fun olderViewerGetsNoScreenList() {
        val old = ProtocolJson.decodeFromString<Message>("""{"type":"session_request","mode":"VIEW"}""") as SessionRequest
        assertFalse(old.screens)
    }
}

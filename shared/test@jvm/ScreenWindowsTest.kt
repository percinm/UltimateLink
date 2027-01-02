package org.percin.ultimatelink

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.percin.ultimatelink.protocol.*
import org.percin.ultimatelink.ui.screenWindowTitle
import java.awt.Point
import java.awt.Rectangle
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.*

/** Ayrı pencereler: hangi ekranların açılacağı, yayınların iki uçta açılıp kapanması. */
class ScreenWindowsTest {
    private val a = ScreenInfo("a", 1920, 1080, primary = true)
    private val b = ScreenInfo("b", 1080, 1920)
    private val c = ScreenInfo("c", 2560, 1440)

    private class FakePeer(val name: String, val onState: (MediaState) -> Unit = {}) : MediaPeer {
        val signals = CopyOnWriteArrayList<Message>()

        @Volatile
        var closed = false
        override fun handleSignal(message: Message) {
            signals += message
        }

        override fun close() {
            closed = true
        }
    }

    private class Viewer(timeoutMs: Long = 60_000) {
        val state = ViewerState()
        val sent = CopyOnWriteArrayList<Message>()
        val peers = CopyOnWriteArrayList<FakePeer>()
        val windows = ScreenWindows(state, { sent += it }, timeoutMs) { _, _, onState -> FakePeer("izleyici", onState).also { peers += it } }

        suspend fun shows(vararg ids: String) = state.windows.first { list -> list.map { it.id } == ids.toList() }
    }

    private fun viewerTest(timeoutMs: Long = 60_000, block: suspend Viewer.() -> Unit) = runBlocking {
        withTimeout(10_000) {
            val viewer = Viewer(timeoutMs)
            val job = launch(Dispatchers.Default) { viewer.windows.run() }
            viewer.block()
            job.cancelAndJoin()
            assertTrue(viewer.state.windows.value.isEmpty())
            assertTrue(viewer.peers.all { it.closed })
        }
    }

    private suspend fun waitUntil(condition: () -> Boolean) {
        while (!condition()) delay(5)
    }

    @Test
    fun everyScreenButTheMainOneGetsAWindow() {
        val list = ScreenListEvent(listOf(a, b, c), "a", separate = true)
        assertEquals(listOf("b", "c"), separateScreens(list, emptySet()))
        assertEquals(listOf("c"), separateScreens(list, setOf("b")))
        assertEquals(listOf("a", "c"), separateScreens(list.copy(selected = "b"), emptySet()))
        assertEquals(emptyList(), separateScreens(list, null))
        assertEquals(emptyList(), separateScreens(list.copy(selected = ScreenInfo.ALL), emptySet()))
        assertEquals(emptyList(), separateScreens(list.copy(separate = false), emptySet()))
        assertEquals("Ekran 2: 1080×1920, dikey", screenWindowTitle(list, "b"))
    }

    /** Kötü niyetli host binlerce pencere açtıramaz. */
    @Test
    fun hostileScreenListIsLimited() {
        val list = ScreenListEvent(List(5_000) { ScreenInfo("s$it", 1, 1) } + a + a, "a", separate = true).sanitized()
        assertEquals(16, list.screens.size)
        val odd = listOf(a, a, ScreenInfo("", 1, 1), ScreenInfo("x".repeat(257), 1, 1), ScreenInfo("sifir", 0, 1), ScreenInfo("dev", 1, Int.MAX_VALUE), b)
        assertEquals(listOf(a, b), ScreenListEvent(odd, "a").sanitized().screens)
    }

    @Test
    fun windowsFollowTheMainScreenAndTheList() = viewerTest {
        state.separate.value = emptySet()
        state.screens.value = ScreenListEvent(listOf(a, b), "a", separate = true)
        shows("b")
        assertEquals(listOf<Message>(OpenScreenEvent(1, "b")), sent.toList())
        windows.handle(ScreenSignal(1, RtcOffer("teklif")))
        waitUntil { peers.size == 1 }
        // Ana pencere ikinci ekrana geçti: pencereler yer değiştirir, eski yayının geciken mesajı yok sayılır.
        state.screens.value = ScreenListEvent(listOf(a, b), "b", separate = true)
        shows("a")
        assertEquals(listOf(CloseScreenEvent(1), OpenScreenEvent(2, "a")), sent.drop(1))
        windows.handle(ScreenSignal(1, RtcIce(candidate = "eski")))
        windows.handle(ScreenSignal(2, RtcOffer("yeni")))
        waitUntil { peers.size == 2 && peers[1].signals.isNotEmpty() }
        assertTrue(peers[0].closed)
        assertEquals(listOf<Message>(RtcOffer("teklif")), peers[0].signals.toList())
        state.screens.value = ScreenListEvent(listOf(a, b, c), "b", separate = true)
        shows("a", "c")
        assertFalse(peers[1].closed)
    }

    @Test
    fun closedWindowStaysClosedAndTheLastOneTurnsTheModeOff() = viewerTest {
        state.separate.value = emptySet()
        state.screens.value = ScreenListEvent(listOf(a, b, c), "a", separate = true)
        shows("b", "c")
        state.hideScreen("b")
        shows("c")
        assertEquals(setOf("b"), state.separate.value)
        state.hideScreen("c")
        shows()
        assertNull(state.separate.value)
    }

    /** Host açamadıysa, bağlantı kurulamadıysa ya da teklif hiç gelmediyse boş pencere kalmaz. */
    @Test
    fun failedStreamClosesItsWindow() {
        val failures = listOf<suspend Viewer.() -> Unit>(
            { windows.handle(CloseScreenEvent(1)) },
            {
                windows.handle(ScreenSignal(1, RtcOffer("teklif")))
                waitUntil { peers.size == 1 }
                peers[0].onState(MediaState.FAILED)
            },
        )
        for (failure in failures) viewerTest { checkFailure(failure) }
        viewerTest(timeoutMs = 300) { checkFailure {} }
    }

    private suspend fun Viewer.checkFailure(failure: suspend Viewer.() -> Unit) {
        state.separate.value = emptySet()
        state.screens.value = ScreenListEvent(listOf(a, b), "a", separate = true)
        shows("b")
        failure()
        shows()
        assertEquals("Ekran 2 ayrı pencerede açılamadı", state.hostNotice.value)
    }

    @Test
    fun hostOpensOnlyListedScreensAndAtMostOnePerScreen() {
        val screens = object : HostScreens {
            override val selected = "a"
            override fun list() = listOf(a, b)
            override fun select(id: String) = Unit
        }
        val sent = mutableListOf<Message>()
        val peers = mutableListOf<FakePeer>()
        val streams = ScreenStreams(screens, { sent += it }) { screen, onSignal ->
            onSignal(RtcOffer(screen))
            FakePeer(screen).also { peers += it }
        }
        streams.open(OpenScreenEvent(1, "yok"))
        assertEquals(listOf<Message>(CloseScreenEvent(1)), sent)
        streams.open(OpenScreenEvent(2, "b"))
        streams.open(OpenScreenEvent(2, "b"))
        streams.open(OpenScreenEvent(3, "a"))
        streams.open(OpenScreenEvent(4, "a"))
        assertEquals(listOf(ScreenSignal(2, RtcOffer("b")), ScreenSignal(3, RtcOffer("a")), CloseScreenEvent(4)), sent.drop(1))
        streams.handle(ScreenSignal(3, RtcAnswer("cevap")))
        assertEquals(listOf(0, 1), peers.map { it.signals.size })
        streams.close(2)
        assertEquals(listOf(true, false), peers.map { it.closed })
        streams.closeAll()
        assertTrue(peers.all { it.closed })
    }

    @Test
    fun signalsAndScreenSurviveTheWire() {
        for (message in listOf(ScreenSignal(3, RtcIce("0", 0, "aday")), OpenScreenEvent(1, "b"), RemotePointerEvent(PointerAction.MOVE, 0.1f, 0.2f, screen = "b"))) {
            assertEquals(message, ProtocolJson.decodeFromString(Message.serializer(), ProtocolJson.encodeToString(Message.serializer(), message)))
        }
    }

    /** Ayrı penceredeki fare kendi ekranına gider, ana penceredeki seçimden etkilenmez. */
    @Test
    fun pointerUsesOnlyItsOwnScreen() {
        val area = Rectangle(1920, -313, 1080, 1920)
        assertEquals(Point(2999, 1606), pointOn(listOf(Display("b", area, area, false, 1)), 1f, 1f))
    }
}

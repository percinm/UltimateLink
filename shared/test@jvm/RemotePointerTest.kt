package org.percin.ultimatelink.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.unit.IntSize
import org.percin.ultimatelink.protocol.PointerAction
import org.percin.ultimatelink.protocol.PointerAction.*
import org.percin.ultimatelink.protocol.PointerButton
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.test.*

class RemotePointerTest {
    private val sent = mutableListOf<Triple<PointerAction, PointerButton, Offset>>()
    private val pointer = RemotePointer { sent += Triple(it.action, it.button, Offset(it.x, it.y)) }.apply {
        box = IntSize(200, 100)
        source = IntSize(100, 100) // ortada, x 50..150
    }

    @Test
    fun positionsMapToTheDrawnImage() {
        assertEquals(Offset(0.5f, 0.5f), pointer.normalize(Offset(100f, 50f)))
        assertEquals(Offset(0f, 0f), pointer.normalize(Offset(50f, 0f)))
        assertNull(pointer.normalize(Offset(40f, 50f)))
        pointer.fill = true // 200×200, üstten ve alttan 50 taşar
        assertEquals(Offset(0f, 0.25f), pointer.normalize(Offset(0f, 0f)))
        pointer.source = null
        assertNull(pointer.normalize(Offset(100f, 50f)))
    }

    @Test
    fun dragPressesWhereItStartedAndAlwaysReleases() {
        touch(Offset(100f, 50f) to 0L, Offset(130f, 50f) to 20L, Offset(140f, 50f) to 40L, up = Offset(140f, 50f) to 60L)
        assertEquals(listOf(DOWN, MOVE, MOVE, MOVE, UP), sent.map { it.first })
        assertEquals(Offset(0.5f, 0.5f), sent.first().third)
        assertEquals(Offset(0.9f, 0.5f), sent.last().third)
    }

    @Test
    fun secondQuickTapHitsTheSameSpot() {
        val taps = DoubleTapTracker()
        touch(Offset(100f, 50f) to 0L, up = Offset(103f, 50f) to 50L, taps = taps)
        touch(Offset(110f, 50f) to 150L, up = Offset(110f, 50f) to 200L, taps = taps)
        touch(Offset(120f, 50f) to 250L, up = Offset(120f, 50f) to 300L, taps = taps)
        assertEquals(listOf(DOWN, UP, DOWN, UP, DOWN, UP), sent.map { it.first })
        assertEquals(listOf(0.5f, 0.5f, 0.7f), sent.filter { it.first == UP }.map { it.third.x })
    }

    /** Dokunuşu olay olay verir; olay kalmayınca süre dolmuş sayılır. */
    private fun touch(vararg down: Pair<Offset, Long>, up: Pair<Offset, Long>, taps: DoubleTapTracker = DoubleTapTracker()) {
        var previous: PointerInputChange? = null
        val events = ArrayDeque((down.map { it to true } + (up to false)).map { (step, pressed) ->
            val (position, time) = step
            val change = PointerInputChange(
                PointerId(1), time, position, pressed, 1f,
                previous?.uptimeMillis ?: time, previous?.position ?: position, previous?.pressed ?: false, false,
            )
            previous = change
            PointerEvent(listOf(change))
        })
        // Kısıtlı kapsam: runBlocking içinde çağrılamaz. Sahte kapsam hiç askıya almadığından hemen biter.
        val gesture: suspend AwaitPointerEventScope.() -> Unit = { trackTouch(pointer, taps) }
        var result: Result<Unit>? = null
        gesture.startCoroutine(FakeScope(events), Continuation(EmptyCoroutineContext) { result = it })
        assertNotNull(result).getOrThrow()
    }

    private class FakeScope(private val events: ArrayDeque<PointerEvent>) : AwaitPointerEventScope {
        override val density = 1f
        override val fontScale = 1f
        override val size = IntSize(200, 100)
        override var currentEvent = PointerEvent(emptyList())
        override val viewConfiguration = object : ViewConfiguration {
            override val longPressTimeoutMillis = 500L
            override val doubleTapTimeoutMillis = 300L
            override val doubleTapMinTimeMillis = 40L
            override val touchSlop = 8f
        }

        override suspend fun awaitPointerEvent(pass: PointerEventPass): PointerEvent = events.removeFirst().also { currentEvent = it }
        override suspend fun <T> withTimeoutOrNull(timeMillis: Long, block: suspend AwaitPointerEventScope.() -> T): T? = block()
        override suspend fun <T> withTimeout(timeMillis: Long, block: suspend AwaitPointerEventScope.() -> T): T = block()
    }

    /** Eski sürükleme kodunun yanlış dayandığı davranış: tüketilen bırakma `changedToUp` sayılmaz. */
    @Test
    fun consumedReleaseIsNotReportedByChangedToUp() {
        val release = PointerInputChange(PointerId(1), 10, Offset.Zero, false, 1f, 0, Offset.Zero, true, false)
        assertTrue(release.changedToUp())
        release.consume()
        assertFalse(release.changedToUp())
    }
}

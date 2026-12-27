package org.percin.ultimatelink

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import org.percin.ultimatelink.protocol.*
import kotlin.test.Test
import kotlin.test.assertEquals

class InputQueueTest {
    private fun consumed(vararg messages: RemoteInput): List<RemoteInput> = runBlocking {
        val queue = Channel<RemoteInput>(Channel.UNLIMITED)
        messages.forEach { queue.trySend(it) }
        queue.close()
        buildList { consumeInput(queue) { add(it) } }
    }

    private fun pointer(action: PointerAction, x: Float) = RemotePointerEvent(action, x, 0f)

    @Test
    fun adjacentMovesAndTextMerge() {
        assertEquals(
            listOf(RemoteMoveEvent(3f, 5f), RemoteTextEvent("abc"), pointer(PointerAction.MOVE, 0.2f)),
            consumed(
                RemoteMoveEvent(1f, 2f), RemoteMoveEvent(2f, 3f),
                RemoteTextEvent("a"), RemoteTextEvent("bc"),
                pointer(PointerAction.MOVE, 0.1f), pointer(PointerAction.MOVE, 0.2f),
            ),
        )
    }

    /** Basış/bırakış ve tuşlar hiçbir zaman atlanmaz ya da yer değiştirmez. */
    @Test
    fun orderAroundButtonsAndKeysIsKept() {
        val events = arrayOf(
            pointer(PointerAction.MOVE, 0.1f), pointer(PointerAction.DOWN, 0.1f), pointer(PointerAction.MOVE, 0.5f),
            pointer(PointerAction.UP, 0.5f), RemoteTextEvent("a"), RemoteKeyEvent(SpecialKey.BACKSPACE), RemoteTextEvent("b"),
            RemoteTextEvent("\n"), RemoteTextEvent("c"), RemoteTextEvent("\n"), RemoteTextEvent("\n"),
        )
        assertEquals(events.toList(), consumed(*events))
    }

    /** Enjektör 1000 karakterden sonrasını attığı için birleşim bu sınırı aşmaz. */
    @Test
    fun mergedTextStaysWithinInjectorLimit() {
        val parts = consumed(*Array(5) { RemoteTextEvent("x".repeat(400)) }).map { (it as RemoteTextEvent).text.length }
        assertEquals(listOf(800, 800, 400), parts)
    }
}

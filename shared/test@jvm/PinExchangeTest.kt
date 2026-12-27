package org.percin.ultimatelink

import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.percin.ultimatelink.protocol.*
import kotlin.test.*

class PinExchangeTest {
    init {
        TestHome.install()
    }

    private class Outcome(val host: PinExchange.HostResult, val client: PinExchange.ClientResult, val hostReveals: Int, val clientReveals: Int)

    /** İki ucu bellekte bağlar. Host bitince istemciye (gerçekteki gibi) sıradaki mesajı yollar. */
    private fun exchange(
        hostPin: String,
        clientPin: String,
        hostBinding: String = "kanal",
        clientBinding: String = "kanal",
        toHost: (Message) -> Message = { it },
        toClient: (Message) -> Message = { it },
    ): Outcome = runBlocking {
        withTimeout(10_000) {
            val up = Channel<Message>(Channel.UNLIMITED)
            val down = Channel<Message>(Channel.UNLIMITED)
            var hostReveals = 0
            var clientReveals = 0
            val host = async {
                PinExchange(hostBinding, { if (it is PinReveal) hostReveals++; down.send(toClient(it)) }, { up.receiveCatching().getOrNull() })
                    .host(hostPin).also { if (it != PinExchange.HostResult.OK) down.send(PinRequired(1)) }
            }
            val client = PinExchange(clientBinding, { if (it is PinReveal) clientReveals++; up.send(toHost(it)) }, { down.receiveCatching().getOrNull() })
                .client(clientPin)
            up.close()
            Outcome(host.await(), client, hostReveals, clientReveals)
        }
    }

    @Test
    fun samePinSucceedsOnBothSides() {
        val result = exchange("012345", "012345")
        assertEquals(PinExchange.HostResult.OK, result.host)
        assertEquals(PinExchange.ClientResult.Ok, result.client)
    }

    /** Yanlış rakamda host durur ve o turun değerini açmaz: tahmin eden yalnızca bildiği öneki öğrenmiş olur. */
    @Test
    fun wrongDigitStopsAtThatRoundWithoutHostReveal() {
        for (index in 0 until PinExchange.PIN_LENGTH) {
            val wrong = "123456".toCharArray().also { it[index] = '9' }.concatToString()
            val result = exchange("123456", wrong)
            assertEquals(PinExchange.HostResult.WRONG, result.host)
            assertIs<PinRequired>(assertIs<PinExchange.ClientResult.Interrupted>(result.client).message)
            assertEquals(index, result.hostReveals)
            assertEquals(index + 1, result.clientReveals)
        }
    }

    /** Aradaki kişinin iki ayrı kanalı vardır: mesajları olduğu gibi aktarmak işe yaramaz. */
    @Test
    fun differentChannelFails() {
        val result = exchange("123456", "123456", hostBinding = "a", clientBinding = "b")
        assertEquals(PinExchange.HostResult.WRONG, result.host)
        assertEquals(0, result.hostReveals)
    }

    @Test
    fun clientDetectsHostThatDoesNotKnowThePin() {
        val result = exchange("123456", "123456", toClient = { if (it is PinReveal) it.copy(nonce = "0".repeat(64)) else it })
        assertEquals(PinExchange.ClientResult.Mismatch, result.client)
    }

    @Test
    fun outOfOrderOrUnexpectedMessagesAbort() {
        assertEquals(PinExchange.HostResult.ABORTED, exchange("123456", "123456", toHost = { if (it is PinCommit) it.copy(round = 3) else it }).host)
        assertEquals(PinExchange.HostResult.ABORTED, exchange("123456", "123456", toHost = { if (it is PinReveal) Ping() else it }).host)
        assertEquals(PinExchange.HostResult.WRONG, exchange("123456", "123456", toHost = { if (it is PinReveal) it.copy(nonce = "") else it }).host)
    }

    /** Host'un taahhüdünü ve değerini geri yansıtan istemci kabul edilmez (rol taahhüde dahildir). */
    @Test
    fun reflectedMessagesAreRejected() = runBlocking {
        val sent = ArrayDeque<Message>()
        var step = 0
        val result = PinExchange("kanal", { sent.addLast(it) }) {
            if (step++ == 0) PinCommit(0, "0".repeat(64)) else PinReveal(0, "0".repeat(64))
        }.host("123456")
        assertEquals(PinExchange.HostResult.WRONG, result)
        assertTrue(sent.none { it is PinReveal })
    }

    @Test
    fun pinIsUsedOnlyOnce() {
        val used = UsedPins()
        assertTrue(used.claim("123456"))
        assertFalse(used.claim("123456"))
        assertTrue(used.claim("654321"))
    }

    @Test
    fun newPinIsSixDigits() = repeat(200) {
        val pin = PinExchange.newPin()
        assertTrue(pin.length == 6 && pin.all { it in '0'..'9' }, pin)
    }
}

package org.percin.ultimatelink

import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import org.percin.ultimatelink.net.*
import org.percin.ultimatelink.protocol.*
import kotlin.test.*

/**
 * Host tarafını (`AppController.serve`) gerçek soket ve gerçek şifreli kanal üzerinden dener. Yalnızca 127.0.0.1'de boş bir
 * port kullanılır; hiçbir girdi olayı gönderilmez. Görüntüsüz mod AWT Robot gerektirdiğinden ekransız ortamda atlanır.
 */
class HostSessionTest {
    init {
        TestHome.install()
    }

    private val headless = java.awt.GraphicsEnvironment.isHeadless()

    private class Client(val connection: ControlConnection, val hello: Hello, val channel: ChannelCrypto, val id: String) {
        suspend fun request(proof: String? = null) = connection.send(SessionRequest(SessionMode.INPUT_ONLY, trustProof = proof))

        suspend fun enter(pin: String): Message? =
            when (val result = PinExchange(channel.binding, connection::send, connection::receive).client(pin)) {
                is PinExchange.ClientResult.Interrupted -> result.message
                PinExchange.ClientResult.Ok -> connection.receive()
                PinExchange.ClientResult.Mismatch -> fail("Host PIN'i bilmiyor")
            }
    }

    private fun hostTest(trusted: List<TrustedClient> = emptyList(), block: suspend CoroutineScope.(AppController, suspend (String) -> Client) -> Unit) =
        runBlocking {
            TrustStore.saveClients(trusted)
            val controller = AppController()
            val selector = SelectorManager(Dispatchers.IO)
            val server = aSocket(selector).tcp().bind(InetSocketAddress("127.0.0.1", 0))
            val port = (server.localAddress as InetSocketAddress).port
            val accepting = launch(Dispatchers.IO) {
                while (true) {
                    val socket = server.accept()
                    launch { controller.serve(ControlConnection(socket, HOST_MAX_PACKET)) }
                }
            }
            try {
                withTimeout(30_000) {
                    block(controller) { id ->
                        val connection = ControlClient.open(selector, "127.0.0.1", port)
                        connection.send(Hello(DeviceInfo(id, "Test $id")))
                        val hello = assertIs<Hello>(connection.receive())
                        Client(connection, hello, connection.secureAsClient(), id)
                    }
                }
            } finally {
                accepting.cancelAndJoin()
                server.close()
                controller.stop()
                selector.close()
            }
        }

    private fun wrong(pin: String) = (if (pin[0] == '9') '0' else '9') + pin.drop(1)

    @Test
    fun wrongPinChangesThePinAndCorrectOneOpensSession() = hostTest { controller, connect ->
        if (headless) return@hostTest
        val client = connect("a")
        client.request()
        assertIs<PinRequired>(client.connection.receive())
        val request = controller.incoming.filterNotNull().first()
        request.trust.value = TrustChoice.EXPIRES
        val firstPin = request.pin.value
        assertEquals(PinRequired(2), client.enter(wrong(firstPin)))
        assertNotEquals(firstPin, request.pin.value)
        val response = assertIs<SessionResponse>(client.enter(request.pin.value))
        assertTrue(response.accepted, response.reason)
        assertNotNull(response.trustToken)
        assertEquals("a", controller.session.value?.peer?.id)
        // Yeni mesajlar oturumu bozmaz: görüntüsüz modda kalite yok sayılır, basılmamış tuşun bırakılması hiçbir tuşa dokunmaz.
        assertTrue(response.heldKeys)
        assertFalse(response.liveQuality)
        client.connection.send(StreamQualityEvent("high"))
        client.connection.send(StreamQualityEvent("yok"))
        assertTrue(response.liveLatency)
        client.connection.send(LowLatencyEvent(true))
        client.connection.send(RemoteKeyHoldEvent(ShortcutKey.LEFT, down = false))
        client.connection.send(Ping(7))
        assertEquals(Pong(7), client.connection.receive())
        client.connection.send(Bye())
        controller.session.first { it == null }
    }

    /** İki yanlış denemeden sonra geçersiz paketle kaçmak da başarısızlık sayılır. */
    @Test
    fun abortingWithBrokenPacketStillLocksOut() = hostTest { controller, connect ->
        repeat(3) {
            val client = connect("a")
            client.request()
            assertIs<PinRequired>(client.connection.receive())
            repeat(2) { assertIs<PinRequired>(client.enter(wrong(controller.incoming.filterNotNull().first().pin.value))) }
            client.connection.send(RemoteTextEvent("x".repeat(HOST_MAX_PACKET + 1)))
            controller.incoming.first { it == null }
            client.connection.close()
        }
        val client = connect("a")
        client.request()
        val response = assertIs<SessionResponse>(client.connection.receive())
        assertFalse(response.accepted)
        assertTrue("Çok fazla" in response.reason.orEmpty(), response.reason)
    }

    /** Biri PIN girerken güvenilen cihaz bağlanırsa, doğru PIN bile ikinci bir oturum açamaz ve güven kaydı oluşturmaz. */
    @Test
    fun onlyOneSessionOpensWhenRequestsOverlap() {
        val token = PlatformStorage.newToken()
        hostTest(listOf(TrustedClient("b", "B", token, SessionMode.CONTROL, PlatformStorage.nowMillis()))) { controller, connect ->
            if (headless) return@hostTest
            val slow = connect("a")
            slow.request()
            assertIs<PinRequired>(slow.connection.receive())
            val request = controller.incoming.filterNotNull().first()
            request.trust.value = TrustChoice.EXPIRES

            val trusted = connect("b")
            trusted.request(TrustStore.proof(token, trusted.hello.challenge!!, "b", SessionMode.INPUT_ONLY, trusted.channel.binding))
            assertTrue(assertIs<SessionResponse>(trusted.connection.receive()).accepted)

            val response = assertIs<SessionResponse>(slow.enter(request.pin.value))
            assertFalse(response.accepted)
            assertFalse("Test b" in response.reason.orEmpty())
            assertEquals("b", controller.session.value?.peer?.id)
            assertEquals(listOf("b"), controller.trustedClients.value.map { it.id })
        }
    }
}

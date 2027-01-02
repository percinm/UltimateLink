package org.percin.ultimatelink

import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import org.percin.ultimatelink.net.*
import org.percin.ultimatelink.protocol.*
import kotlin.test.*
import kotlin.time.Duration.Companion.seconds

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

    private fun hostTest(
        trusted: List<TrustedClient> = emptyList(),
        block: suspend CoroutineScope.(AppController, suspend (String) -> Client) -> Unit,
    ) =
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

    /** Giriş yapmamış ya da görüntüsüz moddaki cihaz ekran yayını açtıramaz; denemesi oturumu da bozmaz. */
    @Test
    fun screensCannotBeOpenedWithoutAScreenSession() = hostTest { controller, connect ->
        if (headless) return@hostTest
        val client = connect("a")
        suspend fun attack() {
            client.connection.send(OpenScreenEvent(1, HostScreen.displays().first().id))
            client.connection.send(ScreenSignal(1, RtcOffer("v=0")))
            client.connection.send(SelectScreenEvent(ScreenInfo.ALL))
            client.connection.send(Ping(3))
            assertEquals(CloseScreenEvent(1), client.connection.receive())
            assertEquals(Pong(3), client.connection.receive())
        }
        attack()
        client.request()
        assertIs<PinRequired>(client.connection.receive())
        assertTrue(assertIs<SessionResponse>(client.enter(controller.incoming.filterNotNull().first().pin.value)).accepted)
        attack()
        assertNotNull(controller.session.value)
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

    /** Yetersiz düzey, başka kanalın kanıtı ve süresi dolmuş kayıt PIN'i atlatamaz; host da bunlara kanıt vermez. */
    @Test
    fun invalidTrustProofsStillNeedPin() {
        val token = PlatformStorage.newToken()
        val now = PlatformStorage.nowMillis()
        val clients = listOf(
            TrustedClient("izleyen", "İ", token, SessionMode.VIEW, now),
            TrustedClient("eski", "E", token, SessionMode.CONTROL, now - TrustStore.TRUST_TTL_MS - 1_000),
        )
        hostTest(clients) { controller, connect ->
            suspend fun needsPin(id: String, binding: (Client) -> String) {
                val client = connect(id)
                client.request(TrustStore.proof(token, client.hello.challenge!!, id, SessionMode.INPUT_ONLY, binding(client)))
                assertIs<PinRequired>(client.connection.receive())
                client.connection.close()
                controller.incoming.first { it == null }
            }
            needsPin("izleyen") { it.channel.binding }
            needsPin("izleyen") { "baska-kanal" }
            needsPin("eski") { it.channel.binding }
            assertNull(controller.session.value)
        }
    }

    /** Oturumsuz bağlantı Ping'lerle açık tutulamaz: bekleme süresi mesajlarla yenilenmez. */
    @Test
    fun idleConnectionCannotBeKeptAlive() = runBlocking {
        val context = SessionContext(DeviceInfo("host", "Host"), CoroutineScope(Job()))
        val selector = SelectorManager(Dispatchers.IO)
        val server = aSocket(selector).tcp().bind(InetSocketAddress("127.0.0.1", 0))
        try {
            withTimeout(15_000) {
                val client = ControlClient.open(selector, "127.0.0.1", (server.localAddress as InetSocketAddress).port)
                val accepted = ControlConnection(server.accept(), HOST_MAX_PACKET)
                val running = launch(Dispatchers.IO) { HostSession(context, HostApproval(context), accepted, idleTimeout = 2.seconds).run() }
                client.send(Hello(DeviceInfo("a", "A")))
                client.receive()
                client.secureAsClient()
                val pings = launch(Dispatchers.IO) { while (runCatching { client.send(Ping(1)) }.isSuccess) delay(200) }
                while (client.receive() != null) Unit
                pings.cancelAndJoin()
                running.join()
            }
        } finally {
            server.close()
            selector.close()
        }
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
            val accepted = assertIs<SessionResponse>(trusted.connection.receive())
            assertTrue(accepted.accepted)
            // PIN'siz kabul eden host belirteci bildiğini de kanıtlar.
            assertEquals(
                TrustStore.hostProof(token, trusted.hello.challenge!!, "b", SessionMode.INPUT_ONLY, trusted.channel.binding),
                accepted.hostProof,
            )

            val response = assertIs<SessionResponse>(slow.enter(request.pin.value))
            assertFalse(response.accepted)
            assertFalse("Test b" in response.reason.orEmpty())
            assertEquals("b", controller.session.value?.peer?.id)
            assertEquals(listOf("b"), controller.trustedClients.value.map { it.id })
        }
    }
}

package org.percin.ultimatelink

import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import org.percin.ultimatelink.net.*
import org.percin.ultimatelink.protocol.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.*

/** İzleyici tarafını (`AppController.connect`) 127.0.0.1'deki sahte bir host'a karşı, gerçek şifreli kanal üzerinden dener. */
class ViewerSessionTest {
    init {
        TestHome.install()
    }

    private class Host(
        val connection: ControlConnection,
        val channel: ChannelCrypto,
        val request: SessionRequest,
        private val challenge: String,
        private val clientId: String,
    ) {
        /** PIN'siz kabul: [token] belirtecini bildiğini kanıtlayan gerçek host'un yanıtı. */
        fun trusted(token: String) =
            SessionResponse(true, hostProof = TrustStore.hostProof(token, challenge, clientId, request.mode, channel.binding))
        suspend fun askPin(pin: String, attemptsLeft: Int): PinExchange.HostResult {
            connection.send(PinRequired(attemptsLeft))
            return PinExchange(channel.binding, connection::send, connection::receive).host(pin)
        }

        /** Ping gibi araya giren mesajları atlayıp beklenen türdeki ilk mesajı verir. */
        suspend inline fun <reified T : Message> next(): T {
            while (true) (assertNotNull(connection.receive()) as? T)?.let { return it }
        }
    }

    private fun viewerTest(
        id: String,
        mode: SessionMode,
        canControl: Boolean? = true,
        block: suspend CoroutineScope.(AppController, suspend () -> Host) -> Unit,
    ) = runBlocking {
        val controller = AppController()
        val selector = SelectorManager(Dispatchers.IO)
        val server = aSocket(selector).tcp().bind(InetSocketAddress("127.0.0.1", 0))
        try {
            withTimeout(30_000) {
                controller.connect("127.0.0.1", (server.localAddress as InetSocketAddress).port, mode)
                block(controller) {
                    val connection = ControlConnection(server.accept(), HOST_MAX_PACKET)
                    val client = assertIs<Hello>(connection.receive()).device.id
                    val challenge = PlatformStorage.newToken()
                    connection.send(Hello(DeviceInfo(id, "Host $id"), challenge, canControl))
                    val channel = assertNotNull(connection.secureAsHost())
                    Host(connection, channel, assertIs<SessionRequest>(connection.receive()), challenge, client)
                }
            }
        } finally {
            controller.stop()
            server.close()
            selector.close()
        }
    }

    private suspend fun AppController.statusContaining(text: String) = status.first { text in it }

    @Test
    fun retriesPinThenSendsInputInOrder() = viewerTest("pin", SessionMode.INPUT_ONLY) { controller, accept ->
        val host = accept()
        assertFalse(host.request.webrtc)
        val wrong = async { host.askPin("123456", 3) }
        controller.submitPin(controller.pinPrompt.filterNotNull().first(), "923456")
        assertEquals(PinExchange.HostResult.WRONG, wrong.await())
        val right = async { host.askPin("654321", 2) }
        val prompt = controller.pinPrompt.filterNotNull().first { it.attemptsLeft == 2 }
        controller.submitPin(prompt, "654321")
        assertEquals(PinExchange.HostResult.OK, right.await())
        host.connection.send(SessionResponse(true, trustToken = "belirtec", heldKeys = true))

        val session = controller.session.filterNotNull().first()
        assertEquals("pin", session.peer.id)
        assertTrue(session.heldKeys)
        assertEquals("belirtec", TrustStore.hostToken("pin"))
        assertNull(controller.pinPrompt.value)
        controller.statusContaining("oturumu açık")
        controller.sendButton(PointerAction.DOWN)
        controller.sendMove(1f, 2f)
        controller.sendButton(PointerAction.UP)
        assertEquals(RemoteButtonEvent(PointerAction.DOWN), host.next())
        assertEquals(RemoteMoveEvent(1f, 2f), host.next())
        assertEquals(RemoteButtonEvent(PointerAction.UP), host.next())

        host.connection.send(HostNotice("uyarı"))
        controller.hostNotice.first { it == "uyarı" }
        host.connection.send(Bye("bitti"))
        controller.session.first { it == null }
        controller.statusContaining("Oturum sona erdi: bitti")
        assertNull(controller.hostNotice.value)
        assertNull(controller.reconnecting.value)
    }

    @Test
    fun cancellingPinOrRejectionOpensNoSession() {
        viewerTest("iptal", SessionMode.INPUT_ONLY) { controller, accept ->
            val host = accept()
            host.connection.send(PinRequired(3))
            controller.submitPin(controller.pinPrompt.filterNotNull().first(), null)
            controller.statusContaining("PIN girilmedi")
            assertNull(host.connection.receive())
            assertNull(controller.session.value)
        }
        viewerTest("red", SessionMode.VIEW) { controller, accept ->
            accept().connection.send(SessionResponse(false, "olmaz"))
            controller.statusContaining("Host red: olmaz")
            assertNull(controller.session.value)
        }
    }

    /** Kontrol izni olmayan host'a oturum isteği (ve PIN) hiç gitmez. */
    @Test
    fun missingControlPermissionStopsBeforeRequest() = viewerTest("izinsiz", SessionMode.CONTROL, canControl = false) { controller, accept ->
        val attempt = launch { runCatching { accept() } }
        controller.statusContaining("kontrol izni yok")
        assertNull(controller.session.value)
        attempt.cancel()
    }

    /** Kayıtlı cihazın kimliğini kopyalayan ama belirteci bilmeyen host oturum açamaz ve belirteci değiştiremez. */
    @Test
    fun impostorHostIsRejected() {
        val forged = listOf<Host.() -> SessionResponse>(
            { SessionResponse(true, trustToken = "sahte") },
            { trusted("sahte").copy(trustToken = "sahte") },
            { SessionResponse(true, trustToken = "sahte", hostProof = request.trustProof) },
        )
        for (response in forged) {
            TrustStore.saveHostToken("taklit", "gercek")
            viewerTest("taklit", SessionMode.INPUT_ONLY) { controller, accept ->
                val host = accept()
                host.connection.send(host.response())
                controller.statusContaining("kimliğini kanıtlayamadı")
                assertNull(controller.session.value)
                assertEquals("gercek", TrustStore.hostToken("taklit"))
                assertNull(host.connection.receive())
            }
        }
        // Hiç eşleşilmemiş cihaz da PIN sormadan kabul edemez.
        viewerTest("yabanci", SessionMode.INPUT_ONLY) { controller, accept ->
            accept().connection.send(SessionResponse(true, trustToken = "sahte"))
            controller.statusContaining("kimliğini kanıtlayamadı")
            assertNull(controller.session.value)
            assertNull(TrustStore.hostToken("yabanci"))
        }
    }

    @Test
    fun jpegFramesAreAcknowledgedAndQualityChangesAreSent() {
        TrustStore.saveHostToken("kare", "belirtec")
        viewerTest("kare", SessionMode.VIEW) { controller, accept -> checkFramesAndQuality(controller, accept()) }
    }

    private suspend fun checkFramesAndQuality(controller: AppController, host: Host) {
        host.connection.send(host.trusted("belirtec").copy(liveQuality = true, liveLatency = true))
        controller.session.filterNotNull().first()
        val jpeg = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(8, 4, BufferedImage.TYPE_INT_RGB), "jpg", it) }.toByteArray()
        host.connection.send(Frame(5, 8, 4, jpeg))
        assertEquals(FrameAck(5), host.next())
        // İzleme oturumunda girdi gönderilmez; kalite değişikliği gönderilir.
        controller.sendText("gitmemeli")
        val other = StreamQuality.entries.first { it != AppSettings.streamQuality.value }
        AppSettings.setStreamQuality(other)
        assertEquals(StreamQualityEvent(other.id), host.connection.receive().let { if (it is Ping) host.connection.receive() else it })
        val wanted = !AppSettings.lowLatency.value
        AppSettings.setLowLatency(wanted)
        assertEquals(LowLatencyEvent(wanted), host.connection.receive().let { if (it is Ping) host.connection.receive() else it })
        host.connection.send(Ping(9))
        assertEquals(Pong(9), host.next())
        host.connection.send(ScreenListEvent(listOf(ScreenInfo("a", 1920, 1080, primary = true), ScreenInfo("b", 1080, 1920)), "a"))
        assertEquals("a", controller.screens.filterNotNull().first().selected)
        controller.selectScreen("b")
        assertEquals(SelectScreenEvent("b"), host.connection.receive().let { if (it is Ping) host.connection.receive() else it })
        // Ayrı pencereler: diğer ekran için yayın istenir, pencere kapanınca yayın da kapatılır.
        host.connection.send(ScreenListEvent(listOf(ScreenInfo("a", 1920, 1080, primary = true), ScreenInfo("b", 1080, 1920)), "b", separate = true))
        controller.screens.first { it?.separate == true }
        controller.toggleSeparateScreens()
        assertEquals(OpenScreenEvent(1, "a"), host.next())
        controller.closeScreenWindow(controller.screenWindows.first { it.isNotEmpty() }.single())
        assertEquals(CloseScreenEvent(1), host.next())
        assertNull(controller.separateScreens.value)
        controller.toggleSeparateScreens()
        assertEquals(OpenScreenEvent(2, "a"), host.next())
        host.connection.send(Bye("bitti"))
        controller.session.first { it == null }
        controller.screenWindows.first { it.isEmpty() }
        assertNull(controller.frame.value)
        assertNull(controller.screens.value)
    }

    /** Bağlantıyı bu taraf kapatınca bekleyen okuma "kapandı" (`null`) görmeli; iptal sayılırsa oturum sonu işlenmez. */
    @Test
    fun closingLocallyEndsPendingReceive() = viewerTest("yerel", SessionMode.VIEW) { _, accept ->
        val connection = accept().connection
        val pending = CoroutineScope(Dispatchers.IO).async { runCatching { connection.receive() } }
        delay(300)
        connection.close()
        assertEquals(Result.success(null), pending.await())
    }

    /** Bye olmadan kopan ve belirteci kayıtlı oturum kendiliğinden, PIN'siz yeniden kurulur. */
    @Test
    fun lostSessionReconnectsWithStoredToken() = viewerTest("kopan", SessionMode.INPUT_ONLY) { controller, accept ->
        val first = accept()
        assertNull(first.request.trustProof)
        val pin = async { first.askPin("654321", 3) }
        controller.submitPin(controller.pinPrompt.filterNotNull().first(), "654321")
        assertEquals(PinExchange.HostResult.OK, pin.await())
        first.connection.send(SessionResponse(true, trustToken = "belirtec"))
        controller.session.filterNotNull().first()
        first.connection.close()
        assertEquals("Host kopan", controller.reconnecting.filterNotNull().first().deviceName)
        val second = accept()
        assertNotNull(second.request.trustProof)
        second.connection.send(second.trusted("belirtec"))
        controller.session.filterNotNull().first()
        controller.disconnect()
        assertEquals(Bye("Kullanıcı kapattı"), second.next())
        controller.session.first { it == null }
        assertNull(controller.reconnecting.first { it == null })
    }
}

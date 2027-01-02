package org.percin.ultimatelink

import androidx.compose.ui.unit.IntSize
import io.ktor.network.selector.SelectorManager
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.percin.ultimatelink.net.*
import org.percin.ultimatelink.protocol.*
import kotlin.concurrent.Volatile

/** Canlılık denetimi: Ping aralığı ve karşı tarafın sessiz kalabileceği süre. */
private const val HEARTBEAT_INTERVAL_MS = 3_000L
private const val SILENCE_TIMEOUT_MS = 12_000L

/** WebRTC bu sürede bağlanamazsa host'a JPEG akışına dönmesi söylenir. */
internal const val WEBRTC_TIMEOUT_MS = 10_000L

/** Host bildirimi araç çubuğunda gösterilir: uzun metin ekranı kaplamasın. */
private const val MAX_NOTICE = 300

internal enum class ViewerEnd { NOT_CONNECTED, ENDED, LOST }

internal class ViewerOutcome(val end: ViewerEnd, val peer: DeviceInfo?)

/** İzleyici rolünün arayüze yansıyan durumu; oturumlar arasında yaşar. Alanların açıklaması `AppController`'dadır. */
internal class ViewerState {
    val pinPrompt = MutableStateFlow<PinPrompt?>(null)
    val frame = MutableStateFlow<ScreenFrame?>(null)
    val videoSize = MutableStateFlow<IntSize?>(null)
    val hostNotice = MutableStateFlow<String?>(null)
    val screens = MutableStateFlow<ScreenListEvent?>(null)

    /** Ayrı pencereler açıksa kullanıcının kapattığı ekranlar, kapalıysa `null`. Yeniden bağlanınca korunur. */
    val separate = MutableStateFlow<Set<String>?>(null)
    val windows = MutableStateFlow<List<ScreenWindow>>(emptyList())
    val streamInfo = MutableStateFlow("")
    val audioAvailable = MutableStateFlow(false)

    /**
     * Girdiye izinli oturumun giden kuyruğu. Olaylar tek bir tüketiciden sırayla gönderilir; her olay için ayrı
     * coroutine açılsaydı sıra bozulabilirdi (UP, DOWN'dan önce gidebilirdi).
     */
    val inputs = MutableStateFlow<Channel<RemoteInput>?>(null)

    val usedPins = UsedPins()

    @Volatile
    var media: MediaPeer? = null

    /** Kullanıcı bağlantıyı kendisi kesti: kopma sayılmaz, yeniden bağlanılmaz. */
    @Volatile
    var manualDisconnect = false
}

/** Karşı cihaza açılan tek bir bağlantıyı (izleyici tarafı) baştan sona yönetir. Nesne bir kez kullanılır. */
internal class ViewerSession(
    private val context: SessionContext,
    private val state: ViewerState,
    private val selector: SelectorManager,
    private val host: String,
    private val port: Int,
    private val mode: SessionMode,
) {
    private var end = ViewerEnd.NOT_CONNECTED
    private var peer: DeviceInfo? = null
    private var session: ActiveSession? = null

    private var inputs: Channel<RemoteInput>? = null
    private var clipboard: ClipboardLink? = null
    private var signals: Channel<Message>? = null
    private var media: ViewerMedia? = null
    private var windows: ScreenWindows? = null

    /** Host bu bağlantıda PIN'i bildiğini kanıtladı. */
    private var pinVerified = false

    private var sentQuality = StreamQuality.BALANCED
    private var sentLowLatency = false

    /** Yalnızca en son kare çözülür: yavaş cihazda eski kareler birikmez. */
    private val frames = Channel<Frame>(Channel.CONFLATED)

    /** Oturum boyunca çalışan yardımcı işler; oturum bitince hepsi iptal edilir. */
    private val jobs = mutableListOf<Job>()

    suspend fun run(): ViewerOutcome = coroutineScope {
        context.status.value = "$host adresine bağlanılıyor…"
        var connection: ControlConnection? = null
        try {
            ServerLog.add("→ $host:$port bağlanılıyor (${mode.label})")
            val opened = ControlClient.open(selector, host, port)
            connection = opened
            val hello = greet(opened)
            val response = requestSession(opened, hello)
            if (response != null) {
                val active = claim(opened, hello.device, response)
                startJobs(active)
                receiveUntilEnd(active)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            log("HATA ${e::class.simpleName}: ${e.message}")
            // Kullanıcı keserken yarıda kalan gönderim hata değildir.
            context.status.value = if (state.manualDisconnect && session != null) "Oturum sona erdi" else "Bağlantı hatası: ${e.describe()}"
            if (session != null && !state.manualDisconnect) end = ViewerEnd.LOST
        } finally {
            close()
            connection?.close()
        }
        ViewerOutcome(end, peer)
    }

    private fun log(text: String) = ServerLog.add("→ $host: $text")

    /** Hello değişimi: karşıdaki cihazı ve bağlanmaya uygun olduğunu doğrular; değilse nedeniyle hata fırlatır. */
    private suspend fun greet(connection: ControlConnection): Hello {
        log("TCP bağlandı, Hello gönderiliyor")
        connection.send(Hello(context.self))
        var timedOut = false
        val first = withTimeoutOrNull(8_000) { connection.receive() } ?: run { timedOut = true; null }
        val raw = when {
            first is Hello -> first
            first is SessionResponse -> error("Cihaz bağlantıyı reddetti: ${first.reason ?: "bilinmeyen neden"}")
            timedOut -> error("Cihaz yanıt vermedi (8 sn zaman aşımı: bağlantı kuruldu ama karşı uygulama cevap vermedi)")
            else -> error("Cihaz bağlantıyı hemen kapattı (karşı cihazda hata olabilir; orada durum satırına bak)")
        }
        val device = raw.device.sanitizedOrNull() ?: error("Geçersiz cihaz bilgisi")
        peer = device
        log("Hello alındı (${device.name}), anahtar değişimi")
        if (device.protocolVersion != PROTOCOL_VERSION) error("Protokol sürümü uyumsuz")
        if (mode.allowsInput && raw.canControl == false) error(missingControlPermission(device))
        return raw.copy(device = device)
    }

    private fun missingControlPermission(device: DeviceInfo): String {
        val where = when (device.platform) {
            DevicePlatform.ANDROID -> "Ayarlar > Erişilebilirlik > UltimateLink'i açın"
            DevicePlatform.MACOS -> "Sistem Ayarları > Gizlilik ve Güvenlik > Erişilebilirlik'te UltimateLink'i açın"
            else -> "gerekli izni verin"
        }
        return "${device.name} cihazında kontrol izni yok: orada $where, sonra tekrar bağlanın " +
            "(yalnızca izlemek için İzle modunu kullanabilirsiniz)"
    }

    /** Şifreli kanalı kurup oturum ister. Kullanıcı vazgeçtiyse ya da host reddettiyse `null` (neden durum satırındadır). */
    private suspend fun requestSession(connection: ControlConnection, hello: Hello): SessionResponse? {
        val device = hello.device
        // Bundan sonraki her şey AES-GCM ile şifrelidir; kurulamazsa şifresiz devam edilmez.
        val channel = connection.secureAsClient()
        log("güvenli kanal kuruldu, oturum isteniyor")
        val token = TrustStore.hostToken(device.id)
        sentQuality = AppSettings.streamQuality.value
        sentLowLatency = AppSettings.lowLatency.value
        connection.send(
            SessionRequest(
                mode,
                webrtc = mode.streamsScreen && isWebRtcViewerSupported(),
                trustProof = if (token != null && hello.challenge != null) {
                    TrustStore.proof(token, hello.challenge, context.self.id, mode, channel.binding)
                } else {
                    null
                },
                quality = sentQuality.id,
                lowLatency = sentLowLatency,
                hardwareDecoders = if (mode.streamsScreen) hardwareVideoDecoders() else emptyList(),
                screens = mode.streamsScreen,
            ),
        )
        context.status.value = "${device.name} cihazında onay bekleniyor… Güvenlik kodu: ${channel.verificationCode}"
        val response = awaitResponse(connection, device, channel) ?: return null
        if (!response.accepted) {
            context.status.value = "${device.name}: ${response.reason ?: "Reddedildi"}"
            return null
        }
        if (!pinVerified && !provesTrust(response, token, hello, channel)) {
            error(
                "${device.name} kimliğini kanıtlayamadı, bağlanılmadı. İki cihazda da son sürüm kurulu olsun; " +
                    "öyleyse ağda onu taklit eden biri olabilir",
            )
        }
        // Host "hatırla" dediyse verdiği belirteci sakla: sonraki bağlantılar onay sormadan kabul edilir.
        response.trustToken?.let { TrustStore.saveHostToken(device.id, it) }
        return response
    }

    /** PIN sormadan kabul eden host, daha önce verdiği belirteci bildiğini bu kanala özel bir kanıtla göstermelidir. */
    private fun provesTrust(response: SessionResponse, token: String?, hello: Hello, channel: ChannelCrypto): Boolean {
        val expected = TrustStore.hostProof(token ?: return false, hello.challenge ?: return false, context.self.id, mode, channel.binding)
        return response.hostProof?.let { TrustStore.sameToken(it, expected) } == true
    }

    /** Host karar verene kadar bekler, isterse PIN'i sorar. Kullanıcı PIN girmekten vazgeçerse `null`. */
    private suspend fun awaitResponse(connection: ControlConnection, device: DeviceInfo, channel: ChannelCrypto): SessionResponse? {
        var prompts = 0
        var early: Message? = null
        while (true) {
            val reply = early ?: withTimeoutOrNull(120_000) { connection.receive() } ?: error("Onay alınamadı")
            early = null
            if (reply is SessionResponse) return reply
            if (reply !is PinRequired) continue
            if (++prompts > MAX_PIN_ATTEMPTS) error("Karşı cihaz çok fazla PIN istedi")
            val pin = askUser(PinPrompt(device, mode, reply.attemptsLeft, channel.verificationCode))
            if (pin == null) {
                context.status.value = "PIN girilmedi, bağlantı iptal edildi"
                return null
            }
            early = provePin(connection, channel, pin)
        }
    }

    /** Host ekranında PIN görünür; kullanıcı burada girer. */
    private suspend fun askUser(prompt: PinPrompt): String? {
        state.pinPrompt.value = prompt
        context.status.value = "${prompt.host.name} ekranındaki PIN bekleniyor…"
        return try {
            prompt.answer.await()
        } finally {
            state.pinPrompt.update { if (it === prompt) null else it }
        }
    }

    /** PIN'i ağa çıkarmadan kanıtlar (bkz. [PinExchange]). Host akışı yarıda kestiyse gönderdiği mesajı döner. */
    private suspend fun provePin(connection: ControlConnection, channel: ChannelCrypto, pin: String): Message? {
        if (!state.usedPins.claim(pin)) error("Bu PIN daha önce denendi. Yeniden bağlanın ve ekranda görünen yeni PIN'i girin")
        val exchange = PinExchange(channel.binding, connection::send) { withTimeoutOrNull(15_000) { connection.receive() } }
        return when (val result = exchange.client(pin)) {
            PinExchange.ClientResult.Ok -> {
                pinVerified = true
                null
            }
            PinExchange.ClientResult.Mismatch -> error("PIN doğrulanamadı; bağlantıya araya giren biri olabilir")
            is PinExchange.ClientResult.Interrupted -> result.message ?: error("Cihaz bağlantıyı kapattı")
        }
    }

    private suspend fun claim(connection: ControlConnection, device: DeviceInfo, response: SessionResponse): ActiveSession {
        val active = ActiveSession(
            device, mode, SessionRole.VIEWER, connection,
            liveQuality = response.liveQuality,
            heldKeys = response.heldKeys,
            search = response.search,
            liveLatency = response.liveLatency,
        )
        // Oturum duyurulmadan önce: arayüzün göndereceği ilk olay kaybolmasın.
        if (mode.allowsInput) inputs = Channel<RemoteInput>(Channel.UNLIMITED).also { state.inputs.value = it }
        if (!context.claim(active)) {
            runCatching { connection.send(Bye("Cihaz meşgul")) }
            error("Bu cihazda başka bir oturum açık")
        }
        session = active
        end = ViewerEnd.ENDED
        context.status.value = "${device.name} ile ${mode.label} oturumu açık"
        return active
    }

    private fun CoroutineScope.startJobs(active: ActiveSession) {
        val connection = active.connection
        // Bütün yayınların sinyalleşmesi tek kuyruktan, sırayla gider.
        val queue = context.signalQueue(connection)
        signals = queue
        media = ViewerMedia(state, this, queue)
        val extra = ScreenWindows(state, send = { queue.trySend(it) })
        windows = extra
        jobs += launch(Dispatchers.Default) { extra.run() }
        inputs?.let { events ->
            clipboard = ClipboardLink(context.scope) { text -> events.trySend(ClipboardEvent(text)) }.also { it.start() }
            jobs += launch {
                for (event in events) if (!connection.sendOrClose(event)) break
            }
        }
        jobs += launch(Dispatchers.Default) {
            for (frame in frames) showFrame(frame)
        }
        if (active.liveQuality) jobs += launch { reportQualityChanges(connection) }
        if (active.liveLatency) jobs += launch { reportLatencyChanges(connection) }
        // Canlılık: host her Ping'e Pong döner. Uzun süre hiçbir şey gelmezse (Wi-Fi'dan çıkıldı, host kapandı…)
        // bağlantı ölü sayılır, kapatılır ve (ayar açıksa) yeniden bağlanılır.
        jobs += launch {
            do delay(HEARTBEAT_INTERVAL_MS) while (connection.sendOrClose(Ping(PlatformStorage.nowMillis())))
        }
    }

    /** Kalite araç çubuğundan ya da Ayarlar'dan değişince (onay beklenirken değişmiş olabilir) host'a bildirilir. */
    private suspend fun reportQualityChanges(connection: ControlConnection) {
        AppSettings.streamQuality.collect { quality ->
            if (quality == sentQuality) return@collect
            sentQuality = quality
            connection.sendOrClose(StreamQualityEvent(quality.id))
        }
    }

    private suspend fun reportLatencyChanges(connection: ControlConnection) {
        AppSettings.lowLatency.collect { enabled ->
            if (enabled == sentLowLatency) return@collect
            sentLowLatency = enabled
            connection.sendOrClose(LowLatencyEvent(enabled))
        }
    }

    /** Host Bye gönderene ya da bağlantı kopana kadar gelen mesajları işler. */
    private suspend fun receiveUntilEnd(active: ActiveSession) {
        val connection = active.connection
        while (true) {
            when (val message = withTimeoutOrNull(SILENCE_TIMEOUT_MS) { connection.receive() }) {
                is Frame -> {
                    // Alındığı anda onayla: host gidiş-dönüş süresinden kaliteyi ayarlar.
                    frames.trySend(message)
                    connection.send(FrameAck(message.seq))
                }
                is RtcOffer, is RtcIce -> media?.handle(message)
                is HostNotice -> state.hostNotice.value = message.text.take(MAX_NOTICE).ifBlank { null } // Boş metin: sorun geçti.
                is ScreenListEvent -> state.screens.value = message.sanitized()
                is ScreenSignal, is CloseScreenEvent -> windows?.handle(message)
                is ClipboardEvent -> clipboard?.onRemote(message.text)
                is Ping -> connection.send(Pong(message.ts))
                is Bye -> {
                    context.status.value = message.reason?.let { "Oturum sona erdi: $it" } ?: "Oturum sona erdi"
                    // Nedensiz Bye kopma gibi ele alınır.
                    if (message.reason == null) markLost()
                    return
                }
                null -> {
                    context.status.value = "Oturum sona erdi"
                    markLost()
                    return
                }
                else -> Unit
            }
        }
    }

    /** Kullanıcı kendisi kesmediyse oturum koptu sayılır: yeniden bağlanılabilir. */
    private fun markLost() {
        if (!state.manualDisconnect) end = ViewerEnd.LOST
    }

    /** Gelen kareyi çözüp son kare olarak yayınlar. Bozuk kareler atlanır. */
    private fun showFrame(frame: Frame) {
        val image = decodeImage(frame.jpeg) ?: return
        state.videoSize.value = null // JPEG akışı (ya da WebRTC yedeği) aktif: bitmap çizilir.
        state.frame.value = ScreenFrame(image)
        state.streamInfo.value = "#${frame.seq} • ${frame.width}×${frame.height} • ${frame.jpeg.size / 1024} KB"
    }

    private fun close() {
        if (session != null) {
            state.frame.value = null
            state.videoSize.value = null
        }
        state.hostNotice.value = null
        state.screens.value = null
        state.inputs.update { if (it === inputs) null else it }
        inputs?.close()
        clipboard?.stop()
        frames.close()
        jobs.forEach { it.cancel() }
        media?.close()
        signals?.close()
        session?.let { context.release(it) }
    }
}

/** İzleyicinin WebRTC tarafı: ilk teklifte kurulur, kurulamazsa host'a JPEG akışına dönmesini söyler. */
private class ViewerMedia(
    private val state: ViewerState,
    private val scope: CoroutineScope,
    private val queue: Channel<Message>,
) {
    private var peer: MediaPeer? = null
    private var audio: Job? = null
    private var watchdog: Job? = null
    private val connected = MutableStateFlow(false)

    fun handle(message: Message) {
        if (message is RtcOffer) state.streamInfo.value = "WebRTC: teklif alındı, bağlanılıyor…"
        val viewer = peer ?: open()
        if (viewer == null) {
            queue.trySend(RtcFailed("WebRTC başlatılamadı"))
            return
        }
        viewer.handleSignal(message)
        if (watchdog == null) {
            watchdog = scope.launch {
                delay(WEBRTC_TIMEOUT_MS)
                if (!connected.value) queue.trySend(RtcFailed("WebRTC zaman aşımı"))
            }
        }
    }

    private fun open(): MediaPeer? = createMediaViewer(
        onSignal = { queue.trySend(it) },
        onFrame = { frame, info ->
            state.frame.value = frame
            MediaDiagnostics.setInfo(info)
        },
        onNativeVideo = { width, height, info ->
            state.videoSize.value = IntSize(width, height)
            MediaDiagnostics.setInfo(info)
        },
        onState = { current ->
            connected.value = current == MediaState.CONNECTED
            when (current) {
                MediaState.CONNECTED -> state.streamInfo.value = "WebRTC: bağlandı, video bekleniyor…"
                MediaState.FAILED -> {
                    state.streamInfo.value = "WebRTC: bağlantı başarısız"
                    queue.trySend(RtcFailed("WebRTC bağlantısı kurulamadı"))
                }
            }
        },
    )?.also {
        peer = it
        state.media = it
        it.setAudioEnabled(!AppSettings.audioMuted.value)
        audio = scope.launch { it.hasAudio.collect { present -> state.audioAvailable.value = present } }
    }

    fun close() {
        watchdog?.cancel()
        audio?.cancel()
        peer?.close()
        if (state.media === peer) state.media = null
        state.audioAvailable.value = false
    }
}

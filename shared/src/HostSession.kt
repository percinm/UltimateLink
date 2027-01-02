package org.percin.ultimatelink

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import org.percin.ultimatelink.net.*
import org.percin.ultimatelink.protocol.*
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource


/** Bu süre boyunca hiçbir şey gelmezse açık oturum ölü sayılır (izleyici 3 sn'de bir Ping gönderir). */
private const val SILENCE_TIMEOUT_MS = 15_000L

/** Oturum açılmadan önce bağlantının toplam bekleyebileceği süre (PIN girilirken geçen süre sayılmaz). */
private const val IDLE_TIMEOUT_MS = 60_000L

/** Onay bekleyen kare sayısı birkaçı geçmez; fazlası bozuk ya da kötü niyetli izleyicidir. */
private const val ACK_QUEUE_CAPACITY = 64

/** Kimliği doğrulanmamış istemciye de gidebilir: bağlı cihazın adı yazılmaz. */
private const val BUSY_REASON = "Cihaz meşgul: başka bir oturum açık"

/** Bize gelen tek bir TCP bağlantısını (host tarafı) baştan sona yönetir. Nesne bir kez kullanılır. */
internal class HostSession(
    private val context: SessionContext,
    private val approval: HostApproval,
    private val connection: ControlConnection,
    private val idleTimeout: Duration = IDLE_TIMEOUT_MS.milliseconds,
) {
    /** Kabul edilen istek için açılan kaynaklar. [webrtc]: önce WebRTC denenecek. */
    private class Devices(val capturer: ScreenCapturer?, val injector: InputInjector?, val webrtc: Boolean)

    private var session: ActiveSession? = null
    private var devices: Devices? = null

    private val inputs = Channel<RemoteInput>(INPUT_QUEUE_CAPACITY)
    private var inputJob: Job? = null
    private var clipboard: ClipboardLink? = null

    private var screens: ScreenShare? = null
    private var screenJob: Job? = null

    /** İzleyicinin ayrı pencerelerdeki ekranları. */
    private var streams: ScreenStreams? = null

    private var media: MediaPeer? = null
    private var signals: Channel<Message>? = null
    private var jpegJob: Job? = null
    private val acks = Channel<Long>(ACK_QUEUE_CAPACITY, BufferOverflow.DROP_OLDEST)

    private val reportedProblems = MutableStateFlow<Set<String>>(emptySet())

    suspend fun run() {
        try {
            val peer = handshake() ?: return
            var idleLeft = idleTimeout
            while (true) {
                // Oturum açılmadan önce bağlantı boşta tutulamaz: Ping gibi mesajlar bu süreyi yenilemez.
                val waiting = TimeSource.Monotonic.markNow()
                val timeout = if (session == null) idleLeft else SILENCE_TIMEOUT_MS.milliseconds
                val message = withTimeoutOrNull(timeout) { connection.receive() } ?: break
                if (session == null) idleLeft -= waiting.elapsedNow()
                if (!handle(message, peer)) break
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Karşı taraf bağlantıyı düşürdü ya da bozuk mesaj gönderdi: bağlantıyı kapatmak yeterli. Ama sessizce
            // yutmayız: sorun durum satırında görünür (örn. şifreleme/protokol hatası, kimlik bilgisi reddi).
            context.status.value = "Gelen bağlantı işlenemedi: ${e.describe()}"
            log("HATA ${e::class.simpleName}: ${e.message}")
        } finally {
            close()
        }
    }

    private fun log(text: String) = ServerLog.add("${connection.remoteHost}: $text")

    /** Hello değişimi ve şifreli kanal. İstemci geçersizse ya da yalnızca yokluyorsa `null`. */
    private suspend fun handshake(): HandshakePeer? {
        val first = withTimeoutOrNull(10_000) { connection.receive() }
        if (first !is Hello) {
            log("Hello alınamadı (${if (first == null) "sessiz/kapandı" else "beklenmeyen mesaj"})")
            return null
        }
        val device = first.device.sanitizedOrNull()
        if (device == null) {
            log("Hello alındı, cihaz bilgisi geçersiz")
            context.status.value = "Gelen bağlantı reddedildi: geçersiz cihaz bilgisi"
            return null
        }
        log("Hello alındı (${device.name})")
        if (device.protocolVersion != PROTOCOL_VERSION) {
            refuse("Protokol sürümü uyumsuz")
            return null
        }
        val challenge = PlatformStorage.newToken()
        connection.send(Hello(context.self, challenge = challenge, canControl = canControl()))
        log("Hello gönderildi (${connection.sentBytes} bayt), anahtar değişimi bekleniyor")
        val channel = connection.secureAsHost()
        if (channel == null) {
            log("anahtar değişimi gelmedi (tarama/yoklama olabilir)")
            return null
        }
        log("güvenli kanal kuruldu")
        return HandshakePeer(device, challenge, channel)
    }

    /** Kontrol izni eksikse izleyici PIN sormadan önce bilsin (Android: Erişilebilirlik servisi, macOS: izin). */
    private fun canControl(): Boolean? = try {
        PlatformUi.checkControlReady?.invoke() ?: PlatformUi.checkInputPermission?.invoke()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        null
    }

    /** Bağlantı bitmeliyse `false`. */
    private suspend fun handle(message: Message, peer: HandshakePeer): Boolean {
        when (message) {
            is SessionRequest -> return open(message, peer)
            // İzinsiz oturumda kuyruğa bile alınmaz (tüketicisi yoktur); asıl denetim yine applyInput'ta.
            is RemoteInput -> if (session?.mode?.allowsInput == true) inputs.send(message)
            is RtcAnswer, is RtcIce -> media?.handleSignal(message)
            is RtcFailed -> return fallBackToJpeg()
            is StreamQualityEvent -> changeQuality(message)
            is SelectScreenEvent -> screens?.select(message.id)
            is OpenScreenEvent -> streams?.open(message) ?: connection.send(CloseScreenEvent(message.stream))
            is CloseScreenEvent -> streams?.close(message.stream)
            is ScreenSignal -> streams?.handle(message)
            is LowLatencyEvent -> devices?.injector?.setLowLatency(message.enabled)
            is FrameAck -> if (jpegJob != null) acks.trySend(message.seq)
            is Ping -> connection.send(Pong(message.ts))
            is Bye -> return false
            else -> Unit
        }
        return true
    }

    private suspend fun refuse(reason: String) = connection.send(SessionResponse(false, reason))

    /** Oturum isteği. Reddedilen istekten sonra bağlantı açık kalır (`true`); yalnızca medya başlatılamazsa biter. */
    private suspend fun open(request: SessionRequest, peer: HandshakePeer): Boolean {
        val mode = request.mode
        if (context.session.value != null) {
            refuse(BUSY_REASON)
            return true
        }
        context.status.value = "${peer.device.name} bağlantı istiyor…"
        log("oturum isteği (${mode.label})")
        val decision = approval.decide(connection, peer, request)
        // Kimlik doğrulanmadan hiçbir şey başlatılmaz: ekran yakalayıcı, girdi enjektörü ve işletim sistemi
        // izin istemleri yalnızca PIN (ya da kayıtlı güven) başarılıysa devreye girer.
        if (!decision.allowed) {
            runCatching { refuse(decision.reason ?: "Reddedildi") }
            return true
        }
        val ready = openDevices(request) ?: return true
        // PIN beklenirken başka bir oturum açılmış olabilir: yer atomik alınır, alınamazsa hiçbir şey kaydedilmez.
        val active = ActiveSession(peer.device, mode, SessionRole.HOST, connection)
        if (!context.claim(active)) {
            ready.capturer?.close()
            refuse(BUSY_REASON)
            return true
        }
        session = active
        devices = ready
        ready.injector?.setProblemListener { text -> notifyViewer(text) }
        ready.injector?.setLowLatency(request.lowLatency)
        context.status.value = "${peer.device.name} ${mode.label} oturumu açtı"
        connection.send(
            SessionResponse(
                true,
                webrtc = ready.webrtc,
                trustToken = if (decision.trust == TrustChoice.ASK) {
                    null
                } else {
                    approval.remember(peer.device, mode, decision.known, neverExpires = decision.trust == TrustChoice.NEVER)
                },
                liveQuality = ready.webrtc,
                heldKeys = ready.injector?.supportsHeldKeys == true,
                search = ready.injector?.supportsSearch == true,
                liveLatency = ready.injector != null,
                hostProof = decision.known?.let {
                    TrustStore.hostProof(it.token, peer.challenge, peer.device.id, mode, peer.channel.binding)
                },
            ),
        )
        // Medya, SessionResponse gönderildikten SONRA başlar; izleyici ilk mesaj olarak onu bekler.
        if (mode.allowsInput) startInput()
        if (mode == SessionMode.INPUT_ONLY) ready.injector?.enlargePointer()
        // Görüntüsüz modda hiç medya yok: yalnızca girdi mesajları dinlenir.
        return !mode.streamsScreen || startMedia(ready, request)
    }

    /** İstenen yöntem için yakalayıcı ve enjektörü açar; bu cihaz ya da izinleri yetmiyorsa isteği nedeniyle reddedip `null` döner. */
    private suspend fun openDevices(request: SessionRequest): Devices? {
        // Görüntüsüz modda ekran yakalanmaz: yakalayıcı ve WebRTC hiç kurulmaz.
        val streams = request.mode.streamsScreen
        val capturer = if (streams) createScreenCapturer() else null
        val webrtc = streams && request.webrtc && isWebRtcHostSupported() && !AppSettings.compatibleCapture.value
        // JPEG yakalayıcı yoksa (Android) yalnızca WebRTC ile paylaşılabilir.
        if (streams && capturer == null && !webrtc) {
            refuse("Bu cihaz henüz ekran paylaşamıyor")
            return null
        }
        val injector = if (request.mode.allowsInput) createInputInjector() else null
        val problem = if (request.mode.allowsInput) inputProblem(request.mode, injector) else null
        if (problem != null) {
            capturer?.close()
            refuse(problem)
            return null
        }
        return Devices(capturer, injector, webrtc)
    }

    private fun inputProblem(mode: SessionMode, injector: InputInjector?): String? {
        if (injector == null) {
            return "Bu cihaz kontrol edilemiyor (Android'de Ayarlar > Erişilebilirlik > UltimateLink kontrol'ü açın); yalnızca izlenebilir"
        }
        // İşletim sistemi izni eksikse (macOS Erişilebilirlik) sessizce kabul edip hiçbir şey yapmak yerine
        // nedenini söyleyerek reddet; sistem izin penceresi de bu uygulama adına açılır.
        HostPermissions.inputProblem?.invoke()?.let { problem ->
            context.status.value = problem
            return problem
        }
        if (mode == SessionMode.INPUT_ONLY && !injector.supportsTouchpad) {
            return "Bu cihaz görüntüsüz modu (fare ve klavye) desteklemiyor"
        }
        return null
    }

    private fun startInput() {
        clipboard = ClipboardLink(context.scope) { text -> connection.send(ClipboardEvent(text)) }.also { it.start() }
        // Enjeksiyon engelleyicidir (metin yapıştırma ~120 ms): okuma döngüsü ve Ping yanıtları beklemesin.
        inputJob = context.scope.launch(Dispatchers.IO) { consumeInput(inputs) { applyInput(it) } }
    }

    /** Yetki kontrolü host'ta: her olay buradan geçer, yalnızca girdiye izin veren oturumda uygulanır. Hata yutulmaz, bildirilir. */
    private fun applyInput(message: RemoteInput) {
        if (session?.mode?.allowsInput != true) return
        val injector = devices?.injector ?: return
        try {
            when (message) {
                is RemotePointerEvent -> injector.inject(message)
                is RemoteMoveEvent -> injector.moveBy(message.dx, message.dy)
                is RemoteButtonEvent -> injector.button(message.action, message.button)
                is RemoteScrollEvent -> injector.scrollBy(message.amount)
                is RemoteMediaEvent -> injector.pressMedia(message.key)
                is RemoteOpenServiceEvent -> injector.openService(message.service)?.let { notifyViewer(it) }
                is RemoteFocusSearchEvent -> injector.focusSearch()
                is RemoteFullscreenEvent -> injector.fullscreen(message.kind)
                is RemoteTextEvent -> injector.typeText(message.text)
                is RemoteKeyEvent -> injector.pressKey(message.key)
                is RemoteKeyHoldEvent -> injector.holdKey(message.key, message.down, message.shift)
                is ClipboardEvent -> clipboard?.onRemote(message.text)
                is RemoteShortcutEvent ->
                    if (!injector.pressShortcut(message)) notifyViewer("Bu cihaz klavye kısayollarını desteklemiyor")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            notifyViewer("Girdi uygulanamadı: ${e.describe()}")
        }
    }

    /** Sorunu durum satırına yazar ve izleyiciye gönderir (aynı metin bir kez). */
    private fun notifyViewer(text: String) {
        // Girdi kuyruğu ve medya tuşu iş parçacığından da çağrılır: ekleme atomik.
        if (text in reportedProblems.getAndUpdate { it + text }) return
        context.status.value = text
        context.scope.launch { runCatching { connection.send(HostNotice(text)) } }
    }

    /** WebRTC'yi, olmazsa JPEG akışını başlatır. İkisi de olmuyorsa `false`. */
    private suspend fun startMedia(devices: Devices, request: SessionRequest): Boolean {
        // Ekran Kaydı izni yoksa görüntü eksik gelir (yalnızca duvar kâğıdı); izleyici nedenini bilsin.
        HostPermissions.screenProblem?.invoke()?.let { text ->
            context.status.value = text
            runCatching { connection.send(HostNotice(text)) }
        }
        val queue = context.signalQueue(connection)
        signals = queue
        val available = createHostScreens() // Yakalama açılmadan: seçim ana ekrandan başlar.
        if (devices.webrtc) {
            // Görüntü kalitesini izleyici seçer; eski sürümden gelen istekte alan yoktur (Dengeli).
            MediaTuning.quality = StreamQuality.fromId(request.quality) ?: StreamQuality.BALANCED
            MediaTuning.viewerDecoders = request.hardwareDecoders
            media = createMediaHost(
                onSignal = { queue.trySend(it) },
                // JPEG yedeği olmayan host'ta WebRTC kurulamazsa oturumu kapat (izleyici görür).
                onState = { state -> if (state == MediaState.FAILED && devices.capturer == null) connection.close() },
            )
        }
        if (media == null && !startJpeg("Ekran paylaşımı başlatılamadı")) return false
        if (media != null) streams = available?.let { ScreenStreams(it, send = { message -> queue.trySend(message) }) }
        available?.let { watchScreens(it, announce = request.screens) }
        return true
    }

    /** Takılıp çıkarılan ekranları izler; listeyi yalnızca onu tanıyan izleyiciye gönderir ([announce]). */
    private fun watchScreens(available: HostScreens, announce: Boolean) {
        val share = ScreenShare(
            available,
            send = { if (announce) connection.send(it) },
            onChange = { media?.screenChanged() },
            separate = { streams != null },
        )
        screens = share
        screenJob = context.scope.launch(Dispatchers.Default) {
            try {
                share.watch()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                log("ekranlar izlenemedi: ${e.describe()}")
            }
        }
    }

    /** İzleyici WebRTC kuramadı: JPEG akışına dön. */
    private suspend fun fallBackToJpeg(): Boolean {
        streams?.closeAll()
        streams = null
        media?.close()
        media = null
        if (session == null || jpegJob != null) return true
        return startJpeg("WebRTC bağlantısı kurulamadı")
    }

    /** JPEG yedeği yoksa (Android host) izleyici sonsuza dek beklemesin: [failure] ile oturumu bitirir. */
    private suspend fun startJpeg(failure: String): Boolean {
        val capturer = devices?.capturer
        if (capturer == null) {
            connection.send(Bye(failure))
            return false
        }
        jpegJob = context.scope.launch { streamScreen(capturer, connection, acks) }
        return true
    }

    private fun changeQuality(event: StreamQualityEvent) {
        val quality = StreamQuality.fromId(event.quality) ?: return
        if (session?.mode?.streamsScreen != true) return
        MediaTuning.quality = quality
        streams?.applyQuality()
        media?.applyQuality() ?: notifyViewer("Uyumlu (JPEG) akışta kalite ağ hızına göre kendiliğinden ayarlanır")
    }

    private suspend fun close() {
        // Çalışan enjeksiyon bitsin, sonra basılı kalan düğme ve tuşlar bırakılsın; oturum yeri ancak bundan sonra boşalır.
        inputs.cancel()
        inputJob?.let { job ->
            job.cancel()
            withContext(NonCancellable) { withTimeoutOrNull(2_000) { job.join() } }
        }
        devices?.injector?.let { runCatching { it.releaseAll() } }
        clipboard?.stop()
        screenJob?.cancel()
        jpegJob?.cancel()
        streams?.closeAll()
        media?.close()
        signals?.close()
        devices?.capturer?.close()
        session?.let {
            context.release(it)
            context.status.value = "${it.peer.name} oturumu sona erdi"
        }
        connection.close()
    }
}

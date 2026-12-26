package org.percin.ultimatelink

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntSize
import io.ktor.network.selector.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import org.percin.ultimatelink.net.*
import org.percin.ultimatelink.protocol.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Canlılık denetimi: istemci Ping aralığı ile iki tarafın sessizlik zaman aşımları (ms). */
private const val HEARTBEAT_INTERVAL_MS = 3_000L
private const val VIEWER_SILENCE_TIMEOUT_MS = 12_000L
private const val HOST_SILENCE_TIMEOUT_MS = 15_000L

/** Bağlantı kopunca yeniden bağlanma denemeleri arasındaki bekleme süreleri (sn). */
private val RECONNECT_DELAYS_SECONDS = listOf(1, 2, 3, 5, 8, 10, 15)

private enum class ViewerEnd { NOT_CONNECTED, ENDED, LOST }

private class ViewerOutcome(val end: ViewerEnd, val peer: DeviceInfo?)

/** Bir istekte PIN için tanınan deneme sayısı. */
private const val MAX_PIN_ATTEMPTS = 3

/**
 * Uygulamanın ağ tarafındaki tek giriş noktası: keşif + gömülü TCP sunucusu + oturum akışı.
 * Her cihaz hem sunucu hem istemci olarak çalışır.
 *
 * Yaşam döngüsü: [start] / [stop]. [stop]'tan sonra nesne yeniden kullanılamaz.
 */
class AppController {
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.Default)
    private val selector = SelectorManager(Dispatchers.IO)

    val self: DeviceInfo = localDeviceDescriptor().let {
        DeviceInfo(
            id = TrustStore.deviceId(),
            name = AppSettings.deviceName.value.ifBlank { it.name },
            platform = it.platform,
            controlPort = DEFAULT_PORT,
            macs = localMacAddresses(),
        )
    }

    private val discovery = UdpDiscovery(selector, self, DEFAULT_PORT)
    val devices: StateFlow<List<DiscoveredDevice>> = discovery.devices
    val discoveryStats: StateFlow<DiscoveryStats> = discovery.stats

    /** Keşif turu sürüyor mu. */
    val refreshingDevices: StateFlow<Boolean> = discovery.refreshing

    private val _known = MutableStateFlow(KnownDevices.load())

    /**
     * Daha önce görülmüş, uyandırılabilir ama şu an ağda bulunmayan cihazlar. Keşif turu sürerken boş
     * döner (henüz bulunamamış olabilirler).
     */
    val offlineDevices: StateFlow<List<KnownDevice>> = combine(_known, discovery.devices, discovery.refreshing) { known, online, busy ->
        if (busy) emptyList() else known.filter { k -> online.none { it.info.id == k.id } }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Uyandırma paketi gönderme sonucu kısa bir süre durum satırında gösterilir. */
    fun wake(device: KnownDevice) {
        scope.launch {
            val error = WakeOnLan.send(selector, device.macs)
            if (error != null) {
                _status.value = "${device.name} uyandırılamadı: $error"
            } else {
                _status.value = "${device.name} için uyandırma paketi gönderildi. Açılınca listede görünür."
                // Bilgisayarın açılıp ağa katılması zaman alır: birkaç kez yeniden tara.
                repeat(3) {
                    delay(15_000)
                    refreshDevices()
                }
            }
        }
    }

    /** Çevrimdışı listeden unut. */
    fun forgetKnownDevice(id: String) {
        _known.update { list -> list.filterNot { it.id == id }.also { KnownDevices.save(it) } }
    }

    /** Cihaz listesini yeniler (keşif yalnızca açılışta ve burada çalışır). */
    fun refreshDevices() = discovery.refresh()

    private val _status = MutableStateFlow("Başlatılıyor…")
    val status: StateFlow<String> = _status.asStateFlow()

    private val _session = MutableStateFlow<ActiveSession?>(null)
    val session: StateFlow<ActiveSession?> = _session.asStateFlow()

    private val _trusted = MutableStateFlow(TrustStore.loadClients())

    /** Host tarafı: "hatırla" denilmiş, onay sormadan kabul edilen cihazlar. */
    val trustedClients: StateFlow<List<TrustedClient>> = _trusted.asStateFlow()

    private val _pinPrompt = MutableStateFlow<PinPrompt?>(null)
    /** İstemci tarafı: host'un PIN'ini girmeyi bekleyen istek (varsa diyalog açılır). */
    val pinPrompt: StateFlow<PinPrompt?> = _pinPrompt.asStateFlow()

    private val _incoming = MutableStateFlow<IncomingRequest?>(null)
    val incoming: StateFlow<IncomingRequest?> = _incoming.asStateFlow()

    /** İzleyici rolündeyken karşı ekranın son karesi. */
    private val _frame = MutableStateFlow<ImageBitmap?>(null)
    val frame: StateFlow<ImageBitmap?> = _frame.asStateFlow()

    init {
        MediaDiagnostics.onChange = { text ->
            _streamInfo.value = text
            if (_session.value?.role == SessionRole.HOST) _status.value = text
        }
    }

    private val _videoSize = MutableStateFlow<IntSize?>(null)

    /** Yerel video yüzeyi (Android WebRTC) görüntü çiziyorsa karenin boyutu; yoksa `null` ([frame] bitmap'i çizilir). */
    val videoSize: StateFlow<IntSize?> = _videoSize.asStateFlow()

    private val _hostNotice = MutableStateFlow<String?>(null)

    /** İzleyici tarafı: host'un bildirdiği durum (ör. izin eksik, girdi uygulanamadı). Yoksa `null`. */
    val hostNotice: StateFlow<String?> = _hostNotice.asStateFlow()

    private val _streamInfo = MutableStateFlow("")

    /** İzleyici tarafı tanılama: son kare numarası, boyutu ve baytı. */
    val streamInfo: StateFlow<String> = _streamInfo.asStateFlow()

    /**
     * Açık KONTROL oturumunun giden girdi kuyruğu. Olaylar tek bir tüketiciden sırayla gönderilir;
     * her olay için ayrı coroutine açılsaydı sıra bozulabilirdi (UP, DOWN'dan önce gidebilirdi).
     */
    private val _inputs = MutableStateFlow<Channel<Message>?>(null)

    /** İzleyici tarafı: fare olayını host'a gönderir. Oturum yoksa ya da KONTROL modunda değilse yok sayılır. */
    fun sendPointer(event: RemotePointerEvent) {
        _inputs.value?.trySend(event)
    }

    /** İzleyici tarafı: yazılan metni host'a gönderir (KONTROL modunda). */
    fun sendText(text: String) {
        if (text.isNotEmpty()) _inputs.value?.trySend(RemoteTextEvent(text))
    }

    /** İzleyici tarafı: özel bir tuşu host'a gönderir (KONTROL modunda). */
    fun sendKey(key: SpecialKey) {
        _inputs.value?.trySend(RemoteKeyEvent(key))
    }

    /** İzleyici tarafı: düzenleyici tuşlu kısayol (Ctrl+C, Alt+Tab, Win+D ...). */
    fun sendShortcut(shortcut: RemoteShortcutEvent) {
        _inputs.value?.trySend(shortcut)
    }

    /** Görüntüsüz mod: göreli fare hareketi (host ekran pikseli). */
    fun sendMove(dx: Float, dy: Float) {
        if (dx != 0f || dy != 0f) _inputs.value?.trySend(RemoteMoveEvent(dx, dy))
    }

    /** Görüntüsüz mod: imlecin bulunduğu yerde fare düğmesi bas/bırak. */
    fun sendButton(action: PointerAction, button: PointerButton = PointerButton.LEFT) {
        _inputs.value?.trySend(RemoteButtonEvent(action, button))
    }

    /** Görüntüsüz mod: tekerlek (çentik; pozitif = aşağı). */
    fun sendScroll(amount: Float) {
        if (amount != 0f) _inputs.value?.trySend(RemoteScrollEvent(amount))
    }

    /** Medya/ses tuşu gönderir. */
    fun sendMedia(key: MediaKey) {
        _inputs.value?.trySend(RemoteMediaEvent(key))
    }

    /** Host'ta hazır bir hizmeti (Netflix vb.) açar. */
    fun sendService(service: RemoteService) {
        _inputs.value?.trySend(RemoteOpenServiceEvent(service))
    }

    /** Host'ta tam ekran kısayolu gönderir. */
    fun sendFullscreen(kind: FullscreenKind) {
        _inputs.value?.trySend(RemoteFullscreenEvent(kind))
    }

    private var reconnectJob: Job? = null

    @kotlin.concurrent.Volatile
    private var activeViewer: MediaPeer? = null

    private val _audioAvailable = MutableStateFlow(false)

    /** İzleyici: karşıdan ses geliyor mu (hoparlör simgesi buna göre etkin görünür). */
    val audioAvailable: StateFlow<Boolean> = _audioAvailable.asStateFlow()

    /** Hoparlör simgesi: ses kapalı mı. */
    val audioMuted: StateFlow<Boolean> = AppSettings.audioMuted

    fun setAudioMuted(muted: Boolean) {
        AppSettings.setAudioMuted(muted)
        activeViewer?.setAudioEnabled(!muted)
    }

    @kotlin.concurrent.Volatile
    private var manualDisconnect = false

    private val _reconnecting = MutableStateFlow<Reconnecting?>(null)

    /** İstemci tarafı: koptuktan sonra yeniden bağlanma sürüyorsa bilgisi, yoksa `null`. */
    val reconnecting: StateFlow<Reconnecting?> = _reconnecting.asStateFlow()

    private var started = false

    fun start() {
        if (started) return
        started = true
        // Oturum açık olduğu sürece ağı düşük gecikme modunda tut.
        scope.launch {
            _session.collect { PlatformUi.setLowLatencyNetwork(it != null) }
        }
        // MAC adresi duyuran cihazları (uyandırılabilir) hatırla.
        scope.launch {
            discovery.devices.collect { online ->
                val wakeable = online.filter { it.info.macs.isNotEmpty() }
                if (wakeable.isEmpty()) return@collect
                _known.update { list ->
                    val now = PlatformStorage.nowMillis()
                    val updated = wakeable.map {
                        KnownDevice(it.info.id, it.info.name, it.info.platform, it.host, it.info.macs, now)
                    }
                    val merged = (updated + list.filter { k -> updated.none { it.id == k.id } }).take(32)
                    if (merged == list) list else merged.also { KnownDevices.save(it) }
                }
            }
        }
        // Oturum açıkken ve ayar açıkken ekran/sistem uyumasın.
        scope.launch {
            combine(_session, AppSettings.keepAwake) { session, keep -> session != null && keep }
                .distinctUntilChanged()
                .collect { PlatformUi.setKeepAwake(it) }
        }
        scope.launch { guarded("Keşif") { discovery.run() } }
        scope.launch { guarded("Sunucu") { ControlServer(selector, self.controlPort).run { serve(it) } } }
        _status.value = "${self.name} ağda görünür (port ${self.controlPort})"
    }

    fun stop() {
        job.cancel()
        runCatching { selector.close() }
        scope.cancel()
    }

    /** Gelen isteğe kullanıcının cevabı. [remember]: bu cihazı hatırla, sonraki istekleri otomatik kabul et. */
    fun answer(request: IncomingRequest, allow: Boolean, remember: Boolean = false) {
        request.remember = allow && remember
        request.decision.complete(allow)
    }

    /** Host PIN'ini girer ([pin] `null` ise vazgeçilir). */
    fun submitPin(prompt: PinPrompt, pin: String?) {
        prompt.answer.complete(pin)
    }

    /** Güvenilen cihazı listeden çıkarır; bir sonraki isteği yeniden onay ister. */
    fun forgetClient(id: String) {
        val updated = _trusted.value.filterNot { it.id == id }
        _trusted.value = updated
        TrustStore.saveClients(updated)
    }

    fun disconnect() {
        manualDisconnect = true
        val current = _session.value ?: return
        scope.launch {
            runCatching { current.connection.send(Bye("Kullanıcı kapattı")) }
            current.connection.close()
        }
    }

    /** Karşı cihaza bağlanıp [mode] için oturum ister. Oturum beklenmedik şekilde koparsa (ayar açıksa) kendiliğinden yeniden bağlanır. */
    fun connect(host: String, port: Int, mode: SessionMode) {
        reconnectJob?.cancel()
        _reconnecting.value = null
        manualDisconnect = false
        reconnectJob = scope.launch {
            var reconnecting = false
            var attempt = 0
            var peer: DeviceInfo? = null
            while (true) {
                val outcome = runViewerSession(host, port, mode)
                outcome.peer?.let { peer = it }
                when (outcome.end) {
                    ViewerEnd.LOST -> attempt = 0 // bağlıydı, koptu: deneme sayacı sıfırlanır
                    ViewerEnd.NOT_CONNECTED -> if (reconnecting) attempt++ else break
                    ViewerEnd.ENDED -> break
                }
                val known = peer
                // Sessiz yeniden bağlanma yalnızca kayıtlı güven belirteci varsa yapılır; yoksa PIN yeniden sorulurdu.
                if (!AppSettings.autoReconnect.value || manualDisconnect || known == null ||
                    TrustStore.hostToken(known.id) == null
                ) {
                    break
                }
                if (attempt >= RECONNECT_DELAYS_SECONDS.size) {
                    _status.value = "${known.name} cihazına yeniden bağlanılamadı"
                    break
                }
                reconnecting = true
                _reconnecting.value = Reconnecting(known.name, attempt + 1, RECONNECT_DELAYS_SECONDS.size)
                _status.value = "Bağlantı koptu. ${known.name} cihazına yeniden bağlanılıyor (${attempt + 1}/${RECONNECT_DELAYS_SECONDS.size})…"
                delay(RECONNECT_DELAYS_SECONDS[attempt] * 1000L)
                if (manualDisconnect) break
            }
            _reconnecting.value = null
        }
    }

    /** Yeniden bağlanma beklenirken "Vazgeç". */
    fun cancelReconnect() {
        manualDisconnect = true
        reconnectJob?.cancel()
        _reconnecting.value = null
        _status.value = "Yeniden bağlanmaktan vazgeçildi"
    }

    private suspend fun runViewerSession(host: String, port: Int, mode: SessionMode): ViewerOutcome = coroutineScope {
            var end = ViewerEnd.NOT_CONNECTED
            var peerDevice: DeviceInfo? = null
            _status.value = "$host adresine bağlanılıyor…"
            var connection: ControlConnection? = null
            var session: ActiveSession? = null
            var inputs: Channel<Message>? = null
            var sender: Job? = null
            var clip: ClipboardLink? = null
            var decoder: Job? = null
            var mediaViewer: MediaPeer? = null
            var signals: Channel<Message>? = null
            var rtcWatchdog: Job? = null
            var audioJob: Job? = null
            var heartbeat: Job? = null
            var byeReason: String? = null
            val rtcConnected = MutableStateFlow(false)
            // Yalnızca en son kare çözülür: yavaş cihazda eski kareler birikmez.
            val frames = Channel<Frame>(Channel.CONFLATED)
            try {
                ServerLog.add("→ $host:$port bağlanılıyor (${mode.label})")
                val conn = ControlClient.open(selector, host, port)
                connection = conn
                ServerLog.add("→ $host: TCP bağlandı, Hello gönderiliyor")
                conn.send(Hello(self))
                var timedOut = false
                val first = withTimeoutOrNull(8_000) { conn.receive() } ?: run { timedOut = true; null }
                val rawHello = when {
                    first is Hello -> first
                    first is SessionResponse -> error("Cihaz bağlantıyı reddetti: ${first.reason ?: "bilinmeyen neden"}")
                    timedOut -> error("Cihaz yanıt vermedi (8 sn zaman aşımı: bağlantı kuruldu ama karşı uygulama cevap vermedi)")
                    else -> error("Cihaz bağlantıyı hemen kapattı (karşı cihazda hata olabilir; orada durum satırına bak)")
                }
                val hello = rawHello.copy(device = rawHello.device.sanitizedOrNull() ?: error("Geçersiz cihaz bilgisi"))
                peerDevice = hello.device
                ServerLog.add("→ $host: Hello alındı (${hello.device.name}), anahtar değişimi")
                if (hello.device.protocolVersion != PROTOCOL_VERSION) error("Protokol sürümü uyumsuz")
                if (mode.allowsInput && hello.canControl == false) {
                    val where = when (hello.device.platform) {
                        DevicePlatform.ANDROID -> "Ayarlar > Erişilebilirlik > UltimateLink'i açın"
                        DevicePlatform.MACOS -> "Sistem Ayarları > Gizlilik ve Güvenlik > Erişilebilirlik'te UltimateLink'i açın"
                        else -> "gerekli izni verin"
                    }
                    error("${hello.device.name} cihazında kontrol izni yok: orada $where, sonra tekrar bağlanın (yalnızca izlemek için İzle modunu kullanabilirsiniz)")
                }
                // Bundan sonraki her şey AES-GCM ile şifrelidir; kurulamazsa şifresiz devam edilmez.
                val channel = conn.secureAsClient()
                ServerLog.add("→ $host: güvenli kanal kuruldu, oturum isteniyor")

                val savedToken = TrustStore.hostToken(hello.device.id)
                val proof = if (savedToken != null && hello.challenge != null) {
                    TrustStore.proof(savedToken, hello.challenge, self.id, mode, channel.binding)
                } else null
                conn.send(
                    SessionRequest(
                        mode,
                        webrtc = mode.streamsScreen && isWebRtcViewerSupported(),
                        trustProof = proof,
                        quality = AppSettings.streamQuality.value.id,
                    ),
                )
                _status.value = "${hello.device.name} cihazında onay bekleniyor… Güvenlik kodu: ${channel.verificationCode}"
                var pending: SessionResponse? = null
                while (pending == null) {
                    when (val reply = withTimeoutOrNull(120_000) { conn.receive() } ?: error("Onay alınamadı")) {
                        is SessionResponse -> pending = reply
                        is PinRequired -> {
                            // Host ekranında PIN görünür; kullanıcı burada girer. PIN değil, kanala bağlı kanıtı gider.
                            val prompt = PinPrompt(hello.device, mode, reply.attemptsLeft, channel.verificationCode)
                            _pinPrompt.value = prompt
                            _status.value = "${hello.device.name} ekranındaki PIN bekleniyor…"
                            val pin = try {
                                prompt.answer.await()
                            } finally {
                                _pinPrompt.update { if (it === prompt) null else it }
                            }
                            if (pin == null) {
                                _status.value = "PIN girilmedi, bağlantı iptal edildi"
                                return@coroutineScope ViewerOutcome(ViewerEnd.NOT_CONNECTED, peerDevice)
                            }
                            conn.send(PinAnswer(TrustStore.pinProof(pin, channel.binding)))
                        }
                        else -> Unit
                    }
                }
                val response = pending
                if (!response.accepted) {
                    _status.value = "${hello.device.name}: ${response.reason ?: "Reddedildi"}"
                    return@coroutineScope ViewerOutcome(ViewerEnd.NOT_CONNECTED, peerDevice)
                }

                // Host "hatırla" dediyse verdiği belirteci sakla: sonraki bağlantılar onay sormadan kabul edilir.
                response.trustToken?.let { TrustStore.saveHostToken(hello.device.id, it) }

                val active = ActiveSession(hello.device, mode, SessionRole.VIEWER, conn)
                session = active
                end = ViewerEnd.ENDED
                _session.value = active
                _status.value = "${hello.device.name} ile ${mode.label} oturumu açık"

                if (mode.allowsInput) {
                    val queue = Channel<Message>(Channel.UNLIMITED)
                    inputs = queue
                    _inputs.value = queue
                    clip = ClipboardLink(scope) { text -> queue.trySend(ClipboardEvent(text)) }
                    clip?.start()
                    sender = launch {
                        try {
                            for (event in queue) conn.send(event)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            conn.close() // Ana döngü bağlantı kopuşunu görüp oturumu temizler.
                        }
                    }
                }

                decoder = launch(Dispatchers.Default) {
                    for (frame in frames) showFrame(frame)
                }

                // Faz 3'te burada medya (WebRTC) sinyalleşmesi başlayacak.
                // Canlılık: 3 sn'de bir Ping; host Pong döner. Bu sürede hiçbir şey gelmezse (Wi-Fi'dan çıkıldı, host kapandı…)
                // bağlantı ölü sayılır, kapatılır ve (ayar açıksa) yeniden bağlanılır.
                heartbeat = launch {
                    while (true) {
                        delay(HEARTBEAT_INTERVAL_MS)
                        try {
                            conn.send(Ping(PlatformStorage.nowMillis()))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            conn.close()
                            return@launch
                        }
                    }
                }
                while (true) {
                    val received = withTimeoutOrNull(VIEWER_SILENCE_TIMEOUT_MS) { conn.receive() }
                    if (received == null) {
                        _status.value = "Bağlantı yanıt vermiyor, kesildi"
                        break
                    }
                    when (val message = received) {
                        is Frame -> {
                            // Alındığı anda onayla: host gidiş-dönüş süresinden kaliteyi ayarlar.
                            frames.trySend(message)
                            conn.send(FrameAck(message.seq))
                        }
                        is RtcOffer, is RtcIce -> {
                            if (message is RtcOffer) _streamInfo.value = "WebRTC: teklif alındı, bağlanılıyor…"
                            val queue = signals ?: signalQueue(conn).also { signals = it }
                            val viewer = mediaViewer ?: createMediaViewer(
                                onSignal = { queue.trySend(it) },
                                onFrame = { image, info ->
                                    _frame.value = image
                                    MediaDiagnostics.setInfo(info)
                                },
                                onNativeVideo = { width, height, info ->
                                    _videoSize.value = IntSize(width, height)
                                    MediaDiagnostics.setInfo(info)
                                },
                                onState = { state ->
                                    rtcConnected.value = state == MediaState.CONNECTED
                                    _streamInfo.value = when (state) {
                                        MediaState.CONNECTED -> "WebRTC: bağlandı, video bekleniyor…"
                                        MediaState.FAILED -> "WebRTC: bağlantı başarısız"
                                    }
                                    if (state == MediaState.FAILED) queue.trySend(RtcFailed("WebRTC bağlantısı kurulamadı"))
                                },
                            )?.also {
                                mediaViewer = it
                                activeViewer = it
                                it.setAudioEnabled(!AppSettings.audioMuted.value)
                                audioJob = scope.launch { it.hasAudio.collect { present -> _audioAvailable.value = present } }
                            }
                            if (viewer == null) {
                                queue.trySend(RtcFailed("WebRTC başlatılamadı"))
                            } else {
                                viewer.handleSignal(message)
                                if (rtcWatchdog == null) {
                                    // 10 sn içinde bağlanamazsa host'a JPEG akışına dönmesini söyle.
                                    rtcWatchdog = launch {
                                        delay(10_000)
                                        if (!rtcConnected.value) queue.trySend(RtcFailed("WebRTC zaman aşımı"))
                                    }
                                }
                            }
                        }
                        is HostNotice -> _hostNotice.value = message.text
                        is ClipboardEvent -> clip?.onRemote(message.text)
                        is Ping -> conn.send(Pong(message.ts))
                        is Bye -> {
                            byeReason = message.reason
                            break
                        }
                        else -> Unit
                    }
                }
                _status.value = byeReason?.let { "Oturum sona erdi: $it" } ?: "Oturum sona erdi"
                // Bye olmadan kapanma = bağlantı koptu (kullanıcı kendisi kapattıysa değil).
                if (byeReason == null && !manualDisconnect) end = ViewerEnd.LOST
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _status.value = "Bağlantı hatası: ${e.message ?: e::class.simpleName}"
                ServerLog.add("→ $host: HATA ${e::class.simpleName}: ${e.message}")
                if (session != null && !manualDisconnect) end = ViewerEnd.LOST
            } finally {
                if (session != null) {
                    _frame.value = null
                    _videoSize.value = null
                }
                _hostNotice.value = null
                _inputs.update { if (it === inputs) null else it }
                inputs?.close()
                clip?.stop()
                sender?.cancel()
                frames.close()
                decoder?.cancel()
                rtcWatchdog?.cancel()
                audioJob?.cancel()
                heartbeat?.cancel()
                mediaViewer?.close()
                if (activeViewer === mediaViewer) activeViewer = null
                _audioAvailable.value = false
                signals?.close()
                session?.let { clearSession(it) }
                connection?.close()
            }
            ViewerOutcome(end, peerDevice)
    }

    /** Bize gelen bir TCP bağlantısını (host tarafı) yönetir. */
    private suspend fun serve(connection: ControlConnection) {
        var session: ActiveSession? = null
        var streamJob: Job? = null
        var injector: InputInjector? = null
        var hostClip: ClipboardLink? = null
        var capturer: ScreenCapturer? = null
        var mediaHost: MediaPeer? = null
        var signals: Channel<Message>? = null
        val acks = Channel<Long>(Channel.UNLIMITED)
        val reportedProblems = mutableSetOf<String>()

        // Host tarafı sorun bildirimi: durum satırına yazılır ve izleyiciye gönderilir (aynı metin bir kez).
        fun notifyViewer(text: String) {
            if (!reportedProblems.add(text)) return
            _status.value = text
            scope.launch { runCatching { connection.send(HostNotice(text)) } }
        }

        // Girdi uygulanırken oluşan hata artık yutulmaz.
        fun applyInput(block: () -> Unit) {
            if (session?.mode?.allowsInput != true) return
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                notifyViewer("Girdi uygulanamadı: ${e.message ?: e::class.simpleName}")
            }
        }
        try {
            val firstMessage = withTimeoutOrNull(10_000) { connection.receive() }
            val rawHello = firstMessage as? Hello ?: run {
                ServerLog.add("${connection.remoteHost}: Hello alınamadı (${if (firstMessage == null) "sessiz/kapandı" else "beklenmeyen mesaj"})")
                return
            }
            ServerLog.add("${connection.remoteHost}: Hello alındı (${rawHello.device.name})")
            val peerDevice = rawHello.device.sanitizedOrNull() ?: run {
                _status.value = "Gelen bağlantı reddedildi: geçersiz cihaz bilgisi (${rawHello.device.name.take(40)})"
                return
            }
            val hello = rawHello.copy(device = peerDevice)
            if (hello.device.protocolVersion != PROTOCOL_VERSION) {
                connection.send(SessionResponse(false, "Protokol sürümü uyumsuz"))
                return
            }
            val challenge = PlatformStorage.newToken()
            // Kontrol izni eksikse izleyici PIN sormadan önce bilsin (Android: Erişilebilirlik servisi, macOS: izin).
            val canControl = try {
                PlatformUi.checkControlReady?.invoke() ?: PlatformUi.checkInputPermission?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                null
            }
            connection.send(Hello(self, challenge = challenge, canControl = canControl))
            ServerLog.add("${connection.remoteHost}: Hello gönderildi (${connection.sentBytes} bayt), anahtar değişimi bekleniyor")
            val channel = connection.secureAsHost() ?: run {
                ServerLog.add("${connection.remoteHost}: anahtar değişimi gelmedi (tarama/yoklama olabilir)")
                return
            }
            ServerLog.add("${connection.remoteHost}: güvenli kanal kuruldu")

            while (true) {
                // Oturum açılmadan önce bağlantı boşta tutulamaz: 60 sn sessizlik bağlantıyı kapatır.
                val next = withTimeoutOrNull(if (session == null) 60_000L else HOST_SILENCE_TIMEOUT_MS) { connection.receive() }
                when (val message = next ?: break) {
                    is SessionRequest -> {
                        if (_session.value != null) {
                            connection.send(SessionResponse(false, "Cihaz meşgul: ${_session.value?.peer?.name ?: "başka bir oturum"} bağlı"))
                            continue
                        }
                        _status.value = "${peerDevice.name} bağlantı istiyor…"
                        ServerLog.add("${connection.remoteHost}: oturum isteği (${message.mode.label})")
                        // Kayıtlı güven: geçerli kanıt + kayıtlı düzey istenen yöntemi kapsıyorsa PIN'siz, izinsiz kabul.
                        val nowMs = PlatformStorage.nowMillis()
                        val known = message.trustProof?.let { proof ->
                            _trusted.value.firstOrNull {
                                it.id == hello.device.id &&
                                    TrustStore.isFresh(it, nowMs) &&
                                    TrustStore.sameToken(
                                        TrustStore.proof(it.token, challenge, hello.device.id, message.mode, channel.binding),
                                        proof,
                                    )
                            }
                        }
                        val decision = if (known != null && known.level.covers(message.mode)) {
                            _status.value = "${hello.device.name} güvenilen cihaz (${known.level.label}): PIN'siz kabul edildi"
                            // Son kullanım günde en fazla bir kez yazılır: 90 günlük süre buradan uzar.
                            if (nowMs - known.lastUsed > TrustStore.TOUCH_INTERVAL_MS) {
                                val renewed = _trusted.value.map { if (it.id == known.id) it.copy(lastUsed = nowMs) else it }
                                _trusted.value = renewed
                                TrustStore.saveClients(renewed)
                            }
                            UserDecision(allowed = true, remember = false)
                        } else {
                            askPin(connection, hello.device, message.mode, channel)
                        }
                        // Kimlik doğrulanmadan hiçbir şey başlatılmaz: ekran yakalayıcı, girdi enjektörü ve işletim sistemi
                        // izin istemleri yalnızca PIN (ya da kayıtlı güven) başarılıysa devreye girer.
                        if (!decision.allowed) {
                            runCatching { connection.send(SessionResponse(false, decision.reason ?: "Reddedildi")) }
                            continue
                        }
                        // Görüntüsüz modda ekran yakalanmaz: yakalayıcı ve WebRTC hiç kurulmaz.
                        val streams = message.mode.streamsScreen
                        // JPEG yakalayıcı yoksa (Android) yalnızca WebRTC ile paylaşılabilir.
                        val newCapturer = if (streams) createScreenCapturer() else null
                        val rtcPossible = streams && message.webrtc && isWebRtcHostSupported() && !AppSettings.compatibleCapture.value
                        if (streams && newCapturer == null && !rtcPossible) {
                            connection.send(SessionResponse(false, "Bu cihaz henüz ekran paylaşamıyor"))
                            continue
                        }
                        val newInjector = if (message.mode.allowsInput) createInputInjector() else null
                        if (message.mode.allowsInput && newInjector == null) {
                            newCapturer?.close()
                            connection.send(SessionResponse(false, "Bu cihaz kontrol edilemiyor (Android'de Ayarlar > Erişilebilirlik > UltimateLink kontrol'ü açın); yalnızca izlenebilir"))
                            continue
                        }
                        // İşletim sistemi izni eksikse (macOS Erişilebilirlik) sessizce kabul edip hiçbir şey yapmak yerine
                        // nedenini söyleyerek reddet; sistem izin penceresi de bu uygulama adına açılır.
                        if (message.mode.allowsInput) {
                            val problem = HostPermissions.inputProblem?.invoke()
                            if (problem != null) {
                                newCapturer?.close()
                                _status.value = problem
                                connection.send(SessionResponse(false, problem))
                                continue
                            }
                        }
                        if (message.mode == SessionMode.INPUT_ONLY && !newInjector!!.supportsTouchpad) {
                            newCapturer?.close()
                            connection.send(SessionResponse(false, "Bu cihaz görüntüsüz modu (fare ve klavye) desteklemiyor"))
                            continue
                        }
                        val allowed = true
                        var issuedToken: String? = null
                        if (allowed && decision.remember) {
                            // Düzey yalnızca istenen yönteme (ve altına) verilir; tanınan cihazda mevcut düzeyle birleşir.
                            val token = known?.token ?: PlatformStorage.newToken()
                            val level = if (known != null && known.level.trustRank > message.mode.trustRank) known.level else message.mode
                            val updated = _trusted.value.filterNot { it.id == hello.device.id } +
                                TrustedClient(hello.device.id, hello.device.name, token, level, nowMs)
                            _trusted.value = updated
                            TrustStore.saveClients(updated)
                            issuedToken = token
                        }
                        val useRtc = allowed && rtcPossible
                        if (allowed) {
                            val active = ActiveSession(hello.device, message.mode, SessionRole.HOST, connection)
                            session = active
                            capturer = newCapturer
                            _session.value = active
                            injector = newInjector
                            newInjector?.setProblemListener { text -> notifyViewer(text) }
                            _status.value = "${hello.device.name} ${message.mode.label} oturumu açtı"
                        }
                        val response = SessionResponse(
                            allowed,
                            if (allowed) null else (decision.reason ?: "Reddedildi"),
                            webrtc = useRtc,
                            trustToken = issuedToken,
                        )
                        // Host reddederken bağlantıyı kapatmış olabilir; o durumda gönderim hatası beklenen bir sondur.
                        if (allowed) connection.send(response) else runCatching { connection.send(response) }
                        // Medya, SessionResponse gönderildikten SONRA başlar; izleyici ilk mesaj olarak onu bekler.
                        // Görüntüsüz modda hiç medya yok: yalnızca girdi mesajları dinlenir.
                        if (allowed && message.mode.allowsInput) {
                            hostClip = ClipboardLink(scope) { text -> connection.send(ClipboardEvent(text)) }
                            hostClip?.start()
                        }
                        if (allowed && streams) {
                            // Ekran Kaydı izni yoksa görüntü eksik gelir (yalnızca duvar kâğıdı); izleyici nedenini bilsin.
                            HostPermissions.screenProblem?.invoke()?.let { text ->
                                _status.value = text
                                runCatching { connection.send(HostNotice(text)) }
                            }
                            val queue = signalQueue(connection)
                            signals = queue
                            mediaHost = if (useRtc) {
                                // Görüntü kalitesini izleyici seçer; eski sürümden gelen istekte alan yoktur (Dengeli).
                                MediaTuning.quality = StreamQuality.fromId(message.quality) ?: StreamQuality.BALANCED
                                createMediaHost(
                                    onSignal = { queue.trySend(it) },
                                    // JPEG yedeği olmayan host'ta WebRTC kurulamazsa oturumu kapat (izleyici görür).
                                    onState = { state ->
                                        if (state == MediaState.FAILED && newCapturer == null) connection.close()
                                    },
                                )
                            } else {
                                null
                            }
                            // WebRTC yoksa ya da başlatılamadıysa JPEG akışı.
                            if (mediaHost == null) {
                                if (newCapturer != null) {
                                    streamJob = scope.launch { streamScreen(newCapturer, connection, acks) }
                                } else {
                                    connection.send(Bye("Ekran paylaşımı başlatılamadı"))
                                    break
                                }
                            }
                        } else if (!allowed) {
                            newCapturer?.close()
                        }
                    }
                    is RtcAnswer, is RtcIce -> mediaHost?.handleSignal(message)
                    is RtcFailed -> {
                        // İzleyici WebRTC kuramadı: JPEG akışına dön.
                        mediaHost?.close()
                        mediaHost = null
                        val cap = capturer
                        if (session != null && streamJob == null) {
                            if (cap != null) {
                                streamJob = scope.launch { streamScreen(cap, connection, acks) }
                            } else {
                                // JPEG yedeği yok (Android host): izleyici sonsuza dek beklemesin, oturumu bitir.
                                connection.send(Bye("WebRTC bağlantısı kurulamadı"))
                                break
                            }
                        }
                    }
                    // Yetki kontrolü host'ta: yalnızca onaylanmış, girdiye izin veren oturumda uygulanır.
                    is RemotePointerEvent -> applyInput { injector?.inject(message) }
                    is RemoteMoveEvent -> applyInput { injector?.moveBy(message.dx, message.dy) }
                    is RemoteButtonEvent -> applyInput { injector?.button(message.action, message.button) }
                    is RemoteScrollEvent -> applyInput { injector?.scrollBy(message.amount) }
                    is RemoteMediaEvent -> applyInput { injector?.pressMedia(message.key) }
                    is RemoteOpenServiceEvent -> applyInput {
                        injector?.openService(message.service)?.let { notifyViewer(it) }
                    }
                    is RemoteFullscreenEvent -> applyInput { injector?.fullscreen(message.kind) }
                    is RemoteTextEvent -> applyInput { injector?.typeText(message.text) }
                    is RemoteKeyEvent -> applyInput { injector?.pressKey(message.key) }
                    is ClipboardEvent -> applyInput { hostClip?.onRemote(message.text) }
                    is RemoteShortcutEvent -> applyInput {
                        if (injector?.pressShortcut(message) != true) notifyViewer("Bu cihaz klavye kısayollarını desteklemiyor")
                    }
                    is FrameAck -> acks.trySend(message.seq)
                    is Ping -> connection.send(Pong(message.ts))
                    is Bye -> break
                    else -> Unit
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Karşı taraf bağlantıyı düşürdü ya da bozuk mesaj gönderdi: bağlantıyı kapatmak yeterli. Ama sessizce
            // yutmayız: sorun durum satırında görünür (örn. şifreleme/protokol hatası, kimlik bilgisi reddi).
            _status.value = "Gelen bağlantı işlenemedi: ${e.message ?: e::class.simpleName}"
            ServerLog.add("${connection.remoteHost}: HATA ${e::class.simpleName}: ${e.message}")
        } finally {
            hostClip?.stop()
            streamJob?.cancel()
            mediaHost?.close()
            signals?.close()
            capturer?.close()
            session?.let {
                clearSession(it)
                _status.value = "${it.peer.name} oturumu sona erdi"
            }
            connection.close()
        }
    }

    /**
     * Host tarafı: ekranı yakalayıp kare kare gönderir. İptal edilene ya da bağlantı kopana kadar sürer.
     *
     * Üç aşamalı boru hattı: yakalama+kodlama (bu coroutine) → gönderim → ack işleme. Böylece bir
     * kare ağa giderken sonraki yakalanır. Akış denetimi: en fazla [MAX_IN_FLIGHT] kare onaysız
     * uçuşta tutulur; ack süresi uzunsa kalite seviyesi düşer, kısaysa yükselir. Ekran değişmediyse
     * kare gönderilmez; bir süre durağan kalırsa tek bir yüksek kaliteli kare gönderilir.
     */
    private suspend fun streamScreen(capturer: ScreenCapturer, connection: ControlConnection, acks: Channel<Long>) {
        class Sent(val at: TimeMark, val adapt: Boolean)
        class Outgoing(val frame: EncodedFrame, val adapt: Boolean)

        try {
            coroutineScope {
                // Durum, atomik güncellenen akışlarda tutulur: ack ve gönderim ayrı coroutine'lerde çalışır.
                val level = MutableStateFlow(START_LEVEL)
                val sent = MutableStateFlow<Map<Long, Sent>>(emptyMap())
                val ready = Channel<Outgoing>(Channel.CONFLATED) // Her zaman en yeni kare gönderilir.

                // Ack işleme: uçuştaki kareyi düşer, gidiş-dönüş süresine göre seviyeyi ayarlar.
                launch {
                    var fastAcks = 0
                    for (ackSeq in acks) {
                        val entry = sent.value[ackSeq] ?: continue
                        sent.update { it - ackSeq }
                        if (!entry.adapt) continue
                        val rtt = entry.at.elapsedNow()
                        if (rtt > SLOW_RTT) {
                            fastAcks = 0
                            level.update { (it - 1).coerceAtLeast(0) }
                        } else if (rtt < FAST_RTT) {
                            if (++fastAcks >= FAST_ACKS_TO_RAISE) {
                                fastAcks = 0
                                level.update { (it + 1).coerceAtMost(QUALITY_LEVELS.lastIndex) }
                            }
                        } else {
                            fastAcks = 0
                        }
                    }
                }

                // Gönderim: numara verir, uçuşa yazar, ikili paket olarak yollar.
                launch {
                    var seq = 0L
                    for (out in ready) {
                        val id = seq++
                        sent.update { it + (id to Sent(TimeSource.Monotonic.markNow(), out.adapt)) }
                        connection.send(Frame(id, out.frame.width, out.frame.height, out.frame.jpeg))
                    }
                }

                var idleSince: TimeMark? = null
                var refined = false
                while (true) {
                    val started = TimeSource.Monotonic.markNow()

                    // Pencere doluysa bir ack bekle. Hiç gelmezse (ack göndermeyen izleyici) pencereyi sıfırla.
                    if (sent.value.size >= MAX_IN_FLIGHT) {
                        withTimeoutOrNull(1_500) { sent.first { it.size < MAX_IN_FLIGHT } }
                            ?: sent.update { emptyMap() }
                        continue
                    }

                    val current = QUALITY_LEVELS[level.value]
                    val frame = capturer.capture(current.maxWidth, current.quality, force = false)
                    if (frame != null) {
                        idleSince = null
                        refined = false
                        ready.send(Outgoing(frame, adapt = true))
                    } else {
                        val since = idleSince ?: TimeSource.Monotonic.markNow().also { idleSince = it }
                        if (!refined && since.elapsedNow() >= STATIC_REFINE_AFTER) {
                            refined = true
                            capturer.capture(REFINE_LEVEL.maxWidth, REFINE_LEVEL.quality, force = true)
                                ?.let { ready.send(Outgoing(it, adapt = false)) }
                        }
                    }

                    val wait = FRAME_INTERVAL - started.elapsedNow()
                    delay(if (wait > 1.milliseconds) wait else 1.milliseconds)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Yakalama ya da gönderme başarısız: bağlantıyı kapat, serve() döngüsü sonlanıp oturumu temizler.
            connection.close()
        } finally {
            capturer.close()
        }
    }

    /** İzleyici tarafı: gelen kareyi çözüp son kare olarak yayınlar. Bozuk kareler atlanır. */
    private fun showFrame(frame: Frame) {
        val bytes = frame.jpeg
        decodeImage(bytes)?.let {
            _videoSize.value = null // JPEG akışı (ya da WebRTC yedeği) aktif: bitmap çizilir.
            _frame.value = it
            _streamInfo.value = "#${frame.seq} • ${frame.width}×${frame.height} • ${bytes.size / 1024} KB"
        }
    }

    private suspend fun askPin(
        connection: ControlConnection,
        peer: DeviceInfo,
        mode: SessionMode,
        channel: ChannelCrypto,
    ): UserDecision {
        val address = connection.remoteHost
        if (pinLockout.isLockedOut(address)) {
            return UserDecision(false, false, "Çok fazla başarısız deneme. 5 dakika sonra tekrar deneyin")
        }
        // PIN, platformun güvenli rastgele UUID'lerinden türetilir (kotlin.random güvenli değildir).
        val seed = Hmac.sha256(PlatformStorage.newToken().encodeToByteArray())
        var number = 0L
        for (i in 0 until 4) number = (number shl 8) or (seed[i].toLong() and 0xff)
        val pin = (number % 1_000_000L).toString().padStart(6, '0')

        val request = IncomingRequest(peer, mode, channel.verificationCode, pin, address)
        // Tek bekleyen istek: yenisi gelince eskisinin penceresini ezmez, meşgul diye reddedilir.
        if (_incoming.compareAndSet(null, request)) PlatformUi.notifyIncomingRequest?.invoke(peer.name)
        if (_incoming.value !== request) {
            return UserDecision(false, false, "Başka bir bağlantı isteği yanıt bekliyor, biraz sonra tekrar deneyin")
        }
        var allowed = false
        var reason: String? = null
        try {
            connection.send(PinRequired(MAX_PIN_ATTEMPTS))
            coroutineScope {
                // Host "Reddet" derse bekleyen okuma bağlantı kapanarak çözülür.
                val watcher = launch {
                    if (!request.decision.await()) {
                        runCatching { connection.send(SessionResponse(false, "Reddedildi")) }
                        connection.close()
                    }
                }
                val result = withTimeoutOrNull(90_000) {
                    var left = MAX_PIN_ATTEMPTS
                    var ok = false
                    while (left > 0 && !ok) {
                        val answer = connection.receive() ?: break
                        if (answer !is PinAnswer) continue
                        ok = TrustStore.sameToken(TrustStore.pinProof(pin, channel.binding), answer.proof)
                        if (!ok) {
                            left--
                            if (left > 0) connection.send(PinRequired(left))
                        }
                    }
                    if (!ok && left == 0) reason = "PIN yanlış"
                    ok
                }
                allowed = result == true
                if (result == null) reason = "PIN zamanında girilmedi"
                watcher.cancel()
            }
        } finally {
            _incoming.update { if (it === request) null else it }
        }
        if (allowed) pinLockout.clear(address) else pinLockout.recordFailure(address)
        return UserDecision(allowed, request.remember, reason)
    }

    private val pinLockout = PinLockout()

    /** Sinyalleşme mesajlarını sırayla gönderen kuyruk (teklif ICE adaylarından önce gitmeli). Kapatılınca biter. */
    private fun signalQueue(connection: ControlConnection): Channel<Message> {
        val queue = Channel<Message>(Channel.UNLIMITED)
        scope.launch {
            for (message in queue) runCatching { connection.send(message) }
        }
        return queue
    }

    private fun clearSession(session: ActiveSession) {
        _session.update { if (it === session) null else it }
    }

    private suspend fun guarded(label: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            _status.value = "$label başlatılamadı: ${e.message ?: e::class.simpleName}"
        }
    }
}

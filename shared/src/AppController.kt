package org.percin.ultimatelink

import androidx.compose.ui.unit.IntSize
import io.ktor.network.selector.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.percin.ultimatelink.net.*
import org.percin.ultimatelink.protocol.*

/** Bağlantı kopunca yeniden bağlanma denemeleri arasındaki bekleme süreleri (sn). */
private val RECONNECT_DELAYS_SECONDS = listOf(1, 2, 3, 5, 8, 10, 15)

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

    private val context = SessionContext(self, scope)
    private val approval = HostApproval(context)
    private val viewer = ViewerState()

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
            val error = WakeOnLan.send(selector, device.macs, device.host)
            if (error != null) {
                context.status.value = "${device.name} uyandırılamadı: $error"
            } else {
                context.status.value = "${device.name} için uyandırma paketi gönderildi. Açılınca listede görünür."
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

    val status: StateFlow<String> = context.status.asStateFlow()
    val session: StateFlow<ActiveSession?> = context.session.asStateFlow()

    /** Host tarafı: "hatırla" denilmiş, onay sormadan kabul edilen cihazlar. */
    val trustedClients: StateFlow<List<TrustedClient>> = approval.trusted

    /** İstemci tarafı: host'un PIN'ini girmeyi bekleyen istek (varsa diyalog açılır). */
    val pinPrompt: StateFlow<PinPrompt?> = viewer.pinPrompt.asStateFlow()

    /** Host tarafı: PIN'i ekranda duran, sonucu beklenen istek. */
    val incoming: StateFlow<IncomingRequest?> = approval.incoming

    /** İzleyici rolündeyken karşı ekranın son karesi. */
    val frame: StateFlow<ScreenFrame?> = viewer.frame.asStateFlow()

    init {
        MediaDiagnostics.onChange = { text ->
            viewer.streamInfo.value = text
            if (context.session.value?.role == SessionRole.HOST) context.status.value = text
        }
    }

    /** Yerel video yüzeyi (Android WebRTC) görüntü çiziyorsa karenin boyutu; yoksa `null` ([frame] bitmap'i çizilir). */
    val videoSize: StateFlow<IntSize?> = viewer.videoSize.asStateFlow()

    /** İzleyici tarafı: host'un bildirdiği durum (ör. izin eksik, girdi uygulanamadı). Yoksa `null`. */
    val hostNotice: StateFlow<String?> = viewer.hostNotice.asStateFlow()

    /** İzleyici tarafı: host'un ekranları ve paylaşılanı. Host bildirmediyse (Android ya da eski sürüm) `null`. */
    val screens: StateFlow<ScreenListEvent?> = viewer.screens.asStateFlow()

    /** İzleyici tarafı: host bu ekranı paylaşsın ([ScreenInfo.id] ya da [ScreenInfo.ALL]). */
    fun selectScreen(id: String) {
        val current = context.session.value?.takeIf { it.role == SessionRole.VIEWER } ?: return
        if (viewer.screens.value == null) return
        if (id == ScreenInfo.ALL) closeScreenWindows()
        scope.launch { current.connection.sendOrClose(SelectScreenEvent(id)) }
    }

    /** İzleyici tarafı: ana penceredekinin dışındaki ekranların pencereleri. */
    val screenWindows: StateFlow<List<ScreenWindow>> = viewer.windows.asStateFlow()

    /** Ayrı pencereler açıksa kullanıcının kapattığı ekranlar, kapalıysa `null`. */
    val separateScreens: StateFlow<Set<String>?> = viewer.separate.asStateFlow()

    /** Ayrı pencereleri açar (kapatılmış olanları da geri getirir); hepsi zaten açıksa kapatır. */
    fun toggleSeparateScreens() {
        val list = viewer.screens.value?.takeIf { it.separate } ?: return
        if (viewer.separate.value?.isEmpty() == true) return closeScreenWindows()
        if (list.selected == ScreenInfo.ALL) selectScreen(list.screens.firstOrNull()?.id ?: return)
        viewer.separate.value = emptySet()
    }

    /** Kullanıcı ayrı pencerelerden birini kapattı. */
    fun closeScreenWindow(window: ScreenWindow) {
        viewer.hideScreen(window.id)
    }

    fun closeScreenWindows() {
        viewer.separate.value = null
    }

    /** İzleyici tarafı tanılama: son kare numarası, boyutu ve baytı. */
    val streamInfo: StateFlow<String> = viewer.streamInfo.asStateFlow()

    /** İzleyici tarafı: fare olayını host'a gönderir. Oturum yoksa ya da KONTROL modunda değilse yok sayılır. */
    fun sendPointer(event: RemotePointerEvent) {
        viewer.inputs.value?.trySend(event)
    }

    /** İzleyici tarafı: yazılan metni host'a gönderir (KONTROL modunda). */
    fun sendText(text: String) {
        if (text.isNotEmpty()) viewer.inputs.value?.trySend(RemoteTextEvent(text))
    }

    /** İzleyici tarafı: özel bir tuşu host'a gönderir (KONTROL modunda). */
    fun sendKey(key: SpecialKey) {
        viewer.inputs.value?.trySend(RemoteKeyEvent(key))
    }

    /** İzleyici tarafı: fiziksel klavye tuşunun basılması/bırakılması. Yalnızca [ActiveSession.heldKeys] ise çağrılır. */
    fun sendKeyHold(event: RemoteKeyHoldEvent) {
        viewer.inputs.value?.trySend(event)
    }

    /** İzleyici tarafı: düzenleyici tuşlu kısayol (Ctrl+C, Alt+Tab, Win+D ...). */
    fun sendShortcut(shortcut: RemoteShortcutEvent) {
        viewer.inputs.value?.trySend(shortcut)
    }

    /** Görüntüsüz mod: göreli fare hareketi (host ekran pikseli). */
    fun sendMove(dx: Float, dy: Float) {
        if (dx != 0f || dy != 0f) viewer.inputs.value?.trySend(RemoteMoveEvent(dx, dy))
    }

    /** Görüntüsüz mod: imlecin bulunduğu yerde fare düğmesi bas/bırak. */
    fun sendButton(action: PointerAction, button: PointerButton = PointerButton.LEFT) {
        viewer.inputs.value?.trySend(RemoteButtonEvent(action, button))
    }

    /** Görüntüsüz mod: tekerlek (çentik; pozitif = aşağı). */
    fun sendScroll(amount: Float) {
        if (amount != 0f) viewer.inputs.value?.trySend(RemoteScrollEvent(amount))
    }

    /** Medya/ses tuşu gönderir. */
    fun sendMedia(key: MediaKey) {
        viewer.inputs.value?.trySend(RemoteMediaEvent(key))
    }

    /** Host'ta hazır bir hizmeti (Netflix vb.) açar. */
    fun sendService(service: RemoteService) {
        viewer.inputs.value?.trySend(RemoteOpenServiceEvent(service))
    }

    /** İzleyici tarafı: host'ta açık YouTube'un arama kutusuna odaklanır. Yalnızca [ActiveSession.search] ise çağrılır. */
    fun sendFocusSearch() {
        viewer.inputs.value?.trySend(RemoteFocusSearchEvent)
    }

    /** Host'ta tam ekran kısayolu gönderir. */
    fun sendFullscreen(kind: FullscreenKind) {
        viewer.inputs.value?.trySend(RemoteFullscreenEvent(kind))
    }

    private var reconnectJob: Job? = null

    /** İzleyici: karşıdan ses geliyor mu (hoparlör simgesi buna göre etkin görünür). */
    val audioAvailable: StateFlow<Boolean> = viewer.audioAvailable.asStateFlow()

    /** Hoparlör simgesi: ses kapalı mı. */
    val audioMuted: StateFlow<Boolean> = AppSettings.audioMuted

    fun setAudioMuted(muted: Boolean) {
        AppSettings.setAudioMuted(muted)
        viewer.media?.setAudioEnabled(!muted)
    }

    private val _reconnecting = MutableStateFlow<Reconnecting?>(null)

    /** İstemci tarafı: koptuktan sonra yeniden bağlanma sürüyorsa bilgisi, yoksa `null`. */
    val reconnecting: StateFlow<Reconnecting?> = _reconnecting.asStateFlow()

    private var started = false

    fun start() {
        if (started) return
        started = true
        // Oturum açık olduğu sürece ağı düşük gecikme modunda tut.
        scope.launch {
            context.session.collect { PlatformUi.setLowLatencyNetwork(it != null) }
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
            combine(context.session, AppSettings.keepAwake) { session, keep -> session != null && keep }
                .distinctUntilChanged()
                .collect { PlatformUi.setKeepAwake(it) }
        }
        scope.launch { guarded("Keşif") { discovery.run() } }
        scope.launch { guarded("Sunucu") { ControlServer(selector, self.controlPort).run { serve(it) } } }
        context.status.value = "${self.name} ağda görünür (port ${self.controlPort})"
    }

    fun stop() {
        job.cancel()
        runCatching { selector.close() }
        scope.cancel()
    }

    /** Kullanıcı gelen isteği reddetti. (Kabul için ayrı bir düğme yoktur: karşı taraf doğru PIN'i girince kabul edilir.) */
    fun reject(request: IncomingRequest) {
        request.decision.complete(false)
    }

    /** Host PIN'ini girer ([pin] `null` ise vazgeçilir). */
    fun submitPin(prompt: PinPrompt, pin: String?) {
        prompt.answer.complete(pin)
    }

    /** Güvenilen cihazı listeden çıkarır; bir sonraki isteği yeniden onay ister. */
    fun forgetClient(id: String) {
        approval.forget(id)
    }

    /** Güvenilen cihazın 90 gün kullanılmayınca düşmesini kapatır ([enabled]) ya da yeniden açar. */
    fun setClientNeverExpires(id: String, enabled: Boolean) = approval.setNeverExpires(id, enabled)

    fun disconnect() {
        viewer.manualDisconnect = true
        val current = context.session.value ?: return
        scope.launch {
            runCatching { current.connection.send(Bye("Kullanıcı kapattı")) }
            current.connection.close()
        }
    }

    /** Karşı cihaza bağlanıp [mode] için oturum ister. Oturum beklenmedik şekilde koparsa (ayar açıksa) kendiliğinden yeniden bağlanır. */
    fun connect(host: String, port: Int, mode: SessionMode) {
        reconnectJob?.cancel()
        _reconnecting.value = null
        viewer.manualDisconnect = false
        closeScreenWindows()
        reconnectJob = scope.launch {
            var reconnecting = false
            var attempt = 0
            var peer: DeviceInfo? = null
            while (true) {
                val outcome = ViewerSession(context, viewer, selector, host, port, mode).run()
                outcome.peer?.let { peer = it }
                when (outcome.end) {
                    ViewerEnd.LOST -> attempt = 0 // bağlıydı, koptu: deneme sayacı sıfırlanır
                    ViewerEnd.NOT_CONNECTED -> if (reconnecting) attempt++ else break
                    ViewerEnd.ENDED -> break
                }
                val known = peer
                // Sessiz yeniden bağlanma yalnızca kayıtlı güven belirteci varsa yapılır; yoksa PIN yeniden sorulurdu.
                if (!AppSettings.autoReconnect.value || viewer.manualDisconnect || known == null ||
                    TrustStore.hostToken(known.id) == null
                ) {
                    break
                }
                if (attempt >= RECONNECT_DELAYS_SECONDS.size) {
                    context.status.value = "${known.name} cihazına yeniden bağlanılamadı"
                    break
                }
                reconnecting = true
                _reconnecting.value = Reconnecting(known.name, attempt + 1, RECONNECT_DELAYS_SECONDS.size)
                context.status.value = "Bağlantı koptu. ${known.name} cihazına yeniden bağlanılıyor (${attempt + 1}/${RECONNECT_DELAYS_SECONDS.size})…"
                delay(RECONNECT_DELAYS_SECONDS[attempt] * 1000L)
                if (viewer.manualDisconnect) break
            }
            _reconnecting.value = null
        }
    }

    /** Yeniden bağlanma beklenirken "Vazgeç". */
    fun cancelReconnect() {
        viewer.manualDisconnect = true
        reconnectJob?.cancel()
        _reconnecting.value = null
        context.status.value = "Yeniden bağlanmaktan vazgeçildi"
    }

    /** Bize gelen bir TCP bağlantısını (host tarafı) yönetir. */
    internal suspend fun serve(connection: ControlConnection) = HostSession(context, approval, connection).run()

    private suspend fun guarded(label: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            context.status.value = "$label başlatılamadı: ${e.describe()}"
        }
    }
}

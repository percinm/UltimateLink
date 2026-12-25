package org.percin.ultimatelink.net

import io.ktor.network.selector.*
import io.ktor.network.sockets.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.io.Buffer
import kotlinx.io.readByteArray
import org.percin.ultimatelink.LocalNetwork
import org.percin.ultimatelink.localNetworks
import org.percin.ultimatelink.protocol.DeviceInfo
import org.percin.ultimatelink.protocol.Hello
import org.percin.ultimatelink.protocol.ProtocolJson
import org.percin.ultimatelink.protocol.sanitizedOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

data class DiscoveredDevice(
    val info: DeviceInfo,
    val host: String,
    val seen: TimeMark,
    /** true: UDP anonsu değil, TCP alt ağ taramasıyla bulundu. */
    val viaScan: Boolean = false,
)

/** Ekranda gösterilen keşif tanılaması. */
data class DiscoveryStats(
    val networks: List<String> = emptyList(),
    val targets: List<String> = emptyList(),
    val sent: Int = 0,
    val received: Int = 0,
    val ownPackets: Int = 0,
    val scanned: Int = 0,
    val scanFound: Int = 0,
    val lastError: String? = null,
    /** TCP taramasında bağlanılıp da cihaz olarak kabul edilemeyen son adres ve nedeni (örn. "bağlandı ama Hello gelmedi"). */
    val probeIssue: String? = null,
) {
    fun summary(): String = buildString {
        append("Ağlar: ").append(if (networks.isEmpty()) "bulunamadı" else networks.joinToString())
        append("\nUDP gönderilen: ").append(sent)
        append(" • alınan: ").append(received)
        append(" • kendi paketimiz: ").append(ownPackets)
        append("\nTCP tarama: ").append(scanned).append(" adres, ").append(scanFound).append(" cihaz")
        if (probeIssue != null) append("\nTarama sorunu: ").append(probeIssue)
        if (lastError != null) append("\nSon hata: ").append(lastError)
    }
}

/**
 * Yerel ağ keşfi, yalnızca isteyince çalışır: açılışta bir kez ve [refresh] çağrıldığında bir tur.
 * Bir tur iki yöntemi birlikte kullanır, sonra durur (arka planda sürekli yayın/tarama yok):
 *
 * 1. **UDP yayın:** kısa bir [DeviceInfo] anons serisi, her arayüzün kendi yayın adresine
 *    (+ 255.255.255.255); tur boyunca aynı portta gelen anonslar dinlenir.
 * 2. **TCP alt ağ taraması (yedek):** UDP yayını engelleyen ağlarda/güvenlik duvarlarında bile
 *    kontrol portuna bağlanıp Hello alışverişi yaparak cihazları bulur.
 *
 * Tur bitince, o turda görülmeyen cihazlar listeden düşer.

 * Kendi paketlerimiz `id` ile süzülür (kendini keşfetme hatası).
 */
class UdpDiscovery(
    private val selector: SelectorManager,
    private val self: DeviceInfo,
    private val port: Int,
    private val burstGap: Duration = 600.milliseconds,
    private val listenWindow: Duration = 4.seconds,
) {
    private val requests = Channel<Unit>(Channel.CONFLATED)

    /** UDP anonsları yalnızca tur sürerken listeye işlenir. */
    private val collecting = MutableStateFlow(false)

    private val _refreshing = MutableStateFlow(false)

    /** Bir keşif turu sürüyor mu (arayüzdeki yenile düğmesi buna göre döner). */
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    /** Yeni bir tur ister; tur sürüyorsa bittikten sonra bir tane daha çalışır. */
    fun refresh() {
        requests.trySend(Unit)
    }

    private val _devices = MutableStateFlow<List<DiscoveredDevice>>(emptyList())
    val devices: StateFlow<List<DiscoveredDevice>> = _devices.asStateFlow()

    private val _stats = MutableStateFlow(DiscoveryStats())
    val stats: StateFlow<DiscoveryStats> = _stats.asStateFlow()

    /** İptal edilene kadar bekler: ilk turu başlatır, sonra yalnızca [refresh] isteklerini yanıtlar. */
    suspend fun run() {
        val socket = try {
            // Önce bind et, sonra duyur: bind yarışı yüzünden "duyuruldu ama dinlenmiyor" durumunu önler.
            aSocket(selector).udp().bind(InetSocketAddress("0.0.0.0", port)) {
                reuseAddress = true
                broadcast = true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // UDP portu alınamazsa yalnızca TCP taraması devam eder.
            setError("UDP bağlanamadı: ${e.message ?: e::class.simpleName}")
            null
        }
        try {
            requests.trySend(Unit)
            coroutineScope {
                if (socket != null) launch { listenLoop(socket) }
                for (request in requests) round(socket)
            }
        } finally {
            socket?.close()
        }
    }

    private suspend fun round(socket: BoundDatagramSocket?) {
        val start = TimeSource.Monotonic.markNow()
        _refreshing.value = true
        collecting.value = true
        try {
            coroutineScope {
                if (socket != null) launch { announceBurst(socket) }
                launch { scanOnce() }
                launch { delay(listenWindow) }
            }
        } finally {
            collecting.value = false
            // Bu turda görülmeyen cihazlar artık yok sayılır.
            val limit = start.elapsedNow()
            _devices.update { list -> list.filter { it.seen.elapsedNow() <= limit } }
            _refreshing.value = false
        }
    }

    private suspend fun announceBurst(socket: BoundDatagramSocket) {
        val payload = ProtocolJson.encodeToString(DeviceInfo.serializer(), self).encodeToByteArray()
        repeat(BURST) { index ->
            val networks: List<LocalNetwork> = localNetworks().filter { it.address.isNotEmpty() }
            val targets = (networks.flatMap { broadcastTargets(it) } + "255.255.255.255").distinct()
            var sentNow = 0
            var error: String? = null
            for (target in targets) {
                try {
                    val buffer = Buffer()
                    buffer.write(payload)
                    socket.send(Datagram(buffer, InetSocketAddress(target, port)))
                    sentNow++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    error = "$target: ${e.message ?: e::class.simpleName}"
                }
            }
            _stats.update {
                it.copy(
                    networks = networks.map { n -> "${n.address}/${n.prefixLength}" },
                    targets = targets,
                    sent = it.sent + sentNow,
                    // Bazı hedefler başarısız olsa da en az biri gittiyse bunu hata olarak gösterme.
                    lastError = if (sentNow == 0) (error ?: it.lastError) else it.lastError,
                )
            }
            if (index < BURST - 1) delay(burstGap)
        }
    }

    private suspend fun listenLoop(socket: BoundDatagramSocket) {
        while (true) {
            try {
                val datagram = socket.receive()
                val raw = datagram.packet.readByteArray().decodeToString()
                val isReply = raw.startsWith(REPLY_PREFIX)
                val text = if (isReply) raw.removePrefix(REPLY_PREFIX) else raw
                if (!collecting.value) {
                    // Tur yapmayan cihaz da duyuruya yanıt verir: yenileyen cihaz, karşı taraf aynı anda yenilemese de onu görür.
                    // Yanıtlara tekrar yanıt verilmez (sonsuz döngü olmasın) ve gönderen başına yanıtlar sınırlanır.
                    if (!isReply) replyTo(socket, datagram.address, text)
                    continue
                }
                val info = runCatching { ProtocolJson.decodeFromString(DeviceInfo.serializer(), text) }
                    .getOrNull()?.sanitizedOrNull() ?: continue
                if (info.id == self.id) {
                    _stats.update { it.copy(ownPackets = it.ownPackets + 1) }
                    continue
                }
                val rawHost = (datagram.address as? InetSocketAddress)?.hostname ?: continue
                _stats.update { it.copy(received = it.received + 1) }
                upsert(DiscoveredDevice(info, normalizeHost(rawHost), TimeSource.Monotonic.markNow()))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                setError("UDP alma: ${e.message ?: e::class.simpleName}")
                delay(500.milliseconds)
            }
        }
    }

    private val lastReplyAt = HashMap<String, TimeMark>()

    private suspend fun replyTo(socket: BoundDatagramSocket, address: io.ktor.network.sockets.SocketAddress, text: String) {
        try {
            val info = runCatching { ProtocolJson.decodeFromString(DeviceInfo.serializer(), text) }
                .getOrNull()?.sanitizedOrNull() ?: return
            if (info.id == self.id) return
            val key = (address as? InetSocketAddress)?.hostname ?: return
            val last = lastReplyAt[key]
            if (last != null && last.elapsedNow() < 3.seconds) return
            if (lastReplyAt.size > 256) lastReplyAt.clear()
            lastReplyAt[key] = TimeSource.Monotonic.markNow()
            val payload = (REPLY_PREFIX + ProtocolJson.encodeToString(DeviceInfo.serializer(), self)).encodeToByteArray()
            val buffer = Buffer()
            buffer.write(payload)
            socket.send(Datagram(buffer, address))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Yanıt gönderilemezse sessizce geç.
        }
    }

    private suspend fun scanOnce() {
        val networks = localNetworks().filter { it.address.isNotEmpty() }
        val own = networks.map { it.address }.toSet()
        val hosts = networks.flatMap { scanHosts(it) }
            .distinct()
            .filter { it !in own }
            .take(MAX_SCAN_HOSTS)
        if (hosts.isEmpty()) return
        val gate = Semaphore(SCAN_PARALLELISM)
        coroutineScope {
            for (host in hosts) {
                launch { gate.withPermit { probe(host) } }
            }
        }
        _stats.update { it.copy(scanned = it.scanned + hosts.size) }
    }

    /** Adrese kontrol portundan bağlanıp Hello alışverişi yapar; yanıt verirse cihazı listeye ekler. */
    private suspend fun probe(host: String) {
        var connection: ControlConnection? = null
        try {
            val c = ControlClient.open(selector, host, self.controlPort, timeout = 600.milliseconds)
            connection = c
            c.send(Hello(self))
            val reply = withTimeoutOrNull(3.seconds) { c.receive() }
            val hello = reply as? Hello ?: run {
                val why = when {
                    reply == null -> "bağlandı ama 3 sn içinde Hello gelmedi"
                    else -> "bağlandı ama beklenmeyen yanıt geldi"
                }
                _stats.update { it.copy(probeIssue = "$host: $why") }
                return
            }
            val device = hello.device.sanitizedOrNull() ?: run {
                _stats.update { it.copy(probeIssue = "$host: geçersiz cihaz bilgisi") }
                return
            }
            if (device.id == self.id) return
            _stats.update { it.copy(scanFound = it.scanFound + 1) }
            upsert(DiscoveredDevice(device, host, TimeSource.Monotonic.markNow(), viaScan = true))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Bu adreste cihaz yok / port kapalı: beklenen durum.
        } finally {
            connection?.close()
        }
    }

    private fun upsert(device: DiscoveredDevice) {
        _devices.update { list ->
            // Sahte duyurularla liste sınırsız büyümesin: yeni kimlikler dolunca yok sayılır.
            if (list.size >= MAX_DEVICES && list.none { it.info.id == device.info.id }) return@update list
            (list.filterNot { it.info.id == device.info.id } + device).sortedBy { it.info.name.lowercase() }
        }
    }

    private fun setError(message: String) {
        _stats.update { it.copy(lastError = message) }
    }

    private companion object {
        const val REPLY_PREFIX = "R:"
        const val SCAN_PARALLELISM = 48
        const val MAX_SCAN_HOSTS = 1024
        const val MAX_DEVICES = 256
        const val BURST = 3
    }
}

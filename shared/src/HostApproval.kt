package org.percin.ultimatelink

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.percin.ultimatelink.net.ChannelCrypto
import org.percin.ultimatelink.net.ControlConnection
import org.percin.ultimatelink.protocol.*

/** El sıkışmayı bitirmiş, adı temizlenmiş istemci (izni henüz yok). [challenge] bu bağlantı için üretilen, güven kanıtının bağlandığı değerdir. */
internal class HandshakePeer(val device: DeviceInfo, val challenge: String, val channel: ChannelCrypto)

/** Oturum isteğine verilen karar. [known]: kanıtı geçerli kayıt; düzeyi istenen yönteme yetmediyse de doludur. */
internal class Approval(
    val allowed: Boolean,
    val trust: TrustChoice = TrustChoice.ASK,
    val reason: String? = null,
    val known: TrustedClient? = null,
)

/** Host tarafında isteği kimin açabileceğine karar verir: kayıtlı güven kanıtı ya da PIN. Güvenilen cihaz listesini de tutar. */
internal class HostApproval(private val context: SessionContext) {
    private val lockout = PinLockout()

    private val _trusted = MutableStateFlow(TrustStore.loadClients())
    val trusted: StateFlow<List<TrustedClient>> = _trusted.asStateFlow()

    private val _incoming = MutableStateFlow<IncomingRequest?>(null)
    val incoming: StateFlow<IncomingRequest?> = _incoming.asStateFlow()

    /** Kayıtlı güven istenen yöntemi kapsıyorsa PIN'siz kabul eder, yoksa PIN sorar. */
    suspend fun decide(connection: ControlConnection, peer: HandshakePeer, request: SessionRequest): Approval {
        val now = PlatformStorage.nowMillis()
        val known = request.trustProof?.let { findTrusted(peer, request.mode, it, now) }
        if (known == null || !known.level.covers(request.mode)) return askPin(connection, peer, request.mode, known)
        context.status.value = "${peer.device.name} güvenilen cihaz (${known.level.label}): PIN'siz kabul edildi"
        // Son kullanım günde en fazla bir kez yazılır: 90 günlük süre buradan uzar.
        if (now - known.lastUsed > TrustStore.TOUCH_INTERVAL_MS) {
            save(_trusted.value.map { if (it.id == known.id) it.copy(lastUsed = now) else it })
        }
        return Approval(allowed = true, known = known)
    }

    /** Güvenilen cihazı kaydeder (süresi [neverExpires] ise dolmaz) ve istemciye verilecek belirteci döner. */
    fun remember(device: DeviceInfo, mode: SessionMode, known: TrustedClient?, neverExpires: Boolean): String {
        // Düzey yalnızca istenen yönteme (ve altına) verilir; tanınan cihazda mevcut düzeyle birleşir.
        val token = known?.token ?: PlatformStorage.newToken()
        val level = if (known != null && known.level.trustRank > mode.trustRank) known.level else mode
        save(
            _trusted.value.filterNot { it.id == device.id } +
                TrustedClient(device.id, device.name, token, level, PlatformStorage.nowMillis(), neverExpires),
        )
        return token
    }

    fun forget(id: String) = save(_trusted.value.filterNot { it.id == id })

    /** [id] cihazının 90 günlük süresini kapatır ya da açar. Açılınca süre bugünden başlar; kayıt o anda düşmez. */
    fun setNeverExpires(id: String, enabled: Boolean) = save(
        _trusted.value.map {
            if (it.id == id) it.copy(neverExpires = enabled, lastUsed = if (enabled) it.lastUsed else PlatformStorage.nowMillis()) else it
        },
    )

    private fun save(clients: List<TrustedClient>) {
        _trusted.value = clients
        TrustStore.saveClients(clients)
    }

    private fun findTrusted(peer: HandshakePeer, mode: SessionMode, proof: String, now: Long): TrustedClient? =
        _trusted.value.firstOrNull {
            it.id == peer.device.id &&
                TrustStore.isFresh(it, now) &&
                TrustStore.sameToken(TrustStore.proof(it.token, peer.challenge, peer.device.id, mode, peer.channel.binding), proof)
        }

    private suspend fun askPin(connection: ControlConnection, peer: HandshakePeer, mode: SessionMode, known: TrustedClient?): Approval {
        val address = connection.remoteHost
        if (lockout.isLockedOut(address)) {
            return Approval(false, reason = "Çok fazla başarısız deneme. 5 dakika sonra tekrar deneyin")
        }
        val request = IncomingRequest(peer.device, mode, peer.channel.verificationCode, MutableStateFlow(PinExchange.newPin()), address)
        // Tek bekleyen istek: yenisi gelince eskisinin penceresini ezmez, meşgul diye reddedilir.
        if (!_incoming.compareAndSet(null, request) && !takeOver(request)) {
            return Approval(false, reason = "Başka bir bağlantı isteği yanıt bekliyor, biraz sonra tekrar deneyin")
        }
        PlatformUi.notifyIncomingRequest?.invoke(peer.device.name)
        var result: PinExchange.HostResult? = PinExchange.HostResult.ABORTED
        try {
            connection.send(PinRequired(MAX_PIN_ATTEMPTS))
            coroutineScope {
                val watcher = launch { closeIfRejected(connection, request) }
                result = withTimeoutOrNull(90_000) { verifyPin(connection, peer.channel, request) }
                watcher.cancel()
            }
        } finally {
            _incoming.update { if (it === request) null else it }
            // Bozuk paket ya da kopma da (istisna) başarısız sayılır; yoksa kilit bu yolla atlatılabilirdi.
            if (result == PinExchange.HostResult.OK) lockout.clear(address) else lockout.recordFailure(address)
        }
        return Approval(
            allowed = result == PinExchange.HostResult.OK,
            trust = request.trust.value,
            reason = when (result) {
                null -> "PIN zamanında girilmedi"
                PinExchange.HostResult.WRONG -> "PIN yanlış"
                else -> null
            },
            known = known,
        )
    }

    /**
     * PIN ekranını art arda sonuçsuz isteklerle meşgul eden adres, sorunsuz bir adrese yer açar. İlk isteğini yapan ya da
     * PIN'i girmekte olan cihaz bundan etkilenmez.
     */
    private suspend fun takeOver(request: IncomingRequest): Boolean {
        val pending = _incoming.value ?: return _incoming.compareAndSet(null, request)
        if (!lockout.mayReplace(pending.address, request.address)) return false
        pending.decision.complete(false)
        // Süre dolarsa istek hâlâ yerindedir ve aşağıdaki atomik deneme başarısız olur.
        withTimeoutOrNull(2_000) { _incoming.first { it !== pending } }
        return _incoming.compareAndSet(null, request)
    }

    /** Host "Reddet" derse bekleyen okuma bağlantı kapanarak çözülür. */
    private suspend fun closeIfRejected(connection: ControlConnection, request: IncomingRequest) {
        if (request.decision.await()) return
        runCatching { connection.send(SessionResponse(false, "Reddedildi")) }
        connection.close()
    }

    private suspend fun verifyPin(connection: ControlConnection, channel: ChannelCrypto, request: IncomingRequest): PinExchange.HostResult {
        val exchange = PinExchange(channel.binding, connection::send, connection::receive)
        for (left in MAX_PIN_ATTEMPTS - 1 downTo 0) {
            val result = exchange.host(request.pin.value)
            if (result != PinExchange.HostResult.WRONG) return result
            if (left > 0) {
                // Her PIN tek denemeliktir: yanlış denemeden öğrenilen hiçbir şey sonrakinde işe yaramaz.
                request.pin.value = PinExchange.newPin()
                connection.send(PinRequired(left))
            }
        }
        return PinExchange.HostResult.WRONG
    }
}

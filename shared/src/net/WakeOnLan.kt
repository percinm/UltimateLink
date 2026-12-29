package org.percin.ultimatelink.net

import io.ktor.network.selector.*
import io.ktor.network.sockets.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.percin.ultimatelink.LocalNetwork
import org.percin.ultimatelink.describe
import org.percin.ultimatelink.localNetworks

/**
 * Wake-on-LAN: kapalı (uykudaki) bir bilgisayarı ağ kartının MAC adresine gönderilen "sihirli paket" ile uyandırır.
 * Paket: 6 bayt 0xFF + MAC'in 16 kez tekrarı, UDP yayını (port 9 ve 7). Bilgisayarda BIOS/UEFI ve işletim sistemi
 * tarafında WoL açık olmalı; çoğu bilgisayarda yalnızca kablolu bağlantıda çalışır.
 */
internal object WakeOnLan {
    fun magicPacket(mac: String): ByteArray? {
        if (mac.length != 12) return null
        val bytes = ByteArray(6)
        for (i in 0 until 6) {
            bytes[i] = (mac.substring(i * 2, i * 2 + 2).toIntOrNull(16) ?: return null).toByte()
        }
        val packet = ByteArray(6 + 16 * 6)
        for (i in 0 until 6) packet[i] = 0xFF.toByte()
        for (rep in 0 until 16) bytes.copyInto(packet, 6 + rep * 6)
        return packet
    }

    /**
     * Paketin gideceği adresler: cihazın son bilinen adresi ([host]) ve ağ yayınları. Doğrudan gönderim Wi-Fi içindir:
     * uyuyan kart ARP sorusunu kendisi yanıtlar, erişim noktası da tek cihaza giden paketi o alana kadar bekletip
     * yineler; yayın ise tek sefer gönderilir ve kolayca kaçırılır. Yayın, adres değişmişse ya da kart ARP'a yanıt
     * vermiyorsa gerekir.
     */
    internal fun targets(host: String, networks: List<LocalNetwork>): List<String> =
        (listOf(host).filter { parseIpv4(it) != null } + allBroadcastTargets(networks)).distinct()

    /** Verilen MAC adreslerine paket gönderir; en az bir gönderim başarılıysa `null`, değilse hata açıklaması döner. */
    suspend fun send(selector: SelectorManager, macs: List<String>, host: String): String? {
        val packets = macs.mapNotNull { magicPacket(it) }
        if (packets.isEmpty()) return "Geçerli MAC adresi yok"
        val targets = targets(host, localNetworks().filter { it.address.isNotEmpty() })
        var sent = 0
        var error: String? = null
        try {
            val socket = aSocket(selector).udp().bind { broadcast = true }
            try {
                // UDP kayıp olabilir ve uyuyan Wi-Fi kartı ağı aralıklı dinler; paket birkaç saniyeye yayılarak yinelenir.
                repeat(ROUNDS) { round ->
                    for (target in targets) for (port in WOL_PORTS) for (packet in packets) {
                        try {
                            socket.sendBytes(packet, InetSocketAddress(target, port))
                            sent++
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            error = "$target: ${e.describe()}"
                        }
                    }
                    if (round < ROUNDS - 1) delay(ROUND_GAP_MS)
                }
            } finally {
                socket.close()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return e.describe()
        }
        return if (sent > 0) null else (error ?: "Paket gönderilemedi")
    }

    private val WOL_PORTS = listOf(9, 7)
    private const val ROUNDS = 6
    private const val ROUND_GAP_MS = 500L
}

package org.percin.ultimatelink.net

import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.Datagram
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.aSocket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.io.Buffer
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

    /** Verilen MAC adreslerine paket gönderir; en az bir gönderim başarılıysa `null`, değilse hata açıklaması döner. */
    suspend fun send(selector: SelectorManager, macs: List<String>): String? {
        val packets = macs.mapNotNull { magicPacket(it) }
        if (packets.isEmpty()) return "Geçerli MAC adresi yok"
        val targets = (localNetworks().filter { it.address.isNotEmpty() }.flatMap { broadcastTargets(it) } + "255.255.255.255").distinct()
        var sent = 0
        var error: String? = null
        try {
            val socket = aSocket(selector).udp().bind { broadcast = true }
            try {
                // UDP kayıp olabilir; kısa aralıklarla üç kez gönderilir.
                repeat(3) { round ->
                    for (target in targets) for (port in WOL_PORTS) for (packet in packets) {
                        try {
                            val buffer = Buffer()
                            buffer.write(packet)
                            socket.send(Datagram(buffer, InetSocketAddress(target, port)))
                            sent++
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            error = "$target: ${e.message ?: e::class.simpleName}"
                        }
                    }
                    if (round < 2) delay(150)
                }
            } finally {
                socket.close()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return e.message ?: e::class.simpleName
        }
        return if (sent > 0) null else (error ?: "Paket gönderilemedi")
    }

    private val WOL_PORTS = listOf(9, 7)
}

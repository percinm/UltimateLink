package org.percin.ultimatelink.net

import io.ktor.network.sockets.BoundDatagramSocket
import io.ktor.network.sockets.Datagram
import io.ktor.network.sockets.SocketAddress
import kotlinx.io.Buffer
import org.percin.ultimatelink.LocalNetwork

private const val ALL_BITS = 0xFFFFFFFFL

fun parseIpv4(text: String): Long? {
    val parts = text.split('.')
    if (parts.size != 4) return null
    var value = 0L
    for (part in parts) {
        val n = part.toIntOrNull() ?: return null
        if (n !in 0..255) return null
        value = (value shl 8) or n.toLong()
    }
    return value
}

fun formatIpv4(value: Long): String =
    "${(value shr 24) and 255}.${(value shr 16) and 255}.${(value shr 8) and 255}.${value and 255}"

private fun maskOf(prefix: Int): Long = (ALL_BITS shl (32 - prefix)) and ALL_BITS

/** Taramada kullanılacak ön ek: çok geniş ağlar (/16 gibi) /24'e indirilir. */
private fun scanPrefix(network: LocalNetwork): Int =
    if (network.prefixLength in 24..30) network.prefixLength else 24

/**
 * UDP yayın hedefleri: ağın gerçek yönlendirilmiş yayın adresi (ör. 192.168.1.255) ve
 * ağ /24'ten genişse /24 yayın adresi. Sanal adaptörlü (VPN, WSL, Hyper-V) makinelerde
 * 255.255.255.255 yanlış arayüzden çıkabildiği için her arayüze kendi adresinden yayın yaparız.
 */
fun broadcastTargets(network: LocalNetwork): List<String> {
    val ip = parseIpv4(network.address) ?: return emptyList()
    val prefixes = listOf(network.prefixLength, scanPrefix(network)).filter { it in 8..30 }.distinct()
    return prefixes.map { p ->
        val mask = maskOf(p)
        formatIpv4((ip and mask) or (mask.inv() and ALL_BITS))
    }.distinct()
}

/** Tüm ağların yayın hedefleri ve genel yayın adresi. */
internal fun allBroadcastTargets(networks: List<LocalNetwork>): List<String> =
    (networks.flatMap { broadcastTargets(it) } + "255.255.255.255").distinct()

internal suspend fun BoundDatagramSocket.sendBytes(bytes: ByteArray, target: SocketAddress) =
    send(Datagram(Buffer().apply { write(bytes) }, target))

/** Ağdaki taranacak tüm istemci adresleri (kendi adresimiz hariç). */
fun scanHosts(network: LocalNetwork): List<String> {
    val ip = parseIpv4(network.address) ?: return emptyList()
    val prefix = scanPrefix(network)
    val base = ip and maskOf(prefix)
    val count = (1L shl (32 - prefix)) - 2
    val hosts = ArrayList<String>()
    for (i in 1..count) {
        val host = base + i
        if (host != ip) hosts += formatIpv4(host)
    }
    return hosts
}

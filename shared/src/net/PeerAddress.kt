package org.percin.ultimatelink.net

import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.SocketAddress

/**
 * Karşı tarafın IP'sini, **ters DNS sorgusu yapmadan** verir.
 *
 * Ktor'un `InetSocketAddress.hostname` değeri JVM/Android'de `InetAddress.getHostName()` çağırır: adı olmayan bir
 * cihaz (ör. telefon) için Windows'ta ~9 sn süren NetBIOS/LLMNR/DNS zaman aşımlarına yol açar. Bu da Hello yanıtını
 * ve kabul döngüsünü o kadar geciktiriyordu (telefon 8 sn'de vazgeçiyordu). `toString()` ise adres çözümlemez:
 * `/192.168.0.33:58882` ya da `ad/192.168.0.33:58882` biçiminde döner.
 */
internal fun SocketAddress.peerIp(): String? {
    var text = toString().trim()
    text = text.substringAfterLast('/')
    if (text.startsWith("[")) {
        val end = text.indexOf(']')
        if (end > 1) return text.substring(1, end).substringBefore('%')
    }
    val colons = text.count { it == ':' }
    val host = when {
        colons == 1 -> text.substringBefore(':')
        colons > 1 -> text.substringBeforeLast(':').substringBefore('%')
        else -> text
    }
    if (host.isNotEmpty() && host.all { it.isDigit() || it == '.' || it == ':' || it.isLetter() }) return host
    return (this as? InetSocketAddress)?.hostname
}

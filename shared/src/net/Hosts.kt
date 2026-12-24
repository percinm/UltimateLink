package org.percin.ultimatelink.net

/**
 * Soketlerden gelen adresleri tek biçime getirir:
 *  - baştaki "/" ve köşeli parantezler atılır
 *  - IPv6 scope id (%wlan0) atılır
 *  - IPv4'ün IPv6'ya eşlenmiş hali (::ffff:192.168.1.5) düz IPv4'e çevrilir
 */
fun normalizeHost(raw: String): String {
    var host = raw.trim().removePrefix("/")
    if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length - 1)
    host = host.substringBefore('%')
    if (host.startsWith("::ffff:", ignoreCase = true)) host = host.substring(7)
    return host
}

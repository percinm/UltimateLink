package org.percin.ultimatelink

import org.percin.ultimatelink.protocol.DevicePlatform
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.Collections

actual fun localDeviceDescriptor(): LocalDeviceDescriptor {
    val os = System.getProperty("os.name").orEmpty().lowercase()
    // "darwin" içinde "win" geçtiği için macOS önce kontrol edilir.
    val platform = when {
        "mac" in os || "darwin" in os -> DevicePlatform.MACOS
        "win" in os -> DevicePlatform.WINDOWS
        "nux" in os || "nix" in os -> DevicePlatform.LINUX
        else -> DevicePlatform.UNKNOWN
    }
    val host = System.getenv("COMPUTERNAME")
        ?: System.getenv("HOSTNAME")
        ?: runCatching { InetAddress.getLocalHost().hostName }.getOrNull()
    return LocalDeviceDescriptor(name = host?.takeIf { it.isNotBlank() } ?: "Masaüstü", platform = platform)
}

actual fun localNetworks(): List<LocalNetwork> {
    val interfaces = try {
        NetworkInterface.getNetworkInterfaces()
    } catch (e: Exception) {
        null
    } ?: return emptyList()

    val result = mutableListOf<LocalNetwork>()
    for (nif in Collections.list(interfaces)) {
        try {
            if (!nif.isUp || nif.isLoopback) continue
            for (ia in nif.interfaceAddresses) {
                val addr = ia.address
                if (addr is Inet4Address && !addr.isLinkLocalAddress && !addr.isLoopbackAddress) {
                    result += LocalNetwork(addr.hostAddress.orEmpty(), ia.networkPrefixLength.toInt())
                }
            }
        } catch (e: Exception) {
            // Bu arayüz okunamadı; diğerlerine devam et.
        }
    }
    return result.distinct()
}

actual fun localMacAddresses(): List<String> {
    val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return emptyList()
    return Collections.list(interfaces).mapNotNull { nif ->
        runCatching {
            if (!nif.isUp || nif.isLoopback || nif.isVirtual || nif.isPointToPoint) return@runCatching null
            // Yalnızca LAN adresi (IPv4, link-local olmayan) olan kartlar.
            val hasLan = nif.interfaceAddresses.any { it.address is Inet4Address && !it.address.isLinkLocalAddress }
            val hw = nif.hardwareAddress
            if (!hasLan || hw == null || hw.size != 6 || hw.all { it == 0.toByte() }) null
            else hw.joinToString("") { "%02x".format(it) }
        }.getOrNull()
    }.distinct()
}

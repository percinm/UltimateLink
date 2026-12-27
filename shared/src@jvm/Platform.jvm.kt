package org.percin.ultimatelink

import org.percin.ultimatelink.protocol.DevicePlatform
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.*

actual fun localDeviceDescriptor(): LocalDeviceDescriptor {
    val platform = when {
        HostOs.isMac -> DevicePlatform.MACOS
        HostOs.isWindows -> DevicePlatform.WINDOWS
        HostOs.isLinux -> DevicePlatform.LINUX
        else -> DevicePlatform.UNKNOWN
    }
    val host = System.getenv("COMPUTERNAME")
        ?: System.getenv("HOSTNAME")
        ?: runCatching { InetAddress.getLocalHost().hostName }.getOrNull()
    return LocalDeviceDescriptor(name = host?.takeIf { it.isNotBlank() } ?: "Masaüstü", platform = platform)
}

actual fun localNetworks(): List<LocalNetwork> = javaNetworks()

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

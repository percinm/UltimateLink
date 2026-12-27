package org.percin.ultimatelink

import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.*

// Masaüstü ve Android'in ortak java.* kodu.

/** Yerel ağ adresleri; adı [accept]'ten geçmeyen arayüzler hiç okunmaz. */
internal fun javaNetworks(accept: (String) -> Boolean = { true }): List<LocalNetwork> {
    val interfaces = try {
        NetworkInterface.getNetworkInterfaces()
    } catch (e: Exception) {
        null
    } ?: return emptyList()

    val result = mutableListOf<LocalNetwork>()
    for (nif in Collections.list(interfaces)) {
        try {
            if (!nif.isUp || nif.isLoopback) continue
            if (!accept(nif.name.orEmpty().lowercase())) continue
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

/** Tahmin edilemez 64 onaltılık haneli belirteç. */
internal fun randomToken(): String = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "")

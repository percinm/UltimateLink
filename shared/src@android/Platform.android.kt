package org.percin.ultimatelink

import android.os.Build
import org.percin.ultimatelink.protocol.DevicePlatform
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections

actual fun localDeviceDescriptor(): LocalDeviceDescriptor {
    val maker = Build.MANUFACTURER.orEmpty()
    val model = Build.MODEL.orEmpty()
    // Quest, Horizon OS (Android tabanlı) üzerinde çalışır; üretici "Oculus" ya da "Meta" görünür.
    val isQuest = (maker.contains("oculus", ignoreCase = true) || maker.contains("meta", ignoreCase = true)) &&
        model.contains("quest", ignoreCase = true)
    return LocalDeviceDescriptor(
        name = model.ifBlank { "Android" },
        platform = if (isQuest) DevicePlatform.QUEST else DevicePlatform.ANDROID,
    )
}

private val NON_LAN_PREFIXES = listOf(
    "rmnet", "ccmni", "pdp", "v4-", "clat", "ppp", "tun", "tap", "dummy", "ip6tnl", "sit", "wg", "ipsec",
)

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
            // Mobil veri / VPN / tünel arayüzlerinde soket işlemleri EPERM ("Operation not permitted")
            // ile reddedilir ve yerel ağ zaten orada değildir; yalnızca Wi-Fi / Ethernet türlerini al.
            val name = nif.name.orEmpty().lowercase()
            if (NON_LAN_PREFIXES.any { name.startsWith(it) }) continue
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

// Android 6'dan beri uygulamalara gerçek MAC verilmez (rastgele/sabit sahte değer döner); uyandırılamaz.
actual fun localMacAddresses(): List<String> = emptyList()

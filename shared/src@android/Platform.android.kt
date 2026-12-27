package org.percin.ultimatelink

import android.os.Build
import org.percin.ultimatelink.protocol.DevicePlatform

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

// Mobil veri / VPN / tünel arayüzlerinde soket işlemleri EPERM ("Operation not permitted")
// ile reddedilir ve yerel ağ zaten orada değildir; yalnızca Wi-Fi / Ethernet türlerini al.
actual fun localNetworks(): List<LocalNetwork> = javaNetworks { name -> NON_LAN_PREFIXES.none { name.startsWith(it) } }

// Android 6'dan beri uygulamalara gerçek MAC verilmez (rastgele/sabit sahte değer döner); uyandırılamaz.
actual fun localMacAddresses(): List<String> = emptyList()

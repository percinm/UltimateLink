package org.percin.ultimatelink

import org.percin.ultimatelink.protocol.DevicePlatform
import platform.UIKit.UIDevice

// iOS 16+ özel entitlement olmadan genel bir ad döndürür ("iPhone"); sorun değil, ileride kullanıcı adı ayarlanabilir.
actual fun localDeviceDescriptor(): LocalDeviceDescriptor =
    LocalDeviceDescriptor(
        name = UIDevice.currentDevice.name,
        platform = DevicePlatform.IOS,
    )

// TODO: getifaddrs ile gerçek arayüz listesi. Şimdilik boş: iOS yalnızca 255.255.255.255 yayını yapar
// ve diğer cihazlardan gelen UDP anonslarını/TCP bağlantılarını kabul eder; kendisi alt ağ taraması yapmaz.
actual fun localNetworks(): List<LocalNetwork> = emptyList()

// iOS MAC adresini uygulamalara vermez; uyandırılamaz.
actual fun localMacAddresses(): List<String> = emptyList()

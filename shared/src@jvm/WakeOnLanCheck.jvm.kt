package org.percin.ultimatelink

import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Bu bilgisayarın Wake-on-LAN durumunu işletim sisteminden okur (yalnızca okur, hiçbir şeyi değiştirmez).
 * macOS: `pmset -g` içindeki "womp", Windows: ağ kartının uyandırma ayarı (PowerShell, gerekirse powercfg),
 * Linux: `ethtool` içindeki "Wake-on" (yetki gerektirebilir; okunamazsa bilinmiyor denir).
 */
object WakeOnLanCheck {
    fun install() {
        PlatformUi.checkWakeOnLan = { check() }
    }

    fun check(): WakeOnLanStatus = runCatching {
        when {
            HostOs.isMac -> mac()
            HostOs.isWindows -> windows()
            else -> linux()
        }
    }.getOrElse { WakeOnLanStatus(null, "Durum okunamadı: ${it.describe()}") }

    private fun mac(): WakeOnLanStatus {
        val out = exec("pmset", "-g")
        val value = Regex("""(?m)^\s*womp\s+(\d)""").find(out)?.groupValues?.get(1)
        return when (value) {
            "1" -> WakeOnLanStatus(true, "\"Ağ erişimi için uyandır\" açık. Mac uykudayken uyandırılabilir; tamamen kapalıyken uyanmaz.")
            "0" -> WakeOnLanStatus(false, "Sistem Ayarları > Enerji (ya da Pil) > \"Ağ erişimi için uyandır\" seçeneğini aç. Mac Mini'de bu ayar kablolu bağlantı içindir.")
            else -> WakeOnLanStatus(null, "pmset bu ayarı vermedi. Sistem Ayarları > Enerji bölümünde \"Ağ erişimi için uyandır\" seçeneğine bak.")
        }
    }

    /**
     * Bağlı fiziksel kartları "ad=Enabled/Disabled/...=wifi/kablo" satırları, Hızlı Başlangıç'ı "#hizli=1/0" (okunamazsa
     * boş) olarak yazar. Bazı bilgisayarlarda Get-NetAdapterPowerManagement "Sisteme bağlı bir aygıt çalışmıyor" hatası
     * verir; o zaman Aygıt Yöneticisi'ndeki "Bu aygıt, bilgisayarı başlatsın" (powercfg) ve sürücünün sihirli paket ayarı
     * birlikte okunur. Hızlı Başlangıç, ayarı açık olsa da hazırda bekletme kapalıysa çalışmaz.
     * BIOS ayarı okunmaz: her markada çalışan bir yolu yok.
     * Çift tırnak kullanma: komut satırından geçerken kaybolur.
     */
    private val windowsScript = """
        ${'$'}boot = (Get-ItemProperty 'HKLM:\SYSTEM\CurrentControlSet\Control\Session Manager\Power' -ErrorAction SilentlyContinue).HiberbootEnabled;
        ${'$'}power = Get-ItemProperty 'HKLM:\SYSTEM\CurrentControlSet\Control\Power' -ErrorAction SilentlyContinue;
        ${'$'}hibernate = if (${'$'}null -ne ${'$'}power.HibernateEnabled) { ${'$'}power.HibernateEnabled } else { ${'$'}power.HibernateEnabledDefault };
        '#hizli=' + ${'$'}(if (${'$'}boot -eq 0 -or ${'$'}hibernate -eq 0) { '0' } elseif (${'$'}boot -eq 1 -and ${'$'}hibernate -eq 1) { '1' });
        ${'$'}armed = @(powercfg /devicequery wake_armed | ForEach-Object { ${'$'}_.Trim() });
        Get-NetAdapter -Physical | Where-Object { ${'$'}_.Status -eq 'Up' } | ForEach-Object {
            ${'$'}state = [string](${'$'}_ | Get-NetAdapterPowerManagement -ErrorAction SilentlyContinue).WakeOnMagicPacket;
            if (-not ${'$'}state) {
                ${'$'}magic = [string](${'$'}_ | Get-NetAdapterAdvancedProperty -RegistryKeyword '*WakeOnMagicPacket' -ErrorAction SilentlyContinue).RegistryValue;
                ${'$'}state = if (${'$'}armed.Count -eq 0) { 'Unknown' }
                    elseif ((${'$'}armed -contains ${'$'}_.InterfaceDescription) -and (${'$'}magic -ne '0')) { 'Enabled' }
                    else { 'Disabled' }
            };
            ${'$'}_.Name + '=' + ${'$'}state + '=' + ${'$'}(if (${'$'}_.NdisPhysicalMedium -in 1, 9) { 'wifi' } else { 'kablo' })
        }
    """.trimIndent().lines().joinToString(" ") { it.trim() }

    private class Card(val name: String, val state: String, val wifi: Boolean) {
        val wakes = state.equals("Enabled", ignoreCase = true)
    }

    private fun windows(): WakeOnLanStatus =
        windowsStatus(exec("powershell", "-NoProfile", "-NonInteractive", "-Command", windowsScript))

    internal fun windowsStatus(output: String): WakeOnLanStatus {
        val (settings, rows) = output.lines().map { it.trim() }.filter { "=" in it }.partition { it.startsWith("#") }
        val cards = rows.map { it.split('=') }.filter { it.size == 3 }.map { (name, state, type) -> Card(name, state, type == "wifi") }
        if (cards.isEmpty()) {
            return WakeOnLanStatus(null, "Bağlı fiziksel ağ kartı bulunamadı ya da okunamadı. Aygıt Yöneticisi > Ağ kartı > Güç Yönetimi sekmesine bak.")
        }
        val note = "Kart: " + cards.joinToString { "${it.name} → ${it.state}" }
        return when {
            cards.any { it.wakes } -> WakeOnLanStatus(true, "$note\n" + windowsLimits(settings, wired = cards.any { it.wakes && !it.wifi }))
            cards.all { it.state.equals("Disabled", ignoreCase = true) } ->
                WakeOnLanStatus(false, "$note\nAygıt Yöneticisi > Ağ kartı > Güç Yönetimi: \"Bu aygıt, bilgisayarı başlatsın\" ve \"Yalnızca sihirli bir paketin bilgisayarı uyandırmasına izin ver\" seçeneklerini aç.")
            else -> WakeOnLanStatus(null, "$note\nBu kart ayarı desteklemiyor olabilir.")
        }
    }

    /** Kart uyandırabiliyorken geriye kalan sınırlar. */
    private fun windowsLimits(settings: List<String>, wired: Boolean): String {
        if (!wired) return "Wi-Fi ile yalnızca uykudan uyanabilir. Tamamen kapalıyken açmak için ağ kablosu gerekir."
        val fastStartup = when (settings.firstOrNull { it.startsWith("#hizli=") }?.substringAfter('=')) {
            "1" -> "Hızlı Başlangıç açık: kapalıyken uyanmayı engelleyebilir. Denetim Masası > Güç Seçenekleri > Güç düğmelerinin yapacaklarını seçin bölümünden kapat."
            "0" -> "Hızlı Başlangıç kapalı, engel değil."
            else -> "Hızlı Başlangıç durumu okunamadı; kapalı olmalı."
        }
        return "Uykudan uyanabilir. Kapalıyken açılması için BIOS/UEFI'de de açık olmalı; bunu elle kontrol et.\n$fastStartup"
    }

    private fun linux(): WakeOnLanStatus {
        val name = Collections.list(NetworkInterface.getNetworkInterfaces()).firstOrNull { nif ->
            runCatching {
                nif.isUp && !nif.isLoopback && !nif.isVirtual &&
                    nif.interfaceAddresses.any { it.address is Inet4Address && !it.address.isLinkLocalAddress }
            }.getOrDefault(false)
        }?.name ?: return WakeOnLanStatus(null, "Ağ kartı bulunamadı.")
        val wakeOn = Regex("""Wake-on:\s*(\w+)""").find(exec("ethtool", name))?.groupValues?.get(1)
        return when {
            wakeOn == null -> WakeOnLanStatus(null, "$name için durum okunamadı (ethtool yok ya da yetki gerekli). Elle: sudo ethtool -s $name wol g")
            'g' in wakeOn -> WakeOnLanStatus(true, "$name: Wake-on: $wakeOn")
            else -> WakeOnLanStatus(false, "$name: Wake-on: $wakeOn. Açmak için: sudo ethtool -s $name wol g")
        }
    }

    /** Komutu çalıştırıp çıktısını döndürür; [timeoutMs] içinde bitmezse ya da hata olursa boş. */
    internal fun exec(vararg command: String, timeoutMs: Long = 8_000): String = runCatching {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        // Çıktı ayrı iş parçacığında okunur: burada okunsaydı takılan komutta süre sınırına hiç gelinmezdi.
        val output = CompletableFuture<String>()
        thread(isDaemon = true, name = "ultimatelink-wol-check") {
            runCatching { process.inputStream.bufferedReader().use { it.readText() } }
                .fold(output::complete, output::completeExceptionally)
        }
        try {
            output.get(timeoutMs, TimeUnit.MILLISECONDS)
        } finally {
            process.destroyForcibly() // Bitmiş süreçte etkisizdir.
        }
    }.getOrDefault("")
}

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
     * Bağlı fiziksel kartları "ad=Enabled/Disabled/..." satırları olarak yazar. Bazı bilgisayarlarda
     * Get-NetAdapterPowerManagement "Sisteme bağlı bir aygıt çalışmıyor" hatası verir; o zaman Aygıt Yöneticisi'ndeki
     * "Bu aygıt, bilgisayarı başlatsın" (powercfg) ve sürücünün sihirli paket ayarı birlikte okunur.
     * Çift tırnak kullanma: komut satırından geçerken kaybolur.
     */
    private val windowsScript = """
        ${'$'}armed = @(powercfg /devicequery wake_armed | ForEach-Object { ${'$'}_.Trim() });
        Get-NetAdapter -Physical | Where-Object { ${'$'}_.Status -eq 'Up' } | ForEach-Object {
            ${'$'}state = [string](${'$'}_ | Get-NetAdapterPowerManagement -ErrorAction SilentlyContinue).WakeOnMagicPacket;
            if (-not ${'$'}state) {
                ${'$'}magic = [string](${'$'}_ | Get-NetAdapterAdvancedProperty -RegistryKeyword '*WakeOnMagicPacket' -ErrorAction SilentlyContinue).RegistryValue;
                ${'$'}state = if (${'$'}armed.Count -eq 0) { 'Unknown' }
                    elseif ((${'$'}armed -contains ${'$'}_.InterfaceDescription) -and (${'$'}magic -ne '0')) { 'Enabled' }
                    else { 'Disabled' }
            };
            ${'$'}_.Name + '=' + ${'$'}state
        }
    """.trimIndent().lines().joinToString(" ") { it.trim() }

    private fun windows(): WakeOnLanStatus =
        windowsStatus(exec("powershell", "-NoProfile", "-NonInteractive", "-Command", windowsScript))

    internal fun windowsStatus(output: String): WakeOnLanStatus {
        val lines = output.lines().map { it.trim() }.filter { "=" in it }
        if (lines.isEmpty()) {
            return WakeOnLanStatus(null, "Bağlı fiziksel ağ kartı bulunamadı ya da okunamadı. Aygıt Yöneticisi > Ağ kartı > Güç Yönetimi sekmesine bak.")
        }
        val values = lines.map { it.substringAfter('=') }
        val note = "Kart: " + lines.joinToString { it.replace("=", " → ") }
        return when {
            values.any { it.equals("Enabled", ignoreCase = true) } ->
                WakeOnLanStatus(true, "$note\nKapalıyken uyanması için BIOS/UEFI'de de açık olmalı ve Hızlı Başlangıç kapalı olmalı.")
            values.all { it.equals("Disabled", ignoreCase = true) } ->
                WakeOnLanStatus(false, "$note\nAygıt Yöneticisi > Ağ kartı > Güç Yönetimi: \"Aygıtın bilgisayarı uyandırmasına izin ver\" ve \"Yalnızca sihirli paket\" seçeneklerini aç.")
            else -> WakeOnLanStatus(null, "$note\nBu kart ayarı desteklemiyor olabilir.")
        }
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

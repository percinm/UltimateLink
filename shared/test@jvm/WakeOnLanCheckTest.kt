package org.percin.ultimatelink

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue

class WakeOnLanCheckTest {
    /** Çıktı verip bitmeyen komut süre sınırında bırakılır. */
    @Test
    fun hangingCommandIsAbandoned() {
        val command = if (HostOs.isWindows) arrayOf("ping", "-n", "30", "127.0.0.1") else arrayOf("sleep", "30")
        val (output, elapsed) = measureTimedValue { WakeOnLanCheck.exec(*command, timeoutMs = 1_000) }
        assertEquals("", output)
        assertTrue(elapsed < 10.seconds, "$elapsed sürdü")
    }

    @Test
    fun outputOfFinishedCommandIsReturned() {
        val command = if (HostOs.isWindows) arrayOf("cmd", "/c", "echo", "merhaba") else arrayOf("echo", "merhaba")
        assertContains(WakeOnLanCheck.exec(*command), "merhaba")
    }

    @Test
    fun windowsOutputIsInterpreted() {
        assertEquals(true, WakeOnLanCheck.windowsStatus("Wi-Fi=Enabled=wifi\r\n").enabled)
        assertEquals(false, WakeOnLanCheck.windowsStatus("Wi-Fi=Disabled=wifi\r\n").enabled)
        assertEquals(null, WakeOnLanCheck.windowsStatus("Wi-Fi=Unknown=wifi\r\n").enabled)
        assertEquals(null, WakeOnLanCheck.windowsStatus("#hizli=1\r\n").enabled)
        assertEquals(null, WakeOnLanCheck.windowsStatus("").enabled)
    }

    /** Hızlı Başlangıç ve BIOS yalnızca kapalıyken, yani kablolu kartta önemlidir. */
    @Test
    fun windowsLimitsDependOnCardAndFastStartup() {
        val wifi = WakeOnLanCheck.windowsStatus("#hizli=1\r\nWi-Fi=Enabled=wifi\r\n").detail
        assertContains(wifi, "yalnızca uykudan")
        assertFalse("Hızlı Başlangıç" in wifi)
        assertContains(WakeOnLanCheck.windowsStatus("#hizli=1\r\nEthernet=Enabled=kablo\r\n").detail, "Hızlı Başlangıç açık")
        assertContains(WakeOnLanCheck.windowsStatus("#hizli=0\r\nEthernet=Enabled=kablo\r\n").detail, "Hızlı Başlangıç kapalı")
        assertContains(WakeOnLanCheck.windowsStatus("#hizli=\r\nEthernet=Enabled=kablo\r\n").detail, "okunamadı")
        // Kablolu kart uyandıramıyorsa Wi-Fi'ın sınırı geçerlidir.
        assertContains(WakeOnLanCheck.windowsStatus("Ethernet=Disabled=kablo\r\nWi-Fi=Enabled=wifi\r\n").detail, "yalnızca uykudan")
    }
}

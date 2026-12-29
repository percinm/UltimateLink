package org.percin.ultimatelink

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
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
        assertEquals(true, WakeOnLanCheck.windowsStatus("Wi-Fi=Enabled\r\n").enabled)
        assertEquals(false, WakeOnLanCheck.windowsStatus("Wi-Fi=Disabled\r\n").enabled)
        assertEquals(null, WakeOnLanCheck.windowsStatus("Wi-Fi=Unknown\r\n").enabled)
        assertEquals(null, WakeOnLanCheck.windowsStatus("").enabled)
    }
}

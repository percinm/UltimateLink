package org.percin.ultimatelink

import org.percin.ultimatelink.net.WakeOnLan
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WakeOnLanTest {
    private val networks = listOf(LocalNetwork("192.168.0.33", 24))

    /** Uyuyan Wi-Fi kartı yayını kaçırabildiği için paket cihazın kendi adresine de gider. */
    @Test
    fun packetGoesToLastKnownAddressAndBroadcast() {
        assertEquals(listOf("192.168.0.100", "192.168.0.255", "255.255.255.255"), WakeOnLan.targets("192.168.0.100", networks))
    }

    @Test
    fun invalidAddressIsSkipped() {
        assertEquals(listOf("192.168.0.255", "255.255.255.255"), WakeOnLan.targets("ornek.com", networks))
    }

    @Test
    fun magicPacketRepeatsMac() {
        val packet = WakeOnLan.magicPacket("0123456789ab")!!
        assertEquals(102, packet.size)
        assertContentEquals(ByteArray(6) { 0xFF.toByte() }, packet.copyOfRange(0, 6))
        assertContentEquals(packet.copyOfRange(6, 12), packet.copyOfRange(96, 102))
        assertNull(WakeOnLan.magicPacket("kisa"))
    }
}

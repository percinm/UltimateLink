package org.percin.ultimatelink

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import org.percin.ultimatelink.protocol.DevicePlatform
import org.percin.ultimatelink.protocol.ProtocolJson

/** Daha önce ağda görülen ve uyandırılabilen (MAC adresi duyuran) cihaz. Kapalıyken listede "çevrimdışı" görünür. */
@Serializable
data class KnownDevice(
    val id: String,
    val name: String,
    val platform: DevicePlatform,
    val host: String,
    val macs: List<String>,
    val lastSeen: Long,
)

/** Uyandırılabilir cihazların kalıcı listesi ([PlatformStorage]). */
internal object KnownDevices {
    private const val KEY = "known.devices"
    private const val MAX = 32
    private val serializer = ListSerializer(KnownDevice.serializer())

    fun load(): List<KnownDevice> =
        runCatching { ProtocolJson.decodeFromString(serializer, PlatformStorage.getString(KEY) ?: "[]") }.getOrDefault(emptyList())

    fun save(list: List<KnownDevice>) {
        PlatformStorage.putString(KEY, ProtocolJson.encodeToString(serializer, list.take(MAX)))
    }
}

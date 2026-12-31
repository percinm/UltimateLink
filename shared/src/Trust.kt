package org.percin.ultimatelink

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import org.percin.ultimatelink.protocol.ProtocolJson
import org.percin.ultimatelink.protocol.SessionMode
import kotlin.random.Random

/** Host tarafında "hatırla" denilen bir istemci. [token] yalnızca bu istemci ile host arasında paylaşılan gizli değerdir. */
@Serializable
data class TrustedClient(
    val id: String,
    val name: String,
    val token: String,
    /** PIN'siz bağlanabileceği en yüksek yöntem; altındakiler de kapsanır. Eski kayıtlarda en düşük düzey (İzleme). */
    val level: SessionMode = SessionMode.VIEW,
    /** Son başarılı kullanım (Unix ms). [TrustStore.TRUST_TTL_MS] boyunca kullanılmayan kayıt geçersiz sayılır. */
    val lastUsed: Long = 0,
    /** Açıksa kullanılmasa da süresi dolmaz; yalnızca elle kaldırılır. */
    val neverExpires: Boolean = false,
)

/**
 * Kalıcı kimlik ve güven kayıtları.
 *
 * Güvenilen cihazı yalnızca kimliğinden tanımak yetmez: kimlik keşif yayınında herkese açıktır. Bu yüzden
 * "hatırla" denince host, istemciye gizli bir belirteç verir; sonraki bağlantılarda istemci bu belirteci sunar ve
 * host yalnızca eşleşirse otomatik kabul eder.
 */
internal object TrustStore {
    private const val DEVICE_ID_KEY = "device_id"
    private const val CLIENTS_KEY = "trusted_clients"
    private const val HOST_TOKENS_KEY = "host_tokens"

    /** Eski sürümlerdeki, tüm cihazlara birden uygulanan ayar; ilk okumada kayıtlara aktarılır. */
    private const val LEGACY_NEVER_EXPIRES_KEY = "setting.trustNeverExpires"

    private val clientsSerializer = ListSerializer(TrustedClient.serializer())
    private val tokensSerializer = MapSerializer(String.serializer(), String.serializer())

    /** Bu kurulumun kalıcı cihaz kimliği (ilk çalıştırmada üretilir). */
    fun deviceId(): String =
        PlatformStorage.getString(DEVICE_ID_KEY)?.takeIf { it.isNotBlank() }
            ?: Random.nextBytes(8).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
                .also { PlatformStorage.putString(DEVICE_ID_KEY, it) }

    /** Hatırlanan bir istemcinin kullanılmadan geçerli kalacağı süre: 90 gün. Sonra PIN yeniden istenir. */
    const val TRUST_TTL_MS = 90L * 24 * 60 * 60 * 1000

    /** Son kullanımı bundan eskiyse tek tek yazım yapmamak için güncelleme aralığı: 1 gün. */
    const val TOUCH_INTERVAL_MS = 24L * 60 * 60 * 1000

    fun isFresh(client: TrustedClient, now: Long): Boolean =
        client.neverExpires || client.lastUsed <= 0 || now - client.lastUsed <= TRUST_TTL_MS

    /** Süresi dolanlar atılır; zamanı hiç yazılmamış (eski sürüm) kayıtlar bugünden başlatılır. Eski genel "süre dolmasın" ayarı kayıtlara aktarılır. */
    fun loadClients(): List<TrustedClient> {
        val raw = runCatching {
            ProtocolJson.decodeFromString(clientsSerializer, PlatformStorage.getSecret(CLIENTS_KEY) ?: "[]")
        }.getOrDefault(emptyList())
        val now = PlatformStorage.nowMillis()
        val legacyNeverExpires = PlatformStorage.getString(LEGACY_NEVER_EXPIRES_KEY) == "true"
        val kept = raw.map { if (legacyNeverExpires) it.copy(neverExpires = true) else it }
            .filter { isFresh(it, now) }
            .map { if (it.lastUsed <= 0) it.copy(lastUsed = now) else it }
        if (kept != raw) saveClients(kept)
        if (legacyNeverExpires) PlatformStorage.putString(LEGACY_NEVER_EXPIRES_KEY, "false")
        return kept
    }

    fun saveClients(clients: List<TrustedClient>) {
        PlatformStorage.putSecret(CLIENTS_KEY, ProtocolJson.encodeToString(clientsSerializer, clients))
    }

    /** İstemci tarafı: [hostId] cihazının bu istemciye verdiği belirteç. */
    fun hostToken(hostId: String): String? = loadTokens()[hostId]

    fun saveHostToken(hostId: String, token: String) {
        val updated = loadTokens() + (hostId to token)
        PlatformStorage.putSecret(HOST_TOKENS_KEY, ProtocolJson.encodeToString(tokensSerializer, updated))
    }

    private fun loadTokens(): Map<String, String> = runCatching {
        ProtocolJson.decodeFromString(tokensSerializer, PlatformStorage.getSecret(HOST_TOKENS_KEY) ?: "{}")
    }.getOrDefault(emptyMap())

    /** Güvenilen istemci kanıtı: belirteç gönderilmez, host'un verdiği challenge ve şifreli kanalın bağlama değeriyle HMAC alınır. */
    fun proof(token: String, challenge: String, clientId: String, mode: SessionMode, binding: String): String =
        Hmac.hex(Hmac.hmacSha256(token.encodeToByteArray(), "$challenge|$clientId|${mode.name}|$binding".encodeToByteArray()))

    /**
     * Host'un karşı kanıtı: PIN'siz kabul eden host da belirteci bildiğini gösterir; kimliği kopyalayan sahte bir cihaz
     * bunu üretemez. "host" etiketi, istemcinin kendi kanıtının geri yansıtılmasını önler.
     */
    fun hostProof(token: String, challenge: String, clientId: String, mode: SessionMode, binding: String): String =
        Hmac.hex(Hmac.hmacSha256(token.encodeToByteArray(), "host|$challenge|$clientId|${mode.name}|$binding".encodeToByteArray()))

    /** Zamanlama farkından bilgi sızdırmayan karşılaştırma. */
    fun sameToken(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) diff = diff or (a[i].code xor b[i].code)
        return diff == 0
    }
}

package org.percin.ultimatelink.net

import io.ktor.network.selector.*
import io.ktor.network.sockets.*
import io.ktor.utils.io.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.percin.ultimatelink.describe
import org.percin.ultimatelink.Hmac
import org.percin.ultimatelink.protocol.Frame
import org.percin.ultimatelink.protocol.KeyExchange
import org.percin.ultimatelink.protocol.Message
import org.percin.ultimatelink.protocol.ProtocolJson
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Bir TCP soketi üzerinde uzunluk önekli paketler.
 * Paket: `[4 bayt uzunluk N][1 bayt tür][N-1 bayt gövde]` (uzunluk, tür baytı dahil; big-endian).
 * Tür 0: gövde UTF-8 JSON mesajı. Tür 1: ikili ekran karesi (seq 8, genişlik 4, yükseklik 4, JPEG).
 *
 * [secureAsClient]/[secureAsHost] çağrısından sonra `[tür][gövde]` kısmının tamamı AES-GCM ile şifrelenir:
 * paket `[4 bayt uzunluk][IV | şifreli metin | etiket]` olur (tür baytı da gizlenir).
 */
class ControlConnection(
    private val socket: Socket,
    /** Kabul edilen en büyük paket. Host tarafı küçük tutar (ona yalnızca girdi, onay ve sinyal mesajları gelir). */
    private val maxPacket: Int = MAX_PACKET,
) {
    /** Karşı tarafın adresi (arayüzde ve hız sınırlamada kullanılır). */
    val remoteHost: String = socket.remoteAddress.peerIp() ?: "bilinmiyor"

    private val input = socket.openReadChannel()
    private val output = socket.openWriteChannel(autoFlush = false)
    private val writeLock = Mutex()

    /** Bu bağlantıda şimdiye kadar yazılan bayt (tanılama: "gönderildi" denen paket gerçekten yazıldı mı). */
    @kotlin.concurrent.Volatile
    var sentBytes: Long = 0
        private set

    private var crypto: ChannelCrypto? = null

    /** Kanal şifreliyse iki tarafta aynı olan doğrulama kodu ve bağlama değeri; değilse `null`. */
    internal val channel: ChannelCrypto? get() = crypto

    /** İstemci: Hello değişiminden hemen sonra çağrılır. Başarısızlıkta istisna fırlatır; şifresiz devam edilmez. */
    internal suspend fun secureAsClient(timeoutMs: Long = 5_000): ChannelCrypto {
        val agreement = KeyAgreement.create()
        send(KeyExchange(Hmac.hex(agreement.publicKey)))
        val reply = withTimeoutOrNull(timeoutMs) { receive() } as? KeyExchange
            ?: error("Güvenli kanal kurulamadı")
        val hostPublic = Hmac.unhex(reply.publicKey)
        return agreement.complete(hostPublic, true, agreement.publicKey, hostPublic).also { crypto = it }
    }

    /** Host: Hello değişiminden sonra istemcinin [KeyExchange] mesajını bekler; gelmezse `null` (bağlantı kapatılmalı). */
    internal suspend fun secureAsHost(timeoutMs: Long = 5_000): ChannelCrypto? {
        val request = withTimeoutOrNull(timeoutMs) { receive() } as? KeyExchange ?: return null
        val clientPublic = Hmac.unhex(request.publicKey)
        val agreement = KeyAgreement.create()
        send(KeyExchange(Hmac.hex(agreement.publicKey)))
        return agreement.complete(clientPublic, false, clientPublic, agreement.publicKey).also { crypto = it }
    }

    suspend fun send(message: Message) {
        writeLock.withLock {
            try {
                write(message)
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive() // Çağıran iptal edilmediyse bağlantı yerelden kapatılmıştır.
                throw IllegalStateException("Bağlantı kapandı", e)
            }
        }
    }

    private suspend fun write(message: Message) {
        val plain = encode(message)
        val body = crypto?.encrypt(plain) ?: plain
        val header = ByteArray(4)
        header.putInt(0, body.size)
        output.writeFully(header)
        output.writeFully(body)
        output.flush()
        sentBytes += header.size + body.size
    }

    /** Bağlantı karşı taraftan kapatılırsa `null` döner. Bozuk paket istisna fırlatır. */
    suspend fun receive(): Message? {
        val header = readOrNull(4) ?: return null
        val length = header.getInt(0)
        if (length < 1 || length > maxPacket) error("Geçersiz paket uzunluğu: $length")
        val raw = readOrNull(length) ?: return null
        val body = crypto?.decrypt(raw) ?: raw
        if (body.isEmpty()) error("Boş paket")
        return when (body[0]) {
            TYPE_JSON -> ProtocolJson.decodeFromString(Message.serializer(), body.decodeToString(1))
            TYPE_FRAME -> {
                if (body.size < FRAME_HEADER) error("Kısa kare paketi")
                Frame(body.getLong(1), body.getInt(9), body.getInt(13), body.copyOfRange(FRAME_HEADER, body.size))
            }
            else -> error("Bilinmeyen paket türü: ${body[0]}")
        }
    }

    fun close() {
        runCatching { socket.close() }
    }

    /** Tam [count] bayt okur; bağlantı kapanmışsa (ya da okuma başarısızsa) `null`. */
    private suspend fun readOrNull(count: Int): ByteArray? = try {
        input.readByteArray(count)
    } catch (e: CancellationException) {
        // Bağlantıyı bu taraf kapatınca ktor da CancellationException fırlatır: çağıran iptal edilmediyse kapanmadır.
        currentCoroutineContext().ensureActive()
        null
    } catch (e: Throwable) {
        null
    }

    /** Mesajın `[tür][gövde]` hâli; uzunluk öneki ve şifreleme [send] içinde eklenir. */
    private fun encode(message: Message): ByteArray {
        if (message is Frame) {
            val body = ByteArray(FRAME_HEADER + message.jpeg.size)
            body[0] = TYPE_FRAME
            body.putLong(1, message.seq)
            body.putInt(9, message.width)
            body.putInt(13, message.height)
            message.jpeg.copyInto(body, FRAME_HEADER)
            return body
        }
        val json = ProtocolJson.encodeToString(Message.serializer(), message).encodeToByteArray()
        val body = ByteArray(1 + json.size)
        body[0] = TYPE_JSON
        json.copyInto(body, 1)
        return body
    }

    private companion object {
        const val TYPE_JSON: Byte = 0
        const val TYPE_FRAME: Byte = 1

        /** Tür baytı + seq + genişlik + yükseklik: gövdede JPEG'in başladığı konum. */
        const val FRAME_HEADER = 1 + 8 + 4 + 4
        const val MAX_PACKET = 32 * 1024 * 1024
    }
}

/** Host'a gelen paketlerin üst sınırı: girdi, PIN kanıtı ve WebRTC sinyali bundan çok küçüktür. */
internal const val HOST_MAX_PACKET = 256 * 1024

/** Aynı anda açık bağlantı sınırları: kimliği doğrulanmamış bağlantılar belleği ve soketleri tüketemesin. */
private const val MAX_CONNECTIONS = 32
private const val MAX_PER_ADDRESS = 6

private fun ByteArray.putInt(at: Int, value: Int) {
    for (i in 0 until 4) this[at + i] = (value ushr (24 - 8 * i)).toByte()
}

private fun ByteArray.putLong(at: Int, value: Long) {
    for (i in 0 until 8) this[at + i] = (value ushr (56 - 8 * i)).toByte()
}

private fun ByteArray.getInt(at: Int): Int {
    var result = 0
    for (i in 0 until 4) result = (result shl 8) or (this[at + i].toInt() and 0xff)
    return result
}

private fun ByteArray.getLong(at: Int): Long {
    var result = 0L
    for (i in 0 until 8) result = (result shl 8) or (this[at + i].toLong() and 0xff)
    return result
}

object ControlClient {
    /**
     * Zaman aşımında `CancellationException` değil [IllegalStateException] fırlatır; böylece çağıranlar
     * (iptal ile karışmadan) hatayı yakalayıp kullanıcıya gösterebilir.
     */
    suspend fun open(
        selector: SelectorManager,
        host: String,
        port: Int,
        timeout: Duration = 5_000.milliseconds,
    ): ControlConnection {
        val socket = withTimeoutOrNull(timeout) {
            aSocket(selector).tcp().connect(InetSocketAddress(host, port))
        } ?: throw IllegalStateException("$host adresine bağlanılamadı (zaman aşımı)")
        return ControlConnection(socket)
    }
}

/** Gelen her TCP bağlantısı için [onConnection]'ı ayrı bir coroutine'de çalıştırır. */
class ControlServer(
    private val selector: SelectorManager,
    private val port: Int,
) {
    /** İptal edilene kadar çalışır. Port doluysa bind sırasında fırlatır. */
    suspend fun run(onConnection: suspend (ControlConnection) -> Unit) {
        // Windows'ta SO_REUSEADDR, aynı portu İKİ uygulamanın birden dinlemesine izin verir (bağlantılar rastgele birine
        // gider: eski/gizli bir kopya Hello'ya yanıt vermez ya da onay kutusunu görünmez pencerede açar). Orada kapalı
        // tutulur; port doluysa "Sunucu başlatılamadı" hatası görünür. Diğer sistemlerde yeniden başlatmayı kolaylaştırır.
        val windows = org.percin.ultimatelink.localDeviceDescriptor().platform == org.percin.ultimatelink.protocol.DevicePlatform.WINDOWS
        val server = aSocket(selector).tcp().bind(InetSocketAddress("0.0.0.0", port)) {
            reuseAddress = !windows
        }
        try {
            val active = MutableStateFlow<Map<String, Int>>(emptyMap())
            coroutineScope {
                while (true) {
                    // Tek bir kabul hatası (ör. karşı taraf hemen vazgeçti, dosya tanıtıcısı kalmadı) sunucuyu durdurmasın.
                    val socket = try {
                        server.accept()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        if (server.socketContext.isCompleted) throw e
                        ServerLog.add("Bağlantı kabul edilemedi: ${e.describe()}")
                        delay(500.milliseconds)
                        continue
                    }
                    val address = socket.remoteAddress.peerIp() ?: ""
                    val snapshot = active.value
                    if (snapshot.values.sum() >= MAX_CONNECTIONS || (snapshot[address] ?: 0) >= MAX_PER_ADDRESS) {
                        ServerLog.add("$address: bağlantı sınırı aşıldı, kapatıldı (aktif ${snapshot[address] ?: 0})")
                        runCatching { socket.close() }
                        continue
                    }
                    ServerLog.add("$address: TCP bağlantısı kabul edildi (yerel uç ${socket.localAddress.peerIp() ?: "?"})")
                    active.update { it + (address to ((it[address] ?: 0) + 1)) }
                    launch {
                        try {
                            onConnection(ControlConnection(socket, HOST_MAX_PACKET))
                        } finally {
                            active.update { map ->
                                val left = (map[address] ?: 1) - 1
                                if (left <= 0) map - address else map + (address to left)
                            }
                        }
                    }
                }
            }
        } finally {
            server.close()
        }
    }
}

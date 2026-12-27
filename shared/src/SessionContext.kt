package org.percin.ultimatelink

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.percin.ultimatelink.net.ControlConnection
import org.percin.ultimatelink.protocol.DeviceInfo
import org.percin.ultimatelink.protocol.Message

/** Bir istekte PIN için tanınan deneme sayısı. */
internal const val MAX_PIN_ATTEMPTS = 3

/** [HostSession] ile [ViewerSession]'ın paylaştığı durum: uygulama kapsamı, durum satırı ve tek oturumluk yer. */
internal class SessionContext(val self: DeviceInfo, val scope: CoroutineScope) {
    val status = MutableStateFlow("Başlatılıyor…")
    val session = MutableStateFlow<ActiveSession?>(null)

    /** Oturum yerini atomik alır; başka bir oturum açıksa `false`. */
    fun claim(active: ActiveSession): Boolean = session.compareAndSet(null, active)

    fun release(active: ActiveSession) = session.update { if (it === active) null else it }

    /** Sinyalleşme mesajlarını sırayla gönderen kuyruk (teklif ICE adaylarından önce gitmeli). Kapatılınca biter. */
    fun signalQueue(connection: ControlConnection): Channel<Message> {
        val queue = Channel<Message>(Channel.UNLIMITED)
        scope.launch {
            for (message in queue) runCatching { connection.send(message) }
        }
        return queue
    }
}

/** Gönderilemezse bağlantıyı kapatır ve `false` döner: oturumun ana döngüsü kopuşu görüp temizler. */
internal suspend fun ControlConnection.sendOrClose(message: Message): Boolean = try {
    send(message)
    true
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    close()
    false
}

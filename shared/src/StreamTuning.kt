package org.percin.ultimatelink

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.percin.ultimatelink.net.ControlConnection
import org.percin.ultimatelink.protocol.Frame
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

// JPEG yedek yolu: ekran akışının ayarları ve gönderim döngüsü (WebRTC kurulamazsa kullanılır).

/** Hedef kare aralığı: ~30 kare/sn (üst sınır; ağ yavaşsa ack penceresi hızı kendiliğinden düşürür). */
private val FRAME_INTERVAL = 33.milliseconds

/** Ack beklemeden uçuşta tutulabilecek en fazla kare. */
private const val MAX_IN_FLIGHT = 2

/** Kalite seviyeleri (genişlik, JPEG kalitesi). Ağ hızına göre bir basamak inip çıkılır. */
private class QualityLevel(val maxWidth: Int, val quality: Float)

private val QUALITY_LEVELS = listOf(
    QualityLevel(960, 0.55f),
    QualityLevel(1280, 0.70f),
    QualityLevel(1600, 0.80f),
    QualityLevel(1920, 0.85f),
)
private const val START_LEVEL = 2

/** Ack gidiş-dönüşü bundan uzunsa kalite düşer, art arda [FAST_ACKS_TO_RAISE] kez bundan kısaysa artar. */
// Ölçülen süre kareyi gönderme süresini de içerir (büyük karede yüzlerce ms normaldir): eşikler cömert tutulur.
private val SLOW_RTT = 700.milliseconds
private val FAST_RTT = 300.milliseconds
private const val FAST_ACKS_TO_RAISE = 6

/** Ekran bu süre değişmeden kalırsa bir kez yüksek kaliteli kare gönderilir. */
private val STATIC_REFINE_AFTER = 500.milliseconds
private val REFINE_LEVEL = QualityLevel(1920, 0.92f)

/**
 * Host tarafı: ekranı yakalayıp kare kare gönderir. İptal edilene ya da bağlantı kopana kadar sürer.
 *
 * Üç aşamalı boru hattı: yakalama+kodlama (bu coroutine) → gönderim → ack işleme. Böylece bir
 * kare ağa giderken sonraki yakalanır. Akış denetimi: en fazla [MAX_IN_FLIGHT] kare onaysız
 * uçuşta tutulur; ack süresi uzunsa kalite seviyesi düşer, kısaysa yükselir. Ekran değişmediyse
 * kare gönderilmez; bir süre durağan kalırsa tek bir yüksek kaliteli kare gönderilir.
 */
internal suspend fun streamScreen(capturer: ScreenCapturer, connection: ControlConnection, acks: Channel<Long>) {
    class Sent(val at: TimeMark, val adapt: Boolean)
    class Outgoing(val frame: EncodedFrame, val adapt: Boolean)

    try {
        coroutineScope {
            // Durum, atomik güncellenen akışlarda tutulur: ack ve gönderim ayrı coroutine'lerde çalışır.
            val level = MutableStateFlow(START_LEVEL)
            val sent = MutableStateFlow<Map<Long, Sent>>(emptyMap())
            val ready = Channel<Outgoing>(Channel.CONFLATED) // Her zaman en yeni kare gönderilir.

            // Ack işleme: uçuştaki kareyi düşer, gidiş-dönüş süresine göre seviyeyi ayarlar.
            launch {
                var fastAcks = 0
                for (ackSeq in acks) {
                    val entry = sent.value[ackSeq] ?: continue
                    sent.update { it - ackSeq }
                    if (!entry.adapt) continue
                    val rtt = entry.at.elapsedNow()
                    if (rtt > SLOW_RTT) {
                        fastAcks = 0
                        level.update { (it - 1).coerceAtLeast(0) }
                    } else if (rtt < FAST_RTT) {
                        if (++fastAcks >= FAST_ACKS_TO_RAISE) {
                            fastAcks = 0
                            level.update { (it + 1).coerceAtMost(QUALITY_LEVELS.lastIndex) }
                        }
                    } else {
                        fastAcks = 0
                    }
                }
            }

            // Gönderim: numara verir, uçuşa yazar, ikili paket olarak yollar.
            launch {
                var seq = 0L
                for (out in ready) {
                    val id = seq++
                    sent.update { it + (id to Sent(TimeSource.Monotonic.markNow(), out.adapt)) }
                    connection.send(Frame(id, out.frame.width, out.frame.height, out.frame.jpeg))
                }
            }

            var idleSince: TimeMark? = null
            var refined = false
            while (true) {
                val started = TimeSource.Monotonic.markNow()

                // Pencere doluysa bir ack bekle. Hiç gelmezse (ack göndermeyen izleyici) pencereyi sıfırla.
                if (sent.value.size >= MAX_IN_FLIGHT) {
                    withTimeoutOrNull(1_500) { sent.first { it.size < MAX_IN_FLIGHT } }
                        ?: sent.update { emptyMap() }
                    continue
                }

                val current = QUALITY_LEVELS[level.value]
                val frame = capturer.capture(current.maxWidth, current.quality, force = false)
                if (frame != null) {
                    idleSince = null
                    refined = false
                    ready.send(Outgoing(frame, adapt = true))
                } else {
                    val since = idleSince ?: TimeSource.Monotonic.markNow().also { idleSince = it }
                    if (!refined && since.elapsedNow() >= STATIC_REFINE_AFTER) {
                        refined = true
                        capturer.capture(REFINE_LEVEL.maxWidth, REFINE_LEVEL.quality, force = true)
                            ?.let { ready.send(Outgoing(it, adapt = false)) }
                    }
                }

                val wait = FRAME_INTERVAL - started.elapsedNow()
                delay(if (wait > 1.milliseconds) wait else 1.milliseconds)
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        // Yakalama ya da gönderme başarısız: bağlantıyı kapat, serve() döngüsü sonlanıp oturumu temizler.
        connection.close()
    } finally {
        capturer.close()
    }
}

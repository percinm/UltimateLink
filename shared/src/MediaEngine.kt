package org.percin.ultimatelink

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.updateAndGet
import org.percin.ultimatelink.protocol.Message

private val NO_AUDIO: StateFlow<Boolean> = MutableStateFlow(false)

enum class MediaState { CONNECTED, FAILED }

/** Açık bir WebRTC eşi. Sinyalleşme mesajlarını ([RtcOffer], [RtcAnswer], [RtcIce]) [handleSignal] alır. */
interface MediaPeer {
    fun handleSignal(message: Message)

    /** İzleyici: karşıdan gelen ses parçasını açar (`true`) ya da kapatır. Ses desteklemeyen eşte etkisizdir. */
    fun setAudioEnabled(enabled: Boolean) {}

    /** Host: [MediaTuning.quality] değişti, açık yayına uygula. */
    fun applyQuality() {}

    /** Host: paylaşılacak ekran değişti, yakalamayı bağlantıyı koparmadan ona geçir. */
    fun screenChanged() {}

    /** İzleyici: karşıdan bir ses parçası geldi mi? */
    val hasAudio: StateFlow<Boolean> get() = NO_AUDIO

    fun close()
}

/** Bu cihaz ekranını WebRTC ile gönderebilir mi (native kütüphane yüklenebiliyor mu)? */
expect fun isWebRtcHostSupported(): Boolean

/** Bu cihaz WebRTC ile görüntü alıp bitmap'e çevirebilir mi? */
expect fun isWebRtcViewerSupported(): Boolean

/** Bu cihazın donanımla çözebildiği video biçimleri (ör. "AV1", "H264"); bilinmiyorsa boş. */
expect fun hardwareVideoDecoders(): List<String>

/**
 * Host eşi: ekranı yakalayıp teklifi üretir ve [onSignal] ile gönderir. Başlatılamazsa `null`.
 * Geri çağrılar herhangi bir iş parçacığından gelebilir. [screen] verilirse ana yayına ek olarak yalnızca o ekranı,
 * sessiz gönderir (ayrı pencere); desteklemeyen platformda `null`.
 */
expect fun createMediaHost(onSignal: (Message) -> Unit, onState: (MediaState) -> Unit, screen: String? = null): MediaPeer?

/**
 * İzleyici eşi: gelen teklife cevap üretir. Görüntüyü platforma göre iki yoldan verir:
 * bitmap çeviren platformlar (masaüstü) [onFrame] ile (bitmap, bilgi metni); yerel video yüzeyi
 * çizen platformlar (Android) [onNativeVideo] ile (genişlik, yükseklik, bilgi metni) yalnızca boyut bildirir
 * ve görüntüyü `RemoteVideoSurface` çizer. Başlatılamazsa `null`. [extra]: ayrı penceredeki ek yayın (yalnızca masaüstü).
 */
expect fun createMediaViewer(
    onSignal: (Message) -> Unit,
    onFrame: (ScreenFrame, String) -> Unit,
    onNativeVideo: (Int, Int, String) -> Unit,
    onState: (MediaState) -> Unit,
    extra: Boolean = false,
): MediaPeer?

/**
 * WebRTC adımlarını, hatalarını ve canlı istatistiklerini ekranda göstermek için. Kütüphane geri
 * çağrıları sessizce hata yutabildiğinden, "bağlandı ama video yok" ya da "arada 3-4 kareye düşüyor"
 * gibi durumlar buradan teşhis edilir. Satırlar: bilgi (boyut/kare hızı), son 4 adım, istatistik.
 */
object MediaDiagnostics {
    // Birden çok iş parçacığından çağrılır; ortak kodda @Synchronized kullanılamadığından
    // durum değişmez bir kayıt olarak StateFlow içinde atomik güncellenir.
    private data class State(val lines: List<String> = emptyList(), val info: String = "", val stats: String = "")

    private val state = MutableStateFlow(State())

    var onChange: (String) -> Unit = {}

    fun report(text: String) = publish(state.updateAndGet { it.copy(lines = (it.lines + text).takeLast(3)) })

    fun setInfo(text: String) = publish(state.updateAndGet { it.copy(info = text) })

    fun setStats(text: String) = publish(state.updateAndGet { it.copy(stats = text) })

    fun clear() {
        state.value = State()
    }

    private fun publish(current: State) {
        onChange((listOf(current.info) + current.lines + current.stats).filter { it.isNotBlank() }.joinToString("\n"))
    }
}

/**
 * Bir WebRTC istatistik raporunu (tür + alanlar) tek satıra özetler. Gönderen (host): kare hızı, bit hızı,
 * kalite sınırlama nedeni (cpu / bandwidth / none), gidiş-dönüş süresi. Alan (izleyici): kare hızı, bit hızı,
 * kayıp paket, düşen kare, titreşim (jitter).
 */
class StatsSummarizer(private val host: Boolean) {
    private var lastBytes: Double? = null
    private var lastDropped: Double? = null
    private var lastMark: kotlin.time.TimeMark? = null

    fun summarize(entries: List<Pair<String, Map<String, Any?>>>): String {
        fun type(entry: Pair<String, Map<String, Any?>>) = entry.first.lowercase().replace('_', '-')
        fun num(map: Map<String, Any?>, key: String): Double? =
            (map[key] as? Number)?.toDouble() ?: (map[key] as? String)?.toDoubleOrNull()
        fun one(value: Double?): String = if (value == null) "?" else ((value * 10).toLong() / 10.0).toString()

        val wanted = if (host) "outbound-rtp" else "inbound-rtp"
        val rtp = entries.firstOrNull {
            type(it) == wanted && ((it.second["kind"] ?: it.second["mediaType"]) == "video")
        }?.second ?: return ""

        val bytes = num(rtp, if (host) "bytesSent" else "bytesReceived")
        val now = kotlin.time.TimeSource.Monotonic.markNow()
        var mbps: Double? = null
        val previousBytes = lastBytes
        val previousMark = lastMark
        if (bytes != null && previousBytes != null && previousMark != null) {
            val seconds = previousMark.elapsedNow().inWholeMilliseconds / 1000.0
            if (seconds > 0.2) mbps = (bytes - previousBytes) * 8 / seconds / 1_000_000
        }
        lastBytes = bytes
        lastMark = now

        val fps = num(rtp, "framesPerSecond")
        val codec = entries.firstNotNullOfOrNull { (it.second["mimeType"] as? String)?.takeIf { type -> type.startsWith("video/") } }
            ?.removePrefix("video/") ?: "?"
        return if (host) {
            val remote = entries.firstOrNull { type(it) == "remote-inbound-rtp" }?.second
            val rtt = remote?.let { num(it, "roundTripTime") }?.let { it * 1000 }
            val encodeMs = num(rtp, "totalEncodeTime")?.let { total -> num(rtp, "framesEncoded")?.takeIf { it > 0 }?.let { total * 1000 / it } }
            "gönderim: ${one(fps)} kare/sn • ${one(mbps)} Mbps • sınır: ${rtp["qualityLimitationReason"] ?: "?"} • RTT ${one(rtt)} ms • $codec (${rtp["encoderImplementation"] ?: "?"}, kare başına ${one(encodeMs)} ms)"
        } else {
            val jitter = num(rtp, "jitter")?.let { it * 1000 }
            val dropped = num(rtp, "framesDropped")
            val recent = dropped?.let { it - (lastDropped ?: it) }
            lastDropped = dropped
            "alım: ${one(fps)} kare/sn • ${one(mbps)} Mbps • kayıp paket ${one(num(rtp, "packetsLost"))} • " +
                "düşen kare ${one(dropped)} (son 2 sn: ${one(recent)}) • jitter ${one(jitter)} ms • $codec (${rtp["decoderImplementation"] ?: "?"})"
        }
    }
}

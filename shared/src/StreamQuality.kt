package org.percin.ultimatelink

/**
 * Görüntü kalitesi profili. İzleyici (görüntüyü alan cihaz) seçer, `SessionRequest.quality` ile host'a gider;
 * host WebRTC göndericisini ona göre kurar. Oturum açıkken değişirse `StreamQualityEvent` ile hemen uygulanır.
 *
 * Neden gerekli: libwebrtc tek bir video akışı için, uygulama bir üst sınır vermedikçe 960×540 üstünde yaklaşık
 * 2,5 Mbps'de durur. `PeerConnection.setBitrate` yalnızca bağlantı tahmincisinin sınırını açar, akışın kendi sınırını açmaz;
 * bu yüzden hareketli içerikte (kaydırma, video) görüntü bloklaşır ve kare hızı düşerdi. Aynı üst sınır göndericinin
 * kodlama parametresine de ([maxBitrateBps]) yazılır.
 */
enum class StreamQuality(
    val id: String,
    val label: String,
    val detail: String,
    /** Bağlantı tahmincisinin başlangıç bit hızı (bit/sn). */
    val startBitrateBps: Int,
    /** Hem bağlantı tahmincisinin hem kodlayıcının üst sınırı (bit/sn). */
    val maxBitrateBps: Int,
    /**
     * Bant ya da işlemci yetmediğinde: `true` kare hızını korur (çözünürlük düşer), `false` çözünürlüğü korur (kare hızı
     * düşer), `null` kütüphanenin varsayılanına bırakır (Android host'ta kare hızı korunur, eskisi gibi).
     */
    val keepFramerate: Boolean?,
) {
    SMOOTH(
        id = "smooth",
        label = "Akıcı",
        detail = "Düşük bant ve düşük gecikme: en çok 5 Mbps, bant yetmezse çözünürlük düşer ama kare hızı korunur. Zayıf Wi-Fi'da ya da mobil hotspot'ta.",
        startBitrateBps = 2_500_000,
        maxBitrateBps = 5_000_000,
        keepFramerate = true,
    ),
    BALANCED(
        id = "balanced",
        label = "Dengeli",
        detail = "Çoğu ev ağı için: en çok 12 Mbps. Metin keskin kalır, hareketli içerik (video, kaydırma) akıcı olur.",
        startBitrateBps = 5_000_000,
        maxBitrateBps = 12_000_000,
        keepFramerate = null,
    ),
    HIGH(
        id = "high",
        label = "Yüksek kalite",
        detail = "İyi Wi-Fi ya da kablo için: en çok 40 Mbps, çözünürlük korunur. Hareketli sahnelerde en az bloklaşma; ağ yetmezse kare hızı düşebilir.",
        startBitrateBps = 8_000_000,
        maxBitrateBps = 40_000_000,
        keepFramerate = false,
    ),
    ;

    /** Gösterim için, Mbps. */
    val startMbps: Int get() = startBitrateBps / 1_000_000
    val maxMbps: Int get() = maxBitrateBps / 1_000_000

    companion object {
        fun fromId(id: String?): StreamQuality? = entries.firstOrNull { it.id == id }
    }
}

/**
 * Host'ta, medya eşi kurulmadan hemen önce `AppController` tarafından ayarlanır. Platforma özel `createMediaHost`
 * imzalarına (iOS dahil) dokunmamak için ortak bir değerle verilir; aynı anda tek oturum olduğundan yarış yoktur.
 */
object MediaTuning {
    @kotlin.concurrent.Volatile
    var quality: StreamQuality = StreamQuality.BALANCED

    /** İzleyicinin donanımla çözebildiği video biçimleri (`SessionRequest.hardwareDecoders`); eski sürümde boş. */
    @kotlin.concurrent.Volatile
    var viewerDecoders: List<String> = emptyList()
}

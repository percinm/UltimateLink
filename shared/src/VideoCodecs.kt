package org.percin.ultimatelink

/**
 * WebRTC yayınının video biçimi. Kütüphane kendi haline bırakılırsa VP8'i işlemciyle kodlar; bu hem yavaştır hem de
 * işlemci doluyken kare düşürür. Bu yüzden iki tarafın da donanımla desteklediği en iyi biçim öne alınır.
 *
 * H.265 bilerek yok: patent lisansına tabidir. AV1 daha iyi sıkıştırır ve ücretsizdir.
 */
object VideoCodecs {
    /** En iyiden başlayarak. Burada olmayanlar (VP8 vb.) kütüphanenin kendi sırasıyla arkadan gelir. */
    private val PREFERENCE = listOf("AV1", "H264")

    /**
     * Öne alınacak biçimler. Yalnızca host donanımla kodlayabiliyor ve izleyici donanımla çözebiliyorsa: ör. AV1'i
     * işlemciyle çözen bir telefon, VP8'den daha kötü durumda kalırdı. İzleyici bildirmediyse (eski sürüm) boştur.
     */
    fun preferred(hostEncoders: Collection<String>, viewerDecoders: Collection<String>): List<String> =
        PREFERENCE.filter { codec ->
            hostEncoders.any { it.equals(codec, ignoreCase = true) } && viewerDecoders.any { it.equals(codec, ignoreCase = true) }
        }

    /** [codecs]'i [preferred] öne gelecek şekilde sıralar; hiçbiri çıkarılmaz ki öndeki kurulamazsa sıradaki kullanılsın. */
    fun <T> order(codecs: List<T>, preferred: List<String>, name: (T) -> String): List<T> =
        codecs.sortedBy { codec ->
            preferred.indexOfFirst { it.equals(name(codec), ignoreCase = true) }.let { if (it < 0) preferred.size else it }
        }

    private val H264_LEVEL = Regex("(profile-level-id=[0-9a-fA-F]{4})[0-9a-fA-F]{2}")

    /**
     * SDP'deki H.264 seviyesini 5.2'ye (4K'ya kadar) çıkarır. WebRTC 3.1 (720p) bildirir; Mac'in kodlayıcısı buna harfiyen uyar,
     * 1080p'yi reddeder ve kütüphane sessizce işlemciyle VP8'e döner. Çözücüler seviyeye değil gelen akışa bakar.
     */
    fun raiseH264Level(sdp: String): String = H264_LEVEL.replace(sdp) { it.groupValues[1] + "34" }
}

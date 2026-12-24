package org.percin.ultimatelink

/**
 * WebRTC'nin bant genişliği tahmincisi varsayılan olarak düşük bit hızıyla (~300 kbps) başlayıp
 * birkaç saniyede yükselir; ekran paylaşımında bu "başta yavaş, sonra hızlı" görüntü demek.
 * Video codec'lerinin fmtp satırlarına başlangıç/üst bit hızı ipuçları ekleyerek LAN'da
 * baştan yüksek kaliteyle başlanır. Gönderen taraf, karşının SDP'sindeki ipuçlarını kullandığından
 * hem teklif hem cevap bu işlemden geçirilir. Birimler kbps.
 */
object SdpTuning {
    /**
     * Kapalı: bu düzenlemeyle eklenen sürümde bağlantı kurulduğu halde video gelmedi (Android ↔ masaüstü).
     * Neden olduğu doğrulanana kadar SDP'ye dokunulmaz.
     */
    const val ENABLED = false

    /**
     * PeerConnection'ın kendi bit hızı ipucu (SDP'ye dokunmaz): başlangıç ~4 Mbps, üst sınır 8 Mbps (yüksek jitter görüldüğü için temkinli).
     * Gönderen (host) tarafında, bağlantı "çağrısı" oluştuktan sonra uygulanır. Alt sınır verilmez.
     */
    const val API_HINTS_ENABLED = true
    const val START_BITRATE_BPS = 4_000_000
    const val MAX_BITRATE_BPS = 8_000_000

    private const val PARAMS = "x-google-start-bitrate=5000;x-google-max-bitrate=20000"
    private val VIDEO_CODECS = setOf("VP8", "VP9", "H264", "H265", "AV1", "AV1X")

    fun boostVideoBitrate(sdp: String): String {
        if (!ENABLED) return sdp
        val lineBreak = if (sdp.contains("\r\n")) "\r\n" else "\n"
        val lines = sdp.split(lineBreak)

        fun sectionOf(line: String, current: String): String =
            if (line.startsWith("m=")) line.substring(2).substringBefore(' ') else current

        // 1. geçiş: video bölümündeki gerçek video codec'lerinin yük türleri (rtx/red/ulpfec hariç).
        val videoTypes = mutableSetOf<String>()
        val hasFmtp = mutableSetOf<String>()
        var section = ""
        for (line in lines) {
            section = sectionOf(line, section)
            if (section != "video") continue
            if (line.startsWith("a=rtpmap:")) {
                val type = line.substringAfter("a=rtpmap:").substringBefore(' ')
                val codec = line.substringAfter(' ').substringBefore('/').uppercase()
                if (codec in VIDEO_CODECS) videoTypes += type
            } else if (line.startsWith("a=fmtp:")) {
                hasFmtp += line.substringAfter("a=fmtp:").substringBefore(' ')
            }
        }

        // 2. geçiş: mevcut fmtp satırına ekle; fmtp'si olmayan codec için rtpmap'in ardına yeni satır koy.
        val result = ArrayList<String>(lines.size + videoTypes.size)
        section = ""
        for (line in lines) {
            section = sectionOf(line, section)
            if (section == "video" && line.startsWith("a=fmtp:")) {
                val type = line.substringAfter("a=fmtp:").substringBefore(' ')
                if (type in videoTypes && !line.contains("x-google-start-bitrate")) {
                    result += "$line;$PARAMS"
                    continue
                }
            }
            result += line
            if (section == "video" && line.startsWith("a=rtpmap:")) {
                val type = line.substringAfter("a=rtpmap:").substringBefore(' ')
                if (type in videoTypes && type !in hasFmtp) result += "a=fmtp:$type $PARAMS"
            }
        }
        return result.joinToString(lineBreak)
    }
}

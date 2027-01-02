package org.percin.ultimatelink

/**
 * Host'ta yakalamanın sessizce durduğunu anlar. İşletim sistemi yakalamayı kesebilir (macOS'ta ScreenCaptureKit);
 * kontrol bağlantısı ve WebRTC açık kaldığından izleyicide son görüntü donar ve oturum sağlam görünür. Masaüstünde
 * kaynak durağan ekranda da kare verir: kare sayısı artmıyorsa yakalama durmuştur.
 */
internal class CaptureWatch {
    enum class Step { NONE, RESTART, RECOVERED }

    /** Üst üste başarısız yeniden başlatma sayısı. */
    var attempts = 0
        private set

    private var last: Long? = null
    private var idle = 0

    /** Her istatistik turunda çağrılır. [frames]: kaynağın şimdiye kadarki kare sayısı (bilinmiyorsa `null`), [ended]: kaynak bitti. */
    fun sample(frames: Long?, ended: Boolean): Step {
        val moved = !ended && (frames == null || frames != last)
        last = frames
        if (moved) {
            idle = 0
            if (attempts == 0) return Step.NONE
            attempts = 0
            return Step.RECOVERED
        }
        idle++
        // Art arda başarısız olursa aralık açılır (en çok 15 tur).
        if (idle < ((if (ended) 1 else STALLED_SAMPLES) + attempts * 2).coerceAtMost(15)) return Step.NONE
        idle = 0
        attempts++
        return Step.RESTART
    }

    private companion object {
        const val STALLED_SAMPLES = 3
    }
}

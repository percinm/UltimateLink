package org.percin.ultimatelink

import androidx.compose.ui.graphics.ImageBitmap

/** Yakalanmış ve JPEG olarak kodlanmış bir ekran karesi. */
class EncodedFrame(val width: Int, val height: Int, val jpeg: ByteArray)

interface ScreenCapturer {
    /**
     * Ekranın o anki görüntüsünü alır. Hata durumunda fırlatabilir; akış durdurulur.
     * [maxWidth]: kare bu genişliği aşıyorsa küçültülür. [quality]: JPEG kalitesi (0..1).
     * Ekran önceki karedan değişmediyse ve [force] false ise `null` döner (gönderilecek bir şey yok).
     */
    suspend fun capture(maxWidth: Int, quality: Float, force: Boolean): EncodedFrame?

    fun close()
}

/**
 * Bu cihaz ekranını paylaşabiliyorsa bir yakalayıcı döndürür, değilse `null`.
 * Şimdilik yalnızca masaüstü (JVM). Android (MediaProjection) ve iOS (ReplayKit) sonraki fazlarda.
 */
expect fun createScreenCapturer(): ScreenCapturer?

/** JPEG/PNG baytlarını Compose'da çizilebilir bitmap'e çevirir. Bozuk veride `null`. */
expect fun decodeImage(bytes: ByteArray): ImageBitmap?

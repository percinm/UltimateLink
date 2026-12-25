package org.percin.ultimatelink

import kotlin.time.Duration.Companion.milliseconds

// Ekran akışının (JPEG yedek yolu) ayarları. AppController'dan ayrıldı; değerler değişmedi.

/** Hedef kare aralığı: ~30 kare/sn (üst sınır; ağ yavaşsa ack penceresi hızı kendiliğinden düşürür). */
internal val FRAME_INTERVAL = 33.milliseconds

/** Ack beklemeden uçuşta tutulabilecek en fazla kare. */
internal const val MAX_IN_FLIGHT = 2

/** Kalite seviyeleri (genişlik, JPEG kalitesi). Ağ hızına göre bir basamak inip çıkılır. */
internal class QualityLevel(val maxWidth: Int, val quality: Float)

internal val QUALITY_LEVELS = listOf(
    QualityLevel(960, 0.55f),
    QualityLevel(1280, 0.70f),
    QualityLevel(1600, 0.80f),
    QualityLevel(1920, 0.85f),
)
internal const val START_LEVEL = 2

/** Ack gidiş-dönüşü bundan uzunsa kalite düşer, art arda [FAST_ACKS_TO_RAISE] kez bundan kısaysa artar. */
// Ölçülen süre kareyi gönderme süresini de içerir (büyük karede yüzlerce ms normaldir): eşikler cömert tutulur.
internal val SLOW_RTT = 700.milliseconds
internal val FAST_RTT = 300.milliseconds
internal const val FAST_ACKS_TO_RAISE = 6

/** Ekran bu süre değişmeden kalırsa bir kez yüksek kaliteli kare gönderilir. */
internal val STATIC_REFINE_AFTER = 500.milliseconds
internal val REFINE_LEVEL = QualityLevel(1920, 0.92f)

package org.percin.ultimatelink

/** Erişilebilirlik servisinin (androidApp) sağladığı girdi yetenekleri. Servis bağlanınca [AndroidInput.service] dolar. */
interface AndroidInputService {
    /** Tek parmak hareketi: piksel noktaları ve toplam süre. Tek nokta dokunma/uzun basmadır. */
    fun stroke(points: List<Pair<Float, Float>>, durationMs: Long)

    /** Odaktaki metin alanına imleç konumuna metin ekler. */
    fun typeText(text: String)

    /** İmleçten önceki karakteri (ya da seçimi) siler. */
    fun backspace()

    fun enter()

    fun global(key: GlobalKey)
}

enum class GlobalKey { BACK, HOME, RECENTS }

object AndroidInput {
    @Volatile
    var service: AndroidInputService? = null
}

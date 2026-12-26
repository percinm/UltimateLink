package org.percin.ultimatelink

import org.percin.ultimatelink.net.ServerLog

/**
 * Göndericinin (`RTCRtpSender`) kodlama parametrelerini ayarlar: akışın bit hızı üst sınırı ve (profilde istenmişse)
 * bant yetmediğinde neyin feda edileceği. webrtc-java'nın alan/yöntem adlarına derleme zamanında bağlı değildir
 * (yansıma): sınıf yapısı beklenenden farklıysa uygulama bozulmaz, nedeni tanılamada görünür ve eski davranış sürer.
 */
internal object SenderTuning {
    /** Sonucu tek satırda döndürür (tanılama için); hiçbir koşulda istisna fırlatmaz. */
    fun apply(sender: Any?, quality: StreamQuality): String {
        if (sender == null) return "gönderici nesnesi yok"
        return try {
            val parameters = sender.javaClass.getMethod("getParameters").invoke(sender) ?: return "parametreler alınamadı"
            val encodings = encodingsOf(parameters)
            if (encodings.isEmpty()) return "kodlama listesi boş"

            val bitrateSet = encodings.count { setNumber(it, "maxBitrate", quality.maxBitrateBps.toLong()) }
            val preference = when (quality.keepFramerate) {
                true -> "MAINTAIN_FRAMERATE"
                false -> "MAINTAIN_RESOLUTION"
                null -> null
            }
            val preferenceSet = preference != null && setEnum(parameters, "degradationPreference", preference)

            val setter = sender.javaClass.methods.firstOrNull { it.name == "setParameters" && it.parameterCount == 1 }
                ?: return "setParameters yöntemi yok"
            setter.invoke(sender, parameters)

            buildString {
                append(if (bitrateSet > 0) "üst sınır ${quality.maxBitrateBps / 1_000_000} Mbps uygulandı" else "üst sınır alanı bulunamadı")
                if (preference != null) append(if (preferenceSet) ", $preference" else ", öncelik ayarlanamadı")
            }
        } catch (e: Throwable) {
            val cause = e.cause ?: e
            "uygulanamadı: ${cause.javaClass.simpleName} ${cause.message.orEmpty().take(80)}"
        }
    }

    /** Sonucu hem medya tanılamasına hem "Bağlantı olayları"na yazar. */
    fun report(sender: Any?, quality: StreamQuality, stage: String) {
        val text = "yayın profili ${quality.label} ($stage): ${apply(sender, quality)}"
        MediaDiagnostics.report(text)
        ServerLog.add(text)
    }

    private fun encodingsOf(parameters: Any): List<Any> {
        val value = runCatching { parameters.javaClass.getField("encodings").get(parameters) }.getOrNull()
            ?: runCatching { parameters.javaClass.getMethod("getEncodings").invoke(parameters) }.getOrNull()
        return when (value) {
            is Collection<*> -> value.filterNotNull()
            is Array<*> -> value.filterNotNull()
            else -> emptyList()
        }
    }

    private fun setterName(name: String) = "set" + name.replaceFirstChar { it.uppercase() }

    /** Sayı alanını (Integer/Long/Double, ilkel ya da sarmalanmış) genel alan ya da set yöntemiyle yazar. */
    private fun setNumber(target: Any, name: String, value: Long): Boolean {
        fun convert(type: Class<*>): Any = when (type) {
            Int::class.javaPrimitiveType, Int::class.javaObjectType -> value.toInt()
            Long::class.javaPrimitiveType, Long::class.javaObjectType -> value
            Double::class.javaPrimitiveType, Double::class.javaObjectType -> value.toDouble()
            else -> error("beklenmeyen tür ${type.name}")
        }
        val viaField = runCatching {
            val field = target.javaClass.getField(name)
            field.set(target, convert(field.type))
        }.isSuccess
        if (viaField) return true
        return runCatching {
            val setter = target.javaClass.methods.first { it.name == setterName(name) && it.parameterCount == 1 }
            setter.invoke(target, convert(setter.parameterTypes[0]))
        }.isSuccess
    }

    /** Sabitin adıyla (ör. MAINTAIN_FRAMERATE) enum değerini genel alan ya da set yöntemiyle yazar. */
    private fun setEnum(target: Any, name: String, constant: String): Boolean {
        fun pick(type: Class<*>): Any = type.enumConstants?.firstOrNull { (it as Enum<*>).name == constant }
            ?: error("sabit yok: $constant")
        val viaField = runCatching {
            val field = target.javaClass.getField(name)
            field.set(target, pick(field.type))
        }.isSuccess
        if (viaField) return true
        return runCatching {
            val setter = target.javaClass.methods.first { it.name == setterName(name) && it.parameterCount == 1 }
            setter.invoke(target, pick(setter.parameterTypes[0]))
        }.isSuccess
    }
}

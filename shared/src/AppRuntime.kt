package org.percin.ultimatelink

/**
 * [AppController]'ın ömrünü arayüzden ayırır. Normalde arayüz kapanınca denetleyici de durur; Android'de
 * "arka planda çalış" açıkken (ön plan servisi sayesinde süreç yaşar) denetleyici canlı kalır, arayüz
 * yeniden açılınca aynı örneğe bağlanır. Böylece sunucu ve keşif, uygulama kapalıyken de çalışır.
 */
object AppRuntime {
    private var controller: AppController? = null
    private var uiCount = 0

    fun acquire(): AppController {
        uiCount++
        val existing = controller
        if (existing != null) return existing
        return AppController().also {
            controller = it
            it.start()
        }
    }

    /** Arka plan servisi başladı: arayüz olmasa da denetleyiciyi kur ve çalıştır. */
    fun startInBackground() {
        if (controller == null) controller = AppController().also { it.start() }
    }

    /** Arayüz kapandı. Arka plan ayarı açıksa denetleyici çalışmaya devam eder. */
    fun release() {
        uiCount = (uiCount - 1).coerceAtLeast(0)
        stopIfUnused()
    }

    /** Arka plan servisi durdu (ayar kapandı ya da bildirimden durduruldu): arayüz de yoksa denetleyiciyi bırak. */
    fun backgroundStopped() = stopIfUnused()

    private fun stopIfUnused() {
        if (uiCount > 0) return
        if (AppSettings.backgroundHost.value && PlatformUi.backgroundHostSupported) return
        controller?.stop()
        controller = null
    }
}

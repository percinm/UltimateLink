package org.percin.ultimatelink

import org.percin.ultimatelink.protocol.FullscreenKind
import org.percin.ultimatelink.protocol.MediaKey
import org.percin.ultimatelink.protocol.RemoteService
import org.percin.ultimatelink.protocol.PointerAction
import org.percin.ultimatelink.protocol.PointerButton
import org.percin.ultimatelink.protocol.RemotePointerEvent
import org.percin.ultimatelink.protocol.SpecialKey

/** Uzaktan gelen girdiyi bu cihazda uygular. */
interface InputInjector {
    fun inject(event: RemotePointerEvent)

    /** Metni imlecin olduğu yere yazar. */
    fun typeText(text: String)

    fun pressKey(key: SpecialKey)

    /**
     * Görüntüsüz mod (touchpad, medya tuşları) bu cihazda destekleniyor mu? Android gibi imleci
     * olmayan hedeflerde `false`; bu durumda host görüntüsüz mod isteğini reddeder.
     */
    val supportsTouchpad: Boolean get() = false

    /** Göreli fare hareketi (ekran pikseli). */
    fun moveBy(dx: Float, dy: Float) {}

    /** İmlecin bulunduğu yerde fare düğmesi bas/bırak. */
    fun button(action: PointerAction, button: PointerButton) {}

    /** Tekerlek; [amount] çentik cinsinden (kesirli olabilir), pozitif = aşağı. */
    fun scrollBy(amount: Float) {}

    /** Medya/ses tuşu. */
    fun pressMedia(key: MediaKey) {}

    /** Hazır hizmeti açar (uygulama varsa uygulama, yoksa site). Desteklenmiyorsa bir açıklama döner. */
    fun openService(service: RemoteService): String? = "Bu cihaz uygulama açmayı desteklemiyor"

    /** Tam ekran tuş kısayolu. */
    fun fullscreen(kind: FullscreenKind) {}

    /**
     * Cihazda oluşan, kullanıcının bilmesi gereken sorunları (ör. medya tuşu gönderilemedi) bildirmek için dinleyici.
     * Dinleyici izleyiciye iletilir; bağlanmazsa sorunlar sessiz kalır.
     */
    fun setProblemListener(listener: ((String) -> Unit)?) {}
}

/**
 * Bu cihaz dışarıdan girdi alabiliyorsa bir enjektör döndürür, değilse `null`.
 * Şimdilik yalnızca masaüstü (JVM). Android (AccessibilityService) Faz 4b'de; iOS mümkün değil.
 */
expect fun createInputInjector(): InputInjector?

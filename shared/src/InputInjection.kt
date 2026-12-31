package org.percin.ultimatelink

import org.percin.ultimatelink.protocol.*

/** [SpecialKey] adları [ShortcutKey] ile birebir aynıdır. */
internal fun SpecialKey.toShortcutKey(): ShortcutKey = ShortcutKey.valueOf(name)

/** Uzaktan gelen girdiyi bu cihazda uygular. */
interface InputInjector {
    fun inject(event: RemotePointerEvent)

    /** Metni imlecin olduğu yere yazar. */
    fun typeText(text: String)

    fun pressKey(key: SpecialKey)

    /** Düzenleyici tuşlu kısayol. Desteklenmiyorsa `false` döner. */
    fun pressShortcut(shortcut: RemoteShortcutEvent): Boolean = false

    /** [holdKey] destekleniyor mu? */
    val supportsHeldKeys: Boolean get() = false

    /** Tuşu basar ([down]) ya da bırakır; [shift] basışta Shift'in de basılı olduğunu bildirir. */
    fun holdKey(key: ShortcutKey, down: Boolean, shift: Boolean) {}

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

    /** [focusSearch] destekleniyor mu? */
    val supportsSearch: Boolean get() = false

    /** Öndeki tarayıcıda açık YouTube'un arama kutusuna odaklanır ve içindeki metni seçer. */
    fun focusSearch() {}

    /** Tam ekran tuş kısayolu. */
    fun fullscreen(kind: FullscreenKind) {}

    /** Tıklama ve yazıda beklemeleri kısaltır (izleyicinin ayarı). */
    fun setLowLatency(enabled: Boolean) {}

    /** Görüntüsüz oturum başladı: işaretçi uzaktan görülsün diye büyütülür; [releaseAll] geri alır. */
    fun enlargePointer() {}

    /** Oturum bitti: basılı kalmış fare düğmelerini ve tuşları bırakır (bağlantı sürükleme sırasında kopmuş olabilir). */
    fun releaseAll() {}

    /**
     * Cihazda oluşan, kullanıcının bilmesi gereken sorunları (ör. medya tuşu gönderilemedi) bildirmek için dinleyici.
     * Dinleyici izleyiciye iletilir; bağlanmazsa sorunlar sessiz kalır.
     */
    fun setProblemListener(listener: ((String) -> Unit)?) {}
}

/**
 * Bu cihaz dışarıdan girdi alabiliyorsa bir enjektör döndürür, değilse `null`.
 * Masaüstü: java.awt.Robot, Android: Erişilebilirlik servisi; iOS mümkün değil.
 */
expect fun createInputInjector(): InputInjector?

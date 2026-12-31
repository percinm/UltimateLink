package org.percin.ultimatelink

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode(val label: String) {
    SYSTEM("Sistem"),
    LIGHT("Açık"),
    DARK("Koyu"),
}

/**
 * Kullanıcının değiştirebildiği ayarlar; [PlatformStorage] ile kalıcıdır. Okuma ilk kullanımda yapılır
 * (Android'de uygulama bağlamı bu noktada hazırdır).
 */
object AppSettings {
    /** Tek ayar: açılışta [key]'den okunur, [set] ile hem akışa hem kalıcı depoya yazılır. */
    private class Setting<T>(private val key: String, read: (String?) -> T, private val write: (T) -> String) {
        private val state = MutableStateFlow(read(PlatformStorage.getString(key)))
        val flow: StateFlow<T> = state.asStateFlow()

        fun set(value: T) {
            state.value = value
            PlatformStorage.putString(key, write(value))
        }
    }

    private fun text(key: String) = Setting(key, { it.orEmpty() }, { it })

    /** Hiç yazılmamış ya da tanınmayan değer [default] sayılır. */
    private fun flag(key: String, default: Boolean) =
        Setting(key, { if (default) it != "false" else it == "true" }, { it.toString() })

    const val MAX_NAME_LENGTH = 48

    private val themeSetting = Setting(
        "setting.theme",
        { saved -> ThemeMode.entries.firstOrNull { it.name == saved } ?: ThemeMode.SYSTEM },
        { it.name },
    )
    val theme: StateFlow<ThemeMode> = themeSetting.flow

    fun setTheme(mode: ThemeMode) = themeSetting.set(mode)

    private val deviceNameSetting = text("setting.deviceName")

    /** Boşsa cihazın kendi adı kullanılır. Değişiklik, uygulama yeniden başlayınca ağda görünür. */
    val deviceName: StateFlow<String> = deviceNameSetting.flow

    fun setDeviceName(name: String) =
        deviceNameSetting.set(name.filterNot { it.isISOControl() }.trim().take(MAX_NAME_LENGTH))

    private val autoReconnectSetting = flag("setting.autoReconnect", default = true)

    /** Bağlantı beklenmedik şekilde koparsa (kayıtlı güven varsa) kendiliğinden yeniden bağlan. */
    val autoReconnect: StateFlow<Boolean> = autoReconnectSetting.flow

    fun setAutoReconnect(enabled: Boolean) = autoReconnectSetting.set(enabled)

    private val keepAwakeSetting = flag("setting.keepAwake", default = true)

    /** Oturum sürerken ekranı ve sistemi uyutma. */
    val keepAwake: StateFlow<Boolean> = keepAwakeSetting.flow

    fun setKeepAwake(enabled: Boolean) = keepAwakeSetting.set(enabled)

    private val backgroundHostSetting = flag("setting.backgroundHost", default = false)

    /** Android: uygulama kapatılsa/arka plana alınsa da cihaz bulunabilir ve bağlanılabilir kalsın (ön plan servisi). */
    val backgroundHost: StateFlow<Boolean> = backgroundHostSetting.flow

    fun setBackgroundHost(enabled: Boolean) {
        backgroundHostSetting.set(enabled)
        PlatformUi.setBackgroundHost(enabled)
    }

    private val clipboardSyncSetting = flag("setting.clipboardSync", default = true)

    /** Oturum sürerken metin panosu iki yönlü kendiliğinden eşitlenir (varsayılan açık). */
    val clipboardSync: StateFlow<Boolean> = clipboardSyncSetting.flow

    fun setClipboardSync(enabled: Boolean) = clipboardSyncSetting.set(enabled)

    private val audioMutedSetting = flag("setting.audioMuted", default = false)

    /** İzleyici tarafı: karşıdan gelen ses kapalı mı (sağ üstteki hoparlör simgesi). */
    val audioMuted: StateFlow<Boolean> = audioMutedSetting.flow

    fun setAudioMuted(muted: Boolean) = audioMutedSetting.set(muted)

    private val hostAudioDeviceSetting = text("setting.hostAudioDevice")

    /**
     * Masaüstü host: bilgisayarın sesini göndermek için kullanılacak ses GİRİŞ aygıtının adı (BlackHole, Stereo Mix,
     * "Monitor of …" gibi bir "geri döngü" aygıtı). Boşsa ses gönderilmez. Mikrofon seçilmemelidir. Yeniden başlatınca etkili olur.
     */
    val hostAudioDevice: StateFlow<String> = hostAudioDeviceSetting.flow

    fun setHostAudioDevice(name: String) = hostAudioDeviceSetting.set(name)

    private val fillScreenSetting = flag("setting.fillScreen", default = false)

    /** Uzak ekran, izleme ekranına tam sığsın (siyah kenarlı, bozulmadan) ya da kenar kalmayacak şekilde doldursun (kırpılır). */
    val fillScreen: StateFlow<Boolean> = fillScreenSetting.flow

    fun setFillScreen(fill: Boolean) = fillScreenSetting.set(fill)

    private val streamQualitySetting = Setting(
        "setting.streamQuality",
        { StreamQuality.fromId(it) ?: StreamQuality.BALANCED },
        { it.id },
    )

    /** Uzak ekranı izlerken istenen görüntü kalitesi profili; oturum isteğiyle, açık oturumda ise değişince host'a gider. */
    val streamQuality: StateFlow<StreamQuality> = streamQualitySetting.flow

    fun setStreamQuality(quality: StreamQuality) = streamQualitySetting.set(quality)

    private val lowLatencySetting = flag("setting.lowLatency", default = false)

    /**
     * İzleyici tarafı: görüntü bekletilmeden gösterilir (sonraki bağlantıda), host tıklama ve yazıda beklemeleri kısaltır
     * (hemen). Ağ düzensizse görüntü takılabilir, bu yüzden varsayılan kapalıdır.
     */
    val lowLatency: StateFlow<Boolean> = lowLatencySetting.flow

    fun setLowLatency(enabled: Boolean) = lowLatencySetting.set(enabled)

    private val compatibleCaptureSetting = flag("setting.compatibleCapture", default = false)

    /** Masaüstü host: WebRTC yerine uyumlu (JPEG, java.awt.Robot) ekran yakalama. Menü çubuğu/Dock gibi sistem öğeleri için yedek yol. */
    val compatibleCapture: StateFlow<Boolean> = compatibleCaptureSetting.flow

    fun setCompatibleCapture(enabled: Boolean) = compatibleCaptureSetting.set(enabled)
}

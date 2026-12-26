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
    private const val KEY_THEME = "setting.theme"
    private const val KEY_DEVICE_NAME = "setting.deviceName"
    private const val KEY_KEEP_AWAKE = "setting.keepAwake"
    private const val KEY_BACKGROUND_HOST = "setting.backgroundHost"
    private const val KEY_CLIPBOARD_SYNC = "setting.clipboardSync"
    private const val KEY_AUDIO_MUTED = "setting.audioMuted"
    private const val KEY_HOST_AUDIO_DEVICE = "setting.hostAudioDevice"
    private const val KEY_TRUST_NEVER_EXPIRES = "setting.trustNeverExpires"
    private const val KEY_FILL_SCREEN = "setting.fillScreen"
    private const val KEY_COMPATIBLE_CAPTURE = "setting.compatibleCapture"
    private const val KEY_AUTO_RECONNECT = "setting.autoReconnect"
    private const val KEY_STREAM_QUALITY = "setting.streamQuality"

    const val MAX_NAME_LENGTH = 48

    private val _theme = MutableStateFlow(
        PlatformStorage.getString(KEY_THEME)?.let { saved -> ThemeMode.entries.firstOrNull { it.name == saved } } ?: ThemeMode.SYSTEM,
    )
    val theme: StateFlow<ThemeMode> = _theme.asStateFlow()

    fun setTheme(mode: ThemeMode) {
        _theme.value = mode
        PlatformStorage.putString(KEY_THEME, mode.name)
    }

    /** Boşsa cihazın kendi adı kullanılır. Değişiklik, uygulama yeniden başlayınca ağda görünür. */
    private val _deviceName = MutableStateFlow(PlatformStorage.getString(KEY_DEVICE_NAME).orEmpty())
    val deviceName: StateFlow<String> = _deviceName.asStateFlow()

    fun setDeviceName(name: String) {
        val clean = name.filterNot { it.isISOControl() }.trim().take(MAX_NAME_LENGTH)
        _deviceName.value = clean
        PlatformStorage.putString(KEY_DEVICE_NAME, clean)
    }

    /** Bağlantı beklenmedik şekilde koparsa (kayıtlı güven varsa) kendiliğinden yeniden bağlan. */
    private val _autoReconnect = MutableStateFlow(PlatformStorage.getString(KEY_AUTO_RECONNECT) != "false")
    val autoReconnect: StateFlow<Boolean> = _autoReconnect.asStateFlow()

    fun setAutoReconnect(enabled: Boolean) {
        _autoReconnect.value = enabled
        PlatformStorage.putString(KEY_AUTO_RECONNECT, enabled.toString())
    }

    /** Oturum sürerken ekranı ve sistemi uyutma. */
    private val _keepAwake = MutableStateFlow(PlatformStorage.getString(KEY_KEEP_AWAKE) != "false")
    val keepAwake: StateFlow<Boolean> = _keepAwake.asStateFlow()

    /** Android: uygulama kapatılsa/arka plana alınsa da cihaz bulunabilir ve bağlanılabilir kalsın (ön plan servisi). */
    private val _backgroundHost = MutableStateFlow(PlatformStorage.getString(KEY_BACKGROUND_HOST) == "true")
    val backgroundHost: StateFlow<Boolean> = _backgroundHost.asStateFlow()

    fun setBackgroundHost(enabled: Boolean) {
        _backgroundHost.value = enabled
        PlatformStorage.putString(KEY_BACKGROUND_HOST, enabled.toString())
        PlatformUi.setBackgroundHost(enabled)
    }

    /** Oturum sürerken metin panosu iki yönlü kendiliğinden eşitlenir (varsayılan açık). */
    private val _clipboardSync = MutableStateFlow(PlatformStorage.getString(KEY_CLIPBOARD_SYNC) != "false")
    val clipboardSync: StateFlow<Boolean> = _clipboardSync.asStateFlow()

    fun setClipboardSync(enabled: Boolean) {
        _clipboardSync.value = enabled
        PlatformStorage.putString(KEY_CLIPBOARD_SYNC, enabled.toString())
    }

    /** İzleyici tarafı: karşıdan gelen ses kapalı mı (sağ üstteki hoparlör simgesi). */
    private val _audioMuted = MutableStateFlow(PlatformStorage.getString(KEY_AUDIO_MUTED) == "true")
    val audioMuted: StateFlow<Boolean> = _audioMuted.asStateFlow()

    fun setAudioMuted(muted: Boolean) {
        _audioMuted.value = muted
        PlatformStorage.putString(KEY_AUDIO_MUTED, muted.toString())
    }

    /**
     * Masaüstü host: bilgisayarın sesini göndermek için kullanılacak ses GİRİŞ aygıtının adı (BlackHole, Stereo Mix,
     * "Monitor of …" gibi bir "geri döngü" aygıtı). Boşsa ses gönderilmez. Mikrofon seçilmemelidir. Yeniden başlatınca etkili olur.
     */
    private val _hostAudioDevice = MutableStateFlow(PlatformStorage.getString(KEY_HOST_AUDIO_DEVICE).orEmpty())
    val hostAudioDevice: StateFlow<String> = _hostAudioDevice.asStateFlow()

    fun setHostAudioDevice(name: String) {
        _hostAudioDevice.value = name
        PlatformStorage.putString(KEY_HOST_AUDIO_DEVICE, name)
    }

    /** Güvenilen cihazların 90 günlük süresi dolmasın (kapalıyken kullanılmayan kayıtlar 90 günde silinir). */
    private val _trustNeverExpires = MutableStateFlow(PlatformStorage.getString(KEY_TRUST_NEVER_EXPIRES) == "true")
    val trustNeverExpires: StateFlow<Boolean> = _trustNeverExpires.asStateFlow()

    fun setTrustNeverExpires(enabled: Boolean) {
        _trustNeverExpires.value = enabled
        PlatformStorage.putString(KEY_TRUST_NEVER_EXPIRES, enabled.toString())
    }

    /** Uzak ekran, izleme ekranına tam sığsın (siyah kenarlı, bozulmadan) ya da kenar kalmayacak şekilde doldursun (kırpılır). */
    private val _fillScreen = MutableStateFlow(PlatformStorage.getString(KEY_FILL_SCREEN) == "true")
    val fillScreen: StateFlow<Boolean> = _fillScreen.asStateFlow()

    fun setFillScreen(fill: Boolean) {
        _fillScreen.value = fill
        PlatformStorage.putString(KEY_FILL_SCREEN, fill.toString())
    }

    /** Uzak ekranı izlerken istenen görüntü kalitesi profili; host'a oturum isteğiyle gider, sonraki bağlantıda geçerli olur. */
    private val _streamQuality = MutableStateFlow(
        StreamQuality.fromId(PlatformStorage.getString(KEY_STREAM_QUALITY)) ?: StreamQuality.BALANCED,
    )
    val streamQuality: StateFlow<StreamQuality> = _streamQuality.asStateFlow()

    fun setStreamQuality(quality: StreamQuality) {
        _streamQuality.value = quality
        PlatformStorage.putString(KEY_STREAM_QUALITY, quality.id)
    }

    /** Masaüstü host: WebRTC yerine uyumlu (JPEG, java.awt.Robot) ekran yakalama. Menü çubuğu/Dock gibi sistem öğeleri için yedek yol. */
    private val _compatibleCapture = MutableStateFlow(PlatformStorage.getString(KEY_COMPATIBLE_CAPTURE) == "true")
    val compatibleCapture: StateFlow<Boolean> = _compatibleCapture.asStateFlow()

    fun setCompatibleCapture(enabled: Boolean) {
        _compatibleCapture.value = enabled
        PlatformStorage.putString(KEY_COMPATIBLE_CAPTURE, enabled.toString())
    }

    fun setKeepAwake(enabled: Boolean) {
        _keepAwake.value = enabled
        PlatformStorage.putString(KEY_KEEP_AWAKE, enabled.toString())
    }
}

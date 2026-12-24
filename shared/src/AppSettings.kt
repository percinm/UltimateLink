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

    /** Oturum sürerken ekranı ve sistemi uyutma. */
    private val _keepAwake = MutableStateFlow(PlatformStorage.getString(KEY_KEEP_AWAKE) != "false")
    val keepAwake: StateFlow<Boolean> = _keepAwake.asStateFlow()

    fun setKeepAwake(enabled: Boolean) {
        _keepAwake.value = enabled
        PlatformStorage.putString(KEY_KEEP_AWAKE, enabled.toString())
    }
}

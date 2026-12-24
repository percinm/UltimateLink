package org.percin.ultimatelink

/**
 * Küçük, kalıcı anahtar-değer deposu (cihaz kimliği, güvenilen cihazlar). Platformlara göre:
 * masaüstü ~/.ultimatelink/settings.properties, Android SharedPreferences, iOS NSUserDefaults.
 */
expect object PlatformStorage {
    fun getString(key: String): String?

    fun putString(key: String, value: String)

    /**
     * Gizli değerler (güven belirteçleri) için. Android ve masaüstünde [getString] ile aynıdır (dosya/uygulama özel);
     * iOS'ta Keychain'dedir ve yedeğe girmez.
     */
    fun getSecret(key: String): String?

    fun putSecret(key: String, value: String)

    /** Şimdiki zaman (Unix epoch, ms). */
    fun nowMillis(): Long

    /** Tahmin edilemez, kriptografik olarak güçlü rastgele belirteç (en az 128 bit). */
    fun newToken(): String
}

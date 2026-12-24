package org.percin.ultimatelink

import android.content.Context
import java.util.UUID

actual object PlatformStorage {
    private val preferences
        get() = AndroidPlatform.appContext.getSharedPreferences("ultimatelink", Context.MODE_PRIVATE)

    actual fun getString(key: String): String? = preferences.getString(key, null)

    actual fun putString(key: String, value: String) {
        preferences.edit().putString(key, value).apply()
    }

    actual fun getSecret(key: String): String? = getString(key)

    actual fun putSecret(key: String, value: String) = putString(key, value)

    actual fun nowMillis(): Long = System.currentTimeMillis()

    actual fun newToken(): String = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "")
}

package org.percin.ultimatelink

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUUID
import platform.Foundation.NSUserDefaults
import platform.Foundation.create
import platform.Foundation.timeIntervalSince1970
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData
import kotlin.Boolean
import kotlin.Long
import kotlin.OptIn
import kotlin.String
import kotlin.also
import kotlin.collections.isEmpty
import kotlin.collections.plus
import kotlin.let
import kotlin.plus
import kotlin.sequences.plus
import kotlin.text.encodeToByteArray
import kotlin.text.plus
import kotlin.text.replace
import kotlin.text.toLong
import kotlin.toString
import kotlin.toULong

actual object PlatformStorage {
    private val defaults get() = NSUserDefaults.standardUserDefaults

    actual fun getString(key: String): String? = defaults.stringForKey(key)

    actual fun putString(key: String, value: String) {
        defaults.setObject(value, forKey = key)
    }

    /**
     * Gizli değerler Keychain'de durur ("bu cihaza özel": yedeğe ve başka cihaza geçmez). Eski sürümden
     * NSUserDefaults'ta kalmış bir değer bulunursa Keychain'e taşınır ve oradan silinir. Keychain yazılamazsa
     * değer saklanmaz (güvensiz yere düşülmez): sonraki bağlantı PIN ister.
     */
    actual fun getSecret(key: String): String? {
        Keychain.read(key)?.let { return it }
        val legacy = defaults.stringForKey(key) ?: return null
        if (Keychain.write(key, legacy)) defaults.removeObjectForKey(key)
        return legacy
    }

    actual fun putSecret(key: String, value: String) {
        if (Keychain.write(key, value)) defaults.removeObjectForKey(key)
    }

    actual fun nowMillis(): Long = (NSDate().timeIntervalSince1970 * 1000.0).toLong()

    // UUID v4 güvenli rastgele kaynaktan üretilir; iki tanesi 244 bit eder.
    actual fun newToken(): String = (NSUUID().UUIDString + NSUUID().UUIDString).replace("-", "")
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private object Keychain {
    private const val SERVICE = "org.percin.ultimatelink"

    private fun base(key: String) = CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr).also {
        CFDictionaryAddValue(it, kSecClass, kSecClassGenericPassword)
        CFDictionaryAddValue(it, kSecAttrService, CFBridgingRetain(SERVICE))
        CFDictionaryAddValue(it, kSecAttrAccount, CFBridgingRetain(key))
    }

    fun read(key: String): String? = memScoped {
        val query = base(key).also {
            CFDictionaryAddValue(it, kSecReturnData, kCFBooleanTrue)
            CFDictionaryAddValue(it, kSecMatchLimit, kSecMatchLimitOne)
        }
        val result = alloc<CFTypeRefVar>()
        if (SecItemCopyMatching(query, result.ptr) != errSecSuccess) return@memScoped null
        val data = CFBridgingRelease(result.value) as? NSData ?: return@memScoped null
        NSString.create(data = data, encoding = NSUTF8StringEncoding)?.toString()
    }

    fun write(key: String, value: String): Boolean {
        val bytes = value.encodeToByteArray()
        if (bytes.isEmpty()) return false
        val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
        SecItemDelete(base(key))
        val item = base(key).also {
            CFDictionaryAddValue(it, kSecValueData, CFBridgingRetain(data))
            CFDictionaryAddValue(it, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
        }
        return SecItemAdd(item, null) == errSecSuccess
    }
}

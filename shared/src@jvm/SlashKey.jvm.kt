package org.percin.ultimatelink

import com.sun.jna.Function
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer

internal interface CGKeyLib : Library {
    fun CGEventSourceCreate(state: Int): Pointer?
    fun CGEventCreateKeyboardEvent(source: Pointer?, key: Short, down: Byte): Pointer?
    fun CGEventKeyboardSetUnicodeString(event: Pointer, length: Long, text: ShortArray)
    fun CGEventSetFlags(event: Pointer, flags: Long)
    fun CGEventPost(tap: Int, event: Pointer)
    fun CFRelease(cf: Pointer)
}

/**
 * YouTube'un aramaya odaklanma tuşu. Site karaktere değil tuş koduna (191) bakar: Türkçe klavyede "/" yazmak
 * (Shift+7) işe yaramaz. Bu yüzden klavye düzeninden bağımsız olarak o kodu veren tuş gönderilir.
 */
internal object SlashKey {
    private const val VK_OEM_2 = 0xBF
    private const val KEY_UP = 2
    private const val MAC_SLASH: Short = 44
    private const val HID_SYSTEM_STATE = 1
    private const val HID_TAP = 0

    private val mac: CGKeyLib by lazy { Native.load("ApplicationServices", CGKeyLib::class.java) }

    /** Gönderilemezse (Linux, JNA yok) `false`. */
    fun press(): Boolean = try {
        when {
            HostOs.isMac -> pressMac()
            HostOs.isWindows -> pressWindows()
            else -> false
        }
    } catch (e: Throwable) {
        false
    }

    private fun pressWindows(): Boolean {
        val keybdEvent = Function.getFunction("user32", "keybd_event", Function.ALT_CONVENTION)
        for (flags in intArrayOf(0, KEY_UP)) {
            keybdEvent.invokeVoid(arrayOf<Any?>(VK_OEM_2.toByte(), 0.toByte(), flags, Pointer.NULL))
        }
        return true
    }

    /** Mac tarayıcıları kodu tuştan ya da karakterden çıkarır; ikisi de "/" olsun. */
    private fun pressMac(): Boolean {
        val source = mac.CGEventSourceCreate(HID_SYSTEM_STATE)
        val events = listOf<Byte>(1, 0).mapNotNull { mac.CGEventCreateKeyboardEvent(source, MAC_SLASH, it) }
        try {
            if (events.size < 2) return false
            for (event in events) {
                mac.CGEventSetFlags(event, 0)
                mac.CGEventKeyboardSetUnicodeString(event, 1, shortArrayOf('/'.code.toShort()))
                mac.CGEventPost(HID_TAP, event)
                Thread.sleep(20)
            }
            return true
        } finally {
            events.forEach(mac::CFRelease)
            source?.let(mac::CFRelease)
        }
    }
}

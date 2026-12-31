package org.percin.ultimatelink

import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native

/**
 * Metni panoya uğramadan, klavye düzeninden bağımsız karakter olayları olarak yazar: yapıştırmanın beklemesi yoktur.
 * Bazı uygulamalar (ör. oyunlar) bu olayları yok sayabildiğinden yalnızca düşük gecikmede kullanılır.
 */
internal object DirectText {
    /** Uzun metin ve satır sonu yapıştırılır: satır sonu bazı uygulamalarda Enter (gönder) sayılır. */
    private const val MAX_LENGTH = 40

    private val mac: CGKeyLib by lazy { Native.load("ApplicationServices", CGKeyLib::class.java) }

    fun suits(text: String) = text.length <= MAX_LENGTH && text.none { it.isISOControl() }

    /** `false`: hiçbir şey yazılmadı, metin yapıştırılmalı. */
    fun type(text: String): Boolean = suits(text) && try {
        when {
            HostOs.isMac -> typeMac(text)
            HostOs.isWindows -> typeWindows(text)
            else -> false
        }
    } catch (e: Throwable) {
        false
    }

    /** Emoji gibi iki parçalı karakterler bölünmesin diye kod noktası başına bir olay çifti. */
    private fun typeMac(text: String): Boolean {
        val source = mac.CGEventSourceCreate(HID_SYSTEM_STATE)
        val events = text.codePoints().toArray().flatMap { point ->
            val units = Character.toChars(point).map { it.code.toShort() }.toShortArray()
            listOf<Byte>(1, 0).map { down ->
                mac.CGEventCreateKeyboardEvent(source, 0, down)?.also {
                    mac.CGEventSetFlags(it, 0)
                    mac.CGEventKeyboardSetUnicodeString(it, units.size.toLong(), units)
                }
            }
        }
        try {
            if (events.any { it == null }) return false
            events.forEach { mac.CGEventPost(HID_TAP, it!!) }
            return true
        } finally {
            events.forEach { if (it != null) mac.CFRelease(it) }
            source?.let(mac::CFRelease)
        }
    }

    private fun typeWindows(text: String): Boolean {
        if (Native.POINTER_SIZE != 8) return false
        val count = text.length * 2
        val inputs = windowsInputs(text)
        val send = Function.getFunction("user32", "SendInput", Function.ALT_CONVENTION)
        // 0: hepsi engellendi (ör. yönetici penceresi). Bir bölümü gittiyse yeniden yapıştırmak metni iki kez yazardı.
        return send.invokeInt(arrayOf<Any?>(count, inputs, INPUT_SIZE)) > 0
    }

    /** 64 bit `INPUT` dizisi: tür (0), wVk (8), wScan (10), dwFlags (12). */
    internal fun windowsInputs(text: String): Memory {
        val memory = Memory(text.length * 2L * INPUT_SIZE)
        memory.clear()
        var at = 0L
        for (char in text) for (flags in intArrayOf(KEYEVENTF_UNICODE, KEYEVENTF_UNICODE or KEYEVENTF_KEYUP)) {
            memory.setInt(at, INPUT_KEYBOARD)
            memory.setShort(at + 10, char.code.toShort())
            memory.setInt(at + 12, flags)
            at += INPUT_SIZE
        }
        return memory
    }

    private const val HID_SYSTEM_STATE = 1
    private const val HID_TAP = 0
    private const val INPUT_KEYBOARD = 1
    private const val KEYEVENTF_KEYUP = 2
    private const val KEYEVENTF_UNICODE = 4
    internal const val INPUT_SIZE = 40
}

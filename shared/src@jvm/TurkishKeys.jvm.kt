package org.percin.ultimatelink

import com.sun.jna.Function
import com.sun.jna.Pointer
import java.awt.event.KeyEvent
import java.util.concurrent.TimeUnit

/** Bir harfi yazan tuş (AWT kodu) ve Shift gerekip gerekmediği. */
internal data class LetterKey(val code: Int, val shift: Boolean)

/**
 * Host'un klavyesi Türkçe Q ise harfler oradaki tuşlarıyla yazılır. macOS'ta `Robot` tuş kodunu Amerikan klavyesindeki
 * yere çevirir: VK_I, Türkçe Q'da "ı" yazar; "i" tırnak tuşundadır, ş/ğ/ü/ö/ç de noktalama tuşlarındadır.
 */
internal object TurkishKeys {
    private const val CACHE_MS = 3_000L
    private const val TURKISH_Q = 0x041F041FL

    private val macLetters: Map<Char, LetterKey> = buildMap {
        val keys = mapOf(
            'ı' to KeyEvent.VK_I, 'i' to KeyEvent.VK_QUOTE, 'ş' to KeyEvent.VK_SEMICOLON, 'ğ' to KeyEvent.VK_OPEN_BRACKET,
            'ü' to KeyEvent.VK_CLOSE_BRACKET, 'ö' to KeyEvent.VK_COMMA, 'ç' to KeyEvent.VK_PERIOD,
        )
        val upper = mapOf('ı' to 'I', 'i' to 'İ', 'ş' to 'Ş', 'ğ' to 'Ğ', 'ü' to 'Ü', 'ö' to 'Ö', 'ç' to 'Ç')
        for ((letter, code) in keys) {
            put(letter, LetterKey(code, shift = false))
            put(upper.getValue(letter), LetterKey(code, shift = true))
        }
    }

    /** Metnin tamamı bu tuşlarla yazılabiliyorsa tuşlar, değilse `null`. */
    fun macKeys(text: String): List<LetterKey>? = text.map { macLetters[it] ?: return null }.takeIf { it.isNotEmpty() }

    @Volatile
    private var cached = false

    @Volatile
    private var readAt = Long.MIN_VALUE / 2

    /** Şu anki klavye düzeni Türkçe Q mu? Her tuşta sorulmasın diye birkaç saniye saklanır. */
    fun active(): Boolean {
        val now = System.nanoTime() / 1_000_000
        if (now - readAt > CACHE_MS) {
            cached = runCatching { read() }.getOrDefault(false)
            readAt = now
        }
        return cached
    }

    private fun read(): Boolean = when {
        HostOs.isMac -> isMacTurkishQ(macInputSources())
        HostOs.isWindows -> windowsLayout() == TURKISH_Q
        else -> false
    }

    internal fun isMacTurkishQ(sources: String) = Regex("Turkish[^\\n]*QWERTY", RegexOption.IGNORE_CASE).containsMatchIn(sources)

    private fun macInputSources(): String {
        val process = ProcessBuilder("/usr/bin/defaults", "read", "com.apple.HIToolbox", "AppleSelectedInputSources")
            .redirectErrorStream(true).start()
        if (!process.waitFor(1, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return ""
        }
        return process.inputStream.bufferedReader().readText()
    }

    /** Öndeki pencerenin klavye düzeni. */
    private fun windowsLayout(): Long {
        fun user32(name: String) = Function.getFunction("user32", name, Function.ALT_CONVENTION)
        val window = user32("GetForegroundWindow").invokePointer(emptyArray<Any?>())
        val thread = user32("GetWindowThreadProcessId").invokeInt(arrayOf<Any?>(window, Pointer.NULL))
        return Pointer.nativeValue(user32("GetKeyboardLayout").invokePointer(arrayOf<Any?>(thread))) and 0xFFFFFFFFL
    }
}

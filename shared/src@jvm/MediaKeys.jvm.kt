package org.percin.ultimatelink

import com.sun.jna.Function
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import org.percin.ultimatelink.protocol.MediaKey
import java.util.concurrent.TimeUnit

/**
 * Medya/ses tuşlarını işletim sistemine gönderir. java.awt.Robot bu tuşları basamadığından
 * her platformda küçük bir sistem aracı çağrılır; çağrılar ayrı bir iş parçacığında sırayla
 * çalışır, böylece kontrol kanalı okuma döngüsü beklemez.
 *
 * - macOS: oynat/duraklat, sonraki ve önceki için NSSystemDefined medya olayı doğrudan bu süreçten (JNA) gönderilir;
 *   Erişilebilirlik izni yeterlidir. JNA kullanılamazsa osascript (JXA). Ses ayarı osascript iledir.
 * - Windows: user32 `keybd_event` (JNA); çağrılamazsa PowerShell + WScript.Shell SendKeys.
 * - Linux: xdotool (XF86Audio*), yoksa playerctl / pactl.
 */
internal object MediaKeys {
    private val executor = daemonExecutor("ultimatelink-media-keys")

    /** Tuşu gönderir; sistem aracı hata verirse [onError] ile kısa bir açıklama iletilir. */
    fun press(key: MediaKey, onError: (String) -> Unit) {
        executor.execute {
            val problem = try {
                run(key)
            } catch (e: Throwable) {
                e.describe()
            }
            if (problem != null) onError("Medya tuşu gönderilemedi (${key.name}): $problem")
        }
    }

    private fun run(key: MediaKey): String? = when {
        HostOs.isMac -> mac(key)
        HostOs.isWindows -> windows(key)
        else -> linux(key)
    }

    // Ses: macOS'ta medya tuşu olayı yerine sistemin ses ayarı kullanılır (daha güvenilir, izin gerektirmez).
    // HDMI / ekran çıkışlarında macOS yazılımla ses ayarına izin vermez ("missing value"); bu durumda
    // ses TV'nin kendi kumandasından ayarlanmalıdır.
    private fun mac(key: MediaKey): String? {
        when (key) {
            MediaKey.VOLUME_UP, MediaKey.VOLUME_DOWN -> {
                val delta = if (key == MediaKey.VOLUME_UP) "+ 6" else "- 6"
                return exec(
                    "osascript",
                    "-e", "set v to output volume of (get volume settings)",
                    "-e", "if v is missing value then error \"Bu ses çıkışı (HDMI/ekran) yazılımla ses ayarını desteklemiyor; sesi TV'nin kumandasından ayarla\"",
                    "-e", "set nv to v $delta",
                    "-e", "if nv > 100 then set nv to 100",
                    "-e", "if nv < 0 then set nv to 0",
                    "-e", "set volume output volume nv",
                )
            }
            MediaKey.MUTE -> return exec(
                "osascript",
                "-e", "set m to output muted of (get volume settings)",
                "-e", "if m is missing value then error \"Bu ses çıkışı (HDMI/ekran) yazılımla sessize alınamıyor; sesi TV'nin kumandasından ayarla\"",
                "-e", "set volume output muted (not m)",
            )
            MediaKey.STOP -> return null // macOS'ta karşılığı yok.
            else -> Unit
        }
        // Oynat/duraklat, sonraki, önceki: NSSystemDefined medya olayı (Erişilebilirlik izni gerekir).
        // NX_KEYTYPE_PLAY 16, NEXT 17, PREVIOUS 18. Bas ve bırak arasında kısa bekleme uygulamaların algılaması için.
        val code = when (key) {
            MediaKey.PLAY_PAUSE -> 16
            MediaKey.NEXT -> 17
            else -> 18
        }
        // İzin yoksa macOS olayı sessizce yok sayar; bu yüzden önceden denetlenir.
        if (MacPermissions.accessibilityGranted() == false) {
            return "Mac'te UltimateLink'e Erişilebilirlik izni verilmemiş (Sistem Ayarları > Gizlilik ve Güvenlik > Erişilebilirlik)"
        }
        if (pressMacKey(code)) return null
        val script = """
            ObjC.import('Cocoa');
            function post(down) {
              var flags = down ? 0xa00 : 0xb00;
              var data1 = ($code << 16) | flags;
              var event = ${'$'}.NSEvent.otherEventWithTypeLocationModifierFlagsTimestampWindowNumberContextSubtypeData1Data2(
                14, ${'$'}.NSMakePoint(0, 0), flags, 0, 0, null, 8, data1, -1);
              ${'$'}.CGEventPost(0, event.CGEvent);
            }
            post(true);
            ${'$'}.NSThread.sleepForTimeInterval(0.05);
            post(false);
        """.trimIndent()
        return exec("osascript", "-l", "JavaScript", "-e", script)
    }

    /**
     * Medya tuşunu osascript yerine bu süreçten basar: izin UltimateLink'e verildiği için olay kesin olarak
     * o izinle gider. JNA ya da AppKit kullanılamıyorsa `false`.
     */
    private fun pressMacKey(code: Int): Boolean = try {
        val objc = NativeLibrary.getInstance("objc")
        val send = objc.getFunction("objc_msgSend")
        val eventClass = NativeLibrary.getInstance("AppKit").let {
            objc.getFunction("objc_getClass").invokePointer(arrayOf<Any?>("NSEvent"))
        }
        val selector = objc.getFunction("sel_registerName")
        val createEvent = selector.invokePointer(
            arrayOf<Any?>("otherEventWithType:location:modifierFlags:timestamp:windowNumber:context:subtype:data1:data2:"),
        )
        val cgEventOf = selector.invokePointer(arrayOf<Any?>("CGEvent"))
        val postEvent = NativeLibrary.getInstance("CoreGraphics").getFunction("CGEventPost")

        // Olay nesneleri otomatik bırakılır (autorelease); bu iş parçacığının kendi havuzu yoktur.
        val pool = objc.getFunction("objc_autoreleasePoolPush").invokePointer(emptyArray<Any?>())
        try {
            // Bırakma olayı da baştan hazırlanır: biri oluşturulamazsa tuş basılı kalmaz.
            val events = intArrayOf(NX_KEYDOWN, NX_KEYUP).map { state ->
                val event = send.invokePointer(
                    arrayOf<Any?>(
                        eventClass, createEvent,
                        NS_SYSTEM_DEFINED,
                        0.0, 0.0, // NSPoint: iki double, yazmaçlarda ayrı ayrı geçer
                        state.toLong(),
                        0.0,
                        0L, null,
                        NX_SUBTYPE_AUX_CONTROL_BUTTONS,
                        ((code shl 16) or state).toLong(), -1L,
                    ),
                ) ?: error("NSEvent oluşturulamadı")
                send.invokePointer(arrayOf<Any?>(event, cgEventOf)) ?: error("CGEvent oluşturulamadı")
            }
            postEvent.invokeVoid(arrayOf<Any?>(0, events[0]))
            Thread.sleep(50)
            postEvent.invokeVoid(arrayOf<Any?>(0, events[1]))
        } finally {
            objc.getFunction("objc_autoreleasePoolPop").invokeVoid(arrayOf<Any?>(pool))
        }
        true
    } catch (e: Throwable) {
        false
    }

    private const val NS_SYSTEM_DEFINED = 14L
    private const val NX_SUBTYPE_AUX_CONTROL_BUTTONS: Short = 8
    private const val NX_KEYDOWN = 0xa00
    private const val NX_KEYUP = 0xb00

    // Windows sanal tuş kodları: sessiz 173, ses kıs 174, ses aç 175, sonraki 176, önceki 177, dur 178, oynat/duraklat 179.
    private fun windows(key: MediaKey): String? {
        val code = when (key) {
            MediaKey.MUTE -> 173
            MediaKey.VOLUME_DOWN -> 174
            MediaKey.VOLUME_UP -> 175
            MediaKey.NEXT -> 176
            MediaKey.PREVIOUS -> 177
            MediaKey.STOP -> 178
            MediaKey.PLAY_PAUSE -> 179
        }
        if (pressWindowsKey(code)) return null
        return exec(
            "powershell", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-Command",
            "(New-Object -ComObject WScript.Shell).SendKeys([char]$code)",
        )
    }

    /** Her tuş için PowerShell açmak yavaştır; tuş doğrudan sisteme verilir. JNA kullanılamıyorsa `false`. */
    private fun pressWindowsKey(code: Int): Boolean = try {
        val keybdEvent = Function.getFunction("user32", "keybd_event", Function.ALT_CONVENTION)
        for (flags in intArrayOf(KEYEVENTF_EXTENDEDKEY, KEYEVENTF_EXTENDEDKEY or KEYEVENTF_KEYUP)) {
            keybdEvent.invokeVoid(arrayOf<Any?>(code.toByte(), 0.toByte(), flags, Pointer.NULL))
        }
        true
    } catch (e: Throwable) {
        false
    }

    private const val KEYEVENTF_EXTENDEDKEY = 1
    private const val KEYEVENTF_KEYUP = 2

    private fun linux(key: MediaKey): String? {
        val xf86 = when (key) {
            MediaKey.PLAY_PAUSE -> "XF86AudioPlay"
            MediaKey.NEXT -> "XF86AudioNext"
            MediaKey.PREVIOUS -> "XF86AudioPrev"
            MediaKey.STOP -> "XF86AudioStop"
            MediaKey.VOLUME_UP -> "XF86AudioRaiseVolume"
            MediaKey.VOLUME_DOWN -> "XF86AudioLowerVolume"
            MediaKey.MUTE -> "XF86AudioMute"
        }
        val fallback = when (key) {
            MediaKey.PLAY_PAUSE -> "playerctl play-pause"
            MediaKey.NEXT -> "playerctl next"
            MediaKey.PREVIOUS -> "playerctl previous"
            MediaKey.STOP -> "playerctl stop"
            MediaKey.VOLUME_UP -> "pactl set-sink-volume @DEFAULT_SINK@ +5%"
            MediaKey.VOLUME_DOWN -> "pactl set-sink-volume @DEFAULT_SINK@ -5%"
            MediaKey.MUTE -> "pactl set-sink-mute @DEFAULT_SINK@ toggle"
        }
        return exec("sh", "-c", "xdotool key $xf86 || $fallback")
    }

    /** Komutu çalıştırır; başarılıysa `null`, değilse hata çıktısının ilk satırı. */
    private fun exec(vararg command: String): String? {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        if (!process.waitFor(5, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return "zaman aşımı"
        }
        if (process.exitValue() == 0) return null
        val output = process.inputStream.bufferedReader().readText()
        return output.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: "çıkış kodu ${process.exitValue()}"
    }
}

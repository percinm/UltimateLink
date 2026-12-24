package org.percin.ultimatelink

import org.percin.ultimatelink.protocol.MediaKey
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Medya/ses tuşlarını işletim sistemine gönderir. java.awt.Robot bu tuşları basamadığından
 * her platformda küçük bir sistem aracı çağrılır; çağrılar ayrı bir iş parçacığında sırayla
 * çalışır, böylece kontrol kanalı okuma döngüsü beklemez.
 *
 * - macOS: osascript (JXA) ile NSSystemDefined medya olayı. Erişilebilirlik izni yeterli (Screen Recording gerekmez).
 * - Windows: PowerShell + WScript.Shell SendKeys ile sanal medya tuşu karakterleri.
 * - Linux: xdotool (XF86Audio*), yoksa playerctl / pactl.
 */
internal object MediaKeys {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "ultimatelink-media-keys").apply { isDaemon = true }
    }
    private val os = System.getProperty("os.name").orEmpty().lowercase()

    /** Tuşu gönderir; sistem aracı hata verirse [onError] ile kısa bir açıklama iletilir. */
    fun press(key: MediaKey, onError: (String) -> Unit) {
        executor.execute {
            val problem = try {
                run(key)
            } catch (e: Throwable) {
                e.message ?: e::class.simpleName
            }
            if (problem != null) onError("Medya tuşu gönderilemedi (${key.name}): $problem")
        }
    }

    private fun run(key: MediaKey): String? = when {
        os.contains("mac") -> mac(key)
        os.contains("win") -> windows(key)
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
        return exec(
            "powershell", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-Command",
            "(New-Object -ComObject WScript.Shell).SendKeys([char]$code)",
        )
    }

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

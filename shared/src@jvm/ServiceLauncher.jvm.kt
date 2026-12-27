package org.percin.ultimatelink

import org.percin.ultimatelink.protocol.RemoteService
import java.awt.Desktop
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Hazır hizmetleri (Netflix, YouTube...) bu bilgisayarda açar: yüklü uygulama varsa o, yoksa sitesi
 * varsayılan tarayıcıda. Adresler ve uygulama adları burada sabittir; ağdan yalnızca [RemoteService] kimliği gelir.
 */
internal object ServiceLauncher {
    private class Target(val url: String, val macApp: String? = null, val windowsScheme: String? = null)

    private val targets = mapOf(
        RemoteService.NETFLIX to Target("https://www.netflix.com", macApp = "Netflix", windowsScheme = "netflix"),
        RemoteService.YOUTUBE to Target("https://www.youtube.com"),
        RemoteService.DISNEY_PLUS to Target("https://www.disneyplus.com", macApp = "Disney+"),
        RemoteService.PRIME_VIDEO to Target("https://www.primevideo.com", macApp = "Amazon Prime Video"),
        RemoteService.APPLE_TV to Target("https://tv.apple.com", macApp = "TV"),
        RemoteService.EXXEN to Target("https://www.exxen.com"),
        RemoteService.TWITCH to Target("https://www.twitch.tv"),
        RemoteService.SPOTIFY to Target("https://open.spotify.com", macApp = "Spotify", windowsScheme = "spotify"),
    )

    private val executor = daemonExecutor("ultimatelink-services")

    /** [open]'ı ayrı bir iş parçacığında sırayla çalıştırır; açılamazsa [onError] çağrılır. */
    fun openAsync(service: RemoteService, onError: (String) -> Unit) {
        executor.execute { runCatching { open(service) }.getOrNull()?.let(onError) }
    }

    /** Açılamazsa kullanıcıya gösterilecek kısa açıklama, başarılıysa `null`. */
    fun open(service: RemoteService): String? {
        val target = targets[service] ?: return "${service.label} tanımlı değil"
        if (HostOs.isMac && target.macApp != null && run("open", "-a", target.macApp)) return null
        if (HostOs.isWindows && target.windowsScheme != null && windowsSchemeRegistered(target.windowsScheme) &&
            run("cmd", "/c", "start", "", "${target.windowsScheme}:")
        ) {
            return null
        }
        return openInBrowser(target.url)?.let { "${service.label} açılamadı: $it" }
    }

    private fun windowsSchemeRegistered(scheme: String): Boolean = run("reg", "query", "HKEY_CLASSES_ROOT\\$scheme", "/ve")

    private fun openInBrowser(url: String): String? {
        runCatching {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI(url))
                return null
            }
        }
        val ok = when {
            HostOs.isMac -> run("open", url)
            HostOs.isWindows -> run("cmd", "/c", "start", "", url)
            else -> run("xdg-open", url)
        }
        return if (ok) null else "tarayıcı başlatılamadı"
    }

    /** Komutu çalıştırır; 10 sn içinde 0 koduyla biterse `true`. Çıktısı atılır. */
    private fun run(vararg command: String): Boolean = runCatching {
        // Çıktı okunarak beklenirse süre sınırı işlemez; doğrudan atılır.
        val process = ProcessBuilder(*command)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        if (process.waitFor(10, TimeUnit.SECONDS)) {
            process.exitValue() == 0
        } else {
            process.destroyForcibly()
            false
        }
    }.getOrDefault(false)
}

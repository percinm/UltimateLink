package org.percin.ultimatelink

import kotlinx.coroutines.*

/** Platformun bağladığı pano erişimi. Bağlanmadıysa (iOS) pano eşitlenmez. */
object ClipboardBridge {
    @kotlin.concurrent.Volatile
    var read: (() -> String?)? = null

    @kotlin.concurrent.Volatile
    var write: ((String) -> Unit)? = null
}

object ClipboardSync {
    /** Host, metin yazmak için panoyu geçici kullanırken `true`: bu değişiklik karşıya gönderilmez. */
    @kotlin.concurrent.Volatile
    var paused: Boolean = false

    const val MAX_CHARS = 100_000
    const val POLL_MS = 700L
}

/**
 * Bir oturum boyunca panoyu iki yönlü eşitler. Yerel pano değişirse [send] ile karşıya gider; karşıdan gelen
 * metin [onRemote] ile yerel panoya yazılır. Oturum başındaki mevcut pano içeriği gönderilmez, yalnızca sonraki
 * değişiklikler gider. Karşıdan yazılan metin yeniden gönderilmez (yankı yok).
 */
class ClipboardLink(private val scope: CoroutineScope, private val send: suspend (String) -> Unit) {
    private var last: String? = null
    private var job: Job? = null

    private fun readSafe(): String? = try {
        ClipboardBridge.read?.invoke()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        null
    }

    fun start() {
        if (ClipboardBridge.read == null || ClipboardBridge.write == null) return
        job = scope.launch(Dispatchers.Default) {
            last = readSafe()
            var wasPaused = false
            while (isActive) {
                delay(ClipboardSync.POLL_MS)
                if (!AppSettings.clipboardSync.value) continue
                if (ClipboardSync.paused) {
                    wasPaused = true
                    continue
                }
                val current = readSafe()
                if (wasPaused) {
                    wasPaused = false
                    last = current
                    continue
                }
                if (current != null && current.isNotEmpty() && current != last) {
                    last = current
                    if (current.length <= ClipboardSync.MAX_CHARS) {
                        try {
                            send(current)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            // Bağlantı kapanıyor; oturum döngüsü bunu zaten işler.
                        }
                    }
                }
            }
        }
    }

    fun onRemote(text: String) {
        if (!AppSettings.clipboardSync.value || text.isEmpty() || text.length > ClipboardSync.MAX_CHARS) return
        last = text
        try {
            ClipboardBridge.write?.invoke(text)
        } catch (e: Throwable) {
            // Pano yazılamadı (ör. Android'de uygulama odakta değil); sessizce geç.
        }
    }

    fun stop() {
        job?.cancel()
    }
}

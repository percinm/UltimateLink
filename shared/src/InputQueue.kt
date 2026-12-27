package org.percin.ultimatelink

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.percin.ultimatelink.protocol.*

/** Host'ta bekleyebilecek en fazla girdi olayı; dolunca okuma döngüsü bekler (bellek sınırsız büyümez). */
internal const val INPUT_QUEUE_CAPACITY = 1024

/** Birleştirilen metnin üst sınırı: enjektör tek seferde en çok bu kadarını yazar. */
private const val MAX_MERGED_TEXT = 1000

/**
 * Art arda gelen iki olay tek olarak uygulanabiliyorsa birleşimi, değilse `null`. Yalnızca bitişik olaylar birleştiği
 * için sıra (basış, bırakış, tuş) hiçbir zaman değişmez.
 */
internal fun mergeInput(first: RemoteInput, second: RemoteInput): RemoteInput? = when {
    first is RemoteMoveEvent && second is RemoteMoveEvent -> RemoteMoveEvent(first.dx + second.dx, first.dy + second.dy)
    first is RemotePointerEvent && second is RemotePointerEvent &&
        first.action == PointerAction.MOVE && second.action == PointerAction.MOVE -> second
    // Tek başına "\n" Enter tuşudur; metne katılmaz.
    first is RemoteTextEvent && second is RemoteTextEvent && first.text != "\n" && second.text != "\n" &&
        first.text.length + second.text.length <= MAX_MERGED_TEXT -> RemoteTextEvent(first.text + second.text)
    else -> null
}

/** Kuyruktaki olayları sırayla [apply]'a verir; uygulama yetişemezse birikmiş bitişik olayları birleştirir. */
internal suspend fun consumeInput(queue: Channel<RemoteInput>, apply: suspend (RemoteInput) -> Unit) {
    var carried: RemoteInput? = null
    while (true) {
        currentCoroutineContext().ensureActive()
        var current = carried ?: queue.receiveCatching().getOrNull() ?: return
        carried = null
        while (true) {
            val following = queue.tryReceive().getOrNull() ?: break
            val merged = mergeInput(current, following)
            if (merged == null) {
                carried = following
                break
            }
            current = merged
        }
        apply(current)
    }
}

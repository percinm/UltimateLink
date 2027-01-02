package org.percin.ultimatelink

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.percin.ultimatelink.protocol.ScreenInfo
import org.percin.ultimatelink.protocol.ScreenListEvent
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Host'un ekranları ve paylaşılanı. Seçim hem yakalamayı hem farenin gideceği yeri belirler. */
interface HostScreens {
    /** Bağlı ekranlar; ilki ana ekran. */
    fun list(): List<ScreenInfo>

    /** Paylaşılan ekranın kimliği ya da [ScreenInfo.ALL]. */
    val selected: String

    fun select(id: String)
}

/** Birden çok ekranı ayrı ayrı paylaşabilen platformda ana ekran seçili olarak başlar; diğerlerinde `null`. */
expect fun createHostScreens(): HostScreens?

/**
 * Açık oturumda ekran seçimi: listeyi izleyiciye bildirir ([send]), seçimi uygular ve paylaşılan görüntü değişince
 * yakalamayı yeniletir ([onChange]).
 */
internal class ScreenShare(
    private val screens: HostScreens,
    private val send: suspend (ScreenListEvent) -> Unit,
    private val onChange: () -> Unit,
    /** Ekranlar ayrı pencerelere de gönderilebilir mi (JPEG yedeğine dönülünce biter). */
    private val separate: () -> Boolean = { false },
) {
    private val lock = Mutex()
    private var sent: ScreenListEvent? = null

    /** Kullanıcının istediği ekran: kısa süre kaybolup dönerse (monitör uykusu, giriş değişimi) yeniden ona geçilir. */
    private var wanted = screens.selected

    /** İstenen ekranın son görülen hâli: macOS dönen ekrana yeni kimlik verebilir. */
    private var wantedScreen: ScreenInfo? = null

    /** Ekran takılıp çıkarılınca listeyi yeniler. İptal edilene kadar çalışır. */
    suspend fun watch(interval: Duration = 2.seconds) {
        while (true) {
            lock.withLock { refresh() }
            delay(interval)
        }
    }

    /** Listede olmayan kimlik yok sayılır. */
    suspend fun select(id: String) = lock.withLock {
        val list = screens.list()
        if (id != ScreenInfo.ALL && list.none { it.id == id }) return@withLock
        wanted = id
        wantedScreen = null
        refresh()
    }

    private suspend fun refresh() {
        val list = screens.list()
        if (list.isEmpty()) return // Ekranlar yeniden düzenlenirken liste kısa süre boş gelebilir.
        val target = when {
            wanted != ScreenInfo.ALL -> findWanted(list)?.id ?: list.first().id
            list.size > 1 -> wanted
            else -> list.first().id
        }
        val rearranged = target == ScreenInfo.ALL && sent.let { it != null && it.screens != list }
        if (target != screens.selected) {
            screens.select(target)
            onChange()
        } else if (rearranged) {
            onChange()
        }
        val event = ScreenListEvent(list, screens.selected, separate())
        if (event == sent) return
        send(event)
        sent = event
    }

    private fun findWanted(list: List<ScreenInfo>): ScreenInfo? {
        val sameId = list.firstOrNull { it.id == wanted }
        val seen = wantedScreen
        val found = when {
            seen == null || sameId == seen -> sameId
            // Aynı boyutta tek ekran varsa odur; yoksa çözünürlüğü değişmiş olabilir, kimliğe güvenilir.
            else -> list.singleOrNull { it.copy(id = seen.id) == seen } ?: sameId
        } ?: return null
        wanted = found.id
        wantedScreen = found
        return found
    }
}

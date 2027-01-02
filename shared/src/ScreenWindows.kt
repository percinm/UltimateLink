package org.percin.ultimatelink

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.percin.ultimatelink.protocol.*
import kotlin.concurrent.Volatile

// "Ayrı pencereler": ana pencere seçili ekranı gösterir, diğer her ekran kendi WebRTC yayınıyla ayrı pencereye gelir.
// Oturum ve kontrol kanalı tektir; yayınlar numarayla ayrılır ki kapanan yayının geciken mesajı yenisine karışmasın.

/** İzleyicide, ana penceredekinin dışında bir ekranı gösteren pencere. [id]: [ScreenInfo.id]. */
class ScreenWindow internal constructor(internal val stream: Int, val id: String) {
    val frame = MutableStateFlow<ScreenFrame?>(null)
}

/** Ayrı pencerede gösterilecek ekranlar. [hidden]: kullanıcının kapattıkları; özellik kapalıysa `null`. */
internal fun separateScreens(list: ScreenListEvent?, hidden: Set<String>?): List<String> {
    if (list == null || hidden == null || !list.separate || list.selected == ScreenInfo.ALL) return emptyList()
    return list.screens.map { it.id }.filter { it != list.selected && it !in hidden }
}

/** Ekranın penceresini kapatır; geriye pencere kalmıyorsa özellik de kapanır. */
internal fun ViewerState.hideScreen(id: String) = separate.update { hidden ->
    hidden?.plus(id)?.takeIf { separateScreens(screens.value, it).isNotEmpty() }
}

/** İzleyici: [ViewerState.separate] ve ekran listesine göre yayınları açıp kapatır. Yayınlara yalnızca [run] dokunur. */
internal class ScreenWindows(
    private val state: ViewerState,
    private val send: (Message) -> Unit,
    private val timeoutMs: Long = WEBRTC_TIMEOUT_MS,
    private val create: (onSignal: (Message) -> Unit, onFrame: (ScreenFrame) -> Unit, onState: (MediaState) -> Unit) -> MediaPeer? =
        { onSignal, onFrame, onState -> createMediaViewer(onSignal, { frame, _ -> onFrame(frame) }, { _, _, _ -> }, onState, extra = true) },
) {
    private class Stream(val window: ScreenWindow) {
        var peer: MediaPeer? = null

        @Volatile
        var connected = false

        @Volatile
        var closed = false
    }

    private val events = Channel<Any>(Channel.UNLIMITED)
    private val streams = mutableMapOf<Int, Stream>()
    private var lastStream = 0

    /** Host'tan gelen [ScreenSignal] ya da [CloseScreenEvent]. */
    fun handle(message: Message) {
        events.trySend(message)
    }

    suspend fun run() = coroutineScope {
        launch {
            combine(state.screens, state.separate, ::separateScreens).distinctUntilChanged().collect { events.send(it) }
        }
        try {
            for (event in events) {
                when (event) {
                    is List<*> -> show(event.filterIsInstance<String>())
                    is ScreenSignal -> streams[event.stream]?.let { signal(it, event.signal) }
                    is CloseScreenEvent -> streams[event.stream]?.let(::fail)
                }
            }
        } finally {
            streams.values.forEach(::close)
            streams.clear()
            state.windows.value = emptyList()
        }
    }

    private fun CoroutineScope.show(ids: List<String>) {
        for ((number, stream) in streams.filterValues { it.window.id !in ids }) {
            streams.remove(number)
            close(stream)
            send(CloseScreenEvent(number))
        }
        for (id in ids) {
            if (streams.values.any { it.window.id == id }) continue
            val stream = Stream(ScreenWindow(++lastStream, id))
            streams[lastStream] = stream
            send(OpenScreenEvent(lastStream, id))
            launch {
                delay(timeoutMs)
                if (!stream.connected) fail(stream)
            }
        }
        state.windows.value = streams.values.map { it.window }.sortedBy { ids.indexOf(it.id) }
    }

    private fun signal(stream: Stream, signal: RtcSignal) {
        val number = stream.window.stream
        val peer = stream.peer ?: create(
            { if (it is RtcSignal) send(ScreenSignal(number, it)) },
            { stream.window.frame.value = it },
            { current ->
                stream.connected = current == MediaState.CONNECTED
                if (current == MediaState.FAILED) fail(stream)
            },
        ).also { stream.peer = it }
        if (peer == null) fail(stream) else peer.handleSignal(signal)
    }

    /** Herhangi bir iş parçacığından çağrılabilir: pencere listeden çıkarılır, yayını [show] kapatır. */
    private fun fail(stream: Stream) {
        if (stream.closed) return
        val id = stream.window.id
        val number = state.screens.value?.screens.orEmpty().indexOfFirst { it.id == id } + 1
        if (number > 0) state.hostNotice.value = "Ekran $number ayrı pencerede açılamadı"
        state.hideScreen(id)
    }

    private fun close(stream: Stream) {
        stream.closed = true
        stream.peer?.close()
    }
}

/** Host: izleyicinin ayrı pencerede istediği ekranların yayınları. Yalnızca oturumun okuma döngüsünden çağrılır. */
internal class ScreenStreams(
    private val screens: HostScreens,
    private val send: (Message) -> Unit,
    private val create: (screen: String, onSignal: (Message) -> Unit) -> MediaPeer? =
        { screen, onSignal -> createMediaHost(onSignal, {}, screen) },
) {
    private val peers = mutableMapOf<Int, MediaPeer>()

    /** Listede olmayan ekran ya da ekran sayısından çok yayın açılmaz; izleyiciye kapandığı bildirilir. */
    fun open(event: OpenScreenEvent) {
        if (event.stream in peers) return
        val list = screens.list()
        val peer = if (list.any { it.id == event.screen } && peers.size < list.size) {
            create(event.screen) { send(if (it is RtcSignal) ScreenSignal(event.stream, it) else it) }
        } else {
            null
        }
        if (peer == null) send(CloseScreenEvent(event.stream)) else peers[event.stream] = peer
    }

    fun handle(event: ScreenSignal) {
        peers[event.stream]?.handleSignal(event.signal)
    }

    fun close(stream: Int) {
        peers.remove(stream)?.close()
    }

    fun applyQuality() = peers.values.forEach { it.applyQuality() }

    fun closeAll() {
        peers.values.forEach { it.close() }
        peers.clear()
    }
}

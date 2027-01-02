package org.percin.ultimatelink

import dev.onvoid.webrtc.PeerConnectionFactory
import dev.onvoid.webrtc.media.MediaStreamTrackState
import dev.onvoid.webrtc.media.video.CustomVideoSource
import dev.onvoid.webrtc.media.video.I420Buffer
import dev.onvoid.webrtc.media.video.NativeI420Buffer
import dev.onvoid.webrtc.media.video.VideoContentHint
import dev.onvoid.webrtc.media.video.VideoDesktopSource
import dev.onvoid.webrtc.media.video.VideoFrame
import dev.onvoid.webrtc.media.video.VideoTrack
import dev.onvoid.webrtc.media.video.VideoTrackSink
import java.awt.Rectangle
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport
import kotlin.math.roundToInt

/** WebRTC'ye görüntü veren açık bir yakalama. */
internal interface ScreenSource {
    val track: VideoTrack

    /** İşletim sistemi yakalamayı bitirdi; yeniden açılmadıkça kare gelmez. */
    val ended: Boolean

    fun close()
}

private fun VideoTrack.hasEnded() = runCatching { state == MediaStreamTrackState.ENDED }.getOrDefault(false)

/** libwebrtc'nin tek bir kaynağı: bir ekran ya da (Windows, Linux) bütün masaüstü. [limit]: en büyük görüntü boyutu. */
internal class SingleScreen(factory: PeerConnectionFactory, id: Long, limit: Pair<Int, Int>? = null) : ScreenSource {
    private val source = VideoDesktopSource().apply {
        setSourceId(id, false) // ikinci parametre: kaynak bir pencere mi (hayır, ekran)
        setFrameRate(SCREEN_FRAME_RATE)
        limit?.let { (width, height) -> setMaxFrameSize(width, height) }
        start()
    }

    override val track: VideoTrack = factory.createVideoTrack("screen", source)
    override val ended: Boolean get() = track.hasEnded()

    override fun close() {
        runCatching { source.stop() }
        runCatching { source.dispose() }
        runCatching { track.dispose() }
    }
}

internal const val SCREEN_FRAME_RATE = 60

/** Ekranın birleşik görüntüdeki yeri; renk düzlemleri yarı boyutta olduğundan köşe çift sayıdır. */
internal fun placeInPicture(screen: Rectangle, desktop: Rectangle, width: Int, height: Int): Rectangle {
    val sx = width.toDouble() / desktop.width
    val sy = height.toDouble() / desktop.height
    val x = ((screen.x - desktop.x) * sx).roundToInt() and 1.inv()
    val y = ((screen.y - desktop.y) * sy).roundToInt() and 1.inv()
    return Rectangle(x, y, (screen.width * sx).roundToInt().coerceAtMost(width - x), (screen.height * sy).roundToInt().coerceAtMost(height - y))
}

/**
 * Bütün ekranlar tek görüntüde, her biri ayrı yakalanarak. macOS için: libwebrtc orada bütün masaüstünü CGDisplayStream
 * ile yakalar, yalnızca değişen bölgeleri işler ve ana ekranın solunda ya da yukarısında başlayan ekran varsa bu
 * bölgeleri kaydırır; açılan menüler görüntüye girmez. Tek ekran ScreenCaptureKit'ten eksiksiz gelir.
 */
internal class JoinedScreens(factory: PeerConnectionFactory, screens: List<Pair<Long, Rectangle>>) : ScreenSource {
    private val desktop = checkNotNull(screens.map { it.second }.union()) { "Ekran kaynağı bulunamadı" }
    private val size = encodableSize(desktop.width, desktop.height)
    private val parts = screens.map { (id, area) -> Part(SingleScreen(factory, id), placeInPicture(area, desktop, size.first, size.second)) }

    private val output = CustomVideoSource()
    override val track: VideoTrack = factory.createVideoTrack("screen", output).apply {
        // Kütüphane bu kaynağı kamera sayar: ekran içeriği gibi kodlansın (çözünürlük korunur).
        contentHint = VideoContentHint.DETAIL
    }
    override val ended: Boolean get() = parts.any { it.screen.ended }

    @Volatile
    private var running = true

    private val pump = Thread(::pumpFrames, "ultimatelink-join-screens").apply {
        isDaemon = true
        start()
    }

    /** Tek ekranın son karesi. Kare, yenisi gelene kadar elde tutulur. */
    private class Part(val screen: SingleScreen, val place: Rectangle) {
        val fresh = AtomicReference<VideoFrame?>()
        var shown: VideoFrame? = null
        private val sink = VideoTrackSink { frame -> fresh.getAndSet(frame)?.release() }

        init {
            screen.track.addSink(sink)
        }

        fun close() {
            runCatching { screen.track.removeSink(sink) }
            screen.close()
            fresh.getAndSet(null)?.release()
            shown?.release()
        }
    }

    private fun pumpFrames() {
        val interval = 1_000_000_000L / SCREEN_FRAME_RATE
        var next = System.nanoTime()
        while (running) {
            // Hiçbir ekrandan yeni kare gelmezse gönderilmez: duran yakalama CaptureWatch'ta görünsün.
            var changed = false
            for (part in parts) {
                val frame = part.fresh.getAndSet(null) ?: continue
                part.shown?.release()
                part.shown = frame
                changed = true
            }
            if (changed) {
                runCatching(::pushJoined).onFailure { MediaDiagnostics.report("ekranlar birleştirilemedi: $it") }
            }
            next = maxOf(next + interval, System.nanoTime())
            val wait = next - System.nanoTime()
            if (wait > 0) LockSupport.parkNanos(wait)
        }
    }

    private fun pushJoined() {
        // Kodlayıcı önceki kareyi hâlâ okuyor olabilir: her seferinde yeni tampon.
        val joined = NativeI420Buffer.allocate(size.first, size.second)
        try {
            joined.fillBlack()
            for (part in parts) part.shown?.let { joined.draw(it, part.place) }
            output.pushFrame(VideoFrame(joined, 0))
        } finally {
            joined.release()
        }
    }

    override fun close() {
        running = false
        runCatching { pump.join() }
        parts.forEach { it.close() }
        runCatching { track.dispose() }
        runCatching { output.dispose() }
    }
}

private fun NativeI420Buffer.fillBlack() {
    fun fill(plane: ByteBuffer, value: Byte) {
        val row = ByteArray(8192) { value }
        var at = 0
        while (at < plane.capacity()) {
            val count = minOf(row.size, plane.capacity() - at)
            plane.put(at, row, 0, count)
            at += count
        }
    }
    fill(dataY, 16)
    fill(dataU, 128.toByte())
    fill(dataV, 128.toByte())
}

/** Kareyi [place] alanına yazar; boyutu farklıysa (Retina, küçültülmüş görüntü) önce ölçekler. */
private fun NativeI420Buffer.draw(frame: VideoFrame, place: Rectangle) {
    val buffer = frame.buffer
    val fits = buffer.width == place.width && buffer.height == place.height
    val scaled = if (fits) null else buffer.cropAndScale(0, 0, buffer.width, buffer.height, place.width, place.height)
    try {
        val from: I420Buffer = (scaled ?: buffer).toI420()
        val halfWidth = (place.width + 1) / 2
        val halfHeight = (place.height + 1) / 2
        copyPlane(from.dataY, from.strideY, dataY, strideY, place.x, place.y, place.width, place.height)
        copyPlane(from.dataU, from.strideU, dataU, strideU, place.x / 2, place.y / 2, halfWidth, halfHeight)
        copyPlane(from.dataV, from.strideV, dataV, strideV, place.x / 2, place.y / 2, halfWidth, halfHeight)
    } finally {
        scaled?.release()
    }
}

private fun copyPlane(from: ByteBuffer, fromStride: Int, to: ByteBuffer, toStride: Int, x: Int, y: Int, width: Int, height: Int) {
    for (row in 0 until height) to.put((y + row) * toStride + x, from, row * fromStride, width)
}

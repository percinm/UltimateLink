package org.percin.ultimatelink

import com.sun.jna.Native
import com.sun.jna.Structure
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import org.percin.ultimatelink.protocol.ScreenInfo
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.Rectangle
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Bir ekran. [bounds]: AWT ve fare koordinatları (ölçekli), [pixels]: yakalanan görüntüdeki yeri (Windows'ta gerçek
 * piksel), [source]: WebRTC yakalayıcısındaki kimliği; bilinmiyorsa `null`.
 */
internal class Display(val id: String, val bounds: Rectangle, val pixels: Rectangle, val primary: Boolean, val source: Long?)

/** Dikdörtgenleri tek alanda birleştirir; boş listede `null`. */
internal fun Iterable<Rectangle>.union(): Rectangle? = reduceOrNull { all, next -> all.union(next) }

/**
 * Paylaşılan ekranlardaki 0..1 konumun fare koordinatı. Ekranların ölçeği farklıysa görüntüdeki yerleşim fareninkiyle
 * aynı değildir: nokta önce görüntüde hangi ekrana düştüğüne bakılarak bulunur, boşluğa düşerse en yakın ekrana çekilir.
 */
internal fun pointOn(displays: List<Display>, x: Float, y: Float): Point? {
    val picture = displays.map { it.pixels }.union() ?: return null
    val px = picture.x + x.coerceIn(0f, 1f) * (picture.width - 1).toDouble()
    val py = picture.y + y.coerceIn(0f, 1f) * (picture.height - 1).toDouble()
    fun clampX(r: Rectangle) = px.coerceIn(r.x.toDouble(), (r.x + r.width - 1).toDouble())
    fun clampY(r: Rectangle) = py.coerceIn(r.y.toDouble(), (r.y + r.height - 1).toDouble())
    val target = displays.minBy { abs(clampX(it.pixels) - px) + abs(clampY(it.pixels) - py) }
    val from = target.pixels
    val to = target.bounds
    return Point(
        to.x + ((clampX(from) - from.x) / (from.width - 1).coerceAtLeast(1) * (to.width - 1)).roundToInt(),
        to.y + ((clampY(from) - from.y) / (from.height - 1).coerceAtLeast(1) * (to.height - 1)).roundToInt(),
    )
}

/** Birleşik görüntü donanım kodlayıcının sınırını (H.264: 4096 piksel kenar, 4096×2304 alan) aşıyorsa oranı korunarak küçültülür. */
internal fun encodableSize(width: Int, height: Int): Pair<Int, Int> {
    val scale = min(min(1.0, 4096.0 / maxOf(width, height)), sqrt(4096.0 * 2304 / (width.toDouble() * height)))
    return (width * scale).toInt().coerceAtLeast(1) to (height * scale).toInt().coerceAtLeast(1)
}

/**
 * Yakalanan ve fareyle kontrol edilen ekran aynı olmalı: ikisi de buradaki seçimi kullanır. Başlangıçtaki ekran
 * ULTIMATELINK_SCREEN ortam değişkeniyle (0, 1, ...) değiştirilebilir; varsayılan ana ekran.
 */
internal object HostScreen : HostScreens {
    private val startIndex: Int = System.getenv("ULTIMATELINK_SCREEN")?.toIntOrNull() ?: 0

    /** `null`: başlangıç ekranı. */
    @Volatile
    private var chosen: String? = null

    private class Snapshot(val displays: List<Display>, val at: Long)

    @Volatile
    private var snapshot: Snapshot? = null

    /** Bağlı ekranlar, ana ekran başta. Her fare olayında sorulmasın diye bir saniye saklanır. */
    fun displays(): List<Display> {
        val now = System.nanoTime()
        snapshot?.let { if (now - it.at < 1_000_000_000L) return it.displays }
        return read().also { snapshot = Snapshot(it, now) }
    }

    private fun read(): List<Display> {
        val environment = GraphicsEnvironment.getLocalGraphicsEnvironment()
        val main = environment.defaultScreenDevice
        val devices = environment.screenDevices.toList()
        val windows = if (HostOs.isWindows) runCatching { WindowsDisplays.list() }.getOrDefault(emptyList()) else emptyList()
        return devices.mapIndexed { index, device ->
            val bounds = device.defaultConfiguration.bounds
            val native = if (devices.size == windows.size) matchWindows(bounds, device == main, device.defaultConfiguration.defaultTransform.scaleX, windows) else null
            Display(
                id = device.iDstring,
                bounds = bounds,
                pixels = native?.area ?: bounds,
                primary = device == main,
                source = when {
                    native != null -> native.index
                    // "Display 1": macOS'un ekran kimliği, WebRTC de aynısını kullanır.
                    HostOs.isMac -> device.iDstring.substringAfterLast(' ').toLongOrNull()?.and(0xffffffffL)
                    else -> index.toLong()
                },
            )
        }.sortedWith(compareBy({ !it.primary }, { it.bounds.x }, { it.bounds.y }))
    }

    override fun list(): List<ScreenInfo> {
        snapshot = null
        return displays().map { ScreenInfo(it.id, it.pixels.width, it.pixels.height, it.primary) }
    }

    override val selected: String get() = chosen ?: start(displays())?.id.orEmpty()

    private fun start(displays: List<Display>) = displays.getOrNull(startIndex) ?: displays.firstOrNull()

    override fun select(id: String) {
        chosen = id
    }

    /** Yeni oturum: önceki oturumun seçimi kalmaz. */
    fun reset() {
        chosen = null
        snapshot = null
    }

    val showsAll: Boolean get() = chosen == ScreenInfo.ALL

    /** Paylaşılan ekran ya da (Hepsi seçiliyse) ekranlar; seçili ekran kaybolduysa başlangıç ekranı. */
    fun shared(): List<Display> {
        val displays = displays()
        if (showsAll) return displays
        return listOfNotNull(displays.firstOrNull { it.id == chosen } ?: start(displays))
    }

    /** Paylaşılan alan, AWT koordinatlarında. */
    fun bounds(): Rectangle = shared().map { it.bounds }.union()
        ?: GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration.bounds

    fun find(id: String): Display? = displays().firstOrNull { it.id == id }

    /** [screen]: ayrı penceredeki ekran; `null` ise paylaşılan alan. Ekran artık yoksa `null`. */
    fun pointAt(x: Float, y: Float, screen: String? = null): Point? =
        pointOn(if (screen == null) shared() else listOfNotNull(find(screen)), x, y)
}

actual fun createHostScreens(): HostScreens? =
    if (GraphicsEnvironment.isHeadless()) null else HostScreen.also { it.reset() }

/** Windows'un bir ekranı: [index] `EnumDisplayDevices` sırası (WebRTC'nin ekran kimliği), [area] gerçek piksel. */
internal class WindowsDisplay(val index: Long, val area: Rectangle, val primary: Boolean)

/**
 * AWT ekranının Windows'taki karşılığı. İki listenin sırası aynı olmak zorunda değildir; AWT konumu ölçekli
 * verebildiğinden hem ölçekli hem ham konuma bakılır.
 */
internal fun matchWindows(bounds: Rectangle, primary: Boolean, scale: Double, windows: List<WindowsDisplay>): WindowsDisplay? {
    if (primary) return windows.firstOrNull { it.primary }
    fun distance(display: WindowsDisplay, factor: Double) =
        abs(display.area.x - bounds.x * factor) + abs(display.area.y - bounds.y * factor)
    return windows.filterNot { it.primary }.minByOrNull { display ->
        val size = abs(display.area.width - bounds.width * scale) + abs(display.area.height - bounds.height * scale)
        size + min(distance(display, 1.0), distance(display, scale))
    }
}

@Structure.FieldOrder("cb", "name", "text", "flags", "id", "key")
internal class DisplayDevice : Structure() {
    @JvmField var cb = 0
    @JvmField var name = CharArray(32)
    @JvmField var text = CharArray(128)
    @JvmField var flags = 0
    @JvmField var id = CharArray(128)
    @JvmField var key = CharArray(128)
}

/** DEVMODEW'nin ekranlarla ilgili yarısı. */
@Structure.FieldOrder(
    "deviceName", "specVersion", "driverVersion", "size", "driverExtra", "fields", "x", "y", "orientation", "fixedOutput",
    "color", "duplex", "yResolution", "ttOption", "collate", "formName", "logPixels", "bitsPerPel", "width", "height", "rest",
)
internal class DisplayMode : Structure() {
    @JvmField var deviceName = CharArray(32)
    @JvmField var specVersion: Short = 0
    @JvmField var driverVersion: Short = 0
    @JvmField var size: Short = 0
    @JvmField var driverExtra: Short = 0
    @JvmField var fields = 0
    @JvmField var x = 0
    @JvmField var y = 0
    @JvmField var orientation = 0
    @JvmField var fixedOutput = 0
    @JvmField var color: Short = 0
    @JvmField var duplex: Short = 0
    @JvmField var yResolution: Short = 0
    @JvmField var ttOption: Short = 0
    @JvmField var collate: Short = 0
    @JvmField var formName = CharArray(32)
    @JvmField var logPixels: Short = 0
    @JvmField var bitsPerPel = 0
    @JvmField var width = 0
    @JvmField var height = 0
    @JvmField var rest = IntArray(10)
}

private interface User32Displays : StdCallLibrary {
    fun EnumDisplayDevices(device: String?, index: Int, info: DisplayDevice, flags: Int): Boolean
    fun EnumDisplaySettings(device: String, mode: Int, settings: DisplayMode): Boolean
}

private object WindowsDisplays {
    private const val ACTIVE = 1
    private const val PRIMARY = 4
    private const val CURRENT_SETTINGS = -1

    private val user32 by lazy { Native.load("user32", User32Displays::class.java, W32APIOptions.UNICODE_OPTIONS) }

    fun list(): List<WindowsDisplay> = buildList {
        var index = 0
        while (true) {
            val device = DisplayDevice().apply { cb = size() }
            if (!user32.EnumDisplayDevices(null, index, device, 0)) break
            if (device.flags and ACTIVE != 0) {
                val mode = DisplayMode().apply { size = size().toShort() }
                if (user32.EnumDisplaySettings(Native.toString(device.name), CURRENT_SETTINGS, mode)) {
                    add(WindowsDisplay(index.toLong(), Rectangle(mode.x, mode.y, mode.width, mode.height), device.flags and PRIMARY != 0))
                }
            }
            index++
        }
    }
}

package org.percin.ultimatelink

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.GraphicsEnvironment
import java.awt.RenderingHints
import java.awt.Robot
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import javax.imageio.ImageWriter
import javax.imageio.stream.MemoryCacheImageOutputStream

/**
 * java.awt.Robot ile paylaşılan ekranı ([HostScreen]) yakalar.
 * Notlar: macOS'ta Screen Recording izni gerekir (yoksa boş/duvar kâğıdı görünür);
 * Linux'ta Wayland oturumlarında Robot siyah kare verir (X11 çalışır) → Faz 5'te PipeWire.
 */
private class JvmScreenCapturer : ScreenCapturer {
    private val robot = Robot()
    private val encoder = JpegEncoder()

    /** Son yakalanan karenin ham pikselleri: ekran değişmediyse yeniden kodlayıp göndermeyiz. */
    private var previousPixels: IntArray? = null
    private var previousPointer: java.awt.Point? = null

    override suspend fun capture(maxWidth: Int, quality: Float, force: Boolean): EncodedFrame? =
        withContext(Dispatchers.IO) {
            val bounds = HostScreen.bounds()
            val raw = robot.createScreenCapture(bounds)
            val pixels = (raw.raster.dataBuffer as? DataBufferInt)?.data
            // İmleç yakalamada görünmez; uzaktan kontrolde nerede olduğu bilinsin diye kareye çizilir
            // ve konumu değişim sayılır.
            val pointer = runCatching { java.awt.MouseInfo.getPointerInfo()?.location }.getOrNull()
            val unchanged = pixels != null && previousPixels?.contentEquals(pixels) == true &&
                pointer == previousPointer
            previousPixels = pixels
            previousPointer = pointer
            if (unchanged && !force) return@withContext null
            // İmleç karenin üstüne çizilir, kodlamadan sonra altındaki pikseller geri konur: sonraki karşılaştırma ham
            // görüntüyle yapılır ve tüm ekranı kopyalamak gerekmez.
            val cursorArea = pointer?.let { cursorArea(raw, it.x - bounds.x, it.y - bounds.y) }
            val underCursor = cursorArea?.let { raw.getRGB(it.x, it.y, it.width, it.height, null, 0, it.width) }
            try {
                if (pointer != null) drawCursor(raw, pointer.x - bounds.x, pointer.y - bounds.y)
                val frame = scaleDown(raw, maxWidth)
                EncodedFrame(frame.width, frame.height, encoder.encode(frame, quality))
            } finally {
                if (cursorArea != null) {
                    raw.setRGB(cursorArea.x, cursorArea.y, cursorArea.width, cursorArea.height, underCursor, 0, cursorArea.width)
                }
            }
        }

    override fun close() = encoder.close()
}

/** [drawCursor]'ın değiştirebileceği alan (kenar yumuşatma payıyla), görüntüye kırpılmış; boşsa `null`. */
private fun cursorArea(image: BufferedImage, x: Int, y: Int): java.awt.Rectangle? =
    java.awt.Rectangle(x - 2, y - 2, 18, 25)
        .intersection(java.awt.Rectangle(0, 0, image.width, image.height))
        .takeUnless { it.isEmpty }

private fun drawCursor(image: BufferedImage, x: Int, y: Int) {
    if (x < 0 || y < 0 || x >= image.width || y >= image.height) return
    val g = image.createGraphics()
    try {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        val arrow = java.awt.Polygon(
            intArrayOf(x, x, x + 4, x + 7, x + 10, x + 7, x + 13),
            intArrayOf(y, y + 17, y + 13, y + 20, y + 19, y + 12, y + 12),
            7,
        )
        g.color = java.awt.Color.WHITE
        g.fillPolygon(arrow)
        g.color = java.awt.Color.BLACK
        g.drawPolygon(arrow)
    } finally {
        g.dispose()
    }
}

private fun scaleDown(source: BufferedImage, maxWidth: Int): BufferedImage {
    if (source.width <= maxWidth) return source
    val height = (source.height.toLong() * maxWidth / source.width).toInt().coerceAtLeast(1)
    val scaled = BufferedImage(maxWidth, height, BufferedImage.TYPE_INT_RGB)
    val graphics = scaled.createGraphics()
    try {
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        graphics.drawImage(source, 0, 0, maxWidth, height, null)
    } finally {
        graphics.dispose()
    }
    return scaled
}

/** Kareler arasında aynı JPEG yazıcısını kullanır. [close] kodlama sürerken başka iş parçacığından gelebilir. */
private class JpegEncoder {
    private var writer: ImageWriter? = null
    private var closed = false

    @Synchronized
    fun encode(image: BufferedImage, quality: Float): ByteArray {
        check(!closed) { "Yakalayıcı kapatıldı" }
        val active = writer ?: ImageIO.getImageWritersByFormatName("jpeg").next().also { writer = it }
        val params = active.defaultWriteParam.apply {
            compressionMode = ImageWriteParam.MODE_EXPLICIT
            compressionQuality = quality.coerceIn(0.05f, 1f)
        }
        val out = ByteArrayOutputStream(256 * 1024)
        try {
            // Bellek akışı: ImageIO varsayılanı her kare için diskte geçici dosya açar.
            MemoryCacheImageOutputStream(out).use { stream ->
                active.output = stream
                active.write(null, IIOImage(image, null, null), params)
            }
        } finally {
            active.reset()
        }
        return out.toByteArray()
    }

    @Synchronized
    fun close() {
        closed = true
        writer?.dispose()
        writer = null
    }
}

actual fun createScreenCapturer(): ScreenCapturer? =
    if (GraphicsEnvironment.isHeadless()) null else runCatching { JvmScreenCapturer() }.getOrNull()

actual fun decodeImage(bytes: ByteArray): ImageBitmap? =
    runCatching { org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()

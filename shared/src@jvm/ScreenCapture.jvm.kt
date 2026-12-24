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

/**
 * java.awt.Robot ile birincil ekranı yakalar.
 * Notlar: macOS'ta Screen Recording izni gerekir (yoksa boş/duvar kâğıdı görünür);
 * Linux'ta Wayland oturumlarında Robot siyah kare verir (X11 çalışır) → Faz 5'te PipeWire.
 */
private class JvmScreenCapturer : ScreenCapturer {
    private val robot = Robot()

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
            previousPixels = pixels?.copyOf() // İmleç çizimi ham pikseli bozacağından kopya tutulur.
            previousPointer = pointer
            if (unchanged && !force) return@withContext null
            if (pointer != null) drawCursor(raw, pointer.x - bounds.x, pointer.y - bounds.y)
            val frame = scaleDown(raw, maxWidth)
            EncodedFrame(frame.width, frame.height, encodeJpeg(frame, quality))
        }

    override fun close() = Unit
}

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

private fun encodeJpeg(image: BufferedImage, quality: Float): ByteArray {
    val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
    val params = writer.defaultWriteParam.apply {
        compressionMode = ImageWriteParam.MODE_EXPLICIT
        compressionQuality = quality.coerceIn(0.05f, 1f)
    }
    val out = ByteArrayOutputStream()
    try {
        ImageIO.createImageOutputStream(out).use { stream ->
            writer.output = stream
            writer.write(null, IIOImage(image, null, null), params)
        }
    } finally {
        writer.dispose()
    }
    return out.toByteArray()
}

actual fun createScreenCapturer(): ScreenCapturer? =
    if (GraphicsEnvironment.isHeadless()) null else runCatching { JvmScreenCapturer() }.getOrNull()

actual fun decodeImage(bytes: ByteArray): ImageBitmap? =
    runCatching { org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()

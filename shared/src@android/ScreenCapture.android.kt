package org.percin.ultimatelink

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

// TODO (Faz 3b): MediaProjection + foreground service ile ekran paylaşımı.
actual fun createScreenCapturer(): ScreenCapturer? = null

actual fun createHostScreens(): HostScreens? = null

actual fun decodeImage(bytes: ByteArray): ImageBitmap? =
    runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()

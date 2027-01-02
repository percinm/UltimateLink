package org.percin.ultimatelink

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap

// TODO (Faz 5): ReplayKit Broadcast Extension ile ekran paylaşımı.
actual fun createScreenCapturer(): ScreenCapturer? = null

actual fun createHostScreens(): HostScreens? = null

actual fun decodeImage(bytes: ByteArray): ImageBitmap? =
    runCatching { org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()

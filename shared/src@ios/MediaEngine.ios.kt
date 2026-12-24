package org.percin.ultimatelink

import androidx.compose.ui.graphics.ImageBitmap
import org.percin.ultimatelink.protocol.Message

// WebRTC bu platformda henüz yok (aşama 1b: webrtc-kmp). JPEG akışı kullanılır.
actual fun isWebRtcHostSupported(): Boolean = false

actual fun isWebRtcViewerSupported(): Boolean = false

actual fun createMediaHost(onSignal: (Message) -> Unit, onState: (MediaState) -> Unit): MediaPeer? = null

actual fun createMediaViewer(
    onSignal: (Message) -> Unit,
    onFrame: (ImageBitmap, String) -> Unit,
    onNativeVideo: (Int, Int, String) -> Unit,
    onState: (MediaState) -> Unit,
): MediaPeer? = null

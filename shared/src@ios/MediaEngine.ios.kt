package org.percin.ultimatelink

import org.percin.ultimatelink.protocol.Message

// WebRTC bu platformda henüz yok (aşama 1b: webrtc-kmp). JPEG akışı kullanılır.
actual fun isWebRtcHostSupported(): Boolean = false

actual fun isWebRtcViewerSupported(): Boolean = false

actual fun createMediaHost(onSignal: (Message) -> Unit, onState: (MediaState) -> Unit, screen: String?): MediaPeer? = null

actual fun createMediaViewer(
    onSignal: (Message) -> Unit,
    onFrame: (ScreenFrame, String) -> Unit,
    onNativeVideo: (Int, Int, String) -> Unit,
    onState: (MediaState) -> Unit,
    extra: Boolean,
): MediaPeer? = null

actual fun hardwareVideoDecoders(): List<String> = emptyList()

actual fun videoFrameLock(block: () -> Unit) = block()

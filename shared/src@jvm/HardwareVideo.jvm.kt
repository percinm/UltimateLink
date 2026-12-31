package org.percin.ultimatelink

import dev.onvoid.webrtc.PeerConnectionFactory
import dev.onvoid.webrtc.media.video.codec.HardwareVideoDecoderFactory
import dev.onvoid.webrtc.media.video.codec.HardwareVideoEncoderFactory

/**
 * webrtc-java'nın donanım video kodlayıcıları (Windows: NVENC/Media Foundation, macOS: VideoToolbox). Bu fabrikalar
 * donanımın desteklemediği biçimlerde yazılıma döner. Kurulamazlarsa kütüphanenin varsayılanı kullanılır.
 */
internal object HardwareVideo {
    fun factoryBuilder(): PeerConnectionFactory.Builder = PeerConnectionFactory.builder().apply {
        runCatching { HardwareVideoEncoderFactory() }.onSuccess { setVideoEncoderFactory(it) }
        runCatching { HardwareVideoDecoderFactory() }.onSuccess { setVideoDecoderFactory(it) }
    }

    /** Donanımla kodlanabilen biçimlerin adları. Yalnızca native kütüphane yüklendikten sonra okunmalı. */
    val encoders: List<String> by lazy {
        runCatching { HardwareVideoEncoderFactory().hardwareCodecs.map { it.name }.distinct() }.getOrDefault(emptyList())
    }

    /** Donanımla çözülebilen biçimlerin adları. Yalnızca native kütüphane yüklendikten sonra okunmalı. */
    val decoders: List<String> by lazy {
        runCatching { HardwareVideoDecoderFactory().hardwareCodecs.map { it.name }.distinct() }.getOrDefault(emptyList())
    }
}

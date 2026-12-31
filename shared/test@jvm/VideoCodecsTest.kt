package org.percin.ultimatelink

import org.percin.ultimatelink.protocol.Message
import org.percin.ultimatelink.protocol.ProtocolJson
import org.percin.ultimatelink.protocol.SessionRequest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class VideoCodecsTest {
    private val gpu = listOf("H264", "AV1", "H265")

    @Test
    fun bestCodecSupportedByBothSidesComesFirst() {
        assertEquals(listOf("AV1", "H264"), VideoCodecs.preferred(gpu, listOf("VP9", "H264", "AV1")))
        assertEquals(listOf("H264"), VideoCodecs.preferred(gpu, listOf("H264", "VP8")))
        assertEquals(listOf("H264"), VideoCodecs.preferred(listOf("H264"), listOf("AV1", "H264")))
    }

    /** Donanım yoksa, izleyici eskiyse ya da ortak biçim yalnızca H.265 ise bugünkü sıra (VP8) kalır. */
    @Test
    fun otherwiseLibraryOrderStays() {
        assertEquals(emptyList(), VideoCodecs.preferred(emptyList(), gpu))
        assertEquals(emptyList(), VideoCodecs.preferred(gpu, emptyList()))
        assertEquals(emptyList(), VideoCodecs.preferred(gpu, listOf("H265")))
    }

    @Test
    fun orderKeepsEveryCodec() {
        val codecs = listOf("VP8", "rtx", "VP9", "H264", "AV1", "red")
        assertEquals(listOf("AV1", "H264", "VP8", "rtx", "VP9", "red"), VideoCodecs.order(codecs, listOf("AV1", "H264")) { it })
        assertEquals(codecs, VideoCodecs.order(codecs, emptyList()) { it })
    }

    @Test
    fun requestFromOlderVersionHasNoDecoders() {
        val old = ProtocolJson.decodeFromString<Message>("""{"type":"session_request","mode":"VIEW"}""") as SessionRequest
        assertEquals(emptyList(), old.hardwareDecoders)
    }

    @Test
    fun statsShowCodecAndRecentDrops() {
        val summary = StatsSummarizer(host = false)
        fun entries(dropped: Int) = listOf(
            "inbound-rtp" to mapOf("kind" to "video", "framesDropped" to dropped, "decoderImplementation" to "MediaFoundation"),
            "codec" to mapOf("mimeType" to "audio/opus"),
            "codec" to mapOf("mimeType" to "video/AV1"),
        )
        summary.summarize(entries(10))
        val text = summary.summarize(entries(14))
        assertContains(text, "düşen kare 14.0 (son 2 sn: 4.0)")
        assertContains(text, "AV1 (MediaFoundation)")
    }

    @Test
    fun onlyTheH264LevelIsRaised() {
        val sdp = "a=fmtp:96 packetization-mode=1;profile-level-id=640c1f\r\na=fmtp:98 profile-level-id=42e01f;x=1\r\na=fmtp:45 level-idx=5;profile=0\r\n"
        assertEquals(sdp.replace("640c1f", "640c34").replace("42e01f", "42e034"), VideoCodecs.raiseH264Level(sdp))
    }
}

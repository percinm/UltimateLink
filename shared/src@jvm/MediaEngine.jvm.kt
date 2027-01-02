package org.percin.ultimatelink

import androidx.compose.ui.graphics.asComposeImageBitmap
import dev.onvoid.webrtc.*
import dev.onvoid.webrtc.media.FourCC
import dev.onvoid.webrtc.media.MediaType
import dev.onvoid.webrtc.media.audio.AudioTrack
import dev.onvoid.webrtc.media.video.VideoBufferConverter
import dev.onvoid.webrtc.media.video.VideoFrame
import dev.onvoid.webrtc.media.video.VideoTrack
import dev.onvoid.webrtc.media.video.VideoTrackSink
import dev.onvoid.webrtc.media.video.desktop.ScreenCapturer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.percin.ultimatelink.net.ServerLog
import org.percin.ultimatelink.protocol.HostNotice
import org.percin.ultimatelink.protocol.Message
import org.percin.ultimatelink.protocol.RtcAnswer
import org.percin.ultimatelink.protocol.RtcIce
import org.percin.ultimatelink.protocol.RtcOffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * webrtc-java (libwebrtc + JNI). Native kütüphane classpath'teki platform jar'ından yüklenir;
 * yüklenemezse WebRTC "desteklenmiyor" sayılır ve uygulama JPEG akışına döner.
 */
private val factoryResult: Result<PeerConnectionFactory> by lazy {
    runCatching {
        // Host için seçilmiş bir geri döngü ses aygıtı varsa, fabrika o aygıtı kaydedecek bir ses modülüyle kurulur.
        HostAudio.createFactory() ?: HardwareVideo.factoryBuilder().build()
    }
}

private val factory: PeerConnectionFactory get() = factoryResult.getOrThrow()

/**
 * Düşük gecikmeli izleyici: kareler düzgün akış için bekletilmez, çözülür çözülmez verilir (ölçüm: gönderimden gösterime
 * 16 ms yerine 4 ms). Ayar fabrika kurulurken okunur, bu yüzden ayrı bir fabrikadır.
 */
private val lowLatencyFactory: PeerConnectionFactory? by lazy {
    runCatching { HardwareVideo.factoryBuilder().setFieldTrials(mapOf("WebRTC-ForcePlayoutDelay" to "min_ms:0,max_ms:0")).build() }.getOrNull()
}

private fun viewerFactory(): PeerConnectionFactory =
    if (AppSettings.lowLatency.value) lowLatencyFactory ?: factory else factory

actual fun isWebRtcHostSupported(): Boolean = factoryResult.isSuccess && !java.awt.GraphicsEnvironment.isHeadless()

actual fun isWebRtcViewerSupported(): Boolean = factoryResult.isSuccess

actual fun hardwareVideoDecoders(): List<String> = if (factoryResult.isSuccess) HardwareVideo.decoders else emptyList()

actual fun createMediaHost(onSignal: (Message) -> Unit, onState: (MediaState) -> Unit, screen: String?): MediaPeer? =
    runCatching { HostPeer(onSignal, onState, screen) }.getOrNull()

actual fun createMediaViewer(
    onSignal: (Message) -> Unit,
    onFrame: (ScreenFrame, String) -> Unit,
    onNativeVideo: (Int, Int, String) -> Unit,
    onState: (MediaState) -> Unit,
    extra: Boolean,
): MediaPeer? = runCatching { ViewerPeer(onSignal, onFrame, onState, extra) }.getOrNull()

/** Host ve izleyicide ortak: bağlantı, ICE adayı kuyruğu, SDP yardımcıları. */
private abstract class BasePeer(
    protected val onSignal: (Message) -> Unit,
    private val onState: (MediaState) -> Unit,
    private val hostSide: Boolean,
    /** Ayrı penceredeki ek yayın: bilgi satırı ana yayınındır, buradan yazılmaz. */
    private val extra: Boolean,
) : MediaPeer, PeerConnectionObserver {
    private val statsScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var statsJob: Job? = null

    protected val pc: RTCPeerConnection =
        (if (hostSide) factory else viewerFactory()).createPeerConnection(RTCConfiguration(), this)

    private val lock = Any()
    private var remoteDescriptionSet = false
    private val pendingIce = mutableListOf<RTCIceCandidate>()

    @Volatile
    protected var closed = false

    // LAN'da STUN/TURN yok: yalnızca yerel (host) adaylar yeterli.
    override fun onIceCandidate(candidate: RTCIceCandidate) {
        if (closed) return
        onSignal(RtcIce(candidate.sdpMid, candidate.sdpMLineIndex, candidate.sdp))
    }

    override fun onConnectionChange(state: RTCPeerConnectionState) {
        report("bağlantı: $state")
        when (state) {
            RTCPeerConnectionState.CONNECTED -> {
                onState(MediaState.CONNECTED)
                onConnected()
            }
            RTCPeerConnectionState.FAILED -> onState(MediaState.FAILED)
            else -> Unit
        }
    }

    /** Bağlantı kurulunca çağrılır (host bit hızı ipucunu burada yeniden uygular). */
    protected open fun onConnected() {
        startStats()
    }

    /** Bağlanınca 2 sn'de bir istatistik toplayıp ekrana yazar. */
    private fun startStats() {
        if (statsJob != null) return
        val summarizer = StatsSummarizer(hostSide)
        statsJob = statsScope.launch {
            while (isActive) {
                delay(2_000)
                fetchStats(pc) { entries ->
                    if (!extra) MediaDiagnostics.setStats(summarizer.summarize(entries))
                    onStats(entries)
                }
            }
        }
    }

    /** Her istatistik turunda, kütüphanenin iş parçacığında çağrılır. */
    protected open fun onStats(entries: List<Pair<String, Map<String, Any?>>>) = Unit

    /**
     * Bit hızı ipucu (seçilen [StreamQuality] profilinden). webrtc-java'nın bu sürümünde `setBitrate` varsa yansıma ile
     * çağrılır (derleme zamanında API'ye bağımlı olmamak için); yoksa sessizce atlanır ve tanılamaya yazılır.
     */
    protected fun applyBitrateHints() {
        if (!SdpTuning.API_HINTS_ENABLED) return
        val quality = MediaTuning.quality
        val result = runCatching {
            val method = pc.javaClass.getMethod(
                "setBitrate",
                // Boxed Integer (null kabul eden parametreler): primitif tür DEĞİL.
                Int::class.javaObjectType,
                Int::class.javaObjectType,
                Int::class.javaObjectType,
            )
            method.invoke(
                pc,
                null,
                Integer.valueOf(quality.startBitrateBps),
                Integer.valueOf(quality.maxBitrateBps),
            )
        }
        report(
            if (result.isSuccess) {
                "bit hızı ipucu uygulandı (${quality.startMbps}–${quality.maxMbps} Mbps)"
            } else {
                "bit hızı ipucu uygulanamadı: ${result.exceptionOrNull()?.javaClass?.simpleName}"
            },
        )
    }

    protected fun report(text: String) {
        if (!extra) MediaDiagnostics.report(text)
    }

    protected fun fail(reason: String? = null) {
        report("WebRTC hatası: ${reason ?: "bilinmiyor"}")
        if (!closed) onState(MediaState.FAILED)
    }

    protected fun applyRemote(sdp: String, type: RTCSdpType, next: () -> Unit) {
        pc.setRemoteDescription(
            RTCSessionDescription(type, sdp),
            object : SetSessionDescriptionObserver {
                override fun onSuccess() {
                    flushIce()
                    next()
                }

                override fun onFailure(error: String?) = fail(error)
            },
        )
    }

    /** SDP ayarlandıktan sonra gelmesi gereken ICE adayları, ondan önce gelirse bekletilir. */
    protected fun addIce(message: RtcIce) {
        val candidate = RTCIceCandidate(message.sdpMid, message.sdpMLineIndex, message.candidate)
        synchronized(lock) {
            if (!remoteDescriptionSet) {
                pendingIce += candidate
                return
            }
        }
        runCatching { pc.addIceCandidate(candidate) }
    }

    private fun flushIce() {
        val ready = synchronized(lock) {
            remoteDescriptionSet = true
            pendingIce.toList().also { pendingIce.clear() }
        }
        ready.forEach { runCatching { pc.addIceCandidate(it) } }
    }

    protected fun setLocal(description: RTCSessionDescription, done: () -> Unit) {
        if (closed) return
        pc.setLocalDescription(
            description,
            object : SetSessionDescriptionObserver {
                override fun onSuccess() = done()

                override fun onFailure(error: String?) = fail(error)
            },
        )
    }

    override fun close() {
        closed = true
        statsScope.cancel()
        runCatching { pc.close() }
    }
}

/**
 * webrtc-java'nın istatistik API'sini yansıma ile okur (sınıf/yöntem adlarına derleme zamanında bağlı değil).
 * Başarısız olursa sessizce atlanır; bu durumda istatistik satırı boş kalır.
 */
private fun fetchStats(pc: RTCPeerConnection, done: (List<Pair<String, Map<String, Any?>>>) -> Unit) {
    runCatching {
        val callbackClass = Class.forName("dev.onvoid.webrtc.RTCStatsCollectorCallback")
        val callback = java.lang.reflect.Proxy.newProxyInstance(callbackClass.classLoader, arrayOf(callbackClass)) { _, method, args ->
            if (method.name == "onStatsDelivered") {
                runCatching {
                    val report = args!![0]
                    val stats = report.javaClass.getMethod("getStats").invoke(report) as Map<*, *>
                    done(
                        stats.values.mapNotNull { stat ->
                            if (stat == null) return@mapNotNull null
                            val type = stat.javaClass.getMethod("getType").invoke(stat).toString()
                            val attributes = (stat.javaClass.getMethod("getAttributes").invoke(stat) as Map<*, *>)
                                .entries.associate { it.key.toString() to it.value }
                            type to attributes
                        },
                    )
                }
            }
            null
        }
        pc.javaClass.getMethod("getStats", callbackClass).invoke(pc, callback)
    }
}

/** Ekranı webrtc-java'nın masaüstü kaynağıyla yakalar ve video parçası olarak gönderir. [screen]: ayrı penceredeki ekran; `null`: seçili olan. */
private class HostPeer(
    onSignal: (Message) -> Unit,
    onState: (MediaState) -> Unit,
    private val screen: String?,
) : BasePeer(onSignal, onState, hostSide = true, extra = screen != null) {
    private val captureScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Yakalama değiştirilirken bağlantı kapatılmasın (ve tersi). */
    private val captureLock = Any()
    private var capture: ScreenSource? = null
    private var videoSender: RTCRtpSender? = null
    private val watch = CaptureWatch()
    private var noticed = false
    private var audioTrack: AutoCloseable? = null
    private var tuning: SenderTuning? = null

    init {
        try {
            val opened = openCapture()
            capture = opened
            val rtpSender = pc.addTrack(opened.track, listOf("ultimatelink"))
            videoSender = rtpSender
            preferHardwareCodecs()
            val sender = SenderTuning(rtpSender)
            tuning = sender
            // Akışın kendi bit hızı üst sınırı: bağlantı kurulmadan yazılır (kütüphane saklar), bağlanınca yeniden uygulanır.
            sender.report(MediaTuning.quality, "kurulum")
            audioTrack = if (screen == null) HostAudio.addTrack(factory, pc) else null
            report(
                if (audioTrack != null) "video + ses parçası eklendi, teklif hazırlanıyor" else "video parçası eklendi, teklif hazırlanıyor",
            )

            pc.createOffer(
                RTCOfferOptions(),
                object : CreateSessionDescriptionObserver {
                    override fun onSuccess(description: RTCSessionDescription) {
                        val tuned = RTCSessionDescription(description.sdpType, SdpTuning.boostVideoBitrate(description.sdp))
                        setLocal(tuned) {
                            applyBitrateHints()
                            onSignal(RtcOffer(tuned.sdp))
                        }
                    }

                    override fun onFailure(error: String?) = fail(error)
                },
            )
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    /** Seçili ekranı (ya da hepsini) yakalamaya başlar. */
    private fun openCapture(): ScreenSource {
        if (screen != null) {
            val id = HostScreen.find(screen)?.source?.takeIf { it in sourceIds() } ?: error("Ekran kaynağı bulunamadı")
            return SingleScreen(factory, id)
        }
        val shared = HostScreen.shared()
        val ids = sourceIds()
        if (!HostScreen.showsAll || shared.size < 2) {
            // Eşleşmeyen ekranda kütüphanenin ilk ekranı.
            val id = shared.firstOrNull()?.source?.takeIf { it in ids } ?: ids.first()
            report("ekran kaynağı: id $id")
            return SingleScreen(factory, id)
        }
        report("ekran kaynağı: hepsi")
        if (HostOs.isMac) {
            val known = shared.mapNotNull { display -> display.source?.takeIf { it in ids }?.let { it to display.pixels } }
            return JoinedScreens(factory, known)
        }
        val limit = shared.map { it.pixels }.union()?.let { encodableSize(it.width, it.height) }
        return SingleScreen(factory, ALL_SCREENS, limit)
    }

    /** Kütüphanenin gördüğü ekranların kimlikleri. */
    private fun sourceIds(): List<Long> {
        val screens = ScreenCapturer()
        return try {
            screens.desktopSources.map { it.id }.sorted().ifEmpty { error("Ekran kaynağı bulunamadı") }
        } finally {
            runCatching { screens.dispose() }
        }
    }

    override fun screenChanged() {
        captureScope.launch { replaceCapture() }
    }

    /** Yeni yakalama açıp yayına takar; bağlantı ve kodlama ayarları aynı kalır. Açılamazsa eskisi sürer. */
    private fun replaceCapture() = synchronized(captureLock) {
        val sender = videoSender
        if (closed || sender == null) return@synchronized
        val fresh = try {
            openCapture()
        } catch (e: Throwable) {
            report("ekran açılamadı: ${e.message}")
            return@synchronized
        }
        try {
            sender.replaceTrack(fresh.track)
        } catch (e: Throwable) {
            report("ekran değiştirilemedi: ${e.message}")
            fresh.close()
            return@synchronized
        }
        capture?.close()
        capture = fresh
    }

    /** İşletim sistemi yakalamayı kestiyse (ör. monitör bir an kopunca macOS) yeniden başlatır. */
    override fun onStats(entries: List<Pair<String, Map<String, Any?>>>) {
        // Linux/Wayland: kaynak durağan ekranda kare vermez ve yeniden başlatmak ekran seçme penceresini açar.
        if (HostOs.isLinux) return
        val frames = entries.firstOrNull { (type, values) -> "source" in type.lowercase() && values["kind"] == "video" }
            ?.second?.get("frames")?.toString()?.toDoubleOrNull()?.toLong()
        captureScope.launch { checkCapture(frames) }
    }

    private fun checkCapture(frames: Long?) = synchronized(captureLock) {
        if (closed) return@synchronized
        when (watch.sample(frames, ended = capture?.ended == true)) {
            CaptureWatch.Step.NONE -> Unit
            CaptureWatch.Step.RESTART -> {
                ServerLog.add("ekran yakalama durdu, yeniden başlatılıyor (${watch.attempts}. deneme)")
                // Kısa kesintide izleyici rahatsız edilmez.
                if (watch.attempts == NOTICE_ATTEMPT) {
                    noticed = true
                    onSignal(HostNotice("Ekran görüntüsü alınamıyor, yeniden deneniyor…"))
                }
                replaceCapture()
            }
            CaptureWatch.Step.RECOVERED -> {
                ServerLog.add("ekran yakalama sürüyor")
                if (noticed) onSignal(HostNotice(""))
                noticed = false
            }
        }
    }

    /** Teklifte iki tarafın da donanımla desteklediği biçimi öne alır (`VideoCodecs`). Olmazsa kütüphanenin sırası kalır. */
    private fun preferHardwareCodecs() {
        val preferred = VideoCodecs.preferred(HardwareVideo.encoders, MediaTuning.viewerDecoders)
        if (preferred.isEmpty()) return
        runCatching {
            val codecs = factory.getRtpSenderCapabilities(MediaType.VIDEO).codecs
            // Ses parçası sonra eklenir: şu an tek alıcı-verici videonundur.
            pc.transceivers.single().setCodecPreferences(VideoCodecs.order(codecs, preferred) { it.name })
        }.onFailure { report("donanım kodlaması seçilemedi: $it") }
    }

    override fun handleSignal(message: Message) {
        when (message) {
            is RtcAnswer -> applyRemote(if (HostOs.isMac) VideoCodecs.raiseH264Level(message.sdp) else message.sdp, RTCSdpType.ANSWER) {}
            is RtcIce -> addIce(message)
            else -> Unit
        }
    }

    override fun onConnected() {
        super.onConnected()
        applyBitrateHints()
        tuning?.report(MediaTuning.quality, "bağlandı")
    }

    override fun applyQuality() {
        applyBitrateHints()
        tuning?.report(MediaTuning.quality, "oturum içinde")
    }

    override fun close() {
        closed = true
        captureScope.cancel()
        synchronized(captureLock) {
            // Ayrılmazsa kapanan bağlantı görüntü kaynağını bırakmaz: her kapanışta bir ekran karesi (~8 MB) sızar.
            runCatching { videoSender?.replaceTrack(null) }
            super.close()
            capture?.close()
            capture = null
            runCatching { audioTrack?.close() }
        }
    }

    private companion object {
        /** libwebrtc: bütün masaüstü. */
        const val ALL_SCREENS = -1L

        /** İzleyiciye bu denemede haber verilir. */
        const val NOTICE_ATTEMPT = 2
    }
}

private val frameLock = Any()

actual fun videoFrameLock(block: () -> Unit) = synchronized(frameLock, block)

/** Gelen video karelerini I420 → ARGB çevirip Compose bitmap'i olarak verir. */
private class ViewerPeer(
    onSignal: (Message) -> Unit,
    private val onFrame: (ScreenFrame, String) -> Unit,
    onState: (MediaState) -> Unit,
    extra: Boolean,
) : BasePeer(onSignal, onState, hostSide = false, extra) {
    private val audioFlow = MutableStateFlow(false)
    private var remoteAudio: AudioTrack? = null

    @Volatile
    private var audioEnabled = true

    override val hasAudio: StateFlow<Boolean> get() = audioFlow

    override fun setAudioEnabled(enabled: Boolean) {
        audioEnabled = enabled
        runCatching { remoteAudio?.isEnabled = enabled }
    }

    private val converting = AtomicBoolean(false)

    /** Yalnızca [converting] alınmışken kullanılır. */
    @Volatile
    private var pixels = ByteArray(0)

    /** Ekrandaki son kare; yenisi yayınlanınca [videoFrameLock] içinde kapatılır. */
    private var shown: Bitmap? = null
    private var framesInSecond = 0
    private var secondStart = System.nanoTime()
    private var fps = 0

    @Volatile
    private var errorReported = false

    private val sink = VideoTrackSink { frame ->
        // Kare burada bırakılmalı: kütüphane bırakmaz ve her kare (1080p'de ~3 MB) bellekte kalır, dakikada ~10 GB.
        try {
            show(frame)
        } finally {
            frame.release()
        }
    }

    private fun show(frame: VideoFrame) {
        // Çevirme yetişemezse ara kareler atılır; her zaman en yeni kare gösterilir.
        if (closed || !converting.compareAndSet(false, true)) return
        try {
            val buffer = frame.buffer
            val width = buffer.width
            val height = buffer.height
            // Dizi kareler arasında yeniden kullanılır: installPixels baytları kendi belleğine kopyalar.
            if (pixels.size != width * height * 4) pixels = ByteArray(width * height * 4)
            val argb = pixels
            VideoBufferConverter.convertFromI420(buffer, argb, FourCC.ARGB)
            // libyuv "ARGB" bellekte B,G,R,A sırasıdır = Skia BGRA_8888.
            val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
            val bitmap = Bitmap()
            check(bitmap.installPixels(info, argb, width * 4)) { "piksel belleği ayrılamadı" }
            bitmap.setImmutable()
            framesInSecond++
            val now = System.nanoTime()
            if (now - secondStart >= 1_000_000_000L) {
                fps = (framesInSecond * 1_000_000_000L / (now - secondStart)).toInt()
                framesInSecond = 0
                secondStart = now
            }
            // Bit eşlemi (1080p'de ~8 MB) çöp toplayıcı geç bırakır; saniyede 60 kare gigabaytlarca birikirdi.
            videoFrameLock {
                onFrame(ScreenFrame(bitmap.asComposeImageBitmap()), "WebRTC • ${width}×${height} • $fps kare/sn")
                shown?.close()
                shown = bitmap
            }
        } catch (e: Throwable) {
            if (!errorReported) {
                errorReported = true
                report("kare dönüştürme hatası: $e")
            }
        } finally {
            converting.set(false)
        }
    }

    override fun onTrack(transceiver: RTCRtpTransceiver) {
        val received = transceiver.receiver.track
        report("parça alındı: ${received?.javaClass?.simpleName}")
        if (received is VideoTrack) received.addSink(sink)
        if (received is AudioTrack) {
            remoteAudio = received
            runCatching { received.isEnabled = audioEnabled }
            audioFlow.value = true
        }
    }

    override fun handleSignal(message: Message) {
        when (message) {
            is RtcOffer -> applyRemote(message.sdp, RTCSdpType.OFFER) {
                pc.createAnswer(
                    RTCAnswerOptions(),
                    object : CreateSessionDescriptionObserver {
                        override fun onSuccess(description: RTCSessionDescription) {
                            val tuned = RTCSessionDescription(description.sdpType, SdpTuning.boostVideoBitrate(description.sdp))
                            setLocal(tuned) { onSignal(RtcAnswer(tuned.sdp)) }
                        }

                        override fun onFailure(error: String?) = fail(error)
                    },
                )
            }
            is RtcIce -> addIce(message)
            else -> Unit
        }
    }
}

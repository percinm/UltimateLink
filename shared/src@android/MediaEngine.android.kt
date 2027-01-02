package org.percin.ultimatelink

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import android.os.Build
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.percin.ultimatelink.net.ServerLog
import org.percin.ultimatelink.protocol.Message
import org.percin.ultimatelink.protocol.RtcAnswer
import org.percin.ultimatelink.protocol.RtcIce
import org.percin.ultimatelink.protocol.RtcOffer
import org.webrtc.*
import kotlin.time.Duration.Companion.milliseconds

/** Android kabuğu (MainActivity) uygulama bağlamını buraya verir; WebRTC başlatmak için gerekir. */
object AndroidPlatform {
    lateinit var appContext: Context

    /**
     * MainActivity'nin bağladığı: sistem "ekran yakalama" iznini ister, sonucu (izin verilmediyse `null`)
     * geri çağrıya verir. Activity yoksa `null` kalır.
     */
    var requestProjection: ((onResult: (Intent?) -> Unit) -> Unit)? = null

    /** Ekran paylaşım servisi ön plana geçince çağırdığı kanca (MediaProjection ancak ondan sonra alınabilir). */
    var sharingServiceReady: (() -> Unit)? = null

    const val SHARE_SERVICE_CLASS = "org.percin.ultimatelink.ScreenShareService"
}

/** Google'ın org.webrtc kütüphanesi (stream-webrtc-android). Başlatılamazsa WebRTC "desteklenmiyor" sayılır. */
object AndroidWebRtc {
    val eglBase: EglBase by lazy { EglBase.create() }

    private val factoryResult: Result<PeerConnectionFactory> by lazy {
        runCatching {
            initialize()
            PeerConnectionFactory.builder()
                .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase.eglBaseContext))
                .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true))
                .createPeerConnectionFactory()
        }
    }

    /** Düşük gecikmede kareler bekletilmeden gösterilir. WebRTC bu ayarı süreç genelinde tutar; her izleyiciden önce yenilenir. */
    fun initialize() {
        val trials = if (AppSettings.lowLatency.value) "WebRTC-ForcePlayoutDelay/min_ms:0,max_ms:0/" else ""
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(AndroidPlatform.appContext)
                .setFieldTrials(trials)
                .createInitializationOptions(),
        )
    }

    val supported: Boolean get() = factoryResult.isSuccess
    val factory: PeerConnectionFactory get() = factoryResult.getOrThrow()
}

/** Gelen video parçasını, ekranda varsa SurfaceViewRenderer'a bağlar. Görünüm sonradan da oluşabilir. */
object RemoteVideoHub {
    private var track: VideoTrack? = null
    private var renderer: SurfaceViewRenderer? = null

    @Synchronized
    fun setTrack(newTrack: VideoTrack?) {
        val view = renderer
        if (view != null) runCatching { track?.removeSink(view) }
        track = newTrack
        if (view != null) runCatching { newTrack?.addSink(view) }
    }

    @Synchronized
    fun setRenderer(newRenderer: SurfaceViewRenderer?) {
        val current = track
        val old = renderer
        if (old != null) runCatching { current?.removeSink(old) }
        renderer = newRenderer
        if (newRenderer != null) runCatching { current?.addSink(newRenderer) }
    }
}

actual fun isWebRtcHostSupported(): Boolean =
    runCatching { AndroidWebRtc.supported && AndroidPlatform.requestProjection != null }.getOrDefault(false)

actual fun isWebRtcViewerSupported(): Boolean = runCatching { AndroidWebRtc.supported }.getOrDefault(false)

actual fun hardwareVideoDecoders(): List<String> = runCatching {
    // DefaultVideoDecoderFactory yazılımla çözülenleri de sayar; burada yalnızca donanım.
    HardwareVideoDecoderFactory(AndroidWebRtc.eglBase.eglBaseContext).supportedCodecs.map { it.name }.distinct()
}.getOrDefault(emptyList())

actual fun createMediaHost(onSignal: (Message) -> Unit, onState: (MediaState) -> Unit, screen: String?): MediaPeer? =
    if (screen != null) null else runCatching { AndroidHostPeer(onSignal, onState) }.getOrNull()

actual fun createMediaViewer(
    onSignal: (Message) -> Unit,
    onFrame: (ScreenFrame, String) -> Unit,
    onNativeVideo: (Int, Int, String) -> Unit,
    onState: (MediaState) -> Unit,
    extra: Boolean,
): MediaPeer? = if (extra) null else runCatching {
    if (AndroidWebRtc.supported) AndroidWebRtc.initialize()
    AndroidViewerPeer(onSignal, onNativeVideo, onState)
}.getOrNull()

private open class SdpAdapter : SdpObserver {
    override fun onCreateSuccess(description: SessionDescription) = Unit

    override fun onSetSuccess() = Unit

    override fun onCreateFailure(error: String?) = Unit

    override fun onSetFailure(error: String?) = Unit
}

/** Host ve izleyicide ortak: PeerConnection, ICE kuyruğu, SDP yardımcıları. */
private abstract class AndroidBasePeer(
    protected val onSignal: (Message) -> Unit,
    private val onState: (MediaState) -> Unit,
    private val hostSide: Boolean,
) : MediaPeer, PeerConnection.Observer {
    private val statsScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var statsJob: Job? = null

    private val lock = Any()
    private var remoteDescriptionSet = false
    private val pendingIce = mutableListOf<IceCandidate>()

    @Volatile
    protected var closed = false

    protected val pc: PeerConnection = AndroidWebRtc.factory.createPeerConnection(
        PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        },
        this,
    ) ?: error("PeerConnection oluşturulamadı")

    protected fun applyRemote(sdp: String, type: SessionDescription.Type, next: () -> Unit) {
        pc.setRemoteDescription(
            object : SdpAdapter() {
                override fun onSetSuccess() {
                    flushIce()
                    next()
                }

                override fun onSetFailure(error: String?) = fail(error)
            },
            SessionDescription(type, sdp),
        )
    }

    protected fun addIce(message: RtcIce) {
        val candidate = IceCandidate(message.sdpMid, message.sdpMLineIndex, message.candidate)
        synchronized(lock) {
            if (!remoteDescriptionSet) {
                pendingIce += candidate
                return
            }
        }
        pc.addIceCandidate(candidate)
    }

    private fun flushIce() {
        val ready = synchronized(lock) {
            remoteDescriptionSet = true
            pendingIce.toList().also { pendingIce.clear() }
        }
        ready.forEach { pc.addIceCandidate(it) }
    }

    protected fun setLocal(description: SessionDescription, done: () -> Unit) {
        pc.setLocalDescription(
            object : SdpAdapter() {
                override fun onSetSuccess() = done()

                override fun onSetFailure(error: String?) = fail(error)
            },
            description,
        )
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
                delay(2_000.milliseconds)
                runCatching {
                    pc.getStats { report ->
                        val entries = report.statsMap.values.map { stat ->
                            stat.type to stat.members.entries.associate { it.key to it.value }
                        }
                        MediaDiagnostics.setStats(summarizer.summarize(entries))
                    }
                }
            }
        }
    }

    /** Bit hızı ipucu (seçilen [StreamQuality] profilinden): ancak çağrı nesnesi oluştuktan (yerel SDP ayarlandıktan) sonra etki eder. */
    protected fun applyBitrateHints() {
        if (!SdpTuning.API_HINTS_ENABLED) return
        val quality = MediaTuning.quality
        val ok = runCatching { pc.setBitrate(null, quality.startBitrateBps, quality.maxBitrateBps) }
        MediaDiagnostics.report(
            "bit hızı ipucu: ${if (ok.getOrDefault(false)) "uygulandı (${quality.startMbps}–${quality.maxMbps} Mbps)" else "uygulanamadı"}",
        )
    }

    protected fun fail(reason: String? = null) {
        MediaDiagnostics.report("WebRTC hatası: ${reason ?: "bilinmiyor"}")
        if (!closed) onState(MediaState.FAILED)
    }

    override fun onIceCandidate(candidate: IceCandidate) {
        if (!closed) onSignal(RtcIce(candidate.sdpMid, candidate.sdpMLineIndex, candidate.sdp))
    }

    override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) {
        MediaDiagnostics.report("bağlantı: $newState")
        when (newState) {
            PeerConnection.PeerConnectionState.CONNECTED -> {
                onState(MediaState.CONNECTED)
                onConnected()
            }
            PeerConnection.PeerConnectionState.FAILED -> onState(MediaState.FAILED)
            else -> Unit
        }
    }

    override fun onTrack(transceiver: RtpTransceiver) = Unit

    override fun onSignalingChange(newState: PeerConnection.SignalingState) = Unit

    override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState) = Unit

    override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit

    override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState) = Unit

    override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit

    override fun onAddStream(stream: MediaStream) = Unit

    override fun onRemoveStream(stream: MediaStream) = Unit

    override fun onDataChannel(channel: DataChannel) = Unit

    override fun onRenegotiationNeeded() = Unit

    override fun close() {
        closed = true
        statsScope.cancel()
        runCatching { pc.close() }
    }
}

private class AndroidViewerPeer(
    onSignal: (Message) -> Unit,
    private val onNativeVideo: (Int, Int, String) -> Unit,
    onState: (MediaState) -> Unit,
) : AndroidBasePeer(onSignal, onState, false) {
    private var lastWidth = 0
    private var lastHeight = 0

    private var framesInSecond = 0
    private var secondStart = System.nanoTime()

    // Boyutu ve saniyedeki kare sayısını bildirir (tanılama: "WebRTC • 1920×1080 • 28 kare/sn").
    private val sizeSink = VideoSink { frame ->
        val width = frame.rotatedWidth
        val height = frame.rotatedHeight
        framesInSecond++
        val now = System.nanoTime()
        val elapsed = now - secondStart
        if (width != lastWidth || height != lastHeight || elapsed >= 1_000_000_000L) {
            val fps = if (elapsed >= 1_000_000_000L) (framesInSecond * 1_000_000_000L / elapsed).toInt() else 0
            if (elapsed >= 1_000_000_000L) {
                framesInSecond = 0
                secondStart = now
            }
            lastWidth = width
            lastHeight = height
            onNativeVideo(width, height, "WebRTC • ${width}×${height} • $fps kare/sn")
        }
    }

    override fun handleSignal(message: Message) {
        when (message) {
            is RtcOffer -> applyRemote(message.sdp, SessionDescription.Type.OFFER) { answer() }
            is RtcIce -> addIce(message)
            else -> Unit
        }
    }

    private fun answer() {
        pc.createAnswer(
            object : SdpAdapter() {
                override fun onCreateSuccess(description: SessionDescription) {
                    val tuned = SessionDescription(description.type, SdpTuning.boostVideoBitrate(description.description))
                    setLocal(tuned) { onSignal(RtcAnswer(tuned.description)) }
                }

                override fun onCreateFailure(error: String?) = fail(error)
            },
            MediaConstraints(),
        )
    }

    override fun onTrack(transceiver: RtpTransceiver) {
        val track = transceiver.receiver.track()
        MediaDiagnostics.report("parça alındı: ${track?.javaClass?.simpleName}")
        if (track is VideoTrack) {
            track.addSink(sizeSink)
            RemoteVideoHub.setTrack(track)
        }
        if (track is AudioTrack) {
            remoteAudio = track
            runCatching { track.setEnabled(audioEnabled) }
            hasAudio.value = true
        }
    }

    private var remoteAudio: AudioTrack? = null

    @Volatile
    private var audioEnabled = true

    override val hasAudio: StateFlow<Boolean>
        field = MutableStateFlow(false)

    override fun setAudioEnabled(enabled: Boolean) {
        audioEnabled = enabled
        runCatching { remoteAudio?.setEnabled(enabled) }
    }

    override fun close() {
        RemoteVideoHub.setTrack(null)
        super.close()
    }
}

/**
 * Ekran paylaşan Android host: sistem izni → ön plan servisi → MediaProjection (ScreenCapturerAndroid)
 * → WebRTC video parçası → teklif. İzin verilmezse ya da başlatma başarısız olursa FAILED bildirir.
 */
private class AndroidHostPeer(
    onSignal: (Message) -> Unit,
    onState: (MediaState) -> Unit,
) : AndroidBasePeer(onSignal, onState, true) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var capturer: ScreenCapturerAndroid? = null
    private var helper: SurfaceTextureHelper? = null
    private var track: VideoTrack? = null
    private var videoSender: RtpSender? = null

    init {
        scope.launch {
            try {
                start()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                fail(e.toString())
            }
        }
    }

    private suspend fun start() {
        val request = AndroidPlatform.requestProjection ?: error("Ekran yakalama isteği bağlı değil")
        MediaDiagnostics.report("ekran paylaşım izni isteniyor")
        val permission = suspendCancellableCoroutine<Intent?> { continuation ->
            request { result -> if (continuation.isActive) continuation.resumeWith(Result.success(result)) }
        } ?: error("Ekran paylaşım izni verilmedi")

        // Android 14+: MediaProjection ancak mediaProjection türünde bir ön plan servisi çalışırken alınabilir.
        val ready = CompletableDeferred<Unit>()
        AndroidPlatform.sharingServiceReady = { ready.complete(Unit) }
        val context = AndroidPlatform.appContext
        val service = shareServiceIntent(context)
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(service) else context.startService(service)
        withTimeout(5_000.milliseconds) { ready.await() }
        MediaDiagnostics.report("ön plan servisi hazır")

        val screenCapturer = ScreenCapturerAndroid(
            permission,
            object : MediaProjection.Callback() {
                override fun onStop() = fail()
            },
        )
        capturer = screenCapturer
        val textureHelper = SurfaceTextureHelper.create("screen-capture", AndroidWebRtc.eglBase.eglBaseContext)
        helper = textureHelper
        val source = AndroidWebRtc.factory.createVideoSource(true)
        screenCapturer.initialize(textureHelper, context, source.capturerObserver)

        // Uzun kenarı en çok 1920 piksele indir (WebRTC bit hızına göre ayrıca ölçekler).
        val metrics = context.resources.displayMetrics
        val longEdge = maxOf(metrics.widthPixels, metrics.heightPixels).coerceAtLeast(1)
        val scale = if (longEdge > MAX_EDGE) MAX_EDGE.toFloat() / longEdge else 1f
        val width = (metrics.widthPixels * scale).toInt() and 1.inv()
        val height = (metrics.heightPixels * scale).toInt() and 1.inv()
        screenCapturer.startCapture(width, height, FRAME_RATE)
        MediaDiagnostics.report("yakalama başladı ${width}×${height}")

        val videoTrack = AndroidWebRtc.factory.createVideoTrack("screen", source)
        track = videoTrack
        videoSender = pc.addTrack(videoTrack, listOf("ultimatelink"))
        applySenderTuning("kurulum")

        pc.createOffer(
            object : SdpAdapter() {
                override fun onCreateSuccess(description: SessionDescription) {
                    val tuned = SessionDescription(description.type, SdpTuning.boostVideoBitrate(description.description))
                    setLocal(tuned) {
                        applyBitrateHints()
                        MediaDiagnostics.report("teklif gönderildi")
                        onSignal(RtcOffer(tuned.description))
                    }
                }

                override fun onCreateFailure(error: String?) = fail(error)
            },
            MediaConstraints(),
        )
    }

    /**
     * Akışın kendi bit hızı üst sınırı ve bant yetmediğinde neyin feda edileceği (seçilen profile göre). Kurulumda yazılan
     * değer, çağrı nesnesi oluşmadan etkisiz kalabildiğinden bağlanınca yeniden uygulanır. Varsayılan davranış eskisi gibi
     * kare hızını korumaktır (oyun akışı gibi akıcılık önce gelir); "Yüksek kalite" çözünürlüğü korur.
     */
    private fun applySenderTuning(stage: String) {
        val quality = MediaTuning.quality
        val sender = videoSender ?: return
        val result = runCatching {
            val parameters = sender.parameters
            parameters.degradationPreference = if (quality.keepFramerate == false) {
                RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
            } else {
                RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE
            }
            parameters.encodings.forEach { it.maxBitrateBps = quality.maxBitrateBps }
            sender.setParameters(parameters)
        }
        val text = "yayın profili ${quality.label} ($stage): " +
            if (result.getOrDefault(false)) "üst sınır ${quality.maxMbps} Mbps uygulandı" else "uygulanamadı"
        MediaDiagnostics.report(text)
        ServerLog.add(text)
    }

    override fun onConnected() {
        super.onConnected()
        applyBitrateHints()
        applySenderTuning("bağlandı")
    }

    override fun applyQuality() {
        applyBitrateHints()
        applySenderTuning("oturum içinde")
    }

    override fun handleSignal(message: Message) {
        when (message) {
            is RtcAnswer -> applyRemote(message.sdp, SessionDescription.Type.ANSWER) {}
            is RtcIce -> addIce(message)
            else -> Unit
        }
    }

    override fun close() {
        super.close()
        scope.cancel()
        runCatching { capturer?.stopCapture() }
        runCatching { capturer?.dispose() }
        runCatching { helper?.dispose() }
        runCatching { track?.dispose() }
        AndroidPlatform.sharingServiceReady = null
        val context = AndroidPlatform.appContext
        runCatching { context.stopService(shareServiceIntent(context)) }
    }

    private fun shareServiceIntent(context: Context) =
        Intent().setClassName(context.packageName, AndroidPlatform.SHARE_SERVICE_CLASS)

    private companion object {
        const val MAX_EDGE = 1920
        const val FRAME_RATE = 60
    }
}

actual fun videoFrameLock(block: () -> Unit) = block()

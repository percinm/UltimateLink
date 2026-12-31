package org.percin.ultimatelink

import dev.onvoid.webrtc.PeerConnectionFactory
import dev.onvoid.webrtc.RTCPeerConnection
import dev.onvoid.webrtc.media.audio.AudioDeviceModuleBase

/**
 * Masaüstü host'un bilgisayar sesini göndermesi. Java'da portatif bir "sistem sesini yakala" API'si yoktur; bu yüzden
 * kullanıcı Ayarlar'dan bir geri döngü (loopback) giriş aygıtı seçer: macOS'ta BlackHole, Windows'ta "Stereo Mix" /
 * VB-Cable, Linux'ta "Monitor of …". Seçili aygıt WebRTC'nin kayıt aygıtı yapılır ve ses video ile birlikte gönderilir.
 *
 * webrtc-java'nın ses modülü API'sine yansıma (reflection) ile erişilir: bir isim/imza uyuşmazlığı derlemeyi bozmaz,
 * yalnızca ses kapalı kalır ve neden tanılamaya yazılır.
 */
object HostAudio {
    private const val ADM = "dev.onvoid.webrtc.media.audio.AudioDeviceModule"

    @Volatile
    private var module: Any? = null

    fun install() {
        PlatformUi.listAudioInputs = { listInputs() }
    }

    private fun listInputs(): List<String> = runCatching {
        val adm = Class.forName(ADM).getDeclaredConstructor().newInstance()
        try {
            (adm.javaClass.getMethod("getRecordingDevices").invoke(adm) as List<*>).mapNotNull { device ->
                device?.javaClass?.getMethod("getName")?.invoke(device) as? String
            }
        } finally {
            runCatching { adm.javaClass.getMethod("dispose").invoke(adm) }
        }
    }.getOrDefault(emptyList())

    /** Geri döngü aygıtı seçiliyse onu kaydeden ses modülüyle bir fabrika; değilse `null` (varsayılan fabrika kullanılır). */
    fun createFactory(): PeerConnectionFactory? {
        val wanted = AppSettings.hostAudioDevice.value
        if (wanted.isBlank()) return null
        return runCatching {
            val admClass = Class.forName(ADM)
            val adm = admClass.getDeclaredConstructor().newInstance()
            val devices = admClass.getMethod("getRecordingDevices").invoke(adm) as List<*>
            val device = devices.firstOrNull { d -> d?.javaClass?.getMethod("getName")?.invoke(d) == wanted }
                ?: error("Ses aygıtı bulunamadı: $wanted")
            admClass.getMethod("setRecordingDevice", device.javaClass).invoke(adm, device)
            admClass.getMethod("initRecording").invoke(adm)
            admClass.getMethod("startRecording").invoke(adm)
            module = adm
            HardwareVideo.factoryBuilder().setAudioDeviceModule(adm as AudioDeviceModuleBase).build()
        }.onFailure { MediaDiagnostics.report("ses aygıtı kurulamadı: ${it.cause ?: it}") }.getOrNull()
    }

    /** Ses kaynağı hazırsa (aygıt seçili ve fabrika onunla kurulmuş) bağlantıya bir ses parçası ekler. */
    fun addTrack(factory: PeerConnectionFactory, pc: RTCPeerConnection): AutoCloseable? {
        if (module == null || AppSettings.hostAudioDevice.value.isBlank()) return null
        return runCatching {
            val options = dev.onvoid.webrtc.media.audio.AudioOptions()
            // Müzik/film sesi için konuşmaya yönelik işlemeyi kapat (gürültü bastırma müziği bozar).
            for (name in listOf("echoCancellation", "noiseSuppression", "autoGainControl", "highpassFilter")) {
                runCatching { options.javaClass.getField(name).set(options, false) }
            }
            val source = factory.createAudioSource(options)
            val track = factory.createAudioTrack("system-audio", source)
            pc.addTrack(track, listOf("ultimatelink"))
            AutoCloseable { runCatching { track.dispose() } }
        }.onFailure { MediaDiagnostics.report("ses parçası eklenemedi: $it") }.getOrNull()
    }
}

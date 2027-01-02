package org.percin.ultimatelink

import org.percin.ultimatelink.protocol.DevicePlatform

/** Bu cihazın ağda görünecek adı ve platformu. */
data class LocalDeviceDescriptor(val name: String, val platform: DevicePlatform)

expect fun localDeviceDescriptor(): LocalDeviceDescriptor

/** Cihazın bir IPv4 ağ arayüzü: adres + ağ ön eki uzunluğu (ör. 192.168.1.5 / 24). */
data class LocalNetwork(val address: String, val prefixLength: Int)

/** Bu cihazın Wake-on-LAN ile uyandırılabilirlik durumu. [enabled]: `true` açık, `false` kapalı, `null` bilinmiyor. */
data class WakeOnLanStatus(val enabled: Boolean?, val detail: String)

/** Platform kabuğunun (ör. MainActivity) ekrandaki tanılama satırına eklemek istediği ek bilgi. */
object PlatformInfo {
    var details: String = ""
}

/** Platform kabuğunun bağladığı arayüz kancaları. Bağlanmadıysa hiçbir şey yapmaz (masaüstü, iOS). */
object PlatformUi {
    /** Masaüstü: pencere tam ekran mı? Pencere kabuğu (main.kt) bu değeri izler; arayüz düğmesi ve F11 değiştirir. */
    val windowFullscreen = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Masaüstünde `true`: pencere tam ekranı ve gerçek fare düğmeleri desteklenir (izleme ekranında tam ekran düğmesi görünür). */
    var supportsWindowFullscreen: Boolean = false

    /** Masaüstünde `true`: karşıdaki ekranlar ayrı pencerelerde açılabilir ([AppController.screenWindows]). */
    var supportsScreenWindows: Boolean = false

    /** Sistem çubuklarını (durum/gezinme) gizler ya da gösterir. Android'de MainActivity bağlar. */
    var setFullscreen: (Boolean) -> Unit = {}

    /** Bu cihazın uzaktan kontrol edilebilmesi için gereken ayar ekranını açar (Android: Erişilebilirlik). Yoksa `null`. */
    var openControlSettings: (() -> Unit)? = null

    /** Bu cihaz şu an kontrol edilebilir mi (Android: Erişilebilirlik servisi açık mı)? `null`: bilinmiyor / kanca yok. */
    var checkControlReady: (() -> Boolean?)? = null

    /** macOS: Sistem Ayarları > Erişilebilirlik sayfasını açar (fare/klavye enjeksiyonu izni). Yoksa `null`. */
    var openAccessibilitySettings: (() -> Unit)? = null

    /** macOS: Sistem Ayarları > Ekran Kaydı sayfasını açar (ekran paylaşımı izni). Yoksa `null`. */
    var openScreenCaptureSettings: (() -> Unit)? = null

    /** Girdi (fare/klavye) enjeksiyon izni denemesi: `true` var, `false` yok, `null` denenemedi. Yoksa `null`. */
    var checkInputPermission: (() -> Boolean?)? = null

    /** Ekran Kaydı izni durumu: `true` var, `false` yok, `null` bilinmiyor. Yoksa `null`. */
    var checkScreenPermission: (() -> Boolean?)? = null

    /** Sistemin kendi Erişilebilirlik izin penceresini bu uygulama adına gösterir. Yoksa `null`. */
    var requestInputPermission: (() -> Unit)? = null

    /** Sistemin kendi Ekran Kaydı izin penceresini bu uygulama adına gösterir. Yoksa `null`. */
    var requestScreenPermission: (() -> Unit)? = null

    /**
     * Oturum sürerken ağı düşük gecikmeye alır (Android: Wi-Fi güç tasarrufunu kapatan kilit). Wi-Fi güç
     * tasarrufu paketleri toplu teslim edip jitter'ı (düzensiz varış) yükseltir.
     */
    var setLowLatencyNetwork: (Boolean) -> Unit = {}

    /** Oturum sürerken ekranı/sistemi uyanık tutar (Android: ekranı açık tut bayrağı, masaüstü: uyku engeli). */
    var setKeepAwake: (Boolean) -> Unit = {}

    /** Masaüstü: ses giriş aygıtlarının adları (geri döngü aygıtı seçmek için). Desteklemeyen platformda `null`. */
    var listAudioInputs: (() -> List<String>)? = null

    /** Arka planda çalışmayı destekleyen platformda (Android) `true`: Ayarlar'da seçenek gösterilir. */
    var backgroundHostSupported: Boolean = false

    /** Uygulama kapalıyken de bağlantı kabul etmek için ön plan servisini başlatır/durdurur (Android). */
    var setBackgroundHost: (Boolean) -> Unit = {}

    /** Arayüz görünmezken bir bağlantı isteği gelirse kullanıcıya bildirim gösterir (Android). */
    var notifyIncomingRequest: ((String) -> Unit)? = null

    /** Bu cihazın Wake-on-LAN durumunu sorgular (yavaş olabilir: arka planda çağır). Desteklemeyen platformda `null`. */
    var checkWakeOnLan: (() -> WakeOnLanStatus)? = null
}

/**
 * Host'un, bir oturumu kabul etmeden önce eksik işletim sistemi iznini bildirmesi için kancalar
 * (macOS). Bağlanmadıysa izin sorunu yokmuş gibi davranılır.
 */
object HostPermissions {
    /** Girdi enjeksiyonu için eksik izin açıklaması; tamamsa ya da uygulanmazsa `null`. Eksikse sistem izin penceresini de açar. */
    var inputProblem: (() -> String?)? = null

    /** Ekran paylaşımı için eksik izin açıklaması; tamamsa ya da uygulanmazsa `null`. Eksikse sistem izin penceresini de açar. */
    var screenProblem: (() -> String?)? = null
}

/** Bu cihazın LAN'a bağlı ağ kartlarının MAC adresleri (12 onaltılık hane, küçük harf). Alınamayan platformlarda boş. */
expect fun localMacAddresses(): List<String>

/** Aktif, loopback olmayan IPv4 arayüzleri. Alınamazsa boş liste döner. */
expect fun localNetworks(): List<LocalNetwork>

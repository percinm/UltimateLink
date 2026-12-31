package org.percin.ultimatelink

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.percin.ultimatelink.net.ControlConnection
import org.percin.ultimatelink.protocol.DeviceInfo
import org.percin.ultimatelink.protocol.SessionMode

// Oturum ve onay akışının veri sınıfları. AppController'dan ayrıldı.

/** Bu cihazın oturumdaki rolü. HOST: ekranı paylaşan/kontrol edilen. VIEWER: izleyen/kontrol eden. */
enum class SessionRole { HOST, VIEWER }

class ActiveSession(
    val peer: DeviceInfo,
    val mode: SessionMode,
    val role: SessionRole,
    val connection: ControlConnection,
    /** İzleyici: görüntü kalitesi oturum açıkken değiştirilebilir. */
    val liveQuality: Boolean = false,
    /** İzleyici: host tuşu basılı tutabiliyor. */
    val heldKeys: Boolean = false,
    /** İzleyici: host açık YouTube'un arama kutusuna odaklanabiliyor. */
    val search: Boolean = false,
    /** İzleyici: düşük gecikme oturum açıkken değiştirilebilir. */
    val liveLatency: Boolean = false,
)

/** Kabul edilen cihazdan PIN'in yeniden ne zaman isteneceği. */
enum class TrustChoice(val label: String) {
    ASK("Her seferinde"),
    EXPIRES("90 gün sonra"),
    NEVER("Hiçbir zaman"),
}

/** Karşı cihazdan gelen, kullanıcı onayı bekleyen oturum isteği. */
class IncomingRequest(
    val peer: DeviceInfo,
    val mode: SessionMode,
    /** İki ekranda da görünen 6 haneli kod; farklıysa aradaki biri vardır, reddedilmelidir. */
    val verificationCode: String,
    /** Host ekranında gösterilen, istemcinin girmesi gereken 6 haneli PIN. Her yanlış denemede yenilenir. */
    val pin: MutableStateFlow<String>,
    /** İsteğin geldiği ağ adresi: cihaz adı karşı tarafça bildirilir, adres ise bağlantıdan okunur. */
    val address: String,
    val decision: CompletableDeferred<Boolean> = CompletableDeferred(),
) {
    /** Host ekranında seçilen: bu cihazdan kod bir daha ne zaman istenecek. */
    val trust = MutableStateFlow(TrustChoice.ASK)
}

/** Yeniden bağlanma durumu: cihaz adı, kaçıncı deneme, toplam deneme. */
class Reconnecting(val deviceName: String, val attempt: Int, val total: Int)

/** Host'un gösterdiği PIN'in istemcide girilmesini bekleyen istek. [answer]: girilen PIN, vazgeçildiyse `null`. */
class PinPrompt(
    val host: DeviceInfo,
    val mode: SessionMode,
    val attemptsLeft: Int,
    val verificationCode: String,
    internal val answer: CompletableDeferred<String?> = CompletableDeferred(),
)

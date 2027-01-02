package org.percin.ultimatelink.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Protokol sürümü. Uyumsuz sürümler el sıkışmada reddedilir. */
const val PROTOCOL_VERSION = 4

/** Hem UDP keşif hem TCP kontrol kanalı için varsayılan port. */
const val DEFAULT_PORT = 47821

enum class DevicePlatform(val label: String) {
    ANDROID("Android"),
    IOS("iOS"),
    WINDOWS("Windows"),
    MACOS("macOS"),
    LINUX("Linux"),
    QUEST("Meta Quest"),
    UNKNOWN("Bilinmeyen"),
}

enum class SessionMode(val label: String) {
    /** Karşı cihazın ekranını sadece izle. */
    VIEW("İzleme"),

    /** Ekranı izle ve girdi gönder. */
    CONTROL("Kontrol"),

    /**
     * Görüntüsüz mod: ekran akışı yok, yalnızca göreli fare (touchpad), klavye ve medya tuşları.
     * Host ekran yakalamaz (macOS'ta Screen Recording izni gerekmez, CPU boşta kalır).
     */
    INPUT_ONLY("Görüntüsüz"),
    ;

    /**
     * Güven sırası: Kontrol > Görüntüsüz > İzleme. "Hatırla" ile verilen düzey kendisini ve altındaki yöntemleri kapsar
     * (Kontrol hepsini; Görüntüsüz izlemeyi de; İzleme yalnızca izlemeyi).
     */
    val trustRank: Int get() = when (this) {
        VIEW -> 0
        INPUT_ONLY -> 1
        CONTROL -> 2
    }

    /** Bu düzeyde verilmiş güven, [requested] yöntemini de kapsar mı. */
    fun covers(requested: SessionMode): Boolean = trustRank >= requested.trustRank

    /** Bu modda host, izleyiciden gelen girdiyi uygular. */
    val allowsInput: Boolean get() = this != VIEW

    /** Bu modda host ekranı yakalayıp gönderir. */
    val streamsScreen: Boolean get() = this != INPUT_ONLY
}

/**
 * Bir cihazın kimliği. Hem UDP anons paketi hem de Hello mesajı bunu taşır.
 * [id] şimdilik her açılışta rastgele üretilir; Faz 2'de kalıcı kimlik + anahtar çiftine geçilecek.
 */
@Serializable
data class DeviceInfo(
    val id: String,
    val name: String,
    val platform: DevicePlatform = DevicePlatform.UNKNOWN,
    val controlPort: Int = DEFAULT_PORT,
    val protocolVersion: Int = PROTOCOL_VERSION,
    /** Ağ kartı adresleri (12 onaltılık hane, küçük harf). Wake-on-LAN için başkaları cihaz kapalıyken uyandırabilsin diye duyurulur. */
    val macs: List<String> = emptyList(),
)

/**
 * Karşıdan gelen cihaz bilgisini arayüze girmeden önce temizler: kontrol ve biçim karakterleri (yön değiştirme gibi)
 * atılır, ad kısaltılır; kimlik ya da port geçersizse `null` döner (kayıt reddedilir).
 */
fun DeviceInfo.sanitizedOrNull(): DeviceInfo? {
    if (id.isEmpty() || id.length > 64 || controlPort !in 1..65535) return null
    val clean = name
        .filter { !it.isISOControl() && it.category != CharCategory.FORMAT }
        .trim()
        .take(48)
        .ifEmpty { "Bilinmeyen cihaz" }
    val cleanMacs = macs.map { it.lowercase() }.filter { m -> m.length == 12 && m.all { it in '0'..'9' || it in 'a'..'f' } }
        .distinct().take(4)
    return copy(name = clean, macs = cleanMacs)
}

/** TCP kontrol kanalında satır satır (NDJSON) taşınan mesajlar. */
@Serializable
sealed interface Message

/**
 * İzleyicinin host'a uygulatmak istediği girdi. Host bunların hepsini tek kuyruktan ve yetki denetiminden geçirir;
 * yeni bir tür eklenince host tarafındaki `when` onu ele alana kadar derlenmez.
 */
@Serializable
sealed interface RemoteInput : Message

@Serializable
@SerialName("hello")
data class Hello(
    val device: DeviceInfo,
    /** Host'un bu bağlantı için ürettiği rastgele değer; güvenilen istemci bununla HMAC kanıtı üretir. */
    val challenge: String? = null,
    /**
     * Host kontrol edilebilir mi (Android'de Erişilebilirlik servisi açık mı, macOS'ta Erişilebilirlik izni var mı)?
     * `null`: bilinmiyor. İzleyici, PIN sormadan önce izin eksikse kullanıcıyı uyarır.
     */
    val canControl: Boolean? = null,
) : Message

/** Şifreli kanal kurulumu: geçici ECDH P-256 genel anahtarı (RAW, onaltılık). Bundan sonraki her paket AES-GCM ile şifrelenir. */
@Serializable
@SerialName("key_exchange")
data class KeyExchange(val publicKey: String) : Message

/** Host → istemci: host ekranındaki PIN'i gir. Yanlış denemeden sonra yeniden gelir ve host yeni bir PIN gösterir. [attemptsLeft] kalan deneme hakkı. */
@Serializable
@SerialName("pin_required")
data class PinRequired(val attemptsLeft: Int) : Message

/** İki yönlü: PIN'in [round] numaralı rakamı için taahhüt (bkz. `PinExchange`). Rakamı açığa çıkarmaz. */
@Serializable
@SerialName("pin_commit")
data class PinCommit(val round: Int, val commitment: String) : Message

/** İki yönlü: [PinCommit] taahhüdünü açan rastgele değer; karşı taraf bununla rakamın aynı olduğunu doğrular. */
@Serializable
@SerialName("pin_reveal")
data class PinReveal(val round: Int, val nonce: String) : Message

@Serializable
@SerialName("session_request")
data class SessionRequest(
    val mode: SessionMode,
    /** İzleyici WebRTC ile görüntü alabiliyor. */
    val webrtc: Boolean = false,
    /** HMAC-SHA256(belirteç, challenge|istemciId|mod); belirtecin kendisi artık ağa çıkmaz. */
    val trustProof: String? = null,
    /** İzleyicinin istediği görüntü kalitesi profili (`StreamQuality.id`); eski sürümlerde yoktur, host varsayılanı kullanır. */
    val quality: String? = null,
    /** İzleyicinin donanımla çözebildiği video biçimleri; host yayını bunlardan seçer. Eski sürümlerde yoktur (VP8 kalır). */
    val hardwareDecoders: List<String> = emptyList(),
    /** İzleyici düşük gecikme istiyor (bkz. [LowLatencyEvent]). */
    val lowLatency: Boolean = false,
    /** İzleyici [ScreenListEvent] tanıyor; `false` ise (eski sürüm) ekran listesi gönderilmez. */
    val screens: Boolean = false,
) : Message

@Serializable
@SerialName("session_response")
data class SessionResponse(
    val accepted: Boolean,
    val reason: String? = null,
    /** Host görüntüyü WebRTC ile gönderecek (teklif [RtcOffer] ile gelir). Değilse JPEG [Frame]'ler gelir. */
    val webrtc: Boolean = false,
    /** Kullanıcı "bu cihazı hatırla" dediyse host'un istemciye verdiği gizli belirteç; istemci saklar. */
    val trustToken: String? = null,
    /** Host [StreamQualityEvent] tanıyor. Eski sürüm tanımadığı mesajda bağlantıyı kapattığından yalnızca `true` ise gönderilir. */
    val liveQuality: Boolean = false,
    /** Host [RemoteKeyHoldEvent] tanıyor ve tuşu basılı tutabiliyor; `false` ise her basış [RemoteShortcutEvent] olarak gider. */
    val heldKeys: Boolean = false,
    /** Host [RemoteFocusSearchEvent] tanıyor. */
    val search: Boolean = false,
    /** Host [LowLatencyEvent] tanıyor. */
    val liveLatency: Boolean = false,
    /** PIN sorulmadan kabul edildiyse host'un belirteci bildiğinin kanıtı (`TrustStore.hostProof`); izleyici bunsuz oturum açmaz. */
    val hostProof: String? = null,
) : Message

/** İzleyiciden host'a: açık oturumun görüntü kalitesi profilini (`StreamQuality.id`) değiştir. */
@Serializable
@SerialName("stream_quality")
data class StreamQualityEvent(val quality: String) : Message

/** İzleyiciden host'a: açık oturumda düşük gecikmeyi aç ya da kapat (tıklama ve yazı beklemeleri). Yalnızca [SessionResponse.liveLatency] ise. */
@Serializable
@SerialName("low_latency")
data class LowLatencyEvent(val enabled: Boolean) : Message

/** Host'un bir ekranı. [id] yalnızca host için anlamlıdır. */
@Serializable
data class ScreenInfo(val id: String, val width: Int, val height: Int, val primary: Boolean = false) {
    companion object {
        /** Seçimde tek ekran yerine: bütün ekranlar, masaüstündeki dizilişiyle tek görüntüde. */
        const val ALL = "all"
    }
}

/** Host'tan izleyiciye: bağlı ekranlar ve paylaşılanı. Yalnızca [SessionRequest.screens] ise; liste ya da seçim değişince yinelenir. */
@Serializable
@SerialName("screens")
data class ScreenListEvent(
    val screens: List<ScreenInfo>,
    val selected: String,
    /** Host [OpenScreenEvent] tanıyor: ekranlar ayrı pencerelerde açılabilir. */
    val separate: Boolean = false,
) : Message

/** Bu kadar ekrandan fazlası gerçek değildir. */
private const val MAX_SCREENS = 16

/** Host'tan gelen listeyi sınırlar: her ekran bir menü satırı, ayrı pencerelerde de bir pencere ve yayın demektir. */
fun ScreenListEvent.sanitized(): ScreenListEvent =
    copy(screens = screens.filter { it.id.length in 1..256 && it.width in 1..32_768 && it.height in 1..32_768 }.distinctBy { it.id }.take(MAX_SCREENS))

/** İzleyiciden host'a: bu ekranı paylaş ([ScreenInfo.id] ya da [ScreenInfo.ALL]). Yalnızca [ScreenListEvent] gönderen host'a. */
@Serializable
@SerialName("select_screen")
data class SelectScreenEvent(val id: String) : Message

/**
 * İzleyiciden host'a: [screen] ekranını ([ScreenInfo.id]) ana yayına ek, ayrı bir WebRTC yayınıyla gönder. Yalnızca
 * [ScreenListEvent.separate] ise. [stream]: izleyicinin verdiği, oturumda yinelenmeyen numara.
 */
@Serializable
@SerialName("open_screen")
data class OpenScreenEvent(val stream: Int, val screen: String) : Message

/** İki yönlü: ek yayın kapandı (izleyici penceresini kapattı) ya da açılamadı (host). */
@Serializable
@SerialName("close_screen")
data class CloseScreenEvent(val stream: Int) : Message

/** İki yönlü: ek yayının sinyalleşmesi. */
@Serializable
@SerialName("screen_signal")
data class ScreenSignal(val stream: Int, val signal: RtcSignal) : Message

@Serializable
@SerialName("ping")
data class Ping(val ts: Long = 0) : Message

@Serializable
@SerialName("pong")
data class Pong(val ts: Long = 0) : Message

/**
 * Host'tan izleyiciye: oturumu bozmayan ama kullanıcının bilmesi gereken bir durum (ör. macOS izni eksik,
 * girdi uygulanamadı). İzleyici ekranda gösterir.
 */
@Serializable
@SerialName("notice")
data class HostNotice(val text: String) : Message

@Serializable
@SerialName("bye")
data class Bye(val reason: String? = null) : Message

/** WebRTC sinyalleşmesi (kontrol kanalı üzerinden): host teklif verir, izleyici cevaplar. */
@Serializable
sealed interface RtcSignal : Message

@Serializable
@SerialName("rtc_offer")
data class RtcOffer(val sdp: String) : RtcSignal

@Serializable
@SerialName("rtc_answer")
data class RtcAnswer(val sdp: String) : RtcSignal

@Serializable
@SerialName("rtc_ice")
data class RtcIce(val sdpMid: String? = null, val sdpMLineIndex: Int = 0, val candidate: String) : RtcSignal

/** İzleyiciden host'a: WebRTC kurulamadı, JPEG akışına dön. */
@Serializable
@SerialName("rtc_failed")
data class RtcFailed(val reason: String? = null) : Message

/**
 * Ekran karesi: ham JPEG baytları. Bu mesaj JSON'a çevrilmez; `ControlConnection` onu ikili pakette
 * taşır (Base64/JSON şişmesi ve ayrıştırma maliyeti yok). Faz 3'te WebRTC medya kanalına geçilince
 * kalkacak; kontrol kanalı yalnızca sinyalleşme için kullanılacak.
 */
@Serializable
@SerialName("frame")
class Frame(val seq: Long, val width: Int, val height: Int, val jpeg: ByteArray) : Message

/**
 * İzleyiciden host'a: [seq] numaralı kare alındı/çözüldü. Host bununla hem aynı anda uçuşta olan
 * kare sayısını sınırlar hem de gidiş-dönüş süresinden kalite seviyesini ayarlar.
 */
@Serializable
@SerialName("frame_ack")
data class FrameAck(val seq: Long) : Message

enum class PointerAction { MOVE, DOWN, UP, SCROLL }

enum class PointerButton { LEFT, RIGHT, MIDDLE }

/**
 * İzleyiciden host'a fare olayı. Koordinatlar karenin kendisine göre 0..1 normalize edilir
 * (host kendi çözünürlüğüne çevirir; gönderilen karenin küçültülmüş olması fark etmez).
 * [scrollY] pozitifse aşağı kaydır. Host yalnızca KONTROL modundaki oturumlarda uygular.
 */
@Serializable
@SerialName("pointer")
data class RemotePointerEvent(
    val action: PointerAction,
    val x: Float,
    val y: Float,
    val button: PointerButton = PointerButton.LEFT,
    val scrollY: Float = 0f,
    /** Ayrı penceredeki ekran ([ScreenInfo.id]); `null`: ana yayında görünen. */
    val screen: String? = null,
) : RemoteInput

enum class SpecialKey {
    ENTER, BACKSPACE, DELETE, TAB, ESCAPE,
    UP, DOWN, LEFT, RIGHT,
    HOME, END, PAGE_UP, PAGE_DOWN,
    SPACE,
}

/**
 * İzleyiciden host'a yazılan metin. Tuş eşlemesi klavye düzenine bağlı olduğundan host metni
 * panoya koyup yapıştırır (Unicode/Türkçe karakterler sorunsuz gider). Yalnızca KONTROL oturumunda uygulanır.
 */
@Serializable
@SerialName("text")
data class RemoteTextEvent(val text: String) : RemoteInput

/** İzleyiciden host'a tek bir özel tuş basışı (bas + bırak). Yalnızca KONTROL oturumunda uygulanır. */
@Serializable
@SerialName("key")
data class RemoteKeyEvent(val key: SpecialKey) : RemoteInput

/** İki yönlü otomatik pano eşitleme (yalnızca metin, yalnızca girdiye izinli oturumlarda). */
@Serializable
@SerialName("clipboard")
data class ClipboardEvent(val text: String) : RemoteInput

/** Kısayollarda kullanılabilen tuşlar. Harfler/rakamlar fiziksel tuşu anlatır (host'un klavye düzenine göre yazar). */
enum class ShortcutKey {
    A, B, C, D, E, F, G, H, I, J, K, L, M, N, O, P, Q, R, S, T, U, V, W, X, Y, Z,
    D0, D1, D2, D3, D4, D5, D6, D7, D8, D9,
    F1, F2, F3, F4, F5, F6, F7, F8, F9, F10, F11, F12,
    ENTER, BACKSPACE, DELETE, TAB, ESCAPE,
    UP, DOWN, LEFT, RIGHT,
    HOME, END, PAGE_UP, PAGE_DOWN,
    SPACE,

    /** Yalnızca Win (Windows/Linux) ya da Cmd (macOS) tuşuna tek başına basmak için. */
    META,
}

/**
 * Düzenleyici tuşlarla birlikte tuş basışı (Ctrl+C, Alt+Tab, Win+D ...). [meta] host'ta Windows tuşudur
 * (macOS host'ta Cmd). Yalnızca KONTROL oturumunda uygulanır; desteklemeyen host bunu izleyiciye bildirir.
 */
@Serializable
@SerialName("shortcut")
data class RemoteShortcutEvent(
    val key: ShortcutKey,
    val ctrl: Boolean = false,
    val alt: Boolean = false,
    val shift: Boolean = false,
    val meta: Boolean = false,
) : RemoteInput

/**
 * Fiziksel klavyede bir tuşun basılması ([down]) ya da bırakılması. Basılı tutulurken izleyicinin klavyesi basışı yineler;
 * her yineleme yeniden [down] olarak gelir. [shift]: Shift de basılı. Yalnızca KONTROL oturumunda uygulanır.
 */
@Serializable
@SerialName("key_hold")
data class RemoteKeyHoldEvent(val key: ShortcutKey, val down: Boolean, val shift: Boolean = false) : RemoteInput

/**
 * Görüntüsüz mod (touchpad): göreli fare hareketi, [dx]/[dy] host ekran pikseli cinsindendir
 * (hızlanma izleyicide uygulanır). Yalnızca [SessionMode.allowsInput] oturumlarında uygulanır.
 */
@Serializable
@SerialName("move")
data class RemoteMoveEvent(val dx: Float, val dy: Float) : RemoteInput

/** Görüntüsüz mod: imlecin bulunduğu yerde fare düğmesi bas/bırak ([PointerAction.DOWN] / [PointerAction.UP]). */
@Serializable
@SerialName("button")
data class RemoteButtonEvent(val action: PointerAction, val button: PointerButton = PointerButton.LEFT) : RemoteInput

/** Görüntüsüz mod: tekerlek. [amount] fare tekerleği çentiği cinsinden; pozitif = aşağı. Kesirli olabilir. */
@Serializable
@SerialName("scroll")
data class RemoteScrollEvent(val amount: Float) : RemoteInput

enum class MediaKey { PLAY_PAUSE, NEXT, PREVIOUS, STOP, VOLUME_UP, VOLUME_DOWN, MUTE }

/** Medya/ses tuşu (bas + bırak). Yalnızca [SessionMode.allowsInput] oturumlarında uygulanır. */
@Serializable
@SerialName("media")
data class RemoteMediaEvent(val key: MediaKey) : RemoteInput

/**
 * Host'ta açılabilen hazır hizmetler. İstemci yalnızca bu kimliği gönderir; hangi uygulamanın ya da adresin
 * açılacağını host bilir (rastgele adres/komut gönderilemez). Uygulama yoksa host sitesini tarayıcıda açar.
 */
enum class RemoteService(val label: String) {
    NETFLIX("Netflix"),
    YOUTUBE("YouTube"),
    DISNEY_PLUS("Disney+"),
    PRIME_VIDEO("Prime Video"),
    APPLE_TV("Apple TV"),
    EXXEN("Exxen"),
    TWITCH("Twitch"),
    SPOTIFY("Spotify"),
}

/** Hizmeti aç. Yalnızca [SessionMode.allowsInput] oturumlarında uygulanır. */
@Serializable
@SerialName("open-service")
data class RemoteOpenServiceEvent(val service: RemoteService) : RemoteInput

/**
 * Host'ta açık olan YouTube'un arama kutusuna odaklan; metin ardından [RemoteTextEvent] ile gelir. Yalnızca host
 * [SessionResponse.search] bildirdiyse gönderilir.
 */
@Serializable
@SerialName("focus-search")
data object RemoteFocusSearchEvent : RemoteInput

/** [VIDEO]: oynatıcının tam ekranı (F tuşu: Netflix, YouTube vb.). [WINDOW]: pencerenin tam ekranı (macOS Ctrl+Cmd+F, diğerleri F11). */
enum class FullscreenKind { VIDEO, WINDOW }

@Serializable
@SerialName("fullscreen")
data class RemoteFullscreenEvent(val kind: FullscreenKind) : RemoteInput

val ProtocolJson: Json = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    encodeDefaults = true
}

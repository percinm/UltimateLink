# UltimateLink — mimari ve yol haritası

Her cihaz hem **host** (ekranı paylaşan / kontrol edilen) hem **viewer** (izleyen / kontrol eden) olabilir.
Roller oturum bazında belirlenir.

## Mevcut durum (Faz 0–1 tabanı)

| Katman | Paket | Durum |
|---|---|---|
| Protokol | `protocol/` | `DeviceInfo`, `Hello`, `SessionRequest/Response`, `Ping/Pong`, `Bye`, `Frame`, `RemotePointerEvent`, `RemoteTextEvent`, `RemoteKeyEvent`, `FrameAck`; uzunluk önekli paketler (JSON mesajlar + ikili `Frame`) |
| Keşif | `net/Discovery.kt` | İsteğe bağlı keşif: açılışta ve yenile düğmesine basınca tek tur (3 UDP anonsu + TCP alt ağ taraması + 4 sn dinleme), tur sonunda görülmeyen cihazlar düşer; sürekli yayın yok; kendini süzme, adres normalizasyonu, ekranda tanılama satırı |
| Taşıma | `net/Control.kt` | TCP kontrol kanalı: sunucu + istemci, `[uzunluk][tür][gövde]` paketleri (tür 0 JSON, tür 1 ham JPEG kare) |
| Uygulama | `AppController.kt` | Keşif + sunucu yaşam döngüsü, oturum isteği/onayı |
| UI | `ui/MainScreen.kt` | Cihaz listesi, elle IP, host onay penceresi, oturum durumu |
| Ekran akışı | `ScreenCapture*.kt`, `AppController.streamScreen` | Masaüstü host (java.awt.Robot) → JPEG/Base64 `Frame` → izleyici. Ham JPEG ikili pakette (Base64/JSON yok), ~30 kare/sn hedefi, yakalama/gönderim/ack boru hattı. Uyarlanabilir: ack penceresi (2 kare), RTT'ye göre 5 kalite seviyesi (640–1920px), değişmeyen ekran gönderilmez, durağan ekranda yüksek kaliteli kare, izleyicide yalnızca son kare çözülür |
| Fare girdisi | `InputInjection*.kt`, `RemotePointerEvent`, `ui/MainScreen.kt` | Kontrol modunda dokunma/fare → normalize koordinat → masaüstü host'ta `Robot`; yetki kontrolü host'ta (yalnızca onaylı KONTROL oturumu) |
| Klavye girdisi | `RemoteTextEvent`, `RemoteKeyEvent`, `InputInjection.jvm.kt` | Metin host'ta panoya konup Ctrl/Cmd+V ile yapıştırılır (Unicode/Türkçe sorunsuz); Enter, Backspace, Tab, Esc, oklar, Home/End, PgUp/PgDn düğmeleri `Robot` ile |
| Android izleyici arayüzü | `ui/MainScreen.kt`, `MainActivity.kt`, manifest | Tam ekran (sistem çubukları gizli), yüzen kontrol çubuğu, açılır klavye paneli; ekran döndürmede Activity yeniden oluşmaz (`configChanges`) → bağlantı kopmaz |
| WebRTC (aşama 1a/1b) | `MediaEngine*.kt`, `Protocol.kt` (`Rtc*`), `AppController` | Masaüstü host → masaüstü izleyici: webrtc-java 1.0.2, host video parçası gönderir, izleyici I420→bitmap çevirir; SDP/ICE kontrol kanalından; 10 sn içinde bağlanmazsa ya da hata olursa otomatik JPEG akışına dönüş. Android izleyici (aşama 1b): Google org.webrtc (stream-webrtc-android 1.3.10), `SurfaceViewRenderer` ile yerel çizim (`RemoteVideoSurface`), dokunma katmanı üstte; iOS şimdilik JPEG |
| Android host (ekran paylaşımı) | `MediaEngine.android.kt`, `ScreenShareService.kt`, `MainActivity.kt` | MediaProjection izni → `mediaProjection` türünde ön plan servisi → `ScreenCapturerAndroid` → WebRTC (≤1920px, 30 kare/sn). SDP'ye başlangıç/alt/üst bit hızı ipuçları (`SdpTuning`) eklenir: WebRTC "yavaş başlayıp hızlanma" olmaz. Yalnızca izleme; kontrol (erişilebilirlik servisi) sonraki adım. JPEG yedeği yok: WebRTC kurulamazsa oturum kapanır |
| Android host kontrolü | `ControlAccessibilityService.kt`, `InputInjection.android.kt`, `AndroidInput.kt` | Erişilebilirlik Servisi (elle açılır): dokunma, uzun basma, kaydırma (parmak yolu bırakınca tek hareket olarak oynatılır), metin (imlece ekler), Backspace/Enter; Esc=Geri, Home=Ana ekran, End=Son uygulamalar, PgUp/PgDn=kaydır. Servis kapalıyken KONTROL isteği reddedilir |
| Görüntüsüz mod (touchpad) | `SessionMode.INPUT_ONLY`, `TouchpadScreen.kt`, `MediaKeys.jvm.kt`, `InputInjection*.kt`, `AppController.kt` | Ekran yakalama/WebRTC hiç başlamaz. Göreli fare (hızlanma izleyicide), tık/çift tık/sürükle-bırak/sağ tık/tekerlek, yazı ve yön tuşları, medya ve ses tuşları (macOS: osascript, Windows: PowerShell SendKeys, Linux: xdotool/playerctl/pactl). Host yalnızca masaüstü (JVM); Android host reddeder. Protokol sürümü 2 |

**Henüz yok:** fiziksel klavye kısayolları (Ctrl+C gibi tuş kombinasyonları), Android host (MediaProjection + AccessibilityService), iOS host, WebRTC iOS (Amper+CocoaPods engeli), kalıcı kimlik, eşleşme/şifreleme.

## Kararlar

- **Gömülü sunucu:** Ktor Server modülü yok. Her cihaz kendi içinde TCP dinler (`ktor-network`).
- **Kontrol kanalı:** uzunluk önekli paketler; mesajlar JSON, ekran karesi ikili. Çerçeveleme `ControlConnection` içinde.
- **Keşif:** v1'de UDP broadcast (tüm platformlarda aynı ortak kod). mDNS ve alt ağ taraması yedek olarak Faz 1.5'te.
- **Medya:** WebRTC (`webrtc-kmp`: Android/iOS, masaüstü JVM için `webrtc-java`). Kontrol kanalı sinyalleşme için kullanılır.
- **Masaüstü:** Compose Desktop (JVM). **Quest:** Android'in `quest` flavor'ı; spatial VR arayüzü v2.

## Faz planı

0. İskelet + üç spike: (a) masaüstü yakalama + Compose'a çizme, (b) iOS Local Network izni, (c) Android AccessibilityService girdi.
1. Keşif ← *burada*
2. Eşleşme: PIN/QR, kalıcı kimlik, public key pinning, "güvenilen cihaz" listesi, oturum onayı.
3. Ekran akışı: önce masaüstü↔masaüstü, sonra Android host, iOS viewer.
4. Girdi: masaüstü host (SendInput/CGEvent/uinput), Android host (AccessibilityService).
5. Zor hedefler: iOS ReplayKit broadcast host, Quest flavor, Linux Wayland (portal + PipeWire).
6. Cilalama: yeniden bağlanma, adaptif bitrate, pano, ses, dosya aktarımı, CI paketleme matrisi.

## Platform notları

- **Android:** MediaProjection + foreground service (Android 14+ `mediaProjection` türü). Keşif için
  `CHANGE_WIFI_MULTICAST_STATE` izni manifestte hazır; gerekirse `MulticastLock` eklenecek.
- **iOS:** Local Network izni (`NSLocalNetworkUsageDescription`) eklendi. İlk yerel trafikte sistem sorar.
  Dışarıdan girdi enjeksiyonu iOS'ta mümkün değil → iOS yalnızca viewer / sınırlı host.
- **Windows:** UAC ve kilit ekranı kontrol edilemez; ilk çalıştırmada güvenlik duvarı izni gerekir.
- **Yeni arayüz (frontend-design):** `Theme.kt` (sis grisi/lacivert/petrol, mercan yalnızca bağlantıyı kes ve hata, açık+koyu), ana ekranda tek liste, cihaz satırında güven sırasıyla İzle/Görüntüsüz/Kontrol, PIN rakam hücreleri, izinler ve tanılama daralan bölümlerde. Touchpad ekranı: tam alan yüzey, yönerge ilk dokunuşta kaybolur, imleç hızı altta, medya düğmeleri büyük (oynat/duraklat tek dolu), tek kırmızı Kes düğmesi.
- **PIN ile eşleşme ve kademeli güven:** istemci istek atınca host ekranında 6 haneli PIN çıkar, istemci girince bağlanır (PIN ağa çıkmaz; rakam rakam karşılıklı taahhütle doğrulanır, bkz. "Güvenlik ve performans turu"; 3 deneme, her yanlışta yeni PIN, 90 sn). Host "hatırla" derse yalnızca istenen yöntem ve altı için PIN'siz/izinsiz bağlanılır: Kontrol hepsini, Görüntüsüz izlemeyi de, İzleme yalnızca izlemeyi kapsar. Steam Link gibi: host PIN'i gösterir, istemci girer; güvenlik kodu yalnızca bilgi amaçlı küçük satırdır (zorunlu karşılaştırma yok). Üst yönteme ilk istek yine PIN ister, hatırlanırsa düzey yükselir. Belirteç şifreli kanalda verilir, her bağlantıda challenge + kanal bağlama değeriyle HMAC kanıtı sunulur. Cihaz kimliği kalıcı (`TrustStore`, `PlatformStorage`). Ana ekrandaki "Güvenilen cihazlar" kartından kaldırılır.
- **Güvenlik sertleştirmesi (inceleme sonrası):** Android yedeği kapalı; host'a gelen paket üst sınırı 256 KB, eşzamanlı bağlantı sınırı (toplam 32, adres başına 6), oturumsuz bağlantıda 60 sn boşta zaman aşımı; onay penceresi kaynak IP'yi gösterir, tek bekleyen istek (yenisi meşgul diye reddedilir), adres başına 3 başarısız PIN sonrası 5 dk kilit; cihaz adları temizlenir (kontrol/yön karakterleri atılır, 48 karakter), keşif listesi 256 ile sınırlı; hatırlanan cihaz 90 gün kullanılmazsa düşer (süre cihaz başına kapatılabilir: `TrustedClient.neverExpires`; eski genel ayar ilk okumada kayıtlara aktarılır); JVM ayar dosyası baştan 0600 ve atomik yazılır; iOS'ta belirteçler Keychain'de (bu cihaza özel). Bilerek bırakılan: yazılan metnin pano üzerinden gitmesi. (İlk eşleşmede araya girme, protokol 4 ile kapatıldı.)
- **Şifreli kanal (Faz 2):** her bağlantıda geçici ECDH P-256 anlaşması, HKDF-SHA256 ile yön başına AES-256-GCM anahtarı; tüm paketler (JSON, JPEG kareleri, WebRTC sinyali, girdi) şifreli, sayaçlı ilişkili veriyle tekrar oynatmaya karşı korunur (`SecureChannel.kt`, `Control.kt`). Aradaki adamı yakalamak için iki ekranda 6 haneli güvenlik kodu gösterilir; host onay penceresinde karşılaştırılır. Protokol sürümü 3. Kütüphane: cryptography-kotlin 0.6.0. WebRTC medyası zaten DTLS-SRTP. Eksik: UDP keşif paketleri açık (yalnızca cihaz adı/id), cihazlar arası kalıcı kimlik anahtarı (TOFU) yok.
- **Medya tuşları:** macOS'ta ses/sessiz AppleScript ses ayarıyla (HDMI/ekran çıkışında yazılımla ayarlanamaz, host bunu izleyiciye bildirir), oynat/duraklat/sonraki/önceki NSSystemDefined olayıyla (olay doğrudan uygulama sürecinden JNA ile gönderilir, izin yoksa izleyiciye bildirilir; JNA yoksa osascript); sistem aracı hata verirse host `HostNotice` ile bildirir. Yazı alanında görünmez karakter sayesinde telefon klavyesinin silme tuşu Backspace olarak gider (`RemoteTextInput.kt`).
- **Girdi tanılaması:** host artık girdi hatasını yutmaz (host durum satırı + izleyiciye `HostNotice`); macOS'ta Erişilebilirlik/Ekran Kaydı izni JNA ile sistemden okunur (`MacPermissions.jvm.kt`), izin yoksa oturum nedenini söyleyerek reddedilir ve sistem izin penceresi açılır.
- **macOS izin kartı:** ana ekranda "Erişilebilirlik ayarı" / "Ekran Kaydı ayarı" düğmeleri Sistem Ayarları'nı açar, "Erişilebilirliği kontrol et" imleci 1 piksel oynatıp izni dener (`MacPermissions.jvm.kt`, `PermissionsCard.kt`).
- **macOS geliştirme döngüsü:** `bash tools/mac-run.sh` (IDE'de `.run/UltimateLink (Mac .app)`): jar'ı derler, `~/Applications/UltimateLink.app` içine koyar, sabit sertifikayla (`UltimateLink Dev`) imzalar, `open` ile başlatır. İzinler derlemeler arasında kalır. Zip'ten sonra `bash tools/fix-perms.sh`.
- **macOS paketleme:** `bash tools/make-mac-app.sh` → `build/mac-app/UltimateLink.app` (jpackage; izinler paket kimliğiyle verilir, IDE/`java` sürecine güvenme).
- **macOS:** Ekran izleme/kontrol için Screen Recording + Accessibility; görüntüsüz modda yalnızca Accessibility (fare, klavye ve medya tuşları için).
- **Quest:** MediaProjection yalnızca yayın/cast/ekran paylaşımı amacıyla kullanılabilir (Meta politikası).

## Bilinen tuzaklar (kodda karşılığı var)

- Kendi cihazını keşfetme → `id` ile süzülür.
- IPv6'ya eşlenmiş IPv4 (`::ffff:a.b.c.d`) ve scope id → `normalizeHost`.
- Dinleyiciyi önce bind et, sonra duyur → `UdpDiscovery.run`.
- Ağ I/O'su `Dispatchers.IO` üzerinde → `SelectorManager(Dispatchers.IO)`.
- **Masaüstü sistem tepsisi:** pencere kapanınca uygulama tepsiye iner (keşif ve sunucu çalışır, cihaz uzaktan kontrol edilebilir kalır); tepsi menüsünden göster/çık. Pencere gizliyken gelen bağlantı isteğinde pencere öne gelir ve bildirim gösterilir. Tepsi desteklenmiyorsa pencere kapanınca çıkılır.
- **Ayarlar ekranı (sağ üst çark):** tema (sistem/açık/koyu), cihaz adı (yeniden başlatınca geçerli), oturum sürerken ekranı/sistemi uyanık tut (Android: ekranı açık tut bayrağı; macOS `caffeinate`, Windows `SetThreadExecutionState`, Linux `systemd-inhibit`), cihaz izinleri, güvenilen cihazlar, tanılama. Ayarlar `AppSettings` ile kalıcı. İmleç hızı touchpad ekranında kaldı.
- **Kaydırma çubuğu:** masaüstünde Ana ekran ve Ayarlar'ın sağ kenarında, sürüklenebilir; içerik sığıyorsa gizlenir (`PageScrollbar.kt`). Android ve iOS'ta boştur.
- **İstek penceresi (masaüstü):** ana pencere odakta değilken gelen istek sağ altta, üstte duran ve odak almayan küçük pencerede çıkar (`RequestWindow`, `ui/IncomingRequest.kt`); odaktaysa ana pencerenin içinde. Kodun yeniden ne zaman isteneceği `TrustChoice` ile istek anında seçilir.
- **Görüntüsüz: hizmetler ve tam ekran:** touchpad ekranında Netflix, YouTube, Disney+, Prime Video, Apple TV, Exxen, Twitch, Spotify düğmeleri; host uygulama yüklüyse onu (macOS `open -a`, Windows URI şeması), yoksa sitesini varsayılan tarayıcıda açar. İstemci yalnızca hizmet kimliği gönderir (adres/komut gönderilemez). "Tam ekran" = F tuşu (oynatıcı), "Pencere tam ekran" = macOS Ctrl+Cmd+F / diğerleri F11.
- **Wake-on-LAN:** masaüstü cihazlar MAC adreslerini duyurur (`DeviceInfo.macs`); görülen cihazlar `KnownDevices` ile saklanır, kapalıyken listede "Çevrimdışı" + "Uyandır" (UDP 9/7; son bilinen adrese doğrudan ve yayınla, 3 saniyede 6 kez, ardından 3 yeniden tarama). Android/iOS MAC'i uygulamalara vermediği için uyandırılamaz, ama başkalarını uyandırabilir. Cihazda BIOS/OS'ta WoL açık olmalı (çoğunlukla yalnızca kablolu).
- **Ayarlar > Uzaktan uyandırma:** masaüstünde Wake-on-LAN durumu işletim sisteminden okunup gösterilir (macOS `pmset` womp, Windows `Get-NetAdapterPowerManagement`, hata verirse `powercfg` + sürücü ayarı, Linux `ethtool`); Windows'ta Wi-Fi sınırı ve kablolu kartta Hızlı Başlangıç durumu da yazılır, BIOS okunmaz (her markada çalışan yol yok); okunamazsa "bilinmiyor" ve nasıl açılacağı yazılır.


## İyileştirme turu (auto-reconnect, arka plan, ses, bölme)
- Otomatik yeniden bağlanma: istemci beklenmedik kopmada (Bye yok, kullanıcı "Kes" demedi, kayıtlı güven belirteci var) 1-2-3-5-8-10-15 sn aralıklarla dener; Ayarlar'dan kapatılabilir; ana ekranda "Vazgeç" bandı.
- Android "Arka planda hazır bekle": `HostService` (connectedDevice ön plan servisi + multicast/wifi kilidi), `AppRuntime` denetleyiciyi arayüzden bağımsız yaşatır; arayüz yokken gelen istek bildirimle duyurulur.
- Ses: izleyici (masaüstü/Android) WebRTC ses parçasını çalar, sağ üstteki hoparlör simgesi ile açılıp kapanır. Masaüstü host sesi, Ayarlar'da seçilen geri döngü aygıtından (BlackHole/Stereo Mix/Monitor) gönderir. Android host ses göndermez (MediaProjection playback capture + özel ses modülü gerekir). Görüntüsüz (INPUT_ONLY) modda ses yok.
- AppController: StreamTuning, SessionModels, PinLockout ayrı dosyalara alındı. `-Xexpect-actual-classes`, deprecated simge yükleme ve Integer uyarıları temizlendi.
- Masaüstü izleme: pencere tam ekranı (düğme + F11, Esc ile çıkış); gerçek fare düğmeleri (sol/sağ/orta, sürükleme) olduğu gibi iletilir; host tarafında tıklama öncesi/sonrası kısa bekleme (macOS çift tık).
- Geniş pencerede düğme ve kartlar en çok 640 dp olur ve ortalanır (`CONTENT_MAX_WIDTH`); touchpad yüzeyi pencereyi doldurur. Uzak ekran kapanınca pencere tam ekrandan çıkar.
- **Basılı tutulan tuşlar:** masaüstü host'a fiziksel klavyeden harf, rakam, boşluk, ok, silme vb. basış ve bırakış ayrı gider (`RemoteKeyHoldEvent`, `HeldKeys`, host'ta `KeyHolder`). Basılı tutma yinelemesini izleyicinin klavyesi üretir. Ctrl/Alt/Cmd kısayolları ve düzene bağlı karakterler (Türkçe harfler, noktalama) eskisi gibi tek basıştır. Odak ya da bağlantı gidince basılı tuşlar bırakılır.
- **Oturum içi özellik bildirimi:** eski sürüm tanımadığı mesajda bağlantıyı kapattığından yeni mesajlar yalnızca host `SessionResponse` içinde desteklediğini bildirirse gönderilir (`liveQuality`, `heldKeys`); protokol sürümü 4 kalır.
- Görüntü kalitesi profilleri (Akıcı 5 / Dengeli 12 / Yüksek kalite 40 Mbps): izleyici Ayarlar'dan ya da bağlıyken araç çubuğundan seçer (`StreamQualityEvent`), `SessionRequest.quality` ile host'a gider (eski sürümde alan yok → Dengeli). Host göndericinin kodlama üst sınırını (`maxBitrate`) ve gerekirse bozulma önceliğini (kare hızı / çözünürlük) yazar; `PeerConnection.setBitrate` tek başına akışın kendi ~2,5 Mbps varsayılan sınırını açmıyordu. Masaüstü host'ta webrtc-java alanları yansımayla ayarlanır (`SenderTuning.jvm.kt`, sonuç Tanılama > Bağlantı olayları'nda "yayın profili …" satırı), Android host'ta `RtpParameters.Encoding.maxBitrateBps`. Masaüstü izleyicide görüntü küçültülürken mipmap'li süzme.
- **Donanımla kodlama (`VideoCodecs.kt`, `HardwareVideo.jvm.kt`):** masaüstü host yayını AV1 → H.264 → kütüphanenin sırası (VP8, işlemci) önceliğiyle seçer; öne alınan biçimi host donanımla kodlayabilmeli, izleyici donanımla çözebilmeli (`SessionRequest.hardwareDecoders`; eski izleyicide boş → VP8). H.265 patent lisansı nedeniyle kullanılmaz. RTX 5060 ile 1080p60 ölçümü: AV1 ~4,6 ms, VP8 (yazılım, 720p'ye düşerek) ~8–13 ms ve 2–4 kat işlemci. Kullanılan kodlayıcı Tanılama satırında yazar. Android host kütüphanenin sırasını kullanır.
- **Mac host'ta H.264 seviyesi:** WebRTC 3.1 (720p) bildirir; VideoToolbox 1080p'yi bu seviyede reddeder ve kütüphane sessizce yazılım VP8'e döner. Bu yüzden Mac host, izleyicinin yanıtındaki seviyeyi 5.2'ye çıkarır (`VideoCodecs.raiseH264Level`). Mac AV1'i donanımla kodlamaz.
- **Masaüstü izleyicide bellek:** webrtc-java'nın `VideoTrackSink`'e verdiği kare `release()` edilmezse bellekte kalır (1080p60'ta saniyede ~170 MB, dakikada ~10 GB); Skia bit eşlemleri de çöp toplayıcıya bırakılırsa birikir. İkisi de `ViewerPeer` içinde hemen bırakılır; bu yüzden kare yalnızca `videoFrameLock` içinde ve son kare olarak çizilir (`ScreenFrame.kt`).

## Güvenlik ve performans turu (protokol 4)
- **PIN doğrulama (`PinExchange.kt`):** eski `HMAC(PIN, kanal)` kanıtını alan aradaki kişi 1 milyon PIN'i çevrimdışı deneyebiliyordu. Artık 6 turda, tur başına bir rakam, iki tarafın karşılıklı taahhüdüyle doğrulanır; yanlış rakamda akış durur. Aradaki kişinin şansı deneme başına yaklaşık 1/100.000'dir. Her PIN tek denemeliktir: host her yanlışta yenisini üretir, istemci aynı PIN'i ikinci kez kullanmaz. Protokol 3 cihazlar bağlanamaz.
- **Kilit:** bozuk paketle ya da koparak biten istek de başarısız sayılır; adres başına 3'e ek olarak toplam 10 başarısız istekte 5 dk kilit. Güvenilen cihazlar etkilenmez.
- **Tek oturum:** oturum yeri atomik alınır (PIN beklenirken açılan başka oturumun üstüne yazılmaz); "meşgul" yanıtı bağlı cihazın adını vermez.
- **Host kanıtı (`SessionResponse.hostProof`):** PIN sormadan kabul eden host, belirteci bildiğini kanala bağlı bir HMAC ile kanıtlar; izleyici PIN doğrulanmadıysa bunsuz oturum açmaz ve belirteç kaydetmez. Öncesinde kimliği kopyalayan sahte bir host yazılanları ve panoyu alabiliyordu. Bu kanıtı göndermeyen eski host'a güvenle bağlanılamaz: önce o güncellenmeli.
- **Oturumsuz bağlantı:** 60 sn'lik bekleme süresi toplamdır (Ping yenilemez); kare onayı yalnızca JPEG akışında ve sınırlı kuyrukta tutulur. PIN ekranını sonuçsuz istekle tutan adresin yerini sorunsuz bir adres alabilir (`PinLockout.mayReplace`).
- **Host girdi kuyruğu (`InputQueue.kt`):** girdi okuma döngüsünden ayrı, tek tüketicide uygulanır; bitişik hareket ve metinler birleşir. Oturum bitince basılı fare düğmeleri bırakılır.
- **Performans:** masaüstü izleyicide kare başına daha az kopya ve yeniden oluşturma, fare hareketi ~125 Hz, JPEG yolunda kopyasız karşılaştırma ve bellek akışı, Windows medya tuşları JNA ile.
- **Bilinen sınırlar:** belirteçler Windows/Android'de kullanıcıya özel ama şifresiz dosyada; UDP keşfi imzasız (sahte ad/kimlik duyurulabilir); pano eşitleme varsayılan açık.

## Sadeleştirme turu
- **Oturum kodu bölündü:** `AppController` yalnızca giriş noktasıdır; izleyici `ViewerSession.kt`, host `HostSession.kt`, izin kararı `HostApproval.kt`, ortak durum `SessionContext.kt`. Girdi mesajları `RemoteInput` arayüzünü uygular; host'ta ele alınmayan yeni tür derlenmez.
- **Dokunma kodu ekrandan ayrıldı:** `RemotePointer.kt` (Kontrol modu), `TouchpadGestures.kt` (Görüntüsüz mod); ikisinin de testi var. `ViewerScreen.kt` ana ekrandan ayrıldı.
- **Düzeltilen kopma hatası:** ktor, yerelden kapatılan soketi `CancellationException` ile bildirir. Bu iptal sanıldığından canlılık denetiminin kapattığı bağlantıda otomatik yeniden bağlanma sessizce duruyordu.
- **Düzeltilen sürükleme hatası:** Compose'ta tüketilmiş değişimde `changedToUp()` hep `false` döner; dokunmatik izleyicide sürükleme bitince UP gitmiyor, sonraki dokunuş da kayboluyordu.
- **macOS'ta fare (`MacMouse.jvm.kt`):** `Robot`'un sürükleme olaylarında tıklama sayısı 0, olay numarası basıştan farklı ve hareket miktarı boştur. Bu yüzden olaylar JNA ile CoreGraphics'ten gönderilir; JNA yoksa `Robot`'a dönülür.
- **Görüntüsüz modda gerçek fare (`TouchpadMouse.kt`):** masaüstünde hareket imleci oynatır, düğmeler olduğu gibi gider. Parmak hareketleri değişmedi.
- **Görüntüsüz modda "YouTube'da ara" (`SlashKey.jvm.kt`):** YouTube aramaya karakterle değil tuş koduyla (191) odaklanır; Türkçe düzende "/" yazmak yetmez. Netflix'te böyle bir tuş yoktur. Host `SessionResponse.search` bildirmediyse düğme görünmez.
- **Görüntüsüz modda büyük işaretçi (`HostPointer.jvm.kt`):** işaretçi oturum boyunca 3 kat olur; oturum sonunda, çıkışta ya da çökmeden sonraki açılışta geri alınır. Mac: `CGSSetCursorScale` belgelenmemiştir ve değer uygulama kapanınca da kalır, bu yüzden eski boyut önce diske yazılır. Windows: `SetSystemCursor` ile büyük kopyalar konur, `SPI_SETCURSORS` kullanıcının ayarını yeniden yükler (belgelenmemiş `0x2029` boyutu değiştirmedi). Linux'ta etkisizdir.
- **Düşük gecikme (`AppSettings.lowLatency`, varsayılan kapalı):** izleyicinin anahtarı; `SessionRequest.lowLatency` ve açık oturumda `LowLatencyEvent` ile host'a gider. Host: Mac'te düğme öncesi bekleme 50 ms yerine 12 ms, kısa metin pano yerine doğrudan karakter olayı (`DirectText.jvm.kt`). İzleyici: `WebRTC-ForcePlayoutDelay` 0/0; sonraki bağlantıda geçerli. Ölçüm (tek Windows bilgisayarda iki uç, 720p60): gönderimden gösterime ortanca 15,6 ms → 4,3 ms. `setJitterBufferTarget(0)` fark yaratmadı.
- **Klavye, Mac host:** Mac olmayan izleyicide Ctrl+harf/rakam, Cmd olarak gider (gerçek Ctrl ekrandaki Ctrl düğmesiyle). `Robot` Mac'te tuşları Amerikan klavyesindeki yerlerine çevirdiğinden, Türkçe Q'da `i ı ş ğ ü ö ç` kendi tuşlarıyla yazılır (`TurkishKeys.jvm.kt`); diğer düzenlerde metin yolu kullanılır.
- **Mac Dock menüsü (`MacDock.jvm.kt`):** "Arka planda çalıştır" pencereyi ve Dock simgesini gizler (`setActivationPolicy`, ana iş parçacığında); pencere menü çubuğundan açılınca simge geri gelir. Dock'un kendi "Çık" satırı uygulamayı tamamen kapatır.
- **Tam ekrandan çıkış (`WindowFullscreen.kt`):** Compose, tam ekrandaki pencereye `Maximized` verilince tam ekranı kapatmaz; ekranı kaplamış pencerede önce `Floating`, sonra `Maximized` uygulanır.
- **Ekran seçimi (`HostScreens.kt`, `HostScreen.jvm.kt`):** masaüstü host ekran listesini (`ScreenListEvent`) yalnızca `SessionRequest.screens` bildiren izleyiciye gönderir; izleyici `SelectScreenEvent` ile birini ya da hepsini seçer (İzle modunda da). Yakalama ve fare aynı seçimi kullanır. Geçişte yeni yakalama açılıp `replaceTrack` ile takılır, bağlantı kopmaz (ölçüm: en çok ~0,25 sn). Liste 2 sn'de bir yenilenir; seçili ekran kaybolursa ana ekrana, dönünce yeniden ona geçilir. Mac dönen ekrana yeni kimlik verebildiğinden ekran boyutuyla da tanınır. "Hepsi" Windows ve Linux'ta libwebrtc'nin -1 numaralı kaynağıdır, kodlayıcı sınırını aşarsa küçültülür (`encodableSize`). Windows'ta ekranlar `EnumDisplayDevices` sırasıyla, Mac'te ekran kimliğiyle eşlenir. Mac'te -1 kullanılmaz: libwebrtc orada eski CGDisplayStream yoluna döner, yalnızca değişen bölgeleri işler ve ana ekranın solunda ya da yukarısında ekran varsa bölgeleri kaydırır (menüler görünmüyordu). Bunun yerine her ekran ayrı yakalanıp birleştirilir (`JoinedScreens`); Retina ekranlar birleşik görüntüde 1x boyuttadır.
- **Ayrı pencereler (`ScreenWindows.kt`, yalnızca masaüstü izleyici):** ana pencere seçili ekranı gösterir, diğer her ekran kendi WebRTC bağlantısıyla (`OpenScreenEvent`/`ScreenSignal`/`CloseScreenEvent`, yayın numaralı) ayrı pencereye gelir. Oturum ve girdi kuyruğu tektir; `RemotePointerEvent.screen` farenin ekranını söyler. Host desteğini `ScreenListEvent.separate` ile bildirir, listede olmayan ekranı ve ekran sayısından çok yayını açmaz. Birleştirmekten hafiftir (Windows, 1920×1080 + 1080×1920, yalnızca yakalama: bir çekirdeğin ~%75'i, `JoinedScreens` ~%109), ama bit hızı sınırı yayın başınadır: toplam ağ kullanımı ekran sayısıyla artar. Ses yalnızca ana yayındadır. Kapatırken önce `replaceTrack(null)`: webrtc-java'da kapanan bağlantı görüntü kaynağını bırakmıyor, her kapanışta ~8 MB sızıyordu. Bir pencereden diğerine sürükleme yapılamaz; bunun için "Hepsi" kullanılır.
- **Duran yakalama (`CaptureWatch.kt`):** monitör bir an kopunca (giriş değişimi, monitör uykusu) macOS yakalamayı bitirir; kontrol bağlantısı ve WebRTC açık kaldığından görüntü donuyor, oturum sağlam görünüyordu. Host her 2 sn'de kaynağın bitip bitmediğine ve kare sayısına bakar, durmuşsa yeniden başlatır; ikinci denemede izleyiciye bildirir. Linux'ta kapalıdır: Wayland'de durağan ekran kare vermez ve yeniden başlatma ekran seçme penceresini açar.

## Klavye kısayolları
- `RemoteShortcutEvent` (Ctrl/Alt/Shift/Meta + tuş). Meta host'ta Win tuşudur (macOS host'ta Cmd); izleyicideki Cmd de Win olarak gider.
- Masaüstü/harici klavye: uzak ekran odaktayken tuşlar host'a gider (Ctrl/Alt/Cmd kısayolları, F tuşları, harf/rakam, Türkçe karakterler metin olarak).
- Ekranda: Ctrl/Alt/Shift/Win(Cmd) seçicileri + Kopyala/Yapıştır/Kes/Tümü/Geri al/Alt+Tab/Win.
- Sınırlar: Android host desteklemez; Ctrl+Alt+Del, Win+L, UAC/kilit ekranı gönderilemez; Mac'te Cmd+Tab/Cmd+Q yerel olarak yakalanır (ekran düğmelerini kullan).

## Pano eşitleme ve izin ön kontrolü
- `ClipboardEvent` + `ClipboardLink`: girdiye izinli oturumda metin panosu iki yönlü otomatik eşitlenir (700 ms yoklama, yankı engeli, başlangıç içeriği gönderilmez). Ayar: "Panoyu eşitle". iOS'ta pano köprüsü yok (eşitlenmez).
- `Hello.canControl`: host kontrol edilemiyorsa izleyici PIN sormadan hatayı gösterir. Ana ekranda `ControlPermissionBanner` (Android Erişilebilirlik / macOS izni).
- Android 10+ pano yalnızca uygulama ön plandayken okunur; host arka plandayken pano karşıya gitmez.

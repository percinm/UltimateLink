<p align="center">
  <img src="desktopApp/resources/icon.png" width="112" alt="UltimateLink simgesi">
</p>

<h1 align="center">UltimateLink</h1>

<p align="center">
  Aynı ağdaki cihazlarını bul, ekranlarını izle, uzaktan kontrol et.<br>
  Hesap yok, bulut yok: bağlantı doğrudan iki cihaz arasında kurulur.
</p>

UltimateLink telefonunu ve bilgisayarlarını birbirine bağlar. Koltuktan bilgisayarı yönetebilir, telefonu
kumanda ve touchpad gibi kullanabilir ya da bir ekranı başka bir cihazda açabilirsin. Her cihaz hem bağlanabilir
hem de bağlanılabilir. Android, Windows, macOS ve Linux'ta çalışır; iOS yalnızca izleyici ve kumandadır.

- [Bağlantı yöntemleri](#bağlantı-yöntemleri)
- [Özellikler](#özellikler)
- [Hangi cihaz neyi yapabilir](#hangi-cihaz-neyi-yapabilir)
- [Kurulum](#kurulum)
- [Cihazları bağlama](#cihazları-bağlama)
- [Güvenlik](#güvenlik)
- [Sorun giderme](#sorun-giderme)
- [Geliştirme](#geliştirme)
- [Lisans](#lisans)

## Bağlantı yöntemleri

| Yöntem | Ne yapar | Ne zaman |
|---|---|---|
| **İzle** | Karşı ekranı gösterir, dokunuş ve tuş göndermez | Yalnızca bakacaksan |
| **Görüntüsüz** | Ekran akışı olmadan touchpad, klavye ve medya tuşları | Televizyona bağlı bilgisayarı yönetirken |
| **Kontrol** | Ekranı gösterir; fare, dokunma ve klavyeyi iletir | Uzaktan çalışırken |

## Özellikler

- **Kendiliğinden keşif:** Cihazlar açılışta ve yenile düğmesine basınca bulunur. Bulunamazsa IP adresi elle girilir.
- **Görüntü kalitesi:** Akıcı (5 Mbps), Dengeli (12 Mbps) ve Yüksek kalite (40 Mbps). Bağlıyken araç çubuğundan değişir.
- **Düşük gecikme:** Açınca tıklama ve yazı daha çabuk işler, görüntü bekletilmeden gösterilir. Zayıf Wi-Fi'da görüntü
  takılabilir. Ayarlar'dan ya da bağlıyken araç çubuğundan açılır.
- **Birden çok ekran:** Karşı bilgisayarda birden çok ekran varsa araç çubuğundaki **Ekran** düğmesiyle hangisini
  göreceğini seçersin; **Hepsi** bütün ekranları tek görüntüde gösterir. Fare seçili ekranda çalışır. Bilgisayardan bağlanınca aynı menüdeki
  **Ayrı pencereler** diğer ekranları da kendi pencerelerinde açar (her biri kendi düğmesiyle ya da F11 ile tam ekran olur); iki bilgisayarda da
  bu özelliği içeren sürüm gerekir.
- **Mac'te kısayollar:** Windows ya da Linux'tan bağlanınca Ctrl+C, Mac'te Cmd+C olur.
- **Klavye:** Kısayollar (Ctrl+C, Alt+Tab, Win+…), Türkçe karakterler ve bilgisayar kontrol ederken tuşu basılı tutma.
- **Touchpad ve medya:** Tık, sağ tık, sürükleme, iki parmakla kaydırma; oynat, geç, ses. Netflix, YouTube, Spotify
  gibi hizmetler tek dokunuşla karşı bilgisayarda açılır.
- **YouTube'da ara:** Görüntüsüz modda tek dokunuş, karşı bilgisayarda açık olan YouTube'un arama kutusuna odaklanır ve
  telefonda klavyeyi açar.
- **Büyük işaretçi:** Görüntüsüz modda Mac ve Windows işaretçisi oturum boyunca büyür, bitince eski boyutuna döner.
- **Ses:** Bilgisayarın sesi görüntüyle birlikte gelir ([geri döngü aygıtı](#bilgisayarın-sesini-göndermek) gerekir).
- **Pano eşitleme:** Girdiye izin veren oturumlarda kopyalanan metin iki yönlü geçer. Ayarlar'dan kapatılabilir.
- **Uyandırma:** Daha önce görülen, uykudaki bilgisayar Wake-on-LAN ile açılır (cihazın desteklemesi gerekir).
- **Yeniden bağlanma:** Bağlantı koparsa, hatırlanan cihazlara kendiliğinden yeniden bağlanır.
- **Arka planda bekleme:** Masaüstü uygulaması sistem tepsisine iner; Android'de "Arka planda hazır bekle" açılabilir.
  Mac'te Dock simgesine sağ tıklayıp "Arka planda çalıştır" dersen simge de gizlenir; menü çubuğundan geri açılır.

## Hangi cihaz neyi yapabilir

| | Windows | macOS | Linux | Android | iOS |
|---|:-:|:-:|:-:|:-:|:-:|
| Başka cihazı izleme ve kontrol etme | ✅ | ✅ | ✅ | ✅ | ✅ ¹ |
| Kendi ekranını paylaşma | ✅ | ✅ | ✅ ² | ✅ | ❌ |
| Uzaktan kontrol edilme | ✅ | ✅ | ✅ ² | ✅ ³ | ❌ |
| Görüntüsüz modla yönetilme | ✅ | ✅ | ✅ ² | ❌ | ❌ |
| Kendi sesini gönderme | ✅ | ✅ | ✅ | ❌ | ❌ |

¹ Görüntü WebRTC yerine JPEG ile gelir: daha düşük akıcılık, ses yok. Paylaşan cihaz bilgisayar olmalıdır.<br>
² X11 gerekir; Wayland'de girdi gönderilemez.<br>
³ Dokunma, kaydırma ve yazma çalışır. Sürükleme parmak kalkınca uygulanır; klavye kısayolları desteklenmez.

Windows'ta yönetici (UAC) pencereleri ve kilit ekranı uzaktan kontrol edilemez.

## Kurulum

Hazır indirme yok; uygulama kaynaktan derlenir. `kotlin` (macOS/Linux) ve `kotlin.bat` (Windows) betikleri derleme
araçlarını ilk kullanımda kendileri indirir. Önce depoyu al:

```sh
git clone https://github.com/percinm/UltimateLink.git
cd UltimateLink
```

### Windows

[JDK 21](https://adoptium.net/) ya da daha yenisi gerekir.

```powershell
powershell -ExecutionPolicy Bypass -File tools\make-windows-app.ps1
```

Uygulama `build\windows-app\UltimateLink\UltimateLink.exe` olarak hazırlanır; bu klasörü istediğin yere kopyala.

- `-Firewall`: güvenlik duvarında yerel ağdan gelen bağlantılara izin verir. PowerShell yönetici olarak açılmalıdır.
- `-Installer`: ayrıca kurulum sihirbazı üretir. WiX Toolset 3.x gerekir.

### macOS

JDK 21 ya da daha yenisi gerekir.

```sh
bash tools/make-mac-app.sh
cp -R build/mac-app/UltimateLink.app /Applications/
open /Applications/UltimateLink.app
```

Bu Mac kontrol edilecekse **Sistem Ayarları > Gizlilik ve Güvenlik** altında **Erişilebilirlik**, ekranı paylaşılacaksa
**Ekran Kaydı** iznini ver ve uygulamayı yeniden başlat.

### Linux

```sh
./kotlin run -m desktopApp
```

### Android

Telefonda USB ya da kablosuz hata ayıklamayı açıp bilgisayara bağla:

```sh
./kotlin run -m androidApp
```

Telefon uzaktan kontrol edilecekse Ayarlar > Erişilebilirlik altında **UltimateLink kontrol** hizmetini aç. Yalnızca izlemek ya da
başka cihazı kontrol etmek için gerekmez.

### iOS

Xcode kurulu bir Mac gerekir: `./kotlin run -m iosApp`

## Cihazları bağlama

1. İki cihazı aynı ağa bağla ve ikisinde de UltimateLink'i aç.
2. Listeden karşı cihazı bul; **İzle**, **Görüntüsüz** ya da **Kontrol**'e bas.
3. Karşı cihazın ekranında çıkan 6 haneli PIN'i gir.

Her seferinde PIN girmemek için, PIN girilmeden önce karşı cihazdaki istek penceresinde kodun yeniden ne zaman
isteneceğini seç: **Her seferinde**, **90 gün sonra** (o kadar süre bağlanmazsa) ya da **Hiçbir zaman**. Bu izin seçtiğin yöntemi ve altındakileri
kapsar: Kontrol hepsini, Görüntüsüz izlemeyi de, İzle yalnızca izlemeyi. Bilgisayarda UltimateLink arka plandaysa istek
sağ altta küçük bir pencerede çıkar. Ayarlar > **Güvenilen cihazlar** altında bir cihaz için **Güven süresi dolmasın**'ı açarsan ondan bir
daha PIN istenmez; cihazı istediğin an kaldırabilirsin.

İki cihazda da güncel sürüm olmalı: protokolü farklı olan eski sürümler bağlanamaz.

### Bilgisayarın sesini göndermek

Ayarlar > **Bu bilgisayarın sesini gönder** altında sistem sesini yakalayan bir giriş aygıtı seç ve uygulamayı yeniden
başlat: Windows'ta Stereo Mix ya da VB-Cable, macOS'ta BlackHole, Linux'ta "Monitor of …". Mikrofon seçersen karşıya
mikrofonun gider.

## Güvenlik

- **Şifreleme:** Kontrol kanalı her bağlantıda yeni anahtarla şifrelenir (ECDH P-256, AES-256-GCM). WebRTC görüntü ve
  sesi DTLS-SRTP kullanır. Şifre kurulamazsa bağlantı da kurulmaz.
- **Karşı cihaz da kendini kanıtlar:** PIN'siz bağlantıda karşı cihaz, eşleşirken paylaşılan gizli anahtarı bildiğini gösterir. Adını
  ve kimliğini kopyalayan sahte bir cihaza bağlanılmaz. Bunun için iki cihazda da güncel sürüm olmalıdır.
- **PIN ağa çıkmaz:** İki cihaz PIN'i rakam rakam, karşılıklı taahhütle doğrular. Her PIN tek denemeliktir; arka arkaya
  yanlış denemeler 5 dakikalık kilide yol açar.
- **Yetkiyi kontrol edilen cihaz denetler:** İzleme oturumundan gelen dokunuş ve tuşlar uygulanmaz.
- **Hizmetler sabit listeden açılır:** Karşı taraf adres ya da komut gönderemez.

Bilinen sınırlar:

- Hatırlanan cihazların anahtarları Windows ve Android'de kullanıcıya özel ama şifresiz bir dosyada durur.
- Keşif mesajları imzasızdır: ağdaki biri sahte bir cihaz adı duyurabilir. Tanımadığın isteği reddet.
- Pano eşitleme varsayılan olarak açıktır; kontrol oturumunda kopyaladığın parola da karşıya geçer.

Uygulama yerel ağ içindir. 47821 numaralı portu internete açma.

## Sorun giderme

| Sorun | Çözüm |
|---|---|
| Cihaz listede yok | İki cihaz aynı ağda mı bak, yenile düğmesine bas. Misafir Wi-Fi cihazları birbirinden ayırabilir. |
| Yine de bulunmuyor | Güvenlik duvarında **47821 (TCP ve UDP)** gelen bağlantılara izin ver, sonra IP adresiyle bağlan. |
| "Protokol sürümü uyumsuz" | İki cihazda da uygulamayı güncelle. |
| Mac'te fare, klavye ya da medya tuşları çalışmıyor | Erişilebilirlik iznini ver, uygulamayı yeniden başlat. |
| Mac'te yalnızca duvar kâğıdı görünüyor | Ekran Kaydı iznini ver, uygulamayı yeniden başlat. |
| Menü çubuğu, Dock ya da görev çubuğu görünmüyor | Paylaşan bilgisayarda Ayarlar > **Uyumlu yakalama (JPEG)** seçeneğini aç. |
| Görüntü takılıyor | Kaliteyi **Akıcı** yap; mümkünse bilgisayarı kabloyla bağla. |

Ayarlar'ın altındaki **Tanılama** bölümü ağ durumunu ve son bağlantı olaylarını gösterir.

## Geliştirme

Kotlin Multiplatform ve Compose ile yazıldı. Derleme sistemi Gradle değil,
[Kotlin Toolchain (Amper)](https://kotlin-toolchain.org/dev/).

```sh
./kotlin run -m desktopApp        # masaüstünü çalıştır (Windows'ta .\kotlin.bat)
./kotlin build -m androidApp      # tek modülü derle
./kotlin test -m shared -p jvm    # testler
```

Mac'te izinlerin derlemeler arasında kalması için `bash tools/mac-run.sh` kullan. Port sabit olduğundan aynı
bilgisayarda iki kopya birbirine bağlanamaz; bağlantıyı denemek için iki cihaz gerekir.

| Klasör | İçerik |
|---|---|
| [`shared`](shared) | Neredeyse her şey: arayüz, protokol, keşif, şifreleme, oturumlar ve platform kodu |
| [`androidApp`](androidApp), [`desktopApp`](desktopApp), [`iosApp`](iosApp) | İnce platform kabukları |
| [`tools`](tools) | Windows ve macOS paketleme betikleri |

Tasarım kararları, platform sınırları ve bilinen tuzaklar: [docs/ROADMAP.md](docs/ROADMAP.md).

## Lisans

[MIT](LICENSE)

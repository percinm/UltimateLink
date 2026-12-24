# UltimateLink

Aynı yerel ağdaki cihazları otomatik bulan (LocalSend tarzı), ekranlarını izleyebilen ya da kontrol edebilen
Kotlin Multiplatform uygulaması. Her cihaz hem istemci hem sunucu olarak çalışır.

Hedefler: Android, iOS, Windows / macOS / Linux (Compose Desktop, JVM) ve Meta Quest 3 (Android flavor, ileride).
Derleme sistemi: [Kotlin Toolchain (Amper)](https://kotlin-toolchain.org/dev/).

Mimari, fazlar ve platform notları: [docs/ROADMAP.md](./docs/ROADMAP.md).

## Modüller

- [/shared](./shared): ortak Compose UI, protokol (`protocol/`), keşif ve TCP kontrol kanalı (`net/`),
  `AppController`. `src@<platform>` klasörleri yalnızca o platform için derlenir.
- [/androidApp](./androidApp), [/desktopApp](./desktopApp), [/iosApp](./iosApp): ince platform kabukları.

## Çalıştırma

`kotlin` (macOS/Linux) ve `kotlin.bat` (Windows) betikleri araç zincirini ilk kullanımda indirir.

- Tümünü derle: `./kotlin build`
- Android: `./kotlin run -m androidApp`
- Masaüstü: `./kotlin run -m desktopApp`
- iOS: `./kotlin run -m iosApp`

## Şu an çalışanlar (Faz 1 tabanı)

1. İki cihazda uygulamayı aç; aynı ağdaysalar birbirlerini listede görürler (UDP broadcast, port 47821).
2. Bir cihazda **İzle** ya da **Kontrol et**'e bas; diğer cihazda onay penceresi çıkar.
3. Onaydan sonra oturum açılır (şimdilik yalnızca el sıkışma; ekran akışı Faz 3).

Keşif çalışmazsa (misafir Wi-Fi / istemci izolasyonu) IP adresini elle gir.
Güvenlik duvarı ilk çalıştırmada izin isteyebilir (Windows/macOS). 47821 numaralı port hem UDP hem TCP için kullanılır.

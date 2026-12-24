#!/usr/bin/env bash
# macOS'ta UltimateLink'i derleyip ~/Applications/UltimateLink.app olarak çalıştırır.
#
# Neden .app? macOS Erişilebilirlik / Ekran Kaydı iznini, uygulamayı BAŞLATAN programa ya da
# imzaya bağlar. IDE'den doğrudan `java` ile çalışınca izin IDE'ye/java'ya gider ve kalıcı olmaz.
# Burada uygulama launchd üzerinden (open) kendi paket kimliğiyle ve SABİT bir sertifikayla
# imzalı başladığı için izin bir kez verilir, sonraki derlemelerde kalır.
#
# İlk kez: tek seferlik sertifika (Anahtar Zinciri Erişimi > Sertifika Yardımcısı > Sertifika Oluştur,
# Ad: "UltimateLink Dev", Kimlik Türü: Kendi İmzalı Kök, Sertifika Türü: Kod İmzalama).
#
# Kullanım:  bash tools/mac-run.sh      (IDE'de: .run/ içindeki "UltimateLink (Mac .app)" yapılandırması)
set -euo pipefail
cd "$(dirname "$0")/.."

[ "$(uname)" = "Darwin" ] || { echo "Bu betik yalnızca macOS içindir."; exit 1; }

APP="$HOME/Applications/UltimateLink.app"
IDENTITY="${CODESIGN_IDENTITY:-UltimateLink Dev}"
if ! security find-identity -p codesigning 2>/dev/null | grep -q "\"$IDENTITY\""; then
  echo "UYARI: '$IDENTITY' imza sertifikası bulunamadı; geçici (ad-hoc) imza kullanılacak."
  echo "       Bu durumda macOS izinleri HER derlemede yeniden ister. Sertifika için dosyanın başındaki adımlara bak."
  IDENTITY="-"
fi
export CODESIGN_IDENTITY="$IDENTITY"

if [ ! -d "$APP" ]; then
  echo "==> İlk kurulum: .app oluşturuluyor"
  bash tools/make-mac-app.sh
  mkdir -p "$HOME/Applications"
  cp -R build/mac-app/UltimateLink.app "$APP"
else
  echo "==> Jar derleniyor"
  bash ./kotlin package -m desktopApp
  JAR="$(find build -name '*.jar' -path '*desktopApp*' \( -name '*executable*' -o -name '*-jvm.jar' \) -print0 \
    | xargs -0 ls -t 2>/dev/null | head -1 || true)"
  [ -n "${JAR:-}" ] || { echo "Çalıştırılabilir jar bulunamadı."; exit 1; }
  OLD="$(ls "$APP"/Contents/app/*.jar | head -1)"
  cp "$JAR" "$OLD"
  echo "==> İmzalanıyor (kimlik: $IDENTITY)"
  codesign --force --deep --sign "$IDENTITY" "$APP"
fi

# Çalışan eski örneği kapat, yenisini başlat.
pkill -f "$APP/Contents/MacOS/UltimateLink" 2>/dev/null || true
sleep 1
open "$APP"
echo "Başlatıldı: $APP"

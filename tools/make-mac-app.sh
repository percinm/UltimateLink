#!/usr/bin/env bash
# UltimateLink'i macOS'ta gerçek bir .app olarak paketler (jpackage).
# Neden: macOS Erişilebilirlik / Ekran Kaydı izinlerini uygulamaya paket kimliğiyle verir.
# IDE'den ya da `java` ile çalışan süreçlere izin vermek güvenilir değildir; .app ise
# listede "UltimateLink" adıyla görünür ve izin penceresi doğru yere bağlanır.
#
# Kullanım (proje kökünden):  bash tools/make-mac-app.sh
# Gereken: JDK 17+ (jpackage içerir), macOS.
set -euo pipefail
cd "$(dirname "$0")/.."

[ "$(uname)" = "Darwin" ] || { echo "Bu betik yalnızca macOS içindir."; exit 1; }
command -v jpackage >/dev/null || { echo "jpackage bulunamadı (JDK 17+ gerekir). JAVA_HOME'u kontrol et."; exit 1; }

echo "==> Çalıştırılabilir jar derleniyor"
# Yalnızca masaüstü modülü: tüm modülleri paketlemek Android release derlemesini de başlatır.
bash ./kotlin package -m desktopApp

JAR="$(find build -name '*.jar' -path '*desktopApp*' \( -name '*executable*' -o -name '*-jvm.jar' \) -print0 \
  | xargs -0 ls -t 2>/dev/null | head -1 || true)"
[ -n "${JAR:-}" ] || { echo "Çalıştırılabilir jar bulunamadı. 'find build -name \"*.jar\"' çıktısını bana gönder."; exit 1; }
echo "==> Jar: $JAR"

WORK="build/mac-app"
INPUT="$WORK/input"
rm -rf "$WORK"
mkdir -p "$INPUT"
cp "$JAR" "$INPUT/"

# Amper'in executable jar'ı Spring Boot biçimindedir (sınıflar BOOT-INF altında); giriş noktası JarLauncher'dır.
echo "==> .app oluşturuluyor"
jpackage \
  --type app-image \
  --name UltimateLink \
  --input "$INPUT" \
  --main-jar "$(basename "$JAR")" \
  --main-class org.springframework.boot.loader.launch.JarLauncher \
  --mac-package-identifier org.percin.ultimatelink \
  --icon tools/icon.icns \
  --add-modules java.base,java.desktop,java.logging,java.management,java.naming,java.net.http,java.prefs,java.sql,java.xml,jdk.unsupported,jdk.crypto.ec,jdk.localedata \
  --dest "$WORK"

APP="$WORK/UltimateLink.app"
# İmza kimliği: varsayılan "-" ad-hoc imzadır ve her derlemede değişir; macOS bu yüzden izinleri
# (Erişilebilirlik, Ekran Kaydı) her yeni derlemede yeniden ister. Sabit bir kendi imzalı sertifika
# kullanırsan izinler derlemeler arasında kalıcı olur:
#   CODESIGN_IDENTITY="UltimateLink Dev" bash tools/make-mac-app.sh
IDENTITY="${CODESIGN_IDENTITY:--}"
echo "==> İmzalanıyor (kimlik: $IDENTITY)"
codesign --force --deep --sign "$IDENTITY" "$APP"

echo
echo "Hazır: $APP"
echo "1) Uygulamalar klasörüne taşı:  cp -R \"$APP\" /Applications/"
echo "2) Aç:                         open /Applications/UltimateLink.app"
echo "3) Görüntüsüz/Kontrol modunda bağlanınca izin penceresi çıkar; ya da"
echo "   Sistem Ayarları > Gizlilik ve Güvenlik > Erişilebilirlik > + ile /Applications/UltimateLink.app ekle."

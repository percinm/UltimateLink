#!/usr/bin/env bash
# Zip'ten açılan dosyaların çalıştırma izinlerini ve macOS karantina işaretini düzeltir.
# Kullanım (proje kökünden):  bash tools/fix-perms.sh
cd "$(dirname "$0")/.."
chmod +x kotlin tools/*.sh
xattr -cr . 2>/dev/null || true
ls -l kotlin

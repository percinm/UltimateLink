package org.percin.ultimatelink.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.percin.ultimatelink.PlatformUi

/**
 * macOS izin kartı: bu cihaz kontrol edilecekse (fare/klavye, görüntüsüz mod) Erişilebilirlik,
 * ekranı paylaşacaksa Ekran Kaydı izni gerekir. Düğmeler ilgili Sistem Ayarları sayfasını açar;
 * "Kontrol et" imleci 1 piksel oynatıp iznin gerçekten verilip verilmediğini dener.
 * Platform bu kancaları bağlamadıysa (Android, iOS, Windows, Linux) kart görünmez.
 */
@Composable
fun PermissionsCard() {
    val openAccessibility = PlatformUi.openAccessibilitySettings
    val openScreenCapture = PlatformUi.openScreenCaptureSettings
    val check = PlatformUi.checkInputPermission
    val checkScreen = PlatformUi.checkScreenPermission
    val requestInput = PlatformUi.requestInputPermission
    val requestScreen = PlatformUi.requestScreenPermission
    if (openAccessibility == null && openScreenCapture == null && check == null) return

    var result by remember { mutableStateOf<String?>(null) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Bu cihazın kontrol edilmesi için izinler", style = MaterialTheme.typography.titleSmall)
            Text(
                "Erişilebilirlik: fare, klavye ve medya tuşları (Kontrol et ve Görüntüsüz modları).\n" +
                    "Ekran Kaydı: ekranını paylaşmak için. İzin verdikten sonra uygulamayı kapatıp yeniden aç.",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                openAccessibility?.let { OutlinedButton(onClick = it) { Text("Erişilebilirlik ayarı") } }
                openScreenCapture?.let { OutlinedButton(onClick = it) { Text("Ekran Kaydı ayarı") } }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                requestInput?.let { OutlinedButton(onClick = it) { Text("Erişilebilirlik izni iste") } }
                requestScreen?.let { OutlinedButton(onClick = it) { Text("Ekran Kaydı izni iste") } }
            }
            check?.let { test ->
                Button(onClick = {
                    fun state(value: Boolean?) = when (value) {
                        true -> "var ✓"
                        false -> "YOK ✗"
                        null -> "bilinmiyor"
                    }
                    result = "Erişilebilirlik (fare/klavye): ${state(test())}\n" +
                        "Ekran Kaydı: ${state(checkScreen?.invoke())}\n" +
                        "İzin verdikten sonra uygulamayı kapatıp yeniden aç."
                }) { Text("İzinleri kontrol et") }
            }
            result?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
        }
    }
}

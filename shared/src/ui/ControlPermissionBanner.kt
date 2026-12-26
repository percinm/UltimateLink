package org.percin.ultimatelink.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.percin.ultimatelink.PlatformUi

/**
 * Ana ekranda, bu cihaz kontrol edilemiyorsa (Android: Erişilebilirlik servisi kapalı, macOS: izin yok) uyarır.
 * Böylece izin, biri bağlanıp PIN girdikten sonra değil, önceden verilir. Android'de ayardan dönünce kendiliğinden
 * güncellenir; macOS'ta yoklama imleci oynatabileceğinden yalnızca açılışta ve düğmeyle denenir.
 */
@Composable
fun ControlPermissionBanner() {
    val check = PlatformUi.checkControlReady ?: PlatformUi.checkInputPermission ?: return
    val autoPoll = PlatformUi.checkControlReady != null
    var ready by remember { mutableStateOf<Boolean?>(null) }
    var hidden by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        ready = runCatching { check() }.getOrNull()
        while (autoPoll) {
            delay(1_500)
            ready = runCatching { check() }.getOrNull()
        }
    }
    if (ready != false || hidden) return

    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.errorContainer) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "Bu cihaz şu an uzaktan kontrol edilemez: Erişilebilirlik izni verilmemiş. " +
                    "İzni şimdi verirsen biri bağlanırken ya da PIN girdikten sonra reddedilmez. " +
                    "Yalnızca izlenecekse gerekmez.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlatformUi.openControlSettings?.let { open ->
                    Button(onClick = open) { Text("Erişilebilirlik ayarını aç") }
                }
                PlatformUi.requestInputPermission?.let { request ->
                    Button(onClick = request) { Text("İzin iste") }
                }
                PlatformUi.openAccessibilitySettings?.let { open ->
                    OutlinedButton(onClick = open) { Text("Ayarı aç") }
                }
                if (!autoPoll) {
                    OutlinedButton(onClick = { ready = runCatching { check() }.getOrNull() }) { Text("Tekrar dene") }
                }
                TextButton(onClick = { hidden = true }) { Text("Gizle") }
            }
        }
    }
}

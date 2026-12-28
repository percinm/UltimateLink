package org.percin.ultimatelink.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.percin.ultimatelink.AppController
import org.percin.ultimatelink.TrustedClient

/**
 * "Hatırla" denilen cihazlar: bunlardan gelen bağlantı istekleri onay sormadan kabul edilir.
 * Listede yoksa kart görünmez. "Kaldır" o cihazdan sonraki isteği yeniden onaya bağlar.
 */
@Composable
fun TrustedClientsCard(controller: AppController) {
    val clients by controller.trustedClients.collectAsState()
    if (clients.isEmpty()) return

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Güvenilen cihazlar", style = MaterialTheme.typography.titleSmall)
            Text(
                "Bu cihazlar, yanlarında yazan yöntem ve altındakiler için PIN'siz ve izinsiz bağlanır (Kontrol hepsini, Görüntüsüz izlemeyi de kapsar).",
                style = MaterialTheme.typography.bodySmall,
            )
            clients.forEach { client ->
                HorizontalDivider(modifier = Modifier.padding(top = 4.dp))
                TrustedClientItem(
                    client = client,
                    onForget = { controller.forgetClient(client.id) },
                    onNeverExpires = { controller.setClientNeverExpires(client.id, it) },
                )
            }
        }
    }
}

@Composable
private fun TrustedClientItem(client: TrustedClient, onForget: () -> Unit, onNeverExpires: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "${client.name} — ${client.level.label}",
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onForget) { Text("Kaldır") }
    }
    SwitchRow(
        title = "90 gün kullanılmazsa kaldır",
        detail = if (client.neverExpires) {
            "Süresi dolmaz. Bu cihaz çalınır ya da ele geçirilirse kaydı elle kaldırman gerekir."
        } else {
            "Son bağlantıdan 90 gün sonra PIN yeniden istenir."
        },
        checked = !client.neverExpires,
        onCheckedChange = { onNeverExpires(!it) },
    )
}

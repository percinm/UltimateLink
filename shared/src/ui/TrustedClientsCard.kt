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
                "Bu cihazlar, yanlarında yazan yöntem ve altındakiler için kod (PIN) girmeden bağlanır (Kontrol hepsini, Görüntüsüz izlemeyi de kapsar).",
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
        title = "Güven süresi dolmasın",
        detail = if (client.neverExpires) {
            "Bu cihaz çalınır ya da ele geçirilirse kaydı elle kaldırman gerekir."
        } else {
            "90 gün bağlanmazsa güven kaydı silinir."
        },
        checked = client.neverExpires,
        onCheckedChange = onNeverExpires,
    )
    Text(
        if (client.neverExpires) {
            "PIN kodu: ${client.level.label} ve altındaki yöntemlerde hiç sorulmaz"
        } else {
            "PIN kodu: sorulmaz, 90 gün bağlanmazsa yeniden sorulur"
        },
        style = MaterialTheme.typography.bodySmall,
    )
}

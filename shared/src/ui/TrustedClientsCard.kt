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
import org.percin.ultimatelink.AppSettings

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
                "Bu cihazlar, yanlarında yazan yöntem ve altındakiler için PIN'siz ve izinsiz bağlanır (Kontrol hepsini, Görüntüsüz izlemeyi de kapsar). Süre dolmasın seçili değilse, son kullanımdan 90 gün sonra PIN yeniden istenir.",
                style = MaterialTheme.typography.bodySmall,
            )
            val neverExpires by AppSettings.trustNeverExpires.collectAsState()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Güven süresi dolmasın", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Switch(checked = neverExpires, onCheckedChange = { AppSettings.setTrustNeverExpires(it) })
            }
            if (neverExpires) {
                Text(
                    "Dikkat: cihazın çalınır ya da ele geçirilirse güven kaydı kendiliğinden bitmez; gerekirse aşağıdan elle kaldır.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            clients.forEach { client ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("${client.name} — ${client.level.label}", style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { controller.forgetClient(client.id) }) { Text("Kaldır") }
                }
            }
        }
    }
}

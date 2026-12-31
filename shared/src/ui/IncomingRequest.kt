package org.percin.ultimatelink.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.percin.ultimatelink.IncomingRequest
import org.percin.ultimatelink.TrustChoice
import org.percin.ultimatelink.protocol.SessionMode

// Host: gelen istek ve karşı cihaza girilecek PIN. Kabul düğmesi yoktur; doğru PIN girilince kabul edilir.

private val SessionMode.request: String
    get() = when (this) {
        SessionMode.VIEW -> "ekranını izlemek"
        SessionMode.CONTROL -> "ekranını izlemek ve cihazını kontrol etmek"
        SessionMode.INPUT_ONLY -> "cihazını görüntü olmadan (fare, klavye ve medya tuşlarıyla) kontrol etmek"
    }

private val SessionMode.covered: String
    get() = when (this) {
        SessionMode.VIEW -> "yalnızca izleme"
        SessionMode.INPUT_ONLY -> "görüntüsüz kontrol ve izleme"
        SessionMode.CONTROL -> "kontrol, görüntüsüz kontrol ve izleme"
    }

@Composable
internal fun IncomingRequestDialog(request: IncomingRequest, onReject: () -> Unit) {
    AlertDialog(
        onDismissRequest = onReject,
        title = { Text("Bağlantı isteği") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${request.peer.name} (${request.peer.platform.label}) ${request.mode.request} istiyor.")
                HintText("Adres: ${request.address}. Cihaz adını karşı taraf kendisi bildirir; adres bağlantıdan okunur, tanımıyorsan reddet.")
                Text("Karşı cihaza girmesi gereken PIN:")
                PinDigits(request)
                HintText("Güvenlik kodu: ${request.verificationCode} (isteğiyle gelen cihazda da aynı görünür; farklıysa reddet).")
                TrustChoices(request)
            }
        },
        confirmButton = { TextButton(onClick = onReject) { Text("Reddet") } },
    )
}

/** [IncomingRequestPopup] penceresinin boyutu; uzun cihaz adı ve açıklama da sığar. */
val INCOMING_POPUP_SIZE = DpSize(420.dp, 310.dp)

/** Uygulama arka plandayken gösterilen küçük pencerenin içeriği: yalnızca kim, kod ve seçenekler. */
@Composable
fun IncomingRequestPopup(request: IncomingRequest, onReject: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("${request.peer.name} bağlanmak istiyor", style = MaterialTheme.typography.titleMedium, maxLines = 2)
                        HintText("${request.mode.label}, ${request.address}")
                }
                TextButton(onClick = onReject) { Text("Reddet", color = MaterialTheme.colorScheme.error) }
            }
            PinDigits(request, Modifier.align(Alignment.CenterHorizontally))
            HintText("Güvenlik kodu: ${request.verificationCode}. Karşı ekranda farklıysa reddet.")
            TrustChoices(request)
        }
    }
}

/** Her istekte "Her seferinde" ile başlar: güven bilinçli verilir. */
@Composable
private fun TrustChoices(request: IncomingRequest) {
    val selected by request.trust.collectAsState()
    Column {
        Text("Kod yeniden ne zaman istensin?", style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TrustChoice.entries.forEach { choice ->
                FilterChip(selected = choice == selected, onClick = { request.trust.value = choice }, label = { Text(choice.label) })
            }
        }
        HintText(
            if (selected == TrustChoice.ASK) {
                "Bu cihaz her bağlandığında kod sorulur."
            } else {
                "Sonraki bağlantılar kodsuz ve onaysız açılır: ${request.mode.covered}." +
                    if (selected == TrustChoice.EXPIRES) " 90 gün hiç bağlanmazsa yeniden sorulur." else ""
            },
        )
    }
}

/** Her rakam kendi hücresinde, üçlü gruplar arasında boşluk. Yanlış denemede PIN yenilenir. */
@Composable
private fun PinDigits(request: IncomingRequest, modifier: Modifier = Modifier) {
    val pin by request.pin.collectAsState()
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        pin.forEachIndexed { index, digit ->
            if (index == 3) Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier.padding(horizontal = 2.dp).size(width = 38.dp, height = 52.dp)
                    .clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text(digit.toString(), style = PinDigitStyle, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
    }
}

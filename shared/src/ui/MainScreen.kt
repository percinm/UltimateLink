package org.percin.ultimatelink.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.percin.ultimatelink.*
import org.percin.ultimatelink.net.DiscoveredDevice
import org.percin.ultimatelink.protocol.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun MainScreen(controller: AppController) {
    val session by controller.session.collectAsState()
    // İzleyici rolündeyken tüm ekran uzak cihaza ayrılır.
    val viewer = session?.takeIf { it.role == SessionRole.VIEWER }
    if (viewer != null) {
        LeaveFullscreenWhenClosed()
        if (viewer.mode == SessionMode.INPUT_ONLY) TouchpadScreen(viewer, controller) else ViewerScreen(viewer, controller)
        return
    }

    val manualHost = remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }
    if (showSettings) {
        val stats by controller.discoveryStats.collectAsState()
        SettingsScreen(controller, stats, onBack = { showSettings = false })
    } else {
        HomePage(controller, session, manualHost, onSettings = { showSettings = true })
    }

    val incoming by controller.incoming.collectAsState()
    incoming?.let { IncomingRequestDialog(it, onReject = { controller.reject(it) }) }
    val prompt by controller.pinPrompt.collectAsState()
    prompt?.let { p -> PinDialog(p, onAnswer = { controller.submitPin(p, it) }) }
}

/** Masaüstü: uzak ekran kapanınca (bağlantı kesilince) pencere tam ekrandan çıkar. */
@Composable
private fun LeaveFullscreenWhenClosed() {
    DisposableEffect(Unit) {
        onDispose { PlatformUi.windowFullscreen.value = false }
    }
}

@Composable
private fun HomePage(controller: AppController, session: ActiveSession?, manualHost: MutableState<String>, onSettings: () -> Unit) {
    val devices by controller.devices.collectAsState()
    val offline by controller.offlineDevices.collectAsState()
    val refreshing by controller.refreshingDevices.collectAsState()
    val reconnecting by controller.reconnecting.collectAsState()
    val status by controller.status.collectAsState()
    val busy = session != null
    // Tüm sayfa tek kaydırılabilir liste: cihaz çoksa ya da ekran yatayken üst bölümler de birlikte kayar.
    PageList {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("UltimateLink", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "${controller.self.name}, ${controller.self.platform.label}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                SettingsButton(onClick = onSettings)
            }
        }
        if (status.isNotBlank()) {
            item {
                MessageBar(status, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }

        item { ControlPermissionBanner() }

        reconnecting?.let { item { ReconnectBanner(it, onCancel = controller::cancelReconnect) } }
        session?.let { s -> item { SessionCard(s, onDisconnect = controller::disconnect) } }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Yakındaki cihazlar", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(
                    devices.size.toString(),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                RefreshButton(refreshing = refreshing, onClick = controller::refreshDevices)
            }
        }
        if (devices.isEmpty()) {
            item {
                Text(
                    if (refreshing) {
                        "Cihazlar aranıyor…"
                    } else {
                        "Cihaz bulunamadı. Diğer cihazda UltimateLink açık ve aynı Wi-Fi ağında olmalı; " +
                            "sonra sağ üstteki yenile düğmesine bas. Yine de görünmüyorsa aşağıdan IP adresiyle bağlan."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(devices, key = { it.info.id }) { device ->
            DeviceRow(device, enabled = !busy) { mode ->
                controller.connect(device.host, device.info.controlPort, mode)
            }
        }
        // Kapalı ama uyandırılabilir cihazlar: Wake-on-LAN ile açılır.
        items(offline, key = { "offline-" + it.id }) { known ->
            OfflineDeviceRow(known, onWake = { controller.wake(known) }, onForget = { controller.forgetKnownDevice(known.id) })
        }
        item { ManualConnectCard(manualHost, enabled = !busy) { host, mode -> controller.connect(host, DEFAULT_PORT, mode) } }
    }
}

/** Host: gelen istek ve karşı cihaza girilecek PIN. Kabul düğmesi yoktur; doğru PIN girilince kabul edilir. */
@Composable
private fun IncomingRequestDialog(request: IncomingRequest, onReject: () -> Unit) {
    val what = when (request.mode) {
        SessionMode.VIEW -> "ekranını izlemek"
        SessionMode.CONTROL -> "ekranını izlemek ve cihazını kontrol etmek"
        SessionMode.INPUT_ONLY -> "cihazını görüntü olmadan (fare, klavye ve medya tuşlarıyla) kontrol etmek"
    }
    // Yeni istek geldikçe kutu sıfırlanır: güven her seferinde bilinçli verilir.
    var trust by remember(request) { mutableStateOf(false) }
    val levelText = when (request.mode) {
        SessionMode.VIEW -> "yalnızca izleme"
        SessionMode.INPUT_ONLY -> "görüntüsüz kontrol ve izleme"
        SessionMode.CONTROL -> "kontrol, görüntüsüz kontrol ve izleme (hepsi)"
    }
    AlertDialog(
        onDismissRequest = onReject,
        title = { Text("Bağlantı isteği") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text("${request.peer.name} (${request.peer.platform.label}) $what istiyor.")
                Text(
                    "Adres: ${request.address}. Cihaz adını karşı taraf kendisi bildirir; adres bağlantıdan okunur, tanımıyorsan reddet.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Text("Karşı cihaza girmesi gereken PIN:", modifier = Modifier.padding(top = 8.dp))
                Box(modifier = Modifier.padding(vertical = 8.dp)) {
                    val currentPin by request.pin.collectAsState()
                    PinDigits(currentPin)
                }
                Text(
                    "Güvenlik kodu: ${request.verificationCode} (isteğiyle gelen cihazda da aynı görünür; farklıysa reddedin).",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { trust = !trust; request.remember = trust }.padding(top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = trust, onCheckedChange = { trust = it; request.remember = it })
                    Text(
                        "Bu cihazı hatırla: $levelText için sonraki bağlantılar PIN'siz ve izinsiz kabul edilsin",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onReject) { Text("Reddet") } },
    )
}

/** İstemci: host ekranındaki PIN'i sorar. Vazgeçilirse [onAnswer] `null` alır. */
@Composable
private fun PinDialog(prompt: PinPrompt, onAnswer: (String?) -> Unit) {
    var pin by remember(prompt) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { onAnswer(null) },
        title = { Text("PIN gerekli") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text("${prompt.host.name} ekranında görünen 6 haneli PIN'i girin.")
                if (prompt.attemptsLeft < 3) {
                    Text(
                        "PIN yanlış. Ekranda yeni bir PIN görünüyor, onu girin. Kalan deneme: ${prompt.attemptsLeft}",
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                OutlinedTextField(
                    value = pin,
                    onValueChange = { v -> pin = v.filter { it.isDigit() }.take(6) },
                    singleLine = true,
                    textStyle = PinDigitStyle.copy(textAlign = TextAlign.Center, letterSpacing = 8.sp),
                    placeholder = { Text("______", modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                Text(
                    "Güvenlik kodu: ${prompt.verificationCode}",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            Button(enabled = pin.length == 6, onClick = { onAnswer(pin) }) { Text("Bağlan") }
        },
        dismissButton = { TextButton(onClick = { onAnswer(null) }) { Text("İptal") } },
    )
}

/** Kopan oturuma yeniden bağlanılırken görünür. */
@Composable
private fun ReconnectBanner(state: Reconnecting, onCancel: () -> Unit) {
    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.tertiaryContainer) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "${state.deviceName} cihazına yeniden bağlanılıyor (${state.attempt}/${state.total})…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onCancel) { Text("Vazgeç") }
        }
    }
}

/** Keşifte görünmeyen cihaza adresiyle bağlanma. */
@Composable
private fun ManualConnectCard(address: MutableState<String>, enabled: Boolean, onConnect: (String, SessionMode) -> Unit) {
    var host by address
    OutlinedSurface {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("IP adresiyle bağlan", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = host,
                onValueChange = { host = it },
                label = { Text("IP adresi") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            ModeButtons(enabled = enabled && host.isNotBlank()) { mode -> onConnect(host.trim(), mode) }
        }
    }
}

@Composable
private fun DeviceRow(device: DiscoveredDevice, enabled: Boolean, onConnect: (SessionMode) -> Unit) {
    OutlinedSurface {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    modifier = Modifier.size(42.dp).clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        device.info.name.firstOrNull()?.uppercase() ?: "?",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(device.info.name, style = MaterialTheme.typography.titleMedium)
                    HintText("${device.info.platform.label}, ${device.host}" + if (device.viaScan) ", tarama ile bulundu" else "")
                }
            }
            ModeButtons(enabled = enabled, onConnect = onConnect)
        }
    }
}

/** Ağda şu an görünmeyen, daha önce görülmüş cihaz: "Uyandır" ağ kartına sihirli paket gönderir. */
@Composable
private fun OfflineDeviceRow(device: KnownDevice, onWake: () -> Unit, onForget: () -> Unit) {
    OutlinedSurface {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(device.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                HintText("Çevrimdışı, ${device.platform.label}, son adres ${device.host}")
            }
            TextButton(onClick = onForget) { Text("Unut") }
            Button(onClick = onWake) { Text("Uyandır") }
        }
    }
}

/**
 * Üç bağlantı yöntemi, güven sırasıyla soldan sağa: İzle, Görüntüsüz, Kontrol.
 * "Hatırla" ile verilen güven aynı sırada çalışır: Kontrol hepsini, Görüntüsüz izlemeyi de kapsar.
 */
@Composable
private fun ModeButtons(enabled: Boolean, onConnect: (SessionMode) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
            enabled = enabled,
            onClick = { onConnect(SessionMode.VIEW) },
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 8.dp),
        ) { Text("İzle", maxLines = 1) }
        OutlinedButton(
            enabled = enabled,
            onClick = { onConnect(SessionMode.INPUT_ONLY) },
            modifier = Modifier.weight(1.3f),
            contentPadding = PaddingValues(horizontal = 8.dp),
        ) { Text("Görüntüsüz", maxLines = 1) }
        Button(
            enabled = enabled,
            onClick = { onConnect(SessionMode.CONTROL) },
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 8.dp),
        ) { Text("Kontrol", maxLines = 1) }
    }
}

/** Host'ta gösterilen PIN: her rakam kendi hücresinde, üçlü gruplar arasında boşluk. */
@Composable
private fun PinDigits(pin: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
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

@Composable
private fun SessionCard(session: ActiveSession, onDisconnect: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val text = when (session.role) {
                SessionRole.HOST -> "${session.peer.name} bu cihazın ekranını izliyor (${session.mode.label})"
                SessionRole.VIEWER -> "${session.peer.name} cihazına bağlısın (${session.mode.label})"
            }
            Text(text, style = MaterialTheme.typography.titleSmall)
            Text(
                if (session.mode == SessionMode.INPUT_ONLY) {
                    "Ekran akışı yok; yalnızca fare, klavye ve medya tuşları çalışıyor."
                } else {
                    "Ekran akışı, fare ve klavye girdisi (Kontrol modunda) çalışıyor."
                },
                style = MaterialTheme.typography.bodySmall,
            )
            DisconnectButton("Bağlantıyı kes", onDisconnect)
        }
    }
}

/**
 * Yenile düğmesi: yarım daire ok. Keşif turu sürerken döner ve basılamaz. Simge elle çizilir (ikon paketi gerekmez).
 */
@Composable
private fun RefreshButton(refreshing: Boolean, onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme.primary
    val angle = if (refreshing) {
        val transition = rememberInfiniteTransition()
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        )
        value
    } else {
        0f
    }
    IconButton(
        onClick = onClick,
        enabled = !refreshing,
        modifier = Modifier.semantics { contentDescription = "Cihaz listesini yenile" },
    ) {
        Canvas(modifier = Modifier.size(22.dp).rotate(angle)) {
            val stroke = 2.2.dp.toPx()
            val inset = stroke * 1.6f
            val side = size.minDimension - inset * 2
            val sweepStart = -60f
            val sweep = 290f
            drawArc(
                color = color,
                startAngle = sweepStart,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = Size(side, side),
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            // Ok ucu: yayın bittiği noktada, saat yönündeki teğet doğrultusunda.
            val radius = side / 2
            val center = Offset(size.width / 2, size.height / 2)
            val theta = (sweepStart + sweep) * PI.toFloat() / 180f
            val tip = Offset(center.x + radius * cos(theta), center.y + radius * sin(theta))
            val tangent = Offset(-sin(theta), cos(theta))
            val normal = Offset(cos(theta), sin(theta))
            val head = stroke * 2.4f
            val path = Path().apply {
                val front = tip + tangent * head
                val left = tip + normal * (head * 0.8f)
                val right = tip - normal * (head * 0.8f)
                moveTo(front.x, front.y)
                lineTo(left.x, left.y)
                lineTo(right.x, right.y)
                close()
            }
            drawPath(path, color)
        }
    }
}

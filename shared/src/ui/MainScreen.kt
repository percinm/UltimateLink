package org.percin.ultimatelink.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeContentPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlin.math.sin
import kotlin.math.cos
import kotlin.math.PI
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.rotate
import androidx.compose.material3.IconButton
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.BorderStroke
import org.percin.ultimatelink.ActiveSession
import org.percin.ultimatelink.AppController
import org.percin.ultimatelink.KnownDevice
import org.percin.ultimatelink.PlatformInfo
import org.percin.ultimatelink.PlatformUi
import org.percin.ultimatelink.SessionRole
import org.percin.ultimatelink.net.DiscoveredDevice
import org.percin.ultimatelink.protocol.DEFAULT_PORT
import org.percin.ultimatelink.protocol.PointerAction
import org.percin.ultimatelink.protocol.PointerButton
import org.percin.ultimatelink.protocol.RemotePointerEvent
import org.percin.ultimatelink.protocol.SessionMode
import org.percin.ultimatelink.protocol.SpecialKey
import kotlin.math.min

@Composable
fun MainScreen(controller: AppController) {
    val devices by controller.devices.collectAsState()
    val stats by controller.discoveryStats.collectAsState()
    val status by controller.status.collectAsState()
    val session by controller.session.collectAsState()
    val incoming by controller.incoming.collectAsState()
    var manualHost by remember { mutableStateOf("") }
    val frame by controller.frame.collectAsState()
    val streamInfo by controller.streamInfo.collectAsState()
    val videoSize by controller.videoSize.collectAsState()
    val hostNotice by controller.hostNotice.collectAsState()
    val refreshing by controller.refreshingDevices.collectAsState()
    val offline by controller.offlineDevices.collectAsState()
    val busy = session != null

    // İzleyici rolündeyken tüm ekran uzak görüntüye ayrılır.
    val viewerSession = session?.takeIf { it.role == SessionRole.VIEWER }
    if (viewerSession != null && viewerSession.mode == SessionMode.INPUT_ONLY) {
        // Görüntüsüz mod: ekran akışı yok, tüm alan touchpad + klavye + medya tuşları.
        TouchpadScreen(
            viewerSession,
            onMove = controller::sendMove,
            onButton = controller::sendButton,
            onScroll = controller::sendScroll,
            onMedia = controller::sendMedia,
            onService = controller::sendService,
            onFullscreen = controller::sendFullscreen,
            onText = controller::sendText,
            onKey = controller::sendKey,
            onDisconnect = controller::disconnect,
            notice = hostNotice,
        )
        return
    }
    if (viewerSession != null) {
        ViewerScreen(
            viewerSession,
            frame,
            videoSize,
            listOfNotNull(streamInfo.takeIf { it.isNotBlank() }, hostNotice).joinToString("\n"),
            onPointer = controller::sendPointer,
            onText = controller::sendText,
            onKey = controller::sendKey,
            onDisconnect = controller::disconnect,
        )
        return
    }

    var showSettings by remember { mutableStateOf(false) }
    if (showSettings) {
        SettingsScreen(controller, stats, onBack = { showSettings = false })
    } else {
    // Tüm sayfa tek kaydırılabilir liste: cihaz çoksa ya da ekran yatayken üst bölümler de birlikte kayar.
    LazyColumn(
        modifier = Modifier.fillMaxSize().safeContentPadding(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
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
                SettingsButton(onClick = { showSettings = true })
            }
        }
        if (status.isNotBlank()) {
            item {
                Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.primaryContainer) {
                    Text(
                        status,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }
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
            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("IP adresiyle bağlan", style = MaterialTheme.typography.titleSmall)
                        OutlinedTextField(
                            value = manualHost,
                            onValueChange = { manualHost = it },
                            label = { Text("IP adresi") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        ModeButtons(enabled = !busy && manualHost.isNotBlank()) { mode ->
                            controller.connect(manualHost.trim(), DEFAULT_PORT, mode)
                        }
                    }
                }
            }
        }
    }

    incoming?.let { request ->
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
            onDismissRequest = { controller.answer(request, false) },
            title = { Text("Bağlantı isteği") },
            text = {
                Column {
                    Text("${request.peer.name} (${request.peer.platform.label}) $what istiyor.")
                    Text(
                        "Adres: ${request.address}. Cihaz adını karşı taraf kendisi bildirir; adres bağlantıdan okunur, tanımıyorsan reddet.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    Text("Karşı cihaza girmesi gereken PIN:", modifier = Modifier.padding(top = 8.dp))
                    Box(modifier = Modifier.padding(vertical = 8.dp)) { PinDigits(request.pin) }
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
            confirmButton = { TextButton(onClick = { controller.answer(request, false) }) { Text("Reddet") } },
        )
    }

    val prompt by controller.pinPrompt.collectAsState()
    prompt?.let { p ->
        var pin by remember(p) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { controller.submitPin(p, null) },
            title = { Text("PIN gerekli") },
            text = {
                Column {
                    Text("${p.host.name} ekranında görünen 6 haneli PIN'i girin.")
                    if (p.attemptsLeft < 3) {
                        Text(
                            "PIN yanlış. Kalan deneme: ${p.attemptsLeft}",
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { v -> pin = v.filter { it.isDigit() }.take(6) },
                        singleLine = true,
                        textStyle = PinDigitStyle.copy(textAlign = TextAlign.Center, letterSpacing = 8.sp),
                        placeholder = { Text("000000", modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    Text(
                        "Güvenlik kodu: ${p.verificationCode}",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            },
            confirmButton = {
                Button(enabled = pin.length == 6, onClick = { controller.submitPin(p, pin) }) { Text("Bağlan") }
            },
            dismissButton = { TextButton(onClick = { controller.submitPin(p, null) }) { Text("İptal") } },
        )
    }
}

@Composable
private fun DeviceRow(device: DiscoveredDevice, enabled: Boolean, onConnect: (SessionMode) -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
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
                    Text(
                        "${device.info.platform.label}, ${device.host}" + if (device.viaScan) ", tarama ile bulundu" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            ModeButtons(enabled = enabled, onConnect = onConnect)
        }
    }
}

/** Ağda şu an görünmeyen, daha önce görülmüş cihaz: "Uyandır" ağ kartına sihirli paket gönderir. */
@Composable
private fun OfflineDeviceRow(device: KnownDevice, onWake: () -> Unit, onForget: () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(device.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    "Çevrimdışı, ${device.platform.label}, son adres ${device.host}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
private fun ViewerScreen(
    session: ActiveSession,
    frame: ImageBitmap?,
    videoSize: IntSize?,
    streamInfo: String,
    onPointer: (RemotePointerEvent) -> Unit,
    onText: (String) -> Unit,
    onKey: (SpecialKey) -> Unit,
    onDisconnect: () -> Unit,
) {
    val control = session.mode == SessionMode.CONTROL
    val latestFrame by rememberUpdatedState(frame)
    val latestVideoSize by rememberUpdatedState(videoSize)
    val latestOnPointer by rememberUpdatedState(onPointer)
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var lastPosition by remember { mutableStateOf(Offset(0.5f, 0.5f)) }

    // Dokunma/fare konumunu, Fit ile ortalanmış karenin 0..1 koordinatına çevirir (kare dışı → null).
    fun normalize(position: Offset): Offset? {
        // Yerel video yüzeyi çiziliyorsa (WebRTC, Android) onun boyutu; değilse bitmap kare.
        val native = latestVideoSize
        val sourceWidth = native?.width ?: latestFrame?.width ?: return null
        val sourceHeight = native?.height ?: latestFrame?.height ?: return null
        if (boxSize.width == 0 || boxSize.height == 0 || sourceWidth == 0 || sourceHeight == 0) return null
        val scale = min(boxSize.width.toFloat() / sourceWidth, boxSize.height.toFloat() / sourceHeight)
        val drawnWidth = sourceWidth * scale
        val drawnHeight = sourceHeight * scale
        val left = (boxSize.width - drawnWidth) / 2f
        val top = (boxSize.height - drawnHeight) / 2f
        val nx = (position.x - left) / drawnWidth
        val ny = (position.y - top) / drawnHeight
        if (nx < 0f || nx > 1f || ny < 0f || ny > 1f) return null
        return Offset(nx, ny)
    }

    fun send(action: PointerAction, at: Offset, button: PointerButton = PointerButton.LEFT, scrollY: Float = 0f) {
        lastPosition = at
        latestOnPointer(RemotePointerEvent(action, at.x, at.y, button, scrollY))
    }

    fun click(at: Offset, button: PointerButton) {
        send(PointerAction.DOWN, at, button)
        send(PointerAction.UP, at, button)
    }

    // Dokunma: tık • çift dokunma: çift tık • uzun basma: sağ tık • sürükleme: basılı tutarak taşı.
    // Masaüstünde fare hareketi ve tekerlek de iletilir.
    val gestures = if (control) {
        Modifier
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { position -> normalize(position)?.let { click(it, PointerButton.LEFT) } },
                    onDoubleTap = { position ->
                        normalize(position)?.let {
                            click(it, PointerButton.LEFT)
                            click(it, PointerButton.LEFT)
                        }
                    },
                    onLongPress = { position -> normalize(position)?.let { click(it, PointerButton.RIGHT) } },
                )
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { position -> normalize(position)?.let { send(PointerAction.DOWN, it) } },
                    onDrag = { change, _ -> normalize(change.position)?.let { send(PointerAction.MOVE, it) } },
                    onDragEnd = { send(PointerAction.UP, lastPosition) },
                    onDragCancel = { send(PointerAction.UP, lastPosition) },
                )
            }
            .pointerInput(Unit) {
                var lastMoveAt = 0L
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: continue
                        when (event.type) {
                            PointerEventType.Scroll -> normalize(change.position)?.let {
                                send(PointerAction.SCROLL, it, scrollY = change.scrollDelta.y)
                            }
                            PointerEventType.Move -> if (change.uptimeMillis - lastMoveAt >= 30L) {
                                lastMoveAt = change.uptimeMillis
                                normalize(change.position)?.let { send(PointerAction.MOVE, it) }
                            }
                            else -> Unit
                        }
                    }
                }
            }
    } else {
        Modifier
    }

    // Tam ekran: uzak görüntü tüm ekranı kaplar; kontroller üstte yüzen bir çubukta (gizlenebilir).
    DisposableEffect(Unit) {
        PlatformUi.setFullscreen(true)
        onDispose { PlatformUi.setFullscreen(false) }
    }
    var toolbarOpen by remember { mutableStateOf(true) }
    var keyboardOpen by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .onSizeChanged { boxSize = it },
            contentAlignment = Alignment.Center,
        ) {
            if (videoSize != null) {
                RemoteVideoSurface(Modifier.fillMaxSize())
            } else if (frame != null) {
                Image(
                    bitmap = frame,
                    contentDescription = "Uzak ekran",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit,
                )
            } else {
                Text("Ekran bekleniyor…", style = MaterialTheme.typography.bodyMedium, color = Color.White)
            }

            // Dokunma/fare yakalama katmanı: yerel video yüzeyinin (SurfaceView) üstünde, araç çubuğunun altında.
            Box(modifier = Modifier.matchParentSize().then(gestures))

            Surface(
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (toolbarOpen) {
                        Text(
                            "${session.peer.name} • ${session.mode.label}\n$streamInfo",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                        if (control) {
                            KeyButton("▲") { send(PointerAction.SCROLL, lastPosition, scrollY = -3f) }
                            KeyButton("▼") { send(PointerAction.SCROLL, lastPosition, scrollY = 3f) }
                            KeyButton(if (keyboardOpen) "Klavye ✕" else "Klavye") { keyboardOpen = !keyboardOpen }
                        }
                        Button(
                            onClick = onDisconnect,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        ) { Text("Kes") }
                    }
                    TextButton(
                        onClick = { toolbarOpen = !toolbarOpen },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) { Text(if (toolbarOpen) "▴" else "☰") }
                }
            }
        }
        if (control && keyboardOpen) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .imePadding()
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                RemoteTextInput(onText = onText, onKey = onKey, modifier = Modifier.fillMaxWidth())
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    KeyButton("⌫") { onKey(SpecialKey.BACKSPACE) }
                    KeyButton("⏎") { onKey(SpecialKey.ENTER) }
                    KeyButton("Tab") { onKey(SpecialKey.TAB) }
                    KeyButton("Esc") { onKey(SpecialKey.ESCAPE) }
                    KeyButton("←") { onKey(SpecialKey.LEFT) }
                    KeyButton("↑") { onKey(SpecialKey.UP) }
                    KeyButton("↓") { onKey(SpecialKey.DOWN) }
                    KeyButton("→") { onKey(SpecialKey.RIGHT) }
                    KeyButton("Del") { onKey(SpecialKey.DELETE) }
                    KeyButton("Home") { onKey(SpecialKey.HOME) }
                    KeyButton("End") { onKey(SpecialKey.END) }
                    KeyButton("PgUp") { onKey(SpecialKey.PAGE_UP) }
                    KeyButton("PgDn") { onKey(SpecialKey.PAGE_DOWN) }
                }
            }
        }
    }
}

@Composable
internal fun KeyButton(label: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
    ) { Text(label) }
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
            Button(
                onClick = onDisconnect,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) { Text("Bağlantıyı kes") }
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

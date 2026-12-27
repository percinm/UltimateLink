package org.percin.ultimatelink.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.percin.ultimatelink.*
import org.percin.ultimatelink.net.DiscoveredDevice
import org.percin.ultimatelink.protocol.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun MainScreen(controller: AppController) {
    val devices by controller.devices.collectAsState()
    val stats by controller.discoveryStats.collectAsState()
    val status by controller.status.collectAsState()
    val session by controller.session.collectAsState()
    val incoming by controller.incoming.collectAsState()
    var manualHost by remember { mutableStateOf("") }
    // Her karede değişirler: burada okunmaz, State olarak aktarılıp yalnızca kullanıldıkları yerde okunurlar.
    val frame = controller.frame.collectAsState()
    val streamInfo = controller.streamInfo.collectAsState()
    val audioAvailable by controller.audioAvailable.collectAsState()
    val audioMuted by controller.audioMuted.collectAsState()
    val videoSize by controller.videoSize.collectAsState()
    val hostNotice by controller.hostNotice.collectAsState()
    val refreshing by controller.refreshingDevices.collectAsState()
    val offline by controller.offlineDevices.collectAsState()
    val reconnecting by controller.reconnecting.collectAsState()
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
            onShortcut = controller::sendShortcut,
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
            streamInfo,
            hostNotice,
            onPointer = controller::sendPointer,
            onText = controller::sendText,
            onKey = controller::sendKey,
            onShortcut = controller::sendShortcut,
            onKeyHold = controller::sendKeyHold,
            onDisconnect = controller::disconnect,
            audioAvailable = audioAvailable,
            audioMuted = audioMuted,
            onToggleAudio = { controller.setAudioMuted(!audioMuted) },
        )
        return
    }

    var showSettings by remember { mutableStateOf(false) }
    if (showSettings) {
        SettingsScreen(controller, stats, onBack = { showSettings = false })
    } else {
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
                    SettingsButton(onClick = { showSettings = true })
                }
            }
            if (status.isNotBlank()) {
                item {
                    MessageBar(status, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }

            item { ControlPermissionBanner() }

            reconnecting?.let { r ->
                item {
                    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.tertiaryContainer) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "${r.deviceName} cihazına yeniden bağlanılıyor (${r.attempt}/${r.total})…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = controller::cancelReconnect) { Text("Vazgeç") }
                        }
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
                OutlinedSurface {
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
            onDismissRequest = { controller.reject(request) },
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
            confirmButton = { TextButton(onClick = { controller.reject(request) }) { Text("Reddet") } },
        )
    }

    val prompt by controller.pinPrompt.collectAsState()
    prompt?.let { p ->
        var pin by remember(p) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { controller.submitPin(p, null) },
            title = { Text("PIN gerekli") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text("${p.host.name} ekranında görünen 6 haneli PIN'i girin.")
                    if (p.attemptsLeft < 3) {
                        Text(
                            "PIN yanlış. Ekranda yeni bir PIN görünüyor, onu girin. Kalan deneme: ${p.attemptsLeft}",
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

/** Kaynağı kutuya sığdıran (ya da [fill] ise taşırarak dolduran) ölçek. */
private fun fitScale(boxWidth: Float, boxHeight: Float, sourceWidth: Int, sourceHeight: Int, fill: Boolean): Float {
    val horizontal = boxWidth / sourceWidth
    val vertical = boxHeight / sourceHeight
    return if (fill) maxOf(horizontal, vertical) else min(horizontal, vertical)
}

private const val DOUBLE_TAP_MS = 300L

/** Fare hareketi gönderme aralığı (~125 Hz); host yetişemezse bekleyenleri birleştirir. */
private const val MOUSE_MOVE_INTERVAL_MS = 8L
private const val TOUCH_MOVE_INTERVAL_MS = 30L

@Composable
private fun ViewerScreen(
    session: ActiveSession,
    frame: State<ImageBitmap?>,
    videoSize: IntSize?,
    streamInfo: State<String>,
    hostNotice: String?,
    onPointer: (RemotePointerEvent) -> Unit,
    onText: (String) -> Unit,
    onKey: (SpecialKey) -> Unit,
    onShortcut: (RemoteShortcutEvent) -> Unit,
    onKeyHold: (RemoteKeyHoldEvent) -> Unit,
    onDisconnect: () -> Unit,
    audioAvailable: Boolean,
    audioMuted: Boolean,
    onToggleAudio: () -> Unit,
) {
    val control = session.mode == SessionMode.CONTROL
    val fillScreen by AppSettings.fillScreen.collectAsState()
    // Yalnızca boyut değişince yeniden oluşturulur; karenin kendisi çizim aşamasında okunur.
    val frameSize by remember(frame) { derivedStateOf { frame.value?.let { IntSize(it.width, it.height) } } }
    val latestVideoSize by rememberUpdatedState(videoSize)
    val latestOnPointer by rememberUpdatedState(onPointer)
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var lastPosition by remember { mutableStateOf(Offset(0.5f, 0.5f)) }

    // Dokunma/fare konumunu, Fit ile ortalanmış karenin 0..1 koordinatına çevirir (kare dışı → null).
    fun normalize(position: Offset): Offset? {
        // Yerel video yüzeyi çiziliyorsa (WebRTC, Android) onun boyutu; değilse bitmap kare.
        val native = latestVideoSize
        val sourceWidth = native?.width ?: frameSize?.width ?: return null
        val sourceHeight = native?.height ?: frameSize?.height ?: return null
        if (boxSize.width == 0 || boxSize.height == 0 || sourceWidth == 0 || sourceHeight == 0) return null
        val scale = fitScale(boxSize.width.toFloat(), boxSize.height.toFloat(), sourceWidth, sourceHeight, fillScreen)
        val drawnWidth = sourceWidth * scale
        val drawnHeight = sourceHeight * scale
        val left = (boxSize.width - drawnWidth) / 2f
        val top = (boxSize.height - drawnHeight) / 2f
        val nx = (position.x - left) / drawnWidth
        val ny = (position.y - top) / drawnHeight
        if (nx !in 0f..1f || ny !in 0f..1f) return null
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
    // Masaüstünde gerçek fare: sol/sağ/orta düğmeler ve sürükleme olduğu gibi iletilir (dokunma hareketleri yalnızca dokunmatik cihazlar için).
    val desktopMouse = PlatformUi.supportsWindowFullscreen
    val gestures = if (control) {
        Modifier
            .then(if (desktopMouse) Modifier else Modifier.pointerInput(Unit) {
                // Dokunmatik: tıklama konumu PARMAĞIN İLK DEĞDİĞİ nokta olur. (detectTapGestures/detectDragGestures
                // bırakılan ya da kayma eşiği aşılan konumu verir; telefonda bu, tıklamayı birkaç piksel kaydırırdı.)
                var lastTapAt = Long.MIN_VALUE / 2
                var lastTapStart = Offset.Zero
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val start = down.position
                    val slop = viewConfiguration.touchSlop
                    val longPress = viewConfiguration.longPressTimeoutMillis
                    var dragging = false
                    var longPressed = false
                    var lastPos: Offset
                    var currentEventTime = down.uptimeMillis
                    while (true) {
                        val waiting = !dragging && !longPressed
                        val event = if (waiting) {
                            val left = (longPress - (currentEventTime - down.uptimeMillis)).coerceAtLeast(1L)
                            withTimeoutOrNull(left) { awaitPointerEvent() }
                        } else {
                            awaitPointerEvent()
                        }
                        if (event == null) {
                            longPressed = true
                            normalize(start)?.let { click(it, PointerButton.RIGHT) }
                            continue
                        }
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        lastPos = change.position
                        currentEventTime = change.uptimeMillis
                        if (waiting && (lastPos - start).getDistance() > slop) {
                            dragging = true
                            normalize(start)?.let { send(PointerAction.DOWN, it) }
                        }
                        if (dragging) {
                            normalize(lastPos)?.let { send(PointerAction.MOVE, it) }
                            change.consume()
                        }
                        if (change.changedToUp()) {
                            if (dragging) {
                                send(PointerAction.UP, normalize(lastPos) ?: lastPosition)
                            } else if (!longPressed) {
                                val now = change.uptimeMillis
                                // İkinci dokunuş ilkine yakın ve çabuksa aynı noktaya tıkla: çift tık doğru algılanır.
                                val second = now - lastTapAt <= DOUBLE_TAP_MS && (start - lastTapStart).getDistance() <= slop * 4
                                val target = if (second) lastTapStart else start
                                normalize(target)?.let { click(it, PointerButton.LEFT) }
                                if (second) {
                                    lastTapAt = Long.MIN_VALUE / 2
                                } else {
                                    lastTapAt = now
                                    lastTapStart = start
                                }
                            }
                            break
                        }
                    }
                }
            })
            .pointerInput(Unit) {
                var lastMoveAt = 0L
                var pendingMove: Offset? = null
                val mouseDown = BooleanArray(3)
                awaitPointerEventScope {
                    while (true) {
                        // Aralık dolmadan gelen hareket bekletilir; fare durursa son konum yine de gider.
                        val waitingMove = pendingMove
                        val event = if (waitingMove == null) {
                            awaitPointerEvent()
                        } else {
                            withTimeoutOrNull(MOUSE_MOVE_INTERVAL_MS) { awaitPointerEvent() }
                        }
                        if (event == null) {
                            pendingMove = null
                            waitingMove?.let { at -> normalize(at)?.let { send(PointerAction.MOVE, it) } }
                            continue
                        }
                        val change = event.changes.firstOrNull() ?: continue
                        // Diğer olaylar kendi konumunu taşır: bekleyen hareket onlardan sonra gitmemeli.
                        pendingMove = null
                        if (desktopMouse && (event.type == PointerEventType.Press || event.type == PointerEventType.Release)) {
                            // Hangi düğmelerin basılı olduğu değişti: yeni basılanlar DOWN, bırakılanlar UP olarak gider.
                            val now = listOf(
                                event.buttons.isPrimaryPressed,
                                event.buttons.isSecondaryPressed,
                                event.buttons.isTertiaryPressed,
                            )
                            val kinds = listOf(PointerButton.LEFT, PointerButton.RIGHT, PointerButton.MIDDLE)
                            val at = normalize(change.position)
                            for (i in 0..2) {
                                if (now[i] == mouseDown[i]) continue
                                mouseDown[i] = now[i]
                                if (now[i]) {
                                    if (at != null) send(PointerAction.DOWN, at, kinds[i])
                                } else {
                                    send(PointerAction.UP, at ?: lastPosition, kinds[i])
                                }
                            }
                            continue
                        }
                        when (event.type) {
                            PointerEventType.Scroll -> normalize(change.position)?.let {
                                send(PointerAction.SCROLL, it, scrollY = change.scrollDelta.y)
                            }
                            PointerEventType.Move -> {
                                val interval = if (change.type == PointerType.Mouse) MOUSE_MOVE_INTERVAL_MS else TOUCH_MOVE_INTERVAL_MS
                                if (change.uptimeMillis - lastMoveAt >= interval) {
                                    lastMoveAt = change.uptimeMillis
                                    normalize(change.position)?.let { send(PointerAction.MOVE, it) }
                                } else if (change.type == PointerType.Mouse) {
                                    pendingMove = change.position
                                }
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
    val sticky = remember { StickyModifiers() }
    val latestOnText by rememberUpdatedState(onText)
    val latestOnKey by rememberUpdatedState(onKey)
    val latestOnShortcut by rememberUpdatedState(onShortcut)
    val stickyKey: (SpecialKey) -> Unit = { sticky.sendKey(it, latestOnKey, latestOnShortcut) }
    val stickyText: (String) -> Unit = { sticky.sendText(it, latestOnText, latestOnShortcut) }
    // Uzak ekrana fiziksel klavye: ekran odaktayken Ctrl/Alt/Cmd kısayolları ve yazılar host'a gider.
    val screenFocus = remember { FocusRequester() }
    val latestKeyboardOpen by rememberUpdatedState(keyboardOpen)
    LaunchedEffect(control, keyboardOpen) {
        if (control && !keyboardOpen) runCatching { screenFocus.requestFocus() }
    }
    val latestOnKeyHold by rememberUpdatedState(onKeyHold)
    val heldKeys = remember(session) { if (session.heldKeys) HeldKeys { latestOnKeyHold(it) } else null }
    // Pencereden çıkılınca bırakma olayı buraya gelmez: tuş host'ta basılı kalmasın.
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused, heldKeys) { if (!windowFocused) heldKeys?.releaseAll() }
    val keyCapture = if (control) {
        Modifier
            .focusRequester(screenFocus)
            .onFocusChanged { if (!it.isFocused) heldKeys?.releaseAll() }
            .onPreviewKeyEvent { it.forward(heldKeys, onShortcut = { s -> latestOnShortcut(s) }, onText = { t -> latestOnText(t) }) }
            .focusable()
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (!latestKeyboardOpen) runCatching { screenFocus.requestFocus() }
                }
            }
    } else {
        Modifier
    }

    // Uzak görüntü, sistem çubukları ve kamera çentiği (cutout) dışındaki güvenli alana yerleşir: çentik görüntünün
    // üstünü örtmesin. Dokunma koordinatları da aynı kutudan hesaplandığı için tıklamalar görüntüyle hizalı kalır.
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .onSizeChanged { boxSize = it },
            contentAlignment = Alignment.Center,
        ) {
            if (videoSize != null) {
                // SurfaceViewRenderer, kendi boyutu görüntünün en-boy oranına uymazsa görüntüyü KIRPARAK doldurur (üst/alt ya da
                // yanlar kaybolur). "Tam sığdır" için yüzeyi görüntünün oranında, kutunun içinde ortalı boyutlandırıyoruz.
                val density = LocalDensity.current
                val surfaceModifier = if (fillScreen || boxSize.width == 0 || boxSize.height == 0) {
                    Modifier.fillMaxSize()
                } else {
                    val fit = fitScale(boxSize.width.toFloat(), boxSize.height.toFloat(), videoSize.width, videoSize.height, fill = false)
                    with(density) { Modifier.size((videoSize.width * fit).toDp(), (videoSize.height * fit).toDp()) }
                }
                RemoteVideoSurface(surfaceModifier, fill = fillScreen)
            } else if (frameSize != null) {
                // Pencere akıştan küçükse (küçültme) mipmap'li süzme metni okunur tutar, bilinear ise tırtıklandırır;
                // büyütürken kübik süzme daha keskindir.
                Canvas(modifier = Modifier.fillMaxSize().clipToBounds().semantics { contentDescription = "Uzak ekran" }) {
                    val image = frame.value ?: return@Canvas
                    val shrinking = size.width < image.width || size.height < image.height
                    val scale = fitScale(size.width, size.height, image.width, image.height, fillScreen)
                    val drawn = IntSize((image.width * scale).roundToInt(), (image.height * scale).roundToInt())
                    drawImage(
                        image,
                        dstOffset = IntOffset(((size.width - drawn.width) / 2f).roundToInt(), ((size.height - drawn.height) / 2f).roundToInt()),
                        dstSize = drawn,
                        filterQuality = if (shrinking) FilterQuality.Medium else FilterQuality.High,
                    )
                }
            } else {
                Text("Ekran bekleniyor…", style = MaterialTheme.typography.bodyMedium, color = Color.White)
            }

            // Dokunma/fare yakalama katmanı: yerel video yüzeyinin (SurfaceView) üstünde, araç çubuğunun altında.
            Box(modifier = Modifier.matchParentSize().then(keyCapture).then(gestures))

            Surface(
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
            ) {
                // Dar ekranda (dik telefon) düğmeler sıkışıp kaybolmasın diye alt satıra geçer.
                FlowRow(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    if (toolbarOpen) {
                        StreamInfoText(session, streamInfo, hostNotice)
                        if (control) {
                            KeyButton("▲") { send(PointerAction.SCROLL, lastPosition, scrollY = -3f) }
                            KeyButton("▼") { send(PointerAction.SCROLL, lastPosition, scrollY = 3f) }
                            KeyButton(if (keyboardOpen) "Klavye ✕" else "Klavye") { keyboardOpen = !keyboardOpen }
                        }
                        if (session.liveQuality) {
                            QualityButton(onClosed = { if (control && !keyboardOpen) runCatching { screenFocus.requestFocus() } })
                        }
                        Button(
                            onClick = onDisconnect,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        ) { Text("Kes") }
                    }
                    SpeakerButton(muted = audioMuted, available = audioAvailable, onClick = onToggleAudio)
                    if (PlatformUi.supportsWindowFullscreen) {
                        val windowFullscreen by PlatformUi.windowFullscreen.collectAsState()
                        TextButton(
                            onClick = { PlatformUi.windowFullscreen.value = !windowFullscreen },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) { Text(if (windowFullscreen) "Pencere (F11)" else "Tam ekran (F11)") }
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
                RemoteTextInput(onText = stickyText, onKey = stickyKey, modifier = Modifier.fillMaxWidth())
                ShortcutBar(sticky, session.peer.platform, onShortcut)
                ScrollingRow {
                    KeyButton("⌫") { stickyKey(SpecialKey.BACKSPACE) }
                    KeyButton("⏎") { stickyKey(SpecialKey.ENTER) }
                    KeyButton("Tab") { stickyKey(SpecialKey.TAB) }
                    KeyButton("Esc") { stickyKey(SpecialKey.ESCAPE) }
                    KeyButton("←") { stickyKey(SpecialKey.LEFT) }
                    KeyButton("↑") { stickyKey(SpecialKey.UP) }
                    KeyButton("↓") { stickyKey(SpecialKey.DOWN) }
                    KeyButton("→") { stickyKey(SpecialKey.RIGHT) }
                    KeyButton("Del") { stickyKey(SpecialKey.DELETE) }
                    KeyButton("Home") { stickyKey(SpecialKey.HOME) }
                    KeyButton("End") { stickyKey(SpecialKey.END) }
                    KeyButton("PgUp") { stickyKey(SpecialKey.PAGE_UP) }
                    KeyButton("PgDn") { stickyKey(SpecialKey.PAGE_DOWN) }
                }
            }
        }
    }
}

/** Görüntü kalitesi menüsü; seçim kaydedilir ve açık oturuma hemen uygulanır. [onClosed]: menü odağı geri verdi. */
@Composable
private fun QualityButton(onClosed: () -> Unit) {
    val quality by AppSettings.streamQuality.collectAsState()
    var open by remember { mutableStateOf(false) }
    fun close() {
        open = false
        onClosed()
    }
    Box {
        KeyButton("Kalite: ${quality.label}") { open = true }
        DropdownMenu(expanded = open, onDismissRequest = ::close) {
            StreamQuality.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text("${option.label} (en çok ${option.maxMbps} Mbps)") },
                    trailingIcon = { if (option == quality) Text("✓") },
                    onClick = {
                        AppSettings.setStreamQuality(option)
                        close()
                    },
                )
            }
        }
    }
}

/** Ayrı bileşen: metin her karede değişse bile yalnızca burası yeniden oluşturulur. */
@Composable
private fun StreamInfoText(session: ActiveSession, streamInfo: State<String>, hostNotice: String?) {
    val details = listOfNotNull(streamInfo.value.takeIf { it.isNotBlank() }, hostNotice).joinToString("\n")
    Text(
        "${session.peer.name} • ${session.mode.label}\n$details",
        style = MaterialTheme.typography.labelSmall,
        modifier = Modifier.padding(start = 4.dp),
    )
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

/** Sağ üstteki hoparlör simgesi: ses açık / kapalı. Karşıdan ses gelmiyorsa soluk görünür (yine de tercih kaydedilir). */
@Composable
private fun SpeakerButton(muted: Boolean, available: Boolean, onClick: () -> Unit) {
    val base = MaterialTheme.colorScheme.onSurface
    val color = if (available) base else base.copy(alpha = 0.4f)
    val label = if (muted) "Sesi aç" else "Sesi kapat"
    IconButton(onClick = onClick, modifier = Modifier.size(36.dp).semantics { contentDescription = label }) {
        Canvas(modifier = Modifier.size(22.dp)) {
            val w = size.width
            val h = size.height
            val stroke = 1.8.dp.toPx()
            // Hoparlör gövdesi
            val body = Path().apply {
                moveTo(w * 0.08f, h * 0.38f)
                lineTo(w * 0.28f, h * 0.38f)
                lineTo(w * 0.50f, h * 0.18f)
                lineTo(w * 0.50f, h * 0.82f)
                lineTo(w * 0.28f, h * 0.62f)
                lineTo(w * 0.08f, h * 0.62f)
                close()
            }
            drawPath(body, color)
            if (muted) {
                // Çarpı
                drawLine(color, Offset(w * 0.64f, h * 0.36f), Offset(w * 0.92f, h * 0.64f), strokeWidth = stroke, cap = StrokeCap.Round)
                drawLine(color, Offset(w * 0.92f, h * 0.36f), Offset(w * 0.64f, h * 0.64f), strokeWidth = stroke, cap = StrokeCap.Round)
            } else {
                // Ses dalgaları
                drawArc(
                    color = color,
                    startAngle = -45f,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = Offset(w * 0.36f, h * 0.30f),
                    size = Size(w * 0.36f, h * 0.40f),
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
                drawArc(
                    color = color,
                    startAngle = -50f,
                    sweepAngle = 100f,
                    useCenter = false,
                    topLeft = Offset(w * 0.28f, h * 0.14f),
                    size = Size(w * 0.60f, h * 0.72f),
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }
        }
    }
}

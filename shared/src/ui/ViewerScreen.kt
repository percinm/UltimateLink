package org.percin.ultimatelink.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.percin.ultimatelink.*
import org.percin.ultimatelink.protocol.*
import kotlin.math.roundToInt

private val VIEWER_KEYS = listOf(
    "⌫" to SpecialKey.BACKSPACE,
    "⏎" to SpecialKey.ENTER,
    "Tab" to SpecialKey.TAB,
    "Esc" to SpecialKey.ESCAPE,
    "←" to SpecialKey.LEFT,
    "↑" to SpecialKey.UP,
    "↓" to SpecialKey.DOWN,
    "→" to SpecialKey.RIGHT,
    "Del" to SpecialKey.DELETE,
    "Home" to SpecialKey.HOME,
    "End" to SpecialKey.END,
    "PgUp" to SpecialKey.PAGE_UP,
    "PgDn" to SpecialKey.PAGE_DOWN,
)

/** İzleme ve Kontrol: uzak görüntü tüm ekranı kaplar, kontroller üstte yüzen (gizlenebilir) çubuktadır. */
@Composable
internal fun ViewerScreen(session: ActiveSession, controller: AppController) {
    val control = session.mode == SessionMode.CONTROL
    val fillScreen by AppSettings.fillScreen.collectAsState()
    val videoSize by controller.videoSize.collectAsState()
    // Kare burada okunmaz: yalnızca boyutu değişince yeniden oluşturulur, kendisi çizim aşamasında okunur.
    val frame = controller.frame.collectAsState()
    val frameSize by rememberFrameSize(frame)
    val pointer = remember(controller) { RemotePointer(controller::sendPointer) }
    SideEffect {
        // Yerel video yüzeyi çiziliyorsa (WebRTC, Android) onun boyutu; değilse bitmap kare.
        pointer.source = videoSize ?: frameSize
        pointer.fill = fillScreen
    }
    DisposableEffect(Unit) {
        PlatformUi.setFullscreen(true)
        onDispose { PlatformUi.setFullscreen(false) }
    }

    var keyboardOpen by remember { mutableStateOf(false) }
    val sticky = remember { StickyModifiers() }
    val screenFocus = remember { FocusRequester() }
    fun focusScreen() {
        if (control && !keyboardOpen) runCatching { screenFocus.requestFocus() }
    }
    LaunchedEffect(control, keyboardOpen) { focusScreen() }
    val input = if (control) {
        // Masaüstünde gerçek fare vardır; dokunma hareketleri yalnızca dokunmatik cihazlar için.
        val mouse = PlatformUi.supportsWindowFullscreen
        Modifier.remoteKeyboard(session, controller, screenFocus, ::focusScreen)
            .then(if (mouse) Modifier else Modifier.touchAsMouse(pointer))
            .mouseEvents(pointer, buttons = mouse)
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
                .onSizeChanged { pointer.box = it },
            contentAlignment = Alignment.Center,
        ) {
            val video = videoSize
            when {
                video != null -> NativeVideo(video, pointer.box, fillScreen)
                frameSize != null -> FrameImage(frame, controller.frame, fillScreen)
                else -> Text("Ekran bekleniyor…", style = MaterialTheme.typography.bodyMedium, color = Color.White)
            }
            // Dokunma/fare yakalama katmanı: yerel video yüzeyinin (SurfaceView) üstünde, araç çubuğunun altında.
            Box(modifier = Modifier.matchParentSize().then(input))
            ViewerToolbar(
                session,
                controller,
                keyboardOpen = keyboardOpen,
                onToggleKeyboard = { keyboardOpen = !keyboardOpen },
                onScroll = pointer::scroll,
                onMenuClosed = ::focusScreen,
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
            )
        }
        if (control && keyboardOpen) KeyboardPanel(session, controller, sticky)
    }
}

/**
 * Uzak ekrana fiziksel klavye: ekran odaktayken kısayollar ve yazılar host'a gider. Ekrana dokununca [focusScreen] ile
 * odak geri alınır.
 */
@Composable
internal fun Modifier.remoteKeyboard(
    session: ActiveSession,
    controller: AppController,
    focus: FocusRequester,
    focusScreen: () -> Unit,
): Modifier {
    val latestFocusScreen by rememberUpdatedState(focusScreen)
    val heldKeys = remember(session) { if (session.heldKeys) HeldKeys(controller::sendKeyHold) else null }
    val ctrlIsCmd = session.peer.platform == DevicePlatform.MACOS && controller.self.platform != DevicePlatform.MACOS
    // Pencereden çıkılınca bırakma olayı buraya gelmez: tuş host'ta basılı kalmasın.
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused, heldKeys) { if (!windowFocused) heldKeys?.releaseAll() }
    return this
        .focusRequester(focus)
        .onFocusChanged { if (!it.isFocused) heldKeys?.releaseAll() }
        .onPreviewKeyEvent { it.forward(heldKeys, ctrlIsCmd, onShortcut = controller::sendShortcut, onText = controller::sendText) }
        .focusable()
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                latestFocusScreen()
            }
        }
}

/**
 * Yerel video yüzeyi (Android). SurfaceViewRenderer, kendi boyutu görüntünün en-boy oranına uymazsa görüntüyü KIRPARAK
 * doldurur; "Tam sığdır" için yüzey görüntünün oranında boyutlandırılır, kutu ortalar.
 */
@Composable
private fun NativeVideo(video: IntSize, box: IntSize, fill: Boolean) {
    val size = if (fill || box.width == 0 || box.height == 0) {
        Modifier.fillMaxSize()
    } else {
        val scale = fitScale(box.width.toFloat(), box.height.toFloat(), video.width, video.height, fill = false)
        with(LocalDensity.current) { Modifier.size((video.width * scale).toDp(), (video.height * scale).toDp()) }
    }
    RemoteVideoSurface(size, fill = fill)
}

/** Karenin yalnızca boyutu: her yeni karede değil, boyut değişince yeniden oluşturma tetikler. */
@Composable
internal fun rememberFrameSize(frame: State<ScreenFrame?>): State<IntSize?> =
    remember(frame) { derivedStateOf { frame.value?.let { IntSize(it.width, it.height) } } }

/**
 * Bitmap kare. [frame] yalnızca çizimde okunur: yeni kare yeniden oluşturma tetiklemez, yalnızca yeniden çizdirir.
 * Çizilen her zaman [latest]'in son karesidir; [frame] ondan geride kalmış olabilir ve eski karenin belleği bırakılmıştır.
 */
@Composable
internal fun FrameImage(frame: State<ScreenFrame?>, latest: StateFlow<ScreenFrame?>, fill: Boolean) {
    Canvas(modifier = Modifier.fillMaxSize().clipToBounds().semantics { contentDescription = "Uzak ekran" }) {
        if (frame.value == null) return@Canvas
        videoFrameLock { latest.value?.let { drawScreen(it, fill) } }
    }
}

private fun DrawScope.drawScreen(frame: ScreenFrame, fill: Boolean) {
    // Pencere akıştan küçükse (küçültme) mipmap'li süzme metni okunur tutar, bilinear ise tırtıklandırır;
    // büyütürken kübik süzme daha keskindir.
    val shrinking = size.width < frame.width || size.height < frame.height
    val scale = fitScale(size.width, size.height, frame.width, frame.height, fill)
    val drawn = IntSize((frame.width * scale).roundToInt(), (frame.height * scale).roundToInt())
    drawImage(
        frame.image,
        dstOffset = IntOffset(((size.width - drawn.width) / 2f).roundToInt(), ((size.height - drawn.height) / 2f).roundToInt()),
        dstSize = drawn,
        filterQuality = if (shrinking) FilterQuality.Medium else FilterQuality.High,
    )
}

@Composable
private fun ViewerToolbar(
    session: ActiveSession,
    controller: AppController,
    keyboardOpen: Boolean,
    onToggleKeyboard: () -> Unit,
    onScroll: (Float) -> Unit,
    onMenuClosed: () -> Unit,
    modifier: Modifier,
) {
    var open by remember { mutableStateOf(true) }
    val audioAvailable by controller.audioAvailable.collectAsState()
    val audioMuted by controller.audioMuted.collectAsState()
    ToolbarSurface(modifier) {
        // Dar ekranda (dik telefon) düğmeler sıkışıp kaybolmasın diye alt satıra geçer.
        FlowRow(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (open) {
                StreamInfoText(session, controller)
                if (session.mode == SessionMode.CONTROL) {
                    KeyButton("▲") { onScroll(-3f) }
                    KeyButton("▼") { onScroll(3f) }
                    KeyButton(if (keyboardOpen) "Klavye ✕" else "Klavye", onToggleKeyboard)
                }
                ScreenButton(controller, onMenuClosed)
                if (session.liveQuality) QualityButton(onMenuClosed)
                if (session.liveLatency) LowLatencyChip(onMenuClosed)
                Button(
                    onClick = controller::disconnect,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                ) { Text("Kes") }
            }
            SpeakerButton(muted = audioMuted, available = audioAvailable, onClick = { controller.setAudioMuted(!audioMuted) })
            if (PlatformUi.supportsWindowFullscreen) FullscreenButton(PlatformUi.windowFullscreen)
            ToolbarTextButton(if (open) "▴" else "☰") { open = !open }
        }
    }
}

/** Masaüstü: [fullscreen] hangi pencereninse onu tam ekran yapar ya da geri döndürür. */
@Composable
internal fun FullscreenButton(fullscreen: MutableStateFlow<Boolean>, onChanged: () -> Unit = {}) {
    val active by fullscreen.collectAsState()
    ToolbarTextButton(if (active) "Pencere (F11)" else "Tam ekran (F11)") {
        fullscreen.value = !active
        onChanged()
    }
}

/** Uzak görüntünün üstünde duran yarı saydam çubuk. */
@Composable
internal fun ToolbarSurface(modifier: Modifier, content: @Composable () -> Unit) = Surface(
    modifier = modifier,
    shape = RoundedCornerShape(24.dp),
    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
    content = content,
)

@Composable
internal fun ToolbarTextButton(label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) { Text(label) }
}

/** Ekran klavyesi paneli: yazı alanı, düzenleyici tuşlar ve özel tuşlar. */
@Composable
private fun KeyboardPanel(session: ActiveSession, controller: AppController, sticky: StickyModifiers) {
    val sendKey: (SpecialKey) -> Unit = { sticky.sendKey(it, controller::sendKey, controller::sendShortcut) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .imePadding()
            .padding(8.dp)
            .wrapContentWidth()
            .widthIn(max = CONTENT_MAX_WIDTH),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        RemoteTextInput(
            onText = { sticky.sendText(it, controller::sendText, controller::sendShortcut) },
            onKey = sendKey,
            modifier = Modifier.fillMaxWidth(),
        )
        ShortcutBar(sticky, session.peer.platform, controller::sendShortcut)
        ScrollingRow {
            VIEWER_KEYS.forEach { (label, key) -> KeyButton(label) { sendKey(key) } }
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

/** Host'ta birden çok ekran varsa hangisinin görüneceği: tek tek ya da hepsi bir arada. Liste ekran sayısıyla uzar. */
@Composable
private fun ScreenButton(controller: AppController, onClosed: () -> Unit) {
    val state by controller.screens.collectAsState()
    val screens = state?.screens.orEmpty()
    if (screens.size < 2) return
    val selected = state?.selected
    val hidden by controller.separateScreens.collectAsState()
    var open by remember { mutableStateOf(false) }
    fun close() {
        open = false
        onClosed()
    }
    Box {
        val number = screens.indexOfFirst { it.id == selected } + 1
        KeyButton("Ekran: ${if (number > 0) number.toString() else "Hepsi"}") { open = true }
        DropdownMenu(expanded = open, onDismissRequest = ::close) {
            (screens.map { it.id } + ScreenInfo.ALL).forEachIndexed { index, id ->
                DropdownMenuItem(
                    text = { Text(screens.getOrNull(index)?.let { screenLabel(index + 1, it) } ?: "Hepsi") },
                    trailingIcon = { if (id == selected) Text("✓") },
                    onClick = {
                        controller.selectScreen(id)
                        close()
                    },
                )
            }
            if (PlatformUi.supportsScreenWindows && state?.separate == true) {
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text("Ayrı pencereler") },
                    trailingIcon = { if (hidden?.isEmpty() == true) Text("✓") },
                    onClick = {
                        controller.toggleSeparateScreens()
                        close()
                    },
                )
            }
        }
    }
}

internal fun screenLabel(number: Int, screen: ScreenInfo): String =
    "$number: ${screen.width}×${screen.height}" +
        (if (screen.height > screen.width) ", dikey" else "") + (if (screen.primary) " (ana ekran)" else "")

/** Düşük gecikme anahtarı: tıklama ve yazı hemen, görüntü sonraki bağlantıda hızlanır. */
@Composable
private fun LowLatencyChip(onChanged: () -> Unit) {
    val enabled by AppSettings.lowLatency.collectAsState()
    FilterChip(
        selected = enabled,
        onClick = {
            AppSettings.setLowLatency(!enabled)
            onChanged()
        },
        label = { Text(if (enabled) "Düşük gecikme: açık" else "Düşük gecikme: kapalı") },
    )
}

/** Ayrı bileşen: metin her karede değişse bile yalnızca burası yeniden oluşturulur. */
@Composable
private fun StreamInfoText(session: ActiveSession, controller: AppController) {
    val streamInfo by controller.streamInfo.collectAsState()
    val hostNotice by controller.hostNotice.collectAsState()
    val details = listOfNotNull(streamInfo.takeIf { it.isNotBlank() }, hostNotice).joinToString("\n")
    Text(
        "${session.peer.name} • ${session.mode.label}\n$details",
        style = MaterialTheme.typography.labelSmall,
        modifier = Modifier.padding(start = 4.dp),
    )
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

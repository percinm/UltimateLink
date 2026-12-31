package org.percin.ultimatelink

import androidx.compose.runtime.*
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.Alignment
import androidx.compose.ui.window.*
import javax.imageio.ImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.percin.ultimatelink.ui.INCOMING_POPUP_SIZE
import org.percin.ultimatelink.ui.IncomingRequestPopup

/** Sistem tepsisi simgesi: koyu zemin üzerinde açık halka. Dosya gerektirmez. */
private object TrayIcon : Painter() {
    override val intrinsicSize: Size = Size(64f, 64f)

    override fun DrawScope.onDraw() {
        val w = size.width
        drawCircle(Color(0xFF0F5C6E), radius = w / 2f, center = Offset(w / 2f, size.height / 2f))
        drawCircle(
            Color.White,
            radius = w * 0.26f,
            center = Offset(w / 2f, size.height / 2f),
            style = Stroke(width = w * 0.1f),
        )
    }
}

fun main() = application {
    // macOS: izin ayarlarını uygulama içinden açma ve deneme kancaları (diğer sistemlerde etkisiz).
    MacPermissions.install()
    HostPointer.install()
    JvmClipboard.install()
    KeepAwake.install()
    WakeOnLanCheck.install()
    HostAudio.install()

    // Uygulama simgesi: pencere ve Dock/görev çubuğu. Dosya bulunamazsa varsayılan simge kalır.
    val appIcon = remember {
        runCatching {
            val stream = Thread.currentThread().contextClassLoader.getResourceAsStream("icon.png") ?: error("icon.png yok")
            val image = stream.use { ImageIO.read(it) }
            BitmapPainter(image.toComposeImageBitmap())
        }.getOrNull()
    }
    LaunchedEffect(Unit) {
        // Dosya okuma ve AWT çağrıları engelleyicidir: arayüz/eşyordam iş parçacığını tutmasın.
        withContext(Dispatchers.IO) {
        runCatching {
            if (java.awt.Taskbar.isTaskbarSupported()) {
                val taskbar = java.awt.Taskbar.getTaskbar()
                if (taskbar.isSupported(java.awt.Taskbar.Feature.ICON_IMAGE)) {
                    val image = ImageIO.read(Thread.currentThread().contextClassLoader.getResourceAsStream("icon.png"))
                    taskbar.iconImage = image
                }
            }
        }
        }
    }

    // İstek penceresi ana pencere gizliyken de çalışsın diye denetleyici burada da tutulur.
    val controller = remember { AppRuntime.acquire() }
    DisposableEffect(controller) { onDispose { AppRuntime.release() } }

    // Pencere kapanınca uygulama çıkmaz, tepsiye iner: keşif ve sunucu çalışmaya devam eder, böylece
    // bu cihaz uzaktan kontrol edilebilir kalır. Tepsi desteklenmiyorsa (bazı Linux masaüstleri) eskisi gibi çıkılır.
    val trayAvailable = remember { isTraySupported }
    var visible by remember { mutableStateOf(true) }

    if (trayAvailable) {
        Tray(
            icon = TrayIcon,
            tooltip = "UltimateLink",
            onAction = { visible = true },
            menu = {
                Item("UltimateLink'i göster", onClick = { visible = true })
                Separator()
                Item("Çık (bu cihaz artık bulunamaz)", onClick = ::exitApplication)
            },
        )
    }

    // Mac: Dock simgesinin sağ tık menüsü. Pencereyle birlikte simge de gizlenir; menü çubuğundan açılınca geri gelir.
    if (trayAvailable) {
        LaunchedEffect(Unit) {
            MacDock.addMenuItem("Arka planda çalıştır") {
                visible = false
                MacDock.setIconVisible(false)
            }
        }
        LaunchedEffect(visible) { if (visible) MacDock.setIconVisible(true) }
    }

    // Pencere tam ekranı: izleme ekranındaki düğme, F11 ya da işletim sisteminin kendi düğmesiyle değişir.
    PlatformUi.supportsWindowFullscreen = true
    val windowState = rememberWindowState()
    LaunchedEffect(Unit) {
        // Tam ekrandan çıkınca pencere önceki haline (ör. ekranı kaplamış) döner.
        var before = WindowPlacement.Floating
        PlatformUi.windowFullscreen.collect { wanted ->
            val current = windowState.placement
            if (wanted == (current == WindowPlacement.Fullscreen)) return@collect
            if (wanted) before = current
            windowState.placement = if (wanted) WindowPlacement.Fullscreen else before
        }
    }
    LaunchedEffect(Unit) {
        snapshotFlow { windowState.placement }.collect { PlatformUi.windowFullscreen.value = it == WindowPlacement.Fullscreen }
    }

    // Ana pencere önde değilken gelen istek küçük pencerede gösterilir; öndeyse içindeki pencerede.
    var mainWindow by remember { mutableStateOf<java.awt.Window?>(null) }
    var popup by remember { mutableStateOf<IncomingRequest?>(null) }
    LaunchedEffect(controller) {
        controller.incoming.collect { request -> popup = request?.takeIf { mainWindow?.isFocused != true } }
    }
    popup?.let { request -> RequestWindow(request, onReject = { controller.reject(request) }) }

    Window(
        visible = visible,
        onCloseRequest = { if (trayAvailable) visible = false else exitApplication() },
        title = "UltimateLink",
        icon = appIcon,
        state = windowState,
        onPreviewKeyEvent = { event ->
            if (event.type != KeyEventType.KeyDown) {
                false
            } else if (event.key == Key.F11) {
                PlatformUi.windowFullscreen.value = !PlatformUi.windowFullscreen.value
                true
            } else if (event.key == Key.Escape && PlatformUi.windowFullscreen.value) {
                PlatformUi.windowFullscreen.value = false
                true
            } else {
                false
            }
        },
    ) {
        LaunchedEffect(window) { mainWindow = window }
        App(showIncoming = popup == null)
    }
}

/** Ekranın sağ altında, her şeyin üstünde duran istek penceresi. Odak almaz: o sırada yazılanlar yarıda kesilmez. */
@Composable
private fun RequestWindow(request: IncomingRequest, onReject: () -> Unit) {
    DialogWindow(
        onCloseRequest = onReject,
        state = rememberDialogState(position = WindowPosition(Alignment.BottomEnd), size = INCOMING_POPUP_SIZE),
        title = "Bağlantı isteği",
        undecorated = true,
        resizable = false,
        focusable = false,
        alwaysOnTop = true,
    ) {
        AppTheme { IncomingRequestPopup(request, onReject) }
    }
}

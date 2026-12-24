package org.percin.ultimatelink

import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.res.loadImageBitmap
import androidx.compose.ui.res.useResource
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.Notification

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
    KeepAwake.install()
    WakeOnLanCheck.install()

    // Uygulama simgesi: pencere ve Dock/görev çubuğu. Dosya bulunamazsa varsayılan simge kalır.
    val appIcon = remember {
        runCatching { BitmapPainter(useResource("icon.png", ::loadImageBitmap)) }.getOrNull()
    }
    LaunchedEffect(Unit) {
        runCatching {
            if (java.awt.Taskbar.isTaskbarSupported()) {
                val taskbar = java.awt.Taskbar.getTaskbar()
                if (taskbar.isSupported(java.awt.Taskbar.Feature.ICON_IMAGE)) {
                    val image = javax.imageio.ImageIO.read(Thread.currentThread().contextClassLoader.getResourceAsStream("icon.png"))
                    taskbar.iconImage = image
                }
            }
        }
    }

    // Pencere kapanınca uygulama çıkmaz, tepsiye iner: keşif ve sunucu çalışmaya devam eder, böylece
    // bu cihaz uzaktan kontrol edilebilir kalır. Tepsi desteklenmiyorsa (bazı Linux masaüstleri) eskisi gibi çıkılır.
    val trayAvailable = remember { isTraySupported }
    var visible by remember { mutableStateOf(true) }
    val trayState = rememberTrayState()

    if (trayAvailable) {
        Tray(
            icon = TrayIcon,
            state = trayState,
            tooltip = "UltimateLink",
            onAction = { visible = true },
            menu = {
                Item("UltimateLink'i göster", onClick = { visible = true })
                Separator()
                Item("Çık (bu cihaz artık bulunamaz)", onClick = ::exitApplication)
            },
        )
    }

    Window(
        visible = visible,
        onCloseRequest = { if (trayAvailable) visible = false else exitApplication() },
        title = "UltimateLink",
        icon = appIcon,
    ) {
        App(
            onIncomingRequest = {
                // Pencere gizliyken gelen bağlantı isteği onay/PIN penceresi göremez; pencereyi öne getir.
                if (!visible) {
                    visible = true
                    trayState.sendNotification(Notification("UltimateLink", "Bir cihaz bağlanmak istiyor"))
                }
                window.toFront()
            },
        )
    }
}

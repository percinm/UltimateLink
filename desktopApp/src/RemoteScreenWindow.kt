package org.percin.ultimatelink

import androidx.compose.runtime.*
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.flow.MutableStateFlow
import org.percin.ultimatelink.protocol.ScreenInfo
import org.percin.ultimatelink.ui.ScreenWindowContent
import org.percin.ultimatelink.ui.screenWindowTitle

/** Karşıdaki ekranlardan birinin kendi penceresi; ana pencere gibi F11 ile tam ekran olur. */
@Composable
internal fun RemoteScreenWindow(screen: ScreenWindow, controller: AppController, icon: Painter?) {
    val list by controller.screens.collectAsState()
    val session by controller.session.collectAsState()
    val fullscreen = remember { MutableStateFlow(false) }
    val state = rememberWindowState(size = remember { windowSizeFor(list?.screens?.firstOrNull { it.id == screen.id }) })
    var window by remember { mutableStateOf<ComposeWindow?>(null) }
    FullscreenSync(state, fullscreen) { window?.placement }
    Window(
        onCloseRequest = { controller.closeScreenWindow(screen) },
        title = listOfNotNull(screenWindowTitle(list, screen.id), session?.peer?.name).joinToString(" • "),
        icon = icon,
        state = state,
        onPreviewKeyEvent = { it.changeFullscreen(fullscreen) },
    ) {
        LaunchedEffect(Unit) { window = this@Window.window }
        AppTheme { ScreenWindowContent(screen, controller, fullscreen) }
    }
}

/** Uzak ekranın oranında, bu ekranın dörtte üçüne sığan pencere. */
private fun windowSizeFor(screen: ScreenInfo?): DpSize {
    if (screen == null || screen.width <= 0 || screen.height <= 0) return DpSize(960.dp, 540.dp)
    val own = java.awt.Toolkit.getDefaultToolkit().screenSize
    val scale = minOf(own.width * 0.75f / screen.width, own.height * 0.75f / screen.height, 1f)
    return DpSize((screen.width * scale).dp, (screen.height * scale).dp)
}

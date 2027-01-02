package org.percin.ultimatelink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import org.percin.ultimatelink.*
import org.percin.ultimatelink.protocol.ScreenListEvent
import org.percin.ultimatelink.protocol.SessionMode

/** Ayrı pencerenin başlığı, ör. "Ekran 2: 1080×1920, dikey". */
fun screenWindowTitle(list: ScreenListEvent?, id: String): String {
    val screens = list?.screens.orEmpty()
    val index = screens.indexOfFirst { it.id == id }
    return if (index < 0) "Ekran" else "Ekran ${screenLabel(index + 1, screens[index])}"
}

/** Ayrı penceredeki uzak ekran (masaüstü). Fare bu ekrana, klavye odaktaki pencereden host'a gider. [fullscreen]: bu pencere tam ekran mı. */
@Composable
fun ScreenWindowContent(window: ScreenWindow, controller: AppController, fullscreen: MutableStateFlow<Boolean>) {
    val session = controller.session.collectAsState().value ?: return
    val fillScreen by AppSettings.fillScreen.collectAsState()
    val frame = window.frame.collectAsState()
    val frameSize by rememberFrameSize(frame)
    val pointer = remember(window) { RemotePointer { controller.sendPointer(it.copy(screen = window.id)) } }
    SideEffect {
        pointer.source = frameSize
        pointer.fill = fillScreen
    }
    val focus = remember { FocusRequester() }
    fun focusScreen() {
        runCatching { focus.requestFocus() }
    }
    val input = if (session.mode == SessionMode.CONTROL) {
        LaunchedEffect(Unit) { focusScreen() }
        Modifier.remoteKeyboard(session, controller, focus, ::focusScreen).mouseEvents(pointer, buttons = true)
    } else {
        Modifier
    }
    Box(Modifier.fillMaxSize().background(Color.Black).onSizeChanged { pointer.box = it }, contentAlignment = Alignment.Center) {
        if (frameSize != null) {
            FrameImage(frame, window.frame, fillScreen)
        } else {
            Text("Ekran bekleniyor…", style = MaterialTheme.typography.bodyMedium, color = Color.White)
        }
        Box(Modifier.matchParentSize().then(input))
        ScreenWindowToolbar(fullscreen, onUsed = ::focusScreen, Modifier.align(Alignment.TopEnd).padding(8.dp))
    }
}

/** Uzak ekranın köşesini örtmesin diye ana penceredeki gibi küçültülebilir. [onUsed]: klavye odağı uzak ekrana dönsün. */
@Composable
private fun ScreenWindowToolbar(fullscreen: MutableStateFlow<Boolean>, onUsed: () -> Unit, modifier: Modifier) {
    var open by remember { mutableStateOf(true) }
    ToolbarSurface(modifier) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (open) FullscreenButton(fullscreen, onUsed)
            ToolbarTextButton(if (open) "▴" else "☰") {
                open = !open
                onUsed()
            }
        }
    }
}

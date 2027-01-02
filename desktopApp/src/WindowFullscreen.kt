package org.percin.ultimatelink

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import org.percin.ultimatelink.PlatformUi

/**
 * Pencereyi [fullscreen] (ana pencerede [PlatformUi.windowFullscreen]) ile eşit tutar; değer izleme ekranındaki düğmeyle, F11 ile, bağlantı
 * kesilince ya da işletim sisteminin kendi düğmesiyle değişir. [actual]: pencerenin gerçek durumu.
 */
@Composable
fun FullscreenSync(
    state: WindowState,
    fullscreen: MutableStateFlow<Boolean> = PlatformUi.windowFullscreen,
    actual: () -> WindowPlacement?,
) {
    LaunchedEffect(state) {
        // Tam ekrandan çıkınca pencere önceki haline (ör. ekranı kaplamış) döner.
        var before = WindowPlacement.Floating
        fullscreen.collect { wanted ->
            val current = state.placement
            if (wanted == (current == WindowPlacement.Fullscreen)) return@collect
            if (wanted) {
                before = current
                state.placement = WindowPlacement.Fullscreen
                return@collect
            }
            // Compose, tam ekrandaki pencereye "ekranı kapla" denince tam ekranı kapatmaz: önce normal boyuta dönülür.
            state.placement = WindowPlacement.Floating
            if (before != WindowPlacement.Maximized) return@collect
            withTimeoutOrNull(1_000) { while (actual() == WindowPlacement.Fullscreen) delay(20) }
            delay(SETTLE_MS)
            if (!fullscreen.value) state.placement = WindowPlacement.Maximized
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.placement }.collect { fullscreen.value = it == WindowPlacement.Fullscreen }
    }
}

/** F11 tam ekranı açıp kapatır, Esc yalnızca tam ekrandan çıkarır. Tuş burada kullanıldıysa `true`. */
internal fun KeyEvent.changeFullscreen(fullscreen: MutableStateFlow<Boolean>): Boolean {
    if (type != KeyEventType.KeyDown) return false
    if (key != Key.F11 && !(key == Key.Escape && fullscreen.value)) return false
    fullscreen.value = !fullscreen.value
    return true
}

/** Küçülen pencerenin gecikmeli boyut olayı, hemen ardından istenen "ekranı kapla"yı geri almasın. */
private const val SETTLE_MS = 100L

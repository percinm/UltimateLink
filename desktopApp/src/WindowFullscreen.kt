package org.percin.ultimatelink

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import org.percin.ultimatelink.PlatformUi

/**
 * Pencereyi [PlatformUi.windowFullscreen] ile eşit tutar; değer izleme ekranındaki düğmeyle, F11 ile, bağlantı
 * kesilince ya da işletim sisteminin kendi düğmesiyle değişir. [actual]: pencerenin gerçek durumu.
 */
@Composable
fun FullscreenSync(state: WindowState, actual: () -> WindowPlacement?) {
    LaunchedEffect(state) {
        // Tam ekrandan çıkınca pencere önceki haline (ör. ekranı kaplamış) döner.
        var before = WindowPlacement.Floating
        PlatformUi.windowFullscreen.collect { wanted ->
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
            if (!PlatformUi.windowFullscreen.value) state.placement = WindowPlacement.Maximized
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.placement }.collect { PlatformUi.windowFullscreen.value = it == WindowPlacement.Fullscreen }
    }
}

/** Küçülen pencerenin gecikmeli boyut olayı, hemen ardından istenen "ekranı kapla"yı geri almasın. */
private const val SETTLE_MS = 100L

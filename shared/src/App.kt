package org.percin.ultimatelink

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import org.jetbrains.compose.reload.DevelopmentEntryPoint
import org.percin.ultimatelink.ui.MainScreen
import org.percin.ultimatelink.ui.UltimateLinkTheme

@Composable
@Preview
@DevelopmentEntryPoint
fun App(onIncomingRequest: () -> Unit = {}) {
    val themeMode by AppSettings.theme.collectAsState()
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    UltimateLinkTheme(dark = dark) {
        val controller = remember { AppController() }
        DisposableEffect(controller) {
            controller.start()
            onDispose { controller.stop() }
        }
        // Pencere sistem tepsisine gizliyken gelen istek/PIN penceresi görünsün diye ana pencere haberdar edilir.
        val incoming by controller.incoming.collectAsState()
        LaunchedEffect(incoming) { if (incoming != null) onIncomingRequest() }
        Surface(modifier = Modifier.fillMaxSize(), color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
            MainScreen(controller)
        }
    }
}

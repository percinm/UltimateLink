package org.percin.ultimatelink

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import org.jetbrains.compose.reload.DevelopmentEntryPoint
import org.percin.ultimatelink.ui.MainScreen
import org.percin.ultimatelink.ui.UltimateLinkTheme

@Composable
@Preview
@DevelopmentEntryPoint
fun App(showIncoming: Boolean = true) {
    AppTheme {
        val controller = remember { AppRuntime.acquire() }
        DisposableEffect(controller) {
            onDispose { AppRuntime.release() }
        }
        Surface(modifier = Modifier.fillMaxSize(), color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
            MainScreen(controller, showIncoming)
        }
    }
}

/** Ayarlardaki temayı (sistem, açık, koyu) uygular. */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val themeMode by AppSettings.theme.collectAsState()
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    UltimateLinkTheme(dark = dark, content = content)
}

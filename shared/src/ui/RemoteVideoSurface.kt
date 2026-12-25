package org.percin.ultimatelink.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * WebRTC videosunu yerel yüzeyde çizer (Android: SurfaceViewRenderer). Bitmap yoluyla çalışan
 * platformlarda (masaüstü, iOS) boştur; görüntü onlarda `Image` ile çizilir.
 */
@Composable
expect fun RemoteVideoSurface(modifier: Modifier, fill: Boolean = false)

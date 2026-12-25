package org.percin.ultimatelink.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import org.percin.ultimatelink.AndroidWebRtc
import org.percin.ultimatelink.RemoteVideoHub
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer

@Composable
actual fun RemoteVideoSurface(modifier: Modifier, fill: Boolean) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            SurfaceViewRenderer(context).apply {
                init(AndroidWebRtc.eglBase.eglBaseContext, null)
                setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                setEnableHardwareScaler(true)
                RemoteVideoHub.setRenderer(this)
            }
        },
        update = { view ->
            view.setScalingType(
                if (fill) RendererCommon.ScalingType.SCALE_ASPECT_FILL else RendererCommon.ScalingType.SCALE_ASPECT_FIT,
            )
        },
        onRelease = { view ->
            RemoteVideoHub.setRenderer(null)
            view.release()
        },
    )
}

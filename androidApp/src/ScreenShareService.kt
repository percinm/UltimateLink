package org.percin.ultimatelink

import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder

/**
 * Ekran paylaşılırken çalışan ön plan servisi. Android 14+ MediaProjection için `mediaProjection`
 * türünde bir ön plan servisi şart koşar; bildirim kullanıcıya paylaşımın sürdüğünü gösterir.
 */
class ScreenShareService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = notificationBuilder(CHANNEL_ID, "Ekran paylaşımı", NotificationManager.IMPORTANCE_LOW)
            .setContentTitle("UltimateLink")
            .setContentText("Ekranın paylaşılıyor")
            .setOngoing(true)
            .build()
        startForegroundCompat(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        AndroidPlatform.sharingServiceReady?.invoke()
        return START_NOT_STICKY
    }

    private companion object {
        const val CHANNEL_ID = "screen-share"
        const val NOTIFICATION_ID = 1001
    }
}

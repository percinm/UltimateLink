package org.percin.ultimatelink

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.Build

// Ön plan servisleri ve bağlantı isteği için ortak bildirim yardımcıları.

internal val Context.notificationManager: NotificationManager
    get() = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

/** Kanalı (Android 8+) oluşturup uygulamanın simgesiyle bir bildirim başlatır. */
internal fun Context.notificationBuilder(channelId: String, channelName: String, importance: Int): Notification.Builder {
    val builder = if (Build.VERSION.SDK_INT >= 26) {
        notificationManager.createNotificationChannel(NotificationChannel(channelId, channelName, importance))
        Notification.Builder(this, channelId)
    } else {
        @Suppress("DEPRECATION")
        Notification.Builder(this)
    }
    return builder.setSmallIcon(android.R.drawable.ic_menu_share)
}

internal const val PENDING_FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

/** Bildirime dokununca uygulamayı açar. */
internal fun Context.openAppIntent(requestCode: Int): PendingIntent = PendingIntent.getActivity(
    this, requestCode, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PENDING_FLAGS,
)

/** [type]: `ServiceInfo.FOREGROUND_SERVICE_TYPE_*`; Android 10 öncesinde yok sayılır. */
internal fun Service.startForegroundCompat(id: Int, notification: Notification, type: Int) {
    if (Build.VERSION.SDK_INT >= 29) startForeground(id, notification, type) else startForeground(id, notification)
}

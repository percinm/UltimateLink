package org.percin.ultimatelink

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder

/**
 * "Arka planda hazır bekle" ayarı açıkken çalışan ön plan servisi. Servisin kendisi iş yapmaz; süreci
 * canlı tutar, böylece [AppRuntime]'daki denetleyici (keşif + kontrol sunucusu) uygulama kapalıyken de çalışır.
 * Bildirimdeki "Durdur" ayarı kapatır.
 */
class HostService : Service() {
    private var multicastLock: WifiManager.MulticastLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Sistem servisi arayüz olmadan yeniden başlatmış olabilir (START_STICKY): denetleyiciyi burada kur.
        AndroidPlatform.appContext = applicationContext
        PlatformUi.backgroundHostSupported = true
        PlatformUi.notifyIncomingRequest = { name -> notifyIncoming(applicationContext, name) }
        if (intent?.action == ACTION_STOP) {
            AppSettings.setBackgroundHost(false) // servisi de durdurur
            stopSelf()
            return START_NOT_STICKY
        }
        val stop = PendingIntent.getService(
            this, 1, Intent(this, HostService::class.java).setAction(ACTION_STOP), PENDING_FLAGS,
        )
        val notification = notificationBuilder(CHANNEL_ID, "Arka planda hazır", NotificationManager.IMPORTANCE_MIN)
            .setContentTitle("UltimateLink")
            .setContentText("Bağlantı kabul etmeye hazır")
            .setOngoing(true)
            .setContentIntent(openAppIntent(requestCode = 0))
            .addAction(Notification.Action.Builder(null, "Durdur", stop).build())
            .build()
        startForegroundCompat(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        acquireLocks()
        AppRuntime.startInBackground()
        return START_STICKY
    }

    /** Ekran kapalıyken yayın/çok noktaya yayın paketleri düşmesin. */
    private fun acquireLocks() {
        runCatching {
            val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
            if (multicastLock?.isHeld != true) {
                multicastLock = wifi.createMulticastLock("ultimatelink-host").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
            if (wifiLock?.isHeld != true) {
                @Suppress("DEPRECATION")
                wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "ultimatelink-host").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        }
    }

    override fun onDestroy() {
        runCatching { multicastLock?.takeIf { it.isHeld }?.release() }
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
        multicastLock = null
        wifiLock = null
        AppRuntime.backgroundStopped()
        super.onDestroy()
    }

    companion object {
        /** Arayüz görünmüyorken gelen bağlantı isteğini bildirimle duyurur (PIN/onay için uygulamayı açar). */
        fun notifyIncoming(context: Context, name: String) {
            runCatching {
                if (Build.VERSION.SDK_INT >= 33 &&
                    context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                    android.content.pm.PackageManager.PERMISSION_GRANTED
                ) {
                    return
                }
                val notification = context
                    .notificationBuilder("incoming", "Bağlantı istekleri", NotificationManager.IMPORTANCE_HIGH)
                    .setContentTitle("Bağlantı isteği")
                    .setContentText("$name bu cihaza bağlanmak istiyor")
                    .setAutoCancel(true)
                    .setContentIntent(context.openAppIntent(requestCode = 2))
                    .build()
                context.notificationManager.notify(INCOMING_NOTIFICATION_ID, notification)
            }
        }

        const val ACTION_STOP = "org.percin.ultimatelink.STOP_HOST"
        private const val CHANNEL_ID = "background-host"
        private const val NOTIFICATION_ID = 1002
        private const val INCOMING_NOTIFICATION_ID = 1003
    }
}

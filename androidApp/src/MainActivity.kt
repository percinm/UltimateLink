package org.percin.ultimatelink

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Android 17 (API 37) ve hedef SDK'sı 37+ olan uygulamalarda yerel ağa her erişim (UDP yayın, TCP, mDNS)
 * ACCESS_LOCAL_NETWORK çalışma zamanı izni olmadan EPERM ("Operation not permitted") ile reddedilir.
 * Keşif uygulama açılışında başladığı için arayüz, izin cevabı gelene kadar kurulmaz.
 */
private const val LOCAL_NETWORK_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
private const val LOCAL_NETWORK_API_LEVEL = 37

class MainActivity : ComponentActivity() {
    private var multicastLock: WifiManager.MulticastLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var contentShown = false

    private val localNetworkPermissionRequest =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                Toast.makeText(
                    this,
                    "Yerel ağ izni verilmedi: cihazlar bulunamaz. Ayarlar > Uygulamalar > İzinler'den açabilirsin.",
                    Toast.LENGTH_LONG,
                ).show()
            }
            showContent()
        }

    private var projectionCallback: ((Intent?) -> Unit)? = null

    // Sistem "ekran yakalama" izin penceresi; sonuç Intent'i MediaProjection için gerekir.
    private val projectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val callback = projectionCallback
            projectionCallback = null
            callback?.invoke(if (result.resultCode == RESULT_OK) result.data else null)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AndroidPlatform.appContext = applicationContext
        AndroidPlatform.requestProjection = { onResult ->
            runOnUiThread {
                projectionCallback = onResult
                val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                projectionLauncher.launch(manager.createScreenCaptureIntent())
            }
        }
        acquireMulticastLock()
        if (needsLocalNetworkPermission()) {
            localNetworkPermissionRequest.launch(LOCAL_NETWORK_PERMISSION)
        } else {
            showContent()
        }
    }

    /** Tam ekran: durum ve gezinme çubuklarını gizler; kenardan kaydırınca geçici görünür. */
    private fun applyFullscreen(enabled: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (enabled) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onDestroy() {
        PlatformUi.setFullscreen = {}
        PlatformUi.openControlSettings = null
        PlatformUi.setLowLatencyNetwork = {}
        PlatformUi.setKeepAwake = {}
        PlatformUi.setBackgroundHost = {}
        applyLowLatencyNetwork(false)
        AndroidPlatform.requestProjection = null
        runCatching { multicastLock?.takeIf { it.isHeld }?.release() }
        multicastLock = null
        super.onDestroy()
    }

    private fun showContent() {
        if (contentShown) return
        contentShown = true
        PlatformInfo.details = describeEnvironment()
        PlatformUi.setFullscreen = { enabled -> runOnUiThread { applyFullscreen(enabled) } }
        PlatformUi.setLowLatencyNetwork = { enabled -> runOnUiThread { applyLowLatencyNetwork(enabled) } }
        PlatformUi.setKeepAwake = { enabled ->
            runOnUiThread {
                if (enabled) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }
        PlatformUi.openControlSettings = { startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        PlatformUi.checkControlReady = { AndroidInput.service != null }
        val clipboardManager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        // Android 10+: pano yalnızca uygulama ön plandayken okunabilir; aksi halde null döner ve eşitleme o an atlanır.
        ClipboardBridge.read = {
            clipboardManager.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(applicationContext)?.toString()
        }
        ClipboardBridge.write = { text ->
            clipboardManager.setPrimaryClip(ClipData.newPlainText("UltimateLink", text))
        }
        PlatformUi.backgroundHostSupported = true
        PlatformUi.setBackgroundHost = { enabled -> runOnUiThread { applyBackgroundHost(enabled) } }
        PlatformUi.notifyIncomingRequest = { name -> HostService.notifyIncoming(applicationContext, name) }
        if (AppSettings.backgroundHost.value) applyBackgroundHost(true)
        setContent {
            App()
        }
    }

    /** Ön plan servisini başlatır/durdurur; bildirim izni (Android 13+) gerekiyorsa önce ister. */
    private fun applyBackgroundHost(enabled: Boolean) {
        runCatching {
            val intent = Intent(this, HostService::class.java)
            if (enabled) {
                if (Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPermissionRequest.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                }
                startForegroundService(intent)
            } else {
                stopService(intent)
            }
        }
    }

    private val notificationPermissionRequest =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    /** Ekrandaki tanılama satırı için: sürüm, hedef SDK ve yerel ağ izninin gerçek durumu. */
    private fun describeEnvironment(): String {
        val permission = if (Build.VERSION.SDK_INT >= LOCAL_NETWORK_API_LEVEL) {
            if (checkSelfPermission(LOCAL_NETWORK_PERMISSION) == PackageManager.PERMISSION_GRANTED) "verildi" else "VERİLMEDİ"
        } else {
            "gerekmiyor"
        }
        return "Android API ${Build.VERSION.SDK_INT} • hedef SDK ${applicationInfo.targetSdkVersion} • yerel ağ izni: $permission"
    }

    // Hedef SDK 36 ve altında izin örtük olarak verilir ve çalışma zamanında istenmemelidir.
    private fun needsLocalNetworkPermission(): Boolean =
        Build.VERSION.SDK_INT >= LOCAL_NETWORK_API_LEVEL &&
            applicationInfo.targetSdkVersion >= LOCAL_NETWORK_API_LEVEL &&
            checkSelfPermission(LOCAL_NETWORK_PERMISSION) != PackageManager.PERMISSION_GRANTED

    /** Yayın/oturum sürerken Wi-Fi'ı düşük gecikme (yoksa yüksek performans) modunda tutar; güç tasarrufu jitter yapar. */
    private fun applyLowLatencyNetwork(enabled: Boolean) {
        runCatching {
            if (enabled) {
                if (wifiLock?.isHeld == true) return
                val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                val mode = if (Build.VERSION.SDK_INT >= 29) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wifi?.createWifiLock(mode, "ultimatelink-stream")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            } else {
                wifiLock?.takeIf { it.isHeld }?.release()
                wifiLock = null
            }
        }
    }

    /**
     * Birçok Android cihaz, kilit tutulmadıkça Wi-Fi üzerinden gelen yayın/çok noktaya yayın UDP
     * paketlerini pil tasarrufu için düşürür. Keşif için gerekli.
     */
    private fun acquireMulticastLock() {
        runCatching {
            val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            multicastLock = wifi?.createMulticastLock("ultimatelink-discovery")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }
}

@Preview
@Composable
fun AppAndroidPreview() {
    App()
}

package org.percin.ultimatelink

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import java.awt.GraphicsEnvironment
import java.awt.MouseInfo
import java.awt.Robot

// C'deki bool/Boolean dönüşleri 1 bayttır; JNA'nın varsayılan boolean eşlemesi 4 bayt okuyacağından Byte kullanılır.
internal interface AppServicesLib : Library {
    fun AXIsProcessTrusted(): Byte
    fun AXIsProcessTrustedWithOptions(options: Pointer?): Byte
}

internal interface CoreGraphicsLib : Library {
    fun CGPreflightScreenCaptureAccess(): Byte
    fun CGRequestScreenCaptureAccess(): Byte
}

internal interface CoreFoundationLib : Library {
    fun CFStringCreateWithCString(alloc: Pointer?, cStr: String, encoding: Int): Pointer?
    fun CFDictionaryCreate(
        alloc: Pointer?,
        keys: Array<Pointer?>,
        values: Array<Pointer?>,
        numValues: Long,
        keyCallBacks: Pointer?,
        valueCallBacks: Pointer?,
    ): Pointer?

    fun CFRelease(cf: Pointer?)
}

/**
 * macOS izinleri: durumu doğrudan sistemden okur (JNA ile AXIsProcessTrusted / CGPreflightScreenCaptureAccess),
 * sistemin izin penceresini bu uygulama adına açar ve ilgili Sistem Ayarları sayfasına götürür.
 * JNA yüklenemezse durum, imleci 1 piksel oynatma denemesiyle tahmin edilir. Diğer sistemlerde hiçbir şey bağlanmaz.
 */
object MacPermissions {
    private val isMac = System.getProperty("os.name").orEmpty().lowercase().contains("mac")

    private val appServices: AppServicesLib? by lazy {
        runCatching { Native.load("ApplicationServices", AppServicesLib::class.java) }.getOrNull()
    }
    private val coreGraphics: CoreGraphicsLib? by lazy {
        runCatching { Native.load("CoreGraphics", CoreGraphicsLib::class.java) }.getOrNull()
    }
    private val coreFoundation: CoreFoundationLib? by lazy {
        runCatching { Native.load("CoreFoundation", CoreFoundationLib::class.java) }.getOrNull()
    }

    /** Masaüstü kabuğu (main) başlangıçta bir kez çağırır. */
    fun install() {
        if (!isMac) return
        PlatformUi.openAccessibilitySettings = {
            open("x-apple.systempreferences:com.apple.preference.security?Privacy_Accessibility")
        }
        PlatformUi.openScreenCaptureSettings = {
            open("x-apple.systempreferences:com.apple.preference.security?Privacy_ScreenCapture")
        }
        PlatformUi.checkInputPermission = { accessibilityGranted() ?: canMovePointer() }
        PlatformUi.checkScreenPermission = ::screenGranted
        PlatformUi.requestInputPermission = ::requestAccessibility
        PlatformUi.requestScreenPermission = ::requestScreen
        HostPermissions.inputProblem = ::inputProblem
        HostPermissions.screenProblem = ::screenProblem
    }

    /** Fare/klavye enjeksiyonu için gereken Erişilebilirlik izni var mı? `null`: sistemden okunamadı. */
    fun accessibilityGranted(): Boolean? =
        runCatching { appServices?.AXIsProcessTrusted()?.let { it != 0.toByte() } }.getOrNull()

    /** Ekran Kaydı izni var mı? `null`: sistemden okunamadı. */
    fun screenGranted(): Boolean? =
        runCatching { coreGraphics?.CGPreflightScreenCaptureAccess()?.let { it != 0.toByte() } }.getOrNull()

    /** Sistemin "… bu bilgisayarı denetlemek istiyor" penceresini bu sürecin adına gösterir. */
    fun requestAccessibility() {
        runCatching {
            val cf = coreFoundation ?: return
            val library = NativeLibrary.getInstance("CoreFoundation")
            val key = cf.CFStringCreateWithCString(null, "AXTrustedCheckOptionPrompt", UTF8) ?: return
            val yes = library.getGlobalVariableAddress("kCFBooleanTrue").getPointer(0)
            val keyCallbacks = library.getGlobalVariableAddress("kCFTypeDictionaryKeyCallBacks")
            val valueCallbacks = library.getGlobalVariableAddress("kCFTypeDictionaryValueCallBacks")
            val options = cf.CFDictionaryCreate(null, arrayOf(key), arrayOf(yes), 1L, keyCallbacks, valueCallbacks)
            appServices?.AXIsProcessTrustedWithOptions(options)
            cf.CFRelease(options)
            cf.CFRelease(key)
        }
    }

    /** Sistemin Ekran Kaydı izin penceresini bu sürecin adına gösterir. */
    fun requestScreen() {
        runCatching { coreGraphics?.CGRequestScreenCaptureAccess() }
    }

    /** Eksik Erişilebilirlik izni varsa açıklama (ve izin penceresi); tamamsa ya da bilinmiyorsa `null`. */
    private fun inputProblem(): String? {
        val granted = accessibilityGranted() ?: canMovePointer()
        if (granted != false) return null
        requestAccessibility()
        return "Bu cihazda UltimateLink'e Erişilebilirlik izni verilmemiş, bu yüzden fare ve klavye çalışmaz. " +
            "Cihazda açılan pencerede ya da Sistem Ayarları > Gizlilik ve Güvenlik > Erişilebilirlik'te " +
            "UltimateLink'i aç, sonra tekrar bağlan (olmazsa uygulamayı yeniden başlat)."
    }

    /** Eksik Ekran Kaydı izni varsa açıklama (ve izin penceresi); tamamsa ya da bilinmiyorsa `null`. */
    private fun screenProblem(): String? {
        if (screenGranted() != false) return null
        requestScreen()
        return "Bu cihazda UltimateLink'e Ekran Kaydı izni verilmemiş; görüntü eksik ya da yalnızca duvar kâğıdı olabilir. " +
            "Sistem Ayarları > Gizlilik ve Güvenlik > Ekran Kaydı'ndan izin verip uygulamayı yeniden başlat."
    }

    private fun open(url: String) {
        runCatching { ProcessBuilder("open", url).start() }
    }

    /**
     * JNA kullanılamazsa tahmin: izin yokken macOS, Robot'un fare olaylarını sessizce yok sayar. İmleci 1 piksel
     * oynatıp gerçekten oynayıp oynamadığına bakarız, sonra eski yerine döndürürüz.
     * `true`: izin var, `false`: yok, `null`: denenemedi.
     */
    private fun canMovePointer(): Boolean? {
        if (GraphicsEnvironment.isHeadless()) return null
        return runCatching {
            val robot = Robot()
            val before = MouseInfo.getPointerInfo()?.location ?: return null
            val target = if (before.x > 5) before.x - 1 else before.x + 1
            robot.mouseMove(target, before.y)
            robot.delay(80)
            val after = MouseInfo.getPointerInfo()?.location ?: return null
            robot.mouseMove(before.x, before.y)
            after.x == target
        }.getOrNull()
    }

    private const val UTF8 = 0x08000100
}

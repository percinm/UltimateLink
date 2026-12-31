package org.percin.ultimatelink

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.FloatByReference
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import kotlin.math.abs

/** Apple'ın belgelemediği çağrılar: bir macOS sürümünde kaybolursa işaretçi yalnızca büyümez. */
internal interface CGCursorLib : Library {
    fun CGSMainConnectionID(): Int
    fun CGSGetCursorScale(connection: Int, scale: FloatByReference): Int
    fun CGSSetCursorScale(connection: Int, scale: Float): Int
}

/**
 * İşaretçiyi büyütür ve eski boyutuna döndürür. macOS boyutu uygulama kapanınca kendisi geri almaz: eski boyut
 * büyütmeden önce [save] ile diske yazılır, uygulama çökerse sonraki açılışta [restore] ile geri yüklenir.
 */
internal class PointerSize(
    private val read: () -> Float?,
    private val write: (Float) -> Boolean,
    private val load: () -> Float?,
    private val save: (Float?) -> Unit,
) {
    @Synchronized
    fun enlarge() {
        restore() // Önceki büyütme geri alınamadıysa büyük boyut "eski boyut" sanılmasın.
        if (load() != null) return
        val original = read() ?: return
        if (original >= LARGE) return
        save(original)
        if (!write(LARGE)) save(null)
    }

    @Synchronized
    fun restore() {
        val original = load() ?: return
        val current = read() ?: return
        // Kullanıcı boyutu bu arada kendisi değiştirdiyse onun seçimi kalır.
        if (abs(current - LARGE) > 0.01f || write(original)) save(null)
    }

    companion object {
        const val LARGE = 3f
    }
}

internal interface User32Cursors : StdCallLibrary {
    fun GetSystemMetrics(index: Int): Int
    fun LoadImageW(module: Pointer?, name: WString, type: Int, width: Int, height: Int, flags: Int): Pointer?
    fun LoadCursorW(module: Pointer?, id: Pointer): Pointer?
    fun CopyImage(image: Pointer, type: Int, width: Int, height: Int, flags: Int): Pointer?
    fun SetSystemCursor(cursor: Pointer, id: Int): Boolean
    fun DestroyCursor(cursor: Pointer): Boolean
    fun SystemParametersInfoW(action: Int, param: Int, value: Pointer?, flags: Int): Boolean
}

internal interface Advapi32Registry : StdCallLibrary {
    fun RegGetValueW(root: Pointer, path: WString, name: WString, flags: Int, type: Pointer?, data: Pointer, size: IntByReference): Int
}

/**
 * Windows: imleçlerin büyük kopyaları geçici olarak sistemdekilerin yerine konur. Kullanıcının ayarı (kayıt defteri)
 * değişmez; geri alırken Windows imleçleri oradan yeniden yükler. [save] ile tutulan işaret yalnızca çökme içindir.
 */
internal class WindowsPointer(private val load: () -> Boolean, private val save: (Boolean) -> Unit) {
    private val user32 = Native.load("user32", User32Cursors::class.java)
    private val registry = Native.load("advapi32", Advapi32Registry::class.java)

    @Synchronized
    fun enlarge() {
        // SM_CXCURSOR ekran ölçeğini de içerir (%150'de 48).
        val size = (user32.GetSystemMetrics(SM_CXCURSOR) * PointerSize.LARGE).toInt().coerceIn(1, MAX_SIZE)
        if ((userSize() ?: 0) >= size) return
        save(true)
        for ((name, id) in CURSORS) {
            val cursor = large(name, id, size) ?: continue
            // Başarılı olursa imleç artık Windows'undur; olmazsa biz sileriz.
            if (!user32.SetSystemCursor(cursor, id)) user32.DestroyCursor(cursor)
        }
    }

    @Synchronized
    fun restore() {
        if (load() && user32.SystemParametersInfoW(SPI_SETCURSORS, 0, null, 0)) save(false)
    }

    /** Dosyada büyük boy varsa net görünür; dosyası olmayan imleç (ör. yazı imleci) büyütülerek kopyalanır. */
    private fun large(name: String, id: Int, size: Int): Pointer? =
        file(name)?.let { user32.LoadImageW(null, WString(it), IMAGE_CURSOR, size, size, LR_LOADFROMFILE) }
            ?: user32.LoadCursorW(null, Pointer.createConstant(id))?.let { user32.CopyImage(it, IMAGE_CURSOR, size, size, 0) }

    private fun file(name: String): String? {
        val data = Memory(PATH_BYTES)
        return if (value(name, RRF_RT_REG_SZ, data)) data.getWideString(0).takeIf { it.isNotBlank() } else null
    }

    private fun userSize(): Int? {
        val data = Memory(4)
        return if (value("CursorBaseSize", RRF_RT_REG_DWORD, data)) data.getInt(0) else null
    }

    private fun value(name: String, type: Int, data: Memory): Boolean =
        registry.RegGetValueW(HKEY_CURRENT_USER, WString("Control Panel\\Cursors"), WString(name), type, null, data, IntByReference(data.size().toInt())) == 0

    private companion object {
        const val SM_CXCURSOR = 13
        const val SPI_SETCURSORS = 0x57
        const val IMAGE_CURSOR = 2
        const val LR_LOADFROMFILE = 0x10
        const val RRF_RT_REG_SZ = 0x2
        const val RRF_RT_REG_DWORD = 0x10
        const val MAX_SIZE = 256
        const val PATH_BYTES = 2048L
        val HKEY_CURRENT_USER: Pointer = Pointer.createConstant(0x80000001.toInt().toLong())

        /** Kayıt defterindeki ad ve sistem imleci kimliği (OCR_*). */
        val CURSORS = mapOf(
            "Arrow" to 32512, "IBeam" to 32513, "Wait" to 32514, "Crosshair" to 32515, "UpArrow" to 32516,
            "SizeNWSE" to 32642, "SizeNESW" to 32643, "SizeWE" to 32644, "SizeNS" to 32645, "SizeAll" to 32646,
            "No" to 32648, "Hand" to 32649, "AppStarting" to 32650,
        )
    }
}

/** Görüntüsüz oturumda işaretçi uzaktan (ör. televizyonda) görülsün diye Mac ve Windows'ta büyütülür. */
object HostPointer {
    private const val KEY = "pointer.original"

    private val mac: PointerSize? by lazy {
        if (!HostOs.isMac) return@lazy null
        runCatching {
            val lib = Native.load("ApplicationServices", CGCursorLib::class.java)
            PointerSize(
                read = {
                    val scale = FloatByReference()
                    if (lib.CGSGetCursorScale(lib.CGSMainConnectionID(), scale) == 0) scale.value.takeIf { it > 0f } else null
                },
                write = { lib.CGSSetCursorScale(lib.CGSMainConnectionID(), it) == 0 },
                load = { PlatformStorage.getString(KEY)?.toFloatOrNull()?.takeIf { it > 0f } },
                save = { PlatformStorage.putString(KEY, it?.toString().orEmpty()) },
            )
        }.getOrNull()
    }

    private val windows: WindowsPointer? by lazy {
        if (!HostOs.isWindows) return@lazy null
        runCatching {
            WindowsPointer(
                load = { !PlatformStorage.getString(KEY).isNullOrEmpty() },
                save = { PlatformStorage.putString(KEY, if (it) "windows" else "") },
            )
        }.getOrNull()
    }

    /** Açılışta: önceki çalışma çöktüyse boyutu geri yükler. Oturum sürerken uygulamadan çıkılırsa da geri alınır. */
    fun install() {
        if (!HostOs.isMac && !HostOs.isWindows) return
        restore()
        Runtime.getRuntime().addShutdownHook(Thread { restore() })
    }

    // Çağrılar bulunamazsa JNA Error fırlatır (UnsatisfiedLinkError); oturum bundan etkilenmesin.
    internal fun enlarge() {
        runCatching { mac?.enlarge() }
        runCatching { windows?.enlarge() }
    }

    internal fun restore() {
        runCatching { mac?.restore() }
        runCatching { windows?.restore() }
    }
}

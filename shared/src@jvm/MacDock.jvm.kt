package org.percin.ultimatelink

import com.sun.jna.Callback
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.Taskbar

/** macOS Dock simgesi: sağ tık menüsüne satır ekler, simgeyi gizler ve geri getirir. Diğer sistemlerde etkisizdir. */
object MacDock {
    private const val POLICY_REGULAR = 0L

    /** Dock'ta simge yok; pencere ve menü çubuğu simgesi çalışır. */
    private const val POLICY_ACCESSORY = 1L

    private fun interface MainThreadWork : Callback {
        fun invoke(context: Pointer?)
    }

    // Native taraf çağırana kadar çöp toplayıcı silmesin diye alanda tutulur.
    private val showIcon = MainThreadWork { setPolicy(POLICY_REGULAR) }
    private val hideIcon = MainThreadWork { setPolicy(POLICY_ACCESSORY) }

    /** [onClick] arayüz (AWT) iş parçacığında çağrılır. */
    fun addMenuItem(label: String, onClick: () -> Unit) {
        if (!HostOs.isMac) return
        runCatching {
            val taskbar = Taskbar.getTaskbar()
            if (!taskbar.isSupported(Taskbar.Feature.MENU)) return
            taskbar.menu = PopupMenu().apply {
                add(MenuItem(label).apply { addActionListener { onClick() } })
            }
        }
    }

    /** AppKit yalnızca ana iş parçacığından çağrılabilir. JNA kullanılamıyorsa simge olduğu gibi kalır. */
    fun setIconVisible(visible: Boolean) {
        if (!HostOs.isMac) return
        runCatching {
            val system = NativeLibrary.getInstance("System")
            system.getFunction("dispatch_async_f").invokeVoid(
                arrayOf<Any?>(system.getGlobalVariableAddress("_dispatch_main_q"), null, if (visible) showIcon else hideIcon),
            )
        }
    }

    private fun setPolicy(policy: Long) {
        runCatching {
            val objc = NativeLibrary.getInstance("objc")
            val send = objc.getFunction("objc_msgSend")
            fun selector(name: String) = objc.getFunction("sel_registerName").invokePointer(arrayOf<Any?>(name))
            val application = objc.getFunction("objc_getClass").invokePointer(arrayOf<Any?>("NSApplication"))
            val app = send.invokePointer(arrayOf<Any?>(application, selector("sharedApplication")))
            send.invokeInt(arrayOf<Any?>(app, selector("setActivationPolicy:"), policy))
        }
    }
}

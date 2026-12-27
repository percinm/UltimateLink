package org.percin.ultimatelink

import java.awt.event.KeyEvent

/**
 * Host'ta basılı tutulan tuşlar (AWT tuş kodları). Shift, onu isteyen tuşla birlikte basılı kalır; Shift istemeyen bir
 * basışta ya da son tuş bırakılınca bırakılır. Yinelenen basış yeniden [press] çağırır: sistem bunu tuş yinelemesi sayar.
 */
internal class KeyHolder(private val press: (Int) -> Unit, private val release: (Int) -> Unit) {
    private val held = linkedSetOf<Int>()
    private var shift = false

    @Synchronized
    fun press(code: Int, withShift: Boolean) {
        if (!withShift) {
            releaseShift()
        } else if (!shift) {
            shift = true
            press.invoke(KeyEvent.VK_SHIFT)
        }
        held += code
        press.invoke(code)
    }

    @Synchronized
    fun release(code: Int) {
        if (!held.remove(code)) return
        release.invoke(code)
        if (held.isEmpty()) releaseShift()
    }

    @Synchronized
    fun releaseShift() {
        if (!shift) return
        shift = false
        release.invoke(KeyEvent.VK_SHIFT)
    }

    /** Biri bırakılamasa da ötekiler bırakılır. */
    @Synchronized
    fun releaseAll() {
        for (code in held.toList()) runCatching { release(code) }
        runCatching { releaseShift() }
    }
}

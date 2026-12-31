package org.percin.ultimatelink

import androidx.compose.ui.input.key.Key
import org.percin.ultimatelink.protocol.*
import org.percin.ultimatelink.ui.HeldKeys
import java.awt.event.KeyEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class HeldKeysTest {
    private val log = mutableListOf<String>()
    private val holder = KeyHolder({ log += "+$it" }, { log += "-$it" })
    private val a = KeyEvent.VK_A
    private val left = KeyEvent.VK_LEFT
    private val shift = KeyEvent.VK_SHIFT

    @Test
    fun repeatsPressAgainAndReleaseOnce() {
        repeat(3) { holder.press(left, false) }
        holder.release(left)
        holder.release(left)
        assertEquals(listOf("+$left", "+$left", "+$left", "-$left"), log)
    }

    @Test
    fun shiftIsHeldOnlyWhileWanted() {
        holder.press(left, true)
        holder.press(left, true)
        holder.press(left, false)
        holder.press(a, true)
        holder.release(left)
        holder.release(a)
        assertEquals(
            listOf("+$shift", "+$left", "+$left", "-$shift", "+$left", "+$shift", "+$a", "-$left", "-$a", "-$shift"),
            log,
        )
    }

    @Test
    fun releaseAllLeavesNothingPressed() {
        holder.press(left, false)
        holder.press(a, true)
        log.clear()
        holder.releaseAll()
        holder.releaseAll()
        assertEquals(listOf("-$left", "-$a", "-$shift"), log)
    }

    /** Bırakmada, basışta gönderilen tuş bırakılır; buradan basılmamış tuşun bırakılması yok sayılır. */
    @Test
    fun viewerReleasesWhatItPressed() {
        val sent = mutableListOf<RemoteKeyHoldEvent>()
        val keys = HeldKeys { sent += it }
        assertFalse(keys.release(Key.A))
        keys.press(Key.A, ShortcutKey.A, shift = true)
        keys.press(Key.DirectionLeft, ShortcutKey.LEFT, shift = false)
        keys.release(Key.A)
        keys.releaseAll()
        keys.releaseAll()
        assertEquals(
            listOf(
                RemoteKeyHoldEvent(ShortcutKey.A, true, shift = true),
                RemoteKeyHoldEvent(ShortcutKey.LEFT, true),
                RemoteKeyHoldEvent(ShortcutKey.A, false),
                RemoteKeyHoldEvent(ShortcutKey.LEFT, false),
            ),
            sent,
        )
    }

    /** Eski host bu alanları göndermez: yeni mesajlar ona hiç gitmemeli. */
    @Test
    fun olderHostAdvertisesNothing() {
        val old = ProtocolJson.decodeFromString<SessionResponse>("""{"accepted":true,"webrtc":true}""")
        assertFalse(old.liveQuality)
        assertFalse(old.liveLatency)
        assertFalse(old.heldKeys)
    }
}

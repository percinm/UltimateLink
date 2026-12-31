package org.percin.ultimatelink

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.*
import org.percin.ultimatelink.protocol.*
import org.percin.ultimatelink.ui.forward
import kotlin.test.*

@OptIn(InternalComposeUiApi::class)
class KeyForwardTest {
    private fun shortcut(key: Key, char: Int, ctrlIsCmd: Boolean, shift: Boolean = false): RemoteShortcutEvent {
        var sent: RemoteShortcutEvent? = null
        val event = KeyEvent(key, KeyEventType.KeyDown, codePoint = char, isCtrlPressed = true, isShiftPressed = shift)
        assertTrue(event.forward(null, ctrlIsCmd, onShortcut = { sent = it }, onText = { fail("metin gitti") }))
        return assertNotNull(sent)
    }

    @Test
    fun ctrlBecomesCmdOnlyForAMac() {
        assertEquals(RemoteShortcutEvent(ShortcutKey.V, meta = true), shortcut(Key.V, 22, ctrlIsCmd = true))
        assertEquals(RemoteShortcutEvent(ShortcutKey.Z, shift = true, meta = true), shortcut(Key.Z, 26, ctrlIsCmd = true, shift = true))
        assertEquals(RemoteShortcutEvent(ShortcutKey.V, ctrl = true), shortcut(Key.V, 22, ctrlIsCmd = false))
        // Ctrl+ok Mac'te masaüstü değiştirir; olduğu gibi kalır.
        assertEquals(RemoteShortcutEvent(ShortcutKey.LEFT, ctrl = true), shortcut(Key.DirectionLeft, 0, ctrlIsCmd = true))
    }

    @Test
    fun turkishLettersGoAsText() {
        for (char in "şğüıöçİ") {
            var text = ""
            val event = KeyEvent(Key.Unknown, KeyEventType.KeyDown, codePoint = char.code)
            assertTrue(event.forward(null, true, onShortcut = { fail("kısayol gitti") }, onText = { text += it }))
            assertEquals(char.toString(), text)
        }
    }
}

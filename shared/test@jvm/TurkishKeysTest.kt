package org.percin.ultimatelink

import java.awt.event.KeyEvent
import kotlin.test.*

class TurkishKeysTest {
    @Test
    fun lettersUseTheirOwnKeys() {
        assertEquals(
            listOf(LetterKey(KeyEvent.VK_SEMICOLON, false), LetterKey(KeyEvent.VK_QUOTE, true), LetterKey(KeyEvent.VK_I, false)),
            TurkishKeys.macKeys("şİı"),
        )
        assertEquals(14, "ıişğüöçIİŞĞÜÖÇ".mapNotNull { TurkishKeys.macKeys("$it")?.single() }.toSet().size)
    }

    @Test
    fun otherTextIsNotTyped() {
        assertNull(TurkishKeys.macKeys(""))
        assertNull(TurkishKeys.macKeys("ş€"))
    }

    @Test
    fun onlyTurkishQIsRecognised() {
        assertTrue(TurkishKeys.isMacTurkishQ("\"KeyboardLayout Name\" = \"Turkish-QWERTY-PC\";"))
        assertFalse(TurkishKeys.isMacTurkishQ("\"KeyboardLayout Name\" = Turkish;"))
        assertFalse(TurkishKeys.isMacTurkishQ("\"KeyboardLayout Name\" = \"U.S.\";"))
    }
}

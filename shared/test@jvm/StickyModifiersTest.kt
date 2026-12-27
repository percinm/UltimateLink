package org.percin.ultimatelink

import org.percin.ultimatelink.protocol.RemoteShortcutEvent
import org.percin.ultimatelink.protocol.ShortcutKey
import org.percin.ultimatelink.protocol.SpecialKey
import org.percin.ultimatelink.ui.StickyModifiers
import kotlin.test.Test
import kotlin.test.assertEquals

class StickyModifiersTest {
    private val sent = mutableListOf<Any>()
    private val sticky = StickyModifiers()

    private fun key(key: SpecialKey) = sticky.sendKey(key, { sent += it }, { sent += it })

    private fun text(text: String) = sticky.sendText(text, { sent += it }, { sent += it })

    @Test
    fun modifierAppliesOnceThenClears() {
        sticky.ctrl = true
        text("c")
        text("c")
        sticky.alt = true
        key(SpecialKey.TAB)
        key(SpecialKey.TAB)
        assertEquals(
            listOf<Any>(
                RemoteShortcutEvent(ShortcutKey.C, ctrl = true), "c",
                RemoteShortcutEvent(ShortcutKey.TAB, alt = true), SpecialKey.TAB,
            ),
            sent,
        )
    }

    /** Kısayola çevrilemeyen metin olduğu gibi gider, seçim bir sonraki tuşu bekler. */
    @Test
    fun plainTextKeepsSelection() {
        sticky.ctrl = true
        text("ş")
        text("merhaba")
        text("v")
        assertEquals(listOf<Any>("ş", "merhaba", RemoteShortcutEvent(ShortcutKey.V, ctrl = true)), sent)
    }

    @Test
    fun everySpecialKeyHasAShortcutKey() {
        for (key in SpecialKey.entries) assertEquals(key.name, key.toShortcutKey().name)
    }
}

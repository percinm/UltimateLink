package org.percin.ultimatelink

import kotlin.test.*

class DirectTextTest {
    @Test
    fun onlyShortTextWithoutControlCharactersIsTyped() {
        assertTrue(DirectText.suits("ğüşıöç 😀"))
        assertFalse(DirectText.suits("a\nb"))
        assertFalse(DirectText.suits("\t"))
        assertFalse(DirectText.suits("x".repeat(41)))
    }

    /** Her UTF-16 birimi için bir basış, bir bırakış; sanal tuş kodu 0. */
    @Test
    fun windowsEventsCarryTheCharacters() {
        val text = "ş😀"
        val memory = DirectText.windowsInputs(text)
        assertEquals(text.length * 2L * DirectText.INPUT_SIZE, memory.size())
        val events = (0 until text.length * 2).map { i ->
            val at = i * DirectText.INPUT_SIZE.toLong()
            listOf(memory.getInt(at), memory.getShort(at + 8).toInt(), memory.getShort(at + 10).toInt() and 0xffff, memory.getInt(at + 12))
        }
        assertEquals(text.flatMap { listOf(listOf(1, 0, it.code, 4), listOf(1, 0, it.code, 6)) }, events)
    }
}

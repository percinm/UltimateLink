package org.percin.ultimatelink

import kotlin.test.*

class PointerSizeTest {
    private var screen: Float? = 1.5f
    private var disk: Float? = null
    private var writable = true

    /** Her çağrı yeni bir nesne: uygulamanın yeniden açılması gibi. */
    private fun pointer() = PointerSize(
        read = { screen },
        write = { value -> writable.also { if (it) screen = value } },
        load = { disk },
        save = { disk = it },
    )

    @Test
    fun originalSizeComesBack() {
        val pointer = pointer()
        pointer.enlarge()
        assertEquals(PointerSize.LARGE, screen)
        pointer.restore()
        assertEquals(1.5f, screen)
        assertNull(disk)
    }

    @Test
    fun sizeIsRestoredAfterACrash() {
        pointer().enlarge()
        pointer().restore()
        assertEquals(1.5f, screen)
    }

    @Test
    fun enlargingTwiceKeepsTheOriginal() {
        pointer().enlarge()
        pointer().enlarge()
        pointer().restore()
        assertEquals(1.5f, screen)
    }

    @Test
    fun sizeChosenByTheUserMeanwhileStays() {
        pointer().enlarge()
        screen = 2f
        pointer().restore()
        assertEquals(2f, screen)
        assertNull(disk)
    }

    @Test
    fun failedRestoreIsRetriedLater() {
        pointer().enlarge()
        writable = false
        pointer().restore()
        assertEquals(1.5f, disk)
        writable = true
        pointer().restore()
        assertEquals(1.5f, screen)
    }

    @Test
    fun unsupportedOrAlreadyLargePointerIsLeftAlone() {
        screen = null
        pointer().enlarge()
        assertNull(disk)
        screen = 4f
        pointer().enlarge()
        assertEquals(4f, screen)
        assertNull(disk)
        screen = 1f
        writable = false
        pointer().enlarge()
        assertNull(disk)
    }
}

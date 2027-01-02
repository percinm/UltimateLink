package org.percin.ultimatelink

import org.percin.ultimatelink.CaptureWatch.Step
import kotlin.test.Test
import kotlin.test.assertEquals

class CaptureWatchTest {
    @Test
    fun flowingCaptureIsLeftAlone() {
        val watch = CaptureWatch()
        assertEquals(List(5) { Step.NONE }, List(5) { watch.sample(it * 120L, ended = false) })
        // Kütüphane kare sayısını vermiyorsa yalnızca "bitti" durumuna bakılır.
        assertEquals(List(9) { Step.NONE }, List(9) { watch.sample(null, ended = false) })
    }

    /** macOS yakalamayı kesince kaynak biter: sonraki turda yeniden başlar. */
    @Test
    fun endedCaptureRestartsAtOnce() {
        val watch = CaptureWatch()
        watch.sample(100, ended = false)
        assertEquals(Step.RESTART, watch.sample(100, ended = true))
        assertEquals(Step.RECOVERED, watch.sample(40, ended = false))
        assertEquals(Step.NONE, watch.sample(160, ended = false))
    }

    @Test
    fun silentStallRestartsWithGrowingPauses() {
        val watch = CaptureWatch()
        watch.sample(100, ended = false)
        val steps = List(40) { watch.sample(100, ended = false) }
        assertEquals(listOf(2, 7, 14, 23, 34), steps.indices.filter { steps[it] == Step.RESTART })
        assertEquals(5, watch.attempts)
    }
}

package org.percin.ultimatelink

import kotlin.test.*
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource

class PinLockoutTest {
    private val clock = TestTimeSource()
    private val lockout = PinLockout(clock)

    @Test
    fun thirdFailureLocksOnlyThatAddressUntilWindowPasses() {
        repeat(2) { lockout.recordFailure("a") }
        assertFalse(lockout.isLockedOut("a"))
        lockout.recordFailure("a")
        assertTrue(lockout.isLockedOut("a"))
        assertFalse(lockout.isLockedOut("b"))
        clock += 6.minutes
        assertFalse(lockout.isLockedOut("a"))
    }

    /** PIN ekranını sonuçsuz istekle meşgul eden adres yer açar; ilk isteğini yapan cihazın yeri alınamaz. */
    @Test
    fun onlyCleanAddressReplacesAFailingOne() {
        assertFalse(lockout.mayReplace("a", "b"))
        lockout.recordFailure("a")
        assertTrue(lockout.mayReplace("a", "b"))
        assertFalse(lockout.mayReplace("b", "a"))
        assertFalse(lockout.mayReplace("a", "a"))
        lockout.recordFailure("b")
        assertFalse(lockout.mayReplace("a", "b"))
        clock += 6.minutes
        assertFalse(lockout.mayReplace("a", "c"))
    }

    @Test
    fun manyAddressesHitTheTotalLimit() {
        repeat(PinLockout.MAX_TOTAL) { lockout.recordFailure("adres-$it") }
        assertTrue(lockout.isLockedOut("yeni"))
    }

    @Test
    fun successClearsTheAddress() {
        repeat(2) { lockout.recordFailure("a") }
        lockout.clear("a")
        lockout.recordFailure("a")
        assertFalse(lockout.isLockedOut("a"))
    }
}

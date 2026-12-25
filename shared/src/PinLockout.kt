package org.percin.ultimatelink

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** PIN denemelerini adres başına sınırlar: 5 dakika içinde 3 başarısız denemeden sonra o adres kilitlenir. */
internal class PinLockout {
    private class Failure(val count: Int, val since: TimeMark)

    private val failures = MutableStateFlow<Map<String, Failure>>(emptyMap())

    fun isLockedOut(address: String): Boolean {
        val failure = failures.value[address] ?: return false
        if (failure.since.elapsedNow() > WINDOW) {
            failures.update { it - address }
            return false
        }
        return failure.count >= MAX_FAILURES
    }

    fun recordFailure(address: String) {
        failures.update { map ->
            val old = map[address]?.takeIf { it.since.elapsedNow() <= WINDOW }
            map + (address to Failure((old?.count ?: 0) + 1, old?.since ?: TimeSource.Monotonic.markNow()))
        }
    }

    fun clear(address: String) {
        failures.update { it - address }
    }

    private companion object {
        val WINDOW = 5.minutes
        const val MAX_FAILURES = 3
    }
}

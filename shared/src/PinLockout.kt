package org.percin.ultimatelink

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Başarısız PIN isteklerini sınırlar: 5 dakika içinde aynı adresten 3, tüm adreslerden toplam 10. Toplam sınır, ağda çok
 * sayıda adres kullanan birini durdurur. Güvenilen cihazlar PIN sormadığından bundan etkilenmez.
 */
internal class PinLockout(private val clock: TimeSource = TimeSource.Monotonic) {
    private class Failure(val address: String, val at: TimeMark)

    private val failures = MutableStateFlow<List<Failure>>(emptyList())

    fun isLockedOut(address: String): Boolean {
        val recent = failures.value.filter { it.at.elapsedNow() <= WINDOW }
        return recent.size >= MAX_TOTAL || recent.count { it.address == address } >= MAX_PER_ADDRESS
    }

    /** [pending] adresinin son 5 dakikada başarısız isteği var, [newcomer] adresinin yoksa bekleyen isteğin yerini alabilir. */
    fun mayReplace(pending: String, newcomer: String): Boolean = hasFailed(pending) && !hasFailed(newcomer)

    private fun hasFailed(address: String): Boolean =
        failures.value.any { it.address == address && it.at.elapsedNow() <= WINDOW }

    fun recordFailure(address: String) {
        failures.update { list ->
            (list.filter { it.at.elapsedNow() <= WINDOW } + Failure(address, clock.markNow())).takeLast(MAX_TOTAL)
        }
    }

    fun clear(address: String) {
        failures.update { list -> list.filterNot { it.address == address } }
    }

    companion object {
        val WINDOW = 5.minutes
        const val MAX_PER_ADDRESS = 3
        const val MAX_TOTAL = 10
    }
}

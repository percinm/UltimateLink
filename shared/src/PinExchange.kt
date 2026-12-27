package org.percin.ultimatelink

import org.percin.ultimatelink.protocol.Message
import org.percin.ultimatelink.protocol.PinCommit
import org.percin.ultimatelink.protocol.PinReveal

/**
 * PIN'in iki tarafta aynı olduğunu, PIN'i (ya da çevrimdışı denenebilecek bir türevini) açığa çıkarmadan doğrular.
 *
 * Tek bir `HMAC(PIN, kanal)` kanıtı yetmez: aradaki kişi kanıtı alıp 1 milyon PIN'i saniyeler içinde deneyebilir. Burada
 * her turda yalnızca BİR rakam doğrulanır ve iki taraf da rakamını, karşısındakini görmeden önce taahhüt eder:
 *
 * 1. istemci → `HMAC(nonce, "client|tur|rakam|kanal")`
 * 2. host → `HMAC(nonce, "host|tur|rakam|kanal")`
 * 3. istemci nonce'unu açar, host doğrular (yanlışsa durur, kendi nonce'unu AÇMAZ)
 * 4. host nonce'unu açar, istemci doğrular
 *
 * Aradaki kişi bir turun rakamını ancak o tur için kendi tahminini bağladıktan sonra öğrenir; yanlış tahmin akışı
 * bitirir. Bunun geçerli kalması için her PIN tek denemeliktir: host her yanlışta yeni PIN üretir, istemci de aynı PIN'i
 * ikinci kez kullanmaz ([UsedPins]).
 */
internal class PinExchange(
    private val binding: String,
    private val send: suspend (Message) -> Unit,
    private val receive: suspend () -> Message?,
) {
    enum class HostResult { OK, WRONG, ABORTED }

    sealed interface ClientResult {
        data object Ok : ClientResult

        /** Host'un açtığı değer tutmadı: PIN farklı ya da arada biri var. Bağlantı kapatılmalı. */
        data object Mismatch : ClientResult

        /** Host akışı kesti (yanlış PIN, ret); [message] sıradaki mesajıdır, bağlantı kapandıysa `null`. */
        class Interrupted(val message: Message?) : ClientResult
    }

    suspend fun host(pin: String): HostResult {
        pin.forEachIndexed { round, digit ->
            val theirs = (receive() as? PinCommit)?.takeIf { it.round == round } ?: return HostResult.ABORTED
            val nonce = PlatformStorage.newToken()
            send(PinCommit(round, commitment(nonce, HOST, round, digit)))
            val opened = (receive() as? PinReveal)?.takeIf { it.round == round } ?: return HostResult.ABORTED
            if (!matches(theirs, opened, CLIENT, round, digit)) return HostResult.WRONG
            send(PinReveal(round, nonce))
        }
        return HostResult.OK
    }

    suspend fun client(pin: String): ClientResult {
        pin.forEachIndexed { round, digit ->
            val nonce = PlatformStorage.newToken()
            send(PinCommit(round, commitment(nonce, CLIENT, round, digit)))
            val reply = receive()
            val theirs = (reply as? PinCommit)?.takeIf { it.round == round } ?: return ClientResult.Interrupted(reply)
            send(PinReveal(round, nonce))
            val second = receive()
            val opened = (second as? PinReveal)?.takeIf { it.round == round } ?: return ClientResult.Interrupted(second)
            if (!matches(theirs, opened, HOST, round, digit)) return ClientResult.Mismatch
        }
        return ClientResult.Ok
    }

    private fun matches(commit: PinCommit, reveal: PinReveal, role: String, round: Int, digit: Char): Boolean =
        reveal.nonce.length in MIN_NONCE..MAX_NONCE &&
            TrustStore.sameToken(commitment(reveal.nonce, role, round, digit), commit.commitment)

    private fun commitment(nonce: String, role: String, round: Int, digit: Char): String =
        Hmac.hex(Hmac.hmacSha256(nonce.encodeToByteArray(), "pin4|$role|$round|$digit|$binding".encodeToByteArray()))

    companion object {
        const val PIN_LENGTH = 6
        private const val CLIENT = "client"
        private const val HOST = "host"

        // HMAC 64 bayttan uzun anahtarı özetler, kısasını sıfırla doldurur; sabit aralık belirsizliği önler.
        private const val MIN_NONCE = 32
        private const val MAX_NONCE = 64

        /** 6 haneli PIN; platformun güvenli rastgele UUID'lerinden türetilir (kotlin.random güvenli değildir). */
        fun newPin(): String {
            val seed = Hmac.sha256(PlatformStorage.newToken().encodeToByteArray())
            var number = 0L
            for (i in 0 until 6) number = (number shl 8) or (seed[i].toLong() and 0xff)
            return (number % 1_000_000L).toString().padStart(PIN_LENGTH, '0')
        }
    }
}

/**
 * İstemcide denenmiş son PIN'ler. Aynı PIN'i ikinci kez kullanmak, sahte "PIN yanlış" yanıtlarıyla rakamları teker teker
 * toplayan birine yardım eder; gerçek host her denemede yeni PIN gösterir. Tek coroutine'den kullanılır.
 */
internal class UsedPins {
    private val recent = ArrayDeque<String>()

    /** PIN ilk kez kullanılıyorsa kaydedip `true` döner. */
    fun claim(pin: String): Boolean {
        if (pin in recent) return false
        recent.addLast(pin)
        if (recent.size > 16) recent.removeFirst()
        return true
    }
}

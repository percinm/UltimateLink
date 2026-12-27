package org.percin.ultimatelink

import kotlin.test.Test
import kotlin.test.assertEquals

class HmacTest {
    @Test
    fun sha256KnownVectors() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Hmac.hex(Hmac.sha256(ByteArray(0))))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Hmac.hex(Hmac.sha256("abc".encodeToByteArray())))
    }

    /** Her uzunlukta (blok sınırları dahil) JDK ile aynı sonuç. */
    @Test
    fun hmacMatchesJdk() {
        for (size in 1..200) {
            val key = ByteArray(size) { (it * 7 + size).toByte() }
            val data = ByteArray(size * 3 % 211) { (it * 13).toByte() }
            val mac = javax.crypto.Mac.getInstance("HmacSHA256").apply { init(javax.crypto.spec.SecretKeySpec(key, "HmacSHA256")) }
            assertEquals(Hmac.hex(mac.doFinal(data)), Hmac.hex(Hmac.hmacSha256(key, data)), "uzunluk $size")
        }
    }
}

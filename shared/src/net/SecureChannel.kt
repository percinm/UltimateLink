package org.percin.ultimatelink.net

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.AES
import dev.whyoleg.cryptography.algorithms.EC
import dev.whyoleg.cryptography.algorithms.ECDH
import dev.whyoleg.cryptography.operations.AuthenticatedCipher
import org.percin.ultimatelink.Hmac

/**
 * Bir bağlantı için geçici ECDH (P-256) anlaşması. Her taraf yeni bir anahtar çifti üretir, genel anahtarları değiştirir;
 * ham ortak sır doğrudan kullanılmaz, HKDF-SHA256 ile yön başına ayrı AES-256-GCM anahtarına dönüştürülür.
 */
internal class KeyAgreement private constructor(
    /** Karşıya gönderilen genel anahtar (RAW, 65 bayt). */
    val publicKey: ByteArray,
    private val ecdh: ECDH,
    private val privateKey: ECDH.PrivateKey,
) {
    companion object {
        /** Kütüphanenin anahtar üretimi askıya alan (suspend) bir çağrı olduğundan oluşturma da suspend. */
        suspend fun create(): KeyAgreement {
            val ecdh = CryptographyProvider.Default.get(ECDH)
            val pair = ecdh.keyPairGenerator(EC.Curve.P256).generateKey()
            val publicKey = pair.publicKey.encodeToByteArray(EC.PublicKey.Format.RAW)
            return KeyAgreement(publicKey, ecdh, pair.privateKey)
        }
    }

    private suspend fun sharedWith(peer: ByteArray): ByteArray {
        val peerKey = ecdh.publicKeyDecoder(EC.Curve.P256).decodeFromByteArray(EC.PublicKey.Format.RAW, peer)
        return privateKey.sharedSecretGenerator().generateSharedSecretToByteArray(peerKey)
    }

    /** [clientPublic] ve [hostPublic] iki tarafta da aynı sırayla verilmelidir (tuz = ikisinin birleşimi). */
    suspend fun complete(peerPublic: ByteArray, isClient: Boolean, clientPublic: ByteArray, hostPublic: ByteArray): ChannelCrypto {
        val secret = sharedWith(peerPublic)
        val salt = Hmac.sha256(clientPublic + hostPublic)
        val toHost = Hmac.hkdf32(secret, salt, "ultimatelink v3 client->host")
        val toClient = Hmac.hkdf32(secret, salt, "ultimatelink v3 host->client")
        val binding = Hmac.hkdf32(secret, salt, "ultimatelink v3 channel binding")
        val sas = Hmac.hkdf32(secret, salt, "ultimatelink v3 verification code")
        return ChannelCrypto.create(
            sendKey = if (isClient) toHost else toClient,
            receiveKey = if (isClient) toClient else toHost,
            sendDirection = if (isClient) 0 else 1,
            binding = Hmac.hex(binding),
            verificationCode = sasDigits(sas),
        )
    }

    private fun sasDigits(bytes: ByteArray): String {
        var v = 0L
        for (i in 0 until 4) v = (v shl 8) or (bytes[i].toLong() and 0xff)
        val six = (v % 1_000_000L).toInt().toString().padStart(6, '0')
        return six.substring(0, 3) + " " + six.substring(3)
    }
}

/**
 * Kurulmuş şifreli kanal. Paketler AES-256-GCM ile korunur; kütüphane her pakete rastgele IV ekler.
 * İlişkili veri = yön + paket sayacı: tekrar oynatma, yeniden sıralama ve yönü değiştirme doğrulamada düşer.
 */
internal class ChannelCrypto private constructor(
    private val sendCipher: AuthenticatedCipher,
    private val receiveCipher: AuthenticatedCipher,
    private val sendDirection: Int,
    /** İki tarafta aynı olan, kanala özel değer: güvenilen cihaz kanıtına katılır (aradaki adam ikinci bir kanal kurar). */
    val binding: String,
    /** İki ekranda karşılaştırılacak 6 haneli kod ("123 456"): aradaki adam varsa farklı çıkar. */
    val verificationCode: String,
) {
    companion object {
        suspend fun create(
            sendKey: ByteArray,
            receiveKey: ByteArray,
            sendDirection: Int,
            binding: String,
            verificationCode: String,
        ): ChannelCrypto {
            val aes = CryptographyProvider.Default.get(AES.GCM)
            val send = aes.keyDecoder().decodeFromByteArray(AES.Key.Format.RAW, sendKey).cipher()
            val receive = aes.keyDecoder().decodeFromByteArray(AES.Key.Format.RAW, receiveKey).cipher()
            return ChannelCrypto(send, receive, sendDirection, binding, verificationCode)
        }
    }

    private var sendCounter = 0L
    private var receiveCounter = 0L

    /** Yalnızca gönderim kilidi altında çağrılır. */
    suspend fun encrypt(plain: ByteArray): ByteArray {
        val aad = associatedData(sendDirection, sendCounter++)
        return sendCipher.encrypt(plaintext = plain, associatedData = aad)
    }

    /** Yalnızca tek okuyucudan çağrılır. Doğrulama başarısız olursa istisna fırlatır. */
    suspend fun decrypt(packet: ByteArray): ByteArray {
        val aad = associatedData(1 - sendDirection, receiveCounter)
        val plain = receiveCipher.decrypt(ciphertext = packet, associatedData = aad)
        receiveCounter++
        return plain
    }

    private fun associatedData(direction: Int, counter: Long): ByteArray {
        val aad = ByteArray(9)
        aad[0] = direction.toByte()
        for (i in 0 until 8) aad[1 + i] = (counter ushr (56 - 8 * i)).toByte()
        return aad
    }
}

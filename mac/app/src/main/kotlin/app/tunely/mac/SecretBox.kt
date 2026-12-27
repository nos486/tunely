package app.tunely.mac

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** AES-256-GCM. The result is the nonce's length, the nonce, and the sealed data. */
class SecretBox(private val key: () -> ByteArray) {
    fun encrypt(plain: ByteArray): ByteArray {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key(), "AES"), GCMParameterSpec(128, iv)) }
        return byteArrayOf(iv.size.toByte()) + iv + c.doFinal(plain)
    }

    fun decrypt(data: ByteArray): ByteArray {
        val n = data[0].toInt()
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(key(), "AES"), GCMParameterSpec(128, data, 1, n)) }
        return c.doFinal(data, 1 + n, data.size - 1 - n)
    }

    private companion object {
        const val TRANSFORM = "AES/GCM/NoPadding"
    }
}

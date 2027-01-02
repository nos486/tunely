package app.tunely.data

import app.tunely.xray.BadLinkException
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * A link that holds more than one connection, as text or as a QR code:
 *
 *     tunely://<kind>/<base64url of the packed text>
 *     tunely://locked/<base64url of salt, nonce and the encrypted "kind/packed text">
 *
 * A locked one opens only with the code that was made with it, which goes to the other person another way.
 */
object SealedLink {
    const val BRIDGE = "bridge"
    const val TUNNELS = "tunnels"
    const val RULES = "rules"
    private const val LOCKED = "locked"

    /** What a QR code can hold that a phone's camera still reads. */
    const val QR_MAX = 2200

    class Opened(val kind: String, val text: String)

    private val one = Regex("""(?:tunely://|#)($BRIDGE|$TUNNELS|$RULES|$LOCKED)/([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)
    private val random = SecureRandom()

    /** The first such link in [text], which may be a whole message around it, or null. */
    fun find(text: String): String? = one.find(text)?.let { "tunely://${it.groupValues[1].lowercase()}/${it.groupValues[2]}" }

    fun isOne(text: String): Boolean = one.matchesAt(text.trim(), 0)

    fun isLocked(link: String): Boolean = link.startsWith("tunely://$LOCKED/")

    fun make(kind: String, text: String, code: String? = null): String {
        val packed = pack(text.encodeToByteArray())
        if (code == null) return "tunely://$kind/${b64(packed)}"
        val salt = ByteArray(16).also(random::nextBytes)
        val nonce = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keyOf(code, salt), GCMParameterSpec(128, nonce))
        return "tunely://$LOCKED/${b64(salt + nonce + cipher.doFinal("$kind/".encodeToByteArray() + packed))}"
    }

    /** What is in [link]. Throws [BadLinkException], also when the [code] is missing or wrong. */
    fun open(link: String, code: String? = null): Opened {
        val m = one.matchEntire(link.trim()) ?: throw BadLinkException("This link is damaged. Copy all of it")
        val kind = m.groupValues[1].lowercase()
        val data = runCatching { Base64.getUrlDecoder().decode(m.groupValues[2]) }.getOrNull() ?: throw BadLinkException("This link is damaged. Copy all of it")
        if (kind != LOCKED) return Opened(kind, unpack(data, 0))
        if (data.size < 45) throw BadLinkException("This link is damaged. Copy all of it")
        if (code.isNullOrBlank()) throw BadLinkException("This link needs its code")
        val plain = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, keyOf(code, data.copyOf(16)), GCMParameterSpec(128, data, 16, 12))
            cipher.doFinal(data, 28, data.size - 28)
        } catch (_: Exception) {
            throw BadLinkException("The code is wrong, or a part of the link is missing")
        }
        val slash = plain.indexOf('/'.code.toByte())
        return Opened(plain.decodeToString(0, slash.coerceAtLeast(0)), unpack(plain, slash + 1))
    }

    /** Eight characters that nobody mixes up when they are read out. */
    fun newCode(): String = CharArray(8) { ALPHABET[random.nextInt(ALPHABET.length)] }.concatToString().let { it.take(4) + "-" + it.drop(4) }

    /** As somebody may type it: small letters, without the line, and the letters that [newCode] leaves out. */
    internal fun tidy(code: String): String = code.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }

    private const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    private const val ROUNDS = 300_000
    private const val MOST = 2_000_000

    private fun keyOf(code: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(tidy(code).ifEmpty { "-" }.toCharArray(), salt, ROUNDS, 256)
        return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
    }

    private fun b64(data: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(data)

    private fun pack(data: ByteArray): ByteArray {
        val d = Deflater(Deflater.BEST_COMPRESSION, true)
        try {
            d.setInput(data)
            d.finish()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!d.finished()) out.write(buf, 0, d.deflate(buf))
            return out.toByteArray()
        } finally {
            d.end()
        }
    }

    private fun unpack(data: ByteArray, from: Int): String {
        val i = Inflater(true)
        try {
            i.setInput(data, from, data.size - from)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!i.finished()) {
                val n = i.inflate(buf)
                if (n == 0 && (i.needsInput() || i.needsDictionary()) || out.size() > MOST) throw BadLinkException("This link is damaged. Copy all of it")
                out.write(buf, 0, n)
            }
            return out.toByteArray().decodeToString()
        } catch (e: java.util.zip.DataFormatException) {
            throw BadLinkException("This link is damaged. Copy all of it")
        } finally {
            i.end()
        }
    }
}

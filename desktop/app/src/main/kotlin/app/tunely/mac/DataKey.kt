package app.tunely.mac

import app.tunely.data.LogBus
import com.sun.jna.platform.win32.Crypt32Util
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import java.util.Base64

/**
 * The key for the saved connections, made on first use. Windows seals it for this user, in a file
 * (DPAPI). On Linux it is in the desktop's keyring, or, where there is none, in a file that only this
 * user can read.
 */
class SavedKey(
    private val files: File,
    private val windows: Boolean = Os.windows,
    private val seal: (ByteArray) -> ByteArray = { Crypt32Util.cryptProtectData(it) },
    private val unseal: (ByteArray) -> ByteArray = { Crypt32Util.cryptUnprotectData(it) },
    private val secretTool: (args: List<String>, input: String) -> Finished = { args, input -> run("secret-tool", *args.toTypedArray(), input = input, timeoutSec = 60) },
) {
    private val file = File(files, "key")

    /** What the key protects. While it exists, a missing key is an error: a new one could not open it. */
    private val vault = File(files, "vault.bin")

    @get:Synchronized
    val bytes: ByteArray by lazy {
        if (file.exists()) read() else if (windows) create(::write) else keyring()
    }

    private fun read(): ByteArray = if (!windows) Base64.getDecoder().decode(file.readText().trim()) else try {
        unseal(file.readBytes())
    } catch (e: Exception) {
        throw IOException("Windows did not open Tunely's key: ${e.message}")
    }

    private fun write(key: ByteArray) {
        val new = File(files, "key.new")
        Os.createPrivate(new)
        new.writeBytes(if (windows) seal(key) else Base64.getEncoder().encode(key))
        if (!new.renameTo(file)) throw IOException("Tunely's key could not be saved in $files")
    }

    private fun keyring(): ByteArray {
        val found = runCatching { secretTool(listOf("lookup") + NAME, "") }.getOrNull()
        // It says nothing at all when it has no such key, and why when there is no keyring.
        if (found?.code == 0 && found.output.isNotEmpty()) return Base64.getDecoder().decode(found.output)
        if (vault.exists()) throw IOException("The keyring did not give Tunely its key. ${found?.output?.take(200) ?: "secret-tool is missing"}".trim())
        return create { key ->
            val text = Base64.getEncoder().encodeToString(key)
            runCatching { secretTool(listOf("store", "--label=Tunely saved connections") + NAME, text) }
            val check = runCatching { secretTool(listOf("lookup") + NAME, "") }.getOrNull()
            if (check?.output != text) {
                LogBus.i(null, "There is no keyring here, so the key of the saved connections is in a file that only you can read")
                write(key)
            }
        }
    }

    private fun create(save: (ByteArray) -> Unit): ByteArray {
        if (vault.exists()) throw IOException("Tunely's key is not in $files any more")
        return ByteArray(32).also { SecureRandom().nextBytes(it) }.also(save)
    }

    private companion object {
        val NAME = listOf("application", "tunely", "use", "saved-connections")
    }
}

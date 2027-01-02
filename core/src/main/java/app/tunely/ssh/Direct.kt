package app.tunely.ssh

import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.Session
import java.io.InputStream
import java.io.OutputStream
import kotlin.concurrent.thread

/** How long one side may say nothing after the other has ended. Without it, one that never answers would stay open for good. */
internal const val HALF_OPEN_MS = 120_000L

/**
 * Opens a connection through the SSH server to [host], and sends it what comes from [input]. What it answers goes to [out].
 *
 * The end of [input] only says that nothing more comes. JSch, given the input itself, closes the connection then,
 * and what is still on its way back is lost.
 */
internal fun openDirect(session: Session, host: String, port: Int, input: InputStream, out: OutputStream, timeoutMs: Int): ChannelDirectTCPIP {
    val heard = Heard(out)
    val ch = session.openChannel("direct-tcpip") as ChannelDirectTCPIP
    ch.setHost(host)
    ch.setPort(port)
    ch.setOutputStream(heard)
    val to = try {
        ch.connect(timeoutMs)
        ch.outputStream
    } catch (e: Exception) {
        ch.disconnect()
        throw e
    }
    thread(name = "direct-$host", isDaemon = true) {
        try {
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                to.write(buf, 0, n)
                to.flush()
            }
            to.close()
            heard.at = System.nanoTime()
            while (ch.isConnected && (System.nanoTime() - heard.at) / 1_000_000 < HALF_OPEN_MS) Thread.sleep(500)
        } catch (_: Exception) {
        }
        // Does nothing if the server closed it, which it does once both sides have ended.
        ch.disconnect()
    }
    return ch
}

/** Knows when something last came. */
private class Heard(private val out: OutputStream) : OutputStream() {
    @Volatile var at = System.nanoTime()

    override fun write(b: Int) {
        at = System.nanoTime()
        out.write(b)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        at = System.nanoTime()
        out.write(b, off, len)
    }

    override fun flush() = out.flush()
    override fun close() = out.close()
}

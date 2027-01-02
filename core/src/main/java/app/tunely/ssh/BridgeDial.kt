package app.tunely.ssh

import app.tunely.data.BridgeDoor
import app.tunely.vpn.Socks5Client
import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.Session
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.SequenceInputStream
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The server is there, and the phone that gives internet is not. */
class BridgeOffline : IOException("The other phone is not connected")

/** The side of a [app.tunely.data.Bridge] that uses it: connections through the SSH server into the other phone's SOCKS5. */
internal object BridgeDial {
    private const val OPEN_MS = 15_000
    private const val HELLO_MS = 10_000L
    private const val REPLY_MS = 35_000L

    /** Whether the other phone answers. Throws [BridgeOffline] if not. */
    fun check(session: Session, door: BridgeDoor) {
        val answer = Answer(null) {}
        val silence = Silence()
        val ch = channel(session, door, after(hello(door), silence), answer)
        try {
            if (!answer.greeted.await(HELLO_MS, TimeUnit.MILLISECONDS) || !answer.welcome) throw BridgeOffline()
        } finally {
            ch.disconnect()
            silence.close()
        }
    }

    /**
     * Connects [input] and [out], the two halves of a program's connection, to [host]. Returns null when that worked,
     * and then [reply] got 0 before anything else went to [out]. Otherwise it got a SOCKS5 error.
     *
     * All that the other phone has to hear is sent at once. Each answer it would be waited for takes as long as the way there and back.
     */
    fun open(session: Session, door: BridgeDoor, host: String, port: Int, input: InputStream, out: OutputStream, reply: (Int) -> Unit): IOException? {
        val answer = Answer(out) { reply(0) }
        val ch = try {
            channel(session, door, after(hello(door) + request(host, port), input), answer)
        } catch (e: BridgeOffline) {
            runCatching { reply(1) }
            return e
        }
        val problem = when {
            !answer.greeted.await(HELLO_MS, TimeUnit.MILLISECONDS) || !answer.welcome -> BridgeOffline()
            !answer.done.await(REPLY_MS, TimeUnit.MILLISECONDS) -> IOException("the other phone got no answer")
            answer.code != 0 -> IOException("the other phone could not open it")
            else -> return null
        }
        // Before the channel goes, which closes the connection.
        runCatching { reply(if (problem is BridgeOffline) 1 else 5) }
        ch.disconnect()
        return problem
    }

    private fun channel(session: Session, door: BridgeDoor, input: InputStream, out: OutputStream): ChannelDirectTCPIP = try {
        openDirect(session, "127.0.0.1", door.port, input, out, OPEN_MS)
    } catch (e: Exception) {
        throw BridgeOffline().initCause(e)
    }

    /** First [start] and then [rest], which stays open at its end: closing it closes the program's connection, also for what is still to come back. */
    private fun after(start: ByteArray, rest: InputStream): InputStream =
        SequenceInputStream(ByteArrayInputStream(start), object : FilterInputStream(rest) { override fun close() {} })

    /** The greeting and the password. The user's name says nothing. */
    private fun hello(door: BridgeDoor): ByteArray {
        val secret = door.secret.toByteArray()
        return byteArrayOf(5, 1, 2, 1, 1, 't'.code.toByte(), secret.size.toByte()) + secret
    }

    private fun request(host: String, port: Int): ByteArray {
        val req = ByteArrayOutputStream()
        req.write(byteArrayOf(5, 1, 0))
        if (Socks5Client.isIpLiteral(host)) {
            val a = InetAddress.getByName(host).address
            req.write(if (a.size == 4) 1 else 4)
            req.write(a)
        } else {
            val name = host.toByteArray(Charsets.US_ASCII)
            req.write(3)
            req.write(name.size)
            req.write(name)
        }
        req.write(port shr 8)
        req.write(port and 0xFF)
        return req.toByteArray()
    }

    /** Takes the other phone's answers off the front of what it sends; the rest goes on to [out]. */
    private class Answer(private val out: OutputStream?, private val onOpen: () -> Unit) : OutputStream() {
        private val head = ByteArray(14)
        private var got = 0

        /** It answered, rightly if [welcome]. */
        val greeted = CountDownLatch(1)
        @Volatile var welcome = false
        /** It said whether it reached the target, which [code] has. */
        val done = CountDownLatch(1)
        @Volatile var code = -1

        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(b: ByteArray, off: Int, len: Int) {
            var i = off
            while (got < head.size && i < off + len) {
                head[got++] = b[i++]
                if (got == 4) {
                    welcome = head[0] == 5.toByte() && head[1] == 2.toByte() && head[3] == 0.toByte()
                    greeted.countDown()
                }
                if (got == head.size) {
                    code = head[5].toInt() and 0xFF
                    if (code == 0) onOpen()
                    done.countDown()
                }
            }
            if (i < off + len && code == 0) out?.write(b, i, off + len - i)
        }

        override fun flush() {
            if (code == 0) out?.flush()
        }

        override fun close() {
            greeted.countDown()
            done.countDown()
            // With an error, the program is told before its connection ends.
            if (code == 0) out?.close()
        }
    }

    /** Says nothing, and doesn't end either until it is closed. */
    private class Silence : InputStream() {
        private val closed = CountDownLatch(1)
        override fun read(): Int {
            closed.await()
            return -1
        }
        override fun close() = closed.countDown()
    }
}

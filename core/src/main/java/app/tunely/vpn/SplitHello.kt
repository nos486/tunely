package app.tunely.vpn

import java.io.IOException
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/**
 * Gets past a network that blocks sites by the name in the first message of a TLS connection, as
 * Jigsaw's Intra does (its `split/retrier.go`): when a site doesn't answer that message, or the connection
 * is cut, it is opened once more, and the message is sent in two TLS records and two packets. What reads only
 * one of them doesn't see the name. Sites themselves put them together again; TLS allows it.
 *
 * Other than Intra, the cut goes through the name itself where that is found, and a site that needed it gets
 * it at once for a while, instead of being waited for each time.
 */
object SplitHello {
    private const val WAIT_MS = 1_200
    private const val SPLIT_WAIT_MS = 10_000
    private const val KEEP_MS = 30 * 60_000L
    private const val MAX_KNOWN = 1_000
    /** As Intra: the first part is this long at most when there is no name to cut. */
    private const val MAX_FIRST = 64

    /** Sites that answered only that way, and until when that is taken for granted. */
    private val known = ConcurrentHashMap<String, Long>()

    /** [socket] is where it goes on, and [reply] what already came from there. */
    class Opened(val socket: Socket, val reply: ByteArray)

    /** The two records that [first] becomes, or null if it isn't the start of a TLS connection. */
    fun cut(first: ByteArray): List<ByteArray>? {
        if (first.size < 7 || first[0].toInt() != 22 || first[1].toInt() != 3 || first[5].toInt() != 1) return null
        val length = u16(first, 3)
        val end = minOf(first.size, 5 + length)
        val name = TlsHello.nameAt(first)
        val at = if (name != null) (name.first + name.last + 1) / 2 else Random.nextInt(6, MAX_FIRST + 1).coerceAtMost(first.size / 2)
        if (at !in 6 until end) return null
        fun record(size: Int) = byteArrayOf(first[0], first[1], first[2], (size shr 8).toByte(), size.toByte())
        // What comes after this record, if anything, stays as it is.
        return listOf(record(at - 5) + first.copyOfRange(5, at), record(length - (at - 5)) + first.copyOfRange(at, first.size))
    }

    /**
     * Sends [first], the client's first message, over [socket], which took [connectMs] to open, or over a new one
     * from [again]. Throws when nothing gets there. Never waits when [first] is something else than TLS.
     */
    fun send(first: ByteArray, socket: Socket, connectMs: Int, site: String, again: () -> Socket): Opened {
        val parts = cut(first)
        if (parts == null || (known[site] ?: 0) > System.currentTimeMillis()) {
            for (p in parts ?: listOf(first)) write(socket, p)
            return Opened(socket, ByteArray(0))
        }
        val plain = runCatching {
            write(socket, first)
            reply(socket, WAIT_MS + 2 * connectMs)
        }.getOrNull()
        if (plain != null) return Opened(socket, plain)
        runCatching { socket.close() }
        val next = again()
        try {
            for (p in parts) write(next, p)
            val reply = reply(next, SPLIT_WAIT_MS) ?: throw IOException("$site does not answer")
            if (known.size >= MAX_KNOWN) known.clear()
            known[site] = System.currentTimeMillis() + KEEP_MS
            return Opened(next, reply)
        } catch (e: Exception) {
            runCatching { next.close() }
            throw e
        }
    }

    fun forget() = known.clear()

    /** Each goes out as a packet of its own: these sockets don't collect small ones. */
    private fun write(s: Socket, bytes: ByteArray) = s.getOutputStream().run {
        write(bytes)
        flush()
    }

    /** The first that comes, or null if the other side closes. */
    private fun reply(s: Socket, waitMs: Int): ByteArray? {
        s.soTimeout = waitMs
        val buf = ByteArray(16 * 1024)
        val n = s.getInputStream().read(buf)
        s.soTimeout = 0
        return if (n > 0) buf.copyOf(n) else null
    }

    private fun u16(b: ByteArray, i: Int) = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
}

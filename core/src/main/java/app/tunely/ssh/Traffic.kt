package app.tunely.ssh

import app.tunely.data.Net

import com.jcraft.jsch.ServerSocketFactory
import com.jcraft.jsch.SocketFactory
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/** Bytes sent and received on one SSH connection, as they go over the network. */
class TrafficCounter {
    private val _sent = AtomicLong()
    private val _received = AtomicLong()
    val sent: Long get() = _sent.get()
    val received: Long get() = _received.get()

    fun addSent(n: Long) { if (n > 0) _sent.addAndGet(n) }
    fun addReceived(n: Long) { if (n > 0) _received.addAndGet(n) }
}

/**
 * Opens the TCP socket to the first hop and counts every byte through it. All traffic of the
 * tunnel (jump hosts, forwards, VPN) rides on that one socket, so this is the connection's total.
 */
class CountingSocketFactory(
    private val counter: TrafficCounter,
    private val timeoutMs: Int,
) : SocketFactory {
    override fun createSocket(host: String, port: Int): Socket = Net.connect(host, port, timeoutMs)

    override fun getInputStream(socket: Socket): InputStream = CountedInput(socket.getInputStream(), counter::addReceived)

    override fun getOutputStream(socket: Socket): OutputStream = CountedOutput(socket.getOutputStream(), counter::addSent)
}

private class CountedInput(from: InputStream, private val add: (Long) -> Unit) : FilterInputStream(from) {
    override fun read(): Int = super.read().also { if (it >= 0) add(1) }
    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { add(it.toLong()) }
}

private class CountedOutput(to: OutputStream, private val add: (Long) -> Unit) : FilterOutputStream(to) {
    override fun write(b: Int) {
        out.write(b)
        add(1)
    }
    override fun write(b: ByteArray, off: Int, len: Int) {
        out.write(b, off, len)
        add(len.toLong())
    }
}

/** The end on this device of what an SSH server carries: what is read here is sent there. */
fun TrafficCounter.sentFrom(input: InputStream): InputStream = CountedInput(input, ::addSent)
fun TrafficCounter.receivedBy(output: OutputStream): OutputStream = CountedOutput(output, ::addReceived)

private class CountedSocket(private val counter: TrafficCounter) : Socket() {
    override fun getInputStream(): InputStream = counter.sentFrom(super.getInputStream())
    override fun getOutputStream(): OutputStream = counter.receivedBy(super.getOutputStream())
}

/** For the ports of an SSH connection, which JSch serves itself: counts what passes through them, on the side of this device. */
class CountedPorts(private val counter: TrafficCounter) : ServerSocketFactory, SocketFactory {
    override fun createServerSocket(port: Int, backlog: Int, bindAddr: InetAddress): ServerSocket = object : ServerSocket(port, backlog, bindAddr) {
        override fun accept(): Socket = CountedSocket(counter).also(::implAccept)
    }

    override fun createSocket(host: String, port: Int): Socket {
        val s = CountedSocket(counter)
        try {
            s.connect(InetSocketAddress(host, port), CONNECT_MS)
        } catch (e: IOException) {
            s.close()
            throw e
        }
        return s
    }

    override fun getInputStream(socket: Socket): InputStream = socket.getInputStream()
    override fun getOutputStream(socket: Socket): OutputStream = socket.getOutputStream()

    private companion object { const val CONNECT_MS = 10_000 }
}

/** 0 B, 812 B, 4.2 KB, 13 MB, 1.07 GB */
fun formatBytes(bytes: Long): String {
    val b = bytes.coerceAtLeast(0)
    if (b < 1024) return "$b B"
    val units = listOf("KB", "MB", "GB", "TB")
    var v = b / 1024.0
    var i = 0
    while (v >= 1024 && i < units.lastIndex) {
        v /= 1024
        i++
    }
    val text = when {
        v < 10 -> String.format(Locale.US, "%.1f", v)
        v < 100 && i >= 1 -> String.format(Locale.US, "%.1f", v)
        else -> String.format(Locale.US, "%.0f", v)
    }
    return "$text ${units[i]}"
}

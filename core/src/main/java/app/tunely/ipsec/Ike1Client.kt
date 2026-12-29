package app.tunely.ipsec

import app.tunely.tunnel.Dialer
import app.tunely.tunnel.PacketClient
import app.tunely.tunnel.PacketPipe
import app.tunely.tunnel.TunnelAddress
import app.tunely.tunnel.VpnConfigException
import java.io.IOException
import java.net.SocketTimeoutException
import kotlin.concurrent.thread

/**
 * A client for IPsec with IKEv1 that carries IP packets: a pre-shared key, a username and password,
 * and an address from the server. The older of the two kinds of IPsec that FortiClient has.
 */
class Ike1Client(
    private val host: String,
    private val psk: String,
    private val remote: RemoteAccess,
    private val dialer: Dialer,
    /** False when the connection below carries TCP only. */
    private val udpWorks: Boolean = true,
    private val log: (String) -> Unit = {},
) : PacketClient {
    @Volatile private var closed = false
    @Volatile private var udp: IpsecDatagrams? = null
    @Volatile private var failure: Exception? = null
    private val threads = mutableListOf<Thread>()

    override fun connect(): TunnelAddress {
        if (!udpWorks) throw VpnConfigException("IPsec uses UDP, which can't go through SSH. Put a V2Ray connection below it instead")
        if (psk.isEmpty()) throw VpnConfigException("This server needs a pre-shared key")
        val u = IpsecDatagrams(dialer, host, psk, log, remote)
        udp = u
        if (closed) u.close()
        u.connect()
        return u.address!!
    }

    override fun start(pipe: PacketPipe) {
        val u = udp!!
        launch("receive") {
            val buf = ByteArray(1 shl 16)
            while (!closed) {
                val r = try {
                    u.receive(buf)
                } catch (_: SocketTimeoutException) {
                    null
                } ?: continue
                pipe.write(buf, r.first, r.last - r.first + 1)
            }
        }
        launch("send") {
            val at = u.headroom
            val buf = ByteArray(at + 2048 + u.tailroom)
            while (!closed) {
                val n = pipe.read(buf, at, PacketPipe.LONG_MS)
                if (n < 0) return@launch
                if (n == 0) continue
                try {
                    u.send(buf, at, n)
                } catch (_: IOException) {
                    // A full buffer or a moment without network. Whether it lasts shows elsewhere.
                    if (closed) return@launch
                }
            }
        }
    }

    private fun launch(name: String, body: () -> Unit) {
        synchronized(threads) {
            if (closed) return
            threads += thread(isDaemon = true, name = "ikev1-$name") {
                try {
                    body()
                } catch (e: Exception) {
                    if (!closed && failure == null) failure = e
                }
            }
        }
    }

    override fun isAlive(): Boolean = !closed && failure == null
    override val problem: String? get() = failure?.message
    override val ended: Boolean get() = failure is VpnConfigException

    override fun close() {
        closed = true
        runCatching { udp?.close() }
        val all = synchronized(threads) { threads.toList() }
        all.forEach { if (it !== Thread.currentThread()) runCatching { it.join(3000) } }
    }
}

package app.tunely.mac

import app.tunely.vpn.DnsResolver
import app.tunely.vpn.NetExit
import app.tunely.vpn.NetProxy
import java.io.Closeable
import java.io.IOException
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * The way out by another gateway on Windows, which has one table of routes for all programs. So each address that
 * the apps of [gate] connect to gets a route of its own by that gateway, before the connection is made, for as long as
 * one is open. Without that route nothing is sent. What another program sends to the same address meanwhile goes by
 * that gateway too: Windows can't tell them apart.
 */
class Hops(private val gate: Gate, private val hop: (add: Boolean, ip: String) -> Boolean) : NetExit {
    private class Use(var open: Int = 0, var since: Long = 0)

    private val uses = HashMap<String, Use>()

    fun relay(): Relay = Relay(NetProxy(this).start(), { sweep() }, { sweep(all = true) })

    override fun acquire() {
        if (Cards.address(gate.card.name) != gate.card.address) throw IOException("${gate.card.title} is gone")
    }

    override fun release() = Unit
    override fun bind(socket: Socket) = socket.bind(InetSocketAddress(gate.card.address, 0))
    override fun bind(socket: DatagramSocket) = throw IOException("It is tied when it is made")
    override fun datagrams() = DatagramSocket(InetSocketAddress(gate.card.address, 0))

    override fun lookup(host: String): Array<InetAddress> = arrayOf(InetAddress.getByName(DnsResolver.lookupThrough(host, gate.port).first))

    override fun reach(to: InetAddress): Closeable {
        if (to !is Inet4Address) throw IOException("There is only IPv4 here")
        val ip = to.hostAddress
        if (gate.card.reaches(ip)) return Closeable {}
        synchronized(uses) {
            if (uses.size >= MOST) sweep(idleMs = 0)
            if (uses.size >= MOST && ip !in uses) throw IOException("Too many addresses at once")
            // Also if it should be there: Windows forgets routes when a card was away for a moment.
            if (!hop(true, ip)) throw IOException("No route to $ip by ${gate.gateway}")
            uses.getOrPut(ip) { Use() }.open++
        }
        var over = false
        return Closeable {
            synchronized(uses) {
                if (!over) uses[ip]?.let {
                    it.open--
                    it.since = System.currentTimeMillis()
                }
                over = true
            }
        }
    }

    /** Takes the routes away that nobody needs any more, or [all]. */
    private fun sweep(idleMs: Long = IDLE_MS, all: Boolean = false) = synchronized(uses) {
        val now = System.currentTimeMillis()
        uses.entries.removeIf { (ip, u) -> (all || u.open <= 0 && now - u.since >= idleMs) && hop(false, ip).let { true } }
    }

    private companion object {
        const val MOST = 1000
        /** The next connection to the same address is often close behind. */
        const val IDLE_MS = 30_000L
    }
}

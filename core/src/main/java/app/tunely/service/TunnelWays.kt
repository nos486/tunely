package app.tunely.service

import app.tunely.data.AppRoutes
import app.tunely.data.Filters
import app.tunely.data.Net
import app.tunely.data.PortTunnel
import app.tunely.data.SiteRules
import app.tunely.data.Store
import app.tunely.geo.GeoRules
import app.tunely.vpn.DnsResolver
import app.tunely.vpn.ProxyDoor
import app.tunely.vpn.Socks5Client
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

/**
 * Where the internet of a server comes from that gets it through a tunnel ([PortTunnel.givesInternet]): direct, by
 * one connection, or by whichever is the VPN, and for some sites another way. If that way is not there, nothing gets
 * through: it never goes another one instead.
 */
object TunnelWays {
    private class Open(val tunnel: String, val host: String, val port: Int, val way: String)

    private val open = ConcurrentHashMap<Socket, Open>()

    /** The way of [t] to [host], a name or an address: [AppRoutes.DIRECT], [AppRoutes.BLOCK], [SiteRules.VPN] or a connection's id. */
    fun wayOf(t: PortTunnel, host: String, port: Int): String {
        val rules = t.rules.filter { it.on }
        if (rules.isEmpty()) return t.exit
        val literal = Socks5Client.isIpLiteral(host)
        val name = host.takeIf { !literal }
        val filters = Filters(rules.filter { it.site.isEmpty() }.map { it.filter })
        // Asked for by the way that it takes otherwise, so that nobody there sees it.
        val ip = if (literal) host else if (filters.needsAddress(name, port, true)) addressOf(host, t.exit) else null
        filters.find(name, ip, port)?.let { return it.target }
        val site = GeoRules.siteOf(name, ip, rules.map { it.site }.filter { it.isNotEmpty() })
        return rules.firstOrNull { it.site.isNotEmpty() && it.site == site }?.target ?: t.exit
    }

    private fun addressOf(name: String, way: String): String? = runCatching {
        if (way == AppRoutes.DIRECT) Net.resolve(name).hostAddress
        else portOf(way).takeIf { it > 0 }?.let { DnsResolver.lookupAt("tcp://1.1.1.1", name, it) }
    }.getOrNull()

    /** The proxy of the connection behind [way], or 0 while it is not up. */
    private fun portOf(way: String): Int =
        if (way == SiteRules.VPN) TunnelHub.vpnPort() else TunnelHub.get(way)?.takeIf { it.phase == Phase.CONNECTED }?.proxyPort ?: 0

    /**
     * A connection to [host] for the tunnel [id], as its settings are now. Give it back with [closed]. With
     * [outsideOnly], not to this device itself and not to what is on its networks: that is nobody else's business.
     */
    fun connect(id: String?, host: String, port: Int, outsideOnly: Boolean = false): Socket {
        val t = Store.vault.value.tunnels.firstOrNull { it.id == id } ?: throw IOException("The tunnel was deleted")
        if (outsideOnly && Outside.refuses(host)) throw IOException("It is not on the internet")
        val way = wayOf(t, host, port)
        val s = when (way) {
            AppRoutes.BLOCK -> throw IOException("A rule of this tunnel blocks it")
            // By the address that was looked at: a second look-up could give another one.
            AppRoutes.DIRECT -> if (outsideOnly) Net.connect(Outside.resolve(host), port, DIRECT_MS) else Net.connect(host, port, DIRECT_MS)
            else -> {
                val up = portOf(way)
                if (up == 0) throw IOException(if (way == SiteRules.VPN) "The VPN is off" else "${Store.profile(way)?.displayName ?: "Its connection"} is not connected")
                Socks5Client.connect(up, host, port, PROXY_MS).apply { soTimeout = 0 }
            }
        }
        open[s] = Open(t.id, host, port, way)
        return s
    }

    fun closed(s: Socket) {
        open -= s
    }

    /** Ends what goes another way than it would now. Whoever it belongs to connects again, by the new one. */
    fun recheck() {
        if (open.isEmpty()) return
        val tunnels = Store.vault.value.tunnels.associateBy { it.id }
        open.forEach { (s, o) ->
            val t = tunnels[o.tunnel]
            if (t == null || runCatching { wayOf(t, o.host, o.port) }.getOrNull() != o.way) {
                open -= s
                runCatching { s.close() }
            }
        }
    }

    private const val DIRECT_MS = 10_000
    private const val PROXY_MS = 20_000
}

/** What is on the internet, and not on a device's own networks. */
internal object Outside {
    /** What [host] says already without a look-up. */
    fun refuses(host: String): Boolean {
        val h = host.trimEnd('.').lowercase()
        if (ProxyDoor.isHere(h)) return true
        return Socks5Client.isIpLiteral(h) && isLocal(InetAddress.getByName(h))
    }

    fun resolve(host: String): String {
        val a = Net.resolve(host)
        if (isLocal(a)) throw IOException("It is not on the internet")
        return a.hostAddress ?: throw IOException("No address")
    }

    fun isLocal(a: InetAddress): Boolean {
        if (a.isAnyLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress) return true
        val b = a.address.map { it.toInt() and 0xFF }
        return if (b.size == 4) b[0] == 0 || b[0] >= 240 || b[0] == 100 && b[1] in 64..127 || b[0] == 198 && b[1] in 18..19
        // Private ones, and IPv4 addresses inside of IPv6 ones.
        else b[0] and 0xFE == 0xFC || b[0] == 0 && b[1] == 0x64 && b[2] == 0xFF && b[3] == 0x9B || b.take(12).all { it == 0 }
    }
}

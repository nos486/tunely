package app.tunely.data

import app.tunely.service.OnNet
import app.tunely.vpn.VpnConfig
import java.net.InetAddress
import java.nio.ByteBuffer

/**
 * The private networks behind the VPNs that run: of a VPN whose gateway is 192.168.1.1, also 192.168.1.13.
 * They go through that VPN ([Vault.vpnNetsOn]), though private addresses otherwise stay on the local network.
 */
object VpnNets {
    /** Each becomes a route of the device. */
    private const val MOST = 64

    /** As many addresses as 10.0.0.0/8. A list with more is about the internet, which is the VPN's own business. */
    private const val WIDEST = 1L shl 24

    private val PRIVATE = VpnConfig.PRIVATE_V4.mapNotNull(SiteText::range)

    /**
     * The private networks of a VPN that gave this device the address [ip]: those that the server [told] of, as
     * 10.0.0.0/8, its DNS servers, and the usual 256 addresses around [ip], since many servers tell nothing.
     */
    fun of(ip: String, dns: List<String>, told: List<String>): List<String> {
        val all = (told + "$ip/24" + dns).mapNotNull(SiteText::range).filter { r -> PRIVATE.any { r.first in it && r.last in it } }
            .distinct().sortedWith(compareBy({ -it.size }, { it.first }))
        // Without those that a wider one has in it.
        return all.filterIndexed { i, r -> all.take(i).none { r.first in it && r.last in it } }.take(MOST).map(::text)
    }

    /** The networks among the [sites] of the user's lists. What is no network in itself, as 10.0.0.5-10.0.0.9, becomes several. */
    fun networks(sites: List<String>): List<String> = sites.mapNotNull(SiteText::range).filter { it.size <= WIDEST }.flatMap { r ->
        buildList {
            var at = r.first
            while (at <= r.last) {
                var size = if (at == 0L) WIDEST else minOf(java.lang.Long.lowestOneBit(at), WIDEST)
                while (at + size - 1 > r.last) size /= 2
                add(text(IpRange(at, at + size - 1)))
                at += size
            }
        }
    }.take(MOST)

    /** 10.0.0.0 with 255.0.0.0 or 8 is "10.0.0.0/8". */
    fun network(address: String, mask: String): String =
        if ('.' in mask) "$address/" + mask.split('.').sumOf { (it.toIntOrNull() ?: 0).countOneBits() } else "$address/$mask"

    private fun text(r: IpRange): String =
        listOf(24, 16, 8, 0).joinToString(".") { "${(r.first shr it) and 0xFF}" } + "/" + (32 - java.lang.Long.numberOfTrailingZeros(r.size))

    private class Ready(val vault: Vault, val nets: List<Pair<IpRange, String>>)

    @Volatile private var ready: Ready? = null

    private fun now(): Ready {
        val v = Store.vault.value
        return ready?.takeIf { it.vault === v } ?: Ready(
            v, v.vpnNetsNow.flatMap { (id, nets) -> nets.mapNotNull(SiteText::range).map { it to id } }.sortedBy { it.first.size },
        ).also { ready = it }
    }

    /** Some network goes to a connection now. */
    val any: Boolean get() = now().nets.isNotEmpty()

    /**
     * The connection whose network [address] is in, or null. Of two, the one that the app has for itself ([own]),
     * then the one with the narrower network. For an app that may only use [net], one that runs over that.
     */
    fun ofAddress(address: ByteArray, own: String? = null, net: NetPin = NetPin.ANY): String? {
        if (address.size != 4) return null
        val now = now()
        if (now.nets.isEmpty()) return null
        val ip = ByteBuffer.wrap(address).int.toLong() and 0xFFFFFFFFL
        val found = now.nets.filter { ip in it.first }.map { it.second }
        return (if (own in found) own else found.firstOrNull())?.takeIf { net == NetPin.ANY || OnNet.portOf(it, net) > 0 }
    }

    fun ofAddress(host: String, own: String?, net: NetPin): String? = ofAddress(InetAddress.getByName(host).address, own, net)
}

/** The networks that go through the connection [id] now, or why there are none. [connected]: it is up. */
fun Vault.netsLine(id: String, connected: Boolean): String {
    val nets = vpnNetsNow.firstOrNull { it.first == id }?.second.orEmpty()
    return when {
        nets.isNotEmpty() -> nets.joinToString(", ") + if (nets.size == 1) " goes through it" else " go through it"
        connected -> "Its server told of no networks. Add a list with your range under Firewall, Rules, and choose this connection for it"
        else -> "The networks behind it show here once it is connected"
    }
}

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

    /** 10.0.0.0 with 255.0.0.0 or 8 is "10.0.0.0/8". */
    fun network(address: String, mask: String): String =
        if ('.' in mask) "$address/" + mask.split('.').sumOf { (it.toIntOrNull() ?: 0).countOneBits() } else "$address/$mask"

    private fun text(r: IpRange): String =
        listOf(24, 16, 8, 0).joinToString(".") { "${(r.first shr it) and 0xFF}" } + "/" + (32 - java.lang.Long.numberOfTrailingZeros(r.size))

    private class Ready(val vault: Vault, val nets: List<Pair<IpRange, String>>)

    @Volatile private var ready: Ready? = null

    /**
     * The connection whose network [address] is in, or null. Of two, the one that the app has for itself ([own]),
     * then the one with the narrower network. For an app that may only use [net], one that runs over that.
     */
    fun ofAddress(address: ByteArray, own: String? = null, net: NetPin = NetPin.ANY): String? {
        if (address.size != 4) return null
        val v = Store.vault.value
        val now = ready?.takeIf { it.vault === v } ?: Ready(
            v, v.vpnNetsNow.flatMap { (id, nets) -> nets.mapNotNull(SiteText::range).map { it to id } }.sortedBy { it.first.size },
        ).also { ready = it }
        if (now.nets.isEmpty()) return null
        val ip = ByteBuffer.wrap(address).int.toLong() and 0xFFFFFFFFL
        val found = now.nets.filter { ip in it.first }.map { it.second }
        return (if (own in found) own else found.firstOrNull())?.takeIf { net == NetPin.ANY || OnNet.portOf(it, net) > 0 }
    }

    fun ofAddress(host: String, own: String?, net: NetPin): String? = ofAddress(InetAddress.getByName(host).address, own, net)
}

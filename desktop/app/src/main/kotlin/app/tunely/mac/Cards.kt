package app.tunely.mac

import java.io.File
import java.net.Inet4Address
import java.net.InterfaceAddress
import java.net.NetworkInterface

/** The network cards of this PC that are on a network now. */
object Cards {
    fun read(): List<Card> = runCatching { if (Os.windows) windows() else linux() }.getOrDefault(emptyList())

    /** The IPv4 address of the card [name], or null while it is on no network. */
    fun address(name: String): String? = runCatching {
        if (Os.windows) Windows.adapters().firstOrNull { it.name == name && it.up }?.address
        else NetworkInterface.getByName(name)?.takeIf { it.isUp }?.let(::ipv4)?.address?.hostAddress
    }.getOrNull()

    private fun ipv4(i: NetworkInterface): InterfaceAddress? = i.interfaceAddresses.firstOrNull { it.address is Inet4Address }

    private fun windows(): List<Card> {
        val out = Windows.routes().filter { it.isDefault }.sortedBy { it.metric }
        return Windows.adapters().filter { it.up && !it.isTunnel && it.address != null && !it.address.startsWith("127.") && !MacHost.isVirtual("${it.name} ${it.about}") }.map { a ->
            Card(a.name, a.name, windowsKind(a.type, a.about), a.address!!, a.prefix, out.firstOrNull { it.card == a.index }?.gateway, a.dns.ifEmpty { MacNetwork.FALLBACK })
        }
    }

    /** By the number that Windows has for the kind of a card, and what its maker calls it. */
    internal fun windowsKind(type: Int, about: String): CardKind = when {
        type == 71 -> CardKind.WIFI
        type == 243 || type == 244 -> CardKind.MOBILE
        listOf("usb", "ndis", "apple mobile").any { it in about.lowercase() } -> CardKind.USB
        else -> CardKind.CABLE
    }

    private fun linux(): List<Card> {
        val out = gateways(run("ip", "-4", "route", "show", "default").output)
        return NetworkInterface.networkInterfaces().toList().filter { it.isUp && !it.isLoopback && it.name != Helper.TUNNEL && !MacHost.isVirtual(it.name) }.mapNotNull { i ->
            val at = ipv4(i) ?: return@mapNotNull null
            val folder = File("/sys/class/net/${i.name}")
            val kind = linuxKind(i.name, File(folder, "wireless").exists() || File(folder, "phy80211").exists(), folder.canonicalPath) ?: return@mapNotNull null
            val title = when (kind) {
                CardKind.WIFI -> "Wi-Fi"
                CardKind.CABLE -> "Cable"
                CardKind.USB -> "USB network"
                CardKind.MOBILE -> "Mobile modem"
            }
            Card(i.name, title, kind, at.address.hostAddress, at.networkPrefixLength.toInt(), out[i.name], MacNetwork.dnsOf(i.name).ifEmpty { MacNetwork.FALLBACK })
        }
    }

    /** By the card's [name] and the [path] of its device. Null for one that only a program has made. */
    internal fun linuxKind(name: String, wireless: Boolean, path: String): CardKind? = when {
        wireless -> CardKind.WIFI
        name.startsWith("ww") || name.startsWith("ppp") -> CardKind.MOBILE
        "/usb" in path -> CardKind.USB
        "/devices/virtual/" in path -> null
        else -> CardKind.CABLE
    }

    /** By card: where `default via 192.168.1.1 dev wlan0` and the like lead, the ones that Linux prefers. */
    internal fun gateways(routes: String): Map<String, String> = routes.lines().map { it.trim().split(Regex("\\s+")) }
        .filter { it.first() == "default" && "via" in it && "dev" in it }.reversed()
        .associate { it[it.indexOf("dev") + 1] to it[it.indexOf("via") + 1] }
}

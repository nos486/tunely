package app.tunely.mac

import java.net.Inet4Address
import java.net.InterfaceAddress
import java.net.NetworkInterface

/** The network cards of this Mac that are on a network now. */
object Cards {
    /** [ports] is what macOS calls each card, as `networksetup -listallhardwareports` says it. */
    fun read(show: (String) -> String = MacNetwork::scutil, ports: () -> String = { run("/usr/sbin/networksetup", "-listallhardwareports").output }): List<Card> = runCatching {
        val titles = titles(ports())
        val services = run("/usr/sbin/scutil", input = "list State:/Network/Service/[^/]+/IPv4\n").output
        read(show, titles, services) { name -> NetworkInterface.getByName(name)?.takeIf { it.isUp }?.let(::ipv4)?.let { it.address.hostAddress to it.networkPrefixLength.toInt() } }
    }.getOrDefault(emptyList())

    /** The IPv4 address of the card [name], or null while it is on no network. */
    fun address(name: String): String? = runCatching { NetworkInterface.getByName(name)?.takeIf { it.isUp }?.let(::ipv4)?.address?.hostAddress }.getOrNull()

    private fun ipv4(i: NetworkInterface): InterfaceAddress? = i.interfaceAddresses.firstOrNull { it.address is Inet4Address }

    /** Of the [services] that are on now, those with a card of the Mac's own: a VPN has none in [titles]. */
    internal fun read(show: (String) -> String, titles: Map<String, String>, services: String, address: (String) -> Pair<String, Int>?): List<Card> =
        Regex("State:/Network/Service/([^/\\s]+)/IPv4").findAll(services).map { it.groupValues[1] }.mapNotNull { service ->
            val state = show("State:/Network/Service/$service/IPv4")
            val card = MacNetwork.value(state, "InterfaceName") ?: return@mapNotNull null
            val title = titles[card] ?: return@mapNotNull null
            val (at, bits) = address(card) ?: return@mapNotNull null
            Card(card, title, kindOf(title), at, bits, MacNetwork.value(state, "Router"), MacNetwork.dnsOf(service, show))
        }.distinctBy { it.name }.toList()

    internal fun titles(ports: String): Map<String, String> =
        Regex("Hardware Port: (.+)\\s+Device: (\\S+)").findAll(ports).associate { it.groupValues[2] to it.groupValues[1].trim() }

    private fun kindOf(title: String): CardKind = when {
        title == "Wi-Fi" -> CardKind.WIFI
        "USB" in title || "iPhone" in title || "iPad" in title -> CardKind.USB
        else -> CardKind.CABLE
    }
}

package app.tunely.mac

import app.tunely.vpn.VpnConfig
import java.io.File

/** The network that this PC is on: its card, such as Ethernet or wlan0, and the DNS servers it gave. */
data class MacNetwork(val card: String, val dns: List<String>) {
    companion object {
        private val ipv4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")
        internal val FALLBACK = listOf("1.1.1.1", "8.8.8.8")

        /** The DNS servers of a card, for while Tunely's own server hides them. */
        @Volatile private var last: MacNetwork? = null

        /** Null while there is none. Tunely's own tunnel does not count. */
        fun read(): MacNetwork? = if (Os.windows) windows() else linux()

        private fun windows(): MacNetwork? {
            val cards = Windows.adapters()
            val main = Windows.routes().filter { it.isDefault }.sortedBy { it.metric }
                .firstNotNullOfOrNull { r -> cards.firstOrNull { it.index == r.card && it.up && it.name != Helper.TUNNEL } } ?: return null
            return MacNetwork(main.name, main.dns.ifEmpty { FALLBACK })
        }

        private fun linux(): MacNetwork? {
            val card = defaultCard(run("ip", "-4", "route", "show", "default").output) ?: return null
            val dns = dnsOf(card).ifEmpty { servers(runCatching { File("/etc/resolv.conf").readLines() }.getOrDefault(emptyList()).filter { it.startsWith("nameserver") }.joinToString(" ")) }
            if (dns.isEmpty()) return last?.takeIf { it.card == card } ?: MacNetwork(card, FALLBACK)
            return MacNetwork(card, dns).also { last = it }
        }

        /** systemd-resolved knows them for each card, and other systems have only one list. */
        internal fun dnsOf(card: String): List<String> =
            servers(runCatching { run("resolvectl", "dns", card) }.getOrNull()?.takeIf { it.code == 0 }?.output.orEmpty().substringAfter("):"))

        /** Of `default via 192.168.1.1 dev wlan0 proto dhcp metric 600` and the like, the one that Linux prefers. */
        internal fun defaultCard(routes: String): String? = routes.lineSequence().map { it.trim().split(Regex("\\s+")) }
            .filter { it.first() == "default" && "dev" in it }
            .map { w -> w[w.indexOf("dev") + 1] to (w.indexOf("metric").takeIf { it > 0 }?.let { w.getOrNull(it + 1) }?.toLongOrNull() ?: 0) }
            .filter { it.first != Helper.TUNNEL }.minByOrNull { it.second }?.first

        /** Those of this PC itself, and Tunely's, only lead back here. */
        internal fun servers(text: String): List<String> =
            text.split(Regex("\\s+")).filter { ipv4.matches(it) && !it.startsWith("127.") && it != VpnConfig.DNS_V4 }.distinct()
    }
}

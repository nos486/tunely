package app.tunely.ui

import app.tunely.data.DnsRoute
import app.tunely.data.Vault
import app.tunely.vpn.DnsUpstream

/** What the DNS page is made of, on every system. */
enum class DnsPart(val title: String) { SERVER("Server"), REQUESTS("Requests"), ADS("Ad blocker") }

internal const val ALONE_TITLE = "My DNS server without a VPN"
internal const val SPLIT_TITLE = "Open sites blocked by name"

/** How a DNS server is asked. */
internal enum class DnsKind(val title: String, val text: String) {
    DOH("DoH", "Encrypted, and looks like any website from outside. The best choice where DNS is watched or changed."),
    DOT("DoT", "Encrypted, on a port of its own (853), which some networks block."),
    PLAIN("Plain", "Not encrypted: the network sees every name, and can answer with something false."),
}

internal fun kindOf(spec: String?): DnsKind = when (spec?.let { DnsUpstream.parse(it) }) {
    is DnsUpstream.Dot -> DnsKind.DOT
    is DnsUpstream.Plain -> DnsKind.PLAIN
    else -> DnsKind.DOH
}

/** A public DNS server. By address where that works: then no network sees a name that it could block. */
internal class PublicDns(val name: String, val text: String, val doh: String?, val dot: String, val plain: String) {
    fun at(kind: DnsKind): String? = when (kind) {
        DnsKind.DOH -> doh
        DnsKind.DOT -> dot
        DnsKind.PLAIN -> plain
    }
}

internal val publicDns = listOf(
    PublicDns("Cloudflare", "1.1.1.1, fast almost everywhere", "https://1.1.1.1/dns-query", "tls://1.1.1.1", "1.1.1.1"),
    PublicDns("Google", "8.8.8.8", "https://dns.google/dns-query", "tls://8.8.8.8", "8.8.8.8"),
    // Its DoH is only for HTTP/2 since December 2025.
    PublicDns("Quad9", "9.9.9.9, also blocks harmful sites", null, "tls://9.9.9.9", "9.9.9.9"),
)

/** The same for a list that the user types in, by a short name. */
internal val dnsPresets = listOf(
    "Cloudflare DoH" to "https://1.1.1.1/dns-query",
    "Cloudflare DoT" to "tls://1.1.1.1",
    "Google DoH" to "https://dns.google/dns-query",
    "Google DoT" to "tls://8.8.8.8",
    "Quad9 DoT" to "tls://9.9.9.9",
    "1.1.1.1" to "1.1.1.1",
    "8.8.8.8" to "8.8.8.8",
)

/** The server that is asked when [spec] doesn't answer: another company's, and no less encrypted. */
internal fun backupFor(spec: String): String {
    val google = publicDns.first { it.name == "Google" }.let { spec == it.doh || spec == it.dot || spec == it.plain }
    val other = publicDns.first { it.name == if (google) "Cloudflare" else "Google" }
    return when (kindOf(spec)) {
        // On another port as well.
        DnsKind.DOH -> other.dot
        DnsKind.DOT -> if (google) other.doh!! else other.dot
        DnsKind.PLAIN -> other.plain
    }
}

/** [spec] in words, such as "Cloudflare (DoH)". */
internal fun serverTitle(spec: String): String {
    val kind = kindOf(spec)
    return "${publicDns.firstOrNull { it.at(kind) == spec }?.name ?: DnsUpstream.parse(spec)?.host ?: spec} (${kind.title})"
}

/** Who looks names up now. */
internal fun dnsNow(vault: Vault): String {
    val dns = vault.effectiveDns
    val first = dns.servers.firstOrNull()?.let(::serverTitle) ?: "No server"
    return when {
        vault.chain.lastOrNull()?.vpn == true -> if (dns.route == DnsRoute.REMOTE) "The VPN's own server" else first
        vault.namesHere && vault.dns.alone -> vault.dns.servers.firstOrNull()?.let(::serverTitle) ?: "No server"
        else -> "The network's own server"
    }
}

/** A way that DNS can go while a connection has the VPN. */
internal class DnsWay(val route: DnsRoute, val title: String, val text: String)

internal val dnsWays = listOf(
    DnsWay(DnsRoute.REMOTE, "The VPN's own server (default)", "The VPN's last server looks names up, and not your DNS server."),
    DnsWay(DnsRoute.TUNNEL, "Through the VPN", "Your DNS server, asked through the VPN, so the network doesn't see it."),
    DnsWay(DnsRoute.FIRST_HOP, "Through the first connection only", "Your DNS server, asked through the first connection of the chain, and not the rest."),
    DnsWay(DnsRoute.DIRECT, "Directly, beside the VPN", "Your DNS server, asked from the network you are on, not through the VPN."),
)

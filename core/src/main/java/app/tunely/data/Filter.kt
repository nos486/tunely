package app.tunely.data

import kotlinx.serialization.Serializable
import java.net.InetAddress

@Serializable
enum class Protocol { ANY, TCP, UDP }

/**
 * What happens to one app's traffic to some place, or to that of every app: [AppRoutes.filters]. Of two that
 * match, the app's own wins over one for every app, and then the narrower one: see [Filters].
 */
@Serializable
data class Filter(
    /** An address, a range, or a name with all under it, as in [OwnRule.sites]; an IPv6 address too. Empty for everywhere. */
    val site: String = "",
    /** 0 for every port, or for those in [ports]. */
    val port: Int = 0,
    val protocol: Protocol = Protocol.ANY,
    /**
     * [AppRoutes.BLOCK], [ALLOW], or where it goes while the VPN is on: [AppRoutes.DIRECT], [SiteRules.VPN] or
     * a connection's id. Without the VPN, only the first two say anything.
     */
    val target: String = AppRoutes.BLOCK,
    val on: Boolean = true,
    /** More than one port, as [PortText] writes them: "80,443,8000-8100". */
    val ports: String = "",
) {
    /** Whether [o] is about the same traffic, whatever happens to it. */
    fun sameAs(o: Filter): Boolean = site == o.site && port == o.port && ports == o.ports && protocol == o.protocol

    /** Its port or ports as text, empty for every port. */
    val portText: String get() = if (port > 0) "$port" else ports

    /** The same for the ports in [text], or for every port if that is empty. Null if it has something else in it. */
    fun withPorts(text: String): Filter? {
        if (text.isBlank()) return copy(port = 0, ports = "")
        val list = PortText.parse(text) ?: return null
        val one = list.singleOrNull()?.takeIf { it.first == it.last }?.first
        return copy(port = one ?: 0, ports = if (one == null) PortText.write(list) else "")
    }

    /** It sends traffic another way, instead of blocking or allowing it. */
    val routes: Boolean get() = target != AppRoutes.BLOCK && target != ALLOW

    /** What it is about: "example.com", "1.2.3.4:80,443", "UDP port 443" or "Everything". */
    val label: String
        get() {
            val kind = if (protocol == Protocol.ANY) "" else protocol.name
            val at = portText
            val place = when {
                site.isEmpty() -> return if (at.isNotEmpty()) "$kind ${if (port > 0) "port" else "ports"} $at".trim().replaceFirstChar(Char::uppercase) else if (kind.isEmpty()) "Everything" else "All $kind"
                at.isEmpty() -> site
                ':' in site -> "[$site]:$at"
                else -> "$site:$at"
            }
            return if (kind.isEmpty()) place else "$place $kind"
        }

    companion object {
        /** A [target]: goes the way it would without filters. An exception from a wider one. */
        const val ALLOW = "allow"

        /** Ports that people know by what they are for. */
        val KNOWN_PORTS = listOf("SSH" to "22", "Web" to "80,443", "Remote desktop" to "3389")

        /**
         * The same for a place and [ports] in a field of their own. Either may be empty: the port may also be
         * typed after the place, and ports alone are meant everywhere. See [problemOf].
         */
        fun parse(place: String, ports: String): Filter? {
            if (ports.isBlank()) return parse(place)
            val at = if (place.isBlank()) Filter() else parse(place) ?: return null
            return if (at.portText.isEmpty()) at.withPorts(ports) else null
        }

        /** Why [parse] makes nothing of what was typed, or null while there is nothing wrong with it. */
        fun problemOf(place: String, ports: String): String? = when {
            parse(place, ports) != null || place.isBlank() && ports.isBlank() -> null
            place.isNotBlank() && parse(place) == null -> "Not a site, an address or a port"
            Filter().withPorts(ports) == null -> "Ports are numbers from 1 to 65535, like 22 or 80, 443 or 8000-8100"
            else -> "The port is there twice: after the site, and on its own"
        }

        /** What people type: 1.2.3.4, 10.0.0.0/8, example.com, example.com:80,443, :25, or * for everywhere. Null if it is none of these. */
        fun parse(text: String): Filter? {
            val t = text.trim().substringAfter("://").trimEnd('/')
            if (t.isEmpty()) return null
            val (host, port) = when {
                t.startsWith("[") -> t.substring(1).substringBefore(']') to t.substringAfter(']').removePrefix(":")
                t.count { it == ':' } == 1 -> t.substringBefore(':') to t.substringAfter(':').substringBefore('/')
                else -> t to ""
            }
            val at = Filter().withPorts(port) ?: return null
            if (host == "*") return at
            if (host.isEmpty()) return at.takeIf { it.portText.isNotEmpty() }
            if (':' in host) return ipv6(host)?.let { at.copy(site = it) }
            return SiteText.parse(host).takeIf { it.bad.isEmpty() }?.sites?.singleOrNull()?.let { at.copy(site = it) }
        }

        /** [s] as Java writes it, so that two ways to write one address are the same. */
        private fun ipv6(s: String): String? =
            if (s.any { it !in "0123456789abcdefABCDEF:." }) null else runCatching { InetAddress.getByName(s).hostAddress?.substringBefore('%') }.getOrNull()
    }
}

/** Ports that people type, one or more: "22", "80, 443" or "8000-8100". */
object PortText {
    /** The ports in [text] in order, those that touch as one range. Null if something in it is no port, or there is nothing in it. */
    fun parse(text: String): List<IntRange>? {
        val parts = text.trim().replace(DASH, "-").split(SEPARATORS).filter { it.isNotEmpty() }.map { one(it) ?: return null }
        val merged = ArrayList<IntRange>()
        for (r in parts.sortedBy { it.first }) {
            val last = merged.lastOrNull()
            if (last != null && r.first <= last.last + 1) merged[merged.lastIndex] = last.first..maxOf(last.last, r.last) else merged += r
        }
        return merged.takeIf { it.isNotEmpty() }
    }

    fun write(ports: List<IntRange>): String = ports.joinToString(",") { if (it.first == it.last) "${it.first}" else "${it.first}-${it.last}" }

    private fun one(s: String): IntRange? {
        val a = port(s.substringBefore('-')) ?: return null
        val b = if ('-' in s) port(s.substringAfter('-')) ?: return null else a
        return (a..b).takeIf { a <= b }
    }

    private fun port(s: String): Int? = s.toIntOrNull()?.takeIf { it in 1..65535 }

    private val DASH = Regex("""\s*[-–]\s*""")
    private val SEPARATORS = Regex("""[\s,;،]+""")
}

/**
 * The [Filter]s that hold for one app, made ready for looking things up: its [own], then those for [every] app.
 * In each, a site's name wins over an address, and that over what is about everywhere. Of two names the longer
 * wins, of two ranges the narrower, and then the one with fewer ports, or that says a protocol.
 */
class Filters(own: List<Filter>, every: List<Filter> = emptyList()) {
    private class Ready(val filter: Filter) {
        val range = SiteText.range(filter.site)
        val v6 = ':' in filter.site
        val isAddress = range != null || v6
        val isName = filter.site.isNotEmpty() && !isAddress
        /** Null for every port. */
        val ports = PortText.parse(filter.portText)
        val portCount = ports?.sumOf { it.last - it.first + 1 } ?: Int.MAX_VALUE

        fun fits(port: Int, tcp: Boolean): Boolean =
            (ports == null || ports.any { port in it }) && filter.protocol != (if (tcp) Protocol.UDP else Protocol.TCP)

        /** [ip] is [address] as a number, if it is IPv4. */
        fun fits(name: String?, address: String?, ip: Long?, port: Int, tcp: Boolean): Boolean {
            if (!fits(port, tcp)) return false
            return when {
                isName -> name != null && name.endsWith(filter.site) && (name.length == filter.site.length || name[name.length - filter.site.length - 1] == '.')
                v6 -> address == filter.site
                range != null -> ip != null && ip in range
                else -> true
            }
        }
    }

    private val lists: List<List<Ready>> = listOf(own, every).map { list ->
        list.filter { it.on }.map(::Ready).sortedWith(
            compareBy<Ready>({ if (it.isName) 0 else if (it.isAddress) 1 else 2 }, { if (it.isName) -it.filter.site.length else 0 }, { it.range?.size ?: 0L })
                .thenBy { it.portCount }.thenBy { if (it.filter.protocol != Protocol.ANY) 0 else 1 },
        )
    }.filter { it.isNotEmpty() }

    /** The one that holds for [port] at the site [name], or at [address], or null. Null for what isn't known. */
    fun find(name: String?, address: String?, port: Int, tcp: Boolean = true): Filter? = first(name, address, port, tcp)?.filter

    private fun first(name: String?, address: String?, port: Int, tcp: Boolean, of: List<List<Ready>> = lists): Ready? {
        val n = name?.lowercase()?.trimEnd('.')
        val ip = address?.takeIf { ':' !in it }?.let { SiteText.range(it)?.first }
        for (list in of) list.firstOrNull { it.fits(n, address, ip, port, tcp) }?.let { return it }
        return null
    }

    /**
     * The one that holds at [address], of which only the [names] are known that were last found there, the newest
     * first, and the name that decided. Many sites may share an address, so a filter for some ports of a site that was found
     * there earlier holds too, if the newest name has none.
     */
    fun findAt(address: String, names: List<String>, port: Int, tcp: Boolean): Pair<Filter?, String?> {
        val newest = first(names.firstOrNull(), address, port, tcp)
        if (newest?.isName != true) for (n in names.drop(1)) first(n, address, port, tcp)?.takeIf { it.isName && it.ports != null }?.let { return it.filter to n }
        return newest?.filter to names.firstOrNull()
    }

    /** The sites that have a filter for some ports, [port] among them. */
    fun sitesAt(port: Int, tcp: Boolean): List<String> =
        lists.flatten().filter { it.isName && it.ports != null && it.fits(port, tcp) }.map { it.filter.site }.distinct()

    /** The site [name] has to be looked up, because its address may say more. */
    fun needsAddress(name: String?, port: Int, tcp: Boolean): Boolean = more(name, null, port, tcp, { it.isAddress }) { it.isName }

    /** Somebody has to find out what site is asked for at [address], because its name may say more. */
    fun needsName(address: String?, port: Int, tcp: Boolean): Boolean = more(null, address, port, tcp, { it.isName }) { false }

    /** Goes through the lists until one settles it: with something that [beats] what isn't known, or with nothing in it that is [about] that. */
    private fun more(name: String?, address: String?, port: Int, tcp: Boolean, about: (Ready) -> Boolean, beats: (Ready) -> Boolean): Boolean {
        for (list in lists) {
            val hit = first(name, address, port, tcp, listOf(list))
            if (hit != null && beats(hit)) return false
            if (list.any(about)) return true
            if (hit != null) return false
        }
        return false
    }

    companion object {
        @Volatile private var made: Pair<Map<String, List<Filter>>, Map<String, Filters>> = emptyMap<String, List<Filter>>() to emptyMap()

        /** Those of [app], with the ones for every app. Null if there are none. The same object until one changes. */
        fun of(app: String?): Filters? {
            val all = Store.vault.value.appRoutes.filters
            if (app == null || all.isEmpty()) return null
            val now = made.takeIf { it.first === all } ?: run {
                val every = all[AppRoutes.EVERY].orEmpty()
                (all to (all.mapValues { (a, own) -> if (a == AppRoutes.EVERY) Filters(emptyList(), own) else Filters(own, every) })).also { made = it }
            }
            return now.second[app] ?: now.second[AppRoutes.EVERY]
        }
    }
}

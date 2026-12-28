package app.tunely.data

import app.tunely.vpn.VpnConfig
import kotlinx.serialization.Serializable
import java.net.IDN

/**
 * A rule for addresses and sites that the user typed in ("My lists"). It wins over the rules for
 * services and countries; of two such rules, the one with the narrower range or the longer name
 * wins, so a part of a range can go another way than the rest.
 */
@Serializable
data class OwnRule(
    val id: String = newId(),
    val name: String = "",
    /** As [SiteText.parse] writes them: 10.0.0.0/8, 1.2.3.4-1.2.3.9, example.com with all under it, ads*.example.com or /a regex/. */
    val sites: List<String> = emptyList(),
    /** A connection's id, [AppRoutes.DIRECT], [AppRoutes.BLOCK] or [SiteRules.VPN]. */
    val target: String = AppRoutes.DIRECT,
    val on: Boolean = true,
) {
    val displayName: String get() = name.ifBlank { sites.firstOrNull() ?: "Empty list" }
}

/** IPv4 addresses from [first] to [last], unsigned. */
data class IpRange(val first: Long, val last: Long) {
    val size: Long get() = last - first + 1
    operator fun contains(ip: Long): Boolean = ip in first..last
    fun meets(o: IpRange): Boolean = first <= o.last && o.first <= last
}

/** What people type into a rule of their own. */
object SiteText {
    /** [bad] holds the parts that are neither an address, a range nor a site. */
    class Parsed(val sites: List<String>, val bad: List<String>)

    /** One or more addresses and sites, separated by spaces, commas or new lines. A line's part after # is a remark. */
    fun parse(text: String): Parsed {
        val sites = LinkedHashSet<String>()
        val bad = ArrayList<String>()
        fun add(word: String) {
            one(word)?.let { sites += it } ?: run { bad += word }
        }
        fun words(s: String) = s.replace('\n', ' ').replace(DASH, "-").split(SEPARATORS).filter { it.isNotEmpty() }.forEach(::add)
        // A regex can have spaces, commas and # in it, so it is taken out before the rest is split.
        var at = 0
        for (m in REGEX_OR_REMARK.findAll(text)) {
            words(text.substring(at, m.range.first))
            if (m.value[0] == '/') add(m.value)
            at = m.range.last + 1
        }
        words(text.substring(at))
        return Parsed(sites.toList(), bad)
    }

    private fun one(word: String): String? {
        if (isRegex(word)) return word.takeIf { pattern(it) != null }
        val typed = word.trim('"', '\'')
        val w = typed.substringAfter("://")
        // Nothing but digits and what stands between them: meant as an address, never as a site.
        if (w.isNotEmpty() && w.all { it.isDigit() || it in "./-" }) return range(w)?.let { w }
        if (w.any { it.isDigit() } && w.all { it.isDigit() || it in ".*" }) return starRange(w)
        var host = w.substringBefore('/').substringBefore('?').substringBefore(':').removePrefix("*.").trim('.').lowercase()
        // Who pastes a link to a page means the site, not only its www.
        if (w != typed && host.count { it == '.' } > 1) host = host.removePrefix("www.")
        if ('*' in host) return host.replace(STARS, "*").takeIf { h -> h.length <= 253 && h.any { it.isLetterOrDigit() } && h.split('.').all(STAR_LABEL::matches) }
        val ascii = runCatching { IDN.toASCII(host) }.getOrNull() ?: return null
        if (ascii.length > 253 || ascii.none { it.isLetter() } && !ascii.contains("xn--")) return if (range(ascii) != null) ascii else null
        return ascii.takeIf { it.split('.').all(LABEL::matches) }
    }

    /** 192.168.1.* as 192.168.1.0/24. */
    private fun starRange(s: String): String? {
        val parts = s.split('.')
        val known = parts.takeWhile { it != "*" }
        if (parts.size > 4 || known.isEmpty() || known.size == parts.size || parts.drop(known.size).any { it != "*" }) return null
        return "${(known + List(4 - known.size) { "0" }).joinToString(".")}/${known.size * 8}".takeIf { range(it) != null }
    }

    /** Is [site] a regular expression, written between two slashes? */
    fun isRegex(site: String): Boolean = site.length > 2 && site.startsWith('/') && site.endsWith('/')

    /**
     * What finds the names, in lower case, that [site] stands for, if it has a * in it or is a regex. A * is any
     * letters, dots too, and all under such a name belongs to it, as with a plain one. Null for all else.
     */
    fun pattern(site: String): Regex? = when {
        isRegex(site) -> runCatching { Regex(site.substring(1, site.length - 1), RegexOption.IGNORE_CASE) }.getOrNull()
        '*' in site -> Regex("(?:^|\\.)" + site.split('*').joinToString(".*") { Regex.escape(it) } + "$")
        else -> null
    }

    /** How narrow the name [site] is: of two that match, the one with more letters wins, and a regex only where nothing else does. */
    fun weight(site: String): Int = if (isRegex(site)) 0 else site.count { it != '*' }

    /** The range that [site] stands for, or null if it is a name. */
    fun range(site: String): IpRange? {
        val dash = site.indexOf('-')
        if (dash > 0) {
            val a = address(site.substring(0, dash)) ?: return null
            val b = address(site.substring(dash + 1)) ?: return null
            return IpRange(a, b).takeIf { a <= b }
        }
        val a = address(site.substringBefore('/')) ?: return null
        val bits = if ('/' in site) site.substringAfter('/').toIntOrNull()?.takeIf { it in 0..32 } ?: return null else 32
        val size = 1L shl (32 - bits)
        val first = a and (size - 1).inv()
        return IpRange(first, first + size - 1)
    }

    private fun address(s: String): Long? {
        val p = s.split('.')
        if (p.size != 4) return null
        return p.fold(0L) { v, x ->
            if (x.isEmpty() || x.length > 3 || !x.all { it in '0'..'9' }) return null
            (v shl 8) or (x.toLong().takeIf { it <= 255 } ?: return null)
        }
    }

    private val PRIVATE = VpnConfig.PRIVATE_V4.mapNotNull(::range)

    /** Has [site] to do with private addresses, which otherwise stay on the local network? */
    fun isPrivate(site: String): Boolean = range(site)?.let { r -> PRIVATE.any(r::meets) } == true

    private val DASH = Regex("""(?<=\d)[ \t]*[-–][ \t]*(?=\d+\.)""")
    private val SEPARATORS = Regex("""[\s,;،]+""")
    private val REGEX_OR_REMARK = Regex("""(?<![^\s,;،])/.+?/(?![^\s,;،#])|#.*""")
    private val STARS = Regex("""\*+""")
    private val STAR_LABEL = Regex("""[a-z0-9_*-]{1,63}""")
    private val LABEL = Regex("""[a-z0-9_]([a-z0-9_-]{0,61}[a-z0-9_])?""")
}

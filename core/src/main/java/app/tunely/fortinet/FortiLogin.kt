package app.tunely.fortinet

import app.tunely.tunnel.VpnConfigException
import java.net.URLDecoder
import java.net.URLEncoder

/** What a FortiGate says to a sign-in to its SSL VPN, besides the cookie that means yes. */
internal sealed interface FortiReply {
    /** The next question, such as for a one-time code. [answer] makes the form to send back. */
    class Asks(
        val message: String,
        /** The code can be left out: the user then approves the sign-in in the FortiToken app. */
        val push: Boolean,
        /** Null for the code means that the user approves it in the app. */
        val answer: (code: String?) -> String,
    ) : FortiReply

    class Refused(val why: String) : FortiReply

    companion object {
        /**
         * Reads the body of an answer. Newer sign-ins are lines like "ret=2,reqid=1,polid=1-1-2,…,chal_msg=Enter the code";
         * others are a web page with a form.
         */
        fun read(code: Int, body: String, username: String, realm: String): FortiReply {
            if (code == 200 && body.startsWith("ret=")) {
                val fields = body.trim().split(',').filter { '=' in it }.map { it.substringBefore('=') to it.substringAfter('=') }
                fun field(name: String) = fields.firstOrNull { it.first == name }?.second.orEmpty()
                if (fields.none { it.first == "tokeninfo" }) return Refused(reason(field("redir")))
                val same = fields.filter { it.first in listOf("reqid", "polid", "grp", "portal", "peer") }
                val magic = field("magic")
                return Asks(text(field("chal_msg")), field("tokeninfo").startsWith("ftm_push")) { given ->
                    val last = if (given == null) listOf("ftmpush" to "1") else listOf("magic" to magic)
                    form(listOf("username" to username, "code" to given.orEmpty(), "realm" to realm) + same + last)
                }
            }
            if (code == 401 && "<form" in body) {
                val inputs = INPUT.findAll(body).map { it.value }.toList()
                val hidden = inputs.filter { attribute(it, "type").equals("hidden", true) }.map { attribute(it, "name") to attribute(it, "value") }.filter { it.first.isNotEmpty() }
                val asked = inputs.firstOrNull { attribute(it, "type").equals("password", true) }?.let { attribute(it, "name") }.orEmpty()
                if (asked.isEmpty()) return Refused("")
                val words = body.substringAfter("<form").substringAfter('>').substringBefore("</form").replace(TAG, " ").replace(Regex("\\s+"), " ").trim()
                return Asks(plain(words).take(200), false) { given -> form(hidden + (asked to given.orEmpty())) }
            }
            return Refused("")
        }

        private val INPUT = Regex("<input\\b[^>]*>", RegexOption.IGNORE_CASE)
        private val TAG = Regex("<[^>]*>")

        /** The address that a refusal leads to says why, like "/remote/login?err=sslvpn_login_permission_denied". */
        private fun reason(redirect: String): String = when (Regex("sslvpn_login_\\w+").find(redirect)?.value) {
            null, "sslvpn_login_permission_denied" -> ""
            "sslvpn_login_password_expired" -> "the password has expired"
            "sslvpn_login_no_matching_policy" -> "no policy on the server lets this user in"
            "sslvpn_login_already_logged_in", "sslvpn_login_too_many_users" -> "the user is signed in elsewhere already"
            else -> redirect.substringAfter("sslvpn_login_").substringBefore('&').replace('_', ' ').take(80)
        }

        private fun text(s: String) = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s).filter { it >= ' ' }.take(200)
    }
}

/** What the server says about the tunnel, before it opens. */
internal class FortiSettings(
    val ip: String,
    val dns: List<String>,
    /** The only addresses that the server carries, or empty for all of them. */
    val only: List<String>,
    /** The cookie is good for another connection after this one drops. */
    val canReturn: Boolean,
) {
    companion object {
        /** Null if [xml] is something else. */
        fun parse(xml: String): FortiSettings? {
            if ("<sslvpn-tunnel" !in xml) return null
            fun tags(name: String, of: String) = Regex("<$name\\b[^>]*>").findAll(of).map { it.value }
            val v4 = Regex("<ipv4\\b[^>]*>(.*?)</ipv4>", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1).orEmpty()
            val split = Regex("<split-tunnel-info\\b([^>]*)>(.*?)</split-tunnel-info>", RegexOption.DOT_MATCHES_ALL).findAll(v4)
                .filter { attribute(it.value.substringBefore('>') + ">", "negate") != "1" }.flatMap { tags("addr", it.groupValues[2]) }
            return FortiSettings(
                ip = tags("assigned-addr", v4).map { attribute(it, "ipv4") }.firstOrNull().orEmpty(),
                dns = tags("dns", v4).map { attribute(it, "ip") }.filter(IPV4::matches).distinct().toList(),
                only = split.map { attribute(it, "ip") + "/" + bits(attribute(it, "mask")) }.distinct().toList(),
                canReturn = tags("auth-ses", xml).any { attribute(it, "tun-connect-without-reauth") == "1" },
            )
        }

        private val IPV4 = Regex("\\d{1,3}(\\.\\d{1,3}){3}")

        private fun bits(mask: String): String = if (IPV4.matches(mask)) mask.split('.').sumOf { it.toInt().countOneBits() }.toString() else mask
    }
}

internal fun form(fields: List<Pair<String, String>>): String = fields.joinToString("&") { "${it.first}=${URLEncoder.encode(it.second, "UTF-8")}" }

/** The value of an attribute in one HTML or XML [tag], or "". */
private fun attribute(tag: String, name: String): String =
    Regex("[\\s\"']" + Regex.escape(name) + "\\s*=\\s*(\"([^\"]*)\"|'([^']*)')", RegexOption.IGNORE_CASE).find(tag)?.let { plain(it.groupValues[2].ifEmpty { it.groupValues[3] }) }.orEmpty()

private fun plain(s: String): String = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ").replace("&amp;", "&")

/** The realm: a field of its own, or the end of the address as people get it, "https://vpn.example.com/staff". */
internal fun fortiRealm(group: String, path: String): String {
    if (group.isNotBlank()) return group.trim()
    val query = path.substringAfter('?', "").split('&').firstOrNull { it.startsWith("realm=") }?.substringAfter('=')
    val name = query ?: path.substringBefore('?').trim('/').takeIf { !it.startsWith("remote") }.orEmpty()
    if ('/' in name) throw VpnConfigException("The server's address is not valid")
    return runCatching { URLDecoder.decode(name, "UTF-8") }.getOrDefault(name)
}

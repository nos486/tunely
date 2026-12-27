package app.tunely.xray

import java.net.URLEncoder

/** A SOCKS5 proxy as the user types it. It is saved as a link, like the servers of V2Ray, and Xray runs it too. */
data class SocksForm(
    val host: String = "",
    val port: String = "1080",
    val username: String = "",
    val password: String = "",
) {
    /** The proxy is another program on this device. */
    val onThisDevice: Boolean get() = host.trim().let { it.equals("localhost", ignoreCase = true) || it == "::1" || it == "[::1]" || Regex("127(\\.\\d{1,3}){3}").matches(it) }

    /** What has to be changed first, or null. [ownPort] is the port that Tunely's own proxy for this connection gets, or 0. */
    fun problem(ownPort: Int = 0): String? {
        val address = host.trim()
        val number = port.trim().toIntOrNull()
        return when {
            address.isEmpty() -> "Enter the proxy's address"
            address.any { it.isWhitespace() || it in "/@?#" } || address.count { it == ':' } == 1 -> "The address is only a name or an IP address, without the port"
            number == null || number !in 1..65535 -> "The port is a number from 1 to 65535"
            username.isEmpty() && password.isNotEmpty() -> "Enter the username that goes with the password"
            onThisDevice && number == ownPort -> "Tunely opens port $ownPort for this connection itself. Choose another one under its own proxy port"
            else -> null
        }
    }

    val link: String
        get() {
            val address = host.trim().removeSurrounding("[", "]").let { if (':' in it) "[$it]" else it }
            val login = if (username.isEmpty()) "" else "${encode(username)}:${encode(password)}@"
            return "socks5://$login$address:${port.trim()}"
        }

    companion object {
        val SCHEMES = listOf("socks5", "socks", "socks5h")

        /** The start of a link, for a connection that is still to be filled in. */
        const val EMPTY = "socks5://"

        fun isLink(link: String): Boolean = link.trim().substringBefore("://", "").lowercase() in SCHEMES

        /** The form for [link], empty if it can't be read. */
        fun of(link: String): SocksForm {
            val n = runCatching { XrayLinks.parse(link) }.getOrNull()?.takeIf { it.protocol == "socks" } ?: return SocksForm()
            return SocksForm(n.host, n.port.toString(), n.flow, n.secret)
        }

        private fun encode(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    }
}

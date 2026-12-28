package app.tunely.mac

/** The network that this Mac is on: its card, such as en0, and the DNS servers it gave. */
data class MacNetwork(val card: String, val dns: List<String>) {
    companion object {
        private val ipv4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")

        /** Null while there is none. Tunely's own tunnel does not count: macOS never makes it the main one. */
        fun read(show: (String) -> String = ::scutil): MacNetwork? {
            val main = show("State:/Network/Global/IPv4")
            val card = value(main, "PrimaryInterface") ?: return null
            val service = value(main, "PrimaryService") ?: return null
            return MacNetwork(card, dnsOf(service, show))
        }

        /** What the user typed in System Settings comes before what the network says. */
        internal fun dnsOf(service: String, show: (String) -> String): List<String> =
            listOf("Setup", "State").map { addresses(show("$it:/Network/Service/$service/DNS")) }.firstOrNull { it.isNotEmpty() } ?: FALLBACK

        private val FALLBACK = listOf("1.1.1.1", "8.8.8.8")

        internal fun scutil(key: String): String = run("/usr/sbin/scutil", input = "show $key\n").output

        internal fun value(text: String, name: String): String? =
            text.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("$name : ") }?.substringAfter(" : ")?.trim()

        internal fun addresses(text: String): List<String> =
            text.substringAfter("ServerAddresses : <array> {", "").substringBefore('}').lineSequence()
                .map { it.substringAfter(" : ").trim() }.filter { ipv4.matches(it) }.toList()
    }
}

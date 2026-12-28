package app.tunely.vpn

/**
 * Addresses that stand for the names of sites, so that a connection to one is made by name and the far end
 * looks it up. hev does the same for all names while [app.tunely.data.DnsRoute.REMOTE] is chosen, from the other
 * half of the range (see [VpnConfig.MAPPED_NETWORK]); these are for single sites while DNS servers of our own are asked.
 */
object StandIns {
    /** In seconds. Short: the site may soon go another way. */
    const val TTL = 10

    /** 198.18.128.0/18. The lower part of 198.18 has the VPN's own addresses. */
    private const val SIZE = 1 shl 14

    private val byName = object : LinkedHashMap<String, Int>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>): Boolean {
            if (size <= SIZE) return false
            free = eldest.value
            names[eldest.value] = null
            return true
        }
    }
    private val names = arrayOfNulls<String>(SIZE)
    private var next = 0
    private var free = -1

    /** The address that stands for [name], the same one each time as long as it is in use. */
    @Synchronized
    fun of(name: String): ByteArray {
        val n = byName[name] ?: run {
            if (next < SIZE) next++.also { put(name, it) }
            else {
                // The one used longest ago makes room.
                put(name, -1)
                free.also { put(name, it) }
            }
        }
        return byteArrayOf(198.toByte(), 18, (128 + (n shr 8)).toByte(), n.toByte())
    }

    private fun put(name: String, n: Int) {
        byName[name] = n
        if (n >= 0) names[n] = name
    }

    /** The site that [host] stands for, or null for any other address or name. */
    @Synchronized
    fun nameOf(host: String): String? {
        if (!host.startsWith("198.18.") || !Socks5Client.isIpLiteral(host)) return null
        val (a, b) = host.split('.').drop(2).map { it.toInt() }
        val n = ((a - 128) shl 8) + b
        return if (a < 128 || n >= SIZE) null else names[n]?.also { byName[it] }
    }
}

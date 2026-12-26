package app.tunely.vpn

import app.tunely.geo.AdBlock

/** A name that some app looked up. Android asks for all apps, so nobody can tell which one it was. */
data class LookedUp(
    val id: Long,
    /** When it was last asked for. */
    val at: Long,
    val name: String,
    val blocked: Boolean = false,
    /** The DNS server that answered, [NameLog.CACHE], [NameLog.NETWORK], or null if the VPN's server looks it up. */
    val by: String? = null,
    val ms: Int = 0,
    /** Why there was no answer. */
    val error: String? = null,
    /** An app asks for one name several times in a row: for each kind of address, and again if it is in a hurry. */
    val times: Int = 1,
)

/** The latest names that were looked up, in memory only: no file and no timer, so it costs no battery worth naming. */
object NameLog {
    const val CACHE = "cache"
    const val NETWORK = "network"
    private const val MAX = 500
    private const val SAME_MS = 10_000L
    private const val LOOK_BACK = 30

    private val names = ArrayDeque<LookedUp>()
    private var last = 0L

    fun add(name: String, blocked: Boolean = false, by: String? = null, ms: Int = 0, error: String? = null, now: Long = System.currentTimeMillis()) {
        val n = name.lowercase().trimEnd('.')
        if (n.isEmpty() || n == AdBlock.CANARY) return
        synchronized(names) {
            val i = (names.indices.reversed().take(LOOK_BACK)).firstOrNull { names[it].let { e -> e.name == n && e.blocked == blocked && now - e.at < SAME_MS } }
            if (i == null) names.addLast(LookedUp(++last, now, n, blocked, by, ms, error))
            else {
                val e = names.removeAt(i)
                // An answer from a server says more than the same from the cache a moment later.
                val better = e.error != null && error == null || e.by == CACHE && by != CACHE
                names.addLast((if (better) e.copy(by = by, ms = ms, error = error) else e).copy(at = now, times = e.times + 1))
            }
            while (names.size > MAX) names.removeFirst()
        }
    }

    /** The newest first. */
    fun latest(): List<LookedUp> = synchronized(names) { names.reversed() }

    fun clear() = synchronized(names) { names.clear() }
}

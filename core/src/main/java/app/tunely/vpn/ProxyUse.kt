package app.tunely.vpn

import app.tunely.Host
import app.tunely.data.LogBus
import app.tunely.data.UsageHistory
import app.tunely.data.Used
import app.tunely.ssh.TrafficCounter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Who uses the proxies of this device ([ProxyDoor]), how much and for what: the programs on it, together,
 * and each device that shares it. Also what passes through each port of [app.tunely.service.PortTunnels].
 *
 * The bytes are added up where they pass, and no timer runs for it. [collect] brings [users] and [history]
 * up to date: each second while somebody looks, and otherwise now and then when a connection ends. The names
 * of sites are never written to the disk. UDP of programs on this device goes past the door, and isn't seen.
 */
object ProxyUse {
    /** The user that stands for the programs on this device. The others go by their address. */
    const val HERE = "here"

    data class User(
        val id: String,
        /** What it seems to be, such as "iPhone", or empty. */
        val kind: String,
        /** Its connections now. */
        val open: Int,
        /** Since Tunely started. */
        val used: Used,
        /** The part of it that each connection of Tunely's took, by the id of that. */
        val ways: Map<String, Way> = emptyMap(),
    )

    data class Way(val open: Int, val used: Used)

    /** [name] is a name or an address. */
    data class Site(val name: String, val used: Used, val open: Int, /** When it was last opened. */ val at: Long)

    private class Meter {
        val bytes = TrafficCounter()
        val open = AtomicInteger()
        @Volatile var at = 0L
        val used: Used get() = Used(bytes.sent, bytes.received)
    }

    private class Guest {
        val all = Meter()
        /** What of [all] is in [history] already. */
        var noted = Used()
        /** The parts of [all], by the connection that took them. */
        val ways = ConcurrentHashMap<String, Meter>()
        /** The one opened last comes last. */
        val sites = LinkedHashMap<String, Meter>(16, 0.75f, true)
    }

    /** One connection of a user, from when the site has answered until [close]. */
    class Visit internal constructor(private val meters: List<TrafficCounter>, private val onClose: () -> Unit) {
        private val sides = AtomicInteger(2)
        fun sent(n: Int) = meters.forEach { it.addSent(n.toLong()) }
        fun received(n: Int) = meters.forEach { it.addReceived(n.toLong()) }

        /** One of its two directions has ended. */
        fun sideDone() {
            if (sides.decrementAndGet() == 0) onClose()
        }

        /** It never got to start. */
        fun cancel() {
            if (sides.getAndSet(0) > 0) onClose()
        }
    }

    private val guests = ConcurrentHashMap<String, Guest>()
    private val kinds = ConcurrentHashMap<String, String>()
    private val others = TrafficCounter()
    private val tunnels = ConcurrentHashMap<String, TrafficCounter>()

    private val _users = MutableStateFlow<List<User>>(emptyList())
    /** All that came since Tunely started. */
    val users: StateFlow<List<User>> = _users

    private val _history = MutableStateFlow(UsageHistory())
    /** By [User.id], on each of the last [KEEP_DAYS] days. */
    val history: StateFlow<UsageHistory> = _history

    /** All that other devices sent and received through the shared proxy. It only grows while Tunely runs. */
    fun shared(): Long = others.sent + others.received

    /** The same for the port of the [app.tunely.data.PortTunnel] with this [id], without what SSH itself needs. */
    fun tunnel(id: String): Long = tunnels[id]?.let { it.sent + it.received } ?: 0

    /** [tunnel] by direction, as this device sees it. */
    fun tunnelUsed(id: String): Used = tunnels[id]?.let { Used(it.sent, it.received) } ?: Used()

    internal fun tunnelMeter(id: String): TrafficCounter = tunnels.getOrPut(id) { TrafficCounter() }

    /** What [user] seems to be, also if it wasn't here since Tunely started. */
    fun kindOf(user: String): String = kinds[user].orEmpty()

    /** [user] has reached [site], or something that isn't known, through the connection with the id [way]. */
    fun visit(user: String, site: String?, now: Long = System.currentTimeMillis(), way: String? = null): Visit {
        val guest = guests.getOrPut(user) { Guest() }
        val at = listOfNotNull(guest.all, site?.let { siteOf(guest, it) }, way?.let { guest.ways.getOrPut(it) { Meter() } })
        at.forEach {
            it.open.incrementAndGet()
            it.at = now
        }
        return Visit(at.map { it.bytes } + if (user == HERE) emptyList() else listOf(others)) {
            at.forEach { it.open.decrementAndGet() }
            if (System.currentTimeMillis() - collectedAt !in 0..COLLECT_MS) collect()
        }
    }

    private fun siteOf(guest: Guest, site: String): Meter = synchronized(guest.sites) {
        val name = site.lowercase().trimEnd('.')
        guest.sites.getOrPut(name) { Meter() }.also {
            // The one that wasn't opened for the longest time makes room.
            if (guest.sites.size > MAX_SITES) guest.sites.remove(guest.sites.keys.first())
        }
    }

    /** The last [MAX_SITES] sites of [user], since Tunely started. The one that used the most comes first. */
    fun sites(user: String): List<Site> {
        val sites = guests[user]?.sites ?: return emptyList()
        return synchronized(sites) { sites.map { (name, m) -> Site(name, m.used, m.open.get(), m.at) } }.sortedByDescending { it.used.total }
    }

    /** [user] said this about itself, as browsers and apps do to a proxy. */
    fun heard(user: String, agent: String) {
        val kind = kindIn(agent) ?: return
        // Many apps of Apple's devices don't tell which one it is.
        if (user == HERE || kind == APPLE && kinds[user] in APPLES) return
        if (kinds.put(user, kind) != kind) changed = true
    }

    private const val APPLE = "Apple device"
    private val APPLES = setOf("iPhone", "iPad", "Mac", "Apple TV")

    internal fun kindIn(agent: String): String? = KINDS.firstOrNull { (_, marks) -> marks.any { agent.contains(it, ignoreCase = true) } }?.first

    /** The first that fits counts: an iPhone also says "like Mac OS X", and a TV "Android". */
    private val KINDS = listOf(
        "Apple TV" to listOf("AppleTV", "Apple TV"),
        "iPhone" to listOf("iPhone"),
        "iPad" to listOf("iPad"),
        "PlayStation" to listOf("PlayStation"),
        "Xbox" to listOf("Xbox"),
        "Nintendo" to listOf("Nintendo"),
        "TV" to listOf("SMART-TV", "SmartTV", "Smart TV", "Android TV", "GoogleTV", "Google TV", "BRAVIA", "Web0S", "webOS.TV", "Roku", "AFTT", "HbbTV"),
        "Android device" to listOf("Android"),
        "Windows PC" to listOf("Windows"),
        "Mac" to listOf("Macintosh", "Mac OS X", "macOS"),
        APPLE to listOf("Darwin/"),
        "Chromebook" to listOf("CrOS"),
        "Linux PC" to listOf("X11; Linux", "X11; Ubuntu"),
    )

    // ---- Days ----

    @Serializable
    private data class Saved(val history: UsageHistory = UsageHistory(), val kinds: Map<String, String> = emptyMap())

    private val json = Json { ignoreUnknownKeys = true }
    private var file: File? = null
    @Volatile private var changed = false
    @Volatile private var collectedAt = 0L
    private var savedAt = 0L

    @Synchronized
    fun init() {
        val f = File(Host.current.files, "proxy-usage.json")
        file = f
        savedAt = System.currentTimeMillis()
        val saved = runCatching { json.decodeFromString(Saved.serializer(), f.readText()) }.getOrDefault(Saved())
        _history.value = saved.history
        saved.kinds.forEach { (user, kind) -> kinds.putIfAbsent(user, kind) }
    }

    /** Brings [users] and [history] up to date. */
    @Synchronized
    fun collect(now: Long = System.currentTimeMillis(), today: Long = LocalDate.now().toEpochDay()) {
        collectedAt = now
        val new = HashMap<String, Used>()
        _users.value = guests.map { (id, g) ->
            val used = g.all.used
            val more = Used(used.up - g.noted.up, used.down - g.noted.down)
            if (more.total > 0) new[id] = more
            g.noted = used
            User(id, kindOf(id), g.all.open.get(), used, g.ways.mapValues { (_, m) -> Way(m.open.get(), m.used) })
        }.sortedBy { it.id }
        if (new.isNotEmpty()) {
            val h = _history.value
            val day = h.days[today].orEmpty()
            val days = h.days.filterKeys { it > today - KEEP_DAYS } + (today to day + new.mapValues { (id, u) -> (day[id] ?: Used()) + u })
            val known = days.values.flatMapTo(HashSet()) { it.keys }
            _history.value = UsageHistory(days, (h.last + new.mapValues { now }).filterKeys { it in known })
            changed = true
        }
        if (now - savedAt !in 0..SAVE_MS) save(now)
    }

    @Synchronized
    fun save(now: Long = System.currentTimeMillis()) {
        savedAt = now
        val f = file ?: return
        if (!changed) return
        try {
            val h = _history.value
            val tmp = File(f.path + ".tmp")
            tmp.writeText(json.encodeToString(Saved.serializer(), Saved(h, kinds.filterKeys { it in h.last })))
            if (!tmp.renameTo(f)) {
                f.writeText(tmp.readText())
                tmp.delete()
            }
            changed = false
        } catch (e: Exception) {
            LogBus.w(null, "The use of the proxy was not saved: ${e.message}")
        }
    }

    /** Forgets the days, the devices and their sites. [shared] and [tunnel] go on. */
    @Synchronized
    fun clear() {
        // What is open goes on, and is counted from here.
        guests.values.forEach { g ->
            g.noted = g.all.used
            synchronized(g.sites) { g.sites.clear() }
        }
        guests.entries.removeAll { it.value.all.open.get() == 0 }
        kinds.clear()
        _history.value = UsageHistory()
        changed = true
        save()
        collect()
    }

    const val KEEP_DAYS = 90
    private const val MAX_SITES = 100
    private const val COLLECT_MS = 60_000L
    private const val SAVE_MS = 10 * 60_000L
}

/** Finds out where a program asks a SOCKS5 proxy to take it, from what it sends after the first byte. */
internal class SocksPeek {
    private var seen = ByteArray(0)
    private var done = false

    /** Something more was sent. The site, once and as soon as it is known. */
    fun more(b: ByteArray, n: Int): String? {
        if (done) return null
        seen += b.copyOf(minOf(n, MAX))
        val methods = at(0) ?: return null
        // Version, command, an empty one, and the kind of address.
        val start = 1 + methods
        val command = at(start + 1) ?: return null
        val kind = at(start + 3) ?: return null
        val from = start + 4
        val size = when (kind) {
            1 -> 4
            4 -> 16
            3 -> 1 + (at(from) ?: return null)
            else -> 0
        }
        if (seen.size < from + size && seen.size < MAX) return null
        done = true
        val address = if (seen.size < from + size) ByteArray(0) else seen.copyOfRange(from, from + size)
        seen = ByteArray(0)
        if (command != 1 || address.isEmpty()) return null
        return if (kind == 3) String(address, 1, size - 1, Charsets.US_ASCII).takeIf { it.isNotEmpty() } else java.net.InetAddress.getByAddress(address).hostAddress
    }

    private fun at(i: Int): Int? = seen.getOrNull(i)?.let { it.toInt() and 0xFF }

    private companion object { const val MAX = 1024 }
}

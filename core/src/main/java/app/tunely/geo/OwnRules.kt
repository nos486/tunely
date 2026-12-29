package app.tunely.geo

import app.tunely.Pulse
import app.tunely.data.IpRange
import app.tunely.data.OwnRule
import app.tunely.data.RuleRanks
import app.tunely.data.Shortcuts
import app.tunely.data.SiteText
import app.tunely.data.Store
import app.tunely.vpn.DnsWire
import java.net.InetAddress
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap

/**
 * The user's own rules ([OwnRule]) made ready for looking things up. [ordered]: they are in an order that the user
 * made ([app.tunely.data.RuleRanks]), so of two that are about the same place the first one decides, and not the narrower one.
 */
class OwnRules(rules: List<OwnRule>, private val ordered: Boolean = false) {
    private val ranges = ArrayList<Pair<IpRange, OwnRule>>()
    private val names = HashMap<String, OwnRule>()
    private val place = rules.withIndex().associate { it.value.id to it.index }

    init {
        for (r in rules) if (r.on) for (s in r.sites) {
            val range = SiteText.range(s)
            if (range != null) ranges += range to r else names.putIfAbsent(s, r)
        }
        // The narrowest is found first. The sort keeps the user's order among equals.
        if (!ordered) ranges.sortBy { it.first.size }
    }

    val isEmpty: Boolean get() = ranges.isEmpty() && names.isEmpty()

    /** A name without a rule can still have an address with one. */
    val hasRanges: Boolean get() = ranges.isNotEmpty()

    /** Where the site [name] goes, or null. */
    fun ofName(name: String): String? = find(name)?.decides()

    private fun OwnRule.decides(): String = target.also { hit(this) }

    /** Notes that [rule] decided about something now. */
    fun hit(rule: OwnRule) = Pulse.hit(Shortcuts.own(rule.id))

    /** The rule for [address], by the site that was found there or by its ranges, if there is one. */
    fun findAt(address: ByteArray): OwnRule? {
        val named = learned[ByteBuffer.wrap(address)]?.let { (name, until) -> if (until > System.currentTimeMillis()) find(name) else null }
        if (named != null && !ordered) return named
        if (ranges.isEmpty() || address.size != 4) return named
        val ip = ByteBuffer.wrap(address).int.toLong() and 0xFFFFFFFFL
        val ranged = ranges.firstOrNull { ip in it.first }?.second
        return listOfNotNull(named, ranged).minByOrNull { place[it.id] ?: Int.MAX_VALUE }
    }

    /** The rule for the site [name], if there is one. */
    fun find(name: String): OwnRule? {
        if (names.isEmpty()) return null
        var d = name.lowercase().trimEnd('.')
        var best: OwnRule? = null
        while (true) {
            val r = names[d]
            if (r != null) {
                if (!ordered) return r
                val now = best
                if (now == null || (place[r.id] ?: 0) < (place[now.id] ?: 0)) best = r
            }
            val i = d.indexOf('.')
            if (i < 0) return best
            d = d.substring(i + 1)
        }
    }

    fun ofAddress(address: ByteArray): String? {
        learned[ByteBuffer.wrap(address)]?.let { (name, until) -> if (until > System.currentTimeMillis()) ofName(name)?.let { return it } }
        if (ranges.isEmpty() || address.size != 4) return null
        val ip = ByteBuffer.wrap(address).int.toLong() and 0xFFFFFFFFL
        return ranges.firstOrNull { ip in it.first }?.second?.decides()
    }

    companion object {
        private const val MAX_LEARNED = 5_000
        private const val LEARNED_MS = 10 * 60_000L

        @Volatile private var made: Pair<List<OwnRule>, OwnRules> = emptyList<OwnRule>() to OwnRules(emptyList())
        @Volatile private var madeFor: List<String> = emptyList()

        /** The rules as they are now. */
        val now: OwnRules
            get() {
                val vault = Store.vault.value
                val rules = vault.ownRules
                val order = vault.ruleOrder
                made.let { if (it.first == rules && madeFor == order) return it.second }
                val ranks = RuleRanks.of(vault)
                val next = if (ranks == null) OwnRules(rules) else OwnRules(rules.sortedBy { ranks.ofList(it.id) }, ordered = true)
                madeFor = order
                made = rules to next
                return next
            }

        /** Addresses that a site with a rule was found at → its name and when that is forgotten. */
        private val learned = ConcurrentHashMap<ByteBuffer, Pair<String, Long>>()

        /** Notes what the DNS [answer] says about a site with a rule, for the connections to it that follow. */
        fun learn(query: ByteArray, answer: ByteArray) {
            val name = DnsWire.questionName(query) ?: return
            if (now.find(name) == null) return
            val t = System.currentTimeMillis()
            if (learned.size > MAX_LEARNED) learned.values.removeIf { it.second < t }
            DnsWire.addresses(answer).forEach { a ->
                runCatching { InetAddress.getByName(a).address }.onSuccess { learned[ByteBuffer.wrap(it)] = name to t + LEARNED_MS }
            }
        }
    }
}

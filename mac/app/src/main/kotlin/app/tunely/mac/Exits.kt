package app.tunely.mac

import app.tunely.data.Exit
import app.tunely.data.LogBus
import app.tunely.vpn.NetProxy
import app.tunely.xray.freePort
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** What a network is, and its name in all of Tunely, in the order that they are shown. */
enum class CardKind(val words: String) { WIFI("Wi-Fi"), MOBILE("Mobile data"), CABLE("Cable"), USB("USB network") }

/** A network card of this computer that is on a network now, as [Cards] finds them. */
data class Card(
    /** What the system calls it, such as wlan0, en0 or Ethernet 2. */
    val name: String,
    /** What people call it: "Wi-Fi", "USB network". */
    val title: String,
    val kind: CardKind,
    /** Its IPv4 address there, and how many bits of that are the network's. */
    val address: String,
    val prefix: Int = 24,
    /** Where that network leads out, or null if it leads nowhere. */
    val gateway: String? = null,
    val dns: List<String> = emptyList(),
) {
    /** [ip] is another address in the same network, so it may be a gateway there. */
    fun reaches(ip: String): Boolean {
        val there = bits(ip) ?: return false
        val here = bits(address) ?: return false
        return there != here && prefix in 1..32 && (there xor here) ushr (32 - prefix) == 0L
    }

    private fun bits(ip: String): Long? = ip.split('.').map { it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return null }
        .takeIf { it.size == 4 }?.fold(0L) { a, n -> a shl 8 or n.toLong() }
}

/** A way out by another gateway than the network's own, which [Vpn] makes: the proxy on [port], over [card] by [gateway]. */
data class Gate(val port: Int, val card: Card, val gateway: String)

/** The same where Tunely has to do it for each connection: [look] is for now and then, and [end] when it is over. */
class Relay(val proxy: NetProxy, val look: () -> Unit, val end: () -> Unit)

/**
 * The ways out over one network only, for the apps that were given one ([app.tunely.data.AppRoutes.exits]): for each, an
 * Xray that is tied to the network card and to the address that this computer has there. When the card goes away,
 * that one ends and nothing takes its place, so such an app is never led over another network.
 */
class Exits(
    private val program: File,
    private val cards: () -> List<Card> = Cards::read,
    /** The address of a card now, or null while it is on no network. */
    private val address: (String) -> String? = Cards::address,
    /** Takes all [Gate]s that there should be. */
    private val gates: (List<Gate>) -> Unit = {},
    /** Makes a [Gate] on a system where [gates] can't. It gets the port of the way out by the network's own gateway. */
    private val relay: ((Gate) -> Relay)? = null,
) {
    private class Way(val port: Int, val address: String, val xray: XrayProcess?, val gate: Gate?, val relay: Relay? = null) {
        /** That of a gate is not ours to look after. */
        val runs get() = xray?.running != false
    }

    private val ways = ConcurrentHashMap<String, Way>()
    /** Each keeps its own, as long as Tunely is open. */
    private val ports = HashMap<String, Int>()
    private var wanted: List<Exit> = emptyList()
    private var told: List<Gate> = emptyList()
    /** Those that the log says are missing. */
    private val missing = HashSet<String>()

    /** The proxy that leads out by [exit], or -1 while that can't be had. Asked for each connection. */
    fun port(exit: Exit): Int = ways[exit.id]?.takeIf { it.runs && address(exit.card) == it.address }?.port ?: -1

    /** From now on there is a way for each of [exits], as far as its network is there, and for no others. */
    @Synchronized
    fun sync(exits: Collection<Exit>) {
        wanted = exits.distinctBy { it.id }
        check()
    }

    /** Looks whether networks came or went, or an Xray ended by itself. */
    @Synchronized
    fun check() {
        val now = wanted.associateWith { address(it.card) }
        (ways.keys - wanted.map { it.id }.toSet()).forEach(::end)
        missing.retainAll(wanted.map { it.id }.toSet())
        now.forEach { (exit, at) -> ways[exit.id]?.let { if (!it.runs || it.address != at) end(exit.id) } }
        val new = now.filter { (exit, _) -> !ways.containsKey(exit.id) }
        if (new.isNotEmpty()) {
            val all = if (new.values.any { it != null }) cards() else emptyList()
            new.forEach { (exit, at) ->
                val card = all.firstOrNull { it.name == exit.card && it.address == at }
                when {
                    card == null -> if (missing.add(exit.id)) LogBus.w(null, "Apps that may only use ${exit.title} have no internet: this ${Os.DEVICE} isn't on that network")
                    exit.gateway.isNotEmpty() && !card.reaches(exit.gateway) ->
                        if (missing.add(exit.id)) LogBus.w(null, "Apps that may only use ${exit.title} have no internet: ${exit.gateway} is not in the network of ${exit.name}")
                    else -> runCatching { begin(exit, card) }.onFailure { LogBus.e(null, "The way out over ${exit.title} did not start: ${it.message}") }
                }
            }
        }
        ways.values.forEach { it.relay?.look?.invoke() }
        val all = ways.values.mapNotNull { it.gate }.sortedBy { it.port }
        if (all == told) return
        told = all
        gates(all)
    }

    private fun begin(exit: Exit, card: Card) {
        val port = ports.getOrPut(exit.id) { freePort() }
        val xray = if (exit.gateway.isEmpty() || relay != null) XrayProcess(program) { LogBus.i(null, "Xray: $it") }.apply {
            start(Outside.config(MacNetwork(card.name, card.dns), port, ipv6 = false, from = card.address))
        } else null
        val gate = Gate(port, card, exit.gateway)
        val relay = if (exit.gateway.isEmpty()) null else relay?.let { make -> runCatching { make(gate) }.onFailure { xray?.stop() }.getOrThrow() }
        ways[exit.id] = Way(relay?.proxy?.port ?: port, card.address, xray, gate.takeIf { xray == null }, relay)
        missing -= exit.id
        LogBus.i(null, "The way out over ${exit.title} is there")
    }

    private fun end(id: String) {
        val way = ways.remove(id) ?: return
        way.relay?.proxy?.close()
        way.relay?.end?.invoke()
        way.xray?.stop()
    }

    fun close() = sync(emptyList())
}

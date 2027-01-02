package app.tunely.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.tunely.data.AppRoutes
import app.tunely.data.Filter
import app.tunely.data.Forward
import app.tunely.data.ForwardType
import app.tunely.data.PortTunnel
import app.tunely.data.Profile
import app.tunely.data.SiteRules
import app.tunely.data.TunnelRule
import app.tunely.data.Vault
import app.tunely.service.Phase
import app.tunely.service.TunnelStatus
import app.tunely.ssh.formatBytes
import app.tunely.vpn.SharedProxy

/*
 * What the Proxy page says, on every system: [device] is "phone", "Mac" or "PC".
 */

/** What the Proxy page is made of: what is on this device, and what goes through an SSH server. */
enum class ProxyPart(val title: String) { PROXY("Proxy"), TUNNELS("Tunnels"), BRIDGE("Bridge") }

enum class PortMood { OFF, BUSY, UP, BAD }

/** How a port or reverse tunnel is doing, in a line. */
data class PortState(val text: String, val mood: PortMood)

fun portState(t: PortTunnel, statuses: Map<String, TunnelStatus>, now: Long, device: String): PortState {
    val st = statuses[t.key]
    if (!t.on) return PortState("Off", PortMood.OFF)
    return when (st?.phase) {
        Phase.ERROR -> PortState(st.message, PortMood.BAD)
        Phase.CONNECTED -> {
            val f = st.forwards[t.forward.id] ?: return PortState("Opening the port…", PortMood.BUSY)
            if (f.ok) PortState("Up for ${inWords(now - st.since)}", PortMood.UP)
            else PortState(refused(t, device), PortMood.BAD)
        }
        Phase.RECONNECTING -> PortState(
            // Without a time, it waits for something: its network, or the VPN.
            if (st.nextRetryAt == 0L) st.message.ifEmpty { "Reconnecting…" }
            else listOf(st.lastError, "trying again in ${((st.nextRetryAt - now) / 1000).coerceAtLeast(0)} s").filter { it.isNotBlank() }.joinToString(", ").replaceFirstChar { it.uppercase() },
            PortMood.BUSY,
        )
        else -> PortState("Connecting…", PortMood.BUSY)
    }
}

private fun refused(t: PortTunnel, device: String): String {
    val port = t.forward.bindPort
    return if (t.reverse) "The server doesn't open port $port. It may be in use there, or not allowed. Trying again"
    else "Port $port of this $device is in use, or may not be used. Trying again"
}

/** "12 days", "3 h", "5 min". */
internal fun inWords(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return when {
        s < 60 -> "$s s"
        s < 3600 -> "${s / 60} min"
        s < 86_400 -> "${s / 3600} h"
        else -> (s / 86_400).let { if (it == 1L) "1 day" else "$it days" }
    }
}

val Forward.isProxy: Boolean get() = !hasTarget

private fun isHere(host: String) = host.trim().lowercase() in setOf("127.0.0.1", "localhost", "::1")

fun Vault.serverOf(t: PortTunnel): Profile? = profiles.firstOrNull { it.id == t.server }

fun Vault.titleOf(t: PortTunnel): String = t.name.ifBlank { serverOf(t)?.displayName ?: "Deleted server" }

/** Where one listens, and where it leads: the two sides of the arrow in its row. */
fun Vault.endsOf(t: PortTunnel, device: String): Pair<String, String> {
    val f = t.forward
    val server = serverOf(t)
    val name = server?.displayName ?: "the server"
    val from = if (!t.reverse) "${if (f.open) "0.0.0.0" else f.bindHost}:${f.bindPort}" else if (f.open) "${server?.host}:${f.bindPort}" else "${f.bindHost}:${f.bindPort} there"
    val to = when (f.type) {
        ForwardType.REMOTE -> if (isHere(f.targetHost)) "this $device, port ${f.targetPort}" else "${f.targetHost}:${f.targetPort}"
        ForwardType.REMOTE_SOCKS -> if (t.exit == AppRoutes.DIRECT) "this $device's internet" else if (t.exit == SiteRules.VPN) "the VPN" else exitName(t.exit)
        ForwardType.LOCAL -> if (isHere(f.targetHost)) "port ${f.targetPort} of $name" else "${f.targetHost}:${f.targetPort} behind $name"
        ForwardType.DYNAMIC -> "the internet of $name"
    }
    return from to to
}

/** "2 reverse tunnels up", or how many of them, or nothing while none is on. */
fun tunnelsLine(vault: Vault, statuses: Map<String, TunnelStatus>): String {
    fun line(on: List<PortTunnel>, one: String): String {
        val up = on.count { isUp(it, statuses) }
        val what = if (on.size == 1) one else one + "s"
        return if (on.isEmpty()) "" else if (up == on.size) "$up $what up" else "$up of ${on.size} $what up"
    }
    val (bridges, others) = vault.wantedTunnels.filter { it.reverse }.partition { it.bridge }
    return listOf(line(others, "reverse tunnel"), line(bridges, "bridge")).filter { it.isNotEmpty() }.joinToString(", ")
}

fun isUp(t: PortTunnel, statuses: Map<String, TunnelStatus>): Boolean = statuses[t.key]?.let { it.phase == Phase.CONNECTED && it.forwards[t.forward.id]?.ok == true } == true

/** How all of the [tunnelsLine] is doing. */
fun tunnelsMood(vault: Vault, statuses: Map<String, TunnelStatus>): PortMood {
    val on = vault.wantedTunnels.filter { it.reverse }
    return when {
        on.isEmpty() -> PortMood.OFF
        on.all { isUp(it, statuses) } -> PortMood.UP
        on.any { statuses[it.key]?.phase == Phase.ERROR } -> PortMood.BAD
        else -> PortMood.BUSY
    }
}

/** Under the title of the page, and in its row on the home page. [network] is "hotspot" or "local network", and [live] what uses the proxy now. */
fun proxyLine(vault: Vault, statuses: Map<String, TunnelStatus>, shared: SharedProxy.State, network: String, live: ProxyLive?, device: String): String = listOf(
    live?.let { it.line(device) + if (it.rate > 0) ", ${formatBytes(it.rate)}/s" else "" }.orEmpty(),
    tunnelsLine(vault, statuses),
    when {
        !vault.shareProxy || vault.chain.isEmpty() -> ""
        shared.taken.isNotEmpty() -> "port in use on the $network"
        // Who uses it says more than whether it is there.
        live != null -> ""
        shared.addresses.isEmpty() -> if (network == "hotspot") "hotspot off" else "no $network"
        shared.devices > 0 -> "${devices(shared.devices)} on the $network"
        else -> "shared with the $network"
    },
).filter { it.isNotEmpty() }.joinToString(", ").replaceFirstChar { it.uppercase() }

fun devices(n: Int) = if (n == 1) "1 device" else "$n devices"

/** What someone wants to do, when they add one. */
enum class PortStart(val type: ForwardType) {
    GIVE(ForwardType.REMOTE_SOCKS), REACH(ForwardType.REMOTE), OPEN(ForwardType.LOCAL);

    fun title(device: String) = when (this) {
        GIVE -> "Give internet to a server"
        REACH -> "Reach this $device from outside"
        OPEN -> "Open something behind a server"
    }

    fun text(device: String) = when (this) {
        GIVE -> "Programs on the server go online through this $device, or through a VPN on it"
        REACH -> "A port on the server opens a port here"
        OPEN -> "A panel or database that only the server can reach"
    }
}

/** Where a server's internet may come from; see [PortTunnel.exit]. */
data class TunnelExit(val target: String, val title: String, val text: String)

/** The choices for a tunnel to [server], out of [connections]. The server can't get its internet from itself. */
fun tunnelExits(connections: List<Profile>, server: String, device: String): List<TunnelExit> =
    listOf(TunnelExit(AppRoutes.DIRECT, "Direct", "This $device's own internet, without a VPN")) +
        connections.filter { !it.isKeyhan && it.id != server }.map { TunnelExit(it.id, it.displayName, "Connects by itself, also while the VPN is off") } +
        TunnelExit(SiteRules.VPN, "Whatever VPN is on", "Follows the switch on Home")

fun Vault.exitName(target: String): String = when (target) {
    AppRoutes.DIRECT -> "Direct"
    AppRoutes.BLOCK -> "Blocked"
    SiteRules.VPN -> "Whatever VPN is on"
    else -> profiles.firstOrNull { it.id == target }?.displayName ?: "Deleted connection"
}

/** Why nothing gets through [t] although it is up: what its internet comes from isn't there. Null if it is. */
fun Vault.exitTrouble(t: PortTunnel, statuses: Map<String, TunnelStatus>): String? {
    if (!t.givesInternet || !t.on || t.exit == AppRoutes.DIRECT) return null
    val id = if (t.exit == SiteRules.VPN) chain.lastOrNull()?.id ?: return "The VPN is off, so the server has no internet now" else t.exit
    val st = statuses[id]
    return when (st?.phase) {
        Phase.CONNECTED -> null
        Phase.ERROR -> "${exitName(id)} doesn't connect: ${st.message}"
        else -> "Waiting for ${exitName(id)}"
    }
}

/** What to enter in programs on the server. The "h" leaves names to be looked up at this end. */
val PortTunnel.proxyAddress: String get() = "socks5h://${forward.bindHost.takeUnless { forward.open } ?: "127.0.0.1"}:${forward.bindPort}"

/** An exception of a tunnel as it is typed in: some sites go another way than [PortTunnel.exit]. */
class TunnelRuleForm(val tunnel: PortTunnel, val saved: TunnelRule?) {
    /** A service or a country, and not an address. */
    var listed by mutableStateOf(saved?.site?.isNotEmpty() == true)
    /** A key of [SiteRules]. */
    var site by mutableStateOf(saved?.site.orEmpty())
    var text by mutableStateOf(saved?.takeIf { it.site.isEmpty() }?.filter?.let { it.site.ifEmpty { if (it.portText.isEmpty()) "*" else "" } }.orEmpty())
    var ports by mutableStateOf(saved?.filter?.portText.orEmpty())
    var target by mutableStateOf(saved?.target ?: if (tunnel.exit == AppRoutes.DIRECT) SiteRules.VPN else AppRoutes.DIRECT)

    val problem: String? get() = if (listed) null else Filter.problemOf(text, ports)
    val value: TunnelRule?
        get() {
            val on = saved?.on ?: true
            return if (listed) site.takeIf { it.isNotEmpty() }?.let { TunnelRule(Filter(target = target, on = on), it) }
            else Filter.parse(text, ports)?.let { TunnelRule(it.copy(target = target, on = on)) }
        }
}

/** What is typed into the page of a port or reverse tunnel. */
class PortForm(private val first: PortTunnel, private val device: String) {
    val reverse = first.reverse
    private val fresh = first.server.isEmpty()

    var name by mutableStateOf(first.name)
    var server by mutableStateOf(first.server)
    var proxy by mutableStateOf(first.forward.isProxy)
        private set
    var port by mutableStateOf(if (first.forward.bindPort > 0) "${first.forward.bindPort}" else "")
    /** Not only for the machine that it is on. */
    var open by mutableStateOf(first.forward.open)
    var host by mutableStateOf(if (isHere(first.forward.targetHost)) "" else first.forward.targetHost)
    var targetPort by mutableStateOf(if (first.forward.targetPort > 0) "${first.forward.targetPort}" else "")
    /** For a proxy on the server: where its traffic comes out. */
    var exit by mutableStateOf(first.exit)
    /** Gives a server internet, which has a page of its own. */
    val gives = first.givesInternet
    var viaVpn by mutableStateOf(first.viaVpn)
    var always by mutableStateOf(first.always)

    /** The usual port goes with the kind, as long as it wasn't changed. */
    fun choose(isProxy: Boolean) {
        if (isProxy == proxy) return
        proxy = isProxy
        if (isProxy && port == PORT) port = PROXY_PORT else if (!isProxy && port == PROXY_PORT) port = PORT
    }

    val value: PortTunnel
        get() {
            val old = first.forward
            val t = first.copy(
                name = name.trim(), server = server, always = always, viaVpn = viaVpn, on = first.on || fresh,
                forward = old.copy(
                    type = if (reverse) (if (proxy) ForwardType.REMOTE_SOCKS else ForwardType.REMOTE) else if (proxy) ForwardType.DYNAMIC else ForwardType.LOCAL,
                    // One address of several, from an older version, stays as it is until this is changed.
                    bindHost = if (open == old.open) old.bindHost else if (open) "0.0.0.0" else "127.0.0.1",
                    bindPort = port.trim().toIntOrNull() ?: 0,
                    targetHost = host.trim().ifEmpty { "127.0.0.1" },
                    targetPort = targetPort.trim().toIntOrNull() ?: 0,
                ),
            )
            return if (t.givesInternet) t.withExit(exit) else t
        }

    fun problem(vault: Vault): String? = vault.problemOf(value)

    /** What it will do, in a sentence. */
    fun explain(vault: Vault): String {
        val p = port.ifBlank { "…" }
        val t = targetPort.ifBlank { "…" }
        val there = vault.profiles.firstOrNull { it.id == server }?.displayName ?: "the server"
        return when {
            reverse && proxy -> "Programs on $there that use the proxy at port $p go out through ${if (exit == AppRoutes.DIRECT) "this $device's internet" else if (exit == SiteRules.VPN) "the VPN of this $device" else vault.exitName(exit)}."
            reverse -> "Whoever opens port $p of $there reaches ${if (host.isBlank() || isHere(host)) "port $t of this $device" else "${host.trim()}:$t, as this $device sees it"}."
            proxy -> "Apps that use the proxy at port $p of this $device go out through $there."
            else -> "Whoever opens port $p of this $device reaches ${if (host.isBlank() || isHere(host)) "port $t of $there" else "${host.trim()}:$t, as $there sees it"}."
        }
    }

    /** What is under "More options", while that is folded. */
    val more: String get() = listOfNotNull(if (open) "Everyone who can reach the server can use it" else "Only the server can use it", if (viaVpn) "through the VPN" else null, if (always) "always on" else "not always on").joinToString(" · ")

    /** Something to know before it is saved, or null. */
    fun warning(): String? {
        val p = port.trim().toIntOrNull() ?: 0
        return when {
            open && reverse && proxy -> "This opens the proxy to everyone who can reach the server, with no password. Choose \"Only the server itself\" unless a firewall protects the port."
            open && !reverse -> "Other devices on your network can use this port, with no password."
            p in 1..1023 && reverse -> "Ports below 1024 need a login as root on the server."
            p in 1..1023 -> "Most systems don't let apps open ports below 1024."
            else -> null
        }
    }

    companion object {
        private const val PORT = "8080"
        private const val PROXY_PORT = "1080"

        /** An empty one for [start]. It has the only server there is. */
        fun new(vault: Vault, start: PortStart): PortTunnel = PortTunnel(
            forward = when (start) {
                PortStart.GIVE -> Forward(type = start.type, bindHost = "127.0.0.1", bindPort = PROXY_PORT.toInt())
                PortStart.REACH -> Forward(type = start.type, bindHost = "127.0.0.1")
                PortStart.OPEN -> Forward(type = start.type, bindHost = "127.0.0.1", bindPort = 0, targetPort = 0)
            },
        ).let { t -> t.copy(server = vault.sshServers.singleOrNull()?.id ?: "") }
    }
}

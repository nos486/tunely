package app.tunely.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.tunely.data.Forward
import app.tunely.data.ForwardType
import app.tunely.data.PortTunnel
import app.tunely.data.Profile
import app.tunely.data.Vault
import app.tunely.service.Phase
import app.tunely.service.TunnelStatus
import app.tunely.ssh.formatBytes
import app.tunely.vpn.SharedProxy

/*
 * What the Proxy page says, on every system: [device] is "phone", "Mac" or "PC".
 */

/** What the Proxy page is made of: what is on this device, and what goes through an SSH server. */
enum class ProxyPart(val title: String) { PROXY("Proxy"), TUNNELS("Tunnels") }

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
        ForwardType.REMOTE_SOCKS -> if (f.viaVpn) "the VPN" else "this $device's internet"
        ForwardType.LOCAL -> if (isHere(f.targetHost)) "port ${f.targetPort} of $name" else "${f.targetHost}:${f.targetPort} behind $name"
        ForwardType.DYNAMIC -> "the internet of $name"
    }
    return from to to
}

/** "2 reverse tunnels up", or how many of them, or nothing while none is on. */
fun tunnelsLine(vault: Vault, statuses: Map<String, TunnelStatus>): String {
    val on = vault.wantedTunnels.filter { it.reverse }
    val up = on.count { isUp(it, statuses) }
    val what = if (on.size == 1) "reverse tunnel" else "reverse tunnels"
    return if (on.isEmpty()) "" else if (up == on.size) "$up $what up" else "$up of ${on.size} $what up"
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
    var exitsAtVpn by mutableStateOf(first.forward.viaVpn)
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
            return first.copy(
                name = name.trim(), server = server, always = always, viaVpn = viaVpn, on = first.on || fresh,
                forward = old.copy(
                    type = if (reverse) (if (proxy) ForwardType.REMOTE_SOCKS else ForwardType.REMOTE) else if (proxy) ForwardType.DYNAMIC else ForwardType.LOCAL,
                    // One address of several, from an older version, stays as it is until this is changed.
                    bindHost = if (open == old.open) old.bindHost else if (open) "0.0.0.0" else "127.0.0.1",
                    bindPort = port.trim().toIntOrNull() ?: 0,
                    targetHost = host.trim().ifEmpty { "127.0.0.1" },
                    targetPort = targetPort.trim().toIntOrNull() ?: 0,
                    viaVpn = reverse && proxy && exitsAtVpn,
                ),
            )
        }

    fun problem(vault: Vault): String? = vault.problemOf(value)

    /** What it will do, in a sentence. */
    fun explain(vault: Vault): String {
        val p = port.ifBlank { "…" }
        val t = targetPort.ifBlank { "…" }
        val there = vault.profiles.firstOrNull { it.id == server }?.displayName ?: "the server"
        return when {
            reverse && proxy -> "Programs on $there that use the proxy at port $p go out through ${if (exitsAtVpn) "the VPN of this $device" else "this $device's internet"}."
            reverse -> "Whoever opens port $p of $there reaches ${if (host.isBlank() || isHere(host)) "port $t of this $device" else "${host.trim()}:$t, as this $device sees it"}."
            proxy -> "Apps that use the proxy at port $p of this $device go out through $there."
            else -> "Whoever opens port $p of this $device reaches ${if (host.isBlank() || isHere(host)) "port $t of $there" else "${host.trim()}:$t, as $there sees it"}."
        }
    }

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

        /** An empty one: a reverse tunnel, or with [reverse] false a port of this device. It starts with the only server there is. */
        fun new(vault: Vault, reverse: Boolean): PortTunnel = PortTunnel(
            forward = if (reverse) Forward(type = ForwardType.REMOTE, bindHost = "127.0.0.1") else Forward(type = ForwardType.LOCAL, bindHost = "127.0.0.1", bindPort = 0, targetPort = 0),
        ).let { t -> t.copy(server = vault.profiles.singleOrNull { it.isSsh }?.id ?: "") }
    }
}

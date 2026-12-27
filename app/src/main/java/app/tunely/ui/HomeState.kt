package app.tunely.ui

import androidx.compose.ui.graphics.Color
import app.tunely.data.Vault
import app.tunely.service.Phase
import app.tunely.service.TunnelStatus
import app.tunely.vpn.ProxyDoors
import app.tunely.vpn.VpnState

enum class Mood { OFF, BUSY, ON, BAD }

/** How the phone's connection is doing, in words and a color. */
class StateView(val mood: Mood, val short: String, val text: String, val color: Color)

/** The VPN is connected and the firewall off, so nobody is sent to it. */
const val PROXY_ONLY = "Proxy only"

/** [address] is where the proxy is, or empty when its ports could not be had. */
private fun proxyText(address: String): String =
    if (address.isEmpty()) "Another app has the ports of its proxy. Choose others on the Proxy page." else "For apps that you point at $address. The firewall sends all of them through it."

/** The state of the whole chain: it is only as good as its worst connection. [taken] are ports that the proxy could not have. */
fun stateOf(vault: Vault, statuses: Map<String, TunnelStatus>, vpn: VpnState, now: Long, taken: Set<Int> = emptySet()): StateView {
    fun name(id: String) = vault.profiles.firstOrNull { it.id == id }?.displayName.orEmpty()
    val top = vault.chain.lastOrNull()
    if (top == null) {
        val failed = vault.plan.firstOrNull { statuses[it.id]?.phase == Phase.ERROR }
        return if (failed == null) StateView(Mood.OFF, "VPN not connected", "", StatusColors.Off)
        else StateView(Mood.BAD, "Stopped", "${name(failed.id)}: ${statuses[failed.id]?.message.orEmpty()}", StatusColors.Bad)
    }
    val waiting = vault.chain.firstOrNull { statuses[it.id]?.phase != Phase.CONNECTED }
    val s = waiting?.let { statuses[it.id] }
    val problem = vpn.problems[top.id]
    // Said because it looks as if the internet were broken.
    val held = if (vault.on) " Until then, nothing goes out." else ""
    return when {
        waiting != null && s?.phase == Phase.ERROR -> StateView(Mood.BAD, "Failed", "${name(waiting.id)}: ${s.message}", StatusColors.Bad)
        waiting != null && s?.phase == Phase.RECONNECTING && s.message.isNotEmpty() -> StateView(Mood.BUSY, s.message, "${name(waiting.id)} may not use another network", StatusColors.Warn)
        waiting != null && s?.phase == Phase.RECONNECTING -> StateView(
            Mood.BUSY, "Reconnecting", "${name(waiting.id)}: again in ${((s.nextRetryAt - now) / 1000).coerceAtLeast(0)} s.$held ${s.lastError}".trim(), StatusColors.Warn,
        )
        waiting != null -> StateView(Mood.BUSY, "Connecting", "To ${name(waiting.id)}…$held", StatusColors.Warn)
        !vault.on -> StateView(Mood.ON, PROXY_ONLY, proxyText(ProxyDoors.address(ProxyDoors.of(vault, top.id) - taken)), StatusColors.Good)
        vpn.takenAway -> StateView(Mood.BAD, "Not in use", "Another VPN app is on, so apps don't come to ${name(top.id)}", StatusColors.Bad)
        problem != null -> StateView(Mood.BAD, "VPN problem", problem, StatusColors.Bad)
        vpn.ownerId != top.id || !vpn.up -> StateView(Mood.BUSY, "Starting the VPN", "Sending the phone's traffic through it…", StatusColors.Warn)
        else -> StateView(Mood.ON, "Connected", "", StatusColors.Good)
    }
}

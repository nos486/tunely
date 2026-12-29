package app.tunely.data

import kotlinx.serialization.Serializable

/**
 * Which connection the phone uses on a network: on the Wi-Fi called [wifi], or without a name on all of
 * the kind [net]. [use] is a connection's id, or [OFF] for none.
 */
@Serializable
data class NetRule(
    val id: String = newId(),
    val net: NetPin = NetPin.WIFI,
    val wifi: String = "",
    val use: String = "",
) {
    /** Two rules with the same one would be about the same network. */
    val place: String get() = "$net:$wifi"

    companion object {
        /** The VPN is disconnected there. */
        const val OFF = "off"
    }
}

/** The network that the phone is on. [wifi] is its name, empty if it has none or Android keeps it to itself. */
data class NetNow(val net: NetPin, val wifi: String = "")

/** What to do on a network: [rule] if there is one for it, and [mark] to remember that it was done. */
class NetStep(val mark: String, val rule: NetRule?)

/** Tunely has to notice when the phone changes networks. */
val Vault.switchesByNet: Boolean get() = netSwitch && netRules.isNotEmpty()

/** The rule for [now]: one for just this Wi-Fi comes before the one for every Wi-Fi. */
fun Vault.ruleOn(now: NetNow): NetRule? {
    val same = netRules.filter { it.net == now.net }
    return same.firstOrNull { it.wifi.isNotEmpty() && it.wifi == now.wifi } ?: same.firstOrNull { it.wifi.isEmpty() }
}

/**
 * What the phone's arrival on [now] asks for, or null if that was done already. A rule counts once for each
 * arrival, so what the user turns on or off after it stays that way until the network changes.
 */
fun Vault.netStep(now: NetNow): NetStep? {
    if (!switchesByNet) return null
    val rule = ruleOn(now)
    val mark = "${now.net}:${now.wifi}>${rule?.use.orEmpty()}"
    return if (mark == netMark) null else NetStep(mark, rule)
}

/** With [rule] added, or in the place of the one it was made from, and of any other for the same network. */
fun Vault.withNetRule(rule: NetRule): Vault {
    val others = netRules.filter { it.id == rule.id || it.place != rule.place }
    return copy(netRules = if (others.any { it.id == rule.id }) others.map { if (it.id == rule.id) rule else it } else others + rule)
}

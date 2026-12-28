package app.tunely.mac.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import app.tunely.Attention
import app.tunely.data.Exit
import app.tunely.data.Store
import app.tunely.data.Vault
import app.tunely.mac.Card
import app.tunely.mac.CardKind
import app.tunely.mac.Cards
import app.tunely.mac.Os
import app.tunely.ui.TnIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

/*
 * The networks of this computer that apps can be kept to: Wi-Fi, a cable, a USB modem.
 */

/** What the tests show instead of the computer's own. */
internal var showCards: List<Card>? = null

/** The cards that are on a network now, or null until that is known. Looks again while the window is open. */
@Composable
internal fun rememberCards(): List<Card>? {
    var cards by remember { mutableStateOf(showCards) }
    LaunchedEffect(Unit) {
        Attention.watched.collectLatest { seen ->
            while (seen) {
                cards = showCards ?: withContext(Dispatchers.IO) { Cards.read() }
                delay(4_000)
            }
        }
    }
    return cards
}

private const val EXIT = "exit:"

/** Stands for the apps that go out by this, where the apps of a way are picked. */
internal fun targetOf(exit: Exit): String = "$EXIT${exit.gateway}|${exit.card}|${exit.name}"

internal fun exitOf(target: String): Exit? =
    if (!target.startsWith(EXIT)) null else target.removePrefix(EXIT).split('|', limit = 3).let { (gateway, card, name) -> Exit(card, name, gateway) }

private val CardKind?.icon: ImageVector get() = when (this) {
    CardKind.WIFI -> TnIcons.Wifi
    CardKind.MOBILE -> TnIcons.Signal
    else -> TnIcons.Cable
}

private fun Card.exit() = Exit(name, title)

/** "wlan0, 192.168.1.20". On Windows the card's name is its title already. */
private fun Card.line(): String = (if (name == title) "" else "$name, ") + address + if (gateway == null) ", leads to no internet" else ""

private const val GONE = "Not connected now, so its apps have no internet"

/** On the firewall's page: each network, and the apps that may only go out by it. */
@Composable
internal fun NetworkLimits(vault: Vault, actions: Actions) {
    val cards = rememberCards().orEmpty()
    val routed = vault.appRoutes.routed
    val used = routed.values.distinctBy { it.id }
    // With a single network and nothing chosen there is nothing to say.
    val all = (used + cards.map { it.exit() }.takeIf { cards.size > 1 }.orEmpty()).distinctBy { it.id }
    if (all.isEmpty()) return
    Caption("Apps on one network only")
    Rows(*all.map<Exit, @Composable () -> Unit> { e ->
        {
            val card = cards.firstOrNull { it.name == e.card }
            Limit(e.title, card?.line() ?: GONE, routed.filterValues { it.id == e.id }.keys, if (card == null) Status.Bad else accent, card?.kind.icon) { actions.picking = targetOf(e) }
        }
    }.toTypedArray())
    Note("They go around the VPN, over that network or not at all: while it is gone, they are blocked.")
}

/** In an app's sheet: the one network that it may go out by. */
@Composable
internal fun AppNetworks(app: String, vault: Vault, actions: Actions) {
    val cards = rememberCards() ?: return
    val exit = vault.appRoutes.routed[app]
    val gone = exit != null && cards.none { it.name == exit.card }
    if (cards.isEmpty() && !gone) return
    Caption("Or around the VPN, over one network only")
    cards.forEach { c ->
        val on = exit?.card == c.name
        Option(c.title, c.line(), on, { WayIcon(c.kind.icon, accent) }) { if (!on) actions.save { Store.setExit(app, c.exit()) } }
        if (on && Os.GATEWAYS) GatewayField(app, exit, c, actions)
    }
    if (gone) Option(exit.title, GONE, true, { WayIcon(TnIcons.Cable, Status.Bad) }) {}
    Note("If that network is gone, this app is blocked rather than sent another way.")
    if (exit != null) WallHint(vault, actions)
}

/** Leaves the network by another address in it than the usual one: a second router, for example. */
@Composable
private fun GatewayField(app: String, exit: Exit, card: Card, actions: Actions) {
    var text by remember(app, exit.id) { mutableStateOf(exit.gateway) }
    val ip = text.trim()
    val fits = ip.isEmpty() || card.reaches(ip)
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field("Gateway", text, { text = it }, Modifier.weight(1f), hint = card.gateway?.let { "$it, the network's own" } ?: "An address in this network")
        if (ip != exit.gateway) Action("Save", strong = true, enabled = fits) { actions.save { Store.setExit(app, exit.copy(gateway = if (ip == card.gateway) "" else ip)) } }
    }
    if (!fits) Note("A gateway is another address in the same network as ${card.address}", Status.Bad)
}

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
import app.tunely.ui.ANY_NETWORK
import app.tunely.ui.AROUND_NOTE
import app.tunely.ui.GATEWAY_TITLE
import app.tunely.ui.NETWORKS_TITLE
import app.tunely.ui.ONE_NETWORK_TITLE
import app.tunely.ui.TnIcons
import app.tunely.ui.networksNote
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

internal fun Card.exit() = Exit(name, kind.words)

/** "wlan0, 192.168.1.20", with what the system calls it. */
private fun Card.line(): String = listOf(if (title == kind.words) name else title, address).joinToString(", ") + if (gateway == null) ", leads to no internet" else ""

private val Exit.only: String get() = name.ifEmpty { card } + " only" + if (gateway.isEmpty()) "" else ", by $gateway"

private const val GONE = "Not connected now, so its apps have no internet"

/** On the firewall's page: each network, and the apps that may only go out by it. */
@Composable
internal fun NetworkLimits(vault: Vault, actions: Actions) {
    val cards = rememberCards().orEmpty().sortedBy { it.kind }
    val routed = vault.appRoutes.routed
    // Those by another gateway come after their network.
    val all = (cards.flatMap { c -> listOf(c.exit()) + routed.values.filter { it.card == c.name } } + routed.values).distinctBy { it.id }
    if (all.isEmpty()) return
    Caption(NETWORKS_TITLE)
    Rows(*all.map<Exit, @Composable () -> Unit> { e ->
        {
            val card = cards.firstOrNull { it.name == e.card }
            Limit(e.only, card?.line() ?: GONE, routed.filterValues { it.id == e.id }.keys, if (card == null) Status.Bad else accent, card?.kind.icon) { actions.picking = targetOf(e) }
        }
    }.toTypedArray())
    Note(networksNote(around = true))
}

/** In an app's sheet: the one network that it may go out by. */
@Composable
internal fun AppNetworks(app: String, vault: Vault, actions: Actions) {
    val cards = rememberCards()?.sortedBy { it.kind } ?: return
    val exit = vault.appRoutes.routed[app]
    val gone = exit != null && cards.none { it.name == exit.card }
    if (cards.isEmpty() && !gone) return
    Caption(ONE_NETWORK_TITLE)
    Option(ANY_NETWORK, "Whatever this ${Os.DEVICE} is using", exit == null, { WayIcon(TnIcons.Globe, muted) }) { if (exit != null) actions.save { Store.setApp(app, null) } }
    cards.forEach { c ->
        val on = exit?.card == c.name
        Option(c.kind.words + " only", c.line(), on, { WayIcon(c.kind.icon, accent) }) { if (!on) actions.save { Store.setExit(app, c.exit()) } }
        if (on) GatewayField(app, exit, c, actions)
    }
    if (gone) Option(exit.only, GONE, true, { WayIcon(TnIcons.Cable, Status.Bad) }) {}
    if (exit == null) return
    Note("Only over ${exit.name.ifEmpty { exit.card }}, $AROUND_NOTE, and no internet without it.")
    WallHint(vault, actions)
}

/** Leaves the network by another address in it than the usual one: a second router, for example. */
@Composable
private fun GatewayField(app: String, exit: Exit, card: Card, actions: Actions) {
    var text by remember(app, exit.id) { mutableStateOf(exit.gateway) }
    val ip = text.trim()
    val fits = ip.isEmpty() || card.reaches(ip)
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Field(GATEWAY_TITLE, text, { text = it }, Modifier.weight(1f), hint = card.gateway?.let { "$it, the network's own" } ?: "An address in this network")
        if (ip != exit.gateway) Action("Save", strong = true, enabled = fits) { actions.save { Store.setExit(app, exit.copy(gateway = if (ip == card.gateway) "" else ip)) } }
    }
    // Already while it is typed, before it is saved.
    if (ip.isNotEmpty() && ip != card.gateway) Os.GATEWAY_NOTE?.let { Note(it) }
    if (!fits) Note("A gateway is another address in the same network as ${card.address}", Status.Bad)
}

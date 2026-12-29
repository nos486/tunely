package app.tunely.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tunely.data.AppRoutes
import app.tunely.data.NetPin
import app.tunely.data.OnNewApp
import app.tunely.data.SiteRules
import app.tunely.data.Store
import app.tunely.data.Vault
import app.tunely.data.simple
import app.tunely.vpn.VpnBridge
import java.util.Locale
import kotlinx.coroutines.delay

/** Why the firewall doesn't work now although it should, or null. */
@Composable
internal fun firewallProblem(vault: Vault): String? {
    val vpn by VpnBridge.state.collectAsState()
    var late by remember { mutableStateOf(false) }
    val missing = vault.on && !vpn.up && !vpn.walled
    LaunchedEffect(missing) {
        late = false
        // It takes a moment to start.
        if (missing) delay(2_000)
        late = missing
    }
    return if (!missing || !late) null
    else if (vault.simple) (if (vpn.takenAway) "Another VPN app is on, and Android allows only one at a time." else "Android has to allow the VPN first. Until then, nothing goes through it.")
    else if (vpn.takenAway) "The firewall is not working: another VPN app is on, and Android allows only one at a time."
    else "The firewall is not working yet. Android has to allow it: it asks as if for a VPN."
}

@Composable
internal fun FirewallProblem(vault: Vault) {
    val fix = rememberFirewallStart()
    firewallProblem(vault)?.let { Note(it, Tone.Bad) { TonalButton(onClick = fix) { Text("Turn on") } } }
}

/** Next to a choice that the firewall carries out: when it holds. */
@Composable
fun FirewallHint(vault: Vault) {
    if (vault.on) Muted("Holds with the VPN and without it, as long as the firewall is on.", Modifier.padding(horizontal = 2.dp))
    else Note("The firewall is off, so this waits until you turn it on.") { TonalButton(onClick = { Store.setFirewall(true) }) { Text("Turn on") } }
}

/** What the Firewall tab is made of. */
enum class FirewallPart(val title: String) { OVERVIEW("Overview"), RULES("Rules"), LIVE("Live") }

/** Where the parts of the Firewall tab lead. */
class FirewallLinks(
    /** Opens the list of apps that have one limit. */
    val onPickApps: (String) -> Unit,
    val onAddRule: () -> Unit,
    val onRule: (String) -> Unit,
    val onOwnRule: (String?) -> Unit,
    /** Opens the requests of an app. */
    val onRequests: (String) -> Unit,
    val onPickRequests: () -> Unit,
    val onProfile: (String?) -> Unit,
    /** Opens a group of apps. */
    val onGroup: (String?) -> Unit = {},
)

/** The firewall: its switch, what it does now, the limits for apps, the rules for sites and addresses, and the requests as they happen. */
@Composable
fun FirewallScreen(part: FirewallPart, onPart: (FirewallPart) -> Unit, links: FirewallLinks) {
    val vault by Store.vault.collectAsState()
    val broken = firewallProblem(vault) != null
    val kept = rememberSaveableStateHolder()
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            // Also behind the parts, or what scrolls under them shows through.
            Column(Modifier.background(MaterialTheme.colorScheme.background)) {
                TabTopBar("Firewall", if (broken) "Not working" else if (vault.on) "On" else "Off") {
                    ProfileButton(links.onProfile)
                    if (part == FirewallPart.RULES) IconAction(TnIcons.Plus, "Add a rule", links.onAddRule, filled = true)
                    Toggle(vault.on, { Store.setFirewall(it) }, Modifier.semantics { contentDescription = if (vault.on) "Turn the firewall off" else "Turn the firewall on" })
                }
                Segmented(FirewallPart.entries.map { it.title }, part.ordinal, { onPart(FirewallPart.entries[it]) }, Modifier.padding(start = Ds.screen, end = Ds.screen, bottom = 8.dp))
            }
        },
    ) { pad ->
        val padding = PaddingValues(start = Ds.screen, end = Ds.screen, top = pad.calculateTopPadding() + 6.dp, bottom = pad.calculateBottomPadding() + 24.dp)
        kept.SaveableStateProvider(part) {
            when (part) {
                FirewallPart.OVERVIEW -> FirewallOverview(vault, padding, onPart, links)
                FirewallPart.RULES -> RulesList(padding, links.onAddRule, links.onRule, links.onOwnRule, links.onPickApps, links.onGroup)
                FirewallPart.LIVE -> RequestsList(null, links.onRequests, links.onPickRequests, padding = padding)
            }
        }
    }
}

/** What the firewall does now, in numbers that lead to the other parts, and the apps that it stops. */
@Composable
private fun FirewallOverview(vault: Vault, padding: PaddingValues, onPart: (FirewallPart) -> Unit, links: FirewallLinks) {
    val routes = vault.appRoutes
    val seen = rememberBlocked(1)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding), verticalArrangement = Arrangement.spacedBy(Ds.gapXl)) {
        FirewallHint(vault)
        FirewallProblem(vault)
        val rules = vault.rules.size + vault.ownRules.count { it.on } + routes.filters.values.sumOf { l -> l.count { it.on } }
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Ds.gapM)) {
            Tile(TnIcons.Route, "$rules", if (rules == 1) "Rule" else "Rules", "For sites, addresses and ports", Modifier.weight(1f).fillMaxHeight()) { onPart(FirewallPart.RULES) }
            Tile(
                TnIcons.Pulse, if (vault.looks || seen.requests.all > 0) count(seen.requests.all) else "Off", "Live requests",
                if (vault.looks || seen.requests.all > 0) "${count(seen.requests.blocked)} blocked today" else "See where apps connect to", Modifier.weight(1f).fillMaxHeight(),
            ) { onPart(FirewallPart.LIVE) }
        }
        FirewallLimits(vault, links.onPickApps)
        VpnOnlyProblem(vault)
        NewAppsPanel(vault)
        Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Muted("Battery: the firewall alone, blocking and \"Wi-Fi only\" cost practically nothing. On Wi-Fi, mobile data is switched on while a \"Mobile data only\" app uses the internet, and that takes some.")
            Muted("For \"VPN only\" apps, their connection stays on while the VPN is off, which takes about as much battery as the VPN does when only those apps use it.")
            Muted("Android's VPN is up for as long as the firewall is on, and Android shows its key. Turning a connection on or off or switching to another doesn't end it, and nothing goes out while one is starting. With the firewall off, a connection is only a proxy.")
            Muted("Rules for sites hold while the VPN is connected.")
        }
    }
}

private fun count(n: Long) = "%,d".format(Locale.US, n)

/** A number of the firewall, and the way to what it counts. */
@Composable
private fun Tile(icon: ImageVector, value: String, title: String, text: String, modifier: Modifier, onClick: () -> Unit) {
    Panel(modifier, onClick = onClick, spacing = 6.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(value, Modifier.weight(1f), fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Column {
            Text(title, fontWeight = FontWeight.Medium, fontSize = Ds.textName)
            Muted(text)
        }
    }
}

/** The apps with each kind of limit. A tap opens the list. */
@Composable
private fun FirewallLimits(vault: Vault, onPickApps: (String) -> Unit) {
    val routes = vault.appRoutes
    fun pinned(net: NetPin) = routes.pinned.filterValues { it == net }.keys
    Rows(
        listOf<@Composable () -> Unit>(
            { Limit("Blocked", if (routes.othersBlocked) "All other apps are blocked too" else "No internet at all", routes.blocked) { onPickApps(AppRoutes.BLOCK) } },
            { Limit(VPN_ONLY_TITLE, "No internet without the VPN, even while it is off for all others", routes.vpnOnly) { onPickApps(AppRoutes.VPN_ONLY) } },
        ),
    )
    Caption(NETWORKS_TITLE, Modifier.padding(start = 2.dp, top = 6.dp))
    Rows(NetPin.entries.filter { it != NetPin.ANY }.map<NetPin, @Composable () -> Unit> { net -> { Limit(net.title, net.line, pinned(net)) { onPickApps(targetOf(net)) } } })
    Muted(networksNote(around = false), Modifier.padding(horizontal = 2.dp))
}

@Composable
private fun NewAppsPanel(vault: Vault) = Panel {
    ListRow(
        "Newly installed apps",
        when (vault.onNewApp) {
            OnNewApp.NOTHING -> "May use the internet like all others."
            OnNewApp.ASK -> "May use the internet, and a notification asks whether to block them. It can take up to 15 minutes to come while the firewall has nothing else to do."
            OnNewApp.BLOCK -> "Blocked at once, and a notification asks whether to allow them."
        },
    )
    Segmented(listOf("Allow", "Ask me", "Block"), vault.onNewApp.ordinal, { Store.setOnNewApp(OnNewApp.entries[it]) })
}

internal const val VPN_ONLY_TITLE = "VPN only"

/** Why no app that may only use the VPN has internet, or nothing. */
@Composable
internal fun VpnOnlyProblem(vault: Vault) {
    if (vault.appRoutes.vpnOnly.any { vault.appRoutes.apps[it] == SiteRules.VPN } && vault.plan.isEmpty())
        Note("\"VPN only\" apps have no internet until you add a connection.", Tone.Bad)
}

@Composable
private fun Limit(title: String, text: String, apps: Set<String>, onClick: () -> Unit) = ListRow(
    title, text, Modifier.clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
    trailing = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (apps.isEmpty()) Muted("Add") else AppIconStack(apps.toList(), max = 3, size = 24.dp)
            Icon(TnIcons.ChevronDown, null, Modifier.size(18.dp).rotate(-90f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    },
)

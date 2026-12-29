package app.tunely.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.tunely.data.NetNow
import app.tunely.data.NetPin
import app.tunely.data.NetRule
import app.tunely.data.Store
import app.tunely.data.Vault
import app.tunely.data.ruleOn
import app.tunely.data.simple
import app.tunely.data.switchesByNet
import app.tunely.service.TunnelService
import app.tunely.service.WifiName
import app.tunely.vpn.PinnedNetworks
import kotlinx.coroutines.delay

const val NET_SWITCH_TITLE = "Switch by network"

private fun placeName(net: NetPin, wifi: String): String = when {
    wifi.isNotEmpty() -> wifi
    net == NetPin.WIFI -> "Any Wi-Fi"
    net == NetPin.LAN -> "Wired network"
    else -> "Mobile data"
}

private fun useName(rule: NetRule, vault: Vault): String =
    if (rule.use == NetRule.OFF) "VPN off" else vault.shownProfiles.firstOrNull { it.id == rule.use }?.displayName ?: "Its connection is not in use"

/** On the page with the connections: what is set, and the way there. */
@Composable
internal fun NetSwitchRow(vault: Vault, onOpen: () -> Unit) {
    Panel(onClick = onOpen, padding = PaddingValues(horizontal = 14.dp, vertical = 9.dp)) {
        ListRow(
            NET_SWITCH_TITLE,
            when {
                vault.netRules.isEmpty() -> "One VPN at home, another on mobile data, by itself"
                !vault.netSwitch -> "Off"
                else -> vault.netRules.joinToString(" · ") { "${placeName(it.net, it.wifi)}: ${useName(it, vault)}" }
            },
            leading = { Icon(TnIcons.Wifi, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary) },
        )
    }
}

/** The network that the phone is on now, or null for none. Looked at again and again while the page is open. */
@Composable
private fun rememberNetNow(tick: Int): NetNow? {
    val ctx = LocalContext.current
    var now by remember { mutableStateOf(look(ctx)) }
    LaunchedEffect(tick) {
        while (true) {
            now = look(ctx)
            delay(2_000)
        }
    }
    return now
}

private fun look(ctx: Context): NetNow? {
    val cm = ctx.getSystemService(ConnectivityManager::class.java)
    val net = runCatching { cm.getNetworkCapabilities(cm.activeNetwork) }.getOrNull()?.let(PinnedNetworks::kindOf) ?: return null
    return if (net == NetPin.ANY) null else NetNow(net, if (net == NetPin.WIFI) WifiName.read(ctx) else "")
}

/** Goes up each time the page comes back, as from Android's settings. */
@Composable
private fun rememberReturns(onReturn: () -> Unit = {}): Int {
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        tick++
        onReturn()
        onPauseOrDispose { }
    }
    return tick
}

/** What is missing for Tunely to know a Wi-Fi by its name, with a button for it. Nothing when all is there. */
@Composable
private fun WifiNameAccess(tick: Int) {
    val ctx = LocalContext.current
    var asked by remember { mutableIntStateOf(0) }
    val lack = remember(tick, asked) { WifiName.lack(ctx) }
    fun settings(action: String, uri: Uri? = null) = SystemChecks.tryStart(ctx, Intent(action, uri))
    fun appSettings() = settings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
    // Android asks a few times only, and then refuses by itself, without a word.
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        asked++
        if (it[Manifest.permission.ACCESS_FINE_LOCATION] != true) appSettings()
    }
    val always = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        asked++
        if (!it) appSettings()
    }
    when (lack) {
        null -> {}
        WifiName.Lack.PERMISSION -> Note("Android tells the name of a Wi-Fi only to apps that may use the precise location. Tunely reads nothing but the name, and it stays on this phone.") {
            GhostButton(onClick = { ask.launch(WifiName.permissions) }) { Text("Allow") }
        }
        WifiName.Lack.ALWAYS -> Note("One more step: choose \"Allow all the time\" for the location, so that Tunely can see the name also while it is closed.") {
            GhostButton(onClick = { always.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }) { Text("Allow") }
        }
        WifiName.Lack.LOCATION_OFF -> Note("The phone's location is off, so Android doesn't tell the name of the Wi-Fi.") {
            GhostButton(onClick = { settings(Settings.ACTION_LOCATION_SOURCE_SETTINGS) }) { Text("Turn on") }
        }
    }
}

/** The connections for each network, and the switch for all of it. */
@Composable
fun NetSwitchScreen(onBack: () -> Unit, onRule: (NetRule) -> Unit) {
    val ctx = LocalContext.current
    val vault by Store.vault.collectAsState()
    // A name that could not be read before may be there now.
    val tick = rememberReturns { if (Store.vault.value.switchesByNet) runCatching { TunnelService.send(ctx, TunnelService.ACTION_NETS) } }
    val now = rememberNetNow(tick)
    val rule = now?.let(vault::ruleOn)
    val used = vault.chain.lastOrNull()?.let { e -> vault.profiles.firstOrNull { it.id == e.id } }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { BackTopBar(NET_SWITCH_TITLE, onBack) },
    ) { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(start = Ds.screen, end = Ds.screen, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(Ds.gapM),
        ) {
            Panel {
                SwitchRow("Switch by itself", "When the phone changes networks, Tunely connects the VPN that you chose for the new one.", vault.netSwitch) { Store.setNetSwitch(it) }
            }
            if (vault.netRules.any { it.wifi.isNotEmpty() }) WifiNameAccess(tick)
            // What runs here now, offered for every time.
            if (now != null && used != null && (rule == null || rule.wifi.isEmpty() && rule.use != used.id)) {
                val here = NetRule(net = now.net, wifi = now.wifi, use = used.id)
                Note("You use ${used.displayName} on ${if (now.wifi.isEmpty()) now.net.words else now.wifi} now. Do that every time?", Tone.Accent) {
                    GhostButton(onClick = { Store.putNetRule(here) }) { Text("Always") }
                }
            }
            if (vault.netRules.isNotEmpty()) {
                Caption("Your networks", Modifier.padding(start = 4.dp, top = 6.dp))
                Rows(vault.netRules.map { r ->
                    {
                        ListRow(
                            placeName(r.net, r.wifi), useName(r, vault),
                            Modifier.clickable(role = Role.Button) { onRule(r) }.padding(horizontal = 14.dp, vertical = 9.dp),
                            leading = { Icon(r.net.icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary) },
                            trailing = if (r.id == rule?.id) ({ Tag("Here now", Tone.Accent) }) else null,
                        )
                    }
                })
            }
            TonalButton(onClick = { onRule(NetRule(net = now?.net ?: NetPin.WIFI, wifi = now?.wifi.orEmpty())) }, modifier = Modifier.fillMaxWidth()) {
                Icon(TnIcons.Plus, null, Modifier.padding(end = 6.dp).size(16.dp))
                Text("Add a network")
            }
            Muted(
                "A Wi-Fi with a name comes before \"Any Wi-Fi\". On a network that is not in the list, everything stays as it is. " +
                    "If you connect or disconnect by hand, that stays until the network changes. Tunely keeps running in the background for this.",
                Modifier.padding(horizontal = 4.dp),
            )
            if (!vault.on && !vault.simple) Note("The firewall is off, so a connection is only a proxy: apps don't use it by themselves. Turn the firewall on at the top of Home.")
        }
    }
}

/** One network and what to use there. [start] is a saved rule, or what a new one starts with. */
@Composable
fun NetSwitchRuleScreen(start: NetRule, onBack: () -> Unit) {
    val vault by Store.vault.collectAsState()
    val saved = remember { vault.netRules.any { it.id == start.id } }
    val tick = rememberReturns()
    val now = rememberNetNow(tick)
    var net by remember { mutableStateOf(start.net) }
    var byName by remember { mutableStateOf(start.wifi.isNotEmpty()) }
    var name by remember { mutableStateOf(start.wifi) }
    var use by remember { mutableStateOf(start.use) }
    val here = now?.wifi.orEmpty()
    // The name comes once it is allowed. What the user typed stays.
    LaunchedEffect(byName, here) { if (byName && name.isEmpty()) name = here }
    val rule = start.copy(net = net, wifi = if (net == NetPin.WIFI && byName) name.trim() else "", use = use)
    val other = vault.netRules.firstOrNull { it.id != rule.id && it.place == rule.place }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            BackTopBar(if (saved) placeName(start.net, start.wifi) else "New network", onBack) {
                if (saved) IconAction(TnIcons.Trash, "Delete", {
                    Store.deleteNetRule(start.id)
                    onBack()
                }, tint = StatusColors.Bad)
                PrimaryButton(enabled = use.isNotEmpty() && (net != NetPin.WIFI || !byName || name.isNotBlank()), onClick = {
                    Store.putNetRule(rule)
                    onBack()
                }) { Text("Save") }
            }
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(start = Ds.screen, end = Ds.screen, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(Ds.gapM),
        ) {
            Caption("When the phone is on", Modifier.padding(start = 4.dp, top = 6.dp))
            Option("One Wi-Fi", "Such as the one at home, by its name", net == NetPin.WIFI && byName, icon = { NetIcon(NetPin.WIFI) }) {
                net = NetPin.WIFI
                byName = true
            }
            if (net == NetPin.WIFI && byName) {
                Field(name, { name = it }, label = { Text("Name of the Wi-Fi") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (here.isNotEmpty() && here != name.trim()) GhostButton(onClick = { name = here }) { Text("Use the one I'm on: $here") }
                WifiNameAccess(tick)
            }
            Option("Any Wi-Fi", "All that have no choice of their own", net == NetPin.WIFI && !byName, icon = { NetIcon(NetPin.WIFI) }) {
                net = NetPin.WIFI
                byName = false
            }
            Option("Mobile data", "The internet of the SIM card", net == NetPin.MOBILE, icon = { NetIcon(NetPin.MOBILE) }) { net = NetPin.MOBILE }
            Option("Wired network", NetPin.LAN.line, net == NetPin.LAN, icon = { NetIcon(NetPin.LAN) }) { net = NetPin.LAN }
            Caption("Use", Modifier.padding(start = 4.dp, top = 6.dp))
            vault.shownProfiles.forEach { p -> Option(p.displayName, p.kindLabel(), use == p.id, icon = { Badge(p, vault.exitIps[p.id], 30.dp) }) { use = p.id } }
            Option("No VPN", "Disconnects it there", use == NetRule.OFF, icon = { WayIcon(TnIcons.Power, MaterialTheme.colorScheme.onSurfaceVariant) }) { use = NetRule.OFF }
            if (other != null) Note("This network is in the list already (${useName(other, vault)}). Saving replaces that.")
            Muted("If the phone is on this network now, it counts as soon as you save it.", Modifier.padding(horizontal = 4.dp))
        }
    }
}

@Composable
private fun NetIcon(net: NetPin) = WayIcon(net.icon, MaterialTheme.colorScheme.primary)

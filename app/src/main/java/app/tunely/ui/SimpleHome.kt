package app.tunely.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tunely.R
import app.tunely.data.AppMode
import app.tunely.data.AppRoutes
import app.tunely.data.Store
import app.tunely.data.Vault
import app.tunely.data.iranDirect
import app.tunely.geo.AdBlock
import app.tunely.geo.IranianApps
import app.tunely.service.IranDirect
import app.tunely.service.TunnelHub
import app.tunely.service.TunnelService
import app.tunely.vpn.VpnBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Asked once, before anything else, on a new install. */
@Composable
fun ModeQuestion(onPick: (AppMode) -> Unit) = Surface(color = MaterialTheme.colorScheme.background) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
    ) {
        Icon(painterResource(R.drawable.ic_stat_tunnel), null, Modifier.size(52.dp), tint = cs.primary)
        Text(MODE_QUESTION, Modifier.padding(bottom = 10.dp), fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        modeTexts("phone").forEach { m ->
            val first = m.mode == AppMode.SIMPLE
            val shape = RoundedCornerShape(Ds.radiusL)
            Column(
                Modifier.fillMaxWidth().clip(shape).background(cs.surface).background(if (first) Fill.active else Fill.panel)
                    .border(1.dp, if (first) cs.primary.copy(alpha = 0.45f) else hairline, shape)
                    .clickable(role = Role.Button, onClickLabel = "Use ${m.title}") { onPick(m.mode) }.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(if (first) TnIcons.Power else TnIcons.Shield, null, Modifier.size(24.dp), tint = cs.primary)
                    Text(m.title, Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    if (first) Tag("Best for most people", Tone.Accent)
                }
                Text(m.text, fontSize = Ds.textName)
                m.points.forEach { p ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(TnIcons.Check, null, Modifier.size(14.dp), tint = cs.primary)
                        Muted(p)
                    }
                }
            }
        }
        Muted(MODE_LATER, Modifier.padding(top = 6.dp))
        var importing by remember { mutableStateOf(false) }
        GhostButton(onClick = { importing = true }) { Text("Somebody sent me a Tunely link") }
        if (importing) ImportSheet { importing = false }
    }
}

/** In Settings: the same choice. */
@Composable
internal fun ModeSection(mode: AppMode, onPick: (AppMode) -> Unit) = SectionCard("Mode") {
    modeTexts("phone").forEach { m -> Option(m.title, m.text, m.mode == mode) { onPick(m.mode) } }
    Muted("Each mode keeps its own settings. Your connections are in both.")
}

/** All of Simple: one button, the connection it is about, and what holds while it is on. */
@Composable
fun SimpleHome(onConnections: (add: Boolean) -> Unit, onSettings: () -> Unit, onBridges: () -> Unit) {
    val ctx = LocalContext.current
    val vault by Store.vault.collectAsState()
    val statuses by TunnelHub.status.collectAsState()
    val vpn by VpnBridge.state.collectAsState()
    val now = rememberNow()
    val run = rememberRun()
    var choosing by remember { mutableStateOf(false) }
    val state = stateOf(vault, statuses, vpn, now)
    val on = vault.chain.isNotEmpty()
    val top = vault.plan.lastOrNull()?.let { e -> vault.profiles.firstOrNull { it.id == e.id } }

    val list by IranianApps.version.collectAsState()
    LaunchedEffect(list, vault.iranDirect) { withContext(Dispatchers.IO) { IranDirect.sync(ctx.applicationContext) } }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            DsTopBar("Tunely", leading = {
                Icon(painterResource(R.drawable.ic_stat_tunnel), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp).size(22.dp))
            }) { IconAction(TnIcons.Settings, "Settings", onSettings) }
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(start = Ds.screen, end = Ds.screen, top = 2.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(Ds.gapXl),
        ) {
            UpdateNote(onSettings)
            if (vault.onlyHelps) {
                GiveCard(vault.helping.single(), vault, statuses, now, big = true)
                HealthNote(onSettings)
                Rows(listOf({ HeaderRow({ Icon(TnIcons.Servers, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary) }, "Use a VPN on this phone too", "For your own apps", -90f, "Open the list") { onConnections(false) } }))
                return@Column
            }
            Panel(padding = PaddingValues(0.dp), spacing = 0.dp) {
                Column(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 30.dp, bottom = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val does = if (top == null) "Add a VPN" else if (on) "Disconnect" else "Connect"
                    Column(
                        Modifier.clip(CircleShape).semantics { contentDescription = does }.clickable(role = Role.Button) {
                            if (top == null) onConnections(true) else if (on) TunnelService.send(ctx, TunnelService.ACTION_STOP_ALL) else run(vault.plan)
                        },
                    ) { PowerRing(state.mood, state.color, if (top == null) TnIcons.Plus else TnIcons.Power, 168.dp) }
                    Text(
                        if (top == null) "Add your VPN" else if (state.mood == Mood.OFF) "Not connected" else state.short,
                        Modifier.padding(top = 10.dp), fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                        color = if (state.mood == Mood.OFF) MaterialTheme.colorScheme.onSurface else state.color,
                    )
                    Text(
                        when {
                            top == null -> "A link, a QR code or a file from your provider"
                            state.text.isNotEmpty() -> state.text
                            state.mood == Mood.ON -> formatDuration(now - (statuses[top.id]?.since ?: now))
                            else -> "Tap to connect"
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, fontSize = Ds.textName, maxLines = 4,
                    )
                    if (top != null && state.mood == Mood.ON) ExitLine(top)
                }
                Line()
                if (top != null) HeaderRow({ Badge(top, vault.exitIps[top.id], 28.dp) }, top.displayName, top.address, 0f, "Choose another") { choosing = true }
                else HeaderRow({ Icon(TnIcons.Servers, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary) }, "Your VPNs", "None yet", -90f, "Open the list") { onConnections(false) }
            }
            FirewallProblem(vault)
            OtherVpnNote {}
            HealthNote(onSettings)
            vault.helping.forEach { GiveCard(it, vault, statuses, now, big = false) }
            vault.bridges.firstOrNull { it.id == top?.id }?.let { b ->
                Rows(listOf({ HeaderRow({ Icon(TnIcons.Bridge, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary) }, b.name, "Link for the other phone, and more", -90f, "Open the bridge") { onBridges() } }))
            }
            Protection(vault)
        }
    }

    if (choosing) ConnectionSheet("Connect to", { choosing = false }, vault.shownProfiles.filterNot { it.isKeyhan }, chosen = top?.id, onManage = {
        choosing = false
        onConnections(false)
    }) { p ->
        choosing = false
        // Switches over at once when the phone is connected.
        if (p.id != top?.id) if (on) run(vault.planWith(p.id)) else Store.setPlan(vault.planWith(p.id))
    }
}

/** What holds while the VPN is on. All of it is on from the start. */
@Composable
private fun Protection(vault: Vault) {
    val ads by AdBlock.status.collectAsState()
    val apps = vault.appRoutes.appsOf(AppRoutes.DIRECT).size
    Rows(
        listOf(
            { SimpleRow(TnIcons.Block, "Block ads and trackers", adsLine(vault.ads.on, ads), vault.ads.on, ::setSimpleAds) },
            {
                SimpleRow(
                    TnIcons.Globe, "Iran goes direct",
                    if (vault.iranDirect && apps > 0) "Iranian sites and $apps Iranian ${if (apps == 1) "app" else "apps"} don't use the VPN" else "Iranian apps and sites don't use the VPN",
                    vault.iranDirect, ::setSimpleIran,
                )
            },
            { SimpleRow(TnIcons.Lock, SAFE_DNS_TITLE, SAFE_DNS_TEXT, vault.safeDns) { on -> applyDns(Store.effectiveDns()) { setSimpleDns(on) } } },
        ),
    )
}

@Composable
private fun SimpleRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, text: String, on: Boolean, onChange: (Boolean) -> Unit) = ListRow(
    title, text, Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
    leading = { Icon(icon, null, Modifier.padding(end = 2.dp).size(20.dp), tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) },
    trailing = { Toggle(on, onChange, Modifier.semantics { contentDescription = title }) },
)

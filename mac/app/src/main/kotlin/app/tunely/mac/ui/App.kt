package app.tunely.mac.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tunely.Attention
import app.tunely.data.AppMode
import app.tunely.data.ChainEntry
import app.tunely.data.PortTunnel
import app.tunely.data.Profile
import app.tunely.data.AppGroup
import app.tunely.data.RouteProfile
import app.tunely.data.Store
import app.tunely.data.Usage
import app.tunely.data.simple
import app.tunely.mac.LoginItem
import app.tunely.mac.MacHost
import app.tunely.mac.Os
import app.tunely.mac.Tunnels
import app.tunely.mac.Updates
import app.tunely.service.TunnelHub
import app.tunely.ui.KeepFlags
import app.tunely.ui.DnsPart
import app.tunely.ui.PortMood
import app.tunely.ui.TnIcons
import app.tunely.ui.ProxyPart
import app.tunely.ui.proxyLine
import app.tunely.ui.proxyLive
import app.tunely.ui.tunnelsMood
import app.tunely.vpn.ProxyUse
import app.tunely.vpn.SharedProxy
import app.tunely.ui.Speed
import app.tunely.ui.Traffic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection

/** As the tabs of the Android app, and with room for the proxy. */
enum class Page(val title: String, val icon: ImageVector) {
    HOME("Home", TnIcons.Home),
    VPN("VPN", TnIcons.Servers),
    APPS("Apps", TnIcons.Apps),
    PROXY("Proxy", TnIcons.Proxy),
    FIREWALL("Firewall", TnIcons.Shield),
    DNS("DNS", TnIcons.Globe),
    REPORTS("Reports", TnIcons.Chart),
    SETTINGS("Settings", TnIcons.Settings),
}

/** What can lie over a [Page], with a way back to it. */
sealed interface Over {
    /** One saved connection, in full. */
    data class Details(val id: String) : Over
    /** The form for a connection, saved or new. */
    data class Edit(val profile: Profile) : Over
    /** A rule for addresses the user types in; a new one when [id] is null. */
    data class OwnList(val id: String?) : Over
    /** The servers of a V2Ray subscription. */
    data class Servers(val id: String) : Over
    data object Log : Over
    /** The ports of the main proxy. */
    data object MainProxy : Over
    /** What one user of the proxy does with it. */
    data class ProxyUser(val id: String) : Over
    /** A port or reverse tunnel, saved or new. */
    data class Port(val tunnel: PortTunnel) : Over
    /** A bridge through another phone, to make. */
    data object NewBridge : Over
    /** The link of a bridge for the phone that gives internet. */
    data class BridgeLink(val id: String) : Over
    data object ExportTunnels : Over
    /** The rules of a routing profile as a link. */
    data class ExportRules(val id: String) : Over
    /** What one app connects to. */
    data class Requests(val app: String) : Over
}

/** What a page can do besides showing itself. */
class Actions(val tunnels: Tunnels, first: Over? = null, page: Page = Page.HOME, part: FirewallPart = FirewallPart.OVERVIEW, dns: DnsPart = DnsPart.SERVER, proxy: ProxyPart = ProxyPart.PROXY) {
    internal var page by mutableStateOf(page)
        private set
    internal val over = mutableStateListOf<Over>().apply { first?.let(::add) }

    /** What the firewall's page shows. */
    internal var part by mutableStateOf(part)

    /** The same of the DNS page. */
    internal var dnsPart by mutableStateOf(dns)

    /** And of the Proxy page. */
    internal var proxyPart by mutableStateOf(proxy)

    /** The app whose way is being chosen. */
    internal var app by mutableStateOf<String?>(null)

    /** Where apps are being picked for: a connection's id, or what AppRoutes and SiteRules have for it. */
    internal var picking by mutableStateOf<String?>(null)

    /** A short message, shown for a moment. */
    internal var message by mutableStateOf("")

    /** Something to confirm first: a title, what it means, the button's text, and what it does. */
    internal class Sure(val title: String, val text: String, val button: String, val act: () -> Unit)
    internal var sure by mutableStateOf<Sure?>(null)

    /** A connection that the user started, and could go through others that run: which way? */
    internal var asking by mutableStateOf<Pair<Profile, Boolean>?>(null)

    /** A new routing profile is being made. */
    internal var newProfile by mutableStateOf(false)
    internal var editingProfile by mutableStateOf<RouteProfile?>(null)

    /** A group of apps that is being changed or made. */
    internal var group by mutableStateOf<AppGroup?>(null)

    /** The connection that the big button is about, if the user chose one. */
    internal var chosen by mutableStateOf<String?>(null)

    fun go(p: Page) {
        page = p
        over.clear()
        app = null
        picking = null
    }

    fun firewall(to: FirewallPart = FirewallPart.OVERVIEW) {
        part = to
        go(Page.FIREWALL)
    }

    fun dns(to: DnsPart) {
        dnsPart = to
        go(Page.DNS)
    }

    fun proxy(to: ProxyPart) {
        proxyPart = to
        go(Page.PROXY)
    }

    fun open(o: Over) { over += o }
    fun back() { over.removeLastOrNull() }
    fun edit(p: Profile) = open(Over.Edit(p))
    fun say(text: String) { message = text }
    fun confirm(title: String, text: String, button: String, act: () -> Unit) { sure = Sure(title, text, button, act) }

    fun copy(text: String, said: String = "Copied") {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
        say(said)
    }

    /** What [p] could go through: with [system], proxies; otherwise all that runs. Not Keyhan, which carries no other connection. */
    private fun ways(p: Profile, system: Boolean): List<Profile> {
        val vault = Store.vault.value
        if (p.isKeyhan) return emptyList()
        return (if (system) vault.proxies.map { it.id } else vault.running).filter { it != p.id }.mapNotNull(Store::profile).filterNot { it.isKeyhan }
    }

    /** Starts [p], for this Mac with [system] or as a proxy. Asks for the way if there is more than one. */
    fun start(p: Profile, system: Boolean) {
        val vault = Store.vault.value
        // One that runs already has its way. Another one with the Mac's traffic makes room.
        if (system) vault.chain.lastOrNull()?.takeIf { it.vpn && it.id != p.id }?.let { tunnels.disconnect() }
        if (p.id in vault.running || ways(p, system).isEmpty()) tunnels.start(p, system) else asking = p to system
    }

    /** Sends this Mac's traffic through [p], in the place of the one that is last in the order. */
    fun use(p: Profile) {
        chosen = p.id
        run(Store.vault.value.planTo(p))
    }

    /** The same for a whole order. One alone may be asked for its way, as other proxies may run. */
    fun run(plan: List<ChainEntry>) {
        val only = plan.singleOrNull()?.let { Store.profile(it.id) }?.takeIf { it.id !in Store.vault.value.running }
        if (only != null) start(only, system = true) else if (plan.isNotEmpty()) tunnels.run(plan)
    }

    @Composable
    internal fun WaySheet() {
        val (p, system) = asking ?: return
        fun go(via: String) {
            asking = null
            tunnels.start(p, system, via)
        }
        Sheet("How should ${p.displayName} connect?", { asking = null }, { Action("Cancel") { asking = null } }) {
            Option("Directly", "Next to what runs already", false) { go("") }
            ways(p, system).forEach { w -> Option("Through ${w.displayName}", w.address, false) { go(w.id) } }
        }
    }

    fun delete(p: Profile) = confirm(
        "Delete ${p.displayName}?",
        "It stops, and its settings, password and keys are removed from this ${Os.DEVICE}." +
            (if (p.id in Store.vault.value.ruleConnections) " Rules for sites that use it are removed, and lists of your own that use it are switched off." else "") +
            (if (Store.vault.value.tunnels.any { it.server == p.id }) " The ports and tunnels of this server are removed too." else "") +
            if (Store.vault.value.tunnels.any { t -> t.exit == p.id || t.rules.any { it.target == p.id } }) " Tunnels that get their internet from it use the VPN instead." else "",
        "Delete",
    ) {
        tunnels.stop(p.id)
        save { Store.delete(p.id) }
        over.removeAll { it == Over.Details(p.id) || it is Over.Edit && it.profile.id == p.id }
    }

    /** Runs a change of the saved data. Saving can fail, when the keychain is locked for example. */
    fun save(change: () -> Unit) = try {
        change()
    } catch (e: Exception) {
        say("Not saved: ${e.message ?: e.javaClass.simpleName}")
    }
}

/** [span] is what the page of apps shows first. */
@Composable
fun App(host: MacHost, tunnels: Tunnels, problem: String? = null, first: Page = Page.HOME, updates: Updates? = null, login: LoginItem? = null, over: Over? = null, span: Span = Span.LIVE, part: FirewallPart = FirewallPart.OVERVIEW, dns: DnsPart = DnsPart.SERVER, proxy: ProxyPart = ProxyPart.PROXY) {
    val theme by Store.theme.collectAsState()
    val actions = remember { Actions(tunnels, over, first, part, dns, proxy) }
    val page = actions.page
    val vault by Store.vault.collectAsState()
    val simple = vault.simple
    LaunchedEffect(actions.message) {
        if (actions.message.isNotEmpty()) {
            delay(4_000)
            actions.message = ""
        }
    }
    LaunchedEffect(Unit) {
        Attention.watched.collectLatest { seen ->
            if (seen) Traffic.restart()
            while (seen) {
                Traffic.sample(TunnelHub.status.value)
                val all = Usage.speeds.value.map { it.second }
                Traffic.sampleAll(Speed(all.sumOf { it.up }, all.sumOf { it.down }))
                withContext(Dispatchers.IO) { ProxyUse.collect() }
                Traffic.sampleProxy()
                delay(1_000)
            }
        }
    }

    Look(theme) {
        Box(Modifier.fillMaxSize()) {
            if (vault.mode == AppMode.ASK) Column {
                if (problem != null) Box(Modifier.padding(start = 28.dp, end = 28.dp, top = 30.dp)) { Banner("Saved connections can't be opened, and new ones can't be saved. $problem", Status.Bad) }
                ModeQuestion(actions::useMode)
            } else Row(Modifier.fillMaxSize()) {
                Sidebar(page, host, actions, actions::go)
                Box(Modifier.fillMaxHeight().width(1.dp).background(hairline))
                Column(Modifier.weight(1f)) {
                    if (problem != null) Box(Modifier.padding(start = 28.dp, end = 28.dp, top = 30.dp)) {
                        Banner("Saved connections can't be opened, and new ones can't be saved. $problem", Status.Bad)
                    }
                    if (updates != null && page != Page.SETTINGS) UpdateNote(updates)
                    when (val o = actions.over.lastOrNull()) {
                        is Over.Details -> DetailsPage(o.id, host, actions)
                        is Over.Edit -> Editor(o.profile, actions, actions::back)
                        is Over.OwnList -> OwnListPage(o.id, actions)
                        is Over.Servers -> ServersPage(o.id, actions)
                        Over.Log -> LogPage(actions)
                        Over.MainProxy -> MainProxyPage(actions)
                        is Over.ProxyUser -> ProxyUserPage(o.id, actions)
                        is Over.Port -> PortPage(o.tunnel, actions)
                        Over.NewBridge -> NewBridgePage(actions)
                        is Over.BridgeLink -> BridgeLinkPage(o.id, actions)
                        Over.ExportTunnels -> ExportTunnelsPage(actions)
                        is Over.ExportRules -> ExportRulesPage(o.id, actions)
                        is Over.Requests -> RequestsPage(o.app, host, actions)
                        null -> when (page) {
                            Page.HOME -> if (simple) SimpleHome(host, actions) else HomePage(host, actions)
                            Page.VPN -> ConnectionsPage(host, actions)
                            Page.APPS -> AppsPage(host, actions)
                            Page.PROXY -> ProxyPage(actions)
                            Page.FIREWALL -> FirewallPage(host, actions)
                            Page.DNS -> DnsPage(host, actions)
                            Page.REPORTS -> ReportsPage(actions, span)
                            Page.SETTINGS -> SettingsPage(host, actions, updates, login)
                        }
                    }
                }
            }
            if (actions.message.isNotEmpty()) Text(
                actions.message,
                Modifier.align(Alignment.BottomCenter).padding(24.dp).background(MaterialTheme.colorScheme.onSurface, RoundedCornerShape(10.dp)).padding(horizontal = 16.dp, vertical = 9.dp),
                color = MaterialTheme.colorScheme.surface, fontSize = 12.5.sp,
            )
        }
        KeepFlags()
        IncomingHost(actions)
        actions.app?.let { AppSheet(it, host, actions) { actions.app = null } }
        actions.picking?.let { PickAppsSheet(it, actions) { actions.picking = null } }
        actions.WaySheet()
        if (actions.newProfile) NewProfileSheet(host, actions)
        actions.editingProfile?.let { EditProfileSheet(it, actions) }
        actions.group?.let { GroupSheet(it, actions) }
        actions.sure?.let { s ->
            Sheet(s.title, { actions.sure = null }, {
                Action("Cancel") { actions.sure = null }
                Action(s.button, color = Status.Bad) {
                    actions.sure = null
                    s.act()
                }
            }) { Note(s.text) }
        }
        Questions(host, actions)
    }
}

@Composable
private fun Sidebar(page: Page, host: MacHost, actions: Actions, onGo: (Page) -> Unit) {
    val vault by Store.vault.collectAsState()
    val statuses by TunnelHub.status.collectAsState()
    val route by host.route.collectAsState()
    Column(Modifier.width(208.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 12.dp)) {
        // On a Mac the window's own buttons are at the top.
        Row(Modifier.padding(start = 8.dp, top = if (Os.BUTTONS_INSIDE) 48.dp else 30.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Image(TunnelIcon.painter(accent), null, Modifier.size(22.dp))
            Text("Tunely", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
        val simple = vault.simple
        if (!simple) ProfileMenu(actions)
        Column(Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) { (if (simple) listOf(Page.HOME, Page.VPN) else Page.entries - Page.SETTINGS).forEach { SideItem(it, it == page) { onGo(it) } } }
        Spacer(Modifier.weight(1f))
        Box(Modifier.padding(bottom = 8.dp)) { SideItem(Page.SETTINGS, page == Page.SETTINGS) { onGo(Page.SETTINGS) } }
        // Home says it all.
        if (simple) return@Column
        val top = vault.vpnEntry?.let { Store.profile(it.id) }
        val state = stateOf(top, vault, statuses, route)
        val more = vault.proxies.size
        val wall = wallState(vault, host)
        Column(Modifier.fillMaxWidth().padding(bottom = 16.dp).clip(RoundedCornerShape(10.dp)).background(inset)) {
            Doing(state.color, state.short, top?.displayName ?: if (more > 0) "$more ${if (more == 1) "proxy" else "proxies"} running" else "The VPN is off") { onGo(Page.HOME) }
            Line()
            Doing(wall.color, "Firewall", wall.short) { onGo(Page.FIREWALL) }
            val shared by SharedProxy.state.collectAsState()
            val users by ProxyUse.users.collectAsState()
            val live = proxyLive(users)
            val ports = proxyLine(vault, statuses, shared, "local network", live, Os.DEVICE)
            if (ports.isNotEmpty()) {
                val mood = tunnelsMood(vault, statuses)
                Line()
                Doing(portColor(if (mood == PortMood.OFF && (live != null || shared.devices > 0)) PortMood.UP else mood), "Proxy", ports) { onGo(Page.PROXY) }
            }
        }
    }
}

/** In the sidebar's corner, on every page: how the VPN and the firewall are doing. */
@Composable
private fun Doing(color: Color, title: String, text: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
) {
    Dot(color)
    Column {
        Text(title, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        Note(text, lines = 1)
    }
}

@Composable
private fun SideItem(page: Page, on: Boolean, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val hover by touch.collectIsHoveredAsState()
    val shape = RoundedCornerShape(8.dp)
    Row(
        Modifier.fillMaxWidth().height(32.dp).clip(shape).background(if (on) accent.copy(alpha = 0.13f) else if (hover) inset else Color.Transparent)
            .clickable(touch, null, onClick = onClick).padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(page.icon, null, Modifier.size(17.dp), tint = if (on) accent else muted)
        Text(page.title, fontWeight = if (on) FontWeight.Medium else FontWeight.Normal, color = if (on) accent else MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

fun clipboard(): String = runCatching { Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as String }.getOrDefault("")

package app.tunely.mac.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tunely.Attention
import app.tunely.data.AppRoutes
import app.tunely.data.ChainEntry
import app.tunely.data.ExitIp
import app.tunely.data.Profile
import app.tunely.data.Shortcuts
import app.tunely.data.SiteRules
import app.tunely.data.Store
import app.tunely.data.Usage
import app.tunely.data.Vault
import app.tunely.geo.AdBlock
import app.tunely.geo.AdListStatus
import app.tunely.mac.MacHost
import app.tunely.mac.Os
import app.tunely.mac.Tunnels
import app.tunely.service.ConnectionTests
import app.tunely.service.IpChecks
import app.tunely.service.Phase
import app.tunely.service.TestResult
import app.tunely.service.TunnelHub
import app.tunely.service.TunnelStatus
import app.tunely.ssh.formatBytes
import app.tunely.ui.Badge
import app.tunely.ui.DnsPart
import app.tunely.ui.ANY_NETWORK
import app.tunely.ui.Gate
import app.tunely.ui.GateRows
import app.tunely.ui.detail
import app.tunely.ui.title
import app.tunely.ui.Sender
import app.tunely.ui.devices
import app.tunely.ui.TunnelLine
import app.tunely.ui.senders
import app.tunely.ui.tunnelLines
import app.tunely.ui.Lane
import app.tunely.ui.LaneKind
import app.tunely.vpn.ProxyUse
import app.tunely.vpn.SharedProxy
import app.tunely.ui.LaneLook
import app.tunely.ui.LanePlace
import app.tunely.ui.Palette
import app.tunely.ui.ProxyLive
import app.tunely.ui.ProxyPart
import app.tunely.ui.ProxyRow
import app.tunely.ui.RouteGraph
import app.tunely.ui.ShortcutPlace
import app.tunely.ui.ShortcutRow
import app.tunely.ui.Sparkline
import app.tunely.ui.TnIcons
import app.tunely.ui.Traffic
import app.tunely.ui.aboutShortcut
import app.tunely.ui.flipShortcut
import app.tunely.ui.lanesOf
import app.tunely.ui.lanesOfWall
import app.tunely.ui.line
import app.tunely.ui.proxyLive
import app.tunely.ui.shortcutView
import app.tunely.vpn.ProxyDoors
import java.time.LocalDate
import kotlin.math.abs
import kotlinx.coroutines.delay

/** Can [p] run in this build? */
fun runnable(p: Profile, host: MacHost) = Tunnels.supported(p) && (!p.isKeyhan || host.hasKeyhan)

/** What the big button is about: what has the Mac's traffic, or else what the user chose or used last. */
internal fun focus(vault: Vault, host: MacHost, chosen: String?): Profile? {
    fun ok(id: String?) = vault.shownProfiles.firstOrNull { it.id == id && runnable(it, host) }
    return vault.vpnEntry?.let { Store.profile(it.id) }
        ?: ok(chosen) ?: ok(vault.lastChain.lastOrNull { it.vpn }?.id)
        ?: vault.shownProfiles.firstOrNull { runnable(it, host) }
}

/** What "Connect" starts: the order that runs or ran last, or only the one that the user chose instead. */
internal fun orderOf(vault: Vault, host: MacHost, p: Profile): List<ChainEntry> = when {
    vault.vpnEntry != null -> vault.chain
    vault.lastChain.lastOrNull()?.id == p.id && vault.lastChain.all { e -> vault.shownProfiles.any { it.id == e.id && runnable(it, host) } } -> vault.lastChain
    else -> listOf(ChainEntry(p.id, vpn = true))
}

/** How many days back an app counts as one that is used. */
private const val RECENT_DAYS = 7
private const val TOP_APPS = 5

/** The connection of this Mac with one button, the ways that traffic takes, and the apps that use the most. As on Android, but side by side where there is room. */
@Composable
fun HomePage(host: MacHost, actions: Actions) {
    val vault by Store.vault.collectAsState()
    val statuses by TunnelHub.status.collectAsState()
    val p = focus(vault, host, actions.chosen)
    val on = vault.vpnEntry != null
    val seen by Attention.watched.collectAsState()
    if (seen) LaunchedEffect(Unit) { Usage.watch() }

    Column(
        // In a very wide window it stays in the middle: lines longer than this are hard to follow.
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).wrapContentWidth().widthIn(max = 1_320.dp).fillMaxWidth()
            .padding(horizontal = 28.dp).padding(top = 34.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (p == null) {
            Welcome { actions.go(Page.VPN) }
            Panel {
                FirewallSwitch(host, actions)
                SmallButtons(host, actions)
            }
            return@Column
        }
        val order = orderOf(vault, host, p)
        var otherVpn by remember { mutableStateOf(false) }
        NewAppsNote(host)
        OtherVpnNote({ otherVpn = it }) { actions.run(order) }
        val status = statuses[p.id]
        val speeds = if (on) Traffic.of(p.id) else emptyList()
        Top {
            Hero(p, order, host, actions)
            GraphCard(order, host, actions, otherVpn, Modifier)
            SpeedCard("Download", TnIcons.ArrowDown, speeds.map { it.down }, status?.received ?: 0, on, MaterialTheme.colorScheme.secondary, Modifier)
            SpeedCard("Upload", TnIcons.ArrowUp, speeds.map { it.up }, status?.sent ?: 0, on, Palette.Upload, Modifier)
        }
        TopApps(actions)
        Proxies(host, actions)
    }
}

/**
 * Places the button, the graph, and the two speeds. Side by side, both columns end at the same line: the speeds
 * go over the graph, or under the button when the graph is the taller one, whichever leaves less to fill up.
 */
@Composable
private fun Top(content: @Composable () -> Unit) = Layout(content) { (hero, graph, down, up), constraints ->
    val gap = 12.dp.roundToPx()
    val width = constraints.maxWidth
    fun half(all: Int) = (all - gap) / 2
    if (width < 640.dp.roundToPx()) {
        val a = hero.measure(Constraints.fixedWidth(width))
        val g = graph.measure(Constraints.fixed(width, graph.maxIntrinsicHeight(width)))
        val d = down.measure(Constraints.fixedWidth(half(width)))
        val u = up.measure(Constraints.fixedWidth(half(width)))
        layout(width, a.height + g.height + maxOf(d.height, u.height) + 2 * gap) {
            a.place(0, 0)
            g.place(0, a.height + gap)
            d.place(0, a.height + g.height + 2 * gap)
            u.place(width - u.width, a.height + g.height + 2 * gap)
        }
    } else {
        val left = (width * 3 / 10).coerceIn(292.dp.roundToPx(), 380.dp.roundToPx())
        val right = width - left - gap
        val h = hero.maxIntrinsicHeight(left)
        val g = graph.maxIntrinsicHeight(right)
        val speed = maxOf(down.maxIntrinsicHeight(half(right)), up.maxIntrinsicHeight(half(right)))
        val under = 2 * (speed + gap)
        val over = abs(h - (speed + gap + g)) <= abs(h + under - g)
        val height = if (over) maxOf(h, speed + gap + g) else maxOf(h + under, g)
        val speeds = Constraints.fixed(if (over) half(right) else left, speed)
        val a = hero.measure(Constraints.fixed(left, if (over) height else height - under))
        val b = graph.measure(Constraints.fixed(right, if (over) height - speed - gap else height))
        val d = down.measure(speeds)
        val u = up.measure(speeds)
        layout(width, height) {
            a.place(0, 0)
            b.place(left + gap, height - b.height)
            if (over) {
                d.place(left + gap, 0)
                u.place(width - u.width, 0)
            } else {
                d.place(0, a.height + gap)
                u.place(0, height - u.height)
            }
        }
    }
}

@Composable
private fun Welcome(onConnections: () -> Unit) {
    Panel(padding = PaddingValues(horizontal = 24.dp, vertical = 56.dp)) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(TnIcons.Servers, null, Modifier.size(44.dp), tint = accent)
            Text("Add your first connection", Modifier.padding(top = 8.dp), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "Paste a link from your provider or from Tunely on Android, or type in a server.",
                Modifier.widthIn(max = 380.dp).padding(bottom = 10.dp), color = muted, textAlign = TextAlign.Center,
            )
            Action("Go to VPN", strong = true, onClick = onConnections)
        }
    }
}

/** The two big buttons, the connection that the VPN is about, and the way there. */
@Composable
private fun Hero(p: Profile, order: List<ChainEntry>, host: MacHost, actions: Actions) {
    val vault by Store.vault.collectAsState()
    val statuses by TunnelHub.status.collectAsState()
    val route by host.route.collectAsState()
    val whole by host.wholeMac.collectAsState()
    val now by rememberNow()
    val on = vault.vpnEntry != null
    val state = stateOf(p.takeIf { on || statuses[it.id]?.phase == Phase.ERROR }, vault, statuses, route, now)
    val wall = wallState(vault, host)
    val shape = RoundedCornerShape(16.dp)
    val glow by animateColorAsState(if (state.mood == Mood.OFF) accent.copy(alpha = 0.05f) else state.color.copy(alpha = 0.16f), tween(600))
    Column(
        Modifier.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.surface)
            .background(Brush.radialGradient(listOf(glow, Color.Transparent), center = Offset.Unspecified, radius = 900f)).border(1.dp, hairline, shape)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
            Half("Firewall", wall.short, wall.color, wall.mood, TnIcons.Shield, if (vault.on) "Turn the firewall off" else "Turn the firewall on") {
                actions.save { actions.tunnels.setFirewall(!vault.on) }
            }
            Half("VPN", if (state.mood == Mood.OFF) "Off" else state.short, state.color, state.mood, TnIcons.Power, if (on) "Disconnect" else "Connect") {
                if (on) actions.tunnels.disconnect() else actions.run(order)
            }
        }
        if (wall.problem != null) Note("Firewall: ${wall.problem}", Status.Bad, lines = 3)
        Text(
            when (state.mood) {
                Mood.OFF -> if (vault.on) "The firewall works without the VPN too" else "The firewall works alone or with the VPN. The VPN without it is only a proxy"
                Mood.ON -> if (state.short == PROXY_ONLY) state.text else "Connected for " + duration(now - (statuses[p.id]?.since ?: now))
                else -> state.text
            },
            Modifier.widthIn(max = 460.dp), color = muted, textAlign = TextAlign.Center, maxLines = 4, overflow = TextOverflow.Ellipsis,
        )
        if (state.short == PROXY_ONLY) Box(Modifier.padding(top = 6.dp)) { Action("Turn the firewall on", strong = true) { actions.save { actions.tunnels.setFirewall(true) } } }
        if (on && state.mood == Mood.ON) ExitLine(p, actions)
        Box(Modifier.padding(vertical = 6.dp)) { Line() }
        SmallButtons(host, actions)
        Box(Modifier.height(5.dp))
        Chooser(p, vault, host, actions, on)
        if (order.size > 1) Way(order.mapNotNull { Store.profile(it.id) }, if (on) statuses.mapValues { it.value.phase } else null)
    }
}

/** The small buttons, as on Android. [ShortcutsSheet] is where they are chosen. */
@Composable
private fun SmallButtons(host: MacHost, actions: Actions) {
    val vault by Store.vault.collectAsState()
    val statuses by TunnelHub.status.collectAsState()
    val shared by SharedProxy.state.collectAsState()
    val ads by AdBlock.status.collectAsState()
    val whole by host.wholeMac.collectAsState()
    val seen by Attention.watched.collectAsState()
    val place = ShortcutPlace(computer = true, wall = if (!vault.on) "Firewall off" else if (wallState(vault, host).problem != null) "Not working" else null, whole = whole)
    ShortcutRow(
        vault, statuses, shared, ads, place, seen, size = 38.dp, tight = true,
        onTap = { key -> actions.save { flipShortcut(key) } }, onHold = { key -> openShortcut(key, actions) },
    )
}

private fun openShortcut(key: String, actions: Actions) {
    val own = Shortcuts.ownOf(key)
    when {
        own != null -> actions.open(Over.OwnList(own))
        Shortcuts.ruleOf(key) != null -> actions.firewall(FirewallPart.RULES)
        key == Shortcuts.ADS -> actions.dns(DnsPart.ADS)
        else -> actions.proxy(if (key == Shortcuts.TUNNELS) ProxyPart.TUNNELS else ProxyPart.PROXY)
    }
}

/** Chooses the small buttons on the home page. */
@Composable
internal fun ShortcutsSheet(actions: Actions, onClose: () -> Unit) {
    val vault by Store.vault.collectAsState()
    val statuses by TunnelHub.status.collectAsState()
    val shared by SharedProxy.state.collectAsState()
    val ads by AdBlock.status.collectAsState()
    Sheet("Buttons on Home", onClose, { Action("Done", strong = true, onClick = onClose) }) {
        ShortcutChoices(vault, statuses, shared, ads, ShortcutPlace(computer = true, wall = null), actions)
    }
}

/** Which small buttons there are. */
@Composable
internal fun ShortcutChoices(vault: Vault, statuses: Map<String, TunnelStatus>, shared: SharedProxy.State, ads: AdListStatus, place: ShortcutPlace, actions: Actions) {
    val all = Shortcuts.all(vault).mapNotNull { k -> shortcutView(k, vault, statuses, shared, ads, place)?.let { k to it } }
    val chosen = vault.shortcuts.filter { k -> all.any { it.first == k } }
    Note("Choose up to ${Shortcuts.MAX}. On Home, right-click a button to open its settings.")
    all.forEach { (k, v) ->
        val on = k in chosen
        val free = on || chosen.size < Shortcuts.MAX
        Row(
            Modifier.fillMaxWidth().toggleable(on, enabled = free, role = Role.Switch) { actions.save { Store.setShortcuts(if (it) chosen + k else chosen - k) } }
                .alpha(if (free) 1f else 0.4f).padding(vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            WayIcon(v.icon, if (on) accent else muted)
            Column(Modifier.weight(1f)) {
                Text(v.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Note(aboutShortcut(k, Os.DEVICE), lines = 1)
            }
            if (on) Icon(TnIcons.Check, null, Modifier.size(16.dp), tint = accent)
        }
    }
}

/** One of the two big buttons, over what it is and how that is doing. */
@Composable
private fun RowScope.Half(title: String, text: String, color: Color, mood: Mood, icon: ImageVector, what: String, onClick: () -> Unit) = Column(
    Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(1.dp),
) {
    PowerButton(mood, color, icon, what, onClick = onClick)
    Text(title, Modifier.padding(top = 4.dp), fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    Text(text, fontSize = 12.sp, lineHeight = 16.sp, color = if (mood == Mood.OFF) muted else color, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Every way that traffic takes, and who takes it. */
@Composable
private fun GraphCard(order: List<ChainEntry>, host: MacHost, actions: Actions, otherVpn: Boolean, modifier: Modifier) {
    val vault by Store.vault.collectAsState()
    val statuses by TunnelHub.status.collectAsState()
    val route by host.route.collectAsState()
    val whole by host.wholeMac.collectAsState()
    val history by Usage.history.collectAsState()
    val seen by Attention.watched.collectAsState()
    val on = vault.vpnEntry != null
    // Not every second, so that the icons don't jump about while somebody looks at them.
    var last by remember { mutableStateOf(history.last) }
    if (seen) LaunchedEffect(Unit) {
        while (true) {
            // The first sums since the page was opened come in now.
            delay(1_500)
            last = Usage.history.value.last
            delay(30_000)
        }
    }
    val today = LocalDate.now().toEpochDay()
    val used = remember(history, today) { history.apps(RECENT_DAYS, today).map { it.first }.filterNot(::isNoApp) }
    val wall by host.wall.collectAsState()
    // The rules of the firewall hold already, so the graph shows what is, not what would be.
    val holds = wall.up && !otherVpn && !on && (vault.appRoutes.vpnOnly.isNotEmpty() || whole && vault.sideConnections.isNotEmpty())
    val users by ProxyUse.users.collectAsState()
    val lanes = remember(vault, used, last, order, whole, holds) {
        if (holds) lanesOfWall(vault, used, last)
        else if (whole) lanesOf(vault, used, last, chain = order, gates = true)
        // The proxy settings don't tell which app asks, so rules for apps are of no use.
        else lanesOf(vault.copy(appRoutes = AppRoutes(), netsOnly = emptySet(), vpnNetsOn = false), emptyList(), chain = order).map {
            when {
                it.kind == LaneKind.VPN && !vault.restDirect -> it.copy(who = "Browsers and the like")
                it.kind == LaneKind.DIRECT -> it.copy(who = "Programs without proxy support")
                else -> it
            }
        }
    }
    val speeds by Usage.speeds.collectAsState()
    fun rate(lane: Lane): Long = when (lane.kind) {
        LaneKind.DIRECT -> maxOf(
            if (whole) speeds.filter { vault.wayOfApp(it.first) == AppRoutes.DIRECT }.sumOf { it.second.total } else 0,
            Traffic.around(vault.running - vault.chain.drop(1).map { it.id }.toSet()),
        )
        else -> Traffic.lately(lane.profile?.id)
    }
    fun open(lane: Lane) {
        when {
            lane.kind == LaneKind.PROXY || lane.netsOnly -> actions.open(Over.Details(lane.profile!!.id))
            !whole -> if (lane.profile != null) actions.open(Over.Details(lane.profile.id)) else actions.firewall(FirewallPart.RULES)
            // What the card shows is what opens: the rules when it has only sites.
            lane.apps.isEmpty() && lane.sites.isNotEmpty() -> actions.firewall(FirewallPart.RULES)
            lane.kind == LaneKind.DIRECT -> actions.picking = AppRoutes.DIRECT
            // With all others blocked, the choice is who is not.
            lane.kind == LaneKind.BLOCKED -> actions.picking = if (vault.appRoutes.othersBlocked) SiteRules.VPN else AppRoutes.BLOCK
            lane.kind == LaneKind.OWN -> actions.picking = lane.profile!!.id
            else -> actions.picking = SiteRules.VPN
        }
    }
    Panel(modifier) {
        Column {
            Heading("Where traffic goes")
            Note(
                when {
                    holds && vault.appRoutes.vpnOnly.isEmpty() -> "The VPN is off. Only the networks shown here go through a connection"
                    holds -> "The VPN is off, but \"VPN only\" apps still use it"
                    on && !vault.on -> "Now programs go direct. With the firewall on, they go through the VPN."
                    on -> "Click a way to change who takes it"
                    otherVpn -> "Now the other VPN decides. Once connected:"
                    wall.up -> "Now the firewall decides, and the rest goes direct. Once connected:"
                    else -> "Now everything goes direct. With the firewall and the VPN on:"
                },
            )
        }
        // It draws all the time while it moves, so it stands still in a window that is only left open.
        val moves = seen && LocalWindowInfo.current.isWindowFocused
        // How wide the graph is, in pixels: known after it was measured once.
        var width by remember { mutableStateOf(0) }
        val roomy = with(LocalDensity.current) { width >= 680.dp.roundToPx() }
        Box(Modifier.weight(1f).onSizeChanged { width = it.width }, contentAlignment = Alignment.Center) {
            val cards = rememberCards()
            // "VPN only", or the apps that go out by one network of the computer.
            fun openGate(g: Gate) { actions.picking = g.exit?.let(::targetOf) ?: AppRoutes.VPN_ONLY }
            // A network that is gone, or leads nowhere, carries nothing. Until the networks are known, none is called gone.
            fun gateOpen(g: Gate): Boolean {
                val exit = g.exit ?: return true
                val all = cards ?: return true
                return all.any { it.name == exit.card && (exit.gateway.isNotEmpty() || it.gateway != null) }
            }
            fun gateRate(g: Gate): Long = speeds.filter { it.first in g.apps }.sumOf { it.second.total }
            fun live(lane: Lane) = lane.profile?.takeIf { (statuses[it.id]?.phase ?: Phase.OFF) != Phase.OFF }?.let { proxyLive(users, it.id) }
            fun openProxy() = actions.proxy(ProxyPart.PROXY)
            // Who sends has boxes of its own where the window has room for them.
            val using = proxyLive(users)
            val senders = if (!roomy || using == null && tunnelLines(vault, statuses, Os.DEVICE).isEmpty()) emptyList() else listOfNotNull(
                Sender(TnIcons.Apps, "Apps on this ${Os.DEVICE}", if (speeds.size == 1) "1 uses the internet now" else "${speeds.size} use the internet now", proxy = false, rate = speeds.sumOf { it.second.total }),
                using?.takeIf { it.devices > 0 }?.let { Sender(TnIcons.Laptop, "Devices on the network", if (it.names.size == it.devices) it.names.distinct().joinToString(", ") else devices(it.devices), proxy = true, rate = it.rate) },
                using?.takeIf { it.here }?.let { Sender(TnIcons.Proxy, "Programs on the proxy", "On this ${Os.DEVICE}", proxy = true, rate = it.rate) },
            ) + tunnelLines(vault, statuses, Os.DEVICE).filter { it.title == "Reverse tunnel" }.map { Sender(TnIcons.Proxy, it.title, it.detail, proxy = true, rate = it.rate) }
            RouteGraph(
                lanes, statuses, on = on && route.ownerId == vault.vpnEntry?.id, TnIcons.Laptop, "This ${Os.DEVICE}", rate = ::rate, moves = moves,
                gateOpen = ::gateOpen, gateRate = ::gateRate, onGate = { actions.picking = AppRoutes.VPN_ONLY }, onExit = { actions.picking = targetOf(it) }, proxy = ::live, onProxy = ::openProxy, senders = senders,
            ) { lane, look, place ->
                LaneCard(lane, look, statuses[lane.profile?.id].takeIf { lane.profile?.id in vault.running || on || holds }, vault.exitIps[lane.profile?.id], place, ::openGate, live(lane), ::openProxy, ::gateOpen, ::gateRate) { open(lane) }
            }
        }
        tunnelLines(vault, statuses, Os.DEVICE).forEach { line -> key(line.id) { TunnelRow(line) { actions.proxy(ProxyPart.TUNNELS) } } }
    }
}

/** A tunnel that is up, under the graph: it is beside the ways there, with a login of its own. */
@Composable
private fun TunnelRow(line: TunnelLine, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).border(1.dp, muted.copy(alpha = 0.25f), shape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 11.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(TnIcons.Proxy, null, Modifier.size(15.dp), tint = muted)
        Text(line.title, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1)
        Box(Modifier.weight(1f)) { Note(line.detail, lines = 1) }
        if (line.rate >= 1024) Text(formatBytes(line.rate) + "/s", fontFamily = Mono, fontSize = 11.5.sp, color = accent, maxLines = 1)
    }
}

/** One way in the graph. */
@Composable
private fun LaneCard(lane: Lane, look: LaneLook, st: TunnelStatus?, exit: ExitIp?, place: LanePlace, onGate: (Gate) -> Unit, proxy: ProxyLive?, onProxy: () -> Unit, gateOpen: (Gate) -> Boolean, gateRate: (Gate) -> Long, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val touch = remember { MutableInteractionSource() }
    val over by touch.collectIsHoveredAsState()
    val speed = if (!look.flows) null else if (lane.kind == LaneKind.DIRECT) look.rate.takeIf { look.busy } else Traffic.of(lane.profile?.id).lastOrNull()?.let { it.up + it.down }
    val (fill, edge) = look.strength
    Column(
        place.card.fillMaxWidth().clip(shape).background(look.color.copy(alpha = fill + if (over) 0.05f else 0f))
            .border(1.dp, look.color.copy(alpha = edge), shape)
            .clickable(touch, null, role = Role.Button, onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 11.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            if (lane.profile != null) Badge(lane.profile!!, exit, 28.dp) else WayIcon(look.icon ?: TnIcons.Globe, look.color, 28.dp)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        when (lane.kind) {
                            LaneKind.DIRECT -> "Direct"
                            LaneKind.BLOCKED -> "Blocked"
                            else -> lane.profile?.displayName.orEmpty()
                        },
                        Modifier.weight(1f, fill = false), fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (lane.kind == LaneKind.VPN) Tag("VPN", accent)
                }
                val trouble = st?.phase.let { it == Phase.ERROR || it == Phase.RECONNECTING }
                Note(
                    if (trouble) (if (st?.phase == Phase.ERROR) "Not working" else "Reconnecting…")
                    else listOfNotNull(lane.who, lane.gates.takeIf { lane.kind == LaneKind.DIRECT && it.isNotEmpty() }?.let { "${it.size + 1} ways out" }, lane.via.takeIf { it.isNotEmpty() }?.let { "via ${it.joinToString(" › ")}" }).joinToString(" · "),
                    if (trouble) Status.Bad else muted, lines = 1,
                )
            }
            if (speed != null) Text(formatBytes(speed) + "/s", fontFamily = Mono, fontSize = 11.5.sp, color = look.color, maxLines = 1)
        }
        if (lane.apps.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // Beside the rows of single networks, this one says what the rest takes.
            val named = lane.kind == LaneKind.DIRECT && lane.gates.isNotEmpty()
            Box(if (named) Modifier.width((28 * minOf(lane.apps.size, 6) + if (lane.apps.size > 6) 22 else 0).dp) else Modifier) { AppIconStack(lane.apps, max = if (named) 6 else 16, size = 24.dp) }
            if (named) Text(ANY_NETWORK, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1)
        }
        if (lane.sites.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(TnIcons.Route, "Sites", Modifier.size(13.dp), tint = muted)
            Note(lane.sites.joinToString(", "), lines = 1)
        }
        if (lane.nets.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(TnIcons.Servers, "Networks", Modifier.size(13.dp), tint = muted)
            Text(lane.netsText, fontFamily = Mono, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        GateRows(lane, place, onGate) { gate ->
            val open = gateOpen(gate)
            val rate = gateRate(gate)
            Box(Modifier.width((28 * minOf(gate.apps.size, 6) + if (gate.apps.size > 6) 22 else 0).dp)) { AppIconStack(gate.apps, max = 6, size = 24.dp) }
            Text(gate.title, Modifier.padding(start = 8.dp), fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp, color = if (open) Color.Unspecified else Status.Bad, maxLines = 1)
            Box(Modifier.weight(1f).padding(start = 6.dp)) {
                Note(if (open) gate.detail else "not connected, no internet", if (open) muted else Status.Bad, lines = 1)
            }
            if (open && rate >= 1024) Text(formatBytes(rate) + "/s", Modifier.padding(start = 8.dp), fontFamily = Mono, fontSize = 11.5.sp, color = look.color, maxLines = 1)
        }
        ProxyRow(proxy, place, onProxy) { live ->
            Column(Modifier.weight(1f)) {
                live.senders(Os.DEVICE).forEach { (who, what) -> Text("$who · $what", fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                Note("By the proxy, " + live.line(Os.DEVICE).substringAfterLast(", "), lines = 1)
            }
            if (live.rate > 0) Text(formatBytes(live.rate) + "/s", Modifier.padding(start = 8.dp), fontFamily = Mono, fontSize = 11.5.sp, color = look.color, maxLines = 1)
        }
    }
}

/** The apps that use the internet now, or if none does, those that used the most today. */
@Composable
private fun TopApps(actions: Actions) {
    val vault by Store.vault.collectAsState()
    val history by Usage.history.collectAsState()
    val speeds by Usage.speeds.collectAsState()
    val live = speeds.isNotEmpty()
    val apps = (if (live) speeds else history.apps(1, LocalDate.now().toEpochDay())).take(TOP_APPS)
    Panel(padding = PaddingValues(0.dp)) {
        Column {
            Row(Modifier.padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Heading("Apps")
                    Note(if (live) "Using the internet now" else "Today")
                }
                Action("All apps") { actions.go(Page.REPORTS) }
            }
            if (apps.isEmpty()) Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) { Note("Shown here once apps use the VPN. A click on one lets you choose its connection.") }
            apps.forEach { (app, used) ->
                Line()
                AppRow(app, used, vault, per = if (live) "/s" else "") { actions.app = app }
            }
        }
    }
}

/** What runs for programs that are pointed at it, next to the connection of this Mac. */
@Composable
private fun Proxies(host: MacHost, actions: Actions) {
    val vault by Store.vault.collectAsState()
    val statuses by TunnelHub.status.collectAsState()
    val route by host.route.collectAsState()
    val now by rememberNow()
    val users by ProxyUse.users.collectAsState()
    if (vault.proxies.isEmpty()) return
    Caption("Proxies running next to it")
    Rows(*vault.proxies.mapNotNull { Store.profile(it.id) }.map { q ->
        @Composable {
            val s = stateOf(q, vault, statuses, route, now)
            val port = ProxyDoors.of(vault, q.id).firstOrNull() ?: statuses[q.id]?.proxyPort ?: 0
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Dot(s.color)
                Column(Modifier.weight(1f).clickable { actions.open(Over.Details(q.id)) }) {
                    Text(q.displayName, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Note(if (s.mood == Mood.ON) "On 127.0.0.1:$port" + proxyLive(users, q.id)?.let { " · " + it.line(Os.DEVICE) }.orEmpty() else s.text, lines = 1)
                }
                if (port > 0) IconAction(TnIcons.Copy, "Copy the address") { actions.copy("127.0.0.1:$port", "Copied 127.0.0.1:$port") }
                IconAction(TnIcons.Power, "Stop", Status.Bad) { actions.tunnels.stop(q.id) }
            }
        }
    }.toTypedArray())
}

@Composable
internal fun PowerButton(mood: Mood, color: Color, icon: ImageVector, what: String, large: Boolean = false, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val over by touch.collectIsHoveredAsState()
    // Only while there is something to wait for: it draws the page again all the time.
    val seen by Attention.watched.collectAsState()
    val turn = if (mood == Mood.BUSY && seen) rememberInfiniteTransition().animateFloat(0f, 360f, infiniteRepeatable(tween(1_400, easing = LinearEasing))).value else 0f
    val ink by animateColorAsState(if (mood == Mood.OFF) (if (over) accent else muted) else color, tween(400))
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    val face = MaterialTheme.colorScheme.surfaceContainerHigh
    Box(
        Modifier.size(if (large) 160.dp else 100.dp).clip(CircleShape).semantics { contentDescription = what }.clickable(touch, null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = (if (large) 7.dp else 5.dp).toPx()
            val at = Offset(w * 2, w * 2)
            val box = Size(size.width - w * 4, size.height - w * 4)
            if (mood != Mood.OFF) drawCircle(Brush.radialGradient(0.72f to ink.copy(alpha = 0.28f), 1f to Color.Transparent), size.width / 2)
            drawCircle(face, box.width / 2)
            drawCircle(ink.copy(alpha = if (over) 0.12f else 0.06f), box.width / 2)
            drawArc(track, 0f, 360f, false, at, box, style = Stroke(w))
            when (mood) {
                Mood.OFF -> {}
                Mood.BUSY -> drawArc(ink, turn, 90f, false, at, box, style = Stroke(w, cap = StrokeCap.Round))
                else -> drawArc(ink, 0f, 360f, false, at, box, style = Stroke(w))
            }
        }
        Icon(icon, null, Modifier.size(if (large) 54.dp else 34.dp), tint = ink)
    }
}

/** The connection the button is about, and the others to choose from. */
@Composable
internal fun Chooser(p: Profile, vault: Vault, host: MacHost, actions: Actions, on: Boolean) {
    val tests by ConnectionTests.results.collectAsState()
    MenuOf({
        vault.shownProfiles.filter { runnable(it, host) }.map { q ->
            MenuChoice((vault.exitIps[q.id]?.flag?.ifEmpty { null }?.let { "$it  " } ?: "") + q.displayName, kindName(q) + ((tests[q.id] as? TestResult.Ok)?.let { " · ${it.ms} ms" } ?: ""), chosen = q.id == p.id) {
                // Switches over at once when the Mac is connected.
                if (on && q.id != p.id) actions.use(q)
                else {
                    actions.chosen = q.id
                    if (!on) actions.save { Store.setPlan(vault.planTo(q)) }
                }
            }
        }
    }) { open ->
        val shape = RoundedCornerShape(12.dp)
        Row(
            Modifier.widthIn(max = 400.dp).fillMaxWidth().clip(shape).background(inset).border(1.dp, hairline, shape).clickable(onClick = open).padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            Badge(p, vault.exitIps[p.id], 32.dp)
            Column(Modifier.weight(1f)) {
                Text(p.displayName, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Note(p.address, lines = 1)
            }
            Icon(TnIcons.ChevronDown, "Choose another", Modifier.size(16.dp), tint = muted)
        }
    }
}

/** This Mac, each connection on the way, and the internet. [phases] is null while nothing is connected. */
@Composable
private fun Way(path: List<Profile>, phases: Map<String, Phase>?) {
    Row(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Icon(TnIcons.Laptop, "This ${Os.DEVICE}", Modifier.size(18.dp), tint = muted)
        path.forEach { q ->
            val good = phases?.get(q.id) == Phase.CONNECTED
            Joint(good)
            Tag(q.displayName, if (good) Status.Good else if (phases == null) muted else Status.Warn)
        }
        Joint(path.all { phases?.get(it.id) == Phase.CONNECTED })
        Icon(TnIcons.Globe, "Internet", Modifier.size(18.dp), tint = muted)
    }
}

@Composable
private fun Joint(good: Boolean) {
    val color = if (good) Status.Good else muted
    Canvas(Modifier.size(width = 12.dp, height = 8.dp)) {
        val y = size.height / 2
        var x = 0f
        while (x < size.width) {
            drawCircle(color.copy(alpha = 0.7f), 1.2.dp.toPx(), Offset(x + 1.2.dp.toPx(), y))
            x += 5.dp.toPx()
        }
    }
}

/** Where the traffic comes out. A click copies the address. */
@Composable
internal fun ExitLine(p: Profile, actions: Actions) {
    val vault by Store.vault.collectAsState()
    val checking by IpChecks.checking.collectAsState()
    val errors by IpChecks.errors.collectAsState()
    val ip = vault.exitIps[p.id]
    val error = errors[p.id]
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        when {
            p.id in checking -> Note("Checking the address…")
            ip != null -> {
                if (ip.flag.isNotEmpty()) Text(ip.flag)
                Text(ip.ip, Modifier.clickable(onClickLabel = "Copy the address") { actions.copy(ip.ip) }, fontFamily = Mono, fontSize = 12.sp, maxLines = 1)
                Box(Modifier.weight(1f, fill = false)) { Note(ip.countryName, lines = 1) }
            }
            else -> Box(Modifier.weight(1f, fill = false)) { Note(error ?: "Address not checked yet", if (error != null) Status.Bad else muted, lines = 2) }
        }
        IconAction(TnIcons.Refresh, "Check the address again", enabled = checking.isEmpty()) { IpChecks.runFor(listOf(p)) }
    }
}

@Composable
private fun SpeedCard(title: String, icon: ImageVector, speeds: List<Long>, total: Long, on: Boolean, color: Color, modifier: Modifier) {
    Panel(modifier, padding = PaddingValues(0.dp)) {
        Column {
            Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(icon, null, Modifier.size(14.dp), tint = color)
                Note(title)
                Box(Modifier.weight(1f))
                if (on) Note(formatBytes(total))
            }
            Text(if (on) "${formatBytes(speeds.lastOrNull() ?: 0)}/s" else "–", Modifier.padding(start = 16.dp, top = 5.dp, bottom = if (on) 0.dp else 12.dp), fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            if (on) Sparkline(speeds, color, Modifier.fillMaxWidth().height(34.dp).padding(top = 6.dp))
        }
    }
}

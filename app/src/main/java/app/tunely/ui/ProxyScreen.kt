package app.tunely.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tunely.Attention
import app.tunely.Host
import app.tunely.data.AppRoutes
import app.tunely.data.PortTunnel
import app.tunely.data.Profile
import app.tunely.data.ProxyPorts
import app.tunely.data.SiteRules
import app.tunely.data.Store
import app.tunely.data.TunnelRule
import app.tunely.data.Used
import app.tunely.data.Vault
import app.tunely.service.Hotspot
import app.tunely.service.Phase
import app.tunely.service.TunnelHub
import app.tunely.service.TunnelStatus
import app.tunely.ssh.formatBytes
import app.tunely.vpn.ProxyDoors
import app.tunely.vpn.ProxyUse
import app.tunely.vpn.SharedProxy
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val DEVICE = "phone"

fun portColor(mood: PortMood): Color = when (mood) {
    PortMood.OFF -> StatusColors.Off
    PortMood.BUSY -> StatusColors.Warn
    PortMood.UP -> StatusColors.Good
    PortMood.BAD -> StatusColors.Bad
}

/** The proxies and ports of this phone, what other devices may use of them, and what is open on servers. */
@Composable
fun ProxyScreen(part: ProxyPart, onPart: (ProxyPart) -> Unit, onBack: () -> Unit, onMain: () -> Unit, onUser: (String) -> Unit, onOpen: (PortTunnel) -> Unit, bridges: BridgeLinks, onExport: () -> Unit) {
    val onAddServer = bridges.onAddServer
    var importing by remember { mutableStateOf(false) }
    val vault by Store.vault.collectAsState()
    val statuses by TunnelHub.status.collectAsState()
    val shared by SharedProxy.state.collectAsState()
    val hotspot by Hotspot.state.collectAsState()
    val now = rememberNow()
    var adding by remember { mutableStateOf(false) }
    val (give, ports) = vault.tunnels.filter { !it.bridge }.partition { it.givesInternet }
    fun new(start: PortStart) = if (vault.sshServers.isEmpty()) adding = true else onOpen(PortForm.new(vault, start))

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            // Also behind the parts, or what scrolls under them shows through.
            Column(Modifier.background(MaterialTheme.colorScheme.background)) {
                BackTopBar("Proxy", onBack) {
                    if (part == ProxyPart.BRIDGE) AddBridge(bridges)
                    if (part == ProxyPart.TUNNELS) PrimaryButton(onClick = { adding = true }) {
                        Icon(TnIcons.Plus, null, Modifier.padding(end = 6.dp).size(16.dp))
                        Text("Add")
                    }
                }
                Segmented(ProxyPart.entries.map { it.title }, part.ordinal, { onPart(ProxyPart.entries[it]) }, Modifier.padding(start = Ds.screen, end = Ds.screen, bottom = 8.dp))
            }
        },
    ) { pad ->
        if (part == ProxyPart.PROXY) Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = Ds.screen),
            verticalArrangement = Arrangement.spacedBy(Ds.gapM),
        ) {
            ProxyTraffic(vault.proxyOn, now, onUser)

            Caption("On this phone and its hotspot", Modifier.padding(start = 4.dp))
            Rows(listOf<@Composable () -> Unit>({ MainRow(vault, statuses, onMain) }, { HotspotRow(vault, shared, hotspot) }))
            Spacer(Modifier.height(20.dp))
        } else if (part == ProxyPart.BRIDGE) Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = Ds.screen),
            verticalArrangement = Arrangement.spacedBy(Ds.gapM),
        ) { BridgePart(bridges) } else Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = Ds.screen),
            verticalArrangement = Arrangement.spacedBy(Ds.gapM),
        ) {
            if (give.isEmpty()) Panel {
                Text("Give internet to a server", fontWeight = FontWeight.Medium, fontSize = Ds.textName)
                Muted("Programs on an SSH server go online through this phone, or through a VPN on it. It runs without the main VPN.")
                TonalButton(onClick = { new(PortStart.GIVE) }) { Text("Set it up") }
            } else {
                Caption("Internet for servers", Modifier.padding(start = 4.dp))
                give.forEach { t -> TunnelCard(t, vault, statuses, now) { onOpen(t) } }
                Muted("For some sites another way? Add a rule for the tunnel in the firewall.", Modifier.padding(horizontal = 4.dp))
            }
            if (ports.isNotEmpty()) {
                Caption("Ports", Modifier.padding(start = 4.dp, top = 8.dp))
                Rows(ports.map { t -> @Composable { TunnelRow(t, vault, statuses, now) { onOpen(t) } } })
            }
            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(Ds.gapM)) {
                if (give.isNotEmpty() || ports.isNotEmpty()) TonalButton(onClick = onExport, modifier = Modifier.weight(1f)) { Text("Export tunnels") }
                TonalButton(onClick = { importing = true }, modifier = Modifier.weight(1f)) { Text("Import tunnels") }
            }
            Spacer(Modifier.height(20.dp))
        }
    }

    if (importing) ImportSheet { importing = false }
    if (adding) MenuSheet("What do you want to do?", { adding = false }) {
        if (vault.sshServers.isEmpty()) {
            Muted("All of it goes through an SSH server, and there is none yet.", Modifier.padding(start = 2.dp))
            MenuOption(TnIcons.Servers, "Add an SSH server", "Its address, and how to sign in") { adding = false; onAddServer() }
        } else PortStart.entries.forEach { p ->
            MenuOption(startIcon(p), p.title(DEVICE), p.text(DEVICE)) { adding = false; new(p) }
        }
    }
}

private fun startIcon(start: PortStart) = when (start) {
    PortStart.GIVE -> TnIcons.Globe
    PortStart.REACH -> TnIcons.Phone
    PortStart.OPEN -> TnIcons.Servers
}

/** How much goes through the proxy now, and who uses it today. Without the VPN, only what there was. */
@Composable
private fun ProxyTraffic(on: Boolean, now: Long, onUser: (String) -> Unit) {
    val used by ProxyUse.users.collectAsState()
    val history by ProxyUse.history.collectAsState()
    val today = LocalDate.now().toEpochDay()
    val users = proxyUsers(used, history, today, DEVICE)
    if (!on && users.isEmpty()) return
    Caption("Traffic of the proxy", Modifier.padding(start = 4.dp))
    if (on) LivePanel(Traffic.of(Traffic.PROXY), users.fold(Used()) { sum, u -> sum + u.today })
    if (users.isEmpty()) Muted("Nothing has used the proxy today.", Modifier.padding(horizontal = 4.dp))
    else Rows(users.map { u -> @Composable { UserRow(u, now) { onUser(u.id) } } })
    Spacer(Modifier.height(4.dp))
}

/** The speed now, or at the moment that is touched, over the last minute. */
@Composable
private fun LivePanel(speeds: List<Speed>, today: Used) {
    val cs = MaterialTheme.colorScheme
    var picked by remember { mutableStateOf<Int?>(null) }
    val s = speeds.getOrNull(speeds.lastIndex - (picked ?: 0)) ?: Speed(0, 0)
    Panel(spacing = 10.dp) {
        Row {
            SpeedFigure("Download", formatBytes(s.down) + "/s", cs.secondary, Modifier.weight(1f))
            SpeedFigure("Upload", formatBytes(s.up) + "/s", Palette.Upload, Modifier.weight(1f))
            SpeedFigure("Today", formatBytes(today.total), null, Modifier.weight(1f))
        }
        SpeedGraph(speeds, cs.secondary, Palette.Upload, hairline, picked, Modifier.fillMaxWidth().height(84.dp)) { picked = it }
        Row {
            Muted(picked?.let { if (it == 0) "Now" else "$it s ago" } ?: "Last minute", Modifier.weight(1f))
            Muted("Up to ${formatBytes(scaleFor(speeds.maxOfOrNull { maxOf(it.up, it.down) } ?: 0))}/s")
        }
    }
}

@Composable
private fun SpeedFigure(label: String, value: String, color: Color?, modifier: Modifier) = Column(modifier) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (color != null) StatusDot(color)
        Muted(label, lines = 1)
    }
    Text(value, fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.Medium, maxLines = 1)
}

@Composable
private fun UserRow(u: ProxyUser, now: Long, onClick: () -> Unit) {
    val speed = Traffic.lately(Traffic.user(u.id))
    PortRow(if (u.here) TnIcons.Phone else TnIcons.Wifi, u.open > 0, u.name, "", AnnotatedString(u.line(formatAgo(u.last, now))), null, onClick) {
        Column(horizontalAlignment = Alignment.End) {
            Text(if (speed > 0) "${formatBytes(speed)}/s" else "Idle", fontSize = Ds.textName, fontWeight = FontWeight.Medium, color = if (speed > 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            Muted("${formatBytes(u.today.total)} today", lines = 1)
        }
        Chevron()
    }
}

/** What one user of the proxy uses, now and in the last days, and what it connects to. */
@Composable
fun ProxyUserScreen(id: String, onBack: () -> Unit) {
    val used by ProxyUse.users.collectAsState()
    val history by ProxyUse.history.collectAsState()
    val now = rememberNow()
    val today = LocalDate.now().toEpochDay()
    val user = proxyUsers(used, history, today, DEVICE).firstOrNull { it.id == id }
    val daily = history.daily(7, today, id)
    val sites = remember(id, now) { ProxyUse.sites(id) }
    var picked by remember { mutableStateOf<Int?>(null) }
    Scaffold(containerColor = MaterialTheme.colorScheme.background, topBar = { BackTopBar(proxyUserName(id, DEVICE), onBack) }) { pad ->
        LazyColumn(contentPadding = PaddingValues(start = Ds.screen, end = Ds.screen, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 24.dp)) {
            item(key = "live") {
                Column(verticalArrangement = Arrangement.spacedBy(Ds.gapM)) {
                    if (user != null) Muted(user.line(formatAgo(user.last, now)), Modifier.padding(start = 4.dp))
                    LivePanel(Traffic.of(Traffic.user(id)), daily.last())
                    Panel(spacing = 8.dp) {
                        fun date(i: Int) = if (i == daily.lastIndex) "Today" else LocalDate.ofEpochDay(today - (daily.lastIndex - i)).format(dayFormat)
                        val shown = picked?.let { daily[it] } ?: daily.fold(Used(), Used::plus)
                        Row {
                            Muted(picked?.let(::date) ?: "Last 7 days", Modifier.weight(1f))
                            Muted("↓ ${formatBytes(shown.down)}  ↑ ${formatBytes(shown.up)}")
                        }
                        DayBars(daily.map { it.total }, picked, MaterialTheme.colorScheme.primary, 48.dp, describe = { "${date(it)}: ${formatBytes(daily[it].total)}" }) { picked = if (picked == it) null else it }
                    }
                    Caption("What it connects to", Modifier.padding(start = 4.dp, top = 8.dp))
                    if (sites.isEmpty()) Muted("Nothing since Tunely started.", Modifier.padding(horizontal = 4.dp))
                }
            }
            itemsIndexed(sites, key = { _, s -> "site ${s.name}" }) { i, s ->
                Row(
                    Modifier.padding(top = if (i == 0) Ds.gapM else 0.dp).groupRow(i == 0, i == sites.lastIndex).padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    StatusDot(if (s.open > 0) StatusColors.Good else StatusColors.Off)
                    Column(Modifier.weight(1f)) {
                        Text(s.name, fontFamily = Mono, fontSize = Ds.textMeta, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Muted(if (s.open > 0) "Open now" else formatAgo(s.at, now), lines = 1)
                    }
                    Muted("↓ ${formatBytes(s.used.down)}  ↑ ${formatBytes(s.used.up)}", lines = 1)
                }
            }
            item(key = "hint") { Muted("The last 100 sites since Tunely started. They are not saved.", Modifier.padding(start = 4.dp, end = 4.dp, top = 14.dp)) }
        }
    }
}

/** A mark, up to three lines, and something at the end. */
@Composable
internal fun PortRow(icon: ImageVector, lit: Boolean, title: String, tag: String, where: AnnotatedString, state: PortState?, onClick: (() -> Unit)?, end: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        (if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)).fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(34.dp).background(if (lit) Fill.active else Fill.inset, RoundedCornerShape(Ds.radiusM)), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(18.dp), tint = if (lit) cs.primary else cs.onSurfaceVariant)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, Modifier.weight(1f, fill = false), fontSize = Ds.textName, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (tag.isNotEmpty()) Tag(tag)
            }
            Text(where, fontSize = Ds.textMeta, lineHeight = 16.5.sp, color = cs.onSurfaceVariant)
            if (state != null) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.height(16.dp), contentAlignment = Alignment.Center) { StatusDot(portColor(state.mood)) }
                Muted(state.text, color = if (state.mood == PortMood.OFF) cs.onSurfaceVariant else portColor(state.mood), lines = 3)
            }
        }
        end()
    }
}

@Composable
internal fun Chevron(turn: Float = -90f) = Icon(TnIcons.ChevronDown, null, Modifier.size(18.dp).rotate(turn), tint = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun MainRow(vault: Vault, statuses: Map<String, TunnelStatus>, onClick: () -> Unit) {
    val taken by ProxyDoors.taken.collectAsState()
    val ports = vault.proxyPorts
    val top = vault.chain.lastOrNull()?.let { e -> vault.profiles.firstOrNull { it.id == e.id } }
    val state = when {
        ports.socks in taken || ports.http in taken -> PortState("Another app has its port. Choose another one", PortMood.BAD)
        top == null -> PortState("Off until the VPN is connected", PortMood.OFF)
        // The connection has a port of its own instead.
        top.proxyPort > 0 -> PortState("${top.displayName} is at port ${top.proxyPort} instead", PortMood.UP)
        statuses[top.id]?.phase == Phase.CONNECTED -> PortState("Leads to the VPN, ${top.displayName}", PortMood.UP)
        else -> PortState("Waiting for ${top.displayName}", PortMood.BUSY)
    }
    PortRow(
        TnIcons.Phone, top != null, "Main proxy", "",
        buildAnnotatedString {
            withStyle(SpanStyle(fontFamily = Mono, fontSize = Ds.textMono)) { append("127.0.0.1:${ports.socks}") }
            append(" SOCKS5 · ")
            withStyle(SpanStyle(fontFamily = Mono, fontSize = Ds.textMono)) { append(":${ports.http}") }
            append(" HTTP")
        },
        state, onClick,
    ) { Chevron() }
}

@Composable
private fun TunnelRow(t: PortTunnel, vault: Vault, statuses: Map<String, TunnelStatus>, now: Long, onClick: () -> Unit) {
    val (from, to) = vault.endsOf(t, DEVICE)
    PortRow(
        if (t.reverse) TnIcons.Proxy else TnIcons.Servers, t.on, vault.titleOf(t), if (t.forward.isProxy) "Proxy" else "Port",
        buildAnnotatedString {
            withStyle(SpanStyle(fontFamily = Mono, fontSize = Ds.textMono)) { append(from) }
            append(" → $to")
        },
        portState(t, statuses, now, DEVICE).let { if (it.mood == PortMood.UP) it.copy(text = it.text + tunnelTraffic(t.id)) else it }, onClick,
    ) { Toggle(t.on, { Store.setTunnelOn(t.id, it) }) }
}

/**
 * The hotspot, with one switch. While the phone's regular one is on, that is whether its devices may use the proxy.
 * Otherwise it turns on one of Tunely's own, which is there only for that; see [Hotspot].
 */
@Composable
private fun HotspotRow(vault: Vault, shared: SharedProxy.State, hotspot: Hotspot.State) {
    val ctx = LocalContext.current
    fun start() {
        // It is of no use to anyone without the proxy.
        if (!vault.shareProxy) Store.setShareProxy(true)
        Hotspot.start(ctx)
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { if (Hotspot.allowed(ctx)) start() else Hotspot.refused() }
    // [shared] knows of a hotspot only while it is shared and the VPN is connected.
    var found by remember { mutableStateOf(emptyList<String>()) }
    val seen by Attention.watched.collectAsState()
    if (seen) LaunchedEffect(Unit) {
        while (true) {
            found = withContext(Dispatchers.IO) { runCatching { Host.current.sharedAddresses().mapNotNull { it.address.hostAddress } }.getOrDefault(emptyList()) }
            delay(LOOK_MS)
        }
    }
    /** The phone's address on its regular hotspot, if that is on: another one than Tunely's. */
    val regular = if (hotspot.on) null else found.ifEmpty { shared.addresses }.firstOrNull { it != hotspot.last }
    val on = if (regular != null) vault.shareProxy else hotspot.on
    Column {
        PortRow(
            TnIcons.Wifi, on, "Hotspot", "",
            AnnotatedString(if (regular != null) "The phone's regular hotspot is on" else "Its devices have internet only through the proxy"),
            when {
                regular != null -> if (on) PortState("Its devices can use the proxy", PortMood.UP) else PortState("Its devices can't use the proxy", PortMood.OFF)
                hotspot.ready -> PortState("On", PortMood.UP)
                hotspot.on -> PortState("Turning on", PortMood.BUSY)
                hotspot.problem.isNotEmpty() -> PortState(hotspot.problem, PortMood.BAD)
                else -> null
            },
            null,
        ) {
            Toggle(
                on,
                { if (regular != null) Store.setShareProxy(it) else if (!it) Hotspot.stop() else if (Hotspot.allowed(ctx)) start() else ask.launch(Hotspot.permissions.toTypedArray()) },
                Modifier.semantics { contentDescription = if (regular != null) "Its devices can use the proxy" else if (on) "Turn the hotspot off" else "Turn the hotspot on" },
            )
        }
        if (hotspot.ready) {
            Line()
            Joining("Wi-Fi name", hotspot.name)
            if (hotspot.password.isNotEmpty()) Joining("Password", hotspot.password)
            Muted("Android makes up both, and new ones each time.", Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp))
        }
        if (hotspot.ready || on && regular != null) {
            Line()
            ShareAddress(vault, shared, regular ?: hotspot.address ?: shared.addresses.firstOrNull())
        }
        Line()
        Row(
            Modifier.clickable(role = Role.Button) { Hotspot.openPhoneSettings(ctx) }.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Muted(
                when {
                    regular != null -> "Open the settings of the phone's regular hotspot."
                    vault.shareProxy -> "Or use the phone's regular hotspot. Android lets you turn it on only in its settings. Its devices can use the proxy too."
                    else -> "Or use the phone's regular hotspot. Android lets you turn it on only in its settings. Then turn on the switch here for its devices."
                },
                Modifier.weight(1f),
            )
            Chevron()
        }
    }
}

/** A hotspot comes and goes without a word to other apps. */
private const val LOOK_MS = 2_000L

@Composable
private fun Joining(label: String, value: String) {
    val clipboard = LocalClipboardManager.current
    Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Muted(label)
            Text(value, fontFamily = Mono, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        }
        IconAction(TnIcons.Copy, "Copy: $label", { clipboard.setText(AnnotatedString(value)) }, tint = MaterialTheme.colorScheme.primary)
    }
}

/** Where devices on the hotspot find the main proxy: [at] this address, or null until that is known. */
@Composable
private fun ShareAddress(vault: Vault, shared: SharedProxy.State, at: String?) {
    val clipboard = LocalClipboardManager.current
    if (at == null) return Muted("Looking for the address.", Modifier.padding(14.dp))
    Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Muted("Enter this in the device's Wi-Fi settings, as proxy")
            Text("$at : ${vault.proxyPorts.http}", fontFamily = Mono, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            Muted("Apps that ask for SOCKS5: port ${vault.proxyPorts.socks}")
        }
        IconAction(TnIcons.Copy, "Copy the address", { clipboard.setText(AnnotatedString("$at:${vault.proxyPorts.http}")) }, tint = MaterialTheme.colorScheme.primary)
    }
    if (shared.taken.isNotEmpty()) Note("Port ${shared.taken.sorted().joinToString(" and ")} is in use there. Choose others for the main proxy.", Tone.Bad, Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
    Line()
    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        StatusDot(if (vault.chain.isEmpty()) StatusColors.Warn else if (shared.devices > 0) StatusColors.Good else StatusColors.Off)
        Muted(if (vault.chain.isEmpty()) "Works once the VPN is connected" else if (shared.devices == 0) "No device uses it yet" else if (shared.devices == 1) "1 device uses it" else "${devices(shared.devices)} use it", Modifier.weight(1f))
        Muted("Wi-Fi: not shared")
    }
}

/** The ports that lead to the VPN's connection, whichever that is; see [ProxyDoors]. */
@Composable
fun MainProxyScreen(onBack: () -> Unit) {
    val vault by Store.vault.collectAsState()
    val taken by ProxyDoors.taken.collectAsState()
    var socks by remember(vault.proxyPorts) { mutableStateOf("${vault.proxyPorts.socks}") }
    var http by remember(vault.proxyPorts) { mutableStateOf("${vault.proxyPorts.http}") }
    val ports = ProxyPorts(socks.toIntOrNull() ?: 0, http.toIntOrNull() ?: 0)
    // One of the user's own ports may be there already.
    val problem = ports.problem ?: vault.tunnels.firstOrNull { !it.reverse && (it.forward.bindPort == ports.socks || it.forward.bindPort == ports.http) }?.let { "${vault.titleOf(it)} already uses port ${it.forward.bindPort}" }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { BackTopBar("Main proxy", onBack) { if (problem == null && ports != vault.proxyPorts) PrimaryButton(onClick = { Store.setProxyPorts(ports); onBack() }) { Text("Save") } } },
    ) { pad ->
        Column(Modifier.padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = Ds.screen, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(Ds.gapL)) {
            SectionCard(null) {
                Muted(
                    "While the VPN is connected, apps that you point at these ports of 127.0.0.1 use it, also with the firewall off. " +
                        "A connection with a port of its own is reached there instead. Apps that the firewall blocks are refused.",
                )
                Row(horizontalArrangement = Arrangement.spacedBy(Ds.gapM)) {
                    PortField("SOCKS5 port", socks, Modifier.weight(1f)) { socks = it }
                    PortField("HTTP port", http, Modifier.weight(1f)) { http = it }
                }
                if (problem != null) Muted(problem, color = StatusColors.Bad)
                if (taken.isNotEmpty()) Note("Another app has port ${taken.sorted().joinToString(" and ")}, so Tunely can't use it. Choose another one.", Tone.Bad)
            }
        }
    }
}

@Composable
private fun PortField(label: String, text: String, modifier: Modifier, onChange: (String) -> Unit) = Field(
    text, { onChange(it.filter(Char::isDigit).take(5)) }, label = { Text(label) }, singleLine = true, textStyle = TextStyle(fontFamily = Mono),
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = modifier,
)

/** A port or a reverse tunnel, to make or to change. */
@Composable
fun PortScreen(first: PortTunnel, onBack: () -> Unit) {
    val vault by Store.vault.collectAsState()
    val f = remember(first.id) { PortForm(vault.tunnels.firstOrNull { it.id == first.id } ?: first, DEVICE) }
    val saved = vault.tunnels.any { it.id == first.id }
    var error by remember { mutableStateOf<String?>(null) }
    var choosing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val server = vault.profiles.firstOrNull { it.id == f.server }
    val name = server?.displayName ?: "Server"
    val start = PortStart.entries.firstOrNull { it.type == first.forward.type } ?: PortStart.OPEN

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            BackTopBar(if (saved) vault.titleOf(first) else start.title(DEVICE), onBack) {
                if (saved) IconAction(TnIcons.Trash, "Delete", { deleting = true })
                PrimaryButton(onClick = {
                    error = f.problem(vault)
                    if (error == null) {
                        // It may have been turned on or off meanwhile.
                        val now = vault.tunnels.firstOrNull { it.id == first.id }
                        Store.putTunnel(f.value.let { if (now == null) it else it.copy(on = now.on) })
                        onBack()
                    }
                }) { Text(if (f.gives && !saved) "Start" else "Save") }
            }
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = Ds.screen, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(Ds.gapM),
        ) {
            error?.let { Note(it, Tone.Bad) }
            if (f.gives) {
                GiveForm(f, vault) { choosing = true }
                return@Column
            }
            Panel {
                val far = End(name, "port ${f.port.ifBlank { "…" }}")
                val target = if (f.proxy) null else if (f.host.isBlank()) "port ${f.targetPort.ifBlank { "…" }}" else "${f.host.trim()}:${f.targetPort.ifBlank { "…" }}"
                if (f.reverse) Ends(far, End(if (f.host.isBlank()) "This phone" else "Near this phone", target!!))
                else Ends(End("This phone", "port ${f.port.ifBlank { "…" }}"), if (f.proxy) End(name, "its internet") else End(if (f.host.isBlank()) name else "Behind $name", target!!))
                Muted(f.explain(vault))
            }

            Caption(if (f.reverse) "What opens on the server" else "What opens on this phone", Modifier.padding(start = 4.dp, top = 8.dp))
            if (!f.reverse) Segmented(listOf("A port", "A proxy"), if (f.proxy) 1 else 0, { f.choose(it == 1) })
            Rows(
                listOf(
                    {
                        ServerRow(if (f.reverse) "Server" else "Goes through", server) { choosing = true }
                    },
                    { PortField(if (f.reverse) "Port on the server" else "Port on this phone", f.port, Modifier.fillMaxWidth().padding(14.dp)) { f.port = it } },
                    { Choice(if (f.reverse) "Only the server itself" else "Only this phone", if (f.reverse) "Works on every server" else "For apps on it", !f.open) { f.open = false } },
                    {
                        Choice(
                            if (f.reverse) "Everyone who can reach the server" else "Other devices on the network too",
                            if (f.reverse) "Needs GatewayPorts in the server's sshd" else "On Wi-Fi and on the hotspot", f.open,
                        ) { f.open = true }
                    },
                ),
            )
            f.warning()?.let { Note(it) }

            if (!f.proxy) {
                Caption("Where it leads", Modifier.padding(start = 4.dp, top = 8.dp))
                Panel {
                    Row(horizontalArrangement = Arrangement.spacedBy(Ds.gapM)) {
                        Field(
                            f.host, { f.host = it }, Modifier.weight(1.8f), label = { Text("Address") }, placeholder = { Text(if (f.reverse) "This phone" else "The server") }, singleLine = true,
                            textStyle = TextStyle(fontFamily = Mono), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        )
                        PortField("Port", f.targetPort, Modifier.weight(1f)) { f.targetPort = it }
                    }
                    Muted(if (f.reverse) "Leave the address empty for this phone, or enter one that the phone can reach." else "Leave the address empty for the server, or enter one that the server can reach.")
                }
            }

            Caption("How it connects to the server", Modifier.padding(start = 4.dp, top = 8.dp))
            Segmented(listOf("Directly", "Through the VPN"), if (f.viaVpn) 1 else 0, { f.viaVpn = it == 1 })
            if (f.viaVpn) Muted("It is up only while the VPN is connected.", Modifier.padding(horizontal = 4.dp))
            Panel {
                SwitchRow("Always on", "Reconnects by itself, and starts with the phone", f.always) { f.always = it }
                Field(f.name, { f.name = it }, Modifier.fillMaxWidth(), label = { Text("Name (optional)") }, singleLine = true)
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (choosing) ConnectionSheet("SSH server", { choosing = false }, vault.sshServers, chosen = f.server) {
        choosing = false
        f.server = it.id
    }
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        properties = SafeDialog,
        title = { Text("Delete this ${if (f.gives) "tunnel" else "port"}?") },
        text = { Text("It closes, and its settings are removed. The server stays in your list.") },
        confirmButton = {
            GhostButton(onClick = {
                deleting = false
                Store.deleteTunnel(first.id)
                onBack()
            }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { GhostButton(onClick = { deleting = false }) { Text("Cancel") } },
    )
}

@Composable
internal fun ServerRow(label: String, server: Profile?, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Box(Modifier.size(34.dp).background(Fill.active, RoundedCornerShape(Ds.radiusM)), contentAlignment = Alignment.Center) {
        Icon(TnIcons.Servers, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
    }
    Column(Modifier.weight(1f)) {
        Muted(label)
        Text(server?.displayName ?: "Choose an SSH server", fontSize = Ds.textName, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Chevron(0f)
}

/** The three questions of a server that gets its internet from here, and what is seldom changed. */
@Composable
private fun GiveForm(f: PortForm, vault: Vault, onServer: () -> Unit) {
    var more by remember { mutableStateOf(false) }
    val server = vault.profiles.firstOrNull { it.id == f.server }
    Question(1, "Which server?")
    Rows(listOf({ ServerRow(server?.address ?: "One of your SSH servers", server, onServer) }))

    Question(2, "Which port opens on it?")
    Panel(spacing = 8.dp) {
        PortField("Port on the server", f.port, Modifier.fillMaxWidth()) { f.port = it }
        Muted("Programs on the server use it as a SOCKS5 proxy.")
    }

    Question(3, "Which internet does it get?")
    Rows(tunnelExits(vault.shownProfiles, f.server, DEVICE).map { e -> @Composable { Choice(e.title, e.text, f.exit == e.target) { f.exit = e.target } } })
    if (f.exit != AppRoutes.DIRECT) Muted("While that is not connected, the server has no internet through the tunnel. It never goes direct instead.", Modifier.padding(horizontal = 4.dp))

    Panel(onClick = { more = !more }, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp), modifier = Modifier.padding(top = 8.dp)) {
        ListRow("More options", if (more) null else f.more, trailing = { Chevron(if (more) 180f else 0f) })
    }
    if (more) {
        Caption("Who can use it", Modifier.padding(start = 4.dp, top = 4.dp))
        Rows(listOf(
            { Choice("Only the server itself", "Works on every server", !f.open) { f.open = false } },
            { Choice("Everyone who can reach the server", "Needs GatewayPorts in the server's sshd", f.open) { f.open = true } },
        ))
        Caption("How the phone connects to the server", Modifier.padding(start = 4.dp, top = 4.dp))
        Segmented(listOf("Directly", "Through the VPN"), if (f.viaVpn) 1 else 0, { f.viaVpn = it == 1 })
        if (f.viaVpn) Muted("It is up only while the VPN is connected.", Modifier.padding(horizontal = 4.dp))
        Panel {
            SwitchRow("Always on", "Reconnects by itself, and starts with the phone", f.always) { f.always = it }
            Field(f.name, { f.name = it }, Modifier.fillMaxWidth(), label = { Text("Name (optional)") }, singleLine = true)
        }
    }
    f.warning()?.let { Note(it) }
    Spacer(Modifier.height(24.dp))
}

@Composable
internal fun Question(number: Int, text: String) = Row(
    Modifier.padding(start = 4.dp, top = if (number == 1) 4.dp else 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    Box(Modifier.size(20.dp).background(Fill.active, CircleShape), contentAlignment = Alignment.Center) {
        Text("$number", fontSize = Ds.textMeta, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
    }
    Text(text, fontSize = Ds.textName, fontWeight = FontWeight.Medium)
}

/** A server that gets its internet from here: how that is doing, where it comes from, and what to enter there. */
@Composable
private fun TunnelCard(t: PortTunnel, vault: Vault, statuses: Map<String, TunnelStatus>, now: Long, onClick: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    var choosing by remember { mutableStateOf(false) }
    val state = portState(t, statuses, now, DEVICE).let { if (it.mood == PortMood.UP) it.copy(text = it.text + tunnelTraffic(t.id)) else it }
    val trouble = vault.exitTrouble(t, statuses).takeIf { state.mood == PortMood.UP }
    Rows(listOfNotNull<@Composable () -> Unit>(
        {
            PortRow(TnIcons.Servers, t.on, vault.titleOf(t), "", AnnotatedString(if (t.name.isBlank()) "Port ${t.forward.bindPort} on it" else "Port ${t.forward.bindPort} on ${vault.serverOf(t)?.displayName ?: "a deleted server"}"), state, onClick) {
                Toggle(t.on, { Store.setTunnelOn(t.id, it) }, Modifier.semantics { contentDescription = "Give internet to ${vault.titleOf(t)}" })
            }
        },
        {
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { choosing = true }.padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Internet from", fontSize = Ds.textBody)
                    if (t.rules.any { it.on }) Muted(t.rules.count { it.on }.let { if (it == 1) "1 rule for other sites" else "$it rules for other sites" })
                }
                Tag(vault.exitName(t.exit), if (t.exit == AppRoutes.DIRECT) Tone.Good else Tone.Accent, modifier = Modifier.widthIn(max = 180.dp))
                Chevron(0f)
            }
        },
        if (trouble != null) ({ Muted(trouble, Modifier.padding(horizontal = 14.dp, vertical = 10.dp), color = StatusColors.Warn) }) else null,
        {
            Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Muted("On the server, use this proxy")
                    Text(t.proxyAddress, fontFamily = Mono, fontSize = Ds.textName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconAction(TnIcons.Copy, "Copy the address", { clipboard.setText(AnnotatedString(t.proxyAddress)) }, tint = MaterialTheme.colorScheme.primary)
            }
        },
    ))
    if (choosing) ExitSheet(t, vault) { choosing = false }
}

/** Where the internet of [t]'s server comes from. A tap is saved at once. */
@Composable
internal fun ExitSheet(t: PortTunnel, vault: Vault, onDismiss: () -> Unit) = MenuSheet("Internet for ${vault.titleOf(t)}", onDismiss) {
    tunnelExits(vault.shownProfiles, t.server, DEVICE).forEach { e ->
        Option(e.title, e.text, t.exit == e.target) {
            Store.changeTunnel(t.id) { it.withExit(e.target) }
            onDismiss()
        }
    }
}

/** Some sites that go another way than the rest of [t]'s traffic: a new rule, or the [saved] one. */
@Composable
internal fun TunnelRuleSheet(t: PortTunnel, saved: TunnelRule?, onDismiss: () -> Unit) {
    val vault by Store.vault.collectAsState()
    val f = remember { TunnelRuleForm(t, saved) }
    var query by remember { mutableStateOf("") }
    MenuSheet(if (saved == null) "New rule for ${vault.titleOf(t)}" else "Rule for ${vault.titleOf(t)}", onDismiss) {
        Segmented(listOf("A site or address", "A service or country"), if (f.listed) 1 else 0, { f.listed = it == 1 })
        if (!f.listed) {
            Field(
                f.text, { f.text = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Site or address") }, placeholder = { Text("example.com or 1.2.3.4") },
                supportingText = { Text(f.problem ?: "With all sites under it. Also a range like 1.2.3.0/24") },
            )
            Field(f.ports, { f.ports = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Ports (optional)") }, placeholder = { Text("Every port") })
        } else if (f.site.isNotEmpty()) ListRow(SiteRules.name(f.site), trailing = { TonalButton(onClick = { f.site = "" }) { Text("Change") } })
        else {
            SearchField(query, "Search services and countries") { query = it }
            val found = remember(query) { (SiteRules.SERVICES.map { it.key } + SiteRules.IR_SITES + SiteRules.countries).filter { SiteRules.name(it).contains(query.trim(), ignoreCase = true) } }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                found.take(SHOWN_SITES).forEach { key -> Pill(SiteRules.name(key), false) { f.site = key } }
            }
            if (found.size > SHOWN_SITES) Muted("${found.size - SHOWN_SITES} more. Type a part of the name.")
        }
        Caption("Goes out by", Modifier.padding(start = 2.dp, top = 4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            (tunnelExits(vault.shownProfiles, t.server, DEVICE).map { it.target } + AppRoutes.BLOCK).forEach { w -> Pill(vault.exitName(w), f.target == w) { f.target = w } }
        }
        Muted("Everything else from this server goes: ${vault.exitName(t.exit)}.")
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(Ds.gapM)) {
            if (saved != null) DangerButton(onClick = {
                Store.changeTunnel(t.id) { it.withoutRule(saved) }
                onDismiss()
            }) { Text("Delete") }
            PrimaryButton(onClick = {
                f.value?.let { r -> Store.changeTunnel(t.id) { it.withRule(r, saved) } }
                onDismiss()
            }, enabled = f.value != null, modifier = Modifier.weight(1f)) { Text("Save") }
        }
    }
}

private const val SHOWN_SITES = 12

private class End(val title: String, val text: String)

/** Where it starts and where it ends. */
@Composable
private fun Ends(from: End, to: End) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    val box = @Composable { e: End, m: Modifier ->
        Column(m.background(Fill.active, RoundedCornerShape(Ds.radiusM)).padding(horizontal = 8.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(e.title, fontSize = Ds.textName, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(e.text, fontFamily = Mono, fontSize = Ds.textMono, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    box(from, Modifier.weight(1f))
    Icon(TnIcons.ChevronDown, "leads to", Modifier.size(18.dp).rotate(-90f), tint = MaterialTheme.colorScheme.primary)
    box(to, Modifier.weight(1f))
}

@Composable
internal fun Choice(title: String, text: String, on: Boolean, onClick: () -> Unit) = Box(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) { Option(title, text, on, onClick = onClick) }

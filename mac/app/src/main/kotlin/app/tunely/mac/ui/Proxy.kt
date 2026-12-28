package app.tunely.mac.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tunely.data.Kind
import app.tunely.data.PortTunnel
import app.tunely.data.Profile
import app.tunely.data.ProxyPorts
import app.tunely.data.Store
import app.tunely.data.Used
import app.tunely.data.Vault
import app.tunely.mac.Os
import app.tunely.service.Phase
import app.tunely.service.TunnelHub
import app.tunely.service.TunnelStatus
import app.tunely.ssh.formatBytes
import app.tunely.ui.DayBars
import app.tunely.ui.Palette
import app.tunely.ui.PortForm
import app.tunely.ui.PortMood
import app.tunely.ui.PortState
import app.tunely.ui.ProxyUser
import app.tunely.ui.Speed
import app.tunely.ui.SpeedGraph
import app.tunely.ui.TnIcons
import app.tunely.ui.Traffic
import app.tunely.ui.devices
import app.tunely.ui.endsOf
import app.tunely.ui.isProxy
import app.tunely.ui.line
import app.tunely.ui.portState
import app.tunely.ui.ProxyPart
import app.tunely.ui.proxyLine
import app.tunely.ui.proxyLive
import app.tunely.ui.proxyOn
import app.tunely.ui.proxyUserName
import app.tunely.ui.proxyUsers
import app.tunely.ui.scaleFor
import app.tunely.ui.titleOf
import app.tunely.ui.tunnelTraffic
import app.tunely.vpn.ProxyDoors
import app.tunely.vpn.ProxyUse
import app.tunely.vpn.SharedProxy
import java.time.LocalDate

@Composable
internal fun portColor(mood: PortMood): Color = when (mood) {
    PortMood.OFF -> Status.Off
    PortMood.BUSY -> Status.Warn
    PortMood.UP -> Status.Good
    PortMood.BAD -> Status.Bad
}

/** The proxies and ports of this Mac, what other devices may use of them, and what is open on servers. */
@Composable
fun ProxyPage(actions: Actions) {
    val vault by Store.vault.collectAsState()
    val statuses by TunnelHub.status.collectAsState()
    val shared by SharedProxy.state.collectAsState()
    val now by rememberNow()
    val (there, here) = vault.tunnels.partition { it.reverse }
    fun new(reverse: Boolean) = actions.open(Over.Port(PortForm.new(vault, reverse)))
    val users by ProxyUse.users.collectAsState()
    val part = actions.proxyPart
    PageFrame("Proxy", proxyLine(vault, statuses, shared, "local network", proxyLive(users), Os.DEVICE).ifEmpty { "Ports, reverse tunnels and the local network" }, actions = {
        if (part == ProxyPart.TUNNELS) MenuOf({
            if (vault.profiles.none { it.isSsh }) listOf(MenuChoice("Add an SSH server first", "Reverse tunnels and ports go through one", TnIcons.Servers) { actions.edit(Profile(kind = Kind.SSH)) })
            else listOf(
                MenuChoice("Reverse tunnel", "A port or a proxy on a server that leads here", TnIcons.Proxy) { new(true) },
                MenuChoice("Port on this ${Os.DEVICE}", "Leads to what a server can reach", TnIcons.Laptop) { new(false) },
            )
        }) { open -> Action("Add", strong = true, icon = TnIcons.Plus, onClick = open) }
    }) {
        Choice(ProxyPart.entries.map { it to it.title }, part) { actions.proxyPart = it }
        if (part == ProxyPart.PROXY) {
            ProxyTraffic(vault.proxyOn, now, actions)
            Caption("On this ${Os.DEVICE} and its local network")
            Rows({ MainRow(vault, statuses, actions) }, *shareRows(vault, shared, actions).toTypedArray())
            return@PageFrame
        }
        Caption("On your servers (reverse tunnels)")
        if (there.isEmpty()) Panel {
            Note("Opens a port or a proxy on an SSH server that leads back to this ${Os.DEVICE}. So you can reach the ${Os.DEVICE}, or its network, from anywhere.")
            Row { Action("Add a reverse tunnel") { new(true) } }
        } else {
            Rows(*there.map { t -> @Composable { TunnelRow(t, vault, statuses, now, actions) } }.toTypedArray())
            Note("These stay up without the VPN, while Tunely is open. It can open when you log in: see Settings.")
        }
        if (here.isNotEmpty()) {
            Caption("Ports on this ${Os.DEVICE}")
            Rows(*here.map { t -> @Composable { TunnelRow(t, vault, statuses, now, actions) } }.toTypedArray())
        }
    }
}

/** How much goes through the proxy now, and who uses it today. Without the VPN, only what there was. */
@Composable
private fun ProxyTraffic(on: Boolean, now: Long, actions: Actions) {
    val used by ProxyUse.users.collectAsState()
    val history by ProxyUse.history.collectAsState()
    val users = proxyUsers(used, history, LocalDate.now().toEpochDay(), Os.DEVICE)
    if (!on && users.isEmpty()) return
    Caption("Traffic of the proxy")
    if (on) LivePanel(Traffic.of(Traffic.PROXY), users.fold(Used()) { sum, u -> sum + u.today })
    if (users.isEmpty()) Note("Nothing has used the proxy today.")
    else Rows(*users.map { u -> @Composable { UserRow(u, now) { actions.open(Over.ProxyUser(u.id)) } } }.toTypedArray())
}

/** The speed now, or at the moment under the mouse, over the last minute. */
@Composable
private fun LivePanel(speeds: List<Speed>, today: Used) {
    val down = MaterialTheme.colorScheme.secondary
    var picked by remember { mutableStateOf<Int?>(null) }
    val s = speeds.getOrNull(speeds.lastIndex - (picked ?: 0)) ?: Speed(0, 0)
    Panel {
        Row {
            SpeedFigure("Download", formatBytes(s.down) + "/s", down, Modifier.weight(1f))
            SpeedFigure("Upload", formatBytes(s.up) + "/s", Palette.Upload, Modifier.weight(1f))
            SpeedFigure("Today", formatBytes(today.total), null, Modifier.weight(1f))
        }
        SpeedGraph(speeds, down, Palette.Upload, hairline, picked, Modifier.fillMaxWidth().height(96.dp)) { picked = it }
        Row {
            Box(Modifier.weight(1f)) { Note(picked?.let { if (it == 0) "Now" else "$it s ago" } ?: "Last minute") }
            Note("Up to ${formatBytes(scaleFor(speeds.maxOfOrNull { maxOf(it.up, it.down) } ?: 0))}/s")
        }
    }
}

@Composable
private fun SpeedFigure(label: String, value: String, color: Color?, modifier: Modifier) = Column(modifier) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (color != null) Dot(color, 7.dp)
        Note(label, lines = 1)
    }
    Text(value, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium, maxLines = 1)
}

@Composable
private fun UserRow(u: ProxyUser, now: Long, onClick: () -> Unit) {
    val speed = Traffic.lately(Traffic.user(u.id))
    PortRow(if (u.here) TnIcons.Laptop else TnIcons.Wifi, u.open > 0, u.name, "", AnnotatedString(u.line(ago(now - u.last))), null, onClick) {
        Column(horizontalAlignment = Alignment.End) {
            Text(if (speed > 0) "${formatBytes(speed)}/s" else "Idle", fontWeight = FontWeight.Medium, color = if (speed > 0) MaterialTheme.colorScheme.onSurface else muted)
            Note("${formatBytes(u.today.total)} today", lines = 1)
        }
        Icon(TnIcons.ChevronDown, null, Modifier.size(16.dp).rotate(-90f), tint = muted)
    }
}

/** What one user of the proxy uses, now and in the last days, and what it connects to. */
@Composable
internal fun ProxyUserPage(id: String, actions: Actions) {
    val used by ProxyUse.users.collectAsState()
    val history by ProxyUse.history.collectAsState()
    val now by rememberNow()
    val today = LocalDate.now().toEpochDay()
    val user = proxyUsers(used, history, today, Os.DEVICE).firstOrNull { it.id == id }
    val daily = history.daily(7, today, id)
    val sites = remember(id, now) { ProxyUse.sites(id) }
    var picked by remember { mutableStateOf<Int?>(null) }
    PageFrame(proxyUserName(id, Os.DEVICE), user?.line(ago(now - user.last)).orEmpty(), onBack = actions::back) {
        LivePanel(Traffic.of(Traffic.user(id)), daily.last())
        Panel {
            fun date(i: Int) = if (i == daily.lastIndex) "Today" else LocalDate.ofEpochDay(today - (daily.lastIndex - i)).format(dayFormat)
            val shown = picked?.let { daily[it] } ?: daily.fold(Used(), Used::plus)
            Row {
                Box(Modifier.weight(1f)) { Note(picked?.let(::date) ?: "Last 7 days") }
                Note("↓ ${formatBytes(shown.down)}  ↑ ${formatBytes(shown.up)}")
            }
            DayBars(daily.map { it.total }, picked, accent, 56.dp, describe = { "${date(it)}: ${formatBytes(daily[it].total)}" }) { picked = if (picked == it) null else it }
        }
        Caption("What it connects to")
        if (sites.isEmpty()) Note("Nothing since Tunely started.")
        else Rows(*sites.map { s ->
            @Composable {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Dot(if (s.open > 0) Status.Good else Status.Off, 7.dp)
                    Text(s.name, Modifier.weight(1f), fontFamily = Mono, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Note(if (s.open > 0) "Open now" else ago(now - s.at), lines = 1)
                    Box(Modifier.width(170.dp), contentAlignment = Alignment.CenterEnd) { Note("↓ ${formatBytes(s.used.down)}  ↑ ${formatBytes(s.used.up)}", lines = 1) }
                }
            }
        }.toTypedArray())
        Note("The last 100 sites since Tunely started. They are not saved.")
    }
}

/** A mark, up to three lines, and something at the end. */
@Composable
private fun PortRow(icon: ImageVector, lit: Boolean, title: String, tag: String, where: AnnotatedString, state: PortState?, onClick: (() -> Unit)?, end: @Composable () -> Unit) = Row(
    Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
) {
    Row(
        (if (onClick == null) Modifier else Modifier.clickable(null, null, role = Role.Button, onClick = onClick)).weight(1f),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        WayIcon(icon, if (lit) accent else muted, 32.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(title, Modifier.weight(1f, fill = false), fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (tag.isNotEmpty()) Tag(tag)
            }
            Text(where, fontSize = 12.sp, lineHeight = 16.5.sp, color = muted)
            if (state != null) Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Box(Modifier.height(16.dp), contentAlignment = Alignment.Center) { Dot(portColor(state.mood), 7.dp) }
                Note(state.text, if (state.mood == PortMood.OFF) muted else portColor(state.mood), lines = 3)
            }
        }
    }
    end()
}

@Composable
private fun MainRow(vault: Vault, statuses: Map<String, TunnelStatus>, actions: Actions) {
    val taken by ProxyDoors.taken.collectAsState()
    val ports = vault.proxyPorts
    val top = vault.vpnEntry?.let { Store.profile(it.id) }
    val state = when {
        ports.socks in taken || ports.http in taken -> PortState("Another program has its port. Choose another one", PortMood.BAD)
        top == null -> PortState("Off until the VPN is connected", PortMood.OFF)
        // The connection has a port of its own instead.
        top.proxyPort > 0 -> PortState("${top.displayName} is at port ${top.proxyPort} instead", PortMood.UP)
        statuses[top.id]?.phase == Phase.CONNECTED -> PortState("Leads to the VPN, ${top.displayName}", PortMood.UP)
        else -> PortState("Waiting for ${top.displayName}", PortMood.BUSY)
    }
    PortRow(
        TnIcons.Laptop, top != null, "Main proxy", "",
        buildAnnotatedString {
            withStyle(SpanStyle(fontFamily = Mono, fontSize = 11.5.sp)) { append("127.0.0.1:${ports.socks}") }
            append(" SOCKS5 · ")
            withStyle(SpanStyle(fontFamily = Mono, fontSize = 11.5.sp)) { append(":${ports.http}") }
            append(" HTTP")
        },
        state, { actions.open(Over.MainProxy) },
    ) { Icon(TnIcons.ChevronDown, null, Modifier.size(16.dp).rotate(-90f), tint = muted) }
}

@Composable
private fun TunnelRow(t: PortTunnel, vault: Vault, statuses: Map<String, TunnelStatus>, now: Long, actions: Actions) {
    val (from, to) = vault.endsOf(t, Os.DEVICE)
    PortRow(
        if (t.reverse) TnIcons.Proxy else TnIcons.Servers, t.on, vault.titleOf(t), if (t.forward.isProxy) "Proxy" else "Port",
        buildAnnotatedString {
            withStyle(SpanStyle(fontFamily = Mono, fontSize = 11.5.sp)) { append(from) }
            append(" → $to")
        },
        portState(t, statuses, now, Os.DEVICE).let { if (it.mood == PortMood.UP) it.copy(text = it.text + tunnelTraffic(t.id)) else it }, { actions.open(Over.Port(t)) },
    ) { Switch(t.on) { on -> actions.save { Store.setTunnelOn(t.id, on) } } }
}

/** The main proxy for devices on the local network: whether they may use it, and where they find it. */
private fun shareRows(vault: Vault, shared: SharedProxy.State, actions: Actions): List<@Composable () -> Unit> {
    val on = vault.shareProxy
    val at = shared.addresses.firstOrNull()
    val ready = vault.vpnEntry != null && at != null
    return listOfNotNull<@Composable () -> Unit>(
        {
            PortRow(TnIcons.Wifi, on, "Devices on the local network", "", AnnotatedString("Phones, TVs and consoles near this ${Os.DEVICE} can use the VPN through this proxy. It has no password, so everyone on the network can."), null, null) {
                Switch(on) { actions.save { Store.setShareProxy(it) } }
            }
        },
        if (on) ({
            when {
                vault.vpnEntry == null -> Note("They get through once the VPN is connected.")
                at == null -> Note("This ${Os.DEVICE} is on no local network now.")
                else -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Note("Enter this in the device's Wi-Fi settings, as proxy")
                        SelectionContainer { Text("$at : ${vault.proxyPorts.http}", fontFamily = Mono, fontSize = 16.sp, fontWeight = FontWeight.Medium) }
                        Note("Programs that ask for SOCKS5: port ${vault.proxyPorts.socks}" + if (shared.addresses.size > 1) "  ·  On other networks: ${shared.addresses.drop(1).joinToString(", ")}" else "")
                        if (shared.taken.isNotEmpty()) Note("Port ${shared.taken.sorted().joinToString(" and ")} is in use there. Choose others for the main proxy.", Status.Bad)
                    }
                    IconAction(TnIcons.Copy, "Copy the address", accent) { actions.copy("$at:${vault.proxyPorts.http}") }
                }
            }
        }) else null,
        if (on && ready) ({
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Dot(if (shared.devices > 0) Status.Good else Status.Off, 7.dp)
                Note(
                    if (shared.devices == 0) "No device uses it yet. If they can't reach it, allow Tunely in the firewall of ${Os.THE_DEVICE}." else if (shared.devices == 1) "1 device uses it." else "${devices(shared.devices)} use it.",
                )
            }
        }) else null,
    )
}

/** The ports that lead to the VPN's connection, whichever that is; see [ProxyDoors]. */
@Composable
internal fun MainProxyPage(actions: Actions) {
    val vault by Store.vault.collectAsState()
    val taken by ProxyDoors.taken.collectAsState()
    var socks by remember(vault.proxyPorts) { mutableStateOf("${vault.proxyPorts.socks}") }
    var http by remember(vault.proxyPorts) { mutableStateOf("${vault.proxyPorts.http}") }
    val ports = ProxyPorts(socks.toIntOrNull() ?: 0, http.toIntOrNull() ?: 0)
    // One of the user's own ports may be there already.
    val problem = ports.problem ?: vault.tunnels.firstOrNull { !it.reverse && (it.forward.bindPort == ports.socks || it.forward.bindPort == ports.http) }?.let { "${vault.titleOf(it)} already uses port ${it.forward.bindPort}" }
    PageFrame("Main proxy", onBack = actions::back, actions = {
        if (problem == null && ports != vault.proxyPorts) Action("Save", strong = true) {
            actions.save { Store.setProxyPorts(ports) }
            actions.back()
        }
    }) {
        Panel {
            Note(
                "While the VPN is connected, programs that you point at these ports of 127.0.0.1 use it, also with the firewall off. " +
                    "A connection with a port of its own is reached there instead. Apps that the firewall blocks are refused.",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PortField("SOCKS5 port", socks, Modifier.weight(1f)) { socks = it }
                PortField("HTTP port", http, Modifier.weight(1f)) { http = it }
            }
            if (problem != null) Note(problem, Status.Bad)
            if (taken.isNotEmpty()) Note("Another program has port ${taken.sorted().joinToString(" and ")}, so Tunely can't use it. Choose another one.", Status.Bad)
        }
    }
}

@Composable
private fun PortField(label: String, text: String, modifier: Modifier, hint: String = "", onChange: (String) -> Unit) =
    Field(label, text, { onChange(it.filter(Char::isDigit).take(5)) }, modifier, hint = hint)

/** A port or a reverse tunnel, to make or to change. */
@Composable
internal fun PortPage(first: PortTunnel, actions: Actions) {
    val vault by Store.vault.collectAsState()
    val f = remember(first.id) { PortForm(vault.tunnels.firstOrNull { it.id == first.id } ?: first, Os.DEVICE) }
    val saved = vault.tunnels.any { it.id == first.id }
    var error by remember { mutableStateOf<String?>(null) }
    val server = vault.profiles.firstOrNull { it.id == f.server }
    val name = server?.displayName ?: "Server"
    val here = "This ${Os.DEVICE}"

    PageFrame(if (saved) vault.titleOf(first) else if (f.reverse) "New reverse tunnel" else "New port on this ${Os.DEVICE}", if (saved) "Edit" else "", onBack = actions::back, actions = {
        if (saved) Action("Delete", color = Status.Bad) {
            actions.confirm("Delete this ${if (f.reverse) "reverse tunnel" else "port"}?", "It closes, and its settings are removed. The server stays in your list.", "Delete") {
                actions.save { Store.deleteTunnel(first.id) }
                actions.back()
            }
        }
        Action("Save", strong = true) {
            error = f.problem(vault)
            if (error == null) {
                // It may have been turned on or off meanwhile.
                val now = vault.tunnels.firstOrNull { it.id == first.id }
                actions.save { Store.putTunnel(f.value.let { if (now == null) it else it.copy(on = now.on) }) }
                actions.back()
            }
        }
    }) {
        error?.let { Banner(it, Status.Bad) }
        Panel {
            val port = "port ${f.port.ifBlank { "…" }}"
            val target = if (f.host.isBlank()) "port ${f.targetPort.ifBlank { "…" }}" else "${f.host.trim()}:${f.targetPort.ifBlank { "…" }}"
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                End(if (f.reverse) name else here, port, Modifier.weight(1f))
                Icon(TnIcons.ChevronDown, "leads to", Modifier.size(18.dp).rotate(-90f), tint = accent)
                val m = Modifier.weight(1f)
                when {
                    f.reverse && f.proxy && f.exitsAtVpn -> End("The VPN", "of this ${Os.DEVICE}", m)
                    f.proxy -> End(if (f.reverse) here else name, "its internet", m)
                    f.reverse -> End(if (f.host.isBlank()) here else "Near this ${Os.DEVICE}", target, m)
                    else -> End(if (f.host.isBlank()) name else "Behind $name", target, m)
                }
            }
            Note(f.explain(vault))
        }

        Caption(if (f.reverse) "What opens on the server" else "What opens on this ${Os.DEVICE}")
        Row { Choice(listOf(false to "A port", true to "A proxy"), f.proxy) { f.choose(it) } }
        Panel {
            Setting(if (f.reverse) "Server" else "Goes through", server?.address ?: "One of your SSH servers") {
                MenuOf({ vault.profiles.filter { it.isSsh }.map { p -> MenuChoice(p.displayName, p.address, chosen = p.id == f.server) { f.server = p.id } } }) { open ->
                    Action(server?.displayName ?: "Choose", icon = TnIcons.ChevronDown, onClick = open)
                }
            }
            PortField(if (f.reverse) "Port on the server" else "Port on this ${Os.DEVICE}", f.port, Modifier.fillMaxWidth()) { f.port = it }
            Option(if (f.reverse) "Only the server itself" else "Only this ${Os.DEVICE}", if (f.reverse) "Works on every server" else "For programs on it", !f.open) { f.open = false }
            Option(
                if (f.reverse) "Everyone who can reach the server" else "Other devices on the network too",
                if (f.reverse) "Needs GatewayPorts in the server's sshd" else "With no password", f.open,
            ) { f.open = true }
            f.warning()?.let { Note(it, Status.Warn) }
        }

        if (!f.proxy) {
            Caption("Where it leads")
            Panel {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Field("Address", f.host, { f.host = it }, Modifier.weight(3f), hint = if (f.reverse) here else "The server")
                    PortField("Port", f.targetPort, Modifier.weight(1f)) { f.targetPort = it }
                }
                Note(if (f.reverse) "Leave the address empty for this ${Os.DEVICE}, or enter one that it can reach." else "Leave the address empty for the server, or enter one that the server can reach.")
            }
        } else if (f.reverse) {
            Caption("Where its traffic comes out")
            Row { Choice(listOf(false to "This ${Os.DEVICE}'s internet", true to "The VPN"), f.exitsAtVpn) { f.exitsAtVpn = it } }
            if (f.exitsAtVpn) Note("While the VPN is off, nothing gets through.")
        }

        Caption("How it connects to the server")
        Row { Choice(listOf(false to "Directly", true to "Through the VPN"), f.viaVpn) { f.viaVpn = it } }
        if (f.viaVpn) Note("It is up only while the VPN is connected.")
        Rows(
            { Toggle("Always on", "Reconnects by itself, and starts with Tunely", f.always) { f.always = it } },
            { Field("Name", f.name, { f.name = it }, Modifier.fillMaxWidth(), hint = "Optional") },
        )
    }
}

@Composable
private fun End(title: String, text: String, modifier: Modifier) = Column(
    modifier.background(accent.copy(alpha = 0.09f), RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally,
) {
    Text(title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(text, fontFamily = Mono, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

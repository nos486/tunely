package app.tunely.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tunely.Attention
import app.tunely.data.Profile
import app.tunely.data.Shortcuts
import app.tunely.data.Store
import app.tunely.data.Vault
import app.tunely.geo.AdBlock
import app.tunely.service.IpChecks
import app.tunely.service.Phase
import app.tunely.service.TunnelHub
import app.tunely.service.TunnelStatus
import app.tunely.vpn.AppRouter
import app.tunely.vpn.ProxyUse
import app.tunely.vpn.SharedProxy

/**
 * At the top of the home page, in one card: the firewall and the VPN, each with a button of its own, then
 * the small buttons, the connection of the VPN, and the proxy. [p] is that connection, or null when there is none yet.
 */
@Composable
fun HomeHeader(
    p: Profile?,
    vault: Vault,
    statuses: Map<String, TunnelStatus>,
    state: StateView,
    now: Long,
    onChoose: () -> Unit,
    onAdd: () -> Unit,
    /** Opens what a small button is about; see [app.tunely.data.Shortcuts]. */
    onShortcut: (String) -> Unit,
    onProxy: () -> Unit,
    onVpn: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val connected = vault.chain.isNotEmpty()
    val broken = firewallProblem(vault) != null
    Panel(padding = PaddingValues(0.dp), spacing = 0.dp) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(horizontal = 6.dp, vertical = 6.dp)) {
            SwitchTile(
                "Firewall", TnIcons.Shield, if (broken) Mood.BAD else if (vault.on) Mood.ON else Mood.OFF, if (broken) StatusColors.Bad else StatusColors.Good,
                if (broken) "Not working" else if (vault.on) "On" else "Off", "", if (vault.on) "Turn the firewall off" else "Turn the firewall on", Modifier.weight(1f),
            ) { Store.setFirewall(!vault.on) }
            Box(Modifier.padding(vertical = 14.dp).width(1.dp).fillMaxHeight().background(hairline))
            SwitchTile(
                "VPN", TnIcons.Power, state.mood, state.color,
                if (p == null) "No connection yet" else if (state.mood == Mood.OFF) "Off" else state.short,
                if (p != null && state.mood == Mood.ON && state.text.isEmpty()) formatDuration(now - (statuses[p.id]?.since ?: now)) else "",
                if (p == null) "Add a connection" else if (connected) "Disconnect" else "Connect", Modifier.weight(1f), if (p == null) onAdd else onVpn,
            )
        }
        Column(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            val text = when {
                state.text.isNotEmpty() -> state.text
                connected -> ""
                vault.on && vault.appRoutes.vpnOnly.isNotEmpty() -> forSomeApps(vault, statuses)
                vault.sideConnections.isNotEmpty() -> forNetworks(vault, statuses)
                vault.on -> "The firewall works without the VPN too."
                else -> "The firewall works alone or with the VPN. The VPN without it is only a proxy."
            }
            if (text.isNotEmpty()) Text(
                text, color = cs.onSurfaceVariant, textAlign = TextAlign.Center, fontSize = Ds.textMeta, lineHeight = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
            )
            if (state.short == PROXY_ONLY) TonalButton(onClick = { Store.setFirewall(true) }, modifier = Modifier.padding(top = 4.dp)) { Text("Turn the firewall on") }
            if (p != null && state.mood == Mood.ON) ExitLine(p)
            if (vault.chain.size > 1) Way(vault, statuses)
        }
        Line()
        if (vault.shortcuts.any { it != Shortcuts.SHARE }) {
            Buttons(vault, statuses, broken, onShortcut)
            Line()
        }
        if (p != null) HeaderRow({ Badge(p, vault.exitIps[p.id], 28.dp) }, p.displayName, p.address, 0f, "Choose another", onChoose)
        else HeaderRow({ Icon(TnIcons.Servers, null, Modifier.size(20.dp), tint = cs.primary) }, "Add your first connection", "A V2Ray link, an OpenVPN or WireGuard file, or a server to sign in to", -90f, "Go to VPN", onAdd)
        Line()
        val shared by SharedProxy.state.collectAsState()
        val users by ProxyUse.users.collectAsState()
        val live = if (vault.proxyOn) proxyLive(users) else null
        val mood = tunnelsMood(vault, statuses)
        HeaderRow(
            { Icon(TnIcons.Proxy, null, Modifier.size(20.dp), tint = portColor(if (mood == PortMood.OFF && (live != null || shared.devices > 0)) PortMood.UP else mood)) }, "Proxy",
            proxyLine(vault, statuses, shared, "hotspot", live, "phone").ifEmpty { "For apps, the hotspot, and reverse tunnels" }, -90f, "Open the proxy page", onProxy,
        )
    }
}

/** The small buttons. [ShortcutsSheet] is where they are chosen. */
@Composable
private fun Buttons(vault: Vault, statuses: Map<String, TunnelStatus>, broken: Boolean, onOpen: (String) -> Unit) {
    val shared by SharedProxy.state.collectAsState()
    val ads by AdBlock.status.collectAsState()
    val seen by Attention.watched.collectAsState()
    val place = ShortcutPlace(computer = false, wall = if (!vault.on) "Firewall off" else if (broken) "Not working" else null)
    ShortcutRow(
        vault, statuses, shared, ads, place, seen, onTap = ::flipShortcut, onHold = onOpen,
        modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp),
    )
}

/** Chooses the small buttons on the home page. */
@Composable
internal fun ShortcutsSheet(vault: Vault, onDismiss: () -> Unit) {
    val statuses by TunnelHub.status.collectAsState()
    val shared by SharedProxy.state.collectAsState()
    val ads by AdBlock.status.collectAsState()
    val place = ShortcutPlace(computer = false, wall = null)
    MenuSheet("Buttons on Home", onDismiss) {
        Muted("Choose up to ${Shortcuts.MAX}. On Home, hold a button to open its settings.", Modifier.padding(start = 2.dp))
        val all = Shortcuts.all(vault).mapNotNull { k -> shortcutView(k, vault, statuses, shared, ads, place)?.let { k to it } }
        val chosen = vault.shortcuts.filter { k -> all.any { it.first == k } }
        Rows(all.map { (k, v) ->
            @Composable {
                val on = k in chosen
                val free = on || chosen.size < Shortcuts.MAX
                ListRow(
                    v.title, aboutShortcut(k, "phone"),
                    Modifier.toggleable(on, enabled = free, role = Role.Switch) { Store.setShortcuts(if (it) chosen + k else chosen - k) }.alpha(if (free) 1f else 0.4f).padding(horizontal = 14.dp, vertical = 9.dp),
                    leading = { Icon(v.icon, null, Modifier.size(20.dp), tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) },
                    trailing = { CheckMark(on) },
                )
            }
        })
    }
}

/** While the VPN is off: the connections that are on only for the networks behind them. */
private fun forNetworks(vault: Vault, statuses: Map<String, TunnelStatus>): String {
    val (up, waiting) = vault.sideConnections.partition { statuses[it]?.phase == Phase.CONNECTED }
    fun names(ids: List<String>) = ids.mapNotNull { id -> vault.profiles.firstOrNull { it.id == id }?.displayName }.joinToString(", ")
    return if (up.isEmpty()) "Connecting ${names(waiting)}, only for the networks behind it…" else "${names(up)}: on, only for the networks behind it."
}

/** While the VPN is off: that it still is there for the apps that may use nothing else. */
private fun forSomeApps(vault: Vault, statuses: Map<String, TunnelStatus>): String {
    val n = vault.appRoutes.vpnOnly.size
    val apps = if (n == 1) "1 app" else "$n apps"
    val runs = AppRouter.beside(vault).filter { it !in vault.tunnelConnections && it !in vault.sideConnections || vault.alone.any { e -> e.id == it } }
    return when {
        runs.isEmpty() -> "$apps may only use the VPN, and there is no connection for that yet."
        runs.all { statuses[it]?.phase == Phase.CONNECTED } -> "The VPN is off, but $apps still ${if (n == 1) "goes" else "go"} through it."
        else -> "The VPN is off. Connecting for the $apps that may only use the VPN…"
    }
}

/** One of the two buttons, with what it is for and how that is doing. [does] is what a tap does. */
@Composable
private fun SwitchTile(title: String, icon: ImageVector, mood: Mood, color: Color, state: String, more: String, does: String, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier.clip(RoundedCornerShape(Ds.radiusM)).semantics { contentDescription = does }.clickable(role = Role.Button, onClick = onClick).padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PowerRing(mood, color, icon)
        Text(title, Modifier.padding(top = 4.dp), fontWeight = FontWeight.SemiBold, fontSize = Ds.textName)
        Text(
            if (more.isEmpty()) state else "$state · $more", fontSize = Ds.textMeta, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
            color = if (mood == Mood.OFF) cs.onSurfaceVariant else color,
        )
    }
}

@Composable
internal fun PowerRing(mood: Mood, color: Color, icon: ImageVector, size: Dp = 72.dp) {
    // Only while there is something to wait for: it draws the ring again all the time.
    val turn = if (mood == Mood.BUSY) rememberInfiniteTransition(label = "turn").animateFloat(0f, 360f, infiniteRepeatable(tween(1_400, easing = LinearEasing)), label = "turn") else null
    val off = MaterialTheme.colorScheme.onSurfaceVariant
    val ink by animateColorAsState(if (mood == Mood.OFF) off else color, tween(400), label = "ink")
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    val face = MaterialTheme.colorScheme.surfaceContainerHigh
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val size = this.size
            val w = 3.5.dp.toPx() * (size.width / 72.dp.toPx()).coerceAtMost(1.7f)
            val at = Offset(w * 2, w * 2)
            val box = Size(size.width - w * 4, size.height - w * 4)
            if (mood != Mood.OFF) drawCircle(Brush.radialGradient(0.72f to ink.copy(alpha = 0.28f), 1f to Color.Transparent), size.width / 2)
            drawCircle(face, box.width / 2)
            drawCircle(ink.copy(alpha = if (mood == Mood.OFF) 0.03f else 0.10f), box.width / 2)
            drawArc(track, 0f, 360f, false, at, box, style = Stroke(w))
            when (mood) {
                Mood.OFF -> {}
                Mood.BUSY -> drawArc(ink, turn?.value ?: 0f, 90f, false, at, box, style = Stroke(w, cap = StrokeCap.Round))
                else -> drawArc(ink, 0f, 360f, false, at, box, style = Stroke(w))
            }
        }
        Icon(icon, null, Modifier.size(size * 0.36f), tint = ink)
    }
}

/** A line of the card that leads somewhere. [turn] is how far its arrow is turned from pointing down. */
@Composable
internal fun HeaderRow(leading: @Composable () -> Unit, title: String, text: String, turn: Float, does: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = does, onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) { leading() }
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium, fontSize = Ds.textName, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Muted(text, lines = 2)
        }
        Icon(TnIcons.ChevronDown, null, Modifier.size(18.dp).rotate(turn), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Where the traffic comes out. A tap looks again. */
@Composable
internal fun ExitLine(p: Profile) {
    val vault by Store.vault.collectAsState()
    val checking by IpChecks.checking.collectAsState()
    val errors by IpChecks.errors.collectAsState()
    val ip = vault.exitIps[p.id]
    val error = errors[p.id]
    Row(
        Modifier.clip(CircleShape).clickable(role = Role.Button, onClickLabel = "Check the address again") { IpChecks.runFor(listOf(p)) }
            .heightIn(min = 28.dp).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        when {
            p.id in checking -> Muted("Checking the address…")
            ip != null -> {
                if (ip.flag.isNotEmpty()) Text(ip.flag, fontSize = Ds.textName)
                Text(ip.ip, fontFamily = Mono, fontSize = Ds.textMono, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (ip.countryName.isNotEmpty()) Muted(ip.countryName, lines = 1)
            }
            error != null -> Muted("Address not found: $error", color = StatusColors.Bad, lines = 1)
            else -> Muted("Check the address")
        }
    }
}

/** This phone, each connection on the way, and the internet. */
@Composable
private fun Way(vault: Vault, statuses: Map<String, TunnelStatus>) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.padding(top = 4.dp).horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Icon(TnIcons.Phone, "This phone", Modifier.size(18.dp), tint = muted)
        vault.chain.forEach { e ->
            val good = statuses[e.id]?.phase == Phase.CONNECTED
            Joint(good)
            Tag(vault.profiles.firstOrNull { it.id == e.id }?.displayName.orEmpty(), if (good) Tone.Good else Tone.Warn)
        }
        Joint(vault.chain.all { statuses[it.id]?.phase == Phase.CONNECTED })
        Icon(TnIcons.Globe, "Internet", Modifier.size(18.dp), tint = muted)
    }
}

@Composable
private fun Joint(good: Boolean) {
    val color = if (good) StatusColors.Good else MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(Modifier.size(width = 18.dp, height = 8.dp)) {
        val r = 1.2.dp.toPx()
        var x = r
        while (x < size.width) {
            drawCircle(color.copy(alpha = 0.7f), r, Offset(x, size.height / 2))
            x += 5.dp.toPx()
        }
    }
}

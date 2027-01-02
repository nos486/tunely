package app.tunely.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tunely.data.Bridge
import app.tunely.data.NetPin
import app.tunely.data.PortTunnel
import app.tunely.data.Store
import app.tunely.data.Vault
import app.tunely.service.TunnelHub
import app.tunely.service.TunnelService
import app.tunely.service.TunnelStatus
import app.tunely.ssh.formatBytes
import app.tunely.vpn.ProxyUse

private const val DEVICE = "phone"

/** Where the pages of bridges lead. */
class BridgeLinks(val onNew: () -> Unit, val onLink: (String) -> Unit, val onUser: (String) -> Unit, val onAddServer: () -> Unit)

/** The bridges on a page of their own, for Simple, which has no Proxy page. */
@Composable
fun BridgesScreen(onBack: () -> Unit, links: BridgeLinks) = Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    topBar = { BackTopBar("Bridge", onBack) { AddBridge(links) } },
) { pad ->
    Column(Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = Ds.screen), verticalArrangement = Arrangement.spacedBy(Ds.gapM)) { BridgePart(links) }
}

@Composable
internal fun AddBridge(links: BridgeLinks) = PrimaryButton(onClick = links.onNew) {
    Icon(TnIcons.Plus, null, Modifier.padding(end = 6.dp).size(16.dp))
    Text("Add")
}

/** The bridges that were made here, and those of others that this phone gives internet to. */
@Composable
internal fun BridgePart(links: BridgeLinks) {
    val vault by Store.vault.collectAsState()
    val statuses by TunnelHub.status.collectAsState()
    val now = rememberNow()
    var importing by remember { mutableStateOf(false) }
    if (vault.bridges.isEmpty() && vault.helping.isEmpty()) Panel {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(TnIcons.Bridge, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
            Text("Go online through another phone", fontWeight = FontWeight.Medium, fontSize = Ds.textName)
        }
        Muted(BRIDGE_WHAT)
        Muted("You make it here once and send the other person a link. They open it, and that is all.")
        Row(horizontalArrangement = Arrangement.spacedBy(Ds.gapM)) {
            PrimaryButton(onClick = links.onNew) { Text("Make a bridge") }
            TonalButton(onClick = { importing = true }) { Text("I got a link") }
        }
    }
    vault.bridges.forEach { b -> BridgeCards(b, vault, statuses, now, links) }
    if (vault.helping.isNotEmpty()) Caption("This phone gives internet", Modifier.padding(start = 4.dp, top = 8.dp))
    vault.helping.forEach { t -> GiveCard(t, vault, statuses, now, big = false) }
    Spacer(Modifier.height(20.dp))
    if (importing) ImportSheet { importing = false }
    BridgeTrouble()
}

/** One that was made here: the way, its switch, and what can be done with it. */
@Composable
private fun BridgeCards(b: Bridge, vault: Vault, statuses: Map<String, TunnelStatus>, now: Long, links: BridgeLinks) {
    val ctx = LocalContext.current
    val run = rememberRun()
    val desk by BridgeDesk.state.collectAsState()
    val busy = desk as? BridgeDesk.State.Busy
    var cutting by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val view = bridgeView(b, statuses, vault.chain.any { it.id == b.id }, now)
    Caption(b.name, Modifier.padding(start = 4.dp, top = 4.dp))
    Rows(listOfNotNull<@Composable () -> Unit>(
        {
            Steps(
                listOf(TnIcons.Phone to "This phone", TnIcons.Servers to vault.middleOf(b), TnIcons.Phone to "Other phone", TnIcons.Globe to vault.bridgeExitName(b)),
                if (view.on) view.reach else 0, view.use.mood == PortMood.UP,
            )
        },
        {
            PortRow(
                TnIcons.Power, view.on, "Use this bridge", "", AnnotatedString(if (view.reach == 1) "Apps wait. Nothing goes out another way" else "It is in your VPN list too"),
                view.use, null,
            ) {
                Toggle(view.on, { on ->
                    if (on) {
                        // It may have been deleted from the list of VPNs.
                        if (Store.profile(b.id) == null) Store.putBridge(b)
                        run(Store.vault.value.planWith(b.id))
                    } else TunnelService.send(ctx, TunnelService.ACTION_STOP_ALL)
                }, Modifier.semantics { contentDescription = "Use this bridge" })
            }
        },
        view.other?.let { o -> { PortRow(TnIcons.Phone, view.reach > 1, "Other phone", "", AnnotatedString(if (view.reach > 1) "It gives you internet" else "It is not connected to the server"), o, null) {} } },
    ))
    if (view.hint.isNotEmpty()) Muted(view.hint, Modifier.padding(horizontal = 4.dp))
    Rows(listOf<@Composable () -> Unit>(
        { Lead(TnIcons.Export, "Link for the other phone", "QR or link, to give internet") { links.onLink(b.id) } },
        { Lead(TnIcons.Plus, "Link for one more user", "Another device can use the bridge") { if (Store.profile(b.id) == null) Store.putBridge(b); links.onUser(b.id) } },
        { Lead(TnIcons.Block, "Cut off and make a new link", "The old links stop working", bad = true) { cutting = true } },
        { Lead(TnIcons.Trash, "Delete this bridge", "Its keys are taken off the server too", bad = true) { deleting = true } },
    ))
    if (busy != null) Muted("${busy.text}…", Modifier.padding(horizontal = 4.dp))

    if (cutting) Sure(
        "Cut off ${b.name}?",
        "The other phone and every other user lose it at once, and you get a new link to send." +
            if (b.exit.isEmpty()) "" else " ${vault.bridgeExitName(b)} was in the old link with its login. If the link got into wrong hands, change that login where you got the VPN.",
        "Cut off", { cutting = false },
    ) { BridgeDesk.renew(b) }
    if (deleting) Sure("Delete ${b.name}?", "The other phone stops giving internet, and the links stop working.", "Delete", { deleting = false }) { BridgeDesk.delete(b) }
}

@Composable
internal fun Sure(title: String, text: String, button: String, onDismiss: () -> Unit, act: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss, properties = SafeDialog,
    title = { Text(title) }, text = { Text(text) },
    confirmButton = { GhostButton(onClick = { onDismiss(); act() }) { Text(button, color = StatusColors.Bad) } },
    dismissButton = { GhostButton(onClick = onDismiss) { Text("Cancel") } },
)

/** Says what went wrong on the server, and lets a bridge be deleted whose server is gone. */
@Composable
private fun BridgeTrouble() {
    val desk by BridgeDesk.state.collectAsState()
    val failed = desk as? BridgeDesk.State.Failed ?: return
    AlertDialog(
        onDismissRequest = BridgeDesk::seen, properties = SafeDialog,
        title = { Text(if (failed.gone) "The keys are still on the server" else "Nothing was changed") },
        text = { Text(failed.text + if (failed.gone) "\n\nYou can delete the bridge here only. Its links then go on working for whoever has them, as long as the keys are on the server." else "") },
        confirmButton = { GhostButton(onClick = BridgeDesk::seen) { Text("OK") } },
        dismissButton = if (!failed.gone) null else ({
            GhostButton(onClick = {
                Store.deleteBridge(failed.id)
                BridgeDesk.seen()
            }) { Text("Delete here only", color = StatusColors.Bad) }
        }),
    )
}

@Composable
private fun Lead(icon: ImageVector, title: String, text: String, bad: Boolean = false, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Box(Modifier.size(34.dp).background(if (bad) Fill.bad else Fill.active, RoundedCornerShape(Ds.radiusM)), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(18.dp), tint = if (bad) StatusColors.Bad else MaterialTheme.colorScheme.primary)
    }
    Column(Modifier.weight(1f)) {
        Text(title, fontSize = Ds.textName, fontWeight = FontWeight.Medium, color = if (bad) StatusColors.Bad else Color.Unspecified)
        Muted(text)
    }
    Chevron()
}

/** The places on the way, of which the first [reach] after this phone are there. */
@Composable
private fun Steps(stops: List<Pair<ImageVector, String>>, reach: Int, up: Boolean) {
    val cs = MaterialTheme.colorScheme
    val good = if (up) StatusColors.Good else StatusColors.Warn
    val off = cs.onSurfaceVariant.copy(alpha = 0.5f)
    Box(Modifier.fillMaxWidth().padding(vertical = 14.dp, horizontal = 6.dp)) {
        Canvas(Modifier.fillMaxWidth().height(36.dp)) {
            val each = size.width / stops.size
            val half = 24.dp.toPx()
            for (i in 0 until stops.lastIndex) {
                val there = i < reach
                drawLine(
                    if (there) good else off, Offset(each * (i + 0.5f) + half, size.height / 2), Offset(each * (i + 1.5f) - half, size.height / 2), 2.dp.toPx(),
                    pathEffect = if (there) null else PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
                )
            }
        }
        Row {
            stops.forEachIndexed { i, (icon, name) ->
                val there = i <= reach
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(36.dp).background(if (there) Fill.active else Fill.inset, RoundedCornerShape(Ds.radiusM)), contentAlignment = Alignment.Center) {
                        Icon(icon, null, Modifier.size(18.dp), tint = if (there) cs.primary else off)
                    }
                    Text(name, Modifier.padding(horizontal = 2.dp), fontSize = Ds.textTag, lineHeight = 14.sp, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** The three questions of a new bridge. Its server is set up at once, and tried out. */
@Composable
fun NewBridgeScreen(onBack: () -> Unit, onAddServer: () -> Unit, onMade: (String) -> Unit) {
    val vault by Store.vault.collectAsState()
    val desk by BridgeDesk.state.collectAsState()
    val busy = desk as? BridgeDesk.State.Busy
    // One behind a jump host is not where the other phone could go.
    val servers = vault.sshServers.filter { it.jumpIds.isEmpty() }
    var picked by rememberSaveable { mutableStateOf("") }
    val server = servers.firstOrNull { it.id == picked } ?: servers.firstOrNull()
    var exit by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    val usual = if (vault.bridges.isEmpty()) "My bridge" else "Bridge ${vault.bridges.size + 1}"
    var choosing by remember { mutableStateOf(false) }
    val exits = bridgeExits(vault, server?.id.orEmpty())
    val way = exit.takeIf { e -> exits.any { it.id == e } }.orEmpty()
    LaunchedEffect(Unit) { BridgeDesk.seen() }
    LaunchedEffect(desk) {
        (desk as? BridgeDesk.State.Done)?.let {
            BridgeDesk.seen()
            if (it.id.isNotEmpty()) onMade(it.id)
        }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            BackTopBar("New bridge", onBack) {
                PrimaryButton(onClick = { BridgeDesk.make(server!!, name.trim().ifEmpty { usual }, way) }, enabled = server != null && busy == null) { Text(if (busy == null) "Create" else "Working…") }
            }
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = Ds.screen, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(Ds.gapM),
        ) {
            if (busy != null) Note("${busy.text}, and trying both sides of it. This takes some seconds.", Tone.Accent)
            (desk as? BridgeDesk.State.Failed)?.let { Note(it.text, Tone.Bad) }
            Question(1, "Server in the middle")
            if (server == null) Panel {
                Muted("Any Linux server that you can sign in to with SSH will do.")
                TonalButton(onClick = onAddServer) { Text("Add an SSH server") }
            } else Rows(listOf({ ServerRow(server.address, server) { choosing = true } }))
            Muted("Both phones must reach it. Nothing to install on it.", Modifier.padding(horizontal = 4.dp))

            Question(2, "Internet on the other phone")
            Rows(
                listOf<@Composable () -> Unit>({ Choice("Its own internet", "No VPN on that phone", way.isEmpty()) { exit = "" } }) + exits.map { p ->
                    @Composable { Choice(p.displayName, p.kindLabel() + if (way == p.id) ". Goes into the link, so there is nothing to enter on that phone" else "", way == p.id) { exit = p.id } }
                },
            )

            Question(3, "Name")
            Panel { Field(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("What both phones call it") }, placeholder = { Text(usual) }, singleLine = true) }
            Muted("Sites and apps that use TCP work, which is nearly all. Calls and some games may not.", Modifier.padding(horizontal = 4.dp))
            Spacer(Modifier.height(24.dp))
        }
    }
    if (choosing) ConnectionSheet("Server in the middle", { choosing = false }, servers, chosen = server?.id) {
        choosing = false
        picked = it.id
    }
}

// ---- The phone that gives ----

/** Somebody's bridge on this phone: how it is doing, its switch, and nothing to set up. [big] is Simple's one button. */
@Composable
internal fun GiveCard(t: PortTunnel, vault: Vault, statuses: Map<String, TunnelStatus>, now: Long, big: Boolean) {
    val view = giveView(t, vault, statuses, now, DEVICE)
    val color = portColor(view.mood)
    var leaving by remember { mutableStateOf(false) }
    val login = vault.serverOf(t)
    val used = ProxyUse.tunnelUsed(t.id).total
    val rate = Traffic.lately(Traffic.tunnel(t.id))
    if (big) Panel(padding = PaddingValues(start = 16.dp, end = 16.dp, top = 30.dp, bottom = 24.dp)) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Column(
                Modifier.clip(CircleShape).semantics { contentDescription = if (t.on) "Turn the bridge off" else "Turn the bridge on" }.clickable(role = Role.Button) { Store.setTunnelOn(t.id, !t.on) },
            ) { PowerRing(moodOf(view.mood), color, TnIcons.Power, 168.dp) }
            Text(view.title, Modifier.padding(top = 10.dp), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = if (t.on) color else MaterialTheme.colorScheme.onSurface)
            Text(t.name, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = Ds.textName)
            Text(view.text, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = Ds.textName, textAlign = TextAlign.Center, maxLines = 4)
        }
    }
    Rows(listOfNotNull<@Composable () -> Unit>(
        if (big) null else ({
            PortRow(TnIcons.Bridge, t.on, t.name.ifBlank { "Bridge" }, "", AnnotatedString(view.title), PortState(view.text, view.mood).takeIf { t.on }, null) {
                Toggle(t.on, { Store.setTunnelOn(t.id, it) }, Modifier.semantics { contentDescription = "Give internet by ${t.name}" })
            }
        }),
        {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 11.dp)) {
                listOf("Used since Tunely started" to formatBytes(used), "Now" to "${formatBytes(rate)}/s").forEachIndexed { i, (what, value) ->
                    Column(Modifier.weight(if (i == 0) 1.6f else 1f)) {
                        Muted(what, lines = 1)
                        Text(value, fontSize = Ds.textName, fontWeight = FontWeight.Medium)
                    }
                }
            }
        },
        {
            Box(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                SwitchRow("Only on Wi-Fi", "Saves mobile data", login?.net == NetPin.WIFI) { Store.setBridgeWifi(t, it) }
            }
        },
        {
            Box(Modifier.clickable(role = Role.Button) { leaving = true }.padding(horizontal = 14.dp, vertical = 6.dp)) {
                ListRow("Remove from this phone", "Goes out by: ${vault.givesBy(t, DEVICE)}", trailing = { Chevron() })
            }
        },
    ))
    if (big) Muted("${if (t.on) "Tap the button to turn it off" else "It is off"}. The other person then has no internet through this phone. Your own apps don't use the bridge.", Modifier.padding(horizontal = 4.dp))
    if (leaving) Sure("Remove ${t.name}?", "This phone stops giving internet. To help again, you need the link once more.", "Remove", { leaving = false }) { Store.leaveBridge(t) }
}

private fun moodOf(m: PortMood) = when (m) {
    PortMood.OFF -> Mood.OFF
    PortMood.BUSY -> Mood.BUSY
    PortMood.UP -> Mood.ON
    PortMood.BAD -> Mood.BAD
}

/** What the other phone does, in the sheet that asks for it. */
@Composable
internal fun GiftFacts(exit: String?) = Rows(listOf<Triple<ImageVector, String, String>>(
    Triple(TnIcons.Check, "Everything is set up", "Connects by itself, also after a restart"),
    Triple(TnIcons.Phone, "Your own apps don't change", "They use the internet as before"),
    Triple(TnIcons.Chart, "It uses your data", "About twice what the other person uses"),
    Triple(TnIcons.Globe, if (exit == null) "They appear on the internet as you" else "They go out by $exit", if (exit == null) "Say yes only to someone you trust" else "That VPN is added to your list too. Say yes only to someone you trust"),
).map { (icon, title, text) ->
    @Composable {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Column {
                Text(title, fontSize = Ds.textName, fontWeight = FontWeight.Medium)
                Muted(text)
            }
        }
    }
})

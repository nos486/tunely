package app.tunely.mac.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tunely.data.Bridge
import app.tunely.data.Kind
import app.tunely.data.PortTunnel
import app.tunely.data.Profile
import app.tunely.data.SealedLink
import app.tunely.data.ShareLinks
import app.tunely.data.Store
import app.tunely.data.Vault
import app.tunely.data.missingFor
import app.tunely.mac.Os
import app.tunely.service.TunnelHub
import app.tunely.service.TunnelStatus
import app.tunely.ssh.formatBytes
import app.tunely.ui.BRIDGE_WHAT
import app.tunely.ui.BridgeDesk
import app.tunely.ui.Handover
import app.tunely.ui.Incoming
import app.tunely.ui.Opened
import app.tunely.ui.PortMood
import app.tunely.ui.PortState
import app.tunely.ui.QrPicture
import app.tunely.ui.TnIcons
import app.tunely.ui.Traffic
import app.tunely.ui.added
import app.tunely.ui.bridgeExitName
import app.tunely.ui.bridgeExits
import app.tunely.ui.bridgeView
import app.tunely.ui.endsOf
import app.tunely.ui.giveView
import app.tunely.ui.givesBy
import app.tunely.ui.middleOf
import app.tunely.ui.qrCode
import app.tunely.ui.question
import app.tunely.ui.titleOf
import app.tunely.vpn.ProxyUse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Asks about a link of a bridge, tunnels or rules that is on the clipboard, if there is one. */
internal fun pasteLink(actions: Actions) {
    if (!Incoming.take(clipboard())) actions.say("Copy the link, or the whole message with it, first")
}

/** The bridges that were made here, and those of others that this computer gives internet to. */
@Composable
internal fun BridgePart(actions: Actions) {
    val vault by Store.vault.collectAsState()
    val statuses by TunnelHub.status.collectAsState()
    val now by rememberNow()
    if (vault.bridges.isEmpty() && vault.helping.isEmpty()) Panel {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(TnIcons.Bridge, null, Modifier.size(22.dp), tint = accent)
            Text("Go online through a phone somewhere else", fontWeight = FontWeight.Medium)
        }
        Note(BRIDGE_WHAT.replace("Two phones", "Two devices"))
        Note("You make it here once and send the other person a link. They open it, and that is all.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Action("Make a bridge", strong = true) { actions.open(Over.NewBridge) }
            Action("I got a link", icon = TnIcons.Paste) { pasteLink(actions) }
        }
    }
    vault.bridges.forEach { b -> BridgeCards(b, vault, statuses, now, actions) }
    if (vault.helping.isNotEmpty()) Caption("This ${Os.DEVICE} gives internet")
    vault.helping.forEach { GiveCard(it, vault, statuses, now, actions) }
    BridgeTrouble(actions)
}

@Composable
private fun BridgeCards(b: Bridge, vault: Vault, statuses: Map<String, TunnelStatus>, now: Long, actions: Actions) {
    val desk by BridgeDesk.state.collectAsState()
    val view = bridgeView(b, statuses, b.id in vault.running, now)
    Caption(b.name)
    Rows(*listOfNotNull<@Composable () -> Unit>(
        {
            Steps(
                listOf(TnIcons.Laptop to "This ${Os.DEVICE}", TnIcons.Servers to vault.middleOf(b), TnIcons.Phone to "Other phone", TnIcons.Globe to vault.bridgeExitName(b)),
                if (view.on) view.reach else 0, view.use.mood == PortMood.UP,
            )
        },
        {
            PortRow(TnIcons.Power, view.on, "Use this bridge", "", AnnotatedString(if (view.reach == 1) "Programs wait. Nothing goes out another way" else "It is in your VPN list too"), view.use, null) {
                Switch(view.on) { on ->
                    // It may have been deleted from the list of VPNs.
                    if (Store.profile(b.id) == null) actions.save { Store.putBridge(b) }
                    if (on) Store.profile(b.id)?.let(actions::use) else actions.tunnels.stop(b.id)
                }
            }
        },
        view.other?.let { o -> { PortRow(TnIcons.Phone, view.reach > 1, "Other phone", "", AnnotatedString(if (view.reach > 1) "It gives you internet" else "It is not connected to the server"), o, null) {} } },
    ).toTypedArray())
    if (view.hint.isNotEmpty()) Note(view.hint)
    Rows(
        { Lead(TnIcons.Export, "Link for the other phone", "QR or link, to give internet") { actions.open(Over.BridgeLink(b.id)) } },
        {
            Lead(TnIcons.Plus, "Copy a link for one more user", "Another device can use the bridge") {
                if (Store.profile(b.id) == null) actions.save { Store.putBridge(b) }
                Store.profile(b.id)?.let { actions.copy(ShareLinks.encode(it), "Copied. Whoever has this link can use the bridge") }
            }
        },
        {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) { Note((desk as? BridgeDesk.State.Busy)?.let { it.text + "…" } ?: "If the link got into wrong hands, cut it off.") }
                Action("Cut off and make a new link", color = Status.Bad) {
                    actions.confirm(
                        "Cut off ${b.name}?",
                        "The other phone and every other user lose it at once, and you get a new link to send." +
                            if (b.exit.isEmpty()) "" else " ${vault.bridgeExitName(b)} was in the old link with its login. If the link got into wrong hands, change that login where you got the VPN.",
                        "Cut off",
                    ) { BridgeDesk.renew(b) }
                }
                Action("Delete", color = Status.Bad) { actions.confirm("Delete ${b.name}?", "The other phone stops giving internet, and the links stop working.", "Delete") { BridgeDesk.delete(b) } }
            }
        },
    )
}

/** Says what went wrong on the server, and lets a bridge be deleted whose server is gone. */
@Composable
private fun BridgeTrouble(actions: Actions) {
    val desk by BridgeDesk.state.collectAsState()
    val failed = desk as? BridgeDesk.State.Failed ?: return
    Sheet(if (failed.gone) "The keys are still on the server" else "Nothing was changed", BridgeDesk::seen, {
        if (failed.gone) Action("Delete here only", color = Status.Bad) {
            actions.save { Store.deleteBridge(failed.id) }
            BridgeDesk.seen()
        }
        Action("OK", strong = true, onClick = BridgeDesk::seen)
    }) {
        Text(failed.text)
        if (failed.gone) Note("You can delete the bridge here only. Its links then go on working for whoever has them, as long as the keys are on the server.")
    }
}

/** The places on the way, of which the first [reach] after this computer are there. */
@Composable
private fun Steps(stops: List<Pair<ImageVector, String>>, reach: Int, up: Boolean) {
    val good = if (up) Status.Good else Status.Warn
    val off = muted.copy(alpha = 0.5f)
    val on = accent
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Canvas(Modifier.fillMaxWidth().height(36.dp)) {
            val each = size.width / stops.size
            val half = 26.dp.toPx()
            for (i in 0 until stops.lastIndex) drawLine(
                if (i < reach) good else off, Offset(each * (i + 0.5f) + half, size.height / 2), Offset(each * (i + 1.5f) - half, size.height / 2), 2.dp.toPx(),
                pathEffect = if (i < reach) null else PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
            )
        }
        Row {
            stops.forEachIndexed { i, (icon, name) ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(36.dp).background(if (i <= reach) on.copy(alpha = 0.13f) else inset, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                        Icon(icon, null, Modifier.size(18.dp), tint = if (i <= reach) on else off)
                    }
                    Text(name, fontSize = 11.5.sp, lineHeight = 15.sp, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** The three questions of a new bridge. Its server is set up at once, and tried out. */
@Composable
internal fun NewBridgePage(actions: Actions) {
    val vault by Store.vault.collectAsState()
    val desk by BridgeDesk.state.collectAsState()
    val busy = desk as? BridgeDesk.State.Busy
    // One behind a jump host is not where the other phone could go.
    val servers = vault.sshServers.filter { it.jumpIds.isEmpty() }
    var picked by remember { mutableStateOf("") }
    val server = servers.firstOrNull { it.id == picked } ?: servers.firstOrNull()
    var exit by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    val usual = if (vault.bridges.isEmpty()) "My bridge" else "Bridge ${vault.bridges.size + 1}"
    val exits = bridgeExits(vault, server?.id.orEmpty())
    val way = exit.takeIf { e -> exits.any { it.id == e } }.orEmpty()
    LaunchedEffect(Unit) { BridgeDesk.seen() }
    LaunchedEffect(desk) {
        (desk as? BridgeDesk.State.Done)?.let {
            BridgeDesk.seen()
            actions.back()
            if (it.id.isNotEmpty()) actions.open(Over.BridgeLink(it.id))
        }
    }
    PageFrame("New bridge", onBack = actions::back, actions = {
        Action(if (busy == null) "Create" else "Working…", strong = true, enabled = server != null && busy == null) { BridgeDesk.make(server!!, name.trim().ifEmpty { usual }, way) }
    }) {
        if (busy != null) Banner("${busy.text}, and trying both sides of it. This takes some seconds.", accent)
        (desk as? BridgeDesk.State.Failed)?.let { Banner(it.text, Status.Bad) }
        Question(1, "Server in the middle")
        Panel {
            if (server == null) Setting("No SSH server yet", "Any Linux server that you can sign in to with SSH will do.") { Action("Add one") { actions.edit(Profile(kind = Kind.SSH)) } }
            else Setting(server.displayName, server.address) {
                MenuOf({ servers.map { p -> MenuChoice(p.displayName, p.address, chosen = p.id == server.id) { picked = p.id } } }) { open -> Action("Change", icon = TnIcons.ChevronDown, onClick = open) }
            }
            Note("This ${Os.DEVICE} and the other phone must both reach it. Nothing to install on it.")
        }
        Question(2, "Internet on the other phone")
        Panel {
            Option("Its own internet", "No VPN on that phone", way.isEmpty()) { exit = "" }
            exits.forEach { p -> Option(p.displayName, kindName(p) + if (way == p.id) ". Goes into the link, so there is nothing to enter on that phone" else "", way == p.id) { exit = p.id } }
        }
        Question(3, "Name")
        Panel { Field("What both devices call it", name, { name = it }, Modifier.fillMaxWidth(), hint = usual) }
        Note("Sites and programs that use TCP work, which is nearly all. Calls and some games may not.")
    }
}

/** Somebody's bridge on this computer: how it is doing, its switch, and nothing to set up. */
@Composable
internal fun GiveCard(t: PortTunnel, vault: Vault, statuses: Map<String, TunnelStatus>, now: Long, actions: Actions) {
    val view = giveView(t, vault, statuses, now, Os.DEVICE)
    Rows(
        {
            PortRow(TnIcons.Bridge, t.on, t.name.ifBlank { "Bridge" }, "", AnnotatedString(view.title), PortState(view.text, view.mood), null) {
                Switch(t.on) { on -> actions.save { Store.setTunnelOn(t.id, on) } }
            }
        },
        {
            Setting(
                "${formatBytes(ProxyUse.tunnelUsed(t.id).total)} used since Tunely started, ${formatBytes(Traffic.lately(Traffic.tunnel(t.id)))}/s now",
                "Goes out by: ${vault.givesBy(t, Os.DEVICE)}. Your own programs don't use the bridge.",
            ) {
                Action("Remove", color = Status.Bad) {
                    actions.confirm("Remove ${t.name}?", "This ${Os.DEVICE} stops giving internet. To help again, you need the link once more.", "Remove") { actions.save { Store.leaveBridge(t) } }
                }
            }
        },
    )
}

// ---- Links ----

@Composable
internal fun BridgeLinkPage(id: String, actions: Actions) {
    val vault by Store.vault.collectAsState()
    val b = vault.bridges.firstOrNull { it.id == id } ?: return
    val h = remember(b, vault.profiles) { Handover.bridge(vault, b) }
    HandoverPage(h, b.code.takeIf { b.locked }, { on -> actions.save { Store.setBridgeLocked(id, on) } }, actions)
}

/** The tunnels of this computer as a link, all of them or some. */
@Composable
internal fun ExportTunnelsPage(actions: Actions) {
    val vault by Store.vault.collectAsState()
    val all = vault.tunnels.filter { !it.bridge }
    var without by remember { mutableStateOf(emptySet<String>()) }
    val ids = all.map { it.id } - without
    val code = remember { SealedLink.newCode() }
    var locked by remember { mutableStateOf(true) }
    val h = remember(vault.tunnels, vault.profiles, ids) { Handover.tunnels(vault, ids) }
    HandoverPage(h, code.takeIf { locked }, { locked = it }, actions, empty = ids.isEmpty()) {
        Caption("Which tunnels")
        Rows(*all.map { t ->
            @Composable { Toggle(vault.titleOf(t), vault.endsOf(t, Os.DEVICE).let { (from, to) -> "$from → $to" }, t.id !in without) { on -> without = if (on) without - t.id else without + t.id } }
        }.toTypedArray())
    }
}

/** The rules of a routing profile as a link. There is no login in it, so it starts unlocked. */
@Composable
internal fun ExportRulesPage(id: String, actions: Actions) {
    val vault by Store.vault.collectAsState()
    if (vault.routeProfiles.none { it.id == id }) return
    val code = remember { SealedLink.newCode() }
    var locked by remember { mutableStateOf(false) }
    val h = remember(vault.routeProfiles, vault.groups, vault.profiles, id) { Handover.rules(vault, id) }
    HandoverPage(h, code.takeIf { locked }, { locked = it }, actions)
}

@Composable
private fun HandoverPage(h: Handover, code: String?, onLock: (Boolean) -> Unit, actions: Actions, empty: Boolean = false, more: @Composable () -> Unit = {}) {
    // Making the key out of the code takes a moment.
    val made by produceState<Result<String>?>(null, h, code) {
        value = null
        value = withContext(Dispatchers.Default) { runCatching { h.make(code) } }
    }
    val link = made?.getOrNull()
    val problem = made?.exceptionOrNull()
    val qr = remember(link) { link?.takeIf { it.length <= SealedLink.QR_MAX }?.let { runCatching { qrCode(h.web(it)) }.getOrNull() } }
    PageFrame(h.title, h.hint, onBack = actions::back, actions = {
        Action("Copy a message with it", enabled = link != null && !empty) { actions.copy(h.letter(link!!)) }
        Action("Copy link", strong = true, enabled = link != null && !empty, icon = TnIcons.Copy) { actions.copy(h.web(link!!)) }
    }) {
        when {
            empty -> Banner("Choose at least one.", Status.Warn)
            problem != null -> Banner("${problem.message}", Status.Bad)
            link != null && qr == null -> Banner("Too much for a QR code. Send it as a link.", Status.Warn)
            else -> Box(Modifier.fillMaxWidth().height(340.dp), contentAlignment = Alignment.Center) { if (qr != null) QrPicture(qr, Modifier.width(340.dp)) else Note("Making the link…") }
        }
        Rows(*listOfNotNull<@Composable () -> Unit>(
            { Toggle("Lock with a code", "Tell them the code by phone, not in the same chat", code != null, onLock) },
            code?.let { c ->
                {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Note("Code")
                            SelectionContainer { Text(c, fontFamily = Mono, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium) }
                        }
                        IconAction(TnIcons.Copy, "Copy the code", accent) { actions.copy(c) }
                    }
                }
            },
        ).toTypedArray())
        more()
        if (h.parts.isNotEmpty()) {
            Caption("In this link")
            Rows(*h.parts.map { p -> @Composable { Setting(p.title, p.text) {} } }.toTypedArray())
        }
    }
}

/** Asks about a link that was pasted or opened from a file, and adds what is in it. Over every page. */
@Composable
internal fun IncomingHost(actions: Actions) {
    val link = Incoming.link.collectAsState().value ?: return
    val vault by Store.vault.collectAsState()
    val locked = SealedLink.isLocked(link)
    var typed by remember(link) { mutableStateOf("") }
    /** The code to try, or "" for a link without one. */
    var trying by remember(link) { mutableStateOf<String?>(if (locked) null else "") }
    var opened by remember(link) { mutableStateOf<Opened?>(null) }
    var problem by remember(link) { mutableStateOf("") }
    LaunchedEffect(link, trying) {
        val code = trying ?: return@LaunchedEffect
        withContext(Dispatchers.Default) { runCatching { Opened.of(link, code) } }
            .onSuccess { opened = it }.onFailure { problem = it.message ?: "This link can't be read" }
        trying = null
    }
    val o = opened
    fun add() {
        try {
            if (o!!.gift != null) o.add() else actions.switchProfile { o.add() }
        } catch (e: Exception) {
            problem = e.message ?: "It could not be saved"
            return
        }
        Incoming.done()
        actions.say(o.bundle?.added() ?: "The bridge is on. It is on the Proxy page, under Bridge")
    }
    Sheet(
        if (o?.gift != null) "Help another device connect?" else if (o != null) o.bundle!!.question() else if (locked) "This link is locked" else "Opening the link", Incoming::done,
        {
            Action("Not now", onClick = Incoming::done)
            if (o != null) Action(if (o.gift != null) "Add and turn on" else "Add", strong = true) { add() }
            else if (locked) Action(if (trying == null) "Open" else "Opening…", strong = true, enabled = typed.isNotBlank() && trying == null) { trying = typed }
        },
    ) {
        if (o == null && locked) Field("The code that the sender told you", typed, { typed = it; problem = "" }, Modifier.fillMaxWidth(), hint = "ABCD-EFGH", mono = true)
        o?.gift?.let { g ->
            Text("This ${Os.DEVICE} will give internet to the owner of “${g.name}”, while it is on and Tunely is open.")
            Note("Everything is set up. Your own programs use the internet as before. It uses about twice the data that the other person uses.")
            Note(
                if (g.exit == null) "They appear on the internet as you. Say yes only to someone you trust."
                else "They go out by ${g.exit!!.displayName}, which is added to your list too. Say yes only to someone you trust.", Status.Warn,
            )
        }
        o?.bundle?.let { b ->
            Text(if (b.routes != null) "${b.routes!!.summary}. They are used at once. Your profiles stay as they are." else "They come in turned off, with the SSH servers and VPNs that they need.")
            val missing = vault.missingFor(b)
            if (missing.isNotEmpty()) Note("Not on this ${Os.DEVICE}: ${missing.joinToString(", ")}. What the rules send there goes to the VPN instead.", Status.Warn)
            b.tunnels.forEach { t -> Note("${t.name.ifBlank { b.profiles.firstOrNull { it.id == t.server }?.displayName ?: "Tunnel" }}, port ${t.forward.bindPort}") }
        }
        if (problem.isNotEmpty()) Note(problem, Status.Bad)
    }
}

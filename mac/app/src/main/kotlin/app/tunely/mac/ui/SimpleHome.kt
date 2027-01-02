package app.tunely.mac.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tunely.data.AppMode
import app.tunely.data.ChainEntry
import app.tunely.data.Profile
import app.tunely.data.Store
import app.tunely.data.Vault
import app.tunely.data.iranDirect
import app.tunely.geo.AdBlock
import app.tunely.mac.MacHost
import app.tunely.mac.Os
import app.tunely.service.Phase
import app.tunely.service.TunnelHub
import app.tunely.ui.MODE_LATER
import app.tunely.ui.MODE_QUESTION
import app.tunely.ui.SAFE_DNS_TEXT
import app.tunely.ui.SAFE_DNS_TITLE
import app.tunely.ui.Incoming
import app.tunely.ui.TnIcons
import app.tunely.ui.adsLine
import app.tunely.ui.modeTexts
import app.tunely.ui.safeDns
import app.tunely.ui.setSimpleAds
import app.tunely.ui.setSimpleDns
import app.tunely.ui.setSimpleIran
import app.tunely.ui.useMode as switchTo

/** Uses [mode] from now on. A connection that runs goes on. */
internal fun Actions.useMode(mode: AppMode) {
    save { switchTo(mode) }
    chosen = null
    tunnels.guard()
}

/** Asked once, before anything else, on a new install. */
@Composable
internal fun ModeQuestion(onPick: (AppMode) -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).wrapContentWidth().widthIn(max = 760.dp).fillMaxWidth().padding(horizontal = 28.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Image(TunnelIcon.painter(accent), null, Modifier.size(52.dp))
        Text(MODE_QUESTION, Modifier.padding(top = 4.dp, bottom = 18.dp), fontSize = 23.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            modeTexts(Os.DEVICE).forEach { m ->
                val first = m.mode == AppMode.SIMPLE
                val shape = RoundedCornerShape(16.dp)
                val touch = remember { MutableInteractionSource() }
                val over by touch.collectIsHoveredAsState()
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(shape).background(MaterialTheme.colorScheme.surface).background(accent.copy(alpha = (if (first) 0.07f else 0f) + if (over) 0.05f else 0f))
                        .border(1.dp, if (first || over) accent.copy(alpha = 0.45f) else hairline, shape)
                        .clickable(touch, null, role = Role.Button, onClickLabel = "Use ${m.title}") { onPick(m.mode) }.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(if (first) TnIcons.Power else TnIcons.Shield, null, Modifier.size(24.dp), tint = accent)
                        Text(m.title, Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        if (first) Tag("Best for most people", accent)
                    }
                    Text(m.text)
                    m.points.forEach { p ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(TnIcons.Check, null, Modifier.size(14.dp), tint = accent)
                            Note(p)
                        }
                    }
                }
            }
        }
        Box(Modifier.padding(top = 8.dp)) { Note(MODE_LATER) }
        Action("Somebody sent me a Tunely link", icon = TnIcons.Paste) { Incoming.take(clipboard()) }
    }
}

/** In Settings: the same choice. */
@Composable
internal fun ModeSetting(mode: AppMode, actions: Actions) {
    Caption("Mode")
    Rows({
        Setting(modeTexts(Os.DEVICE).first { it.mode == mode }.let { "${it.title}: ${it.text}" }, "Each mode keeps its own settings. Your connections are in both.") {
            Choice(modeTexts(Os.DEVICE).map { it.mode to it.title }, mode) { if (it != mode) actions.useMode(it) }
        }
    })
}

/** All of Simple: one button, the connection it is about, and what holds while it is on. */
@Composable
internal fun SimpleHome(host: MacHost, actions: Actions) {
    val vault by Store.vault.collectAsState()
    val whole by host.wholeMac.collectAsState()
    val p = focus(vault, host, actions.chosen)
    val connect = { if (p != null) actions.run(listOf(ChainEntry(p.id, vpn = true))) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).wrapContentWidth().widthIn(max = 620.dp).fillMaxWidth()
            .padding(horizontal = 28.dp).padding(top = 34.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (p == null) First(actions) else {
            OtherVpnNote({}) { connect() }
            if (!whole) Banner("Only browsers use the VPN now.", Status.Warn) {
                Action("Cover every program", strong = true) {
                    if (vault.running.isEmpty()) {
                        host.setWholeMac(true)
                        actions.tunnels.guard()
                    } else actions.say("Disconnect first")
                }
            }
            OneButton(p, vault, host, actions, connect)
        }
        val statuses by TunnelHub.status.collectAsState()
        val now by rememberNow()
        vault.helping.forEach { GiveCard(it, vault, statuses, now, actions) }
        Protection(vault, actions)
    }
}

/** Before there is a connection: the ways to get one. */
@Composable
private fun First(actions: Actions) {
    var adding by remember { mutableStateOf(false) }
    Panel(padding = PaddingValues(horizontal = 24.dp, vertical = 40.dp)) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(TnIcons.Servers, null, Modifier.size(44.dp), tint = accent)
            Text("Add your VPN", Modifier.padding(top = 8.dp), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Text("Copy the link from your provider and paste it here, or open its file.", Modifier.widthIn(max = 380.dp).padding(bottom = 10.dp), color = muted, textAlign = TextAlign.Center)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("Paste links", strong = true, icon = TnIcons.Paste) { pasteLinks(actions) }
                Action("Open a file") { importFile(actions) }
                Action("Subscription") { adding = true }
            }
        }
    }
    if (adding) NewSubscription(actions) { adding = false }
}

@Composable
private fun OneButton(p: Profile, vault: Vault, host: MacHost, actions: Actions, connect: () -> Unit) {
    val statuses by TunnelHub.status.collectAsState()
    val route by host.route.collectAsState()
    val now by rememberNow()
    val on = vault.vpnEntry != null
    val state = stateOf(p.takeIf { on || statuses[it.id]?.phase == Phase.ERROR }, vault, statuses, route, now)
    val wall = wallState(vault, host)
    Panel(padding = PaddingValues(horizontal = 24.dp, vertical = 28.dp)) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            PowerButton(state.mood, state.color, TnIcons.Power, if (on) "Disconnect" else "Connect", large = true) { if (on) actions.tunnels.stopAll() else connect() }
            Text(state.short, Modifier.padding(top = 8.dp), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = if (state.mood == Mood.OFF) MaterialTheme.colorScheme.onSurface else state.color)
            Text(
                when (state.mood) {
                    Mood.OFF -> "Click to connect"
                    Mood.ON -> duration(now - (statuses[p.id]?.since ?: now))
                    else -> state.text
                },
                color = muted, textAlign = TextAlign.Center, maxLines = 4, overflow = TextOverflow.Ellipsis,
            )
            if (wall.problem != null) Note(wall.problem, Status.Bad, lines = 3)
            if (on && state.mood == Mood.ON) ExitLine(p, actions)
            Box(Modifier.height(10.dp))
            Chooser(p, vault, host, actions, on)
        }
    }
}

/** What holds while the VPN is on. All of it is on from the start. */
@Composable
private fun Protection(vault: Vault, actions: Actions) {
    val ads by AdBlock.status.collectAsState()
    Rows(
        { SimpleRow(TnIcons.Block, "Block ads and trackers", adsLine(vault.ads.on, ads), vault.ads.on) { actions.save { setSimpleAds(it) } } },
        { SimpleRow(TnIcons.Globe, "Iran goes direct", "Iranian sites don't use the VPN. Iranian programs do, except to reach those sites.", vault.iranDirect) { actions.save { setSimpleIran(it) } } },
        { SimpleRow(TnIcons.Lock, SAFE_DNS_TITLE, SAFE_DNS_TEXT, vault.safeDns) { actions.save { setSimpleDns(it) } } },
    )
}

@Composable
private fun SimpleRow(icon: ImageVector, title: String, text: String, on: Boolean, onChange: (Boolean) -> Unit) =
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Icon(icon, null, Modifier.size(20.dp), tint = if (on) accent else muted)
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            Note(text)
        }
        Box(Modifier.semantics { contentDescription = title }) { Switch(on, onChange) }
    }

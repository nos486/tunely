package app.tunely.mac.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tunely.data.AppRoutes
import app.tunely.data.RouteProfile
import app.tunely.data.SiteRules
import app.tunely.data.Store
import app.tunely.data.Templates
import app.tunely.data.rest
import app.tunely.data.withRest
import app.tunely.geo.GeoRules
import app.tunely.mac.MacHost
import app.tunely.mac.Os
import app.tunely.ui.Badge
import app.tunely.ui.TnIcons
import app.tunely.ui.iranConnection

/** Does [change], which puts another routing profile to use, and gets the lists that its rules need. */
internal fun Actions.switchProfile(change: () -> Unit) {
    save(change)
    GeoRules.sync(onlyMissing = true)
}

/** The routing profile in use, at the top of the sidebar, and the others to switch to. */
@Composable
fun ProfileMenu(actions: Actions) {
    val vault by Store.vault.collectAsState()
    val current = vault.currentRoutes
    MenuOf({
        vault.routeProfiles.map { p ->
            MenuChoice(p.name, p.summary, chosen = p.id == vault.routeProfile) { actions.switchProfile { Store.useRoutes(p.id) } }
        } + listOf(
            null,
            MenuChoice("New profile…", icon = TnIcons.Plus) { actions.newProfile = true },
            MenuChoice("Edit ${current.name}…", icon = TnIcons.Edit) { actions.editingProfile = current },
            MenuChoice("Export ${current.name}…", "Its rules, as a link or QR code", TnIcons.Export) { actions.open(Over.ExportRules(current.id)) },
            MenuChoice("Import rules", "From a link on the clipboard", TnIcons.Paste) { pasteLink(actions) },
        )
    }) { open ->
        Row(
            Modifier.fillMaxWidth().height(34.dp).clip(RoundedCornerShape(9.dp)).background(accent.copy(alpha = 0.13f))
                .clickable(role = Role.Button, onClickLabel = "Switch profile", onClick = open).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(TnIcons.Route, "Profile", Modifier.size(15.dp), tint = accent)
            Text(current.name, Modifier.weight(1f), fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(TnIcons.ChevronDown, null, Modifier.size(14.dp), tint = accent)
        }
    }
}

/** What [p] does with each group and with all else, its name, and its end. */
@Composable
internal fun EditProfileSheet(p: RouteProfile, actions: Actions) {
    var name by remember { mutableStateOf(p.name) }
    val only = Store.vault.value.routeProfiles.size == 1
    fun close() { actions.editingProfile = null }
    Sheet("Edit profile", ::close, {
        if (!only) Action("Delete", color = Status.Bad) {
            close()
            actions.confirm("Delete ${p.name}?", "Its choices for apps, sites and addresses are deleted. Your connections stay.", "Delete") {
                actions.switchProfile { Store.deleteRoutes(p.id) }
            }
        }
        Action("Cancel") { close() }
        Action("Save", strong = true, enabled = name.isNotBlank()) {
            actions.save { Store.renameRoutes(p.id, name) }
            close()
        }
    }) {
        Field("Name", name, { name = it }, Modifier.fillMaxWidth())
        ProfileGroups(p.id, actions)
    }
}

/** The groups in the profile [id], and what all else does. */
@Composable
internal fun ProfileGroups(id: String, actions: Actions) {
    val vault by Store.vault.collectAsState()
    val p = vault.routeProfiles.firstOrNull { it.id == id } ?: return
    Caption("Groups")
    GroupList(p, vault, sites = true, actions)
    Panel {
        Setting("Everything else", "All other apps and sites") {
            Choice(listOf(SiteRules.VPN to "VPN", AppRoutes.DIRECT to "Direct", AppRoutes.BLOCK to "Blocked"), p.rest) { way -> if (way != p.rest) actions.save { Store.changeRoutes(p.id) { it.withRest(way) } } }
        }
    }
    Note("A choice for a single app wins over its group. Groups are saved at once.")
}

/** What a new profile starts with. */
internal enum class Start { IRAN, ABROAD, EMPTY, ONLINE, VPN, COPY }

@Composable
internal fun NewProfileSheet(host: MacHost, actions: Actions) = Sheet("New profile", { actions.newProfile = false }, {}) { NewProfile(host, actions) }

/** A name and what to start with, then the apps if it is about a few. It is made after that, so nothing is cut off before. */
@Composable
internal fun NewProfile(host: MacHost, actions: Actions, first: Start = Start.EMPTY) {
    val vault by Store.vault.collectAsState()
    val whole by host.wholeMac.collectAsState()
    val current = vault.currentRoutes
    var name by remember { mutableStateOf("") }
    var start by remember { mutableStateOf(first) }
    var picking by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    val some = start == Start.ONLINE || start == Start.VPN
    /** The connection that leads to Iran, for somebody abroad. */
    var toIran by remember { mutableStateOf(iranConnection(vault)) }
    val usual = if (start == Start.IRAN) "In Iran" else if (start == Start.ABROAD) "Abroad" else "Profile ${vault.routeProfiles.size + 1}"

    fun create() {
        val made = RouteProfile(name = name.trim().ifEmpty { usual })
        val apps = AppRoutes().assign(SiteRules.VPN, picked)
        actions.switchProfile {
            Store.addRoutes(
                when (start) {
                    Start.IRAN -> Templates.inIran(made.name)
                    Start.ABROAD -> Templates.abroad(made.name, toIran.orEmpty())
                    Start.EMPTY -> made
                    Start.ONLINE -> made.copy(appRoutes = apps.withOthers(AppRoutes.BLOCK))
                    Start.VPN -> made.copy(appRoutes = apps.withOthers(AppRoutes.DIRECT))
                    Start.COPY -> current.copy(id = made.id, name = made.name)
                },
            )
        }
        actions.newProfile = false
    }

    if (picking) PickApps(if (start == Start.ONLINE) "They have internet, through the VPN. All others are blocked." else "They use the VPN. All others go direct.", picked) { picked = it }
    else {
        Field("Name", name, { name = it }, Modifier.fillMaxWidth(), hint = usual)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Option("In Iran", "Iranian sites go direct, all else through the VPN", start == Start.IRAN) { start = Start.IRAN }
            Option("Abroad", "Iranian sites go through a VPN to Iran, all else direct", start == Start.ABROAD) { start = Start.ABROAD }
            if (start == Start.ABROAD) Panel {
                Text("Which VPN leads to Iran?", fontWeight = FontWeight.Medium)
                val from = targets(vault, own = false)
                if (from.isEmpty()) Note("There is none yet. Add it on the VPN page first.")
                from.forEach { c -> Option(c.displayName, c.address, toIran == c.id, { Badge(c, vault.exitIps[c.id], 30.dp) }) { toIran = c.id } }
            }
            Option("Empty", "All apps use the VPN, and there are no rules", start == Start.EMPTY) { start = Start.EMPTY }
            Option("Only some apps have internet", "They use the VPN, and all others are blocked", start == Start.ONLINE) { start = Start.ONLINE }
            Option("Only some apps use the VPN", "All others go direct", start == Start.VPN) { start = Start.VPN }
            Option("Copy of ${current.name}", current.summary, start == Start.COPY) { start = Start.COPY }
        }
        if (some && !whole) Note("This only works while all of this ${Os.DEVICE}'s traffic goes through the VPN. Choose that in Settings.", Status.Warn)
        if (start == Start.IRAN || start == Start.ABROAD) Note("Iranian apps are only known on Android. For those on this ${Os.DEVICE}, make a group under Apps and choose where it goes.")
        Note("It is used at once. Then choose more for it under Apps, and under Rules on the firewall's page.")
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
        if (picking) Action("Back") { picking = false } else Action("Cancel") { actions.newProfile = false }
        if (some && !picking) Action("Choose apps", strong = true) { picking = true }
        else Action("Create", strong = true, enabled = if (start == Start.ABROAD) toIran != null else !some || picked.isNotEmpty()) { create() }
    }
}

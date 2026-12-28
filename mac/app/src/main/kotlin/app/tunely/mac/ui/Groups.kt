package app.tunely.mac.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tunely.data.AppGroup
import app.tunely.data.AppRoutes
import app.tunely.data.RouteProfile
import app.tunely.data.SiteRules
import app.tunely.data.Store
import app.tunely.data.Vault
import app.tunely.data.apart
import app.tunely.data.iranSites
import app.tunely.data.iranSitesDiffer
import app.tunely.data.withGroup
import app.tunely.data.withIranSites
import app.tunely.geo.GeoRules
import app.tunely.mac.Os
import app.tunely.ui.IRAN_SITES_TEXT
import app.tunely.ui.IRAN_SITES_TITLE
import app.tunely.ui.TnIcons
import app.tunely.ui.decidedElsewhere
import app.tunely.ui.groupLine

/** The groups and where they go in the profile [p], with [sites] also Iranian sites. */
@Composable
internal fun GroupList(p: RouteProfile, vault: Vault, sites: Boolean, actions: Actions) {
    val rows = vault.groups.map<AppGroup, @Composable () -> Unit> { g ->
        {
            GroupRow(g.name, groupLine(g, p), g.apps.toList(), end = {
                WayMenu(vault, own = true, p.appRoutes.groups[g.id], "Not set") { way -> actions.save { Store.changeRoutes(p.id) { it.withGroup(g.id, way) } } }
                IconAction(TnIcons.Edit, "Edit ${g.name}") { actions.group = g }
            }) {
                if ((p.apart(g) - p.appRoutes.vpnOnly).isNotEmpty()) Action("Let all follow the group") { actions.save { Store.followGroup(p.id, g) } }
            }
        }
    } + if (sites) listOf<@Composable () -> Unit>(
        {
            GroupRow(IRAN_SITES_TITLE, IRAN_SITES_TEXT, emptyList(), end = {
                WayMenu(vault, own = false, p.iranSites, if (p.iranSitesDiffer) "Differs" else "Not set") { way ->
                    actions.save { Store.changeRoutes(p.id) { it.withIranSites(way) } }
                    GeoRules.sync(onlyMissing = true)
                }
            })
        },
    ) else emptyList()
    if (rows.isNotEmpty()) Rows(*rows.toTypedArray())
    else Note("Put apps together, such as those for work, and choose one way for all of them. Each profile can send them another way.")
    Row { Action("Add a group", icon = TnIcons.Plus) { actions.group = AppGroup() } }
}

@Composable
private fun GroupRow(title: String, text: String, apps: List<String>, end: @Composable () -> Unit, extra: @Composable () -> Unit = {}) =
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Note(text)
            if (apps.isNotEmpty()) Box(Modifier.padding(top = 4.dp)) { AppIconStack(apps, max = 8, size = 20.dp) }
            extra()
        }
        end()
    }

/** Where a group goes: a button with a menu. With null, nothing is chosen, which the button calls [unset]. */
@Composable
private fun WayMenu(vault: Vault, own: Boolean, chosen: String?, unset: String, onChoose: (String?) -> Unit) = MenuOf({
    listOf(
        MenuChoice("Not set", "Like all others in this profile", chosen = chosen == null && unset == "Not set") { onChoose(null) },
        MenuChoice("Direct", "Around the VPN, over this ${Os.DEVICE}'s own internet", chosen = chosen == AppRoutes.DIRECT) { onChoose(AppRoutes.DIRECT) },
        MenuChoice("VPN", "Whichever connection is the VPN", chosen = chosen == SiteRules.VPN) { onChoose(SiteRules.VPN) },
        MenuChoice("Blocked", "No internet", chosen = chosen == AppRoutes.BLOCK) { onChoose(AppRoutes.BLOCK) },
        null,
    ) + targets(vault, own).map { c -> MenuChoice(c.displayName, "Always through this connection", chosen = chosen == c.id) { onChoose(c.id) } }
}) { open ->
    val color = when (chosen) {
        null -> muted
        AppRoutes.DIRECT -> Status.Good
        AppRoutes.BLOCK -> Status.Bad
        else -> accent
    }
    Action((if (chosen == null) unset else if (chosen == SiteRules.VPN) "VPN" else targetName(chosen, vault)) + "  ▾", color = color, onClick = open)
}

/** The name of a group and the apps in it. */
@Composable
internal fun GroupSheet(g: AppGroup, actions: Actions) {
    val vault by Store.vault.collectAsState()
    val saved = vault.groups.any { it.id == g.id }
    var name by remember(g.id) { mutableStateOf(g.name) }
    var picked by remember(g.id) { mutableStateOf(g.apps) }
    fun close() { actions.group = null }
    Sheet(if (saved) "Edit group" else "New group", { if (picked == g.apps && name == g.name) close() }, {
        if (saved && !g.ready) Action("Delete", color = Status.Bad) {
            close()
            actions.confirm("Delete ${g.name}?", "In every profile, its apps then do what all other apps do. The apps themselves stay.", "Delete") { actions.save { Store.deleteGroup(g.id) } }
        }
        Action("Cancel") { close() }
        Action(if (saved) "Save" else "Create", strong = true, enabled = name.isNotBlank() && (saved || picked.isNotEmpty())) {
            actions.save { Store.putGroup(g.with(picked).copy(name = name.trim())) }
            close()
        }
    }) {
        decidedElsewhere(g, vault)?.let { Banner(it, accent) { Action("Put first") { actions.save { Store.setGroupFirst(g.id) } } } }
        GroupForm(g, name, { name = it }, picked) { picked = it }
    }
}

@Composable
internal fun GroupForm(g: AppGroup, name: String, onName: (String) -> Unit, picked: Set<String>, onPick: (Set<String>) -> Unit) {
    Field("Name", name, onName, Modifier.fillMaxWidth(), hint = "Such as Work or Games")
    PickApps("A group is the same in all profiles. Each profile chooses where it goes.", picked, first = g.apps, onPick = onPick)
}

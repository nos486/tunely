@file:OptIn(ExperimentalMaterial3Api::class)

package app.tunely.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.tunely.data.AppGroup
import app.tunely.data.AppRoutes
import app.tunely.data.RouteProfile
import app.tunely.data.SiteRules
import app.tunely.data.Store
import app.tunely.data.Vault
import app.tunely.data.apart
import app.tunely.data.iranSites
import app.tunely.data.iranSitesDiffer
import app.tunely.data.rest
import app.tunely.data.withGroup
import app.tunely.data.withIranSites
import app.tunely.data.withRest
import app.tunely.geo.GeoRules
import app.tunely.geo.IranianApps
import app.tunely.service.IranDirect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Keeps the group of Iranian apps up to date while somebody looks. */
@Composable
fun KeepGroups() {
    val ctx = LocalContext.current
    val list by IranianApps.version.collectAsState()
    /** One may have been installed while the page was away. */
    var seen by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        seen++
        onPauseOrDispose {}
    }
    LaunchedEffect(list, seen) { withContext(Dispatchers.IO) { IranDirect.sync(ctx.applicationContext) } }
}

/** The groups and where they go in the profile [p]. A tap on one chooses that. [onGroup] opens the page of one, or of a new one for null. */
@Composable
fun GroupList(p: RouteProfile, vault: Vault, sites: Boolean, onGroup: (String?) -> Unit) {
    /** The group whose way is being chosen, or [IRAN_SITES_TITLE]. */
    var choosing by rememberSaveable { mutableStateOf<String?>(null) }
    val rows = vault.groups.map<AppGroup, @Composable () -> Unit> { g ->
        { GroupRow(g.name, groupLine(g, p), g.apps.toList(), p.appRoutes.groups[g.id], vault) { choosing = g.id } }
    } + if (sites) listOf<@Composable () -> Unit>(
        { GroupRow(IRAN_SITES_TITLE, IRAN_SITES_TEXT, emptyList(), p.iranSites, vault, if (p.iranSitesDiffer) "Differs" else "Not set") { choosing = IRAN_SITES_TITLE } },
    ) else emptyList()
    Column(verticalArrangement = Arrangement.spacedBy(Ds.gapM)) {
        if (rows.isNotEmpty()) Rows(rows)
        TonalButton(onClick = { onGroup(null) }, modifier = Modifier.fillMaxWidth()) {
            Icon(TnIcons.Plus, null, Modifier.padding(end = 6.dp).size(16.dp))
            Text("Add a group")
        }
    }

    val group = vault.groups.firstOrNull { it.id == choosing }
    if (group != null) WaySheet(
        group.name, groupLine(group, p), unsetLine(p), p.appRoutes.groups[group.id], vault, own = true,
        onEdit = {
            choosing = null
            onGroup(group.id)
        },
        onDismiss = { choosing = null },
        extra = {
            val apart = p.apart(group) - p.appRoutes.vpnOnly
            if (apart.isNotEmpty()) Note(if (apart.size == 1) "1 app has a way of its own, which wins." else "${apart.size} apps have a way of their own, which wins.", Tone.Neutral) {
                GhostButton(onClick = { Store.followGroup(p.id, group) }) { Text("Follow the group") }
            }
        },
    ) { way -> Store.changeRoutes(p.id) { it.withGroup(group.id, way) } }
    else if (choosing == IRAN_SITES_TITLE) WaySheet(
        IRAN_SITES_TITLE, IRAN_SITES_TEXT, "They go like all other sites: " + restWord(p.rest), p.iranSites, vault, own = false, unset = !p.iranSitesDiffer, onDismiss = { choosing = null },
    ) { way ->
        Store.changeRoutes(p.id) { it.withIranSites(way) }
        GeoRules.sync(onlyMissing = true)
    }
}

@Composable
private fun GroupRow(title: String, text: String, apps: List<String>, way: String?, vault: Vault, unset: String = "Not set", onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Choose its way", onClick = onClick).padding(horizontal = 14.dp, vertical = 11.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, fontWeight = FontWeight.Medium, fontSize = Ds.textName)
        Muted(text)
        if (apps.isNotEmpty()) Box(Modifier.padding(top = 5.dp)) { AppIconStack(apps, max = 6, size = 24.dp) }
    }
    when (way) {
        null -> Tag(unset)
        AppRoutes.DIRECT -> Tag("Direct", Tone.Good)
        AppRoutes.BLOCK -> Tag("Blocked", Tone.Bad)
        SiteRules.VPN -> Tag("VPN", Tone.Accent)
        else -> Tag(targetName(way, vault), Tone.Accent, modifier = Modifier.widthIn(max = 130.dp))
    }
}

/** Where a group goes. A tap is saved at once. [own]: Keyhan can be chosen too, which takes apps but no sites. */
@Composable
private fun WaySheet(
    title: String, text: String, none: String, chosen: String?, vault: Vault, own: Boolean, unset: Boolean = true, onEdit: (() -> Unit)? = null, onDismiss: () -> Unit,
    extra: @Composable () -> Unit = {}, onPick: (String?) -> Unit,
) {
    val top = vault.plan.lastOrNull()?.let { e -> vault.profiles.firstOrNull { it.id == e.id } }
    fun pick(way: String?) {
        onPick(way)
        onDismiss()
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = Ds.screen, end = Ds.screen, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(Ds.gapM),
        ) {
            Row(Modifier.padding(start = 2.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.SemiBold, fontSize = Ds.textTitle)
                    Muted(text)
                }
                if (onEdit != null) TonalButton(onClick = onEdit) { Text("Edit apps") }
            }
            extra()
            Option("Not set", none, chosen == null && unset, icon = { WayIcon(TnIcons.Apps, MaterialTheme.colorScheme.onSurfaceVariant) }) { pick(null) }
            Option("Direct", "Around the VPN, over the phone's own internet", chosen == AppRoutes.DIRECT, icon = { WayIcon(TnIcons.Globe, StatusColors.Good) }) { pick(AppRoutes.DIRECT) }
            Option("VPN", "Through whichever connection is the VPN" + (top?.let { ", now ${it.displayName}" } ?: ""), chosen == SiteRules.VPN, icon = { WayIcon(TnIcons.Lock, MaterialTheme.colorScheme.primary) }) { pick(SiteRules.VPN) }
            Option("Blocked", "No internet", chosen == AppRoutes.BLOCK, icon = { WayIcon(TnIcons.Close, StatusColors.Bad) }) { pick(AppRoutes.BLOCK) }
            val from = vault.shownProfiles.filter { own || !it.isKeyhan }
            if (from.isNotEmpty()) Caption("Or always through one connection", Modifier.padding(start = 2.dp, top = 6.dp))
            from.forEach { c -> Option(c.displayName, c.address, chosen == c.id, icon = { Badge(c, vault.exitIps[c.id]) }) { pick(c.id) } }
        }
    }
}

/** What all does in the profile [p] that nothing was chosen for. */
@Composable
fun EverythingElse(p: RouteProfile) {
    val ways = listOf(SiteRules.VPN, AppRoutes.DIRECT, AppRoutes.BLOCK)
    Panel {
        Column {
            Text("Everything else", fontWeight = FontWeight.Medium, fontSize = Ds.textName)
            Muted("All other apps and sites")
        }
        Segmented(listOf("VPN", "Direct", "Blocked"), ways.indexOf(p.rest), { i -> if (ways[i] != p.rest) Store.changeRoutes(p.id) { it.withRest(ways[i]) } })
    }
}

/** The name of a group and the apps in it; a new one when [id] is null. */
@Composable
fun GroupScreen(id: String?, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val vault by Store.vault.collectAsState()
    // Kept, so the page stays as it is while it closes after a delete.
    val saved = remember { vault.groups.firstOrNull { it.id == id } }
    var name by rememberSaveable { mutableStateOf(saved?.name.orEmpty()) }
    var query by rememberSaveable { mutableStateOf("") }
    var ticks by remember { mutableStateOf(saved?.apps.orEmpty()) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val apps by produceState<List<AppInfo>?>(null) {
        value = withContext(Dispatchers.IO) { InstalledApps.list(ctx, saved?.apps.orEmpty()).filter { it.pkg !in AppRoutes.ALWAYS_OUTSIDE } }
    }
    val before = saved?.apps.orEmpty()
    val shown = apps.orEmpty().filter { query.isBlank() || it.label.contains(query.trim(), ignoreCase = true) }.sortedBy { it.pkg !in before }

    fun save() {
        // Apps may have joined by themselves while this page was open.
        val now = Store.vault.value.groups.firstOrNull { it.id == id } ?: AppGroup()
        Store.putGroup(now.with(now.apps + (ticks - before) - (before - ticks)).copy(name = name.trim()))
        onBack()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            BackTopBar(if (saved == null) "New group" else saved.name, onBack) {
                if (saved != null && !saved.ready) IconAction(TnIcons.Trash, "Delete this group", { deleting = true }, tint = StatusColors.Bad)
                PrimaryButton(onClick = { save() }, enabled = name.isNotBlank() && (saved != null || ticks.isNotEmpty())) { Text(if (saved == null) "Create" else "Save") }
            }
        },
    ) { pad ->
        LazyColumn(
            modifier = Modifier.imePadding(),
            contentPadding = PaddingValues(start = Ds.screen, end = Ds.screen, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(Ds.gapS),
        ) {
            item(key = "head") {
                Column(Modifier.padding(bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(Ds.gapM)) {
                    Field(name, { name = it }, label = { Text("Name") }, placeholder = { Text("Such as Work or Games") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Muted(
                        if (saved?.ready == true) "Tunely finds the Iranian apps on this phone, also those you install later. Tick one that it missed, or untick one: it stays out."
                        else "A group is the same in all profiles. Each profile chooses where it goes.",
                        Modifier.padding(horizontal = 4.dp),
                    )
                    if (saved != null) decidedElsewhere(saved, vault)?.let { Note(it, Tone.Neutral) { GhostButton(onClick = { Store.setGroupFirst(saved.id) }) { Text("Put first") } } }
                    SearchField(query, "Search apps") { query = it }
                    Caption("${ticks.size} chosen", Modifier.padding(start = 4.dp))
                }
            }
            if (apps == null) item(key = "wait") { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { Spinner() } }
            items(shown, key = { it.pkg }) { app ->
                val others = vault.groups.filter { it.id != id && app.pkg in it.apps }
                AppChoice(app, app.pkg in ticks, others.takeIf { it.isNotEmpty() }?.joinToString(prefix = "Also in ") { it.name }) {
                    ticks = if (app.pkg in ticks) ticks - app.pkg else ticks + app.pkg
                }
            }
            if (apps != null && shown.isEmpty()) item(key = "none") { Muted("No app fits", Modifier.padding(start = 4.dp, top = 8.dp)) }
        }
    }
    if (deleting && saved != null) AlertDialog(
        onDismissRequest = { deleting = false },
        properties = SafeDialog,
        title = { Text("Delete ${saved.name}?") },
        text = { Text("In every profile, its apps then do what all other apps do. The apps themselves stay.") },
        confirmButton = {
            GhostButton(onClick = {
                deleting = false
                Store.deleteGroup(saved.id)
                onBack()
            }) { Text("Delete", color = StatusColors.Bad) }
        },
        dismissButton = { GhostButton(onClick = { deleting = false }) { Text("Cancel") } },
    )
}

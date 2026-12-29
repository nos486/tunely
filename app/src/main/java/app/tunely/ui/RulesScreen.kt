package app.tunely.ui

import androidx.compose.foundation.clickable
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.tunely.data.Filter
import app.tunely.data.NetPin
import app.tunely.data.Rule
import app.tunely.data.RuleSection
import app.tunely.data.section
import app.tunely.data.deletable
import app.tunely.data.movable
import androidx.compose.runtime.saveable.rememberSaveable
import app.tunely.data.firewallRules
import app.tunely.data.hasSwitch
import app.tunely.data.nearSummary
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tunely.data.AppRoutes
import app.tunely.data.DnsRoute
import app.tunely.data.ExitIp
import app.tunely.data.OwnRule
import app.tunely.data.PortTunnel
import app.tunely.data.SiteRules
import app.tunely.data.SiteText
import app.tunely.data.Store
import app.tunely.data.Vault
import app.tunely.geo.GeoRules
import app.tunely.geo.GeoStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private fun ruleTitle(key: String): String {
    val flag = if (SiteRules.isCountry(key)) ExitIp("", key.uppercase(Locale.ROOT)).flag else ""
    return if (flag.isEmpty()) SiteRules.name(key) else "$flag ${SiteRules.name(key)}"
}

fun targetName(target: String, vault: Vault): String = when (target) {
    AppRoutes.DIRECT -> "Direct"
    AppRoutes.BLOCK -> "Blocked"
    SiteRules.VPN -> "VPN connection"
    else -> vault.profiles.firstOrNull { it.id == target }?.displayName ?: "Deleted connection"
}

private fun targetTone(target: String): Tone = when (target) {
    AppRoutes.DIRECT -> Tone.Good
    AppRoutes.BLOCK -> Tone.Bad
    else -> Tone.Accent
}

private fun listSummary(st: GeoStatus?): String = when {
    st == null -> "Loading…"
    st.updating -> "Downloading its list…"
    else -> listOfNotNull(
        "${st.ipRanges} IP ranges".takeIf { st.ipRanges > 0 },
        "${st.domains} domains".takeIf { st.domains > 0 },
    ).joinToString(" · ").ifEmpty { "No list yet" }
}

/** What a rule's way is called on its tag. */
private fun wayName(rule: Rule, vault: Vault): String = when {
    rule.tunnel != null -> vault.exitName(rule.way)
    rule.way == Filter.ALLOW -> "Allowed"
    rule.vpnOnly && rule.way == SiteRules.VPN -> VPN_ONLY_TITLE
    rule.way == SiteRules.VPN -> "VPN"
    else -> targetName(rule.way, vault)
}

/** Where the apps of a rule are picked: see [PickAppsScreen]. */
private fun pickerOf(rule: Rule): String = when {
    rule.vpnOnly -> AppRoutes.VPN_ONLY
    rule.net != NetPin.ANY -> targetOf(rule.net)
    else -> rule.way
}

/**
 * Every rule of the firewall in one list, the one that wins first: who, where to, and the way out. A tap on one opens
 * what it was made from. A part of the Firewall tab.
 */
@Composable
fun RulesList(padding: PaddingValues, onAdd: () -> Unit, onOpen: (String) -> Unit, onOwn: (String?) -> Unit, onApps: (String) -> Unit, onGroup: (String?) -> Unit) {
    val vault by Store.vault.collectAsState()
    val status by GeoRules.status.collectAsState()
    val scope = rememberCoroutineScope()
    val rules = vault.firewallRules()
    val busy = vault.listedSites.any { status[it]?.updating == true }
    /** The filter that is being changed, and whose it is. */
    var filter by remember { mutableStateOf<Pair<String, Filter>?>(null) }
    /** The rule of a tunnel that is being changed. */
    var ofTunnel by remember { mutableStateOf<Rule?>(null) }
    LaunchedEffect(vault.listedSites) { GeoRules.sync(onlyMissing = true) }
    /** The rule that is about to be deleted. */
    var deleting by remember { mutableStateOf<Rule?>(null) }
    /** The names of the parts of the list that are shut. */
    var folded by rememberSaveable { mutableStateOf(emptyList<String>()) }
    /** The user is putting the rules in an order of their own, or has done so. Then those rules stand in one list. */
    var ordering by rememberSaveable { mutableStateOf(false) }
    val own = ordering || vault.ruleOrder.isNotEmpty()
    val free = rules.withIndex().filter { it.value.movable }

    fun open(rule: Rule) {
        when (rule.kind) {
            Rule.Made.TUNNEL -> ofTunnel = rule
            Rule.Made.FILTER -> filter = (rule.apps.firstOrNull() ?: AppRoutes.EVERY) to rule.filter!!
            Rule.Made.LIST -> onOwn(rule.own!!.id)
            Rule.Made.SITES -> onOpen(rule.site!!)
            Rule.Made.GROUP -> onGroup(rule.group!!.id)
            Rule.Made.APPS -> onApps(pickerOf(rule))
            Rule.Made.NEAR -> Store.setRuleOn(rule, !rule.on)
        }
    }

    LazyColumn(contentPadding = padding, verticalArrangement = Arrangement.spacedBy(Ds.gapS)) {
        item { Muted("Who, where to, and the way out. Upper rules win. " + (if (own) "" else "The parts come in the order that the firewall checks them, and in a part the narrower rule is first. ") + "Tap a rule to change it, or a part to fold it.", Modifier.padding(horizontal = 2.dp)) }
        RuleSection.entries.forEach { s ->
            val part = rules.withIndex().filter { it.value.section == s }
            if (part.isEmpty() || own && s.ordinal >= RuleSection.DIRECT.ordinal) return@forEach
            if (free.size > 1 && s == free.first().value.section) item(key = "order") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Ds.gapM)) {
                    Muted("The rules below can stand in an order of your own.", Modifier.weight(1f).padding(horizontal = 2.dp))
                    TonalButton(onClick = { ordering = true }) { Text("Change the order") }
                }
            }
            val shut = s.name in folded
            item(key = "part:${s.name}") { SectionHead(s, part.size, shut) { folded = if (shut) folded - s.name else folded + s.name } }
            if (!shut) items(part, key = { it.value.key }) { (i, rule) ->
                // Of the user's lists the upper one decides where two are alike, so those can be moved.
                val lists = if (s == RuleSection.LISTS && part.size > 1) part.map { it.value.own!!.id } else emptyList()
                RuleRow(i + 1, rule, vault, rule.site?.let { status[it] }, canUp = lists.firstOrNull() != rule.own?.id && lists.isNotEmpty(), canDown = lists.lastOrNull() != rule.own?.id && lists.isNotEmpty(), onDelete = if (rule.deletable) ({ deleting = rule }) else null) { open(rule) }
            }
        }
        if (own && free.isNotEmpty()) {
            item(key = "own-head") {
                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Ds.gapM)) {
                    Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                        Text("Your order · ${free.size}", fontWeight = FontWeight.Medium, fontSize = Ds.textName)
                        Muted("The first rule that is about something decides. Drag a rule by its handle.")
                    }
                    TonalButton(onClick = {
                        ordering = false
                        Store.orderRules(emptyList())
                    }) { Text("Usual order") }
                }
            }
            item(key = "own-rules") {
                Reorderable(free, { it.value.key }, { ruleName(it.value, vault) }, { new -> Store.orderRules(new.map { it.value.key }) }) { at, (_, rule), handle ->
                    Box(Modifier.padding(bottom = Ds.gapS)) {
                        RuleRow(rules.size - free.size + at + 1, rule, vault, rule.site?.let { status[it] }, onDelete = if (rule.deletable) ({ deleting = rule }) else null, handle = handle) { open(rule) }
                    }
                }
            }
        }
        item(key = "rest") { Box(Modifier.padding(top = 4.dp)) { EverythingElse(vault.currentRoutes) } }
        item {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(Ds.gapM)) {
                TonalButton(onClick = onAdd, modifier = Modifier.weight(1f)) { Text("Add a rule") }
                TonalButton(
                    onClick = { scope.launch(Dispatchers.IO) { runCatching { GeoRules.updateAll() } } },
                    enabled = !busy && vault.listedSites.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                ) { Text(if (busy) "Updating…" else "Update lists") }
            }
        }
        item {
            Muted(
                "Blocking, and keeping an app to one network, hold with the VPN and without it. Where a rule sends traffic holds while the VPN is on. " +
                    "A tunnel goes only by its own rules, also while the VPN is off. A blocked app is blocked for everything, and a direct app goes direct for everything but its own filters. " +
                    "Lists on GitHub: bootmortis/iran-hosted-domains, v2fly/domain-list-community and Loyalsoldier/geoip. " +
                    "Updated weekly by themselves, through the running chain if there is one.",
                Modifier.padding(horizontal = 2.dp),
            )
        }
    }
    filter?.let { (who, f) -> FilterSheet(who, f) { filter = null } }
    deleting?.let { rule ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            properties = SafeDialog,
            title = { Text("Delete this rule?") },
            text = {
                Text(
                    when (rule.kind) {
                        Rule.Made.APPS -> "Its apps then do what their group does, or all other apps."
                        Rule.Made.GROUP -> "The group stays. In this profile its apps then do what all other apps do."
                        Rule.Made.SITES -> "These sites then go like all other sites."
                        else -> "It is gone for good."
                    },
                )
            },
            confirmButton = {
                GhostButton(onClick = {
                    Store.removeRule(rule)
                    deleting = null
                }) { Text("Delete", color = StatusColors.Bad) }
            },
            dismissButton = { GhostButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
    ofTunnel?.let { r -> if (r.exception == null) ExitSheet(r.tunnel!!, vault) { ofTunnel = null } else TunnelRuleSheet(r.tunnel!!, r.exception) { ofTunnel = null } }
}

/** The name of a part of the list, how many rules it has, and what they have in common. A tap folds it. */
@Composable
private fun SectionHead(s: RuleSection, count: Int, shut: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = if (shut) "Show these rules" else "Hide these rules", role = Role.Button, onClick = onClick).padding(start = 4.dp, end = 4.dp, top = 10.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text("${s.title} · $count", fontWeight = FontWeight.SemiBold, fontSize = Ds.textMeta)
            if (!shut) Text(s.about, fontSize = Ds.textMeta, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(if (shut) TnIcons.ChevronDown else TnIcons.ChevronUp, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** One rule: its place in the list, who it is about, where to, and the way out. */
@Composable
private fun RuleRow(place: Int, rule: Rule, vault: Vault, st: GeoStatus?, canUp: Boolean = false, canDown: Boolean = false, onDelete: (() -> Unit)? = null, handle: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val who = ruleWho(rule, vault)
    val icons = rule.group?.apps?.toList() ?: rule.apps
    val where = rule.filter?.label ?: rule.own?.displayName ?: rule.site?.let(::ruleTitle) ?: rule.near?.title
    val more = when {
        rule.own != null -> ownSummary(rule.own!!)
        rule.site != null && rule.site != SiteRules.IR_SITES -> listSummary(st)
        rule.near != null -> vault.nearSummary(rule.near!!)
        rule.group != null -> if (icons.size == 1) "1 app" else "${icons.size} apps"
        else -> null
    }
    Panel(onClick = onClick, spacing = 1.dp, padding = PaddingValues(start = 10.dp, end = 12.dp, top = 9.dp, bottom = 9.dp)) {
        Row(Modifier.alpha(if (rule.on) 1f else 0.55f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("$place", Modifier.widthIn(min = 16.dp), fontSize = Ds.textMeta, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (rule.tunnel != null) WayIcon(TnIcons.Servers, MaterialTheme.colorScheme.primary)
            else if (icons.isEmpty()) WayIcon(TnIcons.Apps, MaterialTheme.colorScheme.onSurfaceVariant)
            else AppIconStack(icons.take(2), max = 2, size = 30.dp)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(who, Modifier.weight(1f, fill = false), fontWeight = FontWeight.Medium, fontSize = Ds.textName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (rule.tunnel != null) Tag("Tunnel")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("to", fontSize = Ds.textMeta, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(where ?: "anywhere", fontSize = Ds.textMeta, color = if (where == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (more != null) Text(more, fontSize = Ds.textMeta, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (st?.error != null && !st.updating) Text("Download failed: ${st.error}", fontSize = Ds.textMeta, color = StatusColors.Bad)
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                if (rule.on) Tag(wayName(rule, vault), targetTone(rule.way), modifier = Modifier.widthIn(max = if (handle != null && rule.hasSwitch) 84.dp else 124.dp)) else Tag("Off")
                NetTag(rule.net)
            }
            if (rule.hasSwitch) Toggle(rule.on, { Store.setRuleOn(rule, it) }, Modifier.semantics { contentDescription = "Use the rule for ${where ?: who}" })
            if (onDelete != null) IconAction(TnIcons.Trash, "Delete the rule for ${where ?: who}", onDelete, size = Ds.controlSmall)
            handle?.invoke()
            if (canUp || canDown) Column {
                if (canUp) IconAction(TnIcons.ChevronUp, "Move ${where ?: who} up", { Store.moveOwnRule(rule.own!!.id, -1) }, size = Ds.controlSmall) else Box(Modifier.size(Ds.controlSmall))
                if (canDown) IconAction(TnIcons.ChevronDown, "Move ${where ?: who} down", { Store.moveOwnRule(rule.own!!.id, 1) }, size = Ds.controlSmall) else Box(Modifier.size(Ds.controlSmall))
            }
        }
    }
}

/** Whose traffic [rule] is about. */
@Composable
private fun ruleWho(rule: Rule, vault: Vault): String = when {
    rule.tunnel != null -> vault.titleOf(rule.tunnel!!)
    rule.group != null -> rule.group!!.name
    rule.everyone -> "Everyone"
    else -> rule.apps.take(2).map { appName(it) }.joinToString(", ") + if (rule.apps.size > 2) " and ${rule.apps.size - 2} more" else ""
}

/** What to call [rule] where it is moved. */
private fun ruleName(rule: Rule, vault: Vault): String =
    rule.own?.displayName ?: rule.site?.let(::ruleTitle) ?: rule.near?.title ?: rule.group?.name ?: "the rule for ${rule.apps.size} apps"

/** The rules that send sites to [target]: a connection's id, or what [AppRoutes] and [SiteRules] have for it. [onApps] opens the apps that go there. */
@Composable
fun SitesScreen(target: String, onBack: () -> Unit, onOpen: (String) -> Unit, onOwn: (String) -> Unit, onAdd: () -> Unit, onApps: (() -> Unit)?) {
    val vault by Store.vault.collectAsState()
    val own = vault.ownRulesTo(target)
    val listed = vault.rulesTo(target)
    val title = when (target) {
        AppRoutes.DIRECT -> "Sites that go direct"
        AppRoutes.BLOCK -> "Blocked sites"
        SiteRules.VPN -> "Sites that use the VPN"
        else -> "Sites for ${targetName(target, vault)}"
    }
    Scaffold(containerColor = MaterialTheme.colorScheme.background, topBar = { BackTopBar(title, onBack) }) { pad ->
        LazyColumn(
            contentPadding = PaddingValues(start = Ds.screen, end = Ds.screen, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(Ds.gapM),
        ) {
            item { Muted(if (own.isEmpty() && listed.isEmpty()) "No rule sends sites here." else "Tap one to change where its sites go. This holds while the VPN is on.") }
            items(own, key = { "own-${it.id}" }) { r -> LinkRow(r.displayName, ownSummary(r)) { onOwn(r.id) } }
            items(listed, key = { it }) { key -> LinkRow(ruleTitle(key), if (SiteRules.isCountry(key)) "Country" else if (key == SiteRules.IR_SITES) "Domain ending" else "Service") { onOpen(key) } }
            item { TonalButton(onClick = onAdd, modifier = Modifier.fillMaxWidth()) { Text("Add a rule") } }
            if (onApps != null) item { LinkRow("Apps", "Choose apps that go this way as well", onApps) }
        }
    }
}

/** Pick the service or country of a new rule, or go on to type addresses in. */
@Composable
fun AddRuleScreen(onBack: () -> Unit, onPick: (String) -> Unit, onOwn: () -> Unit, onGroup: (String?) -> Unit = {}) {
    val vault by Store.vault.collectAsState()
    // Who it is about: everyone, some apps, or a group.
    var from by remember { mutableIntStateOf(0) }
    // Where to: certain sites and addresses, or anywhere.
    var to by remember { mutableIntStateOf(0) }
    var tab by remember { mutableIntStateOf(0) }
    var filtering by remember { mutableStateOf(false) }
    val tunnels = vault.tunnels.filter { it.givesInternet }
    var tunnel by remember { mutableStateOf<PortTunnel?>(null) }
    var query by remember { mutableStateOf("") }
    val keys = remember(tab, query) {
        val q = query.trim()
        (if (tab == 0) SiteRules.SERVICES.map { it.key } else SiteRules.countries)
            .filter { SiteRules.name(it).contains(q, ignoreCase = true) || SiteRules.isCountry(it) && it.equals(q, ignoreCase = true) }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { BackTopBar("Add a rule", onBack) },
    ) { pad ->
        Column(Modifier.padding(top = pad.calculateTopPadding()).imePadding()) {
            Column(Modifier.padding(horizontal = Ds.screen, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(Ds.gapM)) {
                Caption("From", Modifier.padding(start = 2.dp))
                Segmented(listOfNotNull("Everyone", "Apps", "A group", if (tunnels.isNotEmpty()) "A tunnel" else null), from, { from = it })
                Caption("To", Modifier.padding(start = 2.dp))
                Segmented(listOf("Sites and addresses", "Anywhere"), to, { to = it })
                if (to == 0 && from == 0) Panel(onClick = onOwn, color = Fill.active) {
                    ListRow("IP addresses or sites of your own", "Ranges like 10.20.0.0/16, addresses and names you type in")
                }
                if (to == 0 && from < 2) Panel(onClick = { filtering = true }, color = Fill.active) {
                    ListRow("One site, by port or by app", "Such as SSH to example.com through the VPN, and its web pages direct")
                }
                if (to == 0 && from == 1) Muted("A list or a country is a rule for everyone. For one app, name the site or the port, and choose \"One app\" at the end of that form.", Modifier.padding(horizontal = 2.dp))
                if (to == 0 && from == 2) Muted("A group goes one way for everything that it sends. Choose \"Anywhere\".", Modifier.padding(horizontal = 2.dp))
                if (from == TUNNEL) {
                    tunnels.forEach { t -> Panel(onClick = { tunnel = t }) { ListRow(vault.titleOf(t), "Now to anywhere: ${vault.exitName(t.exit)}") } }
                    Muted("A server that gets its internet from here. Rules for everyone don't count for it, only its own.", Modifier.padding(horizontal = 2.dp))
                }
                if (to == 0 && from == 0 && SiteRules.IR_SITES !in vault.rules) Panel(onClick = { onPick(SiteRules.IR_SITES) }) {
                    ListRow("Every .ir site", "All names under .ir, also those hosted abroad")
                }
                if (to == 0 && from == 0) Segmented(listOf("Services", "Countries"), tab, { tab = it })
                if (to == 0 && from == 0) Field(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(if (tab == 0) "Search services" else "Search countries") },
                    trailingIcon = {
                        if (query.isNotEmpty()) IconAction(TnIcons.Close, "Clear", { query = "" }, size = Ds.controlSmall)
                        else Icon(TnIcons.Search, null, modifier = Modifier.size(18.dp))
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (to == 1) Column(
                Modifier.verticalScroll(rememberScrollState()).padding(start = Ds.screen, end = Ds.screen, top = 6.dp, bottom = pad.calculateBottomPadding() + 24.dp),
                verticalArrangement = Arrangement.spacedBy(Ds.gapM),
            ) {
                when (from) {
                    0 -> {
                        EverythingElse(vault.currentRoutes)
                        Muted("What no other rule is about goes this way.", Modifier.padding(horizontal = 2.dp))
                    }
                    1 -> AppRuleForm(vault, onBack)
                    TUNNEL -> {}
                    else -> {
                        vault.groups.forEach { g ->
                            Panel(onClick = { onGroup(g.id) }) { ListRow(g.name.ifEmpty { "Group" }, if (g.apps.size == 1) "1 app" else "${g.apps.size} apps") }
                        }
                        Panel(onClick = { onGroup(null) }, color = Fill.active) { ListRow("New group", "Apps that go the same way, in every profile") }
                        Muted("Where a group goes is chosen in each profile, under Profiles.", Modifier.padding(horizontal = 2.dp))
                    }
                }
            }
            else if (from == 0) LazyColumn(
                contentPadding = PaddingValues(start = Ds.screen, end = Ds.screen, top = 2.dp, bottom = pad.calculateBottomPadding() + 24.dp),
                verticalArrangement = Arrangement.spacedBy(Ds.gapS),
            ) {
                items(keys, key = { it }) { key ->
                    val target = vault.rules[key]
                    Panel(onClick = { onPick(key) }, color = if (target != null) Fill.active else Fill.panel) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(ruleTitle(key), fontSize = Ds.textName, modifier = Modifier.weight(1f))
                            if (target != null) Tag(targetName(target, vault), targetTone(target), modifier = Modifier.widthIn(max = 130.dp))
                        }
                    }
                }
                if (keys.isEmpty()) item { Muted("Nothing matches \"$query\"") }
            }
        }
    }
    if (filtering) FilterSheet(AppRoutes.EVERY, null) { filtering = false }
    tunnel?.let { t -> if (to == 1) ExitSheet(t, vault) { tunnel = null } else TunnelRuleSheet(t, null) { tunnel = null } }
}

/** In the choice of who a new rule is about. */
private const val TUNNEL = 3

private const val SHOWN_APPS = 8

/**
 * A rule for some apps and all that they send: the way out, what network they are kept to, and who they are.
 * What each of the apps had of these before is replaced.
 */
@Composable
private fun AppRuleForm(vault: Vault, onDone: () -> Unit) {
    val ctx = LocalContext.current
    var way by remember { mutableStateOf(SiteRules.VPN) }
    var net by remember { mutableStateOf(NetPin.ANY) }
    var vpnOnly by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf(emptySet<String>()) }
    var query by remember { mutableStateOf("") }
    val apps by produceState<List<AppInfo>?>(null) {
        value = withContext(Dispatchers.IO) { InstalledApps.list(ctx).filter { it.pkg !in AppRoutes.ALWAYS_OUTSIDE } }
    }
    val inVpn = way != AppRoutes.DIRECT && way != AppRoutes.BLOCK

    Caption("Goes out by", Modifier.padding(start = 2.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        (listOf(SiteRules.VPN) + vault.shownProfiles.map { it.id } + listOf(AppRoutes.DIRECT, AppRoutes.BLOCK)).forEach { t ->
            Pill(if (t == SiteRules.VPN) "VPN" else targetName(t, vault), t == way) { way = t }
        }
    }
    if (way != AppRoutes.BLOCK) {
        Caption("Only over this network", Modifier.padding(start = 2.dp, top = 6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill(ANY_NETWORK, net == NetPin.ANY) { net = NetPin.ANY }
            listOf(NetPin.WIFI, NetPin.MOBILE, NetPin.LAN).forEach { n -> Pill(n.title, net == n) { net = n } }
            if (inVpn) Pill("VPN only", vpnOnly) { vpnOnly = !vpnOnly }
        }
        Muted(
            (if (net == NetPin.ANY) "Whatever network the phone is on." else "Over ${net.words} or not at all: while that is gone, these apps are blocked.") +
                if (inVpn && vpnOnly) " Through the VPN or not at all, also while the VPN is off for the rest." else "",
            Modifier.padding(horizontal = 2.dp),
        )
    }

    Caption(if (chosen.isEmpty()) "Apps" else if (chosen.size == 1) "1 app" else "${chosen.size} apps", Modifier.padding(start = 2.dp, top = 6.dp))
    SearchField(query, "Search apps") { query = it }
    val all = apps.orEmpty()
    // Those that are chosen stay in sight, whatever is typed.
    val shown = all.filter { it.pkg in chosen } + all.filter { it.pkg !in chosen && (query.isBlank() || it.label.contains(query.trim(), ignoreCase = true)) }
    if (shown.isNotEmpty()) Rows(shown.take(maxOf(SHOWN_APPS, chosen.size + 4)).map { a ->
        {
            val on = a.pkg in chosen
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { chosen = if (on) chosen - a.pkg else chosen + a.pkg }.heightIn(min = 48.dp).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AppIcon(a.pkg, 28.dp)
                Text(a.label, Modifier.weight(1f), fontSize = Ds.textBody, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (on) Icon(TnIcons.Check, "Chosen", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            }
        }
    })
    if (shown.size > maxOf(SHOWN_APPS, chosen.size + 4)) Muted("More apps. Type a part of the name.", Modifier.padding(horizontal = 2.dp))
    PrimaryButton(
        onClick = {
            Store.putAppRule(chosen, way, if (way == AppRoutes.BLOCK) NetPin.ANY else net, vpnOnly = inVpn && vpnOnly)
            onDone()
        },
        enabled = chosen.isNotEmpty(), modifier = Modifier.fillMaxWidth(),
    ) { Text("Save") }
}

/** Where the sites of [key] go. A tap is saved at once; the VPN picks it up by itself. */
@Composable
fun RuleScreen(key: String, onBack: () -> Unit, onDns: () -> Unit) {
    val vault by Store.vault.collectAsState()
    val status by GeoRules.status.collectAsState()
    val current = vault.rules[key]
    val st = status[key]
    // Keyhan leads to a company network with its own DNS, so it takes apps but not sites.
    val profiles = vault.shownProfiles.filterNot { it.isKeyhan }

    fun choose(target: String) {
        if (target == current) return
        Store.setRule(key, target)
        GeoRules.sync(onlyMissing = true)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            BackTopBar(ruleTitle(key), onBack) {
                if (current != null) IconAction(TnIcons.Trash, "Remove this rule", {
                    Store.setRule(key, null)
                    onBack()
                }, tint = StatusColors.Bad)
            }
        },
    ) { pad ->
        LazyColumn(
            contentPadding = PaddingValues(
                start = Ds.screen, end = Ds.screen,
                top = pad.calculateTopPadding() + 4.dp,
                bottom = pad.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(Ds.gapM),
        ) {
            item { Muted(if (current == null) "Choose where its sites go while the VPN is on." else "Where its sites go while the VPN is on.") }
            item { TargetRow("Direct", "The phone's own internet, without the VPN", current == AppRoutes.DIRECT) { choose(AppRoutes.DIRECT) } }
            item { TargetRow("VPN connection", "The connection started as VPN, even if a wider rule says otherwise", current == SiteRules.VPN) { choose(SiteRules.VPN) } }
            item { TargetRow("Blocked", "Nobody gets there while the VPN is on", current == AppRoutes.BLOCK) { choose(AppRoutes.BLOCK) } }
            if (profiles.isNotEmpty()) item { Caption("A connection of its own", Modifier.padding(start = 4.dp, top = 6.dp)) }
            items(profiles, key = { it.id }) { p ->
                TargetRow(p.displayName, p.kindLabel(), current == p.id) { choose(p.id) }
            }
            if (profiles.isNotEmpty()) item {
                Muted("It starts and stops with the VPN and runs next to it. If it is down, these sites are blocked rather than sent another way.")
            }
            if (SiteRules.isCountry(key) && key != SiteRules.IRAN && vault.dnsIsRemote) item {
                Note(
                    "With DNS at the far end, only the names of sites are known, not their addresses, so this country's sites under " +
                        "names like .com are missed. Choose DNS servers of your own to catch them.",
                    action = { GhostButton(onClick = onDns) { Text("DNS") } },
                )
            }
            if (key == SiteRules.IR_SITES) item {
                Muted("Every name under .ir, wherever the site is hosted. For these, this rule wins over the one for Iran.")
            } else if (current != null) item {
                Muted(
                    listSummary(st) + if (st != null && st.updatedAt > 0 && !st.updating) {
                        " · updated " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(st.updatedAt))
                    } else "",
                )
            }
            if (current != null && st?.error != null && !st.updating) item {
                Note("The list could not be downloaded: ${st.error}", Tone.Bad, action = {
                    GhostButton(onClick = { GeoRules.sync() }) { Text("Try again") }
                })
            }
        }
    }
}

private fun ownSummary(r: OwnRule): String {
    val ranges = r.sites.count { SiteText.range(it) != null }
    val names = r.sites.size - ranges
    return listOfNotNull(
        "$ranges IP ${if (ranges == 1) "range" else "ranges"}".takeIf { ranges > 0 },
        "$names ${if (names == 1) "site" else "sites"}".takeIf { names > 0 },
        r.sites.take(3).joinToString(", ").takeIf { r.name.isNotBlank() },
    ).joinToString(" · ")
}

/** Addresses and sites that the user types in, and where they go. */
@Composable
fun OwnRuleScreen(id: String?, onBack: () -> Unit) {
    val vault by Store.vault.collectAsState()
    val saved = remember { vault.ownRules.firstOrNull { it.id == id } }
    var name by remember { mutableStateOf(saved?.name.orEmpty()) }
    var text by remember { mutableStateOf(saved?.sites.orEmpty().joinToString("\n")) }
    var target by remember { mutableStateOf(saved?.target ?: if (vault.restDirect) SiteRules.VPN else AppRoutes.DIRECT) }
    val parsed = remember(text) { SiteText.parse(text) }

    fun save() {
        Store.putOwnRule((saved ?: OwnRule()).copy(name = name.trim(), sites = parsed.sites, target = target))
        onBack()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            BackTopBar(if (saved == null) "New list" else saved.displayName, onBack) {
                if (saved != null) IconAction(TnIcons.Trash, "Delete this list", {
                    Store.deleteOwnRule(saved.id)
                    onBack()
                }, tint = StatusColors.Bad)
                PrimaryButton(onClick = { save() }, enabled = parsed.sites.isNotEmpty() && parsed.bad.isEmpty()) { Text("Save") }
            }
        },
    ) { pad ->
        LazyColumn(
            modifier = Modifier.imePadding(),
            contentPadding = PaddingValues(
                start = Ds.screen, end = Ds.screen,
                top = pad.calculateTopPadding() + 4.dp,
                bottom = pad.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(Ds.gapM),
        ) {
            item { Field(name, { name = it }, label = { Text("Name (optional)") }, placeholder = { Text("Office network") }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
            item {
                Field(
                    text, { text = it },
                    label = { Text("IP addresses, ranges and sites") },
                    placeholder = { Text("10.20.0.0/16\n5.6.7.8-5.6.7.20\nexample.com") },
                    textStyle = TextStyle(fontFamily = Mono, fontSize = 13.sp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp),
                )
            }
            if (parsed.bad.isNotEmpty()) item {
                Note("Not an IPv4 address, a range or a site: " + parsed.bad.take(5).joinToString(", "), Tone.Bad)
            }
            item { Muted("Separate them with new lines, spaces or commas. A site stands for everything under it too: example.com is also www.example.com. This is for all ports. For some ports of a site only, add a filter.") }
            item { Caption("Where they go while the VPN is on", Modifier.padding(start = 4.dp, top = 6.dp)) }
            item { TargetRow("VPN connection", "The connection started as VPN", target == SiteRules.VPN) { target = SiteRules.VPN } }
            item { TargetRow("Direct", "Not through the VPN: the phone's own internet", target == AppRoutes.DIRECT) { target = AppRoutes.DIRECT } }
            item { TargetRow("Blocked", "Nobody gets there while the VPN is on", target == AppRoutes.BLOCK) { target = AppRoutes.BLOCK } }
            if (vault.shownProfiles.isNotEmpty()) item { Caption("A connection of its own", Modifier.padding(start = 4.dp, top = 6.dp)) }
            items(vault.shownProfiles, key = { it.id }) { p -> TargetRow(p.displayName, p.kindLabel(), target == p.id) { target = p.id } }
            if (vault.shownProfiles.isNotEmpty()) item {
                Muted("It starts and stops with the VPN and runs next to it. If it is down, these addresses are blocked rather than sent another way.")
            }
        }
    }
}

private val Vault.dnsIsRemote: Boolean
    get() = effectiveDns.route == DnsRoute.REMOTE

@Composable
private fun TargetRow(title: String, subtitle: String, on: Boolean, onClick: () -> Unit) {
    Panel(onClick = onClick, color = if (on) Fill.active else Fill.panel, padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
        ListRow(title, subtitle, trailing = { CheckMark(on) })
    }
}

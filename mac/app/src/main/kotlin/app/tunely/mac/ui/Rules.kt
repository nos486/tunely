package app.tunely.mac.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.alpha
import app.tunely.data.Filter
import app.tunely.data.Rule
import app.tunely.data.RuleSection
import app.tunely.data.section
import app.tunely.data.deletable
import app.tunely.data.movable
import androidx.compose.foundation.clickable
import androidx.compose.material3.Icon
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.ui.semantics.Role
import app.tunely.data.firewallRules
import app.tunely.data.hasSwitch
import app.tunely.data.nearSummary
import app.tunely.data.rest
import app.tunely.data.withGroup
import app.tunely.data.withRest
import app.tunely.mac.MacApps
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.tunely.data.AppRoutes
import app.tunely.data.DnsRoute
import app.tunely.data.ExitIp
import app.tunely.data.OwnRule
import app.tunely.data.PortTunnel
import app.tunely.data.Profile
import app.tunely.data.SiteRules
import app.tunely.data.SiteText
import app.tunely.data.Store
import app.tunely.data.Vault
import app.tunely.geo.GeoRules
import app.tunely.geo.GeoStatus
import app.tunely.mac.Os
import app.tunely.mac.Tunnels
import app.tunely.ui.Reorderable
import app.tunely.ui.TnIcons
import app.tunely.ui.exitName
import app.tunely.ui.titleOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private fun title(key: String): String = if (SiteRules.isCountry(key)) "${ExitIp("", key.uppercase()).flag}  ${SiteRules.name(key)}" else SiteRules.name(key)

internal fun targetName(target: String, vault: Vault): String = when (target) {
    AppRoutes.DIRECT -> "Direct"
    AppRoutes.BLOCK -> "Blocked"
    SiteRules.VPN -> "Through the VPN"
    else -> vault.profiles.firstOrNull { it.id == target }?.displayName ?: "Deleted connection"
}

/** [own] is for a list the user typed in: only that can lead to Keyhan, a company network with its own DNS. */
internal fun targets(vault: Vault, own: Boolean): List<Profile> = vault.shownProfiles.filter { Tunnels.supported(it) && (own || !it.isKeyhan) }

private fun targetChoices(vault: Vault, own: Boolean, chosen: String?, onChoose: (String) -> Unit): List<MenuChoice?> = listOf(
    MenuChoice("Direct", "Not through the VPN", chosen = chosen == AppRoutes.DIRECT) { onChoose(AppRoutes.DIRECT) },
    MenuChoice("Through the VPN", "The connection with this ${Os.DEVICE}'s traffic", chosen = chosen == SiteRules.VPN) { onChoose(SiteRules.VPN) },
    MenuChoice("Blocked", "Goes nowhere, with the VPN and without it", chosen = chosen == AppRoutes.BLOCK) { onChoose(AppRoutes.BLOCK) },
    null,
) + targets(vault, own).map { p -> MenuChoice(p.displayName, "Runs next to the VPN for this", chosen = chosen == p.id) { onChoose(p.id) } }

/** The button of the page of rules. */
@Composable
internal fun AddRule(actions: Actions) {
    var open by remember { mutableStateOf(false) }
    Action("Add a rule", strong = true, icon = TnIcons.Plus) { open = true }
    if (open) NewRuleSheet(actions) { open = false }
}

/**
 * A new rule, in the order that it is read: who it is from, where it goes to, and the way out. Each choice leads to
 * the form that makes just that kind of rule.
 */
@Composable
internal fun NewRuleSheet(actions: Actions, onClose: () -> Unit) {
    val vault by Store.vault.collectAsState()
    val cards = rememberCards().orEmpty().sortedBy { it.kind }
    var from by remember { mutableStateOf(Sender.EVERYONE) }
    val apps = from == Sender.APPS
    val tunnels = vault.tunnels.filter { it.givesInternet && !it.bridge }
    var tunnel by remember { mutableStateOf<PortTunnel?>(null) }
    var anywhere by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var filtering by remember { mutableStateOf(false) }
    /** Opens the list where the apps of this way are ticked. */
    fun pick(target: String) {
        onClose()
        actions.picking = target
    }
    if (adding) return AddSheet(vault, onClose) { key, target ->
        onClose()
        actions.save { Store.setRule(key, target) }
    }
    if (filtering) return FilterSheet(AppRoutes.EVERY, null, "", actions, onClose)
    val chosen = tunnel
    if (chosen != null) return TunnelRuleSheet(chosen, null, actions, onClose)
    Sheet("New rule", onClose, { Action("Cancel", onClick = onClose) }) {
        Note("From")
        Choice(listOfNotNull(Sender.EVERYONE to "Everyone", Sender.APPS to "Apps", if (tunnels.isNotEmpty()) Sender.TUNNEL to "A tunnel" else null), from) { from = it }
        Note("To")
        Choice(listOf(false to "Sites and addresses", true to "Anywhere"), anywhere) { anywhere = it }
        when {
            from == Sender.TUNNEL -> {
                tunnels.forEach { t ->
                    if (anywhere) Setting(vault.titleOf(t), "To anywhere, but for its other rules") { ExitButton(vault, t, t.exit) { way -> actions.save { Store.changeTunnel(t.id) { it.withExit(way) } } } }
                    else Option(vault.titleOf(t), "Now to anywhere: ${vault.exitName(t.exit)}", false, { WayIcon(TnIcons.Servers, accent, 26.dp) }) { tunnel = t }
                }
                Note("A server that gets its internet from here. Rules for everyone don't count for it, only its own.")
            }
            !anywhere -> {
                Option("One site, by port or by app", if (apps) "Choose \"One app\" at the end of its form" else "Such as SSH to example.com through the VPN, and its web pages direct", false, { WayIcon(TnIcons.Shield, accent, 26.dp) }) { filtering = true }
                if (apps) Note("A list or a country is a rule for everyone. For one app, name the site or the port.")
                else {
                    Option("IP addresses or sites", "Ranges and names that you type in", false, { WayIcon(TnIcons.Edit, accent, 26.dp) }) {
                        onClose()
                        actions.open(Over.OwnList(null))
                    }
                    Option("A service or a country", "Such as YouTube, or sites in Iran", false, { WayIcon(TnIcons.Globe, accent, 26.dp) }) { adding = true }
                    if (SiteRules.IR_SITES !in vault.rules) Option("Every .ir site", "All names under .ir, also those hosted abroad", false, { WayIcon(TnIcons.Globe, accent, 26.dp) }) {
                        onClose()
                        actions.save { Store.setRule(SiteRules.IR_SITES, AppRoutes.DIRECT) }
                    }
                }
            }
            !apps -> Note("What no other rule is about goes the way of \"Everything else\", at the end of the list of rules.")
            else -> {
                Note("Goes out by. Then tick the apps.")
                Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Option("The VPN", "The connection with this ${Os.DEVICE}'s traffic", false, { WayIcon(TnIcons.Lock, accent, 26.dp) }) { pick(SiteRules.VPN) }
                    Option("VPN only", "Through the VPN or not at all, also while it is off for the rest", false, { WayIcon(TnIcons.Lock, accent, 26.dp) }) { pick(AppRoutes.VPN_ONLY) }
                    targets(vault, own = false).forEach { p -> Option(p.displayName, "Runs next to the VPN for these apps", false, { WayIcon(TnIcons.Route, accent, 26.dp) }) { pick(p.id) } }
                    Option("Direct", "Around the VPN, over any network", false, { WayIcon(TnIcons.Globe, Status.Good, 26.dp) }) { pick(AppRoutes.DIRECT) }
                    // Each network is a way out of its own. Another gateway in it is chosen on the page of the app.
                    cards.forEach { c ->
                        Option("Direct, over ${c.title} only", listOf(c.name, c.address).joinToString(", ") + if (c.gateway == null) ", leads to no internet" else "", false, { WayIcon(TnIcons.Cable, Status.Good, 26.dp) }) { pick(targetOf(c.exit())) }
                    }
                    Option("Blocked", "No internet, with the VPN and without it", false, { WayIcon(TnIcons.Close, Status.Bad, 26.dp) }) { pick(AppRoutes.BLOCK) }
                }
            }
        }
    }
}

/** Who a new rule is about. */
private enum class Sender { EVERYONE, APPS, TUNNEL }

/** What a rule's way is called on its tag. */
private fun wayName(rule: Rule, vault: Vault): String = when {
    rule.way == Filter.ALLOW -> "Allowed"
    rule.vpnOnly && rule.way == SiteRules.VPN -> "VPN only"
    rule.way == SiteRules.VPN -> "VPN"
    else -> targetName(rule.way, vault) + if (rule.vpnOnly) ", VPN only" else ""
}

@Composable
private fun wayColor(way: String): Color = when (way) {
    AppRoutes.DIRECT, Filter.ALLOW -> Status.Good
    AppRoutes.BLOCK -> Status.Bad
    else -> accent
}

/** Where the apps of a rule are picked: see [PickAppsSheet]. */
private fun pickerOf(rule: Rule): String = rule.exit?.let(::targetOf) ?: if (rule.vpnOnly) AppRoutes.VPN_ONLY else rule.way

/**
 * Every rule of the firewall in one list, the one that wins first: who, where to, and the way out. Each is changed
 * where it stands, or with its pencil.
 */
@Composable
internal fun RulesPart(actions: Actions) {
    val vault by Store.vault.collectAsState()
    val status by GeoRules.status.collectAsState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(vault.listedSites) { GeoRules.sync(onlyMissing = true) }
    val busy = vault.listedSites.any { status[it]?.updating == true }
    val rules = vault.firewallRules()
    val p = vault.currentRoutes
    /** The filter that is being changed, and whose it is. */
    var filter by remember { mutableStateOf<Pair<String, Filter>?>(null) }
    /** The rule of a tunnel that is being changed. */
    var ofTunnel by remember { mutableStateOf<Rule?>(null) }

    /** The parts of the list that are shut. */
    var folded by remember { mutableStateOf(emptySet<RuleSection>()) }
    val lists = rules.mapNotNull { it.own?.id }
    /** The user is putting the rules in an order of their own, or has done so. Then those rules stand in one list. */
    var ordering by remember { mutableStateOf(false) }
    val own = ordering || vault.ruleOrder.isNotEmpty()
    val free = rules.filter { it.movable }

    Scrolling {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) { Note("Who, where to, and the way out. Upper rules win. " + (if (own) "" else "The parts come in the order that the firewall checks them, and in a part the narrower rule is first. ") + "Click a part to fold it.") }
            if (!own && free.size > 1) Action("Change the order") { ordering = true }
        }
        Panel(padding = PaddingValues(0.dp)) {
            Column {
                RuleLine(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), "", { Note("From") }, { Note("To") }) { Note("Goes out by") }
                @Composable
                fun line(i: Int, rule: Rule, handle: (@Composable () -> Unit)?) {
                    Line()
                    val st = rule.site?.let { status[it] }
                    val where = rule.filter?.label ?: rule.own?.displayName ?: rule.site?.let(::title) ?: rule.near?.title
                    val dim = if (rule.on) 1f else 0.5f
                    RuleLine(
                        Modifier.padding(horizontal = 16.dp, vertical = 9.dp), "${i + 1}",
                        from = {
                            val g = rule.group
                            val icons = g?.apps?.toList() ?: rule.apps
                            Row(Modifier.alpha(dim), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                if (rule.tunnel != null) WayIcon(TnIcons.Servers, accent, 26.dp) else if (icons.isEmpty()) WayIcon(TnIcons.Apps, muted, 26.dp) else Box(Modifier.width((28 * minOf(icons.size, 3) + if (icons.size > 3) 22 else 0).dp)) { AppIconStack(icons, max = 3, size = 24.dp) }
                                Column {
                                    Text(
                                        g?.name ?: rule.tunnel?.let(vault::titleOf) ?: if (rule.everyone) "Everyone" else rule.apps.take(2).joinToString(", ") { MacApps.name(it) } + if (rule.apps.size > 2) " and ${rule.apps.size - 2} more" else "",
                                        fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                    if (rule.tunnel != null) Note("Tunnel", lines = 1)
                                    if (g != null) Note(if (icons.size == 1) "1 app" else "${icons.size} apps", lines = 1)
                                }
                            }
                        },
                        to = {
                            Column(Modifier.alpha(dim)) {
                                if (where == null) Note("Anywhere") else Text(where, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                rule.own?.let { Note(ownSummary(it), lines = 1) }
                                rule.near?.let { Note(vault.nearSummary(it), lines = 2) }
                                if (rule.site != null && rule.site != SiteRules.IR_SITES) Note(summary(st), if (st?.error != null && !st.updating) Status.Bad else muted, lines = 1)
                            }
                        },
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                when (rule.kind) {
                                    Rule.Made.TUNNEL -> ExitButton(vault, rule.tunnel!!, rule.way, block = rule.exception != null, dim = !rule.on) { way ->
                                        actions.save { Store.changeTunnel(rule.tunnel!!.id) { t -> rule.exception?.let { t.withRule(it.to(way)) } ?: t.withExit(way) } }
                                    }
                                    Rule.Made.LIST -> Target(vault, own = true, rule.way, dim = !rule.on) { way -> actions.save { Store.putOwnRule(rule.own!!.copy(target = way)) } }
                                    Rule.Made.SITES -> Target(vault, own = false, rule.way) { way -> actions.save { Store.setRule(rule.site!!, way) } }
                                    Rule.Made.GROUP -> Target(vault, own = true, rule.way) { way -> actions.save { Store.changeRoutes(p.id) { it.withGroup(rule.group!!.id, way) } } }
                                    else -> {
                                        Tag(wayName(rule, vault), if (rule.on) wayColor(rule.way) else muted)
                                        rule.exit?.let { Tag(it.title, accent) }
                                    }
                                }
                            }
                            when (rule.kind) {
                                Rule.Made.TUNNEL -> if (rule.exception != null) IconAction(TnIcons.Edit, "Edit") { ofTunnel = rule }
                                Rule.Made.FILTER -> IconAction(TnIcons.Edit, "Edit") { filter = (rule.apps.firstOrNull() ?: AppRoutes.EVERY) to rule.filter!! }
                                Rule.Made.LIST -> {
                                    // Of two lists that are alike the upper one decides, so these can be moved.
                                    if (lists.size > 1 && !own) {
                                        IconAction(TnIcons.ChevronUp, "Move up", enabled = lists.first() != rule.own!!.id) { actions.save { Store.moveOwnRule(rule.own!!.id, -1) } }
                                        IconAction(TnIcons.ChevronDown, "Move down", enabled = lists.last() != rule.own!!.id) { actions.save { Store.moveOwnRule(rule.own!!.id, 1) } }
                                    }
                                    IconAction(TnIcons.Edit, "Edit") { actions.open(Over.OwnList(rule.own!!.id)) }
                                }
                                Rule.Made.GROUP -> IconAction(TnIcons.Edit, "Edit ${rule.group!!.name}") { actions.group = rule.group }
                                Rule.Made.APPS -> IconAction(TnIcons.Edit, "Choose the apps") { actions.picking = pickerOf(rule) }
                                else -> {}
                            }
                            if (rule.deletable) IconAction(TnIcons.Trash, "Delete this rule") { actions.save { Store.removeRule(rule) } }
                            if (rule.hasSwitch) Switch(rule.on) { on -> actions.save { Store.setRuleOn(rule, on) } }
                            handle?.invoke()
                        }
                    }
                }
                rules.forEachIndexed { i, rule ->
                    if (own && rule.movable) return@forEachIndexed
                    val s = rule.section
                    val shut = s in folded
                    if (i == 0 || rules[i - 1].section != s) {
                        Line()
                        Row(
                            Modifier.fillMaxWidth().clickable(role = Role.Button) { folded = if (shut) folded - s else folded + s }.background(inset).padding(horizontal = 16.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(if (shut) TnIcons.ChevronDown else TnIcons.ChevronUp, if (shut) "Show these rules" else "Hide these rules", Modifier.size(14.dp), tint = muted)
                            Text("${s.title} · ${rules.count { it.section == s }}", fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1)
                            Box(Modifier.weight(1f)) { Note(s.about, lines = 1) }
                        }
                    }
                    if (shut) return@forEachIndexed
                    line(i, rule, null)
                }
                if (own && free.isNotEmpty()) {
                    Line()
                    Row(Modifier.fillMaxWidth().background(inset).padding(horizontal = 16.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Your order · ${free.size}", fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1)
                        Box(Modifier.weight(1f)) { Note("The first rule that is about something decides. Drag a rule by its handle", lines = 1) }
                        Action("Usual order") {
                            ordering = false
                            actions.save { Store.orderRules(emptyList()) }
                        }
                    }
                    Reorderable(free, { it.key }, { it.own?.displayName ?: it.site?.let(::title) ?: it.near?.title ?: it.group?.name ?: "the rule for ${it.apps.size} apps" }, { new -> actions.save { Store.orderRules(new.map { it.key }) } }, 30.dp) { at, rule, handle ->
                        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) { line(rules.size - free.size + at, rule, handle) }
                    }
                }
                Line()
                RuleLine(Modifier.padding(horizontal = 16.dp, vertical = 9.dp), "", { Text("Everything else", fontWeight = FontWeight.Medium) }, { Note("What no rule is about") }) {
                    Choice(listOf(SiteRules.VPN to "VPN", AppRoutes.DIRECT to "Direct", AppRoutes.BLOCK to "Blocked"), p.rest) { way -> if (way != p.rest) actions.save { Store.changeRoutes(p.id) { it.withRest(way) } } }
                }
            }
        }
        if (vault.listedSites.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) { Note("The lists of services and countries are updated once a week by themselves.") }
            Action(if (busy) "Updating…" else "Update lists", enabled = !busy) { scope.launch(Dispatchers.IO) { runCatching { GeoRules.updateAll() } } }
        }
        if (vault.effectiveDns.route == DnsRoute.REMOTE && vault.rules.keys.any { SiteRules.isCountry(it) && it != SiteRules.IRAN }) {
            Note("With DNS at the other end, sites of a country under names like .com are missed. Choose DNS servers of your own in the firewall's overview to catch them.")
        }
        Note("Blocking, and keeping an app to one network, hold with the VPN and without it. Where a rule sends traffic holds while the VPN is on. A tunnel goes only by its own rules, also while the VPN is off. A blocked app is blocked for everything, and a direct app goes direct for everything but its own filters. A connection chosen for a rule runs next to the VPN, and if it is down, its traffic is blocked rather than sent another way.")
    }
    filter?.let { (who, f) -> FilterSheet(who, f, "", actions) { filter = null } }
    ofTunnel?.let { r -> TunnelRuleSheet(r.tunnel!!, r.exception, actions) { ofTunnel = null } }
}

/** One line of the list in three columns, after its place in it. */
@Composable
private fun RuleLine(modifier: Modifier, place: String, from: @Composable () -> Unit, to: @Composable () -> Unit, way: @Composable () -> Unit) =
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.width(18.dp)) { Note(place) }
        Box(Modifier.weight(1f)) { from() }
        Box(Modifier.weight(1.2f)) { to() }
        Box(Modifier.weight(1.3f)) { way() }
    }

/** Services and countries without a rule, and where to send the one that is picked. */
@Composable
private fun AddSheet(vault: Vault, onClose: () -> Unit, onAdd: (String, String) -> Unit) {
    var search by remember { mutableStateOf("") }
    var countries by remember { mutableStateOf(false) }
    val found = remember(search, countries) {
        val q = search.trim()
        (if (countries) SiteRules.countries else SiteRules.SERVICES.map { it.key }).filter { it !in vault.rules && (q.isEmpty() || SiteRules.name(it).contains(q, ignoreCase = true)) }
    }
    Sheet("A rule for a service or a country", onClose, { Action("Cancel", onClick = onClose) }) {
        Choice(listOf(false to "Services", true to "Countries"), countries) { countries = it }
        Field("", search, { search = it }, Modifier.fillMaxWidth(), hint = "Search", icon = TnIcons.Search)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
            items(found, key = { it }) { key ->
                Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title(key), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    MenuOf({ targetChoices(vault, own = false, chosen = null) { onAdd(key, it) } }) { open -> Action("Send it…", onClick = open) }
                }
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
        r.sites.take(4).joinToString(", ").takeIf { r.name.isNotBlank() },
    ).joinToString("  ·  ")
}

private fun summary(st: GeoStatus?): String = when {
    st == null -> "Loading its list…"
    st.updating -> "Downloading its list…"
    st.error != null -> "Its list could not be downloaded: ${st.error}"
    else -> listOfNotNull("${st.domains} domains".takeIf { st.domains > 0 }, "${st.ipRanges} IP ranges".takeIf { st.ipRanges > 0 }).joinToString(", ").ifEmpty { "No list yet" }
}

@Composable
private fun Target(vault: Vault, own: Boolean, chosen: String, dim: Boolean = false, onChoose: (String) -> Unit) {
    val color: Color = if (dim) muted else if (chosen == AppRoutes.DIRECT) Status.Good else if (chosen == AppRoutes.BLOCK) Status.Bad else accent
    MenuOf({ targetChoices(vault, own, chosen, onChoose) }) { open -> Action(targetName(chosen, vault) + "  ▾", color = color, onClick = open) }
}

/** Addresses and sites that the user types in, and where they go. */
@Composable
fun OwnListPage(id: String?, actions: Actions) {
    val vault by Store.vault.collectAsState()
    val saved = remember { vault.ownRules.firstOrNull { it.id == id } }
    var name by remember { mutableStateOf(saved?.name.orEmpty()) }
    var text by remember { mutableStateOf(saved?.sites.orEmpty().joinToString("\n")) }
    var target by remember { mutableStateOf(saved?.target ?: if (vault.restDirect) SiteRules.VPN else AppRoutes.DIRECT) }
    val parsed = remember(text) { SiteText.parse(text) }

    PageFrame(if (saved == null) "New list" else saved.displayName, "IP addresses and sites", onBack = actions::back, actions = {
        if (saved != null) IconAction(TnIcons.Trash, "Delete", Status.Bad) {
            actions.confirm("Delete ${saved.displayName}?", "Its addresses then go where everything without a rule goes.", "Delete") {
                actions.save { Store.deleteOwnRule(saved.id) }
                actions.back()
            }
        }
        Action("Cancel") { actions.back() }
        Action("Save", strong = true, enabled = parsed.sites.isNotEmpty() && parsed.bad.isEmpty()) {
            actions.save {
                Store.putOwnRule((saved ?: OwnRule()).copy(name = name.trim(), sites = parsed.sites, target = target))
                actions.back()
            }
        }
    }) {
        Panel {
            Field("Name", name, { name = it }, Modifier.fillMaxWidth(), hint = "Optional, such as Office network")
            Field("IP addresses, ranges and sites", text, { text = it }, Modifier.fillMaxWidth(), hint = "10.20.0.0/16\n5.6.7.8-5.6.7.20\ncompany.com", lines = 7)
            if (parsed.bad.isNotEmpty()) Note("Not an IPv4 address, a range or a site: ${parsed.bad.take(5).joinToString(", ")}", Status.Bad)
            else if (parsed.sites.isNotEmpty()) Note(ownSummary(OwnRule(sites = parsed.sites)), Status.Good)
            Note("Separate them with new lines, spaces or commas. A site stands for everything under it too: company.com is also mail.company.com. This is for all ports. For some ports of a site only, add a filter.")
        }
        Caption("Where they go")
        Panel {
            Option("Through the VPN", "The connection with this ${Os.DEVICE}'s traffic", target == SiteRules.VPN) { target = SiteRules.VPN }
            Option("Direct", "Around the VPN, over this ${Os.DEVICE}'s own network", target == AppRoutes.DIRECT) { target = AppRoutes.DIRECT }
            Option("Blocked", "Nobody gets there, with the VPN and without it", target == AppRoutes.BLOCK) { target = AppRoutes.BLOCK }
            targets(vault, own = true).forEach { p -> Option("Through ${p.displayName}", "${p.address}. Runs next to the VPN for this", target == p.id) { target = p.id } }
        }
    }
}

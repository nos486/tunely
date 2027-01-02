package app.tunely.data

/**
 * One line of the firewall's list: who it is about, where to, and the way out. The list is a view of what is
 * saved in [AppRoutes], [Vault.ownRules] and [Vault.rules]: nothing is saved twice, and to change a line is to
 * change what it was made from.
 */
data class Rule(
    /** The same for as long as the rule is about the same thing. */
    val key: String,
    /** The apps it is about. Empty for everyone, or for the apps of [group]. */
    val apps: List<String> = emptyList(),
    /** The tunnel it is about: a server that gets its internet from here ([PortTunnel.givesInternet]). */
    val tunnel: PortTunnel? = null,
    /** Of [tunnel], the one of its rules that this is. Null for its [PortTunnel.exit]. */
    val exception: TunnelRule? = null,
    /** The group of apps it is about, whoever is in it. */
    val group: AppGroup? = null,
    /** Where to. All of them null: anywhere. Of [filter] only the place counts here: where it sends things is [way]. */
    val filter: Filter? = null,
    val own: OwnRule? = null,
    /** A key of [SiteRules]: a country, a service, or all of .ir. */
    val site: String? = null,
    /** Private addresses. */
    val near: Near? = null,
    /** A connection's id, [AppRoutes.DIRECT], [AppRoutes.BLOCK], [SiteRules.VPN], or [Filter.ALLOW]. */
    val way: String,
    /** With [way]: the only kind of network that the apps may use. */
    val net: NetPin = NetPin.ANY,
    /** With [AppRoutes.DIRECT], on a computer: the network and gateway that the apps go out by. */
    val exit: Exit? = null,
    /** The apps go through a VPN connection or nowhere, also while the VPN is off for all others. */
    val vpnOnly: Boolean = false,
    val on: Boolean = true,
) {
    val everyone: Boolean get() = apps.isEmpty() && group == null && tunnel == null
    val anywhere: Boolean get() = filter == null && own == null && site == null && near == null

    /** What kind of thing it was made from, which says how it is changed. */
    val kind: Made
        get() = when {
            tunnel != null -> Made.TUNNEL
            filter != null -> Made.FILTER
            own != null -> Made.LIST
            site != null -> Made.SITES
            near != null -> Made.NEAR
            group != null -> Made.GROUP
            else -> Made.APPS
        }

    enum class Made { TUNNEL, FILTER, APPS, GROUP, LIST, SITES, NEAR }

    /** The two rules about private addresses, which are always there and can only be switched off. */
    enum class Near(val title: String, val about: String) {
        /** [Vault.vpnNetsOn] */
        VPN("Networks behind your VPNs", "Private addresses of a connected VPN go through it"),
        /** [Vault.bypassLan] */
        LOCAL("Local network", "10.x, 172.16–31.x, 192.168.x"),
    }
}

/**
 * The parts of the list, in the order that they usually come in it. The first three always stand first. The rules of the
 * others can be put in an order of the user's own ([Vault.ruleOrder]), and then the list has no parts for them.
 */
enum class RuleSection(val title: String, val about: String) {
    BLOCKED("Blocked apps", "No internet, for anything that they send"),
    TUNNELS("Servers on your tunnels", "They go only by these rules"),
    FILTERS("Sites and ports", "One site, address or port. The narrower one wins"),
    DIRECT("Direct apps", "Around the VPN, for all but the sites and ports above"),
    LISTS("Your lists", "Addresses and sites that you typed in. The narrower one wins, and of two alike the upper one"),
    NEAR("Private networks", "Addresses that are not on the internet"),
    SITES("Services and countries", "For what no rule above is about"),
    APPS("Apps with a way of their own", "A connection, the VPN, or one network only, for what no rule above is about"),
}

/** The part of the list that the rule stands in. */
val Rule.section: RuleSection
    get() = when (kind) {
        Rule.Made.TUNNEL -> RuleSection.TUNNELS
        Rule.Made.FILTER -> RuleSection.FILTERS
        Rule.Made.LIST -> RuleSection.LISTS
        Rule.Made.NEAR -> RuleSection.NEAR
        Rule.Made.SITES -> RuleSection.SITES
        else -> when (way) {
            AppRoutes.BLOCK -> RuleSection.BLOCKED
            AppRoutes.DIRECT -> RuleSection.DIRECT
            else -> RuleSection.APPS
        }
    }

/**
 * With the list [id] one place up ([by] -1) or down (1) among the user's own lists. Where two of them name the same
 * site or the same range, the upper one decides.
 */
fun Vault.withOwnRuleMoved(id: String, by: Int): Vault {
    val at = ownRules.indexOfFirst { it.id == id }
    val to = at + by
    if (at < 0 || to !in ownRules.indices) return this
    return copy(ownRules = ownRules.toMutableList().apply { add(to, removeAt(at)) })
}

/**
 * Every rule of the firewall in one list, the one that wins first:
 *
 *  1. apps that are blocked, which are so for everything. In each of the steps for apps, an app's own rule
 *     comes before the rule of its group
 *  2. tunnels, each with its exceptions before where the rest of it goes. No other rule is about them, so
 *     they only stand here to be found
 *  3. filters, an app's own before those for everyone, and of two the narrower one
 *  4. apps that go direct, which do so for everything else
 *  5. the user's own lists of sites and addresses
 *  6. the private networks behind a VPN, then all other private addresses
 *  7. services, then all of .ir, then countries
 *  8. apps with another way: a connection, the VPN, or only a limit to one network
 *
 * From step 4 on that is only the usual order: with [Vault.ruleOrder] those rules stand as the user put them, and the
 * first of them that is about something decides.
 *
 * Apps that have the same way and the same limits are one rule. What is switched off stays in its place.
 */
fun Vault.firewallRules(): List<Rule> {
    val usual = usualRules()
    if (ruleOrder.isEmpty()) return usual
    val at = ruleOrder.withIndex().associate { it.value to it.index }
    val (free, fixed) = usual.partition { it.movable }
    // A rule that was made after the order stands behind the one that it usually follows.
    var last = -1
    val placed = free.map { r -> at[r.key]?.let { last = it; Triple(it, 0, r) } ?: Triple(last, 1, r) }
    return fixed + placed.withIndex().sortedWith(compareBy({ it.value.first }, { it.value.second }, { it.index })).map { it.value.third }
}

/** Whether the rule can be put above or below others. Blocked apps, tunnels, and rules for single sites and ports always come first. */
val Rule.movable: Boolean get() = section.ordinal >= RuleSection.DIRECT.ordinal

/** With the rules that can be moved in the order of [keys]. In the usual order nothing is kept. */
fun Vault.withRuleOrder(keys: List<String>): Vault {
    val usual = usualRules().filter { it.movable }.map { it.key }
    val known = keys.distinct().filter { it in usual }
    return copy(ruleOrder = if (known == usual) emptyList() else known)
}

private fun Vault.usualRules(): List<Rule> {
    val routes = appRoutes
    val known = (routes.apps.keys + routes.pinned.keys + routes.vpnOnly).filterNot { it in AppRoutes.ALWAYS_OUTSIDE || routes.isByGroup(it) && it !in routes.pinned && it !in routes.vpnOnly }
    val byWay = known.groupBy { app ->
        val way = wayOfApp(app)
        Rule(
            key = "", way = way,
            net = routes.pinned[app] ?: NetPin.ANY,
            exit = routes.routed[app],
            vpnOnly = app in routes.vpnOnly && way != AppRoutes.DIRECT && way != AppRoutes.BLOCK,
        )
    }.map { (like, apps) -> like.copy(key = "apps:${like.way}:${like.net}:${like.exit?.id.orEmpty()}:${like.vpnOnly}", apps = apps) }

    fun stage(r: Rule) = when (r.way) {
        AppRoutes.BLOCK -> 0
        AppRoutes.DIRECT -> 1
        else -> 2
    }
    val grouped = groups.mapNotNull { g -> routes.groups[g.id]?.let { way -> Rule(key = "group:${g.id}", group = g, way = way) } }
    val apps = byWay.sortedWith(compareBy<Rule>({ stage(it) }, { if (it.vpnOnly) 0 else 1 }, { if (it.net != NetPin.ANY || it.exit != null) 0 else 1 })) + grouped

    val own = routes.filters.filterKeys { it != AppRoutes.EVERY }
        .flatMap { (app, list) -> list.map { f -> Rule(key = "filter:$app:${f.label}", apps = listOf(app), filter = f, way = f.target, on = f.on) } }
    val every = routes.filters[AppRoutes.EVERY].orEmpty().map { f -> Rule(key = "filter:*:${f.label}", filter = f, way = f.target, on = f.on) }

    val lists = ownRules.map { Rule(key = "own:${it.id}", own = it, way = it.target, on = it.on) }
    val sites = rules.entries.sortedBy { (key, _) -> siteRank(key) }
        .map { (key, target) -> Rule(key = "site:$key", site = key, way = target) }

    val near = listOf(
        Rule(key = "near:vpn", near = Rule.Near.VPN, way = SiteRules.VPN, on = vpnNetsOn),
        Rule(key = "near:local", near = Rule.Near.LOCAL, way = AppRoutes.DIRECT, on = bypassLan),
    )

    return apps.filter { stage(it) == 0 } + tunnelRules() + own.sortedWith(NARROWER) + every.sortedWith(NARROWER) +
        apps.filter { stage(it) == 1 } + lists + near + sites + apps.filter { stage(it) == 2 }
}

private fun Vault.tunnelRules(): List<Rule> = tunnels.filter { it.givesInternet && !it.bridge }.flatMap { t ->
    val some = t.rules.map { r ->
        Rule(key = "tunnel:${t.id}:${r.key}", tunnel = t, exception = r, filter = r.filter.takeIf { r.site.isEmpty() }, site = r.site.ifEmpty { null }, way = r.target, on = r.on)
    }
    some.filter { it.site == null }.sortedWith(NARROWER) + some.filter { it.site != null }.sortedBy { siteRank(it.site!!) } +
        Rule(key = "tunnel:${t.id}", tunnel = t, way = t.exit, on = t.on)
}

/** Services, then all of .ir, then countries. */
private fun siteRank(key: String) = if (key == SiteRules.IR_SITES) 1 else if (SiteRules.isCountry(key)) 2 else 0

/** As [Filters] choose between two that match: a name before an address before everywhere, the longer name, the smaller range, the fewer ports. */
private val NARROWER = compareBy<Rule>({ narrowness(it.filter).place }, { narrowness(it.filter).name }, { narrowness(it.filter).range }, { narrowness(it.filter).ports }, { narrowness(it.filter).protocol })

private class Narrowness(val place: Int, val name: Int, val range: Long, val ports: Int, val protocol: Int)

private fun narrowness(f: Filter?): Narrowness {
    if (f == null) return Narrowness(3, 0, 0, 0, 0)
    val range = SiteText.range(f.site)
    val address = range != null || ':' in f.site
    return Narrowness(
        place = if (f.site.isEmpty()) 2 else if (address) 1 else 0,
        name = if (address) 0 else -f.site.length,
        range = range?.size ?: 0L,
        ports = PortText.parse(f.portText)?.sumOf { it.last - it.first + 1 } ?: Int.MAX_VALUE,
        protocol = if (f.protocol != Protocol.ANY) 0 else 1,
    )
}

/** What to say about a rule for private addresses: the networks that it is about now, or what it is for. */
fun Vault.nearSummary(near: Rule.Near): String = when (near) {
    Rule.Near.VPN -> vpnNetsNow.joinToString(" · ") { (id, nets) ->
        "${profiles.firstOrNull { it.id == id }?.displayName}: ${nets.take(3).joinToString(", ")}" + if (nets.size > 3) " and ${nets.size - 3} more" else ""
    }.ifEmpty { near.about }
    Rule.Near.LOCAL -> near.about
}

/** How many of the firewall's rules say something now. */
val Vault.ruleCount: Int get() = firewallRules().count { it.on }

/**
 * With the [apps] going [way], over [net] only, by [exit] only, and [vpnOnly] or not, for everything they send. What each
 * of them had of these before is gone. [way] null: they do what their group does, or all others, with the limits that are given.
 */
fun Vault.withAppRule(apps: Collection<String>, way: String?, net: NetPin = NetPin.ANY, exit: Exit? = null, vpnOnly: Boolean = false): Vault {
    val set = apps.toSet() - AppRoutes.ALWAYS_OUTSIDE
    val r = appRoutes
    val cleared = r.copy(apps = r.apps - set, nets = r.nets - set, exits = r.exits - set, vpnOnly = r.vpnOnly - set, byGroup = r.byGroup - set)
    val direct = exit != null
    val ways = when {
        direct -> set.associateWith { AppRoutes.DIRECT }
        way != null -> set.associateWith { way }
        else -> emptyMap()
    }
    val only = vpnOnly && !direct && way != AppRoutes.DIRECT && way != AppRoutes.BLOCK
    val next = cleared.copy(
        apps = cleared.apps + ways,
        nets = if (net == NetPin.ANY) cleared.nets else cleared.nets + set.associateWith { net },
        exits = if (exit == null) cleared.exits else cleared.exits + set.associateWith { exit },
        vpnOnly = if (only) cleared.vpnOnly + set else cleared.vpnOnly,
    ).settled()
    return copy(appRoutes = next).grouped()
}

/** Without [rule]: its apps do what their group does or all others do, its filter or list is deleted, its sites go like all other sites. */
fun Vault.withoutRule(rule: Rule): Vault = when (rule.kind) {
    // Where a tunnel's traffic goes is not to be deleted, only to be changed.
    Rule.Made.TUNNEL -> rule.exception?.let { r -> tunnelNow(rule)?.let { withTunnel(it.withoutRule(r)) } } ?: this
    Rule.Made.FILTER -> copy(appRoutes = (rule.apps.ifEmpty { listOf(AppRoutes.EVERY) }).fold(appRoutes) { r, app -> r.withoutFilter(app, rule.filter!!) })
    Rule.Made.LIST -> copy(ownRules = ownRules.filterNot { it.id == rule.own!!.id })
    Rule.Made.SITES -> withRule(rule.site!!, null)
    Rule.Made.NEAR -> withRuleOn(rule, false)
    Rule.Made.APPS -> withAppRule(rule.apps, null)
    Rule.Made.GROUP -> withRoutesChanged(routeProfile) { it.withGroup(rule.group!!.id, null) }
}

/** The tunnel of [rule] as it is now. */
private fun Vault.tunnelNow(rule: Rule): PortTunnel? = tunnels.firstOrNull { it.id == rule.tunnel?.id }

/** With [rule] switched on or off. Services, countries and rules for apps have no switch: they are deleted to end them. */
fun Vault.withRuleOn(rule: Rule, on: Boolean): Vault = when (rule.kind) {
    Rule.Made.TUNNEL -> rule.exception?.let { r -> tunnelNow(rule)?.let { withTunnel(it.withRule(r.copy(filter = r.filter.copy(on = on)))) } } ?: this
    Rule.Made.FILTER -> copy(appRoutes = (rule.apps.ifEmpty { listOf(AppRoutes.EVERY) }).fold(appRoutes) { r, app -> r.withFilter(app, rule.filter!!.copy(on = on)) })
    Rule.Made.LIST -> withOwnRule(rule.own!!.copy(on = on))
    Rule.Made.NEAR -> if (rule.near == Rule.Near.LOCAL) copy(bypassLan = on) else copy(vpnNetsOn = on)
    else -> this
}

/** Whether the rule can be deleted. The two for private addresses and where a tunnel's traffic goes are always there. */
val Rule.deletable: Boolean get() = kind != Rule.Made.NEAR && (kind != Rule.Made.TUNNEL || exception != null)

/** Whether [rule] can be switched off and on again without losing it. */
val Rule.hasSwitch: Boolean get() = kind == Rule.Made.FILTER || kind == Rule.Made.LIST || kind == Rule.Made.NEAR || exception != null

/**
 * Where the rules stand in the user's own order ([Vault.ruleOrder]), for the firewall: of the rules about an app and
 * about a place, the upper one decides. A smaller number is further up.
 */
class RuleRanks(vault: Vault) {
    private val rules = vault.firewallRules()
    private val byKey = rules.withIndex().associate { it.value.key to it.index }
    private val byApp = HashMap<String, Int>()

    init {
        rules.forEachIndexed { i, r -> if (r.kind == Rule.Made.APPS) r.apps.forEach { byApp.putIfAbsent(it, i) } }
        // An app's own rule comes before that of its group.
        rules.forEachIndexed { i, r -> if (r.kind == Rule.Made.GROUP) r.group!!.apps.forEach { byApp.putIfAbsent(it, i) } }
    }

    /** The rule that says where [app] goes. [LAST] if it does what all other apps do. */
    fun ofApp(app: String): Int = byApp[app] ?: LAST
    fun ofList(id: String): Int = byKey["own:$id"] ?: LAST
    fun ofSite(key: String): Int = byKey["site:$key"] ?: LAST
    val vpnNets: Int = byKey["near:vpn"] ?: LAST
    val local: Int = byKey["near:local"] ?: LAST

    /**
     * Apps that go direct, but below a rule that sends some places through a connection or blocks them. Their traffic
     * has to pass through Tunely one by one, where a system would otherwise leave them out of the VPN.
     */
    val held: Set<String> = run {
        val first = rules.indexOfFirst {
            it.on && it.way != AppRoutes.DIRECT && (it.kind == Rule.Made.LIST || it.kind == Rule.Made.SITES || it.near == Rule.Near.VPN)
        }
        if (first < 0) emptySet()
        else rules.drop(first + 1).filter { it.way == AppRoutes.DIRECT && (it.kind == Rule.Made.APPS || it.kind == Rule.Made.GROUP) }
            .flatMap { r -> r.group?.apps?.filter { byApp[it] == byKey[r.key] } ?: r.apps }.toSet()
    }

    companion object {
        const val LAST = Int.MAX_VALUE

        @Volatile private var made: Pair<Vault, RuleRanks>? = null

        /** For [vault], or null while its rules are in the usual order, which the firewall knows by itself. */
        fun of(vault: Vault): RuleRanks? {
            if (vault.ruleOrder.isEmpty()) return null
            made?.let { if (it.first === vault) return it.second }
            return RuleRanks(vault).also { made = vault to it }
        }
    }
}

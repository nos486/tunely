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
    /** The group of apps it is about, whoever is in it. */
    val group: AppGroup? = null,
    /** Where to. All three null: anywhere. Of [filter] only the place counts here: where it sends things is [way]. */
    val filter: Filter? = null,
    val own: OwnRule? = null,
    /** A key of [SiteRules]: a country, a service, or all of .ir. */
    val site: String? = null,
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
    val everyone: Boolean get() = apps.isEmpty() && group == null
    val anywhere: Boolean get() = filter == null && own == null && site == null

    /** What kind of thing it was made from, which says how it is changed. */
    val kind: Made
        get() = when {
            filter != null -> Made.FILTER
            own != null -> Made.LIST
            site != null -> Made.SITES
            group != null -> Made.GROUP
            else -> Made.APPS
        }

    enum class Made { FILTER, APPS, GROUP, LIST, SITES }
}

/**
 * Every rule of the firewall in one list, the one that wins first:
 *
 *  1. apps that are blocked, which are so for everything. In each of the steps for apps, an app's own rule
 *     comes before the rule of its group
 *  2. filters, an app's own before those for everyone, and of two the narrower one
 *  3. apps that go direct, which do so for everything else
 *  4. the user's own lists of sites and addresses
 *  5. apps with another way: a connection, the VPN, or only a limit to one network
 *  6. services, then all of .ir, then countries
 *
 * Apps that have the same way and the same limits are one rule. What is switched off stays in its place.
 */
fun Vault.firewallRules(): List<Rule> {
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
    val sites = rules.entries.sortedBy { (key, _) -> if (key == SiteRules.IR_SITES) 1 else if (SiteRules.isCountry(key)) 2 else 0 }
        .map { (key, target) -> Rule(key = "site:$key", site = key, way = target) }

    return apps.filter { stage(it) == 0 } + own.sortedWith(NARROWER) + every.sortedWith(NARROWER) +
        apps.filter { stage(it) == 1 } + lists + apps.filter { stage(it) == 2 } + sites
}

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
    Rule.Made.FILTER -> copy(appRoutes = (rule.apps.ifEmpty { listOf(AppRoutes.EVERY) }).fold(appRoutes) { r, app -> r.withoutFilter(app, rule.filter!!) })
    Rule.Made.LIST -> copy(ownRules = ownRules.filterNot { it.id == rule.own!!.id })
    Rule.Made.SITES -> withRule(rule.site!!, null)
    Rule.Made.APPS -> withAppRule(rule.apps, null)
    Rule.Made.GROUP -> withRoutesChanged(routeProfile) { it.withGroup(rule.group!!.id, null) }
}

/** With [rule] switched on or off. Only filters and lists have a switch: all else is deleted to end it. */
fun Vault.withRuleOn(rule: Rule, on: Boolean): Vault = when (rule.kind) {
    Rule.Made.FILTER -> copy(appRoutes = (rule.apps.ifEmpty { listOf(AppRoutes.EVERY) }).fold(appRoutes) { r, app -> r.withFilter(app, rule.filter!!.copy(on = on)) })
    Rule.Made.LIST -> withOwnRule(rule.own!!.copy(on = on))
    else -> this
}

/** Whether [rule] can be switched off and on again without losing it. */
val Rule.hasSwitch: Boolean get() = kind == Rule.Made.FILTER || kind == Rule.Made.LIST

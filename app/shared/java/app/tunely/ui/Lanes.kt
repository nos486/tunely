package app.tunely.ui

import app.tunely.data.AppRoutes
import app.tunely.data.ChainEntry
import app.tunely.data.Exit
import app.tunely.data.ExitIp
import app.tunely.data.Filter
import app.tunely.data.NetPin
import app.tunely.data.Profile
import app.tunely.data.Rule
import app.tunely.data.RuleSection
import app.tunely.data.SiteRules
import app.tunely.data.Vault
import app.tunely.data.firewallRules
import app.tunely.data.section
import java.util.Locale

enum class LaneKind { VPN, PROXY, OWN, DIRECT, BLOCKED }

/** What an app may only use. In the graph, a station that its line goes through. */
enum class GateRule { VPN_ONLY, WIFI, MOBILE, WIRED }

/**
 * The [apps] of a way that all have just these [rules], or on a computer, those that go out by the network
 * [exit] only. Each is a row of its own in the card of the way.
 */
data class Gate(val rules: List<GateRule>, val apps: List<String>, val exit: Exit? = null) {
    /** Tells the rows of one way apart. */
    val key: Any get() = exit?.id ?: rules
}

/** A rule in the graph: what it is about, for the [apps] or for everyone. */
data class LaneRule(val what: String, val apps: List<String> = emptyList())

/** The rules of one part of the firewall's list. */
data class LaneRules(val section: RuleSection, val rules: List<LaneRule>)

/** One way that traffic can take, as the graph on the home screen shows it. */
data class Lane(
    val kind: LaneKind,
    /** The connection at its end, for all but DIRECT and BLOCKED. */
    val profile: Profile?,
    /** The connections before that one. */
    val via: List<String> = emptyList(),
    /** Who takes it, in words: "All other apps", "2 apps". */
    val who: String,
    val apps: List<String> = emptyList(),
    /** Names of the rules that send sites here. */
    val sites: List<String> = emptyList(),
    /** The apps that come here by a line of their own. They are not in [apps]. */
    val gates: List<Gate> = emptyList(),
    /** The rules of the firewall that lead here, by the part of its list that they are in. */
    val rules: List<LaneRules> = emptyList(),
    /** The connection is on only for the networks behind it, also while the VPN is off. */
    val side: Boolean = false,
) {
    val key: String get() = profile?.id ?: kind.name

    /** Something comes here by the ordinary line too, or nothing at all does. */
    val open: Boolean get() = gates.isEmpty() || apps.isNotEmpty() || sites.isNotEmpty() || rules.isNotEmpty() || who == ALL_OTHERS

    /** As the rules name it: a connection's id, or what [AppRoutes] has for it. */
    val way: String get() = profile?.id ?: if (kind == LaneKind.BLOCKED) AppRoutes.BLOCK else AppRoutes.DIRECT

    /** Only rules lead here, about neither apps nor lists of sites. */
    val onlyRules: Boolean get() = (side || rules.isNotEmpty()) && apps.isEmpty() && gates.isEmpty() && sites.isEmpty()

    /** The page of the connection says more about it than the list of rules. */
    val aboutNets: Boolean get() = onlyRules && profile != null && rules.all { it.section == RuleSection.NEAR }

    /** What it carries has nothing to do with the VPN, and goes on without it. */
    val apart: Boolean get() = side || rules.isNotEmpty() && rules.all { it.section == RuleSection.TUNNELS }
}

private const val ALL_OTHERS = "All other apps"
internal const val NOTHING = "Nothing now"
private const val OFF = "Off"

private fun count(n: Int) = if (n == 1) "1 app" else "$n apps"

/** The rules that [app] has, in the order of [GateRule]. */
private fun AppRoutes.gate(app: String): List<GateRule> = listOfNotNull(
    GateRule.VPN_ONLY.takeIf { app in vpnOnly },
    when (kept[app]) {
        NetPin.WIFI -> GateRule.WIFI
        NetPin.MOBILE -> GateRule.MOBILE
        NetPin.LAN -> GateRule.WIRED
        else -> null
    },
)

/** With the apps that have rules taken out of [Lane.apps], into [Lane.gates]. */
private fun Lane.gated(routes: AppRoutes): Lane {
    if (kind == LaneKind.BLOCKED) return this
    // Only what goes around the VPN is kept to a network of the computer.
    val out = if (kind == LaneKind.DIRECT) routes.routed else emptyMap()
    val by = apps.filter { it !in out }.groupBy(routes::gate)
    val exits = apps.filter { it in out }.groupBy { out.getValue(it).id }.values.map { Gate(emptyList(), it, out.getValue(it.first())) }
    return copy(
        apps = by[emptyList()].orEmpty(),
        gates = by.filterKeys { it.isNotEmpty() }.map { Gate(it.key, it.value) }.sortedWith(compareBy({ it.rules.size }, { it.rules.first() })) + exits.sortedBy { it.exit?.title },
    )
}

/** Every rule that is on, but those of apps for anywhere: these are the icons of a way. By where it leads: a connection's id, or what [AppRoutes] has for it. */
private fun Vault.laneRules(top: String?, holds: (Rule) -> Boolean): Map<String, List<LaneRules>> {
    val usual = top ?: AppRoutes.DIRECT
    val all = firewallRules().filter { it.on && it.tunnel?.on != false && !(it.anywhere && it.tunnel == null) && holds(it) }.flatMap { rule ->
        if (rule.near == Rule.Near.VPN) vpnNetsNow.map { (id, nets) -> Triple(id, rule.section, LaneRule(nets.take(3).joinToString(", ") + if (nets.size > 3) " and ${nets.size - 3} more" else "")) }
        else {
            val where = rule.filter?.label ?: rule.own?.displayName ?: rule.site?.let(::siteName) ?: rule.near?.title
            val what = listOfNotNull(rule.tunnel?.let { "Tunnel " + titleOf(it) } ?: rule.group?.name, where).joinToString(": ").ifEmpty { "Anywhere" } + if (rule.way == Filter.ALLOW) " allowed" else ""
            listOf(Triple(if (rule.way == SiteRules.VPN || rule.way == Filter.ALLOW) usual else rule.way, rule.section, LaneRule(what, rule.apps)))
        }
    }
    return all.groupBy { it.first }.mapValues { (_, of) -> of.groupBy({ it.second }, { it.third }).map { LaneRules(it.key, it.value) } }
}

private fun siteName(key: String) = listOf(if (SiteRules.isCountry(key)) ExitIp("", key.uppercase(Locale.ROOT)).flag else "", SiteRules.name(key).substringBefore(':')).filter { it.isNotEmpty() }.joinToString(" ")

/**
 * With the rules of the firewall, each on the way that it leads to, as [firewallRules] has them: a new kind of rule
 * needs nothing here. A way that nothing else takes is there for them. [holds]: whether a rule says something in this state.
 */
private fun List<Lane>.withRules(vault: Vault, top: String?, holds: (Rule) -> Boolean): List<Lane> {
    val rules = vault.laneRules(top, holds)
    val side = vault.sideConnections.toSet()
    fun who(of: List<LaneRules>) = if (of.isEmpty()) "Its networks are not known yet" else if (of.all { it.section == RuleSection.NEAR }) "Only these networks, no apps" else "Only what is listed here"
    val known = map { lane ->
        val own = rules[lane.way].orEmpty()
        val beside = lane.way in side
        val idle = (own.isNotEmpty() || beside) && lane.apps.isEmpty() && lane.gates.isEmpty() && lane.sites.isEmpty() && (lane.who == NOTHING || lane.who == OFF || lane.kind == LaneKind.PROXY && beside)
        lane.copy(rules = own, side = beside, who = if (idle) who(own) else lane.who, kind = if (idle && beside) LaneKind.OWN else lane.kind)
    }
    val here = known.map { it.way }.toSet()
    val more = (rules.keys + side).filter { it !in here }.mapNotNull { id -> vault.shownProfiles.firstOrNull { it.id == id } }.map { p ->
        val own = rules[p.id].orEmpty()
        Lane(LaneKind.OWN, p, vault.pathOf(p.id).dropLast(1).mapNotNull { id -> vault.profiles.firstOrNull { it.id == id }?.displayName }, who(own), rules = own, side = p.id in side)
    }
    val at = known.indexOfFirst { it.kind == LaneKind.DIRECT }
    val closed = rules[AppRoutes.BLOCK]?.takeIf { AppRoutes.BLOCK !in here }?.let { Lane(LaneKind.BLOCKED, null, who = who(it), rules = it) }
    return known.take(at) + more + known.drop(at) + listOfNotNull(closed)
}

/** The latest first, by when each was used, or for those around the VPN when it was on the screen if that is known. */
private fun List<Lane>.sorted(last: Map<String, Long>, opened: Map<String, Long>) = map { lane ->
    val times = if (lane.kind == LaneKind.DIRECT && opened.isNotEmpty()) opened else last
    lane.copy(apps = lane.apps.sortedByDescending { times[it] ?: 0 })
}

/**
 * The ways that traffic takes while the firewall is on and the VPN is not: only [AppRoutes.vpnOnly] apps go
 * through a connection, the blocked ones nowhere, and all others around it. See [lanesOf] for the rest.
 * [listsBlock]: sites are blocked by lists without the VPN too, as on a computer.
 */
fun lanesOfWall(vault: Vault, used: List<String>, last: Map<String, Long> = emptyMap(), opened: Map<String, Long> = emptyMap(), listsBlock: Boolean = false): List<Lane> {
    val routes = vault.appRoutes
    val byId = vault.shownProfiles.associateBy { it.id }
    val plan = vault.plan.filter { it.id in byId }
    val top = plan.lastOrNull()
    fun wayOf(app: String): String {
        val own = routes.apps[app]
        return if (app in routes.vpnOnly) own.takeIf { it != top?.id } ?: SiteRules.VPN else if ((own ?: routes.others) == AppRoutes.BLOCK && app !in AppRoutes.ALWAYS_OUTSIDE) AppRoutes.BLOCK else AppRoutes.DIRECT
    }
    val ways = (used + routes.apps.keys + routes.kept.keys).distinct().groupBy(::wayOf)
    val lanes = mutableListOf<Lane>()
    if (top != null) lanes += ways[SiteRules.VPN].orEmpty().let { apps ->
        Lane(
            if (top.vpn) LaneKind.VPN else LaneKind.PROXY, byId[top.id], plan.dropLast(1).map { byId.getValue(it.id).displayName },
            who = if (apps.isNotEmpty()) count(apps.size) else if (top.vpn) OFF else "Only apps you point at it", apps = apps,
        )
    }
    ways.filterKeys { it in byId && it != top?.id }.forEach { (id, apps) ->
        lanes += Lane(LaneKind.OWN, byId[id], vault.pathOf(id).dropLast(1).mapNotNull { byId[it]?.displayName }, count(apps.size), apps)
    }
    val direct = ways[AppRoutes.DIRECT].orEmpty()
    lanes += Lane(LaneKind.DIRECT, null, who = if (routes.othersBlocked) (if (direct.isEmpty()) NOTHING else count(direct.size)) else ALL_OTHERS, apps = direct)
    val blocked = ways[AppRoutes.BLOCK].orEmpty()
    if (routes.othersBlocked || blocked.isNotEmpty()) lanes += Lane(LaneKind.BLOCKED, null, who = if (routes.othersBlocked) ALL_OTHERS else count(blocked.size), apps = blocked)
    return lanes.sorted(last, opened).map { it.gated(routes) }.withRules(vault, null) { r ->
        // Where a rule sends something waits for the VPN. A tunnel, blocking and a network behind a connection don't.
        when (r.kind) {
            Rule.Made.TUNNEL -> r.way != SiteRules.VPN
            Rule.Made.NEAR -> true
            Rule.Made.LIST, Rule.Made.SITES -> listsBlock && r.way == AppRoutes.BLOCK || r.way in vault.sideConnections
            else -> r.way == AppRoutes.BLOCK || r.way == AppRoutes.DIRECT || r.way == Filter.ALLOW
        }
    }
}

/**
 * Every way that traffic takes while the VPN is on, or would take: the VPN's connection first, then
 * those that apps or sites have for themselves, then around the VPN, then nowhere. [used] are the
 * apps to show for "all other apps". Each way's apps are in the order of their [last] use, the latest first. For those around the
 * VPN, which [last] knows little about, [opened] says when each was on the screen; it is empty when Android doesn't tell. [split] is false on phones that can't tell apps apart.
 * [chain] is what runs, or what "Connect" starts. With [gates], the apps that may only use the VPN or one network are told apart.
 */
fun lanesOf(vault: Vault, used: List<String>, last: Map<String, Long> = emptyMap(), opened: Map<String, Long> = emptyMap(), split: Boolean = true, chain: List<ChainEntry> = vault.plan, gates: Boolean = false): List<Lane> {
    @Suppress("NAME_SHADOWING")
    val used = if (gates) (used + vault.appRoutes.kept.keys).distinct() else used
    val byId = vault.shownProfiles.associateBy { it.id }
    val plan = chain.filter { it.id in byId }
    val top = plan.lastOrNull()
    // A connection that runs without the firewall is a proxy. Before one runs, this is what will be with both.
    val vpn = top?.vpn == true && (vault.on || vault.chain.isEmpty())
    val given = vault.appRoutes.apps.filter { (_, way) -> split || way == AppRoutes.DIRECT }
    fun appsOf(way: String) = given.filterValues { it == way }.keys.toList()
    fun sitesOf(way: String) = vault.ownRules.filter { it.on && it.target == way }.map { it.displayName } +
        vault.rules.filterValues { it == way }.keys.map { SiteRules.name(it).substringBefore(':') }

    val lanes = mutableListOf<Lane>()
    val othersBlocked = split && vault.appRoutes.othersBlocked
    val rest = used.filter { it !in given && vault.wayOfApp(it) == SiteRules.VPN }
    if (top != null) {
        val own = appsOf(top.id) + appsOf(SiteRules.VPN)
        val sites = sitesOf(SiteRules.VPN) + sitesOf(top.id)
        lanes += Lane(
            if (vpn) LaneKind.VPN else LaneKind.PROXY, byId[top.id], plan.dropLast(1).map { byId.getValue(it.id).displayName },
            who = when {
                !vpn -> "Only apps you point at it"
                // Rules for sites are of no use to an app that is blocked.
                othersBlocked -> if (own.isEmpty()) NOTHING else count(own.size)
                vault.appRoutes.onlyListed || vault.restDirect -> if (own.isEmpty()) (if (sites.isEmpty()) NOTHING else "Only these sites") else count(own.size)
                given.isEmpty() -> "All apps"
                else -> ALL_OTHERS
            },
            apps = if (vpn) own + rest else emptyList(),
            sites = if (vpn) sites else emptyList(),
        )
    }
    if (vpn) ((if (split) vault.appRoutes.connections else emptyList()) + vault.ruleConnections).distinct().filter { it != top?.id }.mapNotNull { byId[it] }.forEach { p ->
        val apps = appsOf(p.id)
        // One that is also on the way of the VPN goes through those before it. On a Mac it may run already, on a way of its own.
        val before = plan.map { it.id }.takeIf { p.id in it }?.takeWhile { it != p.id } ?: vault.pathOf(p.id).dropLast(1)
        lanes += Lane(LaneKind.OWN, p, before.mapNotNull { byId[it]?.displayName }, if (apps.isEmpty()) "Only these sites" else count(apps.size), apps, sitesOf(p.id))
    }
    val direct = appsOf(AppRoutes.DIRECT)
    lanes += Lane(
        LaneKind.DIRECT, null,
        who = when {
            !vpn -> "All apps"
            !othersBlocked && (vault.appRoutes.onlyListed || vault.restDirect) -> ALL_OTHERS
            direct.isEmpty() && sitesOf(AppRoutes.DIRECT).isEmpty() -> NOTHING
            direct.isEmpty() -> "Only these sites"
            else -> count(direct.size)
        },
        apps = if (vpn) direct + used.filter { it !in given && vault.wayOfApp(it) == AppRoutes.DIRECT } else used,
        sites = if (vpn) sitesOf(AppRoutes.DIRECT) else emptyList(),
    )
    val blocked = appsOf(AppRoutes.BLOCK)
    val closed = sitesOf(AppRoutes.BLOCK)
    if (vpn && (othersBlocked || blocked.isNotEmpty() || closed.isNotEmpty())) lanes += Lane(
        LaneKind.BLOCKED, null,
        who = if (othersBlocked) (if (given.isEmpty()) "All apps" else ALL_OTHERS) else if (blocked.isEmpty()) "Only these sites" else count(blocked.size),
        apps = blocked + if (othersBlocked) used.filter { it !in given && vault.wayOfApp(it) == AppRoutes.BLOCK } else emptyList(),
        sites = closed,
    )
    return lanes.sorted(last, opened).map { if (gates) it.gated(vault.appRoutes) else it }.withRules(vault, top?.id) { vpn || it.kind == Rule.Made.TUNNEL || it.near != null && vault.on }
}

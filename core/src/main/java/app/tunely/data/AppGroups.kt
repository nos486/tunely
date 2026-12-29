package app.tunely.data

import kotlinx.serialization.Serializable

/**
 * Apps under one name. There is one list of groups for all routing profiles, and each profile says where a
 * group goes ([AppRoutes.groups]), so an app that joins a group goes that way everywhere at once.
 */
@Serializable
data class AppGroup(
    val id: String = newId(),
    val name: String = "",
    /** The apps that the user put in it. */
    val added: Set<String> = emptySet(),
    /** Of [found], those that the user took out. They stay out. */
    val removed: Set<String> = emptySet(),
    /** For a group that fills itself: what belongs in it, of the apps that are installed. */
    val found: Set<String> = emptySet(),
) {
    val apps: Set<String> get() = found - removed + added

    /** It comes with Tunely, and apps join it by themselves. */
    val ready: Boolean get() = id == IRANIAN

    /** With just [apps] in it. */
    fun with(apps: Set<String>): AppGroup = copy(added = apps - found, removed = found - apps)

    companion object {
        /** The Iranian apps on a phone; see [app.tunely.geo.IranianApps]. On a computer there is none. */
        const val IRANIAN = "iranian"
    }
}

/** Where the user's own choice for [app] sends it, or null: its group decides, or it does what all others do. */
fun AppRoutes.ownWay(app: String): String? = apps[app].takeUnless { isByGroup(app) }

/** The way of [app] is that of its group. */
fun AppRoutes.isByGroup(app: String): Boolean = byGroup[app].let { it != null && it == apps[app] && app !in exits }

/**
 * With the way of each group given to its apps, in [AppRoutes.apps], where all else looks. What was chosen for
 * a single app wins over its group, and of two groups the upper one in [list].
 */
fun AppRoutes.regrouped(list: List<AppGroup>): AppRoutes {
    if (groups.isEmpty() && byGroup.isEmpty()) return this
    val own = apps.filterKeys { !isByGroup(it) }
    val given = LinkedHashMap<String, String>()
    for (g in list) {
        val way = groups[g.id] ?: continue
        g.apps.forEach { app -> if (app !in own && app !in given && canGo(app, way)) given[app] = way }
    }
    val next = copy(apps = own + given, byGroup = given).settled()
    return if (next == this) this else next
}

/** An app that may only use the VPN doesn't follow its group around it. */
private fun AppRoutes.canGo(app: String, way: String): Boolean =
    app !in AppRoutes.ALWAYS_OUTSIDE && (app !in vpnOnly || way != AppRoutes.DIRECT && way != AppRoutes.BLOCK)

/** To be done after any change of a group, of what is in it, or of the ways of apps. */
fun Vault.grouped(): Vault = copy(
    appRoutes = appRoutes.regrouped(groups),
    savedRoutes = savedRoutes.map { it.copy(appRoutes = it.appRoutes.regrouped(groups)) },
    other = other?.let { o -> o.copy(appRoutes = o.appRoutes.regrouped(groups), savedRoutes = o.savedRoutes.map { it.copy(appRoutes = it.appRoutes.regrouped(groups)) }) },
)

/** The groups that [app] is in, the one that decides first. */
fun Vault.groupsOf(app: String): List<AppGroup> = groups.filter { app in it.apps }

/** The group that decides about [app] in the profile in use, as long as nothing is chosen for the app itself. */
fun Vault.groupFor(app: String): AppGroup? =
    groupsOf(app).firstOrNull { g -> appRoutes.groups[g.id]?.let { appRoutes.canGo(app, it) } == true }

/** Where [app] would go without a choice of its own. */
fun Vault.wayWithoutOwn(app: String): String {
    val by = groupFor(app)?.let { appRoutes.groups[it.id] }
    return copy(appRoutes = appRoutes.copy(apps = if (by == null) appRoutes.apps - app else appRoutes.apps + (app to by))).wayOfApp(app)
}

/** What all that nothing was chosen for does: [AppRoutes.DIRECT], [AppRoutes.BLOCK] or [SiteRules.VPN]. */
val RouteProfile.rest: String
    get() = if (appRoutes.othersBlocked) AppRoutes.BLOCK else if (restDirect || appRoutes.onlyListed) AppRoutes.DIRECT else SiteRules.VPN

/** Direct is said by [RouteProfile.restDirect], so that rules still send sites elsewhere, whichever app asks for them. */
fun RouteProfile.withRest(way: String): RouteProfile =
    copy(restDirect = way == AppRoutes.DIRECT, appRoutes = appRoutes.withOthers(if (way == AppRoutes.BLOCK) way else SiteRules.VPN))

/** Where [group] goes from now on. With null, its apps do what all others do. */
fun RouteProfile.withGroup(group: String, way: String?): RouteProfile =
    copy(appRoutes = appRoutes.copy(groups = if (way == null) appRoutes.groups - group else appRoutes.groups + (group to way)))

/** Where Iranian sites go: those that are known, and all of .ir. Null without a rule, or when the two differ; see [iranSitesDiffer]. */
val RouteProfile.iranSites: String? get() = siteRules[SiteRules.IRAN].takeUnless { iranSitesDiffer }
val RouteProfile.iranSitesDiffer: Boolean get() = siteRules[SiteRules.IRAN] != siteRules[SiteRules.IR_SITES]

fun RouteProfile.withIranSites(way: String?): RouteProfile {
    val both = listOf(SiteRules.IRAN, SiteRules.IR_SITES)
    return copy(siteRules = if (way == null) siteRules - both.toSet() else siteRules + both.associateWith { way })
}

/** Those of the apps of [group] that have a choice of their own in this profile, other than what the group says. */
fun RouteProfile.apart(group: AppGroup): Set<String> {
    val way = appRoutes.groups[group.id] ?: return emptySet()
    return group.apps.filterTo(LinkedHashSet()) { app -> appRoutes.ownWay(app).let { it != null && it != way } }
}

/** What a new profile can start with, for somebody who is in Iran or away from it. */
object Templates {
    /** What is Iranian goes direct, and all else through the VPN. */
    fun inIran(name: String) = RouteProfile(name = name).withGroup(AppGroup.IRANIAN, AppRoutes.DIRECT).withIranSites(AppRoutes.DIRECT)

    /** The other way round: what is Iranian goes through [vpn], a connection to Iran, and all else direct. */
    fun abroad(name: String, vpn: String) = RouteProfile(name = name).withGroup(AppGroup.IRANIAN, vpn).withIranSites(vpn).withRest(AppRoutes.DIRECT)
}

/** With the routing profile [id] changed, in use or not. */
fun Vault.withRoutesChanged(id: String, change: (RouteProfile) -> RouteProfile): Vault {
    val all = routeProfiles
    val old = all.firstOrNull { it.id == id } ?: return this
    val new = change(old)
    if (new == old) return this
    if (id != routeProfile) return copy(savedRoutes = all.map { if (it.id == id) new else it }).grouped()
    return copy(appRoutes = new.appRoutes, siteRules = new.siteRules, ownRules = new.ownRules, restDirect = new.restDirect).grouped()
}

/** With [group] saved. A new one comes first: what the user makes says more than what is there already. */
fun Vault.withGroup(group: AppGroup): Vault =
    copy(groups = if (groups.any { it.id == group.id }) groups.map { if (it.id == group.id) group else it } else listOf(group) + groups).grouped()

/** Without the group [id]. Its apps do what all others do, in every profile. */
fun Vault.withoutGroup(id: String): Vault {
    fun RouteProfile.free() = withGroup(id, null)
    return copy(
        groups = groups.filter { it.id != id },
        appRoutes = appRoutes.copy(groups = appRoutes.groups - id),
        savedRoutes = savedRoutes.map { it.free() },
        other = other?.let { o -> o.copy(appRoutes = o.appRoutes.copy(groups = o.appRoutes.groups - id), savedRoutes = o.savedRoutes.map { it.free() }) },
    ).grouped()
}

/** With the group [id] first, so that it decides about apps that are in others too. */
fun Vault.withGroupFirst(id: String): Vault = copy(groups = groups.sortedBy { it.id != id }).grouped()

/** What is Iranian of the apps on this phone is now [apps]. */
fun Vault.withFound(apps: Set<String>): Vault {
    val old = groups.firstOrNull { it.id == AppGroup.IRANIAN }
    if (old?.found == apps) return this
    return (if (old == null) copy(groups = groups + AppGroup(AppGroup.IRANIAN, "Iranian apps", found = apps))
    else copy(groups = groups.map { if (it === old) it.copy(found = apps) else it })).grouped()
}

/**
 * Once, when the phone has Iranian apps: their group goes direct in the profile that is in use, unless it has a way
 * there already. It is a rule like any other, so the user can change it or delete it, and it doesn't come back.
 */
fun Vault.withIranianDefault(): Vault {
    if (iranianRuled || mode != AppMode.ADVANCED || groups.none { it.ready && it.apps.isNotEmpty() }) return this
    val next = if (AppGroup.IRANIAN in appRoutes.groups) this else withRoutesChanged(routeProfile) { it.withGroup(AppGroup.IRANIAN, AppRoutes.DIRECT) }
    return next.copy(iranianRuled = true)
}

/** In the profile [id], the apps of [group] have no choice of their own any more, but for those that may only use the VPN. */
fun Vault.withApartFollowing(id: String, group: AppGroup): Vault = withRoutesChanged(id) { p ->
    val apps = p.apart(group) - p.appRoutes.vpnOnly
    p.copy(appRoutes = p.appRoutes.copy(apps = p.appRoutes.apps - apps, exits = p.appRoutes.exits - apps))
}

/** Makes [pkgs] the apps that go [target]; see [AppRoutes.assign]. One that its group sends there and that is not among them does what all others do. */
fun Vault.withApps(target: String, pkgs: Collection<String>): Vault {
    val out = appRoutes.appsOf(target).filter { appRoutes.isByGroup(it) } - pkgs.toSet()
    val next = appRoutes.assign(target, pkgs)
    return copy(appRoutes = next.copy(apps = next.apps + out.associateWith { currentRoutes.rest })).grouped()
}

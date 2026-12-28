package app.tunely.ui

import app.tunely.data.AppGroup
import app.tunely.data.AppRoutes
import app.tunely.data.RouteProfile
import app.tunely.data.SiteRules
import app.tunely.data.Vault
import app.tunely.data.apart
import app.tunely.data.groupFor
import app.tunely.data.groupsOf
import app.tunely.data.rest

const val GROUPS_TITLE = "Groups of apps"
const val IRAN_SITES_TITLE = "Iranian sites"
const val IRAN_SITES_TEXT = "Known Iranian sites, addresses in Iran and .ir"

/** What is in [g], and what of it doesn't go the group's way in [p]. */
fun groupLine(g: AppGroup, p: RouteProfile): String {
    val n = g.apps.size
    val apart = p.apart(g).size
    return (if (n == 0) "No apps yet" else if (n == 1) "1 app" else "$n apps") +
        (if (g.ready) ", new ones join by themselves" else "") +
        if (apart == 0) "" else if (apart == 1) ". 1 has a way of its own" else ". $apart have a way of their own"
}

/** What it means that nothing is chosen for a group. */
fun unsetLine(p: RouteProfile): String = "Its apps do what all others do: " + restWord(p.rest)

fun restWord(way: String): String = when (way) {
    AppRoutes.DIRECT -> "go direct"
    AppRoutes.BLOCK -> "blocked"
    else -> "use the VPN"
}

/** For the sheet of [app]: why it goes the way of this group and not of another that it is in. Null if there is nothing to tell. */
fun twoGroups(app: String, vault: Vault): String? {
    val by = vault.groupFor(app) ?: return null
    val others = vault.groupsOf(app).filter { it.id != by.id && it.id in vault.appRoutes.groups }
    if (others.isEmpty()) return null
    return "It is in ${others.joinToString(" and ") { it.name }} too. ${by.name} comes first in the list of groups, so that one decides."
}

/** For the page of [g]: which of its apps are also in a group that decides before it. */
fun decidedElsewhere(g: AppGroup, vault: Vault): String? {
    val before = vault.groups.takeWhile { it.id != g.id }.filter { o -> o.apps.any { it in g.apps } }
    if (before.isEmpty() || vault.groups.none { it.id == g.id }) return null
    val n = g.apps.count { app -> before.any { app in it.apps } }
    return "${if (n == 1) "1 app is" else "$n apps are"} also in ${before.joinToString(" and ") { it.name }}, which decides first."
}

/** A connection that seems to lead to Iran, by where it was last seen coming out. */
fun iranConnection(vault: Vault): String? = vault.shownProfiles.firstOrNull { !it.isKeyhan && vault.exitIps[it.id]?.country.equals(SiteRules.IRAN, ignoreCase = true) }?.id

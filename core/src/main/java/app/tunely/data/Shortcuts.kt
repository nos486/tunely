package app.tunely.data

/** What a small button on the home page turns on and off: one of these keys, or that of a rule. Which ones are there is in [Vault.shortcuts]. */
object Shortcuts {
    /** The ad blocker. */
    const val ADS = "ads"

    /** The proxy for other devices, [Vault.shareProxy]. Only on a computer: on a phone that is a part of the proxy, which has a row of its own. */
    const val SHARE = "share"

    /** All reverse tunnels together. */
    const val TUNNELS = "tunnels"

    private const val RULE = "rule:"
    private const val OWN = "own:"

    /** So many fit in a row. */
    const val MAX = 6

    /** The rule for a country or a service, by its key in [SiteRules]. */
    fun rule(key: String) = RULE + key

    /** A list of the user's own, by its [OwnRule.id]. */
    fun own(id: String) = OWN + id

    fun ruleOf(shortcut: String): String? = shortcut.takeIf { it.startsWith(RULE) }?.removePrefix(RULE)
    fun ownOf(shortcut: String): String? = shortcut.takeIf { it.startsWith(OWN) }?.removePrefix(OWN)

    internal val OLD_DEFAULT = listOf(ADS, SHARE, TUNNELS, rule(SiteRules.IRAN))
    val DEFAULT = OLD_DEFAULT + rule(SiteRules.IR_SITES)

    /** All that there could be a button for. */
    fun all(v: Vault): List<String> =
        (DEFAULT + v.rules.keys.map(::rule) + v.shortcuts.filter { ruleOf(it) != null } + v.ownRules.map { own(it.id) }).distinct()
}

/** Whether what the button [key] is for is on, or null if that is gone. */
fun Vault.shortcutOn(key: String): Boolean? = when (key) {
    Shortcuts.ADS -> ads.on
    Shortcuts.SHARE -> shareProxy
    Shortcuts.TUNNELS -> wantedTunnels.any { it.reverse }
    else -> Shortcuts.ruleOf(key)?.let { it in rules } ?: Shortcuts.ownOf(key)?.let { id -> ownRules.firstOrNull { it.id == id }?.on }
}

/** Where the sites of the rule [key] go, or would go once a button turns it on: where they went the last time. */
fun Vault.wayOfRule(key: String): String {
    val way = rules[key] ?: lastRules[key] ?: return AppRoutes.DIRECT
    // Its connection was deleted. Direct could be the very thing that it was there to prevent.
    return if (way == AppRoutes.DIRECT || way == AppRoutes.BLOCK || profiles.any { it.id == way }) way else SiteRules.VPN
}

/** After a tap on the button [key]. */
fun Vault.flipped(key: String): Vault {
    val on = shortcutOn(key) ?: return this
    return when (key) {
        Shortcuts.ADS -> copy(ads = ads.copy(on = !on))
        Shortcuts.SHARE -> copy(shareProxy = !on, shareChosen = true)
        Shortcuts.TUNNELS -> {
            val all = tunnels.filter { it.reverse }
            // One that the user had off stays off when the others come back: it may open something to the world.
            val back = if (on) emptySet() else all.map { it.id }.filter { it in lastTunnels }.ifEmpty { all.map { it.id } }.toSet()
            copy(tunnels = tunnels.map { if (it.reverse) it.copy(on = it.id in back) else it }, lastTunnels = if (on) all.filter { it.on }.map { it.id }.toSet() else lastTunnels)
        }
        else -> Shortcuts.ruleOf(key)?.let { withRule(it, if (on) null else wayOfRule(it)) }
            ?: copy(ownRules = ownRules.map { if (it.id == Shortcuts.ownOf(key)) it.copy(on = !on) else it })
    }
}

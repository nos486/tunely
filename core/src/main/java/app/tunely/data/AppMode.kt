package app.tunely.data

import kotlinx.serialization.Serializable

/**
 * How much of Tunely there is to see and to choose. ASK is a new install, until its user answered.
 * In SIMPLE there is one button: the connection and the firewall are on and off together, and
 * [ModeSettings.simple] says what happens to traffic.
 */
@Serializable
enum class AppMode { ADVANCED, SIMPLE, ASK }

/**
 * What is set apart in each [AppMode]: all that only Advanced shows. The settings of the mode in use are
 * in the [Vault] itself, and those of the other one wait in [Vault.other]. Connections belong to both.
 */
@Serializable
data class ModeSettings(
    val appRoutes: AppRoutes = AppRoutes(),
    val siteRules: Map<String, String>? = null,
    val ownRules: List<OwnRule> = emptyList(),
    val restDirect: Boolean = false,
    val savedRoutes: List<RouteProfile> = emptyList(),
    val routeProfile: String = RouteProfile.FIRST,
    val dns: DnsSettings = DnsSettings(),
    val ads: AdSettings = AdSettings(on = true),
    val ipv6: Boolean = false,
    val bypassLan: Boolean = true,
    val vpnNetsOn: Boolean = true,
    val watched: Set<String> = emptySet(),
    val watchAll: Boolean = false,
    val watchDirect: Boolean = false,
    val onNewApp: OnNewApp = OnNewApp.ASK,
    val power: Boolean? = null,
    val lastChain: List<ChainEntry> = emptyList(),
    val lastProxies: List<ProxyEntry> = emptyList(),
) {
    /** Without the connection [id], which was deleted. */
    fun without(id: String): ModeSettings = copy(
        appRoutes = appRoutes.without(id),
        siteRules = siteRules?.filterValues { it != id },
        ownRules = ownRules.freeOf(id),
        savedRoutes = savedRoutes.map { it.without(id) },
        lastChain = lastChain.filter { it.id != id },
        lastProxies = Vault(chain = lastChain, proxies = lastProxies).without(id).proxies,
    )

    companion object {
        /** What is in Iran goes direct. */
        val IRAN_DIRECT = mapOf(SiteRules.IRAN to AppRoutes.DIRECT, SiteRules.IR_SITES to AppRoutes.DIRECT)

        /** What Simple starts with: everything through the VPN but Iran, names looked up safely, no ads, and no questions. */
        fun simple(v: Vault) = ModeSettings(
            siteRules = IRAN_DIRECT,
            dns = SAFE_DNS,
            // Sites that the user never wants blocked stay so.
            ads = v.ads.copy(on = true),
            onNewApp = OnNewApp.NOTHING,
        )

        /** Encrypted, and asked through the VPN, so that no network on the way sees or changes the answers. */
        val SAFE_DNS = DnsSettings(route = DnsRoute.TUNNEL)
    }
}

val Vault.simple: Boolean get() = mode == AppMode.SIMPLE

/** In Simple, whether what is in Iran goes direct. */
val Vault.iranDirect: Boolean get() = rules[SiteRules.IRAN] == AppRoutes.DIRECT

/** With what is in Iran direct, or through the VPN like all else. The apps are found on the phone; see [withIranianApps]. */
fun Vault.withIranDirect(on: Boolean): Vault =
    copy(siteRules = if (on) ModeSettings.IRAN_DIRECT else emptyMap(), appRoutes = if (on) appRoutes else AppRoutes())

/** In Simple: [apps] go direct too. Those from before stay, since one that is gone does no harm, and each change makes the VPN start again. */
fun Vault.withIranianApps(apps: Set<String>): Vault =
    if (!simple || !iranDirect) this else copy(appRoutes = AppRoutes(appRoutes.apps + apps.associateWith { AppRoutes.DIRECT }))

private val Vault.settings: ModeSettings
    get() = ModeSettings(
        appRoutes, siteRules, ownRules, restDirect, savedRoutes, routeProfile, dns, ads, ipv6, bypassLan, vpnNetsOn, watched, watchAll, watchDirect,
        onNewApp, power, lastChain, proxies.ifEmpty { lastProxies },
    )

private fun Vault.with(s: ModeSettings): Vault = copy(
    appRoutes = s.appRoutes, siteRules = s.siteRules, ownRules = s.ownRules, restDirect = s.restDirect, savedRoutes = s.savedRoutes, routeProfile = s.routeProfile,
    dns = s.dns, ads = s.ads, ipv6 = s.ipv6, bypassLan = s.bypassLan, vpnNetsOn = s.vpnNetsOn, watched = s.watched, watchAll = s.watchAll, watchDirect = s.watchDirect,
    onNewApp = s.onNewApp, power = s.power, lastChain = s.lastChain, lastProxies = s.lastProxies,
)

/**
 * In the mode [next], with the settings that it had the last time. What was set in the one before is kept
 * for when it comes back. The connection that has the device's traffic goes on.
 */
fun Vault.withMode(next: AppMode): Vault {
    if (next == mode || next == AppMode.ASK) return this
    // The first answer. What a new install starts with is Advanced's.
    if (mode == AppMode.ASK && next == AppMode.ADVANCED) return copy(mode = next)
    val before = settings
    val then = with(other ?: if (next == AppMode.SIMPLE) ModeSettings.simple(this) else ModeSettings())
    val v = if (next == AppMode.SIMPLE) then.copy(
        // One connection: the one that traffic comes out of. Proxies beside it are Advanced's.
        lastChain = plan.takeLast(1).map { it.copy(vpn = true) }, proxies = emptyList(), lastProxies = emptyList(),
    ) else then.copy(
        // Without the firewall, the traffic of all apps would suddenly go around a connection that is on.
        power = if (chain.isNotEmpty()) true else then.power,
        lastChain = then.lastChain.ifEmpty { lastChain },
    )
    val running = v.running.toSet()
    return v.copy(mode = next, other = before, profiles = v.profiles.map { it.copy(active = it.id in running) })
}

package app.tunely.data

import app.tunely.xray.BadLinkException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/** A connection that a rule names, to find the same one on another device. Without its login. */
@Serializable
data class Named(val id: String, val name: String, val kind: Kind, /** Of its server. That of V2Ray has the login in it. */ val hash: String)

private val Profile.exitHash: String
    get() = MessageDigest.getInstance("SHA-256").digest(exitKey.encodeToByteArray()).take(12).joinToString("") { "%02x".format(it) }

/**
 * One part of the app in a link of its own: the tunnels, with the logins that they need, or the rules of a routing
 * profile, without any login.
 */
@Serializable
data class Bundle(
    val tunnels: List<PortTunnel> = emptyList(),
    /** What [tunnels] connect to and go out by, with the jump hosts. */
    val profiles: List<Profile> = emptyList(),
    val routes: RouteProfile? = null,
    val groups: List<AppGroup> = emptyList(),
    /** The connections that [routes] sends something to. */
    val named: List<Named> = emptyList(),
) {
    fun link(code: String? = null): String = SealedLink.make(if (routes != null) SealedLink.RULES else SealedLink.TUNNELS, json.encodeToString(serializer(), this), code)

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        fun of(text: String): Bundle = try {
            json.decodeFromString(serializer(), text)
        } catch (_: Exception) {
            throw BadLinkException("This link is from a newer version. Update Tunely")
        }
    }
}

private val WAYS = setOf(AppRoutes.DIRECT, AppRoutes.BLOCK, SiteRules.VPN, Filter.ALLOW)

/** Every place where it names a way, with [to] in the place of it. */
private fun PortTunnel.mapWays(to: (String) -> String): PortTunnel =
    (if (givesInternet) withExit(to(exit)) else this).copy(server = to(server), rules = rules.map { it.to(to(it.target)) })

private fun RouteProfile.mapWays(to: (String) -> String): RouteProfile = copy(
    siteRules = siteRules.mapValues { to(it.value) },
    ownRules = ownRules.map { it.copy(target = to(it.target)) },
    appRoutes = appRoutes.copy(
        apps = appRoutes.apps.mapValues { to(it.value) }, groups = appRoutes.groups.mapValues { to(it.value) }, byGroup = appRoutes.byGroup.mapValues { to(it.value) },
        filters = appRoutes.filters.mapValues { (_, l) -> l.map { it.copy(target = to(it.target)) } },
    ),
)

/** The tunnels of this device, for another one. Those of bridges have links of their own. */
fun Vault.tunnelBundle(ids: Collection<String>? = null): Bundle {
    val list = tunnels.filter { !it.bridge && (ids == null || it.id in ids) }
    val needed = LinkedHashSet<String>()
    list.forEach { t -> t.mapWays { way -> way.also { if (it !in WAYS) needed += it } } }
    val jumps = needed.flatMap { id -> profiles.firstOrNull { it.id == id }?.jumpIds.orEmpty() }
    // What can't go into a link is missed there, and the tunnel then waits for the VPN; see [withBundle].
    val with = profiles.filter { (it.id in needed || it.id in jumps) && !it.isKeyhan && it.door == null }
    return Bundle(list.map { it.copy(on = false) }, with.map { it.alone().copy(jumpIds = it.jumpIds) })
}

/** The rules of the routing profile [id], for another device. */
fun Vault.ruleBundle(id: String): Bundle {
    val p = routeProfiles.first { it.id == id }
    val needed = LinkedHashSet<String>()
    p.mapWays { way -> way.also { if (it !in WAYS) needed += it } }
    return Bundle(
        routes = p, groups = groups.filter { it.id in p.appRoutes.groups },
        named = needed.mapNotNull { n -> profiles.firstOrNull { it.id == n } }.map { Named(it.id, it.displayName, it.kind, it.exitHash) },
    )
}

/** Of the connections that the rules in [b] name, those that are not here. What went to them goes to the VPN. */
fun Vault.missingFor(b: Bundle): List<String> = b.named.filter { find(it) == null }.map { it.name }

private fun Vault.find(n: Named): String? =
    (shownProfiles.firstOrNull { it.kind == n.kind && it.exitHash == n.hash } ?: shownProfiles.firstOrNull { it.displayName.equals(n.name, ignoreCase = true) })?.id

/**
 * With what is in [b] added to what there is. Nothing is replaced: tunnels come in turned off, a connection that is
 * here already is used as it is, and rules are a routing profile of their own, which is in use from now on.
 */
fun Vault.withBundle(b: Bundle): Vault {
    var v = this
    val ids = HashMap<String, String>()
    // Jump hosts first, as the others name them. They have none of their own here.
    b.profiles.filter { it.door == null && !it.isKeyhan }.sortedBy { it.jumpIds.size }.forEach { p ->
        val clean = p.alone().copy(jumpIds = p.jumpIds.mapNotNull(ids::get))
        val here = v.sameAs(clean)
        ids[p.id] = here?.id ?: newId().also { id -> v = v.copy(profiles = v.profiles + clean.copy(id = id)) }
    }
    b.tunnels.forEach { t ->
        if (t.server !in ids) return@forEach
        val new = t.copy(id = newId(), on = false, bridge = false).let { it.copy(forward = it.forward.copy(id = it.id)) }
            .mapWays { way -> if (way in WAYS) way else ids[way] ?: SiteRules.VPN }
        fun core(x: PortTunnel) = x.copy(id = "", on = false, always = true, name = "", forward = x.forward.copy(id = ""))
        if (v.tunnels.none { core(it) == core(new) }) v = v.copy(tunnels = v.tunnels + new)
    }
    b.routes?.let { r ->
        val to = b.named.mapNotNull { n -> v.find(n)?.let { n.id to it } }.toMap()
        // Groups that are not here come along. The ready one fills itself on each device.
        v = v.copy(groups = v.groups + b.groups.filter { g -> v.groups.none { it.id == g.id } })
        val names = v.routeProfiles.map { it.name }
        val name = r.name.ifBlank { "Rules" }
        val free = generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name $it" }.first { it !in names }
        // Exits are the network cards of another computer.
        val mine = r.mapWays { way -> if (way in WAYS) way else to[way] ?: SiteRules.VPN }.let { it.copy(id = newId(), name = free, appRoutes = it.appRoutes.copy(exits = emptyMap()).settled()) }
        v = v.withNewRoutes(mine)
    }
    return v
}

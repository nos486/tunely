package app.tunely.data

import app.tunely.xray.BadLinkException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** USE: this login leads to the other phone's internet. GIVE: it gives this phone's internet to the other one. */
@Serializable
enum class BridgeSide { USE, GIVE }

/** Where the two phones of a [Bridge] meet: [port] on the server's 127.0.0.1, where the giving one answers whoever knows [secret]. */
@Serializable
data class BridgeDoor(val side: BridgeSide, val port: Int, val secret: String)

/**
 * A way to the internet through another phone. Both sign in to an SSH server that they can reach; the other phone opens
 * a port there, as with `ssh -R`, and this one goes out through it. Made on one phone for both of them, which is
 * where it is saved: the other one gets a link ([gift]).
 *
 * On the server each side has a key of its own that is good for this one port; see [app.tunely.ssh.BridgeServer].
 */
@Serializable
data class Bridge(
    /** Also the id of the connection that uses it ([use]). */
    val id: String = newId(),
    val name: String = "",
    /** The saved SSH server, with a full login, to change the keys with. It may have been deleted since. */
    val server: String = "",
    /** The id of the connection that the other phone goes out by, or empty for its own internet. */
    val exit: String = "",
    val host: String = "",
    val sshPort: Int = 22,
    val username: String = "",
    val port: Int = 0,
    val secret: String = "",
    val giveKey: String = "",
    val useKey: String = "",
    /** What its keys and files are known by on the server. Every new link has another one. */
    val mark: String = newId(),
    /** The server is new enough to keep the other phone's key to this one port. */
    val strict: Boolean = true,
    /** What opens the link, as long as it is locked. */
    val code: String = SealedLink.newCode(),
    val locked: Boolean = true,
) {
    private fun login(key: String, side: BridgeSide) = Profile(
        name = name, host = host, port = sshPort, username = username, authType = AuthType.KEY, privateKey = key, door = BridgeDoor(side, port, secret),
    )

    /** The connection that uses it. */
    val use: Profile get() = login(useKey, BridgeSide.USE).copy(id = id)

    /** The login of the other phone. */
    val give: Profile get() = login(giveKey, BridgeSide.GIVE).copy(id = "give$id")

    /** What the other phone needs. */
    fun gift(v: Vault): BridgeGift = BridgeGift(
        id, name, give, v.knownHosts.filterKeys { it.startsWith("$host:$sshPort|") },
        if (exit.isEmpty()) null else v.profiles.firstOrNull { it.id == exit }?.alone() ?: throw IllegalStateException("The VPN of the other phone was deleted"),
    )

    fun link(v: Vault): String = gift(v).link(code.takeIf { locked })

    companion object {
        /** Whether the other phone can go out by [p], with nothing but what is in the link. */
        fun canExit(p: Profile): Boolean = !p.isKeyhan && p.door == null && p.jumpIds.isEmpty()
    }
}

/** What is in the link for the phone that gives internet. */
@Serializable
data class BridgeGift(
    val id: String,
    val name: String,
    val login: Profile,
    /** The server's own keys, as in [Vault.knownHosts], so that nobody can take its place. */
    val hosts: Map<String, String> = emptyMap(),
    /** What it goes out by, or null for the phone's own internet. */
    val exit: Profile? = null,
) {
    fun link(code: String?): String = SealedLink.make(SealedLink.BRIDGE, json.encodeToString(serializer(), this), code)

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        fun of(text: String): BridgeGift {
            val g = try {
                json.decodeFromString(serializer(), text)
            } catch (_: Exception) {
                throw BadLinkException("This link is from a newer version. Update Tunely")
            }
            val door = g.login.door
            if (!g.login.isSsh || door?.side != BridgeSide.GIVE || door.secret.isEmpty() || door.port !in 1..65535 || g.exit?.door != null || g.exit?.isKeyhan == true)
                throw BadLinkException("There is no bridge in this link")
            return g
        }
    }
}

/** Only what it takes to connect, without what has a meaning on this device alone. */
internal fun Profile.alone(): Profile =
    copy(active = false, vpn = false, jumpIds = emptyList(), subId = "", forwards = emptyList(), proxyPort = 0, dns = null, net = NetPin.ANY, autoStart = true)

/** One of the saved connections that is the same as [p], whatever it is called. */
internal fun Vault.sameAs(p: Profile): Profile? {
    fun core(x: Profile) = x.alone().copy(id = "", name = "", keyLabel = "", keepAliveSec = 0, compression = false)
    return profiles.firstOrNull { core(it) == core(p) && it.jumpIds == p.jumpIds }
}

/** With the [gift] of somebody's bridge in use: this device gives its internet from now on. A newer link takes the place of an older one. */
fun Vault.withGift(gift: BridgeGift): Vault {
    if (bridges.any { it.id == gift.id }) throw IllegalStateException("This link is for the other phone. The bridge was made on this one")
    if (tunnels.any { it.id == gift.id && !it.bridge }) throw IllegalStateException("There is no bridge in this link")
    val login = gift.login.alone().copy(id = "give${gift.id}", name = gift.name)
    val known = gift.exit?.let(::sameAs)
    val exit = gift.exit?.let { known ?: it.alone().copy(id = newId()) }
    val old = tunnels.firstOrNull { it.id == gift.id }
    val tunnel = PortTunnel(
        id = gift.id, server = login.id, on = true, always = true, name = gift.name, bridge = true,
        forward = Forward(id = gift.id, type = ForwardType.REMOTE_SOCKS, bindHost = "127.0.0.1", bindPort = login.door!!.port),
    ).withExit(exit?.id ?: AppRoutes.DIRECT)
    return copy(
        profiles = profiles.filter { it.id != login.id } + listOfNotNull(login.copy(net = profiles.firstOrNull { it.id == login.id }?.net ?: NetPin.ANY), exit.takeIf { known == null }),
        tunnels = tunnels.filter { it.id != old?.id } + tunnel,
        knownHosts = gift.hosts.filterKeys { it.startsWith("${login.host}:${login.port}|") } + knownHosts,
    )
}

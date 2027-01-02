package app.tunely.data

import app.tunely.xray.SocksForm
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

fun newId(): String = UUID.randomUUID().toString().replace("-", "").take(10)

@Serializable
enum class AuthType { PASSWORD, KEY }

/** What a saved connection is: an SSH server, a V2Ray/Xray config or a SOCKS5 proxy from a share link, a Keyhan VPN licence, an OpenVPN or WireGuard file, or a server for Cisco AnyConnect (ocserv too), L2TP, SSTP, IKEv2 or a FortiGate. */
@Serializable
enum class Kind { SSH, XRAY, KEYHAN, OPENVPN, ANYCONNECT, L2TP, SSTP, WIREGUARD, IKEV2, FORTINET }

/** The kinds of VPN that a FortiGate has, and FortiClient connects to. */
@Serializable
enum class FortiMode { SSL, IKEV2, IKEV1 }

/**
 * REMOTE       -R  a port on the server reaches a host:port seen from the phone
 * LOCAL        -L  a port on the phone reaches a host:port seen from the server
 * DYNAMIC      -D  a SOCKS5 proxy on the phone whose traffic exits from the server
 * REMOTE_SOCKS -R  a SOCKS5 proxy on the server whose traffic exits from the phone
 */
@Serializable
enum class ForwardType { REMOTE, LOCAL, REMOTE_SOCKS, DYNAMIC }

@Serializable
data class Forward(
    val id: String = newId(),
    val type: ForwardType = ForwardType.REMOTE,
    val bindHost: String = "0.0.0.0",
    val bindPort: Int = 8080,
    val targetHost: String = "127.0.0.1",
    val targetPort: Int = 8080,
    val enabled: Boolean = true,
    /** REMOTE_SOCKS: the traffic does not go direct. Of a saved one, [PortTunnel.exit] says where it goes. */
    val viaVpn: Boolean = false,
) {
    val listensOnServer: Boolean
        get() = type == ForwardType.REMOTE || type == ForwardType.REMOTE_SOCKS

    /** Whoever reaches that machine can use it, not only programs on it. */
    val open: Boolean get() = bindHost.trim() in ANYWHERE

    val hasTarget: Boolean
        get() = type == ForwardType.REMOTE || type == ForwardType.LOCAL

    fun label(): String = when (type) {
        ForwardType.REMOTE -> "R $bindHost:$bindPort → $targetHost:$targetPort"
        ForwardType.LOCAL -> "L $bindHost:$bindPort → $targetHost:$targetPort"
        ForwardType.DYNAMIC -> "SOCKS phone $bindHost:$bindPort"
        ForwardType.REMOTE_SOCKS -> "SOCKS server $bindHost:$bindPort"
    }

    fun chip(): String = when (type) {
        ForwardType.REMOTE -> "R :$bindPort → $targetHost:$targetPort"
        ForwardType.LOCAL -> "L :$bindPort → $targetHost:$targetPort"
        ForwardType.DYNAMIC -> "SOCKS phone :$bindPort"
        ForwardType.REMOTE_SOCKS -> "SOCKS srv :$bindPort"
    }

    fun explain(server: String): String = when (type) {
        ForwardType.REMOTE ->
            "Port $bindPort on the server ($server) stays open and reaches $targetHost:$targetPort from this phone."
        ForwardType.LOCAL ->
            "Port $bindPort on this phone reaches $targetHost:$targetPort as the server sees it."
        ForwardType.DYNAMIC ->
            "Apps on this phone can use the SOCKS5 proxy $bindHost:$bindPort. Traffic leaves from the server."
        ForwardType.REMOTE_SOCKS ->
            "The server gets a SOCKS5 proxy on $bindHost:$bindPort. Traffic leaves from this phone's network."
    }
}

/**
 * A port on this device or on a server, or a proxy there, that runs by itself: it has a login of its own to the
 * SSH server [server], whether or not that is also the VPN. See [app.tunely.service.PortTunnels].
 */
@Serializable
data class PortTunnel(
    val id: String = newId(),
    /** The id of a saved SSH connection. */
    val server: String = "",
    val forward: Forward = Forward(),
    val on: Boolean = false,
    /** Comes back by itself after a restart of the device. */
    val always: Boolean = true,
    /** Reaches the server through the VPN's connection, and waits while there is none. */
    val viaVpn: Boolean = false,
    /** Optional. Without it, it goes by the name of the server. */
    val name: String = "",
    /** What [exit] says, or empty in a file from when there was only [Forward.viaVpn]. */
    val way: String = "",
    /** The exceptions from [exit], for some sites. Of two that match, the narrower one wins; see [app.tunely.service.TunnelWays]. */
    val rules: List<TunnelRule> = emptyList(),
    /** This device's side of somebody's [Bridge]: it gives internet to another phone, and [server] is the login for that. */
    val bridge: Boolean = false,
) {
    /** It gives the server internet: a proxy there, whose traffic goes out here. */
    val givesInternet: Boolean get() = forward.type == ForwardType.REMOTE_SOCKS

    /**
     * For one that [givesInternet], where that comes from: [AppRoutes.DIRECT], a connection's id, or [SiteRules.VPN]
     * for whichever connection is the VPN. Nothing gets through while that is not there. Rules for apps and for everyone don't count.
     */
    val exit: String get() = way.ifEmpty { if (forward.viaVpn) SiteRules.VPN else AppRoutes.DIRECT }

    /** Older versions, and links, only know whether it goes direct. */
    fun withExit(target: String): PortTunnel = copy(way = target, forward = forward.copy(viaVpn = target != AppRoutes.DIRECT))

    /** With [rule] in the place of [old], and of one about the same sites. */
    fun withRule(rule: TunnelRule, old: TunnelRule? = null): PortTunnel {
        val at = rules.indexOfFirst { it.key == (old ?: rule).key }
        val rest = rules.filter { it.key != old?.key && it.key != rule.key }
        return copy(rules = if (at < 0) rest + rule else rest.toMutableList().apply { add(at.coerceAtMost(size), rule) })
    }

    fun withoutRule(rule: TunnelRule): PortTunnel = copy(rules = rules.filter { it.key != rule.key })

    /** Without the connection [id], which was deleted. What went through it never goes direct instead. */
    fun freeOf(id: String): PortTunnel = copy(
        way = if (way == id) SiteRules.VPN else way,
        rules = rules.map { if (it.target == id) it.to(SiteRules.VPN) else it },
    )

    /** A reverse tunnel: the port is on the server. */
    val reverse: Boolean get() = forward.listensOnServer

    /** What it is known by in [app.tunely.service.TunnelHub]. */
    val key: String get() = "tunnel@$id"
}

/** Where a tunnel's traffic to some place goes: to what [filter] is about, or to the sites of [site], a key of [SiteRules]. */
@Serializable
data class TunnelRule(val filter: Filter = Filter(), val site: String = "") {
    val target: String get() = filter.target
    val on: Boolean get() = filter.on

    /** The same for as long as it is about the same place. */
    val key: String get() = if (site.isNotEmpty()) "site:$site" else filter.label

    fun to(target: String): TunnelRule = copy(filter = filter.copy(target = target))
}

/** Which of the phone's networks may be used: whatever there is, or only one kind and nothing without it. Android only. */
@Serializable
enum class NetPin { ANY, WIFI, MOBILE, /** A network cable, or a USB modem, which Android takes for one. */ LAN }

/** What the firewall does about an app that was just installed. */
@Serializable
enum class OnNewApp { NOTHING, ASK, BLOCK }

/** How often an SSH connection says that it is there, unless the user chose something else. */
const val KEEP_ALIVE_SEC = 15

@Serializable
data class Profile(
    val id: String = newId(),
    val kind: Kind = Kind.SSH,
    val name: String = "",
    val host: String = "",
    val port: Int = 22,
    val username: String = "",
    val authType: AuthType = AuthType.PASSWORD,
    val password: String = "",
    val privateKey: String = "",
    val passphrase: String = "",
    val keyLabel: String = "",
    /** Saved profiles used as jump hosts, in order (like ssh -J a,b). */
    val jumpIds: List<String> = emptyList(),
    /** Only in links and in files of old versions: saved ones are [Vault.tunnels]. */
    val forwards: List<Forward> = emptyList(),
    val autoStart: Boolean = true,
    val keepAliveSec: Int = KEEP_ALIVE_SEC,
    val compression: Boolean = false,
    /** The mode last used to start this connection (true: VPN, false: proxy). Only a default for the UI. */
    val vpn: Boolean = false,
    /** True while this connection is one of [Vault.running]. */
    val active: Boolean = false,
    /** The port on 127.0.0.1 for other programs, SOCKS5 and HTTP, while it runs; 0 for the shared ones ([ProxyPorts]). */
    val proxyPort: Int = 0,
    /** XRAY: the share link (vless://, vmess://, trojan://, ss://, socks5://). host and port are copied from it. */
    val xrayLink: String = "",
    /** DNS while this connection holds the VPN; null uses the global DNS server settings. */
    val dns: DnsSettings? = null,
    /** XRAY: the [Subscription] this server was picked from, or empty if it was added by hand. */
    val subId: String = "",
    /** KEYHAN: what was read from the licence file. Its password is [password]. */
    val keyhan: KeyhanLogin? = null,
    /**
     * OPENVPN: the .ovpn file, with the files it names inside it. host and port are copied from it. The
     * login is [username] and [password], and [passphrase] opens its private key.
     * WIREGUARD: the .conf file. host and port are copied from it.
     */
    val vpnConfig: String = "",
    /** ANYCONNECT, FORTINET: what follows the host in the server's address, such as "/?secret". */
    val serverPath: String = "",
    /** ANYCONNECT: the group to sign in to, or empty for the one the server suggests. FORTINET: the realm of its SSL VPN, or empty. */
    val group: String = "",
    /** ANYCONNECT, SSTP, IKEV2, FORTINET: SHA-256 of a certificate the user accepted, though no known authority vouches for it. */
    val serverPin: String = "",
    /** L2TP: the IPsec pre-shared key, or empty for L2TP without encryption. IKEV2: the key, or empty to sign in with the password. FORTINET: the key of its IPsec, which proves the server next to the user's password. */
    val psk: String = "",
    /** IKEV2: the name the server goes by (its ID), or empty to accept the one it gives. */
    val serverId: String = "",
    /** FORTINET: which of its VPNs. */
    val forti: FortiMode = FortiMode.SSL,
    /** FORTINET with IPsec: the name the server is to know this device by, or empty. */
    val localId: String = "",
    /** FORTINET with IKEv1: main mode instead of aggressive mode. */
    val mainMode: Boolean = false,
    /** The network this connects over. Only counts where it connects directly: on top of another connection, that one's does. */
    val net: NetPin = NetPin.ANY,
    /** SSH: one side of a [Bridge]. The server is only the meeting point then, and the login is good for nothing else. */
    val door: BridgeDoor? = null,
) {
    /** It is the login of a phone that gives internet to another one. Nothing can connect through it. */
    val gives: Boolean get() = door?.side == BridgeSide.GIVE

    /** Whether it can run a second time without the server ending the first: see [Vault.copies]. */
    val canRunTwice: Boolean get() = isSsh || isXray

    val isSsh: Boolean get() = kind == Kind.SSH
    val isXray: Boolean get() = kind == Kind.XRAY
    /** XRAY: the server is a plain SOCKS5 proxy. */
    val isSocks: Boolean get() = isXray && SocksForm.isLink(xrayLink)
    val isKeyhan: Boolean get() = kind == Kind.KEYHAN
    val isOpenVpn: Boolean get() = kind == Kind.OPENVPN

    /** Whether this is one of the protocols made by [app.tunely.tunnel.vpnLink]. */
    val isPacketVpn: Boolean get() = kind in listOf(Kind.OPENVPN, Kind.ANYCONNECT, Kind.L2TP, Kind.SSTP, Kind.WIREGUARD, Kind.IKEV2, Kind.FORTINET)

    /** Whether the protocol has ports of its own that nobody changes. */
    val fixedPorts: Boolean get() = kind == Kind.L2TP || kind == Kind.IKEV2 || kind == Kind.FORTINET && forti != FortiMode.SSL

    val address: String
        get() = when (kind) {
            Kind.SSH -> if (door != null) "Bridge · $host" else "$username@$host:$port"
            Kind.XRAY -> "${if (isSocks) "SOCKS5" else xrayLink.substringBefore("://").uppercase()} · $host:$port"
            Kind.KEYHAN -> keyhan?.fileName.orEmpty()
            Kind.OPENVPN -> "OpenVPN · $host:$port"
            Kind.ANYCONNECT -> "AnyConnect · $host:$port"
            Kind.L2TP -> (if (psk.isEmpty()) "L2TP" else "L2TP/IPsec") + " · $host"
            Kind.SSTP -> "SSTP · $host:$port"
            Kind.WIREGUARD -> "WireGuard · $host:$port"
            Kind.IKEV2 -> "IKEv2 · $host"
            Kind.FORTINET -> if (forti == FortiMode.SSL) "FortiGate SSL VPN · $host:$port" else "FortiGate IPsec · $host"
        }
    val displayName: String get() = name.ifBlank { if (isKeyhan) "Keyhan VPN" else host }

    /** Changes when the connection leads to another server, so its last known [ExitIp] no longer holds. */
    val exitKey: String
        get() = when (kind) {
            Kind.SSH, Kind.OPENVPN, Kind.L2TP, Kind.SSTP, Kind.WIREGUARD, Kind.IKEV2 -> "$host:$port" + (door?.let { " by ${it.port}" } ?: "")
            Kind.FORTINET -> "$forti $host:$port$serverPath $group"
            Kind.ANYCONNECT -> "$host:$port$serverPath $group"
            Kind.XRAY -> xrayLink.substringBefore('#')
            Kind.KEYHAN -> keyhan?.params.orEmpty()
        }
}

@Serializable
data class KeyhanServer(
    val address: String,
    val id: Long,
    val name: String = "",
    /** Whether sign-in tries this server. Off servers stay in the list but are skipped. */
    val enabled: Boolean = true,
)

/** A Keyhan licence, as read from its file. A personal credential: never exported or shared. */
@Serializable
data class KeyhanLogin(
    val fileName: String = "",
    /** The file's format, as Keyhan's library numbers them. */
    val module: Int = 0,
    /** The part of the file the library signs in with, base64. */
    val params: String = "",
    val userId: Long = 0,
    val servers: List<KeyhanServer> = emptyList(),
    /** Try [servers] in random order. */
    val random: Boolean = false,
    val clientPort: Int = 999,
    /** This phone's address in the tunnel, given by the server on the last connection. */
    val localIp: String = "",
    /** DNS servers for the tunnel set by the user; empty uses the server's. */
    val dnsServers: List<String> = emptyList(),
    /** Tells the server one device from another. Random, made once per saved licence. */
    val machineId: Long = UUID.randomUUID().let { it.mostSignificantBits xor it.leastSignificantBits },
    /** The client version reported to the server, as major.minor.patch.build. */
    val clientVersion: String = DEFAULT_VERSION,
    /**
     * The user id and client port the licence file itself gives. Kept apart from [userId] and
     * [clientPort] so Advanced settings can put them back after they are overridden; they default to
     * the file's values at import and stay put through later edits, so "Default" restores the file's.
     */
    val fileUserId: Long = userId,
    val fileClientPort: Int = clientPort,
    /** The server last signed in to, so the screen can show which one connected. 0 when none yet. */
    val lastServerId: Long = 0,
    val lastServerAddress: String = "",
) {
    /** [clientVersion] as the four numbers the library wants, falling back to the default if it is malformed. */
    fun versionParts(): IntArray {
        val parts = clientVersion.split('.').map { it.trim().toIntOrNull() }
        return if (parts.size == 4 && parts.all { it != null && it >= 0 }) {
            IntArray(4) { parts[it]!! }
        } else {
            DEFAULT_VERSION.split('.').map { it.toInt() }.toIntArray()
        }
    }

    companion object {
        const val DEFAULT_VERSION = "6.11.1.44903"
    }
}

/**
 * One running connection in the chain. Connections are stacked in the order they were started:
 * each one connects through the one before it (its SOCKS5 proxy), and the first one connects
 * directly. A connection started as VPN carries the phone's traffic and closes the chain.
 */
@Serializable
data class ChainEntry(
    val id: String,
    val vpn: Boolean = false,
)

/** A connection that runs as a proxy of its own, next to the chain: directly, or through the running one [via]. */
@Serializable
data class ProxyEntry(
    val id: String,
    val via: String = "",
)

/** Every address of the machine. */
private val ANYWHERE = setOf("0.0.0.0", "::", "*")

@Serializable
data class Vault(
    val profiles: List<Profile> = emptyList(),
    /** The running chain, first (direct) to last. Only the last entry can be a VPN. */
    val chain: List<ChainEntry> = emptyList(),
    /** The chain as it was before "Stop all", so the Quick Settings tile can bring it back. */
    val lastChain: List<ChainEntry> = emptyList(),
    /**
     * On the Mac, connections run next to each other, and [chain] is only the way of the one that has
     * the Mac's traffic. These are all the others, each after the one it goes through. Empty on Android.
     */
    val proxies: List<ProxyEntry> = emptyList(),
    /** The same for [proxies] as [lastChain] is for [chain]. */
    val lastProxies: List<ProxyEntry> = emptyList(),
    /** "host:port|key-type" -> base64 host key blob */
    val knownHosts: Map<String, String> = emptyMap(),
    /** The global DNS server used while a connection runs as VPN. */
    val dns: DnsSettings = DnsSettings(),
    /** Use IPv6 at all. Off: IPv4 only everywhere (see [Net]). */
    val ipv6: Boolean = false,
    /** "Iran goes direct", from before there were rules. Only counts while [siteRules] is null. */
    val bypassIran: Boolean = true,
    /**
     * Where sites go while the VPN is on: a key of [SiteRules] → a connection's id, [AppRoutes.DIRECT]
     * or [SiteRules.VPN]. Null until the user changes a rule; read [rules] instead.
     */
    val siteRules: Map<String, String>? = null,
    /** False in a file from when Iran's rule had all of .ir in it; see [withIrSites]. */
    val irSitesApart: Boolean = false,
    /** Rules for addresses and sites that the user typed in. They come before [rules]. */
    val ownRules: List<OwnRule> = emptyList(),
    /** What no rule is about goes direct, so only what a rule sends into the VPN uses it. */
    val restDirect: Boolean = false,
    /** While the VPN is on, local networks (10.x, 172.16-31.x, 192.168.x, link-local, multicast) stay out of it. */
    val bypassLan: Boolean = true,
    /** The networks behind a VPN go through it, also where [bypassLan] says otherwise; see [VpnNets]. */
    val vpnNetsOn: Boolean = true,
    /** Connection id -> the private networks behind it, as its server told the last time. */
    val vpnNets: Map<String, List<String>> = emptyMap(),
    /** Connections that the user has on without making them the VPN: only what is in the networks behind them goes there; see [sideConnections]. */
    val netsOnly: Set<String> = emptySet(),
    /** V2Ray subscription links. Only the servers picked from them are on the home screen. */
    val subscriptions: List<Subscription> = emptyList(),
    /** Connection id -> the address it was last seen coming out of (home screen, "Check IP"). */
    val exitIps: Map<String, ExitIp> = emptyMap(),
    /** Apps with a connection of their own while the VPN is on. Empty: every app uses the VPN's connection. */
    val appRoutes: AppRoutes = AppRoutes(),
    /** Connections the user stopped that would otherwise run for the apps given to them. */
    val paused: Set<String> = emptySet(),
    /** Iranian apps the user was asked about ("send them direct?"), whatever the answer, so as not to ask again. */
    val directAsked: Set<String> = emptySet(),
    /** The group of Iranian apps was sent direct once, as every new user's is; see [withIranianDefault]. The user may have undone it since. */
    val iranianRuled: Boolean = false,
    /** The keys of the rules that can be moved ([Rule.movable]), in the user's own order. Empty: the usual order; see [firewallRules]. */
    val ruleOrder: List<String> = emptyList(),
    /**
     * The routing profiles, once there is more than one or the first got a name. What the one in use
     * ([routeProfile]) says is in [appRoutes], [siteRules], [ownRules] and [restDirect]; its place in here
     * has what it was when it came into use. Read [routeProfiles] instead.
     */
    val savedRoutes: List<RouteProfile> = emptyList(),
    /** The id of the routing profile in use. */
    val routeProfile: String = RouteProfile.FIRST,
    /** The user's groups of apps, for all routing profiles. An app that is in two follows the upper one. */
    val groups: List<AppGroup> = emptyList(),
    /** Keyhan's section is in use (Settings). Off: it is hidden and never runs. See [withKeyhan]. */
    val keyhanOn: Boolean = false,
    /** Whether the firewall is on, as last chosen. Null until it was; read [on] instead. */
    val power: Boolean? = null,
    /** Android: the ad blocker, see [app.tunely.geo.AdBlock]. */
    val ads: AdSettings = AdSettings(),
    /** Apps whose requests the user looks at. They are in the VPN for that, the direct ones too. */
    val watched: Set<String> = emptySet(),
    /** The requests of all apps are recorded. Those that go direct stay out, unless they are [watched]. */
    val watchAll: Boolean = false,
    /** Android: with [watchAll], those that go direct are in the VPN too, and only pass through it. */
    val watchDirect: Boolean = false,
    /** About apps that are installed while Tunely is on. */
    val onNewApp: OnNewApp = OnNewApp.ASK,
    /** Where the VPN's connection takes the traffic of programs that are pointed at it, unless it has a port of its own. */
    val proxyPorts: ProxyPorts = ProxyPorts(),
    /** Ports and proxies here and on SSH servers, which run apart from the VPN. */
    val tunnels: List<PortTunnel> = emptyList(),
    /** Devices on this one's hotspot, or on a computer's local network, may use [proxyPorts]; see [app.tunely.vpn.SharedProxy]. */
    val shareProxy: Boolean = false,
    /** The user chose [shareProxy]. Until then it is as [withSharing] has it. */
    val shareChosen: Boolean = false,
    /** The small buttons on the home page, by what [Shortcuts] calls them. */
    val shortcuts: List<String> = Shortcuts.DEFAULT,
    /** False in a file from when a row had four of them; see [withMoreShortcuts]. */
    val moreShortcuts: Boolean = false,
    /** Rules that were turned off → where their sites went, for when they come back. */
    val lastRules: Map<String, String> = emptyMap(),
    /** The reverse tunnels that were on when all were turned off together. */
    val lastTunnels: Set<String> = emptySet(),
    /** How much of the app is in use. A file from before there was a choice is of somebody who knows all of it. */
    val mode: AppMode = AppMode.ADVANCED,
    /** What was set in the mode that is not in use; see [withMode]. Null until the first change of it. */
    val other: ModeSettings? = null,
    /** Android: which connection to use on which network, while [netSwitch] is on; see [netStep]. */
    val netRules: List<NetRule> = emptyList(),
    val netSwitch: Boolean = true,
    /** The network that the rules were last followed for, and what they said. */
    val netMark: String = "",
    /** The bridges that were made on this device; see [Bridge]. */
    val bridges: List<Bridge> = emptyList(),
) {
    /** The [tunnels] that should be up now. In Simple only bridges, as it doesn't show the others. */
    val wantedTunnels: List<PortTunnel> get() = tunnels.filter { t -> t.on && (t.bridge || !simple) && profiles.any { it.id == t.server && it.isSsh } }

    /** The SSH servers that can be used for ports, as jump hosts and for a new [Bridge]. */
    val sshServers: List<Profile> get() = profiles.filter { it.isSsh && it.door == null }

    /** The bridges by which this device gives internet to others. */
    val helping: List<PortTunnel> get() = tunnels.filter { it.bridge }

    /** The connections that [wantedTunnels] get their internet from. They run for them, also while the firewall and the VPN are off. */
    val tunnelConnections: List<String>
        get() {
            val targets = wantedTunnels.filter { it.givesInternet }.flatMap { t -> listOf(t.exit) + t.rules.filter { it.on }.map { it.target } }
            return connectionsIn(targets).filter { id -> profiles.any { it.id == id && !it.isKeyhan } }
        }

    /** What has a rule, of the VPN or of a tunnel, and so needs its list: keys of [SiteRules]. */
    val listedSites: Set<String> get() = rules.keys + tunnels.filter { it.givesInternet }.flatMap { t -> t.rules.map { it.site } }.filter { it.isNotEmpty() }

    fun withTunnel(t: PortTunnel): Vault = copy(tunnels = if (tunnels.any { it.id == t.id }) tunnels.map { if (it.id == t.id) t else it } else tunnels + t)

    /** Whether other devices may use the proxy now, as [shareProxy] says. Not in Simple, which doesn't show it. */
    val shares: Boolean get() = shareProxy && !simple && chain.isNotEmpty()

    /** The networks that [wantedTunnels] are kept to. */
    val tunnelNets: Set<NetPin>
        get() = wantedTunnels.filter { !it.viaVpn }.mapNotNull { t -> profiles.firstOrNull { it.id == t.server }?.net }.toSet() - NetPin.ANY

    /**
     * Ports used to belong to a connection, and were open while it ran. Each becomes one of the [tunnels], on if it
     * was open just now. Also for connections that come from a link.
     */
    fun withPortsApart(): Vault {
        if (profiles.none { it.forwards.isNotEmpty() }) return this
        val known = tunnels.mapTo(HashSet()) { it.id }
        val new = profiles.flatMap { p ->
            p.forwards.map { f -> PortTunnel(if (known.add(f.id)) f.id else newId().also(known::add), p.id, f.copy(enabled = true), on = f.enabled && p.id in running, always = p.autoStart) }
        }
        return copy(profiles = profiles.map { if (it.forwards.isEmpty()) it else it.copy(forwards = emptyList()) }, tunnels = tunnels + new)
    }

    /** What keeps [t] from being saved, or null. */
    fun problemOf(t: PortTunnel): String? {
        val f = t.forward
        fun meets(a: String, b: String) = a == b || a in ANYWHERE || b in ANYWHERE
        val same = tunnels.filter { o -> o.id != t.id && o.reverse == t.reverse && o.forward.bindPort == f.bindPort && (!t.reverse || o.server == t.server) && meets(o.forward.bindHost, f.bindHost) }
        return when {
            sshServers.none { it.id == t.server } -> "Choose an SSH server"
            f.bindPort !in 1..65535 || f.hasTarget && f.targetPort !in 1..65535 -> "Ports are numbers from 1 to 65535"
            f.bindHost.isBlank() -> "Enter the address to listen on"
            f.hasTarget && f.targetHost.isBlank() -> "Enter where it leads"
            same.isNotEmpty() -> "Another one already uses port ${f.bindPort}" + if (t.reverse) " of this server" else ""
            !t.reverse && (f.bindPort == proxyPorts.socks || f.bindPort == proxyPorts.http) -> "Port ${f.bindPort} is the main proxy's. Choose another one"
            else -> null
        }
    }

    /**
     * The firewall is on: it holds ([AppRoutes.blocked] and [AppRoutes.kept]), whether or not a connection
     * runs. The system's VPN is up for exactly that time. Connections come and go inside it without a word to
     * the system, and on the way to one nothing goes out. While it is off, a connection is only a proxy.
     * In Simple, it is on together with the connection.
     */
    val on: Boolean get() = if (simple) chain.isNotEmpty() else power ?: appRoutes.keepBlocked

    /**
     * What was saved when a connection could take everybody's traffic without the firewall, or be told to stay
     * a proxy. Whoever used it as the VPN goes on that way; and now it is the firewall that makes the difference.
     */
    fun withFirewallChosen(): Vault {
        fun ended(entries: List<ChainEntry>) = entries.dropLast(1) + entries.takeLast(1).map { it.copy(vpn = true) }
        val was = power ?: (on || chain.ifEmpty { lastChain }.lastOrNull()?.vpn == true)
        return copy(power = was, chain = ended(chain), lastChain = ended(lastChain))
    }

    /** The firewall leads the traffic of all programs into the connection at the end of the [chain]. */
    val leads: Boolean get() = on && chain.lastOrNull()?.vpn == true

    /** Whether [app] may use the proxies on this device: not to get past the firewall. */
    fun mayUseProxy(app: String, current: NetPin): Boolean =
        !on || wayOfApp(app) != AppRoutes.BLOCK && (appRoutes.pinned[app] ?: current) == current

    /** The firewall keeps some app from [mayUseProxy]. */
    val limitsProxy: Boolean get() = on && (appRoutes.othersBlocked || appRoutes.pinned.isNotEmpty() || AppRoutes.BLOCK in appRoutes.apps.values)

    /** The firewall has something to do, now or once the phone is on another network. */
    val guards: Boolean get() = on && appRoutes.guards

    /** Names that apps look up have to come to Tunely while it is on, without a connection too. */
    val namesHere: Boolean get() = on && (ads.on || dns.alone)

    /**
     * Without a connection, all traffic passes through Tunely, so that sites blocked by name open ([DnsSettings.split]).
     * Not while some apps may only use the VPN: the names of all are then looked up by the network, which lies about such sites.
     */
    val splits: Boolean get() = on && dns.alone && dns.split && appRoutes.vpnOnly.isEmpty()

    /** See [AppRoutes.wall]. */
    fun wall(current: NetPin): Wall? = if (on) appRoutes.wall(current, looked) else null

    /** By app, or [AppRoutes.EVERY]: the filters that say something now. Where traffic goes is only settled while the VPN is on. */
    private val filtering: Map<String, List<Filter>>
        get() {
            if (appRoutes.filters.isEmpty()) return emptyMap()
            val vpn = leads
            return appRoutes.filters.mapValues { (_, list) -> list.filter { it.on && (it.target == AppRoutes.BLOCK || vpn && it.routes) } }.filterValues { it.isNotEmpty() }
        }

    /** The apps whose traffic has to pass through Tunely one by one: to show it, or to keep it from some places. */
    val looked: Set<String>
        get() = watched + filtering.keys.filter { it != AppRoutes.EVERY && (appRoutes.apps[it] ?: appRoutes.others) != AppRoutes.BLOCK } +
            (if (watchAll && watchDirect) appRoutes.appsOf(AppRoutes.DIRECT) else emptyList()) + (RuleRanks.of(this)?.held ?: emptySet()) - AppRoutes.ALWAYS_OUTSIDE

    /** The same for all apps that don't go direct. */
    val looksAtAll: Boolean get() = watchAll || AppRoutes.EVERY in filtering

    /** Apps that nothing was chosen for are in the VPN to be looked at, though they go direct. */
    val takesOthersIn: Boolean get() = watchAll && watchDirect && appRoutes.onlyListed

    val looks: Boolean get() = looksAtAll || looked.isNotEmpty()

    /** Whether the requests of [app] are noted. */
    fun records(app: String): Boolean = looksAtAll || app in looked

    /** The rules that hold: the user's, or Iran direct (unless it was turned off before there were rules). */
    val rules: Map<String, String> get() = siteRules ?: if (bypassIran) SiteRules.DEFAULT else emptyMap()

    /**
     * From before .ir had a rule of its own ([SiteRules.IR_SITES]): it gets one that sends it where Iran's
     * did, in every routing profile, so that nothing goes another way than it used to.
     */
    fun withIrSites(): Vault {
        if (irSitesApart) return this
        fun Map<String, String>.split() = this[SiteRules.IRAN]?.let { mapOf(SiteRules.IR_SITES to it) + this } ?: this
        return copy(irSitesApart = true, siteRules = rules.split(), savedRoutes = savedRoutes.map { it.copy(siteRules = it.siteRules.split()) })
    }

    /** On a network of the device's own ([app.tunely.Host.sharesOwnNetwork]) the proxy is shared, unless the user chose otherwise. */
    fun withSharing(ownNetwork: Boolean): Vault = if (shareChosen || !ownNetwork) this else copy(shareProxy = true)

    /** Whoever never changed the small buttons gets the ones that there are now. */
    fun withMoreShortcuts(): Vault =
        if (moreShortcuts) this else copy(moreShortcuts = true, shortcuts = if (shortcuts == Shortcuts.OLD_DEFAULT) Shortcuts.DEFAULT else shortcuts)

    /** Those of the [iranian] apps to suggest sending direct: nothing is chosen for them, and the user wasn't asked yet. */
    fun directToSuggest(iranian: Set<String>): Set<String> =
        if (appRoutes.onlyListed || appRoutes.othersBlocked || AppGroup.IRANIAN in appRoutes.groups) emptySet()
        else iranian - appRoutes.apps.keys - directAsked - groups.firstOrNull { it.ready }?.removed.orEmpty()

    /** The connections chosen for at least one rule. */
    val ruleConnections: List<String> get() = connectionsIn(siteTargets + appRoutes.filterTargets())

    private val siteTargets: List<String> get() = ownRules.filter { it.on }.map { it.target } + rules.values

    private fun connectionsIn(targets: Collection<String>): List<String> = targets.filter { it != AppRoutes.DIRECT && it != AppRoutes.BLOCK && it != SiteRules.VPN }.distinct()

    /** Something decides where traffic goes, so all of it has to be looked at. */
    val hasRules: Boolean get() = rules.isNotEmpty() || ownRules.any { it.on } || restDirect

    /** All that [hasRules] is about, to notice a change in it. */
    val routing: List<Any> get() = listOf(rules, ownRules, restDirect)

    /**
     * Private addresses have to go into the VPN, instead of staying on the local network, because some
     * of them belong to a company behind one of the connections.
     */
    val privateInVpn: Boolean
        get() = keyhanInVpn || ownRules.any { r ->
            r.on && r.target != AppRoutes.DIRECT && (r.target == SiteRules.VPN || r.target == AppRoutes.BLOCK || shownProfiles.any { it.id == r.target }) && r.sites.any(SiteText::isPrivate)
        } || appRoutes.filtersPrivate

    /** The connections that run while the VPN is on, and the private networks behind each: the VPN's own first. */
    val vpnNetsNow: List<Pair<String, List<String>>>
        get() = if (!leads) sideConnections.map { it to sideNets(it) }.filter { it.second.isNotEmpty() }
        else if (!vpnNetsOn || vpnNets.isEmpty()) emptyList()
        else (chain.asReversed().map { it.id } + proxies.map { it.id } + appConnections()).distinct().mapNotNull { id -> vpnNets[id]?.let { id to it } }

    /** Those of [netsOnly] that are to be up now. They need the firewall, which brings the traffic, and Simple doesn't know them. */
    val sideConnections: List<String> get() = if (simple || !on) emptyList() else netsOnly.filter { id -> id !in running && profiles.any { it.id == id && !it.isKeyhan } }

    /** What goes through the connection [id] of [netsOnly] while there is no VPN for all: its networks, and the addresses of the user's lists for it. */
    private fun sideNets(id: String): List<String> =
        ((if (vpnNetsOn) vpnNets[id].orEmpty() else emptyList()) + VpnNets.networks(ownRules.filter { it.on && it.target == id }.flatMap { it.sites })).distinct()

    /** Inside the VPN, each app has to be told apart: some go another way than the rest. */
    val splitsApps: Boolean get() = appRoutes.splits || restDirect && SiteRules.VPN in appRoutes.apps.values

    /** Every routing profile as it is now. There is always one, and [routeProfile] is one of them. */
    val routeProfiles: List<RouteProfile>
        get() = savedRoutes.map { if (it.id == routeProfile) it.filledFrom(this) else it }
            .ifEmpty { listOf(RouteProfile(routeProfile, RouteProfile.FIRST_NAME).filledFrom(this)) }

    /** The one in use. */
    val currentRoutes: RouteProfile get() = routeProfiles.let { all -> all.firstOrNull { it.id == routeProfile } ?: all.first() }

    /** With the routing profile [id] in use. The one before it keeps what was changed in it. */
    fun withRoutes(id: String): Vault {
        val all = routeProfiles
        val next = all.firstOrNull { it.id == id } ?: return this
        return if (id == routeProfile) this else copy(savedRoutes = all).filledFrom(next)
    }

    /** With [profile] added, and in use. */
    fun withNewRoutes(profile: RouteProfile): Vault = copy(savedRoutes = routeProfiles + profile).filledFrom(profile)

    fun withRoutesNamed(id: String, name: String): Vault =
        copy(savedRoutes = routeProfiles.map { if (it.id == id) it.copy(name = name) else it })

    /** Without the routing profile [id]. If it was in use, the first of the others is now. The last one stays. */
    fun withoutRoutes(id: String): Vault {
        val left = routeProfiles.filter { it.id != id }
        if (left.isEmpty()) return this
        return copy(savedRoutes = left).let { if (id == routeProfile) it.filledFrom(left.first()) else it }
    }

    private fun filledFrom(p: RouteProfile): Vault =
        copy(routeProfile = p.id, appRoutes = p.appRoutes, siteRules = p.siteRules, ownRules = p.ownRules, restDirect = p.restDirect)

    /** See [Store.effectiveDns]. */
    val effectiveDns: DnsSettings
        get() = chain.lastOrNull()?.takeIf { it.vpn }?.let { e -> profiles.firstOrNull { it.id == e.id }?.dns } ?: dns

    /** With [rule] added, or in the place of the one it was made from. */
    fun withOwnRule(rule: OwnRule): Vault =
        copy(ownRules = if (ownRules.any { it.id == rule.id }) ownRules.map { if (it.id == rule.id) rule else it } else ownRules + rule)

    /** [key]'s traffic goes to [target] from now on; null removes the rule. */
    fun withRule(key: String, target: String?): Vault =
        if (target != null) copy(siteRules = rules + (key to target)) else copy(siteRules = rules - key, lastRules = lastRules + rules.filterKeys { it == key })

    /**
     * What "Connect" starts: the chain as it runs or last ran, or before there was one, the first
     * connection as the VPN.
     */
    val plan: List<ChainEntry>
        get() = chain.ifEmpty { lastChain }.ifEmpty { listOfNotNull(shownProfiles.firstOrNull { !it.isKeyhan }?.let { ChainEntry(it.id, vpn = true) }) }

    /** [plan] with [id] at its end, in the place of the one that is there now. */
    fun planWith(id: String): List<ChainEntry> =
        (if (simple) emptyList() else plan.dropLast(1)).filter { it.id != id }.map { it.copy(vpn = false) } + ChainEntry(id, vpn = true)

    /** [entries] without what can't run: what is not there any more, comes twice, or comes after a VPN. */
    fun runnable(entries: List<ChainEntry>): List<ChainEntry> {
        val shown = shownProfiles.mapTo(HashSet()) { it.id }
        val known = entries.filter { it.id in shown }.distinctBy { it.id }
        return known.mapIndexed { i, e -> if (i < known.lastIndex) e.copy(vpn = false) else e }
    }

    /**
     * Where the traffic of [app] goes while the VPN is on: a connection's id, [AppRoutes.DIRECT],
     * [AppRoutes.BLOCK], or [SiteRules.VPN] for the VPN's own connection. Rules can send single sites elsewhere.
     */
    fun wayOfApp(app: String): String {
        val own = appRoutes.apps[app]
        return when {
            app in AppRoutes.ALWAYS_OUTSIDE -> AppRoutes.DIRECT
            own != null -> own
            appRoutes.othersBlocked -> AppRoutes.BLOCK
            appRoutes.onlyListed || restDirect || isNearbyApp(app) -> AppRoutes.DIRECT
            else -> SiteRules.VPN
        }
    }

    /** All other apps use the VPN, but without a choice of its own [app] stays off it, to reach devices nearby. */
    fun isNearbyApp(app: String): Boolean = bypassLan && app in LocalWifiApps.packages &&
        !appRoutes.othersBlocked && !appRoutes.onlyListed && !restDirect

    /** What was chosen for all apps without a choice of their own: [SiteRules.VPN], [AppRoutes.DIRECT] or [AppRoutes.BLOCK]. */
    val othersWay: String get() = appRoutes.others.let { if (it == SiteRules.VPN && restDirect) AppRoutes.DIRECT else it }

    /** An app without a choice of its own uses the VPN, so what can be chosen is which ones don't. */
    val allUseVpn: Boolean get() = appRoutes.others == SiteRules.VPN && !restDirect

    /** The apps among [known] that go through the VPN's own connection: when [allUseVpn] nearly all, otherwise those sent there. */
    fun vpnApps(known: Collection<String>): Set<String> {
        val ways = waysOf(SiteRules.VPN)
        return known.filterTo(LinkedHashSet()) { (if (allUseVpn) wayOfApp(it) else appRoutes.apps[it]) in ways }
    }

    /** What [target] stands for: itself, and for the VPN also the connection that has it. */
    private fun waysOf(target: String): Set<String?> = if (target == SiteRules.VPN) setOf(target, plan.lastOrNull()?.id) else setOf(target)

    /** The user's own lists of sites that go [target]: a connection's id, or what [AppRoutes] and [SiteRules] have for it. */
    fun ownRulesTo(target: String): List<OwnRule> = waysOf(target).let { ways -> ownRules.filter { it.on && it.target in ways } }

    /** The countries and services whose sites go [target]. */
    fun rulesTo(target: String): List<String> = waysOf(target).let { ways -> rules.filterValues { it in ways }.keys.toList() }

    /** Puts the apps [on] into the VPN and takes [off] out of it. What was chosen for all others stays as it is. */
    fun withVpnApps(on: Collection<String>, off: Collection<String>): Vault {
        // Without a choice they are in it by themselves, except for those that look for devices nearby.
        val (free, chosen) = on.partition { allUseVpn && !isNearbyApp(it) }
        val direct = off.filter { allUseVpn && !isNearbyApp(it) }
        // Against what their group says.
        val apart = (on.associateWith { SiteRules.VPN } + off.associateWith { if (allUseVpn) AppRoutes.DIRECT else currentRoutes.rest }).filterKeys { groupFor(it) != null }
        return copy(appRoutes = appRoutes.copy(apps = appRoutes.apps - free.toSet() - off.toSet() + chosen.associateWith { SiteRules.VPN } + direct.associateWith { AppRoutes.DIRECT } + apart, vpnOnly = appRoutes.vpnOnly - off.toSet()).settled())
    }

    /**
     * Makes [pkgs] the apps that never go out but through a VPN connection ([AppRoutes.vpnOnly]). One that has
     * a connection of its own keeps it. Those that were so before go on through the VPN while it is on.
     */
    fun withVpnOnly(pkgs: Set<String>): Vault {
        val ways = appRoutes.apps
        // Like all others again, which are in it by themselves.
        val free = (appRoutes.vpnOnly - pkgs).filter { ways[it] == SiteRules.VPN && allUseVpn && !isNearbyApp(it) }
        val changed = pkgs.filter { ways[it] == AppRoutes.DIRECT || ways[it] == AppRoutes.BLOCK }
        return copy(appRoutes = appRoutes.copy(apps = ways - free.toSet() - changed.toSet(), vpnOnly = pkgs).settled())
    }

    /**
     * What runs in the place of the [chain] while the user has none on, for the apps that may only use the VPN and
     * have no connection of their own: what "Connect" would start, but nobody else's traffic goes into it.
     */
    val alone: List<ChainEntry>
        get() = if (!on || chain.isNotEmpty() || appRoutes.vpnOnly.none { appRoutes.apps[it] == SiteRules.VPN }) emptyList()
        else runnable(plan).map { it.copy(vpn = false) }

    /** The network that the traffic of the connection [id] is kept to: that of the first one on its way. */
    fun netOf(id: String): NetPin = (pathOf(id).firstOrNull() ?: id).let { first -> profiles.firstOrNull { it.id == first }?.net } ?: NetPin.ANY

    /**
     * The connections that have to run a second time over another network than [current], the phone's
     * own: for apps that may only use that one, while the connection they go through follows the phone.
     */
    fun copies(current: NetPin): List<NetCopy> {
        val vpn = leads
        if (current == NetPin.ANY || !on) return emptyList()
        val top = plan.lastOrNull()?.id ?: return emptyList()
        val runs = (running + alone.map { it.id } + appConnections()).toSet()
        val byRules = if (!vpn) emptyList() else connectionsIn(siteTargets.map { if (it == SiteRules.VPN) top else it })
        return appRoutes.pinned.filter { (app, net) -> net != current && (vpn || app in appRoutes.vpnOnly) }.flatMap { (app, net) ->
            val own = appRoutes.apps[app]
            val way = wayOfApp(app)
            val byFilters = if (!vpn || way == AppRoutes.BLOCK) emptyList() else connectionsIn(appRoutes.filterTargets(app).map { if (it == SiteRules.VPN) top else it })
            byFilters.map { it to net } + when {
                way == AppRoutes.BLOCK -> emptyList()
                // Rules hold for it, though nothing else goes into the VPN.
                way == AppRoutes.DIRECT -> if (own == null && restDirect && !appRoutes.onlyListed) byRules else emptyList()
                else -> byRules + (if (way == SiteRules.VPN) top else way)
            }.map { it to net }
        }.distinct().filter { (id, _) -> id in runs && netOf(id) == NetPin.ANY }
            .map { (id, net) -> NetCopy(pathOf(id).ifEmpty { listOf(id) }, net) }
            .filter { c -> c.path.all { id -> profiles.any { it.id == id && it.canRunTwice } } }
    }

    /** Every connection that the user started, each after the one it goes through. */
    val running: List<String> get() = chain.map { it.id } + proxies.map { it.id }

    /** There is something for [Store.runLast] to bring back. */
    val hasLast: Boolean get() = lastChain.isNotEmpty() || lastProxies.isNotEmpty()

    /** The way to the running [id]: the connections it goes through, the direct one first, and itself. */
    fun pathOf(id: String): List<String> {
        val i = chain.indexOfFirst { it.id == id }
        if (i >= 0) return chain.take(i + 1).map { it.id }
        val e = proxies.firstOrNull { it.id == id } ?: return alone.map { it.id }.let { ids -> ids.take(ids.indexOf(id) + 1) }
        return (if (e.via.isEmpty()) emptyList() else pathOf(e.via)) + id
    }

    /** [id] and everything that goes through it, that last one first. Empty if it does not run. */
    fun above(id: String): List<String> {
        if (id !in running) return emptyList()
        val i = chain.indexOfFirst { it.id == id }
        val all = if (i >= 0) chain.drop(i).map { it.id }.toMutableList() else mutableListOf(id)
        proxies.forEach { if (it.via in all && it.id !in all) all += it.id }
        return all.asReversed()
    }

    /** Without [id] and everything that goes through it. */
    fun without(id: String): Vault {
        val gone = above(id).toSet()
        return copy(chain = chain.filter { it.id !in gone }, proxies = proxies.filter { it.id !in gone })
    }

    /** With [id] as a proxy of its own, through the running [via] if that isn't empty. Null if that can't be. */
    fun withProxy(id: String, via: String): Vault? {
        if (id in running || (via.isNotEmpty() && via !in running)) return null
        return copy(proxies = proxies + ProxyEntry(id, via))
    }

    /**
     * With [id] holding the device's traffic, through the running proxy [via] if that isn't empty. A
     * proxy that already runs keeps its own way. Null while another connection has the traffic.
     */
    fun withVpn(id: String, via: String): Vault? {
        if (chain.isNotEmpty()) return null
        val below = if (id in running) pathOf(id) - id else if (via.isEmpty()) emptyList() else pathOf(via).ifEmpty { return null }
        return copy(
            chain = below.map { ChainEntry(it) } + ChainEntry(id, vpn = true),
            proxies = proxies.filter { it.id != id && it.id !in below },
        )
    }

    /**
     * With [entries] as the way of the device's traffic, each through the one before it. What runs on the
     * same way already goes on; what was only there for the old way is gone.
     */
    fun withPlan(entries: List<ChainEntry>): Vault {
        val ids = runnable(entries).map { it.id }
        if (ids.isEmpty()) return this
        var v = withoutVpn(keep = ids.toSet())
        ids.forEachIndexed { i, id -> if (id in v.running && v.pathOf(id) != ids.take(i + 1)) v = v.without(id) }
        ids.dropLast(1).forEachIndexed { i, id -> if (id !in v.running) v = v.withProxy(id, if (i == 0) "" else ids[i - 1]) ?: return this }
        return v.withVpn(ids.last(), ids.dropLast(1).lastOrNull().orEmpty()) ?: this
    }

    /** Without the connection that has the device's traffic, and without those that only it went through, but for [keep]. */
    fun withoutVpn(keep: Set<String> = emptySet()): Vault {
        val top = chain.lastOrNull()?.takeIf { it.vpn } ?: return this
        return chain.dropLast(1).asReversed().fold(without(top.id).settled()) { v, e ->
            if (e.id in keep || v.proxies.any { it.via == e.id }) v else v.without(e.id)
        }
    }

    /** When nothing in the chain has the device's traffic any more, what is left of it are proxies. */
    fun settled(): Vault {
        if (chain.isEmpty() || chain.last().vpn) return this
        val left = chain.mapIndexed { i, e -> ProxyEntry(e.id, if (i == 0) "" else chain[i - 1].id) }
        return copy(chain = emptyList(), proxies = left + proxies)
    }

    /** The connections to list: all of them, less the saved Keyhan one while Keyhan is off, and logins that only give. */
    val shownProfiles: List<Profile> get() = profiles.filterNot { it.gives || it.isKeyhan && !keyhanOn }

    /**
     * Turns Keyhan on or off. Off takes it out of the chain, with what ran on top of it, and gives its
     * apps back to the VPN's connection, so nothing waits for it. The licence stays saved.
     */
    fun withKeyhan(on: Boolean): Vault {
        if (on) return copy(keyhanOn = true)
        val ids = profiles.filter { it.isKeyhan }.map { it.id }.toSet()
        val chain = chain.takeWhile { it.id !in ids }
        val stopped = ids.flatMap(::above).toSet()
        return copy(
            keyhanOn = false,
            chain = chain,
            lastChain = lastChain.takeWhile { it.id !in ids },
            proxies = ids.fold(this) { v, id -> v.without(id) }.proxies,
            lastProxies = lastProxies.filter { it.id !in ids },
            profiles = profiles.map { if (it.active && it.id in stopped) it.copy(active = false) else it },
            appRoutes = ids.fold(appRoutes) { r, id -> r.without(id) },
            savedRoutes = savedRoutes.map { p -> p.copy(appRoutes = ids.fold(p.appRoutes) { r, id -> r.without(id) }) },
            paused = paused - ids,
        )
    }

    /**
     * Connections that must run next to the chain because apps or rules were given to them: while a VPN is
     * on, and otherwise only those of apps that may use nothing else ([AppRoutes.vpnOnly]). Not those
     * already in the chain. Those of [netsOnly] run as long as the firewall is on. [apps] false leaves out those
     * of apps and networks. Those of [tunnelConnections] always run.
     */
    fun appConnections(apps: Boolean = true): List<String> {
        val vpn = leads
        val shown = shownProfiles.map { it.id }.toSet()
        val wanted = tunnelConnections +
            (if (apps) sideConnections else emptyList()) +
            if (!vpn) (if (apps && on) appRoutes.vpnOnly.mapNotNull { appRoutes.apps[it] } else emptyList())
            else (if (apps) appRoutes.connections else emptyList()) + ruleConnections.filter { it in shown }
        val others = running + alone.map { it.id }
        return wanted.distinct().filter { id -> id !in paused && id !in others && profiles.any { it.id == id } }
    }

    /**
     * True while the VPN carries traffic for Keyhan, all of it or that of some apps. Keyhan leads to
     * a company network, so private addresses have to go into the VPN then.
     */
    val keyhanInVpn: Boolean
        get() {
            val top = chain.lastOrNull()?.takeIf { leads } ?: return false
            val ids = profiles.filter { it.isKeyhan }.map { it.id }
            return top.id in ids || appRoutes.connections.any { it in ids }
        }

    companion object {
        /** A new install: nobody chose a mode yet, and the ad blocker is on in both. */
        fun fresh() = Vault(mode = AppMode.ASK, ads = AdSettings(on = true), irSitesApart = true, moreShortcuts = true)
    }
}

/** The ports on 127.0.0.1 that lead to the VPN's connection. Both take SOCKS5 as well as HTTP. */
@Serializable
data class ProxyPorts(val socks: Int = 1080, val http: Int = 8080) {
    /** Why they can't be used, or null. Below 1024 a program needs special rights. */
    val problem: String?
        get() = when {
            listOf(socks, http).any { it !in 1024..65535 } -> "A port is a number between 1024 and 65535"
            socks == http -> "The two ports have to be different"
            else -> null
        }
}

/** The way to a connection, the direct one first, that also has to run over [net]. */
data class NetCopy(val path: List<String>, val net: NetPin) {
    companion object {
        /** What a connection's second run is known by, next to the first with its [id]. */
        fun key(id: String, net: NetPin) = "$id@$net"
    }
}

/**
 * Who has no internet: [apps], or with [allBut] everybody else. Of those, [mobile] get it after all, over
 * the other network that they are kept to, mostly mobile data, [tunneled] through their VPN connections only, and the [looked] ones as usual, unless
 * they are blocked: they are here to be looked at.
 */
data class Wall(val apps: Set<String>, val allBut: Boolean, val mobile: Set<String> = emptySet(), val looked: Set<String> = emptySet(), val tunneled: Set<String> = emptySet()) {
    /** Somebody has to carry what they send. */
    val carries: Boolean get() = mobile.isNotEmpty() || looked.isNotEmpty() || tunneled.isNotEmpty()
}

/**
 * A named set of answers to "what goes where": the ways of apps, the rules for sites and addresses, and
 * what happens to all the rest. One is in use at a time, and what the user changes is changed in that one.
 */
@Serializable
data class RouteProfile(
    val id: String = newId(),
    val name: String = "",
    val appRoutes: AppRoutes = AppRoutes(),
    val siteRules: Map<String, String> = emptyMap(),
    val ownRules: List<OwnRule> = emptyList(),
    val restDirect: Boolean = false,
) {
    fun filledFrom(v: Vault): RouteProfile = copy(appRoutes = v.appRoutes, siteRules = v.rules, ownRules = v.ownRules, restDirect = v.restDirect)

    /** Without the connection [id], which was deleted. */
    fun without(id: String): RouteProfile = copy(
        appRoutes = appRoutes.without(id),
        siteRules = siteRules.filterValues { it != id },
        ownRules = ownRules.freeOf(id),
    )

    /** What it does, in a few words: "All apps blocked, but 2 use the VPN, 3 direct · 1 rule". */
    val summary: String
        get() {
            val ways = appRoutes.apps.values
            val own = ways.count { it != AppRoutes.DIRECT && it != AppRoutes.BLOCK && it != SiteRules.VPN }
            val vpn = ways.count { it == SiteRules.VPN }
            val direct = ways.count { it == AppRoutes.DIRECT }
            val blocked = ways.count { it == AppRoutes.BLOCK }
            val rules = siteRules.size + ownRules.count { it.on }
            val rest = when {
                appRoutes.othersBlocked -> "All apps blocked"
                appRoutes.onlyListed || restDirect -> "All apps direct"
                else -> "All apps use the VPN"
            }
            val but = listOfNotNull(
                "$vpn ${if (vpn == 1) "uses" else "use"} the VPN".takeIf { vpn > 0 && !rest.endsWith("VPN") },
                "$own on ${if (own == 1) "its" else "their"} own connection".takeIf { own > 0 }, "$direct direct".takeIf { direct > 0 }, "$blocked blocked".takeIf { blocked > 0 },
                appRoutes.pinned.size.let { n -> "$n kept to one network".takeIf { n > 0 } },
            )
            return rest + (if (but.isEmpty()) "" else ", but " + but.joinToString(", ")) +
                when (rules) {
                    0 -> ""
                    1 -> " · 1 rule"
                    else -> " · $rules rules"
                }
        }

    companion object {
        /** The one that holds what was set before there were profiles. */
        const val FIRST = "first"
        const val FIRST_NAME = "Default"
    }
}

/**
 * One network of a computer, which apps can be kept to ([AppRoutes.exits]): the [card] as the system calls it, such
 * as wlan0, en0 or Ethernet 2, and the [name] that people know it by. With a [gateway], what goes there leaves by that
 * address in the card's network, and not by the one that the network gave.
 */
@Serializable
data class Exit(val card: String, val name: String = "", val gateway: String = "") {
    /** Two with the same one are the same, whatever their names. */
    val id: String get() = if (gateway.isEmpty()) card else "$card>$gateway"
    val title: String get() = name.ifEmpty { card } + if (gateway.isEmpty()) "" else " via $gateway"
}

/** What the user typed stays, switched off until it has somewhere to go, when the connection [id] is deleted. */
fun List<OwnRule>.freeOf(id: String): List<OwnRule> = map { if (it.target == id) it.copy(target = SiteRules.VPN, on = false) else it }

/** Which connection each app uses while the VPN is on. */
@Serializable
data class AppRoutes(
    /**
     * Package name, or on a Mac the app's path → the id of its connection, [DIRECT], [BLOCK], or
     * [SiteRules.VPN] for the VPN's own connection, whatever the rest does. Apps not listed use that too,
     * unless [othersDirect], [othersBlocked] or [Vault.restDirect] says otherwise.
     */
    val apps: Map<String, String> = emptyMap(),
    /** Apps not listed stay out of the VPN. Only counts once some app is to use it; see [onlyListed]. */
    val othersDirect: Boolean = false,
    /** From before Tunely had a switch of its own: blocked apps stayed so without a connection. Only counts while [Vault.power] is null. */
    val keepBlocked: Boolean = false,
    /** Apps not listed have no internet, so only the listed ones do. Wins over [othersDirect]. */
    val othersBlocked: Boolean = false,
    /** Package name → the one kind of network it may use, whichever way it goes. Read [pinned] instead. */
    val nets: Map<String, NetPin> = emptyMap(),
    /** On a computer: an app that goes [DIRECT] → the only network it goes out by. Read [routed] instead. */
    val exits: Map<String, Exit> = emptyMap(),
    /** The id of an [AppGroup] → where its apps go, as in [apps]. A group that isn't here says nothing. */
    val groups: Map<String, String> = emptyMap(),
    /** What of [apps] was put there for a group, and not chosen by the user; see [regrouped]. */
    val byGroup: Map<String, String> = emptyMap(),
    /**
     * Apps that go through a VPN connection or nowhere, also while the VPN is off for all others.
     * Which one is in [apps], as for any other; see [settled].
     */
    val vpnOnly: Set<String> = emptySet(),
    /** Package name, or [EVERY] → what happens to its traffic to some places. No list in it is empty. */
    @SerialName("denied") val filters: Map<String, List<Filter>> = emptyMap(),
) {
    /** All that says where whole apps go, to notice a change in it: whether for a group or not makes no difference. */
    val ways: AppRoutes get() = copy(filters = emptyMap(), groups = emptyMap(), byGroup = emptyMap())

    /** The apps that may only use one kind of network. They have to be in the VPN for that, the direct ones too. */
    val pinned: Map<String, NetPin> get() = if (nets.isEmpty()) nets else nets.filter { (app, net) -> net != NetPin.ANY && app !in ALWAYS_OUTSIDE }

    fun withNet(app: String, net: NetPin): AppRoutes = copy(nets = if (net == NetPin.ANY) nets - app else nets + (app to net))

    /** The apps that go out by one network of the computer, or nowhere. */
    val routed: Map<String, Exit> get() = if (exits.isEmpty()) exits else exits.filterKeys { apps[it] == DIRECT }

    /** With [app] going out by [exit] only, around the VPN. */
    fun withExit(app: String, exit: Exit): AppRoutes = copy(apps = apps + (app to DIRECT), exits = exits + (app to exit)).settled()

    /** Makes [pkgs] the apps that go out by [exit]. Its other apps do what all others do. */
    fun withExits(exit: Exit, pkgs: Collection<String>): AppRoutes {
        val left = routed.filterValues { it.id == exit.id }.keys - pkgs.toSet()
        return copy(apps = apps - left + pkgs.associateWith { DIRECT }, exits = exits - left + pkgs.associateWith { exit }).settled()
    }

    /**
     * After [apps] changed: an app that was given another way has no network of its own any more. A [vpnOnly] app that lost its connection uses the VPN's own, and never what all
     * others do. One that was sent [DIRECT] or to [BLOCK] is not one any more.
     */
    fun settled(): AppRoutes {
        if (exits.size != routed.size) return copy(exits = routed).settled()
        if (vpnOnly.isEmpty()) return this
        val left = vpnOnly.filterTo(LinkedHashSet()) { apps[it] != DIRECT && apps[it] != BLOCK && it !in ALWAYS_OUTSIDE }
        return copy(apps = apps + (left - apps.keys).associateWith { SiteRules.VPN }, vpnOnly = left)
    }

    /** With [filter] for [app], in the place of what was there about the same traffic. */
    fun withFilter(app: String, filter: Filter): AppRoutes {
        val list = filters[app].orEmpty()
        return copy(filters = filters + (app to if (list.any(filter::sameAs)) list.map { if (it.sameAs(filter)) filter else it } else list + filter))
    }

    /** Without what [app] has about the same traffic as [filter]. */
    fun withoutFilter(app: String, filter: Filter): AppRoutes {
        val list = filters[app].orEmpty().filterNot(filter::sameAs)
        return copy(filters = if (list.isEmpty()) filters - app else filters + (app to list))
    }

    /** Where filters send traffic: that of [app], or of any app. */
    fun filterTargets(app: String? = null): List<String> =
        (if (app == null) filters.values else listOfNotNull(filters[app], filters[EVERY])).flatten().filter { it.on && it.routes }.map { it.target }.distinct()

    /** A filter is about private addresses, which otherwise don't come to Tunely. */
    val filtersPrivate: Boolean get() = filters.values.any { list -> list.any { it.on && it.target != DIRECT && it.target != Filter.ALLOW && SiteText.isPrivate(it.site) } }

    private val blocking: Int get() = filters.values.sumOf { list -> list.count { it.on && it.target == BLOCK } }

    /** What of [filters] the VPN has to be made anew for. All else is looked up for each connection. */
    val filterNeeds: List<Any> get() = listOf(filters.mapValues { (_, l) -> l.filter { it.on && it.target != Filter.ALLOW }.map { it.target }.toSet() }.filterValues { it.isNotEmpty() }, filtersPrivate)

    /** Without the connection [id], which was deleted: its apps are freed, and its filters stay, switched off. */
    fun without(id: String): AppRoutes = assign(id, emptyList()).copy(
        groups = groups.filterValues { it != id }, byGroup = byGroup.filterValues { it != id },
        filters = filters.mapValues { (_, l) -> l.map { if (it.target == id) it.copy(target = SiteRules.VPN, on = false) else it } },
    )

    /** Where apps not listed go: [DIRECT], [BLOCK] or [SiteRules.VPN]. */
    val others: String get() = if (othersBlocked) BLOCK else if (othersDirect) DIRECT else SiteRules.VPN

    fun withOthers(way: String): AppRoutes = copy(othersDirect = way == DIRECT, othersBlocked = way == BLOCK)

    /** The blocked apps among those listed. */
    val blocked: Set<String> get() = apps.filterValues { it == BLOCK }.keys - ALWAYS_OUTSIDE

    /** [pinned], without those that have no internet anyway. */
    val kept: Map<String, NetPin> get() = pinned.filterKeys { app -> (apps[app] ?: others) != BLOCK }

    /** What the firewall does, in a few words: "2 apps blocked, 1 app only on Wi-Fi". Empty for nothing. */
    val firewallSummary: String
        get() {
            val wifi = kept.count { it.value == NetPin.WIFI }
            val wired = kept.count { it.value == NetPin.LAN }
            val mobile = kept.size - wifi - wired
            fun apps(n: Int) = if (n == 1) "1 app" else "$n apps"
            return listOfNotNull(
                if (othersBlocked) "Only apps you chose have internet" else "${apps(blocked.size)} blocked".takeIf { blocked.isNotEmpty() },
                "${apps(wifi)} only on Wi-Fi".takeIf { wifi > 0 }, "${apps(mobile)} only on mobile data".takeIf { mobile > 0 },
                "${apps(wired)} only on a wired network".takeIf { wired > 0 }, "${apps(routed.size)} on a network of ${if (routed.size == 1) "its" else "their"} own".takeIf { routed.isNotEmpty() },
                "${apps(vpnOnly.size)} only through the VPN".takeIf { vpnOnly.isNotEmpty() },
                blocking.let { n -> (if (n == 1) "1 destination blocked" else "$n destinations blocked").takeIf { n > 0 } },
            ).joinToString(", ")
        }

    /** There is something here that holds without a VPN connection too. */
    val guards: Boolean get() = othersBlocked || blocked.isNotEmpty() || kept.isNotEmpty() || blocking > 0 || vpnOnly.isNotEmpty() || routed.isNotEmpty()

    /**
     * What the firewall has to do by itself while no connection has the VPN and the phone uses the network
     * [current]. Null for nothing. An app that is on its own network anyway is left alone, which costs nothing.
     * The [looked] ones are taken in on every network, the blocked ones among them too, to see what they try.
     * A [vpnOnly] one is never left alone.
     */
    fun wall(current: NetPin, looked: Set<String> = emptySet()): Wall? {
        val away = (kept - vpnOnly).filterValues { it != current }
        // Wi-Fi that the phone itself doesn't use is not there, or has no internet, unless a cable is in. The others can be asked for.
        val mobile = away.filterValues { it != NetPin.WIFI || current == NetPin.LAN }.keys
        if (othersBlocked) return Wall(apps.filterValues { it != BLOCK }.keys - away.keys - looked - vpnOnly + ALWAYS_OUTSIDE, allBut = true, mobile, looked, vpnOnly)
        return (blocked + away.keys + looked + vpnOnly).takeIf { it.isNotEmpty() }?.let { Wall(it, allBut = false, mobile, looked, vpnOnly) }
    }

    /** The connections chosen for at least one app. */
    val connections: List<String> get() = apps.values.filter { it != DIRECT && it != BLOCK && it != SiteRules.VPN }.distinct()

    /** Some app goes another way than the VPN's own, so inside the VPN each one has to be told apart. */
    val splits: Boolean get() = connections.isNotEmpty() || BLOCK in apps.values || othersBlocked || pinned.isNotEmpty() || vpnOnly.isNotEmpty()

    /** True when only apps sent there use the VPN. With none, that would leave nothing in it. */
    val onlyListed: Boolean get() = othersDirect && !othersBlocked && (connections.isNotEmpty() || SiteRules.VPN in apps.values)

    /** The apps let into the VPN when it is [onlyListed]. Those without internet too: it is refused there. */
    val inside: Set<String> get() = apps.filterValues { it != DIRECT }.keys + pinned.keys - ALWAYS_OUTSIDE

    /**
     * The apps left out of the VPN otherwise, besides Tunely itself. With [localDirect] ("Local network
     * goes direct"), also those of [LocalWifiApps] without a connection of their own.
     */
    fun outside(localDirect: Boolean): Set<String> =
        apps.filterValues { it == DIRECT }.keys - pinned.keys + ALWAYS_OUTSIDE +
            (if (localDirect && !othersBlocked) LocalWifiApps.packages - inside else emptySet())

    fun appsOf(target: String): List<String> = apps.filterValues { it == target }.keys.toList()

    /** Makes [pkgs] the apps of [target]: they leave whatever they used, and its other apps are freed. */
    fun assign(target: String, pkgs: Collection<String>): AppRoutes =
        copy(apps = apps.filterValues { it != target } + pkgs.associateWith { target }).settled()

    companion object {
        /** In [apps]: stays out of the VPN and uses the phone's own internet. */
        const val DIRECT = "direct"

        /** In [apps]: has no internet while Tunely is on, with a VPN connection and without. Also a rule's target. */
        const val BLOCK = "block"

        /** Not in [apps]: stands for [vpnOnly] where the apps of a way are picked. */
        const val VPN_ONLY = "vpn-only"

        /** In [filters]: every app. */
        const val EVERY = "*"

        const val ANDROID_AUTO = "com.google.android.projection.gearhead"

        /**
         * Apps that don't work inside any VPN, so they are never put in it, whatever [apps] says.
         * Android Auto talks to the car over the car's own Wi-Fi and won't connect from inside a VPN.
         * The apps it shows, such as maps and music, are separate and keep using the VPN.
         */
        val ALWAYS_OUTSIDE = setOf(ANDROID_AUTO)
    }
}

/** One server in a subscription, as last downloaded. */
@Serializable
data class SubNode(
    val link: String,
    val name: String,
    /** vless, vmess, trojan, shadowsocks */
    val protocol: String = "",
    val host: String = "",
    val port: Int = 0,
)

/**
 * A V2Ray subscription link. Its servers are kept here; the ones picked for the home screen are
 * ordinary saved connections with [Profile.subId] set, and follow the subscription on update.
 */
@Serializable
data class Subscription(
    val id: String = newId(),
    val name: String = "",
    val url: String = "",
    val nodes: List<SubNode> = emptyList(),
    /** When the last update succeeded (ms), or 0 if it never has. */
    val updatedAt: Long = 0,
    /** Why the last update failed, or empty. */
    val error: String = "",
    /** From the subscription-userinfo header, in bytes and seconds; 0 when not given. */
    val upload: Long = 0,
    val download: Long = 0,
    val total: Long = 0,
    val expire: Long = 0,
) {
    val displayName: String
        get() = name.ifBlank { url.substringAfter("://").substringBefore('/').ifBlank { "Subscription" } }
}

/**
 * Which way the VPN's DNS questions go.
 *
 * REMOTE     The far end of the chain resolves names (hev's mapped DNS). No DNS server of ours.
 * TUNNEL     Our DNS servers, asked through the whole chain (the VPN connection's proxy).
 * FIRST_HOP  Our DNS servers, asked through the first connection of the chain only.
 * DIRECT     Our DNS servers, asked from the phone's own network, outside the VPN.
 */
@Serializable
enum class DnsRoute { REMOTE, TUNNEL, FIRST_HOP, DIRECT }

@Serializable
data class DnsSettings(
    val route: DnsRoute = DnsRoute.REMOTE,
    /**
     * Servers to ask, in order; the next one is tried if one fails. Each is one of:
     * 1.1.1.1 or 1.1.1.1:53 (plain DNS), tcp://1.1.1.1 (plain DNS over TCP),
     * https://cloudflare-dns.com/dns-query (DoH), tls://dns.google or tls://dns.google:853 (DoT).
     */
    val servers: List<String> = DEFAULT_SERVERS,
    /** Keep answers for their TTL, so a name is asked once. */
    val cache: Boolean = true,
    /**
     * Only in the global settings: [servers] are asked while no connection has the VPN too, then
     * directly. Otherwise names are looked up as if Tunely weren't there, by the DNS server of the network.
     */
    val alone: Boolean = false,
    /** Only in the global settings, and with [alone]: what goes out directly gets past blocks of a site's name, see [app.tunely.vpn.SplitHello]. */
    val split: Boolean = false,
) {
    companion object {
        /** By address, so that nothing has to be looked up first and no network sees a name that it could block. */
        val DEFAULT_SERVERS = listOf("https://1.1.1.1/dns-query", "tls://8.8.8.8")
        /** The default before that. */
        val OLD_SERVERS = listOf("https://cloudflare-dns.com/dns-query", "tls://dns.google")
    }
}

/** How much the ad blocker's list holds: the more, the likelier it is that an app or a site misses something. */
@Serializable
enum class AdList { LIGHT, NORMAL, PRO }

@Serializable
data class AdSettings(
    val on: Boolean = false,
    val list: AdList = AdList.NORMAL,
    /** Also a list for Persian sites and apps. */
    val iran: Boolean = true,
    /** Sites that are never blocked, with all names under them. */
    val allowed: Set<String> = emptySet(),
    /** The same for those that are always blocked while it is on. Of two names here and there, the longer one holds. */
    val blocked: Set<String> = emptySet(),
) {
    fun allow(name: String) = copy(allowed = allowed + name, blocked = blocked - name)
    fun block(name: String) = copy(allowed = allowed - name, blocked = blocked + name)
}

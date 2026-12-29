package app.tunely.mac

import app.tunely.Background
import app.tunely.Host
import app.tunely.XrayCore
import app.tunely.data.AppRoutes
import app.tunely.data.RuleRanks
import app.tunely.data.DnsRoute
import app.tunely.data.DnsSettings
import app.tunely.data.LogBus
import app.tunely.data.Net
import app.tunely.data.NetPin
import app.tunely.data.Profile
import app.tunely.data.SiteRules
import app.tunely.data.Store
import app.tunely.data.Usage
import app.tunely.data.Vault
import app.tunely.geo.AdBlock
import app.tunely.geo.GeoRules
import app.tunely.keyhan.KeyhanException
import app.tunely.service.Link
import app.tunely.service.OnNet
import app.tunely.tunnel.VpnConfigException
import app.tunely.vpn.DnsFront
import app.tunely.vpn.DnsResolver
import app.tunely.vpn.DnsWire
import app.tunely.vpn.Requests
import app.tunely.vpn.Socks5Client
import app.tunely.vpn.VpnConfig
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.InterfaceAddress
import java.net.NetworkInterface
import java.net.Proxy
import java.net.Socket
import java.util.Optional
import java.util.Properties
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Something a server wants to know while signing in. [answer] takes null when the user cancels. With
 * [choices], one of those. With [told], there is nothing to answer, only to read, and maybe to [copy].
 */
class Question(
    val profile: Profile,
    val title: String,
    val hint: String,
    val choices: List<String> = emptyList(),
    val told: Boolean = false,
    val copy: String = "",
    val answer: (String?) -> Unit,
)

class Alert(val title: String, val text: String)

/** Who the Mac's traffic goes through, and why it doesn't for a connection that should have it. */
data class SystemRoute(val ownerId: String? = null, val problems: Map<String, String> = emptyMap())

/** The firewall: whether its tunnel is [up], and why it isn't although it should. */
data class WallState(val up: Boolean = false, val problem: String? = null)

/**
 * What the shared part of Tunely (core) gets from macOS. While the firewall is on, the
 * connection "for this Mac" gets its traffic from [Vpn], or, if the user prefers that, from the system's proxy settings ([wholeMac]).
 */
class MacHost(
    override val files: File,
    private val xrayProgram: File,
    key: () -> ByteArray = Os.key(files),
    private val systemProxy: SystemProxy = Os.systemProxy(files, xrayProgram),
    private val vpn: Vpn = Vpn(files, xrayProgram),
    private val outside: Outside = Outside(xrayProgram),
    private val meter: AppMeter = AppMeter(listOfNotNull(Updates.runningApp()?.path?.plus("/"), xrayProgram.parent) + Os.ownFolders),
    private val exits: Exits = Exits(xrayProgram, gates = vpn::gates, relay = vpn.relay),
) : Host, KeyhanHelp {
    private val box = SecretBox(key)
    private val settings = File(files, "settings.properties")

    private val _questions = MutableStateFlow<List<Question>>(emptyList())
    val questions: StateFlow<List<Question>> = _questions

    val alerts = MutableSharedFlow<Alert>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    private val _route = MutableStateFlow(SystemRoute())
    val route: StateFlow<SystemRoute> = _route

    private val _wall = MutableStateFlow(WallState())
    val wall: StateFlow<WallState> = _wall

    /** Stands before the connection's own proxy: follows the rules for sites, and keeps the local network out. */
    private var front: DnsFront? = null
    /** The connection behind [front], or null for none: only the firewall is there. */
    private var routed: Target? = null
    /** What the tunnel was made for, or null while the system's proxy settings are used instead, or nothing. */
    private var made: Tunnel? = null
    @Volatile private var ending = false

    private val _wholeMac = MutableStateFlow(true)

    /** Whether "this Mac" means every program, with a password, or only the apps that follow the proxy settings. */
    val wholeMac: StateFlow<Boolean> = _wholeMac

    init {
        files.mkdirs()
        // Each connection of each program takes a few, and macOS stops a program at a few thousand real threads.
        Background.start = { name, block -> Thread.ofVirtual().name(name).start(block) }
        if (!xrayProgram.canExecute()) xrayProgram.setExecutable(true)
        _wholeMac.value = setting(WHOLE_MAC, 1) == 1
    }

    /** Only while nothing runs: connections that are up would lose their way out. */
    fun setWholeMac(on: Boolean) {
        setSetting(WHOLE_MAC, if (on) 1 else 0)
        _wholeMac.value = on
    }

    /** Connections run, or are about to. With the VPN, they need a way out beside it from their start. */
    fun openWayOut() {
        if (!wholeMac.value) return
        runCatching { outside.open() }.onFailure { LogBus.e(null, "${it.message}") }
    }

    fun closeWayOut() = outside.close()

    override fun sharedAddresses(): List<InterfaceAddress> {
        // The one that leads to the internet first, as far as that can be told: nothing is sent for this.
        val main = runCatching { DatagramSocket().use { it.connect(InetSocketAddress("192.0.2.1", 9)); it.localAddress } }.getOrNull()
        return NetworkInterface.networkInterfaces().filter { it.isUp && !it.isLoopback && !it.isPointToPoint && !isVirtual("${it.name} ${it.displayName}") }
            .toList().flatMap { it.interfaceAddresses }.filter { it.address is Inet4Address && it.address.isSiteLocalAddress }.sortedBy { it.address != main }
    }

    fun checkWayOut() {
        runCatching { outside.check() }.onFailure { LogBus.e(null, "${it.message}") }
    }

    /** After a crash: puts back what Tunely had changed on this Mac. */
    fun recover() {
        XrayProcess.stopLeftovers(xrayProgram)
        runCatching { systemProxy.restore() }.onFailure { LogBus.w(null, "${it.message}") }
    }

    override fun encrypt(plain: ByteArray): ByteArray = box.encrypt(plain)
    override fun decrypt(data: ByteArray): ByteArray = box.decrypt(data)

    @Synchronized
    override fun setting(name: String, default: Int): Int = readSettings().getProperty(name)?.toIntOrNull() ?: default

    @Synchronized
    override fun setSetting(name: String, value: Int) {
        val all = readSettings().apply { setProperty(name, value.toString()) }
        settings.outputStream().use { all.store(it, null) }
    }

    private fun readSettings() = Properties().apply { if (settings.exists()) settings.inputStream().use { load(it) } }

    override fun asset(name: String): InputStream =
        MacHost::class.java.getResourceAsStream("/$name") ?: throw IOException("$name is missing from this build")

    override fun alert(id: Int, title: String, text: String) {
        alerts.tryEmit(Alert(title, text))
    }

    override fun ask(profile: Profile, title: String, hint: String): String? = ask(profile, title, hint, emptyList())

    override fun ask(profile: Profile, title: String, hint: String, choices: List<String>): String? {
        val answer = ArrayBlockingQueue<Optional<String>>(1)
        val q = Question(profile, title, hint, choices) { answer.offer(Optional.ofNullable(it)) }
        _questions.update { it + q }
        try {
            alert(0, profile.displayName, hint.ifBlank { title })
            val given = answer.poll(ANSWER_MINUTES, TimeUnit.MINUTES) ?: throw VpnConfigException("The server asked for \"$title\" and got no answer")
            return given.orElse(null)
        } finally {
            _questions.update { it - q }
        }
    }

    override fun tell(profile: Profile, title: String, text: String, copy: String) {
        lateinit var q: Question
        q = Question(profile, title, text, told = true, copy = copy) { _questions.update { it - q } }
        _questions.update { it + q }
        alert(0, profile.displayName, text)
    }

    override fun enough(profile: Profile) {
        _questions.value.filter { it.profile.id == profile.id }.forEach { it.answer(null) }
    }

    override fun xray(onMessage: (String) -> Unit): XrayCore = XrayProcess(xrayProgram, onMessage)

    private val keyhanProgram = File(xrayProgram.parentFile, "keyhan/keyhan-mac")

    /** Not in a build made on a Mac by mac/build.sh: its small Linux takes a Linux to build. */
    val hasKeyhan: Boolean get() = File(keyhanProgram.parentFile, "linux/initrd.gz").isFile

    override fun keyhan(profile: Profile, socksPort: Int, onDns: (List<String>) -> Unit): Link {
        if (!hasKeyhan) throw KeyhanException("This build of Tunely does not include Keyhan. The one from GitHub does")
        return KeyhanLink(listOf(keyhanProgram.path), File(files, "keyhan-console.log"), profile, socksPort, this, onDns)
    }

    private val found = ConcurrentHashMap<String, String>()

    override fun lookup(name: String): String? {
        if (Socks5Client.isIpLiteral(name)) return name.takeIf { ':' !in it }
        val ip = try {
            // While the VPN is up, the Mac's own DNS leads into it.
            if (Net.outside > 0) {
                val settings = DnsSettings(DnsRoute.DIRECT, MacNetwork.read()?.dns.orEmpty(), cache = false)
                DnsWire.addresses(DnsResolver.resolve(DnsWire.query(name, DnsWire.TYPE_A, 0x4B48), settings, useCache = false).first).firstOrNull { ':' !in it }
            } else InetAddress.getAllByName(name).firstOrNull { it is Inet4Address }?.hostAddress
        } catch (e: Exception) {
            LogBus.w(null, "$name: ${e.message}")
            null
        }
        if (ip != null) found[name] = ip
        return ip ?: found[name]
    }

    /** Addresses that need a route beside the VPN, because what connects to them can't choose its way. */
    private var beside: List<String> = emptyList()

    @Synchronized
    override fun reachBeside(servers: List<String>) {
        val now = servers.distinct().sorted()
        if (now == beside) return
        beside = now
        refreshVpn()
    }

    /** A connection for this Mac's traffic, and the port that its proxy has while it is up. */
    private data class Target(val id: String, val port: Int)

    @Volatile private var target: Target? = null

    /**
     * [profile] is to have this Mac's traffic, with its proxy on [port], or null for none. Known from the moment
     * it starts, so that what programs send waits for it instead of going around it. Holds with [syncWall].
     */
    fun follow(profile: Profile?, port: Int) {
        target = profile?.let { Target(it.id, port) }
    }

    /** The way there is [syncWall]'s, and is there already. */
    override fun vpnUp(profile: Profile, socksPort: Int) = when {
        !wallWanted || target?.id != profile.id -> LogBus.ok(profile, "Its proxy is on. While the firewall is off, only programs that are pointed at it use it")
        wholeMac.value -> LogBus.ok(profile, "This ${Os.DEVICE} now goes through this connection")
        else -> LogBus.ok(profile, "The apps on this ${Os.DEVICE} that follow its proxy settings now go through this connection")
    }

    /** Leads the Mac's traffic to the proxy of [to], or without one only through the firewall. */
    private fun raise(to: Target?) {
        val whole = wholeMac.value
        // What went out directly so far must not go on that way.
        val cut = front != null && routed == null && to != null
        front?.close()
        front = null
        val f = newFront(to?.port ?: 0).start()
        try {
            if (whole) {
                val t = tunnel(to?.let { Store.profile(it.id) })
                if (cut || t != made || vpn.problem != null) make(t)
            } else systemProxy.set(f.port)
        } catch (e: Exception) {
            f.close()
            throw e
        }
        front = f
        routed = to
        if (!whole) meter.start()
    }

    private fun make(t: Tunnel) {
        // The one before may bring something until this one is there, so its numbers go on for one more time.
        turn = 1 - turn
        val base = turn * APPS_EACH
        numbered = numbered.filterKeys { it <= base || it > base + APPS_EACH } + t.apps.withIndex().associate { (i, app) -> base + i + 1 to app }
        made = t
        vpn.up(t.names, t.range, t.beside, programs(t.apps, base), t.card, t.nets)
        // With nothing to do there is nothing to count, and that costs no battery.
        if (t.range == Vpn.Range.NOTHING && t.nets.isEmpty()) meter.stop() else meter.start()
    }

    // ---- The firewall ----

    /** This Mac's traffic has to come here: the firewall is on. Its tunnel is there for all that time, and connections come and go inside it. */
    val wallWanted: Boolean get() = !ending && Store.vault.value.on && (wholeMac.value || target != null)

    val newApps = NewApps { title, text -> alert(3, title, text) }

    /** The user wants the firewall tried again. */
    fun forgetProblem() {
        _wall.update { it.copy(problem = null) }
    }

    /**
     * Makes the firewall's tunnel, changes it or takes it away, as the settings are now, and leads it to the
     * connection to [follow]. After a problem, only once that is forgotten.
     */
    @Synchronized
    fun syncWall() {
        syncExits()
        val to = target
        if (!wallWanted) {
            val was = front != null
            lower()
            _wall.value = WallState()
            _route.value = SystemRoute()
            if (was && !ending) LogBus.i(null, "The firewall is off")
            return
        }
        if (_wall.value.problem != null) return
        if (front != null && to == routed) return refresh()
        GeoRules.sync()
        AdBlock.sync()
        val was = front != null
        try {
            raise(to)
            _wall.value = WallState(up = true)
            _route.value = SystemRoute(to?.id)
            if (!was) LogBus.ok(null, "The firewall is on")
        } catch (e: Exception) {
            val why = if (e is Vpn.Cancelled) "It ${Os.NEEDS}" else e.message.orEmpty()
            down(to, why)
            LogBus.w(null, "The firewall is not on: $why")
        }
    }

    /** Opens the ways out for the apps that may only use one network, and closes those that nobody needs. */
    private fun syncExits() = exits.sync(if (wallWanted && wholeMac.value) Store.vault.value.appRoutes.routed.values else emptyList())

    /** Now and then: a network may have come or gone. */
    fun checkExits() {
        runCatching { exits.check() }.onFailure { LogBus.e(null, "${it.message}") }
    }

    /** Nothing leads here any more, and why. */
    private fun down(to: Target?, why: String) {
        lower()
        _wall.value = WallState(problem = why)
        _route.value = SystemRoute(problems = to?.let { mapOf(it.id to why) }.orEmpty())
    }

    /** Names are looked up at the other end, unless the user chose DNS servers. Keyhan always has its own. */
    private fun answersNames(p: Profile) = p.isKeyhan || Store.effectiveDns().route == DnsRoute.REMOTE

    /**
     * What vpn.sh makes. The traffic of each of the [apps] comes with a number for it as the login.
     * With [card], only theirs comes here, and all other goes straight out over that network card.
     */
    private data class Tunnel(val names: Boolean, val range: Vpn.Range, val beside: List<String>, val apps: List<String>, val card: String?, val nets: List<String> = emptyList())

    /** The apps by their logins, those of the tunnel that is there and of the one before. */
    @Volatile private var numbered: Map<Int, String> = emptyMap()
    private var turn = 1
    private val self: String? by lazy { Updates.runningApp()?.invariantSeparatorsPath }

    private fun tunnel(p: Profile?): Tunnel {
        val v = Store.vault.value
        val nets = v.vpnNetsNow.flatMap { it.second }.distinct()
        // Without a connection for all, only what is behind one that runs for its networks comes here.
        if (p == null && !needsWall(v)) return Tunnel(false, Vpn.Range.NOTHING, if (nets.isEmpty()) emptyList() else beside, emptyList(), null, nets)
        // Without a connection, names are looked up as if Tunely weren't there. But who sees what an app that may
        // only use the VPN looks up isn't known: all names come from one part of macOS.
        val names = if (p != null) answersNames(p) else v.appRoutes.vpnOnly.isNotEmpty()
        return Tunnel(names, range(p), beside, apps(v), if (p != null || names || seesAll(v) || nets.isNotEmpty()) null else outside.card(), nets)
    }

    /** The apps that have to be told apart. Xray finds the program of each connection for this, so it is none unless somebody needs it. */
    private fun apps(v: Vault): List<String> {
        val r = v.appRoutes
        val chosen = r.apps.keys + r.vpnOnly + (if (v.on) v.watched + (r.filters.keys - AppRoutes.EVERY) else emptySet())
        val seen = if (v.on && v.looksAtAll) MacApps.installed() + Usage.history.value.last.keys + AppMeter.SYSTEM else emptyList()
        // Tunely looks for new versions of itself and of its lists, also while all others are blocked.
        val own = self.takeIf { v.on && r.othersBlocked }
        return (listOfNotNull(own) + (chosen.sorted() + (seen.toSet() - chosen).sorted()).filter { Os.isApp(it) && it != own }).take(MAX_APPS)
    }

    private fun programs(apps: List<String>, base: Int): Map<Int, List<String>> {
        val known = HashSet<String>()
        return apps.withIndex().associate { (i, app) ->
            base + i + 1 to (if (app == AppMeter.SYSTEM) Programs.SYSTEM_FOLDERS else MacApps.programs(app)).filter(known::add)
        }
    }

    /** What a program sends to 127.0.0.1 never comes through the tunnel, so it is asked for here. */
    override fun allowsProxy(client: Socket): Boolean {
        val vault = Store.vault.value
        if (!wholeMac.value || !vault.limitsProxy) return true
        val program = Programs.behind(client.port) ?: return !vault.appRoutes.othersBlocked
        if (self?.let { program.startsWith("$it/", ignoreCase = true) } == true) return true
        return vault.mayUseProxy(ownerOf(program, vault.appRoutes.apps.keys + vault.appRoutes.pinned.keys) ?: MacApps.OTHERS, Net.current)
    }

    /** The way of what comes from the tunnel with the number [login], or without one, to the proxy on [socksPort]. */
    private fun wayOf(login: String?, socksPort: Int): DnsFront.Route {
        if (!wholeMac.value) return DnsFront.Route(DnsFront.BY_TARGET)
        val v = Store.vault.value
        val r = v.appRoutes
        val app = login?.toIntOrNull()?.let(numbered::get)
        if (app != null && app == self) return DnsFront.Route(DnsFront.BY_TARGET, app = if (socksPort > 0) SiteRules.VPN else AppRoutes.DIRECT)
        val pkg = if (v.on) app ?: MacApps.OTHERS else null
        val only = v.on && app in r.vpnOnly
        val exit = if (v.on) r.routed[app]?.let(exits::port) else null
        val own = r.apps[app].takeIf { v.on || it != AppRoutes.BLOCK }
        val target = own ?: if (v.on && r.othersBlocked) AppRoutes.BLOCK else if (r.onlyListed) AppRoutes.DIRECT else null
        val rank = app?.takeIf { v.on && own != null }?.let { RuleRanks.of(v)?.ofApp(it) } ?: RuleRanks.LAST
        if (socksPort > 0 || target == AppRoutes.BLOCK) return DnsFront.Route(DnsFront.BY_TARGET, app = target, pkg = pkg, only = only, exit = exit, rank = rank)
        if (only) {
            val id = own?.takeIf { it != SiteRules.VPN } ?: v.plan.lastOrNull()?.id
            return DnsFront.Route(id?.let { OnNet.portOf(it, NetPin.ANY) } ?: 0, app = own ?: SiteRules.VPN, pkg = pkg, only = true)
        }
        return DnsFront.Route(DnsFront.BY_TARGET, app = if (own == AppRoutes.DIRECT) own else DnsFront.GUARDED, pkg = pkg, exit = exit)
    }

    private fun range(p: Profile?) = when {
        !Store.vault.value.bypassLan -> Vpn.Range.ALL
        p == null -> Vpn.Range.INTERNET
        p.isKeyhan || Store.vault.value.privateInVpn -> Vpn.Range.COMPANY
        else -> Vpn.Range.INTERNET
    }

    /**
     * A setting that the tunnel depends on changed: makes it again. With [cut] also if it would be the same,
     * which ends the open connections, so none stays on a way that it shouldn't take any more.
     */
    @Synchronized
    fun refreshVpn(cut: Boolean = false) {
        if (front != null && wallWanted) refresh(cut)
    }

    private fun refresh(cut: Boolean = false) {
        if (!wholeMac.value) return
        syncExits()
        val p = routed?.let { Store.profile(it.id) ?: return }
        seen = Store.vault.value
        val t = tunnel(p)
        if (cut || t != made) runCatching { make(t) }.onFailure { lost("${it.message}") }
    }

    /** The settings that the tunnel was last compared with. */
    @Volatile private var seen: Vault? = null

    /**
     * Looks whether the tunnel is still there, and as the settings want it. A setting that is changed and
     * changed back at once is no change to those who wait for one, but the tunnel may have been made in between.
     */
    @Synchronized
    fun checkVpn() {
        if (front == null || !wholeMac.value) return
        vpn.problem?.let { return lost(it) }
        if (seen !== Store.vault.value && wallWanted) refresh()
    }

    private val looks = Looks()

    /** Whether a look has ever got through the tunnel that is there. Until then, one that hangs isn't seen. */
    val looksWork: Boolean get() = looks.worked

    /**
     * Sends something through the tunnel, as a program would, and makes the tunnel again when it stops
     * arriving. The connection's own checks don't use the tunnel, so they see nothing of that.
     */
    fun checkTraffic() {
        val before = synchronized(this) { front }
        if (before == null || !wholeMac.value) return
        val arrives = arrives()
        synchronized(this) {
            // Something else may have made it again while this was waiting. A look that got through counts all the
            // same: without one, a tunnel that hangs is never made again.
            if (front == null || front !== before && !arrives || !looks.stuck(arrives)) return
            val p = routed?.let { Store.profile(it.id) ?: return }
            LogBus.w(p, "No traffic gets through the firewall's tunnel any more, making it again")
            before.close()
            front = null
            try {
                front = newFront(routed?.port ?: 0).start()
                make(tunnel(p))
            } catch (e: Exception) {
                lost("${e.message}")
            }
        }
    }

    /** Whether something sent through the tunnel gets to the proxy behind it. */
    fun arrives(): Boolean = runCatching {
        Socket(Proxy.NO_PROXY).use { s ->
            s.connect(InetSocketAddress(VpnConfig.DNS_V4, DnsFront.CHECK_PORT), CHECK_MS)
            s.soTimeout = CHECK_MS
            s.getInputStream().readNBytes(DnsFront.CHECK_ANSWER.size).contentEquals(DnsFront.CHECK_ANSWER)
        }
    }.getOrDefault(false)

    private fun newFront(socksPort: Int) =
        DnsFront(socksPort, listenPort = if (wholeMac.value) vpn.port else 0, dnsHere = socksPort == 0, named = { wayOf(it, socksPort) })

    /** The answer of the network's own DNS server. macOS itself would ask Tunely. */
    override fun systemDns(query: ByteArray): ByteArray? =
        DnsResolver.resolve(query, DnsSettings(DnsRoute.DIRECT, outside.dns(), cache = false), useCache = false).first

    private fun lost(why: String) {
        down(routed, why)
        LogBus.e(null, "The firewall has stopped. $why")
        alert(1, "The firewall stopped", "This ${Os.DEVICE}'s traffic goes out freely now. Open Tunely to turn it on again")
    }

    /** The tunnel or the proxy settings stay, so apps wait for the connection instead of going around it. */
    override fun vpnWait(profileId: String) = Unit

    /** The same: whether another one comes in its place, or none, [follow] says. */
    override fun vpnDown(profileId: String) = Unit

    /** Takes away what brings the Mac's traffic here. */
    private fun lower() {
        if (front != null || made != null) {
            meter.stop()
            runCatching { if (made != null) vpn.down() else systemProxy.restore() }.onFailure { LogBus.e(null, "${it.message}") }
        }
        front?.close()
        front = null
        made = null
        routed = null
        // Not when another connection comes: whether looks get through has nothing to do with that.
        looks.reset()
    }

    /** From now on, the firewall's tunnel is not to be there any more. */
    fun ends() {
        ending = true
    }

    /** Tunely ends. */
    fun close() {
        ends()
        syncWall()
        AdBlock.save()
        Requests.stopDump()
        Requests.save()
        exits.close()
        vpn.close()
        outside.close()
    }

    companion object {
        private const val WHOLE_MAC = "wholeMac"
        private val VIRTUAL = Regex("docker|veth|virbr|vmnet|vmware|virtualbox|vbox|hyper-v|vethernet|utun|wintun|wireguard|tailscale|\\btun|\\btap|\\bbr-|\\bbridge")

        /** No network with other devices on it, but one of a program on this one. */
        internal fun isVirtual(name: String): Boolean = VIRTUAL.containsMatchIn(name.lowercase())

        private const val ANSWER_MINUTES = 5L
        /** What vpn.sh takes. */
        private const val MAX_APPS = 999
        private const val APPS_EACH = 1_000
        private const val CHECK_MS = 5_000

        /** The user's rules block some sites or addresses. */
        private fun blocksSites(v: Vault) = AppRoutes.BLOCK in v.rules.values || v.ownRules.any { it.on && it.target == AppRoutes.BLOCK && it.sites.isNotEmpty() }

        /** Without a connection, the firewall has something to do. */
        fun needsWall(v: Vault): Boolean = v.guards || v.namesHere || v.on && (v.looks || blocksSites(v))

        /** And for that, all traffic has to come to Tunely, not only that of some apps. */
        fun seesAll(v: Vault): Boolean = v.looksAtAll || v.appRoutes.othersBlocked || v.splits || blocksSites(v)
    }
}

/** What to think of a series of looks at whether traffic gets through the tunnel. */
class Looks {
    @Volatile var worked = false
        private set
    private var missed = 0
    private var again = 0

    /** For a tunnel that is made anew, with none before it. */
    fun reset() {
        worked = false
        missed = 0
        again = 0
    }

    /**
     * Whether to make the tunnel again, after a look that found [arrives]. Not at the first miss, only if
     * it ever worked, and not without end: something on this Mac may keep just the looks out.
     */
    fun stuck(arrives: Boolean): Boolean {
        if (arrives) {
            worked = true
            missed = 0
            again = 0
            return false
        }
        if (!worked || ++missed < MISSES || again >= TRIES) return false
        missed = 0
        again++
        return true
    }

    private companion object {
        const val MISSES = 2
        const val TRIES = 3
    }
}

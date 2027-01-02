package app.tunely.data

import app.tunely.Host
import app.tunely.openvpn.OvpnConfig
import app.tunely.tunnel.VpnConfigException
import app.tunely.tunnel.at
import app.tunely.tunnel.wireGuardProfile
import app.tunely.wireguard.WgConfig
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * Profiles, secrets and known host keys live in one file encrypted by the [Host], which
 * also keeps the small UI settings, in plain.
 */
object Store {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }
    private val exportJson = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

    private lateinit var file: File

    private val _vault = MutableStateFlow(Vault())
    val vault: StateFlow<Vault> = _vault

    /** 0 = follow system, 1 = light, 2 = dark */
    val theme = MutableStateFlow(0)

    val profiles: List<Profile> get() = _vault.value.profiles

    fun init() {
        if (::file.isInitialized) return
        file = File(Host.current.files, "vault.bin")
        theme.value = Host.current.setting("theme", 0)
        load()
    }

    @Synchronized
    private fun load() {
        if (!file.exists()) {
            _vault.value = Vault.fresh().withSharing(Host.current.sharesOwnNetwork)
            return
        }
        try {
            val text = Host.current.decrypt(file.readBytes()).decodeToString()
            val v = migrate(json.decodeFromString(Vault.serializer(), text)).withIrSites().withFirewallChosen().withPortsApart()
                .withSharing(Host.current.sharesOwnNetwork).withMoreShortcuts()
            // Also for a licence saved before Keyhan had a switch.
            _vault.value = (if (v.keyhanOn) v else v.withKeyhan(false))
                .let { if (it.dns.servers == DnsSettings.OLD_SERVERS) it.copy(dns = it.dns.copy(servers = DnsSettings.DEFAULT_SERVERS)) else it }
        } catch (e: Exception) {
            LogBus.e(null, "Could not read saved profiles: ${e.javaClass.simpleName}")
        }
    }

    /**
     * Before the chain existed, each profile ran on its own with a VPN switch. Running profiles
     * become a chain in list order, with one VPN (if any) on top. Gives the same routes as before
     * except that proxies now stack; most people ran one connection at a time.
     */
    private fun migrate(v: Vault): Vault {
        if (v.chain.isNotEmpty() || v.profiles.none { it.active }) return v
        val running = v.profiles.filter { it.active }
        val vpn = running.lastOrNull { it.vpn }
        val chain = (running - setOfNotNull(vpn)).map { ChainEntry(it.id, false) } + listOfNotNull(vpn?.let { ChainEntry(it.id, true) })
        return v.copy(chain = chain)
    }

    @Synchronized
    private fun save(next: Vault) {
        // Said from the start: "never chosen" is only how old files look. So are .ir in Iran's rule and the row of four buttons, which load() has seen to.
        val v = next.copy(power = next.power ?: if (next.mode == AppMode.ADVANCED) next.on else null, irSitesApart = true, moreShortcuts = true, netsOnly = next.netsOnly - next.running.toSet()).withPortsApart().grouped()
        _vault.value = v
        val bytes = Host.current.encrypt(json.encodeToString(Vault.serializer(), v).encodeToByteArray())
        val tmp = File(file.path + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(file)) {
            file.writeBytes(bytes)
            tmp.delete()
        }
    }

    fun profile(id: String?): Profile? = id?.let { pid -> profiles.firstOrNull { it.id == pid } }

    /** Jump hosts in order, then the profile itself. Null if a hop was deleted. */
    fun chainFor(p: Profile): List<Profile>? {
        if (!p.isSsh) return listOf(p)
        val hops = p.jumpIds.map { id -> profile(id) ?: return null }
        return hops + p
    }

    // ---- The running chain ----

    val chain: List<ChainEntry> get() = _vault.value.chain

    /** True when the last running connection is a VPN: nothing more can be started on top. */
    val chainClosed: Boolean get() = chain.lastOrNull()?.vpn == true

    /** The entry just below [id] in the chain, which [id] connects through. Null for the first. */
    fun below(id: String): ChainEntry? {
        val i = chain.indexOfFirst { it.id == id }
        return if (i > 0) chain[i - 1] else null
    }

    /**
     * Puts [id] on top of the chain. Refused (false) if the chain is closed by a VPN or [id] is
     * already running.
     */
    @Synchronized
    fun push(id: String, vpn: Boolean): Boolean {
        val v = _vault.value
        if (v.chain.lastOrNull()?.vpn == true || v.chain.any { it.id == id } || !canRun(id)) return false
        val chain = v.chain + ChainEntry(id, vpn)
        save(v.copy(
            chain = chain,
            // The session to bring back with the start button: the chain as last built.
            lastChain = chain,
            profiles = v.profiles.map { if (it.id == id) it.copy(active = true, vpn = vpn) else it },
        ))
        return true
    }

    /**
     * The Mac's way to start [id]: with [vpn] it gets the Mac's traffic, otherwise it is a proxy of its
     * own. It goes directly, or through the running connection [via]. False if that can't be.
     */
    @Synchronized
    fun startNextTo(id: String, vpn: Boolean, via: String = ""): Boolean {
        val v = _vault.value.settled()
        if (!canRun(id)) return false
        val next = (if (vpn) v.withVpn(id, via) else v.withProxy(id, via)) ?: return false
        save(next.copy(
            lastChain = next.chain,
            lastProxies = next.proxies,
            profiles = next.profiles.map { if (it.id == id) it.copy(active = true, vpn = vpn) else it },
        ))
        return true
    }

    /** The Mac's way to run [Vault.plan]; see [Vault.withPlan]. Returns what ran and has to stop, or start again. */
    @Synchronized
    fun runPlan(entries: List<ChainEntry>): List<String> = change(_vault.value.settled().withPlan(entries)) { it.copy(lastChain = it.chain, lastProxies = it.proxies) }

    /** See [Vault.withoutVpn]. Returns what ran and has to stop. The firewall stays as it is. */
    @Synchronized
    fun stopVpn(): List<String> = change(_vault.value.withoutVpn()) { it }

    private fun change(next: Vault, also: (Vault) -> Vault): List<String> {
        val v = _vault.value
        val ids = next.running.toSet()
        save(also(next).copy(profiles = next.profiles.map { it.copy(active = it.id in ids) }))
        fun Vault.hasVpn(id: String) = chain.any { it.id == id && it.vpn }
        return v.running.filter { it !in ids || v.pathOf(it) != next.pathOf(it) || v.hasVpn(it) != next.hasVpn(it) }
    }

    /** See [Vault.settled]. */
    @Synchronized
    fun settle() {
        val v = _vault.value
        if (v.settled() != v) save(v.settled())
    }

    /** What ran the last time runs again, less what [supported] leaves out and what went through that. */
    @Synchronized
    fun runLast(supported: (Profile) -> Boolean) {
        val v = _vault.value
        val before = if (v.running.isEmpty()) v.copy(chain = v.lastChain, proxies = v.lastProxies) else v
        val next = before.running.filterNot { id -> canRun(id) && profile(id)?.let(supported) == true }
            .fold(before) { left, id -> left.without(id) }.settled()
        val ids = next.running.toSet()
        save(next.copy(profiles = v.profiles.map { it.copy(active = it.id in ids) }))
    }

    /** Takes [id] and everything on top of it out of the chain. Returns the ids removed, top first. */
    @Synchronized
    fun removeFrom(id: String): List<String> {
        val v = _vault.value
        val removed = v.above(id)
        if (removed.isEmpty()) {
            if (id in v.netsOnly) {
                save(v.copy(netsOnly = v.netsOnly - id))
                return listOf(id)
            }
            if (profile(id)?.active == true) setActive(id, false)
            return emptyList()
        }
        save(v.without(id).copy(profiles = v.profiles.map { if (it.id in removed) it.copy(active = false) else it }))
        return removed
    }

    /**
     * Connects [id] beside whatever VPN there is, or without one, only for the networks behind it; see [Vault.netsOnly].
     * The firewall has to be on for that. False if it runs as something else already, or can't run so.
     */
    @Synchronized
    fun startForNets(id: String): Boolean {
        val v = _vault.value
        if (v.simple || id in v.running || !canRun(id) || profile(id)?.isKeyhan == true) return false
        save(v.copy(netsOnly = v.netsOnly + id, paused = v.paused - id, power = true, vpnNetsOn = true))
        return true
    }

    /** The firewall, on or off; see [Vault.on]. The connections run on without it, as proxies. */
    @Synchronized
    fun setFirewall(on: Boolean) {
        save(_vault.value.copy(power = on))
    }

    /** See [Vault.withMode]. */
    @Synchronized
    fun setMode(mode: AppMode) = save(_vault.value.withMode(mode))

    /** See [Vault.withIranDirect]. */
    @Synchronized
    fun setIranDirect(on: Boolean) = save(_vault.value.withIranDirect(on))

    /** See [Vault.withIranianApps]. */
    @Synchronized
    fun setIranianApps(apps: Set<String>) {
        val next = _vault.value.withIranianApps(apps)
        if (next != _vault.value) save(next)
    }

    /** See [Vault.proxyPorts]. */
    @Synchronized
    fun setProxyPorts(ports: ProxyPorts) {
        save(_vault.value.copy(proxyPorts = ports))
    }

    @Synchronized
    fun setOnNewApp(what: OnNewApp) {
        save(_vault.value.copy(onNewApp = what))
    }

    /** Stops every connection; remembers the chain for the Quick Settings tile. The firewall stays on. */
    @Synchronized
    fun clearChain() {
        val v = _vault.value
        save(v.copy(
            chain = emptyList(),
            proxies = emptyList(),
            lastChain = if (v.running.isEmpty()) v.lastChain else if (v.simple) v.chain.takeLast(1) else v.chain,
            lastProxies = if (v.running.isEmpty()) v.lastProxies else v.proxies,
            profiles = v.profiles.map { it.copy(active = false) },
        ))
    }

    /**
     * Sets the chain to [entries] (dropping deleted profiles, and anything after a VPN or after a
     * gap, so no connection silently goes direct when it used to go through another).
     */
    @Synchronized
    fun setChain(entries: List<ChainEntry>) {
        val v = _vault.value
        val ok = mutableListOf<ChainEntry>()
        for (e in entries) {
            if (!canRun(e.id) || ok.any { it.id == e.id }) break
            ok += e
            if (e.vpn) break
        }
        val ids = ok.map { it.id }.toSet()
        save(v.copy(chain = ok, profiles = v.profiles.map { it.copy(active = it.id in ids) }))
    }

    /** What "Connect" starts from now on; see [Vault.plan]. */
    @Synchronized
    fun setPlan(entries: List<ChainEntry>) {
        val v = _vault.value
        save(v.copy(lastChain = v.runnable(entries)))
    }

    /** Lists the connections in the order of [ids]. Those not in it keep their order, after the others. */
    @Synchronized
    fun setOrder(ids: List<String>) {
        val v = _vault.value
        val place = ids.withIndex().associate { (i, id) -> id to i }
        save(v.copy(profiles = v.profiles.sortedBy { place[it.id] ?: ids.size }))
    }

    /** After a reboot: the chain from the bottom, up to the first connection without "Start on boot". Nothing if neither a connection nor the firewall was on. */
    fun bootChain(): List<ChainEntry> = chain.ifEmpty { if (!_vault.value.on) emptyList() else _vault.value.lastChain }
        .takeWhile { e -> profile(e.id)?.autoStart == true }

    /** The chain to bring back from the tile: the last one used, or the first connection. */
    fun tileChain(): List<ChainEntry> = _vault.value.lastChain.ifEmpty {
        _vault.value.shownProfiles.firstOrNull { it.autoStart }?.let { listOf(ChainEntry(it.id, vpn = true)) }.orEmpty()
    }

    @Synchronized
    fun upsert(p: Profile) {
        val v = _vault.value
        val list = v.profiles.toMutableList()
        val i = list.indexOfFirst { it.id == p.id }
        // Whether it runs is the chain's business, not the editor's: keep the stored value.
        val fixed = p.copy(active = p.id in v.running)
        val moved = i >= 0 && list[i].exitKey != fixed.exitKey
        if (i >= 0) list[i] = fixed else list.add(fixed)
        save(v.copy(profiles = list, exitIps = if (moved) v.exitIps - p.id else v.exitIps, vpnNets = if (moved) v.vpnNets - p.id else v.vpnNets))
    }

    /** Saves where [checked] comes out, unless it was deleted or pointed at another server meanwhile. */
    @Synchronized
    fun putExitIp(checked: Profile, ip: ExitIp) {
        if (profile(checked.id)?.exitKey != checked.exitKey) return
        val v = _vault.value
        save(v.copy(exitIps = v.exitIps + (checked.id to ip)))
    }

    /** Saves the private networks behind [of], as its server just told. */
    @Synchronized
    fun putVpnNets(of: Profile, nets: List<String>) {
        val v = _vault.value
        if (profile(of.id)?.exitKey != of.exitKey || v.vpnNets[of.id].orEmpty() == nets) return
        save(v.copy(vpnNets = if (nets.isEmpty()) v.vpnNets - of.id else v.vpnNets + (of.id to nets)))
    }

    @Synchronized
    fun delete(id: String) {
        val v = _vault.value
        val list = v.profiles.filterNot { it.id == id }.map { it.copy(jumpIds = it.jumpIds - id) }
        val left = v.without(id)
        val keep = left.running.toSet()
        save(v.copy(
            profiles = list.map { if (it.active && it.id !in keep) it.copy(active = false) else it },
            chain = left.chain,
            proxies = left.proxies,
            lastChain = v.lastChain.filter { it.id != id },
            lastProxies = v.copy(chain = v.lastChain, proxies = v.lastProxies).without(id).proxies,
            appRoutes = v.appRoutes.without(id),
            siteRules = v.siteRules?.filterValues { it != id },
            ownRules = v.ownRules.freeOf(id),
            savedRoutes = v.savedRoutes.map { it.without(id) },
            exitIps = v.exitIps - id,
            vpnNets = v.vpnNets - id,
            paused = v.paused - id,
            netsOnly = v.netsOnly - id,
            tunnels = v.tunnels.filter { it.server != id }.map { it.freeOf(id) },
            other = v.other?.without(id),
            netRules = v.netRules.filter { it.use != id },
        ))
    }

    // ---- A connection for each network ----

    /** Saves [rule], new or changed. */
    @Synchronized
    fun putNetRule(rule: NetRule) = save(_vault.value.withNetRule(rule))

    @Synchronized
    fun deleteNetRule(id: String) {
        val v = _vault.value
        save(v.copy(netRules = v.netRules.filter { it.id != id }))
    }

    /** Turned on again, the rules count at once for the network that the phone is on. */
    @Synchronized
    fun setNetSwitch(on: Boolean) = save(_vault.value.copy(netSwitch = on, netMark = ""))

    /** The rules were followed; see [NetStep.mark]. Empty: they count anew, as after a restart of the phone. */
    @Synchronized
    fun markNet(mark: String) {
        val v = _vault.value
        if (v.netMark != mark) save(v.copy(netMark = mark))
    }

    // ---- Ports and reverse tunnels ----

    /** Saves [t], new or changed. */
    @Synchronized
    fun putTunnel(t: PortTunnel) = save(_vault.value.withTunnel(t))

    /** Changes the tunnel [id] as it is now, if it is still there. */
    @Synchronized
    fun changeTunnel(id: String, change: (PortTunnel) -> PortTunnel) {
        val t = _vault.value.tunnels.firstOrNull { it.id == id } ?: return
        putTunnel(change(t))
    }

    @Synchronized
    fun deleteTunnel(id: String) {
        val v = _vault.value
        save(v.copy(tunnels = v.tunnels.filter { it.id != id }))
    }

    @Synchronized
    fun setTunnelOn(id: String, on: Boolean) {
        val v = _vault.value
        save(v.copy(tunnels = v.tunnels.map { if (it.id == id) it.copy(on = on) else it }))
    }

    /** After a restart: of the connections for their own networks, only those with "Start on boot" are still on. */
    @Synchronized
    fun bootNetsOnly() {
        val v = _vault.value
        val left = v.netsOnly.filterTo(LinkedHashSet()) { profile(it)?.autoStart == true }
        if (left != v.netsOnly) save(v.copy(netsOnly = left))
    }

    /** After a restart: only those that are always on are still on. */
    @Synchronized
    fun bootTunnels() {
        val v = _vault.value
        if (v.tunnels.any { it.on && !it.always }) save(v.copy(tunnels = v.tunnels.map { if (it.always) it else it.copy(on = false) }))
    }

    // ---- Bridges between two phones ----

    /** Saves [b], new or changed, and the connection that uses it. */
    @Synchronized
    fun putBridge(b: Bridge) {
        val v = _vault.value
        save(v.copy(bridges = if (v.bridges.any { it.id == b.id }) v.bridges.map { if (it.id == b.id) b else it } else v.bridges + b))
        val old = profile(b.id)
        // Its settings on this device stay.
        upsert(if (old == null) b.use else b.use.copy(net = old.net, dns = old.dns, proxyPort = old.proxyPort, autoStart = old.autoStart, vpn = old.vpn))
    }

    /** Only whether the link of [id] is locked. */
    @Synchronized
    fun setBridgeLocked(id: String, locked: Boolean) {
        val v = _vault.value
        save(v.copy(bridges = v.bridges.map { if (it.id == id) it.copy(locked = locked) else it }))
    }

    /** The connection that uses it goes too. What is on the server is [app.tunely.ssh.BridgeServer.remove]'s. */
    @Synchronized
    fun deleteBridge(id: String) {
        delete(id)
        val v = _vault.value
        save(v.copy(bridges = v.bridges.filter { it.id != id }))
    }

    /** See [withGift]. On a new install, which has no other use yet, this settles that it is a simple one. */
    @Synchronized
    fun acceptGift(gift: BridgeGift) {
        if (_vault.value.mode == AppMode.ASK) setMode(AppMode.SIMPLE)
        save(_vault.value.withGift(gift))
    }

    /** This device stops giving internet by the bridge [t], for good. */
    @Synchronized
    fun leaveBridge(t: PortTunnel) {
        // Its login goes, and the tunnel with it. What it went out by stays in the list.
        delete(t.server)
    }

    /** Whether the bridge [t] may only use Wi-Fi. */
    @Synchronized
    fun setBridgeWifi(t: PortTunnel, only: Boolean) {
        profile(t.server)?.let { upsert(it.copy(net = if (only) NetPin.WIFI else NetPin.ANY)) }
    }

    /** See [withBundle]. */
    @Synchronized
    fun addBundle(b: Bundle) = save(_vault.value.withBundle(b))

    /** See [Vault.shareProxy]. */
    @Synchronized
    fun setShareProxy(on: Boolean) = save(_vault.value.copy(shareProxy = on, shareChosen = true))

    /** [p] with its ports in it, to go into a link. */
    fun withPorts(p: Profile): Profile =
        p.copy(forwards = _vault.value.tunnels.filter { it.server == p.id }.map { it.forward.copy(id = it.id, enabled = it.on) })

    @Synchronized
    fun setActive(id: String, active: Boolean) {
        val v = _vault.value
        if (v.profiles.none { it.id == id && it.active != active }) return
        save(v.copy(profiles = v.profiles.map { if (it.id == id) it.copy(active = active) else it }))
    }

    fun knownHost(key: String): String? = _vault.value.knownHosts[key]

    fun knownHostsFor(alias: String): Map<String, String> =
        _vault.value.knownHosts.filterKeys { it.startsWith("$alias|") }

    @Synchronized
    fun putKnownHost(key: String, value: String) {
        val v = _vault.value
        save(v.copy(knownHosts = v.knownHosts + (key to value)))
    }

    @Synchronized
    fun forgetHost(alias: String) {
        val v = _vault.value
        save(v.copy(knownHosts = v.knownHosts.filterKeys { !it.startsWith("$alias|") }))
    }

    @Synchronized
    fun setDns(dns: DnsSettings) {
        val v = _vault.value
        save(v.copy(dns = dns))
    }

    @Synchronized
    fun setAds(ads: AdSettings) {
        save(_vault.value.copy(ads = ads))
    }

    /**
     * The DNS settings for the VPN right now: those of the connection that holds the VPN (the top of
     * the chain, when it runs as VPN) if it has its own, else the global ones.
     */
    fun effectiveDns(): DnsSettings = _vault.value.effectiveDns

    @Synchronized
    fun setBypassLan(on: Boolean) {
        val v = _vault.value
        save(v.copy(bypassLan = on))
    }

    @Synchronized
    fun setRule(key: String, target: String?) {
        save(_vault.value.withRule(key, target))
    }

    @Synchronized
    fun putOwnRule(rule: OwnRule) {
        save(_vault.value.withOwnRule(rule))
    }

    @Synchronized
    fun deleteOwnRule(id: String) {
        val v = _vault.value
        save(v.copy(ownRules = v.ownRules.filterNot { it.id == id }))
    }

    /** Turns on or off what the button [key] on the home page is for; see [Shortcuts]. */
    @Synchronized
    fun flip(key: String) = save(_vault.value.flipped(key))

    @Synchronized
    fun setShortcuts(keys: List<String>) = save(_vault.value.copy(shortcuts = keys.distinct().take(Shortcuts.MAX)))

    @Synchronized
    fun setRestDirect(on: Boolean) {
        val v = _vault.value
        save(v.copy(restDirect = on))
    }

    @Synchronized
    fun setIpv6(on: Boolean) {
        val v = _vault.value
        save(v.copy(ipv6 = on))
    }

    /** Makes [pkgs] the apps that use [target]: a connection's id, [AppRoutes.DIRECT] or [AppRoutes.BLOCK]. */
    @Synchronized
    fun setApps(target: String, pkgs: Collection<String>) {
        save(_vault.value.withApps(target, pkgs))
    }

    /** Puts the apps [on] into the VPN and takes [off] out of it; see [Vault.withVpnApps]. */
    @Synchronized
    fun setVpnApps(on: Collection<String>, off: Collection<String>) = save(_vault.value.withVpnApps(on, off))

    /** The answer to "send these apps direct?". They aren't suggested again. */
    @Synchronized
    fun answerDirect(asked: Set<String>, yes: Boolean) {
        val v = _vault.value
        val routes = if (yes) v.appRoutes.copy(apps = v.appRoutes.apps + (asked - v.appRoutes.apps.keys).associateWith { AppRoutes.DIRECT }) else v.appRoutes
        save(v.copy(appRoutes = routes, directAsked = v.directAsked + asked))
    }

    /** Sends the traffic of one app to [target], whatever its group does; null removes its rule. */
    @Synchronized
    fun setApp(app: String, target: String?) {
        val v = _vault.value
        val r = v.appRoutes.let { it.copy(byGroup = it.byGroup - app) }
        save(v.copy(appRoutes = if (target == null) r.copy(apps = r.apps - app, vpnOnly = r.vpnOnly - app, exits = r.exits - app) else r.copy(apps = r.apps + (app to target), exits = r.exits - app).settled()))
    }

    /** Sends [app] out by [exit] only; see [AppRoutes.exits]. */
    @Synchronized
    fun setExit(app: String, exit: Exit) {
        val v = _vault.value
        save(v.copy(appRoutes = v.appRoutes.withExit(app, exit)))
    }

    /** Makes [pkgs] the apps that go out by [exit] only. */
    @Synchronized
    fun setExits(exit: Exit, pkgs: Collection<String>) {
        val v = _vault.value
        save(v.copy(appRoutes = v.appRoutes.withExits(exit, pkgs)))
    }

    /** Makes [pkgs] the apps that may only use the VPN; see [Vault.withVpnOnly]. */
    @Synchronized
    fun setVpnOnly(pkgs: Collection<String>) = save(_vault.value.withVpnOnly(pkgs.toSet()))

    /** The one kind of network that [app] may use, or [NetPin.ANY]. */
    @Synchronized
    fun setNet(app: String, net: NetPin) {
        val v = _vault.value
        save(v.copy(appRoutes = v.appRoutes.withNet(app, net)))
    }

    /** Makes [pkgs] the apps that may only use [net]; its other apps may use any. */
    @Synchronized
    fun setNets(net: NetPin, pkgs: Collection<String>) {
        val v = _vault.value
        save(v.copy(appRoutes = v.appRoutes.copy(nets = v.appRoutes.nets.filterValues { it != net } + pkgs.associateWith { net })))
    }

    /** Switches a rule of the firewall's list on or off; see [withRuleOn]. */
    @Synchronized
    fun setRuleOn(rule: Rule, on: Boolean) = save(_vault.value.withRuleOn(rule, on))

    /** Puts the rules that can be moved in the order of [keys]; see [withRuleOrder]. */
    fun orderRules(keys: List<String>) = save(_vault.value.withRuleOrder(keys))

    /** Deletes [rule]; see [withoutRule]. */
    fun removeRule(rule: Rule) = save(_vault.value.withoutRule(rule))

    /** Moves a list of the user's one place up or down; see [withOwnRuleMoved]. */
    fun moveOwnRule(id: String, by: Int) = save(_vault.value.withOwnRuleMoved(id, by))

    /** One rule for [apps]: where all that they send goes, and what they are kept to. See [withAppRule]. */
    fun putAppRule(apps: Collection<String>, way: String?, net: NetPin = NetPin.ANY, exit: Exit? = null, vpnOnly: Boolean = false) =
        save(_vault.value.withAppRule(apps, way, net, exit, vpnOnly))

    /** Whether the requests of [app] are shown. */
    @Synchronized
    fun setWatched(app: String, on: Boolean) {
        val v = _vault.value
        save(v.copy(watched = if (on) v.watched + app else v.watched - app))
    }

    @Synchronized
    fun setWatchAll(on: Boolean) {
        save(_vault.value.copy(watchAll = on))
    }

    /** With [setWatchAll]: also the apps that go direct. */
    @Synchronized
    fun setWatchDirect(on: Boolean) {
        save(_vault.value.copy(watchDirect = on))
    }

    /** Says what happens to the traffic of [app], or with [AppRoutes.EVERY] of every app, that [filter] is about. */
    @Synchronized
    fun putFilter(app: String, filter: Filter) {
        val v = _vault.value
        save(v.copy(appRoutes = v.appRoutes.withFilter(app, filter)))
    }

    @Synchronized
    fun removeFilter(app: String, filter: Filter) {
        val v = _vault.value
        save(v.copy(appRoutes = v.appRoutes.withoutFilter(app, filter)))
    }

    /** What apps without a choice do: [SiteRules.VPN], [AppRoutes.DIRECT] or [AppRoutes.BLOCK]. */
    @Synchronized
    fun setOthers(way: String) {
        val v = _vault.value
        // Only the way into the VPN is against "Everything without a rule goes direct".
        save(v.copy(appRoutes = v.appRoutes.withOthers(way), restDirect = v.restDirect && way != SiteRules.VPN))
    }

    /** Whether apps without a choice are blocked. What they do otherwise stays as it was. */
    @Synchronized
    fun setOthersBlocked(on: Boolean) {
        val v = _vault.value
        save(v.copy(appRoutes = v.appRoutes.copy(othersBlocked = on)))
    }

    // ---- Routing profiles ----

    /** Uses the routing profile [id] from now on. A running VPN follows by itself. */
    @Synchronized
    fun useRoutes(id: String) {
        val v = _vault.value
        if (id != v.routeProfile) save(v.withRoutes(id))
    }

    @Synchronized
    fun addRoutes(profile: RouteProfile) {
        save(_vault.value.withNewRoutes(profile))
    }

    @Synchronized
    fun renameRoutes(id: String, name: String) {
        save(_vault.value.withRoutesNamed(id, name.trim()))
    }

    @Synchronized
    fun deleteRoutes(id: String) {
        save(_vault.value.withoutRoutes(id))
    }

    /** Changes the routing profile [id], in use or not. */
    @Synchronized
    fun changeRoutes(id: String, change: (RouteProfile) -> RouteProfile) = save(_vault.value.withRoutesChanged(id, change))

    // ---- Groups of apps ----

    /** Saves [group], new or changed. */
    @Synchronized
    fun putGroup(group: AppGroup) = save(_vault.value.withGroup(group))

    /** Puts [app] into the group [id], or takes it out. */
    @Synchronized
    fun setInGroup(id: String, app: String, on: Boolean) {
        val g = _vault.value.groups.firstOrNull { it.id == id } ?: return
        putGroup(g.with(if (on) g.apps + app else g.apps - app))
    }

    @Synchronized
    fun deleteGroup(id: String) = save(_vault.value.withoutGroup(id))

    /** See [Vault.withGroupFirst]. */
    @Synchronized
    fun setGroupFirst(id: String) = save(_vault.value.withGroupFirst(id))

    /** See [Vault.withApartFollowing]. */
    @Synchronized
    fun followGroup(profile: String, group: AppGroup) = save(_vault.value.withApartFollowing(profile, group))

    /** See [Vault.withFound]. */
    @Synchronized
    fun setFound(apps: Set<String>) {
        val next = _vault.value.withFound(apps).withIranianDefault()
        if (next != _vault.value) save(next)
    }

    // ---- Keyhan ----

    /** Turns Keyhan's section on or off; see [Vault.withKeyhan]. The service still has to stop it. */
    @Synchronized
    fun setKeyhanOn(on: Boolean) {
        save(_vault.value.withKeyhan(on))
    }

    /** [id] is saved, and isn't Keyhan's while Keyhan is off. */
    private fun canRun(id: String): Boolean = _vault.value.shownProfiles.any { it.id == id }

    /** The Keyhan connection. There is one at most: its library can't run twice. */
    val keyhan: Profile? get() = profiles.firstOrNull { it.isKeyhan }

    /** Changes the licence of [id], unless another file ([params]) replaced it meanwhile. */
    @Synchronized
    fun updateKeyhan(id: String, params: String, change: (KeyhanLogin) -> KeyhanLogin) {
        val v = _vault.value
        val old = profile(id)?.keyhan?.takeIf { it.params == params } ?: return
        val new = change(old)
        if (new != old) save(v.copy(profiles = v.profiles.map { if (it.id == id) it.copy(keyhan = new) else it }))
    }

    /** Stops or allows [id] running for the apps given to it. While stopped, those apps have no connection. */
    @Synchronized
    fun setPaused(id: String, on: Boolean) {
        val v = _vault.value
        val paused = if (on) v.paused + id else v.paused - id
        if (paused != v.paused) save(v.copy(paused = paused))
    }

    // ---- Subscriptions ----

    fun subscription(id: String?): Subscription? =
        id?.takeIf { it.isNotEmpty() }?.let { sid -> _vault.value.subscriptions.firstOrNull { it.id == sid } }

    @Synchronized
    fun addSubscription(name: String, url: String): Subscription {
        val sub = Subscription(name = name.trim(), url = url.trim())
        val v = _vault.value
        save(v.copy(subscriptions = v.subscriptions + sub))
        return sub
    }

    @Synchronized
    fun editSubscription(id: String, name: String, url: String) {
        val v = _vault.value
        save(v.copy(subscriptions = v.subscriptions.map { if (it.id == id) it.copy(name = name.trim(), url = url.trim()) else it }))
    }

    /** Removes the subscription and the servers picked from it. Stop those first: see [subscriptionProfiles]. */
    @Synchronized
    fun deleteSubscription(id: String) {
        subscriptionProfiles(id).forEach { delete(it.id) }
        val v = _vault.value
        save(v.copy(subscriptions = v.subscriptions.filterNot { it.id == id }))
    }

    /** The saved connections picked from subscription [id]. */
    fun subscriptionProfiles(id: String): List<Profile> = profiles.filter { it.subId == id }

    /** The saved connection made from [node] of subscription [subId], if it was picked. */
    fun pickedProfile(subId: String, node: SubNode): Profile? =
        profiles.firstOrNull { it.subId == subId && it.xrayLink == node.link }

    /** Puts [node] on the home screen as a saved connection. */
    @Synchronized
    fun pickNode(subId: String, node: SubNode): Profile {
        pickedProfile(subId, node)?.let { return it }
        val p = Profile(kind = Kind.XRAY, name = node.name, host = node.host, port = node.port, xrayLink = node.link, subId = subId)
        upsert(p)
        return p
    }

    /**
     * Saves a fresh download of subscription [id]. Connections picked from it follow their server
     * (see [Subscriptions.match]): the link, address and port are updated, the name is kept.
     */
    @Synchronized
    fun applySubscription(id: String, nodes: List<SubNode>, usage: Subscriptions.Usage, title: String) {
        val v = _vault.value
        val sub = v.subscriptions.firstOrNull { it.id == id } ?: return
        val profiles = v.profiles.map { p ->
            if (p.subId != id) return@map p
            val n = Subscriptions.match(p.xrayLink, p.name, nodes) ?: return@map p
            p.copy(xrayLink = n.link, host = n.host, port = n.port)
        }
        val updated = sub.copy(
            name = sub.name.ifBlank { title.take(60) },
            nodes = nodes,
            updatedAt = System.currentTimeMillis(),
            error = "",
            upload = usage.upload,
            download = usage.download,
            total = usage.total,
            expire = usage.expire,
        )
        val moved = v.profiles.zip(profiles).filter { (old, new) -> old.exitKey != new.exitKey }.map { it.first.id }.toSet()
        save(v.copy(
            profiles = profiles,
            subscriptions = v.subscriptions.map { if (it.id == id) updated else it },
            exitIps = v.exitIps - moved,
        ))
    }

    @Synchronized
    fun subscriptionFailed(id: String, message: String) {
        val v = _vault.value
        save(v.copy(subscriptions = v.subscriptions.map { if (it.id == id) it.copy(error = message) else it }))
    }

    fun setTheme(mode: Int) {
        theme.value = mode
        Host.current.setSetting("theme", mode)
    }

    /** Profiles as JSON with passwords, keys, passphrases, V2Ray links and OpenVPN files removed. Keyhan licences are left out. */
    fun exportJson(): String = exportJson.encodeToString(
        ListSerializer(Profile.serializer()),
        profiles.filterNot { it.isKeyhan }.map { withPorts(it).copy(password = "", privateKey = "", passphrase = "", xrayLink = "", vpnConfig = "", psk = "", serverPath = "", active = false, subId = "") },
    )

    /**
     * Adds every connection in [text]: Tunely links, V2Ray and WireGuard links, an .ovpn or WireGuard file, or an older JSON export.
     * Returns how many were added and how many lines could not be read.
     */
    @Synchronized
    fun importText(text: String): Pair<Int, Int> {
        if (text.trimStart().startsWith("[")) return importJson(text) to 0
        if (OvpnConfig.looksLikeConfig(text)) {
            val config = try {
                OvpnConfig.parse(text)
            } catch (_: VpnConfigException) {
                return 0 to 1
            }
            upsert(Profile(kind = Kind.OPENVPN, name = config.host, vpnConfig = text, username = config.username, password = config.password).at(config))
            return 1 to 0
        }
        if (WgConfig.looksLikeConfig(text)) {
            upsert(try {
                wireGuardProfile(text)
            } catch (_: VpnConfigException) {
                return 0 to 1
            })
            return 1 to 0
        }
        val (list, bad) = ShareLinks.decodeAll(text)
        list.forEach { upsert(it) }
        return list.size to bad
    }

    @Synchronized
    fun importJson(text: String): Int {
        val list = json.decodeFromString(ListSerializer(Profile.serializer()), text)
        val existing = profiles.map { it.id }.toSet()
        list.forEach { p ->
            val fixed = if (p.id in existing) p.copy(id = newId()) else p
            upsert(fixed.copy(active = false))
        }
        return list.size
    }
}

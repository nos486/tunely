package app.tunely.mac

import app.tunely.data.ChainEntry
import app.tunely.data.LogBus
import app.tunely.data.Profile
import app.tunely.data.Store
import app.tunely.geo.AdBlock
import app.tunely.service.PortTunnels
import app.tunely.service.TunnelRunner
import app.tunely.vpn.DnsResolver
import app.tunely.vpn.ProxyDoors
import app.tunely.vpn.Requests
import app.tunely.vpn.SharedProxy
import app.tunely.xray.freePort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File
import java.net.NetworkInterface

/** Runs the connections, as TunnelService does on Android. Everything here happens in order, on [one]. */
@OptIn(ExperimentalCoroutinesApi::class)
class Tunnels(private val host: MacHost, private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)) {
    private val one = Dispatchers.Default.limitedParallelism(1)
    private val runners = LinkedHashMap<String, TunnelRunner>()

    /** Each running connection's own port, kept while it stays in the chain. Other programs come in through [ProxyDoors]. */
    private val ports = HashMap<String, Int>()

    /** Running only for the sites and apps that a rule gives them. */
    private var extras = emptySet<String>()

    /** Of those, the ones that hit an error only the user can fix. Not started again until something changes. */
    private val gaveUp = mutableSetOf<String>()

    init {
        scope.launch(one) { watchNetwork() }
        scope.launch(Dispatchers.IO) { ProxyDoors.watch() }
        scope.launch(Dispatchers.IO) { SharedProxy.watch() }
        // Tunely's own connections must not come back into the VPN.
        scope.launch(Dispatchers.IO) { PortTunnels.watch(scope) { host.openWayOut() } }
        // The way out ends with the last of them, and so do the connections that only they need.
        scope.launch(one) { Store.vault.map { it.wantedTunnels.isNotEmpty() to it.tunnelConnections }.distinctUntilChanged().drop(1).collect { (_, needed) ->
            gaveUp -= needed.toSet()
            sync()
        } }
        // Not on [one]: a look waits a while when nothing gets through.
        scope.launch(Dispatchers.IO) {
            while (true) {
                delay(if (host.looksWork) TRAFFIC_MS else FIRST_TRAFFIC_MS)
                runCatching { host.checkTraffic() }
            }
        }
        scope.launch(one) {
            Store.vault.map { listOf(it.routing, it.appRoutes) }.distinctUntilChanged().drop(1).collect {
                gaveUp.clear()
                sync()
            }
        }
        scope.launch(one) {
            // What filters say is looked up for each connection, so nothing has to start again for that.
            Store.vault.map { listOf(it.bypassLan, it.ipv6, it.dns, it.effectiveDns, it.privateInVpn, it.appRoutes.ways, it.on, it.ads.on) }.distinctUntilChanged().drop(1).collect {
                DnsResolver.clearCache()
                if (inUse || host.wallWanted) host.openWayOut()
                host.refreshVpn(cut = true)
                sync()
            }
        }
        // Other apps have to be told apart now, or all of them. Often nothing changes for the tunnel.
        scope.launch(one) {
            Store.vault.map { listOf(it.watched, it.looksAtAll, it.appRoutes.filters.keys, it.appRoutes.filterNeeds, it.ruleConnections, MacHost.needsWall(it), MacHost.seesAll(it), it.vpnNetsNow, it.sideConnections) }.distinctUntilChanged().drop(1).collect {
                host.refreshVpn()
                sync()
            }
        }
        scope.launch(Dispatchers.IO) { Store.vault.map { it.appRoutes.filters }.distinctUntilChanged().drop(1).collect { Requests.recheck() } }
        scope.launch { Store.vault.map { v -> v.ads.takeIf { it.on } }.distinctUntilChanged().drop(1).collect { AdBlock.sync() } }
    }

    /**
     * Starts [p] next to what runs already: with [system] it gets the Mac's traffic, otherwise it is a
     * proxy of its own. It connects directly, or through the running connection [via]. A proxy that
     * runs already can get the Mac's traffic too, and stays on the way it has.
     */
    fun start(p: Profile, system: Boolean, via: String = "") = act {
        if (system) host.forgetProblem()
        when {
            !supported(p) -> LogBus.w(p, UNSUPPORTED)
            p.isKeyhan && via.isNotEmpty() -> LogBus.w(p, "Not started: Keyhan connects directly")
            Store.startNextTo(p.id, system, via) -> {
                gaveUp -= p.id
                // It runs as something else already: as a proxy, or for a rule.
                runners.remove(p.id)?.stop()
            }
            else -> LogBus.w(p, if (system) "Not started: another connection has this ${Os.DEVICE}'s traffic. Stop it first" else "Not started: it runs already, or what it should go through does not")
        }
        sync()
    }

    /** Starts [p] only for the networks behind it, whatever has the Mac's traffic; see [Store.startForNets]. Turns the firewall on. */
    fun startForNets(p: Profile) = act {
        if (!supported(p)) LogBus.w(p, UNSUPPORTED)
        else if (Store.startForNets(p.id)) {
            host.forgetProblem()
            gaveUp -= p.id
            runners.remove(p.id)?.stop()
        }
        sync()
    }

    /** Sends this Mac's traffic through [plan], one connection through the other. */
    fun run(plan: List<ChainEntry>) = act {
        val bad = plan.mapNotNull { Store.profile(it.id) }.firstOrNull { !supported(it) || it.isKeyhan && plan.size > 1 }
        if (bad != null) LogBus.w(bad, if (bad.isKeyhan) "Not started: Keyhan connects directly" else UNSUPPORTED)
        else {
            host.forgetProblem()
            gaveUp -= plan.map { it.id }.toSet()
            Store.runPlan(plan).forEach { id ->
                runners.remove(id)?.stop()
                if (id !in Store.vault.value.running) ports.remove(id)
            }
        }
        sync()
    }

    /** This Mac's traffic goes out directly again. The connections that only it needed stop. */
    fun disconnect() = act {
        Store.stopVpn().forEach { id -> if (id !in Store.vault.value.running) LogBus.i(Store.profile(id), "Stopped") }
        sync()
    }

    /** Connects [id] again with its settings as they are now, if it runs. */
    fun restart(id: String) = act {
        if (Store.profile(id) == null) return@act
        gaveUp -= id
        // What goes through it finds it at the same port.
        runners.remove(id)?.stop()
        sync()
    }

    /** Connects [id] again now, without waiting for its next try. */
    fun kick(id: String) = act { runners[id]?.kick() }

    /** Stops [id] and what goes through it. */
    fun stop(id: String) = act {
        Store.removeFrom(id).forEach { rid ->
            runners.remove(rid)?.stop()
            ports.remove(rid)
            LogBus.i(Store.profile(rid), "Stopped")
        }
        sync()
    }

    fun stopAll() = act {
        Store.clearChain()
        sync()
        LogBus.i(null, "All connections stopped")
    }

    /** Brings back what ran the last time, as far as it can run here. */
    fun resume() = act {
        Store.runLast(::supported)
        sync()
    }

    /** The firewall holds from now on, if it is on. */
    fun guard() = act { sync() }

    /** Turns the firewall on or off, which leaves the connections as they are. */
    fun setFirewall(on: Boolean) {
        host.forgetProblem()
        Store.setFirewall(on)
        guard()
    }

    /** The program ends: closes everything but remembers the chain as running. */
    fun close() = synchronized(runners) {
        host.ends()
        PortTunnels.stopAll()
        runners.values.toList().asReversed().forEach { it.stop() }
        runners.clear()
    }

    private fun act(block: () -> Unit) {
        scope.launch(one) { block() }
    }

    /**
     * Makes the runners match what [Store] says should run: the connection with the Mac's traffic and
     * those it goes through, the proxies next to it, and what the rules need besides.
     */
    private fun sync() {
        adapt()
        // It may ask for a password, and Tunely has to be able to end meanwhile.
        host.syncWall()
    }

    private fun adapt(): Unit = synchronized(runners) {
        Store.settle()
        val vault = Store.vault.value
        val running = vault.running
        val forRules = vault.appConnections(apps = host.wholeMac.value).filter { id -> Store.profile(id)?.let(::supported) == true }.toSet()
        // For apps that may only use the VPN while it is off, one through the other.
        val alone = if (host.wholeMac.value) vault.alone.map { it.id }.takeIf { ids -> ids.all { id -> Store.profile(id)?.let(::supported) == true } }.orEmpty() else emptyList()
        if (forRules.isEmpty() && alone.isEmpty()) gaveUp.clear()
        if (vault.wantedTunnels.isNotEmpty() || running.isNotEmpty() || forRules.isNotEmpty() || alone.isNotEmpty() || host.wallWanted) host.openWayOut()
        val beside = forRules + alone
        // One that ran for a rule and is started by the user has to start again: it may go another way.
        runners.keys.filter { id -> (id !in running && id !in beside - gaveUp) || (id in extras && id !in beside) }.forEach { id ->
            runners.remove(id)?.stop()
            ports.remove(id)
        }
        extras = beside
        // Each after the one it goes through.
        for (id in running) {
            val p = Store.profile(id) ?: continue
            val via = vault.pathOf(id).dropLast(1).lastOrNull()?.let(Store::profile)
            val vpn = vault.chain.any { it.id == id && it.vpn }
            runners.getOrPut(id) { TunnelRunner(id, scope, portOf(p), via?.let(::portOf) ?: 0, vpn, via?.displayName, via?.isSsh == true, onGiveUp = ::onGaveUp) }.start()
        }
        for (id in forRules - gaveUp) {
            val p = Store.profile(id) ?: continue
            runners.getOrPut(id) { TunnelRunner(id, scope, portOf(p), viaPort = 0, vpn = false, onGiveUp = ::onGaveUp) }.start()
        }
        alone.takeWhile { it !in gaveUp }.forEachIndexed { i, id ->
            val p = Store.profile(id) ?: return@forEachIndexed
            val via = alone.getOrNull(i - 1)?.let(Store::profile)
            runners.getOrPut(id) { TunnelRunner(id, scope, portOf(p), via?.let(::portOf) ?: 0, vpn = false, via?.displayName, via?.isSsh == true, onGiveUp = ::onGaveUp) }.start()
        }
        val top = vault.chain.lastOrNull()?.takeIf { it.vpn }?.let { Store.profile(it.id) }
        host.follow(top, top?.let(::portOf) ?: 0)
        if (!inUse && !host.wallWanted) host.closeWayOut()
    }

    /** Something needs the way out beside the VPN. */
    private val inUse: Boolean get() = runners.isNotEmpty() || Store.vault.value.wantedTunnels.isNotEmpty()

    private fun portOf(p: Profile): Int = ports.getOrPut(p.id) { freePort() }

    /** [id] hit an error only the user can fix. It was taken out, and so was everything that goes through it. */
    private fun onGaveUp(id: String) = act {
        synchronized(runners) {
            runners.remove(id)
            ports.remove(id)
        }
        if (id in extras) gaveUp += id
        sync()
    }

    /** Connects again at once after another network, or after the Mac slept. */
    private suspend fun watchNetwork() {
        var before = addresses()
        var at = System.currentTimeMillis()
        while (true) {
            delay(LOOK_MS)
            val now = addresses()
            val slept = System.currentTimeMillis() - at > LOOK_MS * 5
            at = System.currentTimeMillis()
            host.checkVpn()
            host.checkWayOut()
            host.checkExits()
            runCatching { host.newApps.look() }
            if (now.isNotEmpty() && (now != before || slept) && (inUse || host.wall.value.up)) {
                if (inUse) LogBus.i(null, if (slept) "This ${Os.DEVICE} was asleep, reconnecting" else "Network changed, reconnecting")
                host.openWayOut()
                // It may lead out over another network card now.
                host.refreshVpn()
                runners.values.forEach { it.kick() }
                PortTunnels.kick()
            }
            if (now.isNotEmpty()) before = now
        }
    }

    private fun addresses(): Set<String> = runCatching {
        NetworkInterface.networkInterfaces().filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
            .flatMap { it.inetAddresses() }.filter { it is java.net.Inet4Address && !it.isLinkLocalAddress }
            .map { it.hostAddress }.toList().toSet()
    }.getOrDefault(emptySet())

    companion object {
        private const val LOOK_MS = 4_000L
        private const val TRAFFIC_MS = 15_000L
        /** Until one got through, so that a tunnel that hangs soon after its start is seen too. */
        private const val FIRST_TRAFFIC_MS = 5_000L
        const val UNSUPPORTED = "This build of Tunely runs only V2Ray, SSH and Keyhan connections"

        /** The others carry IP packets, which need a part of Tunely that is not built for the Mac yet. */
        fun supported(p: Profile): Boolean = p.isXray || p.isSsh || p.isKeyhan || p.isPacketVpn && hasNetstack

        /** Builds by hand may lack it. See app/build.gradle.kts. */
        val hasNetstack: Boolean by lazy { File(System.getProperty("tunely.netstack").orEmpty()).isFile }
    }
}

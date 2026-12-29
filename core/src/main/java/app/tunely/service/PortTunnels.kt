package app.tunely.service

import app.tunely.data.LogBus
import app.tunely.data.Net
import app.tunely.data.NetPin
import app.tunely.data.PortTunnel
import app.tunely.data.Profile
import app.tunely.data.Store
import app.tunely.data.Vault
import app.tunely.geo.GeoRules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps the [Vault.tunnels] up that are on. Each has a login of its own to its server, so none of them minds
 * whether the VPN is connected, to which server, or that it stops.
 */
object PortTunnels {
    /** All that a running one depends on. When something of it changes, it has to start again. */
    internal data class Want(val tunnel: PortTunnel, val hops: List<Profile>, /** The proxy of the VPN to go through, or 0. */ val via: Int)

    private class Run(val want: Want, val runner: TunnelRunner)

    private val runs = LinkedHashMap<String, Run>()
    private val watching = Mutex()

    /** What should run, with [vpnPort] the proxy of the VPN's connection while that is up, or else 0. */
    internal fun wanted(v: Vault, vpnPort: Int): Map<String, Want> = v.wantedTunnels.associate { t ->
        val server = v.profiles.first { it.id == t.server }
        val hops = (server.jumpIds.mapNotNull { id -> v.profiles.firstOrNull { it.id == id } } + server).map(::bare)
        t.id to Want(bare(t), hops, if (t.viaVpn) vpnPort else 0)
    }

    /** Without what may change while it runs: where its traffic goes is looked up each time, see [TunnelWays]. */
    private fun bare(t: PortTunnel) = t.copy(always = true, name = "", way = "", rules = emptyList(), forward = t.forward.copy(viaVpn = false))

    /** Without what makes no difference to a login. */
    private fun bare(p: Profile) = p.copy(name = "", active = false, vpn = false, autoStart = true, proxyPort = 0, dns = null, keyLabel = "")

    private fun vpnPort(v: Vault, statuses: Map<String, TunnelStatus>): Int =
        v.chain.lastOrNull()?.let { statuses[it.id] }?.takeIf { it.phase == Phase.CONNECTED }?.proxyPort ?: 0

    /** Runs them in [scope] until it is cancelled. [ready] is called before one starts. Whoever comes next waits until those before are closed. */
    suspend fun watch(scope: CoroutineScope, ready: () -> Unit = {}): Unit = watching.withLock {
        val ways = scope.launch(Dispatchers.IO) {
            var sites = emptySet<String>()
            Store.vault.map { v -> v.listedSites to v.tunnels.filter { it.givesInternet }.map { Triple(it.id, it.exit, it.rules) } }.distinctUntilChanged().collect { (listed, tunnels) ->
                if (tunnels.any { t -> t.third.any { it.site.isNotEmpty() } } && listed != sites) GeoRules.sync(onlyMissing = true)
                sites = listed
                TunnelWays.recheck()
            }
        }
        try {
            combine(Store.vault, TunnelHub.status) { v, st -> wanted(v, vpnPort(v, st)) }.distinctUntilChanged().collect { want ->
                if (want.isNotEmpty()) ready()
                sync(scope, want)
            }
        } finally {
            ways.cancel()
            stopAll()
        }
    }

    @Synchronized
    private fun sync(scope: CoroutineScope, want: Map<String, Want>) {
        runs.entries.filter { (id, run) -> want[id] != run.want }.forEach { (id, run) ->
            run.runner.stop()
            runs -= id
        }
        // One that gave up stays in here, and so rests until something about it changes.
        for ((id, w) in want) if (id !in runs) runs[id] = Run(w, runnerOf(w, scope)).also { it.runner.start() }
    }

    private fun runnerOf(w: Want, scope: CoroutineScope): TunnelRunner {
        val t = w.tunnel
        val server = Store.profile(t.server)
        val net = if (t.viaVpn) NetPin.ANY else server?.net ?: NetPin.ANY
        return TunnelRunner(
            t.server, scope, proxyPort = 0,
            viaPort = if (t.viaVpn) w.via else server?.takeIf { net != NetPin.ANY }?.let(Net::below) ?: 0,
            vpn = false, viaName = if (t.viaVpn) "the VPN" else null, key = t.key,
            waitsFor = { if (t.viaVpn && w.via == 0) "Waiting for the VPN" else Net.missing(net) },
            tunnel = t,
        )
    }

    /** Connects again now: the device is on another network. With [net], only those that are kept to that one. */
    @Synchronized
    fun kick(net: NetPin = NetPin.ANY) = runs.values.forEach { r ->
        if (!r.want.tunnel.viaVpn && r.want.hops.last().net == net) r.runner.kick()
    }

    /** Another try for those to the server [id] that had given up, now that the user did something about it. */
    @Synchronized
    fun retry(id: String) {
        runs.values.filter { it.want.tunnel.server == id && TunnelHub.get(it.want.tunnel.key)?.phase == Phase.ERROR }.forEach { r ->
            LogBus.i(Store.profile(id), "Trying again")
            r.runner.start()
        }
    }

    @Synchronized
    fun stopAll() {
        runs.values.forEach { it.runner.stop() }
        runs.clear()
    }
}

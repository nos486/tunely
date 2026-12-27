package app.tunely.vpn

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Handler
import android.os.Looper
import app.tunely.Attention
import app.tunely.data.AppRoutes
import app.tunely.data.LogBus
import app.tunely.data.Net
import app.tunely.data.Profile
import app.tunely.data.Store
import app.tunely.data.Wall
import app.tunely.service.Notifier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update

data class VpnState(
    /** The profile that holds the VPN, if any. Only one server can hold it at a time. */
    val ownerId: String? = null,
    /** True once Android has the VPN interface up. */
    val up: Boolean = false,
    /** Why the VPN is not up for a profile that asked for it, by profile id. */
    val problems: Map<String, String> = emptyMap(),
    /** No connection has the VPN, but it is up: for the firewall, to stay up, or on the way to the next connection. */
    val walled: Boolean = false,
    /** Android or another VPN app took the VPN away, so that one is left alone until the user turns something on here. */
    val takenAway: Boolean = false,
    /** Android's "Block connections without VPN" is on for Tunely, so apps outside the VPN have no internet. */
    val lockdown: Boolean = false,
)

/**
 * Ties Android's VPN, which is up while the firewall is on, to the connection that has the phone's traffic.
 *
 * Apps' traffic goes: VPN interface → hev-socks5-tunnel → the connection's SOCKS port on 127.0.0.1. The VPN
 * stays up while the connection is made again or another one takes its place; what apps open in that gap
 * fails instead of leaking outside the tunnel. With the firewall off, a connection is known here all the
 * same, so that its traffic starts to come the moment the firewall is turned on.
 */
object VpnBridge {
    private val _state = MutableStateFlow(VpnState())
    val state: StateFlow<VpnState> = _state

    private const val GONE_NS = 3_000_000_000L

    private val main = Handler(Looper.getMainLooper())
    private var owner: String? = null
    /** The SOCKS port of [owner]. */
    private var socksPort = 0

    /** Android gave the VPN to Tunely, and no other app took it since. */
    @Volatile private var ours = false
    /** The user was told that Android has to allow the VPN. */
    @Volatile private var told = false
    /** When Tunely's own VPN ended, by [System.nanoTime]. Android still lists it for a moment, and it is nobody else's. */
    @Volatile private var goneAt = 0L

    @Volatile var service: TunelyVpnService? = null

    /** [profile] is connected, with its proxy on [port]: that is where the phone's traffic goes while the firewall is on. */
    fun attach(ctx: Context, profile: Profile, port: Int) {
        synchronized(this) {
            val holder = owner
            if (holder == profile.id && socksPort == port) return
            if (holder != null && holder != profile.id) {
                problem(profile, "VPN is already used by ${Store.profile(holder)?.displayName ?: "another server"}")
                return
            }
            owner = profile.id
            socksPort = port
            _state.update { it.copy(ownerId = profile.id, up = false, problems = it.problems - profile.id) }
        }
        if (guards()) syncWall(ctx)
    }

    /** What the firewall has to do by itself now, while no connection has the VPN. */
    fun walled(): Wall? = if (guards()) Store.vault.value.wall(Net.current) else null

    /** Android's VPN is to be up, connection or not, because the firewall is on; see [app.tunely.data.Vault.on]. */
    fun guards(): Boolean = !_state.value.takenAway && Store.vault.value.on

    /** The same, and Android allows it as far as is known, so there is a reason to stay while nothing is up yet. */
    fun expects(): Boolean = guards() && ours

    /** Names have to come to Tunely without a connection too; see [app.tunely.data.Vault.namesHere]. */
    fun names(): Boolean = guards() && Store.vault.value.namesHere

    /** Without a connection, everything passes through Tunely all the same, to be looked at or to get past blocks. */
    fun carriesAll(): Boolean = guards() && Store.vault.value.let { it.looksAtAll || it.splits }

    /**
     * Raises, changes or drops the VPN that is there without a connection. True while it is to be there, so
     * somebody has to stay and notice what changes.
     * [asked] is the user's own wish, for which another VPN app has to go.
     */
    fun syncWall(ctx: Context, asked: Boolean = false): Boolean {
        if (asked) _state.update { it.copy(takenAway = false) }
        if (!ours && guards()) {
            // To prepare is to take the VPN from the app that has it, if the user ever allowed Tunely to.
            if (!asked && othersVpn(ctx)) _state.update { it.copy(takenAway = true) }
            else if (VpnService.prepare(ctx) != null) {
                LogBus.w(null, "The firewall is not working: Tunely has no VPN permission")
                // With a page open, that says so, and Android may be asking already.
                if (!told && !Attention.watched.value) Notifier.alert(ctx, "vpn".hashCode(), "The firewall is not working", "Android has to allow it again, as if for a VPN. Open Tunely and turn the firewall on.")
                told = true
                return false
            } else {
                ours = true
                told = false
            }
        }
        if (!guards()) service?.sync()
        else try {
            ctx.startService(Intent(ctx, TunelyVpnService::class.java).setAction(TunelyVpnService.ACTION_SYNC))
        } catch (e: Exception) {
            LogBus.w(null, "The firewall could not start: ${e.message}")
            return false
        }
        return guards()
    }

    /** Whether another app may have the VPN: there is one that [service] knows nothing of. */
    @Suppress("DEPRECATION")
    fun othersVpn(ctx: Context): Boolean {
        if (ours || goneAt != 0L && System.nanoTime() - goneAt < GONE_NS) return false
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        return cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
    }

    /**
     * Keeps the socket [fd] outside whatever VPN or wall Tunely has up, so a connection Tunely makes
     * for itself (such as Keyhan signing in to its server) leaves over the real network instead of
     * being swallowed by the tunnel. False when there is no VPN of ours to protect it from, which is
     * harmless: then the socket already goes out directly.
     */
    fun protect(fd: Int): Boolean = fd > 0 && service?.protect(fd) == true

    /** True while Tunely has a VPN or wall of its own up, so a self-made socket may need [protect]. */
    val hasVpn: Boolean get() = service != null

    /** To be called before looking again whether the VPN can be had. */
    fun retryWall() = _state.update { it.copy(takenAway = false) }

    /** Nothing of ours is up, or Android refused it: the next one has to ask for the VPN again. */
    fun onGone() {
        if (ours) goneAt = System.nanoTime()
        ours = false
    }

    fun onWall(up: Boolean) {
        val before = _state.getAndUpdate { it.copy(walled = up) }.walled
        if (up && !before) LogBus.i(null, "The VPN is up without a connection")
    }

    /** Android's VPN is down: the firewall was turned off, or it could not start. */
    fun onDown() = _state.update { it.copy(up = false, walled = false) }

    /** The user turned the connection off, or it gave up. The VPN goes on without one while the firewall is on. */
    @Synchronized
    fun release(profileId: String) {
        _state.update { it.copy(problems = it.problems - profileId) }
        if (owner != profileId) return
        dropOwner()
        main.post { service?.sync() }
    }

    /** DNS, app or rule settings changed in a way the running VPN can't pick up: rebuild it. */
    fun reloadDns() {
        main.post { service?.sync(again = true) }
    }

    /** The SOCKS port of the connection that has the VPN, or 0 if none has. */
    @Synchronized
    fun port(): Int = if (owner != null) socksPort else 0

    @Synchronized
    fun onUp(lockdown: Boolean) {
        if (owner == null) return
        _state.update { it.copy(up = true, takenAway = false, lockdown = lockdown) }
        if (lockdown && AppRoutes.DIRECT in Store.vault.value.appRoutes.apps.values)
            LogBus.w(null, "Direct apps have no internet: Android's \"Block connections without VPN\" is on for Tunely")
        LogBus.ok(Store.profile(owner), "VPN up: phone traffic now goes through the server")
    }

    /** Android could not create the interface, or the engine did not start. */
    @Synchronized
    fun onFailed(reason: String) {
        val id = owner ?: return
        dropOwner()
        problem(Store.profile(id), reason)
    }

    /** Android revoked the VPN: turned off in settings, or another VPN app started. The connection stays, as a proxy. */
    @Synchronized
    fun onRevoked() {
        ours = false
        _state.update { it.copy(up = false, takenAway = true) }
        LogBus.w(null, "Android or another VPN app turned the VPN off, so the firewall is not working")
    }

    private fun dropOwner() {
        owner = null
        socksPort = 0
        _state.update { it.copy(ownerId = null, up = false) }
    }

    private fun problem(profile: Profile?, msg: String) {
        LogBus.w(profile, msg)
        if (profile != null) _state.update { it.copy(problems = it.problems + (profile.id to msg)) }
    }
}

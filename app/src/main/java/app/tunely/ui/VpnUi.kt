package app.tunely.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.tunely.data.ChainEntry
import app.tunely.data.LogBus
import app.tunely.data.Profile
import app.tunely.data.Store
import app.tunely.data.simple
import app.tunely.data.switchesByNet
import app.tunely.service.TunnelService
import app.tunely.service.keepFirewall
import app.tunely.service.keepNetSwitch
import app.tunely.service.keepPorts
import app.tunely.vpn.OtherVpn
import app.tunely.vpn.VpnBridge
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.withIndex
import kotlinx.coroutines.launch

/** A connection takes the traffic of the phone. In Simple, the firewall that does it is only on once there is one. */
private val takesTraffic: Boolean get() = Store.vault.value.let { it.on || it.simple }

/** What Android asks before Tunely may be the VPN, or null. Only the firewall needs that. */
private fun vpnQuestion(ctx: Context): Intent? = if (takesTraffic) runCatching { VpnService.prepare(ctx) }.getOrNull() else null

/**
 * Starts a connection as the VPN. With the firewall on, asks Android's permission first if it is not given
 * yet; if the answer is no, nothing starts.
 */
@Composable
fun rememberConnect(): (Profile) -> Unit {
    val ctx = LocalContext.current
    var pending by remember { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val id = pending ?: return@rememberLauncherForActivityResult
        pending = null
        if (r.resultCode == Activity.RESULT_OK) TunnelService.start(ctx, id)
        else LogBus.w(Store.profile(id), "VPN permission not given, so the VPN was not started")
    }
    return { p ->
        val ask = vpnQuestion(ctx)
        if (ask != null) {
            pending = p.id
            launcher.launch(ask)
        } else {
            TunnelService.start(ctx, p.id)
        }
    }
}

/** Starts the firewall as the user's own wish: asks for VPN permission if it isn't given, and takes the VPN from another app. */
@Composable
fun rememberFirewallStart(): () -> Unit {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) TunnelService.syncWall(ctx, asked = true)
        // The home page says so too, for as long as it is so.
        else LogBus.w(null, "VPN permission not given, so the firewall is not working")
    }
    return {
        val ask = runCatching { VpnService.prepare(ctx) }.getOrNull()
        if (ask != null) launcher.launch(ask) else TunnelService.syncWall(ctx, asked = true)
    }
}

/** Connects a VPN only for the networks behind it, whatever the VPN for all others is. That turns the firewall on. */
@Composable
fun rememberNetsStart(): (Profile) -> Unit {
    val ctx = LocalContext.current
    val firewall = rememberFirewallStart()
    return { p ->
        // Turned on just now, [FirewallHost] starts it.
        val was = Store.vault.value.on
        TunnelService.startForNets(ctx, p.id)
        if (was) firewall()
    }
}

/** Starts the firewall once it is turned on. The service that runs then sees to the rest. */
@Composable
fun FirewallHost() {
    val ctx = LocalContext.current
    val start = rememberFirewallStart()
    // The service sees to the rest, and to when nothing is left to keep up.
    LaunchedEffect(Unit) { Store.vault.map { it.wantedTunnels.isNotEmpty() }.distinctUntilChanged().collect { if (it) keepPorts(ctx) } }
    LaunchedEffect(Unit) { Store.vault.map { it.switchesByNet }.distinctUntilChanged().collect { if (it) keepNetSwitch(ctx) } }
    LaunchedEffect(Unit) {
        Store.vault.map { it.on }.distinctUntilChanged().withIndex().collect { (i, on) ->
            if (!on) return@collect
            // From before: nobody asked just now, so another VPN app keeps the VPN.
            if (i == 0) {
                keepFirewall(ctx)
                return@collect
            }
            start()
        }
    }
}

/** Runs [entries] in the place of what runs. */
internal fun runNow(ctx: Context, entries: List<ChainEntry>) {
    val ok = Store.vault.value.runnable(entries)
    if (ok.isEmpty()) return
    Store.setPlan(ok)
    Store.setChain(ok)
    TunnelService.restart(ctx)
}

/**
 * Runs a chain of connections, in the place of the one that runs: each through the one before it. With
 * the firewall on, asks for VPN permission first; if the answer is no, nothing changes.
 */
@Composable
fun rememberRun(): (List<ChainEntry>) -> Unit {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<List<ChainEntry>?>(null) }
    fun start(entries: List<ChainEntry>) {
        // Another app's VPN ends now. Until it has, a connection would still go through it.
        if (takesTraffic && VpnBridge.othersVpn(ctx)) scope.launch {
            OtherVpn.gone(ctx)
            runNow(ctx, entries)
        } else runNow(ctx, entries)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val entries = pending ?: return@rememberLauncherForActivityResult
        pending = null
        if (r.resultCode == Activity.RESULT_OK) start(entries)
        else LogBus.w(null, "VPN permission not given, so nothing was started")
    }
    return { entries ->
        val ask = vpnQuestion(ctx)
        if (ask != null) {
            pending = entries
            launcher.launch(ask)
        } else {
            start(entries)
        }
    }
}

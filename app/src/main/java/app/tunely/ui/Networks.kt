package app.tunely.ui

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.telephony.TelephonyManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import app.tunely.data.NetPin
import app.tunely.vpn.PinnedNetworks

/** Which of Wi-Fi, mobile data and a cable apps can have now. It only listens while the page is on the screen. */
@Composable
internal fun rememberNetworks(): Set<NetPin> {
    val ctx = LocalContext.current
    var nets by remember { mutableStateOf(networks(ctx, emptySet(), emptySet())) }
    LifecycleStartEffect(ctx) {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val main = Handler(Looper.getMainLooper())
        val wifi = LinkedHashSet<Network>()
        val wired = LinkedHashSet<Network>()
        fun look() {
            main.post { nets = networks(ctx, synchronized(wifi) { wifi.toSet() }, synchronized(wired) { wired.toSet() }) }
        }
        fun into(up: LinkedHashSet<Network>) = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                synchronized(up) { up += network }
                look()
            }

            override fun onLost(network: Network) {
                synchronized(up) { up -= network }
                look()
            }
        }
        val onDefault = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = look()
            override fun onLost(network: Network) = look()
        }
        fun request(transport: Int) = NetworkRequest.Builder().addTransportType(transport).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
        val onWifi = into(wifi)
        val onWired = into(wired)
        runCatching { cm.registerNetworkCallback(request(NetworkCapabilities.TRANSPORT_WIFI), onWifi) }
        runCatching { cm.registerNetworkCallback(request(NetworkCapabilities.TRANSPORT_ETHERNET), onWired) }
        runCatching { cm.registerDefaultNetworkCallback(onDefault) }
        look()
        onStopOrDispose { listOf(onWifi, onWired, onDefault).forEach { runCatching { cm.unregisterNetworkCallback(it) } } }
    }
    return nets
}

@SuppressLint("MissingPermission")
private fun networks(ctx: Context, wifi: Set<Network>, wired: Set<Network>): Set<NetPin> {
    val cm = ctx.getSystemService(ConnectivityManager::class.java)
    val now = runCatching { cm.getNetworkCapabilities(cm.activeNetwork) }.getOrNull()?.let(PinnedNetworks::kindOf)
    // Android switches it off next to Wi-Fi, and on again when an app asks: what counts is whether it could.
    val mobile = now == NetPin.MOBILE || runCatching {
        val phone = ctx.getSystemService(TelephonyManager::class.java)
        Settings.Global.getInt(ctx.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 0 && phone.simState == TelephonyManager.SIM_STATE_READY && phone.isDataEnabled
    }.getOrDefault(false)
    return setOfNotNull(NetPin.WIFI.takeIf { wifi.isNotEmpty() || now == NetPin.WIFI }, NetPin.MOBILE.takeIf { mobile }, NetPin.LAN.takeIf { wired.isNotEmpty() || now == NetPin.LAN })
}

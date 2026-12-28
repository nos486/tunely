package app.tunely.service

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.ContextCompat
import app.tunely.Host
import app.tunely.data.LogBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * A Wi-Fi hotspot that Tunely turns on itself. Android lets only its own parts turn on the phone's regular
 * hotspot, but any app may ask for a "local-only" one. That gives its devices no internet, so they get it from
 * Tunely's proxy ([app.tunely.vpn.SharedProxy]). Android makes up another name and password each time, and turns
 * it off when Tunely's process ends. All of this is called on the main thread.
 */
object Hotspot {
    data class State(
        /** The user wants it on; it may still be starting. */
        val on: Boolean = false,
        /** Its name and password, once it is there. */
        val name: String = "",
        val password: String = "",
        /** This phone's own address on it. */
        val address: String? = null,
        /** The [address] of the last one, which other parts may still see for some seconds after it went off. */
        val last: String? = null,
        /** Why it is not on. */
        val problem: String = "",
    ) {
        val ready get() = on && name.isNotEmpty()
    }

    /** The part that Android does. */
    interface Maker {
        fun start(ctx: Context, onStarted: (name: String, password: String, close: () -> Unit) -> Unit, onStopped: () -> Unit, onFailed: (String) -> Unit)
    }

    /** Tests put their own here. */
    internal var maker: Maker = AndroidMaker

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private val scope = CoroutineScope(Dispatchers.IO)
    private var close: (() -> Unit)? = null
    /** Android was asked, and has not answered yet. It takes one request at a time. */
    private var asking = false

    /** What the user has to allow for it. */
    val permissions: List<String> =
        if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.NEARBY_WIFI_DEVICES)
        // Android 12 ignores a request for the exact location alone.
        else listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    fun allowed(ctx: Context) = ContextCompat.checkSelfPermission(ctx, permissions.first()) == PackageManager.PERMISSION_GRANTED

    fun refused() {
        _state.value = State(problem = "Android needs your permission for this: allow ${if (Build.VERSION.SDK_INT >= 33) "Nearby devices" else "the precise Location"} for Tunely in its settings.")
    }

    fun start(ctx: Context) {
        if (_state.value.on) return
        _state.value = State(on = true)
        if (asking) return
        asking = true
        maker.start(ctx.applicationContext, ::started, ::stopped) { why ->
            asking = false
            LogBus.w(null, "The hotspot can't be turned on: $why")
            _state.value = if (_state.value.on) State(problem = why) else State()
        }
    }

    fun stop() {
        close?.invoke()
        close = null
        _state.value = State(last = _state.value.address)
    }

    private fun started(name: String, password: String, close: () -> Unit) {
        asking = false
        // Turned off again while it was starting.
        if (!_state.value.on) return close()
        this.close = close
        _state.value = State(on = true, name = name, password = password)
        LogBus.i(null, "The hotspot is on")
        scope.launch {
            // Its address can come a moment later.
            repeat(ADDRESS_TRIES) {
                val at = runCatching { Host.current.sharedAddresses() }.getOrNull()?.firstOrNull()?.address?.hostAddress
                if (at != null) return@launch _state.update { s -> if (s.ready && s.name == name) s.copy(address = at) else s }
                delay(ADDRESS_WAIT_MS)
            }
        }
    }

    /** By Android, such as when the user turned on the regular one. */
    private fun stopped() {
        asking = false
        close?.invoke()
        close = null
        if (_state.value.on) _state.value = State(last = _state.value.address, problem = "Android turned the hotspot off.")
    }

    /** Opens the phone's own page for its regular hotspot, or the closest one that there is. */
    fun openPhoneSettings(ctx: Context) {
        val pages = listOf(
            Intent("android.settings.TETHER_SETTINGS"),
            Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.android.settings", "com.android.settings.TetherSettings")),
            Intent(Settings.ACTION_WIRELESS_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        )
        for (page in pages) try {
            return ctx.startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
            // Some phones have the page, and keep it to themselves.
        }
    }

    private object AndroidMaker : Maker {
        override fun start(ctx: Context, onStarted: (String, String, () -> Unit) -> Unit, onStopped: () -> Unit, onFailed: (String) -> Unit) = ask(ctx, onStarted, onStopped, onFailed)

        /** Named apart from what Android's callback has. */
        private fun ask(ctx: Context, made: (String, String, () -> Unit) -> Unit, gone: () -> Unit, failed: (String) -> Unit) {
            if (Build.VERSION.SDK_INT < 33 && ctx.getSystemService(LocationManager::class.java)?.isLocationEnabled == false)
                return failed("This version of Android wants Location to be on for this. Turn it on, and try again.")
            val wifi = ctx.getSystemService(WifiManager::class.java) ?: return failed("This device has no Wi-Fi.")
            try {
                wifi.startLocalOnlyHotspot(object : WifiManager.LocalOnlyHotspotCallback() {
                    override fun onStarted(reservation: WifiManager.LocalOnlyHotspotReservation) {
                        val config = reservation.softApConfiguration
                        @Suppress("DEPRECATION")
                        made(config.ssid.orEmpty().ifEmpty { "Hotspot" }, config.passphrase.orEmpty()) { reservation.close() }
                    }

                    override fun onStopped() = gone()

                    override fun onFailed(reason: Int) = failed(
                        when (reason) {
                            ERROR_NO_CHANNEL -> "There is no free Wi-Fi channel for it."
                            ERROR_INCOMPATIBLE_MODE -> "The phone's own hotspot may be on already, or its Wi-Fi is busy with something else."
                            ERROR_TETHERING_DISALLOWED -> "This phone doesn't allow hotspots."
                            else -> "Android could not turn the hotspot on."
                        },
                    )
                }, Handler(Looper.getMainLooper()))
            } catch (e: SecurityException) {
                failed("Android did not allow it: ${e.message}")
            } catch (e: IllegalStateException) {
                failed("Android is still busy with the last hotspot. Try again in a moment.")
            }
        }
    }

    private const val ADDRESS_TRIES = 20
    private const val ADDRESS_WAIT_MS = 500L
}

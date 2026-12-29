package app.tunely.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.WifiManager
import androidx.core.content.ContextCompat

/** The name of the Wi-Fi that the phone is on. It says where somebody is, so Android guards it like the location. */
object WifiName {
    /** What keeps the name from Tunely. */
    enum class Lack {
        /** The user has not allowed the precise location. */
        PERMISSION,
        /** It is allowed only while the app is open, and the network changes when it isn't. */
        ALWAYS,
        /** The phone's location is switched off, for all apps. */
        LOCATION_OFF,
    }

    val permissions = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    fun lack(ctx: Context): Lack? {
        fun has(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
        return when {
            !has(Manifest.permission.ACCESS_FINE_LOCATION) -> Lack.PERMISSION
            !has(Manifest.permission.ACCESS_BACKGROUND_LOCATION) -> Lack.ALWAYS
            !ctx.getSystemService(LocationManager::class.java).isLocationEnabled -> Lack.LOCATION_OFF
            else -> null
        }
    }

    /** Empty without Wi-Fi, for a hidden name, or while something is [lack]ing. */
    @Suppress("DEPRECATION")
    fun read(ctx: Context): String = clean(runCatching { ctx.applicationContext.getSystemService(WifiManager::class.java).connectionInfo?.ssid }.getOrNull())

    /** Android puts names in quotes, and has a word of its own for one that it doesn't tell. */
    internal fun clean(ssid: String?): String = when {
        ssid == null || ssid == WifiManager.UNKNOWN_SSID -> ""
        ssid.length >= 2 && ssid.startsWith('"') && ssid.endsWith('"') -> ssid.substring(1, ssid.length - 1)
        else -> ssid
    }
}

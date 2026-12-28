package app.tunely.ui

import app.tunely.data.AppMode
import app.tunely.data.ModeSettings
import app.tunely.data.Store
import app.tunely.data.Vault
import app.tunely.data.simple
import app.tunely.geo.AdBlock
import app.tunely.geo.AdListStatus
import app.tunely.geo.GeoRules
import app.tunely.vpn.DnsResolver

/*
 * Simple and Advanced (app.tunely.data.AppMode), as both apps word them.
 */

const val MODE_QUESTION = "How do you want to use Tunely?"
const val MODE_LATER = "You can change this at any time in Settings."

/** What the user can choose: a mode, its name, and what it is in a line. */
class ModeText(val mode: AppMode, val title: String, val text: String, val points: List<String>)

/** [device] is "phone", "Mac" or "PC". */
fun modeTexts(device: String): List<ModeText> = listOf(
    ModeText(
        AppMode.SIMPLE, "Simple", "One button. Add a VPN and connect.",
        listOf("The whole $device uses the VPN", if (device == "phone") "Iranian apps and sites go direct" else "Iranian sites go direct", "Ads are blocked, and DNS is secure"),
    ),
    ModeText(
        AppMode.ADVANCED, "Advanced", "Everything Tunely can do.",
        listOf("Firewall and rules for each app and site", "Proxy, reverse tunnels, VPN through VPN", "Reports and live requests"),
    ),
)

/** Uses [mode] from now on, and gets the lists that it needs. */
fun useMode(mode: AppMode) {
    Store.setMode(mode)
    listsChanged()
}

fun setSimpleAds(on: Boolean) {
    Store.setAds(Store.vault.value.ads.copy(on = on))
    listsChanged()
}

fun setSimpleIran(on: Boolean) {
    Store.setIranDirect(on)
    listsChanged()
}

/** Off, the VPN's own server looks names up. */
fun setSimpleDns(on: Boolean) {
    Store.setDns(if (on) ModeSettings.SAFE_DNS else ModeSettings().dns)
    DnsResolver.clearCache()
}

/** Simple's own DNS server is asked. */
val Vault.safeDns: Boolean get() = dns.route == ModeSettings.SAFE_DNS.route

private fun listsChanged() {
    DnsResolver.clearCache()
    AdBlock.sync()
    GeoRules.sync(onlyMissing = true)
}

/** Under the switch of the ad blocker in Simple. */
fun adsLine(on: Boolean, ads: AdListStatus): String = when {
    on && ads.names == 0 && ads.updating -> "Getting the list…"
    on && ads.names == 0 && ads.error != null -> "The list could not be downloaded yet. Tunely tries again."
    else -> "In all apps, while connected"
}

const val SAFE_DNS_TITLE = "Secure DNS"
const val SAFE_DNS_TEXT = "Site names are looked up encrypted, so the network can't see or change them"

/** Settings that only Advanced shows are left out. */
val simpleNow: Boolean get() = Store.vault.value.simple

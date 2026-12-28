package app.tunely

import app.tunely.data.Profile
import app.tunely.service.Link
import java.io.File
import java.io.InputStream
import java.net.InterfaceAddress
import java.net.Socket

/**
 * What the shared part of Tunely needs from the system it runs on. The Android app has one
 * (AndroidHost), set in [Host.current] before anything else runs.
 */
interface Host {
    /** Tunely's private folder. */
    val files: File

    /** Protect the saved profiles with a key that only this program on this device can use. */
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(data: ByteArray): ByteArray

    /** Small settings that are not secret. */
    fun setting(name: String, default: Int): Int
    fun setSetting(name: String, value: Int)

    /** A file that ships with the app. */
    fun asset(name: String): InputStream

    /** Tells the user about a problem, also when Tunely is not on the screen. The same [id] replaces the last one. */
    fun alert(id: Int, title: String, text: String)

    /** Asks the user something a server wants to know, and waits. Null if the user cancelled. */
    fun ask(profile: Profile, title: String, hint: String): String?

    /** A new Xray that is not running yet. [onMessage] gets what it says. Throws [app.tunely.xray.XrayConfigException] if it can't run here. */
    fun xray(onMessage: (String) -> Unit): XrayCore

    /** A Keyhan connection with its proxy on [socksPort]. [onDns] gets the DNS servers inside its network. */
    fun keyhan(profile: Profile, socksPort: Int, onDns: (List<String>) -> Unit): Link

    /** Whether the program at the other end of [client], a connection to one of Tunely's own ports, may use the proxy; see [app.tunely.data.Vault.mayUseProxy]. */
    fun allowsProxy(client: Socket): Boolean = true

    /** The connection of [profile] is up. While the firewall is on, the whole device's traffic goes into the proxy on [socksPort]. */
    fun vpnUp(profile: Profile, socksPort: Int)

    /** It dropped and will be tried again. Traffic waits meanwhile, and does not go around it. */
    fun vpnWait(profileId: String)

    /** It is off. Does nothing if [profileId] did not hold the VPN. */
    fun vpnDown(profileId: String)

    /**
     * Asks the DNS server of the network the device is on, as if Tunely weren't there. Blocks. Null if this
     * system can't; throws if there is no answer.
     */
    fun systemDns(query: ByteArray): ByteArray? = null

    /** This device's own addresses on the networks it may share its proxy with: a phone's hotspot, a computer's local network. The most likely one first. */
    fun sharedAddresses(): List<InterfaceAddress> = emptyList()

    /** [sharedAddresses] are only on networks that this device makes itself, where its owner lets others in. */
    val sharesOwnNetwork: Boolean get() = false

    companion object {
        lateinit var current: Host
    }
}

/** One Xray-core. A library on Android, a program of its own elsewhere. */
interface XrayCore {
    val version: String
    val running: Boolean

    /** Runs with this JSON config. Throws if Xray does not accept it. */
    fun start(config: String)

    /** Loads [url] through the last server. Returns the time in ms; throws if there was no answer. */
    fun measure(url: String): Long

    /** Bytes sent and received since the last call. */
    fun traffic(): Pair<Long, Long>

    fun stop()
}

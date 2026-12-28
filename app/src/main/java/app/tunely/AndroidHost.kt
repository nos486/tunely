package app.tunely

import android.content.Context
import android.net.ConnectivityManager
import android.net.DnsResolver
import android.os.CancellationSignal
import android.os.Process
import android.system.OsConstants
import app.tunely.data.Net
import app.tunely.data.Profile
import app.tunely.data.SecretBox
import app.tunely.data.Store
import app.tunely.keyhan.KeyhanLink
import app.tunely.keyhan.KeyhanPrompt
import app.tunely.keyhan.KeyhanPrompts
import app.tunely.service.Link
import app.tunely.service.Notifier
import app.tunely.tunnel.VpnConfigException
import app.tunely.vpn.VpnBridge
import app.tunely.xray.XrayEngine
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.InterfaceAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.Optional
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/** What the shared part of Tunely (core) gets from Android. [ctx] is the application. */
class AndroidHost(private val ctx: Context) : Host {
    private val prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    override val files: File get() = ctx.filesDir

    override fun encrypt(plain: ByteArray): ByteArray = SecretBox.encrypt(plain)
    override fun decrypt(data: ByteArray): ByteArray = SecretBox.decrypt(data)

    override fun setting(name: String, default: Int): Int = prefs.getInt(name, default)
    override fun setSetting(name: String, value: Int) = prefs.edit().putInt(name, value).apply()

    override fun asset(name: String): InputStream = ctx.assets.open(name)

    override fun alert(id: Int, title: String, text: String) = Notifier.alert(ctx, id, title, text)

    /** Shown over whatever screen is open. */
    override fun ask(profile: Profile, title: String, hint: String): String? {
        val answer = ArrayBlockingQueue<Optional<String>>(1)
        try {
            KeyhanPrompts.show(ctx, profile, KeyhanPrompt.Text(profile.id, title, hint) { answer.offer(Optional.ofNullable(it)) })
            val given = answer.poll(ANSWER_MINUTES, TimeUnit.MINUTES) ?: throw VpnConfigException("The server asked for \"$title\" and got no answer")
            return given.orElse(null)
        } finally {
            KeyhanPrompts.clear(profile.id)
        }
    }

    override fun xray(onMessage: (String) -> Unit): XrayCore = XrayEngine.create(ctx, onMessage)

    override fun keyhan(profile: Profile, socksPort: Int, onDns: (List<String>) -> Unit): Link = KeyhanLink(ctx, profile, socksPort, onDns)

    override fun vpnUp(profile: Profile, socksPort: Int) = VpnBridge.attach(ctx, profile, socksPort)
    /** Its port stays the same, and apps get no answer there until it is back. */
    override fun vpnWait(profileId: String) = Unit
    override fun vpnDown(profileId: String) = VpnBridge.release(profileId)

    private val connectivity = ctx.getSystemService(ConnectivityManager::class.java)

    /**
     * Android tells a VPN whose connection it is only for apps that are in that VPN, and those that the firewall
     * holds back always are. Whoever stays unknown is none of them.
     */
    override fun allowsProxy(client: Socket): Boolean {
        val vault = Store.vault.value
        if (!vault.limitsProxy) return true
        val uid = runCatching {
            connectivity.getConnectionOwnerUid(OsConstants.IPPROTO_TCP, client.remoteSocketAddress as InetSocketAddress, client.localSocketAddress as InetSocketAddress)
        }.getOrDefault(Process.INVALID_UID)
        // Below that are Android's own parts.
        if (uid % 100_000 < Process.FIRST_APPLICATION_UID) return true
        val apps = ctx.packageManager.getPackagesForUid(uid) ?: return !vault.appRoutes.othersBlocked
        return apps.all { vault.mayUseProxy(it, Net.current) }
    }

    override val sharesOwnNetwork get() = true

    /** Only the networks that this phone makes for others. The Wi-Fi it is a guest in is not one: strangers may be on that. */
    @Suppress("DEPRECATION")
    override fun sharedAddresses(): List<InterfaceAddress> {
        // Names differ from phone to phone, and a hotspot can have the one that Wi-Fi has at other times.
        val used = connectivity.allNetworks.filter { connectivity.getNetworkCapabilities(it)?.hasCapability(LOCAL_NETWORK) != true }
            .mapNotNull { connectivity.getLinkProperties(it)?.interfaceName }.toSet()
        return NetworkInterface.getNetworkInterfaces().asSequence()
            .filter { it.isUp && !it.isLoopback && !it.isPointToPoint && it.name !in used && HOTSPOT.containsMatchIn(it.name) }
            .flatMap { it.interfaceAddresses }.filter { it.address is Inet4Address && it.address.isSiteLocalAddress }.toList()
    }

    /** Tunely itself is never in its own VPN, so for it the default network is the real one. */
    override fun systemDns(query: ByteArray): ByteArray? {
        val done = ArrayBlockingQueue<Result<ByteArray>>(1)
        val cancel = CancellationSignal()
        DnsResolver.getInstance().rawQuery(null, query, DnsResolver.FLAG_EMPTY, { it.run() }, cancel, object : DnsResolver.Callback<ByteArray> {
            override fun onAnswer(answer: ByteArray, rcode: Int) {
                done.offer(Result.success(answer))
            }

            override fun onError(error: DnsResolver.DnsException) {
                done.offer(Result.failure(IOException("the network's DNS server: ${error.message}", error)))
            }
        })
        val answer = done.poll(DNS_SECONDS, TimeUnit.SECONDS)
        if (answer == null) cancel.cancel()
        return (answer ?: throw IOException("the network's DNS server did not answer")).getOrThrow()
    }

    private companion object {
        /** Newer versions of Android list a hotspot among the networks, with this. */
        const val LOCAL_NETWORK = 36
        /** Wi-Fi hotspots, and sharing over USB, Bluetooth and a cable. */
        val HOTSPOT = Regex("^(ap|swlan|softap|wlan|wigig|rndis|usb|ncm|bt-pan|bnep|eth)")
        const val ANSWER_MINUTES = 5L
        const val DNS_SECONDS = 10L
    }
}

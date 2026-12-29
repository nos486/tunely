package app.tunely

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import app.tunely.data.ChainEntry
import app.tunely.data.NetPin
import app.tunely.data.NetRule
import app.tunely.data.Store
import app.tunely.data.Vault
import app.tunely.service.TunnelService
import app.tunely.service.WifiName
import app.tunely.tunnel.wireGuardProfile
import app.tunely.vpn.PinnedNetworks
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.util.Base64

/** The service connects what the user chose for the network that the phone comes to. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NetSwitchServiceTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    private fun phoneOn(transport: Int) {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, ShadowNetworkCapabilities.newInstance().also { shadowOf(it).addTransportType(transport) })
    }

    @Suppress("UNCHECKED_CAST")
    @Test fun followsTheNetwork() {
        Host.current = object : Host by AndroidHost(ctx) {
            override fun encrypt(plain: ByteArray) = plain
            override fun decrypt(data: ByteArray) = data
        }
        PinnedNetworks.init(ctx)
        Store.init()
        // Nobody answers there, so they go on trying. Without a file that can be used they would give up, and leave the chain at some moment of this test.
        val key = Base64.getEncoder().encodeToString(ByteArray(32) { 7 })
        val (a, b) = listOf("A", "B").map { wireGuardProfile("[Interface]\nPrivateKey = $key\nAddress = 10.0.0.2/32\n[Peer]\nPublicKey = $key\nEndpoint = 127.0.0.1:9\n", it) }
        val vault = Store.javaClass.getDeclaredField("_vault").apply { isAccessible = true }.get(Store) as MutableStateFlow<Vault>
        // The firewall is off: whether Android allows the VPN is not what this is about.
        vault.value = Vault(profiles = listOf(a, b), power = false, netRules = listOf(NetRule(net = NetPin.WIFI, use = a.id), NetRule(net = NetPin.MOBILE, use = b.id), NetRule(net = NetPin.LAN, use = NetRule.OFF)))

        phoneOn(NetworkCapabilities.TRANSPORT_WIFI)
        val service = Robolectric.buildService(TunnelService::class.java, Intent(TunnelService.ACTION_NETS)).create().startCommand(0, 1)
        fun look() = service.get().onStartCommand(Intent(TunnelService.ACTION_NETS), 0, 2)
        try {
            assertEquals(listOf(ChainEntry(a.id, vpn = true)), Store.chain)
            phoneOn(NetworkCapabilities.TRANSPORT_CELLULAR)
            look()
            assertEquals(listOf(ChainEntry(b.id, vpn = true)), Store.chain)
            // Turned off by hand, it stays off until the network changes. The service stays to see that.
            service.get().onStartCommand(Intent(TunnelService.ACTION_STOP_ALL), 0, 3)
            look()
            assertEquals(emptyList<ChainEntry>(), Store.chain)
            assertTrue(TunnelService.running)
            phoneOn(NetworkCapabilities.TRANSPORT_WIFI)
            look()
            assertEquals(listOf(a.id), Store.chain.map { it.id })
            phoneOn(NetworkCapabilities.TRANSPORT_ETHERNET)
            look()
            assertEquals(emptyList<ChainEntry>(), Store.chain)
        } finally {
            service.destroy()
            vault.value = Vault()
        }
    }

    @Test fun readsNamesAsAndroidWritesThem() {
        assertEquals("Home", WifiName.clean("\"Home\""))
        assertEquals("", WifiName.clean("<unknown ssid>"))
        assertEquals("", WifiName.clean(null))
    }
}

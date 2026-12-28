package app.tunely

import app.tunely.data.AdSettings
import app.tunely.data.AppMode
import app.tunely.data.AppRoutes
import app.tunely.data.ChainEntry
import app.tunely.data.DnsRoute
import app.tunely.data.Forward
import app.tunely.data.ForwardType
import app.tunely.data.Kind
import app.tunely.data.PortTunnel
import app.tunely.data.Profile
import app.tunely.data.ProxyEntry
import app.tunely.data.SiteRules
import app.tunely.data.Vault
import app.tunely.data.iranDirect
import app.tunely.data.withIranDirect
import app.tunely.data.withIranianApps
import app.tunely.data.withMode
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Simple and Advanced: what each one starts with, and that neither touches the other's settings. */
class AppModeTest {
    private val vpn = listOf(ChainEntry("a", vpn = true))

    /** Somebody who set a lot. */
    private val used = Vault(
        profiles = listOf(Profile(id = "a", kind = Kind.SSH), Profile(id = "b")),
        lastChain = listOf(ChainEntry("a"), ChainEntry("b", vpn = true)),
        appRoutes = AppRoutes(mapOf("game" to AppRoutes.BLOCK, "tube" to "a")),
        siteRules = mapOf("s-youtube" to "a"),
        ads = AdSettings(on = false, allowed = setOf("shop.example")),
        tunnels = listOf(PortTunnel("t", "a", Forward("t", ForwardType.REMOTE), on = true)),
        power = true, watchAll = true, shareProxy = true,
    )

    @Test
    fun whoHasTheAppAlreadyStaysInAdvanced() {
        val old = Json.decodeFromString(Vault.serializer(), "{}")
        assertEquals(AppMode.ADVANCED, old.mode)
        assertFalse(old.ads.on)
    }

    @Test
    fun aNewInstallIsAskedAndHasTheAdBlockerInBoth() {
        val new = Vault.fresh()
        assertEquals(AppMode.ASK, new.mode)
        assertTrue(new.withMode(AppMode.ADVANCED).ads.on)
        val simple = new.withMode(AppMode.SIMPLE)
        assertTrue(simple.ads.on)
        assertTrue(simple.withMode(AppMode.ADVANCED).ads.on)
        assertEquals(new.dns, simple.withMode(AppMode.ADVANCED).dns)
        assertEquals(new.rules, simple.withMode(AppMode.ADVANCED).rules)
    }

    @Test
    fun simpleWorksWithoutBeingSetUp() {
        val v = used.withMode(AppMode.SIMPLE)
        assertEquals(mapOf(SiteRules.IRAN to AppRoutes.DIRECT, SiteRules.IR_SITES to AppRoutes.DIRECT), v.rules)
        assertEquals(DnsRoute.TUNNEL, v.effectiveDns.route)
        assertTrue(v.ads.on)
        assertEquals(setOf("shop.example"), v.ads.allowed)
        // Nothing goes on that can't be seen.
        assertEquals(emptyList<PortTunnel>(), v.wantedTunnels)
        assertFalse(v.copy(chain = vpn).shares)
        assertFalse(v.looks)
        assertEquals(SiteRules.VPN, v.wayOfApp("game"))
        // One connection, the one that traffic came out of.
        assertEquals(listOf(ChainEntry("b", vpn = true)), v.plan)
        assertEquals(vpn, v.planWith("a"))
    }

    @Test
    fun inSimpleTheFirewallIsOnWithTheConnection() {
        val v = used.withMode(AppMode.SIMPLE)
        assertFalse(v.on)
        assertTrue(v.copy(chain = vpn).on)
        assertTrue(v.copy(chain = vpn, power = false).leads)
    }

    @Test
    fun eachModeKeepsItsSettings() {
        val simple = used.withMode(AppMode.SIMPLE).withIranDirect(false)
        val back = simple.withMode(AppMode.ADVANCED)
        assertEquals(used, back.copy(other = null))
        val again = back.withMode(AppMode.SIMPLE)
        assertFalse(again.iranDirect)
        assertEquals(simple, again)
    }

    @Test
    fun aRunningConnectionGoesOnAndNothingGoesAroundIt() {
        val v = used.copy(chain = vpn, power = false, proxies = listOf(ProxyEntry("b")))
        val simple = v.withMode(AppMode.SIMPLE)
        assertEquals(vpn, simple.chain)
        assertEquals(emptyList<ProxyEntry>(), simple.proxies)
        val back = simple.withMode(AppMode.ADVANCED)
        assertEquals(vpn, back.chain)
        assertTrue(back.leads)
        // It can be started again, but doesn't by itself.
        assertEquals(listOf(ProxyEntry("b")), back.lastProxies)
    }

    @Test
    fun aDeletedConnectionIsGoneFromTheOtherModeToo() {
        val kept = used.withMode(AppMode.SIMPLE).other!!.without("a")
        assertNull(kept.appRoutes.apps["tube"])
        assertEquals(AppRoutes.BLOCK, kept.appRoutes.apps["game"])
        assertEquals(emptyMap<String, String>(), kept.siteRules)
        assertEquals(listOf(ChainEntry("b", vpn = true)), kept.lastChain)
    }

    @Test
    fun iranianAppsGoDirectOnlyInSimple() {
        val apps = setOf("ir.bank")
        assertEquals(used, used.withIranianApps(apps))
        val v = used.withMode(AppMode.SIMPLE).withIranianApps(apps)
        assertEquals(AppRoutes.DIRECT, v.wayOfApp("ir.bank"))
        // One that was removed stays, so that the VPN need not start again.
        assertEquals(v, v.withIranianApps(emptySet()))
        val off = v.withIranDirect(false)
        assertEquals(SiteRules.VPN, off.wayOfApp("ir.bank"))
        assertEquals(off, off.withIranianApps(apps))
        assertTrue(off.withIranDirect(true).iranDirect)
    }

    @Test
    fun bothModesSurviveTheFile() {
        val v = used.withMode(AppMode.SIMPLE)
        val json = Json { encodeDefaults = true }
        assertEquals(v, json.decodeFromString(Vault.serializer(), json.encodeToString(Vault.serializer(), v)))
    }
}

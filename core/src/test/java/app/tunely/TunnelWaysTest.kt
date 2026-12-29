package app.tunely

import app.tunely.data.AppRoutes
import app.tunely.data.ChainEntry
import app.tunely.data.Filter
import app.tunely.data.Forward
import app.tunely.data.ForwardType
import app.tunely.data.Kind
import app.tunely.data.PortTunnel
import app.tunely.data.Profile
import app.tunely.data.Rule
import app.tunely.data.SiteRules
import app.tunely.data.TunnelRule
import app.tunely.data.Vault
import app.tunely.data.firewallRules
import app.tunely.data.hasSwitch
import app.tunely.data.withRuleOn
import app.tunely.data.withoutRule
import app.tunely.geo.GeoRules
import app.tunely.service.PortTunnels
import app.tunely.service.TunnelWays
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TunnelWaysTest {
    private val office = Profile(id = "office", host = "office.example", username = "me")
    private val frankfurt = Profile(id = "f", kind = Kind.XRAY, host = "f.example")
    private val paris = Profile(id = "p", kind = Kind.XRAY, host = "p.example")
    private val tunnel = PortTunnel("t", "office", Forward("x", ForwardType.REMOTE_SOCKS, "127.0.0.1", 1080), on = true)
    private fun to(place: String, target: String) = TunnelRule(Filter.parse(place)!!.copy(target = target))
    private fun vault(t: PortTunnel = tunnel) = Vault(listOf(office, frankfurt, paris), tunnels = listOf(t))

    @Test fun whatWasSavedBeforeGoesOnAsItDid() {
        assertEquals(AppRoutes.DIRECT, tunnel.exit)
        assertEquals(SiteRules.VPN, tunnel.copy(forward = tunnel.forward.copy(viaVpn = true)).exit)
        val old = Json.decodeFromString(PortTunnel.serializer(), """{"id":"t","server":"office","forward":{"type":"REMOTE_SOCKS","viaVpn":true},"on":true}""")
        assertEquals(SiteRules.VPN, old.exit)
        // A version that doesn't know of it doesn't send it direct.
        assertTrue(tunnel.withExit("f").forward.viaVpn)
        assertFalse(tunnel.withExit("f").withExit(AppRoutes.DIRECT).forward.viaVpn)
    }

    @Test fun itsConnectionRunsWithoutTheVpnAndTheFirewall() {
        assertEquals(emptyList<String>(), vault().appConnections())
        val v = vault(tunnel.withExit("f").withRule(to("example.com", "p"))).copy(power = false)
        assertEquals(listOf("f", "p"), v.appConnections())
        assertEquals(listOf("f", "p"), v.appConnections(apps = false))
        // Not twice, and not for one that is off.
        assertEquals(listOf("p"), v.copy(chain = listOf(ChainEntry("f", vpn = true))).appConnections())
        assertEquals(emptyList<String>(), v.copy(tunnels = v.tunnels.map { it.copy(on = false) }).appConnections())
        assertEquals(emptyList<String>(), vault(tunnel.withExit(SiteRules.VPN)).appConnections())
    }

    @Test fun anotherWayNeedsNoNewLogin() {
        val v = vault()
        val other = vault(tunnel.withExit("f").withRule(to("example.com", AppRoutes.DIRECT)))
        assertEquals(PortTunnels.wanted(v, 0), PortTunnels.wanted(other, 0))
    }

    @Test fun theNarrowerRuleWins() {
        val t = tunnel.withExit("f")
            .withRule(to("example.com", AppRoutes.DIRECT)).withRule(to("a.example.com", "p"))
            .withRule(to("10.0.0.0/8", AppRoutes.BLOCK)).withRule(to(":25", AppRoutes.BLOCK))
        fun way(host: String, port: Int = 443) = TunnelWays.wayOf(t.copy(rules = t.rules.filter { host.first().isDigit() || it.filter.site != "10.0.0.0/8" }), host, port)
        assertEquals("f", way("other.example"))
        assertEquals(AppRoutes.DIRECT, way("www.example.com"))
        assertEquals("p", way("x.a.example.com"))
        assertEquals(AppRoutes.BLOCK, way("10.1.2.3"))
        assertEquals("f", way("11.1.2.3"))
        assertEquals(AppRoutes.BLOCK, way("other.example", 25))
        // One that is off says nothing.
        assertEquals("f", TunnelWays.wayOf(tunnel.withExit("f").withRule(to("example.com", "p").let { it.copy(filter = it.filter.copy(on = false)) }), "example.com", 443))
    }

    @Test fun aServiceHasItsOwnWay() {
        GeoRules.put("s-youtube", listOf("203.0.113.0/24"), listOf("domain:youtube.example"), 1)
        GeoRules.put("s-google", emptyList(), listOf("domain:youtube.example", "domain:google.example"), 1)
        val t = tunnel.withRule(TunnelRule(Filter(target = "p"), "s-google")).withRule(TunnelRule(Filter(target = "f"), "s-youtube"))
        assertEquals("f", TunnelWays.wayOf(t, "www.youtube.example", 443))
        assertEquals("f", TunnelWays.wayOf(t, "203.0.113.5", 443))
        assertEquals("p", TunnelWays.wayOf(t, "google.example", 443))
        assertEquals(AppRoutes.DIRECT, TunnelWays.wayOf(t, "other.example", 443))
        // A site that is typed in is narrower than a service.
        assertEquals("p", TunnelWays.wayOf(t.withRule(to("www.youtube.example", "p")), "www.youtube.example", 443))
        assertEquals(setOf("ir", "s-google", "s-youtube"), vault(t).listedSites)
    }

    @Test fun itIsInTheListOfRules() {
        val t = tunnel.withRule(TunnelRule(Filter(target = "f"), "s-youtube")).withRule(to("example.com", "p"))
        val v = vault(t)
        fun Vault.ofTunnels() = firewallRules().filter { it.kind == Rule.Made.TUNNEL }
        val rules = v.ofTunnels()
        assertEquals(listOf("p", "f", AppRoutes.DIRECT), rules.map { it.way })
        assertEquals(listOf("example.com", null, null), rules.map { it.filter?.label })
        assertEquals(listOf(true, true, false), rules.map { it.hasSwitch })
        assertTrue(rules.none { it.everyone })
        // The last one is the tunnel itself, and changes with it.
        assertEquals("f", v.withTunnel(t.withExit("f")).ofTunnels().last().way)
        assertEquals(v, v.withoutRule(rules.last()))
        assertEquals(listOf("f", AppRoutes.DIRECT), v.withoutRule(rules.first()).ofTunnels().map { it.way })
        val off = v.withRuleOn(rules.first(), false)
        assertEquals(listOf(false, true, true), off.ofTunnels().map { it.on })
        assertEquals(v, off.withRuleOn(off.ofTunnels().first(), true))
        // A port has no internet to choose.
        assertEquals(emptyList<Rule>(), vault(tunnel.copy(forward = Forward("x", ForwardType.REMOTE))).ofTunnels())
    }

    @Test fun oneRuleForOnePlace() {
        val t = tunnel.withRule(to("a.example", "f")).withRule(to("b.example", "f")).withRule(to("a.example", "p"))
        assertEquals(listOf("a.example" to "p", "b.example" to "f"), t.rules.map { it.key to it.target })
        // Changed to be about another place.
        assertEquals(listOf("c.example" to "p", "b.example" to "f"), t.withRule(to("c.example", "p"), t.rules[0]).rules.map { it.key to it.target })
    }

    @Test fun aDeletedConnectionDoesNotMakeItDirect() {
        val t = tunnel.withExit("f").withRule(to("example.com", "f")).withRule(to("other.example", "p")).freeOf("f")
        assertEquals(SiteRules.VPN, t.exit)
        assertEquals(listOf(SiteRules.VPN, "p"), t.rules.map { it.target })
    }
}

package app.tunely

import app.tunely.data.AppRoutes
import app.tunely.data.ChainEntry
import app.tunely.data.NetPin
import app.tunely.data.Profile
import app.tunely.data.SiteRules
import app.tunely.data.Used
import app.tunely.data.Vault
import app.tunely.service.Phase
import app.tunely.service.TunnelStatus
import app.tunely.ui.Gate
import app.tunely.ui.GateRule
import app.tunely.ui.LaneKind
import app.tunely.ui.Mood
import app.tunely.ui.PROXY_ONLY
import app.tunely.ui.Traffic
import app.tunely.ui.detail
import app.tunely.ui.lanesOf
import app.tunely.ui.title
import app.tunely.ui.lanesOfWall
import app.tunely.ui.line
import app.tunely.ui.proxyLive
import app.tunely.ui.stateOf
import app.tunely.vpn.ProxyUse
import app.tunely.vpn.VpnState
import app.tunely.data.Filter
import app.tunely.data.Forward
import app.tunely.data.ForwardType
import app.tunely.data.OwnRule
import app.tunely.data.PortTunnel
import app.tunely.data.Rule
import app.tunely.data.firewallRules
import app.tunely.ui.Lane
import app.tunely.ui.text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the home screen says about the connection, and the ways in its graph. */
class HomeStateTest {
    private val first = Profile(name = "First", host = "a")
    private val last = Profile(name = "Last", host = "b")
    private val own = Profile(name = "Own", host = "c")
    private val chain = listOf(ChainEntry(first.id), ChainEntry(last.id, vpn = true))
    private val vault = Vault(profiles = listOf(first, last, own), chain = chain, power = true)
    private val up = listOf(first, last).associate { it.id to TunnelStatus(Phase.CONNECTED) }
    private val vpn = VpnState(ownerId = last.id, up = true)

    private fun mood(vault: Vault = this.vault, statuses: Map<String, TunnelStatus> = up, vpn: VpnState = this.vpn) = stateOf(vault, statuses, vpn, 0).mood

    @Test fun theChainIsAsGoodAsItsWorstConnection() {
        assertEquals(Mood.OFF, mood(vault.copy(chain = emptyList(), lastChain = chain), emptyMap(), VpnState()))
        assertEquals(Mood.ON, mood())
        assertEquals(Mood.BUSY, mood(vpn = VpnState()))
        assertEquals(Mood.BUSY, mood(statuses = up + (first.id to TunnelStatus(Phase.RECONNECTING))))
        assertEquals(Mood.BAD, mood(statuses = up + (first.id to TunnelStatus(Phase.ERROR))))
        assertEquals(Mood.BAD, mood(vpn = VpnState(problems = mapOf(last.id to "No engine"))))
        assertEquals(Mood.BAD, mood(vpn = VpnState(ownerId = last.id, takenAway = true)))
    }

    @Test fun withoutTheFirewallItIsOnlyAProxyAndSaysWhere() {
        val off = vault.copy(power = false)
        fun said(v: Vault, taken: Set<Int> = emptySet()) = stateOf(v, up, VpnState(ownerId = last.id), 0, taken).let { assertEquals(Mood.ON to PROXY_ONLY, it.mood to it.short); it.text }
        assertTrue("127.0.0.1:1080 or :8080" in said(off))
        assertTrue("127.0.0.1:8080" in said(off, setOf(1080)))
        assertTrue("Another app has the ports" in said(off, setOf(1080, 8080)))
        assertTrue("127.0.0.1:9000" in said(off.copy(profiles = listOf(first, last.copy(proxyPort = 9000)))))
    }

    @Test fun whoUsesTheProxyIsToldForEachWay() {
        Traffic.restart()
        fun user(id: String, vararg ways: Pair<String, Int>) = ProxyUse.User(id, "", ways.sumOf { it.second }, Used(), ways.associate { (w, n) -> w to ProxyUse.Way(n, Used()) })
        val users = listOf(user(ProxyUse.HERE, last.id to 2, own.id to 1), user("192.168.43.20", last.id to 1), user("192.168.43.31", last.id to 0))
        assertEquals("This phone and 1 device, 4 connections", proxyLive(users)!!.line("phone"))
        assertEquals("This phone and 1 device, 3 connections", proxyLive(users, last.id)!!.line("phone"))
        assertEquals("This phone, 1 connection", proxyLive(users, own.id)!!.line("phone"))
        assertEquals(null, proxyLive(users, first.id))
        assertEquals(null, proxyLive(users.drop(2)))
    }

    @Test fun everyWayHasALane() {
        val routes = AppRoutes(mapOf("bank" to AppRoutes.DIRECT, "game" to AppRoutes.BLOCK, "work" to own.id))
        val lanes = lanesOf(vault.copy(appRoutes = routes), listOf("chat", "bank"), split = true)
        assertEquals(listOf(LaneKind.VPN, LaneKind.OWN, LaneKind.DIRECT, LaneKind.BLOCKED), lanes.map { it.kind })
        assertEquals(listOf("First"), lanes[0].via)
        assertEquals("All other apps", lanes[0].who)
        assertEquals(listOf(listOf("chat"), listOf("work"), listOf("bank"), listOf("game")), lanes.map { it.apps })
    }

    @Test fun theLastUsedAppComesFirst() {
        val routes = AppRoutes(mapOf("bank" to AppRoutes.DIRECT, "shop" to AppRoutes.DIRECT, "work" to own.id, "mail" to own.id))
        val last = mapOf("chat" to 30L, "video" to 10L, "mail" to 40L, "work" to 20L, "shop" to 5L)
        val lanes = lanesOf(vault.copy(appRoutes = routes), listOf("maps", "video", "chat"), last, split = true)
        assertEquals(listOf(listOf("chat", "video", "maps"), listOf("mail", "work"), listOf("shop", "bank")), lanes.map { it.apps })
    }

    /** Tunely doesn't see the traffic of direct apps, so for them it goes by when they were opened. */
    @Test fun directAppsAreInTheOrderTheyWereOpened() {
        val routes = AppRoutes(mapOf("bank" to AppRoutes.DIRECT, "shop" to AppRoutes.DIRECT, "taxi" to AppRoutes.DIRECT))
        val lanes = lanesOf(vault.copy(appRoutes = routes), listOf("video", "chat"), mapOf("chat" to 9L, "shop" to 5L), mapOf("video" to 50L, "taxi" to 40L, "bank" to 60L), split = true)
        assertEquals(listOf(listOf("chat", "video"), listOf("bank", "taxi", "shop")), lanes.map { it.apps })
    }

    @Test fun withoutAChoiceAllAppsShareTheVpn() {
        val lanes = lanesOf(vault.copy(siteRules = emptyMap()), listOf("chat"), split = true)
        assertEquals(listOf(LaneKind.VPN to "All apps", LaneKind.DIRECT to "Only these networks, no apps"), lanes.map { it.kind to it.who })
    }

    @Test fun aProxyLeavesAppsDirect() {
        val lanes = lanesOf(vault.copy(power = false), listOf("chat"), split = true)
        assertEquals(listOf(LaneKind.PROXY, LaneKind.DIRECT), lanes.map { it.kind })
        assertEquals(emptyList<String>() to listOf("chat"), lanes[0].apps to lanes[1].apps)
    }

    @Test fun whenOthersAreBlockedOnlyChosenAppsAreInside() {
        val routes = AppRoutes(mapOf("mail" to SiteRules.VPN, "bank" to AppRoutes.DIRECT)).withOthers(AppRoutes.BLOCK)
        val lanes = lanesOf(vault.copy(appRoutes = routes, siteRules = emptyMap()), listOf("chat"), split = true)
        assertEquals(listOf(LaneKind.VPN to "1 app", LaneKind.DIRECT to "1 app", LaneKind.BLOCKED to "All other apps"), lanes.map { it.kind to it.who })
        assertEquals(listOf(listOf("mail"), listOf("bank"), listOf("chat")), lanes.map { it.apps })
    }

    @Test fun blockedSitesHaveALane() {
        val lanes = lanesOf(vault.copy(siteRules = mapOf("s-tiktok" to AppRoutes.BLOCK)), emptyList(), split = true)
        assertEquals("Only these sites" to listOf("TikTok"), lanes.last().who to lanes.last().sites)
    }

    private val ruled = AppRoutes(
        mapOf("bank" to AppRoutes.DIRECT, "mail" to SiteRules.VPN, "work" to own.id, "game" to AppRoutes.BLOCK),
        nets = mapOf("bank" to NetPin.WIFI, "video" to NetPin.MOBILE, "mail" to NetPin.WIFI, "game" to NetPin.WIFI), vpnOnly = setOf("mail", "work"),
    )

    @Test fun aNetworkOfTheComputerIsARowOfDirect() {
        val lan = app.tunely.data.Exit("eth0", "LAN", "192.168.1.254")
        val routes = AppRoutes(mapOf("backup" to AppRoutes.DIRECT, "bank" to AppRoutes.DIRECT, "mail" to AppRoutes.DIRECT), exits = mapOf("backup" to lan, "mail" to lan))
        val direct = lanesOf(vault.copy(appRoutes = routes), listOf("chat"), gates = true).first { it.kind == LaneKind.DIRECT }
        assertEquals(listOf("bank"), direct.apps)
        assertEquals(listOf(Gate(emptyList(), listOf("backup", "mail"), lan)), direct.gates)
        assertEquals("LAN" to "eth0, gateway 192.168.1.254", direct.gates.single().let { it.title to it.detail })
    }

    @Test fun appsWithARuleHaveALineOfTheirOwn() {
        val lanes = lanesOf(vault.copy(appRoutes = ruled), listOf("chat"), gates = true)
        assertEquals(listOf(listOf("chat"), emptyList(), emptyList(), listOf("game")), lanes.map { it.apps })
        assertEquals(
            listOf(
                listOf(Gate(listOf(GateRule.MOBILE), listOf("video")), Gate(listOf(GateRule.VPN_ONLY, GateRule.WIFI), listOf("mail"))),
                listOf(Gate(listOf(GateRule.VPN_ONLY), listOf("work"))),
                listOf(Gate(listOf(GateRule.WIFI), listOf("bank"))),
                // It has no internet on any network.
                emptyList(),
            ),
            lanes.map { it.gates },
        )
    }

    @Test fun whileTheVpnIsOffOnlyVpnOnlyAppsUseIt() {
        val off = vault.copy(chain = emptyList(), lastChain = chain, appRoutes = ruled, power = true)
        val lanes = lanesOfWall(off, listOf("chat"))
        assertEquals(listOf(LaneKind.VPN to "1 app", LaneKind.OWN to "1 app", LaneKind.DIRECT to "All other apps", LaneKind.BLOCKED to "1 app"), lanes.map { it.kind to it.who })
        assertEquals(listOf(emptyList(), emptyList(), listOf("chat"), listOf("game")), lanes.map { it.apps })
        assertEquals(listOf(listOf("mail"), listOf("work"), listOf("bank", "video"), emptyList()), lanes.map { l -> l.gates.flatMap { it.apps } })
        assertEquals(listOf(false, false, true, true), lanes.map { it.open })
    }

    /** What the card of each way says about the rules that lead there. */
    private fun said(lanes: List<Lane>) = lanes.associate { l -> l.way to l.rules.map { it.text { app -> app } } }

    @Test fun theNetworksBehindAConnectionHaveALane() {
        val net = listOf("192.168.1.0/24")
        val only = "Only these networks, no apps"
        val side = vault.copy(netsOnly = setOf(own.id), vpnNets = mapOf(own.id to net))
        // Next to a VPN, and without one.
        val beside = lanesOf(side, listOf("chat"), gates = true)
        assertEquals(listOf(LaneKind.VPN, LaneKind.OWN, LaneKind.DIRECT), beside.map { it.kind })
        assertEquals(only, beside[1].who)
        assertEquals(net, said(beside)[own.id])
        assertTrue(beside[1].apart && beside[1].aboutNets)
        val off = side.copy(chain = emptyList(), lastChain = chain)
        assertEquals(listOf("Off", only, "All other apps"), lanesOfWall(off, listOf("chat")).map { it.who })
        // The one that "Connect" would start: now it is there only for its networks.
        val same = lanesOfWall(off.copy(lastChain = listOf(ChainEntry(own.id, vpn = true))), listOf("chat"))
        assertEquals(listOf(LaneKind.OWN to only, LaneKind.DIRECT to "All other apps"), same.map { it.kind to it.who })
        assertEquals("Its networks are not known yet", lanesOfWall(off.copy(vpnNets = emptyMap()), emptyList())[1].who)
        // The VPN itself, when everything without a rule goes direct.
        val main = lanesOf(vault.copy(restDirect = true, siteRules = emptyMap(), vpnNets = mapOf(last.id to net)), emptyList())
        assertEquals(LaneKind.VPN to only, main[0].kind to main[0].who)
    }

    @Test fun everyRuleIsOnTheWayThatItLeadsTo() {
        val server = Profile(name = "Server", host = "s")
        val full = vault.copy(
            profiles = vault.profiles + server,
            appRoutes = AppRoutes(mapOf("bank" to AppRoutes.DIRECT), filters = mapOf("mail" to listOf(Filter("a.example", target = own.id)), AppRoutes.EVERY to listOf(Filter("bad.example"), Filter("off.example", on = false)))),
            ownRules = listOf(OwnRule(name = "Office", sites = listOf("10.0.0.0/8"), target = own.id), OwnRule(name = "Unused", sites = listOf("b.example"), on = false)),
            siteRules = mapOf("s-tiktok" to AppRoutes.BLOCK, "ir" to AppRoutes.DIRECT),
            tunnels = listOf(PortTunnel(server = server.id, forward = Forward(type = ForwardType.REMOTE_SOCKS), on = true, way = AppRoutes.DIRECT)),
        )
        val lanes = lanesOf(full, listOf("chat"), gates = true)
        val rules = said(lanes)
        assertEquals(listOf("mail: a.example", "Office"), rules[own.id])
        assertTrue("$rules", rules.getValue(AppRoutes.BLOCK).toSet() == setOf("bad.example", "TikTok"))
        assertTrue("$rules", rules.getValue(AppRoutes.DIRECT).let { r -> "Tunnel Server" in r && "Local network" in r && r.any { it.endsWith("Iran") } })
        // No rule that is on is missing, whatever its kind.
        val shown = lanes.sumOf { l -> l.rules.sumOf { it.rules.size } }
        assertEquals(full.firewallRules().count { it.on && !(it.anywhere && it.tunnel == null) && it.near != Rule.Near.VPN }, shown)
        // Without the VPN, what needs it waits.
        val wall = said(lanesOfWall(full.copy(chain = emptyList(), lastChain = chain), listOf("chat")))
        assertEquals(setOf("bad.example"), wall.getValue(AppRoutes.BLOCK).toSet())
        assertEquals(null, wall[own.id])
    }

    @Test fun whenOthersGoDirectOnlyChosenAppsAreInside() {
        val routes = AppRoutes(mapOf("work" to own.id), othersDirect = true)
        val lanes = lanesOf(vault.copy(appRoutes = routes), listOf("chat"), split = true)
        assertEquals("Nothing now", lanes[0].who)
        assertEquals("All other apps" to listOf("chat"), lanes.last().who to lanes.last().apps)
    }
}

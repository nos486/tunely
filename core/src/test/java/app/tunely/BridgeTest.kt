package app.tunely

import app.tunely.data.AppMode
import app.tunely.data.AppRoutes
import app.tunely.data.Bridge
import app.tunely.data.BridgeGift
import app.tunely.data.Bundle
import app.tunely.data.Forward
import app.tunely.data.ForwardType
import app.tunely.data.Kind
import app.tunely.data.OwnRule
import app.tunely.data.PortTunnel
import app.tunely.data.Profile
import app.tunely.data.RouteProfile
import app.tunely.data.SealedLink
import app.tunely.data.ShareLinks
import app.tunely.data.SiteRules
import app.tunely.data.Vault
import app.tunely.data.missingFor
import app.tunely.data.ruleBundle
import app.tunely.data.tunnelBundle
import app.tunely.data.withBundle
import app.tunely.data.withGift
import app.tunely.service.Outside
import app.tunely.ssh.BridgeServer
import app.tunely.ssh.KeyTools
import app.tunely.ssh.Socks5
import app.tunely.xray.BadLinkException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress

class BridgeTest {
    private val server = Profile(id = "s", name = "Server", host = "s.example", username = "me", password = "top secret")
    private val vless = Profile(id = "v", kind = Kind.XRAY, name = "Frankfurt", host = "v.example", port = 443, xrayLink = "vless://u@v.example:443#F")
    private val bridge = Bridge("b", "Home bridge", "s", "v", "s.example", 22, "me", 41000, "word", "GIVE KEY", "USE KEY")
    private val mine = Vault(listOf(server, vless, bridge.use), knownHosts = mapOf("s.example:22|ssh-ed25519" to "AAAA", "other:22|ssh-rsa" to "BBBB"), bridges = listOf(bridge))

    @Test fun theLinkHasOnlyWhatTheOtherPhoneNeeds() {
        val link = bridge.link(mine)
        assertTrue(SealedLink.isLocked(link))
        assertThrows(BadLinkException::class.java) { SealedLink.open(link) }
        assertThrows(BadLinkException::class.java) { SealedLink.open(link, "AAAA-AAAA") }
        // As somebody types it who heard it.
        val opened = SealedLink.open(link, bridge.code.lowercase().replace("-", " "))
        assertEquals(SealedLink.BRIDGE, opened.kind)
        assertFalse("top secret" in opened.text || "USE KEY" in opened.text || "other:22" in opened.text)

        val v = Vault(mode = AppMode.SIMPLE).withGift(BridgeGift.of(opened.text))
        val t = v.wantedTunnels.single()
        assertTrue(t.bridge)
        assertEquals("127.0.0.1" to 41000, t.forward.bindHost to t.forward.bindPort)
        // It goes out by the VPN that came along, which runs for it, and the login for the bridge is not in the list.
        assertEquals("Frankfurt", v.shownProfiles.single().name)
        assertEquals(listOf(v.shownProfiles.single().id), v.appConnections())
        assertEquals("AAAA", v.knownHosts["s.example:22|ssh-ed25519"])
        // Nor can it be passed on or used for ports.
        assertEquals("", ShareLinks.encodeAll(v.profiles.filter { it.gives }))
        assertEquals(emptyList<Profile>(), v.sshServers)
    }

    @Test fun aNewLinkTakesTheOldOnesPlace() {
        val first = Vault().withGift(bridge.gift(mine))
        val second = first.withGift(bridge.copy(port = 42000, exit = "").gift(mine))
        assertEquals(42000, second.tunnels.single().forward.bindPort)
        assertEquals(AppRoutes.DIRECT, second.tunnels.single().exit)
        assertEquals(42000, second.profiles.single { it.gives }.door!!.port)
        // The same VPN is not added twice.
        assertEquals(1, first.withGift(bridge.copy(port = 42000).gift(mine)).shownProfiles.size)
        assertThrows(IllegalStateException::class.java) { mine.withGift(bridge.gift(mine)) }
    }

    @Test fun linksAreFoundInMessages() {
        val link = bridge.copy(locked = false).link(mine)
        assertEquals(link, SealedLink.find("Open this: $link and tap Add."))
        assertEquals(link, SealedLink.find("https://tunely.example/add#" + link.removePrefix("tunely://")))
        assertNull(SealedLink.find(ShareLinks.encode(server)))
        assertThrows(BadLinkException::class.java) { SealedLink.open(link.dropLast(40)) }
        assertThrows(BadLinkException::class.java) { ShareLinks.decode(link) }
        // The other way to use it is an ordinary connection.
        assertEquals(bridge.use.door, ShareLinks.decode(ShareLinks.encode(bridge.use)).door)
    }

    @Test fun onlyWhoKnowsThePasswordGetsIn() {
        fun ask(word: String): Pair<Socks5.Request?, List<Byte>> {
            val out = ByteArrayOutputStream()
            val w = word.toByteArray()
            val ask = byteArrayOf(5, 1, 2, 1, 1, 't'.code.toByte(), w.size.toByte()) + w + byteArrayOf(5, 1, 0, 1, 1, 2, 3, 4, 0, 80)
            return Socks5.handshake(ByteArrayInputStream(ask), out, "word") to out.toByteArray().toList()
        }
        assertEquals(Socks5.Request("1.2.3.4", 80) to listOf<Byte>(5, 2, 1, 0), ask("word"))
        assertEquals(null to listOf<Byte>(5, 2, 1, 1), ask("sword"))
        // And nobody without one.
        assertNull(Socks5.handshake(ByteArrayInputStream(byteArrayOf(5, 1, 0)), ByteArrayOutputStream(), "word"))
    }

    @Test fun theHomeNetworkStaysClosed() {
        for (h in listOf("localhost", "127.0.0.1", "127.1", "0.0.0.0", "::1", "192.168.1.1", "10.0.0.1", "172.16.0.1", "169.254.1.1", "100.64.0.1", "198.18.0.1", "fd00::1", "fe80::1", "::ffff:192.168.1.1", "64:ff9b::c0a8:101"))
            assertTrue(h, Outside.refuses(h))
        for (h in listOf("1.1.1.1", "example.com", "2606:4700::1111", "172.32.0.1")) assertFalse(h, Outside.refuses(h))
        assertTrue(Outside.isLocal(InetAddress.getByName("192.168.0.7")))
    }

    @Test fun eachKeyIsGoodForOnePort() {
        val (give, use) = BridgeServer.keyLines(bridge.copy(mark = "m"), "ssh-ed25519 AAA tunely", "ssh-ed25519 BBB tunely", restrict = true)
        assertEquals("restrict,port-forwarding,permitlisten=\"127.0.0.1:41000\",permitopen=\"127.0.0.1:1\",command=\"exec /bin/sh .ssh/tunely-m.sh\" ssh-ed25519 AAA tunely-bridge-m", give)
        assertEquals("restrict,port-forwarding,permitlisten=\"127.0.0.1:1\",permitopen=\"127.0.0.1:41000\",command=\"exit\" ssh-ed25519 BBB tunely-bridge-m", use)
    }

    @Test fun tunnelsInALink() {
        val jump = server.copy(id = "j", name = "Jump", host = "j.example")
        val behind = server.copy(jumpIds = listOf("j"))
        val t = PortTunnel("t", "s", Forward("t", ForwardType.REMOTE_SOCKS, "127.0.0.1", 1080), on = true, way = "v")
        val from = Vault(listOf(jump, behind, vless), tunnels = listOf(t, t.copy(id = "g", bridge = true)))
        val b = Bundle.of(SealedLink.open(from.tunnelBundle().link("CODE"), "code").text)
        assertEquals(1, b.tunnels.size)
        val to = Vault(listOf(vless.copy(id = "mine", name = "My name"))).withBundle(b)
        val got = to.tunnels.single()
        assertFalse(got.on)
        assertEquals("mine", got.exit)
        assertEquals(listOf("Jump"), to.profiles.first { it.id == got.server }.jumpIds.map { id -> to.profiles.first { it.id == id }.name })
        // Once more changes nothing.
        assertEquals(to, to.withBundle(b))
    }

    @Test fun rulesInALink() {
        val routes = RouteProfile(
            "r", "Work", AppRoutes(mapOf("app.a" to "v", "app.b" to AppRoutes.BLOCK, "app.c" to "s")), mapOf(SiteRules.IRAN to AppRoutes.DIRECT), listOf(OwnRule("o", "List", listOf("a.example"), "v")),
        )
        val from = mine.withNewRoutes(routes)
        val link = from.ruleBundle("r").link()
        assertFalse("top secret" in SealedLink.open(link).text || "vless" in SealedLink.open(link).text)
        val b = Bundle.of(SealedLink.open(link).text)
        val there = Vault(listOf(vless.copy(id = "mine")), savedRoutes = listOf(RouteProfile("x", "Work")), routeProfile = "x")
        assertEquals(listOf("Server"), there.missingFor(b))
        val v = there.withBundle(b)
        assertEquals("Work 2", v.currentRoutes.name)
        assertNotEquals("r", v.routeProfile)
        assertEquals(mapOf("app.a" to "mine", "app.b" to AppRoutes.BLOCK, "app.c" to SiteRules.VPN), v.appRoutes.apps)
        assertEquals("mine", v.ownRules.single().target)
        assertNotNull(v.routeProfiles.firstOrNull { it.name == "Work" })
    }

    /** With a VPN in it and the lock on, which is how most are sent. */
    @Test fun aLinkFitsIntoAQrCode() {
        val key = KeyTools.generate("t", small = true).privateKey
        val exit = Profile(
            id = "v", kind = Kind.XRAY, name = "Frankfurt", host = "de.example.com", port = 443,
            xrayLink = "vless://0e2b5c8e-8a3f-4d5e-9b1a-7c6d5e4f3a2b@de.example.com:443?encryption=none&flow=xtls-rprx-vision&security=reality&sni=www.example.com&fp=chrome&pbk=SbVKOEMjK0sIlbwg4akyBg5mL5KZwwB-ed4eEE7YnRc&sid=6ba85179e30d4fc2&type=tcp#Frankfurt",
        )
        val b = Bridge(name = "Home", server = "s", exit = "v", host = "203.0.113.7", username = "admin", port = 23456, secret = "3f9a61c7".repeat(4), giveKey = key, useKey = key)
        val size = b.link(Vault(listOf(exit), knownHosts = mapOf("203.0.113.7:22|ssh-ed25519" to "AAAAC3NzaC1lZDI1NTE5AAAAIJq0Yw3o8gq7cWm1Zc4nT5uK2vL9xR6bE8dF1hG3jN7p"))).length
        assertTrue("$size", size < 1500)
    }
}

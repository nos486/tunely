package app.tunely

import app.tunely.data.ChainEntry
import app.tunely.data.Forward
import app.tunely.data.ForwardType
import app.tunely.data.Kind
import app.tunely.data.NetPin
import app.tunely.data.PortTunnel
import app.tunely.data.Profile
import app.tunely.data.Vault
import app.tunely.service.PortTunnels
import app.tunely.ssh.Socks5
import app.tunely.vpn.ProxyDoor
import app.tunely.vpn.SharedProxy
import app.tunely.vpn.Socks5Client
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

class PortTunnelsTest {
    private val home = Profile(id = "home", host = "home.example", username = "me")
    private val jump = Profile(id = "jump", host = "jump.example", username = "me")
    private val vless = Profile(id = "v", kind = Kind.XRAY, host = "v.example")
    private fun remote(port: Int, id: String = "r$port") = Forward(id = id, type = ForwardType.REMOTE, bindPort = port)

    // ---- From before ports had a place of their own ----

    @Test fun oldPortsBecomeTunnels() {
        val old = Vault(
            listOf(
                home.copy(forwards = listOf(remote(8080), remote(9090).copy(enabled = false))),
                jump.copy(autoStart = false, forwards = listOf(remote(7070))),
            ),
            chain = listOf(ChainEntry("home")),
        )
        val new = old.withPortsApart()
        assertTrue(new.profiles.all { it.forwards.isEmpty() })
        // What was open stays open, and what wasn't doesn't start by itself.
        assertEquals(listOf("r8080" to true, "r9090" to false, "r7070" to false), new.tunnels.map { it.id to it.on })
        assertEquals(listOf(true, true, false), new.tunnels.map { it.always })
        assertEquals(listOf("home", "home", "jump"), new.tunnels.map { it.server })
        assertSame(new, new.withPortsApart())
        // The connection itself runs on as it did.
        assertEquals(old.chain, new.chain)
    }

    @Test fun theSameLinkTwiceMakesTwo() {
        val once = Vault(listOf(home.copy(forwards = listOf(remote(8080))))).withPortsApart()
        val twice = once.copy(profiles = once.profiles + home.copy(id = "again", forwards = listOf(remote(8080)))).withPortsApart()
        assertEquals(2, twice.tunnels.map { it.id }.distinct().size)
    }

    // ---- What runs ----

    @Test fun theyRunWithoutTheVpn() {
        val t = PortTunnel("t", "home", remote(8080), on = true)
        val v = Vault(listOf(home, vless), tunnels = listOf(t, t.copy(id = "off", on = false), t.copy(id = "lost", server = "gone")))
        val alone = PortTunnels.wanted(v, 0)
        assertEquals(setOf("t"), alone.keys)
        // Neither another VPN nor its end touches it.
        assertEquals(alone, PortTunnels.wanted(v.copy(chain = listOf(ChainEntry("v", vpn = true))), 4321))
        assertEquals(alone, PortTunnels.wanted(v.copy(profiles = listOf(home.copy(name = "Home", active = true), vless), tunnels = listOf(t.copy(always = false))), 0))
        assertNotEquals(alone, PortTunnels.wanted(v.copy(profiles = listOf(home.copy(password = "new"))), 0))
    }

    @Test fun throughTheVpnItFollowsThat() {
        val v = Vault(listOf(home, vless), tunnels = listOf(PortTunnel("t", "home", remote(8080), on = true, viaVpn = true)))
        assertEquals(0, PortTunnels.wanted(v, 0).getValue("t").via)
        assertEquals(4321, PortTunnels.wanted(v, 4321).getValue("t").via)
    }

    @Test fun anotherJumpHostIsAnotherWay() {
        val v = Vault(listOf(home.copy(jumpIds = listOf("jump")), jump), tunnels = listOf(PortTunnel("t", "home", remote(8080), on = true)))
        assertEquals(listOf("jump", "home"), PortTunnels.wanted(v, 0).getValue("t").hops.map { it.id })
        assertNotEquals(PortTunnels.wanted(v, 0), PortTunnels.wanted(v.copy(profiles = listOf(v.profiles[0], jump.copy(port = 2222))), 0))
    }

    @Test fun aNetworkIsHeldOnlyForThoseThatGoDirectly() {
        val wifi = home.copy(net = NetPin.WIFI)
        val t = PortTunnel("t", "home", remote(8080), on = true)
        assertEquals(setOf(NetPin.WIFI), Vault(listOf(wifi), tunnels = listOf(t)).tunnelNets)
        assertEquals(emptySet<NetPin>(), Vault(listOf(wifi), tunnels = listOf(t.copy(viaVpn = true))).tunnelNets)
        assertEquals(emptySet<NetPin>(), Vault(listOf(home), tunnels = listOf(t)).tunnelNets)
    }

    // ---- The form ----

    @Test fun whatCanNotBeSaved() {
        val t = PortTunnel("t", "home", remote(8080))
        val v = Vault(listOf(home, jump, vless), tunnels = listOf(t))
        assertNull(v.problemOf(t))
        assertNotNull(v.problemOf(t.copy(id = "2")))
        assertNotNull(v.problemOf(t.copy(id = "2", forward = remote(8080).copy(bindHost = "127.0.0.1"))))
        assertNull(v.problemOf(t.copy(id = "2", server = "jump")))
        assertNotNull(v.problemOf(t.copy(server = "v")))
        assertNotNull(v.problemOf(t.copy(forward = remote(0))))
        assertNotNull(v.problemOf(t.copy(forward = remote(1).copy(targetHost = " "))))
        // Port 8080 here is the main proxy's, and has nothing to do with the one on the server.
        assertNotNull(v.problemOf(PortTunnel("2", "home", Forward(type = ForwardType.LOCAL, bindHost = "127.0.0.1", bindPort = 8080))))
        assertNull(v.problemOf(PortTunnel("2", "home", Forward(type = ForwardType.LOCAL, bindHost = "127.0.0.1", bindPort = 5432))))
    }

    // ---- Shared with other devices ----

    private val asked = CopyOnWriteArrayList<String>()
    private val opened = mutableListOf<AutoCloseable>()

    @After fun close() = opened.forEach { it.close() }

    @Test fun othersGetToTheInternetOnly() {
        val behind = ServerSocket(0, 50, Socks5Client.LOCALHOST).also { opened += it }
        Background.serve(behind, "behind") { c ->
            val req = Socks5.handshake(c.getInputStream(), c.getOutputStream()) ?: return@serve c.close()
            asked += "${req.host}:${req.port}"
            Socks5.replySuccess(c.getOutputStream())
            Socks5.pump(c.getInputStream(), c.getOutputStream())
            c.close()
        }
        val door = ProxyDoor(0, { behind.localPort }, shared = Socks5Client.LOCALHOST).start().also { opened += AutoCloseable(it::close) }
        Socks5Client.connect(door.port, "example.com", 443, 5_000).use { s ->
            s.getOutputStream().write("hello".toByteArray())
            assertEquals("hello", s.getInputStream().readNBytes(5).decodeToString())
        }
        for (host in listOf("127.0.0.1", "localhost", "0.0.0.0", "127.1")) assertTrue(host, runCatching { Socks5Client.connect(door.port, host, 22, 5_000).close() }.isFailure)
        Socket("127.0.0.1", door.port).use { s ->
            s.soTimeout = 5_000
            s.getOutputStream().write("CONNECT 127.0.0.1:22 HTTP/1.1\r\n\r\n".toByteArray())
            assertTrue(s.getInputStream().readBytes().decodeToString().startsWith("HTTP/1.1 403"))
        }
        assertEquals(listOf("example.com:443"), asked)
    }

    @Test fun whatAMachineCallsItself() {
        for (h in listOf("localhost", "LOCALHOST.", "a.localhost", "127.0.0.1", "127.9.9.9", "0.0.0.0", "0", "127.1", "2130706433", "0x7f000001", "0x7f.0.0.1", "::1", "::", "::ffff:127.0.0.1")) assertTrue(h, ProxyDoor.isHere(h))
        for (h in listOf("example.com", "1.1.1.1", "10.0.0.1", "192.168.1.1", "2606:4700::1111", "beef.de", "a1.fe", "1.example")) assertFalse(h, ProxyDoor.isHere(h))
    }

    @Test fun onlyFromTheSameNetwork() {
        fun same(a: String, b: String, n: Int) = SharedProxy.sameNetwork(InetAddress.getByName(a), InetAddress.getByName(b), n)
        assertTrue(same("192.168.43.77", "192.168.43.1", 24))
        assertFalse(same("192.168.44.77", "192.168.43.1", 24))
        assertTrue(same("172.20.10.14", "172.20.10.1", 28))
        assertFalse(same("172.20.10.17", "172.20.10.1", 28))
        assertFalse(same("fe80::1", "192.168.43.1", 24))
    }
}

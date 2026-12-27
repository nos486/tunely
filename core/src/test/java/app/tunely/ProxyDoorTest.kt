package app.tunely

import app.tunely.data.AppRoutes
import app.tunely.data.ChainEntry
import app.tunely.data.NetPin
import app.tunely.data.Profile
import app.tunely.data.ProxyEntry
import app.tunely.data.ProxyPorts
import app.tunely.data.SiteRules
import app.tunely.data.Vault
import app.tunely.ssh.Socks5
import app.tunely.vpn.HttpAsk
import app.tunely.vpn.ProxyDoor
import app.tunely.vpn.ProxyDoors
import app.tunely.vpn.Socks5Client
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

class ProxyDoorTest {
    private val asked = CopyOnWriteArrayList<String>()
    private val opened = mutableListOf<AutoCloseable>()

    /** The connection's own proxy: says where it was asked to go, and then gives back what it gets. */
    private val behind = ServerSocket(0, 50, Socks5Client.LOCALHOST).also { opened += it }

    init {
        Background.serve(behind, "behind") { c ->
            val req = Socks5.handshake(c.getInputStream(), c.getOutputStream()) ?: return@serve c.close()
            asked += "${req.host}:${req.port}"
            Socks5.replySuccess(c.getOutputStream())
            Socks5.pump(c.getInputStream(), c.getOutputStream())
            c.close()
        }
    }

    @After fun close() = opened.forEach { it.close() }

    private fun door(up: () -> Int = { behind.localPort }, allows: (Socket) -> Boolean = { true }) =
        ProxyDoor(0, up, allows).start().also { opened += AutoCloseable(it::close) }

    private fun Socket.send(text: String) = getOutputStream().write(text.toByteArray())
    private fun Socket.read(n: Int) = getInputStream().readNBytes(n).decodeToString()

    @Test fun onePortTakesSocksAndHttp() {
        val door = door()
        Socks5Client.connect(door.port, "example.com", 443, 5_000).use { s ->
            s.send("hello")
            assertEquals("hello", s.read(5))
        }
        Socket("127.0.0.1", door.port).use { s ->
            s.soTimeout = 5_000
            s.send("CONNECT example.org:8443 HTTP/1.1\r\nHost: example.org:8443\r\n\r\n")
            val yes = "HTTP/1.1 200 Connection established\r\n\r\n"
            assertEquals(yes, s.read(yes.length))
            s.send("again")
            assertEquals("again", s.read(5))
        }
        Socket("127.0.0.1", door.port).use { s ->
            s.soTimeout = 5_000
            s.send("POST http://example.net/a?b=c HTTP/1.1\r\nHost: example.net\r\nProxy-Connection: keep-alive\r\nContent-Length: 2\r\n\r\nxy")
            s.shutdownOutput()
            assertEquals("POST /a?b=c HTTP/1.1\r\nHost: example.net\r\nContent-Length: 2\r\nConnection: close\r\n\r\nxy", s.getInputStream().readBytes().decodeToString())
        }
        assertEquals(listOf("example.com:443", "example.org:8443", "example.net:80"), asked)
    }

    @Test fun nobodyGetsAroundIt() {
        for (door in listOf(door(up = { 0 }), door(allows = { false }))) Socket("127.0.0.1", door.port).use { s ->
            s.soTimeout = 5_000
            assertEquals(-1, runCatching { s.getInputStream().read() }.getOrDefault(-1))
        }
        assertEquals(emptyList<String>(), asked)
    }

    @Test fun oddRequests() {
        assertEquals("2001:db8::1" to 443, HttpAsk.parse("CONNECT [2001:db8::1]:443 HTTP/1.1\r\n\r\n")?.let { it.host to it.port })
        assertEquals("GET /?q HTTP/1.0\r\nConnection: close\r\n\r\n", HttpAsk.parse("GET http://a.example:81?q HTTP/1.0\r\n\r\n")?.forward)
        for (bad in listOf("GET / HTTP/1.1\r\n\r\n", "CONNECT example.com HTTP/1.1\r\n\r\n", "hello\r\n\r\n", "GET https://a.example/ HTTP/1.1\r\n\r\n")) assertNull(bad, HttpAsk.parse(bad))
    }

    @Test fun eachConnectionHasItsPorts() {
        val v = Vault(
            profiles = listOf(Profile(id = "a"), Profile(id = "b", proxyPort = 2000), Profile(id = "c")),
            chain = listOf(ChainEntry("a", vpn = true)), proxies = listOf(ProxyEntry("b"), ProxyEntry("c")), proxyPorts = ProxyPorts(3000, 3001),
        )
        assertEquals(mapOf(2000 to "b", 3000 to "a", 3001 to "a"), ProxyDoors.wanted(v, setOf("a", "b", "c")))
        // The shared ones are nobody's while the VPN is off, and are not used by one with its own.
        assertEquals(mapOf(2000 to "b"), ProxyDoors.wanted(v.copy(chain = emptyList()), setOf("b", "c")))
        assertEquals(mapOf(2000 to "b"), ProxyDoors.wanted(v.copy(chain = listOf(ChainEntry("b", vpn = true))), setOf("b")))
        assertEquals(listOf(3000, 3001), ProxyDoors.of(v, "a"))
    }

    @Test fun theFirewallHoldsForTheProxyToo() {
        val routes = AppRoutes(apps = mapOf("bad" to AppRoutes.BLOCK), nets = mapOf("wifi" to NetPin.WIFI))
        val v = Vault(power = true, appRoutes = routes)
        assertFalse(v.mayUseProxy("bad", NetPin.WIFI))
        assertTrue(v.mayUseProxy("other", NetPin.WIFI))
        assertTrue(v.mayUseProxy("wifi", NetPin.WIFI))
        assertFalse(v.mayUseProxy("wifi", NetPin.MOBILE))
        assertTrue(v.copy(power = false).mayUseProxy("bad", NetPin.WIFI))
        val few = Vault(power = true, appRoutes = AppRoutes(apps = mapOf("good" to SiteRules.VPN), othersBlocked = true))
        assertTrue(few.mayUseProxy("good", NetPin.WIFI))
        assertFalse(few.mayUseProxy("other", NetPin.WIFI))
        assertTrue(few.limitsProxy)
        assertFalse(Vault(power = true).limitsProxy)
    }

    @Test fun aConnectionLeadsOnlyWithTheFirewall() {
        val v = Vault(chain = listOf(ChainEntry("a", vpn = true)))
        assertFalse(v.on)
        assertFalse(v.leads)
        assertTrue(v.copy(power = true).leads)
        assertFalse(v.copy(power = true, chain = emptyList()).leads)
    }
}

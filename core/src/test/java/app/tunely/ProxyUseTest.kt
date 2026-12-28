package app.tunely

import app.tunely.data.Used
import app.tunely.ssh.CountedPorts
import app.tunely.ssh.Socks5
import app.tunely.ssh.TrafficCounter
import app.tunely.vpn.ProxyDoor
import app.tunely.vpn.ProxyUse
import app.tunely.vpn.SocksPeek
import app.tunely.vpn.Socks5Client
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket

class ProxyUseTest {
    private val opened = mutableListOf<AutoCloseable>()

    /** The connection's own proxy: gives back twice what it gets. */
    private val behind = ServerSocket(0, 50, Socks5Client.LOCALHOST).also { opened += it }

    init {
        Background.serve(behind, "behind") { c ->
            Socks5.handshake(c.getInputStream(), c.getOutputStream()) ?: return@serve c.close()
            Socks5.replySuccess(c.getOutputStream())
            val b = ByteArray(1000)
            while (true) {
                val n = c.getInputStream().read(b)
                if (n < 0) break
                repeat(2) { c.getOutputStream().write(b, 0, n) }
            }
            c.close()
        }
    }

    /** It is one for the whole program, so each test starts from nothing. */
    @Before fun start() = until("the connections of the last test have ended") {
        // Those that are still open stay, with what they used.
        ProxyUse.clear()
        ProxyUse.users.value.isEmpty()
    }

    @After fun close() = opened.forEach { it.close() }

    private fun door(shared: Boolean) = ProxyDoor(0, { behind.localPort }, shared = if (shared) Socks5Client.LOCALHOST else null).start().also { opened += AutoCloseable(it::close) }

    private fun Socket.talk(n: Int) {
        soTimeout = 5_000
        getOutputStream().write(ByteArray(n))
        assertEquals(2 * n, getInputStream().readNBytes(2 * n).size)
    }

    private fun user(id: String): ProxyUse.User? {
        ProxyUse.collect()
        return ProxyUse.users.value.firstOrNull { it.id == id }
    }

    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!ok()) {
            assertTrue(what, System.currentTimeMillis() < end)
            Thread.sleep(10)
        }
    }

    @Test fun eachConnectionThatTookIt() {
        val here = ProxyUse.visit(ProxyUse.HERE, "a.example", way = "one")
        here.received(100)
        val other = ProxyUse.visit(ProxyUse.HERE, "a.example", way = "two")
        other.sent(7)
        other.cancel()
        assertEquals(mapOf("one" to ProxyUse.Way(1, Used(0, 100)), "two" to ProxyUse.Way(0, Used(7, 0))), user(ProxyUse.HERE)!!.ways)
        here.cancel()
    }

    @Test fun eachDeviceAndItsSites() {
        val door = door(shared = true)
        val before = ProxyUse.shared()
        val a = Socks5Client.connect(door.port, "Video.example", 443, 5_000)
        a.talk(1000)
        Socket("127.0.0.1", door.port).use { s ->
            s.soTimeout = 5_000
            s.getOutputStream().write("CONNECT chat.example:443 HTTP/1.1\r\nUser-Agent: Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X)\r\n\r\n".toByteArray())
            s.getInputStream().readNBytes("HTTP/1.1 200 Connection established\r\n\r\n".length)
            s.talk(100)
            val u = user("127.0.0.1")!!
            assertEquals(Used(1100, 2200), u.used)
            assertEquals("iPhone", u.kind)
            assertEquals(2, u.open)
        }
        assertEquals(3300, ProxyUse.shared() - before)
        assertEquals(listOf("video.example" to Used(1000, 2000), "chat.example" to Used(100, 200)), ProxyUse.sites("127.0.0.1").map { it.name to it.used })
        a.close()
        until("closed") { user("127.0.0.1")!!.open == 0 }
        assertTrue(ProxyUse.sites("127.0.0.1").all { it.open == 0 })
        assertEquals(3300L, ProxyUse.history.value.days.values.single().getValue("127.0.0.1").total)
        assertNull(user(ProxyUse.HERE))
    }

    @Test fun programsOnThisDevice() {
        val before = ProxyUse.shared()
        Socks5Client.connect(door(shared = false).port, "news.example", 443, 5_000).use { s ->
            s.talk(500)
            // With what the proxies say to each other, which is little.
            val u = user(ProxyUse.HERE)!!
            assertTrue("${u.used}", u.used.up in 500..560 && u.used.down in 1000..1060)
            assertEquals("news.example", ProxyUse.sites(ProxyUse.HERE).single().name)
        }
        until("closed") { user(ProxyUse.HERE)!!.open == 0 }
        assertEquals(before, ProxyUse.shared())
    }

    @Test fun forgottenIsForgotten() {
        val door = door(shared = true)
        Socks5Client.connect(door.port, "a.example", 443, 5_000).use { s ->
            s.talk(700)
            ProxyUse.clear()
            assertTrue(ProxyUse.history.value.days.isEmpty())
            s.talk(10)
            ProxyUse.collect()
            assertEquals(30L, ProxyUse.history.value.days.values.single().getValue("127.0.0.1").total)
            assertTrue(ProxyUse.sites("127.0.0.1").isEmpty())
        }
    }

    @Test fun whereAProgramAsksToGo() {
        val name = byteArrayOf(1, 0, 5, 1, 0, 3, 5) + "ab.cd".toByteArray() + byteArrayOf(1, 0xBB.toByte())
        // In one piece, and byte by byte.
        assertEquals("ab.cd", SocksPeek().more(name, name.size))
        val peek = SocksPeek()
        assertEquals(listOf("ab.cd"), name.toList().mapNotNull { peek.more(byteArrayOf(it), 1) })
        val v4 = byteArrayOf(2, 0, 2, 5, 1, 0, 1, 1, 2, 3, 4, 0, 80)
        assertEquals("1.2.3.4", SocksPeek().more(v4, v4.size))
        // UDP has no site.
        val udp = byteArrayOf(1, 0, 5, 3, 0, 1, 0, 0, 0, 0, 0, 0)
        assertNull(SocksPeek().more(udp, udp.size))
        assertNull(SocksPeek().more(ByteArray(2000) { -1 }, 2000))
    }

    @Test fun whatADeviceSeemsToBe() {
        fun kind(agent: String) = ProxyUse.kindIn(agent)
        assertEquals("iPhone", kind("Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X)"))
        assertEquals("Mac", kind("Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7)"))
        assertEquals("Apple device", kind("Telegram/1 CFNetwork/1568 Darwin/24.0.0"))
        assertEquals("Android device", kind("Dalvik/2.1.0 (Linux; U; Android 14; Pixel 8)"))
        assertEquals("TV", kind("Mozilla/5.0 (Linux; Android 9; BRAVIA 4K)"))
        assertEquals("Windows PC", kind("Mozilla/5.0 (Windows NT 10.0; Win64; x64)"))
        assertNull(kind("curl/8.0"))
    }

    @Test fun portsOfSshCountThePayload() {
        val counter = TrafficCounter()
        val ports = CountedPorts(counter)
        val local = ports.createServerSocket(0, 5, Socks5Client.LOCALHOST).also { opened += it }
        Socket(Socks5Client.LOCALHOST, local.localPort).use { app ->
            local.accept().use { ours ->
                app.getOutputStream().write(ByteArray(300))
                assertEquals(300, ours.getInputStream().readNBytes(300).size)
                ours.getOutputStream().write(ByteArray(40))
                assertEquals(40, app.getInputStream().readNBytes(40).size)
            }
        }
        assertEquals(300L to 40L, counter.sent to counter.received)
        // The other way around: we open the connection.
        val target = ServerSocket(0, 5, Socks5Client.LOCALHOST).also { opened += it }
        ports.createSocket("127.0.0.1", target.localPort).use { ours ->
            target.accept().use { it.getOutputStream().write(5) }
            assertEquals(5, ours.getInputStream().read())
        }
        assertEquals(301L, counter.sent)
    }
}

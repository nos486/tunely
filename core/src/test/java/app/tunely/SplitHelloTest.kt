package app.tunely

import app.tunely.data.AdSettings
import app.tunely.data.AppRoutes
import app.tunely.data.DnsSettings
import app.tunely.data.Store
import app.tunely.data.Vault
import app.tunely.vpn.DnsFront
import app.tunely.vpn.NameLog
import app.tunely.vpn.Socks5Client
import app.tunely.vpn.SplitHello
import app.tunely.vpn.TlsHello
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SNIHostName
import javax.net.ssl.SNIMatcher
import javax.net.ssl.SNIServerName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import kotlin.concurrent.thread

class SplitHelloTest {
    private val site = "blocked.example"
    private lateinit var before: Vault

    @Suppress("UNCHECKED_CAST")
    private fun vault() = Store::class.java.getDeclaredField("_vault").apply { isAccessible = true }.get(Store) as MutableStateFlow<Vault>

    @Before
    fun start() {
        before = vault().value
        vault().value = splitting
        SplitHello.forget()
        NameLog.clear()
    }

    @After
    fun end() {
        vault().value = before
    }

    private val splitting = Vault(power = true, dns = DnsSettings(alone = true, split = true))

    /** What a real TLS client sends first. */
    private fun hello(): ByteArray {
        val client = SSLContext.getDefault().createSSLEngine(site, 443).apply {
            useClientMode = true
            sslParameters = sslParameters.apply { serverNames = listOf(SNIHostName(site)) }
        }
        val out = ByteBuffer.allocate(client.session.packetBufferSize)
        client.wrap(ByteBuffer.allocate(0), out)
        return out.array().copyOf(out.position())
    }

    @Test
    fun cutsTheNameInTwoRecordsThatAServerPutsTogether() {
        val hello = hello()
        val parts = SplitHello.cut(hello)!!
        assertEquals(2, parts.size)
        parts.forEach { assertFalse(String(it, Charsets.ISO_8859_1).contains(site)) }
        assertArrayEquals(hello.copyOfRange(5, hello.size), parts.map { it.copyOfRange(5, it.size) }.reduce(ByteArray::plus))

        // Java's own server reads the name out of them.
        var seen: String? = null
        val server = SSLContext.getDefault().createSSLEngine().apply {
            useClientMode = false
            sslParameters = sslParameters.apply {
                setSNIMatchers(listOf(object : SNIMatcher(0) {
                    override fun matches(name: SNIServerName): Boolean {
                        seen = String(name.encoded, Charsets.US_ASCII)
                        return true
                    }
                }))
            }
        }
        try {
            for (p in parts) {
                server.unwrap(ByteBuffer.wrap(p), ByteBuffer.allocate(server.session.applicationBufferSize))
                while (true) (server.delegatedTask ?: break).run()
            }
            server.wrap(ByteBuffer.allocate(0), ByteBuffer.allocate(server.session.packetBufferSize))
        } catch (_: SSLException) {
            // It has no certificate.
        }
        assertEquals(site, seen)
    }

    @Test
    fun leavesAllElseAlone() {
        assertNull(SplitHello.cut("GET / HTTP/1.1\r\n\r\n".toByteArray()))
        assertNull(SplitHello.cut(ByteArray(0)))
        // Cut off in the middle, or damaged.
        val hello = hello()
        for (n in 0 until hello.size) SplitHello.cut(hello.copyOf(n))?.let { parts ->
            assertArrayEquals(hello.copyOfRange(5, n), parts.map { it.copyOfRange(5, it.size) }.reduce(ByteArray::plus))
        }
    }

    @Test
    fun allTrafficIsNeededForItOnlyWithTheUsersServersAndNoVpnOnlyApps() {
        assertTrue(splitting.splits)
        assertFalse(splitting.copy(power = false).splits)
        assertFalse(splitting.copy(dns = splitting.dns.copy(alone = false)).splits)
        assertFalse(splitting.copy(dns = splitting.dns.copy(split = false)).splits)
        assertFalse(splitting.copy(appRoutes = AppRoutes(vpnOnly = setOf("a"))).splits)
    }

    /**
     * A site behind a network that drops a first message with a whole [site] in one record. It answers with
     * the number of records, and then with what comes after them.
     */
    private inner class Censored(val cuts: Boolean = true) : AutoCloseable {
        val opened = AtomicInteger()
        private val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = server.localPort

        init {
            thread(isDaemon = true) {
                runCatching {
                    while (true) {
                        val s = server.accept()
                        opened.incrementAndGet()
                        thread(isDaemon = true) { runCatching { serve(s) } }
                    }
                }
            }
        }

        private fun serve(s: java.net.Socket) = s.use {
            val input = DataInputStream(it.getInputStream())
            var records = 0
            var left = -1
            while (left != 0) {
                val head = ByteArray(5).also(input::readFully)
                val size = ByteBuffer.wrap(head, 3, 2).short.toInt() and 0xFFFF
                val body = ByteArray(size).also(input::readFully)
                records++
                if (left < 0) left = 4 + (ByteBuffer.wrap(body, 0, 4).int and 0xFFFFFF)
                left -= size
                if (String(body, Charsets.ISO_8859_1).contains(site)) {
                    if (cuts) it.setSoLinger(true, 0) else Thread.sleep(20_000)
                    return@use
                }
            }
            it.getOutputStream().write(records)
            it.getOutputStream().write(input.read())
        }

        override fun close() = server.close()
    }

    private fun visit(front: DnsFront, port: Int): List<Int> = Socks5Client.connect(front.port, "127.0.0.1", port, 15_000).use { s ->
        s.getOutputStream().write(hello())
        val records = s.getInputStream().read()
        if (records < 0) throw IOException("closed")
        s.getOutputStream().write(42)
        listOf(records, s.getInputStream().read())
    }

    /** With an app's own way, and with a rule about names to look for, the first message is read in two places. */
    private fun through(tlsPort: Int, act: (DnsFront) -> Unit) {
        for (app in listOf(AppRoutes.DIRECT, DnsFront.GUARDED)) for (ads in listOf(false, true)) {
            vault().value = splitting.copy(ads = AdSettings(on = ads))
            SplitHello.forget()
            val front = DnsFront(0, dnsHere = true, tlsPort = tlsPort) { DnsFront.Route(0, app = app) }.start()
            try {
                act(front)
            } finally {
                front.close()
            }
        }
    }

    @Test
    fun opensASiteThatIsCutOffForItsName() = Censored().use { c ->
        through(c.port) { front ->
            c.opened.set(0)
            assertEquals(listOf(2, 42), visit(front, c.port))
            assertEquals(2, c.opened.get())
            // From then on without a try that is known to fail.
            assertEquals(listOf(2, 42), visit(front, c.port))
            assertEquals(3, c.opened.get())
        }
    }

    @Test
    fun opensASiteThatNeverAnswers() = Censored(cuts = false).use { c ->
        val front = DnsFront(0, dnsHere = true, tlsPort = c.port) { DnsFront.Route(0, app = AppRoutes.DIRECT) }.start()
        try {
            assertEquals(listOf(2, 42), visit(front, c.port))
        } finally {
            front.close()
        }
    }

    @Test
    fun leavesABlockedSiteBlockedWhenItIsOff() = Censored().use { c ->
        vault().value = splitting.copy(dns = splitting.dns.copy(split = false))
        val front = DnsFront(0, dnsHere = true, tlsPort = c.port) { DnsFront.Route(0, app = AppRoutes.DIRECT) }.start()
        try {
            assertTrue(runCatching { visit(front, c.port) }.isFailure)
            assertEquals(1, c.opened.get())
        } finally {
            front.close()
        }
    }

    @Test
    fun aSiteThatAnswersIsLeftAsItIs() = Censored().use { c ->
        val front = DnsFront(0, dnsHere = true, tlsPort = c.port) { DnsFront.Route(0, app = AppRoutes.DIRECT) }.start()
        try {
            Socks5Client.connect(front.port, "127.0.0.1", c.port, 15_000).use { s ->
                val other = hello().also { h -> TlsHello.nameAt(h)!!.forEach { h[it] = 'a'.code.toByte() } }
                s.getOutputStream().write(other)
                assertEquals(1, s.getInputStream().read())
                s.getOutputStream().write(7)
                assertEquals(7, s.getInputStream().read())
            }
            assertEquals(1, c.opened.get())
        } finally {
            front.close()
        }
    }

    @Test
    fun listsTheLatestNamesOnceForEachTimeAnAppAsks() {
        NameLog.add("a.example", by = "x", ms = 30, now = 1_000)
        NameLog.add("ads.example", blocked = true, now = 1_100)
        NameLog.add("A.example.", by = NameLog.CACHE, now = 2_000)
        NameLog.add("a.example", by = NameLog.CACHE, now = 60_000)
        val l = NameLog.latest()
        assertEquals(listOf("a.example", "a.example", "ads.example"), l.map { it.name })
        assertEquals(listOf(1, 2, 1), l.map { it.times })
        assertEquals("x" to 30, l[1].by to l[1].ms)
        assertTrue(l[2].blocked)
        repeat(1_000) { NameLog.add("n$it.example") }
        assertEquals(500, NameLog.latest().size)
        assertEquals("n999.example", NameLog.latest().first().name)
    }
}

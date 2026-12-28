package app.tunely.vpn

import app.tunely.Background
import app.tunely.Host
import app.tunely.data.LogBus
import app.tunely.data.Store
import app.tunely.data.Vault
import app.tunely.service.TunnelHub
import app.tunely.service.TunnelStatus
import app.tunely.ssh.Socks5
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.SequenceInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.CountDownLatch

/**
 * A proxy on 127.0.0.1:[port] for other programs on this device, for SOCKS5 and HTTP: the first byte tells
 * which. It leads to the connection's own proxy, whose port [upstream] gives, or 0 while there is none.
 * Nothing goes around that: without it, a program gets no answer.
 *
 * What a program sends to 127.0.0.1 never passes the firewall, so [allows] has to say who may come in.
 */
class ProxyDoor(
    port: Int,
    private val upstream: () -> Int,
    private val allows: (Socket) -> Boolean = { true },
    /** For other devices, at this address of ours: they get to the internet and not to what only this device or the server itself can reach. */
    private val shared: InetAddress? = null,
    /** The id of the connection that it leads to now, for [ProxyUse]. */
    private val way: () -> String? = { null },
) {
    private val server = ServerSocket()

    init {
        try {
            server.reuseAddress = true
            server.bind(InetSocketAddress(shared ?: Socks5Client.LOCALHOST, port), 128)
        } catch (e: IOException) {
            server.close()
            throw e
        }
    }

    val port: Int get() = server.localPort

    fun start(): ProxyDoor {
        Background.serve(server, "proxy-$port", handle = ::handle)
        return this
    }

    fun close() {
        runCatching { server.close() }
    }

    private fun handle(client: Socket) {
        try {
            client.tcpNoDelay = true
            client.soTimeout = GREETING_MS
            val up = upstream()
            if (up == 0 || !allows(client)) return client.close()
            val first = client.getInputStream().read()
            when {
                first < 0 -> client.close()
                first == 5 -> if (shared == null) socks(client, up) else sharedSocks(client, up)
                else -> http(client, first, up)
            }
        } catch (_: Throwable) {
            runCatching { client.close() }
        }
    }

    /** The proxy behind this one speaks the same, also for UDP, which it takes at a port of its own. */
    private fun socks(client: Socket, up: Int) {
        val s = Socket()
        try {
            s.connect(InetSocketAddress(Socks5Client.LOCALHOST, up), CONNECT_MS)
            s.getOutputStream().write(5)
        } catch (e: IOException) {
            s.close()
            throw e
        }
        // The proxy behind does the talking, so where it goes is seen only on the way.
        val peek = SocksPeek()
        var visit: ProxyUse.Visit? = null
        join(client, s, { visit }) { b, n -> if (visit == null) peek.more(b, n)?.let { visit = ProxyUse.visit(user(client), it, way = way()) } else visit?.sent(n) }
    }

    /** Only connections. UDP would need a port of its own, which the proxy behind opens for this device alone. */
    private fun sharedSocks(client: Socket, up: Int) {
        val out = client.getOutputStream()
        val req = Socks5.handshake(SequenceInputStream(ByteArrayInputStream(byteArrayOf(5)), client.getInputStream()), out) ?: return client.close()
        if (isHere(req.host)) {
            Socks5.reply(out, 2)
            return client.close()
        }
        val s = try {
            Socks5Client.connect(up, req.host, req.port, CONNECT_MS)
        } catch (_: IOException) {
            Socks5.reply(out, 5)
            return client.close()
        }
        s.tcpNoDelay = true
        Socks5.replySuccess(out)
        join(client, s, req.host)
    }

    private fun http(client: Socket, first: Int, up: Int) {
        val out = client.getOutputStream()
        val head = readHead(client.getInputStream(), first)
        val ask = head?.let(HttpAsk::parse)
        if (ask == null) {
            out.write(answer("400 Bad Request"))
            return client.close()
        }
        if (shared != null && isHere(ask.host)) {
            out.write(answer("403 Forbidden"))
            return client.close()
        }
        ask.agent?.let { ProxyUse.heard(user(client), it) }
        val s = try {
            Socks5Client.connect(up, ask.host, ask.port, CONNECT_MS)
        } catch (_: IOException) {
            out.write(answer("502 Bad Gateway"))
            return client.close()
        }
        s.tcpNoDelay = true
        if (ask.forward == null) out.write("HTTP/1.1 200 Connection established\r\n\r\n".toByteArray())
        else s.getOutputStream().write(ask.forward.toByteArray(Charsets.ISO_8859_1))
        join(client, s, ask.host, ask.forward?.length ?: 0)
    }

    /** Whose connection it is, for [ProxyUse]. */
    private fun user(client: Socket): String = if (shared == null) ProxyUse.HERE else client.inetAddress.hostAddress ?: "?"

    /** [site] has answered, and got [sent] bytes already. */
    private fun join(client: Socket, s: Socket, site: String, sent: Int = 0) {
        val visit = ProxyUse.visit(user(client), site, way = way())
        visit.sent(sent)
        try {
            join(client, s, { visit }) { _, n -> visit.sent(n) }
        } catch (e: Throwable) {
            visit.cancel()
            throw e
        }
    }

    /** [visit] is asked for as things pass: for some it is not known before. */
    private fun join(client: Socket, s: Socket, visit: () -> ProxyUse.Visit?, onSent: (ByteArray, Int) -> Unit) {
        client.soTimeout = 0
        s.soTimeout = 0
        val sentAll = CountDownLatch(1)
        try {
            Background.start("proxy-back") {
                Socks5.pump(s.getInputStream(), client.getOutputStream()) { _, n -> visit()?.received(n) }
                runCatching { client.shutdownOutput() }
                runCatching { s.close(); client.close() }
                // With both closed, the other direction ends at once.
                sentAll.await()
                visit()?.sideDone()
            }
        } catch (e: Throwable) {
            s.close()
            throw e
        }
        try {
            Socks5.pump(client.getInputStream(), s.getOutputStream(), onSent)
        } finally {
            runCatching { s.shutdownOutput() }
            visit()?.sideDone()
            sentAll.countDown()
        }
    }

    internal companion object {
        /** A name or an address by which a machine calls itself. */
        fun isHere(host: String): Boolean {
            val h = host.lowercase().trimEnd('.')
            if (h == "localhost" || h.endsWith(".localhost")) return true
            // Only what is an address already: names are the server's to look up. "127.1" and "2130706433" are addresses too.
            if (':' !in h) {
                if (!NUMBERS.matches(h)) return false
                if (!Socks5Client.isIpLiteral(h)) return true
            }
            return runCatching { InetAddress.getByName(h) }.getOrNull().let { it == null || it.isLoopbackAddress || it.isAnyLocalAddress }
        }

        private val NUMBERS = Regex("""(0x[0-9a-f]+|\d+)(\.(0x[0-9a-f]+|\d+)){0,3}""")
        const val GREETING_MS = 30_000
        const val CONNECT_MS = 20_000
        const val MAX_HEAD = 64 * 1024

        fun answer(what: String) = "HTTP/1.1 $what\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()

        /** Up to the empty line and not a byte further: what follows belongs to the site. Null if there is none. */
        fun readHead(input: InputStream, first: Int): String? {
            val head = ByteArrayOutputStream()
            head.write(first)
            var ends = 0
            while (head.size() < MAX_HEAD) {
                val b = input.read()
                if (b < 0) return null
                head.write(b)
                if (b == '\n'.code) { if (++ends == 2) return head.toString("ISO-8859-1") } else if (b != '\r'.code) ends = 0
            }
            return null
        }
    }
}

/** What a program asks of an HTTP proxy: a tunnel to [host], or with [forward] one page, whose request goes on as that says. */
internal class HttpAsk(val host: String, val port: Int, val forward: String?, /** What the program calls itself. */ val agent: String? = null) {
    companion object {
        fun parse(head: String): HttpAsk? {
            val lines = head.split("\r\n", "\n")
            val (method, target, version) = lines[0].split(' ').takeIf { it.size == 3 } ?: return null
            if (!version.startsWith("HTTP/")) return null
            val agent = lines.firstOrNull { it.startsWith("User-Agent:", ignoreCase = true) }?.substringAfter(':')?.trim()
            if (method == "CONNECT") {
                val port = target.substringAfterLast(':').toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
                val host = bare(target.substringBeforeLast(':', ""))
                return if (host == null) null else HttpAsk(host, port, null, agent)
            }
            val url = runCatching { URI(target) }.getOrNull()
            if (url?.scheme?.lowercase() != "http") return null
            val host = bare(url.host ?: return null) ?: return null
            val path = target.substringAfter("://").let { rest -> rest.indexOfAny(charArrayOf('/', '?')).let { if (it < 0) "/" else rest.substring(it) } }
            val headers = lines.drop(1).takeWhile { it.isNotEmpty() }.filter { it.substringBefore(':').trim().lowercase() !in OURS }
            // The next page may be another site's, so each one takes a connection of its own.
            val forward = listOf("$method ${if (path.startsWith('/')) path else "/$path"} $version") + headers + "Connection: close"
            return HttpAsk(host, if (url.port > 0) url.port else 80, forward.joinToString("\r\n", postfix = "\r\n\r\n"), agent)
        }

        /** An IPv6 address comes in brackets. SOCKS5 takes names of up to 255 letters. */
        private fun bare(host: String): String? = host.removeSurrounding("[", "]").takeIf { it.length in 1..255 && it.all { c -> c.code in 33..126 } }

        /** Between a program and its proxy, and no business of the site. */
        private val OURS = setOf("connection", "proxy-connection", "proxy-authorization", "keep-alive")
    }
}

/**
 * The [ProxyDoor]s that are open: at the port of each running connection that has one of its own, and at the
 * shared ones ([Vault.proxyPorts]) for the connection of the VPN, if that has none. A connection that goes on
 * after a break, or another one in its place, changes nothing for the programs that use them.
 */
object ProxyDoors {
    /** Ports that could not be opened, because another program has them. */
    private val _taken = MutableStateFlow<Set<Int>>(emptySet())
    val taken: StateFlow<Set<Int>> = _taken

    private val doors = HashMap<Int, ProxyDoor>()

    /** Whose connection is behind each port. */
    @Volatile private var leads: Map<Int, String> = emptyMap()

    /** Which connection each port is for, by its id, with [running] the ids of those that run. */
    fun wanted(v: Vault, running: Set<String>): Map<Int, String> {
        val map = LinkedHashMap<Int, String>()
        val top = v.chain.lastOrNull()?.id?.takeIf { it in running }
        // The VPN's connection first: two that want the same port can't both have it.
        for (id in listOfNotNull(top) + (running - setOfNotNull(top)).sorted()) {
            val own = v.profiles.firstOrNull { it.id == id }?.proxyPort ?: 0
            if (own in 1..65535) map.putIfAbsent(own, id)
        }
        if (top != null && top !in map.values) listOf(v.proxyPorts.socks, v.proxyPorts.http).forEach { if (it in 1..65535) map.putIfAbsent(it, top) }
        return map
    }

    /** The ports that lead to the connection [id] while it runs. */
    fun of(v: Vault, id: String): List<Int> = wanted(v, setOf(id)).filterValues { it == id }.keys.toList()

    private val watching = Mutex()

    /** The [ports] as somebody would type them, "127.0.0.1:1080 or :8080", or nothing for none. */
    fun address(ports: List<Int>): String = if (ports.isEmpty()) "" else ports.joinToString(" or ", "127.0.0.1") { ":$it" }

    /** Keeps them as they should be, until it is cancelled. Whoever comes next waits until those before are closed. */
    suspend fun watch(): Unit = watching.withLock {
        try {
            combine(Store.vault, TunnelHub.status) { v, st -> wanted(v, running(st)) }.distinctUntilChanged().collectLatest { want ->
                sync(want)
                // Whoever has a port may let go of it.
                while (_taken.value.isNotEmpty()) {
                    delay(AGAIN_MS)
                    sync(want)
                }
            }
        } finally {
            sync(emptyMap())
            ProxyUse.collect()
            ProxyUse.save()
        }
    }

    // The second run of a connection, over another network, is not for other programs.
    private fun running(st: Map<String, TunnelStatus>): Set<String> = st.filter { (id, s) -> s.proxyPort > 0 && '@' !in id }.keys

    @Synchronized
    private fun sync(want: Map<Int, String>) {
        leads = want
        (doors.keys - want.keys).forEach { doors.remove(it)?.close() }
        val taken = HashSet<Int>()
        for ((port, id) in want) if (port !in doors) try {
            doors[port] = ProxyDoor(port, { leads[port]?.let(TunnelHub::get)?.proxyPort ?: 0 }, Host.current::allowsProxy, way = { leads[port] }).start()
        } catch (e: IOException) {
            taken += port
            if (port !in _taken.value) LogBus.w(Store.profile(id), "The proxy at port $port can't be opened: another program has that port, or it may not be used (${e.message})")
        }
        _taken.value = taken
    }

    private const val AGAIN_MS = 15_000L
}

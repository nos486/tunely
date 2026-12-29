package app.tunely.fortinet

import app.tunely.ppp.Ppp
import app.tunely.tunnel.Dialer
import app.tunely.tunnel.PacketClient
import app.tunely.tunnel.PacketPipe
import app.tunely.tunnel.ServerTrust
import app.tunely.tunnel.TunnelAddress
import app.tunely.tunnel.VpnConfigException
import app.tunely.tunnel.getShort
import app.tunely.tunnel.httpLine
import app.tunely.tunnel.putShort
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread

/**
 * A client for the SSL VPN of FortiGate, the one that FortiClient has: the sign-in is a web form over
 * HTTPS, and then a TLS connection carries PPP. The second channel over UDP (DTLS) isn't used, so it
 * works over anything that carries TCP.
 */
class FortiSslClient(
    private val host: String,
    private val port: Int,
    private val username: String,
    private val password: String,
    /** The part of the server to sign in to, or empty for its main one. */
    private val realm: String,
    /** The certificate the user accepted, or empty. */
    private val pin: String,
    private val dialer: Dialer,
    /** Where the pass for a session is kept between connections, or null to always sign in. */
    private val sessionKey: String? = null,
    /** Asks the user, such as for a one-time code, and waits. Null if there is nobody to ask, or they cancelled. */
    private val ask: ((title: String, hint: String) -> String?)? = null,
    private val log: (String) -> Unit = {},
) : PacketClient {
    private class Session(val cookie: String, val settings: FortiSettings)

    @Volatile private var closed = false
    @Volatile private var socket: SSLSocket? = null
    @Volatile private var pipe: PacketPipe? = null
    private lateinit var input: DataInputStream
    private lateinit var output: OutputStream
    private val threads = mutableListOf<Thread>()
    private var session: Session? = null

    /** Guards [ppp] and [failure]. */
    private val lock = Object()
    private val sending = Any()
    @Volatile private var failure: Exception? = null

    // The sign-in was before, on the web form, so PPP has none.
    private val ppp = Ppp("", "", MRU, ::sendFrame, log = log)

    override fun connect(): TunnelAddress {
        // A pass from before spares a second sign-in, and with it another one-time code. It is good for one try:
        // servers differ in whether they really take it.
        val saved = sessionKey?.let { sessions.remove(it) }
        if (saved != null) {
            session = saved
            open()
            if (openTunnel(saved.cookie)) {
                try {
                    return address(saved, RETURN_MS)
                } catch (e: IOException) {
                    throw IOException("The server didn't take the session from before. Signing in again", e)
                }
            }
            log("The session has ended. Signing in again")
        }
        open()
        val cookie = signIn()
        val new = Session(cookie, settings(cookie))
        session = new
        // The tunnel gets a connection of its own, as with FortiClient.
        open()
        if (!openTunnel(cookie)) throw IOException("The server refused the tunnel right after the sign-in")
        return address(new, CONNECT_MS)
    }

    private fun open() {
        runCatching { socket?.close() }
        if (closed) throw IOException("Closed")
        val s = ServerTrust.secure(dialer.tcp(host, port, TIMEOUT_MS), host, port, pin, TIMEOUT_MS)
        socket = s
        if (closed) s.close()
        s.soTimeout = TIMEOUT_MS
        input = DataInputStream(s.inputStream.buffered(1 shl 16))
        output = s.outputStream
    }

    // ---- HTTP ----

    private class Answer(val code: Int, val headers: List<Pair<String, String>>, val body: String) {
        fun first(name: String) = headers.firstOrNull { it.first.equals(name, true) }?.second
        val cookie: String
            get() = headers.filter { it.first.equals("Set-Cookie", true) && it.second.startsWith("$COOKIE=") }
                .map { it.second.substringAfter('=').substringBefore(';').trim() }.lastOrNull().orEmpty()
    }

    private fun request(method: String, path: String, cookie: String, body: String? = null) {
        val name = (if (':' in host) "[$host]" else host) + if (port == 443) "" else ":$port"
        val lines = mutableListOf("$method $path HTTP/1.1", "Host: $name", "User-Agent: $AGENT", "Accept: */*", "Accept-Encoding: identity", "Cache-Control: no-store, no-cache, must-revalidate")
        if (cookie.isNotEmpty()) lines += "Cookie: $COOKIE=$cookie"
        val bytes = body?.toByteArray()
        if (bytes != null) lines += listOf("Content-Type: application/x-www-form-urlencoded", "Content-Length: ${bytes.size}")
        output.write((lines.joinToString("\r\n") + "\r\n\r\n").toByteArray() + (bytes ?: ByteArray(0)))
        output.flush()
    }

    private fun answer(): Answer {
        val first = input.httpLine().split(' ', limit = 3)
        val code = first.getOrNull(1)?.toIntOrNull()
        if (!first[0].startsWith("HTTP/") || code == null) throw IOException("This doesn't look like a FortiGate")
        val headers = mutableListOf<Pair<String, String>>()
        while (true) {
            val l = input.httpLine()
            if (l.isEmpty()) break
            headers += l.substringBefore(':').trim() to l.substringAfter(':', "").trim()
            if (headers.size > 200) throw IOException("The server's answer is too long")
        }
        val a = Answer(code, headers, "")
        val length = a.first("Content-Length")?.toIntOrNull()
        val body = when {
            a.first("Transfer-Encoding")?.contains("chunked", true) == true -> chunks()
            length != null -> if (length in 0..MAX_BODY) ByteArray(length).also(input::readFully) else throw IOException("The server's answer is too long")
            else -> rest()
        }
        if (length == null && a.first("Transfer-Encoding") == null || a.first("Connection").equals("close", true)) runCatching { socket?.close() }
        return Answer(code, headers, body.decodeToString())
    }

    private fun chunks(): ByteArray {
        var all = ByteArray(0)
        while (true) {
            val n = input.httpLine().substringBefore(';').trim().toIntOrNull(16) ?: throw IOException("The server's answer is damaged")
            if (n < 0 || n > MAX_BODY - all.size) throw IOException("The server's answer is too long")
            all += ByteArray(n).also(input::readFully)
            input.httpLine()
            if (n == 0) return all
        }
    }

    /** A body that ends with the connection. */
    private fun rest(): ByteArray {
        val all = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n < 0) return all.toByteArray()
            all.write(buf, 0, n)
            if (all.size() > MAX_BODY) throw IOException("The server's answer is too long")
        }
    }

    /** Asks and gets the answer, on a new connection if the server has closed this one. */
    private fun fetch(method: String, path: String, cookie: String = "", body: String? = null): Answer {
        if (socket?.isClosed != false) open()
        request(method, path, cookie, body)
        return answer()
    }

    // ---- The sign-in ----

    /** Fills in forms until the server is satisfied. Returns the pass for the session. */
    private fun signIn(): String {
        if (username.isEmpty()) throw VpnConfigException("This server needs a username and password")
        val secret = password.ifEmpty { question("Password", "") }
        var body = form(listOf("username" to username, "credential" to secret, "realm" to realm, "ajax" to "1", "just_logged_in" to "1"))
        var codes = 0
        repeat(MAX_FORMS) {
            val a = fetch("POST", "/remote/logincheck", body = body)
            a.cookie.takeIf { it.isNotEmpty() }?.let {
                log("Signed in")
                return it
            }
            if (a.code == 404) throw VpnConfigException("There is no SSL VPN at this address. The server may use IPsec instead")
            if (a.code in 300..399 && "login" !in a.first("Location").orEmpty()) {
                throw VpnConfigException("The server sends you to ${a.first("Location").orEmpty().take(200)}. Enter that as the server's address")
            }
            if (a.code >= 500) throw IOException("The server answered ${a.code}")
            when (val r = FortiReply.read(a.code, a.body, username, realm)) {
                is FortiReply.Refused -> throw VpnConfigException(
                    (if (codes > 0) "Login failed: the server didn't accept the code" else "Login failed: check the username and password" + if (realm.isEmpty()) "" else ", and the realm") +
                        r.why.ifEmpty { null }?.let { " ($it)" }.orEmpty(),
                )
                is FortiReply.Asks -> {
                    codes++
                    val hint = listOf(r.message, if (r.push) "Or type \"push\" to approve it in the FortiToken app" else "").filter { it.isNotEmpty() }.joinToString("\n")
                    val given = question("One-time code", hint)
                    val push = r.push && (given.isBlank() || given.trim().equals("push", true))
                    body = r.answer(if (push) null else given.trim())
                    // The user may have taken long, and the server waits for an approval before it answers.
                    open()
                    if (push) socket?.soTimeout = PUSH_MS
                }
            }
        }
        throw IOException("The sign-in never came to an end")
    }

    private fun question(title: String, hint: String): String {
        val asker = ask ?: throw VpnConfigException("The server asks for \"$title\" when signing in, so it can only be connected, not tested")
        log("The server asks for \"$title\"")
        return asker(title, hint) ?: throw VpnConfigException("The sign-in was cancelled")
    }

    private fun settings(cookie: String): FortiSettings {
        val a = fetch("GET", "/remote/fortisslvpn_xml", cookie)
        if (a.code != 200) {
            throw if (a.code in listOf(301, 302, 303, 307, 401, 403)) VpnConfigException("The server let you in, but gives this user no tunnel. It may only allow the web portal, or check devices with FortiClient first")
            else IOException("The server answered ${a.code}")
        }
        val s = FortiSettings.parse(a.body) ?: throw VpnConfigException("The server let you in, but offers no tunnel")
        if (s.only.isNotEmpty()) log("The server only carries traffic to ${s.only.take(20).joinToString(", ")}${if (s.only.size > 20) " and ${s.only.size - 20} more" else ""}. Use rules to send only that through it")
        return s
    }

    // ---- The tunnel ----

    /** Turns the connection into the tunnel. False if the server doesn't know [cookie] any more. */
    private fun openTunnel(cookie: String): Boolean {
        request("GET", "/remote/sslvpn-tunnel", cookie)
        synchronized(lock) { ppp.start(now()) }
        // Only a refusal is answered as HTTP. Otherwise PPP begins at once.
        input.mark(8)
        val head = ByteArray(5)
        input.readFully(head)
        input.reset()
        if (head.decodeToString() != "HTTP/") return true
        val a = answer()
        if (a.code >= 500) throw IOException("The server answered ${a.code}")
        return false
    }

    private fun address(s: Session, timeoutMs: Long): TunnelAddress {
        socket!!.soTimeout = 0
        launch("receive") { receive() }
        launch("watch") { watch() }
        val until = now() + timeoutMs
        synchronized(lock) {
            while (true) {
                failure?.let { throw it }
                ppp.address?.let {
                    if (sessionKey != null && s.settings.canReturn) sessions[sessionKey] = s
                    return it.copy(dns = s.settings.dns.ifEmpty { it.dns }, nets = it.nets + s.settings.only)
                }
                if (closed) throw IOException("Closed")
                val left = until - now()
                if (left <= 0) throw IOException("The server took too long to answer")
                lock.wait(left)
            }
        }
    }

    private fun head(b: ByteArray, at: Int, length: Int) {
        b.putShort(at, length + HEAD)
        b.putShort(at + 2, MAGIC)
        b.putShort(at + 4, length)
    }

    private fun write(b: ByteArray, length: Int) = synchronized(sending) { output.write(b, 0, length) }

    private fun sendFrame(f: ByteArray) {
        val b = ByteArray(HEAD + f.size)
        head(b, 0, f.size)
        f.copyInto(b, HEAD)
        write(b, b.size)
    }

    private fun receive() {
        val head = ByteArray(HEAD)
        val buf = ByteArray(1 shl 16)
        while (!closed) {
            input.readFully(head)
            val n = head.getShort(4)
            if (head.getShort(2) != MAGIC || head.getShort(0) != n + HEAD) throw IOException("The server sent something that isn't FortiGate's SSL VPN")
            input.readFully(buf, 0, n)
            val ip: Int
            synchronized(lock) {
                ip = ppp.receive(buf, 0, n, now())
                if (ip < 0) {
                    ppp.failure?.let { fail(it) }
                    if (ppp.address != null) lock.notifyAll()
                }
            }
            failure?.let { throw it }
            if (ip >= 0) pipe?.write(buf, ip, n - ip)
        }
    }

    private fun watch() {
        while (!closed && failure == null) {
            synchronized(lock) {
                lock.wait(if (pipe == null) 500 else 2000)
                if (closed) return
                ppp.tick(now())
                ppp.failure?.let { fail(it) }
            }
        }
        // Ends the wait of the thread that reads.
        if (failure != null) runCatching { socket?.close() }
    }

    override fun start(pipe: PacketPipe) {
        this.pipe = pipe
        launch("send") {
            val at = HEAD + Ppp.HEAD
            val buf = ByteArray(at + 2048)
            Ppp.ipHeader(buf, HEAD)
            while (!closed) {
                val n = pipe.read(buf, at, PacketPipe.LONG_MS)
                if (n < 0) return@launch
                if (n == 0) continue
                head(buf, 0, Ppp.HEAD + n)
                write(buf, at + n)
            }
        }
    }

    private fun fail(e: Exception) {
        if (failure == null) failure = e
        lock.notifyAll()
    }

    private fun launch(name: String, body: () -> Unit) {
        synchronized(threads) {
            if (closed) return
            threads += thread(isDaemon = true, name = "fortinet-$name") {
                try {
                    body()
                } catch (e: Exception) {
                    if (!closed) synchronized(lock) {
                        fail(if (e is java.io.EOFException || e is java.net.SocketException || e is javax.net.ssl.SSLException) IOException("The server closed the connection", e) else e)
                    }
                }
            }
        }
    }

    override fun isAlive(): Boolean = !closed && failure == null
    override val problem: String? get() = failure?.message
    override val ended: Boolean get() = failure is VpnConfigException

    override fun close() {
        val first = !closed
        closed = true
        runCatching { socket?.close() }
        synchronized(lock) { lock.notifyAll() }
        val all = synchronized(threads) { threads.toList() }
        all.forEach { if (it !== Thread.currentThread()) runCatching { it.join(3000) } }
        val s = session ?: return
        if (first && (sessionKey == null || sessions[sessionKey] !== s)) logOut(s.cookie)
    }

    /** A session that can't be taken up again would only stand in the way of the next one, as some servers allow one per user. */
    private fun logOut(cookie: String) {
        thread(isDaemon = true, name = "fortinet-bye") {
            runCatching {
                ServerTrust.secure(dialer.tcp(host, port, BYE_MS), host, port, pin, BYE_MS).use { s ->
                    s.soTimeout = BYE_MS
                    output = s.outputStream
                    request("GET", "/remote/logout", cookie)
                    s.inputStream.read()
                }
            }
        }.join(BYE_WAIT_MS)
    }

    private companion object {
        /** Only in memory: they are as good as a password for as long as they last. */
        val sessions = ConcurrentHashMap<String, Session>()

        const val COOKIE = "SVPNCOOKIE"
        const val AGENT = "Mozilla/5.0 SV1"
        const val TIMEOUT_MS = 20_000
        const val PUSH_MS = 120_000
        const val CONNECT_MS = 45_000L
        const val RETURN_MS = 12_000L
        const val BYE_MS = 3_000
        const val BYE_WAIT_MS = 700L
        const val MAX_BODY = 1 shl 20
        const val MAX_FORMS = 6
        const val MRU = 1354
        const val HEAD = 6
        const val MAGIC = 0x5050

        fun now(): Long = System.nanoTime() / 1_000_000
    }
}

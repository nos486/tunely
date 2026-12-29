package app.tunely.mac

import app.tunely.data.LogBus
import app.tunely.vpn.VpnConfig
import app.tunely.xray.freePort
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Sends the traffic of every program on this PC to the proxy on 127.0.0.1:[port].
 *
 * That takes a tunnel interface, and to make one takes an administrator. [Helper] is the only part that
 * runs as one: the system asks the user the first time, and it stays until Tunely ends. It connects to
 * a port that Tunely has open for it on 127.0.0.1, and shows the word it was started with.
 */
class Vpn(
    @Suppress("unused") private val files: File,
    @Suppress("unused") private val program: File,
    /** Starts a command as an administrator. What it gives says how that ended, and null while it runs. */
    private val admin: (List<String>) -> () -> Finished? = ::asAdministrator,
) {
    /** What goes into the tunnel. */
    enum class Range {
        /** All but the local network. */
        INTERNET,
        /** Private addresses too, except the network the PC is on: they may be a company's. */
        COMPANY,
        ALL,
        /** Nothing: the tunnel is only there. */
        NOTHING,
    }

    class Cancelled : IOException("The VPN ${Os.NEEDS}. Connect again to be asked, or choose the proxy in Settings")

    val port = freePort()
    private var number = 0
    @Volatile private var line: Line? = null

    /** The helper, as long as it is there. */
    private inner class Line(private val socket: Socket) {
        private val out = socket.getOutputStream()
        private val answers = Object()
        /** Its last answer: a number, a word, and what follows it. Null when it has ended. */
        @Volatile var answer: List<String>? = listOf("0", "down")
        @Volatile var counts: Counts? = null
        /** Those that wait to hear whether a [hop] is there, by its number. */
        val hops = ConcurrentHashMap<Int, CompletableFuture<Boolean>>()

        init {
            socket.soTimeout = 0
            thread(isDaemon = true, name = "vpn-helper") {
                runCatching {
                    socket.getInputStream().bufferedReader().forEachLine { l ->
                        when {
                            l.startsWith("status ") -> synchronized(answers) {
                                answer = l.removePrefix("status ").split(' ', limit = 3)
                                answers.notifyAll()
                            }
                            l.startsWith("count ") -> counts?.say(l.removePrefix("count "))
                            l.startsWith("hop ") -> l.split(' ').let { hops.remove(it[1].toIntOrNull())?.complete(it[2] == "yes") }
                            l == "counted" -> counts?.end()
                            l.startsWith("log ") -> LogBus.i(null, l.removePrefix("log "))
                        }
                    }
                }
                synchronized(answers) {
                    answer = null
                    answers.notifyAll()
                }
                counts?.end()
                hops.values.forEach { it.complete(false) }
            }
        }

        @Synchronized
        fun say(text: String) {
            out.write("$text\n".toByteArray())
            out.flush()
        }

        fun waitFor(n: Int, sec: Int): List<String>? = synchronized(answers) {
            val end = System.nanoTime() + sec * 1_000_000_000L
            while (answer != null && answer?.firstOrNull() != "$n") {
                val left = (end - System.nanoTime()) / 1_000_000
                if (left <= 0) return null
                answers.wait(left)
            }
            answer
        }

        fun close() = runCatching { socket.close() }
    }

    /** Why there is no tunnel, or null while there is one. */
    val problem: String?
        get() {
            val a = line?.answer ?: return "The VPN's helper has ended"
            return if (a.getOrNull(1) == "up") null else a.getOrElse(2) { "The VPN is off" }
        }

    /**
     * Makes the tunnel, or a new one. [names]: programs get stand-in addresses, and the proxy the
     * names; otherwise the proxy gets the questions for DNS. [beside] is only for Keyhan, which is not here.
     * What the programs in [apps] send comes to the proxy with a login, whose name is their key there. With
     * [card], all others go straight out over that network card, and only their questions for DNS come here.
     * [nets] come into the tunnel whatever [range] says, also when the computer is on a network with the same addresses.
     */
    @Synchronized
    fun up(names: Boolean, range: Range, @Suppress("unused") beside: List<String> = emptyList(), apps: Map<Int, List<String>> = emptyMap(), card: String? = null, nets: List<String> = emptyList()) {
        if (line?.answer == null) {
            install()
            sayGates()
        }
        val a = tell("up", listOf(if (names) "names" else "servers", range.name) + words(apps) + listOfNotNull(card?.let { "card=" + encode(it) }) + nets.map { "net=$it" })
        if (a.getOrNull(1) != "up") throw IOException("The VPN did not start: ${a.getOrElse(2) { "no reason given" }}")
        current = this
    }

    private var gates: List<Gate> = emptyList()

    /** The helper makes these from now on, and no others. It has them as soon as it is there. */
    @Synchronized
    fun gates(all: List<Gate>) {
        gates = all
        if (line?.answer != null) sayGates()
    }

    /** Windows knows no rules about routes, so there each address gets one; see [Hops]. */
    val relay: ((Gate) -> Relay)? = if (!Os.windows) null else { gate -> Hops(gate) { add, ip -> hop(add, ip, gate) }.relay() }

    private val hopNumber = AtomicInteger()

    /** Makes the route to [ip] by [gate], or takes it away. False if that didn't work. */
    private fun hop(add: Boolean, ip: String, gate: Gate): Boolean {
        val l = line ?: return false
        val n = hopNumber.incrementAndGet()
        val answer = CompletableFuture<Boolean>()
        l.hops[n] = answer
        return try {
            l.say("hop $n ${if (add) "add" else "del"} $ip ${gate.gateway} ${encode(gate.card.name)}")
            answer.get(HOP_SEC, TimeUnit.SECONDS)
        } catch (_: Exception) {
            false
        } finally {
            l.hops -= n
        }
    }

    private fun sayGates() {
        line?.say((listOf("gates") + gates.map { g -> "gate=${g.port}:${g.card.address}/${g.card.prefix}:${g.gateway}:${g.card.dns.joinToString(",")}:" + encode(g.card.name) }).joinToString(" "))
    }

    @Synchronized
    fun down() {
        if (line?.answer != null) tell("down")
    }

    /** Ends the helper too. */
    @Synchronized
    fun close() {
        val l = line ?: return
        runCatching { l.say("quit") }
        // It says goodbye by ending, once all is as it was.
        l.waitFor(-1, QUIT_SEC)
        l.close()
        line = null
        if (current === this) current = null
    }

    private fun tell(word: String, more: List<String> = emptyList()): List<String> {
        val n = ++number
        val l = line ?: throw IOException("The VPN's helper has ended")
        l.say((listOf(word, "$n") + more).joinToString(" "))
        return l.waitFor(n, ANSWER_SEC) ?: throw IOException(if (l.answer == null) "The VPN's helper has ended" else "The VPN's helper does not answer")
    }

    private fun install() {
        line?.close()
        line = null
        val word = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).use { server ->
            val ended = admin(Helper.command() + listOf(Helper.ARGUMENT, "${server.localPort}", word, "$port"))
            server.soTimeout = 300
            val end = System.nanoTime() + ASK_SEC * 1_000_000_000L
            while (System.nanoTime() < end) {
                val s = try {
                    server.accept()
                } catch (_: SocketTimeoutException) {
                    val r = ended() ?: continue
                    if (r.code == REFUSED) throw Cancelled()
                    throw IOException("The VPN's helper did not start: ${r.output.take(300).ifEmpty { "it ended with ${r.code}" }}")
                }
                s.soTimeout = 5_000
                val said = runCatching { s.getInputStream().readNBytes(word.length + 1).decodeToString().trim() }.getOrNull()
                if (said == word) {
                    number = 0
                    line = Line(s)
                    return
                }
                s.close()
            }
        }
        throw Cancelled()
    }

    /** What [Helper] counts, as if its program ran here. */
    private fun count(seconds: Int): Process {
        val l = line?.takeIf { it.answer != null } ?: throw IOException("the VPN's helper has ended")
        val c = Counts { runCatching { l.say("count 0") } }
        l.counts?.end()
        l.counts = c
        l.say("count $seconds")
        return c
    }

    private class Counts(private val stop: () -> Unit) : Process() {
        private val from = PipedInputStream(1 shl 16)
        private val to = PipedOutputStream(from)
        @Volatile private var over = false

        fun say(line: String) {
            // Nobody may read any more.
            if (!over) runCatching { to.write("$line\n".toByteArray()); to.flush() }
        }

        fun end() {
            over = true
            runCatching { to.close() }
        }

        override fun getInputStream(): InputStream = from
        override fun getErrorStream(): InputStream = InputStream.nullInputStream()
        override fun getOutputStream(): OutputStream = OutputStream.nullOutputStream()
        override fun waitFor(): Int = 0
        override fun exitValue(): Int = if (over) 0 else throw IllegalThreadStateException()
        override fun destroy() {
            if (over) return
            end()
            stop()
        }
    }

    companion object {
        private const val ANSWER_SEC = 40
        private const val QUIT_SEC = 8
        private const val HOP_SEC = 10L
        /** For the user to answer the system's question. */
        private const val ASK_SEC = 300

        /** The user said no. It is what pkexec ends with then. */
        const val REFUSED = 126

        @Volatile private var current: Vpn? = null

        /** Says every so many seconds what each program has used, until it is destroyed. */
        fun startCounting(seconds: Int): Process = current?.count(seconds) ?: throw IOException("that takes the VPN for every program")

        fun encode(text: String) = text.replace("%", "%25").replace(" ", "%20")
        fun decode(text: String) = text.replace("%20", " ").replace("%25", "%")

        /** [apps] in the words that [Helper] takes: one for each program, without spaces. */
        fun words(apps: Map<Int, List<String>>): List<String> = apps.flatMap { (n, programs) ->
            programs.filter { p -> p.none { it == '"' || it == '\\' || it.isISOControl() } }.map { "app=$n:" + encode(it) }
        }

        /** The routes of [range], and of [nets]: these in halves, which win over the route of a network that the computer is on. */
        fun routes(range: Range, ipv6: Boolean = true, nets: List<String> = emptyList()): List<String> = (when (range) {
            Range.INTERNET -> VpnConfig.routesExcluding(VpnConfig.LOCAL_V4 + ZERO_V4) + VpnConfig.routesExcludingV6(VpnConfig.LOCAL_V6 + ZERO_V6)
            Range.COMPANY -> VpnConfig.routesExcluding(VpnConfig.LOCAL_V4 - VpnConfig.PRIVATE_V4.toSet() + ZERO_V4) + VpnConfig.routesExcludingV6(VpnConfig.LOCAL_V6 + ZERO_V6)
            // In halves: a second default route would compete with the network's own.
            Range.ALL -> listOf("0.0.0.0" to 1, "128.0.0.0" to 1, "::" to 1, "8000::" to 1)
            Range.NOTHING -> emptyList()
        }.filter { ipv6 || ':' !in it.first }.map { (a, p) -> "$a/$p" } + nets.flatMap { VpnConfig.split(it, 1) }).distinct()

        /** Nothing is there, and this one has the loopback addresses' neighbours. */
        private const val ZERO_V4 = "0.0.0.0/8"
        private const val ZERO_V6 = "::/8"

        private fun asAdministrator(command: List<String>): () -> Finished? {
            if (Os.windows) return Windows.startAsAdministrator(command)
            val p = try {
                ProcessBuilder(listOf("pkexec") + command).redirectErrorStream(true).start()
            } catch (e: IOException) {
                throw IOException("The VPN takes an administrator, and pkexec, which asks for the password, is missing. Install polkit, or choose the proxy in Settings")
            }
            p.outputStream.close()
            val said = StringBuffer()
            thread(isDaemon = true, name = "vpn-helper-output") { runCatching { p.inputStream.bufferedReader().forEachLine { if (said.length < 1_000) said.appendLine(it) } } }
            return { if (p.isAlive) null else Finished(p.exitValue(), "$said".trim()) }
        }
    }
}

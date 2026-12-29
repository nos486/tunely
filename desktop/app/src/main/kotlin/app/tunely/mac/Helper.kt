package app.tunely.mac

import app.tunely.data.SiteText
import app.tunely.vpn.VpnConfig
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * The part of Tunely's VPN that needs an administrator: a tunnel interface, its routes, and the DNS server
 * of this PC. [Vpn] starts it, as Tunely's own program with [ARGUMENT], and talks to it over a connection
 * on 127.0.0.1. It ends with that connection, however Tunely ends, and then puts everything back.
 *
 * It takes only words it knows, and paths and names of programs. The programs it runs are those next to
 * itself, and the config is made here.
 *
 *     up <number> <names|servers> <range> [app=<1-1999>:<program> | card=<name>]...
 *
 * A program with app= comes to the proxy with that number as its login. A path that ends with / is all in
 * that folder. Spaces are %20 and percent signs %25. With card=, all other programs go straight out over
 * that network card, and only their DNS comes to the proxy.
 *
 *     down <number>
 *     count <seconds, or 0 for no more>
 *     gates [gate=<port>:<address>/<bits>:<gateway>:<DNS server>[,...]:<card>]...
 *     hop <number> <add|del> <address> <gateway> <card>
 *     quit
 *
 * Each gate, on Linux only, is a proxy on 127.0.0.1 that leads out over that card by a gateway other than the
 * network's own. These are all that there should be: the others end.
 *
 * A hop, on Windows only, is a route to one address by such a gateway. It answers with "hop <number> <yes|no>".
 *
 * It answers with "status <number> <up|down|failed> [why]", and with "count <line>" for what it counts.
 */
class Helper(private val proxy: Int, private val parts: File, private val say: (String) -> Unit) {
    class Wanted(val names: Boolean, val range: Vpn.Range, val apps: List<Pair<Int, String>>, val card: String?, val nets: List<String> = emptyList())

    private val folder: File = if (Os.windows) Files.createTempDirectory(File(System.getenv("SystemRoot"), "Temp").toPath(), "tunely").toFile()
    else Files.createTempDirectory(File("/run").toPath(), "tunely.").toFile()

    private var number = 0
    private var wanted: Wanted? = null
    private var xray: Process? = null
    private var starts = 0
    private var startedAt = 0L
    private val dns: Dns? = if (Os.windows) null else Dns(folder)
    private val gates: Gates? = if (Os.windows) null else Gates(parts) { say("log $it") }
    private val hops: HopRoutes? = if (Os.windows) HopRoutes() else null
    private val floor = Floor(folder) { say("log $it") }
    private val said = ArrayDeque<String>()
    private var counter: Process? = null

    /** Takes one line. False when that was the last. */
    fun take(line: String): Boolean {
        val words = line.split(' ')
        when (words[0]) {
            "quit" -> return false
            "count" -> count(words.getOrNull(1)?.toIntOrNull()?.takeIf { it in 0..3600 } ?: return true)
            "gates" -> gates?.want(words.drop(1).mapNotNull(::gate))
            "hop" -> {
                val (n, what, ip, gateway, card) = hop.matchEntire(line)?.destructured ?: return true
                say("hop $n " + if (hops?.change(what == "add", ip, gateway, Vpn.decode(card)) == true) "yes" else "no")
            }
            "up" -> {
                val n = words.getOrNull(1)?.toIntOrNull() ?: return true
                val w = parse(words.drop(2)) ?: return true
                stop()
                number = n
                wanted = w
                starts = 0
                start()
            }
            "down" -> {
                number = words.getOrNull(1)?.toIntOrNull() ?: return true
                wanted = null
                stop()
                floor.take()
                say("status $number down")
            }
        }
        return true
    }

    /** Now and then: starts Xray again if it ended by itself, but not forever if it never stays. */
    fun look() {
        gates?.look()
        hops?.look()
        if (wanted == null) return
        if (xray?.isAlive == true) {
            // Windows takes the interface of an Xray that was ended away a moment later, and once took the next one's with it.
            val gone = checks > 0 && !isThere()
            if (checks > 0) checks--
            if (!gone) {
                dns?.check()
                // A card that was plugged in since may be a strict one.
                if (wanted?.range != Vpn.Range.NOTHING) dns?.loosen()
                return
            }
            say("log The VPN's interface was gone, so it is made again")
        }
        stop()
        if (System.nanoTime() - startedAt > 60_000_000_000) starts = 0
        if (starts < 20) start() else {
            wanted = null
            floor.take()
            say("status $number failed The VPN's interface keeps ending: ${why()}")
        }
    }

    fun close() {
        count(0)
        gates?.want(emptyList())
        hops?.close()
        stop()
        floor.take()
        folder.deleteRecursively()
    }

    /** How often it is still looked at whether the new interface stays. */
    private var checks = 0

    private fun isThere() = runCatching {
        NetworkInterface.networkInterfaces().anyMatch { i -> i.interfaceAddresses.any { it.address.hostAddress == ADDRESS } }
    }.getOrDefault(true)

    private fun why() = synchronized(said) { said.lastOrNull { it.isNotBlank() }.orEmpty() }.take(300)

    private fun start() {
        val w = wanted ?: return
        starts++
        startedAt = System.nanoTime()
        try {
            val script = File(folder, "route.lua")
            script.writeText(route(w))
            synchronized(said) { said.clear() }
            val ipv6 = Os.windows || runCatching { File("/proc/net/if_inet6").readText().isNotBlank() }.getOrDefault(false)
            floor.lay(Vpn.routes(w.range, ipv6, w.nets))
            val p = ProcessBuilder(File(parts, Os.XRAY).path, "run", "-c", "stdin:").directory(folder).redirectErrorStream(true).start()
            xray = p
            val up = LinkedBlockingQueue<Boolean>()
            thread(isDaemon = true, name = "tunnel-output") {
                runCatching {
                    p.inputStream.bufferedReader().forEachLine { l ->
                        synchronized(said) {
                            said += l
                            if (said.size > 30) said.removeFirst()
                        }
                        if (STARTED.containsMatchIn(l)) up.offer(true)
                    }
                }
                up.offer(false)
            }
            p.outputStream.use { it.write(config(w, proxy, script.path, ipv6).toByteArray()) }
            if (up.poll(START_SEC, TimeUnit.SECONDS) != true) {
                p.waitFor(200, TimeUnit.MILLISECONDS)
                val why = why()
                stop()
                fail(why)
                return
            }
            if (w.range != Vpn.Range.NOTHING) dns?.lead()
            checks = CHECKS
            say("status $number up")
        } catch (e: Exception) {
            stop()
            fail(e.message?.lines()?.first().orEmpty().take(300))
        }
    }

    /** The next look tries again, and until then all is as without the VPN: that is what Tunely says then. */
    private fun fail(why: String) {
        floor.take()
        say("status $number failed $why")
    }

    private fun stop() {
        // First, or names would be asked of nobody for a moment.
        dns?.restore()
        val p = xray ?: return
        xray = null
        p.destroy()
        // One that hangs does not listen.
        if (!p.waitFor(3, TimeUnit.SECONDS)) p.destroyForcibly().waitFor(3, TimeUnit.SECONDS)
        // The next one has the same name and address, so this one has to be gone first.
        val end = System.nanoTime() + 3_000_000_000
        while (Os.windows && isThere() && System.nanoTime() < end) Thread.sleep(50)
    }

    /** What the programs next to this one count, line by line. */
    private fun count(seconds: Int) {
        counter?.let {
            counter = null
            // It ends with its input, and takes back what it asked of the system.
            runCatching { it.outputStream.close() }
            if (!it.waitFor(2, TimeUnit.SECONDS)) it.destroyForcibly()
        }
        if (seconds == 0) return
        try {
            val p = ProcessBuilder(listOf(File(parts, Os.METER).path) + (if (Os.windows) emptyList() else listOf(TUNNEL)) + "$seconds").redirectErrorStream(true).start()
            counter = p
            thread(isDaemon = true, name = "counter") {
                runCatching {
                    // Not "path.number" or a header: it is what went wrong.
                    p.inputStream.bufferedReader().forEachLine { if (it.startsWith("meter:")) say("log The data usage is not counted. $it") else if (counter === p) say("count $it") }
                }
                if (counter === p) say("counted")
            }
        } catch (e: Exception) {
            say("log The data usage is not counted: ${e.message}")
            say("counted")
        }
    }

    companion object {
        const val ARGUMENT = "--helper"
        const val TUNNEL = "tunely0"
        /** Of the tunnel, whose DNS server is [VpnConfig.DNS_V4]. */
        const val ADDRESS = "198.18.0.5"
        private const val START_SEC = 30L
        private const val CHECKS = 10
        private val STARTED = Regex("""Xray \S+ started""")
        private const val LOOK_MS = 2_000L

        /** How Tunely starts itself. */
        fun command(): List<String> = System.getProperty("jpackage.app-path")?.let { listOf(it) } ?: listOf(
            // Gradle, or a test.
            File(System.getProperty("java.home"), if (Os.windows) "bin/java.exe" else "bin/java").path,
            "-Dtunely.parts=${Os.parts}", "-cp", System.getProperty("java.class.path"), "app.tunely.desktop.MainKt",
        )

        fun main(args: List<String>) {
            val (port, word, proxy) = args
            Socket(InetAddress.getByName("127.0.0.1"), port.toInt()).use { s ->
                val out = s.getOutputStream()
                out.write("$word\n".toByteArray())
                val helper = Helper(proxy.toInt(), Os.parts) { text ->
                    // Once Tunely is gone, the end of its lines says so too.
                    runCatching { synchronized(out) { out.write("$text\n".toByteArray()) } }
                }
                val end = Object()
                var open = true
                fun close() = synchronized(end) {
                    if (open) helper.close()
                    open = false
                }
                // Also when the system shuts down.
                Runtime.getRuntime().addShutdownHook(Thread { close() })
                val lines = LinkedBlockingQueue<String>()
                thread(isDaemon = true, name = "lines") {
                    runCatching { s.getInputStream().bufferedReader().forEachLine(lines::add) }
                    lines += "quit"
                }
                while (true) {
                    val line = lines.poll(LOOK_MS, TimeUnit.MILLISECONDS)
                    val go = synchronized(end) {
                        if (!open) false else if (line != null) helper.take(line) else {
                            helper.look()
                            true
                        }
                    }
                    if (!go) break
                }
                close()
            }
            System.exit(0)
        }

        private val app = Regex("""app=(1?\d{1,3}):(.+)""")

        private const val IP = """\d{1,3}(?:\.\d{1,3}){3}"""
        private val gate = Regex("""gate=(\d{4,5}):($IP)/(\d{1,2}):($IP):($IP(?:,$IP)*):([^/\s:]{1,15})""")

        private val hop = Regex("""hop (\d{1,9}) (add|del) ($IP) ($IP) (\S+)""")

        internal fun gate(word: String): Gate? {
            val (port, address, bits, gateway, dns, card) = gate.matchEntire(word)?.destructured ?: return null
            return Gate(port.toInt(), Card(Vpn.decode(card), "", CardKind.CABLE, address, bits.toInt(), dns = dns.split(',')), gateway)
        }

        internal fun parse(words: List<String>): Wanted? {
            val names = when (words.getOrNull(0)) {
                "names" -> true
                "servers" -> false
                else -> return null
            }
            val range = Vpn.Range.entries.firstOrNull { it.name == words.getOrNull(1) } ?: return null
            var card: String? = null
            val apps = ArrayList<Pair<Int, String>>()
            val nets = ArrayList<String>()
            for (w in words.drop(2)) {
                val m = app.matchEntire(w)
                if (m != null && m.groupValues[1].toInt() > 0) {
                    // Nothing that could end a string in the script.
                    val program = Vpn.decode(m.groupValues[2])
                    if (program.none { it == '"' || it == '\\' || it.isISOControl() }) apps += m.groupValues[1].toInt() to program
                } else if (w.startsWith("net=")) w.removePrefix("net=").takeIf { SiteText.range(it) != null && '/' in it }?.let { nets += it }
                else if (w.startsWith("card=")) card = Vpn.decode(w.removePrefix("card=")).takeIf { c -> c.isNotEmpty() && c.none { it.isISOControl() } }
            }
            return Wanted(names, range, apps, card, nets)
        }

        /** Windows takes chrome.exe and Chrome.exe for the same. As Lua does it: letters outside ASCII stay. */
        private fun same(path: String) = if (Os.windows) path.map { if (it in 'A'..'Z') it.lowercaseChar() else it }.joinToString("") else path

        /**
         * A rule for each app would look through all processes each time. This looks once for each connection: for
         * the program's name, its path, and then each folder that it is in, the innermost first.
         */
        internal fun route(w: Wanted): String {
            val rest = if (w.card != null) "rest" else "front"
            val low = if (Os.windows) "string.lower" else ""
            return """
                |local xray = require("xray.router")
                |local apps = {
                |${w.apps.joinToString("\n") { (n, program) -> "  [\"${same(program)}\"] = \"app$n\"," }}
                |}
                |function HandleRoute(context, inbound, source, port)
                |  if port == 53 then return "${if (w.names) "dns" else "front"}" end
                |  local _, name, path = xray.FindProcess(context)
                |  if not path or path == "" then return "$rest" end
                |  name, path = $low(name), $low(path)
                |  local to = apps[name] or apps[path]
                |  while not to and path ~= "" do
                |    path = string.match(path, "^(.*/)[^/]+/?$") or ""
                |    to = apps[path]
                |  end
                |  return to or "$rest"
                |end
                |""".trimMargin()
        }

        internal fun config(w: Wanted, proxy: Int, script: String, ipv6: Boolean): String = buildJsonObject {
            putJsonObject("log") { put("loglevel", "warning") }
            putJsonArray("inbounds") {
                addJsonObject {
                    put("tag", "tun")
                    put("protocol", "tun")
                    put("port", 0)
                    putJsonObject("settings") {
                        put("name", TUNNEL)
                        put("desc", "Tunely")
                        put("mtu", 4064)
                        putJsonArray("gateway") { add("$ADDRESS/29") }
                        putJsonArray("autoSystemRoutingTable") { Vpn.routes(w.range, ipv6, w.nets).forEach { add(it) } }
                        // What leaves from here goes to 127.0.0.1, or says itself over which card.
                        put("autoOutboundsInterface", "")
                        if (Os.windows && w.range != Vpn.Range.NOTHING) {
                            putJsonArray("dns") { add(VpnConfig.DNS_V4) }
                            // Windows asks the DNS servers of all networks at once and takes the first answer.
                            putJsonArray("autoSystemWfpBlockLeak") { add("dns") }
                        }
                    }
                    // Names get a stand-in address here, and the connection gets the name. So they are looked up at the other end.
                    if (w.names) putJsonObject("sniffing") {
                        put("enabled", true)
                        putJsonArray("destOverride") { add("fakedns") }
                        put("metadataOnly", true)
                    }
                }
            }
            putJsonArray("outbounds") {
                fun front(tag: String, login: String?) = addJsonObject {
                    put("tag", tag)
                    put("protocol", "socks")
                    putJsonObject("settings") {
                        putJsonArray("servers") {
                            addJsonObject {
                                put("address", "127.0.0.1")
                                put("port", proxy)
                                if (login != null) putJsonArray("users") { addJsonObject { put("user", login); put("pass", "-") } }
                            }
                        }
                    }
                }
                front("front", null)
                w.apps.map { it.first }.distinct().forEach { front("app$it", "$it") }
                if (w.card != null) addJsonObject {
                    put("tag", "rest")
                    put("protocol", "freedom")
                    putJsonObject("settings") { putJsonArray("finalRules") { addJsonObject { put("action", "allow") } } }
                    putJsonObject("streamSettings") { putJsonObject("sockopt") { put("interface", w.card) } }
                }
                if (w.names) addJsonObject {
                    put("tag", "dns")
                    put("protocol", "dns")
                    putJsonObject("settings") {
                        putJsonArray("rules") {
                            addJsonObject { put("action", "hijack"); put("qType", "1,28") }
                            addJsonObject { put("action", "return"); put("rCode", 0) }
                        }
                    }
                }
            }
            if (w.names) {
                putJsonArray("fakedns") { addJsonObject { put("ipPool", "100.64.0.0/10"); put("poolSize", 10000) } }
                putJsonObject("dns") {
                    putJsonArray("servers") { add("fakedns") }
                    put("queryStrategy", "UseIPv4")
                }
            }
            putJsonObject("routing") {
                if (w.apps.isNotEmpty()) put("script", script)
                else putJsonArray("rules") {
                    addJsonObject {
                        putJsonArray("inboundTag") { add("tun") }
                        put("port", 53)
                        put("outboundTag", if (w.names) "dns" else "front")
                    }
                    addJsonObject {
                        putJsonArray("inboundTag") { add("tun") }
                        put("outboundTag", if (w.card != null) "rest" else "front")
                    }
                }
            }
        }.toString()
    }

    /**
     * The tunnel's routes once more, behind it, to the loopback interface, where nobody is. While the tunnel is
     * made again, or has ended by itself, nothing goes out around it. What is tied to the network card, as
     * Tunely's own connections are, doesn't see these.
     */
    private class Floor(private val folder: File, private val log: (String) -> Unit) {
        private var routes = emptyList<String>()

        fun lay(new: List<String>) {
            // First the new ones, so that what both have is never open.
            val old = routes
            routes = new
            (new - old.toSet()).ifEmpty { null }?.let { change("add", it) }?.let { log("Traffic may go around the VPN while it is made again: $it") }
            (old - new.toSet()).ifEmpty { null }?.let { change("del", it) }?.let { log("Not all routes of the VPN could be taken away: $it") }
        }

        fun take() {
            if (routes.isEmpty()) return
            change("del", routes)?.let { log("Not all routes of the VPN could be taken away: $it") }
            routes = emptyList()
        }

        /** Returns what went wrong. */
        private fun change(what: String, all: List<String>): String? = runCatching {
            val said = if (Os.windows) {
                // One program for all, as each takes a moment.
                val lines = File(folder, "routes.txt")
                lines.writeText(all.joinToString("\r\n", postfix = "\r\n") { r ->
                    "interface ${if (':' in r) "ipv6" else "ipv4"} ${if (what == "add") "add" else "delete"} route prefix=$r interface=1" + if (what == "add") " metric=$METRIC store=active" else " store=active"
                })
                run("netsh.exe", "-f", lines.path, timeoutSec = 30)
            } else {
                val (v6, v4) = all.partition { ':' in it }
                val done = listOf("-4" to v4, "-6" to v6).filter { it.second.isNotEmpty() }.map { (family, some) ->
                    run("ip", family, "-batch", "-", input = some.joinToString("\n", postfix = "\n") { "route $what $it dev lo metric $METRIC" })
                }
                done.firstOrNull { it.code != 0 } ?: Finished(0, "")
            }
            // netsh says why for each line, and ends well all the same.
            said.output.lines().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.equals("Ok.", ignoreCase = true) } ?: if (said.code == 0) null else "error ${said.code}"
        }.getOrElse { "${it.message}" }

        private companion object {
            const val METRIC = 9000
        }
    }

    /**
     * The ways out by other gateways. Linux looks in one table of routes for all, unless a rule says otherwise: here,
     * what an Xray of ours has marked goes by a table with that gateway in it.
     */
    private class Gates(private val parts: File, private val log: (String) -> Unit) {
        private class Way(val gate: Gate, val number: Int, var xray: Process?, var starts: Int = 0)

        private val ways = ArrayList<Way>()

        init {
            // Left by one that was killed.
            var left = MOST
            while (left-- > 0 && run("ip", "-4", "rule", "del", "priority", "$FIRST").code == 0) Unit
        }

        fun want(all: List<Gate>) {
            ways.filter { it.gate !in all }.forEach { w ->
                end(w)
                ways -= w
            }
            (all.distinct() - ways.map { it.gate }.toSet()).forEach { g ->
                val n = (FIRST until FIRST + MOST).firstOrNull { n -> ways.none { it.number == n } } ?: return@forEach
                ways += Way(g, n, null).also(::begin)
            }
        }

        fun look() = ways.forEach { w ->
            if (w.xray?.isAlive != true && w.starts < 20) {
                end(w)
                begin(w)
            }
        }

        private fun begin(w: Way) {
            w.starts++
            val g = w.gate
            val table = "${w.number}"
            try {
                fun ip(vararg words: String) = run("ip", "-4", *words).let { if (it.code != 0) throw java.io.IOException(it.output.trim().take(200)) }
                run("ip", "-4", "route", "flush", "table", table)
                ip("route", "add", network(g.card), "dev", g.card.name, "src", g.card.address, "table", table)
                ip("route", "add", "default", "via", g.gateway, "dev", g.card.name, "src", g.card.address, "table", table)
                ip("rule", "add", "fwmark", table, "lookup", table, "priority", "$FIRST")
                val p = ProcessBuilder(File(parts, Os.XRAY).path, "run", "-c", "stdin:").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
                w.xray = p
                p.outputStream.use { it.write(Outside.config(MacNetwork(g.card.name, g.card.dns), g.port, ipv6 = false, from = g.card.address, mark = w.number).toByteArray()) }
            } catch (e: Exception) {
                end(w)
                if (w.starts == 1) log("The way out by ${g.gateway} did not start: ${e.message}")
            }
        }

        private fun end(w: Way) {
            w.xray?.let { p ->
                p.destroy()
                if (!p.waitFor(3, TimeUnit.SECONDS)) p.destroyForcibly().waitFor(3, TimeUnit.SECONDS)
            }
            w.xray = null
            run("ip", "-4", "rule", "del", "fwmark", "${w.number}", "priority", "$FIRST")
            run("ip", "-4", "route", "flush", "table", "${w.number}")
        }

        private companion object {
            /** The number of the first table, and of its mark. Also where the rules come: before the one for the usual table. */
            const val FIRST = 21700
            const val MOST = 50

            /** The network of [card], as "192.168.1.0/24". */
            fun network(card: Card): String {
                val all = card.address.split('.').fold(0L) { a, n -> a shl 8 or n.toLong() }
                val net = all shr (32 - card.prefix) shl (32 - card.prefix)
                return listOf(24, 16, 8, 0).joinToString(".") { "${net shr it and 0xFF}" } + "/${card.prefix}"
            }
        }
    }

    /** The routes to single addresses by other gateways than their network's own; see [Hops]. */
    private class HopRoutes {
        private data class Hop(val gateway: String, val card: String)

        private val all = HashMap<String, Hop>()

        init {
            // Left by one that was killed.
            runCatching { Windows.dropHops() }
        }

        fun change(add: Boolean, ip: String, gateway: String, card: String): Boolean {
            val h = Hop(gateway, card)
            // One address can't have two gateways at once.
            if (all[ip]?.equals(h) == false) return false
            if (!add && all.remove(ip) == null) return true
            return set(add, ip, h).also { if (it && add) all[ip] = h }
        }

        /** Windows forgets them when a card was away for a moment. */
        fun look() = all.forEach { (ip, h) -> set(true, ip, h) }

        fun close() {
            all.forEach { (ip, h) -> set(false, ip, h) }
            all.clear()
        }

        private fun set(add: Boolean, ip: String, h: Hop) = runCatching {
            Windows.hop(add, ip, h.gateway, Windows.adapters().first { it.name == h.card && it.up }.index)
        }.getOrDefault(false)
    }

    /**
     * Leads the questions for names on Linux to the tunnel. Where systemd-resolved answers them, it is told, and
     * forgets it with the interface. Elsewhere another file lies over /etc/resolv.conf meanwhile, so nothing in
     * the real one ever changes, and it is gone after a restart of the PC at the latest.
     */
    private class Dns(private val folder: File) {
        private val list = File("/etc/resolv.conf")
        private var covered = false

        init {
            // Left by one that was killed.
            while (covered()) if (run("umount", list.canonicalPath).code != 0) break
        }

        private fun covered() = runCatching { MARK in list.readText() }.getOrDefault(false)

        /** An answer to a socket tied to a network card comes from where the routes don't lead: strict ones drop it. */
        fun loosen() {
            val filters = File("/proc/sys/net/ipv4/conf").listFiles().orEmpty().map { File(it, "rp_filter") }
            filters.filter { runCatching { it.readText().trim() }.getOrNull() == "1" }.forEach { f -> runCatching { f.writeText("2") } }
        }

        fun lead() {
            loosen()
            val resolved = runCatching { list.readText() }.getOrDefault("").lineSequence().any { it.trim() == "nameserver 127.0.0.53" }
            if (resolved && tellResolved()) {
                checks = CHECKS
                repeat(3) {
                    Thread.sleep(100)
                    check()
                }
                run("resolvectl", "flush-caches")
                return
            }
            val own = File(folder, "resolv.conf").apply { writeText("$MARK\nnameserver ${VpnConfig.DNS_V4}\n") }
            // Every program has to be able to read it, but not what else is in the folder.
            own.setReadable(true, false)
            val r = run("mount", "--bind", own.path, list.canonicalPath)
            if (r.code != 0) throw java.io.IOException("the DNS server could not be set: ${r.output.take(200)}")
            covered = true
        }

        private fun tellResolved() = tell("dns", VpnConfig.DNS_V4) && tell("domain", "~.") && tell("default-route", "true")

        /** How often it is still looked at whether systemd-resolved knows. */
        private var checks = 0

        /** What else looks after the network may see the new interface only now, and then resolved forgets what it was told. */
        fun check() {
            if (checks == 0) return
            checks--
            val knows = runCatching { VpnConfig.DNS_V4 in run("resolvectl", "dns", TUNNEL).output }.getOrDefault(true)
            if (!knows) tellResolved()
        }

        private fun tell(what: String, value: String) = runCatching { run("resolvectl", what, TUNNEL, value).code == 0 }.getOrDefault(false)

        fun restore() {
            checks = 0
            if (!covered) return
            run("umount", list.canonicalPath)
            covered = false
        }

        private companion object {
            const val CHECKS = 10
            const val MARK = "# Tunely's VPN is on. The real file is under this one."
        }
    }
}

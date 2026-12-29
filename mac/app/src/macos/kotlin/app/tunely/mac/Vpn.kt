package app.tunely.mac

import app.tunely.vpn.VpnConfig
import app.tunely.xray.freePort
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.InetAddress
import java.security.MessageDigest

/**
 * Sends the traffic of every program on the Mac to the proxy on 127.0.0.1:[port].
 *
 * Apple keeps its VPN interface for apps signed with a paid account, so this makes a tunnel
 * interface the way command line VPNs do, which takes an administrator. vpn.sh is the only part that
 * runs as one: macOS asks for the password the first time, and it stays until Tunely ends.
 */
class Vpn(
    private val files: File,
    private val program: File,
    private val folder: File = File("/var/run/tunely.${ProcessHandle.current().pid()}"),
    private val admin: (String) -> Finished = ::asAdministrator,
) {
    /** What goes into the tunnel. */
    enum class Range {
        /** All but the local network. */
        INTERNET,
        /** Private addresses too, except the network the Mac is on: they may be a company's. */
        COMPANY,
        ALL,
        /** Nothing: the tunnel is only there. */
        NOTHING,
    }

    class Cancelled : IOException("The VPN needs this Mac's password, and got none. Connect again to be asked, or choose the proxy in Settings")

    val port = freePort()
    private val pid = ProcessHandle.current().pid()
    private val pipe = File(files, "vpn-$pid")
    private var number = 0

    /** Its last answer: a number, a word, and what follows it. Null when it does not run. */
    private fun answer(): List<String>? = runCatching { File(folder, "status").readText().trim().split(' ', limit = 3) }.getOrNull()

    /** Why there is no tunnel, or null while there is one. */
    val problem: String?
        get() {
            val a = answer() ?: return "The VPN's helper has ended"
            return if (a.getOrNull(1) == "up") null else a.getOrElse(2) { "The VPN is off" }
        }

    /**
     * Makes the tunnel, or a new one, which takes over from the one before without a moment in between. [names]: programs get stand-in addresses, and the proxy the
     * names; otherwise the proxy gets the questions for DNS. [beside] are addresses that stay outside.
     * What the programs in [apps] send comes to the proxy with a login, whose name is their key there. With
     * [card], all others go straight out over that network card, and only their questions for DNS come here.
     * [nets] come into the tunnel whatever [range] says, also when the Mac is on a network with the same addresses.
     */
    @Synchronized
    fun up(names: Boolean, range: Range, beside: List<String> = emptyList(), apps: Map<Int, List<String>> = emptyMap(), card: String? = null, nets: List<String> = emptyList()) {
        if (answer() == null) {
            install()
            sayGates()
        }
        val a = tell("up", listOf(if (names) "names" else "servers", "${range.ordinal + 1}") + beside + words(apps) + listOfNotNull(card?.let { "card=$it" }) + listOf(0, 1).flatMap { turn -> netRoutes(nets, turn).map { "net$turn=$it" } })
        if (a.getOrNull(1) != "up") throw IOException("The VPN did not start: ${a.getOrElse(2) { "no reason given" }}")
    }

    private var gates: List<Gate> = emptyList()
    val relay: ((Gate) -> Relay)? = null

    /** The helper makes these from now on, and no others. It has them as soon as it is there. */
    @Synchronized
    fun gates(all: List<Gate>) {
        gates = all
        if (answer() != null) sayGates()
    }

    private fun sayGates() = write((listOf("gates", "0") + gates.map { g -> "gate=${g.port}:${g.card.address}/${g.card.prefix}:${g.gateway}:${g.card.dns.filter { ':' !in it }.ifEmpty { listOf("1.1.1.1") }.joinToString(",")}:${g.card.name}" }).joinToString(" "))

    @Synchronized
    fun down() {
        if (answer() != null) tell("down")
    }

    /** Ends the helper too. */
    @Synchronized
    fun close() {
        if (answer() != null) runCatching { write("quit") }
        pipe.delete()
    }

    private fun tell(word: String, more: List<String> = emptyList()): List<String> {
        val n = ++number
        write((listOf(word, "$n") + more).joinToString(" "))
        return waitFor(ANSWER_SEC) { it.firstOrNull() == "$n" } ?: throw IOException("The VPN's helper does not answer")
    }

    // Not a FileOutputStream: that waits for a reader, forever if the helper has just ended.
    private fun write(line: String) = RandomAccessFile(pipe, "rw").use { it.write("$line\n".toByteArray()) }

    private fun waitFor(sec: Int, ok: (List<String>) -> Boolean): List<String>? {
        val end = System.nanoTime() + sec * 1_000_000_000L
        while (System.nanoTime() < end) {
            answer()?.takeIf(ok)?.let { return it }
            Thread.sleep(50)
        }
        return null
    }

    private fun install() {
        files.listFiles { f -> f.name.startsWith("vpn-") }?.forEach { it.delete() }
        val made = run("/usr/bin/mkfifo", "-m", "600", pipe.path)
        if (made.code != 0) throw IOException("The VPN's pipe could not be made: ${made.output.take(200)}")
        val script = Vpn::class.java.getResource("/vpn.sh")?.readText() ?: throw IOException("vpn.sh is missing from this build")
        val sum = MessageDigest.getInstance("SHA-256").digest(program.readBytes()).joinToString("") { "%02x".format(it) }
        val command = listOf("/bin/bash", "-c", script, "tunely", folder.path, "$pid", pipe.path, program.path, sum, "$port", VpnConfig.DNS_V4) +
            listOf(0, 1).flatMap { turn -> Range.entries.map { routes(it, turn) } }
        number = 0
        val r = admin(command.joinToString(" ") { "'" + it.replace("'", "'\\''") + "'" } + " > /dev/null 2>&1 < /dev/null &")
        if (r.code != 0) throw if ("-128" in r.output) Cancelled() else IOException("The VPN's helper did not start: ${r.output.take(300)}")
        val a = waitFor(ANSWER_SEC) { true } ?: throw IOException("The VPN's helper did not start")
        if (a.getOrNull(1) == "failed") throw IOException(a.getOrElse(2) { "The VPN's helper did not start" })
    }

    companion object {
        private const val ANSWER_SEC = 20

        /**
         * macOS looks for the default route by the address 0.0.0.0, also for a socket tied to the network
         * card. A route of ours with that address would hide it, and leave [Outside] without a way out.
         */
        private const val ZERO_V4 = "0.0.0.0/8"
        private const val ZERO_V6 = "::/8"

        /** [apps] in the words that vpn.sh takes: one for each program, without spaces. */
        fun words(apps: Map<Int, List<String>>): List<String> = apps.flatMap { (n, programs) ->
            programs.filter { p -> p.none { it == '"' || it == '\\' || it.isISOControl() } }.map { "app=$n:" + it.replace("%", "%25").replace(" ", "%20") }
        }

        /**
         * The routes of [range], as a part of Xray's config. macOS keeps only one route for the same addresses, so
         * a tunnel and the one that takes over from it have different ones for the same places: with [turn] 0
         * the length of each is even, with 1 it is odd.
         */
        fun routes(range: Range, turn: Int): String = when (range) {
            Range.INTERNET -> VpnConfig.routesExcluding(VpnConfig.LOCAL_V4 + ZERO_V4) + VpnConfig.routesExcludingV6(VpnConfig.LOCAL_V6 + ZERO_V6)
            Range.COMPANY -> VpnConfig.routesExcluding(VpnConfig.LOCAL_V4 - VpnConfig.PRIVATE_V4.toSet() + ZERO_V4) +
                VpnConfig.routesExcludingV6(VpnConfig.LOCAL_V6 + ZERO_V6)
            Range.ALL -> VpnConfig.routesExcluding(listOf(ZERO_V4)) + VpnConfig.routesExcludingV6(listOf(ZERO_V6))
            Range.NOTHING -> listOf(VpnConfig.DNS_V4 to 32)
        }.flatMap { (a, p) -> if (p % 2 == turn) listOf(a to p) else halves(a, p) }.joinToString(",") { (a, p) -> "\"$a/$p\"" }

        /**
         * The routes of [nets], with even or odd lengths as in [routes]. They are longer than that of a network that the
         * Mac is on, which would win otherwise. A single address has no parts: with an odd length it takes its neighbour in.
         */
        fun netRoutes(nets: List<String>, turn: Int): List<String> = nets.flatMap { net ->
            val bits = net.substringAfter('/').toInt()
            val to = (bits + 1 + (bits + 1 + turn) % 2).let { if (it <= 32) it else 32 - turn }
            VpnConfig.split(net, to - bits)
        }.distinct()

        /** The same addresses in two routes. A single one has none, and takes its neighbour in. */
        private fun halves(address: String, prefix: Int): List<Pair<String, Int>> {
            val low = InetAddress.getByName(address).address
            if (prefix == low.size * 8) return listOf(address to prefix - 1)
            val high = low.clone().also { it[prefix / 8] = (it[prefix / 8].toInt() or (0x80 shr prefix % 8)).toByte() }
            return listOf(address, InetAddress.getByAddress(high).hostAddress).map { it to prefix + 1 }
        }

        /** Runs [command] after macOS has asked the user for an administrator's password, which Tunely never sees. */
        private fun asAdministrator(command: String): Finished = run(
            "/usr/bin/osascript",
            "-e", "on run argv",
            "-e", "do shell script (item 1 of argv) with prompt (item 2 of argv) with administrator privileges",
            "-e", "end run",
            command, "Tunely needs this to lead this Mac's traffic through its VPN and firewall.",
            timeoutSec = 300,
        )
    }
}
